package com.contactcenter.infrastructure.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * Null-safe conversions of values read from native-query rows ({@code Object[]}) into java.time types.
 *
 * <p>The Java type Hibernate hands out for a given SQL column in a native query depends on the Hibernate version
 * and the dialect: Hibernate 6 returned {@code java.sql.Date}/{@code java.sql.Timestamp}, Hibernate 7 returns
 * {@code java.time} types ({@link LocalDate}, {@link Instant}, {@link OffsetDateTime}, {@link LocalDateTime}).
 * A hard cast such as {@code (java.sql.Date) row[2]} therefore breaks silently on a version bump, so every native
 * row mapper should go through these helpers, which accept all the variants.
 *
 * <p>Time-zone semantics: values without a zone ({@link Timestamp}, {@link LocalDateTime}) are interpreted in the
 * JVM default zone (exactly what {@link Timestamp#toInstant()} always did); zoned values keep their instant.
 */
public final class NativeRowValues {

    private NativeRowValues() {
    }

    /**
     * Converts a {@code DATE} (or date-like) column value to {@link LocalDate}.
     *
     * @param value {@link LocalDate}, {@link java.sql.Date}, {@link Timestamp}, {@link LocalDateTime},
     *              {@link Instant}/{@link OffsetDateTime}/{@link ZonedDateTime} (calendar date in UTC) or {@code null}
     * @return the date, or {@code null} for {@code null}
     * @throws IllegalArgumentException for an unsupported type
     */
    public static LocalDate toLocalDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        // java.sql.Date extends java.util.Date: check it before Timestamp/other util.Date handling
        if (value instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime().toLocalDate();
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt.toLocalDate();
        }
        if (value instanceof Instant instant) {
            return instant.atZone(ZoneOffset.UTC).toLocalDate();
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
        }
        if (value instanceof ZonedDateTime zdt) {
            return zdt.withZoneSameInstant(ZoneOffset.UTC).toLocalDate();
        }
        throw new IllegalArgumentException("Cannot convert to LocalDate: " + value.getClass().getName());
    }

    /**
     * Converts a timestamp column value to {@link Instant}.
     *
     * @param value {@link Instant}, {@link Timestamp}, {@link OffsetDateTime}, {@link ZonedDateTime},
     *              {@link LocalDateTime} (JVM default zone, like {@link Timestamp}) or {@code null}
     * @return the instant, or {@code null} for {@code null}
     * @throws IllegalArgumentException for an unsupported type
     */
    public static Instant toInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Timestamp ts) {
            return ts.toInstant();
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (value instanceof ZonedDateTime zdt) {
            return zdt.toInstant();
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt.atZone(ZoneId.systemDefault()).toInstant();
        }
        throw new IllegalArgumentException("Cannot convert to Instant: " + value.getClass().getName());
    }
}
