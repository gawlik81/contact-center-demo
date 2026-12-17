package com.contactcenter.domain.contact;

import com.contactcenter.domain.exception.CrossTenantAccessException;
import com.contactcenter.domain.repository.TenantAwareRepository;
import com.contactcenter.security.TenantContext;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Repozytorium zdarzeń kontaktu (historia etapów przetwarzania).
 *
 * <p>Operacje zapisu używają natywnego SQL przez {@link jakarta.persistence.EntityManager}
 * – zgodnie z wzorcem {@code ContactRepository}. Każda metoda wywołuje
 * {@link #setTenantContextInDb(UUID)} dla RLS. Metody zapisu zdarzenia ({@code save}, {@code saveIfNoneOpen},
 * {@code replaceOpen}) NIE wołają {@code assertSameTenant} (na wątku webhooka kontekst bywa pusty): gdy
 * {@code TenantContext} jest ustawiony, musi zgadzać się z tenantem zdarzenia ({@code CrossTenantAccessException}
 * przed jakąkolwiek blokadą lub zapisem); gdy go brak, zapis chroni RLS (FORCE, GUC {@code app.tenant_id}
 * ustawiony z tenanta zdarzenia).
 *
 * <p>Po natywnym UPDATE wywoływane jest {@code em.flush(); em.clear()} w celu wyczyszczenia
 * L1 cache Hibernate – trigger DB mógł zmienić {@code duration_seconds}.
 */
@Slf4j
@Repository
class ContactEventRepository extends TenantAwareRepository {

    private final ObjectMapper objectMapper;

    public ContactEventRepository(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    // =========================================================================
    // Zapis – natywny INSERT
    // =========================================================================

    /**
     * Zapisuje nowe zdarzenie kontaktu przez natywny INSERT.
     *
     * @param event encja zdarzenia (eventId musi być ustawiony)
     */
    @Transactional
    public void save(ContactEvent event) {
        // TenantContext może być wyczyszczony gdy zapis jest wywołany z kontekstu
        // webhooka Twilio (TenantContext.clear() w finally przed wywołaniem IVR).
        // Gdy kontekst jest ustawiony — weryfikujemy spójność; gdy brak — ufamy
        // tenantId z encji (pochodzi z zaufanych serwisów wewnętrznych).
        UUID contextTenant = TenantContext.getTenantIdOrNull();
        if (contextTenant != null && !contextTenant.equals(event.getTenantId())) {
            throw new CrossTenantAccessException(event.getEventId(), contextTenant, event.getTenantId());
        }
        setTenantContextInDb(event.getTenantId());

        log.debug("[ContactEventRepo] Zapis zdarzenia: contactId={}, stage={}, tenant={}",
                event.getContactId(), event.getStage(), event.getTenantId());

        em.createNativeQuery("""
                INSERT INTO contact_event (event_id, contact_id, tenant_id, stage, started_at, ended_at, metadata)
                VALUES (
                    CAST(:eventId   AS uuid),
                    CAST(:contactId AS uuid),
                    CAST(:tenantId  AS uuid),
                    :stage,
                    :startedAt,
                    :endedAt,
                    CAST(:metadata  AS jsonb)
                )
                """)
                .setParameter("eventId",    event.getEventId().toString())
                .setParameter("contactId",  event.getContactId().toString())
                .setParameter("tenantId",   event.getTenantId().toString())
                .setParameter("stage",      event.getStage())
                .setParameter("startedAt",  event.getStartedAt())
                .setParameter("endedAt",    event.getEndedAt())
                .setParameter("metadata",   metadataToJson(event.getMetadata()))
                .executeUpdate();

        log.debug("[ContactEventRepo] Zdarzenie zapisane: eventId={}", event.getEventId());
    }

    /** Conditional tenant check shared by {@link #save}, {@link #saveIfNoneOpen} and {@link #replaceOpen}. */
    private static void requireContextMatches(ContactEvent event) {
        UUID contextTenant = TenantContext.getTenantIdOrNull();
        if (contextTenant != null && !contextTenant.equals(event.getTenantId())) {
            throw new CrossTenantAccessException(event.getEventId(), contextTenant, event.getTenantId());
        }
    }

    /**
     * BE-317: inserts the event unless the contact already has an open ({@code ended_at IS NULL}) event of the same
     * stage. A transaction-scoped advisory lock per contact and stage serialises the check and the insert, so no
     * unique index is needed (the table is partitioned).
     *
     * @return true when the event was written, false when an open stage already existed
     */
    @Transactional
    public boolean saveIfNoneOpen(ContactEvent event) {
        // Like save(): no assertSameTenant (the TenantContext is often cleared on the webhook thread), but a context
        // that is set must match the event, and this is checked before any lock or write.
        requireContextMatches(event);
        setTenantContextInDb(event.getTenantId());
        em.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) l")
                .setParameter("key", "contact_event_open:" + event.getContactId() + ":" + event.getStage())
                .getSingleResult();
        boolean open = !em.createNativeQuery("""
                SELECT 1 FROM contact_event
                WHERE contact_id = CAST(:contactId AS uuid) AND tenant_id = CAST(:tenantId AS uuid)
                  AND stage = :stage AND ended_at IS NULL
                """)
                .setParameter("contactId", event.getContactId().toString())
                .setParameter("tenantId", event.getTenantId().toString())
                .setParameter("stage", event.getStage())
                .setMaxResults(1)
                .getResultList().isEmpty();
        if (open) {
            log.info("[ContactEventRepo] Etap {} juz otwarty, pominieto: contactId={}", event.getStage(),
                    event.getContactId());
            return false;
        }
        save(event);
        return true;
    }

