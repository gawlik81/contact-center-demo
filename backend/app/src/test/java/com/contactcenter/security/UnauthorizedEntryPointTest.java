package com.contactcenter.security;

import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.UnauthorizedMetrics.Reason;
import tools.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** BE-257: {@link UnauthorizedEntryPoint} jako bean testowany w izolacji + kontrakt metryki security.unauthorized. */
@DisplayName("UnauthorizedEntryPoint + UnauthorizedMetrics (BE-257)")
class UnauthorizedEntryPointTest {

    private final ObjectMapper objectMapper = JsonMappers.legacy();
    private SimpleMeterRegistry meters;
    private UnauthorizedEntryPoint entryPoint;

    @BeforeEach
    void setUp() {
        meters = new SimpleMeterRegistry();
        entryPoint = new UnauthorizedEntryPoint(objectMapper, new UnauthorizedMetrics(meters));
    }

    private double count(Reason reason) {
        var counter = meters.find(UnauthorizedMetrics.METER_NAME).tag("reason", reason.name().toLowerCase()).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("401 ProblemDetail z jednolitym detail, WWW-Authenticate: Bearer, licznik unauthenticated")
    void writesUniform401() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(new MockHttpServletRequest("GET", "/api/x"), response, new BadCredentialsException("sekret"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).contains("application/problem+json");
        assertThat(response.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
        var body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.get("detail").asString()).isEqualTo(UnauthorizedResponseWriter.UNIFORM_DETAIL);
        assertThat(body.get("type").asString()).isEqualTo("https://contactcenter.io/errors/unauthorized");
        assertThat(response.getContentAsString()).doesNotContain("sekret");
        assertThat(count(Reason.UNAUTHENTICATED)).isEqualTo(1.0);
    }

    @Test
    @DisplayName("przyczyna zapisana na żądaniu przez JwtAuthFilter trafia do tagu reason")
    void usesReasonMarkedByFilter() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
        UnauthorizedMetrics.markReason(request, Reason.REVOKED);

        entryPoint.commence(request, new MockHttpServletResponse(), null);

        assertThat(count(Reason.REVOKED)).isEqualTo(1.0);
        assertThat(count(Reason.UNAUTHENTICATED)).isZero();
    }

    @Test
    @DisplayName("niska kardynalność: tag reason ze stałego zbioru, jedyny tag, brak ścieżki/tenanta/komunikatu")
    void lowCardinalityTags() throws Exception {
        UnauthorizedMetrics metrics = new UnauthorizedMetrics(meters);
        for (Reason r : Reason.values()) {
            metrics.record(r);
            metrics.record(r);
        }
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/tenants/aaaa-bbbb/secret");
        entryPoint.commence(request, new MockHttpServletResponse(), new BadCredentialsException("x@y.pl"));

        List<Meter> all = meters.getMeters();
        assertThat(all).allSatisfy(m -> {
            assertThat(m.getId().getName()).isEqualTo("security.unauthorized");
            assertThat(m.getId().getTags()).hasSize(1);
            assertThat(m.getId().getTag("reason")).isNotNull();
        });
        Set<String> allowed = Arrays.stream(Reason.values()).map(r -> r.name().toLowerCase())
                .collect(Collectors.toSet());
        assertThat(all.stream().map(m -> m.getId().getTag("reason")).collect(Collectors.toSet()))
                .isSubsetOf(allowed);
        assertThat(all).hasSize(Reason.values().length);
    }
}
