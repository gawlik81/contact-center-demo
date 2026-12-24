package com.contactcenter.domain.user;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.api.auth.dto.ChangePasswordRequest;
import com.contactcenter.api.auth.dto.LoginResponse;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.*;
import com.contactcenter.security.JwtParser.JwtClaims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Testy jednostkowe dla metody {@link AuthService#changePassword}.
 *
 * <p>Testowane scenariusze:
 * <ul>
 *   <li>Poprawna zmiana hasła – zwraca nowe tokeny, czyści flagę passwordResetRequired</li>
 *   <li>Błędne aktualne hasło – BadCredentialsException</li>
 *   <li>Nowe hasło bez cyfry – BusinessValidationException</li>
 *   <li>Nowe hasło bez wielkiej litery – BusinessValidationException</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AuthService – changePassword()")
class AuthServiceChangePasswordTest {

    @Mock private AuthenticationManager authenticationManager;
    @Mock private JwtService jwtService;
    @Mock private JwtParser jwtParser;
    @Mock private TokenBlacklistService tokenBlacklistService;
    @Mock private MfaService mfaService;
    @Mock private AppUserRepository appUserRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private LoginRateLimiter loginRateLimiter;
    @Mock private UserService userService;
    @Mock private TenantService tenantService;
    @Mock private com.contactcenter.domain.mobiledevice.MobileDeviceService mobileDeviceService;

    private AuthService authService;

    private static final UUID USER_ID   = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @BeforeEach
    void setUp() {
        Tenant tenant = new Tenant();
        tenant.setName("Test Tenant");
        when(tenantService.findTenantEntity(any())).thenReturn(Optional.of(tenant));

        authService = new AuthServiceImpl(
                authenticationManager, jwtService, jwtParser,
                tokenBlacklistService, mfaService,
                appUserRepository, refreshTokenRepository,
                tenantService, passwordEncoder, loginRateLimiter, userService,
                mock(com.contactcenter.security.PendingLoginTracker.class),
                mock(com.contactcenter.domain.websocket.WebSocketSessionTerminator.class),
                mock(com.contactcenter.domain.tenant.TenantStatusGate.class),
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(),
                mock(com.contactcenter.security.MfaAttemptLimiter.class),
                mock(com.contactcenter.infrastructure.persistence.TenantGuc.class),
                mobileDeviceService
        );
    }

    // =========================================================================
    // Pomocnicze metody budujące fixture
    // =========================================================================

    private AppUser buildUser(String passwordHash) {
        return AppUser.builder()
                .id(USER_ID)
                .tenantId(TENANT_ID)
                .email("agent@tenant.com")
                .passwordHash(passwordHash)
                .role(AppUser.UserRole.AGENT)
                .active(true)
                .mfaEnabled(false)
                .passwordResetRequired(true)
                .status(AppUser.UserStatus.ACTIVE)
                .build();
    }

    @Nested
    @DisplayName("Pomyślna zmiana hasła")
    class SuccessfulPasswordChange {

        @Test
        @DisplayName("zwraca nową pare tokenów po poprawnej zmianie hasła")
        void changePassword_success_returnsNewTokens() {
            // given
            String oldHash = "$2a$12$oldHashValue";
            String newHash = "$2a$12$newHashValue";
            AppUser user = buildUser(oldHash);

            when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(passwordEncoder.matches("OldPass1", oldHash)).thenReturn(true);
            when(passwordEncoder.encode("NewPass2")).thenReturn(newHash);
            when(refreshTokenRepository.revokeAllByUserId(USER_ID)).thenReturn(2);
            when(jwtService.issueAccessToken(any(AppUser.class), anyString(), anyBoolean(), any(), any()))
                    .thenReturn("new.access.token");
            when(jwtService.generateRefreshTokenValue()).thenReturn("new-refresh-token-uuid");
            when(jwtService.getAccessTokenTtlSeconds()).thenReturn(900L);
            when(jwtParser.parseQuiet(anyString())).thenReturn(mock(JwtClaims.class));

            ChangePasswordRequest request = new ChangePasswordRequest("OldPass1", "NewPass2");

            // when
            LoginResponse response = authService.changePassword(USER_ID, TENANT_ID, request, "old.jwt.token");

            // then
            assertThat(response).isNotNull();
            assertThat(response.accessToken()).isEqualTo("new.access.token");
            assertThat(response.refreshToken()).isEqualTo("new-refresh-token-uuid");
            assertThat(response.tokenType()).isEqualTo("Bearer");
            assertThat(response.mfaRequired()).isNull();
            assertThat(response.passwordResetRequired()).isNull();

            // weryfikuj że hasło zostało zapisane
            verify(appUserRepository).updatePasswordAndClearReset(USER_ID, newHash);

            // weryfikuj że stare sesje zostały unieważnione
            verify(refreshTokenRepository).revokeAllByUserId(USER_ID);
        }

        @Test
        @DisplayName("inkrementuje nowy refresh token w repozytorium")
        void changePassword_success_savesNewRefreshToken() {
            // given
            AppUser user = buildUser("$2a$12$oldHash");
            when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
            when(passwordEncoder.encode(anyString())).thenReturn("$2a$12$newHash");
            when(refreshTokenRepository.revokeAllByUserId(any())).thenReturn(0);
            when(jwtService.issueAccessToken(any(), anyString(), anyBoolean(), any(), any())).thenReturn("token");
            when(jwtService.generateRefreshTokenValue()).thenReturn("refresh-uuid");
            when(jwtService.getAccessTokenTtlSeconds()).thenReturn(900L);
            when(jwtService.refreshTokenExpiresAt()).thenReturn(java.time.Instant.now().plusSeconds(604800));
            when(jwtParser.parseQuiet(anyString())).thenReturn(mock(JwtClaims.class));

            // when
            authService.changePassword(USER_ID, TENANT_ID,
                    new ChangePasswordRequest("OldPass1", "NewPass2"), "old.token");

            // then – nowy refresh token zapisany
            verify(refreshTokenRepository).save(any());
        }

        @Test
        @DisplayName("BE-354: rodzina związana z urządzeniem mobilnym dostaje po zmianie hasła TTL mobilny (30 dni)")
        void changePassword_mobileBoundFamily_getsMobileTtl() {
            AppUser user = buildUser("$2a$12$oldHash");
            stubSuccessfulChange(user);
            when(mobileDeviceService.mobileRefreshTtl(eq(TENANT_ID), eq(USER_ID), any()))
                    .thenReturn(Optional.of(java.time.Duration.ofDays(30)));

            authService.changePassword(USER_ID, TENANT_ID, new ChangePasswordRequest("OldPass1", "NewPass2"), "old.token");

            org.mockito.ArgumentCaptor<RefreshToken> saved = org.mockito.ArgumentCaptor.forClass(RefreshToken.class);
            verify(refreshTokenRepository).save(saved.capture());
            assertThat(saved.getValue().getExpiresAt()).isAfter(java.time.Instant.now().plus(java.time.Duration.ofDays(29)));
        }

        @Test
        @DisplayName("BE-354: mobilny TTL krótszy niż web nie skraca sesji (bierzemy późniejszy termin)")
        void changePassword_mobileTtlShorterThanWeb_keepsWebTtl() {
            AppUser user = buildUser("$2a$12$oldHash");
            stubSuccessfulChange(user);
            when(mobileDeviceService.mobileRefreshTtl(eq(TENANT_ID), eq(USER_ID), any()))
                    .thenReturn(Optional.of(java.time.Duration.ofDays(1)));

            authService.changePassword(USER_ID, TENANT_ID, new ChangePasswordRequest("OldPass1", "NewPass2"), "old.token");

            org.mockito.ArgumentCaptor<RefreshToken> saved = org.mockito.ArgumentCaptor.forClass(RefreshToken.class);
            verify(refreshTokenRepository).save(saved.capture());
            assertThat(saved.getValue().getExpiresAt()).isAfter(java.time.Instant.now().plus(java.time.Duration.ofDays(6)));
        }

        @Test
        @DisplayName("BE-354: rodzina webowa (brak urządzenia) zostaje przy TTL web")
        void changePassword_webFamily_keepsWebTtl() {
            AppUser user = buildUser("$2a$12$oldHash");
            stubSuccessfulChange(user);
            when(mobileDeviceService.mobileRefreshTtl(any(), any(), any())).thenReturn(Optional.empty());

            authService.changePassword(USER_ID, TENANT_ID, new ChangePasswordRequest("OldPass1", "NewPass2"), "old.token");

            org.mockito.ArgumentCaptor<RefreshToken> saved = org.mockito.ArgumentCaptor.forClass(RefreshToken.class);
            verify(refreshTokenRepository).save(saved.capture());
            assertThat(saved.getValue().getExpiresAt()).isBefore(java.time.Instant.now().plus(java.time.Duration.ofDays(8)));
        }

        private void stubSuccessfulChange(AppUser user) {
            when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(passwordEncoder.matches(anyString(), anyString())).thenReturn(true);
            when(passwordEncoder.encode(anyString())).thenReturn("$2a$12$newHash");
            when(refreshTokenRepository.revokeAllByUserId(any())).thenReturn(0);
            when(jwtService.issueAccessToken(any(), anyString(), anyBoolean(), any(), any())).thenReturn("token");
            when(jwtService.generateRefreshTokenValue()).thenReturn("refresh-uuid");
            when(jwtService.getAccessTokenTtlSeconds()).thenReturn(900L);
            when(jwtService.refreshTokenExpiresAt())
                    .thenAnswer(inv -> java.time.Instant.now().plusSeconds(604800));
            when(jwtParser.parseQuiet(anyString())).thenReturn(mock(JwtClaims.class));
        }
    }

    @Nested
    @DisplayName("Błędne aktualne hasło")
    class WrongCurrentPassword {

        @Test
        @DisplayName("rzuca BadCredentialsException gdy aktualne hasło nieprawidłowe")
        void changePassword_wrongCurrentPassword_throwsBadCredentials() {
            // given
            AppUser user = buildUser("$2a$12$correctHash");
            when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(passwordEncoder.matches("WrongPassword1", "$2a$12$correctHash")).thenReturn(false);

            ChangePasswordRequest request = new ChangePasswordRequest("WrongPassword1", "NewPass2");

            // when / then
            assertThatThrownBy(() -> authService.changePassword(USER_ID, TENANT_ID, request, "token"))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessageContaining("Nieprawidłowe aktualne hasło");

            // hasło nie może być zmienione gdy weryfikacja nie przeszła
            verify(appUserRepository, never()).updatePasswordAndClearReset(any(), anyString());
        }
    }

    @Nested
    @DisplayName("Zbyt słabe nowe hasło")
    class WeakNewPassword {

        @Test
        @DisplayName("rzuca BusinessValidationException gdy nowe hasło nie zawiera cyfry")
        void changePassword_noDigitInNewPassword_throwsIllegalArgument() {
            // given
            AppUser user = buildUser("$2a$12$hash");
            when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(passwordEncoder.matches("OldPass1", "$2a$12$hash")).thenReturn(true);

            // Hasło bez cyfry
            ChangePasswordRequest request = new ChangePasswordRequest("OldPass1", "NoDigitPass");

            // when / then
            assertThatThrownBy(() -> authService.changePassword(USER_ID, TENANT_ID, request, "token"))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("cyfr");
        }

        @Test
        @DisplayName("rzuca BusinessValidationException gdy nowe hasło nie zawiera wielkiej litery")
        void changePassword_noUppercaseInNewPassword_throwsIllegalArgument() {
            // given
            AppUser user = buildUser("$2a$12$hash");
            when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(passwordEncoder.matches("OldPass1", "$2a$12$hash")).thenReturn(true);

            // Hasło bez wielkiej litery
            ChangePasswordRequest request = new ChangePasswordRequest("OldPass1", "nouppercase1");

            // when / then
            assertThatThrownBy(() -> authService.changePassword(USER_ID, TENANT_ID, request, "token"))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("wielk");
        }

        @Test
        @DisplayName("rzuca BusinessValidationException gdy nowe hasło same cyfry")
        void changePassword_onlyDigitsInNewPassword_throwsIllegalArgument() {
            // given
            AppUser user = buildUser("$2a$12$hash");
            when(appUserRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(passwordEncoder.matches("OldPass1", "$2a$12$hash")).thenReturn(true);

            ChangePasswordRequest request = new ChangePasswordRequest("OldPass1", "12345678");

            // when / then
            assertThatThrownBy(() -> authService.changePassword(USER_ID, TENANT_ID, request, "token"))
                    .isInstanceOf(BusinessValidationException.class);
        }
    }
}
