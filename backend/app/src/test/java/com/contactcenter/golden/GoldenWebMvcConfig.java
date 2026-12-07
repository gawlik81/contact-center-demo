package com.contactcenter.golden;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.infrastructure.config.JacksonConfig;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Minimal Spring Boot context shared by the REST golden tests (one cached context for both classes).
 *
 * <p>Auto-configuration + the real {@code application.yml} + the real {@link JacksonConfig} (the
 * {@code JsonMapperBuilderCustomizer} restoring Jackson 2 creator visibility / parameter-name detection) give the
 * PRODUCTION mapper: exactly the one Spring Boot builds from {@code spring.jackson.*} (ISO dates, non_null, UTC,
 * fail-on-unknown-properties=false) plus that customizer. The real
 * {@link GlobalExceptionHandler} is imported so error bodies are the production ones.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({GlobalExceptionHandler.class, GoldenProbeController.class, JacksonConfig.class})
class GoldenWebMvcConfig {
}
