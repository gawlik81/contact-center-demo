package com.contactcenter.domain.customer;

import com.contactcenter.security.PhoneMasking;
import com.contactcenter.infrastructure.persistence.NativeRowValues;
import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.customer.dto.CreateCustomerRequest;
import com.contactcenter.api.customer.dto.CustomerLookupResponse;
import com.contactcenter.api.customer.dto.AgentCustomerResponse;
import com.contactcenter.api.customer.dto.CustomerResponse;
import com.contactcenter.api.customer.dto.UpdateCustomerRequest;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.infrastructure.aspect.Audited;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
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
 * Serwis domenowy zarządzający profilami klientów końcowych.
 *
 * <p>Implementuje BE-025: Customer CRUD API z fuzzy search, paginacją,
 * anonimizacją RODO i auto-tworzeniem profilu z nieznanego połączenia.
 *
 * <p>Bezpieczeństwo:
 * <ul>
 *   <li>Każdy odczyt i zapis filtruje po tenantId z TenantContext lub parametru</li>
 *   <li>Cross-tenant guard przez {@code assertSameTenant()} w repozytorium</li>
 *   <li>Operacje modyfikujące logują zdarzenia audytowe przez {@link Audited}</li>
 * </ul>
 *
 * <p>Fuzzy search używa PostgreSQL funkcji {@code search_customers()} z trigram
 * indeksem GIN – czas odpowiedzi < 1s (NFR-P03).
 */
@Slf4j
@Service
@RequiredArgsConstructor
class CustomerServiceImpl implements CustomerService {

    private static final int DEFAULT_SEARCH_LIMIT = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final CustomerRepository customerRepository;
    private final RabbitTemplate rabbitTemplate;

    // =========================================================================
    // Tworzenie klienta
    // =========================================================================

    /**
     * Tworzy nowy profil klienta w tenancie.
     *
     * <p>Po zapisie publikuje event {@code customer.created} do RabbitMQ.
     *
     * @param request  dane nowego klienta
     * @param tenantId UUID tenanta z TenantContext
     * @return DTO nowo utworzonego klienta
     */
    @Transactional
    @Audited(action = "CUSTOMER_CREATED", entityType = "CUSTOMER", entityIdResultAccessor = "customerId")
    @Override
    public CustomerResponse createCustomer(CreateCustomerRequest request, UUID tenantId) {
        // Normalizacja: pusty/blank string traktujemy jako "brak externalId" (NULL), nie dosłowny "".
        // Partial unique index (V079) wyklucza tylko wartości IS NOT NULL – zapisanie "" ominęłoby
        // ochronę unikalności dla wielu klientów z pustym externalId.
        String normalizedExternalId = (request.externalId() == null || request.externalId().isBlank())
                ? null : request.externalId().trim();

        if (normalizedExternalId != null) {
            customerRepository.findByExternalId(normalizedExternalId, tenantId)
                    .ifPresent(existing -> {
                        throw new ConflictException(
                                "Klient z identyfikatorem zewnętrznym '" + normalizedExternalId + "' już istnieje");
                    });
        }

        Customer customer = Customer.builder()
                .tenantId(tenantId)
                .firstName(request.firstName())
                .lastName(request.lastName())
                .externalId(normalizedExternalId)
                .phone(request.phone() != null ? new ArrayList<>(request.phone()) : new ArrayList<>())
                .email(request.email() != null ? new ArrayList<>(request.email()) : new ArrayList<>())
                .customFields(request.customFields() != null
                        ? new HashMap<>(request.customFields()) : new HashMap<>())
                .gdprConsent(request.gdprConsent() != null
                        ? new HashMap<>(request.gdprConsent()) : defaultGdprConsent())
                .source(request.source() != null ? request.source() : "MANUAL")
                .deleted(false)
                .build();

        Customer saved = customerRepository.save(customer);

        log.info("[CustomerService] Utworzono klienta: customerId={}, tenantId={}, source={}",
                saved.getCustomerId(), tenantId, saved.getSource());

        publishCustomerCreatedEvent(saved);

        return CustomerResponse.from(saved);
    }

    // =========================================================================
    // Wyszukiwanie (fuzzy search)
    // =========================================================================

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
    @Transactional(readOnly = true)
    @Override
    public List<CustomerResponse> searchCustomers(String query, UUID tenantId, Integer limit) {
        int effectiveLimit = (limit == null || limit <= 0)
                ? DEFAULT_SEARCH_LIMIT
                : Math.min(limit, MAX_PAGE_SIZE);

        log.debug("[CustomerService] Fuzzy search: query='{}', tenant={}, limit={}", query, tenantId, effectiveLimit);

        List<Customer> results = customerRepository.searchByQuery(tenantId, query, effectiveLimit);

        return results.stream()
                .map(c -> {
                    Instant lastContactAt = customerRepository
                            .findLastContactAtForCustomer(c.getCustomerId(), tenantId)
                            .orElse(null);
                    return CustomerResponse.from(c, lastContactAt);
                })
                .toList();
    }

