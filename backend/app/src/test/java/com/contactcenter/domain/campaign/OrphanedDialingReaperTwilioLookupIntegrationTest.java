package com.contactcenter.domain.campaign;

import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyAdapter.CallLookup;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-232: the "no contact" branch of the orphaned-DIALING reaper consults the telephony provider (stub of Twilio) on
 * a real PostgreSQL. Whatever the lookup says, the record is NEVER PENDING.
 */
@DisplayName("OrphanedDialingReaper + lookup w Twilio (BE-232)")
class OrphanedDialingReaperTwilioLookupIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final TelephonyAdapter adapter = mock(TelephonyAdapter.class);
    private UUID tenantId;
    private UUID campaignId;
    private OrphanedDialingReaper reaper;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
    }

    @AfterAll
    static void stop() {
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "BE-232 reaper " + UUID.randomUUID());
        campaignId = UUID.randomUUID();
        // retry delay 1 min: distinguishes the plain delay (1) from the "may have been placed" floor (5)
        jdbc.update("INSERT INTO campaign (campaign_id, tenant_id, name, retry_delay_minutes) VALUES (?, ?, ?, 1)",
                campaignId, tenantId, "BE-232 " + campaignId);
        reaper = newReaper(adapter, 20);
    }

    private OrphanedDialingReaper newReaper(TelephonyAdapter telephony, int maxPerPass) {
        return new OrphanedDialingReaper(mock(TenantService.class), jdbc, new DataSourceTransactionManager(pool),
                new LockSkipMetrics(meters), 10, telephony, maxPerPass, 60);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM campaign_contact WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM campaign WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM app_user WHERE tenant_id = ?", tenantId);
    }

    private UUID dialing(String phone) {
        UUID agent = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')", agent, tenantId, agent + "@reaper.test", "x".repeat(60));
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                + "dialing_agent_id, last_attempt_at, updated_at) VALUES (?, ?, ?, ?, 'DIALING', 1, ?, "
                + "NOW() - INTERVAL '30 minutes', NOW() - INTERVAL '30 minutes')", id, campaignId, tenantId, phone, agent);
        return id;
    }

    /** Minutes until next_attempt_at (rounded), computed by the database. */
    private long delayMinutes(UUID id) {
        Map<String, Object> row = jdbc.queryForMap("SELECT status, "
                + "ROUND(EXTRACT(EPOCH FROM (next_attempt_at - NOW())) / 60.0) AS minutes "
                + "FROM campaign_contact WHERE record_id = ?", id);
        return ((Number) row.get("minutes")).longValue();
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM campaign_contact WHERE record_id = ?", String.class, id);
    }

    private double count(String metric, String... tags) {
        var counter = meters.find(metric).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("Twilio zna polaczenie (FOUND) -> regula 'mogło wyjść': NO_ANSWER z opoznieniem >= 5 min, nigdy PENDING")
    void existingCallKeepsTheSafeRule() {
        UUID id = dialing("+48600100001");
        when(adapter.findOutboundCall(eq(tenantId), eq("+48600100001"), any(Instant.class))).thenReturn(CallLookup.FOUND);

        assertThat(reaper.reapForTenant(tenantId)).isEqualTo(1);

        assertThat(status(id)).isEqualTo("NO_ANSWER");
        assertThat(delayMinutes(id)).as("floor 5 min, not the plain 1 min").isEqualTo(5);
        assertThat(count(LockSkipMetrics.METRIC_CALL_LOOKUP, "source", "reaper", "result", "FOUND")).isEqualTo(1.0);
        assertThat(count(LockSkipMetrics.METRIC_CALL_STATE_LOST, "source", "reaper")).isZero();
    }

    @Test
    @DisplayName("stan nieustalony (UNKNOWN) -> decyzja bezpieczna (NO_ANSWER >= 5 min) + dialer.call_state_lost{source=reaper}")
    void unknownStateIsSafeAndCounted() {
        UUID id = dialing("+48600100002");
        when(adapter.findOutboundCall(eq(tenantId), eq("+48600100002"), any(Instant.class))).thenReturn(CallLookup.UNKNOWN);

        reaper.reapForTenant(tenantId);

        assertThat(status(id)).isEqualTo("NO_ANSWER");
        assertThat(delayMinutes(id)).isEqualTo(5);
        assertThat(count(LockSkipMetrics.METRIC_CALL_STATE_LOST, "source", "reaper")).isEqualTo(1.0);
        assertThat(count(LockSkipMetrics.METRIC_CALL_LOOKUP, "source", "reaper", "result", "UNKNOWN")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("NOT_FOUND tez zostawia minimum 5 min (dopasowanie heurystyczne, nieznany wynik = nie dzwonic ponownie), nigdy PENDING")
    void notFoundStillKeepsTheFloor() {
        UUID id = dialing("+48600100003");
        when(adapter.findOutboundCall(eq(tenantId), eq("+48600100003"), any(Instant.class))).thenReturn(CallLookup.NOT_FOUND);

        reaper.reapForTenant(tenantId);

        assertThat(status(id)).isEqualTo("NO_ANSWER");
        assertThat(delayMinutes(id)).as("floor 5 min even for NOT_FOUND").isEqualTo(5);
        assertThat(count(LockSkipMetrics.METRIC_CALL_LOOKUP, "source", "reaper", "result", "NOT_FOUND")).isEqualTo(1.0);
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM campaign_contact WHERE record_id = ?",
                Integer.class, id)).as("the attempt stays consumed").isEqualTo(1);
    }

    @Test
    @DisplayName("wyjatek z adaptera nie psuje reapera: regula domyslna (>= 5 min)")
    void adapterExceptionFallsBackToTheDefaultRule() {
        UUID id = dialing("+48600100004");
        when(adapter.findOutboundCall(any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        assertThat(reaper.reapForTenant(tenantId)).isEqualTo(1);

        assertThat(status(id)).isEqualTo("NO_ANSWER");
        assertThat(delayMinutes(id)).isEqualTo(5);
    }

    @Test
    @DisplayName("R2: najwyzej max-per-pass zapytan do Twilio na przebieg; wszystkie rekordy i tak dostaja >= 5 min")
    void lookupsPerPassAreCapped() {
        UUID a = dialing("+48600100011");
        UUID b = dialing("+48600100012");
        UUID c = dialing("+48600100013");
        when(adapter.findOutboundCall(any(), any(), any())).thenReturn(CallLookup.NOT_FOUND);
        OrphanedDialingReaper capped = newReaper(adapter, 2);

        assertThat(capped.reapForTenant(tenantId)).isEqualTo(3);

        verify(adapter, times(2)).findOutboundCall(any(), any(), any());
        for (UUID id : java.util.List.of(a, b, c)) {
            assertThat(status(id)).isEqualTo("NO_ANSWER");
            assertThat(delayMinutes(id)).isEqualTo(5);
        }
    }

    @Test
    @DisplayName("circuit breaker: po pierwszym UNKNOWN reszta kandydatow bez zapytan (liczona jako UNKNOWN)")
    void firstUnknownStopsTheLookupsOfThePass() {
        dialing("+48600100041");
        dialing("+48600100042");
        dialing("+48600100043");
        when(adapter.findOutboundCall(any(), any(), any())).thenReturn(CallLookup.UNKNOWN);

        assertThat(reaper.reapForTenant(tenantId)).isEqualTo(3);

        verify(adapter, times(1)).findOutboundCall(any(), any(), any());
        assertThat(count(LockSkipMetrics.METRIC_CALL_LOOKUP, "source", "reaper", "result", "UNKNOWN")).isEqualTo(3.0);
        assertThat(count(LockSkipMetrics.METRIC_CALL_STATE_LOST, "source", "reaper")).isEqualTo(3.0);
    }

    @Test
    @DisplayName("budzet czasu = 0 -> zadnych zapytan, wszystkie UNKNOWN, rekordy zwolnione regula domyslna")
    void exhaustedBudgetSkipsTheRequests() {
        UUID id = dialing("+48600100051");
        OrphanedDialingReaper noBudget = new OrphanedDialingReaper(mock(TenantService.class), jdbc,
                new DataSourceTransactionManager(pool), new LockSkipMetrics(meters), 10, adapter, 20, 0);

        assertThat(noBudget.reapForTenant(tenantId)).isEqualTo(1);

        verify(adapter, never()).findOutboundCall(any(), any(), any());
        assertThat(status(id)).isEqualTo("NO_ANSWER");
        assertThat(delayMinutes(id)).isEqualTo(5);
        assertThat(count(LockSkipMetrics.METRIC_CALL_LOOKUP, "source", "reaper", "result", "UNKNOWN")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("rekord z kontaktem nie jest odpytywany w Twilio (tylko sciezka niepewna - R2)")
    void recordWithContactIsNotLookedUp() {
        UUID id = dialing("+48600100021");
        UUID agent = jdbc.queryForObject("SELECT dialing_agent_id FROM campaign_contact WHERE record_id = ?",
                UUID.class, id);
        jdbc.update("INSERT INTO contact (tenant_id, agent_id, campaign_id, channel, direction, status, "
                + "campaign_contact_record_id) VALUES (?, ?, ?, 'PHONE', 'OUTBOUND', 'COMPLETED', ?)",
                tenantId, agent, campaignId, id);

        reaper.reapForTenant(tenantId);

        verify(adapter, never()).findOutboundCall(any(), any(), any());
        assertThat(status(id)).isEqualTo("NO_ANSWER");
        jdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenantId);
    }

    @Test
    @DisplayName("bez adaptera (lookup wylaczony) zachowanie jak przed BE-232")
    void withoutAdapterTheDefaultRuleApplies() {
        UUID id = dialing("+48600100031");

        assertThat(newReaper(null, 20).reapForTenant(tenantId)).isEqualTo(1);

        assertThat(status(id)).isEqualTo("NO_ANSWER");
        assertThat(delayMinutes(id)).isEqualTo(5);
    }
}
