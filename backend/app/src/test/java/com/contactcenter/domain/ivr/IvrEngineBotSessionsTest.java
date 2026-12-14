package com.contactcenter.domain.ivr;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.ivr.IvrEngineService.BotExit;
import com.contactcenter.domain.ivr.IvrEngineService.BotExitState;
import com.contactcenter.domain.ivr.IvrEngineService.BotResume;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotAvailability;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackReason;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot.ConnectResult;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import com.contactcenter.domain.ivr.IvrEngineService.BotData;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.Level;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("IVR - sesje bota na polaczenie (BE-339)")
class IvrEngineBotSessionsTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID IVR = UUID.randomUUID();
    private static final UUID CONTACT = UUID.randomUUID();
    private static final UUID NODE_QUEUE = UUID.randomUUID();
    private static final UUID DEFAULT_QUEUE = UUID.randomUUID();
    private static final UUID OTHER_QUEUE = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";
    private static final String SESSION_KEY = "ivr:session:" + CALL;
    private static final String BASE = "https://cc.example.com";
    private static final String AGENT_TWIML = "<Response><Connect><Stream url=\"wss://x\"/></Connect></Response>";

    private final IvrTreeRepository trees = mock(IvrTreeRepository.class);
    private final QueueService queues = mock(QueueService.class);
    private final ContactService contacts = mock(ContactService.class);
    private final ContactEventService events = mock(ContactEventService.class);
    private final ElevenLabsVoicebot voicebot = mock(ElevenLabsVoicebot.class);
    private final VoicebotAvailability availability = mock(VoicebotAvailability.class);
    private final ElevenLabsEscalationService escalation = mock(ElevenLabsEscalationService.class);
    private final TelephonyAdapter telephony = mock(TelephonyAdapter.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final InMemoryIvrPendingStateStore pending = new InMemoryIvrPendingStateStore();
    private final Map<String, String> redisData = new HashMap<>();
    private final Map<String, Duration> redisTtl = new HashMap<>();
    private IvrEngineServiceImpl engine;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doAnswer(i -> {
            redisTtl.put(i.getArgument(0), i.getArgument(2));
            return redisData.put(i.getArgument(0), i.getArgument(1));
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> redisData.remove(i.<String>getArgument(0)) != null);
        engine = new IvrEngineServiceImpl(trees, mock(IvrAudioRepository.class), queues, contacts, telephony,
                rabbit, redis, mock(TaskScheduler.class), JsonMappers.legacy(), events, pending);
        engine.elevenLabsVoicebot = voicebot;
        engine.voicebotAvailability = availability;
        engine.voicebotPlatform = new VoicebotPlatformProperties();
        ObjectProvider<ElevenLabsEscalationService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(escalation);
        engine.elevenLabsEscalation = provider;
        when(availability.isActive(TENANT)).thenReturn(true);
        when(voicebot.connect(any())).thenReturn(ConnectResult.connected(AGENT_TWIML));
        for (UUID id : List.of(NODE_QUEUE, DEFAULT_QUEUE, OTHER_QUEUE)) {
            when(queues.findQueueEntity(id, TENANT)).thenReturn(Optional.of(queue(id)));
        }
        when(queues.getAllQueues(TENANT)).thenReturn(List.of(queue(DEFAULT_QUEUE)));
    }

    private static Queue queue(UUID id) {
        Queue queue = new Queue();
        queue.setQueueId(id);
        queue.setTenantId(TENANT);
        return queue;
    }

    private static IvrNode node(String id, IvrNodeType type, String prompt, UUID queue, String... options) {
        List<IvrOption> list = new ArrayList<>();
        for (int i = 0; i < options.length; i += 2) {
            list.add(new IvrOption(options[i], options[i + 1]));
        }
        return new IvrNode(id, type, prompt, null, list, queue == null ? null : queue.toString(),
                0, 0, null, 0, 0, null, null, null, null);
    }

    private static IvrNode bot(String prompt, String... outputs) {
        return node("bot", IvrNodeType.VOICEBOT, prompt, NODE_QUEUE, outputs);
    }

    private void tree(IvrNode... nodes) {
        IvrTree ivr = new IvrTree();
        ivr.setIvrId(IVR);
        ivr.setName("Drzewo");
        ivr.setTenantId(TENANT);
        ivr.setDefinition(new IvrDefinition(List.of(nodes), nodes[0].nodeId()));
        when(trees.findByIvrIdAndTenantId(IVR, TENANT)).thenReturn(Optional.of(ivr));
    }

    private String start() {
        return engine.startIvrSessionAndBuildTwiml(CALL, TENANT, BASE, CONTACT, IVR);
    }

    private String resume(BotExit exit, int session) {
        return engine.resumeAfterBot(new BotResume(CALL, TENANT, CONTACT, IVR, "bot", NODE_QUEUE, exit, BASE,
                BotData.EMPTY, session));
    }

    private String dtmf(String digit) {
        return engine.handleDtmfAndBuildTwiml(CALL, digit, TENANT, BASE);
    }

    private List<Integer> connectedSessions() {
        ArgumentCaptor<ElevenLabsVoicebot.Handoff> handoff = ArgumentCaptor.forClass(ElevenLabsVoicebot.Handoff.class);
        verify(voicebot, atLeastOnce()).connect(handoff.capture());
        return handoff.getAllValues().stream().map(ElevenLabsVoicebot.Handoff::sessionNumber).toList();
    }

    private ContactQueuedMessage queued() {
        ArgumentCaptor<ContactQueuedMessage> message = ArgumentCaptor.forClass(ContactQueuedMessage.class);
        verify(rabbit).convertAndSend(anyString(), eq("contact.queued"), message.capture());
        return message.getValue();
    }

    private void assertQueuedTo(String twiml, UUID queueId) {
        assertThat(twiml).contains("contact-" + CONTACT + "</Conference>");
        assertThat(queued().queueId()).isEqualTo(queueId);
        assertThat(redisData).doesNotContainKey(SESSION_KEY);
    }

    private IvrNode menu() {
        return node("menu", IvrNodeType.MENU, "Wybierz", null, "1", "bot", "9", "bot");
    }

    @Test
    @DisplayName("limit: trzy sesje przez menu, czwarte wejscie - kolejka bez polaczenia z botem")
    void limitOfThreeSessions() {
        tree(bot(null, "next", "menu"), menu());
        assertThat(start()).isEqualTo(AGENT_TWIML);
        for (int session = 1; session <= 2; session++) {
            assertThat(resume(BotExit.NEXT, session)).contains("Wybierz");
            assertThat(dtmf("9")).isEqualTo(AGENT_TWIML);
        }
        assertThat(resume(BotExit.NEXT, 3)).contains("Wybierz");

        assertThat(dtmf("9")).contains("contact-" + CONTACT);

        assertThat(connectedSessions()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("sesja sprzed numeracji (BotResume bez numeru) liczy sie jako pierwsza")
    void legacyResumeCountsAsOne() {
        tree(bot(null, "next", "menu"), menu());
        start();
        assertThat(resume(BotExit.NEXT, 0)).contains("Wybierz");

        assertThat(dtmf("9")).isEqualTo(AGENT_TWIML);

        assertThat(connectedSessions()).containsExactly(1, 2);
    }

    @Test
    @DisplayName("nieudana probe liczy sie do limitu; fallback do bota bez wejscia rozmowcy - kolejka")
    void failedAttemptCountsAndFallbackWithoutInputQueues() {
        tree(bot(null, "fallback", "menu"), menu());
        when(voicebot.connect(any())).thenReturn(ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE));

        assertThat(start()).contains("Wybierz");
        assertThat(dtmf("9")).contains("Wybierz");
        assertThat(dtmf("9")).contains("Wybierz");
        // three attempts used
        assertThat(dtmf("9")).contains("contact-" + CONTACT);

        assertThat(connectedSessions()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("fallback prowadzacy wprost do wezla VOICEBOT: kolejka, bez drugiej proby")
    void fallbackStraightBackToTheBot() {
        tree(bot(null, "fallback", "bot"));
        when(voicebot.connect(any())).thenReturn(ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE));

        assertThat(start()).contains("contact-" + CONTACT);

        assertThat(connectedSessions()).containsExactly(1);
    }

    @Test
    @DisplayName("pominiecie (CAPACITY) nie zuzywa sesji: kolejna proba ma ten sam numer, a etap pominiecia go nie niesie")
    void skippedAttemptDoesNotConsumeASession() {
        tree(bot(null, "fallback", "menu"), menu());
        when(voicebot.connect(any())).thenReturn(ConnectResult.notConnected(FallbackReason.CAPACITY_REACHED))
                .thenReturn(ConnectResult.connected(AGENT_TWIML));

        assertThat(start()).contains("Wybierz");
        assertThat(dtmf("9")).isEqualTo(AGENT_TWIML);

        assertThat(connectedSessions()).containsExactly(1, 1);
        ArgumentCaptor<Map<String, Object>> stage = ArgumentCaptor.forClass(Map.class);
        verify(events).openVoicebot(any(), any(), any(), any(), stage.capture());
        assertThat(stage.getValue()).doesNotContainKey("bot_session").containsEntry("bot_skipped_reason", "CAPACITY");
    }

    @Test
    @DisplayName("po escalate i po next wezel VOICEBOT bez wyboru rozmowcy idzie do kolejki; po wyborze z menu bot wraca")
    void afterEscalateOrNextWithoutInputQueues() {
        for (BotExit exit : List.of(BotExit.ESCALATE, BotExit.NEXT)) {
            redisData.clear();
            org.mockito.Mockito.clearInvocations(voicebot, rabbit);
            tree(bot(null, "next", "bot", "escalate", "bot"));
            start();

            assertThat(resume(exit, 1)).contains("contact-" + CONTACT).doesNotContain("<Connect>");

            verify(voicebot, times(1)).connect(any());
        }
    }

    @Test
    @DisplayName("po escalate przez menu bot wraca; botEscalated nie jest czyszczone przez regule bez wejscia")
    void afterEscalateThroughAMenuTheBotReturns() {
        tree(bot(null, "escalate", "menu"), menu());
        start();

        assertThat(resume(BotExit.ESCALATE, 1)).contains("Wybierz");
        assertThat(redisData.get(SESSION_KEY)).contains("\"bot_escalated\":true");
        assertThat(dtmf("9")).isEqualTo(AGENT_TWIML);
        assertThat(connectedSessions()).containsExactly(1, 2);
    }
}
