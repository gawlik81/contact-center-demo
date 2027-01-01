package com.contactcenter.domain.contact;

import com.contactcenter.security.PhoneMasking;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.charset.StandardCharsets;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.contact.dto.ActiveContactResponse;
import com.contactcenter.api.contact.dto.ContactPhase;
import com.contactcenter.api.contact.dto.ContactFilterParams;
import com.contactcenter.api.contact.dto.ContactRecordingUrlResponse;
import com.contactcenter.api.contact.dto.ContactResponse;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse;
import com.contactcenter.api.contact.dto.CreateContactRequest;
import com.contactcenter.api.contact.dto.DispositionRequest;
import com.contactcenter.api.contact.dto.EmailPreviewResponse;
import com.contactcenter.api.contact.dto.ContactEventResponse;
import com.contactcenter.api.contact.dto.UpdateContactRequest;
import com.contactcenter.api.telephony.dto.TransferCallRequest;
import com.contactcenter.domain.exception.ConflictException;
import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.exception.InvalidOperationException;
import com.contactcenter.domain.exception.ContactAccessDeniedException;
import com.contactcenter.domain.exception.TranscriptAccessDeniedException;
import com.contactcenter.domain.email.EmailAttachmentKeys;
import com.contactcenter.domain.email.EmailMessage;
import com.contactcenter.domain.recording.RecordingException;
import com.contactcenter.domain.recording.RecordingService;
import com.contactcenter.domain.user.AppUser;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.domain.campaign.CampaignService;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.email.EmailMessageService;
import com.contactcenter.domain.email.EmailThread;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.routing.ReleaseExclusionStore;
import com.contactcenter.domain.social.SocialDefaultQueueResolver;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.plugin.runtime.ExtensionPointPublisher;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TelephonyEventPublisher;
import com.contactcenter.domain.telephony.TransferRequest;
import com.contactcenter.domain.telephony.TransferTargetType;
import com.contactcenter.infrastructure.aspect.Audited;
import com.contactcenter.pluginsdk.model.ContactEvent;
import com.contactcenter.pluginsdk.model.DispositionEvent;
import com.contactcenter.security.TenantContext;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityNotFoundException;
import com.contactcenter.domain.exception.ContactAnonymizedException;
import com.contactcenter.domain.gdpr.GdprSkippedWrite;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Implementacja {@link ContactService}.
 *
 * <p>Bezpieczeństwo:
 * <ul>
 *   <li>Każdy odczyt i zapis filtruje po tenantId z {@link TenantContext}</li>
 *   <li>Cross-tenant guard przez {@code assertSameTenant()} w repozytorium</li>
 *   <li>AGENT może aktualizować tylko kontakty przypisane do siebie</li>
 * </ul>
 *
 * <p>Tabela {@code contact} jest partycjonowana – zapis przez natywny INSERT,
 * aktualizacja przez natywny UPDATE (trigger oblicza duration_seconds).
 */
@Slf4j
@Service
@RequiredArgsConstructor
class ContactServiceImpl implements ContactService {

    private static final int MAX_PAGE_SIZE = 100;
    /** BE-466: in-request attempts to record a handover that has already happened in the telephony. */
    private static final int BRIDGE_RECORD_ATTEMPTS = 3;
    private static final long BRIDGE_RETRY_BACKOFF_MS = 200;

    /** Between the transcripts of the bot sessions of one call in the text handed to the AI summary (BE-339). */
    static final String BOT_TRANSCRIPT_SEPARATOR = "\n---\n";
    private static final int RECORDING_URL_TTL_MINUTES = 15;

    /** Limit wiadomości zwracanych przez podgląd rozmowy e-mail (najnowsze; reszta => truncated). */
    private static final int EMAIL_PREVIEW_MAX_MESSAGES = 100;

    private final ContactRepository contactRepository;
    private final ContactAiSummaryRepository contactAiSummaryRepository;
    private final ContactTranscriptionRepository contactTranscriptionRepository;
    private final RecordingService recordingService;
    private final EmailMessageService emailMessageService;
    private final QueueService queueService;
    private final CustomerService customerService;
    private final CampaignService campaignService;
    private final CustomDispositionService customDispositionService;
    private final ContactEventService contactEventService;
    private final TelephonyAdapter telephonyAdapter;
    private final TelephonyEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final RabbitTemplate rabbitTemplate;
    private final ReleaseExclusionStore releaseExclusionStore;
    /** BE-374: counter of writes skipped for anonymised contacts. */
    private final ObjectProvider<MeterRegistry> meterRegistry;
    /** BE-466: lock and "recorded" note of the attended transfer bridge. */
    private final ConsultBridgeLock consultBridgeLock;
    /** BE-466: the bridge splits its DB work into separate transactions. */
    private final PlatformTransactionManager transactionManager;

    /**
     * Wymagany do rozwiązywania nazw agentów (resolveAgentName, transfer metadata).
     *
     * <p>Wstrzyknięty przez setter z {@code @Lazy} aby uniknąć circular dependency:
     * UserService → ContactService → UserService.
     */
    private UserService userService;

    @Autowired
    @Lazy
    public void setUserService(UserService userService) {
        this.userService = userService;
    }

    /**
     * BE-156: used to ask routing for another pass when an agent frees an async slot. Setter injection
     * (optional) keeps the constructor stable; {@code null} (unit tests) simply disables the trigger.
     */
    private org.springframework.context.ApplicationEventPublisher routingTriggerPublisher;

    @Autowired(required = false)
    public void setRoutingTriggerPublisher(org.springframework.context.ApplicationEventPublisher publisher) {
        this.routingTriggerPublisher = publisher;
    }

    /**
     * Wstrzyknięty przez setter z {@code @Lazy} aby uniknąć circular dependency:
     * ExtensionPointPublisherImpl → ContactService → ExtensionPointPublisher.
     */
    private ExtensionPointPublisher extensionPointPublisher;

    @Autowired
    @Lazy
    public void setExtensionPointPublisher(ExtensionPointPublisher extensionPointPublisher) {
        this.extensionPointPublisher = extensionPointPublisher;
    }

    /**
     * Resolves the default queue of a social contact that has none (BE-160, like BE-155).
     * {@code @Lazy} setter. The cycle is NOT proven away: ContactServiceImpl -> SocialDefaultQueueResolver ->
     * TenantServiceImpl, and TenantServiceImpl already sits on the known cycle
     * UserServiceImpl -> ContactServiceImpl -> TwilioTelephonyAdapter -> TenantServiceImpl -> UserServiceImpl
     * (broken there by @Lazy setters). Constructor injection could not be verified: the only full-context
     * test (ContactCenterApplicationIT) excludes DataSource/JPA, so it would not start the repositories.
     */
    private SocialDefaultQueueResolver socialDefaultQueueResolver;

    @Autowired
    @Lazy
    public void setSocialDefaultQueueResolver(SocialDefaultQueueResolver socialDefaultQueueResolver) {
        this.socialDefaultQueueResolver = socialDefaultQueueResolver;
    }

    /** BE-433: a transfer target must be able to take a phone call on their voice channel. Setter: optional in tests. */
    private com.contactcenter.domain.routing.AgentChannelEligibility channelEligibility;

    @Autowired
    @Lazy
    public void setChannelEligibility(com.contactcenter.domain.routing.AgentChannelEligibility channelEligibility) {
        this.channelEligibility = channelEligibility;
    }

    // Single source of truth shared with the SQL of ContactRepository#abandonIfOpen
    private static final Set<String> TERMINAL_CONTACT_STATUSES = ContactRepository.TERMINAL_CONTACT_STATUSES;

    // =========================================================================
    // Tworzenie kontaktu
    // =========================================================================

    /** Proxy of this bean: the creation below must go through the {@code @Audited} advice (self-invocation skips it). */
    private ContactService self;

    @Autowired
    @Lazy
    public void setSelf(ContactService self) {
        this.self = self;
    }

    @Transactional
    @Override
    public CallContact createContactForCall(CreateContactRequest request, UUID tenantId, boolean ivrEntry,
                                            String callSid) {
        if (callSid == null || callSid.isBlank()) {
            return new CallContact(self.createContact(request, tenantId, ivrEntry), true);
        }
        contactRepository.lockCallSid(callSid, tenantId);
        Optional<UUID> existing = contactRepository.findRecentContactIdByCallSid(callSid, tenantId);
        if (existing.isPresent()) {
            log.info("[ContactService] Powtorzone /voice dla tego samego CallSid, uzyto istniejacego kontaktu: "
                    + "contactId={}, callSid={}, tenant={}", existing.get(), callSid, tenantId);
            return new CallContact(getContactInternal(existing.get(), tenantId), false);
        }
        // Same transaction (REQUIRED), so the advisory lock is held until the insert is committed
        return new CallContact(self.createContact(request, tenantId, ivrEntry), true);
    }

    @Transactional
    @Audited(action = "CONTACT_CREATED", entityType = "CONTACT", entityIdResultAccessor = "contactId")
    @Override
    public ContactResponse createContact(CreateContactRequest request, UUID tenantId) {
        return createContact(request, tenantId, false);
    }

    @Transactional
    @Audited(action = "CONTACT_CREATED", entityType = "CONTACT", entityIdResultAccessor = "contactId")
    @Override
    public ContactResponse createContact(CreateContactRequest request, UUID tenantId, boolean ivrEntry) {
        Instant now = Instant.now();
        Instant startedAt = request.startedAt() != null ? request.startedAt() : now;

        Contact contact = Contact.builder()
                .contactId(UUID.randomUUID())
                .tenantId(tenantId)
                .customerId(request.customerId())
                .agentId(request.agentId())
                .queueId(request.queueId())
                .campaignId(request.campaignId())
                .channel(request.channel())
                .direction(request.direction())
                .status(ivrEntry ? "IVR" : "QUEUED")
                .remoteAddress(request.remoteAddress())
                .queuedAt(ivrEntry ? null : now)
                .startedAt(startedAt)
                .channelMetadata(request.channelMetadata() != null
                        ? new HashMap<>(request.channelMetadata()) : new HashMap<>())
                .callbackId(request.callbackId())
                .build();

        Contact saved = contactRepository.insert(contact);

        log.info("[ContactService] Kontakt utworzony: contactId={}, tenant={}, channel={}, direction={}, status={}",
                saved.getContactId(), tenantId, saved.getChannel(), saved.getDirection(), saved.getStatus());

        return ContactResponse.from(saved);
    }

    // =========================================================================
    // Odczyt kontaktu
    // =========================================================================

    @Transactional(readOnly = true)
    @Override
    public ContactResponse getContact(UUID contactId, UUID tenantId, UUID userId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        // AGENT may only view their own contacts.
        // Allow access when agentId is null – inbound Twilio calls have no agent assigned yet
        // at the time the contact record is created (webhook fires before the agent answers).
        if (isAgent && contact.getAgentId() != null && !userId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Agent może przeglądać tylko kontakty przypisane do siebie: " + contactId);
        }

        String agentName = resolveAgentName(contact.getAgentId(), tenantId);
        String dispositionLabel = resolveDispositionLabel(
                contact.getCampaignId(), contact.getQueueId(), contact.getDispositionCode(), tenantId);
        return ContactResponse.from(contact, agentName, dispositionLabel);
    }

    /**
     * Wewnętrzna metoda odczytu – używana po UPDATE w tej samej transakcji.
     * Nie stosuje dodatkowej kontroli AGENT – wywołujący jest odpowiedzialny
     * za wcześniejszą weryfikację uprawnień.
     */
    private ContactResponse getContactInternal(UUID contactId, UUID tenantId) {
        Contact contact = findContactOrThrow(contactId, tenantId);
        String agentName = resolveAgentName(contact.getAgentId(), tenantId);
        String dispositionLabel = resolveDispositionLabel(
                contact.getCampaignId(), contact.getQueueId(), contact.getDispositionCode(), tenantId);
        return ContactResponse.from(contact, agentName, dispositionLabel);
    }

    /**
     * Zwraca wyświetlaną nazwę agenta na podstawie jego UUID.
     *
     * <p>Format: {@code firstName + ' ' + lastName} gdy oba pola są niepuste;
     * w przeciwnym razie zwraca email agenta.
     * Zwraca {@code null} gdy agentId jest null lub użytkownik nie istnieje.
     *
     * @param agentId  UUID agenta (może być null)
     * @param tenantId UUID tenanta – wymagany do cross-tenant guard
     * @return nazwa agenta lub null
     */
    private String resolveAgentName(UUID agentId, UUID tenantId) {
        if (agentId == null) {
            return null;
        }
        return userService.findAgentByIdAndTenantId(agentId, tenantId)
                .map(this::formatAgentName)
                .orElse(null);
    }

    /**
     * Batch lookup nazw agentów dla listy kontaktów – unika problemu N+1 zapytań.
     *
     * <p>Pobiera jednym zapytaniem wszystkich unikalnych agentów z listy kontaktów.
     * Kontakty bez agenta (agentId = null) są pomijane – w mapie wynikowej ich klucz
     * nie istnieje, więc {@code map.get(null)} zwróci null.
     *
     * @param contacts lista kontaktów do zmapowania
     * @param tenantId UUID tenanta – wymagany do cross-tenant guard
     * @return mapa agentId → wyświetlana nazwa agenta
     */
    private Map<UUID, String> resolveAgentNamesForContacts(List<Contact> contacts, UUID tenantId) {
        List<UUID> agentIds = contacts.stream()
                .map(Contact::getAgentId)
                .filter(id -> id != null)
                .distinct()
                .toList();

        if (agentIds.isEmpty()) {
            // UWAGA: Collections.emptyMap() (a nie Map.of()) – wynikowa mapa jest odpytywana
            // przez agentNames.get(c.getAgentId()) w listContacts()/getCustomerHistory(), gdzie
            // c.getAgentId() jest typowo null (kontakty w kolejce/bez przypisania). Map.of()
            // zwraca niemutowalną mapę, której get() rzuca NPE dla klucza null
            // (java.util.ImmutableCollections.MapN#get wywołuje Objects.requireNonNull).
            // Collections.emptyMap() (backed by HashMap semantics) po prostu zwraca null.
            return Collections.emptyMap();
        }

        Map<UUID, String> result = new HashMap<>();
        userService.findAgentsByIdsAndTenantId(agentIds, tenantId)
                .forEach(user -> result.put(user.getId(), formatAgentName(user)));
        return result;
    }

