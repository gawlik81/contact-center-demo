package com.contactcenter.api.mobiledevice;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.exception.AgentLockTimeoutException;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService.VoiceEndpointState;
import com.contactcenter.domain.mobiledevice.VoiceEndpoint;
import com.contactcenter.domain.mobiledevice.VoiceEndpointConflictException;
import com.contactcenter.domain.mobiledevice.VoiceEndpointConflictException.Code;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-353: HTTP contract of {@link AgentVoiceEndpointController} (AGENT only, 409 with a code, 503 on a busy lock). */
@WebMvcTest(controllers = AgentVoiceEndpointController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = AgentVoiceEndpointControllerMvcTest.MinimalBootConfig.class)
@DisplayName("AgentVoiceEndpointController (BE-353)")
class AgentVoiceEndpointControllerMvcTest {

    @Configuration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({AgentVoiceEndpointController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final String URL = "/api/agent/me/voice-endpoint";
    private static final Instant AT = Instant.parse("2026-12-23T10:00:00.123456Z");

    @Autowired private MockMvc mockMvc;
    @MockitoBean private AgentVoiceEndpointService service;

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

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("GET: stan agenta z tokenu (tenant, user), czas ISO-8601")
    void getReturnsState() throws Exception {
        when(service.get(TENANT, USER)).thenReturn(new VoiceEndpointState(VoiceEndpoint.MOBILE, AT, true));

        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").value("MOBILE"))
                .andExpect(jsonPath("$.changedAt").value("2026-12-23T10:00:00.123456Z"))
                .andExpect(jsonPath("$.mobileDeviceAvailable").value(true));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("GET: agent, który nigdy nie zmieniał kanału - changedAt pominięte (null nie jest wysyłany)")
    void getNeverChanged() throws Exception {
        when(service.get(TENANT, USER)).thenReturn(new VoiceEndpointState(VoiceEndpoint.WEB, null, false));

        mockMvc.perform(get(URL)).andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").value("WEB"))
                .andExpect(jsonPath("$.mobileDeviceAvailable").value(false));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT: przełącza kanał wołającego (tenant i user z kontekstu, nie z body)")
    void putSwitches() throws Exception {
        when(service.switchTo(TENANT, USER, VoiceEndpoint.MOBILE))
                .thenReturn(new VoiceEndpointState(VoiceEndpoint.MOBILE, AT, true));

        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"MOBILE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").value("MOBILE"));
        verify(service).switchTo(TENANT, USER, VoiceEndpoint.MOBILE);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT: brak lub nieznana wartość endpoint -> błąd klienta, serwis nietknięty")
    void invalidBody() throws Exception {
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"TELEGRAM\"}"))
                .andExpect(status().is4xxClientError());
        verify(service, never()).switchTo(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT: 409 z kodem CALL_IN_PROGRESS i NO_ACTIVE_DEVICE")
    void conflicts() throws Exception {
        when(service.switchTo(TENANT, USER, VoiceEndpoint.WEB))
                .thenThrow(new VoiceEndpointConflictException(Code.CALL_IN_PROGRESS, "w trakcie rozmowy"));
        when(service.switchTo(TENANT, USER, VoiceEndpoint.MOBILE))
                .thenThrow(new VoiceEndpointConflictException(Code.NO_ACTIVE_DEVICE, "brak urządzenia"));

        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"WEB\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CALL_IN_PROGRESS"));
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"MOBILE\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_ACTIVE_DEVICE"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUT: zajęta blokada agenta -> 503 z Retry-After")
    void lockTimeout() throws Exception {
        when(service.switchTo(TENANT, USER, VoiceEndpoint.WEB)).thenThrow(new AgentLockTimeoutException("zajęty"));

        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"WEB\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    @WithMockUser(roles = {"SUPERVISOR", "ADMIN", "SUPER_ADMIN"})
    @DisplayName("inne role niż AGENT: 403 na GET i PUT, serwis nietknięty")
    void otherRolesAreForbidden() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isForbidden());
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"WEB\"}"))
                .andExpect(status().isForbidden());
        verify(service, never()).get(any(), any());
        verify(service, never()).switchTo(any(), any(), any());
    }
}
