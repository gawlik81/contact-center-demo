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
 *
 * <p>Connections: a hook that runs after the caller's transaction committed (or from a refused refresh) takes a SECOND
 * connection from the pool while the caller's one is still bound to the thread (Spring releases it only after the
 * after-commit callbacks). Each such thread therefore needs two connections for a moment; with a pool close to the
 * number of request threads a burst of simultaneous logouts could stall until {@code connectionTimeout} (the hook then
 * fails and is swallowed, validity stays derived). The events are rare; keep the pool larger than the number of
 * threads that can run them, and do not add hooks to hot paths.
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
     * Every device of the tenant after SUPER_ADMIN switched the mobile app off (reason
     * {@link MobileDeviceRevokeReasons#MOBILE_APP_DISABLED}); the agents go back to {@code WEB}.
     */
    int revokeDevicesOfTenantMobileAppDisabled(UUID tenantId);

    /**
     * Cheap pre-check for {@link #revokeDevicesOfDeadSession}: is an ACTIVE device bound to the family? Joins the
     * caller's transaction (no second connection), so a refused refresh of an agent without a device never opens the
     * {@code REQUIRES_NEW} transaction.
     */
    boolean hasActiveDeviceOnSession(UUID tenantId, UUID userId, UUID sessionId);

    /**
     * Lazy cleanup after a refused refresh: revokes the device bound to the family when the family is dead (a still
     * alive family, e.g. a replayed rotated token, leaves the device alone).
     */
    int revokeDevicesOfDeadSession(UUID tenantId, UUID userId, UUID sessionId);
}
