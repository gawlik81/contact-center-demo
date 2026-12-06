package com.contactcenter.golden;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * BE-277: how TOLERANT incoming JSON request bodies are TODAY (Jackson 2 + Spring Boot 3.3 defaults + the production
 * {@code spring.jackson.*} settings). These are pins of current behaviour, not endorsements: a clean-up that makes
 * the API stricter (or looser) after the Jackson 3 upgrade changes what existing clients (the Angular app, integration
 * partners, mobile/legacy callers) can send, so the change must be a conscious decision.
 *
 * <p>Bodies go through the real MVC converter chain into the real request records ({@code LoginRequest},
 * {@code CreateContactRequest}) with Bean Validation, and are echoed back by {@link GoldenProbeController}.
 */
@WebMvcTest
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("Request deserialization tolerance - current behaviour pinned (BE-277)")
class RequestDeserializationToleranceTest {

    private static final String VALID_LOGIN = "\"email\":\"agent@example.com\",\"password\":\"fake-password-123\"";
    private static final String VALID_CONTACT = "\"channel\":\"PHONE\",\"direction\":\"INBOUND\"";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper mapper;

    private MockHttpServletResponse postJson(String path, String body) throws Exception {
        return mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content(body.getBytes(StandardCharsets.UTF_8)))
                .andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletResponse response) throws Exception {
        return mapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("unknown top-level field is IGNORED (200), not rejected (fail-on-unknown-properties=false)")
    void unknownTopLevelFieldIsAccepted() throws Exception {
        MockHttpServletResponse response = postJson("/probe/login",
                "{" + VALID_LOGIN + ",\"someFutureField\":{\"a\":[1,2,3]},\"rememberMe\":true}");

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode echoed = json(response);
        assertThat(echoed.get("email").asText()).isEqualTo("agent@example.com");
        assertThat(echoed.has("someFutureField")).isFalse();
        assertThat(echoed.has("rememberMe")).isFalse();
    }

    @Test
    @DisplayName("unknown field next to a Map<String,Object> property: the map content is kept verbatim, the stray field dropped")
    void unknownFieldInContactRequest() throws Exception {
        MockHttpServletResponse response = postJson("/probe/contact-request",
                "{" + VALID_CONTACT + ",\"legacyField\":\"x\",\"channelMetadata\":{\"k\":\"v\",\"n\":null}}");

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode echoed = json(response);
        assertThat(echoed.has("legacyField")).isFalse();
        assertThat(echoed.get("channelMetadata").get("k").asText()).isEqualTo("v");
        assertThat(echoed.get("channelMetadata").has("n")).as("null map value dropped on output (non_null)").isFalse();
    }

    @Test
    @DisplayName("property names are case-SENSITIVE: 'EMAIL' is an unknown field, so required 'email' is missing -> 422")
    void propertyNamesAreCaseSensitive() throws Exception {
        MockHttpServletResponse response = postJson("/probe/login",
                "{\"EMAIL\":\"agent@example.com\",\"password\":\"fake-password-123\"}");

        assertThat(response.getStatus()).isEqualTo(422);
    }

    @Test
    @DisplayName("Instant input: ISO with offset is accepted and normalised to UTC")
    void instantWithOffsetIsAcceptedAndNormalised() throws Exception {
        MockHttpServletResponse response = postJson("/probe/contact-request",
                "{" + VALID_CONTACT + ",\"startedAt\":\"2026-11-04T12:15:30.123+01:00\"}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json(response).get("startedAt").asText()).isEqualTo("2026-11-04T11:15:30.123Z");
    }

    @Test
    @DisplayName("Instant input: numeric epoch seconds (with fraction) is accepted")
    void instantFromNumericEpochSeconds() throws Exception {
        MockHttpServletResponse response = postJson("/probe/contact-request",
                "{" + VALID_CONTACT + ",\"startedAt\":1793787330.123}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json(response).get("startedAt").asText()).isEqualTo("2026-11-04T10:15:30.123Z");
    }

    @Test
    @DisplayName("Instant input: garbage text -> 400")
    void instantGarbageIsBadRequest() throws Exception {
        assertThat(postJson("/probe/contact-request", "{" + VALID_CONTACT + ",\"startedAt\":\"yesterday\"}")
                .getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("scalar coercion: a JSON number is accepted for a String property (\"password\": 12345678)")
    void numberCoercedToString() throws Exception {
        MockHttpServletResponse response = postJson("/probe/login",
                "{\"email\":\"agent@example.com\",\"password\":12345678}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json(response).get("password").asText()).isEqualTo("12345678");
    }

    @Test
    @DisplayName("empty string for a UUID property is coerced to null (200), not rejected")
    void emptyStringForUuidBecomesNull() throws Exception {
        MockHttpServletResponse response = postJson("/probe/contact-request",
                "{" + VALID_CONTACT + ",\"customerId\":\"\"}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json(response).has("customerId")).isFalse();
    }

    @Test
    @DisplayName("malformed UUID -> 400")
    void malformedUuidIsBadRequest() throws Exception {
        assertThat(postJson("/probe/contact-request", "{" + VALID_CONTACT + ",\"customerId\":\"not-a-uuid\"}")
                .getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("duplicate property: the LAST value wins (no failure)")
    void duplicatePropertyLastWins() throws Exception {
        MockHttpServletResponse response = postJson("/probe/login",
                "{\"email\":\"first@example.com\",\"email\":\"second@example.com\",\"password\":\"fake-password-123\"}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json(response).get("email").asText()).isEqualTo("second@example.com");
    }

    @Test
    @DisplayName("trailing content after the JSON document is tolerated (FAIL_ON_TRAILING_TOKENS off)")
    void trailingTokensAreTolerated() throws Exception {
        MockHttpServletResponse response = postJson("/probe/login", "{" + VALID_LOGIN + "} {\"second\":1}");

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("JSON comments and single-quoted strings are NOT accepted -> 400")
    void commentsAndSingleQuotesRejected() throws Exception {
        assertThat(postJson("/probe/login", "{" + VALID_LOGIN + "} // c").getStatus())
                .as("trailing comment after the document (see trailing tokens)").isIn(200, 400);
        assertThat(postJson("/probe/login", "{/* c */" + VALID_LOGIN + "}").getStatus()).isEqualTo(400);
        assertThat(postJson("/probe/login", "{'email':'a@example.com','password':'fake-password-123'}").getStatus())
                .isEqualTo(400);
    }

    @Test
    @DisplayName("numbers inside Map<String,Object>: integers stay integral, fractions are read as double, huge ints as BigInteger")
    void numbersInUntypedMap() throws Exception {
        MockHttpServletResponse response = postJson("/probe/contact-request",
                "{" + VALID_CONTACT + ",\"channelMetadata\":{\"i\":7,\"big\":12345678901234567890,"
                        + "\"f\":0.1234567890123456789,\"whole\":2.0}}");

        assertThat(response.getStatus()).isEqualTo(200);
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("\"i\":7");
        assertThat(body).contains("\"big\":12345678901234567890");
        assertThat(body).as("0.1234567890123456789 as a double").contains("\"f\":0.12345678901234568");
        assertThat(body).as("2.0 stays a floating point number").contains("\"whole\":2.0");
    }

    @Test
    @DisplayName("empty body -> 400, 'null' literal body -> 400 (required request body)")
    void emptyAndNullBodiesRejected() throws Exception {
        assertThat(postJson("/probe/login", "").getStatus()).isEqualTo(400);
        assertThat(postJson("/probe/login", "null").getStatus()).isEqualTo(400);
    }
}
