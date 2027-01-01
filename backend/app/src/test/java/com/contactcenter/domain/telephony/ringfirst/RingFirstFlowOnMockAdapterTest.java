package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.MockTelephonyAdapter;
import com.contactcenter.domain.telephony.MockTelephonyAdapter.MockAgentLeg;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.CallbackResult;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.Decision;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * BE-356: the whole ring-first flow driven on {@link MockTelephonyAdapter}: the real coordinator
 * ({@link RingFirstServiceImpl}) and the real mock adapter, callbacks delivered the way the webhook delivers them.
 */
@DisplayName("Ring-first na MockTelephonyAdapter (BE-356)")
class RingFirstFlowOnMockAdapterTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID AGENT = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final String MOBILE_IDENTITY = "agent_0123456789abcdef0123456789abcdef_89abcdef";
    private static final String CUSTOMER_NUMBER = "+15550100123";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));
    private final InMemoryAgentLegStore store = new InMemoryAgentLegStore();
    private final ContactService contactService = mock(ContactService.class);
    private final UserService userService = mock(UserService.class);
    private final AgentVoiceAddressResolver resolver = mock(AgentVoiceAddressResolver.class);
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final AgentVoiceEndpointService voiceEndpoints = mock(AgentVoiceEndpointService.class);
    private final TenantStatusGate tenantGate = mock(TenantStatusGate.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final RingFirstProperties properties = new RingFirstProperties();
    private final com.contactcenter.domain.routing.ReleaseExclusionStore exclusions =
            mock(com.contactcenter.domain.routing.ReleaseExclusionStore.class);
    private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
            new io.micrometer.core.instrument.simple.SimpleMeterRegistry();

    private final AgentAnswerClaims answerClaims = mock(AgentAnswerClaims.class);
    private final AgentAnswerClaims.Claim answerClaim = mock(AgentAnswerClaims.Claim.class);

    private MockTelephonyAdapter adapter;
    private RingFirstServiceImpl service;
    private CallSession customerCall;
    private UUID contactId;

    @BeforeEach
    void setUp() {
        adapter = new MockTelephonyAdapter(mock(TelephonyEventPublisher.class), contactService,
                mock(CustomerService.class), mock(CliLookupService.class));
        service = new RingFirstServiceImpl(store, adapter, resolver, devices, voiceEndpoints, tenantGate,
                contactService, userService, events, properties, exclusions, new RingFirstMetrics(meters), clock);
        service.setAnswerClaims(answerClaims);
        adapter.setRingFirstService(service);
        customerCall = adapter.simulateIncomingCall(TENANT, CUSTOMER_NUMBER, "+15550100999", null);
        contactId = customerCall.getContactId();
        when(answerClaims.claimAnswer(TENANT, AGENT, contactId.toString())).thenReturn(Optional.of(answerClaim));
        when(resolver.resolve(TENANT, AGENT)).thenReturn(Optional.of(
                new AgentVoiceAddress(AGENT, VoiceEndpoint.MOBILE, MOBILE_IDENTITY)));
    }

    private Decision assign() {
        return service.onContactAssigned(TENANT, contactId, AGENT, "PHONE", "Sprzedaż", CUSTOMER_NUMBER);
    }

    private MockAgentLeg leg() {
        List<MockAgentLeg> legs = adapter.startedAgentLegs();
        assertThat(legs).as("created agent legs").hasSize(1);
        return legs.get(0);
    }

    private CallbackResult callback(String status, long sequence, Integer sip) {
        return adapter.simulateAgentLegStatus(leg().legSid(), status, sequence, sip);
    }

    private AgentLeg attempt() {
        return service.findCurrentAttempt(TENANT, contactId).orElseThrow();
    }

    private List<AgentLegEndedEvent> endedEvents() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(events, atLeast(0)).publishEvent(captor.capture());
        return captor.getAllValues().stream().filter(AgentLegEndedEvent.class::isInstance)
                .map(AgentLegEndedEvent.class::cast).toList();
    }

    private void agentAnswers() {
        assertThat(assign()).isEqualTo(Decision.DIALING);
        callback("initiated", 0, null);
        callback("ringing", 1, null);
        assertThat(callback("in-progress", 2, null)).isEqualTo(CallbackResult.APPLIED);
    }

    // =========================================================================

    @Nested
    @DisplayName("ring -> answer")
    class RingThenAnswer {

        @Test
        @DisplayName("noga powstaje przy przydziale na identity aktywnego urządzenia, z kontaktem i etykietą (kolejka + maska)")
        void legCreatedAtAssignment() {
            assertThat(assign()).isEqualTo(Decision.DIALING);

            MockAgentLeg leg = leg();
            assertThat(leg.request().address().dialTarget()).isEqualTo("client:" + MOBILE_IDENTITY);
            assertThat(leg.request().contactId()).isEqualTo(contactId);
            assertThat(leg.request().agentId()).isEqualTo(AGENT);
            assertThat(leg.request().label()).isEqualTo("Sprzedaż · ••• ••• 123");
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.DIALING);
        }

        @Test
        @DisplayName("kontakt NIE staje się ACTIVE po utworzeniu nogi ani po ringing; dopiero po odebraniu")
        void contactBecomesActiveOnlyAfterAnswer() {
            assign();
            verifyNoInteractions(userService);
            verify(contactService, never()).assignAgent(any(), any(), any());

            callback("initiated", 0, null);
            callback("ringing", 1, null);
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.RINGING);
            verify(contactService, never()).assignAgent(any(), any(), any());
            assertThat(adapter.getCallSession(customerCall.getCallId()).getStatus())
                    .isEqualTo(CallSession.CallStatus.RINGING);

            callback("in-progress", 2, null);

            verify(contactService).assignAgent(contactId, TENANT, AGENT);
            verify(userService).updateStatus(AGENT, new UpdateStatusRequest(UserStatus.BUSY), TENANT);
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ANSWERED);
            CallSession session = adapter.getCallSession(customerCall.getCallId());
            assertThat(session.getStatus()).isEqualTo(CallSession.CallStatus.ACTIVE);
            assertThat(session.getAnsweredAt()).isNotNull();
            assertThat(session.getAgentId()).isEqualTo(AGENT);
        }

        @Test
        @DisplayName("podwójne odebranie (powtórzony i późniejszy in-progress): kontakt przydzielony raz")
        void doubleAnswerAssignsOnce() {
            agentAnswers();

            assertThat(callback("in-progress", 2, null)).as("same sequence again").isEqualTo(CallbackResult.IGNORED);
            assertThat(callback("in-progress", 5, null)).as("a later duplicate").isEqualTo(CallbackResult.APPLIED);

            verify(contactService, times(1)).assignAgent(contactId, TENANT, AGENT);
            verify(userService, times(1)).updateStatus(any(), any(), any());
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ANSWERED);
        }

        @Test
        @DisplayName("po odebraniu koniec nogi (completed 200) zamyka próbę wynikiem COMPLETED")
        void completedAfterAnswer() {
            agentAnswers();

            callback("completed", 9, 200);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.COMPLETED);
            assertThat(endedEvents()).singleElement().satisfies(e -> {
                assertThat(e.outcome()).isEqualTo(AgentLegOutcome.COMPLETED);
                assertThat(e.ringed()).isTrue();
            });
        }

        @Test
        @DisplayName("completed z SIP 200 bez wcześniejszego in-progress jest stosowane jako odebranie, potem koniec")
        void completedWithSip200ImpliesAnswer() {
            assign();
            callback("ringing", 1, null);

            callback("completed", 4, 200);

            verify(contactService).assignAgent(contactId, TENANT, AGENT);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.COMPLETED);
            assertThat(endedEvents()).hasSize(1);
        }

        @Test
        @DisplayName("S1: domniemane odebranie na zakończonej nodze: kontakt przydzielony, ale agent NIE jest BUSY, "
                + "a sesja nie jest oznaczana ACTIVE")
        void impliedAnswerHasNoLastingSideEffects() {
            assign();
            callback("ringing", 1, null);

            callback("completed", 4, 200);

            verify(contactService).assignAgent(contactId, TENANT, AGENT);
            verifyNoInteractions(userService);
            assertThat(adapter.getCallSession(customerCall.getCallId()).getStatus())
                    .as("not marked ACTIVE after the conversation is over")
                    .isNotEqualTo(CallSession.CallStatus.ACTIVE);
            assertThat(adapter.getCallSession(customerCall.getCallId()).getAnsweredAt())
                    .as("S-A: the answer time is on the session (hangup classifies COMPLETED)").isNotNull();
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
        }

        @Test
        @DisplayName("agent odebrał, ale kontaktu nie da się mu przydzielić (zajęty przez innego): noga kończona completed, bez BUSY")
        void assignRefusedEndsTheLeg() {
            doThrow(new InvalidOperationException("Kontakt jest już przypisany do innego agenta"))
                    .when(contactService).assignAgent(contactId, TENANT, AGENT);
            assign();
            callback("ringing", 1, null);

            callback("in-progress", 2, null);

            assertThat(adapter.agentLegEndRequests()).singleElement().satisfies(r -> {
                assertThat(r.legSid()).isEqualTo(leg().legSid());
                assertThat(r.mode()).isEqualTo(AgentLegEndMode.COMPLETE);
            });
            verifyNoInteractions(userService);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.ASSIGN_REFUSED);
            verify(answerClaim).release();
            verify(answerClaims, never()).notifyAnswered(any(), any(), any(), any(), any());
            assertThat(endedEvents()).singleElement().satisfies(e ->
                    assertThat(e.outcome()).isEqualTo(AgentLegOutcome.ASSIGN_REFUSED));
            assertThat(adapter.getCallSession(customerCall.getCallId()).getStatus())
                    .isEqualTo(CallSession.CallStatus.RINGING);
        }
    }

    @Nested
    @DisplayName("S-B: błąd przydziału po odebraniu")
    class AssignmentFailures {

        @Test
        @DisplayName("FE-226: odebranie w trakcie odrzucania z przeglądarki (brak claimu) jest mimo to zapisane")
        void answerDuringRejectIsRecorded() {
            when(answerClaims.claimAnswer(TENANT, AGENT, contactId.toString())).thenReturn(Optional.empty());
            assign();
            callback("ringing", 1, null);

            callback("in-progress", 2, null);

            verify(answerClaims).recordAnswered(TENANT, AGENT, contactId.toString());
        }

        @Test
        @DisplayName("BE-471: the leg's callback sends the attempt id stored by an earlier /answer")
        void callbackCarriesStoredAttemptId() {
            when(answerClaims.recordAnswered(TENANT, AGENT, contactId.toString())).thenReturn("attempt-1");
            assign();
            callback("ringing", 1, null);

            callback("in-progress", 2, null);

            verify(answerClaims).notifyAnswered(TENANT, AGENT, contactId.toString(), contactId, "attempt-1");
        }

        @Test
        @DisplayName("błąd BIZNESOWY (EntityNotFoundException: kontakt zamknięty): ASSIGN_REFUSED, noga rozłączona")
        void entityNotFoundIsABusinessRefusal() {
            doThrow(new jakarta.persistence.EntityNotFoundException("gone"))
                    .when(contactService).assignAgent(contactId, TENANT, AGENT);
            assign();
            callback("ringing", 1, null);

            callback("in-progress", 2, null);

            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.ASSIGN_REFUSED);
            assertThat(attempt().assignPending()).isFalse();
            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::mode)
                    .containsExactly(AgentLegEndMode.COMPLETE);
        }

        @Test
        @DisplayName("błąd INFRASTRUKTURY (baza): rozmowa agenta NIE jest rozłączana, próba ANSWERED + assignPending, "
                + "bez ASSIGN_REFUSED, agent BUSY")
        void infrastructureErrorKeepsTheLiveCall() {
            doThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"))
                    .when(contactService).assignAgent(contactId, TENANT, AGENT);
            assign();
            callback("ringing", 1, null);

            assertThat(callback("in-progress", 2, null)).isEqualTo(CallbackResult.APPLIED);

            AgentLeg now = attempt();
            assertThat(now.status()).isEqualTo(AgentLegStatus.ANSWERED);
            assertThat(now.assignPending()).isTrue();
            assertThat(now.outcome()).isNull();
            var order = org.mockito.Mockito.inOrder(answerClaims, contactService);
            order.verify(answerClaims).claimAnswer(TENANT, AGENT, contactId.toString());
            order.verify(contactService).assignAgent(contactId, TENANT, AGENT);
            order.verify(answerClaims).recordAnswered(TENANT, AGENT, contactId.toString());
            order.verify(answerClaims).notifyAnswered(TENANT, AGENT, contactId.toString(), contactId, null);
            assertThat(adapter.agentLegEndRequests()).as("the agent's live call is not hung up").isEmpty();
            assertThat(endedEvents()).isEmpty();
            verify(userService).updateStatus(AGENT, new UpdateStatusRequest(UserStatus.BUSY), TENANT);
            assertThat(adapter.getCallSession(customerCall.getCallId()).getStatus())
                    .isEqualTo(CallSession.CallStatus.ACTIVE);
        }

        @Test
        @DisplayName("odroczony przydział: następny zastosowany callback go ponawia i zdejmuje assignPending")
        void laterCallbackFinishesThePendingAssignment() {
            doThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"))
                    .doReturn(null).when(contactService).assignAgent(contactId, TENANT, AGENT);
            assign();
            callback("ringing", 1, null);
            callback("in-progress", 2, null);
            assertThat(attempt().assignPending()).isTrue();

            callback("completed", 9, 200);

            verify(contactService, times(2)).assignAgent(contactId, TENANT, AGENT);
            assertThat(attempt().assignPending()).isFalse();
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.COMPLETED);
        }

        @Test
        @DisplayName("odroczony przydział, a ponowienie kończy się odmową biznesową: flaga zdjęta, wynik zostaje COMPLETED")
        void retryRefusedBusinessWiseClearsThePendingFlag() {
            doThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"))
                    .doThrow(new InvalidOperationException("closed meanwhile"))
                    .when(contactService).assignAgent(contactId, TENANT, AGENT);
            assign();
            callback("ringing", 1, null);
            callback("in-progress", 2, null);

            callback("completed", 9, 200);

            assertThat(attempt().assignPending()).isFalse();
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("klient rozłącza")
    class CustomerHangsUp {

        @Test
        @DisplayName("w trakcie dzwonienia: noga anulowana (canceled), kontakt nie zostaje przydzielony")
        void hangupWhileRinging() {
            assign();
            callback("ringing", 1, null);

            adapter.hangupCall(customerCall.getCallId());

            assertThat(adapter.agentLegEndRequests()).singleElement().satisfies(r ->
                    assertThat(r.mode()).isEqualTo(AgentLegEndMode.CANCEL));
            assertThat(attempt().endRequested()).isTrue();

            callback("canceled", 2, 487);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.CANCELED);
            verify(contactService, never()).assignAgent(any(), any(), any());
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("po odebraniu: noga kończona completed, nie canceled")
        void hangupAfterAnswer() {
            agentAnswers();

            adapter.hangupCall(customerCall.getCallId());

            assertThat(adapter.agentLegEndRequests()).singleElement().satisfies(r ->
                    assertThat(r.mode()).isEqualTo(AgentLegEndMode.COMPLETE));
        }

        @Test
        @DisplayName("wyścig: klient rozłączył, gdy telefon już odebrał (stan jeszcze 'dzwoni'): canceled bez skutku, "
                + "potem completed; kontakt NIE jest przydzielony, jeden stan końcowy")
        void answerRacesTheCancel() {
            assign();
            callback("ringing", 1, null);
            adapter.hangupCall(customerCall.getCallId());                      // canceled sent, but the phone answered
            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::mode)
                    .containsExactly(AgentLegEndMode.CANCEL);

            callback("in-progress", 2, null);                                  // the answer arrives AFTER the cancel

            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::mode)
                    .containsExactly(AgentLegEndMode.CANCEL, AgentLegEndMode.COMPLETE);
            verify(contactService, never()).assignAgent(any(), any(), any());
            verifyNoInteractions(userService);

            callback("completed", 3, 200);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
            assertThat(attempt().outcome()).as("never assigned: not COMPLETED").isEqualTo(AgentLegOutcome.CANCELED);
            assertThat(endedEvents()).hasSize(1);
        }

        @Test
        @DisplayName("anulowanie tuż po odebraniu: jedno zakończenie completed, powtórzone rozłączenie nic nie dubluje")
        void cancelRightAfterAnswer() {
            agentAnswers();

            service.onCustomerHangup(TENANT, contactId);
            service.onCustomerHangup(TENANT, contactId);

            assertThat(adapter.agentLegEndRequests()).hasSize(1);
            assertThat(attempt().endDispatched()).isTrue();
            verify(contactService, times(1)).assignAgent(contactId, TENANT, AGENT);
        }

        @Test
        @DisplayName("provider nie przyjął zakończenia: kolejny callback próbuje ponownie")
        void endIsRetriedOnNextCallback() {
            adapter.setAgentLegEndAccepted(false);
            assign();
            callback("initiated", 0, null);

            service.onCustomerHangup(TENANT, contactId);
            assertThat(attempt().endDispatched()).isFalse();
            adapter.setAgentLegEndAccepted(true);

            callback("ringing", 1, null);

            assertThat(adapter.agentLegEndRequests()).hasSize(2);
            assertThat(attempt().endDispatched()).isTrue();
        }

        @Test
        @DisplayName("kontakt bez nogi ring-first (agent WEB): onCustomerHangup = false, stara ścieżka")
        void noRingFirstLeg() {
            assertThat(service.onCustomerHangup(TENANT, UUID.randomUUID())).isFalse();
        }

        @Test
        @DisplayName("monitor zwolnił kontakt: żywa noga jest kończona, późne odebranie nie przydziela kontaktu")
        void releasedContactEndsTheLeg() {
            assign();
            callback("ringing", 1, null);

            service.onContactReleased(TENANT, contactId);
            callback("in-progress", 2, null);

            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::mode)
                    .containsExactly(AgentLegEndMode.CANCEL, AgentLegEndMode.COMPLETE);
            verify(contactService, never()).assignAgent(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("S2: zwolnienie kontaktu a stan nogi")
    class ReleaseSemantics {

        @Test
        @DisplayName("noga starsza niż ring-timeout (odebranie mogło zginąć): zakończenie completed, nie canceled")
        void oldLegIsCompletedNotCanceled() {
            assign();
            callback("ringing", 1, null);
            clock.advance(Duration.ofSeconds(properties.getRingTimeoutSeconds() + 1));

            service.onContactReleased(TENANT, contactId);

            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::mode)
                    .containsExactly(AgentLegEndMode.COMPLETE);
        }

        @Test
        @DisplayName("noga o nieznanym wyniku tworzenia: completed (stan nieznany), po poznaniu SID")
        void unknownCreationIsCompleted() {
            adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("lost response", null));
            assertThat(assign()).isEqualTo(Decision.OUTCOME_UNKNOWN);

            service.onContactReleased(TENANT, contactId);
            // the leg did exist: its first callback teaches the SID and the stored end request is dispatched
            assertThat(service.onAgentLegStatus(new AgentLegCallback(TENANT, attempt().attemptId(),
                    "CA0123456789abcdef0123456789abcdef", "initiated", 0L, null))).isEqualTo(CallbackResult.APPLIED);

            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::mode)
                    .containsExactly(AgentLegEndMode.COMPLETE);
            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::legSid)
                    .containsExactly("CA0123456789abcdef0123456789abcdef");
        }

        @Test
        @DisplayName("świeża noga (w obrębie ring-timeout): nadal canceled")
        void freshLegIsCanceled() {
            assign();
            callback("ringing", 1, null);

            service.onContactReleased(TENANT, contactId);

            assertThat(adapter.agentLegEndRequests()).extracting(MockTelephonyAdapter.MockAgentLegEnd::mode)
                    .containsExactly(AgentLegEndMode.CANCEL);
        }

        @Test
        @DisplayName("rekord próby zginął w trakcie dzwonienia: późne in-progress = UNKNOWN_ATTEMPT, nic nie przydziela; "
                + "zwolnienie i rozłączenie klienta nie rzucają")
        void lostAttemptRecordIsHarmless() {
            assign();
            callback("ringing", 1, null);
            store.lose(attempt().attemptId());

            assertThat(callback("in-progress", 2, null)).isEqualTo(CallbackResult.UNKNOWN_ATTEMPT);

            verify(contactService, never()).assignAgent(any(), any(), any());
            verifyNoInteractions(userService);
            assertThat(service.isLegInFlight(TENANT, contactId)).as("no shield without a record").isFalse();
            service.onContactReleased(TENANT, contactId);
            assertThat(service.onCustomerHangup(TENANT, contactId)).isFalse();
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("idempotencja i kolejność callbacków")
    class Idempotency {

        @Test
        @DisplayName("powtórzony i spóźniony callback (sekwencja nie wyższa) nie zmienia stanu")
        void repeatedAndLateCallbacksChangeNothing() {
            assign();
            callback("initiated", 0, null);
            assertThat(callback("ringing", 2, null)).isEqualTo(CallbackResult.APPLIED);
            AgentLeg afterRinging = attempt();

            assertThat(callback("ringing", 2, null)).as("repeat").isEqualTo(CallbackResult.IGNORED);
            assertThat(callback("initiated", 1, null)).as("late").isEqualTo(CallbackResult.IGNORED);

            assertThat(attempt()).isEqualTo(afterRinging);
        }

        @Test
        @DisplayName("callback o niższej randze po wyższym (ringing po odebraniu) nie cofa stanu")
        void stateNeverGoesBack() {
            agentAnswers();

            callback("ringing", 7, null);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ANSWERED);
            verify(contactService, times(1)).assignAgent(any(), any(), any());
        }

        @Test
        @DisplayName("po końcu próby każdy callback jest ignorowany")
        void endedAttemptIgnoresEverything() {
            assign();
            callback("ringing", 1, null);
            callback("no-answer", 2, 487);
            AgentLeg ended = attempt();

            assertThat(callback("in-progress", 3, null)).isEqualTo(CallbackResult.IGNORED);
            assertThat(callback("completed", 4, 200)).isEqualTo(CallbackResult.IGNORED);

            assertThat(attempt()).isEqualTo(ended);
            verify(contactService, never()).assignAgent(any(), any(), any());
            assertThat(endedEvents()).hasSize(1);
        }

        @Test
        @DisplayName("callback bez SequenceNumber: kolejność pilnuje ranga stanu")
        void withoutSequenceTheRankStillHolds() {
            assign();

            assertThat(adapter.simulateAgentLegStatus(leg().legSid(), "ringing", null, null))
                    .isEqualTo(CallbackResult.APPLIED);
            assertThat(adapter.simulateAgentLegStatus(leg().legSid(), "ringing", null, null))
                    .isEqualTo(CallbackResult.IGNORED);
            assertThat(adapter.simulateAgentLegStatus(leg().legSid(), "initiated", null, null))
                    .isEqualTo(CallbackResult.IGNORED);
        }

        @Test
        @DisplayName("nieznany status providera i nieznana próba są ignorowane, a cudzy tenant / cudzy CallSid = FORBIDDEN")
        void foreignAndUnknownCallbacks() {
            assign();
            AgentLeg attempt = attempt();

            assertThat(service.onAgentLegStatus(new AgentLegCallback(TENANT, attempt.attemptId(), leg().legSid(),
                    "weird", 1L, null))).isEqualTo(CallbackResult.IGNORED);
            assertThat(service.onAgentLegStatus(new AgentLegCallback(TENANT, UUID.randomUUID(), "CA1", "ringing",
                    1L, null))).isEqualTo(CallbackResult.UNKNOWN_ATTEMPT);
            assertThat(service.onAgentLegStatus(new AgentLegCallback(UUID.randomUUID(), attempt.attemptId(),
                    leg().legSid(), "ringing", 1L, null))).as("other tenant").isEqualTo(CallbackResult.FORBIDDEN);

            callback("initiated", 0, null);
            assertThat(service.onAgentLegStatus(new AgentLegCallback(TENANT, attempt.attemptId(), "CAother",
                    "ringing", 1L, null))).as("not the leg of the attempt").isEqualTo(CallbackResult.FORBIDDEN);
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.DIALING);
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("odrzucenie, brak odpowiedzi i inne wyniki w modelu próby (dane dla BE-357)")
    class Outcomes {

        @ParameterizedTest(name = "{0} (SIP {1}) po ringing={2} -> {3}")
        @CsvSource({
                "busy,       600, true,  REJECTED",
                "no-answer,  487, true,  NO_ANSWER",
                "no-answer,  480, false, UNREGISTERED",
                "no-answer,  487, false, NO_ANSWER",
                "failed,     ,    false, FAILED",
                "canceled,   487, true,  CANCELED"
        })
        void outcomeIsRecordedAndPublished(String status, Integer sip, boolean ringed, AgentLegOutcome outcome) {
            assign();
            callback("initiated", 0, null);
            long seq = 1;
            if (ringed) {
                callback("ringing", seq++, null);
            }

            callback(status, seq, sip);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
            assertThat(attempt().outcome()).isEqualTo(outcome);
            assertThat(endedEvents()).singleElement().satisfies(e -> {
                assertThat(e.outcome()).isEqualTo(outcome);
                assertThat(e.ringed()).isEqualTo(ringed);
                assertThat(e.contactId()).isEqualTo(contactId);
                assertThat(e.agentId()).isEqualTo(AGENT);
            });
            // the contact is never GIVEN to the agent on the strength of an unanswered end (BE-357 acts on it in
            // RingFirstNoAnswerFlowTest: requeue, exclusion, BREAK); a customer cancel changes nothing at all
            verify(contactService, never()).assignAgent(any(), any(), any());
            if (outcome == AgentLegOutcome.CANCELED) {
                verifyNoInteractions(userService);
                verify(contactService, never()).returnUnansweredPhoneContactToQueue(any(), any(), any());
            }
        }

        @Test
        @DisplayName("odrzucenie (busy) i brak odpowiedzi (no-answer) dają RÓŻNE wyniki")
        void busyAndNoAnswerAreDistinct() {
            assertThat(AgentLegOutcome.REJECTED).isNotEqualTo(AgentLegOutcome.NO_ANSWER);
            assign();
            callback("busy", 1, 600);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.REJECTED);
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("błąd tworzenia nogi i wyłączenia")
    class CreationFailures {

        @Test
        @DisplayName("błąd sieci (wynik nieznany): bez ponownego wybierania, kontakt nietknięty; późniejszy callback koreluje nogę")
        void networkErrorIsUnknownOutcome() {
            adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("timeout", null));

            assertThat(assign()).isEqualTo(Decision.OUTCOME_UNKNOWN);

            AgentLeg unknown = attempt();
            assertThat(unknown.creationUnknown()).isTrue();
            assertThat(unknown.status()).isEqualTo(AgentLegStatus.DIALING);
            assertThat(unknown.legSid()).isNull();
            assertThat(adapter.startedAgentLegs()).as("no second dial").isEmpty();
            verify(contactService, never()).assignAgent(any(), any(), any());
            verify(contactService, never()).updateContactStatusOnTelephonyEvent(any(), any(), any(), any());
            assertThat(endedEvents()).as("not released, not ended").isEmpty();
            assertThat(service.isLegInFlight(TENANT, contactId)).isTrue();

            // the leg did exist: its callback (attempt id from the URL) binds it
            assertThat(service.onAgentLegStatus(new AgentLegCallback(TENANT, unknown.attemptId(),
                    "CA0123456789abcdef0123456789abcdef", "ringing", 1L, null))).isEqualTo(CallbackResult.APPLIED);
            assertThat(attempt().legSid()).isEqualTo("CA0123456789abcdef0123456789abcdef");
            assertThat(attempt().creationUnknown()).isFalse();
            assertThat(attempt().status()).isEqualTo(AgentLegStatus.RINGING);
        }

        @Test
        @DisplayName("klient rozłączył się, gdy wynik tworzenia był nieznany: zakończenie czeka na SID z callbacku")
        void hangupDuringUnknownOutcomeEndsLegWhenSidAppears() {
            adapter.failNextAgentLegCreate(new AgentLegException.OutcomeUnknown("timeout", null));
            assign();
            service.onCustomerHangup(TENANT, contactId);
            assertThat(adapter.agentLegEndRequests()).as("no SID yet").isEmpty();

            service.onAgentLegStatus(new AgentLegCallback(TENANT, attempt().attemptId(),
                    "CA0123456789abcdef0123456789abcdef", "ringing", 1L, null));

            assertThat(adapter.agentLegEndRequests()).singleElement().satisfies(r -> {
                assertThat(r.legSid()).isEqualTo("CA0123456789abcdef0123456789abcdef");
                assertThat(r.mode()).isEqualTo(AgentLegEndMode.CANCEL);
            });
        }

        @Test
        @DisplayName("noga na pewno nie powstała (odmowa providera): próba NOT_CREATED, zdarzenie, tylko wykluczenie agenta")
        void certainFailureEndsTheAttempt() {
            adapter.failNextAgentLegCreate(new AgentLegException.NotCreated("21211", null));

            assertThat(assign()).isEqualTo(Decision.NOT_CREATED);

            assertThat(attempt().status()).isEqualTo(AgentLegStatus.ENDED);
            assertThat(attempt().outcome()).isEqualTo(AgentLegOutcome.NOT_CREATED);
            assertThat(endedEvents()).singleElement().satisfies(e -> assertThat(e.ringed()).isFalse());
            verify(exclusions).excludeForRingFirst(TENANT, contactId, AGENT);
            verifyNoInteractions(userService);
            assertThat(service.isLegInFlight(TENANT, contactId)).isFalse();
        }

        @Test
        @DisplayName("brak sesji klienta (rozmowa już zakończona): NOT_CREATED, bez nogi")
        void customerCallAlreadyEnded() {
            adapter.hangupCall(customerCall.getCallId());

            assertThat(assign()).isEqualTo(Decision.NOT_CREATED);
            assertThat(adapter.startedAgentLegs()).isEmpty();
        }

        @Test
        @DisplayName("tenant zawieszony / nieaktywny (BE-256): brak nogi")
        void blockedTenantGetsNoLeg() {
            when(tenantGate.isBlocked(TENANT)).thenReturn(true);

            assertThat(assign()).isEqualTo(Decision.TENANT_BLOCKED);

            assertThat(adapter.startedAgentLegs()).isEmpty();
            assertThat(service.findCurrentAttempt(TENANT, contactId)).isEmpty();
        }

        @Test
        @DisplayName("agent MOBILE bez żywego urządzenia: nie dzwonimy, brak WEB-u; zdarzenie NO_DIAL_TARGET, kanał naprawiony")
        void noDialTarget() {
            when(resolver.resolve(TENANT, AGENT)).thenReturn(Optional.empty());
            when(devices.isMobileAppEnabled(TENANT)).thenReturn(true);

            assertThat(assign()).isEqualTo(Decision.NO_DIAL_TARGET);

            assertThat(adapter.startedAgentLegs()).isEmpty();
            verify(voiceEndpoints).get(TENANT, AGENT);
            verify(contactService, never()).assignAgent(any(), any(), any());
            assertThat(endedEvents()).singleElement().satisfies(e ->
                    assertThat(e.outcome()).isEqualTo(AgentLegOutcome.NO_DIAL_TARGET));
        }

        @Test
        @DisplayName("niespodziewany wyjątek (błąd resolvera / bazy): nie propaguje się, przydział zostaje")
        void unexpectedFailureNeverEscapes() {
            when(resolver.resolve(TENANT, AGENT)).thenThrow(new IllegalStateException("db down"));

            assertThat(assign()).isEqualTo(Decision.NOT_CREATED);

            assertThat(adapter.startedAgentLegs()).isEmpty();
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("bez ring-first: zachowanie jak dotąd")
    class NotApplicable {

        @Test
        @DisplayName("agent WEB: bez nogi, bez zapisu próby")
        void webAgent() {
            when(resolver.resolve(TENANT, AGENT)).thenReturn(Optional.of(AgentVoiceAddressResolver.webAddress(AGENT)));

            assertThat(assign()).isEqualTo(Decision.NOT_APPLICABLE);

            assertThat(adapter.startedAgentLegs()).isEmpty();
            assertThat(service.findCurrentAttempt(TENANT, contactId)).isEmpty();
            verifyNoInteractions(tenantGate, voiceEndpoints, userService);
            verify(contactService, never()).assignAgent(any(), any(), any());
        }

        @Test
        @DisplayName("tenant bez flagi (przestarzała kolumna MOBILE): bez nogi, bez naprawy, bez zdarzenia")
        void tenantWithoutFlag() {
            when(resolver.resolve(TENANT, AGENT)).thenReturn(Optional.empty());
            when(devices.isMobileAppEnabled(TENANT)).thenReturn(false);

            assertThat(assign()).isEqualTo(Decision.NOT_APPLICABLE);

            assertThat(adapter.startedAgentLegs()).isEmpty();
            verifyNoInteractions(voiceEndpoints);
            assertThat(endedEvents()).isEmpty();
        }

        @Test
        @DisplayName("kontakt nie-telefoniczny (e-mail, social): nic, resolver nawet nie jest pytany")
        void nonPhoneContact() {
            assertThat(service.onContactAssigned(TENANT, contactId, AGENT, "EMAIL", "Q", "a@example.com"))
                    .isEqualTo(Decision.NOT_APPLICABLE);

            verifyNoInteractions(resolver);
        }

        @Test
        @DisplayName("monitor: bez nogi ring-first kontakt nie jest chroniony")
        void monitorNotShieldedWithoutLeg() {
            assertThat(service.isLegInFlight(TENANT, contactId)).isFalse();
        }
    }

    // =========================================================================

    @Nested
    @DisplayName("tarcza dla ContactAssignmentMonitor jest ograniczona")
    class MonitorShield {

        @Test
        @DisplayName("dzwoniąca noga chroni kontakt, ale tylko przez ringTimeout + grace; zakończona noga nie chroni")
        void shieldIsBounded() {
            assign();
            assertThat(service.isLegInFlight(TENANT, contactId)).isTrue();

            clock.advance(properties.monitorSkipMaxAge().minusSeconds(1));
            assertThat(service.isLegInFlight(TENANT, contactId)).as("just inside the bound").isTrue();

            clock.advance(Duration.ofSeconds(2));
            assertThat(service.isLegInFlight(TENANT, contactId)).as("callbacks never came").isFalse();
        }

        @Test
        @DisplayName("koniec próby zdejmuje tarczę od razu")
        void endedLegDoesNotShield() {
            assign();
            callback("ringing", 1, null);
            assertThat(service.isLegInFlight(TENANT, contactId)).isTrue();

            callback("no-answer", 2, 487);

            assertThat(service.isLegInFlight(TENANT, contactId)).isFalse();
        }

        @Test
        @DisplayName("tarcza nie dotyczy innego tenanta tego samego kontaktu")
        void tenantIsolated() {
            assign();

            assertThat(service.isLegInFlight(UUID.randomUUID(), contactId)).isFalse();
        }
    }
}
