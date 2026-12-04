package com.contactcenter.domain.campaign;

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.contact.OccupiedSlot;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reaper of orphaned {@code campaign_contact} records stuck in {@code DIALING} (BE-173 review, S3).
 *
 * <p>Since BE-173 the progressive dialer claims a record in a short transaction and places the call AFTER the commit,
 * so a JVM crash / SIGTERM (rolling deploy) between the two leaves the record {@code DIALING} for good: it is never
 * dialled again, campaign counters are inflated and the GDPR guard (409) refuses to anonymise that customer.
 *
 * <p>Scope: ONLY records claimed for an agent ({@code dialing_agent_id IS NOT NULL}, V151) - the progressive dialer's
 * claim and, since BE-230, the manual dialer's claim ({@code markAsDialingForAgent}, campaigns with
 * {@code dialer_type = MANUAL}; BE-238 tags the reaped-records metric {@code source=manual|dialer}) - whose
 * {@code updated_at} is older than {@code dialer.dialing-reaper.stale-after-minutes} (default 10 min, far above the
 * 30 s ring timeout). Callback dials also use DIALING (with
 * {@code dialing_agent_id = NULL}) and are left to their own flow (BE-237 / BE-265 rules below).
 * For every such record, in this order:
 * <ol>
 *   <li>a linked contact is still OPEN (QUEUED/ASSIGNED/ACTIVE/ON_HOLD) - a live call: untouched;</li>
 *   <li>a contact exists (linked by {@code campaign_contact_record_id}, or same campaign + agent started after the
 *       claim) but is closed - the call was placed and its outcome is unknown: NO_ANSWER with the campaign retry
 *       delay, or NOT_REACHED when attempts are exhausted (same rule as {@code handleNoAnswer}); never PENDING
 *       (that would double-dial);</li>
 *   <li>no contact at all - the call MAY have been placed (a crash between the Twilio API call and the contact
 *       INSERT is indistinguishable from "never placed"): NO_ANSWER with {@code max(retry_delay, 5 min)}
 *       ({@code MAY_HAVE_BEEN_PLACED_MIN_DELAY_MINUTES}) or NOT_REACHED when attempts are exhausted, the claim's attempt
 *       stays consumed; never PENDING (owner decision, BE-265 - no automatic re-dial on an unknown outcome).</li>
 * </ol>
 * Per tenant one short transaction ({@code set_tenant_context} is transaction-local, RLS), tenant context set and
 * cleared per tenant. Class S job (ShedLock): the statements are idempotent, so an expired lock only repeats no-ops.
 *
 * <p>BE-237: the same job also resets callbacks stuck in {@code scheduled_callback.status = 'PROCESSING'} (instance
 * crash after {@code updateStatusIfPending}). Such a row stops BLOCKING the agent by itself after
 * {@link OccupiedSlot#CALLBACK_RESERVATION_TTL_SECONDS} (predicate); this step only restores its state, after the same
 * {@code stale-after-minutes} (default 10 min, floor 5 - far above the TTL and any Twilio RTT, so a merely slow call is never
 * reset): a contact linked by {@code contact.callback_id} exists = the call was placed, COMPLETED; none = FAILED
 * (owner decision: a crash between the Twilio call and the contact INSERT is indistinguishable from "never placed",
 * and a second call to the customer is the worse outcome, so no automatic retry; a supervisor re-schedules manually).
 * WARN with ids (no PII), counter {@code callback.processing.reset{outcome=completed|failed}}.
 *
 * <p>BE-265: a third rule closes the remaining crash window of a CAMPAIGN callback. The executor sets the record
 * {@code DIALING} (with {@code dialing_agent_id = NULL}), places the call (the contact is INSERTed inside
 * {@code initiateCall}) and only afterwards writes the Redis keys {@code dialer:call:*} and the callback status. A
 * crash after the contact INSERT leaves the callback PROCESSING (-> COMPLETED above) and the record DIALING without an
 * owner, which neither the hangup webhook (no Redis key) nor the DIALING rule (needs an owner) nor the PROCESSING rule
 * (callback no longer PROCESSING) ever sees. The same hole exists when the instance dies after the callback was
 * written FAILED / the Redis write failed but before the record release. {@link #RELEASE_AFTER_FINISHED_CALLBACK_SQL}
 * therefore releases such a record. It is identified through the existing link
 * {@code scheduled_callback.campaign_contact_record_id} + {@code campaign_id} (V054) and the contact through
 * {@code contact.callback_id} (V040) - no new column. Conditions (all must hold):
 * <ul>
 *   <li>record DIALING, {@code dialing_agent_id IS NULL}, {@code updated_at} older than the PROCESSING-rule threshold
 *       ({@code max(5, stale-after-minutes)}, far above any Twilio RTT, so a live executor is never touched);</li>
 *   <li>a callback of the record that is no longer in flight (COMPLETED / FAILED / CANCELLED) and was finished for THIS
 *       dial - heuristic {@code updated_at >= record.last_attempt_at} ({@code markAsDialingForCallback} sets
 *       {@code last_attempt_at}, a later COMPLETED / FAILED write moves the callback's {@code updated_at} past it, so an
 *       older callback normally does not match; there is no hard per-dial key). The CURRENT dial's callback is
 *       PENDING / PROCESSING while in flight, and any such non-deleted callback of the record blocks the rule
 *       (NOT EXISTS: it owns the record, the executor sets DIALING itself). {@code is_deleted} is deliberately not
 *       filtered for finished callbacks (a soft-deleted finished callback still proves the dial), but a soft-deleted
 *       PENDING / PROCESSING one does not block;</li>
 *   <li>three-way rule on the contacts carrying that callback id: an OPEN contact (QUEUED/ASSIGNED/ACTIVE/ON_HOLD) or
 *       one closed / updated less than the threshold ago (hangup webhook may still be settling the record) -> untouched
 *       (releasing would risk a second call); only closed contacts -> released; NO contact -> released too ("may have
 *       been placed": callback FAILED by the executor or the contact purged - indistinguishable from a lost INSERT, and a
 *       second call is the worse outcome, so never PENDING / CALLBACK).</li>
 * </ul>
 * Release = {@code NO_ANSWER} or {@code NOT_REACHED} when attempts are exhausted ({@code next_attempt_at}
 * cleared), owner cleared. Delay: closed contact (the call certainly happened) = plain {@code retry_delay}, like
 * {@link #PLACED_CLOSED_SQL}; NO contact ("may have been placed") = {@code max(retry_delay,
 * MAY_HAVE_BEEN_PLACED_MIN_DELAY_MINUTES)}. Trade-off: if the instance dies after a definite Twilio rejection
 * ({@code TelephonyException}) wrote FAILED but before {@code revertDialingToCallback}, the record is released to
 * NO_ANSWER (delayed) instead of CALLBACK - indistinguishable from the unknown-outcome case, so the safe side wins. A late hangup
 * webhook still turns the released record into COMPLETED (BE-266 rule). Counter
 * {@code dialer.orphaned_dialing.reaped{source=callback_completed}}.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "dialer.enabled", havingValue = "true", matchIfMissing = true)
