package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;

import java.util.UUID;

/**
 * What the telephony adapter needs to ring one agent's phone for one contact (BE-356).
 *
 * @param attemptId our id of the attempt (goes into the status callback URL)
 * @param address   WHERE to dial: the identity of the agent's ACTIVE device, from {@code AgentVoiceAddressResolver}
 * @param label     the only customer-related text for the phone, see {@link CallerLabel}
 * @param ringTimeoutSeconds how long the provider rings the phone ({@code timeout} of the leg): the tenant's value
 *                          (BE-357); {@code 0} = use the configured fallback
 * @param outbound          BE-360: the agent leg of a call the agent placed; the app gets {@code intent=outbound} and
 *                          accepts it by itself (MOB-022). {@code false} for legs the SERVER initiates (dialer,
 *                          scheduled callback, BE-433): the phone rings and the agent decides
 */
public record AgentLegRequest(UUID attemptId, UUID tenantId, UUID contactId, UUID agentId, AgentVoiceAddress address,
                              String label, int ringTimeoutSeconds, boolean outbound) {

    /** Request of an inbound (queue routed) leg. */
    public AgentLegRequest(UUID attemptId, UUID tenantId, UUID contactId, UUID agentId, AgentVoiceAddress address,
                           String label, int ringTimeoutSeconds) {
        this(attemptId, tenantId, contactId, agentId, address, label, ringTimeoutSeconds, false);
    }

    /** Request with the fallback ring time. */
    public AgentLegRequest(UUID attemptId, UUID tenantId, UUID contactId, UUID agentId, AgentVoiceAddress address,
                           String label) {
        this(attemptId, tenantId, contactId, agentId, address, label, 0);
    }
}
