package com.contactcenter.api.contact;

import com.contactcenter.api.PagedResponse;
import com.contactcenter.api.contact.dto.ContactFilterParams;
import com.contactcenter.api.contact.dto.ContactRecordingUrlResponse;
import com.contactcenter.api.contact.dto.ContactResponse;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse;
import com.contactcenter.api.contact.dto.CreateContactRequest;
import com.contactcenter.api.contact.dto.DispositionRequest;
import com.contactcenter.api.contact.dto.UpdateContactRequest;
import com.contactcenter.api.dialer.dto.CreateInboundCallbackRequest;
import com.contactcenter.api.dialer.dto.ScheduledCallbackResponse;
import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactChannels;
import com.contactcenter.domain.contact.ContactAccessPolicy;
import com.contactcenter.domain.campaign.ScheduledCallback;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.campaign.ScheduledCallbackService;
import com.contactcenter.domain.disposition.CustomDispositionService;
import com.contactcenter.domain.disposition.dto.AvailableDispositionDto;
import com.contactcenter.domain.contact.AiSummaryService;
import com.contactcenter.security.TenantContext;
import org.springframework.security.access.AccessDeniedException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.contactcenter.api.contact.dto.AiSummaryResponse;
import com.contactcenter.api.contact.dto.ContactEventResponse;
import com.contactcenter.api.contact.dto.EmailPreviewResponse;
import com.contactcenter.api.contact.dto.RelatedItem;

import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Kontroler REST zarządzający historią kontaktów.
 *
 * <p>Implementuje BE-027: Contact API – zapis i odczyt historii kontaktów.
 *
 * <p>Endpointy:
 * <ul>
 *   <li>GET    /api/contacts                         – lista kontaktów (paginacja + filtry)</li>
 *   <li>GET    /api/contacts/{id}                    – szczegóły kontaktu</li>
 *   <li>POST   /api/contacts                         – tworzenie kontaktu</li>
 *   <li>PATCH  /api/contacts/{id}                    – aktualizacja kontaktu</li>
 *   <li>PATCH  /api/contacts/{id}/disposition        – ustawienie disposition code</li>
 *   <li>GET    /api/contacts/customer/{customerId}   – historia klienta (FE-019)</li>
 * </ul>
 *
 * <p>Uprawnienia:
 * <ul>
 *   <li>AGENT – tworzy kontakty, aktualizuje własne, ustawia disposition na własnych</li>
 *   <li>SUPERVISOR/ADMIN – pełen CRUD, filtrowanie po dowolnym agencie</li>
 * </ul>
 *
 * <p>TenantId i userId pobierane z {@link TenantContext} ustawionego przez {@code TenantFilter}.
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/contacts")
@RequiredArgsConstructor
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Contact History",
     description = "Zarządzanie historią kontaktów – tworzenie, aktualizacja, paginacja, historia klienta")
public class ContactController {

    private final ContactService contactService;
    private final ScheduledCallbackService scheduledCallbackService;
    private final AiSummaryService aiSummaryService;
    private final CustomDispositionService customDispositionService;

    /**
     * Sprawdza czy zalogowany użytkownik ma rolę AGENT.
     *
     * <p>Wyciągnięte do metody pomocniczej zamiast powielać blok inline –
     * jeden punkt zmiany gdy format roli w TenantContext ulegnie zmianie.
     * Obsługuje oba warianty: "ROLE_AGENT" (Spring Security prefix) i "AGENT" (raw).
     */
    private boolean currentUserIsAgent() {
        return ContactAccessPolicy.isAgentRole(TenantContext.getUserRole());
    }

