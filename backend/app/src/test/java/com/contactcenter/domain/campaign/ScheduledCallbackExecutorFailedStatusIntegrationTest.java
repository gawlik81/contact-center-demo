package com.contactcenter.domain.campaign;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import tools.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * V154 on a REAL PostgreSQL (restricted role, RLS, Flyway applied): the executor's error paths persist
 * {@code FAILED}. Before V154 the CHECK {@code chk_scheduled_callback_status} rejected that value, so the UPDATE threw
 * and the callback stayed PROCESSING.
 */
@DisplayName("ScheduledCallbackExecutor: FAILED trwale zapisany po bledzie telefonii / nieoczekiwanym (V154)")
class ScheduledCallbackExecutorFailedStatusIntegrationTest {

    private static final String ROLE = "v154_callback_failed_role";

    private static HikariDataSource superPool;
    private static HikariDataSource appPool;
    private static JdbcTemplate seed;
    private static AnnotationConfigApplicationContext ctx;
    private static ScheduledCallbackRepository callbackRepository;

    private UUID tenantId;
    private TelephonyAdapter telephony;
    private ScheduledCallbackExecutor executor;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(3);
        seed = new JdbcTemplate(superPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(seed, ROLE);
        appPool = PostgresTestDatabase.pool(ROLE, password, 4);
        JdbcTemplate appJdbc = new JdbcTemplate(appPool);
        ctx = JpaTestContext.create(appPool, new Class<?>[]{ScheduledCallback.class},
                new Class<?>[]{ScheduledCallbackRepository.class}, c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", appJdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
        callbackRepository = ctx.getBean(ScheduledCallbackRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        appPool.close();
        superPool.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = PostgresTestDatabase.insertTenant(seed, "V154 failed " + UUID.randomUUID());
        TenantService tenantService = mock(TenantService.class);
        Tenant tenant = mock(Tenant.class);
        when(tenant.getId()).thenReturn(tenantId);
        when(tenantService.getActiveTenants()).thenReturn(List.of(tenant));
        telephony = mock(TelephonyAdapter.class);
        executor = new ScheduledCallbackExecutor(tenantService, callbackRepository, telephony,
                mock(UserService.class), mock(TenantTwilioConfigService.class), mock(CampaignContactRepository.class),
                mock(StringRedisTemplate.class), new LockSkipMetrics(new SimpleMeterRegistry()),
                realDialerService());
        ReflectionTestUtils.setField(executor, "batchSize", 10);
        ReflectionTestUtils.setField(executor, "defaultOutboundNumber", "+48000000000");
    }

    @AfterEach
    void cleanUp() {
        seed.update("DELETE FROM scheduled_callback WHERE tenant_id = ?", tenantId);
        seed.update("DELETE FROM campaign_contact WHERE tenant_id = ?", tenantId);
        seed.update("DELETE FROM campaign WHERE tenant_id = ?", tenantId);
    }

    /** Real "may have been placed" resolution (real SQL on real Postgres); the campaign has retry_delay 0. */
    private ProgressiveDialerService realDialerService() {
        CampaignRepository campaignRepository = mock(CampaignRepository.class);
        when(campaignRepository.findById(any(), any())).thenAnswer(inv -> java.util.Optional.of(
                Campaign.builder().campaignId(inv.getArgument(0)).tenantId(inv.getArgument(1)).name("c")
                        .maxAttempts(3).retryDelayMinutes(0).build()));
        return new ProgressiveDialerServiceImpl(campaignRepository, mock(CampaignAssignmentRepository.class),
                mock(CampaignContactRepository.class), mock(com.contactcenter.domain.contact.ContactService.class),
                mock(UserService.class), telephony, mock(StringRedisTemplate.class), seed,
                mock(TenantTwilioConfigService.class),
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(superPool),
                new LockSkipMetrics(new SimpleMeterRegistry()));
    }

    private UUID dueCallback() {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO scheduled_callback (callback_id, tenant_id, phone, scheduled_at, status) "
                + "VALUES (?, ?, '+48600000001', NOW() - INTERVAL '1 minute', 'PENDING')", id, tenantId);
        return id;
    }

    private String status(UUID id) {
        return seed.queryForObject("SELECT status FROM scheduled_callback WHERE callback_id = ?", String.class, id);
    }

    @Test
    @DisplayName("TelephonyException -> status FAILED w bazie")
    void telephonyErrorPersistsFailed() {
        UUID id = dueCallback();
        when(telephony.initiateCall(any(), any(), any(), any(), any(), any()))
                .thenThrow(new TelephonyAdapter.TelephonyException("Twilio API error"));

        executor.executeScheduledCallbacks();

        assertThat(status(id)).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("nieoczekiwany wyjatek po bramce -> status FAILED w bazie, nastepny callback realizowany")
    void unexpectedErrorPersistsFailedAndBatchContinues() {
        UUID first = dueCallback();
        UUID second = dueCallback();
        when(telephony.initiateCall(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("boom"));

        executor.executeScheduledCallbacks();

        assertThat(status(first)).isEqualTo("FAILED");
        assertThat(status(second)).as("the batch was not aborted").isEqualTo("FAILED");
    }

    @Test
    @DisplayName("BE-266 R1: nieznany wynik initiateCall dla callbacku kampanijnego -> callback FAILED, rekord NO_ANSWER/NOT_REACHED (nigdy CALLBACK/PENDING)")
    void unknownOutcomeOfCampaignCallbackNeverRedials() {
        UUID campaignId = UUID.randomUUID();
        seed.update("INSERT INTO campaign (campaign_id, tenant_id, name) VALUES (?, ?, ?)",
                campaignId, tenantId, "BE-266 " + campaignId);
        UUID retry = campaignRecord(campaignId, "+48600100001", 1);
        UUID exhausted = campaignRecord(campaignId, "+48600100002", 3);
        UUID cb1 = campaignCallback(campaignId, retry, "+48600100001");
        UUID cb2 = campaignCallback(campaignId, exhausted, "+48600100002");
        when(telephony.initiateCall(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("connect timeout"));

        executor.executeScheduledCallbacks();

        assertThat(status(cb1)).isEqualTo("FAILED");
        assertThat(status(cb2)).isEqualTo("FAILED");
        assertThat(seed.queryForMap("SELECT status, dialing_agent_id, next_attempt_at IS NOT NULL AS has_next "
                + "FROM campaign_contact WHERE record_id = ?", retry))
                .containsEntry("status", "NO_ANSWER").containsEntry("dialing_agent_id", null)
                .containsEntry("has_next", true);
        assertThat(seed.queryForObject("SELECT EXTRACT(EPOCH FROM (next_attempt_at - updated_at))::int "
                + "FROM campaign_contact WHERE record_id = ?", Integer.class, retry))
                .as("floor 5 min despite retry_delay 0").isEqualTo(300);
        assertThat(seed.queryForObject("SELECT status FROM campaign_contact WHERE record_id = ?", String.class,
                exhausted)).isEqualTo("NOT_REACHED");
    }

    private UUID campaignRecord(UUID campaignId, String phone, int attempts) {
        UUID id = UUID.randomUUID();
        // the state markAsDialingForCallback leaves: DIALING, no owner, attempt not incremented
        seed.update("INSERT INTO campaign_contact (record_id, campaign_id, tenant_id, phone, status, attempt_count, "
                + "last_attempt_at) VALUES (?, ?, ?, ?, 'DIALING', ?, NOW())", id, campaignId, tenantId, phone, attempts);
        return id;
    }

    private UUID campaignCallback(UUID campaignId, UUID recordId, String phone) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO scheduled_callback (callback_id, tenant_id, phone, scheduled_at, status, campaign_id, "
                + "campaign_contact_record_id) VALUES (?, ?, ?, NOW() - INTERVAL '1 minute', 'PENDING', ?, ?)",
                id, tenantId, phone, campaignId, recordId);
        return id;
    }
}
