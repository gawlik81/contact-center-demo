package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.ToolSecretRotateRequest;
import com.contactcenter.api.supervisor.voicebot.dto.ToolSecretRotationResponse;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.api.supervisor.voicebot.dto.WebhookSecretRequest;
import com.contactcenter.domain.voicebot.VoicebotSecretService;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Secrets of the tenant's voicebot configuration (BE-322, EPIC-35).
 *
 * <ul>
 *   <li>POST   /api/supervisor/voicebot-config/tool-secret/rotate   - generate/rotate the tool secret (shown ONCE)</li>
 *   <li>DELETE /api/supervisor/voicebot-config/tool-secret/previous - end the transition window now</li>
 *   <li>PUT    /api/supervisor/voicebot-config/webhook-secret       - set/replace the post-call webhook secret</li>
 *   <li>DELETE /api/supervisor/voicebot-config/webhook-secret       - remove it</li>
 * </ul>
 *
 * <p>ADMIN of the tenant only (OD-14, same rules as BE-321); the tenant comes from {@link TenantContext}, never from
 * the request. Every response is {@code Cache-Control: no-store}. No handler logs a request body or a response body.
 */
@Slf4j
@RestController
@RequestMapping("/api/supervisor/voicebot-config")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Voicebot Secrets", description = "Sekrety voicebota per tenant: tool secret i sekret webhooka - tylko ADMIN tenanta")
public class VoicebotSecretsController {

    private final VoicebotSecretService secretService;

    @PostMapping("/tool-secret/rotate")
    @Operation(
        summary = "Wygeneruj / zrotuj tool secret",
        description = "Generuje nowy sekret (64 znaki hex) i zwraca go JEDEN RAZ w odpowiedzi (Cache-Control: no-store); w bazie "
                + "zostaje tylko SHA-256, nie da się go odczytać ponownie. Dotychczasowy sekret pozostaje ważny w oknie "
                + "przejściowym (domyślnie 24 h, previousToolSecretValidUntil); kolejna rotacja w oknie nadpisuje 'poprzedni'. "
                + "Ciało opcjonalne: {version} z GET (wymagane, gdy konfiguracja istnieje). Bez konfiguracji tworzy pustą, "
                + "wyłączoną. Limit: 5 rotacji na godzinę na tenanta (429 + Retry-After).",
        responses = {
            @ApiResponse(responseCode = "200", description = "Nowy sekret (jedyny raz)"),
            @ApiResponse(responseCode = "400", description = "Brak version dla istniejącej konfiguracji (errors.version)"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)"),
            @ApiResponse(responseCode = "409", description = "code=VERSION_CONFLICT (nieaktualna wersja, także przy dwóch równoległych rotacjach)"),
            @ApiResponse(responseCode = "429", description = "Limit rotacji; nagłówek Retry-After")
        }
    )
    public ResponseEntity<ToolSecretRotationResponse> rotateToolSecret(
            @RequestBody(required = false) ToolSecretRotateRequest request) {
        UUID tenantId = TenantContext.getTenantId();
        ToolSecretRotationResponse response =
                secretService.rotateToolSecret(tenantId, request == null ? null : request.version());
        log.debug("[VoicebotSecretsController] rotate -> 200, tenant={}, version={}", tenantId, response.version());
        return noStore(response);
    }

    @DeleteMapping("/tool-secret/previous")
    @Operation(
        summary = "Zakończ okno przejściowe tool secret",
        description = "Usuwa poprzedni skrót: od tej chwili ważny jest tylko aktualny sekret. Wymaga ?version= (z GET). "
                + "Brak poprzedniego sekretu = bez zmian (200 ze stanem).",
        responses = {
            @ApiResponse(responseCode = "200", description = "Bieżąca konfiguracja (bez sekretów)"),
            @ApiResponse(responseCode = "400", description = "Brak parametru version"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)"),
            @ApiResponse(responseCode = "409", description = "code=VERSION_CONFLICT")
        }
    )
    public ResponseEntity<VoicebotConfigResponse> revokePreviousToolSecret(
            @RequestParam(name = "version", required = false) Long version) {
        UUID tenantId = TenantContext.getTenantId();
        VoicebotConfigResponse response = secretService.revokePreviousToolSecret(tenantId, version);
        log.debug("[VoicebotSecretsController] revoke previous -> 200, tenant={}", tenantId);
        return noStore(response);
    }

    @PutMapping("/webhook-secret")
    @Operation(
        summary = "Ustaw / zastąp sekret webhooka post-call",
        description = "Sekret skopiowany z ElevenLabs, tylko do zapisu: szyfrowany w bazie, nigdy nie zwracany (odpowiedź "
                + "pokazuje tylko webhookSecretConfigured=true). Walidacja: niepusty, do 512 znaków, bez znaków sterujących "
                + "(bez sprawdzania formatu). Ten sam sekret ponownie = bez zmian. version z GET (null tylko bez konfiguracji).",
        responses = {
            @ApiResponse(responseCode = "200", description = "Bieżąca konfiguracja (bez sekretów)"),
            @ApiResponse(responseCode = "400", description = "errors.secret lub errors.version"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)"),
            @ApiResponse(responseCode = "409", description = "code=VERSION_CONFLICT")
        }
    )
    public ResponseEntity<VoicebotConfigResponse> setWebhookSecret(@RequestBody WebhookSecretRequest request) {
        UUID tenantId = TenantContext.getTenantId();
        VoicebotConfigResponse response = secretService.setWebhookSecret(
                tenantId, request == null ? null : request.secret(), request == null ? null : request.version());
        log.debug("[VoicebotSecretsController] set webhook secret -> 200, tenant={}", tenantId);
        return noStore(response);
    }

    @DeleteMapping("/webhook-secret")
    @Operation(
        summary = "Usuń sekret webhooka post-call",
        description = "Usuwa sekret; dostawy post-call są odrzucane (503) do ponownego ustawienia. Wymaga ?version=. "
                + "Brak sekretu = bez zmian.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Bieżąca konfiguracja (bez sekretów)"),
            @ApiResponse(responseCode = "400", description = "Brak parametru version"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)"),
            @ApiResponse(responseCode = "409", description = "code=VERSION_CONFLICT")
        }
    )
    public ResponseEntity<VoicebotConfigResponse> clearWebhookSecret(
            @RequestParam(name = "version", required = false) Long version) {
        UUID tenantId = TenantContext.getTenantId();
        VoicebotConfigResponse response = secretService.clearWebhookSecret(tenantId, version);
        log.debug("[VoicebotSecretsController] clear webhook secret -> 200, tenant={}", tenantId);
        return noStore(response);
    }

    /** Responses describe or carry secrets: never cached by browsers or proxies. */
    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
