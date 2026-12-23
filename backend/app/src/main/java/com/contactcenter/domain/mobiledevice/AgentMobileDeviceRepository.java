package com.contactcenter.domain.mobiledevice;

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
     * Revokes the matching ACTIVE rows and (when {@code :switchEndpoint}) puts agents left without an active device
     * back on the web channel, all in ONE statement. Returns (revoked rows, switched users). The agent keeps
     * {@code MOBILE} only while another active device remains (the NOT EXISTS excludes the rows revoked here, which
     * the statement snapshot still sees as active).
     */
    private static final String REVOKE_TEMPLATE = """
            WITH revoked AS (
                UPDATE agent_mobile_device d SET revoked_at = :now, revoke_reason = :reason
                WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.revoked_at IS NULL AND (%s)
                RETURNING d.device_id, d.user_id),
            switched AS (
                UPDATE app_user u SET voice_endpoint = 'WEB', voice_endpoint_changed_at = :now
                WHERE CAST(:switchEndpoint AS boolean) AND u.tenant_id = CAST(:tenantId AS uuid)
                  AND u.voice_endpoint <> 'WEB' AND u.user_id IN (SELECT user_id FROM revoked)
                  AND NOT EXISTS (SELECT 1 FROM agent_mobile_device a
                                  WHERE a.tenant_id = u.tenant_id AND a.user_id = u.user_id AND a.revoked_at IS NULL
                                    AND a.device_id NOT IN (SELECT device_id FROM revoked))
                RETURNING 1)
            SELECT (SELECT count(*) FROM revoked), (SELECT count(*) FROM switched)""";

    static final String BOUND_TO_SESSION_SQL = """
            SELECT 1 FROM agent_mobile_device d
            WHERE d.tenant_id = CAST(:tenantId AS uuid) AND d.user_id = CAST(:userId AS uuid)
              AND d.auth_session_id = CAST(:sessionId AS uuid) AND d.revoked_at IS NULL
            LIMIT 1""";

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
    record RevokeResult(int revoked, int switchedToWeb) {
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
        advisoryLock("amd:user:" + tenantId + ":" + userId);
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
                .setParameter("reason", reason).setParameter("switchEndpoint", switchEndpoint);
        bindIfUsed(q, scope.predicate, "userId", userId);
        bindIfUsed(q, scope.predicate, "installationId", installationId);
        bindIfUsed(q, scope.predicate, "sessionId", sessionId);
        Object[] counts = (Object[]) q.getSingleResult();
        return new RevokeResult(((Number) counts[0]).intValue(), ((Number) counts[1]).intValue());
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
