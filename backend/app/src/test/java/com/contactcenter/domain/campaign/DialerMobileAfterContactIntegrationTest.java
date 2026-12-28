package com.contactcenter.domain.campaign;

import com.contactcenter.domain.aftercontact.InMemoryAfterContactReturnQueue;
import com.contactcenter.domain.aftercontact.MobileAfterContactMetrics;
import com.contactcenter.domain.aftercontact.MobileAfterContactService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.support.MutableClock;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-359: the campaign (dialer) path, which already moves an agent to AFTER_CONTACT at the end of a call, schedules the
 * automatic return ONLY for a call that was dialled to the agent's PHONE. Real PostgreSQL, the real handler.
 */
@DisplayName("Dialer + powrót po ACW agenta mobilnego (BE-359)")
class DialerMobileAfterContactIntegrationTest {

    private static final String CALL_SID = "CA00000000000000000000000000000359";
    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;

    private final InMemoryAfterContactReturnQueue queue = new InMemoryAfterContactReturnQueue();
    private final MobileDeviceService devices = mock(MobileDeviceService.class);
    private final MobileAfterContactService afterContact = new MobileAfterContactService(queue,
            mock(UserService.class), devices, new MobileAfterContactMetrics(new SimpleMeterRegistry()),
            new MutableClock(Instant.parse("2026-12-28T10:00:00Z")));
    private final DialerCallbackHandlerImpl handler = new DialerCallbackHandlerImpl(
            mock(ScheduledCallbackRepository.class), mock(CampaignRepository.class), mock(StringRedisTemplate.class),
            jdbc(), mock(TelephonyAdapter.class), mock(UserService.class), afterContact);

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        jdbc = new JdbcTemplate(pool);
    }

    @AfterAll
    static void stop() {
        pool.close();
    }

    private static JdbcTemplate jdbc() {
        return jdbc;
    }

    private UUID agent(UUID tenantId, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                        + "VALUES (?, ?, 'AGENT', ?, ?, ?)", id, tenantId, "d-" + id + "@test.local",
                "h".repeat(60), status);
        return id;
    }

    private void cleanup(UUID agentId) throws Exception {
        Method m = DialerCallbackHandlerImpl.class.getDeclaredMethod("cleanupRedisKeys", String.class, UUID.class);
        m.setAccessible(true);
        m.invoke(handler, CALL_SID, agentId);
    }

    private Instant since(UUID id) {
        return jdbc.queryForObject("SELECT status_changed_at FROM app_user WHERE user_id = ?", Timestamp.class, id)
                .toInstant();
    }

    @Test
    @DisplayName("połączenie dialera na telefon: powrót zaplanowany od `since` zapisanego w bazie, po czasie ACW tenanta")
    void phoneCallSchedulesTheReturnFromThePersistedSince() throws Exception {
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant dialer 359 " + UUID.randomUUID());
        when(devices.mobileAfterContactSeconds(tenantId)).thenReturn(45);
        UUID agentId = agent(tenantId, "BUSY");
        afterContact.recordCallLeg(tenantId, agentId, CALL_SID, true);

        cleanup(agentId);
        cleanup(agentId); // idempotent: a second cleanup changes nothing and schedules nothing

        assertThat(jdbc.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, agentId))
                .isEqualTo("AFTER_CONTACT");
        assertThat(queue.all()).singleElement().satisfies(e -> {
            assertThat(e.agentId()).isEqualTo(agentId);
            assertThat(e.since()).isEqualTo(since(agentId));
            assertThat(e.dueAt()).isEqualTo(since(agentId).plusSeconds(45));
        });
    }

    @Test
    @DisplayName("połączenie dialera do przeglądarki (WEB): AFTER_CONTACT jak dotąd, bez automatycznego powrotu")
    void browserCallSchedulesNothing() throws Exception {
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant dialer 359 " + UUID.randomUUID());
        UUID agentId = agent(tenantId, "AVAILABLE");
        afterContact.recordCallLeg(tenantId, agentId, CALL_SID, false);

        cleanup(agentId);

        assertThat(jdbc.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, agentId))
                .isEqualTo("AFTER_CONTACT");
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("agent na BREAK w chwili końca połączenia: dialer go nie rusza, więc nic nie jest planowane")
    void agentOnBreakIsNotScheduled() throws Exception {
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant dialer 359 " + UUID.randomUUID());
        UUID agentId = agent(tenantId, "BREAK");
        afterContact.recordCallLeg(tenantId, agentId, CALL_SID, true);

        cleanup(agentId);

        assertThat(jdbc.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, agentId))
                .isEqualTo("BREAK");
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("S1: znacznik ręcznego połączenia na telefonie + agent przełączony na WEB + kampania bez odpowiedzi: brak auto-powrotu")
    void staleMarkerOfAManualCallDoesNotAffectALaterCampaignCall() throws Exception {
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant dialer 359 " + UUID.randomUUID());
        UUID agentId = agent(tenantId, "AVAILABLE");
        afterContact.recordCallLeg(tenantId, agentId, "CA-manual-phone-call", true); // nobody consumes it

        cleanup(agentId); // the campaign call CALL_SID ends in AFTER_CONTACT (agent now in the browser)

        assertThat(jdbc.queryForObject("SELECT status FROM app_user WHERE user_id = ?", String.class, agentId))
                .isEqualTo("AFTER_CONTACT");
        assertThat(queue.all()).isEmpty();
    }

    @Test
    @DisplayName("S2: ACW 0 na ścieżce dialera: wpis wymagalny od razu (agent wraca w najbliższym ticku joba)")
    void zeroAcwOnTheDialerPathIsDueAtOnce() throws Exception {
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant dialer 359 " + UUID.randomUUID());
        when(devices.mobileAfterContactSeconds(tenantId)).thenReturn(0);
        UUID agentId = agent(tenantId, "BUSY");
        afterContact.recordCallLeg(tenantId, agentId, CALL_SID, true);

        cleanup(agentId);

        assertThat(queue.all()).singleElement().satisfies(e -> assertThat(e.dueAt()).isEqualTo(e.since()));
    }
}
