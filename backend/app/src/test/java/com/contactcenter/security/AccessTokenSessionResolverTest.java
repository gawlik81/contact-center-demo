package com.contactcenter.security;

import com.contactcenter.domain.tenant.TenantStatusGate;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** BE-352: the one place that reads {@code sid}, with REAL signed access tokens (no mocked parser). */
@DisplayName("AccessTokenSessionResolver (BE-352)")
class AccessTokenSessionResolverTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID SID = UUID.randomUUID();

    private final JwtTestTokens tokens = new JwtTestTokens();
    private final AccessTokenSessionResolver resolver = new AccessTokenSessionResolver(tokens.parser());

    @BeforeEach
    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest withAuthorization(String value) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/telephony/voice-token/mobile");
        if (value != null) {
            request.addHeader("Authorization", value);
        }
        return request;
    }

    @Test
    @DisplayName("prawdziwy token z sid: sid odczytany (ścieżka bez atrybutu filtra)")
    void realTokenWithSid() {
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer " + tokens.accessToken(TENANT, USER, SID))))
                .isEqualTo(SID);
    }

    @Test
    @DisplayName("prawdziwy token bez sid: null (kontroler odpowie 422)")
    void realTokenWithoutSid() {
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer " + tokens.accessToken(TENANT, USER, null))))
                .isNull();
    }

    @Test
    @DisplayName("brak nagłówka, inny schemat, śmieci, token podpisany obcym kluczem: null, bez wyjątku")
    void missingOrGarbage() {
        assertThat(resolver.sessionIdOf(withAuthorization(null))).isNull();
        assertThat(resolver.sessionIdOf(withAuthorization("Basic abc"))).isNull();
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer "))).isNull();
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer not.a.jwt"))).isNull();
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer " + tokens.foreignToken(TENANT, USER, SID))))
                .as("obcy klucz nie weryfikuje się, sid nie może być zaufany").isNull();
    }

    @Test
    @DisplayName("atrybut zweryfikowanych claims z filtra ma pierwszeństwo (bez drugiej weryfikacji)")
    void verifiedAttributeWins() {
        MockHttpServletRequest request = withAuthorization("Bearer garbage");
        request.setAttribute(AccessTokenSessionResolver.VERIFIED_CLAIMS_ATTRIBUTE, new JwtParser.JwtClaims(TENANT,
                USER, "AGENT", "a@b", java.time.Instant.now().plusSeconds(60), java.time.Instant.now(), SID));
        assertThat(resolver.sessionIdOf(request)).isEqualTo(SID);
    }

    @Test
    @DisplayName("JwtAuthFilter: poprawny token zostawia claims w atrybucie (sid dostępny), śmieci i brak nagłówka: "
            + "bez uwierzytelnienia i bez atrybutu (401 daje entry point)")
    void filterPublishesVerifiedClaimsOnlyForValidToken() throws Exception {
        UserDetailsServiceImpl userDetailsService = mock(UserDetailsServiceImpl.class);
        UserDetails details = mock(UserDetails.class);
        when(details.getAuthorities()).thenReturn(List.of());
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(details);
        JwtAuthFilter filter = new JwtAuthFilter(tokens.parser(), mock(TokenBlacklistService.class),
                userDetailsService, mock(TokenRevocationService.class), mock(TenantStatusGate.class),
                JsonMapper.builder().build(), new UnauthorizedMetrics(new SimpleMeterRegistry()));

        MockHttpServletRequest valid = withAuthorization("Bearer " + tokens.accessToken(TENANT, USER, SID));
        filter.doFilter(valid, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(resolver.sessionIdOf(valid)).isEqualTo(SID);
        assertThat(valid.getAttribute(AccessTokenSessionResolver.VERIFIED_CLAIMS_ATTRIBUTE)).isNotNull();

        for (String header : new String[]{"Bearer garbage", null}) {
            SecurityContextHolder.clearContext();
            MockHttpServletRequest bad = withAuthorization(header);
            filter.doFilter(bad, new MockHttpServletResponse(), new MockFilterChain());
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            assertThat(bad.getAttribute(AccessTokenSessionResolver.VERIFIED_CLAIMS_ATTRIBUTE)).isNull();
            assertThat(resolver.sessionIdOf(bad)).isNull();
        }
    }
}
