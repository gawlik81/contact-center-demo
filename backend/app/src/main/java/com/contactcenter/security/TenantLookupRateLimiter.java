package com.contactcenter.security;

import com.contactcenter.domain.exception.RateLimitExceededException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;

/**
 * Request limiter of the public {@code POST /api/public/tenants-by-email} (BE-414): it makes mass checking of which
 * e-mails have accounts (and which organizations enabled the mobile app) expensive. Two counters in one fixed window
 * (default 15 min), same Redis pattern as {@link LoginRateLimiter}:
 *
 * <ol>
 *   <li><strong>per client IP</strong> - default 200: normal use is one call per login, but many agents of one call
 *       center sit behind one NAT and log in at the start of a shift;</li>
 *   <li><strong>per normalized e-mail</strong> - default 10, counted across all addresses; the e-mail (trimmed,
 *       lower-cased, SHA-256) appears in Redis keys only as the hash and is never logged in clear.</li>
 * </ol>
 *
 * <p>EVERY request is counted, before the account lookup, whether or not the e-mail exists - the refusal depends on
 * traffic only, never on the account. Both counters are touched in ONE atomic Lua call (INCR + EXPIRE; a counter that
 * lost its TTL is healed). The IP counter is hit first: a request refused by it does not touch the e-mail counter, so
 * one address cannot burn the per-e-mail budget of a victim beyond its own per-IP budget. Keys share the hash tag
 * {@code {tenant-lookup}} (one Redis Cluster slot): {@code rate:tenant-lookup:{tenant-lookup}:ip:<ip>} and
 * {@code rate:tenant-lookup:{tenant-lookup}:email:<sha256>}.
 *
 * <p>Redis down = the call fails (no silent bypass), exactly like {@link LoginRateLimiter}; only a {@code null} script
 * result (never on a working connection) lets the request through. A refusal is a {@link RateLimitExceededException}
 * (HTTP 429, {@code Retry-After} = real remaining seconds of the exceeded counter); the message is the same for both
 * counters.
 */
@Slf4j
@Component
public class TenantLookupRateLimiter {

    /** Counter of the "script returned null" branch (never on a working connection; the request is let through). */
    public static final String METER_SCRIPT_NULL = "security.tenant-lookup.script-null";

    static final int DEFAULT_MAX_REQUESTS_PER_IP = 200;
    static final int DEFAULT_MAX_REQUESTS_PER_EMAIL = 10;
    static final long DEFAULT_WINDOW_SECONDS = 900L; // 15 min
    private static final String KEY_PREFIX = "rate:tenant-lookup:{tenant-lookup}:";
    private static final String IP_KEY_PREFIX = KEY_PREFIX + "ip:";
    private static final String EMAIL_KEY_PREFIX = KEY_PREFIX + "email:";

    /**
     * KEYS[1] = IP counter, KEYS[2] = e-mail counter; ARGV[1] = window, ARGV[2] = IP limit, ARGV[3] = e-mail limit.
     * Returns {ipCount, emailCount, exceeded, retryAfter}: {@code exceeded} is 0 (none), 1 (IP) or 2 (e-mail);
     * {@code retryAfter} is the remaining TTL of the exceeded counter. The e-mail counter is not touched when the IP
     * counter is already over its limit (emailCount is then 0).
     */
    private static final DefaultRedisScript<List> COUNT_SCRIPT = new DefaultRedisScript<>("""
            local function hit(key)
              local c = redis.call('INCR', key)
              if c == 1 or redis.call('TTL', key) < 0 then
                redis.call('EXPIRE', key, tonumber(ARGV[1]))
              end
              return c
            end
            local ip = hit(KEYS[1])
            if ip > tonumber(ARGV[2]) then
              return {ip, 0, 1, redis.call('TTL', KEYS[1])}
            end
            local e = hit(KEYS[2])
            if e > tonumber(ARGV[3]) then
              return {ip, e, 2, redis.call('TTL', KEYS[2])}
            end
            return {ip, e, 0, 0}
            """, List.class);

    private final StringRedisTemplate redisTemplate;
    private final MeterRegistry meters;
    private final int maxRequestsPerIp;
    private final int maxRequestsPerEmail;
    private final long windowSeconds;

