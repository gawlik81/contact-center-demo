package com.contactcenter.domain.telephony;

import com.contactcenter.domain.telephony.ringfirst.AgentLegEndMode;
import com.contactcenter.domain.telephony.ringfirst.AgentLegException;
import com.contactcenter.domain.telephony.ringfirst.AgentLegHandle;
import com.contactcenter.domain.telephony.ringfirst.AgentLegSnapshot;
import com.contactcenter.domain.telephony.ringfirst.AgentLegRequest;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Interfejs adaptera telefonii – abstrakcja nad konkretnym providerem VoIP/CPaaS.
 *
 * <p>Wzorzec adaptera (GoF Adapter) pozwala podmieniać implementacje bez zmiany
 * kodu domenowego. Dostępne implementacje:
 * <ul>
 *   <li>{@code MockTelephonyAdapter} – symulacja w pamięci (dev/test)</li>
 *   <li>{@code TwilioTelephonyAdapter} – Twilio Programmable Voice REST API (przyszłość)</li>
 *   <li>{@code VonageTelephonyAdapter} – Vonage Voice API (przyszłość)</li>
 * </ul>
 *
 * <p>Wszystkie metody są synchroniczne z perspektywy wywołującego – asynchroniczne
 * zdarzenia providera docierają przez webhook ({@code POST /api/telephony/webhook})
 * i są publikowane jako {@link CallEvent} na RabbitMQ.
 *
 * <p>Wyjątki: metody rzucają {@link TelephonyException} gdy operacja nie może być
 * wykonana (np. połączenie już zakończone, błąd komunikacji z providerem).
 */
public interface TelephonyAdapter {

    /**
     * Inicjuje wychodzące połączenie telefoniczne.
     *
     * @param tenantId   identyfikator tenanta (wymagany dla multi-tenancy)
     * @param from       numer dzwoniącego w formacie E.164 (np. +48123456789)
     * @param to         numer docelowy w formacie E.164
     * @param agentId    agent inicjujący połączenie
     * @param campaignId UUID kampanii (nullable – ustawiany na rekordzie contact dla połączeń
     *                   kampanijnych; null gdy połączenie ad-hoc lub inbound)
     * @param callbackId UUID powiązanego oddzwonienia (nullable – ustawiany gdy połączenie
     *                   jest realizacją {@code ScheduledCallback}; null dla pozostałych połączeń)
     * @return sesja połączenia ze statusem {@code RINGING}
     * @throws TelephonyException gdy nie można zainicjować połączenia
     */
    CallSession initiateCall(UUID tenantId, String from, String to, UUID agentId, UUID campaignId, UUID callbackId);

    /**
     * BE-232: how many seconds BEFORE the attempt start a call may have been created and still match
     * {@link #findOutboundCall} / the lost-response recovery. Only the clock skew between this host and the provider
     * (NTP-synchronised, a few seconds); a larger margin would adopt an EARLIER call to the same number (previous
     * attempt, another campaign, a manual call) and put the agent and the customer in different conferences. Shared by
     * every implementation so that tests on the mock do not hide the behaviour of the real adapter.
     */
    long LOOKUP_CLOCK_SKEW_SECONDS = 5;

    /**
     * BE-360: {@link #initiateCall} for a contact the caller has ALREADY inserted (it is the agent's reservation under
     * the exclusivity gate), so no second contact is created. The caller closes the contact when this throws.
     */
    default CallSession initiateCallForContact(UUID tenantId, String from, String to, UUID agentId, UUID contactId) {
        throw new UnsupportedOperationException("Nieobsługiwane przez ten adapter");
    }

    /** BE-433: another agent takes the outbound call over: the session now belongs to them. */
    default void reassignCallAgent(String callId, UUID agentId) {
    }

    /** BE-360: finishes an {@link #abortOutboundCall} that failed earlier; nothing when none is unfinished. */
    default void retryPendingAbort(UUID tenantId, UUID contactId) {
    }

    /**
     * BE-360: gives up an outbound call because the agent's leg is gone. {@code agentFailed}: the agent never took the
     * call (contact {@code ERROR}, a campaign record is released without consuming an attempt, the agent gets
     * {@code CALL_HANGUP} with outcome {@value #OUTCOME_AGENT_LEG_FAILED}). Otherwise the agent left an answered leg:
     * only a call the customer has not answered yet is cancelled (contact {@code NOT_REACHED}). No-op for a call that
     * is over.
     */
    default void abortOutboundCall(UUID tenantId, UUID contactId, boolean agentFailed) {
    }

