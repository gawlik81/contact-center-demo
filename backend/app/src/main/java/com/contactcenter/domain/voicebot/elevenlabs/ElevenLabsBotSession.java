package com.contactcenter.domain.voicebot.elevenlabs;

import java.util.UUID;

/**
 * Server-side state of one bot conversation, addressed by a random session token. The token is the only thing
 * ElevenLabs gets; tenant and contact are always read from here, never from a request body (BE-306, BE-307).
 *
 * @param queueId        queue for escalation; null when the tenant has no queue at all
 * @param conversationId ElevenLabs conversation id; null until register-call answered
 * @param ivrTreeId      IVR tree of the VOICEBOT node (BE-336); null for sessions without one, which end as before
 * @param ivrNodeId      the VOICEBOT node whose outputs the call follows after the bot (BE-336); null as above
 */
public record ElevenLabsBotSession(
        UUID tenantId,
        UUID contactId,
        String callSid,
        UUID queueId,
        String conversationId,
        UUID ivrTreeId,
        String ivrNodeId) {

    public ElevenLabsBotSession(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                                String conversationId) {
        this(tenantId, contactId, callSid, queueId, conversationId, null, null);
    }

    ElevenLabsBotSession withConversationId(String id) {
        return new ElevenLabsBotSession(tenantId, contactId, callSid, queueId, id, ivrTreeId, ivrNodeId);
    }
}
