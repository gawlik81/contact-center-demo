package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@DisplayName("VoiceEndpointEventPublisher (BE-353): fan-out bez transakcji")
class VoiceEndpointEventPublisherTest {

    private static final UUID TENANT = UUID.randomUUID();
    private final WebSocketEventBroadcaster broadcaster = mock(WebSocketEventBroadcaster.class);
    private final VoiceEndpointEventPublisher publisher = new VoiceEndpointEventPublisher(broadcaster);

    @AfterEach
    void tearDown() {
        publisher.shutdown();
        TenantContext.clear();
    }

    private static List<UUID> users(int n) {
        List<UUID> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(UUID.randomUUID());
        }
        return list;
    }

    @Test
    @DisplayName("mała partia jest wysyłana synchronicznie w wątku wołającego, błąd jednego odbiorcy nie przerywa reszty")
    void smallBatchIsInline() {
        List<UUID> users = users(3);
        doThrow(new IllegalStateException("redis down")).when(broadcaster).sendToUser(any(UUID.class), any());
        publisher.publish(TENANT, users, VoiceEndpoint.WEB, Instant.now(), "DEVICE_UNAVAILABLE");
        verify(broadcaster, times(3)).sendToUser(any(UUID.class), any(WebSocketEvent.class));
    }

    @Test
    @DisplayName("duża partia (> INLINE_LIMIT) idzie do wykonawcy: wszyscy dostają zdarzenie, kontekst tenanta przywrócony i wyczyszczony")
    void largeBatchGoesToExecutor() throws Exception {
        UUID callerTenant = UUID.randomUUID();
        TenantContext.setTenantId(callerTenant);
        List<UUID> seenTenants = new CopyOnWriteArrayList<>();
        List<String> threads = new CopyOnWriteArrayList<>();
        doAnswer(inv -> {
            seenTenants.add(TenantContext.getTenantIdOrNull());
            threads.add(Thread.currentThread().getName());
            return null;
        }).when(broadcaster).sendToUser(any(UUID.class), any());
        int n = VoiceEndpointEventPublisher.INLINE_LIMIT + 50;

        publisher.publish(TENANT, users(n), VoiceEndpoint.WEB, Instant.now(), "DEVICE_UNAVAILABLE");

        verify(broadcaster, timeout(10_000).times(n)).sendToUser(any(UUID.class), any(WebSocketEvent.class));
        assertThat(threads).allMatch(t -> t.startsWith("voice-endpoint-fanout-"));
        assertThat(seenTenants).containsOnly(callerTenant);
        // the caller's own context is untouched
        assertThat(TenantContext.getTenantIdOrNull()).isEqualTo(callerTenant);
    }
}
