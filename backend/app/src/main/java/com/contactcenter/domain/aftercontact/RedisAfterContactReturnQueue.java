package com.contactcenter.domain.aftercontact;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Redis implementation of {@link AfterContactReturnQueue} (BE-359): ONE sorted set {@code cc:acw:due} (score = due
 * time in epoch millis, member = {@code tenantId|agentId|sinceMicros}) and one marker key per agent
 * ({@code cc:acw:phone-leg:{tenantId}:{agentId}} = the call SID it belongs to, TTL).
 *
 * <p>The marker TTL (default 2 h) is only garbage collection: correctness comes from comparing the call SID, not from
 * the TTL. It must outlive the longest realistic campaign call (the marker is written when the agent is dialled in,
 * read when the call ends), so 2 h covers a very long call with margin.
 *
 * <p>Why Redis and not a scan of {@code app_user}: the return must apply ONLY to an AFTER_CONTACT that the server
 * opened for a phone call. A scan could not tell it from an AFTER_CONTACT the agent chose, and a new column was out of
 * scope. A lost entry (Redis flushed) leaves an agent in AFTER_CONTACT until they change status themselves, which is
 * exactly the situation before BE-359.
 */
@Slf4j
@Component
public class RedisAfterContactReturnQueue implements AfterContactReturnQueue {

    static final String DUE_KEY = "cc:acw:due";
    static final String MARK_KEY = "cc:acw:phone-leg:%s:%s";

    private final StringRedisTemplate redis;
    private final Duration markTtl;

    public RedisAfterContactReturnQueue(StringRedisTemplate redis,
                                        @Value("${mobile.after-contact.call-mark-ttl:PT2H}") Duration markTtl) {
        this.redis = redis;
        this.markTtl = markTtl;
    }

    @Override
    public void schedule(UUID tenantId, UUID agentId, Instant since, Instant dueAt) {
        redis.opsForZSet().add(DUE_KEY, member(tenantId, agentId, since), dueAt.toEpochMilli());
    }

    @Override
    public void cancel(UUID tenantId, UUID agentId, Instant since) {
        redis.opsForZSet().remove(DUE_KEY, member(tenantId, agentId, since));
    }

    @Override
    public List<Entry> due(Instant now, int limit) {
        Set<ZSetOperations.TypedTuple<String>> raw =
                redis.opsForZSet().rangeByScoreWithScores(DUE_KEY, 0, now.toEpochMilli(), 0, limit);
        List<Entry> entries = new ArrayList<>();
        if (raw == null) {
            return entries;
        }
        for (ZSetOperations.TypedTuple<String> tuple : raw) {
            Entry entry = parse(tuple.getValue(), tuple.getScore());
            if (entry == null) {
                // a malformed member would be returned forever: drop it
                log.warn("[AfterContact] Nieprawidłowy wpis w kolejce powrotów - usuwam");
                if (tuple.getValue() != null) {
                    redis.opsForZSet().remove(DUE_KEY, tuple.getValue());
                }
                continue;
            }
            entries.add(entry);
        }
        return entries;
    }

    @Override
    public void remove(Entry entry) {
        redis.opsForZSet().remove(DUE_KEY, member(entry.tenantId(), entry.agentId(), entry.since()));
    }

    @Override
    public void retryLater(Entry entry, Instant retryAt) {
        redis.opsForZSet().add(DUE_KEY, member(entry.tenantId(), entry.agentId(), entry.since()),
                retryAt.toEpochMilli());
    }

    @Override
    public void markCallLeg(UUID tenantId, UUID agentId, String callId, boolean mobile) {
        String key = MARK_KEY.formatted(tenantId, agentId);
        if (mobile && callId != null) {
            redis.opsForValue().set(key, callId, markTtl);
        } else {
            redis.delete(key);
        }
    }

    @Override
    public boolean consumeMobileCallMark(UUID tenantId, UUID agentId, String callId) {
        if (callId == null) {
            return false;
        }
        String key = MARK_KEY.formatted(tenantId, agentId);
        if (!callId.equals(redis.opsForValue().get(key))) {
            return false;
        }
        redis.delete(key);
        return true;
    }

    static String member(UUID tenantId, UUID agentId, Instant since) {
        return tenantId + "|" + agentId + "|" + micros(since);
    }

    private static long micros(Instant instant) {
        Instant t = instant.truncatedTo(ChronoUnit.MICROS);
        return t.getEpochSecond() * 1_000_000L + t.getNano() / 1_000L;
    }

    private static Entry parse(String member, Double score) {
        if (member == null || score == null) {
            return null;
        }
        String[] parts = member.split("\\|");
        if (parts.length != 3) {
            return null;
        }
        try {
            long micros = Long.parseLong(parts[2]);
            Instant since = Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L),
                    Math.floorMod(micros, 1_000_000L) * 1_000L);
            return new Entry(UUID.fromString(parts[0]), UUID.fromString(parts[1]), since,
                    Instant.ofEpochMilli(score.longValue()));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
