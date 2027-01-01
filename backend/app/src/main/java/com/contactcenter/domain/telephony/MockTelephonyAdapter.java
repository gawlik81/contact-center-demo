package com.contactcenter.domain.telephony;

import com.contactcenter.security.PhoneMasking;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.customer.CustomerCliResult;
import com.contactcenter.domain.telephony.ringfirst.AgentLegCallback;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndMode;
import com.contactcenter.domain.telephony.ringfirst.AgentLegException;
import com.contactcenter.domain.telephony.ringfirst.AgentLegHandle;
import com.contactcenter.domain.telephony.ringfirst.AgentLegRequest;
import com.contactcenter.domain.telephony.ringfirst.AgentLegSnapshot;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Mock implementacja adaptera telefonii – symuluje providera VoIP w pamięci.
 *
 * <p>Aktywna gdy {@code telephony.provider=mock} (domyślnie, matchIfMissing=true).
 * Przeznaczona wyłącznie dla środowisk dev/test – nie wywołuje żadnych zewnętrznych API.
 *
 * <p>Stan sesji przechowywany w {@link ConcurrentHashMap} – thread-safe, ale ulotny
 * (reset po restarcie aplikacji). W środowisku prod wymagana implementacja z persystencją
 * po stronie providera (Twilio, Vonage).
 *
 * <p>Zdarzenia telefoniczne publikowane są przez {@link TelephonyEventPublisher} na RabbitMQ.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "telephony.provider", havingValue = "mock", matchIfMissing = true)
public class MockTelephonyAdapter implements TelephonyAdapter {

    /** Rejestr aktywnych sesji: callId → CallSession. */
    private final ConcurrentHashMap<String, CallSession> sessions = new ConcurrentHashMap<>();

    /**
     * Mapa odwrotna: contactId (UUID z DB) → callId (mock-N).
     *
     * <p>Frontend otrzymuje contactId jako identyfikator kontaktu w evencie CALL_INCOMING
     * (żeby móc wywoływać REST API na /api/contacts/{contactId}). Gdy wysyła akcje
     * ANSWER/HANGUP/HOLD itp. przez /api/dev/telephony/simulate, przesyła ten sam UUID
     * jako pole callId. Mapa pozwala przetłumaczyć go z powrotem na wewnętrzny callId,
     * pod którym przechowywana jest sesja.
     */
    private final ConcurrentHashMap<UUID, String> contactIdToCallId = new ConcurrentHashMap<>();

    /** Licznik do generowania unikalnych callId w formacie mock-{N}. */
    private final AtomicLong callIdCounter = new AtomicLong(1);

    private final TelephonyEventPublisher eventPublisher;
    private final ContactService contactService;
    private final CustomerService customerService;
    private final CliLookupService cliLookupService;

    // =========================================================================
    // Ring-first (BE-356): the agent leg of a MOBILE agent, driven by the test / dev code
    // =========================================================================

    /** An agent leg that {@link #startAgentLeg} "created". */
    public record MockAgentLeg(String legSid, String customerCallId, AgentLegRequest request) { }

    /** A request to end an agent leg. */
    public record MockAgentLegEnd(String legSid, AgentLegEndMode mode) { }

    private final List<MockAgentLeg> agentLegs = new CopyOnWriteArrayList<>();
    private final List<MockAgentLegEnd> agentLegEnds = new CopyOnWriteArrayList<>();
    private final AtomicLong agentLegCounter = new AtomicLong(1);
    private volatile AgentLegException nextAgentLegFailure;
    private volatile boolean agentLegEndAccepted = true;
    /** Provider-side status per leg, as the "provider" would report it on a fetch (BE-357 reconciliation). */
    private final ConcurrentHashMap<String, String> agentLegProviderStatus = new ConcurrentHashMap<>();
    private final java.util.Set<String> agentLegsUnknownToProvider = ConcurrentHashMap.newKeySet();
    private volatile RuntimeException nextAgentLegFetchFailure;

    /** Coordinator the simulated status callbacks and the customer hangup are delivered to; absent in unit tests. */
    private RingFirstService ringFirst;

    /** BE-433: absent in unit tests and with the dialer disabled. */
    private com.contactcenter.domain.campaign.DialerCallbackHandler campaignCallRelease;

    @Lazy
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCampaignCallRelease(com.contactcenter.domain.campaign.DialerCallbackHandler campaignCallRelease) {
        this.campaignCallRelease = campaignCallRelease;
    }

    @Lazy
    @Autowired(required = false)
    public void setRingFirstService(RingFirstService ringFirst) {
        this.ringFirst = ringFirst;
    }

    @Override
    public AgentLegHandle startAgentLeg(AgentLegRequest request) {
        AgentLegException failure = nextAgentLegFailure;
        if (failure != null) {
            nextAgentLegFailure = null;
            throw failure;
        }
        String callId = contactIdToCallId.get(request.contactId());
        CallSession session = callId == null ? null : sessions.get(callId);
        if (session == null || session.getStatus() == CallSession.CallStatus.ENDED) {
            throw new AgentLegException.NotCreated("Brak aktywnej sesji klienta dla kontaktu " + request.contactId(),
                    null);
        }
        String legSid = "mock-leg-" + agentLegCounter.getAndIncrement();
        agentLegs.add(new MockAgentLeg(legSid, callId, request));
        sessions.put(callId, session.withAgentCallSid(legSid).withConferenceName("contact-" + request.contactId()));
        log.info("[MockTelephony] Noga agenta utworzona: legSid={}, contactId={}, agentId={}, identity={}, label={}",
                legSid, request.contactId(), request.agentId(), request.address().identity(), request.label());
        return new AgentLegHandle(legSid, callId);
    }

