package com.contactcenter.domain.user;

import com.contactcenter.api.auth.dto.LoginRequest;
import com.contactcenter.api.auth.dto.LoginResponse;
import com.contactcenter.api.auth.dto.RefreshRequest;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.AppUserDetails;
import com.contactcenter.security.JwtKeyChangeTestAccess;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.JwtService;
import com.contactcenter.security.LoginRateLimiter;
import com.contactcenter.security.MfaService;
import com.contactcenter.security.PendingLoginTracker;
import com.contactcenter.security.TokenBlacklistService;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-385 AC on a REAL PostgreSQL: a refresh token issued before a signing-key change is refused by the real
 * {@code AuthServiceImpl.refresh} (reason {@code revoked_token}) after the key-change revocation ran.
 */
@DisplayName("BE-385: old refresh token is rejected by the refresh flow after a key change")
class JwtKeyChangeRefreshIntegrationTest {

    private static final String KEY_A = "a".repeat(64);
    private static final String KEY_B = "b".repeat(64);

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static AuthService authService;
    private static final AtomicInteger TOKEN_SEQ = new AtomicInteger();
    private static final AuthenticationManager authenticationManager = mock(AuthenticationManager.class);
    private static final SimpleMeterRegistry METERS = new SimpleMeterRegistry();

    @org.springframework.context.annotation.Configuration
    static class NoOpConfig {
    }

    @BeforeAll
    static void startContext() {
        pool = PostgresTestDatabase.superuserPool(4);
        jdbc = new JdbcTemplate(pool);

        JwtService jwtService = mock(JwtService.class);
        when(jwtService.issueAccessToken(any(), any(), anyBoolean(), any(), any())).thenReturn("access");
        when(jwtService.generateRefreshTokenValue())
                .thenAnswer(inv -> "rt-" + UUID.randomUUID() + "-" + TOKEN_SEQ.incrementAndGet());
        when(jwtService.refreshTokenExpiresAt()).thenAnswer(inv -> Instant.now().plusSeconds(3600));
        when(jwtService.getAccessTokenTtlSeconds()).thenReturn(900L);
        TenantService tenantService = mock(TenantService.class);
        when(tenantService.findTenantEntity(any()))
                .thenReturn(Optional.of(Tenant.builder().id(UUID.randomUUID()).name("T").build()));

        ctx = JpaTestContext.create(
                pool,
                new Class<?>[]{AppUser.class, RefreshToken.class},
                new Class<?>[]{NoOpConfig.class},
                c -> {
                    EntityManagerFactory emf = c.getBeanFactory().getBean(EntityManagerFactory.class);
                    JpaRepositoryFactory factory = new JpaRepositoryFactory(
                            SharedEntityManagerCreator.createSharedEntityManager(emf));
                    AppUserRepository users = factory.getRepository(AppUserRepository.class);
                    RefreshTokenRepository tokens = factory.getRepository(RefreshTokenRepository.class);
                    c.registerBean("authService", AuthServiceImpl.class, () -> new AuthServiceImpl(
                            authenticationManager, jwtService, mock(JwtParser.class),
                            mock(TokenBlacklistService.class), mock(MfaService.class), users, tokens,
                            tenantService, mock(PasswordEncoder.class), mock(LoginRateLimiter.class),
                            mock(UserService.class), mock(PendingLoginTracker.class),
                            mock(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class),
                            mock(com.contactcenter.domain.tenant.TenantStatusGate.class),
                            METERS, mock(com.contactcenter.security.MfaAttemptLimiter.class),
                            mock(com.contactcenter.infrastructure.persistence.TenantGuc.class),
                mock(com.contactcenter.domain.mobiledevice.MobileDeviceService.class)));
                });
        authService = ctx.getBean(AuthService.class);
    }

    @AfterAll
    static void stopContext() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @Test
    @DisplayName("login before the key change -> key change -> refresh is refused as revoked_token; new login works")
    void oldRefreshTokenRefused() {
        jdbc.update("DELETE FROM jwt_signing_key_state");
        UUID tenantId = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-385 " + UUID.randomUUID());
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                userId, tenantId, "be385-" + userId + "@test.local", "h".repeat(60));
        AppUser principal = AppUser.builder().id(userId).tenantId(tenantId).email("x@test.local")
                .passwordHash("h".repeat(60)).role(AppUser.UserRole.AGENT).active(true).build();
        AppUserDetails details = new AppUserDetails(principal);
        when(authenticationManager.authenticate(any())).thenReturn(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));

        LoginResponse before = authService.login(new LoginRequest(tenantId.toString(), "x@test.local", "pw"), "1.1.1.1");
        JwtKeyChangeTestAccess.revokeIfKeyChanged(pool, KEY_A);          // first start with key A
        LoginResponse onKeyA = authService.login(new LoginRequest(tenantId.toString(), "x@test.local", "pw"), "1.1.1.1");
        assertThat(JwtKeyChangeTestAccess.revokeIfKeyChanged(pool, KEY_A)).isZero();   // same key: nothing happens
        assertThat(authService.refresh(new RefreshRequest(onKeyA.refreshToken()))).isNotNull();
        LoginResponse onKeyA2 = authService.login(new LoginRequest(tenantId.toString(), "x@test.local", "pw"), "1.1.1.1");

        assertThat(JwtKeyChangeTestAccess.revokeIfKeyChanged(pool, KEY_B)).isGreaterThanOrEqualTo(2);  // key changed

        for (LoginResponse old : new LoginResponse[] {before, onKeyA2}) {
            double revokedBefore = counter("revoked_token");
            assertThatThrownBy(() -> authService.refresh(new RefreshRequest(old.refreshToken())))
                    .isInstanceOf(InvalidTokenException.class);
            assertThat(counter("revoked_token")).isEqualTo(revokedBefore + 1);
        }
        LoginResponse fresh = authService.login(new LoginRequest(tenantId.toString(), "x@test.local", "pw"), "1.1.1.1");
        assertThat(authService.refresh(new RefreshRequest(fresh.refreshToken()))).isNotNull();
    }

    private static double counter(String reason) {
        var c = METERS.find(AuthServiceImpl.METRIC_REFRESH_REJECTED).tag("reason", reason).counter();
        return c == null ? 0.0 : c.count();
    }
}
