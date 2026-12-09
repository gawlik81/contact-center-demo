package com.contactcenter.domain.voicebot;

import java.util.UUID;

/**
 * Published (Spring event) whenever something that {@link VoicebotConfigProvider} caches changed for a tenant: the
 * {@code tenant_voicebot_config} row (save/delete in the repository) or the platform permission
 * {@code tenant.ai_agents_enabled} (BE-320). Payload = tenantId only, never a secret.
 * {@link VoicebotConfigInvalidationPublisher} turns it, after commit, into a local invalidation and a cross-instance
 * message ({@code CacheInvalidationChannel.VOICEBOT_CONFIG}).
 */
public record VoicebotConfigChangedEvent(UUID tenantId) {
}
