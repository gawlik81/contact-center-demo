package com.contactcenter.infrastructure.config;

import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.support.JpaTestContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("BE-375/BE-382: prod refuses a missing or public encryption key")
class EncryptionSecretGuardTest {

    private static final String DEFAULT_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    private static final String EMAIL_KEY = "1".repeat(64);
    private static final String SOCIAL_KEY = "aB".repeat(32);

    /** BE-382: SHA-256 of the public social passphrase, i.e. the same AES key written as hex. */
    private static final String SOCIAL_DEFAULT_PASSPHRASE = "default-dev-key-change-in-prod-32b!";

    /** Refreshes a context holding the guard and one ordinary bean; returns whether that bean was created. */
    private static boolean start(String profile, String secret, boolean allowDefault, AtomicBoolean beanCreated) {
        return start(profile, secret, EMAIL_KEY, SOCIAL_KEY, allowDefault, beanCreated);
    }

    private static boolean start(String profile, String secret, String emailKey, String socialKey,
                                 boolean allowDefault, AtomicBoolean beanCreated) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            Map<String, Object> properties = new HashMap<>();
            if (secret != null) {
                properties.put(EncryptionSecretGuard.SECRET_PROPERTY, secret);
            }
            if (emailKey != null) {
                properties.put(EncryptionSecretGuard.EMAIL_KEY_PROPERTY, emailKey);
            }
            if (socialKey != null) {
                properties.put(EncryptionSecretGuard.SOCIAL_KEY_PROPERTY, socialKey);
            }
            properties.put(EncryptionSecretGuard.ALLOW_DEFAULT_PROPERTY, allowDefault);
            ctx.getEnvironment().setActiveProfiles(profile);
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("be375", properties));
            ctx.registerBean("writer", Object.class, () -> {
                beanCreated.set(true);
                return new Object();
            });
            ctx.register(EncryptionSecretGuard.class);
            ctx.refresh();
            return beanCreated.get();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {DEFAULT_KEY, "", "  ", "not base64 !!", "c2hvcnQ=",
            // longer than 32 bytes, but the 32 bytes that are used are the default ones
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    @DisplayName("prod: refused before any bean is created")
    void prodRefuses(String secret) {
        AtomicBoolean created = new AtomicBoolean();

        assertThatThrownBy(() -> start("prod", secret, false, created))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("APP_ENCRYPTION_SECRET");
        assertThat(created).isFalse();
    }

    @Test
    @DisplayName("prod: a missing property is refused; an own key starts")
    void prodMissingAndConfigured() {
        assertThatThrownBy(() -> start("prod", null, false, new AtomicBoolean()))
                .hasMessageContaining("APP_ENCRYPTION_SECRET");
        assertThat(start("prod", JpaTestContext.TEST_ENCRYPTION_SECRET, false, new AtomicBoolean())).isTrue();
    }

    @Test
    @DisplayName("local demo switch and non-prod profiles let the default key through")
    void defaultKeyAllowedOutsideStrictProd() {
        assertThat(start("prod", DEFAULT_KEY, true, new AtomicBoolean())).isTrue();
        assertThat(start("dev", DEFAULT_KEY, false, new AtomicBoolean())).isTrue();
        assertThat(start("test", DEFAULT_KEY, false, new AtomicBoolean())).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  ", "0000000000000000000000000000000000000000000000000000000000000000",
            "passphrase-of-the-operator", "abcd", "111111111111111111111111111111111111111111111111111111111111111g",
            "1111111111111111111111111111111111111111111111111111111111111111 "})
    @DisplayName("BE-382 prod: a missing, default or malformed e-mail or social key is refused before any bean")
    void prodRefusesEmailAndSocialKey(String key) {
        AtomicBoolean created = new AtomicBoolean();
        String app = JpaTestContext.TEST_ENCRYPTION_SECRET;

        assertThatThrownBy(() -> start("prod", app, key, SOCIAL_KEY, false, created))
                .isInstanceOf(IllegalStateException.class).hasMessageStartingWith("EMAIL_ENCRYPTION_KEY ");
        assertThatThrownBy(() -> start("prod", app, EMAIL_KEY, key, false, created))
                .isInstanceOf(IllegalStateException.class).hasMessageStartingWith("SOCIAL_TOKEN_ENCRYPTION_KEY ");
        assertThat(created).isFalse();
    }

    @Test
    @DisplayName("BE-382 prod: the public social passphrase and its SHA-256 hex form are refused")
    void prodRefusesPublicSocialKey() throws NoSuchAlgorithmException {
        String hashed = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(SOCIAL_DEFAULT_PASSPHRASE.getBytes(StandardCharsets.UTF_8)));

        for (String key : new String[] {SOCIAL_DEFAULT_PASSPHRASE, hashed, hashed.toUpperCase(Locale.ROOT)}) {
            assertThatThrownBy(() -> start("prod", JpaTestContext.TEST_ENCRYPTION_SECRET, EMAIL_KEY, key, false,
                    new AtomicBoolean()))
                    .hasMessageContaining("public default key");
        }
    }

    @Test
    @DisplayName("BE-382: the local demo switch and non-prod profiles do not require e-mail or social keys")
    void emailAndSocialKeysNotRequiredOutsideStrictProd() {
        assertThat(start("prod", DEFAULT_KEY, "0".repeat(64), SOCIAL_DEFAULT_PASSPHRASE, true,
                new AtomicBoolean())).isTrue();
        assertThat(start("prod", DEFAULT_KEY, null, "own passphrase", true, new AtomicBoolean())).isTrue();
        assertThat(start("dev", DEFAULT_KEY, null, null, false, new AtomicBoolean())).isTrue();
        assertThat(start("test", DEFAULT_KEY, null, null, false, new AtomicBoolean())).isTrue();
    }

    @Test
    @DisplayName("BE-382: with the application.yml fallbacks the real prod application does not start")
    void realApplicationRefusesDefaultEmailKey() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(ContactCenterApplication.class)
                .profiles("prod")
                .web(WebApplicationType.NONE)
                .run("--email.encryption-key=" + "0".repeat(64),
                        "--logging.file.name=target/encryption-guard-test.log"))
                .hasStackTraceContaining("EMAIL_ENCRYPTION_KEY is not set or is a public default key");
    }

    @Test
    @DisplayName("the guard is part of the real application: the prod start fails without touching the database")
    void realApplicationRefusesDefaultKey() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(ContactCenterApplication.class)
                .profiles("prod")
                .web(WebApplicationType.NONE)
                .run("--app.encryption.secret=" + DEFAULT_KEY,
                        "--logging.file.name=target/encryption-guard-test.log"))
                .hasStackTraceContaining("APP_ENCRYPTION_SECRET is not set or is the public default key");
    }
}
