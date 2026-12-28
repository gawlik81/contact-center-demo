package com.contactcenter.api.telephony;

import com.contactcenter.domain.telephony.ringfirst.AgentLegCallback;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.CallbackResult;
import com.contactcenter.domain.tenant.TenantTwilioConfigDecrypted;
import com.contactcenter.domain.tenant.TenantTwilioConfigService;
import com.contactcenter.infrastructure.config.TwilioProperties;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@DisplayName("TwilioAgentLegWebhookController - callbacki nogi agenta (BE-356)")
class TwilioAgentLegWebhookControllerTest {

    private static final String BASE_URL = "https://cc.example.com";
    private static final String PATH = "/api/telephony/webhook/twilio/agent-leg";
    private static final String GLOBAL_TOKEN = "global-auth-token";
    private static final String LEG_SID = "CA0123456789abcdef0123456789abcdef";
    private static final UUID TENANT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID ATTEMPT = UUID.fromString("dddddddd-0000-0000-0000-000000000009");
    private static final String QUERY = "?tenantId=" + TENANT + "&attemptId=" + ATTEMPT;

    private final RingFirstService ringFirst = mock(RingFirstService.class);
    private final TenantTwilioConfigService configService = mock(TenantTwilioConfigService.class);
    private final TwilioProperties properties = new TwilioProperties();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(configService.getDecryptedConfig(any())).thenReturn(Optional.empty());
        properties.setAuthToken(GLOBAL_TOKEN);
        mvc = MockMvcBuilders.standaloneSetup(new TwilioAgentLegWebhookController(ringFirst,
                new TwilioWebhookSignatureVerifier(properties, configService, BASE_URL),
                new com.contactcenter.domain.telephony.ringfirst.RingFirstMetrics(
                        new io.micrometer.core.instrument.simple.SimpleMeterRegistry()))).build();
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    private static Map<String, String> params(String status) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("CallSid", LEG_SID);
        p.put("CallStatus", status);
        p.put("SequenceNumber", "2");
        p.put("SipResponseCode", "487");
        return p;
    }

    private int send(String pathAndQuery, Map<String, String> form, String signature) throws Exception {
        var request = post(URI.create(pathAndQuery)).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        form.forEach(request::formField);
        if (signature != null) {
            request.header("X-Twilio-Signature", signature);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private int postSigned(String query, Map<String, String> form) throws Exception {
        return send(PATH + query, form, TwilioWebhookSignatureTest.sign(GLOBAL_TOKEN, BASE_URL + PATH + query, form));
    }

    @Test
    @DisplayName("zły podpis i brak podpisu: 403, serwis nietknięty")
    void badSignatureIs403() throws Exception {
        assertThat(send(PATH + QUERY, params("ringing"), "AAAA")).isEqualTo(403);
        assertThat(send(PATH + QUERY, params("ringing"), null)).isEqualTo(403);
        // a signature made for ANOTHER attempt does not authorise this one
        String other = "?tenantId=" + TENANT + "&attemptId=" + UUID.randomUUID();
        assertThat(send(PATH + QUERY, params("ringing"),
                TwilioWebhookSignatureTest.sign(GLOBAL_TOKEN, BASE_URL + PATH + other, params("ringing"))))
                .isEqualTo(403);

        verifyNoInteractions(ringFirst);
    }

    @Test
    @DisplayName("poprawny podpis: callback trafia do serwisu z sparsowanymi polami, odpowiedź 204")
    void validSignatureDeliversTheCallback() throws Exception {
        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.APPLIED);

        assertThat(postSigned(QUERY, params("no-answer"))).isEqualTo(204);

        ArgumentCaptor<AgentLegCallback> captor = ArgumentCaptor.forClass(AgentLegCallback.class);
        verify(ringFirst).onAgentLegStatus(captor.capture());
        assertThat(captor.getValue()).isEqualTo(new AgentLegCallback(TENANT, ATTEMPT, LEG_SID, "no-answer", 2L, 487));
    }

    @Test
    @DisplayName("TenantContext jest ustawiony na czas obsługi i zawsze czyszczony (także po błędzie)")
    void tenantContextIsSetAndAlwaysCleared() throws Exception {
        AtomicReference<UUID> seen = new AtomicReference<>();
        doAnswer(inv -> {
            seen.set(TenantContext.getTenantIdOrNull());
            return CallbackResult.APPLIED;
        }).when(ringFirst).onAgentLegStatus(any());

        assertThat(postSigned(QUERY, params("ringing"))).isEqualTo(204);
        assertThat(seen.get()).isEqualTo(TENANT);
        assertThat(TenantContext.getTenantIdOrNull()).as("cleared after success").isNull();

        when(ringFirst.onAgentLegStatus(any())).thenThrow(new IllegalStateException("redis down"));
        assertThat(postSigned(QUERY, params("ringing"))).as("provider must not retry").isEqualTo(204);
        assertThat(TenantContext.getTenantIdOrNull()).as("cleared after failure").isNull();
    }

    @Test
    @DisplayName("próba innego tenanta / cudza noga: 403; nieznana (wygasła) próba i zignorowany callback: 204")
    void serviceVerdictsMapToStatus() throws Exception {
        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.FORBIDDEN);
        assertThat(postSigned(QUERY, params("ringing"))).isEqualTo(403);

        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.UNKNOWN_ATTEMPT);
        assertThat(postSigned(QUERY, params("ringing"))).isEqualTo(204);

        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.IGNORED);
        assertThat(postSigned(QUERY, params("ringing"))).isEqualTo(204);
    }

    @Test
    @DisplayName("brak lub błędne parametry: 400; CallSid o złym formacie: 403")
    void malformedRequests() throws Exception {
        Map<String, String> noStatus = params("ringing");
        noStatus.remove("CallStatus");
        assertThat(postSigned(QUERY, noStatus)).isEqualTo(400);
        assertThat(postSigned("?tenantId=" + TENANT, params("ringing"))).as("no attemptId").isEqualTo(400);
        assertThat(postSigned("?tenantId=nope&attemptId=" + ATTEMPT, params("ringing"))).isEqualTo(400);

        Map<String, String> badSid = params("ringing");
        badSid.put("CallSid", "not-a-sid");
        assertThat(postSigned(QUERY, badSid)).isEqualTo(403);

        verifyNoInteractions(ringFirst);
    }

    @Test
    @DisplayName("SequenceNumber / SipResponseCode nieliczbowe lub poza zakresem: traktowane jak brak")
    void garbageNumbersAreAbsent() throws Exception {
        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.APPLIED);
        Map<String, String> p = params("ringing");
        p.put("SequenceNumber", "abc");
        p.put("SipResponseCode", "99999");

        assertThat(postSigned(QUERY, p)).isEqualTo(204);

        ArgumentCaptor<AgentLegCallback> captor = ArgumentCaptor.forClass(AgentLegCallback.class);
        verify(ringFirst).onAgentLegStatus(captor.capture());
        assertThat(captor.getValue().sequence()).isNull();
        assertThat(captor.getValue().sipCode()).isNull();
    }

    @Test
    @DisplayName("token własny tenanta podpisuje tylko jego URL")
    void tenantTokenOnlyForItsOwnUrl() throws Exception {
        String tenantToken = "tenant-a-auth-token";
        when(configService.getDecryptedConfig(TENANT)).thenReturn(Optional.of(new TenantTwilioConfigDecrypted(
                "AC00000000000000000000000000000001", tenantToken, null, null, null, null, null)));
        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.APPLIED);

        String ok = TwilioWebhookSignatureTest.sign(tenantToken, BASE_URL + PATH + QUERY, params("ringing"));
        assertThat(send(PATH + QUERY, params("ringing"), ok)).isEqualTo(204);

        UUID otherTenant = UUID.randomUUID();
        String foreignQuery = "?tenantId=" + otherTenant + "&attemptId=" + ATTEMPT;
        String foreign = TwilioWebhookSignatureTest.sign(tenantToken, BASE_URL + PATH + foreignQuery, params("ringing"));
        assertThat(send(PATH + foreignQuery, params("ringing"), foreign)).isEqualTo(403);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "in-progress", "completed", "no-answer", "busy", "canceled", "failed"})
    @DisplayName("S2: błąd serwisu przy statusie zmieniającym stan: 500 (dostawca może ponowić), kontekst wyczyszczony")
    void serviceFailureOnStateChangingStatusIs5xx(String status) throws Exception {
        when(ringFirst.onAgentLegStatus(any())).thenThrow(new IllegalStateException("redis down"));

        assertThat(postSigned(QUERY, params(status))).isEqualTo(500);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"initiated", "ringing"})
    @DisplayName("S2: błąd serwisu przy statusie tylko-postępowym: nadal 204")
    void serviceFailureOnProgressOnlyStatusIs204(String status) throws Exception {
        when(ringFirst.onAgentLegStatus(any())).thenThrow(new IllegalStateException("redis down"));

        assertThat(postSigned(QUERY, params(status))).isEqualTo(204);
    }

    @Test
    @DisplayName("S2: no-op (zignorowany / nieznana próba) przy statusie zmieniającym stan nadal 204")
    void noOpsOnStateChangingStatusStay204() throws Exception {
        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.IGNORED);
        assertThat(postSigned(QUERY, params("in-progress"))).isEqualTo(204);
        when(ringFirst.onAgentLegStatus(any())).thenReturn(CallbackResult.UNKNOWN_ATTEMPT);
        assertThat(postSigned(QUERY, params("completed"))).isEqualTo(204);
    }
}
