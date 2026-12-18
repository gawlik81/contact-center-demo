package com.contactcenter.infrastructure.persistence.converter;

import com.contactcenter.support.JpaTestContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("BE-375: MfaSecretConverter")
class MfaSecretConverterTest {

    private static final String SEED = "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP"; // 32 chars, the legacy maximum

    private final MfaSecretConverter converter = new MfaSecretConverter(JpaTestContext.TEST_ENCRYPTION_SECRET);

    @Test
    @DisplayName("a plaintext seed is written as EncryptedStringConverter ciphertext and revealed again")
    void encryptsOnWrite() {
        String stored = converter.convertToDatabaseColumn(SEED);

        assertThat(stored).doesNotContain(SEED).hasSizeGreaterThan(32);
        assertThat(new EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET).convertToEntityAttribute(stored))
                .isEqualTo(SEED);
        assertThat(converter.reveal(stored)).isEqualTo(SEED);
    }

    @Test
    @DisplayName("the entity attribute is the stored value; writing it back leaves it unchanged")
    void storedValuePassesThrough() {
        String stored = converter.convertToDatabaseColumn(SEED);
        String damaged = "A".repeat(80);

        assertThat(converter.convertToEntityAttribute(stored)).isEqualTo(stored);
        assertThat(converter.convertToDatabaseColumn(stored)).isEqualTo(stored);
        assertThat(converter.convertToEntityAttribute(damaged)).isEqualTo(damaged);
        assertThat(converter.convertToDatabaseColumn(damaged)).isEqualTo(damaged);
    }

    @Test
    @DisplayName("even the shortest ciphertext is longer than the legacy column")
    void shortestCiphertextIsNotMistakenForPlaintext() {
        assertThat(converter.convertToDatabaseColumn("")).hasSizeGreaterThan(MfaSecretConverter.LEGACY_PLAINTEXT_MAX_LENGTH);
    }

    @Test
    @DisplayName("legacy plaintext (<= 32 characters) and null are revealed as they are")
    void legacyPlaintext() {
        assertThat(converter.reveal(SEED)).isEqualTo(SEED);
        assertThat(converter.reveal(null)).isNull();
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
    }

    @Test
    @DisplayName("wrong key: reveal throws instead of returning the ciphertext as a seed")
    void wrongKeyThrows() {
        String stored = converter.convertToDatabaseColumn(SEED);
        MfaSecretConverter other = new MfaSecretConverter(
                Base64.getEncoder().encodeToString("another-key-another-key-another!".getBytes()));

        assertThatThrownBy(() -> other.reveal(stored)).isInstanceOf(IllegalStateException.class);
    }
}
