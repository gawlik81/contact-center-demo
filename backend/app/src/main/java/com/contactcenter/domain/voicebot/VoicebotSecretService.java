package com.contactcenter.domain.voicebot;

import com.contactcenter.api.supervisor.voicebot.dto.ToolSecretRotationResponse;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;

import java.util.UUID;

/**
 * Secrets of the tenant's voicebot configuration (BE-322): rotation of the tool secret and the write-only post-call
 * webhook secret. Every write is guarded by the {@code version} the client saw, publishes the cache invalidation after
 * commit and an audit entry WITHOUT values. The plaintext tool secret leaves only through
 * {@link #rotateToolSecret}.
 *
 * <p>Verification of a presented tool secret is {@link VoicebotToolSecrets#matches} (BE-325).
 */
public interface VoicebotSecretService {

    String AUDIT_TOOL_SECRET_ROTATED = "VOICEBOT_TOOL_SECRET_ROTATED";
    String AUDIT_TOOL_SECRET_PREVIOUS_REVOKED = "VOICEBOT_TOOL_SECRET_PREVIOUS_REVOKED";
    String AUDIT_WEBHOOK_SECRET_SET = "VOICEBOT_WEBHOOK_SECRET_SET";
    String AUDIT_WEBHOOK_SECRET_CLEARED = "VOICEBOT_WEBHOOK_SECRET_CLEARED";

    /**
     * Generates a new tool secret: stores its SHA-256, moves the current digest to the "previous" slot for the
     * transition window (overwriting an older previous one) and returns the plaintext ONCE. Creates a disabled,
     * empty configuration when the tenant has none (then {@code version} must be null).
     *
     * @throws VoicebotSecretRateLimitedException too many rotations in the window (429)
     * @throws VoicebotConfigValidationException  the version is missing for an existing configuration (400)
     * @throws VoicebotConfigConflictException    stale version, also in a race of two rotations (409)
     */
    ToolSecretRotationResponse rotateToolSecret(UUID tenantId, Long version);

    /**
     * Ends the transition window now: the previous digest is removed and only the current secret is accepted.
     * No previous secret (or no configuration) = no-op, no audit entry.
     */
    VoicebotConfigResponse revokePreviousToolSecret(UUID tenantId, Long version);

    /** Sets or replaces the webhook secret (encrypted at rest, write-only). The same value again is a no-op. */
    VoicebotConfigResponse setWebhookSecret(UUID tenantId, String secret, Long version);

    /** Removes the webhook secret (post-call deliveries are rejected until a new one is set). Absent = no-op. */
    VoicebotConfigResponse clearWebhookSecret(UUID tenantId, Long version);
}
