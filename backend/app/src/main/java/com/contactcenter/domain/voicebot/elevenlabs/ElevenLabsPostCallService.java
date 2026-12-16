package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.contact.TranscriptFormat;
import com.contactcenter.domain.voicebot.VoicebotSlotService;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stores what ElevenLabs reports after a conversation (BE-307): the transcript and a few facts in the metadata of the
 * VOICEBOT stage. The caller must have verified the signature.
 *
 * <p>Tenant and contact come only from our bot session, found by the session token the conversation carries. Nothing
 * the payload says about them is used. Statuses, stages and the stage's {@code outcome} are not touched (BE-312).
 *
 * <p>Redelivery is harmless: the transcript is dated with the start of the bot session (of the contact for a session
 * without a number) and inserted only once, and the metadata merge, addressed to the VOICEBOT stage of that session
 * (BE-339), writes the same values again, so a failed write of either one is thrown to get the delivery
 * repeated. Nothing is written for a contact that has been anonymised in the meantime. That date also keeps a late delivery from hiding the transcript of the
 * conference recording, which is saved after the call and read as the newest.
 *
 * <p>The transcript is never logged.
 */
@Slf4j
@Service
public class ElevenLabsPostCallService {

    static final String TYPE_TRANSCRIPTION = "post_call_transcription";
    static final String LANGUAGE = "pl";
    static final String AGENT_LABEL = TranscriptFormat.BOT_LABEL;
    static final String CALLER_LABEL = TranscriptFormat.CUSTOMER_LABEL;
    private static final int MAX_METADATA_TEXT = 200;
    /**
     * A delivery tag of expressive TTS, such as {@code [slow]} or {@code [clears throat]}: at most three words of
     * English letters. Brackets with digits, Polish letters or longer text are content and stay.
     */
    private static final String AUDIO_TAG = "\\[(?=[^\\]]{1,30}])[A-Za-z]+(?:[ '-][A-Za-z]+){0,2}]";
    /** A run of tags with the blanks around it. */
    private static final Pattern AUDIO_TAGS = Pattern.compile("[ \\t]*(?:" + AUDIO_TAG + "[ \\t]*)+");
    private static final Pattern LETTER_OR_DIGIT = Pattern.compile("[\\p{L}\\p{N}]");

    private final ElevenLabsBotSessionStore sessionStore;
    private final ContactService contactService;
    private final ContactEventService contactEventService;
    private final ObjectMapper objectMapper;
    private final VoicebotSlotService slots;

    ElevenLabsPostCallService(ElevenLabsBotSessionStore sessionStore,
                              ContactService contactService,
                              ContactEventService contactEventService,
                              ObjectMapper objectMapper,
                              VoicebotSlotService slots) {
        this.sessionStore = sessionStore;
        this.contactService = contactService;
        this.contactEventService = contactEventService;
        this.objectMapper = objectMapper;
        this.slots = slots;
    }

    /**
     * Returns normally for everything that a redelivery could not change (other event types, unknown conversations,
     * unreadable bodies), so that ElevenLabs does not count it as a failure and disable the webhook.
     *
     * @param body the verified request body
     * @throws RuntimeException when storing failed and the delivery should be repeated
     */
    public void process(byte[] body) {
        process(null, body);
    }

    /**
     * Same, for the per-tenant route (BE-326): the session found by the token must belong to {@code expectedTenantId},
     * the tenant of the URL whose webhook secret signed the body; otherwise the delivery is dropped with a WARN (200,
     * like every unknown conversation: the answer must not tell tenants' sessions apart).
     *
     * @param expectedTenantId null only for the legacy global route
     */
    public void process(UUID expectedTenantId, byte[] body) {
        JsonNode event;
        try {
            event = objectMapper.readTree(body);
        } catch (JacksonException e) {
            log.warn("[ElevenLabs] post-call ignored: signed body is not JSON");
            return;
        }
        String type = text(event.path("type"));
        if (!TYPE_TRANSCRIPTION.equals(type)) {
            log.info("[ElevenLabs] post-call ignored: type={}", abbreviate(type));
            return;
        }
        JsonNode data = event.path("data");
        String conversationId = abbreviate(text(data.path("conversation_id")));
        String token = text(data.path("conversation_initiation_client_data")
                .path("dynamic_variables").path(ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE));
        ElevenLabsBotSession session = sessionStore.find(token)
                .orElse(null);
        if (session == null) {
            log.warn("[ElevenLabs] post-call ignored: no bot session: conversationId={}", conversationId);
            return;
        }
        if (expectedTenantId != null && !expectedTenantId.equals(session.tenantId())) {
            log.warn("[ElevenLabs] post-call ignored: session of another tenant than the URL's: conversationId={}",
                    conversationId);
            return;
        }
        if (session.conversationId() != null && !session.conversationId().equals(conversationId)) {
            log.warn("[ElevenLabs] post-call ignored: conversation does not match the session: contactId={}, "
                     + "conversationId={}", session.contactId(), conversationId);
            return;
        }

        // The conversation is over: a safety net for a missing stream-end (idempotent, before the storing that may
        // throw). Only the slot of THIS session: a late post-call of an earlier one must not free the current (BE-339).
        slots.release(session.tenantId(), session.slotMember());

        // A public path: there is no tenant on this thread.
        TenantContext.setTenantId(session.tenantId());
        try {
            store(session, conversationId, data);
        } finally {
            TenantContext.clear();
        }
    }

