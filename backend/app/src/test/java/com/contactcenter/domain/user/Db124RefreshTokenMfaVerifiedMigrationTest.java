package com.contactcenter.domain.user;

import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DB-124 (V161): {@code refresh_token.mfa_verified} on a real PostgreSQL (Testcontainers, full Flyway chain).
 * The JPA context runs with {@code hibernate.hbm2ddl.auto=validate}, so the entity field must match the column.
 */
@DisplayName("DB-124: refresh_token.mfa_verified (V161) - column, default, rolling deploy, entity mapping")
class Db124RefreshTokenMfaVerifiedMigrationTest {

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static RefreshTokenRepository repository;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
        ctx = JpaTestContext.create(pool, new Class<?>[]{RefreshToken.class},
                new Class<?>[]{NoOpConfig.class}, null, Map.of("hibernate.hbm2ddl.auto", "validate"));
        EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
        repository = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf))
                .getRepository(RefreshTokenRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @Test
    @DisplayName("column is BOOLEAN NOT NULL DEFAULT false and carries a comment")
    void columnDefinition() {
        Map<String, Object> col = jdbc.queryForMap("""
                SELECT data_type, is_nullable, column_default
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'refresh_token' AND column_name = 'mfa_verified'
                """);
        assertThat(col).containsEntry("data_type", "boolean").containsEntry("is_nullable", "NO")
                .containsEntry("column_default", "false");
        assertThat(jdbc.queryForObject(
                "SELECT col_description('public.refresh_token'::regclass, "
                        + "(SELECT attnum FROM pg_attribute WHERE attrelid = 'public.refresh_token'::regclass "
                        + "AND attname = 'mfa_verified'))", String.class))
                .contains("passed TOTP");
    }

    @Test
    @DisplayName("rolling deploy: an old instance inserting without the column gets FALSE")
    void insertWithoutColumnIsUnverified() {
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant DB-124 " + UUID.randomUUID());
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        try {
            jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) "
                    + "VALUES (?, ?, 'AGENT', ?, 'x')", userId, tenantId, "db124-" + userId + "@test.local");
            jdbc.update("INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at) "
                    + "VALUES (?, ?, ?, ?, now() + interval '1 day')", tokenId, userId, tenantId, "h-" + tokenId);
            assertThat(jdbc.queryForObject("SELECT mfa_verified FROM refresh_token WHERE token_id = ?",
                    Boolean.class, tokenId)).isFalse();

            // The entity maps the column (validate passed at startup) and round-trips TRUE.
            TransactionTemplate tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
            tx.executeWithoutResult(s -> {
                RefreshToken t = repository.findById(tokenId).orElseThrow();
                assertThat(t.isMfaVerified()).isFalse();
                t.setMfaVerified(true);
                repository.save(t);
            });
            assertThat(jdbc.queryForObject("SELECT mfa_verified FROM refresh_token WHERE token_id = ?",
                    Boolean.class, tokenId)).isTrue();
        } finally {
            jdbc.update("DELETE FROM refresh_token WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM app_user WHERE user_id = ?", userId);
        }
    }
}
