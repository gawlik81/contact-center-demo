package com.contactcenter.domain.voicebot;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("BE-319: VoicebotAvailability.isActive = uprawnienie platformy AND enabled AND konfiguracja kompletna")
class VoicebotAvailabilityTest {

    private static final UUID TENANT = UUID.randomUUID();

    private VoicebotConfigProvider provider;
    private com.contactcenter.domain.tenant.TenantStatusGate gate;
    private io.micrometer.core.instrument.simple.SimpleMeterRegistry registry;
    private java.util.concurrent.atomic.AtomicLong clockNanos;
    private VoicebotAvailability availability;

    @BeforeEach
    void setUp() {
        provider = mock(VoicebotConfigProvider.class);
        gate = mock(com.contactcenter.domain.tenant.TenantStatusGate.class);
        registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        clockNanos = new java.util.concurrent.atomic.AtomicLong(1_000_000_000_000L);
        availability = new VoicebotAvailability(provider, gate, registry,
                new VoicebotPlatformProperties(), clockNanos::get);
    }

    private double errors() {
        return registry.counter(VoicebotAvailability.METRIC_ERRORS).count();
    }

    @Test
    @DisplayName("BE-323: kill switch voicebot.platform.enabled=false = false dla kazdego tenanta, bez dotykania bazy")
    void killSwitchDisablesEveryTenant() {
        VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
        platform.setEnabled(false);
        availability = new VoicebotAvailability(provider, gate, registry, platform, clockNanos::get);
        given(true, config(true, "agent", "key", true, "whsec"));

        assertThat(availability.isActive(TENANT)).isFalse();
        org.mockito.Mockito.verifyNoInteractions(provider, gate);

        platform.setEnabled(true);
        assertThat(availability.isActive(TENANT)).as("bez zmian w bazie wlaczenie przywraca bota").isTrue();
    }

    @Test
    @DisplayName("M3: tenant nieaktywny (INACTIVE wg TenantStatusGate) = false mimo pełnej konfiguracji i uprawnienia")
    void inactiveTenantIsNotActive() {
        given(true, config(true, "agent", "key", true, "whsec"));
        when(gate.isBlocked(TENANT)).thenReturn(true);

        assertThat(availability.isActive(TENANT)).isFalse();
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    @DisplayName("M3: błąd bramki statusu = fail closed (false) i liczony jako błąd")
    void statusGateFailureFailsClosed() {
        given(true, config(true, "agent", "key", true, "whsec"));
        when(gate.isBlocked(TENANT)).thenThrow(new IllegalStateException("db down"));

        assertThat(availability.isActive(TENANT)).isFalse();
        assertThat(errors()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("I1: błędy zwiększają licznik cc.voicebot.availability.errors; WARN najwyżej raz na 30 s")
    void errorsAreCountedAndWarnRateLimited() {
        when(provider.find(any())).thenThrow(new IllegalStateException("db down"));
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(VoicebotAvailability.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (int i = 0; i < 50; i++) {
                assertThat(availability.isActive(TENANT)).isFalse();
            }
            assertThat(errors()).isEqualTo(50.0);
            assertThat(appender.list).hasSize(1);
            assertThat(appender.list.get(0).getFormattedMessage()).doesNotContain("db down");

            clockNanos.addAndGet(java.util.concurrent.TimeUnit.SECONDS.toNanos(31));
            availability.isActive(TENANT);
            assertThat(appender.list).hasSize(2);
            assertThat(appender.list.get(1).getFormattedMessage()).contains("suppressedSinceLastWarn=49");
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static VoicebotRuntimeConfig config(boolean enabled, String agent, String key, boolean toolSecret,
                                                String webhook) {
        return new VoicebotRuntimeConfig(TENANT, VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, enabled, agent, key,
                webhook, toolSecret ? new byte[32] : null, Instant.now(), null, null, null, 0);
    }

    private void given(boolean allowed, VoicebotRuntimeConfig config) {
        when(provider.isAiAgentsAllowed(TENANT)).thenReturn(allowed);
        when(provider.find(TENANT)).thenReturn(Optional.ofNullable(config));
    }

    @Test
    @DisplayName("true tylko dla pełnej konfiguracji z uprawnieniem platformy i włączonym przełącznikiem")
    void activeOnlyWhenEverythingIsSet() {
        given(true, config(true, "agent", "key", true, "whsec"));
        assertThat(availability.isActive(TENANT)).isTrue();
    }

    @Test
    @DisplayName("bez sekretu webhooka nadal aktywny (webhook post-call dochodzi później, nie blokuje rozmów)")
    void webhookSecretNotRequired() {
        given(true, config(true, "agent", "key", true, null));
        assertThat(availability.isActive(TENANT)).isTrue();
    }

    @Test
    @DisplayName("false: brak uprawnienia platformy")
    void inactiveWithoutPlatformPermission() {
        given(false, config(true, "agent", "key", true, "whsec"));
        assertThat(availability.isActive(TENANT)).isFalse();
    }

    @Test
    @DisplayName("false: enabled=false")
    void inactiveWhenDisabled() {
        given(true, config(false, "agent", "key", true, "whsec"));
        assertThat(availability.isActive(TENANT)).isFalse();
    }

    @Test
    @DisplayName("false: brakuje agenta, klucza albo tool secret")
    void inactiveWhenIncomplete() {
        given(true, config(true, null, "key", true, "whsec"));
        assertThat(availability.isActive(TENANT)).isFalse();
        given(true, config(true, "agent", null, true, "whsec"));
        assertThat(availability.isActive(TENANT)).isFalse();
        given(true, config(true, "agent", "key", false, "whsec"));
        assertThat(availability.isActive(TENANT)).isFalse();
    }

    @Test
    @DisplayName("false: brak wiersza konfiguracji; null tenantId")
    void inactiveWithoutRowOrTenant() {
        given(true, null);
        assertThat(availability.isActive(TENANT)).isFalse();
        assertThat(availability.isActive(null)).isFalse();
    }

    @Test
    @DisplayName("błąd odczytu (np. 22P02/baza niedostępna): fail closed = false, bez wyjątku do ścieżki połączenia")
    void failsClosedOnError() {
        when(provider.find(any())).thenThrow(new IllegalStateException("db down"));
        assertThat(availability.isActive(TENANT)).isFalse();

        org.mockito.Mockito.reset(provider);
        given(true, config(true, "agent", "key", true, "whsec"));
        when(provider.isAiAgentsAllowed(TENANT)).thenThrow(new IllegalStateException("db down"));
        assertThat(availability.isActive(TENANT)).isFalse();
    }
}
