package com.contactcenter.domain.email;

import com.contactcenter.api.email.EmailController;
import com.contactcenter.api.email.dto.EmailMessageResponse;
import com.contactcenter.api.email.dto.OutboundEmailRequest;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.idempotency.IdempotencyConflictException;
import com.contactcenter.domain.idempotency.IdempotencyConflictException.Code;
import com.contactcenter.domain.idempotency.IdempotencyKeyRepository;
import com.contactcenter.domain.idempotency.IdempotencyService;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import com.contactcenter.domain.email.FakeSmtpServer.Behavior;
import org.junit.jupiter.api.Assumptions;
import java.io.IOException;
import java.util.Set;
import java.util.stream.Collectors;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BE-401 end to end on a REAL PostgreSQL and REAL sockets: {@code POST /api/email/messages/outbound} with an
 * {@code Idempotency-Key} against a fake SMTP server that hangs. Real: controller, {@link EmailSendServiceImpl} including
 * the JavaMail session (nothing in JavaMail is mocked), repository, idempotency. Short timeouts keep the tests fast.
 */
@DisplayName("Limity czasu SMTP a Idempotency-Key (BE-401, real DB + gniazda)")
class EmailSmtpTimeoutIntegrationTest {

    private static final String ROLE = "cc_be401_email";
    private static final String NAME = "Tenant BE-401 email ";
    private static final Duration TIMEOUT = Duration.ofMillis(400);
    /** Generous bound: a timeout of 400 ms must end the request well within this, never hang. */
    private static final long BOUND_MS = 5_000;

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;

    private UUID tenant;
    private UUID agent;
    private UUID customerId;
    private EmailController controller;

    @BeforeAll
    static void start() {
        superuserPool = PostgresTestDatabase.superuserPool(3);
        jdbc = new JdbcTemplate(superuserPool);
        String password = PostgresTestDatabase.createRestrictedLoginRole(jdbc, ROLE);
        restrictedPool = PostgresTestDatabase.pool(ROLE, password, 10);
        ctx = JpaTestContext.create(restrictedPool, new Class<?>[]{EmailMessage.class},
                new Class<?>[]{EmailMessageRepository.class, EmailMessageServiceImpl.class,
                        IdempotencyKeyRepository.class}, c -> c.getBeanFactory()
                        .registerSingleton("attachmentStorage", mock(EmailAttachmentStorageService.class)));
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        restrictedPool.close();
        superuserPool.close();
    }

