package com.contactcenter.domain.campaign;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.user.UserService;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-266 (2): the hangup webhook only touches a campaign record that still belongs to the hanging-up call. Real
 * PostgreSQL; the record's attempt is identified by {@code last_attempt_at <= created_at of the call's contact}.
 */
@DisplayName("Dialer hangup webhook - regula statusu rekordu (BE-266)")
class DialerHangupStatusRuleIntegrationTest {

    private static final String CALL_SID = "CA_be266_hangup";

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static CampaignContactRepository realRepository;

    private DialerCallbackHandlerImpl handler;
    private UUID tenantId;
    private UUID campaignId;
    private UUID agentId;
    private UUID contactId;
    private int phoneSeq;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        jdbc = new JdbcTemplate(pool);
        ctx = JpaTestContext.create(pool, new Class<?>[]{}, new Class<?>[]{CampaignContactRepository.class}, c -> {
            c.getBeanFactory().registerSingleton("jdbcTemplate", jdbc);
            c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
        });
        realRepository = ctx.getBean(CampaignContactRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "BE-266 hangup " + UUID.randomUUID());
        campaignId = UUID.randomUUID();
        agentId = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign (campaign_id, tenant_id, name) VALUES (?, ?, ?)",
                campaignId, tenantId, "BE-266 " + campaignId);
        // the contact of THE call: created "now"; claims are stamped relative to it
        contactId = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, channel, direction, status, created_at) "
                + "VALUES (?, ?, 'PHONE', 'OUTBOUND', 'QUEUED', NOW())", contactId, tenantId);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        jdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM campaign_contact WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM campaign WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM app_user WHERE tenant_id = ?", tenantId);
    }

    /** @param attemptOffsetSeconds {@code last_attempt_at} relative to the call's contact creation (negative = earlier) */
    private UUID record(String status, UUID dialingAgent, int attemptOffsetSeconds, String disposition) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                        + "dialing_agent_id, last_attempt_at, next_attempt_at, disposition_code) "
                        + "VALUES (?, ?, ?, ?, ?, 1, ?, "
                        + "(SELECT created_at FROM contact WHERE contact_id = ?) + (? * INTERVAL '1 second'), "
                        + "CASE WHEN ? = 'NO_ANSWER' THEN NOW() + INTERVAL '5 minutes' END, ?)",
                id, campaignId, tenantId, "+4860030" + String.format("%04d", phoneSeq++), status,
                dialingAgent, contactId, attemptOffsetSeconds, status, disposition);
        return id;
    }

    private String status(UUID recordId) {
        return jdbc.queryForObject("SELECT status FROM campaign_contact WHERE record_id = ?", String.class, recordId);
    }

    private void hangup(UUID recordId, String outcome, UUID eventContactId) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get("dialer:call:" + CALL_SID))
                .thenReturn(recordId + "," + campaignId + "," + agentId + "," + tenantId);
        handler = new DialerCallbackHandlerImpl(mock(ScheduledCallbackRepository.class),
                mock(CampaignRepository.class), redis, jdbc, mock(TelephonyAdapter.class), mock(UserService.class), mock(com.contactcenter.domain.aftercontact.MobileAfterContactService.class));
        handler.onCallHangup(CallEvent.builder()
                .eventType(CallEvent.EventType.CALL_HANGUP)
                .callId(CALL_SID).tenantId(tenantId).agentId(agentId).contactId(eventContactId)
                .callOutcome(outcome).metadata(Map.of()).build());
    }

    @Test
    @DisplayName("rekord DIALING tego agenta (pierwsza proba) -> COMPLETED, dialing_agent_id wyczyszczony")
    void dialingRecordIsCompleted() {
        UUID record = record("DIALING", agentId, -2, null);

        hangup(record, "completed", contactId);

        assertThat(status(record)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT dialing_agent_id FROM campaign_contact WHERE record_id = ?",
                UUID.class, record)).isNull();
    }

    @Test
    @DisplayName("rekord DIALING callbacku (dialing_agent_id NULL) -> COMPLETED")
    void callbackDialingRecordIsCompleted() {
        UUID record = record("DIALING", null, -2, null);

        hangup(record, "completed", contactId);

        assertThat(status(record)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("rekord zwolniony jako NO_ANSWER / NOT_REACHED + pozne prawdziwe rozlaczenie odebranego polaczenia -> COMPLETED")
    void releasedRecordIsCompletedByLateHangup() {
        UUID noAnswer = record("NO_ANSWER", null, -2, null);
        hangup(noAnswer, "completed", contactId);
        assertThat(status(noAnswer)).isEqualTo("COMPLETED");

        UUID notReached = record("NOT_REACHED", null, -2, null);
        hangup(notReached, "completed", contactId);
        assertThat(status(notReached)).isEqualTo("COMPLETED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "CALLBACK", "ERROR", "PENDING", "FAILED", "SKIPPED"})
    @DisplayName("stany koncowe / ustawione przez agenta / niezwiazane z polaczeniem pozostaja nietkniete")
    void finalStatesAreUntouched(String finalStatus) {
        UUID record = record(finalStatus, null, -2, "SALE");

        hangup(record, "completed", contactId);

        assertThat(status(record)).isEqualTo(finalStatus);
        assertThat(jdbc.queryForObject("SELECT disposition_code FROM campaign_contact WHERE record_id = ?",
                String.class, record)).isEqualTo("SALE");
    }

    @Test
    @DisplayName("rekord ponownie przejety (nowszy claim) -> nietkniety: DIALING innego agenta, DIALING nowszej proby, NO_ANSWER nowszej proby")
    void reclaimedRecordIsUntouched() {
        UUID otherAgent = record("DIALING", UUID.randomUUID(), -2, null);
        UUID newerDialing = record("DIALING", agentId, 300, null);
        UUID newerReleased = record("NO_ANSWER", null, 300, null);

        hangup(otherAgent, "completed", contactId);
        hangup(newerDialing, "completed", contactId);
        hangup(newerReleased, "completed", contactId);

        assertThat(status(otherAgent)).isEqualTo("DIALING");
        assertThat(status(newerDialing)).isEqualTo("DIALING");
        assertThat(status(newerReleased)).isEqualTo("NO_ANSWER");
    }

    @Test
    @DisplayName("hangup bez znanego kontaktu: DIALING aktualizowany, NO_ANSWER (zwolniony) nie jest dotykany")
    void withoutContactOnlyInFlightRecordsMatch() {
        UUID dialing = record("DIALING", agentId, -2, null);
        UUID released = record("NO_ANSWER", null, -2, null);

        hangup(dialing, "completed", null);
        hangup(released, "completed", null);

        assertThat(status(dialing)).isEqualTo("COMPLETED");
        assertThat(status(released)).isEqualTo("NO_ANSWER");
    }

    @Test
    @DisplayName("no-answer: DIALING -> NO_ANSWER z next_attempt_at; rekord COMPLETED nie wraca do NO_ANSWER")
    void noAnswerOutcomeFollowsTheSameRule() {
        UUID dialing = record("DIALING", agentId, -2, null);
        UUID done = record("COMPLETED", null, -2, null);

        hangup(dialing, "no-answer", contactId);
        hangup(done, "no-answer", contactId);

        assertThat(status(dialing)).isEqualTo("NO_ANSWER");
        assertThat(status(done)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("last_attempt_at NULL (legacy) -> rekord w toku jest aktualizowany, zwolniony NO_ANSWER nie")
    void nullLastAttemptAt() {
        UUID dialing = record("DIALING", agentId, -2, null);
        UUID released = record("NO_ANSWER", null, -2, null);
        jdbc.update("UPDATE campaign_contact SET last_attempt_at = NULL WHERE tenant_id = ?", tenantId);

        hangup(dialing, "completed", contactId);
        hangup(released, "completed", contactId);

        assertThat(status(dialing)).isEqualTo("COMPLETED");
        assertThat(status(released)).isEqualTo("NO_ANSWER");
    }

    @Test
    @DisplayName("kontakt polaczenia usuniety -> fail-safe: ani DIALING, ani zwolniony rekord nie sa dotykane")
    void deletedContactIsFailSafe() {
        UUID dialing = record("DIALING", agentId, -2, null);
        UUID released = record("NO_ANSWER", null, -2, null);
        jdbc.update("DELETE FROM contact WHERE contact_id = ?", contactId);

        hangup(dialing, "completed", contactId);
        hangup(released, "completed", contactId);

        assertThat(status(dialing)).isEqualTo("DIALING");
        assertThat(status(released)).isEqualTo("NO_ANSWER");
    }

    @Test
    @DisplayName("handleNoAnswer bez contactId (ring timeout): DIALING -> NO_ANSWER, zwolniony NO_ANSWER i COMPLETED nietkniete")
    void handleNoAnswerWithoutContactId() {
        UUID dialing = record("DIALING", agentId, -2, null);
        UUID released = record("NO_ANSWER", null, -2, null);
        UUID done = record("COMPLETED", null, -2, null);
        jdbc.update("UPDATE campaign_contact SET next_attempt_at = NULL WHERE record_id = ?", released);
        handler = new DialerCallbackHandlerImpl(mock(ScheduledCallbackRepository.class),
                mock(CampaignRepository.class), mock(StringRedisTemplate.class), jdbc,
                mock(TelephonyAdapter.class), mock(UserService.class), mock(com.contactcenter.domain.aftercontact.MobileAfterContactService.class));

        handler.handleNoAnswer(CALL_SID, tenantId, campaignId, dialing, agentId, 3, 60);
        handler.handleNoAnswer(CALL_SID, tenantId, campaignId, released, agentId, 3, 60);
        handler.handleNoAnswer(CALL_SID, tenantId, campaignId, done, agentId, 3, 60);

        assertThat(status(dialing)).isEqualTo("NO_ANSWER");
        assertThat(status(released)).isEqualTo("NO_ANSWER");
        assertThat(jdbc.queryForObject("SELECT next_attempt_at FROM campaign_contact WHERE record_id = ?",
                Object.class, released)).as("untouched").isNull();
        assertThat(status(done)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("pozny hangup COMPLETED na zwolnionym NO_ANSWER czysci next_attempt_at")
    void lateCompletedClearsStaleRetryTime() {
        UUID released = record("NO_ANSWER", null, -2, null);

        hangup(released, "completed", contactId);

        assertThat(status(released)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT next_attempt_at FROM campaign_contact WHERE record_id = ?",
                Object.class, released)).isNull();
    }

    private UUID realClaim(UUID recordId) throws InterruptedException {
        Thread.sleep(25);   // distinct transaction timestamps, as in production (claim commits before the call)
        TenantContext.setTenantId(tenantId);
        assertThat(realRepository.markAsDialingForAgent(recordId, campaignId, tenantId, agentId))
                .isEqualTo(AgentGate.FREE);
        Thread.sleep(25);
        UUID contact = UUID.randomUUID();
        jdbc.update("INSERT INTO contact (contact_id, tenant_id, channel, direction, status) "
                + "VALUES (?, ?, 'PHONE', 'OUTBOUND', 'COMPLETED')", contact, tenantId);
        return contact;
    }

    private void release(UUID recordId) {
        jdbc.update(ProgressiveDialerServiceImpl.CALL_STATE_LOST_SQL, 3, 3, 5,
                recordId.toString(), campaignId.toString(), tenantId.toString());
    }

    @Test
    @DisplayName("prawdziwa sekwencja: claim (markAsDialingForAgent) -> kontakt -> release (nieznany wynik) -> pozny hangup -> COMPLETED")
    void realSequenceLateHangupCompletes() throws Exception {
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')", agentId, tenantId, agentId + "@be266.test", "x".repeat(60));
        UUID record = record("PENDING", null, 0, null);
        UUID callContact = realClaim(record);
        release(record);
        assertThat(status(record)).isEqualTo("NO_ANSWER");

        hangup(record, "completed", callContact);

        assertThat(status(record)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("prawdziwa sekwencja: po release rekord ponownie przejety (markAsDialingForAgent) -> hangup starego polaczenia go nie rusza")
    void realSequenceReclaimIsNotTouchedByOldHangup() throws Exception {
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')", agentId, tenantId, agentId + "@be266.test", "x".repeat(60));
        UUID record = record("PENDING", null, 0, null);
        UUID oldContact = realClaim(record);
        release(record);
        Thread.sleep(25);
        assertThat(realRepository.markAsDialingForAgent(record, campaignId, tenantId, agentId))
                .isEqualTo(AgentGate.FREE);

        hangup(record, "completed", oldContact);
        hangup(record, "no-answer", oldContact);

        assertThat(status(record)).as("the newer attempt stays DIALING").isEqualTo("DIALING");
    }
}
