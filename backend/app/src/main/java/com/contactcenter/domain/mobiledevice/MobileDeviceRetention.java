package com.contactcenter.domain.mobiledevice;

import java.util.UUID;

/** Housekeeping of the device registry for one tenant (used by {@link MobileDeviceRetentionJob}). */
public interface MobileDeviceRetention {

    /**
     * Revokes active devices whose refresh family is dead (so that they age out too) and hard-deletes rows revoked
     * longer ago than the retention period ({@code mobile-device.retention}, default 90 days).
     */
    Result purgeTenant(UUID tenantId);

    record Result(int sweptDead, int deleted) {
    }
}
