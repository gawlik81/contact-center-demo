package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestResult;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestResult.ErrorCode;
import com.contactcenter.domain.voicebot.VoicebotConnectionProbe.AgentSettings;
import com.contactcenter.domain.voicebot.VoicebotConnectionProbe.Outcome;
import com.contactcenter.domain.voicebot.VoicebotConnectionProbe.Result;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("BE-330: VoicebotConnectionTestServiceImpl")
class VoicebotConnectionTestServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final String STORED_KEY = "stored-key";
    private static final String STORED_AGENT = "agent_stored";
    private static final AgentSettings CLEAN = new AgentSettings(true, true, false, false, null);

    private final VoicebotConfigProvider provider = mock(VoicebotConfigProvider.class);
    private final VoicebotConnectionProbe probe = mock(VoicebotConnectionProbe.class);
    private final VoicebotConnectionTestRateLimiter limiter = mock(VoicebotConnectionTestRateLimiter.class);
    private final VoicebotConnectionTestServiceImpl service =
            new VoicebotConnectionTestServiceImpl(provider, probe, limiter);

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        when(limiter.tryAcquire(TENANT)).thenReturn(OptionalLong.empty());
        when(probe.probe(any(), any(), any())).thenReturn(new Result(Outcome.OK, CLEAN));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void stored(VoicebotRegion region, String agentId, String apiKey, Integer limit) {
        when(provider.find(TENANT)).thenReturn(Optional.of(new VoicebotRuntimeConfig(TENANT,
                VoicebotProviderType.values()[0], region, false, agentId, apiKey, null, null, null, null, null,
                limit, 1L)));
    }

    private VoicebotConnectionTestResult test(String apiKey, String agentId, String region) {
        return service.test(TENANT, new VoicebotConnectionTestRequest(apiKey, agentId, region));
    }

    @Test
    @DisplayName("bez ciala: zapisane poswiadczenia i region, sukces bez ostrzezen")
    void storedCredentials() {
        stored(VoicebotRegion.EU, STORED_AGENT, STORED_KEY, 5);

        VoicebotConnectionTestResult result = service.test(TENANT, null);

        assertThat(result).isEqualTo(VoicebotConnectionTestResult.ok(java.util.List.of()));
        verify(probe).probe(VoicebotRegion.EU, STORED_KEY, STORED_AGENT);
    }

    @Test
    @DisplayName("wartosci z formularza zastepuja zapisane; puste = zapisane")
    void formOverrides() {
        stored(VoicebotRegion.US, STORED_AGENT, STORED_KEY, 5);

        test(" typed-key ", "agent_typed", "eu");
        verify(probe).probe(VoicebotRegion.EU, "typed-key", "agent_typed");

        test("", " ", "");
        verify(probe).probe(VoicebotRegion.US, STORED_KEY, STORED_AGENT);
    }

    @Test
    @DisplayName("inny region niz zapisany bez klucza: zapisany klucz nie wychodzi, NOT_CONFIGURED/apiKey")
    void storedKeyNeverGoesToAnotherRegion() {
        stored(VoicebotRegion.EU, STORED_AGENT, STORED_KEY, 5);

        VoicebotConnectionTestResult result = test(null, null, "US");

        assertThat(result.errorCode()).isEqualTo(ErrorCode.NOT_CONFIGURED);
        assertThat(result.missing()).containsExactly("apiKey");
        assertThat(result.hint()).contains("innego regionu");
        verifyNoInteractions(probe, limiter);
    }

    @Test
    @DisplayName("brak konfiguracji: NOT_CONFIGURED; sam formularz wystarcza (region domyslnie US)")
    void nothingStored() {
        when(provider.find(TENANT)).thenReturn(Optional.empty());

        assertThat(service.test(TENANT, null).missing()).containsExactly("agentId", "apiKey");
        verifyNoInteractions(probe, limiter);

        assertThat(test("k", "agent_new", null).success()).isTrue();
        verify(probe).probe(VoicebotRegion.US, "k", "agent_new");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../user", "a/b", "a?x=1", "..", "a%2e", "a b", "x@evil.example"})
    @DisplayName("niedozwolony agentId z formularza: 400 bez zadania")
    void unsafeTypedAgentId(String agentId) {
        stored(VoicebotRegion.US, STORED_AGENT, STORED_KEY, 5);

        assertThatThrownBy(() -> test(null, agentId, null))
                .isInstanceOfSatisfying(VoicebotConfigValidationException.class,
                        e -> assertThat(e.getErrors()).containsOnlyKeys("agentId"));
        verifyNoInteractions(probe, limiter);
    }

    @Test
    @DisplayName("niedozwolony zapisany agentId (PUT go dopuszcza): AGENT_NOT_FOUND bez zadania")
    void unsafeStoredAgentId() {
        stored(VoicebotRegion.US, "../../v1/user", STORED_KEY, 5);

        assertThat(service.test(TENANT, null).errorCode()).isEqualTo(ErrorCode.AGENT_NOT_FOUND);
        verifyNoInteractions(probe, limiter);
    }

    @Test
    @DisplayName("niepoprawny klucz i region: 400, komunikat nie zawiera klucza")
    void invalidKeyAndRegion() {
        assertThatThrownBy(() -> test("bad key\n", null, "https://evil.example"))
                .isInstanceOfSatisfying(VoicebotConfigValidationException.class, e -> {
                    assertThat(e.getErrors()).containsOnlyKeys("apiKey", "region");
                    assertThat(e.getErrors().toString()).doesNotContain("bad key");
                });
        verifyNoInteractions(provider, probe, limiter);
    }

    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = "OK", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("kazdy nieudany wynik sondy ma odpowiadajacy errorCode")
    void failures(Outcome outcome) {
        stored(VoicebotRegion.US, STORED_AGENT, STORED_KEY, 5);
        when(probe.probe(any(), any(), any())).thenReturn(Result.failed(outcome));

        VoicebotConnectionTestResult result = service.test(TENANT, null);

        assertThat(result).isEqualTo(VoicebotConnectionTestResult.failed(ErrorCode.valueOf(outcome.name())));
        if (outcome == Outcome.UNAUTHORIZED) {
            assertThat(result.hint()).contains("region");
        }
    }

    @Test
    @DisplayName("ostrzezenia: burst, kolejka, limit agenta ponizej naszego, brak webhooka")
    void warnings() {
        stored(VoicebotRegion.US, STORED_AGENT, STORED_KEY, 5);
        when(probe.probe(any(), any(), any()))
                .thenReturn(new Result(Outcome.OK, new AgentSettings(false, false, true, true, 4)));

        assertThat(service.test(TENANT, null).warnings()).containsExactly(
                "BURST_ENABLED", "QUEUEING_ENABLED", "AGENT_LIMIT_BELOW_OURS", "NO_POST_CALL_WEBHOOK");
    }

    @Test
    @DisplayName("webhook bez transcript; limit agenta rowny naszemu albo brak naszego limitu: bez ostrzezenia o limicie")
    void transcriptAndLimitEdges() {
        when(probe.probe(any(), any(), any()))
                .thenReturn(new Result(Outcome.OK, new AgentSettings(true, false, false, false, 5)));

        stored(VoicebotRegion.US, STORED_AGENT, STORED_KEY, 5);
        assertThat(service.test(TENANT, null).warnings()).containsExactly("TRANSCRIPT_EVENT_MISSING");

        stored(VoicebotRegion.US, STORED_AGENT, STORED_KEY, null);
        assertThat(service.test(TENANT, null).warnings()).containsExactly("TRANSCRIPT_EVENT_MISSING");
    }

    @Test
    @DisplayName("wlasny limit przekroczony: wyjatek 429, bez zadania")
    void rateLimited() {
        stored(VoicebotRegion.US, STORED_AGENT, STORED_KEY, 5);
        when(limiter.tryAcquire(TENANT)).thenReturn(OptionalLong.of(42));

        assertThatThrownBy(() -> service.test(TENANT, null))
                .isInstanceOfSatisfying(VoicebotConnectionTestRateLimitedException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(42));
        verifyNoInteractions(probe);
    }

    @Test
    @DisplayName("tenant spoza kontekstu: odmowa")
    void tenantMismatch() {
        assertThatThrownBy(() -> service.test(UUID.randomUUID(), null)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(provider, probe, limiter);
    }

    @Test
    @DisplayName("toString zadania nie zawiera klucza")
    void requestToString() {
        assertThat(new VoicebotConnectionTestRequest("very-secret", "a", "US").toString())
                .doesNotContain("very-secret");
    }
}
