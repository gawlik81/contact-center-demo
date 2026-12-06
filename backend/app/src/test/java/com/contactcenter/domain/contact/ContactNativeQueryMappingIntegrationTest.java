package com.contactcenter.domain.contact;

import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-276: the {@code ContactRepository} reads on {@code Contact.class} that no other integration test exercises
 * (findByCustomerId, findByCampaignContactRecordId, findByCallbackId, findByTransferredFromContactId,
 * findByChannelMetadataValue). {@code findQueuedContacts}, {@code findStaleQueuedContacts} and
 * {@code findActiveSocialContact} are already run against real Postgres by
 * {@code ContactChannelsSqlParityIntegrationTest}, {@code ContactAsyncLimitIntegrationTest} and
 * {@code SocialContactQueueIntegrationTest}; {@code Contact} is a partitioned table with a composite {@code @IdClass}.
 */
@DisplayName("BE-276: ContactRepository - natywne zapytania z resultClass Contact (prawdziwy Hibernate + Postgres)")
class ContactNativeQueryMappingIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static ContactRepository repository;

    private static UUID tenantId;
    private static UUID customerId;
    private static UUID recordId;
    private static UUID callbackId;
    private static UUID transferredFrom;
    private static UUID contactId;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be276_contact_role", new Class<?>[]{ContactRepository.class},
                "contact", "customer");
        seed = fx.seed();
        repository = fx.bean(ContactRepository.class);

        tenantId = fx.newTenant("BE-276 contact");
        customerId = UUID.randomUUID();
        seed.update("INSERT INTO customer (customer_id, tenant_id, first_name) VALUES (?, ?, 'Contact owner')",
                customerId, tenantId);
        recordId = UUID.randomUUID();
        callbackId = UUID.randomUUID();
        transferredFrom = UUID.randomUUID();
        contactId = insertContact(tenantId, customerId, recordId, callbackId, transferredFrom, "msg-" + tenantId);
        // another tenant reusing the very same link ids: must stay invisible
        UUID otherTenant = fx.newTenant("BE-276 contact other");
        insertContact(otherTenant, null, recordId, callbackId, transferredFrom, "msg-" + tenantId);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private static UUID insertContact(UUID tenant, UUID customer, UUID record, UUID callback, UUID from, String msgId) {
        UUID id = UUID.randomUUID();
        seed.update("""
                INSERT INTO contact (contact_id, tenant_id, customer_id, channel, direction, status, remote_address,
                                     queued_at, started_at, created_at, disposition_code, notes, duration_seconds,
                                     campaign_contact_record_id, callback_id, transferred_from_contact_id,
                                     channel_metadata)
                VALUES (?, ?, ?, 'PHONE', 'OUTBOUND', 'COMPLETED', '+48221234000',
                        NOW() - INTERVAL '10 minutes', NOW() - INTERVAL '9 minutes', NOW() - INTERVAL '10 minutes',
                        'SALE', 'some notes', 120, ?, ?, ?, CAST(? AS jsonb))
                """, id, tenant, customer, record, callback, from, "{\"messageId\":\"" + msgId + "\"}");
        return id;
    }

    private static void assertMapped(List<Contact> rows) {
        assertThat(rows).hasSize(1);
        Contact c = rows.get(0);
        assertThat(c.getContactId()).isEqualTo(contactId);
        assertThat(c.getTenantId()).isEqualTo(tenantId);
        assertThat(c.getCustomerId()).isEqualTo(customerId);
        assertThat(c.getChannel()).isEqualTo("PHONE");
        assertThat(c.getDirection()).isEqualTo("OUTBOUND");
        assertThat(c.getStatus()).isEqualTo("COMPLETED");
        assertThat(c.getRemoteAddress()).isEqualTo("+48221234000");
        assertThat(c.getDispositionCode()).isEqualTo("SALE");
        assertThat(c.getNotes()).isEqualTo("some notes");
        assertThat(c.getDurationSeconds()).isEqualTo(120);
        assertThat(c.getCampaignContactRecordId()).isEqualTo(recordId);
        assertThat(c.getCallbackId()).isEqualTo(callbackId);
        assertThat(c.getTransferredFromContactId()).isEqualTo(transferredFrom);
        assertThat(c.getChannelMetadata()).containsEntry("messageId", "msg-" + tenantId);
        assertThat(c.getQueuedAt()).isNotNull();
        assertThat(c.getStartedAt()).isNotNull();
        assertThat(c.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("findByCustomerId")
    void findByCustomerId() {
        assertMapped(repository.findByCustomerId(customerId, tenantId, 0, 10));
    }

    @Test
    @DisplayName("findByCampaignContactRecordId")
    void findByCampaignContactRecordId() {
        assertMapped(repository.findByCampaignContactRecordId(recordId, tenantId));
    }

    @Test
    @DisplayName("findByCallbackId")
    void findByCallbackId() {
        assertMapped(repository.findByCallbackId(callbackId, tenantId));
    }

    @Test
    @DisplayName("findByTransferredFromContactId")
    void findByTransferredFromContactId() {
        assertMapped(repository.findByTransferredFromContactId(transferredFrom, tenantId));
    }

    @Test
    @DisplayName("findByChannelMetadataValue (JSONB ->> key)")
    void findByChannelMetadataValue() {
        assertMapped(repository.findByChannelMetadataValue("messageId", "msg-" + tenantId, tenantId));
    }

    @Test
    @DisplayName("izolacja tenantow: kontakt innego tenanta o tych samych kluczach powiazan nie wycieka")
    void otherTenantsContactsDoNotLeak() {
        UUID probe = fx.newTenant("BE-276 contact probe");

        assertThat(repository.findByCampaignContactRecordId(recordId, probe)).isEmpty();
        assertThat(repository.findByCallbackId(callbackId, probe)).isEmpty();
        assertThat(repository.findByTransferredFromContactId(transferredFrom, probe)).isEmpty();
        assertThat(repository.findByChannelMetadataValue("messageId", "msg-" + tenantId, probe)).isEmpty();
    }
}