    /**
     * Rozwiązuje czytelną etykietę dyspozycji dla pojedynczego kontaktu.
     *
     * <p>Kolejność rozwiązywania:
     * <ol>
     *   <li>Pobiera kampanię z bazy i przeszukuje jej listę {@code dispositionCodes}
     *       (JSONB: {@code [{"code": "SALE", "label": "Sprzedaż"}, ...]})</li>
     *   <li>Gdy kod nie znajduje się w dyspozycjach kampanii – fallback do
     *       {@link CustomDispositionService#findLabel}, który przeszukuje custom
     *       dyspozycje tenanta wg priorytetu kampania → kolejka → systemowe domyślne</li>
     * </ol>
     *
     * @param campaignId      UUID kampanii (może być null – kontakt bez kampanii)
     * @param queueId         UUID kolejki kontaktu (może być null)
     * @param dispositionCode surowy kod dyspozycji (może być null – brak dyspozycji)
     * @param tenantId        UUID tenanta – wymagany do izolacji danych
     * @return czytelna etykieta dyspozycji lub null gdy nie można jej wyznaczyć
     */
    private String resolveDispositionLabel(UUID campaignId, UUID queueId, String dispositionCode, UUID tenantId) {
        if (dispositionCode == null) {
            return null;
        }

        String label = campaignId != null
                ? campaignService.findCampaignEntity(campaignId, tenantId)
                        .map(campaign -> findLabelInDispositionCodes(campaign.getDispositionCodes(), dispositionCode))
                        .orElse(null)
                : null;

        if (label != null) {
            return label;
        }

        // Fallback: custom dyspozycja zdefiniowana przez tenanta (campaign -> queue -> system)
        return customDispositionService.findLabel(campaignId, queueId, dispositionCode, tenantId)
                .orElse(null);
    }

    /**
     * Batch lookup etykiet dyspozycji dla listy kontaktów – unika problemu N+1 zapytań.
     *
     * <p>Zbiera unikalne {@code campaignId} ze wszystkich kontaktów, pobiera kampanie
     * jednym zapytaniem, a następnie buduje mapę {@code campaignId → Map<code, label>}
     * umożliwiającą O(1) lookup dla każdego kontaktu.
     *
     * @param contacts lista kontaktów
     * @param tenantId UUID tenanta
     * @return mapa {@code campaignId → (code → label)} dla wszystkich kampanii z listy
     */
    private Map<UUID, Map<String, String>> resolveDispositionLabelsForContacts(
            List<Contact> contacts, UUID tenantId) {

        List<UUID> campaignIds = contacts.stream()
                .map(Contact::getCampaignId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (campaignIds.isEmpty()) {
            return Map.of();
        }

        Map<UUID, Map<String, String>> result = new HashMap<>();
        campaignService.findCampaignsByIds(campaignIds, tenantId).forEach(campaign -> {
            Map<String, String> codeToLabel = new HashMap<>();
            if (campaign.getDispositionCodes() != null) {
                for (Map<String, Object> entry : campaign.getDispositionCodes()) {
                    Object code = entry.get("code");
                    Object label = entry.get("label");
                    if (code instanceof String codeStr && label instanceof String labelStr) {
                        codeToLabel.put(codeStr, labelStr);
                    }
                }
            }
            result.put(campaign.getCampaignId(), codeToLabel);
        });

        return result;
    }

    /**
     * Rozwiązuje etykietę dyspozycji dla pojedynczego kontaktu w kontekście listy (batch).
     *
     * <p>Najpierw sprawdza prekomputowaną mapę {@code campaignId -> (code -> label)}
     * zbudowaną przez {@link #resolveDispositionLabelsForContacts}. Gdy etykieta nie
     * zostanie znaleziona (np. custom dyspozycja zdefiniowana przez tenanta), wykonuje
     * fallback przez {@link CustomDispositionService#findLabel}.
     *
     * @param contact          kontakt, dla którego rozwiązywana jest etykieta
     * @param dispositionLabels prekomputowana mapa etykiet dyspozycji kampanii
     * @param tenantId         UUID tenanta
     * @return etykieta dyspozycji lub null gdy kod jest null lub nie udało się jej wyznaczyć
     */
    private String resolveContactDispositionLabel(
            Contact contact, Map<UUID, Map<String, String>> dispositionLabels, UUID tenantId) {

        String dispositionCode = contact.getDispositionCode();
        if (dispositionCode == null) {
            return null;
        }

        String label = contact.getCampaignId() != null
                ? dispositionLabels.getOrDefault(contact.getCampaignId(), Map.of()).get(dispositionCode)
                : null;

        if (label != null) {
            return label;
        }

        return customDispositionService.findLabel(
                contact.getCampaignId(), contact.getQueueId(), dispositionCode, tenantId).orElse(null);
    }

    /**
     * Przeszukuje listę definicji dyspozycji kampanii i zwraca etykietę dla podanego kodu.
     *
     * @param dispositionCodes lista map {@code {"code": ..., "label": ...}}
     * @param dispositionCode  kod do wyszukania
     * @return etykieta lub null gdy kod nie istnieje w liście
     */
    private String findLabelInDispositionCodes(
            List<Map<String, Object>> dispositionCodes, String dispositionCode) {
        if (dispositionCodes == null) {
            return null;
        }
        for (Map<String, Object> entry : dispositionCodes) {
            if (dispositionCode.equals(entry.get("code"))) {
                Object label = entry.get("label");
                return label instanceof String s ? s : null;
            }
        }
        return null;
    }

    /**
     * Formatuje wyświetlaną nazwę agenta.
     *
     * <p>Zwraca {@code firstName + ' ' + lastName} gdy oba pola są niepuste,
     * w przeciwnym razie email użytkownika.
     *
     * @param user encja użytkownika
     * @return wyświetlana nazwa
     */
    private String formatAgentName(AppUser user) {
        String firstName = user.getFirstName();
        String lastName = user.getLastName();
        if (firstName != null && !firstName.isBlank()
                && lastName != null && !lastName.isBlank()) {
            return firstName + " " + lastName;
        }
        return user.getEmail();
    }

    // =========================================================================
    // Lista kontaktów z paginacją i filtrami
    // =========================================================================

    @Transactional(readOnly = true)
    @Override
    public PagedResponse<ContactResponse> listContacts(ContactFilterParams params,
                                                       UUID tenantId,
                                                       UUID userId,
                                                       boolean isAgent) {
        int effectiveSize = Math.min(Math.max(params.size(), 1), MAX_PAGE_SIZE);
        int effectivePage = Math.max(params.page(), 0);

        // AGENT może widzieć tylko swoje kontakty
        UUID effectiveAgentId = isAgent ? userId : params.agentId();

        log.debug("[ContactService] Lista kontaktów: tenant={}, agentId={}, customerId={}, status={}, " +
                  "channel={}, queueId={}, campaignId={}, remoteAddress={}, durationMin={}, durationMax={}, " +
                  "page={}, size={}, isAgent={}",
                  tenantId, effectiveAgentId, params.customerId(), params.status(),
                  params.channel(), params.queueId(), params.campaignId(), PhoneMasking.mask(params.remoteAddress()),
                  params.durationMin(), params.durationMax(), effectivePage, effectiveSize, isAgent);

        List<Contact> contacts = contactRepository.findContacts(
                tenantId, effectiveAgentId, params.customerId(),
                params.status(), params.channel(),
                params.dateFrom(), params.dateTo(),
                params.queueId(), params.campaignId(), params.remoteAddress(),
                params.durationMin(), params.durationMax(),
                effectivePage, effectiveSize
        );

        long totalElements = contactRepository.countContacts(
                tenantId, effectiveAgentId, params.customerId(),
                params.status(), params.channel(),
                params.dateFrom(), params.dateTo(),
                params.queueId(), params.campaignId(), params.remoteAddress(),
                params.durationMin(), params.durationMax()
        );

        int totalPages = (int) Math.ceil((double) totalElements / effectiveSize);

        Map<UUID, String> agentNames = resolveAgentNamesForContacts(contacts, tenantId);
        Map<UUID, Map<String, String>> dispositionLabels = resolveDispositionLabelsForContacts(contacts, tenantId);
        List<ContactResponse> content = contacts.stream()
                .map(c -> {
                    String label = resolveContactDispositionLabel(c, dispositionLabels, tenantId);
                    return ContactResponse.from(c, agentNames.get(c.getAgentId()), label);
                })
                .toList();

        return new PagedResponse<>(
                content,
                effectivePage,
                effectiveSize,
                totalElements,
                totalPages,
                effectivePage == 0,
                effectivePage >= totalPages - 1 || totalPages == 0
        );
    }

    // =========================================================================
    // Aktualizacja kontaktu
    // =========================================================================

    @Transactional
    @Audited(action = "CONTACT_UPDATED", entityType = "CONTACT")
    @Override
    public ContactResponse updateContact(UUID contactId, UpdateContactRequest request,
                                         UUID tenantId, UUID userId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        // AGENT may only modify their own contacts; a contact without an agent is nobody's (BE-316 review): the
        // agent is assigned by routing / transfer / answer, never by a PATCH.
        ContactAccessPolicy.requireOwner(contact, userId, isAgent, "aktualizować");
        // BE-316: an agent never changes the agent (no claiming an unowned contact, no re-assigning an own one)
        ContactAccessPolicy.requireNoAgentChange(contact.getAgentId(), request.agentId(), isAgent);
        // BE-361: channel_metadata identifies telephony calls - never writable by an agent
        ContactAccessPolicy.requireNoChannelMetadataWrite(request.channelMetadata(), isAgent);

        // PATCH semantics – null = bez zmiany. BE-209: only the requested columns are written, and only if the
        // row still has the status/agent this decision was based on (a parallel assignment / release wins
        // instead of being overwritten by this stale snapshot).
        ContactPatch patch = new ContactPatch(request.agentId(), request.status(), request.assignedAt(),
                request.endedAt(), request.remoteAddress(),
                request.channelMetadata() != null ? new HashMap<>(request.channelMetadata()) : null);
        if (contactRepository.patchIfUnchanged(contact, patch) == 0) {
            // BE-374: the write was refused by the atomic anonymized_at guard (anonymized_at is never cleared, so
            // this re-check cannot flip back) - tell it apart from "gone" (404) and "changed concurrently" (409 retry).
            if (patch.writesPersonalData() && contactRepository.isAnonymized(contactId, tenantId)) {
                throw new ContactAnonymizedException(contactId);
            }
            throw staleContactWrite(contact, "Nie udało się zaktualizować kontaktu: " + contactId);
        }

        // Only what the code below reads (status for logging/terminal check, agentId for the routing pass);
        // the response is re-read from the DB at the end, so the rest of the entity need not be synchronised.
        if (patch.agentId() != null) {
            contact.setAgentId(patch.agentId());
        }
        if (patch.status() != null) {
            contact.setStatus(patch.status());
        }
        if ("COMPLETED".equals(request.status()) || "ABANDONED".equals(request.status())) {
            contactEventService.closeAgent(contactId, tenantId);
            contactEventService.closeQueue(contactId, tenantId);
            contactEventService.closeHold(contactId, tenantId);
        }

        log.info("[ContactService] Kontakt zaktualizowany: contactId={}, tenant={}, status={}",
                contactId, tenantId, contact.getStatus());
        if (TERMINAL_CONTACT_STATUSES.contains(contact.getStatus())) {
            requestRoutingPassAfterSlotFreed(contact);
        }

        // Odczyt po UPDATE – trigger mógł zmienić duration_seconds i updated_at.
        // Używamy getContactInternal bo uprawnienia zostały już zweryfikowane wyżej.
        return getContactInternal(contactId, tenantId);
    }

    // =========================================================================
    // Ustawianie disposition code
    // =========================================================================

    @Transactional
    @Audited(action = "CONTACT_DISPOSITION_SET", entityType = "CONTACT")
    @Override
    public ContactResponse setDisposition(UUID contactId, DispositionRequest request,
                                          UUID tenantId, UUID userId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        // AGENT may only set disposition on their own contacts.
        // Allow when agentId is null – inbound Twilio calls have no agent assigned at creation time.
        // The agent_id is populated later when the agent answers (POST /api/telephony/calls/{callId}/answer).
        // Exception: TRANSFERRED contacts relax the ownership check (BUG #4 fix).
        // Attended transfer scenario: after bridge(), the original contact has agentId=Agent1 and
        // status=TRANSFERRED. Agent2 receives a new contact via CALL_BRIDGE_COMPLETE WebSocket event,
        // but until that event is processed by the frontend, Agent2 may attempt disposition on the
        // TRANSFERRED contact. Only TRANSFERRED relaxes ownership; other statuses still enforce it.
        boolean ownershipRelaxed = "TRANSFERRED".equals(contact.getStatus());
        if (isAgent && contact.getAgentId() != null && !userId.equals(contact.getAgentId())
                && !ownershipRelaxed) {
            throw new InvalidOperationException(
                    "Agent może ustawiać disposition tylko na własnych kontaktach: " + contactId);
        }

        rejectAgentOnUnownedQueuedAsync(contact, isAgent);

        // Walidacja statusu – disposition ma sens tylko po zakończeniu kontaktu
        if ("QUEUED".equals(contact.getStatus()) || "ACTIVE".equals(contact.getStatus())) {
            throw new InvalidOperationException(
                    "Nie można ustawić disposition dla aktywnego kontaktu (status: " + contact.getStatus() + ")");
        }

        // BE-209: writes disposition_code + notes only (agent_id/status untouched); the "not QUEUED/ACTIVE" and
        // ownership checks above are repeated atomically in the WHERE clause.
        int updated = contactRepository.setDispositionIfNotActive(contactId, tenantId, contact.getStartedAt(),
                contact.getAgentId(), request.dispositionCode(), request.notes());
        if (updated == 0) {
            // BE-374: notes are free text; the write is refused atomically for an anonymised contact.
            if (request.notes() != null && !request.notes().isBlank()
                    && contactRepository.isAnonymized(contactId, tenantId)) {
                throw new ContactAnonymizedException(contactId);
            }
            throw staleContactWrite(contact, "Nie udało się ustawić disposition dla kontaktu: " + contactId);
        }
        contact.setDispositionCode(request.dispositionCode());
        contact.setNotes(request.notes());

        log.info("[ContactService] Disposition ustawiony: contactId={}, tenant={}, code={}",
                contactId, tenantId, request.dispositionCode());

        extensionPointPublisher.publishDispositionSet(tenantId, new DispositionEvent(
                contactId,
                contact.getCustomerId(),
                request.dispositionCode(),
                contact.getAgentId() != null ? contact.getAgentId() : userId,
                Instant.now()));

        return getContactInternal(contactId, tenantId);
    }

    // =========================================================================
    // Przypisanie agenta (odbieranie połączenia)
    // =========================================================================

    @Transactional
    @Audited(action = "CONTACT_AGENT_ASSIGNED", entityType = "CONTACT")
    @Override
    public ContactResponse assignAgent(UUID contactId, UUID tenantId, UUID agentId) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        // If already assigned to a different agent – reject (do not silently overwrite ownership)
        if (contact.getAgentId() != null && !agentId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(describeNotAssignable(contact));
        }

        Instant assignedAt = Instant.now();
        int updated = contactRepository.assignAgent(contactId, tenantId, agentId, assignedAt);
        if (updated == 0) {
            // BE-159: the conditional write also fails when another agent took the contact between the
            // read above and the UPDATE - report that as an ownership conflict, not as "not found".
            Contact current = findContactOrThrow(contactId, tenantId);
            if (current.getAgentId() != null && !agentId.equals(current.getAgentId())) {
                throw new InvalidOperationException(describeNotAssignable(current));
            }
            throw new EntityNotFoundException(
                    "Nie udało się przypisać agenta do kontaktu (zły status lub brak rekordu): " + contactId);
        }

        contactEventService.closeQueue(contactId, tenantId);
        String agentName = userService.findAgentByIdAndTenantId(agentId, tenantId)
            .map(u -> u.getFirstName() + " " + u.getLastName())
            .orElse("");
        contactEventService.openAgent(contactId, tenantId, agentId, agentName);

        log.info("[ContactService] Agent przypisany do kontaktu: contactId={}, agentId={}, tenant={}",
                contactId, agentId, tenantId);

        return getContactInternal(contactId, tenantId);
    }