    @Override
    public boolean endAgentLeg(UUID tenantId, String legSid, AgentLegEndMode mode) {
        agentLegEnds.add(new MockAgentLegEnd(legSid, mode));
        return agentLegEndAccepted;
    }

    @Override
    public java.util.Optional<AgentLegSnapshot> fetchAgentLeg(UUID tenantId, String legSid) {
        RuntimeException failure = nextAgentLegFetchFailure;
        if (failure != null) {
            nextAgentLegFetchFailure = null;
            throw failure;
        }
        if (agentLegsUnknownToProvider.contains(legSid)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new AgentLegSnapshot(agentLegProviderStatus.getOrDefault(legSid, "queued")));
    }

    /** Sets what the "provider" reports for the leg on the next fetches (the status it has REALLY reached). */
    public void setAgentLegProviderStatus(String legSid, String callStatus) {
        agentLegProviderStatus.put(legSid, callStatus);
    }

    /** The "provider" has no such leg any more: fetches return empty (404). */
    public void forgetAgentLegAtProvider(String legSid) {
        agentLegsUnknownToProvider.add(legSid);
    }

    /** The next fetch fails (unreachable provider): one shot. */
    public void failNextAgentLegFetch(RuntimeException failure) {
        this.nextAgentLegFetchFailure = failure;
    }

    @Override
    public void markAgentLegAnswered(UUID tenantId, UUID contactId, UUID agentId) {
        String callId = contactIdToCallId.get(contactId);
        CallSession session = callId == null ? null : sessions.get(callId);
        if (session == null || session.getStatus() == CallSession.CallStatus.ENDED) {
            return;
        }
        CallSession updated = session.withStatus(CallSession.CallStatus.ACTIVE).withAgentId(agentId)
                .withAnsweredAt(session.getAnsweredAt() != null ? session.getAnsweredAt() : Instant.now());
        sessions.put(callId, updated);
        eventPublisher.publishAnswered(callId, tenantId, agentId, updated.getFrom(), updated.getTo());
    }

    @Override
    public void recordAgentLegAnswerTime(UUID tenantId, UUID contactId) {
        String callId = contactIdToCallId.get(contactId);
        CallSession session = callId == null ? null : sessions.get(callId);
        if (session == null || session.getStatus() == CallSession.CallStatus.ENDED || session.getAnsweredAt() != null) {
            return;
        }
        sessions.put(callId, session.withAnsweredAt(Instant.now()));
    }

    /** Agent legs created so far, in creation order (for assertions). */
    public List<MockAgentLeg> startedAgentLegs() {
        return List.copyOf(agentLegs);
    }

    /** End requests received so far, in order (for assertions). */
    public List<MockAgentLegEnd> agentLegEndRequests() {
        return List.copyOf(agentLegEnds);
    }

    /** The next {@link #startAgentLeg} fails with this exception (one shot): simulates a refusal / a lost response. */
    public void failNextAgentLegCreate(AgentLegException failure) {
        this.nextAgentLegFailure = failure;
    }

    /** Whether {@link #endAgentLeg} reports the provider as having accepted the end request. */
    public void setAgentLegEndAccepted(boolean accepted) {
        this.agentLegEndAccepted = accepted;
    }

    /**
     * Delivers a provider status callback of an agent leg to the ring-first coordinator, exactly as the webhook would.
     *
     * @return the coordinator's verdict, or {@code null} when no coordinator is wired
     */
    public RingFirstService.CallbackResult simulateAgentLegStatus(String legSid, String callStatus, Long sequence,
                                                                  Integer sipCode) {
        MockAgentLeg leg = agentLegs.stream().filter(l -> l.legSid().equals(legSid)).findFirst()
                .orElseThrow(() -> new TelephonyException(legSid, "Nieznana noga agenta: " + legSid));
        agentLegProviderStatus.put(legSid, callStatus);
        if (ringFirst == null) {
            return null;
        }
        return ringFirst.onAgentLegStatus(new AgentLegCallback(leg.request().tenantId(), leg.request().attemptId(),
                legSid, callStatus, sequence, sipCode));
    }

    // =========================================================================
    // TelephonyAdapter implementation
    // =========================================================================

    /**
     * Same rules as the Twilio adapter: same number, started at most {@link #LOOKUP_CLOCK_SKEW_SECONDS} s before
     * {@code since}, and not yet linked to a contact (a session with a contact is "already linked").
     */
    @Override
    public CallLookup findOutboundCall(UUID tenantId, String to, Instant since) {
        Instant lowerBound = since.minusSeconds(LOOKUP_CLOCK_SKEW_SECONDS);
        boolean found = sessions.values().stream().anyMatch(s -> tenantId.equals(s.getTenantId())
                && to != null && to.equals(s.getTo()) && s.getContactId() == null
                && s.getStartedAt() != null && !s.getStartedAt().isBefore(lowerBound));
        return found ? CallLookup.FOUND : CallLookup.NOT_FOUND;
    }

