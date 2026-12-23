package com.contactcenter.domain.email;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerLockTestSupport;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * BE-402 on a REAL PostgreSQL under a role without BYPASSRLS: the remaining {@link EmailContactCreator} paths that
 * link a new contact/message to a customer take the DB-130 lock ({@code FOR SHARE} on the customer row) in the
 * consumer transaction, against the production {@code anonymize_customer} (V170, {@code FOR NO KEY UPDATE} first).
 * Covered paths, each in both interleavings (pattern of {@link Db130CustomerLockConcurrencyIntegrationTest}; latches
 * released in {@code finally}, blocking observed through {@code pg_blocking_pids}, every wait bounded):
 * <ol>
 *   <li>ad hoc OUTBOUND, customer found by the recipient address (lookup + lock);</li>
 *   <li>inbound {@code email.queued}, customer found by the sender address (lookup + lock);</li>
 *   <li>reply {@code email.sent} ({@code createOutboundContact}), customer taken from the inbound contact. The stand-in
 *       for {@code completeContactIfOpen} really UPDATEs the inbound contact row, and in the consumer-first tests the
 *       consumer PARKS right after that UPDATE, before the anonymiser starts. With the correct order (customer lock
 *       before the contact UPDATE) the anonymiser blocks on the customer row and everything finishes; with the
 *       inverted order (contact first) the anonymiser takes the customer lock, waits for the contact, and the
 *       consumer's later {@code FOR SHARE} closes the cycle: PostgreSQL {@code deadlock_detected} fails the test.</li>
 * </ol>
 * Also covered: two consumers holding {@code FOR SHARE} on the same customer at once (no blocking), an address with no
 * customer (normal flow), and redelivery of events for an already anonymised customer (idempotent, no contact,
 * metric {@code email.event.skipped}).
 */
@DisplayName("BE-402: blokada klienta w pozostalych sciezkach e-mail vs anonymize_customer (real DB)")
class Be402CustomerLockPathsConcurrencyIntegrationTest {

    private static final String ROLE = "cc_be402_lock";
    private static final String NAME = "Tenant BE-402 lock ";
    private static final String CLEAR_BODY = "<p>Szanowny Panie Kowalski, nr umowy 123</p>";
    private static final String CUSTOMER_EMAIL = "klient@example.com";
    private static final long WAIT_SECONDS = 10;

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate jdbc;
    private static JdbcTemplate txBoundJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static EmailContactCreator creator;
    private static final MeterRegistry meters = new SimpleMeterRegistry();
    private static final ContactService contactService = mock(ContactService.class);
    private static final EmailAttachmentStorageService storage = mock(EmailAttachmentStorageService.class);

