package com.contactcenter.domain.mobiledevice;

import java.util.UUID;

/**
 * Registration of the caller's device. {@code authSessionId} is the {@code sid} claim of the access token the request
 * was made with (the refresh-token family the device is bound to).
 */
public record RegisterMobileDeviceCommand(
        UUID tenantId,
        UUID userId,
        UUID installationId,
        String platform,
        UUID authSessionId,
        String appVersion,
        String osVersion,
        String deviceModel) {
}