class OrphanedDialingReaper {

    private static final String STALE_FILTER = """
              cc.tenant_id = ?::uuid
              AND cc.status = 'DIALING'
              AND cc.dialing_agent_id IS NOT NULL
              AND cc.updated_at < NOW() - (? * INTERVAL '1 minute')
            """;

    /** A contact of this dial: linked by record id, or same campaign + agent started after the claim. */
    private static final String CONTACT_OF_DIAL = """
            k.tenant_id = cc.tenant_id
            AND (k.campaign_contact_record_id = cc.record_id
                 OR (k.campaign_id = cc.campaign_id AND k.agent_id = cc.dialing_agent_id
                     AND k.started_at >= cc.last_attempt_at))
            """;

    /** Params: tenant, staleMinutes. Call placed, closed contact only (no live call). */
    static final String PLACED_CLOSED_SQL = """
            UPDATE campaign_contact cc
               SET status = CASE WHEN cc.attempt_count >= c.max_attempts THEN 'NOT_REACHED' ELSE 'NO_ANSWER' END,
                   next_attempt_at = CASE WHEN cc.attempt_count >= c.max_attempts THEN NULL
                                          ELSE NOW() + (c.retry_delay_minutes * INTERVAL '1 minute') END,
                   dialing_agent_id = NULL,
                   updated_at = NOW()
              FROM campaign c
             WHERE c.campaign_id = cc.campaign_id
              AND""" + STALE_FILTER + """
              AND EXISTS (SELECT 1 FROM contact k WHERE """ + " " + CONTACT_OF_DIAL + """
              )
              AND NOT EXISTS (SELECT 1 FROM contact k WHERE """ + " " + CONTACT_OF_DIAL + """
                  AND k.status IN (""" + OccupiedSlot.AGENT_LOAD_STATUSES_SQL + """
              ))
            RETURNING (c.dialer_type = 'MANUAL') AS manual
            """;

