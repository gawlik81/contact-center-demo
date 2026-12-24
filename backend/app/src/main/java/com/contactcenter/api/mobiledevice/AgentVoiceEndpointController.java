package com.contactcenter.api.mobiledevice;

import com.contactcenter.api.mobiledevice.dto.VoiceEndpointRequest;
import com.contactcenter.api.mobiledevice.dto.VoiceEndpointResponse;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The agent's voice channel (BE-353, ADR-18): which device takes the agent's phone calls. Only the {@code AGENT} role,
 * acting on the CALLER (user and tenant come from the token). Authenticated, not public. The web softphone and the
 * mobile app both use it; every change is pushed to the agent's other sessions as {@code VOICE_ENDPOINT_CHANGED}.
 */
@RestController
@RequestMapping("/api/agent/me/voice-endpoint")
@RequiredArgsConstructor
@PreAuthorize("hasRole('AGENT')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Agent Voice Endpoint", description = "Kanał głosowy agenta: przeglądarka (WEB) albo aplikacja mobilna")
public class AgentVoiceEndpointController {

    private final AgentVoiceEndpointService voiceEndpointService;

    @GetMapping
    @Operation(summary = "Bieżący kanał głosowy agenta",
            description = "Zwraca efektywny kanał: MOBILE tylko gdy agent ma żywe urządzenie mobilne (nieaktualny "
                    + "zapis MOBILE bez urządzenia jest naprawiany i raportowany jako WEB).")
    public ResponseEntity<VoiceEndpointResponse> get() {
        return ResponseEntity.ok(VoiceEndpointResponse.from(
                voiceEndpointService.get(TenantContext.getTenantId(), TenantContext.getUserId())));
    }

    @PutMapping
    @Operation(summary = "Przełącz kanał głosowy (ostatnie świadome przejęcie wygrywa)",
            description = """
                    Ustawia kanał WEB albo MOBILE i wysyła zdarzenie VOICE_ENDPOINT_CHANGED do wszystkich sesji agenta.
                    Idempotentne. 409 z kodem CALL_IN_PROGRESS: agent ma rozmowę w toku lub dzwoniącą; 409 z kodem
                    NO_ACTIVE_DEVICE: MOBILE bez żywego urządzenia mobilnego; 503 + Retry-After: agent chwilowo zajęty
                    inną operacją.""",
            responses = {@ApiResponse(responseCode = "200", description = "Kanał ustawiony (lub już był ustawiony)")})
    public ResponseEntity<VoiceEndpointResponse> switchTo(@Valid @RequestBody VoiceEndpointRequest request) {
        return ResponseEntity.ok(VoiceEndpointResponse.from(voiceEndpointService.switchTo(
                TenantContext.getTenantId(), TenantContext.getUserId(), request.endpoint())));
    }
}
