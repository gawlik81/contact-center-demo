package com.contactcenter.domain.user;

import com.contactcenter.api.user.dto.CreateUserRequest;
import com.contactcenter.api.user.dto.UpdateStatusRequest;
import com.contactcenter.api.user.dto.UpdateUserRequest;
import com.contactcenter.api.user.dto.UserResponse;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.infrastructure.aspect.Audited;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Serwis domenowy zarządzający użytkownikami i agentami.
 *
 * <p>Implementuje BE-008: CRUD użytkowników z obsługą skills (JSONB),
 * soft delete, zmiana statusu agenta z propagacją przez RabbitMQ i Redis.
 *
 * <p>Bezpieczeństwo:
 * <ul>
 *   <li>Każdy odczyt i zapis filtruje po tenantId z {@link com.contactcenter.security.TenantContext}</li>
 *   <li>Hasła hashowane BCrypt(12) przed zapisem – nigdy nie przechowujemy plain text</li>
 *   <li>Pola wrażliwe (passwordHash, mfaSecret) nigdy nie trafiają do DTO</li>
 *   <li>Operacje modyfikujące logują zdarzenia audytowe przez {@link Audited}</li>
 * </ul>
 */
public interface UserService {

    /**
     * Tworzy nowego użytkownika w tenancie.
     *
     * <p>Przepływ:
     * <ol>
     *   <li>Sprawdza limit agentów (gdy role=AGENT) przez {@code TenantResourceLimitService}</li>
     *   <li>Sprawdza unikalność email w tenancie</li>
     *   <li>Hashuje hasło BCrypt(12)</li>
     *   <li>Zapisuje encję z domyślnym statusem ACTIVE</li>
     * </ol>
     *
     * @param request  dane nowego użytkownika
     * @param tenantId UUID tenanta z TenantContext
     * @return DTO nowo utworzonego użytkownika
     * @throws com.contactcenter.domain.exception.ResourceLimitExceededException HTTP 422 gdy limit agentów przekroczony
     * @throws BusinessValidationException HTTP 422 gdy email już zajęty w tenancie
     */
    UserResponse createUser(CreateUserRequest request, UUID tenantId);

    /**
     * Lista użytkowników tenanta z paginacją i opcjonalnym filtrowaniem.
     *
     * @param tenantId UUID tenanta
     * @param status   opcjonalny filtr statusu (null = brak filtru)
     * @param skill    opcjonalny filtr skill (null = brak filtru)
     * @param role     opcjonalny filtr roli (null = brak filtru)
     * @param search   opcjonalna fraza wyszukiwania w imieniu, nazwisku, emailu (null = brak filtru)
     * @param pageable parametry stronicowania
     * @return strona DTO użytkowników
     */
    Page<UserResponse> listUsers(UUID tenantId, String status, String skill, String role, String search, Pageable pageable);

    /**
     * Pobiera użytkownika po ID w ramach tenanta.
     *
     * @param userId   UUID użytkownika
     * @param tenantId UUID tenanta
     * @return DTO użytkownika
     * @throws EntityNotFoundException HTTP 422 gdy użytkownik nie istnieje
     */
    UserResponse getUser(UUID userId, UUID tenantId);

    /**
     * Aktualizuje dane użytkownika (PATCH semantics).
     *
     * <p>Pola null w żądaniu są ignorowane – wartości pozostają bez zmian.
     * Nie pozwala na zmianę email, roli ani hasła (osobne endpointy).
     *
     * @param userId   UUID użytkownika
     * @param request  dane do aktualizacji (null = bez zmiany)
     * @param tenantId UUID tenanta
     * @return DTO zaktualizowanego użytkownika
     * @throws EntityNotFoundException HTTP 422 gdy użytkownik nie istnieje
     */
    UserResponse updateUser(UUID userId, UpdateUserRequest request, UUID tenantId);

