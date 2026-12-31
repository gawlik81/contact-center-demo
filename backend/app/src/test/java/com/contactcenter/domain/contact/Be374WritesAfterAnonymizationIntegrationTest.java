package com.contactcenter.domain.contact;

import com.contactcenter.api.contact.dto.DispositionRequest;
import com.contactcenter.api.contact.dto.UpdateContactRequest;
import com.contactcenter.domain.campaign.CampaignService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.email.EmailMessageService;
import com.contactcenter.domain.exception.ContactAnonymizedException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.plugin.runtime.ExtensionPointPublisher;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.recording.RecordingService;
import com.contactcenter.domain.routing.ReleaseExclusionStore;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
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
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * BE-374 on a REAL PostgreSQL (Testcontainers + full Flyway chain): after {@code anonymize_customer} (BE-314 marker
 * {@code contact.anonymized_at}) the user-facing writes (PATCH with channel_metadata / remote_address, disposition with
 * notes) answer 409 {@code CONTACT_ANONYMIZED} and the system write (plugin notes) is skipped; none of them brings
 * personal data back. A contact that is not anonymised is written exactly as before. The real
 * {@code ContactServiceImpl} behind its {@code @Transactional} proxy, the real repository under a restricted (RLS)
 * role; the guard being atomic against a concurrent anonymisation is proved with a held anonymisation transaction.
 */
@DisplayName("BE-374: zapisy notatek / channel_metadata / pluginow po anonimizacji (real DB)")
class Be374WritesAfterAnonymizationIntegrationTest {

    private static final String TENANT_NAME = "Tenant BE-374 ";
    private static final String ROLE = "be374_app";

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactService contactService;
    private static ContactRepository repository;
    private static final SimpleMeterRegistry METERS = new SimpleMeterRegistry();
    private static ExecutorService executor;

