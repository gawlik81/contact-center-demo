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
 * BE-406: rotation grace window of the refresh token, on the public refresh path WITHOUT
 * {@code TenantContext}, under a role WITHOUT BYPASSRLS (FORCE RLS on {@code agent_mobile_device}: a binding read
 * without the tenant variable would see 0 rows and the TTL would silently stay at the web value).
 */
@DisplayName("BE-406: okno tolerancji rotacji refresh bez TenantContext pod rolą bez BYPASSRLS")
class RefreshRotationGraceIntegrationTest {

    private static final String ROLE = "cc_be406_grace";
    private static final String NAME = "Tenant BE-406 grace ";

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate owner;
    private static AnnotationConfigApplicationContext ctx;
    private static AuthService authService;
    private static SimpleMeterRegistry meters;
    private static MutableClock clock;
    private static JwtParser jwtParser;
    private static AuthServiceImpl serviceInstance;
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

        meters = new SimpleMeterRegistry();
        clock = new MutableClock();
        jwtParser = mock(JwtParser.class);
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
                                .AuthenticationManager.class), jwtService, jwtParser,
                                mock(TokenBlacklistService.class), mock(MfaService.class), users, tokens, tenantService,
                                mock(PasswordEncoder.class), mock(LoginRateLimiter.class), mock(UserService.class),
                                mock(PendingLoginTracker.class),
                                mock(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class),
                                mock(com.contactcenter.domain.tenant.TenantStatusGate.class),
                                meters, mock(com.contactcenter.security.MfaAttemptLimiter.class),
                                c.getBean(TenantGuc.class), (MobileDeviceService) c.getBean("mobileDeviceService"));
                        serviceInstance = service;
                        ReflectionTestUtils.setField(service, "clock", clock);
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

    /** Controlled clock of the rotation timestamp and the grace window. */
    static final class MutableClock extends java.time.Clock {
        private volatile Instant now = Instant.now();

        void advance(java.time.Duration d) {
            now = now.plus(d);
        }

        void reset() {
            now = Instant.now();
        }

        @Override public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
        }

        @Override public java.time.Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override public Instant instant() {
            return now;
        }
    }

    @BeforeEach
    void setUp() {
        clock.reset();
        TenantContext.clear();
        tenant = PostgresTestDatabase.insertTenant(owner, NAME + UUID.randomUUID());
        owner.update("UPDATE tenant SET mobile_app_enabled = TRUE WHERE tenant_id = ?", tenant);
        agent = UUID.randomUUID();
        owner.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                agent, tenant, "be406-" + agent + "@example.test", "h".repeat(60));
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

    private long rowCount() {
        return owner.queryForObject("SELECT count(*) FROM refresh_token WHERE user_id = ?", Long.class, agent);
    }

    private double graceHits() {
        var c = meters.find(AuthServiceImpl.METRIC_REFRESH_GRACE_HIT).counter();
        return c == null ? 0 : c.count();
    }

    private String refresh(String token) throws Exception {
        return withoutContext(() -> authService.refresh(new RefreshRequest(token))).refreshToken();
    }

    private void expectRefused(String token) {
        assertThatThrownBy(() -> withoutContext(() -> authService.refresh(new RefreshRequest(token))))
                .hasRootCauseInstanceOf(InvalidTokenException.class);
    }

    @Test
    @DisplayName("rotacja, odpowiedź zgubiona, ponowienie w oknie: ten sam następca, bez drugiej rotacji i bez przesunięcia TTL")
    void retryWithinWindowReturnsTheSameSuccessor() throws Exception {
        String live = refreshRow(false, "1 hour");
        bindDevice(false);

        String successor = refresh(live);
        long rowsAfterRotation = rowCount();
        Instant successorExpiry = owner.queryForObject("SELECT expires_at FROM refresh_token WHERE token_hash = ?",
                Instant.class, successor);
        clock.advance(java.time.Duration.ofSeconds(30));
        double hitsBefore = graceHits();

        var replay = withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(replay.refreshToken()).isEqualTo(successor);
        assertThat(replay.accessToken()).isEqualTo("access");
        assertThat(rowCount()).as("no second rotation").isEqualTo(rowsAfterRotation).isEqualTo(2);
        assertThat(owner.queryForObject("SELECT expires_at FROM refresh_token WHERE token_hash = ?", Instant.class,
                successor)).as("successor expiry untouched").isEqualTo(successorExpiry);
        assertThat(graceHits()).isEqualTo(hitsBefore + 1);
        assertThat(owner.queryForObject("SELECT replaced_by_id IS NOT NULL AND rotated_at IS NOT NULL FROM refresh_token "
                + "WHERE token_hash = ?", Boolean.class, live)).isTrue();
        // the grace response can be rotated normally afterwards (the client now holds the successor)
        assertThat(refresh(successor)).isNotEqualTo(successor);
    }

    @Test
    @DisplayName("po oknie: 401 jak dotąd, bez nowego następcy, urządzenie żywej rodziny nietknięte")
    void retryAfterWindowIsRefusedAsToday() throws Exception {
        String live = refreshRow(false, "1 hour");
        bindDevice(false);
        refresh(live);
        long rows = rowCount();
        clock.advance(java.time.Duration.ofSeconds(61));
        double hitsBefore = graceHits();

        expectRefused(live);

        assertThat(rowCount()).isEqualTo(rows);
        assertThat(graceHits()).isEqualTo(hitsBefore);
        assertThat(owner.queryForObject("SELECT revoked_at IS NULL FROM agent_mobile_device WHERE user_id = ?",
                Boolean.class, agent)).as("family of the live successor is alive: device untouched").isTrue();
    }

    @Test
    @DisplayName("okno wyłączone (0): zawsze 401")
    void zeroGraceDisablesTheWindow() throws Exception {
        String live = refreshRow(false, "1 hour");
        refresh(live);
        ReflectionTestUtils.setField(serviceInstance, "rotationGrace", java.time.Duration.ZERO);
        try {
            expectRefused(live);
        } finally {
            ReflectionTestUtils.setField(serviceInstance, "rotationGrace", java.time.Duration.ofSeconds(60));
        }
    }

    @Test
    @DisplayName("wiersz tylko unieważniony (bez rotated_at: wylogowanie, limit, sprzed V173) nie dostaje okna")
    void revokedButNotRotatedRowGetsNoGrace() throws Exception {
        String revoked = refreshRow(true, "1 hour");
        refreshRow(false, "1 hour"); // a live row of the family must not leak out as a "successor"

        expectRefused(revoked);
    }

    @Test
    @DisplayName("następca unieważniony (wylogowanie rodziny / reset / dezaktywacja / MOBILE_APP_DISABLED): brak okna")
    void revokedSuccessorGetsNoGrace() throws Exception {
        for (String how : new String[]{"logout-sql", "revokeAll", "device-endsession"}) {
            setUp();
            String live = refreshRow(false, "1 hour");
            bindDevice(false);
            String successor = refresh(live);
            switch (how) {
                case "logout-sql" -> owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE token_hash = ?",
                        successor);
                case "revokeAll" -> owner.update("UPDATE refresh_token SET is_revoked = TRUE WHERE user_id = ? "
                        + "AND is_revoked = FALSE", agent);
                default -> withoutContext(() -> ((MobileDeviceRevoker) devices).revokeDevicesOfTenantMobileAppDisabled(tenant));
            }
            long rows = rowCount();

            expectRefused(live);

            assertThat(rowCount()).as(how).isEqualTo(rows);
            cleanUp();
        }
    }

    @Test
    @DisplayName("następca wygasły albo już obrócony: brak okna")
    void expiredOrRotatedSuccessorGetsNoGrace() throws Exception {
        String live = refreshRow(false, "1 hour");
        String successor = refresh(live);
        owner.update("UPDATE refresh_token SET expires_at = now() - interval '1 second' WHERE token_hash = ?", successor);
        expectRefused(live);

        setUp();
        String live2 = refreshRow(false, "1 hour");
        String s1 = refresh(live2);
        refresh(s1); // the successor was rotated again: only the newest token is alive
        expectRefused(live2);
    }

    @Test
    @DisplayName("konto MFA: odpowiedź z okna ma ten sam stan pending co rotacja (mfaRequired)")
    void graceKeepsPendingMfaSemantics() throws Exception {
        owner.update("UPDATE app_user SET mfa_enabled = TRUE WHERE user_id = ?", agent);
        String live = refreshRow(false, "1 hour");

        var first = withoutContext(() -> authService.refresh(new RefreshRequest(live)));
        var replay = withoutContext(() -> authService.refresh(new RefreshRequest(live)));

        assertThat(first.mfaRequired()).isTrue();
        assertThat(replay.mfaRequired()).isTrue();
        assertThat(replay.refreshToken()).isEqualTo(first.refreshToken());
    }

    @Test
    @DisplayName("konto nieaktywne: okno nie omija bramki (DisabledException)")
    void inactiveUserIsNotServedFromGrace() throws Exception {
        String live = refreshRow(false, "1 hour");
        refresh(live);
        owner.update("UPDATE app_user SET is_active = FALSE WHERE user_id = ?", agent);

        assertThatThrownBy(() -> withoutContext(() -> authService.refresh(new RefreshRequest(live))))
                .hasRootCauseInstanceOf(org.springframework.security.authentication.DisabledException.class);
    }

    @Test
    @DisplayName("dwa równoległe ponowienia tego samego starego tokenu dostają tego samego następcę")
    void parallelRetriesGetTheSameSuccessor() throws Exception {
        String live = refreshRow(false, "1 hour");
        String successor = refresh(live);

        assertThat(runInParallel(live, 2)).containsOnly(successor);
        assertThat(rowCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("wyścig: dwa równoległe żądania z jeszcze nierotowanym tokenem dają JEDNEGO następcę")
    void parallelFirstUseRotatesOnce() throws Exception {
        String live = refreshRow(false, "1 hour");

        var results = runInParallel(live, 4);

        assertThat(results).hasSize(1);
        assertThat(rowCount()).as("original + one successor").isEqualTo(2);
        assertThat(owner.queryForObject("SELECT count(*) FROM refresh_token WHERE user_id = ? AND is_revoked = FALSE",
                Long.class, agent)).isEqualTo(1);
    }

    @Test
    @DisplayName("T2: rodzina unieważniona PRAWDZIWYM authService.logout: brak okna dla starego tokenu")
    void realLogoutRevokesTheFamilyAndEndsTheGrace() throws Exception {
        String live = refreshRow(false, "1 hour");
        String successor = refresh(live);
        UUID family = owner.queryForObject("SELECT COALESCE(session_id, token_id) FROM refresh_token WHERE token_hash = ?",
                UUID.class, successor);
        when(jwtParser.parseQuiet("access-jwt")).thenReturn(new JwtParser.JwtClaims(tenant, agent, "AGENT", "a",
                Instant.now().plusSeconds(600), Instant.now(), family));

        withoutContext(() -> {
            authService.logout("access-jwt", new com.contactcenter.api.auth.dto.LogoutRequest(successor));
            return null;
        });
        long rows = rowCount();

        expectRefused(live);
        expectRefused(successor);
        assertThat(rowCount()).isEqualTo(rows);
    }

    @Test
    @DisplayName("T1: przegrany wyścig deterministycznie: refresh blokuje się na niezatwierdzonym claimie i po commicie zwraca następcę zwycięzcy")
    void refreshBlocksOnUncommittedClaimAndReturnsTheWinnersSuccessor() throws Exception {
        String live = refreshRow(false, "1 hour");
        UUID oldId = owner.queryForObject("SELECT token_id FROM refresh_token WHERE token_hash = ?", UUID.class, live);
        String winnersSuccessor = "rt-winner-" + UUID.randomUUID();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (java.sql.Connection winner = superuserPool.getConnection()) {
            winner.setAutoCommit(false);
            try (var st = winner.prepareStatement("UPDATE refresh_token SET is_revoked = TRUE, rotated_at = ? "
                    + "WHERE token_id = ? AND is_revoked = FALSE")) {
                st.setTimestamp(1, java.sql.Timestamp.from(clock.instant()));
                st.setObject(2, oldId);
                assertThat(st.executeUpdate()).isEqualTo(1);
            }
            java.util.concurrent.Future<String> loser = pool.submit(() -> authService
                    .refresh(new RefreshRequest(live)).refreshToken());
            Thread.sleep(1500);
            assertThat(loser.isDone()).as("the retry waits for the row lock of the uncommitted rotation").isFalse();

            UUID successorId = UUID.randomUUID();
            try (var st = winner.prepareStatement("INSERT INTO refresh_token (token_id, user_id, tenant_id, token_hash, "
                    + "expires_at, is_revoked, session_id) VALUES (?, ?, ?, ?, now() + interval '1 hour', FALSE, ?)")) {
                st.setObject(1, successorId);
                st.setObject(2, agent);
                st.setObject(3, tenant);
                st.setString(4, winnersSuccessor);
                st.setObject(5, sid);
                st.executeUpdate();
            }
            try (var st = winner.prepareStatement("UPDATE refresh_token SET replaced_by_id = ? WHERE token_id = ?")) {
                st.setObject(1, successorId);
                st.setObject(2, oldId);
                st.executeUpdate();
            }
            winner.commit();

            assertThat(loser.get(20, TimeUnit.SECONDS)).isEqualTo(winnersSuccessor);
            assertThat(rowCount()).as("the loser rotated nothing").isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("M2: nieprawidłowe okno (ujemne, ponad limit 10 min, śmieci) przerywa start; granice i liczba sekund przechodzą")
    void invalidGraceSpecFailsFast() {
        AuthServiceImpl bean = serviceInstance;
        java.time.Duration before = (java.time.Duration) ReflectionTestUtils.getField(bean, "rotationGrace");
        try {
            for (String bad : new String[]{"-1", "PT-5S", "-PT1S", "601", "PT11M", "P1D", "abc", "60s", "1.5"}) {
                assertThatThrownBy(() -> bean.setRotationGraceSpec(bad)).as(bad).isInstanceOf(IllegalStateException.class);
            }
            bean.setRotationGraceSpec("600");
            assertThat(ReflectionTestUtils.getField(bean, "rotationGrace")).isEqualTo(java.time.Duration.ofMinutes(10));
            bean.setRotationGraceSpec("PT10M");
            bean.setRotationGraceSpec(" 0 ");
            assertThat(ReflectionTestUtils.getField(bean, "rotationGrace")).isEqualTo(java.time.Duration.ZERO);
        } finally {
            ReflectionTestUtils.setField(bean, "rotationGrace", before);
        }
    }

    /** Runs {@code n} simultaneous refreshes with the same token; returns the distinct refresh tokens answered. */
    private java.util.Set<String> runInParallel(String token, int n) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        try {
            java.util.List<java.util.concurrent.Future<String>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    assertThat(TenantContext.getTenantIdOrNull()).isNull();
                    go.await();
                    return authService.refresh(new RefreshRequest(token)).refreshToken();
                }));
            }
            go.countDown();
            java.util.Set<String> out = new java.util.HashSet<>();
            for (var f : futures) {
                out.add(f.get(30, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}
