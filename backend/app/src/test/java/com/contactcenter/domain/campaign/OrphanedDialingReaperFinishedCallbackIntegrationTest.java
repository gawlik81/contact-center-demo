package com.contactcenter.domain.campaign;

import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.security.TenantContext;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-265: the reaper releases a campaign record left DIALING without an owner after its callback finished (crash between
 * the contact INSERT and the Redis keys), on a real PostgreSQL. Stale rows are INSERTed (an UPDATE would be bumped by
 * {@code trg_callback_updated_at}).
 */
@DisplayName("OrphanedDialingReaper: rekord kampanii w DIALING po zakonczonym callbacku (BE-265)")
class OrphanedDialingReaperFinishedCallbackIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate restrictedJdbc;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<UUID> extraTenants = new ArrayList<>();
    private UUID tenantId;
    private UUID campaignId;
    private OrphanedDialingReaper reaper;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, "be265_reaper_app_role");
        restrictedPool = PostgresTestDatabase.pool("be265_reaper_app_role", password, 4);
        restrictedJdbc = new JdbcTemplate(restrictedPool);
    }

    @AfterAll
    static void stop() {
        restrictedPool.close();
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(jdbc, "BE-265 reaper " + UUID.randomUUID());
        campaignId = newCampaign(tenantId, 0);
        reaper = new OrphanedDialingReaper(mock(TenantService.class), jdbc, new DataSourceTransactionManager(pool),
                new LockSkipMetrics(meters), 10);
    }

    @AfterEach
    void cleanUp() {
        // contacts committed here would leak into contact_default (PR #82 lesson) - always purge them
        List<UUID> tenants = new ArrayList<>(extraTenants);
        tenants.add(tenantId);
        for (UUID t : tenants) {
            jdbc.update("DELETE FROM contact WHERE tenant_id = ?", t);
            jdbc.update("DELETE FROM scheduled_callback WHERE tenant_id = ?", t);
            jdbc.update("DELETE FROM campaign_contact WHERE tenant_id = ?", t);
            jdbc.update("DELETE FROM campaign WHERE tenant_id = ?", t);
            jdbc.update("DELETE FROM app_user WHERE tenant_id = ?", t);
        }
        extraTenants.clear();
    }

    private UUID newCampaign(UUID tenant, int retryDelayMinutes) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign (campaign_id, tenant_id, name, max_attempts, retry_delay_minutes) "
                + "VALUES (?, ?, ?, 3, ?)", id, tenant, "BE-265 " + id, retryDelayMinutes);
        return id;
    }

    private UUID newAgent(UUID tenant) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                + "VALUES (?, ?, 'AGENT', ?, ?, 'AVAILABLE')", id, tenant, id + "@be265.test", "x".repeat(60));
        return id;
    }

    /** Record claimed by the callback executor: DIALING, no owner, updated/attempted {@code minutesAgo} ago. */
    private UUID record(UUID tenant, UUID campaign, int attempts, int minutesAgo, String status, UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                + "dialing_agent_id, last_attempt_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, "
                + "NOW() - (? * INTERVAL '1 minute'), NOW() - (? * INTERVAL '1 minute'))",
                id, campaign, tenant, "+4862" + Math.abs(id.hashCode() % 10_000_000), status, attempts, owner,
                minutesAgo, minutesAgo);
        return id;
    }

    private UUID dialingRecord(int attempts, int minutesAgo) {
        return record(tenantId, campaignId, attempts, minutesAgo, "DIALING", null);
    }

    /** Callback of the record, finished {@code minutesAgo} ago (INSERT with a stale updated_at). */
    private UUID callback(UUID tenant, UUID campaign, UUID recordId, String status, int minutesAgo) {
        return callback(tenant, campaign, recordId, status, minutesAgo, false);
    }

    /** Same, with an explicit soft-delete flag set at INSERT time (an UPDATE would bump updated_at via the trigger). */
    private UUID callback(UUID tenant, UUID campaign, UUID recordId, String status, int minutesAgo, boolean deleted) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO scheduled_callback (callback_id, tenant_id, agent_id, campaign_id, "
                + "campaign_contact_record_id, phone, scheduled_at, status, is_deleted, updated_at) VALUES (?, ?, ?, ?, "
                + "?, '+48600000097', NOW(), ?, ?, NOW() - (? * INTERVAL '1 minute'))",
                id, tenant, newAgent(tenant), campaign, recordId, status, deleted, minutesAgo);
        return id;
    }

    /** Contact of the callback: COMPLETED = closed {@code endedMinutesAgo} ago, any other status = open (no ended_at). */
    private void contactOf(UUID callbackId, String status, int endedMinutesAgo) {
        if ("COMPLETED".equals(status)) {
            jdbc.update("INSERT INTO contact (tenant_id, channel, direction, status, callback_id, started_at, ended_at) "
                    + "VALUES (?, 'PHONE', 'OUTBOUND', 'COMPLETED', ?, NOW() - (? * INTERVAL '1 minute') - "
                    + "INTERVAL '2 minutes', NOW() - (? * INTERVAL '1 minute'))",
                    tenantId, callbackId, endedMinutesAgo, endedMinutesAgo);
        } else {
            jdbc.update("INSERT INTO contact (tenant_id, channel, direction, status, callback_id, started_at) "
                    + "VALUES (?, 'PHONE', 'OUTBOUND', ?, ?, NOW() - (? * INTERVAL '1 minute'))",
                    tenantId, status, callbackId, endedMinutesAgo);
        }
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT status, attempt_count, next_attempt_at, dialing_agent_id, "
                + "(next_attempt_at - NOW()) AS delay FROM campaign_contact WHERE record_id = ?", id);
    }

    private double reaped() {
        var counter = meters.find(LockSkipMetrics.METRIC_DIALING_REAPED)
                .tag("source", LockSkipMetrics.SOURCE_CALLBACK_COMPLETED).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("callback COMPLETED + DIALING bez wlasciciela + zamkniety kontakt -> NO_ANSWER z opoznieniem kampanii (bez floora, jak PLACED_CLOSED_SQL), owner wyczyszczony")
    void closedContactReleasesToNoAnswerWithPlainRetryDelay() {
        UUID rec = dialingRecord(1, 30);
        contactOf(callback(tenantId, campaignId, rec, "COMPLETED", 25), "COMPLETED", 20);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isEqualTo(1);

        Map<String, Object> r = row(rec);
        assertThat(r).containsEntry("status", "NO_ANSWER").containsEntry("attempt_count", 1);
        assertThat(r.get("dialing_agent_id")).isNull();
        assertThat(jdbc.queryForObject("SELECT next_attempt_at - NOW() < INTERVAL '1 minute' "
                + "FROM campaign_contact WHERE record_id = ?", Boolean.class, rec))
                .as("call certainly happened: plain retry_delay (0 min), no floor").isTrue();
        assertThat(reaped()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("opoznienie kampanii > 5 min jest zachowane (max(retry_delay, 5))")
    void campaignDelayAboveFloorIsKept() {
        UUID campaign = newCampaign(tenantId, 60);
        UUID rec = record(tenantId, campaign, 1, 30, "DIALING", null);
        contactOf(callback(tenantId, campaign, rec, "COMPLETED", 25), "COMPLETED", 20);

        reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId);

        assertThat(jdbc.queryForObject("SELECT next_attempt_at - NOW() > INTERVAL '59 minutes' "
                + "FROM campaign_contact WHERE record_id = ?", Boolean.class, rec)).isTrue();
    }

    @Test
    @DisplayName("wyczerpane proby -> NOT_REACHED, next_attempt_at wyczyszczone (nigdy PENDING)")
    void exhaustedAttemptsGoToNotReached() {
        UUID rec = dialingRecord(3, 30);
        contactOf(callback(tenantId, campaignId, rec, "COMPLETED", 25), "COMPLETED", 20);

        reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId);

        assertThat(row(rec)).containsEntry("status", "NOT_REACHED").containsEntry("next_attempt_at", null);
    }

    @Test
    @DisplayName("otwarty kontakt (polaczenie trwa) -> rekord nietkniety; kazdy status obciazajacy agenta")
    void openContactLeavesRecordUntouched() {
        for (String open : List.of("QUEUED", "ASSIGNED", "ACTIVE", "ON_HOLD")) {
            UUID rec = dialingRecord(1, 30);
            contactOf(callback(tenantId, campaignId, rec, "COMPLETED", 25), open, 20);

            assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).as(open).isZero();
            assertThat(row(rec)).as(open).containsEntry("status", "DIALING");
            jdbc.update("DELETE FROM contact WHERE tenant_id = ?", tenantId);
            jdbc.update("DELETE FROM scheduled_callback WHERE tenant_id = ?", tenantId);
            jdbc.update("DELETE FROM campaign_contact WHERE tenant_id = ?", tenantId);
        }
        assertThat(reaped()).isZero();
    }

    @Test
    @DisplayName("kontakt zamkniety przed chwila (webhook rozlaczenia moze jeszcze rozliczac rekord) -> nietkniety")
    void recentlyClosedContactIsLeftToTheHangupWebhook() {
        UUID rec = dialingRecord(1, 90);
        contactOf(callback(tenantId, campaignId, rec, "COMPLETED", 80), "COMPLETED", 1);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isZero();
        assertThat(row(rec)).containsEntry("status", "DIALING");
    }

    @Test
    @DisplayName("brak kontaktu (callback FAILED / kontakt usuniety) -> zwolnienie jak 'mogło wyjsc': NO_ANSWER, nigdy PENDING")
    void noContactIsReleasedAsMayHaveBeenPlaced() {
        UUID failed = dialingRecord(1, 30);
        callback(tenantId, campaignId, failed, "FAILED", 25);
        UUID completedNoContact = dialingRecord(3, 30);
        callback(tenantId, campaignId, completedNoContact, "COMPLETED", 25);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isEqualTo(2);

        assertThat(row(failed)).containsEntry("status", "NO_ANSWER");
        assertThat(jdbc.queryForObject("SELECT next_attempt_at - NOW() >= INTERVAL '4 minutes 50 seconds' "
                + "FROM campaign_contact WHERE record_id = ?", Boolean.class, failed))
                .as("may have been placed: floor of 5 min even with retry_delay=0").isTrue();
        assertThat(row(completedNoContact)).containsEntry("status", "NOT_REACHED");
    }

    @Test
    @DisplayName("swiezy rekord (nie stale) nietkniety - zywy executor miedzy INSERT-em a zapisem Redis")
    void freshRecordIsUntouched() {
        UUID rec = dialingRecord(1, 2);
        contactOf(callback(tenantId, campaignId, rec, "COMPLETED", 1), "COMPLETED", 1);
        UUID belowThreshold = dialingRecord(1, 7); // above the 5 min floor, below max(5, 10)
        callback(tenantId, campaignId, belowThreshold, "COMPLETED", 6);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isZero();
        assertThat(row(rec)).containsEntry("status", "DIALING");
        assertThat(row(belowThreshold)).containsEntry("status", "DIALING");
    }

    @Test
    @DisplayName("callback nadal PROCESSING / PENDING -> rekord nietkniety (nalezy do niego executor)")
    void callbackInFlightKeepsRecord() {
        UUID processing = dialingRecord(1, 30);
        callback(tenantId, campaignId, processing, "PROCESSING", 30);
        UUID pending = dialingRecord(1, 30);
        callback(tenantId, campaignId, pending, "PENDING", 30);
        UUID oldDoneNewPending = dialingRecord(1, 30);
        callback(tenantId, campaignId, oldDoneNewPending, "COMPLETED", 25);
        callback(tenantId, campaignId, oldDoneNewPending, "PENDING", 25);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isZero();
        assertThat(row(processing)).containsEntry("status", "DIALING");
        assertThat(row(pending)).containsEntry("status", "DIALING");
        assertThat(row(oldDoneNewPending)).containsEntry("status", "DIALING");
    }

    @Test
    @DisplayName("rekord z wlascicielem, w innym statusie, bez powiazanego callbacku lub z callbackiem sprzed ostatniej proby -> nie dotyczy tej reguly")
    void unrelatedRecordsAreNotHandled() {
        UUID owner = newAgent(tenantId);
        UUID owned = record(tenantId, campaignId, 1, 30, "DIALING", owner);
        callback(tenantId, campaignId, owned, "COMPLETED", 25);
        UUID movedOn = record(tenantId, campaignId, 1, 30, "NO_ANSWER", null);
        callback(tenantId, campaignId, movedOn, "COMPLETED", 25);
        UUID completedMeanwhile = record(tenantId, campaignId, 1, 30, "COMPLETED", null);
        callback(tenantId, campaignId, completedMeanwhile, "COMPLETED", 25);
        UUID noCallback = dialingRecord(1, 30);
        // callback finished BEFORE the record's last attempt: an older dial, not this one
        UUID olderDial = dialingRecord(1, 30);
        callback(tenantId, campaignId, olderDial, "COMPLETED", 120);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isZero();

        assertThat(row(owned)).as("owner set: DIALING rule's business").containsEntry("status", "DIALING");
        assertThat(row(movedOn)).containsEntry("status", "NO_ANSWER");
        assertThat(row(completedMeanwhile)).containsEntry("status", "COMPLETED");
        assertThat(row(noCallback)).containsEntry("status", "DIALING");
        assertThat(row(olderDial)).containsEntry("status", "DIALING");
    }

    @Test
    @DisplayName("callback usuniety soft (is_deleted) ale zakonczony nadal dowodzi dialu -> zwolnienie; usuniety PENDING nie blokuje; CANCELLED zwalnia")
    void softDeletedAndCancelledCallbacks() {
        UUID deletedDone = dialingRecord(1, 30);
        callback(tenantId, campaignId, deletedDone, "COMPLETED", 25, true);
        UUID deletedPending = dialingRecord(1, 30);
        callback(tenantId, campaignId, deletedPending, "COMPLETED", 25);
        callback(tenantId, campaignId, deletedPending, "PENDING", 25, true);
        UUID cancelled = dialingRecord(1, 30);
        callback(tenantId, campaignId, cancelled, "CANCELLED", 25);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isEqualTo(3);

        assertThat(row(deletedDone)).containsEntry("status", "NO_ANSWER");
        assertThat(row(deletedPending)).as("soft-deleted PENDING does not block").containsEntry("status", "NO_ANSWER");
        assertThat(row(cancelled)).containsEntry("status", "NO_ANSWER");
    }

    @Test
    @DisplayName("last_attempt_at IS NULL -> nietkniety (brak dowodu, ktory dial)")
    void nullLastAttemptIsUntouched() {
        UUID rec = dialingRecord(1, 30);
        jdbc.update("UPDATE campaign_contact SET last_attempt_at = NULL, updated_at = NOW() - INTERVAL '30 minutes' "
                + "WHERE record_id = ?", rec);
        callback(tenantId, campaignId, rec, "COMPLETED", 25);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isZero();
        assertThat(row(rec)).containsEntry("status", "DIALING");
    }

    @Test
    @DisplayName("callback innej kampanii nie zwalnia rekordu (link wymaga zgodnego campaign_id)")
    void callbackOfAnotherCampaignDoesNotMatch() {
        UUID other = newCampaign(tenantId, 0);
        UUID rec = dialingRecord(1, 30);
        callback(tenantId, other, rec, "COMPLETED", 25);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isZero();
    }

    @Test
    @DisplayName("idempotentne: drugi przebieg niczego nie zmienia")
    void secondRunIsANoOp() {
        UUID rec = dialingRecord(1, 30);
        contactOf(callback(tenantId, campaignId, rec, "COMPLETED", 25), "COMPLETED", 20);

        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isEqualTo(1);
        assertThat(reaper.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isZero();
    }

    @Test
    @DisplayName("RLS (rola ograniczona): rusza tylko tenanta z kontekstu, cudzy rekord zostaje")
    void touchesOnlyTheContextTenantUnderRls() {
        UUID otherTenant = PostgresTestDatabase.insertTenant(jdbc, "BE-265 reaper x " + UUID.randomUUID());
        extraTenants.add(otherTenant);
        UUID otherCampaign = newCampaign(otherTenant, 0);
        UUID otherRec = record(otherTenant, otherCampaign, 1, 30, "DIALING", null);
        callback(otherTenant, otherCampaign, otherRec, "FAILED", 25);
        UUID mine = dialingRecord(1, 30);
        callback(tenantId, campaignId, mine, "FAILED", 25);
        OrphanedDialingReaper restricted = new OrphanedDialingReaper(mock(TenantService.class), restrictedJdbc,
                new DataSourceTransactionManager(restrictedPool), new LockSkipMetrics(meters), 10);

        assertThat(restricted.reapRecordsOfFinishedCallbacksForTenant(tenantId)).isEqualTo(1);

        assertThat(row(mine)).containsEntry("status", "NO_ANSWER");
        assertThat(row(otherRec)).as("other tenant untouched").containsEntry("status", "DIALING");
    }

    @Test
    @DisplayName("reapOrphanedDialing(): petla wola nowa regule, kontekst tenanta czyszczony")
    void publicLoopRunsTheRule() {
        UUID rec = dialingRecord(1, 30);
        contactOf(callback(tenantId, campaignId, rec, "COMPLETED", 25), "COMPLETED", 20);
        TenantService tenantService = mock(TenantService.class);
        Tenant tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn(tenantId);
        when(tenantService.getActiveTenants()).thenReturn(List.of(tenant));
        OrphanedDialingReaper looping = new OrphanedDialingReaper(tenantService, restrictedJdbc,
                new DataSourceTransactionManager(restrictedPool), new LockSkipMetrics(meters), 10);

        looping.reapOrphanedDialing();

        assertThat(row(rec)).containsEntry("status", "NO_ANSWER");
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    @Test
    @DisplayName("PROCESSING + kontakt (crash po INSERT-cie): ta sama petla rozstrzyga callback na COMPLETED i zwalnia rekord w jednym przebiegu")
    void crashAfterContactInsertIsFullyResolvedInOnePass() {
        UUID rec = dialingRecord(1, 30);
        UUID cb = callback(tenantId, campaignId, rec, "PROCESSING", 30);
        contactOf(cb, "COMPLETED", 20);
        TenantService tenantService = mock(TenantService.class);
        Tenant tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn(tenantId);
        when(tenantService.getActiveTenants()).thenReturn(List.of(tenant));
        OrphanedDialingReaper looping = new OrphanedDialingReaper(tenantService, jdbc,
                new DataSourceTransactionManager(pool), new LockSkipMetrics(meters), 10);

        looping.reapOrphanedDialing();

        assertThat(jdbc.queryForObject("SELECT status FROM scheduled_callback WHERE callback_id = ?",
                String.class, cb)).isEqualTo("COMPLETED");
        assertThat(row(rec)).containsEntry("status", "NO_ANSWER");
    }
}
