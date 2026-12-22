package com.contactcenter.security;

import com.contactcenter.api.public_.MobileConfigController;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.config.MobileAppProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-371: {@code GET /api/public/mobile/config} through the REAL security chain (SecurityConfig + JwtAuthFilter +
 * TenantFilter), same harness as {@link PublicPathsSecurityConsistencyMvcTest}: answers without JWT and without a
 * tenant, values come from {@code mobile.app.*}. The endpoint sits under the existing {@code /api/public/} prefix, so
 * both public-path lists already cover it (the consistency test keeps guarding that).
 */
@WebMvcTest(controllers = MobileConfigController.class)
@Import({MobileConfigController.class, com.contactcenter.infrastructure.config.MobileAppProperties.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class,
        UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class})
@TestPropertySource(properties = {
        "mobile.app.android.min-version=1.9.4",
        "mobile.app.android.recommended-version=1.2.3-beta"
})
@DisplayName("BE-371: GET /api/public/mobile/config - publiczne, wartosci z konfiguracji")
class MobileConfigSecurityMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    @Autowired private MockMvc mockMvc;

    @MockitoBean private UnauthorizedMetrics unauthorizedMetrics;
    @MockitoBean private JwtParser jwtParser;
    @MockitoBean private TokenBlacklistService tokenBlacklistService;
    @MockitoBean private TokenRevocationService tokenRevocationService;
    @MockitoBean private TenantStatusGate tenantStatusGate;
    @MockitoBean private UserService userService;
    @MockitoBean private com.contactcenter.infrastructure.persistence.TenantGuc tenantGuc;

    @Test
    @DisplayName("bez JWT i bez tenanta -> 200 z wartosciami z konfiguracji; niepoprawna wartosc (1.2.3-beta) -> 0.0.0; brak klucza ios")
    void anonymousGetsConfiguredValues() throws Exception {
        mockMvc.perform(get("/api/public/mobile/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ios").doesNotExist())
                .andExpect(jsonPath("$.android.minVersion").value("1.9.4"))
                .andExpect(jsonPath("$.android.recommendedVersion").value(MobileAppProperties.NO_RESTRICTION))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("max-age=60")));
    }

    @Test
    @DisplayName("tylko GET: POST -> 405 (nie 401/403)")
    void postNotAllowed() throws Exception {
        mockMvc.perform(post("/api/public/mobile/config")).andExpect(status().isMethodNotAllowed());
    }
}
