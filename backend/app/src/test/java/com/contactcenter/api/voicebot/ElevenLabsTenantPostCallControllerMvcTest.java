package com.contactcenter.api.voicebot;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.contactcenter.domain.voicebot.VoicebotWebhookAuthenticator;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPostCallService;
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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Through the real security chain (no request carries a JWT) and the real authenticator; only the configuration
 * provider and the post-call service are mocks. {@code voicebot.platform.enabled=false}: the route must serve anyway.
 */
@WebMvcTest(controllers = ElevenLabsTenantPostCallController.class, properties = "voicebot.platform.enabled=false")
@Import({ElevenLabsTenantPostCallController.class, VoicebotWebhookAuthenticator.class, SecurityConfig.class,
        PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class, UserDetailsServiceImpl.class,
        UnauthorizedEntryPoint.class})
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("ElevenLabs post-call per tenant: podpis sekretem tenanta, brak wyroczni (BE-326)")
class ElevenLabsTenantPostCallControllerMvcTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static final String SECRET_A = "wsec_tenant_a_secret";
    private static final String SECRET_B = "wsec_tenant_b_secret";
    private static final byte[] BODY =
            "{\"type\":\"post_call_transcription\",\"text\":\"zażółć tajne\"}".getBytes(StandardCharsets.UTF_8);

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
    private ElevenLabsPostCallService postCallService;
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
        register(TENANT_A, true, SECRET_A);
        register(TENANT_B, true, SECRET_B);
    }

    private void register(UUID tenant, boolean enabled, String webhookSecret) {
        when(configProvider.find(tenant)).thenReturn(Optional.of(new VoicebotRuntimeConfig(tenant,
                VoicebotProviderType.ELEVENLABS, VoicebotRegion.US, enabled, "agent_1", "api-key", webhookSecret,
                new byte[32], Instant.now(), null, null, null, 1L)));
    }

    private static String sign(String secret, long timestamp, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v0=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    private ResultActions call(Object tenant, String header, byte[] body) throws Exception {
        var request = post("/api/webhooks/elevenlabs/post-call/{t}", tenant)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (header != null) {
            request.header(ElevenLabsTenantPostCallController.SIGNATURE_HEADER, header);
        }
        return mockMvc.perform(request);
    }

    private ResultActions callSigned(Object tenant, String secret, byte[] body) throws Exception {
        return call(tenant, sign(secret, Instant.now().getEpochSecond(), body), body);
    }

    @Test
    @DisplayName("poprawny podpis sekretem tenanta: 200, dokladnie te bajty i tenant Z ADRESU w serwisie, transkrypt nie w logach")
    void accepted(CapturedOutput output) throws Exception {
        callSigned(TENANT_A, SECRET_A, BODY).andExpect(status().isOk());

        verify(postCallService).process(TENANT_A, BODY);
        assertThat(output.getAll()).doesNotContain("tajne").doesNotContain(SECRET_A);
    }

    @Test
    @DisplayName("podpis wygenerowany sekretem tenanta A nie przechodzi na adresie tenanta B")
    void secretOfAnotherTenant() throws Exception {
        callSigned(TENANT_B, SECRET_A, BODY).andExpect(status().isUnauthorized());
        callSigned(TENANT_B, SECRET_B, BODY).andExpect(status().isOk());

        verify(postCallService).process(TENANT_B, BODY);
    }

    @Test
    @DisplayName("brak, zly, przeterminowany (31 min), przyszly lub zniekształcony podpis: 401 i nic sie nie dzieje")
    void rejected() throws Exception {
        long now = Instant.now().getEpochSecond();

        call(TENANT_A, null, BODY).andExpect(status().isUnauthorized());
        call(TENANT_A, sign("wsec_wrong", now, BODY), BODY).andExpect(status().isUnauthorized());
        call(TENANT_A, sign(SECRET_A, now - 31 * 60, BODY), BODY).andExpect(status().isUnauthorized());
        call(TENANT_A, sign(SECRET_A, now + 6 * 60, BODY), BODY).andExpect(status().isUnauthorized());
        call(TENANT_A, sign(SECRET_A, now, "{}".getBytes(StandardCharsets.UTF_8)), BODY)
                .andExpect(status().isUnauthorized());
        for (String malformed : new String[]{"garbage", "t=abc,v0=00", "t=" + now, "v0=00", "t=" + now + ",v0=",
                "t=" + now + ",v1=00", ",,"}) {
            call(TENANT_A, malformed, BODY).andExpect(status().isUnauthorized());
        }

        verifyNoInteractions(postCallService);
    }

    @Test
    @DisplayName("deklarowany Content-Length ponad limit: 413 od razu, bez zapytania o tenanta i bez czytania, dla kazdego naglowka")
    void declaredOversizedContentLength() throws Exception {
        byte[] oversized = new byte[ElevenLabsTenantPostCallController.MAX_BODY_BYTES + 1];

        call(TENANT_A, null, oversized).andExpect(status().is(413));
        call(TENANT_A, "garbage", oversized).andExpect(status().is(413));
        call("not-a-uuid", null, oversized).andExpect(status().is(413));

        verifyNoInteractions(postCallService, configProvider);
    }

    @Test
    @DisplayName("naglowek wykluczajacy zadanie: 401 przed czytaniem body (mieszczace sie body)")
    void rejectedByHeaderAlone() throws Exception {
        call(TENANT_A, null, BODY).andExpect(status().isUnauthorized());
        call(TENANT_A, "garbage", BODY).andExpect(status().isUnauthorized());
        call(TENANT_A, sign(SECRET_A, Instant.now().getEpochSecond() - 31 * 60, BODY), BODY)
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(postCallService);
    }

    @Test
    @DisplayName("nieistniejacy tenant, zly format id i konfiguracja usunieta: dokladnie jak zly podpis (401, puste cialo)")
    void unknownTenantLooksLikeABadSignature() throws Exception {
        UUID unknown = UUID.randomUUID();
        when(configProvider.find(unknown)).thenReturn(Optional.empty());

        for (Object tenant : new Object[]{unknown, "not-a-uuid", "0".repeat(36)}) {
            callSigned(tenant, SECRET_A, BODY).andExpect(status().isUnauthorized()).andExpect(content().string(""));
            call(tenant, null, BODY).andExpect(status().isUnauthorized()).andExpect(content().string(""));
        }
        // the same bytes for an existing tenant with a wrong signature
        callSigned(TENANT_A, "wsec_wrong", BODY).andExpect(status().isUnauthorized()).andExpect(content().string(""));

        verifyNoInteractions(postCallService);
    }

    @Test
    @DisplayName("istniejaca konfiguracja bez sekretu webhooka: 503 (tylko tu); wylaczona konfiguracja przyjmuje spozniona dostawe")
    void noSecretAndDisabled() throws Exception {
        UUID noSecret = UUID.randomUUID();
        UUID disabled = UUID.randomUUID();
        register(noSecret, true, null);
        register(disabled, false, SECRET_A);

        callSigned(noSecret, SECRET_A, BODY).andExpect(status().isServiceUnavailable());
        callSigned(disabled, SECRET_A, BODY).andExpect(status().isOk());

        verify(postCallService).process(disabled, BODY);
    }

    @Test
    @DisplayName("body na limicie przechodzi, powyzej: 413 (po poprawnym naglowku)")
    void limit() throws Exception {
        callSigned(TENANT_A, SECRET_A, new byte[ElevenLabsTenantPostCallController.MAX_BODY_BYTES])
                .andExpect(status().isOk());
        callSigned(TENANT_A, SECRET_A, new byte[ElevenLabsTenantPostCallController.MAX_BODY_BYTES + 1])
                .andExpect(status().is(413));

        verify(postCallService).process(any(UUID.class), any());
    }

    @Test
    @DisplayName("blad zapisu: 500 bez tresci wyjatku w logu")
    void failure(CapturedOutput output) throws Exception {
        doThrow(new IllegalStateException("tajne w SQL")).when(postCallService).process(any(UUID.class), any());

        callSigned(TENANT_A, SECRET_A, BODY).andExpect(status().isInternalServerError());

        assertThat(output.getAll()).doesNotContain("tajne");
    }

    @Test
    @DisplayName("w logu odrzucenia tylko przyczyna: bez sekretu, podpisu i tresci")
    void noSecretsInLogs(CapturedOutput output) throws Exception {
        callSigned(TENANT_A, "wsec_wrong_secret", BODY).andExpect(status().isUnauthorized());

        assertThat(output.getAll())
                .doesNotContain("wsec_wrong_secret").doesNotContain(SECRET_A).doesNotContain("tajne");
    }

    @Test
    @DisplayName("trasa poza przelacznikiem awaryjnym: kontroler bez @Conditional (testy wyzej dzialaja z voicebot.platform.enabled=false)")
    void notBehindTheKillSwitch() {
        assertThat(ElevenLabsTenantPostCallController.class.getAnnotations())
                .noneMatch(a -> a.annotationType().isAnnotationPresent(Conditional.class)
                        || a.annotationType().getSimpleName().startsWith("ConditionalOn"));
    }
}
