package com.contactcenter.domain.mobiledevice;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Registry row of an agent's mobile device ({@code agent_mobile_device}, V171). Holds no push tokens or secrets (the
 * SDK registers the device token directly with Twilio).
 *
 * <p>The row is never soft-deleted: a revoked row ({@code revokedAt} + {@code revokeReason} set together, CHECK
 * {@code chk_amd_revoke_pair}) is REACTIVATED by the next registration of the same user and installation, which keeps
 * the identity. Hard deletion is retention only.
 */
@Entity
@Table(name = "agent_mobile_device")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AgentMobileDevice {

    @Id
    @Column(name = "device_id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "tenant_id", updatable = false, nullable = false)
    private UUID tenantId;

    @Column(name = "user_id", updatable = false, nullable = false)
    private UUID userId;

    @Column(name = "installation_id", updatable = false, nullable = false)
    private UUID installationId;

    @Column(name = "platform", nullable = false, length = 16)
    private String platform;

    @Column(name = "voice_identity", nullable = false, length = 128)
    private String voiceIdentity;

    /** Refresh-token family ({@code sid}) the device is bound to; the device is valid only while it lives (ADR-18). */
    @Column(name = "auth_session_id")
    private UUID authSessionId;

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @Column(name = "os_version", length = 32)
    private String osVersion;

    @Column(name = "device_model", length = 128)
    private String deviceModel;

    @Column(name = "registered_at", nullable = false)
    private Instant registeredAt;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoke_reason", length = 32)
    private String revokeReason;

    /** New active device; the identity is generated from the pair (user, installation). */
    static AgentMobileDevice register(UUID tenantId, UUID userId, UUID installationId, String platform,
                                      UUID authSessionId, String appVersion, String osVersion, String deviceModel,
                                      Instant now) {
        AgentMobileDevice d = new AgentMobileDevice();
        d.id = UUID.randomUUID();
        d.tenantId = tenantId;
        d.userId = userId;
        d.installationId = installationId;
        d.platform = platform;
        d.voiceIdentity = MobileVoiceIdentity.generate(userId, installationId);
        d.authSessionId = authSessionId;
        d.appVersion = appVersion;
        d.osVersion = osVersion;
        d.deviceModel = deviceModel;
        d.registeredAt = now;
        d.lastSeenAt = now;
        return d;
    }

    /**
     * Idempotent re-registration of the same pair: refreshes the metadata and the bound session; a revoked row is
     * reactivated (same row, same identity). {@code lastSeenAt} is written at most once per {@code lastSeenThreshold}.
     */
    void refresh(String platform, UUID authSessionId, String appVersion, String osVersion, String deviceModel,
                 Instant now, Instant lastSeenThreshold) {
        if (revokedAt != null) {
            revokedAt = null;
            revokeReason = null;
            registeredAt = now;
            lastSeenAt = now;
        } else if (lastSeenAt == null || lastSeenAt.isBefore(lastSeenThreshold)) {
            lastSeenAt = now;
        }
        this.platform = platform;
        this.authSessionId = authSessionId;
        this.appVersion = appVersion;
        this.osVersion = osVersion;
        this.deviceModel = deviceModel;
    }

    boolean isRevoked() {
        return revokedAt != null;
    }
}
