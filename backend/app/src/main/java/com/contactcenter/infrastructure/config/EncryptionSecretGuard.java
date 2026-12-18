package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Base64;

/**
 * BE-375: on the {@code prod} profile the application does not start with a missing or public
 * {@code APP_ENCRYPTION_SECRET} ({@code application.yml} falls back to 32 zero bytes). A
 * {@link BeanFactoryPostProcessor}, so it fails before any bean exists: before Flyway and before anything is
 * encrypted or written.
 *
 * <p>{@code app.encryption.allow-default-key=true} lets the default key through with a warning. It exists only for the
 * local demo, which runs on the {@code prod} profile ({@code docker-compose.local-demo.yml}).
 */
@Slf4j
@Component
@Profile("prod")
class EncryptionSecretGuard implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String SECRET_PROPERTY = "app.encryption.secret";
    static final String ALLOW_DEFAULT_PROPERTY = "app.encryption.allow-default-key";

    /** The converters use the first 32 bytes of the decoded value. */
    private static final int KEY_LENGTH = 32;

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        byte[] key = decode(environment.getProperty(SECRET_PROPERTY, ""));
        if (!Arrays.equals(key, 0, KEY_LENGTH, new byte[KEY_LENGTH], 0, KEY_LENGTH)) {
            return;
        }
        if (environment.getProperty(ALLOW_DEFAULT_PROPERTY, Boolean.class, false)) {
            log.warn("[Encryption] The PUBLIC default key is in use ({}=true): stored secrets are NOT protected. "
                    + "Local demo only.", ALLOW_DEFAULT_PROPERTY);
            return;
        }
        throw refuse("is not set or is the public default key");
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
