package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.voicebot.VoicebotConfigConflictException;
import com.contactcenter.domain.voicebot.VoicebotConfigService;
import com.contactcenter.domain.voicebot.VoicebotConfigValidationException;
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
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-321: roles and REST contract of {@code /api/supervisor/voicebot-config}. Method security is REAL
 * ({@code @EnableMethodSecurity}, the {@code @PreAuthorize("hasRole('ADMIN')")} of the controller) and the Spring
 * security filters are on, so an unauthenticated call is a 401; the service is a mock.
 */
@WebMvcTest(controllers = VoicebotConfigController.class)
@AutoConfigureMockMvc
@DisplayName("BE-321: /api/supervisor/voicebot-config - role i kontrakt REST")
class VoicebotConfigControllerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({VoicebotConfigController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final String URL = "/api/supervisor/voicebot-config";
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String BODY = "{\"enabled\":false,\"region\":\"EU\",\"agentId\":\"agent_1\","
            + "\"apiKey\":\"sk_secret_value_0123456789\",\"maxConcurrentCalls\":3,\"version\":4}";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private VoicebotConfigService service;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        TenantContext.setUserId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static VoicebotConfigResponse response() {
        return new VoicebotConfigResponse(true, true, false, "EU", "agent_1", "●●●●●●●●...6789", true, true,
                Instant.parse("2026-12-01T10:00:00Z"), false, 3, false, 3, 5L, Instant.parse("2026-12-02T10:00:00Z"),
                UUID.fromString("22222222-2222-2222-2222-222222222222"), "DISABLED", List.of("WEBHOOK_SECRET_MISSING"),
                "https://cc.example.com/api/webhooks/elevenlabs/tools/" + TENANT + "/escalate",
                "https://cc.example.com/api/webhooks/elevenlabs/tools/" + TENANT + "/save-data",
                "https://cc.example.com/api/webhooks/elevenlabs/post-call/" + TENANT,
                "X-CC-Tool-Secret", "cc_session_token", Instant.parse("2026-12-02T10:00:00Z"));
    }

    // ---------------------------------------------------------------------------------------------- roles

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN: GET 200 z kontraktem bez sekretów, Cache-Control: no-store")
    void adminGets() throws Exception {
        when(service.get(TENANT)).thenReturn(response());

        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.aiAgentsAllowed").value(true))
                .andExpect(jsonPath("$.region").value("EU"))
                .andExpect(jsonPath("$.agentId").value("agent_1"))
                .andExpect(jsonPath("$.apiKeyMasked").value("●●●●●●●●...6789"))
                .andExpect(jsonPath("$.apiKeyConfigured").value(true))
                .andExpect(jsonPath("$.toolSecretConfigured").value(true))
                .andExpect(jsonPath("$.toolSecretRotatedAt").value("2026-12-01T10:00:00Z"))
                .andExpect(jsonPath("$.webhookSecretConfigured").value(false))
                .andExpect(jsonPath("$.maxConcurrentCalls").value(3))
                .andExpect(jsonPath("$.unlimited").value(false))
                .andExpect(jsonPath("$.effectiveMaxConcurrentCalls").value(3))
                .andExpect(jsonPath("$.version").value(5))
                .andExpect(jsonPath("$.status").value("DISABLED"))
                .andExpect(jsonPath("$.warnings[0]").value("WEBHOOK_SECRET_MISSING"))
                .andExpect(jsonPath("$.toolEscalateUrl").value("https://cc.example.com/api/webhooks/elevenlabs/tools/" + TENANT + "/escalate"))
                .andExpect(jsonPath("$.toolSaveDataUrl").value("https://cc.example.com/api/webhooks/elevenlabs/tools/" + TENANT + "/save-data"))
                .andExpect(jsonPath("$.postCallUrl").value("https://cc.example.com/api/webhooks/elevenlabs/post-call/" + TENANT))
                .andExpect(jsonPath("$.toolSecretHeaderName").value("X-CC-Tool-Secret"))
                .andExpect(jsonPath("$.sessionTokenVariable").value("cc_session_token"))
                .andExpect(jsonPath("$.apiKey").doesNotExist())
                .andExpect(jsonPath("$.webhookSecret").doesNotExist())
                .andExpect(jsonPath("$.toolSecret").doesNotExist())
                .andExpect(jsonPath("$.toolSecretSha256").doesNotExist());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN: PUT 200, serwis dostaje tenant Z KONTEKSTU (nie z ciała) i pola żądania")
    void adminPuts() throws Exception {
        when(service.save(eq(TENANT), any(VoicebotConfigRequest.class))).thenReturn(response());

        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("{", "{\"tenantId\":\"99999999-9999-9999-9999-999999999999\",")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.version").value(5));

        ArgumentCaptor<VoicebotConfigRequest> request = ArgumentCaptor.forClass(VoicebotConfigRequest.class);
        verify(service).save(eq(TENANT), request.capture());
        assertThat(request.getValue().enabled()).isFalse();
        assertThat(request.getValue().region()).isEqualTo("EU");
        assertThat(request.getValue().agentId()).isEqualTo("agent_1");
        assertThat(request.getValue().apiKey()).isEqualTo("sk_secret_value_0123456789");
        assertThat(request.getValue().maxConcurrentCalls()).isEqualTo(3);
        assertThat(request.getValue().version()).isEqualTo(4L);
        assertThat(request.getValue().toString()).doesNotContain("sk_secret_value");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("M1: limit - liczba i unlimited trafiają do serwisu bez przekłamań; pominięte pole NIE staje się 'unlimited'")
    void limitFieldsReachTheServiceAsSent() throws Exception {
        when(service.save(eq(TENANT), any(VoicebotConfigRequest.class))).thenReturn(response());

        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"maxConcurrentCalls\":null}")).andExpect(status().isOk());
        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"maxConcurrentCalls\":0}")).andExpect(status().isOk());
        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false,\"unlimited\":true}")).andExpect(status().isOk());

        ArgumentCaptor<VoicebotConfigRequest> request = ArgumentCaptor.forClass(VoicebotConfigRequest.class);
        verify(service, org.mockito.Mockito.times(4)).save(eq(TENANT), request.capture());
        assertThat(request.getAllValues()).extracting(VoicebotConfigRequest::maxConcurrentCalls)
                .containsExactly(null, null, 0, null);
        assertThat(request.getAllValues()).extracting(VoicebotConfigRequest::unlimited)
                .containsExactly(null, null, null, true);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("M1: serwis odrzucający niejawny limit -> 400 z errors.maxConcurrentCalls (kontrakt błędu dla FE)")
    void missingLimitChoiceIs400() throws Exception {
        when(service.save(eq(TENANT), any(VoicebotConfigRequest.class))).thenThrow(
                new VoicebotConfigValidationException(Map.of("maxConcurrentCalls", "Wybierz limit")));

        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.maxConcurrentCalls").value("Wybierz limit"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN: DELETE?version=5 -> 204, wersja trafia do serwisu")
    void adminDeletes() throws Exception {
        mockMvc.perform(delete(URL).param("version", "5").with(csrf())).andExpect(status().isNoContent());

        verify(service).delete(TENANT, 5L);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("M2: DELETE bez version -> 400 (errors.version); nieaktualna -> 409 VERSION_CONFLICT; nie-liczba -> 400")
    void deleteVersionRules() throws Exception {
        when(service.delete(TENANT, null)).thenThrow(
                new VoicebotConfigValidationException(Map.of("version", "Wersja konfiguracji jest wymagana")));
        when(service.delete(TENANT, 1L)).thenThrow(new VoicebotConfigConflictException(
                VoicebotConfigConflictException.Code.VERSION_CONFLICT, "nieaktualna"));

        mockMvc.perform(delete(URL).with(csrf())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.version").exists());
        mockMvc.perform(delete(URL).param("version", "1").with(csrf())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        mockMvc.perform(delete(URL).param("version", "abc").with(csrf())).andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = {"SUPERVISOR", "AGENT"})
    @DisplayName("SUPERVISOR i AGENT: GET/PUT/DELETE -> 403, serwis niewywołany")
    void supervisorAndAgentForbidden() throws Exception {
        assertForbiddenEverywhere();
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("AGENT: 403 na wszystkich metodach")
    void agentForbidden() throws Exception {
        assertForbiddenEverywhere();
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("SUPERVISOR (OD-14): 403 na wszystkich metodach")
    void supervisorForbidden() throws Exception {
        assertForbiddenEverywhere();
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("SUPER_ADMIN (rola platformy, bez tenanta): 403 - konfigurację edytuje wyłącznie ADMIN tenanta")
    void superAdminForbidden() throws Exception {
        assertForbiddenEverywhere();
    }

    private void assertForbiddenEverywhere() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isForbidden());
        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(URL).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("brak tokenu: 401, serwis niewywołany")
    void unauthenticatedIs401() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(URL).with(csrf())).andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }

    // ---------------------------------------------------------------------------------------------- errors

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("błąd walidacji: 400 problem+json z mapą errors, bez przesłanych wartości")
    void validationIs400() throws Exception {
        when(service.save(eq(TENANT), any(VoicebotConfigRequest.class))).thenThrow(
                new VoicebotConfigValidationException(Map.of("region", "Dozwolone wartości: US, EU, IN, SG")));

        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"region\":\"MARS\",\"apiKey\":\"sk_secret_value_0123456789\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.region").value("Dozwolone wartości: US, EU, IN, SG"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("sk_secret_value"))));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("konflikty: 409 z polem code (VERSION_CONFLICT / AI_AGENTS_NOT_ALLOWED / CONFIGURATION_INCOMPLETE)")
    void conflictsCarryCode() throws Exception {
        for (VoicebotConfigConflictException.Code code : VoicebotConfigConflictException.Code.values()) {
            when(service.save(eq(TENANT), any(VoicebotConfigRequest.class)))
                    .thenThrow(new VoicebotConfigConflictException(code, "powód"));

            mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value(code.name()))
                    .andExpect(jsonPath("$.detail").value("powód"));
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ciało nie-JSON / zły typ pola: 400 (nie 500)")
    void malformedBodyIs400() throws Exception {
        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"maxConcurrentCalls\":\"many\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
