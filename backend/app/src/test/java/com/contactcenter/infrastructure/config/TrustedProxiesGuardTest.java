package com.contactcenter.infrastructure.config;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-354 N3: prod ostrzega, gdy SERVER_TRUSTED_PROXIES nie jest ustawione (start nie jest blokowany)")
class TrustedProxiesGuardTest {

    private static java.util.List<String> warnings(String profile, String value) {
        Logger logger = (Logger) LoggerFactory.getLogger(TrustedProxiesGuard.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().setActiveProfiles(profile);
            if (value != null) {
                ctx.getEnvironment().getPropertySources().addFirst(
                        new MapPropertySource("t", Map.of(TrustedProxiesGuard.PROPERTY, value)));
            }
            ctx.register(TrustedProxiesGuard.class);
            ctx.refresh();
            return appender.list.stream().filter(e -> e.getLevel().toString().equals("WARN"))
                    .map(ILoggingEvent::getFormattedMessage).toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("prod bez zmiennej: WARN o szerokim zakresie, kontekst startuje")
    void warnsWhenMissing() {
        assertThat(warnings("prod", null)).singleElement().asString().contains("SERVER_TRUSTED_PROXIES");
        assertThat(warnings("prod", "  ")).hasSize(1);
    }

    @Test
    @DisplayName("prod z jawnym zakresem: bez ostrzeżenia")
    void silentWhenConfigured() {
        assertThat(warnings("prod", "172\\.20\\.0\\.\\d+")).isEmpty();
    }

    @Test
    @DisplayName("inny profil niż prod: strażnik nie działa")
    void inactiveOutsideProd() {
        assertThat(warnings("dev", null)).isEmpty();
    }
}
