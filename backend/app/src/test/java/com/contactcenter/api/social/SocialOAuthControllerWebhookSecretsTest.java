package com.contactcenter.api.social;

import com.contactcenter.api.social.dto.SocialIntegrationDto;
import com.contactcenter.api.social.dto.WebhookSecretsRequest;
import com.contactcenter.api.social.dto.WhatsAppConnectRequest;
import com.contactcenter.domain.social.SocialIntegrationService;
import com.contactcenter.domain.social.SocialPlatform;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.infrastructure.social.WhatsAppGraphApiVerifier;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BE-299: write-only webhook secrets in the social integration API (same direct-call style as SocialOAuthControllerTest). */
@DisplayName("SocialOAuthController - webhook secrets (BE-299)")
class SocialOAuthControllerWebhookSecretsTest {

    private SocialIntegrationService service;
    private SocialOAuthController controller;

    @BeforeEach
    void setUp() {
        service = mock(SocialIntegrationService.class);
        controller = new SocialOAuthController(service, mock(StringRedisTemplate.class),
                JsonMappers.legacy(), mock(WhatsAppGraphApiVerifier.class));
        TenantContext.setTenantId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static SocialIntegrationDto dto(UUID id, boolean secret, boolean token) {
        return new SocialIntegrationDto(id, SocialPlatform.WHATSAPP, "111", "n", "ACTIVE", null, null,
                Instant.now(), Instant.now(), secret, token);
    }

    @Test
    @DisplayName("PUT webhook-secrets delegates to the service; response carries only *Configured flags")
    void putSecrets() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.updateWebhookSecrets(id, "APP-SECRET-XYZ", "VERIFY-XYZ")).thenReturn(dto(id, true, true));

        ResponseEntity<SocialIntegrationDto> r = controller.updateWebhookSecrets(id,
                new WebhookSecretsRequest("APP-SECRET-XYZ", "VERIFY-XYZ"));

        assertThat(r.getBody().appSecretConfigured()).isTrue();
        assertThat(r.getBody().verifyTokenConfigured()).isTrue();
        String json = JsonMappers.legacy().writeValueAsString(r.getBody());
        assertThat(json).doesNotContain("APP-SECRET-XYZ").doesNotContain("VERIFY-XYZ");
        assertThat(new WebhookSecretsRequest("APP-SECRET-XYZ", "VERIFY-XYZ").toString())
                .doesNotContain("APP-SECRET-XYZ").doesNotContain("VERIFY-XYZ");
    }

    @Test
    @DisplayName("WhatsApp connect with secrets saves them atomically with the integration; request toString hides them")
    void connectWhatsAppWithSecrets() {
        UUID id = UUID.randomUUID();
        when(service.saveIntegration(eq(SocialPlatform.WHATSAPP), eq("111"), eq("n"), eq("tok"), isNull(), any(),
                eq("APP-SECRET-XYZ"), eq("VERIFY-XYZ"))).thenReturn(dto(id, true, true));

        WhatsAppConnectRequest req = new WhatsAppConnectRequest("111", "tok", "n", null, "APP-SECRET-XYZ", "VERIFY-XYZ");
        ResponseEntity<SocialIntegrationDto> r = controller.connectWhatsApp(req);

        // atomic: secrets travel WITH the integration (single transaction), no separate update call
        verify(service, org.mockito.Mockito.never()).updateWebhookSecrets(any(), any(), any());
        assertThat(r.getBody().appSecretConfigured()).isTrue();
        assertThat(req.toString()).doesNotContain("APP-SECRET-XYZ").doesNotContain("VERIFY-XYZ").doesNotContain("tok,");
    }
}
