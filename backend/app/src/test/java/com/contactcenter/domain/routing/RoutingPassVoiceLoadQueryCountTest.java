package com.contactcenter.domain.routing;

import com.contactcenter.api.user.dto.AgentStatusChangedEvent;
import com.contactcenter.domain.contact.AssignmentResult;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueAssignmentService;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.social.SocialDefaultQueueResolver;
import com.contactcenter.domain.user.AppUser.UserStatus;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.support.NoOpLockProvider;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.RedisTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-240 (NF4): the S7 voice-load pre-filter is probed once per routing PASS, not once per queued contact. The real
 * {@link RoutingServiceImpl} drives the real {@link DefaultRoutingEngine} (only Redis scanning and the data services
 * are faked), so the query count measured here is the one production would issue.
 */
@DisplayName("Przebieg routingu: filtr obciazenia glosowego (S7) liczony raz na przebieg, nie na kontakt (BE-240)")
class RoutingPassVoiceLoadQueryCountTest {

    private static final UUID TENANT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID QUEUE_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID AGENT_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID AGENT_B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    private final ContactService contactService = mock(ContactService.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final com.contactcenter.domain.mobiledevice.MobileDeviceService mobileDevices =
            mock(com.contactcenter.domain.mobiledevice.MobileDeviceService.class);
    private final DefaultRoutingEngine engine = spy(new DefaultRoutingEngine(
            mock(RedisTemplate.class), mock(UserService.class), contactService,
            new AgentChannelEligibility(mobileDevices, new io.micrometer.core.instrument.simple.SimpleMeterRegistry())));
    private RoutingServiceImpl service;

    private void wire(List<Contact> queued) {
        QueueService queueService = mock(QueueService.class);
        QueueAssignmentService queueAssignmentService = mock(QueueAssignmentService.class);
        when(queueService.findQueueEntity(QUEUE_ID, TENANT_ID)).thenReturn(Optional.of(
                Queue.builder().queueId(QUEUE_ID).tenantId(TENANT_ID).name("Q").routingStrategy("FIRST_AVAILABLE")
                        .requiredSkills(List.of()).active(true).build()));
        when(queueAssignmentService.isAllAgents(any(), any())).thenReturn(true);
        when(contactService.findQueuedContacts(TENANT_ID)).thenReturn(queued);
        when(contactService.findQueuedContactsForAgentView(any())).thenReturn(List.of());
        for (Contact c : queued) {
            when(contactService.findContactEntity(c.getContactId(), TENANT_ID)).thenReturn(Optional.of(c));
        }
        doReturn(List.of(new AgentSessionData(AGENT_A, TENANT_ID, "AVAILABLE"),
                new AgentSessionData(AGENT_B, TENANT_ID, "AVAILABLE"))).when(engine).scanAvailableAgents(TENANT_ID);
        service = new RoutingServiceImpl(engine, queueService, mock(CustomerService.class), rabbitTemplate,
                queueAssignmentService, mock(UserService.class), mock(WebSocketEventBroadcaster.class),
                contactService, mock(ContactEventService.class), mock(SocialDefaultQueueResolver.class),
                mock(ReleaseExclusionStore.class),
                new RoutingQueueLock(NoOpLockProvider.executor(), new LockSkipMetrics(new SimpleMeterRegistry()),
                        0, 50, 60_000));
        service.setRingFirstService(org.mockito.Mockito.mock(com.contactcenter.domain.telephony.ringfirst.RingFirstService.class));
    }

    private static List<Contact> phoneContacts(int n) {
        List<Contact> contacts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            contacts.add(Contact.builder().contactId(UUID.randomUUID()).tenantId(TENANT_ID).queueId(QUEUE_ID)
                    .channel("PHONE").direction("INBOUND").status("QUEUED").startedAt(Instant.now())
                    .queuedAt(Instant.now()).build());
        }
        return contacts;
    }

    private void runPass() {
        service.onAgentStatusChanged(AgentStatusChangedEvent.of(
                AGENT_A, TENANT_ID, UserStatus.BUSY, UserStatus.AVAILABLE, null));
    }

    @Test
    @DisplayName("wszyscy agenci zajeci glosowo: 1, 5 i 40 kontaktow w kolejce = ZAWSZE jedno zapytanie na przebieg")
    void probeCountDoesNotDependOnQueueLength() {
        for (int contacts : new int[]{1, 5, 40}) {
            org.mockito.Mockito.clearInvocations(contactService);
            wire(phoneContacts(contacts));
            // the probe includes the PROCESSING callback reservation (BE-237) - modelled by the busy set it returns
            when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection()))
                    .thenReturn(Set.of(AGENT_A, AGENT_B));

            runPass();

