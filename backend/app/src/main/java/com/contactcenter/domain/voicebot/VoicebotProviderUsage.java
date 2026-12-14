package com.contactcenter.domain.voicebot;

import java.util.OptionalLong;

/** Usage as the voicebot provider reports it (BE-329). Informative only: our slot counter is the source of truth. */
public interface VoicebotProviderUsage {

    /**
     * Conversations in progress with the agent of the tenant. Cached for a few seconds; never throws - any failure
     * (401, timeout, unusable answer) is an empty result.
     */
    OptionalLong liveCalls(VoicebotRuntimeConfig config);
}
