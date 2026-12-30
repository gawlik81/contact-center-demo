package com.contactcenter.api;

import com.contactcenter.api.dialer.DialerController;
import com.contactcenter.api.dialer.dto.ManualCallRequest;
import com.contactcenter.api.dialer.dto.ManualCallResponse;
import com.contactcenter.domain.campaign.AgentGate;
import com.contactcenter.domain.campaign.Campaign;
import com.contactcenter.domain.campaign.CampaignService;
import com.contactcenter.domain.campaign.CampaignAssignmentService;
import com.contactcenter.domain.campaign.DialerCallbackHandler;
import com.contactcenter.domain.campaign.ProgressiveDialerService;
import com.contactcenter.domain.campaign.ScheduledCallbackService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.exception.AgentLockTimeoutException;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.sql.Timestamp;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * POST /api/dialer/manual/call - BE-230 gate mapping (AGENT_BUSY / RECORD_UNAVAILABLE -> 409, AGENT_LOCK_TIMEOUT -> 503
 * problem+json with a machine-readable {@code error} code) and the "no call without a reservation" invariant.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DialerController - manual call gate (BE-230 NF1)")
class DialerManualCallGateTest {

    private static final UUID TENANT_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID AGENT_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID CAMPAIGN_ID = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    private static final UUID RECORD_ID = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");

    @Mock private ProgressiveDialerService progressiveDialerService;
    @Mock private DialerCallbackHandler dialerCallbackHandler;
    @Mock private CampaignService campaignService;
    @Mock private CampaignAssignmentService campaignAssignmentService;
    @Mock private ScheduledCallbackService scheduledCallbackService;
    @Mock private TelephonyAdapter telephonyAdapter;
    @Mock private ContactService contactService;
    @Mock private UserService userService;
    @Mock private com.contactcenter.domain.telephony.outbound.OutboundCallService outboundCallService;
    @Mock private com.contactcenter.domain.idempotency.IdempotencyService idempotencyService;

    @InjectMocks
    private DialerController dialerController;

