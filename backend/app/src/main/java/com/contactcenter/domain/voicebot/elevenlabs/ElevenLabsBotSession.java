package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.VoicebotSlotService;

import java.time.Instant;
import java.util.UUID;

/**
 * Server-side state of one bot conversation, addressed by a random session token. The token is the only thing
 * ElevenLabs gets; tenant and contact are always read from here, never from a request body (BE-306, BE-307).
 *
 * <p>A call may have up to {@link VoicebotSlotService#MAX_BOT_SESSIONS_PER_CALL} bot sessions (BE-339). Everything that
 * belongs to one conversation is addressed by {@link #sessionNumber()}: the handoff marks, the slot, the data the bot
 * collected, the end-of-stream URL, the VOICEBOT stage and the transcript date. A session without a number (0) was
 * started before BE-339 and keeps its old keys until it ends.
 *
 * @param queueId        queue for escalation; null when the tenant has no queue at all
 * @param conversationId ElevenLabs conversation id; null until register-call answered
 * @param ivrTreeId      IVR tree of the VOICEBOT node (BE-336); null for sessions without one, which end as before
 * @param ivrNodeId      the VOICEBOT node whose outputs the call follows after the bot (BE-336); null as above
 * @param sessionNumber  1-based number of the bot session within the call (BE-339); 0 = started before BE-339
 * @param startedAt      when the session was prepared: dates its transcript, so that a redelivery stores the same
 *                       row; null for a session started before BE-339
 */
public record ElevenLabsBotSession(
        UUID tenantId,
        UUID contactId,
        String callSid,
        UUID queueId,
        String conversationId,
        UUID ivrTreeId,
        String ivrNodeId,
        int sessionNumber,
        Instant startedAt) {

    public ElevenLabsBotSession(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                                String conversationId) {
        this(tenantId, contactId, callSid, queueId, conversationId, null, null, 0, null);
    }

    public ElevenLabsBotSession(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                                String conversationId, UUID ivrTreeId, String ivrNodeId) {
        this(tenantId, contactId, callSid, queueId, conversationId, ivrTreeId, ivrNodeId, 0, null);
    }

    ElevenLabsBotSession withConversationId(String id) {
        return new ElevenLabsBotSession(tenantId, contactId, callSid, queueId, id, ivrTreeId, ivrNodeId,
                sessionNumber, startedAt);
    }

    /** The member of the slot sets this session holds. */
    String slotMember() {
        return VoicebotSlotService.member(callSid, sessionNumber);
    }
}