    @Autowired
    public TenantLookupRateLimiter(
            StringRedisTemplate redisTemplate,
            MeterRegistry meters,
            @Value("${auth.tenant-lookup-rate-limit.max-requests-per-ip:" + DEFAULT_MAX_REQUESTS_PER_IP + "}")
            int maxRequestsPerIp,
            @Value("${auth.tenant-lookup-rate-limit.max-requests-per-email:" + DEFAULT_MAX_REQUESTS_PER_EMAIL + "}")
            int maxRequestsPerEmail,
            @Value("${auth.tenant-lookup-rate-limit.window-seconds:" + DEFAULT_WINDOW_SECONDS + "}")
            long windowSeconds) {
        if (maxRequestsPerIp < 1 || maxRequestsPerEmail < 1 || windowSeconds < 1) {
            throw new IllegalStateException("auth.tenant-lookup-rate-limit: limits and the window must be positive");
        }
        this.redisTemplate = Objects.requireNonNull(redisTemplate);
        this.meters = Objects.requireNonNull(meters);
        this.maxRequestsPerIp = maxRequestsPerIp;
        this.maxRequestsPerEmail = maxRequestsPerEmail;
        this.windowSeconds = windowSeconds;
    }

    /**
     * Counts one lookup request and refuses it when a limit is exceeded. Call it BEFORE the account lookup.
     *
     * @param ip    client address (the real one behind the trusted proxy, see {@code server.forward-headers-strategy})
     * @param email e-mail from the request; trimmed, lower-cased and hashed here
     * @throws RateLimitExceededException when the per-IP or the per-e-mail limit is exceeded
     */
    @SuppressWarnings("unchecked")
    public void checkAndIncrement(String ip, String email) {
        String hash = LoginRateLimiter.hash(email);
        List<Long> result = redisTemplate.execute(COUNT_SCRIPT,
                List.of(IP_KEY_PREFIX + ipKey(ip), EMAIL_KEY_PREFIX + hash),
                String.valueOf(windowSeconds), String.valueOf(maxRequestsPerIp), String.valueOf(maxRequestsPerEmail));
        if (result == null || result.size() < 4) {
            // never on a working connection; same leniency as the login limiter
            meters.counter(METER_SCRIPT_NULL).increment();
            log.error("[RateLimit] Null result of the tenant lookup counter script for IP: {}", ip);
            return;
        }
        long exceeded = result.get(2);
        if (exceeded == 0L) {
            log.debug("[RateLimit] Tenant lookup: ip={}, ip {}/{}, email {}/{}", ip, result.get(0), maxRequestsPerIp,
                    result.get(1), maxRequestsPerEmail);
            return;
        }
        long retryAfter = Math.max(1L, result.get(3));
        if (exceeded == 1L) {
            log.warn("[RateLimit] Tenant lookup limit per IP exceeded: ip={} ({} requests)", ip, result.get(0));
        } else {
            // the hash prefix identifies the counter in the logs without exposing the e-mail
            log.warn("[RateLimit] Tenant lookup limit per e-mail exceeded: email={} ({} requests, last ip={})",
                    hash.substring(0, 12), result.get(1), ip);
        }
        throw new RateLimitExceededException(
                "Zbyt wiele zapytań. Spróbuj ponownie za " + Math.max(1L, (retryAfter + 59) / 60) + " min.",
                retryAfter);
    }

    private static final java.util.regex.Pattern IPV4_LITERAL =
            java.util.regex.Pattern.compile("(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)");

    /**
     * Counter key of a client address: IPv4 as is, IPv4-mapped IPv6 as IPv4, other IPv6 collapsed to its /64 prefix (a
     * client typically owns a whole /64, so rotating addresses inside it must not bypass the per-IP limit). A
     * {@code %scope} suffix of an IPv6 literal is ignored. {@code InetAddress.getByName} is called ONLY for strict
     * literals (a dotted-quad IPv4, or a string containing ':' which the JDK parses as an IPv6 literal and never
     * resolves); everything else is used as is, so no DNS lookup can happen.
     */
    static String ipKey(String ip) {
        if (ip == null) {
            return "null";
        }
        String literal = ip;
        if (ip.contains(":")) {
            int scope = ip.indexOf('%');
            if (scope >= 0) {
                literal = ip.substring(0, scope);
            }
        } else if (!IPV4_LITERAL.matcher(ip).matches()) {
            return ip;
        }
        try {
            InetAddress address = InetAddress.getByName(literal);
            if (address instanceof Inet4Address) { // includes IPv4-mapped IPv6 (the JDK converts them)
                return address.getHostAddress();
            }
            byte[] b = ((Inet6Address) address).getAddress();
            return String.format("%02x%02x:%02x%02x:%02x%02x:%02x%02x::/64", b[0], b[1], b[2], b[3], b[4], b[5], b[6],
                    b[7]);
        } catch (UnknownHostException | ClassCastException e) {
            return ip;
        }
    }
}
