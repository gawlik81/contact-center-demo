package com.contactcenter.domain.phonenumber;

import com.contactcenter.support.RealHibernateFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-276: {@code PhoneNumberRepository} / {@code PhoneRoutingRuleRepository} native queries with an entity
 * {@code resultClass} on real Hibernate + Postgres. {@code PhoneRoutingRule} maps {@code integer[]} and
 * {@code TIME} columns - the most upgrade-sensitive mapping among these entities.
 */
@DisplayName("BE-276: PhoneNumber/PhoneRoutingRule - natywne zapytania z resultClass (prawdziwy Hibernate + Postgres)")
class PhoneNumberNativeQueryMappingIntegrationTest {

    private static RealHibernateFixture fx;
    private static JdbcTemplate seed;
    private static PhoneNumberRepository numbers;
    private static PhoneRoutingRuleRepository rules;

    @BeforeAll
    static void start() {
        fx = RealHibernateFixture.start("be276_phone_role",
                new Class<?>[]{PhoneNumberRepository.class, PhoneRoutingRuleRepository.class},
                "phone_routing_rule", "phone_number", "queue");
        seed = fx.seed();
        numbers = fx.bean(PhoneNumberRepository.class);
        rules = fx.bean(PhoneRoutingRuleRepository.class);
    }

    @AfterAll
    static void stop() {
        fx.close();
    }

    private UUID insertNumber(UUID tenantId, String number, String displayName, boolean deleted) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO phone_number (phone_number_id, tenant_id, number, display_name, is_active, is_deleted) "
                + "VALUES (?, ?, ?, ?, TRUE, ?)", id, tenantId, number, displayName, deleted);
        return id;
    }

    private UUID insertQueue(UUID tenantId) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO queue (queue_id, tenant_id, name, routing_strategy) VALUES (?, ?, 'Q', 'ROUND_ROBIN')",
                id, tenantId);
        return id;
    }

    private UUID insertRule(UUID tenantId, UUID phoneNumberId, UUID queueId, String start, String end) {
        UUID id = UUID.randomUUID();
        seed.update("INSERT INTO phone_routing_rule (rule_id, tenant_id, phone_number_id, queue_id, days_of_week, "
                        + "time_start, time_end, is_active) VALUES (?, ?, ?, ?, ARRAY[1,2,5]::integer[], "
                        + "CAST(? AS time), CAST(? AS time), TRUE)",
                id, tenantId, phoneNumberId, queueId, start, end);
        return id;
    }

    @Test
    @DisplayName("PhoneNumberRepository.findAllByTenantId / findByNumberAndTenantId: niepusty wynik z zmapowanymi polami")
    void phoneNumbersAreHydrated() {
        UUID tenantId = fx.newTenant("BE-276 phone");
        UUID id = insertNumber(tenantId, "+48221234567", "Main line", false);
        insertNumber(tenantId, "+48221234568", "Deleted line", true);

        List<PhoneNumber> all = numbers.findAllByTenantId(tenantId);
        PhoneNumber byNumber = numbers.findByNumberAndTenantId("+48221234567", tenantId).orElseThrow();

        assertThat(all).extracting(PhoneNumber::getPhoneNumberId).containsExactly(id);
        for (PhoneNumber n : List.of(all.get(0), byNumber)) {
            assertThat(n.getPhoneNumberId()).isEqualTo(id);
            assertThat(n.getTenantId()).isEqualTo(tenantId);
            assertThat(n.getNumber()).isEqualTo("+48221234567");
            assertThat(n.getDisplayName()).isEqualTo("Main line");
            assertThat(n.isActive()).isTrue();
            assertThat(n.isDeleted()).isFalse();
            assertThat(n.getCreatedAt()).isNotNull();
        }
        assertThat(numbers.findByNumberAndTenantId("+48221234568", tenantId)).as("soft-deleted").isEmpty();
    }

    @Test
    @DisplayName("PhoneRoutingRuleRepository.findByPhoneNumberIdAndTenantId: integer[] i TIME zmapowane, sortowanie po time_start")
    void routingRulesAreHydrated() {
        UUID tenantId = fx.newTenant("BE-276 rules");
        UUID numberId = insertNumber(tenantId, "+48225550000", "Rules line", false);
        UUID queueId = insertQueue(tenantId);
        UUID late = insertRule(tenantId, numberId, queueId, "14:00", "18:30");
        UUID early = insertRule(tenantId, numberId, queueId, "08:15", "12:00");

        List<PhoneRoutingRule> found = rules.findByPhoneNumberIdAndTenantId(numberId, tenantId);

        assertThat(found).extracting(PhoneRoutingRule::getRuleId).containsExactly(early, late);
        PhoneRoutingRule first = found.get(0);
        assertThat(first.getTenantId()).isEqualTo(tenantId);
        assertThat(first.getPhoneNumberId()).isEqualTo(numberId);
        assertThat(first.getQueueId()).isEqualTo(queueId);
        assertThat(first.getIvrTreeId()).isNull();
        assertThat(first.getDaysOfWeek()).containsExactly(1, 2, 5);
        assertThat(first.getTimeStart()).isEqualTo(LocalTime.of(8, 15));
        assertThat(first.getTimeEnd()).isEqualTo(LocalTime.of(12, 0));
        assertThat(first.isActive()).isTrue();
        assertThat(first.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("izolacja tenantow: numery i reguly innego tenanta nie wyciekaja")
    void otherTenantsDataDoesNotLeak() {
        UUID tenantA = fx.newTenant("BE-276 phone iso A");
        UUID tenantB = fx.newTenant("BE-276 phone iso B");
        UUID numberA = insertNumber(tenantA, "+48227770001", "A", false);
        insertNumber(tenantB, "+48227770002", "B", false);
        insertRule(tenantA, numberA, insertQueue(tenantA), "08:00", "09:00");

        assertThat(numbers.findAllByTenantId(tenantA)).extracting(PhoneNumber::getNumber).containsExactly("+48227770001");
        assertThat(numbers.findByNumberAndTenantId("+48227770001", tenantB)).isEmpty();
        assertThat(rules.findByPhoneNumberIdAndTenantId(numberA, tenantB)).isEmpty();
    }
}
