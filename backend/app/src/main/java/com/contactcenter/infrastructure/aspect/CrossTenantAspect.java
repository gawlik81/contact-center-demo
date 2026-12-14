package com.contactcenter.infrastructure.aspect;

import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.security.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.AfterThrowing;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.aspectj.lang.annotation.Pointcut;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.UUID;

/**
 * Aspekt AOP monitorujący i logujący próby dostępu cross-tenant.
 *
 * <p><strong>Odpowiedzialności:</strong>
 * <ol>
 *   <li><strong>Logowanie prób cross-tenant</strong> – gdy {@link CrossTenantAccessException}
 *       jest rzucony przez repozytorium lub serwis domenowy, aspekt loguje WARNING
 *       z pełnym kontekstem (tenant, zasób, metoda).</li>
 *   <li><strong>Weryfikacja kontekstu</strong> – sprawdza, czy TenantContext jest ustawiony
 *       przed wywołaniem metod warstwy domenowej (wczesne wykrycie błędów konfiguracji).</li>
 * </ol>
 *
 * <p><strong>Pointcuty:</strong>
 * <ul>
 *   <li>{@code domainServiceMethods()} – wszystkie publiczne metody serwisów domenowych
 *       ({@code @Service} w pakiecie {@code com.contactcenter.domain})</li>
 *   <li>{@code repositoryMethods()} – wszystkie publiczne metody repozytoriów
 *       ({@code @Repository} w pakiecie {@code com.contactcenter.domain})</li>
 * </ul>
 *
 * <p>Aspekt NIE blokuje wykonania (nie rzuca wyjątków samodzielnie) – jedynie loguje.
 * Blokowanie dostępu jest odpowiedzialnością {@link com.contactcenter.domain.repository.TenantAwareRepository}.
 */
@Slf4j
@Aspect
@Component
public class CrossTenantAspect {

    /** BE-259: simple class/method names allowed without TenantContext under {@code /plugin-assets/}. */
    public static final String RUNTIME_MANAGER_CLASS = "PluginRuntimeManagerImpl";
    public static final String FIND_ACTIVE_HANDLE = "findActiveHandle";
    public static final String RUNTIME_SYNC_CLASS = "PluginRuntimeSyncServiceImpl";
    public static final String ENSURE_INSTALLATION_LOADED = "ensureInstallationLoaded";

    /**
     * BE-261: prefiksy publiczne, pod którymi brak TenantContext w wątku HTTP jest oczekiwany
     * (ERROR wyciszony do TRACE). Ścisła podlista {@code PublicPathsConfig.PUBLIC_PREFIXES}
     * (BE-262: bez wyjątków tylko-w-aspekcie; test spójności to wymusza). Semantyka: {@code startsWith}.
     * Endpointy MFA ({@code /api/auth/mfa/**}) wymagają JWT, więc TenantContext jest tam ustawiony
     * i ewentualny jego brak ma logować ERROR.
     *
     * <p>Dodając publiczny prefiks w {@code PublicPathsConfig} zdecyduj, czy trafia tu (wyciszenie),
     * czy na jawną listę „publiczne, ale nie wyciszane" w teście spójności.
     */
    public static final List<String> EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT = List.of(
            // Auth: login/refresh nie wymagają JWT (MFA wymaga JWT – celowo nie wyciszane, BE-262)
            "/api/auth/login",
            "/api/auth/refresh",
            "/api/telephony/webhook",
            "/api/telephony/hold-music",
            "/api/public/",
            "/api/oauth/",
            // takze trasy voicebota ElevenLabs per tenant (BE-325/BE-326): tenant jest w adresie, ale TenantContext
            // ustawia dopiero kod po uwierzytelnieniu (VoicebotConfigProvider/serwisy) - wyciszenie jest swiadome
            "/api/webhooks/",
            "/api/logs"
    );

    // =========================================================================
    // Pointcuty
    // =========================================================================

