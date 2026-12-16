package com.contactcenter.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.infrastructure.websocket.WsCloseReasonRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("StompErrorCodeHandler - nagłówek code w ramce ERROR (BE-236)")
class StompErrorCodeHandlerTest {

    private final StompErrorCodeHandler handler = new StompErrorCodeHandler();

    private static Message<byte[]> clientFrame(String receipt) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/topic/x");
        if (receipt != null) {
            accessor.setReceipt(receipt);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static StompHeaderAccessor errorOf(Message<byte[]> msg) {
        return StompHeaderAccessor.wrap(msg);
    }

    @Test
    @DisplayName("każdy kod oczekiwanego odrzucenia trafia do nagłówka code, a message pozostaje bez zmian")
    void expectedRejections_carryCode_andKeepMessage() {
        for (WsErrorCode code : WsErrorCode.values()) {
            if (code == WsErrorCode.WS_INTERNAL) {
                continue;
            }
            Message<byte[]> error = handler.handleClientMessageProcessingError(clientFrame(null),
                    new StompRejectedException(code, "tekst-" + code));

            StompHeaderAccessor accessor = errorOf(error);
            assertThat(accessor.getCommand()).isEqualTo(StompCommand.ERROR);
            assertThat(accessor.getFirstNativeHeader("code")).isEqualTo(code.name());
            assertThat(accessor.getMessage()).isEqualTo("tekst-" + code);
        }
    }

    @Test
    @DisplayName("rozpakowuje przyczynę zagnieżdżoną na dowolnym poziomie (MessageDeliveryException -> ... -> StompRejectedException)")
    void unwrapsNestedCauses() {
        Throwable nested = new MessageDeliveryException(clientFrame(null),
                new IllegalStateException("wrapper", new RuntimeException("another",
                        new StompRejectedException(WsErrorCode.WS_TOKEN_EXPIRED, "wygasl"))));

        Message<byte[]> error = handler.handleClientMessageProcessingError(clientFrame(null), nested);

        assertThat(errorOf(error).getFirstNativeHeader("code")).isEqualTo("WS_TOKEN_EXPIRED");
    }

    @Test
    @DisplayName("nieznany wyjątek -> WS_INTERNAL z ogólnym message, bez szczegółów wyjątku")
    void unknownException_becomesInternal_withoutLeakingDetails() {
        Message<byte[]> error = handler.handleClientMessageProcessingError(clientFrame(null),
                new MessagingException("password=hunter2 jdbc:postgresql://db/secret"));

        StompHeaderAccessor accessor = errorOf(error);
        assertThat(accessor.getFirstNativeHeader("code")).isEqualTo("WS_INTERNAL");
        assertThat(accessor.getMessage()).isEqualTo(StompErrorCodeHandler.INTERNAL_MESSAGE)
                .doesNotContain("hunter2").doesNotContain("jdbc");
    }

    @Test
    @DisplayName("brak wiadomości klienta (błąd parsowania) i wyjątek z null message -> WS_INTERNAL, bez NPE")
    void nullClientMessageAndNullMessageException() {
        Message<byte[]> error = handler.handleClientMessageProcessingError(null, new RuntimeException());

        assertThat(errorOf(error).getFirstNativeHeader("code")).isEqualTo("WS_INTERNAL");
    }

    @Test
    @DisplayName("BE-268: null clientMessage (brak sessionId) -> brak zapisu kodu zamkniecia (fallback WS_INTERNAL w "
            + "dekoratorze); z sessionId kod jest zapisany")
    void closeReasonRecording_noSessionIdIsNoOp_sessionIdRecorded() {
        var registry = mock(WsCloseReasonRegistry.class);
        StompErrorCodeHandler recording = new StompErrorCodeHandler(registry);

        recording.handleClientMessageProcessingError(null, new RuntimeException("junk"));
        verify(registry).record(isNull(),
                eq(WsErrorCode.WS_INTERNAL));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setSessionId("sess-1");
        accessor.setDestination("/topic/x");
        accessor.setLeaveMutable(true);
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        recording.handleClientMessageProcessingError(frame,
                new StompRejectedException(WsErrorCode.WS_FORBIDDEN, "x"));
        verify(registry).record("sess-1", WsErrorCode.WS_FORBIDDEN);
    }

    @Test
    @DisplayName("handleErrorMessageToClient: ERROR bez code dostaje WS_INTERNAL, istniejący code zostaje")
    void errorMessageToClient_getsDefaultCode_orKeepsExisting() {
        StompHeaderAccessor plain = StompHeaderAccessor.create(StompCommand.ERROR);
        plain.setMessage("app error");
        plain.setLeaveMutable(true);
        Message<byte[]> out = handler.handleErrorMessageToClient(
                MessageBuilder.createMessage(new byte[0], plain.getMessageHeaders()));
        assertThat(errorOf(out).getFirstNativeHeader("code")).isEqualTo("WS_INTERNAL");
        assertThat(errorOf(out).getMessage()).isEqualTo("app error");

        StompHeaderAccessor coded = StompHeaderAccessor.create(StompCommand.ERROR);
        coded.setMessage("x");
        coded.setNativeHeader("code", "WS_FORBIDDEN");
        coded.setLeaveMutable(true);
        Message<byte[]> kept = handler.handleErrorMessageToClient(
                MessageBuilder.createMessage(new byte[0], coded.getMessageHeaders()));
        assertThat(errorOf(kept).getFirstNativeHeader("code")).isEqualTo("WS_FORBIDDEN");
    }

    @Test
    @DisplayName("nieparsowalna ramka: WS_INTERNAL, tylko WARN bez stack trace i max 1 / 10 s (brak ERROR); "
            + "poprawna ramka z nieoczekiwanym wyjątkiem: ERROR ze stack trace")
    void badFrameIsRateLimitedWarn_unexpectedExceptionIsError() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(StompErrorCodeHandler.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            long[] now = {0};
            StompErrorCodeHandler limited = new StompErrorCodeHandler(() -> now[0]);
            for (int i = 0; i < 100; i++) {
                Message<byte[]> out = limited.handleClientMessageProcessingError(null, new RuntimeException("junk"));
                assertThat(errorOf(out).getFirstNativeHeader("code")).isEqualTo("WS_INTERNAL");
            }
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(appender.list.get(0).getThrowableProxy()).isNull();

            now[0] += java.util.concurrent.TimeUnit.SECONDS.toNanos(11);
            limited.handleClientMessageProcessingError(null, new RuntimeException("junk"));
            assertThat(appender.list).hasSize(2);

            appender.list.clear();
            limited.handleClientMessageProcessingError(clientFrame(null), new RuntimeException("boom"));
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getLevel()).isEqualTo(ch.qos.logback.classic.Level.ERROR);
            assertThat(appender.list.get(0).getThrowableProxy()).isNotNull();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("receipt-id klienta jest zachowany (zachowanie bazowe nietknięte)")
    void receiptIdPreserved() {
        Message<byte[]> error = handler.handleClientMessageProcessingError(clientFrame("r-1"),
                new StompRejectedException(WsErrorCode.WS_FORBIDDEN, "x"));

        assertThat(errorOf(error).getReceiptId()).isEqualTo("r-1");
    }

    @Test
    @DisplayName("cykl w łańcuchu przyczyn nie zapętla rozpakowania")
    void cyclicCauseChainTerminates() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);

