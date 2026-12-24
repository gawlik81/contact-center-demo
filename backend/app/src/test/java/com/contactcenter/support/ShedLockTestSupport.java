package com.contactcenter.support;

import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import java.time.Duration;

import static org.awaitility.Awaitility.await;

/**
 * Test helper for ShedLock timing. The {@code shedlock} columns are {@code TIMESTAMP(3)}: after
 * {@code unlock()} (with {@code lockAtLeastFor = 0}) {@code lock_until} is the unlock-transaction time ROUNDED to
 * milliseconds, i.e. up to 0.5 ms in the future. A competing {@code lock()} that starts within that window sees
 * {@code lock_until > now} and gets "busy" although the lock was released (about 3% of immediate re-locks).
 * Production is not affected (jobs run seconds apart); tests that assert "free again right after unlock" must wait
 * until the database clock has passed {@code lock_until}.
 */
public final class ShedLockTestSupport {

    private ShedLockTestSupport() {
    }

    /**
     * Blocks until {@code lock_until} of the row is not later than the database clock. After it returns, any new
     * {@code lock()} transaction starts later than {@code lock_until} and cannot be rejected by rounding. A missing
     * row counts as released.
     */
    public static void awaitLockExpired(JdbcTemplate jdbc, String lockName) {
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(1)).until(() -> Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT COALESCE((SELECT lock_until <= timezone('utc', clock_timestamp()) "
                        + "FROM shedlock WHERE name = ?), TRUE)", Boolean.class, lockName)));
    }

    /** Same as {@link #awaitLockExpired(JdbcTemplate, String)}, for callers that only hold a pool. */
    public static void awaitLockExpired(DataSource dataSource, String lockName) {
        awaitLockExpired(new JdbcTemplate(dataSource), lockName);
    }
}
