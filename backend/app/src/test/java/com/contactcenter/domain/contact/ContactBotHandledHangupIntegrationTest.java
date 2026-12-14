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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("completeIfHandledByBot - prawdziwa baza (BE-341)")
class ContactBotHandledHangupIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactRepository repository;

    private UUID tenantId;

    @BeforeAll
    static void startContext() {
        pool = PostgresTestDatabase.superuserPool(2);
        jdbc = new JdbcTemplate(pool);
        ctx = JpaTestContext.create(pool, new Class<?>[]{Contact.class}, new Class<?>[]{ContactRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", jdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
        repository = ctx.getBean(ContactRepository.class);
    }

    @AfterAll
    static void stopContext() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void createTenant() {
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-341 " + UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        jdbc.update("DELETE FROM contact_event WHERE tenant_id = ?", tenantId);
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, "Tenant BE-341 %");
    }

    /**
     * Outcomes of the VOICEBOT stages, oldest first; "-" is a stage without an outcome (session still running or
     * ended by nothing).
     */
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "COMPLETED_BY_BOT,            COMPLETED",
            "ESCALATED,                   IVR",
            "FALLBACK,                    IVR",
            "-,                           IVR",
            "COMPLETED_BY_BOT ESCALATED,  IVR",
            "ESCALATED COMPLETED_BY_BOT,  COMPLETED",
            "COMPLETED_BY_BOT FALLBACK,   IVR",
            "COMPLETED_BY_BOT -,          IVR",
    })
    void theLastBotSessionDecides(String outcomes, String expected) {
        UUID contact = insert("IVR");
        stage(contact, "IVR", null, 100);
        int age = 90;
        for (String outcome : outcomes.trim().split(" +")) {
            stage(contact, "VOICEBOT", "-".equals(outcome) ? null : outcome, age -= 10);
        }

        int updated = repository.completeIfHandledByBot(contact, tenantId, Instant.now());

        assertThat(updated).isEqualTo("COMPLETED".equals(expected) ? 1 : 0);
        assertThat(status(contact)).isEqualTo(expected);
    }

    @Test
    @DisplayName("IVR bez bota, kontakt po kolejce, stan inny niz IVR i obcy tenant zostaja bez zmian")
    void otherContactsAreLeftAlone() {
        UUID noBot = insert("IVR");
        stage(noBot, "IVR", null, 60);
        UUID reachedQueue = insert("IVR");
        stage(reachedQueue, "VOICEBOT", "COMPLETED_BY_BOT", 60);
        stage(reachedQueue, "QUEUE", null, 30);
        UUID queued = insert("QUEUED");
        stage(queued, "VOICEBOT", "COMPLETED_BY_BOT", 60);
        UUID abandoned = insert("ABANDONED");
        stage(abandoned, "VOICEBOT", "COMPLETED_BY_BOT", 60);
        UUID handled = insert("IVR");
        stage(handled, "VOICEBOT", "COMPLETED_BY_BOT", 60);
        UUID foreign = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-341 " + UUID.randomUUID());

        assertThat(repository.completeIfHandledByBot(noBot, tenantId, Instant.now())).isZero();
        assertThat(repository.completeIfHandledByBot(reachedQueue, tenantId, Instant.now())).isZero();
        assertThat(repository.completeIfHandledByBot(queued, tenantId, Instant.now())).isZero();
        assertThat(repository.completeIfHandledByBot(abandoned, tenantId, Instant.now())).isZero();
        assertThat(repository.completeIfHandledByBot(handled, foreign, Instant.now())).isZero();

        assertThat(status(noBot)).isEqualTo("IVR");
        assertThat(status(reachedQueue)).isEqualTo("IVR");
        assertThat(status(queued)).isEqualTo("QUEUED");
        assertThat(status(abandoned)).isEqualTo("ABANDONED");
        assertThat(status(handled)).isEqualTo("IVR");
    }

    @Test
    @DisplayName("zapis ustawia ended_at i przesuwa updated_at (CDC do hurtowni); powtorka nic nie zmienia")
    void writesOnceAndIsSeenByTheEtl() {
        UUID contact = insert("IVR");
        stage(contact, "VOICEBOT", "COMPLETED_BY_BOT", 60);
        Instant before = updatedAt(contact);

        assertThat(repository.completeIfHandledByBot(contact, tenantId, Instant.now())).isEqualTo(1);
        Instant written = updatedAt(contact);
        assertThat(repository.completeIfHandledByBot(contact, tenantId, Instant.now())).isZero();

        assertThat(written).isAfter(before);
        assertThat(updatedAt(contact)).isEqualTo(written);
        assertThat(jdbc.queryForObject("SELECT ended_at IS NOT NULL FROM contact WHERE contact_id = ?",
                Boolean.class, contact)).isTrue();
    }

    private UUID insert(String status) {
        TenantContext.setTenantId(tenantId);
        Instant now = Instant.now().minusSeconds(120);
        Contact contact = Contact.builder().contactId(UUID.randomUUID()).tenantId(tenantId).channel("PHONE")
                .direction("INBOUND").status(status).remoteAddress("+48100200300")
                .startedAt(now).createdAt(now).updatedAt(now).build();
        repository.insert(contact);
        TenantContext.clear();
        return contact.getContactId();
    }

    private void stage(UUID contactId, String stage, String outcome, int secondsAgo) {
        jdbc.update("INSERT INTO contact_event (event_id, contact_id, tenant_id, stage, started_at, metadata) "
                    + "VALUES (?, ?, ?, ?, ?, ?::jsonb)",
                UUID.randomUUID(), contactId, tenantId, stage,
                Timestamp.from(Instant.now().minusSeconds(secondsAgo)),
                outcome == null ? "{}" : "{\"outcome\":\"" + outcome + "\"}");
    }

    private static String status(UUID contactId) {
        return jdbc.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contactId);
    }

    private static Instant updatedAt(UUID contactId) {
        return jdbc.queryForObject("SELECT updated_at FROM contact WHERE contact_id = ?", Timestamp.class, contactId)
                .toInstant();
    }
}
