package com.contactcenter.domain.voicebot.elevenlabs;

import java.util.UUID;

/** Test helper: the deprecated PoC bridge with a complete configuration of one tenant. */
@SuppressWarnings("deprecation")
final class PocBridgeFixtures {

    static final String API_KEY = "fake-api-key-123";
    static final String AGENT_ID = "agent_1";
    static final String TOOL_SECRET = "0123456789abcdef0123456789abcdef";

    private PocBridgeFixtures() {}

    static ElevenLabsPocProperties properties(UUID tenant) {
        ElevenLabsPocProperties properties = new ElevenLabsPocProperties();
        properties.setEnabled(true);
        properties.setTenantId(tenant);
        properties.setAgentId(AGENT_ID);
        properties.setApiKey(API_KEY);
        properties.setToolSecret(TOOL_SECRET);
        return properties;
    }

    static ElevenLabsPocBridge bridge(UUID tenant) {
        return new ElevenLabsPocBridge(properties(tenant));
    }
}
