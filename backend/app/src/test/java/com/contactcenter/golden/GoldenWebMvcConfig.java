package com.contactcenter.golden;

import com.contactcenter.api.GlobalExceptionHandler;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Minimal Spring Boot context shared by the REST golden tests (one cached context for both classes).
 *
 * <p>Auto-configuration + the real {@code application.yml} give the PRODUCTION ObjectMapper: there is no custom
 * ObjectMapper bean / Jackson module / customizer in the application, so the mapper is exactly the one Spring Boot
 * builds from {@code spring.jackson.*} (ISO dates, non_null, UTC, fail-on-unknown-properties=false). The real
 * {@link GlobalExceptionHandler} is imported so error bodies are the production ones.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({GlobalExceptionHandler.class, GoldenProbeController.class})
class GoldenWebMvcConfig {
}
