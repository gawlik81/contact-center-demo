package com.contactcenter.api.admin;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.user.AdminUserController;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.AdminUserService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import com.contactcenter.security.JwtAuthFilter;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.JwtParser.JwtClaims;
import com.contactcenter.security.PasswordEncoderConfig;
import com.contactcenter.security.SecurityConfig;
import com.contactcenter.security.TenantContext;
import com.contactcenter.security.TenantFilter;
import com.contactcenter.security.TokenBlacklistService;
import com.contactcenter.security.TokenRevocationService;
import com.contactcenter.security.UnauthorizedEntryPoint;
import com.contactcenter.security.UnauthorizedMetrics;
import com.contactcenter.security.UserDetailsServiceImpl;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/admin/users/skills: SUPER_ADMIN (no tenant) reads the skills of an explicitly given tenant.
 * REAL chain: SecurityConfig + JwtAuthFilter + TenantFilter; the service is a mock.
 */
@WebMvcTest(controllers = AdminUserController.class)
@Import({AdminUserController.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class,
        TenantFilter.class, UserDetailsServiceImpl.class, GlobalExceptionHandler.class,
        UnauthorizedEntryPoint.class, UnauthorizedMetrics.class, WebMvcConfig.class})
@DisplayName("GET /api/admin/users/skills - role i walidacja tenantId")
class AdminUserSkillsMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    @TestConfiguration
    static class MetersConfig {
        @Bean
        SimpleMeterRegistry testMeterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    private static final String URL = "/api/admin/users/skills";
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID SID = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final Instant IAT = Instant.parse("2026-11-26T10:00:00Z");

    @Autowired private MockMvc mockMvc;

    @MockitoBean private JwtParser jwtParser;
    @MockitoBean private TokenBlacklistService tokenBlacklistService;
    @MockitoBean private TokenRevocationService tokenRevocationService;
    @MockitoBean private TenantStatusGate tenantStatusGate;
    @MockitoBean private UserService userService;
    @MockitoBean private UserDetailsServiceImpl userDetailsService;
    @MockitoBean private AdminUserService adminUserService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String bearer(String role, UUID tenantId) {
        when(jwtParser.parse("tok")).thenReturn(new JwtClaims(tenantId, USER, role, "u@example.com",
                IAT.plusSeconds(900), IAT, SID));
        when(tokenBlacklistService.blacklistKey("tok")).thenReturn("bl:tok");
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(
                new User("u@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return "Bearer tok";
    }

    @Test
    @DisplayName("SUPER_ADMIN bez tenanta w tokenie -> 200 i tablica skills wskazanego tenanta")
    void superAdminGetsSkills() throws Exception {
        when(adminUserService.listSkills(TENANT)).thenReturn(List.of("billing", "sales"));

        mockMvc.perform(get(URL).param("tenantId", TENANT.toString())
                        .header("Authorization", bearer("SUPER_ADMIN", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0]").value("billing"))
                .andExpect(jsonPath("$[1]").value("sales"));

        verify(adminUserService).listSkills(TENANT);
    }

    @Test
    @DisplayName("ADMIN tenanta -> 403, serwis niewywołany")
    void tenantAdminIs403() throws Exception {
        mockMvc.perform(get(URL).param("tenantId", TENANT.toString())
                        .header("Authorization", bearer("ADMIN", TENANT)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(adminUserService);
    }

    @Test
    @DisplayName("brak tenantId -> 400 missing-parameter")
    void missingTenantIdIs400() throws Exception {
        mockMvc.perform(get(URL).header("Authorization", bearer("SUPER_ADMIN", null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/missing-parameter"));

        verifyNoInteractions(adminUserService);
    }
}
