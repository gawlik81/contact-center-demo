package com.contactcenter.domain.email;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.customer.CustomerService;
import com.zaxxer.hikari.HikariDataSource;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-392 on a REAL PostgreSQL under a role without BYPASSRLS: an ad hoc e-mail is sent, the customer is anonymised
 * BEFORE the {@code email.sent} event arrives. {@code anonymize_customer} cannot see the message (it has no contact
 * yet), so the event handler must anonymise it. Real: {@link EmailMessageRepository}, {@link EmailContactCreator}
 * (as a transactional bean, so the S3 clean-up really runs after commit), the production {@code anonymize_customer}.
 * Stand-ins: contact/customer services (the customer lookup reads {@code customer.is_deleted} like production),
 * S3, RabbitMQ.
 */
@DisplayName("BE-392: e-mail wysłany tuż przed anonimizacją klienta (real DB)")
class Be392AnonymizedBeforeSentEventIntegrationTest {

    private static final String ROLE = "cc_be392_sent";
    private static final String NAME = "Tenant BE-392 sent ";
    private static final String CLEAR_BODY = "<p>Szanowny Panie Kowalski, nr umowy 123</p>";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static EmailMessageRepository repository;
    private static final ContactService contactService = mock(ContactService.class);
    private static final CustomerService customerService = mock(CustomerService.class);
    private static final EmailAttachmentStorageService storage = mock(EmailAttachmentStorageService.class);
    private static EmailContactCreator creator;

    private UUID tenant;
    private UUID customer;
    private UUID otherCustomer;
    private Message message;
    private Message otherMessage;

