package com.contactcenter.domain.contact;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import com.contactcenter.support.JpaTestContext;
import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Scalanie metadanych etapu VOICEBOT - prawdziwa baza (BE-306)")
class ContactEventVoicebotMetadataMergeIntegrationTest {

    private static HikariDataSource pool;
    private static JdbcTemplate jdbc;
    private static AnnotationConfigApplicationContext ctx;
    private static ContactEventService events;

    @BeforeAll
    static void start() {
        pool = PostgresTestDatabase.superuserPool(2);
        jdbc = new JdbcTemplate(pool);
        ctx = JpaTestContext.create(pool,
                new Class<?>[]{ContactEvent.class},
                new Class<?>[]{ContactEventRepository.class, ContactEventServiceImpl.class},
                c -> c.getBeanFactory().registerSingleton("objectMapper", JsonMappers.legacy()));
        events = ctx.getBean(ContactEventService.class);
    }

    @AfterAll
    static void stop() {
        JpaTestContext.close(ctx);
        pool.close();
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
        PostgresTestDatabase.purgeContactsOfTenantsNamed(jdbc, "Tenant BE-306 %");
    }

    @Test
    @DisplayName("scala klucze w najnowszym etapie VOICEBOT, zachowujac pozostale i inne etapy")
    void mergesIntoLatestStage() {
        UUID tenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-306 " + UUID.randomUUID());
        UUID contact = UUID.randomUUID();
        TenantContext.setTenantId(tenant);
        events.openVoicebot(contact, tenant, null, "stary", Map.of("conversation_id", "conv_old"));
        events.closeVoicebot(contact, tenant, "COMPLETED");
        events.openVoicebot(contact, tenant, null, "nowy", Map.of("conversation_id", "conv_new"));
        events.openIvr(contact, tenant, null, "drzewo");

        assertThat(events.mergeVoicebotMetadata(contact, tenant, Map.of(
                "handoff_reason", "zażółć \"gęś\"", "collected_data", Map.of("kwota", "1249,50 zł")))).isTrue();
        assertThat(events.mergeVoicebotMetadata(contact, tenant, Map.of("outcome", "ESCALATED"))).isTrue();

        List<ContactEvent> history = events.getHistory(contact, tenant);
        assertThat(history).hasSize(3);
        assertThat(history.get(0).getMetadata()).doesNotContainKeys("handoff_reason", "outcome");
        assertThat(history.get(1).getMetadata())
                .containsEntry("conversation_id", "conv_new")
                .containsEntry("handoff_reason", "zażółć \"gęś\"")
                .containsEntry("collected_data", Map.of("kwota", "1249,50 zł"))
                .containsEntry("outcome", "ESCALATED");
        assertThat(history.get(2).getMetadata()).doesNotContainKey("outcome");
    }

    @Test
    @DisplayName("brak etapu VOICEBOT lub obcy tenant: false i nic nie zmienione")
    void noStageOrForeignTenant() {
        UUID tenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-306 " + UUID.randomUUID());
        UUID other = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-306 " + UUID.randomUUID());
        UUID contact = UUID.randomUUID();
        TenantContext.setTenantId(tenant);

        assertThat(events.mergeVoicebotMetadata(contact, tenant, Map.of("outcome", "ESCALATED"))).isFalse();

        events.openVoicebot(contact, tenant, null, null);
        TenantContext.setTenantId(other);
        assertThat(events.mergeVoicebotMetadata(contact, tenant, Map.of("outcome", "ESCALATED"))).isFalse();
        assertThat(events.mergeVoicebotMetadata(contact, other, Map.of("outcome", "ESCALATED"))).isFalse();

        TenantContext.setTenantId(tenant);
        assertThat(events.getHistory(contact, tenant).getFirst().getMetadata()).doesNotContainKey("outcome");
    }

    @Test
    @DisplayName("BE-339: numer sesji adresuje swoj etap; numer 0 tylko etap bez numeru; brak etapu nie spada na inny")
    void addressesTheStageOfOneBotSession() {
        UUID tenant = PostgresTestDatabase.insertTenant(jdbc, "Tenant BE-306 " + UUID.randomUUID());
        UUID contact = UUID.randomUUID();
        TenantContext.setTenantId(tenant);
        events.openVoicebot(contact, tenant, null, "bez numeru", Map.of("conversation_id", "conv_legacy"));
        events.closeVoicebot(contact, tenant, "COMPLETED");
        events.openVoicebot(contact, tenant, null, "s1", Map.of("conversation_id", "conv_1", "bot_session", 1));
        events.closeVoicebot(contact, tenant, "COMPLETED");
        events.openVoicebot(contact, tenant, null, "s2", Map.of("conversation_id", "conv_2", "bot_session", 2));

        // a late request of session 1 writes into session 1 only, although session 2 is the newest stage
        assertThat(events.mergeVoicebotMetadataOrThrow(contact, tenant, 1, Map.of("cost", 296))).isTrue();
        // a late request of a session started before the numbering never lands in a numbered stage
        assertThat(events.mergeVoicebotMetadataOrThrow(contact, tenant, 0, Map.of("cost", 7))).isTrue();
        assertThat(events.updateVoicebotMetadata(contact, tenant, 2, metadata -> {
            metadata.put("outcome", "ESCALATED");
            return metadata;
        })).isTrue();
        // no such session: nothing is written elsewhere
        assertThat(events.mergeVoicebotMetadataOrThrow(contact, tenant, 3, Map.of("cost", 1))).isFalse();
        assertThat(events.updateVoicebotMetadata(contact, tenant, 3, metadata -> metadata)).isFalse();

        List<ContactEvent> history = events.getHistory(contact, tenant);
        assertThat(history).hasSize(3);
        assertThat(history.get(0).getMetadata()).containsEntry("cost", 7).doesNotContainKey("outcome");
        assertThat(history.get(1).getMetadata()).containsEntry("cost", 296).doesNotContainKey("outcome");
        assertThat(history.get(2).getMetadata()).containsEntry("outcome", "ESCALATED").doesNotContainKey("cost");
    }
}
