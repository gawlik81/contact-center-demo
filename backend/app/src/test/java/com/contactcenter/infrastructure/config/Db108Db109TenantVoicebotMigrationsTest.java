package com.contactcenter.infrastructure.config;

import com.contactcenter.support.TestcontainersSupport;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DB-108 (V156 {@code tenant.ai_agents_enabled}) i DB-109 (V157 {@code tenant_voicebot_config}), EPIC-35, na
 * prawdziwym PostgreSQL (Testcontainers, pelny lancuch Flyway). Baza "pre" jest budowana tuz przed pierwsza migracja
 * DB-108 (wersje wyznaczane dynamicznie po opisie), w niej siany jest tenant - dowod, ze istniejace wiersze dostaja
 * {@code FALSE} bez backfillu. Potem migracja jest pinowana do OSTATNIEJ migracji tych ticketow (kolejne, niezwiazane
 * tickety nie moga zepsuc testu).
 */
@Testcontainers
@DisplayName("DB-108/DB-109: tenant.ai_agents_enabled (V156), tenant_voicebot_config (V157)")
class Db108Db109TenantVoicebotMigrationsTest {

    static {
        TestcontainersSupport.ensureDockerApiVersion();
    }

    private static final String DB = "cc_db108_109";
    private static final String USER = "cc_test";
    private static final String PASSWORD = "cc_test";
    private static final String TABLE = "tenant_voicebot_config";
    private static final String SHA = "decode(repeat('ab', 32), 'hex')";

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("postgres").withUsername(USER).withPassword(PASSWORD);

    private static JdbcTemplate jdbc;
    private static UUID preTenant;

    @BeforeAll
    static void migrate() throws Exception {
        try (Connection admin = connect("postgres"); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE " + DB);
        }
        List<MigrationInfo> chain = Arrays.stream(flyway().load().info().all())
                .filter(m -> m.getVersion() != null)
                .sorted(Comparator.comparing(MigrationInfo::getVersion))
                .toList();
        MigrationVersion first = versionOf(chain, "tenant ai agents enabled");
        MigrationVersion last = versionOf(chain, "create tenant voicebot config");
        MigrationVersion before = chain.get(indexOf(chain, first) - 1).getVersion();

        flyway().target(before).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(jdbcUrl(DB), USER, PASSWORD));
        preTenant = insertTenant("DB-108 pre-existing");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_name = 'tenant' AND column_name = 'ai_agents_enabled'", Integer.class)).isZero();

