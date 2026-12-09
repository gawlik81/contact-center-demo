package com.contactcenter.domain.voicebot.elevenlabs;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Podpis ElevenLabs-Signature (BE-307)")
class ElevenLabsWebhookSignatureTest {

    /** Computed outside this code, with the formula of the official Python SDK. */
    private static final String VECTOR = "774b8d71d50536e31779f26ee2ff5daf64adc89ba53903bf1e7f231e2b1ed7c1";
    private static final String HEADER = "t=1700000000,v0=" + VECTOR;
    private static final byte[] BODY = "{\"a\":\"żółć\"}".getBytes(StandardCharsets.UTF_8);
    private static final Instant SIGNED_AT = Instant.ofEpochSecond(1_700_000_000);

    private static ElevenLabsWebhookSignature signature(String secret) {
        ElevenLabsPocProperties properties = new ElevenLabsPocProperties();
        properties.setWebhookSecret(secret);
        return new ElevenLabsWebhookSignature(properties);
    }

    @Test
    @DisplayName("wektor z SDK przechodzi; kolejnosc pol, spacje i dodatkowy podpis nie przeszkadzaja")
    void valid() {
        ElevenLabsWebhookSignature signature = signature(" wsec_test_secret\n");

        assertThat(signature.isValid(HEADER, BODY, SIGNED_AT)).isTrue();
        assertThat(signature.isValid("v0=" + VECTOR + ", t=1700000000", BODY, SIGNED_AT)).isTrue();
        assertThat(signature.isValid("t=1700000000,v0=00,v0=" + VECTOR, BODY, SIGNED_AT)).isTrue();
    }

    @Test
    @DisplayName("zmienione body, inny sekret lub inny znacznik: odrzucone")
    void tampered() {
        byte[] changed = "{\"a\":\"żółć\"} ".getBytes(StandardCharsets.UTF_8);

        assertThat(signature("wsec_test_secret").isValid(HEADER, changed, SIGNED_AT)).isFalse();
        assertThat(signature("wsec_other").isValid(HEADER, BODY, SIGNED_AT)).isFalse();
        assertThat(signature("wsec_test_secret")
                .isValid("t=1700000001,v0=" + VECTOR, BODY, SIGNED_AT)).isFalse();
    }

    @Test
    @DisplayName("okno czasowe: 30 minut wstecz, 5 minut w przod")
    void window() {
        ElevenLabsWebhookSignature signature = signature("wsec_test_secret");

        assertThat(signature.isValid(HEADER, BODY, SIGNED_AT.plusSeconds(30 * 60))).isTrue();
        assertThat(signature.isValid(HEADER, BODY, SIGNED_AT.plusSeconds(30 * 60 + 1))).isFalse();
        assertThat(signature.isValid(HEADER, BODY, SIGNED_AT.minusSeconds(5 * 60))).isTrue();
        assertThat(signature.isValid(HEADER, BODY, SIGNED_AT.minusSeconds(5 * 60 + 1))).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"garbage", "t=1700000000", "v0=" + VECTOR, "t=abc,v0=" + VECTOR,
            "t=99999999999999999999,v0=" + VECTOR, "t=1700000000,v1=" + VECTOR, "t=1700000000,v0="})
    @DisplayName("bledny naglowek: odrzucony bez wyjatku")
    void malformed(String header) {
        assertThat(signature("wsec_test_secret").isValid(header, BODY, SIGNED_AT)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    @DisplayName("brak sekretu: nieskonfigurowany i nic nie przechodzi")
    void notConfigured(String secret) {
        ElevenLabsWebhookSignature signature = signature(secret);

        assertThat(signature.isConfigured()).isFalse();
        assertThat(signature.isValid(HEADER, BODY, SIGNED_AT)).isFalse();
    }
}