    @BeforeEach
    void setUp() {
        tenant = PostgresTestDatabase.insertTenant(jdbc, NAME + UUID.randomUUID());
        agent = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                agent, tenant, "be401-" + agent + "@example.test", "x".repeat(60));
        customerId = UUID.randomUUID();
        TenantContext.setTenantId(tenant);
        TenantContext.setUserId(agent);
    }

    private Set<Long> threadsBefore;

    @BeforeEach
    void rememberThreads() {
        threadsBefore = poolThreadIds();
    }

    private static Set<Long> poolThreadIds() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.isAlive() && t.getName().matches("pool-\\d+-thread-\\d+"))
                .map(Thread::getId).collect(Collectors.toSet());
    }

    /** Angus creates a write-timeout executor per socket; closing the transport must stop it (no leaked threads). */
    @AfterEach
    void noLeakedWriteTimeoutThreads() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        Set<Long> leaked;
        do {
            leaked = poolThreadIds();
            leaked.removeAll(threadsBefore);
            if (leaked.isEmpty()) {
                return;
            }
            Thread.sleep(50);
        } while (System.nanoTime() < deadline);
        assertThat(leaked).as("lingering pool-* threads after the SMTP timeout test").isEmpty();
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        jdbc.update("DELETE FROM email_message WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
        jdbc.update("DELETE FROM idempotency_key WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
        jdbc.update("DELETE FROM app_user WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
    }

    private EmailController controllerFor(String host, int port) {
        Map<String, Object> config = new HashMap<>();
        config.put("email_smtp_host", host);
        config.put("email_smtp_port", port);
        config.put("email_smtp_ssl", false);
        config.put("email_imap_host", "imap.example.com");
        config.put("email_imap_port", 993);
        config.put("email_imap_ssl", true);
        config.put("email_username", "agent@example.com");
        config.put("email_password", "ENCRYPTED");
        TenantService tenants = mock(TenantService.class);
        when(tenants.findTenantEntity(any())).thenAnswer(inv -> Optional.of(Tenant.builder()
                .id(inv.getArgument(0)).config(config).build()));
        EmailEncryptionService encryption = mock(EmailEncryptionService.class);
        when(encryption.decrypt(anyString())).thenReturn("pw");
        CustomerService customers = mock(CustomerService.class);
        when(customers.findById(any(), any())).thenAnswer(inv -> Optional.of(Customer.builder()
                .customerId(inv.getArgument(0)).tenantId(inv.getArgument(1))
                .email(new ArrayList<>(List.of("klient@example.com"))).build()));

        SmtpTimeouts timeouts = new SmtpTimeouts(TIMEOUT, TIMEOUT, TIMEOUT);
        EmailSendServiceImpl impl = new EmailSendServiceImpl(ctx.getBean(EmailMessageRepository.class),
                mock(EmailEventPublisher.class), tenants, encryption, mock(EmailTemplateService.class),
                mock(TemplateVariableResolver.class), mock(EmailAttachmentStorageService.class),
                JsonMappers.legacy(), customers, timeouts);
        IdempotencyService idempotency = new IdempotencyService(ctx.getBean(IdempotencyKeyRepository.class),
                Duration.ofHours(24), Duration.ofSeconds(10), Duration.ofMinutes(5), Duration.ofMillis(20));
        return new EmailController(ctx.getBean(EmailMessageService.class), impl, tenants, encryption,
                mock(EmailPollingService.class), idempotency);
    }

    private ResponseEntity<EmailMessageResponse> post(String key) {
        return controller.sendOutboundEmail(key,
                new OutboundEmailRequest(null, "Temat", null, "Tresc", customerId, null));
    }

    private int storedMessages() {
        return jdbc.queryForObject("SELECT count(*) FROM email_message WHERE tenant_id = ?", Integer.class, tenant);
    }

    private int keyRows(String key) {
        return jdbc.queryForObject("SELECT count(*) FROM idempotency_key WHERE tenant_id = ? AND idempotency_key = ?",
                Integer.class, tenant, key);
    }

    private long elapsedMsOf(Runnable action) {
        long start = System.nanoTime();
        action.run();
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    @Test
    @DisplayName("serwer przyjmuje polaczenie i milczy (brak powitania): timeout w connect, klucz zwolniony, retry wysyla")
    void silentAtGreetingReleasesKey() throws Exception {
        try (FakeSmtpServer server = new FakeSmtpServer(Behavior.SILENT_AT_GREETING, Behavior.ACCEPT_MESSAGE)) {
            controller = controllerFor("127.0.0.1", server.port());

            long elapsed = elapsedMsOf(() -> assertThatThrownBy(() -> post("k-greeting"))
                    .isInstanceOf(EmailSendService.EmailSendException.class)
                    .isNotInstanceOf(EmailSendService.EmailPostSendFailureException.class));

            assertThat(elapsed).as("fails within the read timeout, not hangs").isLessThan(BOUND_MS);
            assertThat(server.dataCommands()).isZero();
            assertThat(keyRows("k-greeting")).as("key released").isZero();

            var retry = post("k-greeting");

            assertThat(retry.getBody()).isNotNull();
            assertThat(server.acceptedMessages()).isEqualTo(1);
            assertThat(server.connections()).isEqualTo(2);
            assertThat(storedMessages()).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("serwer milczy po DATA: timeout w sendMessage = OUTCOME_UNKNOWN, retry dostaje 409 i nie wysyla")
    void silentAfterDataIsOutcomeUnknown() throws Exception {
        try (FakeSmtpServer server = new FakeSmtpServer(Behavior.SILENT_AFTER_DATA, Behavior.ACCEPT_MESSAGE)) {
            controller = controllerFor("127.0.0.1", server.port());

            long elapsed = elapsedMsOf(() -> assertThatThrownBy(() -> post("k-data"))
                    .isInstanceOf(EmailSendService.EmailSendException.class));

            assertThat(elapsed).as("fails within the read timeout, not hangs").isLessThan(BOUND_MS);
            assertThat(server.dataCommands()).isEqualTo(1);

            assertThatThrownBy(() -> post("k-data"))
                    .isInstanceOfSatisfying(IdempotencyConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(Code.OUTCOME_UNKNOWN));

            assertThat(server.connections()).as("the retry never reached SMTP").isEqualTo(1);
            assertThat(server.acceptedMessages()).isZero();
            assertThat(keyRows("k-data")).isEqualTo(1);
            assertThat(storedMessages()).isZero();
        }
    }

    @Test
    @DisplayName("adres, ktory nie odpowiada na polaczenie (pelna kolejka accept): timeout polaczenia, klucz zwolniony")
    void unreachableAddressReleasesKey() throws Exception {
        List<Socket> fillers = new ArrayList<>();
        // listening socket that never accepts; once its backlog is full the kernel drops further SYNs
        try (ServerSocket blackHole = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            boolean saturated = false;
            for (int i = 0; i < 20 && !saturated; i++) {
                Socket s = new Socket();
                fillers.add(s);
                try {
                    s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), blackHole.getLocalPort()), 200);
                } catch (SocketTimeoutException e) {
                    saturated = true;
                } catch (IOException e) {
                    break; // e.g. refused/reset instead of dropped: this platform cannot simulate a black hole
                }
            }
            if (!saturated && System.getenv("CI") != null) {
                org.junit.jupiter.api.Assertions.fail("CI must not skip the connect-timeout test: backlog did not saturate");
            }
            Assumptions.assumeTrue(saturated, "this kernel does not drop SYNs on a full backlog");
            controller = controllerFor("127.0.0.1", blackHole.getLocalPort());

            long elapsed = elapsedMsOf(() -> assertThatThrownBy(() -> post("k-black-hole"))
                    .isInstanceOf(EmailSendService.EmailSendException.class)
                    .hasRootCauseInstanceOf(SocketTimeoutException.class)
                    .isNotInstanceOf(EmailSendService.EmailPostSendFailureException.class));

            assertThat(elapsed).as("fails within the connect timeout, not hangs").isLessThan(BOUND_MS);
            assertThat(keyRows("k-black-hole")).as("key released").isZero();
            // the retry reaches SMTP again (fails the same way) instead of getting 409 OUTCOME_UNKNOWN
            assertThatThrownBy(() -> post("k-black-hole"))
                    .isInstanceOf(EmailSendService.EmailSendException.class);
            assertThat(storedMessages()).isZero();
        } finally {
            for (Socket s : fillers) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // best effort
                }
            }
        }
    }

    @Test
    @DisplayName("port bez nasluchu (connection refused): na pewno nie wyslano, klucz zwolniony, retry znow dociera do SMTP")
    void connectionRefusedReleasesKey() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = s.getLocalPort();
        }
        controller = controllerFor("127.0.0.1", closedPort);

        assertThatThrownBy(() -> post("k-refused"))
                .isInstanceOf(EmailSendService.EmailSendException.class)
                .hasRootCauseInstanceOf(java.net.ConnectException.class);
        assertThat(keyRows("k-refused")).as("key released").isZero();
        assertThatThrownBy(() -> post("k-refused")).isInstanceOf(EmailSendService.EmailSendException.class);
        assertThat(storedMessages()).isZero();
    }

    @Test
    @DisplayName("niepoprawny adres odbiorcy w fazie przygotowania (przed SMTP): EmailNotSentException, zero polaczen, klucz zwolniony")
    void invalidAddressInPrepareReleasesKey() throws Exception {
        try (FakeSmtpServer server = new FakeSmtpServer(Behavior.ACCEPT_MESSAGE)) {
            EmailAccountConfig config = EmailAccountConfig.builder().smtpHost("127.0.0.1").smtpPort(server.port())
                    .username("agent@example.com").build();
            EmailSendServiceImpl impl = new EmailSendServiceImpl(ctx.getBean(EmailMessageRepository.class),
                    mock(EmailEventPublisher.class), mock(TenantService.class), mock(EmailEncryptionService.class),
                    mock(EmailTemplateService.class), mock(TemplateVariableResolver.class),
                    mock(EmailAttachmentStorageService.class), JsonMappers.legacy(), mock(CustomerService.class),
                    new SmtpTimeouts(TIMEOUT, TIMEOUT, TIMEOUT));

            assertThatThrownBy(() -> impl.sendSmtp(config, "pw", "agent@example.com", "not an address", "Temat",
                    "<p>x</p>", "<id@example.com>", null, null, List.of()))
                    .isInstanceOf(EmailSendServiceImpl.EmailNotSentException.class);

            assertThat(EmailSendFailures.certainlyNotSent(new EmailSendService.EmailSendException("x",
                    new EmailSendServiceImpl.EmailNotSentException(new jakarta.mail.internet.AddressException("bad")))))
                    .isTrue();
            assertThat(server.connections()).isZero();
        }
    }
}
