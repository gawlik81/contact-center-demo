package com.contactcenter.domain.contact;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

/**
 * Single place for the contact-status sets that count against an agent (BE-156 / BE-207).
 *
 * <ul>
 *   <li>{@link #STATUSES_SQL} - the BE-156 async slot: {@code ASSIGNED} (routed, not yet accepted), {@code ACTIVE},
 *       {@code ON_HOLD}. A QUEUED async contact is waiting for an agent and holds no slot.</li>
 *   <li>{@link #AGENT_LOAD_STATUSES_SQL} - the general agent load (SKILL_BASED least-loaded, soft-delete guard):
 *       the slot set PLUS {@code QUEUED}. Outbound agent calls are inserted as {@code QUEUED} WITH
 *       {@code agent_id} set (Twilio/Mock adapters) and stay so until ACTIVE, so a QUEUED row with
 *       {@code agent_id = X} is an agent-owned outbound dial that really occupies the agent. Only valid in
 *       queries filtered by {@code agent_id}.</li>
 *   <li>{@link #IN_PROGRESS_STATUSES_SQL} - "active contact" in tenant/queue scope (BE-224): every contact that is
 *       not terminal and still has work attached - {@code QUEUED} (waiting or dialing), {@code ASSIGNED} (routed,
 *       ringing, not yet accepted), {@code ACTIVE}, {@code ON_HOLD}. Same members as the agent load set but
 *       a DIFFERENT meaning: it counts contacts, not an agent's load, so it needs no {@code agent_id} filter.</li>
 * </ul>
 */
public final class OccupiedSlot {

    /** BE-156 async slot statuses; SQL fragment for {@code status IN (...)} (compile-time constant). */
    public static final String STATUSES_SQL = "'ASSIGNED', 'ACTIVE', 'ON_HOLD'";

    /** Agent load statuses = slot statuses + QUEUED (agent-owned outbound dial); use only with an agent_id filter. */
    public static final String AGENT_LOAD_STATUSES_SQL = "'QUEUED', " + STATUSES_SQL;

    /**
     * Contacts in progress within a tenant or a queue (BE-224); SQL fragment for {@code status IN (...)}.
     *
     * <p>Used by the tenant "active contacts" counter ({@code ContactRepository#countActiveContactsByTenantId}:
     * admin metrics) and the queue deactivation guard ({@code QueueRepository#hasActiveContacts}). Both ask
     * "is there any live contact here?", so a contact waiting in the queue ({@code QUEUED}) and a routed-but-not-yet
     * -accepted one ({@code ASSIGNED}) must count as well - omitting {@code ASSIGNED} (the pre-BE-224 state) let
     * a queue with a ringing contact be deactivated and under-reported live contacts in the panels.
     * Deliberately kept as a separate constant from {@link #AGENT_LOAD_STATUSES_SQL} (equal value today) so the two
     * meanings can diverge without a silent behaviour change in the other one.
     */
    public static final String IN_PROGRESS_STATUSES_SQL = AGENT_LOAD_STATUSES_SQL;

    /** BE-360: {@code channel_metadata} key that marks a contact inserted BEFORE its call is created. */
    public static final String DIAL_RESERVATION_KEY = "dial_reservation";

    /** BE-360: value of {@link #DIAL_RESERVATION_KEY} set by the ad hoc call path. */
    public static final String DIAL_RESERVATION_AD_HOC = "AD_HOC";

    /** BE-360: age after which an ad hoc reservation without any CallSid is treated as abandoned. */
    public static final int DIAL_RESERVATION_TTL_SECONDS = 120;

