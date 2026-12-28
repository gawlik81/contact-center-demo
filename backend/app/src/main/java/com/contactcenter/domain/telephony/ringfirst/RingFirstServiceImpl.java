package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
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
 * <h2>What this ticket does NOT do (left for BE-357 / BE-358 / BE-416)</h2>
 * Re-queuing after no-answer / rejection with the agent excluded, agent to {@code BREAK}, the "no ringing within ~5 s"
 * rule and the no-callback timeout (BE-357 / BE-400); skipping MOBILE agents without a device in routing (BE-358);
 * campaign records (BE-416). They subscribe to {@link AgentLegEndedEvent}.
 */
@Slf4j
@Service
public class RingFirstServiceImpl implements RingFirstService {

    private static final String CHANNEL_PHONE = "PHONE";
    private static final int MAX_CAS_ATTEMPTS = 5;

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
    private final Clock clock;

    @Autowired
    public RingFirstServiceImpl(AgentLegStore store, @Lazy TelephonyAdapter telephony,
                                AgentVoiceAddressResolver addressResolver, MobileDeviceService mobileDevices,
                                AgentVoiceEndpointService voiceEndpoints, TenantStatusGate tenantStatusGate,
                                @Lazy ContactService contactService, @Lazy UserService userService,
                                ApplicationEventPublisher events, RingFirstProperties properties) {
        this(store, telephony, addressResolver, mobileDevices, voiceEndpoints, tenantStatusGate, contactService,
                userService, events, properties, Clock.systemUTC());
    }

    RingFirstServiceImpl(AgentLegStore store, TelephonyAdapter telephony, AgentVoiceAddressResolver addressResolver,
                         MobileDeviceService mobileDevices, AgentVoiceEndpointService voiceEndpoints,
                         TenantStatusGate tenantStatusGate, ContactService contactService, UserService userService,
                         ApplicationEventPublisher events, RingFirstProperties properties, Clock clock) {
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
        this.clock = clock;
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
            return dial(tenantId, contactId, agentId, address.get(), queueName, customerNumber);
        } catch (RuntimeException e) {
            // never undo the assignment because of a failure here: the contact stays ASSIGNED, the monitor handles it
            log.error("[RingFirst] Błąd przy tworzeniu nogi agenta (kontakt zostaje ASSIGNED): tenant={}, "
                    + "contactId={}, agentId={}, error={}", tenantId, contactId, agentId, e.getMessage(), e);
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
                          String customerNumber) {
        UUID attemptId = UUID.randomUUID();
        // registered BEFORE the request, so that a callback that outruns the create response finds the attempt
        store.create(AgentLeg.builder().attemptId(attemptId).tenantId(tenantId).contactId(contactId)
                .agentId(agentId).status(AgentLegStatus.DIALING).createdAt(clock.instant()).build());
        AgentLegRequest request = new AgentLegRequest(attemptId, tenantId, contactId, agentId, address,
                CallerLabel.label(queueName, customerNumber));
        try {
            AgentLegHandle handle = telephony.startAgentLeg(request);
            bind(attemptId, handle);
            log.info("[RingFirst] Noga agenta utworzona: tenant={}, contactId={}, agentId={}, attemptId={}, "
                    + "customerCallSid={}", tenantId, contactId, agentId, attemptId, handle.customerCallSid());
            return Decision.DIALING;
        } catch (AgentLegException.NotCreated e) {
            log.warn("[RingFirst] Noga agenta na pewno nie powstała: attemptId={}, contactId={}, error={}",
                    attemptId, contactId, e.getMessage());
            endWithoutLeg(tenantId, attemptId, AgentLegOutcome.FAILED);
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
            log.debug("[RingFirst] Callback bez zmiany stanu (powtórzony / spóźniony): attemptId={}, status={}, "
                    + "seq={}", cb.attemptId(), cb.callStatus(), cb.sequence());
            return CallbackResult.IGNORED;
        }
        applyEffects(change.before(), change.after());
        return CallbackResult.APPLIED;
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
        AssignResult assigned = assignContact(leg);
        if (assigned == AssignResult.REFUSED) {
            return;
        }
        if (assigned == AssignResult.DEFERRED) {
            // S-B: infrastructure error. The agent is on a LIVE call: it is not hung up. The attempt keeps the fact
            // (answeredAt + assignPending) so that a later applied callback retries the assignment; BE-357 reconciles.
            mutate(leg.attemptId(), l -> l.assignPending() ? Optional.empty()
                    : Optional.of(l.toBuilder().assignPending(true).build()));
        }
        if (legAlreadyEnded) {
            // S1: the conversation is over - no session ACTIVE, no BUSY (nothing would release them; AFTER_CONTACT is
            // BE-359). The contact IS assigned above on purpose: the ordinary hangup path closes an ACTIVE contact of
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
        try {
            userService.updateStatus(leg.agentId(), new UpdateStatusRequest(UserStatus.BUSY), leg.tenantId());
        } catch (RuntimeException e) {
            log.warn("[RingFirst] Nie udało się ustawić agenta BUSY: agentId={}, error={}", leg.agentId(),
                    e.getMessage());
        }
        log.info("[RingFirst] Agent odebrał: kontakt {}, agent BUSY: tenant={}, contactId={}, agentId={}",
                assigned == AssignResult.DONE ? "ACTIVE" : "BEZ PRZYDZIAŁU (assignPending)", leg.tenantId(),
                leg.contactId(), leg.agentId());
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
        requestEnd(current.get(), "klient rozłączył rozmowę");
        return true;
    }

    @Override
    public void onContactReleased(UUID tenantId, UUID contactId) {
        store.findCurrentByContact(tenantId, contactId).ifPresent(leg -> {
            // S2: a leg older than the ring timeout (or whose creation is unknown) may have been answered while its
            // answer callback was lost - "canceled" would not touch an answered call, so ask for "completed".
            boolean maybeAnswered = leg.creationUnknown() || leg.createdAt() == null
                    || !clock.instant().isBefore(leg.createdAt().plusSeconds(properties.getRingTimeoutSeconds()));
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
                        && clock.instant().isBefore(leg.createdAt().plus(properties.monitorSkipMaxAge())))
                .isPresent();
    }

    @Override
    public Optional<AgentLeg> findCurrentAttempt(UUID tenantId, UUID contactId) {
        return store.findCurrentByContact(tenantId, contactId);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void publishEnded(AgentLeg leg) {
        try {
            events.publishEvent(new AgentLegEndedEvent(leg.tenantId(), leg.contactId(), leg.agentId(),
                    leg.attemptId(), leg.legSid(), leg.outcome(), leg.ringingAt() != null, leg.endedAt()));
        } catch (RuntimeException e) {
            log.error("[RingFirst] Subskrybent AgentLegEndedEvent zgłosił błąd: attemptId={}, error={}",
                    leg.attemptId(), e.getMessage(), e);
        }
        log.info("[RingFirst] Próba zakończona: tenant={}, contactId={}, agentId={}, attemptId={}, outcome={}, "
                        + "ringed={}", leg.tenantId(), leg.contactId(), leg.agentId(), leg.attemptId(), leg.outcome(),
                leg.ringingAt() != null);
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
