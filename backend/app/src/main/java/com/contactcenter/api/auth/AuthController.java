package com.contactcenter.api.auth;

import com.contactcenter.api.auth.dto.ChangePasswordRequest;
import com.contactcenter.api.auth.dto.LoginRequest;
import com.contactcenter.api.auth.dto.LoginResponse;
import com.contactcenter.api.auth.dto.LogoutRequest;
import com.contactcenter.api.auth.dto.MfaSetupResponse;
import com.contactcenter.api.auth.dto.MfaVerifyRequest;
import com.contactcenter.api.auth.dto.RefreshRequest;
import com.contactcenter.domain.user.AuthService;
import com.contactcenter.security.AppUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Kontroler REST obsługujący autentykację i zarządzanie tokenami.
 *
 * <p>Endpointy:
 * <ul>
 *   <li>{@code POST /api/auth/login}              – logowanie (publiczny)</li>
 *   <li>{@code POST /api/auth/refresh}             – odświeżenie tokenów (publiczny)</li>
 *   <li>{@code POST /api/auth/logout}              – wylogowanie (wymaga JWT)</li>
 *   <li>{@code POST /api/auth/logout-all}          – wylogowanie ze wszystkich urządzeń</li>
 *   <li>{@code GET  /api/auth/mfa/setup}           – generowanie TOTP secret + QR code</li>
 *   <li>{@code POST /api/auth/mfa/verify}          – weryfikacja kodu TOTP</li>
 *   <li>{@code POST /api/auth/change-password}     – zmiana hasła (wymaga JWT)</li>
 *   <li>{@code POST /api/auth/force-reset/{userId}} – wymuszenie zmiany hasła (SUPER_ADMIN/ADMIN)</li>
 *   <li>{@code POST /api/auth/mfa/reset/{userId}}  – reset MFA użytkownika (SUPER_ADMIN/ADMIN, BE-373)</li>
 * </ul>
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "Authentication", description = "Logowanie, refresh tokenów, MFA")
public class AuthController {

    private static final String BEARER_PREFIX = "Bearer ";

    private final AuthService authService;

    // =========================================================================
    // Login
    // =========================================================================

