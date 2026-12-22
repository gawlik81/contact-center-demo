package com.contactcenter.infrastructure.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-388: the refusal on the REAL {@code application.yml} (profile prod). Keys are passed as test properties (they
 * win over the test {@code config/application.yml}), so the OS environment cannot change the outcome except for the
 * flag test below, which passes the flag explicitly too.
 */
@DisplayName("BE-388: prod on the real application.yml refuses default S3 credentials")
class S3CredentialsGuardRealConfigTest {

    private ApplicationContextRunner prod() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(S3CredentialsGuard.class)
                .withPropertyValues("spring.profiles.active=prod");
    }

    @Test
    @DisplayName("minioadmin keys are refused with the flag off")
    void defaultsRefused() {
        prod().withPropertyValues("s3.access-key=minioadmin", "s3.secret-key=minioadmin",
                        "s3.allow-default-credentials=false")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("S3_ACCESS_KEY is the public default")
                            .hasStackTraceContaining("S3_SECRET_KEY is the public default");
                });
    }

    @Test
    @DisplayName("with the flag left to the default of application.yml minioadmin is refused too")
    void defaultFlagIsOff() {
        prod().withPropertyValues("s3.access-key=minioadmin", "s3.secret-key=minioadmin")
                .run(context -> {
                    // an OS variable S3_ALLOW_DEFAULT_CREDENTIALS=true would legitimately open it; ignore that setup
                    if (!"true".equalsIgnoreCase(System.getenv("S3_ALLOW_DEFAULT_CREDENTIALS"))) {
                        assertThat(context).hasFailed();
                    }
                });
    }

    @Test
    @DisplayName("the flag really opens the defaults on the real configuration (the property name is wired)")
    void flagOpensDefaults() {
        prod().withPropertyValues("s3.access-key=minioadmin", "s3.secret-key=minioadmin",
                        "s3.allow-default-credentials=true")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("own keys start")
    void ownKeysStart() {
        prod().withPropertyValues("s3.access-key=AKIAIOSFODNN7EXAMPLE", "s3.secret-key=own-secret",
                        "s3.allow-default-credentials=false")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("outside the prod profile the guard does not run")
    void devUnchanged() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(S3CredentialsGuard.class)
                .withPropertyValues("spring.profiles.active=dev", "s3.access-key=minioadmin",
                        "s3.secret-key=minioadmin", "s3.allow-default-credentials=false")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
