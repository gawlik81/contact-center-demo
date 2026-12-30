package com.contactcenter.api.email;

import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.email.dto.EmailConfigRequest;
import com.contactcenter.api.email.dto.EmailConfigResponse;
import com.contactcenter.api.email.dto.EmailMessageResponse;
import com.contactcenter.api.email.dto.EmailReplyRequest;
import com.contactcenter.api.email.dto.OutboundEmailRequest;
import com.contactcenter.domain.email.*;
import com.contactcenter.domain.email.EmailMessage;
import com.contactcenter.domain.email.EmailMessageService;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.idempotency.IdempotencyScope;
import com.contactcenter.domain.idempotency.IdempotencyService;
import com.contactcenter.domain.idempotency.RequestFingerprint;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.security.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.mail.Store;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * REST API dla modułu Email.
 *
 * <p>Endpointy:
 * <ul>
 *   <li>GET  /api/email/messages          – lista wiadomości (paginacja)</li>
 *   <li>GET  /api/email/messages/{id}     – szczegóły wiadomości</li>
 *   <li>GET  /api/email/threads/{messageIdHeader} – wątek emaila</li>
 *   <li>POST /api/email/messages/{id}/reply – wysyłka odpowiedzi (z opcjonalnymi załącznikami)</li>
 *   <li>GET  /api/email/config            – odczyt konfiguracji IMAP/SMTP (bez hasła)</li>
 *   <li>PUT  /api/email/config            – zapis konfiguracji IMAP/SMTP (tylko ADMIN)</li>
 *   <li>POST /api/email/config/test       – test połączenia IMAP</li>
 * </ul>
 *
 * <p>Upload i pobieranie załączników obsługuje {@link EmailAttachmentController}.
 */
@Slf4j
@RestController
@RequestMapping("/api/email")
@RequiredArgsConstructor
@Tag(name = "Email", description = "Zarządzanie wiadomościami email i konfiguracją IMAP/SMTP")
public class EmailController {

    /** Opcjonalny nagłówek żądania: ponowienie z tym samym kluczem nie wysyła drugiej wiadomości (BE-391). */
    static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    /** Nagłówek odpowiedzi: wynik pochodzi z pierwszego żądania z tym kluczem, nic nie zostało wysłane. */
    static final String IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed";
    static final String OPERATION_EMAIL_OUTBOUND = "EMAIL_OUTBOUND";

    private final EmailMessageService emailMessageService;
    private final EmailSendService emailSendService;
    private final TenantService tenantService;
    private final EmailEncryptionService encryptionService;
    private final EmailPollingService emailPollingService;
    private final IdempotencyService idempotencyService;

    // =========================================================================
    // Wiadomości
    // =========================================================================

    /**
     * Lista wiadomości email dla bieżącego tenanta (paginacja).
     *
     * <p>Dostępne dla wszystkich uwierzytelnionych użytkowników tenanta.
     */
    @GetMapping("/messages")
    @Operation(summary = "Lista wiadomości email", description = "Paginowana lista wiadomości email dla bieżącego tenanta")
    public ResponseEntity<PagedResponse<EmailMessageResponse>> listMessages(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        Pageable pageable = PageRequest.of(page, Math.min(size, 100));
        Page<EmailMessage> messagesPage = emailMessageService.findAll(pageable);

        Page<EmailMessageResponse> mappedPage = messagesPage.map(EmailMessageResponse::from);
        return ResponseEntity.ok(PagedResponse.from(mappedPage));
    }

    /**
     * Szczegóły wiadomości email.
     */
    // BE-134: endpoint zna tylko {id} (message_id), bez message_at — lookup po samym identyfikatorze.
    // Koszt: PostgreSQL odpytuje indeks PK każdej partycji email_message (liczba partycji × indeks PK);
    // przy większej liczbie partycji rośnie wyłącznie koszt tego pojedynczego wiersza, nie skan tabeli.
    @GetMapping("/messages/{id}")
    @Operation(summary = "Szczegóły wiadomości email")
    public ResponseEntity<EmailMessageResponse> getMessage(@PathVariable UUID id) {
        EmailMessage message = emailMessageService.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Wiadomość email nie istnieje: " + id));

        return ResponseEntity.ok(EmailMessageResponse.from(message));
    }