    /**
     * Soft delete użytkownika (is_deleted=true, is_active=false).
     *
     * <p>Reguły:
     * <ul>
     *   <li>Nie można usunąć siebie samego</li>
     *   <li>Nie można usunąć agenta z aktywnymi kontaktami (HTTP 409)</li>
     * </ul>
     *
     * @param userId          UUID użytkownika do usunięcia
     * @param tenantId        UUID tenanta
     * @param requestingUserId UUID użytkownika wykonującego żądanie
     * @throws ConflictException       HTTP 409 gdy agent ma aktywne kontakty
     * @throws EntityNotFoundException HTTP 422 gdy użytkownik nie istnieje
     * @throws BusinessValidationException HTTP 422 gdy próbuje usunąć siebie
     */
    void deleteUser(UUID userId, UUID tenantId, UUID requestingUserId);

    /**
     * Lista unikalnych skills wszystkich agentów w tenancie.
     *
     * @param tenantId UUID tenanta
     * @return posortowana lista unikalnych skill tagów
     */
    List<String> listSkills(UUID tenantId);

    /**
     * Zmienia status agenta i propaguje event przez RabbitMQ i Redis.
     *
     * <p>Dozwolone statusy: AVAILABLE, BUSY, BREAK, AFTER_CONTACT.
     * Statusy ACTIVE/INACTIVE zarządzane przez CRUD (nie przez ten endpoint).
     *
     * <p>Przepływ:
     * <ol>
     *   <li>Walidacja dozwolonego statusu</li>
     *   <li>Zapis nowego statusu w bazie</li>
     *   <li>Zapis statusu w Redis (klucz session:agent:{userId}, TTL 8h)</li>
     *   <li>Publikacja eventu na RabbitMQ (cc.events, routing key: agent.status.changed)</li>
     * </ol>
     *
     * @param userId   UUID agenta
     * @param request  nowy status
     * @param tenantId UUID tenanta
     * @return DTO zaktualizowanego użytkownika
     * @throws BusinessValidationException HTTP 422 gdy status jest niedozwolony (ACTIVE/INACTIVE)
     * @throws EntityNotFoundException  HTTP 422 gdy użytkownik nie istnieje
     */
    UserResponse updateStatus(UUID userId, UpdateStatusRequest request, UUID tenantId);

    /**
     * BE-357: the agent did not take a ring-first call (no answer / declined / phone unreachable): moves them from
     * {@code AVAILABLE} to {@code BREAK} and records the system reason ({@code app_user.status_reason}), as ONE
     * compare-and-set. Nothing is changed when the agent is no longer {@code AVAILABLE} (went OFFLINE / BREAK by
     * hand, took another contact, ...): the attempt does not own their state any more. After the commit the Redis
     * session entry is written and {@code agent.status.changed} (carrying {@code statusReason}) is published.
     * The caller runs with the tenant's {@code TenantContext}.
     *
     * @return {@code true} when the agent was moved to BREAK
     */
    boolean markBreakAfterUnansweredCall(UUID userId, UUID tenantId, AgentStatusReason reason);

    /** BE-433: as {@link #markBreakAfterUnansweredCall}, for a web agent who clicked "answer" (BUSY) in vain. */
    boolean markBreakAfterUnconnectedAnswer(UUID userId, UUID tenantId, AgentStatusReason reason);

    /**
     * BE-359: the phone call of a MOBILE agent is over: moves them from {@code BUSY} to {@code target}
     * ({@code AFTER_CONTACT}, or {@code AVAILABLE} when the tenant's ACW time is 0) as ONE compare-and-set stamped
     * with {@code at}. Nothing is changed when the agent is no longer {@code BUSY} (went BREAK / OFFLINE by hand or by
     * a planned break, already moved on): the call does not own their state any more. After the commit the Redis
     * session entry is written and exactly one {@code agent.status.changed} is published. The caller runs with the
     * tenant's {@code TenantContext}.
     *
     * @param at the moment of the transition (microsecond precision); becomes {@code status_changed_at}, i.e. the
     *           {@code since} that the auto-return is pinned to
     * @return {@code true} when the agent was moved
     */
    boolean endMobileCall(UUID userId, UUID tenantId, UserStatus target, Instant at);

