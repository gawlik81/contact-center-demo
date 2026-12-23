package com.contactcenter.api.telephony;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.PushCredentialException;
import com.contactcenter.domain.exception.PushCredentialException.Code;
import com.contactcenter.domain.mobiledevice.MobileVoiceTokenService;
import com.contactcenter.domain.mobiledevice.MobileVoiceTokenService.IssuedToken;
import com.contactcenter.security.JwtParser;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** BE-352: HTTP contract of {@link MobileVoiceTokenController}. */
@WebMvcTest(controllers = MobileVoiceTokenController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = MobileVoiceTokenControllerMvcTest.MinimalBootConfig.class)
@DisplayName("MobileVoiceTokenController (BE-352)")
class MobileVoiceTokenControllerMvcTest {

    @Configuration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({MobileVoiceTokenController.class, GlobalExceptionHandler.class})
    static class MinimalBootConfig {
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID INSTALLATION = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID SID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String URL = "/api/telephony/voice-token/mobile";
    private static final String BODY = "{\"installationId\":\"" + INSTALLATION + "\",\"platform\":\"ANDROID\"}";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private MobileVoiceTokenService service;
    @MockitoBean private JwtParser jwtParser;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        TenantContext.setUserId(USER);
        TenantContext.setUserRole("AGENT");
        when(jwtParser.parseQuiet("tok")).thenReturn(new JwtParser.JwtClaims(TENANT, USER, "AGENT", "a@b",
                Instant.now().plusSeconds(60), Instant.now(), SID));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private org.springframework.test.web.servlet.ResultActions call(String body) throws Exception {
        return mockMvc.perform(post(URL).header("Authorization", "Bearer tok")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("200: kontrakt odpowiedzi, sid z access tokenu, Cache-Control: no-store")
    void issues() throws Exception {
        when(service.issue(TENANT, USER, SID, INSTALLATION, "ANDROID"))
                .thenReturn(new IssuedToken("jwt.value.sig", "agent_x_y", 3600, Instant.parse("2026-12-23T11:00:00Z")));

        call(BODY).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.token").value("jwt.value.sig"))
                .andExpect(jsonPath("$.identity").value("agent_x_y"))
                .andExpect(jsonPath("$.ttlSeconds").value(3600))
                .andExpect(jsonPath("$.expiresAt").value("2026-12-23T11:00:00Z"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("403: urządzenie nieaktywne / unieważnione / z innej sesji")
    void forbidden() throws Exception {
        when(service.issue(any(), any(), any(), any(), any())).thenThrow(new AccessDeniedException("no"));
        call(BODY).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("PUSH_NOT_CONFIGURED -> 409, TWILIO_APIKEY_MISSING -> 404 z kodem")
    void credentialErrors() throws Exception {
        when(service.issue(any(), any(), any(), any(), any()))
                .thenThrow(new PushCredentialException(Code.PUSH_NOT_CONFIGURED, "x"));
        call(BODY).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PUSH_NOT_CONFIGURED"));

        org.mockito.Mockito.doThrow(new PushCredentialException(Code.TWILIO_APIKEY_MISSING, "x"))
                .when(service).issue(any(), any(), any(), any(), any());
        call(BODY).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TWILIO_APIKEY_MISSING"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("422: nieobsługiwana platforma oraz brak pól")
    void validation() throws Exception {
        when(service.issue(any(), any(), any(), any(), any()))
                .thenThrow(new BusinessValidationException("platforma"));
        call("{\"installationId\":\"" + INSTALLATION + "\",\"platform\":\"IOS\"}")
                .andExpect(status().isUnprocessableEntity());
        call("{\"platform\":\"ANDROID\"}").andExpect(status().isUnprocessableEntity());
    }

    @Test
    @WithMockUser(roles = {"SUPERVISOR", "ADMIN"})
    @DisplayName("inne role niż AGENT: 403, serwis nietknięty")
    void otherRoles() throws Exception {
        call(BODY).andExpect(status().isForbidden());
        verify(service, never()).issue(any(), any(), any(), any(), any());
    }
}
