package com.contactcenter.domain.user;

import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.SharedEntityManagerCreator;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-407 on a REAL PostgreSQL: {@code findActiveTenantsByUserEmail} returns the same set of organizations as before
 * (the flag is only an extra column, never a filter) and carries {@code tenant.mobile_app_enabled} per row.
 */
@DisplayName("findActiveTenantsByUserEmail - mobile_app_enabled per organizacja (BE-407)")
class TenantsByEmailMobileFlagIntegrationTest {

    private static final String PREFIX = "T BE-407 ";

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static AppUserRepository users;

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
        ctx = JpaTestContext.create(pool, new Class<?>[]{AppUser.class}, new Class<?>[]{NoOpConfig.class},
                c -> {
                    EntityManagerFactory emf = c.getBeanFactory().getBean(EntityManagerFactory.class);
                    users = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf))
                            .getRepository(AppUserRepository.class);
                });
    }

    @AfterAll
    static void stop() {
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, PREFIX + "%");
        JpaTestContext.close(ctx);
        pool.close();
    }

    private UUID tenant(String suffix, boolean mobile, String status) {
        UUID id = PostgresTestDatabase.insertTenant(jdbc, PREFIX + suffix);
        jdbc.update("UPDATE tenant SET mobile_app_enabled = ?, status = ? WHERE tenant_id = ?", mobile, status, id);
        return id;
    }

    private void user(UUID tenantId, String email, boolean active, boolean deleted) {
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, is_active, is_deleted) "
                        + "VALUES (?, ?, 'AGENT', ?, ?, ?, ?)",
                UUID.randomUUID(), tenantId, email, "h".repeat(60), active, deleted);
    }

    @Test
    @DisplayName("flaga on/off per organizacja; ten sam zestaw organizacji niezaleznie od flagi")
    void flagPerOrganizationSameSet() {
        String email = "be407-" + UUID.randomUUID() + "@example.test";
        UUID on = tenant("on " + UUID.randomUUID(), true, "ACTIVE");
        UUID off = tenant("off " + UUID.randomUUID(), false, "ACTIVE");
        user(on, email, true, false);
        user(off, email.toUpperCase(), true, false);

        List<Object[]> rows = users.findActiveTenantsByUserEmail(email);

        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(r -> UUID.fromString(r[0].toString())).containsExactlyInAnyOrder(on, off);
        for (Object[] r : rows) {
            boolean expected = UUID.fromString(r[0].toString()).equals(on);
            assertThat(r[2]).isEqualTo(expected);
        }

        // flipping the flag changes only the column, never the set of organizations
        jdbc.update("UPDATE tenant SET mobile_app_enabled = NOT mobile_app_enabled WHERE tenant_id IN (?, ?)", on, off);
        List<Object[]> flipped = users.findActiveTenantsByUserEmail(email);
        assertThat(flipped).extracting(r -> UUID.fromString(r[0].toString())).containsExactlyInAnyOrder(on, off);
        for (Object[] r : flipped) {
            assertThat(r[2]).isEqualTo(UUID.fromString(r[0].toString()).equals(off));
        }
    }

    @Test
    @DisplayName("nieaktywny tenant, nieaktywny/usuniety uzytkownik i nieznany e-mail: bez zmian (pusto)")
    void filtersUnchanged() {
        String email = "be407-" + UUID.randomUUID() + "@example.test";
        UUID suspended = tenant("susp " + UUID.randomUUID(), true, "SUSPENDED");
        UUID active = tenant("act " + UUID.randomUUID(), true, "ACTIVE");
        user(suspended, email, true, false);
        user(active, email, false, false);
        user(active, email + ".x", true, true);

        assertThat(users.findActiveTenantsByUserEmail(email)).isEmpty();
        assertThat(users.findActiveTenantsByUserEmail(email + ".x")).isEmpty();
        assertThat(users.findActiveTenantsByUserEmail("be407-nobody-" + UUID.randomUUID() + "@example.test"))
                .isEmpty();
    }
}
