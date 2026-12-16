package com.contactcenter.domain.contact;

import com.contactcenter.domain.repository.TenantAwareRepository;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.infrastructure.persistence.NativeRowValues;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/** Native access to {@code contact_handover_data} (BE-345). Package-private: use {@link ContactHandoverDataService}. */
@Repository
class ContactHandoverDataRepository extends TenantAwareRepository {

    private static final ObjectMapper JSON = JsonMappers.legacy();
    private static final TypeReference<Map<String, String>> VARIABLES = new TypeReference<>() {};

    /** How many queue or agent transfers back the data of a contact is looked for. */
    private static final int MAX_TRANSFER_DEPTH = 5;

    /**
     * Writes nothing for a contact that does not exist in the tenant or is anonymized (BE-314 marker {@code anonymized_at}, which covers contacts matched by identifier as well; the row
     * lock serialises with anonymize_customer, which deletes the handover row after updating the contact). A repeated
     * capture keeps every earlier value the new data has nothing for.
     */
    private static final String UPSERT_SQL = """
            INSERT INTO contact_handover_data AS h
                   (tenant_id, contact_id, ivr_variables, bot_variables, bot_reason, bot_summary)
            SELECT c.tenant_id, c.contact_id, CAST(:ivrVariables AS jsonb), CAST(:botVariables AS jsonb),
                   NULLIF(:reason, ''), NULLIF(:summary, '')
            FROM contact c
            WHERE c.contact_id = CAST(:contactId AS uuid) AND c.tenant_id = CAST(:tenantId AS uuid)
              AND c.anonymized_at IS NULL
            LIMIT 1
            FOR SHARE OF c
            ON CONFLICT (tenant_id, contact_id) DO UPDATE SET
                ivr_variables = h.ivr_variables || EXCLUDED.ivr_variables,
                bot_variables = h.bot_variables || EXCLUDED.bot_variables,
                bot_reason    = COALESCE(EXCLUDED.bot_reason, h.bot_reason),
                bot_summary   = COALESCE(EXCLUDED.bot_summary, h.bot_summary),
                updated_at    = NOW()
            """;

    /** The row of the contact and of the contacts it was transferred from, the oldest first. */
    private static final String FIND_SQL = """
            WITH RECURSIVE chain (contact_id, previous_id, depth) AS (
                SELECT contact_id, transferred_from_contact_id, 0
                FROM contact
                WHERE contact_id = CAST(:contactId AS uuid) AND tenant_id = CAST(:tenantId AS uuid)
              UNION ALL
                SELECT c.contact_id, c.transferred_from_contact_id, chain.depth + 1
                FROM contact c
                JOIN chain ON c.contact_id = chain.previous_id
                WHERE c.tenant_id = CAST(:tenantId AS uuid) AND chain.depth < :maxDepth
            )
            SELECT h.bot_reason, h.bot_summary, CAST(h.ivr_variables AS text), CAST(h.bot_variables AS text),
                   h.captured_at, h.updated_at
            FROM chain
            JOIN contact_handover_data h
              ON h.contact_id = chain.contact_id AND h.tenant_id = CAST(:tenantId AS uuid)
            ORDER BY chain.depth DESC
            """;

    /** A transaction of its own: a failure must not poison the one of the caller, which is moving a live call. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    int upsert(UUID tenantId, UUID contactId, ContactHandoverData data) {
        assertSameTenant(tenantId, contactId);
        setTenantContextInDb(tenantId);
        return em.createNativeQuery(UPSERT_SQL)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("contactId", contactId.toString())
                .setParameter("ivrVariables", JSON.writeValueAsString(data.ivrVariables()))
                .setParameter("botVariables", JSON.writeValueAsString(data.botVariables()))
                .setParameter("reason", data.reason() == null ? "" : data.reason())
                .setParameter("summary", data.summary() == null ? "" : data.summary())
                .executeUpdate();
    }

    @Transactional(readOnly = true)
    Optional<ContactHandoverDataService.Eligible> eligibleOlderThan(UUID tenantId, Instant cutoff) {
        assertSameTenant(tenantId);
        setTenantContextInDb(tenantId);
        Object[] row = (Object[]) em.createNativeQuery(
                        "SELECT count(*), min(captured_at), max(captured_at) FROM contact_handover_data "
                        + "WHERE tenant_id = CAST(:tenantId AS uuid) AND captured_at < :cutoff")
                .setParameter("tenantId", tenantId.toString())
                .setParameter("cutoff", Timestamp.from(cutoff))
                .getSingleResult();
        long count = ((Number) row[0]).longValue();
        return count == 0 ? Optional.empty() : Optional.of(new ContactHandoverDataService.Eligible(
                count, NativeRowValues.toInstant(row[1]), NativeRowValues.toInstant(row[2])));
    }

    /** One batch in its own transaction, the oldest first. */
    @Transactional
    int deleteBatchOlderThan(UUID tenantId, Instant cutoff, int batchSize) {
        assertSameTenant(tenantId);
        setTenantContextInDb(tenantId);
        return em.createNativeQuery("""
                        DELETE FROM contact_handover_data
                        WHERE tenant_id = CAST(:tenantId AS uuid) AND contact_id IN (
                            SELECT contact_id FROM contact_handover_data
                            WHERE tenant_id = CAST(:tenantId AS uuid) AND captured_at < :cutoff
                            ORDER BY captured_at
                            LIMIT :batchSize)
                        """)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("cutoff", Timestamp.from(cutoff))
                .setParameter("batchSize", batchSize)
                .executeUpdate();
    }

    @Transactional(readOnly = true)
    List<ContactHandoverData> findWithTransferredFrom(UUID tenantId, UUID contactId) {
        assertSameTenant(tenantId, contactId);
        setTenantContextInDb(tenantId);
        List<?> rows = em.createNativeQuery(FIND_SQL)
                .setParameter("tenantId", tenantId.toString())
                .setParameter("contactId", contactId.toString())
                .setParameter("maxDepth", MAX_TRANSFER_DEPTH)
                .getResultList();
        return rows.stream().map(row -> toData((Object[]) row)).toList();
    }

    private static ContactHandoverData toData(Object[] row) {
        return new ContactHandoverData((String) row[0], (String) row[1], variables(row[2]), variables(row[3]),
                NativeRowValues.toInstant(row[4]), NativeRowValues.toInstant(row[5]));
    }

    private static Map<String, String> variables(Object json) {
        return new TreeMap<>(JSON.readValue((String) json, VARIABLES));
    }
}