    @PostMapping("/login")
    @Operation(
        summary = "Logowanie użytkownika",
        description = "Weryfikuje dane logowania i zwraca parę access/refresh tokenów. " +
                      "Gdy użytkownik ma aktywne MFA, pole mfaRequired=true – wymagana weryfikacja TOTP. " +
                      "Gdy wymagana zmiana hasła, pole passwordResetRequired=true – klient musi wywołać " +
                      "POST /api/auth/change-password. Rate limit: 5 prób / 15 min / IP.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Zalogowano pomyślnie"),
            @ApiResponse(responseCode = "400", description = "Nieprawidłowe dane wejściowe"),
            @ApiResponse(responseCode = "401", description = "Nieprawidłowe dane logowania"),
            @ApiResponse(responseCode = "429", description = "Zbyt wiele prób logowania")
        }
    )
    public ResponseEntity<LoginResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest
    ) {
        String ip = httpRequest.getRemoteAddr();
        LoginResponse response = authService.login(request, ip);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Token Refresh
    // =========================================================================

    @PostMapping("/refresh")
    @Operation(
        summary = "Odświeżenie tokenów (token rotation)",
        description = "Wymienia refresh token na nową parę access/refresh tokenów. " +
                      "Stary refresh token jest natychmiast unieważniany. Okno tolerancji (BE-406, domyślnie 60 s, " +
                      "auth.refresh.rotation-grace): jeśli odpowiedź zginęła, ponowienie ze świeżo obróconym tokenem w tym " +
                      "oknie zwraca TEGO SAMEGO następcę (ten sam refresh token, nowy access token), bez drugiej rotacji i " +
                      "bez przedłużania jego ważności. Po oknie, albo gdy rodzina została unieważniona (wylogowanie, reset " +
                      "hasła/MFA, dezaktywacja, wyłączenie aplikacji mobilnej), odpowiedź to 401 jak zwykle.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Tokeny odświeżone"),
            @ApiResponse(responseCode = "401", description = "Nieprawidłowy lub wygasły refresh token")
        }
    )
    public ResponseEntity<LoginResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        LoginResponse response = authService.refresh(request);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Logout
    // =========================================================================

    @PostMapping("/logout")
    @SecurityRequirement(name = "Bearer Authentication")
    @Operation(
        summary = "Wylogowanie",
        description = "Dodaje access token do blacklisty Redis i unieważnia refresh token w DB.",
        responses = {
            @ApiResponse(responseCode = "204", description = "Wylogowano pomyślnie"),
            @ApiResponse(responseCode = "401", description = "Brak lub nieprawidłowy token")
        }
    )
    public ResponseEntity<Void> logout(
            @Valid @RequestBody LogoutRequest request,
            HttpServletRequest httpRequest
    ) {
        String accessToken = extractBearerToken(httpRequest);
        authService.logout(accessToken, request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout-all")
    @SecurityRequirement(name = "Bearer Authentication")
    @Operation(
        summary = "Wylogowanie ze wszystkich urządzeń",
        description = "Unieważnia wszystkie aktywne refresh tokeny użytkownika.",
        responses = {
            @ApiResponse(responseCode = "204", description = "Wylogowano ze wszystkich urządzeń"),
            @ApiResponse(responseCode = "401", description = "Brak lub nieprawidłowy token")
        }
    )
    public ResponseEntity<Void> logoutAll(
            @AuthenticationPrincipal AppUserDetails userDetails,
            HttpServletRequest httpRequest
    ) {
        String accessToken = extractBearerToken(httpRequest);
        authService.logoutAll(accessToken, userDetails.getUserId());
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // MFA
    // =========================================================================

    @GetMapping("/mfa/setup")
    @SecurityRequirement(name = "Bearer Authentication")
    @Operation(
        summary = "Inicjalizacja MFA",
        description = "Generuje TOTP secret i URI QR code do zeskanowania w Google Authenticator. " +
                      "Po zeskanowaniu QR kodu wywołaj POST /api/auth/mfa/verify aby aktywować MFA. " +
                      "qrCodeUri to data URI PNG. Odpowiedź zawiera sekret TOTP: Cache-Control: no-store.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Secret i QR code wygenerowane"),
            @ApiResponse(responseCode = "409", description = "MFA już aktywne"),
            @ApiResponse(responseCode = "401", description = "Brak autentykacji")
        }
    )
    public ResponseEntity<MfaSetupResponse> mfaSetup(
            @AuthenticationPrincipal AppUserDetails userDetails
    ) {
        MfaSetupResponse response = authService.setupMfa(
                userDetails.getUserId(),
                userDetails.getEmail()
        );
        // The body carries the TOTP secret and its QR code: never stored by a browser or a proxy. Set explicitly, not
        // left to the Spring Security default header writer (that one is a global setting that could be turned off).
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    @PostMapping("/mfa/verify")
    @SecurityRequirement(name = "Bearer Authentication")
    @Operation(
        summary = "Weryfikacja kodu TOTP",
        description = "Weryfikuje 6-cyfrowy kod TOTP z aplikacji MFA. " +
                      "Przy pierwszym wywołaniu aktywuje MFA na koncie. " +
                      "Zwraca nowy access token z claim mfaVerified=true; cała sesja logowania (rodzina refresh " +
                      "tokenów) staje się zweryfikowana, więc kolejne /refresh nie żądają kodu (BE-347). " +
                      "Limit: 5 błędnych kodów / 15 min / użytkownik.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Kod TOTP prawidłowy"),
            @ApiResponse(responseCode = "400", description = "Nieprawidłowy format kodu"),
            @ApiResponse(responseCode = "401", description = "Nieprawidłowy kod TOTP"),
            @ApiResponse(responseCode = "429", description = "Zbyt wiele prób (Retry-After)")
        }
    )
    public ResponseEntity<Map<String, Object>> mfaVerify(
            @Valid @RequestBody MfaVerifyRequest request,
            @AuthenticationPrincipal AppUserDetails userDetails,
            HttpServletRequest httpRequest
    ) {
        String oldAccessToken = extractBearerToken(httpRequest);
        AuthService.MfaVerifyResult result = authService.verifyMfaWithResult(
                userDetails.getUserId(),
                request,
                oldAccessToken
        );
        // passwordResetRequired only when the token is PASSWORD_CHANGE-pending (absent otherwise)
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("accessToken", result.accessToken());
        body.put("tokenType", "Bearer");
        if (result.passwordResetRequired()) {
            body.put("passwordResetRequired", true);
        }
        return ResponseEntity.ok(body);
    }

    // =========================================================================
    // Change Password
    // =========================================================================

    @PostMapping("/change-password")
    @SecurityRequirement(name = "Bearer Authentication")
    @Operation(
        summary = "Zmiana hasła",
        description = "Zmienia hasło użytkownika. Wymagane: aktualne hasło (weryfikacja) i nowe hasło " +
                      "(min 8 znaków, min 1 cyfra, min 1 wielka litera). " +
                      "Po zmianie stary access token jest unieważniany – odpowiedź zawiera nowe tokeny. " +
                      "Wymagany jest ważny JWT (Bearer token).",
        responses = {
            @ApiResponse(responseCode = "200", description = "Hasło zmienione, nowe tokeny"),
            @ApiResponse(responseCode = "401", description = "Nieprawidłowe aktualne hasło lub brak JWT"),
            @ApiResponse(responseCode = "422", description = "Walidacja lub zbyt słabe nowe hasło")
        }
    )
    public ResponseEntity<LoginResponse> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            @AuthenticationPrincipal AppUserDetails userDetails,
            HttpServletRequest httpRequest
    ) {
        String oldAccessToken = extractBearerToken(httpRequest);
        LoginResponse response = authService.changePassword(
                userDetails.getUserId(),
                userDetails.getTenantId(),
                request,
                oldAccessToken
        );
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Force Password Reset (Admin / Supervisor)
    // =========================================================================

    @PostMapping("/force-reset/{userId}")
    @SecurityRequirement(name = "Bearer Authentication")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN')")
    @Operation(
        summary = "Wymuś zmianę hasła użytkownika",
        description = "Ustawia flagę passwordResetRequired=true i unieważnia wszystkie sesje docelowego " +
                      "użytkownika. Przy następnym logowaniu użytkownik będzie zmuszony do zmiany hasła. " +
                      "SUPER_ADMIN może resetować dowolnego użytkownika (dowolny tenant). " +
                      "ADMIN – wyłącznie użytkowników własnego tenanta. SUPERVISOR nie ma dostępu " +
                      "(refaktor ról – utrata zarządzania użytkownikami, zostaje tylko modyfikacja " +
                      "skills agentów).",
        responses = {
            @ApiResponse(responseCode = "204", description = "Flaga ustawiona, sesje unieważnione"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień lub cross-tenant"),
            @ApiResponse(responseCode = "422", description = "Użytkownik nie istnieje")
        }
    )
    public ResponseEntity<Void> forcePasswordReset(
            @PathVariable UUID userId,
            @AuthenticationPrincipal AppUserDetails userDetails
    ) {
        authService.forcePasswordReset(
                userId,
                userDetails.getTenantId(),
                userDetails.getRole()
        );
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // Reset MFA (SUPER_ADMIN / ADMIN) - BE-373
    // =========================================================================

    @PostMapping("/mfa/reset/{userId}")
    @SecurityRequirement(name = "Bearer Authentication")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN')")
    @Operation(
        summary = "Zresetuj MFA użytkownika",
        description = "Wyłącza MFA wskazanego użytkownika (utrata urządzenia): mfa_enabled=false, usuwa sekret TOTP, " +
                      "unieważnia wszystkie jego refresh tokeny, access tokeny wystawione przed resetem i sesje " +
                      "WebSocket. Użytkownik skonfiguruje MFA ponownie przez GET /api/auth/mfa/setup + " +
                      "POST /api/auth/mfa/verify. Audyt: USER_MFA_RESET (bez sekretu). " +
                      "SUPER_ADMIN resetuje dowolnego użytkownika; ADMIN wyłącznie użytkowników własnego tenanta " +
                      "(konto SUPER_ADMIN i obcy tenant: 403). SUPERVISOR i AGENT: 403. " +
                      "Operacja NIE jest idempotentna: konto bez aktywnego MFA daje 409 MFA_NOT_ENABLED " +
                      "(klient odświeża stan), a reset własnego MFA 409 MFA_RESET_SELF. Użytkownik w trakcie " +
                      "konfiguracji (mfa_enabled=false, sekret zapisany przez /mfa/setup) też dostaje 409 " +
                      "MFA_NOT_ENABLED: nie ma czego resetować, a on sam może po prostu powtórzyć setup " +
                      "(nowy sekret nadpisuje stary). " +
                      "Zakres sprawdzany jest po znalezieniu użytkownika (jak w force-reset): nieistniejący id daje " +
                      "422, a istniejący poza zakresem ADMIN-a (obcy tenant, konto SUPER_ADMIN) 403, więc " +
                      "odpowiedź ujawnia istnienie identyfikatora (UUID, świadomie zaakceptowane, spójne z " +
                      "force-reset). Odmowy 403 są liczone (security.mfa.reset.denied) i logowane. " +
                      "Równoległe resety tego samego konta są serializowane blokadą wiersza: drugi dostaje 409 " +
                      "MFA_NOT_ENABLED. " +
                      "Kody 409 w polu problem+json 'code'. Token niedokończonego logowania (pending) nie ma " +
                      "dostępu do tego endpointu.",
        responses = {
            @ApiResponse(responseCode = "204", description = "MFA zresetowane, sesje użytkownika unieważnione"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień, obcy tenant lub konto SUPER_ADMIN (dla ADMIN)"),
            @ApiResponse(responseCode = "409", description = "code=MFA_RESET_SELF (własne konto) lub code=MFA_NOT_ENABLED"),
            @ApiResponse(responseCode = "422", description = "Użytkownik nie istnieje")
        }
    )
    public ResponseEntity<Void> resetMfa(
            @PathVariable UUID userId,
            @AuthenticationPrincipal AppUserDetails userDetails
    ) {
        authService.resetMfa(
                userId,
                userDetails.getUserId(),
                userDetails.getTenantId(),
                userDetails.getRole()
        );
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    private String extractBearerToken(HttpServletRequest request) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (StringUtils.hasText(authHeader) && authHeader.startsWith(BEARER_PREFIX)) {
            return authHeader.substring(BEARER_PREFIX.length()).trim();
        }
        return null;
    }
}
