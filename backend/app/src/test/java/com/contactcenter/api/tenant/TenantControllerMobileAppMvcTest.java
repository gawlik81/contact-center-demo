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
                new TenantResourceLimitsDto(100, 50, 20, "Europe/Warsaw"), false, mobileAppEnabled, 30, 480, 30,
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

    // ---- BE-357: czas dzwonienia telefonu agenta mobilnego (PATCH /api/tenants/{id}/mobile-ring-timeout) ----

    private static final String RING_URL = "/api/tenants/{id}/mobile-ring-timeout";

    private org.springframework.test.web.servlet.ResultActions patchRing(String body) throws Exception {
        return mockMvc.perform(patch(RING_URL, TENANT_ID).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"SUPER_ADMIN", "ADMIN"})
    @DisplayName("BE-357: SUPER_ADMIN i ADMIN moga zmienic czas dzwonienia; wartosc trafia do serwisu")
    void adminAndSuperAdminMayChange(String role) throws Exception {
        when(tenantService.updateMobileRingTimeout(TENANT_ID, 45)).thenReturn(response(true));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("u", "p",
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "ROLE_" + role))));
        try {
            patchRing("{\"mobileRingTimeoutSeconds\":45}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.mobileRingTimeoutSeconds").value(30));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        verify(tenantService).updateMobileRingTimeout(TENANT_ID, 45);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-357: ADMIN cudzego tenanta: 403 (CrossTenantAccessException z serwisu)")
    void adminOfAnotherTenantIsForbidden() throws Exception {
        when(tenantService.updateMobileRingTimeout(TENANT_ID, 20)).thenThrow(
                new com.contactcenter.domain.exception.CrossTenantAccessException(TENANT_ID, UUID.randomUUID()));

        patchRing("{\"mobileRingTimeoutSeconds\":20}").andExpect(status().isForbidden());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"AGENT", "SUPERVISOR"})
    @DisplayName("BE-357: AGENT i SUPERVISOR: 403, serwis niewywolany")
    void otherRolesAreForbidden(String role) throws Exception {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("u", "p",
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "ROLE_" + role))));
        try {
            patchRing("{\"mobileRingTimeoutSeconds\":20}").andExpect(status().isForbidden());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        verifyNoInteractions(tenantService);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {-1, 0, 9, 61, 1000})
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-357: wartosc poza 10-60 -> 422 (standard walidacji body w projekcie), serwis niewywolany")
    void outOfRangeIs422(int seconds) throws Exception {
        patchRing("{\"mobileRingTimeoutSeconds\":" + seconds + "}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.mobileRingTimeoutSeconds").exists());
        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-357: brak pola -> 422")
    void missingValueIs422() throws Exception {
        patchRing("{}").andExpect(status().isUnprocessableEntity());
        verifyNoInteractions(tenantService);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {10, 60})
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("BE-357: granice 10 i 60 sa dozwolone")
    void boundariesAreAccepted(int seconds) throws Exception {
        when(tenantService.updateMobileRingTimeout(TENANT_ID, seconds)).thenReturn(response(true));

        patchRing("{\"mobileRingTimeoutSeconds\":" + seconds + "}").andExpect(status().isOk());
    }

    // ---- BE-358: limit ciszy aplikacji mobilnej (PATCH /api/tenants/{id}/mobile-presence-max-silence) ----

    private org.springframework.test.web.servlet.ResultActions patchSilence(String body) throws Exception {
        return mockMvc.perform(patch("/api/tenants/{id}/mobile-presence-max-silence", TENANT_ID)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"SUPER_ADMIN", "ADMIN"})
    @DisplayName("BE-358: SUPER_ADMIN i ADMIN moga zmienic limit ciszy; wartosc trafia do serwisu")
    void adminAndSuperAdminMayChangeSilenceLimit(String role) throws Exception {
        when(tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 60)).thenReturn(response(true));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("u", "p",
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "ROLE_" + role))));
        try {
            patchSilence("{\"mobilePresenceMaxSilenceMinutes\":60}").andExpect(status().isOk())
                    .andExpect(jsonPath("$.mobilePresenceMaxSilenceMinutes").value(480));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        verify(tenantService).updateMobilePresenceMaxSilence(TENANT_ID, 60);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"AGENT", "SUPERVISOR"})
    @DisplayName("BE-358: AGENT i SUPERVISOR: 403, serwis niewywolany")
    void otherRolesCannotChangeSilenceLimit(String role) throws Exception {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("u", "p",
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "ROLE_" + role))));
        try {
            patchSilence("{\"mobilePresenceMaxSilenceMinutes\":60}").andExpect(status().isForbidden());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        verifyNoInteractions(tenantService);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {-1, 0, 14, 1441, 100000})
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-358: wartosc poza 15-1440 -> 422, serwis niewywolany")
    void silenceOutOfRangeIs422(int minutes) throws Exception {
        patchSilence("{\"mobilePresenceMaxSilenceMinutes\":" + minutes + "}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.mobilePresenceMaxSilenceMinutes").exists());
        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-358: brak pola -> 422")
    void silenceMissingValueIs422() throws Exception {
        patchSilence("{}").andExpect(status().isUnprocessableEntity());
        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-358: ADMIN cudzego tenanta: 403 (CrossTenantAccessException z serwisu)")
    void silenceAdminOfAnotherTenantIsForbidden() throws Exception {
        when(tenantService.updateMobilePresenceMaxSilence(TENANT_ID, 60)).thenThrow(
                new com.contactcenter.domain.exception.CrossTenantAccessException(TENANT_ID, UUID.randomUUID()));

        patchSilence("{\"mobilePresenceMaxSilenceMinutes\":60}").andExpect(status().isForbidden());
    }

    // ---- BE-359: czas pracy po rozmowie (PATCH /api/tenants/{id}/mobile-after-contact-seconds) ----

    private org.springframework.test.web.servlet.ResultActions patchAcw(String body) throws Exception {
        return mockMvc.perform(patch("/api/tenants/{id}/mobile-after-contact-seconds", TENANT_ID)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-359: ADMIN ustawia czas ACW; wartosc trafia do serwisu, odpowiedz niesie pole")
    void adminChangesAcwSeconds() throws Exception {
        when(tenantService.updateMobileAfterContactSeconds(TENANT_ID, 60)).thenReturn(response(true));

        patchAcw("{\"mobileAfterContactSeconds\":60}").andExpect(status().isOk())
                .andExpect(jsonPath("$.mobileAfterContactSeconds").value(30));

        verify(tenantService).updateMobileAfterContactSeconds(TENANT_ID, 60);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 600})
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-359: granice 0 i 600 sa dozwolone (0 = prosto na AVAILABLE)")
    void acwBoundsAreAccepted(int seconds) throws Exception {
        when(tenantService.updateMobileAfterContactSeconds(TENANT_ID, seconds)).thenReturn(response(true));

        patchAcw("{\"mobileAfterContactSeconds\":" + seconds + "}").andExpect(status().isOk());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"AGENT", "SUPERVISOR"})
    @DisplayName("BE-359: AGENT i SUPERVISOR: 403, serwis niewywolany")
    void otherRolesCannotChangeAcwSeconds(String role) throws Exception {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("u", "p",
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                "ROLE_" + role))));
        try {
            patchAcw("{\"mobileAfterContactSeconds\":60}").andExpect(status().isForbidden());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        verifyNoInteractions(tenantService);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {-1, 601, 100000})
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-359: wartosc poza 0-600 -> 422, serwis niewywolany")
    void acwOutOfRangeIs422(int seconds) throws Exception {
        patchAcw("{\"mobileAfterContactSeconds\":" + seconds + "}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errors.mobileAfterContactSeconds").exists());
        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-359: brak pola -> 422")
    void acwMissingValueIs422() throws Exception {
        patchAcw("{}").andExpect(status().isUnprocessableEntity());
        verifyNoInteractions(tenantService);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-359: ADMIN cudzego tenanta: 403 (CrossTenantAccessException z serwisu)")
    void acwAdminOfAnotherTenantIsForbidden() throws Exception {
        when(tenantService.updateMobileAfterContactSeconds(TENANT_ID, 60)).thenThrow(
                new com.contactcenter.domain.exception.CrossTenantAccessException(TENANT_ID, UUID.randomUUID()));

        patchAcw("{\"mobileAfterContactSeconds\":60}").andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-357: ADMIN nadal nie zmieni mobileAppEnabled przez PATCH /api/tenants/{id} (tylko SUPER_ADMIN)")
    void adminStillCannotChangeMobileAppFlag() throws Exception {
        mockMvc.perform(patch("/api/tenants/{id}", TENANT_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mobileAppEnabled\":true}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(tenantService);
    }
}
