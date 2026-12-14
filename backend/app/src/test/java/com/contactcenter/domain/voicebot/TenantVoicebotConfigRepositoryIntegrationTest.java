package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.exception.CrossTenantAccessException;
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
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BE-319 on a REAL Hibernate + PostgreSQL (Testcontainers, full Flyway chain) with the repository running as a
 * restricted login role (RLS enforced, no BYPASSRLS): hydration, encrypted columns, {@code @Version}, RLS isolation,
 * the GUC contract (22P02 on a reused connection) and cache invalidation events on every writer.
 */
@DisplayName("BE-319: TenantVoicebotConfigRepository (prawdziwy Hibernate + Postgres + RLS)")
class TenantVoicebotConfigRepositoryIntegrationTest {

    private static final String API_KEY = "sk_PLAINTEXT_API_KEY_123";
    private static final String WEBHOOK_SECRET = "wsec_PLAINTEXT_WEBHOOK_456";

    /** Collects the invalidation events published by the repository. */
    @Component
    static class EventCollector {
        final List<VoicebotConfigChangedEvent> events = new ArrayList<>();

        @EventListener
        void on(VoicebotConfigChangedEvent event) {
            events.add(event);
        }
    }

    /** As in production (Boot): {@code @Repository} exceptions are translated to Spring's DataAccessException. */
    @org.springframework.context.annotation.Configuration
    static class ExceptionTranslation {
        @org.springframework.context.annotation.Bean
        static org.springframework.dao.annotation.PersistenceExceptionTranslationPostProcessor translator() {
            return new org.springframework.dao.annotation.PersistenceExceptionTranslationPostProcessor();
        }

        /** In production the EntityManagerFactory bean is a translator itself; here the factory is registered bare. */
        @org.springframework.context.annotation.Bean
        org.springframework.dao.support.PersistenceExceptionTranslator hibernateTranslator() {
            return new org.springframework.orm.jpa.vendor.HibernateJpaDialect();
        }
    }

    /** Real AFTER_COMMIT wiring: the production publisher on top of mocked provider/bus. */
    @org.springframework.context.annotation.Configuration
    static class InvalidationWiring {
        @org.springframework.context.annotation.Bean
        VoicebotConfigProvider provider() {
            return org.mockito.Mockito.mock(VoicebotConfigProvider.class);
        }

        @org.springframework.context.annotation.Bean
        com.contactcenter.infrastructure.cache.CacheInvalidationBus bus() {
            return org.mockito.Mockito.mock(com.contactcenter.infrastructure.cache.CacheInvalidationBus.class);
        }

