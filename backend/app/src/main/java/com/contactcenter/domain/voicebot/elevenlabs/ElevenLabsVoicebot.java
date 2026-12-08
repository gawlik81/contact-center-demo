package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Hands an inbound call over to the ElevenLabs agent (BE-305). The bean exists only with
 * {@code elevenlabs.poc.enabled=true}.
 */
@Slf4j
@Service
@ConditionalOnElevenLabsPoc
public class ElevenLabsVoicebot {

    /** Dynamic variable carrying the session token; the agent's tools have to send it back (BE-306). */
    public static final String SESSION_TOKEN_VARIABLE = "cc_session_token";

    /** Keys of the VOICEBOT stage metadata. */
    static final String META_BOT_PROVIDER = "bot_provider";
    static final String META_CONVERSATION_ID = "conversation_id";
    static final String BOT_PROVIDER = "ELEVENLABS";

    /** Everything the IVR engine knows about the call at the VOICEBOT node. */
    public record Handoff(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                          UUID ivrTreeId, String ivrTreeName) {}

    private final ElevenLabsPocProperties properties;
    private final ElevenLabsClient client;
    private final ElevenLabsBotSessionStore sessionStore;
    private final TelephonyAdapter telephonyAdapter;
    private final ContactEventService contactEventService;

    ElevenLabsVoicebot(ElevenLabsPocProperties properties,
                       ElevenLabsClient client,
                       ElevenLabsBotSessionStore sessionStore,
                       TelephonyAdapter telephonyAdapter,
                       ContactEventService contactEventService) {
        this.properties = properties;
        this.client = client;
        this.sessionStore = sessionStore;
        this.telephonyAdapter = telephonyAdapter;
        this.contactEventService = contactEventService;
        log.info("[ElevenLabs] Voicebot PoC enabled: tenantId={}", properties.getTenantId());
    }

    public boolean handles(UUID tenantId) {
        return properties.getTenantId().equals(tenantId);
    }

    /**
     * Registers the call and opens the VOICEBOT stage. Requires TenantContext of the handoff tenant.
     *
     * @return TwiML connecting the caller to the agent, or empty when the call cannot be handed over - the caller
     *         must then answer Twilio with something else. Never throws.
     */
    public Optional<String> connect(Handoff handoff) {
        String token = null;
        try {
            CallSession call = telephonyAdapter.getSession(handoff.callSid())
                    .filter(session -> handoff.tenantId().equals(session.getTenantId()))
                    .orElse(null);
            if (call == null) {
                log.error("[ElevenLabs] No call session of this tenant: callSid={}, contactId={}",
                        handoff.callSid(), handoff.contactId());
                return Optional.empty();
            }

            // Saved before register-call: the session must exist as soon as the agent can use the token.
            token = sessionStore.newToken();
            ElevenLabsBotSession session = new ElevenLabsBotSession(handoff.tenantId(), handoff.contactId(),
                    handoff.callSid(), handoff.queueId(), null);
            sessionStore.save(token, session);

            ElevenLabsClient.RegisteredCall registered = client.registerCall(
                    numberOrAnonymous(call.getFrom()), numberOrAnonymous(call.getTo()),
                    Map.of(SESSION_TOKEN_VARIABLE, token));

            linkConversation(token, session, handoff, registered.conversationId());
            log.info("[ElevenLabs] Call handed over to the agent: callSid={}, contactId={}, conversationId={}",
                    handoff.callSid(), handoff.contactId(), registered.conversationId());
            return Optional.of(registered.twiml());
        } catch (Exception e) {
            log.error("[ElevenLabs] Cannot hand the call over: callSid={}, contactId={}, error={}",
                    handoff.callSid(), handoff.contactId(), e.getMessage(), e);
            // The call goes elsewhere, so the token must not stay usable for it.
            discardSession(token, handoff);
            return Optional.empty();
        }
    }

    private void discardSession(String token, Handoff handoff) {
        if (token == null) {
            return;
        }
        try {
            sessionStore.delete(token);
        } catch (Exception e) {
            log.warn("[ElevenLabs] Bot session not deleted (TTL will remove it): callSid={}, error={}",
                    handoff.callSid(), e.getMessage());
        }
    }

    /** Links conversation_id with the contact. A failure here must not take the agent away from the caller. */
    private void linkConversation(String token, ElevenLabsBotSession session, Handoff handoff, String conversationId) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put(META_BOT_PROVIDER, BOT_PROVIDER);
        if (conversationId == null) {
            log.warn("[ElevenLabs] TwiML without conversation_id: callSid={}", handoff.callSid());
        } else {
            metadata.put(META_CONVERSATION_ID, conversationId);
            try {
                sessionStore.save(token, session.withConversationId(conversationId));
            } catch (Exception e) {
                log.warn("[ElevenLabs] conversation_id not stored in the bot session: callSid={}, error={}",
                        handoff.callSid(), e.getMessage());
            }
        }
        contactEventService.openVoicebot(handoff.contactId(), handoff.tenantId(),
                handoff.ivrTreeId(), handoff.ivrTreeName(), metadata);
    }

    private static String numberOrAnonymous(String number) {
        return number == null || number.isBlank() ? "anonymous" : number;
    }
}
