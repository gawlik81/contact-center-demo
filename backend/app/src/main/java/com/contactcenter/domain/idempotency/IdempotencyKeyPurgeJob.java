package com.contactcenter.domain.idempotency;

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Nightly removal of expired {@code idempotency_key} rows (BE-391). An expired row is already ignored (and reused) by
 * {@link IdempotencyService}, so the job only keeps the table small.
 *
 * <p><strong>TenantContext (WP-2):</strong> the table has RLS, so the job loops over the active tenants and sets the
 * tenant for each iteration, clearing it in {@code finally}. The scheduler thread has no ambient context to preserve.
 * An error for one tenant is logged and does not stop the others.
 */
@Slf4j
@Component
class IdempotencyKeyPurgeJob {

    private final IdempotencyKeyRepository repository;
    private final TenantService tenantService;

    IdempotencyKeyPurgeJob(IdempotencyKeyRepository repository, TenantService tenantService) {
        this.repository = repository;
        this.tenantService = tenantService;
    }

    @SchedulerLock(name = "IdempotencyKeyPurgeJob_run", lockAtMostFor = "PT30M", lockAtLeastFor = "PT5M")
    @Scheduled(cron = "${idempotency.purge-cron:0 15 3 * * *}", zone = "UTC")
    void run() {
        int total = 0;
        try {
            List<Tenant> tenants = tenantService.getActiveTenants();
            for (Tenant tenant : tenants) {
                total += purgeTenant(tenant.getId());
            }
            log.info("[IdempotencyPurge] Deleted {} expired idempotency keys ({} tenants)", total, tenants.size());
        } catch (RuntimeException e) {
            log.error("[IdempotencyPurge] Purge failed", e);
        }
    }

    int purgeTenant(UUID tenantId) {
        TenantContext.setTenantId(tenantId);
        try {
            return repository.deleteExpired(tenantId);
        } catch (RuntimeException e) {
            log.error("[IdempotencyPurge] Purge failed for tenant {}", tenantId, e);
            return 0;
        } finally {
            TenantContext.clear();
        }
    }
}
