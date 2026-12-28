package com.contactcenter.domain.campaign;

import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * BE-416 on a REAL PostgreSQL: a campaign call aborted because the agent has no dial target puts the campaign record
 * back to a retryable state WITHOUT consuming the attempt, releases the agent reservation, and does not move the agent
 * to AFTER_CONTACT.
 */
@DisplayName("Dialer: przerwanie polaczenia kampanii bez celu dzwonienia (BE-416)")
class DialerAbortedCallReleaseIntegrationTest {

    private static final String CALL_SID = "CA_be416_abort";

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> ops = mock(ValueOperations.class);
    private final UserService userService = mock(UserService.class);
    private final CampaignRepository campaignRepository = mock(CampaignRepository.class);

    private DialerCallbackHandlerImpl handler;
    private UUID tenantId;
    private UUID campaignId;
    private UUID agentId;
    private int phoneSeq;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        jdbc = new JdbcTemplate(pool);
        ctx = JpaTestContext.create(pool, new Class<?>[]{}, new Class<?>[]{CampaignContactRepository.class}, c -> {
            c.getBeanFactory().registerSingleton("jdbcTemplate", jdbc);
            c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
        });
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "BE-416 " + UUID.randomUUID());
        campaignId = UUID.randomUUID();
        agentId = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign (campaign_id, tenant_id, name, max_attempts, retry_delay_minutes) "
                + "VALUES (?, ?, ?, 3, 15)", campaignId, tenantId, "BE-416 " + campaignId);
        when(redis.opsForValue()).thenReturn(ops);
        Campaign campaign = mock(Campaign.class);
        when(campaign.getRetryDelayMinutes()).thenReturn(15);
        when(campaignRepository.findById(campaignId, tenantId)).thenReturn(Optional.of(campaign));
        handler = new DialerCallbackHandlerImpl(mock(ScheduledCallbackRepository.class), campaignRepository, redis,
                jdbc, mock(TelephonyAdapter.class), userService, mock(com.contactcenter.domain.aftercontact.MobileAfterContactService.class));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM campaign_contact WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM campaign WHERE tenant_id = ?", tenantId);
    }

    private UUID record(String status, UUID dialingAgent, int attempts) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                        + "dialing_agent_id, last_attempt_at) VALUES (?, ?, ?, ?, ?, ?, ?, NOW())",
                id, campaignId, tenantId, "+4860031" + String.format("%04d", phoneSeq++), status, attempts,
                dialingAgent);
        return id;
    }

    private void callStateExists(UUID recordId, boolean callbackAttempt) {
        when(ops.get("dialer:call:" + CALL_SID))
                .thenReturn(recordId + "," + campaignId + "," + agentId + "," + tenantId);
        when(redis.hasKey("dialer:callback-attempt:" + CALL_SID)).thenReturn(callbackAttempt);
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM campaign_contact WHERE record_id = ?", String.class, id);
    }

    private int attempts(UUID id) {
        return jdbc.queryForObject("SELECT attempt_count FROM campaign_contact WHERE record_id = ?", Integer.class, id);
    }

    @Test
    @DisplayName("proba z claimu nie jest zuzyta, ponowienie po standardowym opoznieniu kampanii, rezerwacja agenta zwolniona")
    void attemptIsGivenBackAndRecordIsRetryable() {
        UUID record = record("DIALING", agentId, 2);
        callStateExists(record, false);

        assertThat(handler.releaseCallAbortedWithoutAgentTarget(CALL_SID)).isTrue();

        assertThat(status(record)).as("the status the dialer re-picks").isEqualTo("NO_ANSWER");
        assertThat(attempts(record)).as("2 counted at claim -> 1, so the retry is the same attempt number").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT dialing_agent_id FROM campaign_contact WHERE record_id = ?",
                UUID.class, record)).isNull();
        Instant next = jdbc.queryForObject("SELECT next_attempt_at FROM campaign_contact WHERE record_id = ?",
                Timestamp.class, record).toInstant();
        assertThat(next).isBetween(Instant.now().plusSeconds(14 * 60), Instant.now().plusSeconds(15 * 60 + 30));
        verify(redis).delete("dialer:agent:" + agentId);
        verify(redis).delete("dialer:timeout:" + CALL_SID);
        // the agent took no call: NOT moved to AFTER_CONTACT
        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("ostatnia proba (attempt_count = max): nadal ponowienie, nigdy NOT_REACHED, bo proba nie zostala zuzyta")
    void lastAttemptIsNotFinal() {
        UUID record = record("DIALING", agentId, 3);
        callStateExists(record, false);

        handler.releaseCallAbortedWithoutAgentTarget(CALL_SID);

        assertThat(status(record)).isEqualTo("NO_ANSWER");
        assertThat(attempts(record)).isEqualTo(2);
    }

    @Test
    @DisplayName("oddzwonienie kampanii (callback attempt) nie zwiekszylo licznika, wiec go nie zmniejszamy")
    void callbackAttemptNeverCounted() {
        UUID record = record("DIALING", null, 2);
        callStateExists(record, true);

        handler.releaseCallAbortedWithoutAgentTarget(CALL_SID);

        assertThat(status(record)).isEqualTo("NO_ANSWER");
        assertThat(attempts(record)).isEqualTo(2);
    }

    @Test
    @DisplayName("licznik nie schodzi ponizej zera")
    void counterFloorIsZero() {
        UUID record = record("DIALING", agentId, 0);
        callStateExists(record, false);

        handler.releaseCallAbortedWithoutAgentTarget(CALL_SID);

        assertThat(attempts(record)).isZero();
    }

    @Test
    @DisplayName("rekord ponownie przejety przez innego agenta albo w stanie koncowym zostaje nietkniety")
    void foreignOrFinalRecordsAreUntouched() {
        UUID other = record("DIALING", UUID.randomUUID(), 1);
        UUID completed = record("COMPLETED", null, 1);
        callStateExists(other, false);
        handler.releaseCallAbortedWithoutAgentTarget(CALL_SID);
        callStateExists(completed, false);
        handler.releaseCallAbortedWithoutAgentTarget(CALL_SID);

        assertThat(handler.releaseCallAbortedWithoutAgentTarget(CALL_SID)).as("rows == 0 -> false").isFalse();
        assertThat(status(other)).isEqualTo("DIALING");
        assertThat(attempts(other)).isEqualTo(1);
        assertThat(status(completed)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("blad DB: stan polaczenia w Redis NIETKNIETY (GET -> UPDATE -> DEL), brak zwolnienia rezerwacji, reaper nie policzy proby")
    void dbFailureLeavesTheCallStateUntouched() {
        UUID record = record("DIALING", agentId, 2);
        callStateExists(record, false);
        JdbcTemplate failing = new JdbcTemplate(pool) {
            @Override
            public int update(String sql, Object... args) throws org.springframework.dao.DataAccessException {
                if (sql.contains("UPDATE campaign_contact")) {
                    throw new org.springframework.dao.DataAccessResourceFailureException("db down");
                }
                return super.update(sql, args);
            }
        };
        DialerCallbackHandlerImpl failingHandler = new DialerCallbackHandlerImpl(mock(ScheduledCallbackRepository.class),
                campaignRepository, redis, failing, mock(TelephonyAdapter.class), userService, mock(com.contactcenter.domain.aftercontact.MobileAfterContactService.class));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> failingHandler.releaseCallAbortedWithoutAgentTarget(CALL_SID))
                .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);

        verify(ops, never()).getAndDelete(anyString());
        verify(redis, never()).delete(anyString());
        verify(ops, never()).set(anyString(), anyString(), org.mockito.ArgumentMatchers.any(java.time.Duration.class));
        assertThat(status(record)).isEqualTo("DIALING");
        assertThat(attempts(record)).isEqualTo(2);
    }

    @Test
    @DisplayName("rows == 0: klucze tego polaczenia sprzatniete, ale blokada dialer:agent NIE (moze nalezec do nowszego polaczenia)")
    void agentReservationIsKeptWhenTheRecordWasNotOurs() {
        UUID other = record("DIALING", UUID.randomUUID(), 1);
        callStateExists(other, false);

        assertThat(handler.releaseCallAbortedWithoutAgentTarget(CALL_SID)).isFalse();

        verify(redis).delete("dialer:call:" + CALL_SID);
        verify(redis, never()).delete("dialer:agent:" + agentId);
    }

    @Test
    @DisplayName("polaczenie reczne / bez stanu dialera (wygasl lub juz rozstrzygniety): false, nic nie zmienione")
    void notACampaignCall() {
        when(ops.get("dialer:call:" + CALL_SID)).thenReturn(null);

        assertThat(handler.releaseCallAbortedWithoutAgentTarget(CALL_SID)).isFalse();
        assertThat(handler.releaseCallAbortedWithoutAgentTarget(null)).isFalse();

        verify(redis, never()).delete(anyString());
    }
}
