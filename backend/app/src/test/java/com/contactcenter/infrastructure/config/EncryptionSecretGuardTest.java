package com.contactcenter.infrastructure.config;

import com.contactcenter.app.ContactCenterApplication;
import com.contactcenter.support.JpaTestContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("BE-375: prod refuses a missing or public APP_ENCRYPTION_SECRET")
class EncryptionSecretGuardTest {

    private static final String DEFAULT_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    /** Refreshes a context holding the guard and one ordinary bean; returns whether that bean was created. */
    private static boolean start(String profile, String secret, boolean allowDefault, AtomicBoolean beanCreated) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            Map<String, Object> properties = new HashMap<>();
            if (secret != null) {
                properties.put(EncryptionSecretGuard.SECRET_PROPERTY, secret);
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
