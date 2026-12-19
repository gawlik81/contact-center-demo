package com.contactcenter.security;

import com.contactcenter.support.PostgresTestDatabase;
import com.contactcenter.support.TestcontainersSupport;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-385 on a REAL PostgreSQL (V166), run under a role WITHOUT BYPASSRLS like the application: a changed signing key
 * revokes every refresh token (all tenants and SUPER_ADMIN) exactly once, also with instances starting together.
 * Own container: the component revokes every row of the database.
 */
@Testcontainers
@DisplayName("BE-385: refresh tokens are revoked when the JWT signing key changes (V166)")
class JwtKeyChangeRevocationIntegrationTest {

    static {
        TestcontainersSupport.ensureDockerApiVersion();
    }

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                    .withUsername("cc_test").withPassword("cc_test");

    private static final String KEY_A = "a".repeat(64);
    private static final String KEY_B = "b".repeat(64);
    private static final String REPOSITORY_KEY = JwtKeyMaterial.REPOSITORY_KEY_FINGERPRINTS.iterator().next();

    private static HikariDataSource ownerPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;

    private final List<UUID> tokens = new java.util.ArrayList<>();

    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), "cc_test", "cc_test")
                .locations("classpath:db/migration").load().migrate();
        ownerPool = pool("cc_test", "cc_test", 2);
        owner = new JdbcTemplate(ownerPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(owner, "be385_app");
        restrictedPool = pool("be385_app", password, 4);
    }

    @AfterAll
    static void close() {
        restrictedPool.close();
        ownerPool.close();
    }

    @BeforeEach
    void reset() {
        owner.update("DELETE FROM jwt_signing_key_state");
        owner.update("DELETE FROM refresh_token");
        tokens.clear();
    }

    private static HikariDataSource pool(String user, String password, int size) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl());
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(size);
        return new HikariDataSource(config);
    }

    private static JwtKeyChangeRevocation component() {
        return new JwtKeyChangeRevocation(restrictedPool, new JwtProperties("", "", "", "", "contact-center", 900, 604800));
    }

    /** One active token for a user of tenant A, one for tenant B and one for a SUPER_ADMIN (no tenant). */
    private void seedSessions() {
        UUID tenantA = PostgresTestDatabase.insertTenant(owner, "BE-385 A " + UUID.randomUUID());
        UUID tenantB = PostgresTestDatabase.insertTenant(owner, "BE-385 B " + UUID.randomUUID());
        insertToken(tenantA, "AGENT");
        insertToken(tenantB, "ADMIN");
        insertToken(null, "SUPER_ADMIN");
    }

    private void insertToken(UUID tenantId, String role) {
        UUID userId = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, ?, ?, ?)",
                userId, tenantId, role, userId + "@test.local", "h".repeat(60));
        UUID tokenId = UUID.randomUUID();
        owner.update("INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at) "
                + "VALUES (?, ?, ?, ?, NOW() + INTERVAL '7 days')", tokenId, userId, tenantId, tokenId.toString());
        tokens.add(tokenId);
    }

    private int activeTokens() {
        return owner.queryForObject("SELECT count(*) FROM refresh_token WHERE is_revoked = FALSE", Integer.class);
    }

    private String storedFingerprint() {
        return owner.queryForObject("SELECT public_key_fingerprint FROM jwt_signing_key_state WHERE key_name = ?",
                String.class, JwtKeyChangeRevocation.KEY_NAME);
    }

    @Test
    @DisplayName("first start with the repository key records it and keeps the sessions")
    void firstStartRepositoryKey() {
        seedSessions();

        assertThat(component().revokeIfKeyChanged(REPOSITORY_KEY)).isZero();

        assertThat(activeTokens()).isEqualTo(3);
        assertThat(storedFingerprint()).isEqualTo(REPOSITORY_KEY);
    }

    @Test
    @DisplayName("first start with an own key (previous key unknown) revokes every session")
    void firstStartOwnKey() {
        seedSessions();

        assertThat(component().revokeIfKeyChanged(KEY_A)).isEqualTo(3);

        assertThat(activeTokens()).isZero();
        assertThat(storedFingerprint()).isEqualTo(KEY_A);
    }

    @Test
    @DisplayName("an unchanged key revokes nothing, also on a restart and for tokens issued after the first start")
    void unchangedKey() {
        component().revokeIfKeyChanged(KEY_A);
        seedSessions();

        assertThat(component().revokeIfKeyChanged(KEY_A)).isZero();

        assertThat(activeTokens()).isEqualTo(3);
    }

    @Test
    @DisplayName("a changed key revokes all tokens of every tenant and of SUPER_ADMIN, then is stable")
    void changedKey() {
        component().revokeIfKeyChanged(KEY_A);
        seedSessions();

        assertThat(component().revokeIfKeyChanged(KEY_B)).isEqualTo(3);

        assertThat(activeTokens()).isZero();
        assertThat(storedFingerprint()).isEqualTo(KEY_B);
        insertToken(null, "SUPER_ADMIN"); // a session created with the new key
        assertThat(component().revokeIfKeyChanged(KEY_B)).isZero();
        assertThat(activeTokens()).isEqualTo(1);
    }

    @Test
    @DisplayName("moving from the repository key to an own key revokes the sessions of the repository key")
    void repositoryToOwn() {
        component().revokeIfKeyChanged(REPOSITORY_KEY);
        seedSessions();

        assertThat(component().revokeIfKeyChanged(KEY_A)).isEqualTo(3);

        assertThat(activeTokens()).isZero();
    }

    @Test
    @DisplayName("instances starting together with a new key: every token is revoked exactly once")
    void concurrentInstances() throws Exception {
        component().revokeIfKeyChanged(KEY_A);
        seedSessions();

        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Integer>> starts = java.util.stream.IntStream.range(0, 4)
                    .<Callable<Integer>>mapToObj(i -> () -> component().revokeIfKeyChanged(KEY_B)).toList();
            int revokedTotal = 0;
            for (Future<Integer> f : executor.invokeAll(starts)) {
                revokedTotal += f.get();
            }
            assertThat(revokedTotal).isEqualTo(3);
        } finally {
            executor.shutdownNow();
        }
        assertThat(activeTokens()).isZero();
        assertThat(storedFingerprint()).isEqualTo(KEY_B);
    }

    @Test
    @DisplayName("no connection of the pool is left with the revocation connection state")
    void failureDoesNotRevokeOrRecord() {
        component().revokeIfKeyChanged(KEY_A);
        seedSessions();
        owner.execute("ALTER TABLE refresh_token RENAME TO refresh_token_hidden");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> component().revokeIfKeyChanged(KEY_B))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            owner.execute("ALTER TABLE refresh_token_hidden RENAME TO refresh_token");
        }

        // rolled back together: the old fingerprint stays, so the next start retries the revocation
        assertThat(storedFingerprint()).isEqualTo(KEY_A);
        assertThat(component().revokeIfKeyChanged(KEY_B)).isEqualTo(3);
    }
}
