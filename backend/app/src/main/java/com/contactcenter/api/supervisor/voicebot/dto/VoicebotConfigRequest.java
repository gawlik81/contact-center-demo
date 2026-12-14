package com.contactcenter.api.supervisor.voicebot.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Body of {@code PUT /api/supervisor/voicebot-config}. Validation is done by the service (HTTP 400 with a field map),
 * not by Bean Validation, so that all rules (region list, 0..1000, header-safe key) are in one place.
 *
 * <p>PUT is a full replace of the non-secret fields; the limit must be chosen explicitly (OD-4).
 *
 * <p>The record carries the plaintext API key, so its {@code toString()} is overridden and prints no key.
 */
public record VoicebotConfigRequest(

        @Schema(description = "Administrator's switch; true requires a complete configuration and the platform permission", requiredMode = Schema.RequiredMode.REQUIRED)
        Boolean enabled,

        @Schema(description = "Region of the ElevenLabs account: US, EU, IN or SG. Omitted = keep (US for a new configuration). Changing it while a key is stored requires a new apiKey", example = "US")
        String region,

        @Schema(description = "ElevenLabs agent id; null/empty clears it", example = "agent_0123456789abcdef")
        String agentId,

        @Schema(description = "ElevenLabs API key. null/empty = keep the stored key. Never returned.", accessMode = Schema.AccessMode.WRITE_ONLY)
        String apiKey,

        @Schema(description = "Limit of parallel bot calls of the tenant, integer 0..1000 (0 = bot paused). Exactly one of "
                + "maxConcurrentCalls and unlimited=true must be sent (both or neither = 400, field maxConcurrentCalls); "
                + "a missing/null value is never read as 'no limit'", nullable = true)
        Integer maxConcurrentCalls,

        @Schema(description = "true = explicitly no tenant limit (the platform ceiling, if any, still applies). "
                + "Mutually exclusive with maxConcurrentCalls", nullable = true)
        Boolean unlimited,

        @Schema(description = "Version of the configuration the client saw (from GET); null only when creating", nullable = true)
        Long version
) {

    @Override
    public String toString() {
        return "VoicebotConfigRequest[enabled=" + enabled + ", region=" + region + ", agentId=" + agentId
                + ", maxConcurrentCalls=" + maxConcurrentCalls + ", unlimited=" + unlimited + ", version=" + version + "]";
    }
}