    /** Message for a contact owned by another agent; a closed contact is reported as closed, not as "taken". */
    private static String describeNotAssignable(Contact contact) {
        if (TERMINAL_CONTACT_STATUSES.contains(contact.getStatus())) {
            return "Kontakt jest już zakończony (status: " + contact.getStatus() + "): " + contact.getContactId();
        }
        return "Kontakt jest już przypisany do innego agenta: " + contact.getContactId();
    }

    // =========================================================================
    // Przyjęcie kontaktu przez agenta (EMAIL / SOCIAL – potwierdzenie odebrania)
    // =========================================================================

    @Transactional
    @Audited(action = "CONTACT_ACCEPTED", entityType = "CONTACT")
    @Override
    public ContactResponse acceptContact(UUID contactId, UUID tenantId, UUID agentId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        // BE-315: ownership BEFORE the idempotent return, so a foreign ACTIVE contact is never handed back
        if (isAgent && !ContactAccessPolicy.isOwner(contact, agentId)) {
            throw new ContactAccessDeniedException("Kontakt jest przypisany do innego agenta: " + contactId);
        }

        // Idempotentność – kontakt już aktywny (np. drugi request po refreshu)
        if ("ACTIVE".equals(contact.getStatus())) {
            return getContactInternal(contactId, tenantId);
        }

        // Tylko kontakt ASSIGNED może być akceptowany
        if (!"ASSIGNED".equals(contact.getStatus())) {
            throw new InvalidOperationException(
                    "Kontakt nie jest w statusie ASSIGNED (aktualny status: " +
                    contact.getStatus() + "): " + contactId);
        }

        // Agent musi być właścicielem przypisania
        if (contact.getAgentId() != null && !agentId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Kontakt jest przypisany do innego agenta: " + contactId);
        }

        // Conditional UPDATE (status ASSIGNED + owner): a lost race with release / re-assignment must not
        // overwrite the new state with a stale full-entity write (BE-160 review; the rest is BE-159)
        int updated = contactRepository.acceptIfAssigned(contactId, tenantId, agentId);
        if (updated == 0) {
            Contact current = findContactOrThrow(contactId, tenantId);
            if ("ACTIVE".equals(current.getStatus()) && agentId.equals(current.getAgentId())) {
                return getContactInternal(contactId, tenantId);
            }
            throw new InvalidOperationException(
                    "Kontakt zmienił stan lub właściciela w trakcie akceptacji (status: " +
                    current.getStatus() + "): " + contactId);
        }

        log.info("[ContactService] Kontakt zaakceptowany przez agenta: contactId={}, agentId={}, tenant={}",
                contactId, agentId, tenantId);

        return getContactInternal(contactId, tenantId);
    }

    // =========================================================================
    // Porzucenie kontaktu przez agenta (EMAIL / SOCIAL – anulowanie bez odpowiedzi)
    // =========================================================================

    @Transactional
    @Audited(action = "CONTACT_ABANDONED", entityType = "CONTACT")
    @Override
    public ContactResponse abandonContact(UUID contactId, UUID tenantId, UUID agentId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        // BE-315: an agent abandons only their own contact - a terminal one is returned idempotently only to its
        // owner, and an open one without an agent (any channel) is nobody's to abandon
        if (isAgent && !ContactAccessPolicy.isOwner(contact, agentId)) {
            throw new ContactAccessDeniedException("Kontakt jest przypisany do innego agenta: " + contactId);
        }

        // Idempotentność – kontakt już w stanie końcowym
        // (COMPLETED/ABANDONED/NOT_REACHED/ERROR - a terminal state, esp. ERROR/NOT_REACHED, is never overwritten)
        if (TERMINAL_CONTACT_STATUSES.contains(contact.getStatus())) {
            return getContactInternal(contactId, tenantId);
        }

        // Weryfikacja własności (tylko dla kontaktów z przypisanym agentem)
        if (contact.getAgentId() != null && !agentId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Kontakt jest przypisany do innego agenta: " + contactId);
        }
        // BE-160: QUEUED async contact with no agent (e.g. returned to the queue) is not the caller's any more
        rejectAgentOnUnownedQueuedAsync(contact, isAgent);

        Instant now = Instant.now();
        // BE-209: status + ended_at only, from any non-terminal state, still held by the verified owner
        if (contactRepository.abandonIfOpen(contactId, tenantId, contact.getStartedAt(), contact.getAgentId(),
                now) == 0) {
            // Lost the race. If the contact reached a terminal state meanwhile the request is idempotent
            // (same as the early return above); otherwise the owner changed under us -> 409.
            Contact current = contactRepository.findById(contactId, tenantId)
                    .orElseThrow(() -> new EntityNotFoundException("Kontakt nie istnieje: " + contactId));
            if (TERMINAL_CONTACT_STATUSES.contains(current.getStatus())) {
                return getContactInternal(contactId, tenantId);
            }
            throw new ConflictException("Kontakt został zmieniony równolegle, spróbuj ponownie: " + contactId);
        }
        contact.setStatus("ABANDONED");
        contact.setEndedAt(now);
        contact.setUpdatedAt(now);

        contactEventService.closeAgent(contactId, tenantId);
        contactEventService.closeQueue(contactId, tenantId);

        log.info("[ContactService] Kontakt porzucony przez agenta: contactId={}, agentId={}, tenant={}",
                contactId, agentId, tenantId);
        requestRoutingPassAfterSlotFreed(contact);

        return getContactInternal(contactId, tenantId);
    }

    // =========================================================================
    // Return of an async contact to the queue (BE-160)
    // =========================================================================

    @Transactional
    @Audited(action = "CONTACT_RELEASED", entityType = "CONTACT")
    @Override
    public ContactResponse releaseContact(UUID contactId, UUID tenantId, UUID agentId) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        if (!ContactChannels.isAsync(contact.getChannel())) {
            throw new InvalidOperationException(
                    "Zwrot do kolejki dotyczy tylko kanałów asynchronicznych (EMAIL, SOCIAL): " + contactId);
        }

        // Idempotency - already waiting in the queue with no agent. Ownership cannot be proven here (agent_id
        // was cleared), so any caller gets 200. Known limitation: the @Audited aspect still writes a
        // CONTACT_RELEASED entry for this no-op (the aspect has no skip hook; deferred).
        if ("QUEUED".equals(contact.getStatus()) && contact.getAgentId() == null) {
            return getContactInternal(contactId, tenantId);
        }

        if (!"ASSIGNED".equals(contact.getStatus()) && !"ACTIVE".equals(contact.getStatus())) {
            throw new InvalidOperationException(
                    "Kontakt nie jest w stanie przypisanym do agenta (aktualny status: " +
                    contact.getStatus() + "): " + contactId);
        }

        if (!agentId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Kontakt jest przypisany do innego agenta: " + contactId);
        }

        UUID queueId = resolveReleaseQueueId(contact, tenantId);

        // One instant for queued_at and the new QUEUE stage. queued_at is reset on purpose (owner decision):
        // the returned contact goes to the END of the FIFO queue; first-response SLA from the original
        // queued_at is not preserved.
        Instant now = Instant.now();
        Instant assignedAt = contact.getAssignedAt();

        int updated = contactRepository.releaseToQueue(contactId, tenantId, agentId, queueId, now);
        if (updated == 0) {
            // Lost a race with routing / accept / another release: re-read and decide
            Contact current = findContactOrThrow(contactId, tenantId);
            if ("QUEUED".equals(current.getStatus()) && current.getAgentId() == null) {
                return getContactInternal(contactId, tenantId);
            }
            throw new InvalidOperationException(
                    "Kontakt zmienił stan w trakcie zwrotu do kolejki (status: " +
                    current.getStatus() + "): " + contactId);
        }

        // Stages. Routing does not open AGENT / close QUEUE for async contacts, so usually only a QUEUE stage
        // (if any) is open: it ended when the agent took the contact (assigned_at), not now. Missing stages
        // are expected here (DEBUG). Then start a fresh QUEUE stage.
        contactEventService.closeQueueIfOpen(contactId, tenantId, assignedAt != null ? assignedAt : now);
        contactEventService.closeAgentIfOpen(contactId, tenantId);
        String queueName = queueService.findQueueEntity(queueId, tenantId).map(Queue::getName).orElse(null);
        contactEventService.openQueue(contactId, tenantId, queueId, queueName, now);

        publishContactQueuedAfterCommit(new ContactQueuedMessage(contactId, queueId, tenantId), agentId);
        requestRoutingPassAfterSlotFreed(contact); // after the exclusion/contact.queued hook (same order)

        log.info("[ContactService] Kontakt zwrócony do kolejki: contactId={}, agentId={}, queueId={}, tenant={}",
                contactId, agentId, queueId, tenantId);