            verify(contactService, times(1)).findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection());
            verify(contactService, never()).assignQueuedContact(any(), any(), any(), any());
        }
    }

    @Test
    @DisplayName("BE-358: stan agentow mobilnych = ZAWSZE jedno zapytanie na przebieg (1, 5, 40 kontaktow), bez N+1")
    void mobileStateProbeIsOncePerPass() {
        for (int contacts : new int[]{1, 5, 40}) {
            org.mockito.Mockito.clearInvocations(mobileDevices);
            wire(phoneContacts(contacts));
            when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of());
            when(contactService.assignQueuedContact(any(), any(), any(), any())).thenReturn(AssignmentResult.AGENT_BUSY);

            runPass();

            verify(mobileDevices, times(1)).findMobileAgentStates(eq(TENANT_ID), anyCollection());
        }
    }

    @Test
    @DisplayName("agent zajety rezerwacja callbacku (z sondy) jest pomijany dla WSZYSTKICH kontaktow przebiegu, jedno zapytanie")
    void callbackReservedAgentIsSkippedForTheWholePass() {
        List<Contact> queued = phoneContacts(3);
        wire(queued);
        // A is "reserved by a PROCESSING callback" (the probe reports it), B is free
        when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of(AGENT_A));
        when(contactService.assignQueuedContact(any(), eq(AGENT_B), any(), any())).thenAnswer(inv -> {
            Contact c = inv.getArgument(0);
            c.setAgentId(inv.getArgument(1));
            c.setStatus("ASSIGNED");
            return AssignmentResult.ASSIGNED;
        });

        runPass();

        verify(contactService, times(1)).findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection());
        verify(contactService, never()).assignQueuedContact(any(), eq(AGENT_A), any(), any());
        // phone: the agent that took one call is busy for the rest of the pass, so exactly one contact is assigned
        verify(contactService, times(1)).assignQueuedContact(any(), eq(AGENT_B), any(), any());
    }

    @Test
    @DisplayName("W1: AGENT_BUSY ze strazy pod lockiem -> agent pominiety dla kolejnych kontaktow przebiegu (brak drugiej proby)")
    void guardRefusalMarksAgentBusyForTheRestOfThePass() {
        List<Contact> queued = phoneContacts(2);
        wire(queued);
        doReturn(List.of(new AgentSessionData(AGENT_A, TENANT_ID, "AVAILABLE"))).when(engine)
                .scanAvailableAgents(TENANT_ID);
        // the probe says "free" (the load appeared after it) - only the guard under the lock knows better
        when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of());
        when(contactService.assignQueuedContact(any(), eq(AGENT_A), any(), any()))
                .thenReturn(AssignmentResult.AGENT_BUSY);

        runPass();

        verify(contactService, times(1)).assignQueuedContact(any(), eq(AGENT_A), any(), any());
        verify(contactService, times(1)).findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection());
    }

    @Test
    @DisplayName("pojedyncze routeContact: do 10 pytan silnika po AGENT_BUSY dzieli jedno zapytanie sondy")
    void retryRoundsOfOneRouteContactShareOneProbe() {
        List<Contact> queued = phoneContacts(1);
        wire(queued);
        when(contactService.findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection())).thenReturn(Set.of());
        // the guard under the lock refuses A (it got busy after the probe), B wins
        when(contactService.assignQueuedContact(any(), eq(AGENT_A), any(), any()))
                .thenReturn(AssignmentResult.AGENT_BUSY);
        when(contactService.assignQueuedContact(any(), eq(AGENT_B), any(), any())).thenReturn(AssignmentResult.ASSIGNED);

        Optional<UUID> routed = service.routeContact(queued.get(0).getContactId(), QUEUE_ID, TENANT_ID);

        assertThat(routed).contains(AGENT_B);
        verify(engine, times(2)).findBestAgent(any(), any());
        verify(contactService, times(1)).findAgentIdsWithVoiceLoad(eq(TENANT_ID), anyCollection());
    }

    @Test
    @DisplayName("VoiceLoadSnapshot: pytany o nowego agenta dopytuje tylko o niego; markBusy wyklucza agenta bez zapytania")
    void snapshotProbesOnlyUnknownAgents() {
        VoiceLoadSnapshot snapshot = new VoiceLoadSnapshot();
        List<Collection<UUID>> probed = new ArrayList<>();
        java.util.function.Function<Collection<UUID>, Set<UUID>> probe = ids -> {
            probed.add(Set.copyOf(ids));
            return Set.of(AGENT_A);
        };

        assertThat(snapshot.busyAmong(List.of(AGENT_A, AGENT_B), probe)).containsExactly(AGENT_A);
        assertThat(snapshot.busyAmong(List.of(AGENT_B), probe)).isEmpty();
        UUID agentC = UUID.randomUUID();
        assertThat(snapshot.busyAmong(List.of(AGENT_A, agentC), probe)).containsExactly(AGENT_A);
        snapshot.markBusy(AGENT_B);
        assertThat(snapshot.busyAmong(List.of(AGENT_B), probe)).containsExactly(AGENT_B);

        assertThat(probed).containsExactly(Set.of(AGENT_A, AGENT_B), Set.of(agentC));
        assertThat(snapshot.probeCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("blad sondy nie jest zapamietany: kolejne wywolanie pyta ponownie (fail-open zostaje po stronie silnika)")
    void probeFailureIsNotMemoised() {
        VoiceLoadSnapshot snapshot = new VoiceLoadSnapshot();
        try {
            snapshot.busyAmong(List.of(AGENT_A), ids -> {
                throw new IllegalStateException("db down");
            });
        } catch (IllegalStateException expected) {
            // fail-open is DefaultRoutingEngine's job
        }

        assertThat(snapshot.busyAmong(List.of(AGENT_A), ids -> Set.of(AGENT_A))).containsExactly(AGENT_A);
        assertThat(snapshot.probeCount()).isEqualTo(1);
    }
}