    /**
     * BE-359: the after-call work time of a MOBILE agent elapsed: {@code AFTER_CONTACT -> AVAILABLE}, only while the
     * agent is still in the AFTER_CONTACT period that started at {@code since} (compare-and-set on status AND
     * {@code status_changed_at}). A manual change, BREAK, OFFLINE, or a later call and its own AFTER_CONTACT make it a
     * no-op. After the commit the Redis session entry is written and exactly one {@code agent.status.changed} is
     * published. The caller runs with the tenant's {@code TenantContext}.
     *
     * <p>Deliberately NOT {@code updateStatus(AVAILABLE)}: that path is a read-modify-write (no compare-and-set) and also
     * runs {@code terminateStaleQueuedContacts} and the unchanged-AVAILABLE routing retry. Neither is needed here: the
     * published {@code AFTER_CONTACT -> AVAILABLE} event is what triggers the routing retry of queued contacts (like
     * any other real transition), and the stale-contact cleanup is housekeeping that every ordinary AVAILABLE
     * transition repeats anyway.
     *
     * @param at the moment of the transition (the caller's clock); becomes the new {@code status_changed_at}
     * @return {@code true} when the agent was returned to AVAILABLE
     */
    boolean returnFromAfterContact(UUID userId, UUID tenantId, Instant since, Instant at);

    /**
     * Publishes {@code agent.status.changed} (RabbitMQ; the WS relay forwards it to the agent and
     * supervisors) for a status change done outside {@link #updateStatus} (e.g. native dialer UPDATE).
     * Publishes after commit when a transaction is active, otherwise immediately. Failures are logged,
     * never thrown. Callers must invoke it only after a real transition (BE-165/BE-166).
     *
     * @param statusSince persisted {@code app_user.status_changed_at} of the new status (nullable)
     */
    void publishStatusChangedAfterCommit(UUID userId, UUID tenantId, UserStatus oldStatus,
                                         UserStatus newStatus, Instant statusSince);

    /**
     * Writes the agent's status to the Redis session entry {@code session:agent:{userId}} (same structure and
     * TTL as {@link #updateStatus}; read by AdminMetricsService) for a status change done outside
     * {@link #updateStatus} (native dialer UPDATE, BE-204). Writes after commit when a transaction is active,
     * otherwise immediately. Best-effort: a Redis failure is logged, never thrown. Callers must invoke it only
     * after a real transition (no write for an UPDATE that changed 0 rows).
     *
     * <p>Known narrow race: the write overwrites the whole entry (last write wins). A concurrent
     * {@link #updateStatus} landing between the dialer's commit and this afterCommit write can be overwritten
     * with AFTER_CONTACT in Redis until the agent's next status write (DB and event stay correct).
     * BREAK is rejected ({@link IllegalStateException}) because the entry would lose {@code breakStartedAt}.
     */
    void syncAgentSessionStatusAfterCommit(UUID userId, UUID tenantId, UserStatus status);

    /**
     * Ustawia status agenta na AVAILABLE po anulowaniu konsultacji (attended transfer bez bridge).
     *
     * <p>Wywoływana przez TwilioTelephonyAdapter gdy Agent1 rozłączy nogę konsultacyjną
     * zanim wywoła bridge. Agent2 (targetAgentId) wraca do AVAILABLE bez przechodzenia
     * przez AFTER_CONTACT.
     *
     * <p>Operacja jest best-effort: błędy są logowane, ale nie blokują publikacji eventu
     * CALL_CONSULT_CANCELLED przez adapter.
     *
     * @param agentId  UUID Agent2
     * @param tenantId UUID tenanta
     */
    void setAgentAvailableAfterConsultCancelled(UUID agentId, UUID tenantId);

    // =========================================================================
    // Encapsulation pass: dostęp do AppUserRepository wyłącznie przez UserService
    // =========================================================================

