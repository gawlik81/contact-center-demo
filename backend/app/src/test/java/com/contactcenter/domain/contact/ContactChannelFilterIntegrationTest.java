package com.contactcenter.domain.contact;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import tools.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-270/BE-201: the {@code channel} request filter on a real PostgreSQL under RLS. {@code SOCIAL} is a family match
 * ({@code LIKE 'SOCIAL%'}); concrete values (PHONE, EMAIL, SOCIAL_*) are exact. Covers the contacts list/count and the
 * agent report rows/count.
 */
@DisplayName("channel filter: SOCIAL family vs exact values - contacts and agent report, real database (BE-270)")
class ContactChannelFilterIntegrationTest {

    private static final String ROLE = "be270f_app_role";
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate superJdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactRepository repository;

    private UUID tenant;
    private UUID agent;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
        superJdbc = new JdbcTemplate(superPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(superJdbc, ROLE);
        appPool = PostgresTestDatabase.pool(ROLE, password, 2);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{Contact.class}, new Class<?>[]{ContactRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
        repository = ctx.getBean(ContactRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(superJdbc, "Tenant BE-270 filter " + UUID.randomUUID());
        agent = UUID.randomUUID();
        superJdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) "
                + "VALUES (?, ?, 'AGENT', ?, 'x')", agent, tenant, "be270f-" + agent + "@test.local");
        for (String ch : ContactChannels.PERSISTED_CHANNELS) {
            insertCompleted(ch);
        }
    }

    private void insertCompleted(String channel) {
        Timestamp t = Timestamp.from(NOW.minus(1, ChronoUnit.HOURS));
        superJdbc.update("""
                        INSERT INTO contact (contact_id, tenant_id, agent_id, channel, direction, status,
                                             queued_at, assigned_at, started_at, created_at, duration_seconds)
                        VALUES (?, ?, ?, ?, 'INBOUND', 'COMPLETED', ?, ?, ?, ?, 60)
                        """,
                UUID.randomUUID(), tenant, agent, channel, t, t, t, t);
    }

    private List<String> contactChannels(String filter) {
        return repository.findContacts(tenant, null, null, null, filter, null, null, null, null, null, null, null,
                0, 50).stream().map(Contact::getChannel).sorted().toList();
    }

    private List<String> reportChannels(String filter) {
        LocalDate today = LocalDate.now();
        return repository.findAgentReportRows(tenant, null, null, filter, today.minusDays(1), today.plusDays(1), 0, 50)
                .stream().map(r -> (String) r[7]).sorted().toList();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        superJdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenant);
        superJdbc.update("DELETE FROM app_user WHERE tenant_id = ?", tenant);
    }

    private static final List<String> SOCIAL_ALL = List.of("SOCIAL_FACEBOOK", "SOCIAL_INSTAGRAM", "SOCIAL_WHATSAPP");

    @Test
    @DisplayName("contacts: SOCIAL -> wszystkie SOCIAL_*, bez PHONE/EMAIL; count zgodny")
    void contactsSocialFamily() {
        assertThat(contactChannels("SOCIAL")).containsExactlyElementsOf(SOCIAL_ALL);
        assertThat(repository.countContacts(tenant, null, null, null, "SOCIAL", null, null, null, null, null, null,
                null)).isEqualTo(3L);
    }

    @Test
    @DisplayName("contacts: konkretne wartosci - dopasowanie dokladne")
    void contactsExactValues() {
        assertThat(contactChannels("SOCIAL_FACEBOOK")).containsExactly("SOCIAL_FACEBOOK");
        assertThat(contactChannels("EMAIL")).containsExactly("EMAIL");
        assertThat(contactChannels("PHONE")).containsExactly("PHONE");
        assertThat(contactChannels(null)).hasSize(5);
    }

    @Test
    @DisplayName("raport agentow: SOCIAL -> wszystkie SOCIAL_*, bez PHONE/EMAIL; count zgodny")
    void reportSocialFamily() {
        LocalDate today = LocalDate.now();
        assertThat(reportChannels("SOCIAL")).containsExactlyElementsOf(SOCIAL_ALL);
        assertThat(repository.countAgentReportRows(tenant, null, null, "SOCIAL", today.minusDays(1),
                today.plusDays(1))).isEqualTo(3L);
    }

    @Test
    @DisplayName("raport agentow: konkretne wartosci - dopasowanie dokladne")
    void reportExactValues() {
        assertThat(reportChannels("SOCIAL_WHATSAPP")).containsExactly("SOCIAL_WHATSAPP");
        assertThat(reportChannels("EMAIL")).containsExactly("EMAIL");
        assertThat(reportChannels("PHONE")).containsExactly("PHONE");
        assertThat(reportChannels(null)).hasSize(5);
    }
}
