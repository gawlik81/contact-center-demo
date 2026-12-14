package com.contactcenter.domain.voicebot.elevenlabs;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ElevenLabs - limity kontekstu przekazania (BE-306)")
class ElevenLabsHandoffContextTest {

    @Test
    @DisplayName("za dlugie wartosci i nadmiarowe klucze sa przycinane, puste pomijane")
    void bounds() {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("pusty", "  ");
        data.put("brak", null);
        for (int i = 0; i < 30; i++) {
            data.put(i + "k".repeat(100), "v".repeat(500));
        }

        ElevenLabsHandoffContext context = new ElevenLabsHandoffContext("r".repeat(900), "s".repeat(5000), data);

        assertThat(context.reason()).hasSize(500);
        assertThat(context.summary()).hasSize(2000);
        assertThat(context.collectedData()).hasSize(20).doesNotContainKeys("pusty", "brak");
        assertThat(context.collectedData()).allSatisfy((key, value) -> {
            assertThat(key.length()).isLessThanOrEqualTo(64);
            assertThat(value).hasSize(200);
        });
    }

    @Test
    @DisplayName("znaki odrzucane przez jsonb sa usuwane, pary surogatow nie sa rozcinane")
    void unsafeCharacters() {
        ElevenLabsHandoffContext context = new ElevenLabsHandoffContext(
                "a\u0000b\uD800c\nd", "x".repeat(1999) + "😀y", null);

        assertThat(context.reason()).isEqualTo("abc\nd");
        assertThat(context.summary()).endsWith("x😀").hasSize(2001);
        assertThat(context.collectedData()).isEmpty();
        assertThat(new ElevenLabsHandoffContext(null, null, null).reason()).isEmpty();
    }
}
