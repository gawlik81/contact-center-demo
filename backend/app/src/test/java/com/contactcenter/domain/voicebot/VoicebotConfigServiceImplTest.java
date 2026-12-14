package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("BE-321: VoicebotConfigServiceImpl (jednostkowo)")
class VoicebotConfigServiceImplTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID USER = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
    private static final String API_KEY = "sk_unit_test_KEY_0123456789abcdef";
    private static final String BASE = "https://cc.example.com";

    private TenantVoicebotConfigRepository repository;
    private TenantService tenantService;
    private AuditLogService auditLogService;
    private VoicebotConfigServiceImpl service;

    @BeforeEach
    void setUp() {
        repository = mock(TenantVoicebotConfigRepository.class);
        tenantService = mock(TenantService.class);
        auditLogService = mock(AuditLogService.class);
        service = newService(null);
        TenantContext.setTenantId(TENANT);
        TenantContext.setUserId(USER);
        when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(true);
        when(repository.save(any(TenantVoicebotConfig.class), any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private VoicebotConfigServiceImpl newService(Integer ceiling) {
        return newService(BASE + "/", ceiling, new MockEnvironment());
    }

    private VoicebotConfigServiceImpl newService(String baseUrl, Integer ceiling, MockEnvironment environment) {
        return new VoicebotConfigServiceImpl(repository, tenantService, auditLogService, JsonMappers.legacy(),
                baseUrl, ceiling, environment);
    }

    private static byte[] digest() {
        byte[] d = new byte[32];
        Arrays.fill(d, (byte) 7);
        return d;
    }

    /** A persisted-looking row: complete (agent, key, tool secret), no webhook secret, version 3. */
    private static TenantVoicebotConfig stored() {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);
        c.setAgentId("agent_1");
        c.setApiKey(API_KEY);
        c.setToolSecret(digest(), Instant.parse("2026-12-01T10:00:00Z"));
        ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(c, "version", 3L);
        return c;
    }

    private static VoicebotConfigRequest request(Boolean enabled, String region, String agentId, String apiKey,
                                                 Integer limit, Long version) {
        // an explicit choice, as the contract demands: a number, or unlimited=true when no number is given
        return new VoicebotConfigRequest(enabled, region, agentId, apiKey, limit, limit == null ? Boolean.TRUE : null, version);
    }

    private static VoicebotConfigRequest rawLimit(Integer limit, Boolean unlimited) {
        return new VoicebotConfigRequest(false, null, null, null, limit, unlimited, null);
    }

    private VoicebotConfigValidationException validationFailure(VoicebotConfigRequest request) {
        return (VoicebotConfigValidationException) catchThrowable(() -> service.save(TENANT, request));
    }

    private static Throwable catchThrowable(Runnable r) {
        try {
            r.run();
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    @Nested
    @DisplayName("GET")
    class Get {

        @Test
        @DisplayName("brak wiersza: stan pusty z adresami dla tenanta, region US, bez wersji")
        void emptyState() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

            VoicebotConfigResponse r = service.get(TENANT);

            assertThat(r.configured()).isFalse();
            assertThat(r.status()).isEqualTo("NOT_CONFIGURED");
            assertThat(r.region()).isEqualTo("US");
            assertThat(r.version()).isNull();
            assertThat(r.aiAgentsAllowed()).isTrue();
            assertThat(r.apiKeyConfigured()).isFalse();
            assertThat(r.apiKeyMasked()).isNull();
            assertThat(r.toolEscalateUrl()).isEqualTo(BASE + "/api/webhooks/elevenlabs/tools/" + TENANT + "/escalate");
            assertThat(r.toolSaveDataUrl()).isEqualTo(BASE + "/api/webhooks/elevenlabs/tools/" + TENANT + "/save-data");
            assertThat(r.postCallUrl()).isEqualTo(BASE + "/api/webhooks/elevenlabs/post-call/" + TENANT);
            assertThat(r.toolSecretHeaderName()).isEqualTo("X-CC-Tool-Secret");
            assertThat(r.sessionTokenVariable()).isEqualTo("cc_session_token");
        }

        @Test
        @DisplayName("stan pusty bez uprawnienia: ostrzeżenie AI_AGENTS_NOT_ALLOWED")
        void emptyStateNotAllowed() {
            when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(false);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

            VoicebotConfigResponse r = service.get(TENANT);

            assertThat(r.aiAgentsAllowed()).isFalse();
            assertThat(r.warnings()).containsExactly("AI_AGENTS_NOT_ALLOWED");
        }

        @Test
        @DisplayName("odpowiedź: maska klucza (ostatnie 4 znaki), flagi sekretów, ostrzeżenie o braku sekretu webhooka")
        void maskedAndFlags() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));

            VoicebotConfigResponse r = service.get(TENANT);

            assertThat(r.configured()).isTrue();
            assertThat(r.apiKeyConfigured()).isTrue();
            assertThat(r.apiKeyMasked()).isEqualTo("●●●●●●●●...cdef").doesNotContain("unit_test");
            assertThat(r.toolSecretConfigured()).isTrue();
            assertThat(r.toolSecretRotatedAt()).isEqualTo(Instant.parse("2026-12-01T10:00:00Z"));
            assertThat(r.webhookSecretConfigured()).isFalse();
            assertThat(r.warnings()).containsExactly("WEBHOOK_SECRET_MISSING");
            assertThat(r.status()).isEqualTo("DISABLED");
            assertThat(r.version()).isEqualTo(3L);
        }

        @Test
        @DisplayName("krótki klucz jest maskowany w całości")
        void shortKeyFullyMasked() {
            assertThat(VoicebotConfigServiceImpl.mask("short_key_12")).isEqualTo("●●●●●●●●").doesNotContain("12");
            assertThat(VoicebotConfigServiceImpl.mask("k".repeat(31) )).isEqualTo("●●●●●●●●");
            assertThat(VoicebotConfigServiceImpl.mask("k".repeat(31) + "z")).isEqualTo("●●●●●●●●...kkkz");
            assertThat(VoicebotConfigServiceImpl.mask(null)).isNull();
        }

        @Test
        @DisplayName("status: ACTIVE, NOT_ALLOWED (włączony bez uprawnienia), INCOMPLETE")
        void statuses() {
            TenantVoicebotConfig active = stored();
            active.setEnabled(true);
            active.setWebhookSecret("whsec_x");
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(active));
            VoicebotConfigResponse r = service.get(TENANT);
            assertThat(r.status()).isEqualTo("ACTIVE");
            assertThat(r.warnings()).isEmpty();
            assertThat(r.webhookSecretConfigured()).isTrue();

            when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(false);
            r = service.get(TENANT);
            assertThat(r.status()).isEqualTo("NOT_ALLOWED");
            assertThat(r.warnings()).contains("AI_AGENTS_NOT_ALLOWED");

            TenantVoicebotConfig incomplete = TenantVoicebotConfig.newFor(TENANT);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(incomplete));
            r = service.get(TENANT);
            assertThat(r.status()).isEqualTo("INCOMPLETE");
            assertThat(r.warnings()).contains("AGENT_ID_MISSING", "API_KEY_MISSING", "TOOL_SECRET_MISSING");
        }

        @Test
        @DisplayName("limit 0 = BOT_PAUSED i nie jest mylony z brakiem limitu; effective = min(limit, sufit)")
        void limitSemantics() {
            TenantVoicebotConfig paused = stored();
            paused.setMaxConcurrentCalls(0);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(paused));
            VoicebotConfigResponse r = service.get(TENANT);
            assertThat(r.maxConcurrentCalls()).isZero();
            assertThat(r.effectiveMaxConcurrentCalls()).isZero();
            assertThat(r.warnings()).contains("BOT_PAUSED");

            VoicebotConfigServiceImpl withCeiling = newService(5);
            TenantVoicebotConfig noLimit = stored();
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(noLimit));
            assertThat(withCeiling.get(TENANT).maxConcurrentCalls()).isNull();
            assertThat(withCeiling.get(TENANT).effectiveMaxConcurrentCalls()).isEqualTo(5);

            noLimit.setMaxConcurrentCalls(3);
            assertThat(withCeiling.get(TENANT).effectiveMaxConcurrentCalls()).isEqualTo(3);
            noLimit.setMaxConcurrentCalls(50);
            assertThat(withCeiling.get(TENANT).effectiveMaxConcurrentCalls()).isEqualTo(5);
        }

        @Test
        @DisplayName("id innego tenanta niż kontekst: CrossTenantAccessException, repozytorium nietknięte")
        void otherTenantRejected() {
            UUID other = UUID.randomUUID();
            assertThatThrownBy(() -> service.get(other)).isInstanceOf(CrossTenantAccessException.class);
            assertThatThrownBy(() -> service.save(other, request(false, null, null, null, null, null)))
                    .isInstanceOf(CrossTenantAccessException.class);
            assertThatThrownBy(() -> service.delete(other, 1L)).isInstanceOf(CrossTenantAccessException.class);
            verify(repository, never()).findByTenantId(any());
        }
    }

    @Nested
    @DisplayName("PUT - walidacja")
    class Validation {

        @Test
        @DisplayName("region spoza listy -> 400 (pole region), nic nie zapisano")
        void invalidRegion() {
            assertThat(validationFailure(request(false, "MARS", null, null, null, null)).getErrors())
                    .containsOnlyKeys("region");
            assertThat(validationFailure(request(false, "https://evil.example", null, null, null, null)).getErrors())
                    .containsOnlyKeys("region");
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        }

        @Test
        @DisplayName("region: małe litery akceptowane, wszystkie 4 wartości działają")
        void regionAccepted() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            for (String region : new String[]{"US", "eu", " IN ", "SG"}) {
                VoicebotConfigResponse r = service.save(TENANT, request(false, region, null, null, null, null));
                assertThat(r.region()).isEqualTo(region.trim().toUpperCase());
            }
        }

        @Test
        @DisplayName("maxConcurrentCalls: -1 i 1001 -> 400; 0, 1000 i null przechodzą bez zmiany wartości")
        void limitRange() {
            assertThat(validationFailure(request(false, null, null, null, -1, null)).getErrors())
                    .containsOnlyKeys("maxConcurrentCalls");
            assertThat(validationFailure(request(false, null, null, null, 1001, null)).getErrors())
                    .containsOnlyKeys("maxConcurrentCalls");

            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            assertThat(service.save(TENANT, request(false, null, null, null, 0, null)).maxConcurrentCalls()).isZero();
            assertThat(service.save(TENANT, request(false, null, null, null, 1000, null)).maxConcurrentCalls())
                    .isEqualTo(1000);
            VoicebotConfigResponse unlimited = service.save(TENANT, request(false, null, null, null, null, null));
            assertThat(unlimited.maxConcurrentCalls()).isNull();
            assertThat(unlimited.unlimited()).isTrue();
        }

        @Test
        @DisplayName("M1: limit to jawny wybór - brak obu pól, oba naraz lub unlimited=false bez liczby -> 400 (errors.maxConcurrentCalls); nic nie zapisano")
        void limitMustBeExplicit() {
            for (VoicebotConfigRequest bad : new VoicebotConfigRequest[]{
                    rawLimit(null, null), rawLimit(null, false), rawLimit(5, true), rawLimit(0, true)}) {
                assertThat(validationFailure(bad).getErrors()).containsOnlyKeys("maxConcurrentCalls");
            }
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());

            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            assertThat(service.save(TENANT, rawLimit(0, false)).maxConcurrentCalls()).isZero();
            assertThat(service.save(TENANT, rawLimit(0, null)).unlimited()).isFalse();
            assertThat(service.save(TENANT, rawLimit(null, true)).unlimited()).isTrue();
        }

        @Test
        @DisplayName("odesłana maska klucza w apiKey -> 400 (nie zastępuje klucza), komunikat bez echa")
        void maskedValueSentBackIsRejected() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));
            String masked = service.get(TENANT).apiKeyMasked();

            VoicebotConfigValidationException e = validationFailure(request(false, null, "agent_1", masked, 1, 3L));

            assertThat(e.getErrors()).containsOnlyKeys("apiKey");
            assertThat(e.getErrors().values()).noneMatch(v -> v.contains("cdef"));
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        }

        @Test
        @DisplayName("agentId: spacja w środku, znak sterujący, za długi -> 400; puste = wyczyszczone")
        void agentId() {
            assertThat(validationFailure(request(false, null, "agent 1", null, null, null)).getErrors())
                    .containsOnlyKeys("agentId");
            assertThat(validationFailure(request(false, null, "agent\u0001x", null, null, null)).getErrors())
                    .containsOnlyKeys("agentId");
            assertThat(validationFailure(request(false, null, "a".repeat(101), null, null, null)).getErrors())
                    .containsOnlyKeys("agentId");

            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            assertThat(service.save(TENANT, request(false, null, "   ", null, null, null)).agentId()).isNull();
            assertThat(service.save(TENANT, request(false, null, "  agent_ok  ", null, null, null)).agentId())
                    .isEqualTo("agent_ok");
        }

        @ParameterizedTest
        @ValueSource(strings = {"https://elevenlabs.io/app/agents/agent_1", "agent.1", "a/b", "a?x=1", "..", "agentą"})
        @DisplayName("agentId spoza [A-Za-z0-9_-] -> 400 errors.agentId, nic nie zapisane")
        void agentIdOutsideAllowList(String agentId) {
            VoicebotConfigValidationException e = validationFailure(request(false, null, agentId, null, 1, null));

            assertThat(e.getErrors()).containsOnlyKeys("agentId");
            assertThat(e.getErrors().get("agentId")).contains("'_' i '-'");
            verify(repository, never()).save(any(), any());
        }

        @Test
        @DisplayName("apiKey: biały -> 400 PRZED szyfrowaniem; znaki spoza nagłówka HTTP -> 400; komunikat nie echo klucza")
        void apiKey() {
            assertThat(validationFailure(request(false, null, null, "   ", null, null)).getErrors())
                    .containsOnlyKeys("apiKey");
            VoicebotConfigValidationException bad =
                    validationFailure(request(false, null, null, "sk key with spaces", null, null));
            assertThat(bad.getErrors()).containsOnlyKeys("apiKey");
            assertThat(bad.getMessage()).doesNotContain("sk key");
            assertThat(bad.getErrors().values()).noneMatch(v -> v.contains("sk key"));
            assertThat(validationFailure(request(false, null, null, "klucz-z-polskim-ą", null, null)).getErrors())
                    .containsOnlyKeys("apiKey");
            assertThat(validationFailure(request(false, null, null, "k".repeat(513), null, null)).getErrors())
                    .containsOnlyKeys("apiKey");
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        }

        @Test
        @DisplayName("brak enabled -> 400; wiele błędów naraz w jednej odpowiedzi")
        void enabledRequiredAndManyErrors() {
            assertThat(validationFailure(request(null, "XX", "a b", null, -5, null)).getErrors())
                    .containsOnlyKeys("enabled", "region", "agentId", "maxConcurrentCalls");
        }
    }

    @Nested
    @DisplayName("PUT - zapis")
    class Save {

        @Test
        @DisplayName("nowa konfiguracja: wersja null, region domyślnie US, updatedBy z kontekstu, klucz przycięty")
        void create() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

            VoicebotConfigResponse r = service.save(TENANT,
                    request(false, null, "agent_1", "  " + API_KEY + "\n", 7, null));

            ArgumentCaptor<TenantVoicebotConfig> saved = ArgumentCaptor.forClass(TenantVoicebotConfig.class);
            verify(repository).save(saved.capture(), eq(null));
            assertThat(saved.getValue().getApiKey()).isEqualTo(API_KEY);
            assertThat(saved.getValue().getRegion()).isEqualTo(VoicebotRegion.US);
            assertThat(saved.getValue().getUpdatedBy()).isEqualTo(USER);
            assertThat(saved.getValue().getMaxConcurrentCalls()).isEqualTo(7);
            assertThat(r.apiKeyConfigured()).isTrue();
        }

        @Test
        @DisplayName("PUT bez apiKey (null i pusty ciąg) zachowuje klucz; nowa wartość go zastępuje")
        void apiKeyKeptOrReplaced() {
            TenantVoicebotConfig row = stored();
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            service.save(TENANT, request(false, null, "agent_1", null, null, 3L));
            assertThat(row.getApiKey()).isEqualTo(API_KEY);
            service.save(TENANT, request(false, null, "agent_1", "", null, 3L));
            assertThat(row.getApiKey()).isEqualTo(API_KEY);
            service.save(TENANT, request(false, null, "agent_1", "sk_new_KEY_0123456789", null, 3L));
            assertThat(row.getApiKey()).isEqualTo("sk_new_KEY_0123456789");
        }

        @Test
        @DisplayName("zapisane wczesniej agentId spoza listy, odeslane bez zmian, nie blokuje zapisu; nowe zle -> 400")
        void legacyStoredAgentIdDoesNotBlockSave() {
            TenantVoicebotConfig row = stored();
            row.setAgentId("agent.old");
            row.setEnabled(true);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            service.save(TENANT, request(false, null, "agent.old", null, 4, 3L));
            assertThat(row.isEnabled()).isFalse();
            assertThat(row.getAgentId()).isEqualTo("agent.old");

            assertThat(validationFailure(request(false, null, "agent.new", null, 4, 3L)).getErrors())
                    .containsOnlyKeys("agentId");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("zmiana regionu bez nowego klucza -> 400 errors.apiKey, nic nie zapisane ani zmienione")
        void regionChangeRequiresANewKey(String apiKey) {
            TenantVoicebotConfig row = stored();
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            VoicebotConfigValidationException e =
                    validationFailure(request(false, "EU", "agent_1", apiKey, 4, 3L));

            assertThat(e.getErrors()).containsOnlyKeys("apiKey");
            assertThat(row.getRegion()).isEqualTo(VoicebotRegion.US);
            assertThat(row.getApiKey()).isEqualTo(API_KEY);
            verify(repository, never()).save(any(), any());
        }

        @Test
        @DisplayName("nieaktualna wersja i inny region bez klucza -> 409 VERSION_CONFLICT, nie 400")
        void staleVersionBeatsTheRegionRule() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));

            assertThatThrownBy(() -> service.save(TENANT, request(false, "EU", "agent_1", null, 4, 2L)))
                    .isInstanceOfSatisfying(VoicebotConfigConflictException.class, e -> assertThat(e.getCode())
                            .isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));
            verify(repository, never()).save(any(), any());
        }

        @Test
        @DisplayName("zmiana regionu z kluczem, ten sam region bez klucza i region bez zapisanego klucza przechodza")
        void regionChangeAllowedCases() {
            TenantVoicebotConfig row = stored();
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            service.save(TENANT, request(false, "us", "agent_1", null, 4, 3L));
            service.save(TENANT, request(false, "EU", "agent_1", "sk_eu_KEY_0123456789", 4, 3L));
            assertThat(row.getRegion()).isEqualTo(VoicebotRegion.EU);
            assertThat(row.getApiKey()).isEqualTo("sk_eu_KEY_0123456789");

            row.setApiKey(null);
            service.save(TENANT, request(false, "IN", "agent_1", null, 4, 3L));
            assertThat(row.getRegion()).isEqualTo(VoicebotRegion.IN);
        }

        @Test
        @DisplayName("region pominięty przy aktualizacji = bez zmiany")
        void regionKept() {
            TenantVoicebotConfig row = stored();
            row.setRegion(VoicebotRegion.EU);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            VoicebotConfigResponse r = service.save(TENANT, request(false, null, "agent_1", null, null, 3L));

            assertThat(r.region()).isEqualTo("EU");
        }

        @Test
        @DisplayName("nieaktualna wersja z żądania -> 409 VERSION_CONFLICT, zapis nie następuje")
        void staleVersion() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));

            assertThatThrownBy(() -> service.save(TENANT, request(false, null, "agent_1", null, null, 2L)))
                    .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));
            assertThatThrownBy(() -> service.save(TENANT, request(false, null, "agent_1", null, null, null)))
                    .isInstanceOf(VoicebotConfigConflictException.class);
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        }

        @Test
        @DisplayName("wersja podana dla nieistniejącego wiersza -> 409")
        void versionForMissingRow() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.save(TENANT, request(false, null, null, null, null, 0L)))
                    .isInstanceOf(VoicebotConfigConflictException.class);
        }

        @Test
        @DisplayName("równoległy zapis (OptimisticLockingFailure z repozytorium) -> 409 VERSION_CONFLICT")
        void parallelWriteLosesRace() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));
            when(repository.save(any(TenantVoicebotConfig.class), anyLong()))
                    .thenThrow(new ObjectOptimisticLockingFailureException(TenantVoicebotConfig.class, "x"));

            assertThatThrownBy(() -> service.save(TENANT, request(false, null, "agent_1", null, 7, 3L)))
                    .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));
            verify(auditLogService, never()).publishAuditEvent(any());
        }

        @Test
        @DisplayName("równoległe pierwsze utworzenie (unique tenant_id) -> 409 VERSION_CONFLICT; inne naruszenia przechodzą dalej")
        void parallelFirstCreate() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            when(repository.save(any(TenantVoicebotConfig.class), any()))
                    .thenThrow(new DataIntegrityViolationException("uq_tenant_voicebot_config"));

            assertThatThrownBy(() -> service.save(TENANT, request(false, null, null, null, null, null)))
                    .isInstanceOf(VoicebotConfigConflictException.class);

            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));
            assertThatThrownBy(() -> service.save(TENANT, request(false, null, "agent_1", null, 9, 3L)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        @DisplayName("L2: inne naruszenie ograniczenia przy tworzeniu (np. chk_tvc_*) NIE jest VERSION_CONFLICT")
        void otherViolationOnCreateIsNotAVersionConflict() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            when(repository.save(any(TenantVoicebotConfig.class), any()))
                    .thenThrow(new DataIntegrityViolationException("violates check constraint \"chk_tvc_region\""));

            assertThatThrownBy(() -> service.save(TENANT, request(false, null, null, null, null, null)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        @DisplayName("L1: PUT bez żadnej zmiany: brak zapisu, audytu i zdarzenia, zwraca bieżący stan (wersja bez zmian)")
        void noOpSave() {
            TenantVoicebotConfig row = stored();
            row.setMaxConcurrentCalls(4);
            row.setUpdatedBy(UUID.randomUUID()); // somebody else saved it last: still no write
            UUID lastWriter = row.getUpdatedBy();
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            VoicebotConfigResponse r = service.save(TENANT, request(false, null, "agent_1", null, 4, 3L));

            assertThat(r.version()).isEqualTo(3L);
            assertThat(r.updatedBy()).isEqualTo(lastWriter);
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
            verify(auditLogService, never()).publishAuditEvent(any());
        }

        @Test
        @DisplayName("L1: ten sam klucz wysłany ponownie też jest no-op; nowy klucz już nie")
        void sameKeyIsNoOpNewKeyIsNot() {
            TenantVoicebotConfig row = stored();
            row.setMaxConcurrentCalls(4);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            service.save(TENANT, request(false, null, "agent_1", API_KEY, 4, 3L));
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());

            service.save(TENANT, request(false, null, "agent_1", "sk_other_KEY_0123456789", 4, 3L));
            verify(repository).save(any(TenantVoicebotConfig.class), eq(3L));
        }

        @Test
        @DisplayName("enabled=true bez uprawnienia platformy -> 409 AI_AGENTS_NOT_ALLOWED, zapis nie następuje")
        void enableWithoutPermission() {
            when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(false);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));

            assertThatThrownBy(() -> service.save(TENANT, request(true, null, "agent_1", null, null, 3L)))
                    .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.AI_AGENTS_NOT_ALLOWED));
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        }

        @Test
        @DisplayName("enabled=false bez uprawnienia platformy jest dozwolone (wyłączenie zawsze działa)")
        void disableWithoutPermission() {
            when(tenantService.isAiAgentsEnabled(TENANT)).thenReturn(false);
            TenantVoicebotConfig row = stored();
            row.setEnabled(true);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            VoicebotConfigResponse r = service.save(TENANT, request(false, null, "agent_1", null, null, 3L));

            assertThat(r.enabled()).isFalse();
        }

        @Test
        @DisplayName("enabled=true bez agenta / klucza / tool secret -> 409 CONFIGURATION_INCOMPLETE z listą braków")
        void enableIncomplete() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.save(TENANT, request(true, null, null, null, null, null)))
                    .isInstanceOfSatisfying(VoicebotConfigConflictException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.CONFIGURATION_INCOMPLETE);
                        assertThat(e.getMessage()).contains("agentId", "apiKey", "toolSecret");
                    });
            verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        }

        @Test
        @DisplayName("enabled=true przy pełnej konfiguracji i uprawnieniu zapisuje")
        void enableComplete() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));

            VoicebotConfigResponse r = service.save(TENANT, request(true, "US", "agent_1", null, 2, 3L));

            assertThat(r.enabled()).isTrue();
            assertThat(r.status()).isEqualTo("ACTIVE");
            verify(repository).save(any(TenantVoicebotConfig.class), eq(3L));
        }

        @Test
        @DisplayName("wyczyszczenie agentId przy enabled=true -> 409 CONFIGURATION_INCOMPLETE")
        void clearingAgentWhileEnabled() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));

            assertThatThrownBy(() -> service.save(TENANT, request(true, null, "", null, null, 3L)))
                    .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.CONFIGURATION_INCOMPLETE));
        }
    }

    @Nested
    @DisplayName("Audyt i usuwanie")
    class AuditAndDelete {

        @Test
        @DisplayName("audyt zapisu: flagi i nazwa zmienionego sekretu, bez klucza i jego maski")
        void auditWithoutSecrets() {
            TenantVoicebotConfig row = stored();
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));

            service.save(TENANT, request(false, null, "agent_1", "sk_rotated_KEY_ZZZZ_9999", 5, 3L));

            ArgumentCaptor<AuditLogEvent> event = ArgumentCaptor.forClass(AuditLogEvent.class);
            verify(auditLogService).publishAuditEvent(event.capture());
            AuditLogEvent e = event.getValue();
            assertThat(e.action()).isEqualTo("VOICEBOT_CONFIG_UPDATED");
            assertThat(e.entityType()).isEqualTo("VOICEBOT_CONFIG");
            assertThat(e.entityId()).isEqualTo(row.getId());
            assertThat(e.tenantId()).isEqualTo(TENANT);
            assertThat(e.userId()).isEqualTo(USER);
            assertThat(e.newValue()).contains("\"changedSecrets\":[\"apiKey\"]", "\"apiKeyConfigured\":true",
                    "\"webhookSecretConfigured\":false", "\"maxConcurrentCalls\":5");
            String all = e.oldValue() + e.newValue();
            assertThat(all).doesNotContain("sk_rotated", "sk_unit_test", "9999", "cdef", "●");
        }

        @Test
        @DisplayName("zapis bez zmiany klucza: brak changedSecrets; nowa konfiguracja = VOICEBOT_CONFIG_CREATED bez oldValue")
        void auditCreateAndNoSecretChange() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            service.save(TENANT, request(false, null, "agent_1", API_KEY, null, null));

            ArgumentCaptor<AuditLogEvent> event = ArgumentCaptor.forClass(AuditLogEvent.class);
            verify(auditLogService).publishAuditEvent(event.capture());
            assertThat(event.getValue().action()).isEqualTo("VOICEBOT_CONFIG_CREATED");
            assertThat(event.getValue().oldValue()).isNull();
            assertThat(event.getValue().newValue()).doesNotContain(API_KEY);
        }

        @Test
        @DisplayName("błąd publikacji audytu nie przerywa zapisu")
        void auditFailureDoesNotBreakSave() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            org.mockito.Mockito.doThrow(new IllegalStateException("rabbit down")).when(auditLogService)
                    .publishAuditEvent(any());

            VoicebotConfigResponse r = service.save(TENANT, request(false, null, null, null, null, null));

            assertThat(r.configured()).isTrue();
        }

        @Test
        @DisplayName("DELETE: usuwa i audytuje; brak wiersza = false bez audytu (idempotentnie)")
        void delete() {
            TenantVoicebotConfig row = stored();
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(row));
            when(repository.deleteByTenantId(TENANT, 3L)).thenReturn(true);

            assertThat(service.delete(TENANT, 3L)).isTrue();

            ArgumentCaptor<AuditLogEvent> event = ArgumentCaptor.forClass(AuditLogEvent.class);
            verify(auditLogService).publishAuditEvent(event.capture());
            assertThat(event.getValue().action()).isEqualTo("VOICEBOT_CONFIG_DELETED");
            assertThat(event.getValue().newValue()).isNull();
            assertThat(event.getValue().oldValue()).doesNotContain(API_KEY);

            org.mockito.Mockito.clearInvocations(auditLogService);
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            assertThat(service.delete(TENANT, 3L)).isFalse();
            verify(auditLogService, never()).publishAuditEvent(any());
        }

        @Test
        @DisplayName("M2: DELETE bez wersji -> 400 (errors.version); nieaktualna -> 409 VERSION_CONFLICT; nic nie usunięto")
        void deleteRequiresCurrentVersion() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));

            assertThat(catchThrowable(() -> service.delete(TENANT, null)))
                    .isInstanceOfSatisfying(VoicebotConfigValidationException.class,
                            e -> assertThat(e.getErrors()).containsOnlyKeys("version"));
            assertThat(catchThrowable(() -> service.delete(TENANT, 2L)))
                    .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));
            verify(repository, never()).deleteByTenantId(any(), anyLong());
            verify(auditLogService, never()).publishAuditEvent(any());
        }

        @Test
        @DisplayName("M2: zapis między odczytem a DELETE (zabezpieczenie wersją w poleceniu) -> 409, bez audytu")
        void deleteLosingTheRaceIsAConflict() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored()));
            when(repository.deleteByTenantId(TENANT, 3L)).thenReturn(false);

            assertThat(catchThrowable(() -> service.delete(TENANT, 3L))).isInstanceOf(VoicebotConfigConflictException.class);
            verify(auditLogService, never()).publishAuditEvent(any());
        }

        @Test
        @DisplayName("L3: pusty adres bazowy w dowolnym profilu -> BASE_URL_NOT_CONFIGURED i brak adresów")
        void blankBaseUrlIsWithheld() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

            for (MockEnvironment environment : new MockEnvironment[] {new MockEnvironment(), prodEnvironment()}) {
                assertWithheld(newService("  ", null, environment).get(TENANT));
            }
        }

        @Test
        @DisplayName("L3: niewypełniona wartość z szablonu (PLACEHOLDER) jest ukryta w każdym profilu, także jawnie ustawiona")
        void templatePlaceholderIsWithheld() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            String template = "https://PLACEHOLDER_UZUPELNIJ_PO_STARCIE_NGROK";

            for (MockEnvironment environment : new MockEnvironment[] {
                    new MockEnvironment(), prodEnvironment().withProperty("APP_BASE_URL", template)}) {
                assertWithheld(newService(template, null, environment).get(TENANT));
            }
        }

        @Test
        @DisplayName("L3: prod bez APP_BASE_URL -> wbudowany adres z application.yml jest ukryty")
        void builtInDefaultIsWithheldInProd() throws IOException {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            MockEnvironment prod = withApplicationYml(prodEnvironment());

            String resolved = prod.getProperty("app.base-url");
            // guards the constant against a change of the default in application.yml
            assertThat(resolved).isEqualTo(VoicebotConfigServiceImpl.BUILT_IN_DEFAULT_BASE_URL);
            assertWithheld(newService(resolved, null, prod).get(TENANT));
            assertWithheld(newService(resolved + "/", null, prod).get(TENANT));
        }

        @Test
        @DisplayName("L3: jawne APP_BASE_URL w prod jest pokazywane - także ngrok i adres równy wbudowanemu (demo)")
        void explicitAddressIsShownInProd() throws IOException {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

            for (String url : new String[] {"https://x-y.ngrok-free.dev", BASE,
                    VoicebotConfigServiceImpl.BUILT_IN_DEFAULT_BASE_URL}) {
                MockEnvironment prod = withApplicationYml(prodEnvironment().withProperty("APP_BASE_URL", url));
                assertShown(newService(prod.getProperty("app.base-url"), null, prod).get(TENANT), url);
            }
            // configured by other means than APP_BASE_URL: anything but the built-in default counts as explicit
            assertShown(newService(BASE, null, prodEnvironment()).get(TENANT), BASE);
        }

        @Test
        @DisplayName("L3: poza prod wbudowany adres nadal działa")
        void builtInDefaultIsShownOutsideProd() {
            when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
            String url = VoicebotConfigServiceImpl.BUILT_IN_DEFAULT_BASE_URL;

            assertShown(newService(url, null, new MockEnvironment()).get(TENANT), url);
        }

        private MockEnvironment prodEnvironment() {
            MockEnvironment prod = new MockEnvironment();
            prod.setActiveProfiles("prod");
            return prod;
        }

        /** Adds application.yml below the already set properties (hermetic: no system environment). */
        private MockEnvironment withApplicationYml(MockEnvironment environment) throws IOException {
            new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                    .forEach(environment.getPropertySources()::addLast);
            return environment;
        }

        private void assertWithheld(VoicebotConfigResponse response) {
            assertThat(response.warnings()).contains("BASE_URL_NOT_CONFIGURED");
            assertThat(response.toolEscalateUrl()).isNull();
            assertThat(response.toolSaveDataUrl()).isNull();
            assertThat(response.postCallUrl()).isNull();
        }

        private void assertShown(VoicebotConfigResponse response, String baseUrl) {
            assertThat(response.warnings()).doesNotContain("BASE_URL_NOT_CONFIGURED");
            assertThat(response.toolEscalateUrl()).startsWith(baseUrl + "/api/");
            assertThat(response.postCallUrl()).startsWith(baseUrl + "/api/");
        }
    }
}
