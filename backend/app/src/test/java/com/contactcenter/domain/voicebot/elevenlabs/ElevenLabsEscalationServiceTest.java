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
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.Outcome;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Real Redis (session, lock, done mark); everything that leaves the process is mocked. */
@DisplayName("ElevenLabs escalate - kolejnosc, idempotencja, bledy (BE-306)")
@ExtendWith(OutputCaptureExtension.class)
class ElevenLabsEscalationServiceTest {

    private static final String BASE = "https://cc.example.com";
    private static final String TWIML = "<Response><Dial><Conference>x</Conference></Dial></Response>";

    private final UUID tenant = UUID.randomUUID();
    private final UUID contactId = UUID.randomUUID();
    private final UUID queueId = UUID.randomUUID();
    private final String callSid = "CA" + UUID.randomUUID().toString().replace("-", "");

    private final com.contactcenter.domain.voicebot.VoicebotSlotService slots =
            mock(com.contactcenter.domain.voicebot.VoicebotSlotService.class);
    private final TelephonyAdapter telephony = mock(TelephonyAdapter.class);
    private final IvrEngineService ivr = mock(IvrEngineService.class);
    private final ContactService contacts = mock(ContactService.class);
    private final ContactEventService events = mock(ContactEventService.class);
    private final QueueService queues = mock(QueueService.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final TaskScheduler scheduler = mock(TaskScheduler.class);
    private final List<Runnable> scheduled = new CopyOnWriteArrayList<>();

    private final ElevenLabsHandoffContext context =
            new ElevenLabsHandoffContext("reklamacja", "Klient zglasza problem", Map.of("zamowienie", "123"));

    /** Metadata of the VOICEBOT stage, as the database would hold it. */
    private final Map<String, Object> stage = new java.util.LinkedHashMap<>();

    private ElevenLabsBotSessionStore sessions;
    private ElevenLabsHandoffStore handoffs;
    private ElevenLabsEscalationService service;
    private String token;

    @BeforeEach
    void setUp() {
        StringRedisTemplate redis = RedisTestContainer.stringTemplate();
        sessions = new ElevenLabsBotSessionStore(redis, JsonMappers.legacy());
        handoffs = new ElevenLabsHandoffStore(redis);
        service = service(sessions, handoffs);
        token = sessions.newToken();
        sessions.save(token, new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1"));

        contactStatus("IVR");
        callStatus(CallSession.CallStatus.RINGING);
        when(queues.findQueueEntity(queueId, tenant)).thenReturn(Optional.of(queue(queueId)));
        when(ivr.buildQueueWaitTwiml(contactId, queueId, tenant, BASE)).thenReturn(TWIML);
        when(contacts.updateQueueId(eq(contactId), eq(tenant), any())).thenReturn(1);
        when(events.mergeVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), anyMap())).thenReturn(true);
        stage.clear();
        doAnswer(i -> {
            UnaryOperator<Map<String, Object>> change = i.getArgument(3);
            Map<String, Object> next = change.apply(new java.util.LinkedHashMap<>(stage));
            stage.clear();
            stage.putAll(next);
            return true;
        }).when(events).updateVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), any());
        when(ivr.botVariables(eq(tenant), any(), any())).thenReturn(Set.of("numer", "segment", "kwota", "zamowienie"));
        when(telephony.isCallLive(tenant, callSid)).thenReturn(true);
        doAnswer(i -> {
            scheduled.add(i.getArgument(0));
            return null;
        }).when(scheduler).schedule(any(Runnable.class), any(Instant.class));
    }

    @AfterEach
    void contextIsAlwaysCleared() {
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    private ElevenLabsEscalationService service(ElevenLabsBotSessionStore store, ElevenLabsHandoffStore handoffStore) {
        return new ElevenLabsEscalationService(store, handoffStore, slots, telephony, ivr, contacts, events,
                queues, rabbit, scheduler, BASE + "/");
    }

    private Queue queue(UUID id) {
        return Queue.builder().queueId(id).tenantId(tenant).name("Obsluga").build();
    }

    private void contactStatus(String status) {
        when(contacts.findContactEntity(contactId, tenant)).thenReturn(Optional.of(
                Contact.builder().contactId(contactId).tenantId(tenant).status(status).build()));
    }

    private void callStatus(CallSession.CallStatus status) {
        when(telephony.getSession(callSid)).thenReturn(Optional.of(CallSession.builder()
                .callId(callSid).tenantId(tenant).contactId(contactId).status(status).build()));
    }

    private ContactQueuedMessage published() {
        ArgumentCaptor<ContactQueuedMessage> captor = ArgumentCaptor.forClass(ContactQueuedMessage.class);
        verify(rabbit).convertAndSend(eq(RabbitMQConfig.EXCHANGE_EVENTS), eq("contact.queued"), captor.capture());
        return captor.getValue();
    }

    private void verifyNothingQueued() {
        verify(contacts, never()).updateQueueId(any(), any(), any());
        verifyNoInteractions(rabbit);
    }

    @Test
    @DisplayName("sukces: kontekst, przekierowanie, kolejka i etapy, publikacja - w tej kolejnosci")
    void happyPath() {
        List<UUID> contexts = new ArrayList<>();
        doAnswer(i -> contexts.add(TenantContext.getTenantIdOrNull()))
                .when(telephony).redirectCall(tenant, callSid, TWIML);

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        assertThat(stage).containsAllEntriesOf(Map.of(
                "bot_provider", "ELEVENLABS", "handoff_reason", "reklamacja",
                "handoff_summary", "Klient zglasza problem", "collected_data", Map.of("zamowienie", "123")));
        InOrder order = inOrder(events, telephony, contacts, rabbit);
        order.verify(events).updateVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), any());
        order.verify(telephony).redirectCall(tenant, callSid, TWIML);
        order.verify(contacts).updateQueueId(contactId, tenant, queueId);
        order.verify(events).mergeVoicebotMetadata(contactId, tenant, 0, Map.of("outcome", "ESCALATED"));
        order.verify(events).closeVoicebot(contactId, tenant, "ESCALATED");
        order.verify(events).closeIvr(contactId, tenant);
        order.verify(events).openQueue(eq(contactId), eq(tenant), eq(queueId), eq("Obsluga"), any());
        order.verify(rabbit).convertAndSend(eq(RabbitMQConfig.EXCHANGE_EVENTS), eq("contact.queued"),
                any(ContactQueuedMessage.class));

        assertThat(published()).isEqualTo(new ContactQueuedMessage(contactId, queueId, tenant));
        assertThat(contexts).containsExactly(tenant);
        verify(ivr).endSession(callSid);
        verifyNoInteractions(scheduler);
        // BE-345: captured with the data of this call, before the publication and before the IVR session is deleted
        ArgumentCaptor<IvrEngineService.BotData> captured = ArgumentCaptor.forClass(IvrEngineService.BotData.class);
        InOrder capture = inOrder(ivr, rabbit);
        capture.verify(ivr).captureHandoverData(eq(tenant), eq(contactId), eq(callSid), any(), captured.capture());
        capture.verify(ivr).endSession(callSid);
        capture.verify(rabbit).convertAndSend(eq(RabbitMQConfig.EXCHANGE_EVENTS), eq("contact.queued"),
                any(ContactQueuedMessage.class));
        assertThat(captured.getValue().reason()).isEqualTo("reklamacja");
        assertThat(captured.getValue().collected()).containsEntry("zamowienie", "123");
    }

    @Test
    @DisplayName("BE-324: sesja innego tenanta B: eskalacja pod TenantContext B, wszystkie wywolania z tenantId B")
    void escalationOfAnotherTenantRunsUnderThatTenant() {
        UUID tenantB = UUID.randomUUID();
        UUID contactB = UUID.randomUUID();
        UUID queueB = UUID.randomUUID();
        String callB = "CA" + UUID.randomUUID().toString().replace("-", "");
        String tokenB = sessions.newToken();
        sessions.save(tokenB, new ElevenLabsBotSession(tenantB, contactB, callB, queueB, "conv_b"));
        when(contacts.findContactEntity(contactB, tenantB)).thenReturn(Optional.of(
                Contact.builder().contactId(contactB).tenantId(tenantB).status("IVR").build()));
        when(telephony.getSession(callB)).thenReturn(Optional.of(CallSession.builder().callId(callB)
                .tenantId(tenantB).contactId(contactB).status(CallSession.CallStatus.RINGING).build()));
        when(queues.findQueueEntity(queueB, tenantB)).thenReturn(Optional.of(
                Queue.builder().queueId(queueB).tenantId(tenantB).name("B").build()));
        when(ivr.buildQueueWaitTwiml(contactB, queueB, tenantB, BASE)).thenReturn(TWIML);
        when(contacts.updateQueueId(eq(contactB), eq(tenantB), any())).thenReturn(1);
        when(events.mergeVoicebotMetadata(eq(contactB), eq(tenantB), anyInt(), anyMap())).thenReturn(true);
        when(telephony.isCallLive(tenantB, callB)).thenReturn(true);
        List<UUID> contexts = new ArrayList<>();
        doAnswer(i -> contexts.add(TenantContext.getTenantIdOrNull()))
                .when(telephony).redirectCall(tenantB, callB, TWIML);

        assertThat(service.escalate(tokenB, context)).isEqualTo(Outcome.TRANSFERRED);

        assertThat(contexts).containsExactly(tenantB);
        verify(telephony).redirectCall(tenantB, callB, TWIML);
        verify(contacts).updateQueueId(contactB, tenantB, queueB);
        verify(telephony, never()).redirectCall(eq(tenant), anyString(), anyString());
        verify(contacts, never()).updateQueueId(eq(contactId), any(), any());
        assertThat(published()).isEqualTo(new ContactQueuedMessage(contactB, queueB, tenantB));
    }

    @Test
    @DisplayName("stream-end po udanej eskalacji: TwiML konferencji, bez drugiego kolejkowania (BE-312)")
    void streamEndAfterSuccessfulEscalation(CapturedOutput output) {
        sessions.saveForCall(new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1"));
        when(ivr.buildQueueWaitTwiml(eq(contactId), eq(queueId), eq(tenant), eq(BASE), anyString())).thenReturn(TWIML);
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
        contactStatus("QUEUED");
        ElevenLabsClient client = mock(ElevenLabsClient.class);
        ElevenLabsStreamEndService streamEnd =
                new ElevenLabsStreamEndService(PocBridgeFixtures.provider(tenant), sessions, client, service, handoffs, slots, BASE);

        assertThat(streamEnd.twimlAfterStream(tenant, callSid, 0, 0, false)).isEqualTo(TWIML);

        verify(contacts, times(1)).updateQueueId(contactId, tenant, queueId);
        verify(contacts, never()).completeIvrContact(any(), any(), any());
        verify(events, times(1)).openQueue(eq(contactId), eq(tenant), eq(queueId), eq("Obsluga"), any());
        published();
        verifyNoInteractions(client);
        assertThat(output.getOut()).contains("Stream end: decision=QUEUE", "handoffDone=true");
    }

    @Test
    @DisplayName("bot sam zakonczyl rozmowe: kontakt COMPLETED, wynik i zamkniete etapy (BE-312)")
    void completedByBot() {
        List<UUID> contexts = new ArrayList<>();
        when(contacts.completeIvrContact(eq(contactId), eq(tenant), any()))
                .thenAnswer(i -> contexts.add(TenantContext.getTenantIdOrNull()));

        service.completeEndedByBot(new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1"));

        assertThat(contexts).containsExactly(tenant);
        verify(events).mergeVoicebotMetadata(contactId, tenant, 0, Map.of("outcome", "COMPLETED_BY_BOT"));
        verify(events).closeVoicebotIfOpen(contactId, tenant);
        verify(events).closeIvrIfOpen(contactId, tenant);
        verifyNothingQueued();
    }

    @Test
    @DisplayName("bot zakonczyl rozmowe, kontakt juz nie w IVR albo blad zapisu: bez wyniku i bez wyjatku (BE-312)")
    void completedByBotSkipped() {
        ElevenLabsBotSession session = new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1");
        service.completeEndedByBot(session);

        doThrow(new IllegalStateException("db down")).when(contacts).completeIvrContact(any(), any(), any());
        service.completeEndedByBot(session);

        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("powtorne wywolanie: ten sam sukces, jedno przekierowanie i jedna publikacja")
    void repeatedCall() {
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        verify(telephony, times(1)).redirectCall(any(), anyString(), anyString());
        published();
    }

    private List<Outcome> inParallel(int calls, CountDownLatch release) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Outcome>> futures = new ArrayList<>();
            for (int i = 0; i < calls; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    Outcome outcome = service.escalate(token, context);
                    assertThat(TenantContext.getTenantIdOrNull()).isNull();
                    return outcome;
                }));
            }
            start.countDown();
            // Keep the first call inside the redirect while the others arrive.
            release.await(300, TimeUnit.MILLISECONDS);
            release.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(20, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("rownolegle wywolania: wszystkie dostaja sukces, jedno przekierowanie i jedna publikacja")
    void parallelCalls() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(i -> release.await(10, TimeUnit.SECONDS)).when(telephony).redirectCall(any(), anyString(), anyString());

        assertThat(inParallel(8, release)).hasSize(8).containsOnly(Outcome.TRANSFERRED);

        verify(telephony, times(1)).redirectCall(any(), anyString(), anyString());
        verify(contacts, times(1)).updateQueueId(contactId, tenant, queueId);
        published();
    }

    @Test
    @DisplayName("rownolegle wywolania przy odrzuconym przekierowaniu: blad dla wszystkich, nic w kolejce")
    void parallelCallsWithRejectedRedirect() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(i -> {
            release.await(10, TimeUnit.SECONDS);
            throw new TelephonyAdapter.TelephonyException(callSid, "rejected");
        }).when(telephony).redirectCall(any(), anyString(), anyString());

        // A late thread may start after the lock is free and try once itself; none may report success.
        assertThat(inParallel(4, release)).containsOnly(Outcome.FAILED_RETRYABLE);

        verifyNothingQueued();
    }

    @Test
    @DisplayName("pierwsze wywolanie trwa dluzej niz czekanie duplikatu: IN_PROGRESS bez skutkow ubocznych")
    void duplicateGivesUpWaiting() {
        service.setDuplicateWait(Duration.ofMillis(200));
        handoffs.tryLock(contactId, 0).orElseThrow();

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.IN_PROGRESS);

        verifyNoInteractions(telephony, rabbit, contacts, events);
    }

    @Test
    @DisplayName("blokada zwalniana tylko przez wlasciciela")
    void unlockOnlyByOwner() {
        String owner = handoffs.tryLock(contactId, 0).orElseThrow();

        handoffs.unlock(contactId, 0, "somebody-else");
        assertThat(handoffs.isLocked(contactId, 0)).isTrue();
        handoffs.unlock(contactId, 0, owner);
        assertThat(handoffs.isLocked(contactId, 0)).isFalse();
    }

    @Test
    @DisplayName("odrzucone przekierowanie: bez kolejki i publikacji, ponowienie moze sie udac")
    void rejectedRedirectCanBeRetried() {
        doThrow(new TelephonyAdapter.TelephonyException(callSid, "rejected"))
                .when(telephony).redirectCall(any(), anyString(), anyString());

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED_RETRYABLE);
        verifyNothingQueued();
        verify(events, never()).closeVoicebot(any(), any(), any());
        assertThat(handoffs.isDone(contactId, 0)).isFalse();
        assertThat(handoffs.isLocked(contactId, 0)).isFalse();

        doAnswer(i -> null).when(telephony).redirectCall(any(), anyString(), anyString());
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
        published();
    }

    private void redirectResultUnknown() {
        doThrow(new TelephonyAdapter.CallStateUnknownException(callSid, "timeout", null))
                .when(telephony).redirectCall(any(), anyString(), anyString());
    }

    private void conferenceExists(boolean exists) {
        when(telephony.hasActiveConference(tenant, "contact-" + contactId)).thenReturn(exists);
    }

    private void runScheduled(int index) {
        scheduled.get(index).run();
    }

    @Test
    @DisplayName("wynik nieznany: nic w kolejce, brak 'transferred' i znacznika done")
    void unknownRedirectResultIsNotReportedAsTransferred() {
        redirectResultUnknown();

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.UNCONFIRMED);

        verifyNothingQueued();
        assertThat(handoffs.isDone(contactId, 0)).isFalse();
        assertThat(handoffs.isLocked(contactId, 0)).isFalse();
        assertThat(scheduled).hasSize(1);
    }

    @Test
    @DisplayName("wynik nieznany i przekierowanie NIE zaszlo: kolejne wywolanie bota przekierowuje ponownie")
    void unknownAndNotAppliedIsRedirectedAgain() {
        redirectResultUnknown();
        conferenceExists(false);
        service.escalate(token, context);
        runScheduled(0);
        verifyNothingQueued();

        doAnswer(i -> null).when(telephony).redirectCall(any(), anyString(), anyString());
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        verify(telephony, times(2)).redirectCall(tenant, callSid, TWIML);
        published();
        // The pending background check finds the work done and stops.
        int pending = scheduled.size();
        runScheduled(pending - 1);
        assertThat(scheduled).hasSize(pending);
        published();
    }

    @Test
    @DisplayName("wynik nieznany, przekierowanie nie zaszlo i bot milczy: sprawdzenia sie koncza, nic w kolejce")
    void unknownAndNeverAppliedGivesUp() {
        redirectResultUnknown();
        conferenceExists(false);
        service.escalate(token, context);

        for (int i = 0; i < scheduled.size(); i++) {
            runScheduled(i);
        }

        assertThat(scheduled).hasSize(ElevenLabsEscalationService.CONFIRM_DELAYS.size());
        verifyNothingQueued();
        assertThat(handoffs.isDone(contactId, 0)).isFalse();
    }

    @Test
    @DisplayName("wynik nieznany, ale przekierowanie zaszlo (bot nie zyje): sprawdzenie w tle kolejkuje raz")
    void unknownButAppliedIsQueuedInBackground() {
        redirectResultUnknown();
        when(telephony.hasActiveConference(tenant, "contact-" + contactId))
                .thenThrow(new TelephonyAdapter.TelephonyException("503"))
                .thenReturn(false)
                .thenReturn(true);
        service.escalate(token, context);

        runScheduled(0);
        runScheduled(1);
        verifyNothingQueued();
        runScheduled(2);

        published();
        assertThat(handoffs.isDone(contactId, 0)).isTrue();
        assertThat(scheduled).hasSize(3);
        verify(telephony, times(1)).redirectCall(any(), anyString(), anyString());
    }

    @Test
    @DisplayName("ponowne wywolanie, a klient juz czeka w konferencji: bez drugiego przekierowania")
    void retryDoesNotRedirectAWaitingCaller() {
        redirectResultUnknown();
        service.escalate(token, context);
        conferenceExists(true);

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        verify(telephony, times(1)).redirectCall(any(), anyString(), anyString());
        published();
    }

    @Test
    @DisplayName("ponowne wywolanie, a konferencji nie da sie sprawdzic: nadal UNCONFIRMED, bez dzialan w ciemno")
    void retryWithoutConferenceLookup() {
        redirectResultUnknown();
        service.escalate(token, context);
        when(telephony.hasActiveConference(tenant, "contact-" + contactId))
                .thenThrow(new TelephonyAdapter.TelephonyException("503"));

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.UNCONFIRMED);

        verify(telephony, times(1)).redirectCall(any(), anyString(), anyString());
        verifyNothingQueued();
    }

    @Test
    @DisplayName("ponowienie na watku schedulera z kontekstem obcego tenanta: wlasciwy tenant, potem przywrocony")
    void retryOnAThreadWithAForeignTenant() throws Exception {
        List<UUID> contexts = new CopyOnWriteArrayList<>();
        when(contacts.updateQueueId(contactId, tenant, queueId))
                .thenThrow(new IllegalStateException("db down"))
                .thenAnswer(i -> {
                    contexts.add(TenantContext.getTenantIdOrNull());
                    contexts.add(TenantContext.getUserIdOrNull());
                    return 1;
                });
        service.escalate(token, context);

        UUID foreignTenant = UUID.randomUUID();
        UUID foreignUser = UUID.randomUUID();
        List<UUID> after = new CopyOnWriteArrayList<>();
        Thread worker = new Thread(() -> {
            TenantContext.setTenantId(foreignTenant);
            TenantContext.setUserId(foreignUser);
            runScheduled(0);
            after.add(TenantContext.getTenantIdOrNull());
            after.add(TenantContext.getUserIdOrNull());
        });
        worker.start();
        worker.join(10_000);

        assertThat(contexts).containsExactly(tenant, null);
        assertThat(after).containsExactly(foreignTenant, foreignUser);
        published();
    }

    @Test
    @DisplayName("klient rozlaczyl sie miedzy ponowieniami: nie trafia do kolejki")
    void endedCallIsNotQueuedByARetry() {
        when(contacts.updateQueueId(contactId, tenant, queueId)).thenThrow(new IllegalStateException("db down"));
        service.escalate(token, context);
        // No status callback: the session still looks alive, only the provider knows.
        when(telephony.isCallLive(tenant, callSid)).thenReturn(false);

        runScheduled(0);

        verify(contacts, times(1)).updateQueueId(contactId, tenant, queueId);
        verifyNoInteractions(rabbit);
        verify(events).closeVoicebot(contactId, tenant, "ESCALATED");
        assertThat(scheduled).hasSize(1);
    }

    @Test
    @DisplayName("status callback oznaczyl polaczenie jako zakonczone: nie trafia do kolejki takze od razu")
    void endedSessionIsNotQueued() {
        doAnswer(i -> {
            callStatus(CallSession.CallStatus.ENDED);
            return null;
        }).when(telephony).redirectCall(any(), anyString(), anyString());

        service.escalate(token, context);

        verifyNothingQueued();
    }

    @Test
    @DisplayName("stan polaczenia nieznany przy ponowieniu: nie kolejkuje na slepo, probuje pozniej")
    void retryWaitsWhenCallStateIsUnknown() {
        when(contacts.updateQueueId(contactId, tenant, queueId))
                .thenThrow(new IllegalStateException("db down")).thenReturn(1);
        when(telephony.isCallLive(tenant, callSid))
                .thenThrow(new TelephonyAdapter.TelephonyException("503")).thenReturn(true);
        service.escalate(token, context);

        runScheduled(0);
        verifyNoInteractions(rabbit);
        runScheduled(1);

        published();
    }

    @Test
    @DisplayName("tresc rozmowy nie trafia do logow, nawet gdy cytuja ja wyjatki")
    void conversationContentIsNotLogged(CapturedOutput output) {
        String secretContent = "Klient zglasza problem";
        when(contacts.updateQueueId(contactId, tenant, queueId))
                .thenThrow(new IllegalStateException("failing row: " + secretContent));

        service.escalate(token, context);
        for (int i = 0; i < scheduled.size(); i++) {
            runScheduled(i);
        }

        assertThat(output.getAll()).contains("IllegalStateException").doesNotContain(secretContent);
    }

    @Test
    @DisplayName("nieznany token: brak jakichkolwiek skutkow (BE-324: tenant wynika wylacznie z sesji, nie z konfiguracji)")
    void unknownSession() {
        assertThat(service.escalate(sessions.newToken(), context)).isEqualTo(Outcome.UNKNOWN_SESSION);

        verifyNoInteractions(telephony, contacts, events, queues, rabbit, ivr);
    }

    @Test
    @DisplayName("BE-325: sesja innego tenanta niz w adresie: jak nieznany token, brak jakichkolwiek skutkow")
    void sessionOfAnotherTenantThanTheUrlIsUnknown() {
        sessions.save(token, new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1"));

        assertThat(service.escalate(UUID.randomUUID(), token, context)).isEqualTo(Outcome.UNKNOWN_SESSION);

        verifyNoInteractions(telephony, contacts, events, queues, rabbit, ivr);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUED", "ASSIGNED", "ACTIVE"})
    @DisplayName("kontakt juz w kolejce lub u konsultanta: sukces bez drugiego przekierowania")
    void contactAlreadyLeftTheBot(String status) {
        contactStatus(status);

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        verify(telephony, never()).redirectCall(any(), anyString(), anyString());
        verifyNothingQueued();
    }

    @Test
    @DisplayName("zakonczony kontakt lub zakonczone polaczenie: blad bez ponawiania")
    void callIsOver() {
        contactStatus("ABANDONED");
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED);

        contactStatus("IVR");
        callStatus(CallSession.CallStatus.ENDED);
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED);

        verify(telephony, never()).redirectCall(any(), anyString(), anyString());
        verifyNothingQueued();
    }

    @Test
    @DisplayName("kolejka wezla usunieta: domyslna; brak jakiejkolwiek kolejki: blad")
    void queueResolution() {
        when(queues.findQueueEntity(queueId, tenant)).thenReturn(Optional.empty());
        when(queues.getAllQueues(tenant)).thenReturn(List.of());
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED);
        verify(telephony, never()).redirectCall(any(), anyString(), anyString());

        UUID fallback = UUID.randomUUID();
        when(queues.getAllQueues(tenant)).thenReturn(List.of(queue(fallback)));
        when(ivr.buildQueueWaitTwiml(contactId, fallback, tenant, BASE)).thenReturn(TWIML);
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
        assertThat(published().queueId()).isEqualTo(fallback);
    }

    @Test
    @DisplayName("brak etapu VOICEBOT: kontekst trafia do nowego etapu")
    void contextWithoutVoicebotStage() {
        org.mockito.Mockito.doReturn(false).when(events).updateVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), any());

        service.escalate(token, context);

        Map<String, Object> expected = new java.util.HashMap<>(context.toStageMetadata());
        expected.put("escalate_keys", List.of("zamowienie"));
        verify(events).openVoicebot(eq(contactId), eq(tenant), isNull(), isNull(), eq(expected));
    }

    @Test
    @DisplayName("blad zapisu kolejki po przekierowaniu: ponowienie w tle konczy zakolejkowanie")
    void queueWriteIsRetried() {
        when(contacts.updateQueueId(contactId, tenant, queueId))
                .thenThrow(new IllegalStateException("db down")).thenReturn(1);

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
        verifyNoInteractions(rabbit);
        assertThat(scheduled).hasSize(1);

        scheduled.getFirst().run();

        published();
        verify(events, times(1)).openQueue(any(), any(), any(), any(), any());
        assertThat(scheduled).hasSize(1);
    }

    @Test
    @DisplayName("blad publikacji: ponawiana tylko publikacja; po wyczerpaniu prob koniec")
    void publicationIsRetriedAlone() {
        doThrow(new AmqpException("broker down")).when(rabbit)
                .convertAndSend(anyString(), anyString(), any(ContactQueuedMessage.class));

        service.escalate(token, context);
        for (int i = 0; i < scheduled.size(); i++) {
            scheduled.get(i).run();
        }

        assertThat(scheduled).hasSize(ElevenLabsEscalationService.RETRY_DELAYS.size());
        verify(contacts, times(1)).updateQueueId(contactId, tenant, queueId);
        verify(events, times(1)).openQueue(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("scheduler odrzuca ponowienie: przekierowany klient nadal dostaje odpowiedz o sukcesie")
    void retryCannotBeScheduled() {
        when(contacts.updateQueueId(contactId, tenant, queueId)).thenThrow(new IllegalStateException("db down"));
        doThrow(new IllegalStateException("shutting down"))
                .when(scheduler).schedule(any(Runnable.class), any(Instant.class));

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
    }

    @Test
    @DisplayName("klient rozlaczyl sie po przekierowaniu: etapy bota zamkniete, brak publikacji")
    void callerGoneBeforeQueueing() {
        when(contacts.updateQueueId(contactId, tenant, queueId)).thenReturn(0);

        service.escalate(token, context);

        verify(events).closeVoicebot(contactId, tenant, "ESCALATED");
        verify(events).closeIvr(contactId, tenant);
        verify(events, never()).openQueue(any(), any(), any(), any(), any());
        verifyNoInteractions(rabbit, scheduler);
    }

    @Test
    @DisplayName("niedostepny Redis: blad do ponowienia, token nie trafia do logow")
    void redisUnavailable(CapturedOutput output) {
        ElevenLabsBotSessionStore broken = mock(ElevenLabsBotSessionStore.class);
        when(broken.find(token)).thenThrow(new RedisConnectionFailureException(
                "GET " + ElevenLabsBotSessionStore.KEY_PREFIX + token));

        assertThat(service(broken, handoffs).escalate(token, context)).isEqualTo(Outcome.FAILED_RETRYABLE);
        service.escalate(sessions.newToken(), context);
        service.escalate(token, context);

        assertThat(output.getAll()).contains("RedisConnectionFailureException").doesNotContain(token);
        verify(telephony, times(1)).redirectCall(any(), anyString(), anyString());
    }

    // ----- BE-308: kolejkowanie bez udzialu bota -----

    private ElevenLabsEscalationService.Fallback fallback() {
        return service.fallbackToQueue(sessions.find(token).orElseThrow(),
                ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE);
    }

    private void fallbackTwiml() {
        when(ivr.buildQueueWaitTwiml(eq(contactId), any(), eq(tenant), eq(BASE), anyString())).thenReturn(TWIML);
    }

    @Test
    @DisplayName("fallback: kolejka, etapy z outcome=FALLBACK, jedna publikacja; escalate po nim nic nie robi")
    void fallbackQueuesOnce() {
        fallbackTwiml();

        assertThat(fallback()).isEqualTo(new ElevenLabsEscalationService.Fallback(
                ElevenLabsEscalationService.FallbackStatus.QUEUED, TWIML));
        assertThat(fallback().status()).isEqualTo(ElevenLabsEscalationService.FallbackStatus.QUEUED);
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        verify(contacts).updateQueueId(contactId, tenant, queueId);
        verify(events).closeVoicebot(contactId, tenant, "FALLBACK");
        verify(events).closeIvr(contactId, tenant);
        verify(telephony, never()).redirectCall(any(), anyString(), anyString());
        published();
    }

    @Test
    @DisplayName("fallback po udanym escalate: ta sama konferencja, bez drugiej publikacji")
    void fallbackAfterEscalation() {
        fallbackTwiml();
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        assertThat(fallback().status()).isEqualTo(ElevenLabsEscalationService.FallbackStatus.QUEUED);

        published();
    }

    @Test
    @DisplayName("fallback przy zajetej blokadzie: BUSY, nic nie kolejkuje")
    void fallbackWhileLocked() {
        fallbackTwiml();
        handoffs.tryLock(contactId, 0).orElseThrow();

        assertThat(fallback().status()).isEqualTo(ElevenLabsEscalationService.FallbackStatus.BUSY);

        verifyNothingQueued();
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "ABANDONED"})
    @DisplayName("fallback dla zakonczonego kontaktu: UNAVAILABLE")
    void fallbackForFinishedContact(String status) {
        fallbackTwiml();
        contactStatus(status);

        assertThat(fallback().status()).isEqualTo(ElevenLabsEscalationService.FallbackStatus.UNAVAILABLE);

        verifyNothingQueued();
    }

    @Test
    @DisplayName("fallback: kolejka wezla zniknela - domyslna; bez zadnej kolejki UNAVAILABLE")
    void fallbackQueueResolution() {
        fallbackTwiml();
        when(queues.findQueueEntity(queueId, tenant)).thenReturn(Optional.empty());
        when(queues.getAllQueues(tenant)).thenReturn(List.of());
        assertThat(fallback().status()).isEqualTo(ElevenLabsEscalationService.FallbackStatus.UNAVAILABLE);
        verifyNothingQueued();

        UUID defaultQueue = UUID.randomUUID();
        when(queues.getAllQueues(tenant)).thenReturn(List.of(queue(defaultQueue)));
        assertThat(fallback().status()).isEqualTo(ElevenLabsEscalationService.FallbackStatus.QUEUED);
        verify(contacts).updateQueueId(contactId, tenant, defaultQueue);
    }

    @Test
    @DisplayName("fallback przy awarii Redis: i tak kolejkuje")
    void fallbackWithoutRedis() {
        fallbackTwiml();
        ElevenLabsHandoffStore broken = mock(ElevenLabsHandoffStore.class);
        when(broken.tryLock(contactId, 0)).thenThrow(new RedisConnectionFailureException("down"));
        when(broken.isDone(contactId, 0)).thenThrow(new RedisConnectionFailureException("down"));
        doThrow(new RedisConnectionFailureException("down")).when(broken).markDone(contactId, 0);
        ElevenLabsBotSession session = sessions.find(token).orElseThrow();

        assertThat(service(sessions, broken)
                .fallbackToQueue(session, ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE).status())
                .isEqualTo(ElevenLabsEscalationService.FallbackStatus.QUEUED);

        published();
    }

    @Test
    @DisplayName("BE-308: nieudana eskalacja zostawia znacznik 'poproszono', bez 'done'")
    void failedEscalationIsRemembered() {
        doThrow(new TelephonyAdapter.TelephonyException(callSid, "odrzucone"))
                .when(telephony).redirectCall(tenant, callSid, TWIML);
        assertThat(handoffs.isRequested(contactId, 0)).isFalse();

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED_RETRYABLE);

        assertThat(handoffs.isRequested(contactId, 0)).isTrue();
        assertThat(handoffs.isDone(contactId, 0)).isFalse();
    }

    @Test
    @DisplayName("BE-308: fallback bez etapu VOICEBOT tworzy go z outcome=FALLBACK i zamyka")
    void fallbackRecordsOutcomeWithoutStage() {
        fallbackTwiml();
        when(events.mergeVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), anyMap())).thenReturn(false);

        fallback();

        InOrder order = inOrder(events);
        order.verify(events).openVoicebot(contactId, tenant, null, null,
                Map.of("bot_provider", "ELEVENLABS", "outcome", "FALLBACK"));
        order.verify(events).closeVoicebot(contactId, tenant, "FALLBACK");
    }

    @Test
    @DisplayName("BE-308: blad bazy przy szukaniu kolejki - ERROR, nic nie zakolejkowane")
    void fallbackReportsTransientError() {
        when(queues.findQueueEntity(queueId, tenant)).thenThrow(new IllegalStateException("db down"));

        assertThat(fallback().status()).isEqualTo(ElevenLabsEscalationService.FallbackStatus.ERROR);

        verifyNothingQueued();
    }

    // ----- BE-328: limit rozmow z botem - powody i zwalnianie slotu -----

    @Test
    @DisplayName("BE-328: CAPACITY_REACHED i BOT_PAUSED - rozne komunikaty, bot_skipped_reason na etapie VOICEBOT, slot zwolniony")
    void capacityAndPausedFallbacks() {
        fallbackTwiml();
        when(events.mergeVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), anyMap())).thenReturn(false);

        service.fallbackToQueue(sessions.find(token).orElseThrow(),
                ElevenLabsEscalationService.FallbackReason.CAPACITY_REACHED);

        verify(ivr).buildQueueWaitTwiml(contactId, queueId, tenant, BASE,
                "Asystent g\u0142osowy jest teraz zaj\u0119ty. \u0141\u0105czymy z konsultantem, prosz\u0119 czeka\u0107.");
        verify(events).openVoicebot(contactId, tenant, null, null,
                Map.of("bot_provider", "ELEVENLABS", "outcome", "FALLBACK", "bot_skipped_reason", "CAPACITY"));
        verify(slots, atLeastOnce()).release(tenant, callSid);

        assertThat(ElevenLabsEscalationService.FallbackReason.BOT_PAUSED.skippedReason()).isEqualTo("PAUSED");
        assertThat(ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE.skippedReason()).isNull();
    }

    @Test
    @DisplayName("BE-328: komunikat BOT_PAUSED jest neutralny (jak ESCALATION_REQUESTED), bez slowa o zajetosci")
    void pausedAnnouncementIsNeutral() {
        fallbackTwiml();

        service.fallbackToQueue(sessions.find(token).orElseThrow(),
                ElevenLabsEscalationService.FallbackReason.BOT_PAUSED);

        verify(ivr).buildQueueWaitTwiml(contactId, queueId, tenant, BASE,
                "\u0141\u0105czymy z konsultantem, prosz\u0119 czeka\u0107.");
    }

    @Test
    @DisplayName("BE-328: udana eskalacja zwalnia slot; wynik nieznany (UNCONFIRMED) go zatrzymuje do stream-end/TTL")
    void escalationReleasesTheSlotOnlyWhenTransferred() {
        redirectResultUnknown();
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.UNCONFIRMED);
        verify(slots, never()).release(any(), any());

        // the background check finds the conference: the caller is queued, so the slot goes
        conferenceExists(true);
        runScheduled(0);
        verify(slots).release(tenant, callSid);
    }

    @Test
    @DisplayName("BE-328: bezposrednia eskalacja TRANSFERRED zwalnia slot raz po przekierowaniu")
    void successfulEscalationReleasesTheSlot() {
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        verify(slots, atLeastOnce()).release(tenant, callSid);
    }

    @Test
    @DisplayName("BE-328: nieudana eskalacja (FAILED_RETRYABLE) nie zwalnia slotu - bot moze jeszcze rozmawiac")
    void failedEscalationKeepsTheSlot() {
        doThrow(new TelephonyAdapter.TelephonyException("rejected")).when(telephony)
                .redirectCall(tenant, callSid, TWIML);

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED_RETRYABLE);

        verify(slots, never()).release(any(), any());
    }

    // ---- BE-336: resumeIvr ---------------------------------------------------

    private final UUID ivrTreeId = UUID.randomUUID();

    private ElevenLabsBotSession nodeSession() {
        return new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1", ivrTreeId, "bot");
    }

    private void outputs(IvrEngineService.BotExitState state) {
        when(ivr.botExitState(eq(tenant), eq(ivrTreeId), eq("bot"), any())).thenReturn(state);
    }

    @Test
    @DisplayName("BE-337: dane zapisane przed przekierowaniem (takze nieznany wynik), bez obiektow i tablic")
    void botDataStoredBeforeTheRedirect() {
        doThrow(new TelephonyAdapter.CallStateUnknownException(callSid, "no answer", null))
                .when(telephony).redirectCall(tenant, callSid, TWIML);

        service.escalate(token, new ElevenLabsHandoffContext("powod", "opis",
                Map.of("numer", "42", "lista", "[1,2]"), Map.of("Numer", "42")));

        assertThat(handoffs.botData(contactId, 0))
                .isEqualTo(new IvrEngineService.BotData("powod", "opis", Map.of("numer", "42")));
        assertThat(handoffs.botData(contactId, 0).toString()).doesNotContain("42");
        assertThat(handoffs.botData(UUID.randomUUID(), 0)).isEqualTo(IvrEngineService.BotData.EMPTY);
    }

    @Test
    @DisplayName("BE-337: dane zapisane przed znacznikiem requested; blad zapisu nie psuje eskalacji")
    void botDataBeforeTheRequestedMark() {
        ElevenLabsHandoffStore spied = org.mockito.Mockito.spy(handoffs);
        ElevenLabsEscalationService escalation = service(sessions, spied);

        escalation.escalate(token, context);

        InOrder order = inOrder(spied);
        order.verify(spied).saveBotData(eq(contactId), eq(0), any());
        order.verify(spied).markRequested(contactId, 0);

        String second = sessions.newToken();
        UUID other = UUID.randomUUID();
        sessions.save(second, new ElevenLabsBotSession(tenant, other, callSid, queueId, "conv_2"));
        when(contacts.findContactEntity(other, tenant)).thenReturn(Optional.of(
                Contact.builder().contactId(other).tenantId(tenant).status("QUEUED").build()));
        doThrow(new IllegalStateException("redis")).when(spied).saveBotData(eq(other), eq(0), any());

        assertThat(escalation.escalate(second, context)).isEqualTo(Outcome.TRANSFERRED);
    }

    @Test
    @DisplayName("BE-337: ponowiony escalate z uboższą trescia nie kasuje danych; ostatnia niepusta wartosc wygrywa")
    void repeatedEscalateMergesBotData() {
        handoffs.saveBotData(contactId, 0, new ElevenLabsHandoffContext("powod", "opis",
                Map.of("numer", "42", "Segment", "vip")).toBotData());

        handoffs.saveBotData(contactId, 0, new ElevenLabsHandoffContext("", null, Map.of()).toBotData());
        assertThat(handoffs.botData(contactId, 0)).isEqualTo(
                new IvrEngineService.BotData("powod", "opis", Map.of("numer", "42", "segment", "vip")));

        handoffs.saveBotData(contactId, 0, new ElevenLabsHandoffContext("inny", "",
                Map.of("segment", "standard", "numer", "  ")).toBotData());
        assertThat(handoffs.botData(contactId, 0)).isEqualTo(
                new IvrEngineService.BotData("inny", "opis", Map.of("numer", "42", "segment", "standard")));
    }

    @Test
    @DisplayName("BE-337: nadmiarowe klucze i obiekty nie wypychaja danych dla IVR; konsultant nadal widzi 20")
    void manyKeysDoNotPushOutTheDeclaredOne() {
        Map<String, String> all = new java.util.LinkedHashMap<>();
        for (int i = 0; i < 30; i++) {
            all.put("obiekt" + i, "{}");
        }
        for (int i = 0; i < 30; i++) {
            all.put("inne" + i, "x");
        }
        all.put("numer", "42");
        Map<String, String> scalar = new java.util.LinkedHashMap<>(all);
        scalar.keySet().removeIf(key -> key.startsWith("obiekt"));

        ElevenLabsHandoffContext many = new ElevenLabsHandoffContext("powod", "opis", all, scalar);

        assertThat(many.collectedData()).hasSize(ElevenLabsHandoffContext.MAX_ENTRIES);
        assertThat(many.toBotData().collected()).hasSize(31).containsEntry("numer", "42")
                .doesNotContainKey("obiekt0");
    }

    @Test
    @DisplayName("BE-337: dane bota usuwane po utrwalonym wznowieniu IVR, zostaja gdy zapis sie nie udal")
    void botDataRemovedAfterTheResume() {
        outputs(IvrEngineService.BotExitState.CONFIGURED);
        when(ivr.resumeAfterBot(any())).thenReturn(TWIML);
        handoffs.saveBotData(contactId, 0, context.toBotData());

        ElevenLabsHandoffStore spied = org.mockito.Mockito.spy(handoffs);
        doThrow(new IllegalStateException("redis")).when(spied).markResumed(any(), eq(0), anyString());
        service(sessions, spied).resumeIvr(nodeSession(), IvrEngineService.BotExit.ESCALATE);
        assertThat(handoffs.botData(contactId, 0)).isNotEqualTo(IvrEngineService.BotData.EMPTY);

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.ESCALATE)).contains(TWIML);
        assertThat(handoffs.botData(contactId, 0)).isEqualTo(IvrEngineService.BotData.EMPTY);
        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.ESCALATE)).contains(TWIML);
    }

    private void storedData() {
        handoffs.saveBotData(contactId, 0, context.toBotData());
    }

    private boolean dataStored() {
        return !handoffs.botData(contactId, 0).equals(IvrEngineService.BotData.EMPTY);
    }

    @Test
    @DisplayName("BE-337: eskalacja wprost do kolejki (takze ponowiona) nie zostawia danych w Redis")
    void botDataRemovedWhenQueuedDirectly() {
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
        assertThat(dataStored()).isFalse();

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
        assertThat(dataStored()).isFalse();
    }

    @Test
    @DisplayName("BE-337: odrzucony i nieznany redirect - dane zostaja; po potwierdzeniu w tle znikaja")
    void botDataKeptWhileItMayBeNeeded() {
        doThrow(new TelephonyAdapter.TelephonyException("rejected")).when(telephony)
                .redirectCall(tenant, callSid, TWIML);
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED_RETRYABLE);
        assertThat(dataStored()).isTrue();

        redirectResultUnknown();
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.UNCONFIRMED);
        assertThat(dataStored()).isTrue();

        conferenceExists(true);
        runScheduled(0);
        assertThat(dataStored()).isFalse();
    }

    @Test
    @DisplayName("BE-337: redirect do IVR zachowuje dane do wznowienia")
    void botDataKeptForTheIvr() {
        sessions.save(token, nodeSession());
        outputs(IvrEngineService.BotExitState.CONFIGURED);

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        assertThat(dataStored()).isTrue();
    }

    @Test
    @DisplayName("BE-337: escalate po zakonczeniu kontaktu i koniec rozmowy z Twilio usuwaja dane")
    void botDataRemovedForAnEndedContact() {
        sessions.save(token, nodeSession());
        sessions.saveForCall(nodeSession());
        storedData();
        service.discardBotDataOfEndedCall(UUID.randomUUID(), callSid);
        assertThat(dataStored()).as("another tenant").isTrue();
        service.discardBotDataOfEndedCall(tenant, callSid);
        assertThat(dataStored()).isFalse();

        contactStatus("ABANDONED");
        assertThat(service.escalate(token, context)).isEqualTo(Outcome.FAILED);
        assertThat(dataStored()).isFalse();
    }

    @Test
    @DisplayName("BE-336: zajeta blokada - wroc za chwile, nic nie wykonane")
    void resumeWithTheLockTaken() {
        outputs(IvrEngineService.BotExitState.CONFIGURED);
        assertThat(handoffs.tryLock(contactId, 0)).isPresent();

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.NEXT)).hasValueSatisfying(
                twiml -> assertThat(twiml).contains("<Pause", "voicebot-stream-end?tenantId=" + tenant));

        verify(ivr, never()).resumeAfterBot(any());
        verifyNothingQueued();
    }

    @Test
    @DisplayName("BE-341: brak etapu do scalenia - etap z wynikiem jest otwierany, inaczej decydowalby etap wczesniejszy")
    void resumeOpensTheStageThatIsMissing() {
        outputs(IvrEngineService.BotExitState.CONFIGURED);
        when(events.mergeVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), anyMap())).thenReturn(false);
        when(ivr.resumeAfterBot(any())).thenReturn(TWIML);

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.ESCALATE)).contains(TWIML);

        verify(events).openVoicebot(eq(contactId), eq(tenant), any(), any(),
                argThat(metadata -> "ESCALATED".equals(metadata.get("outcome"))));
    }

    @Test
    @DisplayName("BE-336: kontakt juz w kolejce (wczesniejsza proba padla) - konferencja, nie rozlaczenie")
    void resumeOfAQueuedCaller() {
        outputs(IvrEngineService.BotExitState.CONFIGURED);
        contactStatus("QUEUED");

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.NEXT)).contains(TWIML);

        verify(ivr, never()).resumeAfterBot(any());
    }

    @Test
    @DisplayName("BE-336: utracony stan konferencji po zakolejkowaniu - konferencja zamiast <Hangup/>")
    void resumeThatLostTheConferenceState() {
        outputs(IvrEngineService.BotExitState.CONFIGURED);
        when(ivr.resumeAfterBot(any())).thenAnswer(i -> {
            contactStatus("QUEUED");
            return "<Response><Hangup/></Response>";
        });

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.NEXT)).contains(TWIML);
        assertThat(handoffs.resumedTwiml(contactId, 0)).contains(TWIML);
    }

    @Test
    @DisplayName("BE-336: kontakt zakonczony - bez wznowienia IVR")
    void resumeOfAFinishedContact() {
        outputs(IvrEngineService.BotExitState.CONFIGURED);
        contactStatus("COMPLETED");

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.NEXT)).isEmpty();

        verify(ivr, never()).resumeAfterBot(any());
    }

    @Test
    @DisplayName("BE-336: nieczytelne drzewo liczy sie jak brak wyjscia, ale czekajacego nie rozlacza")
    void unreadableTree() {
        when(ivr.botExitState(eq(tenant), eq(ivrTreeId), eq("bot"), any()))
                .thenThrow(new IllegalStateException("db down"));

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.NEXT)).isEmpty();

        contactStatus("QUEUED");
        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.NEXT)).contains(TWIML);
        verify(ivr, never()).resumeAfterBot(any());
    }

    // ---------------------------------------------------------------------------------------------- BE-338 save_data

    private static ElevenLabsHandoffContext data(Map<String, String> collected) {
        return new ElevenLabsHandoffContext(null, null, collected);
    }

    private ElevenLabsEscalationService.SaveOutcome save(Map<String, String> collected) {
        return service.saveData(tenant, token, data(collected));
    }

    private Map<String, String> ivrData() {
        return handoffs.botData(contactId, 0).collected();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> stageData() {
        return (Map<String, Object>) stage.getOrDefault("collected_data", Map.of());
    }

    private static Map<String, String> numbered(String prefix, int count) {
        Map<String, String> result = new java.util.LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            result.put(prefix + i, "v");
        }
        return result;
    }

    @Test
    @DisplayName("BE-338: save_data zapisuje dane dla IVR i etap VOICEBOT; nic nie przekierowuje ani nie kolejkuje")
    void saveDataStoresOnly(CapturedOutput output) {
        assertThat(save(Map.of("Numer", "WARTOSC-338"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.SAVED);

        assertThat(handoffs.botData(contactId, 0))
                .isEqualTo(new IvrEngineService.BotData("", "", Map.of("numer", "WARTOSC-338")));
        assertThat(stage).isEqualTo(Map.of("bot_provider", "ELEVENLABS",
                "collected_data", Map.of("numer", "WARTOSC-338")));
        assertThat(handoffs.isRequested(contactId, 0)).isFalse();
        verifyNothingQueued();
        verify(telephony, never()).redirectCall(any(), any(), any());
        verifyNoInteractions(slots);
        assertThat(output.getAll()).doesNotContain("WARTOSC-338").doesNotContain(token);
    }

    @Test
    @DisplayName("BE-338: kolejne wywolania scalaja klucze bez rozrozniania wielkosci liter, ostatnia niepusta wygrywa")
    void saveDataMerges() {
        save(Map.of("numer", "1", "Segment", "vip"));
        save(Map.of("segment", "standard", "numer", "  ", "kwota", "5 zl"));

        Map<String, String> expected = Map.of("numer", "1", "segment", "standard", "kwota", "5 zl");
        assertThat(ivrData()).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(stageData()).containsExactlyInAnyOrderEntriesOf(Map.copyOf(expected));
    }

    @Test
    @DisplayName("BE-338: collected_data z escalate ma pierwszenstwo, w obu kolejnosciach; pisownia kluczy escalate zostaje")
    void escalateTakesPrecedence() {
        doThrow(new TelephonyAdapter.TelephonyException("odrzucone"))
                .when(telephony).redirectCall(tenant, callSid, TWIML);
        save(Map.of("numer", "z-save", "kwota", "5"));

        assertThat(service.escalate(token, data(Map.of("Numer", "z-escalate")))).isEqualTo(Outcome.FAILED_RETRYABLE);
        assertThat(save(Map.of("NUMER", "pozniej", "segment", "vip")))
                .isEqualTo(ElevenLabsEscalationService.SaveOutcome.SAVED);

        assertThat(ivrData()).containsExactlyInAnyOrderEntriesOf(
                Map.of("numer", "z-escalate", "kwota", "5", "segment", "vip"));
        assertThat(stageData()).containsExactlyInAnyOrderEntriesOf(
                Map.of("Numer", "z-escalate", "kwota", "5", "segment", "vip"));
    }

    @Test
    @DisplayName("BE-338: etap VOICEBOT po escalate zachowuje dane z save_data, a wartosci escalate wygrywaja")
    void escalateKeepsSavedDataOnTheStage() {
        save(Map.of("zamowienie", "stare", "kwota", "5"));

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);

        assertThat(stageData()).containsExactlyInAnyOrderEntriesOf(Map.of("zamowienie", "123", "kwota", "5"));
    }

    @Test
    @DisplayName("BE-338: dane usuniete rownolegle (po zapisie do Redis) nie czyszcza ani nie cofaja etapu")
    void concurrentDeleteDoesNotWipeTheStage() {
        stage.put("collected_data", Map.of("Numer", "z-escalate"));
        stage.put("escalate_keys", List.of("numer"));
        doAnswer(i -> {
            Object stored = i.callRealMethod();
            service.discardBotData(contactId, 0);
            return stored;
        }).when(spied()).collect(eq(contactId), eq(0), anyMap());

        save(Map.of("numer", "stara", "segment", "vip"));

        assertThat(stageData()).containsExactlyInAnyOrderEntriesOf(Map.of("Numer", "z-escalate", "segment", "vip"));
    }

    @Test
    @DisplayName("BE-338: escalate zapisuje etap miedzy zapisem do Redis a zapisem etapu przez save_data - wygrywa escalate")
    void escalateWritingInBetweenWins() {
        ElevenLabsHandoffStore spied = spied();
        doAnswer(i -> {
            Object stored = i.callRealMethod();
            assertThat(service(sessions, handoffs).escalate(token, context)).isEqualTo(Outcome.TRANSFERRED);
            return stored;
        }).when(spied).collect(eq(contactId), eq(0), anyMap());

        save(Map.of("zamowienie", "stare", "kwota", "5"));

        assertThat(stageData()).containsExactlyInAnyOrderEntriesOf(Map.of("zamowienie", "123", "kwota", "5"));
        assertThat(stage).containsEntry("handoff_summary", "Klient zglasza problem");
    }

    /** Replaces the service under test with one whose store is a spy. */
    private ElevenLabsHandoffStore spied() {
        ElevenLabsHandoffStore spied = org.mockito.Mockito.spy(handoffs);
        service = service(sessions, spied);
        return spied;
    }

    @Test
    @DisplayName("BE-338: obiekty i klucze niezadeklarowane nie wypychaja zadeklarowanych; nadmiar = PARTIAL")
    void declaredKeysAreNeverPushedOut() {
        assertThat(save(numbered("x", ElevenLabsHandoffContext.MAX_ENTRIES)))
                .isEqualTo(ElevenLabsEscalationService.SaveOutcome.SAVED);

        assertThat(save(Map.of("numer", "42", "inny", "1"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.PARTIAL);

        assertThat(ivrData()).containsExactly(Map.entry("numer", "42"));
        assertThat(stageData()).hasSize(ElevenLabsHandoffContext.MAX_ENTRIES + 1)
                .containsEntry("numer", "42").doesNotContainKey("inny");
        assertThat(save(Map.of("x0", "nowa"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.SAVED);
        assertThat(stageData()).containsEntry("x0", "nowa");
    }

    @Test
    @DisplayName("BE-338: ponad 20 obiektow w jednym wywolaniu: zadeklarowana zmienna zostaje, wynik PARTIAL")
    void objectsBeyondTheLimit() {
        Map<String, String> all = numbered("o", 25);
        all.put("numer", "42");

        assertThat(service.saveData(tenant, token,
                new ElevenLabsHandoffContext(null, null, all, Map.of("numer", "42"))))
                .isEqualTo(ElevenLabsEscalationService.SaveOutcome.PARTIAL);

        assertThat(ivrData()).containsExactly(Map.entry("numer", "42"));
        assertThat(stageData()).hasSize(ElevenLabsHandoffContext.MAX_ENTRIES + 0).containsEntry("numer", "42");
    }

    @Test
    @DisplayName("BE-338: pusty collected_data niczego nie zapisuje")
    void saveDataWithoutData() {
        assertThat(save(Map.of("numer", " "))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.NO_DATA);

        assertThat(ivrData()).isEmpty();
        verifyNoInteractions(events);
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUED", "ASSIGNED", "ACTIVE", "ON_HOLD", "COMPLETED", "ABANDONED"})
    @DisplayName("BE-338: kontakt nie czeka na IVR - save_data nie tworzy kluczy ani nie rusza etapu")
    void saveDataAfterTheContactLeft(String status) {
        contactStatus(status);

        assertThat(save(Map.of("numer", "1"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.TOO_LATE);

        assertThat(ivrData()).isEmpty();
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("BE-338: po wznowieniu IVR (kontakt dalej w IVR, znacznik resumed wygasl) dane nie sa odtwarzane")
    void saveDataAfterTheDataWasDropped() {
        save(Map.of("numer", "1"));
        service.discardBotData(contactId, 0);

        assertThat(save(Map.of("numer", "2"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.TOO_LATE);

        assertThat(ivrData()).isEmpty();
        assertThat(stageData()).containsExactly(Map.entry("numer", "1"));
    }

    @Test
    @DisplayName("BE-338: spozniony escalate po zamknieciu danych nie odtwarza klucza bot-data")
    void lateEscalateDoesNotRecreateTheData() {
        service.discardBotData(contactId, 0);

        handoffs.saveBotData(contactId, 0, context.toBotData());

        assertThat(handoffs.botData(contactId, 0)).isEqualTo(IvrEngineService.BotData.EMPTY);
        assertThat(RedisTestContainer.stringTemplate().hasKey("elevenlabs:poc:handoff:bot-data:" + contactId))
                .isFalse();
    }

    @Test
    @DisplayName("BE-338: znaczniki done i resumed tez zamykaja przyjmowanie danych")
    void saveDataAfterHandoffMarks() {
        handoffs.markResumed(contactId, 0, TWIML);
        assertThat(save(Map.of("numer", "1"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.TOO_LATE);

        setUp();
        handoffs.markDone(contactId, 0);
        assertThat(save(Map.of("numer", "1"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.TOO_LATE);
    }

    @Test
    @DisplayName("BE-338: nieznany token i sesja innego tenanta = UNKNOWN_SESSION, nic nietkniete")
    void saveDataForeignSession() {
        assertThat(service.saveData(UUID.randomUUID(), token, data(Map.of("numer", "1"))))
                .isEqualTo(ElevenLabsEscalationService.SaveOutcome.UNKNOWN_SESSION);
        assertThat(service.saveData(tenant, "nieznany", data(Map.of("numer", "1"))))
                .isEqualTo(ElevenLabsEscalationService.SaveOutcome.UNKNOWN_SESSION);

        assertThat(ivrData()).isEmpty();
        verifyNoInteractions(contacts, events);
    }

    @Test
    @DisplayName("BE-338: awaria bazy (kontakt lub etap) = FAILED, bez wartosci w logu i bez nowego etapu")
    void saveDataWhenTheDatabaseFails(CapturedOutput output) {
        doThrow(new IllegalStateException("WARTOSC-338"))
                .when(events).updateVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), any());
        assertThat(save(Map.of("numer", "WARTOSC-338"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.FAILED);
        verify(events, never()).openVoicebot(any(), any(), any(), any(), anyMap());

        when(contacts.findContactEntity(contactId, tenant)).thenThrow(new IllegalStateException("WARTOSC-338"));
        assertThat(save(Map.of("numer", "WARTOSC-338"))).isEqualTo(ElevenLabsEscalationService.SaveOutcome.FAILED);

        assertThat(output.getAll()).doesNotContain("WARTOSC-338");
    }

    @Test
    @DisplayName("BE-338: bez etapu VOICEBOT save_data otwiera go z danymi")
    void saveDataOpensTheStage() {
        org.mockito.Mockito.doReturn(false).when(events).updateVoicebotMetadata(eq(contactId), eq(tenant), anyInt(), any());

        save(Map.of("numer", "1"));

        verify(events).openVoicebot(contactId, tenant, null, null,
                Map.of("bot_provider", "ELEVENLABS", "collected_data", Map.of("numer", "1")));
    }

    // ---- BE-339: sesje, wyscig z nastepna sesja --------------------------------

    @Test
    @DisplayName("BE-339 M2: sesja N+1 powstaje w trakcie escalate sesji N - przekierowanie nie wychodzi, wynik SUPERSEDED")
    void aLaterSessionStartedDuringTheRequest() {
        doAnswer(i -> {
            sessions.markAttempt(tenant, callSid, 1); // the IVR began the next session meanwhile
            return Optional.of(CallSession.builder().callId(callSid).tenantId(tenant).contactId(contactId)
                    .status(CallSession.CallStatus.RINGING).build());
        }).when(telephony).getSession(callSid);

        assertThat(service.escalate(token, context)).isEqualTo(Outcome.SUPERSEDED);

        verify(telephony, never()).redirectCall(any(), any(), any());
        verifyNothingQueued();
        assertThat(handoffs.isDone(contactId, 0)).isFalse();
    }

    @Test
    @DisplayName("BE-339 M3: nieudana proba N+1 (wskaznik nadal na N) uniewaznia tokeny sesji N: escalate i save_data")
    void aFailedLaterAttemptSupersedesTheEarlierToken() {
        String first = sessions.newToken();
        sessions.save(first, new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1", null, null, 1,
                Instant.now()));
        sessions.saveForCall(new ElevenLabsBotSession(tenant, contactId, callSid, queueId, "conv_1", null, null, 1,
                Instant.now()));
        sessions.markAttempt(tenant, callSid, 2);

        assertThat(service.escalate(first, context)).isEqualTo(Outcome.SUPERSEDED);
        assertThat(service.saveData(tenant, first, context)).isEqualTo(ElevenLabsEscalationService.SaveOutcome.TOO_LATE);

        verify(telephony, never()).redirectCall(any(), any(), any());
        assertThat(handoffs.botData(contactId, 1)).isEqualTo(IvrEngineService.BotData.EMPTY);
    }

    @Test
    @DisplayName("BE-339 M5: zapisana odpowiedz sesji N, ktora laczy z nowa sesja (<Connect>), nie jest odtwarzana - pauza i redirect")
    void aStoredAnswerNeverReplaysTheNewStream() {
        outputs(IvrEngineService.BotExitState.CONFIGURED);
        String connect = "<Response><Connect><Stream url=\"wss://x\"/></Connect></Response>";
        when(ivr.resumeAfterBot(any())).thenReturn(connect);
        sessions.markAttempt(tenant, callSid, 2);

        assertThat(service.resumeIvr(nodeSession(), IvrEngineService.BotExit.NEXT)).contains(connect);

        assertThat(handoffs.resumedTwiml(contactId, 0)).hasValueSatisfying(stored -> assertThat(stored)
                .doesNotContain("<Connect").contains("<Pause", "<Redirect", "session=2"));
    }
}
