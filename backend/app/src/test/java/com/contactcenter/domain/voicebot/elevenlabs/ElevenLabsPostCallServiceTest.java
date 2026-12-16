package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Post-call ElevenLabs: zapis transkryptu i metadanych (BE-307)")
class ElevenLabsPostCallServiceTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID CONTACT = UUID.randomUUID();
    private static final Instant STARTED = Instant.parse("2026-12-08T10:00:00.123456789Z");

    private final ElevenLabsBotSessionStore store = mock(ElevenLabsBotSessionStore.class);
    private final ContactService contacts = mock(ContactService.class);
    private final ContactEventService events = mock(ContactEventService.class);
    private final com.contactcenter.domain.voicebot.VoicebotSlotService slots =
            mock(com.contactcenter.domain.voicebot.VoicebotSlotService.class);
    private ElevenLabsPostCallService service;

    @BeforeEach
    void setUp() {
        service = new ElevenLabsPostCallService(store, contacts, events, new ObjectMapper(), slots);
    }

    private void session(UUID tenant, String conversationId) {
        when(store.find("tok")).thenReturn(Optional.of(
                new ElevenLabsBotSession(tenant, CONTACT, "CA1", null, conversationId)));
    }

    private void contactExists() {
        contactWithMetadata(Map.of("sip_call_id", "CA1"));
    }

    private void contactWithMetadata(Map<String, Object> channelMetadata) {
        when(contacts.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(Contact.builder()
                .contactId(CONTACT).startedAt(STARTED).channelMetadata(channelMetadata).build()));
    }

    private static byte[] event(String type, String conversationId) {
        return ("""
                {"type":"%s","event_timestamp":1,"future_field":{"x":1},"data":{
                  "conversation_id":"%s","tenant_id":"%s","contact_id":"%s",
                  "transcript":[
                    {"role":"agent","message":"Dzień dobry","new_field":true},
                    {"role":"agent","message":null,"tool_calls":[{}]},
                    {"role":"user","message":" tajny numer 123\\u0000 "}],
                  "metadata":{"call_duration_secs":42,"cost":296,"termination_reason":"end_call tool was called."},
                  "conversation_initiation_client_data":{"dynamic_variables":{
                    "cc_session_token":"tok","system__caller_id":"+48000000000"}}}}
                """).formatted(type, conversationId, UUID.randomUUID(), UUID.randomUUID())
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("zapis pod tenantem i kontaktem z sesji; bez outcome; kontekst czyszczony; transkrypt nie w logach")
    void stores(CapturedOutput output) {
        session(TENANT, "conv_1");
        contactExists();
        AtomicReference<UUID> context = new AtomicReference<>();
        when(contacts.saveTranscriptionIfAbsent(any(), any(), any(), any(), any())).thenAnswer(i -> {
            context.set(TenantContext.getTenantIdOrNull());
            return true;
        });

        service.process(event("post_call_transcription", "conv_1"));

        verify(contacts).saveTranscriptionIfAbsent(CONTACT, TENANT,
                "Bot: Dzień dobry\nKlient: tajny numer 123", "pl", Instant.parse("2026-12-08T10:00:00.123456Z"));
        verify(events).mergeVoicebotMetadataOrThrow(CONTACT, TENANT, 0, Map.of(
                "conversation_id", "conv_1", "call_duration_secs", 42, "cost", 296,
                "termination_reason", "end_call tool was called."));
        assertThat(context.get()).isEqualTo(TENANT);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
        assertThat(output.getAll()).doesNotContain("tajny numer").doesNotContain("Dzień dobry");
    }

    @Test
    @DisplayName("BE-324: sesja innego tenanta B: zapis pod TenantContext B i z tenantId B, nic pod tenantem A")
    void storesUnderTheTenantOfTheSession() {
        UUID tenantB = UUID.randomUUID();
        session(tenantB, "conv_1");
        when(contacts.findContactEntity(CONTACT, tenantB)).thenReturn(Optional.of(Contact.builder()
                .contactId(CONTACT).startedAt(STARTED).channelMetadata(Map.of("sip_call_id", "CA1")).build()));
        AtomicReference<UUID> context = new AtomicReference<>();
        when(contacts.saveTranscriptionIfAbsent(any(), any(), any(), any(), any())).thenAnswer(i -> {
            context.set(TenantContext.getTenantIdOrNull());
            return true;
        });

        service.process(event("post_call_transcription", "conv_1"));

        assertThat(context.get()).isEqualTo(tenantB);
        verify(contacts).saveTranscriptionIfAbsent(eq(CONTACT), eq(tenantB), any(), any(), any());
        verify(events).mergeVoicebotMetadataOrThrow(eq(CONTACT), eq(tenantB), anyInt(), any());
        verify(contacts, never()).findContactEntity(CONTACT, TENANT);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    private String storedTranscript(String role, String message) {
        session(TENANT, "conv_1");
        contactExists();
        byte[] body = new ObjectMapper().writeValueAsBytes(Map.of("type", "post_call_transcription", "data", Map.of(
                "conversation_id", "conv_1",
                "conversation_initiation_client_data", Map.of("dynamic_variables", Map.of("cc_session_token", "tok")),
                "transcript", List.of(Map.of("role", role, "message", message)))));

        service.process(body);

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(contacts, atMost(1)).saveTranscriptionIfAbsent(any(), any(), content.capture(), any(), any());
        return content.getAllValues().isEmpty() ? null : content.getValue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Oczywiście. To jest [slow] dane testowe i zmyślone. | Oczywiście. To jest dane testowe i zmyślone.",
            "[slow] Dzień dobry                                  | Dzień dobry",
            "Świetnie [laughs].                                  | Świetnie.",
            "Tak [clears throat], słucham [sighs]                | Tak, słucham",
            "Raz [slow] [excited] dwa                            | Raz dwa",
            "Raz[slow]dwa                                        | Raz dwa"})
    @DisplayName("znaczniki TTS znikaja z wypowiedzi bota bez podwojnych spacji")
    void stripsAudioTagsOfTheAgent(String spoken, String stored) {
        assertThat(storedTranscript("agent", spoken)).isEqualTo("Bot: " + stored);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Numer [123] i [A1]", "Kwota [zł] oraz [później]",
            "Zobacz [see the attached terms of service]", "Puste [] i [ slow ]", "Niedomkniete [slow"})
    @DisplayName("inne nawiasy zostaja")
    void keepsOtherBrackets(String spoken) {
        assertThat(storedTranscript("agent", spoken)).isEqualTo("Bot: " + spoken);
    }

    @Test
    @DisplayName("wypowiedz klienta bez zmian, takze ze znacznikiem")
    void keepsCallerTurns() {
        assertThat(storedTranscript("user", "To jest [slow] test")).isEqualTo("Klient: To jest [slow] test");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[laughs]", " [slow] [sighs] ", "[laughs]."})
    @DisplayName("wypowiedz bota z samych znacznikow wypada")
    void dropsTurnLeftEmpty(String spoken) {
        assertThat(storedTranscript("agent", spoken)).isNull();
    }

    @Test
    @DisplayName("sesja bez conversation_id (nie zapisalo sie przy rejestracji): przyjmujemy z tokenu")
    void sessionWithoutConversationId() {
        session(TENANT, null);
        contactExists();

        service.process(event("post_call_transcription", "conv_1"));

        verify(contacts).saveTranscriptionIfAbsent(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"post_call_audio", "call_initiation_failure", "cos_nowego"})
    @DisplayName("inne typy: nic nie czytamy i nie zapisujemy")
    void otherTypes(String type) {
        service.process(event(type, "conv_1"));

        verifyNoInteractions(store, contacts, events);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not json", "[]", "{}", "{\"type\":\"post_call_transcription\"}",
            "{\"type\":\"post_call_transcription\",\"data\":{\"conversation_initiation_client_data\":null}}"})
    @DisplayName("nieczytelne lub niepelne body: bez wyjatku i bez zapisu")
    void unusableBody(String body) {
        service.process(body.getBytes(StandardCharsets.UTF_8));

        verifyNoInteractions(contacts, events);
    }

    @Test
    @DisplayName("nieznana sesja lub inna rozmowa: bez zapisu (BE-324: tenant wynika z sesji)")
    void foreignConversation() {
        service.process(event("post_call_transcription", "conv_1"));
        session(TENANT, "conv_1");
        service.process(event("post_call_transcription", "conv_other"));

        verifyNoInteractions(contacts, events);
    }

    @Test
    @DisplayName("BE-326: tenant z adresu = tenant sesji: zapis; inny tenant: nic nie jest czytane ani zapisywane, WARN bez tresci")
    void expectedTenantMustOwnTheSession(CapturedOutput output) {
        session(TENANT, "conv_1");
        contactExists();

        service.process(UUID.randomUUID(), event("post_call_transcription", "conv_1"));

        verifyNoInteractions(contacts, events);
        assertThat(output.getAll()).contains("session of another tenant").doesNotContain("tajny numer");

        service.process(TENANT, event("post_call_transcription", "conv_1"));

        verify(contacts).saveTranscriptionIfAbsent(eq(CONTACT), eq(TENANT), any(), any(), any());
    }

    @Test
    @DisplayName("brak kontaktu: bez zapisu")
    void noContact() {
        session(TENANT, "conv_1");

        service.process(event("post_call_transcription", "conv_1"));

        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("kontakt zanonimizowany (anonymized_at, BE-314), także z dopisanym później channel_metadata: nic nie zapisujemy")
    void anonymisedContact() {
        session(TENANT, "conv_1");
        // A late StatusCallback or a PATCH may have filled channel_metadata again: only the marker counts.
        when(contacts.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(Contact.builder()
                .contactId(CONTACT).startedAt(STARTED).channelMetadata(Map.of("sip_call_id", "CA1"))
                .anonymizedAt(Instant.parse("2026-12-09T10:00:00Z")).build()));

        service.process(event("post_call_transcription", "conv_1"));

        verify(contacts, never()).saveTranscriptionIfAbsent(any(), any(), any(), any(), any());
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("puste channel_metadata bez anonymized_at to NIE zanonimizowany kontakt (BE-314): transkrypt zapisany")
    void emptyMetadataWithoutMarkerIsStillStored() {
        session(TENANT, "conv_1");
        contactWithMetadata(Map.of());

        service.process(event("post_call_transcription", "conv_1"));

        verify(contacts).saveTranscriptionIfAbsent(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("brak etapu VOICEBOT (merged == false): bez wyjatku, transkrypt zapisany, WARN")
    void noVoicebotStage(CapturedOutput output) {
        session(TENANT, "conv_1");
        contactExists();
        when(events.mergeVoicebotMetadataOrThrow(any(), any(), anyInt(), any())).thenReturn(false);

        service.process(event("post_call_transcription", "conv_1"));

        verify(contacts).saveTranscriptionIfAbsent(any(), any(), any(), any(), any());
        assertThat(output.getAll()).contains("no VOICEBOT stage");
    }

    @Test
    @DisplayName("blad zapisu metadanych: wyjatek (ponowienie), kontekst wyczyszczony")
    void metadataFailure() {
        session(TENANT, "conv_1");
        contactExists();
        when(events.mergeVoicebotMetadataOrThrow(any(), any(), anyInt(), any())).thenThrow(new IllegalStateException("db"));

        assertThatThrownBy(() -> service.process(event("post_call_transcription", "conv_1")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
    }

    @Test
    @DisplayName("blad zapisu: wyjatek (ponowienie), kontekst tenanta wyczyszczony")
    void storageFailure() {
        session(TENANT, "conv_1");
        contactExists();
        when(contacts.saveTranscriptionIfAbsent(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db"));

        assertThatThrownBy(() -> service.process(event("post_call_transcription", "conv_1")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.getTenantIdOrNull()).isNull();
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("BE-328: post-call zwalnia slot tenanta sesji (zabezpieczenie bez stream-end), takze gdy zapis rzuca (redelivery)")
    void releasesTheSlot() {
        session(TENANT, "conv_1");
        contactExists();
        service.process(event("post_call_transcription", "conv_1"));
        org.mockito.Mockito.verify(slots).release(TENANT, "CA1");

        when(contacts.findContactEntity(CONTACT, TENANT)).thenThrow(new IllegalStateException("db down"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.process(event("post_call_transcription", "conv_1")))
                .isInstanceOf(IllegalStateException.class);
        org.mockito.Mockito.verify(slots, org.mockito.Mockito.times(2)).release(TENANT, "CA1");
    }

    @Test
    @DisplayName("BE-328: nieznana sesja, inny tenant z adresu i inny typ zdarzenia nie zwalniaja niczego")
    void ignoredDeliveriesReleaseNothing() {
        service.process(event("post_call_transcription", "conv_1"));
        service.process(event("post_call_audio", "conv_1"));
        session(UUID.randomUUID(), "conv_1");
        service.process(TENANT, event("post_call_transcription", "conv_1"));

        org.mockito.Mockito.verifyNoInteractions(slots);
    }
}
