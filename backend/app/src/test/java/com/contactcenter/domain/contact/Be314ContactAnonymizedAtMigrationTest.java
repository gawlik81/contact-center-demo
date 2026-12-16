package com.contactcenter.domain.contact;

import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-314 (V162): {@code contact.anonymized_at} on a real PostgreSQL (Testcontainers, full Flyway chain):
 * the column, its setting by {@code anonymize_customer} (by customer_id and by identifier, also on contacts with
 * nothing left to clear), idempotence of the marker, unchanged clearing and the audit_log based backfill.
 */
@DisplayName("BE-314: contact.anonymized_at (V162) - kolumna, anonymize_customer, backfill")
class Be314ContactAnonymizedAtMigrationTest {

    private static final String TENANT_NAME = "Tenant BE-314 ";
    private static final String PHONE = "+48501314314";

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;

    private UUID tenant;
    private UUID customer;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
    }

    @AfterAll
    static void stop() {
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'BE314', ?::jsonb, '[]'::jsonb, 'MANUAL')",
                customer, tenant, "[\"" + PHONE + "\"]");
    }

    @AfterEach
    void cleanUp() {
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, TENANT_NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?", tenant);
    }

    private UUID insertContact(UUID customerId, String remote, String recordingUrl, String metadata) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                + "remote_address, recording_url, channel_metadata, notes, started_at) "
                + "VALUES (?, ?, ?, 'PHONE', 'INBOUND', 'COMPLETED', ?, ?, ?::jsonb, 'notatka', now())",
                id, tenant, customerId, remote, recordingUrl, metadata);
        return id;
    }

    private UUID insertContactAt(UUID customerId, String startedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, started_at) "
                + "VALUES (?, ?, ?, 'PHONE', 'INBOUND', 'COMPLETED', ?::timestamptz)", id, tenant, customerId, startedAt);
        return id;
    }

    private Timestamp anonymizedAt(UUID contact) {
        return jdbc.queryForObject("SELECT anonymized_at FROM contact WHERE contact_id = ?", Timestamp.class, contact);
    }

    private void anonymize() {
        jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, FALSE)::text", String.class, customer, tenant);
    }

    @Test
    @DisplayName("kolumna TIMESTAMPTZ NULL z komentarzem; nowy kontakt ma NULL")
    void columnDefinition() {
        Map<String, Object> col = jdbc.queryForMap("""
                SELECT data_type, is_nullable, column_default
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'contact' AND column_name = 'anonymized_at'
                """);
        assertThat(col).containsEntry("data_type", "timestamp with time zone").containsEntry("is_nullable", "YES");
        assertThat(col.get("column_default")).isNull();
        assertThat(jdbc.queryForObject(
                "SELECT col_description('public.contact'::regclass, (SELECT attnum FROM pg_attribute "
                        + "WHERE attrelid = 'public.contact'::regclass AND attname = 'anonymized_at'))", String.class))
                .contains("Art. 17");
        assertThat(anonymizedAt(insertContact(customer, PHONE, null, "{}"))).isNull();
    }

    @Test
    @DisplayName("dry-run nie ustawia znacznika")
    void dryRunDoesNotSetMarker() {
        UUID contact = insertContact(customer, PHONE, "s3://k/1", "{\"sip_call_id\":\"CA1\"}");
        jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, TRUE)::text", String.class, customer, tenant);
        assertThat(anonymizedAt(contact)).isNull();
    }

    @Test
    @DisplayName("anonymize_customer: znacznik dla kontaktu po customer_id, po identyfikatorze i bez czego czyscic; obcy bez zmian")
    void anonymizeSetsMarkerOnAllSubjectContacts() {
        UUID byLink = insertContact(customer, PHONE, "s3://k/1", "{\"sip_call_id\":\"CA1\"}");
        UUID byIdentifier = insertContact(null, PHONE, "s3://k/2", "{\"sip_call_id\":\"CA2\"}");
        // linked to the customer but nothing left to clear (as after an earlier clearing or never filled)
        UUID nothingToClear = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, started_at) "
                + "VALUES (?, ?, ?, 'PHONE', 'INBOUND', 'COMPLETED', now())", nothingToClear, tenant, customer);
        UUID foreign = insertContact(null, "+48600000999", "s3://k/3", "{\"sip_call_id\":\"CA3\"}");

        anonymize();

        assertThat(anonymizedAt(byLink)).isNotNull();
        assertThat(anonymizedAt(byIdentifier)).isNotNull();
        assertThat(anonymizedAt(nothingToClear)).isNotNull();
        assertThat(anonymizedAt(foreign)).isNull();
        // the clearing behaves as before
        Map<String, Object> row = jdbc.queryForMap("SELECT remote_address, notes, recording_url, "
                + "channel_metadata::text AS md FROM contact WHERE contact_id = ?", byIdentifier);
        assertThat(row.get("remote_address")).isNull();
        assertThat(row.get("notes")).isNull();
        assertThat(row.get("recording_url")).isNull();
        assertThat(row.get("md")).isEqualTo("{}");
        assertThat(jdbc.queryForObject("SELECT recording_url FROM contact WHERE contact_id = ?", String.class, foreign))
                .isEqualTo("s3://k/3");
    }

    @Test
    @DisplayName("ponowne wywolanie nie nadpisuje znacznika; licznik contact liczy tylko wyczyszczone wiersze")
    void secondCallKeepsFirstMarker() {
        UUID cleared = insertContact(customer, PHONE, "s3://k/1", "{}");
        UUID empty = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, started_at) "
                + "VALUES (?, ?, ?, 'PHONE', 'INBOUND', 'COMPLETED', now())", empty, tenant, customer);

        String first = jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, FALSE)::jsonb #>> '{counts,contact}'",
                String.class, customer, tenant);
        assertThat(first).isEqualTo("1");
        jdbc.update("UPDATE contact SET anonymized_at = '2020-01-01T00:00:00Z' WHERE contact_id IN (?, ?)", cleared, empty);

        String second = jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, FALSE)::jsonb #>> '{counts,contact}'",
                String.class, customer, tenant);
        assertThat(second).isEqualTo("0");
        assertThat(anonymizedAt(cleared).toInstant()).isEqualTo(java.time.Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(anonymizedAt(empty).toInstant()).isEqualTo(java.time.Instant.parse("2020-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("backfill z audit_log: kontakty po customer_id klienta z wpisem CUSTOMER_ANONYMIZED; reszta bez zmian")
    void backfillFromAuditLog() throws Exception {
        UUID anonymizedCustomer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'ANONYMIZED', 'ANONYMIZED', '[]'::jsonb, '[]'::jsonb, 'MANUAL')",
                anonymizedCustomer, tenant);
        UUID plain = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'Zwykly', '[]'::jsonb, '[]'::jsonb, 'MANUAL')", plain, tenant);
        UUID linked = insertContactAt(anonymizedCustomer, "2026-10-15T10:00:00Z");
        UUID unrelated = insertContact(plain, "+48600000111", null, "{}");
        UUID later = insertContactAt(anonymizedCustomer, "2026-11-03T10:00:00Z");
        UUID beforeFirst = insertContactAt(anonymizedCustomer, "2026-10-01T10:00:00Z");
        jdbc.update("INSERT INTO audit_log (tenant_id, action, entity_type, entity_id, created_at) VALUES "
                + "(?, 'CUSTOMER_ANONYMIZED', 'CUSTOMER', ?, '2026-11-01T10:00:00Z'), "
                + "(?, 'CUSTOMER_ANONYMIZED', 'CUSTOMER', ?, '2026-11-05T10:00:00Z')",
                tenant, anonymizedCustomer, tenant, anonymizedCustomer);

        try (java.sql.Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            runBackfill(c);
            c.commit();
        }

        assertThat(anonymizedAt(linked).toInstant()).isEqualTo(java.time.Instant.parse("2026-11-01T10:00:00Z"));
        assertThat(anonymizedAt(unrelated)).isNull();
        // a contact created after the first anonymization is a new interaction: stays NULL; an older one is marked
        assertThat(anonymizedAt(later)).isNull();
        assertThat(anonymizedAt(beforeFirst).toInstant()).isEqualTo(java.time.Instant.parse("2026-11-01T10:00:00Z"));
    }

    @Test
    @DisplayName("wyscig: niezatwierdzony zapis recording_url w toku -> anonimizacja czeka, a lista kluczy S3 zawiera nowy klucz")
    void concurrentRecordingWriteIsSeenInS3Keys() throws Exception {
        UUID contact = insertContact(customer, PHONE, null, "{}");
        try (java.sql.Connection writer = pool.getConnection()) {
            writer.setAutoCommit(false);
            int writerPid;
            try (java.sql.Statement st = writer.createStatement(); java.sql.ResultSet rs = st.executeQuery("SELECT pg_backend_pid()")) {
                rs.next();
                writerPid = rs.getInt(1);
            }
            try (java.sql.PreparedStatement ps = writer.prepareStatement(
                    "UPDATE contact SET recording_url = 'k2' WHERE contact_id = ? AND anonymized_at IS NULL")) {
                ps.setObject(1, contact);
                assertThat(ps.executeUpdate()).isEqualTo(1);
            }
            java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newSingleThreadExecutor();
            try {
                java.util.concurrent.Future<String> result = ex.submit(() -> jdbc.queryForObject(
                        "SELECT anonymize_customer(?, ?, NULL, FALSE)::text", String.class, customer, tenant));
                // the anonymization must be blocked on the contact row lock held by the writer
                long deadline = System.currentTimeMillis() + 15_000;
                boolean blocked = false;
                while (!blocked && System.currentTimeMillis() < deadline) {
                    blocked = Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname = current_database() "
                                    + "AND wait_event_type = 'Lock' AND ? = ANY (pg_blocking_pids(pid)))",
                            Boolean.class, writerPid));
                    if (!blocked) {
                        Thread.sleep(50);
                    }
                }
                assertThat(blocked).as("anonymize_customer waits for the uncommitted writer").isTrue();
                assertThat(result.isDone()).isFalse();
                writer.commit();
                String json = result.get(30, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(json).contains("\"k2\"");
            } finally {
                ex.shutdownNow();
            }
        }
        assertThat(jdbc.queryForObject("SELECT recording_url FROM contact WHERE contact_id = ?", String.class, contact)).isNull();
        // a late conditional write after the anonymization touches 0 rows
        assertThat(jdbc.update("UPDATE contact SET recording_url = 'k3' WHERE contact_id = ? AND anonymized_at IS NULL", contact))
                .isZero();
    }

    @Test
    @DisplayName("backfill pod rola BEZ BYPASSRLS (FORCE RLS wiaze takze wlasciciela) tez oznacza kontakty")
    void backfillWorksWithoutBypassRls() throws Exception {
        String role = "be314_backfill_rls";
        PostgresTestDatabase.createRestrictedLoginRole(jdbc, role);
        jdbc.execute("GRANT SELECT ON audit_log, tenant TO " + role);
        jdbc.execute("GRANT SELECT, UPDATE ON contact TO " + role);
        assertThat(jdbc.queryForObject("SELECT rolbypassrls FROM pg_roles WHERE rolname = ?", Boolean.class, role)).isFalse();
        UUID anonymizedCustomer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'ANONYMIZED', 'ANONYMIZED', '[]'::jsonb, '[]'::jsonb, 'MANUAL')",
                anonymizedCustomer, tenant);
        UUID linked = insertContactAt(anonymizedCustomer, "2026-10-15T10:00:00Z");
        jdbc.update("INSERT INTO audit_log (tenant_id, action, entity_type, entity_id, created_at) VALUES "
                + "(?, 'CUSTOMER_ANONYMIZED', 'CUSTOMER', ?, '2026-11-01T10:00:00Z')", tenant, anonymizedCustomer);
        try (java.sql.Connection c = pool.getConnection()) {
            c.setAutoCommit(false);
            try (java.sql.Statement st = c.createStatement()) {
                st.execute("SET LOCAL ROLE " + role);
                // sanity: with another tenant's GUC this role really sees nothing (RLS in force for it)
                st.execute("SELECT set_config('app.current_tenant_id', '" + UUID.randomUUID() + "', true)");
                try (java.sql.ResultSet rs = st.executeQuery(
                        "SELECT count(*) FROM audit_log WHERE entity_id = '" + anonymizedCustomer + "'")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isZero();
                }
            }
            runBackfill(c);
            c.commit();
        }
        assertThat(anonymizedAt(linked).toInstant()).isEqualTo(java.time.Instant.parse("2026-11-01T10:00:00Z"));
    }

    /** Both backfill steps of the migration (TEMP table ON COMMIT DROP: run them in one transaction). */
    private static String backfillSql() throws IOException {
        try (InputStream in = Be314ContactAnonymizedAtMigrationTest.class.getResourceAsStream(
                "/db/migration/V162__contact_anonymized_at.sql")) {
            assertThat(in).isNotNull();
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return between(sql, "-- [BACKFILL-STEP-1-BEGIN]", "-- [BACKFILL-STEP-1-END]") + "\n"
                    + between(sql, "-- [BACKFILL-STEP-2-BEGIN]", "-- [BACKFILL-STEP-2-END]");
        }
    }

    private static String between(String sql, String begin, String end) {
        int from = sql.indexOf(begin);
        int to = sql.indexOf(end);
        assertThat(from).isNotNegative();
        assertThat(to).isGreaterThan(from);
        return sql.substring(from, to);
    }

    private static void runBackfill(java.sql.Connection c) throws Exception {
        try (java.sql.Statement st = c.createStatement()) {
            st.execute(backfillSql());
        }
    }
}
