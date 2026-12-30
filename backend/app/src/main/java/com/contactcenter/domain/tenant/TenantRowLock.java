package com.contactcenter.domain.tenant;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

/**
 * Row lock for a read-merge-write of a tenant (BE-465).
 *
 * <p>Deliberately a standalone bean and not a fragment of {@link TenantRepository}: a fragment implementation is only
 * found by repository scanning with default settings, so test slices with filtered {@code @EnableJpaRepositories} or a
 * hand-built {@code JpaRepositoryFactory} failed to create the repository.
 */
@Repository
class TenantRowLock {

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * Locks the tenant row until the end of the current transaction and reloads the entity from the locked row, also
     * when it was already in the persistence context. Pending changes are flushed first, so they are not lost; still call
     * it before reading the values to merge. On PostgreSQL the lock is {@code FOR NO KEY UPDATE}: inserts of rows
     * referencing the tenant are not blocked.
     */
    public void refreshForUpdate(Tenant tenant) {
        entityManager.flush(); // refresh would silently drop pending changes of the same transaction
        entityManager.refresh(tenant, LockModeType.PESSIMISTIC_WRITE);
    }
}
