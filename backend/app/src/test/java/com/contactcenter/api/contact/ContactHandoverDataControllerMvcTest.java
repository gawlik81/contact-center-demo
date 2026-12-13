package com.contactcenter.api.contact;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.contact.ContactHandoverData;
import com.contactcenter.domain.contact.ContactHandoverDataService;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ContactHandoverDataController.class)
@Import({ContactHandoverDataController.class, GlobalExceptionHandler.class, SecurityConfig.class,
        PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class, UserDetailsServiceImpl.class,
        UnauthorizedEntryPoint.class})
@DisplayName("GET /api/contacts/{id}/handover-data - MockMvc (BE-345)")
class ContactHandoverDataControllerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID CONTACT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String URL = "/api/contacts/" + CONTACT + "/handover-data";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private UnauthorizedMetrics unauthorizedMetrics;
    @MockitoBean private JwtParser jwtParser;
    @MockitoBean private TokenBlacklistService tokenBlacklistService;
    @MockitoBean private TokenRevocationService tokenRevocationService;
    @MockitoBean private TenantStatusGate tenantStatusGate;
    @MockitoBean private UserService userService;
    @MockitoBean private UserDetailsServiceImpl userDetailsService;
    @MockitoBean private ContactHandoverDataService service;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private ResultActions getAs(String role) throws Exception {
        Instant issued = Instant.now();
        when(jwtParser.parse("tok")).thenReturn(new JwtClaims(TENANT, USER, role, "u@example.com",
                issued.plusSeconds(900), issued, UUID.randomUUID()));
        when(tokenBlacklistService.blacklistKey("tok")).thenReturn("bl:tok");
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(
                new User("u@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return mockMvc.perform(get(URL).header("Authorization", "Bearer tok"));
    }

    @ParameterizedTest
    @CsvSource({"AGENT,false", "SUPERVISOR,true", "ADMIN,true"})
    @DisplayName("200: kontrakt JSON, no-store; tylko SUPERVISOR i ADMIN bez warunku przypisania")
    void contract(String role, boolean privileged) throws Exception {
        Instant at = Instant.parse("2026-12-13T10:00:00Z");
        when(service.find(CONTACT, TENANT, USER, privileged)).thenReturn(Optional.of(new ContactHandoverData(
                "powod", "opis", Map.of("nip", "1"), Map.of("numer", "7"), at, at)));

        getAs(role).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(content().json("""
                        {"contactId":"%s","reason":"powod","summary":"opis","ivrVariables":{"nip":"1"},
                         "botVariables":{"numer":"7"},"capturedAt":"2026-12-13T10:00:00Z",
                         "updatedAt":"2026-12-13T10:00:00Z"}
                        """.formatted(CONTACT), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("204 bez danych, 403 dla obcego agenta, 404 dla nieistniejacego kontaktu")
    void statuses() throws Exception {
        when(service.find(CONTACT, TENANT, USER, false)).thenReturn(Optional.empty());
        getAs("AGENT").andExpect(status().isNoContent());

        when(service.find(CONTACT, TENANT, USER, false)).thenThrow(new AccessDeniedException("no"));
        getAs("AGENT").andExpect(status().isForbidden());

        when(service.find(CONTACT, TENANT, USER, true)).thenThrow(new ResourceNotFoundException("no"));
        getAs("ADMIN").andExpect(status().isNotFound());
        verify(service).find(CONTACT, TENANT, USER, true);
    }

    @Test
    @DisplayName("bez tokenu 401, inna rola 403")
    void unauthenticated() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
        getAs("CUSTOMER").andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }
}
