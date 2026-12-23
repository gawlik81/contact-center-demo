package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.SessionCloseReason;

import java.util.UUID;

/**
 * Hooks that mark devices revoked and put the agent back on the {@code WEB} channel when a session ends. They are a
 * convenience for the registry and for the {@code voice_endpoint} flag: correctness never depends on them, because
 * device validity is derived from the refresh family at read time (ADR-18).
 *
 * <p>Each method runs in its OWN transaction (the caller's one may be rolling back or already committed), sets the
 * tenant for row level security from the argument and returns the number of revoked devices. A {@code null} tenant
 * (SUPER_ADMIN) is a no-op.
 */
public interface MobileDeviceRevoker {

    /** Every device of the agent (logout of all devices, deactivation, role change, password/MFA reset). */
    int revokeDevicesOfUser(UUID tenantId, UUID userId, SessionCloseReason reason);

    /** The device bound to one refresh family (logout of one device). */
    int revokeDevicesOfSession(UUID tenantId, UUID userId, UUID sessionId, SessionCloseReason reason);

    /** Every device of the agent except the one bound to {@code keepSessionId} (self-service password change). */
    int revokeDevicesExceptSession(UUID tenantId, UUID userId, UUID keepSessionId, SessionCloseReason reason);

    /** Every device of the tenant (tenant deactivated or suspended). */
    int revokeDevicesOfTenant(UUID tenantId, SessionCloseReason reason);

    /**
     * Lazy cleanup after a refused refresh: revokes the device bound to the family when the family is dead (a still
     * alive family, e.g. a replayed rotated token, leaves the device alone).
     */
    int revokeDevicesOfDeadSession(UUID tenantId, UUID userId, UUID sessionId);
}
