package com.contactcenter.domain.contact;

import com.contactcenter.api.contact.dto.ContactTranscriptionResponse;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Segment;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Source;
import com.contactcenter.api.contact.dto.ContactTranscriptionResponse.Speaker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("TranscriptFormat - parsowanie contact_transcription.content (BE-313)")
class TranscriptFormatTest {

    private static final UUID ID = UUID.randomUUID();

    private static ContactTranscriptionResponse parse(String content) {
        return TranscriptFormat.toResponse(new TranscriptionRow(ID, content, "pl"));
    }

    @Test
    @DisplayName("prefiksy -> BOT/CUSTOMER, bez prefiksu w text")
    void labelledTurns() {
        ContactTranscriptionResponse response = parse("Bot: Dzień dobry\nKlient: Chcę zapytać\nBot: Słucham");

        assertThat(response.transcriptionId()).isEqualTo(ID);
        assertThat(response.source()).isEqualTo(Source.VOICEBOT);
        assertThat(response.language()).isEqualTo("pl");
        assertThat(response.segments()).containsExactly(
                new Segment(Speaker.BOT, "Dzień dobry"),
                new Segment(Speaker.CUSTOMER, "Chcę zapytać"),
                new Segment(Speaker.BOT, "Słucham"));
    }

    @Test
    @DisplayName("rozmowa może zaczynać się od klienta")
    void startsWithCustomer() {
        assertThat(parse("Klient: Halo").segments()).containsExactly(new Segment(Speaker.CUSTOMER, "Halo"));
    }

    @Test
    @DisplayName("wypowiedź wieloliniowa (także z pustą linią) pozostaje jednym segmentem")
    void multiLineTurn() {
        assertThat(parse("Bot: Opcje:\n- jeden\n\n- dwa\nKlient: Bot: to nie prefiks").segments()).containsExactly(
                new Segment(Speaker.BOT, "Opcje:\n- jeden\n\n- dwa"),
                new Segment(Speaker.CUSTOMER, "Bot: to nie prefiks"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Dzień dobry, chciałbym zapytać o fakturę.",
            "Pierwsza linia\nKlient: w środku treści",
            "Bot:bez spacji",
            " Bot: wiodąca spacja"})
    @DisplayName("treść bez prefiksu na początku -> RECORDING, jeden segment speaker=null, treść bez zmian")
    void recording(String content) {
        ContactTranscriptionResponse response = parse(content);

        assertThat(response.source()).isEqualTo(Source.RECORDING);
        assertThat(response.segments()).containsExactly(new Segment(null, content));
    }

    @Test
    @DisplayName("brak języka pozostaje null")
    void noLanguage() {
        assertThat(TranscriptFormat.toResponse(new TranscriptionRow(ID, "tekst", null)).language()).isNull();
    }
}