    /**
     * Params: tenant, staleMinutes. No contact at all: the call MAY have been placed (a crash between the Twilio API
     * call and the contact INSERT is indistinguishable from "never placed", and a second call to the customer is the
     * worse outcome). Owner decision: NEVER PENDING - NO_ANSWER with {@code max(retry_delay, 5 min)} or NOT_REACHED
     * when the attempts are exhausted; the claim's attempt stays consumed ({@code markAsDialing} incremented it).
     */
    static final String NO_CONTACT_SQL = """
            UPDATE campaign_contact cc
               SET status = CASE WHEN cc.attempt_count >= c.max_attempts THEN 'NOT_REACHED' ELSE 'NO_ANSWER' END,
                   next_attempt_at = CASE WHEN cc.attempt_count >= c.max_attempts THEN NULL
                                          ELSE NOW() + (GREATEST(c.retry_delay_minutes, %d) * INTERVAL '1 minute') END,
                   dialing_agent_id = NULL,
                   updated_at = NOW()
              FROM campaign c
             WHERE c.campaign_id = cc.campaign_id
              AND""".formatted(ProgressiveDialerServiceImpl.MAY_HAVE_BEEN_PLACED_MIN_DELAY_MINUTES) + STALE_FILTER + """
              AND NOT EXISTS (SELECT 1 FROM contact k WHERE """ + " " + CONTACT_OF_DIAL + """
              )
            RETURNING (c.dialer_type = 'MANUAL') AS manual
            """;

    /**
     * Params: tenant, staleMinutes. Reset of a stale PROCESSING callback to {@code targetStatus}; {@code contactCheck}
     * is {@code EXISTS} (the call was placed: a contact carries the callback id) or {@code NOT EXISTS} (never placed).
     * One builder for both outcomes, so changing a target status or adding a guard (e.g. an age limit against
     * {@code scheduled_at}) is a one-place change.
     */
    private static String stuckCallbackReset(String targetStatus, String contactCheck) {
        return """
                UPDATE scheduled_callback s
                   SET status = '%s', updated_at = NOW()
                 WHERE s.tenant_id = ?::uuid
                   AND s.status = 'PROCESSING'
                   AND s.is_deleted = FALSE
                   AND s.updated_at < NOW() - (? * INTERVAL '1 minute')
                   AND %s (SELECT 1 FROM contact k WHERE k.tenant_id = s.tenant_id AND k.callback_id = s.callback_id)
                RETURNING s.callback_id, s.tenant_id, s.agent_id, s.campaign_id, s.campaign_contact_record_id
                """.formatted(targetStatus, contactCheck);
    }

    /** PROCESSING callback whose call was placed (a contact carries its id): COMPLETED. */
    static final String STUCK_CALLBACK_PLACED_SQL = stuckCallbackReset("COMPLETED", "EXISTS");

    /**
     * PROCESSING callback with no contact: the call was never placed OR Twilio accepted it and the instance died
     * before the contact INSERT - indistinguishable (double-dial risk). Owner decision: FAILED, never PENDING, so the
     * customer is never called twice; a supervisor re-schedules manually (FAILED allowed by V154).
     * For a campaign callback the linked {@code campaign_contact} (set to DIALING with {@code dialing_agent_id = NULL}
     * by the executor, so the DIALING reaper above never sees it) is released in the SAME statement, by the DIALING
     * reaper's rule for "the call may have been placed": NO_ANSWER with {@code max(retry delay, 5 min)}
     * ({@code MAY_HAVE_BEEN_PLACED_MIN_DELAY_MINUTES}), NOT_REACHED when the
     * attempts are exhausted, never PENDING / CALLBACK. Only a record still DIALING without an owner is touched.
     */
    static final String STUCK_CALLBACK_NEVER_PLACED_SQL = """
            WITH failed AS (
            """ + stuckCallbackReset("FAILED", "NOT EXISTS") + """
            ), released AS (
                UPDATE campaign_contact cc
                   SET status = CASE WHEN cc.attempt_count >= c.max_attempts THEN 'NOT_REACHED' ELSE 'NO_ANSWER' END,
                       next_attempt_at = CASE WHEN cc.attempt_count >= c.max_attempts THEN NULL
                                              ELSE NOW() + (GREATEST(c.retry_delay_minutes, %d) * INTERVAL '1 minute') END,
                       dialing_agent_id = NULL,
                       updated_at = NOW()
                  FROM failed f, campaign c
                 WHERE cc.record_id = f.campaign_contact_record_id
                   AND cc.campaign_id = f.campaign_id
                   AND cc.tenant_id = f.tenant_id
                   AND c.campaign_id = cc.campaign_id
                   AND cc.status = 'DIALING'
                   AND cc.dialing_agent_id IS NULL
                RETURNING cc.record_id
            )
            SELECT 'F' AS kind, f.callback_id, f.agent_id FROM failed f
            UNION ALL
            SELECT 'R', r.record_id, NULL FROM released r
            """.formatted(ProgressiveDialerServiceImpl.MAY_HAVE_BEEN_PLACED_MIN_DELAY_MINUTES);

