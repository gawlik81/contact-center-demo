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
 * BE-391 end to end on a REAL PostgreSQL under a role without BYPASSRLS: {@code POST /api/email/messages/outbound} with
 * an {@code Idempotency-Key}. Real: {@link EmailController}, {@link EmailSendServiceImpl} (only the SMTP call is a
 * counting stand-in), {@link EmailMessageRepository}, the idempotency mechanism. "One contact" is asserted as one
 * {@code email.sent} event: the contact is created from that event ({@code EmailContactCreator}).
 */
@DisplayName("Wysylka e-maila z Idempotency-Key (BE-391, real DB)")
class EmailOutboundIdempotencyIntegrationTest {

    private static final String ROLE = "cc_be391_email";
    private static final String NAME = "Tenant BE-391 email ";

    private static HikariDataSource superuserPool;
    private static HikariDataSource restrictedPool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;

    private UUID tenant;
    private UUID agent;
    private UUID customerId;
    private final AtomicInteger smtpSends = new AtomicInteger();
    private volatile long smtpMillis;
    private volatile MessagingException smtpFailure;
    private EmailEventPublisher publisher;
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
    void setUp() throws Exception {
        tenant = PostgresTestDatabase.insertTenant(jdbc, NAME + UUID.randomUUID());
        agent = insertUser(tenant);
        customerId = UUID.randomUUID();
        TenantContext.setTenantId(tenant);
        TenantContext.setUserId(agent);
        smtpSends.set(0);
        smtpMillis = 0;
        smtpFailure = null;
        controller = controllerFor(tenant);
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        jdbc.update("DELETE FROM email_message WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
        jdbc.update("DELETE FROM idempotency_key WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
        jdbc.update("DELETE FROM app_user WHERE tenant_id IN (SELECT tenant_id FROM tenant WHERE name LIKE ?)", NAME + "%");
    }

    private UUID insertUser(UUID tenantId) {
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash) VALUES (?, ?, 'AGENT', ?, ?)",
                user, tenantId, "be391-" + user + "@example.test", "x".repeat(60));
        return user;
    }

    private EmailController controllerFor(UUID tenantId) throws Exception {
        Map<String, Object> config = new HashMap<>();
        config.put("email_smtp_host", "smtp.example.com");
        config.put("email_smtp_port", 587);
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
        publisher = mock(EmailEventPublisher.class);

        EmailSendServiceImpl impl = spy(new EmailSendServiceImpl(ctx.getBean(EmailMessageRepository.class), publisher,
                tenants, encryption, mock(EmailTemplateService.class), mock(TemplateVariableResolver.class),
                mock(EmailAttachmentStorageService.class), JsonMappers.legacy(), customers, SmtpTimeouts.defaults()));
        // the only stand-in: the SMTP call (counts sends, can be slow or fail)
        doAnswer(inv -> {
            smtpSends.incrementAndGet();
            if (smtpMillis > 0) {
                Thread.sleep(smtpMillis);
            }
            if (smtpFailure != null) {
                throw smtpFailure;
            }
            return null;
        }).when(impl).sendSmtp(any(), anyString(), anyString(), anyString(), anyString(), anyString(), anyString(),
                isNull(), isNull(), anyList(), anyString());

        IdempotencyService idempotency = new IdempotencyService(ctx.getBean(IdempotencyKeyRepository.class),
                Duration.ofHours(24), Duration.ofSeconds(10), Duration.ofMinutes(5),
                Duration.ofMillis(20));
        return new EmailController(ctx.getBean(EmailMessageService.class), impl, tenants, encryption,
                mock(EmailPollingService.class), idempotency);
    }

    private OutboundEmailRequest mobileRequest(String text) {
        return new OutboundEmailRequest(null, "Temat", null, text, customerId, null);
    }

    private ResponseEntity<EmailMessageResponse> post(EmailController c, String key, OutboundEmailRequest request) {
        return c.sendOutboundEmail(key, request);
    }

    private int storedMessages(UUID tenantId) {
        return jdbc.queryForObject("SELECT count(*) FROM email_message WHERE tenant_id = ?", Integer.class, tenantId);
    }

