package com.contactcenter.api;

import com.contactcenter.api.contact.ContactController;
import com.contactcenter.api.reports.ReportsController;
import com.contactcenter.domain.campaign.ScheduledCallbackService;
import com.contactcenter.domain.contact.AiSummaryService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.reporting.ReportsService;
import com.contactcenter.security.TenantContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-272: invalid {@code channel=CALL} must yield the same problem+json {@code type} and shape on
 * {@code GET /api/contacts} (ConstraintViolationException) and on the reports endpoints
 * (HandlerMethodValidationException).
 */
@WebMvcTest(controllers = {ContactController.class, ReportsController.class})
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("Parytet bledu walidacji channel: contacts vs reports (BE-272)")
class ChannelFilterValidationParityMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({ContactController.class, ReportsController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String EXPECTED_TYPE = "https://contactcenter.io/errors/validation-failed";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @MockitoBean private ContactService contactService;
    @MockitoBean private ScheduledCallbackService scheduledCallbackService;
    @MockitoBean private AiSummaryService aiSummaryService;
    @MockitoBean private CustomDispositionService customDispositionService;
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

    private static final List<String> URLS = List.of("/api/contacts", "/api/reports/agents",
            "/api/reports/agents/export", "/api/reports/agents/export/xlsx");

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("channel=CALL: identyczny type, status, title, detail, klucze pol i klucz errors.channel")
    void sameTypeAndShapeOnAllEndpoints() throws Exception {
        JsonNode reference = null;
        for (String url : URLS) {
            String body = mockMvc.perform(get(url)
                            .param("dateFrom", "2026-12-01").param("dateTo", "2026-12-02")
                            .param("channel", "CALL"))
                    .andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsString();
            JsonNode json = objectMapper.readTree(body);

            assertThat(json.path("status").asInt()).as(url).isEqualTo(400);
            assertThat(json.path("type").asString()).as(url).isEqualTo(EXPECTED_TYPE);
            assertThat(json.path("errors").has("channel")).as(url).isTrue();
            assertThat(json.path("errors").size()).as(url).isEqualTo(1);
            // never echo user input
            assertThat(body).as(url).doesNotContain("CALL");

            if (reference == null) {
                reference = json;
                continue;
            }
            assertThat(fieldNames(json)).as(url).isEqualTo(fieldNames(reference));
            assertThat(json.path("errors").path("channel").asString()).as(url)
                    .isEqualTo(reference.path("errors").path("channel").asString());
            assertThat(json.path("title").asString()).as(url).isEqualTo(reference.path("title").asString());
            assertThat(json.path("detail").asString()).as(url).isEqualTo(reference.path("detail").asString());
            assertThat(json.path("message").asString()).as(url).isEqualTo(reference.path("message").asString());
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("Content-Type obu endpointow to application/problem+json")
    void contentTypeIsProblemJson() throws Exception {
        for (String url : URLS) {
            String ct = mockMvc.perform(get(url).param("dateFrom", "2026-12-01").param("dateTo", "2026-12-02")
                            .param("channel", "CALL"))
                    .andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentType();
            assertThat(MediaType.parseMediaType(ct).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .as(url).isTrue();
        }
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new LinkedHashSet<>();
        Iterator<String> it = node.propertyNames().iterator();
        it.forEachRemaining(names::add);
        return names;
    }
}
