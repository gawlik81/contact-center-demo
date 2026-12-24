package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.tenant.PushCredentialService;
import com.contactcenter.domain.tenant.PushCredentialService.FcmCredentialRef;
import com.contactcenter.domain.tenant.ResolvedTwilioAccount;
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
import org.springframework.security.access.AccessDeniedException;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-352 on a REAL PostgreSQL under a role without BYPASSRLS: the Voice token is issued only for an ACTIVE, LIVE device
 * of the caller bound to the caller's session family. Twilio credentials are a stub (fake keys; no Twilio call).
 */
@DisplayName("MobileVoiceTokenService (BE-352, prawdziwa baza + RLS)")
class MobileVoiceTokenIntegrationTest {

    private static final String ROLE = "cc_be352_voice_token";
    private static final String NAME = "Tenant BE-352 ";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static AnnotationConfigApplicationContext ctx;
    private static MobileDeviceServiceImpl devices;
    private static MobileVoiceTokenService tokens;

    private UUID tenant;
    private UUID agent;
    private UUID installation;
    private UUID sid;

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        owner = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(owner, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 10);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{AgentMobileDevice.class},
                new Class<?>[]{AgentMobileDeviceRepository.class}, c -> c.registerBean("mobileDeviceService",
                        MobileDeviceServiceImpl.class, () -> new MobileDeviceServiceImpl(
                                c.getBean(AgentMobileDeviceRepository.class), mock(VoiceEndpointEventPublisher.class),
                                Duration.ofSeconds(60),
                                Duration.ofDays(90), Duration.ofDays(30), Duration.ofDays(7), java.time.Clock.systemUTC())));
        devices = ctx.getBean(MobileDeviceServiceImpl.class);
        PushCredentialService credentials = mock(PushCredentialService.class);
        ResolvedTwilioAccount account = new ResolvedTwilioAccount(ResolvedTwilioAccount.Source.TENANT,
                "ACfake00000000000000000000000000aa", null, "SKfake00000000000000000000000000bb",
                "fake-key-secret-fake-key-secret-1234", "APfake000000000000000000000000dd",
                "CRfake00000000000000000000000000cc", Instant.now());
        when(credentials.requireFcmCredential(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new FcmCredentialRef("CRfake00000000000000000000000000cc", account));
        tokens = new MobileVoiceTokenService(devices, credentials, new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        tenant = PostgresTestDatabase.insertTenant(owner, NAME + UUID.randomUUID());
        owner.update("UPDATE tenant SET mobile_app_enabled = true WHERE tenant_id = ?", tenant);
        agent = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                agent, tenant, "be352-" + agent + "@example.test", "x".repeat(60));
        installation = UUID.randomUUID();
        sid = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        owner.update("""
                INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, session_id)
                VALUES (?, ?, ?, ?, now() + interval '7 days', false, ?)""", tokenId, agent, tenant, "t-" + tokenId, sid);
        devices.register(new RegisterMobileDeviceCommand(tenant, agent, installation, "ANDROID", sid, "1", "14", "Pixel"));
    }

    @AfterEach
    void cleanUp() {
        owner.update("DELETE FROM agent_mobile_device WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)",
                NAME + "%");
        owner.update("DELETE FROM refresh_token WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)",
                NAME + "%");
        owner.update("DELETE FROM app_user WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)",
                NAME + "%");
    }

    @Test
    @DisplayName("żywe, własne urządzenie powiązane z sesją: token z identity z wiersza urządzenia")
    void issuesForLiveDevice() {
        var issued = tokens.issue(tenant, agent, sid, installation, "ANDROID");
        assertThat(issued.identity()).isEqualTo(MobileVoiceIdentity.generate(agent, installation));
        assertThat(issued.token()).isNotBlank();
    }

    @Test
    @DisplayName("inna rodzina sesji (np. sesja web): odmowa")
    void otherSession() {
        assertThatThrownBy(() -> tokens.issue(tenant, agent, UUID.randomUUID(), installation, "ANDROID"))
                .isInstanceOfSatisfying(com.contactcenter.domain.exception.MobileAccessDeniedException.class,
                        e -> assertThat(e.getCode()).isEqualTo(com.contactcenter.domain.exception.MobileAccessDeniedException.Code.MOBILE_DEVICE_SESSION_MISMATCH));
    }

    @Test
    @DisplayName("urządzenie wyrejestrowane (unieważnione): odmowa")
    void revokedDevice() {
        devices.unregister(tenant, agent, installation);
        assertThatThrownBy(() -> tokens.issue(tenant, agent, sid, installation, "ANDROID"))
                .isInstanceOfSatisfying(com.contactcenter.domain.exception.MobileAccessDeniedException.class,
                        e -> assertThat(e.getCode()).isEqualTo(com.contactcenter.domain.exception.MobileAccessDeniedException.Code.MOBILE_DEVICE_NOT_ACTIVE));
    }

    @Test
    @DisplayName("martwa rodzina refresh (bez haka): odmowa")
    void deadRefreshFamily() {
        owner.update("UPDATE refresh_token SET is_revoked = true WHERE session_id = ?", sid);
        assertThatThrownBy(() -> tokens.issue(tenant, agent, sid, installation, "ANDROID"))
                .isInstanceOfSatisfying(com.contactcenter.domain.exception.MobileAccessDeniedException.class,
                        e -> assertThat(e.getCode()).isEqualTo(com.contactcenter.domain.exception.MobileAccessDeniedException.Code.MOBILE_DEVICE_NOT_ACTIVE));
    }

    @Test
    @DisplayName("cudze installationId (inny agent tego samego tenanta): odmowa")
    void foreignInstallation() {
        UUID other = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                other, tenant, "be352-" + other + "@example.test", "x".repeat(60));
        assertThatThrownBy(() -> tokens.issue(tenant, other, sid, installation, "ANDROID"))
                .isInstanceOfSatisfying(com.contactcenter.domain.exception.MobileAccessDeniedException.class,
                        e -> assertThat(e.getCode()).isEqualTo(com.contactcenter.domain.exception.MobileAccessDeniedException.Code.MOBILE_DEVICE_NOT_ACTIVE));
    }

    @Test
    @DisplayName("tenant z wyłączoną aplikacją mobilną: odmowa")
    void appDisabled() {
        owner.update("UPDATE tenant SET mobile_app_enabled = false WHERE tenant_id = ?", tenant);
        assertThatThrownBy(() -> tokens.issue(tenant, agent, sid, installation, "ANDROID"))
                .isInstanceOfSatisfying(com.contactcenter.domain.exception.MobileAccessDeniedException.class,
                        e -> assertThat(e.getCode()).isEqualTo(com.contactcenter.domain.exception.MobileAccessDeniedException.Code.MOBILE_APP_DISABLED));
    }
}
