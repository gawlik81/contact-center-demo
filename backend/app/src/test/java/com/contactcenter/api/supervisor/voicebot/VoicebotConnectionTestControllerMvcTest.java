package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestRequest;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConnectionTestResult;
import com.contactcenter.domain.voicebot.VoicebotConfigValidationException;
import com.contactcenter.domain.voicebot.VoicebotConnectionTestRateLimitedException;
import com.contactcenter.domain.voicebot.VoicebotConnectionTestService;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = VoicebotConnectionTestController.class)
@AutoConfigureMockMvc
@DisplayName("BE-330: POST /api/supervisor/voicebot-config/test - role i kontrakt REST")
class VoicebotConnectionTestControllerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({VoicebotConnectionTestController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final String URL = "/api/supervisor/voicebot-config/test";
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired private MockMvc mockMvc;

    @MockitoBean private VoicebotConnectionTestService service;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("bez ciala: 200, pelny kontrakt, no-store")
    void withoutBody() throws Exception {
        when(service.test(TENANT, null)).thenReturn(VoicebotConnectionTestResult.ok(List.of("BURST_ENABLED")));

        mockMvc.perform(post(URL).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("""
                        {"success":true,"errorCode":null,"warnings":["BURST_ENABLED"],"missing":[],
                         "hint":null}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("cialo trafia do serwisu; obce pola (tenantId, baseUrl) ignorowane; wynik nieudany tez 200")
    void withBody() throws Exception {
        VoicebotConnectionTestRequest expected = new VoicebotConnectionTestRequest("k", "agent_1", "EU");
        when(service.test(TENANT, expected)).thenReturn(
                VoicebotConnectionTestResult.failed(VoicebotConnectionTestResult.ErrorCode.UNAUTHORIZED));

        mockMvc.perform(post(URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("""
                        {"apiKey":"k","agentId":"agent_1","region":"EU","baseUrl":"https://evil.example","tenantId":"x"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        verify(service).test(TENANT, expected);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("blad walidacji: 400 z polem errors")
    void validation() throws Exception {
        when(service.test(TENANT, null))
                .thenThrow(new VoicebotConfigValidationException(Map.of("agentId", "zly")));

        mockMvc.perform(post(URL).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.agentId").value("zly"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("wlasny limit testow: 429 z Retry-After i code")
    void rateLimited() throws Exception {
        when(service.test(TENANT, null)).thenThrow(new VoicebotConnectionTestRateLimitedException(42));

        mockMvc.perform(post(URL).with(csrf()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "42"))
                .andExpect(jsonPath("$.code").value("VOICEBOT_CONNECTION_TEST_RATE_LIMITED"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(42));
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("SUPERVISOR: 403")
    void supervisorForbidden() throws Exception {
        assertForbidden();
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("AGENT: 403")
    void agentForbidden() throws Exception {
        assertForbidden();
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("SUPER_ADMIN: 403")
    void superAdminForbidden() throws Exception {
        assertForbidden();
    }

    @Test
    @DisplayName("brak tokenu: 401")
    void unauthenticatedIs401() throws Exception {
        mockMvc.perform(post(URL).with(csrf())).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    private void assertForbidden() throws Exception {
        mockMvc.perform(post(URL).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
}
