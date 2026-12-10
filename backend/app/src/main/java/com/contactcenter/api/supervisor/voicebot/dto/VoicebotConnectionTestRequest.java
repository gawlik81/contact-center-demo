package com.contactcenter.api.supervisor.voicebot.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Optional body of {@code POST /api/supervisor/voicebot-config/test}: unsaved values of the form. Nothing is stored.
 * The record carries the plaintext API key, so its {@code toString()} is overridden and prints no key.
 */
public record VoicebotConnectionTestRequest(

        @Schema(description = "API key typed in the form; null/empty = the stored key (only for the stored region)",
                accessMode = Schema.AccessMode.WRITE_ONLY, nullable = true)
        String apiKey,

        @Schema(description = "Agent id typed in the form; null/blank = the stored one", nullable = true)
        String agentId,

        @Schema(description = "Region chosen in the form (US, EU, IN, SG); null/blank = the stored one", nullable = true)
        String region
) {

    @Override
    public String toString() {
        return "VoicebotConnectionTestRequest[agentId=" + agentId + ", region=" + region + "]";
    }
}
