package com.contactcenter.domain.user;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AppUser.UserRole;
import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.JwtService;
import com.contactcenter.security.LoginRateLimiter;
import com.contactcenter.security.MfaAttemptLimiter;
import com.contactcenter.security.MfaService;
import com.contactcenter.security.PendingLoginTracker;
import com.contactcenter.security.TokenBlacklistService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BE-373: reguly i kolejnosc {@code AuthService#resetMfa} (bez infrastruktury; pelny przeplyw: MfaResetE2ETest). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AuthService#resetMfa (BE-373)")
class AuthServiceResetMfaTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_TENANT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID CALLER = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID TARGET = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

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
    @Mock private WebSocketSessionTerminator terminator;
    @Mock private TenantStatusGate tenantStatusGate;
    @Mock private MfaAttemptLimiter mfaAttemptLimiter;

    private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
            new io.micrometer.core.instrument.simple.SimpleMeterRegistry();

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthServiceImpl(authenticationManager, jwtService, jwtParser, tokenBlacklistService,
                mfaService, appUserRepository, refreshTokenRepository, tenantService, passwordEncoder,
                loginRateLimiter, userService, pendingLoginTracker, terminator, tenantStatusGate,
                meters, mfaAttemptLimiter, org.mockito.Mockito.mock(com.contactcenter.infrastructure.persistence.TenantGuc.class),
                org.mockito.Mockito.mock(com.contactcenter.domain.mobiledevice.MobileDeviceService.class));
    }

    private AppUser target(UUID tenant, UserRole role, boolean mfa) {
        return AppUser.builder().id(TARGET).tenantId(tenant).role(role).email("t@x").mfaEnabled(mfa)
                .mfaSecret(mfa ? "SECRET" : null).build();
    }

    @Test
    @DisplayName("sukces: unieważnienie tokenów PRZED zapisem, flaga i sekret wyczyszczone, sesje WS zamknięte")
    void clearsMfaAndRevokesInOrder() {
        AppUser t = target(TENANT, UserRole.AGENT, true);
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(t));

        AuthService.MfaResetResult result = authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN");

        assertThat(t.isMfaEnabled()).isFalse();
        assertThat(t.getMfaSecret()).isNull();
        assertThat(result.userId()).isEqualTo(TARGET);
        assertThat(result.tenantId()).isEqualTo(TENANT);
        assertThat(result.mfaEnabled()).isFalse();
        assertThat(result.toString()).doesNotContain("SECRET");
        InOrder order = inOrder(refreshTokenRepository, appUserRepository, terminator);
        order.verify(appUserRepository).lockByIdForUpdate(TARGET);
        order.verify(refreshTokenRepository).revokeAllByUserId(TARGET);
        order.verify(appUserRepository).save(t);
        order.verify(terminator).closeUserSessions(TENANT, TARGET, SessionCloseReason.MFA_RESET);
        verify(mfaAttemptLimiter).reset(TARGET);
    }

    @Test
    @DisplayName("SUPER_ADMIN (bez tenanta) resetuje użytkownika dowolnego tenanta")
    void superAdminResetsForeignTenant() {
        AppUser t = target(OTHER_TENANT, UserRole.ADMIN, true);
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(t));

        authService.resetMfa(TARGET, CALLER, null, "SUPER_ADMIN");

        assertThat(t.isMfaEnabled()).isFalse();
        verify(terminator).closeUserSessions(OTHER_TENANT, TARGET, SessionCloseReason.MFA_RESET);
    }

    @Test
    @DisplayName("ADMIN: obcy tenant i konto SUPER_ADMIN (tenant null) -> AccessDenied, bez zmian")
    void adminOutOfScopeIsDenied() {
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(target(OTHER_TENANT, UserRole.AGENT, true)));
        assertThatThrownBy(() -> authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN"))
                .isInstanceOf(AccessDeniedException.class);

        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(target(null, UserRole.SUPER_ADMIN, true)));
        assertThatThrownBy(() -> authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN"))
                .isInstanceOf(AccessDeniedException.class);

        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
        verify(appUserRepository, never()).save(any());
    }

    @Test
    @DisplayName("własne konto -> 409 MFA_RESET_SELF; brak MFA -> 409 MFA_NOT_ENABLED; bez efektów ubocznych")
    void conflicts() {
        AppUser self = target(TENANT, UserRole.ADMIN, true);
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(self));
        assertThatThrownBy(() -> authService.resetMfa(TARGET, TARGET, TENANT, "ADMIN"))
                .isInstanceOfSatisfying(MfaResetConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(MfaResetConflictException.Code.MFA_RESET_SELF));

        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(target(TENANT, UserRole.AGENT, false)));
        assertThatThrownBy(() -> authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN"))
                .isInstanceOfSatisfying(MfaResetConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(MfaResetConflictException.Code.MFA_NOT_ENABLED));

        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
        verify(terminator, never()).closeUserSessions(any(), any(), any());
    }

    @Test
    @DisplayName("nieistniejący lub usunięty użytkownik -> BusinessValidationException (422)")
    void missingOrDeleted() {
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN"))
                .isInstanceOf(BusinessValidationException.class);

        AppUser deleted = target(TENANT, UserRole.AGENT, true);
        deleted.setDeleted(true);
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(deleted));
        assertThatThrownBy(() -> authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN"))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    @DisplayName("odmowa 403 zostawia ślad: licznik security.mfa.reset.denied z powodem")
    void deniedAttemptIsCounted() {
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(target(OTHER_TENANT, UserRole.AGENT, true)));
        assertThatThrownBy(() -> authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN"))
                .isInstanceOf(AccessDeniedException.class);
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(target(null, UserRole.SUPER_ADMIN, true)));
        assertThatThrownBy(() -> authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN"))
                .isInstanceOf(AccessDeniedException.class);

        assertThat(meters.counter("security.mfa.reset.denied", "reason", "FOREIGN_TENANT").count()).isEqualTo(1.0);
        assertThat(meters.counter("security.mfa.reset.denied", "reason", "SUPER_ADMIN_TARGET").count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("licznik prób TOTP zerowany dopiero po commicie transakcji")
    void attemptCounterIsClearedAfterCommit() {
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(target(TENANT, UserRole.AGENT, true)));
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            authService.resetMfa(TARGET, CALLER, TENANT, "ADMIN");
            verify(mfaAttemptLimiter, never()).reset(any());

            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(mfaAttemptLimiter).reset(TARGET);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clear();
        }
    }

    @Test
    @DisplayName("verify po wygranym resecie: blokada wiersza PRZED odczytem, brak sekretu -> odmowa, żaden token nie wydany")
    void verifyAfterResetIsRefusedAndIssuesNoToken() {
        AppUser afterReset = target(TENANT, UserRole.AGENT, false); // state read after the lock: secret gone
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(afterReset));

        assertThatThrownBy(() -> authService.verifyMfaWithResult(TARGET,
                new com.contactcenter.api.auth.dto.MfaVerifyRequest("123456"), "old.access"))
                .isInstanceOf(com.contactcenter.domain.exception.InvalidOperationException.class);

        InOrder order = inOrder(appUserRepository);
        order.verify(appUserRepository).lockByIdForUpdate(TARGET);
        order.verify(appUserRepository).findById(TARGET);
        verify(jwtService, never()).issueAccessToken(any(), any(), org.mockito.ArgumentMatchers.anyBoolean(),
                any(), any());
        verify(appUserRepository, never()).enableMfa(any());
    }

    @Test
    @DisplayName("forcePasswordReset: blokada wiersza app_user PRZED unieważnieniem refresh tokenów (spójna kolejność blokad)")
    void forcePasswordResetLocksUserRowFirst() {
        AppUser t = target(TENANT, UserRole.AGENT, true);
        when(appUserRepository.findById(TARGET)).thenReturn(Optional.of(t));

        authService.forcePasswordReset(TARGET, TENANT, "ADMIN");

        InOrder order = inOrder(appUserRepository, refreshTokenRepository);
        order.verify(appUserRepository).lockByIdForUpdate(TARGET);
        order.verify(appUserRepository).findById(TARGET);
        order.verify(refreshTokenRepository).revokeAllByUserId(TARGET);
        order.verify(appUserRepository).save(t);
    }
}
