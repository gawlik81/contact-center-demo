package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.ConditionalOnVoicebotEnabled;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

/** Redis store of {@link ElevenLabsBotSession}. */
@Component
@ConditionalOnVoicebotEnabled
public class ElevenLabsBotSessionStore {

    static final String KEY_PREFIX = "elevenlabs:poc:session:";
    /** Well above 24 h: the post-call webhook may be redelivered long after the call. */
    static final Duration TTL = Duration.ofHours(48);
    /** Lookup by CallSid for the Twilio request that follows the bot's stream (BE-308). */
    static final String CALL_KEY_PREFIX = "elevenlabs:poc:call:";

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
