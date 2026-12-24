package com.contactcenter.api.mobiledevice.dto;

import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService.VoiceEndpointState;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** Response of {@code GET/PUT /api/agent/me/voice-endpoint}. */
@Schema(description = "Kanał głosowy agenta")
public record VoiceEndpointResponse(
        @Schema(description = "Efektywny kanał: MOBILE tylko przy żywym urządzeniu mobilnym") VoiceEndpoint endpoint,
        @Schema(description = "Czas ostatniej zmiany kanału (null = nigdy)", nullable = true) Instant changedAt,
        @Schema(description = "Czy agent ma teraz żywe urządzenie mobilne (można przejść na MOBILE)")
        boolean mobileDeviceAvailable) {

    public static VoiceEndpointResponse from(VoiceEndpointState state) {
        return new VoiceEndpointResponse(state.endpoint(), state.changedAt(), state.mobileDeviceAvailable());
    }
}
