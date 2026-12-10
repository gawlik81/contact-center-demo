package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.contactcenter.domain.voicebot.VoicebotSlotService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Test helper: a per-tenant voicebot configuration (BE-324 replaced the PoC bridge) and a provider serving it. */
@SuppressWarnings("deprecation")
final class PocBridgeFixtures {

    static final String API_KEY = "fake-api-key-123";
    static final String AGENT_ID = "agent_1";
    static final String TOOL_SECRET = "0123456789abcdef0123456789abcdef";

    private PocBridgeFixtures() {}

    /** Legacy PoC properties, still used by the legacy global-secret controllers. */
    static ElevenLabsPocProperties properties(UUID tenant) {
        ElevenLabsPocProperties properties = new ElevenLabsPocProperties();
        properties.setEnabled(true);
        properties.setTenantId(tenant.toString());
        properties.setAgentId(AGENT_ID);
        properties.setApiKey(API_KEY);
        properties.setToolSecret(TOOL_SECRET);
        return properties;
    }

    /** Complete, enabled configuration of the tenant (region US). */
    static VoicebotRuntimeConfig config(UUID tenant) {
        return config(tenant, AGENT_ID, API_KEY, true);
    }

    static VoicebotRuntimeConfig config(UUID tenant, String agentId, String apiKey, boolean enabled) {
        return new VoicebotRuntimeConfig(tenant, VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, enabled, agentId,
                apiKey, null, sha256(TOOL_SECRET), null, null, null, null, 0L);
    }

    /** A provider that knows exactly the given configurations (and nothing about any other tenant). */
    static VoicebotConfigProvider provider(VoicebotRuntimeConfig... configs) {
        VoicebotConfigProvider provider = mock(VoicebotConfigProvider.class);
        when(provider.find(org.mockito.ArgumentMatchers.any())).thenReturn(Optional.empty());
        for (VoicebotRuntimeConfig config : configs) {
            when(provider.find(config.tenantId())).thenReturn(Optional.of(config));
        }
        return provider;
    }

    /** Slot service that always grants the slot (the limit itself is tested in VoicebotSlotServiceIntegrationTest). */
    static VoicebotSlotService slots() {
        VoicebotSlotService slots = mock(VoicebotSlotService.class);
        when(slots.acquire(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(VoicebotSlotService.Acquisition.ACQUIRED);
        return slots;
    }

    static VoicebotConfigProvider provider(UUID tenant) {
        return provider(config(tenant));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
