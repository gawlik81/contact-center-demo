package com.contactcenter.domain.telephony;

import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * FE-226: "this agent answered this call", shared by all instances, so that a stale ringing copy (second tab,
 * another device) cannot reject - and thereby disconnect - a call the agent is already on.
 *
 * <p>The fact belongs to (agent, assignment): {@code ref} is the contact id (every new call and every transfer gets
 * a new one) or, for a consultation leg, the leg's call id (it carries the initiator's contact).
 *
 * <p>Answer and reject exclude each other atomically: each side holds a Redis set of request tokens and is only
 * granted a token while the other side's set is absent. Sets, not single values, so that two tabs doing the same
 * thing do not release each other's claim.
 *
 * <p>BE-471: the first confirmation may carry the id of the client's answer attempt; it is stored next to the
 * answer set, atomically with the confirmation, and never replaced (no id on the first one means no id at all).
 * A request refused with a 4xx ({@link Claim#confirmRefused}) does not count as that first confirmation.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentAnswerClaims {

    /** Outlives a slow request; frees the claim of an instance that died half way. */
    private static final Duration PENDING_TTL = Duration.ofMinutes(5);
    private static final Duration ANSWERED_TTL = Duration.ofHours(24);
    private static final String CONFIRMED = "answered";
    /** BE-471: set member saying that the attempt id (or its absence) is decided. */
    private static final String ID_SEALED = "id-sealed";
    /** BE-433: how long a late "BUSY" of the browser is refused after its offer was lost. */
    private static final Duration OFFER_MISSED_TTL = Duration.ofSeconds(30);

    /** KEYS: own set, opposite set. ARGV: token, ttl seconds. Never shortens the TTL of a confirmed answer. */
    private static final RedisScript<Long> CLAIM = new DefaultRedisScript<>(
            "if redis.call('exists', KEYS[2]) == 1 then return 0 end "
                    + "redis.call('sadd', KEYS[1], ARGV[1]) "
                    + "if redis.call('ttl', KEYS[1]) < tonumber(ARGV[2]) then redis.call('expire', KEYS[1], ARGV[2]) end "
                    + "return 1",
            Long.class);
    /**
     * KEYS: answer set, attempt id. ARGV: marker, ttl seconds, attempt id or "", seal marker or "".
     * Returns the stored attempt id.
     */
    private static final RedisScript<String> CONFIRM = new DefaultRedisScript<>(
            "if ARGV[4] ~= '' and redis.call('sadd', KEYS[1], ARGV[4]) == 1 and ARGV[3] ~= '' then "
                    + "redis.call('set', KEYS[2], ARGV[3]) end "
                    + "redis.call('sadd', KEYS[1], ARGV[1]) "
                    + "redis.call('expire', KEYS[1], ARGV[2]) "
                    + "redis.call('expire', KEYS[2], ARGV[2]) "
                    + "return redis.call('get', KEYS[2])",
            String.class);

    private final StringRedisTemplate redis;
    private final WebSocketEventBroadcaster broadcaster;

    /** A granted claim of one request. Neither method throws: the call outcome is already decided by then. */
    public final class Claim {
        private final String key;
        private final String attemptKey;
        private final String token = UUID.randomUUID().toString();

        private Claim(String key, String attemptKey) {
            this.key = key;
            this.attemptKey = attemptKey;
        }

        /**
         * Makes an answer claim permanent. Only for claims granted by {@link #claimAnswer}.
         *
         * @param attemptId the client's answer attempt id, may be {@code null}
         * @return the attempt id of the first confirmed answer, {@code null} when it had none (or Redis failed)
         */
        public String confirm(String attemptId) {
            return markAnswered(key, attemptKey, attemptId, true);
        }

        /**
         * {@link #confirm} for a request that ends with a 4xx although the call cannot be rejected any more: the
         * client drops its card, so its attempt id is not stored and a later successful answer may still set one.
         */
        public void confirmRefused() {
            markAnswered(key, attemptKey, null, false);
        }

        public void release() {
            try {
                redis.opsForSet().remove(key, token);
            } catch (RuntimeException e) {
                log.warn("[AnswerClaims] Release failed: key={}, error={}", key, e.getMessage());
            }
        }
    }

    /** @return the claim, or empty when a reject of this call is running */
    public Optional<Claim> claimAnswer(UUID tenantId, UUID agentId, String ref) {
        return claim(key("answer", tenantId, agentId, ref), key("reject", tenantId, agentId, ref),
                attemptKey(tenantId, agentId, ref));
    }

    /** @return the claim (release it when the reject is over), or empty when the agent answered or is answering
     *         ({@link #isAnswered} tells which) */
    public Optional<Claim> claimReject(UUID tenantId, UUID agentId, String ref) {
        return claim(key("reject", tenantId, agentId, ref), key("answer", tenantId, agentId, ref),
                attemptKey(tenantId, agentId, ref));
    }

    /** {@code true} only for a finished answer; one still in flight (a pending token) does not count. */
    public boolean isAnswered(UUID tenantId, UUID agentId, String ref) {
        return Boolean.TRUE.equals(redis.opsForSet().isMember(key("answer", tenantId, agentId, ref), CONFIRMED));
    }

    /**
     * {@link #isAnswered} under any of the refs, for read endpoints: never throws, {@code false} when Redis fails.
     * Not for the reject decision, which must not treat a failure as "not answered".
     */
    public boolean isAnsweredForRead(UUID tenantId, UUID agentId, String... refs) {
        try {
            for (String ref : refs) {
                if (isAnswered(tenantId, agentId, ref)) {
                    return true;
                }
            }
        } catch (RuntimeException e) {
            log.warn("[AnswerClaims] Read failed: agentId={}, error={}", agentId, e.getMessage());
        }
        return false;
    }

    /**
     * The attempt id of the first confirmed answer under the first answered ref, for read endpoints and responses:
     * never throws, {@code null} when not answered, answered without an id or Redis fails.
     */
    public String attemptIdForRead(UUID tenantId, UUID agentId, String... refs) {
        try {
            for (String ref : refs) {
                if (isAnswered(tenantId, agentId, ref)) {
                    return redis.opsForValue().get(attemptKey(tenantId, agentId, ref));
                }
            }
        } catch (RuntimeException e) {
            log.warn("[AnswerClaims] Attempt id read failed: agentId={}, error={}", agentId, e.getMessage());
        }
        return null;
    }

    /**
     * Records an answer that has already happened, claim or not (a phone that connected while a reject was running:
     * a retry of that reject must not hang the call up). Never throws.
     *
     * @return the attempt id stored by an earlier {@code /answer}, otherwise {@code null}
     */
    public String recordAnswered(UUID tenantId, UUID agentId, String ref) {
        return markAnswered(key("answer", tenantId, agentId, ref), attemptKey(tenantId, agentId, ref), null, true);
    }

    private String markAnswered(String key, String attemptKey, String attemptId, boolean seal) {
        try {
            return redis.execute(CONFIRM, List.of(key, attemptKey), CONFIRMED,
                    String.valueOf(ANSWERED_TTL.toSeconds()), attemptId != null ? attemptId : "",
                    seal ? ID_SEALED : "");
        } catch (RuntimeException e) {
            log.error("[AnswerClaims] Confirm failed: key={}, error={}", key, e.getMessage());
            return null;
        }
    }

    /**
     * BE-433: the agent's browser offer ended without a connection. The client's own "BUSY" (sent after
     * {@code /answer}) may still be on its way and must not overwrite what the server set. Never throws.
     */
    public void markOfferMissed(UUID tenantId, UUID agentId) {
        try {
            redis.opsForValue().set(missedKey(tenantId, agentId), "1", OFFER_MISSED_TTL);
        } catch (RuntimeException e) {
            log.warn("[AnswerClaims] Missed-offer mark failed: agentId={}, error={}", agentId, e.getMessage());
        }
    }

    /** The agent answers another call: its "BUSY" is a legitimate one. Never throws. */
    public void clearOfferMissed(UUID tenantId, UUID agentId) {
        try {
            redis.delete(missedKey(tenantId, agentId));
        } catch (RuntimeException e) {
            log.warn("[AnswerClaims] Missed-offer mark not cleared: agentId={}, error={}", agentId, e.getMessage());
        }
    }

    public boolean isOfferMissed(UUID tenantId, UUID agentId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(missedKey(tenantId, agentId)));
        } catch (RuntimeException e) {
            log.warn("[AnswerClaims] Missed-offer read failed: agentId={}, error={}", agentId, e.getMessage());
            return false;
        }
    }

    private static String missedKey(UUID tenantId, UUID agentId) {
        return "call-offer-missed:" + tenantId + ":" + agentId;
    }

    /** Tells all tabs and devices of the agent to drop their ringing copy. Never throws. */
    public void notifyAnswered(UUID tenantId, UUID agentId, String callId, UUID contactId, String attemptId) {
        try {
            broadcaster.sendToUser(agentId,
                    WebSocketEvent.callAnsweredByAgent(tenantId, callId, contactId, attemptId));
        } catch (RuntimeException e) {
            log.warn("[AnswerClaims] CALL_ANSWERED_BY_AGENT not sent: agentId={}, callId={}, error={}",
                    agentId, callId, e.getMessage());
        }
    }

    private Optional<Claim> claim(String own, String opposite, String attemptKey) {
        Claim claim = new Claim(own, attemptKey);
        Long granted = redis.execute(CLAIM, List.of(own, opposite), claim.token,
                String.valueOf(PENDING_TTL.toSeconds()));
        return Long.valueOf(1).equals(granted) ? Optional.of(claim) : Optional.empty();
    }

    private static String attemptKey(UUID tenantId, UUID agentId, String ref) {
        return key("answer-attempt", tenantId, agentId, ref);
    }

    private static String key(String side, UUID tenantId, UUID agentId, String ref) {
        return "call-" + side + "-claim:" + tenantId + ":" + agentId + ":" + ref;
    }
}
