package com.contactcenter.security;

import com.contactcenter.domain.exception.RateLimitExceededException;
import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * BE-354: {@link LoginRateLimiter} on a REAL Redis (INCR/EXPIRE/Lua semantics are the point). Every test uses a random
 * IP / account (the container is shared between test classes).
 */
@DisplayName("LoginRateLimiter (BE-354): per (IP, konto), per konto i per IP")
class LoginRateLimiterTest {

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final LoginRateLimiter limiter = new LoginRateLimiter(redis, 5, 100, 50, 900);

    private static String ip() {
        return "10." + UUID.randomUUID();
    }

    private static String account() {
        return UUID.randomUUID() + ":" + UUID.randomUUID() + "@example.com";
    }

    private void attempts(LoginRateLimiter l, String ip, String account, int n) {
        for (int i = 0; i < n; i++) {
            l.checkAndIncrement(ip, account);
        }
    }

    private String ipCounter(String ip) {
        return redis.opsForValue().get("rate:login:{login}:ip:" + ip);
    }

    @Test
    @DisplayName("brute force jednego konta: piec prob przechodzi, szosta rzuca RateLimitExceededException (429)")
    void bruteForceOfOneAccountIsBlockedAfterFive() {
        String ip = ip();
        String account = account();

        assertThatCode(() -> attempts(limiter, ip, account, 5)).doesNotThrowAnyException();

        assertThatThrownBy(() -> limiter.checkAndIncrement(ip, account))
                .isInstanceOf(RateLimitExceededException.class)
                .hasMessageContaining("Zbyt wiele prób logowania");
    }