    /**
     * Parsuje identyfikator kontaktu z path variable.
     *
     * <p>Akceptuje dwa formaty:
     * <ul>
     *   <li>UUID – standardowy identyfikator kontaktu w produkcji.</li>
     *   <li>Dowolny string niebędący UUID (np. {@code mock-1}) – używany w środowisku dev
     *       gdy frontend otrzymuje callId z MockTelephonyAdapter jako contactId przez WebSocket.
     *       W takim przypadku rzuca {@link jakarta.persistence.EntityNotFoundException},
     *       który jest mapowany na HTTP 422 przez {@link GlobalExceptionHandler}.</li>
     * </ul>
     *
     * @param id surowy identyfikator z path variable
     * @return sparsowany UUID
     * @throws jakarta.persistence.EntityNotFoundException gdy id nie jest poprawnym UUID
     *         (np. mock-1 w środowisku dev) – zwrócone jako HTTP 422 z czytelnym komunikatem
     */
    private UUID parseContactId(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            log.warn("[ContactController] Niepoprawny format contact ID: '{}' – " +
                     "oczekiwano UUID. W trybie dev contactId może być callId (np. mock-1) " +
                     "zamiast UUID z tabeli contact.", id);
            throw new jakarta.persistence.EntityNotFoundException(
                    "Kontakt nie istnieje: podany identyfikator '" + id + "' nie jest poprawnym UUID. " +
                    "W środowisku dev kontakt musi zostać najpierw utworzony przez POST /api/contacts.");
        }
    }

    private UUID parseMessageId(String messageId) {
        try {
            return UUID.fromString(messageId);
        } catch (IllegalArgumentException e) {
            throw new jakarta.persistence.EntityNotFoundException(
                    "Wiadomość nie istnieje: podany identyfikator nie jest poprawnym UUID.");
        }
    }

    // =========================================================================
    // Lista kontaktów z paginacją i filtrami
    // =========================================================================

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Lista kontaktów",
        description = "Zwraca paginowaną listę kontaktów z opcjonalnymi filtrami. " +
                      "AGENT widzi tylko własne kontakty (filtr agentId wymuszony). " +
                      "SUPERVISOR/ADMIN mogą filtrować po dowolnym agencie lub widzieć wszystkie.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Lista kontaktów"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji parametrów"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień")
        }
    )
    public ResponseEntity<PagedResponse<ContactResponse>> listContacts(
            @Parameter(description = "Filtr po ID agenta (null = wszystkie; wymuszony dla AGENT)")
            @RequestParam(required = false) UUID agentId,

            @Parameter(description = "Filtr po ID klienta")
            @RequestParam(required = false) UUID customerId,

            @Parameter(description = "Filtr po statusie: QUEUED, ACTIVE, ON_HOLD, COMPLETED, ABANDONED, TRANSFERRED")
            @Pattern(regexp = "QUEUED|ACTIVE|ON_HOLD|COMPLETED|ABANDONED|TRANSFERRED",
                     message = "status musi być jednym z: QUEUED, ACTIVE, ON_HOLD, COMPLETED, ABANDONED, TRANSFERRED")
            @RequestParam(required = false) String status,

            @Parameter(description = "Filtr po kanale: " + ContactChannels.FILTER_VALUES_DESCRIPTION)
            @Pattern(regexp = ContactChannels.FILTER_REGEX,
                     message = "channel musi być jednym z: " + ContactChannels.FILTER_VALUES_DESCRIPTION)
            @RequestParam(required = false) String channel,

            @Parameter(description = "Filtr od daty started_at (format YYYY-MM-DD, np. 2026-04-01)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,

            @Parameter(description = "Filtr do daty started_at (format YYYY-MM-DD, włącznie)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,

            @Parameter(description = "Filtr po ID kolejki (UUID)")
            @Size(max = 36, message = "queueId nie może przekraczać 36 znaków")
            @RequestParam(required = false) String queueId,

            @Parameter(description = "Filtr po ID kampanii (UUID)")
            @Size(max = 36, message = "campaignId nie może przekraczać 36 znaków")
            @RequestParam(required = false) String campaignId,

            @Parameter(description = "Filtr po numerze telefonu (częściowe dopasowanie, case-insensitive)")
            @RequestParam(required = false) String remoteAddress,

            @Parameter(description = "Minimalna długość rozmowy w sekundach (włącznie)")
            @Min(value = 0, message = "durationMin nie może być ujemny")
            @RequestParam(required = false) Integer durationMin,

            @Parameter(description = "Maksymalna długość rozmowy w sekundach (włącznie)")
            @Min(value = 0, message = "durationMax nie może być ujemny")
            @RequestParam(required = false) Integer durationMax,

            @Parameter(description = "Numer strony (0-based)")
            @RequestParam(defaultValue = "0") int page,

            @Parameter(description = "Rozmiar strony (max 100)")
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();

        ContactFilterParams params = new ContactFilterParams(
                agentId, customerId, status, channel, dateFrom, dateTo,
                queueId, campaignId, remoteAddress, durationMin, durationMax,
                page, size);

        log.debug("[ContactController] Lista kontaktów: tenant={}, isAgent={}", tenantId, isAgent);

        PagedResponse<ContactResponse> response = contactService.listContacts(params, tenantId, userId, isAgent);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Szczegóły kontaktu
    // =========================================================================

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Szczegóły kontaktu",
        description = "Zwraca pełne dane kontaktu. Kontakt musi należeć do tenanta zalogowanego użytkownika.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Dane kontaktu"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje")
        }
    )
    public ResponseEntity<ContactResponse> getContact(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();
        log.debug("[ContactController] Szczegóły kontaktu: contactId={}, tenant={}", contactId, tenantId);
        ContactResponse response = contactService.getContact(contactId, tenantId, userId, isAgent);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Tworzenie kontaktu
    // =========================================================================

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Utwórz kontakt",
        description = "Tworzy nowy kontakt (np. przy odbieraniu połączenia przez agenta). " +
                      "Kontakt inicjowany ze statusem QUEUED.",
        responses = {
            @ApiResponse(responseCode = "201", description = "Kontakt utworzony"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień")
        }
    )
    public ResponseEntity<ContactResponse> createContact(
            @Valid @RequestBody CreateContactRequest request
    ) {
        UUID tenantId = TenantContext.getTenantId();
        log.debug("[ContactController] Tworzenie kontaktu: tenant={}, channel={}", tenantId, request.channel());

        // BE-316: an agent may create a contact for themselves or without an agent, never for somebody else
        ContactAccessPolicy.requireNoAgentChange(
                TenantContext.getUserId(), request.agentId(), currentUserIsAgent());
        // BE-361: channel_metadata identifies telephony calls (sip_call_id), an agent never writes it
        ContactAccessPolicy.requireNoChannelMetadataWrite(request.channelMetadata(), currentUserIsAgent());

        ContactResponse response = contactService.createContact(request, tenantId);

        URI location = ServletUriComponentsBuilder
                .fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.contactId())
                .toUri();

        return ResponseEntity.created(location).body(response);
    }

    // =========================================================================
    // Aktualizacja kontaktu
    // =========================================================================

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Aktualizuj kontakt",
        description = "Aktualizuje kontakt (PATCH semantics). Pola null są ignorowane. " +
                      "AGENT może aktualizować tylko kontakty, w których jest przypisanym agentem. " +
                      "SUPERVISOR/ADMIN mogą aktualizować dowolny kontakt.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Kontakt zaktualizowany"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "409", description = "AGENT próbuje zaktualizować cudzy kontakt, albo kontakt został zanonimizowany a żądanie zapisuje dane osobowe (remoteAddress / channelMetadata) - pole error=CONTACT_ANONYMIZED; żądanie jest odrzucane w całości, także zmiana statusu (BE-374)")
        }
    )
    public ResponseEntity<ContactResponse> updateContact(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id,
            @Valid @RequestBody UpdateContactRequest request
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();

        log.debug("[ContactController] Aktualizacja kontaktu: contactId={}, tenant={}", contactId, tenantId);

        ContactResponse response = contactService.updateContact(contactId, request, tenantId, userId, isAgent);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Ustawianie disposition code
    // =========================================================================

    @PatchMapping("/{id}/disposition")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Ustaw disposition code",
        description = "Ustawia kod wyniku kontaktu po jego zakończeniu (wrap-up). " +
                      "Kontakt musi być w statusie ON_HOLD, COMPLETED lub ABANDONED. " +
                      "AGENT może ustawiać disposition tylko na własnych kontaktach.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Disposition ustawiony"),
            @ApiResponse(responseCode = "400", description = "Błąd walidacji"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "409", description = "Kontakt jest aktywny lub cudzy (dla AGENT), albo kontakt został zanonimizowany a żądanie niesie niepustą notatkę - pole error=CONTACT_ANONYMIZED; disposition bez notatki (null lub pusta) jest dozwolona (BE-374)")
        }
    )
    public ResponseEntity<ContactResponse> setDisposition(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id,
            @Valid @RequestBody DispositionRequest request
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();

        log.debug("[ContactController] Disposition: contactId={}, tenant={}, code={}",
                contactId, tenantId, request.dispositionCode());

        ContactResponse response = contactService.setDisposition(contactId, request, tenantId, userId, isAgent);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Historia kontaktów klienta
    // =========================================================================

    @GetMapping("/customer/{customerId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Historia kontaktów klienta",
        description = "Zwraca paginowaną historię wszystkich kontaktów klienta. " +
                      "Używane przez panel profilu klienta (FE-019). " +
                      "Posortowane od najnowszych. Dostępne dla wszystkich ról.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Historia kontaktów klienta"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień")
        }
    )
    public ResponseEntity<PagedResponse<ContactResponse>> getCustomerHistory(
            @Parameter(description = "UUID klienta", required = true)
            @PathVariable UUID customerId,

            @Parameter(description = "Numer strony (0-based)")
            @RequestParam(defaultValue = "0") int page,

            @Parameter(description = "Rozmiar strony (max 100)")
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID tenantId = TenantContext.getTenantId();
        log.debug("[ContactController] Historia klienta: customerId={}, tenant={}", customerId, tenantId);

        PagedResponse<ContactResponse> response = contactService.getCustomerHistory(
                customerId, tenantId, page, size);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Presigned URL do nagrania kontaktu (BE-037)
    // =========================================================================

    @GetMapping("/{id}/recording")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Pobierz presigned URL nagrania kontaktu",
        description = "Generuje jednorazowy presigned URL do pobrania/odtworzenia nagrania kontaktu. " +
                      "URL jest ważny przez 15 minut od wygenerowania. " +
                      "AGENT może pobierać nagrania tylko własnych kontaktów. " +
                      "SUPERVISOR i ADMIN mają dostęp do nagrań wszystkich kontaktów tenanta.",
        parameters = {
            @Parameter(
                name = "id",
                description = "UUID kontaktu",
                required = true,
                example = "22222222-2222-2222-2222-222222222222"
            )
        },
        responses = {
            @ApiResponse(responseCode = "200", description = "Presigned URL wygenerowany pomyślnie"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "404",
                         description = "Kontakt nie istnieje lub nie posiada nagrania"),
            @ApiResponse(responseCode = "409",
                         description = "AGENT próbuje pobrać nagranie cudzego kontaktu"),
            @ApiResponse(responseCode = "503",
                         description = "Usługa MinIO/S3 jest niedostępna")
        }
    )
    public ResponseEntity<ContactRecordingUrlResponse> getRecordingUrl(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();

        log.debug("[ContactController] Żądanie nagrania: contactId={}, tenant={}, isAgent={}",
                contactId, tenantId, isAgent);

        ContactRecordingUrlResponse response = contactService.getRecordingUrl(
                contactId, tenantId, userId, isAgent);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Historia etapów kontaktu (BE-073)
    // =========================================================================

    @GetMapping("/{id}/events")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
            summary = "Get contact event history",
            description = "Returns the ordered list of lifecycle stages for a contact (IVR, QUEUE, AGENT, ON_HOLD, etc.).",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Event history (may be empty)"),
                    @ApiResponse(responseCode = "404", description = "Contact not found"),
                    @ApiResponse(responseCode = "409", description = "Agent accessing another agent's contact")
            }
    )
    public ResponseEntity<List<ContactEventResponse>> getContactEvents(
            @Parameter(description = "Contact UUID", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();
        log.debug("[ContactController] Historia etapów: contactId={}, tenant={}", contactId, tenantId);
        List<ContactEventResponse> events = contactService.getContactEvents(contactId, tenantId, userId, isAgent);
        return ResponseEntity.ok(events);
    }

    // =========================================================================
    // Transcripts (BE-313)
    // =========================================================================

    @GetMapping("/{id}/transcriptions")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
            summary = "Get all transcripts of a contact",
            description = "Returns the transcripts of the contact, oldest first: the conversation with the voicebot "
                          + "(speakers BOT and CUSTOMER) and the transcript of the recording (one segment without a "
                          + "speaker). An AGENT may read only contacts assigned to them; a contact without an agent "
                          + "is readable by SUPERVISOR and ADMIN only.",
            responses = {
                    @ApiResponse(responseCode = "200", description = "Transcripts (may be empty)"),
                    @ApiResponse(responseCode = "401", description = "Not authenticated"),
                    @ApiResponse(responseCode = "403", description = "Role not allowed"),
                    @ApiResponse(responseCode = "404", description = "Contact not found"),
                    @ApiResponse(responseCode = "409", description = "Contact is not assigned to this agent")
            }
    )
    public ResponseEntity<List<ContactTranscriptionResponse>> getContactTranscriptions(
            @Parameter(description = "Contact UUID", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();
        log.debug("[ContactController] Transcripts: contactId={}, tenant={}, isAgent={}", contactId, tenantId, isAgent);
        return ResponseEntity.ok(contactService.getTranscriptions(contactId, tenantId, userId, isAgent));
    }

    // =========================================================================
    // Podgląd treści wiadomości email kontaktu
    // =========================================================================

    @GetMapping("/{id}/email-preview")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Podgląd całej rozmowy e-mail kontaktu",
        description = "Zwraca WSZYSTKIE wiadomości e-mail kontaktu (nagłówki, treść HTML/text, załączniki) " +
                      "w kolejności chronologicznej (najstarsza pierwsza), max 100 najnowszych (pole truncated). " +
                      "Każda wiadomość ma flagę emlAvailable - własne archiwum EML pobierane przez " +
                      "GET /api/contacts/{id}/email-messages/{messageId}/eml. " +
                      "Kontakt musi być kanałem EMAIL, w przeciwnym razie HTTP 400. " +
                      "AGENT może przeglądać tylko własne kontakty (jak /recording); SUPERVISOR i ADMIN - wszystkie.",
        parameters = {
            @Parameter(
                name = "id",
                description = "UUID kontaktu",
                required = true,
                example = "33333333-3333-3333-3333-333333333333"
            )
        },
        responses = {
            @ApiResponse(responseCode = "200", description = "Podgląd rozmowy e-mail"),
            @ApiResponse(responseCode = "400", description = "Kontakt nie jest kanałem EMAIL"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje lub brak wiadomości email"),
            @ApiResponse(responseCode = "409", description = "AGENT próbuje podejrzeć cudzy kontakt")
        }
    )
    public ResponseEntity<EmailPreviewResponse> getEmailPreview(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();

        log.debug("[ContactController] Podgląd email: contactId={}, tenant={}, isAgent={}",
                contactId, tenantId, isAgent);

        EmailPreviewResponse response = contactService.getEmailPreview(contactId, tenantId, userId, isAgent);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Presigned URL do archiwum EML jednej wiadomości kontaktu
    // =========================================================================

    @GetMapping("/{id}/email-messages/{messageId}/eml")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Pobierz presigned URL archiwum EML jednej wiadomości",
        description = "Generuje presigned URL (ważny 15 minut) do pliku EML (message/rfc822) wskazanej wiadomości " +
                      "kontaktu EMAIL. Wiadomość musi należeć do kontaktu i tenanta. " +
                      "AGENT może pobierać EML tylko własnych kontaktów.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Presigned URL wygenerowany pomyślnie"),
            @ApiResponse(responseCode = "400", description = "Kontakt nie jest kanałem EMAIL"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "404",
                         description = "Kontakt nie istnieje, wiadomość nie istnieje/nie należy do kontaktu albo nie ma EML"),
            @ApiResponse(responseCode = "409", description = "AGENT próbuje pobrać EML cudzego kontaktu"),
            @ApiResponse(responseCode = "503", description = "Usługa MinIO/S3 jest niedostępna")
        }
    )
    public ResponseEntity<ContactRecordingUrlResponse> getEmailMessageEml(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id,
            @Parameter(description = "UUID wiadomości e-mail", required = true)
            @PathVariable String messageId
    ) {
        UUID contactId = parseContactId(id);
        UUID parsedMessageId = parseMessageId(messageId);
        UUID tenantId = TenantContext.getTenantId();
        UUID userId = TenantContext.getUserId();
        boolean isAgent = currentUserIsAgent();

        log.debug("[ContactController] EML wiadomości: contactId={}, messageId={}, tenant={}, isAgent={}",
                contactId, parsedMessageId, tenantId, isAgent);

        return ResponseEntity.ok(contactService.getEmailMessageEmlUrl(
                contactId, parsedMessageId, tenantId, userId, isAgent));
    }

    // =========================================================================
    // Oddzwonienie z rozmowy przychodzącej (BE-040)
    // =========================================================================

    @PostMapping("/{contactId}/callback")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Zaplanuj oddzwonienie z rozmowy",
        description = "Tworzy zaplanowane oddzwonienie powiązane z kontaktem. " +
                      "sourceType ustawiany automatycznie na podstawie kierunku rozmowy: " +
                      "INBOUND_CALLBACK (rozmowa przychodząca) lub OUTBOUND_CALLBACK (wychodząca). " +
                      "Dla roli AGENT dozwolone tylko dla własnej rozmowy.",
        responses = {
            @ApiResponse(responseCode = "201", description = "Callback zaplanowany"),
            @ApiResponse(responseCode = "403", description = "AGENT – cudza rozmowa"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "422", description = "scheduledAt w przeszłości")
        }
    )
    public ResponseEntity<ScheduledCallbackResponse> createInboundCallback(
            @Parameter(description = "UUID kontaktu") @PathVariable UUID contactId,
            @Valid @RequestBody CreateInboundCallbackRequest request
    ) {
        UUID tenantId = TenantContext.getTenantId();
        UUID jwtAgentId = TenantContext.getUserId();
        String role = TenantContext.getUserRole();

        Contact contact = contactService.findContactEntity(contactId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Kontakt nie istnieje: " + contactId));

        if ("AGENT".equals(role) && contact.getAgentId() != null
                && !contact.getAgentId().equals(jwtAgentId)) {
            throw new AccessDeniedException("Agent może planować oddzwonienie tylko z własnej rozmowy");
        }

        UUID effectiveAgentId = "AGENT".equals(role) ? jwtAgentId
                : (request.agentId() != null ? request.agentId() : jwtAgentId);

        String sourceType = "OUTBOUND".equalsIgnoreCase(contact.getDirection())
                ? "OUTBOUND_CALLBACK"
                : "INBOUND_CALLBACK";

        ScheduledCallback callback = ScheduledCallback.builder()
                .tenantId(tenantId)
                .agentId(effectiveAgentId)
                .phone(request.phone())
                .firstName(request.firstName())
                .lastName(request.lastName())
                .scheduledAt(request.scheduledAt())
                .notes(request.notes())
                .sourceType(sourceType)
                .originContactId(contactId)
                .status("PENDING")
                .build();

        ScheduledCallback saved = scheduledCallbackService.saveCallback(callback);

        log.info("[ContactController] Callback zaplanowany: callbackId={}, contactId={}, sourceType={}, tenant={}",
                saved.getCallbackId(), contactId, sourceType, tenantId);

        URI location = URI.create("/api/dialer/callbacks/" + saved.getCallbackId());
        return ResponseEntity.created(location).body(ScheduledCallbackResponse.from(saved));
    }

    // =========================================================================
    // Powiązane kontakty przez callback
    // =========================================================================

    /**
     * Zwraca listę kontaktów powiązanych z danym kontaktem przez callback.
     *
     * <p>Powiązania są dwukierunkowe:
     * <ul>
     *   <li><strong>PARENT</strong> – ten kontakt ma ustawiony {@code callback_id};
     *       szukamy kontaktu źródłowego, z którego callback powstał
     *       (callback.origin_contact_id → kontakt PARENT).</li>
     *   <li><strong>CHILD</strong> – ten kontakt jest kontaktem źródłowym jakiegoś callbacku
     *       (callback.origin_contact_id = contactId); zwracamy kontakty realizacji
     *       tych callbacków (contact.callback_id = callback.callbackId).</li>
     * </ul>
     *
     * <p>Uprawnienia: ADMIN/SUPERVISOR/AGENT – AGENT dostaje 200 z pustą listą
     * jeśli kontakt nie należy do niego (poglądowy widok pomocniczy).
     *
     * @param id UUID kontaktu (path variable)
     * @return lista powiązanych kontaktów z typem powiązania (PARENT/CHILD)
     */
    @GetMapping("/{id}/related")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Powiązane kontakty i callbacki",
        description = "Zwraca listę elementów powiązanych z danym kontaktem przez scheduled_callback. " +
                      "Każdy element ma itemType (CONTACT lub CALLBACK) i relationType (PARENT lub CHILD). " +
                      "PARENT = kontakt źródłowy (ten kontakt powstał z callbacku zaplanowanego przez inny kontakt). " +
                      "CHILD = callback zaplanowany z tego kontaktu oraz kontakty jego realizacji.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Lista powiązanych elementów (może być pusta)"),
            @ApiResponse(responseCode = "401", description = "Brak uwierzytelnienia"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje")
        }
    )
    public ResponseEntity<List<RelatedItem>> getRelatedContacts(
            @PathVariable String id) {

        UUID tenantId = TenantContext.getTenantId();
        UUID contactId = parseContactId(id);

        Contact contact = contactService.findContactEntity(contactId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Kontakt nie istnieje: " + contactId));

        // BE-315: as documented above, an agent gets an empty list for a contact that is not theirs
        if (currentUserIsAgent() && !ContactAccessPolicy.isOwner(contact, TenantContext.getUserId())) {
            return ResponseEntity.ok(List.of());
        }

        List<RelatedItem> related = new ArrayList<>();

        // --- Kierunek A: ten kontakt ma callback_id (jest "dzieckiem" realizacji callbacku) ---
        // Szukamy callbacku i przez niego kontaktu źródłowego (origin_contact_id)
        if (contact.getCallbackId() != null) {
            scheduledCallbackService.findCallbackEntity(contact.getCallbackId(), tenantId)
                    .ifPresent(callback -> {
                        if (callback.getOriginContactId() != null) {
                            contactService.findContactEntity(callback.getOriginContactId(), tenantId)
                                    .ifPresent(parent -> related.add(RelatedItem.ofContact(
                                            parent.getContactId(),
                                            parent.getStartedAt(),
                                            parent.getChannel(),
                                            parent.getDirection(),
                                            parent.getStatus(),
                                            parent.getRemoteAddress(),
                                            "PARENT"
                                    )));
                        }
                    });
        }

        // --- Kierunek B: ten kontakt jest origin_contact_id jakiegoś callbacku ---
        // Pobieramy wszystkie callbacki zaplanowane z tego kontaktu.
        // Dla każdego callbacku: dodajemy sam callback jako CHILD (typ CALLBACK),
        // a następnie szukamy kontaktów realizacji (contact.callback_id = callback.callbackId)
        // i dodajemy je jako CHILD (typ CONTACT).
        List<ScheduledCallback> originCallbacks =
                scheduledCallbackService.findCallbacksByOriginContactId(contactId, tenantId);

        for (ScheduledCallback callback : originCallbacks) {
            // Dodaj sam callback jako element CHILD
            related.add(RelatedItem.ofCallback(
                    callback.getCallbackId(),
                    callback.getScheduledAt(),
                    callback.getStatus(),
                    callback.getPhone(),
                    callback.getFirstName(),
                    callback.getLastName(),
                    "CHILD"
            ));

            // Dodaj kontakty realizacji tego callbacku (jeśli dialer już go obsłużył)
            List<Contact> childContacts =
                    contactService.findByCallbackId(callback.getCallbackId(), tenantId);
            for (Contact child : childContacts) {
                related.add(RelatedItem.ofContact(
                        child.getContactId(),
                        child.getStartedAt(),
                        child.getChannel(),
                        child.getDirection(),
                        child.getStatus(),
                        child.getRemoteAddress(),
                        "CHILD"
                ));
            }
        }

        // --- Kierunek C: EMAIL OUTBOUND z inboundContactId → szukamy kontaktu macierzystego (PARENT) ---
        // Kontakt OUTBOUND EMAIL zawiera w channelMetadata klucz "inboundContactId" wskazujący
        // na kontakt INBOUND, w odpowiedzi na który wysłano wiadomość.
        if ("EMAIL".equals(contact.getChannel()) && "OUTBOUND".equals(contact.getDirection())) {
            Object inboundIdObj = contact.getChannelMetadata().get("inboundContactId");
            if (inboundIdObj instanceof String inboundIdStr && !inboundIdStr.isBlank()) {
                try {
                    UUID inboundContactId = UUID.fromString(inboundIdStr);
                    contactService.findContactEntity(inboundContactId, tenantId)
                            .ifPresent(parent -> related.add(RelatedItem.ofContact(
                                    parent.getContactId(),
                                    parent.getStartedAt(),
                                    parent.getChannel(),
                                    parent.getDirection(),
                                    parent.getStatus(),
                                    parent.getRemoteAddress(),
                                    "PARENT"
                            )));
                } catch (IllegalArgumentException e) {
                    log.warn("[ContactController] Nieprawidłowy UUID w channelMetadata.inboundContactId: " +
                            "contactId={}, wartość={}", contactId, inboundIdObj);
                }
            }
        }

        // --- Kierunek D: EMAIL INBOUND → szukamy odpowiedzi OUTBOUND (CHILD) ---
        // Kontakty OUTBOUND EMAIL mają w channelMetadata klucz "inboundContactId" = this.contactId.
        // Pobieramy wszystkie takie kontakty jako elementy CHILD.
        if ("EMAIL".equals(contact.getChannel()) && "INBOUND".equals(contact.getDirection())) {
            List<Contact> outboundReplies = contactService.findByChannelMetadataValue(
                    "inboundContactId", contactId.toString(), tenantId);
            for (Contact reply : outboundReplies) {
                related.add(RelatedItem.ofContact(
                        reply.getContactId(),
                        reply.getStartedAt(),
                        reply.getChannel(),
                        reply.getDirection(),
                        reply.getStatus(),
                        reply.getRemoteAddress(),
                        "CHILD"
                ));
            }
        }

        // --- Kierunek E: ten kontakt ma transferred_from_contact_id (powstał z transferu) ---
        // Kontakt źródłowy (PARENT) to kontakt wskazywany przez transferred_from_contact_id.
        if (contact.getTransferredFromContactId() != null) {
            contactService.findContactEntity(contact.getTransferredFromContactId(), tenantId)
                    .ifPresent(parent -> related.add(RelatedItem.ofContact(
                            parent.getContactId(),
                            parent.getStartedAt(),
                            parent.getChannel(),
                            parent.getDirection(),
                            parent.getStatus(),
                            parent.getRemoteAddress(),
                            "PARENT"
                    )));
        }

        // --- Kierunek F: inne kontakty mają transferred_from_contact_id = ten contactId ---
        // Ten kontakt był źródłem transferu; kontakty powstałe z transferu to CHILD.
        List<Contact> transferredChildren =
                contactService.findByTransferredFromContactId(contactId, tenantId);
        for (Contact child : transferredChildren) {
            related.add(RelatedItem.ofContact(
                    child.getContactId(),
                    child.getStartedAt(),
                    child.getChannel(),
                    child.getDirection(),
                    child.getStatus(),
                    child.getRemoteAddress(),
                    "CHILD"
            ));
        }

        log.debug("[ContactController] getRelatedContacts: contactId={}, powiązanych={}, tenant={}",
                contactId, related.size(), tenantId);

        return ResponseEntity.ok(related);
    }

    // =========================================================================
    // Przyjęcie kontaktu przez agenta (kanały asynchroniczne – ASSIGNED → ACTIVE)
    // =========================================================================

    @PostMapping("/{id}/accept")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
        summary = "Potwierdź odebranie kontaktu (ASSIGNED → ACTIVE)",
        description = """
                Przełącza kontakt ze statusu ASSIGNED na ACTIVE. Wywoływany przez agenta
                zaraz po otwarciu zakładki z kontaktem asynchronicznym (EMAIL, SOCIAL), aby zatrzymać
                ContactAssignmentMonitor przed re-kolejkowaniem kontaktu.
                Operacja jest idempotentna – wielokrotne wywołanie nie powoduje błędu.
                """,
        responses = {
            @ApiResponse(responseCode = "200", description = "Kontakt przyjęty (status ACTIVE)"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "409", description = "Kontakt w niedozwolonym statusie lub cudzy")
        }
    )
    public ResponseEntity<ContactResponse> acceptContact(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId  = TenantContext.getTenantId();
        UUID agentId   = TenantContext.getUserId();

        log.debug("[ContactController] acceptContact: contactId={}, agent={}, tenant={}", contactId, agentId, tenantId);

        ContactResponse response = contactService.acceptContact(contactId, tenantId, agentId, currentUserIsAgent());
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Porzucenie kontaktu przez agenta (kanały asynchroniczne – anulowanie bez odpowiedzi)
    // =========================================================================

    @PostMapping("/{id}/abandon")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
        summary = "Porzuć kontakt asynchroniczny bez odpowiedzi (→ ABANDONED)",
        description = """
                Ustawia status kontaktu na ABANDONED. Wywoływany gdy agent klika "Anuluj"
                w zakładce emaila – kontakt nie zostanie ponownie zroutowany.
                Operacja jest idempotentna – wielokrotne wywołanie nie powoduje błędu.
                """,
        responses = {
            @ApiResponse(responseCode = "200", description = "Kontakt porzucony (status ABANDONED)"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "409", description = "Kontakt cudzy")
        }
    )
    public ResponseEntity<ContactResponse> abandonContact(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId  = TenantContext.getTenantId();
        UUID agentId   = TenantContext.getUserId();

        log.debug("[ContactController] abandonContact: contactId={}, agent={}, tenant={}", contactId, agentId, tenantId);

        ContactResponse response = contactService.abandonContact(contactId, tenantId, agentId, currentUserIsAgent());
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Zwrot kontaktu asynchronicznego do kolejki (BE-160)
    // =========================================================================

    @PostMapping("/{id}/release")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
        summary = "Zwróć kontakt asynchroniczny do kolejki (→ QUEUED)",
        description = """
                Zwraca kontakt EMAIL/SOCIAL przypisany do agenta (ASSIGNED lub ACTIVE) do kolejki:
                status QUEUED, agent_id wyczyszczony, a routing może przydzielić go innemu agentowi.
                W odróżnieniu od /abandon nie jest to stan końcowy. Kanał PHONE oraz stany końcowe
                są odrzucane (409). Operacja jest idempotentna – kontakt już w kolejce (QUEUED, bez agenta)
                jest zwracany bez błędu. Uwaga: routing może ponownie przydzielić kontakt temu samemu agentowi.
                """,
        responses = {
            @ApiResponse(responseCode = "200", description = "Kontakt w kolejce (status QUEUED, bez agenta)"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "409",
                    description = "Kanał nieasynchroniczny, stan niedozwolony, kontakt cudzy lub brak kolejki")
        }
    )
    public ResponseEntity<ContactResponse> releaseContact(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable String id
    ) {
        UUID contactId = parseContactId(id);
        UUID tenantId  = TenantContext.getTenantId();
        UUID agentId   = TenantContext.getUserId();

        log.debug("[ContactController] releaseContact: contactId={}, agent={}, tenant={}", contactId, agentId, tenantId);

        ContactResponse response = contactService.releaseContact(contactId, tenantId, agentId);
        return ResponseEntity.ok(response);
    }

    // =========================================================================
    // Generowanie podsumowania AI dla kontaktu (BE-090)
    // =========================================================================

    // =========================================================================
    // Dostępne dyspozycje dla kontaktu (BE-094)
    // =========================================================================

    @GetMapping("/{contactId}/available-dispositions")
    @PreAuthorize("hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')")
    @Operation(
        summary = "Dostępne dyspozycje dla kontaktu",
        description = "Zwraca listę dyspozycji do wyboru przez agenta po zakończeniu kontaktu. " +
                      "Priorytet: własne per kampania → własne per kolejka → systemowe domyślne. " +
                      "Nigdy nie zwraca pustej listy.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Lista dyspozycji"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "403", description = "Brak uprawnień")
        }
    )
    public ResponseEntity<List<AvailableDispositionDto>> getAvailableDispositions(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable UUID contactId
    ) {
        UUID tenantId = TenantContext.getTenantId();
        log.debug("[ContactController] getAvailableDispositions: contactId={}, tenant={}", contactId, tenantId);

        Contact contact = contactService.findContactEntity(contactId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Kontakt nie istnieje: " + contactId));

        // BE-315: same rule as getContact (a contact still without an agent is readable, a foreign one is not)
        ContactAccessPolicy.requireNotOwnedByOther(
                contact, TenantContext.getUserId(), currentUserIsAgent(), "przeglądać");

        List<AvailableDispositionDto> dispositions = customDispositionService.resolveForContact(
                contact.getCampaignId(), contact.getQueueId(), tenantId);

        log.debug("[ContactController] getAvailableDispositions: contactId={}, zwracam {} dyspozycji",
                contactId, dispositions.size());

        return ResponseEntity.ok(dispositions);
    }

    @PostMapping("/{contactId}/ai-summary")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR', 'AGENT')")
    @Operation(
        summary = "Generuj podsumowanie AI dla kontaktu",
        description = "Wywołuje serwis AI w celu wygenerowania podsumowania kontaktu. " +
                      "Wynik jest zapisywany w tabeli contact_ai_summary. " +
                      "Wielokrotne wywołanie nadpisuje poprzednie podsumowanie.",
        responses = {
            @ApiResponse(responseCode = "200", description = "Podsumowanie wygenerowane"),
            @ApiResponse(responseCode = "404", description = "Kontakt nie istnieje"),
            @ApiResponse(responseCode = "409", description = "AGENT próbuje podsumować cudzy kontakt (lub bez agenta)"),
            @ApiResponse(responseCode = "422", description = "Brak konfiguracji AI dla tenanta"),
            @ApiResponse(responseCode = "502", description = "Błąd serwisu AI")
        }
    )
    public ResponseEntity<AiSummaryResponse> generateAiSummary(
            @Parameter(description = "UUID kontaktu", required = true)
            @PathVariable UUID contactId
    ) {
        UUID tenantId = TenantContext.getTenantId();
        log.debug("[ContactController] POST /{}/ai-summary, tenant={}", contactId, tenantId);
        AiSummaryService.AiSummaryResult result = aiSummaryService.generateSummary(
                contactId, tenantId, TenantContext.getUserId(), currentUserIsAgent());
        return ResponseEntity.ok(new AiSummaryResponse(
                result.summary(), result.modelUsed(), result.tokensUsed()));
    }
}
