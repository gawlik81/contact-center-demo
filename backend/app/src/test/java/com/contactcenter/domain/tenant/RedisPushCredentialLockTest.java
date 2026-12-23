package com.contactcenter.domain.tenant;

import com.contactcenter.infrastructure.config.MobilePushProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("BE-351 M1: RedisPushCredentialLock - SET NX PX per konto, klucz z hasha")
class RedisPushCredentialLockTest {

    private static final String ACCOUNT = "AC" + "7".repeat(32);

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private RedisPushCredentialLock lock;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        MobilePushProperties properties = new MobilePushProperties();
        properties.setLockSeconds(90);
        lock = new RedisPushCredentialLock(redis, properties);
    }

    @Test
    @DisplayName("klucz = namespace + SHA-256 Account SID (nie surowy SID), TTL z konfiguracji, wartosc = losowy token wlasciciela")
    void acquireUsesHashedKeyAndTtl() {
        when(ops.setIfAbsent(any(), any(), any(Duration.class))).thenReturn(true);

        Optional<String> token = lock.tryAcquire(ACCOUNT);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> value = ArgumentCaptor.forClass(String.class);
        verify(ops).setIfAbsent(key.capture(), value.capture(), eq(Duration.ofSeconds(90)));
        assertThat(token).contains(value.getValue());
        assertThat(key.getValue()).startsWith("push-credential:fcm:lock:").doesNotContain(ACCOUNT);
        assertThat(key.getValue()).hasSize("push-credential:fcm:lock:".length() + 64);
        assertThat(key.getValue()).isEqualTo(RedisPushCredentialLock.key(ACCOUNT));
        assertThat(RedisPushCredentialLock.key("AC" + "8".repeat(32))).isNotEqualTo(key.getValue());
    }

    @Test
    @DisplayName("zajeta blokada (SET NX = false) albo null: pusty wynik")
    void busyLockIsEmpty() {
        when(ops.setIfAbsent(any(), any(), any(Duration.class))).thenReturn(false, (Boolean) null);

        assertThat(lock.tryAcquire(ACCOUNT)).isEmpty();
        assertThat(lock.tryAcquire(ACCOUNT)).isEmpty();
    }

    @Test
    @DisplayName("zwolnienie: skrypt compare-and-delete na tym samym kluczu z tokenem wlasciciela; blad Redisa nie wywala wywolujacego")
    @SuppressWarnings("unchecked")
    void releaseIsOwnerChecked() {
        lock.release(ACCOUNT, "owner-1");

        verify(redis).execute(any(RedisScript.class), eq(List.of(RedisPushCredentialLock.key(ACCOUNT))), eq("owner-1"));

        when(redis.execute(any(RedisScript.class), anyList(), any())).thenThrow(new IllegalStateException("down"));
        lock.release(ACCOUNT, "owner-1"); // must not throw
    }
}
