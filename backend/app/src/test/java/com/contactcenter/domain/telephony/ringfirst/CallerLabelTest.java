package com.contactcenter.domain.telephony.ringfirst;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("CallerLabel - maskowanie numeru i etykieta połączenia (BE-356, Q-4)")
class CallerLabelTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "+15550100123,    ••• ••• 123",
            "+48 123 456 789, ••• ••• 789",
            "0048123456789,   ••• ••• 789",
            "(555) 010-0456,  ••• ••• 456",
            "1234,            ••• ••• 234"
    })
    @DisplayName("zostają tylko 3 ostatnie cyfry")
    void keepsOnlyLastThreeDigits(String number, String expected) {
        assertThat(CallerLabel.maskNumber(number)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "abc", "+1", "123", "+15"})
    @DisplayName("brak numeru lub numer za krótki, żeby go pokazać: w całości zamaskowany")
    void shortOrMissingNumberIsFullyMasked(String number) {
        assertThat(CallerLabel.maskNumber(number)).isEqualTo("•••");
    }

    @Test
    @DisplayName("maska nigdy nie zawiera pełnego numeru ani jego początku")
    void neverContainsTheFullNumber() {
        String masked = CallerLabel.maskNumber("+15550100123");

        assertThat(masked).doesNotContain("1555").doesNotContain("0100").doesNotContain("+");
        assertThat(masked.replaceAll("[^0-9]", "")).hasSize(3);
    }

    @Test
    @DisplayName("etykieta: nazwa kolejki + zamaskowany numer")
    void labelIsQueueAndMaskedNumber() {
        assertThat(CallerLabel.label("Sprzedaż", "+15550100789")).isEqualTo("Sprzedaż · ••• ••• 789");
    }

    @Test
    @DisplayName("brak nazwy kolejki: sam zamaskowany numer")
    void labelWithoutQueueName() {
        assertThat(CallerLabel.label(null, "+15550100789")).isEqualTo("••• ••• 789");
        assertThat(CallerLabel.label("   ", "+15550100789")).isEqualTo("••• ••• 789");
    }

    @Test
    @DisplayName("nazwa kolejki jest skracana i oczyszczana ze znaków sterujących")
    void queueNameIsSanitized() {
        String longName = "K".repeat(100);
        String label = CallerLabel.label(" Linia\n\tpremium " + longName, "+15550100789");

        assertThat(label).doesNotContain("\n").doesNotContain("\t");
        assertThat(label).startsWith("Linia premium ");
        assertThat(label.length()).isLessThanOrEqualTo(CallerLabel.MAX_QUEUE_NAME + " · ••• ••• 789".length());
    }
}
