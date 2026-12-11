package com.contactcenter.api.supervisor.voicebot.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Response of {@code /api/supervisor/voicebot-config}: the configuration WITHOUT any secret. The API key is a mask plus
 * a "configured" flag, the tool secret and the webhook secret are flags only (the tool secret is stored as a digest and
 * shown once by BE-322).
 */
public record VoicebotConfigResponse(

        @Schema(description = "false = no configuration saved yet (empty state; version is null)")
        boolean configured,

        @Schema(description = "Platform permission 'AI agents' (tenant.ai_agents_enabled), granted by SUPER_ADMIN; read only")
        boolean aiAgentsAllowed,

        boolean enabled,

        @Schema(description = "US, EU, IN or SG", example = "US")
        String region,

        String agentId,

        @Schema(description = "Mask of the API key (last 4 characters of a long key), null when no key", example = "●●●●●●●●...a1b2")
        String apiKeyMasked,

        boolean apiKeyConfigured,

        boolean toolSecretConfigured,

        Instant toolSecretRotatedAt,

        @Schema(description = "false = the post-call webhook is rejected (no transcripts), although the bot itself works")
        boolean webhookSecretConfigured,

        @Schema(description = "null = no tenant limit, 0 = bot paused", nullable = true)
        Integer maxConcurrentCalls,

        @Schema(description = "true when a configuration exists and has no tenant limit (maxConcurrentCalls = null); "
                + "false for the empty state. Send back as unlimited=true in PUT")
        boolean unlimited,

        @Schema(description = "min(tenant limit, platform ceiling); null = no limit at all", nullable = true)
        Integer effectiveMaxConcurrentCalls,

        @Schema(description = "Send back in PUT; null when no configuration exists", nullable = true)
        Long version,

        Instant updatedAt,

        UUID updatedBy,

        @Schema(description = "NOT_CONFIGURED, INCOMPLETE, DISABLED, NOT_ALLOWED (enabled but no permission) or ACTIVE")
        String status,

        @Schema(description = "Codes: AI_AGENTS_NOT_ALLOWED, AGENT_ID_MISSING, API_KEY_MISSING, TOOL_SECRET_MISSING, "
                + "WEBHOOK_SECRET_MISSING (bot works but transcripts are rejected), BOT_PAUSED (limit 0), "
                + "BASE_URL_NOT_CONFIGURED (the public address of the application is not set: the URLs below are null)")
        List<String> warnings,

        @Schema(description = "Address to paste into the ElevenLabs agent tool 'escalate'; null when BASE_URL_NOT_CONFIGURED", nullable = true)
        String toolEscalateUrl,

        @Schema(description = "Address to paste into the ElevenLabs agent tool 'save_data'; null when BASE_URL_NOT_CONFIGURED", nullable = true)
        String toolSaveDataUrl,

        @Schema(description = "Address to paste into the ElevenLabs post-call webhook; null when BASE_URL_NOT_CONFIGURED", nullable = true)
        String postCallUrl,

        @Schema(description = "Name of the header that carries the tool secret", example = "X-CC-Tool-Secret")
        String toolSecretHeaderName,

        @Schema(description = "Name of the dynamic variable with the session token", example = "cc_session_token")
        String sessionTokenVariable,

        @Schema(description = "End of the transition window of the PREVIOUS tool secret (BE-322): until then both the old and "
                + "the new secret are accepted. null = no previous secret or the window has passed", nullable = true)
        Instant previousToolSecretValidUntil
) {
}
