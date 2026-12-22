package com.contactcenter.domain.email;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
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
    @DisplayName("domyslne limity 10/30/30 s i domyslne stale-after 5 min: start dozwolony")
    void defaultsAreValid() {
        assertThat(SmtpTimeouts.defaults().sum()).isEqualTo(Duration.ofSeconds(70));
        assertThatCode(() -> new SmtpTimeoutsValidator(SmtpTimeouts.defaults(), Duration.ofMinutes(5)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("stale-after rowne sumie lub mniejsze: aplikacja nie startuje, komunikat nazywa wlasciwosci i sume")
    void staleAfterNotGreaterThanSumFails() {
        SmtpTimeouts t = timeouts(10, 30, 30);
        for (Duration staleAfter : new Duration[]{Duration.ofSeconds(70), Duration.ofSeconds(69), Duration.ZERO}) {
            assertThatThrownBy(() -> new SmtpTimeoutsValidator(t, staleAfter))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("idempotency.stale-after")
                    .hasMessageContaining("email.smtp.connect-timeout")
                    .hasMessageContaining("PT1M10S");
        }
    }

    @Test
    @DisplayName("stale-after o sekunde wieksze od sumy: dozwolone")
    void justAboveSumIsValid() {
        assertThatCode(() -> new SmtpTimeoutsValidator(timeouts(10, 30, 30), Duration.ofSeconds(71)))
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
    @DisplayName("applyTo ustawia connection/read/write timeout w ms dla smtp i smtps")
    void applyToSetsAllKeys() {
        Properties props = new Properties();
        timeouts(10, 30, 20).applyTo(props);

        for (String protocol : new String[]{"smtp", "smtps"}) {
            assertThat(props.getProperty("mail." + protocol + ".connectiontimeout")).isEqualTo("10000");
            assertThat(props.getProperty("mail." + protocol + ".timeout")).isEqualTo("30000");
            assertThat(props.getProperty("mail." + protocol + ".writetimeout")).isEqualTo("20000");
        }
    }
}
