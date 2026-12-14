package com.contactcenter.infrastructure.websocket;

import com.contactcenter.security.WsErrorCode;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hand-over of the BE-236 error code from the place that builds a STOMP {@code ERROR} frame to the place that closes
 * the transport (BE-268): Spring's {@code StompSubProtocolHandler} closes the session with a fixed
 * {@code CloseStatus.PROTOCOL_ERROR} right after an outgoing ERROR frame and offers no hook for the close reason.
 *
 * <p>The code is recorded BEFORE the frame is handed to the (possibly lossy) send path, so it is available at close
 * time even when the frame itself never reaches the client. Entries are removed when the session is closed.
 *
 * <p>The map is bounded by {@link #MAX_ENTRIES}; the bound is APPROXIMATE (size check and put are not atomic, so it can
 * be overshot by the number of concurrently recording threads). When an entry is dropped at capacity the close falls
 * back to {@code WS_INTERNAL}; the drop is counted ({@value #METRIC_DROPPED}, rate-limited WARN) and the current size is
 * exported as the gauge {@value #GAUGE_SIZE}.
 */
@Slf4j
public class WsCloseReasonRegistry {

    static final int MAX_ENTRIES = 10_000;
    public static final String METRIC_DROPPED = "ws.close_reason.registry.dropped";
    public static final String GAUGE_SIZE = "ws.close_reason.registry.size";
    private static final long WARN_INTERVAL_MILLIS = 10_000;

    private final ConcurrentHashMap<String, WsErrorCode> codes = new ConcurrentHashMap<>();
    private final MeterRegistry meters;
    private final AtomicLong lastWarn = new AtomicLong();

    /** Without metrics (tests). */
    public WsCloseReasonRegistry() {
        this(null);
    }

    public WsCloseReasonRegistry(MeterRegistry meters) {
        this.meters = meters;
        if (meters != null) {
            meters.gauge(GAUGE_SIZE, codes, ConcurrentHashMap::size);
        }
    }

    /** Remembers the code of the ERROR frame sent to {@code sessionId}; no-op for a {@code null} id. */
    public void record(String sessionId, WsErrorCode code) {
        if (sessionId == null || code == null) {
            return;
        }
        if (codes.size() < MAX_ENTRIES || codes.containsKey(sessionId)) {
            codes.put(sessionId, code);
            return;
        }
        if (meters != null) {
            meters.counter(METRIC_DROPPED).increment();
        }
        long now = System.currentTimeMillis();
        long prev = lastWarn.get();
        if (now - prev >= WARN_INTERVAL_MILLIS && lastWarn.compareAndSet(prev, now)) {
            log.warn("[WS-CloseReason] Rejestr kodow zamkniecia pelny ({}) - zamkniecie dostanie WS_INTERNAL "
                    + "(log co 10 s, licznik {})", MAX_ENTRIES, METRIC_DROPPED);
        }
    }

    /** Returns and forgets the recorded code, or {@code null}. */
    public WsErrorCode take(String sessionId) {
        return sessionId == null ? null : codes.remove(sessionId);
    }

    /** Forgets the session (closed without a Spring-initiated close). */
    public void forget(String sessionId) {
        if (sessionId != null) {
            codes.remove(sessionId);
        }
    }

    int size() {
        return codes.size();
    }
}
