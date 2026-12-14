package com.contactcenter.domain.contact;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
@DisplayName("ContactEventService - etap VOICEBOT z dodatkowymi metadanymi (BE-305)")
class ContactEventVoicebotStageTest {

    private final ContactEventRepository repository = mock(ContactEventRepository.class);
    private final ContactEventService service = new ContactEventServiceImpl(repository);

    private ContactEvent saved() {
        ArgumentCaptor<ContactEvent> captor = ArgumentCaptor.forClass(ContactEvent.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("BE-306 S1: blad zapisu etapu nie cytuje metadanych w logu")
    void failureDoesNotLogContent(org.springframework.boot.test.system.CapturedOutput output) {
        org.mockito.Mockito.doThrow(new IllegalStateException("failing row: tresc-rozmowy"))
                .when(repository).save(org.mockito.ArgumentMatchers.any());

        service.openVoicebot(UUID.randomUUID(), UUID.randomUUID(), null, null,
                Map.of("handoff_summary", "tresc-rozmowy"));

        assertThat(output.getAll()).contains("IllegalStateException").doesNotContain("tresc-rozmowy");
    }

    @Test
    @DisplayName("dodatkowe metadane sa scalane z danymi drzewa IVR")
    void mergesExtraMetadata() {
        UUID tree = UUID.randomUUID();

        service.openVoicebot(UUID.randomUUID(), UUID.randomUUID(), tree, "PoC",
                Map.of("bot_provider", "ELEVENLABS", "conversation_id", "conv_1"));

        ContactEvent event = saved();
        assertThat(event.getStage()).isEqualTo("VOICEBOT");
        assertThat(event.getMetadata()).containsOnly(
                entry("ivr_tree_id", tree.toString()), entry("ivr_tree_name", "PoC"),
                entry("bot_provider", "ELEVENLABS"), entry("conversation_id", "conv_1"));
    }

    @Test
    @DisplayName("wariant bez dodatkowych metadanych zapisuje to samo co dotad")
    void keepsPreviousMetadata() {
        service.openVoicebot(UUID.randomUUID(), UUID.randomUUID(), null, null);

        assertThat(saved().getMetadata()).containsOnlyKeys("ivr_tree_id", "ivr_tree_name");
    }
}