    @Override
    public CallSession initiateCall(UUID tenantId, String from, String to, UUID agentId, UUID campaignId, UUID callbackId) {
        String callId = generateCallId();
        Instant now = Instant.now();

        // Tworzy rekord contact w DB – UUID z rekordu jest wysyłany do frontendu jako contactId.
        // Dla połączenia wychodzącego klientem jest strona docelowa (to), stąd direction=OUTBOUND.
        UUID contactId = persistMockContact(tenantId, agentId, to, now, callId, "OUTBOUND");
        return placeOutbound(tenantId, from, to, agentId, contactId, callId, now);
    }

    @Override
    public CallSession initiateCallForContact(UUID tenantId, String from, String to, UUID agentId, UUID contactId) {
        String callId = generateCallId();
        contactService.backfillCallSidInMetadata(contactId, callId, tenantId);
        return placeOutbound(tenantId, from, to, agentId, contactId, callId, Instant.now());
    }

    @Override
    public void abortOutboundCall(UUID tenantId, UUID contactId, boolean agentFailed) {
        String callId = contactIdToCallId.get(contactId);
        CallSession session = callId == null ? null : sessions.get(callId);
        if (session == null || session.getStatus() == CallSession.CallStatus.ENDED
                || !tenantId.equals(session.getTenantId()) || !"OUTBOUND".equals(session.getDirection())
                || (!agentFailed && session.getClientAnsweredAt() != null)) {
            return;
        }
        Instant now = Instant.now();
        sessions.put(callId, session.withStatus(CallSession.CallStatus.ENDED).withEndedAt(now));
        contactIdToCallId.remove(contactId);
        contactService.updateContactStatusIfNotTerminal(contactId, tenantId, agentFailed ? "ERROR" : "NOT_REACHED", now);
        if (agentFailed) {
            releaseCampaignRecord(callId);
            eventPublisher.publishHangup(callId, contactId, tenantId, session.getAgentId(), session.getFrom(),
                    session.getTo(), OUTCOME_AGENT_LEG_FAILED);
        }
    }

    @Override
    public void reassignCallAgent(String callId, UUID agentId) {
        sessions.put(callId, requireSession(callId).withAgentId(agentId));
    }

    /** BE-433 (test / dev): the customer of an outbound call picked up, as Twilio's {@code in-progress} does. */
    public void simulateCustomerAnswered(String callId) {
        CallSession session = requireSession(callId);
        sessions.put(callId, session.withStatus(CallSession.CallStatus.ACTIVE).withClientAnsweredAt(Instant.now()));
        contactService.updateContactStatusIfNotTerminal(session.getContactId(), session.getTenantId(), "ACTIVE", null);
    }

    private void releaseCampaignRecord(String callId) {
        if (campaignCallRelease != null) {
            campaignCallRelease.releaseCallAbortedWithoutAgentTarget(callId);
        }
    }

    private boolean noAgentTookDialerCall(CallSession session) {
        return ringFirst != null && "OUTBOUND".equals(session.getDirection()) && session.getClientAnsweredAt() != null
                && session.getContactId() != null
                && ringFirst.findCurrentAttempt(session.getTenantId(), session.getContactId())
                .filter(leg -> leg.takeover() && leg.answeredAt() == null).isPresent();
    }

    private CallSession placeOutbound(UUID tenantId, String from, String to, UUID agentId, UUID contactId,
                                      String callId, Instant now) {
        CallSession session = CallSession.builder()
                .callId(callId)
                .tenantId(tenantId)
                .agentId(agentId)
                .from(from)
                .to(to)
                .status(CallSession.CallStatus.RINGING)
                .startedAt(now)
                .contactId(contactId)
                .direction("OUTBOUND")
                .build();

        sessions.put(callId, session);
        if (contactId != null) {
            contactIdToCallId.put(contactId, callId);
        }

        log.info("[MockTelephony] Połączenie wychodzące inicjowane: callId={}, contactId={}, from={}, to={}, tenant={}",
                callId, contactId, PhoneMasking.mask(from), PhoneMasking.mask(to), tenantId);

        // Outbound: publishOutbound zamiast publishIncoming, żeby frontend mógł odróżnić kierunek
        eventPublisher.publishOutbound(callId, contactId, tenantId, agentId, from, to);

        return session;
    }

