package com.contactcenter.domain.social;

import com.contactcenter.infrastructure.config.SocialWebhookProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("SocialWebhookAuthService (BE-299)")
class SocialWebhookAuthServiceTest {

    private static final byte[] BODY = "{\"entry\":[]}".getBytes(StandardCharsets.UTF_8);

    private SocialIntegrationRepository repository;
    private SocialTokenEncryptionService encryption;
    private SocialWebhookProperties properties;
    private SocialWebhookAuthService service;

    @BeforeEach
    void setUp() {
        repository = mock(SocialIntegrationRepository.class);
        encryption = new SocialTokenEncryptionService("unit-test-key");
        properties = new SocialWebhookProperties();
        service = new SocialWebhookAuthService(repository, encryption, properties);
    }

    private SocialIntegration integration(String pageId, String appSecret, String verifyToken) {
        return SocialIntegration.builder()
                .integrationId(UUID.randomUUID()).tenantId(UUID.randomUUID())
                .platform(SocialPlatform.FACEBOOK).pageId(pageId)
                .appSecretEncrypted(appSecret == null ? null : encryption.encrypt(appSecret))
                .verifyTokenEncrypted(verifyToken == null ? null : encryption.encrypt(verifyToken))
                .build();
    }

    /** Makes the single IN-query return the integrations registered for the requested ids. */
    private void register(SocialIntegration... integrations) {
        when(repository.findAllByPlatformAndPageIdIn(eq(SocialPlatform.FACEBOOK), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<String> ids = inv.getArgument(1);
                    return java.util.Arrays.stream(integrations).filter(i -> ids.contains(i.getPageId())).toList();
                });
    }

    private Set<String> authenticate(String secretUsedBySender, Set<String> ids) {
        return service.authenticatePost(SocialPlatform.FACEBOOK, BODY,
                MetaSignatureVerifier.computeHeader(BODY, secretUsedBySender), ids);
    }

    @Test
    @DisplayName("per-integration secret: valid signature -> that page is authentic")
    void perIntegrationValid() {
        register(integration("P1", "secret-1", null));
        assertThat(authenticate("secret-1", Set.of("P1"))).containsExactly("P1");
    }

    @Test
    @DisplayName("bad signature, missing/malformed header, unknown integration, no secret, no ids -> empty (rejected)")
    void rejections() {
        register(integration("P1", "secret-1", null), integration("P-NOSECRET", null, null));
        assertThat(authenticate("wrong", Set.of("P1"))).isEmpty();
        assertThat(service.authenticatePost(SocialPlatform.FACEBOOK, BODY, null, Set.of("P1"))).isEmpty();
        assertThat(service.authenticatePost(SocialPlatform.FACEBOOK, BODY, "sha256=abc", Set.of("P1"))).isEmpty();
        assertThat(authenticate("secret-1", Set.of("UNKNOWN"))).isEmpty();
        assertThat(authenticate("secret-1", Set.of("P-NOSECRET"))).isEmpty();
        assertThat(authenticate("secret-1", Set.of())).isEmpty();
        assertThat(authenticate("secret-1", Set.of(""))).isEmpty();
    }

    @Test
    @DisplayName("platform fallback (social.<platform>.app-secret) used ONLY when the integration has none; own secret wins")
    void fallbackVsPerIntegration() {
        properties.setFacebookAppSecret("platform-secret");
        register(integration("P-NONE", null, null), integration("P-OWN", "own-secret", null));

        assertThat(authenticate("platform-secret", Set.of("P-NONE"))).containsExactly("P-NONE");
        assertThat(authenticate("platform-secret", Set.of("P-OWN"))).isEmpty();
        assertThat(authenticate("own-secret", Set.of("P-OWN"))).containsExactly("P-OWN");
    }

    @Test
    @DisplayName("fallback of ANOTHER platform is not used (facebook request, instagram secret only)")
    void fallbackIsPerPlatform() {
        properties.setInstagramAppSecret("ig-secret");
        register(integration("P-NONE", null, null));
        assertThat(authenticate("ig-secret", Set.of("P-NONE"))).isEmpty();
    }

    @Test
    @DisplayName("fallback does not accept unknown integrations")
    void fallbackDoesNotAcceptUnknownIntegration() {
        properties.setFacebookAppSecret("platform-secret");
        register();
        assertThat(authenticate("platform-secret", Set.of("X"))).isEmpty();
    }

