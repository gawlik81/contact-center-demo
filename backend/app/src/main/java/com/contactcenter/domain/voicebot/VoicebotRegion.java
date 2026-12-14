package com.contactcenter.domain.voicebot;

/**
 * Region of the tenant's ElevenLabs account ({@code tenant_voicebot_config.region}, CHECK in V157, OD-10).
 *
 * <p>The region is an attribute of the account/API key. The platform derives the API base URL from it (BE-323); a
 * tenant never supplies a URL (SSRF). Regions other than {@link #US} are an ElevenLabs Enterprise feature.
 */
public enum VoicebotRegion {
    US, EU, IN, SG
}
