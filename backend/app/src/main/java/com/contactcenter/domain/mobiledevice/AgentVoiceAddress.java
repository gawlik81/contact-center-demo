package com.contactcenter.domain.mobiledevice;

import java.util.UUID;

/**
 * Where a call to one agent is dialled: the Twilio Voice client identity of the agent's CURRENT voice channel
 * (BE-355). Built and parsed only by {@link AgentVoiceAddressResolver}.
 *
 * @param userId   the agent
 * @param channel  {@code WEB} (identity {@code agent-{userId}}) or {@code MOBILE} (the live device's identity)
 * @param identity the client identity (no {@code client:} prefix)
 */
public record AgentVoiceAddress(UUID userId, VoiceEndpoint channel, String identity) {

    /** Prefix of a dialable Twilio client target: {@code client:<identity>}. */
    static final String CLIENT_PREFIX = "client:";

    /** The {@code To} of a REST call / the target of a transfer: {@code client:<identity>}. */
    public String dialTarget() {
        return CLIENT_PREFIX + identity;
    }
}