        flyway().target(last).load().migrate();
    }

    // =============================================================================================
    // DB-108: tenant.ai_agents_enabled (V156)
    // =============================================================================================

    @Test
    @DisplayName("V156: kolumna BOOLEAN NOT NULL DEFAULT FALSE; istniejacy tenant = FALSE (bez backfillu); nowy tenant = FALSE")
    void aiAgentsEnabled_structureAndBackfill() {
        Map<String, Object> col = jdbc.queryForMap("SELECT data_type, is_nullable, column_default FROM information_schema.columns "
                + "WHERE table_name = 'tenant' AND column_name = 'ai_agents_enabled'");
        assertThat(col).containsEntry("data_type", "boolean").containsEntry("is_nullable", "NO");
        assertThat((String) col.get("column_default")).isEqualToIgnoringCase("false");

        assertThat(jdbc.queryForObject("SELECT ai_agents_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, preTenant))
                .isFalse();
        UUID fresh = insertTenant("DB-108 fresh");
        assertThat(jdbc.queryForObject("SELECT ai_agents_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, fresh))
                .isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenant WHERE ai_agents_enabled", Integer.class)).isZero();

        assertThatThrownBy(() -> jdbc.update("UPDATE tenant SET ai_agents_enabled = NULL WHERE tenant_id = ?", fresh))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update("UPDATE tenant SET ai_agents_enabled = TRUE WHERE tenant_id = ?", fresh)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT ai_agents_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, fresh))
                .isTrue();
    }

    @Test
    @DisplayName("V156: kolumna poza JSONB tenant.config (config bez klucza), COMMENT opisuje uprawnienie platformy, tenant bez RLS")
    void aiAgentsEnabled_outsideConfigAndDocumented() {
        assertThat(jdbc.queryForObject("SELECT col_description('tenant'::regclass, (SELECT attnum FROM pg_attribute "
                + "WHERE attrelid = 'tenant'::regclass AND attname = 'ai_agents_enabled'))", String.class))
                .contains("SUPER_ADMIN").contains("NIE jest przelacznik").contains("tenant_voicebot_config.enabled");
        assertThat(jdbc.queryForObject("SELECT config::text FROM tenant WHERE tenant_id = ?", String.class, preTenant))
                .doesNotContain("ai_agents");
        assertThat(jdbc.queryForObject("SELECT relrowsecurity FROM pg_class WHERE oid = 'tenant'::regclass", Boolean.class))
                .isFalse();
    }

    // =============================================================================================
    // DB-109: tenant_voicebot_config (V157)
    // =============================================================================================

    @Test
    @DisplayName("V157: struktura - kolumny, typy, NOT NULL i domyslne wartosci zgodne ze specyfikacja")
    void table_structure() {
        List<Map<String, Object>> cols = jdbc.queryForList("SELECT column_name, data_type, character_maximum_length, "
                + "is_nullable, column_default FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = ? ORDER BY ordinal_position", TABLE);
        assertThat(cols).extracting(c -> c.get("column_name")).containsExactly(
                "id", "tenant_id", "provider", "region", "enabled", "agent_id", "api_key_encrypted", "webhook_secret_encrypted",
                "tool_secret_sha256", "tool_secret_rotated_at", "tool_secret_previous_sha256",
                "tool_secret_previous_expires_at", "max_concurrent_calls", "version", "updated_by", "created_at",
                "updated_at");
        Map<String, Map<String, Object>> by = new java.util.HashMap<>();
        cols.forEach(c -> by.put((String) c.get("column_name"), c));
        assertThat(by.get("id")).containsEntry("data_type", "uuid").containsEntry("is_nullable", "NO");
        assertThat(by.get("tenant_id")).containsEntry("data_type", "uuid").containsEntry("is_nullable", "NO");
        assertThat(by.get("provider")).containsEntry("character_maximum_length", 30).containsEntry("is_nullable", "NO");
        assertThat(by.get("region")).containsEntry("character_maximum_length", 2).containsEntry("is_nullable", "NO");
        assertThat(by.get("enabled")).containsEntry("data_type", "boolean").containsEntry("is_nullable", "NO");
        assertThat(by.get("agent_id")).containsEntry("character_maximum_length", 100).containsEntry("is_nullable", "YES");
        assertThat(by.get("api_key_encrypted")).containsEntry("data_type", "text").containsEntry("is_nullable", "YES");
        assertThat(by.get("webhook_secret_encrypted")).containsEntry("data_type", "text").containsEntry("is_nullable", "YES");
        assertThat(by.get("tool_secret_sha256")).containsEntry("data_type", "bytea");
        assertThat(by.get("tool_secret_previous_sha256")).containsEntry("data_type", "bytea");
        assertThat(by.get("tool_secret_rotated_at")).containsEntry("data_type", "timestamp with time zone");
        assertThat(by.get("tool_secret_previous_expires_at")).containsEntry("data_type", "timestamp with time zone");
        assertThat(by.get("max_concurrent_calls")).containsEntry("data_type", "integer").containsEntry("is_nullable", "YES");
        assertThat(by.get("version")).containsEntry("data_type", "bigint").containsEntry("is_nullable", "NO");
        assertThat(by.get("updated_by")).containsEntry("data_type", "uuid").containsEntry("is_nullable", "YES");
        assertThat(by.get("created_at")).containsEntry("data_type", "timestamp with time zone").containsEntry("is_nullable", "NO");
        assertThat(by.get("updated_at")).containsEntry("data_type", "timestamp with time zone").containsEntry("is_nullable", "NO");
        // FK: tenant_id (CASCADE) oraz updated_by -> app_user (SET NULL, jak V136)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conrelid = 'tenant_voicebot_config'::regclass "
                + "AND contype = 'f'", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT confdeltype::text FROM pg_constraint WHERE conrelid = 'tenant_voicebot_config'::regclass "
                + "AND contype = 'f' AND confrelid = 'app_user'::regclass", String.class)).isEqualTo("n");
    }

    @Test
    @DisplayName("V157: wiersz minimalny dostaje wartosci domyslne (ELEVENLABS, enabled=FALSE, limit NULL, version 0)")
    void table_defaults() {
        UUID t = insertTenant("DB-109 defaults");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id) VALUES (?)", t);
        Map<String, Object> row = jdbc.queryForMap("SELECT provider, region, enabled, max_concurrent_calls, version, id, "
                + "created_at IS NOT NULL AS has_created, updated_at IS NOT NULL AS has_updated "
                + "FROM tenant_voicebot_config WHERE tenant_id = ?", t);
        assertThat(row).containsEntry("provider", "ELEVENLABS").containsEntry("region", "US").containsEntry("enabled", false)
                .containsEntry("max_concurrent_calls", null).containsEntry("version", 0L)
                .containsEntry("has_created", true).containsEntry("has_updated", true);
        assertThat(row.get("id")).isNotNull();
    }

    @Test
    @DisplayName("CHECK/UNIQUE: ujemny limit, enabled bez agenta/klucza/skrotu, zla dlugosc skrotu, zly provider, para rotacji, drugi wiersz tenanta")
    void table_constraints() {
        UUID t = insertTenant("DB-109 checks");

        // limit: 0 i NULL i dodatnie OK; ujemny odrzucony
        for (String ok : List.of("NULL", "0", "1", "1000")) {
            UUID tt = insertTenant("DB-109 limit " + ok);
            jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, max_concurrent_calls) VALUES (?, " + ok + ")", tt);
        }
        assertViolates("chk_tvc_max_concurrent_calls",
                "INSERT INTO tenant_voicebot_config (tenant_id, max_concurrent_calls) VALUES ('" + t + "', -1)");

        // provider spoza listy
        assertViolates("chk_tvc_provider",
                "INSERT INTO tenant_voicebot_config (tenant_id, provider) VALUES ('" + t + "', 'OPENAI')");

        // region: tylko US/EU/IN/SG (NOT NULL)
        for (String ok : List.of("US", "EU", "IN", "SG")) {
            UUID tr = insertTenant("DB-109 region " + ok);
            jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, region) VALUES (?, ?)", tr, ok);
        }
        for (String bad : List.of("us", "DE", "", "XX")) {
            assertViolates("chk_tvc_region",
                    "INSERT INTO tenant_voicebot_config (tenant_id, region) VALUES ('" + t + "', '" + bad + "')");
        }
        assertThatThrownBy(() -> jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, region) VALUES (?, NULL)", t))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("null value in column \"region\"")
                .rootCause().isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23502"));

        // enabled=TRUE wymaga agent_id + api_key_encrypted + tool_secret_sha256 (kazdy brak osobno)
        assertViolates("chk_tvc_enabled_requires_complete",
                "INSERT INTO tenant_voicebot_config (tenant_id, enabled, api_key_encrypted, tool_secret_sha256) "
                        + "VALUES ('" + t + "', TRUE, 'enc', " + SHA + ")");
        assertViolates("chk_tvc_enabled_requires_complete",
                "INSERT INTO tenant_voicebot_config (tenant_id, enabled, agent_id, tool_secret_sha256) "
                        + "VALUES ('" + t + "', TRUE, 'agent_1', " + SHA + ")");
        assertViolates("chk_tvc_enabled_requires_complete",
                "INSERT INTO tenant_voicebot_config (tenant_id, enabled, agent_id, api_key_encrypted) "
                        + "VALUES ('" + t + "', TRUE, 'agent_1', 'enc')");
        // enabled=FALSE moze byc niekompletne (konfiguracja w toku)
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, enabled, agent_id) VALUES (?, FALSE, 'agent_1')", t);

        // dlugosc skrotu: dokladnie 32 bajty (aktualny i poprzedni)
        UUID t2 = insertTenant("DB-109 sha len");
        assertViolates("chk_tvc_tool_secret_len",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_sha256) VALUES ('" + t2 + "', decode('abcd', 'hex'))");
        assertViolates("chk_tvc_tool_secret_len",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_sha256) VALUES ('" + t2
                        + "', decode(repeat('ab', 33), 'hex'))");
        assertViolates("chk_tvc_tool_secret_prev_len",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_previous_sha256, tool_secret_previous_expires_at) "
                        + "VALUES ('" + t2 + "', decode('abcd', 'hex'), now())");

        // para: poprzedni skrot <-> data wygasniecia (oba albo zadne)
        assertViolates("chk_tvc_tool_secret_prev_pair",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_sha256, tool_secret_rotated_at, tool_secret_previous_sha256) "
                        + "VALUES ('" + t2 + "', " + SHA + ", now(), decode(repeat('cd', 32), 'hex'))");
        assertViolates("chk_tvc_tool_secret_prev_pair",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_previous_expires_at) VALUES ('" + t2 + "', now())");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_sha256, tool_secret_rotated_at, "
                + "tool_secret_previous_sha256, tool_secret_previous_expires_at) VALUES (?, " + SHA + ", now(), "
                + "decode(repeat('cd', 32), 'hex'), now() + interval '24 hours')", t2);

        // puste wartosci nie licza sie jako konfiguracja
        UUID t3 = insertTenant("DB-109 blank");
        assertViolates("chk_tvc_agent_id_not_blank",
                "INSERT INTO tenant_voicebot_config (tenant_id, agent_id) VALUES ('" + t3 + "', '   ')");
        assertViolates("chk_tvc_api_key_not_blank",
                "INSERT INTO tenant_voicebot_config (tenant_id, api_key_encrypted) VALUES ('" + t3 + "', '')");
        assertViolates("chk_tvc_api_key_not_blank",
                "INSERT INTO tenant_voicebot_config (tenant_id, api_key_encrypted) VALUES ('" + t3 + "', '   ')");

        // rotacja (M2): poprzedni skrot bez aktualnego, poprzedni == aktualny, aktualny bez rotated_at (i odwrotnie)
        UUID t5 = insertTenant("DB-109 rotation");
        assertViolates("chk_tvc_tool_secret_prev_needs_current",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_previous_sha256, tool_secret_previous_expires_at) "
                        + "VALUES ('" + t5 + "', " + SHA + ", now())");
        assertViolates("chk_tvc_tool_secret_prev_differs",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_sha256, tool_secret_rotated_at, "
                        + "tool_secret_previous_sha256, tool_secret_previous_expires_at) VALUES ('" + t5 + "', " + SHA + ", now(), "
                        + SHA + ", now() + interval '1 hour')");
        assertViolates("chk_tvc_tool_secret_rotated_pair",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_sha256) VALUES ('" + t5 + "', " + SHA + ")");
        assertViolates("chk_tvc_tool_secret_rotated_pair",
                "INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_rotated_at) VALUES ('" + t5 + "', now())");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, tool_secret_sha256, tool_secret_rotated_at, "
                + "tool_secret_previous_sha256, tool_secret_previous_expires_at) VALUES (?, " + SHA + ", now(), "
                + "decode(repeat('cd', 32), 'hex'), now() + interval '24 hours')", t5);

        // UNIQUE (tenant_id): drugi wiersz dla tego samego tenanta
        assertViolates("uq_tenant_voicebot_config",
                "INSERT INTO tenant_voicebot_config (tenant_id) VALUES ('" + t + "')");

        // UPDATE nie omija CHECK: pelny wiersz mozna wlaczyc, ale zerwanie klucza przy enabled=TRUE jest odrzucone
        UUID t4 = insertTenant("DB-109 update");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, enabled, agent_id, api_key_encrypted, tool_secret_sha256, "
                + "tool_secret_rotated_at) VALUES (?, TRUE, 'agent_1', 'enc', " + SHA + ", now())", t4);
        assertViolates("chk_tvc_enabled_requires_complete",
                "UPDATE tenant_voicebot_config SET api_key_encrypted = NULL WHERE tenant_id = '" + t4 + "'");
    }

    @Test
    @DisplayName("FK tenant_id: nieistniejacy tenant odrzucony; ON DELETE CASCADE usuwa konfiguracje wraz z tenantem")
    void table_foreignKeyAndCascade() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id) VALUES (?)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);

        UUID t = insertTenant("DB-109 cascade");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id) VALUES (?)", t);
        UUID other = insertTenant("DB-109 cascade other");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id) VALUES (?)", other);

        jdbc.update("DELETE FROM tenant WHERE tenant_id = ?", t);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?", Integer.class, t))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenant_voicebot_config WHERE tenant_id = ?", Integer.class, other))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("RLS: ENABLE + FORCE, jedna polityka ALL na app.current_tenant_id z WITH CHECK, GRANT app_user, tabela w klasie TENANT walidatora")
    void table_rlsGrantsAndValidator() {
        Map<String, Object> rel = jdbc.queryForMap("SELECT relrowsecurity, relforcerowsecurity FROM pg_class "
                + "WHERE oid = 'tenant_voicebot_config'::regclass");
        assertThat(rel).containsEntry("relrowsecurity", true).containsEntry("relforcerowsecurity", true);
        List<Map<String, Object>> policies = jdbc.queryForList(
                "SELECT cmd, qual, with_check FROM pg_policies WHERE tablename = 'tenant_voicebot_config'");
        assertThat(policies).hasSize(1);
        assertThat(policies.get(0).get("cmd")).isEqualTo("ALL");
        assertThat((String) policies.get(0).get("qual")).contains("app.current_tenant_id");
        assertThat((String) policies.get(0).get("with_check")).contains("app.current_tenant_id");
        for (String priv : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege('app_user', 'tenant_voicebot_config', ?)",
                    Boolean.class, priv)).as("app_user %s", priv).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT has_table_privilege('app_user', 'tenant_voicebot_config', 'TRUNCATE')",
                Boolean.class)).isFalse();
        assertThat(jdbc.queryForList("SELECT privilege_type FROM information_schema.role_table_grants "
                + "WHERE table_name = 'tenant_voicebot_config' AND grantee = 'PUBLIC'", String.class)).isEmpty();

        RlsValidationService service = new RlsValidationService(jdbc);
        assertThat(service.findTenantClassTables()).contains("tenant_voicebot_config");
        assertThat(service.findCommandCoverageViolations(service.findTenantClassTables()))
                .noneMatch(v -> "tenant_voicebot_config".equals(v.table()));
    }

    @Test
    @DisplayName("RLS pod app_user (bez BYPASSRLS): tenant A nie czyta ani nie zapisuje wiersza tenanta B; brak GUC = brak dostepu")
    void table_rlsIsolationUnderAppUser() throws Exception {
        UUID a = insertTenant("DB-109 rls A");
        UUID b = insertTenant("DB-109 rls B");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, agent_id, max_concurrent_calls) VALUES (?, 'agent_b', 7)", b);

        // brak GUC (swieze polaczenie, GUC nigdy nie ustawiony): zero wierszy, zapis odrzucony
        try (Connection c = connect(DB); Statement st = c.createStatement()) {
            st.execute("SET ROLE app_user");
            try {
                try (var rs = st.executeQuery("SELECT count(*) FROM tenant_voicebot_config")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isZero();
                }
                assertThat(st.executeUpdate("UPDATE tenant_voicebot_config SET max_concurrent_calls = 1")).isZero();
                assertThat(st.executeUpdate("DELETE FROM tenant_voicebot_config")).isZero();
                assertThatThrownBy(() -> st.execute("INSERT INTO tenant_voicebot_config (tenant_id) VALUES ('" + a + "')"))
                        .isInstanceOf(SQLException.class)
                        .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo("42501");
            } finally {
                st.execute("RESET ROLE");
            }
        }

        // GUC = tenant A
        try (Connection c = connect(DB); Statement st = c.createStatement()) {
            st.execute("SET ROLE app_user");
            try {
                st.execute("SELECT set_config('app.current_tenant_id', '" + a + "', false)");
                st.execute("INSERT INTO tenant_voicebot_config (tenant_id, agent_id, max_concurrent_calls) VALUES ('"
                        + a + "', 'agent_a', 3)");
                // INSERT cudzego tenanta (WITH CHECK) i losowego tenanta -> 42501
                assertThatThrownBy(() -> st.execute("INSERT INTO tenant_voicebot_config (tenant_id) VALUES ('" + b + "')"))
                        .isInstanceOf(SQLException.class)
                        .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo("42501");
                // SELECT tylko wlasny wiersz
                try (var rs = st.executeQuery("SELECT tenant_id, agent_id FROM tenant_voicebot_config")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getObject(1, UUID.class)).isEqualTo(a);
                    assertThat(rs.getString(2)).isEqualTo("agent_a");
                    assertThat(rs.next()).isFalse();
                }
                // UPDATE/DELETE cudzego wiersza po tenant_id = 0 wierszy
                assertThat(st.executeUpdate("UPDATE tenant_voicebot_config SET max_concurrent_calls = 99 WHERE tenant_id = '" + b + "'")).isZero();
                assertThat(st.executeUpdate("DELETE FROM tenant_voicebot_config WHERE tenant_id = '" + b + "'")).isZero();
                // przepisanie wlasnego wiersza na cudzego tenanta (WITH CHECK na UPDATE) -> 42501
                assertThatThrownBy(() -> st.execute("UPDATE tenant_voicebot_config SET tenant_id = '" + b + "' WHERE tenant_id = '" + a + "'"))
                        .isInstanceOf(SQLException.class)
                        .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo("42501");
                // wlasny wiersz: UPDATE z optymistycznym inkrementem wersji i DELETE dzialaja
                assertThat(st.executeUpdate("UPDATE tenant_voicebot_config SET max_concurrent_calls = 4, version = version + 1 "
                        + "WHERE tenant_id = '" + a + "'")).isEqualTo(1);
            } finally {
                st.execute("RESET ROLE");
            }
        }
        assertThat(jdbc.queryForObject("SELECT max_concurrent_calls FROM tenant_voicebot_config WHERE tenant_id = ?",
                Integer.class, b)).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT version FROM tenant_voicebot_config WHERE tenant_id = ?",
                Long.class, a)).isEqualTo(1L);

        // GUC = tenant B widzi tylko B
        try (Connection c = connect(DB); Statement st = c.createStatement()) {
            st.execute("SET ROLE app_user");
            try {
                st.execute("SELECT set_config('app.current_tenant_id', '" + b + "', false)");
                try (var rs = st.executeQuery("SELECT agent_id FROM tenant_voicebot_config")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString(1)).isEqualTo("agent_b");
                    assertThat(rs.next()).isFalse();
                }
                assertThat(st.executeUpdate("DELETE FROM tenant_voicebot_config WHERE tenant_id = '" + b + "'")).isEqualTo(1);
            } finally {
                st.execute("RESET ROLE");
            }
        }
    }

    @Test
    @DisplayName("COMMENT: tabela i kolumny sekretow wprost oznaczone jako SEKRET; limit opisuje NULL/0")
    void table_comments() {
        assertThat(jdbc.queryForObject("SELECT obj_description('tenant_voicebot_config'::regclass, 'pg_class')", String.class))
                .contains("SEKRETY").contains("nigdy nie eksponowac").contains("tenant_ai_config");
        for (String secret : List.of("api_key_encrypted", "webhook_secret_encrypted", "tool_secret_sha256",
                "tool_secret_previous_sha256")) {
            assertThat(columnComment(secret)).as(secret).startsWith("SEKRET");
        }
        assertThat(columnComment("max_concurrent_calls")).contains("NULL").contains("0").contains("1000");
        assertThat(columnComment("updated_by")).contains("ON DELETE SET NULL");
        assertThat(columnComment("api_key_encrypted")).contains("PRZED szyfrowaniem");
    }

    @Test
    @DisplayName("updated_by: FK do app_user odrzuca nieistniejacego uzytkownika; usuniecie uzytkownika zeruje pole (SET NULL)")
    void table_updatedByForeignKey() {
        UUID t = insertTenant("DB-109 updated_by");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, updated_by) VALUES (?, ?)",
                t, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'ADMIN', ?, ?)",
                user, t, "db109-" + user + "@example.test", "x".repeat(60));
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, updated_by) VALUES (?, ?)", t, user);
        jdbc.update("DELETE FROM app_user WHERE user_id = ?", user);
        assertThat(jdbc.queryForObject("SELECT updated_by FROM tenant_voicebot_config WHERE tenant_id = ?", UUID.class, t))
                .isNull();
    }

    @Test
    @DisplayName("GUC na polaczeniu po wczesniejszym set_config+commit = '' -> odczyt bez ponownego ustawienia daje 22P02 (fail-closed, kontrakt wzorca)")
    void table_reusedConnectionWithoutGucFailsClosed() throws Exception {
        UUID a = insertTenant("DB-109 pooled");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id) VALUES (?)", a);
        try (Connection c = connect(DB); Statement st = c.createStatement()) {
            st.execute("SET ROLE app_user");
            try {
                c.setAutoCommit(false);
                st.execute("SELECT set_config('app.current_tenant_id', '" + a + "', true)");
                try (var rs = st.executeQuery("SELECT count(*) FROM tenant_voicebot_config")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
                c.commit();
                assertThatThrownBy(() -> {
                    try (var rs = st.executeQuery("SELECT count(*) FROM tenant_voicebot_config")) {
                        rs.next();
                    }
                }).isInstanceOf(SQLException.class)
                        .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo("22P02");
                c.rollback();
            } finally {
                c.setAutoCommit(true);
                st.execute("RESET ROLE");
            }
        }
    }

    @Test
    @DisplayName("idempotencja: ponowne zastosowanie SQL V156 i V157 nie rzuca bledu i nie zmienia ksztaltu (RLS, FORCE, polityka, dane)")
    void migrations_reapplyIsIdempotent() throws Exception {
        UUID t = insertTenant("DB-109 reapply");
        jdbc.update("INSERT INTO tenant_voicebot_config (tenant_id, agent_id) VALUES (?, 'keep')", t);
        for (String file : List.of("V156__tenant_ai_agents_enabled.sql", "V157__create_tenant_voicebot_config.sql")) {
            String sql;
            try (var in = getClass().getResourceAsStream("/db/migration/" + file)) {
                assertThat(in).as(file).isNotNull();
                sql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            try (Connection c = connect(DB); Statement st = c.createStatement()) {
                c.setAutoCommit(false);
                st.execute(sql);
                c.commit();
            }
        }
        assertThat(jdbc.queryForObject("SELECT agent_id FROM tenant_voicebot_config WHERE tenant_id = ?", String.class, t))
                .isEqualTo("keep");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_policies WHERE tablename = 'tenant_voicebot_config'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT relforcerowsecurity FROM pg_class WHERE oid = 'tenant_voicebot_config'::regclass",
                Boolean.class)).isTrue();
    }

    // =============================================================================================
    // helpers
    // =============================================================================================

    private static String columnComment(String column) {
        return jdbc.queryForObject("SELECT col_description('tenant_voicebot_config'::regclass, (SELECT attnum FROM pg_attribute "
                + "WHERE attrelid = 'tenant_voicebot_config'::regclass AND attname = ?))", String.class, column);
    }

    /** Wykonuje DML jako superuser (poza RLS) i oczekuje naruszenia danego ograniczenia. */
    private static void assertViolates(String constraint, String sql) {
        assertThatThrownBy(() -> jdbc.update(sql))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    private static UUID insertTenant(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO tenant (tenant_id, name) VALUES (?, ?)", id, name);
        return id;
    }

    private static FluentConfiguration flyway() {
        return Flyway.configure().dataSource(jdbcUrl(DB), USER, PASSWORD).locations("classpath:db/migration");
    }

    private static MigrationVersion versionOf(List<MigrationInfo> chain, String description) {
        return chain.stream().filter(m -> description.equals(m.getDescription())).map(MigrationInfo::getVersion)
                .findFirst().orElseThrow(() -> new AssertionError("brak migracji '" + description + "'"));
    }

    private static int indexOf(List<MigrationInfo> chain, MigrationVersion v) {
        for (int i = 0; i < chain.size(); i++) {
            if (chain.get(i).getVersion().equals(v)) {
                return i;
            }
        }
        throw new AssertionError("brak wersji " + v);
    }

    private static Connection connect(String db) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(db), USER, PASSWORD);
    }

    private static String jdbcUrl(String db) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + db;
    }
}