    /**
     * Znajdź aktywnego, nieusuniętego użytkownika po email i tenantId – do uwierzytelniania.
     *
     * <p>Używane przez {@code UserDetailsServiceImpl} podczas logowania. Pomija
     * użytkowników z {@code is_active = false}.
     *
     * <p><strong>Uwaga:</strong> ta metoda jest wywoływana z {@code JwtAuthFilter} /
     * {@code UserDetailsServiceImpl} jako część bootstrapu autentykacji – PRZED
     * {@code TenantFilter}. W tym momencie {@code TenantContext} jest celowo
     * NIEUSTAWIONY (kolejność filtrów: JwtAuthFilter → TenantFilter →
     * UsernamePasswordAuthenticationFilter). Metoda musi działać wyłącznie na
     * podstawie jawnie przekazanego {@code tenantId} (z claimów JWT), bez odwołań
     * do {@code TenantContext.getTenantId()}. {@code CrossTenantAspect} ma dla niej
     * jawny wyjątek (patrz {@code isAuthenticationBootstrapMethod}) – przyszłe
     * refaktory nie powinny przenosić tej metody bez zachowania tej własności.
     *
     * @param tenantId UUID tenanta
     * @param email    adres e-mail użytkownika
     * @return Optional z użytkownikiem lub empty jeśli nie istnieje/nieaktywny
     */
    Optional<AppUser> findAuthenticatableUser(UUID tenantId, String email);

    /**
     * Znajdź aktywnego, nieusuniętego użytkownika globalnego (SUPER_ADMIN, bez tenanta) po email.
     *
     * <p>Używane przez {@code UserDetailsServiceImpl} podczas logowania globalnego
     * (żądanie bez {@code tenantId} – patrz {@code LoginRequest}). Analogiczne do
     * {@link #findAuthenticatableUser} dla ścieżki tenant-scoped.
     *
     * <p><strong>Uwaga:</strong> ta metoda jest wywoływana z bootstrapu autentykacji
     * (przed {@code TenantFilter}), więc – tak samo jak {@link #findAuthenticatableUser} –
     * nie może odwoływać się do {@code TenantContext}.
     *
     * @param email adres e-mail użytkownika
     * @return Optional z użytkownikiem globalnym lub empty jeśli nie istnieje/nieaktywny/nie SUPER_ADMIN
     */
    Optional<AppUser> findAuthenticatableGlobalUser(String email);

    /**
     * Dezaktywuje wszystkich aktywnych użytkowników tenanta jednym bulk UPDATE.
     *
     * <p>Używane przy dezaktywacji tenanta ({@code TenantService#deactivateTenant}).
     *
     * @param tenantId UUID tenanta
     * @return liczba dezaktywowanych użytkowników
     */
    int deactivateAllUsersByTenantId(UUID tenantId);

    /**
     * Znajdź agenta po ID i tenantId (nie usuniętego).
     *
     * <p>Bezpieczny odczyt per tenant – uniemożliwia cross-tenant lookup.
     * Używane do walidacji agentów (np. przy przypisywaniu do grup, kolejek,
     * transferach, rozwiązywaniu nazw agentów).
     *
     * @param agentId  UUID agenta
     * @param tenantId UUID tenanta
     * @return Optional z agentem lub empty jeśli nie istnieje/inny tenant/usunięty
     */
    Optional<AppUser> findAgentByIdAndTenantId(UUID agentId, UUID tenantId);

    /**
     * Zwraca wyłącznie moment ostatniego pełnego logowania użytkownika (BE-158) – lekka projekcja
     * dla {@code GET /api/agent/me/kpi}.
     *
     * @return czas logowania lub empty (brak użytkownika w tenancie / nigdy nie zalogowany)
     */
    Optional<java.time.Instant> findLastLoginAt(UUID userId, UUID tenantId);

    /**
     * Zlicza łączną liczbę agentów dla tenanta (is_deleted=false, role=AGENT).
     *
     * @param tenantId UUID tenanta
     * @return liczba agentów z rolą AGENT i is_deleted=false
     */
    long countAgentsByTenantId(UUID tenantId);

