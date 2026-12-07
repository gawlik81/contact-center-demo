package com.contactcenter.domain.social;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("MetaSignatureVerifier - X-Hub-Signature-256 (BE-299)")
class MetaSignatureVerifierTest {

    private static final String SECRET = "app-secret-123";
    private static final byte[] BODY = "{\"object\":\"page\",\"entry\":[{\"id\":\"1\"}]}".getBytes(StandardCharsets.UTF_8);

    @Test
    @DisplayName("known vector (RFC 4231 style, independently computed) verifies")
    void knownVector() {
        // HMAC-SHA256(key="key", "The quick brown fox jumps over the lazy dog")
        String header = "sha256=f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8";
        assertThat(MetaSignatureVerifier.isValid(header,
                "The quick brown fox jumps over the lazy dog".getBytes(StandardCharsets.UTF_8), "key")).isTrue();
    }

    @Test
    @DisplayName("valid signature -> true; upper-case hex is also accepted")
    void valid() {
        String header = MetaSignatureVerifier.computeHeader(BODY, SECRET);
        assertThat(MetaSignatureVerifier.isValid(header, BODY, SECRET)).isTrue();
        assertThat(MetaSignatureVerifier.isValid("sha256=" + header.substring(7).toUpperCase(), BODY, SECRET)).isTrue();
    }

    @Test
    @DisplayName("wrong secret -> false")
    void wrongSecret() {
        assertThat(MetaSignatureVerifier.isValid(MetaSignatureVerifier.computeHeader(BODY, "other"), BODY, SECRET)).isFalse();
    }

    @Test
    @DisplayName("body changed by one byte -> false")
    void bodyChangedByOneByte() {
        String header = MetaSignatureVerifier.computeHeader(BODY, SECRET);
        byte[] tampered = BODY.clone();
        tampered[tampered.length / 2] ^= 0x01;
        assertThat(MetaSignatureVerifier.isValid(header, tampered, SECRET)).isFalse();
    }

    @Test
    @DisplayName("missing header / null inputs / empty secret -> false")
    void missingInputs() {
        assertThat(MetaSignatureVerifier.isValid(null, BODY, SECRET)).isFalse();
        assertThat(MetaSignatureVerifier.isValid("", BODY, SECRET)).isFalse();
        assertThat(MetaSignatureVerifier.isValid("sha256=aa", null, SECRET)).isFalse();
        assertThat(MetaSignatureVerifier.isValid(MetaSignatureVerifier.computeHeader(BODY, SECRET), BODY, null)).isFalse();
        assertThat(MetaSignatureVerifier.isValid(MetaSignatureVerifier.computeHeader(BODY, SECRET), BODY, "")).isFalse();
    }

    @Test
    @DisplayName("wrong prefix (sha1=, no prefix) -> false")
    void wrongPrefix() {
        String hex = MetaSignatureVerifier.computeHeader(BODY, SECRET).substring(7);
        assertThat(MetaSignatureVerifier.isValid("sha1=" + hex, BODY, SECRET)).isFalse();
        assertThat(MetaSignatureVerifier.isValid(hex, BODY, SECRET)).isFalse();
        assertThat(MetaSignatureVerifier.isValid("SHA256=" + hex, BODY, SECRET)).isFalse();
    }

    @Test
    @DisplayName("malformed hex / odd length / truncated -> false, never throws")
    void malformedHex() {
        assertThat(MetaSignatureVerifier.isValid("sha256=zz", BODY, SECRET)).isFalse();
        assertThat(MetaSignatureVerifier.isValid("sha256=abc", BODY, SECRET)).isFalse();
        assertThat(MetaSignatureVerifier.isValid("sha256=", BODY, SECRET)).isFalse();
        String header = MetaSignatureVerifier.computeHeader(BODY, SECRET);
        assertThat(MetaSignatureVerifier.isValid(header.substring(0, header.length() - 2), BODY, SECRET)).isFalse();
    }

    @Test
    @DisplayName("constant-time path: secretsEqual compares digests (equal / different / different length / null)")
    void secretsEqualConstantTimePath() {
        assertThat(MetaSignatureVerifier.secretsEqual("token", "token")).isTrue();
        assertThat(MetaSignatureVerifier.secretsEqual("token", "tokeN")).isFalse();
        assertThat(MetaSignatureVerifier.secretsEqual("token", "token-longer")).isFalse();
        assertThat(MetaSignatureVerifier.secretsEqual(null, "token")).isFalse();
    }

    @Test
    @DisplayName("hasValidFormat: exactly sha256= + 64 hex chars")
    void headerFormat() {
        String good = MetaSignatureVerifier.computeHeader(BODY, SECRET);
        assertThat(MetaSignatureVerifier.hasValidFormat(good)).isTrue();
        assertThat(MetaSignatureVerifier.hasValidFormat(null)).isFalse();
        assertThat(MetaSignatureVerifier.hasValidFormat("")).isFalse();
        assertThat(MetaSignatureVerifier.hasValidFormat(good.substring(0, good.length() - 2))).isFalse(); // too short
        assertThat(MetaSignatureVerifier.hasValidFormat(good + "00")).isFalse(); // too long
        assertThat(MetaSignatureVerifier.hasValidFormat("sha256=" + "z".repeat(64))).isFalse(); // non-hex
        assertThat(MetaSignatureVerifier.hasValidFormat("sha1=" + good.substring(7))).isFalse();
        assertThat(MetaSignatureVerifier.hasValidFormat(good + "\n")).isFalse();
    }

    @Test
    @DisplayName("sanitizeForLog: control chars (CR/LF) neutralised, long values truncated")
    void sanitize() {
        String s = MetaSignatureVerifier.sanitizeForLog("abc\r\n[FAKE] ERROR forged\u0000x");
        assertThat(s).doesNotContain("\r").doesNotContain("\n").doesNotContain("\u0000").startsWith("abc??[FAKE]");
        assertThat(MetaSignatureVerifier.sanitizeForLog("x".repeat(500))).hasSize(67).endsWith("...");
        assertThat(MetaSignatureVerifier.sanitizeForLog(null)).isEqualTo("null");
    }
}