    @Test
    @DisplayName("batch: one unknown id does not block the known ones")
    void batchWithUnknownEntry() {
        register(integration("A", "s", null));
        assertThat(authenticate("s", new LinkedHashSet<>(List.of("A", "GONE")))).containsExactly("A");
    }

    @Test
    @DisplayName("batch: integrations (two tenants) sharing a secret are both authentic")
    void batchSharedSecret() {
        register(integration("A", "shared", null), integration("B", "shared", null));
        assertThat(authenticate("shared", new LinkedHashSet<>(List.of("A", "B")))).containsExactlyInAnyOrder("A", "B");
    }

    @Test
    @DisplayName("batch: different secrets -> only entries of the integration that signed are authentic")
    void batchDifferentSecrets() {
        register(integration("A", "secret-a", null), integration("B", "secret-b", null));
        assertThat(authenticate("secret-a", new LinkedHashSet<>(List.of("A", "B")))).containsExactly("A");
        assertThat(authenticate("secret-b", new LinkedHashSet<>(List.of("A", "B")))).containsExactly("B");
    }

    @Test
    @DisplayName("batch: fallback-secret integration and own-secret integration are not mixed up")
    void batchFallbackAndOwn() {
        properties.setFacebookAppSecret("platform-secret");
        register(integration("A", null, null), integration("B", "own", null));
        assertThat(authenticate("platform-secret", new LinkedHashSet<>(List.of("A", "B")))).containsExactly("A");
    }

    @Test
    @DisplayName("more than 50 distinct ids -> rejected before the DB is queried")
    void tooManyIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i <= SocialWebhookAuthService.MAX_DISTINCT_IDS; i++) {
            ids.add("P" + i);
        }
        assertThat(authenticate("s", ids)).isEmpty();
        verify(repository, never()).findAllByPlatformAndPageIdIn(any(), anyCollection());
    }

    @Test
    @DisplayName("ids are resolved with ONE query (no loop over the repository)")
    void singleQuery() {
        register(integration("A", "s", null), integration("B", "s", null));
        authenticate("s", new LinkedHashSet<>(List.of("A", "B")));
        verify(repository, times(1)).findAllByPlatformAndPageIdIn(eq(SocialPlatform.FACEBOOK), anyCollection());
    }

    @Test
    @DisplayName("undecryptable stored secret: entry skipped, no silent fallback")
    void undecryptableSecret() {
        properties.setFacebookAppSecret("platform-secret");
        SocialIntegration si = integration("P1", null, null);
        si.setAppSecretEncrypted(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20});
        register(si);
        assertThat(authenticate("platform-secret", Set.of("P1"))).isEmpty();
    }

    @Test
    @DisplayName("flag disabled: GET accepted without token (still requires mode=subscribe, also when disabled)")
    void flagDisabled() {
        properties.setSignatureValidationEnabled(false);
        assertThat(service.isValidationEnabled()).isFalse();
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "subscribe", "anything")).isTrue();
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "unsubscribe", "anything")).isFalse();
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, null, "anything")).isFalse();
    }

    @Test
    @DisplayName("GET verify: matching per-integration token or platform token -> true; others -> false")
    void verifySubscription() {
        when(repository.findAllByPlatformWithVerifyToken(SocialPlatform.FACEBOOK))
                .thenReturn(List.of(integration("A", null, "tok-a"), integration("B", null, "tok-b")));
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "subscribe", "tok-b")).isTrue();
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "subscribe", "tok-c")).isFalse();
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "subscribe", "")).isFalse();
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "subscribe", null)).isFalse();
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "other", "tok-a")).isFalse();

        properties.setVerifyToken("platform-token");
        assertThat(service.verifySubscription(SocialPlatform.FACEBOOK, "subscribe", "platform-token")).isTrue();
    }

    @Test
    @DisplayName("GET verify: nothing configured -> always false (empty platform token is NOT a wildcard)")
    void verifyNothingConfigured() {
        when(repository.findAllByPlatformWithVerifyToken(SocialPlatform.WHATSAPP)).thenReturn(List.of());
        assertThat(service.verifySubscription(SocialPlatform.WHATSAPP, "subscribe", "x")).isFalse();
        assertThat(service.verifySubscription(SocialPlatform.WHATSAPP, "subscribe", "")).isFalse();
    }
}
