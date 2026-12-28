package com.contactcenter.security;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.tenant.TenantController;
import com.contactcenter.api.tenant.dto.TenantResourceLimitsDto;
import com.contactcenter.api.tenant.dto.TenantResponse;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.tenant.Tenant.TenantStatus;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.JwtParser.JwtClaims;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-358: {@code PATCH /api/tenants/{id}/mobile-presence-max-silence} through the REAL {@link SecurityConfig} and filters
 * (the URL matcher, its order against {@code /api/tenants/**}, JWT parsing, method security on the controller): SUPER_ADMIN
 * and ADMIN pass, SUPERVISOR and AGENT get 403, no token gets 401. Ownership of the tenant is the service's job
 * (see {@code TenantServiceTest}); here the service is a mock. No database, Redis or RabbitMQ.
 */
@SpringBootTest(classes = TenantPresenceMaxSilenceSecurityMvcTest.MinimalBootConfig.class, properties = {
        "management.health.defaults.enabled=false",
        "management.health.db.enabled=false",
        "management.health.redis.enabled=false",
        "management.health.rabbit.enabled=false",
        "management.endpoint.health.validate-group-membership=false"
})
@AutoConfigureMockMvc
@DisplayName("BE-358: PATCH /api/tenants/{id}/mobile-presence-max-silence przez prawdziwy lancuch filtrow")
class TenantPresenceMaxSilenceSecurityMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"})
    @Import({SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class,
            UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class, UnauthorizedMetrics.class,
            SimpleMeterRegistry.class, TenantController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String URL = "/api/tenants/{id}/mobile-presence-max-silence";
    private static final String BODY = "{\"mobilePresenceMaxSilenceMinutes\":90}";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private JwtParser jwtParser;
    @MockitoBean private TokenBlacklistService tokenBlacklistService;
    @MockitoBean private TokenRevocationService tokenRevocationService;
    @MockitoBean private TenantStatusGate tenantStatusGate;
    @MockitoBean private UserService userService;
    @MockitoBean private UserDetailsServiceImpl userDetailsService;
    @MockitoBean private TenantService tenantService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String bearer(String role) {
        UUID tenant = "SUPER_ADMIN".equals(role) ? null : TENANT_ID;
        when(jwtParser.parse("tok")).thenReturn(new JwtClaims(tenant, UUID.randomUUID(), role, "u@example.com",
                Instant.now().plusSeconds(900), Instant.now(), UUID.randomUUID()));
        when(tokenBlacklistService.blacklistKey("tok")).thenReturn("bl:tok");
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(
                new User("u@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return "Bearer tok";
    }

    private static TenantResponse response() {
        return new TenantResponse(TENANT_ID, "Acme", TenantStatus.ACTIVE, Map.of(),
                new TenantResourceLimitsDto(100, 50, 20, "Europe/Warsaw"), false, true, 30, 90, 30,
                Instant.now(), Instant.now());
    }

    private ResultActions patchSilence(String authorization) throws Exception {
        var request = patch(URL, TENANT_ID).contentType(MediaType.APPLICATION_JSON).content(BODY);
        return mockMvc.perform(authorization == null ? request : request.header("Authorization", authorization));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "SUPER_ADMIN"})
    @DisplayName("ADMIN (wlasny tenant) i SUPER_ADMIN: 200 i wartosc trafia do serwisu")
    void adminAndSuperAdminPass(String role) throws Exception {
        when(tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 90)).thenReturn(response());

        patchSilence(bearer(role)).andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePresenceMaxSilenceMinutes").value(90));

        verify(tenantService).updateMobilePresenceMaxSilence(TENANT_ID, 90);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUPERVISOR", "AGENT"})
    @DisplayName("SUPERVISOR i AGENT: 403, serwis niewywolany")
    void otherRolesAreForbidden(String role) throws Exception {
        patchSilence(bearer(role)).andExpect(status().isForbidden());

        verifyNoInteractions(tenantService);
    }

    @Test
    @DisplayName("brak tokenu: 401, serwis niewywolany")
    void anonymousIsUnauthorized() throws Exception {
        patchSilence(null).andExpect(status().isUnauthorized());

        verifyNoInteractions(tenantService);
    }

    @Test
    @DisplayName("ADMIN cudzego tenanta: serwis odmawia (CrossTenantAccessException) -> 403")
    void adminOfAnotherTenantIsForbidden() throws Exception {
        when(tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 90))
                .thenThrow(new CrossTenantAccessException(TENANT_ID, UUID.randomUUID()));

        patchSilence(bearer("ADMIN")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("ADMIN nadal nie zmieni flagi aplikacji mobilnej: PATCH /api/tenants/{id} to tylko SUPER_ADMIN (403 z lancucha)")
    void adminStillCannotUseTheGeneralTenantPatch() throws Exception {
        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mobileAppEnabled\":true}").header("Authorization", bearer("ADMIN")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tenantService);
    }
}
