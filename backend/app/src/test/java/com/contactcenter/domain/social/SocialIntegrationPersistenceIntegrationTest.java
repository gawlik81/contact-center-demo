package com.contactcenter.domain.social;

import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.infrastructure.config.SocialWebhookProperties;
import com.contactcenter.security.TenantContext;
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
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * BE-299 (K1): {@code SocialIntegration} persistence on a REAL PostgreSQL. {@code social_integration.platform}
 * is the native ENUM {@code social_platform}; without {@code @JdbcTypeCode(SqlTypes.NAMED_ENUM)} the INSERT
 * and every JPQL {@code platform = :p} lookup failed ("... is of type social_platform but expression is of
 * type character varying"), so no integration could be connected at all.
 */
@DisplayName("SocialIntegration persistence - native ENUM social_platform, real DB (BE-299)")
class SocialIntegrationPersistenceIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static SocialIntegrationService service;
    private static SocialIntegrationRepository repository;

    private UUID tenantA;
    private UUID tenantB;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        jdbc = new JdbcTemplate(pool);
        ctx = JpaTestContext.create(
                pool,
                new Class<?>[]{SocialIntegration.class},
                new Class<?>[]{SocialIntegrationRepository.class, SocialIntegrationServiceImpl.class},
                c -> {
                    c.getBeanFactory().registerSingleton("auditLogService", mock(AuditLogService.class));
                    c.getBeanFactory().registerSingleton("socialTokenEncryptionService",
                            new SocialTokenEncryptionService("persistence-test-key"));
                    c.getBeanFactory().registerSingleton("socialWebhookProperties", new SocialWebhookProperties());
                });
        service = ctx.getBean(SocialIntegrationService.class);
        repository = ctx.getBean(SocialIntegrationRepository.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        tenantA = PostgresTestDatabase.insertTenant(jdbc, "Tenant A - BE-299 persist " + UUID.randomUUID());
        tenantB = PostgresTestDatabase.insertTenant(jdbc, "Tenant B - BE-299 persist " + UUID.randomUUID());
        TenantContext.setTenantId(tenantA);
        TenantContext.setUserId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("saveIntegration: insert, then update in place (same tenant+platform+pageId), platform stored as ENUM")
    void insertThenUpdate() {
        String pageId = "PG-" + UUID.randomUUID();
        var created = service.saveIntegration(SocialPlatform.WHATSAPP, pageId, "First", "token-1", null, null);
        assertThat(created.integrationId()).isNotNull();
        assertThat(created.platform()).isEqualTo(SocialPlatform.WHATSAPP);

        var updated = service.saveIntegration(SocialPlatform.WHATSAPP, pageId, "Second", "token-2", null, null,
                "app-secret", "verify-token");
        assertThat(updated.integrationId()).isEqualTo(created.integrationId());
        assertThat(updated.displayName()).isEqualTo("Second");
        assertThat(updated.appSecretConfigured()).isTrue();
        assertThat(updated.verifyTokenConfigured()).isTrue();

        assertThat(jdbc.queryForObject("SELECT platform::text FROM social_integration WHERE integration_id = ?",
                String.class, created.integrationId())).isEqualTo("WHATSAPP");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM social_integration WHERE tenant_id = ? AND page_id = ?",
                Long.class, tenantA, pageId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("platform_config JSONB is stored as a JSON object (not a quoted string)")
    void platformConfigStoredAsJsonObject() {
        String pageId = "PG-" + UUID.randomUUID();
        var dto = service.saveIntegration(SocialPlatform.WHATSAPP, pageId, "W", "t", null,
                "{\"businessAccountId\":\"waba-1\"}");
        assertThat(jdbc.queryForObject(
                "SELECT platform_config->>'businessAccountId' FROM social_integration WHERE integration_id = ?",
                String.class, dto.integrationId())).isEqualTo("waba-1");
    }

    @Test
    @DisplayName("saveIntegration: (platform, pageId) owned by another tenant -> ConflictException (duplicate check)")
    void duplicateAcrossTenants() {
        String pageId = "PG-" + UUID.randomUUID();
        service.saveIntegration(SocialPlatform.FACEBOOK, pageId, "A", "t", null, null);

        TenantContext.setTenantId(tenantB);
        assertThatThrownBy(() -> service.saveIntegration(SocialPlatform.FACEBOOK, pageId, "B", "t", null, null))
                .isInstanceOf(ConflictException.class);
        // the same pageId on ANOTHER platform is a different integration
        assertThat(service.saveIntegration(SocialPlatform.INSTAGRAM, pageId, "B-ig", "t", null, null)
                .integrationId()).isNotNull();
    }

    @Test
    @DisplayName("JPQL lookups with the platform enum parameter work (tenant-scoped and cross-tenant)")
    void jpqlLookups() {
        String pageId = "PG-" + UUID.randomUUID();
        var created = service.saveIntegration(SocialPlatform.INSTAGRAM, pageId, "IG", "t", null, null,
                null, "vt-ig");

        assertThat(repository.findByTenantIdAndPlatform(tenantA, SocialPlatform.INSTAGRAM))
                .extracting(SocialIntegration::getIntegrationId).contains(created.integrationId());
        assertThat(repository.findByTenantIdAndPlatform(tenantA, SocialPlatform.FACEBOOK))
                .extracting(SocialIntegration::getPageId).doesNotContain(pageId);
        assertThat(repository.findByTenantIdAndPlatformAndPageId(tenantA, SocialPlatform.INSTAGRAM, pageId)).isPresent();
        assertThat(repository.existsByPlatformAndPageIdAndTenantIdNot(SocialPlatform.INSTAGRAM, pageId, tenantB)).isTrue();
        assertThat(repository.existsByPlatformAndPageIdAndTenantIdNot(SocialPlatform.INSTAGRAM, pageId, tenantA)).isFalse();

        TenantContext.clear(); // webhook thread: no tenant
        assertThat(repository.findByPlatformAndPageId(SocialPlatform.INSTAGRAM, pageId)).isPresent();
        assertThat(repository.findByPlatformAndPageId(SocialPlatform.FACEBOOK, pageId)).isEmpty();
        List<SocialIntegration> in = repository.findAllByPlatformAndPageIdIn(
                SocialPlatform.INSTAGRAM, List.of(pageId, "missing"));
        assertThat(in).extracting(SocialIntegration::getPageId).containsExactly(pageId);
        assertThat(repository.findAllByPlatformAndPageIdIn(SocialPlatform.INSTAGRAM, List.of())).isEmpty();
        assertThat(repository.findAllByPlatformWithVerifyToken(SocialPlatform.INSTAGRAM))
                .extracting(SocialIntegration::getPageId).contains(pageId);
        assertThat(repository.findAllByPlatformWithVerifyToken(SocialPlatform.FACEBOOK))
                .extracting(SocialIntegration::getPageId).doesNotContain(pageId);
    }
}
