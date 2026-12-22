package com.contactcenter.api.voicebot;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.Outcome;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsHandoffContext;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPocProperties;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Through the real security chain: no request here carries a JWT. */
@WebMvcTest(controllers = ElevenLabsToolController.class, properties = {
        "elevenlabs.poc.enabled=true",
        "elevenlabs.poc.tenant-id=aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
        "elevenlabs.poc.agent-id=agent_1",
        "elevenlabs.poc.api-key=fake-api-key",
        "elevenlabs.poc.tool-secret=" + ElevenLabsToolControllerMvcTest.SECRET})
@Import({ElevenLabsToolController.class, SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class,
        TenantFilter.class, UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class})
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("ElevenLabs escalate - endpoint: uwierzytelnienie i dane wejsciowe (BE-306)")
class ElevenLabsToolControllerMvcTest {

    static final String SECRET = "tool-secret-0123456789abcdef0123456789";
    private static final String URL = "/api/webhooks/elevenlabs/tools/escalate";
    private static final String TOKEN = "session-token-value";
    private static final String BODY = "{\"session_token\":\"" + TOKEN + "\",\"reason\":\"powod\","
            + "\"summary\":\"streszczenie\",\"collected_data\":{\"numer\":\"12\",\"kwota\":1249.5,\"x\":null},"
            + "\"tenantId\":\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb\"}";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableConfigurationProperties(ElevenLabsPocProperties.class)
    static class MinimalBootConfig {
    }

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private ElevenLabsEscalationService escalationService;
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

    private ResultActions call(String secret, String body) throws Exception {
        var request = post(URL).contentType(MediaType.APPLICATION_JSON).content(body);
        if (secret != null) {
            request.header(ElevenLabsToolController.SECRET_HEADER, secret);
        }
        return mockMvc.perform(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "wrong", "tool-secret-0123456789abcdef012345678",
            "tool-secret-0123456789abcdef0123456789x"})
    @DisplayName("zly sekret: 401 i nic sie nie dzieje")
    void wrongSecret(String secret) throws Exception {
        call(secret, BODY).andExpect(status().isUnauthorized());

        verifyNoInteractions(escalationService);
    }

    @Test
    @DisplayName("brak sekretu: 401, takze dla blednego i zbyt duzego body")
    void missingSecret() throws Exception {
        call(null, BODY).andExpect(status().isUnauthorized());
        call(null, "x".repeat(100_000)).andExpect(status().isUnauthorized());

        verifyNoInteractions(escalationService);
    }

    @Test
    @DisplayName("poprawny sekret bez JWT dochodzi do kontrolera; dane przekazane, tenant z body ignorowany")
    void success(CapturedOutput output) throws Exception {
        when(escalationService.escalate(eq(TOKEN), any())).thenReturn(Outcome.TRANSFERRED);

        call(SECRET, BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("transferred"))
                .andExpect(jsonPath("$.retryAllowed").value(false))
                .andExpect(jsonPath("$.message").isNotEmpty());

        ArgumentCaptor<ElevenLabsHandoffContext> context = ArgumentCaptor.forClass(ElevenLabsHandoffContext.class);
        verify(escalationService).escalate(eq(TOKEN), context.capture());
        assertThat(context.getValue()).isEqualTo(new ElevenLabsHandoffContext(
                "powod", "streszczenie", Map.of("numer", "12", "kwota", "1249.5")));
        assertThat(output.getAll()).doesNotContain(TOKEN).doesNotContain(SECRET);
    }

    @ParameterizedTest
    @CsvSource({"FAILED_RETRYABLE, failed, true", "FAILED, failed, false", "IN_PROGRESS, in_progress, true",
            "UNCONFIRMED, unconfirmed, true"})
    @DisplayName("niepowodzenie to HTTP 200 z instrukcja dla bota")
    void businessFailures(Outcome outcome, String expected, boolean retry) throws Exception {
        when(escalationService.escalate(any(), any())).thenReturn(outcome);

        call(SECRET, BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(expected))
                .andExpect(jsonPath("$.retryAllowed").value(retry))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    @DisplayName("nieznana sesja: 404")
    void unknownSession() throws Exception {
        when(escalationService.escalate(any(), any())).thenReturn(Outcome.UNKNOWN_SESSION);

        call(SECRET, BODY).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not json " + TOKEN, "[]", "{}", "{\"session_token\":\"  \"}",
            "{\"session_token\":\"" + TOKEN + "\""})
    @DisplayName("bledne body lub brak tokenu: 400 bez cytowania body w logu")
    void invalidBody(String body) throws Exception {
        call(SECRET, body).andExpect(status().isBadRequest());

        verifyNoInteractions(escalationService);
    }

    @Test
    @DisplayName("body ponad limit: 413")
    void oversized() throws Exception {
        String body = "{\"session_token\":\"t\",\"summary\":\"" + "a".repeat(40_000) + "\"}";

        call(SECRET, body).andExpect(status().is(413));

        verifyNoInteractions(escalationService);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "\"{\\\"numer\\\":\\\"7\\\"}\" | numer | 7",
            "\"zwykly tekst\" | notatka | zwykly tekst"})
    @DisplayName("collected_data jako tekst: obiekt JSON jest czytany, inny tekst trafia pod 'notatka'")
    void collectedDataAsString(String json, String key, String value) throws Exception {
        when(escalationService.escalate(any(), any())).thenReturn(Outcome.TRANSFERRED);

        call(SECRET, "{\"session_token\":\"t\",\"collected_data\":" + json + "}").andExpect(status().isOk());

        ArgumentCaptor<ElevenLabsHandoffContext> context = ArgumentCaptor.forClass(ElevenLabsHandoffContext.class);
        verify(escalationService).escalate(eq("t"), context.capture());
        assertThat(context.getValue().collectedData()).containsExactly(Map.entry(key, value));
    }
}
