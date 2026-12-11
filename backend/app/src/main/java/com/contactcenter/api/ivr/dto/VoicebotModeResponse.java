package com.contactcenter.api.ivr.dto;

/**
 * Which bot serves the VOICEBOT node for new calls of the tenant (BE-336).
 *
 * @param botMode {@code ELEVENLABS_AGENT} - the tenant's ElevenLabs agent (outputs {@code next}/{@code escalate}/
 *                {@code fallback}, the node prompt is read before the agent); {@code ASR_NLU} - recording and the
 *                Whisper service
 */
public record VoicebotModeResponse(BotMode botMode) {

    public enum BotMode { ELEVENLABS_AGENT, ASR_NLU }

    public static VoicebotModeResponse of(boolean elevenLabsActive) {
        return new VoicebotModeResponse(elevenLabsActive ? BotMode.ELEVENLABS_AGENT : BotMode.ASR_NLU);
    }
}
