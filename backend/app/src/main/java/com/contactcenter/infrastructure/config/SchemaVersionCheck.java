package com.contactcenter.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.output.ValidateResult;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * BE-182: start-up check used when the application does not migrate itself
 * ({@code app.db.migrate-on-start=false}). Read-only.
 *
 * <ul>
 *   <li>Schema OLDER than this build (pending or skipped migrations), a changed checksum, a failed migration or an
 *       applied migration that this build should know but does not: the start is refused.</li>
 *   <li>Schema NEWER than this build (applied versions above the highest one shipped here): accepted with a warning.
 *       This is the normal state of an old instance during a rolling deploy.</li>
 *   <li>A FAILED migration above that version is not such a state (the newer release did not finish its schema
 *       change): the start is refused.</li>
 * </ul>
 */
@Slf4j
final class SchemaVersionCheck {

    private static final int MAX_LISTED = 5;

    private SchemaVersionCheck() {
    }

    static void verify(Flyway flyway) {
        Flyway validator = Flyway.configure(flyway.getConfiguration().getClassLoader())
                .configuration(flyway.getConfiguration())
                .ignoreMigrationPatterns("*:future")
                .load();

        ValidateResult result = validator.validateWithResult();
        if (!result.validationSuccessful) {
            String problems = result.invalidMigrations.stream()
                    .limit(MAX_LISTED)
                    .map(m -> m.version + " (" + m.errorDetails.errorMessage + ")")
                    .collect(Collectors.joining("; "));
            throw new IllegalStateException("The database schema does not match this application version and "
                    + "app.db.migrate-on-start=false. Run the migration job (`java -jar app.jar migrate` with "
                    + "SPRING_PROFILES_ACTIVE=prod) of this version first. " + result.invalidMigrations.size() + " problem(s): "
                    + (problems.isEmpty() ? result.getAllErrorMessages() : problems));
        }

        MigrationInfo[] all = validator.info().all();
        // validate() ignores every "future" migration, failed ones included
        String failedNewer = Arrays.stream(all)
                .filter(m -> m.getState() == MigrationState.FUTURE_FAILED)
                .limit(MAX_LISTED)
                .map(m -> String.valueOf(m.getVersion()))
                .collect(Collectors.joining(", "));
        if (!failedNewer.isEmpty()) {
            throw new IllegalStateException("The database schema holds failed migrations newer than this build: "
                    + failedNewer + ". Finish or repair the migration of the newer release first.");
        }

        long newer = Arrays.stream(all)
                .filter(m -> m.getState() == MigrationState.FUTURE_SUCCESS)
                .count();
        if (newer > 0) {
            log.warn("[Flyway] The database schema is NEWER than this build ({} migrations unknown to it). Expected "
                    + "only during a rolling deploy or after a rollback of the application.", newer);
        } else {
            log.info("[Flyway] Schema matches this build; migration on start is disabled");
        }
    }
}
