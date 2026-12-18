package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

/**
 * BE-182: the {@code migrate} command ({@code java -jar app.jar migrate}) applies the Flyway migrations and exits
 * with 0 on success, 1 on any failure. It is the deployment step that runs before the application instances when they
 * are started with {@code DB_MIGRATE_ON_START=false}.
 *
 * <p>It is NOT the application with a flag: the context holds Flyway only (same {@code spring.flyway.*} configuration
 * and profiles as the application). No component is scanned, so no web server, scheduler, listener or startup task
 * runs, nothing needs Redis, RabbitMQ, ClickHouse or MinIO, and no application secret (encryption key, JWT keys,
 * WebSocket HMAC, SUPER_ADMIN password) has to be given to the job. {@code EncryptionSecretGuard}, the MFA backfill
 * and the key canary therefore belong to the application start, not to this command.
 *
 * <p>Connection: {@code spring.flyway.url/user/password} (environment: {@code SPRING_FLYWAY_URL/USER/PASSWORD}), each
 * falling back to {@code spring.datasource.*}. It must be a direct PostgreSQL connection, not a transaction-mode
 * pooler.
 *
 * <p>A profile must be active explicitly ({@code SPRING_PROFILES_ACTIVE} or {@code --spring.profiles.active}). The
 * fallback to {@code dev} from {@code application.yml} would write the development seed (accounts with a known
 * password) into whatever database the job was given.
 */
@Slf4j
public final class DatabaseMigrationCommand {

    public static final String NAME = "migrate";

    private DatabaseMigrationCommand() {
    }

    public static boolean isRequested(String[] args) {
        return Arrays.asList(args).contains(NAME);
    }

    /**
     * The first argument that must stop the process: anything that is neither {@link #NAME} nor a Spring
     * {@code --key[=value]} option, and {@code --migrate}. Without this a typo would start a whole second
     * application, with its schedulers, where a one-shot job was meant.
     */
    public static Optional<String> unknownArgument(String[] args) {
        return Arrays.stream(args)
                .filter(arg -> !arg.equals(NAME))
                .filter(arg -> !arg.startsWith("--")
                        || arg.equals("--" + NAME) || arg.startsWith("--" + NAME + "="))
                .findFirst();
    }

    /** Runs the migrations; returns the process exit code. */
    public static int run(String... args) {
        SpringApplication application = new SpringApplication(MigrationContext.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        // lowest precedence: the environment (SPRING_FLYWAY_*) and the command line override them
        application.setDefaultProperties(Map.of(
                "spring.flyway.url", "${spring.datasource.url}",
                "spring.flyway.user", "${spring.datasource.username}",
                "spring.flyway.password", "${spring.datasource.password}",
                // seconds to wait for another migrator's lock (Flyway default: 50)
                "spring.flyway.lock-retry-count", "600"));
        // runs after the environment (including config data) is complete, before anything touches the database
        application.addInitializers(context -> requireExplicitProfile(context.getEnvironment()));
        try (ConfigurableApplicationContext context = application.run(args)) {
            // Flyway has migrated during the refresh; fails if it did not run at all (spring.flyway.enabled=false)
            var info = context.getBean(Flyway.class).info();
            if (info.pending().length > 0) {
                log.error("[Migrate] {} migrations are still pending", info.pending().length);
                return 1;
            }
            var current = info.current();
            log.info("[Migrate] Database schema is up to date, version {}",
                    current == null ? "none" : current.getVersion());
            return 0;
        } catch (Exception e) {
            log.error("[Migrate] Migration failed: {}", e.getMessage(), e);
            return 1;
        }
    }

    private static void requireExplicitProfile(Environment environment) {
        if (environment.getActiveProfiles().length == 0) {
            throw new IllegalStateException("No Spring profile is explicitly active, nothing was migrated. Set "
                    + "SPRING_PROFILES_ACTIVE=prod (or pass --spring.profiles.active=prod); use dev only for a local "
                    + "development database, it adds the development seed.");
        }
    }

    /** Deliberately not a {@code @Configuration}: the component scan of the application must not pick it up. */
    @ImportAutoConfiguration(FlywayAutoConfiguration.class)
    static class MigrationContext {
    }
}
