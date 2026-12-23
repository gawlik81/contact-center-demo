package com.contactcenter.infrastructure.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.spi.FilterReply;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("HttpWireLogFilter.decide (BE-351, secret w ciele zadania do Twilio)")
class HttpWireLogFilterTest {

    private final LoggerContext context = new LoggerContext();
    private final HttpWireLogFilter filter = new HttpWireLogFilter();

    private FilterReply decide(String loggerName, Level level) {
        Logger logger = context.getLogger(loggerName);
        return filter.decide(null, logger, level, "msg", null, null);
    }

    @Test
    @DisplayName("DEBUG/TRACE z loggerow wire i headers (oba pokolenia Apache) sa odrzucane")
    void wireAndHeadersDeniedBelowInfo() {
        for (String name : HttpWireLogFilter.PROTECTED_LOGGERS) {
            assertThat(decide(name, Level.DEBUG)).as(name).isEqualTo(FilterReply.DENY);
            assertThat(decide(name, Level.TRACE)).as(name).isEqualTo(FilterReply.DENY);
            assertThat(decide(name + ".child", Level.DEBUG)).as(name).isEqualTo(FilterReply.DENY);
        }
    }

    @Test
    @DisplayName("INFO i wyzej oraz inne loggery (Twilio, apache impl) sa neutralne")
    void restNeutral() {
        assertThat(decide("org.apache.hc.client5.http.wire", Level.WARN)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.apache.hc.client5.http.wire", Level.INFO)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.apache.hc.client5.http.impl.classic", Level.DEBUG)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.apache.hc.client5.http.wireX", Level.DEBUG)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("com.twilio.http.TwilioRestClient", Level.DEBUG)).isEqualTo(FilterReply.NEUTRAL);
        assertThat(decide("org.apache.hc.client5.http.wire", null)).isEqualTo(FilterReply.NEUTRAL);
    }

    @Test
    @DisplayName("filtr jest zarejestrowany w logback-spring.xml (nie wystarczy sama klasa)")
    void registeredInLogbackConfiguration() throws IOException {
        Path xml = Path.of("src/main/resources/logback-spring.xml");
        assertThat(Files.readString(xml))
                .contains("<turboFilter class=\"com.contactcenter.infrastructure.logging.HttpWireLogFilter\"/>");
    }
}
