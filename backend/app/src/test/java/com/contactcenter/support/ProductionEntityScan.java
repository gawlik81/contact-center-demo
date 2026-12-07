package com.contactcenter.support;

import com.contactcenter.app.ContactCenterApplication;
import jakarta.persistence.Entity;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reproduces which JPA entities the real application manages: exactly the packages listed in the
 * {@code @EntityScan} of {@link ContactCenterApplication}.
 *
 * <p>This matters for {@code em.createNativeQuery(sql, X.class)}: when {@code X} is a managed entity Hibernate
 * hydrates it; when it is NOT in the persistence unit Hibernate treats {@code X} as a plain result class and
 * instantiates it through its all-args constructor with raw JDBC values (the {@code ClassCastException: String ->
 * Enum} seen for the retention entities before BE-278). A test harness that registers entities by hand hides that
 * difference, so use this class to build the entity list faithfully.
 */
public final class ProductionEntityScan {

    private ProductionEntityScan() {
    }

    public static String[] scannedPackages() {
        String[] packages = ContactCenterApplication.class.getAnnotation(EntityScan.class).basePackages();
        assertThat(packages)
                .as("@EntityScan.basePackages of ContactCenterApplication (basePackageClasses/value are not read)")
                .isNotEmpty();
        return packages;
    }

    /** {@code @Entity} classes in the packages scanned by the real application (managed in production). */
    public static Class<?>[] managedEntities() {
        return entitiesIn(scannedPackages()).toArray(Class<?>[]::new);
    }

    /**
     * Production {@code @Entity} classes under {@code com.contactcenter} that the real application does NOT manage,
     * i.e. any entity placed outside the single scanned base package (test classes on the classpath are ignored).
     * Since BE-281 the scan is one base package, so this is empty unless an entity is created outside it.
     */
    public static Set<Class<?>> unmanagedEntities() {
        Set<Class<?>> all = entitiesIn(new String[]{"com.contactcenter"});
        all.removeAll(Arrays.asList(managedEntities()));
        all.removeIf(ProductionEntityScan::isTestClass);
        return all;
    }

    private static boolean isTestClass(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        return source != null && source.getLocation().getPath().contains("test-classes");
    }

    private static Set<Class<?>> entitiesIn(String[] basePackages) {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        Set<Class<?>> result = new LinkedHashSet<>();
        for (String pkg : basePackages) {
            for (BeanDefinition bd : scanner.findCandidateComponents(pkg)) {
                try {
                    result.add(Class.forName(bd.getBeanClassName()));
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return result;
    }
}
