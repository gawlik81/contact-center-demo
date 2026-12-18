package com.contactcenter.infrastructure.config;

import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-182: the {@code migrate} command as real processes and the start-up check of an application that does not
 * migrate itself. Every test uses its own database in the shared PostgreSQL container.
 */
class DatabaseMigrationCommandTest {

    private static final String USER = "cc_test";
    private static final String PASSWORD = "cc_test";

    private static HikariDataSource admin;
    private static int migrationCount;

    @BeforeAll
    static void setUp() {
        admin = PostgresTestDatabase.superuserPool(2);
        migrationCount = flyway(PostgresTestDatabase.jdbcUrl()).info().all().length;
    }

    @AfterAll
    static void tearDown() {
        admin.close();
    }

    @Test
    void threeInstancesInParallelOnAnEmptyDatabaseApplyEveryMigrationOnce(@TempDir Path logs) throws Exception {
        String url = createDatabase();
        List<Process> processes = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            processes.add(startMigrate(url, logs.resolve("migrate-" + i + ".log")));
        }

        for (int i = 0; i < processes.size(); i++) {
            assertExit(processes.get(i), 0, logs.resolve("migrate-" + i + ".log"));
        }
        JdbcTemplate jdbc = jdbc(url);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version IS NOT NULL AND success", Integer.class))
                .isEqualTo(migrationCount);
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT version) FROM flyway_schema_history", Integer.class))
                .isEqualTo(migrationCount);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE NOT success", Integer.class))
                .isZero();
    }

    @Test
    void springFlywayVariablesGiveTheJobItsOwnUrlAndRole(@TempDir Path logs) throws Exception {
        String url = createDatabase();
        Path log = logs.resolve("migrate.log");

        // the application's DB_URL is unreachable: only the SPRING_FLYWAY_* connection can succeed
        assertExit(startMigrate("jdbc:postgresql://127.0.0.1:1/none", log,
                Map.of("SPRING_FLYWAY_URL", url, "SPRING_FLYWAY_USER", USER, "SPRING_FLYWAY_PASSWORD", PASSWORD)),
                0, log);
        assertThat(flyway(url).info().pending()).isEmpty();
    }

    @Test
    void unreachableDatabaseExitsNonZero(@TempDir Path logs) throws Exception {
        Path log = logs.resolve("migrate.log");

        assertExit(startMigrate("jdbc:postgresql://127.0.0.1:1/none", log), 1, log);
    }

    @Test
    void withoutAnExplicitProfileNothingIsMigrated(@TempDir Path logs) throws Exception {
        String url = createDatabase();
        Path log = logs.resolve("migrate.log");

        assertExit(startProcess(null, url, log, Map.of(), DatabaseMigrationCommand.NAME), 1, log);

        assertThat(Files.readString(log)).contains("SPRING_PROFILES_ACTIVE=prod");
        assertThat(publicTables(url)).isZero();
    }

    @Test
    void anExplicitDevProfileStillMigratesAndSeeds(@TempDir Path logs) throws Exception {
        String url = createDatabase();
        Path log = logs.resolve("migrate.log");

        assertExit(startProcess(null, url, log, Map.of("SPRING_PROFILES_ACTIVE", "dev"),
                DatabaseMigrationCommand.NAME), 0, log);

        assertThat(jdbc(url).queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '999' AND success", Integer.class))
                .isOne();
    }

    @Test
    void aMistypedCommandStartsNothing(@TempDir Path logs) throws Exception {
        Path log = logs.resolve("migrate.log");

        assertExit(startProcess("prod", "jdbc:postgresql://127.0.0.1:1/none", log, Map.of(), "migrat"), 1, log);

        assertThat(Files.readString(log)).contains("Unknown argument: migrat");
    }

    @Test
    void onlyTheCommandAndSpringOptionsAreAcceptedAsArguments() {
        assertThat(DatabaseMigrationCommand.unknownArgument(new String[0])).isEmpty();
        assertThat(DatabaseMigrationCommand.unknownArgument(
                new String[] {"migrate", "--spring.profiles.active=prod", "--debug"})).isEmpty();
        for (String argument : List.of("migrat", "Migrate", "-migrate", "--migrate", "--migrate=true")) {
            assertThat(DatabaseMigrationCommand.unknownArgument(new String[] {argument})).contains(argument);
        }
    }

    @Test
    void startWithoutMigrationRefusesAnEmptyDatabaseAndLeavesItUntouched() {
        String url = createDatabase();

        runner(url, false).run(context -> assertThat(context).hasFailed().getFailure()
                .hasMessageContaining("Run the migration job"));

        assertThat(publicTables(url)).isZero();
    }

    @Test
    void startWithoutMigrationRefusesAnOlderSchemaAndAcceptsTheCurrentOne() {
        String url = createDatabase();
        var all = flyway(url).info().all();
        flywayConfig(url).target(all[all.length - 2].getVersion()).load().migrate();

        runner(url, false).run(context -> assertThat(context).hasFailed().getFailure()
                .hasMessageContaining(all[all.length - 1].getVersion().getVersion()));

        flyway(url).migrate();

        runner(url, false).run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void startCheckWorksUnderARoleThatCannotMigrate() {
        String url = createDatabase();
        flyway(url).migrate();
        String role = "migrate_probe";
        String password = PostgresTestDatabase.createRestrictedLoginRole(new JdbcTemplate(admin), role);

        runner(url, false)
                .withPropertyValues("spring.flyway.user=" + role, "spring.flyway.password=" + password)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void newerSchemaIsAcceptedWithAndWithoutMigrationOnStart(@TempDir Path newerRelease) throws IOException {
        String url = createDatabase();
        Files.writeString(newerRelease.resolve("V900__from_newer_release.sql"), "CREATE TABLE newer_release (id int);");
        flywayConfig(url).locations("classpath:db/migration", "filesystem:" + newerRelease).load().migrate();

        runner(url, false).run(context -> assertThat(context).hasNotFailed());
        runner(url, true).run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void startWithoutMigrationRefusesAChangedChecksum() {
        String url = createDatabase();
        flyway(url).migrate();
        jdbc(url).update("UPDATE flyway_schema_history SET checksum = checksum + 1 WHERE version = '001'");

        runner(url, false).run(context -> assertThat(context).hasFailed().getFailure()
                .hasMessageContaining("checksum"));
    }

    @Test
    void startWithoutMigrationRefusesAGapBelowTheHighestAppliedVersion() {
        String url = createDatabase();
        flyway(url).migrate();
        jdbc(url).update("DELETE FROM flyway_schema_history WHERE version = '002'");

        runner(url, false).run(context -> assertThat(context).hasFailed().getFailure()
                .hasMessageContaining("002"));
    }

    @Test
    void startWithoutMigrationRefusesAnAppliedMigrationThisBuildLacks(@TempDir Path other) throws IOException {
        String url = createDatabase();
        // below the highest shipped version, so it is "missing" and not "newer"
        Files.writeString(other.resolve("V001_5__not_in_this_build.sql"), "CREATE TABLE elsewhere (id int);");
        flywayConfig(url).locations("classpath:db/migration", "filesystem:" + other).load().migrate();

        runner(url, false).run(context -> assertThat(context).hasFailed().getFailure()
                .hasMessageContaining("1.5"));
    }

    @Test
    void startWithoutMigrationRefusesAFailedMigration() {
        String url = createDatabase();
        flyway(url).migrate();
        jdbc(url).update("UPDATE flyway_schema_history SET success = false WHERE version = '002'");

        runner(url, false).run(context -> assertThat(context).hasFailed().getFailure()
                .hasMessageContaining("002"));
    }

    @Test
    void startWithoutMigrationRefusesAFailedMigrationOfANewerRelease(@TempDir Path newerRelease) throws IOException {
        String url = createDatabase();
        Files.writeString(newerRelease.resolve("V900__from_newer_release.sql"), "CREATE TABLE newer_release (id int);");
        flywayConfig(url).locations("classpath:db/migration", "filesystem:" + newerRelease).load().migrate();
        jdbc(url).update("UPDATE flyway_schema_history SET success = false WHERE version = '900'");

        runner(url, false).run(context -> assertThat(context).hasFailed().getFailure()
                .hasMessageContaining("newer than this build: 900"));
    }

    @Test
    void startMigratesByDefault() {
        String url = createDatabase();

        runner(url, true).run(context -> assertThat(context).hasNotFailed());

        assertThat(flyway(url).info().pending()).isEmpty();
    }

    private static ApplicationContextRunner runner(String url, boolean migrateOnStart) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                .withUserConfiguration(FlywayConfig.class)
                .withPropertyValues("spring.flyway.url=" + url, "spring.flyway.user=" + USER,
                        "spring.flyway.password=" + PASSWORD, "app.db.migrate-on-start=" + migrateOnStart);
    }

    /**
     * A separate JVM, as a deployment runs it, on the prod profile. The environment holds the database variables
     * only: no Redis, RabbitMQ or application secret.
     */
    private static Process startMigrate(String url, Path log) throws IOException {
        return startMigrate(url, log, Map.of());
    }

    private static Process startMigrate(String url, Path log, Map<String, String> extra) throws IOException {
        return startProcess("prod", url, log, extra, DatabaseMigrationCommand.NAME);
    }

    /** {@code profile == null}: no profile on the command line. */
    private static Process startProcess(String profile, String url, Path log, Map<String, String> extra,
            String argument) throws IOException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (profile != null) {
            command.add("-Dspring.profiles.active=" + profile);
        }
        command.addAll(List.of("-cp", System.getProperty("java.class.path"),
                "com.contactcenter.app.ContactCenterApplication", argument));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().clear();
        builder.environment().put("DB_URL", url);
        builder.environment().put("DB_USERNAME", USER);
        builder.environment().put("DB_PASSWORD", PASSWORD);
        builder.environment().putAll(extra);
        return builder.redirectErrorStream(true).redirectOutput(new File(log.toString())).start();
    }

    private static void assertExit(Process process, int expected, Path log) throws Exception {
        boolean finished = process.waitFor(3, TimeUnit.MINUTES);
        if (!finished) {
            process.destroyForcibly();
        }
        assertThat(finished).as("migrate finished").isTrue();
        assertThat(process.exitValue()).as(Files.readString(log)).isEqualTo(expected);
    }

    private static Integer publicTables(String url) {
        return jdbc(url).queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'", Integer.class);
    }

    private static String createDatabase() {
        String name = "migrate_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(admin).execute("CREATE DATABASE " + name);
        String url = PostgresTestDatabase.jdbcUrl();
        return url.replace("/contact_center_test", "/" + name);
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration flywayConfig(String url) {
        return Flyway.configure().dataSource(url, USER, PASSWORD).locations("classpath:db/migration");
    }

    private static Flyway flyway(String url) {
        return flywayConfig(url).load();
    }

    private static JdbcTemplate jdbc(String url) {
        return new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(url, USER, PASSWORD));
    }
}
