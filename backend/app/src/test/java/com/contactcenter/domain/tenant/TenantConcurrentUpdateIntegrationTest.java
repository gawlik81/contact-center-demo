package com.contactcenter.domain.tenant;

import com.contactcenter.api.tenant.dto.TenantResourceLimitsDto;
import com.contactcenter.api.tenant.dto.TenantTwilioConfigRequest;
import com.contactcenter.api.tenant.dto.UpdateTenantRequest;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.mobiledevice.MobileDeviceRevoker;
import com.contactcenter.domain.retention.RetentionPolicyService;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.RealHibernateFixture;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * BE-465 on a REAL Hibernate + PostgreSQL: concurrent changes of different tenant settings must all persist. The
 * interleaving is forced, not timed: the first writer holds its transaction open (with the tenant already loaded)
 * while the second writer runs.
 */
@DisplayName("BE-465: równoczesne zapisy ustawień tenanta nie cofają się nawzajem")
class TenantConcurrentUpdateIntegrationTest {

    @Configuration
    @EnableJpaRepositories(basePackageClasses = TenantRepository.class)
    static class SpringDataConfig {
    }

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static TenantService service;
    private static TransactionTemplate outerTx;
    private static TransactionTemplate newTx;

    private UUID tenantId;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be465_tenant_role", new Class<?>[]{SpringDataConfig.class, TenantRowLock.class});
        seed = fx.seed();
        TenantServiceImpl impl = new TenantServiceImpl(fx.bean(TenantRepository.class),
                fx.bean(TenantRowLock.class),
                mock(WebSocketSessionTerminator.class), mock(TenantStatusGate.class),
                mock(RetentionPolicyService.class), mock(AuditLogService.class), event -> { },
                mock(MobileDeviceRevoker.class), (MeterRegistry) new SimpleMeterRegistry());
        PlatformTransactionManager txManager = fx.bean(PlatformTransactionManager.class);
        outerTx = new TransactionTemplate(txManager);
        newTx = new TransactionTemplate(txManager);
        newTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // the same @Transactional behaviour as in the application
        ProxyFactory proxy = new ProxyFactory(impl);
        proxy.addAdvice(new TransactionInterceptor((TransactionManager) txManager,
                new AnnotationTransactionAttributeSource()));
        service = (TenantService) proxy.getProxy();
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    @BeforeEach
    void setUp() {
        tenantId = fx.newTenant("BE-465");
        seed.update("UPDATE tenant SET config = CAST(? AS jsonb) WHERE tenant_id = ?",
                "{\"max_agents\": 100, \"max_queues\": 50, \"max_campaigns\": 20, \"big\": 9000000000, \"ratio\": 1.50, \"nested\": {\"a\": [1, 2]}}", tenantId);
        asSuperAdmin();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static void asSuperAdmin() {
        TenantContext.setUserRole("SUPER_ADMIN");
    }

    private String column(String expression) {
        return seed.queryForObject("SELECT " + expression + " FROM tenant WHERE tenant_id = ?", String.class, tenantId);
    }

    /** The first PATCH works on an entity loaded before the second PATCH committed. */
    private void interleaved(Runnable first, Runnable second) {
        outerTx.executeWithoutResult(status -> {
            service.findTenantEntity(tenantId).orElseThrow();
            newTx.executeWithoutResult(inner -> second.run());
            first.run();
        });
    }

    @Test
    @DisplayName("dwa PATCH-e różnych ustawień mobilnych są oba utrwalone")
    void differentColumnsBothPersist() {
        interleaved(
                () -> service.updateMobileRingTimeout(tenantId, 45),
                () -> service.updateMobilePresenceMaxSilence(tenantId, 90));

        assertThat(column("mobile_ring_timeout_seconds")).isEqualTo("45");
        assertThat(column("mobile_presence_max_silence_minutes")).isEqualTo("90");
    }

    @Test
    @DisplayName("aktualizacja tenanta (nazwa, flaga) nie cofa ustawienia mobilnego ani config")
    void generalUpdateKeepsOtherSettings() {
        String name = "BE-465 renamed " + UUID.randomUUID();
        interleaved(
                () -> service.updateTenant(tenantId, new UpdateTenantRequest(name, null, null, true, null)),
                () -> {
                    service.updateMobileAfterContactSeconds(tenantId, 120);
                    service.updateTenantConfig(tenantId, Map.of("email_enabled", true), Set.of());
                });

        assertThat(column("name")).isEqualTo(name);
        assertThat(column("ai_agents_enabled::text")).isEqualTo("true");
        assertThat(column("mobile_after_contact_seconds")).isEqualTo("120");
        assertThat(column("config->>'email_enabled'")).isEqualTo("true");
    }

    @Test
    @DisplayName("dwa zapisy do config: wcześniej wczytana encja jest odświeżana pod blokadą")
    void configMergeUsesCurrentRow() {
        interleaved(
                () -> service.updateTwilioConfig(tenantId, new TenantTwilioConfigRequest("+48123456789", null)),
                () -> service.updateTenantConfig(tenantId, Map.of("email_enabled", true), Set.of()));

        assertThat(column("config->>'twilio_phone_number'")).isEqualTo("+48123456789");
        assertThat(column("config->>'email_enabled'")).isEqualTo("true");
        assertThat(column("config->>'big'")).isEqualTo("9000000000");
    }

    @Test
    @DisplayName("PATCH limitów scala z aktualnym config, nie z wczytanym wcześniej")
    void limitsPathMergesCurrentRow() {
        interleaved(
                () -> service.updateTenant(tenantId,
                        new UpdateTenantRequest(null, null, new TenantResourceLimitsDto(7, 8, 9, null))),
                () -> service.updateTenantConfig(tenantId, Map.of("email_enabled", true), Set.of()));

        assertThat(column("config->>'email_enabled'")).isEqualTo("true");
        assertThat(column("config->>'max_agents'")).isEqualTo("7");
    }

    @Test
    @DisplayName("drugi zapis do config czeka na blokadę pierwszego i scala z jego wynikiem")
    void secondConfigWriterWaitsForTheFirst() {
        CompletableFuture<Void> second = outerTx.execute(status -> {
            service.updateTwilioConfig(tenantId, new TenantTwilioConfigRequest("+48123456789", null));
            CompletableFuture<Void> other = CompletableFuture.runAsync(
                    () -> service.updateTenantConfig(tenantId, Map.of("email_enabled", true), Set.of()));
            awaitLockWaiter();
            // a row referencing the tenant can still be inserted: the lock is FOR NO KEY UPDATE, not FOR UPDATE
            seed.queryForList("SELECT 1 FROM tenant WHERE tenant_id = ? FOR KEY SHARE NOWAIT", tenantId);
            return other;
        });
        second.orTimeout(10, TimeUnit.SECONDS).join();

        assertThat(column("config->>'twilio_phone_number'")).isEqualTo("+48123456789");
        assertThat(column("config->>'email_enabled'")).isEqualTo("true");
    }

    private static void awaitLockWaiter() {
        long deadline = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = seed.queryForObject(
                    "SELECT COUNT(*) FROM pg_stat_activity WHERE usename = 'be465_tenant_role' "
                            + "AND wait_event_type = 'Lock'", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("the second writer never waited for the row lock");
    }
}
