package com.contactcenter.infrastructure;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.infrastructure.aspect.CrossTenantAspect;
import com.contactcenter.security.TenantContext;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * BE-259: under the public {@code /plugin-assets/} path ONLY {@code PluginRuntimeManagerImpl.findActiveHandle}
 * and {@code PluginRuntimeSyncServiceImpl.ensureInstallationLoaded} may run without TenantContext
 * silently; every other method/class or path must still be reported as ERROR.
 */
@DisplayName("CrossTenantAspect – publiczna ścieżka /plugin-assets/ (BE-259)")
class CrossTenantAspectPublicPathLoggingTest {

    private static final String INSTALLATION = UUID.randomUUID().toString();
    private static final String ASSET_URI = "/plugin-assets/" + INSTALLATION + "/index.html";

    /** Stand-ins with the same simple names as the real beans (the aspect matches on the target's simple class name). */
    static class OtherDomainService {}

    static class PluginRuntimeManagerImpl {}

    static class PluginRuntimeSyncServiceImpl {}

    private final CrossTenantAspect aspect = new CrossTenantAspect();
    private Logger aspectLogger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;
    private JoinPoint joinPoint;
    private Signature signature;

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        aspectLogger = (Logger) LoggerFactory.getLogger(CrossTenantAspect.class);
        previousLevel = aspectLogger.getLevel();
        aspectLogger.setLevel(Level.DEBUG);
        appender = new ListAppender<>();
        appender.start();
        aspectLogger.addAppender(appender);

        joinPoint = mock(JoinPoint.class);
        signature = mock(Signature.class);
        when(joinPoint.getSignature()).thenReturn(signature);
    }

    @AfterEach
    void tearDown() {
        aspectLogger.detachAppender(appender);
        appender.stop();
        aspectLogger.setLevel(previousLevel);
        RequestContextHolder.resetRequestAttributes();
        TenantContext.clear();
    }

    private void call(String uri, Object target, String method) {
        when(signature.getName()).thenReturn(method);
        when(joinPoint.getTarget()).thenReturn(target);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRequestURI(uri);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        aspect.verifyTenantContext(joinPoint);
    }

    private long errorCount() {
        return appender.list.stream().filter(e -> e.getLevel() == Level.ERROR).count();
    }

    @ParameterizedTest
    @ValueSource(strings = {"index.html", "assets/app.js", "index.html;jsessionid=x"})
    @DisplayName("findActiveHandle pod /plugin-assets/{id}/** bez TenantContext -> brak ERROR")
    void findActiveHandle_noError(String file) {
        call("/plugin-assets/" + INSTALLATION + "/" + file, new PluginRuntimeManagerImpl(), "findActiveHandle");

        assertThat(errorCount()).isZero();
    }

    @Test
    @DisplayName("ensureInstallationLoaded pod /plugin-assets/ bez TenantContext -> brak ERROR")
    void ensureInstallationLoaded_noError() {
        call(ASSET_URI, new PluginRuntimeSyncServiceImpl(), "ensureInstallationLoaded");

        assertThat(errorCount()).isZero();
    }

    @Test
    @DisplayName("inna metoda tej samej klasy pod /plugin-assets/ -> ERROR")
    void otherMethodSameClass_stillLogsError() {
        call(ASSET_URI, new PluginRuntimeManagerImpl(), "load");

        assertThat(errorCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("inna klasa domenowa pod /plugin-assets/ -> ERROR")
    void otherClass_stillLogsError() {
        call(ASSET_URI, new OtherDomainService(), "findActiveHandle");

        assertThat(errorCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("ścieżka spoza listy (/api/supervisor/plugins) -> ERROR nadal logowany")
    void nonPublicPath_stillLogsError() {
        call("/api/supervisor/plugins", new PluginRuntimeManagerImpl(), "findActiveHandle");

        assertThat(errorCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/plugin-assets-evil/x/index.html", "/plugin-assets", "/x/plugin-assets/a",
            "/PLUGIN-ASSETS/x/index.html", "/plugin-ui-sdk.js"})
    @DisplayName("prefiks ścisły i case-sensitive: podobne ścieżki -> ERROR")
    void lookAlikePaths_stillLogError(String uri) {
        call(uri, new PluginRuntimeManagerImpl(), "findActiveHandle");

        assertThat(errorCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("dozwolone metody istnieją, a nazwy klas zgadzają się ze stałymi aspektu")
    void allowedTargets_existAndMatchAspectConstants() throws Exception {
        Class<?> manager = Class.forName("com.contactcenter.domain.plugin.runtime.PluginRuntimeManagerImpl");
        Class<?> sync = Class.forName("com.contactcenter.domain.plugin.runtime.PluginRuntimeSyncServiceImpl");

        assertThat(manager.getSimpleName()).isEqualTo(CrossTenantAspect.RUNTIME_MANAGER_CLASS);
        assertThat(sync.getSimpleName()).isEqualTo(CrossTenantAspect.RUNTIME_SYNC_CLASS);
        assertThat(manager.getDeclaredMethod(CrossTenantAspect.FIND_ACTIVE_HANDLE, UUID.class)).isNotNull();
        assertThat(sync.getDeclaredMethod(CrossTenantAspect.ENSURE_INSTALLATION_LOADED, UUID.class)).isNotNull();
    }
}
