package com.contactcenter.domain.idempotency;

import com.contactcenter.domain.repository.TenantAwareRepository;
import com.contactcenter.infrastructure.json.JsonMappers;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Native access to {@code idempotency_key} (BE-391, V169). Every write runs in a transaction of its own
 * ({@code REQUIRES_NEW}) so that the reservation is committed, and visible to other requests and instances, BEFORE the
 * side effect starts, whatever transaction the caller is in.
 */
@Repository
public class IdempotencyKeyRepository extends TenantAwareRepository {

    private static final ObjectMapper JSON = JsonMappers.legacy();
    private static final TypeReference<Map<String, String>> REF = new TypeReference<>() {};

    /**
     * Inserts the key as IN_PROGRESS. When the primary key already exists, the row is taken over only if it has
     * expired (then it is a new life of the key); a live row is left untouched and nothing is returned.
     */
    private static final String RESERVE_SQL = """
            INSERT INTO idempotency_key AS k
                   (tenant_id, user_id, operation, idempotency_key, request_hash, state, expires_at)
            VALUES (CAST(:tenantId AS uuid), CAST(:userId AS uuid), :operation, :key, :hash, 'IN_PROGRESS',
                    NOW() + make_interval(secs => :ttlSeconds))
            ON CONFLICT (tenant_id, user_id, operation, idempotency_key) DO UPDATE SET
                request_hash = EXCLUDED.request_hash, state = 'IN_PROGRESS', response_ref = NULL,
                created_at = NOW(), updated_at = NOW(), expires_at = EXCLUDED.expires_at
            WHERE k.expires_at <= NOW()
            RETURNING 1
            """;

    private static final String FIND_SQL = """
            SELECT request_hash, state, CAST(response_ref AS text), EXTRACT(EPOCH FROM (NOW() - updated_at))
            FROM idempotency_key
            WHERE tenant_id = CAST(:tenantId AS uuid) AND user_id = CAST(:userId AS uuid)
              AND operation = :operation AND idempotency_key = :key AND expires_at > NOW()
            """;

    /** @return true when this call reserved the key (the caller may perform the side effect) */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean reserve(IdempotencyScope scope, long ttlSeconds) {
        assertSameTenant(scope.tenantId());
        setTenantContextInDb(scope.tenantId());
        return !em.createNativeQuery(RESERVE_SQL)
                .setParameter("tenantId", scope.tenantId().toString())
                .setParameter("userId", scope.userId().toString())
                .setParameter("operation", scope.operation())
                .setParameter("key", scope.key())
                .setParameter("hash", scope.requestHash())
                .setParameter("ttlSeconds", (double) ttlSeconds)
                .getResultList().isEmpty();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    Optional<IdempotencyRecord> find(IdempotencyScope scope) {
        assertSameTenant(scope.tenantId());
        setTenantContextInDb(scope.tenantId());
        var rows = em.createNativeQuery(FIND_SQL)
                .setParameter("tenantId", scope.tenantId().toString())
                .setParameter("userId", scope.userId().toString())
                .setParameter("operation", scope.operation())
                .setParameter("key", scope.key())
                .getResultList();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Object[] row = (Object[]) rows.get(0);
        Map<String, String> ref = row[2] == null ? Map.of() : JSON.readValue((String) row[2], REF);
        return Optional.of(new IdempotencyRecord((String) row[0], IdempotencyRecord.State.valueOf((String) row[1]), ref,
                ((Number) row[3]).doubleValue()));
    }

    /** IN_PROGRESS -> COMPLETED with the reference of the result. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean markCompleted(IdempotencyScope scope, Map<String, String> responseRef) {
        return transition(scope, "COMPLETED", responseRef);
    }

    /** IN_PROGRESS -> OUTCOME_UNKNOWN. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean markOutcomeUnknown(IdempotencyScope scope) {
        return transition(scope, "OUTCOME_UNKNOWN", null);
    }

    private boolean transition(IdempotencyScope scope, String state, Map<String, String> responseRef) {
        assertSameTenant(scope.tenantId());
        setTenantContextInDb(scope.tenantId());
        return em.createNativeQuery("""
                        UPDATE idempotency_key
                        SET state = :state, response_ref = CAST(CAST(:ref AS text) AS jsonb), updated_at = NOW()
                        WHERE tenant_id = CAST(:tenantId AS uuid) AND user_id = CAST(:userId AS uuid)
                          AND operation = :operation AND idempotency_key = :key AND state = 'IN_PROGRESS'
                          AND request_hash = :hash
                        """)
                .setParameter("state", state)
                .setParameter("ref", responseRef == null ? null : JSON.writeValueAsString(responseRef))
                .setParameter("tenantId", scope.tenantId().toString())
                .setParameter("userId", scope.userId().toString())
                .setParameter("operation", scope.operation())
                .setParameter("key", scope.key())
                .setParameter("hash", scope.requestHash())
                .executeUpdate() > 0;
    }

    /** Frees a key whose side effect certainly did not happen, so the client's retry can run it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    boolean release(IdempotencyScope scope) {
        assertSameTenant(scope.tenantId());
        setTenantContextInDb(scope.tenantId());
        return em.createNativeQuery("""
                        DELETE FROM idempotency_key
                        WHERE tenant_id = CAST(:tenantId AS uuid) AND user_id = CAST(:userId AS uuid)
                          AND operation = :operation AND idempotency_key = :key AND state = 'IN_PROGRESS'
                          AND request_hash = :hash
                        """)
                .setParameter("tenantId", scope.tenantId().toString())
                .setParameter("userId", scope.userId().toString())
                .setParameter("operation", scope.operation())
                .setParameter("key", scope.key())
                .setParameter("hash", scope.requestHash())
                .executeUpdate() > 0;
    }

    /** Deletes expired keys of the tenant in the current {@code TenantContext}; returns how many. */
    @Transactional
    int deleteExpired(UUID tenantId) {
        assertSameTenant(tenantId);
        setTenantContextInDb(tenantId);
        return em.createNativeQuery(
                        "DELETE FROM idempotency_key WHERE tenant_id = CAST(:tenantId AS uuid) AND expires_at <= NOW()")
                .setParameter("tenantId", tenantId.toString())
                .executeUpdate();
    }
}
