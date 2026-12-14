package com.contactcenter.domain.campaign;

import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * BE-276: the {@code CampaignRepository} reads built on {@code createNativeQuery(sql, Campaign.class)} (8 calls) on
 * real Hibernate + Postgres. Existing integration tests only touch {@code findRunningProgressiveByTenantId}.
 * {@code Campaign} maps JSONB {@code Map} / {@code List<Map>} columns and String-typed type/status columns.
 */
@DisplayName("BE-276: CampaignRepository - natywne zapytania z resultClass Campaign (prawdziwy Hibernate + Postgres)")
class CampaignNativeQueryMappingIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static CampaignRepository repository;

    private static UUID tenantId;
    private static UUID agentId;
    private static UUID running;
    private static UUID runningManual;
    private static UUID paused;
    private static UUID scheduled;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be276_campaign_role", new Class<?>[]{CampaignRepository.class}, "campaign");
        seed = fx.seed();
        repository = fx.bean(CampaignRepository.class);
        tenantId = fx.newTenant("BE-276 campaign");
        agentId = UUID.randomUUID();
        running = insert(tenantId, "Running progressive", "RUNNING", "PROGRESSIVE");
        runningManual = insert(tenantId, "Running manual", "RUNNING", "MANUAL");
        paused = insert(tenantId, "Paused", "PAUSED", "PROGRESSIVE");
        scheduled = insert(tenantId, "Scheduled", "SCHEDULED", "PROGRESSIVE");
        // another tenant: must never be visible below
        insert(fx.newTenant("BE-276 campaign other"), "Foreign running", "RUNNING", "PROGRESSIVE");
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private static UUID insert(UUID tenant, String name, String status, String dialerType) {
        UUID id = UUID.randomUUID();
        seed.update("""
                INSERT INTO campaign (campaign_id, tenant_id, name, type, dialer_type, status, schedule,
                                      disposition_codes, max_attempts, retry_delay_minutes, ring_timeout_seconds,
                                      caller_id, all_agents)
                VALUES (?, ?, ?, 'OUTBOUND_VOICE', ?, ?, '{"timezone":"Europe/Warsaw"}'::jsonb,
                        '[{"code":"SALE","label":"Sale"}]'::jsonb, 4, 15, 25, '+48221110000', TRUE)
                """, id, tenant, name, dialerType, status);
        return id;
    }

    private static Arguments read(
            String label, Function<CampaignRepository, List<Campaign>> call, UUID... expectedIds) {
        return arguments(label, call, List.of(expectedIds));
    }

    /** Label + repository call + ids (of the tenant's four campaigns) the call must return. */
    static Stream<Arguments> reads() {
        return Stream.of(
                read("findByTenantId", r -> r.findByTenantId(tenantId, 0, 10), running, runningManual, paused, scheduled),
                read("findRunningByTenantId", r -> r.findRunningByTenantId(tenantId), running, runningManual),
                read("findRunningProgressiveByTenantId", r -> r.findRunningProgressiveByTenantId(tenantId), running),
                read("findRunningManualByTenantId", r -> r.findRunningManualByTenantId(tenantId), runningManual),
                read("findRunningOrPausedByTenantId", r -> r.findRunningOrPausedByTenantId(tenantId),
                        running, runningManual, paused),
                read("findScheduledByTenantId", r -> r.findScheduledByTenantId(tenantId), scheduled),
                read("findByAgentIdViaQueue", r -> r.findByAgentIdViaQueue(tenantId, agentId),
                        running, runningManual, paused, scheduled),
                read("findAllByIds", r -> r.findAllByIds(List.of(running, scheduled), tenantId), running, scheduled));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("reads")
    @DisplayName("metoda zwraca wlasciwe kampanie tenanta z zmapowanymi polami (bez kampanii innego tenanta)")
    void readIsHydrated(String label, Function<CampaignRepository, List<Campaign>> call, List<UUID> expectedIds) {
        List<Campaign> rows = call.apply(repository);

        assertThat(rows).as(label).extracting(Campaign::getCampaignId).containsExactlyInAnyOrderElementsOf(expectedIds);
        for (Campaign c : rows) {
            assertThat(c.getTenantId()).isEqualTo(tenantId);
            assertThat(c.getType()).isEqualTo("OUTBOUND_VOICE");
            assertThat(c.getDialerType()).isIn("PROGRESSIVE", "MANUAL");
            assertThat(c.getStatus()).isIn("RUNNING", "PAUSED", "SCHEDULED");
            assertThat(c.getSchedule()).containsEntry("timezone", "Europe/Warsaw");
            assertThat(c.getDispositionCodes()).hasSize(1);
            assertThat(c.getDispositionCodes().get(0)).containsEntry("code", "SALE");
            assertThat(c.getMaxAttempts()).isEqualTo(4);
            assertThat(c.getRetryDelayMinutes()).isEqualTo(15);
            assertThat(c.getRingTimeoutSeconds()).isEqualTo(25);
            assertThat(c.getCallerId()).isEqualTo("+48221110000");
            assertThat(c.isAllAgents()).isTrue();
            assertThat(c.getVersion()).isNotNull();
            assertThat(c.getCreatedAt()).isNotNull();
        }
    }

    @Test
    @DisplayName("izolacja tenantow: kampanie innego tenanta nie wyciekaja (findByTenantId / findAllByIds)")
    void otherTenantsCampaignsDoNotLeak() {
        UUID other = fx.newTenant("BE-276 campaign probe");

        assertThat(repository.findByTenantId(other, 0, 10)).isEmpty();
        assertThat(repository.findAllByIds(List.of(running), other)).as("foreign campaign id").isEmpty();
        assertThat(repository.findRunningByTenantId(other)).isEmpty();
    }
}
