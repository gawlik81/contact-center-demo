package com.contactcenter.api.mobiledevice;

import com.contactcenter.domain.exception.MobileAccessDeniedException;
import com.contactcenter.domain.exception.MobileAccessDeniedException.Code;
import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.mobiledevice.MobileDeviceView;
import com.contactcenter.domain.mobiledevice.RegisterMobileDeviceCommand;
import com.contactcenter.security.AccessTokenSessionResolver;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-350: HTTP contract of {@link AgentMobileDeviceController} (roles via @PreAuthorize, 403 of a tenant without the flag). */
@WebMvcTest(controllers = AgentMobileDeviceController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = AgentMobileDeviceControllerMvcTest.MinimalBootConfig.class)
@DisplayName("AgentMobileDeviceController (BE-350)")
class AgentMobileDeviceControllerMvcTest {

    @Configuration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({AgentMobileDeviceController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID INSTALLATION = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID SID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String URL = "/api/agent/me/mobile-devices/" + INSTALLATION;
    private static final String BODY = "{\"platform\":\"ANDROID\",\"appVersion\":\"1.0\",\"osVersion\":\"14\","
            + "\"deviceModel\":\"Pixel\"}";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private MobileDeviceService service;
    @MockitoBean private AccessTokenSessionResolver sessionResolver;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        TenantContext.setUserId(USER);
        TenantContext.setUserRole("AGENT");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private MobileDeviceView view() {
        return new MobileDeviceView(UUID.randomUUID(), USER, INSTALLATION, "ANDROID", "agent_x_y", SID, "1.0", "14",
                "Pixel", Instant.parse("2026-12-23T10:00:00Z"), Instant.parse("2026-12-23T10:00:00Z"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT: agent rejestruje urządzenie; sid pochodzi z access tokenu, user i tenant z kontekstu")
    void register() throws Exception {
        when(sessionResolver.sessionIdOf(any())).thenReturn(SID);
        when(service.register(any())).thenReturn(view());

        mockMvc.perform(put(URL).header("Authorization", "Bearer tok").contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voiceIdentity").value("agent_x_y"))
                .andExpect(jsonPath("$.platform").value("ANDROID"));

        ArgumentCaptor<RegisterMobileDeviceCommand> cmd = ArgumentCaptor.forClass(RegisterMobileDeviceCommand.class);
        verify(service).register(cmd.capture());
        assertThat(cmd.getValue().tenantId()).isEqualTo(TENANT);
        assertThat(cmd.getValue().userId()).isEqualTo(USER);
        assertThat(cmd.getValue().installationId()).isEqualTo(INSTALLATION);
        assertThat(cmd.getValue().authSessionId()).isEqualTo(SID);
        assertThat(cmd.getValue().platform()).isEqualTo("ANDROID");
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT bez platformy: 422 (walidacja pól, wspólny handler API), serwis nietknięty")
    void registerWithoutPlatform() throws Exception {
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"appVersion\":\"1\"}"))
                .andExpect(status().isUnprocessableEntity());
        verify(service, never()).register(any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT: tenant bez mobile_app_enabled -> 403")
    void tenantWithoutFlagIsForbidden() throws Exception {
        when(service.register(any())).thenThrow(new AccessDeniedException("disabled"));

        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT: 403 z code MOBILE_APP_DISABLED / MOBILE_ROLE_NOT_ALLOWED (BE-407)")
    void forbiddenCarriesStableCode() throws Exception {
        when(service.register(any())).thenThrow(new MobileAccessDeniedException(
                Code.MOBILE_APP_DISABLED, "x"));
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MOBILE_APP_DISABLED"));

        doThrow(new MobileAccessDeniedException(
                Code.MOBILE_ROLE_NOT_ALLOWED, "x"))
                .when(service).register(any());
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MOBILE_ROLE_NOT_ALLOWED"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("DELETE: 204, także tenant bez flagi -> 403")
    void unregister() throws Exception {
        mockMvc.perform(delete(URL)).andExpect(status().isNoContent());
        verify(service).unregister(TENANT, USER, INSTALLATION);

        doThrow(new AccessDeniedException("disabled")).when(service).unregister(TENANT, USER, INSTALLATION);
        mockMvc.perform(delete(URL)).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("DELETE: 403 z code MOBILE_ROLE_NOT_ALLOWED (BE-407)")
    void unregisterForbiddenCarriesRoleCode() throws Exception {
        doThrow(new MobileAccessDeniedException(Code.MOBILE_ROLE_NOT_ALLOWED, "x"))
                .when(service).unregister(TENANT, USER, INSTALLATION);
        mockMvc.perform(delete(URL))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MOBILE_ROLE_NOT_ALLOWED"));
    }

    @Test
    @WithMockUser(roles = {"SUPERVISOR", "ADMIN"})
    @DisplayName("inne role niż AGENT: 403 na PUT i DELETE, serwis nietknięty")
    void otherRolesAreForbidden() throws Exception {
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(URL)).andExpect(status().isForbidden());
        verify(service, never()).register(any());
        verify(service, never()).unregister(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("SUPER_ADMIN: 403")
    void superAdminIsForbidden() throws Exception {
        mockMvc.perform(delete(URL)).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-358 POST heartbeat: 204, user i tenant z kontekstu, installationId z sciezki")
    void heartbeat() throws Exception {
        mockMvc.perform(post(URL + "/heartbeat")).andExpect(status().isNoContent());

        verify(service).heartbeat(TENANT, USER, INSTALLATION);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-358 POST heartbeat: nieaktywne urzadzenie -> 403 z code MOBILE_DEVICE_NOT_ACTIVE (aplikacja rejestruje ponownie)")
    void heartbeatOfInactiveDevice() throws Exception {
        doThrow(new MobileAccessDeniedException(Code.MOBILE_DEVICE_NOT_ACTIVE, "x"))
                .when(service).heartbeat(TENANT, USER, INSTALLATION);

        mockMvc.perform(post(URL + "/heartbeat")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MOBILE_DEVICE_NOT_ACTIVE"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("BE-358 POST heartbeat: tylko AGENT (ADMIN -> 403, serwis nietkniety)")
    void heartbeatOnlyForAgents() throws Exception {
        mockMvc.perform(post(URL + "/heartbeat")).andExpect(status().isForbidden());

        verify(service, never()).heartbeat(any(), any(), any());
    }
}
