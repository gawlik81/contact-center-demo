package com.contactcenter.domain.mobiledevice;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Registry of agents' mobile devices (BE-350, ADR-18). One active device per agent; a device is VALID only while the
 * refresh family it was registered with is alive, which the {@code find*} methods check at read time (key change,
 * expiry and cleanup of refresh tokens do not call any hook).
 *
 * <p>Every method takes the tenant explicitly and works with or without a {@code TenantContext} (the row level security
 * variable is set from the argument inside the transaction), so it is safe on the public refresh path, in scheduled jobs
 * and on worker threads.
 *
 * <p>Liveness has two parts, both checked in SQL at read time: the refresh family is alive AND the owner is still an
 * active, not deleted AGENT of the tenant. So a deactivated, deleted or re-roled agent's device is dead even when the
 * session-close hook never ran (the hooks only tidy up and flip {@code voice_endpoint}).
 *
 * <p>PRIVACY: installation ids are never shown to other users. Whoever knows an agent's installation id can revoke
 * that agent's device through the shared-phone rule on registration, so no endpoint (supervisor or admin lists,
 * presence, logs, exports) may expose another agent's {@code installationId}; the DTOs of the agent API return only
 * the caller's own.
 */
public interface MobileDeviceService {

    /**
     * Registers (idempotent) the caller's device: replaces the agent's other device and the other agents' rows of the
     * same installation (shared phone), reactivates a revoked row of the same pair keeping its identity.
     *
     * @throws org.springframework.security.access.AccessDeniedException when the tenant has no mobile app enabled
     *         or the user is not an active agent of the tenant
     * @throws com.contactcenter.domain.exception.BusinessValidationException unsupported platform / no session id
     * @throws com.contactcenter.domain.exception.ConflictException the session family is no longer alive (409)
     */
    MobileDeviceView register(RegisterMobileDeviceCommand command);

    /**
     * Revokes the caller's OWN device of this installation (no-op when there is none); never touches other agents.
     * Works also when the tenant's mobile app is switched off (only an active AGENT of the tenant is required), so an
     * agent can always drop the device.
     */
    void unregister(UUID tenantId, UUID userId, UUID installationId);

    /**
     * The agent's active device with a live refresh family, if any. When the agent has an active row whose family is
     * dead (family ended, or the agent was deactivated, deleted or re-roled), the row is revoked here (lazy cleanup)
     * and the agent goes back to the {@code WEB} channel. The cleanup WRITES only when such a row exists; for an
     * agent without a device (or with a healthy one) the call is read-only and therefore safe in
     * {@code readOnly=true} transactions. A stale row inside a read-only transaction makes the sweep fail (PostgreSQL
     * refuses the UPDATE): call from a read-write transaction when that can happen.
     */
    Optional<MobileDeviceView> findActiveDevice(UUID tenantId, UUID userId);

    /** As {@link #findActiveDevice(UUID, UUID)} but only for the given installation (token Voice: own, active device). */
    Optional<MobileDeviceView> findActiveDevice(UUID tenantId, UUID userId, UUID installationId);

    /**
     * One keyset page of the tenant's active devices with a live refresh family and a still active AGENT owner
     * (presence sweeper, BE-355), ordered by {@code deviceId}. Read only. Start with {@code afterDeviceId = null} and
     * continue with the {@code deviceId} of the last row until a page is shorter than {@code limit}. There is no
     * unbounded variant on purpose (thousands of agents per tenant); {@code limit} is 1..1000.
     */
    List<MobileDeviceView> findLiveDevices(UUID tenantId, UUID afterDeviceId, int limit);

    /** Records "the app is in the foreground"; writes at most once per configured interval. @return whether it wrote */
    boolean touchLastSeen(UUID tenantId, UUID userId, UUID installationId);

    /** Is an ACTIVE device bound to this refresh family (the family gets the longer mobile TTL, BE-354). */
    boolean isSessionBoundToActiveDevice(UUID tenantId, UUID userId, UUID sessionId);

    /**
     * BE-354: sliding inactivity TTL (property {@code auth.mobile-session.refresh-token-ttl}, default 30 days) of a
     * refresh family bound to an ACTIVE device of the agent; empty when the family is not bound (web TTL applies).
     * Reads under the tenant of the caller's arguments (sets the RLS variable itself), so it works on the public
     * refresh path without {@code TenantContext}. Needs a transaction (joins the caller's).
     */
    java.util.Optional<java.time.Duration> mobileRefreshTtl(UUID tenantId, UUID userId, UUID sessionId);

    /**
     * Is the tenant's mobile app switched on (BE-352: tells "app disabled by admin" from "device not live" when no
     * live device is found). Native read, the same flag as in the liveness SQL; unknown tenant = {@code false}.
     * Best effort: the flag is read separately from the device lookup (no shared snapshot), so the "disabled"
     * detection can lag a concurrent flip by one request.
     */
    boolean isMobileAppEnabled(UUID tenantId);

    /**
     * How long (seconds) the phone of an agent of the tenant rings in ring-first before "no answer" (BE-357,
     * {@code tenant.mobile_ring_timeout_seconds}). Native read of the global {@code tenant} table; an unknown tenant or
     * a value outside 10-60 falls back to the 30 s default, so a caller never gets an unusable timeout.
     */
    int mobileRingTimeoutSeconds(UUID tenantId);
}
