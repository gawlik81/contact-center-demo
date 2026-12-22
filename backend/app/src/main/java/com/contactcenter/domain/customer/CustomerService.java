package com.contactcenter.domain.customer;

import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.customer.dto.CreateCustomerRequest;
import com.contactcenter.api.customer.dto.CustomerLookupResponse;
import com.contactcenter.api.customer.dto.AgentCustomerResponse;
import com.contactcenter.api.customer.dto.CustomerResponse;
import com.contactcenter.api.customer.dto.UpdateCustomerRequest;
import jakarta.persistence.EntityNotFoundException;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Serwis domenowy zarządzający profilami klientów końcowych.
 *
 * <p>Implementuje BE-025: Customer CRUD API z fuzzy search, paginacją,
 * anonimizacją RODO i auto-tworzeniem profilu z nieznanego połączenia.
 *
 * <p>Bezpieczeństwo:
 * <ul>
 *   <li>Każdy odczyt i zapis filtruje po tenantId z TenantContext lub parametru</li>
 *   <li>Cross-tenant guard przez {@code assertSameTenant()} w repozytorium</li>
 *   <li>Operacje modyfikujące logują zdarzenia audytowe przez {@code @Audited}</li>
 * </ul>
 *
 * <p>Fuzzy search używa PostgreSQL funkcji {@code search_customers()} z trigram
 * indeksem GIN – czas odpowiedzi < 1s (NFR-P03).
 */
public interface CustomerService {

    /**
     * Tworzy nowy profil klienta w tenancie.
     *
     * <p>Po zapisie publikuje event {@code customer.created} do RabbitMQ.
     *
     * @param request  dane nowego klienta
     * @param tenantId UUID tenanta z TenantContext
     * @return DTO nowo utworzonego klienta
     */
    CustomerResponse createCustomer(CreateCustomerRequest request, UUID tenantId);

    /**
     * Wyszukuje klientów przez fuzzy search (trigram similarity).
     *
     * <p>Wywołuje PostgreSQL funkcję {@code search_customers()} z indeksem GIN.
     * Wyniki posortowane malejąco wg similarity score.
     *
     * @param query    fraza wyszukiwania (imię/nazwisko, telefon, email)
     * @param tenantId UUID tenanta
     * @param limit    maksymalna liczba wyników (domyślnie 20)
     * @return lista dopasowanych klientów jako DTO
     */
    java.util.List<CustomerResponse> searchCustomers(String query, UUID tenantId, Integer limit);

    /**
     * Lista klientów tenanta z paginacją offset-based.
     *
     * @param tenantId UUID tenanta
     * @param page     numer strony (0-based)
     * @param size     rozmiar strony (max 100)
     * @return strona klientów z metadanymi paginacji
     */
    PagedResponse<CustomerResponse> listCustomers(UUID tenantId, int page, int size);

    /**
     * Pobiera klienta po ID z zabezpieczeniem cross-tenant.
     *
     * @param customerId UUID klienta
     * @param tenantId   UUID tenanta
     * @return DTO klienta
     * @throws EntityNotFoundException HTTP 404 gdy klient nie istnieje lub inny tenant
     */
    CustomerResponse getCustomer(UUID customerId, UUID tenantId);

    /**
     * Jak {@link #getCustomer}, ale zwraca DTO ograniczone do pól karty klienta dla roli AGENT (BE-363).
     *
     * @throws EntityNotFoundException HTTP 404 gdy klient nie istnieje, jest zanonimizowany lub inny tenant
     */
    AgentCustomerResponse getCustomerForAgent(UUID customerId, UUID tenantId);

    /**
     * Aktualizuje dane klienta (PATCH semantics).
     *
     * <p>Pola null w żądaniu są ignorowane – wartości pozostają bez zmian.
     * Przekazanie pustej listy phone=[] lub email=[] wyczyści tablicę.
     *
     * @param customerId UUID klienta
     * @param request    dane do aktualizacji (null = bez zmiany)
     * @param tenantId   UUID tenanta
     * @return DTO zaktualizowanego klienta
     * @throws EntityNotFoundException HTTP 404 gdy klient nie istnieje
     */
    CustomerResponse updateCustomer(UUID customerId, UpdateCustomerRequest request, UUID tenantId);

