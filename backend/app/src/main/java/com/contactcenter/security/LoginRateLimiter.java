package com.contactcenter.security;

import com.contactcenter.domain.exception.RateLimitExceededException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Login attempt limiter (BE-354): three counters in one window (default 15 min).
 *
 * <ol>
 *   <li><strong>per (IP, account)</strong> - default 5 attempts: brute force of ONE account from one address is
 *       stopped after five tries;</li>
 *   <li><strong>per account, any IP</strong> - default 100 attempts: a botnet with a new address per guess gets 5
 *       guesses per address, this counter caps the total. Trade-off: someone who knows an e-mail can lock that account
 *       out of logging in for the window (a lockout, not a bypass; counted in the logs);</li>
 *   <li><strong>per IP</strong> - default 50 attempts: a ceiling for the whole address. Many agents behind one
 *       carrier NAT (CGNAT) or office NAT share an IP; with a plain "5 per IP" they locked each other out.</li>
 * </ol>
 *
 * <p>An attempt refused by an account counter is NOT added to the per-IP counter, so one attacker hammering one account
 * cannot burn the ceiling of the whole address; an attempt refused by the (IP, account) counter is not added to the
 * account-wide counter either, so a single address cannot lock an account out for everybody (it can add at most
 * the (IP, account) limit per window to it). A SUCCESSFUL login clears the (IP, account) counter and decrements the
 * per-IP counter by one (never below 0): the ceiling then effectively measures failures, so an office with 50+ agents
 * logging in at the start of a shift is not locked out, while password spraying with one valid account only offsets its
 * own guesses 1:1. The per-account counter is not touched by a success (it bounds guesses).
 *
 * <p>All counters of one call are touched in ONE atomic Lua call (INCR + EXPIRE, a counter that lost its TTL is healed
 * in the same call). All keys carry the same Redis hash tag ({@code {login}}) so the script is valid on a Redis
 * Cluster (one slot; the keys are tiny and short-lived). Keys: {@code rate:login:{login}:ip:{ip}},
 * {@code rate:login:{login}:acct-ip:{ip}:{sha256(account)}}, {@code rate:login:{login}:acct:{sha256(account)}}; the
 * account (an e-mail) is trimmed, lower-cased and hashed, so it never appears in Redis or in logs in clear text.
 * The caller passes the account with a CANONICAL tenant id ({@code UUID.toString()}), otherwise one tenant would have
 * many spellings and many counters. Redis down = the call fails (no silent bypass); only a {@code null} script result
 * (never on a working connection) lets the attempt through, as before.
 * The response contract of a refused login is unchanged ({@link RateLimitExceededException}, HTTP 429).
 */
@Slf4j
@Component
public class LoginRateLimiter {

    static final int DEFAULT_MAX_ATTEMPTS_PER_ACCOUNT_AND_IP = 5;
    static final int DEFAULT_MAX_ATTEMPTS_PER_ACCOUNT = 100;
    static final int DEFAULT_MAX_ATTEMPTS_PER_IP = 50;
    static final long DEFAULT_WINDOW_SECONDS = 900L; // 15 min
    private static final String KEY_PREFIX = "rate:login:{login}:";
    private static final String IP_KEY_PREFIX = KEY_PREFIX + "ip:";
    private static final String ACCOUNT_IP_KEY_PREFIX = KEY_PREFIX + "acct-ip:";
    private static final String ACCOUNT_KEY_PREFIX = KEY_PREFIX + "acct:";

    /**
     * KEYS[1] = (IP, account) counter, KEYS[2] = IP counter, KEYS[3] = account counter;
     * ARGV[1] = window, ARGV[2] = (IP, account) limit, ARGV[3] = account limit.
     * Returns {accountCount, accountIpCount, ipCount}. Order matters (review N2): the (IP, account) counter is hit
     * first and the call returns when it is over its limit, so ONE address can never push the account-wide counter
     * above its (IP, account) limit (otherwise a single IP could lock any known e-mail out for everybody). Then the
     * account-wide counter; the IP counter is hit only when both are within their limits.
     */
    private static final DefaultRedisScript<List> COUNT_SCRIPT = new DefaultRedisScript<>("""
            local function hit(key)
              local c = redis.call('INCR', key)
              if c == 1 or redis.call('TTL', key) < 0 then
                redis.call('EXPIRE', key, tonumber(ARGV[1]))
              end
              return c
            end
            local ip = tonumber(redis.call('GET', KEYS[2]) or '0')
            local a = hit(KEYS[1])
            if a > tonumber(ARGV[2]) then
              return {0, a, ip}
            end
            local g = hit(KEYS[3])
            if g > tonumber(ARGV[3]) then
              return {g, a, ip}
            end
            return {g, a, hit(KEYS[2])}
            """, List.class);

