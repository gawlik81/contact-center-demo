package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.VoicebotProviderUsage;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * {@link VoicebotProviderUsage} of ElevenLabs (BE-329). One call per tenant per {@link #TTL}, whatever the number of
 * open admin pages; failures are cached too, so that a bad key is not retried on every refresh. The key of the entry
 * holds the configuration version, region and agent: a saved change is asked about immediately, also when a deleted
 * configuration is created again (its version restarts from zero) with another agent.
 */
@Slf4j
@Component
class ElevenLabsLiveCount implements VoicebotProviderUsage {

    static final Duration TTL = Duration.ofSeconds(15);
    private static final long MAX_ENTRIES = 1000;

    private record Key(UUID tenantId, long version, VoicebotRegion region, String agentId) {}

    private final ElevenLabsClient client;
    private final AsyncCache<Key, OptionalLong> cache;

    @Autowired
    ElevenLabsLiveCount(ElevenLabsClient client) {
        this(client, Ticker.systemTicker());
    }

    ElevenLabsLiveCount(ElevenLabsClient client, Ticker ticker) {
        this.client = client;
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(TTL)
                .maximumSize(MAX_ENTRIES)
                .ticker(ticker)
                .buildAsync();
    }

    @Override
    public OptionalLong liveCalls(VoicebotRuntimeConfig config) {
        CompletableFuture<OptionalLong> own = new CompletableFuture<>();
        CompletableFuture<OptionalLong> cached =
                cache.get(new Key(config.tenantId(), config.version(), config.region(), config.agentId()),
                        (key, executor) -> own);
        if (cached == own) {
            // The HTTP call runs on the requesting thread, outside the cache's map lock.
            OptionalLong result = OptionalLong.empty();
            try {
                result = fetch(config);
            } finally {
                own.complete(result);
            }
        }
        return cached.join();
    }

    private OptionalLong fetch(VoicebotRuntimeConfig config) {
        try {
            return OptionalLong.of(client.fetchLiveCount(config));
        } catch (RuntimeException e) {
            // ElevenLabsException messages carry no key and no response body
            log.debug("[ElevenLabsLiveCount] Not available: tenant={}, reason={}",
                    config.tenantId(), e instanceof ElevenLabsException ? e.getMessage() : e.getClass().getSimpleName());
            return OptionalLong.empty();
        }
    }
}
