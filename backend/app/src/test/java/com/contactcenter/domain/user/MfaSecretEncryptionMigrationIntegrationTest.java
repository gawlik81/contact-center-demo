package com.contactcenter.domain.user;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import com.contactcenter.infrastructure.persistence.converter.MfaSecretConverter;
import com.contactcenter.support.HibernateLogCapture;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.TestcontainersSupport;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.DefaultCodeVerifier;
import dev.samstevens.totp.code.HashingAlgorithm;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import dev.samstevens.totp.time.SystemTimeProvider;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BE-375 on a REAL PostgreSQL: seeds written under the pre-V164 schema, then V164 and the startup backfill. The
 * backfill runs under a role WITHOUT BYPASSRLS (app_user has FORCE RLS). Own container: the backfill works on every
 * row of the database.
 */
@Testcontainers
@DisplayName("BE-375: encryption of app_user.mfa_secret (V164 + backfill)")
class MfaSecretEncryptionMigrationIntegrationTest {

    static {
        TestcontainersSupport.ensureDockerApiVersion();
    }

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                    .withUsername("cc_test").withPassword("cc_test");

    private static final MfaSecretConverter CONVERTER =
            new MfaSecretConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private static final String OTHER_KEY =
            Base64.getEncoder().encodeToString("another-key-another-key-another!".getBytes());

    private static HikariDataSource ownerPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    /** Seeds inserted under the V163 schema: userId -> plaintext. */
    private static final Map<UUID, String> PRE_MIGRATION = new LinkedHashMap<>();

    @BeforeAll
    static void migrate() {
        flyway().target("163").load().migrate();
        ownerPool = pool("cc_test", "cc_test");
        owner = new JdbcTemplate(ownerPool);
        UUID tenantA = PostgresTestDatabase.insertTenant(owner, "BE-375 A");
        UUID tenantB = PostgresTestDatabase.insertTenant(owner, "BE-375 B");
        PRE_MIGRATION.put(insertUser(tenantA, "AGENT", newSeed()), null);
        PRE_MIGRATION.put(insertUser(tenantB, "ADMIN", newSeed()), null);
        PRE_MIGRATION.put(insertUser(null, "SUPER_ADMIN", newSeed()), null);
        PRE_MIGRATION.replaceAll((id, unused) -> stored(id));
        insertUser(tenantA, "AGENT", null);

        flyway().load().migrate();

        String password = PostgresTestDatabase.createRestrictedLoginRole(owner, "be375_app");
        restrictedPool = pool("be375_app", password);
    }

    @AfterAll
    static void close() {
        restrictedPool.close();
        ownerPool.close();
    }

    @BeforeEach
    void restoreLegacyState() {
        owner.update("DELETE FROM app_encryption_key_canary");
        PRE_MIGRATION.forEach((id, seed) ->
                owner.update("UPDATE app_user SET mfa_secret = ? WHERE user_id = ?", seed, id));
    }

