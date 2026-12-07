package com.contactcenter.security;

import com.contactcenter.infrastructure.websocket.WsCloseReasonRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Dopisuje stabilny nagłówek {@value WsErrorCode#HEADER} do ramek STOMP {@code ERROR} (BE-236).
 *
 * <p>Obsługuje obie ścieżki Springa: {@link #handleClientMessageProcessingError} (ramka klienta odrzucona przez
 * interceptor lub nieparsowalna) i {@link #handleErrorMessageToClient} (ramka ERROR wysyłana do klienta przez
 * aplikację/broker; dostaje {@code code} tylko gdy go nie ma, domyślnie {@link WsErrorCode#WS_INTERNAL}).
 *
 * <p>Odrzucenie ramki przez interceptor kończy się {@code MessageDeliveryException} (lub bezpośrednio
 * {@link StompRejectedException}); przyczynę odnajdujemy w łańcuchu {@code getCause()} ({@link CauseChains}).
 * Brak {@link StompRejectedException} w łańcuchu = {@link WsErrorCode#WS_INTERNAL}: ramka dostaje wtedy ogólny
 * komunikat bez szczegółów wyjątku. Logowanie:
 * <ul>
 *   <li>wyjątek spoza {@link StompRejectedException} przy poprawnie sparsowanej ramce = naprawdę nieoczekiwany:
 *       ERROR ze stack trace (prawdziwe błędy nie giną, nawet gdy oczekiwane odrzucenia są wyciszane w logu Springa -
 *       patrz {@code ExpectedStompRejectionLogFilter});</li>
 *   <li>ramka nieparsowalna ({@code clientMessage == null}, błąd protokołu klienta, a endpointy są publiczne):
 *       kod nadal {@code WS_INTERNAL} (kontrakt ma 6 kodów), ale log to WARN bez stack trace, max 1 wpis / 10 s
 *       (ochrona przed zalewaniem logów przez nieuwierzytelnionego klienta).</li>
 * </ul>
 *
 * <p>Nagłówek {@code message} dla kodów oczekiwanych pozostaje bez zmian (kompatybilność wsteczna do FE-171).
 */
@Slf4j
public class StompErrorCodeHandler extends StompSubProtocolErrorHandler {

    /** Name of the BE-274 counter (no tags on purpose - cardinality). */
    public static final String METRIC_HEARTBEAT_TIMEOUT = "ws.heartbeat.timeout";

    /**
     * Text of the ERROR frame Spring's SimpleBroker emits (DISCONNECT_ACK without receipt) when it drops a session:
     * after a heartbeat timeout, but ALSO for a client DISCONNECT without {@code receipt} (stompjs always sends one).
     */
    static final String SPRING_SESSION_CLOSED_MESSAGE = "Session closed.";

    /** Ogólny komunikat dla błędów nieoczekiwanych - bez szczegółów wewnętrznych. */
    static final String INTERNAL_MESSAGE = "Wewnętrzny błąd przetwarzania ramki STOMP";

    /** Message prefix of the {@code IllegalStateException} from {@code StompSubProtocolHandler} (Spring 6.2). */
    static final String SPRING_UNKNOWN_SESSION_PREFIX = "Unknown session: ";

    private static final long WARN_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);

    private final LongSupplier nanoClock;
    private final AtomicLong lastBadFrameWarn;

    /** BE-274: rate limit of the heartbeat-timeout INFO log (the counter still counts every event). */
    private final AtomicLong lastHeartbeatTimeoutLog;
    private final AtomicLong heartbeatTimeoutLogsSuppressed = new AtomicLong();

    /** BE-268: receives the code of every ERROR frame so the following close can carry it in its reason (may be null). */
    private final WsCloseReasonRegistry closeReasons;

    /** BE-274: counts sessions dropped by the server for missing client heartbeats (null = no metrics). */
    private final Counter heartbeatTimeouts;

    /**
     * BE-275: id of the session whose outbound message is being handled on THIS thread (set by
     * {@link #outboundSessionInterceptor()}). Spring builds the heartbeat-timeout ERROR from scratch
     * ({@code StompHeaderAccessor.create(ERROR)}) before calling {@link #handleErrorMessageToClient}, so the frame
     * carries no session id and the handler gets no session argument; the only place the id is still known is the
     * originating DISCONNECT_ACK on the client outbound channel, handled on the same thread.
     */
    private final ThreadLocal<ArrayDeque<String>> outboundSessionIds = new ThreadLocal<>();

    /** Stack entry for an outbound message without a session id (ArrayDeque forbids null; real ids are never empty). */
    private static final String NO_SESSION = "";

    public StompErrorCodeHandler() {
        this(null, System::nanoTime);
    }

    public StompErrorCodeHandler(WsCloseReasonRegistry closeReasons) {
        this(closeReasons, System::nanoTime);
    }

    StompErrorCodeHandler(LongSupplier nanoClock) {
        this(null, nanoClock);
    }

    public StompErrorCodeHandler(WsCloseReasonRegistry closeReasons, MeterRegistry meters) {
        this(closeReasons, System::nanoTime, meters);
    }

    StompErrorCodeHandler(WsCloseReasonRegistry closeReasons, LongSupplier nanoClock) {
        this(closeReasons, nanoClock, null);
    }

    StompErrorCodeHandler(WsCloseReasonRegistry closeReasons, LongSupplier nanoClock, MeterRegistry meters) {
        this.heartbeatTimeouts = meters != null ? Counter.builder(METRIC_HEARTBEAT_TIMEOUT)
                .description("STOMP sessions closed by the server because the client stopped sending heartbeats")
                .register(meters) : null;
        this.closeReasons = closeReasons;
        this.nanoClock = nanoClock;
        this.lastBadFrameWarn = new AtomicLong(nanoClock.getAsLong() - WARN_INTERVAL_NANOS);
        this.lastHeartbeatTimeoutLog = new AtomicLong(nanoClock.getAsLong() - WARN_INTERVAL_NANOS);
    }

    /**
     * BE-275: interceptor for the client OUTBOUND channel that exposes the session id of the message being handled
     * to {@link #handleErrorMessageToClient} (see {@link #outboundSessionIds}). Must be registered on the same channel
     * whose subscriber is the STOMP sub-protocol handler.
     */
    public ExecutorChannelInterceptor outboundSessionInterceptor() {
        return new ExecutorChannelInterceptor() {
            @Override
            public Message<?> beforeHandle(Message<?> message, MessageChannel channel, MessageHandler handler) {
                // a stack, not a single value: a nested send handled synchronously on the same thread must neither
                // inherit the outer id (no id -> NO_SESSION) nor wipe it when it finishes
                String id = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
                ArrayDeque<String> stack = outboundSessionIds.get();
                if (stack == null) {
                    stack = new ArrayDeque<>(2);
                    outboundSessionIds.set(stack);
                }
                stack.push(id != null ? id : NO_SESSION);
                return message;
            }

            @Override
            public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                            @Nullable Exception ex) {
                ArrayDeque<String> stack = outboundSessionIds.get();
                if (stack != null) {
                    stack.poll();
                    if (stack.isEmpty()) {
                        outboundSessionIds.remove();
                    }
                }
            }
        };
    }

    /** Session id from the message headers, else the one of the outbound message handled on this thread (may be null). */
    @Nullable
    private String sessionIdOf(Message<?> message) {
        String id = SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
        if (id != null) {
            return id;
        }
        ArrayDeque<String> stack = outboundSessionIds.get();
        String current = stack != null ? stack.peek() : null;
        return current == null || NO_SESSION.equals(current) ? null : current;
    }

    @Override
    @Nullable
    public Message<byte[]> handleClientMessageProcessingError(@Nullable Message<byte[]> clientMessage, Throwable ex) {
        Message<byte[]> base = super.handleClientMessageProcessingError(clientMessage, ex);
        if (base == null) {
            return null;
        }
        String noSessionId = unknownSessionId(ex);
        if (noSessionId != null) {
            // Spring 6.2: a non-CONNECT frame without a prior CONNECT fails with IllegalStateException
            // "Unknown session" BEFORE the interceptors (in 6.1 it reached StompDestinationAuthorizationInterceptor
            // and got WS_NO_SESSION). Code contract unchanged: no authenticated session = WS_NO_SESSION.
            WsErrorCode noSession = WsErrorCode.WS_NO_SESSION;
            log.debug("[WS-Error] Frame without CONNECT (session {}) -> {}", noSessionId, noSession);
            recordCloseReason(noSessionId, noSession);
            return withCode(base, noSession, true, StompDestinationAuthorizationInterceptor.REJECTION_MESSAGE);
        }
        WsErrorCode code = resolveCode(ex);
        boolean sanitizeMessage = false;
        if (code == WsErrorCode.WS_INTERNAL) {
            sanitizeMessage = true;
            if (clientMessage == null) {
                warnBadFrame(ex);
            } else if (isExpectedRejection(ex)) {
                // oczekiwane odrzucenie z kodem WS_INTERNAL (np. blacklista niedostępna przy CONNECT, BE-233):
                // interceptor loguje je sam, z ograniczeniem częstotliwości - bez ERROR + stack trace na każdą ramkę
                log.debug("[WS-Error] Odrzucenie ramki -> {}", code);
            } else {
                log.error("[WS-Error] Nieoczekiwany błąd przetwarzania ramki STOMP -> {}", code, ex);
            }
        }
        // BE-268: with clientMessage == null (unparseable frame) there is no session id, so this is a no-op and the
        // following PROTOCOL_ERROR close falls back to WS_INTERNAL in WsCloseReasonDecoratorFactory - the same code
        // the frame carries in that case (resolveCode gives WS_INTERNAL without a StompRejectedException).
        recordCloseReason(clientMessage != null ? clientMessage : base, code);
        return withCode(base, code, sanitizeMessage, INTERNAL_MESSAGE);
    }

    @Override
    @Nullable
    public Message<byte[]> handleErrorMessageToClient(Message<byte[]> errorMessage) {
        Message<byte[]> base = super.handleErrorMessageToClient(errorMessage);
        if (base == null) {
            return null;
        }
        // kod z wcześniejszego etapu (np. ERROR zbudowany przez aplikację z własnym code) zostaje bez zmian
        String existing = StompHeaderAccessor.wrap(base).getFirstNativeHeader(WsErrorCode.HEADER);
        if (existing != null) {
            recordCloseReason(sessionIdOf(base), parseCode(existing));
            return base;
        }
        String sessionId = sessionIdOf(base);
        countHeartbeatTimeout(base, sessionId);
        recordCloseReason(sessionId, WsErrorCode.WS_INTERNAL);
        return withCode(base, WsErrorCode.WS_INTERNAL, false, INTERNAL_MESSAGE);
    }

    /**
     * BE-274: the broker drops a session silent for 3 x max(cx, sy) with an ERROR "Session closed." that has no
     * {@code code}; that is the only producer of that text, so a match means "closed for missing heartbeats".
     * Fail-safe: exact (trimmed) match only, any other shape is not counted.
     */
    private void countHeartbeatTimeout(Message<byte[]> base, @Nullable String sessionId) {
        String text = StompHeaderAccessor.wrap(base).getMessage();
        if (text != null && SPRING_SESSION_CLOSED_MESSAGE.equals(text.trim())) {
            if (heartbeatTimeouts != null) {
                heartbeatTimeouts.increment();
            }
            logHeartbeatTimeout(sessionId);
        }
    }

    /** INFO max 1 / 10 s; the rest is summed up as "N more suppressed" in the next entry. */
    private void logHeartbeatTimeout(@Nullable String sessionId) {
        long now = nanoClock.getAsLong();
        long prev = lastHeartbeatTimeoutLog.get();
        if (now - prev >= WARN_INTERVAL_NANOS && lastHeartbeatTimeoutLog.compareAndSet(prev, now)) {
            long suppressed = heartbeatTimeoutLogsSuppressed.getAndSet(0);
            // the suffix only when something was actually dropped ("0 more suppressed" is noise)
            log.info("[WS-Heartbeat] Session {} closed by the server: no client heartbeat within the limit "
                    + "(or DISCONNECT without receipt){}", sessionId != null ? sessionId : "unknown",
                    suppressed > 0 ? "; " + suppressed + " more suppressed" : "");
        } else {
            heartbeatTimeoutLogsSuppressed.incrementAndGet();
        }
    }

    private void recordCloseReason(Message<?> message, WsErrorCode code) {
        recordCloseReason(SimpMessageHeaderAccessor.getSessionId(message.getHeaders()), code);
    }

    private void recordCloseReason(@Nullable String sessionId, WsErrorCode code) {
        if (closeReasons != null) {
            closeReasons.record(sessionId, code);
        }
    }

    private static WsErrorCode parseCode(String value) {
        try {
            return WsErrorCode.valueOf(value);
        } catch (IllegalArgumentException e) {
            return WsErrorCode.WS_INTERNAL;
        }
    }

    private static Message<byte[]> withCode(Message<byte[]> base, WsErrorCode code, boolean sanitizeMessage,
                                            String sanitizedMessage) {
        // wrap() daje mutowalną kopię nagłówków (pułapka: bez tego setNativeHeader rzuca na zamrożonych nagłówkach)
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(base);
        accessor.setNativeHeader(WsErrorCode.HEADER, code.name());
        if (sanitizeMessage) {
            accessor.setMessage(sanitizedMessage);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(base.getPayload(), accessor.getMessageHeaders());
    }

    /** WARN bez stack trace, max 1 / 10 s; w logu tylko klasa wyjątku i zsanityzowana, przycięta treść. */
    private void warnBadFrame(Throwable ex) {
        long now = nanoClock.getAsLong();
        long prev = lastBadFrameWarn.get();
        if (now - prev >= WARN_INTERVAL_NANOS && lastBadFrameWarn.compareAndSet(prev, now)) {
            log.warn("[WS-Error] Nieparsowalna ramka STOMP od klienta -> WS_INTERNAL (log ograniczony do 1/10 s): {}: {}",
                    ex.getClass().getSimpleName(), StompDestinationAuthorizationInterceptor.sanitize(ex.getMessage()));
        }
    }

    /**
     * Session id when the cause chain of {@code ex} contains Spring's "Unknown session: id" exception (frame without
     * a prior CONNECT), else null. The whole chain is checked (the exception may be wrapped, e.g. by
     * {@code MessageDeliveryException}). Matches on class ({@link IllegalStateException}) and message prefix -
     * fail-safe: any other shape stays {@link WsErrorCode#WS_INTERNAL} (ERROR + stack trace as before).
     */
    @Nullable
    static String unknownSessionId(@Nullable Throwable ex) {
        for (Throwable t : CauseChains.of(ex)) {
            if (t instanceof IllegalStateException && t.getMessage() != null
                    && t.getMessage().startsWith(SPRING_UNKNOWN_SESSION_PREFIX)) {
                String id = t.getMessage().substring(SPRING_UNKNOWN_SESSION_PREFIX.length());
                return id.isBlank() ? null : id;
            }
        }
        return null;
    }

    private static boolean isExpectedRejection(@Nullable Throwable ex) {
        return CauseChains.of(ex).stream().anyMatch(StompRejectedException.class::isInstance);
    }

    /** Pierwszy {@link StompRejectedException} w łańcuchu przyczyn lub {@link WsErrorCode#WS_INTERNAL}. */
    static WsErrorCode resolveCode(@Nullable Throwable ex) {
        for (Throwable t : CauseChains.of(ex)) {
            if (t instanceof StompRejectedException rejected) {
                return rejected.getCode();
            }
        }
        return WsErrorCode.WS_INTERNAL;
    }
}
