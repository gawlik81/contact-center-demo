package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotUsageResponse;
import com.contactcenter.domain.voicebot.VoicebotUsageService;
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
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = VoicebotUsageController.class)
@AutoConfigureMockMvc
@DisplayName("BE-329: GET /api/supervisor/voicebot-config/usage - role i kontrakt REST")
class VoicebotUsageControllerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({VoicebotUsageController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final String URL = "/api/supervisor/voicebot-config/usage";
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired private MockMvc mockMvc;

    @MockitoBean private VoicebotUsageService service;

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
    @DisplayName("ADMIN: 200 z pelnym kontraktem, tenant z kontekstu (parametr tenantId ignorowany), no-store")
    void adminGets() throws Exception {
        when(service.get(TENANT)).thenReturn(
                new VoicebotUsageResponse(true, true, true, true, 2L, 5, 4, false, 1L, 7L, 3L));

        mockMvc.perform(get(URL).param("tenantId", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("""
                        {"available":true,"platformEnabled":true,"configured":true,"enabled":true,"activeCalls":2,
                         "maxConcurrentCalls":5,"effectiveMaxConcurrentCalls":4,"globalCeilingReached":false,
                         "skippedToday":1,"skippedLast7Days":7,"providerLiveCount":3}
                        """, org.springframework.test.json.JsonCompareMode.STRICT));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("niedostepne dane: jawne null, brak pola providerLiveCount")
    void nullsAreExplicitButProviderCountIsAbsent() throws Exception {
        when(service.get(TENANT)).thenReturn(
                new VoicebotUsageResponse(false, true, false, false, null, null, null, null, null, null, null));

        mockMvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"available":false,"platformEnabled":true,"configured":false,"enabled":false,
                         "activeCalls":null,"maxConcurrentCalls":null,"effectiveMaxConcurrentCalls":null,
                         "globalCeilingReached":null,"skippedToday":null,"skippedLast7Days":null}
                        """, org.springframework.test.json.JsonCompareMode.STRICT))
                .andExpect(jsonPath("$.providerLiveCount").doesNotExist());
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
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    private void assertForbidden() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
}
