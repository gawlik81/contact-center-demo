package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotUsageResponse;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("BE-329: VoicebotUsageServiceImpl")
class VoicebotUsageServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();

    private final VoicebotConfigProvider configs = mock(VoicebotConfigProvider.class);
    private final VoicebotSlotService slots = mock(VoicebotSlotService.class);
    private final VoicebotProviderUsage provider = mock(VoicebotProviderUsage.class);
    private final VoicebotPlatformProperties platform = new VoicebotPlatformProperties();
    private final VoicebotUsageServiceImpl service = new VoicebotUsageServiceImpl(configs, slots, platform, provider);

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        when(slots.activeCount(TENANT)).thenReturn(OptionalLong.of(2));
        when(slots.activeCountGlobal()).thenReturn(OptionalLong.of(2));
        when(slots.skippedCalls(TENANT)).thenReturn(Optional.of(new VoicebotSlotService.SkippedCalls(1, 4)));
        when(provider.liveCalls(any())).thenReturn(OptionalLong.of(3));
        when(configs.isAiAgentsAllowed(TENANT)).thenReturn(true);
        config(true, 5, new byte[32]);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void config(boolean enabled, Integer limit, byte[] toolSecretDigest) {
        when(configs.find(TENANT)).thenReturn(Optional.of(new VoicebotRuntimeConfig(TENANT,
                VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, enabled, "agent_1", "key", null,
                toolSecretDigest, null, null, null, limit, 1)));
    }

    @Test
    @DisplayName("komplet danych, bez sufitu: licznik globalny nie jest czytany")
    void fullAnswer() {
        VoicebotUsageResponse r = service.get(TENANT);

        assertThat(r).isEqualTo(new VoicebotUsageResponse(true, true, true, true, 2L, 5, 5, false, 1L, 4L, 3L));
        verify(slots, never()).activeCountGlobal();
    }

    @Test
    @DisplayName("sufit platformy: effective = min, flaga osiagniecia; bez limitu tenanta effective = sufit")
    void ceiling() {
        platform.setGlobalMaxConcurrentCalls(2);

        VoicebotUsageResponse reached = service.get(TENANT);
        assertThat(reached.globalCeilingReached()).isTrue();
        assertThat(reached.effectiveMaxConcurrentCalls()).isEqualTo(2);

        platform.setGlobalMaxConcurrentCalls(10);
        config(true, null, new byte[32]);
        VoicebotUsageResponse free = service.get(TENANT);
        assertThat(free.globalCeilingReached()).isFalse();
        assertThat(free.maxConcurrentCalls()).isNull();
        assertThat(free.effectiveMaxConcurrentCalls()).isEqualTo(10);
    }

    @Test
    @DisplayName("Redis niedostepny (licznik tenanta, globalny lub pominietych): available=false, limity dalej sa")
    void redisDown() {
        platform.setGlobalMaxConcurrentCalls(10);
        for (Runnable failure : new Runnable[]{
                () -> when(slots.activeCount(TENANT)).thenReturn(OptionalLong.empty()),
                () -> when(slots.activeCountGlobal()).thenReturn(OptionalLong.empty()),
                () -> when(slots.skippedCalls(TENANT)).thenReturn(Optional.empty())}) {
            when(slots.activeCount(TENANT)).thenReturn(OptionalLong.of(2));
            when(slots.activeCountGlobal()).thenReturn(OptionalLong.of(2));
            when(slots.skippedCalls(TENANT)).thenReturn(Optional.of(new VoicebotSlotService.SkippedCalls(1, 4)));
            failure.run();

            VoicebotUsageResponse r = service.get(TENANT);

            assertThat(r.available()).isFalse();
            assertThat(r.activeCalls()).isNull();
            assertThat(r.globalCeilingReached()).isNull();
            assertThat(r.skippedToday()).isNull();
            assertThat(r.skippedLast7Days()).isNull();
            assertThat(r.maxConcurrentCalls()).isEqualTo(5);
        }
    }

    @Test
    @DisplayName("brak konfiguracji: zera z licznikow, zadnego wywolania dostawcy")
    void notConfigured() {
        when(configs.find(TENANT)).thenReturn(Optional.empty());

        VoicebotUsageResponse r = service.get(TENANT);

        assertThat(r.configured()).isFalse();
        assertThat(r.enabled()).isFalse();
        assertThat(r.activeCalls()).isEqualTo(2L);
        assertThat(r.providerLiveCount()).isNull();
        verifyNoInteractions(provider);
    }

    @Test
    @DisplayName("kill switch, bot wylaczony, niekompletny lub bez uprawnienia AI: bez wywolania dostawcy")
    void switchedOffNeverAsksProvider() {
        platform.setEnabled(false);
        assertThat(service.get(TENANT).platformEnabled()).isFalse();

        platform.setEnabled(true);
        config(false, 5, new byte[32]);
        assertThat(service.get(TENANT).enabled()).isFalse();

        config(true, 5, null);
        service.get(TENANT);

        config(true, 5, new byte[32]);
        when(configs.isAiAgentsAllowed(TENANT)).thenReturn(false);
        service.get(TENANT);

        verifyNoInteractions(provider);
    }

    @Test
    @DisplayName("blad dostawcy: tylko brak providerLiveCount")
    void providerFailure() {
        when(provider.liveCalls(any())).thenReturn(OptionalLong.empty());

        VoicebotUsageResponse r = service.get(TENANT);

        assertThat(r.available()).isTrue();
        assertThat(r.providerLiveCount()).isNull();
    }

    @Test
    @DisplayName("tenant spoza kontekstu: odmowa, nic nie jest czytane")
    void foreignTenant() {
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(configs, slots, provider);
    }
}
