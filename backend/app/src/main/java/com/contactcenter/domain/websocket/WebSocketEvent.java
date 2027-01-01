package com.contactcenter.domain.websocket;

import com.contactcenter.domain.contact.ContactChannels;
import com.contactcenter.domain.customer.CustomerCliResult;
import com.contactcenter.domain.telephony.CallEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTO eventu WebSocket wysyłanego do klientów przez STOMP.
 *
 * <p>Wszystkie eventy domenowe są serializowane do tej struktury przed wysłaniem
 * przez {@link WebSocketEventBroadcaster}. Klient Angular deserializuje ten format.
 *
 * <p>Typy eventów (pole {@code eventType}):
 * <ul>
 *   <li>{@code CALL_INCOMING} – przychodzące połączenie (→ agentowi)</li>
 *   <li>{@code CALL_OUTBOUND} – wychodzące połączenie kampanijne zainicjowane przez dialer (→ agentowi)</li>
 *   <li>{@code CALL_ANSWERED} – połączenie odebrane</li>
 *   <li>{@code CALL_HANGUP} – połączenie zakończone</li>
 *   <li>{@code AGENT_STATUS_CHANGED} – zmiana statusu agenta (→ supervisorom)</li>
 *   <li>{@code CONTACT_ASSIGNED} – kontakt przydzielony agentowi (→ agentowi)</li>
 *   <li>{@code QUEUE_UPDATE} – aktualizacja stanu kolejki (→ supervisorom)</li>
 *   <li>{@code VOICE_ENDPOINT_CHANGED} – zmiana kanału głosowego agenta WEB/MOBILE, także automatyczna po
 *       utracie urządzenia mobilnego (→ wszystkim sesjom tego agenta, BE-353)</li>
 *   <li>{@code CONTACT_MESSAGE_RECEIVED} – kolejna wiadomość klienta w już przydzielonym kontakcie
 *       e-mail/social (→ wyłącznie przydzielonemu agentowi; payload bez treści, BE-154)</li>
 * </ul>
 *
 * @param eventType typ eventu (jedna ze stałych powyżej)
 * @param tenantId  UUID tenanta – do weryfikacji po stronie klienta
 * @param payload   dane domenowe specyficzne dla typu eventu
 * @param timestamp czas wystąpienia zdarzenia
 */
