package com.contactcenter.domain.social;

import com.contactcenter.api.social.dto.SocialIntegrationDto;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.infrastructure.config.SocialWebhookProperties;
import com.contactcenter.infrastructure.json.JsonMappers;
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

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * BE-299 on a REAL PostgreSQL (Testcontainers + full Flyway chain incl. V155): the new columns map
 * ({@code ddl-auto: validate} equivalent), secrets are stored encrypted (never plaintext), are never
 * exposed by the DTO, and the webhook auth service resolves integrations cross-tenant.
 */
@DisplayName("Social webhook secrets - real DB (BE-299)")
class SocialWebhookSecretsIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static SocialIntegrationService service;
    private static SocialWebhookAuthService authService;
    private static SocialWebhookProperties properties;

    private UUID tenantA;
    private UUID tenantB;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        jdbc = new JdbcTemplate(pool);
        properties = new SocialWebhookProperties();
        ctx = JpaTestContext.create(
                pool,
                new Class<?>[]{SocialIntegration.class},
                new Class<?>[]{SocialIntegrationRepository.class, SocialIntegrationServiceImpl.class,
                        SocialWebhookAuthService.class},
                c -> {
                    c.getBeanFactory().registerSingleton("auditLogService", mock(AuditLogService.class));
                    c.getBeanFactory().registerSingleton("socialTokenEncryptionService",
                            new SocialTokenEncryptionService("integration-test-key"));
                    c.getBeanFactory().registerSingleton("socialWebhookProperties", properties);
                });
        service = ctx.getBean(SocialIntegrationService.class);
        authService = ctx.getBean(SocialWebhookAuthService.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @BeforeEach
    void setUp() {
        properties.setSignatureValidationEnabled(true);
        properties.setFacebookAppSecret("");
        properties.setInstagramAppSecret("");
        properties.setWhatsappAppSecret("");
        properties.setVerifyToken("");
        tenantA = PostgresTestDatabase.insertTenant(jdbc, "Tenant A - BE-299 " + UUID.randomUUID());
        tenantB = PostgresTestDatabase.insertTenant(jdbc, "Tenant B - BE-299 " + UUID.randomUUID());
        TenantContext.setTenantId(tenantA);
        TenantContext.setUserId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /**
     * Creates an integration through the REAL service/repository/Hibernate mapping (INSERT incl. the
     * native ENUM social_platform) - raw JDBC with CAST used to hide the enum-binding bug (BE-299 K1).
     */
    private UUID insertIntegration(UUID tenant, String platform, String pageId) {
        UUID previous = TenantContext.getTenantId();
        TenantContext.setTenantId(tenant);
        try {
            return service.saveIntegration(SocialPlatform.valueOf(platform), pageId, "x", "access-token", null, null)
                    .integrationId();
        } finally {
            TenantContext.setTenantId(previous);
        }
    }

    @Test
    @DisplayName("secrets are stored AES-GCM encrypted (no plaintext), DTO only exposes configured flags")
    void storedEncryptedAndNeverExposed() throws Exception {
        String pageId = "P-" + UUID.randomUUID();
        UUID id = insertIntegration(tenantA, "FACEBOOK", pageId);

        SocialIntegrationDto dto = service.updateWebhookSecrets(id, "super-secret-app-secret", "super-verify-token");

        assertThat(dto.appSecretConfigured()).isTrue();
        assertThat(dto.verifyTokenConfigured()).isTrue();
        String json = JsonMappers.legacy().writeValueAsString(dto);
        assertThat(json).doesNotContain("super-secret-app-secret").doesNotContain("super-verify-token");
        assertThat(dto.toString()).doesNotContain("super-secret-app-secret").doesNotContain("super-verify-token");

        byte[] appSecret = jdbc.queryForObject(
                "SELECT app_secret_encrypted FROM social_integration WHERE integration_id = ?", byte[].class, id);
        byte[] verifyToken = jdbc.queryForObject(
                "SELECT verify_token_encrypted FROM social_integration WHERE integration_id = ?", byte[].class, id);
        assertThat(appSecret).isNotNull();
        assertThat(new String(appSecret, StandardCharsets.ISO_8859_1)).doesNotContain("super-secret-app-secret");
        assertThat(new String(verifyToken, StandardCharsets.ISO_8859_1)).doesNotContain("super-verify-token");
    }

    @Test
    @DisplayName("null = unchanged, empty string = cleared")
    void nullKeepsEmptyClears() {
        UUID id = insertIntegration(tenantA, "FACEBOOK", "P-" + UUID.randomUUID());
        service.updateWebhookSecrets(id, "s1", "t1");

        SocialIntegrationDto afterNull = service.updateWebhookSecrets(id, null, "t2");
        assertThat(afterNull.appSecretConfigured()).isTrue();
        assertThat(afterNull.verifyTokenConfigured()).isTrue();

        SocialIntegrationDto cleared = service.updateWebhookSecrets(id, "", null);
        assertThat(cleared.appSecretConfigured()).isFalse();
        assertThat(cleared.verifyTokenConfigured()).isTrue();
    }

    @Test
    @DisplayName("another tenant's integration -> ResourceNotFoundException (RLS/tenant guard)")
    void otherTenantIntegrationNotFound() {
        UUID foreign = insertIntegration(tenantB, "FACEBOOK", "P-" + UUID.randomUUID());
        assertThatThrownBy(() -> service.updateWebhookSecrets(foreign, "s", "t"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("auth service: signature verified against the secret stored in DB (no tenant context needed)")
    void authAgainstDatabase() {
        String pageId = "P-" + UUID.randomUUID();
        UUID id = insertIntegration(tenantA, "INSTAGRAM", pageId);
        service.updateWebhookSecrets(id, "db-app-secret", "db-verify-token");
        TenantContext.clear(); // webhook thread has no JWT / tenant

        byte[] body = "{\"entry\":[{\"id\":\"x\"}]}".getBytes(StandardCharsets.UTF_8);
        assertThat(authService.authenticatePost(SocialPlatform.INSTAGRAM, body,
                MetaSignatureVerifier.computeHeader(body, "db-app-secret"), Set.of(pageId))).containsExactly(pageId);
        assertThat(authService.authenticatePost(SocialPlatform.INSTAGRAM, body,
                MetaSignatureVerifier.computeHeader(body, "other"), Set.of(pageId))).isEmpty();
        // platform mismatch: integration is INSTAGRAM, path says FACEBOOK
        assertThat(authService.authenticatePost(SocialPlatform.FACEBOOK, body,
                MetaSignatureVerifier.computeHeader(body, "db-app-secret"), Set.of(pageId))).isEmpty();

        assertThat(authService.verifySubscription(SocialPlatform.INSTAGRAM, "subscribe", "db-verify-token")).isTrue();
        assertThat(authService.verifySubscription(SocialPlatform.INSTAGRAM, "subscribe", "nope")).isFalse();
        assertThat(authService.verifySubscription(SocialPlatform.FACEBOOK, "subscribe", "db-verify-token")).isFalse();
    }

    @Test
    @DisplayName("existing integration with NULL secrets (pre-V155 rows) is rejected when validation is on")
    void nullSecretsRejected() {
        String pageId = "P-" + UUID.randomUUID();
        insertIntegration(tenantA, "WHATSAPP", pageId);
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertThat(authService.authenticatePost(SocialPlatform.WHATSAPP, body,
                MetaSignatureVerifier.computeHeader(body, "anything"), Set.of(pageId))).isEmpty();
    }
}
