package com.contactcenter.infrastructure.config;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("BE-386: prod refuses a missing, public or short TELEPHONY_WEBHOOK_SECRET")
class TelephonyWebhookSecretGuardTest {

    private static final String OWN_SECRET = "9f2c4a7e1b3d5f60a8c2e4b6d8f01a3c5e7092b4d6f8a0c2e4b6d8f0a1c3e5b7";

    /** Refreshes a context holding the guard and one ordinary bean; returns whether that bean was created. */
    private static boolean start(String profile, String secret, boolean allowDefault, AtomicBoolean beanCreated) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            Map<String, Object> properties = new HashMap<>();
            if (secret != null) {
                properties.put(TelephonyWebhookSecretGuard.SECRET_PROPERTY, secret);
            }
            properties.put(TelephonyWebhookSecretGuard.ALLOW_DEFAULT_PROPERTY, allowDefault);
            ctx.getEnvironment().setActiveProfiles(profile);
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("be386", properties));
            ctx.registerBean("writer", Object.class, () -> {
                beanCreated.set(true);
                return new Object();
            });
            ctx.register(TelephonyWebhookSecretGuard.class);
            ctx.refresh();
            return beanCreated.get();
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "dev-secret", "  dev-secret  ", "short", "0123456789012345678901234567890"})
    @DisplayName("prod: a missing, empty, default or short secret is refused before any bean is created")
    void prodRefuses(String secret) {
        AtomicBoolean created = new AtomicBoolean();

        assertThatThrownBy(() -> start("prod", secret, false, created))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("TELEPHONY_WEBHOOK_SECRET ")
                .hasMessageContaining("DEPLOYMENT.md");
        assertThat(created).isFalse();
    }

    @Test
    @DisplayName("prod: the refusal never contains the configured value")
    void messageDoesNotLeakValue() {
        String leaky = "leaky-short-value";

        assertThatThrownBy(() -> start("prod", leaky, false, new AtomicBoolean()))
                .hasMessageNotContaining(leaky);
    }

    @Test
    @DisplayName("prod: an own secret of the minimum length or more starts")
    void prodOwnSecretStarts() {
        assertThat(start("prod", OWN_SECRET, false, new AtomicBoolean())).isTrue();
        assertThat(start("prod", "x".repeat(TelephonyWebhookSecretGuard.MIN_LENGTH), false, new AtomicBoolean()))
                .isTrue();
    }

    @Test
    @DisplayName("local demo switch downgrades the refusal to a warning without the value")
    void flagDowngradesToWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(TelephonyWebhookSecretGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(start("prod", "dev-secret", true, new AtomicBoolean())).isTrue();
            assertThat(start("prod", "leaky-short-value", true, new AtomicBoolean())).isTrue();
            assertThat(start("prod", null, true, new AtomicBoolean())).isTrue();
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).hasSize(3).allSatisfy(e -> {
            assertThat(e.getLevel().toString()).isEqualTo("WARN");
            assertThat(e.getFormattedMessage()).doesNotContain("leaky-short-value");
        });
    }

    @Test
    @DisplayName("an own secret with the flag set logs nothing")
    void ownSecretWithFlagIsSilent() {
        Logger logger = (Logger) LoggerFactory.getLogger(TelephonyWebhookSecretGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(start("prod", OWN_SECRET, true, new AtomicBoolean())).isTrue();
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).isEmpty();
    }

    @Test
    @DisplayName("dev and test profiles are unaffected")
    void devAndTestUnaffected() {
        assertThat(start("dev", "dev-secret", false, new AtomicBoolean())).isTrue();
        assertThat(start("test", "dev-secret", false, new AtomicBoolean())).isTrue();
        assertThat(start("test", null, false, new AtomicBoolean())).isTrue();
    }
}