    /**
     * BE-317: closes the open event of the stage (if any) and inserts the new one as one step under the same
     * per-contact-and-stage advisory lock as {@link #saveIfNoneOpen}, so parallel repeats leave exactly one open
     * stage (the last writer's) instead of interleaving close and open.
     */
    @Transactional
    public void replaceOpen(ContactEvent event) {
        // Like save(): no assertSameTenant (the TenantContext is often cleared on the webhook thread), but a context
        // that is set must match the event, and this is checked before any lock or write.
        requireContextMatches(event);
        setTenantContextInDb(event.getTenantId());
        em.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))) l")
                .setParameter("key", "contact_event_open:" + event.getContactId() + ":" + event.getStage())
                .getSingleResult();
        closeLastOpen(event.getContactId(), event.getTenantId(), event.getStage(), Instant.now());
        save(event);
    }

    // =========================================================================
    // Zamknięcie ostatniego otwartego etapu – natywny UPDATE
    // =========================================================================

    /**
     * Zamyka ostatni otwarty etap danego stage dla kontaktu przez ustawienie {@code ended_at}.
     *
     * <p>Zapytanie identyfikuje najnowszy rekord z {@code ended_at IS NULL} dla podanej
     * kombinacji (contactId, tenantId, stage) i ustawia mu {@code ended_at}. Trigger DB
     * automatycznie oblicza {@code duration_seconds}.
     *
     * <p>Po wykonaniu UPDATE wywoływane jest {@code em.flush(); em.clear()} w celu
     * wyczyszczenia L1 cache Hibernate.
     *
     * <p><strong>BE-117 – analiza czy WHERE wymaga dodania {@code started_at}:</strong>
     * po partycjonowaniu (V085) PK tabeli to {@code (event_id, started_at)}, więc UPDATE
     * adresujący wiersz WYŁĄCZNIE po {@code event_id} musiałby doprecyzować partycję przez
     * {@code started_at}. Ten UPDATE tego nie robi świadomie – zarówno subquery, jak i
     * zapytanie zewnętrzne identyfikują wiersz przez kombinację {@code contact_id},
     * {@code tenant_id}, {@code stage} i {@code ended_at IS NULL} (nie tylko {@code event_id}),
     * więc jest to poprawne semantycznie bez zmian. Jedyny efekt uboczny braku
     * {@code started_at} w WHERE to brak partition pruning (PostgreSQL przeszuka wszystkie
     * partycje zamiast jednej) – akceptowalne przy dzisiejszej liczbie partycji
     * (kilka miesięcy + DEFAULT); ewentualną optymalizację pozostawiono jako osobny temat
     * wydajnościowy, poza zakresem tego ticketu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param stage     nazwa etapu (np. "IVR", "AGENT")
     * @param endedAt   czas zakończenia etapu
     * @return liczba zaktualizowanych wierszy (0 = brak otwartego etapu)
     */
    @Transactional
    public int closeLastOpen(UUID contactId, UUID tenantId, String stage, Instant endedAt) {
        setTenantContextInDb(tenantId);

        log.debug("[ContactEventRepo] Zamykanie etapu: contactId={}, stage={}, endedAt={}",
                contactId, stage, endedAt);

        int updated = em.createNativeQuery("""
                UPDATE contact_event
                SET ended_at = :endedAt
                WHERE contact_id = CAST(:contactId AS uuid)
                  AND tenant_id  = CAST(:tenantId  AS uuid)
                  AND stage      = :stage
                  AND ended_at IS NULL
                  AND event_id = (
                      SELECT event_id FROM contact_event
                      WHERE contact_id = CAST(:contactId AS uuid)
                        AND tenant_id  = CAST(:tenantId  AS uuid)
                        AND stage      = :stage
                        AND ended_at IS NULL
                      ORDER BY started_at DESC
                      LIMIT 1
                  )
                """)
                .setParameter("endedAt",    endedAt)
                .setParameter("contactId",  contactId.toString())
                .setParameter("tenantId",   tenantId.toString())
                .setParameter("stage",      stage)
                .executeUpdate();

        // Wyczyść L1 cache Hibernate po natywnym UPDATE – trigger DB mógł zmienić
        // duration_seconds. Bez flush+clear kolejny JPQL select trafiłby w cache.
        em.flush();
        em.clear();

        log.debug("[ContactEventRepo] Zamknięto {} rekordów etapu {} dla contactId={}", updated, stage, contactId);
        return updated;
    }

    /**
     * Merges top-level keys into the metadata of the newest stage of this name ({@code jsonb || jsonb}).
     *
     * @return number of updated rows (0 = the contact has no such stage)
     */
    @Transactional
    public int mergeMetadataOfLatest(UUID contactId, UUID tenantId, String stage, Map<String, Object> patch) {
        return mergeMetadataOfLatest(contactId, tenantId, stage, 0, patch);
    }

    /**
     * As above, for the stage of one bot session of the call (BE-339): the newest stage of this name whose
     * {@code bot_session} is {@code botSession}. A late request of an earlier session must not write into the stage of
     * a later one, so a missing stage is not replaced by another one.
     *
     * @param botSession number of the bot session; 0 or less addresses the newest stage WITHOUT a {@code bot_session}
     */
    @Transactional
    public int mergeMetadataOfLatest(UUID contactId, UUID tenantId, String stage, int botSession,
                                     Map<String, Object> patch) {
        UUID contextTenant = TenantContext.getTenantIdOrNull();
        if (contextTenant != null && !contextTenant.equals(tenantId)) {
            throw new CrossTenantAccessException(contactId, contextTenant, tenantId);
        }
        setTenantContextInDb(tenantId);

        var query = em.createNativeQuery("""
                UPDATE contact_event
                SET metadata = metadata || CAST(:patch AS jsonb)
                WHERE contact_id = CAST(:contactId AS uuid)
                  AND tenant_id  = CAST(:tenantId  AS uuid)
                  AND event_id = (
                      SELECT event_id FROM contact_event
                      WHERE contact_id = CAST(:contactId AS uuid)
                        AND tenant_id  = CAST(:tenantId  AS uuid)
                        AND stage      = :stage
                        %s
                      ORDER BY started_at DESC
                      LIMIT 1
                  )
                """.formatted(botSessionFilter(botSession)))
                .setParameter("patch",     metadataToJson(patch))
                .setParameter("contactId", contactId.toString())
                .setParameter("tenantId",  tenantId.toString())
                .setParameter("stage",     stage);
        if (botSession > 0) {
            query.setParameter("botSession", String.valueOf(botSession));
        }
        int updated = query.executeUpdate();
        em.flush();
        em.clear();
        return updated;
    }

    /** The condition that picks the stage of one bot session (BE-339). */
    private static String botSessionFilter(int botSession) {
        // 0 = a session started before the numbering: only a stage WITHOUT a number (never a numbered session's stage)
        return botSession > 0 ? "AND metadata ->> 'bot_session' = :botSession"
                : "AND (metadata -> 'bot_session') IS NULL";
    }

    /**
     * Rewrites the metadata of the newest stage of this name from its current value, with the row locked, so that
     * concurrent writers cannot lose each other's data (BE-338).
     *
     * @param change gets a mutable copy of the current metadata and returns what is to be stored
     * @return false when the contact has no such stage
     */
    @Transactional
    public boolean updateMetadataOfLatest(UUID contactId, UUID tenantId, String stage,
                                          UnaryOperator<Map<String, Object>> change) {
        return updateMetadataOfLatest(contactId, tenantId, stage, 0, change);
    }

    /** As above, for the stage of one bot session of the call (BE-339); see {@link #mergeMetadataOfLatest}. */
    @Transactional
    public boolean updateMetadataOfLatest(UUID contactId, UUID tenantId, String stage, int botSession,
                                          UnaryOperator<Map<String, Object>> change) {
        UUID contextTenant = TenantContext.getTenantIdOrNull();
        if (contextTenant != null && !contextTenant.equals(tenantId)) {
            throw new CrossTenantAccessException(contactId, contextTenant, tenantId);
        }
        setTenantContextInDb(tenantId);

        var select = em.createNativeQuery("""
                SELECT CAST(event_id AS varchar), CAST(metadata AS varchar) FROM contact_event
                WHERE contact_id = CAST(:contactId AS uuid)
                  AND tenant_id  = CAST(:tenantId  AS uuid)
                  AND stage      = :stage
                  %s
                ORDER BY started_at DESC
                LIMIT 1
                FOR UPDATE
                """.formatted(botSessionFilter(botSession)))
                .setParameter("contactId", contactId.toString())
                .setParameter("tenantId",  tenantId.toString())
                .setParameter("stage",     stage);
        if (botSession > 0) {
            select.setParameter("botSession", String.valueOf(botSession));
        }
        List<?> rows = select.getResultList();
        if (rows.isEmpty()) {
            return false;
        }
        Object[] row = (Object[]) rows.getFirst();
        Map<String, Object> current = new LinkedHashMap<>();
        if (row[1] != null) {
            ((Map<?, ?>) objectMapper.readValue((String) row[1], Map.class))
                    .forEach((key, value) -> current.put(String.valueOf(key), value));
        }
        em.createNativeQuery("""
                UPDATE contact_event SET metadata = CAST(:metadata AS jsonb)
                WHERE event_id   = CAST(:eventId   AS uuid)
                  AND contact_id = CAST(:contactId AS uuid)
                  AND tenant_id  = CAST(:tenantId  AS uuid)
                """)
                .setParameter("metadata",  metadataToJson(change.apply(current)))
                .setParameter("eventId",   (String) row[0])
                .setParameter("contactId", contactId.toString())
                .setParameter("tenantId",  tenantId.toString())
                .executeUpdate();
        em.flush();
        em.clear();
        return true;
    }

    // =========================================================================
    // BE-113: Retencja – usuwanie batchowane (EPIC-29)
    // =========================================================================

    /**
     * Usuwa batch zdarzeń kontaktu tenanta starszych niż {@code cutoff} (retencja EPIC-29,
     * BE-113 – kategoria CONTACT_INTERACTIONS).
     *
     * <p>Identyfikuje wiersze do usunięcia przez pełny klucz główny {@code (event_id, started_at)}
     * – NIE przez fizyczny {@code ctid} (patrz szczegółowe uzasadnienie w
     * {@code ContactRepository#deleteBatchOlderThan}: {@code ctid} nie jest unikalny globalnie na
     * tabeli partycjonowanej i może dopasować/usunąć niepowiązane wiersze innych tenantów w innych
     * partycjach). {@code started_at} jest kolumną partycjonowania (V085/DB-049), więc PostgreSQL
     * poprawnie kieruje DELETE do właściwej partycji dla każdego wiersza.
     *
     * @param tenantId  UUID tenanta
     * @param cutoff    granica czasowa – usuwane są zdarzenia z {@code started_at < cutoff}
     * @param batchSize maksymalna liczba wierszy usuwanych w jednym wywołaniu (rozmiar {@code LIMIT})
     * @return liczba usuniętych wierszy (0 = brak kwalifikujących się wierszy)
     */
    @Transactional
    public int deleteBatchOlderThan(UUID tenantId, Instant cutoff, int batchSize) {
        setTenantContextInDb(tenantId);

        int deleted = em.createNativeQuery("""
                WITH batch AS (
                    SELECT event_id, started_at FROM contact_event
                    WHERE tenant_id = CAST(:tenantId AS uuid) AND started_at < :cutoff
                    ORDER BY started_at
                    LIMIT :batchSize
                )
                DELETE FROM contact_event c
                USING batch b
                WHERE c.event_id = b.event_id AND c.started_at = b.started_at
                """)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("cutoff", cutoff)
                .setParameter("batchSize", batchSize)
                .executeUpdate();

        log.info("[ContactEventRepo] Purge batch: tenant={}, cutoff={}, usunięto={}", tenantId, cutoff, deleted);
        return deleted;
    }

    // =========================================================================
    // Odczyt – historia kontaktu
    // =========================================================================

    /**
     * Zwraca pełną historię etapów kontaktu posortowaną chronologicznie.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @return lista zdarzeń posortowana po started_at ASC
     */
    @Transactional(readOnly = true)
    public List<ContactEvent> findByContactId(UUID contactId, UUID tenantId) {
        setTenantContextInDb(tenantId);

        log.debug("[ContactEventRepo] Historia kontaktu: contactId={}, tenant={}", contactId, tenantId);

        return em.createQuery(
                "SELECT e FROM ContactEvent e " +
                "WHERE e.contactId = :contactId AND e.tenantId = :tenantId " +
                "ORDER BY e.startedAt ASC",
                ContactEvent.class)
                .setParameter("contactId", contactId)
                .setParameter("tenantId",  tenantId)
                .getResultList();
    }

    // =========================================================================
    // Odczyt – ostatni otwarty etap
    // =========================================================================

    /**
     * Zwraca ostatni otwarty (niezakończony) etap danego stage dla kontaktu.
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param stage     nazwa etapu (np. "AGENT")
     * @return Optional z ostatnim otwartym zdarzeniem lub empty gdy brak
     */
    @Transactional(readOnly = true)
    public Optional<ContactEvent> findLastOpen(UUID contactId, UUID tenantId, String stage) {
        setTenantContextInDb(tenantId);

        log.debug("[ContactEventRepo] Ostatni otwarty etap: contactId={}, stage={}", contactId, stage);

        List<ContactEvent> result = em.createQuery(
                "SELECT e FROM ContactEvent e " +
                "WHERE e.contactId = :contactId AND e.tenantId = :tenantId " +
                "  AND e.stage = :stage AND e.endedAt IS NULL " +
                "ORDER BY e.startedAt DESC",
                ContactEvent.class)
                .setParameter("contactId", contactId)
                .setParameter("tenantId",  tenantId)
                .setParameter("stage",     stage)
                .setMaxResults(1)
                .getResultList();

        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    // =========================================================================
    // Metody pomocnicze
    // =========================================================================

    /**
     * Serializuje mapę metadata do JSON string dla natywnych zapytań PostgreSQL JSONB.
     *
     * <p>Przy błędzie serializacji zwraca {@code "{}"} i loguje warning – zgubienie
     * metadanych jest mniej krytyczne niż zablokowanie zapisu historii kontaktu.
     */
    private String metadataToJson(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JacksonException e) {
            // Class name only: the message may quote the metadata (bot conversation content).
            log.warn("[ContactEventRepo] Błąd serializacji metadata: {}", e.getClass().getSimpleName());
            return "{}";
        }
    }
}
