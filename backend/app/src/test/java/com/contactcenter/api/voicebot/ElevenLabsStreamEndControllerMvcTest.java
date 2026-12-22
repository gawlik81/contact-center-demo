package com.contactcenter.api.voicebot;

import com.contactcenter.api.telephony.TwilioWebhookSignatureVerifier;
import com.contactcenter.api.telephony.TwilioWebhookSignatureVerifier.SignedBy;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsStreamEndService;
import com.contactcenter.security.JwtAuthFilter;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.PasswordEncoderConfig;
import com.contactcenter.security.SecurityConfig;
import com.contactcenter.security.TenantFilter;
import com.contactcenter.security.TokenBlacklistService;
import com.contactcenter.security.TokenRevocationService;
import com.contactcenter.security.UnauthorizedEntryPoint;
import com.contactcenter.security.UnauthorizedMetrics;
import com.contactcenter.security.UserDetailsServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Through the real security chain: no request here carries a JWT. */
@WebMvcTest(controllers = ElevenLabsStreamEndController.class, properties = "elevenlabs.poc.enabled=true")
@Import({ElevenLabsStreamEndController.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class,
        TenantFilter.class, UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class})
@DisplayName("ElevenLabs - endpoint po zamknieciu strumienia: podpis Twilio (BE-308)")
class ElevenLabsStreamEndControllerMvcTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private ElevenLabsStreamEndService service;
    @MockitoBean
    private TwilioWebhookSignatureVerifier verifier;
    @MockitoBean
    private UnauthorizedMetrics unauthorizedMetrics;
    @MockitoBean
    private JwtParser jwtParser;
    @MockitoBean
    private TokenBlacklistService tokenBlacklistService;
    @MockitoBean
    private TokenRevocationService tokenRevocationService;
    @MockitoBean
    private TenantStatusGate tenantStatusGate;
    @MockitoBean
    private UserService userService;

    @MockitoBean
    private com.contactcenter.infrastructure.persistence.TenantGuc tenantGuc;

    private ResultActions streamEnded(String callSid) throws Exception {
        return mockMvc.perform(post("/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + TENANT)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("CallSid", callSid));
    }

    @Test
    @DisplayName("poprawny podpis: TwiML z serwisu")
    void signed() throws Exception {
        when(verifier.verify(any())).thenReturn(SignedBy.GLOBAL);
        when(service.twimlAfterStream(TENANT, CALL, 0, 0, 0L, false)).thenReturn("<Response><Hangup/></Response>");

        streamEnded(CALL).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andExpect(content().string("<Response><Hangup/></Response>"));
        verify(service).twimlAfterStream(TENANT, CALL, 0, 0, 0L, false);
    }

    @Test
    @DisplayName("BE-339: parametr session trafia do serwisu; brak, ujemny lub smieciowy = 0 / 400")
    void sessionParameter() throws Exception {
        when(verifier.verify(any())).thenReturn(SignedBy.GLOBAL);
        when(service.twimlAfterStream(TENANT, CALL, 2, 0, 0L, false)).thenReturn("<Response>two</Response>");
        when(service.twimlAfterStream(TENANT, CALL, 0, 0, 0L, false)).thenReturn("<Response>zero</Response>");

        mockMvc.perform(post("/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + TENANT + "&session=2")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("CallSid", CALL))
                .andExpect(content().string("<Response>two</Response>"));
        mockMvc.perform(post("/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + TENANT + "&session=-4")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("CallSid", CALL))
                .andExpect(content().string("<Response>zero</Response>"));
        mockMvc.perform(post("/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + TENANT + "&session=abc")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("CallSid", CALL))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("zly podpis, zly CallSid: 403 bez skutkow")
    void rejected() throws Exception {
        when(verifier.verify(any())).thenReturn(SignedBy.NONE);
        streamEnded(CALL).andExpect(status().isForbidden());

        when(verifier.verify(any())).thenReturn(SignedBy.GLOBAL);
        streamEnded("CAxyz").andExpect(status().isForbidden());

        verify(service, org.mockito.Mockito.never()).twimlAfterStream(
                any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    @DisplayName("BE-324: tenantId nie jest UUID: 400 z walidacji parametru (przed podpisem), bez skutkow w serwisie")
    void invalidTenantIdIsBadRequest() throws Exception {
        when(verifier.verify(any())).thenReturn(SignedBy.GLOBAL);

        mockMvc.perform(post("/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=not-a-uuid")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("CallSid", CALL))
                .andExpect(status().isBadRequest());

        org.mockito.Mockito.verifyNoInteractions(service);
    }
}
