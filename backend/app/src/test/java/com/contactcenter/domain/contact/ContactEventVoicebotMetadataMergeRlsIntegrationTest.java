package com.contactcenter.domain.contact;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-309: the merge of VOICEBOT stage metadata on the partitioned {@code contact_event} as a role subject to RLS.
 * {@link ContactEventVoicebotMetadataMergeIntegrationTest} connects as superuser, which bypasses RLS.
 */
@DisplayName("Scalanie metadanych VOICEBOT - partycje i RLS (BE-309)")
class ContactEventVoicebotMetadataMergeRlsIntegrationTest {

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactEventService events;

    private final UUID contact = UUID.randomUUID();
    private UUID tenant;
    private UUID other;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String role = "be309_merge_rls";
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 1);
        ctx = JpaTestContext.create(appPool,
                new Class<?>[]{ContactEvent.class},
                new Class<?>[]{ContactEventRepository.class, ContactEventServiceImpl.class},
                c -> c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy()));
        events = ctx.getBean(ContactEventService.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-309 merge " + UUID.randomUUID());
        other = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-309 merge " + UUID.randomUUID());
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        superJdbc.update("DELETE FROM contact_event WHERE tenant_id IN (?, ?)", tenant, other);
    }

    private void insertStage(Instant startedAt, String marker) {
        superJdbc.update("INSERT INTO contact_event (contact_id, tenant_id, stage, started_at, metadata) "
                         + "VALUES (?, ?, 'VOICEBOT', ?, jsonb_build_object('marker', ?::text))",
                contact, tenant, Timestamp.from(startedAt), marker);
    }

    private List<String> metadataByAge() {
        return superJdbc.queryForList(
                "SELECT metadata::text FROM contact_event WHERE contact_id = ? ORDER BY started_at",
                String.class, contact);
    }

    @Test
    @DisplayName("bez TenantContext na watku: repozytorium samo ustawia RLS i trafia w najnowszy etap z dwoch partycji")
    void mergesTheNewestStageAcrossPartitions() {
        // A fixed month with its own partition (V085); "now" is in any other one, the DEFAULT partition included.
        insertStage(Instant.parse("2026-06-15T12:00:00Z"), "stary");
        insertStage(Instant.now(), "nowy");
        assertThat(superJdbc.queryForObject(
                "SELECT count(DISTINCT tableoid) FROM contact_event WHERE contact_id = ?", Integer.class, contact))
                .as("etapy w roznych partycjach").isEqualTo(2);

        assertThat(events.mergeVoicebotMetadata(contact, tenant, Map.of("outcome", "ESCALATED"))).isTrue();

        assertThat(metadataByAge().get(0)).doesNotContain("ESCALATED");
        assertThat(metadataByAge().get(1)).contains("\"marker\": \"nowy\"", "\"outcome\": \"ESCALATED\"");
    }

    @Test
    @DisplayName("zadanie z identyfikatorem obcego tenanta nie zmienia wiersza")
    void foreignTenantUpdatesNothing() {
        insertStage(Instant.now(), "nowy");

        // no TenantContext, so only the query's tenant filter and RLS stand between the two tenants
        assertThat(events.mergeVoicebotMetadata(contact, other, Map.of("outcome", "ESCALATED"))).isFalse();

        assertThat(metadataByAge()).singleElement().asString().doesNotContain("ESCALATED");
    }

    @Test
    @DisplayName("rola testowa naprawde podlega RLS: bez filtra tenant_id widzi tylko swoje wiersze")
    void theRoleIsSubjectToRls() throws SQLException {
        insertStage(Instant.now(), "nowy");

        assertThat(rowsSeenBy(other)).isZero();
        assertThat(rowsSeenBy(tenant)).isOne();
    }

    /** Counts the contact's rows without a tenant filter; set_tenant_context lasts one transaction. */
    private int rowsSeenBy(UUID asTenant) throws SQLException {
        try (Connection connection = appPool.getConnection()) {
            connection.setAutoCommit(false);
            JdbcTemplate app = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            app.execute("SELECT set_tenant_context('" + asTenant + "'::uuid)");
            int rows = app.queryForObject("SELECT count(*) FROM contact_event WHERE contact_id = ?",
                    Integer.class, contact);
            connection.rollback();
            return rows;
        }
    }
}