    /** {@code callOutcome} of the {@code CALL_HANGUP} that reports an unanswered / failed agent leg (BE-360). */
    String OUTCOME_AGENT_LEG_FAILED = "agent-leg-failed";

    /**
     * Result of {@link #findOutboundCall}: does the provider know an outbound call to the number created since the
     * given moment (BE-232).
     */
    enum CallLookup {
        /** The provider has such a call: it was placed (its outcome may still be unknown). */
        FOUND,
        /** The lookup succeeded and the provider has no such call. */
        NOT_FOUND,
        /** The state could not be determined (provider error, no credentials, lookup unsupported). */
        UNKNOWN
    }

    /**
     * Asks the provider whether an outbound call to {@code to} was created at or after {@code since} (BE-232). Used
     * ONLY on the uncertain path - after a lost {@code initiateCall} response and by the orphaned-DIALING reaper - to
     * decide whether a call exists WITHOUT placing a second one (the provider's call-create API has no idempotency
     * key). Never throws; any failure is {@link CallLookup#UNKNOWN}, which callers treat as "may have been placed".
     *
     * @param tenantId tenant whose provider account is searched
     * @param to       destination number exactly as passed to {@link #initiateCall}
     * @param since    lower bound of the call creation time
     */
    default CallLookup findOutboundCall(UUID tenantId, String to, Instant since) {
        return CallLookup.UNKNOWN;
    }

    /**
     * Odbiera przychodzące połączenie.
     *
     * @param callId  identyfikator sesji połączenia
     * @param agentId UUID agenta odbierającego (wymagany do zestawienia audio w Twilio Conference)
     * @throws NoDialTargetException gdy agent (kanał MOBILE) nie ma żywego urządzenia; stan bez zmian (BE-355)
     * @throws TelephonyException gdy połączenie nie istnieje lub jest w złym stanie
     */
    void answerCall(String callId, UUID agentId);

    /**
     * Ring-first (BE-356, ADR-17): creates the agent leg of a contact assigned to a MOBILE agent, to the identity in
     * {@link AgentLegRequest#address()}, with the conference TwiML of the browser path and a status callback that
     * carries {@link AgentLegRequest#attemptId()}. The leg only rings: the session and the contact are not touched
     * until the agent answers ({@link #markAgentLegAnswered}). A single request, never retried (not idempotent).
     *
     * @throws AgentLegException.NotCreated     the leg certainly does not exist (refused, no customer call, no
     *                                          connection)
     * @throws AgentLegException.OutcomeUnknown no answer from the provider: the leg may exist
     * @throws UnsupportedOperationException    the implementation has no ring-first support
     */
    default AgentLegHandle startAgentLeg(AgentLegRequest request) {
        throw new UnsupportedOperationException("Ring-first nie jest obsługiwany przez ten adapter");
    }

    /**
     * Ends an agent leg: {@code canceled} while it rings, {@code completed} once answered (spike W0: cancel has no
     * effect on an answered leg).
     *
     * @return {@code true} when the provider accepted the request or the leg is already gone; {@code false} when it
     *         may still be alive (the caller tries again on the next callback)
     */
    default boolean endAgentLeg(UUID tenantId, String legSid, AgentLegEndMode mode) {
        return false;
    }

    /**
     * Reconciliation (BE-357): fetches the agent leg from the provider by SID, with short timeouts (it runs on the
     * assignment monitor thread). Used when the status callbacks of a leg did not settle it in time.
     *
     * @return the leg's state, or empty when the provider has no such leg (404)
     * @throws RuntimeException when the provider could not be reached or answered with an error: the state is UNKNOWN,
     *                          the caller must not release the contact on the strength of it
     */
    default java.util.Optional<AgentLegSnapshot> fetchAgentLeg(UUID tenantId, String legSid) {
        throw new UnsupportedOperationException("Ring-first nie jest obsługiwany przez ten adapter");
    }