        @org.springframework.context.annotation.Bean
        VoicebotConfigInvalidationPublisher publisher(VoicebotConfigProvider provider,
                                                      com.contactcenter.infrastructure.cache.CacheInvalidationBus bus) {
            return new VoicebotConfigInvalidationPublisher(provider, bus);
        }
    }

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static TenantVoicebotConfigRepository repository;
    private static EventCollector events;
    private static EncryptedStringConverter converter;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be319_voicebot_role",
                new Class<?>[]{TenantVoicebotConfigRepository.class, EventCollector.class, ExceptionTranslation.class, InvalidationWiring.class},
                "tenant_voicebot_config");
        seed = fx.seed();
        repository = fx.bean(TenantVoicebotConfigRepository.class);
        events = fx.bean(EventCollector.class);
        converter = new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    @BeforeEach
    void resetEvents() {
        events.events.clear();
        org.mockito.Mockito.reset(fx.bean(VoicebotConfigProvider.class),
                fx.bean(com.contactcenter.infrastructure.cache.CacheInvalidationBus.class));
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    private static byte[] digest(int fill) {
        byte[] d = new byte[32];
        Arrays.fill(d, (byte) fill);
        return d;
    }

    private static TenantVoicebotConfig fullConfig(UUID tenant) {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(tenant);
        c.setRegion(VoicebotRegion.EU);
        c.setAgentId("agent_" + tenant.toString().substring(0, 8));
        c.setApiKey(API_KEY);
        c.setWebhookSecret(WEBHOOK_SECRET);
        c.setToolSecret(digest(0x5A), Instant.now());
        c.setMaxConcurrentCalls(4);
        c.setEnabled(true);
        return c;
    }

    private TenantVoicebotConfig saveAs(UUID tenant, TenantVoicebotConfig config) {
        TenantContext.setTenantId(tenant);
        try {
            return repository.save(config);
        } finally {
            TenantContext.clear();
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("zapis i odczyt: pola zmapowane, sekrety odszyfrowane w encji, bajty skrótu bez zmian, wersja 0")
    void roundTrip() {
        UUID tenant = fx.newTenant("BE-319 roundtrip");

        TenantVoicebotConfig saved = saveAs(tenant, fullConfig(tenant));

        assertThat(saved.getId()).isNotNull();
        TenantVoicebotConfig found = repository.findByTenantId(tenant).orElseThrow();
        assertThat(found.getTenantId()).isEqualTo(tenant);
        assertThat(found.getProvider()).isEqualTo(VoicebotProviderType.ELEVENLABS);
        assertThat(found.getRegion()).isEqualTo(VoicebotRegion.EU);
        assertThat(found.isEnabled()).isTrue();
        assertThat(found.getApiKey()).isEqualTo(API_KEY);
        assertThat(found.getWebhookSecret()).isEqualTo(WEBHOOK_SECRET);
        assertThat(found.getToolSecretSha256()).isEqualTo(digest(0x5A));
        assertThat(found.getToolSecretRotatedAt()).isNotNull();
        assertThat(found.getToolSecretPreviousSha256()).isNull();
        assertThat(found.getMaxConcurrentCalls()).isEqualTo(4);
        assertThat(found.getVersion()).isZero();
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();

        VoicebotRuntimeConfig runtime = VoicebotRuntimeConfig.from(found);
        assertThat(runtime.isComplete()).isTrue();
        assertThat(runtime.hasWebhookSecret()).isTrue();
    }

    @Test
    @DisplayName("w tabeli klucz API i sekret webhooka NIE są jawnym tekstem (AES-GCM, odszyfrowywalne konwerterem); skrót jako bytea 32 B")
    void secretsAreNotPlaintextInTheTable() {
        UUID tenant = fx.newTenant("BE-319 encrypted");
        saveAs(tenant, fullConfig(tenant));

        Map<String, Object> row = seed.queryForMap(
                "SELECT api_key_encrypted, webhook_secret_encrypted, tool_secret_sha256 "
                        + "FROM tenant_voicebot_config WHERE tenant_id = ?", tenant);
        String apiKeyColumn = (String) row.get("api_key_encrypted");
        String webhookColumn = (String) row.get("webhook_secret_encrypted");

        assertThat(apiKeyColumn).isNotEqualTo(API_KEY).doesNotContain(API_KEY, "PLAINTEXT");
        assertThat(webhookColumn).isNotEqualTo(WEBHOOK_SECRET).doesNotContain(WEBHOOK_SECRET, "PLAINTEXT");
        // IV(12) + ciphertext + tag(16) in base64 is clearly longer than the plaintext
        assertThat(Base64.getDecoder().decode(apiKeyColumn).length).isGreaterThan(12 + 16 + API_KEY.length() - 1);
        assertThat(converter.convertToEntityAttribute(apiKeyColumn)).isEqualTo(API_KEY);
        assertThat(converter.convertToEntityAttribute(webhookColumn)).isEqualTo(WEBHOOK_SECRET);
        assertThat((byte[]) row.get("tool_secret_sha256")).hasSize(32).isEqualTo(digest(0x5A));
        // random IV: the same plaintext encrypts differently each time
        assertThat(converter.convertToDatabaseColumn(API_KEY)).isNotEqualTo(apiKeyColumn);
    }

    @Test
    @DisplayName("@Version: drugi zapis z nieaktualną wersją -> ObjectOptimisticLockingFailureException; pierwszy podnosi wersję")
    void optimisticLockConflict() {
        UUID tenant = fx.newTenant("BE-319 version");
        saveAs(tenant, fullConfig(tenant));
        TenantVoicebotConfig adminA = repository.findByTenantId(tenant).orElseThrow();
        TenantVoicebotConfig adminB = repository.findByTenantId(tenant).orElseThrow();

        adminA.setMaxConcurrentCalls(10);
        TenantVoicebotConfig afterA = saveAs(tenant, adminA);
        assertThat(afterA.getVersion()).isEqualTo(1L);

        adminB.setMaxConcurrentCalls(99);
        assertThatThrownBy(() -> saveAs(tenant, adminB)).isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(repository.findByTenantId(tenant).orElseThrow().getMaxConcurrentCalls()).isEqualTo(10);
    }

    @Test
    @DisplayName("updated_at ustawia aplikacja przy każdej zmianie; created_at bez zmian; updated_by zapisany")
    void updatedAtSetByApplication() throws Exception {
        UUID tenant = fx.newTenant("BE-319 timestamps");
        TenantVoicebotConfig created = saveAs(tenant, fullConfig(tenant));
        Instant createdAt = created.getCreatedAt();
        Instant firstUpdatedAt = created.getUpdatedAt();
        Thread.sleep(20);

        TenantVoicebotConfig loaded = repository.findByTenantId(tenant).orElseThrow();
        loaded.setEnabled(false);
        saveAs(tenant, loaded);

        TenantVoicebotConfig after = repository.findByTenantId(tenant).orElseThrow();
        assertThat(after.getUpdatedAt()).isAfter(firstUpdatedAt);
        assertThat(after.getCreatedAt()).isCloseTo(createdAt, org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MILLIS));
        assertThat(after.isEnabled()).isFalse();
    }

    @Test
    @DisplayName("rotacja tool secret trwała: poprzedni skrót + data wygaśnięcia przechodzą przez CHECK-i bazy")
    void rotationPersists() {
        UUID tenant = fx.newTenant("BE-319 rotation");
        saveAs(tenant, fullConfig(tenant));
        TenantVoicebotConfig loaded = repository.findByTenantId(tenant).orElseThrow();
        Instant until = Instant.now().plusSeconds(86_400);
        loaded.rotateToolSecret(digest(0x11), Instant.now(), until);
        saveAs(tenant, loaded);

        VoicebotRuntimeConfig runtime = VoicebotRuntimeConfig.from(repository.findByTenantId(tenant).orElseThrow());
        assertThat(runtime.toolSecretSha256()).isEqualTo(digest(0x11));
        assertThat(runtime.toolSecretPreviousSha256()).isEqualTo(digest(0x5A));
        assertThat(runtime.acceptedToolSecretDigests(Instant.now())).hasSize(2);
        assertThat(runtime.acceptedToolSecretDigests(until.plusSeconds(1))).hasSize(1);
    }

    @Test
    @DisplayName("jeden wiersz na tenanta (UNIQUE) i CHECK enabled=>kompletna konfiguracja egzekwowane przez bazę")
    void databaseConstraints() {
        UUID tenant = fx.newTenant("BE-319 constraints");
        saveAs(tenant, fullConfig(tenant));

        assertThatThrownBy(() -> saveAs(tenant, fullConfig(tenant)))
                .isInstanceOf(DataIntegrityViolationException.class);

        UUID other = fx.newTenant("BE-319 constraints incomplete");
        TenantVoicebotConfig incomplete = TenantVoicebotConfig.newFor(other);
        incomplete.setEnabled(true);
        assertThatThrownBy(() -> saveAs(other, incomplete)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("izolacja RLS: tenant A nie widzi wiersza tenanta B (raw SQL pod rolą aplikacji, GUC=A)")
    void rlsHidesOtherTenantsRow() throws Exception {
        UUID tenantA = fx.newTenant("BE-319 rls A");
        UUID tenantB = fx.newTenant("BE-319 rls B");
        saveAs(tenantA, fullConfig(tenantA));
        saveAs(tenantB, fullConfig(tenantB));
        DataSource appDataSource = fx.bean(DataSource.class);

        try (Connection c = appDataSource.getConnection()) {
            c.setAutoCommit(false);
            setGuc(c, tenantA);
            assertThat(tenantIdsVisible(c)).containsExactly(tenantA);
            // USING hides B's row from writes too: nothing is updated
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE tenant_voicebot_config SET max_concurrent_calls = 1 WHERE tenant_id = ?::uuid")) {
                ps.setString(1, tenantB.toString());
                assertThat(ps.executeUpdate()).as("UPDATE of B's row under GUC=A touches nothing").isZero();
            }
            // WITH CHECK: A cannot write a row that belongs to B
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO tenant_voicebot_config (tenant_id) VALUES (?::uuid)")) {
                ps.setString(1, tenantB.toString());
                assertThatThrownBy(ps::executeUpdate).isInstanceOf(SQLException.class)
                        .hasMessageContaining("row-level security");
            }
            c.rollback();
        }
    }

    @Test
    @DisplayName("kontrakt GUC: nowe połączenie bez GUC widzi 0 wierszy, a połączenie z puli po wcześniejszym SET LOCAL dostaje 22P02 - repozytorium zawsze ustawia GUC samo")
    void gucContractOnReusedConnection() throws Exception {
        UUID tenant = fx.newTenant("BE-319 guc");
        saveAs(tenant, fullConfig(tenant));
        DataSource appDataSource = fx.bean(DataSource.class);

        try (Connection c = appDataSource.getConnection()) {
            c.setAutoCommit(false);
            setGuc(c, tenant);
            assertThat(tenantIdsVisible(c)).containsExactly(tenant);
            c.commit();

            // same (reused) connection, GUC reset to '' by the commit
            assertThatThrownBy(() -> tenantIdsVisible(c))
                    .isInstanceOf(SQLException.class)
                    .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("22P02"));
            c.rollback();
        }

        // the repository is immune: many reads in a row over a small pool (4 connections), no ambient context at all
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
        for (int i = 0; i < 20; i++) {
            assertThat(repository.findByTenantId(tenant)).isPresent();
            assertThat(repository.findByTenantId(UUID.randomUUID())).isEmpty();
        }
    }

    @Test
    @DisplayName("odczyt tenanta bez konfiguracji: pusty wynik; odczyt cudzego tenantId nie zwraca wiersza innego tenanta")
    void readOfOtherTenantReturnsOnlyItsOwnRow() {
        UUID tenantA = fx.newTenant("BE-319 own A");
        UUID tenantB = fx.newTenant("BE-319 own B");
        saveAs(tenantA, fullConfig(tenantA));

        assertThat(repository.findByTenantId(tenantB)).isEmpty();
        assertThat(repository.findByTenantId(tenantA).orElseThrow().getTenantId()).isEqualTo(tenantA);
    }

    @Test
    @DisplayName("assertSameTenant: zapis encji innego tenanta niż TenantContext -> CrossTenantAccessException, nic nie trafia do bazy")
    void crossTenantWriteRejected() {
        UUID tenantA = fx.newTenant("BE-319 cross A");
        UUID tenantB = fx.newTenant("BE-319 cross B");
        TenantVoicebotConfig forB = fullConfig(tenantB);

        assertThatThrownBy(() -> saveAs(tenantA, forB)).isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> {
            TenantContext.setTenantId(tenantA);
            repository.deleteByTenantId(tenantB);
        }).isInstanceOf(CrossTenantAccessException.class);

        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenantB)).isZero();
        assertThat(events.events).isEmpty();
    }

    @Test
    @DisplayName("zapis bez TenantContext: IllegalStateException (jako przyczyna) (nie ciche użycie cudzego tenanta)")
    void writeWithoutContextRejected() {
        UUID tenant = fx.newTenant("BE-319 noctx");

        assertThatThrownBy(() -> repository.save(fullConfig(tenant)))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TenantContext");
    }

    @Test
    @DisplayName("deleteByTenantId: twarde usunięcie wiersza z sekretami, idempotentne, zdarzenie tylko przy faktycznym usunięciu")
    void hardDelete() {
        UUID tenant = fx.newTenant("BE-319 delete");
        saveAs(tenant, fullConfig(tenant));
        events.events.clear();

        TenantContext.setTenantId(tenant);
        assertThat(repository.deleteByTenantId(tenant)).isTrue();
        assertThat(repository.deleteByTenantId(tenant)).isFalse();

        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenant)).isZero();
        assertThat(repository.findByTenantId(tenant)).isEmpty();
        assertThat(events.events).containsExactly(new VoicebotConfigChangedEvent(tenant));
    }

    @Test
    @DisplayName("każdy zapis (insert i update) publikuje VoicebotConfigChangedEvent z samym tenantId")
    void everyWritePublishesInvalidationEvent() {
        UUID tenant = fx.newTenant("BE-319 events");

        saveAs(tenant, fullConfig(tenant));
        TenantVoicebotConfig loaded = repository.findByTenantId(tenant).orElseThrow();
        loaded.setMaxConcurrentCalls(2);
        saveAs(tenant, loaded);

        assertThat(events.events).containsExactly(
                new VoicebotConfigChangedEvent(tenant), new VoicebotConfigChangedEvent(tenant));
    }

    @Test
    @DisplayName("provider na prawdziwej bazie: odczyt bez kontekstu, wielokrotnie po różnych tenantach, cache + invalidacja, kontekst wywołującego zachowany")
    void providerOnRealDatabase() {
        UUID tenantA = fx.newTenant("BE-319 provider A");
        UUID tenantB = fx.newTenant("BE-319 provider B");
        saveAs(tenantA, fullConfig(tenantA));
        // the permission flag is read from the real tenant.ai_agents_enabled column (through the seed connection)
        com.contactcenter.domain.tenant.TenantService tenantService =
                org.mockito.Mockito.mock(com.contactcenter.domain.tenant.TenantService.class);
        org.mockito.Mockito.when(tenantService.isAiAgentsEnabled(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> seed.queryForObject("SELECT ai_agents_enabled FROM tenant WHERE tenant_id = ?",
                        Boolean.class, inv.<UUID>getArgument(0)));
        VoicebotConfigProviderImpl provider = new VoicebotConfigProviderImpl(repository, tenantService,
                org.mockito.Mockito.mock(com.contactcenter.infrastructure.cache.CacheInvalidationBus.class),
                java.time.Duration.ofMinutes(5), 100);

        assertThat(provider.isAiAgentsAllowed(tenantA)).isFalse();
        seed.update("UPDATE tenant SET ai_agents_enabled = TRUE WHERE tenant_id = ?", tenantA);
        assertThat(provider.isAiAgentsAllowed(tenantA)).as("cached until invalidated").isFalse();
        provider.invalidate(tenantA);
        assertThat(provider.isAiAgentsAllowed(tenantA)).isTrue();
        assertThat(new VoicebotAvailability(provider,
                org.mockito.Mockito.mock(com.contactcenter.domain.tenant.TenantStatusGate.class),
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(),
                new VoicebotPlatformProperties()).isActive(tenantA))
                .as("flag + enabled + complete config on the real database").isTrue();

        for (int i = 0; i < 10; i++) {
            provider.invalidate(tenantA);
            provider.invalidate(tenantB);
            assertThat(provider.find(tenantA)).isPresent();
            assertThat(provider.find(tenantB)).isEmpty();
        }
        VoicebotRuntimeConfig runtime = provider.find(tenantA).orElseThrow();
        assertThat(runtime.apiKey()).isEqualTo(API_KEY);
        assertThat(runtime.toString()).doesNotContain(API_KEY, WEBHOOK_SECRET);

        // a REST caller keeps its own context
        UUID caller = UUID.randomUUID();
        TenantContext.setTenantId(caller);
        provider.invalidate(tenantA);
        provider.find(tenantA);
        assertThat(TenantContext.getTenantIdOrNull()).isEqualTo(caller);
    }

    @Test
    @DisplayName("M4: wersja z żądania jest porównywana ze ŚWIEŻO wczytaną encją - nieaktualna = ObjectOptimisticLockingFailureException, aktualna przechodzi")
    void staleExpectedVersionOnFreshlyLoadedEntityIsRejected() {
        UUID tenant = fx.newTenant("BE-319 expected version");
        saveAs(tenant, fullConfig(tenant));
        int clientSawVersion = repository.findByTenantId(tenant).orElseThrow().getVersion().intValue(); // GET: 0

        TenantVoicebotConfig otherAdmin = repository.findByTenantId(tenant).orElseThrow();
        otherAdmin.setMaxConcurrentCalls(7);
        saveAs(tenant, otherAdmin); // the row is now at version 1

        // PUT with the stale version: the controller loads the row FRESH (version 1) and applies the client's change
        TenantVoicebotConfig fresh = repository.findByTenantId(tenant).orElseThrow();
        assertThat(fresh.getVersion()).isEqualTo(1L);
        fresh.setMaxConcurrentCalls(50);
        assertThatThrownBy(() -> {
            TenantContext.setTenantId(tenant);
            repository.save(fresh, (long) clientSawVersion);
        }).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        TenantContext.clear();
        assertThat(repository.findByTenantId(tenant).orElseThrow().getMaxConcurrentCalls()).isEqualTo(7);

        // the plain save(entity) does NOT catch this (that is the gap the expected version closes)
        saveAs(tenant, fresh);
        assertThat(repository.findByTenantId(tenant).orElseThrow().getMaxConcurrentCalls()).isEqualTo(50);

        // matching version passes and bumps it
        TenantVoicebotConfig current = repository.findByTenantId(tenant).orElseThrow();
        current.setMaxConcurrentCalls(60);
        TenantContext.setTenantId(tenant);
        TenantVoicebotConfig saved = repository.save(current, current.getVersion());
        assertThat(saved.getVersion()).isEqualTo(current.getVersion() + 1);
    }

    @Test
    @DisplayName("M4: nowy wiersz tylko bez oczekiwanej wersji; wersja dla nieistniejącego wiersza = konflikt")
    void expectedVersionForCreate() {
        UUID tenant = fx.newTenant("BE-319 expected version create");
        TenantContext.setTenantId(tenant);

        assertThatThrownBy(() -> repository.save(fullConfig(tenant), 0L))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(repository.save(fullConfig(tenant), null).getVersion()).isZero();
    }

    @Test
    @DisplayName("A1: odczyt providera (REQUIRES_NEW) nie przestawia GUC zewnętrznej transakcji; zwykły findByTenantId w niej - przestawia (kontrola)")
    void runtimeReadDoesNotSwitchOuterTransactionGuc() {
        UUID tenantA = fx.newTenant("BE-319 guc outer A");
        UUID tenantB = fx.newTenant("BE-319 guc outer B");
        saveAs(tenantB, fullConfig(tenantB));
        JdbcTemplate app = fx.bean(JdbcTemplate.class);
        org.springframework.transaction.support.TransactionTemplate tx = new org.springframework.transaction.support.TransactionTemplate(
                fx.bean(org.springframework.transaction.PlatformTransactionManager.class));
        java.util.function.Supplier<String> guc = () -> app.queryForObject(
                "SELECT current_setting('app.current_tenant_id', true)", String.class);

        String afterRuntimeRead = tx.execute(status -> {
            app.queryForObject("SELECT set_tenant_context(?::uuid)::text", String.class, tenantA.toString());
            assertThat(repository.findForRuntime(tenantB)).isPresent();
            return guc.get();
        });
        assertThat(afterRuntimeRead).isEqualTo(tenantA.toString());

        String afterJoiningRead = tx.execute(status -> {
            app.queryForObject("SELECT set_tenant_context(?::uuid)::text", String.class, tenantA.toString());
            assertThat(repository.findByTenantId(tenantB)).isPresent();
            return guc.get();
        });
        assertThat(afterJoiningRead).as("control: a read that joins the transaction switches its GUC")
                .isEqualTo(tenantB.toString());
    }

    @Test
    @DisplayName("I6: AFTER_COMMIT w prawdziwej transakcji: commit = lokalna invalidacja + wiadomość busa z tenantId; rollback = nic")
    void invalidationHappensOnlyAfterRealCommit() {
        UUID tenant = fx.newTenant("BE-319 after commit");
        VoicebotConfigProvider provider = fx.bean(VoicebotConfigProvider.class);
        com.contactcenter.infrastructure.cache.CacheInvalidationBus bus =
                fx.bean(com.contactcenter.infrastructure.cache.CacheInvalidationBus.class);
        org.springframework.transaction.support.TransactionTemplate tx = new org.springframework.transaction.support.TransactionTemplate(
                fx.bean(org.springframework.transaction.PlatformTransactionManager.class));

        // rolled back: the event was published inside, but no listener ran
        tx.execute(status -> {
            TenantContext.setTenantId(tenant);
            repository.save(fullConfig(tenant));
            org.mockito.Mockito.verifyNoInteractions(provider, bus);
            status.setRollbackOnly();
            return null;
        });
        TenantContext.clear();
        org.mockito.Mockito.verifyNoInteractions(provider, bus);
        assertThat(seed.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, tenant)).isZero();

        // committed: nothing before the commit, both effects after it
        tx.execute(status -> {
            TenantContext.setTenantId(tenant);
            repository.save(fullConfig(tenant));
            org.mockito.Mockito.verifyNoInteractions(provider, bus);
            return null;
        });
        TenantContext.clear();
        org.mockito.Mockito.verify(provider).invalidate(tenant);
        org.mockito.Mockito.verify(bus).publish(
                com.contactcenter.infrastructure.cache.CacheInvalidationChannel.VOICEBOT_CONFIG, tenant);
    }

    // ---- helpers -------------------------------------------------------------------------------------------

    private static void setGuc(Connection c, UUID tenant) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_tenant_context(?::uuid)")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
    }

    private static List<UUID> tenantIdsVisible(Connection c) throws SQLException {
        List<UUID> ids = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT tenant_id FROM tenant_voicebot_config");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                ids.add(rs.getObject(1, UUID.class));
            }
        }
        return ids;
    }
}
