package com.contactcenter.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** BE-352: the one place that reads {@code sid}, with REAL signed access tokens (no mocked parser). */
@DisplayName("AccessTokenSessionResolver (BE-352)")
class AccessTokenSessionResolverTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID SID = UUID.randomUUID();

    private final JwtTestTokens tokens = new JwtTestTokens();
    private final AccessTokenSessionResolver resolver = new AccessTokenSessionResolver();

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

    private MockHttpServletRequest verified(String token) {
        MockHttpServletRequest request = withAuthorization("Bearer " + token);
        request.setAttribute(AccessTokenSessionResolver.VERIFIED_CLAIMS_ATTRIBUTE, tokens.parser().parse(token));
        return request;
    }

    @Test
    @DisplayName("zweryfikowane claims z filtra (prawdziwy token): sid odczytany")
    void verifiedTokenWithSid() {
        assertThat(resolver.sessionIdOf(verified(tokens.accessToken(TENANT, USER, SID)))).isEqualTo(SID);
    }

    @Test
    @DisplayName("zweryfikowane claims bez sid: null (kontroler odpowie 422)")
    void verifiedTokenWithoutSid() {
        assertThat(resolver.sessionIdOf(verified(tokens.accessToken(TENANT, USER, null)))).isNull();
    }

    @Test
    @DisplayName("brak atrybutu: null (fail closed) nawet dla poprawnego tokenu w nagłówku, śmieci i obcego klucza")
    void withoutAttributeNothingIsTrusted() {
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer " + tokens.accessToken(TENANT, USER, SID))))
                .isNull();
        assertThat(resolver.sessionIdOf(withAuthorization(null))).isNull();
        assertThat(resolver.sessionIdOf(withAuthorization("Basic abc"))).isNull();
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer not.a.jwt"))).isNull();
        assertThat(resolver.sessionIdOf(withAuthorization("Bearer " + tokens.foreignToken(TENANT, USER, SID))))
                .isNull();
    }

    @Test
    @DisplayName("atrybut zweryfikowanych claims z filtra ma pierwszeństwo (bez drugiej weryfikacji)")
    void verifiedAttributeWins() {
        MockHttpServletRequest request = withAuthorization("Bearer " + tokens.accessToken(TENANT, USER,
                UUID.randomUUID()));
        request.setAttribute(AccessTokenSessionResolver.VERIFIED_CLAIMS_ATTRIBUTE, new JwtParser.JwtClaims(TENANT,
                USER, "AGENT", "a@b", java.time.Instant.now().plusSeconds(60), java.time.Instant.now(), SID));
        assertThat(resolver.sessionIdOf(request)).isEqualTo(SID);
    }
}
