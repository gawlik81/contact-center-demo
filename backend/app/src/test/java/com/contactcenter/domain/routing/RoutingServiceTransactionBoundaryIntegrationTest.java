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
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import com.contactcenter.infrastructure.lock.AgentAssignmentLock;
import com.contactcenter.infrastructure.lock.LockSkipMetrics;
import com.contactcenter.support.NoOpLockProvider;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-240: {@code routeContact} must not run inside a transaction of its own - not even when it is invoked THROUGH a
 * Spring transactional proxy. A transaction around the retry loop would hold the per-agent advisory lock of every
 * attempted agent until the end of the loop (the lock is transaction-scoped), and two passes trying agents in
 * different orders (A then B / B then A) could deadlock.
 *
 * <p>Real PostgreSQL: the "short transaction" of {@code ContactService#assignQueuedContact} is simulated by a stub
 * that takes the real {@link AgentAssignmentLock} in a {@link TransactionTemplate} of its own. While attempt 2 runs,
 * a SECOND connection tries to take the lock of attempt 1's agent: free = the first attempt's transaction is over.
 * The control wraps the same call in an outer transaction (what a {@code @Transactional} proxy used to do) and
 * shows the probe then fails - so the probe does detect a lock held across attempts.
 */
@DisplayName("RoutingService#routeContact: brak transakcji obejmujacej petle prob = brak wielu lockow agentow (BE-240)")
class RoutingServiceTransactionBoundaryIntegrationTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID QUEUE_ID = UUID.randomUUID();
    private static final UUID AGENT_A = UUID.randomUUID();
    private static final UUID AGENT_B = UUID.randomUUID();

    private static HikariDataSource routingPool;
    private static HikariDataSource probePool;
    private static DataSourceTransactionManager routingTm;

    private RoutingEngine engine;
    private ContactService contactService;
    private RoutingServiceImpl service;
    /** Outcome of the probe taken by the "other connection" while attempt 2 was running. */
    private final List<Boolean> lockOfAgentAFreeDuringAttemptTwo = new ArrayList<>();

    @BeforeAll
    static void start() {
        routingPool = PostgresTestDatabase.superuserPool(3);
        probePool = PostgresTestDatabase.superuserPool(2);
        routingTm = new DataSourceTransactionManager(routingPool);
    }

    @AfterAll
    static void stop() {
        routingPool.close();
        probePool.close();
    }

    @BeforeEach
    void setUp() {
        engine = mock(RoutingEngine.class);
        contactService = mock(ContactService.class);
        QueueService queueService = mock(QueueService.class);
        QueueAssignmentService queueAssignmentService = mock(QueueAssignmentService.class);
        ReleaseExclusionStore releaseExclusionStore = mock(ReleaseExclusionStore.class);

        when(queueService.findQueueEntity(QUEUE_ID, TENANT_ID)).thenReturn(Optional.of(
                Queue.builder().queueId(QUEUE_ID).tenantId(TENANT_ID).name("Q").routingStrategy("FIRST_AVAILABLE")
                        .requiredSkills(List.of()).active(true).build()));
        Contact phone = Contact.builder().contactId(UUID.randomUUID()).tenantId(TENANT_ID).queueId(QUEUE_ID)
                .channel("PHONE").direction("INBOUND").status("QUEUED").startedAt(Instant.now())
                .queuedAt(Instant.now()).build();
        when(contactService.findContactEntity(any(), any())).thenReturn(Optional.of(phone));
        when(queueAssignmentService.isAllAgents(any(), any())).thenReturn(true);
        when(engine.findBestAgent(any(), any()))
                .thenReturn(Optional.of(RoutingResult.of(AGENT_A, "FIRST_AVAILABLE")))
                .thenReturn(Optional.of(RoutingResult.of(AGENT_B, "FIRST_AVAILABLE")));

        JdbcTemplate routingJdbc = new JdbcTemplate(routingPool);
        TransactionTemplate shortTx = new TransactionTemplate(routingTm); // REQUIRED: joins an outer tx if there is one
        when(contactService.assignQueuedContact(any(), any(), any(), any())).thenAnswer(inv -> {
            UUID agent = inv.getArgument(1);
            if (agent.equals(AGENT_B)) {
                lockOfAgentAFreeDuringAttemptTwo.add(probeLockOfAgentA());
            }
            return shortTx.execute(s -> {
                assertThat(AgentAssignmentLock.tryAcquire(routingJdbc, TENANT_ID, agent, 500)).isTrue();
                return agent.equals(AGENT_A) ? AssignmentResult.AGENT_BUSY : AssignmentResult.ASSIGNED;
            });
        });

        service = new RoutingServiceImpl(engine, queueService, mock(CustomerService.class), mock(RabbitTemplate.class),
                queueAssignmentService, mock(UserService.class), mock(WebSocketEventBroadcaster.class),
                contactService, mock(ContactEventService.class), mock(SocialDefaultQueueResolver.class),
                releaseExclusionStore,
                new RoutingQueueLock(NoOpLockProvider.executor(), new LockSkipMetrics(new SimpleMeterRegistry()),
                        0, 50, 60_000));
        service.setRingFirstService(org.mockito.Mockito.mock(com.contactcenter.domain.telephony.ringfirst.RingFirstService.class));
    }

    /** A DIFFERENT connection tries to take the agent-A lock (1 ms wait): true = nobody holds it any more. */
    private boolean probeLockOfAgentA() {
        JdbcTemplate probeJdbc = new JdbcTemplate(probePool);
        TransactionTemplate probeTx = new TransactionTemplate(new DataSourceTransactionManager(probePool));
        return Boolean.TRUE.equals(probeTx.execute(s ->
                AgentAssignmentLock.tryAcquire(probeJdbc, TENANT_ID, AGENT_A, 1)));
    }

    /** The service exactly as the container would expose it: wrapped by the {@code @Transactional} interceptor. */
    private RoutingService transactionalProxy() {
        ProxyFactory factory = new ProxyFactory(service);
        factory.addAdvice(new TransactionInterceptor((TransactionManager) routingTm, new AnnotationTransactionAttributeSource()));
        return (RoutingService) factory.getProxy();
    }

    @Test
    @DisplayName("wywolanie przez transakcyjny proxy: lock agenta z proby 1 jest zwolniony zanim ruszy proba 2")
    void firstAgentLockIsReleasedBeforeTheNextAttemptThroughTheProxy() {
        Optional<UUID> routed = transactionalProxy().routeContact(UUID.randomUUID(), QUEUE_ID, TENANT_ID);

        assertThat(routed).contains(AGENT_B);
        assertThat(lockOfAgentAFreeDuringAttemptTwo)
                .as("agent A's lock must not be held while the next agent is tried").containsExactly(true);
    }

    @Test
    @DisplayName("KONTROLA: ta sama petla w jednej transakcji trzyma lock agenta A przez cala petle (to by robil @Transactional)")
    void controlOuterTransactionHoldsBothAgentLocks() {
        Optional<UUID> routed = new TransactionTemplate(routingTm)
                .execute(s -> service.routeContact(UUID.randomUUID(), QUEUE_ID, TENANT_ID));

        assertThat(routed).contains(AGENT_B);
        assertThat(lockOfAgentAFreeDuringAttemptTwo)
                .as("a surrounding transaction keeps agent A's lock - the probe sees it").containsExactly(false);
    }

    @Test
    @DisplayName("routeContact nie ma @Transactional ani na metodzie, ani na klasie (adnotacja nie wroci niezauwazona)")
    void routeContactCarriesNoTransactionalAnnotation() throws Exception {
        Method method = RoutingServiceImpl.class.getMethod("routeContact", UUID.class, UUID.class, UUID.class);

        assertThat(method.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(RoutingServiceImpl.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(RoutingService.class.getMethod("routeContact", UUID.class, UUID.class, UUID.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
    }
}
