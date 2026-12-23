package com.contactcenter.infrastructure.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import org.slf4j.Marker;

import java.util.Arrays;

/**
 * Keeps HTTP wire dumps out of the logs (BE-351 review, item 5).
 *
 * <p>The FCM service-account JSON is sent to Twilio as the {@code Secret} form field of a POST. The Twilio SDK itself
 * does not log request bodies (verified in twilio 10.9.1: {@code TwilioRestClient.logRequest} prints method, URL, query
 * and non-authorization header parameters at DEBUG), but the underlying Apache HTTP clients print the complete request
 * and response, bodies included, on their {@code wire} loggers at DEBUG/TRACE, and {@code headers} loggers print the
 * Authorization header. Both Apache generations are covered because the one in use depends on the SDK version.
 *
 * <p>Why a {@link TurboFilter} and not a level in {@code application.yml}/{@code logback-spring.xml}: the actuator
 * {@code loggers} endpoint (exposed outside prod) and {@code logging.level.*}/environment variables change the live
 * level at runtime, so a pinned level can be switched back on by anyone who reaches it. A turbo filter runs before the
 * level check and ignores configured levels (same approach as {@link HibernateEntityStateLogFilter}, BE-334).
 *
 * <p>Fail-closed: everything below INFO from these loggers (and their children) is denied; WARN and above is untouched.
 */
public class HttpWireLogFilter extends TurboFilter {

    /** Loggers (and children) that print raw HTTP traffic. Extend when another leaking logger is verified. */
    static final String[] PROTECTED_LOGGERS = {
            "org.apache.hc.client5.http.wire",
            "org.apache.hc.client5.http.headers",
            "org.apache.hc.core5.http.wire",
            "org.apache.hc.core5.http.headers",
            "org.apache.http.wire",
            "org.apache.http.headers"
    };

    private static final String[] PROTECTED_PREFIXES = Arrays.stream(PROTECTED_LOGGERS)
            .map(n -> n + ".").toArray(String[]::new);

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable t) {
        if (level == null || level.isGreaterOrEqual(Level.INFO)) {
            return FilterReply.NEUTRAL;
        }
        String name = logger.getName();
        for (int i = 0; i < PROTECTED_LOGGERS.length; i++) {
            if (name.equals(PROTECTED_LOGGERS[i]) || name.startsWith(PROTECTED_PREFIXES[i])) {
                return FilterReply.DENY;
            }
        }
        return FilterReply.NEUTRAL;
    }
}