    // =========================================================================
    // Lista klientów z paginacją
    // =========================================================================

    /**
     * Lista klientów tenanta z paginacją offset-based.
     *
     * @param tenantId UUID tenanta
     * @param page     numer strony (0-based)
     * @param size     rozmiar strony (max 100)
     * @return mapa z kluczami: content (lista), page, size, totalElements, totalPages
     */
    @Transactional(readOnly = true)
    @Override
    public PagedResponse<CustomerResponse> listCustomers(UUID tenantId, int page, int size) {
        int effectiveSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int effectivePage = Math.max(page, 0);

        List<Customer> customers = customerRepository.findByTenantIdPaged(tenantId, effectivePage, effectiveSize);
        long totalElements = customerRepository.countByTenantId(tenantId);
        int totalPages = (int) Math.ceil((double) totalElements / effectiveSize);

        List<CustomerResponse> content = customers.stream()
                .map(c -> {
                    Instant lastContactAt = customerRepository
                            .findLastContactAtForCustomer(c.getCustomerId(), tenantId)
                            .orElse(null);
                    return CustomerResponse.from(c, lastContactAt);
                })
                .toList();

        return new PagedResponse<>(
                content,
                effectivePage,
                effectiveSize,
                totalElements,
                totalPages,
                effectivePage == 0,
                effectivePage >= totalPages - 1 || totalPages == 0
        );
    }

    // =========================================================================
    // Odczyt klienta
    // =========================================================================

    /**
     * Pobiera klienta po ID z zabezpieczeniem cross-tenant.
     *
     * @param customerId UUID klienta
     * @param tenantId   UUID tenanta
     * @return DTO klienta
     * @throws EntityNotFoundException HTTP 404 gdy klient nie istnieje lub inny tenant
     */
    @Transactional(readOnly = true)
    @Override
    public CustomerResponse getCustomer(UUID customerId, UUID tenantId) {
        Customer customer = findCustomerOrThrow(customerId, tenantId);
        return CustomerResponse.from(customer);
    }

    @Transactional(readOnly = true)
    @Override
    public AgentCustomerResponse getCustomerForAgent(UUID customerId, UUID tenantId) {
        Customer customer = findCustomerOrThrow(customerId, tenantId);
        Instant lastContactAt = customerRepository
                .findLastContactAtForCustomer(customerId, tenantId)
                .orElse(null);
        return AgentCustomerResponse.from(customer, lastContactAt);
    }

    // =========================================================================
    // Aktualizacja klienta
    // =========================================================================

    /**
     * Aktualizuje dane klienta (PATCH semantics).
     *
     * <p>Pola null w żądaniu są ignorowane – wartości pozostają bez zmian.
     * Przekazanie pustej listy phone=[] lub email=[] wyczyści tablicę.
     *
     * <p>Semantyka {@code externalId}: {@code null} (pole pominięte w JSON) = bez zmiany;
     * pusty string {@code ""} = jawne wyczyszczenie do {@code NULL} (analogicznie do
     * phone=[]/email=[]); niepusty string = ustawienie nowej wartości z weryfikacją
     * unikalności w tenancie (wykluczając bieżącego klienta) – kolizja rzuca
     * {@link ConflictException}.
     *
     * @param customerId UUID klienta
     * @param request    dane do aktualizacji (null = bez zmiany)
     * @param tenantId   UUID tenanta
     * @return DTO zaktualizowanego klienta
     * @throws EntityNotFoundException HTTP 404 gdy klient nie istnieje
     * @throws ConflictException HTTP 409 gdy nowy externalId jest już zajęty przez innego klienta
     */
    @Transactional
    @Audited(action = "CUSTOMER_UPDATED", entityType = "CUSTOMER", captureOldValue = true,
             fetchOldValueMethod = "getCustomer", entityIdParamIndex = 0)
    @Override
    public CustomerResponse updateCustomer(UUID customerId, UpdateCustomerRequest request, UUID tenantId) {
        Customer customer = findCustomerOrThrow(customerId, tenantId);

        if (request.firstName() != null) {
            customer.setFirstName(request.firstName());
        }
        if (request.lastName() != null) {
            customer.setLastName(request.lastName());
        }
        if (request.externalId() != null) {
            // "" = jawne wyczyszczenie do NULL; niepusty string = ustawienie nowej wartości.
            String normalized = request.externalId().isBlank() ? null : request.externalId().trim();
            if (normalized != null) {
                customerRepository.findByExternalId(normalized, tenantId)
                        .filter(existing -> !existing.getCustomerId().equals(customerId))
                        .ifPresent(existing -> {
                            throw new ConflictException(
                                    "Klient z identyfikatorem zewnętrznym '" + normalized + "' już istnieje");
                        });
            }
            customer.setExternalId(normalized);
        }
        if (request.phone() != null) {
            customer.setPhone(new ArrayList<>(request.phone()));
        }
        if (request.email() != null) {
            customer.setEmail(new ArrayList<>(request.email()));
        }
        if (request.customFields() != null) {
            customer.setCustomFields(new HashMap<>(request.customFields()));
        }
        if (request.gdprConsent() != null) {
            customer.setGdprConsent(new HashMap<>(request.gdprConsent()));
        }

        Customer saved = customerRepository.save(customer);
        log.info("[CustomerService] Zaktualizowano klienta: customerId={}, tenantId={}", customerId, tenantId);

        return CustomerResponse.from(saved);
    }

