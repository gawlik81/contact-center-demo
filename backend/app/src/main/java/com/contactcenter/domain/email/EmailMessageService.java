package com.contactcenter.domain.email;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Serwis domenowy zapewniający odczyt wiadomości email ({@link EmailMessage}) dla
 * konsumentów cross-domain ({@code domain.contact}) oraz dla {@code api.email.EmailController}.
 *
 * <p>Stanowi fasadę nad {@link EmailMessageRepository} – wszystkie metody są
 * prostym przekazaniem do repozytorium, bez dodatkowej logiki biznesowej.
 */
public interface EmailMessageService {

    /**
     * Pobiera wiadomość po UUID ({@code message_id}) bez klucza partycji (BE-134).
     *
     * <p>Koszt: indeks PK każdej partycji {@code email_message} (liczba partycji × indeks PK) — zob. Javadoc
     * {@link EmailMessageRepository#findById(UUID)}. Wołający, który zna {@code message_at}, powinien
     * użyć wariantu pełnego klucza w repozytorium (partition pruning).
     *
     * @param messageId UUID wiadomości (kolumna message_id)
     * @return Optional z wiadomością lub empty
     */
    Optional<EmailMessage> findById(UUID messageId);

    /**
     * Pobiera wiadomość po pełnym kluczu {@code (message_id, message_at)} (partition pruning do jednej partycji).
     * Używane do odtworzenia wyniku wysyłki przy powtórzonym {@code Idempotency-Key} (BE-391).
     */
    Optional<EmailMessage> findById(UUID messageId, java.time.Instant messageAt);

    /**
     * Pobiera historię wiadomości dla kontaktu (paginacja).
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @param pageable  parametry paginacji
     * @return strona wiadomości posortowanych po {@code received_at DESC}
     */
    Page<EmailMessage> findByContactId(UUID contactId, UUID tenantId, Pageable pageable);

    /**
     * Pobiera pierwszą wiadomość INBOUND powiązaną z kontaktem (root kontaktu email).
     *
     * @param contactId UUID kontaktu
     * @param tenantId  UUID tenanta
     * @return Optional z wiadomością lub empty gdy brak
     */
    Optional<EmailMessage> findFirstInboundByContactId(UUID contactId, UUID tenantId);

    /**
     * Pobiera listę wiadomości w wątku emailowym (pogrupowane po In-Reply-To).
     *
     * @param originalMessageIdHeader nagłówek Message-ID wiadomości oryginalnej
     * @param tenantId                UUID tenanta
     * @param pageable                parametry paginacji
     * @return strona wiadomości wątku posortowanych chronologicznie
     */
    Page<EmailMessage> findByThreadRootMessageId(String originalMessageIdHeader, UUID tenantId, Pageable pageable);

    /**
     * Pobiera paginowaną listę wiadomości dla bieżącego tenanta (widok listy).
     *
     * @param pageable parametry paginacji
     * @return strona wiadomości posortowanych po {@code created_at DESC}
     */
    Page<EmailMessage> findAll(Pageable pageable);

    /**
     * Zeruje {@code contact_id} dla wiadomości wskazujących na usuwane kontakty (retencja EPIC-29,
     * BE-113 – kategoria CONTACT_INTERACTIONS). Nie usuwa wierszy {@code email_message}, tylko
     * odcina referencję (kolumna nullable od V028).
     *
     * @param tenantId   UUID tenanta
     * @param contactIds lista UUID usuniętych kontaktów – pusta lista jest no-opem
     * @return liczba zaktualizowanych wierszy
     * @deprecated EPIC-30 (D1 = A, BE-125): purge kontaktu usuwa wiadomości wraz z obiektami S3 —
     *             użyj {@link #purgeByContactIds}. Podpięcie w {@code RetentionPurgeServiceImpl}
     *             i usunięcie tej metody: BE-126 (przy D1 = C BE-130 przywraca odcinanie referencji).
     */
    @Deprecated
    int detachContactReferences(UUID tenantId, List<UUID> contactIds);

