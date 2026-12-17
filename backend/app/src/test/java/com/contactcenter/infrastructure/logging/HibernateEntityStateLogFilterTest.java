package com.contactcenter.infrastructure.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.spi.FilterReply;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("HibernateEntityStateLogFilter.decide (BE-334)")
class HibernateEntityStateLogFilterTest {

    private final LoggerContext context = new LoggerContext();
    private final HibernateEntityStateLogFilter filter = new HibernateEntityStateLogFilter();

    private FilterReply decide(String loggerName, Level level) {
        Logger logger = context.getLogger(loggerName);
        return filter.decide(null, logger, level, "msg", null, null);
    }

    @Test
    @DisplayName("INFO, WARN and ERROR from the protected logger are neutral")
    void infoAndAboveNeutral() {
        assertThat(decide("org.hibernate.orm.core", Level.INFO)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.hibernate.orm.core", Level.WARN)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.hibernate.orm.core", Level.ERROR)).isEqualTo(FilterReply.NEUTRAL);
    }

    @Test
    @DisplayName("DEBUG, TRACE and ALL from the protected logger are denied")
    void belowInfoDenied() {
        assertThat(decide("org.hibernate.orm.core", Level.DEBUG)).isEqualTo(FilterReply.DENY);
        assertThat(decide("org.hibernate.orm.core", Level.TRACE)).isEqualTo(FilterReply.DENY);
        assertThat(decide("org.hibernate.orm.core", Level.ALL)).isEqualTo(FilterReply.DENY);
    }

    @Test
    @DisplayName("a child logger of the protected logger is denied")
    void childLoggerDenied() {
        assertThat(decide("org.hibernate.orm.core.child", Level.DEBUG)).isEqualTo(FilterReply.DENY);
    }

    @Test
    @DisplayName("look-alike names and other Hibernate loggers (SQL, bind) are neutral")
    void otherLoggersNeutral() {
        assertThat(decide("org.hibernate.orm.coreX", Level.DEBUG)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.hibernate.orm", Level.DEBUG)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.hibernate.SQL", Level.DEBUG)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.hibernate.orm.jdbc.bind", Level.TRACE)).isEqualTo(FilterReply.NEUTRAL);
    }

    @Test
    @DisplayName("a null level is neutral (no NPE)")
    void nullLevelNeutral() {
        assertThat(decide("org.hibernate.orm.core", null)).isEqualTo(FilterReply.NEUTRAL);
    }
}
