package com.contactcenter.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.contactcenter.domain.campaign.Campaign;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.support.JpaTestContext;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaEntityInformation;
import org.springframework.data.jpa.repository.support.JpaEntityInformationSupport;

/**
 * BE-296: pins the {@code version} defaults of the four entities that combine {@code @Builder} with a no-arg
 * constructor. No-arg construction seeds 0; builder-created instances keep null (so Spring Data treats them as new
 * and persists instead of merging).
 */
class EntityVersionDefaultsTest {

    @Test
    void noArgConstructorSeedsVersionZero() {
        assertThat(new Campaign().getVersion()).isZero();
        assertThat(new Customer().getVersion()).isZero();
        assertThat(new Queue().getVersion()).isZero();
        assertThat(new AppUser().getVersion()).isZero();
    }

    @Test
    void builderLeavesVersionNull() {
        assertThat(Campaign.builder().build().getVersion()).isNull();
        assertThat(Customer.builder().build().getVersion()).isNull();
        assertThat(Queue.builder().build().getVersion()).isNull();
        assertThat(AppUser.builder().build().getVersion()).isNull();
    }

    @Test
    void builderKeepsOtherDefaults() {
        assertThat(Customer.builder().build().getSource()).isEqualTo("MANUAL");
        assertThat(Queue.builder().build().isActive()).isTrue();
    }

    /**
     * Spring Data's isNew rule for a wrapper {@code @Version}: new iff version == null. Builder instances are
     * "new" (persist) - unchanged by BE-296. {@code new X()} (version 0) is NOT new (merge path) - that behaviour is
     * PRE-EXISTING (the old field initializer did the same) and deliberately not changed here.
     * Uses a Hibernate metamodel bootstrapped without any database connection.
     */
    @Test
    void springDataIsNewSemantics_builderIsNew_noArgIsPreExistingMergePath() {
        StandardServiceRegistryBuilder registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false")
                // AppUser has a converter with a constructor argument (BE-375)
                .applySetting("hibernate.resource.beans.container",
                        JpaTestContext.springConverterProperties().get("hibernate.resource.beans.container"));
        MetadataSources sources = new MetadataSources(registry.build())
                .addAnnotatedClass(Campaign.class).addAnnotatedClass(Customer.class)
                .addAnnotatedClass(Queue.class).addAnnotatedClass(AppUser.class);
        try (SessionFactory sf = sources.buildMetadata().buildSessionFactory()) {
            JpaEntityInformation<Campaign, ?> campaign = JpaEntityInformationSupport.getEntityInformation(Campaign.class, sf.getMetamodel(), sf.getPersistenceUnitUtil());
            JpaEntityInformation<Customer, ?> customer = JpaEntityInformationSupport.getEntityInformation(Customer.class, sf.getMetamodel(), sf.getPersistenceUnitUtil());
            JpaEntityInformation<Queue, ?> queue = JpaEntityInformationSupport.getEntityInformation(Queue.class, sf.getMetamodel(), sf.getPersistenceUnitUtil());
            JpaEntityInformation<AppUser, ?> user = JpaEntityInformationSupport.getEntityInformation(AppUser.class, sf.getMetamodel(), sf.getPersistenceUnitUtil());

            assertThat(campaign.isNew(Campaign.builder().build())).isTrue();
            assertThat(customer.isNew(Customer.builder().build())).isTrue();
            assertThat(queue.isNew(Queue.builder().build())).isTrue();
            assertThat(user.isNew(AppUser.builder().build())).isTrue();

            assertThat(campaign.isNew(new Campaign())).isFalse();
            assertThat(customer.isNew(new Customer())).isFalse();
            assertThat(queue.isNew(new Queue())).isFalse();
            assertThat(user.isNew(new AppUser())).isFalse();
        }
    }
}
