package com.contactcenter.domain.contact;

import com.contactcenter.security.PhoneMasking;
import com.contactcenter.infrastructure.persistence.NativeRowValues;
import com.contactcenter.domain.repository.TenantAwareRepository;
import com.contactcenter.security.TenantContext;
import com.contactcenter.domain.routing.RoutingService;
import com.contactcenter.infrastructure.lock.AgentAssignmentLock;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Repozytorium kontaktów – CRUD (BE-027) i operacje związane z nagraniami (BE-010).
 *
 * <p>Tabela {@code contact} jest partycjonowana RANGE po {@code started_at} z PK
 * {@code (contact_id, started_at)}. PostgreSQL nie obsługuje standardowych JPA INSERT
 * na tabelach partycjonowanych z PK zawierającym kolumnę partycjonowania.
 * Dlatego operacje zapisu używają natywnego SQL przez {@link jakarta.persistence.EntityManager}.
 *
 * <p>Operacje na nagraniach (BE-010) używają {@link JdbcTemplate} – zachowane dla kompatybilności
 * z istniejącymi serwisami.
 *
 * <p>Operacje na RLS:
 * Metody publiczne wywołują {@link #setTenantContextInDb()} przed każdą operacją DB,
 * aby PostgreSQL Row Level Security mogło filtrować dane per tenant.
 */
@Slf4j
@Repository
class ContactRepository extends TenantAwareRepository {

  private final JdbcTemplate jdbcTemplate;
  private final ObjectMapper objectMapper;

  /**
   * BE-230 S5: how long {@link #assignIfQueued} waits for the per-agent advisory lock before it gives the agent up
   * ({@code AGENT_LOCK_TIMEOUT}). Holders keep the lock for a few milliseconds, so a hit means a stuck transaction;
   * kept short (same order as {@code dialer.campaign-lock.wait-ms}) so a RabbitMQ listener / ShedLock-held pass is
   * never parked behind it.
   */
  @Value("${agent-assignment.lock-timeout-ms:500}")
  private long agentLockTimeoutMs = 500;

  /** BE-317: how long {@link #lockCallSid} waits for the per-call advisory lock before it gives up. */
  @Value("${telephony.call-sid-lock.timeout-ms:5000}")
  private long callSidLockTimeoutMs = 5000;

  public ContactRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
    this.jdbcTemplate = jdbcTemplate;
    this.objectMapper = objectMapper;
  }

  // =========================================================================
  // BE-027: Odczyt kontaktów
  // =========================================================================

  /**
   * Pobiera kontakt po ID z zabezpieczeniem cross-tenant.
   *
   * <p>Używa JPQL – Hibernate odpytuje tabelę nadrzędną {@code contact},
   * która automatycznie deleguje do właściwej partycji.
   *
   * @param contactId UUID kontaktu
   * @param tenantId  UUID tenanta
   * @return Optional z kontaktem lub empty gdy nie istnieje lub inny tenant
   */
  @Transactional(readOnly = true)
  public Optional<Contact> findById(UUID contactId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    List<Contact> results = em.createQuery(
            "SELECT c FROM Contact c WHERE c.contactId = :contactId AND c.tenantId = :tenantId",
            Contact.class)
        .setParameter("contactId", contactId)
        .setParameter("tenantId", tenantId)
        .setMaxResults(1)
        .getResultList();

    return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
  }

  // =========================================================================
  // BE-027: Paginacja z filtrami
  // =========================================================================

  /**
   * Pobiera paginowaną listę kontaktów tenanta z opcjonalnymi filtrami.
   *
   * <p>Używa natywnego SQL z dynamicznymi warunkami WHERE. JPQL z opcjonalnymi
   * parametrami UUID/String i {@code :param IS NULL} powoduje błąd PostgreSQL
   * {@code lower(bytea) does not exist} przy Hibernate 6 – stąd natywny SQL
   * z jawnym CAST i null-check po stronie Java.
   *
   * <p>Sortowanie: {@code started_at DESC} – najnowsze kontakty pierwsze.
   *
   * @param tenantId      UUID tenanta
   * @param agentId       filtr po agencie (null = wszystkie)
   * @param customerId    filtr po kliencie (null = wszystkie)
   * @param status        filtr po statusie (null = wszystkie)
   * @param channel       filtr po kanale (null = wszystkie)
   * @param dateFrom      filtr od daty started_at (null = bez ograniczenia)
   * @param dateTo        filtr do daty started_at (null = bez ograniczenia)
   * @param queueId       filtr po kolejce – UUID jako String (null = wszystkie)
   * @param campaignId    filtr po kampanii – UUID jako String (null = wszystkie)
   * @param remoteAddress filtr ILIKE '%value%' po numerze telefonu (null = bez ograniczenia)
   * @param durationMin   filtr duration_seconds >= durationMin (null = bez ograniczenia)
   * @param durationMax   filtr duration_seconds <= durationMax (null = bez ograniczenia)
   * @param page          numer strony (0-based)
   * @param size          rozmiar strony
   * @return lista kontaktów spełniających kryteria
   */
  @Transactional(readOnly = true)
  public List<Contact> findContacts(UUID tenantId, UUID agentId, UUID customerId,
      String status, String channel,
      java.time.LocalDate dateFrom, java.time.LocalDate dateTo,
      String queueId, String campaignId, String remoteAddress,
      Integer durationMin, Integer durationMax,
      int page, int size) {
    setTenantContextInDb(tenantId);

    long offset = (long) page * size;
    log.debug("[ContactRepo] Lista kontaktów: tenant={}, agentId={}, customerId={}, status={}, " +
            "channel={}, queueId={}, campaignId={}, remoteAddress={}, durationMin={}, durationMax={}, " +
            "page={}, size={}",
        tenantId, agentId, customerId, status, channel,
        queueId, campaignId, PhoneMasking.mask(remoteAddress), durationMin, durationMax, page, size);

    StringBuilder sql = buildBaseSelectSql();
    Map<String, Object> params = buildBaseParams(tenantId);
    appendFilterConditions(sql, params, agentId, customerId, status, channel, dateFrom, dateTo,
        queueId, campaignId, remoteAddress, durationMin, durationMax);
    sql.append(" ORDER BY started_at DESC LIMIT :size OFFSET :offset");
    params.put("size", size);
    params.put("offset", offset);

    @SuppressWarnings("unchecked")
    List<Contact> results = buildTypedNativeQuery(sql.toString(), Contact.class, params).getResultList();

    log.debug("[ContactRepo] Znaleziono {} kontaktów (page={}, size={})", results.size(), page, size);
    return results;
  }

  /**
   * Zlicza kontakty tenanta z opcjonalnymi filtrami – do metadanych paginacji.
   *
   * @param tenantId      UUID tenanta
   * @param agentId       filtr po agencie (null = wszystkie)
   * @param customerId    filtr po kliencie (null = wszystkie)
   * @param status        filtr po statusie (null = wszystkie)
   * @param channel       filtr po kanale (null = wszystkie)
   * @param dateFrom      filtr od daty started_at (null = bez ograniczenia)
   * @param dateTo        filtr do daty started_at (null = bez ograniczenia)
   * @param queueId       filtr po kolejce – UUID jako String (null = wszystkie)
   * @param campaignId    filtr po kampanii – UUID jako String (null = wszystkie)
   * @param remoteAddress filtr ILIKE '%value%' po numerze telefonu (null = bez ograniczenia)
   * @param durationMin   filtr duration_seconds >= durationMin (null = bez ograniczenia)
   * @param durationMax   filtr duration_seconds <= durationMax (null = bez ograniczenia)
   * @return łączna liczba kontaktów spełniających kryteria
   */
  @Transactional(readOnly = true)
  public long countContacts(UUID tenantId, UUID agentId, UUID customerId,
      String status, String channel,
      java.time.LocalDate dateFrom, java.time.LocalDate dateTo,
      String queueId, String campaignId, String remoteAddress,
      Integer durationMin, Integer durationMax) {
    setTenantContextInDb(tenantId);

    StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM contact WHERE tenant_id = CAST(:tenantId AS uuid)");
    Map<String, Object> params = buildBaseParams(tenantId);
    appendFilterConditions(sql, params, agentId, customerId, status, channel, dateFrom, dateTo,
        queueId, campaignId, remoteAddress, durationMin, durationMax);

    Number count = (Number)buildTypedNativeQuery(sql.toString(), null, params).getSingleResult();
    return count.longValue();
  }

  /**
   * Pobiera historię kontaktów klienta z paginacją.
   *
   * <p>Używa indeksu {@code idx_contact_customer_history} (tenant_id, customer_id, started_at DESC).
   *
   * @param customerId UUID klienta
   * @param tenantId   UUID tenanta
   * @param page       numer strony (0-based)
   * @param size       rozmiar strony
   * @return lista kontaktów klienta posortowana od najnowszych
   */
  @Transactional(readOnly = true)
  public List<Contact> findByCustomerId(UUID customerId, UUID tenantId, int page, int size) {
    setTenantContextInDb(tenantId);

    long offset = (long) page * size;
    log.debug("[ContactRepo] Historia klienta: customerId={}, tenant={}, page={}, size={}",
        customerId, tenantId, page, size);

    @SuppressWarnings("unchecked")
    List<Contact> results = em.createNativeQuery(
            """
                SELECT * FROM contact
                WHERE tenant_id  = CAST(:tenantId AS uuid)
                  AND customer_id = CAST(:customerId AS uuid)
                ORDER BY started_at DESC
                LIMIT :size OFFSET :offset
                """,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("customerId", customerId.toString())
        .setParameter("size", size)
        .setParameter("offset", offset)
        .getResultList();

    log.debug("[ContactRepo] Znaleziono {} kontaktów dla klienta {}", results.size(), customerId);
    return results;
  }

  /**
   * Zlicza kontakty klienta – do metadanych paginacji historii.
   *
   * @param customerId UUID klienta
   * @param tenantId   UUID tenanta
   * @return łączna liczba kontaktów klienta
   */
  @Transactional(readOnly = true)
  public long countByCustomerId(UUID customerId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    Number count = (Number)em.createNativeQuery(
            """
                SELECT COUNT(*) FROM contact
                WHERE tenant_id  = CAST(:tenantId AS uuid)
                  AND customer_id = CAST(:customerId AS uuid)
                """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("customerId", customerId.toString())
        .getSingleResult();

    return count.longValue();
  }

  // =========================================================================
  // Twilio session resolution – mapowanie contactId ↔ callSid
  // =========================================================================

  /**
   * Zwraca Twilio Call SID przechowywany w {@code channel_metadata->>'sip_call_id'}
   * dla danego contactId.
   *
   * <p>Używane przez {@code AgentCallController} do tłumaczenia UUID kontaktu
   * (wysyłanego przez frontend) na Twilio CallSid (CA...) wymaganego przez adapter.
   *
   * @param contactId UUID kontaktu
   * @param tenantId  UUID tenanta
   * @return Optional z Twilio CallSid lub empty gdy kontakt nie istnieje lub brak sip_call_id
   */
  @Transactional(readOnly = true)
  public Optional<String> findCallSidByContactId(UUID contactId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    List<?> results = em.createNativeQuery("""
            SELECT channel_metadata->>'sip_call_id'
            FROM contact
            WHERE contact_id = CAST(:contactId AS uuid)
              AND tenant_id  = CAST(:tenantId AS uuid)
            """)
        .setParameter("contactId", contactId.toString())
        .setParameter("tenantId", tenantId.toString())
        .setMaxResults(1)
        .getResultList();

    if (results.isEmpty() || results.get(0) == null) {
      return Optional.empty();
    }
    return Optional.of(results.get(0).toString());
  }

  /**
   * Zwraca contactId dla kontaktu z danym Twilio Call SID w {@code channel_metadata->>'sip_call_id'}.
   *
   * <p>Używane przez {@code TwilioTelephonyAdapter.handleWebhookStatusUpdate()} do wykrycia
   * czy contact został już utworzony przez webhook {@code /voice} przed wywołaniem StatusCallback.
   * Zapobiega tworzeniu duplikatów rekordów contact.
   *
   * @param callSid  Twilio Call SID (CA...)
   * @param tenantId UUID tenanta
   * @return Optional z UUID contactId lub empty gdy brak kontaktu dla tego callSid
   */
  @Transactional(readOnly = true)
  public Optional<UUID> findContactIdByCallSid(String callSid, UUID tenantId) {
    setTenantContextInDb(tenantId);

    List<?> results = em.createNativeQuery("""
            SELECT contact_id
            FROM contact
            WHERE channel_metadata->>'sip_call_id' = :callSid
              AND tenant_id = CAST(:tenantId AS uuid)
            """)
        .setParameter("callSid", callSid)
        .setParameter("tenantId", tenantId.toString())
        .setMaxResults(1)
        .getResultList();

    if (results.isEmpty() || results.get(0) == null) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(results.get(0).toString()));
  }

  /**
   * BE-317: serialises the creation of the contact of one inbound call. Takes a transaction-scoped advisory lock
   * keyed on tenant + Call SID (a unique index is impossible: {@code contact} is partitioned), so that concurrent
   * deliveries of the same voice webhook wait for each other and the later ones see the contact of the first.
   * Released at commit/rollback of the surrounding transaction, which must also hold the insert.
   *
   * @throws IllegalStateException when called outside a transaction (the lock would be released at once)
   */
  @Transactional
  public void lockCallSid(String callSid, UUID tenantId) {
    assertSameTenant(tenantId);
    if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("lockCallSid requires an active transaction");
    }
    setTenantContextInDb(tenantId);
    // Bounded wait (like AGENT_LOCK_TIMEOUT of BE-230): a holder that is stuck must not park the webhook thread until
    // Twilio gives up. On expiry PostgreSQL raises lock_not_available (55P03), the surrounding transaction is aborted
    // and the voice webhook falls back to its degraded mode. set_config(..., true) is transaction-local; the previous
    // value is restored once the lock is held.
    String previous = jdbcTemplate.queryForObject("SELECT current_setting('lock_timeout')", String.class);
    jdbcTemplate.queryForObject("SELECT set_config('lock_timeout', ?, true)", String.class,
        Math.max(1, callSidLockTimeoutMs) + "ms");
    jdbcTemplate.queryForRowSet("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
        "contact_call_sid:" + tenantId + ":" + callSid);
    jdbcTemplate.queryForObject("SELECT set_config('lock_timeout', ?, true)", String.class, previous);
  }

  /**
   * Like {@link #findContactIdByCallSid} but only among contacts started in the last 24 hours, so that the planner can
   * prune the partitions. For the voice webhook / status callback, where the contact being looked for was created
   * moments earlier. Not for late callbacks (recordings) that may come after a longer time.
   */
  @Transactional(readOnly = true)
  public Optional<UUID> findRecentContactIdByCallSid(String callSid, UUID tenantId) {
    setTenantContextInDb(tenantId);

    List<?> results = em.createNativeQuery("""
            SELECT contact_id
            FROM contact
            WHERE channel_metadata->>'sip_call_id' = :callSid
              AND tenant_id = CAST(:tenantId AS uuid)
              AND started_at >= now() - interval '24 hours'
            ORDER BY started_at
            """)
        .setParameter("callSid", callSid)
        .setParameter("tenantId", tenantId.toString())
        .setMaxResults(1)
        .getResultList();

    if (results.isEmpty() || results.get(0) == null) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(results.get(0).toString()));
  }

  /**
   * Zapisuje Twilio Conference SID do {@code channel_metadata->>'conference_sid'} kontaktu
   * identyfikowanego przez {@code sip_call_id} (Call SID).
   *
   * <p>Wywoływane przez {@code TwilioWebhookController.handleStatusCallback()} gdy Twilio
   * wysyła StatusCallback z parametrem {@code ConferenceSid} dla połączenia biorącego udział
   * w konferencji. Dzięki temu nagranie konferencji może być później powiązane z kontaktem
   * przez {@code TwilioRecordingDownloadService}, który przy braku callSid odczytuje
   * FriendlyName konferencji przez Twilio API w wątku {@code @Async}.
   *
   * <p>Operacja jest idempotentna – wielokrotne wywołanie z tym samym conferenceSid
   * nie zmienia wyniku (PostgreSQL jsonb {@code ||} operator nadpisuje klucz).
   *
   * @param callSid       Twilio Call SID (CA...) – identyfikuje rekord contact przez sip_call_id
   * @param conferenceSid Twilio Conference SID (CF...) – zapisywany do channel_metadata
   * @param tenantId      UUID tenanta
   * @return id of the anonymised contact whose write was skipped (BE-374), or {@code null} otherwise
   */
  @Transactional
  public UUID updateConferenceSidInMetadata(String callSid, String conferenceSid, UUID tenantId) {
    setTenantContextInDb(tenantId);

    // BE-374: no writer touches channel_metadata of an anonymised contact (explicit marker, not metadata shape).
    // Defence-in-depth: in production anonymize_customer sets channel_metadata='{}', so a really anonymised contact does
    // not match on sip_call_id and lands in the "not found" warning below; the skip branch is rarely reached.
    int updated = jdbcTemplate.update(
        """
            UPDATE contact
            SET channel_metadata = channel_metadata || jsonb_build_object('conference_sid', CAST(? AS text)),
                updated_at = NOW()
            WHERE channel_metadata->>'sip_call_id' = ?
              AND tenant_id = CAST(? AS uuid)
              AND anonymized_at IS NULL
            """,
        conferenceSid,
        callSid,
        tenantId.toString()
    );

    if (updated == 0) {
      List<UUID> anonymised = jdbcTemplate.queryForList(
          "SELECT contact_id FROM contact WHERE channel_metadata->>'sip_call_id' = ? "
              + "AND tenant_id = CAST(? AS uuid) AND anonymized_at IS NOT NULL LIMIT 1",
          UUID.class, callSid, tenantId.toString());
      if (!anonymised.isEmpty()) {
        return anonymised.get(0);
      }
      log.warn("[ContactRepository] Nie znaleziono kontaktu do aktualizacji conference_sid: " +
               "callSid={}, conferenceSid={}, tenantId={}", callSid, conferenceSid, tenantId);
    } else {
      log.debug("[ContactRepository] Zaktualizowano conference_sid w channel_metadata: " +
                "callSid={}, conferenceSid={}", callSid, conferenceSid);
    }
    return null;
  }

  /**
   * Uzupełnia {@code channel_metadata->>'sip_call_id'} dla kontaktu wychodzącego (OUTBOUND),
   * który został utworzony przed inicjacją połączenia Twilio i nie ma jeszcze callSid.
   *
   * <p>Dla połączeń wychodzących inicjowanych przez dialer rekord {@code contact} jest tworzony
   * przez {@code TwilioTelephonyAdapter.persistOutboundContact()} PRZED wywołaniem Twilio API,
   * więc {@code sip_call_id} jest null. Gdy pierwszy StatusCallback (initiated/ringing) dotrze
   * z Twilio, callSid jest już znany i należy go backfillować, aby:
   * <ul>
   *   <li>{@code findContactIdByCallSid} mógł znaleźć kontakt po callSid</li>
   *   <li>{@code updateConferenceSidInMetadata} mógł powiązać nagranie konferencji</li>
   *   <li>Inne ścieżki korzystające z sip_call_id działały poprawnie</li>
   * </ul>
   *
   * <p>Identyfikuje rekord kontaktu wychodzącego przez jego UUID (contactId) przekazany
   * z sesji połączenia. Operacja jest idempotentna – wielokrotne wywołanie z tym samym
   * callSid nie zmienia wyniku.
   *
   * @param contactId UUID rekordu contact (z sesji połączenia)
   * @param callSid   Twilio Call SID (CA...) do zapisania jako sip_call_id
   * @param tenantId  UUID tenanta
   */
  @Transactional
  public void backfillCallSidInMetadata(UUID contactId, String callSid, UUID tenantId) {
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update(
        """
            UPDATE contact
            SET channel_metadata = COALESCE(channel_metadata, '{}'::jsonb)
                                   || jsonb_build_object('sip_call_id', CAST(? AS text)),
                updated_at = NOW()
            WHERE contact_id = CAST(? AS uuid)
              AND tenant_id  = CAST(? AS uuid)
              AND anonymized_at IS NULL
              AND (channel_metadata->>'sip_call_id' IS NULL
                   OR channel_metadata->>'sip_call_id' = '')
            """,
        callSid,
        contactId.toString(),
        tenantId.toString()
    );

    if (updated > 0) {
      log.info("[ContactRepository] Backfill sip_call_id: contactId={}, callSid={}, tenant={}",
          contactId, callSid, tenantId);
    } else {
      log.debug("[ContactRepository] Backfill sip_call_id pominięty (już ustawiony, brak rekordu lub kontakt zanonimizowany – BE-314): " +
                "contactId={}, callSid={}", contactId, callSid);
    }
  }

  // =========================================================================
  // BE-027: Zapis – natywny INSERT (wymagany dla tabel partycjonowanych)
  // =========================================================================

  /**
   * Tworzy nowy kontakt przez natywny INSERT.
   *
   * <p>Standardowy JPA persist nie działa na tabelach partycjonowanych PostgreSQL
   * z PK zawierającym kolumnę partycjonowania {@code started_at}.
   * Natywny INSERT pozwala PostgreSQL wybrać właściwą partycję na podstawie {@code started_at}.
   *
   * <p>Przed zapisem wywołuje {@code assertSameTenant()} dla bezpieczeństwa cross-tenant.
   *
   * <p><strong>UWAGA dot. typów kolumn:</strong> {@code channel}, {@code direction} i {@code status}
   * były ENUMami w V007, ale V025 skonwertowało je do {@code VARCHAR + CHECK constraint}.
   * Dlatego INSERT używa {@code CAST(:x AS VARCHAR)} zamiast dawnych typów
   * {@code contact_channel}, {@code contact_direction}, {@code contact_status} – te typy
   * nie istnieją po V025 i spowodowałyby błąd {@code type does not exist}.
   *
   * <p><strong>BE-222:</strong> {@code created_at} (and {@code updated_at}, when the caller expects it to be
   * set) are stamped by the database ({@code NOW()} = start of the writing transaction), NOT taken from the
   * entity: a Java {@code Instant.now()} taken before the transaction would be earlier than its
   * {@code xact_start} and weaken the ETL CDC guard (oldest open write transaction). The values the database
   * chose are read back with {@code RETURNING} and written into the passed entity, so callers reading
   * {@code getCreatedAt()} after the insert never see a stale / null value. {@code updated_at} is
   * {@code NOW()} when the entity carries a non-null {@code updatedAt}, otherwise it stays {@code NULL}
   * (as before; an explicit, bound flag - not text templating). {@code NOW()} (not {@code clock_timestamp()}) is
   * deliberate here: a single row has no intra-batch ordering concern, and {@code created_at == updated_at} stays
   * exact. The ordered bulk path ({@code campaign_contact} import) uses {@code clock_timestamp()} instead.
   * Other time columns (started_at, queued_at, ...) are business data and stay application-supplied.
   *
   * @param contact encja kontaktu do zapisu (contactId musi być ustawiony)
   * @return przekazana encja z uzupełnionymi {@code createdAt}/{@code updatedAt} (trigger oblicza duration_seconds przy UPDATE)
   */
  @Transactional
  public Contact insert(Contact contact) {
    assertSameTenant(contact.getTenantId());
    setTenantContextInDb(contact.getTenantId());

    log.info("[ContactRepo] Tworzenie kontaktu: tenant={}, channel={}, direction={}",
        contact.getTenantId(), contact.getChannel(), contact.getDirection());

    // Explicit rule: updated_at is stamped only when the caller marked the entity with a non-null updatedAt.
    boolean stampUpdatedAt = contact.getUpdatedAt() != null;

    @SuppressWarnings("unchecked")
    List<Object[]> stamped = em.createNativeQuery("""
            INSERT INTO contact (
                contact_id, tenant_id, customer_id, agent_id, queue_id, campaign_id,
                channel, direction, status, remote_address,
                queued_at, assigned_at, started_at, ended_at,
                duration_seconds, disposition_code, notes, recording_url,
                channel_metadata, created_at, updated_at, callback_id,
                transferred_from_contact_id, campaign_contact_record_id
            ) VALUES (
                CAST(:contactId AS uuid),
                CAST(:tenantId AS uuid),
                CAST(:customerId AS uuid),
                CAST(:agentId AS uuid),
                CAST(:queueId AS uuid),
                CAST(:campaignId AS uuid),
                CAST(:channel AS VARCHAR),
                CAST(:direction AS VARCHAR),
                CAST(:status AS VARCHAR),
                :remoteAddress,
                :queuedAt,
                :assignedAt,
                :startedAt,
                :endedAt,
                :durationSeconds,
                :dispositionCode,
                :notes,
                :recordingUrl,
                CAST(:channelMetadata AS jsonb),
                NOW(),
                CASE WHEN CAST(:stampUpdatedAt AS boolean) THEN NOW() END,
                CAST(:callbackId AS uuid),
                CAST(:transferredFromContactId AS uuid),
                CAST(:campaignContactRecordId AS uuid)
            )
            RETURNING created_at, updated_at
            """)
        .setParameter("stampUpdatedAt", stampUpdatedAt)
        .setParameter("contactId", contact.getContactId().toString())
        .setParameter("tenantId", contact.getTenantId().toString())
        .setParameter("customerId", uuidToString(contact.getCustomerId()))
        .setParameter("agentId", uuidToString(contact.getAgentId()))
        .setParameter("queueId", uuidToString(contact.getQueueId()))
        .setParameter("campaignId", uuidToString(contact.getCampaignId()))
        .setParameter("channel", contact.getChannel())
        .setParameter("direction", contact.getDirection())
        .setParameter("status", contact.getStatus())
        .setParameter("remoteAddress", contact.getRemoteAddress())
        .setParameter("queuedAt", contact.getQueuedAt())
        .setParameter("assignedAt", contact.getAssignedAt())
        .setParameter("startedAt", contact.getStartedAt())
        .setParameter("endedAt", contact.getEndedAt())
        .setParameter("durationSeconds", contact.getDurationSeconds())
        .setParameter("dispositionCode", contact.getDispositionCode())
        .setParameter("notes", contact.getNotes())
        .setParameter("recordingUrl", contact.getRecordingUrl())
        .setParameter("channelMetadata", channelMetadataToJson(contact.getChannelMetadata()))
        .setParameter("callbackId", uuidToString(contact.getCallbackId()))
        .setParameter("transferredFromContactId", uuidToString(contact.getTransferredFromContactId()))
        .setParameter("campaignContactRecordId", uuidToString(contact.getCampaignContactRecordId()))
        .getResultList();

    Object[] row = stamped.get(0);
    contact.setCreatedAt(toInstant(row[0]));
    contact.setUpdatedAt(row[1] != null ? toInstant(row[1]) : null);

    log.info("[ContactRepo] Kontakt utworzony: contactId={}, tenant={}",
        contact.getContactId(), contact.getTenantId());
    return contact;
  }

  /**
   * Terminal contact states - single source of truth shared with {@code ContactServiceImpl}
   * (idempotency checks) and the SQL of {@link #abandonIfOpen} so the two cannot drift apart.
   * Fixed literals only (never request data), hence safe to inline into SQL.
   */
  public static final java.util.Set<String> TERMINAL_CONTACT_STATUSES =
      java.util.Set.of("COMPLETED", "ABANDONED", "NOT_REACHED", "ERROR");

  private static final String TERMINAL_STATUSES_SQL_LIST = "'COMPLETED', 'ABANDONED', 'NOT_REACHED', 'ERROR'";

  // =========================================================================
  // BE-209: Partial / conditional writes (replaces the full-row BE-027 update)
  // =========================================================================
  //
  // The former general update(Contact) wrote EVERY column from an entity snapshot, so a stale snapshot could
  // overwrite agent_id / status changed in the meantime (assignIfQueued, resetAssignmentIfAssigned, ...).
  // Every method below writes only the columns its operation owns and carries the precondition in the WHERE
  // clause (compare-and-set), so the row count tells the caller whether the precondition still held.
  // started_at (the partition key from the entity the caller read) prunes the partitioned table.

  /**
   * PATCH-style write used by {@code updateContact}: sets ONLY the non-null fields of {@code patch} and only
   * when the row still has the status and agent the caller based its decision on (compare-and-set against
   * the snapshot). {@code agent_id}/{@code status} are therefore never overwritten with a stale value, and
   * when the patch changes them the transition is conditional.
   *
   * @param snapshot entity as read by the caller (contactId, tenantId, startedAt, status, agentId are used)
   * <p>The status/agent compare-and-set is applied only when the patch itself changes {@code status} or
   * {@code agent_id}; otherwise the row is matched by tenant/id/started_at only.
   *
   * @return updated rows (0 = not found, other tenant, anonymised contact for a patch that writes personal data
   *     (BE-374), or (for status/agent patches) status/agent changed concurrently)
   */
  @Transactional
  public int patchIfUnchanged(Contact snapshot, ContactPatch patch) {
    Objects.requireNonNull(snapshot.getStartedAt(), "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(snapshot.getTenantId());
    setTenantContextInDb(snapshot.getTenantId());

    // Only fixed SQL fragments are appended; all values are bound parameters.
    StringBuilder sql = new StringBuilder("UPDATE contact SET updated_at = NOW()");
    List<Object> args = new ArrayList<>();
    if (patch.agentId() != null) {
      sql.append(", agent_id = ?::uuid");
      args.add(patch.agentId().toString());
    }
    if (patch.status() != null) {
      sql.append(", status = ?");
      args.add(patch.status());
    }
    if (patch.assignedAt() != null) {
      sql.append(", assigned_at = ?");
      args.add(java.sql.Timestamp.from(patch.assignedAt()));
    }
    if (patch.endedAt() != null) {
      sql.append(", ended_at = ?");
      args.add(java.sql.Timestamp.from(patch.endedAt()));
    }
    if (patch.remoteAddress() != null) {
      sql.append(", remote_address = ?");
      args.add(patch.remoteAddress());
    }
    if (patch.channelMetadata() != null) {
      sql.append(", channel_metadata = ?::jsonb");
      args.add(channelMetadataToJson(patch.channelMetadata()));
    }
    sql.append(" WHERE contact_id = ?::uuid AND tenant_id = ?::uuid AND started_at = ?");
    args.add(snapshot.getContactId().toString());
    args.add(snapshot.getTenantId().toString());
    args.add(java.sql.Timestamp.from(snapshot.getStartedAt()));
    // BE-374: personal data (remote_address, channel_metadata) must not be written to a contact whose data subject was
    // anonymised. The guard is part of the UPDATE, so it is atomic against anonymize_customer (same row: one of the two
    // waits for the other and re-checks the row). Status / agent / time changes are not personal data and stay allowed.
    if (patch.writesPersonalData()) {
      sql.append(" AND anonymized_at IS NULL");
    }
    // CAS on status/agent_id only when the patch touches them. A patch of independent columns
    // (remote_address, channel_metadata, assigned_at, ended_at) does not depend on who owns the contact
    // right now, so a concurrent hold/resume/transfer must not turn it into a spurious 409.
    if (patch.status() != null || patch.agentId() != null) {
      sql.append(" AND status = ?");
      args.add(snapshot.getStatus());
      if (snapshot.getAgentId() == null) {
        sql.append(" AND agent_id IS NULL");
      } else {
        sql.append(" AND agent_id = ?::uuid");
        args.add(snapshot.getAgentId().toString());
      }
    }

    int updated = jdbcTemplate.update(sql.toString(), args.toArray());

    // Trigger fn_contact_on_update recomputes duration_seconds; drop L1 so the next read sees it.
    em.flush();
    em.clear();

    log.debug("[ContactRepo] patchIfUnchanged: contactId={}, rows={}", snapshot.getContactId(), updated);
    return updated;
  }

  /**
   * Sets disposition code and notes ONLY (never {@code agent_id}/{@code status}) on a contact that is not
   * {@code QUEUED}/{@code ACTIVE} any more than when the caller validated it, and that is still held by the
   * agent the ownership check was done against.
   *
   * <p>BE-374: non-blank {@code notes} are free text that may hold personal data, so they are written only while the
   * contact is not anonymised ({@code anonymized_at IS NULL}, atomic in the same UPDATE). Null or blank notes (the
   * frontend sends {@code ""} for a disposition without a note) carry nothing and are always written.
   *
   * @param expectedAgentId owner seen by the caller's ownership check ({@code null} = unowned)
   * @return updated rows (0 = not found, now QUEUED/ACTIVE, owner changed concurrently, or anonymised with
   *     non-blank notes)
   */
  @Transactional
  public int setDispositionIfNotActive(UUID contactId, UUID tenantId, Instant startedAt, UUID expectedAgentId,
                                       String dispositionCode, String notes) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    List<Object> args = new ArrayList<>(Arrays.asList(dispositionCode, notes, contactId.toString(),
        tenantId.toString(), java.sql.Timestamp.from(startedAt)));
    String agentCondition;
    if (expectedAgentId == null) {
      agentCondition = "agent_id IS NULL";
    } else {
      agentCondition = "agent_id = ?::uuid";
      args.add(expectedAgentId.toString());
    }

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET disposition_code = ?,
                   notes            = ?,
                   updated_at       = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND started_at = ?
               AND status NOT IN ('QUEUED', 'ACTIVE')
               AND %s
               %s
            """.formatted(agentCondition, notes != null && !notes.isBlank() ? "AND anonymized_at IS NULL" : ""), args.toArray());

    em.flush();
    em.clear();

    log.debug("[ContactRepo] setDispositionIfNotActive: contactId={}, rows={}", contactId, updated);
    return updated;
  }

  /**
   * Abandons a contact that is not in a terminal state ({@link #TERMINAL_CONTACT_STATUSES}) and is still held by the agent the
   * caller's ownership check was done against. Writes status + ended_at only; {@code agent_id} is untouched.
   *
   * @param expectedAgentId owner seen by the caller's ownership check ({@code null} = unowned)
   * @return updated rows (0 = not found, already terminal - COMPLETED/ABANDONED/NOT_REACHED/ERROR are never overwritten - or owner changed concurrently)
   */
  @Transactional
  public int abandonIfOpen(UUID contactId, UUID tenantId, Instant startedAt, UUID expectedAgentId,
                           Instant endedAt) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    List<Object> args = new ArrayList<>(List.of(java.sql.Timestamp.from(endedAt), contactId.toString(),
        tenantId.toString(), java.sql.Timestamp.from(startedAt)));
    String agentCondition;
    if (expectedAgentId == null) {
      agentCondition = "agent_id IS NULL";
    } else {
      agentCondition = "agent_id = ?::uuid";
      args.add(expectedAgentId.toString());
    }

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET status     = 'ABANDONED',
                   ended_at   = ?,
                   updated_at = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND started_at = ?
               AND status NOT IN (%s)
               AND %s
            """.formatted(TERMINAL_STATUSES_SQL_LIST, agentCondition), args.toArray());

    em.flush();
    em.clear();

    log.debug("[ContactRepo] abandonIfOpen: contactId={}, rows={}", contactId, updated);
    return updated;
  }

  /**
   * Abandons a contact that is STILL {@code QUEUED} (stale-queue cleanup). Writes status + ended_at only, so
   * an assignment that happened after the candidate list was read (status moved to ASSIGNED) is not undone.
   *
   * @param queuedAt {@code queued_at} from the candidate snapshot ({@code null} allowed)
   * @return updated rows (0 = no longer QUEUED, re-queued since the snapshot, or not found)
   */
  @Transactional
  public int abandonIfStillQueued(UUID contactId, UUID tenantId, Instant startedAt, Instant queuedAt,
                                  Instant endedAt) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    // queued_at is compared with IS NOT DISTINCT FROM (the column is nullable): a contact that was released and
    // re-queued (BE-160 resets queued_at) after the candidate list was read is not the stale one we saw.
    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET status     = 'ABANDONED',
                   ended_at   = ?,
                   updated_at = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND started_at = ?
               AND status     = 'QUEUED'
               AND queued_at IS NOT DISTINCT FROM ?::timestamptz
            """,
        java.sql.Timestamp.from(endedAt), contactId.toString(), tenantId.toString(),
        java.sql.Timestamp.from(startedAt), queuedAt == null ? null : java.sql.Timestamp.from(queuedAt));

    em.flush();
    em.clear();

    log.debug("[ContactRepo] abandonIfStillQueued: contactId={}, rows={}", contactId, updated);
    return updated;
  }

  // =========================================================================
  // BE-113: Retencja – usuwanie batchowane (EPIC-29)
  // =========================================================================

  /**
   * Usuwa batch kontaktów tenanta starszych niż {@code cutoff} (retencja EPIC-29, BE-113 –
   * kategoria CONTACT_INTERACTIONS).
   *
   * <p><strong>Dlaczego nie {@code ctid IN (SELECT ctid ...)}:</strong> na tabeli partycjonowanej
   * fizyczny identyfikator {@code ctid} (blok, offset) NIE jest unikalny globalnie – ta sama para
   * współrzędnych może wystąpić jednocześnie w wielu różnych partycjach. Zweryfikowano empirycznie
   * na tym schemacie: {@code DELETE ... WHERE ctid IN (subquery ograniczone do jednego tenanta i
   * jednej partycji, LIMIT 100)} usunęło rekordy z INNYCH partycji (różne miesiące) należące do
   * INNEGO tenanta – identyczna liczba ({@code ctid}) trafiona losowo w innej partycji. Zamiast
   * tego zapytanie identyfikuje wiersze do usunięcia przez pełny klucz główny
   * {@code (contact_id, started_at)} – {@code started_at} jest kolumną partycjonowania, więc
   * PostgreSQL poprawnie kieruje DELETE do właściwej partycji dla każdego wiersza z osobna.
   *
   * <p>Zwraca listę usuniętych {@code contactId} – potrzebną wywołującemu do dalszego czyszczenia
   * referencji bez fizycznego FK ({@code email_message.contact_id}/{@code social_message.contact_id}
   * → NULL, patrz {@code EmailMessageService#detachContactReferences}/{@code SocialMessageService}).
   *
   * @param tenantId  UUID tenanta
   * @param cutoff    granica czasowa – usuwane są kontakty z {@code started_at < cutoff}
   * @param batchSize maksymalna liczba wierszy usuwanych w jednym wywołaniu (rozmiar {@code LIMIT})
   * @return lista UUID usuniętych kontaktów – pusta gdy brak kwalifikujących się wierszy
   */
  @Transactional
  public List<UUID> deleteBatchOlderThan(UUID tenantId, Instant cutoff, int batchSize) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    @SuppressWarnings("unchecked")
    List<Object> results = em.createNativeQuery("""
            WITH batch AS (
                SELECT contact_id, started_at FROM contact
                WHERE tenant_id = CAST(:tenantId AS uuid) AND started_at < :cutoff
                ORDER BY started_at
                LIMIT :batchSize
            )
            DELETE FROM contact c
            USING batch b
            WHERE c.contact_id = b.contact_id AND c.started_at = b.started_at
            RETURNING c.contact_id
            """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("cutoff", cutoff)
        .setParameter("batchSize", batchSize)
        .getResultList();

    List<UUID> deletedIds = results.stream()
        .map(row -> row instanceof UUID uuid ? uuid : UUID.fromString(row.toString()))
        .toList();

    log.info("[ContactRepo] Purge batch: tenant={}, cutoff={}, usunięto={}", tenantId, cutoff, deletedIds.size());
    return deletedIds;
  }

  // =========================================================================
  // BE-126: Retencja – usuwanie kontaktów WRAZ z wiadomościami (EPIC-30, flaga
  // retention.purge.delete-messages=true)
  // =========================================================================

  /** SQL pierwszej strony (brak kursora) — package-private dla testu EXPLAIN. */
  static final String FIND_CONTACT_IDS_OLDER_THAN_FIRST_PAGE_SQL = """
      SELECT contact_id, started_at
      FROM contact
      WHERE tenant_id = CAST(:tenantId AS uuid)
        AND started_at < :cutoff
      ORDER BY started_at, contact_id
      LIMIT :batchSize
      """;

  /** SQL kolejnych stron (kursor keyset) — package-private dla testu EXPLAIN. */
  static final String FIND_CONTACT_IDS_OLDER_THAN_NEXT_PAGE_SQL = """
      SELECT contact_id, started_at
      FROM contact
      WHERE tenant_id = CAST(:tenantId AS uuid)
        AND started_at < :cutoff
        AND (started_at, contact_id) > (:cursorStartedAt, CAST(:cursorContactId AS uuid))
      ORDER BY started_at, contact_id
      LIMIT :batchSize
      """;

  /**
   * Zwraca stronę kandydatów do usunięcia — retencja CONTACT_INTERACTIONS (BE-126, ścieżka z flagą
   * {@code retention.purge.delete-messages=true}). W odróżnieniu od {@link #deleteBatchOlderThan}
   * NIC nie usuwa: wywołujący ({@code RetentionPurgeServiceImpl}) najpierw usuwa wiadomości
   * powiązane z kandydatami ({@code EmailMessageService}/{@code SocialMessageService#purgeByContactIds}),
   * a dopiero potem kontakty spoza zablokowanych ({@link #deleteContacts}) — kolejność „dzieci przed
   * rodzicem" (DESIGN R3).
   *
   * <p><strong>Strategia H-1 (head-of-line blocking, code review BE-125):</strong> porządek jest
   * deterministyczny ({@code ORDER BY started_at, contact_id} — {@code started_at} sam w sobie nie
   * jest unikalny) i wspiera stronicowanie keyset przez {@code cursor}: strona zaczyna się ŚCIŚLE PO
   * ostatnim kandydacie poprzedniej strony, niezależnie od tego, czy ten kandydat został faktycznie
   * usunięty, czy zablokowany (porażka S3/RLS). Dzięki temu kontakt trwale zablokowany NIE jest
   * zwracany ponownie i nie zatrzymuje purge kontaktów młodszych — terminacja pętli wywołującego nie
   * zależy od liczby faktycznie usuniętych kontaktów w stronie (może być 0, gdy cała strona jest
   * zablokowana), tylko od wyczerpania kandydatów, co ta metoda gwarantuje strukturalnie (predykat
   * {@code >} wyklucza już zwrócone wiersze, więc każda kolejna strona jest rozłączna z poprzednimi).
   *
   * <p>Brak indeksu pokrywającego {@code (tenant_id, started_at, contact_id)} bez dodatkowego filtra
   * — identyczna sytuacja jak w {@link #deleteBatchOlderThan} (partycjonowanie po {@code started_at}
   * ogranicza skan do partycji sprzed {@code cutoff}, sortowanie/LIMIT dogrywa planner). Ten ticket
   * nie wymaga nowej migracji (brak nowych kolumn/tabel/indeksów).
   *
   * @param tenantId  UUID tenanta
   * @param cutoff    granica czasowa – kandydują kontakty z {@code started_at < cutoff}
   * @param cursor    ostatni kandydat poprzedniej strony ({@code null} dla pierwszej strony)
   * @param batchSize maksymalna liczba kandydatów na stronę
   * @return strona kandydatów posortowana rosnąco po {@code (started_at, contact_id)} – pusta, gdy
   *         nie ma więcej kandydatów; {@code page.size() < batchSize} sygnalizuje ostatnią stronę
   */
  @Transactional(readOnly = true)
  public List<ContactPurgeCandidate> findContactIdsOlderThan(
      UUID tenantId, Instant cutoff, ContactPurgeCandidate cursor, int batchSize) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    var query = cursor == null
        ? em.createNativeQuery(FIND_CONTACT_IDS_OLDER_THAN_FIRST_PAGE_SQL)
            .setParameter("tenantId", tenantId.toString())
            .setParameter("cutoff", cutoff)
            .setParameter("batchSize", batchSize)
        : em.createNativeQuery(FIND_CONTACT_IDS_OLDER_THAN_NEXT_PAGE_SQL)
            .setParameter("tenantId", tenantId.toString())
            .setParameter("cutoff", cutoff)
            .setParameter("cursorStartedAt", cursor.startedAt())
            .setParameter("cursorContactId", cursor.contactId().toString())
            .setParameter("batchSize", batchSize);

    @SuppressWarnings("unchecked")
    List<Object[]> rows = query.getResultList();

    List<ContactPurgeCandidate> candidates = rows.stream()
        .map(row -> new ContactPurgeCandidate(toPurgeUuid(row[0]), toInstant(row[1])))
        .toList();

    log.debug("[ContactRepo] Strona kandydatów do purge (z usuwaniem wiadomości): tenant={}, cutoff={}, "
            + "cursor={}, zwrócono={}",
        tenantId, cutoff, cursor, candidates.size());
    return candidates;
  }

  /** SQL usuwania kontaktów po ID — package-private dla testu EXPLAIN. */
  static final String DELETE_CONTACTS_SQL = """
      DELETE FROM contact
      WHERE tenant_id = CAST(:tenantId AS uuid)
        AND contact_id IN (:contactIds)
      RETURNING contact_id
      """;

  /** Maksymalna liczba elementów listy w jednym {@code IN (...)} — jak {@code EmailMessageRepository}. */
  private static final int PURGE_IN_LIST_CHUNK_SIZE = 1000;

  /**
   * Usuwa kontakty tenanta o podanych ID (retencja CONTACT_INTERACTIONS, BE-126 — ścieżka z flagą
   * {@code retention.purge.delete-messages=true}). Wywoływane WYŁĄCZNIE dla kandydatów spoza
   * {@code PurgedMessages#contactIdsBlocked()} zwróconego przez purge wiadomości poprzedzający to
   * wywołanie (wołający filtruje przed wywołaniem tej metody) — inaczej kontakt zniknąłby, a jego
   * niesprzątnięta wiadomość (porażka S3) zostałaby sierotą z PII.
   *
   * <p><strong>Dlaczego bez {@code started_at} w WHERE</strong> (w odróżnieniu od
   * {@link #deleteBatchOlderThan}): identyfikacja przez sam {@code contact_id} jest bezpieczna, bo to
   * logiczny, globalnie unikalny klucz (UUID z {@code uuid_generate_v4()}) — NIE fizyczny
   * {@code ctid}, który koliduje między partycjami (patrz Javadoc {@link #deleteBatchOlderThan}). Ten
   * sam wzorzec (DELETE/UPDATE po {@code contact_id} bez {@code started_at} na tabeli partycjonowanej)
   * już istnieje w {@link #assignAgent}. Koszt: bez {@code started_at} PostgreSQL nie może przyciąć
   * partycji (partition pruning) i skanuje indeks PK każdej partycji — akceptowalne dla rozmiarów
   * batcha retencji (≤ kilkaset wierszy na wywołanie).
   *
   * <p>Zwracanie faktycznie usuniętych ID (a nie liczby zleconych) jest kluczowe: pod rolą bez
   * BYPASSRLS {@code DELETE} bez polityki {@code FOR DELETE} usuwa 0 wierszy BEZ błędu (DESIGN §2 U8,
   * R1; ten sam mechanizm co {@code EmailMessageRepository#deleteByIds}) — niezmiennik pętli purge
   * ({@code RetentionPurgeServiceImpl}) opiera się na tym zbiorze, nie na liczbie zleconych.
   *
   * @param tenantId UUID tenanta
   * @param ids      kontakty do usunięcia — pusta/{@code null} lista = pusty wynik, brak zapytania
   * @return zbiór {@code contact_id} FAKTYCZNIE usuniętych wierszy (potwierdzonych przez
   *         {@code DELETE … RETURNING}), nigdy {@code null}
   */
  @Transactional
  public Set<UUID> deleteContacts(UUID tenantId, List<UUID> ids) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    Set<UUID> deleted = new HashSet<>();
    if (ids == null || ids.isEmpty()) {
      return deleted;
    }

    for (int from = 0; from < ids.size(); from += PURGE_IN_LIST_CHUNK_SIZE) {
      List<UUID> chunk = ids.subList(from, Math.min(from + PURGE_IN_LIST_CHUNK_SIZE, ids.size()));

      @SuppressWarnings("unchecked")
      List<Object> returned = em.createNativeQuery(DELETE_CONTACTS_SQL)
          .setParameter("tenantId", tenantId.toString())
          .setParameter("contactIds", chunk)
          .getResultList();

      for (Object id : returned) {
        deleted.add(toPurgeUuid(id));
      }
    }

    log.info("[ContactRepo] Purge kontaktów (z usuwaniem wiadomości): tenant={}, zlecono={}, usunięto={}",
        tenantId, ids.size(), deleted.size());
    return deleted;
  }

  /** Konwersja wartości kolumny {@code uuid} z natywnego zapytania (BE-126). */
  private static UUID toPurgeUuid(Object value) {
    return value instanceof UUID uuid ? uuid : UUID.fromString(value.toString());
  }

  /** Konwersja wartości kolumny {@code timestamptz} z natywnego zapytania (BE-126, BE-222). */
  private static Instant toInstant(Object value) {
    return NativeRowValues.toInstant(value);
  }

  /**
   * Assigns an agent to a contact that was created without one (e.g. inbound Twilio call).
   *
   * <p>Unlike {@code update(Contact)} (removed in BE-209), this method does NOT require {@code started_at}
   * in the WHERE clause because it uses JdbcTemplate with positional parameters.
   * PostgreSQL will scan all partitions by {@code contact_id + tenant_id}.
   * This is intentional – the caller (answer endpoint) only knows the callId/contactId,
   * not {@code started_at}.
   *
   * <p>Sets {@code agent_id}, {@code assigned_at} and {@code status = 'ACTIVE'}.
   *
   * <p>BE-159: the WHERE clause also requires {@code agent_id IS NULL OR agent_id = :agentId}, so an
   * answer racing with another assignment can never silently overwrite a different owner (idempotent
   * for the same agent). BE-156: {@code ASSIGNED} is accepted too - routing leaves phone contacts ASSIGNED, so the
   * owning agent answering such a contact (e.g. mock adapter, or the ASSIGNED -> ACTIVE step after dialing
   * the agent failed) must move it to ACTIVE instead of getting "not found"; the ownership clause above
   * keeps other agents out.
   *
   * @param contactId  UUID of the contact to update
   * @param tenantId   UUID of the tenant (cross-tenant safety)
   * @param agentId    UUID of the agent who answered the call
   * @param assignedAt timestamp when the agent answered
   * @return number of updated rows (0 = contact not found, wrong tenant, wrong status or owned by another agent)
   */
  @Transactional
  public int assignAgent(UUID contactId, UUID tenantId, UUID agentId, Instant assignedAt) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    log.info("[ContactRepo] Przypisywanie agenta do kontaktu: contactId={}, agentId={}, tenant={}",
        contactId, agentId, tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
            SET agent_id    = ?::uuid,
                assigned_at = ?,
                status      = 'ACTIVE'
            WHERE contact_id = ?::uuid
              AND tenant_id  = ?::uuid
              AND status IN ('QUEUED', 'ASSIGNED', 'ACTIVE')
              AND (agent_id IS NULL OR agent_id = ?::uuid)
            """,
        agentId.toString(),
        java.sql.Timestamp.from(assignedAt),
        contactId.toString(),
        tenantId.toString(),
        agentId.toString()
    );

    // Clear Hibernate L1 cache – native UPDATE via JdbcTemplate bypasses EntityManager
    em.flush();
    em.clear();

    log.debug("[ContactRepo] assignAgent: zaktualizowano {} wierszy dla contactId={}", updated, contactId);
    return updated;
  }

  // =========================================================================
  // BE-160: return of an agent-held async contact to the queue
  // =========================================================================

  /**
   * Conditionally returns an agent-held contact to {@code QUEUED} (BE-160).
   *
   * <p>The WHERE clause carries {@code status IN ('ASSIGNED','ACTIVE')} AND {@code agent_id = :agentId}
   * (plus tenant), so the update is atomic against a concurrent routing pass / accept / other release:
   * whoever changed the row first wins, the loser gets 0 rows. Sets {@code agent_id = NULL},
   * {@code assigned_at = NULL}, {@code queued_at = :queuedAt} (owner decision: the returned contact goes to the END of the FIFO queue; the same instant opens the new QUEUE stage) and fills
   * {@code queue_id} only when it is missing. No {@code started_at} in WHERE (partition key is unknown to
   * the caller; PostgreSQL scans partitions by contact_id + tenant_id, same as {@link #assignAgent}).
   *
   * @return updated rows (0 = contact not found, other tenant, other agent or no longer agent-held)
   */
  @Transactional
  public int releaseToQueue(UUID contactId, UUID tenantId, UUID agentId, UUID queueId, Instant queuedAt) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET agent_id    = NULL,
                   assigned_at = NULL,
                   status      = 'QUEUED',
                   queued_at   = ?,
                   queue_id    = COALESCE(queue_id, ?::uuid),
                   updated_at  = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND agent_id   = ?::uuid
               AND status IN ('ASSIGNED', 'ACTIVE')
            """,
        java.sql.Timestamp.from(queuedAt),
        queueId.toString(),
        contactId.toString(),
        tenantId.toString(),
        agentId.toString());

    // Native UPDATE via JdbcTemplate bypasses the EntityManager - drop the L1 cache
    em.flush();
    em.clear();

    log.info("[ContactRepo] releaseToQueue: contactId={}, agentId={}, queueId={}, rows={}",
        contactId, agentId, queueId, updated);
    return updated;
  }

  /**
   * Conditionally moves a contact {@code ASSIGNED -> ACTIVE} for the owning agent (BE-160 review).
   *
   * <p>Unlike the former {@code update(Contact)} (removed in BE-209; an unconditional full-state write) the WHERE clause carries
   * {@code status = 'ASSIGNED' AND agent_id = :agentId}, so an accept that lost a race with
   * {@link #releaseToQueue} or a re-assignment cannot resurrect the old owner.
   *
   * @return updated rows (0 = not found, other tenant/agent, or no longer ASSIGNED)
   */
  @Transactional
  public int acceptIfAssigned(UUID contactId, UUID tenantId, UUID agentId) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET status     = 'ACTIVE',
                   updated_at = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND agent_id   = ?::uuid
               AND status     = 'ASSIGNED'
            """,
        contactId.toString(), tenantId.toString(), agentId.toString());

    em.flush();
    em.clear();

    log.debug("[ContactRepo] acceptIfAssigned: contactId={}, agentId={}, rows={}", contactId, agentId, updated);
    return updated;
  }

  // =========================================================================
  // BE-159: conditional (compare-and-set) writes for every assign / un-assign path
  // =========================================================================

  /**
   * Statuses in which an async contact occupies one of the agent's slots (same set as BE-157 active-contacts).
   * The status set is {@link OccupiedSlot#STATUSES_SQL} (QUEUED excluded: an async contact waiting
   * for an agent holds no slot). {@code AppUserRepository.countActiveContactsByAgentIds} (BE-207) uses the
   * broader {@link OccupiedSlot#AGENT_LOAD_STATUSES_SQL} (adds QUEUED = agent-owned outbound dial) and a wider
   * scope (all channels, whole tenant); the difference is deliberate and documented there.
   */
  static final String OPEN_ASYNC_COUNT_SQL = """
      SELECT agent_id, COUNT(*)
        FROM contact
       WHERE tenant_id = CAST(:tenantId AS uuid)
         AND queue_id  = CAST(:queueId AS uuid)
         AND agent_id IN (:agentIds)
         AND status IN (%s)
         AND %s
       GROUP BY agent_id
      """.formatted(OccupiedSlot.STATUSES_SQL, ContactChannels.asyncSqlPredicate("channel"));

  /**
   * Open ASYNC contacts (EMAIL/SOCIAL*; statuses ASSIGNED/ACTIVE/ON_HOLD) per agent in ONE queue (BE-156).
   * Phone contacts are never counted. Agents without open contacts are absent from the map.
   */
  @Transactional(readOnly = true)
  public Map<UUID, Long> countOpenAsyncContactsByAgents(UUID tenantId, UUID queueId, List<UUID> agentIds) {
    Map<UUID, Long> counts = new HashMap<>();
    if (agentIds == null || agentIds.isEmpty()) {
      return counts;
    }
    setTenantContextInDb(tenantId);
    List<?> rows = em.createNativeQuery(OPEN_ASYNC_COUNT_SQL)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("queueId", queueId.toString())
        .setParameter("agentIds", agentIds)
        .getResultList();
    for (Object row : rows) {
      Object[] cols = (Object[]) row;
      counts.put(toPurgeUuid(cols[0]), ((Number) cols[1]).longValue());
    }
    return counts;
  }

  /**
   * BE-230 S7: which of {@code agentIds} hold a voice load right now (an open PHONE contact or a DIALING dialer
   * record) - ONE batch query, the same predicate fragments as {@link OccupiedSlot#VOICE_LOAD_EXISTS_SQL}.
   * A plain read WITHOUT the agent lock: a routing pre-filter, never a guarantee.
   */
  @Transactional(readOnly = true)
  public Set<UUID> findAgentIdsWithVoiceLoad(UUID tenantId, Collection<UUID> agentIds) {
    if (agentIds == null || agentIds.isEmpty()) {
      return Set.of();
    }
    setTenantContextInDb(tenantId);
    List<?> rows = em.createNativeQuery(OccupiedSlot.VOICE_LOAD_AGENTS_SQL)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("agentIds", agentIds)
        .getResultList();
    Set<UUID> busy = new HashSet<>();
    for (Object row : rows) {
      busy.add(toPurgeUuid(row));
    }
    return busy;
  }

  /**
   * BE-210: true when the agent still holds a PHONE contact in progress (ACTIVE or ON_HOLD) - the call runs in
   * Twilio independently of the agent's browser, so the presence sweeper must not flip such a BUSY agent to
   * OFFLINE. {@code contact.channel} is NOT NULL (V007, chk_contact_channel V025), so there is no
   * legacy NULL-channel branch (BE-284).
   */
  @Transactional(readOnly = true)
  public boolean existsActivePhoneContactByAgent(UUID tenantId, UUID agentId) {
    setTenantContextInDb(tenantId);
    Object result = em.createNativeQuery("""
            SELECT EXISTS (
              SELECT 1 FROM contact
               WHERE tenant_id = CAST(:tenantId AS uuid)
                 AND agent_id  = CAST(:agentId AS uuid)
                 AND status IN ('ACTIVE', 'ON_HOLD')
                 AND channel = 'PHONE'
            )
            """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("agentId", agentId.toString())
        .getSingleResult();
    return Boolean.TRUE.equals(result);
  }

  /**
   * Atomically assigns a still-unclaimed QUEUED contact to an agent (BE-159), optionally under the agent's
   * async load limit (BE-156).
   *
   * <p>{@code WHERE status = 'QUEUED' AND agent_id IS NULL}: of several concurrent routing passes
   * exactly one gets the contact; the others are told {@link AssignmentResult#CONTACT_UNAVAILABLE} and must
   * skip it without side effects. Under READ COMMITTED the loser's WHERE is re-evaluated after the winner
   * commits and no longer matches.
   *
   * <p><strong>Limit (BE-156):</strong> when {@code maxAsyncPerAgent != null}, the check "agent holds fewer than N
   * open async contacts in this queue" and the UPDATE must be one atomic step, otherwise two different
   * contacts could both pass the count and exceed the limit. It is serialized per (tenant, agent) with
   * {@code pg_advisory_xact_lock}: transaction-scoped (released on commit/rollback, so PgBouncer transaction
   * pooling is safe - unlike session-level advisory locks), takes no row lock on {@code app_user} (which agent
   * status updates, logins and FK checks on {@code contact.agent_id} contend for) and needs no UPDATE policy.
   * Under READ COMMITTED every statement sees a fresh snapshot, so the count that follows the lock includes
   * everything the previous lock holder committed. The lock lives until the surrounding transaction ends.
   *
   * <p>{@code started_at} (the partition key from the entity the caller read) prunes the partitioned table.
   *
   * <p><strong>Transaction contract:</strong> this method MUST run in its own SHORT transaction (the service
   * method {@code assignQueuedContact} is the transaction boundary). The advisory lock is held until that
   * transaction ends; if a caller ever wrapped a whole retry loop (several agents) in one transaction,
   * two passes taking agent locks in different orders (A then B vs B then A) could deadlock.
   *
   * @param maxAsyncPerAgent open-async-contacts limit of the queue, or {@code null} (phone) = no limit check
   * @param queueId          queue the limit applies to, passed EXPLICITLY by routing (the queue the pass is
   *                         routing for), never read from the contact row; {@code null} with a limit set
   *                         means "cannot evaluate" and yields {@code CONTACT_UNAVAILABLE}
   */
  @Transactional
  public AssignmentResult assignIfQueued(UUID contactId, UUID tenantId, Instant startedAt, UUID agentId,
                                         UUID queueId, Integer maxAsyncPerAgent) {
    return assignIfQueued(contactId, tenantId, startedAt, agentId, queueId, maxAsyncPerAgent, false);
  }

  /**
   * Same as the 6-argument form plus <strong>voice exclusivity (BE-230)</strong>.
   *
   * <p>When {@code exclusiveVoice} is true (the contact is a PHONE contact) the agent's per-agent advisory lock
   * ({@link AgentAssignmentLock}, bounded by {@code agent-assignment.lock-timeout-ms}) is taken and, UNDER it, the
   * agent is re-verified free of voice load ({@link OccupiedSlot#VOICE_LOAD_EXISTS_SQL}: open PHONE contact or
   * DIALING dialer record); otherwise {@link AssignmentResult#AGENT_BUSY}. A lock that stays held longer than the
   * timeout gives {@link AssignmentResult#AGENT_LOCK_TIMEOUT} (agent skipped, nothing written). The dialer claim
   * takes the same lock and runs the same predicate, so routing(queue A) x routing(queue B) x dialer on one agent are
   * serialised per agent: the second path sees the first one's committed ASSIGNED / DIALING row.
   *
   * <p><strong>Isolation requirement:</strong> correctness relies on {@code READ COMMITTED} (the PostgreSQL and Spring
   * default - nothing in the application raises it). Under READ COMMITTED every statement takes a fresh snapshot, so
   * the load probe that follows the lock sees what the previous lock holder committed. Under REPEATABLE READ /
   * SERIALIZABLE the snapshot would be fixed by the first statement of the transaction (taken BEFORE the lock) and
   * the check would be blind to that commit - exclusivity would silently break.
   *
   * <p><strong>Lock order (no deadlock):</strong> outer exclusion (ShedLock of the queue / advisory lock of the
   * campaign) -> per-agent lock, always in this order, and every transaction takes AT MOST ONE agent lock (one
   * short transaction per assignment), so two transactions can never wait for each other in a cycle.
   *
   * @param exclusiveVoice true = enforce one voice contact per agent; false = async contact (limit via
   *                       {@code maxAsyncPerAgent}, unaffected by voice load) or a deliberately unguarded path
   *                       (direct transfer chosen by a human)
   */
  @Transactional
  public AssignmentResult assignIfQueued(UUID contactId, UUID tenantId, Instant startedAt, UUID agentId,
                                         UUID queueId, Integer maxAsyncPerAgent, boolean exclusiveVoice) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    if (exclusiveVoice) {
      if (!AgentAssignmentLock.tryAcquire(jdbcTemplate, tenantId, agentId, agentLockTimeoutMs)) {
        log.warn("[ContactRepo] assignIfQueued: lock agenta {} niedostepny w {} ms - AGENT_LOCK_TIMEOUT (contactId={})",
            agentId, agentLockTimeoutMs, contactId);
        return AssignmentResult.AGENT_LOCK_TIMEOUT;
      }
      if (OccupiedSlot.hasVoiceLoad(jdbcTemplate, tenantId, agentId)) {
        log.debug("[ContactRepo] assignIfQueued: agent {} ma juz polaczenie glosowe/DIALING - AGENT_BUSY (contactId={})",
            agentId, contactId);
        return AssignmentResult.AGENT_BUSY;
      }
    }

    if (maxAsyncPerAgent != null) {
      if (queueId == null) {
        // Never throw here (a thrown exception would end in the RabbitMQ DLQ): without a queue the limit
        // cannot be evaluated, so the contact is not assigned and stays QUEUED for a later pass.
        log.warn("[ContactRepo] assignIfQueued: limit ustawiony, ale brak queueId - pomijam: contactId={}", contactId);
        return AssignmentResult.CONTACT_UNAVAILABLE;
      }
      if (!AgentAssignmentLock.tryAcquire(jdbcTemplate, tenantId, agentId, agentLockTimeoutMs)) {
        log.warn("[ContactRepo] assignIfQueued: lock agenta {} niedostepny w {} ms - AGENT_LOCK_TIMEOUT (contactId={})",
            agentId, agentLockTimeoutMs, contactId);
        return AssignmentResult.AGENT_LOCK_TIMEOUT;
      }
      long open = countOpenAsyncContactsByAgents(tenantId, queueId, List.of(agentId))
          .getOrDefault(agentId, 0L);
      if (open >= maxAsyncPerAgent) {
        log.debug("[ContactRepo] assignIfQueued: agent {} na limicie ({}/{}) w kolejce {}",
            agentId, open, maxAsyncPerAgent, queueId);
        return AssignmentResult.AGENT_AT_LIMIT;
      }
    }

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET agent_id    = ?::uuid,
                   status      = 'ASSIGNED',
                   assigned_at = NOW(),
                   updated_at  = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND started_at = ?
               AND status     = 'QUEUED'
               AND agent_id IS NULL
            """,
        agentId.toString(), contactId.toString(), tenantId.toString(),
        java.sql.Timestamp.from(startedAt));

    em.flush();
    em.clear();

    log.debug("[ContactRepo] assignIfQueued: contactId={}, agentId={}, rows={}", contactId, agentId, updated);
    return updated > 0 ? AssignmentResult.ASSIGNED : AssignmentResult.CONTACT_UNAVAILABLE;
  }

  /**
   * Atomically ends a QUEUED, queue-less, unassigned contact with {@code ERROR} (BE-159) - the routing
   * pass found no queue for it. A concurrent assignment or a queue resolved in the meantime wins (0 rows).
   *
   * @return updated rows (0 = contact no longer QUEUED / got a queue or an agent / not found)
   */
  @Transactional
  public int markErrorIfQueuedWithoutQueue(UUID contactId, UUID tenantId, Instant startedAt, Instant endedAt) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET status     = 'ERROR',
                   ended_at   = ?,
                   updated_at = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND started_at = ?
               AND status     = 'QUEUED'
               AND queue_id IS NULL
               AND agent_id IS NULL
            """,
        java.sql.Timestamp.from(endedAt), contactId.toString(), tenantId.toString(),
        java.sql.Timestamp.from(startedAt));

    em.flush();
    em.clear();

    log.debug("[ContactRepo] markErrorIfQueuedWithoutQueue: contactId={}, rows={}", contactId, updated);
    return updated;
  }

  /**
   * Atomically takes back an unanswered assignment (BE-159, {@code ContactAssignmentMonitor}): resets the
   * contact to QUEUED only while it is still {@code ASSIGNED} to {@code expectedAgentId}. If the agent
   * accepted ({@code ACTIVE}), released it or routing already moved it to someone else, nothing is written.
   *
   * @return updated rows (0 = no longer ASSIGNED to that agent / not found)
   */
  @Transactional
  public int resetAssignmentIfAssigned(UUID contactId, UUID tenantId, Instant startedAt, UUID expectedAgentId) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET status      = 'QUEUED',
                   agent_id    = NULL,
                   assigned_at = NULL,
                   updated_at  = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND started_at = ?
               AND status     = 'ASSIGNED'
               AND agent_id   = ?::uuid
            """,
        contactId.toString(), tenantId.toString(), java.sql.Timestamp.from(startedAt),
        expectedAgentId.toString());

    em.flush();
    em.clear();

    log.debug("[ContactRepo] resetAssignmentIfAssigned: contactId={}, expectedAgentId={}, rows={}",
        contactId, expectedAgentId, updated);
    return updated;
  }

  /**
   * Completes a contact that is not yet in {@code COMPLETED}/{@code ABANDONED} (BE-159, e-mail reply sent).
   * Targeted write (status + ended_at only) instead of the full-entity {@code update(Contact)} (removed in BE-209), so a
   * stale snapshot cannot overwrite an agent / status changed concurrently.
   *
   * @return updated rows (0 = already COMPLETED/ABANDONED or not found)
   */
  @Transactional
  public int completeIfOpen(UUID contactId, UUID tenantId, Instant startedAt, Instant endedAt) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET status     = 'COMPLETED',
                   ended_at   = ?,
                   updated_at = ?
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND started_at = ?
               AND status NOT IN ('COMPLETED', 'ABANDONED')
            """,
        java.sql.Timestamp.from(endedAt), java.sql.Timestamp.from(endedAt),
        contactId.toString(), tenantId.toString(), java.sql.Timestamp.from(startedAt));

    em.flush();
    em.clear();

    log.debug("[ContactRepo] completeIfOpen: contactId={}, rows={}", contactId, updated);
    return updated;
  }

  /**
   * BE-312: completes a contact that is STILL in {@code IVR} (the voicebot ended the call itself). A contact that
   * was queued or already ended in the meantime is left untouched. No {@code started_at}, like
   * {@link #updateQueueId}: the caller does not know the partition.
   *
   * @return updated rows (0 = not in IVR any more, other tenant or not found)
   */
  @Transactional
  public int completeIfInIvr(UUID contactId, UUID tenantId, Instant endedAt) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET status     = 'COMPLETED',
                   ended_at   = ?,
                   updated_at = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND status     = 'IVR'
            """,
        java.sql.Timestamp.from(endedAt), contactId.toString(), tenantId.toString());

    em.flush();
    em.clear();

    log.debug("[ContactRepo] completeIfInIvr: contactId={}, rows={}", contactId, updated);
    return updated;
  }

  /**
   * BE-341: completes a contact that is STILL in {@code IVR} when the caller's last bot session ended with the
   * {@code next} output, i.e. the newest {@code VOICEBOT} stage says {@code COMPLETED_BY_BOT}. A newer stage with
   * another outcome (escalation, fallback) or with none (session still running) does not qualify, and neither does a
   * contact that has ever reached a queue. One statement, so the contact is never written as abandoned first.
   *
   * <p>The fact is read from {@code contact_event}, not from the Redis IVR session: the status callback may come after
   * the session has expired. Works without a {@link TenantContext} (telephony callbacks).
   *
   * @return updated rows (0 = the rule does not apply)
   */
  @Transactional
  public int completeIfHandledByBot(UUID contactId, UUID tenantId, Instant endedAt) {
    UUID contextTenant = TenantContext.getTenantIdOrNull();
    if (contextTenant != null) {
      assertSameTenant(tenantId);
    }
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact c
               SET status     = 'COMPLETED',
                   ended_at   = ?,
                   updated_at = NOW()
             WHERE c.contact_id = ?::uuid
               AND c.tenant_id  = ?::uuid
               AND c.status     = 'IVR'
               AND (SELECT e.metadata ->> 'outcome'
                      FROM contact_event e
                     WHERE e.contact_id = c.contact_id
                       AND e.tenant_id  = c.tenant_id
                       AND e.stage      = 'VOICEBOT'
                     ORDER BY e.started_at DESC
                     LIMIT 1) = 'COMPLETED_BY_BOT'
               AND NOT EXISTS (SELECT 1
                                 FROM contact_event q
                                WHERE q.contact_id = c.contact_id
                                  AND q.tenant_id  = c.tenant_id
                                  AND q.stage      = 'QUEUE')
            """,
        java.sql.Timestamp.from(endedAt), contactId.toString(), tenantId.toString());

    em.flush();
    em.clear();

    log.debug("[ContactRepo] completeIfHandledByBot: contactId={}, rows={}", contactId, updated);
    return updated;
  }

  // =========================================================================
  // Aktualizacja agent_id (attended transfer – przepisanie kontaktu na Agent2)
  // =========================================================================

  /**
   * Aktualizuje agent_id kontaktu bez zmiany statusu.
   *
   * <p>Używane przy attended transfer gdy Agent2 przejmuje kontakt po bridge.
   * W przeciwieństwie do {@link #assignAgent}, nie zmienia statusu kontaktu.
   *
   * <p>BE-159: zapis warunkowy - tylko kontakt nadal w toku ({@code ASSIGNED}/{@code ACTIVE}/{@code ON_HOLD}).
   * Kontakt zakończony/porzucony/zwrócony do kolejki nie dostaje "wskrzeszonego" właściciela.
   *
   * @param contactId  UUID kontaktu
   * @param tenantId   UUID tenanta
   * @param newAgentId UUID nowego agenta
   * @return liczba zmienionych wierszy (0 = kontakt nie istnieje lub nie jest już w toku)
   */
  @Transactional
  public int updateAgentId(UUID contactId, UUID tenantId, UUID newAgentId) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
            SET agent_id = ?::uuid
            WHERE contact_id = ?::uuid
              AND tenant_id  = ?::uuid
              AND status IN ('ASSIGNED', 'ACTIVE', 'ON_HOLD')
            """,
        newAgentId.toString(), contactId.toString(), tenantId.toString());

    em.flush();
    em.clear();

    log.debug("[ContactRepo] updateAgentId: contactId={}, newAgentId={}, rows={}", contactId, newAgentId, updated);
    return updated;
  }

  // =========================================================================
  // Aktualizacja queue_id (BUGFIX: IVR nie zapisywał kolejki do DB)
  // =========================================================================

  /**
   * Aktualizuje {@code queue_id} kontaktu będącego w statusie QUEUED lub IVR.
   *
   * <p>Wywoływana przez {@code IvrEngineService.executeQueueTransfer()} po wyznaczeniu
   * docelowej kolejki z węzła IVR, przed publikacją eventu {@code contact.queued} do RabbitMQ.
   *
   * <p>Bez tej aktualizacji {@code queue_id} pozostaje NULL w bazie danych.
   * Skutkuje to trwałym blokowaniem retry routingu w
   * {@code RoutingService.onAgentStatusChanged()}, który pomija kontakty z {@code queue_id = NULL}.
   *
   * <p><strong>Przejście IVR -&gt; QUEUED:</strong> gdy kontakt jest w statusie {@code IVR}
   * (klient wciąż w drzewie IVR, {@code queued_at = NULL}), ten transfer do kolejki agentów
   * jest momentem faktycznego "wejścia do kolejki" dla KPI ASA – status zmienia się na
   * {@code QUEUED} i {@code queued_at} ustawiane jest na {@code NOW()}. Gdy kontakt jest już
   * w statusie {@code QUEUED} (routing bezpośredni, bez IVR), {@code queued_at} pozostaje
   * niezmienione (ustawione przy utworzeniu kontaktu).
   *
   * <p>Używa JdbcTemplate (bez {@code started_at} w WHERE) – IVR nie zna partycji ({@code started_at})
   * kontaktu, zna tylko {@code contactId}. PostgreSQL przeszuka wszystkie partycje.
   *
   * @param contactId UUID kontaktu
   * @param tenantId  UUID tenanta (cross-tenant safety)
   * @param queueId   UUID docelowej kolejki wyznaczonej przez węzeł IVR
   * @return liczba zaktualizowanych wierszy (0 = kontakt nie istnieje, ma inny tenant lub inny status)
   */
  @Transactional
  public int updateQueueId(UUID contactId, UUID tenantId, UUID queueId) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET queue_id    = ?::uuid,
                   status       = CASE WHEN status = 'IVR' THEN 'QUEUED' ELSE status END,
                   queued_at    = CASE WHEN status = 'IVR' THEN NOW() ELSE queued_at END,
                   updated_at  = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND status IN ('QUEUED', 'IVR')
            """,
        queueId.toString(),
        contactId.toString(),
        tenantId.toString()
    );

    // Wyczyść L1 cache Hibernate – natywny UPDATE przez JdbcTemplate pomija EntityManager
    em.flush();
    em.clear();

    log.info("[ContactRepo] updateQueueId: contactId={}, queueId={}, rows={}",
        contactId, queueId, updated);
    return updated;
  }

  // =========================================================================
  // BE-085: Powiązanie z rekordem listy kampanii
  // =========================================================================

  /**
   * Ustawia {@code campaign_contact_record_id} na kontakcie wychodzącym dialera.
   *
   * <p>Wywoływane przez {@code ProgressiveDialerService} po pomyślnym inicjowaniu
   * połączenia – łączy kontakt z rekordem listy kampanii umożliwiając późniejszy
   * odczyt historii prób wydzwonienia.
   *
   * @param contactId UUID kontaktu
   * @param recordId  UUID rekordu campaign_contact
   * @param tenantId  UUID tenanta (cross-tenant safety)
   * @return liczba zaktualizowanych wierszy
   */
  @Transactional
  public int updateCampaignContactRecordId(UUID contactId, UUID recordId, UUID tenantId) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET campaign_contact_record_id = ?::uuid,
                   updated_at = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
            """,
        recordId.toString(),
        contactId.toString(),
        tenantId.toString()
    );

    em.flush();
    em.clear();

    log.debug("[ContactRepo] updateCampaignContactRecordId: contactId={}, recordId={}, rows={}",
        contactId, recordId, updated);
    return updated;
  }

  /**
   * Zwraca listę kontaktów powiązanych z danym rekordem listy kampanii.
   *
   * <p>Używane przez endpoint historii prób wydzwonienia
   * {@code GET /api/campaigns/{campaignId}/contacts/{recordId}/attempts}.
   *
   * @param campaignContactRecordId UUID rekordu campaign_contact
   * @param tenantId                UUID tenanta
   * @return lista kontaktów posortowana od najnowszych
   */
  @Transactional(readOnly = true)
  @SuppressWarnings("unchecked")
  public List<Contact> findByCampaignContactRecordId(UUID campaignContactRecordId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findByCampaignContactRecordId: recordId={}, tenant={}",
        campaignContactRecordId, tenantId);

    return em.createNativeQuery("""
            SELECT * FROM contact
            WHERE tenant_id                    = CAST(:tenantId AS uuid)
              AND campaign_contact_record_id   = CAST(:recordId AS uuid)
            ORDER BY started_at DESC
            """,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("recordId", campaignContactRecordId.toString())
        .getResultList();
  }

  // =========================================================================
  // Powiązania z callbackami (BE-043)
  // =========================================================================

  /**
   * Zwraca listę kontaktów powiązanych z danym callbackiem.
   *
   * <p>Kontakt jest powiązany z callbackiem gdy pole {@code callback_id} wskazuje
   * na UUID danego callbacku. Są to kontakty realizacji – tworzone przez dialer
   * przy dzwonieniu do klienta w ramach obsługi callbacku.
   *
   * @param callbackId UUID callbacku (scheduled_callback.callback_id)
   * @param tenantId   UUID tenanta
   * @return lista kontaktów z ustawionym callback_id równym podanemu callbackId
   */
  @Transactional(readOnly = true)
  @SuppressWarnings("unchecked")
  public List<Contact> findByCallbackId(UUID callbackId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findByCallbackId: callbackId={}, tenant={}", callbackId, tenantId);

    return em.createNativeQuery("""
            SELECT * FROM contact
            WHERE tenant_id  = CAST(:tenantId AS uuid)
              AND callback_id = CAST(:callbackId AS uuid)
            ORDER BY started_at DESC
            """,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("callbackId", callbackId.toString())
        .getResultList();
  }

  // =========================================================================
  // Powiązania po transferze kolejkowym
  // =========================================================================

  /**
   * Zwraca listę kontaktów powstałych z transferu kolejkowego danego kontaktu.
   *
   * <p>Kontakt jest powiązany z kontaktem źródłowym gdy pole
   * {@code transferred_from_contact_id} wskazuje na UUID kontaktu źródłowego.
   * Są to kontakty "dzieci" – tworzone przez TwilioTelephonyAdapter w metodzie
   * {@code transferToQueue()} przy przekierowaniu połączenia do nowej kolejki.
   *
   * @param transferredFromContactId UUID kontaktu źródłowego (contact.contact_id)
   * @param tenantId                 UUID tenanta
   * @return lista kontaktów z ustawionym transferred_from_contact_id równym podanemu UUID
   */
  @Transactional(readOnly = true)
  @SuppressWarnings("unchecked")
  public List<Contact> findByTransferredFromContactId(UUID transferredFromContactId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findByTransferredFromContactId: transferredFromContactId={}, tenant={}",
        transferredFromContactId, tenantId);

    return em.createNativeQuery("""
            SELECT * FROM contact
            WHERE tenant_id                    = CAST(:tenantId AS uuid)
              AND transferred_from_contact_id  = CAST(:transferredFromContactId AS uuid)
            ORDER BY started_at DESC
            """,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("transferredFromContactId", transferredFromContactId.toString())
        .getResultList();
  }

  // =========================================================================
  // Metody pomocnicze (BE-027)
  // =========================================================================

  private StringBuilder buildBaseSelectSql() {
    return new StringBuilder("SELECT * FROM contact WHERE tenant_id = CAST(:tenantId AS uuid)");
  }

  private Map<String, Object> buildBaseParams(UUID tenantId) {
    Map<String, Object> params = new HashMap<>();
    params.put("tenantId", tenantId.toString());
    return params;
  }

  private void appendFilterConditions(StringBuilder sql, Map<String, Object> params,
      UUID agentId, UUID customerId,
      String status, String channel,
      java.time.LocalDate dateFrom, java.time.LocalDate dateTo,
      String queueId, String campaignId, String remoteAddress,
      Integer durationMin, Integer durationMax) {
    if (agentId != null) {
      sql.append(" AND agent_id = CAST(:agentId AS uuid)");
      params.put("agentId", agentId.toString());
    }
    if (customerId != null) {
      sql.append(" AND customer_id = CAST(:customerId AS uuid)");
      params.put("customerId", customerId.toString());
    }
    if (status != null && !status.isBlank()) {
      sql.append(" AND status = CAST(:status AS VARCHAR)");
      params.put("status", status);
    }
    if (channel != null && !channel.isBlank()) {
      sql.append(" AND ").append(ContactChannels.channelFilterSql("channel", channel));
      if (!ContactChannels.isChannelFamilyFilter(channel)) {
        params.put("channel", channel);
      }
    }
    if (dateFrom != null) {
      sql.append(" AND started_at >= :dateFrom");
      params.put("dateFrom", java.sql.Date.valueOf(dateFrom));
    }
    if (dateTo != null) {
      sql.append(" AND started_at < :dateTo");
      params.put("dateTo", java.sql.Date.valueOf(dateTo.plusDays(1)));
    }
    if (queueId != null && !queueId.isBlank()) {
      sql.append(" AND queue_id = CAST(:queueId AS uuid)");
      params.put("queueId", queueId);
    }
    if (campaignId != null && !campaignId.isBlank()) {
      sql.append(" AND campaign_id = CAST(:campaignId AS uuid)");
      params.put("campaignId", campaignId);
    }
    if (remoteAddress != null && !remoteAddress.isBlank()) {
      sql.append(" AND remote_address ILIKE '%' || :remoteAddress || '%'");
      params.put("remoteAddress", remoteAddress);
    }
    if (durationMin != null) {
      sql.append(" AND duration_seconds IS NOT NULL AND duration_seconds >= :durationMin");
      params.put("durationMin", durationMin);
    }
    if (durationMax != null) {
      sql.append(" AND duration_seconds IS NOT NULL AND duration_seconds <= :durationMax");
      params.put("durationMax", durationMax);
    }
  }

  @SuppressWarnings("unchecked")
  private jakarta.persistence.Query buildTypedNativeQuery(String sql, Class<?> resultClass,
      Map<String, Object> params) {
    jakarta.persistence.Query query = resultClass != null
        ? em.createNativeQuery(sql, resultClass)
        : em.createNativeQuery(sql);
    params.forEach(query::setParameter);
    return query;
  }

  private String uuidToString(UUID uuid) {
    return uuid != null ? uuid.toString() : null;
  }

  /**
   * Serializuje mapę channelMetadata do JSON string dla natywnych zapytań.
   *
   * <p>Używa {@link ObjectMapper} (Spring auto-konfiguruje go jako bean) zamiast
   * ręcznej serializacji. Poprzednia implementacja obsługiwała tylko płaskie typy
   * (String, Number, Boolean) i nie escapowała znaków kontrolnych Unicode –
   * wartości zagnieżdżone (List, Map) były błędnie serializowane przez {@code val.toString()}.
   *
   * <p>Przy błędzie serializacji rzuca {@link IllegalArgumentException} (transakcja jest wycofywana,
   * GlobalExceptionHandler mapuje na HTTP 400) zamiast po cichu zapisywać {@code "{}"} i kasować istniejące
   * metadane (BE-209: to jedyna droga zapisu channel_metadata w PATCH).
   *
   * @param metadata mapa metadanych kanałowych (może być null lub pusta)
   * @return poprawny JSON string do wstawienia jako JSONB w PostgreSQL
   * @throws IllegalArgumentException gdy mapy nie da się zserializować
   */
  private String channelMetadataToJson(Map<String, Object> metadata) {
    if (metadata == null || metadata.isEmpty()) {
      return "{}";
    }
    try {
      return objectMapper.writeValueAsString(metadata);
    }
    catch (JacksonException e) {
      log.warn("[ContactRepo] Błąd serializacji channelMetadata: {}", e.getMessage());
      throw new IllegalArgumentException("channelMetadata nie może zostać zserializowane do JSON: "
          + e.getOriginalMessage(), e);
    }
  }

  // =========================================================================
  // BE-019: Routing – pobieranie oczekujących kontaktów
  // =========================================================================

  /** Whitelist of table aliases accepted by {@link #routableQueuedPredicate} (the value is concatenated into SQL). */
  private static final java.util.Set<String> ROUTABLE_PREDICATE_ALIASES = java.util.Set.of("contact", "c");

  /**
   * Wspólny fragment SQL „routowalne QUEUED" (BE-231/BE-269): kontakt ma kolejkę albo jest kanałem
   * asynchronicznym (EMAIL/SOCIAL_*; legacy NULL channel traktowany jak PHONE). Używany przez
   * {@link #findQueuedContacts} i {@link #findQueuedContactsForAgentView}.
   *
   * <p>Alias jest parametrem, bo w widoku agenta tabela {@code queue} też ma kolumnę {@code queue_id}
   * (niekwalifikowana nazwa byłaby niejednoznaczna). Definicja „async" musi być zgodna z
   * {@link ContactChannels#isAsync}: fragment generuje {@link ContactChannels#asyncSqlPredicate} (BE-270, test parytetu
   * {@code ContactChannelsSqlParityIntegrationTest}).
   *
   * @param alias alias (lub nazwa) tabeli contact w zapytaniu - tylko z białej listy {@code contact}/{@code c}
   *              (wartość trafia do SQL przez konkatenację); inny alias = {@link IllegalArgumentException}
   */
  static String routableQueuedPredicate(String alias) {
    if (!ROUTABLE_PREDICATE_ALIASES.contains(alias)) {
      throw new IllegalArgumentException("Unsupported contact table alias: " + alias);
    }
    return "(" + alias + ".queue_id IS NOT NULL"
        + " OR " + ContactChannels.asyncSqlPredicate("COALESCE(" + alias + ".channel, 'PHONE')") + ")";
  }

  /**
   * Pobiera kontakty ze statusem QUEUED dla danego tenanta (oczekujące na przydzielenie agenta).
   *
   * <p>Używane przez {@link RoutingService#onAgentStatusChanged}
   * do retry routingu gdy agent staje się AVAILABLE. Posortowane od najstarszych (FIFO).
   *
   * <p>Limit 50 – chroni przed zbyt dużym batche'm w jednym wywołaniu listenera.
   *
   * <p>BE-231: kontakty kanałów synchronicznych (PHONE, także legacy channel NULL) BEZ {@code queue_id} są
   * wykluczane - kolejkę nadaje im IVR dopiero na końcu przepływu (inbound zapisany przez webhook jako QUEUED
   * bez kolejki), więc nie są jeszcze routowalne i nie mogą zajmować miejsc w limicie. Osierocone sprząta
   * {@code terminateStaleQueuedContacts} (ABANDONED po 30 min). Kanały asynchroniczne (EMAIL/SOCIAL_*)
   * zostają (BE-155: kolejka domyślna social).
   *
   * @param tenantId UUID tenanta
   * @return lista oczekujących kontaktów posortowana od najstarszych (queuedAt ASC)
   */
  @Transactional(readOnly = true)
  public List<Contact> findQueuedContacts(UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] Szukam oczekujących kontaktów: tenant={}", tenantId);

    @SuppressWarnings("unchecked")
    List<Contact> results = em.createNativeQuery(
            """
                SELECT * FROM contact
                WHERE tenant_id = CAST(:tenantId AS uuid)
                  AND status    = 'QUEUED'
                  AND """ + routableQueuedPredicate("contact") + """

                ORDER BY queued_at ASC NULLS LAST
                LIMIT 50
                """,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .getResultList();

    log.debug("[ContactRepo] Znaleziono {} oczekujących kontaktów dla tenanta={}", results.size(), tenantId);
    return results;
  }

  // =========================================================================
  // Cleanup – kontakty przeterminowane lub błędne w kolejce
  // =========================================================================

  /**
   * SQL of {@link #findStaleQueuedContacts}: non-async channels only (explicit {@code NOT (...)}; BE-270).
   * The channel predicate is the sole {@code %s}; the query has no other {@code %} characters.
   */
  static final String STALE_QUEUED_SQL = """
      SELECT * FROM contact
      WHERE tenant_id = CAST(:tenantId AS uuid)
        AND status    = 'QUEUED'
        AND NOT %s
        AND (
            queued_at < :olderThan
            OR channel_metadata->>'callStatus' IN ('failed', 'busy', 'no-answer', 'canceled')
            OR (channel_metadata->>'error')::boolean = true
        )
      ORDER BY queued_at ASC
      """.formatted(ContactChannels.asyncSqlPredicate("COALESCE(channel, 'PHONE')"));

  /**
   * Zwraca kontakty w statusie QUEUED, które są uznawane za "błędne" i powinny zostać
   * zakończone ze statusem ERROR.
   *
   * <p>Kontakt jest uznawany za błędny jeśli spełnia jeden z warunków:
   * <ul>
   *   <li>Timeout: {@code queued_at} starsze niż podany próg ({@code olderThan}) –
   *       klient prawdopodobnie rozłączył się lub połączenie padło.</li>
   *   <li>Błąd telefonii: {@code channel_metadata->>'callStatus'} to
   *       {@code 'failed'}, {@code 'busy'}, {@code 'no-answer'} lub {@code 'canceled'}.</li>
   *   <li>Flaga błędu: {@code channel_metadata->>'error'} rzutowane na boolean = true.</li>
   * </ul>
   *
   * <p>BE-156: kontakty EMAIL i SOCIAL_* są POMIJANE (mogą czekać na agenta bez limitu czasu - agent może być
   * zajęty/pełny dłużej niż 30 min); sprzątanie dotyczy tylko telefonu (warunek to negacja
   * {@link ContactChannels#asyncSqlPredicate}, BE-270; CHAT nie jest persystowanym kanałem - {@code chk_contact_channel}).
   *
   * <p>Brak limitu wynikowego – caller ({@link com.contactcenter.domain.contact.ContactService})
   * przetwarza cały batch w jednej transakcji.
   *
   * @param tenantId  UUID tenanta
   * @param olderThan próg czasu – kontakty z {@code queued_at} starszym od tego progu są timeout
   * @return lista kontaktów do zakończenia ze statusem ERROR
   */
  @Transactional(readOnly = true)
  public List<Contact> findStaleQueuedContacts(UUID tenantId, Instant olderThan) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] Szukam przeterminowanych kontaktów QUEUED: tenant={}, olderThan={}",
        tenantId, olderThan);

    @SuppressWarnings("unchecked")
    List<Contact> results = em.createNativeQuery(
            STALE_QUEUED_SQL,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("olderThan", olderThan)
        .getResultList();

    log.debug("[ContactRepo] Znaleziono {} przeterminowanych/błędnych kontaktów dla tenanta={}",
        results.size(), tenantId);
    return results;
  }

  // =========================================================================
  // Aktualizacja statusu kontaktu przez adapter telefonii (mock)
  // =========================================================================

  /**
   * Aktualizuje status kontaktu po zdarzeniu telefonicznym (hangup → COMPLETED).
   *
   * <p>Używane wyłącznie przez {@link com.contactcenter.domain.telephony.MockTelephonyAdapter}
   * przy zamknięciu sesji połączenia. Metoda celowo używa {@link JdbcTemplate} z jawnym
   * {@code tenantId} zamiast {@link jakarta.persistence.EntityManager} z {@code assertSameTenant()},
   * bo adapter może być wywoływany z wątków bez aktywnego {@link com.contactcenter.security.TenantContext}
   * (np. scheduled hangup). Izolacja cross-tenant zapewniania przez warunek {@code AND tenant_id = ?}.
   *
   * <p>Nie rzuca wyjątku gdy kontakt nie istnieje – loguje WARN i kontynuuje.
   *
   * @param contactId UUID kontaktu
   * @param tenantId  UUID tenanta (zabezpieczenie cross-tenant)
   * @param newStatus nowy status kontaktu (np. "COMPLETED", "ABANDONED")
   * @param endedAt   czas zakończenia (może być null)
   */
  @Transactional
  public void updateContactStatusOnTelephonyEvent(UUID contactId, UUID tenantId,
      String newStatus, Instant endedAt) {
    if (contactId == null || tenantId == null) {
      log.debug("[ContactRepo] updateContactStatusOnTelephonyEvent: pominięto – contactId={}, tenantId={}",
          contactId, tenantId);
      return;
    }

    int updated = jdbcTemplate.update(
        """
            UPDATE contact
               SET status   = CAST(? AS VARCHAR),
                   ended_at = ?
             WHERE contact_id = ?
               AND tenant_id  = ?
            """,
        newStatus,
        endedAt != null ? java.sql.Timestamp.from(endedAt) : null,
        contactId,
        tenantId
    );

    if (updated == 0) {
      log.warn("[ContactRepo] updateContactStatusOnTelephonyEvent: kontakt nie znaleziony: " +
          "contactId={}, tenantId={}", contactId, tenantId);
    }
    else {
      log.info("[ContactRepo] Status kontaktu zaktualizowany: contactId={}, status={}, endedAt={}",
          contactId, newStatus, endedAt);
    }
  }

  /**
   * BE-360: closes (ERROR) the abandoned ad hoc reservations of an agent, see
   * {@link OccupiedSlot#ORPHANED_DIAL_RESERVATION_SQL}.
   *
   * @return number of contacts closed
   */
  @Transactional
  public int failOrphanedDialReservations(UUID tenantId, UUID agentId) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);
    return jdbcTemplate.update(
        "UPDATE contact c SET status = 'ERROR', ended_at = NOW(), updated_at = NOW()"
            + " WHERE c.tenant_id = ?::uuid AND c.agent_id = ?::uuid AND c.channel = 'PHONE' AND "
            + OccupiedSlot.ORPHANED_DIAL_RESERVATION_SQL,
        tenantId.toString(), agentId.toString());
  }

  /**
   * Atomicznie ustawia status kontaktu tylko jeśli nie jest już w stanie terminalnym.
   * Zapobiega race condition między handlerem hangup (→ COMPLETED) a callbackiem
   * conference-end (→ ABANDONED) — oba mogą działać równocześnie.
   *
   * @return true jeśli status został zmieniony
   */
  @Transactional
  public boolean updateContactStatusIfNotTerminal(UUID contactId, UUID tenantId,
      String newStatus, Instant endedAt) {
    if (contactId == null || tenantId == null) {
      return false;
    }
    // BE-360: callers include webhook and scheduler threads; without the variable RLS hides the row
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update(
        """
            UPDATE contact
               SET status   = CAST(? AS VARCHAR),
                   ended_at = ?
             WHERE contact_id = ?
               AND tenant_id  = ?
               AND status NOT IN ('COMPLETED', 'ABANDONED', 'NOT_REACHED', 'ERROR', 'TRANSFERRED')
            """,
        newStatus,
        endedAt != null ? java.sql.Timestamp.from(endedAt) : null,
        contactId,
        tenantId
    );

    if (updated > 0) {
      log.info("[ContactRepo] Status kontaktu zaktualizowany (conditional): contactId={}, status={}, endedAt={}",
          contactId, newStatus, endedAt);
      return true;
    } else {
      log.debug("[ContactRepo] updateContactStatusIfNotTerminal: pominięto (status terminalny lub brak): contactId={}", contactId);
      return false;
    }
  }

  /**
   * Identyczna logika co {@link #updateContactStatusOnTelephonyEvent}, ale z propagacją
   * {@code REQUIRES_NEW} – zawiesza zewnętrzną transakcję i commituje natychmiast.
   *
   * <p>Używana przez {@code bridgeCalls()} w adapterze Twilio: TRANSFERRED musi być widoczny
   * dla innych wątków (np. callbacku conference-end) jeszcze podczas trwania zewnętrznej
   * transakcji {@code ContactService.bridgeCalls()}.
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void updateContactStatusRequiresNew(UUID contactId, UUID tenantId,
      String newStatus, Instant endedAt) {
    if (contactId == null || tenantId == null) {
      return;
    }
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);
    int updated = jdbcTemplate.update(
        """
            UPDATE contact
               SET status   = CAST(? AS VARCHAR),
                   ended_at = ?
             WHERE contact_id = ?
               AND tenant_id  = ?
            """,
        newStatus,
        endedAt != null ? java.sql.Timestamp.from(endedAt) : null,
        contactId,
        tenantId
    );
    if (updated == 0) {
      log.warn("[ContactRepo] updateContactStatusRequiresNew: kontakt nie znaleziony: " +
          "contactId={}, tenantId={}", contactId, tenantId);
    } else {
      log.info("[ContactRepo] Status kontaktu zaktualizowany (REQUIRES_NEW): contactId={}, status={}, endedAt={}",
          contactId, newStatus, endedAt);
    }
  }

  /**
   * BE-466: restores the status of a contact whose transfer failed. No effect unless it is still TRANSFERRED.
   *
   * @return number of rows restored (0 or 1)
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public int restoreStatusIfTransferred(UUID contactId, UUID tenantId, String status, Instant endedAt) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);
    int updated = jdbcTemplate.update(
        """
            UPDATE contact
               SET status   = CAST(? AS VARCHAR),
                   ended_at = ?
             WHERE contact_id = ?
               AND tenant_id  = ?
               AND status     = 'TRANSFERRED'
            """,
        status,
        endedAt != null ? java.sql.Timestamp.from(endedAt) : null,
        contactId,
        tenantId
    );
    log.info("[ContactRepo] Cofnięcie oznaczenia TRANSFERRED: contactId={}, status={}, rows={}",
        contactId, status, updated);
    return updated;
  }

  // =========================================================================
  // Operacje na recording_url
  // =========================================================================

  /**
   * Aktualizuje URL nagrania dla podanego kontaktu.
   *
   * <p>Używane przez {@link com.contactcenter.domain.recording.RecordingService}
   * po pomyślnym uploadzie nagrania do S3.
   *
   * @param contactId    UUID kontaktu
   * @param tenantId     UUID tenanta (do weryfikacji RLS i assertSameTenant)
   * @param recordingUrl ścieżka S3 w formacie {@code /{tenantId}/{year}/{month}/{contactId}.mp3}
   * @return true gdy zapisano; false gdy kontakt nie istnieje albo jest zanonimizowany (BE-314) — wtedy
   *     wywołujący musi sam usunąć wysłany już obiekt S3
   */
  @Transactional
  public boolean updateRecordingUrl(UUID contactId, UUID tenantId, String recordingUrl) {
    assertSameTenant(tenantId, contactId);
    setTenantContextInDb(tenantId);

    // BE-314: the guard is part of the UPDATE itself, so that it is atomic against anonymize_customer: that function
    // updates the same contact row, so one of the two waits for the other and re-checks the row after the wait.
    int updated = jdbcTemplate.update(
        "UPDATE contact SET recording_url = ?, updated_at = NOW() "
            + "WHERE contact_id = ? AND tenant_id = ? AND anonymized_at IS NULL",
        recordingUrl,
        contactId,
        tenantId
    );

    if (updated == 0) {
      log.warn("[ContactRepository] recording_url nie zapisany (brak kontaktu lub kontakt zanonimizowany): "
          + "contactId={}, tenantId={}", contactId, tenantId);
      return false;
    }
    log.debug("[ContactRepository] Zaktualizowano recording_url: contactId={}", contactId);
    return true;
  }

  /**
   * Czy kontakt został zanonimizowany ({@code anonymized_at IS NOT NULL}, BE-314). Brak kontaktu daje false.
   * Sprawdzenie wstępne, żeby nie pobierać i nie wysyłać nagrania; sam zapis jest dodatkowo warunkowy.
   */
  @Transactional(readOnly = true)
  public boolean isAnonymized(UUID contactId, UUID tenantId) {
    assertSameTenant(tenantId, contactId);
    setTenantContextInDb(tenantId);
    Boolean anonymized = jdbcTemplate.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM contact WHERE contact_id = ? AND tenant_id = ? AND anonymized_at IS NOT NULL)",
        Boolean.class, contactId, tenantId);
    return Boolean.TRUE.equals(anonymized);
  }

  /**
   * Pobiera ścieżkę S3 nagrania dla danego kontaktu.
   *
   * <p>Używane przez {@link com.contactcenter.domain.recording.RecordingService}
   * do pobrania klucza S3 przed generowaniem presigned URL.
   *
   * @param contactId UUID kontaktu
   * @param tenantId  UUID tenanta (wymagany dla RLS)
   * @return Optional z ścieżką S3 lub empty jeśli nagranie nie istnieje
   */
  @Transactional(readOnly = true)
  public Optional<String> findRecordingUrl(UUID contactId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    return jdbcTemplate.query(
        "SELECT recording_url FROM contact WHERE contact_id = ? AND tenant_id = ?",
        rs -> {
          if (rs.next()) {
            return Optional.ofNullable(rs.getString("recording_url"));
          }
          return Optional.empty();
        },
        contactId,
        tenantId
    );
  }

  /**
   * Usuwa URL nagrania (ustawia NULL) dla podanego kontaktu.
   *
   * <p>Używane przez {@code RecordingRetentionJob} (com.contactcenter.domain.recording)
   * po usunięciu pliku z S3.
   *
   * @param contactId UUID kontaktu
   * @param tenantId  UUID tenanta
   */
  @Transactional
  public void clearRecordingUrl(UUID contactId, UUID tenantId) {
    assertSameTenant(tenantId, contactId);
    setTenantContextInDb(tenantId);

    jdbcTemplate.update(
        "UPDATE contact SET recording_url = NULL, updated_at = NOW() WHERE contact_id = ? AND tenant_id = ?",
        contactId,
        tenantId
    );

    log.debug("[ContactRepository] Wyczyszczono recording_url: contactId={}", contactId);
  }

  /**
   * Pobiera listę kontaktów z nagraniami, których data zakończenia jest starsza niż podana data.
   *
   * <p>Używane przez job retencji do identyfikacji nagrań do usunięcia.
   * Zapytanie jest ograniczone do tenanta przez RLS (set_tenant_context wywoływany przez callera)
   * oraz przez jawny filtr tenant_id dla bezpieczeństwa.
   *
   * @param tenantId           UUID tenanta
   * @param retentionCutoffSql data graniczna w formacie SQL (np. "NOW() - INTERVAL '90 days'")
   *                           – parametr jest już obliczony przez callera
   * @param cutoffTimestamp    timestamp graniczny (ended_at < cutoffTimestamp)
   * @param limit              maksymalna liczba rekordów do przetworzenia w jednej iteracji
   * @return lista par (contactId, recordingUrl) do usunięcia
   */
  @Transactional(readOnly = true)
  public java.util.List<ContactRecordingEntry> findExpiredRecordings(
      UUID tenantId,
      java.time.Instant cutoffTimestamp,
      int limit
  ) {
    setTenantContextInDb(tenantId);

    return jdbcTemplate.query(
        """
            SELECT contact_id, recording_url
            FROM contact
            WHERE tenant_id = ?
              AND recording_url IS NOT NULL
              AND ended_at IS NOT NULL
              AND ended_at < ?
            LIMIT ?
            """,
        (rs, rowNum) -> new ContactRecordingEntry(
            UUID.fromString(rs.getString("contact_id")),
            rs.getString("recording_url")
        ),
        tenantId,
        java.sql.Timestamp.from(cutoffTimestamp),
        limit
    );
  }

  /**
   * Pobiera listę kluczy S3 nagrań dla wszystkich kontaktów danego klienta.
   *
   * <p>Używane przez {@code GdprService} do usuwania nagrań z S3 podczas
   * anonimizacji klienta (prawo do bycia zapomnianym, RODO Art. 17).
   *
   * @param customerId UUID klienta
   * @param tenantId   UUID tenanta
   * @return lista kluczy S3 (recording_url) – może być pusta gdy brak nagrań
   */
  @Transactional(readOnly = true)
  public java.util.List<String> findRecordingUrlsByCustomer(UUID customerId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepository] Pobieranie recording_url dla klienta: customerId={}, tenant={}",
        customerId, tenantId);

    return jdbcTemplate.query(
        """
            SELECT recording_url
            FROM contact
            WHERE tenant_id   = ?
              AND customer_id = ?
              AND recording_url IS NOT NULL
            """,
        (rs, rowNum) -> rs.getString("recording_url"),
        tenantId,
        customerId
    );
  }

  /**
   * Pobiera wszystkie tenantId, które posiadają kontakty z nagraniami.
   *
   * <p>Od BE-196 job retencji łączy tę listę z {@code EmailMessageService#findTenantIdsWithEml()} (tenanci z EML
   * odpowiedzi bez nagrania).
   *
   * <p><strong>WYŁĄCZNIE DLA SCHEDULED JOB ({@code RecordingRetentionJob}) – POMIJA RLS.</strong>
   * Metoda celowo nie wywołuje {@code setTenantContextInDb()} – zwraca dane wszystkich tenantów (wymaga roli
   * połączenia omijającej RLS, jak w produkcji).
   * Jeśli zostanie wywołana przez pomyłkę ze ścieżki HTTP, ujawni dane cross-tenant.
   *
   * <p>Asercja w metodzie wymusza brak aktywnego TenantContext – jeśli kontekst HTTP jest
   * aktywny (co oznaczałoby błędne wywołanie z serwisu biznesowego), rzuca wyjątek.
   * Job retencji działa w wątku schedulera bez TenantContext.
   *
   * @return lista unikalnych tenant_id posiadających nagrania
   * @throws IllegalStateException gdy wywoływana z aktywnym TenantContext (błędne użycie)
   */
  @Transactional(readOnly = true)
  public java.util.List<UUID> findTenantsWithRecordings() {
    // Guard: ta metoda pomija RLS – tylko dla scheduled job (brak TenantContext w schedulerze).
    // Jeśli TenantContext jest aktywny – jesteśmy w wątku HTTP, co jest błędem.
    if (com.contactcenter.security.TenantContext.getTenantIdOrNull() != null) {
      throw new IllegalStateException(
          "[ContactRepository] findTenantsWithRecordings() wywołana z aktywnym " +
              "TenantContext – ta metoda jest przeznaczona wyłącznie dla scheduled job. " +
              "Dla zapytań per-tenant użyj findExpiredRecordings(tenantId, ...).");
    }
    // Brak setTenantContextInDb() – zapytanie globalne dla jobu retencji
    // RLS jest pomijane przez jawne zapytanie (potrzebujemy wszystkich tenantów)
    return jdbcTemplate.query(
        """
            SELECT DISTINCT tenant_id
            FROM contact
            WHERE recording_url IS NOT NULL
              AND ended_at IS NOT NULL
            """,
        (rs, rowNum) -> UUID.fromString(rs.getString("tenant_id"))
    );
  }

  // =========================================================================
  // AdminMetrics: agregacje per tenant dla SUPER_ADMIN (BE metryki platformy)
  // =========================================================================

  /**
   * Zlicza aktywne/w toku kontakty tenanta (BE-224: {@link OccupiedSlot#IN_PROGRESS_STATUSES_SQL} =
   * QUEUED, ASSIGNED, ACTIVE, ON_HOLD).
   *
   * <p>Semantyka: licznik "kontaktow zywych w tenancie" dla paneli administratora
   * ({@code TenantDetailMetrics.activeContacts}, {@code totalActiveContacts}) - NIE obciazenie agenta
   * (to {@link OccupiedSlot#AGENT_LOAD_STATUSES_SQL}, wymaga filtra {@code agent_id}) i NIE slot async
   * ({@link OccupiedSlot#STATUSES_SQL}, pomija QUEUED). Kontakt ASSIGNED (zroutowany, dzwoni, jeszcze
   * nieprzyjety) jest zywy, wiec jest liczony; nie jest to limit tenanta (wywolujacy tylko wyswietlaja wynik).
   *
   * <p>Wywoływana per tenant (jawny {@code tenantId}) – ustawia kontekst RLS przed zapytaniem,
   * bezpieczna do wywołania w pętli po wielu tenantach (wzorzec analogiczny do
   * {@code TenantPluginInstallationRepository#findAllEnabledByPluginVersionIdForTenant}:
   * N wywołań, jedno per tenant, zero bypassu RLS).
   *
   * <p>Używana przez {@code AdminMetricsService} do wyznaczenia {@code TenantDetailMetrics.activeContacts}
   * (pojedynczy tenant) oraz {@code AdminMetricsResponse.totalActiveContacts} (suma w pętli po tenantach).
   *
   * @param tenantId UUID tenanta
   * @return liczba aktywnych/w toku kontaktów tenanta
   */
  @Transactional(readOnly = true)
  public long countActiveContactsByTenantId(UUID tenantId) {
    setTenantContextInDb(tenantId);

    Number count = (Number) em.createNativeQuery("""
            SELECT COUNT(*) FROM contact
            WHERE tenant_id = CAST(:tenantId AS uuid)
              AND status IN (%s)
            """.formatted(OccupiedSlot.IN_PROGRESS_STATUSES_SQL))
        .setParameter("tenantId", tenantId.toString())
        .getSingleResult();

    return count.longValue();
  }

  /**
   * Agreguje statystyki kontaktów ZAKOŃCZONYCH tenanta dla wskazanego dnia (kalendarzowego,
   * granice dnia wyznaczone przez {@code java.sql.Date} – tak samo jak {@link #findAgentReportRows}).
   *
   * <p>Kryteria zgodne z {@link #buildAgentReportBaseSql()} (status COMPLETED/TRANSFERRED,
   * {@code duration_seconds IS NOT NULL}) – ta sama definicja "kontaktu zakończonego" co
   * w raportach agentów (BE-028), dla spójności metryk w całej platformie.
   *
   * <p>Wywoływana per tenant (jawny {@code tenantId}) w pętli przez {@code AdminMetricsService}
   * – N zapytań (N = liczba tenantów), NIE N zapytań per agent. Zero bypassu RLS.
   *
   * @param tenantId UUID tenanta
   * @param date     dzień, dla którego liczona jest agregacja
   * @return {@code Object[]} z czterema wartościami: {@code [contactsCount(Long), sumHandleTimeSeconds(Number),
   *         sumWaitTimeSeconds(Number), fcrCount(Long)]} – wszystkie 0 gdy brak kontaktów danego dnia
   */
  @Transactional(readOnly = true)
  public Object[] getDailyContactAggregate(UUID tenantId, java.time.LocalDate date) {
    setTenantContextInDb(tenantId);

    return (Object[]) em.createNativeQuery("""
            SELECT
                COUNT(*)                                                          AS contacts_count,
                COALESCE(SUM(duration_seconds), 0)                                 AS sum_handle_time,
                COALESCE(SUM(EXTRACT(EPOCH FROM (assigned_at - queued_at))), 0)    AS sum_wait_time,
                COALESCE(SUM(CASE
                    WHEN disposition_code NOT IN ('CALLBACK', 'TRANSFER', 'ESCALATE')
                    THEN 1 ELSE 0
                END), 0)                                                           AS fcr_count
            FROM contact
            WHERE tenant_id         = CAST(:tenantId AS uuid)
              AND started_at       >= :dayStart
              AND started_at       <  :dayEnd
              AND status           IN ('COMPLETED', 'TRANSFERRED')
              AND duration_seconds IS NOT NULL
            """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("dayStart", java.sql.Date.valueOf(date))
        .setParameter("dayEnd", java.sql.Date.valueOf(date.plusDays(1)))
        .getSingleResult();
  }

  /**
   * Agreguje liczbę kontaktów ZAKOŃCZONYCH tenanta w podanym zakresie dat (kalendarzowo,
   * oba krańce {@code fromDate}/{@code toDate} WŁĄCZNIE), pogrupowaną po kanale.
   *
   * <p>Używa DOKŁADNIE tej samej definicji "kontaktu" co {@link #getDailyContactAggregate}
   * (status COMPLETED/TRANSFERRED, {@code duration_seconds IS NOT NULL}) – gdy zakres zawęzi się
   * do pojedynczego dnia ({@code fromDate == toDate}), suma zwróconych liczników MUSI się zgadzać
   * z {@code contactsCount} z {@link #getDailyContactAggregate} dla tego samego tenanta/dnia.
   * To jest kluczowe dla spójności {@code TenantChannelRow.total()} z {@code TenantMetrics.contactsToday}
   * w odpowiedzi {@code GET /api/admin/metrics/contacts-by-channel} (BE metryki platformy).
   *
   * <p>{@code toDate} jest krańcem WŁĄCZNYM zakresu – analogicznie jak {@code date.plusDays(1)}
   * w {@link #getDailyContactAggregate}, tutaj granica wykluczająca dla SQL jest liczona
   * wewnętrznie jako {@code toDate.plusDays(1)}, żeby objąć cały ostatni dzień zakresu.
   *
   * <p>Wywoływana per tenant (jawny {@code tenantId}) w pętli przez {@code AdminMetricsService}
   * – N zapytań (N = liczba tenantów), zero bypassu RLS.
   *
   * @param tenantId UUID tenanta
   * @param fromDate pierwszy dzień zakresu (włącznie)
   * @param toDate   ostatni dzień zakresu (włącznie)
   * @return lista wierszy {@code [channel(String), count(Number)]} – po jednym wierszu na kanał
   *         z co najmniej jednym kontaktem w zakresie (kanały bez żadnego kontaktu NIE są
   *         zwracane – zero-fill dla brakujących kanałów wykonywany po stronie
   *         {@code AdminMetricsService}, zgodnie z kanoniczną listą kanałów)
   */
  @Transactional(readOnly = true)
  public List<Object[]> getContactCountsByChannelInRange(
      UUID tenantId, java.time.LocalDate fromDate, java.time.LocalDate toDate) {
    setTenantContextInDb(tenantId);

    @SuppressWarnings("unchecked")
    List<Object[]> results = em.createNativeQuery("""
            SELECT
                channel,
                COUNT(*) AS contacts_count
            FROM contact
            WHERE tenant_id         = CAST(:tenantId AS uuid)
              AND started_at       >= :fromDate
              AND started_at       <  :toDateExclusive
              AND status           IN ('COMPLETED', 'TRANSFERRED')
              AND duration_seconds IS NOT NULL
            GROUP BY channel
            """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("fromDate", java.sql.Date.valueOf(fromDate))
        .setParameter("toDateExclusive", java.sql.Date.valueOf(toDate.plusDays(1)))
        .getResultList();

    return results;
  }

  // =========================================================================
  // BE-028: Agregacje raportów agentów
  // =========================================================================

  /**
   * Pobiera paginowane, zagregowane statystyki agentów za dany zakres dat.
   *
   * <p>Grupuje zakończone kontakty (status = COMPLETED) według agenta, dnia i kanału.
   * Zwraca tablice {@code Object[]} z kolumnami w kolejności:
   * {@code [agent_id, agent_name, report_date, contacts_count, avg_handle_time, avg_wait_time, fcr, channel]}.
   *
   * <p>Filtr {@code :agentId IS NULL} obsługiwany po stronie Java przez warunkowe
   * dołączanie klauzul SQL – to samo podejście co w {@link #findContacts} (unikamy
   * błędu {@code lower(bytea) does not exist} Hibernate 6 przy parametrach UUID z null).
   *
   * @param tenantId UUID tenanta
   * @param agentId  filtr po agencie (null = wszystkie)
   * @param queueId  filtr po kolejce (null = wszystkie)
   * @param channel  filtr po kanale (null = wszystkie)
   * @param dateFrom data początku zakresu (włącznie)
   * @param dateTo   data końca zakresu (wyłącznie – zapytanie używa {@code < dateTo + 1})
   * @param offset   offset paginacji
   * @param size     rozmiar strony
   * @return lista wierszy agregacji jako Object[]
   */
  @Transactional(readOnly = true)
  public List<Object[]> findAgentReportRows(UUID tenantId, UUID agentId, UUID queueId,
      String channel,
      java.time.LocalDate dateFrom, java.time.LocalDate dateTo,
      int offset, int size) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] Raport agentów: tenant={}, dateFrom={}, dateTo={}, agentId={}, queueId={}, channel={}",
        tenantId, dateFrom, dateTo, agentId, queueId, channel);

    StringBuilder sql = buildAgentReportBaseSql();
    Map<String, Object> params = new java.util.HashMap<>();
    params.put("tenantId", tenantId.toString());
    params.put("dateFrom", java.sql.Date.valueOf(dateFrom));
    params.put("dateTo", java.sql.Date.valueOf(dateTo.plusDays(1)));

    appendAgentReportFilters(sql, params, agentId, queueId, channel);

    sql.append("""
        GROUP BY u.user_id, u.first_name, u.last_name, u.email, DATE(c.started_at), c.channel
        ORDER BY report_date DESC, contacts_count DESC
        LIMIT :size OFFSET :offset
        """);
    params.put("size", size);
    params.put("offset", offset);

    @SuppressWarnings("unchecked")
    List<Object[]> results = buildTypedNativeQuery(sql.toString(), null, params).getResultList();

    log.debug("[ContactRepo] Raport agentów: znaleziono {} wierszy", results.size());
    return results;
  }

  /**
   * Zlicza łączną liczbę wierszy raportu agentów – do metadanych paginacji.
   *
   * <p>Wykonuje zapytanie COUNT z tą samą logiką filtrowania co
   * {@link #findAgentReportRows}, ale bez GROUP BY (zlicza grupy przez podzapytanie).
   *
   * @param tenantId UUID tenanta
   * @param agentId  filtr po agencie (null = wszystkie)
   * @param queueId  filtr po kolejce (null = wszystkie)
   * @param channel  filtr po kanale (null = wszystkie)
   * @param dateFrom data początku zakresu
   * @param dateTo   data końca zakresu
   * @return łączna liczba wierszy grupowania (agent + dzień + kanał)
   */
  @Transactional(readOnly = true)
  public long countAgentReportRows(UUID tenantId, UUID agentId, UUID queueId,
      String channel,
      java.time.LocalDate dateFrom, java.time.LocalDate dateTo) {
    setTenantContextInDb(tenantId);

    StringBuilder innerSql = buildAgentReportBaseSql();
    Map<String, Object> params = new java.util.HashMap<>();
    params.put("tenantId", tenantId.toString());
    params.put("dateFrom", java.sql.Date.valueOf(dateFrom));
    params.put("dateTo", java.sql.Date.valueOf(dateTo.plusDays(1)));

    appendAgentReportFilters(innerSql, params, agentId, queueId, channel);

    innerSql.append("GROUP BY u.user_id, u.first_name, u.last_name, u.email, DATE(c.started_at), c.channel");

    String countSql = "SELECT COUNT(*) FROM (" + innerSql + ") AS report_rows";

    Number count = (Number)buildTypedNativeQuery(countSql, null, params).getSingleResult();
    return count.longValue();
  }

  // =========================================================================
  // Metody pomocnicze dla raportów (BE-028)
  // =========================================================================

  /**
   * Buduje bazowe zapytanie SELECT dla raportu agentów (bez filtrów opcjonalnych i GROUP BY).
   */
  private StringBuilder buildAgentReportBaseSql() {
    return new StringBuilder("""
        SELECT
            u.user_id::text                                     AS agent_id,
            COALESCE(u.first_name || ' ' || u.last_name,
                     u.email)                                   AS agent_name,
            DATE(c.started_at)                                  AS report_date,
            COUNT(*)                                            AS contacts_count,
            COALESCE(AVG(c.duration_seconds), 0)                AS avg_handle_time,
            COALESCE(AVG(EXTRACT(EPOCH FROM
                (c.assigned_at - c.queued_at))), 0)             AS avg_wait_time,
            COALESCE(AVG(CASE
                WHEN c.disposition_code NOT IN
                     ('CALLBACK', 'TRANSFER', 'ESCALATE')
                THEN 1.0 ELSE 0.0
            END), 0)                                            AS fcr,
            c.channel
        FROM contact c
        JOIN app_user u ON c.agent_id = u.user_id
        WHERE c.tenant_id  = CAST(:tenantId AS uuid)
          AND c.started_at >= :dateFrom
          AND c.started_at <  :dateTo
          AND c.status     IN ('COMPLETED', 'TRANSFERRED')
          AND c.duration_seconds IS NOT NULL
        """);
  }

  /**
   * Dołącza opcjonalne filtry do zapytania raportu agentów.
   */
  private void appendAgentReportFilters(StringBuilder sql, Map<String, Object> params,
      UUID agentId, UUID queueId, String channel) {
    if (agentId != null) {
      sql.append("  AND c.agent_id = CAST(:agentId AS uuid)\n");
      params.put("agentId", agentId.toString());
    }
    if (queueId != null) {
      sql.append("  AND c.queue_id = CAST(:queueId AS uuid)\n");
      params.put("queueId", queueId.toString());
    }
    if (channel != null && !channel.isBlank()) {
      sql.append("  AND ").append(ContactChannels.channelFilterSql("c.channel", channel)).append("\n");
      if (!ContactChannels.isChannelFamilyFilter(channel)) {
        params.put("channel", channel);
      }
    }
  }

  // =========================================================================
  // EMAIL INBOUND↔OUTBOUND – powiązania przez channelMetadata (BE-040 follow-up)
  // =========================================================================

  /**
   * Zwraca listę kontaktów, w których {@code channel_metadata->>'key' = value}.
   *
   * <p>Używane przez {@code ContactController.getRelatedContacts()} do znajdowania
   * odpowiedzi OUTBOUND powiązanych z danym kontaktem INBOUND EMAIL poprzez
   * {@code channel_metadata->>'inboundContactId'}.
   *
   * <p>Zapytanie natywne – JSONB operator {@code ->>} zwraca wartość jako TEXT,
   * więc porównanie z parametrem String jest bezpieczne bez castowania.
   *
   * @param key      klucz JSON w channel_metadata (np. {@code "inboundContactId"})
   * @param value    oczekiwana wartość tekstowa
   * @param tenantId UUID tenanta (cross-tenant safety)
   * @return lista kontaktów spełniających kryterium (posortowana od najnowszych)
   */
  @Transactional(readOnly = true)
  @SuppressWarnings("unchecked")
  public List<Contact> findByChannelMetadataValue(String key, String value, UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findByChannelMetadataValue: key={}, value={}, tenant={}", key, value, tenantId);

    return em.createNativeQuery("""
            SELECT * FROM contact
            WHERE tenant_id = CAST(:tenantId AS uuid)
              AND channel_metadata->>:key = :value
            ORDER BY started_at DESC
            """,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("key", key)
        .setParameter("value", value)
        .getResultList();
  }

  // =========================================================================
  // BE-021: Wait Time Estimation – zapytania agregujące
  // =========================================================================

  /**
   * Oblicza średni czas obsługi kontaktu (handle time) w sekundach dla danej kolejki
   * na podstawie zakończonych kontaktów z ostatnich 7 dni.
   *
   * <p>Używa EXTRACT(EPOCH FROM (ended_at - started_at)) do obliczenia czasu w sekundach.
   * COALESCE zwraca wartość domyślną 300s (5 minut) gdy brak danych historycznych.
   *
   * <p>Nie wywołuje {@code setTenantContextInDb()} – metoda wywoływana z kontekstu
   * scheduled job iterującego po tenantach. Filtr {@code tenant_id} zapewnia izolację.
   *
   * @param tenantId UUID tenanta
   * @param queueId  UUID kolejki
   * @return średni czas obsługi w sekundach (domyślnie 300 jeśli brak danych)
   */
  @Transactional(readOnly = true)
  public double getAvgHandleTimeSeconds(UUID tenantId, UUID queueId) {
    log.debug("[ContactRepo] AVG handle time: tenant={}, queue={}", tenantId, queueId);

    Number result = (Number)em.createNativeQuery(
            """
                SELECT COALESCE(
                    AVG(EXTRACT(EPOCH FROM (ended_at - started_at))),
                    300
                )
                FROM contact
                WHERE tenant_id  = CAST(:tenantId AS uuid)
                  AND queue_id   = CAST(:queueId  AS uuid)
                  AND started_at >= NOW() - INTERVAL '7 days'
                  AND ended_at IS NOT NULL
                """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("queueId", queueId.toString())
        .getSingleResult();

    double avg = result != null ? result.doubleValue() : 300.0;
    log.debug("[ContactRepo] AVG handle time dla queue={}: {}s", queueId, avg);
    return avg;
  }

  /**
   * Zlicza kontakty w statusie QUEUED dla danej kolejki tenanta.
   *
   * <p>Używane przez {@link com.contactcenter.domain.queue.WaitTimeEstimationService}
   * do wyznaczania liczby oczekujących kontaktów przy obliczaniu EWT.
   *
   * <p>Nie wywołuje {@code setTenantContextInDb()} – analogicznie do
   * {@link #getAvgHandleTimeSeconds}, izolacja zapewniana przez jawny filtr tenant_id.
   *
   * @param tenantId UUID tenanta
   * @param queueId  UUID kolejki
   * @return liczba kontaktów ze statusem QUEUED
   */
  @Transactional(readOnly = true)
  public int countWaitingByQueueId(UUID tenantId, UUID queueId) {
    log.debug("[ContactRepo] Liczba oczekujących: tenant={}, queue={}", tenantId, queueId);

    Number count = (Number)em.createNativeQuery(
            """
                SELECT COUNT(*)
                FROM contact
                WHERE tenant_id  = CAST(:tenantId AS uuid)
                  AND queue_id   = CAST(:queueId  AS uuid)
                  AND status     = 'QUEUED'
                """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("queueId", queueId.toString())
        .getSingleResult();

    int waiting = count != null ? count.intValue() : 0;
    log.debug("[ContactRepo] Oczekujących w queue={}: {}", queueId, waiting);
    return waiting;
  }

  /**
   * Oblicza średni czas oczekiwania (w sekundach) kontaktów AKTUALNIE czekających
   * w kolejkach tenanta (status QUEUED), na podstawie {@code NOW() - queued_at}.
   *
   * <p>Odzwierciedla rzeczywisty czas oczekiwania "na żywo" – jeśli w kolejce
   * czeka jeden klient od kilku minut, zwrócona wartość odda ten czas.
   *
   * <p>Warunek {@code queue_id IS NOT NULL} jest kluczowy: kontakt jest tworzony ze
   * statusem QUEUED i {@code queued_at = NOW()} już przy odebraniu połączenia przez
   * webhook (zanim klient wejdzie do IVR). {@code queue_id} jest ustawiane dopiero
   * przy transferze IVR → kolejka agentów ({@code QUEUE_TRANSFER}). Bez tego warunku
   * KPI liczyłoby też czas spędzony w IVR jako "czas oczekiwania na agenta".
   *
   * <p>Nie wywołuje {@code setTenantContextInDb()} – analogicznie do
   * {@link #getAvgHandleTimeSeconds}, izolacja zapewniana przez jawny filtr tenant_id.
   *
   * @param tenantId UUID tenanta
   * @return średni czas oczekiwania w sekundach (0.0 jeśli brak kontaktów QUEUED)
   */
  @Transactional(readOnly = true)
  public double getAvgCurrentWaitSeconds(UUID tenantId) {
    log.debug("[ContactRepo] AVG current wait time: tenant={}", tenantId);

    Number result = (Number)em.createNativeQuery(
            """
                SELECT COALESCE(
                    AVG(EXTRACT(EPOCH FROM (NOW() - queued_at))),
                    0
                )
                FROM contact
                WHERE tenant_id = CAST(:tenantId AS uuid)
                  AND status    = 'QUEUED'
                  AND queued_at IS NOT NULL
                  AND queue_id  IS NOT NULL
                """)
        .setParameter("tenantId", tenantId.toString())
        .getSingleResult();

    double avg = result != null ? result.doubleValue() : 0.0;
    log.debug("[ContactRepo] AVG current wait time dla tenant={}: {}s", tenantId, avg);
    return avg;
  }

  // =========================================================================
  // BE-018: Social Media – wyszukiwanie aktywnych kontaktów
  // =========================================================================

  /**
   * Szuka aktywnego kontaktu social media dla danego nadawcy.
   *
   * <p>Aktywny kontakt social to kontakt ze statusem QUEUED, ASSIGNED, ACTIVE lub ON_HOLD
   * (BE-154: spójnie z e-mail - follow-up w trakcie ASSIGNED/ON_HOLD dołącza zamiast tworzyć duplikat),
   * z kanałem odpowiadającym platformie (SOCIAL_FACEBOOK, SOCIAL_INSTAGRAM, SOCIAL_WHATSAPP)
   * i remote_address równym zewnętrznemu ID nadawcy.
   *
   * <p>Używane przez {@code SocialMessageService} do dołączania nowych wiadomości
   * do istniejącej rozmowy zamiast tworzenia nowego kontaktu za każdym razem.
   *
   * @param tenantId          UUID tenanta
   * @param senderExternalId  ID nadawcy na platformie (np. Facebook user ID)
   * @param channel           kanał (np. "SOCIAL_FACEBOOK")
   * @return Optional z aktywnym kontaktem lub empty gdy brak
   */
  @Transactional(readOnly = true)
  public Optional<Contact> findActiveSocialContact(UUID tenantId, String senderExternalId, String channel) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] Szukam aktywnego kontaktu social: tenant={}, sender={}, channel={}",
        tenantId, PhoneMasking.mask(senderExternalId), channel);

    @SuppressWarnings("unchecked")
    // BE-224: the status literal below is deliberate, NOT OccupiedSlot.IN_PROGRESS_STATUSES_SQL - it means "open
    // conversation of this sender" (follow-up matching), a different meaning with the same members today.
    List<Contact> results = em.createNativeQuery(
            """
                SELECT * FROM contact
                WHERE tenant_id     = CAST(:tenantId AS uuid)
                  AND channel       = CAST(:channel AS VARCHAR)
                  AND remote_address = :senderExternalId
                  AND status        IN ('QUEUED', 'ASSIGNED', 'ACTIVE', 'ON_HOLD')
                LIMIT 1
                """,
            Contact.class)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("channel", channel)
        .setParameter("senderExternalId", senderExternalId)
        .getResultList();

    log.debug("[ContactRepo] Aktywny kontakt social {}: {}",
        PhoneMasking.mask(senderExternalId), results.isEmpty() ? "nie znaleziono" : results.get(0).getContactId());

    return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
  }

  /**
   * BE-168: re-checks, under a shared row lock, that the social contact read earlier by
   * {@link #findActiveSocialContact} is still open, so an inbound message can be attached to it
   * atomically (the lock lives until the surrounding transaction ends - the caller saves the message
   * in the same transaction).
   *
   * <p>{@code FOR SHARE} on the single contact row (PK lookup, {@code started_at} prunes the partitioned
   * table): a concurrent close (UPDATE to a terminal status) either commits first - under READ COMMITTED the
   * WHERE is re-evaluated after the wait, the row no longer matches and this returns {@code false} - or it
   * waits until the message transaction commits. Only this ONE row is locked and nothing else on {@code contact}
   * is written afterwards, so no lock ordering problem arises (the e-mail join, BE-154, takes the same lock
   * type on the same single row).
   *
   * <p>{@code started_at = :startedAt} (the partition key, never NULL - {@code requireNonNull}) is a plain
   * equality on a bound parameter, so the partitioned table is pruned to a single partition.
   *
   * <p>Must be called inside a transaction ({@code Propagation.MANDATORY} - it throws instead of silently
   * releasing the lock at once and protecting nothing).
   *
   * @return true = contact still QUEUED/ASSIGNED/ACTIVE/ON_HOLD and locked; false = lost race (route as new)
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean lockActiveSocialContactShared(UUID tenantId, UUID contactId, String channel,
                                               String senderExternalId, Instant startedAt) {
    Objects.requireNonNull(startedAt, "startedAt (partition key, Contact.startedAt is non-null)");
    setTenantContextInDb(tenantId);

    // BE-224: the status literal below is deliberate, NOT OccupiedSlot.IN_PROGRESS_STATUSES_SQL - it means "open
    // conversation of this sender" (follow-up matching), a different meaning with the same members today.
    List<?> rows = em.createNativeQuery(
            """
                SELECT 1 FROM contact
                WHERE contact_id     = CAST(:contactId AS uuid)
                  AND tenant_id      = CAST(:tenantId AS uuid)
                  AND channel        = CAST(:channel AS VARCHAR)
                  AND remote_address = :senderExternalId
                  AND status         IN ('QUEUED', 'ASSIGNED', 'ACTIVE', 'ON_HOLD')
                  AND started_at     = :startedAt
                FOR SHARE
                """)
        .setParameter("contactId", contactId.toString())
        .setParameter("tenantId", tenantId.toString())
        .setParameter("channel", channel)
        .setParameter("senderExternalId", senderExternalId)
        .setParameter("startedAt", startedAt)
        .getResultList();
    return !rows.isEmpty();
  }

  // =========================================================================
  // BE-046: ASSIGNED status monitoring (ContactAssignmentMonitor)
  // =========================================================================

  /**
   * Zwraca kontakty ze statusem ASSIGNED, których assigned_at jest starsze niż podany próg.
   *
   * <p>Zapytanie cross-tenant (bez wywołania {@code setTenantContextInDb()}) – używane
   * wyłącznie przez wewnętrzny scheduler {@code ContactAssignmentMonitor}. Aplikacja łączy
   * się jako user {@code postgres} (superuser), który domyślnie omija RLS PostgreSQL.
   * Nie wolno wywoływać tej metody ze ścieżki HTTP – ujawniłoby dane cross-tenant.
   *
   * @param assignedBefore próg czasowy – kontakty z assigned_at starszym od tego progu
   * @return lista "przestarzałych" kontaktów ASSIGNED (posortowana od najstarszych)
   */
  @Transactional(readOnly = true)
  @SuppressWarnings("unchecked")
  public List<Contact> findStaleAssignedContacts(Instant assignedBefore) {
    log.debug("[ContactRepo] findStaleAssignedContacts: assignedBefore={}", assignedBefore);

    // Zapytanie JPQL bez setTenantContextInDb() – cross-tenant dla schedulera.
    // Postgres superuser omija RLS, więc zwraca rekordy wszystkich tenantów.
    List<Contact> results = em.createQuery(
            "SELECT c FROM Contact c WHERE c.status = 'ASSIGNED' AND c.assignedAt < :cutoff",
            Contact.class)
        .setParameter("cutoff", assignedBefore)
        .getResultList();

    log.debug("[ContactRepo] findStaleAssignedContacts: znaleziono {} kontaktów", results.size());
    return results;
  }

  /**
   * Zwraca kontakt aktualnie przypisany (status ASSIGNED) do danego agenta.
   *
   * <p>Używane przez endpoint {@code GET /api/agent/me/assigned-contact} do recovery
   * po reconnect WebSocket – agent może pobrać informacje o oczekującym połączeniu
   * przydzielonym przez routing, jeśli WS event nie dotarł przy pierwszym połączeniu.
   *
   * @param agentId  UUID agenta
   * @param tenantId UUID tenanta
   * @return Optional z kontaktem ASSIGNED lub empty gdy brak
   */
  @Transactional(readOnly = true)
  public Optional<Contact> findAssignedContactForAgent(UUID agentId, UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findAssignedContactForAgent: agentId={}, tenant={}", agentId, tenantId);

    @SuppressWarnings("unchecked")
    List<Contact> results = em.createQuery(
            "SELECT c FROM Contact c WHERE c.agentId = :agentId AND c.tenantId = :tenantId " +
            "AND c.status = 'ASSIGNED'",
            Contact.class)
        .setParameter("agentId", agentId)
        .setParameter("tenantId", tenantId)
        .setMaxResults(1)
        .getResultList();

    return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
  }

  /**
   * Active contacts of one agent (BE-157): statuses ASSIGNED/ACTIVE/ON_HOLD plus derived ACW
   * (COMPLETED PHONE contact without disposition that ended at or after {@code wrapUpSince}).
   *
   * <p>At most two tenant-scoped queries regardless of the data size: (1) open contacts, (2) ACW contacts
   * newest-first, only as many as still fit under {@code limit}. Truncation therefore always keeps open
   * contacts (a ringing contact must never disappear) and drops the OLDEST ACW by {@code ended_at}.
   * If open contacts alone exceed {@code limit} (practically impossible - the frontend caps open tabs),
   * the first {@code limit} in the final order are kept, deterministically.
   *
   * <p>Final order of the returned list: {@code assigned_at ASC NULLS LAST, created_at ASC, contact_id ASC}
   * (contact_id compared like PostgreSQL does: bytewise == lexicographic hex).
   *
   * @param agentId      agent (owner of the contacts)
   * @param tenantId     tenant
   * @param wrapUpSince  lower bound of {@code ended_at} for ACW contacts
   * @param limit        maximum number of returned contacts
   * @return contacts in the stable order described above, never more than {@code limit}
   */
  @Transactional(readOnly = true)
  public List<Contact> findActiveContactsForAgent(UUID agentId, UUID tenantId, Instant wrapUpSince, int limit) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findActiveContactsForAgent: agentId={}, tenant={}, wrapUpSince={}, limit={}",
        agentId, tenantId, wrapUpSince, limit);

    List<Contact> open = em.createQuery(
            "SELECT c FROM Contact c WHERE c.agentId = :agentId AND c.tenantId = :tenantId " +
            "AND c.status IN ('ASSIGNED', 'ACTIVE', 'ON_HOLD') " +
            "ORDER BY c.assignedAt ASC NULLS LAST, c.createdAt ASC, c.contactId ASC",
            Contact.class)
        .setParameter("agentId", agentId)
        .setParameter("tenantId", tenantId)
        .setMaxResults(limit)
        .getResultList();

    List<Contact> merged = new ArrayList<>(open);
    int remaining = limit - open.size();
    if (remaining > 0) {
      List<Contact> wrapUp = em.createQuery(
              "SELECT c FROM Contact c WHERE c.agentId = :agentId AND c.tenantId = :tenantId " +
              "AND c.status = 'COMPLETED' AND c.dispositionCode IS NULL AND c.channel = 'PHONE' " +
              "AND c.endedAt IS NOT NULL AND c.endedAt >= :wrapUpSince " +
              "ORDER BY c.endedAt DESC, c.contactId ASC",
              Contact.class)
          .setParameter("agentId", agentId)
          .setParameter("tenantId", tenantId)
          .setParameter("wrapUpSince", wrapUpSince)
          .setMaxResults(remaining)
          .getResultList();
      merged.addAll(wrapUp);
    }

    merged.sort(Comparator
        .comparing(Contact::getAssignedAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
        .thenComparing(Contact::getCreatedAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
        .thenComparing(c -> c.getContactId().toString()));
    return merged;
  }

  // =========================================================================
  // Agent queue view – dane potrzebne do sidebaru agenta
  // =========================================================================

  /**
   * Zwraca listę oczekujących kontaktów (status QUEUED) z detalami potrzebnymi
   * do wyświetlenia w sidebarze agenta.
   *
   * <p>Zapytanie natywne z LEFT JOIN do {@code queue} i {@code customer}.
   * Gdy klient jest znany – zwraca imię i nazwisko; w przeciwnym razie {@code remote_address}.
   * Limit 50 – spójny z {@link #findQueuedContacts}.
   *
   * <p>BE-269: selekcja „routowalne QUEUED" jest wspólna z {@link #findQueuedContacts}
   * ({@link #routableQueuedPredicate}) - PHONE bez {@code queue_id} (rozmówca w IVR) nie jest pokazywany
   * i nie zużywa limitu; kanały async (EMAIL/SOCIAL_*) bez kolejki zostają widoczne (jak dotąd).
   *
   * @param tenantId UUID tenanta
   * @return lista projekcji {@link QueuedContactView} posortowana wg queued_at ASC
   */
  @Transactional(readOnly = true)
  public List<QueuedContactView> findQueuedContactsForAgentView(UUID tenantId) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findQueuedContactsForAgentView: tenant={}", tenantId);

    List<Object[]> rows = jdbcTemplate.query(
        """
            SELECT
                c.contact_id::text,
                c.channel,
                c.remote_address,
                c.queued_at,
                COALESCE(
                    NULLIF(TRIM(COALESCE(cu.first_name,'') || ' ' || COALESCE(cu.last_name,'')), ''),
                    c.remote_address
                ) AS customer_name,
                COALESCE(q.name, '') AS queue_name
            FROM contact c
            LEFT JOIN queue q
                   ON c.queue_id  = q.queue_id
                  AND q.tenant_id = c.tenant_id
            LEFT JOIN customer cu
                   ON c.customer_id  = cu.customer_id
                  AND cu.tenant_id   = c.tenant_id
            WHERE c.tenant_id = CAST(? AS uuid)
              AND c.status    = 'QUEUED'
              AND """ + routableQueuedPredicate("c") + """

            ORDER BY c.queued_at ASC NULLS LAST
            LIMIT 50
            """,
        (rs, rowNum) -> new Object[]{
            rs.getString("contact_id"),
            rs.getString("channel"),
            rs.getString("remote_address"),
            rs.getTimestamp("queued_at"),
            rs.getString("customer_name"),
            rs.getString("queue_name")
        },
        tenantId.toString()
    );

    List<QueuedContactView> views = rows.stream()
        .map(row -> new QueuedContactView(
            UUID.fromString((String) row[0]),
            (String) row[1],
            (String) row[2],
            row[3] != null ? ((java.sql.Timestamp) row[3]).toInstant() : null,
            (String) row[4],
            (String) row[5]
        ))
        .toList();

    log.debug("[ContactRepo] findQueuedContactsForAgentView: znaleziono {} kontaktów", views.size());
    return views;
  }

  // =========================================================================
  // AgentKPI – statystyki agenta za bieżący dzień (BE-AgentKPI)
  // =========================================================================

  /**
   * Pobiera zagregowane KPI agenta za podany zakres dat (dzień UTC).
   *
   * <p>Zapytanie zawsze zwraca dokładnie jeden wiersz – COUNT może wynosić 0,
   * a COALESCE zapewnia wartości domyślne 0 dla pozostałych kolumn.
   *
   * <p>Kolumny wynikowe (w kolejności):
   * <ol>
   *   <li>{@code contacts_count}   – liczba zakończonych kontaktów</li>
   *   <li>{@code avg_handle_time}  – AVG(duration_seconds), 0 gdy brak</li>
   *   <li>{@code sla_percent}      – % kontaktów z (assigned_at - queued_at) &lt; 30s, 0 gdy brak</li>
   * </ol>
   *
   * <p>BE-158: czas pracy NIE jest już liczony tym zapytaniem (wcześniej: od pierwszego ZAKOŃCZONEGO
   * kontaktu dnia). Wylicza go {@code AgentSelfController} z {@code app_user.last_login_at}.
   *
   * @param agentId  UUID agenta
   * @param tenantId UUID tenanta
   * @param dayStart początek dnia UTC (włącznie)
   * @param dayEnd   koniec dnia UTC (wyłącznie)
   * @return tablica Object[] z trzema wartościami liczbowymi (contacts_count, avg_handle_time, sla_percent)
   */
  @Transactional(readOnly = true)
  public Object[] findAgentKpiToday(UUID agentId, UUID tenantId, Instant dayStart, Instant dayEnd) {
    setTenantContextInDb(tenantId);

    log.debug("[ContactRepo] findAgentKpiToday: agentId={}, tenant={}, dayStart={}, dayEnd={}",
        agentId, tenantId, dayStart, dayEnd);

    return (Object[]) em.createNativeQuery(
            """
                SELECT
                    COUNT(*)                                                        AS contacts_count,
                    COALESCE(AVG(c.duration_seconds), 0)                           AS avg_handle_time,
                    COALESCE(
                        AVG(CASE
                            WHEN c.assigned_at IS NOT NULL AND c.queued_at IS NOT NULL
                             AND EXTRACT(EPOCH FROM (c.assigned_at - c.queued_at)) < 30
                            THEN 1.0 ELSE 0.0
                        END) * 100,
                        0
                    )                                                               AS sla_percent
                FROM contact c
                WHERE c.tenant_id  = CAST(:tenantId AS uuid)
                  AND c.agent_id   = CAST(:agentId AS uuid)
                  AND c.started_at >= :dayStart
                  AND c.started_at <  :dayEnd
                  AND c.status     IN ('COMPLETED', 'TRANSFERRED')
                  AND c.duration_seconds IS NOT NULL
                """)
        .setParameter("tenantId", tenantId.toString())
        .setParameter("agentId", agentId.toString())
        .setParameter("dayStart", dayStart)
        .setParameter("dayEnd", dayEnd)
        .getSingleResult();
  }

  /**
   * Zapisuje transkrypt nagrania (Whisper) do pola {@code notes} kontaktu.
   *
   * <p>Dedykowany natywny UPDATE – nie ładuje całej encji do pamięci.
   * Analogicznie do {@link #updateConferenceSidInMetadata} i {@link #updateRecordingUrl}.
   *
   * <p>Wywoływany przez {@code TwilioRecordingDownloadService} (com.contactcenter.domain.recording) po pomyślnej transkrypcji
   * nagrania przez voicebot Whisper. Błąd jest logowany przez calling service –
   * ta metoda rzuca wyjątek gdy kontakt nie istnieje.
   *
   * @param contactId UUID kontaktu
   * @param tenantId  UUID tenanta (cross-tenant safety)
   * @param notes     treść transkryptu do zapisania
   * @return true gdy zapisano; false gdy kontakt jest zanonimizowany (BE-374) - notatki to tekst wolny, który może
   *     zawierać dane osobowe, więc nie wracają do zanonimizowanego kontaktu (warunek w samym UPDATE, atomowo
   *     względem {@code anonymize_customer})
   * @throws com.contactcenter.domain.exception.ResourceNotFoundException gdy kontakt nie istnieje
   */
  @Transactional
  public boolean updateNotes(UUID contactId, UUID tenantId, String notes) {
    assertSameTenant(tenantId);
    setTenantContextInDb(tenantId);

    int updated = jdbcTemplate.update("""
            UPDATE contact
               SET notes      = ?,
                   updated_at = NOW()
             WHERE contact_id = ?::uuid
               AND tenant_id  = ?::uuid
               AND anonymized_at IS NULL
            """,
        notes, contactId.toString(), tenantId.toString());

    if (updated == 0) {
      // 0 rows: either no such contact, or it is anonymised (anonymized_at is never cleared, so the re-check is stable).
      if (isAnonymized(contactId, tenantId)) {
        return false;
      }
      throw new com.contactcenter.domain.exception.ResourceNotFoundException(
          "Kontakt nie istnieje: " + contactId);
    }
    log.debug("[ContactRepo] Zaktualizowano notes (transkrypt): contactId={}, length={}", contactId, notes.length());
    return true;
  }

}
