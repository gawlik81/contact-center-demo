package com.contactcenter.infrastructure.websocket;

import com.contactcenter.security.WsErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;

import java.util.HashMap;
import java.util.Map;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("WsCloseReasonDecoratorFactory / WsCloseReasonRegistry (BE-268)")
class WsCloseReasonDecoratorFactoryTest {

    private final WsCloseReasonRegistry registry = new WsCloseReasonRegistry();
    private final WebSocketSession raw = mock(WebSocketSession.class);

    private CloseStatus closeThroughDecorator(CloseStatus requested) throws Exception {
        when(raw.getId()).thenReturn("s1");
        WebSocketHandler delegate = mock(WebSocketHandler.class);
        WebSocketHandler decorated = new WsCloseReasonDecoratorFactory(registry).decorate(delegate);
        decorated.afterConnectionEstablished(raw);
        ArgumentCaptor<WebSocketSession> seen = ArgumentCaptor.forClass(WebSocketSession.class);
        verify(delegate).afterConnectionEstablished(seen.capture());
        seen.getValue().close(requested);
        ArgumentCaptor<CloseStatus> sent = ArgumentCaptor.forClass(CloseStatus.class);
        verify(raw).close(sent.capture());
        return sent.getValue();
    }

    @Test
    @DisplayName("PROTOCOL_ERROR po ramce ERROR: kod 1002 bez zmian, reason = dokladnie nazwa zapisanego kodu "
            + "(takze gdy sama ramka ERROR nigdy nie zostala wyslana)")
    void protocolErrorCarriesRecordedCodeEvenWithoutAnyFrameSent() throws Exception {
        for (WsErrorCode code : WsErrorCode.values()) {
            registry.record("s1", code);
            CloseStatus sent = closeThroughDecorator(CloseStatus.PROTOCOL_ERROR);
            assertThat(sent.getCode()).isEqualTo(1002);
            assertThat(sent.getReason()).isEqualTo(code.name());
            assertThat(sent.getReason().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(123);
            org.mockito.Mockito.reset(raw);
        }
        assertThat(registry.size()).as("entry consumed by the close").isZero();
    }

    @Test
    @DisplayName("PROTOCOL_ERROR bez zapisanego kodu (np. nieparsowalna ramka) -> WS_INTERNAL")
    void protocolErrorWithoutRecordedCodeFallsBackToInternal() throws Exception {
        assertThat(closeThroughDecorator(CloseStatus.PROTOCOL_ERROR).getReason()).isEqualTo("WS_INTERNAL");
    }

    @Test
    @DisplayName("inne statusy (NORMAL, GOING_AWAY) i status z reason zostaja nietkniete")
    void otherStatusesAreUntouched() throws Exception {
        registry.record("s1", WsErrorCode.WS_FORBIDDEN);
        assertThat(closeThroughDecorator(CloseStatus.NORMAL)).isEqualTo(CloseStatus.NORMAL);
        org.mockito.Mockito.reset(raw);
        CloseStatus custom = CloseStatus.PROTOCOL_ERROR.withReason("custom");
        assertThat(closeThroughDecorator(custom)).isEqualTo(custom);
    }

    @Test
    @DisplayName("afterConnectionClosed czysci wpis rejestru (brak wyciekow)")
    void closedConnectionForgetsEntry() throws Exception {
        when(raw.getId()).thenReturn("s1");
        registry.record("s1", WsErrorCode.WS_FORBIDDEN);
        new WsCloseReasonDecoratorFactory(registry).decorate(mock(WebSocketHandler.class))
                .afterConnectionClosed(raw, CloseStatus.NORMAL);
        assertThat(registry.size()).isZero();
    }

    @Test
    @DisplayName("rejestr jest ograniczony; null id/kod ignorowane")
    void registryIsBounded() {
        registry.record(null, WsErrorCode.WS_FORBIDDEN);
        registry.record("x", null);
        assertThat(registry.size()).isZero();
        for (int i = 0; i < WsCloseReasonRegistry.MAX_ENTRIES + 50; i++) {
            registry.record("s" + i, WsErrorCode.WS_FORBIDDEN);
        }
        assertThat(registry.size()).isEqualTo(WsCloseReasonRegistry.MAX_ENTRIES);
        assertThat(registry.take("nope")).isNull();
    }

    @Test
    @DisplayName("drop przy pelnym rejestrze jest liczony; gauge pokazuje rozmiar")
    void dropAtCapacityIsCountedAndSizeExported() {
        var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        WsCloseReasonRegistry counted = new WsCloseReasonRegistry(meters);
        for (int i = 0; i < WsCloseReasonRegistry.MAX_ENTRIES + 3; i++) {
            counted.record("s" + i, WsErrorCode.WS_FORBIDDEN);
        }
        assertThat(meters.get(WsCloseReasonRegistry.METRIC_DROPPED).counter().count()).isEqualTo(3.0);
        assertThat(meters.get(WsCloseReasonRegistry.GAUGE_SIZE).gauge().value())
                .isEqualTo((double) WsCloseReasonRegistry.MAX_ENTRIES);
    }

    @Test
    @DisplayName("sesja Tomcat: ABNORMAL_SESSION_CLOSE_SEND_TIMEOUT ustawiany wartoscia z konfiguracji")
    void setsConfiguredCloseSendTimeoutOnNativeSession() throws Exception {
        Map<String, Object> userProperties = new HashMap<>();
        jakarta.websocket.Session jsr = mock(jakarta.websocket.Session.class);
        when(jsr.getUserProperties()).thenReturn(userProperties);
        WebSocketSession session = mock(WebSocketSession.class, org.mockito.Mockito.withSettings()
                .extraInterfaces(NativeWebSocketSession.class));
        when(((NativeWebSocketSession) session).getNativeSession(jakarta.websocket.Session.class)).thenReturn(jsr);
        when(session.getId()).thenReturn("s1");

        new WsCloseReasonDecoratorFactory(registry, 750L).decorate(mock(WebSocketHandler.class))
                .afterConnectionEstablished(session);

        assertThat(userProperties)
                .containsEntry(WsCloseReasonDecoratorFactory.ABNORMAL_CLOSE_SEND_TIMEOUT_PROPERTY, 750L);
    }

    @Test
    @DisplayName("domyslny timeout = 1000 ms")
    void defaultTimeoutIsOneSecond() throws Exception {
        Map<String, Object> userProperties = new HashMap<>();
        jakarta.websocket.Session jsr = mock(jakarta.websocket.Session.class);
        when(jsr.getUserProperties()).thenReturn(userProperties);
        WebSocketSession session = mock(WebSocketSession.class, org.mockito.Mockito.withSettings()
                .extraInterfaces(NativeWebSocketSession.class));
        when(((NativeWebSocketSession) session).getNativeSession(jakarta.websocket.Session.class)).thenReturn(jsr);

        new WsCloseReasonDecoratorFactory(registry).decorate(mock(WebSocketHandler.class))
                .afterConnectionEstablished(session);

        assertThat(userProperties)
                .containsEntry(WsCloseReasonDecoratorFactory.ABNORMAL_CLOSE_SEND_TIMEOUT_PROPERTY, 1_000L);
    }

    @Test
    @DisplayName("sesja nie-Tomcat (bez natywnej sesji JSR-356): brak wyjatku, delegat nadal wolany")
    void nonNativeSessionIsLeftAlone() throws Exception {
        WebSocketHandler delegate = mock(WebSocketHandler.class);
        when(raw.getId()).thenReturn("s1");

        new WsCloseReasonDecoratorFactory(registry, 750L).decorate(delegate).afterConnectionEstablished(raw);

        verify(delegate).afterConnectionEstablished(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("natywna sesja bez JSR-356 Session (null): brak wyjatku")
    void nativeSessionWithoutJsrSessionIsLeftAlone() throws Exception {
        WebSocketSession session = mock(WebSocketSession.class, org.mockito.Mockito.withSettings()
                .extraInterfaces(NativeWebSocketSession.class));
        when(((NativeWebSocketSession) session).getNativeSession(jakarta.websocket.Session.class)).thenReturn(null);

        new WsCloseReasonDecoratorFactory(registry, 750L).decorate(mock(WebSocketHandler.class))
                .afterConnectionEstablished(session);
    }
}
