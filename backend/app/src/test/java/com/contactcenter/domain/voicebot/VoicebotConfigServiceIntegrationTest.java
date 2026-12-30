package com.contactcenter.domain.voicebot;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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

import java.util.ArrayList;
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

/**
 * BE-321 on a REAL Hibernate + PostgreSQL (Testcontainers, full Flyway chain, repository as a restricted login role with
 * RLS): the service end to end - encrypted storage, secrets absent from responses/logs/audit, tenant isolation,
 * optimistic locking (sequential and a real two-thread race), the enable gate and the hard delete.
 */
@DisplayName("BE-321: VoicebotConfigService (prawdziwy Hibernate + Postgres + RLS)")
class VoicebotConfigServiceIntegrationTest {

    private static final String API_KEY = "sk_IT_PLAINTEXT_API_KEY_a1b2c3d4e5f6";
    private static final String NEW_API_KEY = "sk_IT_ROTATED_API_KEY_9z8y7x6w5v4u";
    private static final String AGENT = "agent_it_0123456789";

    @Component
    static class EventCollector {
        final List<VoicebotConfigChangedEvent> events = new ArrayList<>();

        @EventListener
        void on(VoicebotConfigChangedEvent event) {
            events.add(event);
        }
    }

    /** As in production: {@code @Repository} exceptions are translated to Spring's DataAccessException. */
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
        TenantService tenantService(jakarta.persistence.EntityManagerFactory entityManagerFactory) throws Exception {
            return realTenantService(entityManagerFactory);
        }

        @org.springframework.context.annotation.Bean
        AuditLogService auditLogService() {
            return Mockito.mock(AuditLogService.class);
        }

