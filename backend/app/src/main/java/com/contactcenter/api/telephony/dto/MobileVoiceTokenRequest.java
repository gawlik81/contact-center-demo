package com.contactcenter.api.telephony.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** Body of {@code POST /api/telephony/voice-token/mobile}. */
@Schema(description = "Urządzenie mobilne, dla którego wydawany jest token Voice")
public record MobileVoiceTokenRequest(
        @Schema(description = "Identyfikator instalacji (taki jak przy PUT /api/agent/me/mobile-devices/{id})")
        @NotNull UUID installationId,
        @Schema(description = "Platforma; w wersji 1 tylko ANDROID (inna wartość: 422)", example = "ANDROID")
        @NotBlank @Size(max = 16) String platform) {
}
