package com.contactcenter.api.telephony;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.api.contact.dto.ContactResponse;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.exception.ContactAccessDeniedException;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.websocket.WebSocketEvent;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.support.RedisTestContainer;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.domain.telephony.CallAccessGuard;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-316 / BE-361: HTTP contract of {@link AgentCallController} with the real {@link CallAccessGuard}: the
 * adapter and the contact service are never reached for a call the agent has no right to.
 */
@WebMvcTest(controllers = AgentCallController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = AgentCallControllerAccessMvcTest.MinimalBootConfig.class)
@DisplayName("AgentCallController - wlasnosc polaczenia (BE-316, BE-361)")
class AgentCallControllerAccessMvcTest {

    // Deliberately NOT @SpringBootConfiguration: a second one in the same package breaks the config search of
    // other tests ("Found multiple @SpringBootConfiguration"), depending on class order. Referenced explicitly below.
    @Configuration
    @EnableAutoConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({AgentCallController.class, CallAccessGuard.class, GlobalExceptionHandler.class,
            AgentAnswerClaims.class})
    static class MinimalBootConfig {
        /** Real Redis: the FE-226 claims are Lua scripts. */
        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return RedisTestContainer.stringTemplate();
        }
    }

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CONTACT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ME = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID OTHER = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String SID = "CA111";
    private static final String CALLS = "/api/telephony/calls/";

    @Autowired private MockMvc mockMvc;
    @Autowired private StringRedisTemplate redis;

    @MockitoBean private WebSocketEventBroadcaster broadcaster;

    @MockitoBean private com.contactcenter.domain.telephony.outbound.OutboundCallService outboundCallService;
    @MockitoBean private com.contactcenter.domain.idempotency.IdempotencyService idempotencyService;
    @MockitoBean private TelephonyAdapter telephonyAdapter;
    @MockitoBean private ContactService contactService;
    @MockitoBean private TenantTwilioConfigService tenantTwilioConfigService;
    @MockitoBean private TwilioProperties twilioProperties;
    @MockitoBean private com.contactcenter.domain.telephony.ringfirst.RingFirstService ringFirstService;

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId(TENANT);
        TenantContext.setUserId(ME);
        TenantContext.setUserRole("AGENT");
        // ids are constants: claims of the previous test must not leak into this one
        Set<String> claims = redis.keys("call-*-claim:" + TENANT + ":*");
        redis.delete(claims);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void givenCall(UUID contactAgent, UUID sessionAgent, String status) {
        Contact c = Contact.builder().contactId(CONTACT).tenantId(TENANT).agentId(contactAgent)
                .channel("PHONE").status(status).direction("INBOUND").build();
        CallSession s = CallSession.builder().callId(SID).tenantId(TENANT).agentId(sessionAgent).contactId(CONTACT)
                .status(CallSession.CallStatus.RINGING).build();
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(c));
        when(contactService.findCallSidByContactId(CONTACT, TENANT)).thenReturn(Optional.of(SID));
        when(contactService.findByChannelMetadataValue("sip_call_id", SID, TENANT)).thenReturn(List.of(c));
        when(telephonyAdapter.getSession(SID)).thenReturn(Optional.of(s));
        when(telephonyAdapter.getCallSession(SID)).thenReturn(s);
    }

    // --- BE-361 ---------------------------------------------------------------------------------

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("hangup/hold/mute/session on a foreign call: 403 and the adapter is never touched")
    void foreignCallIsForbidden() throws Exception {
        givenCall(OTHER, OTHER, "ACTIVE");

        mockMvc.perform(post(CALLS + CONTACT + "/hangup")).andExpect(status().isForbidden());
        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isForbidden());
        mockMvc.perform(post(CALLS + SID + "/hold")).andExpect(status().isForbidden());
        mockMvc.perform(post(CALLS + SID + "/mute")).andExpect(status().isForbidden());
        mockMvc.perform(get(CALLS + SID + "/session")).andExpect(status().isForbidden());

        verify(telephonyAdapter, never()).hangupCall(anyString());
        verify(telephonyAdapter, never()).holdCall(anyString(), anyBoolean());
        verify(telephonyAdapter, never()).muteCall(anyString(), anyBoolean());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("own call: hangup 204, hold 204, mute 204, session 200")
    void ownCallWorks() throws Exception {
        givenCall(ME, null, "ACTIVE");

        mockMvc.perform(post(CALLS + CONTACT + "/hangup")).andExpect(status().isNoContent());
        mockMvc.perform(post(CALLS + SID + "/hold")).andExpect(status().isNoContent());
        mockMvc.perform(post(CALLS + SID + "/mute")).andExpect(status().isNoContent());
        mockMvc.perform(get(CALLS + SID + "/session")).andExpect(status().isOk());

        verify(telephonyAdapter).hangupCall(SID);
        verify(telephonyAdapter).holdCall(SID, true);
        verify(telephonyAdapter).muteCall(SID, true);
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    @DisplayName("SUPERVISOR keeps tenant-wide access to any call")
    void supervisorMayActOnAnyCall() throws Exception {
        TenantContext.setUserRole("SUPERVISOR");
        givenCall(OTHER, OTHER, "ACTIVE");

        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isNoContent());
        mockMvc.perform(get(CALLS + SID + "/session")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("call of another tenant or unknown call: 404 for every role, nothing executed")
    void foreignTenantCallIsNotFound() throws Exception {
        TenantContext.setUserRole("ADMIN");
        CallSession foreign = CallSession.builder().callId(SID).tenantId(UUID.randomUUID())
                .status(CallSession.CallStatus.ACTIVE).build();
        when(telephonyAdapter.getSession(SID)).thenReturn(Optional.of(foreign));
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.empty());

        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isNotFound());
        mockMvc.perform(post(CALLS + CONTACT + "/hold")).andExpect(status().isNotFound());
        mockMvc.perform(get(CALLS + SID + "/session")).andExpect(status().isNotFound());
        verify(telephonyAdapter, never()).hangupCall(anyString());
    }

    // --- BE-433: a dialer / callback call offered by a server-dialled leg ----------------------------

    private void givenOffer(boolean web, UUID legAgent, com.contactcenter.domain.telephony.ringfirst.AgentLegStatus st) {
        givenCall(ME, ME, "QUEUED");
        when(ringFirstService.findCurrentAttempt(TENANT, CONTACT)).thenReturn(Optional.of(
                com.contactcenter.domain.telephony.ringfirst.AgentLeg.builder()
                        .attemptId(UUID.randomUUID()).tenantId(TENANT).contactId(CONTACT).agentId(legAgent)
                        .status(st).outbound(true).takeover(true).web(web).build()));
    }

    private static final com.contactcenter.domain.telephony.ringfirst.AgentLegStatus RINGING =
            com.contactcenter.domain.telephony.ringfirst.AgentLegStatus.RINGING;
    private static final com.contactcenter.domain.telephony.ringfirst.AgentLegStatus ENDED =
            com.contactcenter.domain.telephony.ringfirst.AgentLegStatus.ENDED;

    private void expectRefused(String action, String error) throws Exception {
        mockMvc.perform(post(CALLS + SID + "/" + action)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(error));
    }

    private void verifyCustomerUntouched() {
        verify(telephonyAdapter, never()).answerCall(anyString(), any());
        verify(telephonyAdapter, never()).hangupCall(anyString());
        verify(contactService, never()).assignAgent(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("dzwoni telefon: answer / reject / hangup ze starej karty -> 409 OFFERED_ON_PHONE")
    void phoneOfferIsOutOfReachOfTheBrowser() throws Exception {
        givenOffer(false, ME, RINGING);

        expectRefused("answer", "OFFERED_ON_PHONE");
        expectRefused("reject", "OFFERED_ON_PHONE");
        expectRefused("hangup", "OFFERED_ON_PHONE");
        verifyCustomerUntouched();
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("noga zakonczona (czeka na ponowienie) albo juz innego agenta: nic nie rozlacza klienta")
    void aGoneOfferNeverDisconnectsTheCustomer() throws Exception {
        givenOffer(false, ME, ENDED);
        expectRefused("answer", "OFFER_GONE");
        expectRefused("hangup", "OFFER_GONE");

        givenOffer(true, OTHER, ENDED);
        expectRefused("answer", "OFFER_GONE");
        expectRefused("reject", "OFFER_GONE");
        expectRefused("hangup", "OFFER_GONE");
        verifyCustomerUntouched();
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("oferta WEB: answer tylko zapisuje odebranie (200), hangup przed polaczeniem -> CALL_NOT_CONNECTED")
    void browserOfferAnswerOnlyClaims() throws Exception {
        givenOffer(true, ME, RINGING);

        mockMvc.perform(post(CALLS + SID + "/answer")).andExpect(status().isOk());

        expectRefused("hangup", "CALL_NOT_CONNECTED");
        expectRefused("reject", "ALREADY_ANSWERED");
        verifyCustomerUntouched();
        verify(ringFirstService, never()).declineWebOffer(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("oferta WEB: reject konczy tylko noge agenta (204); na zakonczonej nodze 204 bez skutku")
    void browserOfferRejectDeclinesTheLeg() throws Exception {
        givenOffer(true, ME, RINGING);
        when(ringFirstService.declineWebOffer(TENANT, CONTACT, ME)).thenReturn(true);
        mockMvc.perform(post(CALLS + SID + "/reject")).andExpect(status().isNoContent());
        verify(ringFirstService).declineWebOffer(TENANT, CONTACT, ME);

        givenOffer(true, ME, ENDED);
        mockMvc.perform(post(CALLS + SID + "/reject")).andExpect(status().isNoContent());
        verify(ringFirstService).declineWebOffer(TENANT, CONTACT, ME);
        verifyCustomerUntouched();
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("oferta WEB: odrzucenie, ktore niczego nie odrzucilo, to 409, nie 204")
    void aRejectThatDeclinedNothingIsNotASuccess() throws Exception {
        givenOffer(true, ME, RINGING);
        when(ringFirstService.declineWebOffer(TENANT, CONTACT, ME)).thenReturn(false);

        expectRefused("reject", "OFFER_GONE");
        verifyCustomerUntouched();
    }

    // --- BE-466: cancelling a consultation while it is being bridged --------------------------------

    private CallSession consultationLeg() {
        givenCall(ME, null, "ACTIVE");
        CallSession leg = CallSession.builder().callId(SID).tenantId(TENANT).agentId(OTHER).contactId(CONTACT)
                .direction("CONSULTATION").status(CallSession.CallStatus.ACTIVE).build();
        when(telephonyAdapter.getSession(SID)).thenReturn(Optional.of(leg));
        return leg;
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-466: hangup of a consultation leg that is being bridged -> 409, the leg is not touched")
    void cancelDuringBridgeIsRefused() throws Exception {
        consultationLeg();
        org.mockito.Mockito.doThrow(new com.contactcenter.domain.exception.InvalidOperationException("in progress"))
                .when(contactService).runUnlessBridging(org.mockito.ArgumentMatchers.eq(TENANT),
                        org.mockito.ArgumentMatchers.eq(SID), org.mockito.ArgumentMatchers.any());

        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isConflict());

        verify(telephonyAdapter, never()).hangupCall(anyString());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-466: bridge finished between the check and the lock -> 403, Agent 2 is not cut off")
    void cancelAfterBridgeIsForbidden() throws Exception {
        CallSession leg = consultationLeg();
        org.mockito.Mockito.doAnswer(inv -> {
            when(telephonyAdapter.getSession(SID)).thenReturn(Optional.of(
                    leg.withContactId(UUID.randomUUID()).withDirection(null)));
            inv.<Runnable>getArgument(2).run();
            return null;
        }).when(contactService).runUnlessBridging(org.mockito.ArgumentMatchers.eq(TENANT),
                org.mockito.ArgumentMatchers.eq(SID), org.mockito.ArgumentMatchers.any());

        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isForbidden());

        verify(telephonyAdapter, never()).hangupCall(anyString());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-466: cancelling a consultation with no bridge running hangs the leg up")
    void cancelConsultationWorks() throws Exception {
        consultationLeg();
        org.mockito.Mockito.doAnswer(inv -> {
            inv.<Runnable>getArgument(2).run();
            return null;
        }).when(contactService).runUnlessBridging(org.mockito.ArgumentMatchers.eq(TENANT),
                org.mockito.ArgumentMatchers.eq(SID), org.mockito.ArgumentMatchers.any());

        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isNoContent());

        verify(telephonyAdapter).hangupCall(SID);
    }

    private void lockIsFree() {
        org.mockito.Mockito.doAnswer(inv -> {
            inv.<Runnable>getArgument(2).run();
            return null;
        }).when(contactService).runUnlessBridging(org.mockito.ArgumentMatchers.eq(TENANT),
                org.mockito.ArgumentMatchers.eq(SID), org.mockito.ArgumentMatchers.any());
    }

    private void handoverOutcomeUnknown() {
        org.mockito.Mockito.doThrow(new TelephonyAdapter.CallStateUnknownException(SID, "unknown", null))
                .when(telephonyAdapter).requireCustomerNotHandedOver(SID);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-466: unknown bridge outcome -> the initiator can end neither the main call nor the consultation")
    void initiatorHangupIsGuardedWhileOutcomeUnknown() throws Exception {
        givenCall(ME, null, "ACTIVE");
        handoverOutcomeUnknown();
        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isBadGateway());

        consultationLeg();
        lockIsFree();
        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isBadGateway());

        verify(telephonyAdapter, never()).hangupCall(anyString());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-466: the consulted agent ends their own leg normally, whatever the outcome")
    void consultedAgentHangupIsNotGuarded() throws Exception {
        CallSession leg = consultationLeg();
        when(telephonyAdapter.getSession(SID)).thenReturn(Optional.of(leg.withAgentId(ME)));
        lockIsFree();
        handoverOutcomeUnknown();

        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isNoContent());

        verify(telephonyAdapter).hangupCall(SID);
    }

    // --- BE-316: answer ----------------------------------------------------------------------------

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("answer: routed call offered to the agent -> 200 and assignAgent")
    void answerRoutedCall() throws Exception {
        givenCall(ME, null, "ASSIGNED");
        when(contactService.assignAgent(CONTACT, TENANT, ME)).thenReturn(org.mockito.Mockito.mock(ContactResponse.class));

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isOk());
        mockMvc.perform(post(CALLS + SID + "/answer")).andExpect(status().isOk());

        verify(telephonyAdapter, org.mockito.Mockito.times(2)).answerCall(SID, ME);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("answer: call not offered to the agent -> 409, adapter and assignAgent untouched")
    void answerNotOfferedIsRefused() throws Exception {
        givenCall(null, null, "QUEUED");

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isConflict());
        givenCall(OTHER, null, "ASSIGNED");
        mockMvc.perform(post(CALLS + SID + "/answer")).andExpect(status().isConflict());

        verify(telephonyAdapter, never()).answerCall(anyString(), any());
        verify(contactService, never()).assignAgent(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-355 answer: MOBILE agent without a live device -> 409 NO_DIAL_TARGET, assignAgent never runs")
    void answerWithoutDialTargetIsConflict() throws Exception {
        givenCall(ME, null, "ASSIGNED");
        org.mockito.Mockito.doThrow(new TelephonyAdapter.NoDialTargetException(SID, ME))
                .when(telephonyAdapter).answerCall(SID, ME);

        mockMvc.perform(post(CALLS + SID + "/answer"))
                .andExpect(status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value("NO_DIAL_TARGET"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("no-dial-target")));

        verify(contactService, never()).assignAgent(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-356 answer: agent na kanale MOBILE (noga ring-first dzwoni) -> 409 ANSWER_ON_MOBILE, assignAgent nie rusza")
    void answerOnMobileIsConflict() throws Exception {
        givenCall(ME, null, "ASSIGNED");
        org.mockito.Mockito.doThrow(new TelephonyAdapter.AnswerOnMobileException(SID, ME))
                .when(telephonyAdapter).answerCall(SID, ME);

        mockMvc.perform(post(CALLS + SID + "/answer"))
                .andExpect(status().isConflict())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value("ANSWER_ON_MOBILE"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("answer-on-mobile")));

        verify(contactService, never()).assignAgent(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("answer: consultation target answers the leg without taking over the initiator's contact")
    void answerConsultationLeg() throws Exception {
        Contact original = Contact.builder().contactId(CONTACT).tenantId(TENANT).agentId(OTHER)
                .channel("PHONE").status("ACTIVE").build();
        CallSession leg = CallSession.builder().callId("CA222").tenantId(TENANT).agentId(ME).contactId(CONTACT)
                .direction("CONSULTATION").status(CallSession.CallStatus.RINGING).build();
        when(telephonyAdapter.getSession("CA222")).thenReturn(Optional.of(leg));
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(original));
        when(contactService.findByChannelMetadataValue("sip_call_id", "CA222", TENANT)).thenReturn(List.of());

        mockMvc.perform(post(CALLS + "CA222/answer")).andExpect(status().isOk());

        verify(telephonyAdapter).answerCall("CA222", ME);
        verify(contactService, never()).assignAgent(any(), any(), any());
    }

    // --- transfer / bridge: ownership stays enforced by the service -------------------------------------

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("transfer and bridge of a foreign call: the service refusal reaches the client as 409")
    void transferAndBridgeRefusalPropagates() throws Exception {
        when(contactService.initiateTransfer(anyString(), any(), any(), any()))
                .thenThrow(new InvalidOperationException("Agent nie jest właścicielem kontaktu"));
        org.mockito.Mockito.doThrow(new InvalidOperationException("Agent nie jest właścicielem kontaktu"))
                .when(contactService).bridgeCalls(anyString(), anyString(), any(), any());

        mockMvc.perform(post(CALLS + CONTACT + "/transfer").contentType("application/json")
                        .content("{\"targetType\":\"QUEUE\",\"transferType\":\"BLIND\","
                                + "\"queueId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(post(CALLS + CONTACT + "/bridge/CA222")).andExpect(status().isConflict());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-356 transfer: target agent on the MOBILE channel -> 409 TRANSFER_TO_MOBILE_UNSUPPORTED (both types)")
    void transferToMobileAgentIsConflict() throws Exception {
        when(contactService.initiateTransfer(anyString(), any(), any(), any()))
                .thenThrow(new TelephonyAdapter.TransferToMobileUnsupportedException(SID, OTHER));

        for (String type : new String[] {"BLIND", "ATTENDED"}) {
            mockMvc.perform(post(CALLS + CONTACT + "/transfer").contentType("application/json")
                            .content("{\"targetType\":\"AGENT\",\"transferType\":\"" + type + "\","
                                    + "\"agentId\":\"" + OTHER + "\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                            .jsonPath("$.code").value("TRANSFER_TO_MOBILE_UNSUPPORTED"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                            .jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("transfer-to-mobile-unsupported")));
        }
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-311: hangup with unknown Twilio state -> 502 TELEPHONY_UNAVAILABLE (not a false 204)")
    void hangupWithUnknownStateIs502() throws Exception {
        givenCall(ME, null, "ACTIVE");
        org.mockito.Mockito.doThrow(new TelephonyAdapter.CallStateUnknownException(SID, "no answer",
                new RuntimeException())).when(telephonyAdapter).hangupCall(SID);

        mockMvc.perform(post(CALLS + SID + "/hangup"))
                .andExpect(status().isBadGateway())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value("TELEPHONY_UNAVAILABLE"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-311: other TelephonyException on hangup keeps the idempotent 204")
    void hangupWithOtherTelephonyExceptionStays204() throws Exception {
        givenCall(ME, null, "ACTIVE");
        org.mockito.Mockito.doThrow(new TelephonyAdapter.TelephonyException(SID, "session gone"))
                .when(telephonyAdapter).hangupCall(SID);

        mockMvc.perform(post(CALLS + SID + "/hangup")).andExpect(status().isNoContent());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-311: ad hoc outbound call, lost outcome (ApiConnectionException) -> 502 CALL_OUTCOME_UNKNOWN")
    void outboundWithUnknownOutcomeIs502() throws Exception {
        when(tenantTwilioConfigService.getDecryptedConfig(any())).thenReturn(Optional.empty());
        when(twilioProperties.getPhoneNumber()).thenReturn("+48111000111");
        when(outboundCallService.placeAdHocCall(any(), any(), any(), any(), any()))
                .thenThrow(new com.contactcenter.domain.exception.CallOutcomeUnknownException("unknown",
                        new com.twilio.exception.ApiConnectionException("timeout")));

        mockMvc.perform(post("/api/telephony/calls/outbound")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumber\":\"+48987654321\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value("CALL_OUTCOME_UNKNOWN"));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-311: ApiConnectionException outside the outbound sites -> neutral 502 TWILIO_NO_RESPONSE")
    void connectionExceptionElsewhereIsNeutral502() throws Exception {
        givenCall(ME, null, "ACTIVE");
        org.mockito.Mockito.doThrow(new com.twilio.exception.ApiConnectionException("no response"))
                .when(telephonyAdapter).holdCall(SID, true);

        mockMvc.perform(post(CALLS + SID + "/hold"))
                .andExpect(status().isBadGateway())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value("TWILIO_NO_RESPONSE"));
    }

    // --- FE-226: reject of a stale ringing copy ------------------------------------------------------

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: reject of an unanswered call -> 204, hung up like /hangup")
    void rejectUnansweredCall() throws Exception {
        givenCall(ME, null, "ASSIGNED");

        mockMvc.perform(post(CALLS + CONTACT + "/reject")).andExpect(status().isNoContent());

        verify(telephonyAdapter).requireCustomerNotHandedOver(SID);
        verify(telephonyAdapter).hangupCall(SID);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: reject after answer -> 409 ALREADY_ANSWERED, also after a transfer; tabs are told once")
    void rejectAfterAnswer() throws Exception {
        givenAnswerableCall();

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isOk());
        expectAlreadyAnswered(CONTACT.toString());
        expectAlreadyAnswered(SID);
        givenCall(OTHER, OTHER, "COMPLETED"); // transferred away and finished: ownership is gone
        expectAlreadyAnswered(CONTACT.toString());

        verify(telephonyAdapter, never()).hangupCall(anyString());
        ArgumentCaptor<WebSocketEvent> event = ArgumentCaptor.forClass(WebSocketEvent.class);
        verify(broadcaster).sendToUser(org.mockito.ArgumentMatchers.eq(ME), event.capture());
        assertThat(event.getValue().eventType()).isEqualTo("CALL_ANSWERED_BY_AGENT");
        assertThat(event.getValue().payload())
                .isEqualTo(new WebSocketEvent.CallAnsweredByAgentPayload(CONTACT.toString(), CONTACT.toString(), null));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: the answer of one agent does not stop the next agent from rejecting their own copy")
    void nextAgentMayReject() throws Exception {
        givenAnswerableCall();
        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isOk());

        TenantContext.setUserId(OTHER);
        givenCall(OTHER, null, "ASSIGNED");

        mockMvc.perform(post(CALLS + CONTACT + "/reject")).andExpect(status().isNoContent());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226 race: reject while the answer is connecting -> 409 ANSWER_IN_PROGRESS, nothing touched")
    void rejectDuringAnswer() throws Exception {
        givenAnswerableCall();
        doAnswer(inv -> {
            expectRejectRefused(CONTACT.toString(), "ANSWER_IN_PROGRESS");
            return null;
        }).when(telephonyAdapter).answerCall(SID, ME);

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isOk());

        verify(telephonyAdapter, never()).hangupCall(anyString());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226 race: answer while the reject is hanging up -> 409 CALL_BEING_REJECTED, not connected")
    void answerDuringReject() throws Exception {
        givenAnswerableCall();
        doAnswer(inv -> {
            mockMvc.perform(post(CALLS + CONTACT + "/answer"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value("CALL_BEING_REJECTED"));
            return null;
        }).when(telephonyAdapter).hangupCall(SID);

        mockMvc.perform(post(CALLS + CONTACT + "/reject")).andExpect(status().isNoContent());

        verify(telephonyAdapter, never()).answerCall(anyString(), any());
        verify(contactService, never()).assignAgent(any(), any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: a failed answer releases the claim, the call stays rejectable")
    void failedAnswerReleasesClaim() throws Exception {
        givenAnswerableCall();
        doThrow(new TelephonyAdapter.NoDialTargetException(SID, ME)).when(telephonyAdapter).answerCall(SID, ME);

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isConflict());
        mockMvc.perform(post(CALLS + CONTACT + "/reject")).andExpect(status().isNoContent());

        verify(telephonyAdapter).hangupCall(SID);
        verify(broadcaster, never()).sendToUser(any(), any());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: audio connected but the contact update failed -> still not rejectable")
    void connectedAnswerKeepsClaim() throws Exception {
        givenAnswerableCall();
        when(contactService.assignAgent(CONTACT, TENANT, ME)).thenThrow(new InvalidOperationException("closed"));

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isConflict());

        expectAlreadyAnswered(CONTACT.toString());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: consulted agent who answered cannot reject, neither before nor after the bridge")
    void consultationAnswer() throws Exception {
        CallSession leg = consultationLeg();
        TenantContext.setUserId(OTHER);
        mockMvc.perform(post(CALLS + SID + "/answer")).andExpect(status().isOk());

        expectAlreadyAnswered(SID);
        UUID bridged = UUID.randomUUID();
        when(telephonyAdapter.getSession(SID))
                .thenReturn(Optional.of(leg.withContactId(bridged).withDirection(null)));
        when(contactService.findContactEntity(bridged, TENANT)).thenReturn(Optional.of(Contact.builder()
                .contactId(bridged).tenantId(TENANT).agentId(OTHER).channel("PHONE").status("ACTIVE").build()));
        when(contactService.findCallSidByContactId(bridged, TENANT)).thenReturn(Optional.of(SID));
        expectAlreadyAnswered(bridged.toString());

        verify(telephonyAdapter, never()).hangupCall(anyString());
    }

    private void givenAnswerableCall() {
        givenCall(ME, null, "ASSIGNED");
        when(contactService.assignAgent(CONTACT, TENANT, ME)).thenReturn(org.mockito.Mockito.mock(ContactResponse.class));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: outbound customer-first (adapter no-op) refused by the contact -> claim released")
    void refusedNoOpAnswerReleasesClaim() throws Exception {
        givenOutboundCustomerAnswered();
        when(contactService.assignAgent(CONTACT, TENANT, ME)).thenThrow(new InvalidOperationException("closed"));

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isConflict());

        mockMvc.perform(post(CALLS + CONTACT + "/reject")).andExpect(status().isNoContent());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: outbound customer-first with a server error -> the client stays on the call, not rejectable")
    void failedNoOpAnswerKeepsClaim() throws Exception {
        givenOutboundCustomerAnswered();
        when(contactService.assignAgent(CONTACT, TENANT, ME))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"));

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().is5xxServerError());

        expectAlreadyAnswered(CONTACT.toString());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: session.answeredByAgent is true only after a confirmed answer of the requesting agent")
    void sessionAnsweredByAgent() throws Exception {
        givenAnswerableCall();
        doAnswer(inv -> {
            expectAnsweredByAgent(SID, false); // the answer is still in flight
            return null;
        }).when(telephonyAdapter).answerCall(SID, ME);
        expectAnsweredByAgent(SID, false);

        mockMvc.perform(post(CALLS + CONTACT + "/answer")).andExpect(status().isOk());

        expectAnsweredByAgent(SID, true);
        expectAnsweredByAgent(CONTACT.toString(), true);
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("FE-226: session.answeredByAgent of a consultation leg is the consulted agent's own answer")
    void consultationSessionAnsweredByAgent() throws Exception {
        consultationLeg();
        TenantContext.setUserId(OTHER);
        expectAnsweredByAgent(SID, false);

        mockMvc.perform(post(CALLS + SID + "/answer")).andExpect(status().isOk());

        expectAnsweredByAgent(SID, true);
    }

    // --- BE-471 ---------------------------------------------------------------------------------

    private static final String HEADER = "X-Answer-Attempt-Id";
    private static final String FIRST = "aaaaaaaa-1111-4111-8111-111111111111";
    private static final String SECOND = "BBBBBBBB-2222-4222-8222-222222222222";

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: the first attempt id is returned by every later answer, the session and the event")
    void firstAttemptIdWins() throws Exception {
        givenAnswerableCall();

        answerWith(FIRST).andExpect(status().isOk()).andExpect(jsonPath("$.answeredByAttemptId").value(FIRST));
        answerWith(SECOND).andExpect(status().isOk()).andExpect(jsonPath("$.answeredByAttemptId").value(FIRST));
        answerWith(null).andExpect(status().isOk()).andExpect(jsonPath("$.answeredByAttemptId").value(FIRST));

        mockMvc.perform(get(CALLS + CONTACT + "/session"))
                .andExpect(jsonPath("$.answeredByAttemptId").value(FIRST));
        ArgumentCaptor<WebSocketEvent> event = ArgumentCaptor.forClass(WebSocketEvent.class);
        verify(broadcaster, org.mockito.Mockito.times(3))
                .sendToUser(org.mockito.ArgumentMatchers.eq(ME), event.capture());
        assertThat(event.getAllValues()).allSatisfy(e -> assertThat(e.payload()).isEqualTo(
                new WebSocketEvent.CallAnsweredByAgentPayload(CONTACT.toString(), CONTACT.toString(), FIRST)));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: the contact fields stay flat in the answer body")
    void answerBodyIsFlat() throws Exception {
        givenCall(ME, null, "ASSIGNED");
        when(contactService.assignAgent(CONTACT, TENANT, ME)).thenReturn(ContactResponse.from(Contact.builder()
                .contactId(CONTACT).tenantId(TENANT).agentId(ME).channel("PHONE").status("ACTIVE").build()));

        answerWith(FIRST).andExpect(status().isOk())
                .andExpect(jsonPath("$.contactId").value(CONTACT.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.answeredByAttemptId").value(FIRST))
                .andExpect(jsonPath("$.contact").doesNotExist());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: a first answer without an id leaves it empty for good")
    void answerWithoutAttemptId() throws Exception {
        givenAnswerableCall();

        answerWith(null).andExpect(status().isOk()).andExpect(jsonPath("$.answeredByAttemptId").doesNotExist());
        answerWith(SECOND).andExpect(status().isOk()).andExpect(jsonPath("$.answeredByAttemptId").doesNotExist());
        mockMvc.perform(get(CALLS + SID + "/session"))
                .andExpect(jsonPath("$.answeredByAgent").value(true))
                .andExpect(jsonPath("$.answeredByAttemptId").doesNotExist());
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: a failed attempt stores nothing, the next one wins")
    void failedAttemptNotStored() throws Exception {
        givenAnswerableCall();
        doThrow(new TelephonyAdapter.NoDialTargetException(SID, ME)).doNothing()
                .when(telephonyAdapter).answerCall(SID, ME);

        answerWith(FIRST).andExpect(status().isConflict());
        mockMvc.perform(get(CALLS + SID + "/session"))
                .andExpect(jsonPath("$.answeredByAttemptId").doesNotExist());
        answerWith(SECOND).andExpect(status().isOk()).andExpect(jsonPath("$.answeredByAttemptId").value(SECOND));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: a server error with the agent already connected keeps that attempt id")
    void serverErrorKeepsAttemptId() throws Exception {
        givenAnswerableCall();
        when(contactService.assignAgent(CONTACT, TENANT, ME))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"));

        answerWith(FIRST).andExpect(status().is5xxServerError());

        mockMvc.perform(get(CALLS + SID + "/session"))
                .andExpect(jsonPath("$.answeredByAttemptId").value(FIRST));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: a 4xx with the agent already connected stores no id, the call stays answered")
    void clientErrorStoresNoAttemptId() throws Exception {
        givenCall(ME, null, "ASSIGNED");
        for (RuntimeException refusal : List.of(
                new InvalidOperationException("closed"),
                new jakarta.persistence.EntityNotFoundException("gone"),
                new com.contactcenter.domain.exception.ContactAccessDeniedException("other agent"),
                new org.springframework.dao.DataIntegrityViolationException("constraint"),
                new org.springframework.dao.OptimisticLockingFailureException("stale"))) {
            redis.delete(redis.keys("call-*-claim:" + TENANT + ":*"));
            org.mockito.Mockito.reset(contactService);
            givenCall(ME, null, "ASSIGNED");
            when(contactService.assignAgent(CONTACT, TENANT, ME)).thenThrow(refusal);

            answerWith(FIRST).andExpect(status().is4xxClientError());

            mockMvc.perform(get(CALLS + SID + "/session"))
                    .andExpect(jsonPath("$.answeredByAgent").value(true))
                    .andExpect(jsonPath("$.answeredByAttemptId").doesNotExist());
        }

        // the next successful answer is the first confirmed one
        org.mockito.Mockito.reset(contactService);
        givenAnswerableCall();
        answerWith(SECOND).andExpect(status().isOk()).andExpect(jsonPath("$.answeredByAttemptId").value(SECOND));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: a consultation leg carries the id in the body, the session and the event")
    void consultationAttemptId() throws Exception {
        consultationLeg();
        TenantContext.setUserId(OTHER);
        when(contactService.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(Contact.builder()
                .contactId(CONTACT).tenantId(TENANT).agentId(ME).channel("PHONE").status("ACTIVE").build()));

        mockMvc.perform(post(CALLS + SID + "/answer").header(HEADER, FIRST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answeredByAttemptId").value(FIRST));

        mockMvc.perform(get(CALLS + SID + "/session"))
                .andExpect(jsonPath("$.answeredByAttemptId").value(FIRST));
        ArgumentCaptor<WebSocketEvent> event = ArgumentCaptor.forClass(WebSocketEvent.class);
        verify(broadcaster).sendToUser(org.mockito.ArgumentMatchers.eq(OTHER), event.capture());
        assertThat(event.getValue().payload())
                .isEqualTo(new WebSocketEvent.CallAnsweredByAgentPayload(SID, null, FIRST));
    }

    @Test
    @WithMockUser(roles = "AGENT")
    @DisplayName("BE-471: an invalid attempt id -> 400, the call is not touched")
    void invalidAttemptId() throws Exception {
        givenAnswerableCall();

        for (String bad : List.of("", "abc", "1-1-1-1-1", FIRST + "0", FIRST + "," + FIRST)) {
            answerWith(bad).andExpect(status().isBadRequest());
        }

        verify(telephonyAdapter, never()).answerCall(anyString(), any());
        verify(contactService, never()).assignAgent(any(), any(), any());
        verify(broadcaster, never()).sendToUser(any(), any());
        mockMvc.perform(post(CALLS + CONTACT + "/reject")).andExpect(status().isNoContent());
    }

    private org.springframework.test.web.servlet.ResultActions answerWith(String attemptId) throws Exception {
        var request = post(CALLS + CONTACT + "/answer");
        return mockMvc.perform(attemptId == null ? request : request.header(HEADER, attemptId));
    }

    private void expectAnsweredByAgent(String callId, boolean expected) throws Exception {
        mockMvc.perform(get(CALLS + callId + "/session"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answeredByAgent").value(expected));
    }

    private void givenOutboundCustomerAnswered() {
        givenCall(ME, ME, "ACTIVE");
        when(telephonyAdapter.getSession(SID)).thenReturn(Optional.of(CallSession.builder().callId(SID)
                .tenantId(TENANT).agentId(ME).contactId(CONTACT).direction("OUTBOUND")
                .status(CallSession.CallStatus.ACTIVE).build()));
    }

    private void expectAlreadyAnswered(String callId) throws Exception {
        expectRejectRefused(callId, "ALREADY_ANSWERED");
    }

    private void expectRejectRefused(String callId, String error) throws Exception {
        mockMvc.perform(post(CALLS + callId + "/reject"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(error));
    }
}
