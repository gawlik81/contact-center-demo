package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.cache.CacheInvalidationBus;
import com.contactcenter.infrastructure.cache.CacheInvalidationChannel;
import com.contactcenter.security.TenantContext;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Caffeine-backed {@link VoicebotConfigProvider}. TTL {@code voicebot.config-cache.ttl} (default 60 s) is the safety
 * net for a lost invalidation message. Loader failures are propagated and NOT cached.
 */
@Slf4j
@Service
class VoicebotConfigProviderImpl implements VoicebotConfigProvider {

    private final TenantVoicebotConfigRepository repository;
    private final TenantService tenantService;
    private final CacheInvalidationBus invalidationBus;

    private final Cache<UUID, Optional<VoicebotRuntimeConfig>> configCache;
    private final Cache<UUID, Boolean> allowedCache;

    /** Upper bound of the staleness window (SLA) - see {@link VoicebotConfigProvider}. */
    static final Duration MAX_TTL = Duration.ofMinutes(5);

    @org.springframework.beans.factory.annotation.Autowired
    VoicebotConfigProviderImpl(TenantVoicebotConfigRepository repository,
                               TenantService tenantService,
                               CacheInvalidationBus invalidationBus,
                               @Value("${voicebot.config-cache.ttl:60s}") Duration ttl,
                               @Value("${voicebot.config-cache.max-size:1000}") long maxSize) {
        this(repository, tenantService, invalidationBus, ttl, maxSize, Ticker.systemTicker());
    }

    VoicebotConfigProviderImpl(TenantVoicebotConfigRepository repository,
                               TenantService tenantService,
                               CacheInvalidationBus invalidationBus,
                               Duration ttl,
                               long maxSize,
                               Ticker ticker) {
        if (ttl == null || ttl.isZero() || ttl.isNegative() || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException(
                    "voicebot.config-cache.ttl must be > 0 and <= " + MAX_TTL + " (staleness window of a kill switch)");
        }
        if (maxSize < 1) {
            throw new IllegalArgumentException("voicebot.config-cache.max-size must be >= 1");
        }
        this.repository = repository;
        this.tenantService = tenantService;
        this.invalidationBus = invalidationBus;
        this.configCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(maxSize).ticker(ticker).build();
        this.allowedCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(maxSize).ticker(ticker).build();
    }

    @PostConstruct
    void subscribeToInvalidation() {
        invalidationBus.subscribe(CacheInvalidationChannel.VOICEBOT_CONFIG, this::invalidate);
    }

    @Override
    public Optional<VoicebotRuntimeConfig> find(UUID tenantId) {
        if (tenantId == null) {
            return Optional.empty();
        }
        return configCache.get(tenantId, this::loadConfig);
    }

    @Override
    public boolean isAiAgentsAllowed(UUID tenantId) {
        if (tenantId == null) {
            return false;
        }
        return allowedCache.get(tenantId, tenantService::isAiAgentsEnabled);
    }

    @Override
    public void invalidate(UUID tenantId) {
        if (tenantId == null) {
            return;
        }
        configCache.invalidate(tenantId);
        allowedCache.invalidate(tenantId);
        log.debug("[VoicebotConfig] Cache invalidated: tenant={}", tenantId);
    }

    /**
     * Reads the row with TenantContext set explicitly (the voice webhook clears it before the IVR; a webhook path has
     * none). The caller's previous context is restored, never just cleared: on a REST path the request context must
     * survive this call.
     */
    private Optional<VoicebotRuntimeConfig> loadConfig(UUID tenantId) {
        TenantContext.Snapshot previous = TenantContext.snapshot();
        try {
            TenantContext.setTenantId(tenantId);
            return repository.findForRuntime(tenantId).map(VoicebotRuntimeConfig::from);
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }
}