    private final ManualCallRequest request = new ManualCallRequest(CAMPAIGN_ID, RECORD_ID);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(dialerController)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.setTenantId(TENANT_ID);
        TenantContext.setUserId(AGENT_ID);
        Campaign campaign = Campaign.builder().campaignId(CAMPAIGN_ID).tenantId(TENANT_ID).name("manual")
                .status("RUNNING").dialerType("MANUAL").build();
        when(campaignService.findCampaignEntity(CAMPAIGN_ID, TENANT_ID)).thenReturn(Optional.of(campaign));
        when(progressiveDialerService.findRecordForManualDial(RECORD_ID, CAMPAIGN_ID, TENANT_ID))
                .thenReturn(Optional.of(Map.of("status", "PENDING", "phone", "+48500100200")));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private ResultActions postManualCall(AgentGate gate) throws Exception {
        when(progressiveDialerService.markRecordAsDialingForAgent(RECORD_ID, CAMPAIGN_ID, TENANT_ID, AGENT_ID))
                .thenReturn(gate);
        ResultActions result = mockMvc.perform(post("/api/dialer/manual/call").accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"campaignId\":\"" + CAMPAIGN_ID + "\",\"recordId\":\"" + RECORD_ID + "\"}"));
        // a refused claim never reaches the telephony adapter
        verify(telephonyAdapter, never()).initiateCall(any(), any(), any(), any(), any(), any());
        return result;
    }

    @Test
    @DisplayName("BUSY -> 409 problem+json, error=AGENT_BUSY, bez polaczenia")
    void busyAgentIsRefusedWith409() throws Exception {
        postManualCall(AgentGate.BUSY)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("AGENT_BUSY"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("aktywne połączenie")));
    }

    @Test
    @DisplayName("RECORD_UNAVAILABLE -> 409 problem+json, error=RECORD_UNAVAILABLE, bez polaczenia")
    void unavailableRecordIsRefusedWith409() throws Exception {
        postManualCall(AgentGate.RECORD_UNAVAILABLE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RECORD_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(RECORD_ID.toString())));
    }

    @Test
    @DisplayName("BE-238: LOCK_TIMEOUT -> 503 problem+json + Retry-After, error=AGENT_LOCK_TIMEOUT, bez wyciekow, bez polaczenia")
    void lockTimeoutIsRefusedWith503AndRetryAfter() throws Exception {
        postManualCall(AgentGate.LOCK_TIMEOUT)
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After",
                        String.valueOf(AgentLockTimeoutException.DEFAULT_RETRY_AFTER_SECONDS)))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("AGENT_LOCK_TIMEOUT"))
                .andExpect(jsonPath("$.type").value("https://contactcenter.io/errors/agent-lock-timeout"))
                .andExpect(jsonPath("$.stackTrace").doesNotExist())
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    @Test
    @DisplayName("Retry-After >= czas oczekiwania na lock (500 ms), w calych sekundach")
    void retryAfterCoversTheLockWait() {
        assertThat(AgentLockTimeoutException.DEFAULT_RETRY_AFTER_SECONDS).isGreaterThanOrEqualTo(1);
        assertThat(new AgentLockTimeoutException("x", 0).getRetryAfterSeconds()).as("floor 1 s").isEqualTo(1);
    }

    // ---- BE-238 (a): wyjatek runtime po bramce, przed powstaniem polaczenia

    @Test
    @DisplayName("BE-238 R1: RuntimeException z initiateCall (wynik nieznany) -> NO_ANSWER/NOT_REACHED, NIGDY PENDING, agent zwolniony, wyjatek propagowany")
    void runtimeFailureWithUnknownOutcomeNeverRevertsToPending() {
        when(progressiveDialerService.markRecordAsDialingForAgent(RECORD_ID, CAMPAIGN_ID, TENANT_ID, AGENT_ID))
                .thenReturn(AgentGate.FREE);
        when(telephonyAdapter.initiateCall(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> dialerController.initiateManualCall(null, request))
                .isInstanceOf(IllegalStateException.class);

        verify(progressiveDialerService).releaseManualDialAfterUnknownOutcome(eq(RECORD_ID), eq(CAMPAIGN_ID),
                eq(TENANT_ID), anyInt(), anyInt());
        verify(progressiveDialerService, never()).markRecordAsError(any(), any(), any());
        verify(progressiveDialerService, never()).saveCallState(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("BE-311: ApiConnectionException z initiateCall -> CallOutcomeUnknownException (502 CALL_OUTCOME_UNKNOWN), rekord zwolniony, nie ERROR")
    void connectionExceptionBecomesCallOutcomeUnknown() {
        when(progressiveDialerService.markRecordAsDialingForAgent(RECORD_ID, CAMPAIGN_ID, TENANT_ID, AGENT_ID))
                .thenReturn(AgentGate.FREE);
        when(telephonyAdapter.initiateCall(any(), any(), any(), any(), any(), any()))
                .thenThrow(new com.twilio.exception.ApiConnectionException("no response"));

        assertThatThrownBy(() -> dialerController.initiateManualCall(null, request))
                .isInstanceOf(com.contactcenter.domain.exception.CallOutcomeUnknownException.class)
                .hasCauseInstanceOf(com.twilio.exception.ApiConnectionException.class);

        verify(progressiveDialerService).releaseManualDialAfterUnknownOutcome(eq(RECORD_ID), eq(CAMPAIGN_ID),
                eq(TENANT_ID), anyInt(), anyInt());
        verify(progressiveDialerService, never()).markRecordAsError(any(), any(), any());
    }

    @Test
    @DisplayName("TelephonyException nadal -> ERROR (trwaly blad), bez cofania do PENDING")
    void telephonyFailureStillMarksError() {
        when(progressiveDialerService.markRecordAsDialingForAgent(RECORD_ID, CAMPAIGN_ID, TENANT_ID, AGENT_ID))
                .thenReturn(AgentGate.FREE);
        when(telephonyAdapter.initiateCall(any(), any(), any(), any(), any(), any()))
                .thenThrow(new TelephonyAdapter.TelephonyException("twilio 21219"));

        assertThatThrownBy(() -> dialerController.initiateManualCall(null, request))
                .isInstanceOf(InvalidOperationException.class);

        verify(progressiveDialerService).markRecordAsError(RECORD_ID, CAMPAIGN_ID, TENANT_ID);
        verify(progressiveDialerService, never()).releaseManualDialAfterUnknownOutcome(any(), any(), any(), anyInt(),
                anyInt());
    }

    // ---- BE-238 (b): awaria Redis po udanym initiateCall

    @Test
    @DisplayName("BE-238 (b): awaria Redis po udanym initiateCall -> NO_ANSWER/NOT_REACHED (nie PENDING), 200, jedno polaczenie")
    void redisFailureAfterTheCallNeverMakesTheRecordRedialable() {
        when(progressiveDialerService.markRecordAsDialingForAgent(RECORD_ID, CAMPAIGN_ID, TENANT_ID, AGENT_ID))
                .thenReturn(AgentGate.FREE);
        CallSession session = mock(CallSession.class);
        when(session.getCallId()).thenReturn("CA1");
        when(telephonyAdapter.initiateCall(any(), any(), any(), any(), any(), any())).thenReturn(session);
        doThrow(new RedisConnectionFailureException("down")).when(progressiveDialerService)
                .saveCallState(any(), any(), any(), any(), any());

        ResponseEntity<ManualCallResponse> response = dialerController.initiateManualCall(null, request);

        assertThat(response.getStatusCode()).as("the call exists - the agent must get it").isEqualTo(HttpStatus.OK);
        verify(telephonyAdapter, times(1)).initiateCall(any(), any(), any(), any(), any(), any());
        verify(progressiveDialerService).releaseManualDialAfterCallStateLost(eq(RECORD_ID), eq(CAMPAIGN_ID),
                eq(TENANT_ID), anyInt(), anyInt());
        verify(progressiveDialerService, never()).releaseManualDialAfterUnknownOutcome(any(), any(), any(), anyInt(),
                anyInt());
        verify(progressiveDialerService, never()).markRecordAsError(any(), any(), any());
        verify(progressiveDialerService, never()).scheduleNoAnswerTimeout(any(), anyInt());
    }

    @Test
    @DisplayName("FREE -> polaczenie inicjowane dokladnie raz po rezerwacji")
    void freeGateInitiatesTheCall() {
        when(progressiveDialerService.markRecordAsDialingForAgent(RECORD_ID, CAMPAIGN_ID, TENANT_ID, AGENT_ID))
                .thenReturn(AgentGate.FREE);
        CallSession session = mock(CallSession.class);
        when(session.getCallId()).thenReturn("CA1");
        when(telephonyAdapter.initiateCall(any(), any(), any(), any(), any(), any())).thenReturn(session);

        ResponseEntity<ManualCallResponse> response = dialerController.initiateManualCall(null, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(telephonyAdapter).initiateCall(any(), any(), any(), any(), any(), any());
    }

    // ---- BE-360

    @Test
    @DisplayName("BE-360: MOBILE bez celu dzwonienia -> wyjatek przed zajeciem rekordu")
    void manualCallWithoutDialTargetClaimsNothing() {
        when(outboundCallService.requireDialTarget(TENANT_ID, AGENT_ID))
                .thenThrow(new TelephonyAdapter.NoDialTargetException(null, AGENT_ID));

        assertThatThrownBy(() -> dialerController.initiateManualCall(null, request))
                .isInstanceOf(TelephonyAdapter.NoDialTargetException.class);

        verify(progressiveDialerService, never()).markRecordAsDialingForAgent(any(), any(), any(), any());
        verify(telephonyAdapter, never()).initiateCall(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("BE-360: MOBILE -> po polaczeniu z klientem dzwoni telefon agenta (po zapisie stanu dialera); WEB nie")
    void manualCallRingsTheMobileAgentAfterTheCallStateIsSaved() {
        UUID contactId = UUID.randomUUID();
        when(progressiveDialerService.markRecordAsDialingForAgent(RECORD_ID, CAMPAIGN_ID, TENANT_ID, AGENT_ID))
                .thenReturn(AgentGate.FREE);
        CallSession session = mock(CallSession.class);
        when(session.getCallId()).thenReturn("CA1");
        when(session.getContactId()).thenReturn(contactId);
        when(telephonyAdapter.initiateCall(any(), any(), any(), any(), any(), any())).thenReturn(session);

        dialerController.initiateManualCall(null, request);
        verify(outboundCallService, never()).ringAgentPhone(any(), any(), any(), any(), any());

        when(outboundCallService.requireDialTarget(TENANT_ID, AGENT_ID)).thenReturn(true);
        dialerController.initiateManualCall(null, request);

        var order = org.mockito.Mockito.inOrder(progressiveDialerService, outboundCallService);
        order.verify(progressiveDialerService).saveCallState("CA1", RECORD_ID, CAMPAIGN_ID, AGENT_ID, TENANT_ID);
        order.verify(outboundCallService).ringAgentPhone(TENANT_ID, AGENT_ID, contactId, "CA1", "+48500100200");
    }
}
