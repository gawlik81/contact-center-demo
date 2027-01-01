package com.contactcenter.security;

import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Konfiguracja Spring Security 6 – pełna implementacja BE-003.
 *
 * <p>Zmiany w BE-003 względem BE-002:
 * <ul>
 *   <li>Dodano {@link JwtAuthFilter} ustawiający SecurityContext (Authentication)
 *       – rejestrowany PRZED {@link TenantFilter}</li>
 *   <li>Skonfigurowano {@link DaoAuthenticationProvider} z {@link UserDetailsServiceImpl}
 *       i BCryptPasswordEncoder(12)</li>
 *   <li>Dodano {@link AuthenticationManager} bean (do wstrzyknięcia w AuthService)</li>
 *   <li>Dodano CORS konfigurację dla Angular SPA</li>
 *   <li>Endpointy MFA (/api/auth/mfa/**) i logout wymagają Bearer JWT (NIE są publiczne –
 *       publiczne są tylko /api/auth/login i /api/auth/refresh)</li>
 * </ul>
 *
 * <p>Kolejność filtrów (od pierwszego do ostatniego):
 * <ol>
 *   <li>{@link JwtAuthFilter} – weryfikuje JWT, ustawia SecurityContext</li>
 *   <li>{@link TenantFilter} – ekstrahuje tenant_id, ustawia TenantContext</li>
 *   <li>{@code UsernamePasswordAuthenticationFilter} – pomijany (STATELESS)</li>
 *   <li>{@code ExceptionTranslationFilter} – obsługuje AccessDeniedException / AuthenticationException</li>
 * </ol>
 *
 * <p>Sesje: STATELESS. CSRF: wyłączone (REST API z JWT).
 */
@Slf4j
@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true, securedEnabled = true)
@RequiredArgsConstructor
public class SecurityConfig {

    private final TenantFilter tenantFilter;
    private final JwtAuthFilter jwtAuthFilter;
    private final UserDetailsServiceImpl userDetailsService;
    private final PasswordEncoder passwordEncoder;
    private final UnauthorizedEntryPoint unauthorizedEntryPoint;

    /** Dozwolone origins CORS – nadpisywalne przez ENV var (prod: domena SPA). */
    @Value("${cors.allowed-origins:http://localhost:4200,http://localhost:3000}")
    private List<String> allowedOrigins;

    // =========================================================================
    // Security Filter Chain
    // =========================================================================

    /**
     * Łańcuch filtrów dla zasobów plugin UI — musi mieć wyższy priorytet (@Order(1)) niż główny
     * łańcuch, żeby Spring Security zastosował inne nagłówki security (brak X-Frame-Options: DENY)
     * dla plików serwowanych w sandboxowanym iframe agenta.
     *
     * <p>Plugin-assets są publiczne i nie wymagają JWT — autoryzacja odbywa się na poziomie
     * strony hosta (Angular wstrzykuje URL iframe tylko dla zalogowanego agenta z dostępem).
     */
    @Bean
    @Order(1)
    public SecurityFilterChain pluginAssetFilterChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/plugin-assets/**", "/plugin-ui-sdk.js")
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .headers(h -> h
                .frameOptions(fo -> fo.sameOrigin())
                // HSTS is owned by nginx, see below
                .httpStrictTransportSecurity(hsts -> hsts.disable())
            );
        return http.build();
    }

    /**
     * Główny łańcuch filtrów bezpieczeństwa.
     *
     * <p>Kolejność filtrów jest kluczowa:
     * <ol>
     *   <li>JwtAuthFilter musi być przed TenantFilter (SecurityContext przed TenantContext)</li>
     *   <li>Obydwa filtry muszą być przed UsernamePasswordAuthenticationFilter</li>
     * </ol>
     */
    @Bean
    @Order(2)
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // CSRF – wyłączone (REST API z JWT; CSRF chroni tylko session-based auth)
            .csrf(AbstractHttpConfigurer::disable)

