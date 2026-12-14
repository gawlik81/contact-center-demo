package com.contactcenter.infrastructure.websocket;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.domain.plugin.runtime.PluginSyncEnvelope;
import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.golden.GoldenJson;
import tools.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import tools.jackson.core.JacksonException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BE-277: golden JSON + HMAC known-answer tests of the Redis envelopes (BE-175 fan-out, BE-233/BE-249 session control,
 * BE-245 plugin sync; BE-242 signature).
 *
 * <p>Why: during a rolling deploy an instance on the new Jackson serialises an envelope that an instance on the old
 * Jackson parses (and vice versa). The signature covers {@code canonicalForSigning()} (fields in a fixed order), NOT
 * the JSON bytes, so what must stay stable is (a) the canonical text, (b) the fields recovered by {@code fromJson},
 * (c) the wire JSON the OLD instances produce must still parse into the same fields and verify. Each test pins one of
 * those, with a FIXED secret, FIXED clock and the signature literal frozen in the golden file.
 *
 * <p>ObjectMapper: the envelopes own a private static {@code JsonMappers.legacy()} (not the Spring bean), so the
 * production code path is exercised directly via {@code toJson()}/{@code fromJson()}.
 */
@DisplayName("Golden JSON - Redis cc:ws:* envelopes and HMAC (BE-277)")
class RedisEnvelopeGoldenJsonTest {

    private static final String FAKE_SECRET = "golden-test-fake-secret-0123456789-abcdef"; // >= 32 bytes, NOT a real secret
    private static final Instant NOW = Instant.parse("2026-11-04T10:15:30.123Z");
    private static final long TS = NOW.toEpochMilli();
    private static final String FANOUT_CHANNEL = "cc:ws:fanout:golden";
    private static final String CONTROL_CHANNEL = "cc:ws:session-control:golden";
    private static final String PLUGIN_CHANNEL = "cc:plugin:sync:golden";

    private static final UUID TENANT = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID AGENT = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID SID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    private static final UUID INSTALLATION = UUID.fromString("77777777-7777-4777-8777-777777777777");
    private static final UUID PLUGIN_VERSION = UUID.fromString("88888888-8888-4888-8888-888888888888");

    private static final ObjectMapper READER = JsonMappers.legacy();

    /** WS event JSON text as the messaging converter produces it; non-ASCII, quotes and '/' on purpose. */
    private static final String EVENT_JSON = "{\"eventType\":\"CONTACT_ASSIGNED\",\"tenantId\":\"" + TENANT
            + "\",\"payload\":{\"customerName\":\"Zażółć \\\"gęślą\\\" <jaźń> a/b\"},"
            + "\"timestamp\":\"2026-11-04T10:15:30.123456Z\"}";

    private final WebSocketChannelSigner signer = signer(FAKE_SECRET, null);

