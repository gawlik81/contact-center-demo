package com.contactcenter.security;

import com.contactcenter.api.telemetry.FrontendLogController;
import com.contactcenter.domain.tenant.TenantStatusGate;
import com.contactcenter.domain.user.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * BE-264: consistency of the two hand-maintained public-path lists - {@link PublicPathsConfig#PUBLIC_PREFIXES}
 * (used by {@link TenantFilter} and {@link JwtAuthFilter}) and the {@code permitAll} rules of {@link SecurityConfig}.
 * A prefix that lives in only one of them breaks unauthenticated callers (webhooks, WebSocket handshake, login...) or
 * silently widens/narrows the public surface.
 *
 * <p>Primary check is BEHAVIOURAL, through the real {@link SecurityConfig} + filters in a {@code @WebMvcTest} slice
 * (no Security internals, so it survives the Spring Security 7 migration):
 * <ul>
 *   <li>every public prefix, requested WITHOUT a JWT, is not rejected with 401/403 (an unmapped path then yields 404,
 *       {@code /api/logs} yields 405 - both prove that security let the request through);</li>
 *   <li>sample protected paths still answer 401 (guards against a blanket {@code permitAll}).</li>
 * </ul>
 * The opposite direction (a {@code permitAll} rule with no matching prefix) is not observable by probing - an
 * unmatched path would still be rejected by {@link TenantFilter} - so the {@code permitAll} literals are read from the
 * {@code SecurityConfig} source and each one must be public per {@link PublicPathsConfig#isPublic}.
 *
 * <p>Adding a public endpoint: update BOTH lists; if the {@code SecurityConfig} pattern is narrower than the prefix
 * (e.g. {@code /api/oauth/*}{@code /callback}) add a concrete sample to {@link #CONCRETE_SAMPLES}.
 */
@WebMvcTest(controllers = FrontendLogController.class)
@Import({SecurityConfig.class, PasswordEncoderConfig.class, JwtAuthFilter.class, TenantFilter.class,
        UserDetailsServiceImpl.class, UnauthorizedEntryPoint.class})
@DisplayName("BE-264: SecurityConfig.permitAll <-> PublicPathsConfig.PUBLIC_PREFIXES - spojnosc")
class PublicPathsSecurityConsistencyMvcTest {

    /** Minimal boot class - without {@code @EnableJpaRepositories}/{@code @EntityScan}. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class MinimalBootConfig {
    }

    /** Prefixes whose SecurityConfig rule is a narrower pattern than the bare prefix: a concrete matching path. */
    private static final Map<String, String> CONCRETE_SAMPLES = Map.of(
            "/api/oauth/", "/api/oauth/facebook/callback");

    private static final Path SECURITY_CONFIG_SOURCE =
            Path.of("src/main/java/com/contactcenter/security/SecurityConfig.java");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UnauthorizedMetrics unauthorizedMetrics;
    @MockitoBean
    private JwtParser jwtParser;
    @MockitoBean
    private TokenBlacklistService tokenBlacklistService;
    @MockitoBean
    private TokenRevocationService tokenRevocationService;
    @MockitoBean
    private TenantStatusGate tenantStatusGate;
    @MockitoBean
    private UserService userService;

    @MockitoBean
    private com.contactcenter.infrastructure.persistence.TenantGuc tenantGuc;

    static Stream<String> publicPrefixes() {
        return PublicPathsConfig.PUBLIC_PREFIXES.stream();
    }

    /** Concrete request path for a prefix: the prefix itself, or prefix + segment when it ends with a slash. */
    private static String probePath(String prefix) {
        String concrete = CONCRETE_SAMPLES.get(prefix);
        if (concrete != null) {
            return concrete;
        }
        return prefix.endsWith("/") ? prefix + "probe" : prefix;
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("publicPrefixes")
    @DisplayName("kazdy PUBLIC_PREFIX przechodzi przez caly lancuch bez JWT (nie 401/403)")
    void everyPublicPrefixPassesWithoutJwt(String prefix) throws Exception {
        String path = probePath(prefix);

        MvcResult result = mockMvc.perform(get(path)).andReturn();

        assertThat(result.getResponse().getStatus())
                .as("GET %s (public prefix '%s') without JWT must not be rejected by SecurityConfig/filters - "
                        + "update SecurityConfig.permitAll together with PublicPathsConfig.PUBLIC_PREFIXES",
                        path, prefix)
                .isNotIn(401, 403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/agents", "/api/auth/mfa/verify", "/api/auth/logout", "/api/admin/tenants",
            "/actuator/metrics", "/api/contacts", "/api/integrations", "/api/supervisor/voicebot-config",
            "/api/supervisor/voicebot-config/usage"})
    @DisplayName("przykladowe sciezki chronione bez JWT -> 401 (brak blanket permitAll)")
    void protectedPathsStillRequireAuthentication(String path) throws Exception {
        assertThat(PublicPathsConfig.isPublic(path)).as("precondition: %s is not public", path).isFalse();

        MvcResult result = mockMvc.perform(get(path)).andReturn();

        assertThat(result.getResponse().getStatus()).as("GET %s without JWT", path).isEqualTo(401);
    }

    /**
     * Look-alikes of slash-less public prefixes (BE-263, P4): {@link PublicPathsConfig#isPublic} lets them through the
     * two filters (startsWith), but {@code SecurityConfig} has no matching rule, so the request is still rejected
     * with 401. Pinned so that nobody "fixes" one side only.
     */
    @ParameterizedTest
    @ValueSource(strings = {"/wsfoo", "/api/logsXYZ", "/api/telephony/other"})
    @DisplayName("look-alike prefiksow (i /api/telephony/other) bez JWT -> 401")
    void lookAlikePathsAreStillRejected(String path) throws Exception {
        MvcResult result = mockMvc.perform(get(path)).andReturn();

        assertThat(result.getResponse().getStatus()).as("GET %s without JWT", path).isEqualTo(401);
    }

    /**
     * Documented asymmetry: {@code PublicPathsConfig} lists the whole {@code /api/oauth/} prefix (the filters do not
     * demand a JWT there) while {@code SecurityConfig} permits only {@code /api/oauth/*}{@code /callback}. Anything
     * else under {@code /api/oauth/} therefore reaches Spring Security anonymously and is rejected there (401).
     * Current behaviour pinned; widening either side must be a conscious decision.
     */
    @Test
    @DisplayName("asymetria /api/oauth/: callback publiczny, /api/oauth/probe -> 401")
    void oauthPrefixIsWiderInFiltersThanInSecurityConfig() throws Exception {
        assertThat(PublicPathsConfig.isPublic("/api/oauth/probe")).isTrue();

        MvcResult probe = mockMvc.perform(get("/api/oauth/probe")).andReturn();
        MvcResult callback = mockMvc.perform(get("/api/oauth/facebook/callback")).andReturn();

        assertThat(probe.getResponse().getStatus()).isEqualTo(401);
        assertThat(callback.getResponse().getStatus()).isNotIn(401, 403);
    }

    /** Webhooks are POST calls from providers; matchers carry no method and CSRF is disabled for the JWT API. */
    @ParameterizedTest
    @ValueSource(strings = {"/webhooks/probe", "/api/webhooks/probe", "/api/telephony/webhook/probe"})
    @DisplayName("POST na webhook bez JWT nie jest odrzucany przez security (nie 401/403)")
    void webhookPostPassesWithoutJwt(String path) throws Exception {
        MvcResult result = mockMvc.perform(post(path).contentType("application/json").content("{}")).andReturn();

        assertThat(result.getResponse().getStatus()).as("POST %s without JWT", path).isNotIn(401, 403);
    }

    /** BE-332: the per-tenant webhooks of the voicebot (EPIC-35) are called by ElevenLabs without a JWT. */
    @ParameterizedTest
    @ValueSource(strings = {
            "/api/webhooks/elevenlabs/tools/00000000-0000-0000-0000-000000000332/escalate",
            "/api/webhooks/elevenlabs/post-call/00000000-0000-0000-0000-000000000332"})
    @DisplayName("BE-332: webhooki voicebota per tenant sa publiczne na obu listach")
    void perTenantVoicebotWebhooksArePublic(String path) throws Exception {
        assertThat(PublicPathsConfig.isPublic(path)).isTrue();

        MvcResult result = mockMvc.perform(post(path).contentType("application/json").content("{}")).andReturn();

        assertThat(result.getResponse().getStatus()).as("POST %s without JWT", path).isNotIn(401, 403);
    }

    @Test
    @DisplayName("kazda regula permitAll w SecurityConfig ma pokrycie w PublicPathsConfig.PUBLIC_PREFIXES")
    void everyPermitAllRuleIsCoveredByPublicPaths() throws IOException {
        List<String> permitAllSamples = permitAllSamplePaths();
        assertThat(permitAllSamples).as("parsed permitAll rules from SecurityConfig").hasSizeGreaterThan(10);
        assertThat(parsedPermitAllRuleCount())
                .as("every .permitAll() of SecurityConfig (except dispatcherTypeMatchers and anyRequest) must be "
                        + "understood by the parser - a rule written differently would silently skip the check")
                .isEqualTo(permitAllCallsInSource());

        List<String> notCovered = new ArrayList<>();
        for (String sample : permitAllSamples) {
            if (!PublicPathsConfig.isPublic(sample)) {
                notCovered.add(sample);
            }
        }

        assertThat(notCovered)
                .as("SecurityConfig permits these without JWT, but PublicPathsConfig.PUBLIC_PREFIXES does not "
                        + "list them (TenantFilter would still demand a JWT)")
                .isEmpty();
    }

    private static String securityConfigSource() throws IOException {
        return Files.readString(SECURITY_CONFIG_SOURCE)
                // block comments only at line start: "/**" also occurs inside string literals ("/api-docs/**")
                .replaceAll("(?ms)^\\s*/\\*.*?\\*/", "")
                .replaceAll("(?m)^\\s*//.*$", "");
    }

    private static Matcher permitAllRules(String src) {
        return Pattern.compile("\\.requestMatchers\\(([^)]*)\\)\\s*\\.permitAll\\(\\)").matcher(src);
    }

    private static long parsedPermitAllRuleCount() throws IOException {
        return permitAllRules(securityConfigSource()).results().count();
    }

    /** All {@code .permitAll()} calls minus {@code dispatcherTypeMatchers(..)} and {@code anyRequest()} ones. */
    private static long permitAllCallsInSource() throws IOException {
        String src = securityConfigSource();
        long all = Pattern.compile("\\.permitAll\\(\\)").matcher(src).results().count();
        long dispatcher = Pattern.compile("dispatcherTypeMatchers\\([^)]*\\)\\s*\\.permitAll\\(\\)")
                .matcher(src).results().count();
        long anyRequest = Pattern.compile("anyRequest\\(\\)\\s*\\.permitAll\\(\\)")
                .matcher(src).results().count();
        return all - dispatcher - anyRequest;
    }

    /**
     * Sample concrete paths for every {@code .requestMatchers("...", "...").permitAll()} in {@link SecurityConfig}
     * (wildcards replaced by a segment). Source-based on purpose: this direction cannot be probed.
     */
    private static List<String> permitAllSamplePaths() throws IOException {
        Matcher rule = permitAllRules(securityConfigSource());
        List<String> samples = new ArrayList<>();
        while (rule.find()) {
            Matcher literal = Pattern.compile("\"([^\"]+)\"").matcher(rule.group(1));
            while (literal.find()) {
                samples.add(literal.group(1).replace("**", "x").replace("*", "x"));
            }
        }
        return samples;
    }
}