    /**
     * Anonimizuje dane osobowe klienta zgodnie z RODO Art. 17.
     *
     * <p>Operacja jest nieodwracalna. Rekord pozostaje w bazie (historia kontaktów
     * jest zachowana dla rozliczeń), ale wszystkie PII są zastępowane przez 'ANONYMIZED'.
     *
     * <p>Anonimizuje:
     * <ul>
     *   <li>first_name → 'ANONYMIZED'</li>
     *   <li>last_name → 'ANONYMIZED'</li>
     *   <li>phone → []</li>
     *   <li>email → []</li>
     *   <li>is_deleted → true</li>
     * </ul>
     *
     * @param customerId UUID klienta do anonimizacji
     * @param tenantId   UUID tenanta
     * @throws EntityNotFoundException HTTP 404 gdy klient nie istnieje lub już anonimizowany
     * @deprecated BE-129 (EPIC-30): aktualizuje WYŁĄCZNIE tabelę {@code customer}. Aktywna ścieżka
     *             anonimizacji to {@code GdprService#anonymizeCustomer} (funkcja SQL
     *             {@code anonymize_customer}, DB-062 — pełny zakres wg macierzy DB-060 + sprzątanie S3).
     */
    @Deprecated
    void anonymizeCustomer(UUID customerId, UUID tenantId);

    /**
     * Wyszukuje klienta po numerze telefonu bez auto-tworzenia profilu.
     *
     * <p>Używane przez agenta do identyfikacji klienta przy odbieraniu połączenia.
     * W odróżnieniu od {@link #handleUnknownCaller} nie tworzy profilu gdy klient
     * nie zostanie znaleziony – zamiast tego zwraca pusty Optional.
     *
     * @param phone    numer telefonu do wyszukania
     * @param tenantId UUID tenanta
     * @return Optional z DTO klienta lub empty gdy nie znaleziono
     */
    Optional<CustomerLookupResponse> lookupByPhone(String phone, UUID tenantId);

    /**
     * Wyszukuje klienta po adresie email bez auto-tworzenia profilu.
     *
     * <p>Używane przez agenta do identyfikacji klienta przy obsłudze wiadomości email.
     * Analogicznie do {@link #lookupByPhone} – zwraca pusty Optional gdy klient nie istnieje.
     *
     * @param email    adres email do wyszukania
     * @param tenantId UUID tenanta
     * @return Optional z DTO klienta lub empty gdy nie znaleziono
     */
    Optional<CustomerLookupResponse> lookupByEmail(String email, UUID tenantId);

    /**
     * Tworzy lub odnajduje profil klienta dla nieznanego dzwoniącego.
     *
     * <p>Idempotentna operacja – jeśli klient z tym numerem już istnieje, zwraca go.
     * Jeśli nie istnieje, tworzy nowy profil z source='AUTO'.
     *
     * @param phone    numer telefonu dzwoniącego
     * @param tenantId UUID tenanta
     * @return profil klienta (nowy lub istniejący)
     */
    CustomerResponse handleUnknownCaller(String phone, UUID tenantId);

    // =========================================================================
    // Metody dla konsumentów zewnętrznych (delegacja do CustomerRepository)
    // =========================================================================

    /**
     * Wyszukuje encję klienta po numerze telefonu w tablicy JSONB {@code phone}.
     *
     * <p>Delegacja do {@code CustomerRepository.findByPhoneNumber}, udostępniona
     * konsumentom spoza pakietu {@code domain.customer} (np. adaptery telefonii).
     *
     * @param phoneNumber numer telefonu do wyszukania (format E.164: "+48501234567")
     * @param tenantId    UUID tenanta – filtr RLS
     * @return Optional z pierwszą znalezioną encją {@link Customer} lub empty gdy brak
     */
    Optional<Customer> findByPhoneNumber(String phoneNumber, UUID tenantId);

    /**
     * Liczy klientów tenanta z podanym numerem telefonu. Więcej niż jeden oznacza, że
     * {@link #findByPhoneNumber} wybiera dowolnego z nich.
     *
     * @param phoneNumber numer telefonu (format E.164)
     * @param tenantId    UUID tenanta – filtr RLS
     */
    long countByPhoneNumber(String phoneNumber, UUID tenantId);

    /**
     * Wyszukuje encję klienta po adresie email w tablicy JSONB {@code email}.
     *
     * <p>Delegacja do {@code CustomerRepository.findByEmail}, udostępniona
     * konsumentom spoza pakietu {@code domain.customer}.
     *
     * @param emailAddress adres email do wyszukania
     * @param tenantId     UUID tenanta – filtr RLS
     * @return Optional z pierwszą znalezioną encją {@link Customer} lub empty gdy brak
     */
    Optional<Customer> findByEmail(String emailAddress, UUID tenantId);

