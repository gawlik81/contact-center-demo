package com.contactcenter.domain.voicebot;

import com.contactcenter.infrastructure.cache.CacheInvalidationBus;
import com.contactcenter.infrastructure.cache.CacheInvalidationChannel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * After the change is COMMITTED (an instance that reloaded before the commit would cache the old state again): drops
 * the local cache entry at once (so this instance does not depend on Redis for its own change) and publishes the
 * cross-instance invalidation (payload = tenantId only). A Redis failure is absorbed by the bus, so it cannot fail the
 * committed change; the cache TTL is the safety net. Pattern of {@code TwilioConfigInvalidationPublisher}.
 */
@Component
@RequiredArgsConstructor
public class VoicebotConfigInvalidationPublisher {

    private final VoicebotConfigProvider provider;
    private final CacheInvalidationBus bus;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void onVoicebotConfigChanged(VoicebotConfigChangedEvent event) {
        provider.invalidate(event.tenantId());
        bus.publish(CacheInvalidationChannel.VOICEBOT_CONFIG, event.tenantId());
    }
}
