package com.contactcenter.api.telephony;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression: the SUPER_ADMIN tenant edit dialog ({@code /admin/tenants}) reads {@code GET /api/telephony/features}
 * to decide whether to show the per-tenant status callback field. The endpoint omitted SUPER_ADMIN, so every
 * opening of the dialog produced a 403 and the global "Brak uprawnien" toast. The flag is a non-sensitive boolean.
 */
@WebMvcTest(controllers = TwilioVoiceController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = TwilioVoiceControllerFeaturesMvcTest.MinimalConfig.class)
@DisplayName("GET /api/telephony/features - role")
class TwilioVoiceControllerFeaturesMvcTest {

    // Not @SpringBootConfiguration: a second one in this package breaks @WebMvcTest config lookup of sibling tests.
    @Configuration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({TwilioVoiceController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalConfig {
    }

    @Autowired private MockMvc mockMvc;

    @MockitoBean private TwilioProperties twilioProperties;
    @MockitoBean private RedisTemplate<String, Object> redisTemplate;
    @MockitoBean private com.contactcenter.domain.tenant.TenantTwilioConfigService tenantTwilioConfigService;

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("SUPER_ADMIN (dialog edycji tenanta) dostaje flage - 200")
    void superAdminMayReadFeatureFlags() throws Exception {
        mockMvc.perform(get("/api/telephony/features"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.perTenantCallbackUrlEnabled").value(false));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN nadal ma dostep - 200")
    void adminStillAllowed() throws Exception {
        mockMvc.perform(get("/api/telephony/features")).andExpect(status().isOk());
    }
}
