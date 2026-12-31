package com.contactcenter.domain.telephony.ringfirst;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Redis implementation of {@link AgentLegStore} (BE-356).
 *
 * <p>Keys: {@code cc:agent-leg:{attemptId}} (HASH, one field per {@link AgentLeg} component, empty string = null)
 * and {@code cc:agent-leg:contact:{tenantId}:{contactId}} (STRING = id of the CURRENT attempt of the contact). Both
 * expire after {@code telephony.ring-first.attempt-ttl}, so nothing outlives a lost callback forever.
 *
 * <p>The compare-and-set is one Lua script (the project runs a standalone Redis, as in
 * {@code AgentPresenceRegistry}): it compares the stored {@code version} and writes all fields in one step, so two
 * callbacks racing on two instances can never both apply.
 */
@Component
public class RedisAgentLegStore implements AgentLegStore {

    static final String LEG_KEY = "cc:agent-leg:%s";
    static final String CONTACT_KEY = "cc:agent-leg:contact:%s:%s";
    /** BE-360: sorted set {@code tenantId:contactId:attemptId}, score = when to reconcile (epoch millis). */
    static final String OUTBOUND_WATCH_KEY = "cc:agent-leg:outbound-watch";
    static final String OUTBOUND_FAILURES_KEY = "cc:agent-leg:outbound-failures";

    /**
     * KEYS: leg hash. ARGV: expectedVersion, ttlMs, then field/value pairs to HSET. Returns 1 when written, 0 when the
     * version differs or the attempt is gone.
     */
    private static final DefaultRedisScript<Long> CAS_SCRIPT = new DefaultRedisScript<>("""
            local current = redis.call('HGET', KEYS[1], 'version')
            if current ~= ARGV[1] then return 0 end
            redis.call('HSET', KEYS[1], unpack(ARGV, 3))
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 1
            """, Long.class);

