package com.contactcenter.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

/** BE-469: captures everything the application logs, including throwable chains, to assert a number is absent. */
public final class PhoneLeakCapture implements AutoCloseable {

    /** Fictitious number (555-01xx range). */
    public static final String NUMBER = "+12025550143";
    /** The part that must not survive masking or scrubbing. */
    public static final String DIGITS = "2025550";

    private final Logger logger = (Logger) LoggerFactory.getLogger("com.contactcenter");
    private final Level previousLevel = logger.getLevel();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    public PhoneLeakCapture() {
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
    }

    public String text() {
        StringBuilder out = new StringBuilder();
        for (ILoggingEvent event : java.util.List.copyOf(appender.list)) {
            out.append(event.getFormattedMessage()).append('\n');
            append(out, event.getThrowableProxy());
        }
        return out.toString();
    }

    private static void append(StringBuilder out, IThrowableProxy proxy) {
        if (proxy == null) {
            return;
        }
        out.append(proxy.getClassName()).append(": ").append(proxy.getMessage()).append('\n');
        append(out, proxy.getCause());
        for (IThrowableProxy suppressed : proxy.getSuppressed()) {
            append(out, suppressed);
        }
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
        appender.stop();
    }
}
