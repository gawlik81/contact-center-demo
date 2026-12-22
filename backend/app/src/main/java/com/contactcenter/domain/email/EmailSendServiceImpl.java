package com.contactcenter.domain.email;

import com.contactcenter.api.email.dto.EmailReplyRequest;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.exception.BusinessValidationException;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.tenant.Tenant;
import com.contactcenter.domain.tenant.TenantService;
import tools.jackson.databind.ObjectMapper;
import jakarta.activation.DataHandler;
import jakarta.mail.*;
import jakarta.mail.internet.*;
import jakarta.mail.util.ByteArrayDataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
class EmailSendServiceImpl implements EmailSendService {

    private final EmailMessageRepository emailMessageRepository;
    private final EmailEventPublisher emailEventPublisher;
    private final TenantService tenantService;
    private final EmailEncryptionService encryptionService;
    private final EmailTemplateService emailTemplateService;
    private final TemplateVariableResolver templateVariableResolver;
    private final EmailAttachmentStorageService attachmentStorageService;
    private final ObjectMapper objectMapper;
    private final CustomerService customerService;
    private final SmtpTimeouts smtpTimeouts;

    // =========================================================================
    // Wysyłka odpowiedzi
    // =========================================================================

    @Override
    @Transactional
    public EmailMessage sendReply(UUID tenantId, UUID originalMessageId,
                                   String bodyHtml, String subject, UUID agentId,
                                   List<EmailReplyRequest.PendingAttachment> attachments) {

        // 0. Allow-lista s3Key PRZED jakąkolwiek interakcją z DB/S3/SMTP (BE-143) — cudzy klucz
        //    albo próba path traversal odrzuca CAŁE żądanie, nie tylko wadliwy załącznik.
        List<EmailReplyRequest.PendingAttachment> safeAttachments =
                attachments != null ? attachments : List.of();
        validateAttachmentKeys(tenantId, safeAttachments);

        // 1. Pobierz oryginalną wiadomość (BE-134: lookup po samym id — API nie zna message_at;
        //    koszt i uzasadnienie: Javadoc EmailMessageRepository#findById(UUID))
        EmailMessage original = emailMessageRepository.findById(originalMessageId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Wiadomość email nie istnieje: " + originalMessageId));

        // 2. Pobierz konfigurację SMTP tenanta
        Tenant tenant = tenantService.findTenantEntity(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant nie istnieje: " + tenantId));

        EmailAccountConfig config = EmailAccountConfig.fromTenantConfig(tenant.getConfig());
        if (config == null) {
            throw new EmailSendException("Tenant " + tenantId + " nie ma skonfigurowanego konta SMTP");
        }

        String password;
        try {
            password = encryptionService.decrypt(config.getPassword());
        } catch (EmailEncryptionService.EmailEncryptionException e) {
            throw new EmailSendException("Nie można odszyfrować hasła SMTP", e);
        }

        // 3. Wyznacz temat (dodaj "Re: " jeśli brak)
        String replySubject = subject != null && !subject.isBlank()
                ? subject
                : buildReplySubject(original.getSubject());

        // 4. Generuj Message-ID dla odpowiedzi
        String newMessageId = "<" + UUID.randomUUID() + "@" + extractDomain(config.getUsername()) + ">";

        // 5. Wyślij przez SMTP
        log.info("[EmailSend] Wysyłam odpowiedź: originalId={}, to={}, tenant={}, agent={}, attachments={}",
                originalMessageId, original.getFromAddress(), tenantId, agentId, safeAttachments.size());

        try {
            sendSmtp(config, password, config.getUsername(), original.getFromAddress(),
                    replySubject, bodyHtml, newMessageId,
                    original.getMessageIdHeader(), // In-Reply-To
                    buildReferences(original),     // References
                    safeAttachments);
        } catch (MessagingException e) {
            log.error("[EmailSend] Błąd SMTP: tenant={}, to={}, error={}",
                    tenantId, original.getFromAddress(), e.getMessage(), e);
            throw new EmailSendException("Wysyłka SMTP nie powiodła się: " + e.getMessage(), e);
        }

        // 6. Zbuduj JSON metadanych załączników dla OUTBOUND
        String attachmentsJson = buildAttachmentsJson(safeAttachments);

        // 7. Zapisz jako OUTBOUND w DB. BE-134: messageAt = sentAt — ten sam Instant, ustawiany RAZ.
        Instant sentAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        EmailMessage reply = EmailMessage.builder()
                .tenantId(tenantId)
                .contactId(original.getContactId())
                .direction(EmailMessage.Direction.OUTBOUND.name())
                .fromAddress(config.getUsername())
                .toAddress(original.getFromAddress())
                .subject(replySubject)
                .bodyHtml(bodyHtml)
                .messageIdHeader(newMessageId)
                .inReplyTo(original.getMessageIdHeader())
                .attachments(attachmentsJson)
                .sentAt(sentAt)
                .messageAt(sentAt)
                .deliveryStatus(EmailMessage.DeliveryStatus.SENT.name())
                .build();

        EmailMessage saved = saveNewOutbound(reply);

        // 8. Publikuj event
        emailEventPublisher.publishSent(saved, agentId);

        log.info("[EmailSend] Odpowiedź wysłana i zapisana: replyId={}, originalId={}, agent={}",
                saved.getId(), originalMessageId, agentId);

        return saved;
    }

    // =========================================================================
    // Wysyłka z szablonem
    // =========================================================================

    @Override
    @Transactional
    public EmailMessage sendReplyWithTemplate(UUID tenantId, UUID originalMessageId,
                                              UUID templateId, Map<String, Object> variables,
                                              UUID agentId) {

        log.info("[EmailSend] Wysyłam odpowiedź z szablonem: templateId={}, originalId={}, tenant={}, agent={}",
                templateId, originalMessageId, tenantId, agentId);

        // Pobierz contactId z oryginalnej wiadomości, aby auto-uzupełnić predefiniowane zmienne
        // (BE-134: lookup po samym id — koszt: Javadoc EmailMessageRepository#findById(UUID))
        EmailMessage original = emailMessageRepository.findById(originalMessageId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Wiadomość email nie istnieje: " + originalMessageId));

        Map<String, Object> predefined = templateVariableResolver.resolveForContext(original.getContactId(), agentId);
        Map<String, Object> allVars = templateVariableResolver.mergeWithCustom(predefined, variables);

        // Renderuj szablon – predefiniowane zmienne są już uzupełnione
        RenderedEmailTemplate rendered = emailTemplateService.render(templateId, allVars);

        // Wyślij przez istniejącą metodę z wyrenderowanymi wartościami (bez załączników)
        return sendReply(tenantId, originalMessageId, rendered.bodyHtml(), rendered.subject(), agentId, List.of());
    }

    // =========================================================================
    // Wysyłka nowej wiadomości (ad hoc)
    // =========================================================================

    @Override
    @Transactional
    public EmailMessage sendNew(UUID tenantId, String toAddress, String subject,
                                String bodyHtml, UUID agentId,
                                List<EmailReplyRequest.PendingAttachment> attachments) {
        return doSendNew(tenantId, toAddress, subject, bodyHtml, null, agentId, attachments, null);
    }

    // =========================================================================
    // Wysyłka nowej wiadomości do klienta z karty (BE-370)
    // =========================================================================

    @Override
    @Transactional
    public EmailMessage sendNewLinkedToCustomer(UUID tenantId, UUID customerId, String toAddress, String subject,
                                                String bodyHtml, UUID agentId,
                                                List<EmailReplyRequest.PendingAttachment> attachments) {
        // Web: odbiorca i HTML dokladnie jak w sendNew; klient (404 gdy cudzy tenant / zanonimizowany) tylko wiaze kontakt.
        requireCustomer(tenantId, customerId);
        return doSendNew(tenantId, toAddress, subject, bodyHtml, null, agentId, attachments, customerId);
    }

    @Override
    @Transactional
    public EmailMessage sendNewToCustomer(UUID tenantId, UUID customerId, String requestedToAddress, String subject,
                                          String bodyText, UUID agentId,
                                          List<EmailReplyRequest.PendingAttachment> attachments) {
        Customer customer = requireCustomer(tenantId, customerId);

        // Adres wylacznie z karty klienta: brak w zadaniu -> pierwszy poprawny; podany musi byc na karcie.
        List<String> deliverable = deliverableEmails(customer);
        if (deliverable.isEmpty()) {
            throw new BusinessValidationException("Klient nie ma poprawnego adresu e-mail");
        }
        String toAddress;
        if (requestedToAddress == null || requestedToAddress.isBlank()) {
            toAddress = deliverable.get(0);
        } else {
            String wanted = requestedToAddress.trim();
            toAddress = deliverable.stream().filter(a -> a.equalsIgnoreCase(wanted)).findFirst()
                    .orElseThrow(() -> new BusinessValidationException(
                            "Adres odbiorcy nie należy do adresów z karty klienta"));
        }

        // Tresc od klienta API jest tekstem: escapowanie po stronie serwera, nowe linie -> <br>.
        String text = bodyText == null ? "" : bodyText.replace("\r\n", "\n").replace('\r', '\n');
        String safeBodyHtml = HtmlUtils.htmlEscape(text).replace("\n", "<br>");
        // Temat to naglowek, nie HTML: usuwamy znaki nowej linii (header injection).
        String safeSubject = subject == null ? null : subject.replaceAll("[\\r\\n]+", " ").trim();

        return doSendNew(tenantId, toAddress, safeSubject, safeBodyHtml, text, agentId, attachments, customerId);
    }

    /** Klient z innego tenanta, nieistniejacy albo zanonimizowany (RODO) -> 404 jak w GET /api/customers/{id}. */
    private Customer requireCustomer(UUID tenantId, UUID customerId) {
        return customerService.findById(customerId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Klient nie istnieje lub nie należy do tego tenanta: " + customerId));
    }

    /** Adresy z karty klienta, ktore przechodza scisle parsowanie RFC 822, w kolejnosci karty; tylko sam adres. */
    private static List<String> deliverableEmails(Customer customer) {
        List<String> result = new ArrayList<>();
        if (customer.getEmail() == null) {
            return result;
        }
        for (String candidate : customer.getEmail()) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            try {
                InternetAddress parsed = new InternetAddress(candidate.trim(), true);
                parsed.validate();
                result.add(parsed.getAddress());
            } catch (AddressException e) {
                // nieprawidlowy wpis na karcie - pomijamy
            }
        }
        return result;
    }

    private EmailMessage doSendNew(UUID tenantId, String toAddress, String subject,
                                   String bodyHtml, String plainText, UUID agentId,
                                   List<EmailReplyRequest.PendingAttachment> attachments,
                                   UUID customerId) {

        // 0. Allow-lista s3Key PRZED jakąkolwiek interakcją z DB/S3/SMTP (BE-143) — cudzy klucz
        //    albo próba path traversal odrzuca CAŁE żądanie, nie tylko wadliwy załącznik.
        List<EmailReplyRequest.PendingAttachment> safeAttachments =
                attachments != null ? attachments : List.of();
        validateAttachmentKeys(tenantId, safeAttachments);

        // 1. Pobierz konfigurację SMTP tenanta
        Tenant tenant = tenantService.findTenantEntity(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant nie istnieje: " + tenantId));

        EmailAccountConfig config = EmailAccountConfig.fromTenantConfig(tenant.getConfig());
        if (config == null) {
            throw new EmailSendException("Tenant " + tenantId + " nie ma skonfigurowanego konta SMTP");
        }

        String password;
        try {
            password = encryptionService.decrypt(config.getPassword());
        } catch (EmailEncryptionService.EmailEncryptionException e) {
            throw new EmailSendException("Nie można odszyfrować hasła SMTP", e);
        }

        // 2. Generuj nowy Message-ID (bez In-Reply-To i References – nowy wątek)
        String newMessageId = "<" + UUID.randomUUID() + "@" + extractDomain(config.getUsername()) + ">";

        // 3. Wyślij przez SMTP
        log.info("[EmailSend] Wysyłam nową wiadomość: tenant={}, agent={}, customer={}", tenantId, agentId, customerId);

        try {
            if (plainText == null) {
                sendSmtp(config, password, config.getUsername(), toAddress,
                        subject, bodyHtml, newMessageId, null, null, safeAttachments);
            } else {
                sendSmtp(config, password, config.getUsername(), toAddress,
                        subject, bodyHtml, newMessageId, null, null, safeAttachments, plainText);
            }
        } catch (MessagingException e) {
            log.error("[EmailSend] Błąd SMTP: tenant={}, customer={}, error={}",
                    tenantId, customerId, e.getMessage(), e);
            throw new EmailSendException("Wysyłka SMTP nie powiodła się: " + e.getMessage(), e);
        }

        // Od tego miejsca wiadomosc JUZ wyszla: kazdy blad to EmailPostSendFailureException, wiec zadanie z
        // Idempotency-Key nie zwolni klucza (BE-391, bez wzgledu na typ wyjatku).
        EmailMessage saved;
        try {
            // 4. Zapisz jako OUTBOUND w DB (contactId = null; kontakt powstaje w EmailContactCreator po evencie
            //    email.sent). BE-134: messageAt = sentAt (jeden Instant).
            String attachmentsJson = buildAttachmentsJson(safeAttachments);
            Instant sentAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
            EmailMessage outbound = EmailMessage.builder()
                    .tenantId(tenantId)
                    .contactId(null)
                    .direction(EmailMessage.Direction.OUTBOUND.name())
                    .fromAddress(config.getUsername())
                    .toAddress(toAddress)
                    .subject(subject)
                    .bodyHtml(bodyHtml)
                    .messageIdHeader(newMessageId)
                    .sentAt(sentAt)
                    .messageAt(sentAt)
                    .deliveryStatus(EmailMessage.DeliveryStatus.SENT.name())
                    .attachments(attachmentsJson)
                    .build();

            saved = saveNewOutbound(outbound);

            // 5. Publikuj event email.sent (z customerId, gdy wysyłka z karty klienta — BE-370)
            if (customerId == null) {
                emailEventPublisher.publishSent(saved, agentId);
            } else {
                emailEventPublisher.publishSent(saved, agentId, customerId);
            }
        } catch (RuntimeException e) {
            log.error("[EmailSend] Blad po wyslaniu SMTP (wiadomosc wyszla): tenant={}, agent={}, error={}",
                    tenantId, agentId, e.getMessage(), e);
            throw new EmailPostSendFailureException("Wiadomość wysłana, ale nie udało się jej zapisać: " + e.getMessage(), e);
        }

        log.info("[EmailSend] Nowa wiadomość wysłana i zapisana: id={}, agent={}, customer={}",
                saved.getId(), agentId, customerId);

        return saved;
    }

    // =========================================================================
    // SMTP
    // =========================================================================

    /**
     * Wysyła wiadomość przez Jakarta Mail SMTP.
     *
     * <p>Jeśli lista {@code attachments} jest niepusta, wiadomość jest strukturyzowana
     * jako {@code multipart/mixed}: alternatywa text/html jako pierwsza część,
     * następnie każdy załącznik pobierany z S3 jako kolejna część.
     * Jeśli brak załączników, stosowana jest prostsza struktura {@code multipart/alternative}.
     *
     * @param config      konfiguracja SMTP
     * @param password    hasło (odszyfrowane, NIE logujemy)
     * @param from        adres nadawcy
     * @param to          adres odbiorcy
     * @param subject     temat
     * @param bodyHtml    treść HTML
     * @param messageId   nagłówek Message-ID (nowy UUID)
     * @param inReplyTo   nagłówek In-Reply-To (z oryginalnej wiadomości)
     * @param references  nagłówek References (łańcuch wątku)
     * @param attachments lista załączników do dołączenia (pobierane z S3)
     */
    void sendSmtp(EmailAccountConfig config, String password,
                  String from, String to, String subject, String bodyHtml,
                  String messageId, String inReplyTo, String references,
                  List<EmailReplyRequest.PendingAttachment> attachments)
            throws MessagingException {
        sendSmtp(config, password, from, to, subject, bodyHtml, messageId, inReplyTo, references, attachments, null);
    }

    /**
     * Jak wyzej, z jawna tresci {@code text/plain} (BE-370, {@code bodyText}): zachowuje nowe linie, zamiast
     * wyprowadzac czesc tekstowa z HTML. {@code null} = czesc tekstowa z {@link #stripHtml} jak dotad.
     */
    void sendSmtp(EmailAccountConfig config, String password,
                  String from, String to, String subject, String bodyHtml,
                  String messageId, String inReplyTo, String references,
                  List<EmailReplyRequest.PendingAttachment> attachments, String plainText)
            throws MessagingException {

        Properties props = buildSmtpProperties(config);
        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(config.getUsername(), password);
            }
        });

        // Phase 1 (prepare): addresses, content, saveChanges, getTransport. Nothing has been offered to any server,
        // so every failure here is "certainly not sent" (BE-401), like a connect() failure below.
        MimeMessage message;
        Transport transport;
        try {
            message = new MimeMessage(session);
            message.setFrom(new InternetAddress(from));
            message.addRecipient(Message.RecipientType.TO, new InternetAddress(to));
            message.setSubject(subject, "UTF-8");

            // Ustaw nagłówki wątkowania RFC 2822
            message.setHeader("Message-ID", messageId);
            if (inReplyTo != null && !inReplyTo.isBlank()) {
                message.setHeader("In-Reply-To", inReplyTo);
            }
            if (references != null && !references.isBlank()) {
                message.setHeader("References", references);
            }

            if (attachments == null || attachments.isEmpty()) {
                // Brak załączników: multipart/alternative (text + html)
                MimeMultipart alternative = buildAlternativePart(bodyHtml, plainText);
                message.setContent(alternative);
            } else {
                // Z załącznikami: multipart/mixed { multipart/alternative, attachment... }
                MimeMultipart mixed = new MimeMultipart("mixed");

                // Part 1: treść (alternative)
                MimeBodyPart alternativePart = new MimeBodyPart();
                alternativePart.setContent(buildAlternativePart(bodyHtml, plainText));
                mixed.addBodyPart(alternativePart);

                // Part 2..N: załączniki
                for (EmailReplyRequest.PendingAttachment attachment : attachments) {
                    MimeBodyPart attachmentPart = buildAttachmentPart(attachment);
                    if (attachmentPart != null) {
                        mixed.addBodyPart(attachmentPart);
                    }
                }

                message.setContent(mixed);
            }

            message.saveChanges();
            transport = session.getTransport("smtp");
        } catch (MessagingException e) {
            throw new EmailNotSentException(e);
        }

        // Phase 2: connect() covers TCP connect, greeting, EHLO, STARTTLS and AUTH - the server has not been offered
        // the message yet, so ANY failure here (including a read timeout) is "certainly not sent" (BE-401).
        try {
            try {
                transport.connect();
            } catch (MessagingException e) {
                throw new EmailNotSentException(e);
            }
            // Phase 3: MAIL/RCPT/DATA. From the first command on, a timeout (or any I/O failure) means the server
            // may have accepted the message: the plain MessagingException propagates and is classified as unknown.
            transport.sendMessage(message, message.getAllRecipients());
        } finally {
            try {
                transport.close();
            } catch (MessagingException e) {
                log.debug("[EmailSend] Zamknięcie transportu SMTP nie powiodło się: {}", e.getMessage());
            }
        }
    }

    /**
     * Marker of a send failure BEFORE the message was handed to the server (prepare or connect/handshake/auth phase); see
     * {@link EmailSendFailures#certainlyNotSent}. Deliberately a distinct type: the exception type of the cause
     * (timeout, connect exception) alone says nothing about the phase.
     */
    static final class EmailNotSentException extends MessagingException {
        EmailNotSentException(MessagingException cause) {
            super(cause.getMessage(), cause);
        }
    }



    /**
     * Buduje część {@code multipart/alternative} z plain text i HTML.
     */
    private MimeMultipart buildAlternativePart(String bodyHtml, String plainText) throws MessagingException {
        MimeMultipart alternative = new MimeMultipart("alternative");

        MimeBodyPart textPart = new MimeBodyPart();
        textPart.setText(plainText != null ? plainText : stripHtml(bodyHtml), "UTF-8");
        alternative.addBodyPart(textPart);

        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent(bodyHtml, "text/html; charset=UTF-8");
        alternative.addBodyPart(htmlPart);

        return alternative;
    }

    /**
     * Pobiera bajty załącznika z S3 i buduje {@link MimeBodyPart}.
     * Błędy logowane per-załącznik – nie przerywają wysyłki pozostałych.
     *
     * <p>Od BE-143 {@code attachment.s3Key()} zawsze przeszedł już {@link #validateAttachmentKeys}
     * (wywołane na początku {@link #sendReply}/{@link #sendNew}, przed {@link #sendSmtp}) — ta
     * metoda dostaje wyłącznie klucze własnego tenanta. Try/catch tutaj pozostaje dla realnych
     * błędów S3 (np. obiekt usunięty między uploadem a wysyłką) — nie dla walidacji allow-listy.
     */
    private MimeBodyPart buildAttachmentPart(EmailReplyRequest.PendingAttachment attachment) {
        try {
            byte[] data = attachmentStorageService.download(attachment.s3Key());
            String contentType = attachment.contentType() != null
                    ? attachment.contentType()
                    : "application/octet-stream";

            MimeBodyPart part = new MimeBodyPart();
            part.setDataHandler(new DataHandler(new ByteArrayDataSource(data, contentType)));
            part.setFileName(MimeUtility.encodeText(attachment.filename(), "UTF-8", "B"));
            part.setDisposition(MimePart.ATTACHMENT);

            log.debug("[EmailSend] Dołączono załącznik: filename={}, size={}B",
                    attachment.filename(), data.length);
            return part;
        } catch (Exception e) {
            log.error("[EmailSend] Błąd dołączania załącznika s3Key={}: {}",
                    attachment.s3Key(), e.getMessage(), e);
            return null;
        }
    }

    private Properties buildSmtpProperties(EmailAccountConfig config) {
        Properties props = new Properties();
        if (config.isSmtpSsl()) {
            // SMTPS (SSL/TLS na porcie 465)
            props.put("mail.smtp.host", config.getSmtpHost());
            props.put("mail.smtp.port", String.valueOf(config.getSmtpPort()));
            props.put("mail.smtp.ssl.enable", "true");
            props.put("mail.smtp.ssl.trust", "*");
            props.put("mail.smtp.auth", "true");
        } else {
            // STARTTLS (na porcie 587)
            props.put("mail.smtp.host", config.getSmtpHost());
            props.put("mail.smtp.port", String.valueOf(config.getSmtpPort()));
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.ssl.trust", "*");
            props.put("mail.smtp.auth", "true");
        }
        smtpTimeouts.applyTo(props);
        return props;
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    /**
     * Allow-lista {@code s3Key} każdego załącznika PRZED wysyłką (BE-143): odrzuca CAŁE żądanie,
     * gdy choćby jeden klucz nie należy do {@code tenantId} wg {@link EmailAttachmentKeys#isOwnedByTenant}
     * — inny tenant, obiekt spoza schematu {@code email-attachments/{tenantId}/} (nagranie, EML),
     * albo próba wyjścia z prefiksu przez segment {@code .}/{@code ..}.
     *
     * <p>Świadoma zmiana zachowania względem poprzedniego stanu (przed BE-143): wcześniej błąd
     * pojedynczego załącznika był logowany i pomijany w {@link #buildAttachmentPart}, a wiadomość
     * wychodziła bez niego. Teraz całe żądanie jest odrzucane PRZED SMTP i zapisem wiadomości —
     * po tej walidacji {@link #buildAttachmentPart} zawsze dostaje wyłącznie własne klucze
     * tenanta, więc nie musi już sam odrzucać cudzych.
     *
     * @throws EmailAttachmentAccessDeniedException gdy którykolwiek klucz nie przejdzie allow-listy
     */
    private void validateAttachmentKeys(UUID tenantId, List<EmailReplyRequest.PendingAttachment> attachments) {
        for (EmailReplyRequest.PendingAttachment attachment : attachments) {
            String s3Key = attachment != null ? attachment.s3Key() : null;
            if (!EmailAttachmentKeys.isOwnedByTenant(tenantId, s3Key)) {
                log.warn("[EmailSend] Odrzucono żądanie wysyłki: załącznik wskazuje na s3Key spoza "
                                + "allow-listy tenanta: tenant={}, s3Key={}",
                        tenantId, EmailAttachmentKeys.forLog(s3Key));
                throw new EmailAttachmentAccessDeniedException(
                        "Załącznik wskazuje na obiekt S3 spoza dozwolonego zakresu tenanta");
            }
        }
    }

    /**
     * Serializuje listę załączników do JSON dla kolumny JSONB {@code attachments}.
     * Format: [{"filename": "...", "content_type": "...", "size_bytes": N, "s3_key": "..."}]
     */
    private String buildAttachmentsJson(List<EmailReplyRequest.PendingAttachment> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return "[]";
        }
        try {
            List<Map<String, Object>> list = new ArrayList<>();
            for (EmailReplyRequest.PendingAttachment a : attachments) {
                list.add(Map.of(
                        "filename", a.filename() != null ? a.filename() : "",
                        "content_type", a.contentType() != null ? a.contentType() : "application/octet-stream",
                        "size_bytes", a.sizeBytes(),
                        "s3_key", a.s3Key() != null ? a.s3Key() : ""
                ));
            }
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            log.warn("[EmailSend] Nie można serializować metadanych załączników: {}", e.getMessage());
            return "[]";
        }
    }

    /**
     * Zapis nowej wiadomości OUTBOUND. Nagłówek Message-ID jest generowany losowo, więc {@code empty}
     * z {@link EmailMessageRepository#save} oznacza błąd programisty/kolizję UUID, nie zwykły duplikat —
     * stąd wyjątek, a nie ciche pominięcie wysłanej wiadomości (wysyłka SMTP już się odbyła).
     */
    private EmailMessage saveNewOutbound(EmailMessage message) {
        return emailMessageRepository.save(message).orElseThrow(() -> new IllegalStateException(
                "Wysłana wiadomość OUTBOUND nie została zapisana (duplikat Message-ID): "
                        + message.getMessageIdHeader()));
    }

    private String buildReplySubject(String originalSubject) {
        if (originalSubject == null || originalSubject.isBlank()) {
            return "Re: (brak tematu)";
        }
        if (originalSubject.toLowerCase().startsWith("re:")) {
            return originalSubject;
        }
        return "Re: " + originalSubject;
    }

    private String buildReferences(EmailMessage original) {
        if (original.getMessageIdHeader() == null) {
            return null;
        }
        return original.getMessageIdHeader();
    }

    private String extractDomain(String email) {
        if (email == null || !email.contains("@")) {
            return "contactcenter.local";
        }
        return email.substring(email.indexOf('@') + 1);
    }

    /**
     * Uproszczone stripowanie tagów HTML do plain text.
     * Używane do generowania alternatywy tekstowej wiadomości HTML.
     */
    private String stripHtml(String html) {
        if (html == null) {
            return "";
        }
        return html.replaceAll("<[^>]+>", "").replaceAll("&nbsp;", " ").trim();
    }
}
