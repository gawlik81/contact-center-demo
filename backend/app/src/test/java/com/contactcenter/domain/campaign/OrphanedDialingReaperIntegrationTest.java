package com.contactcenter.domain.campaign;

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

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.security.TenantContext;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** BE-173 review S3: reaper of orphaned DIALING records, on a real PostgreSQL. */
@DisplayName("OrphanedDialingReaper: osierocone DIALING (BE-173 S3)")
class OrphanedDialingReaperIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate restrictedJdbc;
    private final List<UUID> extraTenants = new ArrayList<>();

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private UUID tenantId;
    private UUID campaignId;
    private OrphanedDialingReaper reaper;
    private final Map<UUID, UUID> agentOf = new java.util.HashMap<>();

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, "be173_reaper_app_role");
        restrictedPool = PostgresTestDatabase.pool("be173_reaper_app_role", password, 4);
        restrictedJdbc = new JdbcTemplate(restrictedPool);
    }

    @AfterAll
    static void stop() {
        restrictedPool.close();
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "BE-173 reaper " + UUID.randomUUID());
        campaignId = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign (campaign_id, tenant_id, name) VALUES (?, ?, ?)", campaignId, tenantId,
                "BE-173 reaper " + campaignId);
        reaper = new OrphanedDialingReaper(mock(TenantService.class), jdbc, new DataSourceTransactionManager(pool),
                new LockSkipMetrics(meters), 10);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM scheduled_callback WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM campaign_contact WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM campaign WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM app_user WHERE tenant_id = ?", tenantId);
        for (UUID t : extraTenants) {
            jdbc.update("DELETE FROM scheduled_callback WHERE tenant_id = ?", t);
            jdbc.update("DELETE FROM campaign_contact WHERE tenant_id = ?", t);
            jdbc.update("DELETE FROM campaign WHERE tenant_id = ?", t);
            jdbc.update("DELETE FROM app_user WHERE tenant_id = ?", t);
        }
        extraTenants.clear();
        agentOf.clear();
    }

    /** DIALING record claimed {@code minutesAgo} minutes ago by the progressive dialer (or a callback flow). */
    private UUID newAgent() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')", id, tenantId, id + "@reaper.test", "x".repeat(60));
        return id;
    }

    /** Each record gets its OWN agent (by design an agent has at most one DIALING record, V151 / S1). */
    private UUID dialing(int minutesAgo, int attempts, boolean claimedByDialer, String phone) {
        UUID agent = newAgent();
        UUID id = UUID.randomUUID();
        agentOf.put(id, agent);
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                + "dialing_agent_id, last_attempt_at, updated_at) VALUES (?, ?, ?, ?, 'DIALING', ?, ?, "
                + "NOW() - (? * INTERVAL '1 minute'), NOW() - (? * INTERVAL '1 minute'))",
                id, campaignId, tenantId, phone, attempts, claimedByDialer ? agent : null, minutesAgo, minutesAgo);
        return id;
    }

    private void contact(UUID recordId, String status) {
        jdbc.update("INSERT INTO contact (tenant_id, agent_id, campaign_id, channel, direction, status, "
                + "campaign_contact_record_id) VALUES (?, ?, ?, 'PHONE', 'OUTBOUND', ?, ?)",
                tenantId, agentOf.get(recordId), campaignId, status, recordId);
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT status, attempt_count, next_attempt_at FROM campaign_contact "
                + "WHERE record_id = ?", id);
    }

    @Test
    @DisplayName("bez kontaktu -> NO_ANSWER z opóźnieniem >= 5 min i zużytą próbą (nigdy PENDING); po połączeniu -> NO_ANSWER/NOT_REACHED; żywe, świeże i cudze nietknięte")
    void reapsOnlyOrphansAndPicksTheRightTarget() {
        UUID neverPlaced = dialing(30, 1, true, "+48600000001");
        UUID placedClosed = dialing(30, 1, true, "+48600000002");
        contact(placedClosed, "COMPLETED");
        UUID exhausted = dialing(30, 3, true, "+48600000003");
        contact(exhausted, "COMPLETED");
        UUID live = dialing(30, 1, true, "+48600000004");
        contact(live, "ACTIVE");
        UUID fresh = dialing(2, 1, true, "+48600000005");
        UUID foreign = dialing(30, 1, false, "+48600000006");
        // placed but never linked: same campaign + agent, started after the claim
        UUID unlinked = dialing(30, 1, true, "+48600000007");
        jdbc.update("INSERT INTO contact (tenant_id, agent_id, campaign_id, channel, direction, status) "
                + "VALUES (?, ?, ?, 'PHONE', 'OUTBOUND', 'COMPLETED')", tenantId, agentOf.get(unlinked), campaignId);

        int reaped = reaper.reapForTenant(tenantId);

        assertThat(row(neverPlaced)).containsEntry("status", "NO_ANSWER").containsEntry("attempt_count", 1);
        assertThat(row(neverPlaced).get("next_attempt_at")).isNotNull();
        assertThat(row(placedClosed)).containsEntry("status", "NO_ANSWER");
        assertThat(row(placedClosed).get("next_attempt_at")).isNotNull();
        assertThat(row(exhausted)).containsEntry("status", "NOT_REACHED");
        assertThat(row(exhausted).get("next_attempt_at")).isNull();
        assertThat(row(live)).containsEntry("status", "DIALING");
        assertThat(row(fresh)).containsEntry("status", "DIALING");
        assertThat(row(foreign)).as("callback/manual flow: dialing_agent_id is NULL").containsEntry("status", "DIALING");
        assertThat(row(unlinked)).as("placed but never linked: matched by campaign + agent + started_at")
                .containsEntry("status", "NO_ANSWER");
        assertThat(reaped).as("neverPlaced, placedClosed, exhausted, unlinked").isEqualTo(4);
        assertThat(reapedCount(LockSkipMetrics.SOURCE_DIALER)).as("progressive campaign").isEqualTo((double) reaped);
        assertThat(reapedCount(LockSkipMetrics.SOURCE_MANUAL)).isZero();
    }

    private double reapedCount(String source) {
        var counter = meters.find(LockSkipMetrics.METRIC_DIALING_REAPED).tag("source", source).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("BE-238: rekordy manual dialera (kampania MANUAL) sa reapowane i liczone pod source=manual")
    void reapsManualDialerRecordsAndTagsThemAsManual() {
        UUID manualCampaign = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign (campaign_id, tenant_id, name, dialer_type) VALUES (?, ?, ?, 'MANUAL')",
                manualCampaign, tenantId, "BE-238 manual " + manualCampaign);
        UUID neverPlaced = manualRecord(manualCampaign, "+48600000101");
        UUID placed = manualRecord(manualCampaign, "+48600000102");
        UUID progressive = dialing(30, 1, true, "+48600000103");
        jdbc.update("INSERT INTO contact (tenant_id, agent_id, campaign_id, channel, direction, status, "
                + "campaign_contact_record_id) VALUES (?, ?, ?, 'PHONE', 'OUTBOUND', 'COMPLETED', ?)",
                tenantId, agentOf.get(placed), manualCampaign, placed);

        int reaped = reaper.reapForTenant(tenantId);

        assertThat(reaped).isEqualTo(3);
        assertThat(row(neverPlaced)).as("no contact = may have been placed: never PENDING, attempt consumed")
                .containsEntry("status", "NO_ANSWER").containsEntry("attempt_count", 1);
        assertThat(row(placed)).as("placed: never PENDING (double dial)").containsEntry("status", "NO_ANSWER");
        assertThat(row(progressive)).containsEntry("status", "NO_ANSWER");
        assertThat(reapedCount(LockSkipMetrics.SOURCE_MANUAL)).isEqualTo(2.0);
        assertThat(reapedCount(LockSkipMetrics.SOURCE_DIALER)).isEqualTo(1.0);
    }

    /** Stale DIALING claimed by the manual dialer (dialing_agent_id set) in a MANUAL campaign. */
    private UUID manualRecord(UUID manualCampaign, String phone) {
        UUID agent = newAgent();
        UUID id = UUID.randomUUID();
        agentOf.put(id, agent);
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                + "dialing_agent_id, last_attempt_at, updated_at) VALUES (?, ?, ?, ?, 'DIALING', 1, ?, "
                + "NOW() - INTERVAL '30 minutes', NOW() - INTERVAL '30 minutes')",
                id, manualCampaign, tenantId, phone, agent);
        return id;
    }

    @Test
    @DisplayName("idempotentne: drugi przebieg niczego nie zmienia")
    void secondRunIsANoOp() {
        dialing(30, 1, true, "+48600000011");
        assertThat(reaper.reapForTenant(tenantId)).isEqualTo(1);
        assertThat(reaper.reapForTenant(tenantId)).isZero();
    }

    /** Another tenant with one stale, never-placed DIALING record; returns {tenantId, recordId}. */
    private UUID[] tenantWithOrphan() {
        UUID tenant = PostgresTestDatabase.insertTenant(jdbc, "BE-173 reaper x " + UUID.randomUUID());
        extraTenants.add(tenant);
        UUID campaign = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign (campaign_id, tenant_id, name) VALUES (?, ?, ?)", campaign, tenant,
                "BE-173 x " + campaign);
        UUID agent = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')", agent, tenant, agent + "@x.test", "x".repeat(60));
        UUID record = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                + "dialing_agent_id, last_attempt_at, updated_at) VALUES (?, ?, ?, ?, 'DIALING', 1, ?, "
                + "NOW() - INTERVAL '30 minutes', NOW() - INTERVAL '30 minutes')",
                record, campaign, tenant, "+48610" + Math.abs(record.hashCode() % 1_000_000), agent);
        return new UUID[]{tenant, record};
    }

    private static Tenant tenant(UUID id) {
        Tenant t = mock(Tenant.class);
        when(t.getId()).thenReturn(id);
        return t;
    }

    // ---- BE-237: callbacks stuck in PROCESSING ------------------------------------------------------------

    private UUID processingCallback(UUID tenant, UUID agent, int minutesAgo) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO scheduled_callback (callback_id, tenant_id, agent_id, phone, scheduled_at, status, "
                + "updated_at) VALUES (?, ?, ?, '+48600000099', NOW(), 'PROCESSING', "
                + "NOW() - (? * INTERVAL '1 minute'))", id, tenant, agent, minutesAgo);
        return id;
    }

    private String callbackStatus(UUID id) {
        return jdbc.queryForObject("SELECT status FROM scheduled_callback WHERE callback_id = ?", String.class, id);
    }

    @Test
    @DisplayName("BE-237: zawieszony PROCESSING starszy niz prog -> COMPLETED gdy kontakt istnieje, FAILED (nie PENDING) gdy brak; licznik per outcome; swiezy nietkniety; idempotentne")
    void resetsStuckProcessingCallbacks() {
        UUID agentA = newAgent();
        UUID agentB = newAgent();
        UUID agentC = newAgent();
        UUID placed = processingCallback(tenantId, agentA, 30);
        UUID neverPlaced = processingCallback(tenantId, agentB, 30);
        UUID fresh = processingCallback(tenantId, agentC, 1);
        jdbc.update("INSERT INTO contact (tenant_id, agent_id, channel, direction, status, callback_id) "
                + "VALUES (?, ?, 'PHONE', 'OUTBOUND', 'ACTIVE', ?)", tenantId, agentA, placed);

        assertThat(reaper.reapStuckCallbacksForTenant(tenantId)).isEqualTo(2);

        assertThat(callbackStatus(placed)).as("call was placed (contact carries callback_id)").isEqualTo("COMPLETED");
        assertThat(callbackStatus(neverPlaced)).as("no contact: never re-dialled automatically").isEqualTo("FAILED");
        assertThat(meters.get(LockSkipMetrics.METRIC_CALLBACK_RESET).tag("outcome", "completed").counter().count())
                .isEqualTo(1.0);
        assertThat(meters.get(LockSkipMetrics.METRIC_CALLBACK_RESET).tag("outcome", "failed").counter().count())
                .isEqualTo(1.0);
        assertThat(callbackStatus(fresh)).as("younger than the stale threshold").isEqualTo("PROCESSING");
        assertThat(reaper.reapStuckCallbacksForTenant(tenantId)).as("second run is a no-op").isZero();
    }

    @Test
    @DisplayName("BE-237 N1: kampanijny callback PROCESSING bez kontaktu -> FAILED i rekord kampanii zwolniony z DIALING (NO_ANSWER / NOT_REACHED), nigdy PENDING; rekord juz w innym statusie / z wlascicielem nietkniety")
    void stuckCampaignCallbackReleasesItsDialingRecord() {
        // campaign default max_attempts / retry_delay come from the schema defaults
        UUID agent = newAgent();
        UUID retry = campaignRecord("DIALING", 1, null);
        UUID exhausted = campaignRecord("DIALING", 99, null);
        UUID movedOn = campaignRecord("COMPLETED", 1, null);
        UUID ownedByDialer = campaignRecord("DIALING", 1, agent);
        UUID cbRetry = campaignCallback(agent, retry);
        UUID cbExhausted = campaignCallback(newAgent(), exhausted);
        UUID cbMoved = campaignCallback(newAgent(), movedOn);
        UUID cbOwned = campaignCallback(newAgent(), ownedByDialer);

        assertThat(reaper.reapStuckCallbacksForTenant(tenantId)).isEqualTo(4);

        assertThat(callbackStatus(cbRetry)).isEqualTo("FAILED");
        assertThat(callbackStatus(cbExhausted)).isEqualTo("FAILED");
        assertThat(callbackStatus(cbMoved)).isEqualTo("FAILED");
        assertThat(callbackStatus(cbOwned)).isEqualTo("FAILED");
        assertThat(row(retry)).containsEntry("status", "NO_ANSWER");
        assertThat(row(retry).get("next_attempt_at")).isNotNull();
        assertThat(row(exhausted)).containsEntry("status", "NOT_REACHED");
        assertThat(row(exhausted).get("next_attempt_at")).isNull();
        assertThat(row(movedOn)).as("another flow moved it on").containsEntry("status", "COMPLETED");
        assertThat(row(ownedByDialer)).as("owned by the progressive dialer").containsEntry("status", "DIALING");
        assertThat(reapedCount(LockSkipMetrics.SOURCE_CALLBACK)).isEqualTo(2.0);
    }

    private UUID campaignRecord(String status, int attempts, UUID dialingAgent) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                + "dialing_agent_id, last_attempt_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, "
                + "NOW() - INTERVAL '30 minutes', NOW() - INTERVAL '30 minutes')",
                id, campaignId, tenantId, "+4862" + Math.abs(id.hashCode() % 10_000_000), status, attempts,
                dialingAgent);
        return id;
    }

    private UUID campaignCallback(UUID agent, UUID recordId) {
        // INSERT (not UPDATE): trg_callback_updated_at would refresh the stale updated_at
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO scheduled_callback (callback_id, tenant_id, agent_id, campaign_id, "
                + "campaign_contact_record_id, phone, scheduled_at, status, updated_at) VALUES (?, ?, ?, ?, ?, "
                + "'+48600000098', NOW(), 'PROCESSING', NOW() - INTERVAL '30 minutes')",
                id, tenantId, agent, campaignId, recordId);
        return id;
    }

    @Test
    @DisplayName("BE-265: DIALING z wlascicielem bez kontaktu, retry_delay=0 -> NO_ANSWER z floorem >= 5 min; wyczerpane proby -> NOT_REACHED; owner wyczyszczony, proba zuzyta")
    void noContactAppliesDelayFloorAndExhaustionRule() {
        jdbc.update("UPDATE campaign SET retry_delay_minutes = 0 WHERE campaign_id = ?", campaignId);
        UUID retry = dialing(30, 1, true, "+48600000021");
        UUID exhausted = dialing(30, 3, true, "+48600000022");

        assertThat(reaper.reapForTenant(tenantId)).isEqualTo(2);

        assertThat(row(retry)).containsEntry("status", "NO_ANSWER").containsEntry("attempt_count", 1);
        assertThat(jdbc.queryForObject("SELECT next_attempt_at - NOW() >= INTERVAL '4 minutes 50 seconds' "
                + "FROM campaign_contact WHERE record_id = ?", Boolean.class, retry)).isTrue();
        assertThat(jdbc.queryForObject("SELECT dialing_agent_id IS NULL FROM campaign_contact WHERE record_id = ?",
                Boolean.class, retry)).isTrue();
        assertThat(row(exhausted)).containsEntry("status", "NOT_REACHED").containsEntry("attempt_count", 3);
        assertThat(row(exhausted).get("next_attempt_at")).isNull();
    }

    @Test
    @DisplayName("BE-237 N1: floor 5 min takze dla zwolnienia rekordu po zawieszonym callbacku (retry_delay=0)")
    void stuckCampaignCallbackReleaseAppliesDelayFloor() {
        jdbc.update("UPDATE campaign SET retry_delay_minutes = 0 WHERE campaign_id = ?", campaignId);
        UUID rec = campaignRecord("DIALING", 1, null);
        campaignCallback(newAgent(), rec);

        assertThat(reaper.reapStuckCallbacksForTenant(tenantId)).isEqualTo(1);

        assertThat(row(rec)).containsEntry("status", "NO_ANSWER");
        assertThat(jdbc.queryForObject("SELECT next_attempt_at - NOW() >= INTERVAL '4 minutes 50 seconds' "
                + "FROM campaign_contact WHERE record_id = ?", Boolean.class, rec)).isTrue();
    }

    @Test
    @DisplayName("BE-237 (RLS, rola ograniczona): reset callbackow rusza tylko tenanta z kontekstu")
    void resetsStuckCallbacksOnlyForTheContextTenantUnderRls() {
        UUID[] other = tenantWithOrphan();
        UUID otherAgent = jdbc.queryForObject("SELECT user_id FROM app_user WHERE tenant_id = ?", UUID.class,
                other[0]);
        UUID otherCallback = processingCallback(other[0], otherAgent, 30);
        UUID mine = processingCallback(tenantId, newAgent(), 30);
        OrphanedDialingReaper restricted = new OrphanedDialingReaper(mock(TenantService.class), restrictedJdbc,
                new DataSourceTransactionManager(restrictedPool), new LockSkipMetrics(meters), 10);

        assertThat(restricted.reapStuckCallbacksForTenant(tenantId)).isEqualTo(1);

        assertThat(callbackStatus(mine)).isEqualTo("FAILED");
        assertThat(callbackStatus(otherCallback)).as("other tenant untouched").isEqualTo("PROCESSING");
    }

    @Test
    @DisplayName("rola ograniczona (RLS): reapForTenant rusza tylko tenanta z kontekstu, drugi zostaje nietknięty")
    void reapsOnlyTheContextTenantUnderRls() {
        UUID[] t1 = tenantWithOrphan();
        UUID[] t2 = tenantWithOrphan();
        OrphanedDialingReaper restricted = new OrphanedDialingReaper(mock(TenantService.class), restrictedJdbc,
                new DataSourceTransactionManager(restrictedPool), new LockSkipMetrics(meters), 10);

        assertThat(restricted.reapForTenant(t1[0])).as("set_tenant_context works under NOBYPASSRLS").isEqualTo(1);

        assertThat(row(t1[1])).containsEntry("status", "NO_ANSWER");
        assertThat(row(t2[1])).as("other tenant untouched").containsEntry("status", "DIALING");
    }

    @Test
    @DisplayName("reapOrphanedDialing(): dwóch tenantów na roli RLS, błąd jednego nie blokuje drugiego, kontekst czyszczony")
    void publicLoopIsolatesTenantsAndClearsContext() {
        UUID[] t1 = tenantWithOrphan();
        UUID[] bad = tenantWithOrphan();
        UUID[] t2 = tenantWithOrphan();
        TenantService tenantService = mock(TenantService.class);
        List<Tenant> tenants = List.of(tenant(t1[0]), tenant(bad[0]), tenant(t2[0]));
        when(tenantService.getActiveTenants()).thenReturn(tenants);
        JdbcTemplate failing = spy(restrictedJdbc);
        doThrow(new DataAccessResourceFailureException("db hiccup")).when(failing)
                .queryForList(anyString(), eq(bad[0].toString()), any());
        OrphanedDialingReaper restricted = new OrphanedDialingReaper(tenantService, failing,
                new DataSourceTransactionManager(restrictedPool), new LockSkipMetrics(meters), 10);

        restricted.reapOrphanedDialing();

        assertThat(row(t1[1])).containsEntry("status", "NO_ANSWER");
        assertThat(row(t2[1])).as("tenant after the failing one is still processed").containsEntry("status", "NO_ANSWER");
        assertThat(row(bad[1])).as("failed tenant rolled back, left for the next run").containsEntry("status", "DIALING");
        assertThat(TenantContext.getTenantIdOrNull()).as("TenantContext cleared in finally").isNull();
    }
}