    @Override
    public void answerCall(String callId, UUID agentId) {
        CallSession session = requireSession(callId);

        if (session.getStatus() == CallSession.CallStatus.ENDED) {
            throw new TelephonyException(callId, "Nie można odebrać zakończonego połączenia: " + callId);
        }
        if (session.getStatus() == CallSession.CallStatus.ACTIVE) {
            log.debug("[MockTelephony] Połączenie {} już odebrane, ignoruję answerCall", callId);
            return;
        }

        CallSession updated = session
                .withStatus(CallSession.CallStatus.ACTIVE)
                .withAnsweredAt(Instant.now())
                .withAgentId(agentId != null ? agentId : session.getAgentId());

        sessions.put(callId, updated);

        log.info("[MockTelephony] Połączenie odebrane: callId={}, tenant={}",
                callId, updated.getTenantId());

        // Jeśli noga konsultacyjna została odebrana – powiadom Agent1 o gotowości do bridge.
        if ("CONSULTATION".equals(session.getDirection()) && session.getContactId() != null) {
            final UUID cTenantId  = updated.getTenantId();
            final UUID cContactId = session.getContactId();
            final String cCallId  = callId;
            final String cFrom    = session.getFrom();
            final String cTo      = session.getTo();
            try {
                contactService.findContactEntity(cContactId, cTenantId)
                        .map(Contact::getAgentId)
                        .ifPresent(originatingAgentId -> {
                            log.info("[MockTelephony] Konsultacja odebrana – CALL_CONSULT_ANSWERED do inicjatora: agentId={}, callId={}",
                                     originatingAgentId, cCallId);
                            eventPublisher.publishConsultAnswered(
                                    cCallId, cTenantId, originatingAgentId, cContactId, cFrom, cTo);
                        });
            } catch (Exception e) {
                log.warn("[MockTelephony] Błąd wysyłania CALL_CONSULT_ANSWERED: callId={}, error={}", callId, e.getMessage());
            }
        }

        eventPublisher.publishAnswered(
                callId, updated.getTenantId(), updated.getAgentId(),
                updated.getFrom(), updated.getTo()
        );
    }

    @Override
    public void redirectCall(UUID tenantId, String callSid, String twiml) {
        CallSession session = requireSession(callSid);
        if (session.getStatus() == CallSession.CallStatus.ENDED || !tenantId.equals(session.getTenantId())) {
            throw new TelephonyException(callSid, "Nie można przekierować połączenia: " + callSid);
        }
        log.info("[MockTelephony] Przekierowanie połączenia (bez efektu audio): callId={}, tenant={}",
                callSid, tenantId);
    }

    @Override
    public boolean isCallLive(UUID tenantId, String callSid) {
        CallSession session = sessions.get(callSid);
        return session != null && tenantId.equals(session.getTenantId())
                && session.getStatus() != CallSession.CallStatus.ENDED;
    }

    @Override
    public boolean hasActiveConference(UUID tenantId, String conferenceName) {
        return false; // no audio, no conferences
    }

    @Override
    public void hangupCall(String callId) {
        CallSession session = requireSession(callId);

        // Idempotentne – zakończone połączenie nie rzuca
        if (session.getStatus() == CallSession.CallStatus.ENDED) {
            log.debug("[MockTelephony] Połączenie {} już zakończone, ignoruję hangupCall", callId);
            return;
        }

        Instant endedAt = Instant.now();
        CallSession updated = session
                .withStatus(CallSession.CallStatus.ENDED)
                .withEndedAt(endedAt);

        sessions.put(callId, updated);

        log.info("[MockTelephony] Połączenie zakończone: callId={}, contactId={}, tenant={}",
                callId, session.getContactId(), updated.getTenantId());

        // Usuń wpis z mapy odwrotnej – sesja zakończona, contactId nie będzie już używany
        if (session.getContactId() != null) {
            contactIdToCallId.remove(session.getContactId());
        }

        // Aktualizacja statusu kontaktu w DB – wymagane żeby agent mógł ustawić disposition
        // (ContactService.setDisposition blokuje kontakty ze statusem QUEUED/ACTIVE).
        // Nogi konsultacyjne (direction=CONSULTATION) pomijamy – mają ten sam contactId co
        // oryginalna sesja Agent1 i nie powinny zmieniać jego statusu na COMPLETED/ABANDONED.
        // Jeśli agent nigdy nie odebrał (answeredAt == null), status to ABANDONED – klient rozłączył się
        // zanim agent odpowiedział (softfon dzwonił, agent nie kliknął "Odbierz").
        if (session.getContactId() != null && !"CONSULTATION".equals(session.getDirection())) {
            // as in the Twilio adapter: an outbound call nobody answered is NOT_REACHED, not ABANDONED
            // an outbound call the customer answered was held, even if no web agent ever "answered" it (ring-first)
            String endStatus = session.getAnsweredAt() != null
                    || ("OUTBOUND".equals(session.getDirection()) && session.getClientAnsweredAt() != null) ? "COMPLETED"
                    : "OUTBOUND".equals(session.getDirection()) ? "NOT_REACHED" : "ABANDONED";
            if (noAgentTookDialerCall(session)) {
                releaseCampaignRecord(callId);
                endStatus = "ABANDONED";
            }
            contactService.updateContactStatusOnTelephonyEvent(
                    session.getContactId(), session.getTenantId(), endStatus, endedAt);
        }

        // BE-356: the call is over, so the agent leg of a MOBILE agent is ended (canceled while ringing, completed
        // once answered) - the same coordinator call the Twilio adapter makes when the customer hangs up
        if (ringFirst != null && session.getContactId() != null && !"CONSULTATION".equals(session.getDirection())) {
            try {
                ringFirst.onCustomerHangup(updated.getTenantId(), session.getContactId());
            } catch (RuntimeException e) {
                log.warn("[MockTelephony] Ring-first: błąd kończenia nogi po rozłączeniu: callId={}, error={}",
                        callId, e.getMessage());
            }
        }

        eventPublisher.publishHangup(
                callId, session.getContactId(), updated.getTenantId(), updated.getAgentId(),
                updated.getFrom(), updated.getTo(), "completed"
        );
    }

