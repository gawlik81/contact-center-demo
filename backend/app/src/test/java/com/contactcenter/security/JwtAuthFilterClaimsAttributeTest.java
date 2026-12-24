package com.contactcenter.security;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.security.JwtParser.JwtClaims;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
 * BE-352: contract between {@link JwtAuthFilter} and {@link AccessTokenSessionResolver}. The request attribute with
 * verified claims exists only for a request the filter authenticated, and a client cannot supply it.
 */
@DisplayName("JwtAuthFilter (BE-352): atrybut zweryfikowanych claims")
class JwtAuthFilterClaimsAttributeTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID SID = UUID.randomUUID();
    private static final String ATTR = AccessTokenSessionResolver.VERIFIED_CLAIMS_ATTRIBUTE;
    private static final String PATH = "/api/telephony/voice-token/mobile";

    private final JwtTestTokens tokens = new JwtTestTokens();
    private final AccessTokenSessionResolver resolver = new AccessTokenSessionResolver();
    private TokenRevocationService revocation;
    private TenantStatusGate gate;
    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        revocation = mock(TokenRevocationService.class);
        gate = mock(TenantStatusGate.class);
        UserDetailsServiceImpl userDetailsService = mock(UserDetailsServiceImpl.class);
        UserDetails details = mock(UserDetails.class);
        when(details.getAuthorities()).thenReturn(List.of());
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(details);
        filter = new JwtAuthFilter(tokens.parser(), mock(TokenBlacklistService.class), userDetailsService,
                revocation, gate, JsonMapper.builder().build(),
                new UnauthorizedMetrics(new SimpleMeterRegistry()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletRequest run(String authorization) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        return request;
    }

    private String validToken() {
        return "Bearer " + tokens.accessToken(TENANT, USER, SID);
    }

    @Test
    @DisplayName("poprawny token: Authentication i atrybut z claims (sid dostępny dla resolvera)")
    void validTokenSetsAttribute() throws Exception {
        MockHttpServletRequest request = run(validToken());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(request.getAttribute(ATTR)).isInstanceOf(JwtClaims.class);
        assertThat(resolver.sessionIdOf(request)).isEqualTo(SID);
    }

    @Test
    @DisplayName("token unieważniony (blacklista / znacznik): bez atrybutu i bez Authentication")
    void revokedTokenLeavesNoAttribute() throws Exception {
        when(revocation.isBlacklistedOrRevoked(any(), any(), any(), any())).thenReturn(true);

        MockHttpServletRequest request = run(validToken());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(ATTR)).isNull();
        assertThat(resolver.sessionIdOf(request)).isNull();
    }

    @Test
    @DisplayName("tenant zablokowany: bez atrybutu i bez Authentication")
    void blockedTenantLeavesNoAttribute() throws Exception {
        when(gate.isBlocked(TENANT)).thenReturn(true);

        MockHttpServletRequest request = run(validToken());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(ATTR)).isNull();
    }

    @Test
    @DisplayName("token niedokończonego logowania (pending/MFA) na niedozwolonej ścieżce: bez atrybutu")
    void pendingTokenLeavesNoAttribute() throws Exception {
        UUID sid = UUID.randomUUID();
        JwtParser parser = mock(JwtParser.class);
        Instant iat = Instant.now();
        when(parser.parse("tok")).thenReturn(new JwtClaims(TENANT, USER, "AGENT", "a@t.com",
                iat.plusSeconds(900), iat, sid, PendingAuth.MFA));
        UserDetailsServiceImpl users = mock(UserDetailsServiceImpl.class);
        UserDetails details = mock(UserDetails.class);
        when(details.getAuthorities()).thenReturn(List.of());
        when(users.loadUserByUsername(anyString())).thenReturn(details);
        JwtAuthFilter pendingFilter = new JwtAuthFilter(parser, mock(TokenBlacklistService.class), users, revocation,
                gate, JsonMapper.builder().build(), new UnauthorizedMetrics(new SimpleMeterRegistry()));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH);
        request.addHeader("Authorization", "Bearer tok");
        pendingFilter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(ATTR)).isNull();
    }

    @Test
    @DisplayName("token nieprawidłowy (śmieci, obcy klucz) lub brak nagłówka: bez atrybutu")
    void invalidTokenLeavesNoAttribute() throws Exception {
        for (String header : new String[]{"Bearer garbage", "Bearer " + tokens.foreignToken(TENANT, USER, SID),
                "Basic abc", null}) {
            SecurityContextHolder.clearContext();
            MockHttpServletRequest request = run(header);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).as("header=%s", header).isNull();
            assertThat(request.getAttribute(ATTR)).as("header=%s", header).isNull();
        }
    }

    @Test
    @DisplayName("atrybut ustawiony przed filtrem nie jest zaufany: filtr go nadpisuje claims z tokenu")
    void preExistingAttributeIsOverwritten() throws Exception {
        UUID forgedSid = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH);
        request.addHeader("Authorization", validToken());
        request.setAttribute(ATTR, new JwtClaims(TENANT, USER, "AGENT", "x@y", Instant.now().plusSeconds(60),
                Instant.now(), forgedSid));

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(resolver.sessionIdOf(request)).isEqualTo(SID).isNotEqualTo(forgedSid);
    }
}
