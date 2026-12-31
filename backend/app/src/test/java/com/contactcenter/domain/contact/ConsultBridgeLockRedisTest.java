package com.contactcenter.domain.contact;

import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** BE-466 on a real Redis. */
@DisplayName("ConsultBridgeLock (Redis)")
class ConsultBridgeLockRedisTest {

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final ConsultBridgeLock first = new ConsultBridgeLock(redis, Duration.ofMillis(400));
    private final ConsultBridgeLock second = new ConsultBridgeLock(redis, Duration.ofMillis(400));
    private final UUID tenant = UUID.randomUUID();
    private final String key = "consult-bridge-lock:" + tenant + ":CA2";

    @AfterEach
    void stop() {
        first.shutdown();
        second.shutdown();
    }

    @Test
    @DisplayName("contention: one holder per leg, free again after close")
    void contention() {
        ConsultBridgeLock.Lease lease = first.tryAcquire(tenant, "CA2").orElseThrow();

        assertThat(second.tryAcquire(tenant, "CA2")).isEmpty();
        assertThat(second.tryAcquire(tenant, "CA3")).isPresent();
        lease.close();
        assertThat(second.tryAcquire(tenant, "CA2")).isPresent();
    }

    @Test
    @DisplayName("renewed while held: outlives several TTLs")
    void renewedWhileHeld() throws InterruptedException {
        ConsultBridgeLock.Lease lease = first.tryAcquire(tenant, "CA2").orElseThrow();

        Thread.sleep(1500);

        assertThat(second.tryAcquire(tenant, "CA2")).isEmpty();
        lease.close();
        assertThat(redis.hasKey(key)).isFalse();
    }

    @Test
    @DisplayName("ownership-safe: closing a lease whose key now belongs to another holder leaves it")
    void releaseIsOwnershipSafe() {
        ConsultBridgeLock.Lease lease = first.tryAcquire(tenant, "CA2").orElseThrow();
        redis.opsForValue().set(key, "someone-else", Duration.ofSeconds(30));

        lease.close();

        assertThat(redis.opsForValue().get(key)).isEqualTo("someone-else");
        redis.delete(key);
    }

    @Test
    @DisplayName("a Redis error on release does not reach the caller")
    void releaseSwallowsRedisErrors() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        org.springframework.data.redis.core.ValueOperations<String, String> ops =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(broken.opsForValue()).thenReturn(ops);
        when(ops.setIfAbsent(any(), any(), any(Duration.class))).thenReturn(true);
        when(broken.execute(any(org.springframework.data.redis.core.script.RedisScript.class), any(), any()))
                .thenThrow(new IllegalStateException("down"));
        ConsultBridgeLock lock = new ConsultBridgeLock(broken, Duration.ofSeconds(60));
        ConsultBridgeLock.Lease lease = lock.tryAcquire(tenant, "CA2").orElseThrow();

        assertThatNoException().isThrownBy(lease::close);
        lock.shutdown();
    }
}
