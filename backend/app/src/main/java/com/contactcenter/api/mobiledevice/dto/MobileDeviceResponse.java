package com.contactcenter.api.mobiledevice.dto;

import com.contactcenter.domain.mobiledevice.MobileDeviceView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * Registered device of the CALLER. Carries no tokens or secrets. {@code installationId} is returned only to the
 * agent who owns the device: it must never appear in a supervisor or admin view (it lets another agent revoke the
 * device through the shared-phone rule).
 */
@Schema(description = "Zarejestrowane urządzenie mobilne agenta")
public record MobileDeviceResponse(
        UUID deviceId,
        UUID installationId,
        String platform,
        @Schema(description = "Identity klienta Twilio Voice tego urządzenia (tylko znaki alfanumeryczne i _)")
        String voiceIdentity,
        String appVersion,
        String osVersion,
        String deviceModel,
        Instant registeredAt,
        Instant lastSeenAt) {

    public static MobileDeviceResponse from(MobileDeviceView v) {
        return new MobileDeviceResponse(v.deviceId(), v.installationId(), v.platform(), v.voiceIdentity(),
                v.appVersion(), v.osVersion(), v.deviceModel(), v.registeredAt(), v.lastSeenAt());
    }
}