    /**
     * BE-265. Params: tenant, staleMinutes (twice: record and contact recency). Release of a campaign record left
     * DIALING without an owner after its callback finished; see the class comment for the conditions. The contact
     * lookup uses idx_contact_callback_id (V040). The callback lookup deliberately does not filter
     * {@code is_deleted} (a soft-deleted finished callback still proves the dial), so the partial index
     * idx_scheduled_callback_cc_record (V054) is not usable; the candidate set (stale DIALING without owner) is
     * normally empty, so no new index / migration.
     */
    static final String RELEASE_AFTER_FINISHED_CALLBACK_SQL = """
            UPDATE campaign_contact cc
               SET status = CASE WHEN cc.attempt_count >= c.max_attempts THEN 'NOT_REACHED' ELSE 'NO_ANSWER' END,
                   next_attempt_at = CASE WHEN cc.attempt_count >= c.max_attempts THEN NULL
                                          ELSE NOW() + (GREATEST(c.retry_delay_minutes,
                                                                 CASE WHEN EXISTS (SELECT 1 FROM scheduled_callback s2
                                                                                     JOIN contact k2 ON k2.tenant_id = s2.tenant_id
                                                                                                    AND k2.callback_id = s2.callback_id
                                                                                    WHERE s2.tenant_id = cc.tenant_id
                                                                                      AND s2.campaign_contact_record_id = cc.record_id
                                                                                      AND s2.campaign_id = cc.campaign_id
                                                                                      AND s2.updated_at >= cc.last_attempt_at)
                                                                      THEN 0 ELSE %d END) * INTERVAL '1 minute') END,
                   dialing_agent_id = NULL,
                   updated_at = NOW()
              FROM campaign c
             WHERE c.campaign_id = cc.campaign_id
               AND c.tenant_id = cc.tenant_id
               AND cc.tenant_id = ?::uuid
               AND cc.status = 'DIALING'
               AND cc.dialing_agent_id IS NULL
               AND cc.last_attempt_at IS NOT NULL
               AND cc.updated_at < NOW() - (? * INTERVAL '1 minute')
               AND EXISTS (SELECT 1 FROM scheduled_callback s
                            WHERE s.tenant_id = cc.tenant_id
                              AND s.campaign_contact_record_id = cc.record_id
                              AND s.campaign_id = cc.campaign_id
                              AND s.status IN ('COMPLETED', 'FAILED', 'CANCELLED')
                              AND s.updated_at >= cc.last_attempt_at)
               AND NOT EXISTS (SELECT 1 FROM scheduled_callback s
                                WHERE s.tenant_id = cc.tenant_id
                                  AND s.campaign_contact_record_id = cc.record_id
                                  AND s.status IN ('PENDING', 'PROCESSING')
                                  AND s.is_deleted = FALSE)
               AND NOT EXISTS (SELECT 1 FROM scheduled_callback s
                                 JOIN contact k ON k.tenant_id = s.tenant_id AND k.callback_id = s.callback_id
                                WHERE s.tenant_id = cc.tenant_id
                                  AND s.campaign_contact_record_id = cc.record_id
                                  AND s.campaign_id = cc.campaign_id
                                  AND s.updated_at >= cc.last_attempt_at
                                  AND (k.status IN (%s)
                                       OR COALESCE(k.ended_at, k.updated_at, k.started_at)
                                          >= NOW() - (? * INTERVAL '1 minute')))
            RETURNING cc.record_id
            """.formatted(ProgressiveDialerServiceImpl.MAY_HAVE_BEEN_PLACED_MIN_DELAY_MINUTES,
            OccupiedSlot.AGENT_LOAD_STATUSES_SQL);

