package com.contactcenter.support;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
// TODO(upgrade Spring 7): org.springframework.orm.hibernate5 is replaced by org.springframework.orm.jpa.hibernate
import org.springframework.orm.hibernate5.SpringBeanContainer;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Minimalny kontekst Springa z PRAWDZIWYM Hibernate/{@code EntityManager}, {@code JpaTransactionManager}
 * i proxy {@code @Transactional} — do testów integracyjnych beanów domenowych na prawdziwej bazie
 * ({@link PostgresTestDatabase}) bez uruchamiania całej aplikacji (Redis, RabbitMQ, JWT, Twilio…).
 *
 * <p>Odwzorowuje to, co w aplikacji robi Spring Boot: {@code @PersistenceContext} wstrzykiwany do
 * repozytoriów ({@code PersistenceAnnotationBeanPostProcessor}), proxy CGLIB z
 * {@code @EnableTransactionManagement(proxyTargetClass = true)}, globalny timeout zapytań JPA
 * 5 s ({@code application.yml}) oraz {@code ddl-auto: none} (schemat = Flyway).
 *
 * <p>Repozytoria i serwisy są package-private, więc testy siedzą w ich pakiecie i podają klasy
 * ({@code X.class}) do {@link #create}.
 */
public final class JpaTestContext {

    private JpaTestContext() {
    }

    /** {@code app.encryption.secret} used by {@link #springConverterProperties()} (base64 of 32 bytes). */
    public static final String TEST_ENCRYPTION_SECRET =
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    private static AnnotationConfigApplicationContext converterContext;

    /**
     * Hibernate properties that make {@code @Convert(converter = EncryptedStringConverter.class)} work: Boot lets
     * Hibernate build converters through Spring, this bare harness does not. The helper context lives for the JVM.
     */
    public static synchronized Map<String, Object> springConverterProperties() {
        if (converterContext == null) {
            AnnotationConfigApplicationContext c = new AnnotationConfigApplicationContext();
            c.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("jpa-test-converters",
                            Map.of("app.encryption.secret", TEST_ENCRYPTION_SECRET)));
            c.refresh();
            converterContext = c;
        }
        return Map.of("hibernate.resource.beans.container", new SpringBeanContainer(converterContext.getBeanFactory()));
    }

    /**
     * Hibernate properties of the real application as set by Spring Boot: converters built through Spring (see
     * {@link #springConverterProperties()}) plus the Boot naming strategies (camelCase attribute -> snake_case column)
     * and the dialect from {@code application.yml}. Needed by tests that use the production entity set.
     */
    public static Map<String, Object> bootLikeProperties() {
        Map<String, Object> props = new HashMap<>(springConverterProperties());
        props.put("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
        props.put("hibernate.implicit_naming_strategy",
                "org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy");
        props.put("hibernate.dialect", dialectFromApplicationYml());
        return props;
    }

    /** Dialect read from {@code application.yml} ({@code spring.jpa.properties.hibernate.dialect}), not duplicated. */
    private static String dialectFromApplicationYml() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        String dialect = yaml.getObject().getProperty("spring.jpa.properties.hibernate.dialect");
        if (dialect == null) {
            throw new IllegalStateException("spring.jpa.properties.hibernate.dialect missing in application.yml");
        }
        return dialect;
    }

    /** Konfiguracja włączająca proxy {@code @Transactional} (jak {@code TransactionAutoConfiguration}). */
    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class TransactionInfrastructure {
    }

    /**
     * Buduje i odświeża kontekst.
     *
     * @param dataSource   źródło danych (pula z {@link PostgresTestDatabase})
     * @param entityTypes  encje JPA potrzebne beanom (np. {@code EmailMessage.class})
     * @param beanClasses  klasy beanów do zarejestrowania (repozytoria, serwisy); zależności
     *                     nieobjęte kontekstem dorejestruj przez {@code ctx.registerBean} w
     *                     {@code prepare}
     * @param prepare      hook wywoływany PRZED {@code refresh()} — rejestracja mocków/singletonów
     * @return odświeżony kontekst (zamknij w {@code @AfterAll})
     */
    public static AnnotationConfigApplicationContext create(
            DataSource dataSource,
            Class<?>[] entityTypes,
            Class<?>[] beanClasses,
            Consumer<AnnotationConfigApplicationContext> prepare) {
        return create(dataSource, entityTypes, beanClasses, prepare, Map.of());
    }

    /**
     * As {@link #create(DataSource, Class[], Class[], Consumer)} with extra Hibernate/JPA properties, e.g.
     * {@code hibernate.resource.beans.container} = {@code new SpringBeanContainer(beanFactory)} so that entities
     * with {@code @Convert(converter = EncryptedStringConverter.class)} get a Spring-built converter (Boot does this
     * in the real application; the bare harness does not).
     */
    public static AnnotationConfigApplicationContext create(
            DataSource dataSource,
            Class<?>[] entityTypes,
            Class<?>[] beanClasses,
            Consumer<AnnotationConfigApplicationContext> prepare,
            Map<String, Object> extraJpaProperties) {

        LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
        emfBean.setDataSource(dataSource);
        emfBean.setManagedTypes(PersistenceManagedTypes.of(
                Arrays.stream(entityTypes).map(Class::getName).toArray(String[]::new)));
        emfBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        emfBean.setPersistenceUnitName("test-pu");
        Map<String, Object> jpaProperties = new HashMap<>();
        jpaProperties.put("hibernate.hbm2ddl.auto", "none");
        jpaProperties.put("jakarta.persistence.query.timeout", 5000);
        jpaProperties.putAll(extraJpaProperties);
        emfBean.setJpaPropertyMap(jpaProperties);
        emfBean.afterPropertiesSet();
        EntityManagerFactory emf = emfBean.getObject();

        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.getBeanFactory().registerSingleton("dataSource", dataSource);
        ctx.getBeanFactory().registerSingleton("entityManagerFactory", emf);
        ctx.getBeanFactory().registerSingleton("transactionManager", new JpaTransactionManager(emf));
        ctx.register(TransactionInfrastructure.class);
        ctx.register(beanClasses);
        if (prepare != null) {
            prepare.accept(ctx);
        }
        ctx.refresh();
        return ctx;
    }

    /** Zamyka kontekst wraz z {@code EntityManagerFactory} (rejestrowanym jako singleton — nie jest zamykany przez kontekst). */
    public static void close(AnnotationConfigApplicationContext ctx) {
        if (ctx == null) {
            return;
        }
        EntityManagerFactory emf = ctx.getBean(EntityManagerFactory.class);
        ctx.close();
        if (emf.isOpen()) {
            emf.close();
        }
    }
}
