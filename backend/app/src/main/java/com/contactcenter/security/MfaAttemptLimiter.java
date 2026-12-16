package com.contactcenter.security;

import com.contactcenter.domain.exception.RateLimitExceededException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * BE-347: limit of TOTP attempts at {@code POST /api/auth/mfa/verify}: {@value #MAX_ATTEMPTS} codes per user per
 * {@value #WINDOW_SECONDS} s. A 6-digit code has a million values and the verifier accepts three time steps, so
 * without a limit a stolen password plus a pending token would be brute-forceable within a login's lifetime.
 *
 * <p>Redis INCR + EXPIRE like {@link LoginRateLimiter}, but in ONE atomic Lua call that also returns the remaining TTL
 * (used for {@code Retry-After}; no extra round trip, and a counter that lost its TTL is healed in the same call).
 * Per USER (the pending token is bound to one account; per-IP would let a botnet through) and counted BEFORE the code
 * is checked, so parallel guesses cannot overshoot the limit. A correct code resets it ({@link #reset(UUID)}). Replay
 * protection of an already used code stays in {@link MfaService}. Key: {@code rate:mfa:{userId}}. Redis unavailable =
 * the call fails (fail-closed).
 *
 * <p>Known trade-offs (documented in ARCHITECTURE.md 6.2): anyone who knows the password can burn the budget and lock the
 * real user out of {@code mfa/verify} for the window (a lockout, not a bypass; already verified sessions are
 * unaffected) - every block is counted in {@value #METER_BLOCKED} for alerting. And the counter lives in Redis: an
 * eviction ({@code allkeys-lru}) silently resets it, so Redis must not evict these keys (see the docs).
 */
@Slf4j
@Component
public class MfaAttemptLimiter {

    static final int MAX_ATTEMPTS = 5;
    static final long WINDOW_SECONDS = 900L; // 15 min
    private static final String KEY_PREFIX = "rate:mfa:";

    /** Counter of refused attempts (the 6th and later within a window). Alert on a sustained rate. */
    public static final String METER_BLOCKED = "security.mfa.attempts.blocked";

    /** INCR; TTL on the first attempt or when the key has none; returns {count, remaining TTL in seconds}. */
    private static final DefaultRedisScript<List> COUNT_SCRIPT = new DefaultRedisScript<>("""
            local c = redis.call('INCR', KEYS[1])
            local t = redis.call('TTL', KEYS[1])
            if c == 1 or t < 0 then
              redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
              t = tonumber(ARGV[1])
            end
            return {c, t}
            """, List.class);

    private final StringRedisTemplate redisTemplate;
    private final MeterRegistry meters;

    public MfaAttemptLimiter(StringRedisTemplate redisTemplate, MeterRegistry meters) {
        this.redisTemplate = redisTemplate;
        this.meters = meters;
        meters.counter(METER_BLOCKED); // visible at 0 from startup, so an alert works from the first scrape
    }

    /**
     * Counts one attempt.
     *
     * @throws RateLimitExceededException (HTTP 429, {@code Retry-After} = real remaining seconds of the window) when
     *                                    this is attempt number {@code MAX_ATTEMPTS + 1} or later within the window
     */
    @SuppressWarnings("unchecked")
    public void checkAndIncrement(UUID userId) {
        List<Long> result = redisTemplate.execute(COUNT_SCRIPT, List.of(KEY_PREFIX + userId),
                String.valueOf(WINDOW_SECONDS));
        if (result == null || result.size() < 2) {
            // never on a working connection; refusing is the safe answer
            throw new IllegalStateException("MFA attempt counter unavailable");
        }
        long count = result.get(0);
        long remaining = result.get(1);
        if (count > MAX_ATTEMPTS) {
            meters.counter(METER_BLOCKED).increment();
            log.warn("[RateLimit][MFA] Attempt limit exceeded: userId={} ({} attempts, retry in {} s)", userId, count,
                    remaining);
            throw new RateLimitExceededException(
                    "Zbyt wiele prób weryfikacji kodu MFA. Spróbuj ponownie za " + Math.max(1L, (remaining + 59) / 60)
                            + " min.", remaining);
        }
    }

    /** Clears the counter after a correct code. */
    public void reset(UUID userId) {
        redisTemplate.delete(KEY_PREFIX + userId);
    }
}
