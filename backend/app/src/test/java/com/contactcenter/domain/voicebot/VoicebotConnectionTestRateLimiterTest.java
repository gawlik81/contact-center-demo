package com.contactcenter.domain.voicebot;

import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("BE-330: VoicebotConnectionTestRateLimiter (prawdziwy Redis)")
class VoicebotConnectionTestRateLimiterTest {

    @Test
    @DisplayName("10 testow przechodzi, 11. odrzucony z Retry-After; inny tenant nieobciazony")
    void limitPerTenant() {
        VoicebotConnectionTestRateLimiter limiter = new VoicebotConnectionTestRateLimiter(
                RedisTestContainer.stringTemplate(), 10, Duration.ofMinutes(1));
        UUID tenant = UUID.randomUUID();

        for (int i = 0; i < 10; i++) {
            assertThat(limiter.tryAcquire(tenant)).isEmpty();
        }
        assertThat(limiter.tryAcquire(tenant).orElseThrow()).isBetween(1L, 60L);
        assertThat(limiter.tryAcquire(UUID.randomUUID())).isEmpty();
    }

    @Test
    @DisplayName("Redis niedostepny: fail open")
    void failsOpen() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        when(broken.execute(org.mockito.ArgumentMatchers.<RedisScript<List>>any(), anyList(),
                org.mockito.ArgumentMatchers.<Object>any())).thenThrow(new QueryTimeoutException("down"));

        assertThat(new VoicebotConnectionTestRateLimiter(broken, 1, Duration.ofMinutes(1))
                .tryAcquire(UUID.randomUUID())).isEmpty();
    }
}
