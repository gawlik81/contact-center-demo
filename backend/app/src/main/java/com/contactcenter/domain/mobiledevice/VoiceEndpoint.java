package com.contactcenter.domain.mobiledevice;

/**
 * Voice channel of an agent (ADR-18): the browser softphone ({@code WEB}) or the mobile app leg
 * ({@code client:<identity>}, {@code MOBILE}). Stored in {@code app_user.voice_endpoint} (V171).
 */
public enum VoiceEndpoint {
    WEB,
    MOBILE;

    /** Parses the column value; anything else than {@code MOBILE} is the default channel. */
    static VoiceEndpoint fromColumn(String value) {
        return "MOBILE".equals(value) ? MOBILE : WEB;
    }
}
