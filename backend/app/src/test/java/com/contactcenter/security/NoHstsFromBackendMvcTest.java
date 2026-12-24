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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-354 (review N5): HSTS belongs to nginx. The backend honours X-Forwarded-Proto from the trusted proxy, so its
 * requests look secure; Spring Security's default would then pin the host for a year.
 */
@WebMvcTest(controllers = MobileConfigController.class)
@Import({MobileConfigController.class, com.contactcenter.infrastructure.config.MobileAppProperties.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class,
        UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class})
@DisplayName("BE-354 N5: backend nie wysyła Strict-Transport-Security (HSTS ustawia nginx)")
class NoHstsFromBackendMvcTest {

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
    @DisplayName("żądanie https z X-Forwarded-Proto: https nie dostaje nagłówka HSTS")
    void noHstsEvenForASecureRequest() throws Exception {
        mockMvc.perform(get("/api/public/mobile/config").secure(true).header("X-Forwarded-Proto", "https"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Strict-Transport-Security"));
    }
}