    @Test
    @DisplayName("ten sam klucz kolejno: jedna wysylka SMTP, jedna wiadomosc, jedno zdarzenie email.sent; powtorka zwraca pierwszy wynik")
    void sameKeySequential() {
        var first = post(controller, "retry-1", mobileRequest("Dzien dobry"));
        var second = post(controller, "retry-1", mobileRequest("Dzien dobry"));

        assertThat(smtpSends).hasValue(1);
        assertThat(storedMessages(tenant)).isEqualTo(1);
        verify(publisher, times(1)).publishSent(any(), any(), any());
        assertThat(second.getBody().id()).isEqualTo(first.getBody().id());
        assertThat(first.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
    }

    @Test
    @DisplayName("ten sam klucz rownolegle (prawdziwa wspolbieznosc): jedna wysylka SMTP, jeden kontakt (jedno zdarzenie)")
    void sameKeyParallel() throws Exception {
        smtpMillis = 500;
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<ResponseEntity<EmailMessageResponse>>> futures = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                futures.add(pool.submit((Callable<ResponseEntity<EmailMessageResponse>>) () -> {
                    TenantContext.setTenantId(tenant);
                    TenantContext.setUserId(agent);
                    try {
                        go.await();
                        return post(controller, "parallel-1", mobileRequest("Rownolegle"));
                    } finally {
                        TenantContext.clear();
                    }
                }));
            }
            go.countDown();
            List<UUID> ids = new ArrayList<>();
            for (Future<ResponseEntity<EmailMessageResponse>> f : futures) {
                ids.add(f.get(30, TimeUnit.SECONDS).getBody().id());
            }

            assertThat(smtpSends).hasValue(1);
            assertThat(storedMessages(tenant)).isEqualTo(1);
            verify(publisher, times(1)).publishSent(any(), any(), any());
            assertThat(ids.stream().distinct()).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("ten sam klucz z inna trescia: 409 KEY_REUSED_WITH_DIFFERENT_REQUEST, bez drugiej wysylki")
    void sameKeyDifferentBody() {
        post(controller, "k-body", mobileRequest("Pierwsza tresc"));

        assertThatThrownBy(() -> post(controller, "k-body", mobileRequest("Inna tresc")))
                .isInstanceOfSatisfying(IdempotencyConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.KEY_REUSED_WITH_DIFFERENT_REQUEST));
        assertThat(smtpSends).hasValue(1);
    }

    @Test
    @DisplayName("ten sam klucz u innego agenta i u innego tenanta: nie koliduje, wysylaja obie wiadomosci")
    void otherAgentAndOtherTenant() throws Exception {
        post(controller, "shared-key", mobileRequest("A"));

        UUID otherAgent = insertUser(tenant);
        TenantContext.setUserId(otherAgent);
        post(controller, "shared-key", mobileRequest("A"));

        UUID otherTenant = PostgresTestDatabase.insertTenant(jdbc, NAME + "other " + UUID.randomUUID());
        UUID otherTenantAgent = insertUser(otherTenant);
        TenantContext.setTenantId(otherTenant);
        TenantContext.setUserId(otherTenantAgent);
        post(controllerFor(otherTenant), "shared-key", mobileRequest("A"));

        assertThat(smtpSends).hasValue(3);
        assertThat(storedMessages(tenant)).isEqualTo(2);
        assertThat(storedMessages(otherTenant)).isEqualTo(1);
    }

