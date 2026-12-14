package com.contactcenter.domain.social;

import com.contactcenter.api.social.SocialWebhookController;
import com.contactcenter.infrastructure.config.SocialWebhookProperties;
import com.contactcenter.infrastructure.json.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-299: MockMvc tests of the Meta webhook endpoints with the REAL {@link SocialWebhookController},
 * {@link SocialWebhookAuthService} and encryption (only the repository and the publisher are mocked).
 * Lives in {@code domain.social} because the repository is package-private.
 */
@DisplayName("Meta webhooks - X-Hub-Signature-256 + hub.verify_token (BE-299, MockMvc)")
class SocialWebhookAuthMvcTest {

    private static final String SECRET = "meta-app-secret";
    private static final String VERIFY = "my-verify-token";

    private SocialIntegrationRepository repository;
    private SocialTokenEncryptionService encryption;
    private SocialMessagePublisher publisher;
    private SocialWebhookProperties properties;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        repository = mock(SocialIntegrationRepository.class);
        encryption = new SocialTokenEncryptionService("mvc-test-key");
        publisher = mock(SocialMessagePublisher.class);
        properties = new SocialWebhookProperties();
        var auth = new SocialWebhookAuthService(repository, encryption, properties);
        mvc = MockMvcBuilders.standaloneSetup(
                new SocialWebhookController(publisher, JsonMappers.legacy(), auth)).build();
    }

    private final java.util.List<SocialIntegration> registered = new java.util.ArrayList<>();

    /** Registers an integration; the single IN-query returns the registered ones matching the requested ids. */
    private SocialIntegration integrationFor(SocialPlatform platform, String pageId, String appSecret, String verifyToken) {
        SocialIntegration si = SocialIntegration.builder()
                .integrationId(UUID.randomUUID()).tenantId(UUID.randomUUID())
                .platform(platform).pageId(pageId)
                .appSecretEncrypted(appSecret == null ? null : encryption.encrypt(appSecret))
                .verifyTokenEncrypted(verifyToken == null ? null : encryption.encrypt(verifyToken))
                .build();
        registered.add(si);
        for (SocialPlatform p : SocialPlatform.values()) {
            when(repository.findAllByPlatformAndPageIdIn(eq(p), anyCollection())).thenAnswer(inv -> {
                java.util.Collection<String> ids = inv.getArgument(1);
                return registered.stream().filter(r -> r.getPlatform() == p && ids.contains(r.getPageId())).toList();
            });
            when(repository.findAllByPlatformWithVerifyToken(p)).thenAnswer(inv -> registered.stream()
                    .filter(r -> r.getPlatform() == p && r.getVerifyTokenEncrypted() != null).toList());
        }
        return si;
    }

    private static String path(SocialPlatform p) {
        return "/api/webhooks/" + p.name().toLowerCase();
    }

    private static String payload(SocialPlatform platform, String pageId) {
        return switch (platform) {
            case FACEBOOK, INSTAGRAM -> """
                    {"object":"%s","entry":[{"id":"%s","messaging":[{"sender":{"id":"U1"},
                    "timestamp":1729000000000,"message":{"mid":"m-1","text":"hi"}}]}]}
                    """.formatted(platform == SocialPlatform.FACEBOOK ? "page" : "instagram", pageId);
            case WHATSAPP -> """
                    {"object":"whatsapp_business_account","entry":[{"id":"WABA-1","changes":[{"value":{
                    "metadata":{"phone_number_id":"%s"},"messages":[{"from":"48123","id":"wamid.1",
                    "timestamp":"1729000000","type":"text","text":{"body":"hi"}}]}}]}]}
                    """.formatted(pageId);
        };
    }

    private void setFallbackSecret(SocialPlatform p, String secret) {
        switch (p) {
            case FACEBOOK -> properties.setFacebookAppSecret(secret);
            case INSTAGRAM -> properties.setInstagramAppSecret(secret);
            case WHATSAPP -> properties.setWhatsappAppSecret(secret);
        }
    }

    private static String sig(String body, String secret) {
        return MetaSignatureVerifier.computeHeader(body.getBytes(StandardCharsets.UTF_8), secret);
    }

    private void postSigned(SocialPlatform p, String body, String header, int expectedStatus) throws Exception {
        var req = post(path(p)).contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8));
        if (header != null) {
            req.header("X-Hub-Signature-256", header);
        }
        mvc.perform(req).andExpect(status().is(expectedStatus));
    }

    @ParameterizedTest
    @EnumSource(SocialPlatform.class)
    @DisplayName("POST valid signature -> 200 and message published")
    void validSignature(SocialPlatform p) throws Exception {
        integrationFor(p, "PAGE-1", SECRET, null);
        String body = payload(p, "PAGE-1");
        postSigned(p, body, MetaSignatureVerifier.computeHeader(body.getBytes(StandardCharsets.UTF_8), SECRET), 200);
        verify(publisher, times(1)).publish(any());
    }

    @ParameterizedTest
    @EnumSource(SocialPlatform.class)
    @DisplayName("POST missing header / wrong signature / tampered body -> 403, nothing published")
    void rejected(SocialPlatform p) throws Exception {
        integrationFor(p, "PAGE-1", SECRET, null);
        String body = payload(p, "PAGE-1");
        String good = MetaSignatureVerifier.computeHeader(body.getBytes(StandardCharsets.UTF_8), SECRET);

        postSigned(p, body, null, 403);
        postSigned(p, body, MetaSignatureVerifier.computeHeader(body.getBytes(StandardCharsets.UTF_8), "wrong"), 403);
        postSigned(p, body.replace("hi", "ho"), good, 403); // body changed after signing
        postSigned(p, body, "sha1=" + good.substring(7), 403);
        verify(publisher, never()).publish(any());
    }

    @ParameterizedTest
    @EnumSource(SocialPlatform.class)
    @DisplayName("POST unknown integration, integration without secret, malformed JSON -> 403, nothing published")
    void unknownOrUnconfigured(SocialPlatform p) throws Exception {
        String body = payload(p, "PAGE-X");
        postSigned(p, body, MetaSignatureVerifier.computeHeader(body.getBytes(StandardCharsets.UTF_8), SECRET), 403);

        integrationFor(p, "PAGE-NOSECRET", null, null);
        String body2 = payload(p, "PAGE-NOSECRET");
        postSigned(p, body2, MetaSignatureVerifier.computeHeader(body2.getBytes(StandardCharsets.UTF_8), SECRET), 403);

        postSigned(p, "not-json", MetaSignatureVerifier.computeHeader("not-json".getBytes(StandardCharsets.UTF_8), SECRET), 403);
        verify(publisher, never()).publish(any());
    }

    @ParameterizedTest
    @EnumSource(SocialPlatform.class)
    @DisplayName("POST per-integration secret wins over platform fallback; fallback used when integration has none")
    void perIntegrationVsFallback(SocialPlatform p) throws Exception {
        setFallbackSecret(p, "platform-secret");
        integrationFor(p, "PAGE-OWN", SECRET, null);
        String own = payload(p, "PAGE-OWN");
        postSigned(p, own, MetaSignatureVerifier.computeHeader(own.getBytes(StandardCharsets.UTF_8), "platform-secret"), 403);
        postSigned(p, own, MetaSignatureVerifier.computeHeader(own.getBytes(StandardCharsets.UTF_8), SECRET), 200);

        integrationFor(p, "PAGE-NONE", null, null);
        String none = payload(p, "PAGE-NONE");
        postSigned(p, none, MetaSignatureVerifier.computeHeader(none.getBytes(StandardCharsets.UTF_8), "platform-secret"), 200);
        verify(publisher, times(2)).publish(any());
    }

    @ParameterizedTest
    @EnumSource(SocialPlatform.class)
    @DisplayName("POST flag disabled -> accepted without signature (old behaviour)")
    void flagDisabled(SocialPlatform p) throws Exception {
        properties.setSignatureValidationEnabled(false);
        postSigned(p, payload(p, "ANY"), null, 200);
        verify(publisher, times(1)).publish(any());
    }

    @ParameterizedTest
    @EnumSource(SocialPlatform.class)
    @DisplayName("GET verify: good token -> 200 text/plain challenge; bad/missing token or mode -> 403 without challenge")
    void verifyHandshake(SocialPlatform p) throws Exception {
        integrationFor(p, "PAGE-1", SECRET, VERIFY);

        mvc.perform(get(path(p)).param("hub.mode", "subscribe").param("hub.verify_token", VERIFY)
                        .param("hub.challenge", "CHALLENGE-123"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string("CHALLENGE-123"));

        mvc.perform(get(path(p)).param("hub.mode", "subscribe").param("hub.verify_token", "bad")
                        .param("hub.challenge", "CHALLENGE-123"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("CHALLENGE-123"))));
        mvc.perform(get(path(p)).param("hub.mode", "subscribe").param("hub.challenge", "CHALLENGE-123"))
                .andExpect(status().isForbidden());
        mvc.perform(get(path(p)).param("hub.mode", "unsubscribe").param("hub.verify_token", VERIFY)
                        .param("hub.challenge", "CHALLENGE-123"))
                .andExpect(status().isForbidden());
        mvc.perform(get(path(p)).param("hub.mode", "subscribe").param("hub.verify_token", VERIFY))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("GET verify: platform-level fallback token accepted; flag disabled accepts any token")
    void verifyFallbackAndFlag() throws Exception {
        integrationFor(SocialPlatform.FACEBOOK, "unrelated", null, null);
        properties.setVerifyToken("platform-token");
        mvc.perform(get("/api/webhooks/facebook").param("hub.mode", "subscribe")
                        .param("hub.verify_token", "platform-token").param("hub.challenge", "C1"))
                .andExpect(status().isOk()).andExpect(content().string("C1"));

        properties.setSignatureValidationEnabled(false);
        mvc.perform(get("/api/webhooks/facebook").param("hub.mode", "subscribe")
                        .param("hub.verify_token", "whatever").param("hub.challenge", "C2"))
                .andExpect(status().isOk()).andExpect(content().string("C2"));
    }

    @Test
    @DisplayName("WhatsApp: integration is resolved by metadata.phone_number_id, not by entry.id (WABA id)")
    void whatsAppResolvesByPhoneNumberId() throws Exception {
        integrationFor(SocialPlatform.WHATSAPP, "PHONE-1", SECRET, null);
        String body = payload(SocialPlatform.WHATSAPP, "PHONE-1");
        postSigned(SocialPlatform.WHATSAPP, body,
                MetaSignatureVerifier.computeHeader(body.getBytes(StandardCharsets.UTF_8), SECRET), 200);
        var idsCaptor = org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        verify(repository).findAllByPlatformAndPageIdIn(eq(SocialPlatform.WHATSAPP), idsCaptor.capture());
        org.assertj.core.api.Assertions.assertThat(new java.util.ArrayList<Object>(idsCaptor.getValue()))
                .containsExactly("PHONE-1");
    }

    // ---------------------------------------------------------------- DoS guards (W2)

    @ParameterizedTest
    @EnumSource(SocialPlatform.class)
    @DisplayName("POST header with wrong length / non-hex / wrong prefix -> 403 without any DB access")
    void malformedHeaderRejectedBeforeDb(SocialPlatform p) throws Exception {
        integrationFor(p, "PAGE-1", SECRET, null);
        String body = payload(p, "PAGE-1");
        String good = sig(body, SECRET);
        postSigned(p, body, good.substring(0, good.length() - 2), 403);
        postSigned(p, body, good + "00", 403);
        postSigned(p, body, "sha256=" + "z".repeat(64), 403);
        postSigned(p, body, "sha1=" + good.substring(7), 403);
        verify(repository, never()).findAllByPlatformAndPageIdIn(any(), anyCollection());
        verify(publisher, never()).publish(any());
    }

    @Test
    @DisplayName("POST body over the limit -> 413 before parsing/DB")
    void bodyOverLimit() throws Exception {
        properties.setMaxBodyBytes(200);
        integrationFor(SocialPlatform.FACEBOOK, "PAGE-1", SECRET, null);
        String big = "{\"object\":\"page\",\"entry\":[],\"pad\":\"" + "x".repeat(300) + "\"}";
        postSigned(SocialPlatform.FACEBOOK, big, sig(big, SECRET), 413);
        verify(repository, never()).findAllByPlatformAndPageIdIn(any(), anyCollection());
        verify(publisher, never()).publish(any());
    }

    @Test
    @DisplayName("POST with more than 50 distinct entry ids -> 403 before the DB is queried")
    void tooManyEntryIds() throws Exception {
        StringBuilder entries = new StringBuilder();
        for (int i = 0; i < 51; i++) {
            entries.append(i == 0 ? "" : ",").append("{\"id\":\"P").append(i).append("\",\"messaging\":[]}");
        }
        String body = "{\"object\":\"page\",\"entry\":[" + entries + "]}";
        postSigned(SocialPlatform.FACEBOOK, body, sig(body, SECRET), 403);
        verify(repository, never()).findAllByPlatformAndPageIdIn(any(), anyCollection());
    }

    // ---------------------------------------------------------------- batch semantics (W3)

    private static String fbBatch(String... pageIds) {
        StringBuilder entries = new StringBuilder();
        for (int i = 0; i < pageIds.length; i++) {
            entries.append(i == 0 ? "" : ",").append(
                    "{\"id\":\"" + pageIds[i] + "\",\"messaging\":[{\"sender\":{\"id\":\"U\"},"
                    + "\"timestamp\":1729000000000,\"message\":{\"mid\":\"m-" + i + "\",\"text\":\"hi\"}}]}");
        }
        return "{\"object\":\"page\",\"entry\":[" + entries + "]}";
    }

    private java.util.List<String> publishedPageIds() {
        var captor = org.mockito.ArgumentCaptor.forClass(IncomingSocialMessage.class);
        verify(publisher, org.mockito.Mockito.atLeast(0)).publish(captor.capture());
        return captor.getAllValues().stream().map(IncomingSocialMessage::pageId).toList();
    }

    @Test
    @DisplayName("batch: one unknown entry does not block the known one (known published, unknown skipped) -> 200")
    void batchWithUnknownEntry() throws Exception {
        integrationFor(SocialPlatform.FACEBOOK, "KNOWN", SECRET, null);
        String body = fbBatch("KNOWN", "DISCONNECTED");
        postSigned(SocialPlatform.FACEBOOK, body, sig(body, SECRET), 200);
        org.assertj.core.api.Assertions.assertThat(publishedPageIds()).containsExactly("KNOWN");
    }

    @Test
    @DisplayName("batch: entries of two tenants sharing the same secret -> both published")
    void batchTwoTenantsSharedSecret() throws Exception {
        integrationFor(SocialPlatform.FACEBOOK, "A", SECRET, null);
        integrationFor(SocialPlatform.FACEBOOK, "B", SECRET, null);
        String body = fbBatch("A", "B");
        postSigned(SocialPlatform.FACEBOOK, body, sig(body, SECRET), 200);
        org.assertj.core.api.Assertions.assertThat(publishedPageIds()).containsExactlyInAnyOrder("A", "B");
    }

    @Test
    @DisplayName("batch: entries with different secrets -> only entries of the integration whose secret signed are published")
    void batchDifferentSecrets() throws Exception {
        integrationFor(SocialPlatform.FACEBOOK, "A", "secret-a", null);
        integrationFor(SocialPlatform.FACEBOOK, "B", "secret-b", null);
        String body = fbBatch("A", "B");
        postSigned(SocialPlatform.FACEBOOK, body, sig(body, "secret-b"), 200);
        org.assertj.core.api.Assertions.assertThat(publishedPageIds()).containsExactly("B");
    }

    @Test
    @DisplayName("batch: entry without id is skipped, the valid one is published")
    void batchEntryWithoutId() throws Exception {
        integrationFor(SocialPlatform.FACEBOOK, "A", SECRET, null);
        String body = "{\"object\":\"page\",\"entry\":[{\"messaging\":[{\"sender\":{\"id\":\"U\"},"
                + "\"message\":{\"mid\":\"m-x\",\"text\":\"hi\"}}]},"
                + fbBatch("A").substring(fbBatch("A").indexOf("[{") + 1);
        postSigned(SocialPlatform.FACEBOOK, body, sig(body, SECRET), 200);
        org.assertj.core.api.Assertions.assertThat(publishedPageIds()).containsExactly("A");
    }

    @Test
    @DisplayName("batch: nothing verifies (all unknown) -> 403, nothing published")
    void batchAllUnknown() throws Exception {
        String body = fbBatch("X", "Y");
        postSigned(SocialPlatform.FACEBOOK, body, sig(body, SECRET), 403);
        verify(publisher, never()).publish(any());
    }

    @Test
    @DisplayName("WhatsApp batch: two phone numbers of different secrets -> only the signing one is published")
    void whatsAppBatchDifferentSecrets() throws Exception {
        integrationFor(SocialPlatform.WHATSAPP, "PH-A", "secret-a", null);
        integrationFor(SocialPlatform.WHATSAPP, "PH-B", "secret-b", null);
        String one = payload(SocialPlatform.WHATSAPP, "PH-A");
        String two = payload(SocialPlatform.WHATSAPP, "PH-B");
        // merge both "changes" into one entry of one request
        String changesA = one.substring(one.indexOf("\"changes\":[") + 11, one.lastIndexOf("]}]}"));
        String changesB = two.substring(two.indexOf("\"changes\":[") + 11, two.lastIndexOf("]}]}"));
        String body = "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"W\",\"changes\":["
                + changesA + "," + changesB + "]}]}";
        postSigned(SocialPlatform.WHATSAPP, body, sig(body, "secret-a"), 200);
        org.assertj.core.api.Assertions.assertThat(publishedPageIds()).containsExactly("PH-A");
    }

    @Test
    @DisplayName("GET with flag disabled: missing hub.mode -> 403, any token with mode=subscribe -> 200")
    void getFlagDisabledMissingMode() throws Exception {
        properties.setSignatureValidationEnabled(false);
        mvc.perform(get("/api/webhooks/facebook").param("hub.verify_token", "x").param("hub.challenge", "C"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/webhooks/facebook").param("hub.mode", "subscribe").param("hub.challenge", "C"))
                .andExpect(status().isOk()).andExpect(content().string("C"));
    }
}
