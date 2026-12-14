package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.repository.TenantAwareRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Access to {@code tenant_voicebot_config} (RLS by {@code app.current_tenant_id}, V157).
 *
 * <p><strong>GUC contract.</strong> The RLS policy has no {@code NULLIF}: a pooled connection that earlier set the GUC
 * and is reused WITHOUT setting it again fails with 22P02 ({@code ''::uuid}) instead of returning 0 rows. Therefore
 * every method here sets the GUC from its explicit {@code tenantId} argument in its own transaction before touching
 * the table - callers on paths without a request context (voice webhook, tool {@code escalate}, availability check)
 * need no ambient state. Writes additionally require {@code TenantContext} = the entity's tenant
 * ({@code assertSameTenant}).
 *
 * <p>Every save/delete publishes {@link VoicebotConfigChangedEvent} (delivered after commit), so no writer can forget
 * to invalidate the {@link VoicebotConfigProvider} caches. Package-private: other packages go through services.
 */
@Slf4j
@Repository
class TenantVoicebotConfigRepository extends TenantAwareRepository {

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public Optional<TenantVoicebotConfig> findByTenantId(UUID tenantId) {
        setTenantContextInDb(tenantId);

        List<TenantVoicebotConfig> results = em.createQuery(
                        "SELECT c FROM TenantVoicebotConfig c WHERE c.tenantId = :tenantId",
                        TenantVoicebotConfig.class)
                .setParameter("tenantId", tenantId)
                .setMaxResults(1)
                .getResultList();

        log.debug("[TenantVoicebotConfigRepo] findByTenantId: tenant={}, found={}", tenantId, !results.isEmpty());
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    /**
     * Read for the RUNTIME cache loader, always in its OWN transaction ({@code REQUIRES_NEW}): the GUC set by
     * {@code SET LOCAL} lives and dies with that transaction, so a caller already inside another tenant's transaction
     * keeps its own {@code app.current_tenant_id}. Cost: a second pooled connection while an outer transaction is open.
     * Note it does not see uncommitted writes of the outer transaction - use {@link #findByTenantId} for
     * read-your-writes inside a service transaction.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<TenantVoicebotConfig> findForRuntime(UUID tenantId) {
        return findByTenantId(tenantId);
    }

    /**
     * Insert/update guarded by the version the CLIENT saw ({@code expectedVersion}, from the request body). The
     * entity's own {@code @Version} only protects a detached instance that travels back to {@link #save}; an entity
     * freshly loaded for a request always carries the current version, so a stale client version must be compared
     * explicitly. A mismatch (or a non-null expected version for a row that does not exist) throws
     * {@link ObjectOptimisticLockingFailureException} (409 through the existing handler). A {@code null}
     * expectedVersion is allowed only for creating a row.
     *
     * <p>The comparison uses the version of the entity as it is NOW: callers must not run any query between changing
     * the entity and calling this method, or Hibernate's auto-flush check bumps {@code @Version} first (BE-332).
     */
    @Transactional
    public TenantVoicebotConfig save(TenantVoicebotConfig config, Long expectedVersion) {
        boolean isNew = config.getId() == null;
        if (isNew ? expectedVersion != null : !java.util.Objects.equals(expectedVersion, config.getVersion())) {
            log.info("[TenantVoicebotConfigRepo] Stale version rejected: tenant={}, expected={}, actual={}",
                    config.getTenantId(), expectedVersion, config.getVersion());
            throw new ObjectOptimisticLockingFailureException(TenantVoicebotConfig.class, config.getId());
        }
        return save(config);
    }

    /**
     * Inserts or updates. A stale {@code version} surfaces as {@code ObjectOptimisticLockingFailureException}
     * (BE-321 maps it to 409); the flush happens inside, so constraint violations are raised here as well.
     */
    @Transactional
    public TenantVoicebotConfig save(TenantVoicebotConfig config) {
        assertSameTenant(config.getTenantId());
        setTenantContextInDb(config.getTenantId());

        TenantVoicebotConfig saved;
        if (config.getId() == null) {
            em.persist(config);
            saved = config;
            log.info("[TenantVoicebotConfigRepo] Created voicebot configuration: tenant={}", config.getTenantId());
        } else {
            saved = em.merge(config);
            log.debug("[TenantVoicebotConfigRepo] Updated voicebot configuration: id={}, tenant={}",
                    saved.getId(), saved.getTenantId());
        }
        em.flush();
        eventPublisher.publishEvent(new VoicebotConfigChangedEvent(saved.getTenantId()));
        return saved;
    }

    /** Hard delete of the row (the secrets go with it, OD-16). @return true when a row was removed */
    @Transactional
    public boolean deleteByTenantId(UUID tenantId) {
        assertSameTenant(tenantId);
        setTenantContextInDb(tenantId);

        int deleted = em.createQuery("DELETE FROM TenantVoicebotConfig c WHERE c.tenantId = :tenantId")
                .setParameter("tenantId", tenantId)
                .executeUpdate();
        if (deleted > 0) {
            log.info("[TenantVoicebotConfigRepo] Deleted voicebot configuration: tenant={}", tenantId);
            eventPublisher.publishEvent(new VoicebotConfigChangedEvent(tenantId));
        }
        return deleted > 0;
    }

    /**
     * Hard delete guarded by the version the client saw: removes the row only while its version is still
     * {@code expectedVersion} (a concurrent save in between makes it a no-op). @return true when a row was removed
     */
    @Transactional
    public boolean deleteByTenantId(UUID tenantId, long expectedVersion) {
        assertSameTenant(tenantId);
        setTenantContextInDb(tenantId);

        int deleted = em.createQuery(
                        "DELETE FROM TenantVoicebotConfig c WHERE c.tenantId = :tenantId AND c.version = :version")
                .setParameter("tenantId", tenantId)
                .setParameter("version", expectedVersion)
                .executeUpdate();
        if (deleted > 0) {
            log.info("[TenantVoicebotConfigRepo] Deleted voicebot configuration (version-guarded): tenant={}", tenantId);
            eventPublisher.publishEvent(new VoicebotConfigChangedEvent(tenantId));
        }
        return deleted > 0;
    }
}
