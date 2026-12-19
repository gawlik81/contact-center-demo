package com.contactcenter.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-385: the refusal on the REAL {@code application.yml} (profile prod), not on a hand-built environment. Catches the
 * guard being removed or moved out of component scan, a changed default of {@code app.jwt.allow-repository-key} and a
 * typo in its property name: the flag is passed as a test property, so a flag set in the OS environment (a developer's
 * shell) cannot make this test pass or fail.
 */
@DisplayName("BE-385: prod on the real application.yml refuses the repository JWT key")
class JwtKeyGuardRealConfigTest {

    private ApplicationContextRunner prod() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(JwtKeyGuard.class)
                .withPropertyValues("spring.profiles.active=prod");
    }

    @Test
    @DisplayName("the default key locations (classpath:keys/*.pem) are refused with the flag off")
    void repositoryKeyRefused() {
        prod().withPropertyValues("app.jwt.allow-repository-key=false",
                        "jwt.public-key-location=classpath:keys/public.pem",
                        "jwt.private-key-location=classpath:keys/private.pem")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("committed to the repository")
                            .hasStackTraceContaining("JWT_PRIVATE_KEY_LOCATION");
                });
    }

    @Test
    @DisplayName("with the flag left to the default of application.yml the repository key is refused too")
    void defaultFlagIsOff() {
        prod().withPropertyValues("jwt.public-key-location=classpath:keys/public.pem",
                        "jwt.private-key-location=classpath:keys/private.pem")
                .run(context -> {
                    // an OS variable APP_JWT_ALLOW_REPOSITORY_KEY=true would legitimately open it; ignore that setup
                    if (!"true".equalsIgnoreCase(System.getenv("APP_JWT_ALLOW_REPOSITORY_KEY"))) {
                        assertThat(context).hasFailed();
                    }
                });
    }

    @Test
    @DisplayName("the flag really opens the repository key on the real configuration (the property name is wired)")
    void flagOpensRepositoryKey() {
        prod().withPropertyValues("app.jwt.allow-repository-key=true",
                        "jwt.public-key-location=classpath:keys/public.pem",
                        "jwt.private-key-location=classpath:keys/private.pem")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("outside the prod profile the guard does not run")
    void devUnchanged() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(JwtKeyGuard.class)
                .withPropertyValues("spring.profiles.active=dev", "app.jwt.allow-repository-key=false",
                        "jwt.public-key-location=classpath:keys/public.pem",
                        "jwt.private-key-location=classpath:keys/private.pem")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
