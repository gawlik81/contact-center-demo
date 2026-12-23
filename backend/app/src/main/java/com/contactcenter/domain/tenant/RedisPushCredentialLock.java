package com.contactcenter.domain.tenant;

import com.contactcenter.infrastructure.config.MobilePushProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis {@code SET NX PX} lock. The key holds a SHA-256 of the Account SID (never a credential: only the SID of the
 * target account decides what is exclusive) under {@code push-credential:fcm:lock:}; the value is a random owner token.
 * The TTL is a safety net for a crashed instance only; it exceeds the Twilio call timeouts of one provisioning.
 */
@Slf4j
@Component
class RedisPushCredentialLock implements PushCredentialLock {

    static final String KEY_PREFIX = "push-credential:fcm:lock:";

    private static final DefaultRedisScript<Long> UNLOCK = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Duration ttl;

    RedisPushCredentialLock(StringRedisTemplate redis, MobilePushProperties properties) {
        this.redis = redis;
        this.ttl = Duration.ofSeconds(Math.max(5, properties.getLockSeconds()));
    }

    @Override
    public Optional<String> tryAcquire(String accountSid) {
        String token = UUID.randomUUID().toString();
        boolean acquired = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(accountSid), token, ttl));
        return acquired ? Optional.of(token) : Optional.empty();
    }

    @Override
    public void release(String accountSid, String token) {
        try {
            redis.execute(UNLOCK, List.of(key(accountSid)), token);
        } catch (RuntimeException e) {
            // The TTL frees it; releasing must never fail the provisioning that already finished.
            log.warn("[PushCredential] Nie zwolniono blokady w Redis (wygasnie po TTL): error={}",
                    e.getClass().getSimpleName());
        }
    }

    static String key(String accountSid) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(accountSid.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
