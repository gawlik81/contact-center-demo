package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.voicebot.VoicebotKnownTenants.Presence;
import com.contactcenter.infrastructure.cache.CacheInvalidationBus;
import com.contactcenter.infrastructure.cache.CacheInvalidationChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("VoicebotKnownTenants: zestaw istniejacych tenantow dla webhookow (BE-325/BE-326)")
class VoicebotKnownTenantsTest {

    private static final UUID A = UUID.randomUUID();
    private final TenantService tenants = mock(TenantService.class);
    private final CacheInvalidationBus bus = mock(CacheInvalidationBus.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-10T12:00:00Z"));
    private VoicebotKnownTenants known;

    @BeforeEach
    void setUp() {
        Clock clock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId z) { return this; }
            public Instant instant() { return now.get(); }
        };
        known = new VoicebotKnownTenants(tenants, bus, Duration.ofSeconds(60), clock);
    }

    @Test
    @DisplayName("po restarcie (nic nie zaladowane) pierwsze zapytanie laduje zestaw leniwie; potem PRESENT/ABSENT bez bazy")
    void lazyLoadAfterRestart() {
        when(tenants.findAllTenantIds()).thenReturn(Set.of(A));

        assertThat(known.presence(A)).isEqualTo(Presence.PRESENT);
        for (int i = 0; i < 1000; i++) {
            assertThat(known.presence(UUID.randomUUID())).isEqualTo(Presence.ABSENT);
        }
        assertThat(known.presence(null)).isEqualTo(Presence.ABSENT);
        verify(tenants, times(1)).findAllTenantIds();
    }

    @Test
    @DisplayName("ladowanie nieudane i nic starszego: UNKNOWN (fail do bazy, nie do odrzucenia), ponowna proba dopiero po 5 s")
    void failedFirstLoadIsUnknownNotAbsent() {
        doThrow(new IllegalStateException("db down")).when(tenants).findAllTenantIds();

        assertThat(known.presence(A)).isEqualTo(Presence.UNKNOWN);
        assertThat(known.presence(UUID.randomUUID())).isEqualTo(Presence.UNKNOWN);
        verify(tenants, times(1)).findAllTenantIds();

        doReturn(Set.of(A)).when(tenants).findAllTenantIds();
        now.set(now.get().plusSeconds(6));
        assertThat(known.presence(A)).isEqualTo(Presence.PRESENT);
    }

    @Test
    @DisplayName("po TTL przeladowanie; nieudane przeladowanie zachowuje poprzedni zestaw")
    void reloadAfterTtlKeepsOldSetOnFailure() {
        when(tenants.findAllTenantIds()).thenReturn(Set.of(A));
        assertThat(known.presence(A)).isEqualTo(Presence.PRESENT);

        now.set(now.get().plusSeconds(61));
        doThrow(new IllegalStateException("db down")).when(tenants).findAllTenantIds();
        assertThat(known.presence(A)).isEqualTo(Presence.PRESENT);

        UUID fresh = UUID.randomUUID();
        now.set(now.get().plusSeconds(6));
        doReturn(Set.of(A, fresh)).when(tenants).findAllTenantIds();
        assertThat(known.presence(fresh)).isEqualTo(Presence.PRESENT);
    }

    @Test
    @DisplayName("komunikat VOICEBOT_CONFIG dopisuje tenanta natychmiast (nowo skonfigurowany tenant nie jest odrzucany do TTL)")
    @SuppressWarnings("unchecked")
    void configMessageAddsTheTenant() {
        when(tenants.findAllTenantIds()).thenReturn(Set.of(A));
        known.subscribe();
        ArgumentCaptor<Consumer<UUID>> handler = ArgumentCaptor.forClass(Consumer.class);
        verify(bus).subscribe(any(CacheInvalidationChannel.class), handler.capture());
        UUID fresh = UUID.randomUUID();
        assertThat(known.presence(fresh)).isEqualTo(Presence.ABSENT);

        handler.getValue().accept(fresh);

        assertThat(known.presence(fresh)).isEqualTo(Presence.PRESENT);
        assertThat(known.presence(A)).isEqualTo(Presence.PRESENT);
    }
}
