package com.contactcenter.domain.ivr;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotAvailability;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsBotSession;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.Fallback;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackReason;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackStatus;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("IVR - wezel VOICEBOT z ElevenLabs (BE-305)")
class IvrEngineElevenLabsTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID IVR = UUID.randomUUID();
    private static final UUID CONTACT = UUID.randomUUID();
    private static final UUID NODE_QUEUE = UUID.randomUUID();
    private static final UUID DEFAULT_QUEUE = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";
    private static final String BASE = "https://cc.example.com";
    private static final String AGENT_TWIML = "<Response><Connect><Stream url=\"wss://x\"/></Connect></Response>";

    private final IvrTreeRepository trees = mock(IvrTreeRepository.class);
    private final QueueService queues = mock(QueueService.class);
    private final ContactEventService events = mock(ContactEventService.class);
    private final ElevenLabsVoicebot voicebot = mock(ElevenLabsVoicebot.class);
    private final VoicebotAvailability availability = mock(VoicebotAvailability.class);
    private final ElevenLabsEscalationService escalation = mock(ElevenLabsEscalationService.class);
    private final InMemoryIvrPendingStateStore pending = new InMemoryIvrPendingStateStore();
    private final Map<String, String> redisData = new HashMap<>();
    private IvrEngineServiceImpl engine;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doAnswer(i -> redisData.put(i.getArgument(0), i.getArgument(1)))
                .when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        engine = new IvrEngineServiceImpl(trees, mock(IvrAudioRepository.class), queues, mock(ContactService.class),
                mock(TelephonyAdapter.class), mock(RabbitTemplate.class), redis, mock(TaskScheduler.class),
                JsonMappers.legacy(), events, pending);
        engine.elevenLabsVoicebot = voicebot;
        engine.voicebotAvailability = availability;
        ObjectProvider<ElevenLabsEscalationService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(escalation);
        engine.elevenLabsEscalation = provider;
        when(availability.isActive(TENANT)).thenReturn(true);
        when(queues.findQueueEntity(NODE_QUEUE, TENANT)).thenReturn(Optional.of(queue(NODE_QUEUE)));
        when(queues.getAllQueues(TENANT)).thenReturn(List.of(queue(DEFAULT_QUEUE)));
        tree(NODE_QUEUE.toString());
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    private static Queue queue(UUID id) {
        Queue queue = new Queue();
        queue.setQueueId(id);
        queue.setTenantId(TENANT);
        return queue;
    }

    private void tree(String queueId) {
        IvrNode node = new IvrNode("bot", IvrNodeType.VOICEBOT, "Prompt wezla", null, null,
                queueId, 0, 0, null, 0, 0, null, null, null, null);
        IvrTree ivr = new IvrTree();
        ivr.setIvrId(IVR);
        ivr.setName("PoC");
        ivr.setTenantId(TENANT);
        ivr.setDefinition(new IvrDefinition(List.of(node), "bot"));
        when(trees.findByIvrIdAndTenantId(IVR, TENANT)).thenReturn(Optional.of(ivr));
    }

    private String start(UUID contactId) {
        return engine.startIvrSessionAndBuildTwiml(CALL, TENANT, BASE, contactId, IVR);
    }

    private ElevenLabsVoicebot.Handoff captureHandoff() {
        ArgumentCaptor<ElevenLabsVoicebot.Handoff> captor = ArgumentCaptor.forClass(ElevenLabsVoicebot.Handoff.class);
        verify(voicebot).connect(captor.capture());
        return captor.getValue();
    }

    private static void assertRecordPath(String twiml) {
        assertThat(twiml).contains("<Record").contains("/voicebot-recording?tenantId=" + TENANT).contains("Prompt wezla");
    }

    @Test
    @DisplayName("tenant aktywny w VoicebotAvailability: TwiML z ElevenLabs bez zmian, TenantContext ustawiony tylko na czas przekazania")
    void returnsAgentTwiml() {
        AtomicReference<UUID> contextTenant = new AtomicReference<>();
        when(voicebot.connect(any())).thenAnswer(i -> {
            contextTenant.set(TenantContext.getTenantIdOrNull());
            return ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML);
        });

        // BE-336: the node prompt is read before the agent
        assertThat(start(CONTACT)).isEqualTo(
                "<Response><Say language=\"pl-PL\">Prompt wezla</Say><Connect><Stream url=\"wss://x\"/></Connect></Response>");

        assertThat(captureHandoff()).isEqualTo(
                new ElevenLabsVoicebot.Handoff(TENANT, CONTACT, CALL, NODE_QUEUE, IVR, "PoC", "bot", 1,
                        Map.of("bot_reason", "", "bot_summary", "")));
        assertThat(contextTenant.get()).isEqualTo(TENANT);
        assertThat(TenantContext.isSet()).isFalse();
        // the <Record> path opens the stage itself; here that is the handoff's job
        verify(events, never()).openVoicebot(any(), any(), any(), any());
    }

    @Test
    @DisplayName("komunikat z wezla PLAY_AUDIO jest doklejany takze do TwiML z ElevenLabs")
    void keepsPendingAudioPrompt() {
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML));
        pending.saveAudioPrompt(CALL, TENANT, "Dzien dobry");

        assertThat(start(CONTACT)).startsWith("<Response><Say language=\"pl-PL\">Dzien dobry</Say>"
                + "<Say language=\"pl-PL\">Prompt wezla</Say><Connect>");
    }

    @Test
    @DisplayName("kill switch platformy (brak beana ElevenLabsVoicebot): dotychczasowy <Record>, bez NPE i bez pytania "
            + "o dostepnosc")
    void flagOff() {
        engine.elevenLabsVoicebot = null;

        assertRecordPath(start(CONTACT));
        verify(availability, never()).isActive(any());
        org.mockito.InOrder stages = org.mockito.Mockito.inOrder(events);
        stages.verify(events).closeVoicebotIfOpen(CONTACT, TENANT);
        stages.verify(events).openVoicebot(CONTACT, TENANT, IVR, "PoC");
    }

    @Test
    @DisplayName("BE-324: tenant nieaktywny (brak uprawnienia AI, enabled=false lub niekompletna konfiguracja): "
            + "dotychczasowy <Record>, bez wywolania ElevenLabs")
    void inactiveTenant() {
        when(availability.isActive(TENANT)).thenReturn(false);

        assertRecordPath(start(CONTACT));
        verify(voicebot, never()).connect(any());
        verify(queues, never()).getAllQueues(any());
    }

    /** The session of the first (failed or skipped) attempt of the call: numbered, dated, no conversation (BE-339). */
    private static ElevenLabsBotSession failedAttempt() {
        return failedAttempt(1);
    }

    /** A skipped attempt (CAPACITY/PAUSED) carries no number: it is not a session (BE-339). */
    private static ElevenLabsBotSession failedAttempt(int number) {
        return org.mockito.ArgumentMatchers.argThat(session -> session != null
                && session.tenantId().equals(TENANT) && session.contactId().equals(CONTACT)
                && session.callSid().equals(CALL) && NODE_QUEUE.equals(session.queueId())
                && session.conversationId() == null && session.sessionNumber() == number && session.startedAt() != null);
    }

    private void fallbackReturns(FallbackStatus status, String twiml) {
        when(escalation.fallbackToQueue(any(), any())).thenReturn(new Fallback(status, twiml));
    }

    @Test
    @DisplayName("BE-308: brak contactId - przeprosiny i rozlaczenie, bez bota, kolejki i <Record>")
    void noContact() {
        assertThat(start(null)).contains("Prosimy zadzwonić później").contains("<Hangup/>").doesNotContain("<Record");

        verify(voicebot, never()).connect(any());
        verifyNoInteractions(escalation);
    }

    @Test
    @DisplayName("BE-308: nieudane przekazanie lub wyjatek - kolejka wezla, nigdy <Record>")
    void handoffFailure() {
        fallbackReturns(FallbackStatus.QUEUED, "<Response><Dial/></Response>");
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.notConnected(
                ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE));
        assertThat(start(CONTACT)).isEqualTo("<Response><Dial/></Response>");

        when(voicebot.connect(any())).thenThrow(new IllegalStateException("boom"));
        assertThat(start(CONTACT)).isEqualTo("<Response><Dial/></Response>");

        verify(escalation, times(2)).fallbackToQueue(failedAttempt(), eq(FallbackReason.BOT_UNAVAILABLE));
        verify(events, never()).openVoicebot(any(), any(), any(), any());
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    @DisplayName("BE-308: nie da sie zakolejkowac - przeprosiny i rozlaczenie")
    void handoffFailureWithoutQueue() {
        fallbackReturns(FallbackStatus.UNAVAILABLE, null);
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.notConnected(
                ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE));

        assertThat(start(CONTACT)).contains("Prosimy zadzwonić później").contains("<Hangup/>");
    }

    @Test
    @DisplayName("BE-308: przejsciowy blad kolejkowania - jedno ponowienie przez Redirect")
    void handoffFailureWithTransientError() {
        fallbackReturns(FallbackStatus.ERROR, null);
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.notConnected(
                ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE));
        when(voicebot.retryQueueingTwiml(failedAttempt()))
                .thenReturn(Optional.of("<Response><Redirect/></Response>"));

        assertThat(start(CONTACT)).isEqualTo("<Response><Redirect/></Response>");
    }

    @Test
    @DisplayName("BE-328: powod odmowy bota (limit, pauza) trafia do kolejki wezla bez zmian")
    void capacityAndPauseReasonsReachTheFallback() {
        fallbackReturns(FallbackStatus.QUEUED, "<Response><Dial/></Response>");
        when(voicebot.connect(any())).thenReturn(
                ElevenLabsVoicebot.ConnectResult.notConnected(FallbackReason.CAPACITY_REACHED));
        assertThat(start(CONTACT)).isEqualTo("<Response><Dial/></Response>");
        when(voicebot.connect(any())).thenReturn(
                ElevenLabsVoicebot.ConnectResult.notConnected(FallbackReason.BOT_PAUSED));
        assertThat(start(CONTACT)).isEqualTo("<Response><Dial/></Response>");

        verify(escalation).fallbackToQueue(failedAttempt(0), eq(FallbackReason.CAPACITY_REACHED));
        verify(escalation).fallbackToQueue(failedAttempt(0), eq(FallbackReason.BOT_PAUSED));
        verify(events, never()).openVoicebot(any(), any(), any(), any());
    }

    @Test
    @DisplayName("BE-308: komunikat fallbacku trafia do TwiML konferencji")
    void announcementInWaitTwiml() {
        assertThat(engine.buildQueueWaitTwiml(CONTACT, NODE_QUEUE, TENANT, BASE, "Asystent niedostepny"))
                .contains("<Say language=\"pl-PL\">Asystent niedostepny</Say>")
                .contains("contact-" + CONTACT);
    }

    @Test
    @DisplayName("wezel bez queueId: do sesji trafia domyslna kolejka")
    void defaultQueueWhenNodeHasNone() {
        tree(null);
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML));

        start(CONTACT);

        assertThat(captureHandoff().queueId()).isEqualTo(DEFAULT_QUEUE);
    }

    @Test
    @DisplayName("queueId niebedacy UUID: domyslna kolejka")
    void defaultQueueWhenNodeQueueUnusable() {
        tree("not-a-uuid");
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML));

        start(CONTACT);

        assertThat(captureHandoff().queueId()).isEqualTo(DEFAULT_QUEUE);
    }

    @Test
    @DisplayName("queueId wskazuje nieistniejaca kolejke: domyslna kolejka")
    void defaultQueueWhenNodeQueueMissing() {
        tree(UUID.randomUUID().toString());
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML));

        start(CONTACT);

        assertThat(captureHandoff().queueId()).isEqualTo(DEFAULT_QUEUE);
    }

    @Test
    @DisplayName("tenant bez kolejek: rozmowa z agentem bez kolejki eskalacji")
    void noQueueAtAll() {
        tree(null);
        when(queues.getAllQueues(TENANT)).thenReturn(List.of());
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML));

        assertThat(start(CONTACT)).contains("<Connect><Stream");
        assertThat(captureHandoff().queueId()).isNull();
    }

    @Test
    @DisplayName("istniejacy TenantContext wywolujacego (sciezka /dtmf) nie jest czyszczony")
    void keepsCallerTenantContext() {
        TenantContext.setTenantId(TENANT);
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML));

        start(CONTACT);

        assertThat(TenantContext.getTenantIdOrNull()).isEqualTo(TENANT);
    }

    @Test
    @DisplayName("BE-306: TwiML oczekiwania dla eskalacji jest tym samym, co przy bezposrednim przekazaniu do kolejki")
    void escalationUsesTheQueueWaitTwiml() {
        String escalation = engine.buildQueueWaitTwiml(CONTACT, NODE_QUEUE, TENANT, BASE);

        assertThat(escalation)
                .isEqualTo(engine.routeDirectlyToQueue(CALL, TENANT, NODE_QUEUE, CONTACT, BASE))
                .contains("contact-" + CONTACT)
                .contains("record=\"record-from-start\"")
                .contains(BASE + "/api/telephony/webhook/twilio/recording?tenantId=" + TENANT)
                .contains(BASE + "/api/telephony/webhook/twilio/conference?tenantId=" + TENANT)
                .contains(BASE + "/api/telephony/hold-music?queueId=" + NODE_QUEUE);
    }
}
