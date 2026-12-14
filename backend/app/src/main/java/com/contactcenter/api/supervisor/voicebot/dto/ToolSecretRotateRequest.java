package com.contactcenter.api.supervisor.voicebot.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Optional body of {@code POST /api/supervisor/voicebot-config/tool-secret/rotate}: the version the client saw (from
 * GET). Required when a configuration already exists, absent when the rotation creates the first row.
 */
public record ToolSecretRotateRequest(
        @Schema(description = "Version of the configuration from GET; null only when no configuration exists yet", nullable = true)
        Long version
) {
}