    private ExecutorService executor;
    private UUID tenant;
    private UUID customer;
    private UUID messageId;
    private Instant messageAt;
    private UUID inboundContactId;
    private String attachmentKey;

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        jdbc = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 5);
        txBoundJdbc = new JdbcTemplate(restrictedPool);
        ctx = JpaTestContext.create(restrictedPool,
                new Class<?>[]{EmailMessage.class, CustomerLockTestSupport.entityType()},
                new Class<?>[]{EmailMessageRepository.class}, c -> {
                    CustomerLockTestSupport.register(c);
                    c.registerBean(EmailContactCreator.class, () -> new EmailContactCreator(contactService,
                            c.getBean(CustomerService.class), c.getBean(EmailMessageRepository.class),
                            mock(RabbitTemplate.class), mock(EmailEmlService.class), storage, meters));
                });
        creator = ctx.getBean(EmailContactCreator.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        reset(contactService, storage);
        executor = Executors.newFixedThreadPool(2);
        tenant = PostgresTestDatabase.insertTenant(jdbc, NAME + UUID.randomUUID());
        customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'Kowalski', '[]'::jsonb, CAST(? AS jsonb), 'MANUAL')",
                customer, tenant, "[\"" + CUSTOMER_EMAIL + "\"]");
        messageId = UUID.randomUUID();
        messageAt = Instant.parse("2026-12-23T08:00:00Z").plusSeconds(messageId.hashCode() & 0xffff);
        attachmentKey = "email-attachments/" + tenant + "/pending/" + UUID.randomUUID() + "/umowa.pdf";
        inboundContactId = null;
        when(contactService.findByChannelMetadataValue(anyString(), anyString(), any())).thenReturn(List.of());
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, NAME + "%");
        jdbc.update("DELETE FROM email_message WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
    }

    // ----------------------------------------------------------------------------------------------- scenarios

    @Test
    @DisplayName("ad hoc OUTBOUND po adresie, konsument pierwszy: anonimizacja czeka i obejmuje nowy kontakt i wiadomosc")
    void adHocAddressLookup_consumerFirst() throws Exception {
        insertMessage("OUTBOUND", "agent@example.com", CUSTOMER_EMAIL, null);
        consumerFirst(() -> adHocEvent());

        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND customer_id = ?", tenant, customer))
                .as("consumer created the contact before the anonymisation took the data").isEqualTo(1);
        assertThat(messageRow().get("contact_id")).as("message linked").isNotNull();
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("ad hoc OUTBOUND po adresie, anonimizacja pierwsza: konsument czeka, sciezka BE-392, bez kontaktu")
    void adHocAddressLookup_anonymisationFirst() throws Exception {
        insertMessage("OUTBOUND", "agent@example.com", CUSTOMER_EMAIL, null);
        AtomicInteger inserts = countInserts();
        anonymisationFirst(() -> adHocEvent());

        assertThat(inserts.get()).as("no contact created for an anonymised customer").isZero();
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant)).isZero();
        // the message is matched by the customer's address, so anonymize_customer already anonymised it (its S3 step
        // runs in GdprServiceImpl, not here); the BE-392 step of the consumer is then an idempotent no-op
        org.mockito.Mockito.verifyNoInteractions(storage);
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("inbound email.queued po adresie nadawcy, konsument pierwszy: kontakt i wiadomosc objete anonimizacja")
    void inboundQueued_consumerFirst() throws Exception {
        insertMessage("INBOUND", CUSTOMER_EMAIL, "agent@example.com", null);
        consumerFirst(() -> queuedEvent());

        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND customer_id = ?", tenant, customer))
                .isEqualTo(1);
        assertThat(messageRow().get("contact_id")).as("message linked to the new contact").isNotNull();
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("inbound email.queued po adresie nadawcy, anonimizacja pierwsza: bez kontaktu, wiadomosc zanonimizowana")
    void inboundQueued_anonymisationFirst() throws Exception {
        insertMessage("INBOUND", CUSTOMER_EMAIL, "agent@example.com", null);
        AtomicInteger inserts = countInserts();
        anonymisationFirst(() -> queuedEvent());

        assertThat(inserts.get()).as("no contact created for an anonymised sender").isZero();
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant)).isZero();
        // the message is matched by the customer's address, so anonymize_customer already anonymised it (its S3 step
        // runs in GdprServiceImpl, not here); the BE-392 step of the consumer is then an idempotent no-op
        org.mockito.Mockito.verifyNoInteractions(storage);
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("reply email.sent, konsument zaparkowany PO UPDATE kontaktu: anonimizacja czeka na klienta, brak zakleszczenia")
    void replyOutbound_consumerFirst() throws Exception {
        insertInboundContact();
        insertMessage("OUTBOUND", "agent@example.com", CUSTOMER_EMAIL, inboundContactId);
        Parker parker = new Parker();
        stubInboundContactAccess(parker);
        stubPlainInsert();
        driveConsumerFirst(() -> replyEvent(), parker);

        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND customer_id = ?", tenant, customer))
                .as("inbound + new outbound contact").isEqualTo(2);
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("reply email.sent (createOutboundContact), anonimizacja pierwsza: brak zakleszczenia, bez nowego kontaktu")
    void replyOutbound_anonymisationFirst() throws Exception {
        insertInboundContact();
        insertMessage("OUTBOUND", "agent@example.com", CUSTOMER_EMAIL, inboundContactId);
        stubInboundContactAccess(null);
        AtomicInteger inserts = countInserts();
        anonymisationFirst(() -> replyEvent());

        assertThat(inserts.get()).as("no outbound contact for an anonymised customer").isZero();
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant))
                .as("only the (anonymised) inbound contact").isEqualTo(1);
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("dwa konsumenty rownoczesnie: oba trzymaja FOR SHARE na tym samym kkliencie, bez blokowania")
    void twoConsumers_shareLockCompatible() throws Exception {
        UUID messageId2 = UUID.randomUUID();
        Instant messageAt2 = messageAt.plusSeconds(1);
        insertMessage(messageId, messageAt, "INBOUND", CUSTOMER_EMAIL, "agent@example.com", null);
        insertMessage(messageId2, messageAt2, "INBOUND", CUSTOMER_EMAIL, "agent@example.com", null);
        CountDownLatch bothHoldingLock = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        when(contactService.insertContact(any(Contact.class))).thenAnswer(inv -> {
            insertContactInConsumerTransaction(inv.getArgument(0));
            bothHoldingLock.countDown();
            assertThat(release.await(3 * WAIT_SECONDS, TimeUnit.SECONDS)).as("released").isTrue();
            return inv.getArgument(0);
        });
        try {
            Future<?> first = executor.submit(() -> queuedEvent(messageId, messageAt));
            Future<?> second = executor.submit(() -> queuedEvent(messageId2, messageAt2));
            // both consumers are parked INSIDE their transactions, i.e. both hold FOR SHARE on the customer row at
            // once: had the second one blocked on the first, it would never reach insertContact
            assertThat(bothHoldingLock.await(WAIT_SECONDS, TimeUnit.SECONDS))
                    .as("both consumers hold FOR SHARE concurrently (no blocking between them)").isTrue();
            release.countDown();
            first.get(WAIT_SECONDS, TimeUnit.SECONDS);
            second.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND customer_id = ?", tenant, customer))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("inbound email.queued, adres bez klienta: normalny przeplyw, kontakt bez klienta, bez metryki pominiecia")
    void inboundQueued_noCustomerForAddress() throws Exception {
        jdbc.update("DELETE FROM customer WHERE customer_id = ?", customer);
        insertMessage(messageId, messageAt, "INBOUND", CUSTOMER_EMAIL, "agent@example.com", null);
        stubPlainInsert();
        double before = skipped("inbound");

        queuedEvent(messageId, messageAt);

        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND customer_id IS NULL", tenant)).isEqualTo(1);
        assertThat(messageRow().get("contact_id")).as("message linked").isNotNull();
        assertThat(skipped("inbound")).isEqualTo(before);
    }

    @Test
    @DisplayName("redelivery email.sent ad hoc (jawny customerId) dla zanonimizowanego klienta: idempotentne, bez kontaktu")
    void adHocExplicitCustomer_redeliveryAfterAnonymisation() throws Exception {
        insertMessage("OUTBOUND", "agent@example.com", CUSTOMER_EMAIL, null);
        anonymiseCommitted();
        AtomicInteger inserts = countInserts();
        double before = skipped("adhoc");
        EmailEventPublisher.EmailEvent event = new EmailEventPublisher.EmailEvent(EmailEventPublisher.EventType.SENT,
                messageId, tenant, null, UUID.randomUUID(), null, "agent@example.com", "Umowa Kowalski", "OUTBOUND",
                Instant.now(), Map.of(EmailEventPublisher.METADATA_CUSTOMER_ID, customer.toString()), messageAt);

        creator.onEmailEvent(event);
        creator.onEmailEvent(event); // redelivery

        assertThat(inserts.get()).isZero();
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant)).isZero();
        assertThat(skipped("adhoc")).as("each skipped delivery is counted").isEqualTo(before + 2);
        org.mockito.Mockito.verifyNoInteractions(storage);
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("redelivery email.sent (reply) dla zanonimizowanego klienta: idempotentne, bez kontaktu OUTBOUND")
    void replyOutbound_redeliveryAfterAnonymisation() throws Exception {
        insertInboundContact();
        insertMessage("OUTBOUND", "agent@example.com", CUSTOMER_EMAIL, inboundContactId);
        stubInboundContactAccess(null);
        anonymiseCommitted();
        AtomicInteger inserts = countInserts();
        double before = skipped("reply");

        replyEvent();
        replyEvent(); // redelivery

        assertThat(inserts.get()).isZero();
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant))
                .as("only the (anonymised) inbound contact").isEqualTo(1);
        assertThat(skipped("reply")).isEqualTo(before + 2);
        assertNoClearTextLeft();
    }

    // -------------------------------------------------------------------------------------- interleaving drivers

    /**
     * The consumer parks (inside its transaction, after it took the customer lock) at its first insertContact; the
     * anonymisation must block on it, and after the release both finish. Asserts the blocking, not the outcome.
     */
    private void consumerFirst(Runnable event) throws Exception {
        Parker parker = new Parker();
        AtomicInteger calls = new AtomicInteger();
        when(contactService.insertContact(any(Contact.class))).thenAnswer(inv -> {
            boolean first = calls.incrementAndGet() == 1;
            if (first) {
                parker.recordPid();
            }
            insertContactInConsumerTransaction(inv.getArgument(0));
            if (first) {
                parker.park();
            }
            return inv.getArgument(0);
        });
        driveConsumerFirst(event, parker);
    }

    /** Parks the consumer thread (inside its transaction) at a chosen point until released. */
    private static final class Parker {
        final CountDownLatch parked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicLong consumerPid = new AtomicLong();

        void recordPid() {
            consumerPid.set(txBoundJdbc.queryForObject("SELECT pg_backend_pid()", Long.class));
        }

        void park() throws InterruptedException {
            recordPid();
            parked.countDown();
            assertThat(release.await(3 * WAIT_SECONDS, TimeUnit.SECONDS)).as("consumer released").isTrue();
        }
    }

    /**
     * Runs the consumer until it parks, then starts the anonymiser, which must block on the consumer (it holds the
     * customer FOR SHARE); after the release both must finish. A lock-order inversion makes one of the futures fail
     * with a PostgreSQL deadlock after the release.
     */
    private void driveConsumerFirst(Runnable event, Parker parker) throws Exception {
        try {
            Future<?> consumer = executor.submit(event);
            assertThat(parker.parked.await(WAIT_SECONDS, TimeUnit.SECONDS))
                    .as("consumer reached the parking point (it must already hold FOR SHARE on the customer)").isTrue();
            try (Connection anonymiser = restrictedPool.getConnection()) {
                anonymiser.setAutoCommit(false);
                long anonymiserPid = backendPid(anonymiser);
                Future<?> anonymisation = executor.submit(() -> {
                    anonymizeCustomerOn(anonymiser);
                    anonymiser.commit();
                    return null;
                });
                awaitBlockedBy(anonymiserPid, parker.consumerPid.get(), anonymisation, "anonymize_customer");
                assertThat(anonymisation.isDone()).as("anonymisation waits for the consumer's COMMIT").isFalse();

                parker.release.countDown();
                consumer.get(WAIT_SECONDS, TimeUnit.SECONDS);
                anonymisation.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        } finally {
            parker.release.countDown();
        }
    }

    /** The anonymisation holds the customer lock (uncommitted); the consumer must wait, then see is_deleted. */
    private void anonymisationFirst(Runnable event) throws Exception {
        Future<?> consumer;
        try (Connection anonymiser = restrictedPool.getConnection()) {
            anonymiser.setAutoCommit(false);
            long anonymiserPid = backendPid(anonymiser);
            anonymizeCustomerOn(anonymiser);

            consumer = executor.submit(event);
            awaitAnyBlockedBy(anonymiserPid, consumer, "e-mail consumer");
            assertThat(consumer.isDone()).as("consumer waits for the anonymisation's COMMIT").isFalse();
            anonymiser.commit();
        }
        consumer.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    /** insertContact stand-in that really inserts in the consumer's transaction (no parking). */
    private void stubPlainInsert() {
        when(contactService.insertContact(any(Contact.class))).thenAnswer(inv -> {
            insertContactInConsumerTransaction(inv.getArgument(0));
            return inv.getArgument(0);
        });
    }

    private AtomicInteger countInserts() {
        AtomicInteger calls = new AtomicInteger();
        when(contactService.insertContact(any(Contact.class))).thenAnswer(inv -> {
            calls.incrementAndGet();
            return inv.getArgument(0);
        });
        return calls;
    }

    // ------------------------------------------------------------------------------------------------- fixtures

    private void adHocEvent() {
        creator.onEmailEvent(new EmailEventPublisher.EmailEvent(EmailEventPublisher.EventType.SENT, messageId, tenant,
                null, UUID.randomUUID(), null, "agent@example.com", "Umowa Kowalski", "OUTBOUND", Instant.now(),
                null, messageAt));
    }

    private void queuedEvent() {
        queuedEvent(messageId, messageAt);
    }

    private void queuedEvent(UUID messageId, Instant messageAt) {
        creator.onEmailEvent(new EmailEventPublisher.EmailEvent(EmailEventPublisher.EventType.QUEUED, messageId, tenant,
                null, null, UUID.randomUUID(), "Jan Kowalski <" + CUSTOMER_EMAIL + ">", "Umowa Kowalski", "INBOUND",
                Instant.now(), null, messageAt));
    }

    private void replyEvent() {
        creator.onEmailEvent(new EmailEventPublisher.EmailEvent(EmailEventPublisher.EventType.SENT, messageId, tenant,
                inboundContactId, UUID.randomUUID(), null, "agent@example.com", "Umowa Kowalski", "OUTBOUND",
                Instant.now(), null, messageAt));
    }

    private void insertMessage(String direction, String from, String to, UUID contactId) {
        insertMessage(messageId, messageAt, direction, from, to, contactId);
    }

    private void insertMessage(UUID messageId, Instant messageAt, String direction, String from, String to,
                               UUID contactId) {
        jdbc.update("INSERT INTO email_message (message_id, message_at, tenant_id, contact_id, direction, from_address, "
                        + "to_address, subject, body_html, message_id_header, sent_at, delivery_status, attachments) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, 'Umowa Kowalski', ?, ?, ?, 'SENT', CAST(? AS jsonb))",
                messageId, java.sql.Timestamp.from(messageAt), tenant, contactId, direction, from, to, CLEAR_BODY,
                "<" + messageId + "@example.com>", java.sql.Timestamp.from(messageAt),
                "[{\"s3_key\":\"" + attachmentKey + "\",\"filename\":\"umowa.pdf\"}]");
    }

    private void insertInboundContact() {
        inboundContactId = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                + "remote_address, started_at) VALUES (?, ?, ?, 'EMAIL', 'INBOUND', 'ACTIVE', ?, now())",
                inboundContactId, tenant, customer, CUSTOMER_EMAIL);
    }

    /** Stand-ins reading the committed inbound contact and really UPDATE-ing its row inside the consumer's tx. */
    private void stubInboundContactAccess(Parker parkAfterUpdate) {
        when(contactService.findContactEntity(any(), any())).thenAnswer(inv -> Optional.of(Contact.builder()
                .contactId(inboundContactId).tenantId(tenant).customerId(customer).channel("EMAIL")
                .direction("INBOUND").status("ACTIVE").remoteAddress(CUSTOMER_EMAIL).build()));
        when(contactService.completeContactIfOpen(any(Contact.class), any())).thenAnswer(inv -> {
            txBoundJdbc.queryForObject("SELECT set_tenant_context(CAST(? AS uuid))::text", String.class, tenant.toString());
            boolean updated = txBoundJdbc.update("UPDATE contact SET status = 'COMPLETED', ended_at = now() "
                    + "WHERE contact_id = ? AND tenant_id = ?", inboundContactId, tenant) > 0;
            if (parkAfterUpdate != null) {
                parkAfterUpdate.park(); // the inbound contact row is now locked by this transaction
            }
            return updated;
        });
    }

    private void insertContactInConsumerTransaction(Contact c) {
        txBoundJdbc.queryForObject("SELECT set_tenant_context(CAST(? AS uuid))::text", String.class, tenant.toString());
        txBoundJdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                        + "remote_address, started_at) VALUES (?, ?, ?, 'EMAIL', ?, ?, ?, now())",
                c.getContactId(), c.getTenantId(), c.getCustomerId(), c.getDirection(), c.getStatus(),
                c.getRemoteAddress());
    }

    /** Runs and COMMITS anonymize_customer on its own connection (state before a (re)delivered event). */
    private void anonymiseCommitted() throws Exception {
        try (Connection c = restrictedPool.getConnection()) {
            c.setAutoCommit(false);
            anonymizeCustomerOn(c);
            c.commit();
        }
    }

    private double skipped(String path) {
        io.micrometer.core.instrument.Counter c = meters.find(EmailContactCreator.METRIC_EVENT_SKIPPED)
                .tags("reason", "customer_anonymised", "path", path).counter();
        return c == null ? 0 : c.count();
    }

    private void anonymizeCustomerOn(Connection conn) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT set_tenant_context(CAST(? AS uuid))::text")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
        try (PreparedStatement ps = conn.prepareStatement("SELECT anonymize_customer(?, ?, NULL, false)::text")) {
            ps.setObject(1, customer);
            ps.setObject(2, tenant);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
            }
        }
    }

    private static long backendPid(Connection conn) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT pg_backend_pid()");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void awaitBlockedBy(long blockedPid, long blockerPid, Future<?> future, String what) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (future.isDone()) {
                future.get();
                throw new AssertionError(what + " finished without ever waiting for the lock holder (pid " + blockerPid + ")");
            }
            Boolean blocked = jdbc.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class,
                    blockerPid, (int) blockedPid);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError(what + " (pid " + blockedPid + ") was not blocked by pid " + blockerPid
                + " within " + WAIT_SECONDS + " s");
    }

    private void awaitAnyBlockedBy(long blockerPid, Future<?> future, String what) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (future.isDone()) {
                future.get();
                throw new AssertionError(what + " finished without ever waiting for the lock holder (pid " + blockerPid + ")");
            }
            Integer blocked = jdbc.queryForObject(
                    "SELECT count(*)::int FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                    Integer.class, blockerPid);
            if (blocked != null && blocked > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError(what + " was not blocked by pid " + blockerPid + " within " + WAIT_SECONDS + " s");
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private Map<String, Object> messageRow() {
        return jdbc.queryForMap("SELECT contact_id, from_address, to_address, subject, body_html, "
                + "CAST(attachments AS text) AS attachments FROM email_message WHERE message_id = ? AND tenant_id = ?",
                messageId, tenant);
    }

    /** Whatever the order, neither the message nor any contact of the tenant keeps the customer's clear-text PII. */
    private void assertNoClearTextLeft() {
        Map<String, Object> m = messageRow();
        assertThat(m.get("from_address")).isEqualTo("anonymized@example.com");
        assertThat(m.get("to_address")).isEqualTo("anonymized@example.com");
        assertThat(m.get("subject")).isEqualTo("[ANONYMIZED]");
        assertThat(m.get("body_html")).isNull();
        assertThat((String) m.get("attachments")).isEqualTo("[]");
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND remote_address IS NOT NULL", tenant))
                .as("no contact keeps a clear-text address").isZero();
    }
}
