package com.contactcenter.api.telephony;

import com.contactcenter.api.contact.dto.ContactResponse;
import com.contactcenter.api.contact.dto.CreateContactRequest;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.ivr.IvrEngineService;
import com.contactcenter.domain.recording.TwilioRecordingDownloadService;
import com.contactcenter.domain.routing.IncomingCallRoutingService;
import com.contactcenter.domain.routing.RouteResult;
import com.contactcenter.domain.telephony.TwilioTelephonyAdapter;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * BE-317: the voice webhook asks the contact service for the contact of the call keyed on the Call SID and builds the
 * TwiML (direct queue and IVR) and the call session from whatever contact it returns, i.e. the existing one on a
 * repeated request. A failing lookup keeps the degraded mode (the call is still handled, without a contact).
 */
@DisplayName("TwilioWebhookController /voice - idempotencja po CallSid (BE-317)")
class TwilioVoiceCallSidIdempotencyTest {

  private static final String BASE_URL = "https://cc.example.com";
  private static final String TOKEN = "global-auth-token";
  private static final String CALL_SID = "CA0123456789abcdef0123456789abcdef";
  private static final UUID TENANT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
  private static final String PATH = "/api/telephony/webhook/twilio/voice?tenantId=" + TENANT;

  private final TenantTwilioConfigService configService = mock(TenantTwilioConfigService.class);
  private final TwilioTelephonyAdapter adapter = mock(TwilioTelephonyAdapter.class);
  private final IvrEngineService ivrEngineService = mock(IvrEngineService.class);
  private final IncomingCallRoutingService routingService = mock(IncomingCallRoutingService.class);
  private final ContactService contactService = mock(ContactService.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    when(configService.getDecryptedConfig(any())).thenReturn(Optional.empty());
    TwilioProperties properties = new TwilioProperties();
    properties.setAuthToken(TOKEN);
    TwilioWebhookController controller = new TwilioWebhookController(
        adapter, ivrEngineService, routingService, contactService, mock(CustomerService.class),
        mock(TwilioRecordingDownloadService.class), properties,
        new TwilioWebhookSignatureVerifier(properties, configService, BASE_URL),
        mock(org.springframework.beans.factory.ObjectProvider.class));
    ReflectionTestUtils.setField(controller, "appBaseUrl", BASE_URL);
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  private static ContactResponse response(UUID contactId) {
    return new ContactResponse(contactId, TENANT, null, null, null, null, null, "PHONE", "INBOUND", "QUEUED",
        null, null, null, null, null, null, null, null, null, null, Map.of(), null, null, null);
  }

  private int voice() throws Exception {
    Map<String, String> params = new LinkedHashMap<>();
    params.put("CallSid", CALL_SID);
    params.put("CallStatus", "ringing");
    params.put("From", "+48111222333");
    params.put("To", "+48222333444");
    var request = post(URI.create(PATH)).contentType(MediaType.APPLICATION_FORM_URLENCODED);
    params.forEach(request::formField);
    request.header("X-Twilio-Signature", TwilioWebhookSignatureTest.sign(TOKEN, BASE_URL + PATH, params));
    return mvc.perform(request).andReturn().getResponse().getStatus();
  }

  @Test
  @DisplayName("direct queue: the contact of the call (here reused by a retry) feeds the TwiML and the session")
  void queuePathUsesTheContactOfTheCall() throws Exception {
    UUID queueId = UUID.randomUUID();
    UUID contactId = UUID.randomUUID();
    when(routingService.resolveRoute(eq(TENANT), any(), any())).thenReturn(RouteResult.queue(queueId));
    when(contactService.createContactForCall(any(), eq(TENANT), anyBoolean(), eq(CALL_SID)))
        .thenReturn(new ContactService.CallContact(response(contactId), false));
    when(ivrEngineService.routeDirectlyToQueue(any(), any(), any(), any(), any())).thenReturn("<Response/>");

    assertThat(voice()).isEqualTo(200);

    verify(contactService).createContactForCall(any(CreateContactRequest.class), eq(TENANT), eq(false), eq(CALL_SID));
    verify(ivrEngineService).routeDirectlyToQueue(CALL_SID, TENANT, queueId, contactId, BASE_URL);
    verify(adapter).registerIncomingCall(CALL_SID, "+48111222333", "+48222333444", TENANT, contactId);
  }

  @Test
  @DisplayName("IVR: the tree is started with the contact of the call and the contact enters as IVR")
  void ivrPathUsesTheContactOfTheCall() throws Exception {
    UUID ivrId = UUID.randomUUID();
    UUID contactId = UUID.randomUUID();
    when(routingService.resolveRoute(eq(TENANT), any(), any())).thenReturn(RouteResult.ivr(ivrId));
    when(contactService.createContactForCall(any(), eq(TENANT), anyBoolean(), eq(CALL_SID)))
        .thenReturn(new ContactService.CallContact(response(contactId), false));
    when(ivrEngineService.startIvrSessionAndBuildTwiml(any(), any(), any(), any(), any())).thenReturn("<Response/>");

    assertThat(voice()).isEqualTo(200);

    verify(contactService).createContactForCall(any(CreateContactRequest.class), eq(TENANT), eq(true), eq(CALL_SID));
    verify(ivrEngineService).startIvrSessionAndBuildTwiml(CALL_SID, TENANT, BASE_URL, contactId, ivrId);
  }

  @Test
  @DisplayName("failing lookup/creation: degraded mode, the call is still routed (without a contact)")
  void failingLookupKeepsDegradedMode() throws Exception {
    UUID queueId = UUID.randomUUID();
    when(routingService.resolveRoute(eq(TENANT), any(), any())).thenReturn(RouteResult.queue(queueId));
    when(contactService.createContactForCall(any(), any(), anyBoolean(), any()))
        .thenThrow(new IllegalStateException("db down"));
    when(ivrEngineService.routeDirectlyToQueue(any(), any(), any(), any(), any())).thenReturn("<Response/>");

    assertThat(voice()).isEqualTo(200);

    verify(ivrEngineService).routeDirectlyToQueue(CALL_SID, TENANT, queueId, null, BASE_URL);
  }
}
