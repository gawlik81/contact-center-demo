package com.contactcenter.api.public_;

import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantLookupRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Publiczne endpointy – dostępne bez JWT (strona logowania itp.).
 *
 * <p>Ścieżka /api/public/** jest dodana do listy permitAll w SecurityConfig
 * oraz {@code PublicPathsConfig.PUBLIC_PREFIXES} (używane przez JwtAuthFilter i TenantFilter).
 */
@RestController
@RequestMapping("/api/public")
@RequiredArgsConstructor
@Tag(name = "Public", description = "Endpointy publiczne (bez autentykacji)")
public class PublicController {

    private final TenantService tenantService;
    private final UserService userService;
    private final TenantLookupRateLimiter tenantLookupRateLimiter;

    /**
     * Lista aktywnych tenantów do wyświetlenia na stronie logowania.
     *
     * <p>Zwraca wyłącznie ACTIVE tenanty – deaktywowane nie powinny być widoczne
     * na stronie logowania. Odpowiedź zawiera tylko id i name (minimalne dane
     * potrzebne do renderowania listy wyboru organizacji).
     */
    @GetMapping("/tenants")
    @Operation(summary = "Lista aktywnych organizacji (publiczna)",
               description = "Zwraca id i name aktywnych tenantów do selecta na stronie logowania.")
    public ResponseEntity<List<TenantDto>> listActiveTenants() {
        List<TenantDto> tenants = tenantService.getActiveTenants().stream()
                .map(t -> new TenantDto(t.getId(), t.getName()))
                .toList();
        return ResponseEntity.ok(tenants);
    }

    /**
     * Lista aktywnych tenantów powiązanych z podanym adresem e-mail, wraz z flagą
     * informującą czy e-mail należy do konta SUPER_ADMIN (logowanie globalne, refaktor ról).
     *
     * <p>Używane w flow "email-first" na stronie logowania: użytkownik wpisuje e-mail,
     * a frontend wyświetla dropdown tylko z organizacjami, do których ten e-mail należy –
     * lub, gdy {@code superAdminAccount=true}, pomija krok wyboru tenanta.
     *
     * <p><strong>Bezpieczeństwo:</strong>
     * <ul>
     *   <li>Pusta lista i {@code superAdminAccount=false} zamiast 404 gdy e-mail nie istnieje –
     *       nie ujawniamy czy e-mail jest zarejestrowany.</li>
     *   <li>E-mail NIE jest logowany (PII).</li>
     *   <li>Endpoint jest publiczny i nie wymaga JWT.</li>
     * </ul>
     *
     * @param request ciało żądania z polem {@code email}; walidacja: niepusty, poprawny format
     * @return HTTP 200 z {@link TenantsByEmailResponse}, HTTP 422 przy błędnej walidacji lub HTTP 429 po
     *         przekroczeniu limitu żądań (BE-414)
     */
    @PostMapping("/tenants-by-email")
    @Operation(
            summary = "Tenanty powiązane z adresem e-mail (email-first flow)",
            description = """
                    Zwraca aktywne organizacje, w których istnieje aktywny użytkownik z podanym e-mailem,
                    oraz flagę superAdminAccount (czy e-mail należy do globalnego konta SUPER_ADMIN).
                    Zawsze zwraca HTTP 200 – pusta lista / superAdminAccount=false oznacza brak dopasowania
                    (nie ujawniamy istnienia e-maila). Każda organizacja niesie mobileAppEnabled (BE-407): ustawienie
                    tenanta, nie konta; aplikacja mobilna blokuje logowanie przed hasłem, gdy jest false.
                    Limit żądań (BE-414): per IP klienta i per e-mail w oknie (domyślnie 200 / 10 na 15 min);
                    po przekroczeniu HTTP 429 (ProblemDetail, nagłówek Retry-After). Liczone jest każde żądanie,
                    niezależnie od tego, czy e-mail istnieje, więc 429 nie ujawnia istnienia konta.
                    """,
            responses = {
                @ApiResponse(responseCode = "200", description = "Organizacje e-maila (może być pusta lista)"),
                @ApiResponse(responseCode = "422", description = "Nieprawidłowy e-mail"),
                @ApiResponse(responseCode = "429", description = "Przekroczono limit żądań (Retry-After w sekundach)")
            }
    )
    public ResponseEntity<TenantsByEmailResponse> findTenantsByEmail(
            @Valid @RequestBody TenantsByEmailRequest request,
            HttpServletRequest httpRequest
    ) {
        // BE-414: count every request BEFORE the lookup (the refusal must not depend on whether the account exists).
        // getRemoteAddr() is the real client address: Tomcat's RemoteIpValve resolves X-Forwarded-For only from trusted
        // proxies (SERVER_TRUSTED_PROXIES, BE-354) - the same source the login limiter uses.
        tenantLookupRateLimiter.checkAndIncrement(httpRequest.getRemoteAddr(), request.email());
        List<TenantByEmailDto> tenants = userService
                .findActiveTenantsByUserEmail(request.email())
                .stream()
                .map(row -> new TenantByEmailDto(
                        UUID.fromString(row[0].toString()),
                        row[1].toString(),
                        Boolean.TRUE.equals(row[2]) // tenant.mobile_app_enabled is NOT NULL (V171)
                ))
                .toList();
        boolean superAdminAccount = userService.isSuperAdminEmail(request.email());
        return ResponseEntity.ok(new TenantsByEmailResponse(tenants, superAdminAccount));
    }

    // =========================================================================
    // DTOs
    // =========================================================================

    public record TenantDto(UUID id, String name) {}

    /**
     * Organizacja w odpowiedzi {@code tenants-by-email}.
     *
     * @param mobileAppEnabled czy administrator włączył aplikację mobilną w tej organizacji (BE-407); ustawienie
     *                         tenanta, nie konta. Celowo tylko tutaj (zestaw organizacji dla e-maila), nie w
     *                         {@code GET /tenants}, żeby nie ujawniać ustawienia wszystkich tenantów.
     */
    public record TenantByEmailDto(
            UUID id,
            String name,
            @Schema(description = "Czy aplikacja mobilna jest włączona w organizacji (aplikacja blokuje logowanie "
                    + "przed hasłem, gdy false)")
            boolean mobileAppEnabled) {}

    /**
     * Odpowiedź {@code POST /api/public/tenants-by-email}.
     *
     * @param tenants           aktywne organizacje powiązane z e-mailem (może być pusta)
     * @param superAdminAccount czy e-mail należy do aktywnego globalnego konta SUPER_ADMIN –
     *                          frontend pomija wtedy krok wyboru tenanta w formularzu logowania
     */
    public record TenantsByEmailResponse(List<TenantByEmailDto> tenants, boolean superAdminAccount) {}

    /**
     * Ciało żądania dla {@code POST /api/public/tenants-by-email}.
     *
     * @param email adres e-mail; wymagany, musi mieć poprawny format RFC 5322
     */
    public record TenantsByEmailRequest(
            @NotBlank(message = "Email jest wymagany")
            @Email(message = "Nieprawidłowy format adresu e-mail")
            String email
    ) {}
}
