package com.contactcenter.domain.telephony.ringfirst;

import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.mobiledevice.AgentVoiceAddressResolver;
import com.contactcenter.domain.mobiledevice.AgentVoiceEndpointService;
import com.contactcenter.domain.mobiledevice.MobileDeviceService;
import com.contactcenter.domain.routing.ReleaseExclusionStore;
import com.contactcenter.domain.telephony.AgentAnswerClaims;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;

import static org.mockito.Mockito.mock;

/** The real coordinator over the package-private in-memory attempt store, for tests of other packages. */
public final class InMemoryStoreAccess {

    private InMemoryStoreAccess() {
    }

    public static RingFirstService coordinator(TelephonyAdapter adapter, AgentVoiceAddressResolver resolver,
                                               MobileDeviceService devices, ContactService contacts,
                                               UserService users, ApplicationEventPublisher events,
                                               RingFirstProperties properties, Clock clock) {
        RingFirstServiceImpl service = new RingFirstServiceImpl(new InMemoryAgentLegStore(), adapter, resolver, devices,
                mock(AgentVoiceEndpointService.class), mock(TenantStatusGate.class), contacts, users, events,
                properties, mock(ReleaseExclusionStore.class), new RingFirstMetrics(new SimpleMeterRegistry()), clock);
        service.setAnswerClaims(mock(AgentAnswerClaims.class));
        return service;
    }

    /** BE-433: with real answer claims and the dialer takeover to be set by the caller. */
    public static RingFirstServiceImpl dialerCoordinator(TelephonyAdapter adapter, AgentVoiceAddressResolver resolver,
                                                         MobileDeviceService devices, ContactService contacts,
                                                         UserService users, ApplicationEventPublisher events,
                                                         AgentAnswerClaims claims, Clock clock) {
        RingFirstServiceImpl service = (RingFirstServiceImpl) coordinator(adapter, resolver, devices, contacts, users,
                events, new RingFirstProperties(), clock);
        service.setAnswerClaims(claims);
        return service;
    }
}
