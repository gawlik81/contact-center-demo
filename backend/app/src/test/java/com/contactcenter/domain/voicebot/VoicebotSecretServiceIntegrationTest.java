package com.contactcenter.domain.voicebot;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.api.supervisor.voicebot.dto.ToolSecretRotationResponse;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.MutableClock;
import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-322 on a REAL Hibernate + PostgreSQL (Testcontainers, full Flyway chain, restricted login role with RLS): rotation
 * of the tool secret with an injected clock (transition window), concurrent rotation (one winner, one 409), the
 * write-only webhook secret, tenant isolation and - the central property - the plaintext secrets never appear in the
 * database, in logs, in audit entries or in any response other than the one-time rotation response.
 */
@DisplayName("BE-322: VoicebotSecretService (prawdziwy Hibernate + Postgres + RLS)")
class VoicebotSecretServiceIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-12-10T10:00:00Z");
    private static final String WEBHOOK = "wsec_IT_PLAINTEXT_webhook_secret_a1b2c3";
    private static final String NEW_WEBHOOK = "wsec_IT_REPLACED_webhook_secret_z9y8x7";
    private static final String API_KEY = "sk_IT_PLAINTEXT_API_KEY_a1b2c3d4e5f6";
    private static final MutableClock CLOCK = new MutableClock(T0);

    @Component
    static class EventCollector {
        final List<VoicebotConfigChangedEvent> events = new ArrayList<>();

        @EventListener
        void on(VoicebotConfigChangedEvent event) {
            events.add(event);
        }
    }

    @org.springframework.context.annotation.Configuration
    static class Wiring {
        @org.springframework.context.annotation.Bean
        static org.springframework.dao.annotation.PersistenceExceptionTranslationPostProcessor translator() {
            return new org.springframework.dao.annotation.PersistenceExceptionTranslationPostProcessor();
        }

        @org.springframework.context.annotation.Bean
        org.springframework.dao.support.PersistenceExceptionTranslator hibernateTranslator() {
            return new org.springframework.orm.jpa.vendor.HibernateJpaDialect();
        }

        @org.springframework.context.annotation.Bean
        TenantService tenantService() {
            return Mockito.mock(TenantService.class);
        }

        @org.springframework.context.annotation.Bean
        AuditLogService auditLogService() {
            return Mockito.mock(AuditLogService.class);
        }

        @org.springframework.context.annotation.Bean
        VoicebotToolSecretRotationLimiter limiter() {
            return Mockito.mock(VoicebotToolSecretRotationLimiter.class);
        }

        @org.springframework.context.annotation.Bean
        VoicebotConfigServiceImpl voicebotConfigService(TenantVoicebotConfigRepository repository,
                                                        TenantService tenantService, AuditLogService auditLogService,
                                                        ObjectMapper objectMapper) {
            return new VoicebotConfigServiceImpl(repository, tenantService, auditLogService, objectMapper,
                    "https://cc.example.com", null, new org.springframework.mock.env.MockEnvironment(), CLOCK);
        }

        @org.springframework.context.annotation.Bean
        VoicebotSecretServiceImpl voicebotSecretService(TenantVoicebotConfigRepository repository,
                                                        VoicebotConfigService configService,
                                                        VoicebotToolSecretRotationLimiter limiter,
                                                        AuditLogService auditLogService, ObjectMapper objectMapper) {
            return new VoicebotSecretServiceImpl(repository, configService, limiter, auditLogService, objectMapper,
                    Duration.ofHours(24), CLOCK);
        }
    }

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static VoicebotSecretService secrets;
    private static VoicebotConfigService configs;
    private static TenantVoicebotConfigRepository repository;
    private static TenantService tenantService;
    private static AuditLogService auditLogService;
    private static VoicebotToolSecretRotationLimiter limiter;
    private static EventCollector events;
    private static EncryptedStringConverter converter;
    private static final ObjectMapper JSON = JsonMappers.legacy();

    private ListAppender<ILoggingEvent> logs;
    private Logger appLogger;
    private Level previousLevel;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be322_voicebot_role",
                new Class<?>[]{TenantVoicebotConfigRepository.class, EventCollector.class, Wiring.class},
                "tenant_voicebot_config", "app_user");
        seed = fx.seed();
        secrets = fx.bean(VoicebotSecretService.class);
        configs = fx.bean(VoicebotConfigService.class);
        repository = fx.bean(TenantVoicebotConfigRepository.class);
        tenantService = fx.bean(TenantService.class);
        auditLogService = fx.bean(AuditLogService.class);
        limiter = fx.bean(VoicebotToolSecretRotationLimiter.class);
        events = fx.bean(EventCollector.class);
        converter = new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    @BeforeEach
    void setUp() {
        CLOCK.advance(Duration.between(CLOCK.instant(), T0));
        events.events.clear();
        Mockito.reset(tenantService, auditLogService, limiter);
        when(tenantService.isAiAgentsEnabled(any())).thenReturn(true);
        appLogger = (Logger) LoggerFactory.getLogger("com.contactcenter");
        previousLevel = appLogger.getLevel();
        appLogger.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        appLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        appLogger.detachAppender(logs);
        appLogger.setLevel(previousLevel);
        TenantContext.clear();
    }

    private static void as(UUID tenant) {
        TenantContext.clear();
        TenantContext.setTenantId(tenant);
    }

    private static UUID newAdmin(UUID tenant) {
        UUID user = UUID.randomUUID();
        seed.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'ADMIN', ?, ?)",
                user, tenant, "be322-" + user + "@example.test", "x".repeat(60));
        TenantContext.setUserId(user);
        return user;
    }

    private static Map<String, Object> row(UUID tenant) {
        return seed.queryForMap("SELECT * FROM tenant_voicebot_config WHERE tenant_id = ?", tenant);
    }

    private static String rowAsText(UUID tenant) {
        return seed.queryForObject("SELECT row_to_json(t)::text FROM tenant_voicebot_config t WHERE tenant_id = ?",
                String.class, tenant);
    }

    /** The decrypted runtime view, as the webhook (BE-325) would see it at {@code now}. */
    private static VoicebotRuntimeConfig runtime(UUID tenant) {
        return repository.findByTenantId(tenant).map(VoicebotRuntimeConfig::from).orElseThrow();
    }

    private static boolean accepted(UUID tenant, String secret, Instant now) {
        return VoicebotToolSecrets.matches(runtime(tenant), secret, now);
    }

    private String allLogs() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", (a, b) -> a + "\n" + b);
    }

    private List<AuditLogEvent> audits() {
        ArgumentCaptor<AuditLogEvent> captor = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService, atLeastOnce()).publishAuditEvent(captor.capture());
        return captor.getAllValues();
    }

    private static VoicebotConfigRequest request(boolean enabled, Long version) {
        return new VoicebotConfigRequest(enabled, "EU", "agent_it_1", API_KEY, 3, null, version);
    }

    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("sekret jawny TYLKO w odpowiedzi rotacji: w bazie wyłącznie SHA-256, w GET/logach/audycie/zdarzeniach brak śladu")
    void plaintextToolSecretNeverPersistedOrLeaked() throws Exception {
        UUID tenant = fx.newTenant("BE-322 never leaks");
        as(tenant);
        UUID admin = newAdmin(tenant);

        ToolSecretRotationResponse rotation = secrets.rotateToolSecret(tenant, null);
        String secret = rotation.toolSecret();
        String digestHex = HexFormat.of().formatHex(VoicebotToolSecrets.sha256(secret));
        String digestB64 = Base64.getEncoder().encodeToString(VoicebotToolSecrets.sha256(secret));

        assertThat(secret).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(rotation.version()).isZero();
        assertThat(rotation.previousToolSecretValidUntil()).isNull();
        // database: the digest only, never the plaintext (searched in the whole row as JSON text)
        assertThat((byte[]) row(tenant).get("tool_secret_sha256")).isEqualTo(VoicebotToolSecrets.sha256(secret));
        assertThat(rowAsText(tenant)).doesNotContain(secret);
        assertThat(row(tenant).get("updated_by")).isEqualTo(admin);
        assertThat(row(tenant).get("enabled")).isEqualTo(false);

        // GET: flags only
        VoicebotConfigResponse get = configs.get(tenant);
        String getJson = JSON.writeValueAsString(get);
        assertThat(get.toolSecretConfigured()).isTrue();
        assertThat(get.toolSecretRotatedAt()).isEqualTo(T0);
        assertThat(get.warnings()).doesNotContain("TOOL_SECRET_MISSING");
        assertThat(getJson).doesNotContain(secret, digestHex, digestB64);

        // logs and audit
        assertThat(allLogs()).doesNotContain(secret, digestHex, digestB64).contains("Tool secret rotated");
        for (AuditLogEvent audit : audits()) {
            assertThat(String.valueOf(audit.oldValue()) + audit.newValue()).doesNotContain(secret, digestHex, digestB64);
        }
        AuditLogEvent audit = audits().get(0);
        assertThat(audit.action()).isEqualTo("VOICEBOT_TOOL_SECRET_ROTATED");
        assertThat(audit.newValue()).contains("\"changedSecrets\":[\"toolSecret\"]");
        assertThat(events.events).extracting(VoicebotConfigChangedEvent::tenantId).containsExactly(tenant);
    }

    @Test
    @DisplayName("okno przejściowe z wstrzykniętym zegarem: stary i nowy ważne do końca 24 h, potem tylko nowy; skrót poprzedniego zostaje w bazie")
    void transitionWindowWithInjectedClock() {
        UUID tenant = fx.newTenant("BE-322 window");
        as(tenant);
        String first = secrets.rotateToolSecret(tenant, null).toolSecret();

        CLOCK.advance(Duration.ofHours(2));
        ToolSecretRotationResponse second = secrets.rotateToolSecret(tenant, 0L);
        Instant rotatedAt = T0.plus(Duration.ofHours(2));
        Instant until = rotatedAt.plus(Duration.ofHours(24));

        assertThat(second.previousToolSecretValidUntil()).isEqualTo(until);
        assertThat(second.toolSecretRotatedAt()).isEqualTo(rotatedAt);
        assertThat(accepted(tenant, first, rotatedAt)).isTrue();
        assertThat(accepted(tenant, second.toolSecret(), rotatedAt)).isTrue();
        assertThat(accepted(tenant, first, until.minusSeconds(1))).isTrue();
        assertThat(accepted(tenant, first, until)).as("end of the window").isFalse();
        assertThat(accepted(tenant, first, until.plus(Duration.ofDays(30)))).isFalse();
        assertThat(accepted(tenant, second.toolSecret(), until.plus(Duration.ofDays(30)))).isTrue();

        // GET shows the window while open and hides it afterwards
        CLOCK.advance(Duration.ofHours(1));
        assertThat(configs.get(tenant).previousToolSecretValidUntil()).isEqualTo(until);
        CLOCK.advance(Duration.ofHours(24));
        assertThat(configs.get(tenant).previousToolSecretValidUntil()).isNull();
    }

    @Test
    @DisplayName("kolejna rotacja w oknie nadpisuje 'poprzedni': najstarszy sekret przestaje być ważny od razu, nie ma dwóch starych")
    void rotationInsideWindowOverwritesPrevious() {
        UUID tenant = fx.newTenant("BE-322 overwrite");
        as(tenant);
        String s1 = secrets.rotateToolSecret(tenant, null).toolSecret();
        CLOCK.advance(Duration.ofHours(1));
        String s2 = secrets.rotateToolSecret(tenant, 0L).toolSecret();
        CLOCK.advance(Duration.ofHours(1));
        ToolSecretRotationResponse r3 = secrets.rotateToolSecret(tenant, 1L);
        Instant now = CLOCK.instant();

        assertThat(accepted(tenant, s1, now)).as("oldest dropped, not extended").isFalse();
        assertThat(accepted(tenant, s2, now)).isTrue();
        assertThat(accepted(tenant, r3.toolSecret(), now)).isTrue();
        // the window of the previous one starts at the LAST rotation
        assertThat(r3.previousToolSecretValidUntil()).isEqualTo(now.plus(Duration.ofHours(24)));
        assertThat(accepted(tenant, s2, now.plus(Duration.ofHours(24)))).isFalse();
    }

    @Test
    @DisplayName("na żądanie: DELETE previous kończy okno od razu (tylko nowy), audyt bez wartości; powtórka = no-op")
    void revokePreviousOnDemand() {
        UUID tenant = fx.newTenant("BE-322 revoke");
        as(tenant);
        String old = secrets.rotateToolSecret(tenant, null).toolSecret();
        ToolSecretRotationResponse fresh = secrets.rotateToolSecret(tenant, 0L);
        assertThat(accepted(tenant, old, CLOCK.instant())).isTrue();
        Mockito.reset(auditLogService);
        events.events.clear();

        VoicebotConfigResponse after = secrets.revokePreviousToolSecret(tenant, fresh.version());

        assertThat(after.previousToolSecretValidUntil()).isNull();
        assertThat(after.version()).isEqualTo(fresh.version() + 1);
        assertThat(accepted(tenant, old, CLOCK.instant())).isFalse();
        assertThat(accepted(tenant, fresh.toolSecret(), CLOCK.instant())).isTrue();
        assertThat(row(tenant).get("tool_secret_previous_sha256")).isNull();
        assertThat(row(tenant).get("tool_secret_previous_expires_at")).isNull();
        assertThat(events.events).hasSize(1);
        assertThat(audits()).extracting(AuditLogEvent::action).containsExactly("VOICEBOT_TOOL_SECRET_PREVIOUS_REVOKED");

        Mockito.reset(auditLogService);
        events.events.clear();
        secrets.revokePreviousToolSecret(tenant, after.version());
        assertThat(events.events).isEmpty();
        Mockito.verifyNoInteractions(auditLogService);
        assertThatThrownBy(() -> secrets.revokePreviousToolSecret(tenant, fresh.version()))
                .isInstanceOf(VoicebotConfigConflictException.class);
    }

    @Test
    @DisplayName("dwie równoległe rotacje z tą samą wersją (dwa wątki, prawdziwe transakcje): jeden sukces i jeden 409; w bazie skrót zwycięzcy")
    void concurrentRotationOneWinner() throws Exception {
        UUID tenant = fx.newTenant("BE-322 race");
        as(tenant);
        secrets.rotateToolSecret(tenant, null);

        for (int round = 0; round < 5; round++) {
            long version = configs.get(tenant).version();
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            try {
                List<Future<Object>> results = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    Callable<Object> task = () -> {
                        as(tenant);
                        try {
                            go.await();
                            return secrets.rotateToolSecret(tenant, version);
                        } catch (VoicebotConfigConflictException e) {
                            return e.getCode();
                        } finally {
                            TenantContext.clear();
                        }
                    };
                    results.add(pool.submit(task));
                }
                go.countDown();
                List<Object> outcomes = new ArrayList<>();
                for (Future<Object> f : results) {
                    try {
                        outcomes.add(f.get());
                    } catch (ExecutionException e) {
                        throw new AssertionError("unexpected failure in round " + round, e.getCause());
                    }
                }
                List<ToolSecretRotationResponse> winners = outcomes.stream()
                        .filter(ToolSecretRotationResponse.class::isInstance).map(ToolSecretRotationResponse.class::cast).toList();
                assertThat(winners).as("round %d winners", round).hasSize(1);
                assertThat(outcomes).filteredOn(o -> o == VoicebotConfigConflictException.Code.VERSION_CONFLICT).hasSize(1);
                assertThat((byte[]) row(tenant).get("tool_secret_sha256"))
                        .isEqualTo(VoicebotToolSecrets.sha256(winners.get(0).toolSecret()));
                assertThat(winners.get(0).version()).isEqualTo(version + 1);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    @DisplayName("nieaktualna wersja: 409, brak zapisu i audytu; brak wersji dla istniejącej konfiguracji: 400; limit liczy każdą próbę")
    void staleVersionLeavesNoTrace() {
        UUID tenant = fx.newTenant("BE-322 stale");
        as(tenant);
        secrets.rotateToolSecret(tenant, null);
        byte[] digest = (byte[]) row(tenant).get("tool_secret_sha256");
        Mockito.reset(auditLogService);
        events.events.clear();

        assertThatThrownBy(() -> secrets.rotateToolSecret(tenant, 5L)).isInstanceOf(VoicebotConfigConflictException.class);
        assertThatThrownBy(() -> secrets.rotateToolSecret(tenant, null)).isInstanceOf(VoicebotConfigValidationException.class);

        assertThat((byte[]) row(tenant).get("tool_secret_sha256")).isEqualTo(digest);
        assertThat(events.events).isEmpty();
        Mockito.verifyNoInteractions(auditLogService);
        verify(limiter, Mockito.times(3)).checkAndIncrement(tenant); // first rotation + 2 rejected attempts
    }

    @Test
    @DisplayName("limit rotacji (429) przerywa przed zapisem: baza i audyt bez zmian")
    void rateLimitStopsBeforeWrite() {
        UUID tenant = fx.newTenant("BE-322 rate");
        as(tenant);
        Mockito.doThrow(new VoicebotSecretRateLimitedException(60)).when(limiter).checkAndIncrement(tenant);

        assertThatThrownBy(() -> secrets.rotateToolSecret(tenant, null)).isInstanceOf(VoicebotSecretRateLimitedException.class);

        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenant)).isZero();
        Mockito.verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("włączenie po rotacji: bez tool secret enabled=true -> CONFIGURATION_INCOMPLETE, po rotacji przechodzi (CHECK bazy), a PUT BE-321 nie kasuje skrótów")
    void enablingBecomesPossibleOnceSecretExists() {
        UUID tenant = fx.newTenant("BE-322 enable");
        as(tenant);
        VoicebotConfigResponse created = configs.save(tenant, request(false, null));
        assertThatThrownBy(() -> configs.save(tenant, request(true, created.version())))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class, e ->
                        assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.CONFIGURATION_INCOMPLETE));

        ToolSecretRotationResponse rotation = secrets.rotateToolSecret(tenant, created.version());
        VoicebotConfigResponse enabled = configs.save(tenant, request(true, rotation.version()));

        assertThat(enabled.enabled()).isTrue();
        assertThat(enabled.status()).isEqualTo("ACTIVE");
        assertThat(row(tenant).get("enabled")).isEqualTo(true);
        assertThat(accepted(tenant, rotation.toolSecret(), CLOCK.instant())).isTrue();

        // rotation of an enabled configuration keeps it enabled and valid
        ToolSecretRotationResponse again = secrets.rotateToolSecret(tenant, enabled.version());
        assertThat(configs.get(tenant).status()).isEqualTo("ACTIVE");
        assertThat(accepted(tenant, rotation.toolSecret(), CLOCK.instant())).as("still in the window").isTrue();
        assertThat(accepted(tenant, again.toolSecret(), CLOCK.instant())).isTrue();
    }

    @Test
    @DisplayName("sekret webhooka: zaszyfrowany w bazie (AES-GCM), GET tylko webhookSecretConfigured, zamiana i usunięcie, audyt/logi bez wartości")
    void webhookSecretWriteOnlyEncrypted() throws Exception {
        UUID tenant = fx.newTenant("BE-322 webhook");
        as(tenant);
        newAdmin(tenant);
        VoicebotConfigResponse created = configs.save(tenant, request(false, null));
        assertThat(created.webhookSecretConfigured()).isFalse();
        assertThat(created.warnings()).contains("WEBHOOK_SECRET_MISSING");
        events.events.clear();
        Mockito.reset(auditLogService);

        VoicebotConfigResponse set = secrets.setWebhookSecret(tenant, "  " + WEBHOOK + "  ", created.version());

        assertThat(set.webhookSecretConfigured()).isTrue();
        assertThat(set.warnings()).doesNotContain("WEBHOOK_SECRET_MISSING");
        assertThat(set.version()).isEqualTo(created.version() + 1);
        String column = (String) row(tenant).get("webhook_secret_encrypted");
        assertThat(column).isNotEqualTo(WEBHOOK).doesNotContain(WEBHOOK, "PLAINTEXT");
        assertThat(converter.convertToEntityAttribute(column)).isEqualTo(WEBHOOK);
        assertThat(rowAsText(tenant)).doesNotContain(WEBHOOK);
        assertThat(runtime(tenant).webhookSecret()).isEqualTo(WEBHOOK);
        String json = JSON.writeValueAsString(set) + JSON.writeValueAsString(configs.get(tenant));
        assertThat(json).doesNotContain(WEBHOOK, "PLAINTEXT", column);

        // replace, then the same value again (no-op), then clear
        VoicebotConfigResponse replaced = secrets.setWebhookSecret(tenant, NEW_WEBHOOK, set.version());
        assertThat(converter.convertToEntityAttribute((String) row(tenant).get("webhook_secret_encrypted"))).isEqualTo(NEW_WEBHOOK);
        int eventsAfterReplace = events.events.size();
        VoicebotConfigResponse noop = secrets.setWebhookSecret(tenant, NEW_WEBHOOK, replaced.version());
        assertThat(noop.version()).isEqualTo(replaced.version());
        assertThat(events.events).hasSize(eventsAfterReplace);

        VoicebotConfigResponse cleared = secrets.clearWebhookSecret(tenant, replaced.version());
        assertThat(cleared.webhookSecretConfigured()).isFalse();
        assertThat(row(tenant).get("webhook_secret_encrypted")).isNull();
        assertThat(cleared.warnings()).contains("WEBHOOK_SECRET_MISSING");

        assertThat(events.events).hasSize(3);
        assertThat(audits()).extracting(AuditLogEvent::action).containsExactly(
                "VOICEBOT_WEBHOOK_SECRET_SET", "VOICEBOT_WEBHOOK_SECRET_SET", "VOICEBOT_WEBHOOK_SECRET_CLEARED");
        for (AuditLogEvent audit : audits()) {
            assertThat(String.valueOf(audit.oldValue()) + audit.newValue()).doesNotContain(WEBHOOK, NEW_WEBHOOK, "PLAINTEXT", column);
        }
        assertThat(allLogs()).doesNotContain(WEBHOOK, NEW_WEBHOOK, "PLAINTEXT", column);
    }

    @Test
    @DisplayName("sekret webhooka: walidacja bez śladu w bazie; stara wersja -> 409 i poprzedni sekret zostaje")
    void webhookSecretValidationAndVersion() {
        UUID tenant = fx.newTenant("BE-322 webhook validation");
        as(tenant);
        VoicebotConfigResponse created = configs.save(tenant, request(false, null));
        VoicebotConfigResponse set = secrets.setWebhookSecret(tenant, WEBHOOK, created.version());

        assertThatThrownBy(() -> secrets.setWebhookSecret(tenant, "   ", set.version()))
                .isInstanceOf(VoicebotConfigValidationException.class);
        assertThatThrownBy(() -> secrets.setWebhookSecret(tenant, "x".repeat(513), set.version()))
                .isInstanceOf(VoicebotConfigValidationException.class);
        assertThatThrownBy(() -> secrets.setWebhookSecret(tenant, NEW_WEBHOOK, created.version()))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class, e ->
                        assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));
        assertThatThrownBy(() -> secrets.clearWebhookSecret(tenant, created.version()))
                .isInstanceOf(VoicebotConfigConflictException.class);

        assertThat(converter.convertToEntityAttribute((String) row(tenant).get("webhook_secret_encrypted"))).isEqualTo(WEBHOOK);
    }

    @Test
    @DisplayName("izolacja tenantów: obcy tenantId -> CrossTenantAccessException; rotacja B nie rusza skrótu ani sekretu webhooka A")
    void tenantIsolation() {
        UUID tenantA = fx.newTenant("BE-322 iso A");
        UUID tenantB = fx.newTenant("BE-322 iso B");
        as(tenantA);
        String secretA = secrets.rotateToolSecret(tenantA, null).toolSecret();
        secrets.setWebhookSecret(tenantA, WEBHOOK, 0L);
        byte[] digestA = (byte[]) row(tenantA).get("tool_secret_sha256");

        as(tenantB);
        assertThatThrownBy(() -> secrets.rotateToolSecret(tenantA, null)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> secrets.setWebhookSecret(tenantA, "evil", 1L)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> secrets.clearWebhookSecret(tenantA, 1L)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> secrets.revokePreviousToolSecret(tenantA, 1L)).isInstanceOf(CrossTenantAccessException.class);
        // B has no configuration: clear/revoke are no-ops (and cannot see A's row through RLS)
        assertThat(secrets.clearWebhookSecret(tenantB, null).configured()).isFalse();
        assertThat(secrets.revokePreviousToolSecret(tenantB, null).configured()).isFalse();
        String secretB = secrets.rotateToolSecret(tenantB, null).toolSecret();

        assertThat((byte[]) row(tenantA).get("tool_secret_sha256")).isEqualTo(digestA);
        assertThat(converter.convertToEntityAttribute((String) row(tenantA).get("webhook_secret_encrypted"))).isEqualTo(WEBHOOK);
        as(tenantA);
        assertThat(accepted(tenantA, secretA, CLOCK.instant())).isTrue();
        assertThat(accepted(tenantA, secretB, CLOCK.instant())).as("B's secret is not valid for A").isFalse();
        assertThat(accepted(tenantB, secretA, CLOCK.instant())).as("A's secret is not valid for B").isFalse();
    }

    @Test
    @DisplayName("usunięcie konfiguracji (BE-321) usuwa też skróty i sekret webhooka (twarde usunięcie)")
    void deleteConfigurationRemovesSecrets() {
        UUID tenant = fx.newTenant("BE-322 delete");
        as(tenant);
        secrets.rotateToolSecret(tenant, null);
        VoicebotConfigResponse set = secrets.setWebhookSecret(tenant, WEBHOOK, 0L);

        assertThat(configs.delete(tenant, set.version())).isTrue();

        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenant)).isZero();
    }
}
