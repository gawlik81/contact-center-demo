package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;

import java.util.UUID;

/**
 * What the telephony adapter needs to ring one agent's phone for one contact (BE-356).
 *
 * @param attemptId our id of the attempt (goes into the status callback URL)
 * @param address   WHERE to dial: the identity of the agent's ACTIVE device, from {@code AgentVoiceAddressResolver}
 * @param label     the only customer-related text for the phone, see {@link CallerLabel}
 */
public record AgentLegRequest(UUID attemptId, UUID tenantId, UUID contactId, UUID agentId, AgentVoiceAddress address,
                              String label) {
}
