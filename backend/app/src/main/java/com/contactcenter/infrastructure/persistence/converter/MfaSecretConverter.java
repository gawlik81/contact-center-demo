package com.contactcenter.infrastructure.persistence.converter;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * BE-375: converter of {@code app_user.mfa_secret}. It encrypts on write only: the entity attribute holds the value as
 * it is stored, and the seed is decrypted with {@link #reveal(String)} only where it is verified. A value that cannot
 * be decrypted therefore affects only that account's TOTP check, not every load of the user (lists, routing, admin MFA
 * reset).
 *
 * <p><strong>Write:</strong> a plaintext seed (at most {@value #LEGACY_PLAINTEXT_MAX_LENGTH} characters, from any
 * writer) is encrypted with {@link EncryptedStringConverter}; anything longer is already ciphertext and is written
 * unchanged, so saving a loaded entity never re-encrypts or damages it.
 *
 * <p><strong>Why the length is unambiguous:</strong> the column was {@code VARCHAR(32)} before V164 and generated seeds
 * have 32 characters, while the ciphertext of even an empty string has 40.
 */
@Component
@Converter(autoApply = false)
public class MfaSecretConverter implements AttributeConverter<String, String> {

    /** Width of {@code app_user.mfa_secret} before V164. */
    public static final int LEGACY_PLAINTEXT_MAX_LENGTH = 32;

    private final EncryptedStringConverter delegate;

    public MfaSecretConverter(@Value("${app.encryption.secret}") String base64Secret) {
        this.delegate = new EncryptedStringConverter(base64Secret);
    }

    /** Whether a value is a plaintext seed (written before encryption, or not yet written at all). */
    public static boolean isLegacyPlaintext(String value) {
        return value != null && value.length() <= LEGACY_PLAINTEXT_MAX_LENGTH;
    }

    @Override
    public String convertToDatabaseColumn(String attribute) {
        return isLegacyPlaintext(attribute) ? delegate.convertToDatabaseColumn(attribute) : attribute;
    }

    @Override
    public String convertToEntityAttribute(String dbData) {
        return dbData;
    }

    /**
     * The plaintext seed of a stored value. Plaintext left by an instance of the previous release is accepted.
     *
     * @throws IllegalStateException when ciphertext cannot be decrypted (wrong key or damaged value)
     */
    public String reveal(String stored) {
        return stored == null || isLegacyPlaintext(stored) ? stored : delegate.convertToEntityAttribute(stored);
    }
}
