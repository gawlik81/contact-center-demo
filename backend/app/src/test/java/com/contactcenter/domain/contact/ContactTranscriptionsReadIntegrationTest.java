package com.contactcenter.domain.contact;

import com.contactcenter.api.contact.dto.ContactTranscriptionResponse;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Segment;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Source;
import com.contactcenter.domain.exception.TranscriptAccessDeniedException;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Constructor;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real service and repositories on PostgreSQL under a role subject to RLS. */
@DisplayName("Odczyt transkryptów kontaktu - prawdziwa baza pod RLS (BE-313)")
class ContactTranscriptionsReadIntegrationTest {

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;

    private ContactService service;
    private TransactionTemplate readOnly;
    private UUID tenant;
    private UUID contact;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String role = "be313_read";
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 2);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class},
                new Class<?>[]{ContactRepository.class, ContactTranscriptionRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() throws Exception {
        @SuppressWarnings("unchecked")
        Constructor<ContactServiceImpl> constructor =
                (Constructor<ContactServiceImpl>) ContactServiceImpl.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        List<Object> real = List.of(ctx.getBean(ContactRepository.class),
                ctx.getBean(ContactTranscriptionRepository.class));
        service = constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                .map(type -> real.stream().filter(type::isInstance).findFirst().orElseGet(() -> Mockito.mock(type)))
                .toArray());
        // The service here is not proxied, so the transaction of the @Transactional method is opened by the test.
        readOnly = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
        readOnly.setReadOnly(true);

        tenant = newTenant();
        contact = insertContact(tenant, null, null);
        TenantContext.setTenantId(tenant);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
    }

    private static UUID newTenant() {
        return PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-313 " + UUID.randomUUID());
    }

    private static UUID insertContact(UUID owner, UUID agent, UUID customer) {
        UUID id = UUID.randomUUID();
        Timestamp started = Timestamp.from(Instant.now().minus(10, ChronoUnit.MINUTES));
        superJdbc.update("""
                        INSERT INTO contact (contact_id, tenant_id, channel, direction, status, started_at,
                                             created_at, agent_id, customer_id)
                        VALUES (?, ?, 'PHONE', 'INBOUND', 'COMPLETED', ?, ?, ?, ?)
                        """,
                id, owner, started, started, agent, customer);
        return id;
    }

    private static UUID insertTranscript(UUID owner, UUID contactId, String content, int minutesAgo) {
        UUID id = UUID.randomUUID();
        superJdbc.update("""
                        INSERT INTO contact_transcription (transcription_id, contact_id, tenant_id, content,
                                                           language, created_at)
                        VALUES (?, ?, ?, ?, 'pl', ?)
                        """,
                id, contactId, owner, content,
                Timestamp.from(Instant.now().minus(minutesAgo, ChronoUnit.MINUTES)));
        return id;
    }

    private List<ContactTranscriptionResponse> read(UUID contactId, UUID tenantId, UUID userId, boolean isAgent) {
        return readOnly.execute(status -> service.getTranscriptions(contactId, tenantId, userId, isAgent));
    }

    private List<ContactTranscriptionResponse> readAsSupervisor() {
        return read(contact, tenant, UUID.randomUUID(), false);
    }

    @Test
    @DisplayName("bot i nagranie: oba, bot pierwszy; ponownie przetworzone nagranie tylko raz")
    void bothSourcesOldestFirstWithoutDuplicates() {
        UUID recording = insertTranscript(tenant, contact, "cała treść nagrania", 5);
        insertTranscript(tenant, contact, "cała treść nagrania", 1);
        UUID bot = insertTranscript(tenant, contact, "Bot: Dzień dobry\nKlient: Chcę", 10);

        List<ContactTranscriptionResponse> result = readAsSupervisor();

        assertThat(result).extracting(ContactTranscriptionResponse::transcriptionId).containsExactly(bot, recording);
        assertThat(result).extracting(ContactTranscriptionResponse::source)
                .containsExactly(Source.VOICEBOT, Source.RECORDING);
        assertThat(result.get(0).segments()).hasSize(2);
        assertThat(result.get(1).segments()).containsExactly(new Segment(null, "cała treść nagrania"));
    }

    @Test
    @DisplayName("ten sam created_at: kolejność po transcription_id")
    void tieBrokenById() {
        Timestamp at = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.SECONDS));
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("ffffffff-0000-0000-0000-000000000001");
        for (UUID id : List.of(second, first)) {
            superJdbc.update("INSERT INTO contact_transcription (transcription_id, contact_id, tenant_id, content, "
                            + "created_at) VALUES (?, ?, ?, ?, ?)",
                    id, contact, tenant, "treść " + id, at);
        }

        assertThat(readAsSupervisor()).extracting(ContactTranscriptionResponse::transcriptionId)
                .containsExactly(first, second);
    }

    @Test
    @DisplayName("obcy tenant: kontakt nie istnieje, repozytorium nie oddaje wierszy")
    void foreignTenant() {
        insertTranscript(tenant, contact, "Bot: tajne", 5);
        UUID other = newTenant();
        TenantContext.setTenantId(other);

        assertThatThrownBy(() -> read(contact, other, UUID.randomUUID(), false))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(ctx.getBean(ContactTranscriptionRepository.class).findAllByContactId(contact, other)).isEmpty();
    }

    @Test
    @DisplayName("wiersz innego tenanta z tym samym contact_id nie przecieka")
    void foreignRowWithSameContactId() {
        insertTranscript(newTenant(), contact, "Bot: cudzy wiersz", 5);

        assertThat(readAsSupervisor()).isEmpty();
    }

    @Test
    @DisplayName("AGENT: tylko własny kontakt; cudzy i bez agentId odrzucone (OD-1)")
    void agentAccess() {
        UUID agent = UUID.randomUUID();
        superJdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                        + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')",
                agent, tenant, agent + "@example.com", "x".repeat(60));
        UUID own = insertContact(tenant, agent, null);
        insertTranscript(tenant, own, "Bot: hej", 5);
        insertTranscript(tenant, contact, "Bot: bez agenta", 5);

        assertThat(read(own, tenant, agent, true)).hasSize(1);
        assertThatThrownBy(() -> read(own, tenant, UUID.randomUUID(), true))
                .isInstanceOf(TranscriptAccessDeniedException.class);
        assertThatThrownBy(() -> read(contact, tenant, agent, true))
                .isInstanceOf(TranscriptAccessDeniedException.class);
        assertThat(readAsSupervisor()).hasSize(1);
    }

    @Test
    @DisplayName("po purge retencji TRANSCRIPTS -> pusta lista")
    void afterPurge() {
        insertTranscript(tenant, contact, "Bot: stare", 5);

        ctx.getBean(ContactTranscriptionRepository.class).deleteBatchOlderThan(tenant, Instant.now(), 100);

        assertThat(readAsSupervisor()).isEmpty();
    }

    @Test
    @DisplayName("po anonymize_customer -> pusta lista")
    void afterAnonymisation() {
        UUID customer = UUID.randomUUID();
        superJdbc.update("INSERT INTO customer (customer_id, tenant_id, first_name) VALUES (?, ?, 'Jan')",
                customer, tenant);
        UUID ofCustomer = insertContact(tenant, null, customer);
        insertTranscript(tenant, ofCustomer, "Klient: nazywam się Jan", 5);

        superJdbc.queryForObject("SELECT anonymize_customer(?, ?)::text", String.class, customer, tenant);

        assertThat(read(ofCustomer, tenant, UUID.randomUUID(), false)).isEmpty();
    }
}
