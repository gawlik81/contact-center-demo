package com.contactcenter.security;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.security.JwtParser.JwtClaims;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-347: the central HTTP gate for tokens of an unfinished login. Allow-list per pending step (POST, exact path),
 * 403 {@code application/problem+json} with {@code code} otherwise, no SecurityContext, revoked token still 401.
 */
@DisplayName("JwtAuthFilter (BE-347): token niedokończonego logowania (claim pending)")
class JwtAuthFilterPendingTokenTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final Instant IAT = Instant.parse("2026-12-16T10:00:00Z");

    private JwtParser jwtParser;
    private TokenRevocationService revocation;
    private UserDetailsServiceImpl userDetailsService;
    private SimpleMeterRegistry meters;
    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        jwtParser = mock(JwtParser.class);
        revocation = mock(TokenRevocationService.class);
        userDetailsService = mock(UserDetailsServiceImpl.class);
        meters = new SimpleMeterRegistry();
        TokenBlacklistService blacklist = mock(TokenBlacklistService.class);
        filter = new JwtAuthFilter(jwtParser, blacklist, userDetailsService, revocation, mock(TenantStatusGate.class),
                problemMapper(), new UnauthorizedMetrics(meters));
        UserDetails details = mock(UserDetails.class);
        when(details.getAuthorities()).thenReturn(List.of());
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(details);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** Mapper as in the application: ProblemDetail properties are flattened by Spring's mixin. */
    private static JsonMapper problemMapper() {
        return JsonMapper.builder()
                .addMixIn(org.springframework.http.ProblemDetail.class,
                        org.springframework.http.converter.json.ProblemDetailJacksonMixin.class)
                .build();
    }

    private void token(PendingAuth pending) {
        when(jwtParser.parse("tok")).thenReturn(new JwtClaims(TENANT, USER, "AGENT", "a@t.com",
                IAT.plusSeconds(900), IAT, UUID.randomUUID(), pending));
    }

    private MockHttpServletResponse run(String method, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.addHeader("Authorization", "Bearer tok");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        lastChainReached = chain.getRequest() != null;
        return response;
    }

    private boolean lastChainReached;

    @ParameterizedTest(name = "{0} pending: {1} {2} -> przepuszczone")
    @CsvSource({
            "MFA, POST, /api/auth/mfa/verify",
            "MFA, POST, /api/auth/logout",
            "PASSWORD_CHANGE, POST, /api/auth/change-password",
            "PASSWORD_CHANGE, POST, /api/auth/logout"})
    void allowedEndpointsPassWithAuthentication(PendingAuth pending, String method, String path) throws Exception {
        token(pending);

        run(method, path);

        assertThat(lastChainReached).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @ParameterizedTest(name = "{0} pending: {1} {2} -> 403 {3}")
    @CsvSource({
            "MFA, GET, /api/agent/me/active-contacts, MFA_REQUIRED",
            "MFA, GET, /api/auth/mfa/verify, MFA_REQUIRED",
            "MFA, GET, /api/auth/mfa/setup, MFA_REQUIRED",
            "MFA, POST, /api/auth/change-password, MFA_REQUIRED",
            "MFA, POST, /api/auth/logout-all, MFA_REQUIRED",
            "MFA, POST, /api/auth/mfa/verify/, MFA_REQUIRED",
            "PASSWORD_CHANGE, GET, /api/agent/me/active-contacts, PASSWORD_CHANGE_REQUIRED",
            "PASSWORD_CHANGE, POST, /api/auth/mfa/verify, PASSWORD_CHANGE_REQUIRED",
            "PASSWORD_CHANGE, GET, /api/auth/mfa/setup, PASSWORD_CHANGE_REQUIRED"})
    void everythingElseIsRefusedWith403AndCode(PendingAuth pending, String method, String path, String code)
            throws Exception {
        token(pending);

        MockHttpServletResponse response = run(method, path);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(problemMapper().readTree(response.getContentAsString()).path("code").asText()).isEqualTo(code);
        assertThat(lastChainReached).as("żądanie nie idzie dalej").isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(meters.get(UnauthorizedMetrics.PENDING_DENIED_METER).tag("code", code).counter().count())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("token pełny (bez pending) otwiera wszystko jak dotąd")
    void fullTokenIsUnaffected() throws Exception {
        token(null);

        run("GET", "/api/agent/me/active-contacts");

        assertThat(lastChainReached).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }

    @Test
    @DisplayName("unieważniony token pending: nie 403, tylko brak uwierzytelnienia (-> 401 przez entry point)")
    void revokedPendingTokenIsNotAnsweredWith403() throws Exception {
        token(PendingAuth.MFA);
        when(revocation.isBlacklistedOrRevoked(any(), any(), any(), any())).thenReturn(true);

        MockHttpServletResponse response = run("GET", "/api/agent/me/active-contacts");

        assertThat(response.getStatus()).isNotEqualTo(403);
        assertThat(lastChainReached).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
