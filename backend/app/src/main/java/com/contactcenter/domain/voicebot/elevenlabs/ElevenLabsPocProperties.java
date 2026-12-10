package com.contactcenter.domain.voicebot.elevenlabs;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Legacy single-tenant configuration of the ElevenLabs PoC (EPIC-34). All values come from environment variables.
 *
 * <p>Since BE-324 NO call path reads it: the voice flow, stream-end, escalation and post-call work on the per-tenant
 * {@code VoicebotConfigProvider}. What still uses it: the legacy PoC routes that authenticate with the global secrets
 * (tool, post-call; only with {@code elevenlabs.poc.enabled=true}) and the one-off importer
 * ({@code VoicebotLegacyImporter}, BE-331) that copies
 * the values into {@code tenant_voicebot_config}. {@link #getTenantId()} is for the BE-331 importer ONLY - production
 * code must not use it to decide which tenant is served. Nothing validates it at startup. Base URL and timeouts live in
 * {@code VoicebotPlatformProperties}.
 *
 * <p>Deliberately no {@code toString()} - the instance holds secrets.
 *
 * @deprecated TODO(BE-333): read once by the importer, removed with the legacy routes.
 */
@Deprecated(since = "BE-323")
@Getter
@Setter
@ConfigurationProperties(prefix = "elevenlabs.poc")
public class ElevenLabsPocProperties {

    private boolean enabled = false;
    /**
     * Tenant of the PoC, read by the BE-331 importer only. A String on purpose: a malformed value must not stop
     * startup (the importer validates it and skips the import).
     */
    private String tenantId;
    private String agentId;
    private String apiKey;
    private String toolSecret;
    private String webhookSecret;

    /** An empty ELEVENLABS_POC_ENABLED binds as null and means off. */
    public void setEnabled(Boolean enabled) {
        this.enabled = Boolean.TRUE.equals(enabled);
    }
}