    /**
     * BE-360 (alias {@code c}): an ad hoc reservation whose call was never created - the instance died between the
     * contact INSERT and the provider request. All conditions are required, so age alone never releases anything:
     * <ul>
     *   <li>marked as a reservation (only the ad hoc path writes the marker; dialer, callback and inbound contacts
     *       never match) and still {@code QUEUED} (no answer, no leg, no outcome);</li>
     *   <li>no {@code sip_call_id}. A live instance writes it right after the provider created the call (or closes the
     *       contact with ERROR), far within the TTL (the provider client gives up in under a minute). If the instance
     *       died after the provider accepted the call, the status callback URL carries the contact id and the first
     *       callback writes the CallSid;</li>
     *   <li>older than {@link #DIAL_RESERVATION_TTL_SECONDS}.</li>
     * </ul>
     * Residual case: the instance dies after the provider accepted the call AND none of its status callbacks ever
     * arrives. No agent can be connected to such a call (the agent joins only on a callback).
     */
    public static final String ORPHANED_DIAL_RESERVATION_SQL = "c.status = 'QUEUED'"
            + " AND COALESCE(c.channel_metadata->>'" + DIAL_RESERVATION_KEY + "', '') = '" + DIAL_RESERVATION_AD_HOC + "'"
            + " AND COALESCE(c.channel_metadata->>'sip_call_id', '') = ''"
            + " AND c.queued_at IS NOT NULL"
            + " AND c.queued_at < NOW() - INTERVAL '" + DIAL_RESERVATION_TTL_SECONDS + " seconds'";

    /**
     * BE-230: contact half of "the agent holds a voice (PHONE) load" (alias {@code c}): an open contact
     * ({@link #AGENT_LOAD_STATUSES_SQL}) on the PHONE channel
     * ({@code contact.channel} is NOT NULL since V007 - there are no channel-less rows, so no {@code IS NULL} branch;
     * BE-240). Must be combined with {@code c.agent_id} / {@code c.tenant_id} filters.
     */
    public static final String VOICE_CONTACT_LOAD_SQL = "c.status IN (" + AGENT_LOAD_STATUSES_SQL + ")"
            + " AND c.channel = 'PHONE' AND NOT (" + ORPHANED_DIAL_RESERVATION_SQL + ")";

    /**
     * BE-230: dialer half of the voice load (alias {@code d}, table {@code campaign_contact}): a record in
     * {@code DIALING} (a call about to be created). Combine with {@code d.dialing_agent_id} / {@code d.tenant_id}.
     */
    public static final String VOICE_DIALING_LOAD_SQL = "d.status = 'DIALING'";

    /**
     * BE-237: how long a {@code PROCESSING} callback reserves its agent. A callback leaves no other visible trace
     * between the gate ({@code checkAgentVoiceFree}, lock released at commit) and the contact INSERT that
     * {@code TwilioTelephonyAdapter#initiateCall} does only AFTER the Twilio REST call - so for that window the
     * {@code PROCESSING} row itself is the reservation. 120 s = far above a normal Twilio RTT (hundreds of ms to a few
     * seconds) and above the SDK's own HTTP timeouts, yet short enough that a crashed instance blocks the agent
     * for 2 minutes at most (the row is reset later by {@code OrphanedDialingReaper}, which waits much longer than
     * this TTL so it never resets a call that is merely slow). A compile-time constant on purpose: it is part of the
     * shared SQL fragment, so routing, the dialer and the callback gate cannot be configured apart.
     */
    public static final int CALLBACK_RESERVATION_TTL_SECONDS = 120;

    /**
     * BE-237: callback half of the voice load (alias {@code s}, table {@code scheduled_callback}): a callback in
     * {@code PROCESSING} (taken by the executor, call about to be placed) whose {@code updated_at} (bumped by the
     * PENDING to PROCESSING transition) is within {@link #CALLBACK_RESERVATION_TTL_SECONDS}. {@code is_deleted}
     * matches the partial index {@code idx_scheduled_callback_agent_status (tenant_id, agent_id, status)}.
     * Combine with {@code s.agent_id} / {@code s.tenant_id}.
     */
    public static final String VOICE_CALLBACK_LOAD_SQL = "s.status = 'PROCESSING' AND s.is_deleted = FALSE"
            + " AND s.updated_at > NOW() - INTERVAL '" + CALLBACK_RESERVATION_TTL_SECONDS + " seconds'";

