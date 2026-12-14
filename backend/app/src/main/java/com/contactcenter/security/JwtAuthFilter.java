package com.contactcenter.security;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.security.JwtParser.JwtClaims;
import com.contactcenter.security.JwtParser.JwtValidationException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Date;

/**
 * Filtr HTTP ustawiający {@link org.springframework.security.core.context.SecurityContext}
 * na podstawie JWT access tokenu.
 *
 * <p>Odpowiedzialności (oddzielone od {@link TenantFilter}):
 * <ul>
 *   <li>Ekstrahuje JWT z nagłówka {@code Authorization: Bearer}</li>
 *   <li>Sprawdza blacklistę tokenów w Redis</li>
 *   <li>Ładuje {@link AppUserDetails} przez {@link UserDetailsServiceImpl}</li>
 *   <li>Ustawia {@link UsernamePasswordAuthenticationToken} w SecurityContext</li>
 * </ul>
 *
 * <p>Kolejność filtrów w filter chain:
 * <ol>
 *   <li>{@link JwtAuthFilter} – ustawia SecurityContext (Authentication)</li>
 *   <li>{@link TenantFilter} – ustawia TenantContext (ThreadLocal)</li>
 *   <li>{@code UsernamePasswordAuthenticationFilter} – pomijany (STATELESS)</li>
 * </ol>
 *
 * <p>Dla publicznych endpointów ({@link PublicPathsConfig#PUBLIC_PREFIXES}) filtr przepuszcza żądanie
 * bez autentykacji
 * (SecurityContext pozostaje pusty – Spring Security sprawdza to w autoryzacji).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtParser jwtParser;
    private final TokenBlacklistService tokenBlacklistService;
    private final UserDetailsServiceImpl userDetailsService;
    private final TokenRevocationService tokenRevocationService;
    private final TenantStatusGate tenantStatusGate;

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        String path = request.getRequestURI();

        // Publiczne endpointy – pomijamy weryfikację JWT
        if (isPublicPath(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        // Jeśli SecurityContext już jest ustawiony (np. inny filtr go ustawił) – pomijamy
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (!StringUtils.hasText(authHeader) || !authHeader.startsWith(BEARER_PREFIX)) {
            // Brak tokenu – przepuszczamy żądanie, Spring Security oceni autoryzację
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();

        try {
            // Krok 1: Parsuj i waliduj token (podpis, exp, iss, claims)
            JwtClaims claims = jwtParser.parse(token);

            // Krok 2 (BE-249 N2): blacklista (logout/revoke) ORAZ znacznik "unieważnione od" (per user / per sid,
            // porównanie z iat tokenu) jednym MGET. Awaria Redis = wyjątek w tym try -> catch (Exception) niżej,
            // SecurityContext pusty, chroniony endpoint odpowiada 401 przez authenticationEntryPoint w SecurityConfig (fail-closed).
            if (tokenRevocationService.isBlacklistedOrRevoked(tokenBlacklistService.blacklistKey(token),
                    claims.userId(), claims.sessionId(), claims.issuedAt())) {
                // Bez SecurityContext -> authenticationEntryPoint zwróci 401 (front odświeża/wylogowuje tylko na 401).
                // DEBUG: front odpytuje API co kilka sekund, więc po unieważnieniu byłoby to dziesiątki wpisów INFO
                // Odmowę liczy UnauthorizedEntryPoint (security.unauthorized{reason=revoked}) zamiast logu DEBUG.
                UnauthorizedMetrics.markReason(request, UnauthorizedMetrics.Reason.REVOKED);
                filterChain.doFilter(request, response);
                return;
            }
            // Krok 2b (BE-249): status tenanta (lokalny cache TTL 30 s, SUPER_ADMIN bez tenanta pomijany)
            if (tenantStatusGate.isBlocked(claims.tenantId())) {
                UnauthorizedMetrics.markReason(request, UnauthorizedMetrics.Reason.TENANT_BLOCKED);
                filterChain.doFilter(request, response);
                return;
            }

            // Krok 3: Załaduj UserDetails z bazy (weryfikacja istnienia i aktywności konta)
            // SUPER_ADMIN (refaktor ról): claims.tenantId() jest null – budujemy klucz GLOBAL:email
            // zamiast tenantId:email, inaczej buildKey() rzuciłby NPE na tenantId.toString().
            String userKey = claims.tenantId() != null
                    ? UserDetailsServiceImpl.buildKey(claims.tenantId(), claims.subject())
                    : UserDetailsServiceImpl.buildGlobalKey(claims.subject());
            UserDetails userDetails = userDetailsService.loadUserByUsername(userKey);

            // Krok 4: Ustaw Authentication w SecurityContext
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(
                            userDetails,
                            null, // credentials = null (token już zwalidowany)
                            userDetails.getAuthorities()
                    );
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);

            log.trace("[JwtAuthFilter] SecurityContext ustawiony: userId={}, tenantId={}, role={}",
                    claims.userId(), claims.tenantId(), claims.role());

        } catch (JwtValidationException e) {
            // Nieprawidłowy/wygasły token – przepuszczamy bez SecurityContext
            // Nieosiągalne dla chronionej ścieżki odmowy: TenantFilter (następny w łańcuchu) sam odpowie 401 i policzy
            // przyczynę, więc tu bez markReason.
            log.trace("[JwtAuthFilter] Walidacja JWT nieudana: {}", e.getMessage());
        } catch (org.springframework.security.core.userdetails.UsernameNotFoundException e) {
            // Użytkownik z poprawnego tokenu usunięty/nieaktywny - 401 przez entry point (reason=user_not_found)
            UnauthorizedMetrics.markReason(request, UnauthorizedMetrics.Reason.USER_NOT_FOUND);
            log.trace("[JwtAuthFilter] Użytkownik z tokenu nie istnieje: {}", e.getMessage());
        } catch (Exception e) {
            // Nieoczekiwany błąd (w tym awaria Redis przy blackliście/znaczniku) – logujemy i przepuszczamy ŻĄDANIE
            // dalej BEZ SecurityContext, więc chroniony endpoint odpowie 401 przez authenticationEntryPoint (nie nadajemy uprawnień awaryjnie)
            UnauthorizedMetrics.markReason(request, UnauthorizedMetrics.Reason.AUTH_UNAVAILABLE);
            log.warn("[JwtAuthFilter] Nieoczekiwany błąd podczas przetwarzania JWT: {}", e.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    /**
     * Publiczne ścieżki – jedno źródło prawdy: {@link PublicPathsConfig#PUBLIC_PREFIXES}
     * (tak samo jak w {@link TenantFilter}). Dla tych ścieżek filtr nie próbuje autentykować (BE-263).
     */
    boolean isPublicPath(String path) {
        return PublicPathsConfig.isPublic(path);
    }
}
