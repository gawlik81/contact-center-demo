package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CliLookupService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.telephony.MockTelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.ringfirst.InMemoryAgentLegStore;
import com.contactcenter.domain.telephony.ringfirst.RingFirstProperties;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService.Decision;
import com.contactcenter.domain.telephony.ringfirst.RingFirstServiceImpl;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-356: the REAL {@link AgentVoiceAddressResolver} wired into the real coordinator. An agent with two installed
 * devices has exactly one ACTIVE device in the data model ({@code findActiveDevice}); only its identity gets the leg.
 */
@DisplayName("Noga ring-first - tylko aktywne urządzenie dostaje połączenie (BE-356)")
class AgentLegActiveDeviceTargetTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID USER = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final String ACTIVE_IDENTITY = "agent_0123456789abcdef0123456789abcdef_bbbbbbbb";

    @Test
    @DisplayName("dwa urządzenia: leg trafia wyłącznie na identity aktywnego, drugie nie jest wywoływane")
    void onlyActiveDeviceIdentityIsDialled() {
        VoiceEndpointRepository voiceRepo = mock(VoiceEndpointRepository.class);
        MobileDeviceService devices = mock(MobileDeviceService.class);
        when(voiceRepo.find(TENANT, USER)).thenReturn(Optional.of(new VoiceEndpointRepository.Row(
                VoiceEndpoint.MOBILE, Instant.parse("2026-12-27T10:00:00Z"))));
        when(devices.isMobileAppEnabled(TENANT)).thenReturn(true);
        // The older installation (identity ..._aaaaaaaa) was superseded: the data model reports only the active one.
        when(devices.findActiveDevice(TENANT, USER)).thenReturn(Optional.of(new MobileDeviceView(
                UUID.randomUUID(), USER, UUID.randomUUID(), "ANDROID", ACTIVE_IDENTITY, UUID.randomUUID(),
                "1", "14", "Fake", Instant.parse("2026-12-27T09:00:00Z"), null)));
        AgentVoiceAddressResolver resolver = new AgentVoiceAddressResolver(voiceRepo, devices);

        ContactService contactService = mock(ContactService.class);
        MockTelephonyAdapter adapter = new MockTelephonyAdapter(mock(TelephonyEventPublisher.class), contactService,
                mock(CustomerService.class), mock(CliLookupService.class));
        TenantStatusGate gate = mock(TenantStatusGate.class);
        RingFirstServiceImpl service = new RingFirstServiceImpl(new InMemoryAgentLegStore(), adapter, resolver,
                devices, mock(AgentVoiceEndpointService.class), gate, contactService, mock(UserService.class),
                mock(ApplicationEventPublisher.class), new RingFirstProperties(),
                mock(com.contactcenter.domain.routing.ReleaseExclusionStore.class),
                new com.contactcenter.domain.telephony.ringfirst.RingFirstMetrics(
                        new io.micrometer.core.instrument.simple.SimpleMeterRegistry()));
        service.setAnswerClaims(mock(com.contactcenter.domain.telephony.AgentAnswerClaims.class));
        adapter.setRingFirstService(service);
        CallSession call = adapter.simulateIncomingCall(TENANT, "+15550100123", "+15550100999", null);

        Decision decision = service.onContactAssigned(TENANT, call.getContactId(), USER, "PHONE", "Sprzedaż",
                "+15550100123");

        assertThat(decision).isEqualTo(Decision.DIALING);
        assertThat(adapter.startedAgentLegs()).hasSize(1);
        assertThat(adapter.startedAgentLegs().get(0).request().address().identity()).isEqualTo(ACTIVE_IDENTITY);
    }
}
