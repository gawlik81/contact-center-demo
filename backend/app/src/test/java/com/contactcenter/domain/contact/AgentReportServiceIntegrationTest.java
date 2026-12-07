package com.contactcenter.domain.contact;

import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.reports.dto.AgentReportParams;
import com.contactcenter.api.reports.dto.AgentReportRow;
import com.contactcenter.domain.reporting.ReportsService;
import tools.jackson.databind.ObjectMapper;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Agent report end to end on a REAL Hibernate + PostgreSQL (RLS enforced): {@code ContactRepository} native
 * aggregation -> {@link ReportsServiceImpl#getAgentReport} row mapping and CSV export.
 *
 * <p>Regression guard for the Hibernate 7 upgrade: native queries now return {@code java.time.LocalDate} for
 * {@code DATE} columns (Hibernate 6: {@code java.sql.Date}), so the former hard cast
 * {@code (java.sql.Date) row[2]} in {@code mapRowToDto} threw {@code ClassCastException} on the Reports page.
 * The unit test of the service feeds hand-made {@code java.sql.Date} values, so it could not catch it.
 */
@DisplayName("ReportsServiceImpl - raport agentow na prawdziwym Hibernate + Postgres (mapowanie kolumny DATE)")
class AgentReportServiceIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static ReportsService service;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("reports_it_role", new Class<?>[]{ContactRepository.class},
                "contact", "app_user");
        seed = fx.seed();
        ContactRepository repository = fx.bean(ContactRepository.class);

        // Only the two report methods are needed; they delegate 1:1 to the real repository.
        ContactService contactService = mock(ContactService.class);
        when(contactService.findAgentReportRows(any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenAnswer(inv -> repository.findAgentReportRows(inv.getArgument(0), inv.getArgument(1),
                        inv.getArgument(2), inv.getArgument(3), inv.getArgument(4), inv.getArgument(5),
                        inv.getArgument(6), inv.getArgument(7)));
        when(contactService.countAgentReportRows(any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> repository.countAgentReportRows(inv.getArgument(0), inv.getArgument(1),
                        inv.getArgument(2), inv.getArgument(3), inv.getArgument(4), inv.getArgument(5)));

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn(null); // always a cache miss -> always hits the database

        service = newReportsService(contactService, redis);
    }

    /**
     * {@code ReportsServiceImpl} is package-private in {@code domain.reporting} while {@code ContactRepository} is
     * package-private in {@code domain.contact}; the test needs both real, so the service is built reflectively
     * (the same constructor Spring uses).
     */
    private static ReportsService newReportsService(ContactService contactService, StringRedisTemplate redis) {
        try {
            Class<?> type = Class.forName("com.contactcenter.domain.reporting.ReportsServiceImpl");
            var ctor = type.getDeclaredConstructor(ContactService.class, StringRedisTemplate.class,
                    ObjectMapper.class);
            ctor.setAccessible(true);
            return (ReportsService) ctor.newInstance(contactService, redis, JsonMappers.legacy());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot build ReportsServiceImpl", e);
        }
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private UUID insertAgent(UUID tenant, String first, String last) {
        UUID agent = UUID.randomUUID();
        seed.update("INSERT INTO app_user (user_id, tenant_id, role, email, first_name, last_name, password_hash) "
                + "VALUES (?, ?, 'AGENT', ?, ?, ?, 'x')", agent, tenant, "rep-" + agent + "@test.local", first, last);
        return agent;
    }

    /** Midday UTC of the given day, so DATE(started_at) is the same day in any session time zone within +-11h. */
    private static Instant noon(LocalDate day) {
        return day.atTime(12, 0).toInstant(ZoneOffset.UTC);
    }

    private void insertCompleted(UUID tenant, UUID agent, String channel, LocalDate day, int durationSeconds,
                                 int waitSeconds, String disposition) {
        Instant started = noon(day);
        Instant queued = started.minusSeconds(waitSeconds);
        seed.update("""
                        INSERT INTO contact (contact_id, tenant_id, agent_id, channel, direction, status,
                                             queued_at, assigned_at, started_at, created_at, duration_seconds,
                                             disposition_code)
                        VALUES (?, ?, ?, ?, 'INBOUND', 'COMPLETED', ?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID(), tenant, agent, channel, Timestamp.from(queued), Timestamp.from(started),
                Timestamp.from(started), Timestamp.from(started), durationSeconds, disposition);
    }

    @Test
    @DisplayName("getAgentReport: wiersze z kilku dni/agentow/kanalow mapuja sie bez ClassCastException (DATE -> LocalDate)")
    void agentReportMapsDateColumn() {
        UUID tenant = fx.newTenant("Reports IT");
        UUID anna = insertAgent(tenant, "Anna", "Nowak");
        UUID jan = insertAgent(tenant, "Jan", "Kowalski");
        LocalDate day1 = LocalDate.now().minusDays(3);
        LocalDate day2 = LocalDate.now().minusDays(2);

        insertCompleted(tenant, anna, "PHONE", day1, 100, 10, "RESOLVED");
        insertCompleted(tenant, anna, "PHONE", day1, 200, 20, "CALLBACK");
        insertCompleted(tenant, anna, "PHONE", day2, 50, 5, "RESOLVED");
        insertCompleted(tenant, jan, "EMAIL", day2, 300, 30, "RESOLVED");

        AgentReportParams params = new AgentReportParams(LocalDate.now().minusDays(7), LocalDate.now(),
                null, null, null, 0, 50);
        PagedResponse<AgentReportRow> report = service.getAgentReport(params, tenant);

        assertThat(report.totalElements()).isEqualTo(3);
        assertThat(report.content()).hasSize(3);
        // ORDER BY report_date DESC, contacts_count DESC -> day2 rows first
        assertThat(report.content()).extracting(AgentReportRow::date)
                .containsExactly(day2, day2, day1);

        AgentReportRow annaDay1 = report.content().stream()
                .filter(r -> r.agentId().equals(anna) && r.date().equals(day1)).findFirst().orElseThrow();
        assertThat(annaDay1.agentName()).isEqualTo("Anna Nowak");
        assertThat(annaDay1.channel()).isEqualTo("PHONE");
        assertThat(annaDay1.contactsCount()).isEqualTo(2);
        assertThat(annaDay1.avgHandleTimeSeconds()).isEqualTo(150.0);
        assertThat(annaDay1.avgWaitTimeSeconds()).isEqualTo(15.0);
        assertThat(annaDay1.firstContactResolution()).isEqualTo(0.5);

        AgentReportRow janDay2 = report.content().stream()
                .filter(r -> r.agentId().equals(jan)).findFirst().orElseThrow();
        assertThat(janDay2.date()).isEqualTo(day2);
        assertThat(janDay2.channel()).isEqualTo("EMAIL");
        assertThat(janDay2.contactsCount()).isEqualTo(1);
        assertThat(janDay2.avgHandleTimeSeconds()).isEqualTo(300.0);
    }

    @Test
    @DisplayName("getAgentReport: filtr agenta i kanalu oraz izolacja tenanta")
    void agentReportFiltersAndTenantIsolation() {
        UUID tenant = fx.newTenant("Reports IT filter");
        UUID otherTenant = fx.newTenant("Reports IT other");
        UUID anna = insertAgent(tenant, "Anna", "Nowak");
        UUID stranger = insertAgent(otherTenant, "Obcy", "Agent");
        LocalDate day = LocalDate.now().minusDays(1);

        insertCompleted(tenant, anna, "PHONE", day, 60, 6, "RESOLVED");
        insertCompleted(tenant, anna, "EMAIL", day, 90, 9, "RESOLVED");
        insertCompleted(otherTenant, stranger, "PHONE", day, 10, 1, "RESOLVED");

        AgentReportParams byChannel = new AgentReportParams(day, day, anna, null, "EMAIL", 0, 10);
        PagedResponse<AgentReportRow> report = service.getAgentReport(byChannel, tenant);

        assertThat(report.totalElements()).isEqualTo(1);
        assertThat(report.content()).singleElement().satisfies(row -> {
            assertThat(row.agentId()).isEqualTo(anna);
            assertThat(row.date()).isEqualTo(day);
            assertThat(row.channel()).isEqualTo("EMAIL");
        });

        AgentReportParams all = new AgentReportParams(day, day, null, null, null, 0, 10);
        assertThat(service.getAgentReport(all, tenant).content())
                .extracting(AgentReportRow::agentId).containsOnly(anna);
    }

    @Test
    @DisplayName("exportAgentReportCsv: eksport tej samej sciezki mapowania zawiera date w formacie ISO")
    void csvExportContainsIsoDate() {
        UUID tenant = fx.newTenant("Reports IT csv");
        UUID anna = insertAgent(tenant, "Anna", "Nowak");
        LocalDate day = LocalDate.now().minusDays(2);
        insertCompleted(tenant, anna, "PHONE", day, 120, 12, "RESOLVED");

        AgentReportParams params = new AgentReportParams(day, day, null, null, null, 0, 10);
        String csv = new String(service.exportAgentReportCsv(params, tenant), StandardCharsets.UTF_8);

        List<String> lines = csv.lines().toList();
        assertThat(lines).hasSize(2);
        assertThat(lines.get(1)).contains(anna.toString()).contains(day.toString()).contains("PHONE");
    }
}