    private UUID tenant;
    private UUID customer;
    private UUID agent;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(6);
        jdbc = new JdbcTemplate(superPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, ROLE);
        appPool = PostgresTestDatabase.pool(ROLE, password, 4);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class}, new Class<?>[]{ContactRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                    c.getBeanFactory().registerSingleton("userService", mock(UserService.class));
                    c.getBeanFactory().registerSingleton("extensionPointPublisher", mock(ExtensionPointPublisher.class));
                    c.getBeanFactory().registerSingleton("meterRegistry", METERS);
                    c.registerBean(ContactServiceImpl.class, () -> new ContactServiceImpl(
                            c.getBean(ContactRepository.class), null, null, mock(RecordingService.class),
                            mock(EmailMessageService.class), mock(QueueService.class), mock(CustomerService.class),
                            mock(CampaignService.class), mock(CustomDispositionService.class),
                            mock(ContactEventService.class), mock(TelephonyAdapter.class),
                            mock(TelephonyEventPublisher.class), JsonMappers.legacy(), mock(RabbitTemplate.class),
                            mock(ReleaseExclusionStore.class),
                            c.getBeanProvider(io.micrometer.core.instrument.MeterRegistry.class), null, null));
                });
        contactService = ctx.getBean(ContactService.class);
        repository = ctx.getBean(ContactRepository.class);
        executor = Executors.newCachedThreadPool();
    }

    @AfterAll
    static void stop() {
        executor.shutdownNow();
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Jan', 'BE374', ?::jsonb, '[]'::jsonb, 'MANUAL')",
                customer, tenant, "[\"+48501374" + (int) (Math.random() * 900 + 100) + "\"]");
        agent = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) "
                + "VALUES (?, ?, 'AGENT', ?, 'x')", agent, tenant, "be374-" + agent + "@test.local");
        TenantContext.setTenantId(tenant);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, TENANT_NAME + "%");
        jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?", tenant);
    }

    // ------------------------------------------------------------------------------------------------------------
    // User-facing API: 409 CONTACT_ANONYMIZED
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("PATCH z channel_metadata po anonimizacji: ContactAnonymizedException (409 CONTACT_ANONYMIZED), nic nie wraca")
    void patchChannelMetadataAfterAnonymization() {
        UUID contact = insertContact("COMPLETED");
        anonymize();
        String before = metadata(contact);

        assertThatThrownBy(() -> contactService.updateContact(contact,
                new UpdateContactRequest(null, null, null, null, null, Map.of("customerName", "Jan Kowalski")),
                tenant, UUID.randomUUID(), false))
                .isInstanceOf(ContactAnonymizedException.class)
                .hasMessageNotContaining("Kowalski")
                .extracting(e -> ((ContactAnonymizedException) e).getErrorCode())
                .isEqualTo("CONTACT_ANONYMIZED");

        assertThat(metadata(contact)).isEqualTo(before).doesNotContain("Kowalski");
    }

    @Test
    @DisplayName("PATCH z remote_address po anonimizacji: 409 CONTACT_ANONYMIZED, adres nie wraca")
    void patchRemoteAddressAfterAnonymization() {
        UUID contact = insertContact("COMPLETED");
        anonymize();
        String before = remoteAddress(contact);

        assertThatThrownBy(() -> contactService.updateContact(contact,
                new UpdateContactRequest(null, null, null, null, "+48600700800", null),
                tenant, UUID.randomUUID(), false))
                .isInstanceOf(ContactAnonymizedException.class);

        assertThat(remoteAddress(contact)).isEqualTo(before).isNotEqualTo("+48600700800");
    }

    @Test
    @DisplayName("PATCH samego statusu po anonimizacji: dozwolony (to nie dane osobowe), zamkniecie rozmowy nie psuje sie")
    void patchStatusOnlyStillAllowed() {
        UUID contact = insertContact("ACTIVE");
        anonymize();

        contactService.updateContact(contact,
                new UpdateContactRequest(null, "COMPLETED", null, Instant.now(), null, null),
                tenant, UUID.randomUUID(), false);

        assertThat(status(contact)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("disposition z notatka po anonimizacji: 409 CONTACT_ANONYMIZED, notatka nie wraca")
    void dispositionWithNotesAfterAnonymization() {
        UUID contact = insertContact("COMPLETED");
        anonymize();

        assertThatThrownBy(() -> contactService.setDisposition(contact,
                new DispositionRequest("SALE", "klient poprosil o telefon 600700800"), tenant, UUID.randomUUID(), false))
                .isInstanceOf(ContactAnonymizedException.class);

        assertThat(notes(contact)).isNull();
        assertThat(dispositionCode(contact)).isNull();
    }

    @Test
    @DisplayName("disposition bez notatki po anonimizacji: dozwolona (brak tekstu wolnego)")
    void dispositionWithoutNotesStillAllowed() {
        UUID contact = insertContact("COMPLETED");
        anonymize();

        contactService.setDisposition(contact, new DispositionRequest("SALE", null), tenant, UUID.randomUUID(), false);

        assertThat(dispositionCode(contact)).isEqualTo("SALE");
    }

    @Test
    @DisplayName("disposition z pusta i biala notatka po anonimizacji: zapisana, bez 409 (frontend zawsze wysyla notes)")
    void dispositionWithBlankNotesAfterAnonymizationAllowed() {
        for (String blank : new String[]{"", "   "}) {
            // anonymize_customer removes the customer: every round needs a fresh data subject
            customer = UUID.randomUUID();
            jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                    + "VALUES (?, ?, 'Jan', 'BE374', '[]'::jsonb, '[]'::jsonb, 'MANUAL')", customer, tenant);
            UUID contact = insertContact("COMPLETED");
            anonymize();

            contactService.setDisposition(contact, new DispositionRequest("SALE", blank), tenant, UUID.randomUUID(),
                    false);

            assertThat(dispositionCode(contact)).as("notes='%s'", blank).isEqualTo("SALE");
        }
    }

    @Test
    @DisplayName("regresja: disposition z pusta notatka na kontakcie niezanonimizowanym zapisuje notatke jak dotad")
    void dispositionWithBlankNotesNotAnonymizedWritesNotes() {
        UUID contact = insertContact("COMPLETED");

        contactService.setDisposition(contact, new DispositionRequest("SALE", ""), tenant, UUID.randomUUID(), false);

        assertThat(dispositionCode(contact)).isEqualTo("SALE");
        assertThat(notes(contact)).isEmpty();
    }

    @Test
    @DisplayName("PATCH mieszany (status + remoteAddress) po anonimizacji: 409, nic nie zmienione, status tez")
    void mixedPatchAfterAnonymizationChangesNothing() {
        UUID contact = insertContact("ACTIVE");
        anonymize();
        String addressBefore = remoteAddress(contact);

        assertThatThrownBy(() -> contactService.updateContact(contact,
                new UpdateContactRequest(null, "COMPLETED", null, Instant.now(), "+48600700800", null),
                tenant, UUID.randomUUID(), false))
                .isInstanceOf(ContactAnonymizedException.class);

        assertThat(status(contact)).isEqualTo("ACTIVE");
        assertThat(remoteAddress(contact)).isEqualTo(addressBefore);
    }

    @Test
    @DisplayName("updateNotes dla kontaktu innego tenanta: ResourceNotFoundException (RLS), notatka nie zapisana")
    void updateNotesCrossTenantNotFound() {
        UUID contact = insertContact("COMPLETED");
        UUID otherTenant = PostgresTestDatabase.insertTenant(jdbc, TENANT_NAME + UUID.randomUUID());
        TenantContext.setTenantId(otherTenant);
        try {
            assertThatThrownBy(() -> contactService.updateNotes(contact, otherTenant, "x"))
                    .isInstanceOf(ResourceNotFoundException.class);
        } finally {
            TenantContext.setTenantId(tenant);
        }
        assertThat(notes(contact)).isNull();
    }

    @Test
    @DisplayName("conference_sid po anonimizacji (nawet z przywrocona sip_call_id): pominiety, licznik, kontakt bez zmian")
    void conferenceSidAfterAnonymizationSkipped() {
        UUID contact = insertContact("COMPLETED");
        anonymize();
        // The marker, not the metadata shape, must protect the contact: put the CallSid back.
        jdbc.update("UPDATE contact SET channel_metadata = '{\"sip_call_id\":\"CA374\"}'::jsonb WHERE contact_id = ?",
                contact);
        var counter = METERS.counter("gdpr.skipped.writes", "source", "contact.conference_sid");
        double before = counter.count();

        contactService.updateConferenceSidInMetadata("CA374", "CF374", tenant);

        assertThat(metadata(contact)).doesNotContain("conference_sid");
        assertThat(counter.count()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("regresja: conference_sid dla kontaktu niezanonimizowanego jest zapisywany")
    void conferenceSidNotAnonymizedWritten() {
        UUID contact = insertContact("ACTIVE");

        contactService.updateConferenceSidInMetadata("CA374", "CF374", tenant);

        assertThat(metadata(contact)).contains("conference_sid").contains("CF374");
    }

    // ------------------------------------------------------------------------------------------------------------
    // System path: plugin notes - skipped
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("zapis notatki z pluginu po anonimizacji: pominiety (false), licznik gdpr.skipped.writes, notatka nie wraca")
    void pluginNotesAfterAnonymizationSkipped() {
        UUID contact = insertContact("COMPLETED");
        anonymize();
        double before = skippedCount();

        boolean written = contactService.updateNotes(contact, tenant, "[Plugin: crm] numer 600700800");

        assertThat(written).isFalse();
        assertThat(notes(contact)).isNull();
        assertThat(skippedCount()).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("zapis notatki z pluginu do nieistniejacego kontaktu: nadal ResourceNotFoundException (nie mylony z anonimizacja)")
    void pluginNotesMissingContactStillNotFound() {
        assertThatThrownBy(() -> contactService.updateNotes(UUID.randomUUID(), tenant, "x"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Regression: a contact that is not anonymised is written as before
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("regresja: kontakt niezanonimizowany - PATCH channel_metadata + remote_address, disposition z notatka i notatka pluginu dzialaja")
    void notAnonymizedContactIsWrittenAsBefore() {
        UUID contact = insertContact("COMPLETED");

        contactService.updateContact(contact,
                new UpdateContactRequest(null, null, null, null, "+48600700800", Map.of("customerName", "Jan")),
                tenant, UUID.randomUUID(), false);
        assertThat(remoteAddress(contact)).isEqualTo("+48600700800");
        assertThat(metadata(contact)).contains("customerName");

        contactService.setDisposition(contact, new DispositionRequest("SALE", "notatka agenta"), tenant,
                UUID.randomUUID(), false);
        assertThat(notes(contact)).isEqualTo("notatka agenta");
        assertThat(dispositionCode(contact)).isEqualTo("SALE");

        double before = skippedCount();
        assertThat(contactService.updateNotes(contact, tenant, "notatka pluginu")).isTrue();
        assertThat(notes(contact)).isEqualTo("notatka pluginu");
        assertThat(skippedCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("regresja: kontakt innego klienta tego samego tenanta nie jest blokowany anonimizacja")
    void otherCustomersContactNotBlocked() {
        UUID anonymized = insertContact("COMPLETED");
        anonymize();
        UUID other = UUID.randomUUID();
        UUID otherCustomer = UUID.randomUUID();
        jdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name, last_name, phone, email, source) "
                + "VALUES (?, ?, 'Ewa', 'BE374', '[]'::jsonb, '[]'::jsonb, 'MANUAL')", otherCustomer, tenant);
        insertContact(other, otherCustomer, "COMPLETED");

        assertThat(contactService.updateNotes(other, tenant, "ok")).isTrue();
        assertThat(contactService.updateNotes(anonymized, tenant, "nie")).isFalse();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Atomicity against a concurrent anonymisation (row lock, not check-then-act)
    // ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("PATCH czeka na trwajaca anonimizacje (blokada wiersza) i po jej commicie jest odrzucony - bez wyscigu check-then-act")
    void patchWaitsForAnonymizationInFlight() throws Exception {
        UUID contact = insertContact("COMPLETED");

        try (Connection c = superPool.getConnection()) {
            c.setAutoCommit(false);
            int holderPid = backendPid(c);
            try (var st = c.prepareStatement("SELECT anonymize_customer(?::uuid, ?::uuid, NULL, FALSE)::text")) {
                st.setString(1, customer.toString());
                st.setString(2, tenant.toString());
                st.execute();
            }
            Future<Object> patch = executor.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    return contactService.updateContact(contact,
                            new UpdateContactRequest(null, null, null, null, null, Map.of("customerName", "Jan")),
                            tenant, UUID.randomUUID(), false);
                } finally {
                    TenantContext.clear();
                }
            });
            awaitBlockedBy(holderPid);
            assertThat(patch.isDone()).as("the PATCH waits for the anonymisation").isFalse();
            c.commit();

            assertThatThrownBy(() -> patch.get(15, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(ContactAnonymizedException.class);
        }
        assertThat(metadata(contact)).doesNotContain("customerName");
    }

    @Test
    @DisplayName("zapis notatki pluginu czeka na trwajaca anonimizacje i po jej commicie jest pominiety")
    void pluginNotesWaitForAnonymizationInFlight() throws Exception {
        UUID contact = insertContact("COMPLETED");

        try (Connection c = superPool.getConnection()) {
            c.setAutoCommit(false);
            int holderPid = backendPid(c);
            try (var st = c.prepareStatement("SELECT anonymize_customer(?::uuid, ?::uuid, NULL, FALSE)::text")) {
                st.setString(1, customer.toString());
                st.setString(2, tenant.toString());
                st.execute();
            }
            Future<Boolean> write = executor.submit(() -> {
                TenantContext.setTenantId(tenant);
                try {
                    return contactService.updateNotes(contact, tenant, "tajne");
                } finally {
                    TenantContext.clear();
                }
            });
            awaitBlockedBy(holderPid);
            assertThat(write.isDone()).isFalse();
            c.commit();

            assertThat(write.get(15, TimeUnit.SECONDS)).isFalse();
        }
        assertThat(notes(contact)).isNull();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------------------------

    private UUID insertContact(String status) {
        UUID id = UUID.randomUUID();
        insertContact(id, customer, status);
        return id;
    }

    private void insertContact(UUID id, UUID forCustomer, String status) {
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, "
                + "remote_address, channel_metadata, started_at) "
                + "VALUES (?, ?, ?, 'PHONE', 'INBOUND', ?, '+48500000000', '{\"sip_call_id\":\"CA374\"}'::jsonb, now())",
                id, tenant, forCustomer, status);
    }

    private void anonymize() {
        jdbc.queryForObject("SELECT anonymize_customer(?, ?, NULL, FALSE)::text", String.class, customer, tenant);
    }

    private static int backendPid(Connection c) throws Exception {
        try (var st = c.prepareStatement("SELECT pg_backend_pid()"); var rs = st.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    /** Polls until a backend is blocked by the given (anonymiser) backend: this test's own writer, nobody else's. */
    private static void awaitBlockedBy(int holderPid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity "
                    + "WHERE datname = current_database() AND ? = ANY (pg_blocking_pids(pid))",
                    Integer.class, holderPid);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no backend became blocked by the anonymiser (pid " + holderPid + ")");
    }

    private double skippedCount() {
        var counter = METERS.find("gdpr.skipped.writes").tag("source", "contact.notes").counter();
        return counter == null ? 0 : counter.count();
    }

    private String metadata(UUID contact) {
        return jdbc.queryForObject("SELECT channel_metadata::text FROM contact WHERE contact_id = ?", String.class,
                contact);
    }

    private String remoteAddress(UUID contact) {
        return jdbc.queryForObject("SELECT remote_address FROM contact WHERE contact_id = ?", String.class, contact);
    }

    private String notes(UUID contact) {
        return jdbc.queryForObject("SELECT notes FROM contact WHERE contact_id = ?", String.class, contact);
    }

    private String status(UUID contact) {
        return jdbc.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contact);
    }

    private String dispositionCode(UUID contact) {
        return jdbc.queryForObject("SELECT disposition_code FROM contact WHERE contact_id = ?", String.class,
                contact);
    }
}
