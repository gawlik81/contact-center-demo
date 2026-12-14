package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.cache.CacheInvalidationBus;
import com.contactcenter.infrastructure.cache.CacheInvalidationChannel;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@DisplayName("BE-319: VoicebotConfigProvider - cache, negatywne wyniki, invalidacja, kontekst tenanta")
class VoicebotConfigProviderImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    private TenantVoicebotConfigRepository repository;
    private TenantService tenantService;
    private CacheInvalidationBus bus;
    private VoicebotConfigProviderImpl provider;

    @BeforeEach
    void setUp() {
        repository = mock(TenantVoicebotConfigRepository.class);
        tenantService = mock(TenantService.class);
        bus = mock(CacheInvalidationBus.class);
        provider = new VoicebotConfigProviderImpl(repository, tenantService, bus, Duration.ofMinutes(5), 100);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static TenantVoicebotConfig entity(UUID tenant) {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(tenant);
        c.setAgentId("agent_1");
        c.setApiKey("sk_secret");
        byte[] d = new byte[32];
        Arrays.fill(d, (byte) 1);
        c.setToolSecret(d, java.time.Instant.now());
        c.setEnabled(true);
        return c;
    }

    @Test
    @DisplayName("drugi odczyt z cache: jedno zapytanie do repozytorium; dane zdeszyfrowane w pamięci")
    void secondReadHitsCache() {
        when(repository.findForRuntime(TENANT)).thenReturn(Optional.of(entity(TENANT)));

        VoicebotRuntimeConfig first = provider.find(TENANT).orElseThrow();
        VoicebotRuntimeConfig second = provider.find(TENANT).orElseThrow();

        assertThat(second).isSameAs(first);
        assertThat(first.apiKey()).isEqualTo("sk_secret");
        verify(repository, times(1)).findForRuntime(TENANT);
    }

    @Test
    @DisplayName("negatywny wynik (brak konfiguracji) też jest cache'owany")
    void negativeResultIsCached() {
        when(repository.findForRuntime(TENANT)).thenReturn(Optional.empty());

        assertThat(provider.find(TENANT)).isEmpty();
        assertThat(provider.find(TENANT)).isEmpty();

        verify(repository, times(1)).findForRuntime(TENANT);
    }

    @Test
    @DisplayName("invalidate: kolejny odczyt idzie do bazy, dotyczy obu cache (konfiguracja i uprawnienie), tylko tego tenanta")
    void invalidateReloads() {
        when(repository.findForRuntime(any())).thenReturn(Optional.empty());
        when(tenantService.isAiAgentsEnabled(any())).thenReturn(true);
        provider.find(TENANT);
        provider.find(OTHER);
        provider.isAiAgentsAllowed(TENANT);
        provider.isAiAgentsAllowed(OTHER);

        provider.invalidate(TENANT);
        provider.find(TENANT);
        provider.find(OTHER);
        provider.isAiAgentsAllowed(TENANT);
        provider.isAiAgentsAllowed(OTHER);

        verify(repository, times(2)).findForRuntime(TENANT);
        verify(repository, times(1)).findForRuntime(OTHER);
        verify(tenantService, times(2)).isAiAgentsEnabled(TENANT);
        verify(tenantService, times(1)).isAiAgentsEnabled(OTHER);
    }

    @Test
    @DisplayName("uprawnienie platformy jest cache'owane (true i false)")
    void allowedFlagCached() {
        when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(false);
        when(tenantService.isAiAgentsEnabled(OTHER)).thenReturn(true);

        assertThat(provider.isAiAgentsAllowed(TENANT)).isFalse();
        assertThat(provider.isAiAgentsAllowed(TENANT)).isFalse();
        assertThat(provider.isAiAgentsAllowed(OTHER)).isTrue();
        assertThat(provider.isAiAgentsAllowed(OTHER)).isTrue();

        verify(tenantService, times(1)).isAiAgentsEnabled(TENANT);
        verify(tenantService, times(1)).isAiAgentsEnabled(OTHER);
    }

    @Test
    @DisplayName("błąd odczytu NIE jest cache'owany: następna próba pyta bazę ponownie")
    void failureIsNotCached() {
        when(repository.findForRuntime(TENANT))
                .thenThrow(new IllegalStateException("db down"))
                .thenReturn(Optional.of(entity(TENANT)));

        assertThatThrownBy(() -> provider.find(TENANT)).isInstanceOf(IllegalStateException.class);
        assertThat(provider.find(TENANT)).isPresent();
    }

    @Test
    @DisplayName("null tenantId: pusty wynik / false, bez zapytań")
    void nullTenant() {
        assertThat(provider.find(null)).isEmpty();
        assertThat(provider.isAiAgentsAllowed(null)).isFalse();
        provider.invalidate(null);

        verifyNoMoreInteractions(repository, tenantService);
    }

    @Test
    @DisplayName("odczyt ustawia TenantContext na czas zapytania i przywraca poprzedni stan (ścieżka REST nie traci kontekstu)")
    void tenantContextSetAndRestored() {
        UUID caller = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        TenantContext.setTenantId(caller);
        TenantContext.setUserId(user);
        TenantContext.setUserRole("ADMIN");
        UUID[] seen = new UUID[1];
        when(repository.findForRuntime(TENANT)).thenAnswer(inv -> {
            seen[0] = TenantContext.getTenantIdOrNull();
            return Optional.empty();
        });

        provider.find(TENANT);

        assertThat(seen[0]).isEqualTo(TENANT);
        assertThat(TenantContext.getTenantIdOrNull()).isEqualTo(caller);
        assertThat(TenantContext.getUserIdOrNull()).isEqualTo(user);
        assertThat(TenantContext.getUserRole()).isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("bez kontekstu wywołującego: po odczycie kontekst jest pusty (także po błędzie)")
    void tenantContextClearedWhenNoneBefore() {
        when(repository.findForRuntime(TENANT)).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> provider.find(TENANT)).isInstanceOf(IllegalStateException.class);

        assertThat(TenantContext.getTenantIdOrNull()).isNull();
        assertThat(TenantContext.getUserIdOrNull()).isNull();
    }

    @Test
    @DisplayName("subskrypcja kanału VOICEBOT_CONFIG: komunikat z busa unieważnia wpis (inwalidacja z innej instancji)")
    @SuppressWarnings("unchecked")
    void busMessageInvalidates() {
        when(repository.findForRuntime(TENANT)).thenReturn(Optional.empty());
        provider.subscribeToInvalidation();
        ArgumentCaptor<Consumer<UUID>> handler = ArgumentCaptor.forClass(Consumer.class);
        verify(bus).subscribe(eq(CacheInvalidationChannel.VOICEBOT_CONFIG), handler.capture());
        provider.find(TENANT);

        handler.getValue().accept(TENANT);
        provider.find(TENANT);

        verify(repository, times(2)).findForRuntime(TENANT);
    }

    @Test
    @DisplayName("wartości odszyfrowane nie trafiają do Redis: provider nie ma żadnej zależności od Redis/cache Springa, bus niesie tylko UUID")
    void decryptedValuesNeverLeaveTheProcess() {
        for (Field f : VoicebotConfigProviderImpl.class.getDeclaredFields()) {
            String type = f.getType().getName();
            assertThat(type).as("pole %s", f.getName())
                    .doesNotContain("redis", "Redis", "springframework.cache");
        }
        // the only outbound channel is the invalidation bus, whose API accepts a channel and a tenantId (UUID) only
        assertThat(Arrays.stream(CacheInvalidationBus.class.getMethods())
                .filter(m -> m.getName().equals("publish"))
                .map(m -> Arrays.toString(m.getParameterTypes())))
                .containsExactly("[class com.contactcenter.infrastructure.cache.CacheInvalidationChannel, class java.util.UUID]");
    }

    @Test
    @DisplayName("S3/S4: TTL musi być > 0 i <= 5 min, max-size >= 1 (okno nieaktualności kill switcha ma górną granicę)")
    void ttlIsValidated() {
        for (Duration bad : new Duration[]{Duration.ZERO, Duration.ofSeconds(-1), Duration.ofMinutes(5).plusSeconds(1),
                Duration.ofHours(1)}) {
            assertThatThrownBy(() -> new VoicebotConfigProviderImpl(repository, tenantService, bus, bad, 10))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new VoicebotConfigProviderImpl(repository, tenantService, bus, Duration.ofSeconds(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
        new VoicebotConfigProviderImpl(repository, tenantService, bus, Duration.ofMinutes(5), 1);
    }

    @Test
    @DisplayName("TTL: po upływie czasu wpis jest przeładowany (obie pamięci podręczne), przed upływem nie")
    void entriesExpireAfterTtl() {
        long[] now = {0L};
        VoicebotConfigProviderImpl timed = new VoicebotConfigProviderImpl(repository, tenantService, bus,
                Duration.ofSeconds(60), 100, () -> now[0]);
        when(repository.findForRuntime(TENANT)).thenReturn(Optional.empty());
        when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(false);

        timed.find(TENANT);
        timed.isAiAgentsAllowed(TENANT);
        now[0] = Duration.ofSeconds(59).toNanos();
        timed.find(TENANT);
        timed.isAiAgentsAllowed(TENANT);
        verify(repository, times(1)).findForRuntime(TENANT);
        verify(tenantService, times(1)).isAiAgentsEnabled(TENANT);

        now[0] = Duration.ofSeconds(61).toNanos();
        when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(true);
        timed.find(TENANT);
        assertThat(timed.isAiAgentsAllowed(TENANT)).isTrue();
        verify(repository, times(2)).findForRuntime(TENANT);
        verify(tenantService, times(2)).isAiAgentsEnabled(TENANT);
    }
}
