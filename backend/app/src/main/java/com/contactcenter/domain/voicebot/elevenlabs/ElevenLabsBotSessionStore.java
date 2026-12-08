package com.contactcenter.domain.voicebot.elevenlabs;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

/** Redis store of {@link ElevenLabsBotSession}. */
@Component
@ConditionalOnElevenLabsPoc
public class ElevenLabsBotSessionStore {

    static final String KEY_PREFIX = "elevenlabs:poc:session:";
    /** Well above 24 h: the post-call webhook may be redelivered long after the call. */
    static final Duration TTL = Duration.ofHours(48);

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

    void delete(String token) {
        redis.delete(KEY_PREFIX + token);
    }

    public Optional<ElevenLabsBotSession> find(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(redis.opsForValue().get(KEY_PREFIX + token))
                .map(json -> objectMapper.readValue(json, ElevenLabsBotSession.class));
    }
}