    /**
     * Pobiera encję klienta po ID z zabezpieczeniem cross-tenant.
     *
     * <p>Delegacja do {@code CustomerRepository.findById}, udostępniona
     * konsumentom spoza pakietu {@code domain.customer}. W odróżnieniu od
     * {@link #getCustomer} zwraca encję {@link Customer}, a nie DTO.
     *
     * @param customerId UUID klienta
     * @param tenantId   UUID tenanta
     * @return Optional z encją klienta lub empty gdy nie istnieje, inny tenant lub anonimizowany
     */
    Optional<Customer> findById(UUID customerId, UUID tenantId);

    /**
     * DB-130: locks (shared, {@code FOR SHARE}) the row of a live customer until the end of the caller's transaction,
     * so that {@code anonymize_customer} cannot run between the caller's check and its writes that link new data to
     * the customer. Requires an active transaction ({@code MANDATORY}).
     *
     * <p>Lock order of every writer: customer -&gt; contact -&gt; email_message. The share lock is held until the end of
     * the caller's whole transaction (for the {@code email.sent} consumer: the whole {@code onEmailEvent}, including
     * the EML build and the S3 put), so a concurrent anonymisation waits that long.
     *
     * @return {@code true} when the customer is live and locked; {@code false} when missing, of another tenant or
     *         anonymised (the caller must then not link anything to it)
     */
    boolean lockActiveForShare(UUID customerId, UUID tenantId);

    /**
     * Resolves customer display names ("first last", trimmed) in bulk (one query) within the tenant.
     * Customers that are unknown, anonymized (is_deleted) or have a blank name are absent from the map,
     * so callers can fall back to another label.
     *
     * @param tenantId    UUID of the tenant
     * @param customerIds customer ids to resolve (empty allowed)
     * @return map customerId to non-blank display name
     */
    Map<UUID, String> findDisplayNamesByIds(UUID tenantId, Collection<UUID> customerIds);

    /**
     * Anonimizuje dane osobowe klienta zgodnie z RODO (Art. 17).
     *
     * <p>Delegacja do {@code CustomerRepository.anonymize}, udostępniona
     * konsumentom spoza pakietu {@code domain.customer} (np. {@code GdprService}).
     * W odróżnieniu od {@link #anonymizeCustomer} nie rzuca wyjątku gdy klient
     * nie istnieje – zwraca liczbę zaktualizowanych wierszy.
     *
     * @param customerId UUID klienta do anonimizacji
     * @param tenantId   UUID tenanta (cross-tenant guard)
     * @return liczba zaktualizowanych wierszy (0 = klient nie istnieje lub inny tenant)
     * @deprecated BE-129 (EPIC-30): aktualizuje WYŁĄCZNIE tabelę {@code customer} — zobacz
     *             {@link #anonymizeCustomer(UUID, UUID)}. {@code GdprServiceImpl} nie woła już tej
     *             metody (woła funkcję SQL {@code anonymize_customer} przez {@code GdprRepository}).
     */
    @Deprecated
    int anonymize(UUID customerId, UUID tenantId);

    /**
     * Zastępuje całą zawartość {@code customer.custom_fields} (JSONB) podaną mapą.
     *
     * <p>Delegacja udostępniona konsumentom spoza pakietu {@code domain.customer} — w
     * szczególności {@code PluginContextImpl} (EPIC-28, BE-101), który woła tę metodę z
     * wynikiem złączenia istniejącego {@code custom_fields} z nowymi wartościami pluginu pod
     * namespace'em {@code plugins.<pluginKey>} (reguła anti-overloaded-column, CLAUDE.md —
     * plugin nigdy nie pisze do typowanej kolumny). Ta metoda nie scala niczego sama — caller
     * jest odpowiedzialny za przygotowanie kompletnej, finalnej mapy do zapisania.
     *
     * @param customerId   UUID klienta
     * @param tenantId     UUID tenanta (cross-tenant guard)
     * @param customFields kompletna, nowa zawartość {@code custom_fields}
     * @throws EntityNotFoundException HTTP 404 gdy klient nie istnieje lub inny tenant
     */
    void updateCustomFields(UUID customerId, UUID tenantId, java.util.Map<String, Object> customFields);
}