    @Override
    public void holdCall(String callId, boolean hold) {
        CallSession session = requireSession(callId);

        CallSession.CallStatus expectedStatus = hold
                ? CallSession.CallStatus.ACTIVE
                : CallSession.CallStatus.ON_HOLD;

        if (session.getStatus() != expectedStatus) {
            throw new TelephonyException(callId,
                    String.format("Nie można %s połączenia %s w stanie %s",
                            hold ? "wstrzymać" : "wznowić", callId, session.getStatus()));
        }

        CallSession.CallStatus newStatus = hold
                ? CallSession.CallStatus.ON_HOLD
                : CallSession.CallStatus.ACTIVE;

        sessions.put(callId, session.withStatus(newStatus));

        log.info("[MockTelephony] Hold: callId={}, hold={}, newStatus={}", callId, hold, newStatus);
    }

    @Override
    public void muteCall(String callId, boolean mute) {
        CallSession session = requireSession(callId);

        if (session.getStatus() != CallSession.CallStatus.ACTIVE
                && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
            throw new TelephonyException(callId,
                    "Nie można wyciszyć nieaktywnego połączenia: " + callId);
        }

        // Mock – stan mute nie jest przechowywany w CallSession (brak pola),
        // tylko logujemy operację
        log.info("[MockTelephony] Mute: callId={}, mute={}", callId, mute);
    }

    @Override
    public CallSession transferCall(String callId, String target, TransferType transferType) {
        CallSession session = requireSession(callId);

        if (session.getStatus() != CallSession.CallStatus.ACTIVE
                && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
            throw new TelephonyException(callId,
                    "Przekazanie możliwe tylko dla połączenia ACTIVE lub ON_HOLD. Aktualny status: "
                            + session.getStatus());
        }

        if (transferType == TransferType.BLIND) {
            // Blind transfer: od razu oznaczamy oryginalne połączenie jako TRANSFERRED
            CallSession transferred = session
                    .withStatus(CallSession.CallStatus.TRANSFERRED)
                    .withEndedAt(Instant.now());

            sessions.put(callId, transferred);

            log.info("[MockTelephony] Blind transfer: callId={}, target={}, tenant={}",
                    callId, target, session.getTenantId());

            eventPublisher.publishTransferred(
                    callId, session.getTenantId(), session.getAgentId(),
                    session.getFrom(), session.getTo(),
                    target, transferType.name()
            );

            return transferred;

        } else {
            // Attended transfer: tworzymy drugą nogę do target
            // Oryginalne połączenie przechodzimy na ON_HOLD
            sessions.put(callId, session.withStatus(CallSession.CallStatus.ON_HOLD));

            String secondLegCallId = generateCallId();
            Instant now = Instant.now();

            // Tworzy rekord contact dla drugiej nogi transferu (agent dzwoni do target → OUTBOUND)
            UUID secondLegContactId = persistMockContact(
                    session.getTenantId(), session.getAgentId(), session.getTo(), now, secondLegCallId, "OUTBOUND");

            CallSession secondLeg = CallSession.builder()
                    .callId(secondLegCallId)
                    .tenantId(session.getTenantId())
                    .agentId(session.getAgentId())
                    .from(session.getFrom())  // preserve customer's number through transfer chain
                    .to(target)
                    .status(CallSession.CallStatus.RINGING)
                    .startedAt(now)
                    // like the Twilio adapter: the consultation leg carries the ORIGINAL contact and direction
                    // CONSULTATION (bridgeCalls and CallAccessGuard rely on both)
                    .contactId(session.getContactId() != null ? session.getContactId() : secondLegContactId)
                    .direction("CONSULTATION")
                    .build();

            sessions.put(secondLegCallId, secondLeg);
            if (secondLegContactId != null) {
                contactIdToCallId.put(secondLegContactId, secondLegCallId);
            }

            log.info("[MockTelephony] Attended transfer – 2nd leg: callId={}, secondLegCallId={}, " +
                     "secondLegContactId={}, target={}",
                    callId, secondLegCallId, secondLegContactId, target);

            // Druga noga attended transfer to połączenie wychodzące – agent dzwoni do celu transferu
            eventPublisher.publishOutbound(
                    secondLegCallId, secondLegContactId, session.getTenantId(), session.getAgentId(),
                    secondLeg.getFrom(), target
            );

            return secondLeg;
        }
    }

