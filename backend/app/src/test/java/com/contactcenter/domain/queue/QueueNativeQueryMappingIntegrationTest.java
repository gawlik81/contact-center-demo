package com.contactcenter.domain.queue;

import com.contactcenter.api.PagedResponse;
import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** BE-276: {@code QueueRepository} native queries with {@code Queue.class} on real Hibernate + Postgres (non-empty). */
@DisplayName("BE-276: QueueRepository - natywne zapytania z resultClass Queue (prawdziwy Hibernate + Postgres)")
class QueueNativeQueryMappingIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static QueueRepository repository;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be276_queue_role", new Class<?>[]{QueueRepository.class}, "queue");
        seed = fx.seed();
        repository = fx.bean(QueueRepository.class);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private UUID seedQueue(UUID tenantId, String name, String email) {
        UUID id = UUID.randomUUID();
        seed.update("""
                INSERT INTO queue (queue_id, tenant_id, name, routing_strategy, required_skills, email_address,
                                   sticky_agent_timeout_seconds, max_concurrent_contacts_per_agent, is_active)
                VALUES (?, ?, ?, 'SKILL_BASED', '["sales","vip"]'::jsonb, ?, 45, 5, TRUE)
                """, id, tenantId, name, email);
        return id;
    }

    @Test
    @DisplayName("findAllByTenantId (bez i z filtrem nazwy): niepusty wynik z zmapowanymi polami")
    void listIsHydrated() {
        UUID tenantId = fx.newTenant("BE-276 queue");
        UUID id = seedQueue(tenantId, "Alpha support", "alpha-" + tenantId + "@example.com");

        PagedResponse<Queue> all = repository.findAllByTenantId(tenantId, null, 0, 10);
        PagedResponse<Queue> filtered = repository.findAllByTenantId(tenantId, "alpha", 0, 10);

        for (PagedResponse<Queue> page : List.of(all, filtered)) {
            assertThat(page.content()).hasSize(1);
            Queue q = page.content().get(0);
            assertThat(q.getQueueId()).isEqualTo(id);
            assertThat(q.getTenantId()).isEqualTo(tenantId);
            assertThat(q.getName()).isEqualTo("Alpha support");
            assertThat(q.getRoutingStrategy()).isEqualTo("SKILL_BASED");
            assertThat(q.getRequiredSkills()).containsExactly("sales", "vip");
            assertThat(q.getStickyAgentTimeoutSeconds()).isEqualTo(45);
            assertThat(q.getMaxConcurrentContactsPerAgent()).isEqualTo(5);
            assertThat(q.isActive()).isTrue();
            assertThat(q.getCreatedAt()).isNotNull();
        }
    }

    @Test
    @DisplayName("findByEmailAddressAndTenantId: niepusty wynik z zmapowanymi polami")
    void findByEmailIsHydrated() {
        UUID tenantId = fx.newTenant("BE-276 queue mail");
        UUID id = seedQueue(tenantId, "Mail queue", "Support-" + tenantId + "@Example.com");

        Queue q = repository.findByEmailAddressAndTenantId(
                "support-" + tenantId + "@example.com", tenantId).orElseThrow();

        assertThat(q.getQueueId()).isEqualTo(id);
        assertThat(q.getRequiredSkills()).containsExactly("sales", "vip");
        assertThat(q.getRoutingStrategy()).isEqualTo("SKILL_BASED");
    }

    @Test
    @DisplayName("izolacja tenantow: kolejki innego tenanta nie wyciekaja do listy ani lookupu po e-mailu")
    void otherTenantsQueuesDoNotLeak() {
        UUID tenantA = fx.newTenant("BE-276 queue iso A");
        UUID tenantB = fx.newTenant("BE-276 queue iso B");
        String sharedEmail = "shared-" + tenantA + "@example.com";
        UUID queueA = seedQueue(tenantA, "Queue A", sharedEmail);
        seedQueue(tenantB, "Queue B", "other-" + tenantB + "@example.com");

        assertThat(repository.findAllByTenantId(tenantA, null, 0, 10).content())
                .extracting(Queue::getQueueId).containsExactly(queueA);
        assertThat(repository.findAllByTenantId(tenantB, "queue a", 0, 10).content())
                .as("tenant B must not see 'Queue A'").isEmpty();
        assertThat(repository.findByEmailAddressAndTenantId(sharedEmail, tenantB))
                .as("tenant A's mail queue is invisible to tenant B").isEmpty();
    }
}
