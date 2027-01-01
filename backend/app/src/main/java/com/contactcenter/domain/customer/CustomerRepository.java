package com.contactcenter.domain.customer;

import com.contactcenter.security.PhoneMasking;
import com.contactcenter.infrastructure.persistence.NativeRowValues;
import com.contactcenter.domain.repository.TenantAwareRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Repozytorium dla encji {@link Customer}.
 *
 * <p>Rozszerza {@link TenantAwareRepository} – wszystkie zapytania wymagają
 * ustawienia kontekstu RLS przez {@code setTenantContextInDb()}.
 *
 * <p>Wyszukiwanie fuzzy używa PostgreSQL funkcji {@code search_customers()} opartej na
 * trigram similarity (GIN index {@code idx_customer_name_trgm}) – czas < 1s (PRD NFR-P03).
 *
 * <p>Wyszukiwanie po numerze telefonu używa natywnego SQL z operatorem JSONB {@code @>},
 * który korzysta z indeksu GIN {@code idx_customer_phone_gin} (V006).
 *
 * <p><strong>Encapsulation:</strong> To repozytorium jest package-private – dostęp
 * spoza pakietu {@code domain.customer} odbywa się wyłącznie przez {@link CustomerService}.
 */
@Slf4j
@Repository
class CustomerRepository extends TenantAwareRepository {

    // =========================================================================
    // Odczyt
    // =========================================================================

