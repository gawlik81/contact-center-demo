package com.contactcenter.domain.gdpr;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-346 (V160) on a real PostgreSQL, called as a role subject to RLS (NOBYPASSRLS): Art. 17 removes what the bot
 * and the IVR left in {@code contact_event.metadata}, Art. 15 exports it together with {@code contact_handover_data}.
 */
@DisplayName("RODO: dane od bota w contact_event i dane przekazania (BE-346, V160)")
class GdprBotDataIntegrationTest {

    private static final String SECRET = "TAJNE-346";
    private static final String TENANT_NAME = "Tenant BE-346 ";

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;

    private UUID tenant;
    private UUID other;
    private UUID customer;
    private UUID contact;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String role = "be346_gdpr_rls";
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 2);
    }

    @AfterAll
    static void stop() {
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(superJdbc, TENANT_NAME + UUID.randomUUID());
        other = PostgresTestDatabase.insertTenant(superJdbc, TENANT_NAME + UUID.randomUUID());
        customer = insertCustomer(tenant);
        contact = insertContact(tenant, customer);
    }

    @AfterEach
    void cleanUp() {
        PostgresTestDatabase.purgeContactsOfTenantsNamed(superJdbc, TENANT_NAME + "%");
        superJdbc.update("DELETE FROM contact_event WHERE tenant_id IN (?, ?)", tenant, other);
    }

    private UUID insertCustomer(UUID tenantId) {
        UUID id = UUID.randomUUID();
        superJdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'BE346', '[]'::jsonb, '[]'::jsonb, 'MANUAL')", id, tenantId);
        return id;
    }

    private UUID insertContact(UUID tenantId, UUID customerId) {
        UUID id = UUID.randomUUID();
        superJdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                + "remote_address, started_at) VALUES (?, ?, ?, 'PHONE', 'INBOUND', 'COMPLETED', '+48000000000', now())",
                id, tenantId, customerId);
        return id;
    }

    private UUID insertEvent(UUID tenantId, UUID contactId, String stage, String metadataJson) {
        UUID id = UUID.randomUUID();
        superJdbc.update("INSERT INTO contact_event (event_id, contact_id, tenant_id, stage, started_at, metadata) "
                + "VALUES (?, ?, ?, ?, now(), ?::jsonb)", id, contactId, tenantId, stage, metadataJson);
        return id;
    }

    private static String botMetadata() {
        return """
                {"bot_provider": "ELEVENLABS", "outcome": "ESCALATED", "conversation_id": "conv_1",
                 "handoff_reason": "%1$s", "handoff_summary": "%1$s",
                 "collected_data": {"pesel": "%1$s"}, "escalate_keys": ["pesel"]}
                """.formatted(SECRET);
    }

    private String metadataOf(UUID eventId) {
        return superJdbc.queryForObject("SELECT metadata::text FROM contact_event WHERE event_id = ?",
                String.class, eventId);
    }

    private JsonNode metadataNodeOf(UUID eventId) {
        return JsonMappers.legacy().readTree(metadataOf(eventId));
    }

    /** One transaction of the restricted role with the tenant set, as the application calls the functions. */
    private <T> T asApp(UUID asTenant, Function<JdbcTemplate, T> work) throws SQLException {
        try (Connection connection = appPool.getConnection()) {
            connection.setAutoCommit(false);
            JdbcTemplate app = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            app.execute("SELECT set_tenant_context('" + asTenant + "'::uuid)");
            T result = work.apply(app);
            connection.commit();
            return result;
        }
    }

    private JsonNode anonymize(UUID asTenant, UUID customerId, boolean dryRun) throws SQLException {
        String json = asApp(asTenant, app -> app.queryForObject(
                "SELECT anonymize_customer(?, ?, NULL, ?)::text", String.class, customerId, asTenant, dryRun));
        return JsonMappers.legacy().readTree(json);
    }

    private JsonNode export(UUID asTenant, UUID customerId) throws SQLException {
        String json = asApp(asTenant, app -> app.queryForObject(
                "SELECT export_customer_data(?, ?)::text", String.class, customerId, asTenant));
        return JsonMappers.legacy().readTree(json);
    }

    @Test
    @DisplayName("anonimizacja usuwa klucze bota z metadanych, zostawia reszte; licznik, dry-run i idempotencja")
    void anonymizationRemovesBotKeysOnly() throws SQLException {
        UUID voicebot = insertEvent(tenant, contact, "VOICEBOT", botMetadata());
        UUID voicebotSecond = insertEvent(tenant, contact, "VOICEBOT", botMetadata());
        UUID queue = insertEvent(tenant, contact, "QUEUE", "{\"queue_name\": \"Sprzedaz\"}");
        // metadata that is a JSON array holding a matching string: must neither be changed nor break the functions
        UUID arrayMetadata = insertEvent(tenant, contact, "VOICEBOT", "[\"collected_data\", \"x\"]");
        UUID voicebotWithoutData = insertEvent(tenant, contact, "VOICEBOT", "{\"bot_provider\": \"ELEVENLABS\"}");

        JsonNode dry = anonymize(tenant, customer, true);

        assertThat(dry.at("/dry_run").asBoolean()).isTrue();
        assertThat(dry.at("/counts/contact_event_bot_data").asInt()).isEqualTo(2);
        assertThat(metadataOf(voicebot)).contains(SECRET);
        assertThat(metadataOf(voicebotSecond)).contains(SECRET);

        JsonNode done = anonymize(tenant, customer, false);

        assertThat(done.at("/counts/contact_event_bot_data").asInt()).isEqualTo(2);
        for (UUID id : new UUID[]{voicebot, voicebotSecond}) {
            JsonNode meta = metadataNodeOf(id);
            assertThat(metadataOf(id)).doesNotContain(SECRET);
            assertThat(meta.has("handoff_reason")).isFalse();
            assertThat(meta.has("handoff_summary")).isFalse();
            assertThat(meta.has("collected_data")).isFalse();
            assertThat(meta.has("escalate_keys")).isFalse();
            assertThat(meta.get("bot_provider").asString()).isEqualTo("ELEVENLABS");
            assertThat(meta.get("outcome").asString()).isEqualTo("ESCALATED");
            assertThat(meta.get("conversation_id").asString()).isEqualTo("conv_1");
        }
        assertThat(metadataNodeOf(queue).get("queue_name").asString()).isEqualTo("Sprzedaz");
        assertThat(metadataNodeOf(voicebotWithoutData).size()).isEqualTo(1);
        assertThat(metadataNodeOf(arrayMetadata).isArray()).isTrue();
        assertThat(metadataNodeOf(arrayMetadata)).hasSize(2);

        // a customer already anonymized can be sanitized again: nothing left to change
        assertThat(anonymize(tenant, customer, false).at("/counts/contact_event_bot_data").asInt()).isZero();
        assertThat(anonymize(tenant, customer, true).at("/counts/contact_event_bot_data").asInt()).isZero();
    }

    @Test
    @DisplayName("izolacja: inny klient tego tenanta i inny tenant zostaja nietkniete, cudzy tenant nie widzi wierszy")
    void otherCustomerAndOtherTenantUntouched() throws SQLException {
        UUID mine = insertEvent(tenant, contact, "VOICEBOT", botMetadata());
        UUID otherCustomer = insertCustomer(tenant);
        UUID otherCustomerContact = insertContact(tenant, otherCustomer);
        UUID sameTenantOtherCustomer = insertEvent(tenant, otherCustomerContact, "VOICEBOT", botMetadata());
        UUID foreignCustomer = insertCustomer(other);
        UUID foreignContact = insertContact(other, foreignCustomer);
        UUID foreignEvent = insertEvent(other, foreignContact, "VOICEBOT", botMetadata());

        JsonNode done = anonymize(tenant, customer, false);

        assertThat(done.at("/counts/contact_event_bot_data").asInt()).isEqualTo(1);
        assertThat(metadataOf(mine)).doesNotContain(SECRET);
        assertThat(metadataOf(sameTenantOtherCustomer)).contains(SECRET);
        assertThat(metadataOf(foreignEvent)).contains(SECRET);

        // the restricted role sees no contact_event of the other tenant while the context is this tenant's
        assertThat((Object) asApp(tenant, app -> app.queryForObject(
                "SELECT count(*) FROM contact_event WHERE tenant_id = ?", Integer.class, other))).isEqualTo(0);
    }

    @Test
    @DisplayName("eksport zawiera dane przekazania i dane etapu bota; bez cudzych wierszy i bez ksiegowosci escalate_keys")
    void exportContainsHandoverAndBotStageData() throws SQLException {
        insertEvent(tenant, contact, "VOICEBOT", botMetadata());
        insertEvent(tenant, contact, "QUEUE", "{\"queue_name\": \"Sprzedaz\"}");
        superJdbc.update("INSERT INTO contact_handover_data (tenant_id, contact_id, ivr_variables, bot_variables, "
                        + "bot_reason, bot_summary) VALUES (?, ?, ?::jsonb, ?::jsonb, ?, ?)",
                tenant, contact, "{\"nip\": \"" + SECRET + "\"}", "{\"numer\": \"7\"}", "powod", "streszczenie");
        UUID foreignContact = insertContact(other, insertCustomer(other));
        insertEvent(other, foreignContact, "VOICEBOT", botMetadata());
        superJdbc.update("INSERT INTO contact_handover_data (tenant_id, contact_id, bot_reason) VALUES (?, ?, 'obcy')",
                other, foreignContact);

        JsonNode export = export(tenant, customer);

        JsonNode handover = export.get("handover_data");
        assertThat(handover).hasSize(1);
        assertThat(handover.get(0).get("contact_id").asString()).isEqualTo(contact.toString());
        assertThat(handover.get(0).at("/ivr_variables/nip").asString()).isEqualTo(SECRET);
        assertThat(handover.get(0).at("/bot_variables/numer").asString()).isEqualTo("7");
        assertThat(handover.get(0).get("bot_reason").asString()).isEqualTo("powod");
        assertThat(handover.get(0).get("bot_summary").asString()).isEqualTo("streszczenie");
        assertThat(handover.get(0).get("matched_by").asString()).isEqualTo("link");

        JsonNode stage = export.get("bot_stage_data");
        assertThat(stage).hasSize(1);
        assertThat(stage.get(0).get("stage").asString()).isEqualTo("VOICEBOT");
        assertThat(stage.get(0).at("/data/handoff_reason").asString()).isEqualTo(SECRET);
        assertThat(stage.get(0).at("/data/handoff_summary").asString()).isEqualTo(SECRET);
        assertThat(stage.get(0).at("/data/collected_data/pesel").asString()).isEqualTo(SECRET);
        assertThat(stage.get(0).get("data").has("escalate_keys")).isFalse();
        assertThat(stage.get(0).get("data").has("outcome")).isFalse();
        assertThat(export.toString()).doesNotContain("obcy");
    }

    @Test
    @DisplayName("eksport klienta bez danych bota zwraca puste tablice")
    void exportWithoutBotDataHasEmptyArrays() throws SQLException {
        insertEvent(tenant, contact, "QUEUE", "{\"queue_name\": \"Sprzedaz\"}");
        // a non-object metadata holding a matching string must not break the export
        insertEvent(tenant, contact, "VOICEBOT", "[\"collected_data\"]");

        JsonNode export = export(tenant, customer);

        assertThat(export.get("handover_data")).isEmpty();
        assertThat(export.get("bot_stage_data")).isEmpty();
        assertThat(export.get("handover_data").isArray()).isTrue();
        assertThat(export.get("bot_stage_data").isArray()).isTrue();
    }
}
