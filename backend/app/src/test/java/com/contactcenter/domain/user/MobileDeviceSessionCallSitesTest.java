package com.contactcenter.domain.user;

import com.contactcenter.api.auth.dto.ChangePasswordRequest;
import com.contactcenter.api.auth.dto.LogoutRequest;
import com.contactcenter.api.user.dto.AdminUpdateUserRequest;
import com.contactcenter.domain.mobiledevice.MobileDeviceRevoker;
import com.contactcenter.domain.mobiledevice.MobileDeviceRevokingSessionTerminator;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantResourceLimitService;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AppUser.UserRole;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.JwtParser.JwtClaims;
import com.contactcenter.security.JwtService;
import com.contactcenter.security.LoginRateLimiter;
import com.contactcenter.security.MfaAttemptLimiter;
import com.contactcenter.security.MfaService;
import com.contactcenter.security.PendingLoginTracker;
import com.contactcenter.security.TenantContext;
import com.contactcenter.security.TokenBlacklistService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-350 (review): proves that the REAL call sites that end a login (logout, logoutAll, change of password, MFA
 * reset, deactivation, role change, forced password reset) reach the device revocation through the real
 * {@link MobileDeviceRevokingSessionTerminator}, with the right revoker method and reason. The hand-picked
 * terminator calls in {@code MobileDeviceIntegrationTest} cannot show that a call site picks the right method.
 * (No transaction is active here, so the hook runs immediately.)
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Miejsca wywołań zamknięcia sesji unieważniają urządzenia mobilne (BE-350)")
class MobileDeviceSessionCallSitesTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID CALLER = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID SID = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
    private static final String ACCESS = "access.jwt";
    private static final String REFRESH = "refresh-value";

    @Mock private AuthenticationManager authenticationManager;
    @Mock private JwtService jwtService;
    @Mock private JwtParser jwtParser;
    @Mock private TokenBlacklistService tokenBlacklistService;
    @Mock private MfaService mfaService;
    @Mock private AppUserRepository appUserRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private TenantService tenantService;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private LoginRateLimiter loginRateLimiter;
    @Mock private UserService userService;
    @Mock private PendingLoginTracker pendingLoginTracker;
    @Mock private TenantStatusGate tenantStatusGate;
    @Mock private WebSocketSessionTerminator delegate;
    @Mock private MobileDeviceRevoker revoker;
    @Mock private TenantResourceLimitService tenantResourceLimitService;

    private AuthServiceImpl authService;
    private AdminUserServiceImpl adminUserService;

    @BeforeEach
    void setUp() {
        WebSocketSessionTerminator real = new MobileDeviceRevokingSessionTerminator(delegate, revoker);
        authService = new AuthServiceImpl(authenticationManager, jwtService, jwtParser, tokenBlacklistService,
                mfaService, appUserRepository, refreshTokenRepository, tenantService, passwordEncoder,
                loginRateLimiter, userService, pendingLoginTracker, real, tenantStatusGate,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), mock(MfaAttemptLimiter.class),
                mock(com.contactcenter.infrastructure.persistence.TenantGuc.class),
                mock(com.contactcenter.domain.mobiledevice.MobileDeviceService.class));
        adminUserService = new AdminUserServiceImpl(appUserRepository, passwordEncoder, tenantResourceLimitService,
                refreshTokenRepository, real);
        TenantContext.setUserId(CALLER);
        Tenant tenant = new Tenant();
        tenant.setName("T");
        when(tenantService.findTenantEntity(any())).thenReturn(Optional.of(tenant));
        when(jwtService.issueAccessToken(any(), any(), anyBoolean(), any(), any())).thenReturn("new.access");
        when(jwtService.generateRefreshTokenValue()).thenReturn("new-refresh");
        when(jwtService.getAccessTokenTtlSeconds()).thenReturn(900L);
        when(jwtService.refreshTokenExpiresAt()).thenReturn(Instant.now().plusSeconds(3600));
        when(refreshTokenRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static JwtClaims claims(UUID sid) {
        return new JwtClaims(TENANT, USER, "AGENT", "a@t.com", Instant.now().plusSeconds(600), Instant.now(), sid);
    }

    private static AppUser user(UserRole role, boolean active) {
        return AppUser.builder().id(USER).tenantId(TENANT).email("a@t.com").passwordHash("hash").role(role)
                .active(active).mfaEnabled(false).passwordResetRequired(false).status(UserStatus.ACTIVE)
                .deleted(false).build();
    }

    @Test
    @DisplayName("logout (token z sid) -> unieważnia urządzenie TEJ rodziny (LOGOUT)")
    void logout() {
        when(jwtParser.parseQuiet(ACCESS)).thenReturn(claims(SID));

        authService.logout(ACCESS, new LogoutRequest(REFRESH));

        verify(revoker).revokeDevicesOfSession(TENANT, USER, SID, SessionCloseReason.LOGOUT);
    }

    @Test
    @DisplayName("logoutAll -> unieważnia wszystkie urządzenia agenta (LOGOUT przez closeUserSessions)")
    void logoutAll() {
        when(jwtParser.parseQuiet(ACCESS)).thenReturn(claims(SID));

        authService.logoutAll(ACCESS, USER);

        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.LOGOUT);
    }

    @Test
    @DisplayName("zmiana własnego hasła -> unieważnia urządzenia POZA bieżącą rodziną (PASSWORD_CHANGED)")
    void changePassword() {
        AppUser u = user(UserRole.AGENT, true);
        when(appUserRepository.findById(USER)).thenReturn(Optional.of(u));
        when(passwordEncoder.matches("OldPass1", "hash")).thenReturn(true);
        when(passwordEncoder.encode(anyString())).thenReturn("newhash");
        when(jwtParser.parseQuiet(ACCESS)).thenReturn(claims(SID));
        when(refreshTokenRepository.findActiveSessionIdsExcept(eq(USER), eq(SID), any(Instant.class)))
                .thenReturn(List.of(UUID.randomUUID()));

        authService.changePassword(USER, TENANT, new ChangePasswordRequest("OldPass1", "NewPass2"), ACCESS);

        verify(revoker).revokeDevicesExceptSession(TENANT, USER, SID, SessionCloseReason.PASSWORD_CHANGED);
    }

    @Test
    @DisplayName("reset MFA przez administratora -> unieważnia wszystkie urządzenia agenta (MFA_RESET)")
    void resetMfa() {
        AppUser target = user(UserRole.AGENT, true);
        target.setMfaEnabled(true);
        target.setMfaSecret("SECRET");
        when(appUserRepository.findById(USER)).thenReturn(Optional.of(target));

        authService.resetMfa(USER, CALLER, TENANT, "ADMIN");

        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.MFA_RESET);
    }

    @Test
    @DisplayName("dezaktywacja konta przez admina -> unieważnia urządzenia (DEACTIVATED)")
    void adminDeactivation() {
        existing(UserRole.AGENT, true);

        adminUserService.updateUser(USER, new AdminUpdateUserRequest(null, null, null, null, null, false));

        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.DEACTIVATED);
    }

    @Test
    @DisplayName("zmiana roli agenta przez admina -> unieważnia urządzenia (ROLE_CHANGED)")
    void adminRoleChange() {
        existing(UserRole.AGENT, true);

        adminUserService.updateUser(USER, new AdminUpdateUserRequest(null, null, null, UserRole.SUPERVISOR, null,
                null));

        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.ROLE_CHANGED);
    }

    @Test
    @DisplayName("wymuszony reset hasła przez admina -> unieważnia urządzenia (PASSWORD_RESET)")
    void forcedPasswordReset() {
        existing(UserRole.AGENT, true);

        adminUserService.forcePasswordReset(USER);

        verify(revoker).revokeDevicesOfUser(TENANT, USER, SessionCloseReason.PASSWORD_RESET);
    }

    private void existing(UserRole role, boolean active) {
        when(appUserRepository.findById(USER)).thenReturn(Optional.of(user(role, active)));
        when(appUserRepository.save(any(AppUser.class))).thenAnswer(inv -> inv.getArgument(0));
    }
}
