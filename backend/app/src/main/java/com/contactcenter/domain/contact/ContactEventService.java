package com.contactcenter.domain.contact;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Serwis zarządzający historią etapów kontaktu (contact_event).
 *
 * <p>Każda metoda {@code open*} i {@code close*} jest otoczona blokiem
 * try/catch – błąd zapisu historii NIE przerywa głównego przepływu biznesowego.
 * Serwis loguje ostrzeżenie i kontynuuje.
 *
 * <p>Zdarzenie TRANSFER jest punktowe: {@code started_at = ended_at = Instant.now()},
 * {@code duration_seconds = 0}.
 */
public interface ContactEventService {

    /** Key of the VOICEBOT stage metadata that numbers the bot session of the call the stage belongs to (BE-339). */
    String VOICEBOT_SESSION_KEY = "bot_session";

    /**
     * Otwiera etap IVR dla kontaktu.
     *
     * @param contactId   UUID kontaktu
     * @param tenantId    UUID tenanta
     * @param ivrTreeId   UUID drzewa IVR (może być null)
     * @param ivrTreeName nazwa drzewa IVR (może być null)
     */
    void openIvr(UUID contactId, UUID tenantId, UUID ivrTreeId, String ivrTreeName);

    /**
     * Zamyka ostatni otwarty etap IVR dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     */
    void closeIvr(UUID contactId, UUID tenantId);

    /**
     * Otwiera etap VOICEBOT dla kontaktu.
     *
     * @param contactId   UUID kontaktu
     * @param tenantId    UUID tenanta
     * @param ivrTreeId   UUID drzewa IVR/voicebota (może być null)
     * @param ivrTreeName nazwa drzewa IVR/voicebota (może być null)
     */
    void openVoicebot(UUID contactId, UUID tenantId, UUID ivrTreeId, String ivrTreeName);

    /**
     * As {@link #openVoicebot(UUID, UUID, UUID, String)}, with additional stage metadata
     * (e.g. the bot provider and its conversation id).
     */
    void openVoicebot(UUID contactId, UUID tenantId, UUID ivrTreeId, String ivrTreeName,
                      java.util.Map<String, Object> extraMeta);

    /**
     * Merges top-level keys into the metadata of the contact's newest VOICEBOT stage (open or closed).
     *
     * @return false when there is no such stage or the write failed (logged, not thrown)
     */
    boolean mergeVoicebotMetadata(UUID contactId, UUID tenantId, Map<String, Object> patch);

    /**
     * As {@link #mergeVoicebotMetadata}, for callers that can repeat the whole operation (BE-307).
     *
     * @return false only when there is no such stage
     * @throws RuntimeException when the write failed
     */
    boolean mergeVoicebotMetadataOrThrow(UUID contactId, UUID tenantId, Map<String, Object> patch);

    /**
     * Rewrites the metadata of the newest VOICEBOT stage from its current value, atomically, for values that must be
     * merged below the top level (BE-338).
     *
     * @return false only when there is no such stage
     * @throws RuntimeException when the write failed
     */
    boolean updateVoicebotMetadata(UUID contactId, UUID tenantId, UnaryOperator<Map<String, Object>> change);

    /**
     * As {@link #mergeVoicebotMetadata(UUID, UUID, Map)}, for the stage of one bot session of the call (BE-339): the
     * newest VOICEBOT stage whose {@value #VOICEBOT_SESSION_KEY} is {@code botSession}. There is no fallback to
     * another stage: a late request of an earlier session must not write into the stage of a later one.
     *
     * @param botSession number of the bot session; 0 or less = the newest stage, as before BE-339
     * @return false when there is no such stage or the write failed (logged, not thrown)
     */
    boolean mergeVoicebotMetadata(UUID contactId, UUID tenantId, int botSession, Map<String, Object> patch);

    /** As {@link #mergeVoicebotMetadataOrThrow(UUID, UUID, Map)}, for the stage of one bot session (BE-339). */
    boolean mergeVoicebotMetadataOrThrow(UUID contactId, UUID tenantId, int botSession, Map<String, Object> patch);

    /** As {@link #updateVoicebotMetadata(UUID, UUID, UnaryOperator)}, for the stage of one bot session (BE-339). */
    boolean updateVoicebotMetadata(UUID contactId, UUID tenantId, int botSession,
                                   UnaryOperator<Map<String, Object>> change);

    /**
     * Zamyka ostatni otwarty etap VOICEBOT dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param outcome   not persisted; to keep it use {@link #mergeVoicebotMetadata}
     */
    void closeVoicebot(UUID contactId, UUID tenantId, String outcome);

    /** Closes the last open IVR stage; none being open is expected and logged at DEBUG only (BE-312). */
    void closeIvrIfOpen(UUID contactId, UUID tenantId);

    /** Closes the last open VOICEBOT stage; none being open is expected and logged at DEBUG only (BE-312). */
    void closeVoicebotIfOpen(UUID contactId, UUID tenantId);

    /**
     * Otwiera etap QUEUE dla kontaktu.
     *
     * <p>Czas rozpoczęcia (queuedAt) może różnić się od bieżącego czasu – używany jest
     * jawnie jako {@code started_at}, aby poprawnie odzwierciedlić faktyczny czas kolejkowania.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param queueId   UUID kolejki (może być null)
     * @param queueName nazwa kolejki (może być null)
     * @param queuedAt  czas faktycznego wejścia do kolejki (null = Instant.now())
     */
    void openQueue(UUID contactId, UUID tenantId, UUID queueId, String queueName, Instant queuedAt);

