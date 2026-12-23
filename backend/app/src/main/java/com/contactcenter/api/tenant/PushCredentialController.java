package com.contactcenter.api.tenant;

import com.contactcenter.api.tenant.dto.PushCredentialStatusResponse;
import com.contactcenter.domain.tenant.PushCredentialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Push Credential FCM of a tenant's Twilio account (BE-351, EPIC-36). SUPER_ADMIN only.
 *
 * <ul>
 *   <li>GET /api/tenants/{id}/push-credentials      - status (CONFIGURED / MISSING / ERROR, date)</li>
 *   <li>PUT /api/tenants/{id}/push-credentials/fcm  - create or update the credential (idempotent)</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/tenants/{id}/push-credentials")
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Tenant Push Credentials", description = "Poswiadczenia push aplikacji mobilnej w koncie Twilio tenanta (tylko SUPER_ADMIN)")
public class PushCredentialController {

    private final PushCredentialService pushCredentialService;

    @GetMapping
    @Operation(
        summary = "Status poswiadczenia push FCM tenanta",
        description = "Zwraca CONFIGURED / MISSING / ERROR z data ostatniego zalozenia. Nigdy nie zwraca sekretu ani SID.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Status"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak roli SUPER_ADMIN"),
            @ApiResponse(responseCode = "404", description = "Tenant nie istnieje")
        }
    )
    public ResponseEntity<PushCredentialStatusResponse> getStatus(
            @Parameter(description = "UUID tenanta", required = true) @PathVariable UUID id) {
        return ResponseEntity.ok(PushCredentialStatusResponse.from(pushCredentialService.getFcmStatus(id)));
    }

    @PutMapping("/fcm")
    @Operation(
        summary = "Zaloz lub zaktualizuj poswiadczenie push FCM w koncie Twilio tenanta",
        description = "Idempotentne: powtorne wywolanie aktualizuje to samo poswiadczenie (nie tworzy duplikatu, nigdy nie " +
                      "usuwa). Klucz wydawcy pochodzi ze zmiennej srodowiskowej platformy, nie z zadania. Tenant bez " +
                      "wlasnej konfiguracji Twilio uzywa globalnego konta. Odpowiedz zawiera outcome CREATED/UPDATED.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Poswiadczenie zalozone/zaktualizowane"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak roli SUPER_ADMIN"),
            @ApiResponse(responseCode = "404", description = "Tenant nie istnieje"),
            @ApiResponse(responseCode = "409", description = "PUSH_PUBLISHER_KEY_MISSING / PUSH_PUBLISHER_KEY_INVALID / " +
                    "PUSH_TENANT_ACCOUNT_CHANGED / PUSH_NOT_CONFIGURED (brak konta Twilio)"),
            @ApiResponse(responseCode = "502", description = "PUSH_PROVISIONING_FAILED - Twilio odrzucilo lub nie odpowiedzialo")
        }
    )
    public ResponseEntity<PushCredentialStatusResponse> provisionFcm(
            @Parameter(description = "UUID tenanta", required = true) @PathVariable UUID id) {
        return ResponseEntity.ok(PushCredentialStatusResponse.from(pushCredentialService.provisionFcm(id)));
    }
}
