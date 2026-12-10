package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestResult;
import com.contactcenter.domain.voicebot.VoicebotConnectionTestService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** "Test connection" of the voicebot (BE-330). ADMIN of the tenant only; the tenant comes from {@link TenantContext}. */
@RestController
@RequestMapping("/api/supervisor/voicebot-config")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Voicebot Config", description = "Konfiguracja voicebota (ElevenLabs) per tenant - tylko ADMIN tenanta")
public class VoicebotConnectionTestController {

    private final VoicebotConnectionTestService testService;

    @PostMapping("/test")
    @Operation(
        summary = "Testuj połączenie z ElevenLabs",
        description = "Odczytuje agenta (tylko odczyt, bez rejestracji rozmowy i bez kosztu). Ciało opcjonalne: "
                + "niezapisane apiKey, agentId, region z formularza; brakujące pola z zapisanej konfiguracji. "
                + "Zapisany klucz nie jest wysyłany do innego regionu niż zapisany. Wynik testu zawsze 200 (pole "
                + "success i errorCode); niczego nie zapisuje. Limit 10 testów na minutę na firmę.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Wynik testu"),
            @ApiResponse(responseCode = "400", description = "Niepoprawna wartość z formularza (pole errors)"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)"),
            @ApiResponse(responseCode = "429", description = "Limit testów firmy, code=VOICEBOT_CONNECTION_TEST_RATE_LIMITED, "
                    + "Retry-After")
        }
    )
    public ResponseEntity<VoicebotConnectionTestResult> testConnection(
            @RequestBody(required = false) VoicebotConnectionTestRequest request) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(testService.test(TenantContext.getTenantId(), request));
    }
}
