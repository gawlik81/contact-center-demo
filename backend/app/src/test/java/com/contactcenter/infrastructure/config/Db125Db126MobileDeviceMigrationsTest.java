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
 * DB-125 (V171: {@code agent_mobile_device}, {@code app_user.voice_endpoint}, {@code tenant.mobile_app_enabled}) i
 * DB-126 (V172: kolumny Push Credential FCM w {@code tenant_twilio_config}), EPIC-36, na prawdziwym PostgreSQL
 * (Testcontainers, pelny lancuch Flyway). Baza "pre" jest budowana tuz przed pierwsza migracja DB-125 (wersje wyznaczane
 * dynamicznie po opisie), w niej siane sa tenant, uzytkownik i konfiguracja Twilio - dowod, ze istniejace wiersze dostaja
 * WEB / FALSE / NULL bez backfillu. Potem migracja jest pinowana do OSTATNIEJ migracji tych ticketow.
 */
@Testcontainers
@DisplayName("DB-125/DB-126: agent_mobile_device, voice_endpoint, mobile_app_enabled (V171), Push Credential FCM (V172)")
class Db125Db126MobileDeviceMigrationsTest {

    static {
        TestcontainersSupport.ensureDockerApiVersion();
    }

    private static final String DB = "cc_db125_126";
    private static final String USER = "cc_test";
    private static final String PASSWORD = "cc_test";
    private static final String TABLE = "agent_mobile_device";

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("postgres").withUsername(USER).withPassword(PASSWORD);

    private static JdbcTemplate jdbc;
    private static UUID preTenant;
    private static UUID preUser;

    @BeforeAll
    static void migrate() throws Exception {
        try (Connection admin = connect("postgres"); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE " + DB);
        }
        List<MigrationInfo> chain = Arrays.stream(flyway().load().info().all())
                .filter(m -> m.getVersion() != null)
                .sorted(Comparator.comparing(MigrationInfo::getVersion))
                .toList();
        MigrationVersion first = versionOf(chain, "create agent mobile device");
        MigrationVersion last = versionOf(chain, "tenant twilio config push credential fcm");
        MigrationVersion before = chain.get(indexOf(chain, first) - 1).getVersion();

        flyway().target(before).load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(jdbcUrl(DB), USER, PASSWORD));
        preTenant = insertTenant("DB-125 pre-existing");
        preUser = insertUser(preTenant, "pre");
        jdbc.update("INSERT INTO tenant_twilio_config (tenant_id, account_sid, auth_token) VALUES (?, 'ACtest', 'enc')",
                preTenant);
        assertThat(columnCount("app_user", "voice_endpoint")).isZero();

