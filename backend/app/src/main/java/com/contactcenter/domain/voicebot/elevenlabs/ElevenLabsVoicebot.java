package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.ConditionalOnVoicebotEnabled;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Hands an inbound call over to the ElevenLabs agent (BE-305, multi-tenant since BE-324). The bean exists unless the
 * platform kill switch ({@code voicebot.platform.enabled=false}) is set. Whether a tenant's NEW calls may be handed
 * over is decided by the caller ({@code VoicebotAvailability#isActive}); the agent, key and region of the call come
 * from {@link VoicebotConfigProvider} for the handoff's tenant.
 */
@Slf4j
@Service
@ConditionalOnVoicebotEnabled
public class ElevenLabsVoicebot {

    /** Dynamic variable carrying the session token; the agent's tools have to send it back (BE-306). */
    public static final String SESSION_TOKEN_VARIABLE = "cc_session_token";

    /** Keys of the VOICEBOT stage metadata. */
    static final String META_BOT_PROVIDER = "bot_provider";
    static final String META_CONVERSATION_ID = "conversation_id";
    static final String BOT_PROVIDER = "ELEVENLABS";

    /** Public path of the Twilio request made when the agent's stream ends and the call goes on (BE-308). */
    public static final String STREAM_END_PATH = "/api/telephony/webhook/twilio/voicebot-stream-end";
    /** A second attempt with less time than this left is not worth making. */
    private static final Duration MIN_RETRY_BUDGET = Duration.ofMillis(500);

    /** Everything the IVR engine knows about the call at the VOICEBOT node. */
    public record Handoff(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                          UUID ivrTreeId, String ivrTreeName) {}

    private final VoicebotConfigProvider configProvider;
    private final VoicebotPlatformProperties platform;
    private final ElevenLabsClient client;
    private final ElevenLabsBotSessionStore sessionStore;
    private final TelephonyAdapter telephonyAdapter;
    private final ContactEventService contactEventService;
    private final String baseUrl;

    ElevenLabsVoicebot(VoicebotConfigProvider configProvider,
                       VoicebotPlatformProperties platform,
                       ElevenLabsClient client,
                       ElevenLabsBotSessionStore sessionStore,
                       TelephonyAdapter telephonyAdapter,
                       ContactEventService contactEventService,
                       @Value("${app.base-url:http://localhost:8080}") String appBaseUrl) {
        this.configProvider = configProvider;
        this.platform = platform;
        this.client = client;
        this.sessionStore = sessionStore;
        this.telephonyAdapter = telephonyAdapter;
        this.contactEventService = contactEventService;
        this.baseUrl = StringUtils.trimTrailingCharacter(appBaseUrl, '/');
        log.info("[ElevenLabs] Voicebot active (voicebot.platform.enabled=true); per-tenant configuration");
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
            String from = numberOrAnonymous(call.getFrom());
            String to = numberOrAnonymous(call.getTo());
            ElevenLabsBotSession session = new ElevenLabsBotSession(handoff.tenantId(), handoff.contactId(),
                    handoff.callSid(), handoff.queueId(), null);

            // A NEW call needs a usable, enabled configuration (the caller checked the availability just before; a
            // concurrent disable or deletion lands here and takes the queue path).
            VoicebotRuntimeConfig config = configProvider.find(handoff.tenantId())
                    .filter(VoicebotRuntimeConfig::enabled)
                    .filter(VoicebotRuntimeConfig::isComplete)
                    .orElseThrow(() -> new ElevenLabsException("no usable voicebot configuration for the tenant"));
            // Twilio is waiting: both attempts together stay within the read timeout (at most 4 s).
            Duration budget = platform.getReadTimeout();
            long started = System.nanoTime();
            token = newSession(session);
            ElevenLabsClient.RegisteredCall registered;
            try {
                registered = register(config, from, to, token, budget.dividedBy(2));
            } catch (ElevenLabsException e) {
                Duration left = budget.minusNanos(System.nanoTime() - started);
                if (!e.isRetryable() || left.compareTo(MIN_RETRY_BUDGET) < 0) {
                    throw e;
                }
                log.warn("[ElevenLabs] register-call failed, one retry: callSid={}, error={}",
                        handoff.callSid(), e.getMessage());
                // The abandoned attempt may still have created a conversation: its token must stop working.
                discardSession(token, handoff);
                token = newSession(session);
                registered = register(config, from, to, token, left);
            }

            // Before the stream starts: without it the end of the stream could not be handled.
            sessionStore.saveForCall(session.withConversationId(registered.conversationId()));
            linkConversation(token, session, handoff, registered.conversationId());
            log.info("[ElevenLabs] Call handed over to the agent: callSid={}, contactId={}, conversationId={}",
                    handoff.callSid(), handoff.contactId(), registered.conversationId());
            return Optional.of(continueAfterStream(registered.twiml(), handoff.tenantId()));
        } catch (ElevenLabsException e) {
            // expected failures (provider error, config disabled between availability check and connect): no trace
            log.warn("[ElevenLabs] Cannot hand the call over: callSid={}, contactId={}, error={}",
                    handoff.callSid(), handoff.contactId(), e.getMessage());
            discardSession(token, handoff);
            return Optional.empty();
        } catch (Exception e) {
            log.error("[ElevenLabs] Cannot hand the call over: callSid={}, contactId={}, error={}",
                    handoff.callSid(), handoff.contactId(), e.getMessage(), e);
            // The call goes elsewhere, so the token must not stay usable for it.
            discardSession(token, handoff);
            return Optional.empty();
        }
    }

    /**
     * For a caller who could not be queued because of a passing error: TwiML that makes Twilio ask once more, at
     * the end-of-stream endpoint. Empty when even that cannot be prepared.
     */
    public Optional<String> retryQueueingTwiml(ElevenLabsBotSession session) {
        try {
            sessionStore.saveForCall(session);
            return Optional.of("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Pause length=\"1\"/>"
                    + "<Redirect method=\"POST\">" + baseUrl + STREAM_END_PATH + "?tenantId=" + session.tenantId()
                    + "&amp;retried=true</Redirect></Response>");
        } catch (Exception e) {
            log.error("[ElevenLabs] Retry of queueing not prepared: callSid={}, error={}",
                    session.callSid(), e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Saved before register-call: the session must exist as soon as the agent can use the token. */
    private String newSession(ElevenLabsBotSession session) {
        String token = sessionStore.newToken();
        sessionStore.save(token, session);
        return token;
    }

    private ElevenLabsClient.RegisteredCall register(VoicebotRuntimeConfig config, String from, String to,
                                                     String token, Duration timeout) {
        return client.registerCall(config, from, to, Map.of(SESSION_TOKEN_VARIABLE, token), timeout);
    }

    /**
     * Twilio runs what follows {@code <Connect><Stream>} when the other side closes the stream, not after a hang-up.
     * It can also run it after a REST redirect of a successful escalation (seen live), so the stream-end endpoint
     * has to be safe then. The TwiML has passed the client's allow-list, so it ends with the response tag.
     */
    private String continueAfterStream(String twiml, UUID tenantId) {
        // Without the ">": XML allows whitespace before it.
        int end = twiml.lastIndexOf("</Response");
        return twiml.substring(0, end)
                + "<Redirect method=\"POST\">" + baseUrl + STREAM_END_PATH + "?tenantId=" + tenantId + "</Redirect>"
                + twiml.substring(end);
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
