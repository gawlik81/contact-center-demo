package com.contactcenter.domain.user;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.api.auth.dto.ChangePasswordRequest;
import com.contactcenter.api.auth.dto.LoginRequest;
import com.contactcenter.api.auth.dto.LoginResponse;
import com.contactcenter.api.auth.dto.LogoutRequest;
import com.contactcenter.api.auth.dto.MfaSetupResponse;
import com.contactcenter.api.auth.dto.MfaVerifyRequest;
import com.contactcenter.api.auth.dto.RefreshRequest;
import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.mobiledevice.MobileDeviceRevoker;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.infrastructure.persistence.TenantGuc;
import com.contactcenter.infrastructure.aspect.Audited;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import com.contactcenter.security.*;
import com.contactcenter.security.JwtParser.JwtClaims;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Serwis domenowy obsługujący autentykację i zarządzanie tokenami.
 *
 * <p>Implementuje następujące przepływy:
 * <ol>
 *   <li><strong>Login</strong> – weryfikacja hasła bcrypt, wystawienie access+refresh tokenów</li>
 *   <li><strong>Refresh</strong> – token rotation: stary refresh token → nowa para tokenów</li>
 *   <li><strong>Logout</strong> – blacklista access tokenu w Redis + revoke refresh tokenu w DB</li>
 *   <li><strong>MFA Setup</strong> – generowanie TOTP secret + QR code URI</li>
 *   <li><strong>MFA Verify</strong> – weryfikacja kodu TOTP, aktywacja MFA, nowy token z mfaVerified=true</li>
 * </ol>
 *
 * <p>Bezpieczeństwo:
 * <ul>
 *   <li>Hasła weryfikowane przez {@code DaoAuthenticationProvider} (bcrypt cost=12)</li>
 *   <li>Komunikaty błędów są generyczne (nie zdradzają czy konto istnieje)</li>
 *   <li>Refresh token rotation: każdy refresh wystawia nową parę tokenów i unieważnia stary</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
