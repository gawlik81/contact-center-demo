package com.contactcenter.domain.voicebot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-322: VoicebotToolSecrets (generowanie, skrót, weryfikacja w stałym czasie)")
class VoicebotToolSecretsTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    private static VoicebotRuntimeConfig config(String current, String previous, Instant previousUntil) {
        return new VoicebotRuntimeConfig(UUID.randomUUID(), VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, true,
                "agent_1", "key", null,
                current == null ? null : VoicebotToolSecrets.sha256(current), NOW.minus(Duration.ofHours(1)),
                previous == null ? null : VoicebotToolSecrets.sha256(previous), previousUntil, null, 1L);
    }

    @Test
    @DisplayName("generate: 64 znaki hex ASCII bez spacji (>= 32), unikalne")
    void generatedFormat() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String secret = VoicebotToolSecrets.generate();
            assertThat(secret).hasSize(64).matches(Pattern.compile("[0-9a-f]{64}"));
            seen.add(secret);
        }
        assertThat(seen).hasSize(200);
    }

    @Test
    @DisplayName("sha256: znany wektor testowy (\"abc\") i 32 bajty")
    void knownVector() {
        byte[] d = VoicebotToolSecrets.sha256("abc");
        assertThat(d).hasSize(32);
        assertThat(java.util.HexFormat.of().formatHex(d))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    @DisplayName("matches: aktualny sekret tak, obcy nie")
    void currentMatches() {
        String secret = VoicebotToolSecrets.generate();
        VoicebotRuntimeConfig c = config(secret, null, null);

        assertThat(VoicebotToolSecrets.matches(c, secret, NOW)).isTrue();
        assertThat(VoicebotToolSecrets.matches(c, VoicebotToolSecrets.generate(), NOW)).isFalse();
        assertThat(VoicebotToolSecrets.matches(c, secret + "x", NOW)).isFalse();
        assertThat(VoicebotToolSecrets.matches(c, secret.toUpperCase(), NOW)).isFalse();
    }

    @Test
    @DisplayName("okno przejściowe: poprzedni ważny PRZED końcem okna, od końca (włącznie) już nie")
    void previousOnlyInsideWindow() {
        String oldSecret = VoicebotToolSecrets.generate();
        String newSecret = VoicebotToolSecrets.generate();
        Instant until = NOW.plus(Duration.ofHours(24));
        VoicebotRuntimeConfig c = config(newSecret, oldSecret, until);

        assertThat(VoicebotToolSecrets.matches(c, newSecret, NOW)).isTrue();
        assertThat(VoicebotToolSecrets.matches(c, oldSecret, NOW)).isTrue();
        assertThat(VoicebotToolSecrets.matches(c, oldSecret, until.minusMillis(1))).isTrue();
        assertThat(VoicebotToolSecrets.matches(c, oldSecret, until)).isFalse();
        assertThat(VoicebotToolSecrets.matches(c, oldSecret, until.plusSeconds(1))).isFalse();
        assertThat(VoicebotToolSecrets.matches(c, newSecret, until.plusSeconds(1))).isTrue();
    }

    @Test
    @DisplayName("null / puste / zbyt długie / brak sekretu w konfiguracji -> false")
    void degenerateInput() {
        String secret = VoicebotToolSecrets.generate();
        VoicebotRuntimeConfig c = config(secret, null, null);

        assertThat(VoicebotToolSecrets.matches(c, null, NOW)).isFalse();
        assertThat(VoicebotToolSecrets.matches(c, "", NOW)).isFalse();
        assertThat(VoicebotToolSecrets.matches(c, "x".repeat(VoicebotToolSecrets.MAX_PRESENTED_LENGTH + 1), NOW)).isFalse();
        assertThat(VoicebotToolSecrets.matches(null, secret, NOW)).isFalse();
        assertThat(VoicebotToolSecrets.matches(config(null, null, null), secret, NOW)).isFalse();
    }

    @Test
    @DisplayName("matchesAny: trafienie na pierwszym i drugim skrócie, brak trafienia i pusta lista = false (brak wczesnego wyjścia wynika z kodu, nie z testu)")
    void matchesAnyChecksAll() {
        byte[] a = VoicebotToolSecrets.sha256("a");
        byte[] b = VoicebotToolSecrets.sha256("b");

        assertThat(VoicebotToolSecrets.matchesAny(List.of(a, b), a)).isTrue();
        assertThat(VoicebotToolSecrets.matchesAny(List.of(a, b), b)).isTrue();
        assertThat(VoicebotToolSecrets.matchesAny(List.of(a, b), VoicebotToolSecrets.sha256("c"))).isFalse();
        assertThat(VoicebotToolSecrets.matchesAny(List.of(), a)).isFalse();
    }
}
