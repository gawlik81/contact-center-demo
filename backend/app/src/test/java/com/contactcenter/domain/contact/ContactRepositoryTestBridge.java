package com.contactcenter.domain.contact;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.support.JpaTestContext;
import tools.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Test-only public facade over the package-private {@link ContactRepository}, so integration tests of other packages
 * (e.g. routing) can run the REAL repository queries against Testcontainers Postgres.
 */
public final class ContactRepositoryTestBridge {

    private final AnnotationConfigApplicationContext ctx;
    private final ContactRepository repository;

    public ContactRepositoryTestBridge(HikariDataSource pool, JdbcTemplate jdbc) {
        this.ctx = JpaTestContext.create(pool, new Class<?>[]{Contact.class}, new Class<?>[]{ContactRepository.class},
                c -> {
                    c.getBeanFactory().registerSingleton("jdbcTemplate", jdbc);
                    c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy());
                });
        this.repository = ctx.getBean(ContactRepository.class);
    }

    public void close() {
        JpaTestContext.close(ctx);
    }

    public void insert(Contact contact) {
        repository.insert(contact);
    }

    public List<Contact> findQueuedContacts(UUID tenantId) {
        return repository.findQueuedContacts(tenantId);
    }

    public List<QueuedContactView> findQueuedContactsForAgentView(UUID tenantId) {
        return repository.findQueuedContactsForAgentView(tenantId);
    }

    public int markErrorIfQueuedWithoutQueue(Contact c, Instant endedAt) {
        return repository.markErrorIfQueuedWithoutQueue(c.getContactId(), c.getTenantId(), c.getStartedAt(), endedAt);
    }

    public List<Contact> findStaleQueuedContacts(UUID tenantId, Instant olderThan) {
        return repository.findStaleQueuedContacts(tenantId, olderThan);
    }

    public int abandonIfStillQueued(Contact c, Instant endedAt) {
        return repository.abandonIfStillQueued(c.getContactId(), c.getTenantId(), c.getStartedAt(),
                c.getQueuedAt(), endedAt);
    }

    public int updateQueueId(UUID contactId, UUID tenantId, UUID queueId) {
        return repository.updateQueueId(contactId, tenantId, queueId);
    }
}
