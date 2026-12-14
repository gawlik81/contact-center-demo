package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** BE-339 on a real Redis: markers, bot data and the replay are keyed by the session number. */
@DisplayName("BE-339: ElevenLabsHandoffStore - znaczniki per numer sesji")
class ElevenLabsHandoffStoreSessionsTest {

    private static StringRedisTemplate redis;
    private ElevenLabsHandoffStore store;

    @BeforeAll
    static void start() {
        redis = RedisTestContainer.stringTemplate();
    }

    private ElevenLabsHandoffStore store() {
        return new ElevenLabsHandoffStore(redis);
    }

    @Test
    @DisplayName("scope: numer 0 to stary klucz contactId, numer >0 dopisuje #N")
    void scopeNaming() {
        UUID contact = UUID.randomUUID();
        assertThat(ElevenLabsHandoffStore.scope(contact, 0)).isEqualTo(contact.toString());
        assertThat(ElevenLabsHandoffStore.scope(contact, 2)).isEqualTo(contact + "#2");
    }

    @Test
    @DisplayName("znaczniki jednej sesji nie sa widoczne w innej, takze starej (bez numeru)")
    void markersAreIsolated() {
        store = store();
        UUID contact = UUID.randomUUID();

        store.markRequested(contact, 1);
        store.markDone(contact, 1);
        store.markResumed(contact, 1, "<Response>one</Response>");

        assertThat(store.isRequested(contact, 1)).isTrue();
        assertThat(store.isRequested(contact, 2)).isFalse();
        assertThat(store.isRequested(contact, 0)).isFalse();
        assertThat(store.isDone(contact, 2)).isFalse();
        assertThat(store.resumedTwiml(contact, 1)).contains("<Response>one</Response>");
        assertThat(store.resumedTwiml(contact, 2)).isEqualTo(Optional.empty());
    }

    @Test
    @DisplayName("zamkniecie danych bota sesji 1 nie blokuje zapisu danych sesji 2; usuniecie sesji 1 zostawia sesje 2")
    void botDataClosedPerSession() {
        store = store();
        UUID contact = UUID.randomUUID();

        assertThat(store.collect(contact, 1, Map.of("numer", "A-1"))).isTrue();
        store.deleteBotData(contact, 1);

        assertThat(store.collect(contact, 1, Map.of("numer", "late"))).isFalse();
        assertThat(store.collect(contact, 2, Map.of("numer", "B-2"))).isTrue();
        store.deleteBotData(contact, 1);
        assertThat(redis.hasKey(ElevenLabsHandoffStore.COLLECTED_PREFIX + contact + "#2")).isTrue();
        store.deleteBotData(contact, 2);
    }

    @Test
    @DisplayName("blokada eskalacji jest osobna dla kazdej sesji")
    void lockPerSession() {
        store = store();
        UUID contact = UUID.randomUUID();

        Optional<String> first = store.tryLock(contact, 1);
        assertThat(first).isPresent();
        assertThat(store.tryLock(contact, 1)).isEmpty();
        assertThat(store.tryLock(contact, 2)).isPresent();

        store.unlock(contact, 1, first.get());
        assertThat(store.isLocked(contact, 1)).isFalse();
        assertThat(store.isLocked(contact, 2)).isTrue();
    }
}
