package com.contactcenter.api.voicebot;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPocProperties;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsPostCallService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsWebhookSignature;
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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Through the real security chain: no request here carries a JWT. */
@WebMvcTest(controllers = ElevenLabsPostCallController.class, properties = {
        "elevenlabs.poc.enabled=true",
        "elevenlabs.poc.tenant-id=aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
        "elevenlabs.poc.agent-id=agent_1",
        "elevenlabs.poc.api-key=fake-api-key",
        "elevenlabs.poc.tool-secret=tool-secret-0123456789abcdef0123456789",
        "elevenlabs.poc.webhook-secret=" + ElevenLabsPostCallControllerMvcTest.SECRET})
@Import({ElevenLabsPostCallController.class, ElevenLabsWebhookSignature.class, SecurityConfig.class,
        PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class, UserDetailsServiceImpl.class,
        UnauthorizedEntryPoint.class})
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("ElevenLabs post-call - endpoint: podpis i limit (BE-307)")
class ElevenLabsPostCallControllerMvcTest {

    static final String SECRET = "wsec_test_secret";
    private static final String BODY = "{\"type\":\"post_call_transcription\",\"text\":\"zażółć tajne\"}";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableConfigurationProperties(ElevenLabsPocProperties.class)
    static class MinimalBootConfig {
    }

    @Autowired
    private MockMvc mockMvc;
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

    private static String sign(String secret, long timestamp, byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v0=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    private ResultActions call(String header, byte[] body) throws Exception {
        var request = post(ElevenLabsPostCallController.PATH).contentType(MediaType.APPLICATION_JSON).content(body);
        if (header != null) {
            request.header(ElevenLabsPostCallController.SIGNATURE_HEADER, header);
        }
        return mockMvc.perform(request);
    }

    private ResultActions callSigned(byte[] body) throws Exception {
        return call(sign(SECRET, Instant.now().getEpochSecond(), body), body);
    }

    @Test
    @DisplayName("poprawny podpis: 200 i dokladnie te same bajty trafiaja do serwisu")
    void accepted(CapturedOutput output) throws Exception {
        byte[] body = BODY.getBytes(StandardCharsets.UTF_8);

        callSigned(body).andExpect(status().isOk());

        verify(postCallService).process(body);
        assertThat(output.getAll()).doesNotContain("tajne").doesNotContain(SECRET);
    }

    @Test
    @DisplayName("brak, zly lub przeterminowany podpis: 401 i nic sie nie dzieje")
    void rejected() throws Exception {
        byte[] body = BODY.getBytes(StandardCharsets.UTF_8);
        long now = Instant.now().getEpochSecond();

        call(null, body).andExpect(status().isUnauthorized());
        call(sign("wsec_wrong", now, body), body).andExpect(status().isUnauthorized());
        call(sign(SECRET, now - 31 * 60, body), body).andExpect(status().isUnauthorized());
        call(sign(SECRET, now, "{}".getBytes(StandardCharsets.UTF_8)), body).andExpect(status().isUnauthorized());

        verifyNoInteractions(postCallService);
    }

    @Test
    @DisplayName("naglowek wykluczajacy zadanie: 401 przed czytaniem body (duze body nie daje 413)")
    void rejectedByHeaderAlone() throws Exception {
        byte[] oversized = new byte[ElevenLabsPostCallController.MAX_BODY_BYTES + 1];

        call(null, oversized).andExpect(status().isUnauthorized());
        call("garbage", oversized).andExpect(status().isUnauthorized());
        call(sign(SECRET, Instant.now().getEpochSecond() - 31 * 60, oversized), oversized)
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(postCallService);
    }

    @Test
    @DisplayName("body na limicie przechodzi, powyzej: 413")
    void limit() throws Exception {
        callSigned(new byte[ElevenLabsPostCallController.MAX_BODY_BYTES]).andExpect(status().isOk());
        callSigned(new byte[ElevenLabsPostCallController.MAX_BODY_BYTES + 1]).andExpect(status().is(413));

        verify(postCallService).process(any());
    }

    @Test
    @DisplayName("blad zapisu: 500 bez tresci wyjatku w logu")
    void failure(CapturedOutput output) throws Exception {
        doThrow(new IllegalStateException("tajne w SQL")).when(postCallService).process(any());

        callSigned(BODY.getBytes(StandardCharsets.UTF_8)).andExpect(status().isInternalServerError());

        assertThat(output.getAll()).doesNotContain("tajne");
    }
}
