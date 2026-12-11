package com.contactcenter.api.supervisor.voicebot;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.supervisor.voicebot.dto.ToolSecretRotationResponse;
import com.contactcenter.api.supervisor.voicebot.dto.VoicebotConfigResponse;
import com.contactcenter.domain.voicebot.VoicebotConfigConflictException;
import com.contactcenter.domain.voicebot.VoicebotConfigValidationException;
import com.contactcenter.domain.voicebot.VoicebotSecretRateLimitedException;
import com.contactcenter.domain.voicebot.VoicebotSecretService;
import com.contactcenter.infrastructure.config.WebMvcConfig;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-322: roles and REST contract of the secret endpoints. Method security is REAL ({@code @EnableMethodSecurity}, the
 * {@code @PreAuthorize("hasRole('ADMIN')")} of the controller) with the Spring security filters on; the service is a mock.
 */
@WebMvcTest(controllers = VoicebotSecretsController.class)
@AutoConfigureMockMvc
@DisplayName("BE-322: /api/supervisor/voicebot-config/*-secret - role i kontrakt REST")
class VoicebotSecretsControllerMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({VoicebotSecretsController.class, GlobalExceptionHandler.class, WebMvcConfig.class})
    static class MinimalBootConfig {
    }

    private static final String BASE = "/api/supervisor/voicebot-config";
    private static final String ROTATE = BASE + "/tool-secret/rotate";
    private static final String PREVIOUS = BASE + "/tool-secret/previous";
    private static final String WEBHOOK = BASE + "/webhook-secret";
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String WEBHOOK_SECRET = "wsec_MVC_PLAINTEXT_secret";

    @Autowired private MockMvc mockMvc;

    @MockitoBean private VoicebotSecretService service;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        TenantContext.setUserId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static VoicebotConfigResponse state() {
        return new VoicebotConfigResponse(true, true, false, "US", "agent_1", "●●●●●●●●", true, true,
                Instant.parse("2026-12-10T10:00:00Z"), true, null, true, null, 7L, Instant.parse("2026-12-10T10:00:00Z"),
                UUID.fromString("22222222-2222-2222-2222-222222222222"), "DISABLED", List.of(),
                "https://cc.example.com/api/webhooks/elevenlabs/tools/" + TENANT + "/escalate",
                "https://cc.example.com/api/webhooks/elevenlabs/tools/" + TENANT + "/save-data",
                "https://cc.example.com/api/webhooks/elevenlabs/post-call/" + TENANT,
                "X-CC-Tool-Secret", "cc_session_token", null);
    }

    // ---------------------------------------------------------------------------------------------- rotate

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("ADMIN: rotate 200, sekret w ciele, Cache-Control dokładnie no-store, tenant z kontekstu, wersja z ciała")
    void rotate() throws Exception {
        when(service.rotateToolSecret(TENANT, 4L)).thenReturn(new ToolSecretRotationResponse(SECRET,
                "X-CC-Tool-Secret", Instant.parse("2026-12-10T10:00:00Z"), Instant.parse("2026-12-11T10:00:00Z"), 5L));

        mockMvc.perform(post(ROTATE).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":4,\"tenantId\":\"99999999-9999-9999-9999-999999999999\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.toolSecret").value(SECRET))
                .andExpect(jsonPath("$.toolSecretHeaderName").value("X-CC-Tool-Secret"))
                .andExpect(jsonPath("$.toolSecretRotatedAt").value("2026-12-10T10:00:00Z"))
                .andExpect(jsonPath("$.previousToolSecretValidUntil").value("2026-12-11T10:00:00Z"))
                .andExpect(jsonPath("$.version").value(5));
        verify(service).rotateToolSecret(TENANT, 4L);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("rotate bez ciała i z pustym obiektem: version = null (pierwsza rotacja)")
    void rotateWithoutBody() throws Exception {
        when(service.rotateToolSecret(eq(TENANT), any())).thenReturn(new ToolSecretRotationResponse(SECRET,
                "X-CC-Tool-Secret", Instant.parse("2026-12-10T10:00:00Z"), null, 0L));

        mockMvc.perform(post(ROTATE).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("$.previousToolSecretValidUntil").doesNotExist());
        mockMvc.perform(post(ROTATE).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());

        verify(service, org.mockito.Mockito.times(2)).rotateToolSecret(TENANT, null);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("rotate: 400 errors.version, 409 VERSION_CONFLICT, 429 z Retry-After i kodem; błędy bez no-store nie niosą sekretu")
    void rotateErrors() throws Exception {
        when(service.rotateToolSecret(TENANT, null)).thenThrow(
                new VoicebotConfigValidationException(Map.of("version", "Wersja konfiguracji jest wymagana")));
        when(service.rotateToolSecret(TENANT, 1L)).thenThrow(new VoicebotConfigConflictException(
                VoicebotConfigConflictException.Code.VERSION_CONFLICT, "nieaktualna"));
        when(service.rotateToolSecret(TENANT, 2L)).thenThrow(new VoicebotSecretRateLimitedException(1234));

        mockMvc.perform(post(ROTATE).with(csrf())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.version").exists());
        mockMvc.perform(post(ROTATE).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        mockMvc.perform(post(ROTATE).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1234"))
                .andExpect(jsonPath("$.code").value("TOOL_SECRET_ROTATION_RATE_LIMITED"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(1234))
                .andExpect(jsonPath("$.toolSecret").doesNotExist());
    }

    // ---------------------------------------------------------------------------------- previous / webhook

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("DELETE tool-secret/previous?version=: 200 ze stanem (no-store), wersja do serwisu; brak wersji -> 400")
    void revokePrevious() throws Exception {
        when(service.revokePreviousToolSecret(TENANT, 7L)).thenReturn(state());
        when(service.revokePreviousToolSecret(TENANT, null)).thenThrow(
                new VoicebotConfigValidationException(Map.of("version", "Wersja konfiguracji jest wymagana")));

        mockMvc.perform(delete(PREVIOUS).param("version", "7").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.version").value(7))
                .andExpect(jsonPath("$.webhookSecretConfigured").value(true));
        mockMvc.perform(delete(PREVIOUS).with(csrf())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.version").exists());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("PUT webhook-secret: sekret i wersja do serwisu, odpowiedź bez sekretu (tylko webhookSecretConfigured), no-store")
    void setWebhookSecret() throws Exception {
        when(service.setWebhookSecret(TENANT, WEBHOOK_SECRET, 6L)).thenReturn(state());

        mockMvc.perform(put(WEBHOOK).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"secret\":\"" + WEBHOOK_SECRET + "\",\"version\":6}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.webhookSecretConfigured").value(true))
                .andExpect(jsonPath("$.webhookSecret").doesNotExist())
                .andExpect(jsonPath("$.secret").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("PLAINTEXT"))));
        verify(service).setWebhookSecret(TENANT, WEBHOOK_SECRET, 6L);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("PUT webhook-secret: błąd walidacji 400 (errors.secret) bez echa wartości; 409; ciało nie-JSON -> 400, serwis niewywołany")
    void setWebhookSecretErrors() throws Exception {
        when(service.setWebhookSecret(eq(TENANT), anyString(), any())).thenThrow(
                new VoicebotConfigValidationException(Map.of("secret", "Sekret webhooka jest wymagany")));

        mockMvc.perform(put(WEBHOOK).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"secret\":\"" + WEBHOOK_SECRET + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.secret").exists())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("PLAINTEXT"))));

        when(service.setWebhookSecret(eq(TENANT), anyString(), eq(1L))).thenThrow(new VoicebotConfigConflictException(
                VoicebotConfigConflictException.Code.VERSION_CONFLICT, "nieaktualna"));
        mockMvc.perform(put(WEBHOOK).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"secret\":\"" + WEBHOOK_SECRET + "\",\"version\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        org.mockito.Mockito.clearInvocations(service);
        mockMvc.perform(put(WEBHOOK).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"secret\":"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("PLAINTEXT"))));
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("DELETE webhook-secret?version=: 200 ze stanem, wersja do serwisu")
    void clearWebhookSecret() throws Exception {
        when(service.clearWebhookSecret(TENANT, 7L)).thenReturn(state());

        mockMvc.perform(delete(WEBHOOK).param("version", "7").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
        verify(service).clearWebhookSecret(TENANT, 7L);
    }

    // ---------------------------------------------------------------------------------------------- roles

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("SUPERVISOR (OD-14): 403 na wszystkich czterech operacjach, serwis niewywołany")
    void supervisorForbidden() throws Exception {
        assertForbiddenEverywhere();
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("AGENT: 403 na wszystkich operacjach")
    void agentForbidden() throws Exception {
        assertForbiddenEverywhere();
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    @DisplayName("SUPER_ADMIN (rola platformy): 403 - sekrety tenanta zmienia wyłącznie ADMIN tenanta")
    void superAdminForbidden() throws Exception {
        assertForbiddenEverywhere();
    }

    private void assertForbiddenEverywhere() throws Exception {
        mockMvc.perform(post(ROTATE).with(csrf())).andExpect(status().isForbidden());
        mockMvc.perform(delete(PREVIOUS).param("version", "1").with(csrf())).andExpect(status().isForbidden());
        mockMvc.perform(put(WEBHOOK).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"secret\":\"x\",\"version\":1}")).andExpect(status().isForbidden());
        mockMvc.perform(delete(WEBHOOK).param("version", "1").with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("brak tokenu: 401 na wszystkich operacjach, serwis niewywołany")
    void unauthenticatedIs401() throws Exception {
        mockMvc.perform(post(ROTATE).with(csrf())).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(PREVIOUS).param("version", "1").with(csrf())).andExpect(status().isUnauthorized());
        mockMvc.perform(put(WEBHOOK).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"secret\":\"x\"}")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(WEBHOOK).param("version", "1").with(csrf())).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("toString żądania i odpowiedzi rotacji nie drukuje sekretu")
    void toStringsAreRedacted() {
        org.assertj.core.api.Assertions.assertThat(
                new com.contactcenter.api.supervisor.voicebot.dto.WebhookSecretRequest(WEBHOOK_SECRET, 1L).toString())
                .doesNotContain(WEBHOOK_SECRET);
        org.assertj.core.api.Assertions.assertThat(
                new ToolSecretRotationResponse(SECRET, "X-CC-Tool-Secret", Instant.now(), null, 1L).toString())
                .doesNotContain(SECRET);
    }
}
