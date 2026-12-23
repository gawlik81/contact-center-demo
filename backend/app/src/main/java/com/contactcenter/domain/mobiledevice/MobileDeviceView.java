package com.contactcenter.domain.mobiledevice;

import java.time.Instant;
import java.util.UUID;

/**
 * Read model of a mobile device handed to the API and to the consumers (token Voice, presence, call routing).
 *
 * <p>PRIVACY: {@code installationId} identifies a phone and is a capability (knowing it lets another agent revoke the
 * device through the shared-phone rule). It must NEVER be shown to anyone but the owner: no supervisor or admin
 * list, panel or export may map it.
 */
public record MobileDeviceView(
        UUID deviceId,
        UUID userId,
        UUID installationId,
        String platform,
        String voiceIdentity,
        UUID authSessionId,
        String appVersion,
        String osVersion,
        String deviceModel,
        Instant registeredAt,
        Instant lastSeenAt) {

    static MobileDeviceView of(AgentMobileDevice d) {
        return new MobileDeviceView(d.getId(), d.getUserId(), d.getInstallationId(), d.getPlatform(),
                d.getVoiceIdentity(), d.getAuthSessionId(), d.getAppVersion(), d.getOsVersion(), d.getDeviceModel(),
                d.getRegisteredAt(), d.getLastSeenAt());
    }
}