    /**
     * Wszystkie publiczne metody serwisów domenowych w pakiecie domain,
     * z wyjątkiem pakietu domain.websocket.
     *
     * <p>Klasy w domain.websocket (np. WebSocketEventBroadcaster) celowo nie korzystają
     * z TenantContext – działają w wątkach RabbitMQ listener, które nie przechodzą
     * przez TenantFilter. Włączenie ich do pointcutu generuje fałszywe ERROR logi.
     */
    @Pointcut("within(@org.springframework.stereotype.Service *) && " +
              "within(com.contactcenter.domain..*) && " +
              "!within(com.contactcenter.domain.websocket.*)")
    public void domainServiceMethods() {}

    /**
     * Wszystkie publiczne metody repozytoriów w pakiecie domain.
     */
    @Pointcut("within(@org.springframework.stereotype.Repository *) && " +
              "within(com.contactcenter.domain..*)")
    public void repositoryMethods() {}

    /**
     * Publiczne metody serwisów i repozytoriów domenowych.
     */
    @Pointcut("domainServiceMethods() || repositoryMethods()")
    public void domainLayerMethods() {}

    // =========================================================================
    // Advice
    // =========================================================================

    /**
     * Loguje WARNING gdy wykryto próbę dostępu cross-tenant.
     *
     * <p>Wywoływany po rzuceniu {@link CrossTenantAccessException} przez
     * dowolną metodę warstwy domenowej. Wyjątek jest dalej propagowany.
     *
     * @param joinPoint punkt złączenia – dostarcza informacje o metodzie
     * @param ex        rzucony wyjątek cross-tenant
     */
    @AfterThrowing(
            pointcut = "domainLayerMethods()",
            throwing = "ex"
    )
    public void logCrossTenantAttempt(JoinPoint joinPoint, CrossTenantAccessException ex) {
        UUID requestingTenant = ex.getRequestingTenantId();
        UUID resourceId = ex.getResourceId();

        String className  = joinPoint.getTarget().getClass().getSimpleName();
        String methodName = joinPoint.getSignature().getName();

        log.warn("[CrossTenant][Security] PRÓBA DOSTĘPU CROSS-TENANT: " +
                        "metoda={}.{}, zasób={}, tenant_żądający={}",
                className, methodName, resourceId, requestingTenant);

        // Dodatkowy alarm dla security audit – poziom WARN jest monitorowany przez SIEM
        if (log.isWarnEnabled()) {
            log.warn("[CrossTenant][AUDIT] Potencjalne naruszenie izolacji tenantów: " +
                    "tenant={} próbował uzyskać dostęp do zasobu={} (szczegóły: {})",
                    requestingTenant, resourceId, ex.getMessage());
        }
    }

