package com.contactcenter.domain.ivr;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.infrastructure.json.JsonMappers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-343: an unconnected exit ({@code next_node_id: ""}, saved by the IVR editor) must behave like a
 * missing exit in MENU, COLLECT_DTMF, IF and SWITCH, and an empty {@code queueId} like no queue.
 * "Fallback" means the default queue (a {@code contact.queued} event); "transition" means the
 * session moved to the target node.
 */
@DisplayName("IVR - puste wyjscie wezla (BE-343)")
class IvrEngineEmptyExitTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID IVR = UUID.randomUUID();
    private static final UUID QUEUE = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";
    private static final String SESSION_KEY = "ivr:session:" + CALL;
    private static final String MISSING_NODE_LOG = "Następny węzeł nie istnieje";

    private final IvrTreeRepository trees = mock(IvrTreeRepository.class);
    private final QueueService queues = mock(QueueService.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final Map<String, String> redisData = new HashMap<>();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(IvrEngineServiceImpl.class);
    private IvrEngineServiceImpl engine;
    private String lastWritten;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doAnswer(i -> {
            lastWritten = i.getArgument(1);
            return redisData.put(i.getArgument(0), i.getArgument(1));
        })
                .when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> redisData.remove(i.<String>getArgument(0)) != null);
        engine = new IvrEngineServiceImpl(trees, mock(IvrAudioRepository.class), queues,
                mock(ContactService.class), mock(TelephonyAdapter.class), rabbit, redis,
                mock(TaskScheduler.class), JsonMappers.legacy(), mock(ContactEventService.class),
                new InMemoryIvrPendingStateStore());
        Queue queue = new Queue();
        queue.setQueueId(QUEUE);
        queue.setTenantId(TENANT);
        when(queues.findQueueEntity(QUEUE, TENANT)).thenReturn(Optional.of(queue));
        when(queues.getAllQueues(TENANT)).thenReturn(List.of(queue));
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
    }

    // ------------------------------------------------------------------ helpers

    private static IvrNode node(String id, IvrNodeType type, String variable, String operator, String compare,
                                String queueId, String... options) {
        List<IvrOption> list = new ArrayList<>();
        for (int i = 0; i < options.length; i += 2) {
            list.add(new IvrOption(options[i], options[i + 1]));
        }
        return new IvrNode(id, type, null, null, list, queueId, 0, 3, variable,
                1, 4, "#", null, operator, compare);
    }

    private static IvrNode target() {
        return node("ok", IvrNodeType.MENU, null, null, null, null);
    }

    private void tree(IvrNode... nodes) {
        IvrTree ivr = new IvrTree();
        ivr.setIvrId(IVR);
        ivr.setName("Drzewo");
        ivr.setTenantId(TENANT);
        ivr.setDefinition(new IvrDefinition(List.of(nodes), nodes[0].nodeId()));
        when(trees.findByIvrIdAndTenantId(IVR, TENANT)).thenReturn(Optional.of(ivr));
        when(trees.findActiveByTenantId(TENANT)).thenReturn(Optional.of(ivr));
    }

    private IvrSessionData sessionAt(String nodeId) {
        IvrSessionData session = new IvrSessionData(CALL, IVR, nodeId, TENANT);
        redisData.put(SESSION_KEY, json(session));
        return session;
    }

    private void store(IvrSessionData session) {
        redisData.put(SESSION_KEY, json(session));
    }

    private static String json(IvrSessionData session) {
        try {
            return JsonMappers.legacy().writeValueAsString(session);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private IvrSessionData collecting(String nodeId, String buffer, int retries) {
        IvrSessionData session = new IvrSessionData(CALL, IVR, nodeId, TENANT);
        session.setCollectingDtmfForNodeId(nodeId);
        session.setDtmfBuffer(buffer);
        session.setRetryCount(retries);
        store(session);
        return session;
    }

    /** The session as last written to Redis (a fallback deletes it afterwards). */
    private IvrSessionData lastSavedSession() {
        try {
            return JsonMappers.legacy().readValue(lastWritten, IvrSessionData.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void assertFellBack() {
        verify(rabbit, times(1)).convertAndSend(anyString(), eq("contact.queued"), any(Object.class));
    }

    private void assertNoFallback() {
        verify(rabbit, never()).convertAndSend(anyString(), eq("contact.queued"), any(Object.class));
    }

    private void assertTransitionedToOk() {
        assertThat(engine.loadSession(CALL).getCurrentNodeId()).isEqualTo("ok");
        assertNoFallback();
    }

    private void assertNoMissingNodeError() {
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains(MISSING_NODE_LOG));
    }

    // ------------------------------------------------------------------ MENU

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("MENU: klawisz z pustym wyjsciem = nieznany klawisz; po wyczerpaniu prob wyjscie timeout")
    void menuKeyWithEmptyExitUsesTimeoutExit(String empty) {
        tree(node("m", IvrNodeType.MENU, null, null, null, null, "1", empty, "timeout", "ok"), target());
        IvrSessionData session = sessionAt("m");
        session.setRetryCount(2);
        store(session);

        engine.handleDtmfInput(CALL, "1");

        assertTransitionedToOk();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("MENU: klawisz z pustym wyjsciem bez timeout -> kolejka domyslna po wyczerpaniu prob")
    void menuKeyWithEmptyExitFallsBack() {
        tree(node("m", IvrNodeType.MENU, null, null, null, null, "1", ""), target());
        IvrSessionData session = sessionAt("m");
        session.setRetryCount(2);
        store(session);

        engine.handleDtmfInput(CALL, "1");

        assertFellBack();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("MENU: klawisz z pustym wyjsciem przed wyczerpaniem prob ponawia wezel")
    void menuKeyWithEmptyExitRetries() {
        tree(node("m", IvrNodeType.MENU, null, null, null, null, "1", ""), target());
        sessionAt("m");

        engine.handleDtmfInput(CALL, "1");

        assertNoFallback();
        assertThat(engine.loadSession(CALL).getCurrentNodeId()).isEqualTo("m");
        assertThat(engine.loadSession(CALL).getRetryCount()).isEqualTo(1);
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("MENU: puste wyjscie timeout = brak wyjscia -> kolejka domyslna")
    void menuEmptyTimeoutExitFallsBack() {
        tree(node("m", IvrNodeType.MENU, null, null, null, null, "timeout", ""), target());
        IvrSessionData session = sessionAt("m");
        session.setRetryCount(2);
        store(session);

        engine.handleDtmfInput(CALL, "timeout");

        assertFellBack();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("MENU: niepuste wyjscia nadal przechodza (klawisz i timeout)")
    void menuNonEmptyExitsStillTransition() {
        tree(node("m", IvrNodeType.MENU, null, null, null, null, "1", "ok", "timeout", "ok"), target());
        sessionAt("m");
        engine.handleDtmfInput(CALL, "1");
        assertTransitionedToOk();

        redisData.clear();
        IvrSessionData session = sessionAt("m");
        session.setRetryCount(2);
        store(session);
        engine.handleDtmfInput(CALL, "timeout");
        assertThat(engine.loadSession(CALL).getCurrentNodeId()).isEqualTo("ok");
    }

    // ------------------------------------------------------------------ COLLECT_DTMF

    @Test
    @DisplayName("COLLECT_DTMF: puste wyjscie success = brak wyjscia -> kolejka domyslna; zmienna zapisana")
    void collectEmptySuccessFallsBack() {
        tree(node("c", IvrNodeType.COLLECT_DTMF, "acct", null, null, null, "success", ""), target());
        collecting("c", "12", 0);

        engine.handleDtmfInput(CALL, "#");

        assertFellBack();
        assertNoMissingNodeError();
        assertThat(lastSavedSession().getVariables()).containsEntry("acct", "12");
    }

    @Test
    @DisplayName("COLLECT_DTMF: puste wyjscie timeout przed wyczerpaniem prob ponawia zbieranie")
    void collectEmptyTimeoutExitRetriesBeforeExhaustion() {
        tree(node("c", IvrNodeType.COLLECT_DTMF, "acct", null, null, null,
                "success", "ok", "timeout", ""), target());
        collecting("c", "", 0);

        engine.handleDtmfInput(CALL, "timeout");

        assertNoFallback();
        IvrSessionData session = engine.loadSession(CALL);
        assertThat(session.getCurrentNodeId()).isEqualTo("c");
        assertThat(session.getRetryCount()).isEqualTo(1);
        assertThat(session.getCollectingDtmfForNodeId()).isEqualTo("c");
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("MENU: no-input z pustym wyjsciem timeout = brak wyjscia -> kolejka domyslna")
    void menuNoInputWithEmptyTimeoutExitFallsBack() {
        tree(node("m", IvrNodeType.MENU, null, null, null, null, "timeout", ""), target());
        IvrSessionData session = sessionAt("m");
        session.setRetryCount(2);
        store(session);

        engine.handleDtmfInput(CALL, "no-input");

        assertFellBack();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("MENU: no-input z pustym wyjsciem timeout przed wyczerpaniem prob ponawia wezel")
    void menuNoInputWithEmptyTimeoutExitRetries() {
        tree(node("m", IvrNodeType.MENU, null, null, null, null, "timeout", ""), target());
        sessionAt("m");

        engine.handleDtmfInput(CALL, "no-input");

        assertNoFallback();
        assertThat(engine.loadSession(CALL).getRetryCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("COLLECT_DTMF: puste wyjscie timeout = brak wyjscia -> kolejka domyslna")
    void collectEmptyTimeoutFallsBack() {
        tree(node("c", IvrNodeType.COLLECT_DTMF, "acct", null, null, null,
                "success", "ok", "timeout", ""), target());
        collecting("c", "", 2);

        engine.handleDtmfInput(CALL, "timeout");

        assertFellBack();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("COLLECT_DTMF: niepuste success i timeout nadal przechodza")
    void collectNonEmptyExitsStillTransition() {
        tree(node("c", IvrNodeType.COLLECT_DTMF, "acct", null, null, null,
                "success", "ok", "timeout", "ok"), target());
        collecting("c", "12", 0);
        engine.handleDtmfInput(CALL, "#");
        assertTransitionedToOk();

        redisData.clear();
        collecting("c", "", 2);
        engine.handleDtmfInput(CALL, "timeout");
        assertThat(engine.loadSession(CALL).getCurrentNodeId()).isEqualTo("ok");
    }

    // ------------------------------------------------------------------ IF

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    @DisplayName("IF: puste wyjscie wybranej galezi = brak wyjscia -> kolejka domyslna")
    void ifEmptyBranchFallsBack(String empty) {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "if"),
                node("if", IvrNodeType.IF, "x", "IS_EMPTY", null, null, "true", empty, "false", "ok"), target());
        sessionAt("start");

        engine.handleDtmfInput(CALL, "1");

        assertFellBack();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("IF: niepuste wyjscia nadal przechodza (true i false)")
    void ifNonEmptyBranchesStillTransition() {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "ifT", "2", "ifF"),
                node("ifT", IvrNodeType.IF, "x", "IS_EMPTY", null, null, "true", "ok", "false", "bad"),
                node("ifF", IvrNodeType.IF, "x", "NOT_EMPTY", null, null, "true", "bad", "false", "ok"),
                target(), node("bad", IvrNodeType.MENU, null, null, null, null));
        sessionAt("start");
        engine.handleDtmfInput(CALL, "1");
        assertTransitionedToOk();

        redisData.clear();
        sessionAt("start");
        engine.handleDtmfInput(CALL, "2");
        assertTransitionedToOk();
    }

    // ------------------------------------------------------------------ SWITCH

    @Test
    @DisplayName("SWITCH: dopasowana opcja z pustym wyjsciem przechodzi do default")
    void switchEmptyMatchGoesToDefault() {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "sw"),
                node("sw", IvrNodeType.SWITCH, "x", null, null, null, "gold", "", "default", "ok"), target());
        IvrSessionData session = sessionAt("start");
        session.setVariable("x", "gold");
        store(session);

        engine.handleDtmfInput(CALL, "1");

        assertTransitionedToOk();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("SWITCH: puste dopasowanie i puste default -> kolejka domyslna")
    void switchEmptyMatchAndEmptyDefaultFallsBack() {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "sw"),
                node("sw", IvrNodeType.SWITCH, "x", null, null, null, "gold", "", "default", ""), target());
        IvrSessionData session = sessionAt("start");
        session.setVariable("x", "gold");
        store(session);

        engine.handleDtmfInput(CALL, "1");

        assertFellBack();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("SWITCH: brak dopasowania i puste default -> kolejka domyslna")
    void switchNoMatchEmptyDefaultFallsBack() {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "sw"),
                node("sw", IvrNodeType.SWITCH, "x", null, null, null, "gold", "ok", "default", " "), target());
        sessionAt("start");

        engine.handleDtmfInput(CALL, "1");

        assertFellBack();
        assertNoMissingNodeError();
    }

    @Test
    @DisplayName("SWITCH: niepuste dopasowanie i default nadal przechodza")
    void switchNonEmptyStillTransitions() {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "sw"),
                node("sw", IvrNodeType.SWITCH, "x", null, null, null, "gold", "ok", "default", "bad"), target(),
                node("bad", IvrNodeType.MENU, null, null, null, null));
        IvrSessionData session = sessionAt("start");
        session.setVariable("x", "gold");
        store(session);
        engine.handleDtmfInput(CALL, "1");
        assertTransitionedToOk();

        redisData.clear();
        sessionAt("start");
        engine.handleDtmfInput(CALL, "1");
        assertThat(engine.loadSession(CALL).getCurrentNodeId()).isEqualTo("bad");
    }

    // ------------------------------------------------------------------ QUEUE_TRANSFER

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    @DisplayName("QUEUE_TRANSFER: pusty/blank queueId = brak kolejki -> kolejka domyslna bez bledu formatu UUID")
    void queueTransferBlankQueueIdFallsBack(String blank) {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "q"),
                node("q", IvrNodeType.QUEUE_TRANSFER, null, null, null, blank));
        sessionAt("start");

        engine.handleDtmfInput(CALL, "1");

        assertFellBack();
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains("Nieprawidłowy format queueId"))
                .anyMatch(line -> line.contains("Brak queueId"));
    }

    @Test
    @DisplayName("QUEUE_TRANSFER: poprawny queueId nadal kieruje do wskazanej kolejki")
    void queueTransferValidQueueIdStillWorks() {
        tree(node("start", IvrNodeType.MENU, null, null, null, null, "1", "q"),
                node("q", IvrNodeType.QUEUE_TRANSFER, null, null, null, QUEUE.toString()));
        sessionAt("start");

        engine.handleDtmfInput(CALL, "1");

        verify(rabbit).convertAndSend(anyString(), eq("contact.queued"), any(Object.class));
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains("Brak queueId"));
    }
}