    @Override
    public CallSession initiateTransfer(String callId, TransferRequest request) {
        request.validate();

        return switch (request.targetType()) {
            case PHONE -> transferCall(callId, request.phoneNumber(), request.transferType());

            case AGENT -> {
                CallSession session = requireSession(callId);
                if (session.getStatus() != CallSession.CallStatus.ACTIVE
                        && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
                    throw new TelephonyException(callId,
                            "Przekazanie możliwe tylko dla połączenia ACTIVE lub ON_HOLD. Aktualny status: "
                                    + session.getStatus());
                }

                if (request.transferType() == TransferType.BLIND) {
                    // Blind transfer do agenta – oznaczamy sesję TRANSFERRED i kończymy
                    CallSession transferred = session
                            .withStatus(CallSession.CallStatus.TRANSFERRED)
                            .withEndedAt(Instant.now());
                    sessions.put(callId, transferred);

                    log.info("[MockTelephony] Blind transfer do agenta: callId={}, targetAgentId={}, tenant={}",
                            callId, request.agentId(), session.getTenantId());

                    eventPublisher.publishTransferred(
                            callId, session.getTenantId(), session.getAgentId(),
                            session.getFrom(), session.getTo(),
                            request.agentId().toString(), TransferType.BLIND.name(),
                            Map.of(
                                    META_TRANSFER_TYPE,   "BLIND",
                                    META_TARGET_TYPE,     "AGENT",
                                    META_TARGET_AGENT_ID, request.agentId().toString()
                            )
                    );

                    // Sesja zakończona – usuń z mapy odwrotnej
                    if (session.getContactId() != null) {
                        contactIdToCallId.remove(session.getContactId());
                    }

                    yield transferred;

                } else {
                    // Attended transfer do agenta – oryginalna sesja na ON_HOLD, tworzymy drugą nogę
                    sessions.put(callId, session.withStatus(CallSession.CallStatus.ON_HOLD));

                    String secondLegCallId = generateCallId();
                    Instant now = Instant.now();

                    // Numer klienta: dla połączeń przychodzących to from (dzwoniący),
                    // zachowujemy go przez łańcuch transferu żeby Agent2 widział klienta.
                    String customerPhone = session.getFrom();

                    CallSession secondLeg = CallSession.builder()
                            .callId(secondLegCallId)
                            .tenantId(session.getTenantId())
                            .agentId(request.agentId())
                            .from(customerPhone)                    // preserve customer number
                            .to(request.agentId().toString())       // symboliczny "numer" agenta
                            .status(CallSession.CallStatus.RINGING)
                            .startedAt(now)
                            .contactId(session.getContactId())      // preserve original contact
                            .direction("CONSULTATION")              // prevents contact status overwrite
                            .build();

                    sessions.put(secondLegCallId, secondLeg);

                    log.info("[MockTelephony] Attended transfer do agenta – 2nd leg: callId={}, secondLegCallId={}, targetAgentId={}",
                            callId, secondLegCallId, request.agentId());

                    // CLI lookup – Agent2 powinien widzieć imię klienta, nie numer
                    CustomerCliResult customerInfo = cliLookupService
                            .lookupCustomer(customerPhone, session.getTenantId())
                            .orElse(null);

                    // Publikuj CALL_TRANSFER_CONSULT (zgodnie z zachowaniem Twilio) –
                    // Agent2 dostaje kontekst konsultacji (numer klienta, imię, originalContactId)
                    eventPublisher.publishTransferConsult(
                            secondLegCallId,
                            session.getTenantId(),
                            request.agentId(),                 // target Agent2
                            session.getAgentId(),              // originating Agent1
                            session.getContactId(),            // original contact
                            customerPhone,                     // customer's phone number
                            request.agentId().toString(),      // to
                            customerInfo
                    );

                    yield secondLeg;
                }
            }

            case QUEUE -> {
                // Specyfikacja: ATTENDED do kolejki odrzucone przez validate() – tu zawsze BLIND
                CallSession session = requireSession(callId);
                if (session.getStatus() != CallSession.CallStatus.ACTIVE
                        && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
                    throw new TelephonyException(callId,
                            "Przekazanie możliwe tylko dla połączenia ACTIVE lub ON_HOLD. Aktualny status: "
                                    + session.getStatus());
                }

                CallSession transferred = session
                        .withStatus(CallSession.CallStatus.TRANSFERRED)
                        .withEndedAt(Instant.now());
                sessions.put(callId, transferred);

                log.info("[MockTelephony] Blind transfer do kolejki: callId={}, targetQueueId={}, tenant={}",
                        callId, request.queueId(), session.getTenantId());

                eventPublisher.publishTransferred(
                        callId, session.getTenantId(), session.getAgentId(),
                        session.getFrom(), session.getTo(),
                        request.queueId().toString(), TransferType.BLIND.name(),
                        Map.of(
                                META_TRANSFER_TYPE,   "BLIND",
                                META_TARGET_TYPE,     "QUEUE",
                                META_TARGET_QUEUE_ID, request.queueId().toString()
                        )
                );

                // Sesja zakończona – usuń z mapy odwrotnej
                if (session.getContactId() != null) {
                    contactIdToCallId.remove(session.getContactId());
                }

                yield transferred;
            }
        };
    }