    /**
     * Pobiera pierwszą wiadomość INBOUND powiązaną z kontaktem.
     *
     * <p>Używane przez AgentDesktop do załadowania widoku email po przydzieleniu kontaktu.
     *
     * @param contactId UUID kontaktu (z zakładki agenta)
     */
    @GetMapping("/contacts/{contactId}/message")
    @Operation(summary = "Wiadomość email dla kontaktu",
            description = "Zwraca pierwszą wiadomość INBOUND powiązaną z podanym contactId")
    public ResponseEntity<EmailMessageResponse> getMessageByContactId(@PathVariable UUID contactId) {
        UUID tenantId = TenantContext.getTenantId();

        EmailMessage message = emailMessageService.findFirstInboundByContactId(contactId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Brak wiadomości email dla kontaktu: " + contactId));

        return ResponseEntity.ok(EmailMessageResponse.from(message));
    }

    /**
     * Wątek emaila – oryginalna wiadomość + wszystkie odpowiedzi.
     *
     * @param messageIdHeader nagłówek RFC 2822 Message-ID wiadomości oryginalnej (URL-encoded)
     */
    @GetMapping("/threads/{messageIdHeader}")
    @Operation(summary = "Wątek emaila", description = "Pobiera wątek emaila – oryginał + odpowiedzi")
    public ResponseEntity<PagedResponse<EmailMessageResponse>> getThread(
            @PathVariable String messageIdHeader,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {

        UUID tenantId = TenantContext.getTenantId();
        Pageable pageable = PageRequest.of(page, Math.min(size, 100));

        Page<EmailMessage> threadPage = emailMessageService
                .findByThreadRootMessageId(messageIdHeader, tenantId, pageable);

        Page<EmailMessageResponse> mappedThread = threadPage.map(EmailMessageResponse::from);
        return ResponseEntity.ok(PagedResponse.from(mappedThread));
    }

    /**
     * Wysyłka odpowiedzi na wiadomość email, opcjonalnie z załącznikami.
     *
     * <p>Załączniki muszą być wcześniej załadowane przez
     * {@code POST /api/email/attachments/upload} – klient przekazuje {@code s3Key}.
     *
     * <p>Dostępne dla agentów i supervisorów.
     */
    @PostMapping("/messages/{id}/reply")
    @Operation(summary = "Wyślij odpowiedź email",
               description = "Wysyła odpowiedź; opcjonalne pole attachments przyjmuje listę s3Key z wcześniejszego uploadu")
    public ResponseEntity<EmailMessageResponse> replyToMessage(
            @PathVariable UUID id,
            @Valid @RequestBody EmailReplyRequest request) {

        UUID tenantId = TenantContext.getTenantId();
        UUID agentId  = TenantContext.getUserId();

        List<EmailReplyRequest.PendingAttachment> attachments =
                request.attachments() != null ? request.attachments() : List.of();

        EmailMessage reply = emailSendService.sendReply(tenantId, id,
                request.bodyHtml(), request.subject(), agentId, attachments);

        log.info("[EmailController] Odpowiedź wysłana: replyId={}, originalId={}, agent={}, attachments={}",
                reply.getId(), id, agentId, attachments.size());

        return ResponseEntity.ok(EmailMessageResponse.from(reply));
    }

    /**
     * Wysyłka nowej wiadomości email ad hoc – bez powiązania z istniejącym wątkiem.
     *
     * <p>Tworzy nowy wątek emailowy (brak nagłówków In-Reply-To / References).
     * Dostępne dla agentów, supervisorów i administratorów.
     *
     * <p>Kontrakt BE-370: {@code bodyHtml} (web) = HTML, {@code toAddress} wymagany, opcjonalny {@code customerId}
     * wiąże kontakt z klientem; {@code bodyText} (mobile) = tekst escapowany po stronie serwera, {@code customerId}
     * wymagany, adres wyłącznie z karty klienta. Dokładnie jedno z {@code bodyHtml}/{@code bodyText}.
     */
    @PostMapping("/messages/outbound")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(summary = "Wyślij nowy email ad hoc",
               description = "Wysyła nową wiadomość email do klienta bez powiązania z istniejącym wątkiem. "
                       + "Opcjonalny nagłówek Idempotency-Key (1-255 znaków ASCII): ponowienie tego samego żądania "
                       + "zwraca pierwszy wynik bez drugiej wysyłki (nagłówek odpowiedzi Idempotent-Replayed: true); "
                       + "ten sam klucz z inną treścią, żądanie w toku albo wysyłka o nieznanym wyniku to 409 z polem code.")
    public ResponseEntity<EmailMessageResponse> sendOutboundEmail(
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody OutboundEmailRequest request) {

        UUID tenantId = TenantContext.getTenantId();
        UUID agentId  = TenantContext.getUserId();

        if (idempotencyKey == null) {
            // web: bez nagłówka zachowanie bez zmian (BE-370)
            return ResponseEntity.ok(EmailMessageResponse.from(sendOutbound(tenantId, agentId, request)));
        }

        IdempotencyScope scope = idempotencyScope(tenantId, agentId, idempotencyKey, request);
        IdempotencyService.Outcome<EmailMessage> outcome = idempotencyService.execute(scope,
                () -> sendOutbound(tenantId, agentId, request),
                sent -> Map.of("messageId", sent.getId().toString(), "messageAt", sent.getMessageAt().toString()),
                ref -> emailMessageService.findById(UUID.fromString(ref.get("messageId")),
                        Instant.parse(ref.get("messageAt"))),
                EmailSendFailures::certainlyNotSent);

        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (outcome.replayed()) {
            response.header(IDEMPOTENT_REPLAYED_HEADER, "true");
        }
        return response.body(EmailMessageResponse.from(outcome.value()));
    }

    private EmailMessage sendOutbound(UUID tenantId, UUID agentId, OutboundEmailRequest request) {
        EmailMessage sent;
        if (request.bodyText() != null && !request.bodyText().isBlank()) {
            // mobile (BE-370): tekst escapowany po stronie serwera, adres z karty klienta
            sent = emailSendService.sendNewToCustomer(tenantId, request.customerId(), request.toAddress(),
                    request.subject(), request.bodyText(), agentId, request.attachments());
        } else if (request.customerId() != null) {
            // web (BE-370): HTML i odbiorca bez zmian, kontakt wiazany z klientem
            sent = emailSendService.sendNewLinkedToCustomer(tenantId, request.customerId(), request.toAddress(),
                    request.subject(), request.bodyHtml(), agentId, request.attachments());
        } else {
            sent = emailSendService.sendNew(tenantId, request.toAddress(),
                    request.subject(), request.bodyHtml(), agentId, request.attachments());
        }

        log.info("[EmailController] Email ad hoc wysłany: id={}, agent={}, customer={}",
                sent.getId(), agentId, request.customerId());
        return sent;
    }

    /**
     * Canonical form of the request for {@code Idempotency-Key}: an explicit field list in a fixed order (attachments
     * in order, a missing list equals an empty one), independent of the DTO shape and of Jackson. A new optional field
     * of {@link OutboundEmailRequest} does NOT enter it unless added here together with a new version tag.
     */
    static String outboundFingerprint(OutboundEmailRequest r) {
        RequestFingerprint f = RequestFingerprint.of("email-outbound/1")
                .add(r.toAddress()).add(r.subject()).add(r.bodyHtml()).add(r.bodyText()).add(r.customerId());
        List<EmailReplyRequest.PendingAttachment> attachments = r.attachments() == null ? List.of() : r.attachments();
        f.add(attachments.size());
        for (EmailReplyRequest.PendingAttachment a : attachments) {
            f.add(a == null ? null : a.s3Key()).add(a == null ? null : a.filename())
                    .add(a == null ? null : a.contentType()).add(a == null ? null : a.sizeBytes());
        }
        return f.hex();
    }

    private IdempotencyScope idempotencyScope(UUID tenantId, UUID agentId, String key, OutboundEmailRequest request) {
        try {
            return new IdempotencyScope(tenantId, agentId, OPERATION_EMAIL_OUTBOUND, key,
                    outboundFingerprint(request));
        } catch (IllegalArgumentException e) {
            throw new BusinessValidationException("Nagłówek Idempotency-Key musi mieć od 1 do "
                    + IdempotencyScope.MAX_KEY_LENGTH + " drukowalnych znaków ASCII bez spacji");
        }
    }

    // =========================================================================
    // Konfiguracja IMAP/SMTP
    // =========================================================================

    /**
     * Odczyt konfiguracji email tenanta – BEZ hasła.
     *
     * <p>Dostępne wyłącznie dla ADMIN (konfiguracja email/SMTP to jeden z 5 technicznych obszarów odebranych SUPERVISOR w refaktorze ról).
     */
    @GetMapping("/config")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Odczyt konfiguracji email", description = "Zwraca konfigurację IMAP/SMTP bez hasła")
    public ResponseEntity<EmailConfigResponse> getConfig() {
        UUID tenantId = TenantContext.getTenantId();

        Tenant tenant = tenantService.findTenantEntity(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant nie istnieje: " + tenantId));

        EmailAccountConfig config = EmailAccountConfig.fromTenantConfig(tenant.getConfig());
        if (config == null) {
            return ResponseEntity.notFound().build();
        }

        boolean emailEnabled = Boolean.TRUE.equals(tenant.getConfig().get("email_enabled"));
        return ResponseEntity.ok(EmailConfigResponse.from(config, emailEnabled, tenant.getConfig()));
    }

    /**
     * Zapis konfiguracji email tenanta.
     *
     * <p>Hasło jest szyfrowane AES-256-GCM przed zapisem do JSONB.
     * Gdy {@code password} jest null – zachowuje istniejące hasło.
     *
     * <p>Dostępne wyłącznie dla ADMIN (konfiguracja email/SMTP to jeden z 5 technicznych obszarów odebranych SUPERVISOR w refaktorze ról).
     */
    @PutMapping("/config")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Zapis konfiguracji email", description = "Zapisuje konfigurację IMAP/SMTP; hasło jest szyfrowane AES-256")
    public ResponseEntity<EmailConfigResponse> updateConfig(
            @Valid @RequestBody EmailConfigRequest request) {

        UUID tenantId = TenantContext.getTenantId();

        Tenant tenant = tenantService.findTenantEntity(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant nie istnieje: " + tenantId));

        Map<String, Object> config = tenant.getConfig();

        // Zaszyfruj hasło jeśli podane; zachowaj istniejące gdy null
        String encryptedPassword;
        if (request.password() != null && !request.password().isBlank()) {
            encryptedPassword = encryptionService.encrypt(request.password());
        } else {
            encryptedPassword = (String) config.get("email_password");
        }

        // Zbuduj konfigurację i scal z tenant.config
        EmailAccountConfig emailConfig = EmailAccountConfig.builder()
                .imapHost(request.imapHost())
                .imapPort(request.imapPort())
                .imapSsl(request.imapSsl())
                .smtpHost(request.smtpHost())
                .smtpPort(request.smtpPort())
                .smtpSsl(request.smtpSsl())
                .username(request.username())
                .password(encryptedPassword)
                .pollIntervalSeconds(request.pollIntervalSeconds())
                .build();

        // Tylko zmieniane klucze: scalanie z aktualną konfiguracją robi serwis pod blokadą (BE-465)
        Map<String, Object> changes = emailConfig.toTenantConfig();
        if (request.password() == null || request.password().isBlank()) {
            changes.remove("email_password"); // nie nadpisuj hasła zmienionego równolegle
        }
        changes.put("email_enabled", request.emailEnabled());

        // Ustaw lub usuń domyślną kolejkę email
        Set<String> removedKeys = new HashSet<>();
        if (request.defaultQueueId() != null) {
            changes.put("email_default_queue_id", request.defaultQueueId().toString());
        } else {
            removedKeys.add("email_default_queue_id");
        }

        tenantService.updateTenantConfig(tenantId, changes, removedKeys);

        log.info("[EmailController] Konfiguracja email zapisana: tenant={}, user={}, enabled={}",
                tenantId, request.username(), request.emailEnabled());

        return ResponseEntity.ok(EmailConfigResponse.from(emailConfig, request.emailEnabled(), changes));
    }

    /**
     * Test połączenia IMAP – weryfikuje poprawność konfiguracji.
     *
     * <p>Próbuje nawiązać połączenie IMAP z podanymi danymi i zwraca wynik.
     * Hasło podane w żądaniu używane tylko do testu – nie jest zapisywane.
     *
     * <p>Dostępne wyłącznie dla ADMIN (konfiguracja email/SMTP to jeden z 5 technicznych obszarów odebranych SUPERVISOR w refaktorze ról).
     */
    @PostMapping("/config/test")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Test połączenia IMAP", description = "Testuje połączenie IMAP bez zapisywania konfiguracji")
    public ResponseEntity<ImapTestResponse> testImapConnection(
            @Valid @RequestBody EmailConfigRequest request) {

        UUID tenantId = TenantContext.getTenantId();

        if (request.password() == null || request.password().isBlank()) {
            return ResponseEntity.badRequest().body(
                    new ImapTestResponse(false, "Hasło jest wymagane do testu połączenia"));
        }

        EmailAccountConfig config = EmailAccountConfig.builder()
                .imapHost(request.imapHost())
                .imapPort(request.imapPort())
                .imapSsl(request.imapSsl())
                .smtpHost(request.smtpHost())
                .smtpPort(request.smtpPort())
                .smtpSsl(request.smtpSsl())
                .username(request.username())
                .password(request.password()) // plaintext – tylko do testu
                .build();

        log.info("[EmailController] Test IMAP: host={}, port={}, user={}, tenant={}",
                config.getImapHost(), config.getImapPort(), config.getUsername(), tenantId);

        Store store = null;
        try {
            store = emailPollingService.connectImap(config, request.password());
            log.info("[EmailController] Test IMAP OK: tenant={}", tenantId);
            return ResponseEntity.ok(new ImapTestResponse(true, "Połączenie IMAP udane"));
        } catch (Exception e) {
            log.warn("[EmailController] Test IMAP nie powiódł się: tenant={}, error={}",
                    tenantId, e.getMessage());
            return ResponseEntity.ok(new ImapTestResponse(false, "Błąd IMAP: " + e.getMessage()));
        } finally {
            if (store != null) {
                try { store.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** DTO odpowiedzi testu połączenia IMAP. */
    public record ImapTestResponse(boolean success, String message) {}
}