public record WebSocketEvent(
        String eventType,
        UUID tenantId,
        Object payload,
        Instant timestamp
) {

    private static final Logger log = LoggerFactory.getLogger(WebSocketEvent.class);

    // =========================================================================
    // Stałe typów eventów
    // =========================================================================

    public static final String TYPE_CALL_INCOMING           = "CALL_INCOMING";
    public static final String TYPE_CALL_OFFER_WITHDRAWN    = "CALL_OFFER_WITHDRAWN";
    public static final String TYPE_CALL_OUTBOUND           = "CALL_OUTBOUND";
    public static final String TYPE_CALL_ANSWERED           = "CALL_ANSWERED";
    public static final String TYPE_CALL_ANSWERED_BY_AGENT  = "CALL_ANSWERED_BY_AGENT";
    public static final String TYPE_CALL_HANGUP             = "CALL_HANGUP";
    public static final String TYPE_CALL_TRANSFER_CONSULT   = "CALL_TRANSFER_CONSULT";
    public static final String TYPE_CALL_CONSULT_CANCELLED  = "CALL_CONSULT_CANCELLED";
    public static final String TYPE_CALL_CONSULT_ANSWERED   = "CALL_CONSULT_ANSWERED";
    public static final String TYPE_CALL_BRIDGE_COMPLETE    = "CALL_BRIDGE_COMPLETE";
    public static final String TYPE_CALL_CONSULT_TRANSFERRED = "CALL_CONSULT_TRANSFERRED";
    public static final String TYPE_AGENT_STATUS_CHANGED    = "AGENT_STATUS_CHANGED";
    public static final String TYPE_CONTACT_ASSIGNED        = "CONTACT_ASSIGNED";
    public static final String TYPE_QUEUE_UPDATE            = "QUEUE_UPDATE";
    public static final String TYPE_CONTACT_MESSAGE_RECEIVED = "CONTACT_MESSAGE_RECEIVED";
    public static final String TYPE_PONG                    = "PONG";
    public static final String TYPE_RECORDING_READY         = "RECORDING_READY";
    public static final String TYPE_VOICE_ENDPOINT_CHANGED  = "VOICE_ENDPOINT_CHANGED";

    // =========================================================================
    // Fabryczne metody statyczne
    // =========================================================================

    /**
     * Tworzy event CALL_INCOMING z domenowego CallEvent.
     *
     * <p>Wysyłany do konkretnego agenta (unicast) gdy nadchodzi połączenie.
     * Payload używa pól zgodnych z interfejsem {@code CallIncomingPayload} po stronie Angular:
     * {@code contactId}, {@code customerName}, {@code customerPhone}, {@code queueName}.
     */
    public static WebSocketEvent callIncoming(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_INCOMING,
                callEvent.getTenantId(),
                CallIncomingPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event CALL_OUTBOUND z domenowego CallEvent.
     *
     * <p>Wysyłany do konkretnego agenta (unicast) gdy inicjowane jest połączenie wychodzące
     * (kampanijne lub manualne). Payload jest tożsamy z {@link CallIncomingPayload} —
     * agent widzi numer docelowy klienta w polu {@code customerPhone} i może go odebrać
     * w softphonie gdy telefon klienta zacznie dzwonić.
     */
    public static WebSocketEvent callOutbound(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_OUTBOUND,
                callEvent.getTenantId(),
                CallIncomingPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event CALL_TRANSFER_CONSULT – powiadamia agenta docelowego o nadchodzącej konsultacji.
     *
     * <p>Wysyłany do agenta docelowego (unicast) gdy Agent1 inicjuje attended transfer.
     * Payload zawiera dane oryginalnego kontaktu (klienta) i agenta inicjującego, dzięki czemu
     * Agent2 widzi kontekst przed odebraniem konsultacji.
     */
    public static WebSocketEvent callTransferConsult(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_TRANSFER_CONSULT,
                callEvent.getTenantId(),
                CallTransferConsultPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event CALL_CONSULT_CANCELLED – konsultacja anulowana przez Agent1.
     *
     * <p>Wysyłany unicast do Agent2 (agentId) gdy Agent1 rozłączy nogę konsultacyjną
     * bez wykonania bridge. Agent2 powinien wrócić do AVAILABLE bez ekranu ACW.
     * Backend już zmienił status agenta – event służy do synchronizacji UI.
     */
    public static WebSocketEvent callConsultCancelled(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_CONSULT_CANCELLED,
                callEvent.getTenantId(),
                CallPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event CALL_CONSULT_ANSWERED – konsultacja odebrana przez cel.
     *
     * <p>Wysyłany unicast do Agent1 (agentId) gdy noga konsultacyjna wchodzi w stan in-progress.
     * Agent1 powinien aktywować przycisk "Przekaż" – konsultacja jest aktywna.
     */
    public static WebSocketEvent callConsultAnswered(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_CONSULT_ANSWERED,
                callEvent.getTenantId(),
                CallPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event CALL_BRIDGE_COMPLETE – bridge attended transfer zakończony.
     *
     * <p>Wysyłany unicast do Agent2 aby zaktualizował swoje session.contactId na nowy kontakt.
     */
    public static WebSocketEvent callBridgeComplete(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_BRIDGE_COMPLETE,
                callEvent.getTenantId(),
                CallBridgeCompletePayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event CALL_CONSULT_TRANSFERRED – unicast do Agent1: rozmowa została przekazana (BE-466).
     */
    public static WebSocketEvent callConsultTransferred(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_CONSULT_TRANSFERRED,
                callEvent.getTenantId(),
                CallConsultTransferredPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event CALL_ANSWERED z domenowego CallEvent.
     */
    public static WebSocketEvent callAnswered(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_ANSWERED,
                callEvent.getTenantId(),
                CallPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * FE-226: unicast to the agent who answered, so that their other tabs and devices drop the ringing copy.
     *
     * @param callId    the call id as the agent's client knows it (contact id, or the consultation leg id)
     * @param contactId the agent's contact, {@code null} for a consultation leg
     * @param answeredByAttemptId BE-471: attempt id of the first confirmed answer, {@code null} (omitted) if none
     */
    public static WebSocketEvent callAnsweredByAgent(UUID tenantId, String callId, UUID contactId,
                                                     String answeredByAttemptId) {
        return new WebSocketEvent(
                TYPE_CALL_ANSWERED_BY_AGENT,
                tenantId,
                new CallAnsweredByAgentPayload(callId, contactId != null ? contactId.toString() : null,
                        answeredByAttemptId),
                Instant.now()
        );
    }

    /**
     * BE-433: the ringing card of a dialer / callback call must go: the offer was passed on or given up.
     *
     * @param reason {@code NO_ANSWER}, {@code REJECTED}, {@code UNREACHABLE} or {@code CANCELED}
     */
    public static WebSocketEvent callOfferWithdrawn(UUID tenantId, String callId, UUID contactId, String reason) {
        return new WebSocketEvent(
                TYPE_CALL_OFFER_WITHDRAWN,
                tenantId,
                new CallOfferWithdrawnPayload(callId, contactId.toString(), reason),
                Instant.now()
        );
    }

    public record CallOfferWithdrawnPayload(String callId, String contactId, String reason) { }

    /**
     * Tworzy event CALL_HANGUP z domenowego CallEvent.
     */
    public static WebSocketEvent callHangup(CallEvent callEvent) {
        return new WebSocketEvent(
                TYPE_CALL_HANGUP,
                callEvent.getTenantId(),
                CallPayload.from(callEvent),
                callEvent.getTimestamp() != null ? callEvent.getTimestamp() : Instant.now()
        );
    }

    /**
     * Tworzy event zmiany statusu agenta.
     *
     * @param tenantId UUID tenanta
     * @param agentId  UUID agenta
     * @param newStatus nowy status (np. AVAILABLE, BUSY, OFFLINE)
     */
    public static WebSocketEvent agentStatusChanged(UUID tenantId, UUID agentId, String newStatus) {
        return agentStatusChanged(tenantId, agentId, newStatus, null);
    }

    /**
     * Tworzy event zmiany statusu agenta wraz z {@code statusSince} (BE-153).
     *
     * @param statusSince początek bieżącego statusu (wartość zapisana w DB); null = nieznany
     */
    public static WebSocketEvent agentStatusChanged(UUID tenantId, UUID agentId, String newStatus,
                                                     Instant statusSince) {
        return agentStatusChanged(tenantId, agentId, newStatus, statusSince, null);
    }

    /**
     * Zdarzenie zmiany statusu z opcjonalnym {@code reason} (BE-210; np. {@code PRESENCE_TIMEOUT} dla
     * automatycznego OFFLINE). {@code null} = zmiana reczna - pole nie trafia do JSON.
     */
    public static WebSocketEvent agentStatusChanged(UUID tenantId, UUID agentId, String newStatus,
                                                     Instant statusSince, String reason) {
        return agentStatusChanged(tenantId, agentId, newStatus, statusSince, reason, null);
    }

    /**
     * Zdarzenie zmiany statusu z {@code statusReason} (BE-357): powod systemowego przelaczenia na BREAK po
     * nieodebranym polaczeniu mobilnym ({@code NO_ANSWER}, {@code REJECTED}, {@code UNREACHABLE}); {@code null} = brak
     * (pole nie trafia do JSON). Nigdy dane osobowe.
     */
    public static WebSocketEvent agentStatusChanged(UUID tenantId, UUID agentId, String newStatus,
                                                     Instant statusSince, String reason, String statusReason) {
        return new WebSocketEvent(
                TYPE_AGENT_STATUS_CHANGED,
                tenantId,
                new AgentStatusPayload(agentId.toString(), newStatus, statusSince, reason, statusReason),
                Instant.now()
        );
    }

    /**
     * Tworzy event przydzielenia kontaktu do agenta.
     *
     * @param tenantId           UUID tenanta
     * @param agentId            UUID agenta
     * @param contactId          UUID kontaktu
     * @param channel            kanał kontaktu (np. "PHONE", "EMAIL", "SOCIAL") – mapowany jako {@code type} w Angular
     * @param customerName       nazwa wyświetlana klienta (adres email lub numer telefonu)
     * @param customerIdentifier identyfikator klienta (adres email lub numer telefonu)
     * @param queueName          nazwa kolejki
     * @param customerId         UUID klienta jako String (nullable – gdy klient nieznany)
     */
    public static WebSocketEvent contactAssigned(UUID tenantId, UUID agentId,
                                                  UUID contactId, String channel,
                                                  String customerName, String customerIdentifier,
                                                  String queueName, String customerId) {
        return new WebSocketEvent(
                TYPE_CONTACT_ASSIGNED,
                tenantId,
                new ContactAssignedPayload(agentId.toString(), contactId.toString(),
                        ContactChannels.toAgentDesktopType(channel),
                        customerName, customerIdentifier, queueName, customerId),
                Instant.now()
        );
    }

    /**
     * Tworzy event {@code CONTACT_MESSAGE_RECEIVED} (BE-154): kolejna wiadomość klienta w otwartym
     * kontakcie. Payload celowo bez treści/tematu/nadawcy (RODO – minimalizacja); front po
     * zdarzeniu sam dociąga wiadomość po {@code contactId}.
     *
     * @param tenantId   UUID tenanta
     * @param contactId  UUID kontaktu
     * @param channel    kanał kontaktu (SOCIAL_* zwijane do {@code SOCIAL}; poza tym EMAIL)
     * @param messageId  UUID zapisanej wiadomości
     * @param receivedAt czas odebrania wiadomości (UTC)
     */
    public static WebSocketEvent contactMessageReceived(UUID tenantId, UUID contactId, String channel,
                                                        UUID messageId, Instant receivedAt) {
        return new WebSocketEvent(
                TYPE_CONTACT_MESSAGE_RECEIVED,
                tenantId,
                new ContactMessageReceivedPayload(contactId.toString(),
                        ContactChannels.toAgentDesktopType(channel),
                        messageId.toString(), receivedAt),
                Instant.now()
        );
    }

    /**
     * Tworzy event aktualizacji stanu kolejki.
     *
     * @param tenantId     UUID tenanta
     * @param queueId      UUID kolejki
     * @param waitingCount liczba oczekujących kontaktów
     * @param agentsAvail  liczba dostępnych agentów
     */
    public static WebSocketEvent queueUpdate(UUID tenantId, UUID queueId,
                                              int waitingCount, int agentsAvail) {
        return new WebSocketEvent(
                TYPE_QUEUE_UPDATE,
                tenantId,
                new QueueUpdatePayload(queueId.toString(), waitingCount, agentsAvail),
                Instant.now()
        );
    }

    /**
     * Tworzy event QUEUE_UPDATE z listą oczekujących kontaktów – wysyłany do agentów.
     *
     * @param tenantId UUID tenanta
     * @param items    lista oczekujących kontaktów
     */
    public static WebSocketEvent queueAgentUpdate(UUID tenantId, List<QueueItemDto> items) {
        return new WebSocketEvent(
                TYPE_QUEUE_UPDATE,
                tenantId,
                new QueueAgentUpdatePayload(items),
                Instant.now()
        );
    }

    /**
     * Tworzy event PONG w odpowiedzi na PING od klienta.
     *
     * @param tenantId UUID tenanta bieżącej sesji
     */
    public static WebSocketEvent pong(UUID tenantId) {
        return new WebSocketEvent(TYPE_PONG, tenantId, null, Instant.now());
    }

    public static WebSocketEvent recordingReady(UUID tenantId, UUID agentId, UUID contactId) {
        return new WebSocketEvent(
                TYPE_RECORDING_READY,
                tenantId,
                new RecordingReadyPayload(contactId.toString()),
                Instant.now()
        );
    }

    /**
     * Zmiana kanału głosowego agenta (BE-353, ADR-18). Wysyłane na {@code /topic/user/{id}/events} po commicie.
     *
     * @param endpoint  nowy kanał: {@code WEB} albo {@code MOBILE}
     * @param changedAt czas zmiany (to samo co {@code voice_endpoint_changed_at})
     * @param reason    {@code USER_SELECTED} (świadome przejęcie) albo {@code DEVICE_UNAVAILABLE} (urządzenie
     *                  mobilne przestało być ważne, agent wrócił na WEB)
     */
    public static WebSocketEvent voiceEndpointChanged(UUID tenantId, String endpoint, Instant changedAt,
                                                      String reason) {
        return new WebSocketEvent(
                TYPE_VOICE_ENDPOINT_CHANGED,
                tenantId,
                new VoiceEndpointChangedPayload(endpoint, changedAt, reason),
                Instant.now()
        );
    }

    // =========================================================================
    // Payload records – niezmienne DTO dla poszczególnych typów eventów
    // =========================================================================

    /**
     * Payload dla eventu CALL_INCOMING – pola zgodne z interfejsem Angular {@code CallIncomingPayload}.
     *
     * <p>Mapowanie z domenowego {@link CallEvent}:
     * <ul>
     *   <li>{@code contactId} ← {@code callEvent.getCallId()} (alias; call jest traktowany jako kontakt)</li>
     *   <li>{@code customerPhone} ← {@code callEvent.getFrom()} (numer dzwoniącego)</li>
     *   <li>{@code customerName} ← imię + nazwisko z CLI lookup, lub "Nieznany ({from})" gdy null</li>
     *   <li>{@code customerId} ← UUID klienta z CLI lookup (null gdy nieznany numer)</li>
     *   <li>{@code lastContacts} ← ostatnie 3 kontakty klienta (null gdy nieznany numer)</li>
     *   <li>{@code queueName} ← {@code callEvent.getMetadata().get("queueName")} lub pusty string</li>
     *   <li>{@code pluginDisplayData}/{@code pluginWarning} ← wynik
     *       {@code ExtensionPointPublisher.publishPreContactConnect} (EPIC-28, BE-103),
     *       {@code null} gdy brak pluginów/wynik pusty/timeout/błąd – nigdy nie blokuje
     *       i nigdy nie zmienia pozostałych pól tego payloadu</li>
     * </ul>
     */
    public record CallIncomingPayload(
            String contactId,
            String customerName,
            String customerPhone,
            String queueName,
            String customerId,
            List<LastContactPayload> lastContacts,
            java.util.Map<String, Object> pluginDisplayData,
            String pluginWarning
    ) {
        public static CallIncomingPayload from(CallEvent callEvent) {
            // Numer telefonu klienta: dla OUTBOUND klientem jest strona docelowa (to),
            // dla INCOMING klientem jest dzwoniący (from).
            String customerPhone = (callEvent.getEventType() == CallEvent.EventType.CALL_OUTBOUND)
                    ? callEvent.getTo()
                    : callEvent.getFrom();

            String queueName = callEvent.getMetadata() != null
                    ? callEvent.getMetadata().getOrDefault("queueName", "")
                    : "";

            CustomerCliResult cli = callEvent.getCustomerInfo();
            String customerName;
            String customerId = null;
            List<LastContactPayload> lastContacts = null;

            if (cli != null) {
                // Znany klient – buduj wyświetlaną nazwę
                String firstName = cli.firstName() != null ? cli.firstName() : "";
                String lastName  = cli.lastName()  != null ? cli.lastName()  : "";
                customerName = (firstName + " " + lastName).trim();
                if (customerName.isBlank()) {
                    customerName = "Nieznany (" + (customerPhone != null ? customerPhone : "?") + ")";
                }
                customerId   = cli.customerId() != null ? cli.customerId().toString() : null;
                lastContacts = cli.lastContacts() == null ? null
                        : cli.lastContacts().stream().map(LastContactPayload::from).toList();
            } else {
                customerName = "Nieznany (" + (customerPhone != null ? customerPhone : "?") + ")";
            }

            // Gdy dostępny contactId z DB – użyj go jako identyfikatora kontaktu,
            // żeby frontend mógł wywoływać REST API (np. PATCH /api/contacts/{contactId}/disposition).
            // Fallback na callId gdy persistMockContact() zawiodło – powoduje 422 przy setDisposition.
            // Logujemy ERROR żeby ułatwić diagnozę (np. brak rekordu contact w DB).
            String contactId;
            if (callEvent.getContactId() != null) {
                contactId = callEvent.getContactId().toString();
            } else {
                contactId = callEvent.getCallId();
                log.error("[WS][CallIncoming] contactId IS NULL dla callId={}. " +
                        "persistMockContact() zawiodło – frontend otrzyma callId zamiast UUID. " +
                        "PATCH /api/contacts/{}/disposition zwróci 422. Sprawdź logi MockTelephonyAdapter.",
                        callEvent.getCallId(), callEvent.getCallId());
            }

            return new CallIncomingPayload(
                    contactId,
                    customerName,
                    customerPhone,
                    queueName,
                    customerId,
                    lastContacts,
                    callEvent.getPluginDisplayData(),
                    callEvent.getPluginWarning()
            );
        }
    }

    /**
     * Wire shape of one {@code CALL_INCOMING.lastContacts[]} item (BE-280). Deliberately a separate record
     * instead of {@link CustomerCliResult.ContactSummary}: that one carries {@code @JsonTypeInfo(CLASS)} (it is
     * cached in Redis and sent over AMQP), which leaked {@code "@class": "com.contactcenter...ContactSummary"}
     * to browsers. No type info here; the frontend never read it.
     */
    public record LastContactPayload(UUID contactId, String channel, String status, Instant startedAt) {
        static LastContactPayload from(CustomerCliResult.ContactSummary summary) {
            return new LastContactPayload(summary.contactId(), summary.channel(), summary.status(),
                    summary.startedAt());
        }
    }

    /** Payload of CALL_ANSWERED_BY_AGENT (FE-226); a missing contact is an explicit null. */
    public record CallAnsweredByAgentPayload(
            String callId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
            String contactId,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String answeredByAttemptId
    ) {
    }

    /**
     * Payload dla eventów związanych z połączeniami telefonicznymi.
     */
    public record CallPayload(
            String callId,
            String contactId,
            String agentId,
            String from,
            String to,
            String eventType
    ) {
        public static CallPayload from(CallEvent callEvent) {
            return new CallPayload(
                    callEvent.getCallId(),
                    callEvent.getContactId() != null ? callEvent.getContactId().toString() : null,
                    callEvent.getAgentId() != null ? callEvent.getAgentId().toString() : null,
                    callEvent.getFrom(),
                    callEvent.getTo(),
                    callEvent.getEventType() != null ? callEvent.getEventType().name() : null
            );
        }
    }

    /**
     * Payload dla eventów zmiany statusu agenta.
     */
    public record AgentStatusPayload(
            String agentId,
            String status,
            Instant statusSince,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String reason,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String statusReason
    ) {
        /** Backward-compatible constructor: manual change, no reason. */
        public AgentStatusPayload(String agentId, String status, Instant statusSince) {
            this(agentId, status, statusSince, null, null);
        }

        /** Backward-compatible constructor: origin reason only (BE-210). */
        public AgentStatusPayload(String agentId, String status, Instant statusSince, String reason) {
            this(agentId, status, statusSince, reason, null);
        }
    }

    /**
     * Payload zdarzenia {@code CONTACT_MESSAGE_RECEIVED}. Brak treści wiadomości (RODO).
     *
     * @param contactId  UUID kontaktu
     * @param channel    {@code EMAIL} lub {@code SOCIAL}
     * @param messageId  UUID wiadomości
     * @param receivedAt czas odebrania (ISO-8601 UTC)
     */
    public record ContactMessageReceivedPayload(
            String contactId,
            String channel,
            String messageId,
            Instant receivedAt
    ) {}

    /**
     * Payload dla eventów przydzielenia kontaktu.
     *
     * <p>Pole {@code type} odpowiada interfejsowi Angular {@code ContactAssignedPayload.type}
     * (wartości: "PHONE", "EMAIL", "SOCIAL") i pochodzi z pola {@code channel} encji Contact.
     *
     * <p>Pole {@code customerId} jest nullable – ustawiane gdy kontakt ma przypisanego klienta
     * (po naprawie Problemu 1: EmailContactCreator lookup po emailu). Używane przez frontend
     * do wyświetlenia panelu klienta bez osobnego wywołania API.
     */
    public record ContactAssignedPayload(
            String agentId,
            String contactId,
            String type,
            String customerName,
            String customerIdentifier,
            String queueName,
            String customerId
    ) {}

    /**
     * Payload dla eventów aktualizacji kolejki.
     */
    public record QueueUpdatePayload(
            String queueId,
            int waitingCount,
            int agentsAvailable
    ) {}

    /**
     * Payload dla eventów QUEUE_UPDATE wysyłanych do agentów – pełna lista oczekujących kontaktów.
     */
    public record QueueAgentUpdatePayload(
            List<QueueItemDto> items
    ) {}

    /**
     * Payload dla eventu CALL_TRANSFER_CONSULT – dane konsultacji attended transfer.
     *
     * <p>Wysyłany do agenta docelowego (Agent2) gdy Agent1 inicjuje konsultację.
     * Pozwala Agent2 zobaczyć kto dzwoni i w kontekście jakiego kontaktu.
     *
     * <p>Pola zgodne z interfejsem Angular {@code CallTransferConsultPayload}:
     * <ul>
     *   <li>{@code secondLegCallId} – SID drugiej nogi (CA_...) – wymagany do bridge/hangup</li>
     *   <li>{@code originalContactId} – UUID oryginalnego kontaktu (klienta)</li>
     *   <li>{@code originatingAgentId} – UUID agenta inicjującego konsultację</li>
     *   <li>{@code customerPhone} – numer klienta (pole {@code from} oryginalnej sesji)</li>
     *   <li>{@code customerName} – nazwa klienta z CLI lookup (lub "Nieznany (numer)")</li>
     * </ul>
     */
    public record CallTransferConsultPayload(
            String secondLegCallId,
            String originalContactId,
            String originatingAgentId,
            String customerPhone,
            String customerName
    ) {
        public static CallTransferConsultPayload from(CallEvent callEvent) {
            String originalContactId = callEvent.getMetadata() != null
                    ? callEvent.getMetadata().getOrDefault("originalContactId", "")
                    : "";
            String originatingAgentId = callEvent.getMetadata() != null
                    ? callEvent.getMetadata().getOrDefault("originatingAgentId", "")
                    : "";

            // customerPhone to numer klienta – dla transfer consult jest w polu from()
            String customerPhone = callEvent.getFrom() != null ? callEvent.getFrom() : "";

            CustomerCliResult cli = callEvent.getCustomerInfo();
            String customerName;
            if (cli != null) {
                String first = cli.firstName() != null ? cli.firstName() : "";
                String last  = cli.lastName()  != null ? cli.lastName()  : "";
                customerName = (first + " " + last).trim();
                if (customerName.isBlank()) {
                    customerName = "Nieznany (" + customerPhone + ")";
                }
            } else {
                customerName = "Nieznany (" + customerPhone + ")";
            }

            return new CallTransferConsultPayload(
                    callEvent.getCallId(),
                    originalContactId,
                    originatingAgentId,
                    customerPhone,
                    customerName
            );
        }
    }

    /**
     * Payload dla eventu CALL_BRIDGE_COMPLETE – bridge attended transfer zakończony.
     *
     * <p>Agent2 powinien zaktualizować swoje session.contactId na {@code newContactId}.
     */
    public record CallBridgeCompletePayload(
            String secondLegCallId,
            String newContactId,
            String queueName
    ) {
        public static CallBridgeCompletePayload from(CallEvent callEvent) {
            String queueName = callEvent.getMetadata() != null
                    ? callEvent.getMetadata().getOrDefault("queueName", "")
                    : "";
            return new CallBridgeCompletePayload(
                    callEvent.getCallId(),
                    callEvent.getContactId() != null ? callEvent.getContactId().toString() : null,
                    queueName
            );
        }
    }

    /** Payload eventu CALL_CONSULT_TRANSFERRED: oryginalny kontakt i obie nogi. */
    public record CallConsultTransferredPayload(
            String contactId,
            String callId,
            String secondLegCallId
    ) {
        public static CallConsultTransferredPayload from(CallEvent callEvent) {
            return new CallConsultTransferredPayload(
                    callEvent.getContactId() != null ? callEvent.getContactId().toString() : null,
                    callEvent.getCallId(),
                    callEvent.getMetadata() != null ? callEvent.getMetadata().get("secondLegCallId") : null
            );
        }
    }

    public record RecordingReadyPayload(String contactId) {}

    /** Payload eventu VOICE_ENDPOINT_CHANGED (BE-353); pola opisane przy {@link #voiceEndpointChanged}. */
    public record VoiceEndpointChangedPayload(String endpoint, Instant changedAt, String reason) {}

    /**
     * DTO pojedynczego elementu kolejki widocznego przez agenta.
     *
     * <p>Pole {@code type} odpowiada wartościom Angular {@code ContactType}:
     * {@code PHONE}, {@code EMAIL}, {@code SOCIAL}.
     * Kanały {@code SOCIAL_FACEBOOK}, {@code SOCIAL_INSTAGRAM}, {@code SOCIAL_WHATSAPP}
     * są mapowane do {@code SOCIAL} przez {@code ContactChannels.toAgentDesktopType()}.
     */
    public record QueueItemDto(
            String id,
            String type,
            String customerName,
            String customerIdentifier,
            Instant waitingSince,
            String queueName,
            int priority
    ) {}
}
