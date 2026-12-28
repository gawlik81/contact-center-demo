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
 * BE-358 (V175: {@code tenant.mobile_presence_max_silence_minutes}), EPIC-36, na prawdziwym
 * PostgreSQL (Testcontainers). Baza "pre" tuz przed migracja (wersja wyznaczana po opisie), potem migracja pinowana do
 * wlasnej wersji.
 */
@Testcontainers
@DisplayName("BE-358: mobile_presence_max_silence_minutes (V175)")
class Be358PresenceMaxSilenceMigrationTest {

    static {
        TestcontainersSupport.ensureDockerApiVersion();
    }

    private static final String DB = "cc_be358";
    private static final String USER = "cc_test";
    private static final String PASSWORD = "cc_test";

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("postgres").withUsername(USER).withPassword(PASSWORD);

    private static JdbcTemplate jdbc;
    private static UUID preTenant;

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
        while (!"tenant mobile presence max silence".equals(chain.get(idx).getDescription())) {
            idx++;
        }
        MigrationVersion own = chain.get(idx).getVersion();
        MigrationVersion before = chain.get(idx - 1).getVersion();

        flyway().target(before).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url(DB), USER, PASSWORD));
        preTenant = insertTenant();
        flyway().target(own).load().migrate();
    }

    @Test
    @DisplayName("V175: istniejacy tenant dostaje 480 min; nowy tenant tez 480")
    void existingRowsGetDefault() {
        assertThat(jdbc.queryForObject("SELECT mobile_presence_max_silence_minutes FROM tenant WHERE tenant_id = ?",
                Short.class, preTenant)).isEqualTo((short) 480);
        assertThat(jdbc.queryForObject("SELECT mobile_presence_max_silence_minutes FROM tenant WHERE tenant_id = ?",
                Short.class, insertTenant())).isEqualTo((short) 480);
    }

    @Test
    @DisplayName("V175: CHECK mobile_presence_max_silence_minutes 15..1440 (granice wlacznie), NOT NULL")
    void maxSilenceConstraint() {
        UUID t = insertTenant();
        for (int ok : new int[] {15, 1440, 480}) {
            assertThat(jdbc.update(
                    "UPDATE tenant SET mobile_presence_max_silence_minutes = ? WHERE tenant_id = ?", ok, t))
                    .isEqualTo(1);
        }
        for (int bad : new int[] {14, 1441, 0, -1}) {
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE tenant SET mobile_presence_max_silence_minutes = ? WHERE tenant_id = ?", bad, t))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("chk_tenant_mobile_presence_max_silence");
        }
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE tenant SET mobile_presence_max_silence_minutes = NULL WHERE tenant_id = ?", t))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static UUID insertTenant() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO tenant (tenant_id, name) VALUES (?, ?)", id, "BE-358 " + id);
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
