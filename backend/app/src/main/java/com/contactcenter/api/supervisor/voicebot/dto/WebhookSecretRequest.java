package com.contactcenter.api.supervisor.voicebot.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Body of {@code PUT /api/supervisor/voicebot-config/webhook-secret}. The secret (copied from the ElevenLabs webhook) is
 * write-only: it is stored encrypted and never returned. Validated by the service (400 with a field map); there is no
 * format check because ElevenLabs does not document one. {@link #toString()} prints no secret.
 */
public record WebhookSecretRequest(

        @Schema(description = "Post-call webhook secret from ElevenLabs: non-empty, 1-512 characters, no control characters. "
                + "Surrounding whitespace is trimmed. Never returned.", accessMode = Schema.AccessMode.WRITE_ONLY)
        String secret,

        @Schema(description = "Version of the configuration from GET; null only when no configuration exists yet", nullable = true)
        Long version
) {

    @Override
    public String toString() {
        return "WebhookSecretRequest[secret=***, version=" + version + "]";
    }
}
