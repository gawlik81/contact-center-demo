package com.contactcenter.domain.voicebot;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Redis implementation of {@link VoicebotSlotService}. Not behind the platform kill switch: calls in progress release
 * their slots after the switch was turned off.
 *
 * <p>Two sorted sets, member = {@code callSid} or, for a numbered bot session of the call (BE-339), {@code callSid#N}, score = expiry in epoch millis (now + {@code slot-ttl}):
 * {@code voicebot:{slots}:tenant:<tenantId>} and {@code voicebot:{slots}:all}. The shared hash tag {@code {slots}} puts
 * both keys of a script in one hash slot should Redis ever run as a cluster (today it is standalone). No personal data
 * in the keys. The expiry is judged by the application clock (passed to the script), so that all instances agree with
 * the score they wrote and tests can control time; the keys also get a Redis TTL so that an idle set disappears.
 *
 * <p>The acquire script is atomic: it drops expired members, lets an already held {@code callSid} through (a repeated
 * {@code /voice} must not take a second slot, and a call in progress is never refused after the limit was lowered),
 * then checks pause, tenant limit and platform ceiling, and adds the member with {@code ZADD NX}.
 */
@Slf4j
@Service
public class VoicebotSlotServiceImpl implements VoicebotSlotService {

    static final String METRIC_ACQUIRED = "voicebot.slots.acquired";
    static final String METRIC_REJECTED = "voicebot.slots.rejected";
    static final String METRIC_RELEASED = "voicebot.slots.released";
    static final String METRIC_SCRIPT = "voicebot.slots.script";
    static final String METRIC_ACTIVE = "voicebot.slots.active";
    private static final int SKIPPED_DAYS = 7;
    public static final String TENANT_KEY_PREFIX = "voicebot:{slots}:tenant:";
    public static final String GLOBAL_KEY = "voicebot:{slots}:all";

    private static final long NO_LIMIT = -1;
    private static final long RESULT_ACQUIRED = 1;
    private static final long RESULT_TENANT_LIMIT = 2;
    private static final long RESULT_GLOBAL_CEILING = 3;
    private static final long RESULT_PAUSED = 4;
    private static final long RESULT_ALREADY_HELD = 5;
    static final String SKIPPED_KEY_PREFIX = "voicebot:skipped:";
    static final Duration SKIPPED_TTL = Duration.ofDays(8);
    static final String REASON_INVALID_LIMIT = "INVALID_LIMIT";
    private static final long WARN_INTERVAL_SECONDS = 60;

    /**
     * KEYS: tenant set, global set. ARGV: now, expiry, member, tenant limit (-1 none, 0 paused), ceiling (-1 none),
     * key TTL in ms. Returns 1 acquired, 2 tenant limit, 3 ceiling, 4 paused, 5 already held.
     */
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>(
            "local now = tonumber(ARGV[1]) "
                    + "redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now) "
                    + "redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now) "
                    + "if redis.call('ZSCORE', KEYS[1], ARGV[3]) then return 5 end "
                    + "local limit = tonumber(ARGV[4]) "
                    + "if limit == 0 then return 4 end "
                    + "if limit > 0 and redis.call('ZCARD', KEYS[1]) >= limit then return 2 end "
                    + "local ceiling = tonumber(ARGV[5]) "
                    + "if ceiling > 0 and redis.call('ZCARD', KEYS[2]) >= ceiling then return 3 end "
                    + "redis.call('ZADD', KEYS[1], 'NX', ARGV[2], ARGV[3]) "
                    + "redis.call('ZADD', KEYS[2], 'NX', ARGV[2], ARGV[3]) "
                    + "redis.call('PEXPIRE', KEYS[1], ARGV[6]) "
                    + "redis.call('PEXPIRE', KEYS[2], ARGV[6]) "
                    + "return 1", Long.class);

    /** The global set is touched only when the tenant really held the slot. */
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('ZREM', KEYS[1], ARGV[1]) == 1 then "
                    + "redis.call('ZREM', KEYS[2], ARGV[1]) return 1 end "
                    + "return 0", Long.class);

    /** Several members of one call (BE-339); returns how many the tenant really held. */
    private static final DefaultRedisScript<Long> RELEASE_MANY = new DefaultRedisScript<>(
            "local released = 0 "
                    + "for i = 1, #ARGV do "
                    + "if redis.call('ZREM', KEYS[1], ARGV[i]) == 1 then "
                    + "redis.call('ZREM', KEYS[2], ARGV[i]) released = released + 1 end "
                    + "end "
                    + "return released", Long.class);

    /** HINCRBY per reason; the TTL is set when missing, in the same script, so that a key can never live forever. */
    private static final DefaultRedisScript<Long> INCR_SKIPPED = new DefaultRedisScript<>(
            "local n = redis.call('HINCRBY', KEYS[1], ARGV[1], 1) "
                    + "if redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], ARGV[2]) end "
                    + "return n", Long.class);

    private final StringRedisTemplate redis;
    private final VoicebotPlatformProperties platform;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Timer scriptTimer;
    private final PerTenantWarnLimiter invalidLimitWarn = new PerTenantWarnLimiter(WARN_INTERVAL_SECONDS);

    @Autowired
    public VoicebotSlotServiceImpl(StringRedisTemplate redis, VoicebotPlatformProperties platform,
                                   MeterRegistry meters) {
        this(redis, platform, meters, Clock.systemUTC());
    }

    VoicebotSlotServiceImpl(StringRedisTemplate redis, VoicebotPlatformProperties platform, MeterRegistry meters,
                            Clock clock) {
        this.redis = redis;
        this.platform = platform;
        this.meters = meters;
        this.clock = clock;
        this.scriptTimer = Timer.builder(METRIC_SCRIPT).description("Duration of the slot acquire script").register(meters);
        // Platform-wide, no tenant tag. Read from the shared Redis: every instance reports the same value.
        Gauge.builder(METRIC_ACTIVE, this, VoicebotSlotServiceImpl::activeGaugeValue)
                .description("Bot calls in progress on the whole platform (NaN when Redis cannot be read)")
                .register(meters);
    }

    @Override
    public Acquisition acquire(UUID tenantId, String callSid, Integer tenantLimit) {
        if (tenantId == null || callSid == null || callSid.isBlank()) {
            return rejected(Acquisition.UNAVAILABLE);
        }
        boolean invalidLimit = tenantLimit != null && tenantLimit < 0;
        if (invalidLimit) {
            // The database allows only >= 0; a negative value is a corrupt one and must not mean "no limit".
            invalidLimitWarn.tryAcquire(tenantId).ifPresent(suppressed -> log.warn(
                    "[VoicebotSlots] Negative limit treated as paused: tenant={}, suppressedSinceLastWarn={}",
                    tenantId, suppressed));
            tenantLimit = 0;
        }
        long now = clock.millis();
        long ttlMillis = platform.getSlotTtl().toMillis();
        Integer ceiling = platform.getGlobalMaxConcurrentCalls();
        Timer.Sample sample = Timer.start(meters);
        try {
            Long result = redis.execute(ACQUIRE, List.of(tenantKey(tenantId), GLOBAL_KEY),
                    String.valueOf(now), String.valueOf(now + ttlMillis), callSid,
                    String.valueOf(tenantLimit == null ? NO_LIMIT : tenantLimit),
                    String.valueOf(ceiling == null ? NO_LIMIT : ceiling), String.valueOf(ttlMillis));
            Acquisition outcome = map(result);
            if (outcome == Acquisition.ACQUIRED) {
                meters.counter(METRIC_ACQUIRED).increment();
                return outcome;
            }
            if (outcome == Acquisition.ALREADY_HELD) {
                return outcome;
            }
            if (invalidLimit && outcome == Acquisition.PAUSED) {
                // still paused, but counted apart so that corrupt data shows up in the metrics
                meters.counter(METRIC_REJECTED, "reason", REASON_INVALID_LIMIT).increment();
                return outcome;
            }
            return rejected(outcome);
        } catch (RuntimeException e) {
            // Class name only: a Redis error can quote the key, which holds the CallSid.
            log.warn("[VoicebotSlots] Slot not taken, Redis failed: tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
            return rejected(Acquisition.UNAVAILABLE);
        } finally {
            sample.stop(scriptTimer);
        }
    }

    @Override
    public void release(UUID tenantId, String callSid) {
        if (tenantId == null || callSid == null || callSid.isBlank()) {
            return;
        }
        try {
            Long released = redis.execute(RELEASE, List.of(tenantKey(tenantId), GLOBAL_KEY), callSid);
            if (released != null && released == 1L) {
                meters.counter(METRIC_RELEASED).increment();
            }
        } catch (RuntimeException e) {
            log.warn("[VoicebotSlots] Slot not released (the TTL will expire it): tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
        }
    }

    @Override
    public void releaseCall(UUID tenantId, String callSid) {
        releaseMembers(tenantId, callSid, 0);
    }

    @Override
    public void releaseOtherSessions(UUID tenantId, String callSid, int keepSession) {
        releaseMembers(tenantId, callSid, keepSession);
    }

    private void releaseMembers(UUID tenantId, String callSid, int keepSession) {
        if (tenantId == null || callSid == null || callSid.isBlank()) {
            return;
        }
        List<String> members = new ArrayList<>();
        // Without a number: a session started before BE-339 (or a call that never got one)
        members.add(callSid);
        for (int number = 1; number <= MAX_BOT_SESSIONS_PER_CALL; number++) {
            members.add(VoicebotSlotService.member(callSid, number));
        }
        if (keepSession > 0) {
            members.remove(VoicebotSlotService.member(callSid, keepSession));
        }
        try {
            Long released = redis.execute(RELEASE_MANY, List.of(tenantKey(tenantId), GLOBAL_KEY), members.toArray());
            if (released != null && released > 0L) {
                meters.counter(METRIC_RELEASED).increment(released);
            }
        } catch (RuntimeException e) {
            log.warn("[VoicebotSlots] Slots of the call not released (the TTL will expire them): tenant={}, error={}",
                    tenantId, e.getClass().getSimpleName());
        }
    }

    @Override
    public void recordSkipped(UUID tenantId, String reason) {
        if (tenantId == null || reason == null) {
            return;
        }
        try {
            redis.execute(INCR_SKIPPED, List.of(skippedKey(tenantId, LocalDate.now(clock))), reason,
                    String.valueOf(SKIPPED_TTL.toSeconds()));
        } catch (RuntimeException e) {
            log.warn("[VoicebotSlots] Skipped-call counter not updated: error={}", e.getClass().getSimpleName());
        }
    }

    @Override
    public Optional<SkippedCalls> skippedCalls(UUID tenantId) {
        try {
            LocalDate today = LocalDate.now(clock);
            long todayCount = skippedOn(tenantId, today);
            long total = todayCount;
            for (int i = 1; i < SKIPPED_DAYS; i++) {
                total += skippedOn(tenantId, today.minusDays(i));
            }
            return Optional.of(new SkippedCalls(todayCount, total));
        } catch (RuntimeException e) {
            log.warn("[VoicebotSlots] Skipped-call counters not readable: error={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Sum over all reasons (CAPACITY, PAUSED) of one day; 0 when there is no key. */
    private long skippedOn(UUID tenantId, LocalDate day) {
        return redis.opsForHash().values(skippedKey(tenantId, day)).stream()
                .mapToLong(value -> Long.parseLong(value.toString()))
                .sum();
    }

    @Override
    public OptionalLong activeCount(UUID tenantId) {
        return count(tenantKey(tenantId));
    }

    @Override
    public OptionalLong activeCountGlobal() {
        return count(GLOBAL_KEY);
    }

    private OptionalLong count(String key) {
        try {
            Long count = redis.opsForZSet().count(key, clock.millis() + 1, Double.POSITIVE_INFINITY);
            return count == null ? OptionalLong.empty() : OptionalLong.of(count);
        } catch (RuntimeException e) {
            log.warn("[VoicebotSlots] Slot count not readable: error={}", e.getClass().getSimpleName());
            return OptionalLong.empty();
        }
    }

    private Acquisition rejected(Acquisition reason) {
        meters.counter(METRIC_REJECTED, "reason", reason.name()).increment();
        return reason;
    }

    private static Acquisition map(Long result) {
        if (result == null) {
            return Acquisition.UNAVAILABLE;
        }
        if (result == RESULT_ACQUIRED) {
            return Acquisition.ACQUIRED;
        }
        if (result == RESULT_ALREADY_HELD) {
            return Acquisition.ALREADY_HELD;
        }
        if (result == RESULT_TENANT_LIMIT) {
            return Acquisition.TENANT_LIMIT;
        }
        if (result == RESULT_GLOBAL_CEILING) {
            return Acquisition.GLOBAL_CEILING;
        }
        if (result == RESULT_PAUSED) {
            return Acquisition.PAUSED;
        }
        return Acquisition.UNAVAILABLE;
    }

    private double activeGaugeValue() {
        OptionalLong count = activeCountGlobal();
        return count.isPresent() ? count.getAsLong() : Double.NaN;
    }

    private static String skippedKey(UUID tenantId, LocalDate day) {
        return SKIPPED_KEY_PREFIX + tenantId + ":" + day.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    private static String tenantKey(UUID tenantId) {
        return TENANT_KEY_PREFIX + tenantId;
    }
}
