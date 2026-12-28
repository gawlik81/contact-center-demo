package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.repository.TenantAwareRepository;
import com.contactcenter.security.TenantContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Access to {@code agent_mobile_device} (V171). The table has FORCE ROW LEVEL SECURITY, so EVERY method takes the
 * tenant explicitly and sets {@code app.current_tenant_id} for the transaction ({@code set_tenant_context}, i.e.
 * {@code set_config(..., true)}) before touching it: the callers include paths with no {@code TenantContext}
 * (public {@code /api/auth/refresh}, scheduled jobs, session-close hooks on worker threads), where a missing GUC would
 * silently return 0 rows and make a live device look non-existent (review DB-125, M1). All methods require an active
 * transaction (the service opens it).
 *
 * <p>Device liveness (ADR-18): the device is valid only while its refresh family ({@code auth_session_id} =
 * {@code refresh_token.session_id}, or {@code token_id} of a family older than V152) has a not revoked, not expired
 * row. {@code refresh_token} is global (no RLS), so the check is a plain {@code EXISTS} inside the same statement.
 * Queries by {@code auth_session_id} always carry {@code revoked_at IS NULL} so that they can use the partial index
 * {@code idx_amd_auth_session}.
 *
 * <p>The agent must also still be an ACTIVE, not deleted {@code AGENT} of the tenant ({@link #AGENT_ACTIVE}): a
 * deactivated, soft-deleted or re-roled agent keeps a live refresh family (refresh is refused by the user check, the
 * tokens are not revoked), so without this predicate a lost session-close hook would leave the device live for the
 * whole refresh TTL (review BE-350, M1). The predicate is part of every liveness read and of the dead-row sweeps
 * ({@code USER_DEAD}, {@code TENANT_DEAD}), as is the tenant flag {@link #TENANT_APP_ENABLED}; {@code app_user} is under the same row level security variable, which each
 * method sets first.
 */
@Repository
class AgentMobileDeviceRepository extends TenantAwareRepository {

    /** Family of the device has a live refresh token. Needs the parameter {@code :now}. */
    private static final String FAMILY_LIVE = """
            EXISTS (SELECT 1 FROM refresh_token rt
                    WHERE rt.user_id = d.user_id
                      AND (rt.session_id = d.auth_session_id OR rt.token_id = d.auth_session_id)
                      AND rt.is_revoked = FALSE AND rt.expires_at > :now)""";

    /** The owner is still an active, not deleted AGENT of the tenant of the device. */
    static final String AGENT_ACTIVE = """
            EXISTS (SELECT 1 FROM app_user u
                    WHERE u.user_id = d.user_id AND u.tenant_id = d.tenant_id
                      AND u.is_active = TRUE AND u.is_deleted = FALSE AND u.role = 'AGENT')""";

    /**
     * The tenant still has the mobile app switched on (BE-350, owner decision Q1). {@code tenant} is a global table (no
     * RLS). With the flag off every device of the tenant is dead even when the revocation hook failed; registration
     * stays refused (403) and the lazy sweeps below clean the rows up.
     */
    static final String TENANT_APP_ENABLED = """
            EXISTS (SELECT 1 FROM tenant t
                    WHERE t.tenant_id = d.tenant_id AND t.mobile_app_enabled = TRUE)""";

    static final String LIVE_ACTIVE_BASE = """
            SELECT d.* FROM agent_mobile_device d
            WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.revoked_at IS NULL
              AND\s""" + FAMILY_LIVE + " AND " + AGENT_ACTIVE + " AND " + TENANT_APP_ENABLED;

    /**
     * Statement 1 of a revocation: revokes the matching ACTIVE rows and returns the owner of every revoked row.
     * The switch back to the web channel is a SEPARATE statement ({@link #SWITCH_TO_WEB_SQL}) on purpose: under READ
     * COMMITTED a statement works on the snapshot taken at its start, so a single statement that revoked a device
     * and switched {@code voice_endpoint} could not see a {@code MOBILE} written by a concurrent
     * {@code PUT /voice-endpoint} that held the device row (BE-353, review BE-350 I1). The second statement takes a
     * fresh snapshot AFTER the wait for that device row, so it sees the committed {@code MOBILE} and undoes it.
     */
    private static final String REVOKE_TEMPLATE = """
            WITH revoked AS (
                UPDATE agent_mobile_device d SET revoked_at = :now, revoke_reason = :reason
                WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.revoked_at IS NULL AND (%s)
                RETURNING d.user_id, d.auth_session_id)
            SELECT user_id, auth_session_id FROM revoked""";

    /**
     * Statement 2: puts the given agents back on the web channel when they are left without an ACTIVE device (the
     * rows revoked by statement 1 are already visible as revoked in this transaction). Returns the users really
     * switched, so that the caller can notify exactly them.
     */
    private static final String SWITCH_TO_WEB_SQL = """
            WITH switched AS (
                UPDATE app_user u SET voice_endpoint = 'WEB', voice_endpoint_changed_at = :now
                WHERE u.tenant_id = CAST(:tenantId AS uuid) AND u.user_id = ANY(CAST(:ids AS uuid[]))
                  AND u.voice_endpoint <> 'WEB'
                  AND NOT EXISTS (SELECT 1 FROM agent_mobile_device a
                                  WHERE a.tenant_id = u.tenant_id AND a.user_id = u.user_id AND a.revoked_at IS NULL)
                RETURNING u.user_id)
            SELECT user_id FROM switched""";

    /** Users per {@link #SWITCH_TO_WEB_SQL} statement (a tenant-wide revocation can touch thousands of agents). */
    private static final int SWITCH_CHUNK = 1000;

    /** Mutable only for the chunk boundary test (package private setter); production uses {@link #SWITCH_CHUNK}. */
    private volatile int switchChunk = SWITCH_CHUNK;

    void setSwitchChunkForTest(int chunk) {
        if (chunk < 1) {
            throw new IllegalArgumentException("chunk must be >= 1");
        }
        this.switchChunk = chunk;
    }

    /**
     * Locks ONE live device row (FOR SHARE) and says whether it is still live. Used by the voice endpoint switch:
     * a concurrent revocation of the same device then waits for the switch to commit (and undoes it afterwards, see
     * {@link #REVOKE_TEMPLATE}), and a revocation that committed first makes this return empty. Same liveness
     * predicates as every other read.
     */
    private static final String LOCK_LIVE_DEVICE_SQL = """
            SELECT d.device_id FROM agent_mobile_device d
            WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.device_id = CAST(:deviceId AS uuid)
              AND d.user_id = CAST(:userId AS uuid) AND d.revoked_at IS NULL
              AND\s""" + FAMILY_LIVE + " AND " + AGENT_ACTIVE + " AND " + TENANT_APP_ENABLED + """

            FOR SHARE OF d""";

    static final String BOUND_TO_SESSION_SQL = """
            SELECT 1 FROM agent_mobile_device d
            WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.user_id = CAST(:userId AS uuid)
              AND d.auth_session_id = CAST(:sessionId AS uuid) AND d.revoked_at IS NULL
            LIMIT 1""";

    /**
     * The binding read of a refresh ROTATION (BE-354, review N1): the same row, but locked {@code FOR SHARE}, so that a
     * concurrent revocation of that device ({@code UPDATE agent_mobile_device ...}) waits until the rotation commits
     * and its {@link #closeFamilies} statement then SEES the refresh row the rotation inserted (otherwise the rotation
     * could insert a 30-day row after the revocation has looked at the family and the row would survive it).
     * {@code FOR SHARE}, not {@code FOR KEY SHARE}: the revocation's UPDATE does not touch a key column, so it would
     * not conflict with the weaker lock.
     *
     * <p>Lock order, explicitly: every writer takes the DEVICE row first and the refresh rows afterwards. Rotation:
     * this read (S on the device row), then UPDATE of the old refresh row and INSERT of the new one (callers must call
     * this BEFORE touching refresh rows). Revocation / registration: advisory locks (installation, then agent), then
     * UPDATE of the device row (X, waits for the rotation), then UPDATE of refresh rows in {@link #closeFamilies} /
     * {@link #extendRefreshFamily}. The rotation takes no advisory lock and never waits for a lock that a revocation
     * acquires before its device UPDATE, so no cycle. Not usable in a read-only transaction.
     */
    static final String BOUND_TO_SESSION_FOR_SHARE_SQL = BOUND_TO_SESSION_SQL + "\nFOR SHARE OF d";

    /** Which active rows a revocation targets; the fragments only reference {@code d} and named parameters. */
    enum Scope {
        USER("d.user_id = CAST(:userId AS uuid)"),
        /** One device of the agent (unregister). */
        USER_INSTALLATION("d.user_id = CAST(:userId AS uuid) AND d.installation_id = CAST(:installationId AS uuid)"),
        /** Rows bound to ONE refresh family of the agent (logout of one device); uses idx_amd_auth_session. */
        USER_SESSION("d.user_id = CAST(:userId AS uuid) AND d.auth_session_id = CAST(:sessionId AS uuid)"),
        /** Every row of the agent except the family kept (self-service password change). */
        USER_EXCEPT_SESSION("d.user_id = CAST(:userId AS uuid) "
                + "AND d.auth_session_id IS DISTINCT FROM CAST(:sessionId AS uuid)"),
        /** The agent's rows of other installations (a new registration replaces them). */
        USER_OTHER_INSTALLATIONS("d.user_id = CAST(:userId AS uuid) "
                + "AND d.installation_id <> CAST(:installationId AS uuid)"),
        /** Other agents' rows of the same phone (shared device). */
        INSTALLATION_OTHER_USERS("d.installation_id = CAST(:installationId AS uuid) "
                + "AND d.user_id <> CAST(:userId AS uuid)"),
        /** Rows of the agent bound to this family when the family is dead (lazy sweep on a refused refresh). */
        USER_SESSION_IF_DEAD("d.user_id = CAST(:userId AS uuid) AND d.auth_session_id = CAST(:sessionId AS uuid) "
                + "AND NOT " + FAMILY_LIVE),
        /**
         * Active rows of the agent whose family is dead or unknown, or whose owner is no longer an active AGENT (lazy
         * sweep on read).
         */
        USER_DEAD("d.user_id = CAST(:userId AS uuid) AND (d.auth_session_id IS NULL OR NOT " + FAMILY_LIVE
                + " OR NOT " + AGENT_ACTIVE
                + " OR NOT " + TENANT_APP_ENABLED + ")"),
        /** As {@link #USER_DEAD} for the whole tenant (retention sweep). */
        TENANT_DEAD("d.auth_session_id IS NULL OR NOT " + FAMILY_LIVE + " OR NOT " + AGENT_ACTIVE
                + " OR NOT " + TENANT_APP_ENABLED),
        TENANT("TRUE");

        private final String predicate;

        Scope(String predicate) {
            this.predicate = predicate;
        }
    }

    /** Result of a revocation statement. */
    record RevokeResult(int revoked, List<UUID> switchedUserIds, List<UUID> userIds, List<UUID> sessionIds) {

        static final RevokeResult NONE = new RevokeResult(0, List.of(), List.of(), List.of());

        int switchedToWeb() {
            return switchedUserIds.size();
        }
    }

    /**
     * Registration guard. Deliberately a native read (not {@code TenantService}): the same flag is part of the liveness
     * SQL ({@link #TENANT_APP_ENABLED}), so one source of truth, and a dependency of the device service on
     * {@code TenantService} would close a bean cycle (TenantServiceImpl -> MobileDeviceRevoker -> device service).
     */
    @Transactional
    boolean isMobileAppEnabled(UUID tenantId) {
        // tenant is a global table (no RLS); an unknown tenant means "not enabled"
        List<?> rows = em.createNativeQuery("SELECT mobile_app_enabled FROM tenant WHERE tenant_id = CAST(:t AS uuid)")
                .setParameter("t", tenantId.toString()).getResultList();
        return !rows.isEmpty() && Boolean.TRUE.equals(rows.get(0));
    }

    /** BE-357: ring-first ring timeout of the tenant (native read, tenant is a global table); default when unusable. */
    @Transactional
    int mobileRingTimeoutSeconds(UUID tenantId) {
        List<?> rows = em.createNativeQuery(
                        "SELECT mobile_ring_timeout_seconds FROM tenant WHERE tenant_id = CAST(:t AS uuid)")
                .setParameter("t", tenantId.toString()).getResultList();
        if (rows.isEmpty() || !(rows.get(0) instanceof Number n)) {
            return com.contactcenter.domain.tenant.Tenant.DEFAULT_MOBILE_RING_TIMEOUT_SECONDS;
        }
        int v = n.intValue();
        return v < com.contactcenter.domain.tenant.Tenant.MIN_MOBILE_RING_TIMEOUT_SECONDS
                || v > com.contactcenter.domain.tenant.Tenant.MAX_MOBILE_RING_TIMEOUT_SECONDS
                ? com.contactcenter.domain.tenant.Tenant.DEFAULT_MOBILE_RING_TIMEOUT_SECONDS : v;
    }

    /** BE-359: after-call work time of the tenant (native read, tenant is a global table); default when unusable. */
    @Transactional
    int mobileAfterContactSeconds(UUID tenantId) {
        List<?> rows = em.createNativeQuery(
                        "SELECT mobile_after_contact_seconds FROM tenant WHERE tenant_id = CAST(:t AS uuid)")
                .setParameter("t", tenantId.toString()).getResultList();
        if (rows.isEmpty() || !(rows.get(0) instanceof Number n)) {
            return Tenant.DEFAULT_MOBILE_AFTER_CONTACT_SECONDS;
        }
        int v = n.intValue();
        return v < Tenant.MIN_MOBILE_AFTER_CONTACT_SECONDS
                || v > Tenant.MAX_MOBILE_AFTER_CONTACT_SECONDS
                ? Tenant.DEFAULT_MOBILE_AFTER_CONTACT_SECONDS : v;
    }

    /** Default of {@code tenant.mobile_presence_max_silence_minutes} (V175) for an unreadable value. */
    private static final int DEFAULT_MAX_SILENCE_MINUTES =
            com.contactcenter.domain.tenant.Tenant.DEFAULT_MOBILE_PRESENCE_MAX_SILENCE_MINUTES;

    /**
     * BE-358: the agents of the tenant (among {@code userIds}) whose voice channel is {@code MOBILE}, with the state of
     * their device, in ONE statement (presence sweeper and routing, batch, no per-agent query). {@code liveDevice} =
     * an active row with a live refresh family (the same {@link #LIVE_ACTIVE_BASE} predicates); {@code fresh} = that
     * device's {@code last_seen_at} is younger than the tenant's {@code mobile_presence_max_silence_minutes}. Agents
     * on the WEB channel (or not active agents of the tenant) are not returned. Read only, sets the RLS variable from
     * the argument, so it works without a {@code TenantContext}. Uses {@code uq_amd_one_active_per_user}
     * (partial, {@code revoked_at IS NULL}).
     */
    @Transactional
    List<MobileAgentState> findMobileAgentStates(UUID tenantId, java.util.Collection<UUID> userIds, Instant now) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        setTenantContextInDb(tenantId);
        List<?> rows = em.createNativeQuery("""
                        SELECT u.user_id,
                               d.device_id IS NOT NULL AS live_device,
                               COALESCE(d.last_seen_at > CAST(:now AS timestamptz) - make_interval(
                                   mins => t.mobile_presence_max_silence_minutes), FALSE) AS fresh
                        FROM app_user u
                        JOIN tenant t ON t.tenant_id = u.tenant_id
                        LEFT JOIN agent_mobile_device d
                               ON d.tenant_id = u.tenant_id AND d.user_id = u.user_id AND d.revoked_at IS NULL
                              AND t.mobile_app_enabled = TRUE
                              AND\s""" + FAMILY_LIVE + """

                        WHERE u.tenant_id = CAST(:tenantId AS uuid) AND u.user_id IN (:userIds)
                          AND u.voice_endpoint = 'MOBILE'
                          AND u.is_active = TRUE AND u.is_deleted = FALSE AND u.role = 'AGENT'""")
                .setParameter("tenantId", tenantId.toString()).setParameter("now", now)
                .setParameter("userIds", userIds).getResultList();
        List<MobileAgentState> result = new java.util.ArrayList<>(rows.size());
        for (Object row : rows) {
            Object[] c = (Object[]) row;
            result.add(new MobileAgentState((UUID) c[0], Boolean.TRUE.equals(c[1]), Boolean.TRUE.equals(c[2])));
        }
        return result;
    }

    /**
     * BE-358: which of {@code userIds} are active agents of the tenant on the MOBILE voice channel (no device lookup).
     * Fallback of the presence sweeper and async routing when {@link #findMobileAgentStates} failed: they then skip
     * only these. A superset (no is_active / is_deleted / role filter), the safe direction for "skip these".
     */
    @Transactional
    List<UUID> findMobileChannelUserIds(UUID tenantId, java.util.Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        setTenantContextInDb(tenantId);
        List<?> rows = em.createNativeQuery("""
                        SELECT u.user_id FROM app_user u
                        WHERE u.tenant_id = CAST(:tenantId AS uuid) AND u.user_id IN (:userIds)
                          AND u.voice_endpoint = 'MOBILE'""")
                .setParameter("tenantId", tenantId.toString()).setParameter("userIds", userIds).getResultList();
        List<UUID> result = new java.util.ArrayList<>(rows.size());
        for (Object r : rows) {
            result.add((UUID) r);
        }
        return result;
    }

    /** BE-358: limit of silence (minutes) of the tenant; native read (global table), default when unusable. */
    @Transactional
    int mobilePresenceMaxSilenceMinutes(UUID tenantId) {
        List<?> rows = em.createNativeQuery(
                        "SELECT mobile_presence_max_silence_minutes FROM tenant WHERE tenant_id = CAST(:t AS uuid)")
                .setParameter("t", tenantId.toString()).getResultList();
        if (rows.isEmpty() || !(rows.get(0) instanceof Number n)) {
            return DEFAULT_MAX_SILENCE_MINUTES;
        }
        return n.intValue();
    }

    /** BE-358: is there an ACTIVE (not revoked) row of this installation of this agent (heartbeat 404 vs throttled). */
    @Transactional
    boolean existsActiveByInstallation(UUID tenantId, UUID userId, UUID installationId) {
        setTenantContextInDb(tenantId);
        return !em.createNativeQuery("""
                        SELECT 1 FROM agent_mobile_device d
                        WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.user_id = CAST(:userId AS uuid)
                          AND d.installation_id = CAST(:installationId AS uuid) AND d.revoked_at IS NULL""")
                .setParameter("tenantId", tenantId.toString()).setParameter("userId", userId.toString())
                .setParameter("installationId", installationId.toString()).setMaxResults(1).getResultList().isEmpty();
    }

    /**
     * Role of an ACTIVE, not deleted user of THIS tenant, or empty when the user is not visible in the tenant (other
     * tenant, SUPER_ADMIN, deleted, deactivated). The user/tenant match is checked before any device write.
     */
    @Transactional
    Optional<String> findActiveUserRole(UUID tenantId, UUID userId) {
        setTenantContextInDb(tenantId);
        List<?> rows = em.createNativeQuery("""
                        SELECT role FROM app_user
                        WHERE user_id = CAST(:u AS uuid) AND tenant_id = CAST(:t AS uuid)
                          AND is_active = TRUE AND is_deleted = FALSE""")
                .setParameter("u", userId.toString()).setParameter("t", tenantId.toString()).getResultList();
        return rows.isEmpty() ? Optional.empty() : Optional.of((String) rows.get(0));
    }

    /** Serialises registrations touching the same phone or the same agent (tenant-scoped keys). */
    @Transactional
    void lockRegistration(UUID tenantId, UUID installationId, UUID userId) {
        // fixed order (installation, then agent) keeps concurrent registrations deadlock free
        advisoryLock("amd:installation:" + tenantId + ":" + installationId);
        lockAgent(tenantId, userId);
    }

    /**
     * The per-agent registry lock ({@code amd:user:{tenant}:{user}}, transaction scoped). Taken by registration (after
     * the installation lock) and by the voice endpoint switch (BE-353), so the two never interleave for one agent.
     * Lock order across the module: installation, then agent registry, then the assignment lock
     * ({@code AgentAssignmentLock}), then row locks.
     */
    @Transactional
    void lockAgent(UUID tenantId, UUID userId) {
        advisoryLock(agentLockKey(tenantId, userId));
    }

    /** Text hashed by the per-agent registry lock (shared with the bounded variant in {@code VoiceEndpointRepository}). */
    static String agentLockKey(UUID tenantId, UUID userId) {
        return "amd:user:" + tenantId + ":" + userId;
    }

    /**
     * Registration of a device resets a STALE {@code MOBILE} (owner decision 2026-12-23, ADR-18 "the last conscious
     * takeover wins"): the caller decides that the agent had no live device before this registration; the column is
     * then put back on {@code WEB} so that the agent has to choose the phone consciously. Runs AFTER the revocations
     * of the registration (device row first, then {@code app_user}: the order of the sweeps) and under the agent lock.
     *
     * @return whether the column was changed (the caller sends the event)
     */
    @Transactional
    boolean resetStaleMobile(UUID tenantId, UUID userId, Instant now) {
        setTenantContextInDb(tenantId);
        return em.createNativeQuery("""
                        UPDATE app_user SET voice_endpoint = 'WEB', voice_endpoint_changed_at = :now
                        WHERE tenant_id = CAST(:tenantId AS uuid) AND user_id = CAST(:userId AS uuid)
                          AND voice_endpoint = 'MOBILE'""")
                .setParameter("tenantId", tenantId.toString()).setParameter("userId", userId.toString())
                .setParameter("now", now).executeUpdate() > 0;
    }

    /** See {@link #LOCK_LIVE_DEVICE_SQL}. @return true when the device is still live and now row-locked */
    @Transactional
    boolean lockLiveDevice(UUID tenantId, UUID userId, UUID deviceId, Instant now) {
        setTenantContextInDb(tenantId);
        return !em.createNativeQuery(LOCK_LIVE_DEVICE_SQL)
                .setParameter("tenantId", tenantId.toString()).setParameter("deviceId", deviceId.toString())
                .setParameter("userId", userId.toString()).setParameter("now", now).getResultList().isEmpty();
    }

    private void advisoryLock(String key) {
        em.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) l")
                .setParameter("key", key).getSingleResult();
    }

    @Transactional
    Optional<AgentMobileDevice> findByInstallation(UUID tenantId, UUID userId, UUID installationId) {
        setTenantContextInDb(tenantId);
        List<AgentMobileDevice> rows = em.createQuery("""
                        SELECT d FROM AgentMobileDevice d
                        WHERE d.tenantId = :t AND d.userId = :u AND d.installationId = :i""", AgentMobileDevice.class)
                .setParameter("t", tenantId).setParameter("u", userId).setParameter("i", installationId)
                .getResultList();
        return rows.stream().findFirst();
    }

    /** The agent's active device whose refresh family is alive (at most one: uq_amd_one_active_per_user). */
    @Transactional
    Optional<AgentMobileDevice> findLiveActiveByUser(UUID tenantId, UUID userId, Instant now) {
        setTenantContextInDb(tenantId);
        return liveList(LIVE_ACTIVE_BASE + " AND d.user_id = CAST(:userId AS uuid)", tenantId, now,
                "userId", userId.toString()).stream().findFirst();
    }

    @Transactional
    Optional<AgentMobileDevice> findLiveActiveByInstallation(UUID tenantId, UUID userId, UUID installationId,
                                                             Instant now) {
        setTenantContextInDb(tenantId);
        return liveList(LIVE_ACTIVE_BASE + " AND d.user_id = CAST(:userId AS uuid) "
                        + "AND d.installation_id = CAST(:installationId AS uuid)", tenantId, now,
                "userId", userId.toString(), "installationId", installationId.toString()).stream().findFirst();
    }

    /**
     * One keyset page (ordered by {@code device_id}, rows after {@code afterDeviceId}) of the tenant's live devices.
     * There is deliberately no unbounded variant: a tenant may have thousands of agents.
     */
    @Transactional
    List<AgentMobileDevice> findLiveActiveByTenant(UUID tenantId, UUID afterDeviceId, int limit, Instant now) {
        setTenantContextInDb(tenantId);
        if (afterDeviceId == null) {
            return liveList(LIVE_ACTIVE_BASE + " ORDER BY d.device_id LIMIT " + limit, tenantId, now);
        }
        return liveList(LIVE_ACTIVE_BASE + " AND d.device_id > CAST(:after AS uuid) ORDER BY d.device_id LIMIT "
                + limit, tenantId, now, "after", afterDeviceId.toString());
    }

    /**
     * Cheap probe (partial unique index {@code uq_amd_one_active_per_user}): does the agent have ANY active row,
     * live or not? Lets a read-only caller skip the sweep write when there is nothing to sweep.
     */
    @Transactional
    boolean existsActiveByUser(UUID tenantId, UUID userId) {
        setTenantContextInDb(tenantId);
        return !em.createNativeQuery("""
                        SELECT 1 FROM agent_mobile_device d
                        WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.user_id = CAST(:userId AS uuid)
                          AND d.revoked_at IS NULL LIMIT 1""")
                .setParameter("tenantId", tenantId.toString()).setParameter("userId", userId.toString())
                .getResultList().isEmpty();
    }

    /** Is the refresh family ({@code sid}, or {@code token_id} of a pre-V152 family) of the user alive right now? */
    @Transactional
    boolean isFamilyLive(UUID userId, UUID sessionId, Instant now) {
        return !em.createNativeQuery("""
                        SELECT 1 FROM refresh_token rt
                        WHERE rt.user_id = CAST(:userId AS uuid)
                          AND (rt.session_id = CAST(:sid AS uuid) OR rt.token_id = CAST(:sid AS uuid))
                          AND rt.is_revoked = FALSE AND rt.expires_at > :now LIMIT 1""")
                .setParameter("userId", userId.toString()).setParameter("sid", sessionId.toString())
                .setParameter("now", now).getResultList().isEmpty();
    }

    /**
     * BE-354: raises the expiry of the live rows of the refresh family to {@code newExpiresAt} (never lowers it).
     * {@code refresh_token} is global (no RLS); the tenant column is still part of the match.
     *
     * @return number of rows updated
     */
    @Transactional
    int extendRefreshFamily(UUID tenantId, UUID userId, UUID sessionId, Instant now, Instant newExpiresAt) {
        return em.createNativeQuery("""
                        UPDATE refresh_token SET expires_at = :exp
                        WHERE user_id = CAST(:userId AS uuid) AND tenant_id = CAST(:tenantId AS uuid)
                          AND (session_id = CAST(:sid AS uuid) OR token_id = CAST(:sid AS uuid))
                          AND is_revoked = FALSE AND expires_at > :now AND expires_at < :exp""")
                .setParameter("exp", newExpiresAt).setParameter("now", now).setParameter("userId", userId.toString())
                .setParameter("tenantId", tenantId.toString()).setParameter("sid", sessionId.toString())
                .executeUpdate();
    }

    @SuppressWarnings("unchecked")
    private List<AgentMobileDevice> liveList(String sql, UUID tenantId, Instant now, String... extraParams) {
        jakarta.persistence.Query q = em.createNativeQuery(sql, AgentMobileDevice.class)
                .setParameter("tenantId", tenantId.toString()).setParameter("now", now);
        for (int i = 0; i < extraParams.length; i += 2) {
            q.setParameter(extraParams[i], extraParams[i + 1]);
        }
        return q.getResultList();
    }

    /** True when an ACTIVE device of the agent is bound to the refresh family (partial index idx_amd_auth_session). */
    @Transactional
    boolean existsActiveBoundToSession(UUID tenantId, UUID userId, UUID sessionId) {
        setTenantContextInDb(tenantId);
        return !em.createNativeQuery(BOUND_TO_SESSION_SQL)
                .setParameter("tenantId", tenantId.toString()).setParameter("userId", userId.toString())
                .setParameter("sessionId", sessionId.toString()).getResultList().isEmpty();
    }

    /** As {@link #existsActiveBoundToSession} but locks the device row {@code FOR SHARE} (rotation, see the SQL). */
    @Transactional
    boolean lockActiveBoundToSession(UUID tenantId, UUID userId, UUID sessionId) {
        setTenantContextInDb(tenantId);
        return !em.createNativeQuery(BOUND_TO_SESSION_FOR_SHARE_SQL)
                .setParameter("tenantId", tenantId.toString()).setParameter("userId", userId.toString())
                .setParameter("sessionId", sessionId.toString()).getResultList().isEmpty();
    }

    /** New row; the tenant of the entity must be the tenant of the call and of the context (when there is one). */
    @Transactional
    AgentMobileDevice insert(UUID tenantId, AgentMobileDevice device) {
        guardTenant(tenantId, device);
        setTenantContextInDb(tenantId);
        em.persist(device);
        em.flush();
        return device;
    }

    /** Persists the changes of a managed row (after {@link AgentMobileDevice#refresh}). */
    @Transactional
    AgentMobileDevice update(UUID tenantId, AgentMobileDevice device) {
        guardTenant(tenantId, device);
        setTenantContextInDb(tenantId);
        em.flush();
        return device;
    }

    private void guardTenant(UUID tenantId, AgentMobileDevice device) {
        if (!tenantId.equals(device.getTenantId())) {
            throw new CrossTenantAccessException(device.getId(), tenantId, device.getTenantId());
        }
        if (TenantContext.getTenantIdOrNull() != null) {
            assertSameTenant(device.getTenantId(), device.getId());
        }
    }

    /**
     * Revokes the active rows matching {@code scope}. {@code userId}, {@code installationId} and {@code sessionId} may
     * be {@code null} when the scope does not use them.
     */
    @Transactional
    RevokeResult revoke(Scope scope, UUID tenantId, UUID userId, UUID installationId, UUID sessionId, String reason,
                        boolean switchEndpoint, Instant now) {
        if (reason == null || reason.length() > MobileDeviceRevokeReasons.MAX_LENGTH) {
            throw new IllegalArgumentException("revoke reason must be 1.." + MobileDeviceRevokeReasons.MAX_LENGTH
                    + " characters");
        }
        setTenantContextInDb(tenantId);
        jakarta.persistence.Query q = em.createNativeQuery(REVOKE_TEMPLATE.formatted(scope.predicate))
                .setParameter("tenantId", tenantId.toString()).setParameter("now", now)
                .setParameter("reason", reason);
        bindIfUsed(q, scope.predicate, "userId", userId);
        bindIfUsed(q, scope.predicate, "installationId", installationId);
        bindIfUsed(q, scope.predicate, "sessionId", sessionId);
        List<?> rows = q.getResultList();
        if (rows.isEmpty()) {
            return RevokeResult.NONE;
        }
        // statement 1 returns (user_id, auth_session_id) of every revoked row
        java.util.LinkedHashSet<UUID> users = new java.util.LinkedHashSet<>();
        java.util.LinkedHashSet<UUID> sessions = new java.util.LinkedHashSet<>();
        for (Object row : rows) {
            Object[] cols = (Object[]) row;
            users.add(UUID.fromString(cols[0].toString()));
            if (cols[1] != null) {
                sessions.add(UUID.fromString(cols[1].toString()));
            }
        }
        List<UUID> userList = List.copyOf(users);
        List<UUID> sessionList = List.copyOf(sessions);
        if (!switchEndpoint) {
            return new RevokeResult(rows.size(), List.of(), userList, sessionList);
        }
        List<String> ids = userList.stream().map(UUID::toString).toList();
        List<UUID> switched = new java.util.ArrayList<>();
        int step = switchChunk;
        for (int from = 0; from < ids.size(); from += step) {
            List<String> chunk = ids.subList(from, Math.min(ids.size(), from + step));
            for (Object id : em.createNativeQuery(SWITCH_TO_WEB_SQL)
                    .setParameter("tenantId", tenantId.toString()).setParameter("now", now)
                    .setParameter("ids", "{" + String.join(",", chunk) + "}").getResultList()) {
                switched.add(UUID.fromString(id.toString()));
            }
        }
        return new RevokeResult(rows.size(), List.copyOf(switched), userList, sessionList);
    }

    /** Matches no family (the all-zero UUID is never generated). */
    private static final UUID NO_SESSION = new UUID(0L, 0L);

    /**
     * BE-354 (review S1): the refresh families of the devices just revoked. {@code endSession = true} (the tenant
     * switched the mobile app off) revokes the family rows: the phone's login ends at once. {@code false} (replaced,
     * unregistered, swept) only DEMOTES them: {@code expires_at = LEAST(expires_at, demoteTo)}, i.e. the web TTL
     * instead of the granted mobile one. A family is left alone when another ACTIVE device is still bound to it
     * (this includes devices revoked in the same transaction: they are already visible as revoked) or when it is
     * {@code keepSessionId} (the family being registered right now, whose device row is written after the revocations).
     * {@code refresh_token} is global (no RLS); the device read inside is under the tenant variable set by
     * {@link #revoke}. Chunked like the endpoint switch.
     *
     * @return number of refresh rows changed
     */
    @Transactional
    int closeFamilies(UUID tenantId, List<UUID> userIds, List<UUID> sessionIds, UUID keepSessionId,
                      boolean endSession, Instant now, Instant demoteTo) {
        if (sessionIds.isEmpty()) {
            return 0;
        }
        setTenantContextInDb(tenantId);
        String change = endSession ? "is_revoked = TRUE" : "expires_at = :demoteTo";
        String guard = endSession ? "" : " AND rt.expires_at > :demoteTo";
        String sql = "UPDATE refresh_token rt SET " + change + """

                WHERE rt.tenant_id = CAST(:tenantId AS uuid)
                  AND rt.user_id = ANY (CAST(:users AS uuid[]))
                  AND (rt.session_id = ANY (CAST(:sids AS uuid[])) OR rt.token_id = ANY (CAST(:sids AS uuid[])))
                  AND rt.is_revoked = FALSE AND rt.expires_at > :now
                  AND rt.session_id IS DISTINCT FROM CAST(:keep AS uuid) AND rt.token_id <> CAST(:keep AS uuid)
                  AND NOT EXISTS (SELECT 1 FROM agent_mobile_device d
                                  WHERE d.tenant_id = rt.tenant_id AND d.user_id = rt.user_id
                                    AND d.revoked_at IS NULL
                                    AND (d.auth_session_id = rt.session_id OR d.auth_session_id = rt.token_id))"""
                + guard;
        String users = "{" + userIds.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",")) + "}";
        int changed = 0;
        int step = switchChunk;
        for (int from = 0; from < sessionIds.size(); from += step) {
            String sids = "{" + sessionIds.subList(from, Math.min(sessionIds.size(), from + step)).stream()
                    .map(UUID::toString).collect(java.util.stream.Collectors.joining(",")) + "}";
            jakarta.persistence.Query q = em.createNativeQuery(sql)
                    .setParameter("tenantId", tenantId.toString()).setParameter("users", users)
                    .setParameter("sids", sids).setParameter("now", now)
                    .setParameter("keep", (keepSessionId == null ? NO_SESSION : keepSessionId).toString());
            if (!endSession) {
                q.setParameter("demoteTo", demoteTo);
            }
            changed += q.executeUpdate();
        }
        return changed;
    }

    private static void bindIfUsed(jakarta.persistence.Query q, String predicate, String name, UUID value) {
        if (predicate.contains(":" + name)) {
            if (value == null) {
                throw new IllegalArgumentException("parameter " + name + " is required for this scope");
            }
            q.setParameter(name, value.toString());
        }
    }

    /**
     * {@code last_seen_at} write throttled IN the statement: only rows not seen since {@code threshold}. Returns
     * whether a row was written.
     */
    @Transactional
    boolean touchLastSeen(UUID tenantId, UUID userId, UUID installationId, Instant now, Instant threshold) {
        setTenantContextInDb(tenantId);
        return em.createNativeQuery("""
                        UPDATE agent_mobile_device SET last_seen_at = :now
                        WHERE tenant_id = CAST(:tenantId AS uuid) AND user_id = CAST(:userId AS uuid)
                          AND installation_id = CAST(:installationId AS uuid) AND revoked_at IS NULL
                          AND (last_seen_at IS NULL OR last_seen_at < :threshold)""")
                .setParameter("now", now).setParameter("threshold", threshold)
                .setParameter("tenantId", tenantId.toString()).setParameter("userId", userId.toString())
                .setParameter("installationId", installationId.toString()).executeUpdate() > 0;
    }

    /** Retention: hard-deletes rows revoked before {@code cutoff}. */
    @Transactional
    int deleteRevokedBefore(UUID tenantId, Instant cutoff) {
        setTenantContextInDb(tenantId);
        return em.createNativeQuery("""
                        DELETE FROM agent_mobile_device
                        WHERE tenant_id = CAST(:tenantId AS uuid) AND revoked_at IS NOT NULL AND revoked_at < :cutoff""")
                .setParameter("tenantId", tenantId.toString()).setParameter("cutoff", cutoff).executeUpdate();
    }
}
