package com.contactcenter.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.infrastructure.logging.HibernateEntityStateLogFilter;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test harness for BE-334: captures everything that reaches the root logger of the (JVM-wide, shared) logback context
 * and guarantees the context is left exactly as found.
 *
 * <p>The shared context may already hold the production {@link HibernateEntityStateLogFilter} (any earlier
 * {@code @SpringBootTest} loads {@code logback-spring.xml} into it and the XML stays for later tests in the same JVM),
 * so the constructor removes every instance first; {@link #close()} restores the exact previous turbo filter list and
 * the exact previous logger levels (including {@code null} = inherited).
 */
public final class HibernateLogCapture implements AutoCloseable {

    private static final String[] TOUCHED_LOGGERS = {
            Logger.ROOT_LOGGER_NAME, "org.hibernate", "org.hibernate.orm.core", "org.hibernate.SQL", "org.hibernate.orm.jdbc.bind"};

    private final LoggerContext liveContext = (LoggerContext) LoggerFactory.getILoggerFactory();
    private final Logger root = liveContext.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final List<TurboFilter> originalTurboFilters = new ArrayList<>(liveContext.getTurboFilterList());
    private final Map<String, Level> originalLevels = new LinkedHashMap<>();
    private LoggerContext scratchContext;
    private Path scratchLogDir;

    public HibernateLogCapture() {
        for (String name : TOUCHED_LOGGERS) {
            originalLevels.put(name, liveContext.getLogger(name).getLevel());
        }
        // Known baseline independent of earlier Spring contexts in the JVM (application-dev.yml leaves
        // org.hibernate.orm.jdbc.bind explicitly at TRACE, which would log plain-column values): children inherit
        // from org.hibernate unless a test sets them; bind is pinned to INFO unless a test raises it.
        // Library DEBUG output (e.g. Spring JDBC/ORM) is captured too, whatever the JVM's logging config is.
        root.setLevel(Level.DEBUG);
        liveContext.getLogger("org.hibernate").setLevel(Level.INFO);
        liveContext.getLogger("org.hibernate.orm.core").setLevel(null);
        liveContext.getLogger("org.hibernate.SQL").setLevel(null);
        liveContext.getLogger("org.hibernate.orm.jdbc.bind").setLevel(Level.INFO);
        liveContext.getTurboFilterList().removeIf(f -> f instanceof HibernateEntityStateLogFilter);
        appender.start();
        root.addAppender(appender);
    }

    /** Sets a level and remembers the logger's previous level so {@link #close()} restores it. */
    public void setLevel(String loggerName, Level level) {
        originalLevels.putIfAbsent(loggerName, liveContext.getLogger(loggerName).getLevel());
        liveContext.getLogger(loggerName).setLevel(level);
    }

    public List<ILoggingEvent> events() {
        return new ArrayList<>(appender.list);
    }

    public boolean anyMessageContains(String text) {
        return events().stream().anyMatch(e -> e.getFormattedMessage().contains(text));
    }

    /**
     * Loads the REAL {@code logback-spring.xml} through Joran into a scratch context (so a missing/misspelled
     * {@code <turboFilter>} fails here), and registers the filter instance built from it in the live context.
     * Spring-only tags ({@code springProperty}) are skipped by plain Joran; their variables fall back to defaults.
     */
    public HibernateEntityStateLogFilter installProductionFilter() {
        HibernateEntityStateLogFilter fromXml = productionFilterFromXml();
        liveContext.addTurboFilter(fromXml);
        return fromXml;
    }

    public HibernateEntityStateLogFilter productionFilterFromXml() {
        if (scratchContext != null) {
            throw new IllegalStateException("productionFilterFromXml() may be called once per capture");
        }
        try {
            scratchLogDir = Files.createTempDirectory("be334-logs");
            scratchContext = new LoggerContext();
            scratchContext.putProperty("LOG_PATH", scratchLogDir.toString());
            JoranConfigurator configurator = new JoranConfigurator();
            configurator.setContext(scratchContext);
            try (InputStream xml = HibernateLogCapture.class.getResourceAsStream("/logback-spring.xml")) {
                configurator.doConfigure(xml);
            }
            return scratchContext.getTurboFilterList().stream()
                    .filter(HibernateEntityStateLogFilter.class::isInstance)
                    .map(HibernateEntityStateLogFilter.class::cast)
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("logback-spring.xml does not register HibernateEntityStateLogFilter"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        try {
            root.detachAppender(appender);
            appender.stop();
        } finally {
            try {
                liveContext.getTurboFilterList().clear();
                liveContext.getTurboFilterList().addAll(originalTurboFilters);
                originalLevels.forEach((name, level) -> liveContext.getLogger(name).setLevel(level));
            } finally {
                try {
                    if (scratchContext != null) {
                        scratchContext.stop();
                    }
                } finally {
                    deleteScratchDir();
                }
            }
        }
    }

    private void deleteScratchDir() {
        if (scratchLogDir == null) {
            return;
        }
        try (var files = Files.walk(scratchLogDir)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // best-effort cleanup of a temp dir
        }
    }
}
