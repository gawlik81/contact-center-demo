package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.security.TenantContext;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sends {@code VOICE_ENDPOINT_CHANGED} (BE-353) to the agent's topic {@code /topic/user/{id}/events}, which reaches
 * every session of the agent on every backend instance (Redis fan-out inside the broadcaster).
 *
 * <p>The event is published AFTER COMMIT of the transaction that changed the column (immediately when there is none),
 * so a rolled back change never reaches a client and a client that reacts with {@code GET} sees the new state. A
 * failure to publish is logged and swallowed: the state is already committed and the client reads it with {@code GET}
 * on reconnect.
 *
 * <p><strong>Fan-out (review BE-353):</strong> a tenant-wide revocation (the flag switched off, a tenant deactivated)
 * can switch thousands of agents, one Redis publish each. Up to {@link #INLINE_LIMIT} recipients are sent in the
 * caller's thread (the common single-agent hooks stay synchronous and ordered); a larger batch is handed to a small
 * dedicated executor so that the {@code PATCH} request does not wait for the whole fan-out. The queue is bounded and
 * a rejected hand-off runs in the caller (back-pressure instead of dropping events). Count and duration are logged.
 * The event is self-contained, but the worker still restores/clears the {@code TenantContext} snapshot of the caller.
 */
@Slf4j
@Component
class VoiceEndpointEventPublisher {

    /** Recipients sent in the calling thread; a bigger batch goes to the executor. */
    static final int INLINE_LIMIT = 100;
    private static final int QUEUE_CAPACITY = 16;

    /** The agent chose the channel (PUT /api/agent/me/voice-endpoint). */
    static final String REASON_USER_SELECTED = "USER_SELECTED";
    /** The mobile device stopped being valid (logout, deactivation, flag off, shared phone, session end, ...). */
    static final String REASON_DEVICE_UNAVAILABLE = "DEVICE_UNAVAILABLE";

    private final WebSocketEventBroadcaster broadcaster;
    private final ThreadPoolExecutor fanOut;

    VoiceEndpointEventPublisher(WebSocketEventBroadcaster broadcaster) {
        this.broadcaster = broadcaster;
        AtomicInteger seq = new AtomicInteger();
        this.fanOut = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                r -> {
                    Thread t = new Thread(r, "voice-endpoint-fanout-" + seq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.AbortPolicy());
        this.fanOut.allowCoreThreadTimeOut(true);
    }

    @PreDestroy
    void shutdown() {
        fanOut.shutdown();
    }

    void publish(UUID tenantId, Collection<UUID> userIds, VoiceEndpoint endpoint, Instant changedAt, String reason) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        // snapshot: the caller's collection may be reused/mutated before the commit
        var users = java.util.List.copyOf(userIds);
        Runnable send = () -> {
            long startedNs = System.nanoTime();
            int failed = 0;
            for (UUID userId : users) {
                try {
                    broadcaster.sendToUser(userId, WebSocketEvent.voiceEndpointChanged(tenantId, endpoint.name(),
                            changedAt, reason));
                } catch (RuntimeException e) {
                    failed++;
                    log.warn("[VoiceEndpoint] Nie udało się wysłać zdarzenia: tenant={}, userId={}: {}", tenantId,
                            userId, e.toString());
                }
            }
            if (users.size() > 1) {
                log.info("[VoiceEndpoint] Rozesłano VOICE_ENDPOINT_CHANGED: tenant={}, recipients={}, failed={}, "
                        + "durationMs={}", tenantId, users.size(), failed,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs));
            }
        };
        Runnable dispatch = users.size() <= INLINE_LIMIT ? send : () -> {
            TenantContext.Snapshot snapshot = TenantContext.snapshot();
            try {
                fanOut.execute(() -> {
                    TenantContext.restore(snapshot);
                    try {
                        send.run();
                    } finally {
                        TenantContext.clear();
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // queue full: back-pressure in the caller's thread (its own TenantContext is left untouched)
                send.run();
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch.run();
                }
            });
        } else {
            dispatch.run();
        }
    }
}