            // CORS – skonfigurowany dla Angular SPA
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))

            // HSTS (BE-354, review N5): owned by nginx on the real https host, NOT by Spring. Since the backend honours
            // X-Forwarded-Proto from the trusted proxy, every request looks secure to it, and Spring Security's default
            // would send "Strict-Transport-Security: max-age=31536000 ; includeSubDomains" for ANY host that reaches the
            // backend (the demo nginx hard-codes X-Forwarded-Proto https even for plain http): a year-long pin on the
            // host and all its subdomains, decided by a header nobody chose. nginx sets it where the real scheme is known.
            .headers(h -> h.httpStrictTransportSecurity(hsts -> hsts.disable()))

            // Sesje: STATELESS – JWT eliminuje potrzebę sesji HTTP
            .sessionManagement(session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

            // Brak (lub unieważnione) uwierzytelnienie na chronionym zasobie -> 401 ProblemDetail.
            // Bez tego Spring Security odpowiada domyślnym 403 (Http403ForbiddenEntryPoint) także dla tokenu
            // poprawnie podpisanego, ale unieważnionego przez JwtAuthFilter (blacklista, revoked-since, tenant
            // nieaktywny), a frontend odświeża/wylogowuje wyłącznie na 401. accessDeniedHandler (uwierzytelniony
            // bez uprawnień) pozostaje domyślny -> 403.
            .exceptionHandling(eh -> eh.authenticationEntryPoint(unauthorizedEntryPoint))

            // Reguły autoryzacji
            // Lista publicznych ścieżek zsynchronizowana z PublicPathsConfig.PUBLIC_PREFIXES
            .authorizeHttpRequests(auth -> auth
                // Dispatch ERROR (forward kontenera na /error po bledzie poza MVC, np. wyjatek w filtrze lub
                // sendError). JwtAuthFilter/TenantFilter (OncePerRequestFilter) go pomijaja, wiec bez tej reguly
                // zadanie trafialoby jako anonimowe na anyRequest().authenticated() i zwykly blad 5xx zamienialby
                // sie w 401 (frontend: refresh/wylogowanie). /error zwraca tylko domyslne atrybuty Boot
                // (timestamp, status, error, path) - server.error.include-* nie sa wlaczone.
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                // Health check – publiczny (Kubernetes liveness/readiness probe)
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                // Dokumentacja API – publiczna w DEV
                .requestMatchers("/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                // Auth endpoints – publiczne (logowanie, refresh tokenów)
                .requestMatchers("/api/auth/login", "/api/auth/refresh").permitAll()
                // Publiczne API (bez JWT) – np. lista tenantów na stronie logowania
                .requestMatchers("/api/public/**").permitAll()
                // Webhooks zewnętrzne (Facebook, Instagram, WhatsApp) – weryfikacja przez HMAC
                .requestMatchers("/webhooks/**").permitAll()
                // Webhooks social media pod /api/webhooks/** – publiczne (brak JWT z platform zewnętrznych)
                // Weryfikacja autentyczności przez HMAC signature (TODO: produkcja)
                .requestMatchers("/api/webhooks/**").permitAll()
                // Webhook VoIP od providera telefonii – publiczny, weryfikacja przez X-Webhook-Secret
                .requestMatchers("/api/telephony/webhook/**").permitAll()
                // OAuth callback – wywoływany przez serwer Facebook/Instagram bez JWT
                // Bezpieczeństwo przez weryfikację parametru 'state' (OAuth CSRF protection)
                .requestMatchers("/api/oauth/*/callback").permitAll()
                // Hold music TwiML – publiczny, wywoływany przez Twilio jako waitUrl w Conference
                .requestMatchers("/api/telephony/hold-music").permitAll()
                // Zasoby UI pluginu (plugin-ui/) – publiczne, wczytywane przez sandboxowany
                // <iframe> bez JWT agenta (autoryzacja przez stronę hosta, ARCHITECTURE.md §11.10,
                // EPIC-28 BE-107). Pliki statyczne, niesekretne, identyczne dla każdej instalacji
                // tej samej wersji pluginu.
                .requestMatchers("/plugin-assets/**").permitAll()
                // PluginUiSdk – plik statyczny (resources/static/plugin-ui-sdk.js) wstrzykiwany
                // przez deweloperów pluginów w plugin-ui/index.html; serwowany pod tym samym
                // sandboxowanym iframe co /plugin-assets/**, bez JWT agenta (uzupełnienie
                // kontraktu FE-099, EPIC-28 – plik nieprzewidziany w BE-107).
                .requestMatchers("/plugin-ui-sdk.js").permitAll()
                // WebSocket endpoint (SockJS) – publiczny (HTTP → WS upgrade); autentykacja przez JWT w STOMP CONNECT
                .requestMatchers("/ws/**").permitAll()
                // WebSocket endpoint (plain WS + STOMP, bez SockJS) – używany przez Angular Agent Desktop
                .requestMatchers("/ws-native/**").permitAll()
                // Endpoint przyjmowania logów z frontendu – publiczny (FE wysyła logi przed zalogowaniem)
                .requestMatchers("/api/logs").permitAll()
                // Actuator (poza health, reguła wyżej) – tylko SUPER_ADMIN (BE-329 review): metryki są ogólnoplatformowe
                // (np. voicebot.slots.active), a loggers/env pozwalają zmieniać logowanie i czytać konfigurację.
                .requestMatchers("/actuator/**").hasRole("SUPER_ADMIN")
                // Endpointy ADMIN platformy – tylko rola SUPER_ADMIN (refaktor ról:
                // SUPER_ADMIN przejmuje dzisiejszy zakres cross-tenant dawnego ADMIN)
                .requestMatchers("/api/admin/**").hasRole("SUPER_ADMIN")
                // Odczyt/zapis konfiguracji Twilio per-tenant – SUPER_ADMIN (cross-tenant),
                // ADMIN lub SUPERVISOR własnego tenanta (FE-025)
                // Musi być przed ogólną regułą /api/tenants/** (Spring Security dopasowuje po kolei)
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/tenants/*/config").hasAnyRole("SUPER_ADMIN", "ADMIN", "SUPERVISOR")
                .requestMatchers(org.springframework.http.HttpMethod.PATCH, "/api/tenants/*/config").hasAnyRole("SUPER_ADMIN", "ADMIN", "SUPERVISOR")
                // Czas dzwonienia telefonu agenta mobilnego (BE-357) - SUPER_ADMIN lub ADMIN; wlasnosc tenanta
                // weryfikuje TenantServiceImpl (CrossTenantAccessException -> 403). Przed regula /api/tenants/**.
                .requestMatchers(org.springframework.http.HttpMethod.PATCH, "/api/tenants/*/mobile-ring-timeout").hasAnyRole("SUPER_ADMIN", "ADMIN")
                // Maksymalny czas ciszy aplikacji mobilnej (BE-358) - jak wyzej: SUPER_ADMIN lub ADMIN, wlasnosc tenanta
                // weryfikuje TenantServiceImpl. Przed regula /api/tenants/**.
                .requestMatchers(org.springframework.http.HttpMethod.PATCH, "/api/tenants/*/mobile-presence-max-silence").hasAnyRole("SUPER_ADMIN", "ADMIN")
                // Czas pracy po rozmowie agenta mobilnego (BE-359) - jak wyzej. Przed regula /api/tenants/**.
                .requestMatchers(org.springframework.http.HttpMethod.PATCH, "/api/tenants/*/mobile-after-contact-seconds").hasAnyRole("SUPER_ADMIN", "ADMIN")
                // Retencja danych per-tenant (polityki/purge/historia) – ADMIN własnego tenanta
                // (BE-118, EPIC-29). {tenantId} z ścieżki jest jawnie weryfikowane przeciw
                // TenantContext.getTenantId() w RetentionController (403 przy niezgodności) –
                // ta reguła tylko dopuszcza rolę ADMIN do filtra, nie zastępuje tej weryfikacji.
                // Musi być przed ogólną regułą /api/tenants/** (Spring Security dopasowuje po kolei)
                .requestMatchers("/api/tenants/*/retention/**").hasRole("ADMIN")
                // Tenant management – tylko SUPER_ADMIN (BE-006, refaktor ról)
                .requestMatchers("/api/tenants/**").hasRole("SUPER_ADMIN")
                // Lista numerów Twilio – wyjątek od reguły "Twilio config = techniczne ADMIN-only":
                // numery telefonów i reguły routingu są biznesową konfiguracją dostępną dla
                // SUPERVISOR (strona "Numery telefonów"), a ten odczyt nie ujawnia żadnych
                // sekretów Twilio (tylko sid/numer/nazwa). Musi być przed ogólną regułą poniżej.
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/supervisor/twilio-config/phone-numbers").hasAnyRole("ADMIN", "SUPERVISOR")
                // Twilio config – zarządzanie per-tenant konfiguracją Twilio (BE-057).
                // Refaktor ról: techniczne 5 obszarów przechodzą z SUPERVISOR na (nowy) ADMIN.
                .requestMatchers("/api/supervisor/twilio-config/**").hasRole("ADMIN")
                // AI Config – zarządzanie konfiguracją AI per-tenant (BE-088). Refaktor ról: j.w.
                .requestMatchers("/api/supervisor/ai-config/**").hasRole("ADMIN")
                // Voicebot Config – własna konfiguracja voicebota tenanta (BE-321, OD-14): tylko ADMIN, SUPERVISOR bez dostępu.
                .requestMatchers("/api/supervisor/voicebot-config/**").hasRole("ADMIN")
                // AI Summary – generowanie podsumowania AI dla kontaktu (BE-090)
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/contacts/*/ai-summary").hasAnyRole("AGENT", "SUPERVISOR", "ADMIN")
                // Wszystkie pozostałe endpointy – wymagają autentykacji
                .anyRequest().authenticated()
            )

            // JwtAuthFilter: ustawia SecurityContext (Authentication)
            // Musi być PRZED TenantFilter i UsernamePasswordAuthenticationFilter
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)

            // TenantFilter: ekstrahuje tenant_id z JWT, ustawia TenantContext
            // Musi być PO JwtAuthFilter (bo TenantFilter też parsuje JWT)
            .addFilterAfter(tenantFilter, JwtAuthFilter.class);

        log.info("[Security] SecurityFilterChain skonfigurowany (BE-003: JwtAuthFilter + TenantFilter aktywne).");
        return http.build();
    }

    // =========================================================================
    // Authentication
    // =========================================================================

    /**
     * AuthenticationManager used by {@code AuthServiceImpl#login}: one {@link DaoAuthenticationProvider} (loads the
     * user via {@link UserDetailsServiceImpl}, verifies the bcrypt hash).
     *
     * <p>{@link DaoAuthenticationProvider} calls:
     * <ol>
     *   <li>{@code UserDetailsService.loadUserByUsername(tenantId:email)}</li>
     *   <li>{@code PasswordEncoder.matches(rawPassword, encodedPassword)}</li>
     * </ol>
     *
     * <p>The provider is deliberately NOT a bean: an {@code AuthenticationProvider} bean makes Spring Security log
     * "Global AuthenticationManager configured with an AuthenticationProvider bean" (the global manager would be
     * built from it, while the application only needs this manager). The manager is built explicitly instead, the
     * same way {@code AuthenticationConfiguration} would build it (a {@link ProviderManager} over the provider,
     * credentials erased, authentication events published), so the login behaviour is unchanged.
     */
    @Bean
    public AuthenticationManager authenticationManager(ApplicationEventPublisher eventPublisher) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        // Nie ujawniamy czy konto istnieje czy hasło jest złe (security best practice)
        provider.setHideUserNotFoundExceptions(true);
        ProviderManager manager = new ProviderManager(provider);
        manager.setAuthenticationEventPublisher(new DefaultAuthenticationEventPublisher(eventPublisher));
        return manager;
    }

    // =========================================================================
    // CORS
    // =========================================================================

    /**
     * Konfiguracja CORS dla Angular SPA.
     *
     * <p>Dozwolone origins konfigurowane przez {@code cors.allowed-origins}
     * (domyślnie: localhost:4200 i localhost:3000 dla dev).
     *
     * <p>W produkcji ustaw: {@code CORS_ALLOWED_ORIGINS=https://app.yourdomain.com}
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        // Dozwolone origins (lista domen SPA)
        config.setAllowedOrigins(allowedOrigins);

        // Dozwolone metody HTTP
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));

        // Dozwolone nagłówki
        config.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Accept",
                "X-Request-Id",
                "X-Tenant-Id",
                "X-Answer-Attempt-Id"
        ));

        // Eksponowane nagłówki (dostępne przez JavaScript po stronie klienta)
        config.setExposedHeaders(List.of("Authorization"));

        // Poświadczenia (cookies, Authorization header) dozwolone przy CORS
        config.setAllowCredentials(true);

        // Czas cache preflight request (sekundy)
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);

        log.info("[Security] CORS skonfigurowany. Allowed origins: {}", allowedOrigins);
        return source;
    }
}