        return getContactInternal(contactId, tenantId);
    }

    @Transactional(readOnly = true)
    @Override
    public boolean isAssignedToAgent(UUID contactId, UUID tenantId, UUID agentId) {
        return contactRepository.findById(contactId, tenantId)
                .map(c -> "ASSIGNED".equals(c.getStatus()) && agentId.equals(c.getAgentId()))
                .orElse(false);
    }

    @Transactional
    @Override
    public boolean returnUnansweredPhoneContactToQueue(UUID contactId, UUID tenantId, UUID agentId) {
        Optional<Contact> found = contactRepository.findById(contactId, tenantId);
        if (found.isEmpty()) {
            return false;
        }
        Contact contact = found.get();
        if (!"ASSIGNED".equals(contact.getStatus()) || !agentId.equals(contact.getAgentId())
                || ContactChannels.isAsync(contact.getChannel())) {
            log.info("[ContactService] Zwrot nieodebranego kontaktu pominięty (nie jest już ASSIGNED do agenta): "
                    + "contactId={}, status={}", contactId, contact.getStatus());
            return false;
        }
        int updated = contactRepository.resetAssignmentIfAssigned(contactId, tenantId, contact.getStartedAt(), agentId);
        if (updated == 0) {
            return false;
        }
        if (contact.getQueueId() != null) {
            publishContactQueuedAfterCommit(new ContactQueuedMessage(contactId, contact.getQueueId(), tenantId),
                    agentId, true);
        } else {
            // same as the assignment monitor: without a queue there is nothing to route; the exclusion still applies
            releaseExclusionStore.excludeForRingFirst(tenantId, contactId, agentId);
            log.warn("[ContactService] Nieodebrany kontakt bez kolejki wrócił do QUEUED, bez ponownego routingu: "
                    + "contactId={}", contactId);
        }
        log.info("[ContactService] Nieodebrany kontakt zwrócony do kolejki dla innego agenta: contactId={}, "
                + "agentId={}, tenant={}", contactId, agentId, tenantId);
        return true;
    }

    /** Queue of the contact; for a social contact without one, the tenant's default social queue (BE-155). */
    private UUID resolveReleaseQueueId(Contact contact, UUID tenantId) {
        if (contact.getQueueId() != null) {
            return contact.getQueueId();
        }
        if (ContactChannels.isSocial(contact.getChannel())) {
            Optional<UUID> resolved = socialDefaultQueueResolver.resolve(tenantId);
            if (resolved.isPresent()) {
                return resolved.get();
            }
        }
        throw new InvalidOperationException(
                "Kontakt nie ma kolejki, do której można go zwrócić: " + contact.getContactId());
    }

    /**
     * BE-156: an agent just freed an async slot (contact closed / abandoned / returned to the queue), but they
     * stay AVAILABLE, so no {@code agent.status.changed} fires. Ask routing for a pass for this tenant right
     * after the commit (the pass counts open contacts, so it must see the closed row). Without this trigger
     * the next queued contact would wait for {@code pollAvailableAgents} (up to 30 s). Failures are swallowed.
     */
    private void requestRoutingPassAfterSlotFreed(Contact contact) {
        if (routingTriggerPublisher == null || contact.getAgentId() == null
                || !ContactChannels.isAsync(contact.getChannel())) {
            return;
        }
        com.contactcenter.domain.user.AgentAvailabilityRefreshedEvent event =
                new com.contactcenter.domain.user.AgentAvailabilityRefreshedEvent(
                        contact.getAgentId(), contact.getTenantId());
        Runnable publish = () -> {
            try {
                routingTriggerPublisher.publishEvent(event);
            } catch (Exception e) {
                log.warn("[ContactService] Nie udało się zlecić przebiegu routingu po zwolnieniu slotu: " +
                        "contactId={}, error={}", contact.getContactId(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish.run();
                }
            });
        } else {
            publish.run();
        }
    }

    /** Records the exclusion and publishes after the DB commit so routing never sees the pre-release row. */
    private void publishContactQueuedAfterCommit(ContactQueuedMessage message, UUID releasingAgentId) {
        publishContactQueuedAfterCommit(message, releasingAgentId, false);
    }

    /** @param ringFirst whether the exclusion is the ring-first one (BE-357), the only kind PHONE routing honours */
    private void publishContactQueuedAfterCommit(ContactQueuedMessage message, UUID releasingAgentId,
                                                 boolean ringFirst) {
        Runnable publish = () -> {
            // Exclusion first, so the routing pass triggered below already sees it (anti-ping-pong, BE-156 slice);
            // the store swallows Redis errors (then: no exclusion, routing keeps working)
            if (ringFirst) {
                releaseExclusionStore.excludeForRingFirst(message.tenantId(), message.contactId(), releasingAgentId);
            } else {
                releaseExclusionStore.exclude(message.tenantId(), message.contactId(), releasingAgentId);
            }
            try {
                rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, RabbitMQConfig.RK_CONTACT_QUEUED, message);
            } catch (Exception e) {
                // Row is already QUEUED: the poller / agent.status.changed retry will still pick it up
                log.error("[ContactService] Nie udało się opublikować contact.queued po zwrocie: contactId={}, error={}",
                        message.contactId(), e.getMessage(), e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish.run();
                }
            });
        } else {
            publish.run();
        }
    }

    // =========================================================================
    // Historia kontaktów klienta
    // =========================================================================

    @Transactional(readOnly = true)
    @Override
    public PagedResponse<ContactResponse> getCustomerHistory(UUID customerId, UUID tenantId,
                                                              int page, int size) {
        int effectiveSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int effectivePage = Math.max(page, 0);

        log.debug("[ContactService] Historia klienta: customerId={}, tenant={}, page={}, size={}",
                customerId, tenantId, effectivePage, effectiveSize);

        List<Contact> contacts = contactRepository.findByCustomerId(
                customerId, tenantId, effectivePage, effectiveSize);

        long totalElements = contactRepository.countByCustomerId(customerId, tenantId);
        int totalPages = (int) Math.ceil((double) totalElements / effectiveSize);

        Map<UUID, String> agentNames = resolveAgentNamesForContacts(contacts, tenantId);
        Map<UUID, Map<String, String>> dispositionLabels = resolveDispositionLabelsForContacts(contacts, tenantId);
        List<ContactResponse> content = contacts.stream()
                .map(c -> {
                    String label = resolveContactDispositionLabel(c, dispositionLabels, tenantId);
                    return ContactResponse.from(c, agentNames.get(c.getAgentId()), label);
                })
                .toList();

        return new PagedResponse<>(
                content,
                effectivePage,
                effectiveSize,
                totalElements,
                totalPages,
                effectivePage == 0,
                effectivePage >= totalPages - 1 || totalPages == 0
        );
    }

    // =========================================================================
    // Nagranie kontaktu – presigned URL (BE-037)
    // =========================================================================

    @Transactional(readOnly = true)
    // BE-378: only the contact ID goes to the audit log - the result carries a presigned URL and the S3 key.
    @Audited(action = "RECORDING_URL_REQUESTED", entityType = "CONTACT", entityIdParamIndex = 0,
             detailParams = {"contactId"})
    @Override
    public ContactRecordingUrlResponse getRecordingUrl(UUID contactId, UUID tenantId,
                                                        UUID userId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);

        // AGENT może pobierać nagrania tylko własnych kontaktów.
        // Wyjątek: brak agentId (kontakt inbound Twilio przed odebraniem) – dostęp dozwolony.
        if (isAgent && contact.getAgentId() != null && !userId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Agent może pobierać nagrania tylko własnych kontaktów: " + contactId);
        }

        // Sprawdź czy kontakt ma nagranie
        if (contact.getRecordingUrl() == null || contact.getRecordingUrl().isBlank()) {
            log.debug("[ContactService] Brak nagrania dla contactId={}, tenant={}", contactId, tenantId);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Brak nagrania dla tego kontaktu: " + contactId);
        }

        String s3Key = contact.getRecordingUrl();

        // Generuj presigned URL przez RecordingService (TTL 15 minut, znamy już s3Key z kontaktu)
        Duration ttl = Duration.ofMinutes(RECORDING_URL_TTL_MINUTES);
        String presignedUrl;
        try {
            presignedUrl = recordingService.generatePresignedUrlForKey(s3Key, ttl);
        } catch (RecordingException e) {
            log.error("[ContactService] Błąd generowania presigned URL: contactId={}, s3Key={}, error={}",
                    contactId, s3Key, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Usługa nagrań jest chwilowo niedostępna. Spróbuj ponownie za chwilę.");
        }

        Instant expiresAt = Instant.now().plus(ttl);

        // Wykryj kanał i ustaw odpowiedni contentType
        // s3Key zawiera już właściwe rozszerzenie (.eml lub .mp3)
        String contentType = "EMAIL".equals(contact.getChannel()) ? "message/rfc822" : "audio/mpeg";

        log.info("[ContactService] Wygenerowano presigned URL do nagrania: contactId={}, tenant={}, " +
                 "ttlMinutes={}, durationSeconds={}, contentType={}",
                contactId, tenantId, RECORDING_URL_TTL_MINUTES, contact.getDurationSeconds(), contentType);

        return new ContactRecordingUrlResponse(
                presignedUrl,
                expiresAt,
                s3Key,
                contact.getDurationSeconds(),
                contentType
        );
    }

    // =========================================================================
    // Podgląd treści wiadomości email dla kontaktu
    // =========================================================================

    @Transactional(readOnly = true)
    @Override
    public EmailPreviewResponse getEmailPreview(UUID contactId, UUID tenantId, UUID userId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);
        requireEmailChannel(contact);

        // AGENT widzi tylko własne kontakty (jak /recording); brak agentId (kontakt w kolejce) jest dozwolony.
        if (isAgent && contact.getAgentId() != null && !userId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Agent może przeglądać wiadomości email tylko własnych kontaktów: " + contactId);
        }

        // Cała rozmowa: najnowsze EMAIL_PREVIEW_MAX_MESSAGES wiadomości kontaktu, chronologicznie (ASC).
        EmailThread thread = emailMessageService.findThreadByContactId(
                contactId, tenantId, EMAIL_PREVIEW_MAX_MESSAGES);
        List<EmailMessage> messages = thread.messages();
        long total = thread.total();
        boolean truncated = thread.truncated();

        // Fallback dla OUTBOUND – EmailMessage.contact_id nie wskazuje tego kontaktu; kontakt ma w
        // channelMetadata klucz "emailMessageId" z UUID wiadomości. Wynik: jednoelementowa lista.
        if (messages.isEmpty()) {
            EmailMessage fallback = findOutboundMessageFromMetadata(contact, tenantId).orElse(null);
            if (fallback == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Brak wiadomości email dla kontaktu: " + contactId);
            }
            messages = List.of(fallback);
            total = 1;
            truncated = false;
        }

        // Tylko NAJWCZEŚNIEJSZA wiadomość kontaktu może użyć fallbacku do contact.recording_url (legacy sprzed
        // V145). Gdy lista jest ucięta, najwcześniejsza wiadomość nie jest w niej zawarta - fallback nie dotyczy nikogo.
        UUID earliestId = truncated ? null : messages.get(0).getId();

        log.debug("[ContactService] Podgląd email: contactId={}, messages={}, total={}, truncated={}",
                contactId, messages.size(), total, truncated);

        List<EmailPreviewResponse.MessageDto> dtos = messages.stream()
                .map(m -> new EmailPreviewResponse.MessageDto(
                        m.getId(),
                        m.getFromAddress(),
                        m.getToAddress(),
                        m.getCcAddress(),
                        m.getSubject(),
                        m.getBodyHtml(),
                        m.getBodyText(),
                        m.getReceivedAt(),
                        m.getMessageAt(),
                        m.getDirection(),
                        parseAttachmentDtos(m.getAttachments()),
                        resolveEmlKey(m, contact, earliestId) != null))
                .toList();

        return new EmailPreviewResponse(dtos, total, truncated);
    }

    @Transactional(readOnly = true)
    // BE-199: only IDs go to the audit log - never the result (presigned URL to a file with PII).
    // Published only when the method returns, so refused downloads (403/404/409) leave no entry.
    @Audited(action = "EMAIL_EML_DOWNLOADED", entityType = "CONTACT", entityIdParamIndex = 0,
             detailParams = {"contactId", "messageId"})
    @Override
    public ContactRecordingUrlResponse getEmailMessageEmlUrl(UUID contactId, UUID messageId, UUID tenantId,
                                                              UUID userId, boolean isAgent) {
        Contact contact = findContactOrThrow(contactId, tenantId);
        requireEmailChannel(contact);

        if (isAgent && contact.getAgentId() != null && !userId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Agent może pobierać EML tylko własnych kontaktów: " + contactId);
        }

        // Wiadomość MUSI należeć do tego kontaktu i tenanta; OUTBOUND bez wiązania contact_id: jedyna wiadomość
        // wskazana w channelMetadata kontaktu (spójnie z podglądem).
        EmailMessage message = emailMessageService.findByIdAndContactId(messageId, contactId, tenantId).orElse(null);
        UUID earliestId = null;
        if (message == null) {
            if (emailMessageService.findEarliestMessageId(contactId, tenantId).isEmpty()) {
                message = findOutboundMessageFromMetadata(contact, tenantId)
                        .filter(m -> m.getId().equals(messageId))
                        .orElse(null);
                earliestId = message != null ? message.getId() : null;
            }
        } else if (isBlank(message.getEmlS3Key())) {
            earliestId = emailMessageService.findEarliestMessageId(contactId, tenantId).orElse(null);
        }
        if (message == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Wiadomość email nie należy do kontaktu: " + messageId);
        }

        String s3Key = resolveEmlKey(message, contact, earliestId);
        if (s3Key == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Brak archiwum EML dla wiadomości: " + messageId);
        }
        if (!EmailAttachmentKeys.isRecordingKeyOwnedByTenant(tenantId, s3Key)) {
            log.error("[ContactService] Klucz EML spoza prefiksu tenanta - odmowa: contactId={}, messageId={}, "
                    + "tenant={}", contactId, messageId, tenantId);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Brak archiwum EML dla wiadomości: " + messageId);
        }

        Duration ttl = Duration.ofMinutes(RECORDING_URL_TTL_MINUTES);
        String presignedUrl;
        try {
            presignedUrl = recordingService.generatePresignedUrlForKey(s3Key, ttl);
        } catch (RecordingException e) {
            log.error("[ContactService] Błąd generowania presigned URL EML: contactId={}, messageId={}, error={}",
                    contactId, messageId, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Usługa nagrań jest chwilowo niedostępna. Spróbuj ponownie za chwilę.");
        }

        log.info("[ContactService] Wygenerowano presigned URL do EML wiadomości: contactId={}, messageId={}, "
                + "tenant={}, ttlMinutes={}", contactId, messageId, tenantId, RECORDING_URL_TTL_MINUTES);

        return new ContactRecordingUrlResponse(presignedUrl, Instant.now().plus(ttl), s3Key, null, "message/rfc822");
    }

    private static void requireEmailChannel(Contact contact) {
        if (!"EMAIL".equals(contact.getChannel())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Kontakt nie jest kanałem EMAIL");
        }
    }

    /**
     * Klucz EML wiadomości: {@code eml_s3_key}; albo (legacy, wiersze sprzed V145) dla NAJWCZEŚNIEJSZEJ wiadomości
     * kontaktu {@code contact.recording_url} zakończone na {@code .eml}. {@code null} = brak EML.
     */
    private static String resolveEmlKey(EmailMessage message, Contact contact, UUID earliestMessageId) {
        if (!isBlank(message.getEmlS3Key())) {
            return message.getEmlS3Key();
        }
        String recordingUrl = contact.getRecordingUrl();
        if (earliestMessageId != null && earliestMessageId.equals(message.getId())
                && !isBlank(recordingUrl) && recordingUrl.toLowerCase(java.util.Locale.ROOT).endsWith(".eml")) {
            return recordingUrl;
        }
        return null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Wiadomość wskazana przez {@code channelMetadata.emailMessageId} (OUTBOUND), ograniczona do tenanta. */
    private Optional<EmailMessage> findOutboundMessageFromMetadata(Contact contact, UUID tenantId) {
        Object emailMsgIdObj = contact.getChannelMetadata() != null
                ? contact.getChannelMetadata().get("emailMessageId")
                : null;
        if (emailMsgIdObj instanceof String emailMsgIdStr && !emailMsgIdStr.isBlank()) {
            try {
                UUID emailMsgId = UUID.fromString(emailMsgIdStr);
                // BE-134: channelMetadata niesie tylko message_id (bez message_at) — lookup po samym id
                // (indeks PK każdej partycji); findById nie filtruje tenanta (tylko RLS) - sprawdzamy jawnie.
                return emailMessageService.findById(emailMsgId)
                        .filter(m -> tenantId.equals(m.getTenantId()));
            } catch (IllegalArgumentException e) {
                log.warn("[ContactService] Nieprawidłowy UUID w channelMetadata.emailMessageId: " +
                        "contactId={}, wartość={}", contact.getContactId(), emailMsgIdObj);
            }
        }
        return Optional.empty();
    }

    private List<EmailPreviewResponse.AttachmentDto> parseAttachmentDtos(String attachmentsJson) {
        if (attachmentsJson == null || attachmentsJson.isBlank() || "[]".equals(attachmentsJson.trim())) {
            return Collections.emptyList();
        }
        try {
            List<Map<String, Object>> raw = objectMapper.readValue(
                    attachmentsJson, new TypeReference<>() {});
            return raw.stream()
                    .map(m -> new EmailPreviewResponse.AttachmentDto(
                            (String) m.get("filename"),
                            (String) m.getOrDefault("content_type", "application/octet-stream"),
                            m.get("size_bytes") instanceof Number n ? n.longValue() : 0L,
                            (String) m.get("s3_key")
                    ))
                    .toList();
        } catch (Exception e) {
            log.warn("[ContactService] Błąd parsowania załączników email: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    // =========================================================================
    // Historia etapów kontaktu (BE-073)
    // =========================================================================

    @Transactional(readOnly = true)
    @Override
    public List<ContactEventResponse> getContactEvents(
            UUID contactId, UUID tenantId, UUID userId, boolean isAgent) {

        Contact contact = findContactOrThrow(contactId, tenantId);

        if (isAgent && contact.getAgentId() != null && !userId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Agent może przeglądać tylko historię własnych kontaktów: " + contactId);
        }

        return contactEventService.getHistory(contactId, tenantId)
                .stream()
                .map(ContactEventResponse::from)
                .toList();
    }

    // =========================================================================
    // Transcripts (BE-313)
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public List<ContactTranscriptionResponse> getTranscriptions(
            UUID contactId, UUID tenantId, UUID userId, boolean isAgent) {

        Contact contact = findContactOrThrow(contactId, tenantId);

        // Stricter than the other reads of a contact: a missing agentId does not open the transcript to agents.
        if (isAgent && !ContactAccessPolicy.isOwner(contact, userId)) {
            throw new TranscriptAccessDeniedException(
                    "Agent może przeglądać tylko transkrypty własnych kontaktów: " + contactId);
        }

        // A reprocessed recording is stored again with the same content; the oldest row is kept.
        Set<String> seen = new HashSet<>();
        return contactTranscriptionRepository.findAllByContactId(contactId, tenantId)
                .stream()
                .filter(row -> seen.add(row.content()))
                .map(TranscriptFormat::toResponse)
                .toList();
    }

    // =========================================================================
    // Transfer połączenia (BE-077)
    // =========================================================================

    /**
     * Inicjuje transfer – faza walidacji (read-only transakcja, brak I/O zewnętrznego).
     *
     * <p>Walidacja domenowa + weryfikacja stanu kontaktu. Zwraca kontakt gdy warunki
     * są spełnione – lub rzuca wyjątek domenowy.
     */
    @Transactional(readOnly = true)
    protected Contact validateTransferPreconditions(String callId, TransferCallRequest req,
                                                     UUID tenantId, UUID userId) {
        UUID contactId = resolveContactIdFromCallId(callId, tenantId);
        if (contactId == null) {
            throw new EntityNotFoundException(
                    "Kontakt powiązany z callId nie istnieje lub nie należy do tego tenanta: " + callId);
        }

        Contact contact = contactRepository.findById(contactId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Kontakt nie istnieje lub nie należy do tego tenanta: " + contactId));

        if (!tenantId.equals(contact.getTenantId())) {
            throw new CrossTenantAccessException(contactId, tenantId, contact.getTenantId());
        }

        if (contact.getAgentId() == null || !userId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Agent nie jest właścicielem kontaktu (transfer niedozwolony): " + contactId);
        }
        requireSessionMatchesContact(callId, contact, tenantId);

        if (!"ACTIVE".equals(contact.getStatus())) {
            throw new ConflictException(
                    "Transfer możliwy tylko dla kontaktu w statusie ACTIVE " +
                    "(aktualny status: " + contact.getStatus() + "): " + contactId);
        }

        return contact;
    }

    /**
     * Zapisuje zdarzenie TRANSFER w ramach własnej transakcji (odseparowane od I/O adaptera).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected void persistTransferEvent(UUID contactId, UUID tenantId, TransferCallRequest req) {
        recordTransferEvent(contactId, tenantId, req);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @Override
    public CallSession initiateTransfer(String callId, TransferCallRequest req,
                                        UUID tenantId, UUID userId) {

        // 1. Walidacja domenowego obiektu (kombinacje targetType + transferType)
        TransferRequest domainReq = new TransferRequest(
                req.transferType(), req.targetType(),
                req.phoneNumber(), req.agentId(), req.queueId());
        domainReq.validate();

        // 2-5. Walidacja kontaktu i uprawnień (read-only transakcja)
        Contact contact = validateTransferPreconditions(callId, req, tenantId, userId);
        UUID contactId = contact.getContactId();

        // BE-083: Guard – transfer OUTBOUND → QUEUE jest niedozwolony
        // Dla kampanii wychodzących nie ma kolejki do przekierowania; dostępny jest tylko
        // transfer do agenta lub na numer telefonu.
        if ("OUTBOUND".equals(contact.getDirection())
                && TransferTargetType.QUEUE == domainReq.targetType()) {
            throw new InvalidOperationException(
                    "Transfer do kolejki jest niedozwolony dla połączeń wychodzących (outbound). " +
                    "Dla kampanii wychodzących dostępny jest wyłącznie transfer do agenta lub na numer telefonu.");
        }

        // BE-433: refused now, while the initiator still has the customer - later nobody could route the contact
        if (TransferTargetType.AGENT == domainReq.targetType() && channelEligibility != null
                && !channelEligibility.canTakePhoneCall(tenantId, req.agentId())) {
            throw new InvalidOperationException("TARGET_UNAVAILABLE",
                    "Wybrany agent nie może teraz przyjąć połączenia (telefon nieosiągalny)");
        }

        // 6. Wywołaj adapter (poza transakcją – zewnętrzne I/O)
        log.info("[ContactService] Inicjowanie transferu: callId={}, targetType={}, transferType={}, " +
                 "contactId={}, agentId={}, tenant={}",
                callId, req.targetType(), req.transferType(), contactId, userId, tenantId);

        CallSession resultSession = telephonyAdapter.initiateTransfer(callId, domainReq);

        // 7. Aktualizuj historię w zależności od typu transferu
        if (req.transferType() != TelephonyAdapter.TransferType.ATTENDED) {
            // Blind transfer: agent kończy obsługę tutaj
            contactEventService.closeAgent(contactId, tenantId);
            // 8. Zapisz zdarzenie TRANSFER w osobnej transakcji
            persistTransferEvent(contactId, tenantId, req);
        } else {
            // Attended transfer: zamknij bieżący etap AGENT (Agent1) i otwórz CONSULTING.
            // Po bridge lub anulowaniu konsultacji etap AGENT zostanie ponownie otwarty / zamknięty.
            contactEventService.closeAgent(contactId, tenantId);
            String consultTarget = req.agentId() != null ? req.agentId().toString()
                                 : (req.phoneNumber() != null ? req.phoneNumber() : "");
            Map<String, Object> consultMeta = new HashMap<>();
            if (req.agentId() != null) {
                consultMeta.put("target_type", "AGENT");
                userService.findAgentByIdAndTenantId(req.agentId(), tenantId)
                        .ifPresent(u -> consultMeta.put("target_agent_name",
                                u.getFirstName() + " " + u.getLastName()));
            } else if (req.phoneNumber() != null) {
                consultMeta.put("target_type", "PHONE");
            }
            contactEventService.openConsulting(contactId, tenantId, consultTarget, consultMeta);
        }

        log.info("[ContactService] Transfer zainicjowany: callId={}, contactId={}, " +
                 "targetType={}, newSessionCallId={}",
                callId, contactId, req.targetType(), resultSession.getCallId());

        return resultSession;
    }

    /**
     * Próbuje rozwiązać contactId na podstawie callId.
     *
     * <p>Logika rozwiązywania:
     * <ol>
     *   <li>Jeśli callId jest poprawnym UUID – traktuje go jako contactId bezpośrednio.</li>
     *   <li>W przeciwnym razie (np. Twilio CA...) – szuka kontaktu przez
     *       {@code channel_metadata->>'sip_call_id'}.</li>
     * </ol>
     *
     * @param callId   identyfikator sesji (UUID lub Twilio SID)
     * @param tenantId UUID tenanta
     * @return UUID kontaktu lub null gdy nie znaleziono
     */
    private UUID resolveContactIdFromCallId(String callId, UUID tenantId) {
        try {
            return UUID.fromString(callId);
        } catch (IllegalArgumentException ignored) {
            // callId nie jest UUID – szukamy przez sip_call_id w channel_metadata
        }
        return contactRepository.findContactIdByCallSid(callId, tenantId).orElse(null);
    }

    /**
     * BE-361: the contact resolved from {@code callId} (UUID, or {@code sip_call_id} metadata) must be the contact
     * the live call session points at. {@code sip_call_id} alone is not a proof of ownership, so an own contact
     * carrying somebody else's SID cannot be used to transfer / bridge that call. No session (or one without a
     * contact) = nothing to compare, the adapter itself refuses an unknown call.
     */
    private void requireSessionMatchesContact(String callId, Contact contact, UUID tenantId) {
        CallSession session = telephonyAdapter.getSession(callId).orElse(null);
        if (session == null && parseUuidOrNull(callId) != null) {
            String sid = contactRepository.findCallSidByContactId(contact.getContactId(), tenantId).orElse(null);
            session = sid != null ? telephonyAdapter.getSession(sid).orElse(null) : null;
        }
        if (session != null && session.getContactId() != null
                && !contact.getContactId().equals(session.getContactId())) {
            throw new InvalidOperationException(
                    "Połączenie nie jest już obsługiwane w tym kontakcie: " + contact.getContactId());
        }
    }

    private static UUID parseUuidOrNull(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Rejestruje zdarzenie TRANSFER w historii kontaktu.
     *
     * <p>Metadane zdarzenia zawierają transfer_type, target_type i identyfikator celu.
     * Błąd zapisu jest logowany i ignorowany – nie przerywa głównego przepływu.
     */
    private void recordTransferEvent(UUID contactId, UUID tenantId, TransferCallRequest req) {
        try {
            Map<String, Object> meta = new HashMap<>();
            meta.put(TelephonyAdapter.META_TRANSFER_TYPE, req.transferType().name());
            meta.put(TelephonyAdapter.META_TARGET_TYPE,   req.targetType().name());

            switch (req.targetType()) {
                case PHONE ->
                        meta.put("target", req.phoneNumber());
                case AGENT -> {
                    meta.put(TelephonyAdapter.META_TARGET_AGENT_ID,
                            req.agentId() != null ? req.agentId().toString() : null);
                    if (req.agentId() != null) {
                        userService.findAgentByIdAndTenantId(req.agentId(), tenantId)
                                .ifPresent(u -> meta.put("target_agent_name",
                                        u.getFirstName() + " " + u.getLastName()));
                    }
                }
                case QUEUE -> {
                    meta.put(TelephonyAdapter.META_TARGET_QUEUE_ID,
                            req.queueId() != null ? req.queueId().toString() : null);
                    if (req.queueId() != null) {
                        queueService.findQueueEntity(req.queueId(), tenantId)
                                .ifPresent(q -> meta.put("target_queue_name", q.getName()));
                    }
                }
            }

            contactEventService.recordTransfer(
                    contactId, tenantId,
                    resolveTransferTarget(req),
                    req.transferType().name(),
                    null,  // targetAgentName – opcjonalne, nie pobieramy dla uproszczenia
                    meta   // przekazujemy zbudowane metadane
            );
        } catch (Exception e) {
            log.warn("[ContactService] Błąd zapisu zdarzenia TRANSFER: contactId={}, error={}",
                    contactId, e.getMessage());
        }
    }

    /** Zwraca czytelny identyfikator celu transferu do przechowania w historii. */
    private String resolveTransferTarget(TransferCallRequest req) {
        return switch (req.targetType()) {
            case PHONE -> req.phoneNumber();
            case AGENT -> req.agentId() != null ? req.agentId().toString() : "unknown";
            case QUEUE -> req.queueId() != null ? req.queueId().toString() : "unknown";
        };
    }

    // =========================================================================
    // Bridge calls – finalizacja attended transfer (BE-078)
    // =========================================================================

    /**
     * BE-466: not {@code @Transactional} as a whole - authorization reads, the telephony bridge and the record of its
     * outcome are separate steps, so no DB failure after the customer was moved turns a handover into an error.
     * Repeating a successful request is a no-op (the second leg already carries {@link #transferContactId}).
     */
    @Override
    public void bridgeCalls(String callId, String secondCallId, UUID tenantId, UUID userId) {
        runUnlessBridging(tenantId, secondCallId, () -> bridgeLocked(callId, secondCallId, tenantId, userId));
    }

    @Override
    public void runUnlessBridging(UUID tenantId, String consultationCallId, Runnable action) {
        try (ConsultBridgeLock.Lease lease = consultBridgeLock.tryAcquire(tenantId, consultationCallId)
                .orElseThrow(() -> new InvalidOperationException(
                        "Przekazanie tej rozmowy jest już w toku: " + consultationCallId))) {
            action.run();
        }
    }

    /** Result of the checks; {@code done} = the legs were already bridged by an earlier request. */
    private record BridgeRequest(Contact contact, CallSession secondSession, String originalLegCallId,
                                 UUID newContactId, boolean done) {
    }

    /** Stable per (original contact, consultation leg): a retried bridge reaches the same conference and contact. */
    static UUID transferContactId(UUID contactId, String secondCallId) {
        return UUID.nameUUIDFromBytes(
                ("consult-transfer:" + contactId + ":" + secondCallId).getBytes(StandardCharsets.UTF_8));
    }

    private void bridgeLocked(String callId, String secondCallId, UUID tenantId, UUID userId) {
        BridgeRequest request = inTransaction(() -> authorizeBridge(callId, secondCallId, tenantId, userId));
        UUID contactId = request.contact().getContactId();

        if (!request.done()) {
            log.info("[ContactService] Inicjowanie bridge: callId={}, secondCallId={}, " +
                     "contactId={}, agentId={}, tenant={}",
                    callId, secondCallId, contactId, userId, tenantId);
            telephonyAdapter.bridgeCalls(callId, secondCallId, request.newContactId());
        } else {
            log.info("[ContactService] Bridge już wykonany (ponowienie): contactId={}, secondCallId={}",
                    contactId, secondCallId);
        }

        // From here the customer is handed over: nothing may fail the request
        recordBridgeOutcome(request, secondCallId, tenantId);
        try {
            eventPublisher.publishConsultTransferred(
                    request.originalLegCallId(), tenantId, userId, contactId, secondCallId);
        } catch (RuntimeException e) {
            log.error("[ContactService] Nie wysłano CALL_CONSULT_TRANSFERRED: contactId={}, error={}",
                    contactId, e.getMessage(), e);
        }
        log.info("[ContactService] Bridge wykonany: callId={}, secondCallId={}, contactId={}",
                callId, secondCallId, contactId);
    }

    private BridgeRequest authorizeBridge(String callId, String secondCallId, UUID tenantId, UUID userId) {
        // 1. Znajdź kontakt – najpierw próbujemy callId jako contactId (UUID),
        //    dla Twilio CA... szukamy przez channel_metadata->>'sip_call_id'.
        UUID contactId = resolveContactIdFromCallId(callId, tenantId);
        if (contactId == null) {
            throw new EntityNotFoundException(
                    "Kontakt powiązany z callId nie istnieje lub nie należy do tego tenanta: " + callId);
        }

        Contact contact = contactRepository.findById(contactId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Kontakt nie istnieje lub nie należy do tego tenanta: " + contactId));

        // 2. Guard cross-tenant
        if (!tenantId.equals(contact.getTenantId())) {
            throw new CrossTenantAccessException(contactId, tenantId, contact.getTenantId());
        }

        // 3. Weryfikacja własności – tylko właściciel kontaktu może finalizować bridge
        if (contact.getAgentId() == null || !userId.equals(contact.getAgentId())) {
            throw new InvalidOperationException(
                    "Agent nie jest właścicielem kontaktu (bridge niedozwolony): " + contactId);
        }

        // 3b. Weryfikacja cross-tenant dla drugiej nogi – pobierz sesję do późniejszego użycia
        CallSession secondSession = telephonyAdapter.getSession(secondCallId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Sesja drugiej nogi nie istnieje: " + secondCallId));
        if (!tenantId.equals(secondSession.getTenantId())) {
            throw new CrossTenantAccessException(contactId, tenantId, secondSession.getTenantId());
        }

        // Only a finished bridge of exactly this contact and leg puts this id on the second leg's session
        UUID newContactId = transferContactId(contactId, secondCallId);
        boolean done = newContactId.equals(secondSession.getContactId())
                || consultBridgeLock.isRecorded(tenantId, newContactId);
        if (!done) {
            // a finished bridge is not held to this: a later transfer by Agent2 re-points the customer's session
            requireSessionMatchesContact(callId, contact, tenantId);
        }

        // BE-361: the second leg must be the consultation leg opened from THIS call - otherwise an agent could
        // pull any other call of the tenant (another agent's consultation or call) into their own bridge
        if (!done && (!"CONSULTATION".equals(secondSession.getDirection())
                || !contactId.equals(secondSession.getContactId()))) {
            throw new InvalidOperationException(
                    "Druga noga nie jest konsultacją tego połączenia (bridge niedozwolony): " + secondCallId);
        }

        CallSession firstSession = telephonyAdapter.getSession(callId)
                .or(() -> contactRepository.findCallSidByContactId(contactId, tenantId)
                        .flatMap(telephonyAdapter::getSession))
                .orElse(null);
        String originalLegCallId = firstSession != null ? firstSession.getCallId() : callId;

        return new BridgeRequest(contact, secondSession, originalLegCallId, newContactId, done);
    }

    /**
     * Records the handover in one transaction, once, and tells Agent2 about their contact. A final failure of the
     * write is only logged, because the call is already with Agent2. The client has its 204 then and will not ask
     * again on its own: the history stays incomplete unless the request is repeated by hand.
     */
    private void recordBridgeOutcome(BridgeRequest request, String secondCallId, UUID tenantId) {
        if (!writeBridgeOutcomeWithRetry(request, secondCallId, tenantId)) {
            return;
        }
        // Outside the retry of the write and independent of it; also re-sent when a finished bridge is repeated
        UUID agent2Id = request.secondSession().getAgentId();
        if (agent2Id != null) {
            withRetry("CALL_BRIDGE_COMPLETE", request.newContactId(),
                    () -> notifyAgent2(request, secondCallId, tenantId, agent2Id));
        }
    }

    private boolean writeBridgeOutcomeWithRetry(BridgeRequest request, String secondCallId, UUID tenantId) {
        try {
            if (consultBridgeLock.isRecorded(tenantId, request.newContactId())) {
                return true;
            }
        } catch (RuntimeException e) {
            log.warn("[ContactService] Bridge: brak odczytu znacznika zapisu: newContactId={}, error={}",
                    request.newContactId(), e.getMessage());
        }
        AtomicReference<String> insertedStatus = new AtomicReference<>();
        boolean written = withRetry("zapis przekazania", request.newContactId(), () -> insertedStatus.set(
                inTransaction(() -> writeBridgeOutcome(request, secondCallId, tenantId))));
        if (written) {
            String inserted = insertedStatus.get();
            if (inserted != null && !"ACTIVE".equals(inserted)) {
                publishSuccessorEnd(request.newContactId(), tenantId, inserted);
            }
            try {
                consultBridgeLock.markRecorded(tenantId, request.newContactId());
            } catch (RuntimeException e) {
                log.warn("[ContactService] Bridge: nie zapisano znacznika: newContactId={}, error={}",
                        request.newContactId(), e.getMessage());
            }
            closeSuccessorIfCallEnded(request, secondCallId, tenantId);
        }
        return written;
    }

    private boolean withRetry(String step, UUID newContactId, Runnable action) {
        for (int attempt = 1; attempt <= BRIDGE_RECORD_ATTEMPTS; attempt++) {
            try {
                action.run();
                return true;
            } catch (RuntimeException e) {
                log.error("[ContactService] Bridge: {} - próba {}/{} nieudana: newContactId={}, error={}",
                        step, attempt, BRIDGE_RECORD_ATTEMPTS, newContactId, e.getMessage(), e);
                if (attempt < BRIDGE_RECORD_ATTEMPTS && !backoff(BRIDGE_RETRY_BACKOFF_MS * attempt)) {
                    break;
                }
            }
        }
        return false;
    }

    private static boolean backoff(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** @return status the successor contact was inserted with, or null when this call inserted none */
    private String writeBridgeOutcome(BridgeRequest request, String secondCallId, UUID tenantId) {
        Contact contact = request.contact();
        UUID contactId = contact.getContactId();
        UUID agent2Id = request.secondSession().getAgentId();
        UUID newContactId = request.newContactId();

        String successorStatus = null;
        if (agent2Id != null) {
            if (contactRepository.findById(newContactId, tenantId).isPresent()) {
                return null;
            }
            // Recorded late (manual retry) or after a quick hangup: nothing would ever close an ACTIVE successor
            successorStatus = successorStatus(request, secondCallId);
            createTransferContact(contact, agent2Id, secondCallId, tenantId, newContactId, successorStatus);
        }

        // Zamknij etapy CONSULTING, AGENT i ON_HOLD na oryginalnym kontakcie
        contactEventService.closeConsulting(contactId, tenantId);
        contactEventService.closeAgent(contactId, tenantId);
        contactEventService.closeHold(contactId, tenantId);

        // Zapisz zdarzenie TRANSFER na oryginalnym kontakcie
        Map<String, Object> transferMeta = new HashMap<>();
        transferMeta.put("target_type", "AGENT");
        if (agent2Id != null) {
            transferMeta.put("target_agent_id", agent2Id.toString());
            userService.findAgentByIdAndTenantId(agent2Id, tenantId)
                    .ifPresent(u -> transferMeta.put("target_agent_name",
                            u.getFirstName() + " " + u.getLastName()));
        }
        contactEventService.recordTransfer(
                contactId, tenantId,
                agent2Id != null ? agent2Id.toString() : secondCallId,
                TelephonyAdapter.TransferType.ATTENDED.name(),
                null,
                transferMeta
        );

        if ("ACTIVE".equals(successorStatus)) {
            contactEventService.openAgent(newContactId, tenantId, agent2Id, null);
        }
        return successorStatus;
    }

    /**
     * The status Agent2's contact should have now, from the consultation leg's session (re-read) and the customer's
     * one: TRANSFERRED when Agent2 has passed the call on, COMPLETED when the call is over (or a repeated request
     * finds the leg's session gone), otherwise ACTIVE.
     */
    private String successorStatus(BridgeRequest request, String secondCallId) {
        CallSession second = telephonyAdapter.getSession(secondCallId).orElse(null);
        if (second == null) {
            return request.done() ? "COMPLETED" : "ACTIVE";
        }
        if (second.getStatus() == CallSession.CallStatus.TRANSFERRED) {
            return "TRANSFERRED";
        }
        if (second.getStatus() == CallSession.CallStatus.ENDED) {
            return "COMPLETED";
        }
        String customerCallSid = second.getCustomerCallSid();
        boolean customerGone = customerCallSid != null && telephonyAdapter.getSession(customerCallSid)
                .map(customer -> customer.getStatus() == CallSession.CallStatus.ENDED)
                .orElse(false);
        return customerGone ? "COMPLETED" : "ACTIVE";
    }

    /** The call may end between the check and the commit; no callback could find the successor until then. */
    private void closeSuccessorIfCallEnded(BridgeRequest request, String secondCallId, UUID tenantId) {
        if (request.secondSession().getAgentId() == null) {
            return;
        }
        try {
            String status = successorStatus(request, secondCallId);
            if ("ACTIVE".equals(status)) {
                return;
            }
            UUID newContactId = request.newContactId();
            boolean closed = inTransaction(() -> {
                boolean updated = contactRepository.updateContactStatusIfNotTerminal(
                        newContactId, tenantId, status, Instant.now());
                if (updated) {
                    contactEventService.closeAgent(newContactId, tenantId);
                }
                return updated;
            });
            if (closed) {
                publishSuccessorEnd(newContactId, tenantId, status);
            }
        } catch (RuntimeException e) {
            log.warn("[ContactService] Bridge: nie sprawdzono końca rozmowy: newContactId={}, error={}",
                    request.newContactId(), e.getMessage());
        }
    }

    /** End-of-contact effects of a successor that the bridge itself closed; after commit, never fails the request. */
    private void publishSuccessorEnd(UUID newContactId, UUID tenantId, String status) {
        try {
            publishPostContactEndIfTerminal(newContactId, tenantId, status, Instant.now());
        } catch (RuntimeException e) {
            log.warn("[ContactService] Bridge: nie ogłoszono końca kontaktu: contactId={}, error={}",
                    newContactId, e.getMessage());
        }
    }

    /**
     * Agent2 updates their session.contactId and queueName from this. A duplicate carries the same values, and it
     * is only sent while the successor contact is still ACTIVE, so it cannot reach Agent2's next call.
     */
    private void notifyAgent2(BridgeRequest request, String secondCallId, UUID tenantId, UUID agent2Id) {
        Contact contact = request.contact();
        String queueName = inTransaction(() -> {
            boolean active = contactRepository.findById(request.newContactId(), tenantId)
                    .map(successor -> "ACTIVE".equals(successor.getStatus()))
                    .orElse(false);
            if (!active) {
                return null;
            }
            return contact.getQueueId() != null
                    ? queueService.findQueueEntity(contact.getQueueId(), tenantId)
                            .map(q -> q.getName())
                            .orElse("")
                    : "";
        });
        if (queueName == null) {
            return;
        }
        CallSession second = request.secondSession();
        eventPublisher.publishBridgeComplete(secondCallId, request.newContactId(), tenantId, agent2Id,
                second.getFrom(), second.getTo(), queueName);
    }

    private <T> T inTransaction(Supplier<T> action) {
        return new TransactionTemplate(transactionManager).execute(status -> action.get());
    }

    /**
     * Tworzy nowy kontakt dla agenta docelowego po attended transfer (bridge zakończony).
     *
     * <p>Kopiuje podstawowe dane z oryginalnego kontaktu i powiązuje z SID drugiej nogi.
     *
     * @param original      oryginalny kontakt (klienta)
     * @param agentId       UUID Agent2
     * @param secondCallSid SID drugiej nogi (Twilio CA_... lub mock)
     * @param tenantId      UUID tenanta
     * @return nowo utworzony kontakt Agent2
     */
    private Contact createTransferContact(Contact original, UUID agentId,
                                           String secondCallSid, UUID tenantId, UUID newContactId,
                                           String status) {
        Instant now = Instant.now();
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("sip_call_id", secondCallSid);

        Contact newContact = Contact.builder()
                .contactId(newContactId)
                .tenantId(tenantId)
                .channel(original.getChannel())
                .direction(original.getDirection())
                .remoteAddress(original.getRemoteAddress())
                .status(status)
                .endedAt("ACTIVE".equals(status) ? null : now)
                .agentId(agentId)
                .customerId(original.getCustomerId())
                .queueId(original.getQueueId())
                .startedAt(now)
                .assignedAt(now)
                .queuedAt(now)
                .channelMetadata(metadata)
                .transferredFromContactId(original.getContactId())
                .build();

        contactRepository.insert(newContact);

        log.info("[ContactService] Nowy kontakt dla Agent2 po attended transfer: " +
                 "newContactId={}, agentId={}, secondCallSid={}", newContactId, agentId, secondCallSid);
        return newContact;
    }

    // =========================================================================
    // Cleanup – terminacja błędnych/przeterminowanych kontaktów w kolejce
    // =========================================================================

    @Transactional
    @Override
    public void terminateStaleQueuedContacts(UUID tenantId) {
        Instant threshold = Instant.now().minus(30, ChronoUnit.MINUTES);
        List<Contact> staleContacts = contactRepository.findStaleQueuedContacts(tenantId, threshold);

        if (staleContacts.isEmpty()) {
            log.debug("[ContactService] Brak przeterminowanych kontaktów do zakończenia: tenant={}", tenantId);
            return;
        }

        Instant now = Instant.now();
        int terminated = 0;
        for (Contact contact : staleContacts) {
            // Przeterminowane kontakty QUEUED to klienci którzy się rozłączyli bez obsługi –
            // właściwy status to ABANDONED, a nie ERROR.
            // BE-209: conditional on status still being QUEUED; agent_id untouched. 0 rows = the contact was
            // assigned / completed after the candidate list was read -> nothing to clean up (not an error).
            int updated = contactRepository.abandonIfStillQueued(contact.getContactId(), tenantId,
                    contact.getStartedAt(), contact.getQueuedAt(), now);
            if (updated > 0) {
                terminated++;
            } else {
                log.info("[ContactService] Pominięto kontakt - nie jest już QUEUED: contactId={}, tenant={}",
                        contact.getContactId(), tenantId);
            }
        }

        log.info("[ContactService] Zakończono {} przeterminowanych kontaktów ze statusem ABANDONED: tenant={}",
                terminated, tenantId);
    }

    // =========================================================================
    // Encapsulation pass (pkt 9 wzorca refaktoru domenowego) – metody delegujące
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public Optional<Contact> findContactEntity(UUID contactId, UUID tenantId) {
        return contactRepository.findById(contactId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Contact> findContactsByCustomerId(UUID customerId, UUID tenantId, int page, int size) {
        return contactRepository.findByCustomerId(customerId, tenantId, page, size);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> findCallSidByContactId(UUID contactId, UUID tenantId) {
        return contactRepository.findCallSidByContactId(contactId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findContactIdByCallSid(String callSid, UUID tenantId) {
        return contactRepository.findContactIdByCallSid(callSid, tenantId);
    }

    @Override
    @Transactional
    public void updateConferenceSidInMetadata(String callSid, String conferenceSid, UUID tenantId) {
        UUID skipped = contactRepository.updateConferenceSidInMetadata(callSid, conferenceSid, tenantId);
        if (skipped != null) {
            // BE-374: late StatusCallback for an anonymised contact - skipped, not an error for Twilio.
            // Defence-in-depth only: in production anonymize_customer sets channel_metadata='{}', so a really
            // anonymised contact no longer matches on sip_call_id and ends in the repository's "not found" warning,
            // never here. This counter is therefore not a reliable signal of late conference callbacks.
            GdprSkippedWrite.report(skippedWriteRegistry(), skipped, "contact.conference_sid");
        }
    }

    @Override
    @Transactional
    public void backfillCallSidInMetadata(UUID contactId, String callSid, UUID tenantId) {
        contactRepository.backfillCallSidInMetadata(contactId, callSid, tenantId);
    }

    @Override
    @Transactional
    public Contact insertContact(Contact contact) {
        return contactRepository.insert(contact);
    }

    @Override
    @Transactional
    public AssignmentResult assignQueuedContact(Contact contact, UUID agentId, UUID queueId,
                                                Integer maxAsyncPerAgent) {
        return assign(contact, agentId, queueId, maxAsyncPerAgent, !ContactChannels.isAsync(contact.getChannel()));
    }

    @Override
    @Transactional
    public AssignmentResult assignQueuedContactForTransfer(Contact contact, UUID agentId) {
        return assign(contact, agentId, null, null, false);
    }

    private AssignmentResult assign(Contact contact, UUID agentId, UUID queueId, Integer maxAsyncPerAgent,
                                    boolean exclusiveVoice) {
        AssignmentResult result = contactRepository.assignIfQueued(
                contact.getContactId(), contact.getTenantId(), contact.getStartedAt(), agentId,
                queueId, maxAsyncPerAgent, exclusiveVoice);
        if (result == AssignmentResult.ASSIGNED) {
            contact.setAgentId(agentId);
            contact.setStatus("ASSIGNED");
            contact.setAssignedAt(Instant.now());
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> findAgentIdsWithVoiceLoad(UUID tenantId, Collection<UUID> agentIds) {
        return contactRepository.findAgentIdsWithVoiceLoad(tenantId, agentIds);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasActivePhoneContact(UUID tenantId, UUID agentId) {
        return contactRepository.existsActivePhoneContactByAgent(tenantId, agentId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Long> countOpenAsyncContactsByAgents(UUID tenantId, UUID queueId, List<UUID> agentIds) {
        return contactRepository.countOpenAsyncContactsByAgents(tenantId, queueId, agentIds);
    }

    @Override
    @Transactional
    public boolean markQueuedContactWithoutQueueAsError(Contact contact, Instant endedAt) {
        int updated = contactRepository.markErrorIfQueuedWithoutQueue(
                contact.getContactId(), contact.getTenantId(), contact.getStartedAt(), endedAt);
        if (updated == 0) {
            return false;
        }
        contact.setStatus("ERROR");
        contact.setEndedAt(endedAt);
        return true;
    }

    @Override
    @Transactional
    public boolean completeContactIfOpen(Contact contact, Instant endedAt) {
        int updated = contactRepository.completeIfOpen(
                contact.getContactId(), contact.getTenantId(), contact.getStartedAt(), endedAt);
        if (updated == 0) {
            return false;
        }
        contact.setStatus("COMPLETED");
        contact.setEndedAt(endedAt);
        contact.setUpdatedAt(endedAt);
        requestRoutingPassAfterSlotFreed(contact);
        return true;
    }

    @Override
    @Transactional
    public boolean completeIvrContact(UUID contactId, UUID tenantId, Instant endedAt) {
        if (contactRepository.completeIfInIvr(contactId, tenantId, endedAt) == 0) {
            return false;
        }
        publishPostContactEndIfTerminal(contactId, tenantId, "COMPLETED", endedAt);
        return true;
    }

    @Override
    @Transactional
    public boolean completeIfHandledByBot(UUID contactId, UUID tenantId, Instant endedAt) {
        if (contactRepository.completeIfHandledByBot(contactId, tenantId, endedAt) == 0) {
            return false;
        }
        publishPostContactEndIfTerminal(contactId, tenantId, "COMPLETED", endedAt);
        return true;
    }

    @Override
    @Transactional
    public int updateCampaignContactRecordId(UUID contactId, UUID recordId, UUID tenantId) {
        return contactRepository.updateCampaignContactRecordId(contactId, recordId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Contact> findByCampaignContactRecordId(UUID campaignContactRecordId, UUID tenantId) {
        return contactRepository.findByCampaignContactRecordId(campaignContactRecordId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Contact> findByCallbackId(UUID callbackId, UUID tenantId) {
        return contactRepository.findByCallbackId(callbackId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Contact> findByTransferredFromContactId(UUID transferredFromContactId, UUID tenantId) {
        return contactRepository.findByTransferredFromContactId(transferredFromContactId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Contact> findQueuedContacts(UUID tenantId) {
        return contactRepository.findQueuedContacts(tenantId);
    }

    @Override
    @Transactional
    public void updateContactStatusOnTelephonyEvent(UUID contactId, UUID tenantId, String newStatus, Instant endedAt) {
        contactRepository.updateContactStatusOnTelephonyEvent(contactId, tenantId, newStatus, endedAt);
        publishPostContactEndIfTerminal(contactId, tenantId, newStatus, endedAt);
    }

    @Override
    @Transactional
    public int failOrphanedDialReservations(UUID tenantId, UUID agentId) {
        return contactRepository.failOrphanedDialReservations(tenantId, agentId);
    }

    @Override
    @Transactional
    public boolean updateContactStatusIfNotTerminal(UUID contactId, UUID tenantId, String newStatus, Instant endedAt) {
        boolean updated = contactRepository.updateContactStatusIfNotTerminal(contactId, tenantId, newStatus, endedAt);
        if (updated) {
            publishPostContactEndIfTerminal(contactId, tenantId, newStatus, endedAt);
        }
        return updated;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markContactTransferPending(UUID contactId, UUID tenantId, Instant endedAt) {
        contactRepository.updateContactStatusRequiresNew(contactId, tenantId, "TRANSFERRED", endedAt);
    }

    @Override
    public void confirmContactTransfer(UUID contactId, UUID tenantId, Instant endedAt) {
        publishPostContactEndIfTerminal(contactId, tenantId, "TRANSFERRED", endedAt);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void releaseContactTransferMark(UUID contactId, UUID tenantId, String status, Instant endedAt) {
        if (contactRepository.restoreStatusIfTransferred(contactId, tenantId, status, endedAt) > 0) {
            publishPostContactEndIfTerminal(contactId, tenantId, status, endedAt);
        }
    }

    @Override
    @Transactional
    public int updateQueueId(UUID contactId, UUID tenantId, UUID queueId) {
        return contactRepository.updateQueueId(contactId, tenantId, queueId);
    }

    @Override
    @Transactional
    public boolean updateRecordingUrl(UUID contactId, UUID tenantId, String recordingUrl) {
        return contactRepository.updateRecordingUrl(contactId, tenantId, recordingUrl);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isContactAnonymized(UUID contactId, UUID tenantId) {
        return contactRepository.isAnonymized(contactId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> findRecordingUrl(UUID contactId, UUID tenantId) {
        return contactRepository.findRecordingUrl(contactId, tenantId);
    }

    @Override
    @Transactional
    public void clearRecordingUrl(UUID contactId, UUID tenantId) {
        contactRepository.clearRecordingUrl(contactId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContactRecordingEntry> findExpiredRecordings(UUID tenantId, Instant cutoffTimestamp, int limit) {
        return contactRepository.findExpiredRecordings(tenantId, cutoffTimestamp, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findRecordingUrlsByCustomer(UUID customerId, UUID tenantId) {
        return contactRepository.findRecordingUrlsByCustomer(customerId, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findTenantsWithRecordings() {
        return contactRepository.findTenantsWithRecordings();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Object[]> findAgentReportRows(UUID tenantId, UUID agentId, UUID queueId, String channel,
                                               java.time.LocalDate dateFrom, java.time.LocalDate dateTo,
                                               int offset, int size) {
        return contactRepository.findAgentReportRows(tenantId, agentId, queueId, channel, dateFrom, dateTo, offset, size);
    }

    @Override
    @Transactional(readOnly = true)
    public long countAgentReportRows(UUID tenantId, UUID agentId, UUID queueId, String channel,
                                      java.time.LocalDate dateFrom, java.time.LocalDate dateTo) {
        return contactRepository.countAgentReportRows(tenantId, agentId, queueId, channel, dateFrom, dateTo);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Contact> findByChannelMetadataValue(String key, String value, UUID tenantId) {
        return contactRepository.findByChannelMetadataValue(key, value, tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public double getAvgHandleTimeSeconds(UUID tenantId, UUID queueId) {
        return contactRepository.getAvgHandleTimeSeconds(tenantId, queueId);
    }

    @Override
    @Transactional(readOnly = true)
    public int countWaitingByQueueId(UUID tenantId, UUID queueId) {
        return contactRepository.countWaitingByQueueId(tenantId, queueId);
    }

    @Override
    @Transactional(readOnly = true)
    public double getAvgCurrentWaitSeconds(UUID tenantId) {
        return contactRepository.getAvgCurrentWaitSeconds(tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Contact> findActiveSocialContact(UUID tenantId, String senderExternalId, String channel) {
        return contactRepository.findActiveSocialContact(tenantId, senderExternalId, channel);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActiveSocialContactShared(UUID tenantId, Contact contact) {
        return contactRepository.lockActiveSocialContactShared(tenantId, contact.getContactId(),
                contact.getChannel(), contact.getRemoteAddress(), contact.getStartedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Contact> findAssignedContactForAgent(UUID agentId, UUID tenantId) {
        return contactRepository.findAssignedContactForAgent(agentId, tenantId);
    }

    /** Hard cap of {@code active-contacts} (safety limit, BE-157). */
    static final int ACTIVE_CONTACTS_LIMIT = 20;

    // Kept as String and parsed with Boot's DurationStyle (12h, 30m, PT12H) so the bean also works in plain
    // Spring contexts (integration tests) that have no String -> Duration conversion service.
    // Parsed and validated once (fail-fast) in init(); the field stays settable for tests via setter.
    @Value("${agent.active-contacts.wrap-up-window:12h}")
    private String activeContactsWrapUpWindowSetting = "12h";

    /** How long a COMPLETED PHONE contact without disposition still counts as ACW (BE-157). */
    private Duration activeContactsWrapUpWindow = Duration.ofHours(12);

    @PostConstruct
    void initActiveContactsWrapUpWindow() {
        setActiveContactsWrapUpWindow(activeContactsWrapUpWindowSetting);
    }

    /** Parses and validates the ACW window; rejects unparsable and non-positive values (fail-fast at startup). */
    void setActiveContactsWrapUpWindow(String setting) {
        Duration window;
        try {
            window = DurationStyle.detectAndParse(setting);
        } catch (RuntimeException e) {
            throw new IllegalStateException(
                    "Invalid agent.active-contacts.wrap-up-window: '" + setting + "'", e);
        }
        if (window.isZero() || window.isNegative()) {
            throw new IllegalStateException(
                    "agent.active-contacts.wrap-up-window must be positive, got '" + setting + "'");
        }
        this.activeContactsWrapUpWindow = window;
    }

    /**
     * Deliberately NOT {@code @Transactional}: every repository/service call below runs in its own
     * read-only transaction. A failing name lookup (queue/customer) therefore only rolls back ITS OWN
     * transaction and cannot poison a shared one (a swallowed exception through a transactional proxy would
     * mark an outer transaction rollback-only -> {@code UnexpectedRollbackException} -> 500; PostgreSQL also
     * aborts a transaction after a failed statement). The name fallback in the catch blocks is thus real.
     */
    @Override
    public List<ActiveContactResponse> findActiveContactsForAgent(UUID agentId, UUID tenantId) {
        Instant wrapUpSince = Instant.now().minus(activeContactsWrapUpWindow);
        List<Contact> contacts = contactRepository.findActiveContactsForAgent(
                agentId, tenantId, wrapUpSince, ACTIVE_CONTACTS_LIMIT);
        if (contacts.isEmpty()) {
            return List.of();
        }
        if (contacts.size() >= ACTIVE_CONTACTS_LIMIT) {
            log.warn("[Contact] active-contacts limit ({}) reached: agentId={}, tenantId={} - oldest wrap-up "
                    + "contacts may be omitted (abandoned dispositions?)",
                    ACTIVE_CONTACTS_LIMIT, agentId, tenantId);
        }

        Set<UUID> queueIds = new HashSet<>();
        Set<UUID> customerIds = new HashSet<>();
        for (Contact c : contacts) {
            if (c.getQueueId() != null) {
                queueIds.add(c.getQueueId());
            }
            if (c.getCustomerId() != null) {
                customerIds.add(c.getCustomerId());
            }
        }
        Map<UUID, String> queueNames = lookupQueueNames(tenantId, queueIds);
        Map<UUID, String> customerNames = lookupCustomerNames(tenantId, customerIds);

        List<ActiveContactResponse> result = contacts.stream()
                .map(c -> toActiveContactResponse(c, queueNames, customerNames))
                .toList();
        log.debug("[Contact] findActiveContactsForAgent: agentId={}, tenantId={}, count={}",
                agentId, tenantId, result.size());
        return result;
    }

    /** Not transactional on purpose - see {@link #findActiveContactsForAgent}. */
    @Override
    public String resolveCustomerDisplayName(Contact contact, UUID tenantId) {
        Map<UUID, String> names = contact.getCustomerId() == null
                ? Map.of()
                : lookupCustomerNames(tenantId, Set.of(contact.getCustomerId()));
        return customerDisplayName(contact, names);
    }

    private static String customerDisplayName(Contact contact, Map<UUID, String> customerNames) {
        String name = contact.getCustomerId() == null ? null : customerNames.get(contact.getCustomerId());
        if (name != null && !name.isBlank()) {
            return name;
        }
        return contact.getRemoteAddress();
    }

    private Map<UUID, String> lookupQueueNames(UUID tenantId, Set<UUID> queueIds) {
        if (queueIds.isEmpty()) {
            return Map.of();
        }
        try {
            return queueService.findQueueNamesByIds(tenantId, queueIds);
        } catch (Exception e) {
            log.warn("[Contact] Queue name resolution failed (tenantId={}): {}", tenantId, e.getMessage());
            return Map.of();
        }
    }

    private Map<UUID, String> lookupCustomerNames(UUID tenantId, Set<UUID> customerIds) {
        if (customerIds.isEmpty()) {
            return Map.of();
        }
        try {
            return customerService.findDisplayNamesByIds(tenantId, customerIds);
        } catch (Exception e) {
            log.warn("[Contact] Customer name resolution failed (tenantId={}): {}", tenantId, e.getMessage());
            return Map.of();
        }
    }

    private static ActiveContactResponse toActiveContactResponse(
            Contact c, Map<UUID, String> queueNames, Map<UUID, String> customerNames) {
        ContactPhase phase = switch (c.getStatus() == null ? "" : c.getStatus()) {
            case "ASSIGNED" -> ContactPhase.RINGING;
            case "COMPLETED" -> ContactPhase.WRAP_UP;
            default -> ContactPhase.IN_PROGRESS; // ACTIVE, ON_HOLD
        };
        boolean wrapUp = phase == ContactPhase.WRAP_UP;
        String queueName = c.getQueueId() == null ? "" : queueNames.getOrDefault(c.getQueueId(), "");
        Object subject = c.getChannelMetadata() == null ? null : c.getChannelMetadata().get("subject");
        return new ActiveContactResponse(
                c.getContactId().toString(),
                ContactChannels.toAgentDesktopType(c.getChannel()),
                c.getDirection(),
                c.getStatus(),
                phase,
                c.getAssignedAt(),
                c.getStartedAt(),
                c.getEndedAt(),
                wrapUp ? c.getEndedAt() : null,
                c.getCustomerId() == null ? null : c.getCustomerId().toString(),
                c.getRemoteAddress(),
                customerDisplayName(c, customerNames),
                c.getQueueId() == null ? null : c.getQueueId().toString(),
                queueName,
                subject instanceof String s && !s.isBlank() ? s : null,
                false, // answeredByAgent and answeredByAttemptId are filled in by the API layer (AgentSelfController)
                null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<QueuedContactView> findQueuedContactsForAgentView(UUID tenantId) {
        return contactRepository.findQueuedContactsForAgentView(tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public Object[] findAgentKpiToday(UUID agentId, UUID tenantId, Instant dayStart, Instant dayEnd) {
        return contactRepository.findAgentKpiToday(agentId, tenantId, dayStart, dayEnd);
    }

    @Override
    @Transactional
    public boolean updateNotes(UUID contactId, UUID tenantId, String notes) {
        boolean written = contactRepository.updateNotes(contactId, tenantId, notes);
        if (!written) {
            // BE-374: a system path (plugin) must not bring personal data back to an anonymised contact; skipped, not failed.
            GdprSkippedWrite.report(skippedWriteRegistry(), contactId, "contact.notes");
        }
        return written;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> findTranscriptionContent(UUID contactId, UUID tenantId) {
        // Only the newest one first (LIMIT 1): the rest is read when it is a bot conversation
        Optional<String> newest = contactTranscriptionRepository.findContentByContactId(contactId, tenantId);
        if (newest.isEmpty() || !TranscriptFormat.isBotTranscript(newest.get())) {
            // The transcript of a recording is read as before: the newest one (BE-339 does not change it)
            return newest;
        }
        List<TranscriptionRow> rows = contactTranscriptionRepository.findAllByContactId(contactId, tenantId);
        // Bot conversations (BE-339): a call may have several, dated by the start of their session, so they are all
        // read, in that order; a reprocessed or redelivered one is stored once.
        Set<String> seen = new HashSet<>();
        return Optional.of(rows.stream()
                .map(TranscriptionRow::content)
                .filter(TranscriptFormat::isBotTranscript)
                .filter(seen::add)
                .collect(Collectors.joining(BOT_TRANSCRIPT_SEPARATOR)));
    }

    @Override
    @Transactional
    public boolean saveTranscription(UUID contactId, UUID tenantId, String content, String language) {
        return contactTranscriptionRepository.save(contactId, tenantId, content, language);
    }

    @Override
    @Transactional
    public boolean saveTranscriptionIfAbsent(UUID contactId, UUID tenantId, String content, String language,
                                             Instant createdAt) {
        return contactTranscriptionRepository.saveIfAbsent(contactId, tenantId, content, language, createdAt);
    }

    @Override
    @Transactional
    public void saveAiSummary(ContactAiSummary aiSummary) {
        contactAiSummaryRepository.save(aiSummary);
    }

    // =========================================================================
    // BE-113: Retencja – usuwanie batchowane (EPIC-29)
    // =========================================================================

    @Override
    public List<UUID> purgeContactsOlderThan(UUID tenantId, Instant cutoff, int batchSize) {
        return contactRepository.deleteBatchOlderThan(tenantId, cutoff, batchSize);
    }

    // =========================================================================
    // BE-126: Retencja – usuwanie kontaktów WRAZ z wiadomościami (EPIC-30, flaga
    // retention.purge.delete-messages=true)
    // =========================================================================

    @Override
    public List<ContactPurgeCandidate> findContactIdsOlderThan(
            UUID tenantId, Instant cutoff, ContactPurgeCandidate cursor, int batchSize) {
        return contactRepository.findContactIdsOlderThan(tenantId, cutoff, cursor, batchSize);
    }

    @Override
    public Set<UUID> deleteContacts(UUID tenantId, List<UUID> ids) {
        return contactRepository.deleteContacts(tenantId, ids);
    }

    @Override
    public int purgeTranscriptionsOlderThan(UUID tenantId, Instant cutoff, int batchSize) {
        return contactTranscriptionRepository.deleteBatchOlderThan(tenantId, cutoff, batchSize);
    }

    @Override
    public int purgeAiSummariesOlderThan(UUID tenantId, Instant cutoff, int batchSize) {
        return contactAiSummaryRepository.deleteBatchOlderThan(tenantId, cutoff, batchSize);
    }

    // =========================================================================
    // AdminMetrics: agregacje per tenant dla SUPER_ADMIN
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public long countActiveContactsByTenantId(UUID tenantId) {
        return contactRepository.countActiveContactsByTenantId(tenantId);
    }

    @Override
    @Transactional(readOnly = true)
    public Object[] getDailyContactAggregate(UUID tenantId, java.time.LocalDate date) {
        return contactRepository.getDailyContactAggregate(tenantId, date);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Object[]> getContactCountsByChannelInRange(
            UUID tenantId, java.time.LocalDate fromDate, java.time.LocalDate toDate) {
        return contactRepository.getContactCountsByChannelInRange(tenantId, fromDate, toDate);
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    /**
     * BE-209: a conditional write matched 0 rows. Re-reads the contact to tell "gone" (404, as before) from
     * "changed concurrently" (409 - the caller's decision was based on a stale state; retrying is safe).
     */
    private RuntimeException staleContactWrite(Contact snapshot, String notFoundMessage) {
        return contactRepository.findById(snapshot.getContactId(), snapshot.getTenantId())
                .<RuntimeException>map(current -> new ConflictException(
                        "Kontakt został zmieniony równolegle, spróbuj ponownie: " + snapshot.getContactId()))
                .orElseGet(() -> new EntityNotFoundException(notFoundMessage));
    }

    /**
     * BE-160: after a release an async contact legitimately sits in QUEUED with no agent, so the generic
     * "agentId != null && != caller" ownership checks no longer protect it. An AGENT caller must not
     * touch such a contact (it is no longer theirs); SUPERVISOR/ADMIN keep their behaviour.
     */
    private void rejectAgentOnUnownedQueuedAsync(Contact contact, boolean isAgent) {
        if (isAgent && contact.getAgentId() == null && "QUEUED".equals(contact.getStatus())
                && ContactChannels.isAsync(contact.getChannel())) {
            throw new InvalidOperationException(
                    "Kontakt czeka w kolejce i nie jest już przypisany do agenta: " + contact.getContactId());
        }
    }

    /** Null when no registry is configured (also when a bare unit-test context supplied no provider). */
    private MeterRegistry skippedWriteRegistry() {
        return meterRegistry == null ? null : meterRegistry.getIfAvailable();
    }

    private Contact findContactOrThrow(UUID contactId, UUID tenantId) {
        return contactRepository.findById(contactId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Kontakt nie istnieje lub nie należy do tego tenanta: " + contactId));
    }

    private void publishPostContactEndIfTerminal(UUID contactId, UUID tenantId, String newStatus, Instant occurredAt) {
        if (!TERMINAL_CONTACT_STATUSES.contains(newStatus)) {
            return;
        }
        extensionPointPublisher.publishPostContactEnd(tenantId, new ContactEvent(
                contactId, null, "POST_CONTACT_END",
                occurredAt != null ? occurredAt : Instant.now()));
    }
}