    /** KEYS[1] = (IP, account) counter (deleted), KEYS[2] = IP counter (decremented, never below 0). */
    private static final DefaultRedisScript<Long> SUCCESS_SCRIPT = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            local c = tonumber(redis.call('GET', KEYS[2]) or '0')
            if c > 0 then
              return redis.call('DECR', KEYS[2])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final int maxAttemptsPerAccountAndIp;
    private final int maxAttemptsPerAccount;
    private final int maxAttemptsPerIp;
    private final long windowSeconds;

    @Autowired
    public LoginRateLimiter(
            StringRedisTemplate redisTemplate,
            @Value("${auth.login-rate-limit.max-attempts-per-account-and-ip:"
                    + DEFAULT_MAX_ATTEMPTS_PER_ACCOUNT_AND_IP + "}") int maxAttemptsPerAccountAndIp,
            @Value("${auth.login-rate-limit.max-attempts-per-account:" + DEFAULT_MAX_ATTEMPTS_PER_ACCOUNT + "}")
            int maxAttemptsPerAccount,
            @Value("${auth.login-rate-limit.max-attempts-per-ip:" + DEFAULT_MAX_ATTEMPTS_PER_IP + "}")
            int maxAttemptsPerIp,
            @Value("${auth.login-rate-limit.window-seconds:" + DEFAULT_WINDOW_SECONDS + "}") long windowSeconds) {
        if (maxAttemptsPerAccountAndIp < 1 || maxAttemptsPerAccount < 1 || maxAttemptsPerIp < 1 || windowSeconds < 1) {
            throw new IllegalStateException("auth.login-rate-limit: limits and the window must be positive");
        }
        this.redisTemplate = Objects.requireNonNull(redisTemplate);
        this.maxAttemptsPerAccountAndIp = maxAttemptsPerAccountAndIp;
        this.maxAttemptsPerAccount = maxAttemptsPerAccount;
        this.maxAttemptsPerIp = maxAttemptsPerIp;
        this.windowSeconds = windowSeconds;
    }

    /**
     * Counts one login attempt and refuses it when a limit is exceeded.
     *
     * @param ip      client address (the real one behind the proxy, see {@code server.forward-headers-strategy})
     * @param account account identifier (CANONICAL tenant scope + e-mail); trimmed, lower-cased and hashed here
     * @throws RateLimitExceededException when the (IP, account), the account or the IP limit is exceeded
     */
    @SuppressWarnings("unchecked")
    public void checkAndIncrement(String ip, String account) {
        String hash = hash(account);
        List<Long> result = redisTemplate.execute(COUNT_SCRIPT,
                List.of(ACCOUNT_IP_KEY_PREFIX + ip + ":" + hash, IP_KEY_PREFIX + ip, ACCOUNT_KEY_PREFIX + hash),
                String.valueOf(windowSeconds), String.valueOf(maxAttemptsPerAccountAndIp),
                String.valueOf(maxAttemptsPerAccount));
        if (result == null || result.size() < 3) {
            // never on a working connection; the previous implementation was lenient here as well
            log.error("[RateLimit] Null result of the login counter script for IP: {}", ip);
            return;
        }
        long accountCount = result.get(0);
        long accountIpCount = result.get(1);
        long ipCount = result.get(2);

        if (accountCount > maxAttemptsPerAccount) {
            log.warn("[RateLimit] Login limit per account exceeded: account={} ({} attempts, last ip={})",
                    hash.substring(0, 12), accountCount, ip);
            throw refused();
        }
        if (accountIpCount > maxAttemptsPerAccountAndIp) {
            log.warn("[RateLimit] Login limit per (IP, account) exceeded: ip={} account={} ({} attempts)", ip,
                    hash.substring(0, 12), accountIpCount);
            throw refused();
        }
        if (ipCount > maxAttemptsPerIp) {
            log.warn("[RateLimit] Login limit per IP exceeded: ip={} ({} attempts)", ip, ipCount);
            throw refused();
        }
        log.debug("[RateLimit] Login attempt: ip={}, (ip,account) {}/{}, account {}/{}, ip {}/{}", ip, accountIpCount,
                maxAttemptsPerAccountAndIp, accountCount, maxAttemptsPerAccount, ipCount, maxAttemptsPerIp);
    }

    private static RateLimitExceededException refused() {
        return new RateLimitExceededException("Zbyt wiele prób logowania. Spróbuj ponownie za 15 minut.");
    }

    /**
     * After a SUCCESSFUL login: clears the (IP, account) counter and takes one off the per-IP counter (never below 0),
     * so the per-IP ceiling measures failed attempts. The per-account counter stays on purpose.
     */
    public void onSuccess(String ip, String account) {
        Long remaining = redisTemplate.execute(SUCCESS_SCRIPT,
                List.of(ACCOUNT_IP_KEY_PREFIX + ip + ":" + hash(account), IP_KEY_PREFIX + ip));
        log.debug("[RateLimit] Successful login for ip={}: (ip,account) counter cleared, ip counter now {}", ip,
                remaining);
    }

    /** SHA-256 (hex) of the trimmed, lower-cased account: no e-mail in Redis keys or logs. */
    static String hash(String account) {
        String normalized = account == null ? "" : account.trim().toLowerCase(Locale.ROOT);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
