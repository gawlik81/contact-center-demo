package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.routing.ReleaseExclusionStore;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AgentStatusReason;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import com.contactcenter.security.TenantContext;
import java.util.List;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;

/**
 * {@link RingFirstService}: ring-first for the MOBILE voice channel (EPIC-36, ADR-17, BE-356).
 *
 * <h2>Flow</h2>
 * <ol>
 *   <li>Routing assigns a PHONE contact to the agent ({@code ASSIGNED}) and calls {@link #onContactAssigned}. For an
 *       agent on MOBILE the agent leg is created straight away to the identity of the agent's ACTIVE device
 *       ({@link AgentVoiceAddressResolver}, the one place that knows identities). The leg carries the same
 *       conference TwiML as the browser path and a status callback on {@code /api/telephony/webhook/twilio/agent-leg}.
 *       The contact stays {@code ASSIGNED}: it becomes {@code ACTIVE} only after the agent answered.</li>
 *   <li>The callbacks drive the attempt ({@link AgentLegStatus}); the table below is the whole mapping.</li>
 *   <li>The customer hanging up ends the leg ({@link #onCustomerHangup}).</li>
 * </ol>
 *
 * <h2>Callback mapping</h2>
 * <pre>
 * provider status / SIP                 attempt                          side effect
 * queued, initiated                     unchanged (sequence recorded)    binds the leg SID
 * ringing                               DIALING -> RINGING               ContactAssignmentMonitor skips the contact
 * in-progress (answered)                -> ANSWERED                      assignAgent (ASSIGNED -> ACTIVE), agent BUSY,
 *                                                                        session ACTIVE; if the server already wants
 *                                                                        the leg gone: Status=completed, no assignment
 * completed (after answered)            ANSWERED -> ENDED / COMPLETED    event; (completed + SIP 200 before in-progress
 *                                                                        is applied as answered first)
 * no-answer, SIP 487 (or none)          -> ENDED / NO_ANSWER             AgentLegEndedEvent (BE-357)
 * no-answer, SIP 480                    -> ENDED / UNREGISTERED          AgentLegEndedEvent (BE-357, BE-400)
 * busy (SIP 600)                        -> ENDED / REJECTED              AgentLegEndedEvent (BE-357)
 * failed                                -> ENDED / FAILED                AgentLegEndedEvent (BE-357)
 * canceled                              -> ENDED / CANCELED              AgentLegEndedEvent
 * </pre>
 * Ordering: a callback whose {@code SequenceNumber} is not above the last applied one is ignored, a state never goes
 * to a lower rank and an ended attempt ignores everything, so a repeated or late callback changes nothing.
 *
 * <h2>Races</h2>
 * Every change is read - compute - compare-and-set on the shared store, so two callbacks (or a callback and the
 * customer hanging up) racing on two instances end in ONE state. Customer hangup: {@code canceled} while the attempt
 * rings, {@code completed} once answered; if the answer was already on its way (the "ringing" state was stale) the
 * answer callback finds {@code endRequested} and ends the leg with {@code completed} without assigning the contact.
 *
 * <h2>Unanswered ends (BE-357)</h2>
 * <pre>
 * outcome                         contact                         agent
 * NO_ANSWER (phone rang)          back to QUEUED, agent excluded  BREAK / NO_ANSWER
 * NO_ANSWER (never rang)          back to QUEUED, agent excluded  BREAK / UNREACHABLE (no invitation reached the phone)
 * REJECTED (busy 600)             back to QUEUED, agent excluded  BREAK / REJECTED
 * UNREGISTERED, FAILED            back to QUEUED, agent excluded  BREAK / UNREACHABLE
 * LOST (reconciliation)           back to QUEUED, agent excluded  unchanged (nothing proves the phone is at fault)
 * NOT_CREATED                     unchanged (monitor), agent excluded   unchanged
 * CANCELED, COMPLETED, ASSIGN_REFUSED, NO_DIAL_TARGET   no change here (the customer left / it was taken / BE-355)
 * </pre>
 * The agent goes to BREAK only through a compare-and-set from AVAILABLE ({@code UserService#markBreakAfterUnansweredCall}),
 * so an agent who meanwhile went OFFLINE / BREAK by hand is not overridden. The steps are idempotent and tracked in
 * {@link AgentLeg#dispositionStage()}; a failed step is retried by {@link #reconcileExpiredLeg}. A Do-Not-Disturb,
 * force-stopped app or no-network phone all end through the ring timeout or the UNREGISTERED / FAILED callbacks and so
 * get the same effect (DND is indistinguishable from "rang, nobody answered" and is reported as NO_ANSWER).
 */
@Slf4j
@Service
public class RingFirstServiceImpl implements RingFirstService {

    private static final String CHANNEL_PHONE = "PHONE";
    private static final int MAX_CAS_ATTEMPTS = 5;
    /** BE-360: one pass of {@link #reconcileOutboundLegs} stays within the monitor's scheduler lock. */
    private static final int OUTBOUND_BATCH = 20;
    private static final Duration OUTBOUND_PASS_BUDGET = Duration.ofSeconds(10);
    private static final Duration OUTBOUND_MAX_RETRY_DELAY = Duration.ofMinutes(5);
    private static final Duration OUTBOUND_RETRY_DELAY = Duration.ofSeconds(10);
    /** BE-433: retries of a failing takeover stop this long after the unanswered end: the customer is waiting. */
    static final Duration TAKEOVER_MAX_AGE = Duration.ofSeconds(60);

    private final AgentLegStore store;
    private final TelephonyAdapter telephony;
    private final AgentVoiceAddressResolver addressResolver;
    private final MobileDeviceService mobileDevices;
    private final AgentVoiceEndpointService voiceEndpoints;
    private final TenantStatusGate tenantStatusGate;
    private final ContactService contactService;
    private final UserService userService;
    private final ApplicationEventPublisher events;
    private final RingFirstProperties properties;
    private final ReleaseExclusionStore exclusions;
    private final RingFirstMetrics metrics;
    private AgentAnswerClaims answerClaims;
    private DialerLegTakeover dialerTakeover;
    private final Clock clock;
    /** BE-433: where a takeover started by a request runs; in the calling thread unless Spring provides a pool. */
    private Executor takeoverExecutor = Runnable::run;

    @Autowired
    public RingFirstServiceImpl(AgentLegStore store, @Lazy TelephonyAdapter telephony,
                                AgentVoiceAddressResolver addressResolver, MobileDeviceService mobileDevices,
                                AgentVoiceEndpointService voiceEndpoints, TenantStatusGate tenantStatusGate,
                                @Lazy ContactService contactService, @Lazy UserService userService,
                                ApplicationEventPublisher events, RingFirstProperties properties,
                                ReleaseExclusionStore exclusions, RingFirstMetrics metrics) {
        this(store, telephony, addressResolver, mobileDevices, voiceEndpoints, tenantStatusGate, contactService,
                userService, events, properties, exclusions, metrics, Clock.systemUTC());
    }

