package com.contactcenter.api.mobiledevice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of {@code PUT /api/agent/me/mobile-devices/{installationId}}. */
@Schema(description = "Dane urządzenia mobilnego agenta")
public record RegisterMobileDeviceRequest(
        @Schema(description = "Platforma; w wersji 1 tylko ANDROID (inna wartość: 422)", example = "ANDROID")
        @NotBlank @Size(max = 16) String platform,
        @Schema(description = "Wersja aplikacji", example = "1.0.3") @Size(max = 32) String appVersion,
        @Schema(description = "Wersja systemu", example = "14") @Size(max = 32) String osVersion,
        @Schema(description = "Model urządzenia", example = "SM-S921B") @Size(max = 128) String deviceModel) {
}
