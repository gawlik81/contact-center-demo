package com.contactcenter.domain.routing;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Redis-backed {@link ReleaseExclusionStore}: a SET per tenant+contact
 * ({@code routing:release-excl:{tenantId}:{contactId}}) holding agent ids, with a TTL
 * ({@code routing.release-exclusion-ttl}, default 5 minutes) refreshed on every release.
 * A second release by another agent therefore adds to the set. Redis errors are logged and swallowed.
 */
@Slf4j
@Component
class RedisReleaseExclusionStore implements ReleaseExclusionStore {

    static final String KEY_PREFIX = "routing:release-excl:";
    /** BE-357: exclusions written by the ring-first disposition (the only ones PHONE routing honours). */
    static final String RING_FIRST_KEY_PREFIX = "routing:ringfirst-excl:";
    /** Counter of failed exclusion writes: without the entry the protection against a re-offer silently vanishes. */
    static final String WRITE_FAILED_METRIC = "routing.exclusion.write_failed";

    private final StringRedisTemplate redisTemplate;
    private final Duration ttl;
    private final MeterRegistry meters;

    @Autowired
    RedisReleaseExclusionStore(StringRedisTemplate redisTemplate,
                               @Value("${routing.release-exclusion-ttl:5m}") Duration ttl,
                               MeterRegistry meters) {
        this.redisTemplate = redisTemplate;
        this.ttl = ttl;
        this.meters = meters;
    }

    RedisReleaseExclusionStore(StringRedisTemplate redisTemplate, Duration ttl) {
        this(redisTemplate, ttl, new SimpleMeterRegistry());
    }

    @Override
    public void exclude(UUID tenantId, UUID contactId, UUID agentId) {
        write(KEY_PREFIX, "release", tenantId, contactId, agentId);
    }

    @Override
    public void excludeForRingFirst(UUID tenantId, UUID contactId, UUID agentId) {
        write(RING_FIRST_KEY_PREFIX, "ring_first", tenantId, contactId, agentId);
    }

    @Override
    public Set<UUID> excludedAgents(UUID tenantId, UUID contactId) {
        return read(KEY_PREFIX, tenantId, contactId);
    }

    @Override
    public Set<UUID> excludedForRingFirst(UUID tenantId, UUID contactId) {
        return read(RING_FIRST_KEY_PREFIX, tenantId, contactId);
    }

    private void write(String prefix, String kind, UUID tenantId, UUID contactId, UUID agentId) {
        String key = key(prefix, tenantId, contactId);
        try {
            redisTemplate.opsForSet().add(key, agentId.toString());
            redisTemplate.expire(key, ttl);
        } catch (Exception e) {
            meters.counter(WRITE_FAILED_METRIC, "kind", kind).increment();
            log.warn("[ReleaseExclusion] Nie udało się zapisać wykluczenia (routing bez wykluczenia): " +
                    "kind={}, contactId={}, agentId={}, error={}", kind, contactId, agentId, e.getMessage());
        }
    }

    private Set<UUID> read(String prefix, UUID tenantId, UUID contactId) {
        try {
            Set<String> members = redisTemplate.opsForSet().members(key(prefix, tenantId, contactId));
            if (members == null || members.isEmpty()) {
                return Set.of();
            }
            Set<UUID> result = new HashSet<>();
            for (String member : members) {
                try {
                    result.add(UUID.fromString(member));
                } catch (IllegalArgumentException ignored) {
                    log.warn("[ReleaseExclusion] Pomijam niepoprawny wpis wykluczenia: contactId={}", contactId);
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("[ReleaseExclusion] Nie udało się odczytać wykluczeń (traktuję jako brak): " +
                    "contactId={}, error={}", contactId, e.getMessage());
            return Set.of();
        }
    }

    private static String key(String prefix, UUID tenantId, UUID contactId) {
        return prefix + tenantId + ":" + contactId;
    }
}
