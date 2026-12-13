package com.contactcenter.domain.contact;

import com.contactcenter.domain.exception.ResourceNotFoundException;
import com.contactcenter.security.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/** IVR and voicebot data of a handed over contact (BE-345). No value ever reaches a log or an exception message. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContactHandoverDataService {

    private final ContactHandoverDataRepository repository;
    private final ContactService contactService;

    /**
     * Stores the data of a contact that is being handed to a queue; the newest non-empty value of each item wins.
     * Never throws: it must not break the call. Sets and restores TenantContext itself.
     */
    public void capture(UUID tenantId, UUID contactId, ContactHandoverData data) {
        if (data.isEmpty()) {
            return;
        }
        TenantContext.Snapshot previous = TenantContext.snapshot();
        try {
            TenantContext.clear();
            TenantContext.setTenantId(tenantId);
            if (repository.upsert(tenantId, contactId, data) == 0) {
                log.info("[Handover] Data not stored, no such contact or customer anonymized: contactId={}", contactId);
            }
        } catch (Exception e) {
            // Class name only: database messages can quote the values
            log.warn("[Handover] Data not stored: contactId={}, error={}", contactId, e.getClass().getSimpleName());
        } finally {
            TenantContext.clear();
            TenantContext.restore(previous);
        }
    }

    /** What a TRANSCRIPTS purge with a given cutoff would remove. */
    public record Eligible(long rowCount, Instant oldestCapturedAt, Instant newestCapturedAt) {
    }

    /**
     * Data of the tenant captured before the cutoff (retention category TRANSCRIPTS). Requires the TenantContext of
     * the tenant.
     *
     * @return empty when there is none
     */
    public Optional<Eligible> eligibleOlderThan(UUID tenantId, Instant cutoff) {
        return repository.eligibleOlderThan(tenantId, cutoff);
    }

    /** Deletes one batch of the data captured before the cutoff; requires the TenantContext of the tenant. */
    public int purgeOlderThan(UUID tenantId, Instant cutoff, int batchSize) {
        return repository.deleteBatchOlderThan(tenantId, cutoff, batchSize);
    }

    /**
     * The data of the contact, including what was captured before it was transferred.
     *
     * @param userId     the requesting user
     * @param privileged SUPERVISOR or ADMIN of the tenant; anybody else must be the agent of the contact
     * @return empty when nothing was captured
     * @throws ResourceNotFoundException no such contact in the tenant
     * @throws AccessDeniedException     the contact is not assigned to the requesting agent
     */
    public Optional<ContactHandoverData> find(UUID contactId, UUID tenantId, UUID userId, boolean privileged) {
        Contact contact = contactService.findContactEntity(contactId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Contact not found: " + contactId));
        // Unlike GET /api/contacts/{id} (BE-315), a contact without an agent is closed to agents too
        if (!privileged && (userId == null || !userId.equals(contact.getAgentId()))) {
            throw new AccessDeniedException("The contact is not assigned to the requesting agent");
        }
        List<ContactHandoverData> rows = repository.findWithTransferredFrom(tenantId, contactId);
        return rows.stream().reduce(ContactHandoverDataService::merge);
    }

    private static ContactHandoverData merge(ContactHandoverData older, ContactHandoverData newer) {
        return new ContactHandoverData(
                newer.reason() != null ? newer.reason() : older.reason(),
                newer.summary() != null ? newer.summary() : older.summary(),
                union(older.ivrVariables(), newer.ivrVariables()),
                union(older.botVariables(), newer.botVariables()),
                older.capturedAt(), newer.updatedAt());
    }

    private static Map<String, String> union(Map<String, String> older, Map<String, String> newer) {
        Map<String, String> result = new TreeMap<>(older);
        result.putAll(newer);
        return result;
    }
}
