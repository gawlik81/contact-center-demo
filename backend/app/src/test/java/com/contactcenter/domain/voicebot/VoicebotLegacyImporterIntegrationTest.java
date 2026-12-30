package com.contactcenter.domain.voicebot;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPocProperties;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.RealHibernateFixture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-331 on a REAL Hibernate + PostgreSQL (full Flyway chain, restricted login role with RLS), with the real tenant
 * repository and {@code TenantService}: exactly one row, restart changes nothing, flag off and incomplete environment
 * change nothing, secrets only encrypted/hashed and never logged, and the imported configuration is accepted by the
 * per-tenant tool and post-call authenticators.
 */
@SuppressWarnings("deprecation")
@DisplayName("BE-331: import konfiguracji PoC z env (prawdziwy Hibernate + Postgres + RLS)")
class VoicebotLegacyImporterIntegrationTest {

    private static final String API_KEY = "sk_be331_PLAINTEXT_api_key_0123456789";
    private static final String TOOL_SECRET = "be331_tool_secret_PLAINTEXT_0123456789abcdef";
    private static final String WEBHOOK_SECRET = "wsec_be331_PLAINTEXT_webhook_secret";
    private static final String AGENT_ID = "agent_be331";
    private static final ObjectMapper JSON = JsonMappers.legacy();

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static TenantVoicebotConfigRepository repository;
    private static TenantService tenantService;
    private static AuditLogService auditLogService;
    private static EncryptedStringConverter converter;

    private ListAppender<ILoggingEvent> logs;

