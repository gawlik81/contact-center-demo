package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.ivr.IvrEngineService;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The {@code escalate} tool of the agent (BE-306): moves the caller from the bot to the human queue, the same way an
 * IVR queue transfer does.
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
 */
@Slf4j
@Service
@ConditionalOnElevenLabsPoc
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
        UNKNOWN_SESSION
    }

    static final String ROUTING_KEY_CONTACT_QUEUED = "contact.queued";
    /** Delays of the retries of the steps that follow a successful redirect. */
    static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(10), Duration.ofSeconds(30));
    /** Waits between the checks of an unconfirmed redirect; the first one lets the announcement finish. */
    static final List<Duration> CONFIRM_DELAYS = List.of(
            Duration.ofSeconds(6), Duration.ofSeconds(6), Duration.ofSeconds(10), Duration.ofSeconds(20),
            Duration.ofSeconds(40), Duration.ofSeconds(60));
    private static final Duration DUPLICATE_POLL = Duration.ofMillis(100);

    private final ElevenLabsPocProperties properties;
    private final ElevenLabsBotSessionStore sessionStore;
    private final ElevenLabsHandoffStore handoffStore;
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

    ElevenLabsEscalationService(ElevenLabsPocProperties properties,
                                ElevenLabsBotSessionStore sessionStore,
                                ElevenLabsHandoffStore handoffStore,
                                TelephonyAdapter telephonyAdapter,
                                IvrEngineService ivrEngineService,
                                ContactService contactService,
                                ContactEventService contactEventService,
                                QueueService queueService,
                                RabbitTemplate rabbitTemplate,
                                TaskScheduler taskScheduler,
                                @Value("${app.base-url:http://localhost:8080}") String appBaseUrl) {
        this.properties = properties;
        this.sessionStore = sessionStore;
        this.handoffStore = handoffStore;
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
        UUID contactId = null;
        try {
            ElevenLabsBotSession session = sessionStore.find(sessionToken).orElse(null);
            if (session == null || !properties.getTenantId().equals(session.tenantId())) {
                log.warn("[ElevenLabs] escalate: unknown session or session of another tenant");
                return Outcome.UNKNOWN_SESSION;
            }
            contactId = session.contactId();

            if (handoffStore.isDone(contactId)) {
                return Outcome.TRANSFERRED;
            }
            Optional<String> lock = handoffStore.tryLock(contactId);
            if (lock.isEmpty()) {
                return awaitParallelCall(contactId);
            }
            TenantContext.setTenantId(session.tenantId());
            try {
                // Again under the lock: the previous holder may have finished since the check above.
                return handoffStore.isDone(contactId) ? Outcome.TRANSFERRED : handOff(session, context);
            } finally {
                TenantContext.clear();
                unlock(contactId, lock.get());
            }
        } catch (Exception e) {
            // Class name only: Redis errors can quote the key, which contains the session token.
            log.error("[ElevenLabs] escalate failed: contactId={}, error={}", contactId, e.getClass().getSimpleName());
            return Outcome.FAILED_RETRYABLE;
        }
    }

    private Outcome awaitParallelCall(UUID contactId) throws InterruptedException {
        Instant deadline = Instant.now().plus(duplicateWait);
        while (Instant.now().isBefore(deadline)) {
            // Order matters: the holder marks "done" before it releases the lock.
            boolean locked = handoffStore.isLocked(contactId);
            if (handoffStore.isDone(contactId)) {
                return Outcome.TRANSFERRED;
            }
            if (!locked) {
                return handoffStore.isUnconfirmed(contactId) ? Outcome.UNCONFIRMED : Outcome.FAILED_RETRYABLE;
            }
            Thread.sleep(DUPLICATE_POLL.toMillis());
        }
        return Outcome.IN_PROGRESS;
    }

    private Outcome handOff(ElevenLabsBotSession session, ElevenLabsHandoffContext context) {
        UUID tenantId = session.tenantId();
        UUID contactId = session.contactId();
        String callSid = session.callSid();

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
        Queue queue = resolveQueue(session).orElse(null);
        if (queue == null) {
            log.error("[ElevenLabs] escalate: the tenant has no queue: contactId={}, tenantId={}", contactId, tenantId);
            return Outcome.FAILED;
        }

        boolean unconfirmed = handoffStore.isUnconfirmed(contactId);
        if (unconfirmed) {
            // The bot calls again, so the earlier redirect most likely failed - but make sure.
            try {
                if (telephonyAdapter.hasActiveConference(tenantId, conferenceName(contactId))) {
                    confirmed(session, queue);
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
        try {
            telephonyAdapter.redirectCall(tenantId, callSid, twiml);
        } catch (TelephonyAdapter.CallStateUnknownException e) {
            log.error("[ElevenLabs] escalate: redirect result unknown: contactId={}, callSid={}, error={}",
                    contactId, callSid, e.getMessage());
            handoffStore.markUnconfirmed(contactId);
            // One series per redirect (an earlier one may be about to give up); lock and done mark keep it single.
            new ConfirmRedirect(session, queue).schedule();
            return Outcome.UNCONFIRMED;
        } catch (TelephonyAdapter.TelephonyException e) {
            log.error("[ElevenLabs] escalate: redirect rejected: contactId={}, callSid={}, error={}",
                    contactId, callSid, e.getMessage());
            return Outcome.FAILED_RETRYABLE;
        }

        confirmed(session, queue);
        return Outcome.TRANSFERRED;
    }

    /** The caller is known to be on the wait TwiML. Requires the lock and the TenantContext of the session. */
    private void confirmed(ElevenLabsBotSession session, Queue queue) {
        try {
            handoffStore.markDone(session.contactId());
        } catch (Exception e) {
            log.warn("[ElevenLabs] escalate: handoff mark not stored: contactId={}, error={}",
                    session.contactId(), e.getClass().getSimpleName());
        }
        log.info("[ElevenLabs] escalate: caller redirected: contactId={}, callSid={}, queueId={}",
                session.contactId(), session.callSid(), queue.getQueueId());
        new Enqueue(session, queue).run();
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
        if (!contactEventService.mergeVoicebotMetadata(session.contactId(), session.tenantId(), metadata)) {
            contactEventService.openVoicebot(session.contactId(), session.tenantId(), null, null, metadata);
        }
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
                Optional<String> lock = handoffStore.tryLock(contactId);
                if (lock.isEmpty()) {
                    schedule();
                    return;
                }
                try {
                    boolean stillOpen = !handoffStore.isDone(contactId) && !knownEnded(session)
                            && contactService.findContactEntity(contactId, session.tenantId())
                                    .map(contact -> "IVR".equals(contact.getStatus())).orElse(false);
                    if (!stillOpen) {
                        return;
                    }
                    if (telephonyAdapter.hasActiveConference(session.tenantId(), conferenceName(contactId))) {
                        confirmed(session, queue);
                    } else {
                        schedule();
                    }
                } finally {
                    unlock(contactId, lock.get());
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
        private boolean contactQueued;
        private boolean stagesWritten;
        private int attempt;

        private Enqueue(ElevenLabsBotSession session, Queue queue) {
            this.session = session;
            this.queue = queue;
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
                    contactEventService.mergeVoicebotMetadata(contactId, tenantId, Map.of("outcome", "ESCALATED"));
                    closeBotStages();
                    contactEventService.openQueue(contactId, tenantId, queue.getQueueId(), queue.getName(),
                            Instant.now());
                    stagesWritten = true;
                }
                // No ivrVariables: nobody reads them and the broker's error handling logs rejected message bodies.
                rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, ROUTING_KEY_CONTACT_QUEUED,
                        new ContactQueuedMessage(contactId, queue.getQueueId(), tenantId));
                log.info("[ElevenLabs] Contact queued after bot escalation: contactId={}, queueId={}",
                        contactId, queue.getQueueId());
            } catch (Exception e) {
                retryLater(e);
            }
        }

        private void closeBotStages() {
            UUID contactId = session.contactId();
            contactEventService.closeVoicebot(contactId, session.tenantId(), "ESCALATED");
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

    private void unlock(UUID contactId, String owner) {
        try {
            handoffStore.unlock(contactId, owner);
        } catch (Exception e) {
            log.warn("[ElevenLabs] Handoff lock not released (TTL will remove it): contactId={}, error={}",
                    contactId, e.getClass().getSimpleName());
        }
    }
}
