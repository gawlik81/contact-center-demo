package com.contactcenter.domain.voicebot;

/**
 * Voicebot provider of a tenant ({@code tenant_voicebot_config.provider}, CHECK in V157). Only ElevenLabs today; a
 * further provider needs a migration extending the CHECK and an entry here.
 */
public enum VoicebotProviderType {
    ELEVENLABS
}
