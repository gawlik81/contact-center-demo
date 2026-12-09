package com.contactcenter.domain.voicebot.elevenlabs;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.UUID;

/**
 * Legacy single-tenant configuration of the ElevenLabs PoC (EPIC-34). All values come from environment variables.
 *
 * <p>Since BE-323 it is read only by {@link ElevenLabsPocBridge} (feeds the existing call path a runtime config of the
 * PoC tenant, region US) and by the PoC endpoints that still authenticate with the global secrets. Nothing validates it
 * at startup any more: an incomplete configuration makes the bridge inactive. Base URL and timeouts moved to
 * {@code VoicebotPlatformProperties}.
 *
 * <p>Deliberately no {@code toString()} - the instance holds secrets.
 *
 * @deprecated TODO(BE-324/BE-331): the importer of BE-331 reads it once into {@code tenant_voicebot_config}; remove
 *             together with the bridge.
 */
@Deprecated(since = "BE-323")
@Getter
@Setter
@ConfigurationProperties(prefix = "elevenlabs.poc")
public class ElevenLabsPocProperties {

    private boolean enabled = false;
    /** The single tenant whose VOICEBOT nodes are handled by ElevenLabs. */
    private UUID tenantId;
    private String agentId;
    private String apiKey;
    private String toolSecret;
    private String webhookSecret;

    /** An empty ELEVENLABS_POC_ENABLED binds as null and means off. */
    public void setEnabled(Boolean enabled) {
        this.enabled = Boolean.TRUE.equals(enabled);
    }
}
