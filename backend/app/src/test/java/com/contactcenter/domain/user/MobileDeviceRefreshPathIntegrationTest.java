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
 * BE-350 (review DB-125, M1): the public refresh path has NO {@code TenantContext}. Under a role without BYPASSRLS the
 * real {@code AuthServiceImpl.refresh} still reaches {@code agent_mobile_device}: a refused refresh of a dead family
 * revokes the device bound to it (tenant taken from the token owner), a refresh of a living family works and keeps the
 * device valid. The mobile TTL extension itself belongs to BE-354, which reads the binding through
 * {@link MobileDeviceService#isSessionBoundToActiveDevice}.
 */
@DisplayName("BE-350: refresh bez TenantContext pod rolą bez BYPASSRLS a urządzenie mobilne")
class MobileDeviceRefreshPathIntegrationTest {

    private static final String ROLE = "cc_be350_refresh";
    private static final String NAME = "Tenant BE-350 refresh ";

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static AnnotationConfigApplicationContext ctx;
    private static AuthService authService;
    private static MobileDeviceService devices;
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
                    java.time.Duration.ofDays(90), java.time.Duration.ofDays(30), java.time.Duration.ofSeconds(3600), java.time.Clock.systemUTC());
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
                agent, tenant, "be350r-" + agent + "@example.test", "h".repeat(60));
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

    private void registerDevice() {
        // inserted directly: the family may already be dead (register now refuses a dead family), that is the point
        owner.update("INSERT INTO agent_mobile_device (tenant_id, user_id, installation_id, platform, voice_identity, "
                + "auth_session_id) VALUES (?, ?, ?, 'ANDROID', ?, ?)", tenant, agent, installation,
                "agent_" + agent.toString().replace("-", "") + "_" + installation.toString().substring(0, 8), sid);
        owner.update("UPDATE app_user SET voice_endpoint = 'MOBILE' WHERE user_id = ?", agent);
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

    @Test
    @DisplayName("refresh martwej rodziny (wygasły token) bez TenantContext: 401 i urządzenie unieważnione, kanał WEB")
    void refusedRefreshOfDeadFamilyRevokesDevice() throws Exception {
        String expired = refreshRow(false, "-1 minute");
        registerDevice();

        assertThatThrownBy(() -> withoutContext(() -> authService.refresh(new RefreshRequest(expired))))
                .hasRootCauseInstanceOf(InvalidTokenException.class);

        assertThat(owner.queryForObject("SELECT revoke_reason FROM agent_mobile_device WHERE user_id = ?", String.class,
                agent)).isEqualTo("SESSION_ENDED");
        assertThat(owner.queryForObject("SELECT voice_endpoint FROM app_user WHERE user_id = ?", String.class, agent))
                .isEqualTo("WEB");
    }

    @Test
    @DisplayName("powtórka starego (zrotowanego) tokenu przy żywej rodzinie: 401, ale urządzenie zostaje ważne")
    void replayOfRotatedTokenKeepsDevice() throws Exception {
        String rotatedOut = refreshRow(true, "1 hour");
        refreshRow(false, "1 hour");                          // the live row of the same family
        registerDevice();

        assertThatThrownBy(() -> withoutContext(() -> authService.refresh(new RefreshRequest(rotatedOut))))
                .hasRootCauseInstanceOf(InvalidTokenException.class);

        assertThat(devices.findActiveDevice(tenant, agent)).isPresent();
        assertThat(owner.queryForObject("SELECT revoked_at IS NULL FROM agent_mobile_device WHERE user_id = ?",
                Boolean.class, agent)).isTrue();
    }

    @Test
    @DisplayName("refresh żywej rodziny bez TenantContext działa pod rolą bez BYPASSRLS, a urządzenie zostaje związane z rodziną")
    void successfulRefreshKeepsDeviceBound() throws Exception {
        String live = refreshRow(false, "1 hour");
        registerDevice();

        var response = withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(response.accessToken()).isEqualTo("access");
        assertThat(withoutContext(() -> devices.isSessionBoundToActiveDevice(tenant, agent, sid))).isTrue();
        assertThat(withoutContext(() -> devices.findActiveDevice(tenant, agent))).isPresent();
        assertThat(owner.queryForObject("SELECT count(*) FROM refresh_token WHERE user_id = ? AND is_revoked = FALSE",
                Integer.class, agent)).as("the rotated row of the same family").isEqualTo(1);
    }
}