    /**
     * Usuwa wiadomości e-mail wskazanych kontaktów wraz z ich obiektami S3 (załączniki) — retencja
     * EPIC-30, BE-125, założenie D1 = A (usuwanie zamiast odcinania).
     *
     * <p><strong>Kolejność „S3 przed wierszem":</strong>
     * <ol>
     *   <li>odczyt wiadomości tenanta z {@code contact_id IN (...)} wraz z {@code attachments}
     *       (krótka transakcja tylko-do-odczytu),</li>
     *   <li>usunięcie obiektów S3 z {@code attachments[*].s3_key} (BEZ transakcji DB),
     *       z allow-listą prefiksu {@code email-attachments/{tenantId}/} — cudzy klucz jest
     *       pomijany ({@link PurgedMessages#s3Rejected()}), a wiersz usuwany mimo to,</li>
     *   <li>{@code DELETE} WYŁĄCZNIE wiadomości, których wszystkie obiekty usunięto (krótka
     *       transakcja).</li>
     * </ol>
     * Awaria S3 zostawia wiadomość w bazie (kolejny purge ponowi ją — usuwanie obiektu jest
     * idempotentne); jej kontakt trafia do {@link PurgedMessages#contactIdsBlocked()}.
     * Po kilku porażkach S3 z rzędu ({@code EmailMessageServiceImpl.S3_FAIL_FAST_THRESHOLD}) faza S3
     * jest przerywana (kolejne obiekty nie są próbowane), żeby niedostępny S3 nie blokował wątku
     * purge na czas {@code timeout × liczba obiektów}.
     *
     * <p><strong>Prekontrakt:</strong> {@code TenantContext} ustawiony na {@code tenantId}
     * (wołający zarządza kontekstem; metoda NIGDY go nie czyści) oraz wywołanie POZA transakcją —
     * inaczej połączenie z puli byłoby trzymane przez cały czas I/O do S3. Nie dodawaj
     * {@code @Transactional} do implementacji.
     *
     * @param tenantId   UUID tenanta (musi zgadzać się z {@code TenantContext})
     * @param contactIds kontakty, których wiadomości mają zostać usunięte — {@code null}/pusta
     *                   lista to no-op
     * @return wynik z licznikami i kontaktami zablokowanymi (nigdy {@code null})
     * @throws IllegalStateException gdy {@code TenantContext} nie jest ustawiony (przy niepustej liście)
     * @throws com.contactcenter.domain.exception.CrossTenantAccessException gdy tenantId != kontekst
     *         (przy niepustej liście; wtedy żaden obiekt S3 nie jest ruszany)
     */
    PurgedMessages purgeByContactIds(UUID tenantId, List<UUID> contactIds);

    // =========================================================================
    // BE-127: Retencja – sweep wiadomości OSIEROCONYCH (contact_id IS NULL) wg wieku (EPIC-30)
    // =========================================================================

    /**
     * Liczy wiadomości e-mail OSIEROCONE ({@code contact_id IS NULL}) starsze niż {@code cutoff} —
     * dry-run (WP-4) i dashboard/badge (BE-128). Kryterium DOKŁADNIE jak
     * {@link #purgeOrphansOlderThan}: wiek = {@code COALESCE(received_at, sent_at, created_at)}
     * (definicja z DB-059/BE-124 §7) ORAZ filtr resztkowy {@code created_at < now() − 1 dzień}
     * (świeże, jeszcze nieprzypisane wiadomości w toku routingu nigdy się nie liczą).
     *
     * @param tenantId UUID tenanta (musi zgadzać się z {@code TenantContext})
     * @param cutoff   granica czasowa retencji CONTACT_INTERACTIONS
     * @return liczba kwalifikujących się wiadomości
     * @throws IllegalStateException gdy {@code TenantContext} nie jest ustawiony
     * @throws com.contactcenter.domain.exception.CrossTenantAccessException gdy tenantId != kontekst
     */
    long countOrphansOlderThan(UUID tenantId, Instant cutoff);

