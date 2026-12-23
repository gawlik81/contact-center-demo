package com.contactcenter.domain.mobiledevice;

import java.time.Instant;
import java.util.UUID;

/**
 * The agent's voice channel (BE-353, ADR-18): {@code WEB} (browser softphone) or {@code MOBILE} (the live mobile
 * device). The last conscious takeover wins; a switch during a call is refused.
 *
 * <p>The {@code voice_endpoint} column is NEVER trusted alone (review BE-350 M2): {@code MOBILE} counts only while
 * {@link MobileDeviceService#findActiveDevice} finds a live device (live refresh family, active agent, tenant flag
 * on). Consumers (presence, routing, voice token) must do the same check; {@link #get} returns the EFFECTIVE channel
 * and repairs a stale {@code MOBILE} column.
 *
 * <p>Both methods take the tenant explicitly (no {@code TenantContext} needed) and publish
 * {@code VOICE_ENDPOINT_CHANGED} after commit when the channel changed. Automatic switches back to {@code WEB} (session
 * hooks, lazy sweeps, tenant flag off, shared phone, unregister, retention) publish the same event from
 * {@link MobileDeviceService}/{@link MobileDeviceRevoker}.
 */
public interface AgentVoiceEndpointService {

    /**
     * Current state. Effective {@code MOBILE} only with a live device; a column that still says {@code MOBILE}
     * without one is switched to {@code WEB} here (with the event).
     *
     * @throws com.contactcenter.domain.exception.CrossTenantAccessException user is not an active agent of the tenant
     */
    VoiceEndpointState get(UUID tenantId, UUID userId);

    /**
     * Switches the channel (idempotent: the same channel again changes nothing and sends nothing).
     *
     * @throws VoiceEndpointConflictException {@code CALL_IN_PROGRESS} (a call in progress or ringing, also when the
     *         agent is busy) or {@code NO_ACTIVE_DEVICE} (target {@code MOBILE} without a live device)
     * @throws com.contactcenter.domain.exception.AgentLockTimeoutException the per-agent lock was busy (503, retry)
     */
    VoiceEndpointState switchTo(UUID tenantId, UUID userId, VoiceEndpoint target);

    /**
     * @param endpoint              the effective channel
     * @param changedAt             when the column last changed ({@code null} = never)
     * @param mobileDeviceAvailable the agent has a live mobile device right now (the "listen on the phone" button)
     */
    record VoiceEndpointState(VoiceEndpoint endpoint, Instant changedAt, boolean mobileDeviceAvailable) {
    }
}
