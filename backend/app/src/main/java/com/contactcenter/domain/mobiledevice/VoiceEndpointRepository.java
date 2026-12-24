package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.contact.OccupiedSlot;
import com.contactcenter.domain.exception.AgentLockTimeoutException;
import com.contactcenter.domain.repository.TenantAwareRepository;
import com.contactcenter.infrastructure.lock.AgentAssignmentLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The agent's voice channel columns of {@code app_user} (V171: {@code voice_endpoint},
 * {@code voice_endpoint_changed_at}), BE-353. Native SQL on purpose (BE-350 keeps these columns out of the
 * {@code AppUser} entity, so no stale entity can overwrite them). Every method sets the tenant for row level
 * security first and needs an active transaction.
 */
@Repository
class VoiceEndpointRepository extends TenantAwareRepository {

    /** Column values of one agent. */
    record Row(VoiceEndpoint endpoint, Instant changedAt) {
    }

    private final JdbcTemplate jdbcTemplate;
    private final long agentLockTimeoutMs;
    private final long registryLockTimeoutMs;

    /**
     * @param agentLockTimeoutMs    the same bound as the routing and dialer paths (BE-230 S5)
     * @param registryLockTimeoutMs bound of the wait for the registry lock {@code amd:user} (a registration holds it
     *                              for the length of its transaction, a few statements)
     */
    @org.springframework.beans.factory.annotation.Autowired
    VoiceEndpointRepository(JdbcTemplate jdbcTemplate,
                            @Value("${agent-assignment.lock-timeout-ms:500}") long agentLockTimeoutMs,
                            @Value("${mobile-device.registry-lock-timeout-ms:2000}") long registryLockTimeoutMs) {
        this.jdbcTemplate = jdbcTemplate;
        this.agentLockTimeoutMs = agentLockTimeoutMs;
        this.registryLockTimeoutMs = registryLockTimeoutMs;
    }

    VoiceEndpointRepository(JdbcTemplate jdbcTemplate, long agentLockTimeoutMs) {
        this(jdbcTemplate, agentLockTimeoutMs, 2000);
    }

    /**
     * The per-agent registry lock ({@code amd:user}, same key as registration) with a BOUNDED wait: a stuck holder
     * would otherwise pin one pool connection per waiting GET/PUT. Savepoint-based, the transaction stays usable.
     *
     * @throws AgentLockTimeoutException the lock was held longer than the bound (nothing written)
     */
    @Transactional
    void lockAgentBounded(UUID tenantId, UUID userId) {
        if (!AgentAssignmentLock.tryAcquireKey(jdbcTemplate, AgentMobileDeviceRepository.agentLockKey(tenantId,
                userId), registryLockTimeoutMs)) {
            throw new AgentLockTimeoutException("Agent jest chwilowo zajęty inną operacją - spróbuj ponownie");
        }
    }

    /** The column pair of an ACTIVE, not deleted agent of THIS tenant; empty for anybody else. */
    @Transactional
    Optional<Row> find(UUID tenantId, UUID userId) {
        setTenantContextInDb(tenantId);
        List<?> rows = em.createNativeQuery("""
                        SELECT voice_endpoint, voice_endpoint_changed_at FROM app_user
                        WHERE user_id = CAST(:u AS uuid) AND tenant_id = CAST(:t AS uuid)
                          AND is_active = TRUE AND is_deleted = FALSE AND role = 'AGENT'""")
                .setParameter("u", userId.toString()).setParameter("t", tenantId.toString()).getResultList();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Object[] cols = (Object[]) rows.get(0);
        Instant changedAt = cols[1] == null ? null : toInstant(cols[1]);
        return Optional.of(new Row(VoiceEndpoint.fromColumn((String) cols[0]), changedAt));
    }

    /**
     * Writes the channel when it differs from {@code target}. {@code changedAt} must already be truncated to
     * microseconds (the event carries the same value).
     *
     * @return whether a row was changed
     */
    @Transactional
    boolean update(UUID tenantId, UUID userId, VoiceEndpoint target, Instant changedAt) {
        setTenantContextInDb(tenantId);
        return em.createNativeQuery("""
                        UPDATE app_user SET voice_endpoint = :target, voice_endpoint_changed_at = :at
                        WHERE user_id = CAST(:u AS uuid) AND tenant_id = CAST(:t AS uuid)
                          AND voice_endpoint <> :target""")
                .setParameter("target", target.name()).setParameter("at", changedAt)
                .setParameter("u", userId.toString()).setParameter("t", tenantId.toString()).executeUpdate() > 0;
    }

    /**
     * Takes the per-agent assignment lock (bounded wait) and, UNDER it, asks whether the agent holds a voice load:
     * an open PHONE contact (ringing, active, on hold, an own outbound dial), a DIALING dialer record or a
     * callback being placed ({@link OccupiedSlot#VOICE_LOAD_CONDITION_SQL}, the predicate of routing and dialer).
     * The lock lives until the end of the transaction, so a call cannot be routed to the agent between this probe
     * and the write that follows.
     *
     * @throws AgentLockTimeoutException another transaction held the lock longer than the bound (nothing written)
     */
    @Transactional
    boolean hasVoiceLoadUnderLock(UUID tenantId, UUID userId) {
        setTenantContextInDb(tenantId);
        if (!AgentAssignmentLock.tryAcquire(jdbcTemplate, tenantId, userId, agentLockTimeoutMs)) {
            throw new AgentLockTimeoutException("Agent jest chwilowo zajęty inną operacją - spróbuj ponownie");
        }
        return OccupiedSlot.hasVoiceLoad(jdbcTemplate, tenantId, userId);
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Instant i) {
            return i;
        }
        if (value instanceof java.sql.Timestamp t) {
            return t.toInstant();
        }
        if (value instanceof java.time.OffsetDateTime o) {
            return o.toInstant();
        }
        throw new IllegalStateException("Unexpected timestamp type " + value.getClass());
    }
}
