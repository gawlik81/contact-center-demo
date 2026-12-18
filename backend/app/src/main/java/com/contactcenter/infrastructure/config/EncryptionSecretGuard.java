package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * BE-375, BE-382: on the {@code prod} profile the application does not start with a missing, public or malformed
 * encryption key: {@code APP_ENCRYPTION_SECRET}, {@code EMAIL_ENCRYPTION_KEY}, {@code SOCIAL_TOKEN_ENCRYPTION_KEY}
 * (all three have a public fallback in {@code application.yml}). A {@link BeanFactoryPostProcessor}, so it fails
 * before any bean exists: before Flyway and before anything is encrypted or written.
 *
 * <p>The e-mail and social keys are required even when no mailbox or social account is configured: there is no
 * installation-wide switch for either, and any tenant administrator can configure one at run time.
 *
 * <p>{@code app.encryption.allow-default-key=true} lets the public keys through with a warning. It exists only for the
 * local demo, which runs on the {@code prod} profile ({@code docker-compose.local-demo.yml}).
 */
@Slf4j
@Component
@Profile("prod")
class EncryptionSecretGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String SECRET_PROPERTY = "app.encryption.secret";
    static final String EMAIL_KEY_PROPERTY = "email.encryption-key";
    static final String SOCIAL_KEY_PROPERTY = "social.token-encryption-key";
    static final String ALLOW_DEFAULT_PROPERTY = "app.encryption.allow-default-key";

    /** The converters use the first 32 bytes of the decoded value. */
    private static final int KEY_LENGTH = 32;

    private static final Pattern HEX_KEY = Pattern.compile("[0-9a-fA-F]{64}");
    private static final String ZERO_HEX_KEY = "0".repeat(2 * KEY_LENGTH);
    private static final String SOCIAL_DEFAULT_PASSPHRASE = "default-dev-key-change-in-prod-32b!";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        boolean allowDefault = environment.getProperty(ALLOW_DEFAULT_PROPERTY, Boolean.class, false);
        checkAppSecret(allowDefault);
        checkHexKey(EMAIL_KEY_PROPERTY, "EMAIL_ENCRYPTION_KEY", Set.of(ZERO_HEX_KEY), allowDefault);
        // SocialTokenEncryptionService hashes a non-hex value with SHA-256, so the hash of the default is public too
        checkHexKey(SOCIAL_KEY_PROPERTY, "SOCIAL_TOKEN_ENCRYPTION_KEY",
                Set.of(ZERO_HEX_KEY, SOCIAL_DEFAULT_PASSPHRASE, sha256Hex(SOCIAL_DEFAULT_PASSPHRASE)), allowDefault);
    }

    private void checkAppSecret(boolean allowDefault) {
        byte[] key = decode(environment.getProperty(SECRET_PROPERTY, ""));
        if (!Arrays.equals(key, 0, KEY_LENGTH, new byte[KEY_LENGTH], 0, KEY_LENGTH)) {
            return;
        }
        if (allowDefault) {
            log.warn("[Encryption] The PUBLIC default key is in use ({}=true): stored secrets are NOT protected. "
                    + "Local demo only.", ALLOW_DEFAULT_PROPERTY);
            return;
        }
        throw refuse("is not set or is the public default key");
    }

    /**
     * Format of the e-mail and social keys: 64 hex characters. With the local demo switch nothing is refused here:
     * the demo keeps whatever the encryption services themselves accept.
     */
    private void checkHexKey(String property, String variable, Set<String> publicValues, boolean allowDefault) {
        String value = environment.getProperty(property, "");
        String problem = null;
        if (value.isBlank()) {
            problem = "is empty";
        } else if (publicValues.contains(value.toLowerCase(Locale.ROOT))) {
            problem = "is not set or is a public default key";
        } else if (!HEX_KEY.matcher(value).matches()) {
            problem = "is not 64 hex characters";
        }
        if (problem == null) {
            return;
        }
        if (allowDefault) {
            log.warn("[Encryption] {} {}: allowed only because {}=true. Local demo only.",
                    variable, problem, ALLOW_DEFAULT_PROPERTY);
            return;
        }
        throw new IllegalStateException(variable + " " + problem + ". The prod profile needs its own key (64 hex "
                + "characters), also when the feature is not used: generate one with `openssl rand -hex 32`, keep it "
                + "backed up and set it on every instance. If this installation has been running without its own key "
                + "or with a non-hex one, read DEPLOYMENT.md, section \"EMAIL_ENCRYPTION_KEY\", first.");
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static byte[] decode(String secret) {
        if (secret.isBlank()) {
            throw refuse("is empty");
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(secret.trim());
        } catch (IllegalArgumentException e) {
            throw refuse("is not valid Base64"); // no cause: its message quotes a character of the secret
        }
        if (key.length < KEY_LENGTH) {
            throw refuse("decodes to fewer than " + KEY_LENGTH + " bytes");
        }
        return key;
    }

    private static IllegalStateException refuse(String problem) {
        return new IllegalStateException("APP_ENCRYPTION_SECRET " + problem + ". The prod profile needs its own key: "
                + "generate one with `openssl rand -base64 32`, keep it backed up and set it on every instance. If this "
                + "installation has been running on the default key, read DEPLOYMENT.md, section "
                + "\"APP_ENCRYPTION_SECRET\", first.");
    }
}