    /**
     * The agent answered the ring-first leg: the telephony session of the contact becomes {@code ACTIVE} with the
     * agent and the answer time (what {@link #answerCall} does for the browser path, minus dialling the agent).
     */
    default void markAgentLegAnswered(UUID tenantId, UUID contactId, UUID agentId) {
    }

    /**
     * Records ONLY the answer time on the customer session (no ACTIVE, no agent, no event). For an answer that is
     * learnt after the agent leg already ended (completed + SIP 200 with no earlier in-progress): the conversation
     * took place, so the customer's hangup must classify the contact as COMPLETED, not ABANDONED.
     */
    default void recordAgentLegAnswerTime(UUID tenantId, UUID contactId) {
    }

    /**
     * Rozłącza połączenie (hangup).
     *
     * <p>Idempotentne – wywołanie na już zakończonym połączeniu nie rzuca wyjątku.
     *
     * @param callId identyfikator sesji połączenia
     * @throws TelephonyException gdy połączenie nie istnieje
     */
    void hangupCall(String callId);

    /**
     * Wstrzymuje lub wznawia połączenie (hold/unhold).
     *
     * @param callId identyfikator sesji połączenia
     * @param hold   {@code true} = wstrzymaj, {@code false} = wznów
     * @throws TelephonyException gdy połączenie nie jest w stanie ACTIVE/ON_HOLD
     */
    void holdCall(String callId, boolean hold);

    /**
     * Wycisza lub odcisza mikrofon agenta.
     *
     * @param callId identyfikator sesji połączenia
     * @param mute   {@code true} = wycisz, {@code false} = odcisz
     * @throws TelephonyException gdy połączenie nie jest aktywne
     */
    void muteCall(String callId, boolean mute);

    /**
     * Przekazuje połączenie do innego numeru lub agenta.
     *
     * <p>Dla {@link TransferType#BLIND}: połączenie przekazywane natychmiast, sesja kończy się
     * po stronie inicjatora.
     * <p>Dla {@link TransferType#ATTENDED}: tworzona jest druga noga połączenia do {@code target};
     * po potwierdzeniu przez target wywołaj {@link #bridgeCalls(String, String, UUID)} aby połączyć obie nogi.
     *
     * @param callId       identyfikator pierwotnej sesji
     * @param target       numer docelowy w formacie E.164
     * @param transferType typ przekazania (BLIND lub ATTENDED)
     * @return nowa sesja drugiej nogi (dla ATTENDED) lub oryginalna sesja (dla BLIND)
     * @throws TelephonyException gdy połączenie nie jest w stanie ACTIVE/ON_HOLD
     */
    CallSession transferCall(String callId, String target, TransferType transferType);

    /**
     * Przekazuje połączenie do agenta, kolejki lub numeru telefonu.
     *
     * <p>Uogólnienie {@link #transferCall(String, String, TransferType)} wspierające
     * przekazanie do agenta ({@link TransferTargetType#AGENT}) i kolejki ({@link TransferTargetType#QUEUE})
     * poza dotychczasowym przekazaniem na numer telefonu ({@link TransferTargetType#PHONE}).
     *
     * <p>Przed wywołaniem należy wykonać {@link TransferRequest#validate()}.
     *
     * @param callId  identyfikator pierwotnej sesji
     * @param request żądanie przekazania z typem celu i odpowiednimi polami
     * @return nowa sesja drugiej nogi (dla ATTENDED) lub oryginalna sesja ze statusem TRANSFERRED (dla BLIND)
     * @throws TelephonyAdapter.TelephonyException gdy połączenie nie jest w stanie ACTIVE/ON_HOLD
     * @throws UnsupportedOperationException       gdy implementacja nie obsługuje danego targetType
     */
    CallSession initiateTransfer(String callId, TransferRequest request);

