package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.ConditionalOnVoicebotEnabled;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.contactcenter.domain.voicebot.PerTenantWarnLimiter;
import com.contactcenter.domain.voicebot.VoicebotSlotService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackReason;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
    /** Number of the bot session of the call a VOICEBOT stage belongs to (BE-339). */
    static final String META_BOT_SESSION = ContactEventService.VOICEBOT_SESSION_KEY;
    /** Set on the VOICEBOT stage of a call that was not given to the bot because of the concurrency limit (BE-328). */
    static final String META_BOT_SKIPPED_REASON = "bot_skipped_reason";
    static final String METRIC_CALLS_SKIPPED = "voicebot.calls.skipped";
    /** The limit is hit by every call above it, so the WARN is rate limited. */
    static final long SKIP_WARN_INTERVAL_SECONDS = 30;
    static final String BOT_PROVIDER = "ELEVENLABS";

    /** Public path of the Twilio request made when the agent's stream ends and the call goes on (BE-308). */
    public static final String STREAM_END_PATH = "/api/telephony/webhook/twilio/voicebot-stream-end";
    /** A second attempt with less time than this left is not worth making. */
    private static final Duration MIN_RETRY_BUDGET = Duration.ofMillis(500);

    /**
     * Everything the IVR engine knows about the call at the VOICEBOT node.
     *
     * @param sessionNumber number of this bot session within the call (BE-339), 1-based; 0 = no numbering, as before
     * @param dynamicVariables data for the agent besides the session token (BE-340); personal, never logged
     */
    public record Handoff(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                          UUID ivrTreeId, String ivrTreeName, String ivrNodeId, int sessionNumber,
                          Map<String, String> dynamicVariables) {

        public Handoff {
            dynamicVariables = dynamicVariables == null ? Map.of() : dynamicVariables;
        }

        public Handoff(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                       UUID ivrTreeId, String ivrTreeName, String ivrNodeId, int sessionNumber) {
            this(tenantId, contactId, callSid, queueId, ivrTreeId, ivrTreeName, ivrNodeId, sessionNumber, Map.of());
        }

        public Handoff(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                       UUID ivrTreeId, String ivrTreeName, String ivrNodeId) {
            this(tenantId, contactId, callSid, queueId, ivrTreeId, ivrTreeName, ivrNodeId, 0);
        }

        public Handoff(UUID tenantId, UUID contactId, String callSid, UUID queueId,
                       UUID ivrTreeId, String ivrTreeName) {
            this(tenantId, contactId, callSid, queueId, ivrTreeId, ivrTreeName, null, 0);
        }

        String slotMember() {
            return VoicebotSlotService.member(callSid, sessionNumber);
        }

        /** Without the values of the variables: they are personal data. */
        @Override
        public String toString() {
            return "Handoff[tenantId=" + tenantId + ", contactId=" + contactId + ", callSid=" + callSid
                    + ", ivrNodeId=" + ivrNodeId + ", sessionNumber=" + sessionNumber
                    + ", dynamicVariables=" + dynamicVariables.size() + "]";
        }
    }

    /**
     * URL of the request Twilio makes when the stream of the given bot session ends. The number is part of it so that
     * a repeated or late request of an earlier session can be told from the current one (BE-339).
     *
     * @param xml true for text inside TwiML ({@code &} escaped)
     */
    static String streamEndUrl(String baseUrl, UUID tenantId, int sessionNumber, boolean xml) {
        String url = baseUrl + STREAM_END_PATH + "?tenantId=" + tenantId;
        if (sessionNumber > 0) {
            url += (xml ? "&amp;" : "&") + "session=" + sessionNumber;
        }
        return url;
    }

    private final VoicebotConfigProvider configProvider;
    private final VoicebotPlatformProperties platform;
    private final VoicebotSlotService slots;
    private final MeterRegistry meters;
    private final ElevenLabsClient client;
    private final ElevenLabsBotSessionStore sessionStore;
    private final TelephonyAdapter telephonyAdapter;
    private final ContactEventService contactEventService;
    private final String baseUrl;
    private final PerTenantWarnLimiter skipWarn = new PerTenantWarnLimiter(SKIP_WARN_INTERVAL_SECONDS);

    ElevenLabsVoicebot(VoicebotConfigProvider configProvider,
                       VoicebotPlatformProperties platform,
                       VoicebotSlotService slots,
                       MeterRegistry meters,
                       ElevenLabsClient client,
                       ElevenLabsBotSessionStore sessionStore,
                       TelephonyAdapter telephonyAdapter,
                       ContactEventService contactEventService,
                       @Value("${app.base-url:http://localhost:8080}") String appBaseUrl) {
        this.configProvider = configProvider;
        this.platform = platform;
        this.slots = slots;
        this.meters = meters;
        this.client = client;
        this.sessionStore = sessionStore;
        this.telephonyAdapter = telephonyAdapter;
        this.contactEventService = contactEventService;
        this.baseUrl = StringUtils.trimTrailingCharacter(appBaseUrl, '/');
        log.info("[ElevenLabs] Voicebot active (voicebot.platform.enabled=true); per-tenant configuration");
    }

    /**
     * Result of {@link #connect}.
     *
     * @param twiml          TwiML connecting the caller to the agent; empty when the call cannot be handed over
     * @param fallbackReason why (and with which announcement) the caller must be queued instead; null when connected
     */
    public record ConnectResult(Optional<String> twiml, FallbackReason fallbackReason) {

        public static ConnectResult connected(String twiml) {
            return new ConnectResult(Optional.of(twiml), null);
        }

        /** The bot was not started; the caller is queued with the announcement of {@code reason}. */
        public static ConnectResult notConnected(FallbackReason reason) {
            return new ConnectResult(Optional.empty(), reason);
        }
    }

    /**
     * Takes a bot slot (BE-328), registers the call and opens the VOICEBOT stage. Requires TenantContext of the
     * handoff tenant. The slot is taken BEFORE register-call: a refusal means no request to ElevenLabs at all (its own
     * queue or burst must never start). It is released here on every failure; after success the stream end, the
     * escalation, the post-call webhook, the Twilio status or the slot TTL release it.
     *
     * @return TwiML connecting the caller to the agent, or the reason to queue the caller instead - the caller must
     *         then answer Twilio with the queue announcement. Never throws.
     */
    public ConnectResult connect(Handoff handoff) {
        String token = null;
        boolean slotHeld = false;
        try {
            // Before anything can fail: even an attempt that fails supersedes the earlier sessions of the call (BE-339)
            sessionStore.markAttempt(handoff.tenantId(), handoff.callSid(), handoff.sessionNumber());
            CallSession call = telephonyAdapter.getSession(handoff.callSid())
                    .filter(session -> handoff.tenantId().equals(session.getTenantId()))
                    .orElse(null);
            if (call == null) {
                log.error("[ElevenLabs] No call session of this tenant: callSid={}, contactId={}",
                        handoff.callSid(), handoff.contactId());
                return ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE);
            }
            String from = numberOrAnonymous(call.getFrom());
            String to = numberOrAnonymous(call.getTo());
            ElevenLabsBotSession session = new ElevenLabsBotSession(handoff.tenantId(), handoff.contactId(),
                    handoff.callSid(), handoff.queueId(), null, handoff.ivrTreeId(), handoff.ivrNodeId(),
                    handoff.sessionNumber(), Instant.now());

            // A NEW call needs a usable, enabled configuration (the caller checked the availability just before; a
            // concurrent disable or deletion lands here and takes the queue path).
            VoicebotRuntimeConfig config = configProvider.find(handoff.tenantId())
                    .filter(VoicebotRuntimeConfig::enabled)
                    .filter(VoicebotRuntimeConfig::isComplete)
                    .orElseThrow(() -> new ElevenLabsException("no usable voicebot configuration for the tenant"));
            if (handoff.sessionNumber() > 1) {
                // One slot per call: whatever an earlier session still holds is not needed any more (BE-339)
                slots.releaseOtherSessions(handoff.tenantId(), handoff.callSid(), handoff.sessionNumber());
            }
            VoicebotSlotService.Acquisition acquisition =
                    slots.acquire(handoff.tenantId(), handoff.slotMember(), config.maxConcurrentCalls());
            if (acquisition != VoicebotSlotService.Acquisition.ACQUIRED
                    && acquisition != VoicebotSlotService.Acquisition.ALREADY_HELD) {
                return skipped(handoff, acquisition);
            }
            // Only a slot taken NOW is ours to release: ALREADY_HELD belongs to an earlier attempt of the same call
            // (repeated /voice) whose bot session may still be live.
            slotHeld = acquisition == VoicebotSlotService.Acquisition.ACQUIRED;
            // Twilio is waiting: both attempts together stay within the read timeout (at most 4 s).
            Duration budget = platform.getReadTimeout();
            long started = System.nanoTime();
            token = newSession(session);
            ElevenLabsClient.RegisteredCall registered;
            try {
                registered = register(config, from, to, handoff, token, budget.dividedBy(2));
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
                registered = register(config, from, to, handoff, token, left);
            }

            // Before the stream starts: without it the end of the stream could not be handled.
            sessionStore.saveForCall(session.withConversationId(registered.conversationId()));
            linkConversation(token, session, handoff, registered.conversationId());
            log.info("[ElevenLabs] Call handed over to the agent: callSid={}, contactId={}, conversationId={}",
                    handoff.callSid(), handoff.contactId(), registered.conversationId());
            return ConnectResult.connected(continueAfterStream(registered.twiml(), handoff.tenantId(), handoff.sessionNumber()));
        } catch (ElevenLabsException e) {
            // expected failures (provider error, config disabled between availability check and connect): no trace
            log.warn("[ElevenLabs] Cannot hand the call over: callSid={}, contactId={}, error={}",
                    handoff.callSid(), handoff.contactId(), e.getMessage());
            discardSession(token, handoff);
            releaseSlot(handoff, slotHeld);
            return ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE);
        } catch (Exception e) {
            log.error("[ElevenLabs] Cannot hand the call over: callSid={}, contactId={}, error={}",
                    handoff.callSid(), handoff.contactId(), e.getMessage(), e);
            // The call goes elsewhere, so the token must not stay usable for it.
            discardSession(token, handoff);
            releaseSlot(handoff, slotHeld);
            return ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE);
        }
    }

    private ConnectResult skipped(Handoff handoff, VoicebotSlotService.Acquisition acquisition) {
        return switch (acquisition) {
            case TENANT_LIMIT, GLOBAL_CEILING -> {
                countSkip(handoff, "CAPACITY", acquisition);
                yield ConnectResult.notConnected(FallbackReason.CAPACITY_REACHED);
            }
            case PAUSED -> {
                countSkip(handoff, "PAUSED", acquisition);
                yield ConnectResult.notConnected(FallbackReason.BOT_PAUSED);
            }
            // Redis failed: already counted and logged by the slot service; the bot is simply unavailable (also for a
            // tenant without a limit: the capacity is unknown, the caller goes to the queue). The reply of a script
            // that did run may have been lost, so the slot is released best effort (it never throws).
            case UNAVAILABLE -> {
                slots.release(handoff.tenantId(), handoff.slotMember());
                yield ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE);
            }
            case ACQUIRED, ALREADY_HELD -> ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE);
        };
    }

    /** WARN at most once per interval (every call above the limit lands here); the CallSid only at DEBUG. */
    private void countSkip(Handoff handoff, String reason, VoicebotSlotService.Acquisition cause) {
        meters.counter(METRIC_CALLS_SKIPPED, "reason", reason).increment();
        slots.recordSkipped(handoff.tenantId(), reason);
        log.debug("[ElevenLabs] Bot skipped: callSid={}, contactId={}, cause={}",
                handoff.callSid(), handoff.contactId(), cause);
        skipWarn.tryAcquire(handoff.tenantId()).ifPresent(suppressed -> log.warn(
                "[ElevenLabs] Bot skipped, the caller goes to the queue: tenant={}, reason={}, cause={}, "
                + "skippedSinceLastWarn={}", handoff.tenantId(), reason, cause, suppressed));
    }

    private void releaseSlot(Handoff handoff, boolean slotHeld) {
        if (slotHeld) {
            slots.release(handoff.tenantId(), handoff.slotMember());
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
                    + "<Redirect method=\"POST\">"
                    + streamEndUrl(baseUrl, session.tenantId(), session.sessionNumber(), true)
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
                                                     Handoff handoff, String token, Duration timeout) {
        Map<String, String> variables = new LinkedHashMap<>(handoff.dynamicVariables());
        // Last, so that nothing can replace the token
        variables.put(SESSION_TOKEN_VARIABLE, token);
        return client.registerCall(config, from, to, variables, timeout);
    }

    /**
     * Twilio runs what follows {@code <Connect><Stream>} when the other side closes the stream, not after a hang-up.
     * It can also run it after a REST redirect of a successful escalation (seen live), so the stream-end endpoint
     * has to be safe then. The TwiML has passed the client's allow-list, so it ends with the response tag.
     */
    private String continueAfterStream(String twiml, UUID tenantId, int sessionNumber) {
        // Without the ">": XML allows whitespace before it.
        int end = twiml.lastIndexOf("</Response");
        return twiml.substring(0, end)
                + "<Redirect method=\"POST\">" + streamEndUrl(baseUrl, tenantId, sessionNumber, true) + "</Redirect>"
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
        if (handoff.sessionNumber() > 0) {
            metadata.put(META_BOT_SESSION, handoff.sessionNumber());
        }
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