    private void store(ElevenLabsBotSession session, String conversationId, JsonNode data) {
        Contact contact = contactService.findContactEntity(session.contactId(), session.tenantId()).orElse(null);
        if (contact == null) {
            log.warn("[ElevenLabs] post-call ignored: contact not found: contactId={}", session.contactId());
            return;
        }
        // anonymize_customer deletes the transcripts and sets contact.anonymized_at (BE-314: an explicit marker; empty
        // channel_metadata is not reliable, a late StatusCallback or a PATCH could fill it again). A redelivery must
        // not bring the conversation back; the transcript write below is conditional on the same marker as well.
        if (contact.getAnonymizedAt() != null) {
            log.warn("[ElevenLabs] post-call ignored: contact is anonymised: contactId={}", session.contactId());
            return;
        }
        String transcript = transcript(data.path("transcript"));
        boolean saved = !transcript.isEmpty() && contactService.saveTranscriptionIfAbsent(
                session.contactId(), session.tenantId(), transcript, LANGUAGE,
                transcriptDate(session, contact));
        boolean merged = contactEventService.mergeVoicebotMetadataOrThrow(
                session.contactId(), session.tenantId(), session.sessionNumber(),
                stageMetadata(conversationId, data.path("metadata")));
        if (!merged) {
            log.warn("[ElevenLabs] post-call: no VOICEBOT stage for the metadata: contactId={}", session.contactId());
        }
        log.info("[ElevenLabs] post-call processed: contactId={}, conversationId={}, transcriptSaved={}",
                session.contactId(), conversationId, saved);
    }

    /**
     * The date of the transcript. A numbered session is dated with its own start, fixed for a redelivery, so that the
     * transcripts of one call come out in the order of the sessions (BE-339). A session without a number (started before
     * BE-339) and a contact without a session start keep the start of the contact. Either way it stays earlier than
     * the transcript of the conference recording, which is saved after the call and read as the newest.
     */
    private static Instant transcriptDate(ElevenLabsBotSession session, Contact contact) {
        Instant start = session.sessionNumber() > 0 && session.startedAt() != null
                ? session.startedAt() : contact.getStartedAt();
        return start.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * One line per spoken turn; turns without text (tool calls) are left out. Audio tags are removed from the agent's
     * lines only: what the caller said is stored as recognised.
     */
    private static String transcript(JsonNode turns) {
        StringJoiner lines = new StringJoiner("\n");
        for (JsonNode turn : turns) {
            String message = text(turn.path("message"));
            if (message == null) {
                continue;
            }
            boolean agent = "agent".equals(text(turn.path("role")));
            String line = agent ? withoutAudioTags(clean(message)) : clean(message).strip();
            if (!line.isBlank()) {
                lines.add((agent ? AGENT_LABEL : CALLER_LABEL) + line);
            }
        }
        return lines.toString();
    }

    /** Empty when nothing but tags and punctuation was there. */
    private static String withoutAudioTags(String message) {
        // No blank is left at the end of a line or before punctuation.
        String result = AUDIO_TAGS.matcher(message).replaceAll(match -> match.end() == message.length()
                || ".,;:!?…\n".indexOf(message.charAt(match.end())) >= 0 ? "" : " ");
        if (!result.equals(message) && !LETTER_OR_DIGIT.matcher(result).find()) {
            return "";
        }
        return result.strip();
    }

    private static Map<String, Object> stageMetadata(String conversationId, JsonNode metadata) {
        Map<String, Object> patch = new LinkedHashMap<>();
        if (conversationId != null) {
            patch.put(ElevenLabsVoicebot.META_CONVERSATION_ID, conversationId);
        }
        JsonNode duration = metadata.path("call_duration_secs");
        if (duration.isNumber()) {
            patch.put("call_duration_secs", duration.numberValue());
        }
        // As reported by ElevenLabs: an integer, in credits.
        JsonNode cost = metadata.path("cost");
        if (cost.isNumber()) {
            patch.put("cost", cost.numberValue());
        }
        String reason = abbreviate(text(metadata.path("termination_reason")));
        if (reason != null && !reason.isBlank()) {
            patch.put("termination_reason", reason);
        }
        return patch;
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.stringValue() : null;
    }

    /** PostgreSQL rejects NUL in text and jsonb, which would make every redelivery fail. */
    private static String clean(String value) {
        return value.replace("\u0000", "");
    }

    private static String abbreviate(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = clean(value);
        return cleaned.length() <= MAX_METADATA_TEXT ? cleaned : cleaned.substring(0, MAX_METADATA_TEXT);
    }
}
