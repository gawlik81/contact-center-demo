package com.contactcenter.domain.voicebot.elevenlabs;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/** Redis store of {@link ElevenLabsBotSession}. Not behind the platform kill switch: calls in progress finish (BE-324). */
@Component
public class ElevenLabsBotSessionStore {

    static final String KEY_PREFIX = "elevenlabs:poc:session:";
    /** Well above 24 h: the post-call webhook may be redelivered long after the call. */
    static final Duration TTL = Duration.ofHours(48);
    /** Lookup by CallSid for the Twilio request that follows the bot's stream (BE-308). */
    static final String CALL_KEY_PREFIX = "elevenlabs:poc:call:";

    /**
     * The number of the latest connection attempt of a call (BE-339): the one source of truth for "which session is
     * the latest", set BEFORE the attempt, so that a failed attempt N+1 still supersedes session N. The pointer above
     * is only written by a successful attempt.
     */
    static final String ATTEMPT_KEY_PREFIX = "elevenlabs:poc:attempt:";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final SecureRandom random = new SecureRandom();

    ElevenLabsBotSessionStore(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    void save(String token, ElevenLabsBotSession session) {
        redis.opsForValue().set(KEY_PREFIX + token, objectMapper.writeValueAsString(session), TTL);
    }

    void saveForCall(ElevenLabsBotSession session) {
        redis.opsForValue().set(CALL_KEY_PREFIX + session.callSid(), objectMapper.writeValueAsString(session), TTL);
    }

    /** Records the number of a connection attempt that is about to be made (never lowers the stored number). */
    void markAttempt(UUID tenantId, String callSid, int sessionNumber) {
        if (sessionNumber <= 0) {
            return;
        }
        String key = ATTEMPT_KEY_PREFIX + tenantId + ":" + callSid;
        String stored = redis.opsForValue().get(key);
        if (stored == null || Integer.parseInt(stored) < sessionNumber) {
            redis.opsForValue().set(key, Integer.toString(sessionNumber), TTL);
        }
    }

    /**
     * @return the number of the latest session of the call: the greater of the last successful session and the last
     *         attempt; empty when neither is known
     */
    OptionalInt latestNumber(UUID tenantId, String callSid) {
        int latest = -1;
        Optional<ElevenLabsBotSession> pointer = findByCall(callSid).filter(found -> found.tenantId().equals(tenantId));
        if (pointer.isPresent()) {
            latest = pointer.get().sessionNumber();
        }
        String attempt = redis.opsForValue().get(ATTEMPT_KEY_PREFIX + tenantId + ":" + callSid);
        if (attempt != null) {
            latest = Math.max(latest, Integer.parseInt(attempt));
        }
        return latest < 0 ? OptionalInt.empty() : OptionalInt.of(latest);
    }

    Optional<ElevenLabsBotSession> findByCall(String callSid) {
        return read(CALL_KEY_PREFIX + callSid);
    }

    void delete(String token) {
        redis.delete(KEY_PREFIX + token);
    }

    public Optional<ElevenLabsBotSession> find(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return read(KEY_PREFIX + token);
    }

    private Optional<ElevenLabsBotSession> read(String key) {
        return Optional.ofNullable(redis.opsForValue().get(key))
                .map(json -> objectMapper.readValue(json, ElevenLabsBotSession.class));
    }
}
