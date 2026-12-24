package com.contactcenter.domain.user;

import com.contactcenter.api.auth.dto.RefreshRequest;
import com.contactcenter.domain.mobiledevice.MobileDeviceRevoker;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.RegisterMobileDeviceCommand;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.persistence.TenantGuc;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.JwtService;
import com.contactcenter.security.LoginRateLimiter;
import com.contactcenter.security.MfaService;
import com.contactcenter.security.PendingLoginTracker;
import com.contactcenter.security.TenantContext;
import com.contactcenter.security.TokenBlacklistService;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-354: TTL of the refresh family bound to an active mobile device, on the public refresh path WITHOUT
 * {@code TenantContext}, under a role WITHOUT BYPASSRLS (FORCE RLS on {@code agent_mobile_device}: a binding read
 * without the tenant variable would see 0 rows and the TTL would silently stay at the web value).
 */
@DisplayName("BE-354: TTL sesji mobilnej przy rotacji refresh bez TenantContext pod rolą bez BYPASSRLS")
class MobileSessionTtlIntegrationTest {

    private static final String ROLE = "cc_be354_ttl";
    private static final String NAME = "Tenant BE-354 ttl ";

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static AnnotationConfigApplicationContext ctx;
    private static AuthService authService;
    private static MobileDeviceService devices;
    private static final java.time.Duration MOBILE_TTL = java.time.Duration.ofDays(30);
    private static final java.time.Duration WEB_TTL = java.time.Duration.ofSeconds(3600);
    private static final AtomicInteger SEQ = new AtomicInteger();

    private UUID tenant;
    private UUID agent;
    private UUID installation;
    private UUID sid;

    @BeforeAll
    static void start() throws Exception {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        owner = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(owner, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 8);

        JwtService jwtService = mock(JwtService.class);
        when(jwtService.issueAccessToken(any(), any(), anyBoolean(), any(), any())).thenReturn("access");
        when(jwtService.generateRefreshTokenValue()).thenAnswer(inv -> "rt-" + UUID.randomUUID());
        when(jwtService.refreshTokenExpiresAt()).thenAnswer(inv -> Instant.now().plusSeconds(3600));
        when(jwtService.getAccessTokenTtlSeconds()).thenReturn(900L);
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.findTenantEntity(any()))
                .thenReturn(Optional.of(Tenant.builder().id(UUID.randomUUID()).name("T").build()));

