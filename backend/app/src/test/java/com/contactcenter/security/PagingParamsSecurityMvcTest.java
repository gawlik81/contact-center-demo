package com.contactcenter.security;

import com.contactcenter.api.contact.ContactController;
import com.contactcenter.domain.campaign.ScheduledCallbackService;
import com.contactcenter.domain.contact.AiSummaryService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import com.contactcenter.security.JwtParser.JwtClaims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-295: the paging guard (an interceptor) runs AFTER the security filters, so an anonymous
 * {@code GET /api/contacts?page=-1} must be 401 (never 400 - no information leak before authentication) while an
 * authenticated one is 400 (and also for page*size overflow). REAL chain: SecurityConfig + JwtAuthFilter + TenantFilter.
 */
@WebMvcTest(controllers = ContactController.class)
@Import({ContactController.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class,
        TenantFilter.class, UserDetailsServiceImpl.class, com.contactcenter.api.GlobalExceptionHandler.class,
        UnauthorizedEntryPoint.class, UnauthorizedMetrics.class, WebMvcConfig.class})
@DisplayName("Walidacja page/size po uwierzytelnieniu: bez tokenu 401, z tokenem 400 (BE-295)")
class PagingParamsSecurityMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    @org.springframework.boot.test.context.TestConfiguration
    static class MetersConfig {
        @org.springframework.context.annotation.Bean
        io.micrometer.core.instrument.simple.SimpleMeterRegistry testMeterRegistry() {
            return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        }
    }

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
    @MockitoBean private ContactService contactService;
    @MockitoBean private ScheduledCallbackService scheduledCallbackService;
    @MockitoBean private AiSummaryService aiSummaryService;
    @MockitoBean private CustomDispositionService customDispositionService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String adminBearer() {
        when(jwtParser.parse("tok")).thenReturn(new JwtClaims(TENANT, USER, "ADMIN", "u@example.com",
                IAT.plusSeconds(900), IAT, SID));
        when(tokenBlacklistService.blacklistKey("tok")).thenReturn("bl:tok");
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(
                new User("u@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        return "Bearer tok";
    }

    @Test
    @DisplayName("page=-1 bez tokenu -> 401, nie 400; serwis nietkniety")
    void anonymousNegativePageIs401() throws Exception {
        mockMvc.perform(get("/api/contacts").param("page", "-1"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(contactService);
    }

    @Test
    @DisplayName("page=-1 z waznym tokenem ADMIN -> 400 validation-failed")
    void authenticatedNegativePageIs400() throws Exception {
        mockMvc.perform(get("/api/contacts").param("page", "-1").header("Authorization", adminBearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/validation-failed"))
                .andExpect(jsonPath("$.errors.page").exists());
        verifyNoInteractions(contactService);
    }

    @Test
    @DisplayName("page=2147483647 z waznym tokenem -> 400 (przepelnienie page*size), nie 409")
    void authenticatedOverflowingPageIs400() throws Exception {
        mockMvc.perform(get("/api/contacts").param("page", "2147483647").header("Authorization", adminBearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.page").exists());
        mockMvc.perform(get("/api/contacts").param("page", "1073741824").param("size", "2")
                        .header("Authorization", adminBearer()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(contactService);
    }
}
