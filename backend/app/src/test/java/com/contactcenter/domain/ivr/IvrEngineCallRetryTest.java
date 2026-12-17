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

@DisplayName("IVR / kolejka bezposrednia - ponowione /voice tego samego CallSid (BE-317)")
class IvrEngineCallRetryTest {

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
    private final ContactService contacts = mock(ContactService.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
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
        engine = new IvrEngineServiceImpl(trees, mock(IvrAudioRepository.class), queues, contacts,
                mock(TelephonyAdapter.class), rabbit, redis, mock(TaskScheduler.class),
                JsonMappers.legacy(), events, pending);
        when(contacts.updateQueueId(any(), any(), any())).thenReturn(1);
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

    @Test
    @DisplayName("kolejka bezposrednia, pierwsze zadanie: etap QUEUE zapisany, jedno contact.queued")
    void firstRequestQueuesTheContact() {
        when(events.openQueueIdempotent(eq(CONTACT), eq(TENANT), eq(NODE_QUEUE), any(), any())).thenReturn(false);

        String twiml = engine.routeDirectlyToQueue(CALL, TENANT, NODE_QUEUE, CONTACT, BASE);

        assertThat(twiml).contains("contact-" + CONTACT);
        verify(rabbit, times(1)).convertAndSend(anyString(), anyString(), any(Object.class));
    }

    @Test
    @DisplayName("kolejka bezposrednia, powtorzenie: bez drugiego contact.queued, ale TwiML nadal prowadzi do konferencji kontaktu")
    void repeatedRequestDoesNotQueueTwice() {
        when(events.openQueueIdempotent(eq(CONTACT), eq(TENANT), eq(NODE_QUEUE), any(), any())).thenReturn(true);

        String twiml = engine.routeDirectlyToQueue(CALL, TENANT, NODE_QUEUE, CONTACT, BASE);

        assertThat(twiml).contains("contact-" + CONTACT).contains("<Conference");
        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class));
        verify(events, never()).openQueue(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("IVR, powtorzenie: etap IVR poprzedniego zadania jest zastepowany atomowo (openIvrReplacingOpen)")
    void repeatedIvrStartClosesThePreviousStage() {
        when(voicebot.connect(any())).thenReturn(ElevenLabsVoicebot.ConnectResult.connected(AGENT_TWIML));

        start(CONTACT);
        start(CONTACT);

        verify(events, times(2)).openIvrReplacingOpen(eq(CONTACT), eq(TENANT), eq(IVR), any());
    }

    @Test
    @DisplayName("kontakt juz nie QUEUED/IVR (agent odebral, rozmowa zakonczona): bez etapu QUEUE i bez contact.queued, TwiML nadal zwrocony")
    void lateRepeatAfterTheContactLeftTheQueue() {
        when(contacts.updateQueueId(any(), any(), any())).thenReturn(0);

        String twiml = engine.routeDirectlyToQueue(CALL, TENANT, NODE_QUEUE, CONTACT, BASE);

        assertThat(twiml).contains("contact-" + CONTACT);
        verify(events, never()).openQueueIdempotent(any(), any(), any(), any(), any());
        verify(rabbit, never()).convertAndSend(anyString(), anyString(), any(Object.class));
    }
}
