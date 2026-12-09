package com.contactcenter.domain.voicebot;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("BE-319: TenantVoicebotConfig - walidacja przed szyfrowaniem, rotacja, brak sekretów w toString")
class TenantVoicebotConfigTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final String API_KEY = "sk_live_SUPER_SECRET_KEY";
    private static final String WEBHOOK_SECRET = "wsec_SUPER_SECRET_WEBHOOK";

    private static byte[] digest(int fill) {
        byte[] d = new byte[32];
        java.util.Arrays.fill(d, (byte) fill);
        return d;
    }

    @Test
    @DisplayName("newFor: wyłączona, region US, ELEVENLABS, bez limitu, bez sekretów")
    void newConfigDefaults() {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);

        assertThat(c.getTenantId()).isEqualTo(TENANT);
        assertThat(c.isEnabled()).isFalse();
        assertThat(c.getRegion()).isEqualTo(VoicebotRegion.US);
        assertThat(c.getProvider()).isEqualTo(VoicebotProviderType.ELEVENLABS);
        assertThat(c.getMaxConcurrentCalls()).isNull();
        assertThat(c.getApiKey()).isNull();
        assertThat(c.getToolSecretSha256()).isNull();
        assertThatThrownBy(() -> TenantVoicebotConfig.newFor(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("puste/białe agentId, klucz API i sekret webhooka są odrzucane PRZED szyfrowaniem; null czyści")
    void blankSecretsRejected() {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);

        for (String blank : new String[]{"", "   ", "\t\n"}) {
            assertThatThrownBy(() -> c.setApiKey(blank)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> c.setWebhookSecret(blank)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> c.setAgentId(blank)).isInstanceOf(IllegalArgumentException.class);
        }
        c.setApiKey(" " + API_KEY + " ");
        assertThat(c.getApiKey()).isEqualTo(API_KEY);
        c.setApiKey(null);
        assertThat(c.getApiKey()).isNull();
    }

    @Test
    @DisplayName("assertNoBlankSecrets (PrePersist/PreUpdate) łapie pustą wartość wstawioną obejściem setterów")
    void lifecycleCallbackRejectsBlank() throws Exception {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);
        var field = TenantVoicebotConfig.class.getDeclaredField("apiKey");
        field.setAccessible(true);
        field.set(c, "  ");

        assertThatThrownBy(c::onCreate).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(c::onUpdate).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("PrePersist/PreUpdate ustawiają updatedAt aplikacyjnie; createdAt tylko raz")
    void timestampsSetByApplication() throws Exception {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);

        c.onCreate();
        Instant created = c.getCreatedAt();
        assertThat(created).isNotNull();
        assertThat(c.getUpdatedAt()).isEqualTo(created);

        Thread.sleep(5);
        c.onUpdate();
        assertThat(c.getCreatedAt()).isEqualTo(created);
        assertThat(c.getUpdatedAt()).isAfter(created);
    }

    @Test
    @DisplayName("limit: null = bez limitu, 0 = wstrzymany, ujemny odrzucony")
    void concurrentCallsLimit() {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);
        c.setMaxConcurrentCalls(0);
        assertThat(c.getMaxConcurrentCalls()).isZero();
        c.setMaxConcurrentCalls(null);
        assertThat(c.getMaxConcurrentCalls()).isNull();
        assertThatThrownBy(() -> c.setMaxConcurrentCalls(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("skrót tool secret musi mieć 32 bajty i iść w parze z datą; tablice kopiowane defensywnie")
    void toolSecretDigestRules() {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);

        assertThatThrownBy(() -> c.setToolSecret(new byte[16], Instant.now())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> c.setToolSecret(digest(1), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> c.setToolSecret(null, Instant.now())).isInstanceOf(IllegalArgumentException.class);

        byte[] source = digest(7);
        c.setToolSecret(source, Instant.now());
        source[0] = 99;
        assertThat(c.getToolSecretSha256()[0]).isEqualTo((byte) 7);
        c.getToolSecretSha256()[1] = 99;
        assertThat(c.getToolSecretSha256()[1]).isEqualTo((byte) 7);
    }

    @Test
    @DisplayName("rotacja: poprzedni skrót trafia do okna przejściowego, no-op odrzucony, wyzerowanie czyści okno")
    void rotation() {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);
        Instant t0 = Instant.parse("2026-12-09T10:00:00Z");

        c.rotateToolSecret(digest(1), t0, null);   // first secret: nothing to keep
        assertThat(c.getToolSecretPreviousSha256()).isNull();
        assertThat(c.getToolSecretPreviousExpiresAt()).isNull();

        Instant until = t0.plusSeconds(86_400);
        c.rotateToolSecret(digest(2), t0.plusSeconds(60), until);
        assertThat(c.getToolSecretSha256()).isEqualTo(digest(2));
        assertThat(c.getToolSecretPreviousSha256()).isEqualTo(digest(1));
        assertThat(c.getToolSecretPreviousExpiresAt()).isEqualTo(until);

        assertThatThrownBy(() -> c.rotateToolSecret(digest(2), t0, until)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> c.rotateToolSecret(digest(3), t0, null)).isInstanceOf(IllegalArgumentException.class);

        c.clearPreviousToolSecret();
        assertThat(c.getToolSecretPreviousSha256()).isNull();
        assertThat(c.getToolSecretPreviousExpiresAt()).isNull();
    }

    @Test
    @DisplayName("toString nie ujawnia kluczy, sekretów ani skrótów")
    void toStringHasNoSecrets() {
        TenantVoicebotConfig c = TenantVoicebotConfig.newFor(TENANT);
        c.setApiKey(API_KEY);
        c.setWebhookSecret(WEBHOOK_SECRET);
        c.setAgentId("agent_123");
        c.setToolSecret(digest(0x5A), Instant.now());

        String text = c.toString();

        assertThat(text).doesNotContain(API_KEY, WEBHOOK_SECRET, "agent_123", "5a5a");
        assertThat(text).contains(TENANT.toString());
    }
}
