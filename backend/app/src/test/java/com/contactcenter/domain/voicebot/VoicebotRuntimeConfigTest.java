package com.contactcenter.domain.voicebot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-319: VoicebotRuntimeConfig - kompletność, okno rotacji, brak sekretów w toString")
class VoicebotRuntimeConfigTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");

    private static byte[] digest(int fill) {
        byte[] d = new byte[32];
        java.util.Arrays.fill(d, (byte) fill);
        return d;
    }

    private static VoicebotRuntimeConfig config(String agent, String key, String webhook, byte[] current,
                                                byte[] previous, Instant previousUntil) {
        return new VoicebotRuntimeConfig(TENANT, VoicebotProviderType.ELEVENLABS, VoicebotRegion.EU, true, agent, key,
                webhook, current, NOW, previous, previousUntil, 3, 7L);
    }

    @Test
    @DisplayName("isComplete wymaga agenta, klucza i tool secret; sekret webhooka NIE jest wymagany")
    void completeness() {
        assertThat(config("agent", "key", null, digest(1), null, null).isComplete()).isTrue();
        assertThat(config("agent", "key", "whsec", digest(1), null, null).isComplete()).isTrue();
        assertThat(config(null, "key", null, digest(1), null, null).isComplete()).isFalse();
        assertThat(config(" ", "key", null, digest(1), null, null).isComplete()).isFalse();
        assertThat(config("agent", null, null, digest(1), null, null).isComplete()).isFalse();
        assertThat(config("agent", "", null, digest(1), null, null).isComplete()).isFalse();
        assertThat(config("agent", "key", "whsec", null, null, null).isComplete()).isFalse();
    }

    @Test
    @DisplayName("hasWebhookSecret")
    void webhookSecretPresence() {
        assertThat(config("a", "k", "s", digest(1), null, null).hasWebhookSecret()).isTrue();
        assertThat(config("a", "k", null, digest(1), null, null).hasWebhookSecret()).isFalse();
        assertThat(config("a", "k", "  ", digest(1), null, null).hasWebhookSecret()).isFalse();
    }

    @Test
    @DisplayName("acceptedToolSecretDigests: aktualny zawsze, poprzedni tylko w oknie (granica wyłączna)")
    void transitionWindow() {
        Instant until = NOW.plusSeconds(3600);
        VoicebotRuntimeConfig c = config("a", "k", null, digest(2), digest(1), until);

        assertThat(c.acceptedToolSecretDigests(NOW)).containsExactly(digest(2), digest(1));
        assertThat(c.acceptedToolSecretDigests(until.minusMillis(1))).hasSize(2);
        assertThat(c.acceptedToolSecretDigests(until)).containsExactly(digest(2));
        assertThat(c.acceptedToolSecretDigests(until.plusSeconds(1))).containsExactly(digest(2));
        assertThat(config("a", "k", null, null, null, null).acceptedToolSecretDigests(NOW)).isEmpty();
    }

    @Test
    @DisplayName("tablice skrótów są kopiowane przy tworzeniu i przy odczycie")
    void digestsAreDefensivelyCopied() {
        byte[] source = digest(4);
        VoicebotRuntimeConfig c = config("a", "k", null, source, null, null);
        source[0] = 9;
        c.toolSecretSha256()[1] = 9;

        assertThat(c.toolSecretSha256()).isEqualTo(digest(4));
    }

    @Test
    @DisplayName("toString nie ujawnia agenta, klucza, sekretu webhooka ani skrótów")
    void toStringHasNoSecrets() {
        String text = config("agent_ABC123", "sk_SECRETKEY", "wsec_SECRET", digest(0x5A), digest(0x6B), NOW).toString();

        assertThat(text).doesNotContain("agent_ABC123", "sk_SECRETKEY", "wsec_SECRET", "5a5a", "6b6b", "[B@");
        assertThat(text).contains(TENANT.toString(), "region=EU", "enabled=true", "complete=true");
    }

    @Test
    @DisplayName("S2: serializacja Jacksona nie wypisuje klucza, sekretu webhooka ani skrótów")
    void jsonSerializationHasNoSecrets() throws Exception {
        VoicebotRuntimeConfig c = config("agent_ABC123", "sk_SECRETKEY", "wsec_SECRET", digest(0x5A), digest(0x6B), NOW);

        String json = tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(c);

        assertThat(json).doesNotContain("sk_SECRETKEY", "wsec_SECRET", "apiKey", "webhookSecret", "toolSecretSha256",
                "toolSecretPreviousSha256", "WlpaW", "a2tr");
        assertThat(json).contains("tenantId", "region");
        String legacy = com.contactcenter.infrastructure.json.JsonMappers.legacy().writeValueAsString(c);
        assertThat(legacy).doesNotContain("sk_SECRETKEY", "wsec_SECRET", "apiKey", "webhookSecret", "toolSecretSha256");
    }
}