    /**
     * Łączy dwie nogi połączenia po attended transfer, przekierowując klienta i Agent2
     * do nowej, dedykowanej konferencji Twilio {@code contact-{newContactId}}.
     *
     * <p>Wywołaj po tym jak agent potwierdził połączenie z {@code callId2}.
     * Obie sesje muszą być aktywne lub w stanie ON_HOLD.
     *
     * <p>Adapter jest odpowiedzialny za aktualizację sesji Redis drugiej nogi
     * (contactId, conferenceName, customerCallSid) – wywołujący nie musi wywoływać
     * {@link #updateSessionContact} po bridge.
     *
     * @param callId1      identyfikator pierwszej nogi (oryginalne połączenie z klientem)
     * @param callId2      identyfikator drugiej nogi (połączenie do docelowego agenta)
     * @param newContactId UUID nowego kontaktu wygenerowany przez ContactService przed wywołaniem
     * @throws TelephonyException gdy któraś z sesji nie istnieje lub jest w złym stanie
     */
    void bridgeCalls(String callId1, String callId2, UUID newContactId);

    /**
     * BE-466: refuses to let {@code callId} be hung up while a bridge with an unknown outcome may have put the
     * customer on that leg's other side. Does nothing for providers without such a state.
     *
     * @throws CallStateUnknownException when ending the leg could hang the customer up
     */
    default void requireCustomerNotHandedOver(String callId) {
    }

    /**
     * Replaces the TwiML of a live call (a single REST attempt with short timeouts, tenant's credentials). Call state and
     * session are not touched - the caller of this method owns them.
     *
     * @param tenantId tenant owning the call; selects the provider account
     * @param callSid  SID of the live customer leg
     * @param twiml    instructions the call executes from now on
     * @throws CallStateUnknownException when the request may or may not have been applied (no answer, 5xx)
     * @throws TelephonyException        when the call was certainly not redirected
     */
    void redirectCall(UUID tenantId, String callSid, String twiml);

    /**
     * Asks the provider whether the call is still going on (a single attempt with short timeouts).
     *
     * @throws TelephonyException when the provider cannot tell
     */
    boolean isCallLive(UUID tenantId, String callSid);

    /**
     * Asks the provider whether a conference of this name exists and has not ended, which also covers a conference
     * that waits for its moderator (a single attempt with short timeouts).
     *
     * @throws TelephonyException when the provider cannot tell
     */
    boolean hasActiveConference(UUID tenantId, String conferenceName);

    /**
     * Pobiera aktualny stan sesji połączenia.
     *
     * @param callId identyfikator sesji połączenia
     * @return sesja połączenia z aktualnym statusem
     * @throws TelephonyException gdy połączenie nie istnieje
     */
    CallSession getCallSession(String callId);

    /**
     * Aktualizuje contactId w sesji Redis dla danego callId.
     *
     * <p>Wywoływane po bridge attended transfer gdy tworzy się nowy kontakt dla Agent2.
     * Domyślnie no-op (MockTelephonyAdapter nie zarządza Redis).
     *
     * @param callId       identyfikator sesji połączenia (drugiej nogi)
     * @param newContactId UUID nowego kontaktu Agent2
     */
    default void updateSessionContact(String callId, UUID newContactId) {}

    /**
     * Pobiera sesję połączenia jako Optional – nie rzuca wyjątku gdy sesja nie istnieje.
     *
     * <p>Używane do weryfikacji cross-tenant przy bridge/transfer:
     * pozwala sprawdzić czy {@code secondCallId} należy do tego samego tenanta
     * bez konieczności łapania wyjątku w warstwie domenowej.
     *
     * @param callId identyfikator sesji połączenia
     * @return Optional z sesją lub empty gdy sesja nie istnieje
     */
    default Optional<CallSession> getSession(String callId) {
        try {
            return Optional.of(getCallSession(callId));
        } catch (TelephonyException e) {
            return Optional.empty();
        }
    }

    // =========================================================================
    // Stałe kluczy metadanych zdarzeń transferu
    // =========================================================================

    /** Klucz metadanych: typ transferu (BLIND / ATTENDED). */
    String META_TRANSFER_TYPE   = "transfer_type";
    /** Klucz metadanych: typ celu transferu (PHONE / AGENT / QUEUE). */
    String META_TARGET_TYPE     = "target_type";
    /** Klucz metadanych: UUID agenta docelowego (targetType=AGENT). */
    String META_TARGET_AGENT_ID = "target_agent_id";
    /** Klucz metadanych: UUID kolejki docelowej (targetType=QUEUE). */
    String META_TARGET_QUEUE_ID = "target_queue_id";

    // =========================================================================
    // Typy i wyjątki
    // =========================================================================

