package com.contactcenter.domain.email;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.routing.RoutingService;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.security.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Konsumer eventów email z kolejki RabbitMQ {@code cc.queue.email-events}.
 *
 * <p>Nasłuchuje eventu {@code email.queued} (publikowanego przez {@link EmailRoutingService})
 * i tworzy kontakt kanału EMAIL w bazie danych, a następnie publikuje event
 * {@code contact.queued} do {@link RoutingService}.
 *
 * <p>Pozostałe typy eventów ({@code email.received}, {@code email.sent}, {@code email.assigned})
 * są logowane i ignorowane – nie wymagają tworzenia kontaktu.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class EmailContactCreator {

    private final ContactService contactService;
    private final CustomerService customerService;
    private final EmailMessageRepository emailMessageRepository;
    private final RabbitTemplate rabbitTemplate;
    private final EmailEmlService emailEmlService;
    private final EmailAttachmentStorageService attachmentStorageService;

    // =========================================================================
    // RabbitMQ Listener
    // =========================================================================

    /**
     * Obsługuje eventy z kolejki {@code cc.queue.email-events}.
     *
     * <p>Dla eventu {@code email.queued}:
     * <ol>
     *   <li>Tworzy {@link Contact} z kanałem EMAIL i statusem QUEUED</li>
     *   <li>Aktualizuje {@link EmailMessage#getContactId()} powiązując wiadomość z kontaktem</li>
     *   <li>Publikuje {@link ContactQueuedMessage} do {@code cc.queue.contact-routing},
     *       gdzie {@link RoutingService} przydzieli agenta</li>
     * </ol>
     *
     * @param event event email z RabbitMQ (Jackson deserializacja)
     */
    @Transactional
    @RabbitListener(queues = RabbitMQConfig.QUEUE_EMAIL_EVENTS)
    public void onEmailEvent(EmailEventPublisher.EmailEvent event) {
        if (event.eventType() == EmailEventPublisher.EventType.SENT) {
            handleEmailSent(event);
            return;
        }
        if (event.eventType() != EmailEventPublisher.EventType.QUEUED) {
            log.debug("[EmailContact] Ignoruję event: type={}, messageId={}",
                    event.eventType(), event.messageId());
            return;
        }

        if (event.queueId() == null) {
            log.warn("[EmailContact] Event email.queued bez queueId – wiadomość nie zostanie zroutowana: " +
                    "messageId={}, tenant={}", event.messageId(), event.tenantId());
            return;
        }

        UUID tenantId  = event.tenantId();
        UUID messageId = event.messageId();
        UUID queueId   = event.queueId();

        log.info("[EmailContact] Tworzę kontakt EMAIL: messageId={}, queueId={}, tenant={}",
                messageId, queueId, tenantId);

        // Ustaw TenantContext – wymagane przez TenantAwareRepository.assertSameTenant()
        TenantContext.Snapshot snapshot = new TenantContext.Snapshot(tenantId, null, null, "SYSTEM");
        TenantContext.restore(snapshot);

        try {
            UUID contactId = createContact(tenantId, queueId, event);
            linkMessageToContact(messageId, event.messageAt(), contactId, tenantId);
            generateAndStoreEml(messageId, event.messageAt(), contactId, tenantId);
            publishContactQueued(contactId, queueId, tenantId);

            log.info("[EmailContact] Kontakt EMAIL gotowy do routingu: contactId={}, queueId={}, messageId={}",
                    contactId, queueId, messageId);

        } finally {
            TenantContext.clear();
        }
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    /**
     * Tworzy encję {@link Contact} z kanałem EMAIL i zapisuje ją w bazie.
     *
     * @param tenantId UUID tenanta
     * @param queueId  UUID kolejki docelowej
     * @param event    event email (źródło danych do channelMetadata)
     * @return UUID nowo utworzonego kontaktu
     */
    private UUID createContact(UUID tenantId, UUID queueId, EmailEventPublisher.EmailEvent event) {
        UUID contactId = UUID.randomUUID();
        Instant now = Instant.now();

        // Szukaj klienta po adresie email nadawcy
        UUID customerId = null;
        String rawFrom = event.fromAddress();
        if (rawFrom != null) {
            String emailAddr = extractEmailAddress(rawFrom);
            if (emailAddr != null) {
                customerId = customerService.findByEmail(emailAddr, tenantId)
                        .map(Customer::getCustomerId)
                        .orElse(null);
                if (customerId != null) {
                    log.info("[EmailContact] Znaleziono klienta: customerId={}, emailAddr={}", customerId, emailAddr);
                }
            }
        }

        Map<String, Object> channelMetadata = new HashMap<>();
        channelMetadata.put("emailMessageId", event.messageId() != null ? event.messageId().toString() : null);
        channelMetadata.put("subject",        event.subject());
        channelMetadata.put("fromAddress",    event.fromAddress());

        Contact contact = Contact.builder()
                .contactId(contactId)
                .tenantId(tenantId)
                .customerId(customerId)
                .queueId(queueId)
                .channel("EMAIL")
                .direction("INBOUND")
                .status("QUEUED")
                .remoteAddress(event.fromAddress())
                .queuedAt(now)
                .startedAt(now)
                .channelMetadata(channelMetadata)
                .updatedAt(now)
                .build();

        contactService.insertContact(contact);
        return contactId;
    }

    /**
     * Lookup wiadomości na podstawie klucza z eventu RabbitMQ (BE-134).
     *
     * <p>Event niesie {@code messageAt} → pełny klucz {@code (message_id, message_at)} i partition
     * pruning do jednej partycji. Event w formacie sprzed BE-134 (kolejka może jeszcze zawierać takie
     * zdarzenia po wdrożeniu) nie ma {@code messageAt} → fallback na lookup po samym {@code message_id}
     * (skan indeksów PK wszystkich partycji — wolniejszy, ale poprawny; {@code FAIL_ON_UNKNOWN_PROPERTIES}
     * nie dotyczy, bo brakujące pole jest tolerowane przez rekord).
     *
     * @param messageId UUID wiadomości z eventu (może być null — wtedy {@code empty})
     * @param messageAt klucz partycjonowania z eventu; {@code null} dla zdarzeń starego formatu
     * @return wiadomość lub empty
     */
    private Optional<EmailMessage> findMessage(UUID messageId, Instant messageAt) {
        if (messageId == null) {
            return Optional.empty();
        }
        if (messageAt != null) {
            return emailMessageRepository.findById(messageId, messageAt);
        }
        log.debug("[EmailContact] Zdarzenie bez messageAt (format sprzed BE-134) — lookup po samym messageId: {}",
                messageId);
        return emailMessageRepository.findById(messageId);
    }

    /**
     * Ustawia {@code contact_id} na wiadomości email, łącząc ją z kontaktem.
     *
     * @param messageId UUID wiadomości email
     * @param messageAt klucz partycjonowania z eventu (może być null — format sprzed BE-134)
     * @param contactId UUID powiązanego kontaktu
     * @param tenantId  UUID tenanta
     */
    private void linkMessageToContact(UUID messageId, Instant messageAt, UUID contactId, UUID tenantId) {
        Optional<EmailMessage> messageOpt = findMessage(messageId, messageAt);
        if (messageOpt.isEmpty()) {
            log.warn("[EmailContact] Nie znaleziono wiadomości email: messageId={}", messageId);
            return;
        }
        EmailMessage message = messageOpt.get();
        message.setContactId(contactId);
        emailMessageRepository.update(message);
        log.debug("[EmailContact] Powiązano wiadomość {} z kontaktem {}", messageId, contactId);
    }

    /**
     * Generuje plik EML z wiadomości email i zapisuje klucz S3 w kolumnie {@code recording_url} kontaktu
     * oraz w {@code email_message.eml_s3_key} tej wiadomości (V145).
     *
     * <p>Operacja jest "best-effort" – błąd generowania EML nie blokuje routingu kontaktu.
     * Wyjątki są tylko logowane.
     *
     * @param messageId UUID wiadomości email
     * @param messageAt klucz partycjonowania z eventu (może być null — format sprzed BE-134)
     * @param contactId UUID powiązanego kontaktu
     * @param tenantId  UUID tenanta
     */
    private void generateAndStoreEml(UUID messageId, Instant messageAt, UUID contactId, UUID tenantId) {
        try {
            Optional<EmailMessage> msgOpt = findMessage(messageId, messageAt);
            if (msgOpt.isEmpty()) {
                log.warn("[EmailContact] Nie znaleziono wiadomości do generowania EML: messageId={}", messageId);
                return;
            }
            EmailMessage message = msgOpt.get();
            // BE-314: an anonymised contact gets no EML back (it is full e-mail content); checked before generating.
            if (contactService.isContactAnonymized(contactId, tenantId)) {
                log.warn("[EmailContact] Kontakt zanonimizowany – EML pominięty: contactId={}", contactId);
                return;
            }
            String s3Key = emailEmlService.generateAndUpload(message, contactId, tenantId);
            if (!contactService.updateRecordingUrl(contactId, tenantId, s3Key)) {
                // Anonymised while generating/uploading: nothing may point at the object, and it must not stay.
                log.warn("[EmailContact] Kontakt zanonimizowany w trakcie generowania EML – usuwam obiekt S3: "
                        + "contactId={}, s3Key={}", contactId, s3Key);
                emailEmlService.deleteOrphaned(contactId, s3Key);
                return;
            }
            // V145: ten sam klucz zapisujemy tez per wiadomosc (contact.recording_url bez zmian); the UPDATE is
            // conditional on the contact not being anonymised (BE-314)
            if (!emailMessageRepository.updateEmlS3Key(message.getId(), message.getMessageAt(), tenantId, s3Key)
                    && contactService.isContactAnonymized(contactId, tenantId)) {
                log.warn("[EmailContact] Kontakt zanonimizowany przed zapisem eml_s3_key – usuwam obiekt S3: "
                        + "contactId={}, s3Key={}", contactId, s3Key);
                emailEmlService.deleteOrphaned(contactId, s3Key);
                return;
            }
            log.info("[EmailContact] EML zapisany w S3: contactId={}, s3Key={}", contactId, s3Key);
        } catch (Exception e) {
            // EML jest best-effort – nie blokuje routingu kontaktu
            log.error("[EmailContact] Błąd generowania EML: contactId={}, error={}", contactId, e.getMessage(), e);
        }
    }

    /**
     * Publikuje event {@code contact.queued} do kolejki routingu kontaktów.
     *
     * @param contactId UUID kontaktu
     * @param queueId   UUID kolejki docelowej
     * @param tenantId  UUID tenanta
     */
    private void publishContactQueued(UUID contactId, UUID queueId, UUID tenantId) {
        ContactQueuedMessage msg = new ContactQueuedMessage(contactId, queueId, tenantId);
        rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, "contact.queued", msg);
        log.debug("[EmailContact] Opublikowano contact.queued: contactId={}", contactId);
    }

    /**
     * Obsługuje event {@code email.sent} – zamyka kontakt EMAIL po wysłaniu odpowiedzi
     * lub tworzy nowy kontakt OUTBOUND dla emaila ad hoc (bez powiązania z kontaktem przychodzącym).
     *
     * <p>Dwa przypadki:
     * <ol>
     *   <li><b>Reply</b> ({@code contactId != null}): zamknięcie istniejącego kontaktu INBOUND
     *       (status → COMPLETED) + utworzenie kontaktu OUTBOUND dziedziczącego dane z INBOUND.</li>
     *   <li><b>Ad hoc</b> ({@code contactId == null}): tworzenie nowego kontaktu OUTBOUND
     *       bezpośrednio z danych eventu (toAddress, agentId, tenantId) bez kontaktu źródłowego.</li>
     * </ol>
     * TenantContext jest ustawiany ręcznie (wątek RabbitMQ nie ma aktywnego kontekstu HTTP).
     *
     * @param event event email.sent z RabbitMQ
     */
    private void handleEmailSent(EmailEventPublisher.EmailEvent event) {
        if (event.contactId() == null) {
            // Email ad hoc – brak kontaktu przychodzącego; utwórz kontakt OUTBOUND z danych eventu
            log.info("[EmailContact] email.sent ad hoc (brak contactId) – tworzę kontakt OUTBOUND: messageId={}, tenant={}",
                    event.messageId(), event.tenantId());

            UUID tenantId = event.tenantId();
            TenantContext.Snapshot snapshot = new TenantContext.Snapshot(tenantId, null, null, "SYSTEM");
            TenantContext.restore(snapshot);

            try {
                createAdHocOutboundContact(tenantId, event);
            } finally {
                TenantContext.clear();
            }
            return;
        }

        UUID tenantId  = event.tenantId();
        UUID contactId = event.contactId();

        TenantContext.Snapshot snapshot = new TenantContext.Snapshot(tenantId, null, null, "SYSTEM");
        TenantContext.restore(snapshot);

        try {
            contactService.findContactEntity(contactId, tenantId).ifPresent(contact -> {
                if (!"COMPLETED".equals(contact.getStatus()) && !"ABANDONED".equals(contact.getStatus())) {
                    // BE-159: targeted conditional write (not COMPLETED/ABANDONED yet) instead of a
                    // full-entity overwrite from a possibly stale snapshot
                    if (contactService.completeContactIfOpen(contact, Instant.now())) {
                        log.info("[EmailContact] Kontakt EMAIL zakończony po wysłaniu odpowiedzi: contactId={}", contactId);
                    } else {
                        log.info("[EmailContact] Kontakt EMAIL już zakończony w międzyczasie – pomijam: contactId={}", contactId);
                    }
                }
            });

            // Utwórz kontakt OUTBOUND EMAIL
            createOutboundContact(tenantId, contactId, event);

        } finally {
            TenantContext.clear();
        }
    }

    /**
     * Tworzy kontakt OUTBOUND EMAIL po wysłaniu odpowiedzi przez agenta.
     *
     * <p>Nowy kontakt dziedziczy {@code customerId} i {@code queueId} z kontaktu przychodzącego
     * i jest od razu oznaczony jako COMPLETED.
     *
     * @param tenantId        UUID tenanta
     * @param inboundContactId UUID kontaktu przychodzącego (powiązanego z oryginalną wiadomością)
     * @param event           event email.sent z RabbitMQ
     */
    private void createOutboundContact(UUID tenantId, UUID inboundContactId,
                                        EmailEventPublisher.EmailEvent event) {
        Optional<Contact> inboundOpt = contactService.findContactEntity(inboundContactId, tenantId);
        if (inboundOpt.isEmpty()) {
            log.warn("[EmailContact] Nie można utworzyć kontaktu OUTBOUND – brak kontaktu przychodzącego: {}",
                    inboundContactId);
            return;
        }
        Contact inbound = inboundOpt.get();

        // Guard przed duplikatami – sprawdź czy kontakt OUTBOUND dla tego inboundContactId
        // już istnieje. Zabezpiecza przed wielokrotnym wywołaniem email.sent dla tej samej
        // wiadomości (np. retry kolejki RabbitMQ lub wielokrotny klik w UI).
        List<Contact> existingOutbound = contactService.findByChannelMetadataValue(
                "inboundContactId", inboundContactId.toString(), tenantId);
        if (!existingOutbound.isEmpty()) {
            log.warn("[EmailContact] Kontakt OUTBOUND dla inboundContactId={} już istnieje ({}), " +
                     "pomijam tworzenie duplikatu.",
                    inboundContactId, existingOutbound.get(0).getContactId());
            return;
        }

        UUID customerId = inbound.getCustomerId();

        // Pobierz adres odbiorcy z wiadomości OUTBOUND
        String recipientAddress = null;
        if (event.messageId() != null) {
            Optional<EmailMessage> outboundMsgOpt = findMessage(event.messageId(), event.messageAt());
            recipientAddress = outboundMsgOpt
                    .map(EmailMessage::getToAddress)
                    .orElse(null);
        }

        Instant now = Instant.now();
        UUID outboundContactId = UUID.randomUUID();

        Map<String, Object> channelMetadata = new HashMap<>();
        channelMetadata.put("emailMessageId",   event.messageId() != null ? event.messageId().toString() : null);
        channelMetadata.put("subject",          event.subject());
        channelMetadata.put("fromAddress",      event.fromAddress());
        channelMetadata.put("inboundContactId", inboundContactId.toString());

        Contact outbound = Contact.builder()
                .contactId(outboundContactId)
                .tenantId(tenantId)
                .customerId(customerId)
                .queueId(inbound.getQueueId())
                .channel("EMAIL")
                .direction("OUTBOUND")
                .status("COMPLETED")
                .agentId(event.agentId())
                .remoteAddress(recipientAddress)
                .queuedAt(now)
                .startedAt(now)
                .endedAt(now)
                .channelMetadata(channelMetadata)
                .updatedAt(now)
                .build();

        contactService.insertContact(outbound);

        log.info("[EmailContact] Kontakt EMAIL OUTBOUND utworzony: contactId={}, inboundContactId={}, customer={}",
                outboundContactId, inboundContactId, customerId);

        // Generuj EML dla wiadomości OUTBOUND i zapisz klucz S3 w recording_url
        if (event.messageId() != null) {
            generateAndStoreEml(event.messageId(), event.messageAt(), outboundContactId, tenantId);
        }
    }

    /**
     * Tworzy kontakt OUTBOUND EMAIL dla wiadomości ad hoc – wysłanej bez powiązania z kontaktem
     * przychodzącym (brak {@code contactId} w evencie).
     *
     * <p>Kontakt jest natychmiast oznaczony jako COMPLETED. {@code queueId} i {@code customerId}
     * są opcjonalne – jeśli nie można ich ustalić, kontakt powstaje bez nich.
     *
     * <p>Guard przed duplikatami sprawdza {@code emailMessageId} w {@code channelMetadata}
     * istniejących kontaktów OUTBOUND, zabezpieczając przed retry kolejki RabbitMQ.
     *
     * @param tenantId UUID tenanta
     * @param event    event email.sent z RabbitMQ
     */
    private void createAdHocOutboundContact(UUID tenantId, EmailEventPublisher.EmailEvent event) {
        if (event.messageId() == null) {
            log.warn("[EmailContact] Ad hoc OUTBOUND – brak messageId w evencie, pomijam tworzenie kontaktu: tenant={}",
                    tenantId);
            return;
        }

        // Guard przed duplikatami – zabezpieczenie przed retry RabbitMQ
        List<Contact> existing = contactService.findByChannelMetadataValue(
                "emailMessageId", event.messageId().toString(), tenantId);
        if (!existing.isEmpty()) {
            log.warn("[EmailContact] Kontakt OUTBOUND ad hoc dla messageId={} już istnieje ({}), pomijam duplikat.",
                    event.messageId(), existing.get(0).getContactId());
            return;
        }

        // Pobierz adres odbiorcy z zapisanej wiadomości OUTBOUND
        String toAddress = null;
        UUID customerId = null;
        Optional<EmailMessage> outboundMsgOpt = findMessage(event.messageId(), event.messageAt());
        if (outboundMsgOpt.isPresent()) {
            EmailMessage outboundMsg = outboundMsgOpt.get();
            toAddress = outboundMsg.getToAddress();

            // BE-370: wysyłka z karty klienta niesie customerId w evencie — bierzemy go (po weryfikacji w tenancie;
            // anonimizacja w międzyczasie => brak powiązania), zamiast zgadywać po adresie.
            String explicitCustomerId = event.metadata() != null
                    ? event.metadata().get(EmailEventPublisher.METADATA_CUSTOMER_ID) : null;
            // UWAGA (BE-392): sygnal "klient nie znaleziony" (findById puste) opiera sie na tym, ze customer.is_deleted
            // ustawia WYLACZNIE anonimizacja RODO (anonymize_customer; w CustomerServiceImpl nie ma innego soft delete).
            // Gdy kiedys powstanie zwykle soft delete klienta, ta galaz nieodwracalnie zanonimizowalaby wiadomosc:
            // wtedy trzeba sprawdzac jawny znacznik anonimizacji, nie is_deleted.
            // Protokol blokad (DB-130, domyka okno BE-392): ten odczyt jest jednoczesnie blokada FOR SHARE na wierszu
            // klienta, w TEJ SAMEJ transakcji (listener @Transactional) co insertContact i powiazanie wiadomosci
            // (email_message.contact_id), PRZED obiema. anonymize_customer (V170) zaczyna od FOR NO KEY UPDATE na tym
            // wierszu, zanim zbierze kontakty/wiadomosci. Dwie kolejnosci: (a) konsument pierwszy - anonimizacja czeka na
            // jego COMMIT i potem widzi nowy kontakt i wiadomosc; (b) anonimizacja pierwsza - konsument czeka na jej
            // COMMIT, a SELECT ... FOR SHARE (READ COMMITTED) przelicza wiersz, widzi is_deleted = true i idzie sciezka
            // BE-392 ponizej. Kolejnosc blokad: customer -> contact -> email_message.
            if (explicitCustomerId != null) {
                try {
                    UUID explicit = UUID.fromString(explicitCustomerId);
                    customerId = customerService.lockActiveForShare(explicit, tenantId) ? explicit : null;
                    if (customerId == null) {
                        // RODO: klient zanonimizowany (lub usuniety) miedzy wysylka a tym zdarzeniem. anonymize_customer
                        // juz przeszla, wiec kontakt z jawnym adresem nie bylby juz przez nia objety. Nie tworzymy go,
                        // a wiadomosc (adres, temat, tresc, zalaczniki w S3), ktorej anonymize_customer nie znalazla,
                        // bo nie miala jeszcze kontaktu, anonimizujemy tutaj, w tym samym przetwarzaniu zdarzenia (BE-392).
                        log.warn("[EmailContact] Ad hoc OUTBOUND pominiety - klient zanonimizowany/usuniety przed "
                                + "zdarzeniem: customerId={}, messageId={}, tenant={}",
                                explicit, event.messageId(), tenantId);
                        anonymizeMessageOfAnonymizedCustomer(tenantId, event);
                        return;
                    }
                } catch (IllegalArgumentException e) {
                    log.warn("[EmailContact] Ad hoc OUTBOUND – nieprawidłowy customerId w evencie, messageId={}",
                            event.messageId());
                }
            }

            // Spróbuj znaleźć klienta po adresie odbiorcy
            if (customerId == null && explicitCustomerId == null && toAddress != null) {
                String emailAddr = extractEmailAddress(toAddress);
                if (emailAddr != null) {
                    customerId = customerService.findByEmail(emailAddr, tenantId)
                            .map(Customer::getCustomerId)
                            .orElse(null);
                    if (customerId != null) {
                        log.info("[EmailContact] Ad hoc OUTBOUND – znaleziono klienta: customerId={}, email={}",
                                customerId, emailAddr);
                    }
                }
            }
        }

        Instant now = Instant.now();
        UUID outboundContactId = UUID.randomUUID();

        Map<String, Object> channelMetadata = new HashMap<>();
        channelMetadata.put("emailMessageId", event.messageId().toString());
        channelMetadata.put("subject",        event.subject());
        channelMetadata.put("fromAddress",    event.fromAddress());

        Contact outbound = Contact.builder()
                .contactId(outboundContactId)
                .tenantId(tenantId)
                .customerId(customerId)
                .queueId(null)          // ad hoc nie pochodzi z kolejki
                .channel("EMAIL")
                .direction("OUTBOUND")
                .status("COMPLETED")
                .agentId(event.agentId())
                .remoteAddress(toAddress)
                .queuedAt(now)
                .startedAt(now)
                .endedAt(now)
                .channelMetadata(channelMetadata)
                .updatedAt(now)
                .build();

        contactService.insertContact(outbound);

        log.info("[EmailContact] Kontakt EMAIL OUTBOUND ad hoc utworzony: contactId={}, to={}, agent={}, messageId={}",
                outboundContactId, toAddress, event.agentId(), event.messageId());

        // Powiąż wiadomość z nowym kontaktem
        linkMessageToContact(event.messageId(), event.messageAt(), outboundContactId, tenantId);

        // Generuj EML (best-effort)
        generateAndStoreEml(event.messageId(), event.messageAt(), outboundContactId, tenantId);
    }

    /**
     * BE-392: anonimizuje wiadomosc ad hoc, ktorej klient zostal zanonimizowany miedzy wyslaniem a zdarzeniem
     * {@code email.sent}. Taki sam wynik jak krok EMAIL_MESSAGE w {@code anonymize_customer} (V146); idempotentne
     * (powtorzone zdarzenie nic nie zmienia i nie usuwa niczego z S3 drugi raz); dotyka wylacznie wiadomosci z tego
     * zdarzenia (pelny klucz {@code (message_id, message_at)} + tenant, tylko bez kontaktu).
     *
     * <p>Kolejnosc jak w {@code GdprServiceImpl}: wiersz w bazie najpierw, obiekty S3 best-effort PO commit
     * transakcji listenera (blad S3 nie wywoluje ponowien zdarzenia; ewentualne pending-owe zalaczniki, ktorych
     * wiersz juz nie wskazuje, moglby zebrac {@code PendingAttachmentSweepJob}, domyslnie dry-run). Audyt: wpis {@code CUSTOMER_ANONYMIZED} napisala juz
     * {@code anonymize_customer}; tu tylko log bez PII.
     */
    private void anonymizeMessageOfAnonymizedCustomer(UUID tenantId, EmailEventPublisher.EmailEvent event) {
        if (event.messageId() == null) {
            return;
        }
        Instant messageAt = event.messageAt();
        if (messageAt == null) {
            // zdarzenie sprzed BE-134: klucz partycji z wiersza
            messageAt = emailMessageRepository.findById(event.messageId()).map(EmailMessage::getMessageAt).orElse(null);
            if (messageAt == null) {
                log.warn("[EmailContact] Nie znaleziono wiadomosci do anonimizacji: messageId={}", event.messageId());
                return;
            }
        }
        Optional<EmailMessageRepository.AnonymizedContent> removed =
                emailMessageRepository.anonymizeUnlinked(event.messageId(), messageAt, tenantId);
        if (removed.isEmpty()) {
            log.info("[EmailContact] Wiadomosc klienta zanonimizowanego juz zanonimizowana (lub brak): messageId={}",
                    event.messageId());
            return;
        }
        List<String> keys = new java.util.ArrayList<>(
                EmailAttachmentKeys.extractS3Keys(event.messageId(), removed.get().attachmentsJson()).stream()
                        .filter(k -> EmailAttachmentKeys.isOwnedByTenant(tenantId, k)).toList());
        String eml = removed.get().emlS3Key();
        if (eml != null && !eml.isBlank() && EmailAttachmentKeys.isRecordingKeyOwnedByTenant(tenantId, eml)) {
            keys.add(eml);
        }
        log.info("[EmailContact] Wiadomosc ad hoc klienta zanonimizowanego przed zdarzeniem zanonimizowana: "
                + "messageId={}, tenant={}, obiektyS3={}", event.messageId(), tenantId, keys.size());
        deleteS3AfterCommit(tenantId, event.messageId(), keys);
    }

    private void deleteS3AfterCommit(UUID tenantId, UUID messageId, List<String> keys) {
        if (keys.isEmpty()) {
            return;
        }
        Runnable delete = () -> {
            for (String key : keys) {
                try {
                    attachmentStorageService.delete(key);
                } catch (RuntimeException e) {
                    // wiersz jest juz zanonimizowany; obiekt zostaje do recznego sprzatniecia (jak w GdprServiceImpl)
                    log.error("[EmailContact] Nie udalo sie usunac obiektu S3 po anonimizacji wiadomosci: messageId={}, "
                            + "tenant={}, key={}", messageId, tenantId, EmailAttachmentKeys.forLog(key), e);
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    delete.run();
                }
            });
        } else {
            delete.run();
        }
    }

    /**
     * Parsuje adres email z formatu RFC 2822 {@code Display Name <email@domain>}.
     *
     * @param raw surowy string adresu (może być w formacie RFC 2822 lub czysty email)
     * @return adres email bez nawiasów trójkątnych lub surowy string po trim(); null gdy raw jest null
     */
    private String extractEmailAddress(String raw) {
        if (raw == null) return null;
        // Format "Display Name <email@domain>"
        int lt = raw.lastIndexOf('<');
        int gt = raw.lastIndexOf('>');
        if (lt >= 0 && gt > lt) {
            return raw.substring(lt + 1, gt).trim();
        }
        // Czysty adres email
        return raw.trim();
    }
}
