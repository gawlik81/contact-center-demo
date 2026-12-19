package com.contactcenter.api.telephony;

import com.contactcenter.domain.telephony.CallEvent;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-386: X-Webhook-Secret verification of {@code POST /api/telephony/webhook} (standalone MockMvc). */
@DisplayName("TelephonyWebhookController - X-Webhook-Secret (BE-386)")
class TelephonyWebhookControllerTest {

    private static final String OWN_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String HEADER = "X-Webhook-Secret";

    private TelephonyEventPublisher publisher;
    private TelephonyWebhookController controller;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        publisher = mock(TelephonyEventPublisher.class);
        controller = new TelephonyWebhookController(publisher);
        ReflectionTestUtils.setField(controller, "webhookSecret", OWN_SECRET);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private String body() {
        return "{\"eventType\":\"CALL_INCOMING\",\"callId\":\"call-1\",\"tenantId\":\"" + UUID.randomUUID() + "\"}";
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(String header) {
        var req = post("/api/telephony/webhook").contentType(MediaType.APPLICATION_JSON).content(body());
        return header == null ? req : req.header(HEADER, header);
    }

    @Test
    @DisplayName("missing header -> 401, nothing published")
    void missingHeader() throws Exception {
        mvc.perform(request(null)).andExpect(status().isUnauthorized());
        verify(publisher, never()).publish(any());
    }

    @Test
    @DisplayName("wrong secret -> 401")
    void wrongSecret() throws Exception {
        mvc.perform(request(OWN_SECRET.substring(1) + "x")).andExpect(status().isUnauthorized());
        verify(publisher, never()).publish(any());
    }

    @Test
    @DisplayName("public default dev-secret is rejected when the configured secret is an own value")
    void publicDefaultRejected() throws Exception {
        mvc.perform(request("dev-secret")).andExpect(status().isUnauthorized());
        verify(publisher, never()).publish(any());
    }

    @Test
    @DisplayName("blank configured secret rejects everything, including a blank header")
    void blankConfiguredSecretRejectsAll() throws Exception {
        ReflectionTestUtils.setField(controller, "webhookSecret", "");
        mvc.perform(request("dev-secret")).andExpect(status().isUnauthorized());
        mvc.perform(request("")).andExpect(status().isUnauthorized());
        mvc.perform(request(" ")).andExpect(status().isUnauthorized());
        verify(publisher, never()).publish(any());
    }

    @Test
    @DisplayName("correct secret -> 204 and the event is published")
    void correctSecretAccepted() throws Exception {
        mvc.perform(request(OWN_SECRET)).andExpect(status().isNoContent());
        verify(publisher).publish(any(CallEvent.class));
    }

    @Test
    @DisplayName("surrounding whitespace is ignored on both sides (same as the prod guard)")
    void whitespaceIgnored() throws Exception {
        mvc.perform(request("  " + OWN_SECRET + "\n")).andExpect(status().isNoContent());
        ReflectionTestUtils.setField(controller, "webhookSecret", OWN_SECRET + "\n");
        mvc.perform(request(OWN_SECRET)).andExpect(status().isNoContent());
    }
}
