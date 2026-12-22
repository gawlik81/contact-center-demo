package com.contactcenter.domain.email;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerLockTestSupport;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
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
 * DB-130 on a REAL PostgreSQL under a role without BYPASSRLS: the {@code email.sent} consumer
 * ({@link EmailContactCreator}, ad hoc OUTBOUND branch) takes {@code FOR SHARE} on the customer row, the production
 * {@code anonymize_customer} (V170) takes {@code FOR NO KEY UPDATE} on it first. Both interleavings are driven
 * deterministically (a latch holds one side's transaction open; blocking is observed through
 * {@code pg_blocking_pids}, no sleeps as synchronisation):
 * <ol>
 *   <li>consumer first: anonymisation waits for the consumer's COMMIT, then also anonymises the new contact and the
 *       linked message;</li>
 *   <li>anonymisation first: the consumer waits for its COMMIT, re-evaluates, sees {@code is_deleted = true} and takes
 *       the BE-392 path (message anonymised, no contact).</li>
 * </ol>
 * Real: customer lock (service + repository), {@link EmailMessageRepository}, {@link EmailContactCreator} as a
 * transactional bean, {@code anonymize_customer}. Stand-in: {@link ContactService#insertContact}, which inserts the
 * contact with plain JDBC on the transaction-bound connection, so it is a part of the consumer's transaction.
 */
@DisplayName("DB-130: blokada wiersza klienta - email.sent vs anonymize_customer (real DB)")
class Db130CustomerLockConcurrencyIntegrationTest {

    private static final String ROLE = "cc_db130_lock";
    private static final String NAME = "Tenant DB-130 lock ";
    private static final String CLEAR_BODY = "<p>Szanowny Panie Kowalski, nr umowy 123</p>";
    private static final long WAIT_SECONDS = 10;

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate jdbc;
    private static JdbcTemplate txBoundJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static EmailContactCreator creator;
    private static final ContactService contactService = mock(ContactService.class);
    private static final EmailAttachmentStorageService storage = mock(EmailAttachmentStorageService.class);

    private ExecutorService executor;
    private UUID tenant;
    private UUID customer;
    private UUID messageId;
    private Instant messageAt;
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
                            mock(RabbitTemplate.class), mock(EmailEmlService.class), storage));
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
                + "VALUES (?, ?, 'Jan', 'Kowalski', '[]'::jsonb, '[]'::jsonb, 'MANUAL')",
                customer, tenant);
        messageId = UUID.randomUUID();
        messageAt = Instant.parse("2026-12-22T08:00:00Z").plusSeconds(messageId.hashCode() & 0xffff);
        attachmentKey = "email-attachments/" + tenant + "/pending/" + UUID.randomUUID() + "/umowa.pdf";
        jdbc.update("INSERT INTO email_message (message_id, message_at, tenant_id, contact_id, direction, from_address, "
                        + "to_address, subject, body_html, message_id_header, sent_at, delivery_status, attachments) "
                        + "VALUES (?, ?, ?, NULL, 'OUTBOUND', 'agent@example.com', 'klient@example.com', "
                        + "'Umowa Kowalski', ?, ?, ?, 'SENT', CAST(? AS jsonb))",
                messageId, java.sql.Timestamp.from(messageAt), tenant, CLEAR_BODY, "<" + messageId + "@example.com>",
                java.sql.Timestamp.from(messageAt),
                "[{\"s3_key\":\"" + attachmentKey + "\",\"filename\":\"umowa.pdf\"}]");
        when(contactService.findByChannelMetadataValue(anyString(), anyString(), any())).thenReturn(List.of());
    }

    @AfterEach
    void cleanUp() {
        executor.shutdownNow();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, NAME + "%");
        jdbc.update("DELETE FROM email_message WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
    }

    // ---------------------------------------------------------------------------------------------------------

    /** The FIRST insertContact call parks the consumer transaction (after it took FOR SHARE) until released. */
    private final class HeldConsumer {
        final CountDownLatch lockTaken = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicLong pid = new AtomicLong();
        final AtomicInteger calls = new AtomicInteger();

        void install() {
            when(contactService.insertContact(any(Contact.class))).thenAnswer(inv -> {
                // runs AFTER the customer FOR SHARE and INSIDE the consumer transaction (txBoundJdbc joins it)
                boolean first = calls.incrementAndGet() == 1;
                if (first) {
                    pid.set(txBoundJdbc.queryForObject("SELECT pg_backend_pid()", Long.class));
                }
                insertContactInConsumerTransaction(inv.getArgument(0));
                if (first) {
                    lockTaken.countDown();
                    assertThat(release.await(3 * WAIT_SECONDS, TimeUnit.SECONDS)).as("consumer released").isTrue();
                }
                return inv.getArgument(0);
            });
        }
    }

    @Test
    @DisplayName("konsument pierwszy: anonimizacja czeka na COMMIT konsumenta i anonimizuje tez nowy kontakt i wiadomosc")
    void consumerFirst_anonymisationWaitsAndThenCoversNewContactAndMessage() throws Exception {
        HeldConsumer held = new HeldConsumer();
        held.install();
        try {
            Future<?> consumer = executor.submit(() -> sentEvent(messageId, messageAt));
            assertThat(held.lockTaken.await(WAIT_SECONDS, TimeUnit.SECONDS))
                    .as("consumer reached insertContact (it must have taken FOR SHARE before)").isTrue();
            assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant))
                    .as("the insert is part of the still open consumer transaction (not visible to others)").isZero();

            try (Connection anonymiser = restrictedPool.getConnection()) {
                anonymiser.setAutoCommit(false);
                long anonymiserPid = backendPid(anonymiser);
                Future<?> anonymisation = executor.submit(() -> {
                    anonymizeCustomerOn(anonymiser, false);
                    anonymiser.commit();
                    return null;
                });

                awaitBlockedBy(anonymiserPid, held.pid.get(), anonymisation, "anonymize_customer");
                assertThat(anonymisation.isDone()).as("anonymisation must wait for the consumer's COMMIT").isFalse();
                assertThat(messageRow().get("subject")).as("nothing anonymised yet").isEqualTo("Umowa Kowalski");

                held.release.countDown();
                consumer.get(WAIT_SECONDS, TimeUnit.SECONDS);
                anonymisation.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }
        } finally {
            held.release.countDown(); // a failing assertion must not leave the consumer parked
        }

        // the anonymisation saw the consumer's committed contact and message link
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND customer_id = ?", tenant, customer))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT remote_address FROM contact WHERE tenant_id = ?", String.class, tenant))
                .as("new contact anonymised").isNull();
        assertThat(messageRow().get("contact_id")).as("message linked to the new contact").isNotNull();
        assertNoClearTextLeft();
    }

    @Test
    @DisplayName("dry run anonymize_customer nie blokuje sie na FOR SHARE konsumenta (nie bierze blokady klienta)")
    void dryRunDoesNotBlockOnConsumerLock() throws Exception {
        HeldConsumer held = new HeldConsumer();
        held.install();
        try {
            Future<?> consumer = executor.submit(() -> sentEvent(messageId, messageAt));
            assertThat(held.lockTaken.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Future<String> dryRun = executor.submit(() -> {
                try (Connection conn = restrictedPool.getConnection()) {
                    conn.setAutoCommit(false);
                    String result = anonymizeCustomerOn(conn, true);
                    conn.commit();
                    return result;
                }
            });
            assertThat(dryRun.get(WAIT_SECONDS, TimeUnit.SECONDS))
                    .as("dry run finished while the consumer still holds FOR SHARE").contains("\"dry_run\"");
            assertThat(consumer.isDone()).as("consumer still parked").isFalse();
            assertThat(jdbc.queryForObject("SELECT is_deleted FROM customer WHERE customer_id = ?", Boolean.class, customer))
                    .as("dry run changes nothing").isFalse();

            held.release.countDown();
            consumer.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            held.release.countDown();
        }
        assertThat(messageRow().get("contact_id")).as("consumer completed normally").isNotNull();
    }

    @Test
    @DisplayName("dwa konsumenty FOR SHARE tego samego klienta nie blokuja sie nawzajem")
    void twoConsumersDoNotBlockEachOther() throws Exception {
        UUID secondMessageId = UUID.randomUUID();
        Instant secondMessageAt = messageAt.plusSeconds(1);
        insertMessage(secondMessageId, secondMessageAt);
        HeldConsumer held = new HeldConsumer();
        held.install();
        try {
            Future<?> first = executor.submit(() -> sentEvent(messageId, messageAt));
            assertThat(held.lockTaken.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Future<?> second = executor.submit(() -> sentEvent(secondMessageId, secondMessageAt));
            second.get(WAIT_SECONDS, TimeUnit.SECONDS); // would time out if FOR SHARE blocked FOR SHARE
            assertThat(first.isDone()).as("first consumer still parked while the second finished").isFalse();

            held.release.countDown();
            first.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            held.release.countDown();
        }
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND customer_id = ?", tenant, customer))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("timeout oczekiwania na blokade propaguje wyjatek (retry RabbitMQ), nic nie zapisuje; ponowne dostarczenie idzie sciezka BE-392")
    void lockWaitTimeoutPropagatesAndRedeliveryTakesBe392Path() throws Exception {
        AtomicInteger insertCalls = new AtomicInteger();
        when(contactService.insertContact(any(Contact.class))).thenAnswer(inv -> {
            insertCalls.incrementAndGet();
            return inv.getArgument(0);
        });

        try (Connection anonymiser = restrictedPool.getConnection()) {
            anonymiser.setAutoCommit(false);
            anonymizeCustomerOn(anonymiser, false); // holds FOR NO KEY UPDATE until COMMIT, longer than the 5 s JPA timeout

            // the harness has the application's global 5 s JPA query timeout: the consumer's FOR SHARE gives up
            Future<?> consumer = executor.submit(() -> sentEvent(messageId, messageAt));
            Throwable thrown = org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> consumer.get(3 * WAIT_SECONDS, TimeUnit.SECONDS)).getCause();
            assertThat(isTimeout(thrown)).as("timeout propagates (not swallowed), was: %s", thrown).isTrue();

            assertThat(insertCalls.get()).as("nothing written by the failed attempt").isZero();
            assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant)).isZero();
            assertThat(messageRow().get("contact_id")).isNull();
            assertThat(messageRow().get("subject")).as("message untouched").isEqualTo("Umowa Kowalski");

            anonymiser.commit();
        }

        // redelivery after the anonymisation committed: customer is_deleted -> BE-392 path
        sentEvent(messageId, messageAt);
        assertThat(insertCalls.get()).isZero();
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant)).isZero();
        assertNoClearTextLeft();
    }

    private static boolean isTimeout(Throwable t) {
        for (; t != null; t = t.getCause()) {
            if (t.getClass().getSimpleName().contains("Timeout")
                    || (t instanceof java.sql.SQLException sql && "57014".equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("anonimizacja pierwsza: konsument czeka na COMMIT, widzi is_deleted i idzie sciezka BE-392 (bez kontaktu)")
    void anonymisationFirst_consumerWaitsAndTakesBe392Path() throws Exception {
        AtomicInteger insertCalls = new AtomicInteger();
        when(contactService.insertContact(any(Contact.class))).thenAnswer(inv -> {
            insertCalls.incrementAndGet();
            return inv.getArgument(0);
        });

        Future<?> consumer;
        try (Connection anonymiser = restrictedPool.getConnection()) {
            anonymiser.setAutoCommit(false);
            long anonymiserPid = backendPid(anonymiser);
            anonymizeCustomerOn(anonymiser, false); // lock on the customer row is held until COMMIT below

            consumer = executor.submit(() -> sentEvent(messageId, messageAt));
            awaitAnyBlockedBy(anonymiserPid, consumer, "email.sent consumer");
            assertThat(consumer.isDone()).as("consumer must wait for the anonymisation's COMMIT").isFalse();

            anonymiser.commit();
        }
        consumer.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(insertCalls.get()).as("BE-392 path: no contact is created").isZero();
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ?", tenant)).isZero();
        assertThat(messageRow().get("subject")).isEqualTo("[ANONYMIZED]");
        org.mockito.Mockito.verify(storage).delete(attachmentKey);
        assertNoClearTextLeft();
    }

    // ---------------------------------------------------------------------------------------------------------

    private void insertMessage(UUID id, Instant at) {
        jdbc.update("INSERT INTO email_message (message_id, message_at, tenant_id, contact_id, direction, from_address, "
                        + "to_address, subject, body_html, message_id_header, sent_at, delivery_status, attachments) "
                        + "VALUES (?, ?, ?, NULL, 'OUTBOUND', 'agent@example.com', 'klient@example.com', "
                        + "'Umowa Kowalski', ?, ?, ?, 'SENT', '[]'::jsonb)",
                id, java.sql.Timestamp.from(at), tenant, CLEAR_BODY, "<" + id + "@example.com>", java.sql.Timestamp.from(at));
    }

    private void sentEvent(UUID messageId, Instant messageAt) {
        creator.onEmailEvent(new EmailEventPublisher.EmailEvent(EmailEventPublisher.EventType.SENT, messageId, tenant,
                null, UUID.randomUUID(), null, "agent@example.com", "Umowa Kowalski", "OUTBOUND", Instant.now(),
                Map.of(EmailEventPublisher.METADATA_CUSTOMER_ID, customer.toString()), messageAt));
    }

    private void insertContactInConsumerTransaction(Contact c) {
        txBoundJdbc.queryForObject("SELECT set_tenant_context(CAST(? AS uuid))::text", String.class, tenant.toString());
        txBoundJdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                        + "remote_address, started_at) VALUES (?, ?, ?, 'EMAIL', 'OUTBOUND', 'COMPLETED', ?, now())",
                c.getContactId(), c.getTenantId(), c.getCustomerId(), c.getRemoteAddress());
    }

    private String anonymizeCustomerOn(Connection conn, boolean dryRun) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT set_tenant_context(CAST(? AS uuid))::text")) {
            ps.setString(1, tenant.toString());
            ps.execute();
        }
        try (PreparedStatement ps = conn.prepareStatement("SELECT anonymize_customer(?, ?, NULL, ?)::text")) {
            ps.setObject(1, customer);
            ps.setObject(2, tenant);
            ps.setBoolean(3, dryRun);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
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

    /** Waits (bounded) until backend {@code blockedPid} is blocked by backend {@code blockerPid}. */
    private void awaitBlockedBy(long blockedPid, long blockerPid, Future<?> future, String what) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            if (future.isDone()) {
                future.get(); // surfaces the real failure instead of a vague timeout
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

    /** Waits (bounded) until ANY backend is blocked by {@code blockerPid}. */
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
        return jdbc.queryForMap("SELECT contact_id, to_address, subject, body_html, CAST(attachments AS text) AS attachments "
                + "FROM email_message WHERE message_id = ? AND tenant_id = ?", messageId, tenant);
    }

    /** No e-mail message / contact of the tenant keeps the customer's clear-text PII, whatever the order was. */
    private void assertNoClearTextLeft() {
        Map<String, Object> m = messageRow();
        assertThat(m.get("to_address")).isEqualTo("anonymized@example.com");
        assertThat(m.get("subject")).isEqualTo("[ANONYMIZED]");
        assertThat(m.get("body_html")).isNull();
        assertThat((String) m.get("attachments")).isEqualTo("[]");
        assertThat(count("SELECT count(*) FROM contact WHERE tenant_id = ? AND remote_address IS NOT NULL", tenant))
                .as("no contact keeps a clear-text address").isZero();
    }
}
