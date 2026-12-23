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
 */
public interface MobileDeviceService {

    /**
     * Registers (idempotent) the caller's device: replaces the agent's other device and the other agents' rows of the
     * same installation (shared phone), reactivates a revoked row of the same pair keeping its identity.
     *
     * @throws org.springframework.security.access.AccessDeniedException when the tenant has no mobile app enabled
     *         or the user is not an active agent of the tenant
     * @throws com.contactcenter.domain.exception.BusinessValidationException unsupported platform / no session id
     */
    MobileDeviceView register(RegisterMobileDeviceCommand command);

    /** Revokes the caller's OWN device of this installation (no-op when there is none); never touches other agents. */
    void unregister(UUID tenantId, UUID userId, UUID installationId);

    /**
     * The agent's active device with a live refresh family, if any. When the agent has an active row whose family is
     * dead, the row is revoked here (lazy cleanup) and the agent goes back to the {@code WEB} channel.
     */
    Optional<MobileDeviceView> findActiveDevice(UUID tenantId, UUID userId);

    /** As {@link #findActiveDevice(UUID, UUID)} but only for the given installation (token Voice: own, active device). */
    Optional<MobileDeviceView> findActiveDevice(UUID tenantId, UUID userId, UUID installationId);

    /** Active devices of the tenant with a live refresh family (presence sweeper). Read only. */
    List<MobileDeviceView> findLiveDevices(UUID tenantId);

    /** Records "the app is in the foreground"; writes at most once per configured interval. @return whether it wrote */
    boolean touchLastSeen(UUID tenantId, UUID userId, UUID installationId);

    /** Is an ACTIVE device bound to this refresh family (the family gets the longer mobile TTL, BE-354). */
    boolean isSessionBoundToActiveDevice(UUID tenantId, UUID userId, UUID sessionId);
}
