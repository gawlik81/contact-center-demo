package com.contactcenter.domain.mobiledevice;

import java.time.Instant;
import java.util.UUID;

/** Read model of a mobile device handed to the API and to the consumers (token Voice, presence, call routing). */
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
