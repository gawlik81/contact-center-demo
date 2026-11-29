package com.contactcenter.infrastructure;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.infrastructure.aspect.CrossTenantAspect;
import com.contactcenter.security.PublicPathsConfig;
import com.contactcenter.security.TenantContext;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-261: spójność {@link CrossTenantAspect#EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT} (wyciszane)
 * z {@link PublicPathsConfig#PUBLIC_PREFIXES} (źródło prawdy), bez automatycznego wyprowadzania –
 * każdy nowy publiczny prefiks wymaga świadomej decyzji: wyciszać czy nie.
 */
@DisplayName("CrossTenantAspect – spójność publicznych prefiksów z PublicPathsConfig (BE-261)")
class CrossTenantAspectPublicPathConsistencyTest {

    /**
     * Wpisy aspektu spoza PublicPathsConfig. {@code /api/auth/mfa/}: endpointy MFA (setup/verify) wymagają
     * Bearer JWT (nie są w PUBLIC_PREFIXES ani w permitAll SecurityConfig), więc TenantFilter ustawia
     * TenantContext (SUPER_ADMIN obsługuje osobna gałąź aspektu). Wpis jest nadmiarowy; nie usuwamy go
     * w BE-261 (zachowanie runtime bez zmian).
     */
    private static final List<String> ASPECT_ONLY_EXCEPTIONS = List.of("/api/auth/mfa/");

    /**
     * Publiczne, ale świadomie NIE wyciszane (brak TenantContext tu nadal = ERROR):
     * /ws, /ws-native – handshake bez domenowych serwisów, JWT w STOMP CONNECT;
     * /actuator/health, /api-docs, /swagger-ui, /plugin-ui-sdk.js – statyka/infra, nie woła serwisów domenowych;
     * /webhooks/ – inny prefiks niż wyciszany /api/webhooks/;
     * /plugin-assets/ – tylko wąski wyjątek per-metoda (BE-259, isPluginAssetRuntimeLookup).
     */
    private static final List<String> PUBLIC_NOT_SILENCED = List.of(
            "/actuator/health", "/api-docs", "/swagger-ui", "/webhooks/", "/ws", "/ws-native",
            "/plugin-assets/", "/plugin-ui-sdk.js");

    @Test
    @DisplayName("każdy prefiks aspektu jest w PublicPathsConfig albo na liście wyjątków")
    void aspectPrefixes_subsetOfPublicPaths() {
        List<String> orphans = new ArrayList<>(CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT);
        orphans.removeAll(PublicPathsConfig.PUBLIC_PREFIXES);
        orphans.removeAll(ASPECT_ONLY_EXCEPTIONS);

        assertThat(orphans)
                .as("Prefiksy w CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT, których nie ma w "
                        + "PublicPathsConfig.PUBLIC_PREFIXES. Usuń je z aspektu albo dodaj do PublicPathsConfig "
                        + "(lub, z uzasadnieniem, do ASPECT_ONLY_EXCEPTIONS).")
                .isEmpty();
    }

    @Test
    @DisplayName("każdy prefiks PublicPathsConfig jest wyciszany albo jawnie niewyciszany")
    void publicPrefixes_allClassified() {
        List<String> unclassified = new ArrayList<>(PublicPathsConfig.PUBLIC_PREFIXES);
        unclassified.removeAll(CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT);
        unclassified.removeAll(PUBLIC_NOT_SILENCED);

        assertThat(unclassified)
                .as("Nowe prefiksy w PublicPathsConfig.PUBLIC_PREFIXES bez decyzji. Dodaj je do "
                        + "CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT (wyciszenie ERROR) albo "
                        + "do PUBLIC_NOT_SILENCED w tym teście (z uzasadnieniem).")
                .isEmpty();
    }

    @Test
    @DisplayName("listy wyjątków nie zawierają nieaktualnych wpisów ani nakładania się")
    void exceptionLists_noStaleEntriesOrOverlap() {
        assertThat(PublicPathsConfig.PUBLIC_PREFIXES)
                .as("PUBLIC_NOT_SILENCED zawiera prefiks, którego nie ma już w PublicPathsConfig.PUBLIC_PREFIXES. "
                        + "Usuń nieaktualny wpis z PUBLIC_NOT_SILENCED.")
                .containsAll(PUBLIC_NOT_SILENCED);
        assertThat(CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT)
                .as("ASPECT_ONLY_EXCEPTIONS zawiera prefiks, którego nie ma w aspekcie. "
                        + "Usuń nieaktualny wpis z ASPECT_ONLY_EXCEPTIONS.")
                .containsAll(ASPECT_ONLY_EXCEPTIONS);
        assertThat(PUBLIC_NOT_SILENCED)
                .as("Prefiks jest jednocześnie wyciszany w aspekcie i na liście PUBLIC_NOT_SILENCED. "
                        + "Zostaw go tylko w jednym miejscu.")
                .doesNotContainAnyElementsOf(CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT);
    }

    @Test
    @DisplayName("ASPECT_ONLY_EXCEPTIONS nie pokrywa się z PublicPathsConfig (martwy wyjątek)")
    void aspectOnlyExceptions_notInPublicPaths() {
        assertThat(PublicPathsConfig.PUBLIC_PREFIXES)
                .as("Prefiks z ASPECT_ONLY_EXCEPTIONS jest już w PublicPathsConfig.PUBLIC_PREFIXES – wyjątek jest "
                        + "martwy. Usuń go z ASPECT_ONLY_EXCEPTIONS.")
                .doesNotContainAnyElementsOf(ASPECT_ONLY_EXCEPTIONS);
    }

    @Test
    @DisplayName("listy prefiksów nie mają duplikatów")
    void lists_noDuplicates() {
        assertThat(CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT)
                .as("Duplikat w CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT – usuń powtórzony wpis.")
                .doesNotHaveDuplicates();
        assertThat(PublicPathsConfig.PUBLIC_PREFIXES)
                .as("Duplikat w PublicPathsConfig.PUBLIC_PREFIXES – usuń powtórzony wpis.")
                .doesNotHaveDuplicates();
        assertThat(PUBLIC_NOT_SILENCED)
                .as("Duplikat w PUBLIC_NOT_SILENCED – usuń powtórzony wpis.").doesNotHaveDuplicates();
        assertThat(ASPECT_ONLY_EXCEPTIONS)
                .as("Duplikat w ASPECT_ONLY_EXCEPTIONS – usuń powtórzony wpis.").doesNotHaveDuplicates();
    }

    // ---- zachowanie runtime: szersze prefiksy nadal ERROR, wyciszane nie ----

    static class SomeDomainService {}

    private final CrossTenantAspect aspect = new CrossTenantAspect();
    private Logger aspectLogger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        aspectLogger = (Logger) LoggerFactory.getLogger(CrossTenantAspect.class);
        previousLevel = aspectLogger.getLevel();
        aspectLogger.setLevel(Level.TRACE);
        appender = new ListAppender<>();
        appender.start();
        aspectLogger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        aspectLogger.detachAppender(appender);
        appender.stop();
        aspectLogger.setLevel(previousLevel);
        RequestContextHolder.resetRequestAttributes();
        TenantContext.clear();
    }

    private long errorsFor(String uri) {
        JoinPoint jp = mock(JoinPoint.class);
        Signature sig = mock(Signature.class);
        when(jp.getSignature()).thenReturn(sig);
        when(sig.getName()).thenReturn("anyMethod");
        when(jp.getTarget()).thenReturn(new SomeDomainService());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRequestURI(uri);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        appender.list.clear();
        aspect.verifyTenantContext(jp);
        return appender.list.stream().filter(e -> e.getLevel() == Level.ERROR).count();
    }

    private boolean hasPublicTrace() {
        return appender.list.stream().anyMatch(e -> e.getLevel() == Level.TRACE
                && e.getFormattedMessage().contains("[CrossTenant][Public]"));
    }

    static List<String> silencedUris() {
        List<String> uris = new ArrayList<>();
        for (String prefix : CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT) {
            uris.add(prefix);
            uris.add(prefix + "x/y");
        }
        return uris;
    }

    static List<String> notSilencedUris() {
        List<String> uris = new ArrayList<>();
        for (String prefix : PUBLIC_NOT_SILENCED) {
            uris.add(prefix);
            uris.add(prefix + "/x");
        }
        uris.add("/ws/info");
        return uris;
    }

    @ParameterizedTest
    @MethodSource("notSilencedUris")
    @DisplayName("publiczne, niewyciszane prefiksy nadal logują ERROR")
    void notSilencedPublicPaths_stillLogError(String uri) {
        assertThat(errorsFor(uri)).isEqualTo(1);
        assertThat(hasPublicTrace()).isFalse();
    }

    @ParameterizedTest
    @MethodSource("silencedUris")
    @DisplayName("wyciszane prefiksy nie logują ERROR, a trafiają w gałąź [CrossTenant][Public]")
    void silencedPaths_noError(String uri) {
        assertThat(errorsFor(uri)).isZero();
        assertThat(hasPublicTrace()).as("brak wpisu trace [CrossTenant][Public] dla %s", uri).isTrue();
    }
}
