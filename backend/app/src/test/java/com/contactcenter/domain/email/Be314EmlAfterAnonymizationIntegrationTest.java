package com.contactcenter.domain.email;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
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
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-314 on a REAL PostgreSQL: the EML archive of an e-mail contact must not come back after the data subject was
 * anonymised ({@code contact.anonymized_at}). Real: {@link EmailMessageRepository} (incl. its conditional
 * {@code updateEmlS3Key}), {@link EmailContactCreator}, the production {@code anonymize_customer}. Stand-ins:
 * {@link EmailEmlService} (no S3), {@link ContactService} (the two calls the flow makes, with the production SQL of
 * the conditional {@code recording_url} write).
 */
@DisplayName("BE-314: EML po anonimizacji klienta (real DB)")
class Be314EmlAfterAnonymizationIntegrationTest {

    private static final String ROLE = "cc_be314_eml";
    private static final String TENANT_NAME = "Tenant BE-314 eml ";
    private static final String KEY = "eml/be314.eml";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static EmailMessageRepository repository;

    private UUID tenant;
    private UUID customer;
    private UUID contact;
    private UUID messageId;
    private Instant messageAt;
    private ContactService contactService;
    private EmailEmlService eml;
    private EmailContactCreator creator;
    private volatile Runnable afterRecordingUrlWrite = () -> { };

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        jdbc = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 3);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{EmailMessage.class},
                new Class<?>[]{EmailMessageRepository.class}, null);
        repository = ctx.getBean(EmailMessageRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'BE314', '[]'::jsonb, '[]'::jsonb, 'MANUAL')", customer, tenant);
        contact = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                + "remote_address, started_at) VALUES (?, ?, ?, 'EMAIL', 'INBOUND', 'QUEUED', 'klient@example.com', now())",
                contact, tenant, customer);
        TenantContext.setTenantId(tenant);
        messageAt = Instant.parse("2026-12-09T08:00:00Z");
        EmailMessage saved = repository.save(EmailMessage.builder().tenantId(tenant).contactId(contact)
                .direction("INBOUND").fromAddress("klient@example.com").toAddress("biuro@example.com")
                .subject("Temat").bodyText("tresc").receivedAt(messageAt).messageAt(messageAt).build()).orElseThrow();
        messageId = saved.getId();

        eml = mock(EmailEmlService.class);
        contactService = mock(ContactService.class);
        when(contactService.isContactAnonymized(any(), any())).thenAnswer(inv -> Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT anonymized_at IS NOT NULL FROM contact WHERE contact_id = ?",
                        Boolean.class, inv.<UUID>getArgument(0))));
        when(contactService.updateRecordingUrl(any(), any(), any())).thenAnswer(inv -> {
            // The production SQL of ContactRepository#updateRecordingUrl
            int updated = jdbc.update("UPDATE contact SET recording_url = ? "
                            + "WHERE contact_id = ? AND tenant_id = ? AND anonymized_at IS NULL",
                    inv.<String>getArgument(2), inv.<UUID>getArgument(0), inv.<UUID>getArgument(1));
            afterRecordingUrlWrite.run();
            return updated > 0;
        });
        afterRecordingUrlWrite = () -> { };
        creator = new EmailContactCreator(contactService, mock(CustomerService.class), repository,
                mock(RabbitTemplate.class), eml, mock(EmailAttachmentStorageService.class));
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        jdbc.update("DELETE FROM email_message WHERE tenant_id = ?", tenant);
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, TENANT_NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?", tenant);
    }

    @Test
    @DisplayName("kontakt zanonimizowany przed generowaniem: EML nie jest generowany ani wgrywany, brak wskaznikow")
    void anonymizedBeforeGeneration() throws Exception {
        anonymize();

        generateAndStoreEml();

        verify(eml, never()).generateAndUpload(any(), any(), any());
        assertNoPointers();
    }

    @Test
    @DisplayName("anonimizacja w trakcie uploadu EML: zapis odrzucony, obiekt usuniety, eml_s3_key nie wraca")
    void anonymizedDuringUpload() throws Exception {
        when(eml.generateAndUpload(any(), any(), any())).thenAnswer(inv -> {
            anonymize();
            return KEY;
        });

        generateAndStoreEml();

        verify(eml).deleteOrphaned(contact, KEY);
        assertNoPointers();
    }

    @Test
    @DisplayName("anonimizacja miedzy zapisem recording_url a eml_s3_key: warunkowy UPDATE odrzucony, obiekt usuniety")
    void anonymizedBetweenTheTwoWrites() throws Exception {
        when(eml.generateAndUpload(any(), any(), any())).thenReturn(KEY);
        afterRecordingUrlWrite = this::anonymize;

        generateAndStoreEml();

        verify(eml).deleteOrphaned(contact, KEY);
        assertNoPointers();
    }

    @Test
    @DisplayName("regresja: zwykly kontakt zapisuje recording_url i eml_s3_key, obiekt zostaje")
    void plainContactStoresBothPointers() throws Exception {
        when(eml.generateAndUpload(any(), any(), any())).thenReturn(KEY);

        generateAndStoreEml();

        assertThat(jdbc.queryForObject("SELECT recording_url FROM contact WHERE contact_id = ?", String.class,
                contact)).isEqualTo(KEY);
        assertThat(jdbc.queryForObject("SELECT eml_s3_key FROM email_message WHERE message_id = ?", String.class,
                messageId)).isEqualTo(KEY);
        verify(eml, never()).deleteOrphaned(any(), any());
    }

    @Test
    @DisplayName("updateEmlS3Key (takze follow-up) nic nie zapisuje dla wiadomosci zanonimizowanego kontaktu")
    void repositoryWriteIsConditional() {
        anonymize();

        assertThat(repository.updateEmlS3Key(messageId, messageAt, tenant, KEY)).isFalse();

        assertNoPointers();
    }

    @Test
    @DisplayName("updateEmlS3Key bierze blokade FOR SHARE wiersza kontaktu: czeka na inna transakcje trzymajaca ten wiersz")
    void updateEmlS3KeyShareLocksTheContactRow() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection holder = superuserPool.getConnection()) {
            holder.setAutoCommit(false);
            int holderPid;
            try (var st = holder.createStatement()) {
                var rs = st.executeQuery("SELECT pg_backend_pid()");
                rs.next();
                holderPid = rs.getInt(1);
                // Only the contact row: with no FOR SHARE in the repository nothing would make the writer wait.
                st.execute("SELECT 1 FROM contact WHERE contact_id = '" + contact + "' FOR UPDATE");
            }
            Future<Boolean> write = executor.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    return repository.updateEmlS3Key(messageId, messageAt, tenant, KEY);
                } finally {
                    TenantContext.clear();
                }
            });
            awaitBlockedBy(holderPid);
            assertThat(write.isDone()).isFalse();
            holder.commit();

            assertThat(write.get(15, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT eml_s3_key FROM email_message WHERE message_id = ?", String.class,
                messageId)).isEqualTo(KEY);
    }

    /** Waits (up to 15 s) until some backend of this database is really blocked by the given backend pid. */
    private static void awaitBlockedBy(int holderPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            Boolean blocked = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity "
                    + "WHERE datname = current_database() AND ? = ANY(pg_blocking_pids(pid)))", Boolean.class,
                    holderPid);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("No backend became blocked by pid " + holderPid + " within 15 s");
    }

    private void generateAndStoreEml() throws Exception {
        Method method = EmailContactCreator.class.getDeclaredMethod("generateAndStoreEml",
                UUID.class, Instant.class, UUID.class, UUID.class);
        method.setAccessible(true);
        method.invoke(creator, messageId, messageAt, contact, tenant);
    }

    private void anonymize() {
        jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, FALSE)::text", String.class, customer, tenant);
    }

    private void assertNoPointers() {
        assertThat(jdbc.queryForObject("SELECT recording_url FROM contact WHERE contact_id = ?", String.class,
                contact)).isNull();
        assertThat(jdbc.queryForObject("SELECT eml_s3_key FROM email_message WHERE message_id = ?", String.class,
                messageId)).isNull();
    }
}
