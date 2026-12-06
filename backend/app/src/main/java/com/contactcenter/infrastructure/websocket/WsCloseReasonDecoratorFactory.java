package com.contactcenter.infrastructure.websocket;

import com.contactcenter.security.WsErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

import java.io.IOException;

/**
 * BE-268: puts the BE-236 error code in {@code CloseStatus.reason} of the close that follows a STOMP {@code ERROR}
 * frame, as a best-effort fallback for a client that lost the ERROR frame.
 *
 * <p>Contract (fixed, the frontend depends on it): the close status code stays {@code 1002} (PROTOCOL_ERROR, the code
 * Spring uses after every outgoing ERROR frame) and {@code reason} is EXACTLY one of {@link WsErrorCode} names, bare
 * (no prefix/suffix/whitespace), at most 123 bytes, never containing tenant/user identifiers. The code is the one
 * recorded for the ERROR frame of the same session ({@link WsCloseReasonRegistry}); a PROTOCOL_ERROR close for which
 * no code was recorded (e.g. an unparseable frame, a failed frame send) carries {@link WsErrorCode#WS_INTERNAL}, i.e.
 * what the frontend does for an unknown failure (reconnect with backoff). Closes with any other status (normal
 * client-initiated closes, going away, ...) and closes that already carry a reason are left untouched.
 *
 * <p>The ordering of the ERROR frame and the close is NOT changed: this only decorates the session that
 * {@code SubProtocolWebSocketHandler} receives, so {@code close(...)} is still invoked by Spring exactly where it was.
 */
@Slf4j
public class WsCloseReasonDecoratorFactory implements WebSocketHandlerDecoratorFactory {

    /**
     * Tomcat 11 (Boot 4) sends the close frame of a non-1000 close with a 50 ms write timeout. While the preceding
     * ERROR frame is still being written that is too short, the close frame is dropped and the client sees 1006
     * instead of 1002 + reason. Raising it per session keeps the BE-268 contract. Ignored by other containers.
     *
     * <p>The value is deliberately small (default 1 s, {@code websocket.close-send-timeout-ms}): the close of a session
     * is executed on the shared {@code clientOutboundChannel} pool, so a long write timeout of one stuck client could
     * block delivery of frames to other agents.
     */
    static final String ABNORMAL_CLOSE_SEND_TIMEOUT_PROPERTY =
            "org.apache.tomcat.websocket.ABNORMAL_SESSION_CLOSE_SEND_TIMEOUT";
    /** Default of {@code websocket.close-send-timeout-ms}. */
    static final long DEFAULT_CLOSE_SEND_TIMEOUT_MS = 1_000L;

    private final WsCloseReasonRegistry registry;
    private final long closeSendTimeoutMs;

    public WsCloseReasonDecoratorFactory(WsCloseReasonRegistry registry) {
        this(registry, DEFAULT_CLOSE_SEND_TIMEOUT_MS);
    }

    public WsCloseReasonDecoratorFactory(WsCloseReasonRegistry registry, long closeSendTimeoutMs) {
        this.registry = registry;
        this.closeSendTimeoutMs = closeSendTimeoutMs;
    }

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                raiseAbnormalCloseTimeout(session, closeSendTimeoutMs);
                super.afterConnectionEstablished(new ReasonSession(session, registry));
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
                registry.forget(session.getId());
                super.afterConnectionClosed(session, closeStatus);
            }
        };
    }

    static void raiseAbnormalCloseTimeout(WebSocketSession session, long timeoutMs) {
        if (session instanceof NativeWebSocketSession nativeSession) {
            jakarta.websocket.Session jsr = nativeSession.getNativeSession(jakarta.websocket.Session.class);
            if (jsr != null) {
                jsr.getUserProperties().put(ABNORMAL_CLOSE_SEND_TIMEOUT_PROPERTY, timeoutMs);
            }
        }
    }

    /** Session wrapper that fills the reason of a Spring-initiated PROTOCOL_ERROR close. */
    static final class ReasonSession extends WebSocketSessionDecorator {

        private final WsCloseReasonRegistry registry;

        ReasonSession(WebSocketSession delegate, WsCloseReasonRegistry registry) {
            super(delegate);
            this.registry = registry;
        }

        @Override
        public void close(CloseStatus status) throws IOException {
            super.close(withReason(status));
        }

        private CloseStatus withReason(CloseStatus status) {
            if (status == null || status.getCode() != CloseStatus.PROTOCOL_ERROR.getCode()
                    || status.getReason() != null) {
                return status;
            }
            WsErrorCode code = registry.take(getId());
            return CloseStatus.PROTOCOL_ERROR.withReason((code != null ? code : WsErrorCode.WS_INTERNAL).name());
        }
    }
}
