package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.routing.ReleaseExclusionStore;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.MockTelephonyAdapter;
import com.contactcenter.domain.telephony.MockTelephonyAdapter.MockAgentLeg;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.CallbackResult;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.Decision;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.ReconcileResult;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AgentStatusReason;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.support.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * BE-357: what becomes of the contact and the agent when the phone does not take the call, the tenant's ring time, the
 * reconciliation of a leg whose callbacks never settled it, and the answered-vs-timeout race. The real coordinator on
 * the {@link MockTelephonyAdapter}; DND, a force-stopped app and a phone without network are modelled by the provider
 * outcomes they produce (see {@link Phones}).
 */
@DisplayName("Ring-first: brak odpowiedzi, odrzucenie, rekoncyliacja (BE-357)")
class RingFirstNoAnswerFlowTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID AGENT = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final String CUSTOMER_NUMBER = "+15550100123";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-28T10:00:00Z"));
    private final InMemoryAgentLegStore store = new InMemoryAgentLegStore();
    private final ContactService contactService = mock(ContactService.class);
    private final UserService userService = mock(UserService.class);
    private final AgentVoiceAddressResolver resolver = mock(AgentVoiceAddressResolver.class);
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final ReleaseExclusionStore exclusions = mock(ReleaseExclusionStore.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RingFirstProperties properties = new RingFirstProperties();

    private MockTelephonyAdapter adapter;
    private RingFirstServiceImpl service;
    private UUID contactId;

    @BeforeEach
    void setUp() {
        adapter = new MockTelephonyAdapter(mock(TelephonyEventPublisher.class), contactService,
                mock(CustomerService.class), mock(CliLookupService.class));
        when(devices.mobileRingTimeoutSeconds(TENANT)).thenReturn(30);
        service = new RingFirstServiceImpl(store, adapter, resolver, devices, mock(AgentVoiceEndpointService.class),
                mock(TenantStatusGate.class), contactService, userService, mock(ApplicationEventPublisher.class),
                properties, exclusions, new RingFirstMetrics(meters), clock);
        service.setAnswerClaims(mock(com.contactcenter.domain.telephony.AgentAnswerClaims.class));
        adapter.setRingFirstService(service);
        CallSession call = adapter.simulateIncomingCall(TENANT, CUSTOMER_NUMBER, "+15550100999", null);
        contactId = call.getContactId();
        when(resolver.resolve(TENANT, AGENT)).thenReturn(Optional.of(
                new AgentVoiceAddress(AGENT, VoiceEndpoint.MOBILE, "agent_0123456789abcdef0123456789abcdef_89abcdef")));
        when(contactService.returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT)).thenReturn(true);
        when(userService.markBreakAfterUnansweredCall(any(), any(), any())).thenReturn(true);
        when(contactService.isAssignedToAgent(contactId, TENANT, AGENT)).thenReturn(true);
    }

    private Decision assign() {
        return service.onContactAssigned(TENANT, contactId, AGENT, "PHONE", "Sprzedaż", CUSTOMER_NUMBER);
    }

    private MockAgentLeg leg() {
        List<MockAgentLeg> legs = adapter.startedAgentLegs();
        assertThat(legs).hasSize(1);
        return legs.get(0);
    }

    private CallbackResult callback(String status, long seq, Integer sip) {
        return adapter.simulateAgentLegStatus(leg().legSid(), status, seq, sip);
    }

    private AgentLeg attempt() {
        return service.findCurrentAttempt(TENANT, contactId).orElseThrow();
    }

    private void expectRequeuedAndBreak(AgentStatusReason reason) {
        verify(contactService).returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT);
        verify(userService).markBreakAfterUnansweredCall(AGENT, TENANT, reason);
        assertThat(attempt().dispositionStage()).isEqualTo(2);
    }

    // =========================================================================

    @Nested
    @DisplayName("co dzieje sie z kontaktem i agentem po nieodebraniu")
    class Dispositions {

        @Test
        @DisplayName("no-answer po ringing: kontakt do QUEUED dla innego agenta, agent BREAK / NO_ANSWER")
        void noAnswerAfterRinging() {
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);

            expectRequeuedAndBreak(AgentStatusReason.NO_ANSWER);
            verify(contactService, never()).assignAgent(any(), any(), any());
        }

        @Test
        @DisplayName("busy 600 (odrzucone na telefonie): BREAK / REJECTED")
        void rejected() {
            assign();
            callback("ringing", 1, null);
            callback("busy", 2, 600);

            expectRequeuedAndBreak(AgentStatusReason.REJECTED);
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource(delimiter = '|', value = {
                // a phone that never got the invitation: force-stopped app / switched off / no network (no "ringing")
                "app wymuszone zatrzymanie, brak ringing | no-answer | 487 | false",
                "brak rejestracji (SIP 480)              | no-answer | 480 | false",
                "blad dostawcy (failed)                  | failed    |     | false"
        })
        @DisplayName("telefon nieosiagalny: BREAK / UNREACHABLE")
        void unreachable(String ignored, String status, Integer sip, boolean ringed) {
            assign();
            callback("initiated", 0, null);

            callback(status.trim(), 1, sip);

            expectRequeuedAndBreak(AgentStatusReason.UNREACHABLE);
        }

        @Test
        @DisplayName("nie przeszkadzac (DND): Twilio zglasza ringing, nikt nie odbiera - jak brak odpowiedzi (NO_ANSWER), nie petla")
        void doNotDisturbEndsAsNoAnswer() {
            assign();
            callback("ringing", 1, null); // reported although the phone stays silent
            callback("no-answer", 2, 487);

            expectRequeuedAndBreak(AgentStatusReason.NO_ANSWER);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.NO_ANSWER);
        }

        @Test
        @DisplayName("klient rozlaczyl sie (CANCELED), odebranie i zakonczenie (COMPLETED): bez zwrotu i bez BREAK")
        void noBreakForCancelOrCompleted() {
            assign();
            callback("ringing", 1, null);
            service.onCustomerHangup(TENANT, contactId);
            callback("canceled", 2, 487);

            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("kontakt juz nie jest ASSIGNED do agenta: BREAK byl pierwszy (CAS z AVAILABLE), zwrot pominiety, etap 2")
        void contactNotOursStillClosesTheAttempt() {
            when(contactService.returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT)).thenReturn(false);
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);

            verify(userService).markBreakAfterUnansweredCall(AGENT, TENANT, AgentStatusReason.NO_ANSWER);
            assertThat(attempt().dispositionStage()).isEqualTo(2);
        }

        @Test
        @DisplayName("agent nie jest juz AVAILABLE (reczny BREAK/OFFLINE): serwis nie nadpisuje, proba zamknieta")
        void agentChangedMeanwhile() {
            when(userService.markBreakAfterUnansweredCall(AGENT, TENANT, AgentStatusReason.NO_ANSWER)).thenReturn(false);
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);

            verify(userService).markBreakAfterUnansweredCall(AGENT, TENANT, AgentStatusReason.NO_ANSWER);
            assertThat(attempt().dispositionStage()).isEqualTo(2);
        }

        @Test
        @DisplayName("powtorzony / spozniony callback nie powtarza zwrotu ani BREAK (idempotencja)")
        void repeatedCallbackDoesNothingTwice() {
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);

            assertThat(callback("no-answer", 2, 487)).isEqualTo(CallbackResult.IGNORED);
            assertThat(callback("no-answer", 9, 487)).isEqualTo(CallbackResult.IGNORED);

            verify(contactService, times(1)).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verify(userService, times(1)).markBreakAfterUnansweredCall(any(), any(), any());
        }

        @Test
        @DisplayName("M2: blad kroku BREAK (krok 1): kontakt nietkniety (nadal ASSIGNED), rekoncyliacja konczy BREAK i zwrot")
        void failedBreakIsResumedByReconciliation() {
            when(userService.markBreakAfterUnansweredCall(any(), any(), any()))
                    .thenThrow(new IllegalStateException("db down")).thenReturn(true);
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);
            assertThat(attempt().dispositionStage()).isZero();
            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());

            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.SETTLED);

            assertThat(attempt().dispositionStage()).isEqualTo(2);
            verify(contactService, times(1)).returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT);
            verify(userService, times(2)).markBreakAfterUnansweredCall(AGENT, TENANT, AgentStatusReason.NO_ANSWER);
        }

        @Test
        @DisplayName("M2: blad ZWROTU po udanym BREAK: agent juz w BREAK z powodem, kontakt zostaje ASSIGNED i trafia do QUEUED przy wznowieniu")
        void failureBetweenTheStepsStillEndsInBreakAndQueued() {
            when(contactService.returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT))
                    .thenThrow(new IllegalStateException("db down")).thenReturn(true);
            assign();
            callback("busy", 1, 600);

            // between the steps: the agent is on BREAK with the reason, the contact was NOT requeued yet
            verify(userService, times(1)).markBreakAfterUnansweredCall(AGENT, TENANT, AgentStatusReason.REJECTED);
            assertThat(attempt().dispositionStage()).isEqualTo(1);

            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.SETTLED);

            verify(contactService, times(2)).returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT);
            verify(userService, times(1)).markBreakAfterUnansweredCall(any(), any(), any()); // not repeated
            assertThat(attempt().dispositionStage()).isEqualTo(2);
        }

        @Test
        @DisplayName("S1: kontakt nie jest juz ASSIGNED do agenta (reczna zmiana / zamkniety), brak endRequested: BEZ BREAK")
        void contactNoLongerAssignedMeansNoBreak() {
            when(contactService.isAssignedToAgent(contactId, TENANT, AGENT)).thenReturn(false);
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);

            assertThat(attempt().endRequested()).isFalse();
            verify(userService, never()).markBreakAfterUnansweredCall(any(), any(), any());
            verify(contactService).returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT);
            assertThat(attempt().dispositionStage()).isEqualTo(2);
        }

        @Test
        @DisplayName("S1: blad odczytu przydzialu przed BREAK: zachowanie jak dotad (BREAK wykonany), M2 nienaruszone")
        void failingAssignmentReadKeepsTheBreak() {
            when(contactService.isAssignedToAgent(contactId, TENANT, AGENT))
                    .thenThrow(new IllegalStateException("db down"));
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);

            expectRequeuedAndBreak(AgentStatusReason.NO_ANSWER);
        }

        @Test
        @DisplayName("S-1: klient rozlaczyl sie w oknie timeoutu (endRequested) a dostawca zglosil no-answer: bez BREAK i bez zwrotu")
        void customerHangupDuringTimeoutNeverBreaksTheAgent() {
            assign();
            callback("ringing", 1, null);
            service.onCustomerHangup(TENANT, contactId);
            callback("no-answer", 2, 487);

            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.NO_ANSWER);
            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verifyNoInteractions(userService);
            assertThat(attempt().dispositionStage()).isEqualTo(2);
        }

        @Test
        @DisplayName("S-2 (znane ograniczenie): ringing po no-answer jest ignorowany, wiec powod to UNREACHABLE, nie NO_ANSWER")
        void lateRingingAfterNoAnswerGivesUnreachable() {
            assign();
            callback("no-answer", 2, 487);
            assertThat(callback("ringing", 1, null)).isEqualTo(CallbackResult.IGNORED);

            expectRequeuedAndBreak(AgentStatusReason.UNREACHABLE);
        }

        @Test
        @DisplayName("M1: no-answer / busy / failed na nodze juz ODEBRANEJ sa ignorowane: zadnego zwrotu ani BREAK, rozmowa trwa")
        void nonAnswerTerminalOnAnsweredLegIsIgnored() {
            assign();
            callback("ringing", 1, null);
            callback("in-progress", 2, null);

            assertThat(callback("no-answer", 3, 487)).isEqualTo(CallbackResult.IGNORED);
            assertThat(callback("busy", 4, 600)).isEqualTo(CallbackResult.IGNORED);
            assertThat(callback("failed", 5, null)).isEqualTo(CallbackResult.IGNORED);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ANSWERED);
            assertThat(attempt().outcome()).isNull();
            verify(contactService, times(1)).assignAgent(contactId, TENANT, AGENT);
            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verify(userService, never()).markBreakAfterUnansweredCall(any(), any(), any());
            // the real end of the conversation still ends the leg normally
            callback("completed", 6, 200);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.COMPLETED);
        }

        @Test
        @DisplayName("odmowa utworzenia nogi (NOT_CREATED): tylko wykluczenie agenta, bez zwrotu i bez BREAK")
        void notCreatedOnlyExcludes() {
            adapter.failNextAgentLegCreate(new AgentLegException.NotCreated("21211", null));
            assertThat(assign()).isEqualTo(Decision.NOT_CREATED);

            verify(exclusions).excludeForRingFirst(TENANT, contactId, AGENT);
            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verifyNoInteractions(userService);
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("czas dzwonienia tenanta i tarcza monitora")
    class TenantRingTimeout {

        @Test
        @DisplayName("noga dostaje czas dzwonienia tenanta, a tarcza = czas tenanta + margines (konfigurowalny)")
        void tenantValueDrivesTheLegAndTheShield() {
            when(devices.mobileRingTimeoutSeconds(TENANT)).thenReturn(45);
            properties.setMonitorSkipGrace(Duration.ofSeconds(20));
            assign();

            assertThat(leg().request().ringTimeoutSeconds()).isEqualTo(45);
            assertThat(attempt().ringTimeoutSeconds()).isEqualTo(45);
            clock.advance(Duration.ofSeconds(64));
            assertThat(service.isLegInFlight(TENANT, contactId)).isTrue();
            clock.advance(Duration.ofSeconds(2));
            assertThat(service.isLegInFlight(TENANT, contactId)).isFalse();
        }

        @Test
        @DisplayName("zmiana ustawienia tenanta w trakcie nie rusza juz utworzonej proby")
        void changeDoesNotAffectRunningAttempt() {
            when(devices.mobileRingTimeoutSeconds(TENANT)).thenReturn(10);
            assign();
            when(devices.mobileRingTimeoutSeconds(TENANT)).thenReturn(60);

            clock.advance(Duration.ofSeconds(10 + 15 + 1));
            assertThat(service.isLegInFlight(TENANT, contactId)).isFalse();
        }

        @Test
        @DisplayName("blad odczytu ustawienia tenanta nie zatrzymuje dzwonienia: uzyty domyslny czas")
        void unreadableSettingFallsBack() {
            when(devices.mobileRingTimeoutSeconds(TENANT)).thenThrow(new IllegalStateException("db"));

            assertThat(assign()).isEqualTo(Decision.DIALING);
            assertThat(leg().request().ringTimeoutSeconds()).isEqualTo(properties.getRingTimeoutSeconds());
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("rekoncyliacja po wygasnieciu tarczy monitora")
    class Reconciliation {

        private void shieldExpires() {
            clock.advance(Duration.ofSeconds(30 + 15 + 1));
            assertThat(service.isLegInFlight(TENANT, contactId)).isFalse();
        }

        @Test
        @DisplayName("dostawca: in-progress (callback zgubiony) - sciezka odebrania, agent BUSY, bez zwrotu kontaktu")
        void answeredAtProvider() {
            assign();
            callback("ringing", 1, null);
            adapter.setAgentLegProviderStatus(leg().legSid(), "in-progress");
            shieldExpires();

            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.SETTLED);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ANSWERED);
            verify(contactService).assignAgent(contactId, TENANT, AGENT);
            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
        }

        @Test
        @DisplayName("dostawca: no-answer (callback zgubiony) - ten sam skutek co callback: zwrot + BREAK")
        void endedAtProvider() {
            assign();
            callback("ringing", 1, null);
            adapter.setAgentLegProviderStatus(leg().legSid(), "no-answer");
            shieldExpires();

            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.SETTLED);

            expectRequeuedAndBreak(AgentStatusReason.NO_ANSWER);
        }

        @Test
        @DisplayName("dostawca: completed bez znanego odebrania - uznane za odebrane (SIP 200), bez zwrotu kontaktu")
        void completedAtProviderMeansAnswered() {
            assign();
            callback("ringing", 1, null);
            adapter.setAgentLegProviderStatus(leg().legSid(), "completed");
            shieldExpires();

            service.reconcileExpiredLeg(TENANT, contactId);

            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.COMPLETED);
            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
        }

        @Test
        @DisplayName("dostawca nie zna nogi (404): LOST - kontakt do kolejki z wykluczeniem, agent BEZ BREAK")
        void unknownAtProvider() {
            assign();
            adapter.forgetAgentLegAtProvider(leg().legSid());
            shieldExpires();

            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.SETTLED);

            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.LOST);
            verify(contactService).returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT);
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("noga nadal dzwoni u dostawcy po czasie: anulowana (CANCEL) i zamknieta jako brak odpowiedzi")
        void stillRingingIsCancelled() {
            assign();
            callback("ringing", 1, null);
            shieldExpires(); // the mock provider still reports "ringing"

            service.reconcileExpiredLeg(TENANT, contactId);

            assertThat(adapter.agentLegEndRequests()).singleElement()
                    .satisfies(r -> assertThat(r.mode()).isEqualTo(AgentLegEndMode.CANCEL));
            expectRequeuedAndBreak(AgentStatusReason.NO_ANSWER);
        }

        @Test
        @DisplayName("nieznany SID (utworzenie bez odpowiedzi, zero callbackow): LOST bez zapytania dostawcy")
        void neverBoundLeg() {
            adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("timeout", null));
            assign();
            shieldExpires();

            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.SETTLED);

            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.LOST);
            verify(contactService).returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT);
        }

        @Test
        @DisplayName("dostawca niedostepny: RETRY_LATER do limitu prob, potem NOTHING_TO_DO (monitor zwalnia kontakt)")
        void providerUnreachableIsBounded() {
            assign();
            shieldExpires();
            properties.setReconcileMaxAttempts(3);

            adapter.failNextAgentLegFetch(new IllegalStateException("timeout"));
            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.RETRY_LATER);
            adapter.failNextAgentLegFetch(new IllegalStateException("timeout"));
            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.RETRY_LATER);
            adapter.failNextAgentLegFetch(new IllegalStateException("timeout"));
            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.NOTHING_TO_DO);

            assertThat(attempt().status()).as("not decided on a guess").isNotEqualTo(AgentLegStatus.ENDED);
            verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
        }

        @Test
        @DisplayName("ANSWERED + assignPending (blad infrastruktury): rekoncyliacja ponawia przydzial")
        void pendingAssignmentIsRetried() {
            when(contactService.assignAgent(contactId, TENANT, AGENT))
                    .thenThrow(new IllegalStateException("db down")).thenReturn(null);
            assign();
            callback("ringing", 1, null);
            callback("in-progress", 2, null);
            assertThat(attempt().assignPending()).isTrue();
            shieldExpires();

            assertThat(service.reconcileExpiredLeg(TENANT, contactId)).isEqualTo(ReconcileResult.SETTLED);

            assertThat(attempt().assignPending()).isFalse();
            verify(contactService, times(2)).assignAgent(contactId, TENANT, AGENT);
        }

        @Test
        @DisplayName("M1 (deterministycznie): odebranie przychodzi PO pobraniu 'no-answer' z dostawcy, przed zapisem: odebrane wygrywa, zero zwrotu")
        void answerBetweenFetchAndApplyWins() {
            ReconFixture f = new ReconFixture();
            f.adapter.setAgentLegProviderStatus(f.legSid, "no-answer");
            f.adapter.afterFetch = sid -> f.adapter.simulateAgentLegStatus(sid, "in-progress", 2L, null);
            f.clock.advance(Duration.ofSeconds(30 + 15 + 1));

            f.service.reconcileExpiredLeg(TENANT, f.contactId);

            assertThat(f.service.findCurrentAttempt(TENANT, f.contactId).orElseThrow().status())
                    .isEqualTo(AgentLegStatus.ANSWERED);
            verify(f.contacts).assignAgent(f.contactId, TENANT, AGENT);
            verify(f.contacts, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verify(f.users, never()).markBreakAfterUnansweredCall(any(), any(), any());
        }

        @Test
        @DisplayName("M1 (deterministycznie, odwrotnie): no-answer zapisany pierwszy - pozniejszy in-progress jest ignorowany")
        void timeoutAppliedFirstLateAnswerIgnored() {
            ReconFixture f = new ReconFixture();
            f.adapter.setAgentLegProviderStatus(f.legSid, "no-answer");
            f.clock.advance(Duration.ofSeconds(30 + 15 + 1));

            f.service.reconcileExpiredLeg(TENANT, f.contactId);
            assertThat(f.adapter.simulateAgentLegStatus(f.legSid, "in-progress", 2L, null))
                    .isEqualTo(CallbackResult.IGNORED);

            verify(f.contacts).returnUnansweredPhoneContactToQueue(f.contactId, TENANT, AGENT);
            verify(f.contacts, never()).assignAgent(any(), any(), any());
        }

        @Test
        @DisplayName("S-3: dostawca raportuje ringing, agent odbiera w trakcie anulowania: sciezka odebrania, kontakt NIE wraca do kolejki")
        void answeredWhileCancellingIsNeverRequeued() {
            ReconFixture f = new ReconFixture(); // provider status stays "ringing" for the first fetch
            f.adapter.afterFetch = sid -> f.adapter.setAgentLegProviderStatus(sid, "in-progress");
            f.clock.advance(Duration.ofSeconds(30 + 15 + 1));

            assertThat(f.service.reconcileExpiredLeg(TENANT, f.contactId)).isEqualTo(ReconcileResult.SETTLED);

            assertThat(f.service.findCurrentAttempt(TENANT, f.contactId).orElseThrow().status())
                    .isEqualTo(AgentLegStatus.ANSWERED);
            verify(f.contacts).assignAgent(f.contactId, TENANT, AGENT);
            verify(f.contacts, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verify(f.users, never()).markBreakAfterUnansweredCall(any(), any(), any());
        }

        @Test
        @DisplayName("S-3: rownolegly 'canceled' od klienta w trakcie rekoncyliacji: wynik CANCELED, bez zwrotu i BREAK")
        void concurrentCustomerCancelWins() {
            ReconFixture f = new ReconFixture();
            f.adapter.afterFetch = sid -> {
                f.service.onCustomerHangup(TENANT, f.contactId);
                f.adapter.simulateAgentLegStatus(sid, "canceled", 2L, 487);
            };
            f.clock.advance(Duration.ofSeconds(30 + 15 + 1));

            f.service.reconcileExpiredLeg(TENANT, f.contactId);

            AgentLeg end = f.service.findCurrentAttempt(TENANT, f.contactId).orElseThrow();
            assertThat(end.outcome()).isEqualTo(AgentLegOutcome.CANCELED);
            verify(f.contacts, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            verify(f.users, never()).markBreakAfterUnansweredCall(any(), any(), any());
        }

        @Test
        @DisplayName("brak proby albo proba innego tenanta: NOTHING_TO_DO")
        void nothingToReconcile() {
            assertThat(service.reconcileExpiredLeg(TENANT, UUID.randomUUID())).isEqualTo(ReconcileResult.NOTHING_TO_DO);
            assign();
            assertThat(service.reconcileExpiredLeg(UUID.randomUUID(), contactId))
                    .isEqualTo(ReconcileResult.NOTHING_TO_DO);
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.DIALING);
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("wyscig: odebranie vs timeout konczy sie jednym spojnym stanem")
    class Race {

        @Test
        @DisplayName("in-progress i rekoncyliacja (dostawca: no-answer) rownolegle, 200 powtorzen: zawsze albo odebrane, albo zwrot")
        void answerVersusTimeoutEndsInOneState() throws Exception {
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                int answered = 0;
                int timedOut = 0;
                for (int i = 0; i < 200; i++) {
                    RaceFixture f = new RaceFixture();
                    CountDownLatch go = new CountDownLatch(1);
                    var a = pool.submit(() -> {
                        go.await();
                        return f.adapter.simulateAgentLegStatus(f.legSid, "in-progress", 2L, null);
                    });
                    var b = pool.submit(() -> {
                        go.await();
                        return f.service.reconcileExpiredLeg(TENANT, f.contactId);
                    });
                    go.countDown();
                    a.get(10, TimeUnit.SECONDS);
                    b.get(10, TimeUnit.SECONDS);

                    AgentLeg end = f.service.findCurrentAttempt(TENANT, f.contactId).orElseThrow();
                    boolean assigned = f.assignCalls() > 0;
                    boolean requeued = f.requeueCalls() > 0;
                    assertThat(assigned ^ requeued).as("exactly one consistent outcome, iteration %d: %s", i, end)
                            .isTrue();
                    if (assigned) {
                        answered++;
                        assertThat(end.status()).isEqualTo(AgentLegStatus.ANSWERED);
                        assertThat(f.breakCalls()).isZero();
                    } else {
                        timedOut++;
                        assertThat(end.status()).isEqualTo(AgentLegStatus.ENDED);
                        assertThat(end.outcome()).isEqualTo(AgentLegOutcome.NO_ANSWER);
                        assertThat(f.assignCalls()).isZero();
                    }
                }
                assertThat(answered + timedOut).isEqualTo(200);
            } finally {
                pool.shutdownNow();
            }
        }

        /** An isolated coordinator + adapter + leg whose callbacks were "lost" (the provider says no-answer). */
        private final class RaceFixture {
            final ContactService contacts = mock(ContactService.class);
            final UserService users = mock(UserService.class);
            final MockTelephonyAdapter adapter;
            final RingFirstServiceImpl service;
            final UUID contactId;
            final String legSid;

            RaceFixture() {
                MutableClock localClock = new MutableClock(Instant.parse("2026-12-28T10:00:00Z"));
                adapter = new MockTelephonyAdapter(mock(TelephonyEventPublisher.class), contacts,
                        mock(CustomerService.class), mock(CliLookupService.class));
                MobileDeviceService dev = mock(MobileDeviceService.class);
                when(dev.mobileRingTimeoutSeconds(TENANT)).thenReturn(30);
                service = new RingFirstServiceImpl(new InMemoryAgentLegStore(), adapter, resolver, dev,
                        mock(AgentVoiceEndpointService.class), mock(TenantStatusGate.class), contacts, users,
                        mock(ApplicationEventPublisher.class), new RingFirstProperties(), exclusions,
                        new RingFirstMetrics(new SimpleMeterRegistry()), localClock);
                service.setAnswerClaims(mock(com.contactcenter.domain.telephony.AgentAnswerClaims.class));
                adapter.setRingFirstService(service);
                CallSession call = adapter.simulateIncomingCall(TENANT, CUSTOMER_NUMBER, "+15550100999", null);
                contactId = call.getContactId();
                when(contacts.returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT)).thenReturn(true);
                when(users.markBreakAfterUnansweredCall(any(), any(), any())).thenReturn(true);
                when(contacts.isAssignedToAgent(contactId, TENANT, AGENT)).thenReturn(true);
                service.onContactAssigned(TENANT, contactId, AGENT, "PHONE", "Q", CUSTOMER_NUMBER);
                legSid = adapter.startedAgentLegs().get(0).legSid();
                adapter.simulateAgentLegStatus(legSid, "ringing", 1L, null);
                adapter.setAgentLegProviderStatus(legSid, "no-answer");
            }

            int assignCalls() {
                return org.mockito.Mockito.mockingDetails(contacts).getInvocations().stream()
                        .filter(i -> i.getMethod().getName().equals("assignAgent")).toList().size();
            }

            int requeueCalls() {
                return org.mockito.Mockito.mockingDetails(contacts).getInvocations().stream()
                        .filter(i -> i.getMethod().getName().equals("returnUnansweredPhoneContactToQueue")).toList()
                        .size();
            }

            int breakCalls() {
                return org.mockito.Mockito.mockingDetails(users).getInvocations().stream()
                        .filter(i -> i.getMethod().getName().equals("markBreakAfterUnansweredCall")).toList().size();
            }
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("metryki bez danych osobowych")
    class Metrics {

        @Test
        @DisplayName("czas do ringing i licznik nieodebranych wg wyniku; tagi tylko z ograniczonych enumow")
        void timerAndCounter() {
            assign();
            clock.advance(Duration.ofMillis(1500));
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);

            var timer = meters.find(RingFirstMetrics.TIME_TO_RINGING).timer();
            assertThat(timer).isNotNull();
            assertThat(timer.count()).isEqualTo(1);
            assertThat(timer.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(1500.0);
            var counter = meters.find(RingFirstMetrics.LEGS_UNANSWERED).tag("outcome", "NO_ANSWER")
                    .tag("ringed", "true").counter();
            assertThat(counter).isNotNull();
            assertThat(counter.count()).isEqualTo(1.0);
            meters.getMeters().forEach(m -> m.getId().getTags().forEach(t ->
                    assertThat(t.getValue()).as("no ids / numbers in tags").doesNotContain(TENANT.toString())
                            .doesNotContain(contactId.toString()).doesNotContain(AGENT.toString())
                            .doesNotContain(CUSTOMER_NUMBER)));
        }

        @Test
        @DisplayName("cancel klienta nie jest liczone jako nieodebrane")
        void canceledIsNotCounted() {
            assign();
            callback("ringing", 1, null);
            service.onCustomerHangup(TENANT, contactId);
            callback("canceled", 2, 487);

            assertThat(meters.find(RingFirstMetrics.LEGS_UNANSWERED).counter()).isNull();
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("scenariusze z ticketu (DND, wymuszone zatrzymanie, brak sieci) przez adapter mock")
    class Phones {

        @Test
        @DisplayName("nikt z nich nie tworzy petli: kontakt idzie do kolejki z wykluczeniem agenta, agent BREAK, proba zamknieta")
        void allEndWithTheSameEffect() {
            // DND: ringing + no-answer 487 -> NO_ANSWER; force-stop / no network: no ringing, no-answer 487 -> UNREACHABLE
            assign();
            callback("no-answer", 1, 487);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
            verify(contactService).returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT);
            verify(userService).markBreakAfterUnansweredCall(AGENT, TENANT, AgentStatusReason.UNREACHABLE);
            assertThat(service.isLegInFlight(TENANT, contactId)).isFalse();
        }
    }

    /** The mock adapter with a one-shot hook that runs right AFTER a provider fetch (a deterministic interleaving). */
    private static final class HookedAdapter extends MockTelephonyAdapter {
        volatile java.util.function.Consumer<String> afterFetch;

        HookedAdapter(ContactService contacts) {
            super(mock(TelephonyEventPublisher.class), contacts, mock(CustomerService.class),
                    mock(CliLookupService.class));
        }

        @Override
        public java.util.Optional<com.contactcenter.domain.telephony.ringfirst.AgentLegSnapshot> fetchAgentLeg(
                UUID tenantId, String legSid) {
            var result = super.fetchAgentLeg(tenantId, legSid);
            java.util.function.Consumer<String> hook = afterFetch;
            if (hook != null) {
                afterFetch = null;
                hook.accept(legSid);
            }
            return result;
        }
    }

    /** A ringing leg on its own coordinator with a {@link HookedAdapter}. */
    private final class ReconFixture {
        final ContactService contacts = mock(ContactService.class);
        final UserService users = mock(UserService.class);
        final HookedAdapter adapter = new HookedAdapter(contacts);
        final MutableClock clock = new MutableClock(Instant.parse("2026-12-28T10:00:00Z"));
        final RingFirstServiceImpl service;
        final UUID contactId;
        final String legSid;

        ReconFixture() {
            MobileDeviceService dev = mock(MobileDeviceService.class);
            when(dev.mobileRingTimeoutSeconds(TENANT)).thenReturn(30);
            service = new RingFirstServiceImpl(new InMemoryAgentLegStore(), adapter, resolver, dev,
                    mock(AgentVoiceEndpointService.class), mock(TenantStatusGate.class), contacts, users,
                    mock(ApplicationEventPublisher.class), new RingFirstProperties(), exclusions,
                    new RingFirstMetrics(new SimpleMeterRegistry()), clock);
            service.setAnswerClaims(mock(com.contactcenter.domain.telephony.AgentAnswerClaims.class));
            adapter.setRingFirstService(service);
            CallSession call = adapter.simulateIncomingCall(TENANT, CUSTOMER_NUMBER, "+15550100999", null);
            contactId = call.getContactId();
            when(contacts.returnUnansweredPhoneContactToQueue(contactId, TENANT, AGENT)).thenReturn(true);
            when(users.markBreakAfterUnansweredCall(any(), any(), any())).thenReturn(true);
            when(contacts.isAssignedToAgent(contactId, TENANT, AGENT)).thenReturn(true);
            service.onContactAssigned(TENANT, contactId, AGENT, "PHONE", "Q", CUSTOMER_NUMBER);
            legSid = adapter.startedAgentLegs().get(0).legSid();
            adapter.simulateAgentLegStatus(legSid, "ringing", 1L, null);
        }
    }
}
