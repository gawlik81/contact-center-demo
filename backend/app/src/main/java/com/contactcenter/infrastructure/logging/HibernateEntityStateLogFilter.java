package com.contactcenter.infrastructure.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import org.slf4j.Marker;

/**
 * Keeps decrypted entity state out of the logs when Hibernate runs at DEBUG/TRACE (BE-334).
 *
 * <p>Hibernate 7.2 prints whole entities ({@code EntityPrinter.logEntities}, called from
 * {@code AbstractFlushingEventListener}) on {@code org.hibernate.orm.core} at DEBUG, using the entity attribute
 * values - i.e. after {@code EncryptedStringConverter} decrypted them (voicebot {@code apiKey}/{@code webhookSecret},
 * Twilio/AI tokens, ...). Verified against hibernate-core 7.2.25: this is the only Hibernate logger that emitted a
 * secret in a save/load/update round trip with {@code org.hibernate} at TRACE; {@code org.hibernate.SQL} prints SQL text only. {@code org.hibernate.orm.jdbc.bind} (TRACE) logs bound values:
 * for converter fields (encrypted columns, incl. {@code app_user.mfa_secret} since BE-375, whose attribute is also
 * the stored value) that is ciphertext, but
 * plain columns ({@code password_hash}, refresh token hash) are bound as raw values and are NOT covered by this filter.
 *
 * <p>Why a {@link TurboFilter} instead of a {@code <logger level="INFO">} entry in {@code logback-spring.xml}: Spring
 * Boot applies {@code logging.level.*} (including the {@code LOGGING_LEVEL_ORG_HIBERNATE} environment variable) to the
 * live loggers AFTER the XML is read, so a level pinned in XML is silently overridden. A turbo filter runs before any
 * level check and ignores configured levels, so no property can re-enable the output.
 *
 * <p>Fail-closed on purpose: everything below INFO from the listed loggers is denied, not only messages that look like
 * entity dumps, because matching on message text would let a changed Hibernate format leak again. WARN and above
 * from these loggers is untouched. Loses some {@code org.hibernate.orm.core} DEBUG noise, never SQL logging.
 */
public class HibernateEntityStateLogFilter extends TurboFilter {

    /** Loggers (and their children) that may print entity state. Extend when a new leaking logger is verified. */
    static final String[] PROTECTED_LOGGERS = {"org.hibernate.orm.core"};

    /** Same names with the trailing dot, precomputed: the filter runs on every logging call. */
    private static final String[] PROTECTED_PREFIXES = java.util.Arrays.stream(PROTECTED_LOGGERS)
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