        @org.springframework.context.annotation.Bean
        VoicebotConfigServiceImpl voicebotConfigService(TenantVoicebotConfigRepository repository,
                                                        TenantService tenantService, AuditLogService auditLogService,
                                                        ObjectMapper objectMapper) {
            return new VoicebotConfigServiceImpl(repository, tenantService, auditLogService, objectMapper,
                    "https://cc.example.com", (Integer) null, new org.springframework.mock.env.MockEnvironment());
        }
    }

    /**
     * The REAL {@code TenantService} over a real Spring Data {@code TenantRepository} on the same persistence context:
     * its query for {@code ai_agents_enabled} runs inside the save transaction and triggers Hibernate's auto-flush,
     * which a mock never does (BE-332: every update ended as VERSION_CONFLICT). The other collaborators are unused.
     */
    private static TenantService realTenantService(jakarta.persistence.EntityManagerFactory emf) throws Exception {
        Object repository = new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(
                org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(emf))
                .getRepository((Class) Class.forName("com.contactcenter.domain.tenant.TenantRepository"));
        java.lang.reflect.Constructor<?> constructor =
                Class.forName("com.contactcenter.domain.tenant.TenantServiceImpl").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object[] arguments = java.util.Arrays.stream(constructor.getParameterTypes())
                .map(type -> type.isInstance(repository) ? repository : Mockito.mock(type))
                .toArray();
        return (TenantService) constructor.newInstance(arguments);
    }

    private static void allowAiAgents(UUID tenant, boolean allowed) {
        seed.update("UPDATE tenant SET ai_agents_enabled = ? WHERE tenant_id = ?", allowed, tenant);
    }

    /** A tenant with the platform permission "AI agents". */
    private static UUID newTenant(String name) {
        UUID tenant = fx.newTenant(name);
        allowAiAgents(tenant, true);
        return tenant;
    }

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static VoicebotConfigService service;
    private static AuditLogService auditLogService;
    private static EventCollector events;
    private static EncryptedStringConverter converter;
    private static final ObjectMapper JSON = JsonMappers.legacy();

    private ListAppender<ILoggingEvent> logs;
    private Logger rootOfApp;
    private Level previousLevel;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be321_voicebot_role",
                new Class<?>[]{TenantVoicebotConfigRepository.class, EventCollector.class, Wiring.class},
                "tenant_voicebot_config", "app_user");
        seed = fx.seed();
        service = fx.bean(VoicebotConfigService.class);
        auditLogService = fx.bean(AuditLogService.class);
        events = fx.bean(EventCollector.class);
        converter = new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    @BeforeEach
    void setUp() {
        events.events.clear();
        Mockito.reset(auditLogService);
        rootOfApp = (Logger) LoggerFactory.getLogger("com.contactcenter");
        previousLevel = rootOfApp.getLevel();
        rootOfApp.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        rootOfApp.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        rootOfApp.detachAppender(logs);
        rootOfApp.setLevel(previousLevel);
        TenantContext.clear();
    }

    private static void as(UUID tenant, UUID user) {
        TenantContext.clear();
        TenantContext.setTenantId(tenant);
        if (user != null) {
            TenantContext.setUserId(user);
        }
    }

    private static UUID newAdmin(UUID tenant) {
        UUID user = UUID.randomUUID();
        seed.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'ADMIN', ?, ?)",
                user, tenant, "be321-" + user + "@example.test", "x".repeat(60));
        return user;
    }

    private static VoicebotConfigRequest request(boolean enabled, String agentId, String apiKey, Integer limit, Long version) {
        return new VoicebotConfigRequest(enabled, "EU", agentId, apiKey, limit, limit == null ? Boolean.TRUE : null, version);
    }

    private static void giveToolSecret(UUID tenant) {
        // BE-322 will do this through the service; here the digest is set directly to reach "complete"
        seed.update("UPDATE tenant_voicebot_config SET tool_secret_sha256 = decode(repeat('ab', 32), 'hex'), "
                + "tool_secret_rotated_at = now() WHERE tenant_id = ?", tenant);
    }

    private static Map<String, Object> row(UUID tenant) {
        return seed.queryForMap("SELECT * FROM tenant_voicebot_config WHERE tenant_id = ?", tenant);
    }

    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("stan pusty, zapis, odczyt: klucz szyfrowany w bazie, odpowiedź/logi/audyt bez klucza; updated_by i updated_at ustawia serwis")
    void lifecycleAndSecretsNeverLeak() throws Exception {
        UUID tenant = newTenant("BE-321 lifecycle");
        UUID admin = newAdmin(tenant);
        as(tenant, admin);

        VoicebotConfigResponse empty = service.get(tenant);
        assertThat(empty.configured()).isFalse();
        assertThat(empty.status()).isEqualTo("NOT_CONFIGURED");
        assertThat(empty.version()).isNull();

        VoicebotConfigResponse created = service.save(tenant, request(false, AGENT, API_KEY, 4, null));
        VoicebotConfigResponse read = service.get(tenant);

        assertThat(created.configured()).isTrue();
        assertThat(created.version()).isZero();
        assertThat(created.region()).isEqualTo("EU");
        assertThat(created.apiKeyConfigured()).isTrue();
        assertThat(created.toolSecretConfigured()).isFalse();
        assertThat(created.warnings()).contains("TOOL_SECRET_MISSING", "WEBHOOK_SECRET_MISSING");
        assertThat(created.updatedBy()).isEqualTo(admin);
        assertThat(created.updatedAt()).isNotNull();
        assertThat(read.agentId()).isEqualTo(AGENT);
        assertThat(read.maxConcurrentCalls()).isEqualTo(4);
        assertThat(read.toolSaveDataUrl())
                .isEqualTo("https://cc.example.com/api/webhooks/elevenlabs/tools/" + tenant + "/save-data");
        assertThat(read.toolEscalateUrl())
                .isEqualTo("https://cc.example.com/api/webhooks/elevenlabs/tools/" + tenant + "/escalate");

        // encrypted at rest, decryptable with the converter
        Map<String, Object> stored = row(tenant);
        String column = (String) stored.get("api_key_encrypted");
        assertThat(column).isNotEqualTo(API_KEY).doesNotContain(API_KEY, "PLAINTEXT");
        assertThat(converter.convertToEntityAttribute(column)).isEqualTo(API_KEY);
        assertThat(stored.get("updated_by")).isEqualTo(admin);

        // no secret in any response, log line or audit entry
        String json = JSON.writeValueAsString(created) + JSON.writeValueAsString(read) + JSON.writeValueAsString(empty);
        assertThat(json).doesNotContain(API_KEY, "PLAINTEXT", column);
        String log = logs.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", (a, b) -> a + "\n" + b);
        assertThat(log).doesNotContain(API_KEY, "PLAINTEXT", column);
        assertThat(log).contains("[VoicebotConfig] Saved");

        ArgumentCaptor<AuditLogEvent> audit = ArgumentCaptor.forClass(AuditLogEvent.class);
        org.mockito.Mockito.verify(auditLogService).publishAuditEvent(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("VOICEBOT_CONFIG_CREATED");
        assertThat(audit.getValue().newValue()).contains("\"changedSecrets\":[\"apiKey\"]")
                .doesNotContain(API_KEY, "PLAINTEXT", column);
        assertThat(events.events).extracting(VoicebotConfigChangedEvent::tenantId).containsOnly(tenant);
    }

    @Test
    @DisplayName("PUT bez apiKey zachowuje klucz; zmiana regionu wymaga klucza; nowy klucz go zastępuje; limit 0/null zapisany")
    void keyKeptAndLimitSemantics() {
        UUID tenant = newTenant("BE-321 keep key");
        as(tenant, null);
        VoicebotConfigResponse v0 = service.save(tenant, request(false, AGENT, API_KEY, 0, null));
        assertThat(v0.maxConcurrentCalls()).isZero();

        assertThatThrownBy(() -> service.save(tenant, new VoicebotConfigRequest(false, "SG", AGENT, null, null, true, 0L)))
                .isInstanceOfSatisfying(VoicebotConfigValidationException.class,
                        e -> assertThat(e.getErrors()).containsOnlyKeys("apiKey"));
        assertThat(row(tenant).get("region")).isEqualTo("EU");

        VoicebotConfigResponse v1 = service.save(tenant, new VoicebotConfigRequest(false, "EU", AGENT, null, null, true, 0L));
        assertThat(v1.version()).isEqualTo(1L);
        assertThat(v1.region()).isEqualTo("EU");
        assertThat(v1.maxConcurrentCalls()).isNull();
        assertThat(converter.convertToEntityAttribute((String) row(tenant).get("api_key_encrypted"))).isEqualTo(API_KEY);

        VoicebotConfigResponse v2 = service.save(tenant,
                new VoicebotConfigRequest(false, "SG", AGENT, NEW_API_KEY, 5, null, 1L));
        assertThat(v2.region()).isEqualTo("SG");
        assertThat(converter.convertToEntityAttribute((String) row(tenant).get("api_key_encrypted"))).isEqualTo(NEW_API_KEY);
        assertThat(row(tenant).get("max_concurrent_calls")).isEqualTo(5);
    }

    @Test
    @DisplayName("BE-332: PUT istniejącej konfiguracji z aktualną wersją przechodzi (prawdziwy TenantService), także włączenie i wyłączenie; nieaktualna nadal 409")
    void updateOfAnExistingConfigurationSucceedsWithTheCurrentVersion() {
        UUID tenant = newTenant("BE-332 update");
        as(tenant, null);
        service.save(tenant, request(false, AGENT, API_KEY, 2, null));
        giveToolSecret(tenant);

        VoicebotConfigResponse enabled = service.save(tenant, request(true, AGENT, null, 1, 0L));
        assertThat(enabled.version()).isEqualTo(1L);
        assertThat(enabled.aiAgentsAllowed()).isTrue();
        VoicebotConfigResponse disabled = service.save(tenant, request(false, AGENT, NEW_API_KEY, 5, 1L));
        assertThat(disabled.version()).isEqualTo(2L);

        assertThatThrownBy(() -> service.save(tenant, request(false, AGENT, null, 9, 1L)))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));
        assertThat(row(tenant).get("version")).isEqualTo(2L);
        assertThat(row(tenant).get("max_concurrent_calls")).isEqualTo(5);
    }

    @Test
    @DisplayName("izolacja tenantów: B nie widzi konfiguracji A, nie zmieni ani nie usunie jej; id cudzego tenanta w serwisie -> CrossTenantAccessException")
    void tenantIsolation() {
        UUID tenantA = newTenant("BE-321 iso A");
        UUID tenantB = newTenant("BE-321 iso B");
        as(tenantA, null);
        service.save(tenantA, request(false, AGENT, API_KEY, 2, null));

        as(tenantB, null);
        assertThat(service.get(tenantB).configured()).isFalse();
        assertThat(service.delete(tenantB, 0L)).isFalse();
        assertThatThrownBy(() -> service.get(tenantA)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> service.save(tenantA, request(false, "agent_evil", "sk_evil_key_0123456789", 1, 0L)))
                .isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> service.delete(tenantA, 0L)).isInstanceOf(CrossTenantAccessException.class);

        VoicebotConfigResponse b = service.save(tenantB, request(false, "agent_b", "sk_b_key_0123456789ab", 9, null));
        assertThat(b.agentId()).isEqualTo("agent_b");

        as(tenantA, null);
        VoicebotConfigResponse a = service.get(tenantA);
        assertThat(a.agentId()).isEqualTo(AGENT);
        assertThat(a.maxConcurrentCalls()).isEqualTo(2);
        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id IN (?, ?)",
                Integer.class, tenantA, tenantB)).isEqualTo(2);
    }

    @Test
    @DisplayName("blokada optymistyczna: PUT ze starą wersją (świeżo wczytana encja) -> VERSION_CONFLICT, wartość pierwszego zapisu zostaje")
    void staleVersionConflict() {
        UUID tenant = newTenant("BE-321 stale");
        as(tenant, null);
        service.save(tenant, request(false, AGENT, API_KEY, 1, null));

        service.save(tenant, request(false, AGENT, null, 10, 0L));
        assertThatThrownBy(() -> service.save(tenant, request(false, AGENT, null, 99, 0L)))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.VERSION_CONFLICT));
        assertThatThrownBy(() -> service.save(tenant, request(false, AGENT, null, 99, null)))
                .isInstanceOf(VoicebotConfigConflictException.class);

        assertThat(service.get(tenant).maxConcurrentCalls()).isEqualTo(10);
        assertThat(service.get(tenant).version()).isEqualTo(1L);
    }

    @Test
    @DisplayName("dwa równoległe PUT z tą samą wersją (dwa wątki, prawdziwe transakcje): dokładnie jeden sukces i jeden 409")
    void parallelSaveSameVersion() throws Exception {
        UUID tenant = newTenant("BE-321 race");
        as(tenant, null);
        service.save(tenant, request(false, AGENT, API_KEY, 1, null));

        for (int round = 0; round < 5; round++) {
            long version = service.get(tenant).version();
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            try {
                List<Future<String>> results = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    // distinct from every stored value: an unchanged entity is a no-op (no UPDATE, no version bump)
                    int limit = 100 + round * 10 + i;
                    Callable<String> task = () -> {
                        as(tenant, null);
                        try {
                            go.await();
                            service.save(tenant, request(false, AGENT, null, limit, version));
                            return "OK";
                        } catch (VoicebotConfigConflictException e) {
                            return e.getCode().name();
                        } finally {
                            TenantContext.clear();
                        }
                    };
                    results.add(pool.submit(task));
                }
                go.countDown();
                List<String> outcomes = new ArrayList<>();
                for (Future<String> f : results) {
                    try {
                        outcomes.add(f.get());
                    } catch (ExecutionException e) {
                        throw new AssertionError("unexpected failure in round " + round, e.getCause());
                    }
                }
                assertThat(outcomes).as("round %d", round).containsExactlyInAnyOrder("OK", "VERSION_CONFLICT");
            } finally {
                pool.shutdownNow();
            }
            assertThat(service.get(tenant).version()).isEqualTo(version + 1);
        }
    }

    @Test
    @DisplayName("enabled=true: bez kompletnej konfiguracji i bez uprawnienia platformy -> 409 (kody), z kompletną i uprawnieniem zapis przechodzi przez CHECK bazy")
    void enableGate() {
        UUID tenant = newTenant("BE-321 enable");
        as(tenant, null);

        assertThatThrownBy(() -> service.save(tenant, request(true, AGENT, API_KEY, 1, null)))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.CONFIGURATION_INCOMPLETE));
        assertThat(service.get(tenant).configured()).isFalse();

        service.save(tenant, request(false, AGENT, API_KEY, 1, null));
        giveToolSecret(tenant);

        allowAiAgents(tenant, false);
        assertThatThrownBy(() -> service.save(tenant, request(true, AGENT, null, 1, 0L)))
                .isInstanceOfSatisfying(VoicebotConfigConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(VoicebotConfigConflictException.Code.AI_AGENTS_NOT_ALLOWED));
        assertThat(service.get(tenant).aiAgentsAllowed()).isFalse();

        allowAiAgents(tenant, true);
        VoicebotConfigResponse enabled = service.save(tenant, request(true, AGENT, null, 1, 0L));
        assertThat(enabled.enabled()).isTrue();
        assertThat(enabled.status()).isEqualTo("ACTIVE");
        assertThat(enabled.toolSecretConfigured()).isTrue();
        assertThat(row(tenant).get("enabled")).isEqualTo(true);

        // permission revoked later: the status shows it, disabling still works
        allowAiAgents(tenant, false);
        assertThat(service.get(tenant).status()).isEqualTo("NOT_ALLOWED");
        assertThat(service.save(tenant, request(false, AGENT, null, 1, enabled.version())).enabled()).isFalse();
    }

    @Test
    @DisplayName("DELETE: twarde usunięcie wiersza z sekretami, audyt VOICEBOT_CONFIG_DELETED bez sekretów, zdarzenie inwalidacji; powtórka idempotentna")
    void hardDelete() {
        UUID tenant = newTenant("BE-321 delete");
        as(tenant, null);
        service.save(tenant, request(false, AGENT, API_KEY, 1, null));
        events.events.clear();
        Mockito.reset(auditLogService);

        assertThatThrownBy(() -> service.delete(tenant, 7L)).isInstanceOf(VoicebotConfigConflictException.class);
        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenant)).as("stale version deletes nothing").isEqualTo(1);
        assertThat(events.events).isEmpty();
        assertThat(service.delete(tenant, 0L)).isTrue();

        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenant)).isZero();
        assertThat(service.get(tenant).configured()).isFalse();
        assertThat(events.events).extracting(VoicebotConfigChangedEvent::tenantId).containsExactly(tenant);
        ArgumentCaptor<AuditLogEvent> audit = ArgumentCaptor.forClass(AuditLogEvent.class);
        org.mockito.Mockito.verify(auditLogService).publishAuditEvent(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo("VOICEBOT_CONFIG_DELETED");
        assertThat(audit.getValue().oldValue()).doesNotContain(API_KEY, "PLAINTEXT");

        assertThat(service.delete(tenant, 0L)).isFalse();
        // re-creation after deletion starts again at version 0 with no version required
        assertThat(service.save(tenant, request(false, AGENT, API_KEY, 1, null)).version()).isZero();
    }

    @Test
    @DisplayName("L1: PUT bez zmian na prawdziwej bazie: wersja i updated_at bez zmian, brak audytu i zdarzenia inwalidacji")
    void noOpSaveLeavesNoTrace() {
        UUID tenant = newTenant("BE-321 noop");
        as(tenant, null);
        VoicebotConfigResponse created = service.save(tenant, request(false, AGENT, API_KEY, 3, null));
        Object updatedAt = row(tenant).get("updated_at");
        events.events.clear();
        Mockito.reset(auditLogService);

        VoicebotConfigResponse again = service.save(tenant, request(false, AGENT, API_KEY, 3, created.version()));

        assertThat(again.version()).isEqualTo(created.version());
        assertThat(row(tenant).get("updated_at")).isEqualTo(updatedAt);
        assertThat(events.events).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(auditLogService);
    }

    @Test
    @DisplayName("błąd walidacji nie zostawia śladu w bazie ani w audycie")
    void validationLeavesNoTrace() {
        UUID tenant = newTenant("BE-321 invalid");
        as(tenant, null);

        assertThatThrownBy(() -> service.save(tenant, new VoicebotConfigRequest(false, "MARS", AGENT, "   ", 1001, null, null)))
                .isInstanceOfSatisfying(VoicebotConfigValidationException.class,
                        e -> assertThat(e.getErrors()).containsOnlyKeys("region", "apiKey", "maxConcurrentCalls"));

        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenant)).isZero();
        org.mockito.Mockito.verifyNoInteractions(auditLogService);
        assertThat(events.events).isEmpty();
    }
}
