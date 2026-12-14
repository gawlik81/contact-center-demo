package com.contactcenter.domain.contact;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import tools.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-270: parity between {@link ContactChannels#isAsync} (Java) and the SQL classification of the channel in
 * {@code findQueuedContacts} / {@code findStaleQueuedContacts} / the generated predicate, for EVERY value allowed by
 * {@code chk_contact_channel} (read from the live database, so a new channel added by a migration fails here until
 * {@link ContactChannels#PERSISTED_CHANNELS} and the async definition are updated). Covers findQueuedContacts,
 * findQueuedContactsForAgentView, findStaleQueuedContacts and the open-async count. Real PostgreSQL under RLS.
 */
@DisplayName("ContactChannels.isAsync <-> SQL async predicates - parity on real database (BE-270)")
class ContactChannelsSqlParityIntegrationTest {

    private static final String ROLE = "be270_app_role";
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactRepository repository;

    private UUID tenant;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, ROLE);
        appPool = PostgresTestDatabase.pool(ROLE, password, 2);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class}, new Class<?>[]{ContactRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
        repository = ctx.getBean(ContactRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-270 " + UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        superJdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenant);
    }

    /** Values allowed by chk_contact_channel, parsed from the constraint definition in the live schema. */
    private static List<String> channelsAllowedByCheck() {
        String def = superJdbc.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'chk_contact_channel' "
                        + "AND conrelid = 'contact'::regclass", String.class);
        assertThat(def).as("chk_contact_channel exists").isNotNull();
        // only the value list: "channel IN ('A', 'B')" or "channel = ANY (ARRAY['A'::text, ...])"
        Matcher list = Pattern.compile("(?:\\bIN\\s*\\(|ARRAY\\[)([^)\\]]*)[)\\]]").matcher(def);
        assertThat(list.find()).as("CHECK has an IN (...) / ARRAY[...] list: %s", def).isTrue();
        Matcher m = Pattern.compile("'([A-Z_]+)'").matcher(list.group(1));
        List<String> values = new ArrayList<>();
        while (m.find()) {
            values.add(m.group(1));
        }
        return values;
    }

    private UUID insertQueuedWithoutQueue(String channel) {
        // queued 2 hours ago -> stale by timeout when it is not async; queue_id NULL -> routable only when async
        Timestamp t = Timestamp.from(NOW.minus(2, ChronoUnit.HOURS));
        UUID id = UUID.randomUUID();
        superJdbc.update("""
                        INSERT INTO contact (contact_id, tenant_id, channel, direction, status,
                                             queued_at, started_at, created_at)
                        VALUES (?, ?, ?, 'INBOUND', 'QUEUED', ?, ?, ?)
                        """,
                id, tenant, channel, t, t, t);
        return id;
    }

    @Test
    @DisplayName("PERSISTED_CHANNELS == wartosci chk_contact_channel (CHAT nieobecny)")
    void persistedChannelsMirrorCheckConstraint() {
        assertThat(channelsAllowedByCheck())
                .containsExactlyInAnyOrderElementsOf(ContactChannels.PERSISTED_CHANNELS)
                .doesNotContain("CHAT");
    }

    @Test
    @DisplayName("kazda wartosc z CHECK: isAsync == findQueuedContacts (bez kolejki) == !findStaleQueuedContacts")
    void everyAllowedChannelHasIdenticalClassification() {
        List<String> channels = channelsAllowedByCheck();
        assertThat(channels).isNotEmpty();

        for (String channel : channels) {
            UUID id = insertQueuedWithoutQueue(channel);
            boolean javaAsync = ContactChannels.isAsync(channel);

            boolean routable = repository.findQueuedContacts(tenant).stream()
                    .anyMatch(c -> c.getContactId().equals(id));
            boolean stale = repository.findStaleQueuedContacts(tenant, NOW.minus(30, ChronoUnit.MINUTES)).stream()
                    .anyMatch(c -> c.getContactId().equals(id));
            Boolean predicate = superJdbc.queryForObject(
                    "SELECT " + ContactChannels.asyncSqlPredicate("channel") + " FROM contact WHERE contact_id = ?",
                    Boolean.class, id);

            boolean inAgentView = repository.findQueuedContactsForAgentView(tenant).stream()
                    .anyMatch(v -> v.contactId().equals(id));
            assertThat(inAgentView).as("findQueuedContactsForAgentView (alias c) for %s", channel)
                    .isEqualTo(javaAsync);
            assertThat(routable).as("findQueuedContacts routable (no queue) for %s", channel).isEqualTo(javaAsync);
            assertThat(stale).as("findStaleQueuedContacts stale for %s", channel).isEqualTo(!javaAsync);
            assertThat(predicate).as("asyncSqlPredicate for %s", channel).isEqualTo(javaAsync);

            superJdbc.update("DELETE FROM contact WHERE contact_id = ?", id);
        }
    }

    @Test
    @DisplayName("kazda wartosc z CHECK: countOpenAsyncContactsByAgents liczy kontakt <=> isAsync")
    void openAsyncCountMatchesIsAsync() {
        UUID queueId = UUID.randomUUID();
        UUID agentId = UUID.randomUUID();
        superJdbc.update("INSERT INTO queue (queue_id, tenant_id, name) VALUES (?, ?, 'Kolejka BE-270')",
                queueId, tenant);
        superJdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) "
                + "VALUES (?, ?, 'AGENT', ?, 'x')", agentId, tenant, "be270-" + agentId + "@test.local");
        try {
            for (String channel : channelsAllowedByCheck()) {
                Timestamp t = Timestamp.from(NOW.minus(1, ChronoUnit.MINUTES));
                UUID id = UUID.randomUUID();
                superJdbc.update("""
                                INSERT INTO contact (contact_id, tenant_id, agent_id, queue_id, channel, direction,
                                                     status, queued_at, assigned_at, started_at, created_at)
                                VALUES (?, ?, ?, ?, ?, 'INBOUND', 'ACTIVE', ?, ?, ?, ?)
                                """,
                        id, tenant, agentId, queueId, channel, t, t, t, t);

                long counted = repository.countOpenAsyncContactsByAgents(tenant, queueId, List.of(agentId))
                        .getOrDefault(agentId, 0L);
                assertThat(counted).as("open async count for %s", channel)
                        .isEqualTo(ContactChannels.isAsync(channel) ? 1L : 0L);

                superJdbc.update("DELETE FROM contact WHERE contact_id = ?", id);
            }
        } finally {
            superJdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenant);
            superJdbc.update("DELETE FROM app_user WHERE user_id = ?", agentId);
            superJdbc.update("DELETE FROM queue WHERE queue_id = ?", queueId);
        }
    }

    @Test
    @DisplayName("stale SQL ma jawne NOT ( oraz IN-liste (bez LIKE)")
    void staleSqlIsExplicit() {
        assertThat(ContactRepository.STALE_QUEUED_SQL).contains("AND NOT (COALESCE(channel, 'PHONE') IN (")
                .doesNotContain("LIKE 'SOCIAL");
    }

    @Test
    @DisplayName("CHAT nie jest async (martwa galaz usunieta) i baza go nie przyjmie")
    void chatIsNeitherAsyncNorPersistable() {
        assertThat(ContactChannels.isAsync("CHAT")).isFalse();
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> insertQueuedWithoutQueue("CHAT"));
    }

    @Test
    @DisplayName("channel jest NOT NULL (V007) - wiersza z NULL nie da sie wstawic; COALESCE -> PHONE = sync")
    void nullChannelCannotBePersistedAndCoalescesToPhone() {
        // contact.channel is NOT NULL (V007; V025 only changed the type), so a "legacy NULL" row cannot exist in the
        // database. The COALESCE(channel,'PHONE') in the predicates is defensive; checked on a literal here.
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> insertQueuedWithoutQueue(null));
        Boolean predicate = superJdbc.queryForObject(
                "SELECT " + ContactChannels.asyncSqlPredicate("COALESCE(CAST(NULL AS VARCHAR), 'PHONE')"),
                Boolean.class);
        assertThat(predicate).isEqualTo(ContactChannels.isAsync(ContactChannels.DEFAULT_TYPE)).isFalse();
    }
}
