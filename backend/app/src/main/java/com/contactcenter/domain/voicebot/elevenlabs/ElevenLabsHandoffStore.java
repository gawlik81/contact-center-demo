package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.ivr.IvrEngineService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.UUID;

/**
 * Idempotency of moving a bot call to the queue, shared by all instances. Keyed by contact, not by session token, so
 * that the fallback of BE-308 can use the same lock: a contact is queued once, whoever asks.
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

    private final StringRedisTemplate redis;

    ElevenLabsHandoffStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** @return the owner mark to unlock with, or empty when somebody else is handing the contact off. */
    Optional<String> tryLock(UUID contactId) {
        String owner = UUID.randomUUID().toString();
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(LOCK_PREFIX + contactId, owner, LOCK_TTL))
                ? Optional.of(owner)
                : Optional.empty();
    }

    boolean isLocked(UUID contactId) {
        return redis.opsForValue().get(LOCK_PREFIX + contactId) != null;
    }

    void unlock(UUID contactId, String owner) {
        redis.execute(UNLOCK, List.of(LOCK_PREFIX + contactId), owner);
    }

    /** The agent asked for a consultant: from now on its {@code end_call} must not hang the caller up (BE-308). */
    void markRequested(UUID contactId) {
        redis.opsForValue().set(REQUESTED_PREFIX + contactId, "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isRequested(UUID contactId) {
        return redis.opsForValue().get(REQUESTED_PREFIX + contactId) != null;
    }

    /** A redirect was sent and nobody knows whether Twilio applied it. */
    void markUnconfirmed(UUID contactId) {
        redis.opsForValue().set(UNCONFIRMED_PREFIX + contactId, "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isUnconfirmed(UUID contactId) {
        return redis.opsForValue().get(UNCONFIRMED_PREFIX + contactId) != null;
    }

    /** The caller is known to have been redirected; kept as long as the bot session can be presented again. */
    void markDone(UUID contactId) {
        redis.opsForValue().set(DONE_PREFIX + contactId, "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isDone(UUID contactId) {
        return redis.opsForValue().get(DONE_PREFIX + contactId) != null;
    }

    /** The escalation redirected the caller back to the IVR (output "escalate"), not to a queue (BE-336). */
    void markIvrRedirected(UUID contactId) {
        redis.opsForValue().set(IVR_REDIRECT_PREFIX + contactId, "1", ElevenLabsBotSessionStore.TTL);
    }

    boolean isIvrRedirected(UUID contactId) {
        return redis.opsForValue().get(IVR_REDIRECT_PREFIX + contactId) != null;
    }

    /**
     * What the agent sent with {@code escalate}, kept for the IVR that resumes after the bot (BE-337): the redirect may
     * be unconfirmed, and the end of the stream may arrive before the tool call has finished.
     */
    void saveBotData(UUID contactId, IvrEngineService.BotData data) {
        redis.opsForValue().set(BOT_DATA_PREFIX + contactId,
                JSON.writeValueAsString(merged(readableBotData(contactId), data)), ElevenLabsBotSessionStore.TTL);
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

    private IvrEngineService.BotData readableBotData(UUID contactId) {
        try {
            return botData(contactId);
        } catch (JacksonException e) {
            return IvrEngineService.BotData.EMPTY;
        }
    }

    void deleteBotData(UUID contactId) {
        redis.delete(BOT_DATA_PREFIX + contactId);
    }

    IvrEngineService.BotData botData(UUID contactId) {
        String json = redis.opsForValue().get(BOT_DATA_PREFIX + contactId);
        return json == null ? IvrEngineService.BotData.EMPTY : JSON.readValue(json, IvrEngineService.BotData.class);
    }

    /**
     * The IVR has taken the call back after the bot (BE-336). The TwiML of that step is kept, so that a repeated
     * request is answered with it instead of running the nodes again.
     */
    void markResumed(UUID contactId, String twiml) {
        redis.opsForValue().set(RESUMED_PREFIX + contactId, twiml, RESUMED_TTL);
    }

    Optional<String> resumedTwiml(UUID contactId) {
        return Optional.ofNullable(redis.opsForValue().get(RESUMED_PREFIX + contactId));
    }
}
