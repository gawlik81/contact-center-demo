package com.contactcenter.domain.email;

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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-203: order of an e-mail thread ({@code EmailMessageRepository#findByThreadRootMessageId}) with EQUAL
 * {@code created_at} on a REAL PostgreSQL (Testcontainers, full Flyway chain, partitioned {@code email_message}).
 *
 * <p>Replaces the weaker guarantee of {@link EmailMessageRepositoryThreadOrderTest} (asserts the JPQL TEXT only):
 * here the tie-breaker {@code ORDER BY created_at ASC, id ASC} is checked on the rows the database really returns,
 * including OFFSET/LIMIT paging (a non-deterministic tie could duplicate or lose a row at a page boundary) and
 * rows that live in DIFFERENT monthly partitions (the sort is then a merge over partitions, not a single heap scan).
 *
 * <p>Expected order is computed from the byte-wise (hex text) order of the UUID, which is what PostgreSQL uses for
 * {@code uuid}; it deliberately differs from {@link UUID#compareTo} (signed longs) for ids whose first bit is set,
 * so the test also guards against a "fix" that sorts in Java.
 */
@DisplayName("EmailMessageRepository#findByThreadRootMessageId - order for equal created_at on Postgres (BE-203)")
class EmailMessageThreadOrderIntegrationTest {

    private static final String ROOT = "<root-be203@example.com>";

    /** Same created_at (microsecond precision) for the tie group. */
    private static final String TIE_CREATED_AT = "2099-02-15 10:00:00.123456+00";

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static EmailMessageRepository repository;

    private UUID tenant;
    private UUID otherTenant;

    @BeforeAll
    static void startContext() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
        // partitions of the months used below (idempotent helper from V102). Deliberately DISTANT months (2099): no other test
        // writes there, so the DEFAULT partition holds no row of that range (CREATE PARTITION would fail otherwise)
        jdbc.queryForList("SELECT create_email_message_partition(2099, 1)");
        jdbc.queryForList("SELECT create_email_message_partition(2099, 2)");
        jdbc.queryForList("SELECT create_email_message_partition(2099, 3)");
        ctx = JpaTestContext.create(pool, new Class<?>[]{EmailMessage.class},
                new Class<?>[]{EmailMessageRepository.class}, c -> { });
        repository = ctx.getBean(EmailMessageRepository.class);
    }

    @AfterAll
    static void stopContext() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant A - BE-203 " + UUID.randomUUID());
        otherTenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant B - BE-203 " + UUID.randomUUID());
        TenantContext.setTenantId(tenant);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        // fixed ids (to control the byte-wise order) are reused by the next test: leave no rows behind
        jdbc.update("DELETE FROM email_message WHERE tenant_id IN (?, ?)", tenant, otherTenant);
    }

    // =========================================================================
    // Seeding / helpers
    // =========================================================================

    private void insert(UUID id, UUID tenantId, String messageIdHeader, String inReplyTo, String createdAt,
                        String messageAt) {
        jdbc.update("""
                        INSERT INTO email_message
                            (message_id, tenant_id, direction, from_address, to_address, subject, body_text,
                             message_id_header, in_reply_to, received_at, created_at, message_at)
                        VALUES (?, ?, 'INBOUND', 'klient@example.com', 'biuro@example.com', 'Temat', 'Tresc',
                                ?, ?, CAST(? AS timestamptz), CAST(? AS timestamptz), CAST(? AS timestamptz))
                        """,
                id, tenantId, messageIdHeader, inReplyTo, createdAt, createdAt, messageAt);
    }

    /** Hex-text order == PostgreSQL uuid order (byte-wise, unsigned). */
    private static List<UUID> sortedLikePostgres(List<UUID> ids) {
        List<UUID> copy = new ArrayList<>(ids);
        copy.sort(Comparator.comparing(UUID::toString));
        return copy;
    }

    private List<UUID> idsOf(Page<EmailMessage> page) {
        return page.getContent().stream().map(EmailMessage::getId).toList();
    }

    private static final UUID ID_FF = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff");
    private static final UUID ID_80 = UUID.fromString("80000000-0000-4000-8000-000000000001");
    private static final UUID ID_7F = UUID.fromString("7fffffff-ffff-4fff-8fff-fffffffffffe");
    private static final UUID ID_55 = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private static final UUID ID_01 = UUID.fromString("00000000-0000-4000-8000-000000000001");

    /**
     * Five messages of ONE thread with the same created_at, spread over three monthly partitions, inserted in an order
     * that is neither ascending nor descending by id (so insertion/physical order cannot pass the assertions).
     */
    private List<UUID> seedTieGroupAcrossPartitions() {
        insert(ID_80, tenant, null, ROOT, TIE_CREATED_AT, "2099-02-15 10:00:00+00");
        insert(ID_01, tenant, ROOT, null, TIE_CREATED_AT, "2099-01-31 23:59:59.999999+00"); // last instant of Jan
        insert(ID_FF, tenant, null, ROOT, TIE_CREATED_AT, "2099-03-01 00:00:00+00");        // first instant of Mar
        insert(ID_55, tenant, null, ROOT, TIE_CREATED_AT, "2099-02-01 00:00:00+00");        // first instant of Feb
        insert(ID_7F, tenant, null, ROOT, TIE_CREATED_AT, "2099-02-28 23:59:59.999999+00"); // last instant of Feb
        return List.of(ID_FF, ID_80, ID_7F, ID_55, ID_01);
    }

    // =========================================================================
    // Tests
    // =========================================================================

    @Test
    @DisplayName("rows live in 3 different partitions (test assumption) and share one created_at")
    void fixtureSpansPartitionsWithIdenticalCreatedAt() {
        seedTieGroupAcrossPartitions();

        List<String> partitions = jdbc.queryForList(
                "SELECT DISTINCT tableoid::regclass::text FROM email_message WHERE tenant_id = ?", String.class, tenant);
        Long distinctCreatedAt = jdbc.queryForObject(
                "SELECT count(DISTINCT created_at) FROM email_message WHERE tenant_id = ?", Long.class, tenant);

        assertThat(partitions).hasSize(3);
        assertThat(distinctCreatedAt).isEqualTo(1L);
    }

    @Test
    @DisplayName("equal created_at (different partitions) -> id ASC in Postgres byte order, repeatable")
    void equalCreatedAt_returnedInIdAscOrder_deterministically() {
        List<UUID> seeded = seedTieGroupAcrossPartitions();
        List<UUID> expected = sortedLikePostgres(seeded);
        // guard of the test itself: Java's UUID order is a different order than Postgres' for ids with the top bit set
        assertThat(seeded.stream().sorted().toList()).isNotEqualTo(expected);

        for (int run = 0; run < 3; run++) {
            Page<EmailMessage> page = repository.findByThreadRootMessageId(ROOT, tenant, PageRequest.of(0, 50));

            assertThat(idsOf(page)).as("run %d", run).containsExactlyElementsOf(expected);
            assertThat(page.getTotalElements()).isEqualTo(5);
        }
    }

    @Test
    @DisplayName("paging by 2 over equal created_at: concatenated pages = full id ASC list, no duplicates or gaps")
    void paging_overTiedRows_hasNoDuplicatesOrGaps() {
        List<UUID> expected = sortedLikePostgres(seedTieGroupAcrossPartitions());

        List<UUID> concatenated = new ArrayList<>();
        for (int pageNo = 0; pageNo < 3; pageNo++) {
            Page<EmailMessage> page = repository.findByThreadRootMessageId(ROOT, tenant, PageRequest.of(pageNo, 2));
            assertThat(page.getTotalElements()).isEqualTo(5);
            concatenated.addAll(idsOf(page));
        }

        assertThat(concatenated).containsExactlyElementsOf(expected);
        assertThat(concatenated).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("created_at takes precedence over id: the earlier message with the LARGEST id is first, the later one with the SMALLEST id is last")
    void createdAtIsPrimaryKey_idOnlyBreaksTies() {
        UUID earliestBigId = UUID.fromString("fffffff0-ffff-4fff-8fff-ffffffffff01");
        UUID latestSmallId = UUID.fromString("00000001-0000-4000-8000-000000000002");
        insert(latestSmallId, tenant, null, ROOT, "2099-02-15 10:00:00.123457+00", "2099-02-15 10:00:00+00"); // +1 microsecond
        seedTieGroupAcrossPartitions();
        insert(earliestBigId, tenant, null, ROOT, "2099-02-15 10:00:00.123455+00", "2099-02-02 00:00:00+00"); // -1 microsecond

        List<UUID> ids = idsOf(repository.findByThreadRootMessageId(ROOT, tenant, PageRequest.of(0, 50)));

        List<UUID> expected = new ArrayList<>();
        expected.add(earliestBigId);
        expected.addAll(sortedLikePostgres(List.of(ID_FF, ID_80, ID_7F, ID_55, ID_01)));
        expected.add(latestSmallId);
        assertThat(ids).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("tenant isolation: another tenant's message with the same Message-ID and created_at is in neither the result nor the total")
    void otherTenantsRowsWithSameHeaderAndCreatedAt_areExcluded() {
        List<UUID> expected = sortedLikePostgres(seedTieGroupAcrossPartitions());
        insert(UUID.fromString("00000000-0000-4000-8000-0000000000aa"), otherTenant, ROOT, null, TIE_CREATED_AT,
                "2099-02-15 10:00:00+00");

        Page<EmailMessage> page = repository.findByThreadRootMessageId(ROOT, tenant, PageRequest.of(0, 50));

        assertThat(idsOf(page)).containsExactlyElementsOf(expected);
        assertThat(page.getTotalElements()).isEqualTo(5);
    }
}
