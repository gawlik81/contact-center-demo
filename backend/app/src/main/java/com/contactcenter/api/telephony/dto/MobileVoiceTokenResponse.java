package com.contactcenter.api.telephony.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** Twilio Voice access token of the mobile app. The token is a secret: never log it. */
@Schema(description = "Token Twilio Voice dla aplikacji mobilnej")
public record MobileVoiceTokenResponse(
        @Schema(description = "JWT Twilio Access Token z VoiceGrant (push_credential_sid, incoming allow, bez outgoing)")
        String token,
        @Schema(description = "Identity urządzenia: agent_<userId bez myślników>_<8 znaków instalacji>")
        String identity,
        @Schema(description = "Czas życia tokenu w sekundach", example = "3600")
        int ttlSeconds,
        @Schema(description = "Moment wygaśnięcia tokenu (UTC)")
        Instant expiresAt) {

    @Override
    public String toString() {
        return "MobileVoiceTokenResponse[identity=" + identity + ", redacted]";
    }
}