    enum TransferType {
        /** Przekazanie ślepe – bez zapowiedzi, natychmiastowe. */
        BLIND,
        /** Przekazanie z zapowiedzi – agent rozmawia z odbiorcą przed przekazaniem. */
        ATTENDED
    }

    /**
     * Wyjątek rzucany przez adapter gdy operacja telefoniczna nie może być wykonana.
     */
    class TelephonyException extends RuntimeException {

        private final String callId;
        private final Integer twilioCode;
        private final Integer httpStatus;

        public TelephonyException(String message) {
            this(null, message);
        }

        public TelephonyException(String callId, String message) {
            super(message);
            this.callId = callId;
            this.twilioCode = null;
            this.httpStatus = null;
        }

        /**
         * BE-469: a Twilio cause is stored without its messages (they may quote a phone number); its error code and
         * HTTP status are kept. The {@code message} must not contain a Twilio message either.
         */
        public TelephonyException(String callId, String message, Throwable cause) {
            super(message, TwilioErrors.scrub(cause));
            this.callId = callId;
            boolean api = cause instanceof com.twilio.exception.ApiException;
            this.twilioCode = api ? ((com.twilio.exception.ApiException) cause).getCode() : null;
            this.httpStatus = api ? ((com.twilio.exception.ApiException) cause).getStatusCode() : null;
        }

        /** Twilio error code of the cause, {@code null} when there is none. */
        public Integer getTwilioCode() {
            return twilioCode;
        }

        /** HTTP status of the Twilio response, {@code null} when there is none. */
        public Integer getHttpStatus() {
            return httpStatus;
        }

        public String getCallId() {
            return callId;
        }
    }

    /**
     * BE-355: the agent chose the MOBILE channel but has no live device, so there is nobody to ring (no fallback to the
     * browser). Thrown BEFORE any state change; the API answers 409 {@code NO_DIAL_TARGET}.
     */
    class NoDialTargetException extends TelephonyException {

        private final UUID agentId;

        public NoDialTargetException(String callId, UUID agentId) {
            super(callId, "Agent nie ma celu dzwonienia (kanał MOBILE bez żywego urządzenia): agentId=" + agentId);
            this.agentId = agentId;
        }

        public UUID getAgentId() {
            return agentId;
        }
    }

    /**
     * BE-356: a MOBILE agent tried to answer through the browser-style API. The phone is rung only by the ring-first
     * leg created at assignment; the answer happens in the app. Thrown BEFORE any state change; the API answers 409
     * {@code ANSWER_ON_MOBILE}.
     */
    class AnswerOnMobileException extends TelephonyException {

        private final UUID agentId;

        public AnswerOnMobileException(String callId, UUID agentId) {
            super(callId, "Agent na kanale MOBILE odbiera połączenie w aplikacji mobilnej: agentId=" + agentId);
            this.agentId = agentId;
        }

        public UUID getAgentId() {
            return agentId;
        }
    }

    /**
     * BE-356 (S-C): a transfer (BLIND or ATTENDED) to an agent on the MOBILE channel. Ringing a transferred call on the
     * phone belongs to BE-362/BE-417; until then it is refused BEFORE the customer is moved (a blind transfer would
     * otherwise leave the customer waiting while nothing rings). The API answers 409
     * {@code TRANSFER_TO_MOBILE_UNSUPPORTED} (distinct from ANSWER_ON_MOBILE: that one tells the agent to answer in the
     * app, here the transfer itself cannot be done).
     */
    class TransferToMobileUnsupportedException extends TelephonyException {

        private final UUID agentId;

        public TransferToMobileUnsupportedException(String callId, UUID agentId) {
            super(callId, "Transfer do agenta na kanale MOBILE nie jest jeszcze obsługiwany: agentId=" + agentId);
            this.agentId = agentId;
        }

        public UUID getAgentId() {
            return agentId;
        }
    }

    /** The provider may have executed the operation: no answer was received or it failed on the provider side. */
    class CallStateUnknownException extends TelephonyException {

        public CallStateUnknownException(String callId, String message, Throwable cause) {
            super(callId, message, cause);
        }
    }

    /** BE-433: a server-dialled browser leg connected: later mute / hang-up of the session act on it. */
    default void bindAgentLeg(UUID tenantId, UUID contactId, String legSid) {
    }
}
