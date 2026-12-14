package com.contactcenter.api.telephony;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.ivr.IvrEngineService;
import com.contactcenter.domain.recording.TwilioRecordingDownloadService;
import com.contactcenter.domain.routing.IncomingCallRoutingService;
import com.contactcenter.domain.routing.RouteResult;
import com.contactcenter.domain.telephony.TwilioTelephonyAdapter;
import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@DisplayName("TwilioWebhookController - X-Twilio-Signature")
class TwilioWebhookSignatureTest {

  private static final String BASE_URL = "https://cc.example.com";
  private static final String STATUS_PATH = "/api/telephony/webhook/twilio";
  private static final String GLOBAL_TOKEN = "global-auth-token";
  private static final String TENANT_TOKEN = "tenant-a-auth-token";
  private static final String CALL_SID = "CA0123456789abcdef0123456789abcdef";
  private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");

  private final TenantTwilioConfigService configService = mock(TenantTwilioConfigService.class);
  private final TwilioTelephonyAdapter adapter = mock(TwilioTelephonyAdapter.class);
  private final IvrEngineService ivrEngineService = mock(IvrEngineService.class);
  private final IncomingCallRoutingService routingService = mock(IncomingCallRoutingService.class);
  private final TwilioProperties properties = new TwilioProperties();
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    when(configService.getDecryptedConfig(any())).thenReturn(Optional.empty());
    mvc = mvcWithBaseUrl(BASE_URL);
  }

  private MockMvc mvcWithBaseUrl(String baseUrl) {
    properties.setAuthToken(GLOBAL_TOKEN);
    TwilioWebhookController controller = new TwilioWebhookController(
        adapter, ivrEngineService, routingService, mock(ContactService.class),
        mock(CustomerService.class), mock(TwilioRecordingDownloadService.class), properties,
        new TwilioWebhookSignatureVerifier(properties, configService, baseUrl),
        org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class));
    ReflectionTestUtils.setField(controller, "appBaseUrl", baseUrl);
    return MockMvcBuilders.standaloneSetup(controller).build();
  }

  /**
   * Twilio's documented algorithm, independent of the code under test: full URL (including the query
   * string), then POST params sorted by name appended as name+value, HMAC-SHA1, base64.
   */
  static String sign(String token, String fullUrl, Map<String, String> postParams) throws Exception {
    StringBuilder data = new StringBuilder(fullUrl);
    new TreeMap<>(postParams).forEach((k, v) -> data.append(k).append(v));
    Mac mac = Mac.getInstance("HmacSHA1");
    mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
    return Base64.getEncoder().encodeToString(mac.doFinal(data.toString().getBytes(StandardCharsets.UTF_8)));
  }

  private static Map<String, String> statusParams() {
    Map<String, String> params = new LinkedHashMap<>();
    params.put("CallSid", CALL_SID);
    params.put("CallStatus", "ringing");
    params.put("From", "+48111222333");
    params.put("To", "+48222333444");
    return params;
  }

  private int send(MockMvc target, String pathAndQuery, Map<String, String> postParams, String signature)
      throws Exception {
    var request = post(URI.create(pathAndQuery)).contentType(MediaType.APPLICATION_FORM_URLENCODED);
    postParams.forEach(request::formField);
    if (signature != null) {
      request.header("X-Twilio-Signature", signature);
    }
    return target.perform(request).andReturn().getResponse().getStatus();
  }

  private int sendSigned(String token, String pathAndQuery, Map<String, String> postParams) throws Exception {
    return send(mvc, pathAndQuery, postParams, sign(token, BASE_URL + pathAndQuery, postParams));
  }

  private void tenantHasOwnToken(UUID tenantId, String token) {
    when(configService.getDecryptedConfig(tenantId)).thenReturn(Optional.of(new TenantTwilioConfigDecrypted(
        "AC00000000000000000000000000000001", token, null, null, null, null, null)));
  }

  @Test
  @DisplayName("test helper reproduces Twilio's published known-answer vector (query string is signed)")
  void helperMatchesTwilioPublishedVector() throws Exception {
    Map<String, String> params = Map.of("CallSid", "CA1234567890ABCDE", "Caller", "+14158675309",
        "Digits", "1234", "From", "+14158675309", "To", "+18005551212");

    assertThat(sign("12345", "https://mycompany.com/myapp.php?foo=1&bar=2", params))
        .isEqualTo("RSOYDt4T1cUTdK1PDd93/VVr8B8=");
  }

  @Test
  @DisplayName("global token: signature over the full URL with ?tenantId is accepted")
  void globalTokenWithQueryStringAccepted() throws Exception {
    assertThat(sendSigned(GLOBAL_TOKEN, STATUS_PATH + "?tenantId=" + TENANT_A, statusParams())).isEqualTo(204);
  }

  @Test
  @DisplayName("signature that omits the query string is rejected")
  void signatureWithoutQueryStringRejected() throws Exception {
    String signature = sign(GLOBAL_TOKEN, BASE_URL + STATUS_PATH, statusParams());

    assertThat(send(mvc, STATUS_PATH + "?tenantId=" + TENANT_A, statusParams(), signature)).isEqualTo(403);
  }

  @Test
  @DisplayName("tenant's own auth token is accepted for that tenant")
  void tenantTokenAccepted() throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);

    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + "?tenantId=" + TENANT_A, statusParams())).isEqualTo(204);
  }

  private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
  private static final String QUERY_A = "?tenantId=" + TENANT_A;

  @Test
  @DisplayName("unknown token and missing header are rejected")
  void wrongTokenOrNoSignatureRejected() throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);

    assertThat(sendSigned("someone-else", STATUS_PATH + QUERY_A, statusParams())).isEqualTo(403);
    assertThat(send(mvc, STATUS_PATH + QUERY_A, statusParams(), null)).isEqualTo(403);
    verifyNoInteractions(adapter);
  }

  @Test
  @DisplayName("tenant A token does not authorise a URL naming tenant B")
  void foreignTenantTokenRejected() throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);
    tenantHasOwnToken(TENANT_B, "tenant-b-auth-token");

    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + "?tenantId=" + TENANT_B, statusParams())).isEqualTo(403);
    verifyNoInteractions(adapter);
  }

  @Test
  @DisplayName("POST-body tenantId or duplicated query tenantId is rejected even with a valid signature")
  void secondTenantIdRejected() throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);
    Map<String, String> params = statusParams();
    params.put("tenantId", TENANT_B.toString());

    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + QUERY_A, params)).isEqualTo(403);
    assertThat(sendSigned(GLOBAL_TOKEN, STATUS_PATH + QUERY_A, params)).isEqualTo(403);
    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + QUERY_A + "&tenantId=" + TENANT_B, statusParams()))
        .isEqualTo(403);
    verifyNoInteractions(adapter);
  }

  @Test
  @DisplayName("config lookup failure rejects the tenant signature but keeps the global one working")
  void lookupFailureNeverAccepts() throws Exception {
    when(configService.getDecryptedConfig(TENANT_A)).thenThrow(new IllegalStateException("db down"));

    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + QUERY_A, statusParams())).isEqualTo(403);
    assertThat(sendSigned(GLOBAL_TOKEN, STATUS_PATH + QUERY_A, statusParams())).isEqualTo(204);
  }

  @Test
  @DisplayName("blank tenant token is never used as a key")
  void blankTenantTokenRejected() throws Exception {
    tenantHasOwnToken(TENANT_A, " ");

    assertThat(sendSigned(" ", STATUS_PATH + QUERY_A, statusParams())).isEqualTo(403);
  }

  @Test
  @DisplayName("trailing slash in app.base-url does not break verification")
  void trailingSlashInBaseUrl() throws Exception {
    String signature = sign(GLOBAL_TOKEN, BASE_URL + STATUS_PATH + QUERY_A, statusParams());

    assertThat(send(mvcWithBaseUrl(BASE_URL + "/"), STATUS_PATH + QUERY_A, statusParams(), signature))
        .isEqualTo(204);
  }

  @Test
  @DisplayName("callbacks registered from twilio.status-callback-url on another host are accepted")
  void statusCallbackUrlOriginAccepted() throws Exception {
    String signature = sign(GLOBAL_TOKEN, "https://hooks.example.org" + STATUS_PATH + QUERY_A, statusParams());
    assertThat(send(mvc, STATUS_PATH + QUERY_A, statusParams(), signature)).isEqualTo(403);

    properties.setStatusCallbackUrl("https://hooks.example.org" + STATUS_PATH + "/?tenantId=ignored");
    assertThat(send(mvc, STATUS_PATH + QUERY_A, statusParams(), signature)).isEqualTo(204);
  }

  private void callSessionOwnedBy(UUID owner) {
    when(adapter.findSessionTenantId(CALL_SID)).thenReturn(Optional.of(owner));
  }

  @Test
  @DisplayName("status callback cannot touch another tenant's call session")
  void statusForForeignCallRejected() throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);
    callSessionOwnedBy(TENANT_B);

    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + QUERY_A, statusParams())).isEqualTo(403);
    verify(adapter, never()).handleWebhookStatusUpdate(any(), any(), any(), any(), any(), any());
  }

  @Test
  @DisplayName("status callback for the tenant's own call is processed")
  void statusForOwnCallProcessed() throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);
    callSessionOwnedBy(TENANT_A);

    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + QUERY_A, statusParams())).isEqualTo(204);
    verify(adapter).handleWebhookStatusUpdate(any(), any(), any(), any(), eq(TENANT_A), any());
  }

  private void redisDown() {
    when(adapter.findSessionTenantId(CALL_SID)).thenThrow(new IllegalStateException("redis down"));
    when(ivrEngineService.findSessionTenantId(CALL_SID)).thenThrow(new IllegalStateException("redis down"));
  }

  @Test
  @DisplayName("Redis down: a globally signed /voice call is still routed")
  void redisDownGlobalVoiceStillHandled() throws Exception {
    redisDown();
    UUID queueId = UUID.randomUUID();
    when(routingService.resolveRoute(eq(TENANT_A), any(), any())).thenReturn(RouteResult.queue(queueId));
    when(ivrEngineService.routeDirectlyToQueue(any(), any(), any(), any(), any())).thenReturn("<Response/>");

    assertThat(sendSigned(GLOBAL_TOKEN, STATUS_PATH + "/voice" + QUERY_A, statusParams())).isEqualTo(200);
    verify(ivrEngineService).routeDirectlyToQueue(eq(CALL_SID), eq(TENANT_A), eq(queueId), any(), eq(BASE_URL));
  }

  @Test
  @DisplayName("unknown call owner rejects a tenant-signed request but not a globally signed one")
  void unknownOwnerRejectsTenantSignedOnly() throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);
    redisDown();

    assertThat(sendSigned(TENANT_TOKEN, STATUS_PATH + QUERY_A, statusParams())).isEqualTo(403);
    verify(adapter, never()).handleWebhookStatusUpdate(any(), any(), any(), any(), any(), any());
    assertThat(sendSigned(GLOBAL_TOKEN, STATUS_PATH + QUERY_A, statusParams())).isEqualTo(204);
  }

  @Test
  @DisplayName("readable foreign session is rejected even when the other store cannot be read")
  void foreignOwnerRejectedDespiteOtherStoreFailing() throws Exception {
    when(adapter.findSessionTenantId(CALL_SID)).thenThrow(new IllegalStateException("unreadable"));
    when(ivrEngineService.findSessionTenantId(CALL_SID)).thenReturn(Optional.of(TENANT_B));

    assertThat(sendSigned(GLOBAL_TOKEN, STATUS_PATH + QUERY_A, statusParams())).isEqualTo(403);
  }

  @ParameterizedTest
  @CsvSource({
      "/voice, CallSid", "/dtmf, CallSid", "'', CallSid", "/recording, CallSid",
      "/voicebot-recording, CallSid", "'', ConferenceSid", "/recording, ConferenceSid"})
  @DisplayName("a UUID (or any non-SID) as CallSid/ConferenceSid is rejected")
  void uuidSidRejected(String endpoint, String parameter) throws Exception {
    Map<String, String> params = statusParams();
    params.put(parameter, UUID.randomUUID().toString());
    String pathAndQuery = STATUS_PATH + endpoint + QUERY_A + "&callId=" + CALL_SID;

    assertThat(sendSigned(GLOBAL_TOKEN, pathAndQuery, params)).isEqualTo(403);
    verify(adapter, never()).handleWebhookStatusUpdate(any(), any(), any(), any(), any(), any());
    verifyNoInteractions(routingService, ivrEngineService);
  }

  @Test
  @DisplayName("voicebot callId query parameter must be a CallSid too")
  void uuidCallIdRejected() throws Exception {
    Map<String, String> params = statusParams();
    params.remove("CallSid");
    String pathAndQuery = STATUS_PATH + "/voicebot-recording" + QUERY_A + "&callId=" + UUID.randomUUID();

    assertThat(sendSigned(GLOBAL_TOKEN, pathAndQuery, params)).isEqualTo(403);
    verifyNoInteractions(ivrEngineService);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/voice", "/dtmf", "/voicebot-recording"})
  @DisplayName("TwiML endpoints cannot drive another tenant's IVR session")
  void ivrOfForeignCallRejected(String endpoint) throws Exception {
    tenantHasOwnToken(TENANT_A, TENANT_TOKEN);
    when(ivrEngineService.findSessionTenantId(CALL_SID)).thenReturn(Optional.of(TENANT_B));
    String pathAndQuery = STATUS_PATH + endpoint + QUERY_A + "&callId=" + CALL_SID;

    assertThat(sendSigned(TENANT_TOKEN, pathAndQuery, statusParams())).isEqualTo(403);
    verify(ivrEngineService, never()).handleDtmfAndBuildTwiml(any(), any(), any(), any());
    verify(ivrEngineService, never()).handleVoicebotRecordingAndBuildTwiml(any(), any(), any(), any(), any());
    verifyNoInteractions(routingService);
  }
}
