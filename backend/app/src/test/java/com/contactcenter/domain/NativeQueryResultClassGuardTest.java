package com.contactcenter.domain;

import com.contactcenter.app.ContactCenterApplication;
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
    @DisplayName("brak encji @Entity poza pakietem bazowym @EntityScan (nowa encja musi lezec pod com.contactcenter.domain)")
    void noEntityOutsideEntityScan() {
        assertThat(ProductionEntityScan.unmanagedEntities())
                .as("@Entity classes not covered by @EntityScan of ContactCenterApplication - move them under "
                        + ContactCenterApplication.DOMAIN_BASE_PACKAGE + " (the single @EntityScan base package); otherwise createNativeQuery(sql, X.class) instantiates "
                        + "them through the all-args constructor and fails on enums / JSONB / converters")
                .isEmpty();
    }

    @Test
    @DisplayName("@EntityScan i @EnableJpaRepositories uzywaja jednego pakietu bazowego com.contactcenter.domain")
    void singleBasePackage() {
        assertThat(ProductionEntityScan.scannedPackages()).containsExactly("com.contactcenter.domain");
        assertThat(ContactCenterApplication.class
                .getAnnotation(org.springframework.data.jpa.repository.config.EnableJpaRepositories.class)
                .basePackages()).containsExactly("com.contactcenter.domain");
    }

    @Test
    @DisplayName("skan produkcyjnych encji nie jest pusty (kontrola samego skanera)")
    void scannerFindsEntities() {
        assertThat(ProductionEntityScan.managedEntities()).hasSizeGreaterThan(30);
    }

    @Test
    @DisplayName("BE-281: kazde repozytorium Spring Data (interfejs Repository) lezy pod com.contactcenter.domain")
    void everySpringDataRepositoryIsUnderDomainBasePackage() {
        var scanner = new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(
                    org.springframework.beans.factory.annotation.AnnotatedBeanDefinition beanDefinition) {
                return beanDefinition.getMetadata().isInterface();
            }
        };
        scanner.addIncludeFilter(new org.springframework.core.type.filter.AssignableTypeFilter(
                org.springframework.data.repository.Repository.class));

        var outside = new java.util.ArrayList<String>();
        int found = 0;
        for (var bd : scanner.findCandidateComponents("com.contactcenter")) {
            found++;
            String name = bd.getBeanClassName();
            if (!name.startsWith(ContactCenterApplication.DOMAIN_BASE_PACKAGE + ".")
                    && !name.contains("test")) {
                outside.add(name);
            }
        }
        assertThat(found).as("scanner finds the Spring Data repositories").isGreaterThan(0);
        assertThat(outside)
                .as("Spring Data repositories outside " + ContactCenterApplication.DOMAIN_BASE_PACKAGE
                        + " are not picked up by @EnableJpaRepositories")
                .isEmpty();
    }
}
