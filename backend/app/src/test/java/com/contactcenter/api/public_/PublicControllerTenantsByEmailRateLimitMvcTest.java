package com.contactcenter.api.public_;

import com.contactcenter.api.GlobalExceptionHandler;
import com.contactcenter.domain.tenant.TenantService;
import com.contactcenter.domain.user.UserService;
import com.contactcenter.security.TenantLookupRateLimiter;
import com.contactcenter.support.RedisTestContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * BE-414: the 200 / 429 contract of {@code POST /api/public/tenants-by-email} with the REAL limiter on a real Redis
 * (limits: 4 per IP, 2 per e-mail). The real client address behind the trusted proxy is resolved by Tomcat
 * ({@code ClientIpForwardedHeadersTest}); here {@code getRemoteAddr()} is what the controller feeds into the limiter,
 * and a spoofed {@code X-Forwarded-For} (no proxy valve in MockMvc) must not change the counter.
 */
@WebMvcTest(controllers = PublicController.class)
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = PublicControllerTenantsByEmailRateLimitMvcTest.Config.class)
@DisplayName("PublicController tenants-by-email: limit zadan (BE-414)")
class PublicControllerTenantsByEmailRateLimitMvcTest {

    @Configuration
    @EnableAutoConfiguration
    @Import({PublicController.class, GlobalExceptionHandler.class})
    static class Config {
        @Bean
        TenantLookupRateLimiter tenantLookupRateLimiter() {
            return new TenantLookupRateLimiter(RedisTestContainer.stringTemplate(),
                    new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), 4, 2, 900);
        }
    }

    private static final String URL = "/api/public/tenants-by-email";

    @Autowired private MockMvc mockMvc;
    @MockitoBean private UserService userService;
    @MockitoBean private TenantService tenantService;

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private static String ip() {
        return "198.51.100." + UUID.randomUUID();
    }

    private String call(String ip, String email, String xff, int expectedStatus) throws Exception {
        var req = post(URL).contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\"}")
                .with(from(ip));
        if (xff != null) {
            req = req.header("X-Forwarded-For", xff);
        }
        MvcResult r = mockMvc.perform(req).andExpect(status().is(expectedStatus)).andReturn();
        return r.getResponse().getContentAsString();
    }

    @Test
    @DisplayName("w limicie: 200 z niezmienionym ksztaltem, po limicie e-maila 429 ProblemDetail z Retry-After")
    void okWithinLimitThenProblemDetail429() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        UUID tenant = UUID.randomUUID();
        when(userService.findActiveTenantsByUserEmail(anyString()))
                .thenReturn(List.<Object[]>of(new Object[]{tenant, "Alfa", true}));

        String ip = ip();
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\"}").with(from(ip)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.tenants.length()").value(1))
                    .andExpect(jsonPath("$.tenants[0].id").value(tenant.toString()))
                    .andExpect(jsonPath("$.tenants[0].mobileAppEnabled").value(true))
                    .andExpect(jsonPath("$.superAdminAccount").value(false));
        }

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}").with(from(ip)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Zbyt wiele żądań"))
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("rate-limit-exceeded")))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber());
    }

    @Test
    @DisplayName("429 nie zalezy od istnienia konta: identyczna odpowiedz dla istniejacego i nieistniejacego e-maila")
    void sameRefusalForExistingAndMissingAccount() throws Exception {
        String existing = UUID.randomUUID() + "@example.com";
        String missing = UUID.randomUUID() + "@example.com";
        when(userService.findActiveTenantsByUserEmail(existing))
                .thenReturn(List.<Object[]>of(new Object[]{UUID.randomUUID(), "Alfa", false}));
        when(userService.findActiveTenantsByUserEmail(missing)).thenReturn(List.of());

        for (int i = 0; i < 2; i++) {
            call(ip(), existing, null, 200);
            call(ip(), missing, null, 200);
        }
        String refusedExisting = call(ip(), existing, null, 429);
        String refusedMissing = call(ip(), missing, null, 429);

        assertThat(strip(refusedExisting)).isEqualTo(strip(refusedMissing));
    }

    /** Drops the volatile fields (timestamp, remaining seconds) so two refusals are comparable. */
    private static String strip(String body) {
        return body.replaceAll("\"timestamp\":\"[^\"]*\"", "").replaceAll("\"retryAfterSeconds\":\\d+", "")
                .replaceAll("[0-9]+ min", "N min");
    }

    @Test
    @DisplayName("per IP: po przekroczeniu adresu 429 takze dla nowych e-maili; spoofowany X-Forwarded-For nic nie zmienia")
    void perIpAndSpoofedForwardedHeaderIgnored() throws Exception {
        when(userService.findActiveTenantsByUserEmail(anyString())).thenReturn(List.of());
        String ip = ip();
        for (int i = 0; i < 4; i++) {
            call(ip, UUID.randomUUID() + "@example.com", ip(), 200); // a fresh spoofed XFF each time
        }

        call(ip, UUID.randomUUID() + "@example.com", ip(), 429);
        // another real address is unaffected
        call(ip(), UUID.randomUUID() + "@example.com", null, 200);
    }

    @Test
    @DisplayName("nieprawidlowy e-mail: odpowiedz walidacji jak dotad (422), przed limitem")
    void invalidEmailStillRejectedByValidation() throws Exception {
        call(ip(), "not-an-email", null, 422);
    }
}
