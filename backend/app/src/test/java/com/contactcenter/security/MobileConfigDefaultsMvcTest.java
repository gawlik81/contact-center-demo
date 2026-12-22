package com.contactcenter.security;

import com.contactcenter.api.public_.MobileConfigController;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-371: with no {@code mobile.app.*} configuration the endpoint answers with the safe default (no restriction). */
@WebMvcTest(controllers = MobileConfigController.class)
@Import({MobileConfigController.class, com.contactcenter.infrastructure.config.MobileAppProperties.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class,
        UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class})
@DisplayName("BE-371: GET /api/public/mobile/config - bezpieczne wartosci domyslne")
class MobileConfigDefaultsMvcTest {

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
    @DisplayName("brak konfiguracji -> 0.0.0 dla android (nikt nie jest zmuszany do aktualizacji)")
    void defaultsMeanNoRestriction() throws Exception {
        mockMvc.perform(get("/api/public/mobile/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ios").doesNotExist())
                .andExpect(jsonPath("$.android.minVersion").value("0.0.0"))
                .andExpect(jsonPath("$.android.recommendedVersion").value("0.0.0"));
    }
}