    private static WebSocketChannelSigner signer(String secret, String previous) {
        WebSocketHmacProperties props = new WebSocketHmacProperties();
        props.setSecret(secret);
        props.setPreviousSecret(previous);
        return new WebSocketChannelSigner(props, new SimpleMeterRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String stripEol(String text) {
        return text.replaceAll("\\R+$", "");
    }

    private static String canonicalJson(String canonical) throws Exception {
        return READER.writeValueAsString(Map.of("canonical", canonical));
    }

    // =========================================================================
    // Fan-out envelope (cc:ws:fanout)
    // =========================================================================

    private WebSocketFanoutEnvelope signedFanout() {
        WebSocketFanoutEnvelope unsigned = new WebSocketFanoutEnvelope(WebSocketFanoutEnvelope.VERSION,
                "instance-golden-01", "/topic/user/" + AGENT + "/events", TENANT, TS, EVENT_JSON);
        return unsigned.withSignature(signer.sign(FANOUT_CHANNEL, unsigned.canonicalForSigning()));
    }

    @Test
    @DisplayName("fan-out: canonical text that is HMAC-signed is unchanged (NUL-separated fixed field order)")
    void fanoutCanonicalForm() throws Exception {
        GoldenJson.assertMatchesExactly("redis/fanout-canonical.json", canonicalJson(signedFanout().canonicalForSigning()));
    }

    @Test
    @DisplayName("fan-out: wire JSON matches golden byte for byte (field order, escaping of non-ASCII/quotes/slash), incl. the frozen HMAC signature")
    void fanoutWireJson() {
        GoldenJson.assertMatchesExactly("redis/fanout-envelope.json", signedFanout().toJson());
    }

    @Test
    @DisplayName("fan-out: JSON written by the CURRENT version parses back to equal fields and still verifies (round trip)")
    void fanoutRoundTripVerifies() throws Exception {
        WebSocketFanoutEnvelope original = signedFanout();

        WebSocketFanoutEnvelope parsed = WebSocketFanoutEnvelope
                .fromJson(original.toJson().getBytes(StandardCharsets.UTF_8));

        assertThat(parsed).isEqualTo(original);
        assertThat(parsed.canonicalForSigning()).isEqualTo(original.canonicalForSigning());
        assertThat(signer.verify("fanout", FANOUT_CHANNEL, parsed.canonicalForSigning(), parsed.sig(), parsed.ts()))
                .isEqualTo(WebSocketChannelSigner.Verdict.ACCEPTED);
    }

    @Test
    @DisplayName("fan-out: the FROZEN golden bytes (as an old instance sent them) verify after deserialization")
    void fanoutGoldenBytesVerify() throws Exception {
        byte[] wire = stripEol(GoldenJson.read("redis/fanout-envelope.json")).getBytes(StandardCharsets.UTF_8);

        WebSocketFanoutEnvelope parsed = WebSocketFanoutEnvelope.fromJson(wire);

        assertThat(parsed.payload()).isEqualTo(EVENT_JSON);
        assertThat(parsed.tenantId()).isEqualTo(TENANT);
        assertThat(parsed.ts()).isEqualTo(TS);
        assertThat(signer.verify("fanout", FANOUT_CHANNEL, parsed.canonicalForSigning(), parsed.sig(), parsed.ts()))
                .as("signature of the golden envelope no longer verifies: rolling-deploy incompatibility")
                .isEqualTo(WebSocketChannelSigner.Verdict.ACCEPTED);
    }

    @Test
    @DisplayName("fan-out: a tampered payload or another channel is rejected (signature really covers them)")
    void fanoutTamperRejected() throws Exception {
        WebSocketFanoutEnvelope parsed = WebSocketFanoutEnvelope
                .fromJson(stripEol(GoldenJson.read("redis/fanout-envelope.json")).getBytes(StandardCharsets.UTF_8));
        WebSocketFanoutEnvelope tampered = new WebSocketFanoutEnvelope(parsed.v(), parsed.src(), parsed.dest(),
                parsed.tenantId(), parsed.ts(), parsed.payload() + " ", parsed.sig());

        assertThat(signer.verify("fanout", FANOUT_CHANNEL, tampered.canonicalForSigning(), tampered.sig(), tampered.ts()))
                .isEqualTo(WebSocketChannelSigner.Verdict.REJECTED_BAD);
        assertThat(signer.verify("fanout", "cc:ws:fanout:other", parsed.canonicalForSigning(), parsed.sig(), parsed.ts()))
                .isEqualTo(WebSocketChannelSigner.Verdict.REJECTED_BAD);
    }

    @Test
    @DisplayName("fan-out: unsigned envelope omits 'sig' (NON_NULL) and unknown fields from a newer sender are ignored")
    void fanoutUnsignedAndForwardCompatible() throws Exception {
        WebSocketFanoutEnvelope unsigned = new WebSocketFanoutEnvelope(1, "instance-golden-01", "/topic/x", TENANT, TS, "{}");

        assertThat(READER.readTree(unsigned.toJson()).has("sig")).isFalse();

        String futureWire = "{\"v\":1,\"src\":\"s\",\"dest\":\"/topic/x\",\"tenantId\":\"" + TENANT
                + "\",\"ts\":" + TS + ",\"payload\":\"{}\",\"newFieldFromFutureVersion\":{\"a\":1}}";
        WebSocketFanoutEnvelope parsed = WebSocketFanoutEnvelope.fromJson(futureWire.getBytes(StandardCharsets.UTF_8));
        assertThat(parsed.sig()).isNull();
        assertThat(parsed.dest()).isEqualTo("/topic/x");
    }

    // =========================================================================
    // Session-control envelope (cc:ws:session-control)
    // =========================================================================

    private WebSocketSessionControlEnvelope signedClose() {
        WebSocketSessionControlEnvelope unsigned = new WebSocketSessionControlEnvelope(1, "instance-golden-01",
                WebSocketSessionControlEnvelope.Type.CLOSE_SESSION, TENANT, AGENT, SID, SessionCloseReason.LOGOUT, TS,
                null);
        return unsigned.withSignature(signer.sign(CONTROL_CHANNEL, unsigned.canonicalForSigning()));
    }

    /** SUPER_ADMIN has no tenant and no sid: null tenantId/sid are WRITTEN as explicit JSON nulls today. */
    private WebSocketSessionControlEnvelope signedCloseUserWithoutTenant() {
        WebSocketSessionControlEnvelope unsigned = new WebSocketSessionControlEnvelope(1, "instance-golden-01",
                WebSocketSessionControlEnvelope.Type.CLOSE_USER, null, AGENT, SessionCloseReason.ROLE_CHANGED, TS);
        return unsigned.withSignature(signer.sign(CONTROL_CHANNEL, unsigned.canonicalForSigning()));
    }

    @Test
    @DisplayName("session-control: canonical signed text is unchanged (enums as names, UUIDs, ts)")
    void controlCanonicalForm() throws Exception {
        GoldenJson.assertMatchesExactly("redis/session-control-canonical.json",
                canonicalJson(signedClose().canonicalForSigning()));
    }

    @Test
    @DisplayName("session-control CLOSE_SESSION: wire JSON (byte for byte) matches golden with frozen signature")
    void controlWireJson() {
        GoldenJson.assertMatchesExactly("redis/session-control-close-session.json", signedClose().toJson());
    }

    @Test
    @DisplayName("session-control CLOSE_USER without tenant/sid: null fields are serialised as explicit nulls (only sig is NON_NULL)")
    void controlWireJsonWithNulls() {
        GoldenJson.assertMatchesExactly("redis/session-control-close-user-no-tenant.json",
                signedCloseUserWithoutTenant().toJson());
    }

    @Test
    @DisplayName("session-control: golden bytes deserialize to the same enum/UUID/long fields and the signature verifies")
    void controlRoundTripAndGoldenVerify() throws Exception {
        for (String name : new String[] {"redis/session-control-close-session.json",
                "redis/session-control-close-user-no-tenant.json"}) {
            WebSocketSessionControlEnvelope parsed = WebSocketSessionControlEnvelope
                    .fromJson(stripEol(GoldenJson.read(name)).getBytes(StandardCharsets.UTF_8));

            assertThat(parsed.isWellFormed()).as(name).isTrue();
            assertThat(parsed.ts()).isEqualTo(TS);
            assertThat(signer.verify("session-control", CONTROL_CHANNEL, parsed.canonicalForSigning(), parsed.sig(),
                    parsed.ts())).as(name).isEqualTo(WebSocketChannelSigner.Verdict.ACCEPTED);
            assertThat(WebSocketSessionControlEnvelope.fromJson(parsed.toJson().getBytes(StandardCharsets.UTF_8)))
                    .as(name + " round trip").isEqualTo(parsed);
        }
        WebSocketSessionControlEnvelope close = WebSocketSessionControlEnvelope
                .fromJson(stripEol(GoldenJson.read("redis/session-control-close-session.json"))
                        .getBytes(StandardCharsets.UTF_8));
        assertThat(close.type()).isEqualTo(WebSocketSessionControlEnvelope.Type.CLOSE_SESSION);
        assertThat(close.reason()).isEqualTo(SessionCloseReason.LOGOUT);
        assertThat(close.sid()).isEqualTo(SID);
    }

    @Test
    @DisplayName("session-control: unknown enum constant is a parse failure (counted as malformed by the receiver), not a silent null")
    void controlUnknownEnumFails() {
        String wire = "{\"v\":1,\"src\":\"s\",\"type\":\"CLOSE_EVERYTHING\",\"tenantId\":null,\"userId\":null,"
                + "\"sid\":null,\"reason\":\"LOGOUT\",\"ts\":1}";

        assertThatThrownBy(
                        () -> WebSocketSessionControlEnvelope.fromJson(wire.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(JacksonException.class);
    }

    // =========================================================================
    // Plugin-sync envelope (cc:plugin:sync, same signer)
    // =========================================================================

    private PluginSyncEnvelope signedPluginSync() {
        PluginSyncEnvelope unsigned = new PluginSyncEnvelope(1, "instance-golden-01",
                PluginSyncEnvelope.Type.VERSION_REVOKED, TENANT, INSTALLATION, null, TS);
        return unsigned.withSignature(signer.sign(PLUGIN_CHANNEL, unsigned.canonicalForSigning()));
    }

    @Test
    @DisplayName("plugin-sync: wire JSON (byte for byte) matches golden; null pluginVersionId stays an explicit null")
    void pluginSyncWireJson() {
        GoldenJson.assertMatchesExactly("redis/plugin-sync-envelope.json", signedPluginSync().toJson());
    }

    @Test
    @DisplayName("plugin-sync: golden bytes deserialize and the frozen signature verifies")
    void pluginSyncGoldenVerifies() throws Exception {
        PluginSyncEnvelope parsed = PluginSyncEnvelope
                .fromJson(stripEol(GoldenJson.read("redis/plugin-sync-envelope.json")).getBytes(StandardCharsets.UTF_8));

        assertThat(parsed.type()).isEqualTo(PluginSyncEnvelope.Type.VERSION_REVOKED);
        assertThat(parsed.pluginVersionId()).isNull();
        assertThat(signer.verify("plugin-sync", PLUGIN_CHANNEL, parsed.canonicalForSigning(), parsed.sig(), parsed.ts()))
                .isEqualTo(WebSocketChannelSigner.Verdict.ACCEPTED);
    }
}