    RingFirstServiceImpl(AgentLegStore store, TelephonyAdapter telephony, AgentVoiceAddressResolver addressResolver,
                         MobileDeviceService mobileDevices, AgentVoiceEndpointService voiceEndpoints,
                         TenantStatusGate tenantStatusGate, ContactService contactService, UserService userService,
                         ApplicationEventPublisher events, RingFirstProperties properties,
                         ReleaseExclusionStore exclusions, RingFirstMetrics metrics, Clock clock) {
        this.store = store;
        this.telephony = telephony;
        this.addressResolver = addressResolver;
        this.mobileDevices = mobileDevices;
        this.voiceEndpoints = voiceEndpoints;
        this.tenantStatusGate = tenantStatusGate;
        this.contactService = contactService;
        this.userService = userService;
        this.events = events;
        this.properties = properties;
        this.exclusions = exclusions;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** FE-226. Required; a setter so that the many-argument constructors stay as they are. */
    @Autowired
    public void setAnswerClaims(AgentAnswerClaims answerClaims) {
        this.answerClaims = answerClaims;
    }

    /** BE-433. Lazy: the takeover itself dials through this service. */
    @Autowired
    public void setDialerTakeover(@Lazy DialerLegTakeover dialerTakeover) {
        this.dialerTakeover = dialerTakeover;
    }

    /** BE-433: a takeover makes several provider requests: not inside the agent's {@code /reject}. */
    @Autowired
    public void setTakeoverExecutor(@Qualifier("applicationTaskExecutor") Executor takeoverExecutor) {
        this.takeoverExecutor = takeoverExecutor;
    }

    // =========================================================================
    // Assignment -> leg
    // =========================================================================

    @Override
    public Decision onContactAssigned(UUID tenantId, UUID contactId, UUID agentId, String channel, String queueName,
                                      String customerNumber) {
        try {
            if (!CHANNEL_PHONE.equals(channel)) {
                return Decision.NOT_APPLICABLE;
            }
            Optional<AgentVoiceAddress> address = addressResolver.resolve(tenantId, agentId);
            if (address.isPresent() && address.get().channel() != VoiceEndpoint.MOBILE) {
                return Decision.NOT_APPLICABLE;
            }
            if (address.isEmpty()) {
                // The resolver answers "no target" for a MOBILE column without a live device, which in a tenant
                // WITHOUT the flag is just a stale column: that tenant behaves exactly as before BE-356.
                if (!mobileDevices.isMobileAppEnabled(tenantId)) {
                    return Decision.NOT_APPLICABLE;
                }
                return noDialTarget(tenantId, contactId, agentId);
            }
            if (tenantStatusGate.isBlocked(tenantId)) {
                log.warn("[RingFirst] Tenant zawieszony / nieaktywny - brak nogi agenta: tenant={}, contactId={}",
                        tenantId, contactId);
                return Decision.TENANT_BLOCKED;
            }
            // BE-357: the tenant's ring time, stored on the attempt
            return dial(tenantId, contactId, agentId, address.get(), queueName, customerNumber,
                    ringTimeoutOf(tenantId), false, false);
        } catch (RuntimeException e) {
            // never undo the assignment because of a failure here: the contact stays ASSIGNED, the monitor handles it
            log.error("[RingFirst] Błąd przy tworzeniu nogi agenta (kontakt zostaje ASSIGNED): tenant={}, "
                    + "contactId={}, agentId={}, error={}", tenantId, contactId, agentId, e.getMessage(), e);
            return Decision.NOT_CREATED;
        }
    }

    @Override
    public Decision onOutboundCall(UUID tenantId, UUID contactId, UUID agentId, String customerNumber) {
        return ringForOutbound(tenantId, contactId, agentId, null, customerNumber, false, false);
    }

    @Override
    public Decision onDialerCall(UUID tenantId, UUID contactId, UUID agentId, String queueName,
                                 String customerNumber) {
        return ringForOutbound(tenantId, contactId, agentId, queueName, customerNumber, true, false);
    }

    @Override
    public Decision onDialerTakeover(UUID tenantId, UUID contactId, UUID agentId, String queueName,
                                     String customerNumber) {
        return ringForOutbound(tenantId, contactId, agentId, queueName, customerNumber, true, true);
    }

    private Decision ringForOutbound(UUID tenantId, UUID contactId, UUID agentId, String queueName,
                                     String customerNumber, boolean takeover, boolean allowWeb) {
        try {
            Optional<AgentVoiceAddress> address = addressResolver.resolve(tenantId, agentId);
            if (address.isEmpty()) {
                log.warn("[RingFirst] Wychodzące: agent bez celu dzwonienia: tenant={}, contactId={}, agentId={}",
                        tenantId, contactId, agentId);
                return Decision.NO_DIAL_TARGET;
            }
            if (address.get().channel() != VoiceEndpoint.MOBILE && !allowWeb) {
                return Decision.NOT_APPLICABLE;
            }
            if (tenantStatusGate.isBlocked(tenantId)) {
                return Decision.TENANT_BLOCKED;
            }
            // a dialer leg rings like an incoming call; only the agent's own call has the override
            int timeout = !takeover && properties.getOutboundAnswerTimeoutSeconds() > 0
                    ? properties.getOutboundAnswerTimeoutSeconds() : ringTimeoutOf(tenantId);
            return dial(tenantId, contactId, agentId, address.get(), queueName, customerNumber, timeout, true,
                    takeover);
        } catch (RuntimeException e) {
            log.error("[RingFirst] Błąd przy tworzeniu nogi agenta (wychodzące): tenant={}, contactId={}, agentId={}, "
                    + "error={}", tenantId, contactId, agentId, e.getMessage(), e);
            return Decision.NOT_CREATED;
        }
    }

    /** BE-355 handling: nothing dialled, the contact stays ASSIGNED, the stale column is repaired to WEB. */
    private Decision noDialTarget(UUID tenantId, UUID contactId, UUID agentId) {
        log.warn("[RingFirst] Agent bez celu dzwonienia (kanał MOBILE bez żywego urządzenia) - nie dzwonię: "
                + "tenant={}, contactId={}, agentId={}", tenantId, contactId, agentId);
        try {
            voiceEndpoints.get(tenantId, agentId);
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Naprawa kanału głosowego po braku celu nie powiodła się: agentId={}, error={}",
                    agentId, e.getMessage());
        }
        events.publishEvent(new AgentLegEndedEvent(tenantId, contactId, agentId, null, null,
                AgentLegOutcome.NO_DIAL_TARGET, false, clock.instant()));
        return Decision.NO_DIAL_TARGET;
    }

    private Decision dial(UUID tenantId, UUID contactId, UUID agentId, AgentVoiceAddress address, String queueName,
                          String customerNumber, int ringTimeout, boolean outbound, boolean takeover) {
        UUID attemptId = UUID.randomUUID();
        // the ring time is stored on the attempt, so that the provider timeout and the monitor shield of THIS attempt
        // agree even if the setting changes meanwhile
        // registered BEFORE the request, so that a callback that outruns the create response finds the attempt
        store.create(AgentLeg.builder().attemptId(attemptId).tenantId(tenantId).contactId(contactId)
                .agentId(agentId).status(AgentLegStatus.DIALING).ringTimeoutSeconds(ringTimeout)
                .createdAt(clock.instant()).outbound(outbound).takeover(takeover)
                .web(address.channel() == VoiceEndpoint.WEB).build());
        if (outbound) {
            // before the request: a crash or a lost response must not leave the customer waiting for ever
            store.watchOutbound(new AgentLegStore.OutboundWatch(tenantId, contactId, attemptId),
                    clock.instant().plus(properties.monitorSkipMaxAge(ringTimeout)));
        }
        AgentLegRequest request = new AgentLegRequest(attemptId, tenantId, contactId, agentId, address,
                CallerLabel.label(queueName, customerNumber), ringTimeout, outbound && !takeover);
        try {
            AgentLegHandle handle = telephony.startAgentLeg(request);
            bind(attemptId, handle);
            log.info("[RingFirst] Noga agenta utworzona: tenant={}, contactId={}, agentId={}, attemptId={}, "
                    + "customerCallSid={}", tenantId, contactId, agentId, attemptId, handle.customerCallSid());
            return Decision.DIALING;
        } catch (AgentLegException.NotCreated e) {
            log.warn("[RingFirst] Noga agenta na pewno nie powstała: attemptId={}, contactId={}, error={}",
                    attemptId, contactId, e.getMessage());
            endWithoutLeg(tenantId, attemptId, AgentLegOutcome.NOT_CREATED);
            return Decision.NOT_CREATED;
        } catch (RuntimeException e) {
            // OutcomeUnknown or anything unexpected: the leg may exist. Never re-dial, never release the contact on
            // the strength of this alone; callbacks (correlated by attemptId) or the monitor's bound settle it.
            log.warn("[RingFirst] Wynik utworzenia nogi agenta NIEZNANY - nie ponawiam i nie zwalniam kontaktu: "
                    + "attemptId={}, contactId={}, error={}", attemptId, contactId, e.getMessage());
            mutate(attemptId, leg -> Optional.of(leg.toBuilder().creationUnknown(true).build()));
            return Decision.OUTCOME_UNKNOWN;
        }
    }

