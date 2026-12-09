package com.contactcenter.domain.voicebot;

import com.contactcenter.infrastructure.persistence.converter.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Per-tenant voicebot (ElevenLabs) configuration, one row per tenant ({@code tenant_voicebot_config}, V157, EPIC-35).
 *
 * <p><strong>Secrets.</strong> {@link #apiKey} and {@link #webhookSecret} are stored AES-256-GCM encrypted
 * ({@link EncryptedStringConverter}, exactly like {@code TenantAiConfig}); in memory they are plaintext, so this
 * entity must never be serialised, logged or returned by REST ({@link #toString()} prints no secret). The tool secret
 * is kept only as a SHA-256 digest (the plaintext is shown once and never stored).
 *
 * <p><strong>Validation before encryption.</strong> After encryption a blank key is a non-blank base64 string, so the
 * DB CHECK {@code chk_tvc_api_key_not_blank} cannot catch it: the setters reject blank values (and
 * {@link #assertNoBlankSecrets()} re-checks on persist/update). {@code null} clears the value.
 *
 * <p>Field access (the {@code @Id} is on a field), so the validating setters are not used by Hibernate hydration.
 * The application sets {@code updated_at} (no trigger in V157). Concurrency is guarded by {@link #version}.
 */
@Entity
@Table(name = "tenant_voicebot_config")
@Getter
@NoArgsConstructor
public class TenantVoicebotConfig {

    public static final int TOOL_SECRET_DIGEST_BYTES = 32;

    @Id
    @GeneratedValue
    @UuidGenerator
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, length = 30)
    private VoicebotProviderType provider = VoicebotProviderType.ELEVENLABS;

    @Enumerated(EnumType.STRING)
    @Column(name = "region", nullable = false, length = 2)
    private VoicebotRegion region = VoicebotRegion.US;

    /** Tenant administrator's switch (second layer; the first is {@code tenant.ai_agents_enabled}). */
    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "agent_id", length = 100)
    private String agentId;

    /** Plaintext in memory, AES-256-GCM in column {@code api_key_encrypted}. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "api_key_encrypted")
    private String apiKey;

    /** Plaintext in memory, AES-256-GCM in column {@code webhook_secret_encrypted}; null until set. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "webhook_secret_encrypted")
    private String webhookSecret;

    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "tool_secret_sha256")
    private byte[] toolSecretSha256;

    @Column(name = "tool_secret_rotated_at")
    private Instant toolSecretRotatedAt;

    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "tool_secret_previous_sha256")
    private byte[] toolSecretPreviousSha256;

    @Column(name = "tool_secret_previous_expires_at")
    private Instant toolSecretPreviousExpiresAt;

    /** null = no tenant limit, 0 = bot paused, N &gt; 0 = limit (upper bound validated by BE-321). */
    @Column(name = "max_concurrent_calls")
    private Integer maxConcurrentCalls;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Creates a new, disabled, empty configuration of the tenant (region US, no limit). */
    public static TenantVoicebotConfig newFor(UUID tenantId) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId must not be null");
        }
        TenantVoicebotConfig config = new TenantVoicebotConfig();
        config.tenantId = tenantId;
        return config;
    }

    @PrePersist
    protected void onCreate() {
        assertNoBlankSecrets();
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        assertNoBlankSecrets();
        updatedAt = Instant.now();
    }

    /** Defence in depth: never encrypt (and so hide) a blank secret. */
    void assertNoBlankSecrets() {
        requireNullOrNotBlank(agentId, "agentId");
        requireNullOrNotBlank(apiKey, "apiKey");
        requireNullOrNotBlank(webhookSecret, "webhookSecret");
    }

    private static void requireNullOrNotBlank(String value, String field) {
        if (value != null && value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private static byte[] requireDigest(byte[] digest, String field) {
        if (digest == null) {
            return null;
        }
        if (digest.length != TOOL_SECRET_DIGEST_BYTES) {
            throw new IllegalArgumentException(field + " must be a SHA-256 digest (32 bytes)");
        }
        return digest.clone();
    }

    // ---- setters (validating; there is deliberately no setter for id, tenantId, createdAt, version) ----

    public void setProvider(VoicebotProviderType provider) {
        if (provider == null) {
            throw new IllegalArgumentException("provider must not be null");
        }
        this.provider = provider;
    }

    public void setRegion(VoicebotRegion region) {
        if (region == null) {
            throw new IllegalArgumentException("region must not be null");
        }
        this.region = region;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setAgentId(String agentId) {
        requireNullOrNotBlank(agentId, "agentId");
        this.agentId = agentId == null ? null : agentId.trim();
    }

    /** Rejects a blank key BEFORE encryption; null clears the key. */
    public void setApiKey(String apiKey) {
        requireNullOrNotBlank(apiKey, "apiKey");
        this.apiKey = apiKey == null ? null : apiKey.trim();
    }

    /** Rejects a blank secret BEFORE encryption; null clears the secret. */
    public void setWebhookSecret(String webhookSecret) {
        requireNullOrNotBlank(webhookSecret, "webhookSecret");
        this.webhookSecret = webhookSecret == null ? null : webhookSecret.trim();
    }

    public void setMaxConcurrentCalls(Integer maxConcurrentCalls) {
        if (maxConcurrentCalls != null && maxConcurrentCalls < 0) {
            throw new IllegalArgumentException("maxConcurrentCalls must not be negative");
        }
        this.maxConcurrentCalls = maxConcurrentCalls;
    }

    public void setUpdatedBy(UUID updatedBy) {
        this.updatedBy = updatedBy;
    }

    /**
     * Sets the current tool-secret digest together with its generation moment (the DB requires both or neither).
     * Rotation with a transition window: {@link #rotateToolSecret}.
     */
    public void setToolSecret(byte[] sha256, Instant rotatedAt) {
        byte[] digest = requireDigest(sha256, "toolSecretSha256");
        if ((digest == null) != (rotatedAt == null)) {
            throw new IllegalArgumentException("toolSecretSha256 and toolSecretRotatedAt are set together");
        }
        this.toolSecretSha256 = digest;
        this.toolSecretRotatedAt = rotatedAt;
        if (digest == null) {
            clearPreviousToolSecret();
        }
    }

    /**
     * Rotates the tool secret: the current digest becomes the previous one, valid until {@code previousValidUntil}
     * (transition window, 24 h, OD-11). A no-op rotation (same digest) is rejected - the DB forbids equal digests.
     */
    public void rotateToolSecret(byte[] newSha256, Instant rotatedAt, Instant previousValidUntil) {
        byte[] digest = requireDigest(newSha256, "newSha256");
        if (digest == null || rotatedAt == null) {
            throw new IllegalArgumentException("newSha256 and rotatedAt are required");
        }
        if (toolSecretSha256 != null && java.util.Arrays.equals(toolSecretSha256, digest)) {
            throw new IllegalArgumentException("the new tool secret equals the current one");
        }
        if (toolSecretSha256 != null) {
            if (previousValidUntil == null) {
                throw new IllegalArgumentException("previousValidUntil is required when a secret already exists");
            }
            this.toolSecretPreviousSha256 = toolSecretSha256;
            this.toolSecretPreviousExpiresAt = previousValidUntil;
        }
        this.toolSecretSha256 = digest;
        this.toolSecretRotatedAt = rotatedAt;
    }

    /** Drops the transition window (previous digest and its expiry go together). */
    public void clearPreviousToolSecret() {
        this.toolSecretPreviousSha256 = null;
        this.toolSecretPreviousExpiresAt = null;
    }

    /** Defensive copies: the digests are secrets-derived and the arrays are mutable. */
    public byte[] getToolSecretSha256() {
        return toolSecretSha256 == null ? null : toolSecretSha256.clone();
    }

    public byte[] getToolSecretPreviousSha256() {
        return toolSecretPreviousSha256 == null ? null : toolSecretPreviousSha256.clone();
    }

    /** Never prints secrets or digests. */
    @Override
    public String toString() {
        return "TenantVoicebotConfig[id=" + id + ", tenantId=" + tenantId + ", provider=" + provider
                + ", region=" + region + ", enabled=" + enabled + ", version=" + version + "]";
    }
}
