package com.contactcenter.security;

import com.contactcenter.domain.exception.RateLimitExceededException;
import com.contactcenter.support.RedisTestContainer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** BE-414: {@link TenantLookupRateLimiter} on a REAL Redis. Every test uses a random IP / e-mail (shared container). */
@DisplayName("TenantLookupRateLimiter (BE-414): per IP i per skrot e-maila")
class TenantLookupRateLimiterTest {

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final TenantLookupRateLimiter limiter = new TenantLookupRateLimiter(redis, meters, 20, 3, 900);

    private static String ip() {
        return "203.0.113." + UUID.randomUUID();
    }

    private static String email() {
        return UUID.randomUUID() + "@example.com";
    }

    private void hit(TenantLookupRateLimiter l, String ip, String email, int n) {
        for (int i = 0; i < n; i++) {
            l.checkAndIncrement(ip, email);
        }
    }

    @Test
    @DisplayName("per e-mail: trzy zapytania przechodza, czwarte to 429 z realnym Retry-After; nie zalezy od IP")
    void perEmailLimitAcrossAddresses() {
        String email = email();
        hit(limiter, ip(), email, 2);
        limiter.checkAndIncrement(ip(), email);

        assertThatThrownBy(() -> limiter.checkAndIncrement(ip(), email))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e -> {
                    assertThat(e.getRetryAfterSeconds()).isBetween(1L, 900L);
                    assertThat(e.getMessage()).doesNotContain(email);
                });
    }

    @Test
    @DisplayName("per IP: po przekroczeniu limitu adresu odmowa takze dla nowego e-maila; inny adres nietkniety")
    void perIpLimit() {
        TenantLookupRateLimiter strict = new TenantLookupRateLimiter(redis, meters, 4, 100, 900);
        String ip = ip();
        assertThatCode(() -> {
            for (int i = 0; i < 4; i++) {
                strict.checkAndIncrement(ip, email());
            }
        }).doesNotThrowAnyException();

        assertThatThrownBy(() -> strict.checkAndIncrement(ip, email())).isInstanceOf(RateLimitExceededException.class);
        assertThatCode(() -> strict.checkAndIncrement(ip(), email())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("odmowa przez licznik IP nie nabija licznika e-maila (jeden adres nie wypala budzetu ofiary)")
    void ipRefusalDoesNotTouchEmailCounter() {
        TenantLookupRateLimiter strict = new TenantLookupRateLimiter(redis, meters, 2, 3, 900);
        String ip = ip();
        String victim = email();
        strict.checkAndIncrement(ip, email());
        strict.checkAndIncrement(ip, email());
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> strict.checkAndIncrement(ip, victim))
                    .isInstanceOf(RateLimitExceededException.class);
        }

        // the victim's own budget (3) from other addresses is intact
        assertThatCode(() -> {
            for (int i = 0; i < 3; i++) {
                strict.checkAndIncrement(ip(), victim);
            }
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("normalizacja: 'A@X.com ' i 'a@x.com' dziela licznik")
    void normalizationSharesCounter() {
        String local = UUID.randomUUID().toString();
        limiter.checkAndIncrement(ip(), " " + local.toUpperCase() + "@Example.COM ");
        limiter.checkAndIncrement(ip(), local + "@example.com");
        limiter.checkAndIncrement(ip(), local + "@EXAMPLE.com");

        assertThatThrownBy(() -> limiter.checkAndIncrement(ip(), local + "@example.com"))
                .isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    @DisplayName("klucze Redis zawieraja tylko skrot e-maila, nigdy adres")
    void keysContainNoRawEmail() {
        String email = email();
        String ip = ip();
        limiter.checkAndIncrement(ip, email);

        Set<String> keys = redis.keys("rate:tenant-lookup:{tenant-lookup}:*" + ip + "*");
        Set<String> emailKeys = redis.keys("rate:tenant-lookup:{tenant-lookup}:email:"
                + LoginRateLimiter.hash(email));
        assertThat(keys).hasSize(1);
        assertThat(emailKeys).hasSize(1);
        assertThat(redis.keys("rate:tenant-lookup:*")).noneMatch(k -> k.contains(email) || k.contains("@"));
    }

    @Test
    @DisplayName("okno wygasa: po TTL licznik startuje od zera")
    void windowResets() {
        TenantLookupRateLimiter shortWindow = new TenantLookupRateLimiter(redis, meters, 20, 1, 1);
        String email = email();
        shortWindow.checkAndIncrement(ip(), email);
        assertThatThrownBy(() -> shortWindow.checkAndIncrement(ip(), email))
                .isInstanceOf(RateLimitExceededException.class);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(
                () -> assertThatCode(() -> shortWindow.checkAndIncrement(ip(), email)).doesNotThrowAnyException());
    }

    @Test
    @DisplayName("licznik bez TTL jest leczony przy kolejnym zapytaniu")
    void counterWithoutTtlIsHealed() {
        String email = email();
        String key = "rate:tenant-lookup:{tenant-lookup}:email:" + LoginRateLimiter.hash(email);
        redis.opsForValue().set(key, "1");
        assertThat(redis.getExpire(key)).isEqualTo(-1L);

        limiter.checkAndIncrement(ip(), email);

        assertThat(redis.getExpire(key)).isPositive();
    }

    @Test
    @DisplayName("konfiguracja: limity i okno musza byc dodatnie")
    void invalidConfigFailsFast() {
        assertThatThrownBy(() -> new TenantLookupRateLimiter(redis, meters, 0, 10, 900)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TenantLookupRateLimiter(redis, meters, 200, 0, 900)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new TenantLookupRateLimiter(redis, meters, 200, 10, 0)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("IPv6: adresy z jednego /64 dziela licznik, inne /64 nie; IPv4 bez zmian; IPv4-mapped jak IPv4")
    void ipv6IsKeyedByPrefix64() {
        TenantLookupRateLimiter strict = new TenantLookupRateLimiter(redis, meters, 2, 100, 900);
        String u = UUID.randomUUID().toString().replace("-", "");
        String prefix = "2001:db8:" + u.substring(0, 4) + ":" + u.substring(4, 8);
        strict.checkAndIncrement(prefix + "::1", email());
        strict.checkAndIncrement(prefix + ":aaaa:bbbb:cccc:dddd", email());
        assertThatThrownBy(() -> strict.checkAndIncrement(prefix + ":1:2:3:4", email()))
                .isInstanceOf(RateLimitExceededException.class);
        assertThatCode(() -> strict.checkAndIncrement("2001:db8:ffff:ffff::1", email())).doesNotThrowAnyException();

        assertThat(TenantLookupRateLimiter.ipKey("203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(TenantLookupRateLimiter.ipKey("::ffff:203.0.113.7")).isEqualTo("203.0.113.7");
        assertThat(TenantLookupRateLimiter.ipKey("2001:db8:1:2:3:4:5:6")).isEqualTo("2001:0db8:0001:0002::/64");
        assertThat(TenantLookupRateLimiter.ipKey("not an address")).isEqualTo("not an address");
        assertThat(TenantLookupRateLimiter.ipKey("example.com")).isEqualTo("example.com");
        // non-literals never reach getByName (no DNS): raw key
        assertThat(TenantLookupRateLimiter.ipKey("...")).isEqualTo("...");
        assertThat(TenantLookupRateLimiter.ipKey("1.2.3")).isEqualTo("1.2.3");
        assertThat(TenantLookupRateLimiter.ipKey("999.1.1.1")).isEqualTo("999.1.1.1");
        // scoped IPv6 collapses like the unscoped one
        assertThat(TenantLookupRateLimiter.ipKey("fe80::1%eth0")).isEqualTo("fe80:0000:0000:0000::/64");
        assertThat(TenantLookupRateLimiter.ipKey("fe80::2%1")).isEqualTo("fe80:0000:0000:0000::/64");
        // zero-compressed prefixes
        assertThat(TenantLookupRateLimiter.ipKey("2001:db8::1")).isEqualTo(TenantLookupRateLimiter.ipKey("2001:db8::2"));
        assertThat(TenantLookupRateLimiter.ipKey("2001:db8:0:1::1"))
                .isNotEqualTo(TenantLookupRateLimiter.ipKey("2001:db8::1"));
    }

    @Test
    @DisplayName("null wynik skryptu: zadanie przechodzi, licznik metryki rosnie")
    @SuppressWarnings("unchecked")
    void nullScriptResultIsCounted() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        TenantLookupRateLimiter l = new TenantLookupRateLimiter(broken, meters, 200, 10, 900);

        assertThatCode(() -> l.checkAndIncrement(ip(), email())).doesNotThrowAnyException();

        assertThat(meters.counter(TenantLookupRateLimiter.METER_SCRIPT_NULL).count()).isEqualTo(1.0);
    }
}
