package com.contactcenter.domain.social;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-382: converting a non-hex social key to the hex format prod requires")
class SocialTokenKeyConversionTest {

    @Test
    @DisplayName("the SHA-256 hex of a passphrase decrypts what the passphrase encrypted (DEPLOYMENT.md)")
    void sha256HexOfPassphraseIsTheSameKey() throws NoSuchAlgorithmException {
        String passphrase = "operator own passphrase, not hex";
        String hex = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(passphrase.getBytes(StandardCharsets.UTF_8)));

        byte[] stored = new SocialTokenEncryptionService(passphrase).encrypt("page-access-token");

        assertThat(new SocialTokenEncryptionService(hex).decrypt(stored)).isEqualTo("page-access-token");
    }
}
