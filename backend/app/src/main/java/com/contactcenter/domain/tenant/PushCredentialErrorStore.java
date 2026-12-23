package com.contactcenter.domain.tenant;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Remembers the last failed provisioning attempt per tenant (BE-351) so the status can say ERROR without a migration.
 * Holds a stable error code and a time only (never a message from Twilio, never a secret). Redis trouble never fails
 * the caller: a lost entry just means the status shows MISSING instead of ERROR.
 */
@Slf4j
@Component
class PushCredentialErrorStore {

    record LastError(String code, Instant at) {
    }

    private static final String KEY_PREFIX = "cc:push-credential:fcm:last-error:";
    private static final Duration TTL = Duration.ofDays(30);

    private final StringRedisTemplate redis;

    PushCredentialErrorStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    void record(UUID tenantId, String code) {
        try {
            redis.opsForValue().set(key(tenantId), code + "|" + Instant.now().toEpochMilli(), TTL);
        } catch (RuntimeException e) {
            log.warn("[PushCredential] Nie zapisano bledu provisioningu w Redis: tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
        }
    }

    void clear(UUID tenantId) {
        try {
            redis.delete(key(tenantId));
        } catch (RuntimeException e) {
            log.warn("[PushCredential] Nie wyczyszczono bledu provisioningu w Redis: tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
        }
    }

    Optional<LastError> find(UUID tenantId) {
        try {
            String raw = redis.opsForValue().get(key(tenantId));
            if (raw == null) {
                return Optional.empty();
            }
            int sep = raw.lastIndexOf('|');
            return Optional.of(new LastError(raw.substring(0, sep),
                    Instant.ofEpochMilli(Long.parseLong(raw.substring(sep + 1)))));
        } catch (RuntimeException e) {
            log.warn("[PushCredential] Nie odczytano bledu provisioningu z Redis: tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static String key(UUID tenantId) {
        return KEY_PREFIX + tenantId;
    }
}
