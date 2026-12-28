package com.contactcenter.infrastructure.config;

import com.contactcenter.support.TestcontainersSupport;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BE-357 (V174: {@code tenant.mobile_ring_timeout_seconds}, {@code app_user.status_reason}), EPIC-36, na prawdziwym
 * PostgreSQL (Testcontainers). Baza "pre" tuz przed migracja (wersja wyznaczana po opisie), potem migracja pinowana do
 * wlasnej wersji.
 */
@Testcontainers
@DisplayName("BE-357: mobile_ring_timeout_seconds i status_reason (V174)")
class Be357RingNoAnswerMigrationTest {

    static {
        TestcontainersSupport.ensureDockerApiVersion();
    }

    private static final String DB = "cc_be357";
    private static final String USER = "cc_test";
    private static final String PASSWORD = "cc_test";

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("postgres").withUsername(USER).withPassword(PASSWORD);

    private static JdbcTemplate jdbc;
    private static UUID preTenant;
    private static UUID preUser;

    @BeforeAll
    static void migrate() throws Exception {
        try (Connection admin = DriverManager.getConnection(url("postgres"), USER, PASSWORD);
             Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE " + DB);
        }
        List<MigrationInfo> chain = Arrays.stream(flyway().load().info().all())
                .filter(m -> m.getVersion() != null)
                .sorted(Comparator.comparing(MigrationInfo::getVersion))
                .toList();
        int idx = 0;
        while (!"tenant mobile ring timeout and user status reason".equals(chain.get(idx).getDescription())) {
            idx++;
        }
        MigrationVersion own = chain.get(idx).getVersion();
        MigrationVersion before = chain.get(idx - 1).getVersion();

        flyway().target(before).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url(DB), USER, PASSWORD));
        preTenant = insertTenant();
        preUser = insertUser(preTenant);
        flyway().target(own).load().migrate();
    }

    @Test
    @DisplayName("V174: istniejace wiersze: tenant 30 s, uzytkownik status_reason NULL; nowy tenant tez 30")
    void existingRowsGetDefaults() {
        assertThat(jdbc.queryForObject("SELECT mobile_ring_timeout_seconds FROM tenant WHERE tenant_id = ?",
                Short.class, preTenant)).isEqualTo((short) 30);
        assertThat(jdbc.queryForObject("SELECT status_reason FROM app_user WHERE user_id = ?", String.class, preUser))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT mobile_ring_timeout_seconds FROM tenant WHERE tenant_id = ?",
                Short.class, insertTenant())).isEqualTo((short) 30);
    }

    @Test
    @DisplayName("V174: CHECK mobile_ring_timeout_seconds 10..60 (granice wlacznie), NOT NULL")
    void ringTimeoutConstraint() {
        UUID t = insertTenant();
        for (int ok : new int[] {10, 60, 25}) {
            assertThat(jdbc.update("UPDATE tenant SET mobile_ring_timeout_seconds = ? WHERE tenant_id = ?", ok, t))
                    .isEqualTo(1);
        }
        for (int bad : new int[] {9, 61, 0, -1}) {
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE tenant SET mobile_ring_timeout_seconds = ? WHERE tenant_id = ?", bad, t))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("chk_tenant_mobile_ring_timeout");
        }
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE tenant SET mobile_ring_timeout_seconds = NULL WHERE tenant_id = ?", t))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("V174: CHECK status_reason: NULL i NO_ANSWER/REJECTED/UNREACHABLE dozwolone, inne wartosci odrzucone")
    void statusReasonConstraint() {
        UUID u = insertUser(insertTenant());
        for (String ok : new String[] {"NO_ANSWER", "REJECTED", "UNREACHABLE"}) {
            assertThat(jdbc.update("UPDATE app_user SET status_reason = ? WHERE user_id = ?", ok, u)).isEqualTo(1);
        }
        assertThat(jdbc.update("UPDATE app_user SET status_reason = NULL WHERE user_id = ?", u)).isEqualTo(1);
        for (String bad : new String[] {"no_answer", "BUSY", ""}) {
            assertThatThrownBy(() -> jdbc.update("UPDATE app_user SET status_reason = ? WHERE user_id = ?", bad, u))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("chk_app_user_status_reason");
        }
    }

    private static UUID insertTenant() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO tenant (tenant_id, name) VALUES (?, ?)", id, "BE-357 " + id);
        return id;
    }

    private static UUID insertUser(UUID tenant) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                id, tenant, "be357-" + id + "@example.test", "hash");
        return id;
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration flyway() {
        return Flyway.configure().dataSource(url(DB), USER, PASSWORD).locations("classpath:db/migration");
    }

    private static String url(String db) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + db;
    }
}
