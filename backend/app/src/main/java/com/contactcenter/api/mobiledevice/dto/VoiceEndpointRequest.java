package com.contactcenter.api.mobiledevice.dto;

import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Body of {@code PUT /api/agent/me/voice-endpoint}. */
@Schema(description = "Żądany kanał głosowy agenta")
public record VoiceEndpointRequest(
        @Schema(description = "WEB (przeglądarka) albo MOBILE (aplikacja mobilna; wymaga aktywnego urządzenia)",
                example = "MOBILE")
        @NotNull VoiceEndpoint endpoint) {
}
