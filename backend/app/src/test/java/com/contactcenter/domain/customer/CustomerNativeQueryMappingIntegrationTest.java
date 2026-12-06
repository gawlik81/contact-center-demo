package com.contactcenter.domain.customer;

import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-276: all {@code CustomerRepository} reads that use {@code Customer.class} as the native {@code resultClass}
 * (phone / e-mail / externalId lookups, fuzzy search, paging) on real Hibernate + Postgres. {@code Customer} maps four
 * JSONB columns ({@code List<String>}, {@code Map}) through {@code @JdbcTypeCode(SqlTypes.JSON)}.
 */
@DisplayName("BE-276: CustomerRepository - natywne zapytania z resultClass Customer (prawdziwy Hibernate + Postgres)")
class CustomerNativeQueryMappingIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static CustomerRepository repository;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be276_customer_role", new Class<?>[]{CustomerRepository.class}, "customer");
        seed = fx.seed();
        repository = fx.bean(CustomerRepository.class);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private UUID insertCustomer(UUID tenantId, String first, String last, String phone, String email, String externalId) {
        UUID id = UUID.randomUUID();
        seed.update("""
                INSERT INTO customer (customer_id, tenant_id, first_name, last_name, external_id, phone, email,
                                      custom_fields, gdpr_consent, source, is_deleted)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb),
                        '{"segment":"gold","score":7}'::jsonb, '{"marketing":true}'::jsonb, 'IMPORT', FALSE)
                """, id, tenantId, first, last, externalId, "[\"" + phone + "\"]", "[\"" + email + "\"]");
        return id;
    }

    private static void assertMapped(Customer c, UUID id, UUID tenantId, String phone, String email, String externalId) {
        assertThat(c.getCustomerId()).isEqualTo(id);
        assertThat(c.getTenantId()).isEqualTo(tenantId);
        assertThat(c.getFirstName()).isEqualTo("Zofia");
        assertThat(c.getLastName()).isEqualTo("Wisniewska");
        assertThat(c.getExternalId()).isEqualTo(externalId);
        assertThat(c.getPhone()).containsExactly(phone);
        assertThat(c.getEmail()).containsExactly(email);
        assertThat(c.getCustomFields()).containsEntry("segment", "gold").containsEntry("score", 7);
        assertThat(c.getGdprConsent()).containsEntry("marketing", true);
        assertThat(c.getSource()).isEqualTo("IMPORT");
        assertThat(c.isDeleted()).isFalse();
        assertThat(c.getVersion()).isNotNull();
        assertThat(c.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("findByPhoneNumber / findByEmail / findByExternalId: niepusty wynik, pola JSONB zmapowane")
    void lookupsAreHydrated() {
        UUID tenantId = fx.newTenant("BE-276 customer");
        String phone = "+48501" + (100000 + (int) (Math.random() * 899999));
        String email = "zofia-" + tenantId + "@example.com";
        String ext = "EXT-" + tenantId;
        UUID id = insertCustomer(tenantId, "Zofia", "Wisniewska", phone, email, ext);

        assertMapped(repository.findByPhoneNumber(phone, tenantId).orElseThrow(), id, tenantId, phone, email, ext);
        assertMapped(repository.findByEmail(email, tenantId).orElseThrow(), id, tenantId, phone, email, ext);
        assertMapped(repository.findByExternalId(ext, tenantId).orElseThrow(), id, tenantId, phone, email, ext);
    }

    @Test
    @DisplayName("findByTenantIdPaged / searchByQuery: niepusty wynik, pola JSONB zmapowane")
    void listAndSearchAreHydrated() {
        UUID tenantId = fx.newTenant("BE-276 customer list");
        UUID id = insertCustomer(tenantId, "Zofia", "Wisniewska", "+48502000111", "z@example.com", "EXT-LIST");

        List<Customer> page = repository.findByTenantIdPaged(tenantId, 0, 10);
        List<Customer> search = repository.searchByQuery(tenantId, "Wisniewska", 10);

        assertThat(page).hasSize(1);
        assertMapped(page.get(0), id, tenantId, "+48502000111", "z@example.com", "EXT-LIST");
        assertThat(search).hasSize(1);
        assertMapped(search.get(0), id, tenantId, "+48502000111", "z@example.com", "EXT-LIST");
    }

    @Test
    @DisplayName("izolacja tenantow: klienci innego tenanta nie wyciekaja do lookupow, listy ani wyszukiwania")
    void otherTenantsCustomersDoNotLeak() {
        UUID tenantA = fx.newTenant("BE-276 customer iso A");
        UUID tenantB = fx.newTenant("BE-276 customer iso B");
        insertCustomer(tenantA, "Zofia", "Wisniewska", "+48503000222", "iso@example.com", "EXT-ISO");

        assertThat(repository.findByPhoneNumber("+48503000222", tenantB)).isEmpty();
        assertThat(repository.findByEmail("iso@example.com", tenantB)).isEmpty();
        assertThat(repository.findByExternalId("EXT-ISO", tenantB)).isEmpty();
        assertThat(repository.findByTenantIdPaged(tenantB, 0, 10)).isEmpty();
        assertThat(repository.searchByQuery(tenantB, "Wisniewska", 10)).isEmpty();
    }
}
