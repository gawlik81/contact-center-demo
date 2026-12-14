package com.contactcenter.domain.voicebot.elevenlabs;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotProviderType;
import com.contactcenter.domain.voicebot.VoicebotRegion;
import com.contactcenter.domain.voicebot.VoicebotRuntimeConfig;
import com.contactcenter.domain.voicebot.VoicebotSlotService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("ElevenLabsVoicebot - przekazanie rozmowy agentowi (BE-305)")
class ElevenLabsVoicebotTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID CONTACT = UUID.randomUUID();
    private static final UUID QUEUE = UUID.randomUUID();
    private static final UUID TREE = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";

    private static final String BASE = "https://cc.example.com";
    private static final String AGENT_TWIML = "<Response><Connect/></Response>";
    private static final String RETURNED_TWIML = "<Response><Connect/><Redirect method=\"POST\">" + BASE
            + "/api/telephony/webhook/twilio/voicebot-stream-end?tenantId=" + TENANT + "</Redirect></Response>";
    private static final String CALL_KEY = "elevenlabs:poc:call:" + CALL;

    private final Map<String, String> redisData = new HashMap<>();
    private final ElevenLabsClient client = mock(ElevenLabsClient.class);
    private final TelephonyAdapter telephony = mock(TelephonyAdapter.class);
    private final ContactEventService events = mock(ContactEventService.class);
    private ValueOperations<String, String> ops;
    private StringRedisTemplate redis;
    private ElevenLabsBotSessionStore store;
    private ElevenLabsVoicebot voicebot;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doAnswer(i -> redisData.put(i.getArgument(0), i.getArgument(1)))
                .when(ops).set(anyString(), anyString(), eq(Duration.ofHours(48)));
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> redisData.remove(i.<String>getArgument(0)) != null);

        store = new ElevenLabsBotSessionStore(redis, JsonMapper.builder().build());
        voicebot = new ElevenLabsVoicebot(PocBridgeFixtures.provider(TENANT), new VoicebotPlatformProperties(), PocBridgeFixtures.slots(), new SimpleMeterRegistry(), client, store, telephony, events, BASE + "/");
        callSessionOf(TENANT);
    }

    private void callSessionOf(UUID tenant) {
        when(telephony.getSession(CALL)).thenReturn(Optional.of(CallSession.builder()
                .callId(CALL).tenantId(tenant).contactId(CONTACT).from("+48111111111").to("+48222222222").build()));
    }

    private ElevenLabsVoicebot.Handoff handoff() {
        return new ElevenLabsVoicebot.Handoff(TENANT, CONTACT, CALL, QUEUE, TREE, "PoC");
    }

    @Test
    @DisplayName("BE-324: tenant bez konfiguracji lub z wylaczona: connect pusty, ElevenLabs nie jest wolany")
    void tenantWithoutUsableConfigurationIsNotConnected() {
        UUID other = UUID.randomUUID();
        callSessionOf(other);
        assertThat(voicebot.connect(new ElevenLabsVoicebot.Handoff(other, CONTACT, CALL, QUEUE, TREE, "IVR")).twiml()).isEmpty();

        voicebot = new ElevenLabsVoicebot(PocBridgeFixtures.provider(
                PocBridgeFixtures.config(TENANT, "agent_1", "key", false)),
                new VoicebotPlatformProperties(), PocBridgeFixtures.slots(), new SimpleMeterRegistry(), client, store, telephony, events, BASE);
        callSessionOf(TENANT);
        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();

        verifyNoInteractions(client);
        assertThat(redisData).isEmpty();
    }

    @Test
    @DisplayName("sukces: sesja bota w Redis, token jako zmienna dynamiczna, etap VOICEBOT z conversation_id")
    @SuppressWarnings("unchecked")
    void connects() {
        ArgumentCaptor<Map<String, String>> variables = ArgumentCaptor.forClass(Map.class);
        when(client.registerCall(any(), eq("+48111111111"), eq("+48222222222"), variables.capture(),
                eq(Duration.ofSeconds(2))))
                .thenAnswer(i -> {
                    assertThat(redisData).as("session exists before ElevenLabs learns the token").hasSize(1);
                    return new ElevenLabsClient.RegisteredCall(AGENT_TWIML, "conv_1");
                });

        Optional<String> twiml = voicebot.connect(handoff()).twiml();

        assertThat(twiml).contains(RETURNED_TWIML);
        String token = variables.getValue().get(ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE);
        assertThat(token).hasSize(43);
        assertThat(variables.getValue()).hasSize(1);
        assertThat(redisData).containsOnlyKeys("elevenlabs:poc:session:" + token, CALL_KEY);
        assertThat(store.findByCall(CALL)).isEqualTo(store.find(token));
        assertThat(store.find(token)).get().usingRecursiveComparison().ignoringFields("startedAt")
                .isEqualTo(new ElevenLabsBotSession(TENANT, CONTACT, CALL, QUEUE, "conv_1", TREE, null));
        assertThat(store.find(token).orElseThrow().startedAt()).isNotNull();
        verify(events).openVoicebot(CONTACT, TENANT, TREE, "PoC",
                Map.of("bot_provider", "ELEVENLABS", "conversation_id", "conv_1"));
    }

    @Test
    @DisplayName("blad register-call: pusty wynik, brak etapu VOICEBOT, sesja bota usunieta")
    void registerFails() {
        when(client.registerCall(any(), any(), any(), any(), any())).thenThrow(new ElevenLabsException("register-call returned HTTP 500"));

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();
        verifyNoInteractions(events);
        verify(client).registerCall(any(), any(), any(), any(), any());
        assertThat(redisData).isEmpty();
    }

    @Test
    @DisplayName("blad po udanym register-call: sesja bota usunieta")
    void failureAfterRegisterDiscardsSession() {
        registerReturns("conv_1");
        doThrow(new IllegalStateException("db down")).when(events).openVoicebot(any(), any(), any(), any(), any());

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();
        assertThat(redisData).containsOnlyKeys(CALL_KEY);
    }

    @Test
    @DisplayName("BE-308: timeout - jedno ponowienie z nowym tokenem w ramach pozostalego budzetu")
    @SuppressWarnings("unchecked")
    void retriesOnceWithNewToken() {
        ArgumentCaptor<Map<String, String>> variables = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Duration> timeouts = ArgumentCaptor.forClass(Duration.class);
        when(client.registerCall(any(), any(), any(), variables.capture(), timeouts.capture()))
                .thenThrow(new ElevenLabsException("register-call timed out", null, true))
                .thenReturn(new ElevenLabsClient.RegisteredCall(AGENT_TWIML, "conv_2"));

        assertThat(voicebot.connect(handoff()).twiml()).contains(RETURNED_TWIML);

        String first = variables.getAllValues().get(0).get(ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE);
        String second = variables.getAllValues().get(1).get(ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE);
        assertThat(second).isNotEqualTo(first);
        assertThat(store.find(first)).isEmpty();
        assertThat(store.find(second)).isPresent();
        assertThat(timeouts.getAllValues().get(0)).isEqualTo(Duration.ofSeconds(2));
        assertThat(timeouts.getAllValues().get(1)).isGreaterThan(Duration.ofSeconds(3))
                .isLessThanOrEqualTo(Duration.ofSeconds(4));
    }

    @Test
    @DisplayName("BE-340: zmienne w obu probach register-call, token nie do nadpisania, wartosci poza logami")
    @SuppressWarnings("unchecked")
    void dynamicVariablesSentOnEveryAttemptAndNeverLogged() {
        ArgumentCaptor<Map<String, String>> variables = ArgumentCaptor.forClass(Map.class);
        when(client.registerCall(any(), any(), any(), variables.capture(), any()))
                .thenThrow(new ElevenLabsException("register-call timed out", null, true))
                .thenThrow(new ElevenLabsException("register-call returned HTTP 500", null, true));
        ElevenLabsVoicebot.Handoff handoff = new ElevenLabsVoicebot.Handoff(TENANT, CONTACT, CALL, QUEUE, TREE,
                "PoC", "bot", 1, Map.of("ivr_numer", "SEKRET-340", "cc_session_token", "podmieniony"));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger("com.contactcenter");
        var logs = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThat(voicebot.connect(handoff).twiml()).isEmpty();
        } finally {
            logger.detachAppender(logs);
        }

        assertThat(variables.getAllValues()).hasSize(2).allSatisfy(sent -> {
            assertThat(sent).containsEntry("ivr_numer", "SEKRET-340");
            assertThat(sent.get(ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE)).hasSize(43);
        });
        assertThat(logs.list).isNotEmpty().noneMatch(event -> event.getFormattedMessage().contains("SEKRET-340"));
        assertThat(handoff.toString()).doesNotContain("SEKRET-340");
    }

    @Test
    @DisplayName("BE-308: dwa timeouty - dwie proby, zaden token nie zostaje")
    void givesUpAfterSecondTimeout() {
        when(client.registerCall(any(), any(), any(), any(), any()))
                .thenThrow(new ElevenLabsException("register-call timed out", null, true));

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();

        verify(client, times(2)).registerCall(any(), any(), any(), any(), any());
        assertThat(redisData).isEmpty();
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("nieudane usuniecie sesji nie wyrzuca wyjatku")
    void deleteFailureIsSwallowed() {
        when(client.registerCall(any(), any(), any(), any(), any())).thenThrow(new ElevenLabsException("boom"));
        when(redis.delete(anyString())).thenThrow(new IllegalStateException("redis down"));

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();
    }

    @Test
    @DisplayName("blad Redis przy pierwszym zapisie: ElevenLabs nie jest wywolywany")
    void redisFailureOnFirstSave() {
        doThrow(new IllegalStateException("redis down")).when(ops).set(anyString(), anyString(), any(Duration.class));

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();
        verifyNoInteractions(client, events);
    }

    @Test
    @DisplayName("blad Redis przy drugim zapisie: rozmowa trafia do agenta, sesja bez conversation_id zostaje")
    void redisFailureOnSecondSave() {
        doAnswer(i -> redisData.put(i.getArgument(0), i.getArgument(1)))
                .doAnswer(i -> redisData.put(i.getArgument(0), i.getArgument(1)))
                .doThrow(new IllegalStateException("redis down"))
                .when(ops).set(anyString(), anyString(), any(Duration.class));
        registerReturns("conv_1");

        assertThat(voicebot.connect(handoff()).twiml()).isPresent();
        assertThat(redisData).hasSize(2);
        assertThat(redisData.entrySet()).filteredOn(e -> e.getKey().startsWith("elevenlabs:poc:session:"))
                .singleElement().satisfies(e -> assertThat(e.getValue()).doesNotContain("conv_1"));
        verify(events).openVoicebot(CONTACT, TENANT, TREE, "PoC",
                Map.of("bot_provider", "ELEVENLABS", "conversation_id", "conv_1"));
    }

    @Test
    @DisplayName("TwiML bez conversation_id: rozmowa trafia do agenta, metadane bez conversation_id")
    void withoutConversationId() {
        registerReturns(null);

        assertThat(voicebot.connect(handoff()).twiml()).isPresent();
        assertThat(redisData).hasSize(2);
        verify(events).openVoicebot(CONTACT, TENANT, TREE, "PoC", Map.of("bot_provider", "ELEVENLABS"));
    }

    private void registerReturns(String conversationId) {
        when(client.registerCall(any(), any(), any(), any(), any()))
                .thenReturn(new ElevenLabsClient.RegisteredCall(AGENT_TWIML, conversationId));
    }

    @Test
    @DisplayName("brak sesji polaczenia lub sesja innego tenanta: bez wywolania ElevenLabs")
    void requiresCallSessionOfTenant() {
        callSessionOf(UUID.randomUUID());
        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();

        when(telephony.getSession(CALL)).thenReturn(Optional.empty());
        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();

        verifyNoInteractions(client, events);
        assertThat(redisData).isEmpty();
    }

    @Test
    @DisplayName("BE-308: </Response > z bialym znakiem tez dostaje <Redirect>")
    void closingTagWithWhitespace() {
        when(client.registerCall(any(), any(), any(), any(), any())).thenReturn(
                new ElevenLabsClient.RegisteredCall("<Response><Connect/></Response >", "conv_1"));

        assertThat(voicebot.connect(handoff()).twiml()).hasValueSatisfying(twiml -> assertThat(twiml)
                .startsWith("<Response><Connect/><Redirect method=\"POST\">")
                .endsWith("</Redirect></Response >"));
    }

    @Test
    @DisplayName("BE-308: TwiML ponowienia kolejkowania zapisuje sesje polaczenia; blad Redis - brak")
    void retryQueueingTwiml() {
        ElevenLabsBotSession session = new ElevenLabsBotSession(TENANT, CONTACT, CALL, QUEUE, null);

        assertThat(voicebot.retryQueueingTwiml(session)).hasValueSatisfying(twiml -> assertThat(twiml)
                .contains("/voicebot-stream-end?tenantId=" + TENANT + "&amp;retried=true"));
        assertThat(store.findByCall(CALL)).contains(session);

        doThrow(new IllegalStateException("redis down")).when(ops).set(anyString(), anyString(), any(Duration.class));
        assertThat(voicebot.retryQueueingTwiml(session)).isEmpty();
    }

    @Test
    @DisplayName("nieznany token -> brak sesji")
    void unknownToken() {
        assertThat(store.find("nope")).isEmpty();
        assertThat(store.find(null)).isEmpty();
        assertThat(store.find(" ")).isEmpty();
    }

    // ----- BE-328: limit rozmow rownoleglych -----

    private VoicebotSlotService refusing(VoicebotSlotService.Acquisition result) {
        VoicebotSlotService slots = mock(VoicebotSlotService.class);
        when(slots.acquire(any(), any(), any())).thenReturn(result);
        return slots;
    }

    private ElevenLabsVoicebot voicebotWith(VoicebotSlotService slots, SimpleMeterRegistry meters, Integer limit) {
        VoicebotRuntimeConfig config = new VoicebotRuntimeConfig(TENANT, VoicebotProviderType.ELEVENLABS,
                VoicebotRegion.US, true, "agent_1", "key", null, new byte[32], null, null, null, limit, 0L);
        return new ElevenLabsVoicebot(PocBridgeFixtures.provider(config), new VoicebotPlatformProperties(), slots,
                meters, client, store, telephony, events, BASE);
    }

    @Test
    @DisplayName("BE-328: limit osiagniety - powod CAPACITY_REACHED, ZERO wywolan register-call, brak sesji bota, licznik skipped")
    void capacityReachedSkipsRegisterCall() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        voicebot = voicebotWith(refusing(VoicebotSlotService.Acquisition.TENANT_LIMIT), meters, 1);

        ElevenLabsVoicebot.ConnectResult result = voicebot.connect(handoff());

        assertThat(result.twiml()).isEmpty();
        assertThat(result.fallbackReason()).isEqualTo(ElevenLabsEscalationService.FallbackReason.CAPACITY_REACHED);
        verifyNoInteractions(client, events);
        assertThat(redisData).isEmpty();
        assertThat(meters.counter("voicebot.calls.skipped", "reason", "CAPACITY").count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("BE-328: sufit platformy tez daje CAPACITY_REACHED; pauza (limit 0) - BOT_PAUSED z licznikiem PAUSED")
    void ceilingAndPause() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        voicebot = voicebotWith(refusing(VoicebotSlotService.Acquisition.GLOBAL_CEILING), meters, null);
        assertThat(voicebot.connect(handoff()).fallbackReason())
                .isEqualTo(ElevenLabsEscalationService.FallbackReason.CAPACITY_REACHED);

        voicebot = voicebotWith(refusing(VoicebotSlotService.Acquisition.PAUSED), meters, 0);
        assertThat(voicebot.connect(handoff()).fallbackReason())
                .isEqualTo(ElevenLabsEscalationService.FallbackReason.BOT_PAUSED);

        verifyNoInteractions(client, events);
        assertThat(meters.counter("voicebot.calls.skipped", "reason", "PAUSED").count()).isEqualTo(1.0);
        assertThat(meters.counter("voicebot.calls.skipped", "reason", "CAPACITY").count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("BE-328: Redis niedostepny (UNAVAILABLE) - BOT_UNAVAILABLE, bez register-call i bez licznika skipped")
    void unavailableSlotService() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        voicebot = voicebotWith(refusing(VoicebotSlotService.Acquisition.UNAVAILABLE), meters, 3);

        ElevenLabsVoicebot.ConnectResult result = voicebot.connect(handoff());

        assertThat(result.fallbackReason()).isEqualTo(ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE);
        verifyNoInteractions(client, events);
        assertThat(meters.find("voicebot.calls.skipped").counters()).isEmpty();
    }

    @Test
    @DisplayName("BE-328: slot pobrany z limitem z konfiguracji tenanta, PRZED register-call")
    void slotIsTakenBeforeRegisterCall() {
        VoicebotSlotService slots = refusing(VoicebotSlotService.Acquisition.ACQUIRED);
        voicebot = voicebotWith(slots, new SimpleMeterRegistry(), 7);
        registerReturns("conv_1");

        assertThat(voicebot.connect(handoff()).twiml()).isPresent();

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(slots, client);
        order.verify(slots).acquire(TENANT, CALL, 7);
        order.verify(client).registerCall(any(), any(), any(), any(), any());
        verify(slots, org.mockito.Mockito.never()).release(any(), any());
    }

    @Test
    @DisplayName("BE-328: nieudany register-call zwalnia slot (raz), takze po wyczerpaniu ponowienia")
    void registerFailureReleasesTheSlot() {
        VoicebotSlotService slots = refusing(VoicebotSlotService.Acquisition.ACQUIRED);
        voicebot = voicebotWith(slots, new SimpleMeterRegistry(), 2);
        when(client.registerCall(any(), any(), any(), any(), any()))
                .thenThrow(new ElevenLabsException("register-call returned HTTP 500"));

        ElevenLabsVoicebot.ConnectResult result = voicebot.connect(handoff());

        assertThat(result.twiml()).isEmpty();
        assertThat(result.fallbackReason()).isEqualTo(ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE);
        verify(slots, times(1)).release(TENANT, CALL);
    }

    @Test
    @DisplayName("BE-328: nieoczekiwany wyjatek po pobraniu slotu tez zwalnia slot")
    void unexpectedExceptionReleasesTheSlot() {
        VoicebotSlotService slots = refusing(VoicebotSlotService.Acquisition.ACQUIRED);
        voicebot = voicebotWith(slots, new SimpleMeterRegistry(), 2);
        when(client.registerCall(any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();

        verify(slots).release(TENANT, CALL);
    }

    @Test
    @DisplayName("BE-328: bez konfiguracji tenanta slot w ogole nie jest pobierany")
    void noConfigurationNoSlot() {
        VoicebotSlotService slots = refusing(VoicebotSlotService.Acquisition.ACQUIRED);
        voicebot = new ElevenLabsVoicebot(PocBridgeFixtures.provider(), new VoicebotPlatformProperties(), slots,
                new SimpleMeterRegistry(), client, store, telephony, events, BASE);

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();

        verifyNoInteractions(slots);
    }

    @Test
    @DisplayName("BE-327/328: ALREADY_HELD (ponowione /voice) - nieudany drugi connect NIE zwalnia slotu pierwszej proby")
    void failedRepeatedConnectKeepsTheFirstAttemptsSlot() {
        VoicebotSlotService slots = refusing(VoicebotSlotService.Acquisition.ALREADY_HELD);
        voicebot = voicebotWith(slots, new SimpleMeterRegistry(), 1);
        when(client.registerCall(any(), any(), any(), any(), any()))
                .thenThrow(new ElevenLabsException("register-call returned HTTP 500"));

        assertThat(voicebot.connect(handoff()).twiml()).isEmpty();

        verify(slots, org.mockito.Mockito.never()).release(any(), any());
    }

    @Test
    @DisplayName("BE-327/328: ALREADY_HELD i udany connect - rozmowa idzie do bota, slot bez zmian")
    void repeatedConnectGoesToTheBot() {
        VoicebotSlotService slots = refusing(VoicebotSlotService.Acquisition.ALREADY_HELD);
        voicebot = voicebotWith(slots, new SimpleMeterRegistry(), 1);
        registerReturns("conv_1");

        assertThat(voicebot.connect(handoff()).twiml()).isPresent();

        verify(slots, org.mockito.Mockito.never()).release(any(), any());
    }

    @Test
    @DisplayName("BE-328: UNAVAILABLE - best-effort zwolnienie slotu (odpowiedz skryptu mogla zginac)")
    void unavailableReleasesBestEffort() {
        VoicebotSlotService slots = refusing(VoicebotSlotService.Acquisition.UNAVAILABLE);
        voicebot = voicebotWith(slots, new SimpleMeterRegistry(), 1);

        voicebot.connect(handoff());

        verify(slots).release(TENANT, CALL);
    }

    @Test
    @DisplayName("BE-328: pominiecie przez limit trafia do dziennego licznika Redis (CAPACITY / PAUSED)")
    void skippedCallsAreRecordedInRedis() {
        VoicebotSlotService capacity = refusing(VoicebotSlotService.Acquisition.TENANT_LIMIT);
        voicebot = voicebotWith(capacity, new SimpleMeterRegistry(), 1);
        voicebot.connect(handoff());
        verify(capacity).recordSkipped(TENANT, "CAPACITY");

        VoicebotSlotService paused = refusing(VoicebotSlotService.Acquisition.PAUSED);
        voicebot = voicebotWith(paused, new SimpleMeterRegistry(), 0);
        voicebot.connect(handoff());
        verify(paused).recordSkipped(TENANT, "PAUSED");
    }
}
