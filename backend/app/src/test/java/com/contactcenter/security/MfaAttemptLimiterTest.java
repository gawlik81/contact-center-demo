package com.contactcenter.security;

import com.contactcenter.domain.exception.RateLimitExceededException;
import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** BE-347: attempt limiter on a REAL Redis (INCR/EXPIRE semantics are the point, not a mock). */
@DisplayName("MfaAttemptLimiter (BE-347): 5 prób / 15 min / użytkownik")
class MfaAttemptLimiterTest {

    private final io.micrometer.core.instrument.simple.SimpleMeterRegistry meters =
            new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final MfaAttemptLimiter limiter = new MfaAttemptLimiter(redis, meters);

    @Test
    @DisplayName("pięć prób przechodzi, szósta rzuca RateLimitExceededException; TTL okna = 900 s")
    void sixthAttemptIsRefused() {
        UUID user = UUID.randomUUID();

        for (int i = 0; i < 5; i++) {
            limiter.checkAndIncrement(user);
        }

        assertThatThrownBy(() -> limiter.checkAndIncrement(user))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e ->
                        assertThat(e.getRetryAfterSeconds()).as("real remaining TTL, not the constant")
                                .isBetween(800L, 900L));
        assertThat(redis.getExpire("rate:mfa:" + user)).isBetween(800L, 900L);
        assertThat(meters.get(MfaAttemptLimiter.METER_BLOCKED).counter().count()).isEqualTo(1);
    }

    @Test
    @DisplayName("reset zeruje licznik; licznik jest per użytkownik")
    void resetClearsAndCountersAreIndependent() {
        UUID user = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            limiter.checkAndIncrement(user);
        }

        assertThatCode(() -> limiter.checkAndIncrement(other)).doesNotThrowAnyException();
        limiter.reset(user);

        assertThatCode(() -> limiter.checkAndIncrement(user)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Retry-After to faktycznie pozostały TTL okna (skrócony TTL -> mniejsza wartość)")
    void retryAfterFollowsTheRemainingTtl() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            limiter.checkAndIncrement(user);
        }
        redis.expire("rate:mfa:" + user, java.time.Duration.ofSeconds(120));

        assertThatThrownBy(() -> limiter.checkAndIncrement(user))
                .isInstanceOfSatisfying(RateLimitExceededException.class,
                        e -> assertThat(e.getRetryAfterSeconds()).isBetween(110L, 120L));
    }

    @Test
    @DisplayName("licznik bez TTL (przerwany między INCR a EXPIRE) dostaje TTL, więc nie blokuje na stałe")
    void counterWithoutTtlIsHealed() {
        UUID user = UUID.randomUUID();
        redis.opsForValue().set("rate:mfa:" + user, "3"); // no TTL

        limiter.checkAndIncrement(user);

        assertThat(redis.getExpire("rate:mfa:" + user)).isBetween(800L, 900L);
    }
}
