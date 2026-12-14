package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.ivr.IvrEngineService;
import com.contactcenter.domain.ivr.IvrEngineService.BotExit;
import com.contactcenter.domain.ivr.IvrEngineService.BotExitState;
import com.contactcenter.domain.ivr.IvrEngineService.BotResume;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotSlotService;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Moves the caller from the bot to the human queue, the same way an IVR queue transfer does: on the agent's
 * {@code escalate} tool (BE-306) and, without the bot, when the bot fails (BE-308, {@link #fallbackToQueue}). Both
 * share one lock and one "done" mark, so a contact is queued once.
 *
 * <p>Order: store the context, redirect the caller into {@code contact-{contactId}}, then queue and publish. Nothing
 * is queued and "transferred" is not reported before the redirect is known to have taken effect, otherwise a
 * consultant could be rung for a caller who is still talking to the bot. The redirect closes the bot's stream, so
 * nobody can ask again afterwards: the steps that follow are retried here.
 *
 * <p>Unknown redirect result (no answer from Twilio, 5xx). Two situations look the same and are covered separately:
 * <ul>
 *   <li>not applied - the bot is alive: it gets "unconfirmed" and calls again; that call redirects again, unless the
 *       conference turns out to exist (redirecting a waiting caller once more would end the conference);</li>
 *   <li>applied - the bot is gone: a background check looks for the conference and queues the contact when found. It
 *       cannot be asked at once, the caller enters the conference only after the announcement.</li>
 * </ul>
 *
 * <p>BE-336: when the VOICEBOT node has an "escalate" output, the redirect leads to the end-of-stream endpoint
 * instead of a conference and the IVR continues at that node ({@link #resumeIvr}); nothing is queued here. No
 * background check is needed: the arrival of that request is itself the proof that the redirect was applied.
 */
@Slf4j
@Service
public class ElevenLabsEscalationService {

    public enum Outcome {
        /** The caller has been redirected; also returned for repeated and parallel calls. */
        TRANSFERRED,
        /** A redirect was sent but is not confirmed; a bot that can still hear this has to call again. */
        UNCONFIRMED,
        /** A parallel call is still working on it. */
        IN_PROGRESS,
        /** Nothing was queued; calling again may succeed. */
        FAILED_RETRYABLE,
        /** Nothing was queued and calling again will not help. */
        FAILED,
        /** Unknown or expired session token, or a session of another tenant. */
        UNKNOWN_SESSION,
        /** The token belongs to an earlier bot session of the call; the current one is not touched (BE-339). */
        SUPERSEDED
    }

    /** Result of the {@code save_data} tool (BE-338). */
    public enum SaveOutcome {
        SAVED,
        /** Stored, but some items did not fit the limit of what the consultant sees; IVR variables are all kept. */
        PARTIAL,
        /** The call had no non-empty value in {@code collected_data}. */
        NO_DATA,
        /** The contact no longer waits for the IVR: nothing was stored. */
        TOO_LATE,
        /** Redis or the database failed; calling again may succeed. */
        FAILED,
        /** Unknown or expired session token, or a session of another tenant. */
        UNKNOWN_SESSION
    }

    /** Why the contact is queued without the bot asking for it; the text is what the caller hears. */
    public enum FallbackReason {
        BOT_UNAVAILABLE("Asystent głosowy jest chwilowo niedostępny. Łączymy z konsultantem, proszę czekać."),
        /** The agent asked for a consultant but the escalation did not go through. */
        ESCALATION_REQUESTED("Łączymy z konsultantem, proszę czekać."),
        STREAM_DROPPED("Rozmowa z asystentem została przerwana. Łączymy z konsultantem, proszę czekać."),
        /** The tenant's or the platform's limit of concurrent bot calls is reached (BE-328). */
        CAPACITY_REACHED("Asystent głosowy jest teraz zajęty. Łączymy z konsultantem, proszę czekać.", "CAPACITY"),
        /** The tenant's limit is 0, the bot is paused: the text does not hint at a passing "busy" state (BE-328). */
        BOT_PAUSED("Łączymy z konsultantem, proszę czekać.", "PAUSED");

        private final String announcement;
        /** Value of {@code bot_skipped_reason} in the VOICEBOT stage; null when the bot was not skipped on purpose. */
        private final String skippedReason;

        FallbackReason(String announcement) {
            this(announcement, null);
        }

        FallbackReason(String announcement, String skippedReason) {
            this.announcement = announcement;
            this.skippedReason = skippedReason;
        }

        /** {@code CAPACITY} / {@code PAUSED} for the reasons that skip the bot on purpose, otherwise null. */
        public String skippedReason() {
            return skippedReason;
        }
    }

    public enum FallbackStatus {
        /** The contact is queued (now or earlier). */
        QUEUED,
        /** Somebody else is handing the contact off right now. */
        BUSY,
        /** No queue, or the call is over: nothing was queued. */
        UNAVAILABLE,
        /** Redis or the database failed; asking again may succeed. */
        ERROR
    }

    /** @param twiml the announcement and the wait conference; null when {@code UNAVAILABLE} or {@code ERROR} */
    public record Fallback(FallbackStatus status, String twiml) {}

    private static final Set<String> WAITING_FOR_AGENT = Set.of("QUEUED", "ASSIGNED", "ACTIVE", "ON_HOLD");
    private static final String OUTCOME_ESCALATED = "ESCALATED";
    private static final String OUTCOME_FALLBACK = "FALLBACK";
    private static final String OUTCOME_COMPLETED_BY_BOT = "COMPLETED_BY_BOT";

    static final String ROUTING_KEY_CONTACT_QUEUED = "contact.queued";
    /** Delays of the retries of the steps that follow a successful redirect. */
    static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(10), Duration.ofSeconds(30));
    /** Waits between the checks of an unconfirmed redirect; the first one lets the announcement finish. */
    static final List<Duration> CONFIRM_DELAYS = List.of(
            Duration.ofSeconds(6), Duration.ofSeconds(6), Duration.ofSeconds(10), Duration.ofSeconds(20),
            Duration.ofSeconds(40), Duration.ofSeconds(60));
    private static final Duration DUPLICATE_POLL = Duration.ofMillis(100);
    /** How long the end of the stream waits for the lock before it asks Twilio to come back (BE-336). */
    private static final Duration RESUME_LOCK_WAIT = Duration.ofSeconds(3);

    private final ElevenLabsBotSessionStore sessionStore;
    private final ElevenLabsHandoffStore handoffStore;
    private final VoicebotSlotService slots;
    private final TelephonyAdapter telephonyAdapter;
    private final IvrEngineService ivrEngineService;
    private final ContactService contactService;
    private final ContactEventService contactEventService;
    private final QueueService queueService;
    private final RabbitTemplate rabbitTemplate;
    private final TaskScheduler taskScheduler;
    private final String baseUrl;
    /**
     * How long a parallel call waits for the first one: above the nominal worst case of the Twilio requests of one
     * call (a conference lookup and a redirect, each 2 s connect + 3 s read, no SDK retries).
     */
    private Duration duplicateWait = Duration.ofSeconds(12);

    ElevenLabsEscalationService(ElevenLabsBotSessionStore sessionStore,
                                ElevenLabsHandoffStore handoffStore,
                                VoicebotSlotService slots,
                                TelephonyAdapter telephonyAdapter,
                                IvrEngineService ivrEngineService,
                                ContactService contactService,
                                ContactEventService contactEventService,
                                QueueService queueService,
                                RabbitTemplate rabbitTemplate,
                                TaskScheduler taskScheduler,
                                @Value("${app.base-url:http://localhost:8080}") String appBaseUrl) {
        this.sessionStore = sessionStore;
        this.handoffStore = handoffStore;
        this.slots = slots;
        this.telephonyAdapter = telephonyAdapter;
        this.ivrEngineService = ivrEngineService;
        this.contactService = contactService;
        this.contactEventService = contactEventService;
        this.queueService = queueService;
        this.rabbitTemplate = rabbitTemplate;
        this.taskScheduler = taskScheduler;
        // A trailing slash would produce "//api/..." callback URLs (as in TwilioWebhookController).
        this.baseUrl = StringUtils.trimTrailingCharacter(appBaseUrl, '/');
    }

    void setDuplicateWait(Duration duplicateWait) {
        this.duplicateWait = duplicateWait;
    }

    /**
     * Escalates the call behind the session token. Tenant, contact, call and queue come from the server-side session
     * only. Never throws; sets and clears TenantContext itself.
     */
    public Outcome escalate(String sessionToken, ElevenLabsHandoffContext context) {
        return escalate(null, sessionToken, context);
    }

    /**
     * Same, for the per-tenant route (BE-325): the session must belong to {@code expectedTenantId}, the tenant of the
     * URL the tool secret was verified for. A session of another tenant is answered exactly like an unknown token
     * ({@link Outcome#UNKNOWN_SESSION}, nothing touched), so a token cannot be probed across tenants.
     *
     * @param expectedTenantId null only for the legacy global route
     */
    public Outcome escalate(UUID expectedTenantId, String sessionToken, ElevenLabsHandoffContext context) {
        UUID contactId = null;
        ElevenLabsBotSession owned = null;
        try {
            ElevenLabsBotSession session = sessionStore.find(sessionToken).orElse(null);
            if (session == null) {
                log.warn("[ElevenLabs] escalate: unknown session");
                return Outcome.UNKNOWN_SESSION;
            }
            if (expectedTenantId != null && !expectedTenantId.equals(session.tenantId())) {
                log.warn("[ElevenLabs] escalate: session of another tenant than the URL's");
                return Outcome.UNKNOWN_SESSION;
            }
            contactId = session.contactId();
            if (isSuperseded(session)) {
                // The token stays valid for its post-call, but it must not move the call of a later session (BE-339)
                log.warn("[ElevenLabs] escalate: session of an earlier bot session of the call: contactId={}, "
                         + "session={}", contactId, session.sessionNumber());
                return Outcome.SUPERSEDED;
            }
            owned = session;
            // Before the "requested" mark: an end of the stream that sees the mark must also see the data (BE-337).
            saveBotData(session, context);
            // Before anything can fail: whatever the result, the caller was promised a consultant.
            handoffStore.markRequested(contactId, session.sessionNumber());

            if (handoffStore.isDone(contactId, session.sessionNumber())) {
                releaseSlot(session);
                return Outcome.TRANSFERRED;
            }
            Optional<String> lock = handoffStore.tryLock(contactId, session.sessionNumber());
            if (lock.isEmpty()) {
                Outcome parallel = awaitParallelCall(session);
                if (parallel == Outcome.TRANSFERRED) {
                    releaseSlot(session);
                }
                if (parallel == Outcome.IN_PROGRESS) {
                    owned = null; // the holder of the lock is still working with the data
                }
                return parallel;
            }
            TenantContext.setTenantId(session.tenantId());
            try {
                // Again under the lock: the previous holder may have finished since the check above.
                Outcome outcome = handoffStore.isDone(contactId, session.sessionNumber()) || leftTheBotForTheIvr(session)
                        ? Outcome.TRANSFERRED : handOff(session, context);
                if (outcome == Outcome.TRANSFERRED) {
                    // The caller leaves the bot: its slot is free (idempotent; UNCONFIRMED keeps it until the stream ends).
                    releaseSlot(session);
                }
                return outcome;
            } finally {
                TenantContext.clear();
                unlock(session, lock.get());
            }
        } catch (Exception e) {
            // Class name only: Redis errors can quote the key, which contains the session token.
            log.error("[ElevenLabs] escalate failed: contactId={}, error={}", contactId, e.getClass().getSimpleName());
            return Outcome.FAILED_RETRYABLE;
        } finally {
            if (owned != null) {
                discardBotDataIfNeverResumed(owned);
            }
        }
    }

    /**
     * The agent's {@code save_data} tool (BE-338): data for the IVR that resumes at {@code next} or {@code fallback}.
     * Stored like the data of {@code escalate} (which takes precedence) and on the VOICEBOT stage; the call is not
     * moved and nothing is queued. Never throws; sets and restores TenantContext itself.
     *
     * @param expectedTenantId the tenant of the URL the tool secret was verified for
     * @param context          only its {@code collected_data} is used
     */
    public SaveOutcome saveData(UUID expectedTenantId, String sessionToken, ElevenLabsHandoffContext context) {
        UUID contactId = null;
        try {
            ElevenLabsBotSession session = sessionStore.find(sessionToken)
                    .filter(found -> found.tenantId().equals(expectedTenantId))
                    .orElse(null);
            if (session == null) {
                log.warn("[ElevenLabs] save_data: unknown session");
                return SaveOutcome.UNKNOWN_SESSION;
            }
            contactId = session.contactId();
            if (context.collectedData().isEmpty()) {
                return SaveOutcome.NO_DATA;
            }
            if (isSuperseded(session)) {
                // A late call of an earlier bot session must not change the variables of the current flow (BE-339)
                log.info("[ElevenLabs] save_data: earlier bot session of the call: contactId={}, session={}",
                        contactId, session.sessionNumber());
                return SaveOutcome.TOO_LATE;
            }
            SaveOutcome[] result = {SaveOutcome.TOO_LATE};
            asTenant(session.tenantId(), () -> {
                if (!waitsForTheIvr(session)) {
                    return;
                }
                Set<String> declared = ivrEngineService.botVariables(
                        session.tenantId(), session.ivrTreeId(), session.ivrNodeId());
                Map<String, String> variables = new LinkedHashMap<>(context.scalarData());
                variables.keySet().retainAll(declared);
                if (handoffStore.collect(session.contactId(), session.sessionNumber(), variables)) {
                    int omitted = storeCollected(session, context, declared);
                    result[0] = omitted == 0 ? SaveOutcome.SAVED : SaveOutcome.PARTIAL;
                }
            });
            // No values in the log: they are what the caller said
            log.info("[ElevenLabs] save_data: contactId={}, outcome={}, items={}",
                    contactId, result[0], context.collectedData().size());
            return result[0];
        } catch (Exception e) {
            // Class name only: Redis errors can quote the key, which contains the session token.
            log.error("[ElevenLabs] save_data failed: contactId={}, error={}", contactId, e.getClass().getSimpleName());
            return SaveOutcome.FAILED;
        }
    }

    /**
     * False once the call has been queued, completed or taken back by the IVR. The contact stays in IVR after a resume,
     * so the marks are checked too; the store refuses the write itself when the data was dropped in the meantime.
     */
    private boolean waitsForTheIvr(ElevenLabsBotSession session) {
        UUID contactId = session.contactId();
        return !isSuperseded(session)
                && !handoffStore.isDone(contactId, session.sessionNumber())
                && handoffStore.resumedTwiml(contactId, session.sessionNumber()).isEmpty()
                && contactService.findContactEntity(contactId, session.tenantId())
                        .map(contact -> "IVR".equals(contact.getStatus())).orElse(false);
    }

    /**
     * What this call told, for the consultant. Merged into the stage, never replacing it, so it cannot lose or undo
     * what another call has written. A failure is thrown: the agent is told to try again.
     *
     * @return number of items that did not fit
     */
    private int storeCollected(ElevenLabsBotSession session, ElevenLabsHandoffContext context, Set<String> declared) {
        // scalars first (lower-case keys), then objects and arrays, which the IVR cannot use
        Map<String, String> items = new LinkedHashMap<>(context.scalarData());
        context.collectedData().forEach((key, value) -> {
            if (!items.containsKey(key.toLowerCase(Locale.ROOT))) {
                items.put(key, value);
            }
        });
        Map<String, Object> patch = Map.of(ElevenLabsVoicebot.META_BOT_PROVIDER, ElevenLabsVoicebot.BOT_PROVIDER,
                CollectedDataMerge.DATA, items);
        // objects and arrays the per-call limit of the context has already cut off
        int cut = Math.max(0, context.collectedData().size() + context.omittedEntries() - items.size());
        int[] omitted = {cut};
        UnaryOperator<Map<String, Object>> change = current -> {
            CollectedDataMerge.Result merged = CollectedDataMerge.merge(current, patch, false, declared);
            omitted[0] = cut + merged.omitted();
            return merged.metadata();
        };
        if (!contactEventService.updateVoicebotMetadata(session.contactId(), session.tenantId(),
                session.sessionNumber(), change)) {
            contactEventService.openVoicebot(session.contactId(), session.tenantId(), null, null,
                    withBotSession(session, change.apply(Map.of())));
        }
        return omitted[0];
    }

    /**
     * Personal data is not left in Redis once the IVR will not (or no longer needs to) read it (BE-337). Kept while the
     * contact is still in IVR: a redirect to the IVR, a retry or an unconfirmed redirect may need it.
     */
    private void discardBotDataIfNeverResumed(ElevenLabsBotSession session) {
        UUID contactId = session.contactId();
        try {
            asTenant(session.tenantId(), () -> {
                if (handoffStore.isDone(contactId, session.sessionNumber())
                        || handoffStore.resumedTwiml(contactId, session.sessionNumber()).isPresent()
                        || contactService.findContactEntity(contactId, session.tenantId())
                                .map(Contact::getStatus).filter(status -> !"IVR".equals(status)).isPresent()) {
                    discardBotData(session);
                }
            });
        } catch (Exception e) {
            log.warn("[ElevenLabs] Bot data left to expire: contactId={}, error={}",
                    contactId, e.getClass().getSimpleName());
        }
    }

    /** Best effort; the key expires anyway. The data shown to the consultant is on the VOICEBOT stage, not here. */
    void discardBotData(ElevenLabsBotSession session) {
        discardBotData(session.contactId(), session.sessionNumber());
    }

    /** As above, for one session of the contact addressed by its number. */
    void discardBotData(UUID contactId, int sessionNumber) {
        try {
            handoffStore.deleteBotData(contactId, sessionNumber);
        } catch (Exception e) {
            log.warn("[ElevenLabs] Bot data left to expire: contactId={}, error={}",
                    contactId, e.getClass().getSimpleName());
        }
    }

    /**
     * Twilio reported the call over: no TwiML will be asked for any more, so the data of every bot session of the call
     * goes (the session without a number and numbers 1 up to the latest). Never throws.
     */
    public void discardBotDataOfEndedCall(UUID tenantId, String callSid) {
        try {
            sessionStore.findByCall(callSid)
                    .filter(session -> session.tenantId().equals(tenantId))
                    .ifPresent(session -> {
                        for (int number = 0; number <= session.sessionNumber(); number++) {
                            discardBotData(session.contactId(), number);
                        }
                    });
        } catch (Exception e) {
            log.warn("[ElevenLabs] Bot data left to expire: callSid={}, error={}",
                    callSid, e.getClass().getSimpleName());
        }
    }

    /** The answer already given to Twilio when the IVR took this call back after the bot (BE-336). */
    Optional<String> resumedTwiml(ElevenLabsBotSession session) {
        return handoffStore.resumedTwiml(session.contactId(), session.sessionNumber());
    }

    /**
     * The answer given when the IVR took the call back after an EARLIER bot session of the same call, for the repeated
     * or late request of that session (BE-339); empty when nothing is stored (any more).
     */
    Optional<String> resumedTwiml(UUID contactId, int sessionNumber) {
        return handoffStore.resumedTwiml(contactId, sessionNumber);
    }

    /**
     * True when a later bot session of the call has been prepared: the token (or the end-of-stream request) of this
     * one must not steer the call any more (BE-339). A session without a number is never superseded by itself, and
     * when the latest session cannot be read nothing is refused.
     */
    boolean isSuperseded(ElevenLabsBotSession session) {
        return isSuperseded(session.tenantId(), session.callSid(), session.sessionNumber());
    }

    boolean isSuperseded(UUID tenantId, String callSid, int sessionNumber) {
        try {
            return sessionStore.latestNumber(tenantId, callSid).orElse(0) > sessionNumber;
        } catch (Exception e) {
            log.warn("[ElevenLabs] Latest bot session of the call not readable: callSid={}, error={}",
                    callSid, e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Continues the IVR at an output of the call's VOICEBOT node (BE-336), at most once per call. Takes the same
     * lock as the escalation, so a caller is never moved by both. Redis and database errors are thrown: the end of
     * the stream gives them one more try.
     *
     * @param requestedExit the exit seen by the caller; an escalation requested in the meantime wins
     * @return TwiML for the Twilio request in progress; empty when the output is not configured (or the session
     *         carries no node), and the call has to end as it did before BE-336
     */
    Optional<String> resumeIvr(ElevenLabsBotSession session, BotExit requestedExit) {
        UUID tenantId = session.tenantId();
        UUID contactId = session.contactId();
        TenantContext.Snapshot previous = TenantContext.snapshot();
        try {
            TenantContext.clear();
            TenantContext.setTenantId(tenantId);
            // A node without any output: no lock and no waiting, the call ends exactly as before BE-336.
            try {
                if (Arrays.stream(BotExit.values()).allMatch(exit -> ivrEngineService.botExitState(
                        tenantId, session.ivrTreeId(), session.ivrNodeId(), exit) == BotExitState.NOT_CONFIGURED)) {
                    return Optional.empty();
                }
            } catch (Exception e) {
                // An unreadable tree counts as "no output": it must not stop a normal end of the call.
                log.warn("[ElevenLabs] IVR outputs not readable: contactId={}, error={}",
                        contactId, e.getClass().getSimpleName());
                return waitingTwimlIfReadable(session);
            }
            Optional<String> lock = awaitLock(session);
            if (lock.isEmpty()) {
                return Optional.of(comeBackTwiml(tenantId, session.sessionNumber()));
            }
            try {
                Optional<String> earlier = handoffStore.resumedTwiml(contactId, session.sessionNumber());
                if (earlier.isPresent()) {
                    return earlier;
                }
                Contact contact = contactService.findContactEntity(contactId, tenantId).orElse(null);
                // An earlier attempt may have queued the caller and failed before its answer was stored.
                if (isWaitingForAgent(contact)) {
                    return Optional.of(waitingTwiml(session, contact));
                }
                BotExit exit = handoffStore.isRequested(contactId, session.sessionNumber()) ? BotExit.ESCALATE : requestedExit;
                BotExitState state = ivrEngineService.botExitState(
                        tenantId, session.ivrTreeId(), session.ivrNodeId(), exit);
                // A node that is gone: escalation and fallback queue the caller anyway; only "next" would hang up.
                if (state == BotExitState.NOT_CONFIGURED
                        || (state == BotExitState.NODE_GONE && exit != BotExit.NEXT)) {
                    return Optional.empty();
                }
                if (handoffStore.isDone(contactId, session.sessionNumber()) || contact == null || !"IVR".equals(contact.getStatus())) {
                    return Optional.empty();
                }
                recordBotOutcome(session, exit);
                String twiml = ivrEngineService.resumeAfterBot(new BotResume(session.callSid(), tenantId, contactId,
                        session.ivrTreeId(), session.ivrNodeId(), session.queueId(), exit, baseUrl,
                        botData(session), session.sessionNumber()));
                if (!twiml.contains("<Conference")) {
                    // Queued, but the pending conference state was lost (Redis): never hang up a queued caller.
                    Contact after = contactService.findContactEntity(contactId, tenantId).orElse(null);
                    if (isWaitingForAgent(after)) {
                        twiml = waitingTwiml(session, after);
                    }
                }
                try {
                    handoffStore.markResumed(contactId, session.sessionNumber(), repeatableAnswer(session, twiml));
                    // The variables are in the IVR session now and repeats get the stored TwiML: drop the PII.
                    handoffStore.deleteBotData(contactId, session.sessionNumber());
                } catch (Exception e) {
                    log.warn("[ElevenLabs] Resume mark not stored or bot data not removed: contactId={}, error={}",
                            contactId, e.getClass().getSimpleName());
                }
                log.info("[ElevenLabs] IVR resumed after the bot: contactId={}, callSid={}, exit={}",
                        contactId, session.callSid(), exit);
                return Optional.of(twiml);
            } finally {
                unlock(session, lock.get());
            }
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    /**
     * What a repeat of the request of this session gets. An answer that connects the caller to a NEW bot session
     * ({@code <Connect><Stream>}) is single-use (its register-call result): the repeat gets a pause and a redirect to
     * the end of that session instead, which must not start a second stream on the same conversation (BE-339).
     */
    private String repeatableAnswer(ElevenLabsBotSession session, String twiml) {
        if (!twiml.contains("<Connect")) {
            return twiml;
        }
        int latest = sessionStore.latestNumber(session.tenantId(), session.callSid())
                .orElse(session.sessionNumber() + 1);
        return comeBackTwiml(session.tenantId(), Math.max(latest, session.sessionNumber() + 1));
    }

    /** Auxiliary data: a failure here must not fail the escalation. */
    private void saveBotData(ElevenLabsBotSession session, ElevenLabsHandoffContext context) {
        try {
            handoffStore.saveBotData(session.contactId(), session.sessionNumber(), context.toBotData());
        } catch (Exception e) {
            log.warn("[ElevenLabs] Bot data not stored: contactId={}, error={}",
                    session.contactId(), e.getClass().getSimpleName());
        }
    }

    /** Without the data the IVR goes on with empty variables; it must not stop the call. */
    private IvrEngineService.BotData botData(ElevenLabsBotSession session) {
        try {
            return handoffStore.botData(session.contactId(), session.sessionNumber());
        } catch (Exception e) {
            // Class name only: parser errors can quote the stored values
            log.warn("[ElevenLabs] Bot data not readable: contactId={}, error={}",
                    session.contactId(), e.getClass().getSimpleName());
            return IvrEngineService.BotData.EMPTY;
        }
    }

    private static boolean isWaitingForAgent(Contact contact) {
        return contact != null && WAITING_FOR_AGENT.contains(contact.getStatus());
    }

    private String waitingTwiml(ElevenLabsBotSession session, Contact contact) {
        UUID queueId = contact.getQueueId() != null ? contact.getQueueId() : session.queueId();
        return ivrEngineService.buildQueueWaitTwiml(session.contactId(), queueId, session.tenantId(), baseUrl);
    }

    private Optional<String> waitingTwimlIfReadable(ElevenLabsBotSession session) {
        try {
            return contactService.findContactEntity(session.contactId(), session.tenantId())
                    .filter(ElevenLabsEscalationService::isWaitingForAgent)
                    .map(contact -> waitingTwiml(session, contact));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** Only the VOICEBOT stage ends here; the IVR stage stays open until the queue or the hang-up. */
    private void recordBotOutcome(ElevenLabsBotSession session, BotExit exit) {
        String outcome = switch (exit) {
            case NEXT -> OUTCOME_COMPLETED_BY_BOT;
            case ESCALATE -> OUTCOME_ESCALATED;
            case FALLBACK -> OUTCOME_FALLBACK;
        };
        if (!contactEventService.mergeVoicebotMetadata(
                session.contactId(), session.tenantId(), session.sessionNumber(), Map.of("outcome", outcome))) {
            // BE-341: the newest stage decides how a later hang-up in the IVR counts, so this session needs one
            contactEventService.openVoicebot(session.contactId(), session.tenantId(), null, null,
                    withBotSession(session, Map.of("outcome", outcome,
                            ElevenLabsVoicebot.META_BOT_PROVIDER, ElevenLabsVoicebot.BOT_PROVIDER)));
        }
        contactEventService.closeVoicebotIfOpen(session.contactId(), session.tenantId());
    }

    private boolean leftTheBotForTheIvr(ElevenLabsBotSession session) {
        return handoffStore.isIvrRedirected(session.contactId(), session.sessionNumber())
                || handoffStore.resumedTwiml(session.contactId(), session.sessionNumber()).isPresent();
    }

    private Optional<String> awaitLock(ElevenLabsBotSession session) {
        Instant deadline = Instant.now().plus(RESUME_LOCK_WAIT);
        Optional<String> lock = handoffStore.tryLock(session.contactId(), session.sessionNumber());
        while (lock.isEmpty() && Instant.now().isBefore(deadline)) {
            try {
                Thread.sleep(DUPLICATE_POLL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
            lock = handoffStore.tryLock(session.contactId(), session.sessionNumber());
        }
        return lock;
    }

    /** Text inside TwiML. */
    private String streamEndUrl(UUID tenantId, int sessionNumber) {
        return ElevenLabsVoicebot.streamEndUrl(baseUrl, tenantId, sessionNumber, true);
    }

    private String comeBackTwiml(UUID tenantId, int sessionNumber) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Pause length=\"1\"/><Redirect method=\"POST\">"
                + streamEndUrl(tenantId, sessionNumber) + "</Redirect></Response>";
    }

    /** Sends the caller to the end-of-stream endpoint, which continues the IVR at the "escalate" output. */
    private Outcome redirectToIvr(ElevenLabsBotSession session, ElevenLabsHandoffContext context) {
        UUID contactId = session.contactId();
        storeContext(session, context);
        // Last look before the call is moved: a later session may have been prepared since the request began (BE-339)
        if (isSuperseded(session)) {
            return supersededUnderTheLock(session);
        }
        try {
            telephonyAdapter.redirectCall(session.tenantId(), session.callSid(),
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Redirect method=\"POST\">"
                    + streamEndUrl(session.tenantId(), session.sessionNumber()) + "</Redirect></Response>");
        } catch (TelephonyAdapter.CallStateUnknownException e) {
            log.error("[ElevenLabs] escalate: redirect to the IVR unknown: contactId={}, callSid={}, error={}",
                    contactId, session.callSid(), e.getMessage());
            handoffStore.markUnconfirmed(contactId, session.sessionNumber());
            return Outcome.UNCONFIRMED;
        } catch (TelephonyAdapter.TelephonyException e) {
            log.error("[ElevenLabs] escalate: redirect to the IVR rejected: contactId={}, callSid={}, error={}",
                    contactId, session.callSid(), e.getMessage());
            return Outcome.FAILED_RETRYABLE;
        }
        handoffStore.markIvrRedirected(contactId, session.sessionNumber());
        log.info("[ElevenLabs] Caller returned to the IVR to escalate: contactId={}, callSid={}",
                contactId, session.callSid());
        return Outcome.TRANSFERRED;
    }

    /**
     * Queues a caller whose bot failed. The returned TwiML has to be the answer to the Twilio request in progress:
     * it is what takes the caller to the wait conference. Never throws; sets and restores TenantContext itself.
     */
    public Fallback fallbackToQueue(ElevenLabsBotSession session, FallbackReason reason) {
        Fallback[] result = {new Fallback(FallbackStatus.ERROR, null)};
        try {
            asTenant(session.tenantId(), () -> result[0] = queueWithoutBot(session, reason));
        } catch (Exception e) {
            log.error("[ElevenLabs] Fallback to the queue failed: contactId={}, error={}",
                    session.contactId(), e.getClass().getSimpleName());
        }
        if (result[0].status() == FallbackStatus.QUEUED) {
            releaseSlot(session);
        }
        return result[0];
    }

    /**
     * The agent ended the call on purpose (BE-312): completes the contact still in IVR and closes its bot stages.
     * Must run before the hang-up TwiML is returned, or the status callback marks the contact ABANDONED.
     * Never throws; sets and restores TenantContext itself.
     */
    public void completeEndedByBot(ElevenLabsBotSession session) {
        UUID tenantId = session.tenantId();
        UUID contactId = session.contactId();
        try {
            asTenant(tenantId, () -> {
                if (!contactService.completeIvrContact(contactId, tenantId, Instant.now())) {
                    log.info("[ElevenLabs] Ended by the bot, contact not in IVR any more: contactId={}", contactId);
                    return;
                }
                contactEventService.mergeVoicebotMetadata(
                        contactId, tenantId, session.sessionNumber(), Map.of("outcome", OUTCOME_COMPLETED_BY_BOT));
                contactEventService.closeVoicebotIfOpen(contactId, tenantId);
                contactEventService.closeIvrIfOpen(contactId, tenantId);
            });
        } catch (Exception e) {
            log.error("[ElevenLabs] Contact ended by the bot not completed: contactId={}, error={}",
                    contactId, e.getClass().getSimpleName());
        }
    }

    private Fallback queueWithoutBot(ElevenLabsBotSession session, FallbackReason reason) {
        UUID contactId = session.contactId();
        Queue queue = resolveQueue(session).orElse(null);
        if (queue == null) {
            log.error("[ElevenLabs] Fallback: the tenant has no queue: contactId={}, tenantId={}",
                    contactId, session.tenantId());
            return new Fallback(FallbackStatus.UNAVAILABLE, null);
        }
        String twiml = ivrEngineService.buildQueueWaitTwiml(
                contactId, queue.getQueueId(), session.tenantId(), baseUrl, reason.announcement);

        Optional<String> lock = Optional.empty();
        try {
            lock = handoffStore.tryLock(contactId, session.sessionNumber());
            if (lock.isEmpty()) {
                return new Fallback(FallbackStatus.BUSY, twiml);
            }
        } catch (Exception e) {
            // Redis is down, so escalate cannot run either: queue without the lock rather than drop the caller.
            log.error("[ElevenLabs] Fallback without the handoff lock: contactId={}, error={}",
                    contactId, e.getClass().getSimpleName());
        }
        try {
            if (isDoneOrUnknown(session)) {
                return new Fallback(FallbackStatus.QUEUED, twiml);
            }
            String status;
            try {
                status = contactService.findContactEntity(contactId, session.tenantId())
                        .map(Contact::getStatus).orElse("MISSING");
            } catch (Exception e) {
                log.error("[ElevenLabs] Fallback: contact status unknown, queueing anyway: contactId={}, error={}",
                        contactId, e.getClass().getSimpleName());
                status = "IVR";
            }
            if ("QUEUED".equals(status) || "ASSIGNED".equals(status) || "ACTIVE".equals(status)) {
                return new Fallback(FallbackStatus.QUEUED, twiml);
            }
            if (!"IVR".equals(status)) {
                log.warn("[ElevenLabs] Fallback: no waiting contact: contactId={}, status={}", contactId, status);
                return new Fallback(FallbackStatus.UNAVAILABLE, null);
            }
            log.warn("[ElevenLabs] Bot failed, queueing the caller: contactId={}, queueId={}, reason={}",
                    contactId, queue.getQueueId(), reason);
            confirmed(session, queue, OUTCOME_FALLBACK, reason.skippedReason());
            return new Fallback(FallbackStatus.QUEUED, twiml);
        } finally {
            lock.ifPresent(owner -> unlock(session, owner));
        }
    }

    private boolean isDoneOrUnknown(ElevenLabsBotSession session) {
        try {
            return handoffStore.isDone(session.contactId(), session.sessionNumber());
        } catch (Exception e) {
            // The contact status check still protects against queueing twice.
            return false;
        }
    }

    private Outcome awaitParallelCall(ElevenLabsBotSession session) throws InterruptedException {
        UUID contactId = session.contactId();
        Instant deadline = Instant.now().plus(duplicateWait);
        while (Instant.now().isBefore(deadline)) {
            // Order matters: the holder marks "done" before it releases the lock.
            boolean locked = handoffStore.isLocked(contactId, session.sessionNumber());
            if (handoffStore.isDone(contactId, session.sessionNumber()) || leftTheBotForTheIvr(session)) {
                return Outcome.TRANSFERRED;
            }
            if (!locked) {
                return handoffStore.isUnconfirmed(contactId, session.sessionNumber())
                        ? Outcome.UNCONFIRMED : Outcome.FAILED_RETRYABLE;
            }
            Thread.sleep(DUPLICATE_POLL.toMillis());
        }
        return Outcome.IN_PROGRESS;
    }

    private Outcome supersededUnderTheLock(ElevenLabsBotSession session) {
        log.warn("[ElevenLabs] escalate: a later bot session started while the request was being handled: "
                 + "contactId={}, session={}", session.contactId(), session.sessionNumber());
        return Outcome.SUPERSEDED;
    }

    private Outcome handOff(ElevenLabsBotSession session, ElevenLabsHandoffContext context) {
        UUID tenantId = session.tenantId();
        UUID contactId = session.contactId();
        String callSid = session.callSid();

        if (isSuperseded(session)) {
            return supersededUnderTheLock(session);
        }
        String status = contactService.findContactEntity(contactId, tenantId).map(Contact::getStatus).orElse(null);
        if ("QUEUED".equals(status) || "ASSIGNED".equals(status) || "ACTIVE".equals(status)) {
            log.info("[ElevenLabs] escalate: contact already left the bot: contactId={}, status={}", contactId, status);
            return Outcome.TRANSFERRED;
        }
        boolean callAlive = telephonyAdapter.getSession(callSid)
                .filter(call -> tenantId.equals(call.getTenantId()))
                .filter(call -> call.getStatus() != CallSession.CallStatus.ENDED)
                .isPresent();
        if (!"IVR".equals(status) || !callAlive) {
            log.warn("[ElevenLabs] escalate: no live call to move: contactId={}, callSid={}, status={}",
                    contactId, callSid, status);
            return Outcome.FAILED;
        }
        if (session.ivrNodeId() != null && ivrEngineService.botExitState(
                tenantId, session.ivrTreeId(), session.ivrNodeId(), BotExit.ESCALATE) == BotExitState.CONFIGURED) {
            return redirectToIvr(session, context);
        }
        Queue queue = resolveQueue(session).orElse(null);
        if (queue == null) {
            log.error("[ElevenLabs] escalate: the tenant has no queue: contactId={}, tenantId={}", contactId, tenantId);
            return Outcome.FAILED;
        }

        boolean unconfirmed = handoffStore.isUnconfirmed(contactId, session.sessionNumber());
        if (unconfirmed) {
            // The bot calls again, so the earlier redirect most likely failed - but make sure.
            try {
                if (telephonyAdapter.hasActiveConference(tenantId, conferenceName(contactId))) {
                    confirmed(session, queue, OUTCOME_ESCALATED, null);
                    return Outcome.TRANSFERRED;
                }
            } catch (TelephonyAdapter.TelephonyException e) {
                log.warn("[ElevenLabs] escalate: cannot check the earlier redirect: contactId={}, error={}",
                        contactId, e.getMessage());
                return Outcome.UNCONFIRMED;
            }
        }

        // Before the redirect, so the consultant finds it as soon as the contact is assigned.
        storeContext(session, context);

        String twiml = ivrEngineService.buildQueueWaitTwiml(contactId, queue.getQueueId(), tenantId, baseUrl);
        if (isSuperseded(session)) {
            return supersededUnderTheLock(session);
        }
        try {
            telephonyAdapter.redirectCall(tenantId, callSid, twiml);
        } catch (TelephonyAdapter.CallStateUnknownException e) {
            log.error("[ElevenLabs] escalate: redirect result unknown: contactId={}, callSid={}, error={}",
                    contactId, callSid, e.getMessage());
            handoffStore.markUnconfirmed(contactId, session.sessionNumber());
            // One series per redirect (an earlier one may be about to give up); lock and done mark keep it single.
            new ConfirmRedirect(session, queue).schedule();
            return Outcome.UNCONFIRMED;
        } catch (TelephonyAdapter.TelephonyException e) {
            log.error("[ElevenLabs] escalate: redirect rejected: contactId={}, callSid={}, error={}",
                    contactId, callSid, e.getMessage());
            return Outcome.FAILED_RETRYABLE;
        }

        confirmed(session, queue, OUTCOME_ESCALATED, null);
        return Outcome.TRANSFERRED;
    }

    /** The caller goes or has gone to the wait TwiML. Requires the lock and the TenantContext of the session. */
    private void confirmed(ElevenLabsBotSession session, Queue queue, String outcome, String skippedReason) {
        releaseSlot(session);
        // Before the bot data is dropped and before the publication, so the agent finds it (BE-345)
        ivrEngineService.captureHandoverData(session.tenantId(), session.contactId(), session.callSid(),
                session.ivrTreeId(), botData(session));
        try {
            handoffStore.markDone(session.contactId(), session.sessionNumber());
            // Queued without going back to the IVR: nothing will read the bot data
            handoffStore.deleteBotData(session.contactId(), session.sessionNumber());
        } catch (Exception e) {
            log.warn("[ElevenLabs] escalate: handoff mark not stored: contactId={}, error={}",
                    session.contactId(), e.getClass().getSimpleName());
        }
        log.info("[ElevenLabs] Caller moved to the wait conference: contactId={}, callSid={}, queueId={}, outcome={}",
                session.contactId(), session.callSid(), queue.getQueueId(), outcome);
        new Enqueue(session, queue, outcome, skippedReason).run();
    }

    private static String conferenceName(UUID contactId) {
        return "contact-" + contactId;
    }

    /** True when our own call state says the caller has hung up (needs the number's status callback). */
    private boolean knownEnded(ElevenLabsBotSession session) {
        return telephonyAdapter.getSession(session.callSid())
                .map(call -> call.getStatus() == CallSession.CallStatus.ENDED)
                .orElse(false);
    }

    /** Runs a scheduled task as the session's tenant, whatever the pool thread carried (InheritableThreadLocal). */
    private static void asTenant(UUID tenantId, Runnable task) {
        TenantContext.Snapshot previous = TenantContext.snapshot();
        TenantContext.clear();
        try {
            TenantContext.setTenantId(tenantId);
            task.run();
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    private Optional<Queue> resolveQueue(ElevenLabsBotSession session) {
        if (session.queueId() != null) {
            Optional<Queue> queue = queueService.findQueueEntity(session.queueId(), session.tenantId());
            if (queue.isPresent()) {
                return queue;
            }
            log.warn("[ElevenLabs] escalate: queue of the node is gone, using the default one: queueId={}",
                    session.queueId());
        }
        return queueService.getAllQueues(session.tenantId()).stream().findFirst();
    }

    /** Best effort: a consultant without context is better than a caller without a consultant. */
    private void storeContext(ElevenLabsBotSession session, ElevenLabsHandoffContext context) {
        Map<String, Object> metadata = context.toStageMetadata();
        // Merged into the stage: what save_data told earlier stays, the values of this call win (BE-338)
        UnaryOperator<Map<String, Object>> change =
                current -> CollectedDataMerge.merge(current, metadata, true, Set.of()).metadata();
        boolean stored = false;
        try {
            stored = contactEventService.updateVoicebotMetadata(session.contactId(), session.tenantId(),
                    session.sessionNumber(), change);
        } catch (Exception e) {
            // Class name only: the metadata holds what the caller said and SQL errors may quote it.
            log.warn("[ElevenLabs] VOICEBOT stage not updated: contactId={}, error={}",
                    session.contactId(), e.getClass().getSimpleName());
        }
        if (!stored) {
            contactEventService.openVoicebot(session.contactId(), session.tenantId(), null, null,
                    withBotSession(session, change.apply(Map.of())));
        }
    }

    /** Metadata of a VOICEBOT stage opened here: it carries the number of the session it belongs to (BE-339). */
    private static Map<String, Object> withBotSession(ElevenLabsBotSession session, Map<String, Object> metadata) {
        Map<String, Object> result = new LinkedHashMap<>(metadata);
        if (session.sessionNumber() > 0) {
            result.put(ElevenLabsVoicebot.META_BOT_SESSION, session.sessionNumber());
        }
        return result;
    }

    /** Background check of an unconfirmed redirect, for the case where the bot is no longer there to ask again. */
    private final class ConfirmRedirect implements Runnable {

        private final ElevenLabsBotSession session;
        private final Queue queue;
        private int attempt;

        private ConfirmRedirect(ElevenLabsBotSession session, Queue queue) {
            this.session = session;
            this.queue = queue;
        }

        private void schedule() {
            if (attempt >= CONFIRM_DELAYS.size()) {
                log.error("[ElevenLabs] Redirect never confirmed, contact not queued: contactId={}, callSid={}",
                        session.contactId(), session.callSid());
                return;
            }
            try {
                taskScheduler.schedule(this, Instant.now().plus(CONFIRM_DELAYS.get(attempt++)));
            } catch (Exception e) {
                log.error("[ElevenLabs] Redirect check not scheduled: contactId={}, error={}",
                        session.contactId(), e.getClass().getSimpleName());
            }
        }

        @Override
        public void run() {
            asTenant(session.tenantId(), this::check);
        }

        private void check() {
            UUID contactId = session.contactId();
            try {
                Optional<String> lock = handoffStore.tryLock(contactId, session.sessionNumber());
                if (lock.isEmpty()) {
                    schedule();
                    return;
                }
                try {
                    boolean stillOpen = !handoffStore.isDone(contactId, session.sessionNumber()) && !knownEnded(session)
                            && contactService.findContactEntity(contactId, session.tenantId())
                                    .map(contact -> "IVR".equals(contact.getStatus())).orElse(false);
                    if (!stillOpen) {
                        discardBotData(session);
                        return;
                    }
                    if (telephonyAdapter.hasActiveConference(session.tenantId(), conferenceName(contactId))) {
                        confirmed(session, queue, OUTCOME_ESCALATED, null);
                    } else {
                        schedule();
                    }
                } finally {
                    unlock(session, lock.get());
                }
            } catch (Exception e) {
                log.warn("[ElevenLabs] Redirect check failed: contactId={}, error={}",
                        contactId, e.getClass().getSimpleName());
                schedule();
            }
        }
    }

    /**
     * Everything after the redirect, as the IVR queue transfer does it. A failed step is retried later from where it
     * stopped. If only the publication keeps failing, the routing poll still finds the QUEUED contact. Errors are
     * logged by class name: their messages may quote what the caller said.
     */
    private final class Enqueue implements Runnable {

        private final ElevenLabsBotSession session;
        private final Queue queue;
        private final String outcome;
        /** {@code bot_skipped_reason} for a call that never reached the bot (BE-328); null otherwise. */
        private final String skippedReason;
        private boolean contactQueued;
        private boolean stagesWritten;
        private int attempt;

        private Enqueue(ElevenLabsBotSession session, Queue queue, String outcome, String skippedReason) {
            this.session = session;
            this.queue = queue;
            this.outcome = outcome;
            this.skippedReason = skippedReason;
        }

        @Override
        public void run() {
            asTenant(session.tenantId(), this::advance);
        }

        private void advance() {
            UUID tenantId = session.tenantId();
            UUID contactId = session.contactId();
            try {
                if (!contactQueued) {
                    // On a retry time has passed, so ask the provider too: never queue a call that is over.
                    if (knownEnded(session)
                            || (attempt > 0 && !telephonyAdapter.isCallLive(tenantId, session.callSid()))) {
                        log.warn("[ElevenLabs] Call is over, contact not queued: contactId={}", contactId);
                        closeBotStages();
                        return;
                    }
                    if (contactService.updateQueueId(contactId, tenantId, queue.getQueueId()) == 0) {
                        log.warn("[ElevenLabs] Contact no longer waiting (caller hung up?), not queued: contactId={}",
                                contactId);
                        closeBotStages();
                        return;
                    }
                    contactQueued = true;
                }
                if (!stagesWritten) {
                    Map<String, Object> patch = new HashMap<>();
                    patch.put("outcome", outcome);
                    if (skippedReason != null) {
                        patch.put(ElevenLabsVoicebot.META_BOT_SKIPPED_REASON, skippedReason);
                    }
                    boolean merged = contactEventService.mergeVoicebotMetadata(
                            contactId, tenantId, session.sessionNumber(), patch);
                    if (!merged && OUTCOME_FALLBACK.equals(outcome)) {
                        // register-call failed (or was not made), so there is no VOICEBOT stage to carry the outcome yet.
                        Map<String, Object> stage = withBotSession(session, patch);
                        stage.put(ElevenLabsVoicebot.META_BOT_PROVIDER, ElevenLabsVoicebot.BOT_PROVIDER);
                        contactEventService.openVoicebot(contactId, tenantId, null, null, stage);
                    }
                    closeBotStages();
                    contactEventService.openQueue(contactId, tenantId, queue.getQueueId(), queue.getName(),
                            Instant.now());
                    stagesWritten = true;
                }
                // No ivrVariables: nobody reads them, and the body stays in RabbitMQ (queue, DLQ) if rejected.
                rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, ROUTING_KEY_CONTACT_QUEUED,
                        new ContactQueuedMessage(contactId, queue.getQueueId(), tenantId));
                log.info("[ElevenLabs] Contact queued after the bot: contactId={}, queueId={}",
                        contactId, queue.getQueueId());
            } catch (Exception e) {
                retryLater(e);
            }
        }

        private void closeBotStages() {
            UUID contactId = session.contactId();
            contactEventService.closeVoicebot(contactId, session.tenantId(), outcome);
            contactEventService.closeIvr(contactId, session.tenantId());
            try {
                ivrEngineService.endSession(session.callSid());
            } catch (Exception e) {
                log.warn("[ElevenLabs] IVR session not deleted (TTL will remove it): callSid={}, error={}",
                        session.callSid(), e.getClass().getSimpleName());
            }
        }

        private void retryLater(Exception cause) {
            if (attempt >= RETRY_DELAYS.size()) {
                log.error("[ElevenLabs] Giving up queueing a redirected caller: contactId={}, queueId={}, queued={}, "
                          + "error={}", session.contactId(), queue.getQueueId(), contactQueued,
                        cause.getClass().getSimpleName());
                return;
            }
            Duration delay = RETRY_DELAYS.get(attempt++);
            log.error("[ElevenLabs] Queueing a redirected caller failed, retry in {}s: contactId={}, error={}",
                    delay.toSeconds(), session.contactId(), cause.getClass().getSimpleName());
            try {
                taskScheduler.schedule(this, Instant.now().plus(delay));
            } catch (Exception e) {
                log.error("[ElevenLabs] Retry not scheduled: contactId={}, queued={}, error={}",
                        session.contactId(), contactQueued, e.getClass().getSimpleName());
            }
        }
    }

    /** Frees the call's bot slot (BE-328); idempotent, never throws. */
    private void releaseSlot(ElevenLabsBotSession session) {
        slots.release(session.tenantId(), session.slotMember());
    }

    private void unlock(ElevenLabsBotSession session, String owner) {
        try {
            handoffStore.unlock(session.contactId(), session.sessionNumber(), owner);
        } catch (Exception e) {
            log.warn("[ElevenLabs] Handoff lock not released (TTL will remove it): contactId={}, error={}",
                    session.contactId(), e.getClass().getSimpleName());
        }
    }
}