    private final TenantService tenantService;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final LockSkipMetrics metrics;
    private final int staleAfterMinutes;
    /** BE-237: never below 5 min, i.e. always well above the callback reservation TTL (2 min). */
    private final int callbackStaleAfterMinutes;

    OrphanedDialingReaper(TenantService tenantService, JdbcTemplate jdbcTemplate,
                          PlatformTransactionManager transactionManager, LockSkipMetrics metrics,
                          @Value("${dialer.dialing-reaper.stale-after-minutes:10}") int staleAfterMinutes) {
        this.tenantService = tenantService;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.metrics = metrics;
        this.staleAfterMinutes = Math.max(2, staleAfterMinutes);
        this.callbackStaleAfterMinutes = Math.max(5, staleAfterMinutes);
    }

    /**
     * Interval 5 min (fixedDelay). {@code lockAtLeastFor} = 0.8 x interval (PT4M), {@code lockAtMostFor} = 3 x interval
     * (PT15M) - the rules of BE-172.
     */
    @SchedulerLock(name = "OrphanedDialingReaper_reapOrphanedDialing",
            lockAtMostFor = "${shedlock.dialing-reaper.at-most-for:PT15M}",
            lockAtLeastFor = "${shedlock.dialing-reaper.at-least-for:PT4M}")
    @Scheduled(fixedDelayString = "${dialer.dialing-reaper.interval-ms:300000}")
    public void reapOrphanedDialing() {
        List<Tenant> tenants = tenantService.getActiveTenants();
        int total = 0;
        for (Tenant tenant : tenants) {
            TenantContext.setTenantId(tenant.getId());
            try {
                total += reapForTenant(tenant.getId());
            } catch (Exception e) {
                log.error("[DialingReaper] Błąd dla tenanta {}: {}", tenant.getId(), e.getMessage(), e);
            }
            try {
                total += reapStuckCallbacksForTenant(tenant.getId());
            } catch (Exception e) {
                log.error("[DialingReaper] Błąd resetu callbacków PROCESSING dla tenanta {}: {}", tenant.getId(),
                        e.getMessage(), e);
            }
            // BE-265: after the PROCESSING reset, so a callback just settled to COMPLETED is already visible here
            try {
                total += reapRecordsOfFinishedCallbacksForTenant(tenant.getId());
            } catch (Exception e) {
                log.error("[DialingReaper] Błąd zwalniania rekordów po zakończonych callbackach dla tenanta {}: {}",
                        tenant.getId(), e.getMessage(), e);
            } finally {
                TenantContext.clear();
            }
        }
        if (total > 0) {
            log.warn("[DialingReaper] Odzyskano {} osieroconych rekordów DIALING / zawieszonych callbacków PROCESSING", total);
        }
    }

    /**
     * BE-237: resets callbacks stuck in PROCESSING (see the class comment). One short transaction per tenant
     * ({@code set_tenant_context} is transaction-local, RLS).
     *
     * @return number of callbacks reset for the tenant
     */
    int reapStuckCallbacksForTenant(UUID tenantId) {
        Integer reset = transactionTemplate.execute(status -> {
            jdbcTemplate.queryForRowSet("SELECT set_tenant_context(?::uuid)", tenantId.toString());
            // Two statements in one READ COMMITTED transaction are consistent: they have disjoint predicates
            // (EXISTS vs NOT EXISTS of the same contact lookup) and the first one moves its rows out of PROCESSING,
            // so a contact inserted between them is seen by the second NOT EXISTS and the row is left alone.
            int placed = jdbcTemplate.queryForList(STUCK_CALLBACK_PLACED_SQL, tenantId.toString(),
                    callbackStaleAfterMinutes).size();
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(STUCK_CALLBACK_NEVER_PLACED_SQL,
                    tenantId.toString(), callbackStaleAfterMinutes);
            List<Map<String, Object>> failed = rows.stream().filter(r -> "F".equals(r.get("kind"))).toList();
            int released = rows.size() - failed.size();
            // ids only - no phone numbers / names (PII)
            for (Map<String, Object> row : failed) {
                log.warn("[DialingReaper] tenant={}: callback {} (agent {}) zawieszony w PROCESSING > {} min bez "
                        + "kontaktu - FAILED (bez automatycznego ponowienia, wymaga ręcznego zaplanowania)",
                        tenantId, row.get("callback_id"), row.get("agent_id"), callbackStaleAfterMinutes);
            }
            if (placed > 0) {
                log.warn("[DialingReaper] tenant={}: {} callbacków PROCESSING z wykonanym połączeniem -> COMPLETED",
                        tenantId, placed);
            }
            if (released > 0) {
                log.warn("[DialingReaper] tenant={}: {} rekordów kampanii zwolnionych z DIALING po zawieszonym "
                        + "callbacku (NO_ANSWER/NOT_REACHED wg reguły reapera DIALING)", tenantId, released);
                metrics.recordDialingReaped(LockSkipMetrics.SOURCE_CALLBACK, released);
            }
            metrics.recordCallbackReset(LockSkipMetrics.OUTCOME_COMPLETED, placed);
            metrics.recordCallbackReset(LockSkipMetrics.OUTCOME_FAILED, failed.size());
            return placed + failed.size();
        });
        return reset == null ? 0 : reset;
    }