    @Test
    @DisplayName("bez naglowka (web): zachowanie bez zmian - kazde zadanie wysyla, brak wpisow w idempotency_key")
    void withoutHeaderUnchanged() {
        post(controller, null, mobileRequest("To samo"));
        post(controller, null, mobileRequest("To samo"));

        assertThat(smtpSends).hasValue(2);
        assertThat(storedMessages(tenant)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_key WHERE tenant_id = ?", Integer.class, tenant))
                .isZero();
    }

    @Test
    @DisplayName("blad SMTP po mozliwej wysylce (timeout): ponowienie NIE wysyla po cichu, dostaje 409 OUTCOME_UNKNOWN")
    void smtpTimeoutIsNotRetriedSilently() {
        smtpFailure = new MessagingException("Read timed out");

        assertThatThrownBy(() -> post(controller, "k-timeout", mobileRequest("Tresc")))
                .isInstanceOf(EmailSendService.EmailSendException.class);
        smtpFailure = null;

        assertThatThrownBy(() -> post(controller, "k-timeout", mobileRequest("Tresc")))
                .isInstanceOfSatisfying(IdempotencyConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo(Code.OUTCOME_UNKNOWN));
        assertThat(smtpSends).as("only the first attempt reached SMTP").hasValue(1);
        assertThat(storedMessages(tenant)).isZero();
    }

    @Test
    @DisplayName("odmowa logowania SMTP (pewnie nie wyslano): klucz zwolniony, ponowienie z tym samym kluczem wysyla")
    void authFailureReleasesKey() {
        smtpFailure = new AuthenticationFailedException("535 bad credentials");
        assertThatThrownBy(() -> post(controller, "k-auth", mobileRequest("Tresc")))
                .isInstanceOf(EmailSendService.EmailSendException.class);
        smtpFailure = null;

        var retry = post(controller, "k-auth", mobileRequest("Tresc"));

        assertThat(retry.getBody()).isNotNull();
        assertThat(smtpSends).hasValue(2);
        assertThat(storedMessages(tenant)).isEqualTo(1);
        verify(publisher, times(1)).publishSent(any(), any(), any());
    }

    @Test
    @DisplayName("walidacja przed SMTP (klient bez poprawnego adresu): klucz zwolniony, brak wysylki")
    void validationFailureBeforeSmtpReleasesKey() throws Exception {
        TenantContext.setTenantId(tenant);
        // a request with a customer address that is not on the card -> 422 before SMTP
        var bad = new OutboundEmailRequest("obcy@example.com", "Temat", null, "Tresc", customerId, null);

        assertThatThrownBy(() -> post(controller, "k-422", bad))
                .isInstanceOf(com.contactcenter.domain.exception.BusinessValidationException.class);

        assertThat(smtpSends).hasValue(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM idempotency_key WHERE idempotency_key = 'k-422'",
                Integer.class)).isZero();
        assertThat(post(controller, "k-422", mobileRequest("Tresc")).getBody()).isNotNull();
        assertThat(smtpSends).hasValue(1);
    }

    @Test
    @DisplayName("SMTP przyjelo, zapis/event rzuca wyjatek typu 'przed wysylka' (404/422/403): klucz NIE jest zwolniony, retry nie wysyla")
    void failureAfterSmtpNeverReleasesKeyWhateverItsType() {
        RuntimeException[] afterSend = {
                new com.contactcenter.domain.exception.ResourceNotFoundException("x"),
                new com.contactcenter.domain.exception.BusinessValidationException("x"),
                new com.contactcenter.domain.exception.CrossTenantAccessException(UUID.randomUUID(), tenant, UUID.randomUUID())};
        int expectedSends = 0;
        for (RuntimeException failure : afterSend) {
            String key = "after-send-" + failure.getClass().getSimpleName();
            org.mockito.Mockito.doThrow(failure).when(publisher).publishSent(any(), any(), any());

            assertThatThrownBy(() -> post(controller, key, mobileRequest("Tresc")))
                    .isInstanceOf(EmailSendService.EmailPostSendFailureException.class).hasCause(failure);
            expectedSends++;
            assertThatThrownBy(() -> post(controller, key, mobileRequest("Tresc")))
                    .isInstanceOfSatisfying(IdempotencyConflictException.class,
                            e -> assertThat(e.getCode()).isEqualTo(Code.OUTCOME_UNKNOWN));
            assertThat(smtpSends).as("retry must not reach SMTP (%s)", failure.getClass().getSimpleName())
                    .hasValue(expectedSends);
        }
    }

    @Test
    @DisplayName("serwer odrzucil wszystkich odbiorcow (SendFailedException bez przyjetych adresow): klucz zwolniony, retry wysyla")
    void rejectedRecipientReleasesKey() {
        smtpFailure = new jakarta.mail.SendFailedException("550 no such user", null, new jakarta.mail.Address[0],
                new jakarta.mail.Address[0], new jakarta.mail.Address[0]);
        assertThatThrownBy(() -> post(controller, "k-rcpt", mobileRequest("Tresc")))
                .isInstanceOf(EmailSendService.EmailSendException.class);
        smtpFailure = null;

        assertThat(post(controller, "k-rcpt", mobileRequest("Tresc")).getBody()).isNotNull();
        assertThat(smtpSends).hasValue(2);
    }
}
