package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.SessionCloseReason;

/**
 * Values of {@code agent_mobile_device.revoke_reason} (VARCHAR(32)). Session-closing paths store the name of their
 * {@link SessionCloseReason}; the constants below cover the other ways a device stops being active.
 */
public final class MobileDeviceRevokeReasons {

    /** A newer registration took over (another device of the agent, or the same phone used by another agent). */
    public static final String REPLACED = "REPLACED";
    /** The agent unregistered the device ({@code DELETE}). */
    public static final String UNREGISTERED = "UNREGISTERED";
    /** The refresh family is dead (key change, expiry, cleanup) and a sweep noticed it. */
    public static final String SESSION_ENDED = "SESSION_ENDED";

    /** SUPER_ADMIN switched {@code tenant.mobile_app_enabled} off (BE-350). */
    public static final String MOBILE_APP_DISABLED = "MOBILE_APP_DISABLED";

    /** Column length of {@code revoke_reason}. */
    public static final int MAX_LENGTH = 32;

    private MobileDeviceRevokeReasons() {
    }

    static String of(SessionCloseReason reason) {
        return reason.name();
    }
}