        Class<?> repositoryClass = Class.forName("com.contactcenter.domain.mobiledevice.AgentMobileDeviceRepository");
        Class<?> serviceClass = Class.forName("com.contactcenter.domain.mobiledevice.MobileDeviceServiceImpl");
        ctx = JpaTestContext.create(restrictedPool,
                new Class<?>[]{AppUser.class, RefreshToken.class,
                        com.contactcenter.domain.mobiledevice.AgentMobileDevice.class},
                new Class<?>[]{NoOpConfig.class, TenantGuc.class, repositoryClass}, c -> {
                    c.registerBean("mobileDeviceService", (Class<Object>) serviceClass, () -> newService(c, repositoryClass,
                            serviceClass));
                    EntityManagerFactory emf = c.getBeanFactory().getBean(EntityManagerFactory.class);
                    JpaRepositoryFactory factory = new JpaRepositoryFactory(
                            SharedEntityManagerCreator.createSharedEntityManager(emf));
                    AppUserRepository users = factory.getRepository(AppUserRepository.class);
                    RefreshTokenRepository tokens = factory.getRepository(RefreshTokenRepository.class);
                    c.registerBean("authService", AuthServiceImpl.class, () -> {
                        AuthServiceImpl service = new AuthServiceImpl(mock(org.springframework.security.authentication
                                .AuthenticationManager.class), jwtService, mock(JwtParser.class),
                                mock(TokenBlacklistService.class), mock(MfaService.class), users, tokens, tenantService,
                                mock(PasswordEncoder.class), mock(LoginRateLimiter.class), mock(UserService.class),
                                mock(PendingLoginTracker.class),
                                mock(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class),
                                mock(com.contactcenter.domain.tenant.TenantStatusGate.class),
                                new SimpleMeterRegistry(), mock(com.contactcenter.security.MfaAttemptLimiter.class),
                                c.getBean(TenantGuc.class), (MobileDeviceService) c.getBean("mobileDeviceService"));
                        ReflectionTestUtils.setField(service, "mobileDeviceRevoker",
                                (MobileDeviceRevoker) c.getBean("mobileDeviceService"));
                        return service;
                    });
                });
        authService = ctx.getBean(AuthService.class);
        devices = (MobileDeviceService) ctx.getBean("mobileDeviceService");
    }

    private static Object newService(AnnotationConfigApplicationContext c, Class<?> repositoryClass,
                                     Class<?> serviceClass) {
        try {
            // package-private publisher of VOICE_ENDPOINT_CHANGED (BE-353): not under test here, so a mock
            Class<?> publisherClass = Class.forName(
                    "com.contactcenter.domain.mobiledevice.VoiceEndpointEventPublisher");
            var ctor = serviceClass.getDeclaredConstructor(repositoryClass, publisherClass,
                    java.time.Duration.class, java.time.Duration.class, java.time.Duration.class,
                    java.time.Duration.class, java.time.Clock.class);
            ctor.setAccessible(true);
            return ctor.newInstance(c.getBean(repositoryClass), mock(publisherClass), java.time.Duration.ofSeconds(60),
                    java.time.Duration.ofDays(90), MOBILE_TTL, java.time.Duration.ofSeconds(3600), java.time.Clock.systemUTC());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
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
        owner.update("UPDATE tenant SET mobile_app_enabled = TRUE WHERE tenant_id = ?", tenant);
        agent = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                agent, tenant, "be354-" + agent + "@example.test", "h".repeat(60));
        installation = UUID.randomUUID();
        sid = UUID.randomUUID();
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

    private String refreshRow(boolean revoked, String expiresIn) {
        String value = "rt-" + UUID.randomUUID() + "-" + SEQ.incrementAndGet();
        owner.update("INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, expires_at, is_revoked, "
                + "session_id) VALUES (?, ?, ?, ?, now() + ?::interval, ?, ?)", UUID.randomUUID(), agent, tenant, value,
                expiresIn, revoked, sid);
        return value;
    }

    private void bindDevice(boolean revoked) {
        owner.update("INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity, "
                + "auth_session_id, revoked_at, revoke_reason) VALUES (?, ?, ?, 'ANDROID', ?, ?, "
                + (revoked ? "now(), 'UNREGISTERED'" : "NULL, NULL") + ")", tenant, agent, installation,
                "agent_" + agent.toString().replace("-", "") + "_" + installation.toString().substring(0, 8), sid);
    }

    private static <T> T withoutContext(Callable<T> work) throws Exception {
        ExecutorService single = Executors.newSingleThreadExecutor();
        try {
            return single.submit(() -> {
                assertThat(TenantContext.getTenantIdOrNull()).as("public refresh path: no TenantContext").isNull();
                return work.call();
            }).get(20, TimeUnit.SECONDS);
        } finally {
            single.shutdownNow();
        }
    }

    /** Seconds from now to the expiry of the single live row of the family. */
    private long liveRowTtlSeconds() {
        return owner.queryForObject("SELECT extract(epoch FROM (expires_at - now()))::bigint FROM refresh_token "
                + "WHERE user_id = ? AND is_revoked = FALSE", Long.class, agent);
    }

    @Test
    @DisplayName("refresh bez TenantContext przedłuża TTL rodziny związanej z aktywnym urządzeniem do 30 dni (rola bez BYPASSRLS)")
    void refreshWithoutTenantContextExtendsTheTtl() throws Exception {
        String live = refreshRow(false, "1 hour");
        bindDevice(false);

        withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(liveRowTtlSeconds()).isBetween(MOBILE_TTL.toSeconds() - 120, MOBILE_TTL.toSeconds());
    }

    @Test
    @DisplayName("sesja przesuwna: kolejne rotacje znowu wystawiają pełne 30 dni")
    void everyRotationIssuesFullMobileTtl() throws Exception {
        String live = refreshRow(false, "1 hour");
        bindDevice(false);
        owner.update("UPDATE refresh_token SET expires_at = now() + interval '2 days' WHERE token_hash = ?", live);

        withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(liveRowTtlSeconds()).isGreaterThan(MOBILE_TTL.toSeconds() - 120);
    }

    @Test
    @DisplayName("rodzina webowa (brak urządzenia) zostaje przy TTL web")
    void webFamilyKeepsWebTtl() throws Exception {
        String live = refreshRow(false, "1 hour");

        withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(liveRowTtlSeconds()).isBetween(WEB_TTL.toSeconds() - 120, WEB_TTL.toSeconds());
    }

    @Test
    @DisplayName("unieważnione urządzenie: rotacja wraca do TTL web, bez przedłużenia")
    void revokedDeviceGetsNoExtension() throws Exception {
        String live = refreshRow(false, "1 hour");
        bindDevice(true);

        withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(liveRowTtlSeconds()).isBetween(WEB_TTL.toSeconds() - 120, WEB_TTL.toSeconds());
    }

    @Test
    @DisplayName("urządzenie innej rodziny nie przedłuża tej rodziny")
    void deviceBoundToAnotherFamilyDoesNotExtend() throws Exception {
        String live = refreshRow(false, "1 hour");
        bindDevice(false);
        owner.update("UPDATE agent_mobile_device SET auth_session_id = ? WHERE user_id = ?", UUID.randomUUID(), agent);

        withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(liveRowTtlSeconds()).isLessThanOrEqualTo(WEB_TTL.toSeconds());
    }

    @Test
    @DisplayName("rejestracja urządzenia przedłuża żywy wiersz rodziny (bez TenantContext), nie rusza unieważnionych ani dłuższych")
    void registrationExtendsTheLiveRowOnly() throws Exception {
        refreshRow(false, "1 hour");
        refreshRow(true, "1 hour");                  // revoked rows of the family are not touched
        owner.update("UPDATE refresh_token SET expires_at = now() + interval '90 days' WHERE token_hash = ?",
                refreshRow(false, "1 hour"));        // already longer: never lowered

        withoutContext(() -> devices.register(new RegisterMobileDeviceCommand(tenant, agent, installation, "ANDROID",
                sid, "1.0", "14", "Pixel")));

        assertThat(owner.queryForList("SELECT extract(epoch FROM (expires_at - now()))::bigint FROM refresh_token "
                + "WHERE user_id = ? AND is_revoked = FALSE ORDER BY expires_at", Long.class, agent))
                .hasSize(2).satisfiesExactly(
                        first -> assertThat(first).isBetween(MOBILE_TTL.toSeconds() - 120, MOBILE_TTL.toSeconds()),
                        second -> assertThat(second).isGreaterThan(80L * 24 * 3600));
        assertThat(owner.queryForObject("SELECT max(extract(epoch FROM (expires_at - now())))::bigint FROM "
                + "refresh_token WHERE user_id = ? AND is_revoked = TRUE", Long.class, agent))
                .isLessThanOrEqualTo(WEB_TTL.toSeconds());
    }
}
