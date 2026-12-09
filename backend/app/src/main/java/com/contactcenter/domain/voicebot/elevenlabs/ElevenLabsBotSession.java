package com.contactcenter.domain.voicebot.elevenlabs;

import java.util.UUID;

/**
 * Server-side state of one bot conversation, addressed by a random session token. The token is the only thing
 * ElevenLabs gets; tenant and contact are always read from here, never from a request body (BE-306, BE-307).
 *
 * @param queueId        queue for escalation; null when the tenant has no queue at all
 * @param conversationId ElevenLabs conversation id; null until register-call answered
 */
public record ElevenLabsBotSession(
        UUID tenantId,
        UUID contactId,
        String callSid,
        UUID queueId,
        String conversationId) {

    ElevenLabsBotSession withConversationId(String id) {
        return new ElevenLabsBotSession(tenantId, contactId, callSid, queueId, id);
    }
}
