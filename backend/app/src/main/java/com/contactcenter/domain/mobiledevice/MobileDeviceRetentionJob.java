package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;

/**
 * Nightly housekeeping of {@code agent_mobile_device} (BE-350, review DB-125 A2): revoked rows older than
 * {@code mobile-device.retention} (default 90 days) are deleted for good, because {@code app_user} is only
 * soft-deleted (so {@code ON DELETE CASCADE} hardly ever fires) and {@code device_model}, {@code os_version} and
 * {@code installation_id} are quasi-personal data. Active rows whose refresh family died (key change, expiry, cleanup)
 * are revoked first, so that they age out too.
 *
 * <p><strong>TenantContext (WP-2):</strong> the table has RLS, so the job loops over ALL tenants (a deactivated tenant's
 * devices must age out as well), sets the tenant for each iteration and clears it in {@code finally}. A failure for one
 * tenant is logged and does not stop the others.
 */
@Slf4j
@Component
class MobileDeviceRetentionJob {

    private final MobileDeviceRetention retention;
    private final TenantService tenantService;

    MobileDeviceRetentionJob(MobileDeviceRetention retention, TenantService tenantService) {
        this.retention = retention;
        this.tenantService = tenantService;
    }

    @SchedulerLock(name = "MobileDeviceRetentionJob_run", lockAtMostFor = "PT30M", lockAtLeastFor = "PT5M")
    @Scheduled(cron = "${mobile-device.retention-cron:0 45 3 * * *}", zone = "UTC")
    void run() {
        int swept = 0;
        int deleted = 0;
        try {
            Set<UUID> tenants = tenantService.findAllTenantIds();
            for (UUID tenantId : tenants) {
                MobileDeviceRetention.Result r = purgeTenant(tenantId);
                swept += r.sweptDead();
                deleted += r.deleted();
            }
            log.info("[MobileDeviceRetention] Revoked {} devices with a dead session, deleted {} revoked rows "
                    + "({} tenants)", swept, deleted, tenants.size());
        } catch (RuntimeException e) {
            log.error("[MobileDeviceRetention] Retention run failed", e);
        }
    }

    MobileDeviceRetention.Result purgeTenant(UUID tenantId) {
        TenantContext.setTenantId(tenantId);
        try {
            return retention.purgeTenant(tenantId);
        } catch (RuntimeException e) {
            log.error("[MobileDeviceRetention] Retention failed for tenant {}", tenantId, e);
            return new MobileDeviceRetention.Result(0, 0);
        } finally {
            TenantContext.clear();
        }
    }
}
