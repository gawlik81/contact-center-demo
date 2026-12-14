package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.ToolSecretRotationResponse;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("BE-322: VoicebotSecretServiceImpl (jednostkowo)")
class VoicebotSecretServiceImplTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID USER = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
    private static final Instant T0 = Instant.parse("2026-12-10T10:00:00Z");
    private static final String WEBHOOK = "wsec_unit_PLAINTEXT_webhook_secret_123";

    private TenantVoicebotConfigRepository repository;
    private VoicebotConfigService configService;
    private VoicebotToolSecretRotationLimiter limiter;
    private AuditLogService auditLogService;
    private MutableClock clock;
    private VoicebotSecretServiceImpl service;
    private VoicebotConfigResponse stateResponse;

    @BeforeEach
    void setUp() {
        repository = mock(TenantVoicebotConfigRepository.class);
        configService = mock(VoicebotConfigService.class);
        limiter = mock(VoicebotToolSecretRotationLimiter.class);
        auditLogService = mock(AuditLogService.class);
        clock = new MutableClock(T0);
        service = new VoicebotSecretServiceImpl(repository, configService, limiter, auditLogService,
                JsonMappers.legacy(), Duration.ofHours(24), clock);
        stateResponse = mock(VoicebotConfigResponse.class);
        TenantContext.setTenantId(TENANT);
        TenantContext.setUserId(USER);
        when(repository.save(any(TenantVoicebotConfig.class), any())).thenAnswer(inv -> {
            TenantVoicebotConfig c = inv.getArgument(0);
            // emulate the persistence layer: new rows get id + version 0, existing ones a bumped version
            if (c.getId() == null) {
                ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
                ReflectionTestUtils.setField(c, "version", 0L);
            } else {
                ReflectionTestUtils.setField(c, "version", c.getVersion() + 1);
            }
            return c;
        });
        when(configService.get(TENANT)).thenReturn(stateResponse);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static byte[] digest(int fill) {
        byte[] d = new byte[32];
        Arrays.fill(d, (byte) fill);
        return d;
    }

    private static TenantVoicebotConfig stored(long version) {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);
        c.setAgentId("agent_1");
        c.setApiKey("sk_unit_api_key_0123456789abcdef");
        c.setToolSecret(digest(7), T0.minus(Duration.ofDays(2)));
        ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(c, "version", version);
        return c;
    }

    private AuditLogEvent publishedAudit() {
        ArgumentCaptor<AuditLogEvent> captor = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService).publishAuditEvent(captor.capture());
        return captor.getValue();
    }

    // ----------------------------------------------------------------------------------------- rotation

    @Test
    @DisplayName("rotacja pierwszego sekretu (brak konfiguracji): tworzy wiersz, zwraca sekret raz, zapisuje tylko skrót, brak okna")
    void firstRotationCreatesRow() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

        ToolSecretRotationResponse r = service.rotateToolSecret(TENANT, null);

        assertThat(r.toolSecret()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(r.toolSecretHeaderName()).isEqualTo("X-CC-Tool-Secret");
        assertThat(r.toolSecretRotatedAt()).isEqualTo(T0);
        assertThat(r.previousToolSecretValidUntil()).isNull();
        assertThat(r.version()).isZero();
        ArgumentCaptor<TenantVoicebotConfig> saved = ArgumentCaptor.forClass(TenantVoicebotConfig.class);
        verify(repository).save(saved.capture(), eq(null));
        assertThat(saved.getValue().getToolSecretSha256()).isEqualTo(VoicebotToolSecrets.sha256(r.toolSecret()));
        assertThat(saved.getValue().getToolSecretPreviousSha256()).isNull();
        assertThat(saved.getValue().isEnabled()).isFalse();
        assertThat(saved.getValue().getUpdatedBy()).isEqualTo(USER);
    }

    @Test
    @DisplayName("rotacja: poprzedni skrót = dotychczasowy, ważny do teraz + 24 h; nowy sekret różny od poprzedniego")
    void rotationKeepsPreviousForWindow() {
        TenantVoicebotConfig config = stored(3L);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));

        ToolSecretRotationResponse r = service.rotateToolSecret(TENANT, 3L);

        assertThat(r.previousToolSecretValidUntil()).isEqualTo(T0.plus(Duration.ofHours(24)));
        assertThat(r.version()).isEqualTo(4L);
        assertThat(config.getToolSecretPreviousSha256()).isEqualTo(digest(7));
        assertThat(config.getToolSecretPreviousExpiresAt()).isEqualTo(T0.plus(Duration.ofHours(24)));
        assertThat(config.getToolSecretSha256()).isEqualTo(VoicebotToolSecrets.sha256(r.toolSecret()));
        assertThat(config.getToolSecretRotatedAt()).isEqualTo(T0);
        verify(limiter).checkAndIncrement(TENANT);
    }

    @Test
    @DisplayName("druga rotacja w oknie nadpisuje 'poprzedni' (nie przedłuża dwóch starych)")
    void secondRotationInsideWindowOverwritesPrevious() {
        TenantVoicebotConfig config = stored(0L);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));

        ToolSecretRotationResponse first = service.rotateToolSecret(TENANT, 0L);
        clock.advance(Duration.ofHours(1));
        ToolSecretRotationResponse second = service.rotateToolSecret(TENANT, 1L);

        assertThat(config.getToolSecretPreviousSha256()).isEqualTo(VoicebotToolSecrets.sha256(first.toolSecret()));
        assertThat(config.getToolSecretPreviousExpiresAt()).isEqualTo(T0.plus(Duration.ofHours(25)));
        assertThat(config.getToolSecretSha256()).isEqualTo(VoicebotToolSecrets.sha256(second.toolSecret()));
        // the very first (digest(7)) secret is no longer accepted anywhere
        assertThat(Arrays.equals(config.getToolSecretPreviousSha256(), digest(7))).isFalse();
    }

    @Test
    @DisplayName("audyt rotacji: akcja VOICEBOT_TOOL_SECRET_ROTATED po commit, bez sekretu i skrótu; zmieniony sekret tylko z nazwy")
    void rotationAuditHasNoValues() {
        TenantVoicebotConfig config = stored(3L);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));

        ToolSecretRotationResponse r = service.rotateToolSecret(TENANT, 3L);

        AuditLogEvent audit = publishedAudit();
        assertThat(audit.action()).isEqualTo("VOICEBOT_TOOL_SECRET_ROTATED");
        assertThat(audit.entityType()).isEqualTo("VOICEBOT_CONFIG");
        assertThat(audit.tenantId()).isEqualTo(TENANT);
        assertThat(audit.userId()).isEqualTo(USER);
        String all = audit.oldValue() + audit.newValue();
        String digestHex = java.util.HexFormat.of().formatHex(VoicebotToolSecrets.sha256(r.toolSecret()));
        assertThat(all).doesNotContain(r.toolSecret(), digestHex, java.util.Base64.getEncoder().encodeToString(digest(7)));
        assertThat(audit.newValue()).contains("\"changedSecrets\":[\"toolSecret\"]", "\"toolSecretConfigured\":true",
                "\"previousToolSecretPresent\":true");
    }

    @Test
    @DisplayName("limit rotacji (429) rzucany PRZED jakimkolwiek odczytem bazy i zapisem")
    void rateLimitBeforeAnyDatabaseWork() {
        doThrow(new VoicebotSecretRateLimitedException(120)).when(limiter).checkAndIncrement(TENANT);

        assertThatThrownBy(() -> service.rotateToolSecret(TENANT, 3L))
                .isInstanceOfSatisfying(VoicebotSecretRateLimitedException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isEqualTo(120));

        verifyNoInteractions(repository, auditLogService);
    }

    @Test
    @DisplayName("istniejąca konfiguracja bez version -> 400 errors.version; stara wersja -> 409 VERSION_CONFLICT; nic nie zapisano")
    void versionRules() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored(3L)));

        assertThatThrownBy(() -> service.rotateToolSecret(TENANT, null))
                .isInstanceOfSatisfying(VoicebotConfigValidationException.class,
                        e -> assertThat(e.getErrors()).containsOnlyKeys("version"));
        assertThatThrownBy(() -> service.rotateToolSecret(TENANT, 2L))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));

        verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("wersja podana dla nieistniejącego wiersza -> 409")
    void versionForMissingRowIsConflict() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.rotateToolSecret(TENANT, 0L)).isInstanceOf(VoicebotConfigConflictException.class);
    }

    @Test
    @DisplayName("wyścig zapisu: ObjectOptimisticLockingFailureException i naruszenie unique(tenant_id) -> VERSION_CONFLICT; inne naruszenie przechodzi dalej")
    void raceMapsToConflict() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored(3L)));
        when(repository.save(any(TenantVoicebotConfig.class), any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(TenantVoicebotConfig.class, "x"));
        assertThatThrownBy(() -> service.rotateToolSecret(TENANT, 3L))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));

        when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
        when(repository.save(any(TenantVoicebotConfig.class), any()))
                .thenThrow(new DataIntegrityViolationException("duplicate key uq_tenant_voicebot_config"));
        assertThatThrownBy(() -> service.rotateToolSecret(TENANT, null)).isInstanceOf(VoicebotConfigConflictException.class);

        when(repository.save(any(TenantVoicebotConfig.class), any()))
                .thenThrow(new DataIntegrityViolationException("violates chk_tvc_region"));
        assertThatThrownBy(() -> service.rotateToolSecret(TENANT, null)).isInstanceOf(DataIntegrityViolationException.class);
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("obce tenantId (różne od kontekstu) -> CrossTenantAccessException, bez limitu, bazy i audytu")
    void foreignTenantRejected() {
        UUID other = UUID.randomUUID();

        assertThatThrownBy(() -> service.rotateToolSecret(other, null)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> service.revokePreviousToolSecret(other, 1L)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> service.setWebhookSecret(other, WEBHOOK, 1L)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> service.clearWebhookSecret(other, 1L)).isInstanceOf(CrossTenantAccessException.class);

        verifyNoInteractions(repository, limiter, auditLogService);
    }

    @Test
    @DisplayName("konstruktor: okno zerowe, ujemne lub > 7 dni odrzucone (zero dawałoby poprzedni sekret nigdy niezaakceptowany)")
    void windowBounds() {
        assertThatThrownBy(() -> new VoicebotSecretServiceImpl(repository, configService, limiter, auditLogService,
                JsonMappers.legacy(), Duration.ofHours(-1), clock)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new VoicebotSecretServiceImpl(repository, configService, limiter, auditLogService,
                JsonMappers.legacy(), Duration.ZERO, clock)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new VoicebotSecretServiceImpl(repository, configService, limiter, auditLogService,
                JsonMappers.legacy(), Duration.ofDays(8), clock)).isInstanceOf(IllegalStateException.class);
    }

    // ------------------------------------------------------------------------------- revoke previous

    @Test
    @DisplayName("revoke previous: usuwa poprzedni skrót, audyt bez wartości, zwraca stan")
    void revokePrevious() {
        TenantVoicebotConfig config = stored(3L);
        config.rotateToolSecret(digest(9), T0, T0.plus(Duration.ofHours(24)));
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));

        VoicebotConfigResponse r = service.revokePreviousToolSecret(TENANT, 3L);

        assertThat(r).isSameAs(stateResponse);
        assertThat(config.getToolSecretPreviousSha256()).isNull();
        assertThat(config.getToolSecretPreviousExpiresAt()).isNull();
        assertThat(config.getToolSecretSha256()).isEqualTo(digest(9));
        AuditLogEvent audit = publishedAudit();
        assertThat(audit.action()).isEqualTo("VOICEBOT_TOOL_SECRET_PREVIOUS_REVOKED");
        assertThat(audit.oldValue()).contains("\"previousToolSecretPresent\":true");
        assertThat(audit.newValue()).contains("\"previousToolSecretPresent\":false");
    }

    @Test
    @DisplayName("revoke previous: brak poprzedniego lub brak konfiguracji = no-op (bez zapisu i audytu); wersja wymagana i sprawdzana")
    void revokePreviousNoOpAndVersion() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored(3L)));
        service.revokePreviousToolSecret(TENANT, 3L);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
        service.revokePreviousToolSecret(TENANT, 3L);
        verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        verifyNoInteractions(auditLogService);

        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored(3L)));
        assertThatThrownBy(() -> service.revokePreviousToolSecret(TENANT, null)).isInstanceOf(VoicebotConfigValidationException.class);
        assertThatThrownBy(() -> service.revokePreviousToolSecret(TENANT, 9L)).isInstanceOf(VoicebotConfigConflictException.class);
    }

    // ----------------------------------------------------------------------------------- webhook secret

    @Test
    @DisplayName("set webhook secret: zapis przycięty, audyt VOICEBOT_WEBHOOK_SECRET_SET bez wartości, odpowiedź = stan z serwisu konfiguracji")
    void setWebhookSecret() {
        TenantVoicebotConfig config = stored(3L);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));

        VoicebotConfigResponse r = service.setWebhookSecret(TENANT, "  " + WEBHOOK + " ", 3L);

        assertThat(r).isSameAs(stateResponse);
        assertThat(config.getWebhookSecret()).isEqualTo(WEBHOOK);
        AuditLogEvent audit = publishedAudit();
        assertThat(audit.action()).isEqualTo("VOICEBOT_WEBHOOK_SECRET_SET");
        assertThat(audit.oldValue() + audit.newValue()).doesNotContain(WEBHOOK, "PLAINTEXT");
        assertThat(audit.newValue()).contains("\"webhookSecretConfigured\":true", "\"changedSecrets\":[\"webhookSecret\"]");
        assertThat(audit.oldValue()).contains("\"webhookSecretConfigured\":false");
    }

    @Test
    @DisplayName("set webhook secret: bez konfiguracji tworzy wiersz; ten sam sekret ponownie = no-op")
    void setWebhookSecretCreatesAndNoOp() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
        service.setWebhookSecret(TENANT, WEBHOOK, null);
        verify(repository).save(any(TenantVoicebotConfig.class), eq(null));

        TenantVoicebotConfig config = stored(3L);
        config.setWebhookSecret(WEBHOOK);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));
        org.mockito.Mockito.clearInvocations(repository, auditLogService);

        service.setWebhookSecret(TENANT, WEBHOOK, 3L);

        verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("set webhook secret: walidacja (pusty, biały, null, > 512, znaki sterujące) -> 400 bez echa wartości; format NIE jest sprawdzany")
    void webhookSecretValidation() {
        for (String bad : new String[]{null, "", "   ", "x".repeat(513), "abc\ndef", "abc\u0000def", "abc\tdef"}) {
            assertThatThrownBy(() -> service.setWebhookSecret(TENANT, bad, null))
                    .isInstanceOfSatisfying(VoicebotConfigValidationException.class, e -> {
                        assertThat(e.getErrors()).containsOnlyKeys("secret");
                        assertThat(e.getErrors().get("secret")).doesNotContain("abc", "xxxx");
                    });
        }
        verifyNoInteractions(repository);

        // any format with length 1..512 passes: ElevenLabs documents none
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
        for (String ok : new String[]{"a", "wsec_ąę ść with spaces inside", "x".repeat(512)}) {
            service.setWebhookSecret(TENANT, ok, null);
        }
        verify(repository, org.mockito.Mockito.times(3)).save(any(TenantVoicebotConfig.class), any());
    }

    @Test
    @DisplayName("set webhook secret: wersja wymagana dla istniejącej konfiguracji (400) i sprawdzana (409)")
    void webhookSecretVersionRules() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored(3L)));

        assertThatThrownBy(() -> service.setWebhookSecret(TENANT, WEBHOOK, null))
                .isInstanceOf(VoicebotConfigValidationException.class);
        assertThatThrownBy(() -> service.setWebhookSecret(TENANT, WEBHOOK, 1L))
                .isInstanceOf(VoicebotConfigConflictException.class);
        verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
    }

    @Test
    @DisplayName("clear webhook secret: usuwa, audyt VOICEBOT_WEBHOOK_SECRET_CLEARED; brak sekretu/konfiguracji = no-op")
    void clearWebhookSecret() {
        TenantVoicebotConfig config = stored(3L);
        config.setWebhookSecret(WEBHOOK);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));

        service.clearWebhookSecret(TENANT, 3L);

        assertThat(config.getWebhookSecret()).isNull();
        AuditLogEvent audit = publishedAudit();
        assertThat(audit.action()).isEqualTo("VOICEBOT_WEBHOOK_SECRET_CLEARED");
        assertThat(audit.oldValue() + audit.newValue()).doesNotContain(WEBHOOK);

        org.mockito.Mockito.clearInvocations(repository, auditLogService);
        service.clearWebhookSecret(TENANT, 4L);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.empty());
        service.clearWebhookSecret(TENANT, null);
        verify(repository, never()).save(any(TenantVoicebotConfig.class), any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("żaden sekret nie trafia do komunikatów wyjątków ani do toString odpowiedzi rotacji")
    void noSecretInMessages() {
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(stored(3L)));
        Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> service.setWebhookSecret(TENANT, WEBHOOK, 1L));
        assertThat(String.valueOf(t.getMessage())).doesNotContain(WEBHOOK);

        TenantVoicebotConfig config = stored(3L);
        when(repository.findByTenantId(TENANT)).thenReturn(Optional.of(config));
        ToolSecretRotationResponse r = service.rotateToolSecret(TENANT, 3L);
        assertThat(r.toString()).doesNotContain(r.toolSecret());
        verify(configService, never()).save(any(), any());
        verify(auditLogService).publishAuditEvent(any());
    }
}