    /**
     * Pobiera klienta po ID z zabezpieczeniem cross-tenant.
     *
     * <p>Zwraca empty gdy klient nie istnieje, należy do innego tenanta
     * lub jest anonimizowany (is_deleted=true).
     *
     * @param customerId UUID klienta
     * @param tenantId   UUID tenanta
     * @return Optional z klientem lub empty
     */
    @Transactional(readOnly = true)
    public Optional<Customer> findById(UUID customerId, UUID tenantId) {
        setTenantContextInDb(tenantId);

        Customer customer = em.find(Customer.class, customerId);
        if (customer == null || customer.isDeleted()
                || !customer.getTenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(customer);
    }

    /**
     * DB-130 / BE-392: takes a shared row lock ({@code FOR SHARE}) on a live (not anonymised) customer of the tenant.
     *
     * <p>Pairs with {@code anonymize_customer} (V170), which takes {@code FOR NO KEY UPDATE} on the same row first:
     * the two conflict, so a writer that links new data to the customer either finishes before the anonymisation
     * collects the customer's contacts/messages, or waits for its COMMIT and then sees {@code is_deleted = true}
     * (READ COMMITTED re-evaluates the locked row). {@code FOR SHARE} (not {@code FOR KEY SHARE}) is deliberate:
     * the latter would not conflict with {@code FOR NO KEY UPDATE}. The lock lives until the end of the caller's
     * transaction, hence {@code MANDATORY}: no transaction = no lock = a silent race.
     * Lock order of every writer: customer -&gt; contact -&gt; email_message; the lock is held for the caller's whole
     * transaction (for the {@code email.sent} consumer including the EML build and the S3 put).
     *
     * @return {@code true} when the customer exists, belongs to the tenant, is not anonymised and is now locked;
     *         {@code false} when there is no such row (missing, other tenant, {@code is_deleted = true})
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActiveForShare(UUID customerId, UUID tenantId) {
        setTenantContextInDb(tenantId);
        return !em.createNativeQuery(
                        "SELECT 1 FROM customer WHERE customer_id = :customerId AND tenant_id = :tenantId "
                                + "AND is_deleted = false FOR SHARE")
                .setParameter("customerId", customerId)
                .setParameter("tenantId", tenantId)
                .getResultList()
                .isEmpty();
    }

    /**
     * Wyszukuje klienta po numerze telefonu w tablicy JSONB {@code phone}.
     *
     * <p>Zapytanie używa operatora JSONB {@code @>} (contains), który jest obsługiwany
     * przez indeks GIN {@code idx_customer_phone_gin} – czas lookup < 10ms przy
     * milionach rekordów.
     *
     * @param phoneNumber numer telefonu do wyszukania (format E.164: "+48501234567")
     * @param tenantId    UUID tenanta – filtr RLS (dodatkowe zabezpieczenie)
     * @return Optional z pierwszym znalezionym klientem lub empty gdy brak
     */
    @Transactional(readOnly = true)
    public Optional<Customer> findByPhoneNumber(String phoneNumber, UUID tenantId) {
        setTenantContextInDb(tenantId);

        log.debug("[CustomerRepo] Szukam klienta po telefonie: phone={}, tenant={}", PhoneMasking.mask(phoneNumber), tenantId);

        @SuppressWarnings("unchecked")
        List<Customer> results = em.createNativeQuery(
                        """
                        SELECT * FROM customer
                        WHERE tenant_id = CAST(:tenantId AS uuid)
                          AND phone @> to_jsonb(CAST(:phone AS text))
                          AND is_deleted = false
                        LIMIT 1
                        """,
                        Customer.class)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("phone", phoneNumber)
                .getResultList();

        if (results.isEmpty()) {
            log.debug("[CustomerRepo] Klient nie znaleziony dla phone={}, tenant={}", PhoneMasking.mask(phoneNumber), tenantId);
            return Optional.empty();
        }

        Customer customer = results.get(0);
        log.debug("[CustomerRepo] Znaleziono klienta: customerId={}, tenant={}", customer.getCustomerId(), tenantId);
        return Optional.of(customer);
    }

    /**
     * Liczy klientów tenanta z podanym numerem telefonu (to samo dopasowanie co {@link #findByPhoneNumber}).
     *
     * @param phoneNumber numer telefonu (format E.164)
     * @param tenantId    UUID tenanta
     * @return liczba nieusuniętych klientów z tym numerem
     */
    @Transactional(readOnly = true)
    public long countByPhoneNumber(String phoneNumber, UUID tenantId) {
        setTenantContextInDb(tenantId);

        Number count = (Number) em.createNativeQuery(
                        """
                        SELECT COUNT(*) FROM customer
                        WHERE tenant_id = CAST(:tenantId AS uuid)
                          AND phone @> to_jsonb(CAST(:phone AS text))
                          AND is_deleted = false
                        """)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("phone", phoneNumber)
                .getSingleResult();
        return count.longValue();
    }

    /**
     * Wyszukuje klienta po adresie email w tablicy JSONB {@code email}.
     *
     * <p>Zapytanie używa operatora JSONB {@code @>} (contains), który jest obsługiwany
     * przez indeks GIN {@code idx_customer_email_gin} (V006).
     * Używane do deduplikacji podczas importu CSV (BE-026).
     *
     * @param emailAddress adres email do wyszukania
     * @param tenantId     UUID tenanta – filtr RLS
     * @return Optional z pierwszym znalezionym klientem lub empty gdy brak
     */
    @Transactional(readOnly = true)
    public Optional<Customer> findByEmail(String emailAddress, UUID tenantId) {
        setTenantContextInDb(tenantId);

        log.debug("[CustomerRepo] Szukam klienta po email: email={}, tenant={}", emailAddress, tenantId);

        @SuppressWarnings("unchecked")
        List<Customer> results = em.createNativeQuery(
                        """
                        SELECT * FROM customer
                        WHERE tenant_id = CAST(:tenantId AS uuid)
                          AND email @> to_jsonb(CAST(:email AS text))
                          AND is_deleted = false
                        LIMIT 1
                        """,
                        Customer.class)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("email", emailAddress)
                .getResultList();

        if (results.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(results.get(0));
    }

    /**
     * Wyszukuje klienta po zewnętrznym identyfikatorze (np. z systemu CRM).
     *
     * <p>Kolumna {@code external_id} jest opcjonalna i unikalna w obrębie tenanta
     * dla aktywnych, nie-zanonimizowanych rekordów (zobacz
     * V079__add_external_id_to_customer.sql). Używane do walidacji unikalności
     * przy tworzeniu/aktualizacji klienta.
     *
     * @param externalId zewnętrzny identyfikator klienta
     * @param tenantId   UUID tenanta – filtr RLS
     * @return Optional z pierwszym znalezionym klientem lub empty gdy brak
     */
    @Transactional(readOnly = true)
    public Optional<Customer> findByExternalId(String externalId, UUID tenantId) {
        setTenantContextInDb(tenantId);

        log.debug("[CustomerRepo] Szukam klienta po external_id: externalId={}, tenant={}", externalId, tenantId);

        @SuppressWarnings("unchecked")
        List<Customer> results = em.createNativeQuery(
                        """
                        SELECT * FROM customer
                        WHERE tenant_id = CAST(:tenantId AS uuid)
                          AND external_id = :externalId
                          AND is_deleted = false
                        LIMIT 1
                        """,
                        Customer.class)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("externalId", externalId)
                .getResultList();

        if (results.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(results.get(0));
    }

    // =========================================================================
    // Fuzzy search
    // =========================================================================

    /**
     * Fuzzy search klientów przez PostgreSQL funkcję {@code search_customers()}.
     *
     * <p>Funkcja używa trigram similarity (GIN index {@code idx_customer_name_trgm})
     * oraz JSONB containment dla phone i email.
     * Czas odpowiedzi < 1s (NFR-P03) dzięki indeksom z V006.
     *
     * <p>Wywoływane przez natywne SQL JPA – nie przez Hibernate JPQL,
     * żeby umożliwić plannerowi PostgreSQL użycie trigram indeksów.
     *
     * @param tenantId UUID tenanta
     * @param query    fraza wyszukiwania (imię, nazwisko, telefon, email)
     * @param limit    maksymalna liczba wyników
     * @return lista dopasowanych klientów, posortowana malejąco wg similarity
     */
    @Transactional(readOnly = true)
    public List<Customer> searchByQuery(UUID tenantId, String query, int limit) {
        setTenantContextInDb(tenantId);

        log.debug("[CustomerRepo] Fuzzy search: query='{}', tenant={}, limit={}", query, tenantId, limit);

        @SuppressWarnings("unchecked")
        List<Customer> results = em.createNativeQuery(
                        "SELECT * FROM search_customers(CAST(:tenantId AS uuid), :query, :limit)",
                        Customer.class)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("query", query)
                .setParameter("limit", limit)
                .getResultList();

        log.debug("[CustomerRepo] Fuzzy search zwróciło {} wyników dla query='{}'", results.size(), query);
        return results;
    }

    // =========================================================================
    // Paginacja
    // =========================================================================

    /**
     * Lista klientów tenanta z paginacją offset-based.
     *
     * <p>Sortowanie: created_at DESC (najnowsi pierwsi).
     * Korzysta z indeksu {@code idx_customer_tenant_created} (tenant_id, created_at DESC).
     *
     * @param tenantId UUID tenanta
     * @param page     numer strony (0-based)
     * @param size     rozmiar strony
     * @return lista klientów (is_deleted=false) w ramach tenanta
     */
    @Transactional(readOnly = true)
    public List<Customer> findByTenantIdPaged(UUID tenantId, int page, int size) {
        setTenantContextInDb(tenantId);

        long offset = (long) page * size;
        log.debug("[CustomerRepo] Lista klientów: tenant={}, page={}, size={}, offset={}",
                tenantId, page, size, offset);

        @SuppressWarnings("unchecked")
        List<Customer> results = em.createNativeQuery(
                        """
                        SELECT * FROM customer
                        WHERE tenant_id = CAST(:tenantId AS uuid)
                          AND is_deleted = false
                        ORDER BY created_at DESC
                        LIMIT :size OFFSET :offset
                        """,
                        Customer.class)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("size", size)
                .setParameter("offset", offset)
                .getResultList();

        log.debug("[CustomerRepo] Znaleziono {} klientów (page={}, size={})", results.size(), page, size);
        return results;
    }

    /**
     * Zlicza wszystkich klientów tenanta (is_deleted=false) – do metadanych paginacji.
     *
     * @param tenantId UUID tenanta
     * @return łączna liczba klientów
     */
    @Transactional(readOnly = true)
    public long countByTenantId(UUID tenantId) {
        setTenantContextInDb(tenantId);

        Number count = (Number) em.createNativeQuery(
                        """
                        SELECT COUNT(*) FROM customer
                        WHERE tenant_id = CAST(:tenantId AS uuid)
                          AND is_deleted = false
                        """)
                .setParameter("tenantId", tenantId.toString())
                .getSingleResult();

        return count.longValue();
    }

    // =========================================================================
    // Zapis
    // =========================================================================

    /**
     * Zapisuje lub aktualizuje klienta.
     *
     * <p>Przed zapisem waliduje przynależność do tenanta ({@code assertSameTenant}).
     *
     * @param customer encja klienta do zapisu
     * @return zapisana encja (ze wygenerowanym ID jeśli nowa)
     */
    @Transactional
    public Customer save(Customer customer) {
        assertSameTenant(customer.getTenantId());
        setTenantContextInDb(customer.getTenantId());

        if (customer.getCustomerId() == null) {
            em.persist(customer);
            log.info("[CustomerRepo] Utworzono klienta: tenant={}, source={}",
                    customer.getTenantId(), customer.getSource());
            return customer;
        }

        Customer merged = em.merge(customer);
        log.debug("[CustomerRepo] Zaktualizowano klienta: customerId={}, tenant={}",
                merged.getCustomerId(), merged.getTenantId());
        return merged;
    }

    // =========================================================================
    // Anonimizacja RODO
    // =========================================================================

    /**
     * Anonimizuje dane osobowe klienta zgodnie z RODO (Art. 17 – prawo do bycia zapomnianym).
     *
     * <p>Implementacja:
     * <ul>
     *   <li>first_name, last_name → 'ANONYMIZED'</li>
     *   <li>phone, email → '[]' (puste tablice JSONB)</li>
     *   <li>is_deleted → true (soft delete – historia kontaktów zachowana)</li>
     * </ul>
     *
     * <p>Rekord pozostaje w bazie (historia kontaktów musi być zachowana dla rozliczeń).
     * Natywne UPDATE zamiast JPA merge – atomowa operacja, nie ładuje encji do pamięci.
     *
     * @param customerId UUID klienta do anonimizacji
     * @param tenantId   UUID tenanta (cross-tenant guard)
     * @return liczba zaktualizowanych wierszy (0 = klient nie istnieje lub inny tenant)
     * @deprecated BE-129 (EPIC-30): aktualizuje WYŁĄCZNIE {@code customer} (nie kontakty/callbacki/
     *             rekordy kampanii/wiadomości/S3). Aktywna ścieżka anonimizacji woła funkcję SQL
     *             {@code anonymize_customer} (DB-062) przez {@code domain.gdpr.GdprRepository}.
     */
    @Transactional
    @Deprecated
    public int anonymize(UUID customerId, UUID tenantId) {
        setTenantContextInDb(tenantId);

        log.info("[CustomerRepo] Anonimizacja klienta (RODO): customerId={}, tenant={}",
                customerId, tenantId);

        int updated = em.createNativeQuery(
                        """
                        UPDATE customer
                        SET first_name  = 'ANONYMIZED',
                            last_name   = 'ANONYMIZED',
                            phone       = '[]'::jsonb,
                            email       = '[]'::jsonb,
                            is_deleted  = TRUE,
                            updated_at  = NOW()
                        WHERE customer_id = CAST(:customerId AS uuid)
                          AND tenant_id   = CAST(:tenantId AS uuid)
                          AND is_deleted  = FALSE
                        """)
                .setParameter("customerId", customerId.toString())
                .setParameter("tenantId", tenantId.toString())
                .executeUpdate();

        if (updated > 0) {
            log.info("[CustomerRepo] Klient zanonimizowany: customerId={}, tenant={}", customerId, tenantId);
        } else {
            log.warn("[CustomerRepo] Anonimizacja nie znalazła rekordu: customerId={}, tenant={}",
                    customerId, tenantId);
        }

        return updated;
    }

    // =========================================================================
    // Auto-tworzenie z nieznanego połączenia (UNKNOWN_CALLER)
    // =========================================================================

    /**
     * Tworzy profil klienta z przychodzącego połączenia od nieznanego numeru.
     *
     * <p>Wywoływane przez {@code CustomerService.handleUnknownCaller()} na podstawie
     * eventu RabbitMQ. Source='AUTO' identyfikuje profile auto-tworzone przez system.
     *
     * @param tenantId UUID tenanta
     * @param phone    numer telefonu dzwoniącego (format E.164)
     * @return nowo utworzony profil klienta
     */
    @Transactional
    public Customer createFromUnknownCaller(UUID tenantId, String phone) {
        log.info("[CustomerRepo] Auto-tworzenie klienta z nieznanego numeru: phone={}, tenant={}",
                PhoneMasking.mask(phone), tenantId);

        List<String> phones = new ArrayList<>();
        phones.add(phone);

        Customer customer = Customer.builder()
                .tenantId(tenantId)
                .phone(phones)
                .email(new ArrayList<>())
                .customFields(new HashMap<>())
                .gdprConsent(new HashMap<>())
                .source("AUTO")
                .deleted(false)
                .build();

        // Pomiń assertSameTenant – kontekst może nie być ustawiony przy async event
        setTenantContextInDb(tenantId);
        em.persist(customer);

        log.info("[CustomerRepo] Auto-utworzono klienta: customerId={}, phone={}, tenant={}",
                customer.getCustomerId(), PhoneMasking.mask(phone), tenantId);
        return customer;
    }

    /**
     * Bulk display-name lookup (one query), tenant condition explicit in the query (RLS is a second line).
     * Anonymized customers and blank names are omitted.
     */
    @Transactional(readOnly = true)
    public Map<UUID, String> findDisplayNamesByIds(UUID tenantId, Collection<UUID> customerIds) {
        Map<UUID, String> names = new HashMap<>();
        if (customerIds == null || customerIds.isEmpty()) {
            return names;
        }
        setTenantContextInDb(tenantId);

        List<Object[]> rows = em.createQuery(
                        "SELECT c.customerId, c.firstName, c.lastName FROM Customer c " +
                        "WHERE c.tenantId = :tenantId AND c.customerId IN :ids AND c.deleted = false",
                        Object[].class)
                .setParameter("tenantId", tenantId)
                .setParameter("ids", customerIds)
                .getResultList();
        for (Object[] row : rows) {
            String first = row[1] == null ? "" : ((String) row[1]).trim();
            String last = row[2] == null ? "" : ((String) row[2]).trim();
            String full = (first + " " + last).trim();
            if (!full.isEmpty()) {
                names.put((UUID) row[0], full);
            }
        }
        return names;
    }

    // =========================================================================
    // Metody pomocnicze (historia kontaktów – istniejąca funkcjonalność)
    // =========================================================================

    /**
     * Pobiera czas ostatniego zakończonego kontaktu dla podanego klienta.
     *
     * <p>Używane przez listing i fuzzy search klientów w Agent Desktop
     * do wypełnienia pola {@code lastContactAt} w {@code CustomerResponse}.
     * Wyklucza kontakty aktywne (QUEUED, ACTIVE, ON_HOLD) – analogicznie do
     * {@link #findLastContactsForCustomer}.
     *
     * @param customerId UUID klienta
     * @param tenantId   UUID tenanta
     * @return Optional z {@code started_at} ostatniego kontaktu lub empty gdy brak
     */
    @Transactional(readOnly = true)
    public Optional<Instant> findLastContactAtForCustomer(UUID customerId, UUID tenantId) {
        setTenantContextInDb(tenantId);

        @SuppressWarnings("unchecked")
        List<Object> rows = em.createNativeQuery(
                        """
                        SELECT started_at
                        FROM contact
                        WHERE tenant_id  = CAST(:tenantId AS uuid)
                          AND customer_id = CAST(:customerId AS uuid)
                          AND status NOT IN ('QUEUED', 'ACTIVE', 'ON_HOLD')
                        ORDER BY started_at DESC
                        LIMIT 1
                        """)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("customerId", customerId.toString())
                .getResultList();

        if (rows.isEmpty() || rows.get(0) == null) {
            return Optional.empty();
        }
        Object result = rows.get(0);
        return Optional.of(NativeRowValues.toInstant(result));
    }

    /**
     * Pobiera ostatnie N kontaktów klienta.
     *
     * <p>Używa natywnego SQL (nie JPQL) – tabela {@code contact} jest partycjonowana
     * (RANGE po started_at), co wyklucza standardowe JPA JOIN/lazy loading.
     * Natywne zapytanie pozwala plannerowi PostgreSQL efektywnie korzystać
     * z indeksu {@code idx_contact_customer_history}.
     *
     * @param customerId UUID klienta
     * @param tenantId   UUID tenanta
     * @param limit      maksymalna liczba zwracanych rekordów
     * @return lista rekordów kontaktów jako Object[] (contact_id, channel, status, started_at, notes)
     */
    @Transactional(readOnly = true)
    public List<Object[]> findLastContactsForCustomer(UUID customerId, UUID tenantId, int limit) {
        setTenantContextInDb(tenantId);

        log.debug("[CustomerRepo] Pobieranie ostatnich {} kontaktów: customerId={}, tenant={}",
                limit, customerId, tenantId);

        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery(
                        """
                        SELECT contact_id, channel::text, status::text, started_at, notes
                        FROM contact
                        WHERE tenant_id = CAST(:tenantId AS uuid)
                          AND customer_id = CAST(:customerId AS uuid)
                          AND status NOT IN ('QUEUED', 'ACTIVE', 'ON_HOLD')
                        ORDER BY started_at DESC
                        LIMIT :limit
                        """)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("customerId", customerId.toString())
                .setParameter("limit", limit)
                .getResultList();

        log.debug("[CustomerRepo] Znaleziono {} kontaktów dla customerId={}", rows.size(), customerId);
        return rows;
    }
}