    /**
     * Weryfikuje, że TenantContext jest ustawiony przed wywołaniem metod serwisowych.
     *
     * <p>Sprawdzenie jest aktywne <strong>tylko dla żądań HTTP</strong> – wątki
     * asynchroniczne (RabbitMQ listenery, {@code @Scheduled}, {@code @Async}) działają
     * poza HTTP pipeline i celowo nie mają TenantContext. Obecność aktywnego
     * {@code RequestAttributes} jest wyznacznikiem wątku HTTP.
     *
     * <p>Gdy TenantContext nie jest ustawiony dla żądania HTTP, to błąd konfiguracji
     * filtrów (TenantFilter powinien był zablokować żądanie wcześniej). Loguje ERROR.
     * Wyjątek: lookupy runtime pluginów ({@code findActiveHandle}, {@code ensureInstallationLoaded})
     * pod publicznym {@code /plugin-assets/} (BE-259) – patrz {@link #isPluginAssetRuntimeLookup}.
     *
     * @param joinPoint punkt złączenia
     */
    @Before("domainServiceMethods()")
    public void verifyTenantContext(JoinPoint joinPoint) {
        if (!TenantContext.isSet()) {
            String className  = joinPoint.getTarget().getClass().getSimpleName();
            String methodName = joinPoint.getSignature().getName();

            if (isAuthenticationBootstrapMethod(className, methodName)) {
                log.trace("[CrossTenant][AuthBootstrap] TenantContext nie ustawiony dla {}.{} "
                        + "(oczekiwane – wywołanie z JwtAuthFilter/UserDetailsServiceImpl "
                        + "przed TenantFilter)", className, methodName);
                return;
            }

            // SUPER_ADMIN (globalny administrator platformy, refaktor ról) celowo nie ma
            // tenant_id – TenantFilter nie wywołuje TenantContext.setTenantId() dla tej roli,
            // więc isSet() zawsze zwróci false. To NIE jest błąd konfiguracji filtrów.
            if ("SUPER_ADMIN".equals(TenantContext.getUserRole())) {
                log.trace("[CrossTenant][SuperAdmin] TenantContext bez tenant_id dla {}.{} "
                        + "(oczekiwane – SUPER_ADMIN jest globalny, brak tenanta)",
                        className, methodName);
                return;
            }

            // Sprawdź czy wywołanie pochodzi z wątku HTTP czy asynchronicznego.
            // RequestContextHolder ma aktywne atrybuty tylko dla żądań HTTP.
            boolean isHttpRequestThread = RequestContextHolder.getRequestAttributes() != null;

            if (isHttpRequestThread) {
                // Sprawdź URI – webhooks Twilio są publiczne i celowo nie mają TenantContext.
                // Logowanie ERROR dla tych ścieżek byłoby fałszywym alarmem.
                String requestUri = resolveRequestUri();
                if (isPluginAssetRuntimeLookup(requestUri, className, methodName)) {
                    log.trace("[CrossTenant][PluginAsset] TenantContext nie ustawiony dla {}.{} "
                            + "(oczekiwane – publiczny /plugin-assets/, lookup po installationId; BE-259)",
                            className, methodName);
                } else if (requestUri != null && isExpectedPublicPath(requestUri)) {
                    log.trace("[CrossTenant][Public] TenantContext nie ustawiony dla publicznego "
                            + "endpointu {}.{} (URI={}; oczekiwane – TenantFilter pomija tę ścieżkę)",
                            className, methodName, requestUri);
                } else {
                    // Brak TenantContext w wątku HTTP = błąd konfiguracji (TenantFilter pominięty)
                    log.error("[CrossTenant][Config] TenantContext NIE JEST ustawiony dla metody {}.{} " +
                            "w wątku HTTP. Sprawdź czy TenantFilter jest poprawnie zarejestrowany " +
                            "w SecurityConfig.",
                            className, methodName);
                }
            } else {
                // Wątek async (RabbitMQ, @Scheduled) – brak TenantContext jest oczekiwany.
                // Serwisy domenowe wywołane z tych wątków powinny przyjmować tenantId jako
                // jawny parametr (setTenantContextInDb(uuid) zamiast setTenantContextInDb()).
                log.trace("[CrossTenant][Async] TenantContext nie ustawiony w wątku async dla {}.{} " +
                        "(oczekiwane – wątek: {})",
                        className, methodName, Thread.currentThread().getName());
            }

            // Nie rzucamy wyjątku – pozwalamy na propagację ISE z TenantContext.getTenantId()
            // gdy metoda domeny spróbuje go użyć bez jawnego parametru tenantId.
        }
    }

