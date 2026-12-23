package com.contactcenter.api.telephony;

import com.contactcenter.domain.tenant.ResolvedTwilioAccount;
import com.contactcenter.domain.tenant.ResolvedTwilioAccount.Source;
import com.contactcenter.domain.tenant.TwilioAccountResolver;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@DisplayName("TwilioVoiceController – Access Token z jednego konta Twilio (BE-351 A1)")
@ExtendWith(MockitoExtension.class)
class TwilioVoiceControllerTest {

    private static final UUID TENANT_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID USER_ID   = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");

    // apiKeySecret musi mieć >= 32 znaki (256 bitów) dla HS256 używanego przez Twilio SDK
    private static final ResolvedTwilioAccount GLOBAL = new ResolvedTwilioAccount(Source.GLOBAL,
            "ACglobal12345678901234567890123456", "globalAuthToken", "SKglobal000000000000000000000000000",
            "globalApiKeySecretThatIsLongEnough32", "APglobal00000000000000000000000000", null, null);
    private static final ResolvedTwilioAccount TENANT = new ResolvedTwilioAccount(Source.TENANT,
            "ACperTenant123456789012345678901234", "perTenantAuthToken", "SKperTenant000000000000000000000000",
            "perTenantApiKeySecretThatIsLongEnough32", "APperTenant0000000000000000000000000", null, null);

    @Mock private TwilioAccountResolver twilioAccountResolver;
    @Mock private RedisTemplate<String, Object> redisTemplate;

    private TwilioVoiceController controller;

    @BeforeEach
    void setUp() {
        controller = new TwilioVoiceController(new TwilioProperties(), redisTemplate, twilioAccountResolver);
        ReflectionTestUtils.setField(controller, "holdMusicUrl", "");

        TenantContext.setTenantId(TENANT_ID);
        TenantContext.setUserId(USER_ID);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /** Payload of the JWT: iss = API key SID, sub = Account SID, grants.voice.outgoing.application_sid = TwiML app. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> claims(String jwt) throws Exception {
        String payload = new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
        return new tools.jackson.databind.json.JsonMapper().readValue(payload, Map.class);
    }

    @SuppressWarnings("unchecked")
    private static String twimlApp(Map<String, Object> claims) {
        Map<String, Object> grants = (Map<String, Object>) claims.get("grants");
        Map<String, Object> voice = (Map<String, Object>) grants.get("voice");
        Map<String, Object> outgoing = (Map<String, Object>) voice.get("outgoing");
        return (String) outgoing.get("application_sid");
    }

    @Nested
    @DisplayName("getVoiceToken() – wybór konfiguracji")
    class VoiceTokenTests {

        @Test
        @DisplayName("konto globalne: iss/sub/TwiML app wszystko z konta globalnego")
        void getVoiceToken_global_usesGlobalOnly() throws Exception {
            when(twilioAccountResolver.resolve(TENANT_ID)).thenReturn(Optional.of(GLOBAL));

            ResponseEntity<Map<String, String>> response = controller.getVoiceToken();

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody().get("identity")).isEqualTo("agent-" + USER_ID);
            Map<String, Object> claims = claims(response.getBody().get("token"));
            assertThat(claims.get("iss")).isEqualTo(GLOBAL.apiKeySid());
            assertThat(claims.get("sub")).isEqualTo(GLOBAL.accountSid());
            assertThat(twimlApp(claims)).isEqualTo(GLOBAL.twimlAppSid());
        }

        @Test
        @DisplayName("konto tenanta: iss/sub/TwiML app wszystko z konfiguracji tenanta (bez zmiany dla poprawnej konfiguracji)")
        void getVoiceToken_tenant_usesTenantOnly() throws Exception {
            when(twilioAccountResolver.resolve(TENANT_ID)).thenReturn(Optional.of(TENANT));

            ResponseEntity<Map<String, String>> response = controller.getVoiceToken();

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            Map<String, Object> claims = claims(response.getBody().get("token"));
            assertThat(claims.get("iss")).isEqualTo(TENANT.apiKeySid());
            assertThat(claims.get("sub")).isEqualTo(TENANT.accountSid());
            assertThat(twimlApp(claims)).isEqualTo(TENANT.twimlAppSid());
        }

        @Test
        @DisplayName("tenant z kontem, ale bez klucza API: 404 TWILIO_APIKEY_MISSING (nie token z kluczem globalnym - dawny blad)")
        void getVoiceToken_tenantWithoutApiKey_isNotMixedWithGlobalKey() {
            ResolvedTwilioAccount noKey = new ResolvedTwilioAccount(Source.TENANT, TENANT.accountSid(),
                    TENANT.authToken(), null, null, null, null, null);
            when(twilioAccountResolver.resolve(TENANT_ID)).thenReturn(Optional.of(noKey));

            ResponseEntity<Map<String, String>> response = controller.getVoiceToken();

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(response.getBody()).containsEntry("code", "TWILIO_APIKEY_MISSING");
        }

        @Test
        @DisplayName("tenant z kluczem API, ale bez TwiML app: aplikacja NIE jest dobierana z konta globalnego (inne konto)")
        void getVoiceToken_tenantWithoutTwimlApp_noGlobalApp() throws Exception {
            ResolvedTwilioAccount noApp = new ResolvedTwilioAccount(Source.TENANT, TENANT.accountSid(),
                    TENANT.authToken(), TENANT.apiKeySid(), TENANT.apiKeySecret(), null, null, null);
            when(twilioAccountResolver.resolve(TENANT_ID)).thenReturn(Optional.of(noApp));

            ResponseEntity<Map<String, String>> response = controller.getVoiceToken();

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            Map<String, Object> claims = claims(response.getBody().get("token"));
            assertThat(claims.get("sub")).isEqualTo(TENANT.accountSid());
            assertThat(claims.toString()).doesNotContain(GLOBAL.twimlAppSid());
        }

        @Test
        @DisplayName("brak jakiegokolwiek konta Twilio: 404 TWILIO_NOT_CONFIGURED")
        void getVoiceToken_noAccount() {
            when(twilioAccountResolver.resolve(TENANT_ID)).thenReturn(Optional.empty());

            ResponseEntity<Map<String, String>> response = controller.getVoiceToken();

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(response.getBody()).containsEntry("code", "TWILIO_NOT_CONFIGURED");
        }

        @Test
        @DisplayName("identity zawiera userId z TenantContext")
        void getVoiceToken_identityContainsUserId() {
            when(twilioAccountResolver.resolve(TENANT_ID)).thenReturn(Optional.of(GLOBAL));

            ResponseEntity<Map<String, String>> response = controller.getVoiceToken();

            assertThat(response.getBody().get("identity")).startsWith("agent-");
            assertThat(response.getBody().get("identity")).contains(USER_ID.toString());
        }
    }
}