    // =========================================================================
    // Anonimizacja RODO (DELETE)
    // =========================================================================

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
     * @deprecated BE-129 (EPIC-30): ta ścieżka aktualizuje WYŁĄCZNIE tabelę {@code customer} (nie
     *             kontakty/callbacki/rekordy kampanii/wiadomości/S3) i nie jest już wywoływana przez
     *             {@code CustomerController} — {@code DELETE /api/customers/{id}} przekierowuje na
     *             {@code GdprService#anonymizeCustomer}, który woła funkcję SQL {@code anonymize_customer}
     *             (DB-062, pełny zakres wg macierzy DB-060) i jest jedynym źródłem wpisu audytowego
     *             {@code CUSTOMER_ANONYMIZED} (stąd usunięcie {@code @Audited} z tej metody — uniknięcie
     *             podwójnego audytu). Pozostawiona zamiast usunięcia — usunięcie z publicznego interfejsu
     *             {@link CustomerService} uznano za zbyt ryzykowne bez pewności co do wszystkich wołających
     *             poza tym repozytorium kodu; NIE wołaj jej w nowym kodzie.
     */
    @Transactional
    @Deprecated
    @Override
    public void anonymizeCustomer(UUID customerId, UUID tenantId) {
        int updated = customerRepository.anonymize(customerId, tenantId);

        if (updated == 0) {
            throw new EntityNotFoundException(
                    "Klient nie istnieje lub jest już zanonimizowany: " + customerId);
        }

        log.info("[CustomerService] Klient zanonimizowany (RODO): customerId={}, tenantId={}",
                customerId, tenantId);
    }

    // =========================================================================
    // Wyszukiwanie klienta po numerze telefonu (lookup)
    // =========================================================================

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
    @Transactional(readOnly = true)
    @Override
    public Optional<CustomerLookupResponse> lookupByPhone(String phone, UUID tenantId) {
        log.debug("[CustomerService] Lookup po numerze telefonu: phone={}, tenant={}", PhoneMasking.mask(phone), tenantId);
        return customerRepository.findByPhoneNumber(phone, tenantId)
                .map(customer -> {
                    List<CustomerLookupResponse.ContactSummaryDto> contacts =
                            fetchRecentContactsForLookup(customer.getCustomerId(), tenantId);
                    return new CustomerLookupResponse(
                            customer.getCustomerId(),
                            customer.getFirstName(),
                            customer.getLastName(),
                            customer.getExternalId(),
                            customer.getPhone() != null ? customer.getPhone() : List.of(),
                            customer.getEmail() != null ? customer.getEmail() : List.of(),
                            contacts
                    );
                });
    }

    private List<CustomerLookupResponse.ContactSummaryDto> fetchRecentContactsForLookup(
            UUID customerId, UUID tenantId) {
        try {
            List<Object[]> rows = customerRepository.findLastContactsForCustomer(customerId, tenantId, 5);
            List<CustomerLookupResponse.ContactSummaryDto> result = new ArrayList<>(rows.size());
            for (Object[] row : rows) {
                UUID contactId = row[0] instanceof UUID u ? u : (row[0] != null ? UUID.fromString(row[0].toString()) : null);
                String channel = row[1] != null ? row[1].toString() : null;
                String status = row[2] != null ? row[2].toString() : null;
                Instant started = NativeRowValues.toInstant(row[3]);
                String date = started != null ? started.toString() : null;
                String notes = row[4] != null ? row[4].toString() : null;
                result.add(new CustomerLookupResponse.ContactSummaryDto(contactId, channel, status, date, null, notes));
            }
            return result;
        } catch (Exception e) {
            log.warn("[CustomerService] Błąd pobierania ostatnich kontaktów dla customerId={}: {}",
                    customerId, e.getMessage());
            return List.of();
        }
    }

    // =========================================================================
    // Wyszukiwanie klienta po adresie email (lookup)
    // =========================================================================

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
    @Transactional(readOnly = true)
    @Override
    public Optional<CustomerLookupResponse> lookupByEmail(String email, UUID tenantId) {
        // Defensywne parsowanie RFC 2822 "Display Name <email@domain>" — na wypadek gdyby
        // klient API przekazał surowy nagłówek From: zamiast czystego adresu.
        String cleanEmail = extractEmailAddress(email);
        log.debug("[CustomerService] Lookup po adresie email: email={}, tenant={}", cleanEmail, tenantId);
        return customerRepository.findByEmail(cleanEmail, tenantId)
                .map(customer -> {
                    List<CustomerLookupResponse.ContactSummaryDto> contacts =
                            fetchRecentContactsForLookup(customer.getCustomerId(), tenantId);
                    return new CustomerLookupResponse(
                            customer.getCustomerId(),
                            customer.getFirstName(),
                            customer.getLastName(),
                            customer.getExternalId(),
                            customer.getPhone() != null ? customer.getPhone() : List.of(),
                            customer.getEmail() != null ? customer.getEmail() : List.of(),
                            contacts
                    );
                });
    }

    // =========================================================================
    // Auto-tworzenie z UNKNOWN_CALLER (RabbitMQ event)
    // =========================================================================

    /**
     * Obsługuje event przychodzącego połączenia od nieznanego numeru.
     *
     * <p>Jeśli klient z danym numerem już istnieje w tenancie, zwraca istniejący profil.
     * W przeciwnym razie tworzy nowy profil z source='AUTO'.
     *
     * <p>Nasłuchuje na exchange {@code cc.events}, routing key {@code call.unknown_caller}.
     * Wiadomość musi zawierać pola: tenantId, phone.
     *
     * @param event mapa z danymi eventu (tenantId, phone)
     */
    @RabbitListener(queues = RabbitMQConfig.QUEUE_UNKNOWN_CALLER)
    public void handleUnknownCallerEvent(Map<String, String> event) {
        try {
            String tenantIdStr = event.get("tenantId");
            String phone = event.get("phone");

            if (tenantIdStr == null || phone == null) {
                log.warn("[CustomerService] Event call.unknown_caller bez tenantId lub phone: fields={}", event.keySet());
                return;
            }

            UUID tenantId = UUID.fromString(tenantIdStr);
            handleUnknownCaller(phone, tenantId);

        } catch (Exception e) {
            log.error("[CustomerService] Błąd przetwarzania eventu call.unknown_caller: error={}",
                    e.getMessage(), e);
        }
    }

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
    @Transactional
    @Override
    public CustomerResponse handleUnknownCaller(String phone, UUID tenantId) {
        // Sprawdź czy klient z tym numerem już istnieje
        return customerRepository.findByPhoneNumber(phone, tenantId)
                .map(existing -> {
                    log.debug("[CustomerService] Znaleziono istniejącego klienta dla phone={}, tenant={}",
                            PhoneMasking.mask(phone), tenantId);
                    return CustomerResponse.from(existing);
                })
                .orElseGet(() -> {
                    log.info("[CustomerService] Auto-tworzenie profilu dla nieznanego numeru: phone={}, tenant={}",
                            PhoneMasking.mask(phone), tenantId);
                    Customer created = customerRepository.createFromUnknownCaller(tenantId, phone);
                    publishCustomerCreatedEvent(created);
                    return CustomerResponse.from(created);
                });
    }

    // =========================================================================
    // Metody dla konsumentów zewnętrznych (delegacja do CustomerRepository)
    // =========================================================================

    /**
     * Wyszukuje encję klienta po numerze telefonu w tablicy JSONB {@code phone}.
     *
     * @param phoneNumber numer telefonu do wyszukania (format E.164: "+48501234567")
     * @param tenantId    UUID tenanta – filtr RLS
     * @return Optional z pierwszą znalezioną encją {@link Customer} lub empty gdy brak
     */
    @Transactional(readOnly = true)
    @Override
    public Optional<Customer> findByPhoneNumber(String phoneNumber, UUID tenantId) {
        return customerRepository.findByPhoneNumber(phoneNumber, tenantId);
    }

    @Transactional(readOnly = true)
    @Override
    public long countByPhoneNumber(String phoneNumber, UUID tenantId) {
        return customerRepository.countByPhoneNumber(phoneNumber, tenantId);
    }

    /**
     * Wyszukuje encję klienta po adresie email w tablicy JSONB {@code email}.
     *
     * @param emailAddress adres email do wyszukania
     * @param tenantId     UUID tenanta – filtr RLS
     * @return Optional z pierwszą znalezioną encją {@link Customer} lub empty gdy brak
     */
    @Transactional(readOnly = true)
    @Override
    public Optional<Customer> findByEmail(String emailAddress, UUID tenantId) {
        return customerRepository.findByEmail(emailAddress, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> findDisplayNamesByIds(UUID tenantId, Collection<UUID> customerIds) {
        return customerRepository.findDisplayNamesByIds(tenantId, customerIds);
    }

    /**
     * Pobiera encję klienta po ID z zabezpieczeniem cross-tenant.
     *
     * @param customerId UUID klienta
     * @param tenantId   UUID tenanta
     * @return Optional z encją klienta lub empty gdy nie istnieje, inny tenant lub anonimizowany
     */
    @Transactional(readOnly = true)
    @Override
    public Optional<Customer> findById(UUID customerId, UUID tenantId) {
        return customerRepository.findById(customerId, tenantId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public boolean lockActiveForShare(UUID customerId, UUID tenantId) {
        return customerRepository.lockActiveForShare(customerId, tenantId);
    }

    /**
     * Anonimizuje dane osobowe klienta zgodnie z RODO (Art. 17).
     *
     * @param customerId UUID klienta do anonimizacji
     * @param tenantId   UUID tenanta (cross-tenant guard)
     * @return liczba zaktualizowanych wierszy (0 = klient nie istnieje lub inny tenant)
     * @deprecated BE-129 (EPIC-30): aktualizuje WYŁĄCZNIE tabelę {@code customer} — zobacz
     *             {@link #anonymizeCustomer(UUID, UUID)}. {@code GdprServiceImpl} nie woła już tej
     *             metody (woła funkcję SQL {@code anonymize_customer} przez {@code GdprRepository}).
     */
    @Transactional
    @Deprecated
    @Override
    public int anonymize(UUID customerId, UUID tenantId) {
        return customerRepository.anonymize(customerId, tenantId);
    }

    @Transactional
    @Override
    public void updateCustomFields(UUID customerId, UUID tenantId, Map<String, Object> customFields) {
        Customer customer = findCustomerOrThrow(customerId, tenantId);
        customer.setCustomFields(customFields != null ? new HashMap<>(customFields) : new HashMap<>());
        customerRepository.save(customer);
        log.debug("[CustomerService] custom_fields zastąpione: customerId={}, tenantId={}", customerId, tenantId);
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    private Customer findCustomerOrThrow(UUID customerId, UUID tenantId) {
        return customerRepository.findById(customerId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Klient nie istnieje lub nie należy do tego tenanta: " + customerId));
    }

    private Map<String, Object> defaultGdprConsent() {
        Map<String, Object> consent = new HashMap<>();
        consent.put("consent_given", false);
        return consent;
    }

    private void publishCustomerCreatedEvent(Customer customer) {
        try {
            Map<String, Object> event = Map.of(
                    "customerId", customer.getCustomerId().toString(),
                    "tenantId", customer.getTenantId().toString(),
                    "source", customer.getSource()
            );
            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.EXCHANGE_EVENTS,
                    "customer.created",
                    event
            );
            log.debug("[CustomerService] Event customer.created opublikowany: customerId={}",
                    customer.getCustomerId());
        } catch (Exception e) {
            // Failure RabbitMQ nie blokuje operacji HTTP – logujemy error
            log.error("[CustomerService] Błąd publikacji eventu customer.created: customerId={}, error={}",
                    customer.getCustomerId(), e.getMessage());
        }
    }

    /**
     * Wyodrębnia czysty adres email z formatu RFC 2822 "Display Name &lt;email@domain&gt;".
     * Jeśli format nie pasuje, zwraca oryginalny ciąg po przycięciu białych znaków.
     */
    private String extractEmailAddress(String raw) {
        if (raw == null || raw.isBlank()) return "";
        int lt = raw.lastIndexOf('<');
        int gt = raw.lastIndexOf('>');
        if (lt >= 0 && gt > lt) {
            return raw.substring(lt + 1, gt).trim();
        }
        return raw.trim();
    }
}
