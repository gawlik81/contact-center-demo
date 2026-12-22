package com.contactcenter.api.voicebot;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.contactcenter.domain.voicebot.VoicebotToolSecrets;
import com.contactcenter.domain.voicebot.VoicebotWebhookAuthenticator;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.Outcome;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.SaveOutcome;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsHandoffContext;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Through the real security chain (no request carries a JWT) and the real authenticator; only the configuration
 * provider and the escalation service are mocks. {@code voicebot.platform.enabled=false}: the route must serve anyway.
 */
@WebMvcTest(controllers = ElevenLabsTenantToolController.class, properties = "voicebot.platform.enabled=false")
@Import({ElevenLabsTenantToolController.class, VoicebotWebhookAuthenticator.class, SecurityConfig.class,
        PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class, UserDetailsServiceImpl.class,
        UnauthorizedEntryPoint.class})
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("ElevenLabs escalate per tenant: uwierzytelnienie, kolejnosc, brak wyroczni (BE-325)")
class ElevenLabsTenantToolControllerMvcTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final String SECRET_A = VoicebotToolSecrets.generate();
    private static final String SECRET_B = VoicebotToolSecrets.generate();
    private static final String OLD_SECRET_A = VoicebotToolSecrets.generate();
    private static final String TOKEN = "session-token-value";
    private static final String BODY = "{\"session_token\":\"" + TOKEN + "\",\"reason\":\"powod\"}";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
        @org.springframework.context.annotation.Bean
        io.micrometer.core.instrument.simple.SimpleMeterRegistry meterRegistry() {
            return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private VoicebotConfigProvider configProvider;
    @MockitoBean
    private com.contactcenter.domain.voicebot.VoicebotKnownTenants knownTenants;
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

    @BeforeEach
    void setUp() {
        register(TENANT_A, true, SECRET_A, null, null);
        register(TENANT_B, true, SECRET_B, null, null);
    }

    private void register(UUID tenant, boolean enabled, String secret, String previous, Instant previousUntil) {
        when(configProvider.find(tenant)).thenReturn(Optional.of(new VoicebotRuntimeConfig(tenant,
                VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, enabled, "agent_1", "api-key", "wsec",
                secret == null ? null : VoicebotToolSecrets.sha256(secret), Instant.now().minusSeconds(60),
                previous == null ? null : VoicebotToolSecrets.sha256(previous), previousUntil, null, 1L)));
    }

    private ResultActions call(Object tenant, String secret, String body) throws Exception {
        var request = post("/api/webhooks/elevenlabs/tools/{t}/escalate", tenant)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (secret != null) {
            request.header(ElevenLabsTenantToolController.SECRET_HEADER, secret);
        }
        return mockMvc.perform(request);
    }

    @Test
    @DisplayName("poprawny sekret tenanta bez JWT: 200, sesja sprawdzana wzgledem tenanta Z ADRESU, kontekst do serwisu")
    void success(CapturedOutput output) throws Exception {
        when(escalationService.escalate(eq(TENANT_A), eq(TOKEN), any())).thenReturn(Outcome.TRANSFERRED);

        call(TENANT_A, SECRET_A, BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("transferred"));

        verify(escalationService).escalate(eq(TENANT_A), eq(TOKEN),
                eq(new ElevenLabsHandoffContext("powod", null, java.util.Map.of())));
        assertThat(output.getAll()).doesNotContain(TOKEN).doesNotContain(SECRET_A);
    }

    @Test
    @DisplayName("token sesji tenanta A na adresie tenanta B z sekretem B: serwis odrzuca (UNKNOWN_SESSION -> 404, tak samo jak nieznany token)")
    void foreignSessionTokenIsRejectedByTheService() throws Exception {
        when(escalationService.escalate(eq(TENANT_B), eq(TOKEN), any())).thenReturn(Outcome.UNKNOWN_SESSION);

        call(TENANT_B, SECRET_B, BODY).andExpect(status().isNotFound());

        verify(escalationService).escalate(eq(TENANT_B), eq(TOKEN), any());
    }

    @Test
    @DisplayName("sekret tenanta A na adresie tenanta B: 401, serwis nietkniety")
    void secretOfAnotherTenant() throws Exception {
        call(TENANT_B, SECRET_A, BODY).andExpect(status().isUnauthorized());

        verifyNoInteractions(escalationService);
    }

    @Test
    @DisplayName("okno rotacji: poprzedni sekret dziala do konca okna, po oknie 401")
    void rotationWindow() throws Exception {
        when(escalationService.escalate(eq(TENANT_A), eq(TOKEN), any())).thenReturn(Outcome.TRANSFERRED);
        register(TENANT_A, true, SECRET_A, OLD_SECRET_A, Instant.now().plus(Duration.ofHours(1)));
        call(TENANT_A, OLD_SECRET_A, BODY).andExpect(status().isOk());
        call(TENANT_A, SECRET_A, BODY).andExpect(status().isOk());

        register(TENANT_A, true, SECRET_A, OLD_SECRET_A, Instant.now().minusSeconds(1));
        call(TENANT_A, OLD_SECRET_A, BODY).andExpect(status().isUnauthorized());
        call(TENANT_A, SECRET_A, BODY).andExpect(status().isOk());
    }

    @Test
    @DisplayName("401 identyczny (status, naglowki, puste ciało) dla nieistniejacego, wylaczonego, bez sekretu i istniejacego tenanta; body nieczytane")
    void uniformUnauthorized() throws Exception {
        UUID unknown = UUID.randomUUID();
        UUID noSecret = UUID.randomUUID();
        when(configProvider.find(unknown)).thenReturn(Optional.empty());
        register(noSecret, true, null, null, null);
        String oversized = "x".repeat(100_000);

        for (Object tenant : new Object[]{unknown, noSecret, TENANT_A, "not-a-uuid", "0".repeat(36)}) {
            for (String secret : new String[]{null, "", "wrong", SECRET_A + "x", SECRET_B}) {
                String effective = tenant == TENANT_A && SECRET_A.equals(secret) ? "wrong" : secret;
                call(tenant, effective, oversized)
                        .andExpect(status().isUnauthorized())
                        .andExpect(content().string(""));
            }
            // the right secret of a different tenant never helps either
            call(tenant, tenant == TENANT_A ? SECRET_B : SECRET_A, BODY)
                    .andExpect(status().isUnauthorized()).andExpect(content().string(""));
        }
        verifyNoInteractions(escalationService);
    }

    @Test
    @DisplayName("wylaczona konfiguracja: poprawny sekret dziala (rozmowa w toku), zly sekret -> jednolite 401")
    void disabledConfiguration() throws Exception {
        UUID disabled = UUID.randomUUID();
        register(disabled, false, SECRET_A, null, null);
        when(escalationService.escalate(eq(disabled), eq(TOKEN), any())).thenReturn(Outcome.TRANSFERRED);

        call(disabled, SECRET_A, BODY).andExpect(status().isOk());
        call(disabled, "wrong", BODY).andExpect(status().isUnauthorized()).andExpect(content().string(""));
    }

    @Test
    @DisplayName("body czytane po uwierzytelnieniu: na limicie ok, powyzej 413; zle body = 400")
    void bodyLimitAfterAuthentication() throws Exception {
        when(escalationService.escalate(eq(TENANT_A), any(), any())).thenReturn(Outcome.TRANSFERRED);
        String padded = "{\"session_token\":\"t\",\"summary\":\"";
        String atLimit = padded + "x".repeat(32 * 1024 - padded.length() - 2) + "\"}";
        assertThat(atLimit.length()).isEqualTo(32 * 1024);

        call(TENANT_A, SECRET_A, atLimit).andExpect(status().isOk());
        call(TENANT_A, SECRET_A, atLimit + " ").andExpect(status().is(413));
        call(TENANT_A, SECRET_A, "[1,2").andExpect(status().isBadRequest());
        call(TENANT_A, SECRET_A, "{\"reason\":\"x\"}").andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrong-secret-value-in-log", "another-wrong"})
    @DisplayName("w logu tylko przyczyna: bez sekretu, tokenu i tenanta z adresu")
    void noSecretsInLogs(String wrong, CapturedOutput output) throws Exception {
        call(TENANT_A, wrong, BODY).andExpect(status().isUnauthorized());

        assertThat(output.getAll())
                .doesNotContain(wrong).doesNotContain(TOKEN).doesNotContain(SECRET_A);
    }

    private ResultActions save(Object tenant, String secret, String body) throws Exception {
        var request = post("/api/webhooks/elevenlabs/tools/{t}/save-data", tenant)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (secret != null) {
            request.header(ElevenLabsTenantToolController.SECRET_HEADER, secret);
        }
        return mockMvc.perform(request);
    }

    private static final String SAVE_BODY =
            "{\"session_token\":\"" + TOKEN + "\",\"collected_data\":{\"Numer\":\"WARTOSC-338\"}}";

    @Test
    @DisplayName("BE-338 save-data: 200 saved bez JWT, tenant Z ADRESU i collected_data do serwisu, bez wartosci w logu")
    void saveDataSuccess(CapturedOutput output) throws Exception {
        when(escalationService.saveData(eq(TENANT_A), eq(TOKEN), any())).thenReturn(SaveOutcome.SAVED);

        save(TENANT_A, SECRET_A, SAVE_BODY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("saved"))
                .andExpect(jsonPath("$.retryAllowed").value(false));

        verify(escalationService).saveData(eq(TENANT_A), eq(TOKEN),
                eq(new ElevenLabsHandoffContext(null, null, java.util.Map.of("Numer", "WARTOSC-338"))));
        verify(escalationService, never()).escalate(any(), any(), any());
        assertThat(output.getAll()).doesNotContain("WARTOSC-338").doesNotContain(TOKEN).doesNotContain(SECRET_A);
    }

    @ParameterizedTest
    @CsvSource({"PARTIAL,200,partial,false", "NO_DATA,200,ignored,false", "TOO_LATE,200,ignored,false", "FAILED,200,failed,true"})
    @DisplayName("BE-338 save-data: wyniki biznesowe jako HTTP 200 z krotka odpowiedzia")
    void saveDataOutcomes(SaveOutcome outcome, int code, String answer, boolean retry) throws Exception {
        when(escalationService.saveData(eq(TENANT_A), eq(TOKEN), any())).thenReturn(outcome);

        save(TENANT_A, SECRET_A, SAVE_BODY)
                .andExpect(status().is(code))
                .andExpect(jsonPath("$.status").value(answer))
                .andExpect(jsonPath("$.retryAllowed").value(retry));
    }

    @Test
    @DisplayName("BE-338 save-data: sesja innego tenanta jak nieznana (404)")
    void saveDataUnknownSession() throws Exception {
        when(escalationService.saveData(eq(TENANT_B), eq(TOKEN), any())).thenReturn(SaveOutcome.UNKNOWN_SESSION);

        save(TENANT_B, SECRET_B, SAVE_BODY).andExpect(status().isNotFound()).andExpect(content().string(""));
    }

    @Test
    @DisplayName("BE-338 save-data: zly sekret, nieznany tenant i brak konfiguracji = identyczne puste 401, body nieczytane")
    void saveDataUniformUnauthorized() throws Exception {
        UUID unknown = UUID.randomUUID();
        UUID noSecret = UUID.randomUUID();
        when(configProvider.find(unknown)).thenReturn(Optional.empty());
        register(noSecret, true, null, null, null);
        String oversized = "x".repeat(100_000);

        for (Object tenant : new Object[]{unknown, noSecret, "not-a-uuid"}) {
            save(tenant, SECRET_A, oversized).andExpect(status().isUnauthorized()).andExpect(content().string(""));
        }
        for (String secret : new String[]{null, "", "wrong", SECRET_B}) {
            save(TENANT_A, secret, oversized).andExpect(status().isUnauthorized()).andExpect(content().string(""));
        }
        verifyNoInteractions(escalationService);
    }

    @Test
    @DisplayName("BE-338 save-data: limit 32 KB (413), zle body i brak session_token (400)")
    void saveDataBodyLimits() throws Exception {
        String padded = "{\"session_token\":\"t\",\"collected_data\":\"";
        String atLimit = padded + "x".repeat(32 * 1024 - padded.length() - 2) + "\"}";
        when(escalationService.saveData(eq(TENANT_A), any(), any())).thenReturn(SaveOutcome.SAVED);

        save(TENANT_A, SECRET_A, atLimit).andExpect(status().isOk());
        save(TENANT_A, SECRET_A, atLimit + " ").andExpect(status().is(413));
        save(TENANT_A, SECRET_A, "[1,2").andExpect(status().isBadRequest());
        save(TENANT_A, SECRET_A, "{\"collected_data\":{}}").andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("trasa poza przelacznikiem awaryjnym: kontroler bez @Conditional, a test wyzej dziala z voicebot.platform.enabled=false")
    void notBehindTheKillSwitch() {
        assertThat(ElevenLabsTenantToolController.class.getAnnotations())
                .noneMatch(a -> a.annotationType().isAnnotationPresent(Conditional.class)
                        || a.annotationType().getSimpleName().startsWith("ConditionalOn"));
    }
}