    @org.springframework.context.annotation.Configuration
    @org.springframework.data.jpa.repository.config.EnableJpaRepositories(
            basePackages = "com.contactcenter.domain.tenant",
            excludeFilters = @org.springframework.context.annotation.ComponentScan.Filter(
                    type = org.springframework.context.annotation.FilterType.REGEX,
                    pattern = "(?!.*\\.TenantRepository$).*"))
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
        AuditLogService auditLogService() {
            return Mockito.mock(AuditLogService.class);
        }
    }

    @BeforeAll
    static void start() throws ClassNotFoundException {
        // the real TenantServiceImpl (package-private); only collaborators the import never touches are mocked
        Class<?> serviceClass = Class.forName("com.contactcenter.domain.tenant.TenantServiceImpl");
        fx = RealHibernateFixture.start("be331_voicebot_role",
                new Class<?>[]{TenantVoicebotConfigRepository.class, Wiring.class, serviceClass,
                        Collaborators.class, Class.forName("com.contactcenter.domain.tenant.TenantRowLock")},
                "tenant_voicebot_config");
        seed = fx.seed();
        repository = fx.bean(TenantVoicebotConfigRepository.class);
        tenantService = fx.bean(TenantService.class);
        auditLogService = fx.bean(AuditLogService.class);
        converter = new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);
    }

    /** Collaborators of TenantServiceImpl that are irrelevant here. */
    @org.springframework.context.annotation.Configuration
    static class Collaborators {
        @org.springframework.context.annotation.Bean
        com.contactcenter.domain.websocket.WebSocketSessionTerminator terminator() {
            return Mockito.mock(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class);
        }

        @org.springframework.context.annotation.Bean
        com.contactcenter.domain.mobiledevice.MobileDeviceRevoker mobileDeviceRevoker() {
            return Mockito.mock(com.contactcenter.domain.mobiledevice.MobileDeviceRevoker.class);
        }

        @org.springframework.context.annotation.Bean
        io.micrometer.core.instrument.MeterRegistry meterRegistry() {
            return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        }

        @org.springframework.context.annotation.Bean
        com.contactcenter.domain.tenant.TenantStatusGate statusGate() {
            return Mockito.mock(com.contactcenter.domain.tenant.TenantStatusGate.class);
        }

        @org.springframework.context.annotation.Bean
        com.contactcenter.domain.retention.RetentionPolicyService retention() {
            return Mockito.mock(com.contactcenter.domain.retention.RetentionPolicyService.class);
        }

        @org.springframework.context.annotation.Bean
        com.contactcenter.domain.tenant.AdminMetricsService metrics() {
            return Mockito.mock(com.contactcenter.domain.tenant.AdminMetricsService.class);
        }

        @org.springframework.context.annotation.Bean
        com.contactcenter.domain.user.UserService users() {
            return Mockito.mock(com.contactcenter.domain.user.UserService.class);
        }
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    /** Every logger that can receive events: root plus those that do not propagate to it (logback-spring dev). */
    private final Map<Logger, Level> captured = new java.util.LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        Mockito.reset(auditLogService);
        logs = new ListAppender<>() {
            @Override
            protected void append(ILoggingEvent event) {
                // one event may reach the appender through several loggers
                synchronized (this) {
                    if (list.stream().noneMatch(e -> e == event)) {
                        super.append(event);
                    }
                }
            }
        };
        // Other threads (leftovers of an earlier test, Hikari, Hibernate) log concurrently while assertions stream the
        // list: a plain ArrayList threw ConcurrentModificationException. CopyOnWriteArrayList iterates on a snapshot.
        logs.list = new java.util.concurrent.CopyOnWriteArrayList<>();
        logs.start();
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        // The application's own levels, including the verbose SQL/bind ones of application-dev.yml. Deliberately not
        // org.hibernate=DEBUG: Hibernate then prints whole entities (EntityPrinter), converter fields in plaintext,
        // for EVERY encrypted entity of the codebase - no profile enables it.
        Map<String, Level> levels = new java.util.LinkedHashMap<>();
        levels.put(Logger.ROOT_LOGGER_NAME, null);
        levels.put("com.contactcenter", Level.DEBUG);
        levels.put("org.hibernate", Level.INFO);
        levels.put("org.hibernate.SQL", Level.DEBUG);
        levels.put("org.hibernate.orm.jdbc.bind", Level.TRACE);
        levels.put("org.springframework", Level.INFO);
        levels.forEach((name, level) -> {
            Logger logger = context.getLogger(name);
            captured.put(logger, logger.getLevel());
            if (level != null) {
                logger.setLevel(level);
            }
        });
        context.getLoggerList().stream().filter(l -> !l.isAdditive())
                .forEach(l -> captured.putIfAbsent(l, l.getLevel()));
        captured.keySet().forEach(l -> l.addAppender(logs));
    }

    @AfterEach
    void tearDown() {
        captured.forEach((logger, level) -> {
            logger.detachAppender(logs);
            if (!Logger.ROOT_LOGGER_NAME.equals(logger.getName())) {
                logger.setLevel(level);
            }
        });
        captured.clear();
        TenantContext.clear();
    }

    private static ElevenLabsPocProperties env(String tenantId) {
        ElevenLabsPocProperties env = new ElevenLabsPocProperties();
        env.setTenantId(tenantId);
        env.setAgentId(AGENT_ID);
        env.setApiKey(API_KEY);
        env.setToolSecret(TOOL_SECRET);
        env.setWebhookSecret(WEBHOOK_SECRET);
        return env;
    }

    private static VoicebotLegacyImporter importer(String flag, ElevenLabsPocProperties env) {
        return new VoicebotLegacyImporter(flag, env, repository, tenantService, auditLogService, JSON,
                fx.bean(PlatformTransactionManager.class));
    }

    private static int rows(UUID tenant) {
        return seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?", Integer.class,
                tenant);
    }

    private static boolean aiAgents(UUID tenant) {
        return seed.queryForObject("SELECT ai_agents_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, tenant);
    }

    private static String rowAsText(UUID tenant) {
        return seed.queryForObject("SELECT row_to_json(t)::text FROM tenant_voicebot_config t WHERE tenant_id = ?",
                String.class, tenant);
    }

    private String allLogs() {
        return logs.list.stream()
                .map(e -> {
                    StringBuilder text = new StringBuilder(e.getFormattedMessage());
                    for (var t = e.getThrowableProxy(); t != null; t = t.getCause()) {
                        text.append(' ').append(t.getMessage());
                    }
                    return text.toString();
                })
                .reduce("", (a, b) -> a + "\n" + b);
    }

    private static void assertNoSecrets(String text) {
        assertThat(text).doesNotContain(API_KEY, TOOL_SECRET, WEBHOOK_SECRET,
                HexFormat.of().formatHex(VoicebotToolSecrets.sha256(TOOL_SECRET)));
    }

    @Test
    @DisplayName("import: jeden wiersz (US, limit 1, włączony), sekrety zaszyfrowane/skrót, flaga AI, audyt bez wartości")
    void importsExactlyOneRow() {
        UUID tenant = fx.newTenant("BE-331 import");

        assertThat(importer("true", env("  " + tenant + " ")).importConfiguration())
                .isEqualTo(VoicebotLegacyImporter.Outcome.IMPORTED);

        assertThat(rows(tenant)).isEqualTo(1);
        Map<String, Object> row = seed.queryForMap("SELECT * FROM tenant_voicebot_config WHERE tenant_id = ?", tenant);
        assertThat(row).containsEntry("region", "US").containsEntry("agent_id", AGENT_ID)
                .containsEntry("enabled", true).containsEntry("max_concurrent_calls", 1)
                .containsEntry("version", 0L).containsEntry("updated_by", null);
        assertThat((String) row.get("api_key_encrypted")).isNotEqualTo(API_KEY);
        assertThat(converter.convertToEntityAttribute((String) row.get("api_key_encrypted"))).isEqualTo(API_KEY);
        assertThat(converter.convertToEntityAttribute((String) row.get("webhook_secret_encrypted")))
                .isEqualTo(WEBHOOK_SECRET);
        assertThat((byte[]) row.get("tool_secret_sha256")).isEqualTo(VoicebotToolSecrets.sha256(TOOL_SECRET));
        assertThat(row.get("tool_secret_previous_sha256")).isNull();
        assertNoSecrets(rowAsText(tenant).replace(
                HexFormat.of().formatHex(VoicebotToolSecrets.sha256(TOOL_SECRET)), "<digest>"));
        assertThat(aiAgents(tenant)).isTrue();

        ArgumentCaptor<AuditLogEvent> audits = ArgumentCaptor.forClass(AuditLogEvent.class);
        verify(auditLogService, Mockito.times(2)).publishAuditEvent(audits.capture());
        assertThat(audits.getAllValues()).extracting(AuditLogEvent::action)
                .containsExactlyInAnyOrder("TENANT_AI_AGENTS_CHANGED", "VOICEBOT_CONFIG_CREATED");
        assertThat(audits.getAllValues()).allSatisfy(a -> {
            assertThat(a.tenantId()).isEqualTo(tenant);
            assertThat(a.userId()).isNull();
            assertNoSecrets(String.valueOf(a.oldValue()) + a.newValue());
        });
        assertNoSecrets(allLogs());
        assertThat(allLogs()).contains("Imported: tenant=" + tenant);
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    @DisplayName("drugi start (także ze zmienionym env) nie zmienia wiersza ani flagi i nie duplikuje")
    void secondStartChangesNothing() {
        UUID tenant = fx.newTenant("BE-331 twice");
        importer("true", env(tenant.toString())).importConfiguration();
        String before = rowAsText(tenant);
        Mockito.reset(auditLogService);

        ElevenLabsPocProperties changed = env(tenant.toString());
        changed.setApiKey("sk_other_key");
        changed.setToolSecret("another-tool-secret-0123456789abcdef");

        assertThat(importer("true", changed).importConfiguration())
                .isEqualTo(VoicebotLegacyImporter.Outcome.ALREADY_CONFIGURED);
        assertThat(rows(tenant)).isEqualTo(1);
        assertThat(rowAsText(tenant)).isEqualTo(before);
        Mockito.verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("istniejąca (niepełna) konfiguracja: nic się nie zmienia, cofnięte uprawnienie AI zostaje cofnięte")
    void existingConfigurationIsNeverOverwritten() {
        UUID tenant = fx.newTenant("BE-331 existing");
        seed.update("INSERT INTO tenant_voicebot_config (tenant_id, agent_id) VALUES (?, 'agent_panel')", tenant);
        String before = rowAsText(tenant);

        assertThat(importer("true", env(tenant.toString())).importConfiguration())
                .isEqualTo(VoicebotLegacyImporter.Outcome.ALREADY_CONFIGURED);

        assertThat(rowAsText(tenant)).isEqualTo(before);
        assertThat(aiAgents(tenant)).isFalse();
    }

    @ParameterizedTest(name = "flaga \"{0}\"")
    @CsvSource({"false", "''", "yes", "1"})
    @DisplayName("flaga inna niż true: nic (także przy pełnym env)")
    void disabledFlagDoesNothing(String flag) {
        UUID tenant = fx.newTenant("BE-331 off");

        assertThat(importer(flag, env(tenant.toString())).importConfiguration())
                .isEqualTo(VoicebotLegacyImporter.Outcome.DISABLED);

        assertThat(rows(tenant)).isZero();
        assertThat(aiAgents(tenant)).isFalse();
    }

    @Test
    @DisplayName("bez sekretu webhooka: import przechodzi, sekret pusty")
    void webhookSecretIsOptional() {
        UUID tenant = fx.newTenant("BE-331 no webhook");
        ElevenLabsPocProperties env = env(tenant.toString());
        env.setWebhookSecret("  ");

        assertThat(importer("true", env).importConfiguration()).isEqualTo(VoicebotLegacyImporter.Outcome.IMPORTED);
        assertThat(seed.queryForObject(
                "SELECT webhook_secret_encrypted FROM tenant_voicebot_config WHERE tenant_id = ?", String.class,
                tenant)).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "tenantId|", "tenantId|not-a-uuid", "agentId|", "agentId|has space", "agentId|https://x.io/agents/agent_1",
            "agentId|agent.v2", "apiKey|", "apiKey|with space",
            "toolSecret|", "toolSecret|too-short", "webhookSecret|CONTROL"})
    @DisplayName("niepełne lub błędne env: nic nie zapisane, run() nie rzuca, wartości nie trafiają do logu")
    void invalidEnvironmentImportsNothing(String field, String value) {
        UUID tenant = fx.newTenant("BE-331 invalid");
        ElevenLabsPocProperties env = env(tenant.toString());
        String bad = "CONTROL".equals(value) ? "a\u0007b-secret-value" : value;
        switch (field) {
            case "tenantId" -> env.setTenantId(bad);
            case "agentId" -> env.setAgentId(bad);
            case "apiKey" -> env.setApiKey(bad);
            case "toolSecret" -> env.setToolSecret(bad);
            default -> env.setWebhookSecret(bad);
        }
        VoicebotLegacyImporter importer = importer("true", env);

        importer.run(new DefaultApplicationArguments());

        assertThat(importer.importConfiguration()).isEqualTo(VoicebotLegacyImporter.Outcome.INVALID_ENVIRONMENT);
        assertThat(rows(tenant)).isZero();
        assertThat(aiAgents(tenant)).isFalse();
        assertThat(allLogs()).contains("Nothing imported, missing or invalid");
        assertNoSecrets(allLogs());
        if (bad != null) {
            assertThat(allLogs()).doesNotContain(bad);
        }
    }

    @Test
    @DisplayName("nieistniejący tenant: nic, bez wyjątku")
    void unknownTenant() {
        UUID unknown = UUID.randomUUID();

        assertThat(importer("true", env(unknown.toString())).importConfiguration())
                .isEqualTo(VoicebotLegacyImporter.Outcome.TENANT_NOT_FOUND);
        assertThat(rows(unknown)).isZero();
    }

    @Test
    @DisplayName("błąd bazy: FAILED bez wyjątku, uprawnienie AI cofnięte razem z transakcją")
    void failureRollsBackEverything() {
        UUID tenant = fx.newTenant("BE-331 rollback");
        ApplicationEventPublisher ignored = event -> { };
        TenantVoicebotConfigRepository failing = Mockito.mock(TenantVoicebotConfigRepository.class);
        when(failing.findByTenantId(tenant)).thenReturn(Optional.empty());
        when(failing.save(any(TenantVoicebotConfig.class)))
                .thenThrow(new IllegalStateException("boom " + API_KEY));
        VoicebotLegacyImporter importer = new VoicebotLegacyImporter("true", env(tenant.toString()), failing,
                tenantService, auditLogService, JSON, fx.bean(PlatformTransactionManager.class));

        assertThat(importer.importConfiguration()).isEqualTo(VoicebotLegacyImporter.Outcome.FAILED);

        assertThat(aiAgents(tenant)).isFalse();
        Mockito.verifyNoInteractions(auditLogService);
        assertThat(allLogs()).contains("error=IllegalStateException, cause=IllegalStateException, sqlState=null");
        assertNoSecrets(allLogs());
    }

    @Test
    @DisplayName("dwie instancje startują razem: dokładnie jeden wiersz, przegrana kończy się ALREADY_CONFIGURED")
    void concurrentStartsCreateOneRow() throws Exception {
        UUID tenant = fx.newTenant("BE-331 race");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection blocker = DriverManager.getConnection(
                com.contactcenter.support.PostgresTestDatabase.jdbcUrl(), "cc_test", "cc_test")) {
            blocker.setAutoCommit(false);
            // holds the tenant row, so both importers get past "no configuration yet" and then wait
            try (PreparedStatement lock = blocker.prepareStatement(
                    "SELECT 1 FROM tenant WHERE tenant_id = ? FOR UPDATE")) {
                lock.setObject(1, tenant);
                lock.executeQuery();
            }
            Future<VoicebotLegacyImporter.Outcome> first =
                    pool.submit(() -> importer("true", env(tenant.toString())).importConfiguration());
            Future<VoicebotLegacyImporter.Outcome> second =
                    pool.submit(() -> importer("true", env(tenant.toString())).importConfiguration());
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(4)).until(() ->
                    seed.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                            + "AND usename = 'be331_voicebot_role'", Integer.class) == 2);
            blocker.commit();

            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(
                    VoicebotLegacyImporter.Outcome.IMPORTED, VoicebotLegacyImporter.Outcome.ALREADY_CONFIGURED);
        } finally {
            pool.shutdownNow();
            // no leftover thread may keep logging into the next test's appender
            org.junit.jupiter.api.Assertions.assertTrue(pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertThat(rows(tenant)).isEqualTo(1);
    }

    @Test
    @DisplayName("wyścig przy już nadanym uprawnieniu AI (brak blokady wiersza tenanta): jeden wiersz, logi bez sekretów")
    void concurrentStartsWithAiAgentsAlreadyEnabled() throws Exception {
        UUID tenant = fx.newTenant("BE-331 race granted");
        seed.update("UPDATE tenant SET ai_agents_enabled = true WHERE tenant_id = ?", tenant);
        // both importers pass the "no configuration" check before either inserts
        CyclicBarrier bothChecked = new CyclicBarrier(2);
        TenantVoicebotConfigRepository synced = Mockito.mock(TenantVoicebotConfigRepository.class);
        when(synced.findByTenantId(tenant)).thenAnswer(i -> {
            var result = repository.findByTenantId(tenant);
            bothChecked.await(10, TimeUnit.SECONDS);
            return result;
        });
        when(synced.save(any(TenantVoicebotConfig.class)))
                .thenAnswer(i -> repository.save(i.<TenantVoicebotConfig>getArgument(0)));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<VoicebotLegacyImporter.Outcome> start = () ->
                    new VoicebotLegacyImporter("true", env(tenant.toString()), synced, tenantService, auditLogService,
                            JSON, fx.bean(PlatformTransactionManager.class)).importConfiguration();
            Future<VoicebotLegacyImporter.Outcome> first = pool.submit(start);
            Future<VoicebotLegacyImporter.Outcome> second = pool.submit(start);

            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(
                    VoicebotLegacyImporter.Outcome.IMPORTED, VoicebotLegacyImporter.Outcome.ALREADY_CONFIGURED);
        } finally {
            pool.shutdownNow();
            // no leftover thread may keep logging into the next test's appender
            org.junit.jupiter.api.Assertions.assertTrue(pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS));
        }
        assertThat(rows(tenant)).isEqualTo(1);
        // the loser's constraint violation is logged by Hibernate: it must be captured and free of secrets
        assertThat(logs.list).anyMatch(e -> e.getLoggerName().startsWith("org.hibernate"));
        assertNoSecrets(allLogs());
    }

    @Test
    @DisplayName("tenant INACTIVE: nic nie zapisane, WARN")
    void inactiveTenantIsSkipped() {
        UUID tenant = fx.newTenant("BE-331 inactive");
        seed.update("UPDATE tenant SET status = 'INACTIVE' WHERE tenant_id = ?", tenant);

        assertThat(importer("true", env(tenant.toString())).importConfiguration())
                .isEqualTo(VoicebotLegacyImporter.Outcome.TENANT_INACTIVE);

        assertThat(rows(tenant)).isZero();
        assertThat(aiAgents(tenant)).isFalse();
        assertThat(allLogs()).contains("is INACTIVE");
        Mockito.verifyNoInteractions(auditLogService);
    }

    @ParameterizedTest(name = "flaga \"{0}\"")
    @CsvSource({"1", "yes", "ture"})
    @DisplayName("nierozpoznana wartość flagi: WARN, nic nie zaimportowane")
    void unrecognisedFlagWarns(String flag) {
        importer(flag, new ElevenLabsPocProperties()).run(new DefaultApplicationArguments());

        assertThat(logs.list).filteredOn(e -> e.getFormattedMessage().contains("unrecognised value")).singleElement()
                .extracting(ILoggingEvent::getLevel).isEqualTo(Level.WARN);
    }

    @Test
    @DisplayName("włączona flaga: WARN przy każdym starcie, także gdy konfiguracja już istnieje")
    void enabledFlagWarnsOnEveryStart() {
        UUID tenant = fx.newTenant("BE-331 flag warn");
        VoicebotLegacyImporter importer = importer("true", env(tenant.toString()));

        importer.run(new DefaultApplicationArguments());
        importer.run(new DefaultApplicationArguments());

        assertThat(logs.list).filteredOn(e -> e.getFormattedMessage().contains("set it back to false"))
                .hasSize(2).allMatch(e -> e.getLevel() == Level.WARN);
    }

    @ParameterizedTest(name = "rola={0}")
    @CsvSource({"true", "false"})
    @DisplayName("enableAiAgentsForLegacyImport odrzuca kontekst z użytkownikiem lub rolą")
    void systemGrantRefusesUserContext(boolean role) {
        UUID tenant = fx.newTenant("BE-331 user context");
        TenantContext.setTenantId(tenant);
        if (role) {
            TenantContext.setUserRole("SUPER_ADMIN");
        } else {
            TenantContext.setUserId(UUID.randomUUID());
        }

        assertThatThrownBy(() -> tenantService.enableAiAgentsForLegacyImport(tenant))
                .isInstanceOf(IllegalStateException.class);

        assertThat(aiAgents(tenant)).isFalse();
    }

    @Test
    @DisplayName("jedynym wywołującym enableAiAgentsForLegacyImport w kodzie produkcyjnym jest importer")
    void importerIsTheOnlyCallerOfTheSystemGrant() throws java.io.IOException {
        try (var sources = Files.walk(Path.of("src/main/java"))) {
            List<String> users = sources.filter(p -> p.toString().endsWith(".java")).filter(p -> {
                try {
                    return Files.readString(p).contains("enableAiAgentsForLegacyImport");
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).map(p -> p.getFileName().toString()).toList();

            assertThat(users).containsExactlyInAnyOrder(
                    "TenantService.java", "TenantServiceImpl.java", "VoicebotLegacyImporter.java");
        }
    }

    @Test
    @DisplayName("zaimportowaną konfigurację akceptują uwierzytelnienia tras per tenant (escalate i post-call)")
    void perTenantAuthenticatorsAcceptImportedConfiguration() throws Exception {
        UUID tenant = fx.newTenant("BE-331 auth");
        UUID other = fx.newTenant("BE-331 auth other");
        importer("true", env(tenant.toString())).importConfiguration();

        VoicebotConfigProvider provider = Mockito.mock(VoicebotConfigProvider.class);
        when(provider.find(tenant)).thenAnswer(i -> {
            TenantContext.setTenantId(tenant);
            try {
                return repository.findByTenantId(tenant).map(VoicebotRuntimeConfig::from);
            } finally {
                TenantContext.clear();
            }
        });
        VoicebotKnownTenants known = Mockito.mock(VoicebotKnownTenants.class);
        VoicebotWebhookAuthenticator authenticator =
                new VoicebotWebhookAuthenticator(provider, known, new SimpleMeterRegistry());

        assertThat(authenticator.authenticateTool(tenant.toString(), TOOL_SECRET)).isTrue();
        assertThat(authenticator.authenticateTool(tenant.toString(), TOOL_SECRET + "x")).isFalse();
        assertThat(authenticator.authenticateTool(other.toString(), TOOL_SECRET)).isFalse();

        byte[] body = "{\"type\":\"post_call_transcription\"}".getBytes(StandardCharsets.UTF_8);
        long t = Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
        String header = "t=" + t + ",v0=" + HexFormat.of().formatHex(mac.doFinal(body));
        var verifier = authenticator.postCallVerifier(tenant.toString());
        assertThat(verifier.secretMissing()).isFalse();
        assertThat(verifier.verify(header, body)).isTrue();
        assertThat(authenticator.postCallVerifier(other.toString()).verify(header, body)).isFalse();
        assertThat(repository.findByTenantId(tenant).map(VoicebotRuntimeConfig::from).orElseThrow()
                .webhookSecret()).isEqualTo(WEBHOOK_SECRET);
    }

    @Test
    @DisplayName("WARN o wycofaniu env: jeden na start, same nazwy zmiennych (także przy wyłączonym imporcie)")
    void deprecationWarningListsNamesOnly() {
        UUID tenant = fx.newTenant("BE-331 warn");

        importer("false", env(tenant.toString())).run(new DefaultApplicationArguments());

        List<ILoggingEvent> warnings = logs.list.stream()
                .filter(e -> e.getFormattedMessage().contains("DEPRECATED")).toList();
        assertThat(warnings).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getFormattedMessage()).contains("ELEVENLABS_API_KEY", "ELEVENLABS_TOOL_SECRET",
                    "ELEVENLABS_POC_TENANT_ID").doesNotContain(AGENT_ID, tenant.toString());
        });
        assertNoSecrets(allLogs());
    }

    @Test
    @DisplayName("bez zmiennych ELEVENLABS_*: start czysty, żadnych ostrzeżeń")
    void noEnvironmentNoWarning() {
        importer("false", new ElevenLabsPocProperties()).run(new DefaultApplicationArguments());

        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(m -> m.contains("VoicebotLegacyImport"));
    }
}