class AuthServiceImpl implements AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final JwtParser jwtParser;
    private final TokenBlacklistService tokenBlacklistService;
    private final MfaService mfaService;
    private final AppUserRepository appUserRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final TenantService tenantService;
    private final PasswordEncoder passwordEncoder;
    private final LoginRateLimiter loginRateLimiter;
    private final UserService userService;
    private final PendingLoginTracker pendingLoginTracker;
    private final WebSocketSessionTerminator webSocketSessionTerminator;
    private final TenantStatusGate tenantStatusGate;
    private final MeterRegistry meters;
    private final MfaAttemptLimiter mfaAttemptLimiter;
    /** BE-387: RLS variable for app_user reads/writes in these (transactional) auth flows. */
    private final TenantGuc tenantGuc;
    /**
     * BE-354: tells whether a refresh family is bound to an active mobile device (then it gets the longer mobile TTL).
     * Mandatory on purpose: a missing bean must fail the start, not silently give every family the web TTL.
     */
    private final MobileDeviceService mobileDeviceService;

    /**
     * BE-350: lazy cleanup of the mobile device of a dead refresh family. Field injection on purpose (optional, absent
     * in unit tests that build the service by hand); device validity does not depend on it (ADR-18).
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MobileDeviceRevoker mobileDeviceRevoker;

    /**
     * BE-406: how long after a rotation the just-rotated token still returns the SAME successor (the response was
     * lost). {@code 0} switches the grace off. Field injection with a default, like {@link #mobileDeviceRevoker}, so
     * the constructor (and every hand-built instance in tests) stays unchanged.
     */
    /** BE-406 (review M2): the largest accepted grace window. */
    static final java.time.Duration MAX_ROTATION_GRACE = java.time.Duration.ofMinutes(10);

    private java.time.Duration rotationGrace = java.time.Duration.ofSeconds(60);

    /**
     * BE-406: {@code auth.refresh.rotation-grace} (env {@code AUTH_REFRESH_ROTATION_GRACE}): ISO-8601 ({@code PT60S}) or a
     * bare number of SECONDS ({@code 60}; Spring's own conversion would read a bare number as milliseconds).
     * Invalid value (garbage, negative, above {@link #MAX_ROTATION_GRACE}): startup fails (a typo must not silently
     * switch the grace off, and a huge window would keep used tokens alive).
     */
    @org.springframework.beans.factory.annotation.Value("${auth.refresh.rotation-grace:PT60S}")
    void setRotationGraceSpec(String spec) {
        String v = spec == null ? "" : spec.trim();
        java.time.Duration parsed;
        try {
            parsed = v.matches("\\d+") ? java.time.Duration.ofSeconds(Long.parseLong(v)) : java.time.Duration.parse(v);
        } catch (RuntimeException e) {
            throw new IllegalStateException("auth.refresh.rotation-grace: invalid value (ISO-8601 or seconds expected)");
        }
        if (parsed.isNegative() || parsed.compareTo(MAX_ROTATION_GRACE) > 0) {
            throw new IllegalStateException("auth.refresh.rotation-grace must be between 0 and "
                    + MAX_ROTATION_GRACE + " (is " + parsed + ")");
        }
        this.rotationGrace = parsed;
    }

    /** BE-406: clock of the rotation timestamp and the grace window (replaced by a controlled one in tests). */
    private java.time.Clock clock = java.time.Clock.systemUTC();

    /** BE-271: counter of refused {@code /api/auth/refresh} calls, tag {@code reason} from {@link RefreshRejection}. */
    static final String METRIC_REFRESH_REJECTED = "auth.refresh.rejected";
    /** BE-406: refresh answered from the rotation grace window (the same successor returned instead of a 401). */
    static final String METRIC_REFRESH_GRACE_HIT = "auth.refresh.grace.hit";
    /** BE-373: refused MFA reset (tag {@code reason}: FOREIGN_TENANT, SUPER_ADMIN_TARGET). */
    static final String METRIC_MFA_RESET_DENIED = "security.mfa.reset.denied";

    /**
     * BE-271: closed set of the reasons a refresh is refused with {@link InvalidTokenException}. The client always gets
     * the same 401 {@code detail}; the reason is visible only in the DEBUG log and in this tag (low cardinality: never
     * a token, user or tenant id).
     */
    enum RefreshRejection {
        /** The refresh token value is unknown. */
        UNKNOWN_TOKEN,
        /** The refresh token was revoked (logout, rotation replay). */
        REVOKED_TOKEN,
        /** The refresh token passed its expiry. */
        EXPIRED_TOKEN,
        /** The refresh token points at a user that no longer exists. */
        USER_NOT_FOUND,
        /** The user is inactive (refused with DisabledException, not InvalidTokenException - see BE-256). */
        USER_INACTIVE,
        /** The user's tenant is INACTIVE (refused with DisabledException - see BE-256). */
        TENANT_INACTIVE;

        String tag() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private void countRefreshRejected(RefreshRejection reason) {
        meters.counter(METRIC_REFRESH_REJECTED, "reason", reason.tag()).increment();
    }

    /**
     * BE-350: a refused refresh is the moment a dead family (expired, revoked by a key change or by cleanup) is noticed
     * without any hook; the mobile device bound to it is revoked, in its own transaction (this one is about to roll
     * back) and with the tenant taken from the token owner, because the public refresh path has no TenantContext.
     * A family that is still alive (a replayed, already rotated token) leaves the device alone.
     */
    private void revokeDeviceOfDeadFamily(RefreshToken token) {
        if (mobileDeviceRevoker == null || token.getTenantId() == null) {
            return;
        }
        UUID family = token.getSessionId() != null ? token.getSessionId() : token.getId();
        try {
            // cheap probe in THIS transaction first: an agent without a device (the common case) never opens the
            // REQUIRES_NEW transaction, i.e. never holds a second pool connection on this public endpoint
            if (!mobileDeviceRevoker.hasActiveDeviceOnSession(token.getTenantId(), token.getUserId(), family)) {
                return;
            }
            mobileDeviceRevoker.revokeDevicesOfDeadSession(token.getTenantId(), token.getUserId(), family);
        } catch (RuntimeException e) {
            log.warn("[Auth] Nie udało się unieważnić urządzenia mobilnego martwej sesji: {}", e.toString());
        }
    }

    private InvalidTokenException refreshRefused(RefreshRejection reason) {
        countRefreshRejected(reason);
        log.debug("[Auth] Refresh odrzucony: reason={}", reason);
        return new InvalidTokenException(AuthErrorMessages.UNIFORM_DETAIL);
    }

    // =========================================================================
    // Login
    // =========================================================================

    /**
     * Loguje użytkownika: weryfikuje hasło i wystawia parę access+refresh tokenów.
     *
     * <p>Przepływ:
     * <ol>
     *   <li>Rate limiting: sprawdza liczbę prób logowania z danego IP (max 5/15 min)</li>
     *   <li>Autentykacja przez AuthenticationManager (bcrypt weryfikacja hasła)</li>
     *   <li>Sprawdzenie flagi {@code passwordResetRequired} – jeśli true, zwraca
     *       {@link LoginResponse#passwordResetRequired} (klient musi zmienić hasło)</li>
     *   <li>Dla użytkowników z MFA: tymczasowy token z {@code mfaVerified=false}</li>
     *   <li>Po udanym logowaniu czyści licznik (IP, konto) i odejmuje jedną próbę od licznika IP (BE-354)</li>
     * </ol>
     *
     * @param request dane logowania (tenantId – opcjonalny, email, password). Puste/null
     *                {@code tenantId} oznacza próbę logowania globalnego konta SUPER_ADMIN.
     * @param ip      adres IP klienta (do rate limiting)
     * @return para tokenów; pole {@code mfaRequired=true} lub {@code passwordResetRequired=true}
     *         gdy wymagane dodatkowe akcje
     * @throws com.contactcenter.domain.exception.RateLimitExceededException gdy przekroczono limit prób
     * @throws BadCredentialsException gdy hasło nieprawidłowe
     * @throws DisabledException       gdy konto nieaktywne
     */
    @Transactional
    @Override
    public LoginResponse login(LoginRequest request, String ip) {
        // AuthenticationManager wywołuje UserDetailsServiceImpl.loadUserByUsername(tenantId:email
        // lub GLOBAL:email) i weryfikuje hasło przez BCryptPasswordEncoder.
        //
        // Puste/null tenantId = próba logowania globalnego SUPER_ADMIN (bez tenanta) – rozszerzenie
        // istniejącego flow logowania (refaktor ról), zamiast osobnego endpointu. Dla wszystkich
        // pozostałych ról tenantId jest w praktyce wymagany: findAuthenticatableGlobalUser() nie
        // znajdzie użytkownika tenant-scoped (ma tenant_id NOT NULL), więc authenticate() rzuci
        // BadCredentialsException tak samo jak przy błędnym haśle (brak ujawniania stanu konta).
        //
        // BE-354 (review M1): tenantId is parsed BEFORE the rate limiter and the limiter gets the CANONICAL form
        // (UUID.toString()): UUID.fromString is lenient (zero padding, short groups), so one tenant has many
        // spellings, and each would otherwise get its own counter. An unparsable tenantId is refused before Redis
        // is touched (it cannot match any account, so there is nothing to brute-force).
        String usernameKey;
        String tenantScope;
        if (StringUtils.hasText(request.tenantId())) {
            UUID tenantId;
            try {
                tenantId = UUID.fromString(request.tenantId());
            } catch (IllegalArgumentException e) {
                log.warn("[Auth] Nieprawidłowy format tenantId: {}", request.tenantId());
                throw new BadCredentialsException("Nieprawidłowe dane logowania");
            }
            tenantScope = tenantId.toString();
            usernameKey = UserDetailsServiceImpl.buildKey(tenantId, request.email());
        } else {
            tenantScope = "GLOBAL";
            usernameKey = UserDetailsServiceImpl.buildGlobalKey(request.email());
        }

        // Rate limiting (BE-354): per (IP, account), per account and per IP; the account = canonical tenant scope +
        // e-mail (trimmed, lower-cased and hashed in the limiter)
        String rateLimitAccount = tenantScope + ":" + request.email();
        loginRateLimiter.checkAndIncrement(ip, rateLimitAccount);

        Authentication authRequest = new UsernamePasswordAuthenticationToken(
                usernameKey, request.password()
        );

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(authRequest);
        } catch (AuthenticationException e) {
            log.warn("[Auth] Nieudana próba logowania dla tenant={}, email={}: {}",
                    tenantScope, EmailMasking.mask(request.email()), e.getClass().getSimpleName());
            // Generyczny komunikat – nie zdradzamy czy problem z hasłem czy z kontem
            throw new BadCredentialsException("Nieprawidłowe dane logowania");
        }

        AppUserDetails userDetails = (AppUserDetails) authentication.getPrincipal();

        // Pobierz pełną encję (potrzebujemy mfaEnabled, passwordResetRequired, id do refresh tokenu)
        // BE-387: the lookup above already set the tenant variable in this transaction; repeated for the principal's tenant
        tenantGuc.apply(userDetails.getTenantId());
        AppUser user = appUserRepository.findById(userDetails.getUserId())
                .orElseThrow(() -> new BadCredentialsException("Nieprawidłowe dane logowania"));

        // BE-249: wspólna bramka statusu tenanta (login/refresh/CONNECT/HTTP). Sprawdzana PO weryfikacji hasła, żeby
        // nie ujawniać stanu tenanta komuś, kto nie zna hasła; SUPER_ADMIN (bez tenanta) jest pomijany.
        assertTenantActive(user);

        // Po udanym uwierzytelnieniu: wyczyść licznik (IP, konto) i odejmij jedną próbę od licznika IP (BE-354)
        loginRateLimiter.onSuccess(ip, rateLimitAccount);

        // BE-249: nowe logowanie = nowa sesja logowania (rodzina refresh tokenów, claim sid)
        UUID sessionId = UUID.randomUUID();
        // BE-347: a new login session is never MFA-verified; the token of an unfinished login carries the "pending"
        // claim (password change first, then TOTP) and is good only for finishing the login
        PendingAuth pending = pendingFor(user, false);
        String accessToken = jwtService.issueAccessToken(user, getTenantName(user), !user.isMfaEnabled(), sessionId,
                pending);
        // a brand new family cannot be bound to a device yet (the device registers later, BE-350/BE-354)
        String refreshTokenValue = createRefreshToken(user, sessionId, false, null);
        long ttl = jwtService.getAccessTokenTtlSeconds();

        // Priorytet: zmiana hasła wymagana przed weryfikacją MFA
        if (user.isPasswordResetRequired()) {
            log.info("[Auth] Logowanie z wymaganą zmianą hasła: userId={}, tenantId={}",
                    user.getId(), user.getTenantId());
            // lastLoginAt zapisze changePassword() (i ewentualnie verifyMfa()) po dokończeniu logowania
            pendingLoginTracker.markPending(user.getId());
            return LoginResponse.passwordResetRequired(accessToken, refreshTokenValue, ttl);
        }

        if (user.isMfaEnabled()) {
            log.info("[Auth] Logowanie z MFA: userId={}, tenantId={}", user.getId(), user.getTenantId());
            // lastLoginAt zapisze verifyMfa() dopiero po poprawnym kodzie TOTP
            pendingLoginTracker.markPending(user.getId());
            return LoginResponse.mfaRequired(accessToken, refreshTokenValue, ttl);
        }

        // Pełne uwierzytelnienie zakończone (brak MFA, brak wymuszonej zmiany hasła)
        recordLogin(user);
        log.info("[Auth] Logowanie bez MFA: userId={}, tenantId={}", user.getId(), user.getTenantId());
        return LoginResponse.of(accessToken, refreshTokenValue, ttl);
    }

    /**
     * Zapisuje moment zakończonego logowania w {@code app_user.last_login_at} (BE-158).
     * Brak zapisu = brak wpływu na logowanie (nie blokuje go), tylko WARN.
     */
    private void recordLogin(AppUser user) {
        Instant now = Instant.now();
        int updated = user.getTenantId() != null
                ? appUserRepository.updateLastLoginAt(user.getId(), user.getTenantId(), now)
                : appUserRepository.updateLastLoginAtGlobal(user.getId(), now);
        if (updated == 0) {
            log.warn("[Auth] Nie zapisano lastLoginAt (0 wierszy): userId={}", user.getId());
            return;
        }
        user.setLastLoginAt(now);
    }

    // =========================================================================
    // Token Refresh (Rotation)
    // =========================================================================

    /**
     * Wymienia refresh token na nową parę access+refresh tokenów (token rotation).
     *
     * <p>Stary refresh token jest unieważniany natychmiast po wystawieniu nowego.
     * Jeśli stary token zostanie użyty ponownie (replay attack), jest już w stanie
     * {@code revoked=true} i żądanie zostanie odrzucone.
     *
     * @param request zawiera wartość refresh tokenu
     * @return nowa para access+refresh tokenów
     * @throws InvalidTokenException gdy token wygasł, unieważniony lub nieistniejący
     */
    @Transactional
    @Override
    public LoginResponse refresh(RefreshRequest request) {
        RefreshToken refreshToken = refreshTokenRepository.findByToken(request.refreshToken())
                .orElseThrow(() -> {
                    // BE-406 (review S1): no part of the presented value is logged; the UNKNOWN_TOKEN metric counts it
                    log.warn("[Auth] Nieznany refresh token");
                    return refreshRefused(RefreshRejection.UNKNOWN_TOKEN);
                });

        if (!refreshToken.isValid(clock.instant())) {
            // BE-406: a token ROTATED moments ago (answer lost) gets the same successor; one revoked by logout, reset,
            // disable or a limit has no rotated_at/successor, and a dead successor is not served either
            if (refreshToken.isRevoked()) {
                Optional<RefreshToken> successor = findGraceSuccessor(refreshToken);
                if (successor.isPresent()) {
                    // BE-387: refresh_token.tenant_id (null = SUPER_ADMIN) is the tenant of the user the token was issued to
                    tenantGuc.apply(refreshToken.getTenantId());
                    return graceResponse(refreshToken, successor.get(), loadActiveUserForRefresh(refreshToken));
                }
            }
            log.warn("[Auth] Użyto wygasłego lub unieważnionego refresh tokenu. userId={}",
                    refreshToken.getUserId());
            revokeDeviceOfDeadFamily(refreshToken);
            throw refreshRefused(refreshToken.isRevoked() ? RefreshRejection.REVOKED_TOKEN
                    : RefreshRejection.EXPIRED_TOKEN);
        }

        // Pobierz użytkownika i unieważnij stary token (rotation)
        // BE-387: refresh_token.tenant_id (null = SUPER_ADMIN) is the tenant of the user the token was issued to
        tenantGuc.apply(refreshToken.getTenantId());
        AppUser user = loadActiveUserForRefresh(refreshToken);

        // BE-354 (review N1): the binding of the family to a mobile device is read (FOR SHARE on the device row) BEFORE
        // this transaction touches any refresh row: lock order device row -> refresh rows, same as the revocation
        UUID familyId = refreshToken.getSessionId() != null ? refreshToken.getSessionId() : refreshToken.getId();
        Instant mobileExpiry = mobileExpiryOrNull(user, familyId);

        // Unieważnij stary refresh token. BE-406: atomowo (UPDATE ... WHERE is_revoked = false bierze blokadę wiersza), więc
        // z dwóch równoległych rotacji tego samego tokenu wygrywa jedna; przegrana (0 wierszy) dostaje następcę zwycięzcy.
        // Encji NIE modyfikujemy (dirty-check nadpisałby rotated_at wartością z pamięci).
        if (refreshTokenRepository.claimForRotation(refreshToken.getId(), clock.instant()) == 0) {
            Optional<RefreshToken> winnersSuccessor = findGraceSuccessor(refreshToken);
            if (winnersSuccessor.isPresent()) {
                return graceResponse(refreshToken, winnersSuccessor.get(), user);
            }
            log.warn("[Auth] Refresh token unieważniony równolegle. userId={}", refreshToken.getUserId());
            revokeDeviceOfDeadFamily(refreshToken);
            throw refreshRefused(RefreshRejection.REVOKED_TOKEN);
        }

        // Wystaw nową parę tokenów.
        // mfaVerified = false – refresh token nie zastępuje weryfikacji TOTP.
        // Przy włączonym MFA klient musi ponownie zweryfikować kod TOTP przez /api/auth/mfa/verify.
        // Wcześniejszy kod używał user.isMfaEnabled() co oznaczało, że użytkownik z MFA
        // otrzymywał token z mfaVerified=true bez podania kodu TOTP – luka bezpieczeństwa.
        // BE-249: rotacja dziedziczy rodzinę (sid) - to ona identyfikuje urządzenie, nie wartość tokenu
        UUID sessionId = familyId;
        // BE-347: the new row INHERITS the TOTP state of the family (DB-124); an MFA user whose family has not passed
        // TOTP, or a user with a forced password change, gets a pending token and the matching flag in the response
        // The family is re-read: a verify that committed after this row was read must not be undone by writing
        // mfa_verified=false into a verified family (a spurious second TOTP prompt).
        boolean familyMfaVerified = refreshToken.isMfaVerified()
                || refreshTokenRepository.existsMfaVerifiedBySessionId(user.getId(), sessionId);
        PendingAuth pending = pendingFor(user, familyMfaVerified);
        String newAccessToken = jwtService.issueAccessToken(user, getTenantName(user),
                !user.isMfaEnabled() || familyMfaVerified, sessionId, pending);
        RefreshToken successor = createRefreshTokenEntity(user, sessionId, familyMfaVerified, mobileExpiry);
        refreshTokenRepository.linkSuccessor(refreshToken.getId(), successor.getId());
        String newRefreshTokenValue = successor.getToken();

        log.info("[Auth] Token refresh (rotation): userId={}, tenantId={}, pending={}", user.getId(),
                user.getTenantId(), pending);
        return loginResponse(pending, newAccessToken, newRefreshTokenValue, jwtService.getAccessTokenTtlSeconds());
    }

    /** Loads the owner of a refresh token and applies the active-user and tenant-status gates of every refresh. */
    private AppUser loadActiveUserForRefresh(RefreshToken refreshToken) {
        AppUser user = appUserRepository.findById(refreshToken.getUserId())
                .orElseThrow(() -> refreshRefused(RefreshRejection.USER_NOT_FOUND));

        if (!user.isActive()) {
            log.warn("[Auth] Próba refresh dla nieaktywnego użytkownika: userId={}", user.getId());
            // counted, but the 403 response is deliberately unchanged (disabled-account differences: BE-256)
            countRefreshRejected(RefreshRejection.USER_INACTIVE);
            throw new DisabledException("Konto użytkownika jest nieaktywne");
        }

        // BE-233/BE-249: użytkownicy nieaktywnego tenanta nie odnawiają tokenów (updateTenant(INACTIVE) nie dezaktywuje
        // kont, więc sam status tenanta musi blokować refresh). Wspólna bramka z lokalnym cache TTL 30 s; SUPER_ADMIN
        // (bez tenanta) pomijany bez żadnego odczytu.
        if (tenantStatusGate.isBlocked(user.getTenantId())) {
            log.warn("[Auth] Próba refresh użytkownika nieaktywnego tenanta: userId={}", user.getId());
            countRefreshRejected(RefreshRejection.TENANT_INACTIVE); // response unchanged (BE-256)
            throw new DisabledException("Tenant jest nieaktywny");
        }
        return user;
    }

    /**
     * BE-406: the successor of a token rotated within the grace window, provided it is still usable. Empty when the grace
     * is off, the row was only revoked (logout, reset, disable, session limit: no {@code rotated_at}), the window has
     * passed, or the successor is itself revoked / expired / of another family (then the old behaviour applies).
     */
    private Optional<RefreshToken> findGraceSuccessor(RefreshToken old) {
        if (rotationGrace == null || rotationGrace.isZero() || rotationGrace.isNegative()) {
            return Optional.empty();
        }
        Instant notBefore = clock.instant().minus(rotationGrace);
        UUID family = old.getSessionId() != null ? old.getSessionId() : old.getId();
        return refreshTokenRepository.findSuccessorRotatedSince(old.getId(), notBefore)
                .filter(s -> s.isValid(clock.instant())
                        && s.getUserId().equals(old.getUserId()) && family.equals(s.getSessionId()));
    }

    /**
     * BE-406: answers a replay of a just-rotated token with the SAME successor (its refresh value, no second rotation,
     * its expiry untouched) and a fresh access token. Pending/MFA state is re-derived from the family exactly like in
     * the rotation itself. No token values in the log.
     */
    private LoginResponse graceResponse(RefreshToken old, RefreshToken successor, AppUser user) {
        UUID sessionId = successor.getSessionId();
        boolean familyMfaVerified = old.isMfaVerified() || successor.isMfaVerified()
                || refreshTokenRepository.existsMfaVerifiedBySessionId(user.getId(), sessionId);
        PendingAuth pending = pendingFor(user, familyMfaVerified);
        String accessToken = jwtService.issueAccessToken(user, getTenantName(user),
                !user.isMfaEnabled() || familyMfaVerified, sessionId, pending);
        meters.counter(METRIC_REFRESH_GRACE_HIT).increment();
        log.info("[Auth] Token refresh (rotation grace, the same successor): userId={}, tenantId={}, pending={}",
                user.getId(), user.getTenantId(), pending);
        return loginResponse(pending, accessToken, successor.getToken(), jwtService.getAccessTokenTtlSeconds());
    }

    // =========================================================================
    // Logout
    // =========================================================================

    /**
     * Wylogowuje użytkownika Z TEGO URZĄDZENIA:
     * <ol>
     *   <li>Dodaje access token do blacklisty Redis (TTL = pozostały czas ważności)</li>
     *   <li>Unieważnia refresh token (i całą jego rodzinę) w bazie danych</li>
     *   <li>Zamyka sesje WebSocket TEGO urządzenia i unieważnia jego tokeny wystawione przed wylogowaniem
     *       (BE-249); inne urządzenia użytkownika zostają zalogowane - tak jak refresh tokeny</li>
     * </ol>
     * Urządzenie identyfikuje claim {@code sid} (rodzina refresh tokenów, stała po rotacji), a gdy access token
     * wygasł lub jest sprzed BE-249 - rodzina przekazanego refresh tokenu (tylko gdy należy do tego samego użytkownika).
     * Gdy urządzenia nie da się ustalić, wylogowanie zamyka sesje WS wszystkich urządzeń (bezpieczniej niż zostawić
     * otwartą sesję wylogowanego).
     *
     * @param accessToken   surowy JWT access token (z nagłówka Authorization)
     * @param logoutRequest zawiera refresh token do unieważnienia
     */
    @Transactional
    @Override
    public void logout(String accessToken, LogoutRequest logoutRequest) {
        CallerIdentity caller = identifyCaller(accessToken, logoutRequest.refreshToken());

        // Krok 1: Blacklista access tokenu w Redis
        blacklistAccessToken(accessToken);

        // Krok 2: Unieważnij refresh token w DB (oraz resztę rodziny tego urządzenia)
        // BE-249 (N-S3): scoped to the caller - a leaked foreign refresh token cannot be revoked through logout
        int revoked = caller.userId() != null
                ? refreshTokenRepository.revokeByTokenAndUserId(logoutRequest.refreshToken(), caller.userId())
                : refreshTokenRepository.revokeByToken(logoutRequest.refreshToken());
        if (revoked == 0) {
            log.warn("[Auth] Logout: refresh token nieznany lub już unieważniony");
        }
        if (caller.userId() != null && caller.sessionId() != null) {
            refreshTokenRepository.revokeBySessionId(caller.userId(), caller.sessionId());
        }

        // Krok 3: Jeśli wylogowuje się agent – ustaw status OFFLINE. BE-347: logowanie z tokenem "pending" nigdy
        // się nie zakończyło (agent nie dostał statusu, nie miał sesji WS), więc jego wylogowanie nie rusza statusu -
        // inaczej każdy, kto zna hasło, mógłby przestawić status agenta na OFFLINE.
        if (!caller.loginIncomplete()) {
            setAgentOfflineOnLogout();
        }
        // BE-347: the marker belongs to a login IN PROGRESS; a logout with a pending token (any holder of the password
        // can produce one) must not consume the marker of another, real login of this user.
        if (!caller.loginIncomplete()) {
            clearPendingLoginOfCurrentUser();
        }

        // Krok 4 (BE-233/BE-249): zamknij sesje WebSocket tego urządzenia na wszystkich instancjach (po commicie,
        // asynchronicznie, razem ze znacznikiem unieważnienia tokenów tej sesji logowania)
        try {
            if (caller.userId() != null && caller.sessionId() != null) {
                webSocketSessionTerminator.closeLoginSession(caller.tenantId(), caller.userId(), caller.sessionId(),
                        SessionCloseReason.LOGOUT);
            } else if (caller.userId() != null) {
                webSocketSessionTerminator.closeUserSessions(caller.tenantId(), caller.userId(),
                        SessionCloseReason.LOGOUT);
            }
        } catch (RuntimeException e) {
            log.warn("[Auth] Nie udało się zlecić zamknięcia sesji WebSocket: {}", e.toString());
        }

        log.info("[Auth] Logout wykonany pomyślnie");
    }

    /**
     * Wylogowuje użytkownika ze wszystkich urządzeń (unieważnia wszystkie refresh tokeny, zamyka wszystkie jego sesje
     * WebSocket i unieważnia jego access tokeny wystawione przed wylogowaniem).
     *
     * @param accessToken surowy JWT access token
     * @param userId      UUID użytkownika
     */
    @Transactional
    @Override
    public void logoutAll(String accessToken, UUID userId) {
        CallerIdentity caller = identifyCaller(accessToken, null);
        blacklistAccessToken(accessToken);
        int count = refreshTokenRepository.revokeAllByUserId(userId);
        setAgentOfflineOnLogout();
        clearPendingLogin(userId);
        try {
            webSocketSessionTerminator.closeUserSessions(caller.tenantId(), caller.userId() != null
                    ? caller.userId() : userId, SessionCloseReason.LOGOUT);
        } catch (RuntimeException e) {
            log.warn("[Auth] Nie udało się zlecić zamknięcia sesji WebSocket: {}", e.toString());
        }
        log.info("[Auth] Logout ze wszystkich urządzeń: userId={}, unieważniono {} tokenów", userId, count);
    }

    /** Kto wylogowuje: para tenant/user (token albo kontekst żądania) i sesja logowania (sid), jeśli da się ją ustalić. */
    private record CallerIdentity(UUID tenantId, UUID userId, UUID sessionId, boolean loginIncomplete) {
    }

    /**
     * Ustala wywołującego. Użytkownik/tenant: z podpisanego access tokenu, a gdy wygasł - z kontekstu żądania.
     * Sesja logowania: claim {@code sid}; w razie braku (token sprzed BE-249 / wygasły) rodzina przekazanego refresh
     * tokenu - ale WYŁĄCZNIE gdy należy do tego samego użytkownika (cudzy refresh token nie może wskazać cudzej sesji).
     * Best-effort: nigdy nie rzuca.
     */
    private CallerIdentity identifyCaller(String accessToken, String refreshTokenValue) {
        UUID userId = null;
        UUID tenantId = null;
        UUID sessionId = null;
        boolean loginIncomplete = false;
        try {
            JwtClaims claims = accessToken == null || accessToken.isBlank() ? null : jwtParser.parseQuiet(accessToken);
            if (claims != null) {
                userId = claims.userId();
                tenantId = claims.tenantId();
                sessionId = claims.sessionId();
                loginIncomplete = claims.pending() != null;
            } else {
                userId = TenantContext.getUserIdOrNull();
                tenantId = TenantContext.getTenantIdOrNull();
            }
            if (sessionId == null && userId != null && StringUtils.hasText(refreshTokenValue)) {
                UUID owner = userId;
                sessionId = refreshTokenRepository.findByToken(refreshTokenValue)
                        .filter(rt -> owner.equals(rt.getUserId()))
                        .map(rt -> rt.getSessionId() != null ? rt.getSessionId() : rt.getId())
                        .orElse(null);
            }
        } catch (RuntimeException e) {
            log.warn("[Auth] Nie udało się ustalić sesji logowania wywołującego: {}", e.toString());
        }
        return new CallerIdentity(tenantId, userId, sessionId, loginIncomplete);
    }

    private void clearPendingLoginOfCurrentUser() {
        try {
            clearPendingLogin(TenantContext.getUserId());
        } catch (IllegalStateException e) {
            // brak userId w TenantContext (np. wywołanie spoza filtra) - nic do czyszczenia
            log.debug("[Auth] Logout bez userId w TenantContext - pomijam czyszczenie znacznika logowania");
        }
    }

    /** Best-effort: usuwa znacznik oczekującego logowania (BE-158) - wylogowanie nie może przez niego zawieść. */
    private void clearPendingLogin(UUID userId) {
        if (userId == null) {
            return;
        }
        try {
            pendingLoginTracker.consume(userId);
        } catch (Exception e) {
            log.warn("[Auth] Nie udało się wyczyścić znacznika oczekującego logowania: {}", e.getMessage());
        }
    }

    /**
     * Ustawia status agenta na OFFLINE przy wylogowaniu.
     * Wywołuje UserService.updateStatus(), który zapisuje status w DB, Redis i publikuje event RabbitMQ.
     * Operacja jest best-effort – błąd nie przerywa procesu wylogowania.
     */
    private void setAgentOfflineOnLogout() {
        try {
            String role = TenantContext.getUserRole();
            if (!"AGENT".equalsIgnoreCase(role)) {
                return;
            }
            UUID userId   = TenantContext.getUserId();
            UUID tenantId = TenantContext.getTenantId();
            userService.updateStatus(userId, new UpdateStatusRequest(UserStatus.OFFLINE), tenantId);
            log.info("[Auth] Status agenta ustawiony na OFFLINE przy wylogowaniu: userId={}", userId);
        } catch (Exception e) {
            log.warn("[Auth] Nie udało się ustawić statusu OFFLINE przy wylogowaniu: {}", e.getMessage());
        }
    }

    // =========================================================================
    // MFA Setup
    // =========================================================================

    /**
     * Generuje TOTP secret i QR code URI dla setup MFA.
     *
     * <p>Secret jest zapisywany do bazy danych, ale {@code mfaEnabled} pozostaje {@code false}
     * do czasu pomyślnej weryfikacji kodu TOTP przez endpoint {@code /api/auth/mfa/verify}.
     *
     * @param userId      UUID zalogowanego użytkownika
     * @param userEmail   email użytkownika (etykieta w aplikacji MFA)
     * @return secret (Base32) + QR code data URI
     * @throws IllegalStateException gdy MFA już aktywne
     */
    @Transactional
    @Override
    public MfaSetupResponse setupMfa(UUID userId, String userEmail) {
        tenantGuc.apply(TenantContext.getTenantIdOrNull());
        AppUser user = appUserRepository.findById(userId)
                .orElseThrow(() -> new InvalidOperationException("Użytkownik nie istnieje"));

        if (user.isMfaEnabled()) {
            log.warn("[MFA] Próba ponownego setup dla użytkownika z aktywnym MFA: userId={}", userId);
            throw new InvalidOperationException("MFA jest już aktywne dla tego konta. " +
                    "Aby zresetować MFA skontaktuj się z administratorem.");
        }

        String secret = mfaService.generateSecret();
        String qrCodeUri = mfaService.generateQrCodeDataUri(secret, userEmail);

        // Zapisz secret do DB (mfaEnabled pozostaje false – czeka na weryfikację)
        appUserRepository.updateMfaSecret(userId, secret);

        log.info("[MFA] Setup TOTP: userId={}", userId);
        return new MfaSetupResponse(secret, qrCodeUri);
    }

    // =========================================================================
    // MFA Verify
    // =========================================================================

    /**
     * Weryfikuje kod TOTP i wystawia nowy access token z {@code mfaVerified=true}.
     *
     * <p>Przy pierwszej weryfikacji (gdy {@code mfaEnabled=false}) aktywuje MFA na koncie.
     * Przy kolejnych weryfikacjach (po ponownym logowaniu) tylko wystawia nowy token.
     *
     * @param userId      UUID zalogowanego użytkownika
     * @param request     kod TOTP od użytkownika
     * @param oldAccessToken stary access token (z mfaVerified=false) – do blacklisty
     * @return nowy access token z {@code mfaVerified=true}
     * @throws BadCredentialsException gdy kod TOTP nieprawidłowy
     */
    @Transactional
    @Override
    public MfaVerifyResult verifyMfaWithResult(UUID userId, MfaVerifyRequest request, String oldAccessToken) {
        // BE-347: attempt limit (5 per 15 min per user) counted BEFORE the check; 429 once exceeded
        mfaAttemptLimiter.checkAndIncrement(userId);
        tenantGuc.apply(TenantContext.getTenantIdOrNull());

        // BE-373: serialize with an administrator's resetMfa of the same account. The row lock is taken BEFORE the
        // user is read, so the state below (secret, mfa_enabled) is the one committed after any reset we waited for;
        // a reset that wins leaves no secret and the verify is refused instead of minting a verified token.
        appUserRepository.lockByIdForUpdate(userId);
        AppUser user = appUserRepository.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("Użytkownik nie istnieje"));

        if (user.getMfaSecret() == null || user.getMfaSecret().isBlank()) {
            log.warn("[MFA] Brak MFA secret dla userId={}. Setup wymagany przed weryfikacją.", userId);
            throw new InvalidOperationException("MFA nie zostało skonfigurowane. Wywołaj najpierw /api/auth/mfa/setup");
        }

        // Weryfikacja kodu TOTP z oknem tolerancji ±30s + ochrona przed replay attack
        if (!mfaService.verifyCode(user.getMfaSecret(), request.code(), userId)) {
            log.warn("[MFA] Nieprawidłowy lub już użyty kod TOTP dla userId={}", userId);
            throw new BadCredentialsException("Nieprawidłowy kod MFA");
        }
        mfaAttemptLimiter.reset(userId);

        // Pierwsza weryfikacja: aktywuj MFA na koncie
        if (!user.isMfaEnabled()) {
            appUserRepository.enableMfa(userId);
            user.setMfaEnabled(true);
            log.info("[MFA] MFA aktywowane dla userId={}", userId);
        }

        // BE-249: nowy token zostaje w tej samej sesji logowania (sid), bo to nadal to samo urządzenie
        UUID sessionId = sessionIdOf(oldAccessToken);

        // BE-347: the whole login session (family) has now passed TOTP, so rotations inherit it. A token without sid
        // (issued before BE-249) cannot name a family: it gets the verified access token and nothing is marked.
        if (sessionId != null) {
            refreshTokenRepository.markMfaVerifiedBySessionId(userId, sessionId);
        } else {
            log.warn("[MFA] Token without sid (issued before BE-249): TOTP verified, no refresh-token family marked: "
                    + "userId={}", userId);
        }

        // Blacklista starego access tokenu (z mfaVerified=false)
        if (oldAccessToken != null) {
            blacklistAccessToken(oldAccessToken);
        }

        // Logowanie zakończone dopiero tutaj – ale TYLKO gdy poprzedzało je świeże logowanie hasłem.
        // Verify po refresh tokenu lub pierwsza aktywacja MFA w trwającej sesji nie zmieniają lastLoginAt.
        // BE-347: a forced password change still pending (set by an administrator after this login started) keeps the
        // login unfinished: the token stays PASSWORD_CHANGE-pending and changePassword() finishes the login.
        PendingAuth pending = pendingFor(user, true);
        if (pending == null && pendingLoginTracker.consume(userId)) {
            recordLogin(user);
        }

        // Wystaw nowy access token z mfaVerified=true (pełny tylko gdy nie czeka zmiana hasła)
        String newAccessToken = jwtService.issueAccessToken(user, getTenantName(user), true, sessionId, pending);
        log.info("[MFA] Weryfikacja TOTP pomyślna: userId={}", userId);
        return new MfaVerifyResult(newAccessToken, pending == PendingAuth.PASSWORD_CHANGE);
    }

    // =========================================================================
    // Change Password
    // =========================================================================

    /**
     * Zmienia hasło użytkownika i wystawia nową parę tokenów.
     *
     * <p>Przepływ:
     * <ol>
     *   <li>Weryfikacja aktualnego hasła przez bcrypt</li>
     *   <li>Walidacja siły nowego hasła (min 8 znaków, 1 cyfra, 1 wielka litera)</li>
     *   <li>Zapisanie nowego hasła i wyczyszczenie flagi {@code passwordResetRequired}</li>
     *   <li>Unieważnienie starego access tokenu (blacklista Redis)</li>
     *   <li>Unieważnienie wszystkich refresh tokenów użytkownika</li>
     *   <li>Wystawienie nowych tokenów W TEJ SAMEJ sesji logowania (sid): bieżące urządzenie zostaje zalogowane</li>
     *   <li>BE-249: sesje WebSocket POZOSTAŁYCH urządzeń są zamykane, a ich access tokeny unieważniane znacznikiem
     *       "unieważnione od" per sesja (po commicie, asynchronicznie)</li>
     * </ol>
     *
     * @param userId         UUID zalogowanego użytkownika (z JWT)
     * @param tenantId       UUID tenanta (z JWT, do pobrania encji)
     * @param request        request z aktualnym i nowym hasłem
     * @param oldAccessToken stary access token do blacklisty
     * @return nowa para tokenów
     * @throws BadCredentialsException  gdy aktualne hasło jest nieprawidłowe
     * @throws BusinessValidationException gdy nowe hasło nie spełnia wymagań siły
     */
    @Transactional
    @Override
    public LoginResponse changePassword(UUID userId, UUID tenantId,
                                        ChangePasswordRequest request, String oldAccessToken) {
        tenantGuc.apply(tenantId);
        AppUser user = appUserRepository.findById(userId)
                .orElseThrow(() -> new BadCredentialsException("Użytkownik nie istnieje"));

        // Weryfikacja aktualnego hasła
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            log.warn("[Auth] Zmiana hasła – nieprawidłowe aktualne hasło: userId={}", userId);
            throw new BadCredentialsException("Nieprawidłowe aktualne hasło");
        }

        // Walidacja siły nowego hasła: min 1 cyfra, min 1 wielka litera
        validatePasswordStrength(request.newPassword());

        // Wymuszona zmiana hasła kończy logowanie (login() zwrócił passwordResetRequired)
        boolean completesLogin = user.isPasswordResetRequired();

        // Zakoduj nowe hasło i zapisz
        String newHash = passwordEncoder.encode(request.newPassword());
        appUserRepository.updatePasswordAndClearReset(userId, newHash);

        // Unieważnij stary access token (blacklista Redis)
        blacklistAccessToken(oldAccessToken);

        // BE-249: bieżąca sesja logowania (sid starego tokenu; brak = token sprzed BE-249 -> nowa rodzina) i lista
        // POZOSTAŁYCH aktywnych sesji (przed unieważnieniem refresh tokenów) - dostaną znacznik unieważnienia
        UUID currentSessionId = sessionIdOf(oldAccessToken);
        // BE-347: the TOTP state of the session is carried over to the new family rows (read BEFORE the revoke); a
        // verified session does not ask for a second code. No sid = a new family = not verified.
        boolean familyMfaVerified = currentSessionId != null
                && refreshTokenRepository.existsMfaVerifiedBySessionId(userId, currentSessionId);
        if (currentSessionId == null) {
            currentSessionId = UUID.randomUUID();
        }
        java.util.List<UUID> otherSessionIds =
                refreshTokenRepository.findActiveSessionIdsExcept(userId, currentSessionId, Instant.now());
        // BE-354 (review N1): binding read (FOR SHARE on the device row) before the first write to refresh rows below
        Instant mobileExpiry = mobileExpiryOrNull(user, currentSessionId);

        // Unieważnij wszystkie refresh tokeny użytkownika (wymuszamy re-login na innych urządzeniach); bieżące
        // urządzenie dostaje poniżej nową parę w tej samej rodzinie
        int revokedCount = refreshTokenRepository.revokeAllByUserId(userId);
        log.debug("[Auth] Zmiana hasła: unieważniono {} refresh tokenów dla userId={}", revokedCount, userId);

        // Zaktualizuj lokalny stan encji (do wystawienia tokenu)
        user.setPasswordHash(newHash);
        user.setPasswordResetRequired(false);

        // Wystaw nowe tokeny (ta sama sesja logowania)
        // The password change is done (reset flag cleared), so the only step left can be TOTP.
        PendingAuth pending = pendingFor(user, familyMfaVerified);
        String newAccessToken = jwtService.issueAccessToken(user, getTenantName(user),
                !user.isMfaEnabled() || familyMfaVerified, currentSessionId, pending);
        String newRefreshTokenValue = createRefreshToken(user, currentSessionId, familyMfaVerified, mobileExpiry);

        // BE-249: samodzielna zmiana hasła wylogowuje POZOSTAŁE urządzenia (sesje WS + tokeny), bieżące zostaje
        try {
            webSocketSessionTerminator.closeOtherLoginSessions(user.getTenantId(), userId, currentSessionId,
                    otherSessionIds, SessionCloseReason.PASSWORD_CHANGED);
        } catch (RuntimeException e) {
            log.warn("[Auth] Nie udało się zlecić zamknięcia sesji WebSocket pozostałych urządzeń: {}", e.toString());
        }

        if (completesLogin) {
            if (pending != null) {
                pendingLoginTracker.markPending(userId); // dokończy verifyMfa()
            } else {
                // znacznik ustawiony w login() nie jest już potrzebny - bez tego późniejsza pierwsza
                // aktywacja MFA w ciągu 15 min zużyłaby go i przestawiła lastLoginAt
                pendingLoginTracker.consume(userId);
                recordLogin(user);
            }
        }

        log.info("[Auth] Hasło zmienione pomyślnie: userId={}, tenantId={}, pending={}", userId, tenantId, pending);
        return loginResponse(pending, newAccessToken, newRefreshTokenValue, jwtService.getAccessTokenTtlSeconds());
    }

    // =========================================================================
    // Force Password Reset (Super Admin / Admin)
    // =========================================================================

    /**
     * Wymusza zmianę hasła przy następnym logowaniu docelowego użytkownika.
     *
     * <p>Uprawnienia (SUPERVISOR nie ma dostępu do tego endpointu – refaktor ról):
     * <ul>
     *   <li>SUPER_ADMIN – może resetować dowolnego użytkownika (cross-tenant)</li>
     *   <li>ADMIN – tenant-scoped, może resetować wyłącznie użytkowników własnego tenanta</li>
     * </ul>
     *
     * <p>Skutki: ustawia {@code passwordResetRequired=true} i unieważnia
     * wszystkie aktywne refresh tokeny (wymusza wylogowanie ze wszystkich urządzeń).
     *
     * @param targetUserId  UUID użytkownika do zresetowania
     * @param callerTenantId UUID tenanta wywołującego (z JWT, null dla SUPER_ADMIN)
     * @param callerRole    rola wywołującego ("SUPER_ADMIN" lub "ADMIN")
     * @throws BusinessValidationException gdy użytkownik nie istnieje
     * @throws AccessDeniedException    gdy ADMIN próbuje resetować użytkownika innego tenanta
     */
    @Transactional
    @Override
    public void forcePasswordReset(UUID targetUserId, UUID callerTenantId, String callerRole) {
        // BE-387: tenant ADMIN works in its own tenant; SUPER_ADMIN (null) sees no tenant rows under RLS (follow-up)
        tenantGuc.apply(callerTenantId);
        // Lock order app_user -> refresh_token, the same as resetMfa and verifyMfaWithResult (and changePassword,
        // whose first write is the app_user UPDATE). Without this first step force-reset locked refresh_token rows
        // first and a concurrent reset/verify of the same account could deadlock (HTTP 500).
        appUserRepository.lockByIdForUpdate(targetUserId);
        AppUser target = appUserRepository.findById(targetUserId)
                .orElseThrow(() -> new BusinessValidationException("Użytkownik nie istnieje"));

        // ADMIN jest tenant-scoped – może resetować tylko użytkowników swojego tenanta.
        // SUPER_ADMIN (callerTenantId == null) omija tę weryfikację.
        if (!"SUPER_ADMIN".equals(callerRole) && !Objects.equals(target.getTenantId(), callerTenantId)) {
            log.warn("[Auth] {} próbuje force-reset użytkownika innego tenanta: " +
                     "callerTenant={}, targetUserId={}, targetTenant={}",
                     callerRole, callerTenantId, targetUserId, target.getTenantId());
            throw new AccessDeniedException("Możesz resetować hasła tylko użytkowników własnego tenanta");
        }

        // Bulk-update (@Modifying(clearAutomatically = true)) MUSI wykonać się przed zapisem
        // encji target – clearAutomatically wywołuje entityManager.clear() po zapytaniu, co
        // odrywa (detach) już załadowaną encję i odrzuca jej niezflushowane zmiany bez błędu.
        // Odwrócenie kolejności (save() przed revokeAllByUserId()) po cichu gubi
        // passwordResetRequired=true – flaga nigdy nie trafia do bazy mimo braku wyjątku.
        int revokedCount = refreshTokenRepository.revokeAllByUserId(targetUserId);
        log.info("[Auth] Force password reset: targetUserId={}, by role={}, unieważniono {} tokenów",
                targetUserId, callerRole, revokedCount);

        target.setPasswordResetRequired(true);
        appUserRepository.save(target);

        // BE-233: wszystkie refresh tokeny unieważnione - otwarte sesje WebSocket użytkownika też się kończą
        webSocketSessionTerminator.closeUserSessions(target.getTenantId(), targetUserId,
                SessionCloseReason.PASSWORD_RESET);
    }

    // =========================================================================
    // Reset MFA (BE-373)
    // =========================================================================

    @Transactional
    @Audited(action = "USER_MFA_RESET", entityType = "USER", entityIdParamIndex = 0)
    @Override
    public MfaResetResult resetMfa(UUID targetUserId, UUID callerUserId, UUID callerTenantId, String callerRole) {
        boolean superAdmin = "SUPER_ADMIN".equals(callerRole);
        tenantGuc.apply(callerTenantId); // BE-387 (SUPER_ADMIN target in a tenant: follow-up)

        // Row lock first (see AppUserRepository#lockByIdForUpdate): a concurrent reset or TOTP verify of the target
        // waits here, and the state read below is the committed one (a second concurrent reset sees MFA already off).
        appUserRepository.lockByIdForUpdate(targetUserId);
        AppUser target = appUserRepository.findById(targetUserId)
                .filter(u -> !u.isDeleted())
                .orElseThrow(() -> new BusinessValidationException("Użytkownik nie istnieje"));

        // ADMIN is tenant-scoped; a SUPER_ADMIN target has tenant_id NULL, so it never equals the tenant of an ADMIN.
        if (!superAdmin && (callerTenantId == null || !Objects.equals(target.getTenantId(), callerTenantId))) {
            // Security trail of a refused attempt (the audit entry exists only for a successful reset): a counter to
            // alert on and a structured WARN with ids only (no e-mail, no secret).
            String reason = target.getRole() == AppUser.UserRole.SUPER_ADMIN ? "SUPER_ADMIN_TARGET" : "FOREIGN_TENANT";
            meters.counter(METRIC_MFA_RESET_DENIED, "reason", reason).increment();
            log.warn("[Auth][Security] MFA reset refused: reason={}, actorId={}, actorRole={}, actorTenantId={}, " +
                     "targetId={}, targetTenantId={}",
                    reason, callerUserId, callerRole, callerTenantId, targetUserId, target.getTenantId());
            throw new AccessDeniedException("Możesz resetować MFA tylko użytkowników własnego tenanta");
        }

        if (targetUserId.equals(callerUserId)) {
            throw new MfaResetConflictException(MfaResetConflictException.Code.MFA_RESET_SELF,
                    "Nie można zresetować własnego MFA - poproś innego administratora");
        }
        if (!target.isMfaEnabled()) {
            throw new MfaResetConflictException(MfaResetConflictException.Code.MFA_NOT_ENABLED,
                    "Użytkownik nie ma aktywnego MFA");
        }

        // Same order as forcePasswordReset: the bulk update (clearAutomatically) detaches the loaded entity and drops
        // its unflushed changes, so it MUST run before the entity is modified and saved.
        int revokedCount = refreshTokenRepository.revokeAllByUserId(targetUserId);

        target.setMfaEnabled(false);
        target.setMfaSecret(null);
        appUserRepository.save(target);
        resetMfaAttemptsAfterCommit(targetUserId);

        log.info("[Auth] Reset MFA: targetUserId={}, tenantId={}, by userId={} role={}, unieważniono {} tokenów",
                targetUserId, target.getTenantId(), callerUserId, callerRole, revokedCount);

        // All refresh tokens are revoked - the open WebSocket sessions end and the access tokens issued before this
        // moment are rejected (revoked-since marker written by the terminator).
        webSocketSessionTerminator.closeUserSessions(target.getTenantId(), targetUserId, SessionCloseReason.MFA_RESET);

        return new MfaResetResult(targetUserId, target.getTenantId(), target.getRole().name(), false);
    }

    /** Clears the TOTP attempt counter only once the reset is committed (a rollback must not relax the limit). */
    private void resetMfaAttemptsAfterCommit(UUID userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    mfaAttemptLimiter.reset(userId);
                }
            });
        } else {
            mfaAttemptLimiter.reset(userId);
        }
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    /**
     * Zwraca nazwę tenanta użytkownika – lub {@code null} dla SUPER_ADMIN (bez tenanta),
     * żeby nie wołać {@code tenantService.findTenantEntity(null)}.
     */
    private String getTenantName(AppUser user) {
        if (user.getTenantId() == null) {
            return null;
        }
        return tenantService.findTenantEntity(user.getTenantId())
                .map(Tenant::getName)
                .orElse(user.getTenantId().toString());
    }

    /** Claim {@code sid} z podpisanego access tokenu; {@code null} gdy brak tokenu, claimu albo token nieważny. */
    private UUID sessionIdOf(String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            return null;
        }
        JwtClaims claims = jwtParser.parseQuiet(accessToken);
        return claims == null ? null : claims.sessionId();
    }

    /** BE-249: odrzuca logowanie użytkownika nieaktywnego tenanta (SUPER_ADMIN bez tenanta pomijany). */
    private void assertTenantActive(AppUser user) {
        if (tenantStatusGate.isBlocked(user.getTenantId())) {
            log.warn("[Auth] Próba logowania użytkownika nieaktywnego tenanta: userId={}, tenantId={}",
                    user.getId(), user.getTenantId());
            throw new DisabledException("Tenant jest nieaktywny");
        }
    }

    /**
     * BE-347: the step an account still owes at this moment. A forced password change comes BEFORE TOTP; TOTP is owed
     * by an MFA account whose login session (refresh-token family) has not passed it. {@code null} = full token.
     */
    private static PendingAuth pendingFor(AppUser user, boolean familyMfaVerified) {
        if (user.isPasswordResetRequired()) {
            return PendingAuth.PASSWORD_CHANGE;
        }
        if (user.isMfaEnabled() && !familyMfaVerified) {
            return PendingAuth.MFA;
        }
        return null;
    }

    /** Response flags follow the step: password change -> passwordResetRequired, TOTP -> mfaRequired. */
    private static LoginResponse loginResponse(PendingAuth pending, String accessToken, String refreshToken, long ttl) {
        if (pending == PendingAuth.PASSWORD_CHANGE) {
            return LoginResponse.passwordResetRequired(accessToken, refreshToken, ttl);
        }
        if (pending == PendingAuth.MFA) {
            return LoginResponse.mfaRequired(accessToken, refreshToken, ttl);
        }
        return LoginResponse.of(accessToken, refreshToken, ttl);
    }

    /**
     * @param mobileExpiry expiry of a family bound to an active mobile device (BE-354: sliding, default 30 days), or
     *                     {@code null} for a web family; read by {@link #mobileExpiryOrNull} BEFORE any refresh row of
     *                     the transaction is written (lock order, review N1)
     */
    private String createRefreshToken(AppUser user, UUID sessionId, boolean mfaVerified, Instant mobileExpiry) {
        return createRefreshTokenEntity(user, sessionId, mfaVerified, mobileExpiry).getToken();
    }

    private RefreshToken createRefreshTokenEntity(AppUser user, UUID sessionId, boolean mfaVerified,
                                                  Instant mobileExpiry) {
        String tokenValue = jwtService.generateRefreshTokenValue();
        Instant expiresAt = laterOf(jwtService.refreshTokenExpiresAt(), mobileExpiry);

        RefreshToken refreshToken = RefreshToken.builder()
                .userId(user.getId())
                .tenantId(user.getTenantId())
                .sessionId(sessionId)
                .mfaVerified(mfaVerified)
                .token(tokenValue)
                .expiresAt(expiresAt)
                .revoked(false)
                .build();

        refreshTokenRepository.save(refreshToken);
        log.debug("[Auth] Zapisano refresh token dla userId={}, expiresAt={}", user.getId(), expiresAt);
        return refreshToken;
    }

    /**
     * BE-354: expiry of a mobile family, or {@code null} for a web one. The binding is read for the TOKEN OWNER's tenant
     * (not {@code TenantContext}: the public {@code /api/auth/refresh} has none), inside the surrounding transaction -
     * the service sets {@code app.current_tenant_id} itself, otherwise FORCE RLS would return no rows and the TTL would
     * silently stay at the web value. No try/catch on purpose: a failed SQL statement aborts the PostgreSQL transaction,
     * so swallowing it would only move the failure to the next statement.
     */
    private Instant mobileExpiryOrNull(AppUser user, UUID sessionId) {
        if (user.getTenantId() == null || sessionId == null) {
            return null;
        }
        return mobileDeviceService.mobileRefreshTtl(user.getTenantId(), user.getId(), sessionId)
                .map(ttl -> Instant.now().plus(ttl)).orElse(null);
    }

    private static Instant laterOf(Instant a, Instant b) {
        return b != null && b.isAfter(a) ? b : a;
    }

    /**
     * Dodaje access token do blacklisty Redis.
     *
     * <p>TTL wpisu Redis = rzeczywisty czas wygaśnięcia z claim {@code exp} tokenu.
     * Wcześniej używaliśmy {@code now + konfiguracja_ttl} jako przybliżenia – to błąd,
     * bo token wystawiony godzinę temu miałby w Redis TTL dłuższy niż jego faktyczna
     * ważność. Teraz pobieramy {@code expiresAt} bezpośrednio z {@link JwtClaims}.
     *
     * <p>Jeśli token jest już wygasły ({@code parseQuiet} zwraca null) – blacklista
     * nie jest potrzebna, token i tak zostanie odrzucony przez parser JWT.
     */
    private void blacklistAccessToken(String accessToken) {
        if (accessToken == null || accessToken.isBlank()) {
            return;
        }
        try {
            // parseQuiet zwraca null gdy token wygasł lub jest nieprawidłowy –
            // w takim przypadku nie trzeba blacklistować
            JwtClaims claims = jwtParser.parseQuiet(accessToken);
            if (claims != null) {
                Instant expiresAt;
                if (claims.expiresAt() != null) {
                    // Używamy rzeczywistego exp z tokenu (nie TTL z konfiguracji)
                    expiresAt = claims.expiresAt();
                } else {
                    // Fallback: token bez exp claim – używamy konfiguracji jako bezpieczne przybliżenie
                    log.warn("[Auth] Token nie ma claim exp – używam TTL z konfiguracji jako fallback");
                    expiresAt = Instant.now().plusSeconds(jwtService.getAccessTokenTtlSeconds());
                }
                tokenBlacklistService.blacklist(accessToken, expiresAt);
            }
        } catch (Exception e) {
            log.warn("[Auth] Nie udało się dodać tokenu do blacklisty: {}", e.getMessage());
        }
    }

    /**
     * Waliduje siłę hasła: min 8 znaków (sprawdzane przez Bean Validation),
     * min 1 cyfra, min 1 wielka litera.
     *
     * @param password hasło w plain text
     * @throws BusinessValidationException gdy hasło nie spełnia wymagań
     */
    private void validatePasswordStrength(String password) {
        boolean hasDigit = password.chars().anyMatch(Character::isDigit);
        boolean hasUppercase = password.chars().anyMatch(Character::isUpperCase);

        if (!hasDigit || !hasUppercase) {
            throw new BusinessValidationException(
                    "Nowe hasło nie spełnia wymagań: musi zawierać min. 1 cyfrę i min. 1 wielką literę"
            );
        }
    }
}
