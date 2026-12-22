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

@DisplayName("BE-388: prod refuses a missing, blank or default (minioadmin) S3 access/secret key")
class S3CredentialsGuardTest {

    private static final String OWN_ACCESS = "AKIAIOSFODNN7EXAMPLE";
    private static final String OWN_SECRET = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";

    private static boolean start(String profile, String access, String secret, boolean allowDefault,
                                 AtomicBoolean beanCreated) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            Map<String, Object> properties = new HashMap<>();
            if (access != null) {
                properties.put(S3CredentialsGuard.ACCESS_KEY_PROPERTY, access);
            }
            if (secret != null) {
                properties.put(S3CredentialsGuard.SECRET_KEY_PROPERTY, secret);
            }
            properties.put(S3CredentialsGuard.ALLOW_DEFAULT_PROPERTY, allowDefault);
            ctx.getEnvironment().setActiveProfiles(profile);
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("be388", properties));
            ctx.registerBean("writer", Object.class, () -> {
                beanCreated.set(true);
                return new Object();
            });
            ctx.register(S3CredentialsGuard.class);
            ctx.refresh();
            return beanCreated.get();
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "minioadmin", "  minioadmin  ", "MinioAdmin", "MINIOADMIN"})
    @DisplayName("prod: a bad access key is refused before any bean is created")
    void prodRefusesAccessKey(String access) {
        AtomicBoolean created = new AtomicBoolean();

        assertThatThrownBy(() -> start("prod", access, OWN_SECRET, false, created))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("S3_ACCESS_KEY ")
                .hasMessageNotContaining("S3_SECRET_KEY is")
                .hasMessageContaining("DEPLOYMENT.md");
        assertThat(created).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "minioadmin", "  minioadmin  ", "MinioAdmin", "MINIOADMIN"})
    @DisplayName("prod: a bad secret key is refused before any bean is created")
    void prodRefusesSecretKey(String secret) {
        AtomicBoolean created = new AtomicBoolean();

        assertThatThrownBy(() -> start("prod", OWN_ACCESS, secret, false, created))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("S3_SECRET_KEY ")
                .hasMessageNotContaining("S3_ACCESS_KEY is");
        assertThat(created).isFalse();
    }

    @Test
    @DisplayName("prod: both keys bad are reported together")
    void prodReportsBoth() {
        assertThatThrownBy(() -> start("prod", "minioadmin", "", false, new AtomicBoolean()))
                .hasMessageContaining("S3_ACCESS_KEY is the public default")
                .hasMessageContaining("S3_SECRET_KEY is not set");
    }

    @Test
    @DisplayName("prod: the refusal never contains a configured value")
    void messageDoesNotLeakValue() {
        // a near-default value that is refused only through the other key
        assertThatThrownBy(() -> start("prod", OWN_ACCESS, "  MinioAdmin ", false, new AtomicBoolean()))
                .hasMessageNotContaining("MinioAdmin")
                .hasMessageNotContaining(OWN_ACCESS);
        assertThatThrownBy(() -> start("prod", "minioadmin", OWN_SECRET, false, new AtomicBoolean()))
                .hasMessageNotContaining(OWN_SECRET)
                .hasMessageNotContaining("minioadmin");
    }

    @Test
    @DisplayName("prod: own keys start, short ones too (no minimum length)")
    void prodOwnKeysStart() {
        assertThat(start("prod", OWN_ACCESS, OWN_SECRET, false, new AtomicBoolean())).isTrue();
        assertThat(start("prod", "ab", "cd", false, new AtomicBoolean())).isTrue();
    }

    @Test
    @DisplayName("local demo switch downgrades the refusal to a warning without the values")
    void flagDowngradesToWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(S3CredentialsGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(start("prod", "minioadmin", "minioadmin", true, new AtomicBoolean())).isTrue();
            assertThat(start("prod", null, OWN_SECRET, true, new AtomicBoolean())).isTrue();
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).hasSize(2).allSatisfy(e -> {
            assertThat(e.getLevel().toString()).isEqualTo("WARN");
            assertThat(e.getFormattedMessage()).doesNotContain("minioadmin").doesNotContain(OWN_SECRET);
        });
    }

    @Test
    @DisplayName("own keys with the flag set log nothing")
    void ownKeysWithFlagAreSilent() {
        Logger logger = (Logger) LoggerFactory.getLogger(S3CredentialsGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(start("prod", OWN_ACCESS, OWN_SECRET, true, new AtomicBoolean())).isTrue();
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).isEmpty();
    }

    @Test
    @DisplayName("dev and test profiles are unaffected")
    void devAndTestUnaffected() {
        assertThat(start("dev", "minioadmin", "minioadmin", false, new AtomicBoolean())).isTrue();
        assertThat(start("test", "minioadmin", "minioadmin", false, new AtomicBoolean())).isTrue();
        assertThat(start("test", null, null, false, new AtomicBoolean())).isTrue();
    }
}
