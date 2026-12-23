package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * Sends {@code VOICE_ENDPOINT_CHANGED} (BE-353) to the agent's topic {@code /topic/user/{id}/events}, which reaches
 * every session of the agent on every backend instance (Redis fan-out inside the broadcaster).
 *
 * <p>The event is published AFTER COMMIT of the transaction that changed the column (immediately when there is none),
 * so a rolled back change never reaches a client and a client that reacts with {@code GET} sees the new state. A
 * failure to publish is logged and swallowed: the state is already committed and the client reads it with {@code GET}
 * on reconnect.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class VoiceEndpointEventPublisher {

    /** The agent chose the channel (PUT /api/agent/me/voice-endpoint). */
    static final String REASON_USER_SELECTED = "USER_SELECTED";
    /** The mobile device stopped being valid (logout, deactivation, flag off, shared phone, session end, ...). */
    static final String REASON_DEVICE_UNAVAILABLE = "DEVICE_UNAVAILABLE";

    private final WebSocketEventBroadcaster broadcaster;

    void publish(UUID tenantId, Collection<UUID> userIds, VoiceEndpoint endpoint, Instant changedAt, String reason) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        // snapshot: the caller's collection may be reused/mutated before the commit
        var users = java.util.List.copyOf(userIds);
        Runnable send = () -> {
            for (UUID userId : users) {
                try {
                    broadcaster.sendToUser(userId, WebSocketEvent.voiceEndpointChanged(tenantId, endpoint.name(),
                            changedAt, reason));
                } catch (RuntimeException e) {
                    log.warn("[VoiceEndpoint] Nie udało się wysłać zdarzenia: tenant={}, userId={}: {}", tenantId,
                            userId, e.toString());
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }
}
