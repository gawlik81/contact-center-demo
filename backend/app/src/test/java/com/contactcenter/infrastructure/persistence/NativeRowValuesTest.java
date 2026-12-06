package com.contactcenter.infrastructure.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("NativeRowValues - konwersje wartosci z natywnych zapytan (Hibernate 6 + 7)")
class NativeRowValuesTest {

    private static final LocalDate DAY = LocalDate.of(2026, 3, 15);

    @Test
    @DisplayName("toLocalDate: LocalDate (Hibernate 7) i java.sql.Date (Hibernate 6) dają ten sam dzień")
    void toLocalDateAcceptsDateVariants() {
        assertThat(NativeRowValues.toLocalDate(DAY)).isEqualTo(DAY);
        assertThat(NativeRowValues.toLocalDate(java.sql.Date.valueOf(DAY))).isEqualTo(DAY);
    }

    @Test
    @DisplayName("toLocalDate: Timestamp/LocalDateTime - data kalendarzowa bez przesuwania strefy")
    void toLocalDateAcceptsTimestampVariants() {
        LocalDateTime lateEvening = DAY.atTime(23, 30);
        assertThat(NativeRowValues.toLocalDate(Timestamp.valueOf(lateEvening))).isEqualTo(DAY);
        assertThat(NativeRowValues.toLocalDate(lateEvening)).isEqualTo(DAY);
    }

    @Test
    @DisplayName("toLocalDate: wartosci ze strefa sa liczone w UTC")
    void toLocalDateZonedValuesUseUtc() {
        Instant instant = DAY.atTime(23, 30).toInstant(ZoneOffset.UTC);
        assertThat(NativeRowValues.toLocalDate(instant)).isEqualTo(DAY);
        assertThat(NativeRowValues.toLocalDate(OffsetDateTime.of(DAY.atTime(23, 30), ZoneOffset.UTC))).isEqualTo(DAY);
        // 01:00 at +02:00 (and 00:30 in Warsaw, UTC+1 in March) is still the previous day in UTC
        assertThat(NativeRowValues.toLocalDate(OffsetDateTime.of(DAY.atTime(1, 0), ZoneOffset.ofHours(2))))
                .isEqualTo(DAY.minusDays(1));
        assertThat(NativeRowValues.toLocalDate(ZonedDateTime.of(DAY.atTime(0, 30), ZoneId.of("Europe/Warsaw"))))
                .isEqualTo(DAY.minusDays(1));
    }

    @Test
    @DisplayName("toInstant: Instant, Timestamp, OffsetDateTime, ZonedDateTime i LocalDateTime wskazują ten sam moment")
    void toInstantAcceptsAllVariants() {
        Instant expected = Instant.parse("2026-03-15T10:15:30.123456Z");
        assertThat(NativeRowValues.toInstant(expected)).isEqualTo(expected);
        assertThat(NativeRowValues.toInstant(Timestamp.from(expected))).isEqualTo(expected);
        assertThat(NativeRowValues.toInstant(expected.atOffset(ZoneOffset.ofHours(2)))).isEqualTo(expected);
        assertThat(NativeRowValues.toInstant(expected.atZone(ZoneId.of("Europe/Warsaw")))).isEqualTo(expected);
        // zone-less value keeps the historical Timestamp semantics: JVM default zone
        LocalDateTime local = LocalDateTime.ofInstant(expected, ZoneId.systemDefault());
        assertThat(NativeRowValues.toInstant(local)).isEqualTo(expected);
        assertThat(NativeRowValues.toInstant(local)).isEqualTo(Timestamp.valueOf(local).toInstant());
    }

    @Test
    @DisplayName("null -> null, nieobslugiwany typ -> IllegalArgumentException z nazwa typu")
    void nullAndUnsupported() {
        assertThat(NativeRowValues.toLocalDate(null)).isNull();
        assertThat(NativeRowValues.toInstant(null)).isNull();
        assertThatThrownBy(() -> NativeRowValues.toLocalDate("2026-03-15"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("java.lang.String");
        assertThatThrownBy(() -> NativeRowValues.toInstant(42L))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("java.lang.Long");
    }
}
