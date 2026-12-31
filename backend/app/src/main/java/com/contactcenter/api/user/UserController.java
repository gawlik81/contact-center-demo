package com.contactcenter.api.user;

import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.user.dto.*;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.UUID;

// Uwaga: max page size jest globalnie ograniczony przez spring.data.web.pageable.max-page-size=100
// (application.yml). Adnotacja @PageableDefault(max=100) jest duplikacją – zostawiamy
// konfigurację globalną jako source of truth.

/**
 * Kontroler REST zarządzający użytkownikami i agentami w tenancie.
 *
 * <p>Implementuje BE-008: User/Agent CRUD API ze skills.
 *
 * <p>Endpointy:
 * <ul>
 *   <li>POST   /api/users               – tworzenie użytkownika (ADMIN)</li>
 *   <li>GET    /api/users               – lista użytkowników z paginacją (ADMIN/SUPERVISOR)</li>
 *   <li>GET    /api/users/skills        – lista unikalnych skills tenanta (ADMIN/SUPERVISOR)</li>
 *   <li>GET    /api/users/{id}          – szczegóły użytkownika (ADMIN/SUPERVISOR)</li>
 *   <li>PATCH  /api/users/{id}          – aktualizacja użytkownika (ADMIN pełna; SUPERVISOR wyłącznie skills agenta)</li>
 *   <li>DELETE /api/users/{id}          – soft delete (ADMIN)</li>
 *   <li>PATCH  /api/users/{id}/status   – zmiana statusu agenta (AGENT/SUPERVISOR/ADMIN)</li>
 * </ul>
 *
 * <p>Refaktor ról: SUPERVISOR stracił zarządzanie użytkownikami (tworzenie, usuwanie,
 * edycja danych) – zostaje mu wyłącznie modyfikacja skills agentów przez PATCH
 * (egzekwowane w {@code UserServiceImpl.updateUser}, bo @PreAuthorize nie wyrazi
 * ograniczenia "tylko pole X dla roli Y").
 *
 * <p>TenantId pobierany jest z {@link TenantContext} ustawionego przez {@code TenantFilter} –
 * SUPERVISOR zawsze operuje w swoim tenancie, nie może zarządzać użytkownikami innych tenantów.
 */
@Slf4j
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "User Management", description = "Zarządzanie użytkownikami i agentami w tenancie")
public class UserController {

    private final UserService userService;

    // =========================================================================
    // Tworzenie użytkownika
    // =========================================================================

    private com.contactcenter.domain.telephony.AgentAnswerClaims answerClaims;