    /**
     * Pobiera wielu agentów po liście UUID w obrębie tenanta.
     *
     * <p>Używane do batch-lookupowania nazw agentów – unika problemu N+1 zapytań.
     * Soft-deleted użytkownicy są pomijani.
     *
     * @param agentIds zbiór UUID agentów do pobrania
     * @param tenantId UUID tenanta (izolacja cross-tenant)
     * @return lista agentów należących do tenanta
     */
    List<AppUser> findAgentsByIdsAndTenantId(java.util.Collection<UUID> agentIds, UUID tenantId);

    /**
     * Lista agentów tenanta z opcjonalnym filtrowaniem po statusie, skillu, roli i frazie wyszukiwania.
     *
     * @param tenantId UUID tenanta
     * @param status   opcjonalny status lub null
     * @param skill    opcjonalny skill lub null
     * @param role     opcjonalna rola lub null
     * @param search   opcjonalna fraza wyszukiwania lub null
     * @param pageable parametry stronicowania
     * @return strona agentów spełniających kryteria
     */
    Page<AppUser> findAgentsByTenantIdWithFilters(UUID tenantId, String status, String skill, String role,
                                                   String search, Pageable pageable);

    /**
     * Zwraca agentów dostępnych jako kandydaci do przyjęcia transferu połączenia.
     *
     * @param tenantId      UUID tenanta
     * @param excludeUserId UUID agenta wykluczanego z wyników (zalogowany agent)
     * @return lista kandydatów do transferu
     */
    List<AppUser> findTransferCandidates(UUID tenantId, UUID excludeUserId);

    /**
     * Zwraca wszystkich nieusunietych agentów (rola AGENT; bez ADMIN/SUPERVISOR – BE-221)
     * ze statusem AVAILABLE, cross-tenant.
     *
     * <p>Używana przez {@code ProgressiveDialerService} i {@code RoutingService}
     * do cyklicznego pollingu agentów dostępnych do obsługi.
     *
     * @return lista agentów ze statusem AVAILABLE, is_deleted=false
     */
    List<AppUser> findAvailableAgents();

    /**
     * BE-210: agents whose status requires a live presence (AVAILABLE, AFTER_CONTACT, BREAK, BUSY),
     * cross-tenant, for the presence sweeper, as a light projection (no credentials/PII columns). The caller
     * sets {@code TenantContext} per agent.
     */
    List<AgentPresenceCandidate> findPresenceTrackedAgents();

    /**
     * BE-210: moves an agent to OFFLINE because of lost presence - compare-and-set on
     * {@code expectedStatus}, so a manual change made after the sweeper read the row is never overwritten
     * and a second instance running the same transition is a silent no-op.
     *
     * <p>Goes through the same side effects as {@link #updateStatus}: {@code status_changed_at}, Redis
     * {@code session:agent:{id}} entry, and {@code agent.status.changed} (with {@code reason=PRESENCE_TIMEOUT})
     * published after commit.
     *
     * <p>Requires {@code TenantContext} of {@code tenantId} (defense in depth, like {@code assertSameTenant}):
     * a mismatch throws {@code CrossTenantAccessException}.
     *
     * @return true when the transition was applied, false when the status was no longer {@code expectedStatus}
     */
    boolean markOfflineOnPresenceTimeout(UUID userId, UUID tenantId, UserStatus expectedStatus);

    /**
     * Zwraca aktywne tenanty, w których istnieje aktywny, nieusunięty użytkownik z danym emailem.
     *
     * <p>Używane przez publiczny endpoint email-first login flow.
     *
     * @param email adres e-mail użytkownika (case-insensitive)
     * @return lista wierszy [tenant_id, name] aktywnych tenantów z dopasowaniem
     */
    List<Object[]> findActiveTenantsByUserEmail(String email);

