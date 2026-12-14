package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.ivr.IvrEngineService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Idempotency of moving a bot call to the queue, shared by all instances. Keyed by contact (not by session token), so
 * that the fallback of BE-308 can use the same lock: a contact is queued once, whoever asks. Since BE-339 a call may
 * have several bot sessions and every mark and every piece of bot data belongs to ONE of them: the key is the contact
 * plus the number of the session (see {@link #scope}). A session without a number (0, started before BE-339) keeps the
 * plain contact key, so the marks of a call in flight at deployment are still found. "The contact is already queued"
 * is not decided by these marks alone: the status of the contact is checked too.
 */
@Component
public class ElevenLabsHandoffStore {

    static final String LOCK_PREFIX = "elevenlabs:poc:handoff:lock:";
    static final String DONE_PREFIX = "elevenlabs:poc:handoff:done:";
    static final String REQUESTED_PREFIX = "elevenlabs:poc:handoff:requested:";
    static final String UNCONFIRMED_PREFIX = "elevenlabs:poc:handoff:unconfirmed:";
    static final String IVR_REDIRECT_PREFIX = "elevenlabs:poc:handoff:ivr-redirect:";
    static final String RESUMED_PREFIX = "elevenlabs:poc:handoff:resumed:";
    static final String BOT_DATA_PREFIX = "elevenlabs:poc:handoff:bot-data:";
    /** Hash of what {@code save_data} sent for the declared IVR variables (BE-338): lower-case key to value. */
    static final String COLLECTED_PREFIX = "elevenlabs:poc:handoff:collected:";
    /** Set once the bot data has been dropped: the IVR will not read it any more, nothing may bring it back. */
    static final String BOT_DATA_CLOSED_PREFIX = "elevenlabs:poc:handoff:bot-data-closed:";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /**
     * Covers Twilio's repeats of one webhook and calls already in flight (seconds). Short, because the stored TwiML
     * may contain IVR variables typed by the caller; same as the IVR pending state (BE-336).
     */
    static final Duration RESUMED_TTL = Duration.ofMinutes(2);
    /** Well above one handoff (redirect timeouts + a few writes); frees the contact if an instance dies. */
    static final Duration LOCK_TTL = Duration.ofSeconds(30);

    /** Deletes the lock only while it is still ours. */
    private static final DefaultRedisScript<Long> UNLOCK = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) end return 0",
            Long.class);

    /**
     * Atomic merge, so that parallel tool calls cannot lose each other's keys; refused when the data is closed.
     * KEYS: hash, closed mark; ARGV: ttl seconds, then field/value pairs.
     */
    private static final DefaultRedisScript<Long> COLLECT = new DefaultRedisScript<>("""
            if redis.call('exists', KEYS[2]) == 1 then return 0 end
            for i = 2, #ARGV, 2 do
              redis.call('hset', KEYS[1], ARGV[i], ARGV[i + 1])
            end
            redis.call('expire', KEYS[1], ARGV[1])
            return 1
            """, Long.class);

    /** Writes unless the data is closed. KEYS: value, closed mark; ARGV: value, ttl seconds. */
    private static final DefaultRedisScript<Long> SET_UNLESS_CLOSED = new DefaultRedisScript<>("""
            if redis.call('exists', KEYS[2]) == 1 then return 0 end
            redis.call('set', KEYS[1], ARGV[1], 'EX', ARGV[2])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    /** The key suffix of one bot session of a contact: the contact id, plus {@code #N} for a numbered session. */
    static String scope(UUID contactId, int session) {
        return session > 0 ? contactId + "#" + session : contactId.toString();
    }

    ElevenLabsHandoffStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** @return the owner mark to unlock with, or empty when somebody else is handing the contact off. */
    Optional<String> tryLock(UUID contactId, int session) {
        String owner = UUID.randomUUID().toString();
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_PREFIX + scope(contactId, session), owner, LOCK_TTL))
                ? Optional.of(owner)
                : Optional.empty();
    }

    boolean isLocked(UUID contactId, int session) {
        return redis.opsForValue().get(LOCK_PREFIX + scope(contactId, session)) != null;
    }

    void unlock(UUID contactId, int session, String owner) {
        redis.execute(UNLOCK, List.of(LOCK_PREFIX + scope(contactId, session)), owner);
    }

    /** The agent asked for a consultant: from now on its {@code end_call} must not hang the caller up (BE-308). */
    void markRequested(UUID contactId, int session) {
        redis.opsForValue().set(REQUESTED_PREFIX + scope(contactId, session), "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isRequested(UUID contactId, int session) {
        return redis.opsForValue().get(REQUESTED_PREFIX + scope(contactId, session)) != null;
    }

    /** A redirect was sent and nobody knows whether Twilio applied it. */
    void markUnconfirmed(UUID contactId, int session) {
        redis.opsForValue().set(UNCONFIRMED_PREFIX + scope(contactId, session), "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isUnconfirmed(UUID contactId, int session) {
        return redis.opsForValue().get(UNCONFIRMED_PREFIX + scope(contactId, session)) != null;
    }

    /** The caller is known to have been redirected; kept as long as the bot session can be presented again. */
    void markDone(UUID contactId, int session) {
        redis.opsForValue().set(DONE_PREFIX + scope(contactId, session), "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isDone(UUID contactId, int session) {
        return redis.opsForValue().get(DONE_PREFIX + scope(contactId, session)) != null;
    }

    /** The escalation redirected the caller back to the IVR (output "escalate"), not to a queue (BE-336). */
    void markIvrRedirected(UUID contactId, int session) {
        redis.opsForValue().set(IVR_REDIRECT_PREFIX + scope(contactId, session), "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isIvrRedirected(UUID contactId, int session) {
        return redis.opsForValue().get(IVR_REDIRECT_PREFIX + scope(contactId, session)) != null;
    }

    /**
     * What the agent sent with {@code escalate}, kept for the IVR that resumes after the bot (BE-337): the redirect may
     * be unconfirmed, and the end of the stream may arrive before the tool call has finished. Nothing is stored once
     * the data of the contact has been dropped (BE-338).
     */
    void saveBotData(UUID contactId, int session, IvrEngineService.BotData data) {
        redis.execute(SET_UNLESS_CLOSED, List.of(BOT_DATA_PREFIX + scope(contactId, session), BOT_DATA_CLOSED_PREFIX + scope(contactId, session)),
                JSON.writeValueAsString(merged(readableEscalateData(contactId, session), data)),
                String.valueOf(ElevenLabsBotSessionStore.TTL.toSeconds()));
    }

    /** A repeated tool call may carry less than the first one: the last non-empty value of each item wins. */
    private static IvrEngineService.BotData merged(IvrEngineService.BotData earlier, IvrEngineService.BotData latest) {
        Map<String, String> collected = new LinkedHashMap<>(earlier.collected());
        collected.putAll(latest.collected());
        return new IvrEngineService.BotData(
                latest.reason().isEmpty() ? earlier.reason() : latest.reason(),
                latest.summary().isEmpty() ? earlier.summary() : latest.summary(),
                collected);
    }

    private IvrEngineService.BotData readableEscalateData(UUID contactId, int session) {
        try {
            return escalateData(contactId, session);
        } catch (JacksonException e) {
            return IvrEngineService.BotData.EMPTY;
        }
    }

    private IvrEngineService.BotData escalateData(UUID contactId, int session) {
        String json = redis.opsForValue().get(BOT_DATA_PREFIX + scope(contactId, session));
        return json == null ? IvrEngineService.BotData.EMPTY : JSON.readValue(json, IvrEngineService.BotData.class);
    }

    /**
     * Adds what one {@code save_data} call sent for the declared IVR variables (BE-338); the last value wins. Bounded
     * by the number of variables a node may declare.
     *
     * @return false when nothing was stored because the data of this contact has been dropped for good
     */
    boolean collect(UUID contactId, int session, Map<String, String> values) {
        List<String> arguments = new ArrayList<>();
        arguments.add(String.valueOf(ElevenLabsBotSessionStore.TTL.toSeconds()));
        values.forEach((key, value) -> {
            arguments.add(key);
            arguments.add(value);
        });
        Long stored = redis.execute(COLLECT,
                List.of(COLLECTED_PREFIX + scope(contactId, session), BOT_DATA_CLOSED_PREFIX + scope(contactId, session)), arguments.toArray());
        return Long.valueOf(1).equals(stored);
    }

    private Map<String, String> collected(UUID contactId, int session) {
        Map<String, String> result = new TreeMap<>();
        redis.<String, String>opsForHash().entries(COLLECTED_PREFIX + scope(contactId, session)).forEach(result::put);
        return result;
    }

    /** Also closes the data of the contact: a tool call that comes later stores nothing (BE-338). */
    void deleteBotData(UUID contactId, int session) {
        redis.opsForValue().set(BOT_DATA_CLOSED_PREFIX + scope(contactId, session), "1", ElevenLabsBotSessionStore.TTL);
        redis.delete(List.of(BOT_DATA_PREFIX + scope(contactId, session), COLLECTED_PREFIX + scope(contactId, session)));
    }

    /** What the IVR may use: the items of {@code save_data}, overridden by what {@code escalate} sent. */
    IvrEngineService.BotData botData(UUID contactId, int session) {
        IvrEngineService.BotData escalate = escalateData(contactId, session);
        Map<String, String> data = new LinkedHashMap<>(collected(contactId, session));
        data.putAll(escalate.collected());
        return new IvrEngineService.BotData(escalate.reason(), escalate.summary(), data);
    }

    /**
     * The IVR has taken the call back after the bot (BE-336). The TwiML of that step is kept, so that a repeated
     * request is answered with it instead of running the nodes again.
     */
    void markResumed(UUID contactId, int session, String twiml) {
        redis.opsForValue().set(RESUMED_PREFIX + scope(contactId, session), twiml, RESUMED_TTL);
    }

    Optional<String> resumedTwiml(UUID contactId, int session) {
        return Optional.ofNullable(redis.opsForValue().get(RESUMED_PREFIX + scope(contactId, session)));
    }
}
