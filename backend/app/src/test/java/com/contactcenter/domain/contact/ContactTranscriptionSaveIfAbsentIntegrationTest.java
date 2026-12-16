package com.contactcenter.domain.contact;

import com.contactcenter.domain.exception.CrossTenantAccessException;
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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Idempotentny zapis transkryptu - prawdziwa baza pod RLS (BE-307)")
class ContactTranscriptionSaveIfAbsentIntegrationTest {

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactTranscriptionRepository repository;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String role = "be307_transcription";
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, role);
        appPool = PostgresTestDatabase.pool(role, password, 4);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{ContactEvent.class},
                new Class<?>[]{ContactTranscriptionRepository.class},
                c -> c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc));
        repository = ctx.getBean(ContactTranscriptionRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        superJdbc.update("DELETE FROM contact_transcription WHERE tenant_id IN "
                + "(SELECT tenant_id FROM tenant WHERE name LIKE 'Tenant BE-307 %')");
        PostgresTestDatabase.purgeContactsOfTenantsNamed(superJdbc, "Tenant BE-307 %");
    }

    /** BE-314: the transcript is written only for an existing, not anonymised contact. */
    private static UUID insertContact(UUID tenant) {
        UUID id = UUID.randomUUID();
        superJdbc.update("INSERT INTO contact (contact_id, tenant_id, channel, direction, status, started_at) "
                + "VALUES (?, ?, 'PHONE', 'INBOUND', 'COMPLETED', now())", id, tenant);
        return id;
    }

    private static int rows(UUID contact) {
        return superJdbc.queryForObject("SELECT count(*) FROM contact_transcription WHERE contact_id = ?",
                Integer.class, contact);
    }

    @Test
    @DisplayName("ponowna dostawa nie tworzy duplikatu i nie przeslania pozniejszej transkrypcji nagrania")
    void redelivery() {
        UUID tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-307 " + UUID.randomUUID());
        UUID contact = insertContact(tenant);
        Instant started = Instant.now().minus(10, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MICROS);
        TenantContext.setTenantId(tenant);
        repository.save(contact, tenant, "nagranie konsultanta", "pl");

        assertThat(repository.saveIfAbsent(contact, tenant, "Bot: czesc", "pl", started)).isTrue();
        assertThat(repository.saveIfAbsent(contact, tenant, "Bot: czesc", "pl", started)).isFalse();

        assertThat(rows(contact)).isEqualTo(2);
        assertThat(repository.findContentByContactId(contact, tenant)).contains("nagranie konsultanta");
    }

    @Test
    @DisplayName("kontekst innego tenanta: odmowa i brak wiersza")
    void foreignTenantContext() {
        UUID tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-307 " + UUID.randomUUID());
        UUID other = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-307 " + UUID.randomUUID());
        UUID contact = UUID.randomUUID();
        TenantContext.setTenantId(other);

        assertThatThrownBy(() -> repository.saveIfAbsent(contact, tenant, "Bot: czesc", "pl", Instant.now()))
                .isInstanceOf(CrossTenantAccessException.class);

        assertThat(rows(contact)).isZero();
    }

    @Test
    @DisplayName("rownolegle dostawy: dokladnie jeden wiersz")
    void concurrent() throws Exception {
        UUID tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-307 " + UUID.randomUUID());
        UUID contact = insertContact(tenant);
        Instant started = Instant.now().truncatedTo(ChronoUnit.MICROS);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Boolean>> deliveries = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                deliveries.add(() -> {
                    TenantContext.setTenantId(tenant);
                    try {
                        return repository.saveIfAbsent(contact, tenant, "Bot: czesc", "pl", started);
                    } finally {
                        TenantContext.clear();
                    }
                });
            }
            int inserted = 0;
            for (Future<Boolean> result : executor.invokeAll(deliveries)) {
                inserted += result.get() ? 1 : 0;
            }
            assertThat(inserted).isEqualTo(1);
            assertThat(rows(contact)).isEqualTo(1);
        } finally {
            executor.shutdown();
        }
    }
}