    /**
     * Metody serwisów domenowych wywoływane przez JwtAuthFilter / UserDetailsServiceImpl
     * jako część bootstrapu autentykacji – PRZED TenantFilter, więc TenantContext
     * jest celowo nieustawiony niezależnie od URI żądania.
     *
     * <p>{@code findAuthenticatableGlobalUser} (refaktor ról, SUPER_ADMIN) jest odpowiednikiem
     * {@code findAuthenticatableUser} dla logowania globalnego (bez tenanta) – wywoływana
     * przez {@code JwtAuthFilter} na KAŻDYM uwierzytelnionym żądaniu SUPER_ADMIN (nie tylko
     * {@code /api/auth/login}), więc musi być tu wymieniona jawnie – w przeciwnym razie każde
     * żądanie SUPER_ADMIN (np. {@code GET /api/tenants}) generowałoby fałszywy alarm ERROR
     * poniżej (URI nie pasuje do {@link #isExpectedPublicPath}).
     */
    private boolean isAuthenticationBootstrapMethod(String className, String methodName) {
        return "UserServiceImpl".equals(className)
            && ("findAuthenticatableUser".equals(methodName)
                || "findAuthenticatableGlobalUser".equals(methodName));
    }

    /**
     * BE-259: publiczny endpoint {@code /plugin-assets/{installationId}/**} woła na wątku HTTP
     * wyłącznie dwie metody runtime pluginów, które celowo nie używają {@code TenantContext}.
     * Wyciszenie dotyczy KOMBINACJI ścieżki i metody – inna metoda domenowa pod tym samym
     * prefiksem nadal jest zgłaszana jako ERROR (błąd konfiguracji / wyciek kontekstu).
     *
     * <p>Uzasadnienie bezpieczeństwa: endpoint jest publiczny z założenia ({@code SecurityConfig}
     * permitAll, {@code PublicPathsConfig} zawiera prefiks, {@code TenantFilter} go pomija).
     * Dostęp kluczuje nieodgadywalny {@code installationId} (UUID), a serwowane są wyłącznie
     * statyczne pliki rozpakowanego {@code plugin-ui/} aktywnej instalacji.
     * {@code findActiveHandle} czyta mapę w pamięci, a {@code ensureInstallationLoaded} na wątku
     * HTTP woła tylko {@code findActiveHandle} i deleguje lazy load (z limitem i negative cache)
     * na wątek {@code assetExecutor}, który nie jest wątkiem HTTP, a tenant ustawia lokalnie
     * ({@code reconcileInstallation} → {@code withTenant}). Zapytanie o tenanta poza RLS jest
     * zakresem BE-247.
     *
     * <p>Prefiks jest ścisły i rozróżnia wielkość liter: {@code /plugin-assets-x}, {@code /plugin-assets}
     * i {@code /PLUGIN-ASSETS/} NIE pasują. ({@code /plugin-ui-sdk.js} to plik statyczny i nie
     * przechodzi przez serwisy domenowe.)
     */
    private boolean isPluginAssetRuntimeLookup(String uri, String className, String methodName) {
        if (uri == null || !uri.startsWith("/plugin-assets/")) {
            return false;
        }
        return (RUNTIME_MANAGER_CLASS.equals(className) && FIND_ACTIVE_HANDLE.equals(methodName))
            || (RUNTIME_SYNC_CLASS.equals(className) && ENSURE_INSTALLATION_LOADED.equals(methodName));
    }

    /**
     * Publiczne ścieżki, dla których brak TenantContext jest oczekiwany.
     *
     * <p>Źródłem prawdy dla ścieżek publicznych jest {@code security/PublicPathsConfig}
     * (używane przez {@code TenantFilter}). Ta lista to ŚWIADOMA podlista – nie jest z niej
     * wyprowadzana automatycznie, bo wtedy każdy nowy publiczny endpoint po cichu traciłby
     * alarm ERROR. Spójność pilnuje {@code CrossTenantAspectPublicPathConsistencyTest} (BE-261).
     */
    private boolean isExpectedPublicPath(String uri) {
        return EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT.stream().anyMatch(uri::startsWith);
    }

    /**
     * Bezpiecznie pobiera URI aktualnego żądania HTTP.
     *
     * @return URI żądania lub null gdy nie można odczytać (np. wątek async)
     */
    private String resolveRequestUri() {
        try {
            ServletRequestAttributes attrs =
                    (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
            HttpServletRequest request = attrs.getRequest();
            return request.getRequestURI();
        } catch (Exception e) {
            return null;
        }
    }
}
