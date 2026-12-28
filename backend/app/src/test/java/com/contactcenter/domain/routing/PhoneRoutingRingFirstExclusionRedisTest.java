package com.contactcenter.domain.routing;

import com.contactcenter.domain.contact.AssignmentResult;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueAssignmentService;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.social.SocialDefaultQueueResolver;
import com.contactcenter.domain.telephony.ringfirst.RingFirstService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.support.RedisTestContainer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-357 on a REAL Redis: PHONE routing honours the ring-first exclusion (the only agent is excluded, so the contact
 * waits and comes back after the TTL) and ignores the generic exclusions. The real {@link RedisReleaseExclusionStore}
 * and {@link RoutingServiceImpl}; the engine is a stand-in that, like the real one, never offers an excluded agent.
 */
@DisplayName("Routing kontaktu PHONE a wykluczenie ring-first na prawdziwym Redis (BE-357)")
class PhoneRoutingRingFirstExclusionRedisTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID QUEUE = UUID.randomUUID();
    private static final UUID AGENT = UUID.randomUUID();

    private final StringRedisTemplate redis = RedisTestContainer.stringTemplate();
    private final ContactService contactService = mock(ContactService.class);
    private final QueueService queueService = mock(QueueService.class);

    private UUID contactId;
    private Contact contact;
    private RedisReleaseExclusionStore store;
    private RoutingServiceImpl routing;

    @BeforeEach
    void setUp() {
        contactId = UUID.randomUUID();
        contact = Contact.builder().contactId(contactId).tenantId(TENANT).queueId(QUEUE).channel("VOICE")
                .direction("INBOUND").status("QUEUED").startedAt(Instant.now()).queuedAt(Instant.now()).build();
        store = new RedisReleaseExclusionStore(redis, Duration.ofSeconds(1), new SimpleMeterRegistry());
        QueueAssignmentService assignments = mock(QueueAssignmentService.class);
        when(assignments.isAllAgents(any(UUID.class), any(UUID.class))).thenReturn(true);
        // the engine offers the agent unless the request excludes it (the contract of the real engines)
        RoutingEngine engine = (request, voiceLoad) -> request.excludedAgentIds().contains(AGENT)
                ? Optional.empty() : Optional.of(RoutingResult.of(AGENT, "FIRST_AVAILABLE"));
        routing = new RoutingServiceImpl(engine, queueService, mock(CustomerService.class), mock(RabbitTemplate.class),
                assignments, mock(UserService.class), mock(WebSocketEventBroadcaster.class), contactService,
                mock(ContactEventService.class), mock(SocialDefaultQueueResolver.class), store,
                new RoutingQueueLock(com.contactcenter.support.NoOpLockProvider.executor(),
                        new com.contactcenter.infrastructure.lock.LockSkipMetrics(new SimpleMeterRegistry()), 0, 50,
                        60_000));
        routing.setRingFirstService(mock(RingFirstService.class));
        when(queueService.findQueueEntity(QUEUE, TENANT)).thenReturn(Optional.of(Queue.builder().queueId(QUEUE)
                .tenantId(TENANT).name("Q").routingStrategy("FIRST_AVAILABLE").requiredSkills(List.of()).active(true)
                .build()));
        when(contactService.findContactEntity(contactId, TENANT)).thenReturn(Optional.of(contact));
        when(contactService.assignQueuedContact(eq(contact), eq(AGENT), any(), any()))
                .thenReturn(AssignmentResult.ASSIGNED);
    }

    @Test
    @DisplayName("jedyny agent wykluczony przez ring-first: kontakt czeka (nikt nie przydzielony), po wygasnieciu TTL wraca do agenta")
    void onlyAgentRingFirstExcludedWaitsThenReturns() throws Exception {
        store.excludeForRingFirst(TENANT, contactId, AGENT);

        assertThat(routing.routeContact(contactId, QUEUE, TENANT)).as("excluded: the contact waits").isEmpty();
        verify(contactService, never()).assignQueuedContact(any(), any(), any(), any());

        Thread.sleep(1300); // the 1 s TTL of the store expires the entry in Redis
        assertThat(store.excludedForRingFirst(TENANT, contactId)).isEmpty();
        assertThat(routing.routeContact(contactId, QUEUE, TENANT)).as("after the TTL").contains(AGENT);
    }

    @Test
    @DisplayName("zwykle wykluczenie (reset monitora, zwolnienie) nie blokuje kontaktu PHONE")
    void genericExclusionDoesNotBlockPhoneRouting() {
        store.exclude(TENANT, contactId, AGENT);

        assertThat(routing.routeContact(contactId, QUEUE, TENANT)).contains(AGENT);
    }
}
