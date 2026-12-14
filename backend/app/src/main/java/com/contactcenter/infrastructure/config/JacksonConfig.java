package com.contactcenter.infrastructure.config;

import com.contactcenter.infrastructure.json.JsonMappers;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Jackson 3 customisation of the Spring Boot {@code JsonMapper} (REST bodies and, through Boot's
 * {@code WebSocketMessagingAutoConfiguration}, STOMP frames).
 *
 * <p>{@code spring.jackson.use-jackson2-defaults=true} (application.yml) restores the Jackson 2 feature defaults;
 * this customizer adds the two introspection defaults that it does not cover, so request DTOs keep deserialising as
 * before (see {@link JsonMappers#restoreJackson2Introspection}). Guarded by {@code RestDtoGoldenJsonTest} and
 * {@code RequestDeserializationToleranceTest}.
 */
@Configuration(proxyBeanMethods = false)
public class JacksonConfig {

    @Bean
    JsonMapperBuilderCustomizer jackson2IntrospectionCustomizer() {
        return JsonMappers::restoreJackson2Introspection;
    }
}
