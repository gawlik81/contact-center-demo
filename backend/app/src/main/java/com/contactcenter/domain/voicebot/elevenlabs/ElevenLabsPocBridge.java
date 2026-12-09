package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.ConditionalOnVoicebotEnabled;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * TEMPORARY bridge (BE-323): gives the existing PoC call path a {@link VoicebotRuntimeConfig} built from the deprecated
 * {@code elevenlabs.poc.*} properties (region US), so the local demo bot keeps running on env variables until the IVR
 * node switches to {@code VoicebotAvailability}/{@code VoicebotConfigProvider} (BE-324) and the importer (BE-331) moves
 * the values into the database.
 *
 * <p>An incomplete configuration is NOT a startup error: the bridge is simply inactive and logs which variables are
 * missing (names only, never values).
 *
 * @deprecated TODO(BE-324/BE-331): delete this class, {@link ElevenLabsPocProperties} and
 *             {@code ConditionalOnElevenLabsPocBridge}; callers then use {@code VoicebotConfigProvider#find(tenantId)}.
 */
@Deprecated(since = "BE-323")
@Slf4j
@Component
@ConditionalOnVoicebotEnabled
public class ElevenLabsPocBridge {

    /** An illegal character in a header value would make the JDK HTTP client echo the key in its exception. */
    private static final Pattern HEADER_SAFE = Pattern.compile("[\\x21-\\x7E]+");
    /** The tool secret is the only authentication of a public endpoint. */
    static final int MIN_TOOL_SECRET_LENGTH = 32;

    private final VoicebotRuntimeConfig config;
    private final UUID tenantId;

    public ElevenLabsPocBridge(ElevenLabsPocProperties properties) {
        this.tenantId = properties.isEnabled() ? properties.getTenantId() : null;
        this.config = properties.isEnabled() ? build(properties) : null;
    }

    @PostConstruct
    void logState() {
        if (config != null) {
            log.warn("[ElevenLabs] DEPRECATED elevenlabs.poc.* bridge active (region US) for tenantId={}; "
                    + "configure the voicebot in the admin panel instead", tenantId);
        }
    }

    /** True when {@code tenantId} is the PoC tenant and the PoC configuration is complete. */
    boolean handles(UUID tenantId) {
        return config != null && config.tenantId().equals(tenantId);
    }

    /** Runtime config of the PoC tenant; empty for any other tenant or an inactive bridge. */
    Optional<VoicebotRuntimeConfig> runtimeConfig(UUID tenantId) {
        return handles(tenantId) ? Optional.of(config) : Optional.empty();
    }

    /** The PoC tenant id, for the stream-end redirect (single tenant until BE-324). */
    UUID tenantId() {
        return tenantId;
    }

    private static VoicebotRuntimeConfig build(ElevenLabsPocProperties p) {
        String apiKey = strip(p.getApiKey());
        String agentId = strip(p.getAgentId());
        String toolSecret = strip(p.getToolSecret());

        List<String> missing = new ArrayList<>();
        if (p.getTenantId() == null) {
            missing.add("ELEVENLABS_POC_TENANT_ID");
        }
        if (agentId == null || agentId.isEmpty()) {
            missing.add("ELEVENLABS_AGENT_ID");
        }
        if (apiKey == null || apiKey.isEmpty() || !HEADER_SAFE.matcher(apiKey).matches()) {
            missing.add("ELEVENLABS_API_KEY");
        }
        if (toolSecret == null || toolSecret.length() < MIN_TOOL_SECRET_LENGTH
                || !HEADER_SAFE.matcher(toolSecret).matches()) {
            missing.add("ELEVENLABS_TOOL_SECRET");
        }
        if (!missing.isEmpty()) {
            log.warn("[ElevenLabs] elevenlabs.poc.enabled=true but the configuration is incomplete or invalid "
                    + "({}): the PoC bot stays inactive and calls take the queue path", String.join(", ", missing));
            return null;
        }
        return new VoicebotRuntimeConfig(p.getTenantId(), VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, true,
                agentId, apiKey, strip(p.getWebhookSecret()), sha256(toolSecret), null, null, null, null, 0L);
    }

    private static String strip(String value) {
        return value == null ? null : value.strip();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
