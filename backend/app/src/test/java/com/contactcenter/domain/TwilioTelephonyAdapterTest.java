package com.contactcenter.domain;

import com.contactcenter.support.PhoneLeakCapture;
import com.contactcenter.support.RedisSessionCasStub;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddress;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.telephony.ringfirst.AgentLegEndMode;
import com.contactcenter.domain.telephony.ringfirst.AgentLegException;
import com.contactcenter.domain.telephony.ringfirst.AgentLegHandle;
import com.contactcenter.domain.telephony.ringfirst.AgentLegRequest;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.security.TenantContext;
import com.twilio.exception.ApiConnectionException;
import com.twilio.type.PhoneNumber;
import org.junit.jupiter.api.AfterEach;
import org.mockito.ArgumentCaptor;
import com.contactcenter.domain.tenant.TwilioConfigChangedEvent;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.domain.recording.TwilioRecordingDownloadService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.TwilioTelephonyAdapter;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.twilio.exception.ApiException;
import com.twilio.rest.api.v2010.account.Call;
import com.twilio.rest.api.v2010.account.CallCreator;
import com.twilio.rest.api.v2010.account.CallUpdater;
import com.twilio.rest.api.v2010.account.Conference;
import com.twilio.rest.api.v2010.account.ConferenceReader;
import com.twilio.rest.api.v2010.account.conference.Participant;
import com.twilio.rest.api.v2010.account.conference.ParticipantUpdater;
import com.twilio.base.ResourceSet;
import com.twilio.type.Twiml;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Testy jednostkowe dla {@link TwilioTelephonyAdapter}.
 *
 * <p>Twilio SDK jest mockowany przez {@link MockedStatic} – żadne prawdziwe wywołania
 * API nie są wykonywane. Testy weryfikują logikę mapowania statusów, zarządzanie
 * sesjami i publikację eventów.
 *
 * <p>Adapter jest konstruowany ręcznie (bez Spring kontekstu) z mockowanymi
 * zależnościami, żeby uniknąć uruchamiania {@link TwilioTelephonyAdapter#init()},
 * który wywołuje {@code Twilio.init()} wymagające połączenia z API.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TwilioTelephonyAdapter – zarządzanie sesjami i mapowanie statusów")
class TwilioTelephonyAdapterTest {

    private static final UUID TENANT_ID   = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID AGENT_ID    = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID CONTACT_ID  = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final String FROM      = "+48123456789";
    private static final String TO        = "+48987654321";
    private static final String CALL_SID  = "CA1234567890abcdef1234567890abcdef";
    private static final String AGENT_CALL_SID = "CAagent1234567890abcdef1234567890";

    @Mock
    private TelephonyEventPublisher eventPublisher;

    @Mock
    private ContactService contactService;

    @Mock
    private CustomerService customerService;

    @Mock
    private TenantService tenantService;

    @Mock
    private TwilioRecordingDownloadService recordingDownloadService;

    @Mock
    private TenantTwilioConfigService tenantTwilioConfigService;

    @Mock
    private ContactEventService contactEventService;


    @Mock
    private QueueService queueService;

    @Mock
    private RabbitTemplate rabbitTemplate;

    @Mock
    private com.contactcenter.domain.customer.CliLookupService cliLookupService;

    /** BE-355: the adapter requires a resolver; by default every agent is on the WEB channel (as before). */
    @Mock
    private com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver voiceAddressResolver;

    /** BE-355 (S1): best-effort repair of a stale MOBILE column on the no-target paths. */
    @Mock
    private com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService agentVoiceEndpointService;

    /** BE-359: records which kind of address (phone / browser) a call was really dialled to. */
    @Mock
    private com.contactcenter.domain.aftercontact.MobileAfterContactService mobileAfterContact;

    private TwilioProperties twilioProperties;
    private TwilioTelephonyAdapter adapter;

    /**
     * In-memory backing store symulujący Redis.
     * Współdzielony między setSession / getSession mockowanymi przez ValueOperations.
     */
    private final Map<String, Object> redisStore = new HashMap<>();

    @BeforeEach
    void setUp() {
        twilioProperties = new TwilioProperties();
        twilioProperties.setEnabled(true);
        twilioProperties.setAccountSid("ACtest12345678901234567890123456");
        twilioProperties.setAuthToken("testAuthToken12345678901234567890");
        twilioProperties.setPhoneNumber("+48111000111");
        twilioProperties.setStatusCallbackUrl("https://example.com/api/telephony/webhook/twilio");

        // Domyślnie tenantService nie zwraca per-tenant konfiguracji
        when(tenantService.findTenantEntity(any())).thenReturn(Optional.empty());

        // Domyślnie brak aktywnych tenantów (configureStatusCallbacksForAllTenants w init())
        when(tenantService.getActiveTenants()).thenReturn(List.of());

        // Domyślnie brak per-tenant konfiguracji Twilio (fallback do globalnej)
        when(tenantTwilioConfigService.getDecryptedConfig(any())).thenReturn(Optional.empty());

        // Mock RedisTemplate z in-memory HashMap jako backing store.
        // Adapter korzysta wyłącznie z opsForValue().set/get i delete(),
        // więc symulujemy tylko te operacje.
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        RedisSessionCasStub.stub(redisTemplate);

        doAnswer(inv -> {
            redisStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), any(), any(Duration.class));

        when(valueOps.get(anyString()))
                .thenAnswer(inv -> redisStore.get(inv.getArgument(0)));

        doAnswer(inv -> {
            redisStore.remove(inv.getArgument(0));
            return true;
        }).when(redisTemplate).delete(anyString());

        redisStore.clear();

        StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> stringValueOps = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(stringValueOps);
        when(stringValueOps.get(anyString())).thenReturn(null);

        // Tworzymy adapter ręcznie i wywołujemy init() – @PostConstruct nie inicjalizuje Caffeine cache przez SDK,
        // więc clientCache musi być ustawiony przed testami korzystającymi z resolveRestClient().
        adapter = new TwilioTelephonyAdapter(twilioProperties, eventPublisher,
                customerService, tenantService,
                redisTemplate, stringRedisTemplate, recordingDownloadService,
                tenantTwilioConfigService, contactEventService,
                queueService, rabbitTemplate, cliLookupService);
        adapter.setContactService(contactService);
        when(voiceAddressResolver.resolve(any(), any())).thenAnswer(inv -> Optional.of(
                com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver.webAddress(inv.getArgument(1))));
        adapter.setVoiceAddressResolver(voiceAddressResolver);
        adapter.setAgentVoiceEndpointService(agentVoiceEndpointService);
        // BE-356: the ring-first coordinator is a required collaborator (a plain mock = no ring-first leg in flight)
        adapter.setRingFirstService(mock(com.contactcenter.domain.telephony.ringfirst.RingFirstService.class));
        adapter.setMobileAfterContactService(mobileAfterContact);
        // init() inicjalizuje Caffeine cache bez wywoływania Twilio.init() (usunięte w BE-058)
        // oraz bez konfigurowania statusCallbacków (tenantService zwraca pustą listę)
        adapter.init();
    }

    /**
     * Wstrzykuje gotową sesję bezpośrednio do backing store (in-memory HashMap symulujący Redis).
     * Używane gdy test potrzebuje sesji z polami, których handleWebhookStatusUpdate() nie ustawia
     * (np. contactId, agentCallSid). Klucz musi odpowiadać SESSION_KEY_PREFIX w adapterze.
     */
    private void putSessionIntoRedis(CallSession session) {
        redisStore.put("call-session:" + session.getCallId(), session);
    }

    /**
     * Tworzy ConferenceReader mock, który zwraca jedną konferencję z danym SID.
     * Przy każdym wywołaniu read() zwracany jest ResourceSet z nowym iteratorem,
     * dzięki czemu mock działa poprawnie przy wielokrotnych wywołaniach (hold + unhold).
     */
    @SuppressWarnings("unchecked")
    private ConferenceReader mockConferenceReader(String conferenceSid) {
        Conference mockConference = mock(Conference.class);
        when(mockConference.getSid()).thenReturn(conferenceSid);

        // ResourceSet.iterator() musi zwracać świeży iterator przy każdym wywołaniu,
        // bo po wyczerpaniu iteratora kolejne wywołanie for-each nie znajdzie elementów.
        ResourceSet<Conference> resourceSet = mock(ResourceSet.class);
        when(resourceSet.iterator()).thenAnswer(inv -> List.of(mockConference).iterator());

        ConferenceReader mockReader = mock(ConferenceReader.class);
        when(mockReader.setFriendlyName(anyString())).thenReturn(mockReader);
        when(mockReader.setStatus(any())).thenReturn(mockReader);
        when(mockReader.read(any(com.twilio.http.TwilioRestClient.class))).thenReturn(resourceSet);
        return mockReader;
    }

    // =========================================================================
    // mapTwilioStatus
    // =========================================================================

    @Nested
    @DisplayName("mapTwilioStatus() – mapowanie statusów Twilio")
    class MapTwilioStatus {

        @Test
        @DisplayName("'queued' powinien mapować na RINGING")
        void queuedShouldMapToRinging() {
            assertThat(adapter.mapTwilioStatus("queued"))
                    .isEqualTo(CallSession.CallStatus.RINGING);
        }

        @Test
        @DisplayName("'initiated' powinien mapować na RINGING")
        void initiatedShouldMapToRinging() {
            assertThat(adapter.mapTwilioStatus("initiated"))
                    .isEqualTo(CallSession.CallStatus.RINGING);
        }

        @Test
        @DisplayName("'ringing' powinien mapować na RINGING")
        void ringingShouldMapToRinging() {
            assertThat(adapter.mapTwilioStatus("ringing"))
                    .isEqualTo(CallSession.CallStatus.RINGING);
        }

        @Test
        @DisplayName("'in-progress' powinien mapować na ACTIVE")
        void inProgressShouldMapToActive() {
            assertThat(adapter.mapTwilioStatus("in-progress"))
                    .isEqualTo(CallSession.CallStatus.ACTIVE);
        }

        @Test
        @DisplayName("'completed' powinien mapować na ENDED")
        void completedShouldMapToEnded() {
            assertThat(adapter.mapTwilioStatus("completed"))
                    .isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("'busy' powinien mapować na ENDED")
        void busyShouldMapToEnded() {
            assertThat(adapter.mapTwilioStatus("busy"))
                    .isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("'failed' powinien mapować na ENDED")
        void failedShouldMapToEnded() {
            assertThat(adapter.mapTwilioStatus("failed"))
                    .isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("'no-answer' powinien mapować na ENDED")
        void noAnswerShouldMapToEnded() {
            assertThat(adapter.mapTwilioStatus("no-answer"))
                    .isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("'canceled' powinien mapować na ENDED")
        void canceledShouldMapToEnded() {
            assertThat(adapter.mapTwilioStatus("canceled"))
                    .isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("null powinien mapować na RINGING (defensywne)")
        void nullShouldMapToRinging() {
            assertThat(adapter.mapTwilioStatus(null))
                    .isEqualTo(CallSession.CallStatus.RINGING);
        }

        @Test
        @DisplayName("nieznany status powinien mapować na RINGING z ostrzeżeniem")
        void unknownStatusShouldMapToRinging() {
            assertThat(adapter.mapTwilioStatus("unknown-status"))
                    .isEqualTo(CallSession.CallStatus.RINGING);
        }

        @Test
        @DisplayName("mapowanie powinno być case-insensitive (COMPLETED → ENDED)")
        void mappingShouldBeCaseInsensitive() {
            assertThat(adapter.mapTwilioStatus("COMPLETED"))
                    .isEqualTo(CallSession.CallStatus.ENDED);
            assertThat(adapter.mapTwilioStatus("IN-PROGRESS"))
                    .isEqualTo(CallSession.CallStatus.ACTIVE);
        }
    }

    // =========================================================================
    // answerCall
    // =========================================================================

    @Nested
    @DisplayName("answerCall()")
    class AnswerCall {

        @Test
        @DisplayName("powinien przejść sesję do stanu ACTIVE i opublikować event CALL_ANSWERED")
        void shouldTransitionToActiveAndPublishEvent() {
            // Arrange: wstaw sesję ręcznie przez webhook handler
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            // Act
            adapter.answerCall(CALL_SID, null);

            // Assert
            CallSession session = adapter.getCallSession(CALL_SID);
            assertThat(session.getStatus()).isEqualTo(CallSession.CallStatus.ACTIVE);
            assertThat(session.getAnsweredAt()).isNotNull();

            verify(eventPublisher).publishAnswered(CALL_SID, TENANT_ID, null, FROM, TO);
        }

        @Test
        @DisplayName("wywołanie na zakończonej sesji powinno rzucić TelephonyException")
        void shouldThrowForEndedCall() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

            assertThatThrownBy(() -> adapter.answerCall(CALL_SID, null))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class)
                    .hasMessageContaining(CALL_SID);
        }

        @Test
        @DisplayName("wywołanie na już aktywnej sesji powinno być idempotentne")
        void shouldBeIdempotentForActiveCall() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");
            clearInvocations(eventPublisher);

            assertThatNoException().isThrownBy(() -> adapter.answerCall(CALL_SID, null));
            // Nie publikujemy dublowanego eventu CALL_ANSWERED
            verify(eventPublisher, never()).publishAnswered(anyString(), any(), any(), anyString(), anyString());
        }

        @Test
        @DisplayName("wywołanie na nieistniejącej sesji powinno rzucić TelephonyException")
        void shouldThrowForUnknownCallId() {
            assertThatThrownBy(() -> adapter.answerCall("NIEISTNIEJACY_SID", null))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class);
        }
    }

    // =========================================================================
    // BE-359: the real leg of a call dialled to the agent (phone or browser)
    // =========================================================================

    @Nested
    @DisplayName("BE-359: znacznik nogi agenta (telefon / przeglądarka)")
    class CallLegMarker {

        private CallSession session() {
            return CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).agentId(AGENT_ID)
                    .contactId(CONTACT_ID).from(FROM).to(TO).direction("OUTBOUND")
                    .status(CallSession.CallStatus.ACTIVE).build();
        }

        private void dial(com.contactcenter.domain.mobiledevice.AgentVoiceAddress address) {
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                // the provider call itself is irrelevant here: it fails, the marker must already be written
                call.when(() -> Call.creator(any(), any(), (Twiml) any())).thenThrow(new IllegalStateException("x"));
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(adapter, "dialAgentIntoConference",
                        session(), address);
            }
        }

        @Test
        @DisplayName("noga dzwoniona na adres MOBILE: znacznik telefonu zapisany dla agenta tenanta")
        void mobileAddressIsRecordedAsPhone() {
            dial(new com.contactcenter.domain.mobiledevice.AgentVoiceAddress(AGENT_ID,
                    com.contactcenter.domain.mobiledevice.VoiceEndpoint.MOBILE,
                    "agent_0123456789abcdef0123456789abcdef_89abcdef"));

            verify(mobileAfterContact).recordCallLeg(TENANT_ID, AGENT_ID, CALL_SID, true);
        }

        @Test
        @DisplayName("noga dzwoniona na adres WEB: znacznik telefonu zdjęty (przeglądarka kończy ACW sama)")
        void webAddressClearsThePhoneMark() {
            dial(com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver.webAddress(AGENT_ID));

            verify(mobileAfterContact).recordCallLeg(TENANT_ID, AGENT_ID, CALL_SID, false);
        }
    }

    @Nested
    @DisplayName("BE-359: identyfikator znacznika = CallSid, pod którym dialer trzyma stan")
    class CallLegMarkerIdentity {

        @Test
        @DisplayName("sesja zbudowana przez initiateCall: callId == customerCallSid (klucz dialer:call:{callSid}) i ten sam id trafia do znacznika")
        void markerUsesTheCallSidTheDialerStoresItsStateUnder() {
            Call created = mock(Call.class);
            when(created.getStatus()).thenReturn(Call.Status.QUEUED);
            CallSession fromInitiate = org.springframework.test.util.ReflectionTestUtils.invokeMethod(adapter,
                    "buildSessionAfterCreate", created, "CA-real-customer-sid", TENANT_ID, AGENT_ID, FROM, TO,
                    CONTACT_ID);
            // ProgressiveDialerServiceImpl.saveCallState(session.getCallId(), ...) -> dialer:call:{callId}
            String dialerKeySid = fromInitiate.getCallId();
            assertThat(fromInitiate.getCustomerCallSid()).isEqualTo(dialerKeySid);

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                call.when(() -> Call.creator(any(), any(), (Twiml) any())).thenThrow(new IllegalStateException("x"));
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(adapter, "dialAgentIntoConference",
                        fromInitiate, new com.contactcenter.domain.mobiledevice.AgentVoiceAddress(AGENT_ID,
                                com.contactcenter.domain.mobiledevice.VoiceEndpoint.MOBILE,
                                "agent_0123456789abcdef0123456789abcdef_89abcdef"));
            }

            verify(mobileAfterContact).recordCallLeg(TENANT_ID, AGENT_ID, dialerKeySid, true);
        }
    }

    // =========================================================================
    // BE-355: agent bez celu dzwonienia (MOBILE bez żywego urządzenia)
    // =========================================================================

    @Nested
    @DisplayName("BE-355: brak celu dzwonienia")
    class NoDialTarget {

        private CallSession ringingSession(String direction) {
            return CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).agentId(AGENT_ID)
                    .contactId(CONTACT_ID).from(FROM).to(TO).direction(direction)
                    .status(CallSession.CallStatus.RINGING).build();
        }

        @Test
        @DisplayName("answerCall INBOUND: wyjątek PRZED zmianą stanu (sesja bez zmian, brak CALL_ANSWERED)")
        void answerCallRefusedBeforeStateChange() {
            putSessionIntoRedis(ringingSession("INBOUND"));
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adapter.answerCall(CALL_SID, AGENT_ID))
                    .isInstanceOf(TelephonyAdapter.NoDialTargetException.class);

            CallSession after = adapter.getCallSession(CALL_SID);
            assertThat(after.getStatus()).isEqualTo(CallSession.CallStatus.RINGING);
            assertThat(after.getAnsweredAt()).isNull();
            verify(eventPublisher, never()).publishAnswered(anyString(), any(), any(), anyString(), anyString());
            verifyNoInteractions(contactService);
            verify(agentVoiceEndpointService).get(TENANT_ID, AGENT_ID);       // S1: column repair, outside the resolver
        }

        @Test
        @DisplayName("BE-356 M1: answerCall agenta MOBILE (żywe urządzenie): 409 ANSWER_ON_MOBILE przed zmianą stanu, "
                + "żadna druga noga (Call.creator) i brak przydziału")
        void answerCallOnMobileCreatesNoSecondLeg() {
            putSessionIntoRedis(ringingSession("INBOUND"));
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenReturn(Optional.of(
                    new com.contactcenter.domain.mobiledevice.AgentVoiceAddress(AGENT_ID,
                            com.contactcenter.domain.mobiledevice.VoiceEndpoint.MOBILE,
                            "agent_0123456789abcdef0123456789abcdef_89abcdef")));

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                assertThatThrownBy(() -> adapter.answerCall(CALL_SID, AGENT_ID))
                        .isInstanceOf(TelephonyAdapter.AnswerOnMobileException.class);

                call.verifyNoInteractions();
            }
            CallSession after = adapter.getCallSession(CALL_SID);
            assertThat(after.getStatus()).isEqualTo(CallSession.CallStatus.RINGING);
            assertThat(after.getAnsweredAt()).isNull();
            verify(eventPublisher, never()).publishAnswered(anyString(), any(), any(), anyString(), anyString());
            verifyNoInteractions(contactService);
        }

        @Test
        @DisplayName("S1: błąd naprawy kolumny nie zmienia wyniku (nadal NoDialTargetException)")
        void repairFailureIsSwallowed() {
            putSessionIntoRedis(ringingSession("INBOUND"));
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenReturn(Optional.empty());
            when(agentVoiceEndpointService.get(TENANT_ID, AGENT_ID)).thenThrow(new RuntimeException("db down"));

            assertThatThrownBy(() -> adapter.answerCall(CALL_SID, AGENT_ID))
                    .isInstanceOf(TelephonyAdapter.NoDialTargetException.class);
        }

        @Test
        @DisplayName("S3: wyjątek resolvera w webhooku OUTBOUND = ta sama ścieżka awaryjna, nie 500 dla Twilio")
        void outboundWebhookResolverFailureAborts() {
            putSessionIntoRedis(ringingSession("OUTBOUND"));
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenThrow(new RuntimeException("db down"));

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                when(updater.setStatus(any())).thenReturn(updater);
                when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                call.when(() -> Call.updater(CALL_SID)).thenReturn(updater);

                assertThatNoException().isThrownBy(() ->
                        adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "outbound-api"));

                verify(updater).setStatus(Call.UpdateStatus.COMPLETED);
                call.verify(() -> Call.creator(any(), any(), (Twiml) any()), never());
            }
            verify(contactService).updateContactStatusOnTelephonyEvent(eq(CONTACT_ID), eq(TENANT_ID), eq("ERROR"), any());
            verify(agentVoiceEndpointService, never()).get(any(), any());     // failure is not "no target"
        }

        @Test
        @DisplayName("answerCall OUTBOUND (klient jeszcze dzwoni): odrzucone od razu, tak samo")
        void answerCallOutboundRefusedEarly() {
            putSessionIntoRedis(ringingSession("OUTBOUND"));
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adapter.answerCall(CALL_SID, AGENT_ID))
                    .isInstanceOf(TelephonyAdapter.NoDialTargetException.class);
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.RINGING);
        }

        @Test
        @DisplayName("answerCall z celem: ścieżka WEB nadal przechodzi na ACTIVE")
        void answerCallWithTargetStillWorks() {
            putSessionIntoRedis(ringingSession("INBOUND"));

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                adapter.answerCall(CALL_SID, AGENT_ID);
            }

            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.ACTIVE);
            verify(voiceAddressResolver).resolve(TENANT_ID, AGENT_ID);
        }

        @Test
        @DisplayName("webhook OUTBOUND in-progress bez celu: kontakt ERROR, noga klienta zakończona, bez dialu agenta")
        void outboundWebhookEndsCustomerLegAndFailsContact() {
            putSessionIntoRedis(ringingSession("OUTBOUND"));
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenReturn(Optional.empty());

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                when(updater.setStatus(any())).thenReturn(updater);
                when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                call.when(() -> Call.updater(CALL_SID)).thenReturn(updater);

                adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "outbound-api");

                call.verify(() -> Call.updater(CALL_SID));
                call.verify(() -> Call.creator(any(), any(), (Twiml) any()), never());
                verify(updater).setStatus(Call.UpdateStatus.COMPLETED);
            }
            verify(contactService).updateContactStatusOnTelephonyEvent(eq(CONTACT_ID), eq(TENANT_ID), eq("ERROR"), any());
            verify(agentVoiceEndpointService).get(TENANT_ID, AGENT_ID);
        }

        @Test
        @DisplayName("transfer do agenta bez celu: BLIND i ATTENDED rzucają przed ruszeniem klienta")
        void transferRefusedForBothTypes() {
            com.contactcenter.domain.user.UserService users = mock(com.contactcenter.domain.user.UserService.class);
            when(users.findAgentByIdAndTenantId(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(new com.contactcenter.domain.user.AppUser()));
            adapter.setUserService(users);
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenReturn(Optional.empty());
            com.contactcenter.security.TenantContext.setTenantId(TENANT_ID);
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                for (TelephonyAdapter.TransferType type : TelephonyAdapter.TransferType.values()) {
                    com.contactcenter.domain.telephony.TransferRequest request =
                            new com.contactcenter.domain.telephony.TransferRequest(type,
                                    com.contactcenter.domain.telephony.TransferTargetType.AGENT, null, AGENT_ID, null);
                    assertThatThrownBy(() -> adapter.initiateTransfer(CALL_SID, request))
                            .as("transfer %s", type)
                            .isInstanceOf(TelephonyAdapter.NoDialTargetException.class);
                }
                call.verifyNoInteractions();
                verify(agentVoiceEndpointService, times(2)).get(TENANT_ID, AGENT_ID);
            } finally {
                com.contactcenter.security.TenantContext.clear();
            }
        }

        @Test
        @DisplayName("BE-356 S-C: transfer do agenta MOBILE (BLIND i ATTENDED): odmowa przed ruszeniem klienta, bez Call.*")
        void transferToMobileAgentRefusedForBothTypes() {
            com.contactcenter.domain.user.UserService users = mock(com.contactcenter.domain.user.UserService.class);
            when(users.findAgentByIdAndTenantId(AGENT_ID, TENANT_ID))
                    .thenReturn(Optional.of(new com.contactcenter.domain.user.AppUser()));
            adapter.setUserService(users);
            when(voiceAddressResolver.resolve(TENANT_ID, AGENT_ID)).thenReturn(Optional.of(
                    new com.contactcenter.domain.mobiledevice.AgentVoiceAddress(AGENT_ID,
                            com.contactcenter.domain.mobiledevice.VoiceEndpoint.MOBILE,
                            "agent_0123456789abcdef0123456789abcdef_89abcdef")));
            com.contactcenter.security.TenantContext.setTenantId(TENANT_ID);
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                for (TelephonyAdapter.TransferType type : TelephonyAdapter.TransferType.values()) {
                    com.contactcenter.domain.telephony.TransferRequest request =
                            new com.contactcenter.domain.telephony.TransferRequest(type,
                                    com.contactcenter.domain.telephony.TransferTargetType.AGENT, null, AGENT_ID, null);
                    assertThatThrownBy(() -> adapter.initiateTransfer(CALL_SID, request))
                            .as("transfer %s", type)
                            .isInstanceOf(TelephonyAdapter.TransferToMobileUnsupportedException.class);
                }
                call.verifyNoInteractions();
            } finally {
                com.contactcenter.security.TenantContext.clear();
            }
        }
    }

    // =========================================================================
    // hangupCall
    // =========================================================================

    @Nested
    @DisplayName("hangupCall()")
    class HangupCall {

        @Test
        @DisplayName("powinien zaktualizować stan sesji na ENDED i opublikować event CALL_HANGUP")
        void shouldTransitionToEndedAndPublishHangupEvent() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallUpdater mockUpdater = mock(CallUpdater.class);
                when(mockUpdater.setStatus(any())).thenReturn(mockUpdater);
                when(mockUpdater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(mockUpdater);

                adapter.hangupCall(CALL_SID);
            }

            CallSession session = adapter.getCallSession(CALL_SID);
            assertThat(session.getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
            assertThat(session.getEndedAt()).isNotNull();

            verify(eventPublisher).publishHangup(eq(CALL_SID), any(), eq(TENANT_ID), any(), eq(FROM), eq(TO), eq("completed"));
        }

        @Test
        @DisplayName("wywołanie na już zakończonej sesji powinno być idempotentne")
        void shouldBeIdempotentForEndedCall() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");
            clearInvocations(eventPublisher);

            assertThatNoException().isThrownBy(() -> adapter.hangupCall(CALL_SID));
            verify(eventPublisher, never()).publishHangup(anyString(), any(), any(), any(), anyString(), anyString(), anyString());
        }

        @Test
        @DisplayName("błąd 404 od Twilio powinien być traktowany idempotentnie")
        void shouldHandleTwilio404Idempotently() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallUpdater mockUpdater = mock(CallUpdater.class);
                when(mockUpdater.setStatus(any())).thenReturn(mockUpdater);
                ApiException notFound = new ApiException("Call not found", 20404, null, 404, null);
                when(mockUpdater.update(any(com.twilio.http.TwilioRestClient.class))).thenThrow(notFound);
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(mockUpdater);

                // Nie rzuca wyjątku – traktuje 404 jako "już zakończone"
                assertThatNoException().isThrownBy(() -> adapter.hangupCall(CALL_SID));
            }
        }

        @Test
        @DisplayName("błąd 5xx od Twilio powinien rzucić TelephonyException")
        void shouldThrowForTwilioServerError() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallUpdater mockUpdater = mock(CallUpdater.class);
                when(mockUpdater.setStatus(any())).thenReturn(mockUpdater);
                ApiException serverError = new ApiException("Internal Server Error", 0, null, 500, null);
                when(mockUpdater.update(any(com.twilio.http.TwilioRestClient.class))).thenThrow(serverError);
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(mockUpdater);

                assertThatThrownBy(() -> adapter.hangupCall(CALL_SID))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class)
                        .hasMessageContaining("Twilio");
            }
        }

        @Test
        @DisplayName("wywołanie na nieistniejącej sesji powinno rzucić TelephonyException")
        void shouldThrowForUnknownCallId() {
            assertThatThrownBy(() -> adapter.hangupCall("NIEISTNIEJACY_SID"))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class);
        }
    }

    // =========================================================================
    // holdCall
    // =========================================================================

    @Nested
    @DisplayName("holdCall()")
    class HoldCall {

        private static final String CONFERENCE_SID = "CFtest1234567890abcdef1234567890ab";

        /** Sesja ACTIVE z wymaganym contactId (potrzebne przez holdCall do budowy nazwy konferencji). */
        private CallSession activeSessionWithContact() {
            return CallSession.builder()
                    .callId(CALL_SID)
                    .tenantId(TENANT_ID)
                    .from(FROM)
                    .to(TO)
                    .status(CallSession.CallStatus.ACTIVE)
                    .contactId(CONTACT_ID)
                    .startedAt(java.time.Instant.now())
                    .answeredAt(java.time.Instant.now())
                    .build();
        }

        @Test
        @DisplayName("hold=true powinien przejść ACTIVE → ON_HOLD")
        void holdShouldTransitionActiveToOnHold() {
            putSessionIntoRedis(activeSessionWithContact());

            // Tworzymy mockowane zależności PRZED otwarciem MockedStatic,
            // żeby uniknąć konfliktu Mockito przy stubbowaniu wewnątrz bloku static mock.
            ConferenceReader mockReader = mockConferenceReader(CONFERENCE_SID);
            ParticipantUpdater mockParticipantUpdater = mock(ParticipantUpdater.class);
            when(mockParticipantUpdater.setHold(anyBoolean())).thenReturn(mockParticipantUpdater);
            when(mockParticipantUpdater.update(any(com.twilio.http.TwilioRestClient.class)))
                    .thenReturn(mock(Participant.class));

            try (MockedStatic<Conference> mockedConference = mockStatic(Conference.class);
                 MockedStatic<Participant> mockedParticipant = mockStatic(Participant.class)) {

                mockedConference.when(Conference::reader).thenReturn(mockReader);
                mockedParticipant.when(() -> Participant.updater(CONFERENCE_SID, CALL_SID))
                        .thenReturn(mockParticipantUpdater);

                adapter.holdCall(CALL_SID, true);
            }

            assertThat(adapter.getCallSession(CALL_SID).getStatus())
                    .isEqualTo(CallSession.CallStatus.ON_HOLD);
        }

        @Test
        @DisplayName("hold=false powinien przejść ON_HOLD → ACTIVE")
        void unholdShouldTransitionOnHoldToActive() {
            putSessionIntoRedis(activeSessionWithContact());

            ConferenceReader mockReader = mockConferenceReader(CONFERENCE_SID);
            ParticipantUpdater mockParticipantUpdater = mock(ParticipantUpdater.class);
            when(mockParticipantUpdater.setHold(anyBoolean())).thenReturn(mockParticipantUpdater);
            when(mockParticipantUpdater.update(any(com.twilio.http.TwilioRestClient.class)))
                    .thenReturn(mock(Participant.class));

            try (MockedStatic<Conference> mockedConference = mockStatic(Conference.class);
                 MockedStatic<Participant> mockedParticipant = mockStatic(Participant.class)) {

                mockedConference.when(Conference::reader).thenReturn(mockReader);
                mockedParticipant.when(() -> Participant.updater(eq(CONFERENCE_SID), anyString()))
                        .thenReturn(mockParticipantUpdater);

                adapter.holdCall(CALL_SID, true);  // → ON_HOLD
                adapter.holdCall(CALL_SID, false); // → ACTIVE
            }

            assertThat(adapter.getCallSession(CALL_SID).getStatus())
                    .isEqualTo(CallSession.CallStatus.ACTIVE);
        }

        @Test
        @DisplayName("hold=true na sesji ON_HOLD powinien rzucić TelephonyException")
        void holdOnAlreadyHeldCallShouldThrow() {
            putSessionIntoRedis(activeSessionWithContact());

            ConferenceReader mockReader = mockConferenceReader(CONFERENCE_SID);
            ParticipantUpdater mockParticipantUpdater = mock(ParticipantUpdater.class);
            when(mockParticipantUpdater.setHold(anyBoolean())).thenReturn(mockParticipantUpdater);
            when(mockParticipantUpdater.update(any(com.twilio.http.TwilioRestClient.class)))
                    .thenReturn(mock(Participant.class));

            try (MockedStatic<Conference> mockedConference = mockStatic(Conference.class);
                 MockedStatic<Participant> mockedParticipant = mockStatic(Participant.class)) {

                mockedConference.when(Conference::reader).thenReturn(mockReader);
                mockedParticipant.when(() -> Participant.updater(CONFERENCE_SID, CALL_SID))
                        .thenReturn(mockParticipantUpdater);

                adapter.holdCall(CALL_SID, true); // → ON_HOLD

                // Drugi hold=true na sesji ON_HOLD powinien rzucić – stan sesji nie odpowiada oczekiwanemu ACTIVE
                assertThatThrownBy(() -> adapter.holdCall(CALL_SID, true))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class);
            }
        }

        @Test
        @DisplayName("hold na nieaktywnym połączeniu powinien rzucić TelephonyException")
        void holdOnRingingCallShouldThrow() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            assertThatThrownBy(() -> adapter.holdCall(CALL_SID, true))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class);
        }
    }

    // =========================================================================
    // muteCall
    // =========================================================================

    @Nested
    @DisplayName("muteCall()")
    class MuteCall {

        private static final String CONFERENCE_SID = "CFmute1234567890abcdef1234567890ab";

        /** Sesja ACTIVE z wymaganymi polami: contactId (nazwa konferencji) i agentCallSid (uczestnik). */
        private CallSession activeSessionWithContactAndAgent() {
            return CallSession.builder()
                    .callId(CALL_SID)
                    .tenantId(TENANT_ID)
                    .from(FROM)
                    .to(TO)
                    .status(CallSession.CallStatus.ACTIVE)
                    .contactId(CONTACT_ID)
                    .agentCallSid(AGENT_CALL_SID)
                    .startedAt(java.time.Instant.now())
                    .answeredAt(java.time.Instant.now())
                    .build();
        }

        @Test
        @DisplayName("mute na aktywnym połączeniu nie powinien rzucić wyjątku")
        void muteShouldNotThrowForActiveCall() {
            putSessionIntoRedis(activeSessionWithContactAndAgent());

            // Tworzymy mockowane zależności PRZED otwarciem MockedStatic.
            ConferenceReader mockReader = mockConferenceReader(CONFERENCE_SID);
            ParticipantUpdater mockParticipantUpdater = mock(ParticipantUpdater.class);
            when(mockParticipantUpdater.setMuted(anyBoolean())).thenReturn(mockParticipantUpdater);
            when(mockParticipantUpdater.update(any(com.twilio.http.TwilioRestClient.class)))
                    .thenReturn(mock(Participant.class));

            try (MockedStatic<Conference> mockedConference = mockStatic(Conference.class);
                 MockedStatic<Participant> mockedParticipant = mockStatic(Participant.class)) {

                mockedConference.when(Conference::reader).thenReturn(mockReader);
                mockedParticipant.when(() -> Participant.updater(CONFERENCE_SID, AGENT_CALL_SID))
                        .thenReturn(mockParticipantUpdater);

                assertThatNoException().isThrownBy(() -> adapter.muteCall(CALL_SID, true));
            }
        }

        @Test
        @DisplayName("mute na zakończonym połączeniu powinien rzucić TelephonyException")
        void muteShouldThrowForEndedCall() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

            assertThatThrownBy(() -> adapter.muteCall(CALL_SID, true))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class);
        }
    }

    // =========================================================================
    // handleWebhookStatusUpdate
    // =========================================================================

    @Nested
    @DisplayName("handleWebhookStatusUpdate()")
    class HandleWebhookStatusUpdate {

        @Test
        @DisplayName("nowe połączenie przychodzące powinno tworzyć sesję")
        void newCallShouldCreateSession() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            CallSession session = adapter.getCallSession(CALL_SID);
            assertThat(session).isNotNull();
            assertThat(session.getCallId()).isEqualTo(CALL_SID);
            assertThat(session.getFrom()).isEqualTo(FROM);
            assertThat(session.getTo()).isEqualTo(TO);
            assertThat(session.getTenantId()).isEqualTo(TENANT_ID);
            assertThat(session.getStatus()).isEqualTo(CallSession.CallStatus.RINGING);
        }

        @Test
        @DisplayName("zmiana statusu na 'in-progress' powinna opublikować event CALL_ANSWERED")
        void inProgressShouldPublishAnsweredEvent() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");
            // Reset weryfikacji z poprzedniego eventu CALL_INCOMING
            clearInvocations(eventPublisher);

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            verify(eventPublisher).publishAnswered(CALL_SID, TENANT_ID, null, FROM, TO);
        }

        @Test
        @DisplayName("zmiana statusu na 'completed' powinna opublikować event CALL_HANGUP")
        void completedShouldPublishHangupEvent() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");
            clearInvocations(eventPublisher);

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

            verify(eventPublisher).publishHangup(eq(CALL_SID), any(), eq(TENANT_ID), any(), eq(FROM), eq(TO), eq("completed"));
        }

        @Test
        @DisplayName("zmiana statusu na 'ringing' powinna opublikować event CALL_INCOMING")
        void ringingShouldPublishIncomingEvent() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            verify(eventPublisher).publishIncoming(eq(CALL_SID), any(), eq(TENANT_ID), any(), eq(FROM), eq(TO));
        }

        @Test
        @DisplayName("aktualizacja istniejącej sesji powinna zmieniać stan bez tworzenia nowej sesji")
        void updateExistingSessionShouldModifyState() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            assertThat(adapter.getCallSession(CALL_SID).getStatus())
                    .isEqualTo(CallSession.CallStatus.ACTIVE);
            // Redis backing store powinien mieć dokładnie 1 klucz (sesja zaktualizowana in-place)
            assertThat(redisStore).hasSize(1);
        }

        @Test
        @DisplayName("zmiana na 'in-progress' powinna ustawić answeredAt")
        void inProgressShouldSetAnsweredAt() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            assertThat(adapter.getCallSession(CALL_SID).getAnsweredAt()).isNotNull();
        }

        @Test
        @DisplayName("zmiana na 'completed' powinna ustawić endedAt")
        void completedShouldSetEndedAt() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

            assertThat(adapter.getCallSession(CALL_SID).getEndedAt()).isNotNull();
        }

        @Test
        @DisplayName("koniec polaczenia zamyka otwarte etapy VOICEBOT i IVR, status kontaktu ABANDONED (BE-312)")
        void completedShouldCloseBotAndIvrStages() {
            UUID contactId = UUID.randomUUID();
            adapter.registerIncomingCall(CALL_SID, FROM, TO, TENANT_ID, contactId);

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

            verify(contactService).updateContactStatusIfNotTerminal(
                    eq(contactId), eq(TENANT_ID), eq("ABANDONED"), any());
            verify(contactEventService).closeVoicebotIfOpen(contactId, TENANT_ID);
            verify(contactEventService).closeIvrIfOpen(contactId, TENANT_ID);
            verify(contactEventService, never()).mergeVoicebotMetadata(any(), any(), any());
        }

        @Test
        @DisplayName("'completed' bez sesji w Redis tez zamyka etapy VOICEBOT i IVR (BE-312)")
        void completedWithoutSessionShouldCloseBotAndIvrStages() {
            UUID contactId = UUID.randomUUID();
            when(contactService.findContactIdByCallSid(CALL_SID, TENANT_ID)).thenReturn(Optional.of(contactId));

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

            // Warunkowo: kontakt COMPLETED nie moze zostac nadpisany na ABANDONED
            verify(contactService).updateContactStatusIfNotTerminal(
                    eq(contactId), eq(TENANT_ID), eq("ABANDONED"), any());
            verify(contactService, never()).updateContactStatusOnTelephonyEvent(any(), any(), any(), any());
            verify(contactEventService).closeVoicebotIfOpen(contactId, TENANT_ID);
            verify(contactEventService).closeIvrIfOpen(contactId, TENANT_ID);
        }

        @Test
        @DisplayName("contactId odtworzony z bazy tez ma zamykane etapy (BE-312)")
        void recoveredContactIdShouldCloseStages() {
            UUID contactId = UUID.randomUUID();
            putSessionIntoRedis(CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).from(FROM).to(TO)
                    .status(CallSession.CallStatus.RINGING).direction("OUTBOUND").build());
            when(contactService.findContactIdByCallSid(CALL_SID, TENANT_ID)).thenReturn(Optional.of(contactId));

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "outbound-api");

            verify(contactEventService).closeVoicebotIfOpen(contactId, TENANT_ID);
            verify(contactEventService).closeIvrIfOpen(contactId, TENANT_ID);
        }

        @Test
        @DisplayName("koniec nogi CONSULTATION nie zamyka etapow rozmowy klienta (BE-312)")
        void consultationLegShouldNotCloseStages() {
            putSessionIntoRedis(CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).from(FROM).to(TO)
                    .status(CallSession.CallStatus.ACTIVE).direction("CONSULTATION")
                    .contactId(UUID.randomUUID()).build());

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "outbound-api");

            verify(contactEventService, never()).closeVoicebotIfOpen(any(), any());
            verify(contactEventService, never()).closeIvrIfOpen(any(), any());
        }

        @Test
        @DisplayName("trwajace polaczenie nie zamyka etapow VOICEBOT i IVR (BE-312)")
        void inProgressShouldNotCloseBotAndIvrStages() {
            adapter.registerIncomingCall(CALL_SID, FROM, TO, TENANT_ID, UUID.randomUUID());

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            verify(contactEventService, never()).closeVoicebotIfOpen(any(), any());
            verify(contactEventService, never()).closeIvrIfOpen(any(), any());
        }
    }

    // =========================================================================
    // bridgeCalls
    // =========================================================================

    @Nested
    @DisplayName("bridgeCalls()")
    class BridgeCalls {

        private static final String CALL_SID_2 = "CB9876543210fedcba9876543210fedcba";
        private static final UUID NEW_CONTACT_ID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

        @Test
        @DisplayName("powinien oznaczyć callId1 jako TRANSFERRED i callId2 jako ACTIVE z nowym contactId")
        void shouldTransferFirstAndActivateSecond() {
            // Rejestrujemy sesję1 przez registerIncomingCall – ustawia customerCallSid
            adapter.registerIncomingCall(CALL_SID, FROM, TO, TENANT_ID, UUID.randomUUID());
            adapter.handleWebhookStatusUpdate(CALL_SID,   FROM, TO, "in-progress", TENANT_ID, "inbound");
            adapter.handleWebhookStatusUpdate(CALL_SID_2, TO, "+48111222333", "in-progress", TENANT_ID, "inbound");

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallUpdater mockUpdater = mock(CallUpdater.class);
                when(mockUpdater.setTwiml(any(Twiml.class))).thenReturn(mockUpdater);
                when(mockUpdater.setStatus(any())).thenReturn(mockUpdater);
                when(mockUpdater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                mockedCall.when(() -> Call.updater(anyString())).thenReturn(mockUpdater);

                adapter.bridgeCalls(CALL_SID, CALL_SID_2, NEW_CONTACT_ID);
            }

            assertThat(adapter.getCallSession(CALL_SID).getStatus())
                    .isEqualTo(CallSession.CallStatus.TRANSFERRED);
            assertThat(adapter.getCallSession(CALL_SID_2).getStatus())
                    .isEqualTo(CallSession.CallStatus.ACTIVE);
            // Sesja2 powinna mieć nowy contactId
            assertThat(adapter.getCallSession(CALL_SID_2).getContactId())
                    .isEqualTo(NEW_CONTACT_ID);
        }

        @Test
        @DisplayName("bridge z nieistniejącym callId powinien rzucić TelephonyException")
        void shouldThrowForUnknownCallId() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");

            assertThatThrownBy(() -> adapter.bridgeCalls(CALL_SID, "NIEISTNIEJACY", NEW_CONTACT_ID))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class);
        }

        @Test
        @DisplayName("bridge zakończonej sesji powinien rzucić TelephonyException")
        void shouldThrowForEndedSession() {
            adapter.handleWebhookStatusUpdate(CALL_SID,   FROM, TO, "in-progress", TENANT_ID, "inbound");
            adapter.handleWebhookStatusUpdate(CALL_SID_2, TO, "+48111", "completed",   TENANT_ID, "inbound");

            assertThatThrownBy(() -> adapter.bridgeCalls(CALL_SID, CALL_SID_2, NEW_CONTACT_ID))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class);
        }

        @Test
        @DisplayName("bridge OUTBOUND powinien ustawić customerCallSid w sesji i wykonać redirect klienta")
        void shouldSetCustomerCallSidForOutboundBridge() {
            // Webhook OUTBOUND – minimalna sesja musi mieć customerCallSid=callSid (fix race condition)
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "outbound-api");
            adapter.handleWebhookStatusUpdate(CALL_SID_2, TO, "+48111222333", "in-progress", TENANT_ID, "inbound");

            assertThat(adapter.getCallSession(CALL_SID).getCustomerCallSid())
                    .as("minimalna sesja OUTBOUND powinna mieć customerCallSid=callSid")
                    .isEqualTo(CALL_SID);

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallUpdater mockUpdater = mock(CallUpdater.class);
                when(mockUpdater.setTwiml(any(Twiml.class))).thenReturn(mockUpdater);
                when(mockUpdater.setStatus(any())).thenReturn(mockUpdater);
                when(mockUpdater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                mockedCall.when(() -> Call.updater(anyString())).thenReturn(mockUpdater);

                // bridge nie powinien rzucać wyjątku – customerCallSid jest teraz poprawnie ustawiony
                assertThatNoException().isThrownBy(
                        () -> adapter.bridgeCalls(CALL_SID, CALL_SID_2, NEW_CONTACT_ID));
            }
        }
    }

    // =========================================================================
    // bridgeCalls - failure at every step (BE-466)
    // =========================================================================

    @Nested
    @DisplayName("bridgeCalls() - bledy Twilio i ponowienia (BE-466)")
    class BridgeFailures {

        private static final String SECOND = "CAconsult234567890abcdef1234567890";
        private static final UUID NEW_CONTACT = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        private static final String NEW_CONF = "contact-" + NEW_CONTACT;
        private static final String OLD_CONF = "contact-" + CONTACT_ID;

        private final Map<String, CallUpdater> updaters = new HashMap<>();
        private final java.util.List<String> redirects = new java.util.ArrayList<>();
        private final java.util.Set<String> participants = new java.util.HashSet<>();
        private final Map<String, String> attemptMarkers = new HashMap<>();
        private Call.Status customerStatus = Call.Status.IN_PROGRESS;
        private MockedStatic<Call> call;
        private MockedStatic<Conference> conference;
        private MockedStatic<Participant> participant;

        @BeforeEach
        @SuppressWarnings("unchecked")
        void prepare() {
            StringRedisTemplate redis = (StringRedisTemplate)
                    org.springframework.test.util.ReflectionTestUtils.getField(adapter, "stringRedisTemplate");
            when(redis.hasKey(anyString())).thenAnswer(inv -> attemptMarkers.containsKey(inv.<String>getArgument(0)));
            ValueOperations<String, String> ops = redis.opsForValue();
            when(ops.get(anyString())).thenAnswer(inv -> attemptMarkers.get(inv.<String>getArgument(0)));
            doAnswer(inv -> attemptMarkers.put(inv.getArgument(0), inv.getArgument(1)))
                    .when(ops).set(org.mockito.ArgumentMatchers.startsWith("consult-bridge-attempt"),
                            anyString(), any(Duration.class));
            when(redis.delete(anyString())).thenAnswer(inv ->
                    attemptMarkers.remove(inv.<String>getArgument(0)) != null);

            Contact contact = Contact.builder().contactId(CONTACT_ID).tenantId(TENANT_ID).status("ACTIVE").build();
            when(contactService.findContactEntity(CONTACT_ID, TENANT_ID)).thenReturn(Optional.of(contact));

            putSessionIntoRedis(CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).agentId(AGENT_ID)
                    .contactId(CONTACT_ID).from(FROM).to(TO).status(CallSession.CallStatus.ON_HOLD)
                    .agentCallSid(AGENT_CALL_SID).customerCallSid(CALL_SID).build());
            putSessionIntoRedis(CallSession.builder().callId(SECOND).tenantId(TENANT_ID).contactId(CONTACT_ID)
                    .from(FROM).to(TO).status(CallSession.CallStatus.ACTIVE).direction("CONSULTATION")
                    .conferenceName(OLD_CONF).customerCallSid(CALL_SID).build());

            call = mockStatic(Call.class);
            call.when(() -> Call.updater(anyString())).thenAnswer(inv -> updater(inv.getArgument(0)));
            com.twilio.rest.api.v2010.account.CallFetcher fetcher =
                    mock(com.twilio.rest.api.v2010.account.CallFetcher.class);
            Call live = mock(Call.class);
            when(live.getStatus()).thenAnswer(inv -> customerStatus);
            when(fetcher.fetch(any(com.twilio.http.TwilioRestClient.class))).thenReturn(live);
            call.when(() -> Call.fetcher(anyString())).thenReturn(fetcher);

            // conference SID = friendly name; participants are "conference|callSid"
            conference = mockStatic(Conference.class);
            conference.when(Conference::reader).thenAnswer(inv -> {
                ConferenceReader reader = mock(ConferenceReader.class);
                Conference found = mock(Conference.class);
                when(reader.setFriendlyName(anyString())).thenAnswer(n -> {
                    when(found.getSid()).thenReturn(n.getArgument(0));
                    return reader;
                });
                when(reader.setStatus(any())).thenReturn(reader);
                when(reader.setPageSize(org.mockito.ArgumentMatchers.anyLong())).thenReturn(reader);
                com.twilio.base.Page<Conference> page = mock(com.twilio.base.Page.class);
                when(page.getRecords()).thenReturn(List.of(found));
                when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class))).thenReturn(page);
                return reader;
            });
            participant = mockStatic(Participant.class);
            participant.when(() -> Participant.fetcher(anyString(), anyString())).thenAnswer(inv -> {
                String key = inv.getArgument(0) + "|" + inv.getArgument(1);
                var participantFetcher = mock(com.twilio.rest.api.v2010.account.conference.ParticipantFetcher.class);
                when(participantFetcher.fetch(any(com.twilio.http.TwilioRestClient.class))).thenAnswer(x -> {
                    if (participants.contains(key)) {
                        return mock(Participant.class);
                    }
                    throw new ApiException("not found", 20404, "", 404, null);
                });
                return participantFetcher;
            });
        }

        @org.junit.jupiter.api.AfterEach
        void close() {
            call.close();
            conference.close();
            participant.close();
        }

        private CallUpdater updater(String sid) {
            return updaters.computeIfAbsent(sid, key -> {
                CallUpdater updater = mock(CallUpdater.class);
                when(updater.setTwiml(any(Twiml.class))).thenAnswer(inv -> {
                    String twiml = inv.<Twiml>getArgument(0).toString();
                    redirects.add(key + (twiml.contains(NEW_CONF) ? ">new" : ">old"));
                    return updater;
                });
                when(updater.setStatus(any())).thenReturn(updater);
                when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                return updater;
            });
        }

        private void fails(String sid, RuntimeException... errors) {
            CallUpdater target = updater(sid);
            Call answered = mock(Call.class);
            org.mockito.Mockito.doThrow(errors[0]).doReturn(answered)
                    .when(target).update(any(com.twilio.http.TwilioRestClient.class));
        }

        private ApiException rejected() {
            return new ApiException("rejected", 21220, "", 400, null);
        }

        private ApiException timeout() {
            return new ApiException("Read timed out", new java.net.SocketTimeoutException("Read timed out"));
        }

        private void bridge() {
            adapter.bridgeCalls(CALL_SID, SECOND, NEW_CONTACT);
        }

        private void assertNotTransferred(String restoredStatus) {
            verify(contactService).releaseContactTransferMark(eq(CONTACT_ID), eq(TENANT_ID), eq(restoredStatus), any());
            verify(contactService, never()).confirmContactTransfer(any(), any(), any());
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.ON_HOLD);
            assertThat(adapter.getCallSession(SECOND).getDirection()).isEqualTo("CONSULTATION");
            assertThat(adapter.getCallSession(SECOND).getContactId()).isEqualTo(CONTACT_ID);
            verify(updater(AGENT_CALL_SID), never()).update(any(com.twilio.http.TwilioRestClient.class));
            verify(eventPublisher, never()).publishTransferred(anyString(), any(), any(), any(), any(), any(), any());
        }

        private void assertHandedOver() {
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.TRANSFERRED);
            assertThat(adapter.getCallSession(SECOND).getContactId()).isEqualTo(NEW_CONTACT);
            assertThat(adapter.getCallSession(SECOND).getDirection()).isNull();
            verify(contactService, never()).releaseContactTransferMark(any(), any(), any(), any());
            verify(contactService).confirmContactTransfer(eq(CONTACT_ID), eq(TENANT_ID), any());
            assertThat(attemptMarkers).isEmpty();
        }

        @Test
        @DisplayName("sukces: Agent2, klient, potem noga Agent1")
        void success() {
            bridge();

            assertThat(redirects).containsExactly(SECOND + ">new", CALL_SID + ">new");
            assertHandedOver();
        }

        @Test
        @DisplayName("nie udalo sie oznaczyc kontaktu: zadna noga nie rusza")
        void markFails() {
            org.mockito.Mockito.doThrow(new IllegalStateException("db"))
                    .when(contactService).markContactTransferPending(any(), any(), any());

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.TelephonyException.class);

            assertThat(redirects).isEmpty();
        }

        @Test
        @DisplayName("redirect Agent2 odrzucony (4xx): klient nie rusza, kontakt przywrocony")
        void agentRedirectRejected() {
            fails(SECOND, rejected());

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.TelephonyException.class)
                    .isNotInstanceOf(TelephonyAdapter.CallStateUnknownException.class);

            assertThat(redirects).containsExactly(SECOND + ">new");
            assertNotTransferred("ACTIVE");
        }

        @Test
        @DisplayName("redirect Agent2 bez odpowiedzi: Agent2 wraca do konsultacji, klient nie rusza")
        void agentRedirectTimesOut() {
            fails(SECOND, timeout());

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);

            assertThat(redirects).containsExactly(SECOND + ">new", SECOND + ">old");
            assertNotTransferred("ACTIVE");
        }

        @Test
        @DisplayName("redirect klienta odrzucony, klient na linii: Agent2 wraca, kontakt przywrocony")
        void customerRedirectRejected() {
            fails(CALL_SID, rejected());

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.TelephonyException.class);

            assertThat(redirects).containsExactly(SECOND + ">new", CALL_SID + ">new", SECOND + ">old");
            assertNotTransferred("ACTIVE");
        }

        @Test
        @DisplayName("redirect klienta odrzucony, bo klient sie rozlaczyl: kontakt COMPLETED, nie ACTIVE")
        void customerGone() {
            fails(CALL_SID, rejected());
            customerStatus = Call.Status.COMPLETED;

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.TelephonyException.class);

            assertNotTransferred("COMPLETED");
        }

        @Test
        @DisplayName("powrot Agent2 tez nieudany: blad oryginalny, kontakt i tak przywrocony")
        void compensationFails() {
            fails(CALL_SID, rejected());
            CallUpdater agent2 = updater(SECOND);
            Call answered = mock(Call.class);
            org.mockito.Mockito.doReturn(answered).doThrow(timeout())
                    .when(agent2).update(any(com.twilio.http.TwilioRestClient.class));

            assertThatThrownBy(this::bridge).hasMessageContaining("klienta");

            assertNotTransferred("ACTIVE");
        }

        @Test
        @DisplayName("redirect klienta bez odpowiedzi, klient jest w nowej konferencji: sukces")
        void customerTimeoutButApplied() {
            fails(CALL_SID, timeout());
            participants.add(NEW_CONF + "|" + CALL_SID);

            bridge();

            assertThat(redirects).containsExactly(SECOND + ">new", CALL_SID + ">new");
            assertHandedOver();
        }

        @Test
        @DisplayName("redirect klienta bez odpowiedzi, klient w starej konferencji: Agent2 wraca")
        void customerTimeoutNotApplied() {
            fails(CALL_SID, timeout());
            participants.add(OLD_CONF + "|" + CALL_SID);

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);

            assertThat(redirects).containsExactly(SECOND + ">new", CALL_SID + ">new", SECOND + ">old");
            assertNotTransferred("ACTIVE");
        }

        @Test
        @DisplayName("polozenie klienta nieznane: zadna noga nie jest ruszana, ponowienie bez dostepu tez nie")
        void customerLocationUnknown() {
            fails(CALL_SID, timeout());

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            assertThat(redirects).containsExactly(SECOND + ">new", CALL_SID + ">new");
            assertNotTransferred("ACTIVE");

            redirects.clear();
            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            assertThat(redirects).isEmpty();
        }

        @Test
        @DisplayName("ponowienie po nieznanym wyniku, klient juz w nowej konferencji: bez redirectu klienta")
        void retryFindsCustomerMoved() {
            fails(CALL_SID, timeout());
            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            redirects.clear();
            participants.add(NEW_CONF + "|" + CALL_SID);
            participants.add(NEW_CONF + "|" + SECOND);
            org.mockito.Mockito.clearInvocations(contactService);

            bridge();

            assertThat(redirects).isEmpty();
            assertHandedOver();
        }

        @Test
        @DisplayName("ponowienie po odrzuconym redirectcie klienta: pelny bridge przechodzi")
        void retryAfterFailure() {
            fails(CALL_SID, rejected());
            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.TelephonyException.class);
            participants.add(OLD_CONF + "|" + CALL_SID);
            org.mockito.Mockito.clearInvocations(contactService);

            bridge();

            assertHandedOver();
        }

        @Test
        @DisplayName("anulowanie po nieznanym wyniku: nie rozlacza, dopoki klient moze byc w nowej konferencji")
        void cancelAfterUnknownOutcomeIsRefused() {
            fails(CALL_SID, timeout());
            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            participants.add(NEW_CONF + "|" + CALL_SID);
            assertThatThrownBy(() -> adapter.requireCustomerNotHandedOver(SECOND))
                    .isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            // the initiator's main-call hangup would end the customer's leg, which sits in the new conference
            assertThatThrownBy(() -> adapter.requireCustomerNotHandedOver(CALL_SID))
                    .isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
        }

        @Test
        @DisplayName("rozlaczenie po nieznanym wyniku, klient jednak w starej konferencji: dozwolone")
        void cancelAfterFailureWithCustomerStillThere() {
            fails(CALL_SID, timeout());
            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            participants.add(OLD_CONF + "|" + CALL_SID);

            assertThatNoException().isThrownBy(() -> adapter.requireCustomerNotHandedOver(SECOND));
            assertThatNoException().isThrownBy(() -> adapter.requireCustomerNotHandedOver(CALL_SID));
        }

        @Test
        @DisplayName("anulowana konsultacja przy kliencie w starej konferencji usuwa slady proby")
        void cancelledConsultationClearsNotes() {
            fails(CALL_SID, timeout());
            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            assertThat(attemptMarkers).hasSize(2);
            participants.add(OLD_CONF + "|" + CALL_SID);

            adapter.hangupCall(SECOND);

            assertThat(attemptMarkers).isEmpty();
        }

        @Test
        @DisplayName("rozlaczenie z UUID kontaktu (bez sip_call_id) tez jest chronione")
        void guardResolvesContactUuid() {
            fails(CALL_SID, timeout());
            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            StringRedisTemplate redis = (StringRedisTemplate)
                    org.springframework.test.util.ReflectionTestUtils.getField(adapter, "stringRedisTemplate");
            ValueOperations<String, String> ops = redis.opsForValue();
            when(ops.get("contact-session-index:" + CONTACT_ID)).thenReturn(CALL_SID);

            assertThatThrownBy(() -> adapter.requireCustomerNotHandedOver(CONTACT_ID.toString()))
                    .isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
        }

        private void customerSessionEnds() {
            putSessionIntoRedis(adapter.getCallSession(CALL_SID).withStatus(CallSession.CallStatus.ENDED));
        }

        @Test
        @DisplayName("klient rozlaczyl sie w trakcie, Twilio nie odpowiada o stanie: COMPLETED z sesji")
        void customerGoneBySessionWhenTwilioCannotTell() {
            CallUpdater customer = updater(CALL_SID);
            org.mockito.Mockito.doAnswer(inv -> {
                customerSessionEnds();
                throw timeout();
            }).when(customer).update(any(com.twilio.http.TwilioRestClient.class));
            call.when(() -> Call.fetcher(anyString())).thenThrow(new IllegalStateException("unreachable"));

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);

            verify(contactService).releaseContactTransferMark(eq(CONTACT_ID), eq(TENANT_ID), eq("COMPLETED"), any());
        }

        @Test
        @DisplayName("nie udalo sie zapisac proby w Redis: pewny blad, klient nie ruszony")
        void attemptNoteFails() {
            StringRedisTemplate redis = (StringRedisTemplate)
                    org.springframework.test.util.ReflectionTestUtils.getField(adapter, "stringRedisTemplate");
            ValueOperations<String, String> ops = redis.opsForValue();
            org.mockito.Mockito.doThrow(new IllegalStateException("redis")).when(ops).set(
                    org.mockito.ArgumentMatchers.startsWith("consult-bridge-attempt"), anyString(), any(Duration.class));

            assertThatThrownBy(this::bridge).isInstanceOf(TelephonyAdapter.TelephonyException.class)
                    .isNotInstanceOf(TelephonyAdapter.CallStateUnknownException.class);

            assertThat(redirects).containsExactly(SECOND + ">new", SECOND + ">old");
            assertNotTransferred("ACTIVE");
        }

        @Test
        @DisplayName("bledy po przekierowaniu klienta (noga Agent1, RabbitMQ, wtyczki) nie przerywaja przekazania")
        void failuresAfterPointOfNoReturnAreSwallowed() {
            fails(AGENT_CALL_SID, timeout());
            org.mockito.Mockito.doThrow(new IllegalStateException("plugins"))
                    .when(contactService).confirmContactTransfer(any(), any(), any());
            org.mockito.Mockito.doThrow(new org.springframework.amqp.AmqpException("broker"))
                    .when(eventPublisher).publishTransferred(anyString(), any(), any(), any(), any(), any(), any());

            assertThatNoException().isThrownBy(this::bridge);

            assertThat(adapter.getCallSession(SECOND).getContactId()).isEqualTo(NEW_CONTACT);
        }
    }

    // =========================================================================
    // getCallSession
    // =========================================================================

    @Nested
    @DisplayName("getCallSession()")
    class GetCallSession {

        @Test
        @DisplayName("powinien zwrócić sesję dla istniejącego callId")
        void shouldReturnSessionForExistingCallId() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            CallSession session = adapter.getCallSession(CALL_SID);
            assertThat(session.getCallId()).isEqualTo(CALL_SID);
        }

        @Test
        @DisplayName("powinien rzucić TelephonyException dla nieznanego callId")
        void shouldThrowForUnknownCallId() {
            assertThatThrownBy(() -> adapter.getCallSession("NIEZNANY"))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class);
        }
    }

    // =========================================================================
    // getActiveSessionCount
    // =========================================================================

    @Nested
    @DisplayName("getActiveSessionCount()")
    class ActiveSessionCount {

        @Test
        @DisplayName("po migracji na Redis zwraca -1 (skanowanie keyspace wyłączone ze względu na wydajność)")
        void shouldReturnMinusOneAfterRedisMigration() {
            adapter.handleWebhookStatusUpdate("CA001", FROM, TO, "ringing",     TENANT_ID, "inbound");
            adapter.handleWebhookStatusUpdate("CA002", FROM, TO, "in-progress", TENANT_ID, "inbound");

            // getActiveSessionCount() zwraca -1 po migracji na Redis.
            // Skanowanie wszystkich kluczy call-session:* byłoby operacją O(N) na keyspace.
            assertThat(adapter.getActiveSessionCount()).isEqualTo(-1);
        }
    }

    // =========================================================================
    // initiateCall – walidacja konfiguracji
    // =========================================================================

    @Nested
    @DisplayName("initiateCall() – walidacja konfiguracji")
    class InitiateCallValidation {

        @Test
        @DisplayName("brak phoneNumber powinien rzucić TelephonyException")
        void shouldThrowWhenPhoneNumberMissing() {
            twilioProperties.setPhoneNumber("");

            assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class)
                    .hasMessageContaining("twilio.phone-number");
        }

        @Test
        @DisplayName("błąd Twilio API powinien być opakowany w TelephonyException")
        void shouldWrapTwilioApiExceptionInTelephonyException() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator mockCreator = mock(CallCreator.class);
                when(mockCreator.setStatusCallback(any(java.net.URI.class))).thenReturn(mockCreator);
                when(mockCreator.setStatusCallbackMethod(any())).thenReturn(mockCreator);
                when(mockCreator.setStatusCallbackEvent(anyList())).thenReturn(mockCreator);
                ApiException apiError = new ApiException("Authentication failed", 20003, null, 401, null);
                // BE-058: adapter wywołuje create(TwilioRestClient), nie create()
                when(mockCreator.create(any(com.twilio.http.TwilioRestClient.class))).thenThrow(apiError);

                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any()))
                        .thenReturn(mockCreator);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class)
                        .hasMessageContaining("Twilio");
            }
        }

        @Test
        @DisplayName("BE-469: odrzucenie z numerem w komunikacie Twilio - brak numeru w logach i wyjatku, kod i status zostaja")
        void rejectionQuotingTheNumberDoesNotLeakIt() {
            ApiException apiError = new ApiException("The 'To' number " + PhoneLeakCapture.NUMBER + " is not valid",
                    21211, null, 400, null);
            try (PhoneLeakCapture logs = new PhoneLeakCapture();
                 MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator creator = creatorReturning(apiError);
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(creator);

                Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                        () -> adapter.initiateCall(TENANT_ID, FROM, PhoneLeakCapture.NUMBER, AGENT_ID, null, null));

                assertThat(thrown).isInstanceOf(TelephonyAdapter.TelephonyException.class)
                        .hasMessageContaining("code=21211 status=400");
                assertThat(org.assertj.core.util.Throwables.getStackTrace(thrown))
                        .doesNotContain(PhoneLeakCapture.DIGITS);
                assertThat(logs.text()).contains("21211").doesNotContain(PhoneLeakCapture.DIGITS);
            }
        }

        @Test
        @DisplayName("BE-469: utracona odpowiedz create() - ani wyjatek, ani suppressed z lookupu nie niosa numeru")
        void lostResponseQuotingTheNumberDoesNotLeakIt() {
            try (PhoneLeakCapture logs = new PhoneLeakCapture();
                 MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator creator = creatorReturning(new com.twilio.exception.ApiConnectionException(
                        "POST To=" + PhoneLeakCapture.NUMBER + " timed out"));
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(creator);
                mockedCall.when(Call::reader).thenThrow(
                        new ApiException("bad " + PhoneLeakCapture.NUMBER, 21211, null, 400, null));

                Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(
                        () -> adapter.initiateCall(TENANT_ID, FROM, PhoneLeakCapture.NUMBER, AGENT_ID, null, null));

                assertThat(thrown).isInstanceOf(com.twilio.exception.ApiConnectionException.class);
                assertThat(org.assertj.core.util.Throwables.getStackTrace(thrown))
                        .doesNotContain(PhoneLeakCapture.DIGITS);
                assertThat(logs.text()).doesNotContain(PhoneLeakCapture.DIGITS);
            }
        }

        private CallCreator creatorReturning(Object result) {
            CallCreator mockCreator = mock(CallCreator.class);
            when(mockCreator.setStatusCallback(any(java.net.URI.class))).thenReturn(mockCreator);
            when(mockCreator.setStatusCallbackMethod(any())).thenReturn(mockCreator);
            when(mockCreator.setStatusCallbackEvent(anyList())).thenReturn(mockCreator);
            if (result instanceof RuntimeException ex) {
                when(mockCreator.create(any(com.twilio.http.TwilioRestClient.class))).thenThrow(ex);
            } else {
                when(mockCreator.create(any(com.twilio.http.TwilioRestClient.class))).thenReturn((Call) result);
            }
            return mockCreator;
        }

        @Test
        @DisplayName("BE-238 R1: awaria po udanym create() (publikacja zdarzenia) NIE rzuca - sesja z callSid wraca")
        void postCreateFailuresDoNotThrow() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                Call call = mock(Call.class);
                when(call.getSid()).thenReturn(CALL_SID);
                when(call.getStatus()).thenReturn(null); // unmappable status must not break a placed call
                CallCreator creator = creatorReturning(call);
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(creator);
                doThrow(new RuntimeException("rabbit down")).when(eventPublisher)
                        .publishOutbound(any(), any(), any(), any(), any(), any());

                com.contactcenter.domain.telephony.CallSession session =
                        adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null);

                assertThat(session.getCallId()).isEqualTo(CALL_SID);
            }
        }

        @Test
        @DisplayName("BE-238 R1: timeout / ApiConnectionException = wynik nieznany -> NIE TelephonyException (wolajacy nie moze oznaczyc 'nie powstalo')")
        void connectionFailureIsAnUnknownOutcomeNotATelephonyException() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator creator = creatorReturning(new com.twilio.exception.ApiConnectionException("timeout"));
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(creator);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class)
                        .isNotInstanceOf(TelephonyAdapter.TelephonyException.class);
            }
        }
    }

    // =========================================================================
    // BE-232 - utracona odpowiedz create(): rozstrzygniecie stanu zapytaniem do Twilio
    // =========================================================================

    @Nested
    @DisplayName("BE-232: utracona odpowiedz create() - twarda idempotencja po stronie Twilio")
    class LostCreateResponse {

        private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry();

        private CallCreator lostResponseCreator() {
            CallCreator mockCreator = mock(CallCreator.class);
            when(mockCreator.setStatusCallback(any(java.net.URI.class))).thenReturn(mockCreator);
            when(mockCreator.setStatusCallbackMethod(any())).thenReturn(mockCreator);
            when(mockCreator.setStatusCallbackEvent(anyList())).thenReturn(mockCreator);
            when(mockCreator.create(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(new com.twilio.exception.ApiConnectionException("Read timed out"));
            return mockCreator;
        }

        @SuppressWarnings("unchecked")
        private com.twilio.rest.api.v2010.account.CallReader readerReturning(java.util.List<Call> calls) {
            var reader = mock(com.twilio.rest.api.v2010.account.CallReader.class);
            when(reader.setTo(any(com.twilio.type.PhoneNumber.class))).thenReturn(reader);
            when(reader.setFrom(any(com.twilio.type.PhoneNumber.class))).thenReturn(reader);
            when(reader.setPageSize(any(Long.class))).thenReturn(reader);
            com.twilio.base.Page<Call> page = mock(com.twilio.base.Page.class);
            when(page.getRecords()).thenReturn(calls);
            when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class))).thenReturn(page);
            return reader;
        }

        private Call callCreatedAt(java.time.ZonedDateTime createdAt) {
            Call call = mock(Call.class);
            when(call.getSid()).thenReturn(CALL_SID);
            when(call.getDateCreated()).thenReturn(createdAt);
            return call;
        }

        @Test
        @DisplayName("odpowiedz utracona PO utworzeniu polaczenia -> polaczenie przejete, brak wyjatku (dialer nie wybiera ponownie)")
        void lostResponseWithExistingCallIsAdopted() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of(callCreatedAt(java.time.ZonedDateTime.now())));
                mockedCall.when(Call::reader).thenReturn(reader);

                com.contactcenter.domain.telephony.CallSession session =
                        adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null);

                assertThat(session.getCallId()).isEqualTo(CALL_SID);
                assertThat(meters.get("dialer.call_lookup").tags("source", "adapter", "result", "FOUND")
                        .counter().count()).isEqualTo(1.0);
                assertThat(meters.get("dialer.call_state_lost").tags("source", "adapter").counter().count())
                        .isZero();
            }
        }

        @Test
        @DisplayName("odpowiedz utracona, w Twilio brak polaczenia -> stan nieustalony: wyjatek + dialer.call_state_lost")
        void lostResponseWithoutCallStaysUnknown() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of());
                mockedCall.when(Call::reader).thenReturn(reader);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class);

                assertThat(meters.get("dialer.call_lookup").tags("source", "adapter", "result", "NOT_FOUND")
                        .counter().count()).isEqualTo(1.0);
                assertThat(meters.get("dialer.call_state_lost").tags("source", "adapter").counter().count())
                        .isEqualTo(1.0);
            }
        }

        @Test
        @DisplayName("polaczenie 15 s PRZED proba (margines to tylko kilka sekund) nie jest adoptowane")
        void callCreatedBeforeTheAttemptIsIgnored() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of(callCreatedAt(java.time.ZonedDateTime.now().minusSeconds(15))));
                mockedCall.when(Call::reader).thenReturn(reader);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class);
            }
        }

        @Test
        @DisplayName("odpowiedz utracona i lookup w Twilio rzuca -> oryginalny wyjatek + call_lookup UNKNOWN")
        void lookupFailureKeepsTheOriginalException() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of());
                when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new com.twilio.exception.ApiConnectionException("lookup timeout"));
                mockedCall.when(Call::reader).thenReturn(reader);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class)
                        .hasMessage("ApiConnectionException");

                assertThat(meters.get("dialer.call_lookup").tags("source", "adapter", "result", "UNKNOWN")
                        .counter().count()).isEqualTo(1.0);
            }
        }

        @Test
        @DisplayName("jednoznaczne odrzucenie przez Twilio (ApiException) NIE uruchamia lookupu")
        void definiteRejectionDoesNotTriggerLookup() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator mockCreator = mock(CallCreator.class);
                when(mockCreator.setStatusCallback(any(java.net.URI.class))).thenReturn(mockCreator);
                when(mockCreator.setStatusCallbackMethod(any())).thenReturn(mockCreator);
                when(mockCreator.setStatusCallbackEvent(anyList())).thenReturn(mockCreator);
                when(mockCreator.create(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new ApiException("bad number", 21211, null, 400, null));
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(mockCreator);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class);

                mockedCall.verify(Call::reader, org.mockito.Mockito.never());
            }
        }

        @Test
        @DisplayName("dwoch kandydatow -> niejednoznaczne: bez adopcji, wyjatek + call_state_lost")
        void twoCandidatesAreNotAdopted() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of(
                        callCreatedAt(java.time.ZonedDateTime.now()), callCreatedAt(java.time.ZonedDateTime.now())));
                mockedCall.when(Call::reader).thenReturn(reader);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class);

                assertThat(meters.get("dialer.call_state_lost").tags("source", "adapter").counter().count())
                        .isEqualTo(1.0);
            }
        }

        @Test
        @DisplayName("kandydat, ktorego sid jest juz powiazany z kontaktem, jest pomijany")
        void alreadyLinkedSidIsSkipped() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            when(contactService.findContactIdByCallSid(CALL_SID, TENANT_ID))
                    .thenReturn(Optional.of(UUID.randomUUID()));
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of(callCreatedAt(java.time.ZonedDateTime.now())));
                mockedCall.when(Call::reader).thenReturn(reader);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class);
                assertThat(meters.get("dialer.call_lookup").tags("source", "adapter", "result", "NOT_FOUND")
                        .counter().count()).isEqualTo(1.0);
            }
        }

        @Test
        @DisplayName("429 przy lookupie -> UNKNOWN, oryginalny wyjatek")
        void rateLimitedLookupIsUnknown() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of());
                when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new ApiException("Too Many Requests", 20429, null, 429, null));
                mockedCall.when(Call::reader).thenReturn(reader);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class);
                assertThat(meters.get("dialer.call_lookup").tags("source", "adapter", "result", "UNKNOWN")
                        .counter().count()).isEqualTo(1.0);
                assertThat(adapter.findOutboundCall(TENANT_ID, TO, java.time.Instant.now()))
                        .isEqualTo(TelephonyAdapter.CallLookup.UNKNOWN);
            }
        }

        @Test
        @DisplayName("persistOutboundContact zwraca null po adopcji (blad DB) -> sesja nadal zwrocona, bez wyjatku")
        void adoptionSurvivesFailedContactPersist() {
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            doThrow(new RuntimeException("db down")).when(contactService).insertContact(any());
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of(callCreatedAt(java.time.ZonedDateTime.now())));
                mockedCall.when(Call::reader).thenReturn(reader);

                com.contactcenter.domain.telephony.CallSession session =
                        adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null);

                assertThat(session.getCallId()).isEqualTo(CALL_SID);
                assertThat(session.getContactId()).isNull();
            }
        }

        @Test
        @DisplayName("wyscig webhook <-> adopcja: minimalna sesja z webhooka (ACTIVE) nie jest cofnieta, a adopcja dopina contactId")
        void adoptionDoesNotRewindStatusStoredByAnEarlyWebhook() {
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "outbound-api");
            assertThat(adapter.getSession(CALL_SID).orElseThrow().getContactId()).isNull();
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator lost = lostResponseCreator();
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(lost);
                var reader = readerReturning(java.util.List.of(callCreatedAt(java.time.ZonedDateTime.now())));
                mockedCall.when(Call::reader).thenReturn(reader);

                adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null);

                var stored = adapter.getSession(CALL_SID).orElseThrow();
                assertThat(stored.getStatus()).isEqualTo(com.contactcenter.domain.telephony.CallSession.CallStatus.ACTIVE);
                assertThat(stored.getContactId()).isNotNull();
                assertThat(stored.getAgentId()).isEqualTo(AGENT_ID);
            }
        }

        @Test
        @DisplayName("findOutboundCall: FOUND / NOT_FOUND / UNKNOWN (blad)")
        void findOutboundCallResults() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                java.time.Instant since = java.time.Instant.now().minusSeconds(60);
                var found = readerReturning(java.util.List.of(callCreatedAt(java.time.ZonedDateTime.now())));
                var none = readerReturning(java.util.List.of());
                var failing = readerReturning(java.util.List.of());
                when(failing.firstPage(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new com.twilio.exception.ApiConnectionException("down"));

                mockedCall.when(Call::reader).thenReturn(found);
                assertThat(adapter.findOutboundCall(TENANT_ID, TO, since))
                        .isEqualTo(TelephonyAdapter.CallLookup.FOUND);
                mockedCall.when(Call::reader).thenReturn(none);
                assertThat(adapter.findOutboundCall(TENANT_ID, TO, since))
                        .isEqualTo(TelephonyAdapter.CallLookup.NOT_FOUND);
                mockedCall.when(Call::reader).thenReturn(failing);
                assertThat(adapter.findOutboundCall(TENANT_ID, TO, since))
                        .isEqualTo(TelephonyAdapter.CallLookup.UNKNOWN);
            }
        }
    }

    // =========================================================================
    // resolvePhoneNumber – logika per-tenant > fallback globalny
    // =========================================================================

    @Nested
    @DisplayName("resolvePhoneNumber() – priorytet per-tenant nad globalnym")
    class ResolvePhoneNumber {

        private static final String PER_TENANT_NUMBER = "+48222333444";
        private static final String GLOBAL_NUMBER     = "+48111000111";

        @Test
        @DisplayName("tenant z per-tenant numerem → zwraca per-tenant numer")
        void shouldReturnPerTenantNumberWhenConfigured() {
            Tenant tenant = mock(Tenant.class);
            when(tenant.getTwilioPhoneNumber()).thenReturn(PER_TENANT_NUMBER);
            when(tenantService.findTenantEntity(TENANT_ID)).thenReturn(Optional.of(tenant));

            String result = adapter.resolvePhoneNumber(TENANT_ID);

            assertThat(result).isEqualTo(PER_TENANT_NUMBER);
        }

        @Test
        @DisplayName("tenant bez per-tenant numeru → zwraca globalny fallback")
        void shouldFallbackToGlobalNumberWhenPerTenantNotConfigured() {
            Tenant tenant = mock(Tenant.class);
            when(tenant.getTwilioPhoneNumber()).thenReturn(null);
            when(tenantService.findTenantEntity(TENANT_ID)).thenReturn(Optional.of(tenant));
            twilioProperties.setPhoneNumber(GLOBAL_NUMBER);

            String result = adapter.resolvePhoneNumber(TENANT_ID);

            assertThat(result).isEqualTo(GLOBAL_NUMBER);
        }

        @Test
        @DisplayName("tenant nieznaleziony → zwraca globalny fallback")
        void shouldFallbackToGlobalNumberWhenTenantNotFound() {
            when(tenantService.findTenantEntity(TENANT_ID)).thenReturn(Optional.empty());
            twilioProperties.setPhoneNumber(GLOBAL_NUMBER);

            String result = adapter.resolvePhoneNumber(TENANT_ID);

            assertThat(result).isEqualTo(GLOBAL_NUMBER);
        }

        @Test
        @DisplayName("brak per-tenant numeru i brak globalnego → rzuca TelephonyException")
        void shouldThrowWhenNoPhoneNumberAvailable() {
            Tenant tenant = mock(Tenant.class);
            when(tenant.getTwilioPhoneNumber()).thenReturn(null);
            when(tenantService.findTenantEntity(TENANT_ID)).thenReturn(Optional.of(tenant));
            twilioProperties.setPhoneNumber("");

            assertThatThrownBy(() -> adapter.resolvePhoneNumber(TENANT_ID))
                    .isInstanceOf(TelephonyAdapter.TelephonyException.class)
                    .hasMessageContaining("twilio.phone-number");
        }

        @Test
        @DisplayName("per-tenant numer ma wyższy priorytet niż globalny")
        void perTenantNumberTakesPrecedenceOverGlobal() {
            Tenant tenant = mock(Tenant.class);
            when(tenant.getTwilioPhoneNumber()).thenReturn(PER_TENANT_NUMBER);
            when(tenantService.findTenantEntity(TENANT_ID)).thenReturn(Optional.of(tenant));
            // globalny numer jest też ustawiony – powinien być ignorowany
            twilioProperties.setPhoneNumber(GLOBAL_NUMBER);

            String result = adapter.resolvePhoneNumber(TENANT_ID);

            assertThat(result).isEqualTo(PER_TENANT_NUMBER);
            assertThat(result).isNotEqualTo(GLOBAL_NUMBER);
        }

        @Test
        @DisplayName("null tenantId → pomija lookup i zwraca globalny fallback")
        void nullTenantIdShouldReturnGlobalFallback() {
            twilioProperties.setPhoneNumber(GLOBAL_NUMBER);

            String result = adapter.resolvePhoneNumber(null);

            assertThat(result).isEqualTo(GLOBAL_NUMBER);
            verify(tenantService, never()).findTenantEntity(any());
        }
    }

    // =========================================================================
    // resolveAccountSid i onTwilioConfigChanged – per-tenant cache
    // =========================================================================

    @Nested
    @DisplayName("resolveAccountSid() i onTwilioConfigChanged() – per-tenant cache")
    class PerTenantClientCacheTests {

        @Test
        @DisplayName("resolveAccountSid() zwraca per-tenant accountSid gdy config istnieje")
        void resolveAccountSid_perTenantConfig_returnsPerTenantSid() {
            TenantTwilioConfigDecrypted config = new TenantTwilioConfigDecrypted(
                    "ACperTenant123456789012345678901234", "perTenantAuthToken",
                    null, null, null, null, null);
            when(tenantTwilioConfigService.getDecryptedConfig(TENANT_ID))
                    .thenReturn(Optional.of(config));

            String result = adapter.resolveAccountSid(TENANT_ID);

            assertThat(result).isEqualTo("ACperTenant123456789012345678901234");
        }

        @Test
        @DisplayName("resolveAccountSid() zwraca globalny accountSid gdy brak per-tenant config")
        void resolveAccountSid_noPerTenantConfig_returnsGlobal() {
            when(tenantTwilioConfigService.getDecryptedConfig(TENANT_ID))
                    .thenReturn(Optional.empty());

            String result = adapter.resolveAccountSid(TENANT_ID);

            assertThat(result).isEqualTo("ACtest12345678901234567890123456");
        }

        @Test
        @DisplayName("resolveAccountSid(null) zwraca globalny accountSid")
        void resolveAccountSid_nullTenantId_returnsGlobal() {
            String result = adapter.resolveAccountSid(null);
            assertThat(result).isEqualTo("ACtest12345678901234567890123456");
        }

        @Test
        @DisplayName("onTwilioConfigChanged() inwaliduje cache dla tenanta bez rzucania wyjątku")
        void onTwilioConfigChanged_invalidatesCache() {
            // Upewnij się że cache jest zainicjowany (init() wywołano w setUp)
            // onTwilioConfigChanged nie rzuca wyjątku nawet gdy wpis nie był w cache
            assertThatNoException().isThrownBy(() ->
                    adapter.onTwilioConfigChanged(new TwilioConfigChangedEvent(TENANT_ID)));
        }
    }

    @Nested
    @DisplayName("redirectCall - przekierowanie trwajacego polaczenia (BE-306)")
    class RedirectCall {

        private static final String TWIML = "<Response><Hangup/></Response>";

        private void redirectFailing(RuntimeException failure, Class<? extends Throwable> expected) {
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                call.when(() -> Call.updater(CALL_SID)).thenReturn(updater);
                when(updater.setTwiml(any(Twiml.class))).thenReturn(updater);
                when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenThrow(failure);

                assertThatThrownBy(() -> adapter.redirectCall(TENANT_ID, CALL_SID, TWIML))
                        .isExactlyInstanceOf(expected);
            }
        }

        @Test
        @DisplayName("sukces: TwiML wyslany klientem tenanta")
        void success() {
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                call.when(() -> Call.updater(CALL_SID)).thenReturn(updater);
                when(updater.setTwiml(any(Twiml.class))).thenReturn(updater);

                adapter.redirectCall(TENANT_ID, CALL_SID, TWIML);

                verify(updater).update(any(com.twilio.http.TwilioRestClient.class));
                verify(tenantTwilioConfigService).getDecryptedConfig(TENANT_ID);
            }
        }

        @Test
        @DisplayName("odpowiedz 4xx lub brak polaczenia z Twilio: na pewno nie przekierowano")
        void certainlyNotRedirected() {
            redirectFailing(new ApiException("not in-progress", 21220, null, 400, null),
                    TelephonyAdapter.TelephonyException.class);
            redirectFailing(new ApiException("refused", new java.net.ConnectException("refused")),
                    TelephonyAdapter.TelephonyException.class);
            redirectFailing(new ApiException("dns", new java.net.UnknownHostException("api.twilio.com")),
                    TelephonyAdapter.TelephonyException.class);
            redirectFailing(new ApiException("connect", new org.apache.http.conn.ConnectTimeoutException("t")),
                    TelephonyAdapter.TelephonyException.class);
        }

        @Test
        @DisplayName("stan polaczenia: zywe tylko queued/ringing/in-progress, 404 = brak, blad = nie wiadomo")
        void callLiveness() {
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                com.twilio.rest.api.v2010.account.CallFetcher fetcher =
                        mock(com.twilio.rest.api.v2010.account.CallFetcher.class);
                Call resource = mock(Call.class);
                call.when(() -> Call.fetcher(CALL_SID)).thenReturn(fetcher);
                when(fetcher.fetch(any(com.twilio.http.TwilioRestClient.class)))
                        .thenReturn(resource, resource)
                        .thenThrow(new ApiException("gone", 20404, null, 404, null))
                        .thenThrow(new ApiException("read", new java.net.SocketTimeoutException("t")));
                when(resource.getStatus()).thenReturn(Call.Status.IN_PROGRESS, Call.Status.COMPLETED);

                assertThat(adapter.isCallLive(TENANT_ID, CALL_SID)).isTrue();
                assertThat(adapter.isCallLive(TENANT_ID, CALL_SID)).isFalse();
                assertThat(adapter.isCallLive(TENANT_ID, CALL_SID)).isFalse();
                assertThatThrownBy(() -> adapter.isCallLive(TENANT_ID, CALL_SID))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class);
            }
        }

        @Test
        @DisplayName("konferencja czekajaca na moderatora (init) liczy sie, zakonczona nie")
        void activeConference() {
            try (MockedStatic<Conference> conferences = mockStatic(Conference.class)) {
                ConferenceReader reader = mock(ConferenceReader.class);
                conferences.when(Conference::reader).thenReturn(reader);
                when(reader.setFriendlyName("contact-x")).thenReturn(reader);
                when(reader.setPageSize(org.mockito.ArgumentMatchers.anyLong())).thenReturn(reader);
                Conference waiting = mock(Conference.class);
                when(waiting.getStatus()).thenReturn(Conference.Status.INIT);
                Conference ended = mock(Conference.class);
                when(ended.getStatus()).thenReturn(Conference.Status.COMPLETED);
                @SuppressWarnings("unchecked")
                com.twilio.base.Page<Conference> page = mock(com.twilio.base.Page.class);
                when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class))).thenReturn(page);
                when(page.getRecords()).thenReturn(List.of(ended, waiting), List.of(ended));

                assertThat(adapter.hasActiveConference(TENANT_ID, "contact-x")).isTrue();
                assertThat(adapter.hasActiveConference(TENANT_ID, "contact-x")).isFalse();

                when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new ApiException("read", new java.net.SocketTimeoutException("t")));
                assertThatThrownBy(() -> adapter.hasActiveConference(TENANT_ID, "contact-x"))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class);
            }
        }

        @Test
        @DisplayName("brak odpowiedzi lub 5xx: wynik nieznany")
        void unknownResult() {
            redirectFailing(new ApiException("read", new java.net.SocketTimeoutException("Read timed out")),
                    TelephonyAdapter.CallStateUnknownException.class);
            redirectFailing(new ApiException("server", 20500, null, 503, null),
                    TelephonyAdapter.CallStateUnknownException.class);
            redirectFailing(new com.twilio.exception.ApiConnectionException("no response"),
                    TelephonyAdapter.CallStateUnknownException.class);
        }
    }

    // =========================================================================
    // BE-317: contact of an inbound call created by the status callback
    // =========================================================================

    @Nested
    @DisplayName("BE-317: kontakt tworzony przez StatusCallback (persistContact)")
    class StatusCallbackContactCreation {

        private com.contactcenter.api.contact.dto.ContactResponse response(UUID contactId) {
            return new com.contactcenter.api.contact.dto.ContactResponse(contactId, TENANT_ID, null, null, null, null,
                    null, "PHONE", "INBOUND", "QUEUED", null, null, null, null, null, null, null, null, null, null,
                    java.util.Map.of(), null, null, null);
        }

        @Test
        @DisplayName("brak kontaktu: tworzony przez createContactForCall (ta sama blokada co /voice), sesja dostaje jego id")
        void createsThroughTheSharedIdempotentPath() {
            UUID contactId = UUID.randomUUID();
            when(contactService.findContactIdByCallSid(CALL_SID, TENANT_ID)).thenReturn(Optional.empty());
            when(contactService.createContactForCall(any(), eq(TENANT_ID), eq(false), eq(CALL_SID)))
                    .thenReturn(new ContactService.CallContact(response(contactId), true));

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            assertThat(adapter.getSession(CALL_SID).orElseThrow().getContactId()).isEqualTo(contactId);
            verify(contactService, never()).insertContact(any());
        }

        @Test
        @DisplayName("kontakt juz istnieje (utworzony przez /voice): nic nie jest tworzone")
        void reusesTheExistingContact() {
            UUID contactId = UUID.randomUUID();
            when(contactService.findContactIdByCallSid(CALL_SID, TENANT_ID)).thenReturn(Optional.of(contactId));

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            assertThat(adapter.getSession(CALL_SID).orElseThrow().getContactId()).isEqualTo(contactId);
            verify(contactService, never()).createContactForCall(any(), any(), anyBoolean(), any());
        }

        @Test
        @DisplayName("wyscig z /voice: kontakt pojawil sie miedzy odczytem a blokada - uzyty jest ten z /voice")
        void raceWithVoiceWebhookReusesItsContact() {
            UUID fromVoice = UUID.randomUUID();
            when(contactService.findContactIdByCallSid(CALL_SID, TENANT_ID)).thenReturn(Optional.empty());
            when(contactService.createContactForCall(any(), eq(TENANT_ID), eq(false), eq(CALL_SID)))
                    .thenReturn(new ContactService.CallContact(response(fromVoice), false));

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            assertThat(adapter.getSession(CALL_SID).orElseThrow().getContactId()).isEqualTo(fromVoice);
        }

        @Test
        @DisplayName("timeout blokady / blad bazy: sesja powstaje bez contactId, callback nie rzuca")
        void lockTimeoutKeepsTheCallHandled() {
            when(contactService.findContactIdByCallSid(CALL_SID, TENANT_ID)).thenReturn(Optional.empty());
            when(contactService.createContactForCall(any(), any(), anyBoolean(), any()))
                    .thenThrow(new org.springframework.jdbc.UncategorizedSQLException("lock", "SELECT",
                            new java.sql.SQLException("canceling statement due to lock timeout", "55P03")));

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "ringing", TENANT_ID, "inbound");

            assertThat(adapter.getSession(CALL_SID).orElseThrow().getContactId()).isNull();
        }
    }

    // =========================================================================
    // BE-311 - network error = ApiException without code / statusCode (no NPE)
    // =========================================================================

    @Nested
    @DisplayName("BE-311: blad sieciowy (ApiException bez code/statusCode) nie rzuca NPE")
    class NetworkErrorWithoutCode {

        private static final String CALL_SID_2 = "CB9876543210fedcba9876543210fedcba";
        private static final String AGENT2_CALL_SID = "CAagent2234567890abcdef1234567890";

        private ApiException networkError() {
            ApiException e = new ApiException("Read timed out", new java.net.SocketTimeoutException("Read timed out"));
            assertThat(e.getCode()).isNull();
            assertThat(e.getStatusCode()).isNull();
            return e;
        }

        private CallUpdater updaterThrowing(RuntimeException ex) {
            CallUpdater updater = mock(CallUpdater.class);
            when(updater.setStatus(any())).thenReturn(updater);
            when(updater.setTwiml(any(Twiml.class))).thenReturn(updater);
            when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenThrow(ex);
            return updater;
        }

        private CallUpdater updaterOk() {
            CallUpdater updater = mock(CallUpdater.class);
            when(updater.setStatus(any())).thenReturn(updater);
            when(updater.setTwiml(any(Twiml.class))).thenReturn(updater);
            when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
            return updater;
        }

        private CallSession activeSession(String callId, String agentCallSid) {
            return CallSession.builder()
                    .callId(callId)
                    .tenantId(TENANT_ID)
                    .from(FROM)
                    .to(TO)
                    .status(CallSession.CallStatus.ACTIVE)
                    .contactId(UUID.randomUUID())
                    .agentCallSid(agentCallSid)
                    .customerCallSid(callId)
                    .startedAt(java.time.Instant.now())
                    .answeredAt(java.time.Instant.now())
                    .build();
        }

        @Test
        @DisplayName("hangupCall: siec padla dwa razy przy rozlaczaniu nogi klienta -> CallStateUnknownException (nie NPE), sesja nadal ACTIVE")
        void hangupCustomerLegNetworkErrorTwiceIsStateUnknown() {
            putSessionIntoRedis(activeSession(CALL_SID, AGENT_CALL_SID));

            CallUpdater failing = updaterThrowing(networkError());
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(failing);

                assertThatThrownBy(() -> adapter.hangupCall(CALL_SID))
                        .isInstanceOf(TelephonyAdapter.CallStateUnknownException.class);
            }
            // retried once (2 attempts), session left untouched: the call may still be live
            verify(failing, org.mockito.Mockito.times(2)).update(any(com.twilio.http.TwilioRestClient.class));
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.ACTIVE);
            verify(eventPublisher, never()).publishHangup(anyString(), any(), any(), any(), anyString(), anyString(),
                    anyString());
        }

        @Test
        @DisplayName("hangupCall: siec padla przy rozlaczaniu nogi agenta -> brak wyjatku, sesja ENDED")
        void hangupAgentLegNetworkErrorIsSwallowed() {
            putSessionIntoRedis(activeSession(CALL_SID, AGENT_CALL_SID));

            CallUpdater ok = updaterOk();
            CallUpdater failing = updaterThrowing(networkError());
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(ok);
                mockedCall.when(() -> Call.updater(AGENT_CALL_SID)).thenReturn(failing);

                assertThatNoException().isThrownBy(() -> adapter.hangupCall(CALL_SID));
            }
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("handleWebhookStatusUpdate(completed): siec padla przy anulowaniu nogi agenta -> brak wyjatku, CALL_HANGUP opublikowany")
        void webhookHangupAgentLegNetworkErrorIsSwallowed() {
            putSessionIntoRedis(activeSession(CALL_SID, AGENT_CALL_SID));

            CallUpdater failing = updaterThrowing(networkError());
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                mockedCall.when(() -> Call.updater(AGENT_CALL_SID)).thenReturn(failing);

                assertThatNoException().isThrownBy(() ->
                        adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound"));
            }
            verify(eventPublisher).publishHangup(eq(CALL_SID), any(), eq(TENANT_ID), any(), eq(FROM), eq(TO),
                    eq("completed"));
        }

        @Test
        @DisplayName("bridgeCalls: siec padla przy konczeniu nogi Agent1 -> brak wyjatku, sesja1 TRANSFERRED")
        void bridgeAgent1LegNetworkErrorIsSwallowed() {
            adapter.registerIncomingCall(CALL_SID, FROM, TO, TENANT_ID, UUID.randomUUID());
            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "in-progress", TENANT_ID, "inbound");
            CallSession s1 = adapter.getCallSession(CALL_SID).withAgentCallSid(AGENT_CALL_SID);
            putSessionIntoRedis(s1);
            adapter.handleWebhookStatusUpdate(CALL_SID_2, TO, "+48111222333", "in-progress", TENANT_ID, "inbound");

            CallUpdater ok = updaterOk();
            CallUpdater failing = updaterThrowing(networkError());
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                mockedCall.when(() -> Call.updater(anyString())).thenReturn(ok);
                mockedCall.when(() -> Call.updater(AGENT_CALL_SID)).thenReturn(failing);

                assertThatNoException().isThrownBy(
                        () -> adapter.bridgeCalls(CALL_SID, CALL_SID_2, UUID.randomUUID()));
            }
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.TRANSFERRED);
        }

        @Test
        @DisplayName("hangupCall: siec padla raz, ponowienie OK -> brak wyjatku, sesja ENDED")
        void hangupCustomerLegRetriesOnceOnNetworkError() {
            putSessionIntoRedis(activeSession(CALL_SID, AGENT_CALL_SID));
            CallUpdater flaky = mock(CallUpdater.class);
            when(flaky.setStatus(any())).thenReturn(flaky);
            when(flaky.update(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(networkError()).thenReturn(mock(Call.class));
            CallUpdater ok = updaterOk();

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(flaky);
                mockedCall.when(() -> Call.updater(AGENT_CALL_SID)).thenReturn(ok);

                assertThatNoException().isThrownBy(() -> adapter.hangupCall(CALL_SID));
            }
            verify(flaky, org.mockito.Mockito.times(2)).update(any(com.twilio.http.TwilioRestClient.class));
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("hangupCall: ApiConnectionException (omija catch ApiException) dwa razy -> CallStateUnknownException, sesja ACTIVE")
        void hangupCustomerLegApiConnectionExceptionIsStateUnknown() {
            putSessionIntoRedis(activeSession(CALL_SID, AGENT_CALL_SID));
            CallUpdater failing = updaterThrowing(new com.twilio.exception.ApiConnectionException("no response"));

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(failing);

                assertThatThrownBy(() -> adapter.hangupCall(CALL_SID))
                        .isInstanceOf(TelephonyAdapter.CallStateUnknownException.class)
                        .hasCauseInstanceOf(com.twilio.exception.ApiConnectionException.class);
            }
            verify(failing, org.mockito.Mockito.times(2)).update(any(com.twilio.http.TwilioRestClient.class));
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.ACTIVE);
        }

        @Test
        @DisplayName("hangupCall: ApiConnectionException raz, ponowienie OK -> sesja ENDED")
        void hangupCustomerLegApiConnectionExceptionRetrySucceeds() {
            putSessionIntoRedis(activeSession(CALL_SID, AGENT_CALL_SID));
            CallUpdater flaky = mock(CallUpdater.class);
            when(flaky.setStatus(any())).thenReturn(flaky);
            when(flaky.update(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(new com.twilio.exception.ApiConnectionException("no response"))
                    .thenReturn(mock(Call.class));
            CallUpdater ok = updaterOk();

            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                mockedCall.when(() -> Call.updater(CALL_SID)).thenReturn(flaky);
                mockedCall.when(() -> Call.updater(AGENT_CALL_SID)).thenReturn(ok);

                assertThatNoException().isThrownBy(() -> adapter.hangupCall(CALL_SID));
            }
            assertThat(adapter.getCallSession(CALL_SID).getStatus()).isEqualTo(CallSession.CallStatus.ENDED);
        }

        @Test
        @DisplayName("isCallLive: siec padla -> TelephonyException (nie NPE, nie 'false')")
        void isCallLiveNetworkErrorIsTelephonyException() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                var fetcher = mock(com.twilio.rest.api.v2010.account.CallFetcher.class);
                when(fetcher.fetch(any(com.twilio.http.TwilioRestClient.class))).thenThrow(networkError());
                mockedCall.when(() -> Call.fetcher(CALL_SID)).thenReturn(fetcher);

                assertThatThrownBy(() -> adapter.isCallLive(TENANT_ID, CALL_SID))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class);
            }
        }

        @Test
        @DisplayName("initiateCall (BE-238): ApiException z bledu sieci = wynik NIEZNANY (nie TelephonyException), kontakt nie jest oznaczany ERROR")
        void initiateCallNetworkErrorIsUnknownOutcome() {
            io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
                    new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
            adapter.setLockSkipMetrics(new LockSkipMetrics(meters));
            ApiException original = networkError();
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator creator = mock(CallCreator.class);
                when(creator.setStatusCallback(any(java.net.URI.class))).thenReturn(creator);
                when(creator.setStatusCallbackMethod(any())).thenReturn(creator);
                when(creator.setStatusCallbackEvent(anyList())).thenReturn(creator);
                when(creator.create(any(com.twilio.http.TwilioRestClient.class))).thenThrow(original);
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(creator);
                var reader = mock(com.twilio.rest.api.v2010.account.CallReader.class);
                when(reader.setTo(any(com.twilio.type.PhoneNumber.class))).thenReturn(reader);
                when(reader.setFrom(any(com.twilio.type.PhoneNumber.class))).thenReturn(reader);
                when(reader.setPageSize(any(Long.class))).thenReturn(reader);
                when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class))).thenThrow(networkError());
                mockedCall.when(Call::reader).thenReturn(reader);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(com.twilio.exception.ApiConnectionException.class)
                        .isNotInstanceOf(TelephonyAdapter.TelephonyException.class)
                        .hasCauseInstanceOf(ApiException.class);
            }
            assertThat(meters.get("dialer.call_state_lost").tags("source", "adapter").counter().count())
                    .isEqualTo(1.0);
            verify(contactService, never()).updateContactStatusOnTelephonyEvent(any(), any(), eq("ERROR"), any());
        }

        @Test
        @DisplayName("initiateCall: siec padla, ale polaczenie istnieje w Twilio -> przejete, bez wyjatku")
        void initiateCallNetworkErrorWithExistingCallIsAdopted() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator creator = mock(CallCreator.class);
                when(creator.setStatusCallback(any(java.net.URI.class))).thenReturn(creator);
                when(creator.setStatusCallbackMethod(any())).thenReturn(creator);
                when(creator.setStatusCallbackEvent(anyList())).thenReturn(creator);
                when(creator.create(any(com.twilio.http.TwilioRestClient.class))).thenThrow(networkError());
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(creator);
                Call existing = mock(Call.class);
                when(existing.getSid()).thenReturn(CALL_SID);
                when(existing.getDateCreated()).thenReturn(java.time.ZonedDateTime.now());
                @SuppressWarnings("unchecked")
                com.twilio.base.Page<Call> page = mock(com.twilio.base.Page.class);
                when(page.getRecords()).thenReturn(java.util.List.of(existing));
                var reader = mock(com.twilio.rest.api.v2010.account.CallReader.class);
                when(reader.setTo(any(com.twilio.type.PhoneNumber.class))).thenReturn(reader);
                when(reader.setFrom(any(com.twilio.type.PhoneNumber.class))).thenReturn(reader);
                when(reader.setPageSize(any(Long.class))).thenReturn(reader);
                when(reader.firstPage(any(com.twilio.http.TwilioRestClient.class))).thenReturn(page);
                mockedCall.when(Call::reader).thenReturn(reader);

                CallSession session = adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null);

                assertThat(session.getCallId()).isEqualTo(CALL_SID);
            }
        }

        @Test
        @DisplayName("initiateCall: prawdziwe odrzucenie (HTTP 4xx) nadal = TelephonyException")
        void initiateCallRealRejectionStillTelephonyException() {
            try (MockedStatic<Call> mockedCall = mockStatic(Call.class)) {
                CallCreator creator = mock(CallCreator.class);
                when(creator.setStatusCallback(any(java.net.URI.class))).thenReturn(creator);
                when(creator.setStatusCallbackMethod(any())).thenReturn(creator);
                when(creator.setStatusCallbackEvent(anyList())).thenReturn(creator);
                when(creator.create(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new ApiException("Invalid number", 21211, null, 400, null));
                mockedCall.when(() -> Call.creator(any(), any(), (Twiml) any())).thenReturn(creator);

                assertThatThrownBy(() -> adapter.initiateCall(TENANT_ID, FROM, TO, AGENT_ID, null, null))
                        .isInstanceOf(TelephonyAdapter.TelephonyException.class);
            }
        }
    }

    // =========================================================================
    // Ring-first (BE-356)
    // =========================================================================

    @Nested
    @DisplayName("ring-first: noga agenta mobilnego (BE-356)")
    class RingFirstLeg {

        private static final String IDENTITY = "agent_0123456789abcdef0123456789abcdef_89abcdef";
        private static final String LEG_SID = "CAleg0123456789abcdef0123456789ab";
        private final UUID attemptId = UUID.fromString("dddddddd-0000-0000-0000-000000000009");
        private CallCreator creator;
        private Call createdCall;
        private final java.util.List<Object[]> creatorArgs = new java.util.ArrayList<>();

        @BeforeEach
        void givenCustomerCall() {
            TenantContext.setTenantId(TENANT_ID);
            putSessionIntoRedis(CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).from(FROM).to(TO)
                    .status(CallSession.CallStatus.RINGING).startedAt(java.time.Instant.now())
                    .contactId(CONTACT_ID).build());
            when(contactService.findCallSidByContactId(CONTACT_ID, TENANT_ID)).thenReturn(Optional.of(CALL_SID));
            creator = mock(CallCreator.class);
            createdCall = mock(Call.class);
            when(createdCall.getSid()).thenReturn(LEG_SID);
            when(creator.create(any(com.twilio.http.TwilioRestClient.class))).thenReturn(createdCall);
        }

        @AfterEach
        void clearTenant() {
            TenantContext.clear();
        }

        private AgentLegRequest request() {
            return new AgentLegRequest(attemptId, TENANT_ID, CONTACT_ID, AGENT_ID,
                    new AgentVoiceAddress(AGENT_ID, VoiceEndpoint.MOBILE, IDENTITY), "Sprzedaż · ••• ••• 123");
        }

        private MockedStatic<Call> stubCreator() {
            MockedStatic<Call> call = mockStatic(Call.class);
            call.when(() -> Call.creator(any(), any(), (Twiml) any())).thenAnswer(inv -> {
                creatorArgs.add(inv.getArguments());
                return creator;
            });
            return call;
        }

        @Test
        @DisplayName("noga: To = client:<identity> z contactId i etykietą (bez imienia i numeru), callback z attemptId, timeout, TwiML konferencji")
        void createsTheLegWithParametersAndCallback() {
            try (MockedStatic<Call> call = stubCreator()) {
                AgentLegHandle handle = adapter.startAgentLeg(request());

                assertThat(handle).isEqualTo(new AgentLegHandle(LEG_SID, CALL_SID));
            }

            Object[] args = creatorArgs.get(0);
            String to = args[0].toString();
            assertThat(to).startsWith("client:" + IDENTITY + "?contactId=" + CONTACT_ID + "&label=");
            assertThat(java.net.URLDecoder.decode(to.substring(to.indexOf("label=") + 6),
                    java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("Sprzedaż · ••• ••• 123");
            assertThat(to).doesNotContain("+").doesNotContain(" ");
            assertThat(args[1].toString()).isEqualTo("+48111000111");
            String twiml = args[2].toString();
            assertThat(twiml).contains("<Conference").contains("contact-" + CONTACT_ID)
                    .contains("startConferenceOnEnter=\"true\"");
            ArgumentCaptor<URI> callback = ArgumentCaptor.forClass(URI.class);
            verify(creator).setStatusCallback(callback.capture());
            assertThat(callback.getValue().toString()).isEqualTo("https://example.com/api/telephony/webhook/twilio"
                    + "/agent-leg?tenantId=" + TENANT_ID + "&attemptId=" + attemptId);
            verify(creator).setStatusCallbackEvent(List.of("initiated", "ringing", "answered", "completed"));
            verify(creator).setStatusCallbackMethod(com.twilio.http.HttpMethod.POST);
            verify(creator).setTimeout(30);
        }

        @Test
        @DisplayName("noga tylko dzwoni: sesja i kontakt bez zmian (RINGING, brak odebrania), SID nogi zapisany w sesji")
        void legOnlyLinksTheSession() {
            try (MockedStatic<Call> call = stubCreator()) {
                adapter.startAgentLeg(request());
            }

            CallSession session = adapter.getCallSession(CALL_SID);
            assertThat(session.getStatus()).isEqualTo(CallSession.CallStatus.RINGING);
            assertThat(session.getAnsweredAt()).isNull();
            assertThat(session.getAgentCallSid()).isEqualTo(LEG_SID);
            assertThat(session.getConferenceName()).isEqualTo("contact-" + CONTACT_ID);
            verify(contactService, never()).updateContactStatusOnTelephonyEvent(any(), any(), any(), any());
            verify(contactService, never()).assignAgent(any(), any(), any());
        }

        @Test
        @DisplayName("błąd sieci (ApiException bez kodu, ApiConnectionException): wynik NIEZNANY, jedno żądanie, bez ponowienia")
        void networkErrorIsUnknownAndNeverRetried() {
            when(creator.create(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(new ApiException("timeout", new java.net.SocketTimeoutException("read")));
            try (MockedStatic<Call> call = stubCreator()) {
                assertThatThrownBy(() -> adapter.startAgentLeg(request()))
                        .isInstanceOf(AgentLegException.OutcomeUnknown.class);
            }
            verify(creator, times(1)).create(any(com.twilio.http.TwilioRestClient.class));

            when(creator.create(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(new ApiConnectionException("reset", new java.io.IOException("reset")));
            try (MockedStatic<Call> call = stubCreator()) {
                assertThatThrownBy(() -> adapter.startAgentLeg(request()))
                        .isInstanceOf(AgentLegException.OutcomeUnknown.class);
            }
            assertThat(adapter.getCallSession(CALL_SID).getAgentCallSid()).as("no SID, no link").isNull();
        }

        @Test
        @DisplayName("odmowa Twilio (4xx) i brak połączenia z hostem to pewne niepowodzenie, nie wynik nieznany")
        void refusalIsCertain() {
            when(creator.create(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(new ApiException("invalid", 21211, null, 400, null));
            try (MockedStatic<Call> call = stubCreator()) {
                assertThatThrownBy(() -> adapter.startAgentLeg(request()))
                        .isInstanceOf(AgentLegException.NotCreated.class);
            }

            when(creator.create(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(new ApiConnectionException("no route", new java.net.ConnectException("refused")));
            try (MockedStatic<Call> call = stubCreator()) {
                assertThatThrownBy(() -> adapter.startAgentLeg(request()))
                        .isInstanceOf(AgentLegException.NotCreated.class);
            }
        }

        @Test
        @DisplayName("5xx Twilio: wynik nieznany (żądanie mogło się wykonać)")
        void serverErrorIsUnknown() {
            when(creator.create(any(com.twilio.http.TwilioRestClient.class)))
                    .thenThrow(new ApiException("boom", 20500, null, 503, null));
            try (MockedStatic<Call> call = stubCreator()) {
                assertThatThrownBy(() -> adapter.startAgentLeg(request()))
                        .isInstanceOf(AgentLegException.OutcomeUnknown.class);
            }
        }

        @Test
        @DisplayName("bez skonfigurowanego callbacku statusu nie dzwonimy w ciemno")
        void noCallbackUrlNoLeg() {
            twilioProperties.setStatusCallbackUrl(null);
            try (MockedStatic<Call> call = stubCreator()) {
                assertThatThrownBy(() -> adapter.startAgentLeg(request()))
                        .isInstanceOf(AgentLegException.NotCreated.class);
                call.verify(() -> Call.creator(any(), any(), (Twiml) any()), never());
            }
        }

        @Test
        @DisplayName("brak sesji klienta albo zakończona: noga nie powstaje")
        void noCustomerCall() {
            redisStore.clear();
            try (MockedStatic<Call> call = stubCreator()) {
                assertThatThrownBy(() -> adapter.startAgentLeg(request()))
                        .isInstanceOf(AgentLegException.NotCreated.class);
                call.verify(() -> Call.creator(any(), any(), (Twiml) any()), never());
            }
        }

        @Test
        @DisplayName("endAgentLeg: canceled gdy dzwoni, completed po odebraniu; 404 = już zakończona")
        void endsTheLegWithTheRightStatus() {
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                when(updater.setStatus(any())).thenReturn(updater);
                when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                call.when(() -> Call.updater(LEG_SID)).thenReturn(updater);

                assertThat(adapter.endAgentLeg(TENANT_ID, LEG_SID, AgentLegEndMode.CANCEL)).isTrue();
                assertThat(adapter.endAgentLeg(TENANT_ID, LEG_SID, AgentLegEndMode.COMPLETE)).isTrue();
                verify(updater).setStatus(Call.UpdateStatus.CANCELED);
                verify(updater).setStatus(Call.UpdateStatus.COMPLETED);

                when(updater.update(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new ApiException("gone", 20404, null, 404, null));
                assertThat(adapter.endAgentLeg(TENANT_ID, LEG_SID, AgentLegEndMode.CANCEL)).isTrue();
            }
        }

        @Test
        @DisplayName("endAgentLeg: odmowa (np. noga już nie dzwoni) i błąd sieci = nie przyjęto, bez wyjątku")
        void refusedEndIsReportedNotThrown() {
            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                when(updater.setStatus(any())).thenReturn(updater);
                call.when(() -> Call.updater(LEG_SID)).thenReturn(updater);

                when(updater.update(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new ApiException("not ringing", 21220, null, 400, null));
                assertThat(adapter.endAgentLeg(TENANT_ID, LEG_SID, AgentLegEndMode.CANCEL)).isFalse();

                when(updater.update(any(com.twilio.http.TwilioRestClient.class)))
                        .thenThrow(new ApiException("timeout", new java.net.SocketTimeoutException("read")));
                assertThat(adapter.endAgentLeg(TENANT_ID, LEG_SID, AgentLegEndMode.COMPLETE)).isFalse();
            }
        }

        @Test
        @DisplayName("markAgentLegAnswered: sesja ACTIVE z agentem i czasem odebrania, event CALL_ANSWERED")
        void answeredMarksTheSession() {
            adapter.markAgentLegAnswered(TENANT_ID, CONTACT_ID, AGENT_ID);

            CallSession session = adapter.getCallSession(CALL_SID);
            assertThat(session.getStatus()).isEqualTo(CallSession.CallStatus.ACTIVE);
            assertThat(session.getAgentId()).isEqualTo(AGENT_ID);
            assertThat(session.getAnsweredAt()).isNotNull();
            verify(eventPublisher).publishAnswered(CALL_SID, TENANT_ID, AGENT_ID, FROM, TO);
        }

        @Test
        @DisplayName("BE-356 S-A: recordAgentLegAnswerTime zapisuje tylko answeredAt; potem completed klienta = COMPLETED, nie ABANDONED")
        void impliedAnswerTimeMakesTheContactCompleted() {
            adapter.recordAgentLegAnswerTime(TENANT_ID, CONTACT_ID);

            CallSession after = adapter.getCallSession(CALL_SID);
            assertThat(after.getAnsweredAt()).isNotNull();
            assertThat(after.getStatus()).as("not ACTIVE").isEqualTo(CallSession.CallStatus.RINGING);
            verifyNoInteractions(eventPublisher);

            adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

            verify(contactService).updateContactStatusIfNotTerminal(eq(CONTACT_ID), eq(TENANT_ID), eq("COMPLETED"),
                    any());
            verify(contactService, never()).updateContactStatusIfNotTerminal(any(), any(), eq("ABANDONED"), any());
        }

        @Test
        @DisplayName("klient rozłącza, a noga jest ring-first: kończy ją koordynator, stara ścieżka (completed) NIE jest użyta")
        void customerHangupDelegatesToRingFirst() {
            RingFirstService ringFirst = mock(RingFirstService.class);
            when(ringFirst.onCustomerHangup(TENANT_ID, CONTACT_ID)).thenReturn(true);
            adapter.setRingFirstService(ringFirst);
            putSessionIntoRedis(CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).from(FROM).to(TO)
                    .status(CallSession.CallStatus.RINGING).startedAt(java.time.Instant.now())
                    .contactId(CONTACT_ID).agentCallSid(LEG_SID).build());

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

                call.verify(() -> Call.updater(anyString()), never());
            }
            verify(ringFirst).onCustomerHangup(TENANT_ID, CONTACT_ID);
        }

        @Test
        @DisplayName("klient rozłącza, noga NIE jest ring-first (agent WEB): stara ścieżka bez zmian (completed na nodze agenta)")
        void customerHangupForWebAgentIsUnchanged() {
            RingFirstService ringFirst = mock(RingFirstService.class);
            when(ringFirst.onCustomerHangup(TENANT_ID, CONTACT_ID)).thenReturn(false);
            adapter.setRingFirstService(ringFirst);
            putSessionIntoRedis(CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).from(FROM).to(TO)
                    .status(CallSession.CallStatus.ACTIVE).startedAt(java.time.Instant.now())
                    .contactId(CONTACT_ID).agentCallSid(AGENT_CALL_SID).build());

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                when(updater.setStatus(any())).thenReturn(updater);
                when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                call.when(() -> Call.updater(AGENT_CALL_SID)).thenReturn(updater);

                adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

                verify(updater).setStatus(Call.UpdateStatus.COMPLETED);
            }
        }

        @Test
        @DisplayName("błąd koordynatora przy rozłączeniu klienta: wraca stara ścieżka, telefon nie dzwoni dalej")
        void coordinatorFailureFallsBackToLegacy() {
            RingFirstService ringFirst = mock(RingFirstService.class);
            when(ringFirst.onCustomerHangup(any(), any())).thenThrow(new IllegalStateException("redis down"));
            adapter.setRingFirstService(ringFirst);
            putSessionIntoRedis(CallSession.builder().callId(CALL_SID).tenantId(TENANT_ID).from(FROM).to(TO)
                    .status(CallSession.CallStatus.RINGING).startedAt(java.time.Instant.now())
                    .contactId(CONTACT_ID).agentCallSid(LEG_SID).build());

            try (MockedStatic<Call> call = mockStatic(Call.class)) {
                CallUpdater updater = mock(CallUpdater.class);
                when(updater.setStatus(any())).thenReturn(updater);
                when(updater.update(any(com.twilio.http.TwilioRestClient.class))).thenReturn(mock(Call.class));
                call.when(() -> Call.updater(LEG_SID)).thenReturn(updater);

                adapter.handleWebhookStatusUpdate(CALL_SID, FROM, TO, "completed", TENANT_ID, "inbound");

                verify(updater).setStatus(Call.UpdateStatus.COMPLETED);
            }
        }
    }

    @Test
    @DisplayName("BE-469: bledy ustawiania StatusCallbackEvent - w logach jest kod/przyczyna, nie numer")
    void statusCallbackEventFailuresDoNotLogTheNumber() throws Exception {
        java.net.http.HttpClient http = mock(java.net.http.HttpClient.class);
        @SuppressWarnings("unchecked")
        java.net.http.HttpResponse<String> rejected = mock(java.net.http.HttpResponse.class);
        when(rejected.statusCode()).thenReturn(400);
        when(rejected.body()).thenReturn("{\"code\": 21211, \"message\": \"" + PhoneLeakCapture.NUMBER + "\"}");
        org.mockito.Mockito.doReturn(rejected)
                .doThrow(new java.io.IOException("connection reset"))
                .when(http).send(any(), any());
        org.springframework.test.util.ReflectionTestUtils.setField(adapter, "httpClient", http);

        try (PhoneLeakCapture logs = new PhoneLeakCapture()) {
            for (int i = 0; i < 2; i++) {
                org.springframework.test.util.ReflectionTestUtils.invokeMethod(adapter, "setStatusCallbackEvents",
                        "PN0123456789abcdef0123456789abcdef", "https://example.com/cb", TENANT_ID);
            }

            assertThat(logs.text()).contains("errorCode=21211").contains("connection reset")
                    .doesNotContain(PhoneLeakCapture.DIGITS);
        }
    }

    @Test
    @DisplayName("BE-469: blad Twilio przy konfiguracji StatusCallback na starcie nie loguje numeru tenanta")
    void statusCallbackConfigurationFailureDoesNotLogTheNumber() {
        Tenant tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn(TENANT_ID);
        when(tenant.getTwilioPhoneNumber()).thenReturn(PhoneLeakCapture.NUMBER);
        when(tenantService.getActiveTenants()).thenReturn(java.util.List.of(tenant));

        try (PhoneLeakCapture logs = new PhoneLeakCapture();
             var numbers = mockStatic(com.twilio.rest.api.v2010.account.IncomingPhoneNumber.class)) {
            numbers.when(com.twilio.rest.api.v2010.account.IncomingPhoneNumber::reader).thenThrow(
                    new ApiException("bad " + PhoneLeakCapture.NUMBER, 21211, null, 400, null));

            org.springframework.test.util.ReflectionTestUtils.invokeMethod(adapter,
                    "configureStatusCallbacksForAllTenants");

            assertThat(logs.text()).contains("code=21211").doesNotContain(PhoneLeakCapture.DIGITS);
        }
    }
}
