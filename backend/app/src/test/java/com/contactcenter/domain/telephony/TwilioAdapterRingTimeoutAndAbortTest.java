package com.contactcenter.domain.telephony;

import com.contactcenter.domain.campaign.DialerCallbackHandler;
import com.contactcenter.domain.telephony.ringfirst.AgentLegRequest;
import com.contactcenter.domain.telephony.ringfirst.RingFirstProperties;
import com.twilio.rest.api.v2010.account.CallCreator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-357 / BE-416 at the adapter boundary, without a Twilio account: the ring time reaches the provider request, and
 * an outbound call aborted for lack of a dial target releases the campaign record.
 */
@DisplayName("TwilioTelephonyAdapter: czas dzwonienia nogi i zwolnienie rekordu kampanii (BE-357 / BE-416)")
class TwilioAdapterRingTimeoutAndAbortTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    private TwilioTelephonyAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = mock(TwilioTelephonyAdapter.class, CALLS_REAL_METHODS);
        adapter.setRingFirstProperties(new RingFirstProperties());
    }

    private static AgentLegRequest request(int ringTimeoutSeconds) {
        return new AgentLegRequest(UUID.randomUUID(), TENANT, UUID.randomUUID(), UUID.randomUUID(), null, "label",
                ringTimeoutSeconds);
    }

    @Test
    @DisplayName("czas dzwonienia tenanta trafia do CallCreator.setTimeout oraz callbacki nogi sa ustawione")
    void tenantRingTimeoutIsPassedToTheCreator() {
        CallCreator creator = mock(CallCreator.class);
        AgentLegRequest request = request(45);

        adapter.configureAgentLegCreator(creator, request, "https://example.test/webhooks/twilio");

        verify(creator).setTimeout(45);
        verify(creator).setStatusCallback(URI.create("https://example.test/webhooks/twilio/agent-leg?tenantId="
                + TENANT + "&attemptId=" + request.attemptId()));
        verify(creator).setStatusCallbackMethod(com.twilio.http.HttpMethod.POST);
    }

    @Test
    @DisplayName("brak czasu w zadaniu (0): domyslny czas z konfiguracji")
    void missingRingTimeoutFallsBackToTheDefault() {
        CallCreator creator = mock(CallCreator.class);

        adapter.configureAgentLegCreator(creator, request(0), "https://example.test/webhooks/twilio");

        verify(creator).setTimeout(new RingFirstProperties().getRingTimeoutSeconds());
    }

    @Test
    @DisplayName("BE-416: przerwanie OUTBOUND bez celu dzwonienia wola zwolnienie rekordu kampanii z callId")
    void abortCallsTheCampaignRelease() {
        DialerCallbackHandler release = mock(DialerCallbackHandler.class);
        when(release.releaseCallAbortedWithoutAgentTarget("CA_be416")).thenReturn(true);
        adapter.setCampaignCallRelease(release);
        CallSession session = CallSession.builder().callId("CA_be416").tenantId(TENANT)
                .contactId(UUID.randomUUID()).agentId(UUID.randomUUID()).build();

        // the other collaborators of the mock-without-constructor are null: their failures are swallowed and logged
        assertThatCode(() -> ReflectionTestUtils.invokeMethod(adapter, "abortOutboundWithoutDialTarget", session))
                .doesNotThrowAnyException();

        verify(release).releaseCallAbortedWithoutAgentTarget("CA_be416");
    }

    @Test
    @DisplayName("BE-416: blad zwolnienia rekordu nie przerywa zakonczenia polaczenia klienta (nie rzuca)")
    void releaseFailureIsNeverFatal() {
        DialerCallbackHandler release = mock(DialerCallbackHandler.class);
        when(release.releaseCallAbortedWithoutAgentTarget(any())).thenThrow(new IllegalStateException("db down"));
        adapter.setCampaignCallRelease(release);
        CallSession session = CallSession.builder().callId("CA_be416").tenantId(TENANT)
                .contactId(UUID.randomUUID()).agentId(UUID.randomUUID()).build();

        assertThatCode(() -> ReflectionTestUtils.invokeMethod(adapter, "abortOutboundWithoutDialTarget", session))
                .doesNotThrowAnyException();
    }
}