        flyway().target(last).load().migrate();
    }

    // ---------------------------------------------------------------- DB-125: istniejace dane

    @Test
    @DisplayName("V171: istniejacy uzytkownik = WEB, voice_endpoint_changed_at NULL; istniejacy i nowy tenant mobile_app_enabled = FALSE")
    void existingRowsGetDefaults() {
        assertThat(jdbc.queryForObject("SELECT voice_endpoint FROM app_user WHERE user_id = ?", String.class, preUser))
                .isEqualTo("WEB");
        assertThat(jdbc.queryForObject("SELECT voice_endpoint_changed_at FROM app_user WHERE user_id = ?",
                java.sql.Timestamp.class, preUser)).isNull();
        assertThat(jdbc.queryForObject("SELECT mobile_app_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, preTenant))
                .isFalse();
        UUID fresh = insertTenant("DB-125 fresh");
        assertThat(jdbc.queryForObject("SELECT mobile_app_enabled FROM tenant WHERE tenant_id = ?", Boolean.class, fresh))
                .isFalse();
        UUID freshUser = insertUser(fresh, "fresh");
        assertThat(jdbc.queryForObject("SELECT voice_endpoint FROM app_user WHERE user_id = ?", String.class, freshUser))
                .isEqualTo("WEB");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenant WHERE mobile_app_enabled", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE voice_endpoint <> 'WEB'", Integer.class)).isZero();
    }

    @Test
    @DisplayName("V171: voice_endpoint CHECK (WEB, MOBILE) i NOT NULL; mobile_app_enabled NOT NULL")
    void voiceEndpointConstraints() {
        UUID t = insertTenant("DB-125 voice endpoint");
        UUID u = insertUser(t, "ve");
        assertThat(jdbc.update("UPDATE app_user SET voice_endpoint = 'MOBILE', voice_endpoint_changed_at = now() "
                + "WHERE user_id = ?", u)).isEqualTo(1);
        assertViolates("chk_app_user_voice_endpoint", "UPDATE app_user SET voice_endpoint = 'SIP' WHERE user_id = '" + u + "'");
        assertViolates("chk_app_user_voice_endpoint", "UPDATE app_user SET voice_endpoint = 'web' WHERE user_id = '" + u + "'");
        assertThatThrownBy(() -> jdbc.update("UPDATE app_user SET voice_endpoint = NULL WHERE user_id = ?", u))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE tenant SET mobile_app_enabled = NULL WHERE tenant_id = ?", t))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update("UPDATE tenant SET mobile_app_enabled = TRUE WHERE tenant_id = ?", t)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- DB-125: agent_mobile_device

    @Test
    @DisplayName("V171: struktura agent_mobile_device - kolumny, NOT NULL, brak kolumn na token/push_environment")
    void table_structure() {
        List<Map<String, Object>> cols = jdbc.queryForList("SELECT column_name, data_type, is_nullable FROM "
                + "information_schema.columns WHERE table_schema = 'public' AND table_name = ? ORDER BY ordinal_position", TABLE);
        assertThat(cols).extracting(c -> c.get("column_name")).containsExactly(
                "device_id", "tenant_id", "user_id", "installation_id", "platform", "voice_identity", "auth_session_id",
                "app_version", "os_version", "device_model", "registered_at", "last_seen_at", "revoked_at", "revoke_reason");
        for (String notNull : List.of("device_id", "tenant_id", "user_id", "installation_id", "platform", "voice_identity",
                "registered_at")) {
            assertThat(cols).filteredOn(c -> notNull.equals(c.get("column_name")))
                    .singleElement().satisfies(c -> assertThat(c).containsEntry("is_nullable", "NO"));
        }
        assertThat(cols).filteredOn(c -> "auth_session_id".equals(c.get("column_name")))
                .singleElement().satisfies(c -> assertThat(c).containsEntry("is_nullable", "YES").containsEntry("data_type", "uuid"));
        // brak FK do refresh_token (tabela globalna), FK tylko tenant + app_user
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conrelid = 'agent_mobile_device'::regclass "
                + "AND contype = 'f'", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("V171: drugie aktywne urzadzenie tego samego uzytkownika narusza unikat; po uniewaznieniu mozna dodac nowe")
    void secondActiveDeviceViolatesUnique() {
        UUID t = insertTenant("DB-125 unique active");
        UUID u = insertUser(t, "ua");
        UUID inst1 = UUID.randomUUID();
        UUID inst2 = UUID.randomUUID();
        insertDevice(t, u, inst1);
        assertViolates("uq_amd_one_active_per_user", deviceSql(t, u, inst2));
        // uniewaznienie pierwszego -> drugie przechodzi; uniewaznione wiersze nie limituja liczby
        jdbc.update("UPDATE agent_mobile_device SET revoked_at = now(), revoke_reason = 'REPLACED' "
                + "WHERE tenant_id = ? AND installation_id = ?", t, inst1);
        insertDevice(t, u, inst2);
        jdbc.update("UPDATE agent_mobile_device SET revoked_at = now(), revoke_reason = 'LOGOUT' "
                + "WHERE tenant_id = ? AND installation_id = ?", t, inst2);
        insertDevice(t, u, UUID.randomUUID());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE tenant_id = ? AND revoked_at IS NULL",
                Integer.class, t)).isEqualTo(1);
        // reaktywacja uniewaznionego wiersza przy aktywnym innym tez narusza unikat
        assertViolates("uq_amd_one_active_per_user", "UPDATE agent_mobile_device SET revoked_at = NULL, revoke_reason = NULL "
                + "WHERE tenant_id = '" + t + "' AND installation_id = '" + inst1 + "'");
    }

    @Test
    @DisplayName("V171: unikat (tenant, instalacja, uzytkownik); ta sama instalacja u dwoch uzytkownikow (wspoldzielony telefon) dozwolona")
    void installationUserUniqueAndSharedPhone() {
        UUID t = insertTenant("DB-125 unique inst");
        UUID u1 = insertUser(t, "i1");
        UUID u2 = insertUser(t, "i2");
        UUID inst = UUID.randomUUID();
        insertDevice(t, u1, inst);
        assertViolates("uq_amd_tenant_installation_user", deviceSql(t, u1, inst));
        // uniewazniony wiersz tez blokuje duplikat (reaktywacja = UPDATE tego wiersza)
        jdbc.update("UPDATE agent_mobile_device SET revoked_at = now(), revoke_reason = 'LOGOUT' WHERE tenant_id = ?", t);
        assertViolates("uq_amd_tenant_installation_user", deviceSql(t, u1, inst));
        insertDevice(t, u2, inst);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE installation_id = ?", Integer.class, inst))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("V171: CHECK platform (tylko ANDROID), para revoked_at/revoke_reason, FK tenant/user, CASCADE przy usunieciu uzytkownika")
    void checksAndCascade() {
        UUID t = insertTenant("DB-125 checks");
        UUID u = insertUser(t, "ck");
        assertViolates("chk_amd_platform", "INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, "
                + "voice_identity) VALUES ('" + t + "', '" + u + "', '" + UUID.randomUUID() + "', 'IOS', 'x')");
        assertViolates("chk_amd_revoke_pair", "INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, "
                + "voice_identity, revoked_at) VALUES ('" + t + "', '" + u + "', '" + UUID.randomUUID() + "', 'ANDROID', 'x', now())");
        assertViolates("chk_amd_revoke_pair", "INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, "
                + "voice_identity, revoke_reason) VALUES ('" + t + "', '" + u + "', '" + UUID.randomUUID() + "', 'ANDROID', 'x', 'LOGOUT')");
        assertThatThrownBy(() -> jdbc.update(deviceSql(t, UUID.randomUUID(), UUID.randomUUID())))
                .isInstanceOf(DataIntegrityViolationException.class);

        insertDevice(t, u, UUID.randomUUID());
        jdbc.update("DELETE FROM app_user WHERE user_id = ?", u);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE tenant_id = ?", Integer.class, t)).isZero();
    }

    @Test
    @DisplayName("V171: RLS ENABLE + FORCE, jedna polityka ALL z WITH CHECK, GRANT app_user, tabela w klasie TENANT RlsValidationService")
    void rlsCatalogAndValidator() {
        Map<String, Object> rel = jdbc.queryForMap("SELECT relrowsecurity, relforcerowsecurity FROM pg_class "
                + "WHERE oid = 'agent_mobile_device'::regclass");
        assertThat(rel).containsEntry("relrowsecurity", true).containsEntry("relforcerowsecurity", true);
        List<Map<String, Object>> policies = jdbc.queryForList(
                "SELECT cmd, qual, with_check FROM pg_policies WHERE tablename = 'agent_mobile_device'");
        assertThat(policies).hasSize(1);
        assertThat(policies.get(0).get("cmd")).isEqualTo("ALL");
        assertThat((String) policies.get(0).get("qual")).contains("app.current_tenant_id");
        assertThat((String) policies.get(0).get("with_check")).contains("app.current_tenant_id");
        for (String priv : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
            assertThat(jdbc.queryForObject("SELECT has_table_privilege('app_user', 'agent_mobile_device', ?)",
                    Boolean.class, priv)).as("app_user %s", priv).isTrue();
        }
        assertThat(jdbc.queryForList("SELECT privilege_type FROM information_schema.role_table_grants "
                + "WHERE table_name = 'agent_mobile_device' AND grantee = 'PUBLIC'", String.class)).isEmpty();

        RlsValidationService service = new RlsValidationService(jdbc);
        assertThat(service.findTenantClassTables()).contains("agent_mobile_device");
        assertThat(service.findCommandCoverageViolations(service.findTenantClassTables()))
                .noneMatch(v -> "agent_mobile_device".equals(v.table()));
    }

    @Test
    @DisplayName("RLS pod app_user (bez BYPASSRLS): brak GUC = brak dostepu; tenant A nie widzi ani nie zapisuje wierszy tenanta B")
    void rlsIsolationUnderAppUser() throws Exception {
        UUID a = insertTenant("DB-125 rls A");
        UUID b = insertTenant("DB-125 rls B");
        UUID ua = insertUser(a, "rlsa");
        UUID ub = insertUser(b, "rlsb");
        insertDevice(b, ub, UUID.randomUUID());

        assertThat(jdbc.queryForObject("SELECT rolbypassrls FROM pg_roles WHERE rolname = 'app_user'", Boolean.class)).isFalse();

        // swieze polaczenie bez GUC: zero wierszy, zapis odrzucony
        try (Connection c = connect(DB); Statement st = c.createStatement()) {
            st.execute("SET ROLE app_user");
            try {
                try (var rs = st.executeQuery("SELECT count(*) FROM agent_mobile_device")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isZero();
                }
                assertThat(st.executeUpdate("UPDATE agent_mobile_device SET app_version = 'x'")).isZero();
                assertThat(st.executeUpdate("DELETE FROM agent_mobile_device")).isZero();
                assertThatThrownBy(() -> st.execute(deviceSql(a, ua, UUID.randomUUID())))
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
                st.execute(deviceSql(a, ua, UUID.randomUUID()));
                assertThatThrownBy(() -> st.execute(deviceSql(b, ub, UUID.randomUUID())))
                        .isInstanceOf(SQLException.class)
                        .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo("42501");
                try (var rs = st.executeQuery("SELECT tenant_id FROM agent_mobile_device")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getObject(1, UUID.class)).isEqualTo(a);
                    assertThat(rs.next()).isFalse();
                }
                assertThat(st.executeUpdate("UPDATE agent_mobile_device SET app_version = 'hack' WHERE tenant_id = '" + b + "'")).isZero();
                assertThat(st.executeUpdate("DELETE FROM agent_mobile_device WHERE tenant_id = '" + b + "'")).isZero();
                assertThatThrownBy(() -> st.execute("UPDATE agent_mobile_device SET tenant_id = '" + b + "' WHERE tenant_id = '" + a + "'"))
                        .isInstanceOf(SQLException.class)
                        .extracting(e -> ((SQLException) e).getSQLState()).isEqualTo("42501");
                assertThat(st.executeUpdate("UPDATE agent_mobile_device SET last_seen_at = now() WHERE tenant_id = '" + a + "'"))
                        .isEqualTo(1);
            } finally {
                st.execute("RESET ROLE");
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_mobile_device WHERE tenant_id = ? AND app_version IS NULL",
                Integer.class, b)).isEqualTo(1);

        // GUC = tenant B widzi tylko B
        try (Connection c = connect(DB); Statement st = c.createStatement()) {
            st.execute("SET ROLE app_user");
            try {
                st.execute("SELECT set_config('app.current_tenant_id', '" + b + "', false)");
                try (var rs = st.executeQuery("SELECT count(*) FROM agent_mobile_device")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            } finally {
                st.execute("RESET ROLE");
            }
        }
    }

    // ---------------------------------------------------------------- DB-126

    @Test
    @DisplayName("V172: istniejaca konfiguracja Twilio ma NULL w obu nowych kolumnach i pozostale dane bez zmian")
    void twilioConfigExistingRowsNull() {
        Map<String, Object> row = jdbc.queryForMap("SELECT account_sid, push_credential_sid_fcm, push_credentials_provisioned_at "
                + "FROM tenant_twilio_config WHERE tenant_id = ?", preTenant);
        assertThat(row).containsEntry("account_sid", "ACtest")
                .containsEntry("push_credential_sid_fcm", null).containsEntry("push_credentials_provisioned_at", null);
    }

    @Test
    @DisplayName("V172: kolumny nullable (VARCHAR, TIMESTAMPTZ), brak kolumn APN i brak kolumn na sekrety, mozna zapisac SID")
    void twilioConfigColumns() {
        Map<String, Object> sid = jdbc.queryForMap("SELECT data_type, is_nullable, character_maximum_length FROM "
                + "information_schema.columns WHERE table_name = 'tenant_twilio_config' AND column_name = 'push_credential_sid_fcm'");
        assertThat(sid).containsEntry("data_type", "character varying").containsEntry("is_nullable", "YES");
        Map<String, Object> at = jdbc.queryForMap("SELECT data_type, is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'tenant_twilio_config' AND column_name = 'push_credentials_provisioned_at'");
        assertThat(at).containsEntry("data_type", "timestamp with time zone").containsEntry("is_nullable", "YES");
        assertThat(columnCount("tenant_twilio_config", "push_credential_sid_apn")).isZero();
        assertThat(columnCount("tenant_twilio_config", "push_credential_sid_apn_sandbox")).isZero();

        UUID t = insertTenant("DB-126 write");
        jdbc.update("INSERT INTO tenant_twilio_config (tenant_id, account_sid, auth_token) VALUES (?, 'ACtest2', 'enc')", t);
        assertThat(jdbc.update("UPDATE tenant_twilio_config SET push_credential_sid_fcm = 'CRtest', "
                + "push_credentials_provisioned_at = now() WHERE tenant_id = ?", t)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT push_credential_sid_fcm FROM tenant_twilio_config WHERE tenant_id = ?",
                String.class, t)).isEqualTo("CRtest");
        // RLS tabeli nietkniete: FORCE nadal wlaczone
        assertThat(jdbc.queryForObject("SELECT relforcerowsecurity FROM pg_class WHERE oid = 'tenant_twilio_config'::regclass",
                Boolean.class)).isTrue();
    }

    @Test
    @DisplayName("V171: definicje indeksow - czesciowe predykaty i unikat (tenant, instalacja, uzytkownik) nie moga zniknac")
    void indexDefinitions() {
        String oneActive = indexDef("uq_amd_one_active_per_user");
        assertThat(oneActive).contains("UNIQUE INDEX").contains("(tenant_id, user_id)").contains("WHERE (revoked_at IS NULL)");
        String authSession = indexDef("idx_amd_auth_session");
        assertThat(authSession).doesNotContain("UNIQUE").contains("(tenant_id, auth_session_id)")
                .contains("auth_session_id IS NOT NULL").contains("revoked_at IS NULL");
        String tenantInstallationUser = jdbc.queryForObject("SELECT pg_get_indexdef(conindid) FROM pg_constraint "
                + "WHERE conname = 'uq_amd_tenant_installation_user'", String.class);
        assertThat(tenantInstallationUser).contains("UNIQUE INDEX").contains("(tenant_id, installation_id, user_id)")
                .doesNotContain("WHERE");
    }

    @Test
    @DisplayName("V171: chk_amd_voice_identity - tylko [A-Za-z0-9_], 1-121 znakow (format Twilio Voice); format mobilny przechodzi")
    void voiceIdentityCheck() {
        UUID t = insertTenant("DB-125 identity");
        UUID u = insertUser(t, "vi");
        String inst = UUID.randomUUID().toString();
        String valid = "agent_" + u.toString().replace("-", "") + "_" + inst.substring(0, 8);
        assertThat(jdbc.update(identitySql(t, u, inst, valid))).isEqualTo(1);
        jdbc.update("DELETE FROM agent_mobile_device WHERE tenant_id = ?", t);
        assertThat(jdbc.update(identitySql(t, u, inst, "A".repeat(121)))).isEqualTo(1);
        jdbc.update("DELETE FROM agent_mobile_device WHERE tenant_id = ?", t);
        for (String bad : List.of("agent-" + u, "client:agent_x", "agent x", "agent_\u0105", "", "A".repeat(122))) {
            assertViolates("chk_amd_voice_identity", identitySql(t, u, inst, bad));
        }
    }

    @Test
    @DisplayName("V171: voice_endpoint VARCHAR(16), CHECK dodany inline w ADD COLUMN nadal odrzuca niepoprawne wartosci")
    void voiceEndpointInlineCheck() {
        assertThat(jdbc.queryForObject("SELECT character_maximum_length FROM information_schema.columns "
                + "WHERE table_name = 'app_user' AND column_name = 'voice_endpoint'", Integer.class)).isEqualTo(16);
        assertThat(jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'chk_app_user_voice_endpoint' AND convalidated", String.class))
                .contains("WEB").contains("MOBILE");
        UUID t = insertTenant("DB-125 inline check");
        UUID u = insertUser(t, "ic");
        assertViolates("chk_app_user_voice_endpoint", "UPDATE app_user SET voice_endpoint = 'TELEPHONE' WHERE user_id = '" + u + "'");
    }

    @Test
    @DisplayName("V172: chk_ttc_push_credential_pair - SID i provisioned_at oba NULL albo oba ustawione")
    void twilioPushCredentialPairCheck() {
        UUID t = insertTenant("DB-126 pair");
        jdbc.update("INSERT INTO tenant_twilio_config (tenant_id, account_sid, auth_token) VALUES (?, 'ACpair', 'enc')", t);
        assertViolates("chk_ttc_push_credential_pair", "UPDATE tenant_twilio_config SET push_credential_sid_fcm = 'CRx' "
                + "WHERE tenant_id = '" + t + "'");
        assertViolates("chk_ttc_push_credential_pair", "UPDATE tenant_twilio_config SET push_credentials_provisioned_at = now() "
                + "WHERE tenant_id = '" + t + "'");
        assertThat(jdbc.update("UPDATE tenant_twilio_config SET push_credential_sid_fcm = 'CRx', "
                + "push_credentials_provisioned_at = now() WHERE tenant_id = ?", t)).isEqualTo(1);
        assertViolates("chk_ttc_push_credential_pair", "UPDATE tenant_twilio_config SET push_credential_sid_fcm = NULL "
                + "WHERE tenant_id = '" + t + "'");
        assertThat(jdbc.update("UPDATE tenant_twilio_config SET push_credential_sid_fcm = NULL, "
                + "push_credentials_provisioned_at = NULL WHERE tenant_id = ?", t)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    private static String indexDef(String name) {
        return jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE tablename = 'agent_mobile_device' AND indexname = ?",
                String.class, name);
    }

    private static String identitySql(UUID tenant, UUID user, String installation, String identity) {
        return "INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity) VALUES ('"
                + tenant + "', '" + user + "', '" + installation + "', 'ANDROID', '" + identity + "')";
    }

    private static String deviceSql(UUID tenant, UUID user, UUID installation) {
        return "INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity) VALUES ('"
                + tenant + "', '" + user + "', '" + installation + "', 'ANDROID', 'agent_" + user.toString().replace("-", "")
                + "_" + installation.toString().substring(0, 8) + "')";
    }

    private static void insertDevice(UUID tenant, UUID user, UUID installation) {
        jdbc.update(deviceSql(tenant, user, installation));
    }

    private static int columnCount(String table, String column) {
        return jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND table_name = ? AND column_name = ?", Integer.class, table, column);
    }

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

    private static UUID insertUser(UUID tenant, String tag) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                id, tenant, tag + "-" + id + "@example.test", "hash");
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
