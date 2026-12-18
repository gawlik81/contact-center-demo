package com.contactcenter.security;

import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.JwtParser.JwtClaims;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-329 review: {@code /actuator/**} is platform-wide, so only SUPER_ADMIN may use it; {@code health} stays anonymous
 * (Docker healthchecks). REAL {@link SecurityConfig}, filters and actuator endpoints (exposure from application.yml);
 * no database, Redis or RabbitMQ.
 */
@SpringBootTest(classes = ActuatorAccessSecurityMvcTest.MinimalBootConfig.class, properties = {
        "management.health.defaults.enabled=false",
        "management.health.ping.enabled=true",
        // switched on one by one in application.yml
        "management.health.db.enabled=false",
        "management.health.redis.enabled=false",
        "management.health.rabbit.enabled=false",
        "management.endpoint.health.validate-group-membership=false"
})
@AutoConfigureMockMvc
@DisplayName("BE-329: /actuator/** tylko SUPER_ADMIN, health publiczny")
class ActuatorAccessSecurityMvcTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"})
    @Import({SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class,
            UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class, UnauthorizedMetrics.class,
            SimpleMeterRegistry.class})
    static class MinimalBootConfig {
    }

    @Autowired private MockMvc mockMvc;

    @MockitoBean private JwtParser jwtParser;
    @MockitoBean private TokenBlacklistService tokenBlacklistService;
    @MockitoBean private TokenRevocationService tokenRevocationService;
    @MockitoBean private TenantStatusGate tenantStatusGate;
    @MockitoBean private UserService userService;
    @MockitoBean private UserDetailsServiceImpl userDetailsService;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String bearer(String role) {
        UUID tenant = "SUPER_ADMIN".equals(role) ? null : UUID.randomUUID();
        when(jwtParser.parse("tok")).thenReturn(new JwtClaims(tenant, UUID.randomUUID(), role, "u@example.com",
                Instant.now().plusSeconds(900), Instant.now(), UUID.randomUUID()));
        when(tokenBlacklistService.blacklistKey("tok")).thenReturn("bl:tok");
        when(userDetailsService.loadUserByUsername(anyString())).thenReturn(
                new User("u@example.com", "x", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return "Bearer tok";
    }

    private static MockHttpServletRequestBuilder setLogLevel() {
        return post("/actuator/loggers/com.contactcenter.actuatortest")
                .contentType(MediaType.APPLICATION_JSON).content("{\"configuredLevel\":\"DEBUG\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"AGENT", "SUPERVISOR", "ADMIN"})
    @DisplayName("role tenanta: 403 na metrics, loggers (GET i POST), env i indeksie")
    void tenantRolesAreForbidden(String role) throws Exception {
        String token = bearer(role);
        for (String path : List.of("/actuator", "/actuator/metrics", "/actuator/metrics/jvm.memory.used",
                "/actuator/loggers", "/actuator/env", "/actuator/info", "/actuator/prometheus")) {
            mockMvc.perform(get(path).header("Authorization", token)).andExpect(status().isForbidden());
        }
        mockMvc.perform(setLogLevel().header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("SUPER_ADMIN: metrics, loggers (GET i POST), env dzialaja (endpointy naprawde istnieja)")
    void superAdminIsAllowed() throws Exception {
        String token = bearer("SUPER_ADMIN");
        for (String path : List.of("/actuator/metrics", "/actuator/loggers", "/actuator/env",
                "/actuator/prometheus")) {
            mockMvc.perform(get(path).header("Authorization", token)).andExpect(status().isOk());
        }
        mockMvc.perform(setLogLevel().header("Authorization", token)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("anonim: health i grupy liveness/readiness 200, reszta 401")
    void anonymousHealthStillWorks() throws Exception {
        for (String path : List.of("/actuator/health", "/actuator/health/liveness")) {
            mockMvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        }
        // readiness members (db, redis, rabbit) are switched off in this slice: only security is checked
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(result -> org.assertj.core.api.Assertions.assertThat(result.getResponse().getStatus())
                        .isNotIn(401, 403));
        mockMvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mockMvc.perform(setLogLevel()).andExpect(status().isUnauthorized());
    }
}
