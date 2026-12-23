package com.contactcenter.api.tenant;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.tenant.dto.TenantResourceLimitsDto;
import com.contactcenter.api.tenant.dto.TenantResponse;
import com.contactcenter.api.tenant.dto.UpdateTenantRequest;
import com.contactcenter.domain.tenant.Tenant.TenantStatus;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-351: {@code mobileAppEnabled} in the tenant read and in {@code PATCH /api/tenants/{id}} (SUPER_ADMIN only). */
@WebMvcTest(controllers = TenantController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("BE-351: mobileAppEnabled - odczyt tenanta i PATCH /api/tenants/{id}")
class TenantControllerMobileAppMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({TenantController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired private MockMvc mockMvc;

    @MockitoBean private TenantService tenantService;

    private static TenantResponse response(boolean mobileAppEnabled) {
        return new TenantResponse(TENANT_ID, "Acme", TenantStatus.ACTIVE, Map.of("timezone", "Europe/Warsaw"),
                new TenantResourceLimitsDto(100, 50, 20, "Europe/Warsaw"), false, mobileAppEnabled,
                Instant.now(), Instant.now());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("PATCH jako SUPER_ADMIN: mobileAppEnabled trafia do serwisu i do odpowiedzi")
    void superAdminPatchPassesFlag() throws Exception {
        when(tenantService.updateTenant(eq(TENANT_ID), any(UpdateTenantRequest.class))).thenReturn(response(true));

        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mobileAppEnabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobileAppEnabled").value(true));

        ArgumentCaptor<UpdateTenantRequest> request = ArgumentCaptor.forClass(UpdateTenantRequest.class);
        verify(tenantService).updateTenant(eq(TENANT_ID), request.capture());
        assertThat(request.getValue().mobileAppEnabled()).isTrue();
        assertThat(request.getValue().aiAgentsEnabled()).isNull();
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("PATCH bez pola = null (bez zmiany)")
    void omittedFieldIsNull() throws Exception {
        when(tenantService.updateTenant(eq(TENANT_ID), any(UpdateTenantRequest.class))).thenReturn(response(false));

        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Renamed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobileAppEnabled").value(false));

        ArgumentCaptor<UpdateTenantRequest> request = ArgumentCaptor.forClass(UpdateTenantRequest.class);
        verify(tenantService).updateTenant(eq(TENANT_ID), request.capture());
        assertThat(request.getValue().mobileAppEnabled()).isNull();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("PATCH jako ADMIN / SUPERVISOR tenanta: 403, serwis niewywolany")
    void tenantRolesGet403() throws Exception {
        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mobileAppEnabled\":true}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("PATCH jako SUPERVISOR: 403")
    void supervisorGet403() throws Exception {
        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mobileAppEnabled\":true}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(tenantService);
    }
}
