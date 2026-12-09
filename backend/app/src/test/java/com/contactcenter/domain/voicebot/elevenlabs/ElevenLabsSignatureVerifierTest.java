package com.contactcenter.domain.voicebot.elevenlabs;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@DisplayName("ElevenLabsSignatureVerifier: sekret per wywolanie (BE-326)")
class ElevenLabsSignatureVerifierTest {

    /** Same vector as ElevenLabsWebhookSignatureTest: computed outside this code with the formula of the Python SDK. */
    private static final String VECTOR = "774b8d71d50536e31779f26ee2ff5daf64adc89ba53903bf1e7f231e2b1ed7c1";
    private static final String HEADER = "t=1700000000,v0=" + VECTOR;
    private static final byte[] BODY = "{\"a\":\"żółć\"}".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.ofEpochSecond(1_700_000_000);

    @Test
    @DisplayName("wektor z SDK przechodzi sekretem tenanta; inny sekret (tenant B) nie")
    void secretIsPerCall() {
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", HEADER, BODY, NOW)).isTrue();
        assertThat(ElevenLabsSignatureVerifier.isValid(" wsec_test_secret\n", HEADER, BODY, NOW)).isTrue();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_of_tenant_b", HEADER, BODY, NOW)).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("brak sekretu nigdy nie waliduje")
    void blankSecret(String secret) {
        assertThat(ElevenLabsSignatureVerifier.isValid(secret, HEADER, BODY, NOW)).isFalse();
    }

    @Test
    @DisplayName("okno czasowe 30 min wstecz / 5 min w przod: stare i przyszle znaczniki odrzucone")
    void window() {
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", HEADER, BODY, NOW.plusSeconds(1800))).isTrue();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", HEADER, BODY, NOW.plusSeconds(1801))).isFalse();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", HEADER, BODY, NOW.minusSeconds(300))).isTrue();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", HEADER, BODY, NOW.minusSeconds(301))).isFalse();
        assertThat(ElevenLabsSignatureVerifier.hasAcceptableHeader(HEADER, NOW.plusSeconds(1801))).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"garbage", "t=1700000000", "v0=" + VECTOR, "t=abc,v0=" + VECTOR, "t=,v0=" + VECTOR,
            "t=-1,v0=" + VECTOR, "t=1700000000,v0=", "t=1700000000,v1=" + VECTOR, "t=1234567890123,v0=" + VECTOR,
            ",,,", "t=1700000000;v0=" + VECTOR})
    @DisplayName("zniekształcony naglowek: odrzucony, bez wyjatku")
    void malformedHeader(String header) {
        assertThat(ElevenLabsSignatureVerifier.hasAcceptableHeader(header, NOW)).isFalse();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", header, BODY, NOW)).isFalse();
        assertThatCode(() -> ElevenLabsSignatureVerifier.dummyWork(header, BODY, NOW)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("zmienione body lub znacznik: odrzucone")
    void tampered() {
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", HEADER,
                "{}".getBytes(StandardCharsets.UTF_8), NOW)).isFalse();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", "t=1700000001,v0=" + VECTOR, BODY,
                NOW)).isFalse();
    }

    @Test
    @DisplayName("wiele v0: poprawna jako druga i ostatnia przechodzi, zadna poprawna nie")
    void multipleSignatures() {
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", "t=1700000000,v0=00,v0=" + VECTOR, BODY, NOW))
                .isTrue();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret",
                "t=1700000000,v0=00,v0=11,v0=" + VECTOR, BODY, NOW)).isTrue();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret", "t=1700000000,v0=00,v0=11", BODY, NOW))
                .isFalse();
    }

    @Test
    @DisplayName("hex wielkimi literami odrzucony (oczekiwany maly, jak w SDK)")
    void uppercaseHexIsRejected() {
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret",
                "t=1700000000,v0=" + VECTOR.toUpperCase(), BODY, NOW)).isFalse();
    }

    @Test
    @DisplayName("zdublowane t=: liczy sie ostatnie, podpis musi byc z TEGO znacznika")
    void duplicateTimestampLastWins() {
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret",
                "t=1699999999,t=1700000000,v0=" + VECTOR, BODY, NOW)).isTrue();
        assertThat(ElevenLabsSignatureVerifier.isValid("wsec_test_secret",
                "t=1700000000,t=1699999999,v0=" + VECTOR, BODY, NOW)).isFalse();
    }
}
