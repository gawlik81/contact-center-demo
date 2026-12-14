package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.Fallback;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackReason;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import com.contactcenter.domain.voicebot.VoicebotConfigProvider;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@DisplayName("ElevenLabs - koniec strumienia bota (BE-308)")
@ExtendWith(OutputCaptureExtension.class)
class ElevenLabsStreamEndServiceTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";
    private static final String BASE = "https://cc.example.com";
    private static final String WAIT = "<Response><Dial/></Response>";

    private final ElevenLabsBotSessionStore sessions = mock(ElevenLabsBotSessionStore.class);
    private final ElevenLabsClient client = mock(ElevenLabsClient.class);
    private final ElevenLabsEscalationService escalation = mock(ElevenLabsEscalationService.class);
    private final ElevenLabsBotSession session =
            new ElevenLabsBotSession(TENANT, UUID.randomUUID(), CALL, UUID.randomUUID(), "conv_1");
    private final ElevenLabsHandoffStore handoffs = mock(ElevenLabsHandoffStore.class);
    private final com.contactcenter.domain.voicebot.VoicebotSlotService slots =
            mock(com.contactcenter.domain.voicebot.VoicebotSlotService.class);
    private ElevenLabsStreamEndService service;

    @BeforeEach
    void setUp() {
        service = new ElevenLabsStreamEndService(PocBridgeFixtures.provider(TENANT), sessions, client, escalation, handoffs, slots, BASE + "/");
        when(sessions.findByCall(CALL)).thenReturn(Optional.of(session));
        fallback(FallbackStatus.QUEUED, WAIT);
    }

    private void fallback(FallbackStatus status, String twiml) {
        when(escalation.fallbackToQueue(any(), any())).thenReturn(new Fallback(status, twiml));
    }

    private void conversation(boolean endedByAgent, boolean finished) {
        when(client.fetchConversation(any(), eq("conv_1")))
                .thenReturn(new ElevenLabsClient.Conversation(finished ? "done" : "processing", endedByAgent, ""));
    }

    @Test
    @DisplayName("agent sam zakonczyl rozmowe (end_call): rozlaczenie bez kolejki")
    void normalEnd() {
        conversation(true, false);

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(ElevenLabsStreamEndService.HANGUP_TWIML);
        verify(escalation).completeEndedByBot(session);
        verify(escalation).discardBotData(session.contactId(), 0);
        verifyNoMoreInteractions(escalation);
    }

    @Test
    @DisplayName("zakonczona rozmowa bez end_call: kolejka")
    void droppedStream() {
        conversation(false, true);

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(WAIT);
        verify(escalation).fallbackToQueue(session, FallbackReason.STREAM_DROPPED);
    }

    @Test
    @DisplayName("nie da sie odczytac rozmowy: kolejka od razu")
    void unreadableConversation() {
        when(client.fetchConversation(any(), eq("conv_1"))).thenThrow(new ElevenLabsException("get-conversation timed out"));

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(WAIT);
    }

    @Test
    @DisplayName("rozmowa jeszcze niezamknieta: ponowne odczyty co 1 s w oknie czasu, potem kolejka")
    void rechecksUnfinishedConversation() {
        conversation(false, false);

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).contains("<Pause length=\"1\"/>").contains(BASE
                + "/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + TENANT + "&amp;attempt=1&amp;since=");
        long fourSecondsAgo = System.currentTimeMillis() - 4_000;
        assertThat(service.twimlAfterStream(TENANT, CALL, 3, fourSecondsAgo, false))
                .contains("attempt=4&amp;since=" + fourSecondsAgo);
        verifyNoInteractions(escalation);

        long windowPassed = System.currentTimeMillis() - ElevenLabsStreamEndService.RECHECK_WINDOW.toMillis();
        assertThat(service.twimlAfterStream(TENANT, CALL, 3, windowPassed, false)).isEqualTo(WAIT);
        assertThat(service.twimlAfterStream(TENANT, CALL, ElevenLabsStreamEndService.MAX_RECHECKS,
                System.currentTimeMillis(), false)).isEqualTo(WAIT);
    }

    @Test
    @DisplayName("powod end_call w stanie processing: rozlaczenie od razu; po prosbie o eskalacje kolejka")
    void endCallReasonWhileProcessing() {
        when(client.fetchConversation(any(), eq("conv_1"))).thenReturn(
                new ElevenLabsClient.Conversation("processing", false, "end_call tool was called."));
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(ElevenLabsStreamEndService.HANGUP_TWIML);
        verify(escalation).completeEndedByBot(session);
        verify(escalation).discardBotData(session.contactId(), 0);
        verifyNoMoreInteractions(escalation);

        when(handoffs.isRequested(session.contactId(), 0)).thenReturn(true);
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(WAIT);
    }

    @Test
    @DisplayName("blokada zajeta: ponowienie za chwile; brak kolejki: przeprosiny")
    void busyAndUnavailable() {
        conversation(false, true);
        fallback(FallbackStatus.BUSY, WAIT);
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).contains("<Pause length=\"2\"/>").contains("<Redirect");

        fallback(FallbackStatus.UNAVAILABLE, null);
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);
    }

    @Test
    @DisplayName("nieznane polaczenie lub sesja innego tenanta: przeprosiny, bez kolejki i ponowienia")
    void unknownCall() {
        when(sessions.findByCall(CALL)).thenReturn(Optional.empty());
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);

        when(sessions.findByCall(CALL)).thenReturn(Optional.of(
                new ElevenLabsBotSession(UUID.randomUUID(), UUID.randomUUID(), CALL, null, "conv_1")));
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);
        verifyNoInteractions(client, escalation);
    }

    @Test
    @DisplayName("poproszono o eskalacje: kolejka mimo end_call, bez pytania ElevenLabs")
    void escalationRequestedBeatsEndCall() {
        conversation(true, true);
        when(handoffs.isRequested(session.contactId(), 0)).thenReturn(true);

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(WAIT);

        verify(escalation).fallbackToQueue(session, FallbackReason.ESCALATION_REQUESTED);
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("bez conversation_id (ponowienie po nieudanym register-call): kolejka bez odczytu")
    void withoutConversation() {
        ElevenLabsBotSession unregistered =
                new ElevenLabsBotSession(TENANT, UUID.randomUUID(), CALL, null, null);
        when(sessions.findByCall(CALL)).thenReturn(Optional.of(unregistered));

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, true)).isEqualTo(WAIT);

        verify(escalation).fallbackToQueue(unregistered, FallbackReason.BOT_UNAVAILABLE);
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("blad Redis: jedno ponowienie przez Redirect, potem przeprosiny")
    void redisErrorRetriedOnce() {
        when(sessions.findByCall(CALL)).thenThrow(new IllegalStateException("redis down"));

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).contains("<Redirect")
                .contains("?tenantId=" + TENANT + "&amp;attempt=0&amp;since=").contains("&amp;retried=true");
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, true)).isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);
    }

    @Test
    @DisplayName("blad Redis/DB przy kolejkowaniu: jedno ponowienie, potem przeprosiny")
    void queueingErrorRetriedOnce() {
        conversation(false, true);
        fallback(FallbackStatus.ERROR, null);

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).contains("retried=true");
        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, true)).isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);
    }

    @Test
    @DisplayName("jedna linia logu na decyzje: status, end_call, numer proby")
    void logsWhatWasRead(CapturedOutput output) {
        conversation(false, false);
        service.twimlAfterStream(TENANT, CALL, 1, 0, false);

        assertThat(output.getOut().lines().filter(line -> line.contains("Stream end:"))).singleElement().asString()
                .contains("decision=RECHECK", "status=processing", "endCall=false", "terminationReason=\"\"",
                        "attempt=1", "handoffDone=false")
                .doesNotContain("conv_1");
    }

    @Test
    @DisplayName("BE-324: konfiguracja wylaczona po starcie rozmowy: stream-end nadal czyta rozmowe jej kluczem")
    void disabledConfigStillFinishesTheCall() {
        VoicebotRuntimeConfig disabled = PocBridgeFixtures.config(TENANT, "agent_1", "key-of-tenant", false);
        VoicebotConfigProvider provider = PocBridgeFixtures.provider(disabled);
        service = new ElevenLabsStreamEndService(provider, sessions, client, escalation, handoffs, slots, BASE);
        when(client.fetchConversation(eq(disabled), eq("conv_1")))
                .thenReturn(new ElevenLabsClient.Conversation("done", true, ""));

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(ElevenLabsStreamEndService.HANGUP_TWIML);
        verify(escalation).completeEndedByBot(session);
    }

    @Test
    @DisplayName("BE-324: konfiguracja usunieta w trakcie rozmowy: rozmowa nieodczytywalna, klient trafia do kolejki")
    void deletedConfigFallsBackToQueue() {
        service = new ElevenLabsStreamEndService(PocBridgeFixtures.provider(), sessions, client, escalation,
                handoffs, slots, BASE);

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(WAIT);
        verify(escalation).fallbackToQueue(session, FallbackReason.STREAM_DROPPED);
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("BE-324: tenantId z zadania inny niz tenant sesji (CallSid cudzego tenanta): przeprosiny, bez odczytu")
    void callSidOfAnotherTenantIsNotServed() {
        UUID other = UUID.randomUUID();

        assertThat(service.twimlAfterStream(other, CALL, 0, 0, false))
                .isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);
        verifyNoInteractions(client, escalation);
    }

    @Test
    @DisplayName("BE-324: adres ponowienia niesie tenant z sesji/zadania, nie z konfiguracji globalnej")
    void redirectCarriesRequestTenant() {
        UUID other = UUID.randomUUID();
        ElevenLabsBotSession otherSession = new ElevenLabsBotSession(other, UUID.randomUUID(), CALL, null, "conv_1");
        when(sessions.findByCall(CALL)).thenReturn(Optional.of(otherSession));
        service = new ElevenLabsStreamEndService(PocBridgeFixtures.provider(other), sessions, client, escalation,
                handoffs, slots, BASE);
        conversation(false, false);

        assertThat(service.twimlAfterStream(other, CALL, 0, 0, false)).contains("?tenantId=" + other + "&amp;attempt=1");
    }

    @Test
    @DisplayName("BE-324: blad odczytu konfiguracji (baza, deszyfrowanie): kolejka, nie rozlaczenie")
    void configurationLookupFailureGoesToQueue() {
        VoicebotConfigProvider failing = org.mockito.Mockito.mock(VoicebotConfigProvider.class);
        when(failing.find(any())).thenThrow(new IllegalStateException("decryption failed"));
        service = new ElevenLabsStreamEndService(failing, sessions, client, escalation, handoffs, slots, BASE);

        assertThat(service.twimlAfterStream(TENANT, CALL, 0, 0, false)).isEqualTo(WAIT);
        verify(escalation).fallbackToQueue(session, FallbackReason.STREAM_DROPPED);
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("BE-328: koniec strumienia zwalnia slot tenanta z zadania - takze bez sesji (utracona sesja nie blokuje slotu)")
    void streamEndReleasesTheSlot() {
        conversation(true, false);
        service.twimlAfterStream(TENANT, CALL, 0, 0, false);
        verify(slots).release(TENANT, CALL);

        when(sessions.findByCall(CALL)).thenReturn(Optional.empty());
        service.twimlAfterStream(TENANT, CALL, 0, 0, false);
        verify(slots, times(2)).release(TENANT, CALL);
    }

    @Test
    @DisplayName("BE-328: zwolnienie jest ograniczone do tenanta z (podpisanego) zadania, nigdy do tenanta sesji")
    void releaseUsesTheTenantOfTheRequest() {
        UUID other = UUID.randomUUID();

        service.twimlAfterStream(other, CALL, 0, 0, false);

        verify(slots).release(other, CALL);
        verify(slots, never()).release(TENANT, CALL);
    }

    @Test
    @DisplayName("BE-339: spozniony koniec strumienia sesji 1 przy aktywnej sesji 2 - odtworzenie jej odpowiedzi, bez zmiany stanu")
    void staleRequestReplaysTheEarlierAnswer() {
        ElevenLabsBotSession second = new ElevenLabsBotSession(TENANT, session.contactId(), CALL, session.queueId(),
                "conv_2", null, null, 2, java.time.Instant.now());
        when(sessions.findByCall(CALL)).thenReturn(Optional.of(second));
        when(escalation.resumedTwiml(session.contactId(), 1)).thenReturn(Optional.of("<Response>menu</Response>"));

        assertThat(service.twimlAfterStream(TENANT, CALL, 1, 0, 0L, false)).isEqualTo("<Response>menu</Response>");

        verify(slots).release(TENANT, CALL + "#1");
        verify(escalation, never()).discardBotData(any(), eq(2));
        verify(escalation, never()).fallbackToQueue(any(), any());
        verify(escalation, never()).completeEndedByBot(any());
    }

    @Test
    @DisplayName("BE-339 M1: spozniony koniec strumienia bez zapisanej odpowiedzi NIE rozlacza: pauza i przekierowanie na najnowsza sesje")
    void staleRequestWithoutReplayRedirectsToTheLatestSession() {
        ElevenLabsBotSession second = new ElevenLabsBotSession(TENANT, session.contactId(), CALL, session.queueId(),
                "conv_2", null, null, 3, java.time.Instant.now());
        when(sessions.findByCall(CALL)).thenReturn(Optional.of(second));
        when(escalation.resumedTwiml(session.contactId(), 2)).thenReturn(Optional.empty());

        assertThat(service.twimlAfterStream(TENANT, CALL, 2, 0, 0L, false))
                .doesNotContain("<Hangup").contains("<Pause", "<Redirect", "session=3");

        verify(escalation, never()).fallbackToQueue(any(), any());
        verify(client, never()).fetchConversation(any(), any());
    }

    @Test
    @DisplayName("BE-339: numer sesji z zadania wiekszy niz biezacy - komunikat o niedostepnosci")
    void futureSessionNumberIsUnavailable() {
        assertThat(service.twimlAfterStream(TENANT, CALL, 5, 0, 0L, false))
                .isEqualTo(ElevenLabsStreamEndService.UNAVAILABLE_TWIML);
        verify(escalation, never()).fallbackToQueue(any(), any());
    }

    @Test
    @DisplayName("BE-339 M1: odpowiedz tej sesji jest jeszcze przygotowywana pod blokada - zadanie czeka i dostaje ja")
    void staleRequestWaitsForTheAnswerBeingPrepared() {
        ElevenLabsBotSession second = new ElevenLabsBotSession(TENANT, session.contactId(), CALL, session.queueId(),
                "conv_2", null, null, 2, java.time.Instant.now());
        when(sessions.findByCall(CALL)).thenReturn(Optional.of(second));
        when(handoffs.isLocked(session.contactId(), 1)).thenReturn(true);
        when(escalation.resumedTwiml(session.contactId(), 1)).thenReturn(Optional.empty(), Optional.empty(),
                Optional.of("<Response>menu</Response>"));

        assertThat(service.twimlAfterStream(TENANT, CALL, 1, 0, 0L, false)).isEqualTo("<Response>menu</Response>");
    }

    @Test
    @DisplayName("BE-339 M3: nieudana proba N+1 tez uniewaznia sesje N - zadanie sesji N jest przestarzale")
    void failedLaterAttemptMakesTheEarlierSessionStale() {
        // the pointer still holds session 1 (the attempt 2 never registered a call), the attempt number says 2
        when(sessions.latestNumber(TENANT, CALL)).thenReturn(java.util.OptionalInt.of(2));
        when(escalation.resumedTwiml(session.contactId(), 1)).thenReturn(Optional.of("<Response>queue</Response>"));

        assertThat(service.twimlAfterStream(TENANT, CALL, 1, 0, 0L, false)).isEqualTo("<Response>queue</Response>");

        verify(escalation, never()).fallbackToQueue(any(), any());
        verify(client, never()).fetchConversation(any(), any());
    }
}
