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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;


import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ElevenLabsPostCallController.class, properties = {
        "elevenlabs.poc.enabled=true",
        "elevenlabs.poc.tenant-id=aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
        "elevenlabs.poc.agent-id=agent_1",
        "elevenlabs.poc.api-key=fake-api-key",
        "elevenlabs.poc.tool-secret=tool-secret-0123456789abcdef0123456789"})
@Import({ElevenLabsPostCallController.class, ElevenLabsWebhookSignature.class, SecurityConfig.class,
        PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class, UserDetailsServiceImpl.class,
        UnauthorizedEntryPoint.class})
@DisplayName("ElevenLabs post-call bez ELEVENLABS_WEBHOOK_SECRET (BE-307)")
class ElevenLabsPostCallWithoutSecretMvcTest {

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

    @Test
    @DisplayName("aplikacja startuje, a dostawa jest odrzucana (503)")
    void rejects() throws Exception {
        mockMvc.perform(post(ElevenLabsPostCallController.PATH).contentType(MediaType.APPLICATION_JSON)
                        .header(ElevenLabsPostCallController.SIGNATURE_HEADER, "t=1,v0=00").content("{}"))
                .andExpect(status().isServiceUnavailable());

        verifyNoInteractions(postCallService);
    }
}
