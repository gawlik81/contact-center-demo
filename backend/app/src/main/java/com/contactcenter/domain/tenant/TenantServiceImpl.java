package com.contactcenter.domain.tenant;

import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.tenant.dto.CreateTenantRequest;
import com.contactcenter.api.tenant.dto.TenantFilterParams;
import com.contactcenter.api.tenant.dto.TenantResourceLimitsDto;
import com.contactcenter.api.tenant.dto.TenantResponse;
import com.contactcenter.api.tenant.dto.TenantTwilioConfigRequest;
import com.contactcenter.api.tenant.dto.UpdateTenantRequest;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.audit.AuditLogEvent;
import com.contactcenter.domain.audit.AuditLogService;
import com.contactcenter.domain.mobiledevice.MobileDeviceRevoker;
import com.contactcenter.domain.retention.RetentionPolicyService;
import com.contactcenter.domain.voicebot.VoicebotConfigChangedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.websocket.SessionCloseReason;
import com.contactcenter.domain.websocket.WebSocketSessionTerminator;
import com.contactcenter.domain.tenant.Tenant.TenantStatus;
import com.contactcenter.infrastructure.aspect.Audited;
import com.contactcenter.security.TenantContext;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Pageable;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Implementacja {@link TenantService}.
 *
 * <p>Operacje dostępne wyłącznie dla roli ADMIN (weryfikacja przez {@code @PreAuthorize}
 * w {@code TenantController}).
 *
 * <p>Dezaktywacja tenanta ({@link #deactivateTenant(UUID)}) blokuje logowanie wszystkich
 * użytkowników tenanta przez ustawienie {@code is_active = false} na koncie AppUser.
 * Dane nie są usuwane (soft delete pattern).
 */
@Slf4j
@Service
@RequiredArgsConstructor
class TenantServiceImpl implements TenantService {

    private final TenantRepository tenantRepository;
    private final TenantRowLock tenantRowLock; // BE-465

    /** BE-233: zamyka sesje WebSocket tenanta (na wszystkich instancjach) po jego dezaktywacji. */
    private final WebSocketSessionTerminator webSocketSessionTerminator;

    /** BE-249: wspólna bramka statusu tenanta (login/refresh/CONNECT/filtr HTTP); lokalny cache TTL 30 s. */
    private final TenantStatusGate tenantStatusGate;

    /**
     * Zależność wstrzykiwana zwykłym polem finalnym (bez {@code @Autowired @Lazy}) — mimo że
     * {@link #createTenant} wywołuje {@link RetentionPolicyService#seedDefaultPolicies}, brak tu
     * cyklu: {@code RetentionPolicyServiceImpl} (BE-111) NIE zależy zwrotnie od {@code TenantService}
     * — domyślna wartość seedowana dla RECORDINGS pochodzi od BE-116 z globalnego
     * {@code S3Properties.getRetentionDays()} (patrz javadoc {@code RetentionPolicyServiceImpl}),
     * a nie z konfiguracji tego konkretnego tenanta ani przez ten serwis. Sprawdzone przy
     * implementacji BE-111 — w razie dodania w przyszłości prawdziwej zależności zwrotnej,
     * zastosuj wzorzec {@code @Autowired @Lazy} użyty niżej dla {@link #adminMetricsService} /
     * {@link #userService}.
     */
    private final RetentionPolicyService retentionPolicyService;

    /** BE-320: wpis audytu TENANT_AI_AGENTS_CHANGED (stara i nowa wartość uprawnienia "agenci AI"). */
    private final AuditLogService auditLogService;

    /** BE-320: zdarzenie unieważniające cache konfiguracji voicebota (dostarczane po commicie). */
    private final ApplicationEventPublisher eventPublisher;

    /** BE-350: unieważnia urządzenia mobilne tenanta po wyłączeniu aplikacji mobilnej (true -> false). */
    private final MobileDeviceRevoker mobileDeviceRevoker;

    /** BE-350: licznik porażek haka unieważniania urządzeń (okno M1 widoczne dla operatora). */
    private final io.micrometer.core.instrument.MeterRegistry meters;

    /**
     * Wstrzykiwany przez setter z {@code @Lazy} aby uniknąć cyklicznej zależności.
     *
     * <p>Cykl: {@code TenantService} → {@code AdminMetricsService} →
     * {@code TenantRepository} ← {@code TenantService}. Spring CGLIB proxy Cache
     * powoduje, że bez {@code @Lazy} Spring nie może zainicjalizować kontekstu.
     * Setter injection z {@code @Lazy} jest rozwiązaniem rekomendowanym przez Spring
     * dla tego wzorca (patrz: Spring docs – Circular Dependencies).
     *
     * <p><strong>Alternatywa – refaktor na ApplicationEvent:</strong>
     * Można by wyemitować {@code TenantStatusChangedEvent} (Spring {@code ApplicationEvent})
     * i obsłużyć go w {@code AdminMetricsService} przez {@code @EventListener} –
     * to usunęłoby bezpośrednią zależność. Jednak przy obecnym zakresie MVP
     * (jeden typ eventu, jeden konsument) overhead ApplicationEvent nie jest
     * uzasadniony. Rozważ migrację gdy liczba zależnych serwisów wzrośnie.
     *
     * <p>Pole nie-final – nie jest częścią konstruktora Lombok (@RequiredArgsConstructor).
     * W testach jednostkowych wstrzykuj przez metodę {@link #setAdminMetricsService}.
     */
    private AdminMetricsService adminMetricsService;

    @Autowired
    @Lazy
    public void setAdminMetricsService(AdminMetricsService adminMetricsService) {
        this.adminMetricsService = adminMetricsService;
    }

    /**
     * Wstrzykiwany przez setter z {@code @Lazy} aby uniknąć cyklicznej zależności.
     *
     * <p>Cykl: {@code UserServiceImpl} → {@code ContactServiceImpl} →
     * {@code TwilioTelephonyAdapter} → {@code TenantServiceImpl} → {@code UserServiceImpl}.
     * Setter injection z {@code @Lazy} jest rozwiązaniem rekomendowanym przez Spring
     * dla tego wzorca (patrz: Spring docs – Circular Dependencies).
     *
     * <p>Pole nie-final – nie jest częścią konstruktora Lombok (@RequiredArgsConstructor).
     * W testach jednostkowych wstrzykuj przez metodę {@link #setUserService}.
     */
    private UserService userService;

    @Autowired
    @Lazy
    public void setUserService(UserService userService) {
        this.userService = userService;
    }

    // =========================================================================
    // CRUD operacje na tenantach
    // =========================================================================

    /**
     * Tworzy nowego tenanta.
     *
     * <p>Weryfikuje unikalność nazwy (case-insensitive) przed zapisem.
     *
     * @param request dane nowego tenanta
     * @return DTO z danymi utworzonego tenanta
     * @throws BusinessValidationException gdy nazwa jest już zajęta
     */
    @Audited(action = "TENANT_CREATED", entityType = "TENANT")
    @Transactional
    @Override
    public TenantResponse createTenant(CreateTenantRequest request) {
        log.info("[TenantService] Tworzenie tenanta: name={}", request.name());

        if (tenantRepository.existsByNameIgnoreCase(request.name())) {
            throw new BusinessValidationException(
                    "Nazwa tenanta jest już zajęta: '" + request.name() + "'");
        }

        Map<String, Object> config = buildConfig(request.limits());

        // BE-320: brak jawnego pola = false. Nadanie uprawnienia przy tworzeniu wymaga SUPER_ADMIN tak samo jak
        // zmiana przy aktualizacji (ta sama asercja); @PreAuthorize kontrolera to pierwsza warstwa, asercja w serwisie
        // chroni wywołania z innych ścieżek niż ten kontroler.
        boolean aiAgentsEnabled = Boolean.TRUE.equals(request.aiAgentsEnabled());
        if (aiAgentsEnabled) {
            assertSuperAdminForAiAgents(null);
        }

        Tenant tenant = Tenant.builder()
                .name(request.name().trim())
                .status(TenantStatus.ACTIVE)
                .config(config)
                .aiAgentsEnabled(aiAgentsEnabled)
                .createdAt(Instant.now())
                .build();

        Tenant saved = tenantRepository.save(tenant);
        log.info("[TenantService] Tenant utworzony: id={}, name={}", saved.getId(), saved.getName());
        if (aiAgentsEnabled) {
            recordAiAgentsChange(saved.getId(), false, true);
        }

        // BE-111: zasiej domyślne polityki retencji (4 kategorie) — analogicznie do zasiewania
        // tenant.config wyżej. Wołane PO zapisie tenanta (kolejność zachowana dla spójności
        // historycznej, choć od BE-116 seedowanie RECORDINGS nie czyta już config tego tenanta —
        // patrz javadoc RetentionPolicyServiceImpl).
        retentionPolicyService.seedDefaultPolicies(saved.getId());

        return TenantResponse.from(saved);
    }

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
    @Transactional(readOnly = true)
    @Override
    public List<TenantResponse> listTenants(TenantFilterParams filters) {
        String nameFilter = (filters != null && filters.name() != null && !filters.name().isBlank())
                ? filters.name().trim()
                : null;
        // Przekazywany jako String (nazwa enum), bo repozytorium używa natywnego SQL
        // i porównuje status::TEXT = :status. Null oznacza brak filtrowania.
        String statusFilter = (filters != null && filters.status() != null)
                ? filters.status().name()
                : null;

        log.debug("[TenantService] listTenants: name={}, status={}", nameFilter, statusFilter);

        return tenantRepository.findAllByOptionalFilters(nameFilter, statusFilter)
                .stream()
                .map(TenantResponse::from)
                .toList();
    }

    /**
     * Paginowana lista tenantów – używana przez REST endpoint GET /api/tenants.
     */
    @Transactional(readOnly = true)
    @Override
    public PagedResponse<TenantResponse> listTenantsPaged(TenantFilterParams filters, Pageable pageable) {
        String nameFilter = (filters != null && filters.name() != null && !filters.name().isBlank())
                ? filters.name().trim()
                : null;
        String statusFilter = (filters != null && filters.status() != null)
                ? filters.status().name()
                : null;

        log.debug("[TenantService] listTenantsPaged: name={}, status={}, page={}, size={}",
                nameFilter, statusFilter, pageable.getPageNumber(), pageable.getPageSize());

        return PagedResponse.from(
                tenantRepository.findPageByOptionalFilters(nameFilter, statusFilter, pageable)
                        .map(TenantResponse::from)
        );
    }

    /**
     * Zwraca szczegóły jednego tenanta.
     *
     * @param tenantId UUID tenanta
     * @return DTO z danymi tenanta
     * @throws EntityNotFoundException gdy tenant nie istnieje
     */
    @Transactional(readOnly = true)
    @Override
    public TenantResponse getTenant(UUID tenantId) {
        Tenant tenant = findTenantOrThrow(tenantId);
        return TenantResponse.from(tenant);
    }

    /**
     * Zwraca konfigurację tenanta dostępną dla SUPER_ADMIN, ADMIN i SUPERVISOR.
     *
     * <p>ADMIN i SUPERVISOR są tenant-scoped od refaktoru ról (EPIC ról SUPER_ADMIN) –
     * obie role mogą odczytywać wyłącznie konfigurację własnego tenanta
     * (tenant_id z JWT musi zgadzać się z żądanym {@code tenantId}).
     * SUPER_ADMIN (globalny administrator platformy, bez tenant_id) może odczytywać
     * konfigurację dowolnego tenanta.
     *
     * <p>Autoryzacja roli (@PreAuthorize) jest wykonywana w warstwie kontrolera.
     * Serwis weryfikuje własność tenanta dla ról ADMIN i SUPERVISOR.
     *
     * @param tenantId UUID tenanta do odczytu
     * @return DTO z danymi tenanta (włącznie z config JSONB)
     * @throws EntityNotFoundException   gdy tenant nie istnieje
     * @throws CrossTenantAccessException gdy ADMIN/SUPERVISOR próbuje odczytać cudzego tenanta
     */
    @Transactional(readOnly = true)
    @Override
    public TenantResponse getTenantConfig(UUID tenantId) {
        assertSameTenantUnlessSuperAdmin(tenantId, "odczytać");
        Tenant tenant = findTenantOrThrow(tenantId);
        return TenantResponse.from(tenant);
    }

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
    @Audited(
        action = "TENANT_UPDATED",
        entityType = "TENANT",
        captureOldValue = true,
        fetchOldValueMethod = "getTenant",
        entityIdParamIndex = 0
    )
    @Transactional
    @Override
    public TenantResponse updateTenant(UUID tenantId, UpdateTenantRequest request) {
        log.info("[TenantService] Aktualizacja tenanta: id={}", tenantId);

        Tenant tenant = findTenantOrThrow(tenantId);
        if (request.limits() != null) {
            // BE-465: limits are merged into the shared config column; lock before any field is modified
            tenantRowLock.refreshForUpdate(tenant);
        }

        // Zmiana nazwy – weryfikacja unikalności (case-insensitive, z wyłączeniem siebie)
        if (StringUtils.hasText(request.name())
                && !request.name().trim().equalsIgnoreCase(tenant.getName())) {
            if (tenantRepository.existsByNameIgnoreCaseAndIdNot(request.name(), tenantId)) {
                throw new BusinessValidationException(
                        "Nazwa tenanta jest już zajęta: '" + request.name() + "'");
            }
            tenant.setName(request.name().trim());
        }

        // Zmiana statusu
        boolean statusChanged = false;
        boolean becameBlocked = false;
        if (request.status() != null) {
            becameBlocked = tenant.getStatus() != request.status() && request.status().blocksAccess();
            log.info("[TenantService] Zmiana statusu tenanta id={}: {} -> {}",
                    tenantId, tenant.getStatus(), request.status());
            tenant.setStatus(request.status());
            statusChanged = true;
        }

        // Aktualizacja limitów (merge z aktualnym config)
        if (request.limits() != null) {
            Map<String, Object> updatedConfig = mergeConfig(tenant.getConfig(), request.limits());
            tenant.setConfig(updatedConfig);
        }

        // BE-320: uprawnienie "agenci AI" zmienia wyłącznie SUPER_ADMIN (OD-2). Kontroler już wymaga tej roli
        // (pierwsza warstwa); asercja w serwisie obejmuje wywołania z innych ścieżek (create i update).
        boolean aiAgentsChanged = false;
        boolean previousAiAgents = tenant.isAiAgentsEnabled();
        if (request.aiAgentsEnabled() != null) {
            assertSuperAdminForAiAgents(tenantId);
            if (request.aiAgentsEnabled() != previousAiAgents) {
                tenant.setAiAgentsEnabled(request.aiAgentsEnabled());
                aiAgentsChanged = true;
            }
        }

        // BE-351: flaga aplikacji mobilnej - tak samo jak 'agenci AI' tylko SUPER_ADMIN (osobna asercja, bo komunikat
        // i audyt dotycza innej flagi).
        boolean mobileAppChanged = false;
        boolean previousMobileApp = tenant.isMobileAppEnabled();
        if (request.mobileAppEnabled() != null) {
            assertSuperAdminForMobileApp(tenantId);
            if (request.mobileAppEnabled() != previousMobileApp) {
                if (request.mobileAppEnabled()) {
                    // BE-350 (review 0769d754, M1): false -> true. Wiersze, które byly ACTIVE przed wylaczeniem
                    // (hak po commicie mogl zawiesc, a zaden odczyt ich nie posprzatal), unieważniamy ZANIM flaga
                    // stanie sie true (jej zapis idzie dopiero z commitem tej transakcji) - brak okna, w którym
                    // zyja. Idempotentne; blad przerywa PATCH (bezpieczniej niz wskrzeszenie urzadzen).
                    int revoked = mobileDeviceRevoker.revokeDevicesOfTenantMobileAppDisabled(tenantId);
                    log.info("[TenantService] Wlaczenie aplikacji mobilnej: tenant={}, wczesniej aktywne urzadzenia "
                            + "unieważnione={}", tenantId, revoked);
                }
                tenant.setMobileAppEnabled(request.mobileAppEnabled());
                mobileAppChanged = true;
            }
        }

        tenant.setUpdatedAt(Instant.now());
        Tenant saved = tenantRepository.save(tenant);

        if (aiAgentsChanged) {
            recordAiAgentsChange(tenantId, previousAiAgents, saved.isAiAgentsEnabled());
        }
        if (mobileAppChanged) {
            recordMobileAppChange(tenantId, previousMobileApp, saved.isMobileAppEnabled());
            if (previousMobileApp && !saved.isMobileAppEnabled()) {
                revokeMobileDevicesAfterCommit(tenantId);
            }
        }

        // Inwaliduj cache metryk admin gdy zmienił się status tenanta
        if (statusChanged) {
            adminMetricsService.evictGlobalMetricsCache();
            // BE-233/BE-256: a real change to a blocking status (INACTIVE, SUSPENDED) closes sessions; an unchanged
            // status must not cause a reconnect storm.
            // BE-249: a blocking status refuses login, refresh, WebSocket CONNECT and HTTP requests of the tenant's users
            // through the shared TenantStatusGate (the accounts are NOT deactivated - only deactivateTenant does that).
            // This instance drops its cache entry at once (reactivation works immediately here); other instances drop
            // theirs on the CLOSE_TENANT event, otherwise after at most tenant.status-gate.ttl (30 s by default). Open
            // WebSocket sessions are closed at once on all instances (below).
            tenantStatusGate.invalidateAroundCommit(tenantId);
            if (becameBlocked) {
                webSocketSessionTerminator.closeTenantSessions(tenantId, SessionCloseReason.TENANT_DEACTIVATED);
            }
        }

        log.info("[TenantService] Tenant zaktualizowany: id={}", saved.getId());
        return TenantResponse.from(saved);
    }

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
    @Audited(
        action = "TENANT_DEACTIVATED",
        entityType = "TENANT",
        captureOldValue = true,
        fetchOldValueMethod = "getTenant",
        entityIdParamIndex = 0
    )
    @Transactional
    @Override
    public void deactivateTenant(UUID tenantId) {
        log.warn("[TenantService] Dezaktywacja tenanta: id={}", tenantId);

        Tenant tenant = findTenantOrThrow(tenantId);

        if (tenant.getStatus() == TenantStatus.INACTIVE) {
            log.info("[TenantService] Tenant {} jest już nieaktywny – pomijam", tenantId);
            return;
        }

        // Ustaw status tenanta na INACTIVE
        tenant.setStatus(TenantStatus.INACTIVE);
        tenant.setUpdatedAt(Instant.now());
        tenantRepository.save(tenant);

        // Zablokuj logowanie wszystkich użytkowników tenanta przez jeden bulk UPDATE.
        // Poprzednia implementacja używała findAll() (full table scan wszystkich tenantów!)
        // + pętla N×save – rażące N+1 problem naprawiony przez dedykowany @Modifying query.
        int disabledCount = userService.deactivateAllUsersByTenantId(tenantId);

        log.warn("[TenantService] Tenant id={} dezaktywowany. Zablokowano {} użytkowników.",
                tenantId, disabledCount);

        // Inwaliduj cache metryk admin – tenant zmienił status na INACTIVE
        adminMetricsService.evictGlobalMetricsCache();
        // BE-249: the tenant status gate (login/refresh/CONNECT/HTTP) must see INACTIVE without waiting for the TTL
        tenantStatusGate.invalidateAroundCommit(tenantId);

        // BE-233: otwarte sesje WebSocket użytkowników tenanta kończą się (na wszystkich instancjach, po commicie)
        webSocketSessionTerminator.closeTenantSessions(tenantId, SessionCloseReason.TENANT_DEACTIVATED);
    }

    /**
     * Aktualizuje konfigurację Twilio per-tenant w JSONB.
     *
     * <p>Operacja PATCH semantics: pole {@code null} w żądaniu usuwa dany klucz
     * z konfiguracji (powrót do globalnego fallbacku w {@code TwilioProperties}).
     * Pole non-null zapisuje wartość pod odpowiednim kluczem JSONB.
     *
     * <p>Nie dotyka pozostałych kluczy konfiguracji (max_agents, max_queues itp.).
     *
     * <p>ADMIN i SUPERVISOR (tenant-scoped) mogą aktualizować wyłącznie konfigurację
     * własnego tenanta (tenant_id z JWT musi zgadzać się z żądanym {@code tenantId}).
     * SUPER_ADMIN może aktualizować konfigurację dowolnego tenanta.
     *
     * @param tenantId UUID tenanta do aktualizacji
     * @param request  nowa konfiguracja Twilio (pola nullable)
     * @return DTO z zaktualizowanymi danymi tenanta
     * @throws jakarta.persistence.EntityNotFoundException gdy tenant nie istnieje
     * @throws CrossTenantAccessException gdy ADMIN/SUPERVISOR próbuje zaktualizować cudzego tenanta
     */
    @Audited(action = "TENANT_TWILIO_CONFIG_UPDATED", entityType = "TENANT")
    @Transactional
    @Override
    public TenantResponse updateTwilioConfig(UUID tenantId, TenantTwilioConfigRequest request) {
        log.info("[TenantService] Aktualizacja konfiguracji Twilio dla tenanta: id={}", tenantId);
        assertSameTenantUnlessSuperAdmin(tenantId, "zaktualizować");

        Tenant tenant = findTenantOrThrow(tenantId);
        tenantRowLock.refreshForUpdate(tenant); // BE-465: read-merge-write of the config column

        Map<String, Object> config = tenant.getConfig() != null
                ? new HashMap<>(tenant.getConfig())
                : new HashMap<>();

        if (request.twilioPhoneNumber() != null) {
            config.put("twilio_phone_number", request.twilioPhoneNumber());
            log.info("[TenantService] Ustawiono per-tenant numer Twilio dla tenantId={}", tenantId);
        } else {
            config.remove("twilio_phone_number");
            log.info("[TenantService] Usunięto per-tenant numer Twilio dla tenantId={}", tenantId);
        }

        if (request.twilioStatusCallbackUrl() != null) {
            config.put("twilio_status_callback_url", stripTenantIdParam(request.twilioStatusCallbackUrl()));
        } else {
            config.remove("twilio_status_callback_url");
        }

        tenant.setConfig(config);
        tenant.setUpdatedAt(Instant.now());
        Tenant saved = tenantRepository.save(tenant);

        log.info("[TenantService] Konfiguracja Twilio zaktualizowana: tenantId={}", tenantId);
        return TenantResponse.from(saved);
    }

    /**
     * {@inheritDoc}
     *
     * <p>BE-357: ADMIN zmienia czas dzwonienia wyłącznie własnego tenanta (tenant_id z JWT musi zgadzać się z
     * {@code tenantId}), SUPER_ADMIN dowolnego. Zakres 10-60 s pilnuje Bean Validation w żądaniu (422); tu obrona na
     * wypadek wywołania spoza kontrolera. Zmiana dotyczy nowych połączeń (czas jest zapisany na każdej próbie).
     */
    @Audited(action = "TENANT_MOBILE_RING_TIMEOUT_UPDATED", entityType = "TENANT")
    @Transactional
    @Override
    public TenantResponse updateMobileRingTimeout(UUID tenantId, int seconds) {
        assertSameTenantUnlessSuperAdmin(tenantId, "zaktualizować czas dzwonienia");
        if (seconds < Tenant.MIN_MOBILE_RING_TIMEOUT_SECONDS || seconds > Tenant.MAX_MOBILE_RING_TIMEOUT_SECONDS) {
            throw new BusinessValidationException("mobileRingTimeoutSeconds musi byc w zakresie "
                    + Tenant.MIN_MOBILE_RING_TIMEOUT_SECONDS + "-" + Tenant.MAX_MOBILE_RING_TIMEOUT_SECONDS);
        }
        Tenant tenant = findTenantOrThrow(tenantId);
        if (seconds == tenant.getMobileRingTimeoutSeconds()) {
            return TenantResponse.from(tenant); // idempotent: nothing to write
        }
        log.info("[TenantService] Zmiana czasu dzwonienia aplikacji mobilnej: tenant={}, {} -> {} s, rola={}",
                tenantId, tenant.getMobileRingTimeoutSeconds(), seconds, TenantContext.getUserRole());
        tenant.setMobileRingTimeoutSeconds(seconds);
        tenant.setUpdatedAt(Instant.now());
        return TenantResponse.from(tenantRepository.save(tenant));
    }

    /**
     * {@inheritDoc}
     *
     * <p>BE-358 (Q-13): jak {@link #updateMobileRingTimeout}: ADMIN tylko własnego tenanta, SUPER_ADMIN dowolnego;
     * zakres 15-1440 min (422). Zmiana działa od następnego przebiegu sweepera obecności (limit jest czytany z tenanta
     * w każdym przebiegu, bez cache).
     */
    @Audited(action = "TENANT_MOBILE_PRESENCE_MAX_SILENCE_UPDATED", entityType = "TENANT")
    @Transactional
    @Override
    public TenantResponse updateMobilePresenceMaxSilence(UUID tenantId, int minutes) {
        assertSameTenantUnlessSuperAdmin(tenantId, "zaktualizować limit ciszy aplikacji mobilnej");
        if (minutes < Tenant.MIN_MOBILE_PRESENCE_MAX_SILENCE_MINUTES
                || minutes > Tenant.MAX_MOBILE_PRESENCE_MAX_SILENCE_MINUTES) {
            throw new BusinessValidationException("mobilePresenceMaxSilenceMinutes musi byc w zakresie "
                    + Tenant.MIN_MOBILE_PRESENCE_MAX_SILENCE_MINUTES + "-"
                    + Tenant.MAX_MOBILE_PRESENCE_MAX_SILENCE_MINUTES);
        }
        Tenant tenant = findTenantOrThrow(tenantId);
        if (minutes == tenant.getMobilePresenceMaxSilenceMinutes()) {
            return TenantResponse.from(tenant); // idempotent: nothing to write
        }
        log.info("[TenantService] Zmiana limitu ciszy aplikacji mobilnej: tenant={}, {} -> {} min, rola={}",
                tenantId, tenant.getMobilePresenceMaxSilenceMinutes(), minutes, TenantContext.getUserRole());
        tenant.setMobilePresenceMaxSilenceMinutes(minutes);
        tenant.setUpdatedAt(Instant.now());
        return TenantResponse.from(tenantRepository.save(tenant));
    }

    /**
     * {@inheritDoc}
     *
     * <p>BE-359: jak {@link #updateMobilePresenceMaxSilence}: ADMIN tylko własnego tenanta, SUPER_ADMIN dowolnego;
     * zakres 0-600 s (422). Czas jest czytany z tenanta w momencie końca rozmowy, więc zmiana działa od następnej rozmowy.
     */
    @Audited(action = "TENANT_MOBILE_AFTER_CONTACT_SECONDS_UPDATED", entityType = "TENANT")
    @Transactional
    @Override
    public TenantResponse updateMobileAfterContactSeconds(UUID tenantId, int seconds) {
        assertSameTenantUnlessSuperAdmin(tenantId, "zaktualizować czas pracy po rozmowie agenta mobilnego");
        if (seconds < Tenant.MIN_MOBILE_AFTER_CONTACT_SECONDS || seconds > Tenant.MAX_MOBILE_AFTER_CONTACT_SECONDS) {
            throw new BusinessValidationException("mobileAfterContactSeconds musi byc w zakresie "
                    + Tenant.MIN_MOBILE_AFTER_CONTACT_SECONDS + "-" + Tenant.MAX_MOBILE_AFTER_CONTACT_SECONDS);
        }
        Tenant tenant = findTenantOrThrow(tenantId);
        if (seconds == tenant.getMobileAfterContactSeconds()) {
            return TenantResponse.from(tenant); // idempotent: nothing to write
        }
        log.info("[TenantService] Zmiana czasu pracy po rozmowie agenta mobilnego: tenant={}, {} -> {} s, rola={}",
                tenantId, tenant.getMobileAfterContactSeconds(), seconds, TenantContext.getUserRole());
        tenant.setMobileAfterContactSeconds(seconds);
        tenant.setUpdatedAt(Instant.now());
        return TenantResponse.from(tenantRepository.save(tenant));
    }

    /**
     * Sprawdza czy nazwa tenanta jest dostępna (nie zajęta przez innego tenanta).
     *
     * <p>Porównanie jest case-insensitive (zgodnie z indeksem bazy danych).
     *
     * @param name nazwa do sprawdzenia
     * @return true gdy nazwa jest wolna
     */
    @Transactional(readOnly = true)
    @Override
    public boolean isNameAvailable(String name) {
        return !tenantRepository.existsByNameIgnoreCase(name);
    }

    /**
     * Sprawdza czy nazwa jest dostępna z wyłączeniem konkretnego tenanta.
     * Używane przy walidacji podczas edycji (tenant może zachować własną nazwę).
     *
     * @param name     nazwa do sprawdzenia
     * @param tenantId UUID tenanta do wyłączenia z porównania
     * @return true gdy nazwa jest wolna (lub należy do podanego tenanta)
     */
    @Transactional(readOnly = true)
    @Override
    public boolean isNameAvailable(String name, UUID tenantId) {
        return !tenantRepository.existsByNameIgnoreCaseAndIdNot(name, tenantId);
    }

    /**
     * Zwraca listę aktywnych tenantów (status {@code ACTIVE}) posortowaną po nazwie.
     *
     * @return lista aktywnych tenantów posortowana po nazwie ASC
     */
    @Transactional(readOnly = true)
    @Override
    public List<Tenant> getActiveTenants() {
        return tenantRepository.findAllByOrderByNameAsc().stream()
                .filter(t -> t.getStatus() == TenantStatus.ACTIVE)
                .toList();
    }

    /**
     * Zwraca listę wszystkich tenantów (niezależnie od statusu) posortowaną po nazwie.
     *
     * @return lista wszystkich tenantów posortowana po nazwie ASC
     */
    @Transactional(readOnly = true)
    @Override
    public List<Tenant> getAllTenants() {
        return tenantRepository.findAllByOrderByNameAsc();
    }

    /**
     * Znajduje encję tenanta po identyfikatorze.
     *
     * @param tenantId UUID tenanta
     * @return Optional z encją tenanta, lub empty gdy nie istnieje
     */
    @Transactional(readOnly = true)
    @Override
    public Optional<Tenant> findTenantEntity(UUID tenantId) {
        return tenantRepository.findById(tenantId);
    }

    /**
     * Aktualizuje konfigurację (JSONB) tenanta i zapisuje encję.
     *
     * @param tenantId UUID tenanta do aktualizacji
     * @param config   nowa konfiguracja JSONB
     * @throws ResourceNotFoundException gdy tenant nie istnieje
     */
    @Transactional
    @Override
    public void updateTenantConfig(UUID tenantId, Map<String, Object> changes, Set<String> removedKeys) {
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant nie istnieje: " + tenantId));
        tenantRowLock.refreshForUpdate(tenant); // BE-465: merge into the current config, not into a caller's copy
        Map<String, Object> config = tenant.getConfig() != null
                ? new HashMap<>(tenant.getConfig())
                : new HashMap<>();
        config.putAll(changes);
        config.keySet().removeAll(removedKeys);
        tenant.setConfig(config);
        tenant.setUpdatedAt(Instant.now());
        tenantRepository.save(tenant);
    }

    @Transactional(readOnly = true)
    @Override
    public Set<UUID> findAllTenantIds() {
        return new java.util.HashSet<>(tenantRepository.findAllIds());
    }

    @Transactional(readOnly = true)
    @Override
    public boolean isAiAgentsEnabled(UUID tenantId) {
        return tenantId != null && tenantRepository.findAiAgentsEnabledById(tenantId).orElse(false);
    }

    @Transactional
    @Override
    public boolean enableAiAgentsForLegacyImport(UUID tenantId) {
        // system operation only: the importer runs at startup with no user; any request context is refused
        if (TenantContext.getUserIdOrNull() != null || TenantContext.getUserRole() != null) {
            throw new IllegalStateException("enableAiAgentsForLegacyImport must not run in a user context");
        }
        if (tenantRepository.enableAiAgentsIfDisabled(tenantId, Instant.now()) == 0) {
            return false;
        }
        recordAiAgentsChange(tenantId, false, true);
        return true;
    }

    /** Zmiana uprawnienia "agenci AI" dozwolona wyłącznie dla roli SUPER_ADMIN (BE-320, OD-2). */
    private void assertSuperAdminForAiAgents(UUID tenantId) {
        String role = TenantContext.getUserRole();
        if (!"SUPER_ADMIN".equals(role)) {
            log.warn("[TenantService] Odmowa zmiany uprawnienia 'agenci AI': rola={}, user={}, tenant={}",
                    role, TenantContext.getUserIdOrNull(), tenantId);
            throw new AccessDeniedException("Uprawnienie 'agenci AI' może zmieniać wyłącznie SUPER_ADMIN");
        }
    }

    /** Zmiana flagi aplikacji mobilnej dozwolona wyłącznie dla roli SUPER_ADMIN (BE-351). */
    private void assertSuperAdminForMobileApp(UUID tenantId) {
        String role = TenantContext.getUserRole();
        if (!"SUPER_ADMIN".equals(role)) {
            log.warn("[TenantService] Odmowa zmiany flagi aplikacji mobilnej: rola={}, user={}, tenant={}",
                    role, TenantContext.getUserIdOrNull(), tenantId);
            throw new AccessDeniedException("Flage aplikacji mobilnej moze zmieniac wylacznie SUPER_ADMIN");
        }
    }

    /**
     * BE-350 (decyzja właściciela Q1): po wyłączeniu aplikacji mobilnej wszystkie urządzenia tenanta zostają
     * unieważnione, a agenci wracają na kanał WEB. Wykonywane PO commicie (rollback = urządzenia nietknięte), we
     * własnej transakcji rewokatora; błąd jest tylko logowany, bo ważność urządzenia wynika też z flagi tenanta
     * w predykacie żywotności (urządzenia są martwe nawet gdy ta operacja zawiedzie, a wiersze posprząta leniwy sweep
     * i retencja).
     */
    private void revokeMobileDevicesAfterCommit(UUID tenantId) {
        publishAfterCommit(() -> {
            try {
                int revoked = mobileDeviceRevoker.revokeDevicesOfTenantMobileAppDisabled(tenantId);
                log.info("[TenantService] Aplikacja mobilna wylaczona: tenant={}, unieważnione urzadzenia={}",
                        tenantId, revoked);
            } catch (RuntimeException e) {
                meters.counter("mobile.device.revoke.hook.failed", "scope", "tenant_app_disabled").increment();
                log.error("[TenantService] Nie udalo sie unieważnić urządzeń mobilnych po wyłączeniu aplikacji "
                        + "(ważność wynika z flagi tenanta): tenant={}, error={}", tenantId, e.toString());
            }
        });
    }

    /** BE-351: audyt TENANT_MOBILE_APP_CHANGED (stara i nowa wartość flagi, nic więcej), publikowany po commicie. */
    private void recordMobileAppChange(UUID tenantId, boolean oldValue, boolean newValue) {
        log.info("[TenantService] Zmiana flagi aplikacji mobilnej: tenant={}, {} -> {}", tenantId, oldValue, newValue);
        AuditLogEvent event = new AuditLogEvent(
                TenantContext.getTenantIdOrNull(),
                TenantContext.getUserIdOrNull(),
                "TENANT_MOBILE_APP_CHANGED",
                "TENANT",
                tenantId,
                "{\"mobileAppEnabled\":" + oldValue + "}",
                "{\"mobileAppEnabled\":" + newValue + "}",
                null,
                null,
                Instant.now());
        publishAfterCommit(() -> {
            try {
                auditLogService.publishAuditEvent(event);
            } catch (RuntimeException e) {
                log.error("[TenantService] Nie udalo sie opublikowac audytu TENANT_MOBILE_APP_CHANGED: tenant={}, error={}",
                        tenantId, e.getMessage());
            }
        });
    }

    /**
     * BE-320: audyt TENANT_AI_AGENTS_CHANGED (stara i nowa wartość, bez żadnych innych danych) publikowany PO commicie
     * oraz zdarzenie unieważniające cache voicebota (też po commicie). Błąd audytu nie przerywa operacji.
     */
    private void recordAiAgentsChange(UUID tenantId, boolean oldValue, boolean newValue) {
        log.info("[TenantService] Zmiana uprawnienia 'agenci AI': tenant={}, {} -> {}", tenantId, oldValue, newValue);
        // Aktor przechwycony teraz: audyt jest publikowany dopiero po commicie (patrz publishAfterCommit).
        AuditLogEvent event = new AuditLogEvent(
                TenantContext.getTenantIdOrNull(),
                TenantContext.getUserIdOrNull(),
                "TENANT_AI_AGENTS_CHANGED",
                "TENANT",
                tenantId,
                "{\"aiAgentsEnabled\":" + oldValue + "}",
                "{\"aiAgentsEnabled\":" + newValue + "}",
                null,
                null,
                Instant.now());
        publishAfterCommit(() -> {
            try {
                auditLogService.publishAuditEvent(event);
            } catch (RuntimeException e) {
                log.error("[TenantService] Nie udało się opublikować audytu TENANT_AI_AGENTS_CHANGED: tenant={}, error={}",
                        tenantId, e.getMessage());
            }
        });
        eventPublisher.publishEvent(new VoicebotConfigChangedEvent(tenantId));
    }

    /**
     * Wykonuje akcję dopiero po COMMIT bieżącej transakcji (rollback = akcja się nie wykona), a bez aktywnej
     * synchronizacji transakcji od razu. Najmniejszy poprawny wzorzec dla audytu, który nie może opisywać zmiany,
     * której nie było (np. rollback po zapisie tenanta w {@code createTenant}).
     */
    private static void publishAfterCommit(Runnable action) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            action.run();
                        }
                    });
        } else {
            action.run();
        }
    }

    /**
     * Zlicza nowych tenantów utworzonych w każdym tygodniu ISO-8601 od podanej daty granicznej.
     *
     * @param since dolna granica {@code created_at} (włącznie)
     * @return lista par {@code [week_start, count]}, posortowana rosnąco
     */
    @Transactional(readOnly = true)
    @Override
    public List<Object[]> countNewTenantsByWeekSince(Instant since) {
        return tenantRepository.countNewTenantsByWeekSince(since);
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    private Tenant findTenantOrThrow(UUID tenantId) {
        return tenantRepository.findById(tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Tenant nie istnieje: " + tenantId));
    }

    /**
     * Weryfikuje, że wywołujący ma prawo operować na {@code tenantId}.
     *
     * <p>SUPER_ADMIN (brak tenant_id, globalny administrator platformy) omija tę
     * weryfikację. ADMIN i SUPERVISOR są tenant-scoped – mogą operować wyłącznie
     * na własnym tenancie (tenant_id z JWT musi zgadzać się z żądanym {@code tenantId}).
     *
     * @param tenantId UUID tenanta, na którym wykonywana jest operacja
     * @param action   czasownik do komunikatu logu (np. "odczytać", "zaktualizować")
     * @throws CrossTenantAccessException gdy ADMIN/SUPERVISOR próbuje operować na cudzym tenancie
     */
    private void assertSameTenantUnlessSuperAdmin(UUID tenantId, String action) {
        String role = TenantContext.getUserRole();
        if ("SUPER_ADMIN".equals(role)) {
            return;
        }
        UUID callerTenantId = TenantContext.getTenantId();
        if (!tenantId.equals(callerTenantId)) {
            log.warn("[TenantService] {} {} próbuje {} config tenanta {}, własny tenant: {}",
                    role, TenantContext.getUserIdOrNull(), action, tenantId, callerTenantId);
            throw new CrossTenantAccessException(tenantId, callerTenantId);
        }
    }

    /**
     * Buduje mapę config JSONB z DTO limitów.
     * Jeśli limits jest null, zwraca domyślne wartości.
     *
     * <p><strong>BE-116:</strong> {@code recording_retention_days} NIE jest już zapisywany tutaj —
     * jedynym źródłem prawdy dla retencji nagrań jest {@code tenant_retention_policy} (kategoria
     * {@code RECORDINGS}, zarządzana przez {@link RetentionPolicyService}).
     */
    private Map<String, Object> buildConfig(TenantResourceLimitsDto limits) {
        Map<String, Object> config = new HashMap<>();

        if (limits == null) {
            config.put("max_agents", 100);
            config.put("max_queues", 50);
            config.put("max_campaigns", 20);
            config.put("timezone", "Europe/Warsaw");
        } else {
            config.put("max_agents", limits.maxAgents() != null ? limits.maxAgents() : 100);
            config.put("max_queues", limits.maxQueues() != null ? limits.maxQueues() : 50);
            config.put("max_campaigns", limits.maxCampaigns() != null ? limits.maxCampaigns() : 20);
            config.put("timezone",
                    StringUtils.hasText(limits.timezone()) ? limits.timezone() : "Europe/Warsaw");
        }

        return config;
    }

    /**
     * Scala aktualną konfigurację z nowymi wartościami z DTO.
     * Nadpisuje tylko pola, które są podane (nie-null) w DTO.
     *
     * <p><strong>BE-116:</strong> {@code recording_retention_days} NIE jest już obsługiwany tutaj —
     * retencja nagrań jest aktualizowana wyłącznie przez dedykowany endpoint polityk retencji
     * ({@code RetentionController}, BE-118), nie przez {@code PATCH /api/tenants/{id}}.
     */
    private Map<String, Object> mergeConfig(Map<String, Object> existing, TenantResourceLimitsDto updates) {
        Map<String, Object> config = existing != null ? new HashMap<>(existing) : new HashMap<>();

        if (updates.maxAgents() != null) {
            config.put("max_agents", updates.maxAgents());
        }
        if (updates.maxQueues() != null) {
            config.put("max_queues", updates.maxQueues());
        }
        if (updates.maxCampaigns() != null) {
            config.put("max_campaigns", updates.maxCampaigns());
        }
        if (StringUtils.hasText(updates.timezone())) {
            config.put("timezone", updates.timezone());
        }

        return config;
    }

    private String stripTenantIdParam(String url) {
        if (url == null) return null;
        return url.replaceAll("[?&]tenantId=[^&]*", "").replaceAll("\\?$", "");
    }
}
