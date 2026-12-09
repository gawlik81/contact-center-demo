package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.telephony.CallSession;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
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
        voicebot = new ElevenLabsVoicebot(PocBridgeFixtures.provider(TENANT), new VoicebotPlatformProperties(), client, store, telephony, events, BASE + "/");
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
        assertThat(voicebot.connect(new ElevenLabsVoicebot.Handoff(other, CONTACT, CALL, QUEUE, TREE, "IVR"))).isEmpty();

        voicebot = new ElevenLabsVoicebot(PocBridgeFixtures.provider(
                PocBridgeFixtures.config(TENANT, "agent_1", "key", false)),
                new VoicebotPlatformProperties(), client, store, telephony, events, BASE);
        callSessionOf(TENANT);
        assertThat(voicebot.connect(handoff())).isEmpty();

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

        Optional<String> twiml = voicebot.connect(handoff());

        assertThat(twiml).contains(RETURNED_TWIML);
        String token = variables.getValue().get(ElevenLabsVoicebot.SESSION_TOKEN_VARIABLE);
        assertThat(token).hasSize(43);
        assertThat(variables.getValue()).hasSize(1);
        assertThat(redisData).containsOnlyKeys("elevenlabs:poc:session:" + token, CALL_KEY);
        assertThat(store.findByCall(CALL)).isEqualTo(store.find(token));
        assertThat(store.find(token)).contains(new ElevenLabsBotSession(TENANT, CONTACT, CALL, QUEUE, "conv_1"));
        verify(events).openVoicebot(CONTACT, TENANT, TREE, "PoC",
                Map.of("bot_provider", "ELEVENLABS", "conversation_id", "conv_1"));
    }

    @Test
    @DisplayName("blad register-call: pusty wynik, brak etapu VOICEBOT, sesja bota usunieta")
    void registerFails() {
        when(client.registerCall(any(), any(), any(), any(), any())).thenThrow(new ElevenLabsException("register-call returned HTTP 500"));

        assertThat(voicebot.connect(handoff())).isEmpty();
        verifyNoInteractions(events);
        verify(client).registerCall(any(), any(), any(), any(), any());
        assertThat(redisData).isEmpty();
    }

    @Test
    @DisplayName("blad po udanym register-call: sesja bota usunieta")
    void failureAfterRegisterDiscardsSession() {
        registerReturns("conv_1");
        doThrow(new IllegalStateException("db down")).when(events).openVoicebot(any(), any(), any(), any(), any());

        assertThat(voicebot.connect(handoff())).isEmpty();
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

        assertThat(voicebot.connect(handoff())).contains(RETURNED_TWIML);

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
    @DisplayName("BE-308: dwa timeouty - dwie proby, zaden token nie zostaje")
    void givesUpAfterSecondTimeout() {
        when(client.registerCall(any(), any(), any(), any(), any()))
                .thenThrow(new ElevenLabsException("register-call timed out", null, true));

        assertThat(voicebot.connect(handoff())).isEmpty();

        verify(client, times(2)).registerCall(any(), any(), any(), any(), any());
        assertThat(redisData).isEmpty();
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("nieudane usuniecie sesji nie wyrzuca wyjatku")
    void deleteFailureIsSwallowed() {
        when(client.registerCall(any(), any(), any(), any(), any())).thenThrow(new ElevenLabsException("boom"));
        when(redis.delete(anyString())).thenThrow(new IllegalStateException("redis down"));

        assertThat(voicebot.connect(handoff())).isEmpty();
    }

    @Test
    @DisplayName("blad Redis przy pierwszym zapisie: ElevenLabs nie jest wywolywany")
    void redisFailureOnFirstSave() {
        doThrow(new IllegalStateException("redis down")).when(ops).set(anyString(), anyString(), any(Duration.class));

        assertThat(voicebot.connect(handoff())).isEmpty();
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

        assertThat(voicebot.connect(handoff())).isPresent();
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

        assertThat(voicebot.connect(handoff())).isPresent();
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
        assertThat(voicebot.connect(handoff())).isEmpty();

        when(telephony.getSession(CALL)).thenReturn(Optional.empty());
        assertThat(voicebot.connect(handoff())).isEmpty();

        verifyNoInteractions(client, events);
        assertThat(redisData).isEmpty();
    }

    @Test
    @DisplayName("BE-308: </Response > z bialym znakiem tez dostaje <Redirect>")
    void closingTagWithWhitespace() {
        when(client.registerCall(any(), any(), any(), any(), any())).thenReturn(
                new ElevenLabsClient.RegisteredCall("<Response><Connect/></Response >", "conv_1"));

        assertThat(voicebot.connect(handoff())).hasValueSatisfying(twiml -> assertThat(twiml)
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
}
