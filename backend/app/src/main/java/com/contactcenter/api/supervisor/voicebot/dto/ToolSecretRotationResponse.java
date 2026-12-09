package com.contactcenter.api.supervisor.voicebot.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/**
 * Response of the tool-secret rotation: the ONLY place where the plaintext secret ever appears. It is returned once,
 * with {@code Cache-Control: no-store}; it is not stored, not logged and not audited (only its SHA-256 is saved), so a
 * lost value cannot be recovered - rotate again. {@link #toString()} prints no secret.
 */
public record ToolSecretRotationResponse(

        @Schema(description = "The new secret (64 hex characters). Shown exactly once; paste it into the ElevenLabs tool header")
        String toolSecret,

        @Schema(description = "Header that carries the secret", example = "X-CC-Tool-Secret")
        String toolSecretHeaderName,

        Instant toolSecretRotatedAt,

        @Schema(description = "The previous secret is accepted until this moment (transition window); null when there was no previous secret", nullable = true)
        Instant previousToolSecretValidUntil,

        @Schema(description = "New version of the configuration; send it in the next write")
        long version
) {

    @Override
    public String toString() {
        return "ToolSecretRotationResponse[toolSecret=***, rotatedAt=" + toolSecretRotatedAt
                + ", previousValidUntil=" + previousToolSecretValidUntil + ", version=" + version + "]";
    }
}