    private static FluentConfiguration flyway() {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), "cc_test", "cc_test")
                .locations("classpath:db/migration");
    }

    private static HikariDataSource pool(String user, String password) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(2);
        return new HikariDataSource(config);
    }

    private static String newSeed() {
        return new DefaultSecretGenerator(32).generate().replace("=", "");
    }

    private static UUID insertUser(UUID tenantId, String role, String mfaSecret) {
        UUID id = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, mfa_secret) "
                + "VALUES (?, ?, ?, ?, ?, ?)", id, tenantId, role, id + "@test.local", "h".repeat(60), mfaSecret);
        return id;
    }

    private static String stored(UUID userId) {
        return owner.queryForObject("SELECT mfa_secret FROM app_user WHERE user_id = ?", String.class, userId);
    }

    private static List<String> allStored() {
        return owner.queryForList("SELECT mfa_secret FROM app_user WHERE mfa_secret IS NOT NULL ORDER BY user_id",
                String.class);
    }

    private static MfaSecretEncryptionBackfill backfill(MfaSecretConverter converter) {
        String key = converter == CONVERTER ? JpaTestContext.TEST_ENCRYPTION_SECRET : OTHER_KEY;
        return new MfaSecretEncryptionBackfill(restrictedPool, converter, new EncryptedStringConverter(key));
    }

    @Test
    @DisplayName("after the backfill no plaintext seed is left and codes of the pre-migration seeds verify")
    void encryptsEverySeed() throws Exception {
        assertThat(backfill(CONVERTER).encryptLegacySecrets()).isEqualTo(PRE_MIGRATION.size());

        assertThat(allStored()).hasSize(PRE_MIGRATION.size())
                .allSatisfy(v -> assertThat(MfaSecretConverter.isLegacyPlaintext(v)).isFalse())
                .doesNotContainAnyElementsOf(PRE_MIGRATION.values());
        DefaultCodeGenerator totp = new DefaultCodeGenerator(HashingAlgorithm.SHA1, 6);
        DefaultCodeVerifier verifier = new DefaultCodeVerifier(totp, new SystemTimeProvider());
        for (Map.Entry<UUID, String> user : PRE_MIGRATION.entrySet()) {
            String code = totp.generate(user.getValue(), Math.floorDiv(System.currentTimeMillis() / 1000, 30));
            String decrypted = CONVERTER.reveal(stored(user.getKey()));
            assertThat(decrypted).isEqualTo(user.getValue());
            assertThat(verifier.isValidCode(decrypted, code)).isTrue();
        }
    }

    @Test
    @DisplayName("restricted role: no connection of the pool keeps the tenant setting of the backfill")
    void leavesNoTenantSettingInThePool() throws Exception {
        backfill(CONVERTER).encryptLegacySecrets();

        // both connections of the pool (size 2) held at once, so each is really inspected
        try (Connection first = restrictedPool.getConnection(); Connection second = restrictedPool.getConnection()) {
            for (Connection connection : List.of(first, second)) {
                try (ResultSet rs = connection.createStatement()
                        .executeQuery("SELECT current_setting('app.current_tenant_id', true)")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isNull();
                }
            }
        }
    }

    @Test
    @DisplayName("running again changes nothing")
    void idempotent() {
        backfill(CONVERTER).encryptLegacySecrets();
        List<String> first = allStored();

        assertThat(backfill(CONVERTER).encryptLegacySecrets()).isZero();
        assertThat(allStored()).isEqualTo(first);
    }

    private static int canaryRows() {
        return owner.queryForObject("SELECT count(*) FROM app_encryption_key_canary", Integer.class);
    }

    /** A context holding exactly the beans of the startup backfill; refresh() is the application start. */
    private static AnnotationConfigApplicationContext startContext(String key) {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("be375", Map.of("app.encryption.secret", key)));
        ctx.registerBean(DataSource.class, () -> restrictedPool, bd -> bd.setDestroyMethodName(""));
        ctx.register(EncryptedStringConverter.class, MfaSecretConverter.class, MfaSecretEncryptionBackfill.class);
        ctx.refresh();
        return ctx;
    }

    @Test
    @DisplayName("startup runs the backfill and creates the canary; a wrong key then stops the start, even without MFA users")
    void wrongKeyStopsStartup() {
        startContext(JpaTestContext.TEST_ENCRYPTION_SECRET).close();
        assertThat(allStored()).allSatisfy(v -> assertThat(MfaSecretConverter.isLegacyPlaintext(v)).isFalse());
        assertThat(canaryRows()).isEqualTo(1);
        List<String> before = allStored();

        assertThatThrownBy(() -> startContext(OTHER_KEY))
                .isInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("is not the key this database was initialised with");
        assertThat(allStored()).isEqualTo(before);

        owner.update("UPDATE app_user SET mfa_secret = NULL WHERE mfa_secret IS NOT NULL");
        assertThatThrownBy(() -> startContext(OTHER_KEY)).hasStackTraceContaining("app_encryption_key_canary");
    }

    @Test
    @DisplayName("canary present: wrong key writes nothing, not even the remaining plaintext")
    void wrongKeyFailsWithoutWriting() {
        backfill(CONVERTER).encryptLegacySecrets();
        UUID late = insertUser(null, "SUPER_ADMIN", newSeed());
        List<String> before = allStored();

        try {
            assertThatThrownBy(() -> backfill(new MfaSecretConverter(OTHER_KEY)).encryptLegacySecrets())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_ENCRYPTION_SECRET");
            assertThat(allStored()).isEqualTo(before);
        } finally {
            owner.update("DELETE FROM app_user WHERE user_id = ?", late);
        }
    }

    @Test
    @DisplayName("no canary yet and nothing decryptable: the start fails and no canary pins the wrong key")
    void noCanaryAndNothingReadableFails() {
        backfill(CONVERTER).encryptLegacySecrets();
        owner.update("DELETE FROM app_encryption_key_canary");
        List<String> before = allStored();

        assertThatThrownBy(() -> backfill(new MfaSecretConverter(OTHER_KEY)).encryptLegacySecrets())
                .hasMessageContaining("no key canary yet");
        assertThat(canaryRows()).isZero();
        assertThat(allStored()).isEqualTo(before);
    }

    @Test
    @DisplayName("one damaged value that is the ONLY encrypted one does not stop the start")
    void onlyEncryptedValueDamaged() {
        owner.update("UPDATE app_user SET mfa_secret = NULL");
        backfill(CONVERTER).encryptLegacySecrets(); // creates the canary
        String garbage = "A".repeat(80);
        UUID damaged = insertUser(null, "SUPER_ADMIN", garbage);

        try {
            assertThat(backfill(CONVERTER).encryptLegacySecrets()).isZero();
            assertThat(stored(damaged)).isEqualTo(garbage);
        } finally {
            owner.update("DELETE FROM app_user WHERE user_id = ?", damaged);
        }
    }

    @Test
    @DisplayName("accounts of a suspended tenant and soft-deleted accounts are encrypted too")
    void suspendedTenantAndDeletedUser() {
        UUID suspended = PostgresTestDatabase.insertTenant(owner, "BE-375 suspended " + UUID.randomUUID());
        UUID inSuspended = insertUser(suspended, "AGENT", newSeed());
        owner.update("UPDATE tenant SET status = 'SUSPENDED' WHERE tenant_id = ?", suspended);
        UUID deleted = insertUser(suspended, "AGENT", newSeed());
        owner.update("UPDATE app_user SET is_deleted = TRUE, is_active = FALSE WHERE user_id = ?", deleted);

        try {
            backfill(CONVERTER).encryptLegacySecrets();

            assertThat(stored(inSuspended)).hasSizeGreaterThan(32);
            assertThat(stored(deleted)).hasSizeGreaterThan(32);
        } finally {
            owner.update("DELETE FROM app_user WHERE tenant_id = ?", suspended);
        }
    }

    @Test
    @DisplayName("compare-and-set: a value changed between the read and the update is not overwritten")
    void concurrentResetIsNotUndone() {
        UUID reset = PRE_MIGRATION.keySet().iterator().next();
        MfaSecretConverter resetsMeanwhile = new MfaSecretConverter(JpaTestContext.TEST_ENCRYPTION_SECRET) {
            @Override
            public String convertToDatabaseColumn(String attribute) {
                owner.update("UPDATE app_user SET mfa_secret = NULL WHERE user_id = ?", reset);
                return super.convertToDatabaseColumn(attribute);
            }
        };

        int encrypted = new MfaSecretEncryptionBackfill(restrictedPool, resetsMeanwhile,
                new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET)).encryptLegacySecrets();

        assertThat(encrypted).isEqualTo(PRE_MIGRATION.size() - 1);
        assertThat(stored(reset)).isNull();
    }

    @Test
    @DisplayName("JPA: saving a loaded entity never changes the stored secret; new plaintext is written encrypted")
    void entitySaveKeepsStoredValue() {
        UUID userId = PRE_MIGRATION.keySet().iterator().next();
        String damaged = "A".repeat(80);
        owner.update("UPDATE app_user SET mfa_secret = ? WHERE user_id = ?", damaged, userId);
        AnnotationConfigApplicationContext ctx = JpaTestContext.create(ownerPool,
                new Class<?>[]{AppUser.class}, new Class<?>[]{NoOpConfig.class}, null);
        try {
            AppUserRepository users = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(
                    ctx.getBean(EntityManagerFactory.class))).getRepository(AppUserRepository.class);
            TransactionTemplate tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));

            tx.executeWithoutResult(s -> users.findById(userId).orElseThrow().setFirstName("Anna"));
            assertThat(stored(userId)).isEqualTo(damaged);

            String seed = newSeed();
            tx.executeWithoutResult(s -> users.findById(userId).orElseThrow().setMfaSecret(seed));
            String ciphertext = stored(userId);
            assertThat(CONVERTER.reveal(ciphertext)).isEqualTo(seed).isNotEqualTo(ciphertext);

            tx.executeWithoutResult(s -> users.findById(userId).orElseThrow().setFirstName("Ewa"));
            assertThat(stored(userId)).isEqualTo(ciphertext);
        } finally {
            JpaTestContext.close(ctx);
        }
    }

    @Test
    @DisplayName("JPA: the MFA setup bulk update stores and binds only ciphertext, the entity reads the seed")
    void setupUpdateBindsCiphertext() {
        UUID userId = PRE_MIGRATION.keySet().iterator().next();
        String seed = newSeed();
        AnnotationConfigApplicationContext ctx = JpaTestContext.create(ownerPool,
                new Class<?>[]{AppUser.class}, new Class<?>[]{NoOpConfig.class}, null);
        try (HibernateLogCapture logs = new HibernateLogCapture()) {
            AppUserRepository users = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(
                    ctx.getBean(EntityManagerFactory.class))).getRepository(AppUserRepository.class);
            TransactionTemplate tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
            logs.setLevel("org.hibernate.orm.jdbc.bind", Level.TRACE);

            tx.executeWithoutResult(s -> users.updateMfaSecret(userId, seed));
            AppUser loaded = tx.execute(s -> users.findById(userId).orElseThrow());

            String ciphertext = stored(userId);
            assertThat(loaded.getMfaSecret()).isEqualTo(ciphertext);
            assertThat(CONVERTER.reveal(ciphertext)).isEqualTo(seed);
            assertThat(MfaSecretConverter.isLegacyPlaintext(ciphertext)).isFalse();
            assertThat(logs.events()).extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(m -> m.contains(ciphertext))
                    .noneMatch(m -> m.contains(seed));
        } finally {
            JpaTestContext.close(ctx);
        }
    }
}