    /**
     * Atomic create (one script, so a crash can never leave a hash without TTL or a pointer without a hash). KEYS: leg
     * hash, contact pointer. ARGV: ttlMs, attemptId, then field/value pairs to HSET.
     */
    private static final DefaultRedisScript<Long> CREATE_SCRIPT = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], unpack(ARGV, 3))
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            redis.call('SET', KEYS[2], ARGV[2], 'PX', ARGV[1])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RingFirstProperties properties;

    public RedisAgentLegStore(StringRedisTemplate redis, RingFirstProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    @Override
    public void create(AgentLeg leg) {
        List<String> args = new ArrayList<>();
        args.add(Long.toString(properties.getAttemptTtl().toMillis()));
        args.add(leg.attemptId().toString());
        toFields(leg.toBuilder().version(0).build()).forEach((k, v) -> {
            args.add(k);
            args.add(v);
        });
        redis.execute(CREATE_SCRIPT,
                List.of(LEG_KEY.formatted(leg.attemptId()), CONTACT_KEY.formatted(leg.tenantId(), leg.contactId())),
                args.toArray());
    }

    @Override
    public Optional<AgentLeg> find(UUID attemptId) {
        Map<Object, Object> raw = redis.opsForHash().entries(LEG_KEY.formatted(attemptId));
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(fromFields(raw));
    }

    @Override
    public Optional<AgentLeg> findCurrentByContact(UUID tenantId, UUID contactId) {
        String attemptId = redis.opsForValue().get(CONTACT_KEY.formatted(tenantId, contactId));
        if (attemptId == null) {
            return Optional.empty();
        }
        return find(UUID.fromString(attemptId));
    }

    @Override
    public boolean compareAndSet(long expectedVersion, AgentLeg next) {
        Map<String, String> fields = toFields(next.toBuilder().version(expectedVersion + 1).build());
        List<String> args = new ArrayList<>();
        args.add(Long.toString(expectedVersion));
        args.add(Long.toString(properties.getAttemptTtl().toMillis()));
        fields.forEach((k, v) -> {
            args.add(k);
            args.add(v);
        });
        Long written = redis.execute(CAS_SCRIPT, List.of(LEG_KEY.formatted(next.attemptId())), args.toArray());
        return written != null && written == 1L;
    }

    @Override
    public void watchOutbound(OutboundWatch watch, Instant dueAt) {
        redis.opsForZSet().add(OUTBOUND_WATCH_KEY, member(watch), dueAt.toEpochMilli());
    }

    @Override
    public List<OutboundWatch> dueOutbound(Instant now, int limit) {
        Set<String> due = redis.opsForZSet().rangeByScore(OUTBOUND_WATCH_KEY, 0, now.toEpochMilli(), 0, limit);
        if (due == null) {
            return List.of();
        }
        return due.stream().map(m -> {
            String[] ids = m.split(":");
            return new OutboundWatch(UUID.fromString(ids[0]), UUID.fromString(ids[1]), UUID.fromString(ids[2]));
        }).toList();
    }

    @Override
    public void unwatchOutbound(OutboundWatch watch) {
        redis.opsForZSet().remove(OUTBOUND_WATCH_KEY, member(watch));
        redis.opsForHash().delete(OUTBOUND_FAILURES_KEY, member(watch));
    }

    @Override
    public int countOutboundFailure(OutboundWatch watch) {
        return Math.toIntExact(redis.opsForHash().increment(OUTBOUND_FAILURES_KEY, member(watch), 1));
    }

    private static String member(OutboundWatch watch) {
        return watch.tenantId() + ":" + watch.contactId() + ":" + watch.attemptId();
    }

    // ---------------------------------------------------------------------------------------------------------

    private static Map<String, String> toFields(AgentLeg l) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("attemptId", l.attemptId().toString());
        m.put("legSid", str(l.legSid()));
        m.put("tenantId", l.tenantId().toString());
        m.put("contactId", l.contactId().toString());
        m.put("agentId", l.agentId().toString());
        m.put("customerCallSid", str(l.customerCallSid()));
        m.put("status", l.status().name());
        m.put("outcome", l.outcome() == null ? "" : l.outcome().name());
        m.put("lastSequence", l.lastSequence() == null ? "" : l.lastSequence().toString());
        m.put("version", Long.toString(l.version()));
        m.put("creationUnknown", Boolean.toString(l.creationUnknown()));
        m.put("endRequested", Boolean.toString(l.endRequested()));
        m.put("endDispatched", Boolean.toString(l.endDispatched()));
        m.put("completeOnEnd", Boolean.toString(l.completeOnEnd()));
        m.put("assignPending", Boolean.toString(l.assignPending()));
        m.put("ringTimeoutSeconds", Integer.toString(l.ringTimeoutSeconds()));
        m.put("dispositionStage", Integer.toString(l.dispositionStage()));
        m.put("reconcileAttempts", Integer.toString(l.reconcileAttempts()));
        m.put("createdAt", str(l.createdAt()));
        m.put("ringingAt", str(l.ringingAt()));
        m.put("answeredAt", str(l.answeredAt()));
        m.put("endedAt", str(l.endedAt()));
        m.put("outbound", Boolean.toString(l.outbound()));
        m.put("orphanEndPending", Boolean.toString(l.orphanEndPending()));
        m.put("takeover", Boolean.toString(l.takeover()));
        m.put("web", Boolean.toString(l.web()));
        return m;
    }

    private static AgentLeg fromFields(Map<Object, Object> raw) {
        return AgentLeg.builder()
                .attemptId(UUID.fromString(get(raw, "attemptId")))
                .legSid(blankToNull(get(raw, "legSid")))
                .tenantId(UUID.fromString(get(raw, "tenantId")))
                .contactId(UUID.fromString(get(raw, "contactId")))
                .agentId(UUID.fromString(get(raw, "agentId")))
                .customerCallSid(blankToNull(get(raw, "customerCallSid")))
                .status(AgentLegStatus.valueOf(get(raw, "status")))
                .outcome(blankToNull(get(raw, "outcome")) == null ? null : AgentLegOutcome.valueOf(get(raw, "outcome")))
                .lastSequence(blankToNull(get(raw, "lastSequence")) == null ? null : Long.valueOf(get(raw, "lastSequence")))
                .version(Long.parseLong(get(raw, "version")))
                .creationUnknown(Boolean.parseBoolean(get(raw, "creationUnknown")))
                .endRequested(Boolean.parseBoolean(get(raw, "endRequested")))
                .endDispatched(Boolean.parseBoolean(get(raw, "endDispatched")))
                .completeOnEnd(Boolean.parseBoolean(get(raw, "completeOnEnd")))
                .assignPending(Boolean.parseBoolean(get(raw, "assignPending")))
                .ringTimeoutSeconds(intOrZero(get(raw, "ringTimeoutSeconds")))
                .dispositionStage(intOrZero(get(raw, "dispositionStage")))
                .reconcileAttempts(intOrZero(get(raw, "reconcileAttempts")))
                .createdAt(instant(get(raw, "createdAt")))
                .ringingAt(instant(get(raw, "ringingAt")))
                .answeredAt(instant(get(raw, "answeredAt")))
                .endedAt(instant(get(raw, "endedAt")))
                .outbound(Boolean.parseBoolean(get(raw, "outbound")))
                .orphanEndPending(Boolean.parseBoolean(get(raw, "orphanEndPending")))
                .takeover(Boolean.parseBoolean(get(raw, "takeover")))
                .web(Boolean.parseBoolean(get(raw, "web")))
                .build();
    }

    private static String get(Map<Object, Object> raw, String field) {
        Object v = raw.get(field);
        return v == null ? "" : v.toString();
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** Fields added by BE-357 are absent in an attempt stored by an older instance: 0. */
    private static int intOrZero(String value) {
        return value.isEmpty() ? 0 : Integer.parseInt(value);
    }

    private static Instant instant(String value) {
        return value.isEmpty() ? null : Instant.parse(value);
    }
}