        assertThat(StompErrorCodeHandler.resolveCode(a)).isEqualTo(WsErrorCode.WS_INTERNAL);
    }

    @Test
    @DisplayName("zestaw kodów i nazwa nagłówka to kontrakt z FE - zmiana wymaga uzgodnienia")
    void contractIsStable() {
        assertThat(WsErrorCode.HEADER).isEqualTo("code");
        assertThat(WsErrorCode.values()).extracting(Enum::name).containsExactly(
                "WS_FORBIDDEN", "WS_NO_SESSION", "WS_TOKEN_MISSING", "WS_TOKEN_EXPIRED", "WS_TOKEN_INVALID",
                "WS_INTERNAL", "AUTH_INCOMPLETE");
    }

    @Test
    @DisplayName("R7 (BE-249): WS_INTERNAL z StompRejectedException = oczekiwane odrzucenie (brak ERROR i stack trace); "
            + "zwykly wyjatek na poprawnej ramce = ERROR ze stack trace; kod i sanityzacja message w obu przypadkach")
    void expectedInternalRejectionIsQuietButOtherInternalErrorsAreLogged() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(StompErrorCodeHandler.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        ch.qos.logback.classic.Level previous = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
        try {
            // (a) the interceptor rejects a CONNECT because Redis is down: WS_INTERNAL, but EXPECTED -> no ERROR event
            Message<byte[]> expected = handler.handleClientMessageProcessingError(clientFrame(null),
                    new MessageDeliveryException(clientFrame(null),
                            new StompRejectedException(WsErrorCode.WS_INTERNAL, "Nie można zweryfikować tokenu")));
            assertThat(errorOf(expected).getFirstNativeHeader("code")).isEqualTo("WS_INTERNAL");
            assertThat(errorOf(expected).getMessage()).isEqualTo(StompErrorCodeHandler.INTERNAL_MESSAGE);
            assertThat(appender.list).noneMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR);
            assertThat(appender.list).noneMatch(e -> e.getThrowableProxy() != null);

            // (b) any OTHER failure on a well-formed frame: still WS_INTERNAL, but logged as ERROR with the exception
            appender.list.clear();
            Message<byte[]> unexpected = handler.handleClientMessageProcessingError(clientFrame(null),
                    new IllegalStateException("db exploded"));
            assertThat(errorOf(unexpected).getFirstNativeHeader("code")).isEqualTo("WS_INTERNAL");
            assertThat(errorOf(unexpected).getMessage()).doesNotContain("db exploded");
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getLevel()).isEqualTo(ch.qos.logback.classic.Level.ERROR);
            assertThat(appender.list.get(0).getThrowableProxy()).isNotNull();

            // (c) a StompRejectedException with a NON-internal code is not a WS_INTERNAL case at all: nothing logged
            appender.list.clear();
            handler.handleClientMessageProcessingError(clientFrame(null),
                    new StompRejectedException(WsErrorCode.WS_TOKEN_INVALID, "x"));
            assertThat(appender.list).noneMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR);
        } finally {
            logger.setLevel(previous);
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("BE-274: ws.heartbeat.timeout rosnie tylko dla ERROR 'Session closed.' bez code")
    void heartbeatTimeoutCounter_countsOnlySpringSessionClosedWithoutCode() {
        var meters = new SimpleMeterRegistry();
        StompErrorCodeHandler counting = new StompErrorCodeHandler(null, meters);

        counting.handleErrorMessageToClient(error("Session closed.", null));
        counting.handleErrorMessageToClient(error("Session closed.", "WS_FORBIDDEN")); // ma code -> nie to
        counting.handleErrorMessageToClient(error("app error", null));

        assertThat(meters.get(StompErrorCodeHandler.METRIC_HEARTBEAT_TIMEOUT).counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("BE-274: log timeoutu max 1 / 10 s; licznik liczy kazde zdarzenie")
    void heartbeatTimeoutLog_isRateLimited_counterCountsEvery() {
        var meters = new SimpleMeterRegistry();
        long[] now = {0};
        StompErrorCodeHandler counting = new StompErrorCodeHandler(null, () -> now[0], meters);
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(StompErrorCodeHandler.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            now[0] = java.util.concurrent.TimeUnit.SECONDS.toNanos(100);
            for (int i = 0; i < 5; i++) {
                counting.handleErrorMessageToClient(error("Session closed.", null));
            }
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getFormattedMessage()).doesNotContain("suppressed");
            now[0] += java.util.concurrent.TimeUnit.SECONDS.toNanos(11);
            counting.handleErrorMessageToClient(error("Session closed.", null));
            assertThat(appender.list).hasSize(2);
            assertThat(appender.list.get(1).getFormattedMessage()).contains("4 more suppressed");
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(meters.get(StompErrorCodeHandler.METRIC_HEARTBEAT_TIMEOUT).counter().count()).isEqualTo(6.0);
    }

    @Test
    @DisplayName("BE-275: ERROR 'Session closed.' bez sessionId w naglowkach (tak buduje go Spring) - sessionId z "
            + "interceptora kanalu wyjsciowego trafia do logu i do rejestru kodow zamkniecia")
    void heartbeatTimeout_sessionIdFromOutboundInterceptor_loggedAndRecorded() {
        WsCloseReasonRegistry registry = mock(WsCloseReasonRegistry.class);
        StompErrorCodeHandler h = new StompErrorCodeHandler(registry, new SimpleMeterRegistry());
        ExecutorChannelInterceptor interceptor = h.outboundSessionInterceptor();
        try (LogCapture log = new LogCapture()) {
            Message<byte[]> ackMsg = disconnectAck("sess-hb-1");
            interceptor.beforeHandle(ackMsg, null, null);
            try {
                assertThat(SimpMessageHeaderAccessor.getSessionId(error("Session closed.", null).getHeaders())).isNull();
                h.handleErrorMessageToClient(error("Session closed.", null));
            } finally {
                interceptor.afterMessageHandled(ackMsg, null, null, null);
            }
            verify(registry).record("sess-hb-1", WsErrorCode.WS_INTERNAL);
            assertThat(log.events).hasSize(1);
            assertThat(log.events.get(0).getFormattedMessage()).contains("Session sess-hb-1 closed")
                    .doesNotContain("null").doesNotContain("suppressed");

            // after the handled message the id is gone: no leak to the next (unrelated) ERROR on this thread
            clearInvocations(registry);
            h.handleErrorMessageToClient(error("Session closed.", null));
            verify(registry).record(isNull(), eq(WsErrorCode.WS_INTERNAL)); // safe: record() is a no-op for null
        }
    }

    @Test
    @DisplayName("Spring 6.2 'Unknown session' (ramka bez CONNECT) -> WS_NO_SESSION, staly komunikat bez id sesji, kod zapisany do close reason")
    void unknownSession_mapsToNoSession() {
        WsCloseReasonRegistry registry = mock(WsCloseReasonRegistry.class);
        StompErrorCodeHandler h = new StompErrorCodeHandler(registry, new SimpleMeterRegistry());

        Message<byte[]> error = h.handleClientMessageProcessingError(clientFrame(null),
                new IllegalStateException("Unknown session: sess-x"));

        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(error);
        assertThat(accessor.getFirstNativeHeader(WsErrorCode.HEADER)).isEqualTo("WS_NO_SESSION");
        assertThat(accessor.getMessage()).isEqualTo(StompDestinationAuthorizationInterceptor.REJECTION_MESSAGE)
                .doesNotContain("sess-x");
        verify(registry).record("sess-x", WsErrorCode.WS_NO_SESSION);
    }

    @Test
    @DisplayName("'Unknown session' opakowany (MessageDeliveryException z przyczyna) -> WS_NO_SESSION, bez id w komunikacie")
    void unknownSession_wrappedInCauseChain_mapsToNoSession() {
        WsCloseReasonRegistry registry = mock(WsCloseReasonRegistry.class);
        StompErrorCodeHandler h = new StompErrorCodeHandler(registry, new SimpleMeterRegistry());
        Throwable wrapped = new org.springframework.messaging.MessageDeliveryException(clientFrame(null),
                new RuntimeException("outer", new IllegalStateException("Unknown session: sess-w")));

        Message<byte[]> error = h.handleClientMessageProcessingError(clientFrame(null), wrapped);

        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(error);
        assertThat(accessor.getFirstNativeHeader(WsErrorCode.HEADER)).isEqualTo("WS_NO_SESSION");
        assertThat(accessor.getMessage()).isEqualTo(StompDestinationAuthorizationInterceptor.REJECTION_MESSAGE)
                .doesNotContain("sess-w");
        verify(registry).record("sess-w", WsErrorCode.WS_NO_SESSION);
    }

    @Test
    @DisplayName("inny IllegalStateException (nie 'Unknown session') zostaje WS_INTERNAL")
    void otherIllegalState_staysInternal() {
        assertThat(StompErrorCodeHandler.unknownSessionId(new IllegalStateException("boom"))).isNull();
        assertThat(StompErrorCodeHandler.unknownSessionId(new IllegalStateException("Unknown session: "))).isNull();
        assertThat(StompErrorCodeHandler.unknownSessionId(new RuntimeException("Unknown session: a"))).isNull();
    }

    @Test
    @DisplayName("BE-275: sessionId w naglowkach ERROR ma pierwszenstwo; brak sessionId nigdzie -> log 'unknown', bez NPE")
    void heartbeatTimeout_headerSessionIdWins_missingIdIsSafe() {
        WsCloseReasonRegistry registry = mock(WsCloseReasonRegistry.class);
        StompErrorCodeHandler h = new StompErrorCodeHandler(registry, new SimpleMeterRegistry());
        try (LogCapture log = new LogCapture()) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
            accessor.setMessage("Session closed.");
            accessor.setSessionId("sess-hdr");
            accessor.setLeaveMutable(true);
            h.handleErrorMessageToClient(MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders()));
            verify(registry).record("sess-hdr", WsErrorCode.WS_INTERNAL);
            assertThat(log.events.get(0).getFormattedMessage()).contains("Session sess-hdr closed");

            log.events.clear();
            new StompErrorCodeHandler(registry, new SimpleMeterRegistry())
                    .handleErrorMessageToClient(error("Session closed.", null)); // no id anywhere: no NPE
            assertThat(log.events.get(0).getFormattedMessage()).contains("Session unknown closed");
        }
    }

    @Test
    @DisplayName("BE-275: ERROR z istniejacym code - sessionId z interceptora trafia do rejestru z tym code")
    void existingCode_sessionIdFromInterceptorRecorded() {
        WsCloseReasonRegistry registry = mock(WsCloseReasonRegistry.class);
        StompErrorCodeHandler h = new StompErrorCodeHandler(registry);
        ExecutorChannelInterceptor interceptor = h.outboundSessionInterceptor();
        Message<byte[]> outer = disconnectAck("sess-code");
        interceptor.beforeHandle(outer, null, null);
        try {
            h.handleErrorMessageToClient(error("x", "WS_FORBIDDEN"));
        } finally {
            interceptor.afterMessageHandled(outer, null, null, null);
        }
        verify(registry).record("sess-code", WsErrorCode.WS_FORBIDDEN);
    }

    @Test
    @DisplayName("BE-275: zagniezdzona obsluga na tym samym watku - wewnetrzna bez id nie dziedziczy id zewnetrznej, "
            + "a jej zakonczenie nie kasuje id zewnetrznej")
    void nestedOutboundHandling_restoresOuterSessionId() {
        WsCloseReasonRegistry registry = mock(WsCloseReasonRegistry.class);
        StompErrorCodeHandler h = new StompErrorCodeHandler(registry);
        ExecutorChannelInterceptor interceptor = h.outboundSessionInterceptor();
        Message<byte[]> outer = disconnectAck("sess-outer");
        Message<byte[]> innerWithId = disconnectAck("sess-inner");
        Message<byte[]> innerNoId = error("x", null);

        interceptor.beforeHandle(outer, null, null);
        interceptor.beforeHandle(innerWithId, null, null);
        h.handleErrorMessageToClient(error("a", null));
        verify(registry).record("sess-inner", WsErrorCode.WS_INTERNAL);
        interceptor.afterMessageHandled(innerWithId, null, null, null);

        interceptor.beforeHandle(innerNoId, null, null);
        clearInvocations(registry);
        h.handleErrorMessageToClient(error("b", null));
        verify(registry).record(isNull(), eq(WsErrorCode.WS_INTERNAL)); // does not inherit sess-outer
        interceptor.afterMessageHandled(innerNoId, null, null, null);

        clearInvocations(registry);
        h.handleErrorMessageToClient(error("c", null));
        verify(registry).record("sess-outer", WsErrorCode.WS_INTERNAL); // outer id survived both inner messages
        interceptor.afterMessageHandled(outer, null, null, null);

        clearInvocations(registry);
        h.handleErrorMessageToClient(error("d", null));
        verify(registry).record(isNull(), eq(WsErrorCode.WS_INTERNAL)); // stack empty again
    }

    private static Message<byte[]> disconnectAck(String sessionId) {
        SimpMessageHeaderAccessor ack = SimpMessageHeaderAccessor.create(SimpMessageType.DISCONNECT_ACK);
        ack.setSessionId(sessionId);
        ack.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], ack.getMessageHeaders());
    }

    /** Captures the events logged by {@link StompErrorCodeHandler}. */
    private static final class LogCapture implements AutoCloseable {
        final Logger logger = (Logger) LoggerFactory.getLogger(StompErrorCodeHandler.class);
        final List<ILoggingEvent> events;
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        LogCapture() {
            appender.start();
            logger.addAppender(appender);
            events = appender.list;
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }

    private static Message<byte[]> error(String text, String code) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
        accessor.setMessage(text);
        if (code != null) {
            accessor.setNativeHeader(WsErrorCode.HEADER, code);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
