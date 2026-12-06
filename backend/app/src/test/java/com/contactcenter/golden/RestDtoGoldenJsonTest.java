package com.contactcenter.golden;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * BE-277: golden JSON of key REST responses (login response, contact, campaign, report row) and of the RFC 7807
 * error body ({@code validation-failed}). Bodies are produced by the real MVC converter chain with the PRODUCTION
 * ObjectMapper (see {@link GoldenWebMvcConfig}) and compared STRICT with {@code golden/rest/*.json}.
 *
 * <p>Pinned behaviours that Jackson 3 / Spring Boot 4 may change: Instant as ISO-8601 string with the fractional
 * part exactly as {@code Instant.toString()} prints it, LocalDate as {@code yyyy-MM-dd}, null fields omitted
 * (also null values inside {@code Map<String,Object>}), nested maps/lists, ProblemDetail field set.
 */
@WebMvcTest
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("Golden JSON - REST DTOs and error body (BE-277)")
class RestDtoGoldenJsonTest {

    private static final Pattern ISO_INSTANT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z");

    @Autowired
    private MockMvc mockMvc;

    private String body(String path) throws Exception {
        MvcResult result = mockMvc.perform(get(path)).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("POST /api/auth/login response: token fields, tokenType, expiresIn; optional flags omitted when null")
    void loginResponse() throws Exception {
        GoldenJson.assertMatches("rest/login-response.json", body("/probe/login-response"));
    }

    @Test
    @DisplayName("login response with mfaRequired=true (passwordResetRequired still omitted)")
    void loginResponseMfa() throws Exception {
        GoldenJson.assertMatches("rest/login-response-mfa.json", body("/probe/login-response-mfa"));
    }

    @Test
    @DisplayName("login response with passwordResetRequired=true (mfaRequired still omitted)")
    void loginResponsePasswordReset() throws Exception {
        GoldenJson.assertMatches("rest/login-response-password-reset.json",
                body("/probe/login-response-password-reset"));
    }

    @Test
    @DisplayName("ContactResponse: ISO instants with fractional seconds, null fields and null map values omitted")
    void contactResponse() throws Exception {
        GoldenJson.assertMatches("rest/contact-response.json", body("/probe/contact"));
    }

    @Test
    @DisplayName("ContactResponse with every optional field absent")
    void contactResponseMinimal() throws Exception {
        GoldenJson.assertMatches("rest/contact-response-minimal.json", body("/probe/contact-minimal"));
    }

    @Test
    @DisplayName("CampaignResponse: nested schedule map, list of maps, enums-as-strings, primitives")
    void campaignResponse() throws Exception {
        GoldenJson.assertMatches("rest/campaign-response.json", body("/probe/campaign"));
    }

    @Test
    @DisplayName("AgentReportRow list: LocalDate as yyyy-MM-dd string, not as [y,m,d] array; null channel omitted")
    void agentReportRows() throws Exception {
        GoldenJson.assertMatches("rest/agent-report-rows.json", body("/probe/agent-report"));
    }

    @Test
    @DisplayName("RFC 7807 validation-failed (HTTP 422): type, title, detail, status, instance, errors; timestamp is ISO")
    void validationFailedProblemDetail() throws Exception {
        MvcResult result = mockMvc.perform(post("/probe/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"password\":\"short\"}"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
        // timestamp = Instant.now() (dynamic): only its ISO-8601 STRING shape is pinned, not the value
        GoldenJson.assertMatchesWithDynamic("rest/problem-validation-failed.json",
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), "timestamp", ISO_INSTANT);
    }

    @Test
    @DisplayName("malformed JSON body: 400 with an application/problem+json body")
    void malformedBodyStatus() throws Exception {
        MvcResult result = mockMvc.perform(post("/probe/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
    }
}
