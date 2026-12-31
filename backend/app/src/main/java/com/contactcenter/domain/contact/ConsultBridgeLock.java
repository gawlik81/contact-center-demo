package com.contactcenter.domain.contact;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * BE-466: Redis state of the attended transfer bridge shared by all instances - a lock against concurrent
 * requests on a consultation leg and a note that the outcome is already recorded in the database.
 *
 * <p>The lock has no assumed maximum duration: the holder renews it until it closes the lease, so it outlives any
 * number of slow Twilio or database calls. The TTL only frees the lock of a dead instance.
 */
@Slf4j
@Component
class ConsultBridgeLock {

    private static final Duration LOCK_TTL = Duration.ofSeconds(60);
    private static final Duration RECORDED_TTL = Duration.ofHours(24);

    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);
    private static final RedisScript<Long> RENEW = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) "
                    + "else return 0 end",
            Long.class);

    /** Held lock; {@link #close()} stops the renewal and releases it, and never throws. */
    interface Lease extends AutoCloseable {
        @Override
        void close();
    }

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final ScheduledExecutorService renewals = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "consult-bridge-lock-renewal");
        thread.setDaemon(true);
        return thread;
    });

    @Autowired
    ConsultBridgeLock(StringRedisTemplate redis) {
        this(redis, LOCK_TTL);
    }

    ConsultBridgeLock(StringRedisTemplate redis, Duration ttl) {
        this.redis = redis;
        this.ttl = ttl;
    }

    /** @return the lease, or empty when another request holds the lock */
    Optional<Lease> tryAcquire(UUID tenantId, String consultationCallId) {
        String key = lockKey(tenantId, consultationCallId);
        String token = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl))) {
            return Optional.empty();
        }
        long period = Math.max(1, ttl.toMillis() / 4);
        ScheduledFuture<?> renewal = renewals.scheduleAtFixedRate(
                () -> renew(key, token), period, period, TimeUnit.MILLISECONDS);
        return Optional.of(() -> {
            renewal.cancel(false);
            release(key, token);
        });
    }

    private void renew(String key, String token) {
        try {
            redis.execute(RENEW, List.of(key), token, String.valueOf(ttl.toMillis()));
        } catch (RuntimeException e) {
            log.warn("[ConsultBridgeLock] Renewal failed: key={}, error={}", key, e.getMessage());
        }
    }

    /** A Redis error here must not turn a finished bridge into a failed request: the TTL frees the lock. */
    private void release(String key, String token) {
        try {
            redis.execute(RELEASE, List.of(key), token);
        } catch (RuntimeException e) {
            log.warn("[ConsultBridgeLock] Release failed: key={}, error={}", key, e.getMessage());
        }
    }

    boolean isRecorded(UUID tenantId, UUID newContactId) {
        return Boolean.TRUE.equals(redis.hasKey(recordedKey(tenantId, newContactId)));
    }

    void markRecorded(UUID tenantId, UUID newContactId) {
        redis.opsForValue().set(recordedKey(tenantId, newContactId), "1", RECORDED_TTL);
    }

    @PreDestroy
    void shutdown() {
        renewals.shutdownNow();
    }

    private static String lockKey(UUID tenantId, String consultationCallId) {
        return "consult-bridge-lock:" + tenantId + ":" + consultationCallId;
    }

    private static String recordedKey(UUID tenantId, UUID newContactId) {
        return "consult-bridge-recorded:" + tenantId + ":" + newContactId;
    }
}
