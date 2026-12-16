package com.contactcenter.domain.contact;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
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
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.access.AccessDeniedException;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** BE-345 on a real PostgreSQL as a role subject to RLS: capture, merge, access, deletion with the contact, Art. 17. */
@DisplayName("Dane z IVR i od bota przy kontakcie (BE-345)")
class ContactHandoverDataIntegrationTest {

    private static final String SECRET = "TAJNE-345";

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactHandoverDataService service;

    private UUID tenant;
    private UUID other;
    private UUID agent;
    private UUID customer;
    private UUID contact;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String role = "be345_handover_rls";
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 2);

        ContactService contacts = mock(ContactService.class);
        when(contacts.findContactEntity(any(), any())).thenAnswer(i -> superJdbc.query(
                "SELECT agent_id FROM contact WHERE contact_id = ? AND tenant_id = ?",
                (rs, n) -> Contact.builder().agentId(rs.getObject("agent_id", UUID.class)).build(),
                i.getArgument(0), i.getArgument(1)).stream().findFirst());
        ctx = JpaTestContext.create(appPool,
                new Class<?>[]{ContactEvent.class},
                new Class<?>[]{ContactHandoverDataRepository.class, ContactHandoverDataService.class},
                c -> c.getBeanFactory().registerSingleton("contactService", contacts));
        service = ctx.getBean(ContactHandoverDataService.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-345 " + UUID.randomUUID());
        other = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-345 " + UUID.randomUUID());
        agent = UUID.randomUUID();
        superJdbc.update("INSERT INTO app_user (user_id, tenant_id, email, password_hash, role, first_name, last_name) "
                + "VALUES (?, ?, ?, 'x', 'AGENT', 'A', 'B')", agent, tenant, agent + "@example.com");
        customer = UUID.randomUUID();
        superJdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'BE345', '[]'::jsonb, '[]'::jsonb, 'MANUAL')", customer, tenant);
        contact = insertContact(agent, null);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(superJdbc, "Tenant BE-345 %");
    }

    private UUID insertContact(UUID agentId, UUID transferredFrom) {
        UUID id = UUID.randomUUID();
        superJdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, agent_id, channel, direction, status, "
                        + "remote_address, started_at, transferred_from_contact_id) "
                        + "VALUES (?, ?, ?, ?, 'PHONE', 'INBOUND', 'QUEUED', '+48000000000', now(), ?)",
                id, tenant, customer, agentId, transferredFrom);
        return id;
    }

    private static ContactHandoverData data(String reason, Map<String, String> ivr, Map<String, String> bot) {
        return ContactHandoverData.of(reason, null, ivr, bot);
    }

    private int rows() {
        return superJdbc.queryForObject("SELECT count(*) FROM contact_handover_data WHERE tenant_id IN (?, ?)",
                Integer.class, tenant, other);
    }

    private Optional<ContactHandoverData> findAsAgent(UUID id) {
        return find(id, tenant, agent, false);
    }

    /** As a request: TenantFilter has set the tenant of the token. */
    private static Optional<ContactHandoverData> find(UUID id, UUID asTenant, UUID userId, boolean privileged) {
        TenantContext.setTenantId(asTenant);
        try {
            return service.find(id, asTenant, userId, privileged);
        } finally {
            TenantContext.clear();
        }
    }

    /** One transaction of the restricted role with the tenant set, as the application deletes and anonymizes. */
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

    @Test
    @DisplayName("kolejny zapis zachowuje wczesniejsze wartosci, ktorych nie nadpisuje; kontekst watku przywrocony")
    void newestNonEmptyValuesWin() {
        service.capture(tenant, contact, data("pierwszy", Map.of("nip", "1"), Map.of("numer", "7")));
        service.capture(tenant, contact, data(null, Map.of("nip", "2"), Map.of()));

        ContactHandoverData found = findAsAgent(contact).orElseThrow();

        assertThat(found.reason()).isEqualTo("pierwszy");
        assertThat(found.summary()).isNull();
        assertThat(found.ivrVariables()).containsExactly(Map.entry("nip", "2"));
        assertThat(found.botVariables()).containsExactly(Map.entry("numer", "7"));
        assertThat(found.capturedAt()).isNotNull();
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    @DisplayName("inny tenant: nie zapisze, nie odczyta i nie widzi wiersza przez RLS")
    void tenantIsolation() throws SQLException {
        service.capture(other, contact, data("obcy", Map.of(), Map.of()));
        assertThat(rows()).isZero();

        service.capture(tenant, contact, data("moj", Map.of(), Map.of()));

        assertThatThrownBy(() -> find(contact, other, agent, true))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat((Object) asApp(other, app -> app.queryForObject(
                "SELECT count(*) FROM contact_handover_data", Integer.class))).isEqualTo(0);
        assertThat((Object) asApp(tenant, app -> app.queryForObject(
                "SELECT count(*) FROM contact_handover_data", Integer.class))).isEqualTo(1);
    }

    @Test
    @DisplayName("agent tylko dla swojego kontaktu; bez agenta tez odmowa; supervisor bez ograniczen; brak danych pusto")
    void accessRules() {
        UUID unassigned = insertContact(null, null);
        service.capture(tenant, contact, data("r", Map.of(), Map.of()));

        assertThat(findAsAgent(contact)).isPresent();
        assertThatThrownBy(() -> find(contact, tenant, UUID.randomUUID(), false))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> findAsAgent(unassigned)).isInstanceOf(AccessDeniedException.class);
        assertThat(find(contact, tenant, UUID.randomUUID(), true)).isPresent();
        assertThat(find(unassigned, tenant, UUID.randomUUID(), true)).isEmpty();
    }

    @Test
    @DisplayName("kontakt po transferze widzi dane kontaktu zrodlowego")
    void transferredContactInheritsTheData() {
        service.capture(tenant, contact, data("zrodlo", Map.of("nip", "1"), Map.of()));
        UUID transferred = insertContact(agent, contact);
        UUID again = insertContact(agent, transferred);
        service.capture(tenant, transferred, data(null, Map.of("segment", "A"), Map.of()));

        ContactHandoverData found = findAsAgent(again).orElseThrow();

        assertThat(found.reason()).isEqualTo("zrodlo");
        assertThat(found.ivrVariables()).containsOnly(Map.entry("nip", "1"), Map.entry("segment", "A"));
    }

    @Test
    @DisplayName("usuniecie kontaktu (retencja) pod rola z RLS usuwa dane")
    void deletedWithTheContact() throws SQLException {
        UUID kept = insertContact(agent, null);
        service.capture(tenant, contact, data("r", Map.of(), Map.of()));
        service.capture(tenant, kept, data("r", Map.of(), Map.of()));

        assertThat((Object) asApp(tenant, app -> app.update("DELETE FROM contact WHERE contact_id = ?", contact))).isEqualTo(1);

        assertThat(superJdbc.queryForList("SELECT contact_id FROM contact_handover_data WHERE tenant_id = ?",
                UUID.class, tenant)).containsExactly(kept);
    }

    @Test
    @DisplayName("anonymize_customer: podglad liczy, wykonanie usuwa; pozniejszy zapis nic nie zostawia")
    void anonymization() throws SQLException {
        service.capture(tenant, contact, data(SECRET, Map.of("nip", SECRET), Map.of()));

        String dry = asApp(tenant, app -> app.queryForObject(
                "SELECT (anonymize_customer(?, ?, NULL, TRUE))->'counts'->>'contact_handover_data'",
                String.class, customer, tenant));
        assertThat(dry).isEqualTo("1");
        assertThat(rows()).isOne();

        String done = asApp(tenant, app -> app.queryForObject(
                "SELECT (anonymize_customer(?, ?, NULL, FALSE))->'counts'->>'contact_handover_data'",
                String.class, customer, tenant));
        assertThat(done).isEqualTo("1");
        assertThat(rows()).isZero();

        service.capture(tenant, contact, data(SECRET, Map.of(), Map.of()));
        assertThat(rows()).isZero();
    }

    @Test
    @DisplayName("BE-314: kontakt ze znacznikiem anonymized_at (takze bez customer_id) nie dostaje danych przekazania")
    void markerBlocksCaptureWithoutCustomerLink() {
        UUID byIdentifier = UUID.randomUUID();
        superJdbc.update("INSERT INTO contact (contact_id, tenant_id, agent_id, channel, direction, status, "
                + "remote_address, started_at, anonymized_at) "
                + "VALUES (?, ?, ?, 'PHONE', 'INBOUND', 'QUEUED', NULL, now(), now())", byIdentifier, tenant, agent);

        service.capture(tenant, byIdentifier, data(SECRET, Map.of(), Map.of()));

        assertThat(rows()).isZero();
        service.capture(tenant, contact, data(SECRET, Map.of(), Map.of()));
        assertThat(rows()).as("a contact without the marker still gets its data").isOne();
    }

    @Test
    @DisplayName("BE-314: upsert danych przekazania bierze FOR SHARE wiersza kontaktu (czeka na transakcje trzymajaca go)")
    void captureShareLocksTheContactRow() throws Exception {
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (java.sql.Connection holder = superPool.getConnection()) {
            holder.setAutoCommit(false);
            int holderPid;
            try (var st = holder.createStatement()) {
                var rs = st.executeQuery("SELECT pg_backend_pid()");
                rs.next();
                holderPid = rs.getInt(1);
                st.execute("SELECT 1 FROM contact WHERE contact_id = '" + contact + "' FOR UPDATE");
            }
            java.util.concurrent.Future<?> capture = executor.submit(
                    () -> service.capture(tenant, contact, data(SECRET, Map.of(), Map.of())));
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
            boolean blocked = false;
            while (!blocked && System.nanoTime() < deadline) {
                blocked = Boolean.TRUE.equals(superJdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity "
                        + "WHERE datname = current_database() AND ? = ANY(pg_blocking_pids(pid)))", Boolean.class,
                        holderPid));
                if (!blocked) {
                    Thread.sleep(50);
                }
            }
            assertThat(blocked).as("capture waits for the lock on the contact row").isTrue();
            assertThat(capture.isDone()).isFalse();
            holder.commit();
            capture.get(15, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        assertThat(rows()).isOne();
    }

    @Test
    @DisplayName("retencja TRANSCRIPTS: usuwa stare partiami, zostawia nowsze i dane innego tenanta")
    void transcriptRetention() {
        UUID oldOne = insertContact(agent, null);
        UUID oldTwo = insertContact(agent, null);
        for (UUID id : new UUID[]{contact, oldOne, oldTwo}) {
            service.capture(tenant, id, data("r", Map.of(), Map.of()));
        }
        UUID foreign = UUID.randomUUID();
        superJdbc.update("INSERT INTO contact_handover_data (tenant_id, contact_id, captured_at) "
                + "VALUES (?, ?, now() - interval '1 year')", other, foreign);
        superJdbc.update("UPDATE contact_handover_data SET captured_at = now() - interval '200 days' "
                + "WHERE contact_id IN (?, ?)", oldOne, oldTwo);
        Instant cutoff = Instant.now().minus(Duration.ofDays(90));

        TenantContext.setTenantId(tenant);
        assertThat(service.eligibleOlderThan(tenant, cutoff).orElseThrow().rowCount()).isEqualTo(2);
        assertThat(service.purgeOlderThan(tenant, cutoff, 1)).isEqualTo(1);
        assertThat(service.purgeOlderThan(tenant, cutoff, 10)).isEqualTo(1);
        assertThat(service.eligibleOlderThan(tenant, cutoff)).isEmpty();
        assertThatThrownBy(() -> service.purgeOlderThan(other, cutoff, 10))
                .isInstanceOf(CrossTenantAccessException.class);

        assertThat(superJdbc.queryForList(
                "SELECT contact_id FROM contact_handover_data WHERE tenant_id IN (?, ?)", UUID.class, tenant, other))
                .containsExactlyInAnyOrder(contact, foreign);
        superJdbc.update("DELETE FROM contact_handover_data WHERE tenant_id = ?", other);
    }

    @Test
    @DisplayName("blad zapisu nie wychodzi na zewnatrz, a log nie zawiera wartosci")
    void failureIsSwallowedWithoutValues() {
        Logger logger = (Logger) LoggerFactory.getLogger(ContactHandoverDataService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            // PostgreSQL refuses a NUL character in jsonb
            service.capture(tenant, contact, data(null, Map.of("nip", SECRET + "\u0000"), Map.of()));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(rows()).isZero();
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage()).contains(contact.toString()).doesNotContain(SECRET);
            assertThat(event.getThrowableProxy()).isNull();
        });
    }
}
