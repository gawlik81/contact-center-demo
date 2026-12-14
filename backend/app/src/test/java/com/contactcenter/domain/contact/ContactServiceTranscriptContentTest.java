package com.contactcenter.domain.contact;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** BE-339: the text read for the AI summary covers every bot conversation of the call. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("BE-339: ContactServiceImpl.findTranscriptionContent")
class ContactServiceTranscriptContentTest {

    private static final UUID CONTACT = UUID.randomUUID();
    private static final UUID TENANT = UUID.randomUUID();

    @Mock private ContactTranscriptionRepository transcriptions;
    @InjectMocks private ContactServiceImpl service;

    private static TranscriptionRow row(String content) {
        return new TranscriptionRow(UUID.randomUUID(), content, "pl");
    }

    @Test
    @DisplayName("kilka rozmow z botem: wszystkie, po kolei, powtorzona raz")
    void allBotTranscripts() {
        when(transcriptions.findContentByContactId(CONTACT, TENANT))
                .thenReturn(Optional.of("Bot: Witam ponownie\nKlient: Zwrot"));
        when(transcriptions.findAllByContactId(CONTACT, TENANT)).thenReturn(List.of(
                row("Bot: Dzien dobry\nKlient: Faktura"), row("Bot: Dzien dobry\nKlient: Faktura"),
                row("Bot: Witam ponownie\nKlient: Zwrot")));

        assertThat(service.findTranscriptionContent(CONTACT, TENANT)).contains(
                "Bot: Dzien dobry\nKlient: Faktura" + ContactServiceImpl.BOT_TRANSCRIPT_SEPARATOR
                        + "Bot: Witam ponownie\nKlient: Zwrot");
    }

    @Test
    @DisplayName("najnowsza jest transkrypcja nagrania: czytana tak jak dotad, sama")
    void recordingWins() {
        when(transcriptions.findContentByContactId(CONTACT, TENANT)).thenReturn(Optional.of("Rozmowa z konsultantem"));

        assertThat(service.findTranscriptionContent(CONTACT, TENANT)).contains("Rozmowa z konsultantem");
        verify(transcriptions, never()).findAllByContactId(any(), any());
    }

    @Test
    @DisplayName("brak transkrypcji: pusty wynik")
    void none() {
        when(transcriptions.findContentByContactId(CONTACT, TENANT)).thenReturn(Optional.empty());
        assertThat(service.findTranscriptionContent(CONTACT, TENANT)).isEmpty();
    }
}