    @Test
    @DisplayName("inne konta za tym samym IP (CGNAT) loguja sie mimo zablokowanego konta")
    void otherAccountsBehindTheSameIpAreUnaffected() {
        String ip = ip();
        String blocked = account();
        attempts(limiter, ip, blocked, 5);
        assertThatThrownBy(() -> limiter.checkAndIncrement(ip, blocked)).isInstanceOf(RateLimitExceededException.class);

        assertThatCode(() -> {
            for (int i = 0; i < 20; i++) {
                limiter.checkAndIncrement(ip, account());
            }
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("zablokowane proby jednego konta NIE wypalaja sufitu per IP")
    void refusedAttemptsOfOneAccountDoNotBurnTheIpCeiling() {
        String ip = ip();
        String account = account();
        attempts(limiter, ip, account, 5);
        for (int i = 0; i < 90; i++) {
            assertThatThrownBy(() -> limiter.checkAndIncrement(ip, account))
                    .isInstanceOf(RateLimitExceededException.class);
        }

        assertThat(ipCounter(ip)).isEqualTo("5");
        assertThatCode(() -> limiter.checkAndIncrement(ip, account())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("N2: jeden IP nie podniesie licznika konta ponad limit (IP, konto): nie zablokuje konta dla innych adresów")
    void oneIpCannotLockAnAccountForEveryone() {
        String ip = ip();
        String account = account();
        attempts(limiter, ip, account, 5);
        for (int i = 0; i < 300; i++) {
            assertThatThrownBy(() -> limiter.checkAndIncrement(ip, account))
                    .isInstanceOf(RateLimitExceededException.class);
        }

        assertThat(redis.opsForValue().get("rate:login:{login}:acct:" + LoginRateLimiter.hash(account)))
                .as("account-wide counter stays at the (IP, account) limit").isEqualTo("5");
        assertThatCode(() -> limiter.checkAndIncrement(ip(), account)).as("another address still logs in")
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("sufit globalny per IP: 50 prob roznych kont przechodzi, 51. rzuca wyjatek")
    void perIpCeilingBlocksTheWholeAddress() {
        String ip = ip();

        assertThatCode(() -> {
            for (int i = 0; i < 50; i++) {
                limiter.checkAndIncrement(ip, account());
            }
        }).doesNotThrowAnyException();

        assertThatThrownBy(() -> limiter.checkAndIncrement(ip, account()))
                .isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    @DisplayName("limit per konto niezaleznie od IP: botnet z nowym adresem na kazda probe blokuje sie po 100")
    void perAccountLimitIsIndependentOfTheIp() {
        String account = account();

        assertThatCode(() -> {
            for (int i = 0; i < 100; i++) {
                limiter.checkAndIncrement(ip(), account);
            }
        }).as("100 attempts, each from a fresh address").doesNotThrowAnyException();

        assertThatThrownBy(() -> limiter.checkAndIncrement(ip(), account))
                .isInstanceOf(RateLimitExceededException.class);
        assertThatCode(() -> limiter.checkAndIncrement(ip(), account())).as("other accounts are fine")
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("proba odrzucona limitem konta nie zwieksza licznika IP ani licznika (IP, konto)")
    void accountRefusedAttemptDoesNotCountElsewhere() {
        LoginRateLimiter small = new LoginRateLimiter(redis, 5, 3, 50, 900);
        String account = account();
        attempts(small, ip(), account, 3);
        String ip = ip();

        assertThatThrownBy(() -> small.checkAndIncrement(ip, account)).isInstanceOf(RateLimitExceededException.class);

        assertThat(ipCounter(ip)).isNull();
    }

    @Test
    @DisplayName("limity sa konfigurowalne, niedodatnie sa odrzucane")
    void limitsAreConfigurable() {
        LoginRateLimiter strict = new LoginRateLimiter(redis, 2, 100, 3, 900);
        String ip = ip();

        attempts(strict, ip, account(), 1);
        attempts(strict, ip, account(), 1);
        attempts(strict, ip, account(), 1);

        assertThatThrownBy(() -> strict.checkAndIncrement(ip, account()))
                .isInstanceOf(RateLimitExceededException.class);
        assertThatThrownBy(() -> new LoginRateLimiter(redis, 0, 100, 3, 900)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new LoginRateLimiter(redis, 5, 0, 3, 900)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ten sam e-mail w innej wielkosci liter i ze spacjami to to samo konto; inny IP ma wlasny licznik")
    void accountIsNormalizedAndCountedPerIp() {
        String ip = ip();
        String email = UUID.randomUUID() + "@Example.com";
        attempts(limiter, ip, "T:" + email, 3);
        attempts(limiter, ip, "  t:" + email.toLowerCase() + " ", 2);

        assertThatThrownBy(() -> limiter.checkAndIncrement(ip, "T:" + email))
                .isInstanceOf(RateLimitExceededException.class);
        assertThatCode(() -> limiter.checkAndIncrement(ip(), "T:" + email)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("udane logowanie zeruje licznik (IP, konto) i odejmuje JEDNA probe od licznika IP")
    void successClearsAccountCounterAndDecrementsTheIpCounter() {
        String ip = ip();
        String account = account();
        attempts(limiter, ip, account, 5);
        attempts(limiter, ip, account(), 2);
        assertThat(ipCounter(ip)).isEqualTo("7");

        limiter.onSuccess(ip, account);

        assertThat(ipCounter(ip)).isEqualTo("6");
        assertThatCode(() -> limiter.checkAndIncrement(ip, account)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("biuro za jednym NAT: ponad 50 udanych logowan w oknie nie blokuje (sufit liczy porazki)")
    void successfulLoginsDoNotExhaustTheIpCeiling() {
        String ip = ip();

        assertThatCode(() -> {
            for (int i = 0; i < 120; i++) {
                String account = account();
                limiter.checkAndIncrement(ip, account);
                limiter.onSuccess(ip, account);
            }
        }).doesNotThrowAnyException();

        assertThat(ipCounter(ip)).isEqualTo("0");
    }

    @Test
    @DisplayName("licznik IP nie schodzi ponizej zera, a sukces bez wczesniejszych prob nie tworzy kluczy ujemnych")
    void ipCounterNeverGoesBelowZero() {
        String ip = ip();

        limiter.onSuccess(ip, account());
        limiter.onSuccess(ip, account());

        assertThat(ipCounter(ip)).isNull();
        limiter.checkAndIncrement(ip, account());
        assertThat(ipCounter(ip)).isEqualTo("1");
    }

    @Test
    @DisplayName("spryskiwanie jednym waznym kontem nie resetuje sufitu: sukces odejmuje tylko 1 na 1")
    void sprayingWithOneValidAccountStillHitsTheCeiling() {
        String ip = ip();
        String valid = account();

        assertThatThrownBy(() -> {
            for (int i = 0; i < 200; i++) {
                limiter.checkAndIncrement(ip, account());   // a guess at another account
                limiter.checkAndIncrement(ip, valid);       // a successful login of the attacker's own account
                limiter.onSuccess(ip, valid);
            }
        }).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    @DisplayName("klucze maja wspolny hash tag i TTL okna, a e-mail nie wystepuje w kluczach Redis (tylko SHA-256)")
    void keysShareHashTagHaveWindowTtlAndNoClearTextEmail() {
        String ip = ip();
        String email = "secret." + UUID.randomUUID() + "@example.com";

        limiter.checkAndIncrement(ip, "tenant:" + email);

        Set<String> keys = redis.keys("rate:login:{login}:*" + ip + "*");
        assertThat(keys).hasSize(2).noneMatch(k -> k.contains("secret.") || k.contains("@"));
        String hash = LoginRateLimiter.hash("tenant:" + email);
        Set<String> accountKey = redis.keys("rate:login:{login}:acct:" + hash);
        assertThat(accountKey).hasSize(1);
        assertThat(keys).allMatch(k -> k.startsWith("rate:login:{login}:"));
        assertThat(redis.getExpire("rate:login:{login}:ip:" + ip)).isBetween(800L, 900L);
        assertThat(redis.getExpire(accountKey.iterator().next())).isBetween(800L, 900L);
        assertThat(LoginRateLimiter.hash(" TENANT:" + email.toUpperCase() + " ")).isEqualTo(hash).hasSize(64);
    }

    @Test
    @DisplayName("po uplywie okna liczniki wygasaja i konto moze znowu probowac (bez sleep: polling TTL)")
    void windowExpiryResetsTheCounters() {
        LoginRateLimiter shortWindow = new LoginRateLimiter(redis, 2, 100, 50, 1);
        String ip = ip();
        String account = account();
        attempts(shortWindow, ip, account, 2);
        assertThatThrownBy(() -> shortWindow.checkAndIncrement(ip, account))
                .isInstanceOf(RateLimitExceededException.class);

        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> assertThatCode(() -> shortWindow.checkAndIncrement(ip, account))
                        .doesNotThrowAnyException());
    }
}
