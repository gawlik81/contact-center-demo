package com.contactcenter.infrastructure.config;

import com.contactcenter.domain.telephony.CallEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The PRODUCTION Jackson mapper = Boot auto-configuration + {@code spring.jackson.*} from the real
 * {@code application.yml} + {@link JacksonConfig}. No database / broker is needed, so this runs as a plain unit test.
 */
@DisplayName("JacksonConfig (production JsonMapper)")
class JacksonConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
            .withUserConfiguration(JacksonConfig.class);

    @Test
    @DisplayName("reads CallEvent (Lombok package-private all-args constructor) through the customised mapper")
    void readsCallEventWithPackagePrivateCreator() {
        runner.run(ctx -> {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);
            UUID contact = UUID.fromString("22222222-2222-4222-8222-222222222222");
            String json = "{\"eventType\":\"CALL_INCOMING\",\"callId\":\"CA-fake-0001\",\"contactId\":\""
                    + contact + "\",\"from\":\"+48500000000\",\"timestamp\":\"2026-11-04T10:15:30.123456Z\","
                    + "\"unknownFutureField\":1}";

            CallEvent event = mapper.readValue(json, CallEvent.class);

            assertThat(event.getEventType()).isEqualTo(CallEvent.EventType.CALL_INCOMING);
            assertThat(event.getCallId()).isEqualTo("CA-fake-0001");
            assertThat(event.getContactId()).isEqualTo(contact);
            assertThat(event.getTimestamp()).isEqualTo(Instant.parse("2026-11-04T10:15:30.123456Z"));
        });
    }

    @Test
    @DisplayName("Instant is written as an ISO-8601 string, not as a numeric timestamp")
    void writesInstantAsIsoString() {
        runner.run(ctx -> {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);

            JsonNode node = mapper.readTree(mapper.writeValueAsString(
                    CallEvent.builder().callId("CA-1").timestamp(Instant.parse("2026-11-04T10:15:30.123456Z")).build()));

            assertThat(node.get("timestamp").isString()).isTrue();
            assertThat(node.get("timestamp").asString()).isEqualTo("2026-11-04T10:15:30.123456Z");
        });
    }

    @Test
    @DisplayName("null properties are omitted (spring.jackson.default-property-inclusion=non_null)")
    void omitsNullProperties() {
        runner.run(ctx -> {
            JsonMapper mapper = ctx.getBean(JsonMapper.class);

            JsonNode node = mapper.readTree(mapper.writeValueAsString(CallEvent.builder().callId("CA-1").build()));

            assertThat(node.has("callId")).isTrue();
            assertThat(node.has("contactId")).isFalse();
            assertThat(node.has("timestamp")).isFalse();
        });
    }
}