    @Override
    public void bridgeCalls(String callId1, String callId2, UUID newContactId) {
        CallSession session1 = requireSession(callId1);
        CallSession session2 = requireSession(callId2);

        // Obie sesje muszą być aktywne lub na hold
        validateBridgeable(session1);
        validateBridgeable(session2);

        // Po bridge: pierwsza sesja zakończona (przekazana), druga aktywna z nowym contactId
        CallSession transferred = session1
                .withStatus(CallSession.CallStatus.TRANSFERRED)
                .withEndedAt(Instant.now());

        String newConferenceName = "contact-" + newContactId;
        String customerCallSid = session1.getCustomerCallSid() != null
                ? session1.getCustomerCallSid()
                : session1.getCallId();  // fallback dla sesji bez customerCallSid
        CallSession active = session2
                .withStatus(CallSession.CallStatus.ACTIVE)
                .withContactId(newContactId)
                .withConferenceName(newConferenceName)
                .withDirection(null)
                .withCustomerCallSid(customerCallSid);

        sessions.put(callId1, transferred);
        sessions.put(callId2, active);

        log.info("[MockTelephony] Bridge: callId1={} (TRANSFERRED), callId2={} (ACTIVE), newContactId={}",
                callId1, callId2, newContactId);

        eventPublisher.publishTransferred(
                callId1, session1.getTenantId(), session1.getAgentId(),
                session1.getFrom(), session1.getTo(),
                session2.getTo(), TelephonyAdapter.TransferType.ATTENDED.name()
        );
    }

    @Override
    public CallSession getCallSession(String callId) {
        return requireSession(callId);
    }

    // =========================================================================
    // Metody pomocnicze dla dev (nie są częścią interfejsu)
    // =========================================================================

    /**
     * Symuluje przychodzące połączenie od zewnętrznego numeru.
     * Używane przez MockCallController (profil dev).
     *
     * @param tenantId  identyfikator tenanta
     * @param from      numer dzwoniącego
     * @param to        numer odbierającego (numer tenant)
     * @param agentId   agent któremu przydzielono połączenie (może być null)
     * @return sesja połączenia
     */
    public CallSession simulateIncomingCall(UUID tenantId, String from, String to, UUID agentId) {
        String callId = generateCallId();
        Instant now = Instant.now();

        // Tworzy rekord contact w DB – UUID z rekordu jest wysyłany do frontendu jako contactId,
        // żeby REST API (PATCH /api/contacts/{contactId}/disposition) działało poprawnie.
        // Dla przychodzącego: numer klienta to from, direction=INBOUND.
        UUID contactId = persistMockContact(tenantId, agentId, from, now, callId, "INBOUND");

        CallSession session = CallSession.builder()
                .callId(callId)
                .tenantId(tenantId)
                .agentId(agentId)
                .from(from)
                .to(to)
                .status(CallSession.CallStatus.RINGING)
                .startedAt(now)
                .contactId(contactId)
                .build();

        sessions.put(callId, session);
        if (contactId != null) {
            contactIdToCallId.put(contactId, callId);
        }

        log.info("[MockTelephony] Symulacja przychodzącego: callId={}, contactId={}, from={}, to={}",
                callId, contactId, PhoneMasking.mask(from), PhoneMasking.mask(to));

        eventPublisher.publishIncoming(callId, contactId, tenantId, agentId, from, to);

        return session;
    }

    /**
     * Tłumaczy contactId (UUID z DB) na wewnętrzny callId (mock-N).
     *
     * <p>Frontend przechowuje contactId jako identyfikator sesji (otrzymany w evencie
     * CALL_INCOMING) i odsyła go w żądaniach ANSWER/HANGUP/HOLD do endpointu symulacji.
     * Metoda pozwala kontrolerowi znormalizować identyfikator przed przekazaniem go
     * do metod adaptera, które wymagają callId.
     *
     * @param rawId wartość przesłana przez frontend – może być callId (mock-N)
     *              lub contactId (UUID z DB)
     * @return oryginalny callId (mock-N); zwraca rawId bez zmian gdy nie znaleziono
     *         mapowania (np. gdy rawId jest już callId lub jest nieznanym UUID)
     */
    public String resolveCallId(String rawId) {
        if (rawId == null) {
            return null;
        }
        // Sprawdź czy rawId to UUID – jeżeli tak, spróbuj zamienić na callId
        try {
            UUID contactId = UUID.fromString(rawId);
            String mapped = contactIdToCallId.get(contactId);
            if (mapped != null) {
                log.debug("[MockTelephony] Translacja contactId → callId: {} → {}", rawId, mapped);
                return mapped;
            }
        } catch (IllegalArgumentException ignored) {
            // rawId nie jest UUID – traktuj jako callId bezpośrednio
        }
        return rawId;
    }

    /**
     * Zwraca liczbę aktywnych sesji (dla testów i monitoringu).
     */
    public int getActiveSessionCount() {
        return (int) sessions.values().stream()
                .filter(s -> s.getStatus() != CallSession.CallStatus.ENDED
                        && s.getStatus() != CallSession.CallStatus.TRANSFERRED)
                .count();
    }

    // =========================================================================
    // Prywatne metody pomocnicze
    // =========================================================================

    private CallSession requireSession(String callId) {
        CallSession session = sessions.get(callId);
        if (session == null) {
            throw new TelephonyException(callId, "Sesja połączenia nie istnieje: " + callId);
        }
        return session;
    }

    private void validateBridgeable(CallSession session) {
        if (session.getStatus() != CallSession.CallStatus.ACTIVE
                && session.getStatus() != CallSession.CallStatus.ON_HOLD) {
            throw new TelephonyException(session.getCallId(),
                    "Sesja nie może być bridgowana w stanie: " + session.getStatus());
        }
    }

