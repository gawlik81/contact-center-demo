package com.contactcenter.infrastructure.json;

import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.MapperBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * Factory for Jackson 3 mappers that must behave like their Jackson 2 predecessors.
 *
 * <p>Jackson 3 changed many defaults compared with Jackson 2 (properties sorted alphabetically, enums
 * written with {@code toString()}, {@code FAIL_ON_NULL_FOR_PRIMITIVES}, {@code FAIL_ON_TRAILING_TOKENS},
 * dates as ISO strings, creators must be public, ...). Mappers that produce or read data which outlives a single
 * JVM (Redis values and envelopes, RabbitMQ messages, jsonb columns, HMAC-signed payloads) must keep the exact
 * Jackson 2 wire format, otherwise a rolling deploy or old rows/messages would break.
 * {@code configureForJackson2()} restores most Jackson 2 defaults; {@link #restoreJackson2Introspection} restores
 * the two it does not cover (creator visibility and parameter-name detection).
 */
public final class JsonMappers {

    private JsonMappers() {
    }

    /**
     * Restores the Jackson 2 class introspection defaults that {@code configureForJackson2()} leaves out:
     * <ul>
     *   <li>creators of any visibility are detected (Jackson 3 default: public only) - needed for the package-private
     *       all-args constructor that Lombok {@code @Builder} generates (e.g. {@code CallEvent});</li>
     *   <li>constructor parameter names are detected from {@code -parameters} (Jackson 2 had the
     *       {@code ParameterNamesModule} registered by Spring Boot / Spring AMQP / Spring messaging).</li>
     * </ul>
     */
    public static <M extends ObjectMapper, B extends MapperBuilder<M, B>> B restoreJackson2Introspection(B builder) {
        return builder
                .enable(MapperFeature.DETECT_PARAMETER_NAMES)
                .changeDefaultVisibility(v -> v
                        .withCreatorVisibility(Visibility.ANY)
                        .withScalarConstructorVisibility(Visibility.ANY));
    }

    /** Builder pre-configured with Jackson 2 compatible defaults (no Spring Boot customisation). */
    public static JsonMapper.Builder legacyBuilder() {
        return restoreJackson2Introspection(JsonMapper.builder().configureForJackson2());
    }

    /** Immutable mapper with Jackson 2 compatible defaults (the equivalent of Jackson 2 {@code new ObjectMapper()}). */
    public static JsonMapper legacy() {
        return legacyBuilder().build();
    }
}