    // =========================================================================
    // BE-128: Retencja – liczenie wiadomości POWIĄZANYCH z kontaktami kwalifikującymi się (EPIC-30)
    // =========================================================================

    /**
     * Liczy wiadomości e-mail POWIĄZANE z kontaktem, którego kontakt SAM kwalifikuje się do
     * usunięcia w ramach kategorii CONTACT_INTERACTIONS — dashboard/badge (BE-128), składnik
     * uzupełniający sieroty ({@link #countOrphansOlderThan}) w {@code eligibleRowCount}
     * ({@code RetentionSummaryDto}, patrz Javadoc tam po pełną semantykę i uzasadnienie kosztu).
     *
     * @param tenantId UUID tenanta (musi zgadzać się z {@code TenantContext})
     * @param cutoff   granica czasowa retencji CONTACT_INTERACTIONS — kandydują wiadomości, których
     *                 kontakt ma {@code started_at < cutoff}
     * @return liczba kwalifikujących się wiadomości (nigdy ujemna)
     * @throws IllegalStateException gdy {@code TenantContext} nie jest ustawiony
     * @throws com.contactcenter.domain.exception.CrossTenantAccessException gdy tenantId != kontekst
     */
    long countLinkedToContactsOlderThan(UUID tenantId, Instant cutoff);

    /**
     * Usuwa JEDNĄ STRONĘ wiadomości e-mail OSIEROCONYCH ({@code contact_id IS NULL}) starszych niż
     * {@code cutoff}, wraz z ich obiektami S3 — retencja EPIC-30, BE-127 (założenie D1 = A, ta sama
     * flaga bezpiecznika co BE-126: {@code retention.purge.delete-messages}).
     *
     * <p>Kryterium: {@code tenant_id = :t AND contact_id IS NULL AND <wiek> < cutoff AND created_at
     * < now() − 1 dzień} — DOKŁADNIE wyrażenie „wieku" z DB-059
     * ({@code COALESCE(received_at, sent_at, created_at)}), dopasowane do predykatu częściowego
     * indeksu {@code idx_email_message_tenant_orphan_age}. Faza S3+DELETE jest DZIELONA z
     * {@link #purgeByContactIds} ({@code EmailMessageServiceImpl#purgeRows}) — allow-lista prefiksu,
     * kolejność „S3 przed wierszem" i potwierdzenie {@code DELETE … RETURNING} są identyczne.
     *
     * <p><strong>Stronicowanie keyset (strategia H-1, jak BE-126):</strong> wywołujący
     * ({@code RetentionPurgeServiceImpl}) trzyma {@link EmailOrphanCursor} między wywołaniami i
     * kontynuuje pętlę, gdy {@link OrphanEmailPurgeBatch#candidatesFound()} == {@code batchSize} —
     * kursor przesuwa się o CAŁĄ stronę niezależnie od tego, ile wiadomości faktycznie usunięto
     * (porażka S3 nie zatrzymuje sweepu młodszych sierot).
     *
     * <p><strong>Prekontrakt:</strong> {@code TenantContext} ustawiony na {@code tenantId}
     * (wołający zarządza kontekstem; metoda NIGDY go nie czyści) oraz wywołanie POZA transakcją.
     *
     * @param tenantId  UUID tenanta (musi zgadzać się z {@code TenantContext})
     * @param cursor    kursor poprzedniej strony ({@code null} dla pierwszej strony)
     * @param cutoff    granica czasowa retencji CONTACT_INTERACTIONS
     * @param batchSize maksymalna liczba kandydatów na stronę
     * @return wynik strony: liczniki S3/DELETE, liczba kandydatów na stronie i kursor kolejnej strony
     * @throws IllegalStateException gdy {@code TenantContext} nie jest ustawiony
     * @throws com.contactcenter.domain.exception.CrossTenantAccessException gdy tenantId != kontekst
     */
    OrphanEmailPurgeBatch purgeOrphansOlderThan(UUID tenantId, EmailOrphanCursor cursor, Instant cutoff, int batchSize);