    private String generateCallId() {
        return "mock-" + callIdCounter.getAndIncrement();
    }

    /**
     * Tworzy rekord w tabeli {@code contact} dla symulowanego połączenia mock.
     *
     * <p>Dzięki temu frontend otrzymuje prawdziwy UUID z bazy zamiast "mock-N",
     * co pozwala na poprawne działanie REST API (np. {@code PATCH /api/contacts/{contactId}/disposition}).
     *
     * <p>Rekord jest tworzony ze statusem {@code QUEUED} (kontakt czeka na odbiór).
     * {@code sip_call_id} w {@code channelMetadata} przechowuje oryginalne "mock-N"
     * do celów diagnostycznych i mapowania sesji.
     *
     * <p>W przypadku błędu DB zwraca {@code null} – event jest publikowany bez contactId
     * (frontend dostanie callId jako fallback, co powoduje 422 przy setDisposition,
     * ale nie blokuje samego połączenia).
     *
     * @param tenantId      UUID tenanta
     * @param agentId       UUID agenta (może być null gdy brak przypisania)
     * @param customerPhone numer telefonu klienta: dla INBOUND to numer dzwoniącego (from),
     *                      dla OUTBOUND to numer docelowy (to)
     * @param now           czas zdarzenia
     * @param callId        surowy callId providera (np. "mock-N") – przechowywany w channelMetadata
     * @param direction     kierunek połączenia: {@code "INBOUND"} lub {@code "OUTBOUND"}
     * @return UUID nowo utworzonego rekordu contact lub null przy błędzie DB
     */
    private UUID persistMockContact(UUID tenantId, UUID agentId, String customerPhone,
                                    Instant now, String callId, String direction) {
        try {
            UUID contactId = UUID.randomUUID();

            // Lookup klienta po numerze telefonu – powiązanie kontaktu z profilem klienta
            UUID customerId = resolveCustomerId(customerPhone, tenantId);

            HashMap<String, Object> metadata = new HashMap<>();
            metadata.put("sip_call_id", callId);
            metadata.put("mock", true);

            Contact contact = Contact.builder()
                    .contactId(contactId)
                    .tenantId(tenantId)
                    .agentId(agentId)
                    .customerId(customerId)
                    .channel("PHONE")
                    .direction(direction)
                    .status("QUEUED")
                    .remoteAddress(customerPhone)
                    .queuedAt(now)
                    .startedAt(now)
                    .channelMetadata(metadata)
                    .build();

            contactService.insertContact(contact);

            log.debug("[MockTelephony] Rekord contact utworzony: contactId={}, customerId={}, direction={}, callId={}, tenant={}",
                    contactId, customerId, direction, callId, tenantId);

            // Inwalidacja cache CLI lookup – nowy kontakt musi być widoczny przy następnym lookup
            try {
                cliLookupService.invalidateCacheForPhone(customerPhone);
            } catch (Exception cacheEx) {
                log.warn("[MockTelephony] Błąd inwalidacji cache CLI dla phone={}: {}",
                        PhoneMasking.mask(customerPhone), cacheEx.getMessage());
            }

            return contactId;

        } catch (Exception e) {
            log.error("[MockTelephony] Błąd tworzenia rekordu contact dla callId={}: {}. " +
                      "Frontend otrzyma callId zamiast UUID – setDisposition zwróci 422.",
                    callId, e.getMessage(), e);
            return null;
        }
    }

    /**
     * Wyszukuje UUID klienta na podstawie numeru telefonu dzwoniącego.
     *
     * <p>Używany w {@link #persistMockContact} do powiązania nowego rekordu contact
     * z profilem klienta – bez tego kontakty mock nie pojawiają się w historii klienta.
     *
     * <p>Defensywny: w razie błędu (np. brak TenantContext przy lookup, timeout DB)
     * zwraca {@code null} zamiast rzucać wyjątek – połączenie nie może zostać zablokowane
     * przez nieudane wyszukanie klienta.
     *
     * @param phoneNumber numer dzwoniącego (CLI)
     * @param tenantId    UUID tenanta
     * @return UUID klienta lub null gdy nie znaleziono / błąd lookup
     */
    private UUID resolveCustomerId(String phoneNumber, UUID tenantId) {
        if (phoneNumber == null || phoneNumber.isBlank()) {
            log.debug("[MockTelephony] Pominięto lookup klienta – pusty numer telefonu");
            return null;
        }
        try {
            return customerService.findByPhoneNumber(phoneNumber, tenantId)
                    .map(Customer::getCustomerId)
                    .orElseGet(() -> {
                        log.debug("[MockTelephony] Klient nie znaleziony dla phone={}, tenant={} – customerId=null",
                                PhoneMasking.mask(phoneNumber), tenantId);
                        return null;
                    });
        } catch (Exception e) {
            log.debug("[MockTelephony] Błąd lookup klienta dla phone={}, tenant={}: {} – kontynuuję bez customerId",
                    PhoneMasking.mask(phoneNumber), tenantId, e.getMessage());
            return null;
        }
    }
}