    /**
     * Sprawdza czy podany e-mail należy do aktywnego, nieusuniętego konta SUPER_ADMIN.
     *
     * <p>Używane przez publiczny endpoint email-first login flow do ustawienia flagi
     * {@code superAdminAccount} w odpowiedzi – frontend pomija wtedy krok wyboru tenanta.
     *
     * @param email adres e-mail użytkownika (case-insensitive)
     * @return true gdy istnieje aktywny, nieusunięty SUPER_ADMIN z tym emailem
     */
    boolean isSuperAdminEmail(String email);

    // =========================================================================
    // Bootstrap SUPER_ADMIN (SuperAdminBootstrapRunner)
    // =========================================================================

    /**
     * Sprawdza czy w systemie istnieje już co najmniej jeden użytkownik SUPER_ADMIN.
     *
     * <p>Używane przez {@code SuperAdminBootstrapRunner} do idempotentnego bootstrapu
     * przy starcie aplikacji – gdy zwraca {@code true}, bootstrap jest no-op.
     *
     * @return true gdy istnieje co najmniej jeden SUPER_ADMIN
     */
    boolean existsSuperAdmin();

    /**
     * Tworzy nowe konto SUPER_ADMIN ({@code tenant_id = null}, {@code is_active = true}).
     *
     * <p><strong>Wywoływane wyłącznie przez {@code SuperAdminBootstrapRunner} przy starcie
     * aplikacji.</strong> Nie jest dostępne przez żaden endpoint REST – utworzenie SUPER_ADMIN
     * przez UI/API jest jawnie zablokowane (patrz {@link #createUser} i
     * {@code AdminUserServiceImpl}). Hasło jest hashowane BCrypt(12) wewnątrz tej metody.
     * Ustawia {@code passwordResetRequired = true}, żeby wymusić zmianę hasła przy pierwszym
     * logowaniu.
     *
     * @param email       adres e-mail konta SUPER_ADMIN (zapisywany znormalizowany – lowercase/trim)
     * @param rawPassword hasło w plain text – hashowane przed zapisem, nigdy nie logowane
     * @return utworzona encja SUPER_ADMIN
     */
    AppUser createSuperAdminBootstrap(String email, String rawPassword);

    /**
     * Zwraca liczbę aktywnych kontaktów dla listy agentów w jednym zapytaniu SQL (batch).
     *
     * <p>Używane przez routing engine do wyboru najmniej obciążonego agenta.
     *
     * @param tenantId UUID tenanta (izolacja cross-tenant)
     * @param agentIds lista UUID agentów do sprawdzenia
     * @return lista par [agent_id, active_contacts_count] jako Object[]
     */
    List<Object[]> countActiveContactsByAgentIds(UUID tenantId, List<UUID> agentIds);

    /**
     * Pobiera wielu użytkowników po liście UUID, bez filtra tenantId.
     *
     * <p>Używane wyłącznie w kontekstach, gdzie tenant został już zweryfikowany
     * inną ścieżką (np. dane z kolejki/callbacku należące do bieżącego tenanta).
     *
     * @param userIds zbiór UUID użytkowników do pobrania
     * @return lista znalezionych użytkowników
     */
    List<AppUser> findUsersByIds(java.util.Collection<UUID> userIds);

    /**
     * Pobiera użytkownika po ID, bez filtra tenantId.
     *
     * <p>Używane wyłącznie w kontekstach, gdzie tenant został już zweryfikowany
     * inną ścieżką.
     *
     * @param userId UUID użytkownika
     * @return Optional z użytkownikiem lub empty jeśli nie istnieje
     */
    Optional<AppUser> findUserById(UUID userId);

    // =========================================================================
    // AdminMetrics: trendy wzrostu platformy (SUPER_ADMIN)
    // =========================================================================

    /**
     * Zlicza nowych użytkowników utworzonych w każdym tygodniu ISO-8601 od podanej daty
     * granicznej, cross-tenant.
     *
     * @param since dolna granica {@code created_at} (włącznie)
     * @return lista par {@code [week_start, count]}, posortowana rosnąco
     */
    List<Object[]> countNewUsersByWeekSince(java.time.Instant since);
}
