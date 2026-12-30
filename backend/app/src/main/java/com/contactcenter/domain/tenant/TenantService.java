package com.contactcenter.domain.tenant;

import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.tenant.dto.CreateTenantRequest;
import com.contactcenter.api.tenant.dto.TenantFilterParams;
import com.contactcenter.api.tenant.dto.TenantResponse;
import com.contactcenter.api.tenant.dto.TenantTwilioConfigRequest;
import com.contactcenter.api.tenant.dto.UpdateTenantRequest;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Serwis domenowy zarządzający tenantami.
 *
 * <p>Operacje dostępne wyłącznie dla roli ADMIN (weryfikacja przez {@code @PreAuthorize}
 * w {@code TenantController}).
 *
 * <p>Dezaktywacja tenanta ({@link #deactivateTenant(UUID)}) blokuje logowanie wszystkich
 * użytkowników tenanta przez ustawienie {@code is_active = false} na koncie AppUser.
 * Dane nie są usuwane (soft delete pattern).
 */
public interface TenantService {

    /**
     * Tworzy nowego tenanta.
     *
     * <p>Weryfikuje unikalność nazwy (case-insensitive) przed zapisem.
     *
     * @param request dane nowego tenanta
     * @return DTO z danymi utworzonego tenanta
     * @throws BusinessValidationException gdy nazwa jest już zajęta
     */
    TenantResponse createTenant(CreateTenantRequest request);

    /**
     * Zwraca listę tenantów z opcjonalnym filtrowaniem.
     *
     * <p>Filtrowanie jest case-insensitive i obsługuje częściowe dopasowanie nazwy (LIKE).
     * Gdy {@code filters} jest null lub nie zawiera żadnych kryteriów, zwracane są
     * wszystkie tenanty posortowane po nazwie.
     *
     * @param filters parametry filtrowania (name, status) – może być null
     * @return lista DTO tenantów spełniających kryteria, posortowana po nazwie ASC
     */
    List<TenantResponse> listTenants(TenantFilterParams filters);

    /**
     * Paginowana lista tenantów – używana przez REST endpoint GET /api/tenants.
     */
    PagedResponse<TenantResponse> listTenantsPaged(TenantFilterParams filters, Pageable pageable);

    /**
     * Zwraca szczegóły jednego tenanta.
     *
     * @param tenantId UUID tenanta
     * @return DTO z danymi tenanta
     * @throws EntityNotFoundException gdy tenant nie istnieje
     */
    TenantResponse getTenant(UUID tenantId);

    /**
     * Zwraca konfigurację tenanta dostępną dla SUPERVISOR i ADMIN.
     *
     * <p>SUPERVISOR może odczytywać wyłącznie konfigurację własnego tenanta
     * (tenant_id z JWT musi zgadzać się z żądanym {@code tenantId}).
     * ADMIN może odczytywać dowolnego tenanta (brak weryfikacji własności).
     *
     * <p>Autoryzacja roli (@PreAuthorize) jest wykonywana w warstwie kontrolera.
     * Serwis weryfikuje własność tenanta dla roli SUPERVISOR.
     *
     * @param tenantId UUID tenanta do odczytu
     * @return DTO z danymi tenanta (włącznie z config JSONB)
     * @throws EntityNotFoundException   gdy tenant nie istnieje
     * @throws CrossTenantAccessException gdy SUPERVISOR próbuje odczytać cudzego tenanta
     */
    TenantResponse getTenantConfig(UUID tenantId);

    /**
     * Aktualizuje dane tenanta (PATCH semantics – null oznacza brak zmiany).
     *
     * <p>Dozwolone zmiany: name, status, limits (config JSONB).
     * Weryfikuje unikalność nowej nazwy jeśli jest zmieniana.
     *
     * @param tenantId UUID tenanta do aktualizacji
     * @param request  dane do aktualizacji (pola null = bez zmiany)
     * @return DTO z zaktualizowanymi danymi tenanta
     * @throws EntityNotFoundException  gdy tenant nie istnieje
     * @throws BusinessValidationException gdy nowa nazwa jest już zajęta
     */
    TenantResponse updateTenant(UUID tenantId, UpdateTenantRequest request);

    /**
     * Dezaktywuje tenanta – ustawia status INACTIVE i blokuje logowanie użytkowników.
     *
     * <p>Operacja jest idempotentna – dezaktywacja już nieaktywnego tenanta nie rzuca błędu.
     * Dane nie są usuwane (soft delete). Wszyscy użytkownicy tenanta mają ustawione
     * {@code is_active = false} (blokada logowania bez usuwania kont).
     *
     * @param tenantId UUID tenanta do dezaktywacji
     * @throws EntityNotFoundException gdy tenant nie istnieje
     */
    void deactivateTenant(UUID tenantId);

    /**
     * Aktualizuje konfigurację Twilio per-tenant w JSONB.
     *
     * <p>Operacja PATCH semantics: pole {@code null} w żądaniu usuwa dany klucz
     * z konfiguracji (powrót do globalnego fallbacku w {@code TwilioProperties}).
     * Pole non-null zapisuje wartość pod odpowiednim kluczem JSONB.
     *
     * <p>Nie dotyka pozostałych kluczy konfiguracji (max_agents, max_queues itp.).
     *
     * @param tenantId UUID tenanta do aktualizacji
     * @param request  nowa konfiguracja Twilio (pola nullable)
     * @return DTO z zaktualizowanymi danymi tenanta
     * @throws EntityNotFoundException gdy tenant nie istnieje
     */
    TenantResponse updateTwilioConfig(UUID tenantId, TenantTwilioConfigRequest request);

    /**
     * Ustawia czas dzwonienia telefonu agenta mobilnego (EPIC-36, BE-357), 10-60 s.
     *
     * <p>SUPER_ADMIN zmienia dowolnego tenanta, ADMIN wyłącznie własnego.
     *
     * @param tenantId UUID tenanta
     * @param seconds  nowy czas dzwonienia w sekundach
     * @return DTO z zaktualizowanymi danymi tenanta
     * @throws EntityNotFoundException    gdy tenant nie istnieje
     * @throws CrossTenantAccessException gdy ADMIN próbuje zmienić cudzego tenanta
     * @throws BusinessValidationException gdy wartość jest poza zakresem 10-60
     */
    TenantResponse updateMobileRingTimeout(UUID tenantId, int seconds);

    /**
     * Sets how long (minutes, 15-1440, default 480) a mobile agent may stay silent before the presence sweeper
     * switches them to OFFLINE (EPIC-36, BE-358).
     *
     * <p>SUPER_ADMIN changes any tenant, ADMIN only their own.
     *
     * @param tenantId UUID tenanta
     * @param minutes  new limit in minutes
     * @return DTO of the updated tenant
     * @throws EntityNotFoundException     when the tenant does not exist
     * @throws CrossTenantAccessException  when an ADMIN tries to change another tenant
     * @throws BusinessValidationException when the value is outside 15-1440
     */
    TenantResponse updateMobilePresenceMaxSilence(UUID tenantId, int minutes);

    /**
     * Sets the after-call work time (seconds, 0-600, default 30) of mobile agents: after a phone call the server keeps
     * the agent in AFTER_CONTACT this long and then returns them to AVAILABLE (EPIC-36, BE-359). 0 = straight to AVAILABLE.
     *
     * <p>SUPER_ADMIN changes any tenant, ADMIN only their own.
     *
     * @param tenantId UUID tenanta
     * @param seconds  new ACW time in seconds
     * @return DTO of the updated tenant
     * @throws EntityNotFoundException     when the tenant does not exist
     * @throws CrossTenantAccessException  when an ADMIN tries to change another tenant
     * @throws BusinessValidationException when the value is outside 0-600
     */
    TenantResponse updateMobileAfterContactSeconds(UUID tenantId, int seconds);

    /**
     * Sprawdza czy nazwa tenanta jest dostępna (nie zajęta przez innego tenanta).
     *
     * <p>Porównanie jest case-insensitive (zgodnie z indeksem bazy danych).
     *
     * @param name nazwa do sprawdzenia
     * @return true gdy nazwa jest wolna
     */
    boolean isNameAvailable(String name);

    /**
     * Sprawdza czy nazwa jest dostępna z wyłączeniem konkretnego tenanta.
     * Używane przy walidacji podczas edycji (tenant może zachować własną nazwę).
     *
     * @param name     nazwa do sprawdzenia
     * @param tenantId UUID tenanta do wyłączenia z porównania
     * @return true gdy nazwa jest wolna (lub należy do podanego tenanta)
     */
    boolean isNameAvailable(String name, UUID tenantId);

    /**
     * Zwraca listę aktywnych tenantów (status {@code ACTIVE}) posortowaną po nazwie.
     *
     * <p>Używana przez zadania harmonogramowe ({@code @Scheduled}) i adaptery,
     * które muszą iterować po wszystkich aktywnych tenantach (np. broadcast metryk,
     * aktywacja kampanii, polling email, oddzwonienia).
     *
     * @return lista aktywnych tenantów posortowana po nazwie ASC
     */
    List<Tenant> getActiveTenants();

    /**
     * Zwraca listę wszystkich tenantów (niezależnie od statusu) posortowaną po nazwie.
     *
     * <p>Używana przez {@code AdminMetricsService} do budowy globalnych metryk platformy.
     *
     * @return lista wszystkich tenantów posortowana po nazwie ASC
     */
    List<Tenant> getAllTenants();

    /**
     * Znajduje encję tenanta po identyfikatorze.
     *
     * <p>W przeciwieństwie do {@link #getTenant(UUID)} zwraca encję domenową
     * {@link Tenant} (nie DTO) i nie rzuca wyjątku gdy tenant nie istnieje –
     * obsługa braku należy do wywołującego.
     *
     * @param tenantId UUID tenanta
     * @return Optional z encją tenanta, lub empty gdy nie istnieje
     */
    Optional<Tenant> findTenantEntity(UUID tenantId);

    /**
     * Scala zmiany z konfiguracją (JSONB) tenanta i zapisuje encję.
     *
     * <p>BE-465: scalanie odbywa się na aktualnym wierszu pod blokadą, więc wywołujący przekazuje tylko klucze,
     * które zmienia, a nie całą mapę odczytaną wcześniej. Pozostałe klucze zostają bez zmian.
     *
     * @param tenantId    UUID tenanta do aktualizacji
     * @param changes     klucze do ustawienia
     * @param removedKeys klucze do usunięcia
     * @throws com.contactcenter.domain.exception.ResourceNotFoundException gdy tenant nie istnieje
     */
    void updateTenantConfig(UUID tenantId, Map<String, Object> changes, Set<String> removedKeys);

    /**
     * Uprawnienie platformy "agenci AI" tenanta ({@code tenant.ai_agents_enabled}, BE-320).
     *
     * <p>Tabela {@code tenant} jest globalna (bez RLS), więc odczyt nie wymaga kontekstu tenanta.
     *
     * @param tenantId UUID tenanta
     * @return true tylko gdy tenant istnieje i ma nadane uprawnienie (nieznany tenant = false)
     */
    boolean isAiAgentsEnabled(UUID tenantId);

    /**
     * SYSTEM operation of the one-off legacy voicebot import (BE-331, OD-17): turns the "AI agents" permission on
     * WITHOUT the SUPER_ADMIN check, because it runs at startup on the platform operator's explicit flag, with no
     * user. Audited and published like the SUPER_ADMIN change (BE-320). Must never be reachable from a request: it
     * throws {@link IllegalStateException} when {@code TenantContext} carries a user id or role, and
     * {@code VoicebotLegacyImporter} is its only caller (guarded by a test).
     *
     * @return true when the permission was changed, false when it was already on or the tenant does not exist
     */
    boolean enableAiAgentsForLegacyImport(UUID tenantId);

    /**
     * Zlicza nowych tenantów utworzonych w każdym tygodniu ISO-8601 od podanej daty granicznej.
     *
     * <p>Używane przez {@code AdminMetricsService} do budowy {@code GET /api/admin/metrics/growth}.
     *
     * @param since dolna granica {@code created_at} (włącznie)
     * @return lista par {@code [week_start, count]}, posortowana rosnąco
     */
    List<Object[]> countNewTenantsByWeekSince(java.time.Instant since);

    /**
     * Ids of every tenant (one query). For callers that must decide "does this tenant exist" for an UNAUTHENTICATED
     * request without a query per request (voicebot webhooks, BE-325/BE-326). Callers must cache the result.
     */
    Set<UUID> findAllTenantIds();
}