    /**
     * BE-265: releases campaign records left DIALING (no owner) after their callback finished (see the class comment).
     * One short transaction per tenant ({@code set_tenant_context} is transaction-local, RLS); the metric is recorded
     * after the commit.
     *
     * @return number of records released for the tenant
     */
    int reapRecordsOfFinishedCallbacksForTenant(UUID tenantId) {
        List<Map<String, Object>> released = transactionTemplate.execute(status -> {
            jdbcTemplate.queryForRowSet("SELECT set_tenant_context(?::uuid)", tenantId.toString());
            return jdbcTemplate.queryForList(RELEASE_AFTER_FINISHED_CALLBACK_SQL, tenantId.toString(),
                    callbackStaleAfterMinutes, callbackStaleAfterMinutes);
        });
        if (released == null || released.isEmpty()) {
            return 0;
        }
        // record ids only - no phone numbers / names (PII)
        log.warn("[DialingReaper] tenant={}: {} rekordów kampanii zwolnionych z DIALING po zakończonym callbacku "
                + "(NO_ANSWER/NOT_REACHED, bez PENDING): {}", tenantId, released.size(),
                released.stream().map(r -> r.get("record_id")).toList());
        metrics.recordDialingReaped(LockSkipMetrics.SOURCE_CALLBACK_COMPLETED, released.size());
        return released.size();
    }

    /** Records moved out of DIALING in one tenant pass, split by the metric source. */
    private record ReapedCounts(int manual, int dialer) {
        int total() {
            return manual + dialer;
        }
    }

    /** @return number of records moved out of DIALING for the tenant */
    int reapForTenant(UUID tenantId) {
        ReapedCounts counts = transactionTemplate.execute(status -> {
            jdbcTemplate.queryForRowSet("SELECT set_tenant_context(?::uuid)", tenantId.toString());
            List<Map<String, Object>> placed = jdbcTemplate.queryForList(PLACED_CLOSED_SQL, tenantId.toString(),
                    staleAfterMinutes);
            List<Map<String, Object>> never = jdbcTemplate.queryForList(NO_CONTACT_SQL, tenantId.toString(),
                    staleAfterMinutes);
            if (placed.size() + never.size() > 0) {
                log.warn("[DialingReaper] tenant={}: {} po wykonanym połączeniu, {} bez kontaktu (mogło wyjść) - "
                        + "wszystkie NO_ANSWER/NOT_REACHED, bez PENDING", tenantId, placed.size(), never.size());
            }
            int manual = countManual(placed) + countManual(never);
            return new ReapedCounts(manual, placed.size() + never.size() - manual);
        });
        if (counts == null || counts.total() == 0) {
            return 0;
        }
        // metrics only after the commit (a rolled-back reap must not be counted)
        metrics.recordDialingReaped(LockSkipMetrics.SOURCE_MANUAL, counts.manual());
        metrics.recordDialingReaped(LockSkipMetrics.SOURCE_DIALER, counts.dialer());
        return counts.total();
    }

    private static int countManual(List<Map<String, Object>> rows) {
        return (int) rows.stream().filter(r -> Boolean.TRUE.equals(r.get("manual"))).count();
    }
}
