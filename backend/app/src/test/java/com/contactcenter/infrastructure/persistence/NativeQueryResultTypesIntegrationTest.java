package com.contactcenter.infrastructure.persistence;

import com.contactcenter.support.RealHibernateFixture;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Characterization of the Java types that Hibernate 7 hands out for the SQL types used in the project's native
 * {@code Object[]} queries (real Hibernate + PostgreSQL). Native row mappers must go through
 * {@link NativeRowValues} / {@link Number} - never through casts to JDBC types - so these tests pin what the
 * helpers have to cope with and fail loudly when a Hibernate upgrade changes a type again.
 */
@DisplayName("Typy wynikow natywnych zapytan Hibernate 7 -> NativeRowValues / Number")
class NativeQueryResultTypesIntegrationTest {

    private static RealHibernateFixture fx;
    private static EntityManagerFactory emf;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.startAsSuperuser(new Class<?>[]{NoBeans.class});
        emf = fx.context().getBean(EntityManagerFactory.class);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    /** The fixture needs at least one bean class; the test only uses the EntityManagerFactory. */
    @org.springframework.context.annotation.Configuration
    static class NoBeans {
    }

    private static Object[] row(String sql) {
        try (EntityManager em = emf.createEntityManager()) {
            return (Object[]) em.createNativeQuery(sql).getSingleResult();
        }
    }

    @Test
    @DisplayName("DATE (DATE(ts), ::date, date_trunc(...)::date) -> LocalDate; helper zwraca ten sam dzien")
    void dateColumns() {
        Object[] r = row("""
                SELECT DATE(TIMESTAMPTZ '2026-03-15 12:00:00+00'),
                       CAST(TIMESTAMPTZ '2026-03-15 12:00:00+00' AS date),
                       date_trunc('week', TIMESTAMPTZ '2026-03-18 12:00:00+00' AT TIME ZONE 'UTC')::date,
                       DATE '2026-03-15'
                """);
        for (Object value : r) {
            assertThat(value).isInstanceOf(LocalDate.class);
            assertThat(NativeRowValues.toLocalDate(value)).isNotNull();
        }
        assertThat(NativeRowValues.toLocalDate(r[2])).isEqualTo(LocalDate.of(2026, 3, 16));
        assertThat(NativeRowValues.toLocalDate(r[3])).isEqualTo(LocalDate.of(2026, 3, 15));
    }

    @Test
    @DisplayName("timestamptz i timestamp -> typ java.time, helper zachowuje moment")
    void timestampColumns() {
        Object[] r = row("""
                SELECT TIMESTAMPTZ '2026-03-15 10:15:30.123456+00',
                       TIMESTAMP '2026-03-15 10:15:30.123456'
                """);
        assertThat(r[0]).isNotInstanceOf(java.sql.Timestamp.class);
        assertThat(NativeRowValues.toInstant(r[0])).isEqualTo(Instant.parse("2026-03-15T10:15:30.123456Z"));
        assertThat(NativeRowValues.toInstant(r[1])).isNotNull();
    }

    @Test
    @DisplayName("count/sum/avg/EXTRACT(EPOCH) -> Number (nie rzutujemy na Long/BigDecimal)")
    void numericAggregates() {
        Object[] r = row("""
                SELECT count(*), sum(v), sum(CAST(v AS bigint)), avg(v), COALESCE(avg(v), 0),
                       EXTRACT(EPOCH FROM (TIMESTAMPTZ '2026-03-15 10:00:10+00' - TIMESTAMPTZ '2026-03-15 10:00:00+00')),
                       COALESCE(avg(CASE WHEN v > 1 THEN 1.0 ELSE 0.0 END), 0)
                FROM (VALUES (1), (2), (3)) AS t(v)
                """);
        for (Object value : r) {
            assertThat(value).isInstanceOf(Number.class);
        }
        assertThat(((Number) r[0]).longValue()).isEqualTo(3L);
        assertThat(((Number) r[1]).longValue()).isEqualTo(6L);
        assertThat(((Number) r[3]).doubleValue()).isEqualTo(2.0);
        assertThat(((Number) r[5]).doubleValue()).isEqualTo(10.0);
    }

    @Test
    @DisplayName("boolean -> Boolean, uuid -> UUID, text/varchar/CAST(.. AS text) -> String")
    void scalarColumns() {
        UUID id = UUID.randomUUID();
        Object[] r = row("SELECT TRUE, CAST('" + id + "' AS uuid), CAST('" + id + "' AS uuid)::text, "
                + "CAST('x' AS varchar), CAST('{\"a\":1}' AS jsonb)::text");
        assertThat(r[0]).isEqualTo(Boolean.TRUE);
        assertThat(r[1]).isEqualTo(id);
        assertThat(r[2]).isEqualTo(id.toString());
        assertThat(r[3]).isEqualTo("x");
        assertThat(r[4]).isInstanceOf(String.class);
    }
}
