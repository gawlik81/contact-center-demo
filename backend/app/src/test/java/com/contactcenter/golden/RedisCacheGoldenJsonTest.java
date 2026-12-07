package com.contactcenter.golden;

import com.contactcenter.domain.customer.CustomerCliResult;
import com.contactcenter.infrastructure.config.RedisConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * BE-277: golden JSON of Redis VALUES written through the production value serializer of
 * {@link RedisConfig#redisTemplate} ({@code GenericJackson2JsonRedisSerializer} over the private
 * {@code redisObjectMapper()}: JavaTimeModule, whitelisted default typing {@code NON_FINAL} with the {@code @class}
 * property).
 *
 * <p>Why this is THE rolling-deploy risk of the upgrade: cache entries outlive a deployment (TTL minutes to hours),
 * so an instance on the new Jackson reads entries written by the old one (and the old one reads new entries while the
 * rollout lasts). The frozen golden entries below are what the OLD version wrote; they must still deserialise to equal
 * objects. A failure means: flush/version the cache keys or add a dual-read, do not just re-record.
 *
 * <p>ObjectMapper: the real one, obtained through the real bean method with a mocked connection factory (no Redis
 * needed). Files in {@code golden/redis/} are compared byte for byte.
 */
@DisplayName("Golden JSON - Redis cache values with @class (BE-277)")
class RedisCacheGoldenJsonTest {

    private static final UUID CONTACT = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID CUSTOMER = UUID.fromString("99999999-9999-4999-8999-999999999999");

    private final RedisSerializer<Object> serializer = productionValueSerializer();

    @SuppressWarnings("unchecked")
    private static RedisSerializer<Object> productionValueSerializer() {
        RedisTemplate<String, Object> template = new RedisConfig().redisTemplate(mock(RedisConnectionFactory.class));
        return (RedisSerializer<Object>) template.getValueSerializer();
    }

    /** Same shape as {@code CliLookupServiceImpl}: an ArrayList of ContactSummary (not an immutable list). */
    private static CustomerCliResult cliResult() {
        List<CustomerCliResult.ContactSummary> contacts = new ArrayList<>();
        contacts.add(new CustomerCliResult.ContactSummary(CONTACT, "PHONE", "COMPLETED",
                Instant.parse("2026-11-03T08:00:00.250Z")));
        contacts.add(new CustomerCliResult.ContactSummary(UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc"),
                "EMAIL", "ABANDONED", Instant.parse("2026-10-30T12:30:45Z")));
        return new CustomerCliResult(CUSTOMER, "Jan", "Kowalski", "+48500000000", contacts);
    }

    private String write(Object value) {
        return new String(serializer.serialize(value), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("CustomerCliResult cache entry (cache:customer:phone:*): @class on the record and on every list element, ArrayList type wrapper, Instants as numbers")
    void customerCliResultEntry() {
        GoldenJson.assertMatchesExactly("redis/cache-customer-cli-result.json", write(cliResult()));
    }

    @Test
    @DisplayName("FROZEN CustomerCliResult entry written by the old version deserialises to an equal object")
    void frozenCustomerCliResultEntryStillReadable() {
        byte[] frozen = GoldenJson.read("redis/cache-customer-cli-result.json").strip().getBytes(StandardCharsets.UTF_8);

        Object read = serializer.deserialize(frozen);

        assertThat(read).isEqualTo(cliResult());
    }

    @Test
    @DisplayName("generic Map value: LinkedHashMap type id, [typeId, value] wrappers for UUID/Instant/ArrayList, plain String/Integer")
    void genericMapEntry() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("since", Instant.parse("2026-11-04T10:15:30.123456Z"));
        value.put("count", 3);
        value.put("customerId", CUSTOMER);
        value.put("tags", new ArrayList<>(List.of("vip", "retry")));

        GoldenJson.assertMatchesExactly("redis/cache-generic-map.json", write(value));
    }

    @Test
    @DisplayName("BE-279: an entry holding an Instant in a generic Map round-trips (java.time is whitelisted)")
    void genericMapWithInstantRoundTrips() {
        Instant since = Instant.parse("2026-11-04T10:15:30.123456Z");
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("since", since);
        value.put("customerId", CUSTOMER);

        Object read = serializer.deserialize(serializer.serialize(value));

        assertThat(read).isInstanceOf(LinkedHashMap.class);
        Map<?, ?> map = (Map<?, ?>) read;
        assertThat(map.get("since")).isEqualTo(since);
        assertThat(map.get("customerId")).isEqualTo(CUSTOMER);
    }

    @Test
    @DisplayName("BE-279: the FROZEN golden generic-map entry (with Instant) is read back")
    void frozenGoldenGenericMapReadBack() {
        byte[] frozen = GoldenJson.read("redis/cache-generic-map.json").strip().getBytes(StandardCharsets.UTF_8);

        Object read = serializer.deserialize(frozen);

        assertThat(read).isInstanceOf(LinkedHashMap.class);
        assertThat(((Map<?, ?>) read).get("since")).isEqualTo(Instant.parse("2026-11-04T10:15:30.123456Z"));
    }

    @Test
    @DisplayName("BE-279: widening to java.time does not open neighbouring packages (java.timex / javax.script refused)")
    void javaTimePrefixDoesNotLeakToSimilarPackages() {
        byte[] hostile = "{\"@class\":\"java.timex.Evil\"}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> serializer.deserialize(hostile)).isInstanceOf(SerializationException.class);
    }

    @Test
    @DisplayName("FROZEN generic Map entry without java.time values is read back: UUID type id honoured, numbers and lists intact")
    void frozenGenericMapWithoutInstantReadBack() {
        String frozen = "{\"@class\":\"java.util.LinkedHashMap\",\"count\":3,"
                + "\"customerId\":[\"java.util.UUID\",\"" + CUSTOMER + "\"],"
                + "\"tags\":[\"java.util.ArrayList\",[\"vip\",\"retry\"]]}";

        Object read = serializer.deserialize(frozen.getBytes(StandardCharsets.UTF_8));

        assertThat(read).isInstanceOf(LinkedHashMap.class);
        Map<?, ?> map = (Map<?, ?>) read;
        assertThat(map.get("customerId")).isEqualTo(CUSTOMER);
        assertThat(map.get("count")).isEqualTo(3);
        assertThat(map.get("tags")).isEqualTo(List.of("vip", "retry"));
    }

    @Test
    @DisplayName("type whitelist: an @class outside com.contactcenter / java.util is refused (gadget-chain protection)")
    void typeOutsideWhitelistIsRejected() {
        byte[] hostile = "{\"@class\":\"javax.script.ScriptEngineManager\"}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> serializer.deserialize(hostile)).isInstanceOf(SerializationException.class);
    }
}
