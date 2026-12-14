package com.contactcenter.domain.contact;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("completeIfInIvr - prawdziwa baza (BE-312)")
class ContactCompleteIvrIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactRepository repository;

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

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, "Tenant BE-312 %");
    }

    @Test
    @DisplayName("konczy tylko kontakt w IVR; powtorka i kontakt w kolejce zostaja bez zmian")
    void completesOnlyIvrContact() {
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-312 " + UUID.randomUUID());
        TenantContext.setTenantId(tenantId);
        UUID inIvr = insert(tenantId, "IVR");
        UUID queued = insert(tenantId, "QUEUED");

        assertThat(repository.completeIfInIvr(inIvr, tenantId, Instant.now())).isEqualTo(1);
        assertThat(repository.completeIfInIvr(inIvr, tenantId, Instant.now())).isZero();
        assertThat(repository.completeIfInIvr(queued, tenantId, Instant.now())).isZero();

        assertThat(status(inIvr)).isEqualTo("COMPLETED");
        assertThat(status(queued)).isEqualTo("QUEUED");
        assertThat(jdbc.queryForObject("SELECT ended_at IS NOT NULL FROM contact WHERE contact_id = ?",
                Boolean.class, inIvr)).isTrue();
    }

    private static UUID insert(UUID tenantId, String status) {
        Instant now = Instant.now().minusSeconds(60);
        Contact contact = Contact.builder().contactId(UUID.randomUUID()).tenantId(tenantId).channel("PHONE")
                .direction("INBOUND").status(status).remoteAddress("+48100200300")
                .startedAt(now).createdAt(now).updatedAt(now).build();
        repository.insert(contact);
        return contact.getContactId();
    }

    private static String status(UUID contactId) {
        return jdbc.queryForObject("SELECT status FROM contact WHERE contact_id = ?", String.class, contactId);
    }
}