    // =========================================================================
    // BE-131: Retencja – sweep porzuconych załączników pending w S3 (EPIC-30)
    // =========================================================================

    /**
     * Zwraca zbiór kluczy S3 spod {@code email-attachments/{tenantId}/pending/...} wciąż
     * odwoływanych przez którąkolwiek wiadomość tenanta ({@code attachments[*].s3_key}) — sweep
     * porzuconych załączników pending (retencja EPIC-30, BE-131, {@code PendingAttachmentSweepJob}).
     *
     * <p>Wiadomości OUTBOUND odwołują się do kluczy {@code pending/} BEZ przenoszenia obiektu
     * (korekta BE-124/BE-131) — klucz obecny w zwróconym zbiorze NIE jest porzucony i NIE WOLNO go
     * usunąć z S3, nawet jeśli jest starszy niż TTL sweepu.
     *
     * @param tenantId UUID tenanta (musi zgadzać się z {@code TenantContext})
     * @return zbiór kluczy S3 (nigdy {@code null}), pusty gdy żadna wiadomość nie odwołuje się do {@code pending/}
     * @throws IllegalStateException gdy {@code TenantContext} nie jest ustawiony
     * @throws com.contactcenter.domain.exception.CrossTenantAccessException gdy tenantId != kontekst
     */
    Set<String> findReferencedPendingS3Keys(UUID tenantId);

    // =========================================================================
    // Per-message EML (V145): podglad calej rozmowy kontaktu
    // =========================================================================

    /**
     * Najnowsze {@code limit} wiadomosci kontaktu w kolejnosci chronologicznej (ASC po {@code message_at},
     * {@code created_at}) wraz z lacznym licznikiem wiadomosci kontaktu.
     */
    EmailThread findThreadByContactId(UUID contactId, UUID tenantId, int limit);

    /** Wiadomosc nalezaca do wskazanego kontaktu i tenanta (po samym {@code message_id}). */
    Optional<EmailMessage> findByIdAndContactId(UUID messageId, UUID contactId, UUID tenantId);

    /** Id NAJWCZESNIEJSZEJ wiadomosci kontaktu (ta sama kolejnosc co {@link #findThreadByContactId}). */
    Optional<UUID> findEarliestMessageId(UUID contactId, UUID tenantId);

    /**
     * Usuwa z S3 pliki EML wskazane przez {@code email_message.eml_s3_key} wiadomosci kontaktu i zeruje te
     * kolumny (retencja nagran/EML: {@code RecordingRetentionJob}). Idempotentne; klucze spoza allow-listy
     * tenanta nie sa kasowane w S3 (tylko zerowane w bazie).
     *
     * @return liczba usunietych obiektow S3
     * @throws EmailAttachmentException gdy usuniecie ktoregokolwiek obiektu sie nie powiodlo (klucze usuniete
     *                                  wczesniej sa juz wyzerowane; pozostale zostaja do ponowienia)
     */
    int deleteEmlObjectsByContact(UUID tenantId, UUID contactId);

    /**
     * BE-196: one keyset page (ascending {@code contact_id}, strictly after {@code afterContactId}; {@code null} =
     * first page) of ended EMAIL contacts without {@code recording_url} that still own EML objects of their messages
     * (retention horizon {@code contact.ended_at < cutoff}, message partitions pruned by {@code message_at < cutoff}).
     * Candidates for {@link #deleteEmlObjectsByContact} in {@code RecordingRetentionJob}.
     *
     * @throws com.contactcenter.domain.exception.CrossTenantAccessException gdy tenantId != kontekst
     */
    List<UUID> findContactIdsWithExpiredEml(UUID tenantId, Instant cutoff, UUID afterContactId, int limit);

    /**
     * BE-196: tenants with at least one live EML key. CROSS-TENANT, scheduled job only (RLS-bypassing role, no
     * active TenantContext) - same model as {@code ContactService#findTenantsWithRecordings}.
     */
    List<UUID> findTenantIdsWithEml();
}