    /** The tenant's ring time; a failing read must not stop the call, so it falls back to the configured default. */
    private int ringTimeoutOf(UUID tenantId) {
        try {
            int seconds = mobileDevices.mobileRingTimeoutSeconds(tenantId);
            if (seconds > 0) {
                return seconds;
            }
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się odczytać czasu dzwonienia tenanta - używam domyślnego: tenant={}, "
                    + "error={}", tenantId, e.getMessage());
        }
        return properties.getRingTimeoutSeconds();
    }

    private void bind(UUID attemptId, AgentLegHandle handle) {
        Change change = mutate(attemptId, leg -> {
            if (leg.legSid() != null) {
                return Optional.empty(); // a callback was faster than the response
            }
            return Optional.of(leg.toBuilder().legSid(handle.legSid()).customerCallSid(handle.customerCallSid())
                    .build());
        });
        // the customer may have hung up while the request was in flight: now that the SID is known, end the leg
        AgentLeg now = change != null ? change.after() : store.find(attemptId).orElse(null);
        if (now != null && now.endRequested() && !now.endDispatched() && now.status() != AgentLegStatus.ENDED) {
            dispatchEnd(now);
        }
    }

    private void endWithoutLeg(UUID tenantId, UUID attemptId, AgentLegOutcome outcome) {
        Instant now = clock.instant();
        Change change = mutate(attemptId, leg -> leg.status() == AgentLegStatus.ENDED ? Optional.empty()
                : Optional.of(leg.toBuilder().status(AgentLegStatus.ENDED).outcome(outcome).endedAt(now).build()));
        if (change != null) {
            publishEnded(change.after());
        }
    }

    // =========================================================================
    // Status callbacks
    // =========================================================================

    @Override
    public CallbackResult onAgentLegStatus(AgentLegCallback cb) {
        Optional<AgentLeg> found = store.find(cb.attemptId());
        if (found.isEmpty()) {
            log.debug("[RingFirst] Callback nieznanej próby (wygasła): attemptId={}, status={}", cb.attemptId(),
                    cb.callStatus());
            return CallbackResult.UNKNOWN_ATTEMPT;
        }
        AgentLeg current = found.get();
        if (!current.tenantId().equals(cb.tenantId())) {
            log.warn("[RingFirst] Odrzucam callback: próba nie należy do tenanta z URL: attemptId={}, urlTenant={}",
                    cb.attemptId(), cb.tenantId());
            return CallbackResult.FORBIDDEN;
        }
        if (current.legSid() != null && !current.legSid().equals(cb.callSid())) {
            log.warn("[RingFirst] Odrzucam callback: CallSid nie jest nogą tej próby: attemptId={}", cb.attemptId());
            return CallbackResult.FORBIDDEN;
        }
        LegEvent event = LegEvent.of(cb.callStatus());
        if (event == null) {
            log.debug("[RingFirst] Nieznany status nogi agenta - pomijam: attemptId={}, status={}", cb.attemptId(),
                    cb.callStatus());
            return CallbackResult.IGNORED;
        }
        Instant now = clock.instant();
        Change change = mutate(cb.attemptId(), leg -> compute(leg, cb, event, now));
        if (change == null) {
            endOrphanedLeg(current, cb, event);
            log.debug("[RingFirst] Callback bez zmiany stanu (powtórzony / spóźniony): attemptId={}, status={}, "
                    + "seq={}", cb.attemptId(), cb.callStatus(), cb.sequence());
            return CallbackResult.IGNORED;
        }
        applyEffects(change.before(), change.after());
        return CallbackResult.APPLIED;
    }

    /**
     * BE-360: an outbound attempt closed without ever learning its SID (lost create response) may still be ringing the
     * phone; the late callback names the call, so it is ended now.
     */
    private void endOrphanedLeg(AgentLeg leg, AgentLegCallback cb, LegEvent event) {
        boolean stillAlive = event == LegEvent.INITIATED || event == LegEvent.RINGING || event == LegEvent.ANSWERED;
        boolean orphan = leg.legSid() == null || leg.orphanEndPending();
        if (!leg.outbound() || leg.status() != AgentLegStatus.ENDED || !orphan || !stillAlive) {
            return;
        }
        boolean ended = tryEndLeg(leg, cb.callSid(),
                event == LegEvent.ANSWERED ? AgentLegEndMode.COMPLETE : AgentLegEndMode.CANCEL);
        if (ended && !leg.orphanEndPending()) {
            return;
        }
        // not accepted: keep the SID and let the reconciliation end it (no further callback may come)
        mutate(leg.attemptId(), l -> Optional.of(l.toBuilder().legSid(cb.callSid()).orphanEndPending(!ended).build()));
        if (!ended) {
            log.warn("[RingFirst] Osierocona noga nadal żyje - ponowi rekoncyliacja: attemptId={}", leg.attemptId());
            store.watchOutbound(new AgentLegStore.OutboundWatch(leg.tenantId(), leg.contactId(), leg.attemptId()),
                    clock.instant().plus(OUTBOUND_RETRY_DELAY));
        }
    }

    private boolean tryEndLeg(AgentLeg leg, String callSid, AgentLegEndMode mode) {
        try {
            return telephony.endAgentLeg(leg.tenantId(), callSid, mode);
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się zakończyć osieroconej nogi: attemptId={}, error={}", leg.attemptId(),
                    e.getMessage());
            return false;
        }
    }

    /** Throws while the provider does not accept the end. Both modes: the leg may have been answered meanwhile. */
    private void retryOrphanEnd(AgentLeg leg) {
        if (!tryEndLeg(leg, leg.legSid(), AgentLegEndMode.CANCEL)
                && !tryEndLeg(leg, leg.legSid(), AgentLegEndMode.COMPLETE)) {
            throw new IllegalStateException("orphaned agent leg not ended");
        }
        mutate(leg.attemptId(), l -> l.orphanEndPending()
                ? Optional.of(l.toBuilder().orphanEndPending(false).build()) : Optional.empty());
    }

    /** The pure transition function; EMPTY = the callback changes nothing. */
    private Optional<AgentLeg> compute(AgentLeg leg, AgentLegCallback cb, LegEvent event, Instant now) {
        if (leg.status() == AgentLegStatus.ENDED) {
            return Optional.empty();
        }
        if (leg.legSid() != null && !leg.legSid().equals(cb.callSid())) {
            return Optional.empty();
        }
        if (cb.sequence() != null && leg.lastSequence() != null && cb.sequence() <= leg.lastSequence()) {
            return Optional.empty();
        }
        // a callback of this call proves the leg exists, whatever the create response said
        AgentLeg.AgentLegBuilder next = leg.toBuilder().legSid(cb.callSid()).creationUnknown(false);
        if (cb.sequence() != null) {
            next.lastSequence(cb.sequence());
        }
        switch (event) {
            case INITIATED -> { /* sequence and SID only */ }
            case RINGING -> {
                if (leg.status().rank() < AgentLegStatus.RINGING.rank()) {
                    next.status(AgentLegStatus.RINGING).ringingAt(now);
                }
            }
            case ANSWERED -> {
                if (leg.status() != AgentLegStatus.ANSWERED) {
                    next.status(AgentLegStatus.ANSWERED);
                    if (leg.endRequested()) {
                        // a cancel may already have been sent while the leg "rang": the answer needs a completed
                        next.endDispatched(false);
                    } else {
                        next.answeredAt(now); // the contact is given to the agent only if the server still wants it
                    }
                }
            }
            default -> {
                if (leg.status() == AgentLegStatus.ANSWERED && (event == LegEvent.NO_ANSWER
                        || event == LegEvent.BUSY || event == LegEvent.FAILED)) {
                    // BE-357 M1: an answered leg is a LIVE call; "no-answer" / "busy" / "failed" for it is a stale or
                    // reordered report (e.g. a reconciliation fetch that raced the answer). Ignoring it keeps ONE
                    // consistent state: the contact stays with the agent, the real "completed" ends the leg.
                    return Optional.empty();
                }
                boolean impliedAnswer = event == LegEvent.COMPLETED && leg.status() != AgentLegStatus.ANSWERED
                        && Integer.valueOf(200).equals(cb.sipCode()) && !leg.endRequested();
                Instant answeredAt = leg.answeredAt() != null ? leg.answeredAt() : (impliedAnswer ? now : null);
                next.status(AgentLegStatus.ENDED).endedAt(now).answeredAt(answeredAt)
                        .outcome(endOutcome(leg, event, answeredAt != null, cb.sipCode()));
            }
        }
        AgentLeg built = next.build();
        return built.equals(leg) ? Optional.empty() : Optional.of(built);
    }

    private static AgentLegOutcome endOutcome(AgentLeg leg, LegEvent event, boolean answered, Integer sip) {
        return switch (event) {
            case COMPLETED -> answered ? AgentLegOutcome.COMPLETED
                    : (leg.endRequested() ? AgentLegOutcome.CANCELED : AgentLegOutcome.FAILED);
            case NO_ANSWER -> Integer.valueOf(480).equals(sip) ? AgentLegOutcome.UNREGISTERED
                    : AgentLegOutcome.NO_ANSWER;
            case BUSY -> AgentLegOutcome.REJECTED;
            case FAILED -> AgentLegOutcome.FAILED;
            case CANCELED -> AgentLegOutcome.CANCELED;
            default -> throw new IllegalStateException("not a terminal event: " + event);
        };
    }

    /** Side effects of an applied transition, outside the compare-and-set. */
    private void applyEffects(AgentLeg before, AgentLeg after) {
        if (before.status().rank() < AgentLegStatus.RINGING.rank() && after.status() == AgentLegStatus.RINGING
                && after.createdAt() != null && after.ringingAt() != null) {
            metrics.timeToRinging(java.time.Duration.between(after.createdAt(), after.ringingAt()));
        }
        boolean answeredNow = after.answeredAt() != null && before.answeredAt() == null;
        if (!answeredNow && after.assignPending() && after.answeredAt() != null) {
            after = retryPendingAssignment(after);
            if (after.outcome() == AgentLegOutcome.ASSIGN_REFUSED) {
                return;
            }
        }
        if (answeredNow) {
            onAnswered(after);
            after = store.find(after.attemptId()).orElse(after);
            if (after.outcome() == AgentLegOutcome.ASSIGN_REFUSED) {
                return; // onAnswered already ended the leg and published the end
            }
        }
        if (after.status() == AgentLegStatus.ANSWERED && before.status() != AgentLegStatus.ANSWERED
                && after.answeredAt() == null && after.endRequested() && !after.endDispatched()) {
            // answered although the server had asked for the leg to go (customer hung up first): end it, no contact
            log.info("[RingFirst] Agent odebrał po zakończeniu rozmowy przez klienta - kończę nogę: attemptId={}",
                    after.attemptId());
            dispatchEnd(after);
            return;
        }
        if (after.outbound() && after.status() == AgentLegStatus.ANSWERED) {
            // the agent is on the call: nothing to time out any more
            store.unwatchOutbound(new AgentLegStore.OutboundWatch(after.tenantId(), after.contactId(),
                    after.attemptId()));
        }
        if (after.status() == AgentLegStatus.ENDED) {
            if (before.status() != AgentLegStatus.ENDED) {
                publishEnded(after);
            }
            return;
        }
        if (after.endRequested() && !after.endDispatched() && after.legSid() != null) {
            dispatchEnd(after); // the SID became known only now
        }
    }

    /**
     * The agent answered: the contact becomes ACTIVE for the agent and the agent BUSY (ADR-19: the server does the
     * BUSY / AFTER_CONTACT transitions for MOBILE). When the contact cannot be given to the agent any more (taken by
     * another agent, already closed) the leg is ended and nothing else changes.
     */
    private void onAnswered(AgentLeg leg) {
        // S1: an IMPLIED answer (completed + SIP 200 with no in-progress before) arrives on a leg that has ALREADY ended
        boolean legAlreadyEnded = leg.status() == AgentLegStatus.ENDED;
        // FE-226: the phone is already connected; claimed before anything else so that a stale web copy
        // of the ringing call cannot reject it
        Optional<AgentAnswerClaims.Claim> claim = claimAnswer(leg);
        if (leg.outbound()) {
            confirmAnswer(leg);
            // BE-360: the contact already belongs to the agent and becomes ACTIVE only when the CUSTOMER answers; the
            // customer session is left alone (no answer time, no CALL_ANSWERED). Only the agent becomes BUSY.
            if (!legAlreadyEnded) {
                markBusy(leg.agentId(), leg.tenantId());
                if (leg.takeover()) {
                    connectDialerLeg(leg);
                }
            } else if (leg.takeover()) {
                recordDialerAgent(leg);
            }
            return;
        }
        AssignResult assigned = assignContact(leg);
        if (assigned == AssignResult.REFUSED) {
            claim.ifPresent(AgentAnswerClaims.Claim::release);
            return;
        }
        confirmAnswer(leg);
        if (assigned == AssignResult.DEFERRED) {
            // S-B: infrastructure error. The agent is on a LIVE call: it is not hung up. The attempt keeps the fact
            // (answeredAt + assignPending) so that a later applied callback retries the assignment; BE-357 reconciles.
            mutate(leg.attemptId(), l -> l.assignPending() ? Optional.empty()
                    : Optional.of(l.toBuilder().assignPending(true).build()));
        }
        if (legAlreadyEnded) {
            // S1: the conversation is over - no session ACTIVE, no BUSY. BE-359 does NOT move this agent to AFTER_CONTACT
            // either: its compare-and-set starts from BUSY, so the COMPLETED event that follows finds the agent AVAILABLE
            // and changes nothing (counted in mobile.aftercontact.not_busy); the agent stays AVAILABLE and the
            // disposition waits in active-contacts. The contact IS assigned above on purpose: the ordinary hangup path closes an ACTIVE contact of
            // the agent, while an ASSIGNED one would be bounced back to the queue by the monitor for a finished call.
            // S-A: the answer time IS written to the customer session, so that the customer's hangup classifies the
            // contact as COMPLETED (resolveContactEndStatus), not ABANDONED.
            try {
                telephony.recordAgentLegAnswerTime(leg.tenantId(), leg.contactId());
            } catch (RuntimeException e) {
                log.error("[RingFirst] Nie udało się zapisać czasu odebrania w sesji: contactId={}, error={}",
                        leg.contactId(), e.getMessage(), e);
            }
            log.info("[RingFirst] Domniemane odebranie na zakończonej nodze: kontakt przydzielony, bez BUSY i sesji "
                    + "ACTIVE: tenant={}, contactId={}, agentId={}", leg.tenantId(), leg.contactId(), leg.agentId());
            return;
        }
        try {
            telephony.markAgentLegAnswered(leg.tenantId(), leg.contactId(), leg.agentId());
        } catch (RuntimeException e) {
            log.error("[RingFirst] Nie udało się oznaczyć sesji połączenia jako odebranej: contactId={}, error={}",
                    leg.contactId(), e.getMessage(), e);
        }
        markBusy(leg.agentId(), leg.tenantId());
        log.info("[RingFirst] Agent odebrał: kontakt {}, agent BUSY: tenant={}, contactId={}, agentId={}",
                assigned == AssignResult.DONE ? "ACTIVE" : "BEZ PRZYDZIAŁU (assignPending)", leg.tenantId(),
                leg.contactId(), leg.agentId());
    }

    /** BE-433: the web agent's mute / hang-up act on the session's agent leg; the dialer's ACW applies from here. */
    private void connectDialerLeg(AgentLeg leg) {
        if (leg.web()) {
            try {
                telephony.bindAgentLeg(leg.tenantId(), leg.contactId(), leg.legSid());
            } catch (RuntimeException e) {
                log.error("[RingFirst] Nie udało się podpiąć nogi agenta: contactId={}, error={}", leg.contactId(),
                        e.getMessage(), e);
            }
        }
        try {
            dialerTakeover.legAnswered(leg);
        } catch (RuntimeException e) {
            log.error("[RingFirst] Nie udało się zapisać odebrania nogi dialera: contactId={}, error={}",
                    leg.contactId(), e.getMessage(), e);
        }
    }

    private void recordDialerAgent(AgentLeg leg) {
        try {
            dialerTakeover.endedLegAnswered(leg);
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się zapisać etapu AGENT: contactId={}, error={}", leg.contactId(),
                    e.getMessage());
        }
    }

    @Override
    public boolean declineWebOffer(UUID tenantId, UUID contactId, UUID agentId) {
        AgentLeg current = store.findCurrentByContact(tenantId, contactId)
                .filter(l -> l.takeover() && l.web() && agentId.equals(l.agentId())).orElse(null);
        if (current == null) {
            return false;
        }
        Instant now = clock.instant();
        // NOT endRequested: that would mean "the server gave the call up" and nobody would take it over
        Change change = mutate(current.attemptId(), l -> l.status() == AgentLegStatus.ENDED || l.answeredAt() != null
                ? Optional.empty() : Optional.of(l.toBuilder().status(AgentLegStatus.ENDED)
                        .outcome(AgentLegOutcome.REJECTED).endedAt(now).build()));
        if (change == null) {
            return false;
        }
        AgentLeg ended = change.after();
        if (ended.legSid() != null && !tryEndLeg(ended, ended.legSid(), AgentLegEndMode.CANCEL)
                && !tryEndLeg(ended, ended.legSid(), AgentLegEndMode.COMPLETE)) {
            mutate(ended.attemptId(), l -> Optional.of(l.toBuilder().orphanEndPending(true).build()));
        }
        metrics.unanswered(ended.outcome(), ended.ringingAt() != null);
        // the BREAK before the response; passing the call on after it
        try {
            breakAgentOfDialerLeg(ended);
        } catch (RuntimeException e) {
            log.warn("[RingFirst] BREAK po odrzuceniu nie powiódł się (ponowi przekazanie): attemptId={}, error={}",
                    ended.attemptId(), e.getMessage());
        }
        try {
            // a task lost with the instance (or stuck in the queue) is picked up well within TAKEOVER_MAX_AGE, not
            // only at the ring time bound of the watch set when the leg was dialled
            store.watchOutbound(new AgentLegStore.OutboundWatch(tenantId, contactId, ended.attemptId()),
                    clock.instant().plus(OUTBOUND_RETRY_DELAY));
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się przyspieszyć rekoncyliacji: attemptId={}, error={}",
                    ended.attemptId(), e.getMessage());
        }
        try {
            takeoverExecutor.execute(() -> continueDeclinedCall(tenantId, ended.attemptId()));
        } catch (RejectedExecutionException e) {
            continueDeclinedCall(tenantId, ended.attemptId());
        }
        return true;
    }

    /** A lost or failed task is picked up by the outbound reconciliation, which still watches the attempt. */
    private void continueDeclinedCall(UUID tenantId, UUID attemptId) {
        TenantContext.Snapshot previous = TenantContext.snapshot();
        TenantContext.setTenantId(tenantId);
        try {
            store.find(attemptId).ifPresent(this::applyOutboundDisposition);
        } catch (RuntimeException e) {
            log.error("[RingFirst] Przekazanie odrzuconego połączenia nie powiodło się: attemptId={}, error={}",
                    attemptId, e.getMessage(), e);
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    /** Never throws: the agent is on a live call, the claim must not break its bookkeeping. */
    private Optional<AgentAnswerClaims.Claim> claimAnswer(AgentLeg leg) {
        try {
            return answerClaims.claimAnswer(leg.tenantId(), leg.agentId(), leg.contactId().toString());
        } catch (RuntimeException e) {
            log.error("[RingFirst] Nie udało się zapisać odebrania: contactId={}, error={}", leg.contactId(),
                    e.getMessage(), e);
            return Optional.empty();
        }
    }

    /** Recorded even without a claim (a web reject was running): the phone is connected either way. */
    private void confirmAnswer(AgentLeg leg) {
        String attemptId = answerClaims.recordAnswered(leg.tenantId(), leg.agentId(), leg.contactId().toString());
        answerClaims.notifyAnswered(leg.tenantId(), leg.agentId(), leg.contactId().toString(), leg.contactId(),
                attemptId);
    }

    private void markBusy(UUID agentId, UUID tenantId) {
        try {
            userService.updateStatus(agentId, new UpdateStatusRequest(UserStatus.BUSY), tenantId);
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się ustawić agenta BUSY: agentId={}, error={}", agentId, e.getMessage());
        }
    }

    private enum AssignResult { DONE, REFUSED, DEFERRED }

    /**
     * Gives the contact to the agent. A BUSINESS refusal (the contact is owned by another agent, closed, gone:
     * {@code InvalidOperationException} / {@code EntityNotFoundException}) ends the attempt as ASSIGN_REFUSED and
     * hangs the leg up. Any other error is INFRASTRUCTURE (database, network): the agent's live call is NOT touched.
     */
    private AssignResult assignContact(AgentLeg leg) {
        try {
            contactService.assignAgent(leg.contactId(), leg.tenantId(), leg.agentId());
            return AssignResult.DONE;
        } catch (InvalidOperationException | jakarta.persistence.EntityNotFoundException e) {
            log.warn("[RingFirst] Agent odebrał, ale kontaktu nie można mu przydzielić - kończę nogę: attemptId={}, "
                    + "contactId={}, error={}", leg.attemptId(), leg.contactId(), e.getMessage());
            Instant now = clock.instant();
            Change change = mutate(leg.attemptId(), l -> {
                if (l.status() == AgentLegStatus.ENDED) {
                    return l.assignPending() ? Optional.of(l.toBuilder().assignPending(false).build())
                            : Optional.empty();
                }
                return Optional.of(l.toBuilder().status(AgentLegStatus.ENDED).outcome(AgentLegOutcome.ASSIGN_REFUSED)
                        .answeredAt(null).endRequested(true).assignPending(false).endedAt(now).build());
            });
            if (change != null && change.before().status() != AgentLegStatus.ENDED) {
                dispatchEnd(change.after(), AgentLegEndMode.COMPLETE);
                publishEnded(change.after());
            }
            return AssignResult.REFUSED;
        } catch (RuntimeException e) {
            log.error("[RingFirst] Agent odebrał, ale przydział kontaktu nie powiódł się z błędu infrastruktury - "
                    + "NIE rozłączam rozmowy agenta, przydział do ponowienia (BE-357): attemptId={}, callSid={}, "
                    + "contactId={}, agentId={}, error={}", leg.attemptId(), leg.legSid(), leg.contactId(),
                    leg.agentId(), e.getMessage(), e);
            return AssignResult.DEFERRED;
        }
    }

    /** Retry of a deferred assignment (S-B); success or a business refusal settles it, an infra error keeps it. */
    private AgentLeg retryPendingAssignment(AgentLeg leg) {
        AssignResult result = assignContact(leg);
        if (result == AssignResult.DONE) {
            mutate(leg.attemptId(), l -> l.assignPending()
                    ? Optional.of(l.toBuilder().assignPending(false).build()) : Optional.empty());
            log.info("[RingFirst] Odroczony przydział kontaktu wykonany: attemptId={}, contactId={}",
                    leg.attemptId(), leg.contactId());
        }
        return store.find(leg.attemptId()).orElse(leg);
    }

    // =========================================================================
    // Ending the leg from the server side
    // =========================================================================

    @Override
    public boolean onCustomerHangup(UUID tenantId, UUID contactId) {
        Optional<AgentLeg> current = store.findCurrentByContact(tenantId, contactId);
        if (current.isEmpty()) {
            return false;
        }
        AgentLeg leg = current.get();
        // before the caller publishes CALL_HANGUP: the card of a never connected call must be gone by then
        if (leg.takeover() && leg.web() && leg.answeredAt() == null && !leg.endRequested()
                && leg.status() != AgentLegStatus.ENDED) {
            try {
                dialerTakeover.webOfferCancelled(leg);
            } catch (RuntimeException e) {
                log.warn("[RingFirst] Nie udało się wycofać oferty web: attemptId={}, error={}", leg.attemptId(),
                        e.getMessage());
            }
        }
        requestEnd(leg, "klient rozłączył rozmowę");
        return true;
    }

    @Override
    public void onContactReleased(UUID tenantId, UUID contactId) {
        store.findCurrentByContact(tenantId, contactId).ifPresent(leg -> {
            // S2: a leg older than the ring timeout (or whose creation is unknown) may have been answered while its
            // answer callback was lost - "canceled" would not touch an answered call, so ask for "completed".
            boolean maybeAnswered = leg.creationUnknown() || leg.createdAt() == null
                    || !clock.instant().isBefore(leg.createdAt().plusSeconds(ringTimeoutOfLeg(leg)));
            requestEnd(leg, "kontakt zwolniony", maybeAnswered);
        });
    }

    private void requestEnd(AgentLeg leg, String reason) {
        requestEnd(leg, reason, false);
    }

    private void requestEnd(AgentLeg leg, String reason, boolean completeOnEnd) {
        if (leg.status() == AgentLegStatus.ENDED) {
            return;
        }
        Change change = mutate(leg.attemptId(), l -> l.status() == AgentLegStatus.ENDED || l.endRequested()
                ? Optional.empty() : Optional.of(l.toBuilder().endRequested(true).completeOnEnd(completeOnEnd).build()));
        AgentLeg now = change != null ? change.after() : store.find(leg.attemptId()).orElse(leg);
        log.info("[RingFirst] Kończę nogę agenta ({}): attemptId={}, status={}", reason, now.attemptId(),
                now.status());
        if (now.status() != AgentLegStatus.ENDED && !now.endDispatched() && now.legSid() != null) {
            dispatchEnd(now);
        }
        // legSid still unknown: endRequested is stored; bind() / the first callback dispatches the end
    }

    private void dispatchEnd(AgentLeg leg) {
        dispatchEnd(leg, leg.status() == AgentLegStatus.ANSWERED || leg.completeOnEnd()
                ? AgentLegEndMode.COMPLETE : AgentLegEndMode.CANCEL);
    }

    /** {@code canceled} while ringing, {@code completed} once answered (cancel has no effect on an answered leg). */
    private void dispatchEnd(AgentLeg leg, AgentLegEndMode mode) {
        if (leg.legSid() == null) {
            return;
        }
        boolean accepted;
        try {
            accepted = telephony.endAgentLeg(leg.tenantId(), leg.legSid(), mode);
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się zakończyć nogi agenta ({}): attemptId={}, error={}", mode,
                    leg.attemptId(), e.getMessage());
            accepted = false;
        }
        if (accepted) {
            mutate(leg.attemptId(), l -> l.endDispatched() ? Optional.empty()
                    : Optional.of(l.toBuilder().endDispatched(true).build()));
        }
        // not accepted: endDispatched stays false, so the next callback of the leg tries again
    }

    // =========================================================================
    // Monitor / BE-357 support
    // =========================================================================

    @Override
    public boolean isLegInFlight(UUID tenantId, UUID contactId) {
        return store.findCurrentByContact(tenantId, contactId)
                .filter(leg -> leg.status() != AgentLegStatus.ENDED)
                .filter(leg -> leg.createdAt() != null
                        && clock.instant().isBefore(leg.createdAt()
                                .plus(properties.monitorSkipMaxAge(leg.ringTimeoutSeconds()))))
                .isPresent();
    }

    @Override
    public Optional<AgentLeg> findCurrentAttempt(UUID tenantId, UUID contactId) {
        return store.findCurrentByContact(tenantId, contactId);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private int ringTimeoutOfLeg(AgentLeg leg) {
        return leg.ringTimeoutSeconds() > 0 ? leg.ringTimeoutSeconds() : properties.getRingTimeoutSeconds();
    }

    private void publishEnded(AgentLeg leg) {
        if (Disposition.of(leg.outcome(), leg.ringingAt() != null) != null) {
            metrics.unanswered(leg.outcome(), leg.ringingAt() != null);
        }
        try {
            // the subscribers handle the agent's PHONE (mobile ACW): a browser leg is not their business
            if (!leg.web()) {
                events.publishEvent(new AgentLegEndedEvent(leg.tenantId(), leg.contactId(), leg.agentId(),
                        leg.attemptId(), leg.legSid(), leg.outcome(), leg.ringingAt() != null, leg.endedAt()));
            }
        } catch (RuntimeException e) {
            log.error("[RingFirst] Subskrybent AgentLegEndedEvent zgłosił błąd: attemptId={}, error={}",
                    leg.attemptId(), e.getMessage(), e);
        }
        log.info("[RingFirst] Próba zakończona: tenant={}, contactId={}, agentId={}, attemptId={}, outcome={}, "
                        + "ringed={}", leg.tenantId(), leg.contactId(), leg.agentId(), leg.attemptId(), leg.outcome(),
                leg.ringingAt() != null);
        applyDisposition(leg);
    }

    // =========================================================================
    // BE-357: what becomes of the contact and the agent after an unanswered end
    // =========================================================================

    /**
     * @param requeue whether the contact goes back to the queue (otherwise the agent is only excluded)
     * @param reason  the BREAK reason, or {@code null} for no BREAK
     */
    private record Disposition(boolean requeue, AgentStatusReason reason) {

        /** @return the plan for the outcome, or {@code null} when the outcome changes nothing here */
        static Disposition of(AgentLegOutcome outcome, boolean ringed) {
            if (outcome == null) {
                return null;
            }
            return switch (outcome) {
                // the phone rang and nobody answered (or Do-Not-Disturb): NO_ANSWER; no invitation ever reached the
                // phone (no "ringing"): the phone is unreachable (force-stopped app, no network)
                case NO_ANSWER -> new Disposition(true, ringed ? AgentStatusReason.NO_ANSWER
                        : AgentStatusReason.UNREACHABLE);
                case REJECTED -> new Disposition(true, AgentStatusReason.REJECTED);
                case UNREGISTERED, FAILED -> new Disposition(true, AgentStatusReason.UNREACHABLE);
                case LOST -> new Disposition(true, null);
                case NOT_CREATED -> new Disposition(false, null);
                default -> null; // COMPLETED, CANCELED, NO_DIAL_TARGET, ASSIGN_REFUSED
            };
        }
    }

    /**
     * Runs the (idempotent, resumable) steps of an unanswered end: 1. the agent to {@code BREAK} (CAS from AVAILABLE,
     * so repeating it is harmless), 2. the contact back to {@code QUEUED} with the agent excluded. The BREAK goes FIRST
     * on purpose: when step 2 fails the contact is still {@code ASSIGNED}, so the {@code ContactAssignmentMonitor}
     * visits it and {@link #reconcileExpiredLeg} finishes the work (the other order would leave a QUEUED, possibly
     * re-assigned contact that the monitor never scans). Progress is stored on the attempt ({@code dispositionStage}:
     * 1 = BREAK done / not needed, 2 = finished). Never throws.
     *
     * <p>Nothing is done when the agent answered ({@code answeredAt}) or when the server itself asked for the end
     * ({@code endRequested}: customer hangup, contact released): the agent is never penalised for those.
     */
    private void applyDisposition(AgentLeg leg) {
        if (leg.outbound()) {
            applyOutboundDisposition(leg);
            return;
        }
        Disposition plan = Disposition.of(leg.outcome(), leg.ringingAt() != null);
        if (plan == null || leg.dispositionStage() >= 2) {
            return;
        }
        if (leg.answeredAt() != null || leg.endRequested()) {
            log.info("[RingFirst] Brak dyspozycji dla zakończonej próby (odebrana albo zakończona na żądanie serwera): "
                    + "attemptId={}, outcome={}", leg.attemptId(), leg.outcome());
            setDispositionStageQuietly(leg.attemptId(), 2);
            return;
        }
        try {
            if (leg.dispositionStage() == 0) {
                if (plan.reason() != null && contactStillAssignedToAgent(leg)) {
                    userService.markBreakAfterUnansweredCall(leg.agentId(), leg.tenantId(), plan.reason());
                }
                setDispositionStage(leg.attemptId(), 1);
            }
            if (plan.requeue()) {
                contactService.returnUnansweredPhoneContactToQueue(leg.contactId(), leg.tenantId(), leg.agentId());
            } else {
                exclusions.excludeForRingFirst(leg.tenantId(), leg.contactId(), leg.agentId());
            }
            setDispositionStage(leg.attemptId(), 2);
        } catch (RuntimeException e) {
            log.error("[RingFirst] Obsługa nieodebranej próby nie powiodła się (zostanie ponowiona przez "
                    + "rekoncyliację monitora): attemptId={}, outcome={}, stage={}, error={}", leg.attemptId(),
                    leg.outcome(), leg.dispositionStage(), e.getMessage(), e);
        }
    }

    /**
     * BE-360: the leg of an outbound call ended. Nothing is re-queued and the agent is not put on BREAK. A leg the
     * server did not ask to end and nobody answered means the customer would be left alone: the call is given up as an
     * error. An answered leg that ends before the customer answered means the agent gave up: the customer's call is
     * cancelled. The adapter does nothing when the customer's call is over (or, for the second case, answered).
     *
     * <p>BE-433: an unanswered DIALER leg is not given up at once, see {@link #passDialerCallOn}. A leg that certainly
     * was never created ({@code NOT_CREATED}) is: the provider refuses legs, trying every agent would not help.
     */
    private void applyOutboundDisposition(AgentLeg leg) {
        boolean completed = leg.outcome() == AgentLegOutcome.COMPLETED;
        if (!completed && (leg.endRequested() || leg.answeredAt() != null)) {
            setDispositionStageQuietly(leg.attemptId(), 2);
            return;
        }
        if (leg.takeover() && !completed && leg.outcome() != AgentLegOutcome.NOT_CREATED) {
            passDialerCallOn(leg);
            return;
        }
        try {
            telephony.abortOutboundCall(leg.tenantId(), leg.contactId(), !completed);
            setDispositionStageQuietly(leg.attemptId(), 2);
        } catch (RuntimeException e) {
            retryLater(new AgentLegStore.OutboundWatch(leg.tenantId(), leg.contactId(), leg.attemptId()), e);
        }
    }

    /**
     * BE-433: the agent did not take a dialer / callback call. 1. BREAK with the reason of the outcome (CAS from
     * AVAILABLE, only while the call is still this agent's), 2. another agent takes the call over; nobody left = the
     * call is given up (campaign attempt not counted, callback back to the list). Resumable like
     * {@link #applyDisposition}: a failed step is retried by the outbound reconciliation.
     */
    private void passDialerCallOn(AgentLeg leg) {
        if (leg.dispositionStage() >= 2) {
            return;
        }
        try {
            if (leg.dispositionStage() == 0) {
                breakAgentOfDialerLeg(leg);
            }
            boolean tooLate = leg.endedAt() != null
                    && clock.instant().isAfter(leg.endedAt().plus(TAKEOVER_MAX_AGE));
            if (tooLate) {
                log.error("[RingFirst] Przekazanie połączenia nie udaje się zbyt długo - rozłączam klienta: "
                        + "attemptId={}, contactId={}", leg.attemptId(), leg.contactId());
            }
            if (tooLate || !dialerTakeover.takeOver(leg)) {
                telephony.abortOutboundCall(leg.tenantId(), leg.contactId(), true);
            }
            setDispositionStage(leg.attemptId(), 2);
        } catch (RuntimeException e) {
            retryLater(new AgentLegStore.OutboundWatch(leg.tenantId(), leg.contactId(), leg.attemptId()), e);
        }
    }

    /** Stage 1 of {@link #passDialerCallOn}. */
    private void breakAgentOfDialerLeg(AgentLeg leg) {
        Disposition plan = Disposition.of(leg.outcome(), leg.ringingAt() != null);
        if (leg.web()) {
            answerClaims.markOfferMissed(leg.tenantId(), leg.agentId()); // before BREAK: no late BUSY over it
        }
        if (plan != null && plan.reason() != null && contactService
                .findContactEntity(leg.contactId(), leg.tenantId())
                .map(c -> leg.agentId().equals(c.getAgentId())).orElse(false)) {
            // a web agent who clicked "answer" but never got connected may be BUSY already
            if (!userService.markBreakAfterUnansweredCall(leg.agentId(), leg.tenantId(), plan.reason())
                    && leg.web()) {
                userService.markBreakAfterUnconnectedAnswer(leg.agentId(), leg.tenantId(), plan.reason());
            }
        }
        setDispositionStage(leg.attemptId(), 1);
    }

    /**
     * The BREAK is irreversible, so it is applied only while the contact is still ASSIGNED to this agent (a manual
     * reassignment, a contact closed by another path or a late callback must not put the agent on BREAK "for
     * nothing"). A failing read keeps the old behaviour (BREAK), so that the resumability of the steps is not undone.
     */
    private boolean contactStillAssignedToAgent(AgentLeg leg) {
        try {
            boolean assigned = contactService.isAssignedToAgent(leg.contactId(), leg.tenantId(), leg.agentId());
            if (!assigned) {
                log.info("[RingFirst] Kontakt nie jest już ASSIGNED do agenta - bez BREAK: attemptId={}, contactId={}",
                        leg.attemptId(), leg.contactId());
            }
            return assigned;
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się sprawdzić przydziału kontaktu przed BREAK - zachowuję BREAK: "
                    + "attemptId={}, error={}", leg.attemptId(), e.getMessage());
            return true;
        }
    }

    private void setDispositionStageQuietly(UUID attemptId, int stage) {
        try {
            setDispositionStage(attemptId, stage);
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się zapisać etapu dyspozycji: attemptId={}, error={}", attemptId,
                    e.getMessage());
        }
    }

    private void setDispositionStage(UUID attemptId, int stage) {
        mutate(attemptId, l -> l.dispositionStage() >= stage ? Optional.empty()
                : Optional.of(l.toBuilder().dispositionStage(stage).build()));
    }

    // =========================================================================
    // BE-357: reconciliation of a leg that its callbacks did not settle
    // =========================================================================

    @Override
    public ReconcileResult reconcileExpiredLeg(UUID tenantId, UUID contactId) {
        Optional<AgentLeg> current = store.findCurrentByContact(tenantId, contactId);
        if (current.isEmpty() || !current.get().tenantId().equals(tenantId)) {
            return ReconcileResult.NOTHING_TO_DO;
        }
        AgentLeg leg = current.get();
        if (leg.status() == AgentLegStatus.ENDED) {
            Disposition plan = Disposition.of(leg.outcome(), leg.ringingAt() != null);
            if (plan != null && leg.dispositionStage() < 2) {
                metrics.reconcile("disposition_retried");
                applyDisposition(leg);
                return ReconcileResult.SETTLED;
            }
            return ReconcileResult.NOTHING_TO_DO;
        }
        if (leg.status() == AgentLegStatus.ANSWERED && leg.answeredAt() != null && leg.assignPending()) {
            metrics.reconcile("assignment_retried");
            retryPendingAssignment(leg);
            return ReconcileResult.SETTLED;
        }
        if (leg.status() == AgentLegStatus.ANSWERED) {
            return ReconcileResult.NOTHING_TO_DO; // answered and assigned: nothing for the monitor to settle
        }
        if (leg.legSid() == null) {
            metrics.reconcile("lost_without_sid");
            log.warn("[RingFirst] Rekoncyliacja: noga bez znanego SID i bez callbacków - zamykam jako LOST: "
                    + "attemptId={}, contactId={}", leg.attemptId(), contactId);
            closeAs(leg, AgentLegOutcome.LOST);
            return ReconcileResult.SETTLED;
        }
        AgentLegSnapshot snapshot;
        try {
            Optional<AgentLegSnapshot> fetched = telephony.fetchAgentLeg(tenantId, leg.legSid());
            if (fetched.isEmpty()) {
                metrics.reconcile("lost_not_found");
                log.warn("[RingFirst] Rekoncyliacja: dostawca nie zna nogi - zamykam jako LOST: attemptId={}, "
                        + "contactId={}", leg.attemptId(), contactId);
                closeAs(leg, AgentLegOutcome.LOST);
                return ReconcileResult.SETTLED;
            }
            snapshot = fetched.get();
        } catch (RuntimeException e) {
            return reconcileFetchFailed(leg, e);
        }
        return applyFetched(leg, snapshot);
    }

    // =========================================================================
    // BE-360: outbound legs that no callback settled
    // =========================================================================

    @Override
    public void reconcileOutboundLegs() {
        long deadline = System.nanoTime() + OUTBOUND_PASS_BUDGET.toNanos();
        boolean more = true;
        while (more) {
            List<AgentLegStore.OutboundWatch> due;
            try {
                due = store.dueOutbound(clock.instant(), OUTBOUND_BATCH);
            } catch (RuntimeException e) {
                log.warn("[RingFirst] Nie można odczytać nóg wychodzących do rekoncyliacji: {}", e.getMessage());
                return;
            }
            more = due.size() == OUTBOUND_BATCH; // every handled entry is removed or postponed
            for (AgentLegStore.OutboundWatch watch : due) {
                if (System.nanoTime() > deadline) {
                    return; // the rest stays due for the next pass
                }
                try {
                    TenantContext.setTenantId(watch.tenantId());
                    settleOutbound(watch);
                } catch (RuntimeException e) {
                    retryLater(watch, e);
                } finally {
                    TenantContext.clear();
                }
            }
        }
    }

    @Override
    public void watchAbortRetry(UUID tenantId, UUID contactId) {
        try {
            // no attempt behind it: the reconciliation only finishes the adapter's unfinished abort
            store.watchOutbound(new AgentLegStore.OutboundWatch(tenantId, contactId, UUID.randomUUID()),
                    clock.instant().plus(OUTBOUND_RETRY_DELAY));
        } catch (RuntimeException e) {
            log.error("[RingFirst] Nie udało się zaplanować ponowienia przerwania: contactId={}, error={}", contactId,
                    e.getMessage(), e);
        }
    }

    /** Postpones a failed entry: 10 s doubling up to 5 min. The stack trace is logged for the first failure only. */
    private void retryLater(AgentLegStore.OutboundWatch watch, RuntimeException cause) {
        try {
            int failures = store.countOutboundFailure(watch);
            Duration delay = OUTBOUND_RETRY_DELAY.multipliedBy(1L << Math.min(Math.max(failures - 1, 0), 5));
            store.watchOutbound(watch, clock.instant()
                    .plus(delay.compareTo(OUTBOUND_MAX_RETRY_DELAY) > 0 ? OUTBOUND_MAX_RETRY_DELAY : delay));
            if (failures <= 1) {
                log.error("[RingFirst] Rekoncyliacja nogi wychodzącej nie powiodła się (ponowię): attemptId={}, "
                        + "contactId={}, error={}", watch.attemptId(), watch.contactId(), cause.getMessage(), cause);
            } else {
                log.warn("[RingFirst] Rekoncyliacja nogi wychodzącej nadal się nie udaje: attemptId={}, contactId={}, "
                        + "failures={}, error={}", watch.attemptId(), watch.contactId(), failures, cause.getMessage());
            }
        } catch (RuntimeException e) {
            log.error("[RingFirst] Nie udało się zaplanować ponowienia: contactId={}, error={}", watch.contactId(),
                    e.getMessage(), e);
        }
    }

    private void settleOutbound(AgentLegStore.OutboundWatch watch) {
        AgentLeg leg = store.find(watch.attemptId()).orElse(null);
        if (leg == null) {
            telephony.retryPendingAbort(watch.tenantId(), watch.contactId()); // throws = stays watched
            store.unwatchOutbound(watch);
            return;
        }
        if (leg.status() == AgentLegStatus.ANSWERED) {
            store.unwatchOutbound(watch); // the agent is on the call
            return;
        }
        if (leg.status() == AgentLegStatus.ENDED) {
            if (leg.dispositionStage() < 2) {
                applyOutboundDisposition(leg); // giving the call up failed earlier
            }
            if (leg.orphanEndPending()) {
                retryOrphanEnd(leg);
            }
        } else if (reconcileExpiredLeg(watch.tenantId(), watch.contactId()) == ReconcileResult.NOTHING_TO_DO) {
            AgentLeg now = store.find(watch.attemptId()).orElse(leg);
            // the answer may have arrived while the provider was being asked: that call is live
            if (now.status() != AgentLegStatus.ANSWERED && now.status() != AgentLegStatus.ENDED
                    && now.reconcileAttempts() >= properties.getReconcileMaxAttempts()) {
                // the provider stays unreachable: the customer must not wait for it
                dispatchEnd(now, AgentLegEndMode.COMPLETE);
                closeAs(now, AgentLegOutcome.LOST);
            }
        }
        AgentLeg after = store.find(watch.attemptId()).orElse(null);
        if (after == null || after.status() == AgentLegStatus.ANSWERED
                || (after.status() == AgentLegStatus.ENDED && after.dispositionStage() >= 2
                        && !after.orphanEndPending())) {
            store.unwatchOutbound(watch);
        } else if (after.status() != AgentLegStatus.ENDED) {
            // an ENDED one with an unfinished disposition has already been postponed by retryLater
            store.watchOutbound(watch, clock.instant().plus(OUTBOUND_RETRY_DELAY));
        }
    }

    private ReconcileResult reconcileFetchFailed(AgentLeg leg, RuntimeException e) {
        Change change = mutate(leg.attemptId(), l -> l.status() == AgentLegStatus.ENDED ? Optional.empty()
                : Optional.of(l.toBuilder().reconcileAttempts(l.reconcileAttempts() + 1).build()));
        int attempts = change != null ? change.after().reconcileAttempts() : leg.reconcileAttempts() + 1;
        if (attempts >= properties.getReconcileMaxAttempts()) {
            metrics.reconcile("released_unreachable_provider");
            log.error("[RingFirst] Rekoncyliacja nie dotarła do dostawcy {} razy - kontakt zostanie zwolniony: "
                    + "attemptId={}, error={}", attempts, leg.attemptId(), e.getMessage());
            return ReconcileResult.NOTHING_TO_DO;
        }
        metrics.reconcile("retry_later");
        log.warn("[RingFirst] Rekoncyliacja: dostawca niedostępny (próba {}/{}) - ponowię w następnym przebiegu: "
                + "attemptId={}, error={}", attempts, properties.getReconcileMaxAttempts(), leg.attemptId(),
                e.getMessage());
        return ReconcileResult.RETRY_LATER;
    }

    /** Applies what the provider reports through the same transitions as a callback (no sequence number). */
    private ReconcileResult applyFetched(AgentLeg leg, AgentLegSnapshot snapshot) {
        String status = snapshot.status() == null ? "" : snapshot.status().toLowerCase(java.util.Locale.ROOT);
        LegEvent event = LegEvent.of(status);
        if (event == null || event == LegEvent.INITIATED || event == LegEvent.RINGING) {
            // still alive although the ring time and the margin are over: it must not ring on; closed as no answer
            metrics.reconcile("cancelled_still_ringing");
            log.warn("[RingFirst] Rekoncyliacja: noga nadal u dostawcy ({}) po czasie dzwonienia - anuluję: "
                    + "attemptId={}", status, leg.attemptId());
            if (event == LegEvent.RINGING) {
                Instant now = clock.instant();
                mutate(leg.attemptId(), l -> l.ringingAt() != null || l.status() == AgentLegStatus.ENDED
                        ? Optional.empty() : Optional.of(l.toBuilder().ringingAt(now).build()));
            }
            dispatchEnd(leg, AgentLegEndMode.CANCEL);
            // S-3: a cancel does nothing to a call the agent answered in the meantime, so the provider is asked once
            // more; an answered / completed call is applied as such and is never requeued under a live conversation
            String recheck;
            try {
                recheck = telephony.fetchAgentLeg(leg.tenantId(), leg.legSid()).map(AgentLegSnapshot::status)
                        .orElse("");
            } catch (RuntimeException e) {
                return reconcileFetchFailed(store.find(leg.attemptId()).orElse(leg), e);
            }
            LegEvent after = LegEvent.of(recheck == null ? "" : recheck);
            if (after != LegEvent.ANSWERED && after != LegEvent.COMPLETED) {
                closeAs(store.find(leg.attemptId()).orElse(leg), AgentLegOutcome.NO_ANSWER);
                return ReconcileResult.SETTLED;
            }
            metrics.reconcile("answered_during_cancel");
            return applyProviderEvent(store.find(leg.attemptId()).orElse(leg), recheck.toLowerCase(
                    java.util.Locale.ROOT), after);
        }
        if (event == LegEvent.CANCELED && !leg.endRequested()) {
            // nobody on our side asked for the end (customer hangup / release would have set endRequested): the
            // provider closed the leg (our own earlier cancel) - for the agent it is an unanswered call
            metrics.reconcile("applied_canceled_unrequested");
            closeAs(leg, AgentLegOutcome.NO_ANSWER);
            return ReconcileResult.SETTLED;
        }
        return applyProviderEvent(leg, status, event);
    }

    private ReconcileResult applyProviderEvent(AgentLeg leg, String status, LegEvent event) {
        metrics.reconcile("applied_" + event.name().toLowerCase(java.util.Locale.ROOT));
        Integer sip = event == LegEvent.COMPLETED ? Integer.valueOf(200) : null; // completed = it was answered
        AgentLegCallback synthetic = new AgentLegCallback(leg.tenantId(), leg.attemptId(), leg.legSid(),
                status, null, sip);
        Instant now = clock.instant();
        Change change = mutate(leg.attemptId(), l -> compute(l, synthetic, event, now));
        if (change == null) {
            return ReconcileResult.NOTHING_TO_DO;
        }
        applyEffects(change.before(), change.after());
        return ReconcileResult.SETTLED;
    }

    /** Ends an attempt that no callback will end, with the given outcome (CAS; the winner publishes the end). */
    private void closeAs(AgentLeg leg, AgentLegOutcome outcome) {
        Instant now = clock.instant();
        // an ANSWERED leg is a live call: reconciliation never closes it as unanswered (BE-357 S-3)
        Change change = mutate(leg.attemptId(), l -> l.status() == AgentLegStatus.ENDED
                || l.status() == AgentLegStatus.ANSWERED ? Optional.empty()
                : Optional.of(l.toBuilder().status(AgentLegStatus.ENDED).outcome(outcome).endedAt(now).build()));
        if (change != null) {
            publishEnded(change.after());
        }
    }

    /** What a successful compare-and-set changed. */
    private record Change(AgentLeg before, AgentLeg after) { }

    /**
     * Read - compute - compare-and-set, retried on a lost race.
     *
     * @return the change, or {@code null} when the computation decided that nothing changes (or the attempt is gone)
     */
    private Change mutate(UUID attemptId, Function<AgentLeg, Optional<AgentLeg>> compute) {
        for (int i = 0; i < MAX_CAS_ATTEMPTS; i++) {
            Optional<AgentLeg> current = store.find(attemptId);
            if (current.isEmpty()) {
                return null;
            }
            Optional<AgentLeg> next = compute.apply(current.get());
            if (next.isEmpty()) {
                return null;
            }
            if (store.compareAndSet(current.get().version(), next.get())) {
                return new Change(current.get(), next.get().toBuilder().version(current.get().version() + 1).build());
            }
        }
        throw new IllegalStateException("Nie udało się zapisać próby nogi agenta (kolizje): attemptId=" + attemptId);
    }

    /** Provider statuses grouped into what changes the attempt. */
    enum LegEvent {
        INITIATED, RINGING, ANSWERED, COMPLETED, NO_ANSWER, BUSY, FAILED, CANCELED;

        /** @return the event, or {@code null} for a status that means nothing to the attempt */
        static LegEvent of(String callStatus) {
            if (callStatus == null) {
                return null;
            }
            return switch (callStatus.toLowerCase(java.util.Locale.ROOT)) {
                case "queued", "initiated" -> INITIATED;
                case "ringing" -> RINGING;
                case "in-progress", "answered" -> ANSWERED;
                case "completed" -> COMPLETED;
                case "no-answer" -> NO_ANSWER;
                case "busy" -> BUSY;
                case "failed" -> FAILED;
                case "canceled" -> CANCELED;
                default -> null;
            };
        }
    }
}
