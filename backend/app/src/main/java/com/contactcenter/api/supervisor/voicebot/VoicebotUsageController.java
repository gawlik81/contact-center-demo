package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.VoicebotUsageResponse;
import com.contactcenter.domain.voicebot.VoicebotUsageService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Usage of the voicebot limit (BE-329). ADMIN of the tenant only; the tenant comes from {@link TenantContext}. */
@RestController
@RequestMapping("/api/supervisor/voicebot-config")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Voicebot Usage", description = "Wykorzystanie limitu rozmów voicebota - tylko ADMIN tenanta")
public class VoicebotUsageController {

    private final VoicebotUsageService usageService;

    @GetMapping("/usage")
    @Operation(
        summary = "Wykorzystanie limitu rozmów voicebota",
        description = "Rozmowy w toku, limity i liczba rozmów pominiętych z powodu limitu. Przy niedostępnym Redis "
                + "200 z available=false. providerLiveCount (ElevenLabs, cache 15 s) jest opcjonalne.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Wykorzystanie (zera, gdy brak danych)"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień (wymagana rola ADMIN)")
        }
    )
    public ResponseEntity<VoicebotUsageResponse> getUsage() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(usageService.get(TenantContext.getTenantId()));
    }
}
