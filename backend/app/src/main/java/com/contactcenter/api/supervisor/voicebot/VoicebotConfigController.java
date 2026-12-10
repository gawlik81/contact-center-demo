package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.voicebot.VoicebotConfigService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Own voicebot (ElevenLabs) configuration of the tenant (BE-321, EPIC-35).
 *
 * <ul>
 *   <li>GET    /api/supervisor/voicebot-config - the configuration (200, empty state when none), no secrets</li>
 *   <li>PUT    /api/supervisor/voicebot-config - upsert, optimistic locking by {@code version}</li>
 *   <li>DELETE /api/supervisor/voicebot-config - hard delete with the secrets (204; requires ?version=)</li>
 * </ul>
 *
 * <p>ADMIN of the tenant only (OD-14; like the AI and Twilio configuration, SUPERVISOR has no access). The tenant comes
 * from {@link TenantContext} (set by {@code TenantFilter}), never from the request. The permission "AI agents" is shown
 * read-only: only SUPER_ADMIN grants it ({@code PATCH /api/tenants/{id}}, BE-320).
 */
@Slf4j
@RestController
@RequestMapping("/api/supervisor/voicebot-config")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Voicebot Config", description = "Konfiguracja voicebota (ElevenLabs) per tenant - tylko ADMIN tenanta")
public class VoicebotConfigController {

    private final VoicebotConfigService configService;

    @GetMapping
    @Operation(
        summary = "Pobierz konfigurację voicebota",
        description = "Zwraca konfigurację bez sekretów (klucz API zamaskowany, sekrety tylko jako flagi) wraz ze stanem "
                + "uprawnienia platformy aiAgentsAllowed (tylko odczyt), statusem z ostrzeżeniami oraz adresami do wklejenia "
                + "w ElevenLabs. Gdy konfiguracji nie zapisano: 200 ze stanem pustym (configured=false, version=null).",
        responses = {
            @ApiResponse(responseCode = "200", description = "Konfiguracja albo stan pusty"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)")
        }
    )
    public ResponseEntity<VoicebotConfigResponse> getConfig() {
        UUID tenantId = TenantContext.getTenantId();
        log.debug("[VoicebotConfigController] GET, tenant={}", tenantId);
        return noStore(configService.get(tenantId));
    }

    @PutMapping
    @Operation(
        summary = "Zapisz konfigurację voicebota (upsert)",
        description = "Zastępuje pola niesekretne tak, jak je wysłano (pełny replace). Limit jest jawnym wyborem: "
                + "albo maxConcurrentCalls (liczba 0-1000, 0 = bot wstrzymany), albo unlimited=true (bez limitu firmy); "
                + "brak obu lub oba naraz = 400 (errors.maxConcurrentCalls), brak pola nigdy nie oznacza 'bez limitu'. apiKey: null lub puste = zachowaj zapisany klucz. region: US/EU/IN/SG, "
                + "pominięty = bez zmiany (US dla nowej konfiguracji); zmiana regionu przy zapisanym kluczu wymaga nowego apiKey (400, errors.apiKey). enabled=true wymaga kompletnej konfiguracji "
                + "(agentId, klucz API, tool secret z BE-322) oraz uprawnienia aiAgentsAllowed. version: wersja z GET "
                + "(null tylko przy tworzeniu). Żądanie niczego niezmieniające nie zapisuje nic, nie audytuje i zwraca bieżący stan. Zmiana działa od następnej rozmowy (inwalidacja cache po commicie), "
                + "rozmowy w toku nie są przerywane.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Konfiguracja zapisana (bez sekretów)"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji: pole errors (region spoza listy, "
                    + "maxConcurrentCalls poza 0-1000, agentId/apiKey z niedozwolonymi znakami, brak enabled)"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)"),
            @ApiResponse(responseCode = "409", description = "Konflikt, pole code: VERSION_CONFLICT (nieaktualna wersja), "
                    + "AI_AGENTS_NOT_ALLOWED (brak uprawnienia platformy), CONFIGURATION_INCOMPLETE (brak agenta, klucza "
                    + "lub tool secret przy enabled=true)")
        }
    )
    public ResponseEntity<VoicebotConfigResponse> saveConfig(@RequestBody VoicebotConfigRequest request) {
        UUID tenantId = TenantContext.getTenantId();
        VoicebotConfigResponse response = configService.save(tenantId, request);
        log.debug("[VoicebotConfigController] PUT -> 200, tenant={}, version={}", tenantId, response.version());
        return noStore(response);
    }

    @DeleteMapping
    @Operation(
        summary = "Usuń konfigurację voicebota",
        description = "Twardo usuwa wiersz razem z sekretami (klucz API, sekret webhooka, skróty tool secret). Nowe "
                + "rozmowy trafiają do kolejki/Whisper, spóźnione dostawy post-call są odrzucane (401). Wymaga parametru "
                + "version (wersja z GET): brak = 400, nieaktualna = 409 VERSION_CONFLICT. Idempotentne tylko wtedy, gdy "
                + "konfiguracji nie ma w ogóle (204).",
        responses = {
            @ApiResponse(responseCode = "204", description = "Konfiguracja usunięta (lub nie istniała)"),
            @ApiResponse(responseCode = "400", description = "Brak parametru version (pole errors.version)"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)"),
            @ApiResponse(responseCode = "409", description = "Nieaktualna wersja, code=VERSION_CONFLICT")
        }
    )
    public ResponseEntity<Void> deleteConfig(@RequestParam(name = "version", required = false) Long version) {
        UUID tenantId = TenantContext.getTenantId();
        boolean existed = configService.delete(tenantId, version);
        log.debug("[VoicebotConfigController] DELETE -> 204, tenant={}, existed={}", tenantId, existed);
        return ResponseEntity.noContent().build();
    }

    /** The response describes secrets' state: never cached by browsers or proxies. */
    private static ResponseEntity<VoicebotConfigResponse> noStore(VoicebotConfigResponse body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
