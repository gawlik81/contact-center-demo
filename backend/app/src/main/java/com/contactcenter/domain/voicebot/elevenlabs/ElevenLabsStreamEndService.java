package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.contactcenter.domain.voicebot.ConditionalOnVoicebotEnabled;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.Fallback;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackReason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Decides what happens to a caller who is still on the line after the agent's stream has closed (BE-308). A caller
 * who hangs up never gets here. A successful escalation can: Twilio was seen to run the redirect that follows the
 * stream even though the call had been given new TwiML. That is harmless - the answer leads to the same wait
 * conference and the contact is not queued again.
 *
 * <p>A call the agent ended is completed here, before the hang-up (BE-312).
 *
 * <p>The call is hung up only on proof that the agent ended it on purpose ({@code end_call} as termination reason or in
 * the transcript)
 * and only if the agent never asked for a consultant: after a failed or unconfirmed escalation it says goodbye too.
 * Everything else - provider error, no credits, concurrency limit, an answer we cannot get - goes to the queue,
 * because dropping a caller is worse than ringing a consultant for nothing. Of the termination reasons only the
 * {@code end_call} one is trusted; the others do not tell the cases apart (BE-301).
 *
 * <p>A passing Redis or database error is given one more request before the caller is let go. Every request writes
 * one "Stream end" line with what was read, never with conversation content.
 */
@Slf4j
@Service
@ConditionalOnVoicebotEnabled
public class ElevenLabsStreamEndService {

    /**
     * An unfinished conversation without the {@code end_call} reason is read again, one second apart, until this much
     * time has passed since the first request: {@code done} was seen up to 4.3 s after the end. Bounded by time, not
     * only by count, so that slow reads do not add up to a long silence.
     */
    static final Duration RECHECK_WINDOW = Duration.ofSeconds(5);
    /** Safety cap on the re-reads. */
    static final int MAX_RECHECKS = 6;

    private static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";
    static final String HANGUP_TWIML = XML + "<Response><Hangup/></Response>";
    static final String UNAVAILABLE_TWIML = XML + "<Response><Say language=\"pl-PL\">Przepraszamy, nie możemy teraz "
            + "połączyć z konsultantem. Prosimy zadzwonić później.</Say><Hangup/></Response>";

    private final ElevenLabsPocBridge pocBridge;
    private final ElevenLabsBotSessionStore sessionStore;
    private final ElevenLabsClient client;
    private final ElevenLabsEscalationService escalationService;
    private final ElevenLabsHandoffStore handoffStore;
    private final String baseUrl;

    ElevenLabsStreamEndService(ElevenLabsPocBridge pocBridge,
                               ElevenLabsBotSessionStore sessionStore,
                               ElevenLabsClient client,
                               ElevenLabsEscalationService escalationService,
                               ElevenLabsHandoffStore handoffStore,
                               @Value("${app.base-url:http://localhost:8080}") String appBaseUrl) {
        this.pocBridge = pocBridge;
        this.sessionStore = sessionStore;
        this.client = client;
        this.escalationService = escalationService;
        this.handoffStore = handoffStore;
        this.baseUrl = StringUtils.trimTrailingCharacter(appBaseUrl, '/');
    }

    /** TODO(BE-324): replace with a per-tenant check (a session of the tenant is enough to finish its call). */
    public boolean handles(UUID tenantId) {
        return pocBridge.handles(tenantId);
    }

    private enum Decision { HANGUP_END_CALL, RECHECK, QUEUE, BUSY_RETRY, ERROR_RETRY, UNAVAILABLE }

    /** What one request has read, for the log line. */
    private static final class Seen {
        private UUID contactId;
        private String status = "not-read";
        private String endCall = "unknown";
        private String terminationReason = "";
        private boolean escalationRequested;
        private String handoffDone = "unknown";
    }

