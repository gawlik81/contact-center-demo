package com.contactcenter.domain.voicebot;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Decrypted, immutable snapshot of {@link TenantVoicebotConfig} for INTERNAL runtime use (voicebot client, webhooks,
 * slot service). Lives only in process memory (the {@link VoicebotConfigProvider} Caffeine cache) - never in Redis, never
 * in a REST response.
 *
 * <p>Like {@code ElevenLabsPocProperties} it has no secret-revealing {@code toString()}: the record's generated one is
 * overridden, and the secret components are {@code @JsonIgnore}d so that accidentally returning it from a controller or
 * logging it as JSON does not print them (the accessors themselves are public: this class must never be exposed by
 * REST - see {@link VoicebotConfigProvider}). The digests are copied on the way in and out (arrays are mutable).
 *
 * @param webhookSecret null until the administrator sets it (post-call is rejected until then)
 */
public record VoicebotRuntimeConfig(
        UUID tenantId,
        VoicebotProviderType provider,
        VoicebotRegion region,
        boolean enabled,
        String agentId,
        @JsonIgnore String apiKey,
        @JsonIgnore String webhookSecret,
        @JsonIgnore byte[] toolSecretSha256,
        Instant toolSecretRotatedAt,
        @JsonIgnore byte[] toolSecretPreviousSha256,
        Instant toolSecretPreviousExpiresAt,
        Integer maxConcurrentCalls,
        long version) {

    public VoicebotRuntimeConfig {
        toolSecretSha256 = toolSecretSha256 == null ? null : toolSecretSha256.clone();
        toolSecretPreviousSha256 = toolSecretPreviousSha256 == null ? null : toolSecretPreviousSha256.clone();
    }

    static VoicebotRuntimeConfig from(TenantVoicebotConfig entity) {
        return new VoicebotRuntimeConfig(
                entity.getTenantId(),
                entity.getProvider(),
                entity.getRegion(),
                entity.isEnabled(),
                entity.getAgentId(),
                entity.getApiKey(),
                entity.getWebhookSecret(),
                entity.getToolSecretSha256(),
                entity.getToolSecretRotatedAt(),
                entity.getToolSecretPreviousSha256(),
                entity.getToolSecretPreviousExpiresAt(),
                entity.getMaxConcurrentCalls(),
                entity.getVersion() == null ? 0L : entity.getVersion());
    }

    /** Agent id, API key and tool secret present (the webhook secret is NOT required to be active). */
    public boolean isComplete() {
        return agentId != null && !agentId.isBlank()
                && apiKey != null && !apiKey.isBlank()
                && toolSecretSha256 != null;
    }

    public boolean hasWebhookSecret() {
        return webhookSecret != null && !webhookSecret.isBlank();
    }

    /**
     * SHA-256 digests accepted for the tool secret at {@code now}: the current one and, inside the transition window,
     * the previous one. Compare each in constant time ({@code MessageDigest.isEqual}) - do not short-circuit.
     */
    public List<byte[]> acceptedToolSecretDigests(Instant now) {
        List<byte[]> accepted = new ArrayList<>(2);
        if (toolSecretSha256 != null) {
            accepted.add(toolSecretSha256());
        }
        if (toolSecretPreviousSha256 != null && toolSecretPreviousExpiresAt != null
                && now.isBefore(toolSecretPreviousExpiresAt)) {
            accepted.add(toolSecretPreviousSha256());
        }
        return accepted;
    }

    @Override
    @JsonIgnore
    public byte[] toolSecretSha256() {
        return toolSecretSha256 == null ? null : toolSecretSha256.clone();
    }

    @Override
    @JsonIgnore
    public byte[] toolSecretPreviousSha256() {
        return toolSecretPreviousSha256 == null ? null : toolSecretPreviousSha256.clone();
    }

    @Override
    public boolean equals(Object o) {
        return this == o;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }

    /** No secrets, no digests. */
    @Override
    public String toString() {
        return "VoicebotRuntimeConfig[tenantId=" + tenantId + ", provider=" + provider + ", region=" + region
                + ", enabled=" + enabled + ", complete=" + isComplete() + ", maxConcurrentCalls=" + maxConcurrentCalls
                + ", version=" + version + "]";
    }
}
