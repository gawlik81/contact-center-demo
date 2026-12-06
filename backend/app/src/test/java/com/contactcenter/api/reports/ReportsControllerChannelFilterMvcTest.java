package com.contactcenter.api.reports;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.reports.dto.AgentReportRow;
import com.contactcenter.domain.reporting.ReportsService;
import java.util.List;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-201: {@code channel} filter is validated against {@code ContactChannels.FILTER_REGEX} (no CHAT/CALL). */
@WebMvcTest(controllers = ReportsController.class)
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("ReportsController channel filter - MockMvc (BE-201)")
class ReportsControllerChannelFilterMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({ReportsController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean private ReportsService reportsService;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT_ID);
        TenantContext.setUserId(UUID.randomUUID());
        TenantContext.setUserRole("ADMIN");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/reports/agents", "/api/reports/agents/export", "/api/reports/agents/export/xlsx"})
    @WithMockUser(roles = "ADMIN")
    @DisplayName("400 validation-failed (BE-272): channel=CHAT i channel=CALL na raporcie i eksportach")
    void invalidChannelIsRejected(String url) throws Exception {
        for (String channel : new String[]{"CHAT", "CALL"}) {
            mockMvc.perform(get(url).param("dateFrom", "2026-12-01").param("dateTo", "2026-12-02")
                            .param("channel", channel))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type", containsString("validation-failed")));
        }
        verifyNoInteractions(reportsService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PHONE", "EMAIL", "SOCIAL", "SOCIAL_FACEBOOK", "SOCIAL_INSTAGRAM", "SOCIAL_WHATSAPP"})
    @WithMockUser(roles = "ADMIN")
    @DisplayName("200: dozwolone wartosci filtra kanalu raportu agentow")
    void validChannelIsAccepted(String channel) throws Exception {
        when(reportsService.getAgentReport(any(), any()))
                .thenReturn(new PagedResponse<AgentReportRow>(List.of(), 0, 20, 0L, 0, true, true));

        mockMvc.perform(get("/api/reports/agents").param("dateFrom", "2026-12-01").param("dateTo", "2026-12-02")
                        .param("channel", channel))
                .andExpect(status().isOk());
    }
}
