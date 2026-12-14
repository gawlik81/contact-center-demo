package com.contactcenter.domain.voicebot;

import com.contactcenter.domain.voicebot.VoicebotWebhookAuthenticator.PostCallVerifier;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("VoicebotWebhookAuthenticator: sekret narzedzia i podpis post-call per tenant (BE-325, BE-326)")
class VoicebotWebhookAuthenticatorTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final String SECRET_A = VoicebotToolSecrets.generate();
    private static final String SECRET_B = VoicebotToolSecrets.generate();
    private static final String OLD_SECRET_A = VoicebotToolSecrets.generate();
    private static final String WEBHOOK_A = "wsec_tenant_a";
    private static final String WEBHOOK_B = "wsec_tenant_b";
    private static final Instant T0 = Instant.parse("2026-12-10T12:00:00Z");
    private static final byte[] BODY = "{\"type\":\"post_call_transcription\"}".getBytes(StandardCharsets.UTF_8);

    private final VoicebotConfigProvider provider = mock(VoicebotConfigProvider.class);
    private final MutableClock clock = new MutableClock(T0);
    private final VoicebotKnownTenants knownTenants = mock(VoicebotKnownTenants.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private VoicebotWebhookAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        authenticator = new VoicebotWebhookAuthenticator(provider, knownTenants, meters, clock);
        when(knownTenants.presence(any())).thenReturn(VoicebotKnownTenants.Presence.PRESENT);
        register(config(TENANT_A, true, SECRET_A, WEBHOOK_A, null, null));
        register(config(TENANT_B, true, SECRET_B, WEBHOOK_B, null, null));
    }

    private void register(VoicebotRuntimeConfig config) {
        when(provider.find(config.tenantId())).thenReturn(Optional.of(config));
    }

    private static VoicebotRuntimeConfig config(UUID tenant, boolean enabled, String toolSecret, String webhookSecret,
                                                String previousSecret, Instant previousExpires) {
        return new VoicebotRuntimeConfig(tenant, VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, enabled,
                "agent_1", "api-key-value", webhookSecret,
                toolSecret == null ? null : VoicebotToolSecrets.sha256(toolSecret), T0.minusSeconds(3600),
                previousSecret == null ? null : VoicebotToolSecrets.sha256(previousSecret), previousExpires, null, 1L);
    }

    private static String sign(String secret, Instant at, byte[] body) throws Exception {
        long t = at.getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
        return "t=" + t + ",v0=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    // ------------------------------------------------------------------------------------------------ tool

    @Test
    @DisplayName("sekret tenanta A na adresie A: ok; ten sam sekret na adresie B (cudzy tenant): odrzucony")
    void secretIsBoundToTheTenantOfTheUrl() {
        assertThat(authenticator.authenticateTool(TENANT_A.toString(), SECRET_A)).isTrue();
        assertThat(authenticator.authenticateTool(TENANT_B.toString(), SECRET_A)).isFalse();
        assertThat(authenticator.authenticateTool(TENANT_B.toString(), SECRET_B)).isTrue();
    }

    @Test
    @DisplayName("okno przejsciowe: po rotacji dziala nowy i poprzedni; po oknie tylko nowy")
    void rotationWindow() {
        Instant until = T0.plus(Duration.ofHours(24));
        register(config(TENANT_A, true, SECRET_A, null, OLD_SECRET_A, until));

        assertThat(authenticator.authenticateTool(TENANT_A.toString(), SECRET_A)).isTrue();
        assertThat(authenticator.authenticateTool(TENANT_A.toString(), OLD_SECRET_A)).isTrue();

        clock.set(until.minusSeconds(1));
        assertThat(authenticator.authenticateTool(TENANT_A.toString(), OLD_SECRET_A)).isTrue();
        clock.set(until);
        assertThat(authenticator.authenticateTool(TENANT_A.toString(), OLD_SECRET_A)).isFalse();
        assertThat(authenticator.authenticateTool(TENANT_A.toString(), SECRET_A)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"wrong", " "})
    @DisplayName("brak lub zly sekret: odrzucony")
    void missingOrWrong(String presented) {
        assertThat(authenticator.authenticateTool(TENANT_A.toString(), presented)).isFalse();
    }

    @Test
    @DisplayName("zbyt dlugi naglowek (nawet z prefiksem poprawnego sekretu): odrzucony")
    void overlong() {
        assertThat(authenticator.authenticateTool(TENANT_A.toString(),
                SECRET_A + "x".repeat(VoicebotToolSecrets.MAX_PRESENTED_LENGTH))).isFalse();
    }

    @Test
    @DisplayName("nieznany tenant, brak konfiguracji, bez sekretu, zly format id: false, takze z POPRAWNYM sekretem innego tenanta")
    void uniformRejection() {
        UUID unknown = UUID.randomUUID();
        UUID noSecret = UUID.randomUUID();
        when(provider.find(unknown)).thenReturn(Optional.empty());
        register(config(noSecret, true, null, WEBHOOK_A, null, null));

        for (String url : new String[]{unknown.toString(), noSecret.toString(), "not-a-uuid", "",
                null, "0".repeat(36)}) {
            assertThat(authenticator.authenticateTool(url, SECRET_A)).as("url=%s", url).isFalse();
            assertThat(authenticator.authenticateTool(url, "")).as("url=%s", url).isFalse();
            assertThat(authenticator.authenticateTool(url, null)).as("url=%s", url).isFalse();
        }
        verify(provider, never()).find(null);
    }

    @Test
    @DisplayName("wylaczona konfiguracja: poprawny sekret dziala (rozmowy w toku koncza sie), zly/brak -> false")
    void disabledConfigurationStillAuthenticates() {
        UUID disabled = UUID.randomUUID();
        register(config(disabled, false, SECRET_A, WEBHOOK_A, null, null));

        assertThat(authenticator.authenticateTool(disabled.toString(), SECRET_A)).isTrue();
        assertThat(authenticator.authenticateTool(disabled.toString(), "wrong")).isFalse();
        assertThat(authenticator.authenticateTool(disabled.toString(), null)).isFalse();
    }

    @Test
    @DisplayName("w logach nie ma sekretu ani jego skrotu, tylko przyczyna")
    void noSecretInLogs(CapturedOutput output) {
        authenticator.authenticateTool(TENANT_A.toString(), "presented-wrong-secret-value");
        authenticator.authenticateTool(TENANT_A.toString(), SECRET_A);

        assertThat(output.getAll()).contains("missing or wrong tool secret")
                .doesNotContain("presented-wrong-secret-value").doesNotContain(SECRET_A)
                .doesNotContain(HexFormat.of().formatHex(VoicebotToolSecrets.sha256(SECRET_A)));
    }

    // ------------------------------------------------------------------------------------------------ unknown tenants

    @Test
    @DisplayName("zalew losowych UUID (ABSENT): zero zapytan o konfiguracje, a zimny tenant z poprawnym sekretem nadal sie uwierzytelnia")
    void floodOfUnknownIdsNeverLocksOutAKnownTenant() throws Exception {
        for (int i = 0; i < 2000; i++) {
            UUID random = UUID.randomUUID();
            when(knownTenants.presence(random)).thenReturn(VoicebotKnownTenants.Presence.ABSENT);
            assertThat(authenticator.authenticateTool(random.toString(), SECRET_A)).isFalse();
            assertThat(authenticator.postCallVerifier(random.toString()).verify("t=1,v0=00", BODY)).isFalse();
        }
        verify(provider, never()).find(org.mockito.ArgumentMatchers.argThat(id -> !id.equals(TENANT_A)
                && !id.equals(TENANT_B)));

        // TENANT_A has never authenticated on this instance (cold) and the "budget" of failures is huge: still works
        assertThat(authenticator.authenticateTool(TENANT_A.toString(), SECRET_A)).isTrue();
        assertThat(authenticator.postCallVerifier(TENANT_A.toString())
                .verify(signNow(WEBHOOK_A), BODY)).isTrue();
    }

    @Test
    @DisplayName("zestaw tenantow jeszcze niezaladowany (po restarcie, UNKNOWN): fail do bazy, nie do odrzucenia")
    void emptyKnownSetAfterRestartFallsBackToTheLookup() throws Exception {
        when(knownTenants.presence(any())).thenReturn(VoicebotKnownTenants.Presence.UNKNOWN);
        UUID unknown = UUID.randomUUID();
        when(provider.find(unknown)).thenReturn(Optional.empty());

        assertThat(authenticator.authenticateTool(TENANT_A.toString(), SECRET_A)).isTrue();
        assertThat(authenticator.postCallVerifier(TENANT_B.toString())
                .verify(sign(WEBHOOK_B, clock.instant(), BODY), BODY)).isTrue();
        assertThat(authenticator.authenticateTool(unknown.toString(), SECRET_A)).isFalse();
        verify(provider).find(unknown);
    }

    @Test
    @DisplayName("odrzucenia: licznik metryk dla kazdego, WARN raz na minute na klucz, z sparsowanym UUID, bez surowego segmentu")
    void rejectionsAreCountedAndTheWarnIsRateLimited(CapturedOutput output) {
        for (int i = 0; i < 5; i++) {
            authenticator.authenticateTool(TENANT_A.toString(), "wrong");
        }
        authenticator.authenticateTool("evil\nINJECTED", "wrong");
        authenticator.authenticateTool("evil\nINJECTED", "wrong");

        assertThat(meters.get("voicebot.webhook.auth.rejected").tags("route", "escalate", "reason", "wrong_secret")
                .counter().count()).isEqualTo(5.0);
        assertThat(meters.get("voicebot.webhook.auth.rejected").tags("route", "escalate", "reason", "unknown_tenant")
                .counter().count()).isEqualTo(2.0);
        assertThat(output.getAll().split("escalate rejected", -1).length - 1).isEqualTo(2);
        assertThat(output.getAll()).contains("tenant=" + TENANT_A).doesNotContain("INJECTED");
    }

    // ------------------------------------------------------------------------------------------------ post-call

    @Test
    @DisplayName("post-call: podpis sekretem tenanta A przechodzi na adresie A, na adresie B nie")
    void postCallSecretIsPerTenant() throws Exception {
        String header = sign(WEBHOOK_A, clock.instant(), BODY);

        assertThat(authenticator.postCallVerifier(TENANT_A.toString()).verify(header, BODY)).isTrue();
        assertThat(authenticator.postCallVerifier(TENANT_B.toString()).verify(header, BODY)).isFalse();
    }

    @Test
    @DisplayName("post-call: wylaczona konfiguracja nadal przyjmuje dostawy; brak sekretu webhooka = secretMissing")
    void postCallDisabledAndNoSecret() throws Exception {
        UUID disabled = UUID.randomUUID();
        UUID noSecret = UUID.randomUUID();
        register(config(disabled, false, SECRET_A, WEBHOOK_A, null, null));
        register(config(noSecret, true, SECRET_A, null, null, null));

        PostCallVerifier late = authenticator.postCallVerifier(disabled.toString());
        assertThat(late.secretMissing()).isFalse();
        assertThat(late.verify(sign(WEBHOOK_A, clock.instant(), BODY), BODY)).isTrue();

        PostCallVerifier missing = authenticator.postCallVerifier(noSecret.toString());
        assertThat(missing.secretMissing()).isTrue();
        assertThat(missing.verify(sign("anything", clock.instant(), BODY), BODY)).isFalse();
    }

    @Test
    @DisplayName("post-call: nieznany tenant, zly format id: nie secretMissing, odrzucone po pracy na atrapie")
    void postCallUnknownTenantLooksLikeBadSignature() throws Exception {
        UUID unknown = UUID.randomUUID();
        when(provider.find(unknown)).thenReturn(Optional.empty());
        String header = sign(WEBHOOK_A, clock.instant(), BODY);

        for (String url : new String[]{unknown.toString(), "junk", null}) {
            PostCallVerifier verifier = authenticator.postCallVerifier(url);
            assertThat(verifier.secretMissing()).isFalse();
            assertThat(verifier.headerAcceptable(header)).isTrue();
            assertThat(verifier.verify(header, BODY)).isFalse();
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"garbage", "t=abc,v0=00", "t=1700000000", "v0=00"})
    @DisplayName("post-call: zniekształcony lub brakujacy naglowek: headerAcceptable=false (body nieczytane)")
    void postCallMalformedHeader(String header) {
        assertThat(authenticator.postCallVerifier(TENANT_A.toString()).headerAcceptable(header)).isFalse();
    }

    @Test
    @DisplayName("post-call: stary (31 min) i przyszly (6 min) znacznik: odrzucone; 29 min: ok")
    void postCallTimestampWindow() throws Exception {
        PostCallVerifier verifier = authenticator.postCallVerifier(TENANT_A.toString());

        assertThat(verifier.headerAcceptable(sign(WEBHOOK_A, clock.instant().minus(Duration.ofMinutes(31)), BODY))).isFalse();
        assertThat(verifier.headerAcceptable(sign(WEBHOOK_A, clock.instant().plus(Duration.ofMinutes(6)), BODY))).isFalse();
        String fresh = sign(WEBHOOK_A, clock.instant().minus(Duration.ofMinutes(29)), BODY);
        assertThat(verifier.headerAcceptable(fresh)).isTrue();
        assertThat(verifier.verify(fresh, BODY)).isTrue();
    }

    @Test
    @DisplayName("post-call: verifier.toString i logi bez sekretu")
    void postCallNoSecretInLogs(CapturedOutput output) throws Exception {
        PostCallVerifier verifier = authenticator.postCallVerifier(TENANT_A.toString());

        assertThat(verifier.verify(sign("wsec_wrong_secret", clock.instant(), BODY), BODY)).isFalse();

        assertThat(verifier.toString()).doesNotContain(WEBHOOK_A);
        assertThat(output.getAll()).doesNotContain(WEBHOOK_A).doesNotContain("wsec_wrong_secret");
    }

    private String signNow(String secret) throws Exception {
        return sign(secret, clock.instant(), BODY);
    }

    /** Settable clock: the budget windows and the transition window are time-driven. */
    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        MutableClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