    /**
     * BE-317: like {@link #openQueue} but a no-op when the contact already has an open QUEUE stage (a repeated
     * request for the same call). The check and the insert run under one advisory lock per contact and stage,
     * so parallel repeats write at most one stage.
     *
     * @return true when a QUEUE stage was already open and nothing was written (the caller must not queue the
     *         contact again); false when the stage was written, or could not be checked (fail open: queue it)
     */
    boolean openQueueIdempotent(UUID contactId, UUID tenantId, UUID queueId, String queueName, Instant queuedAt);

    /**
     * BE-317: opens an IVR stage after closing a still open one, atomically (a repeated voice request restarts the
     * IVR flow; parallel repeats must not leave two open IVR stages).
     */
    void openIvrReplacingOpen(UUID contactId, UUID tenantId, UUID ivrTreeId, String ivrTreeName);

    /**
     * Zamyka ostatni otwarty etap QUEUE dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     */
    void closeQueue(UUID contactId, UUID tenantId);

    /**
     * Otwiera etap AGENT (rozmowa z agentem) dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param agentId   UUID agenta
     * @param agentName imię i nazwisko agenta (może być null)
     */
    void openAgent(UUID contactId, UUID tenantId, UUID agentId, String agentName);

    /**
     * Zamyka ostatni otwarty etap AGENT dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     */
    void closeAgent(UUID contactId, UUID tenantId);

    /**
     * Closes the last open AGENT stage like {@link #closeAgent}, but a missing open stage is expected
     * (async contacts never had one) and is logged at DEBUG only (BE-160).
     */
    void closeAgentIfOpen(UUID contactId, UUID tenantId);

    /**
     * Closes the last open QUEUE stage with an explicit {@code ended_at} (BE-160: the agent took the
     * contact at {@code assigned_at}, so the wait ended then, not when the contact is returned).
     * A missing open stage is expected for async contacts and is logged at DEBUG only.
     *
     * @param endedAt end of the stage (null = now)
     */
    void closeQueueIfOpen(UUID contactId, UUID tenantId, Instant endedAt);

    /**
     * Otwiera etap ON_HOLD (kontakt zawieszony przez agenta).
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     */
    void openHold(UUID contactId, UUID tenantId);

    /**
     * Zamyka ostatni otwarty etap ON_HOLD dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     */
    void closeHold(UUID contactId, UUID tenantId);

    /**
     * Otwiera etap CONSULTING (konsultacja z innym agentem lub numerem zewnętrznym).
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param target    cel konsultacji (numer telefonu lub identyfikator agenta)
     */
    void openConsulting(UUID contactId, UUID tenantId, String target);

    /**
     * Otwiera etap CONSULTING z dodatkowymi metadanymi (np. target_type, target_agent_name).
     *
     * <p>Metadane z parametru {@code extraMeta} są scalane z domyślnymi (target, transfer_type).
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param target    cel konsultacji (numer telefonu lub identyfikator agenta)
     * @param extraMeta dodatkowe metadane do scalenia (może być null)
     */
    void openConsulting(UUID contactId, UUID tenantId, String target, Map<String, Object> extraMeta);

    /**
     * Zamyka ostatni otwarty etap CONSULTING dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     */
    void closeConsulting(UUID contactId, UUID tenantId);

    /**
     * Rejestruje zdarzenie transferu kontaktu (zdarzenie punktowe).
     *
     * <p>TRANSFER to zdarzenie punktowe: {@code started_at = ended_at = Instant.now()},
     * {@code duration_seconds = 0}. Nie otwiera etapu do późniejszego zamknięcia.
     *
     * @param contactId       UUID kontaktu
     * @param tenantId        UUID tenanta
     * @param target          cel transferu (numer telefonu, kolejka lub identyfikator agenta)
     * @param transferType    typ transferu (np. "BLIND", "ATTENDED")
     * @param targetAgentName imię agenta docelowego (może być null)
     */
    void recordTransfer(UUID contactId, UUID tenantId,
                        String target, String transferType, String targetAgentName);

    /**
     * Rejestruje zdarzenie transferu kontaktu z dodatkowymi metadanymi.
     *
     * <p>Przeciążona wersja pozwalająca przekazać pełny zestaw metadanych specyficznych
     * dla typu celu (target_type, target_agent_id, target_queue_id itp.).
     * Metadane z parametru {@code extraMeta} są scalane z domyślnymi (target, transfer_type).
     *
     * @param contactId       UUID kontaktu
     * @param tenantId        UUID tenanta
     * @param target          cel transferu (numer telefonu, kolejka lub identyfikator agenta)
     * @param transferType    typ transferu (np. "BLIND", "ATTENDED")
     * @param targetAgentName imię agenta docelowego (może być null)
     * @param extraMeta       dodatkowe metadane do scalenia (może być null)
     */
    void recordTransfer(UUID contactId, UUID tenantId,
                        String target, String transferType, String targetAgentName,
                        Map<String, Object> extraMeta);

    /**
     * Zwraca pełną historię etapów kontaktu posortowaną chronologicznie.
     *
     * <p>Przy błędzie odczytu zwraca pustą listę – nie przerywa głównego przepływu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @return lista zdarzeń posortowana po started_at ASC (pusta przy błędzie)
     */
    List<ContactEvent> getHistory(UUID contactId, UUID tenantId);

    /**
     * Usuwa batch zdarzeń kontaktu tenanta starszych niż {@code cutoff} (retencja EPIC-29,
     * BE-113 – kategoria CONTACT_INTERACTIONS).
     *
     * @param tenantId  UUID tenanta
     * @param cutoff    granica czasowa – usuwane są zdarzenia z {@code started_at < cutoff}
     * @param batchSize maksymalna liczba wierszy usuwanych w jednym wywołaniu
     * @return liczba usuniętych wierszy (0 = brak kwalifikujących się wierszy)
     */
    int purgeOlderThan(UUID tenantId, Instant cutoff, int batchSize);
}
