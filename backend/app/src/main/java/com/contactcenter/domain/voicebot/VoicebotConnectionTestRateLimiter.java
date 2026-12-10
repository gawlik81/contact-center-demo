package com.contactcenter.domain.voicebot;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Per-tenant limit of connection tests that reach the provider (BE-330, default 10 per minute), shared by all instances.
 * Same fixed window and Lua script as {@link VoicebotToolSecretRotationLimiter}; Redis down = fail OPEN with a WARN (an
 * authenticated ADMIN, a read-only request to a fixed host).
 */
@Slf4j
@Component
class VoicebotConnectionTestRateLimiter {

    static final String KEY_PREFIX = "rate:voicebot:connection-test:";

    private final StringRedisTemplate redis;
    private final int maxPerWindow;
    private final Duration window;

    VoicebotConnectionTestRateLimiter(
            StringRedisTemplate redis,
            @Value("${voicebot.connection-test.limit-per-window:10}") int maxPerWindow,
            @Value("${voicebot.connection-test.limit-window:PT1M}") Duration window) {
        if (maxPerWindow < 1) {
            throw new IllegalStateException("voicebot.connection-test.limit-per-window must be >= 1");
        }
        if (window.isZero() || window.isNegative()) {
            throw new IllegalStateException("voicebot.connection-test.limit-window must be positive");
        }
        this.redis = redis;
        this.maxPerWindow = maxPerWindow;
        this.window = window;
    }

    /** Counts the attempt; empty = allowed, otherwise the seconds until the window ends. */
    OptionalLong tryAcquire(UUID tenantId) {
        try {
            List<?> result = redis.execute(VoicebotToolSecretRotationLimiter.INCR_WITH_TTL,
                    List.of(KEY_PREFIX + tenantId), String.valueOf(Math.max(1L, window.toSeconds())));
            if (result == null || result.size() < 2) {
                log.warn("[VoicebotConnectionTest] Rate limiter: empty script result, tenant={}", tenantId);
                return OptionalLong.empty();
            }
            if (((Number) result.get(0)).longValue() > maxPerWindow) {
                log.warn("[VoicebotConnectionTest] Rate limit exceeded: tenant={}", tenantId);
                return OptionalLong.of(Math.max(1L, ((Number) result.get(1)).longValue()));
            }
        } catch (DataAccessException e) {
            log.warn("[VoicebotConnectionTest] Rate limiter unavailable, failing open: tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
        }
        return OptionalLong.empty();
    }
}