    /** Optional only for the web-layer tests of this controller. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAnswerClaims(com.contactcenter.domain.telephony.AgentAnswerClaims answerClaims) {
        this.answerClaims = answerClaims;
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
        summary = "Utwórz użytkownika",
        description = "Tworzy nowego użytkownika w tenancie. Wyłącznie rola ADMIN – " +
                      "SUPERVISOR stracił zarządzanie użytkownikami w refaktorze ról. " +
                      "Dla roli AGENT sprawdzany jest limit max_agents tenanta. " +
                      "Hasło jest hashowane BCrypt(12) przed zapisem.",
        responses = {
            @ApiResponse(responseCode = "201", description = "Użytkownik utworzony"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "422", description = "Email zajęty lub przekroczono limit agentów")
        }
    )
    public ResponseEntity<UserResponse> createUser(
            @Valid @RequestBody CreateUserRequest request
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UserResponse response = userService.createUser(request, tenantId);

        URI location = ServletUriComponentsBuilder
                .fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.id())
                .toUri();

        return ResponseEntity.created(location).body(response);
    }

    // =========================================================================
    // Lista użytkowników
    // =========================================================================

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    @Operation(
        summary = "Lista użytkowników z paginacją",
        description = "Zwraca stronę użytkowników należących do tenanta zalogowanego użytkownika. " +
                      "Paginacja: parametry page, size, sort. " +
                      "Odpowiedź zawiera metadane paginacji: totalElements, totalPages, first, last.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Lista użytkowników z metadanymi paginacji"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień")
        }
    )
    public ResponseEntity<PagedResponse<UserResponse>> listUsers(
            @PageableDefault(size = 20, sort = "email") Pageable pageable,
            @Parameter(description = "Filtr po statusie użytkownika (np. ACTIVE, AVAILABLE, OFFLINE)")
            @RequestParam(required = false) String status,
            @Parameter(description = "Filtr po skillu agenta (szukanie w tablicy JSONB)")
            @RequestParam(required = false) String skill,
            @Parameter(description = "Filtr po roli (ADMIN, SUPERVISOR, AGENT)")
            @RequestParam(required = false) String role,
            @Parameter(description = "Wyszukiwanie po imieniu, nazwisku lub emailu (case-insensitive)")
            @RequestParam(required = false) String search
    ) {
        UUID tenantId = TenantContext.getTenantId();
        return ResponseEntity.ok(PagedResponse.from(userService.listUsers(tenantId, status, skill, role, search, pageable)));
    }

    // =========================================================================
    // Dane zalogowanego użytkownika
    // Uwaga: endpoint /me musi być PRZED /{id} żeby Spring nie interpretował
    // "me" jako UUID parametru ścieżki.
    // =========================================================================

    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Dane zalogowanego użytkownika",
        description = "Zwraca pełne dane użytkownika wynikające z JWT (userId z TenantContext). " +
                      "Używane do inicjalizacji stanu aplikacji po zalogowaniu (np. status agenta). " +
                      "Pole statusSince (ISO-8601 UTC, nullable) = początek bieżącego statusu agenta; null gdy nieznany. " +
                      "Pola wrażliwe (passwordHash, mfaSecret) nie są uwzględniane w odpowiedzi. " +
                      "Odpowiedź zawiera mfaEnabled (wszystkie role, także SUPER_ADMIN – konto platformy bez tenanta).",
        responses = {
            @ApiResponse(responseCode = "200", description = "Dane zalogowanego użytkownika"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "422", description = "Użytkownik nie istnieje")
        }
    )
    public ResponseEntity<UserResponse> getMe() {
        UUID userId = TenantContext.getUserId();
        // SUPER_ADMIN is a platform account without a tenant (tenant_id IS NULL, no tenantId in the context): the
        // branch is explicit, so every other role still needs a tenant (getTenantId() throws) and can never fall into
        // the NULL-tenant lookup. The lookup is by primary key + tenant, so it only returns the caller's own row.
        UUID tenantId = "SUPER_ADMIN".equals(TenantContext.getUserRole()) ? null : TenantContext.getTenantId();
        log.debug("[UserController] GET /me: userId={}, tenantId={}", userId, tenantId);
        UserResponse response = userService.getUser(userId, tenantId);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Lista unikalnych skills tenanta
    // Uwaga: endpoint /skills musi być PRZED /{id} żeby Spring nie interpretował
    // "skills" jako UUID parametru ścieżki.
    // =========================================================================

    @GetMapping("/skills")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    @Operation(
        summary = "Lista unikalnych skills w tenancie",
        description = "Zwraca zdeduplikowaną, posortowaną listę wszystkich skill tagów " +
                      "używanych przez użytkowników tenanta. " +
                      "Używana do uzupełnienia wyboru skills przy tworzeniu/edycji użytkownika.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Lista skills"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień")
        }
    )
    public ResponseEntity<List<String>> listSkills() {
        UUID tenantId = TenantContext.getTenantId();
        List<String> skills = userService.listSkills(tenantId);
        return ResponseEntity.ok(skills);
    }

    // =========================================================================
    // Szczegóły użytkownika
    // =========================================================================

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    @Operation(
        summary = "Szczegóły użytkownika",
        description = "Zwraca dane użytkownika. Pola wrażliwe (passwordHash, mfaSecret) " +
                      "nie są uwzględniane w odpowiedzi.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Dane użytkownika"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "422", description = "Użytkownik nie istnieje")
        }
    )
    public ResponseEntity<UserResponse> getUser(
            @Parameter(description = "UUID użytkownika", required = true)
            @PathVariable UUID id
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UserResponse response = userService.getUser(id, tenantId);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Aktualizacja użytkownika
    // =========================================================================

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    @Operation(
        summary = "Aktualizuj użytkownika",
        description = "Aktualizuje dane użytkownika (PATCH semantics). " +
                      "Pola null w żądaniu są ignorowane. " +
                      "Nie pozwala na zmianę email, roli ani hasła. " +
                      "SUPERVISOR może modyfikować wyłącznie pole skills, i tylko dla " +
                      "użytkowników z rolą AGENT (refaktor ról – utrata zarządzania " +
                      "użytkownikami). ADMIN może edytować firstName/lastName/skills " +
                      "dowolnego użytkownika tenanta. Pole mfaEnabled NIE jest obsługiwane (BE-373): " +
                      "każda wartość inna niż null daje 400 – reset MFA to POST /api/auth/mfa/reset/{userId}.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Użytkownik zaktualizowany"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji lub próba zmiany mfaEnabled"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień, lub SUPERVISOR próbuje zmienić " +
                                                              "coś poza skills agenta"),
            @ApiResponse(responseCode = "422", description = "Użytkownik nie istnieje")
        }
    )
    public ResponseEntity<UserResponse> updateUser(
            @Parameter(description = "UUID użytkownika", required = true)
            @PathVariable UUID id,
            @Valid @RequestBody UpdateUserRequest request
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UserResponse response = userService.updateUser(id, request, tenantId);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Soft delete
    // =========================================================================

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
        summary = "Usuń użytkownika (soft delete)",
        description = "Ustawia is_deleted=true i is_active=false (soft delete pattern). " +
                      "Wyłącznie rola ADMIN – SUPERVISOR stracił zarządzanie użytkownikami " +
                      "w refaktorze ról. " +
                      "Nie można usunąć agenta z aktywnymi kontaktami (HTTP 409). " +
                      "Nie można usunąć własnego konta (HTTP 422).",
        responses = {
            @ApiResponse(responseCode = "204", description = "Użytkownik usunięty"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "409", description = "Agent ma aktywne kontakty"),
            @ApiResponse(responseCode = "422", description = "Użytkownik nie istnieje lub próba usunięcia własnego konta")
        }
    )
    public ResponseEntity<Void> deleteUser(
            @Parameter(description = "UUID użytkownika do usunięcia", required = true)
            @PathVariable UUID id
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID requestingUserId = TenantContext.getUserId();
        userService.deleteUser(id, tenantId, requestingUserId);
        return ResponseEntity.noContent().build();
    }

    // =========================================================================
    // Zmiana statusu agenta
    // =========================================================================

    @PatchMapping("/me/status")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Zmień własny status agenta",
        description = "Zmienia status dostępności zalogowanego agenta (userId z JWT). " +
                      "Dozwolone statusy: AVAILABLE, BUSY, BREAK, AFTER_CONTACT.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Status zmieniony"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "422", description = "Niedozwolony status")
        }
    )
    public ResponseEntity<UserResponse> updateOwnStatus(
            @Valid @RequestBody UpdateStatusRequest request
    ) {
        UUID userId = TenantContext.getUserId();
        UUID tenantId = TenantContext.getTenantId();
        // BE-433: the browser's BUSY of an offer that was lost meanwhile must not overwrite BREAK / AVAILABLE
        if (answerClaims != null && request.status() == com.contactcenter.domain.user.AppUser.UserStatus.BUSY
                && answerClaims.isOfferMissed(tenantId, userId)) {
            throw new com.contactcenter.domain.exception.InvalidOperationException("OFFER_MISSED",
                    "Połączenie nie zostało zestawione - status pozostaje bez zmian");
        }
        UserResponse response = userService.updateStatus(userId, request, tenantId);
        return ResponseEntity.ok(response);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Zmień status agenta",
        description = "Zmienia status dostępności agenta. " +
                      "Agent może zmieniać tylko własny status. " +
                      "SUPERVISOR/ADMIN mogą zmieniać status dowolnego agenta w tenancie. " +
                      "Dozwolone statusy: AVAILABLE, BUSY, BREAK, AFTER_CONTACT. " +
                      "Zmiana statusu publikuje event na RabbitMQ (agent.status.changed) " +
                      "i aktualizuje Redis (session:agent:{userId}, TTL 8h).",
        responses = {
            @ApiResponse(responseCode = "200", description = "Status zmieniony"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "422", description = "Użytkownik nie istnieje lub niedozwolony status")
        }
    )
    public ResponseEntity<UserResponse> updateStatus(
            @Parameter(description = "UUID agenta", required = true)
            @PathVariable UUID id,
            @Valid @RequestBody UpdateStatusRequest request
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UserResponse response = userService.updateStatus(id, request, tenantId);
        return ResponseEntity.ok(response);
    }
}
