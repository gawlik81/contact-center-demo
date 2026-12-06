package com.contactcenter.domain;

import com.contactcenter.support.ProductionEntityScan;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-276 / BE-278: every production {@code @Entity} must be in the {@code @EntityScan} of
 * {@code ContactCenterApplication}.
 *
 * <p>Why it matters: for {@code em.createNativeQuery(sql, X.class)} Hibernate hydrates {@code X} only when it is a
 * managed type. For an entity outside the scan it falls back to the positional all-args constructor with raw JDBC
 * values, which threw {@code ClassCastException: String -> Enum} for the retention entities (fixed in 2978f305 by
 * avoiding {@code resultClass}, root-caused and closed in BE-278). With every entity managed the trap cannot occur,
 * so no source scan for {@code createNativeQuery(.., X.class)} is needed - such a scan was fragile (comments, string
 * literals, FQNs, constants). This single assertion is the whole guard.
 */
@DisplayName("BE-278: kazda encja produkcyjna jest w @EntityScan")
class NativeQueryResultClassGuardTest {

    @Test
    @DisplayName("brak encji @Entity poza @EntityScan (nowy pakiet encji trzeba dopisac do @EntityScan)")
    void noEntityOutsideEntityScan() {
        assertThat(ProductionEntityScan.unmanagedEntities())
                .as("@Entity classes not covered by @EntityScan of ContactCenterApplication - add their package "
                        + "to @EntityScan (otherwise createNativeQuery(sql, X.class) instantiates them through the "
                        + "all-args constructor and fails on enums / JSONB / converters)")
                .isEmpty();
    }

    @Test
    @DisplayName("skan produkcyjnych encji nie jest pusty (kontrola samego skanera)")
    void scannerFindsEntities() {
        assertThat(ProductionEntityScan.managedEntities()).hasSizeGreaterThan(30);
    }
}