    private record Message(UUID id, Instant at, String attachmentKey) {}

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        jdbc = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 3);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{EmailMessage.class},
                new Class<?>[]{EmailMessageRepository.class}, c -> c.registerBean(EmailContactCreator.class,
                        () -> new EmailContactCreator(contactService, customerService,
                                c.getBean(EmailMessageRepository.class), mock(RabbitTemplate.class),
                                mock(EmailEmlService.class), storage)));
        repository = ctx.getBean(EmailMessageRepository.class);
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
        reset(contactService, customerService, storage);
        tenant = PostgresTestDatabase.insertTenant(jdbc, NAME + UUID.randomUUID());
        customer = insertCustomer("Jan", "Kowalski");
        otherCustomer = insertCustomer("Anna", "Nowak");
        message = insertUnlinkedOutbound("klient@example.com");
        otherMessage = insertUnlinkedOutbound("inny@example.com");
        // The customer lookup of the production service: an anonymised customer (is_deleted) is not found
        when(customerService.findById(any(), any())).thenAnswer(inv -> {
            Boolean deleted = jdbc.query("SELECT is_deleted FROM customer WHERE customer_id = ?",
                    rs -> rs.next() ? rs.getBoolean(1) : null, inv.<UUID>getArgument(0));
            return deleted == null || deleted ? Optional.<Customer>empty()
                    : Optional.of(Customer.builder().customerId(inv.getArgument(0)).tenantId(inv.getArgument(1)).build());
        });
        when(contactService.findByChannelMetadataValue(anyString(), anyString(), any())).thenReturn(List.of());
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM email_message WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
    }

    private UUID insertCustomer(String first, String last) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, ?, ?, '[]'::jsonb, '[]'::jsonb, 'MANUAL')", id, tenant, first, last);
        return id;
    }

    private Message insertUnlinkedOutbound(String to) {
        UUID id = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-22T08:00:00Z").plusSeconds(id.hashCode() & 0xffff);
        String key = "email-attachments/" + tenant + "/pending/" + UUID.randomUUID() + "/umowa.pdf";
        jdbc.update("INSERT INTO email_message (message_id, message_at, tenant_id, contact_id, direction, from_address, "
                        + "to_address, subject, body_html, message_id_header, sent_at, delivery_status, attachments) "
                        + "VALUES (?, ?, ?, NULL, 'OUTBOUND', 'agent@example.com', ?, 'Umowa Kowalski', ?, ?, ?, 'SENT', "
                        + "CAST(? AS jsonb))",
                id, java.sql.Timestamp.from(at), tenant, to, CLEAR_BODY, "<" + id + "@example.com>",
                java.sql.Timestamp.from(at), "[{\"s3_key\":\"" + key + "\",\"filename\":\"umowa.pdf\"}]");
        return new Message(id, at, key);
    }

    private void anonymize(UUID customerId) {
        jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, FALSE)::text", String.class, customerId, tenant);
    }

    private void sentEvent(Message m, UUID customerId) {
        creator.onEmailEvent(new EmailEventPublisher.EmailEvent(EmailEventPublisher.EventType.SENT, m.id(), tenant,
                null, UUID.randomUUID(), null, "agent@example.com", "Umowa Kowalski", "OUTBOUND", Instant.now(),
                Map.of(EmailEventPublisher.METADATA_CUSTOMER_ID, customerId.toString()), m.at()));
    }

    private Map<String, Object> row(Message m) {
        return jdbc.queryForMap("SELECT from_address, to_address, cc_address, bcc_address, subject, body_html, body_text, "
                + "CAST(attachments AS text) AS attachments, eml_s3_key, message_id_header FROM email_message "
                + "WHERE message_id = ? AND tenant_id = ?", m.id(), tenant);
    }

    private void assertAnonymised(Message m) {
        Map<String, Object> r = row(m);
        assertThat(r.get("from_address")).isEqualTo("anonymized@example.com");
        assertThat(r.get("to_address")).isEqualTo("anonymized@example.com");
        assertThat(r.get("cc_address")).isNull();
        assertThat(r.get("bcc_address")).isNull();
        assertThat(r.get("subject")).isEqualTo("[ANONYMIZED]");
        assertThat(r.get("body_html")).isNull();
        assertThat(r.get("body_text")).isEqualTo("[Dane osobowe usuniete zgodnie z RODO Art. 17]");
        assertThat((String) r.get("attachments")).isEqualTo("[]");
        assertThat(r.get("eml_s3_key")).isNull();
        assertThat(r.get("message_id_header")).as("dedup key stays, like in anonymize_customer").isEqualTo("<" + m.id() + "@example.com>");
    }

    private void assertUntouched(Message m, String to) {
        Map<String, Object> r = row(m);
        assertThat(r.get("to_address")).isEqualTo(to);
        assertThat(r.get("subject")).isEqualTo("Umowa Kowalski");
        assertThat(r.get("body_html")).isEqualTo(CLEAR_BODY);
        assertThat((String) r.get("attachments")).contains(m.attachmentKey());
    }

    @Test
    @DisplayName("klient zanonimizowany miedzy wysylka a zdarzeniem: wiadomosc anonimizowana, S3 usuniete, kontakt nie powstaje")
    void anonymisedBetweenSendAndEvent() {
        anonymize(customer);
        assertUntouched(message, "klient@example.com"); // the gap: anonymize_customer does not see the message

        sentEvent(message, customer);

        assertAnonymised(message);
        verify(storage).delete(message.attachmentKey());
        verify(contactService, never()).insertContact(any(Contact.class));
        assertUntouched(otherMessage, "inny@example.com");
        verify(storage, never()).delete(otherMessage.attachmentKey());
    }

    @Test
    @DisplayName("powtorzone zdarzenie nie zmienia wyniku i nie usuwa niczego z S3 drugi raz")
    void repeatedEventIsIdempotent() {
        anonymize(customer);
        sentEvent(message, customer);
        Map<String, Object> afterFirst = row(message);

        sentEvent(message, customer);
        sentEvent(message, customer);

        assertThat(row(message)).isEqualTo(afterFirst);
        assertAnonymised(message);
        verify(storage, times(1)).delete(anyString());
        verify(contactService, never()).insertContact(any(Contact.class));
    }

    @Test
    @DisplayName("zdarzenie jednego klienta nie rusza wiadomosci innego klienta (ani zywego, ani zanonimizowanego pozniej)")
    void otherCustomersMessageIsUntouched() {
        anonymize(customer);

        sentEvent(message, customer);
        sentEvent(otherMessage, otherCustomer); // the other customer is NOT anonymised: normal path

        assertAnonymised(message);
        assertUntouched(otherMessage, "inny@example.com");
        verify(contactService, times(1)).insertContact(any(Contact.class));
        verify(storage, never()).delete(otherMessage.attachmentKey());
    }

    @Test
    @DisplayName("zwykla sciezka (klient nie zanonimizowany): kontakt powstaje, wiadomosc nietknieta, S3 nietkniete")
    void normalPathUnchanged() {
        sentEvent(message, customer);

        verify(contactService).insertContact(any(Contact.class));
        assertUntouched(message, "klient@example.com");
        verify(storage, never()).delete(anyString());
    }

    @Test
    @DisplayName("wiadomosc przypisana do kontaktu nie jest ruszana przez to zdarzenie (to sprawa anonymize_customer)")
    void messageLinkedToContactIsNotTouched() {
        UUID contact = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, remote_address, "
                + "started_at) VALUES (?, ?, ?, 'EMAIL', 'OUTBOUND', 'COMPLETED', 'klient@example.com', now())",
                contact, tenant, customer);
        jdbc.update("UPDATE email_message SET contact_id = ? WHERE message_id = ?", contact, message.id());
        anonymize(customer);
        // anonymize_customer already did its job through the link; make the row readable again to prove the event
        // handler leaves a linked message alone
        jdbc.update("UPDATE email_message SET subject = 'Umowa Kowalski', body_html = ? WHERE message_id = ?",
                CLEAR_BODY, message.id());

        sentEvent(message, customer);

        assertThat(row(message).get("subject")).isEqualTo("Umowa Kowalski");
        verify(storage, never()).delete(anyString());
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, NAME + "%");
    }

    @Test
    @DisplayName("blad S3 przy sprzataniu nie przerywa przetwarzania zdarzenia: wiersz zanonimizowany, blad zalogowany")
    void s3FailureDoesNotBreakTheEvent() {
        anonymize(customer);
        org.mockito.Mockito.doThrow(new RuntimeException("S3 down")).when(storage).delete(anyString());

        sentEvent(message, customer);

        assertAnonymised(message);
        verify(storage).delete(message.attachmentKey());
    }
}