    /**
     * @param callSid CallSid of an authenticated Twilio request for the PoC tenant
     * @param attempt number of re-reads of the conversation already made
     * @param since   epoch millis of the first request, 0 when this is it
     * @param retried true when this request is the one more try after an error
     * @return TwiML for Twilio; never throws
     */
    public String twimlAfterStream(String callSid, int attempt, long since, boolean retried) {
        long started = since > 0 ? since : System.currentTimeMillis();
        Seen seen = new Seen();
        try {
            ElevenLabsBotSession session = sessionStore.findByCall(callSid)
                    .filter(found -> handles(found.tenantId()))
                    .orElse(null);
            if (session == null) {
                return answer(Decision.UNAVAILABLE, UNAVAILABLE_TWIML, callSid, attempt, retried, seen);
            }
            seen.contactId = session.contactId();
            seen.escalationRequested = handoffStore.isRequested(session.contactId());
            seen.handoffDone = handoffDone(session.contactId());

            FallbackReason reason;
            if (seen.escalationRequested) {
                reason = FallbackReason.ESCALATION_REQUESTED;
            } else if (session.conversationId() == null) {
                reason = FallbackReason.BOT_UNAVAILABLE;
            } else {
                reason = FallbackReason.STREAM_DROPPED;
                Optional<ElevenLabsClient.Conversation> conversation = read(session);
                seen.status = conversation.map(ElevenLabsClient.Conversation::status).orElse("unreadable");
                if (conversation.isPresent()) {
                    seen.endCall = String.valueOf(conversation.get().endedByAgent());
                    seen.terminationReason = conversation.get().terminationReason();
                    if (conversation.get().agentEnded()) {
                        escalationService.completeEndedByBot(session);
                        return answer(Decision.HANGUP_END_CALL, HANGUP_TWIML, callSid, attempt, retried, seen);
                    }
                    if (!conversation.get().finished() && attempt < MAX_RECHECKS
                            && System.currentTimeMillis() - started < RECHECK_WINDOW.toMillis()) {
                        return answer(Decision.RECHECK, redirectTwiml(1, attempt + 1, started, retried),
                                callSid, attempt, retried, seen);
                    }
                }
            }

            Fallback fallback = escalationService.fallbackToQueue(session, reason);
            return switch (fallback.status()) {
                case QUEUED -> answer(Decision.QUEUE, fallback.twiml(), callSid, attempt, retried, seen);
                // The other holder may still fail, so ask again; its lock expires after 30 s.
                case BUSY -> answer(Decision.BUSY_RETRY, redirectTwiml(2, attempt, started, retried),
                        callSid, attempt, retried, seen);
                case ERROR -> afterError(callSid, attempt, started, retried, seen);
                case UNAVAILABLE -> answer(Decision.UNAVAILABLE, UNAVAILABLE_TWIML, callSid, attempt, retried, seen);
            };
        } catch (Exception e) {
            log.error("[ElevenLabs] End of stream failed: callSid={}, error={}",
                    callSid, e.getClass().getSimpleName());
            return afterError(callSid, attempt, started, retried, seen);
        }
    }

    private String afterError(String callSid, int attempt, long started, boolean retried, Seen seen) {
        return retried
                ? answer(Decision.UNAVAILABLE, UNAVAILABLE_TWIML, callSid, attempt, true, seen)
                : answer(Decision.ERROR_RETRY, redirectTwiml(1, attempt, started, true), callSid, attempt, false, seen);
    }

    private String answer(Decision decision, String twiml, String callSid, int attempt, boolean retried, Seen seen) {
        log.info("[ElevenLabs] Stream end: decision={}, status={}, endCall={}, terminationReason=\"{}\", "
                 + "attempt={}, retried={}, escalationRequested={}, handoffDone={}, callSid={}, contactId={}",
                decision, seen.status, seen.endCall, seen.terminationReason, attempt, retried,
                seen.escalationRequested, seen.handoffDone, callSid, seen.contactId);
        return twiml;
    }

    /** For the log line only, so a failure here changes nothing. */
    private String handoffDone(UUID contactId) {
        try {
            return String.valueOf(handoffStore.isDone(contactId));
        } catch (Exception e) {
            return "unknown";
        }
    }

    private Optional<ElevenLabsClient.Conversation> read(ElevenLabsBotSession session) {
        try {
            VoicebotRuntimeConfig config = pocBridge.runtimeConfig(session.tenantId()).orElse(null);
            if (config == null) {
                log.warn("[ElevenLabs] Conversation not readable, no configuration for the tenant: contactId={}",
                        session.contactId());
                return Optional.empty();
            }
            return Optional.of(client.fetchConversation(config, session.conversationId()));
        } catch (ElevenLabsException e) {
            log.warn("[ElevenLabs] Conversation not readable: contactId={}, error={}",
                    session.contactId(), e.getMessage());
            return Optional.empty();
        }
    }

    private String redirectTwiml(int pauseSeconds, int attempt, long started, boolean retried) {
        return XML + "<Response><Pause length=\"" + pauseSeconds + "\"/><Redirect method=\"POST\">"
                + baseUrl + ElevenLabsVoicebot.STREAM_END_PATH + "?tenantId=" + pocBridge.tenantId()
                + "&amp;attempt=" + attempt + "&amp;since=" + started + (retried ? "&amp;retried=true" : "") + "</Redirect></Response>";
    }
}
