package com.contactcenter.domain.voicebot;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;
import java.util.List;

/**
 * Per-tenant limit of tool-secret rotations (BE-322, default 5 per hour): every rotation moves the previous secret into
 * the transition window and overwrites the older one, so a runaway client (or a script) could otherwise push the working
 * secret out of the window before the administrator pasted it into ElevenLabs.
 *
 * <p>A Lua script does INCR and sets the TTL when missing atomically, so the block can never become permanent. Every ATTEMPT counts (also one that
 * ends in 409), because the counter runs before any database work. Redis down: fail OPEN with a WARN - the operation is
 * reserved to an authenticated tenant ADMIN and the bot itself needs Redis anyway.
 */
@Slf4j
@Component
class VoicebotToolSecretRotationLimiter {

    static final String KEY_PREFIX = "rate:voicebot:tool-secret-rotate:";

    private final StringRedisTemplate redis;
    private final int maxPerWindow;
    private final Duration window;

    VoicebotToolSecretRotationLimiter(
            StringRedisTemplate redis,
            @Value("${voicebot.tool-secret.rotation-limit-per-window:5}") int maxPerWindow,
            @Value("${voicebot.tool-secret.rotation-limit-window:PT1H}") Duration window) {
        if (maxPerWindow < 1) {
            throw new IllegalStateException("voicebot.tool-secret.rotation-limit-per-window must be >= 1");
        }
        if (window.isZero() || window.isNegative()) {
            throw new IllegalStateException("voicebot.tool-secret.rotation-limit-window must be positive");
        }
        this.redis = redis;
        this.maxPerWindow = maxPerWindow;
        this.window = window;
    }

    /**
     * INCR + set the TTL when the key has none (new key or one that lost it) + read the TTL, in ONE atomic script, so a
     * crash can never leave a counter without expiry. Returns {count, ttlSeconds}.
     */
    private static final DefaultRedisScript<List> INCR_WITH_TTL = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end "
                    + "return {c, redis.call('TTL', KEYS[1])}", List.class);

    /** @throws VoicebotSecretRateLimitedException when the tenant exhausted its rotations in the window */
    void checkAndIncrement(UUID tenantId) {
        String key = KEY_PREFIX + tenantId;
        try {
            List<?> result = redis.execute(INCR_WITH_TTL, List.of(key), String.valueOf(window.toSeconds()));
            if (result == null || result.size() < 2) {
                log.warn("[VoicebotSecrets] Rotation limiter: empty script result, tenant={}", tenantId);
                return;
            }
            long count = ((Number) result.get(0)).longValue();
            long ttl = ((Number) result.get(1)).longValue();
            if (count > maxPerWindow) {
                log.warn("[VoicebotSecrets] Rotation rate limit exceeded: tenant={}, attempts={}", tenantId, count);
                throw new VoicebotSecretRateLimitedException(Math.max(1L, ttl));
            }
        } catch (DataAccessException e) {
            log.warn("[VoicebotSecrets] Rotation limiter unavailable, failing open: tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
        }
    }
}