    /**
     * BE-230: the ONE predicate "agent holds a voice load" (boolean expression, 7 positional parameters, see
     * {@link #voiceLoadParams}). Every writer that must respect agent exclusivity builds its SQL from this fragment:
     * routing ({@link #VOICE_LOAD_EXISTS_SQL}), the progressive dialer ({@code AGENT_STILL_FREE_SQL}) and the batch
     * probe of the routing engine ({@link #VOICE_LOAD_AGENTS_SQL}) - so the predicate cannot drift between them.
     */
    public static final String VOICE_LOAD_CONDITION_SQL =
            "(EXISTS (SELECT 1 FROM contact c WHERE c.agent_id = ?::uuid AND c.tenant_id = ?::uuid AND "
                    + VOICE_CONTACT_LOAD_SQL + ")"
                    + " OR EXISTS (SELECT 1 FROM campaign_contact d WHERE d.tenant_id = ?::uuid"
                    + " AND d.dialing_agent_id = ?::uuid AND " + VOICE_DIALING_LOAD_SQL + ")"
                    // BE-237: a callback being placed. The last parameter is the callback asking (null = none), so a
                    // callback's own gate does not see its own PROCESSING row; NULL-safe: IS DISTINCT FROM.
                    + " OR EXISTS (SELECT 1 FROM scheduled_callback s WHERE s.tenant_id = ?::uuid"
                    + " AND s.agent_id = ?::uuid AND " + VOICE_CALLBACK_LOAD_SQL
                    + " AND s.callback_id IS DISTINCT FROM ?::uuid))";

    /**
     * BE-230: single-agent voice load probe, TRUE = busy. Parameters: {@link #voiceLoadParams}. MUST be evaluated
     * while holding the per-agent advisory lock ({@code AgentAssignmentLock}), otherwise it is only a hint.
     */
    public static final String VOICE_LOAD_EXISTS_SQL = "SELECT " + VOICE_LOAD_CONDITION_SQL;

    /**
     * BE-230 S7: batch form of the same predicate for the routing engine - agent ids (from the candidate list) that
     * hold a voice load. Named parameters {@code :tenantId}, {@code :agentIds}. A cheap pre-filter only; the lock +
     * {@link #VOICE_LOAD_EXISTS_SQL} at write time stays the guarantee.
     */
    public static final String VOICE_LOAD_AGENTS_SQL =
            "SELECT c.agent_id FROM contact c WHERE c.tenant_id = CAST(:tenantId AS uuid)"
                    + " AND c.agent_id IN (:agentIds) AND " + VOICE_CONTACT_LOAD_SQL
                    + " UNION SELECT d.dialing_agent_id FROM campaign_contact d"
                    + " WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.dialing_agent_id IN (:agentIds)"
                    + " AND " + VOICE_DIALING_LOAD_SQL
                    + " UNION SELECT s.agent_id FROM scheduled_callback s"
                    + " WHERE s.tenant_id = CAST(:tenantId AS uuid) AND s.agent_id IN (:agentIds)"
                    + " AND " + VOICE_CALLBACK_LOAD_SQL;

    /** Parameters of {@link #VOICE_LOAD_CONDITION_SQL} / {@link #VOICE_LOAD_EXISTS_SQL}, in the order of the {@code ?}. */
    public static Object[] voiceLoadParams(UUID agentId, UUID tenantId) {
        return voiceLoadParams(agentId, tenantId, null);
    }

    /**
     * Same, for a callback's own gate: {@code excludeCallbackId} is the callback asking - its own PROCESSING row does
     * not count (BE-237); {@code null} = no exclusion (routing, dialer, manual dial).
     */
    public static Object[] voiceLoadParams(UUID agentId, UUID tenantId, UUID excludeCallbackId) {
        String agent = agentId.toString();
        String tenant = tenantId.toString();
        String excluded = excludeCallbackId == null ? null : excludeCallbackId.toString();
        return new Object[]{agent, tenant, tenant, agent, tenant, agent, excluded};
    }

    /** {@link #VOICE_LOAD_EXISTS_SQL} on the connection of the current transaction; call under the agent lock. */
    public static boolean hasVoiceLoad(JdbcTemplate jdbcTemplate, UUID tenantId, UUID agentId) {
        return hasVoiceLoad(jdbcTemplate, tenantId, agentId, null);
    }

    /** As above, ignoring the PROCESSING reservation of {@code excludeCallbackId} (a callback's own gate). */
    public static boolean hasVoiceLoad(JdbcTemplate jdbcTemplate, UUID tenantId, UUID agentId,
                                       UUID excludeCallbackId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(VOICE_LOAD_EXISTS_SQL, Boolean.class,
                voiceLoadParams(agentId, tenantId, excludeCallbackId)));
    }

    private OccupiedSlot() {
    }
}
