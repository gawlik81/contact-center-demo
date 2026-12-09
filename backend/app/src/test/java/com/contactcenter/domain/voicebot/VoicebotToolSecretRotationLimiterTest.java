package com.contactcenter.domain.voicebot;

import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("BE-322: VoicebotToolSecretRotationLimiter (prawdziwy Redis)")
class VoicebotToolSecretRotationLimiterTest {

    private static StringRedisTemplate redis;

    @BeforeAll
    static void start() {
        redis = RedisTestContainer.stringTemplate();
    }

    @Test
    @DisplayName("5 rotacji przechodzi, 6. -> wyjątek z Retry-After w granicach okna; inny tenant nieobciążony")
    void limitPerTenant() {
        VoicebotToolSecretRotationLimiter limiter = new VoicebotToolSecretRotationLimiter(redis, 5, Duration.ofHours(1));
        UUID tenant = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        for (int i = 0; i < 5; i++) {
            limiter.checkAndIncrement(tenant);
        }
        assertThatThrownBy(() -> limiter.checkAndIncrement(tenant))
                .isInstanceOfSatisfying(VoicebotSecretRateLimitedException.class, e ->
                        assertThat(e.getRetryAfterSeconds()).isBetween(1L, 3600L));
        assertThatCode(() -> limiter.checkAndIncrement(other)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("licznik bez TTL (awaria między INCR a EXPIRE) dostaje TTL przy następnym wywołaniu - blokada nie jest wieczna")
    void repairsMissingTtl() {
        VoicebotToolSecretRotationLimiter limiter = new VoicebotToolSecretRotationLimiter(redis, 5, Duration.ofHours(1));
        UUID tenant = UUID.randomUUID();
        String key = VoicebotToolSecretRotationLimiter.KEY_PREFIX + tenant;
        redis.opsForValue().set(key, "10");
        assertThat(redis.getExpire(key)).isEqualTo(-1L);

        assertThatThrownBy(() -> limiter.checkAndIncrement(tenant)).isInstanceOf(VoicebotSecretRateLimitedException.class);

        assertThat(redis.getExpire(key)).isPositive();
    }

    @Test
    @DisplayName("po upływie okna licznik się zeruje")
    void windowExpires() throws Exception {
        VoicebotToolSecretRotationLimiter limiter = new VoicebotToolSecretRotationLimiter(redis, 1, Duration.ofSeconds(1));
        UUID tenant = UUID.randomUUID();
        limiter.checkAndIncrement(tenant);
        assertThatThrownBy(() -> limiter.checkAndIncrement(tenant)).isInstanceOf(VoicebotSecretRateLimitedException.class);

        Thread.sleep(1_300);

        assertThatCode(() -> limiter.checkAndIncrement(tenant)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Redis niedostępny: fail open (ostrzeżenie, brak wyjątku)")
    void failsOpen() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        when(broken.execute(org.mockito.ArgumentMatchers.<org.springframework.data.redis.core.script.RedisScript<List>>any(),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.<Object>any()))
                .thenThrow(new QueryTimeoutException("down"));

        VoicebotToolSecretRotationLimiter limiter = new VoicebotToolSecretRotationLimiter(broken, 5, Duration.ofHours(1));

        assertThatCode(() -> limiter.checkAndIncrement(UUID.randomUUID())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("konfiguracja: limit < 1 i okno <= 0 odrzucone przy starcie")
    void invalidConfig() {
        assertThatThrownBy(() -> new VoicebotToolSecretRotationLimiter(redis, 0, Duration.ofHours(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new VoicebotToolSecretRotationLimiter(redis, 5, Duration.ZERO))
                .isInstanceOf(IllegalStateException.class);
    }
}
