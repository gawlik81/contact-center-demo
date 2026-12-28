package com.contactcenter.domain.aftercontact;

import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndedEvent;
import com.contactcenter.domain.telephony.ringfirst.AgentLegOutcome;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Server-side {@code AFTER_CONTACT} and the automatic return to {@code AVAILABLE} of agents on the PHONE (EPIC-36,
 * BE-359; owner decision 2026-12-28). A phone may have no running JS, so for the MOBILE channel the server makes the
 * transitions the browser would make by itself; the WEB path is untouched.
 *
 * <h2>Who is "MOBILE"</h2>
 * By the call's actual leg, never by the {@code voice_endpoint} column (it can change mid-call):
 * <ul>
 *   <li>ring-first: the agent leg itself exists only for a MOBILE address ({@link AgentLegEndedEvent});</li>
 *   <li>calls that are dialled to the agent without ring-first (manual / dialer / callback, resolver of BE-355):
 *       the dial site records the address it really used ({@link #recordCallLeg}).</li>
 * </ul>
 *
 * <h2>Transitions (one {@code agent.status.changed} per transition)</h2>
 * <pre>
 * ring-first leg ENDED / COMPLETED   BUSY -> AFTER_CONTACT (compare-and-set), return scheduled after the tenant ACW time
 *                                    ACW time 0: BUSY -> AVAILABLE directly (AFTER_CONTACT is skipped, one event)
 * dialer ended a call (AVAILABLE/BUSY -> AFTER_CONTACT by the handler)   return scheduled, only for a phone leg
 * ACW time elapsed                   AFTER_CONTACT -> AVAILABLE only if status AND status_changed_at are unchanged
 * </pre>
 * BUSY on answer is NOT done here (ring-first does it, BE-356). The disposition stays pending in
 * {@code GET /api/agent/me/active-contacts} regardless of the agent's status (it is derived from the contact).
 *
 * <h2>Safety</h2>
 * Every write is a compare-and-set, so BREAK / OFFLINE set meanwhile (by hand, by a planned break, by the presence
 * sweeper) and a newer call are never overridden, and two instances can race freely. When the return cannot be
 * scheduled (Redis down) the agent goes straight to AVAILABLE rather than being parked in AFTER_CONTACT for good.
 *
 * <p>Multi-tenancy: tenant passed explicitly; {@code TenantContext} is set for the duration of each write and the
 * previous context restored (listener runs on the webhook thread, the job on the scheduler thread).
 */
@Slf4j
@Service
public class MobileAfterContactService {

    /**
     * An entry still failing this long after its latest possible due time ({@code since} + the maximum ACW time) is
     * dropped (the agent can always change status by hand). Measured from the immutable {@code since}, NOT from the
     * score: {@code retryLater} keeps moving the score, which would make a poison entry immortal.
     */
    static final Duration MAX_RETRY_AGE = Duration.ofHours(1);
    /** A failing entry is retried after this delay (its score is moved, so it does not block the entries behind it). */
    static final Duration RETRY_DELAY = Duration.ofSeconds(30);

    private final AfterContactReturnQueue queue;
    private final UserService userService;
    private final MobileDeviceService mobileDevices;
    private final MobileAfterContactMetrics metrics;
    private final Clock clock;

    @Autowired
    public MobileAfterContactService(AfterContactReturnQueue queue, @Lazy UserService userService,
                                     MobileDeviceService mobileDevices, MobileAfterContactMetrics metrics) {
        this(queue, userService, mobileDevices, metrics, Clock.systemUTC());
    }

    public MobileAfterContactService(AfterContactReturnQueue queue, UserService userService, MobileDeviceService mobileDevices,
                              MobileAfterContactMetrics metrics, Clock clock) {
        this.queue = queue;
        this.userService = userService;
        this.mobileDevices = mobileDevices;
        this.metrics = metrics;
        this.clock = clock;
    }

    // =========================================================================
    // Trigger 1: the ring-first leg ended after the agent answered
    // =========================================================================

    /**
     * The agent's phone leg ended after the conversation ({@code COMPLETED}: the agent hung up, the customer hung up
     * and the server ended the leg, or the call was transferred away and the conference ended). Other outcomes mean
     * the agent never took the call (BE-357 handles them) and never became BUSY.
     */
    @EventListener
    public void onAgentLegEnded(AgentLegEndedEvent event) {
        if (event.outcome() != AgentLegOutcome.COMPLETED || event.tenantId() == null || event.agentId() == null) {
            return;
        }
        try {
            onMobileCallEnded(event.tenantId(), event.agentId());
        } catch (RuntimeException e) {
            // never break the ring-first callback: the agent stays BUSY, the presence sweeper's orphan rule and the
            // agent's own status change are the safety net
            log.error("[AfterContact] Obsługa końca rozmowy agenta mobilnego nie powiodła się: tenant={}, agentId={}, "
                    + "error={}", event.tenantId(), event.agentId(), e.getMessage(), e);
        }
    }

    /**
     * BUSY -> AFTER_CONTACT (or straight to AVAILABLE for ACW time 0), then the scheduling of the return. The status is
     * written FIRST and the return scheduled only after that committed, so the job can never see an entry for a period
     * that does not exist yet (it would drop it as obsolete and strand the agent). When the scheduling then fails the
     * agent is returned at once instead of being parked in AFTER_CONTACT.
     *
     * <p>Known race (ring-first): BUSY is written by the {@code in-progress} callback in its own transaction; a
     * {@code completed} callback of a very short call on another thread may arrive before that commit and find the
     * agent AVAILABLE. Nothing is changed then (logged at WARN, counted in {@code mobile.aftercontact.not_busy}); the
     * agent stays BUSY until the presence sweeper's orphan rule or their own status change.
     */
    void onMobileCallEnded(UUID tenantId, UUID agentId) {
        int acwSeconds = acwSeconds(tenantId);
        Instant at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        UserStatus target = acwSeconds > 0 ? UserStatus.AFTER_CONTACT : UserStatus.AVAILABLE;
        boolean moved = inTenant(tenantId, () -> userService.endMobileCall(agentId, tenantId, target, at));
        if (!moved) {
            metrics.callEnded("skipped");
            metrics.notBusy();
            log.warn("[AfterContact] Koniec rozmowy agenta mobilnego pominięty - agent nie jest BUSY (BREAK/OFFLINE albo "
                    + "wyścig completed przed BUSY): tenant={}, agentId={}, target={}", tenantId, agentId, target);
            return;
        }
        if (target == UserStatus.AFTER_CONTACT) {
            scheduleReturnOrReturnNow(tenantId, agentId, at, at.plusSeconds(acwSeconds));
        }
        metrics.callEnded(target == UserStatus.AFTER_CONTACT ? "after_contact" : "available");
        log.info("[AfterContact] Koniec rozmowy agenta mobilnego: tenant={}, agentId={}, target={}, acwSeconds={}",
                tenantId, agentId, target, acwSeconds);
    }

    /** Schedules the return; when that fails, returns the agent immediately (never parked in AFTER_CONTACT). */
    private void scheduleReturnOrReturnNow(UUID tenantId, UUID agentId, Instant since, Instant dueAt) {
        try {
            queue.schedule(tenantId, agentId, since, dueAt);
        } catch (RuntimeException e) {
            metrics.scheduleFailed();
            log.error("[AfterContact] Nie udało się zaplanować powrotu - agent wraca od razu na AVAILABLE: tenant={}, "
                    + "agentId={}, error={}", tenantId, agentId, e.getMessage(), e);
            try {
                inTenant(tenantId, () -> userService.returnFromAfterContact(agentId, tenantId, since, clock.instant()));
            } catch (RuntimeException ex) {
                log.error("[AfterContact] Natychmiastowy powrót po błędzie planowania nie powiódł się (agent zostaje w "
                        + "AFTER_CONTACT do ręcznej zmiany): tenant={}, agentId={}, error={}", tenantId, agentId,
                        ex.getMessage(), ex);
            }
        }
    }

    // =========================================================================
    // Trigger 2: campaign (dialer) calls, which do not go through ring-first
    // =========================================================================

    /**
     * Called by the site that dials the agent's leg, with the call it belongs to ({@code callId}) and the address it
     * actually used ({@code mobile} = the agent's phone). The marker is bound to THAT call: {@link
     * #onAfterContactStarted} honours it only for the same call, so a marker left by a manual call (nobody consumes
     * it) can never schedule a return for a later campaign call, e.g. after the agent switched to the browser. A dial
     * to the browser deletes the agent's marker. Best effort: a Redis failure only means no automatic return.
     *
     * <p>Scope: ring-first covers queue-routed phone calls ({@code RoutingServiceImpl}); the progressive dialer and
     * callbacks dial through {@code initiateCall} and do NOT use ring-first (BE-433 will add that). Manual and callback
     * calls to a phone get their server-side BUSY / AFTER_CONTACT with ring-first in BE-360 / BE-433; until then only
     * the dialer's own AFTER_CONTACT transition receives the automatic return. If ring-first ever covers a campaign
     * call, whichever compare-and-set (this service or the dialer handler) runs first wins and the other is a no-op;
     * when the dialer wins without a marker no return is scheduled.
     */
    public void recordCallLeg(UUID tenantId, UUID agentId, String callId, boolean mobile) {
        try {
            queue.markCallLeg(tenantId, agentId, callId, mobile);
        } catch (RuntimeException e) {
            log.warn("[AfterContact] Nie udało się zapisać znacznika nogi agenta: agentId={}, error={}", agentId,
                    e.getMessage());
        }
    }

    /**
     * The campaign dialer handler has just moved the agent to AFTER_CONTACT at the end of call {@code callId}; when that
     * very call was dialled to the phone, the return is scheduled so that the agent is not parked there for good. The
     * scheduling runs AFTER the surrounding transaction commits (the handler is {@code @Transactional}; an earlier
     * entry could be picked up by the job before the status is visible and dropped as obsolete). The "return at once"
     * fallback of a failed scheduling therefore runs inside {@code afterCommit}, where it must not join the finished
     * transaction: {@code UserService.returnFromAfterContact} is {@code REQUIRES_NEW}. Never throws.
     *
     * @param since the {@code status_changed_at} of the AFTER_CONTACT period that path wrote
     */
    public void onAfterContactStarted(UUID tenantId, UUID agentId, String callId, Instant since) {
        try {
            if (!queue.consumeMobileCallMark(tenantId, agentId, callId)) {
                return; // a WEB call, or a marker of another call: the browser user ends their own ACW
            }
            Instant stamp = since.truncatedTo(ChronoUnit.MICROS);
            Instant dueAt = stamp.plusSeconds(acwSeconds(tenantId));
            runAfterCommit(() -> {
                scheduleReturnOrReturnNow(tenantId, agentId, stamp, dueAt);
                log.info("[AfterContact] Powrót po ACW zaplanowany dla połączenia kampanijnego: tenant={}, agentId={}",
                        tenantId, agentId);
            });
        } catch (RuntimeException e) {
            metrics.scheduleFailed();
            log.error("[AfterContact] Nie udało się zaplanować powrotu po połączeniu kampanijnym: tenant={}, "
                    + "agentId={}, error={}", tenantId, agentId, e.getMessage(), e);
        }
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    // =========================================================================
    // The automatic return
    // =========================================================================

    /**
     * One pass of the return job: every due entry is applied by a compare-and-set pinned to the AFTER_CONTACT period it
     * was created for. An applied or obsolete entry is removed; a failed one stays for the next pass (until
     * {@link #MAX_RETRY_AGE}). One failing entry never stops the pass.
     *
     * @return the number of agents returned to AVAILABLE
     */
    public int returnDue(int batchSize) {
        Instant now = clock.instant();
        List<AfterContactReturnQueue.Entry> due = queue.due(now, batchSize);
        int returned = 0;
        for (AfterContactReturnQueue.Entry entry : due) {
            try {
                boolean applied = inTenant(entry.tenantId(),
                        () -> userService.returnFromAfterContact(entry.agentId(), entry.tenantId(), entry.since(),
                                clock.instant()));
                queue.remove(entry);
                if (applied) {
                    returned++;
                    metrics.autoReturned();
                } else {
                    metrics.returnSkipped();
                }
            } catch (RuntimeException e) {
                metrics.returnFailed();
                boolean tooOld = entry.since().plusSeconds(Tenant.MAX_MOBILE_AFTER_CONTACT_SECONDS).plus(MAX_RETRY_AGE)
                        .isBefore(now);
                log.error("[AfterContact] Powrót po ACW nie powiódł się ({}): tenant={}, agentId={}, error={}",
                        tooOld ? "porzucam wpis" : "ponowię", entry.tenantId(), entry.agentId(), e.getMessage(), e);
                if (tooOld) {
                    metrics.dropped();
                    removeQuietly(entry);
                } else {
                    // push it behind the healthy entries: failing entries must not starve the batch
                    retryQuietly(entry, now.plus(RETRY_DELAY));
                }
            }
        }
        return returned;
    }

    // =========================================================================

    private int acwSeconds(UUID tenantId) {
        try {
            return mobileDevices.mobileAfterContactSeconds(tenantId);
        } catch (RuntimeException e) {
            log.warn("[AfterContact] Nie udało się odczytać czasu ACW tenanta - używam domyślnego: tenant={}, error={}",
                    tenantId, e.getMessage());
            return Tenant.DEFAULT_MOBILE_AFTER_CONTACT_SECONDS;
        }
    }

    private <T> T inTenant(UUID tenantId, Supplier<T> action) {
        TenantContext.Snapshot previous = TenantContext.snapshot();
        TenantContext.clear();
        TenantContext.setTenantId(tenantId);
        try {
            return action.get();
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    private void retryQuietly(AfterContactReturnQueue.Entry entry, Instant retryAt) {
        try {
            queue.retryLater(entry, retryAt);
        } catch (RuntimeException e) {
            log.warn("[AfterContact] Nie udało się przesunąć nieudanego wpisu powrotu: agentId={}, error={}",
                    entry.agentId(), e.getMessage());
        }
    }

    private void removeQuietly(AfterContactReturnQueue.Entry entry) {
        try {
            queue.remove(entry);
        } catch (RuntimeException e) {
            log.warn("[AfterContact] Nie udało się usunąć wpisu powrotu: agentId={}, error={}", entry.agentId(),
                    e.getMessage());
        }
    }
}
