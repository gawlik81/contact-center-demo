package com.contactcenter.api.tenant;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.tenant.dto.CreateTenantRequest;
import com.contactcenter.api.tenant.dto.TenantResourceLimitsDto;
import com.contactcenter.api.tenant.dto.TenantResponse;
import com.contactcenter.api.tenant.dto.TenantTwilioConfigRequest;
import com.contactcenter.api.tenant.dto.UpdateTenantRequest;
import com.contactcenter.domain.tenant.Tenant.TenantStatus;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.security.access.AccessDeniedException;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-320: who may change the platform permission "AI agents" ({@code tenant.ai_agents_enabled}). Only SUPER_ADMIN, only
 * through {@code PATCH /api/tenants/{id}} (or an explicit field on {@code POST /api/tenants}); ADMIN/SUPERVISOR of the
 * tenant get 403 there and cannot set it through {@code PATCH /api/tenants/{id}/config} (the field is ignored). The
 * flag is visible, read-only, in the tenant's own {@code GET /api/tenants/{id}/config}.
 *
 * <p>Method security is real ({@code @EnableMethodSecurity}); the service is a mock, so the request body mapping and the
 * role gate are what is being verified.
 */
@WebMvcTest(controllers = TenantController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("BE-320: uprawnienie 'agenci AI' - role i kontrakt REST")
class TenantControllerAiAgentsMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({TenantController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired private MockMvc mockMvc;

    @MockitoBean private TenantService tenantService;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT_ID);
        TenantContext.setUserId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static TenantResponse response(boolean aiAgentsEnabled) {
        return new TenantResponse(TENANT_ID, "Acme", TenantStatus.ACTIVE, Map.of("timezone", "Europe/Warsaw"),
                new TenantResourceLimitsDto(100, 50, 20, "Europe/Warsaw"), aiAgentsEnabled, false, 30, 480, 30, Instant.now(), Instant.now());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("PATCH /api/tenants/{id} jako SUPER_ADMIN: aiAgentsEnabled trafia do serwisu i do odpowiedzi")
    void superAdminPatchPassesFlag() throws Exception {
        when(tenantService.updateTenant(eq(TENANT_ID), any(UpdateTenantRequest.class))).thenReturn(response(true));

        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"aiAgentsEnabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiAgentsEnabled").value(true));

        ArgumentCaptor<UpdateTenantRequest> request = ArgumentCaptor.forClass(UpdateTenantRequest.class);
        verify(tenantService).updateTenant(eq(TENANT_ID), request.capture());
        assertThat(request.getValue().aiAgentsEnabled()).isTrue();
        assertThat(request.getValue().name()).isNull();
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("PATCH bez pola aiAgentsEnabled = null (bez zmiany)")
    void omittedFieldIsNull() throws Exception {
        when(tenantService.updateTenant(eq(TENANT_ID), any(UpdateTenantRequest.class))).thenReturn(response(false));

        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Renamed\"}"))
                .andExpect(status().isOk());

        ArgumentCaptor<UpdateTenantRequest> request = ArgumentCaptor.forClass(UpdateTenantRequest.class);
        verify(tenantService).updateTenant(eq(TENANT_ID), request.capture());
        assertThat(request.getValue().aiAgentsEnabled()).isNull();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("PATCH /api/tenants/{id} jako ADMIN tenanta: 403, serwis niewywołany")
    void tenantAdminPatchIs403() throws Exception {
        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"aiAgentsEnabled\":true}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("PATCH /api/tenants/{id} jako SUPERVISOR: 403")
    void supervisorPatchIs403() throws Exception {
        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"aiAgentsEnabled\":true}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("POST /api/tenants jako ADMIN (nawet z aiAgentsEnabled=true): 403")
    void tenantAdminCreateIs403() throws Exception {
        mockMvc.perform(post("/api/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Evil Corp\",\"aiAgentsEnabled\":true}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("POST /api/tenants bez pola: aiAgentsEnabled=null w żądaniu (serwis traktuje jako false)")
    void createWithoutFieldIsNull() throws Exception {
        when(tenantService.createTenant(any(CreateTenantRequest.class))).thenReturn(response(false));

        mockMvc.perform(post("/api/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Plain Corp\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.aiAgentsEnabled").value(false));

        ArgumentCaptor<CreateTenantRequest> request = ArgumentCaptor.forClass(CreateTenantRequest.class);
        verify(tenantService).createTenant(request.capture());
        assertThat(request.getValue().aiAgentsEnabled()).isNull();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("PATCH /{id}/config jako ADMIN z polem aiAgentsEnabled: pole IGNOROWANE (200), serwis dostaje tylko pola Twilio")
    void configPatchIgnoresAiAgentsField() throws Exception {
        when(tenantService.updateTwilioConfig(eq(TENANT_ID), any(TenantTwilioConfigRequest.class)))
                .thenReturn(response(false));

        mockMvc.perform(patch("/api/tenants/{id}/config", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"twilioPhoneNumber\":\"+48111000111\",\"aiAgentsEnabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiAgentsEnabled").value(false));

        ArgumentCaptor<TenantTwilioConfigRequest> request = ArgumentCaptor.forClass(TenantTwilioConfigRequest.class);
        verify(tenantService).updateTwilioConfig(eq(TENANT_ID), request.capture());
        assertThat(request.getValue().twilioPhoneNumber()).isEqualTo("+48111000111");
        // the request type has no such component at all: there is nothing through which the flag could travel
        assertThat(TenantTwilioConfigRequest.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .doesNotContain("aiAgentsEnabled");
        verify(tenantService, never()).updateTenant(any(), any());
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("GET /{id}/config jako SUPERVISOR: stan uprawnienia widoczny tylko do odczytu")
    void tenantRoleSeesFlagReadOnly() throws Exception {
        when(tenantService.getTenantConfig(TENANT_ID)).thenReturn(response(true));

        mockMvc.perform(get("/api/tenants/{id}/config", TENANT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiAgentsEnabled").value(true));
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("GET /api/tenants/{id} zawiera aiAgentsEnabled")
    void getTenantIncludesFlag() throws Exception {
        when(tenantService.getTenant(TENANT_ID)).thenReturn(response(true));

        mockMvc.perform(get("/api/tenants/{id}", TENANT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aiAgentsEnabled").value(true));
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("M1: POST z aiAgentsEnabled=true, serwis odmawia (druga warstwa, np. inny kontekst roli) -> 403")
    void createServiceAccessDeniedMapsTo403() throws Exception {
        when(tenantService.createTenant(any(CreateTenantRequest.class)))
                .thenThrow(new AccessDeniedException("nope"));

        mockMvc.perform(post("/api/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Evil Corp\",\"aiAgentsEnabled\":true}"))
                .andExpect(status().isForbidden());

        ArgumentCaptor<CreateTenantRequest> request = ArgumentCaptor.forClass(CreateTenantRequest.class);
        verify(tenantService).createTenant(request.capture());
        assertThat(request.getValue().aiAgentsEnabled()).isTrue();
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("M1: POST /api/tenants jako SUPERVISOR z aiAgentsEnabled=true: 403, serwis niewywołany")
    void supervisorCreateIs403() throws Exception {
        mockMvc.perform(post("/api/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Evil Corp\",\"aiAgentsEnabled\":true}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("serwis rzuca AccessDenied (druga warstwa) -> 403")
    void serviceAccessDeniedMapsTo403() throws Exception {
        when(tenantService.updateTenant(eq(TENANT_ID), any(UpdateTenantRequest.class)))
                .thenThrow(new AccessDeniedException("nope"));

        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"aiAgentsEnabled\":true}"))
                .andExpect(status().isForbidden());
    }
}
