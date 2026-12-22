package com.contactcenter.domain.email;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.time.Duration;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Limity czasu SMTP: konfiguracja i inwariant ze stale-after (BE-401)")
class SmtpTimeoutsValidatorTest {

    private static SmtpTimeouts timeouts(long connectS, long readS, long writeS) {
        return new SmtpTimeouts(Duration.ofSeconds(connectS), Duration.ofSeconds(readS), Duration.ofSeconds(writeS));
    }

    @Test
    @DisplayName("domyslne limity 10/15/30 s (budzet 10 + 12 x 15 + 30 = 220 s) i stale-after 5 min: start dozwolony")
    void defaultsAreValid() {
        assertThat(SmtpTimeouts.defaults().sum()).isEqualTo(Duration.ofSeconds(220));
        assertThatCode(() -> new SmtpTimeoutsValidator(SmtpTimeouts.defaults(), Duration.ofMinutes(5)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("stale-after rowne sumie lub mniejsze: aplikacja nie startuje, komunikat nazywa wlasciwosci i sume")
    void staleAfterNotGreaterThanSumFails() {
        SmtpTimeouts t = timeouts(10, 15, 30);
        for (Duration staleAfter : new Duration[]{Duration.ofSeconds(220), Duration.ofSeconds(219), Duration.ZERO}) {
            assertThatThrownBy(() -> new SmtpTimeoutsValidator(t, staleAfter))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("idempotency.stale-after")
                    .hasMessageContaining("email.smtp.connect-timeout")
                    .hasMessageContaining("PT3M40S");
        }
    }

    @Test
    @DisplayName("stale-after o sekunde wieksze od sumy: dozwolone")
    void justAboveSumIsValid() {
        assertThatCode(() -> new SmtpTimeoutsValidator(timeouts(10, 15, 30), Duration.ofSeconds(221)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("podniesione limity wymagaja podniesienia stale-after")
    void raisedTimeoutsBreakDefaultStaleAfter() {
        assertThatThrownBy(() -> new SmtpTimeoutsValidator(timeouts(60, 120, 120), Duration.ofMinutes(5)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("limity zerowe, ujemne, brakujace lub poza zakresem int ms: odrzucone przy starcie")
    void invalidTimeoutsRejected() {
        for (Duration bad : new Duration[]{Duration.ZERO, Duration.ofSeconds(-1), null, Duration.ofDays(30)}) {
            assertThatThrownBy(() -> new SmtpTimeouts(bad, Duration.ofSeconds(30), Duration.ofSeconds(30)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("email.smtp.connect-timeout");
            assertThatThrownBy(() -> new SmtpTimeouts(Duration.ofSeconds(1), bad, Duration.ofSeconds(30)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("email.smtp.read-timeout");
            assertThatThrownBy(() -> new SmtpTimeouts(Duration.ofSeconds(1), Duration.ofSeconds(30), bad))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("email.smtp.write-timeout");
        }
    }

    @Test
    @DisplayName("applyTo ustawia connection/read/write timeout w ms oraz quitwait=false dla smtp i smtps")
    void applyToSetsAllKeys() {
        Properties props = new Properties();
        timeouts(10, 30, 20).applyTo(props);

        for (String protocol : new String[]{"smtp", "smtps"}) {
            assertThat(props.getProperty("mail." + protocol + ".connectiontimeout")).isEqualTo("10000");
            assertThat(props.getProperty("mail." + protocol + ".timeout")).isEqualTo("30000");
            assertThat(props.getProperty("mail." + protocol + ".writetimeout")).isEqualTo("20000");
            assertThat(props.getProperty("mail." + protocol + ".quitwait")).isEqualTo("false");
        }
    }

    @Test
    @DisplayName("rzeczywiste domyslne wartosci z application.yml (bez zmiennych srodowiskowych) przechodza walidator")
    void applicationYmlDefaultsPassValidator() throws Exception {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        sources.forEach(env.getPropertySources()::addLast);

        SmtpTimeouts timeouts = new SmtpTimeouts(
                Duration.parse(env.getRequiredProperty("email.smtp.connect-timeout")),
                Duration.parse(env.getRequiredProperty("email.smtp.read-timeout")),
                Duration.parse(env.getRequiredProperty("email.smtp.write-timeout")));
        Duration staleAfter = Duration.parse(env.getRequiredProperty("idempotency.stale-after"));

        assertThat(timeouts.readTimeout()).isEqualTo(Duration.ofSeconds(15));
        assertThatCode(() -> new SmtpTimeoutsValidator(timeouts, staleAfter)).doesNotThrowAnyException();
    }
}
