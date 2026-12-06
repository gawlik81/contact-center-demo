package com.contactcenter.api.admin;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.tenant.AdminMetricsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-272: parametry {@code days}/{@code weeks} (@Min/@Max) dają 400 {@code validation-failed} z kluczem parametru. */
@WebMvcTest(controllers = AdminMetricsController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("AdminMetricsController - walidacja parametrow (BE-272)")
class AdminMetricsControllerValidationMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({AdminMetricsController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    @Autowired private MockMvc mockMvc;
    @MockitoBean private AdminMetricsService adminMetricsService;

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("contacts-by-channel?days=1 -> 400 validation-failed, errors.days")
    void daysOutOfRange() throws Exception {
        mockMvc.perform(get("/api/admin/metrics/contacts-by-channel").param("days", "1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/validation-failed"))
                .andExpect(jsonPath("$.errors.days").isNotEmpty())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("\"1\""))));
        verifyNoInteractions(adminMetricsService);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("growth?weeks=0 -> 400 validation-failed, errors.weeks")
    void weeksOutOfRange() throws Exception {
        mockMvc.perform(get("/api/admin/metrics/growth").param("weeks", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/validation-failed"))
                .andExpect(jsonPath("$.errors.weeks").isNotEmpty());
        verifyNoInteractions(adminMetricsService);
    }
}
