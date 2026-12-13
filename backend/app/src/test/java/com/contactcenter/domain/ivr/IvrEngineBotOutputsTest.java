package com.contactcenter.domain.ivr;

import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactHandoverData;
import com.contactcenter.domain.contact.ContactHandoverDataService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.ivr.IvrEngineService.BotExit;
import com.contactcenter.domain.ivr.IvrEngineService.BotExitState;
import com.contactcenter.domain.ivr.IvrEngineService.BotResume;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotAvailability;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService.FallbackReason;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot.ConnectResult;
import com.contactcenter.infrastructure.json.JsonMappers;
import com.contactcenter.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.LoggerFactory;
import com.contactcenter.domain.ivr.IvrEngineService.BotData;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.Level;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("IVR - wyjscia wezla VOICEBOT po rozmowie z agentem ElevenLabs (BE-336)")
class IvrEngineBotOutputsTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID IVR = UUID.randomUUID();
    private static final UUID CONTACT = UUID.randomUUID();
    private static final UUID NODE_QUEUE = UUID.randomUUID();
    private static final UUID DEFAULT_QUEUE = UUID.randomUUID();
    private static final UUID OTHER_QUEUE = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";
    private static final String SESSION_KEY = "ivr:session:" + CALL;
    private static final String BASE = "https://cc.example.com";
    private static final String AGENT_TWIML = "<Response><Connect><Stream url=\"wss://x\"/></Connect></Response>";

    private final IvrTreeRepository trees = mock(IvrTreeRepository.class);
    private final QueueService queues = mock(QueueService.class);
    private final ContactService contacts = mock(ContactService.class);
    private final ContactEventService events = mock(ContactEventService.class);
    private final ElevenLabsVoicebot voicebot = mock(ElevenLabsVoicebot.class);
    private final VoicebotAvailability availability = mock(VoicebotAvailability.class);
    private final ElevenLabsEscalationService escalation = mock(ElevenLabsEscalationService.class);
    private final TelephonyAdapter telephony = mock(TelephonyAdapter.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final InMemoryIvrPendingStateStore pending = new InMemoryIvrPendingStateStore();
    private final Map<String, String> redisData = new HashMap<>();
    private final Map<String, Duration> redisTtl = new HashMap<>();
    private IvrEngineServiceImpl engine;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doAnswer(i -> {
            redisTtl.put(i.getArgument(0), i.getArgument(2));
            return redisData.put(i.getArgument(0), i.getArgument(1));
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> redisData.remove(i.<String>getArgument(0)) != null);
        engine = new IvrEngineServiceImpl(trees, mock(IvrAudioRepository.class), queues, contacts, telephony,
                rabbit, redis, mock(TaskScheduler.class), JsonMappers.legacy(), events, pending);
        engine.elevenLabsVoicebot = voicebot;
        engine.voicebotAvailability = availability;
        engine.voicebotPlatform = new VoicebotPlatformProperties();
        ObjectProvider<ElevenLabsEscalationService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(escalation);
        engine.elevenLabsEscalation = provider;
        when(availability.isActive(TENANT)).thenReturn(true);
        when(voicebot.connect(any())).thenReturn(ConnectResult.connected(AGENT_TWIML));
        for (UUID id : List.of(NODE_QUEUE, DEFAULT_QUEUE, OTHER_QUEUE)) {
            when(queues.findQueueEntity(id, TENANT)).thenReturn(Optional.of(queue(id)));
        }
        when(queues.getAllQueues(TENANT)).thenReturn(List.of(queue(DEFAULT_QUEUE)));
    }

    private static Queue queue(UUID id) {
        Queue queue = new Queue();
        queue.setQueueId(id);
        queue.setTenantId(TENANT);
        return queue;
    }

    private static IvrNode node(String id, IvrNodeType type, String prompt, UUID queue, String... options) {
        List<IvrOption> list = new ArrayList<>();
        for (int i = 0; i < options.length; i += 2) {
            list.add(new IvrOption(options[i], options[i + 1]));
        }
        return new IvrNode(id, type, prompt, null, list, queue == null ? null : queue.toString(),
                0, 0, null, 0, 0, null, null, null, null);
    }

    private static IvrNode bot(String prompt, String... outputs) {
        return node("bot", IvrNodeType.VOICEBOT, prompt, NODE_QUEUE, outputs);
    }

    private void tree(IvrNode... nodes) {
        IvrTree ivr = new IvrTree();
        ivr.setIvrId(IVR);
        ivr.setName("Drzewo");
        ivr.setTenantId(TENANT);
        ivr.setDefinition(new IvrDefinition(List.of(nodes), nodes[0].nodeId()));
        when(trees.findByIvrIdAndTenantId(IVR, TENANT)).thenReturn(Optional.of(ivr));
    }

    private String start() {
        return engine.startIvrSessionAndBuildTwiml(CALL, TENANT, BASE, CONTACT, IVR);
    }

    private String resume(BotExit exit) {
        return engine.resumeAfterBot(new BotResume(CALL, TENANT, CONTACT, IVR, "bot", NODE_QUEUE, exit, BASE));
    }

    private ContactQueuedMessage queued() {
        ArgumentCaptor<ContactQueuedMessage> message = ArgumentCaptor.forClass(ContactQueuedMessage.class);
        verify(rabbit).convertAndSend(anyString(), eq("contact.queued"), message.capture());
        return message.getValue();
    }

    private void assertQueuedTo(String twiml, UUID queueId) {
        assertThat(twiml).contains("contact-" + CONTACT + "</Conference>");
        assertThat(queued().queueId()).isEqualTo(queueId);
        assertThat(redisData).doesNotContainKey(SESSION_KEY);
    }

    // ---- komunikat wezla ---------------------------------------------------

    @Test
    @DisplayName("komunikat wezla ze zmiennymi i znakami XML jest czytany przed <Connect>; pusty - TwiML bez zmian")
    void nodePromptBeforeTheAgent() {
        IvrNode set = new IvrNode("set", IvrNodeType.SET, null, null, List.of(new IvrOption("next", "bot")),
                null, 0, 0, "imie", 0, 0, null, "A&B", null, null);
        tree(set, bot("Dzien <dobry> ${imie}"));

        assertThat(start()).isEqualTo("<Response><Say language=\"pl-PL\">Dzien &lt;dobry&gt; A&amp;B</Say>"
                + "<Connect><Stream url=\"wss://x\"/></Connect></Response>");

        tree(bot("  "));
        assertThat(start()).isEqualTo(AGENT_TWIML);
    }

    @Test
    @DisplayName("polaczenie z botem: sesja IVR zyje co najmniej tyle co slot (45 min)")
    void sessionOutlivesTheBot() {
        tree(bot(null));

        start();

        assertThat(redisTtl.get(SESSION_KEY)).isEqualTo(Duration.ofMinutes(45));
        assertThat(TenantContext.isSet()).isFalse();
    }

    // ---- fallback przy starcie ---------------------------------------------

    @Test
    @DisplayName("bot nieuruchomiony i wyjscie fallback: wezel docelowy bez komunikatu i bez kolejki, etap VOICEBOT")
    void fallbackOutputAtStart() {
        tree(bot("Powitanie", "fallback", "menu"),
                node("menu", IvrNodeType.MENU, "Wybierz", null, "1", "q"),
                node("q", IvrNodeType.QUEUE_TRANSFER, null, OTHER_QUEUE));
        when(voicebot.connect(any())).thenReturn(ConnectResult.notConnected(FallbackReason.CAPACITY_REACHED));

        String twiml = start();

        assertThat(twiml).contains("<Gather", "Wybierz").doesNotContain("Powitanie", "konsultant", "Conference");
        verify(events).openVoicebot(CONTACT, TENANT, IVR, "Drzewo",
                Map.of("bot_provider", "ELEVENLABS", "outcome", "FALLBACK", "bot_skipped_reason", "CAPACITY"));
        verify(events).closeVoicebotIfOpen(CONTACT, TENANT);
        verifyNoInteractions(rabbit, escalation);

        assertQueuedTo(engine.handleDtmfAndBuildTwiml(CALL, "1", TENANT, BASE), OTHER_QUEUE);
    }

    @Test
    @DisplayName("fallback -> VOICEBOT: bez drugiej sesji bota i bez rekursji, kolejka wezla")
    void fallbackBackToTheBot() {
        tree(bot(null, "fallback", "bot"));
        when(voicebot.connect(any())).thenReturn(ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE));

        assertQueuedTo(start(), NODE_QUEUE);
        verify(voicebot, times(1)).connect(any());
    }

    @Test
    @DisplayName("wyjscie fallback do nieistniejacego wezla: kolejka wezla")
    void fallbackToMissingNode() {
        tree(bot(null, "fallback", "nie-ma"));
        when(voicebot.connect(any())).thenReturn(ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE));

        assertQueuedTo(start(), NODE_QUEUE);
    }

    // ---- dane dla konsultanta (BE-345) --------------------------------------

    private ContactHandoverData capturedForTheConsultant() {
        ArgumentCaptor<ContactHandoverData> data = ArgumentCaptor.forClass(ContactHandoverData.class);
        verify(engine.handoverData, atLeastOnce()).capture(eq(TENANT), eq(CONTACT), data.capture());
        return data.getValue();
    }

    private void handoverTree(String... outputs) {
        List<IvrOption> options = new ArrayList<>();
        for (int i = 0; i < outputs.length; i += 2) {
            options.add(new IvrOption(outputs[i], outputs[i + 1]));
        }
        IvrNode pin = new IvrNode("pin", IvrNodeType.SET, null, null, List.of(new IvrOption("next", "nip")),
                null, 0, 0, "pin", 0, 0, null, "4321", null, null);
        IvrNode nip = new IvrNode("nip", IvrNodeType.SET, null, null, List.of(new IvrOption("next", "bot")),
                null, 0, 0, "nip", 0, 0, null, "123", null, null);
        tree(pin, nip, new IvrNode("bot", IvrNodeType.VOICEBOT, null, null, options, NODE_QUEUE.toString(),
                0, 0, null, 0, 0, null, null, null, null, List.of("numer"), List.of("nip")),
                node("q", IvrNodeType.QUEUE_TRANSFER, null, OTHER_QUEUE));
    }

    @Test
    @DisplayName("po bocie przez wezel kolejki i bez wyjscia: tylko zadeklarowane zmienne i dane bota")
    void handoverDataOfAQueuedCall() {
        engine.handoverData = mock(ContactHandoverDataService.class);
        for (String target : new String[]{"q", "nie-ma"}) {
            handoverTree("escalate", target);
            start();

            engine.resumeAfterBot(new BotResume(CALL, TENANT, CONTACT, IVR, "bot", NODE_QUEUE, BotExit.ESCALATE,
                    BASE, new BotData("powod", "opis", Map.of("numer", "7", "inne", "x")), 1));

            ContactHandoverData data = capturedForTheConsultant();
            assertThat(data.ivrVariables()).as(target).containsOnly(entry("nip", "123"));
            assertThat(data.botVariables()).as(target).containsOnly(entry("numer", "7"));
            assertThat(data.reason()).isEqualTo("powod");
            assertThat(data.summary()).isEqualTo("opis");
        }
    }

    @Test
    @DisplayName("blad zapisu danych nie przerywa przekazania do kolejki")
    void handoverFailureDoesNotBreakTheCall() {
        engine.handoverData = mock(ContactHandoverDataService.class);
        doThrow(new IllegalStateException("db")).when(engine.handoverData).capture(any(), any(), any());
        handoverTree("escalate", "q");
        start();

        assertQueuedTo(resume(BotExit.ESCALATE), OTHER_QUEUE);
        verify(rabbit, times(1)).convertAndSend(anyString(), eq("contact.queued"), any(ContactQueuedMessage.class));
    }

    // ---- ponowione DTMF ----------------------------------------------------

    private void menuBeforeTheBot() {
        tree(node("menu", IvrNodeType.MENU, "Wybierz", null, "9", "bot"), bot("Powitanie"));
        start();
    }

    private String press(String digit) {
        return engine.handleDtmfAndBuildTwiml(CALL, digit, TENANT, BASE);
    }

    @Test
    @DisplayName("ponowione DTMF, ktore uruchomilo bota: ten sam TwiML agenta, bez kolejki i drugiej sesji")
    void repeatedDtmfGetsTheSameAnswer() {
        menuBeforeTheBot();

        String first = press("9");

        assertThat(first).contains("Powitanie", "<Connect>");
        assertThat(press("9")).isEqualTo(first);
        assertThat(press("9")).isEqualTo(first);
        verify(voicebot, times(1)).connect(any());
        verifyNoInteractions(rabbit);
    }

    @Test
    @DisplayName("ponowione DTMF w trakcie rejestracji u agenta: czeka na odpowiedz pierwszego zadania")
    void repeatedDtmfWhileConnecting() throws Exception {
        menuBeforeTheBot();
        CountDownLatch registering = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(voicebot.connect(any())).thenAnswer(i -> {
            registering.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return ConnectResult.connected(AGENT_TWIML);
        });

        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> press("9"));
        assertThat(registering.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<String> repeat = CompletableFuture.supplyAsync(() -> press("9"));
        assertThatThrownBy(() -> repeat.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        release.countDown();

        assertThat(repeat.get(10, TimeUnit.SECONDS)).isEqualTo(first.get(10, TimeUnit.SECONDS));
        verify(voicebot, times(1)).connect(any());
        verifyNoInteractions(rabbit);
    }

    @Test
    @DisplayName("po powrocie z bota zapamietana odpowiedz jest usuwana")
    void botAnswerIsForgottenAfterTheBot() {
        tree(bot(null, "next", "m"), node("m", IvrNodeType.MENU, "Wybierz", null, "1", "bot"));
        start();
        assertThat(redisData).containsKey("ivr:bot-answer:" + CALL);

        resume(BotExit.NEXT);

        assertThat(redisData).doesNotContainKey("ivr:bot-answer:" + CALL);
    }

    // ---- dane bota jako zmienne (BE-337) -----------------------------------

    private static final String SECRET = "TAJNE-337";

    private static IvrNode declaring(List<String> declared, String... outputs) {
        IvrNode bot = bot(null, outputs);
        return new IvrNode(bot.nodeId(), bot.type(), null, null, bot.options(), bot.queueId(), 0, 0, null, 0, 0,
                null, null, null, null, declared);
    }

    private static IvrNode set(String id, String variable, String value, String next) {
        return new IvrNode(id, IvrNodeType.SET, null, null, List.of(new IvrOption("next", next)), null, 0, 0,
                variable, 0, 0, null, value, null, null);
    }

    private static IvrNode when_(String id, String variable, String operator, String compare, String yes, String no) {
        return new IvrNode(id, IvrNodeType.IF, null, null,
                List.of(new IvrOption("true", yes), new IvrOption("false", no)), null, 0, 0,
                variable, 0, 0, null, null, operator, compare);
    }

    private static IvrNode say(String id, String prompt, String next) {
        return node(id, IvrNodeType.PLAY_AUDIO, prompt, null, "next", next);
    }

    private static IvrNode queueNode() {
        return node("q", IvrNodeType.QUEUE_TRANSFER, null, OTHER_QUEUE);
    }

    private String resume(BotData data) {
        return engine.resumeAfterBot(new BotResume(CALL, TENANT, CONTACT, IVR, "bot", NODE_QUEUE,
                BotExit.ESCALATE, BASE, data));
    }

    private static ListAppender<ILoggingEvent> captureLogs() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ivrLogger().addAppender(appender);
        return appender;
    }

    private static Logger ivrLogger() {
        return (Logger) LoggerFactory.getLogger("com.contactcenter.domain.ivr");
    }

    private static String text(ListAppender<ILoggingEvent> logs) {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
    }

    @Test
    @DisplayName("SET/IF/SWITCH i komunikaty widza bot_*; niezadeklarowane klucze nie tworza zmiennych")
    void botDataReachesTheNodes() {
        tree(declaring(List.of("segment", "numer"), "escalate", "copy"),
                set("copy", "kopia", "${bot_segment}!", "sw"),
                node("sw", IvrNodeType.PLAY_AUDIO, null, null, "next", "if"),
                when_("if", "kopia", "EQUALS", "vip!", "say", "q"),
                say("say", "${bot_reason}/${bot_summary}/${bot_numer}/${bot_inne}", "q"),
                queueNode());
        start();

        String twiml = resume(new BotData("powod", "streszczenie",
                Map.of("Segment", "vip", "NUMER", " 42 ", "inne", "x")));

        assertThat(twiml).contains("<Say language=\"pl-PL\">powod/streszczenie/42/</Say>");
        assertQueuedTo(twiml, OTHER_QUEUE);
    }

    @Test
    @DisplayName("brak danych: zmienne puste (IS_EMPTY dziala), literal ${bot_...} nigdy nie jest czytany")
    void missingDataIsEmpty() {
        tree(declaring(List.of("numer"), "escalate", "if"),
                when_("if", "bot_numer", "IS_EMPTY", null, "say", "q"),
                say("say", "[${bot_numer}${bot_reason}${bot_summary}${bot_literowka}]", "q"),
                queueNode());
        start();

        assertThat(resume(BotData.EMPTY)).contains("<Say language=\"pl-PL\">[]</Say>").doesNotContain("${");
    }

    @Test
    @DisplayName("zmienna ustawiona przez drzewo zachowuje wartosc")
    void existingVariableWins() {
        tree(set("init", "bot_numer", "z drzewa", "bot"), declaring(List.of("numer"), "escalate", "say"),
                say("say", "${bot_numer}", "q"), queueNode());
        start();

        assertThat(resume(new BotData("", "", Map.of("numer", SECRET))))
                .contains(">z drzewa</Say>").doesNotContain(SECRET);
    }

    @Test
    @DisplayName("wartosc z ${...}, XML i dlugim tekstem: jeden przebieg, TwiML poprawny, limit <Say>")
    void hostileValues() {
        tree(set("init", "haslo", "sekret-drzewa", "bot"), declaring(List.of("a"), "escalate", "copy"),
                set("copy", "wzorzec", "$${{haslo}", "say"),
                say("say", "${bot_a}|${wzorzec}|${bot_summary}", "menu"),
                node("menu", IvrNodeType.MENU, "${bot_a}".repeat(40), null, "1", "q"), queueNode());
        start();

        String twiml = resume(new BotData("", "s".repeat(2000),
                Map.of("a", "</Say><Hangup/>${haslo} $${{haslo}\u0000\uFFFF" + "x".repeat(150))));

        assertThat(twiml).doesNotContain("sekret-drzewa", "<Hangup", "\uFFFF", "\u0000")
                .contains("&lt;/Say&gt;&lt;Hangup/&gt;", "s".repeat(500)).doesNotContain("s".repeat(501));
        String say = twiml.substring(twiml.lastIndexOf("<Say language=\"pl-PL\">"), twiml.lastIndexOf("</Say>"));
        assertThat(say.replace("&lt;", "<").replace("&gt;", ">").length())
                .isLessThanOrEqualTo(4096 + "<Say language=\"pl-PL\">".length());
    }

    @Test
    @DisplayName("bot_* i wyliczone z nich: nie w logach i nie w ContactQueuedMessage")
    void sensitiveValuesStayPrivate() {
        Level previous = ivrLogger().getLevel();
        ivrLogger().setLevel(Level.TRACE);
        ListAppender<ILoggingEvent> logs = captureLogs();
        try {
            tree(set("init", "zwykla", "jawne", "bot"), declaring(List.of("numer"), "escalate", "copy"),
                    set("copy", "kopia", "${bot_numer}", "copy2"), set("copy2", "kopia2", "x ${kopia}", "if"),
                    when_("if", "kopia2", "EQUALS", "${bot_numer}", "re", "re"),
                    when_("re", "zwykla", "MATCHES_REGEX", "${kopia}", "q", "sw"),
                    new IvrNode("sw", IvrNodeType.SWITCH, null, null,
                            List.of(new IvrOption(SECRET, "q")), null, 0, 0, "bot_numer", 0, 0, null, null, null, null),
                    queueNode());
            start();

            assertQueuedTo(resume(new BotData(SECRET, SECRET, Map.of("numer", SECRET))), OTHER_QUEUE);

            assertThat(queued().ivrVariables()).containsExactly(entry("zwykla", "jawne"));
            assertThat(text(logs)).contains("SET: kopia", "SWITCH: var='bot_numer'", "regular expression")
                    .doesNotContain(SECRET);
        } finally {
            ivrLogger().detachAppender(logs);
            ivrLogger().setLevel(previous);
        }
    }

    @Test
    @DisplayName("BE-340: zmienna z bot_input_variables i wyliczone z niej nie trafiaja do logow COLLECT_DTMF/SET/IF/SWITCH")
    void botInputVariablesAreNotLogged() {
        Level previous = ivrLogger().getLevel();
        ivrLogger().setLevel(Level.TRACE);
        ListAppender<ILoggingEvent> logs = captureLogs();
        try {
            IvrNode collect = new IvrNode("collect", IvrNodeType.COLLECT_DTMF, null, null,
                    List.of(new IvrOption("success", "copy")), null, 0, 0, "numer", 1, 8, "#", null, null, null);
            IvrNode botNode = new IvrNode("bot", IvrNodeType.VOICEBOT, null, null, null, NODE_QUEUE.toString(),
                    0, 0, null, 0, 0, null, null, null, null, null, List.of("numer"));
            tree(collect, set("copy", "kopia", "${numer}", "if"),
                    when_("if", "kopia", "EQUALS", "73401234", "re", "re"),
                    when_("re", "numer", "MATCHES_REGEX", "${kopia}[", "sw", "sw"),
                    new IvrNode("sw", IvrNodeType.SWITCH, null, null, List.of(new IvrOption("73401234", "bot")),
                            null, 0, 0, "kopia", 0, 0, null, null, null, null),
                    botNode);
            start();

            engine.handleDtmfAndBuildTwiml(CALL, "73401234", TENANT, BASE);

            assertThat(text(logs)).contains("key=***", "COLLECT_DTMF: zapisano zmienną 'numer' = '***'",
                    "SET: kopia='***'", "SWITCH: var='kopia' value='***'").doesNotContain("73401234");
        } finally {
            ivrLogger().detachAppender(logs);
            ivrLogger().setLevel(previous);
        }
    }

    @Test
    @DisplayName("BE-340: zmienne zasilajace zadeklarowana przez SET sa poufne; spozniony DTMF nie loguje cyfr")
    void sourcesOfBotInputVariablesAreNotLogged() {
        Level previous = ivrLogger().getLevel();
        ivrLogger().setLevel(Level.TRACE);
        ListAppender<ILoggingEvent> logs = captureLogs();
        try {
            IvrNode collect = new IvrNode("collect", IvrNodeType.COLLECT_DTMF, null, null,
                    List.of(new IvrOption("success", "if")), null, 0, 0, "raw", 1, 8, "#", null, null, null);
            IvrNode botNode = new IvrNode("bot", IvrNodeType.VOICEBOT, null, null, null, NODE_QUEUE.toString(),
                    0, 0, null, 0, 0, null, null, null, null, null, List.of("numer"));
            tree(collect, when_("if", "raw", "EQUALS", "73401234", "sw", "sw"),
                    new IvrNode("sw", IvrNodeType.SWITCH, null, null, List.of(new IvrOption("73401234", "copy")),
                            null, 0, 0, "raw", 0, 0, null, null, null, null),
                    set("copy", "posredni", "${raw}", "copy2"), set("copy2", "numer", "${posredni}", "menu"),
                    node("menu", IvrNodeType.MENU, "Menu", null, "1", "bot"), botNode);
            start();

            engine.handleDtmfAndBuildTwiml(CALL, "73401234", TENANT, BASE);
            // repeated request after the collection has ended, the flow is at the menu now
            engine.handleDtmfAndBuildTwiml(CALL, "73401234", TENANT, BASE);

            assertThat(text(logs)).contains("COLLECT_DTMF: zapisano zmienną 'raw' = '***'", "IF: var='raw' value='***'",
                    "SWITCH: var='raw' value='***'", "SET: posredni='***'", "SET: numer='***'",
                    "Brak zdefiniowanego wyjścia dla wartości '***'").doesNotContain("73401234");
        } finally {
            ivrLogger().detachAppender(logs);
            ivrLogger().setLevel(previous);
        }
    }

    @Test
    @DisplayName("IF na bot_* ze stala: log nie ujawnia stalej ani wyniku")
    void ifOnBotDataDoesNotLogTheOutcome() {
        ListAppender<ILoggingEvent> logs = captureLogs();
        try {
            tree(declaring(List.of("segment"), "escalate", "if"),
                    when_("if", "bot_segment", "EQUALS", "STALA-337", "q", "q"), queueNode());
            start();

            resume(new BotData("", "", Map.of("segment", "STALA-337")));

            assertThat(text(logs)).contains("IF: var='bot_segment' value='***' op='EQUALS' cmp='***' → ***")
                    .doesNotContain("STALA-337");
        } finally {
            ivrLogger().detachAppender(logs);
        }
    }

    @Test
    @DisplayName("fallback bez bota: zmienne zadeklarowane sa puste")
    void fallbackWithoutTheBotHasEmptyVariables() {
        tree(declaring(List.of("numer"), "fallback", "menu"),
                node("menu", IvrNodeType.MENU, "[${bot_numer}]", null, "1", "q"), queueNode());
        when(voicebot.connect(any())).thenReturn(ConnectResult.notConnected(FallbackReason.BOT_UNAVAILABLE));

        assertThat(start()).contains(">[]</Say>");
    }

    // ---- botExitState ------------------------------------------------------

    @Test
    @DisplayName("botExitState: skonfigurowane / puste / wezel usuniety / sesja bez wezla")
    void exitStates() {
        tree(bot(null, "next", "x", "escalate", " "));

        assertThat(engine.botExitState(TENANT, IVR, "bot", BotExit.NEXT)).isEqualTo(BotExitState.CONFIGURED);
        assertThat(engine.botExitState(TENANT, IVR, "bot", BotExit.ESCALATE)).isEqualTo(BotExitState.NOT_CONFIGURED);
        assertThat(engine.botExitState(TENANT, IVR, "bot", BotExit.FALLBACK)).isEqualTo(BotExitState.NOT_CONFIGURED);
        assertThat(engine.botExitState(TENANT, IVR, "gone", BotExit.NEXT)).isEqualTo(BotExitState.NODE_GONE);
        assertThat(engine.botExitState(TENANT, UUID.randomUUID(), "bot", BotExit.NEXT))
                .isEqualTo(BotExitState.NODE_GONE);
        assertThat(engine.botExitState(TENANT, null, null, BotExit.NEXT)).isEqualTo(BotExitState.NOT_CONFIGURED);
    }

    // ---- powrot po bocie ---------------------------------------------------

    @Test
    @DisplayName("next -> PLAY_AUDIO -> PLAY_AUDIO -> QUEUE_TRANSFER: oba komunikaty slychac przed kolejka")
    void promptsBeforeTheQueueAreKept() {
        tree(bot(null, "next", "a"),
                node("a", IvrNodeType.PLAY_AUDIO, "Pierwszy", null, "next", "b"),
                node("b", IvrNodeType.PLAY_AUDIO, "Drugi", null, "next", "q"),
                node("q", IvrNodeType.QUEUE_TRANSFER, null, OTHER_QUEUE));
        start();

        String twiml = resume(BotExit.NEXT);

        assertThat(twiml).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>"
                + "<Say language=\"pl-PL\">Pierwszy Drugi</Say>");
        assertQueuedTo(twiml, OTHER_QUEUE);
        verify(contacts, never()).completeIvrContact(any(), any(), any());
    }

    @Test
    @DisplayName("next -> PLAY_AUDIO bez dalszego ciagu: komunikat, rozlaczenie, kontakt COMPLETED (nie ABANDONED)")
    void terminalAudioOnNextCompletes() {
        tree(bot(null, "next", "bye"), node("bye", IvrNodeType.PLAY_AUDIO, "Do widzenia", null));
        start();

        assertThat(resume(BotExit.NEXT)).contains("Do widzenia</Say><Hangup/>");

        verify(contacts).completeIvrContact(eq(CONTACT), eq(TENANT), any());
        verifyNoInteractions(rabbit);
        verify(events, never()).mergeVoicebotMetadata(any(), any(), any());
    }

    @Test
    @DisplayName("escalate -> PLAY_AUDIO bez next: komunikat, potem kolejka wezla")
    void escalationDeadEndAtAudio() {
        tree(bot(null, "escalate", "a"), node("a", IvrNodeType.PLAY_AUDIO, "Chwila", null));
        start();

        String twiml = resume(BotExit.ESCALATE);

        assertThat(twiml).contains("<Say language=\"pl-PL\">Chwila</Say>").doesNotContain("<Hangup");
        assertQueuedTo(twiml, NODE_QUEUE);
    }

    @Test
    @DisplayName("escalate -> brakujacy wezel, blad wykonania: kolejka wezla")
    void escalationDeadEnds() {
        List<IvrNode[]> trees = List.of(
                new IvrNode[]{bot(null, "escalate", "nie-ma")},
                new IvrNode[]{bot(null, "escalate", "q"), node("q", IvrNodeType.QUEUE_TRANSFER, null, null)},
                new IvrNode[]{bot(null, "escalate", "s"), node("s", IvrNodeType.SET, null, null)});
        for (IvrNode[] nodes : trees) {
            redisData.clear();
            tree(nodes);
            start();

            assertThat(resume(BotExit.ESCALATE)).as("%s", nodes[0].options())
                    .contains("contact-" + CONTACT);
        }
        ArgumentCaptor<ContactQueuedMessage> messages = ArgumentCaptor.forClass(ContactQueuedMessage.class);
        verify(rabbit, times(trees.size())).convertAndSend(anyString(), eq("contact.queued"), messages.capture());
        assertThat(messages.getAllValues()).extracting(ContactQueuedMessage::queueId).containsOnly(NODE_QUEUE);
        verify(voicebot, times(trees.size())).connect(any());
    }

    @Test
    @DisplayName("escalate -> MENU, po wyczerpaniu prob (timeout) kolejka wezla, nie domyslna")
    void menuTimeoutAfterEscalation() {
        tree(bot(null, "escalate", "menu"), node("menu", IvrNodeType.MENU, "Wybierz", null, "1", "nie-ma"));
        start();
        assertThat(resume(BotExit.ESCALATE)).contains("<Gather");

        engine.handleDtmfAndBuildTwiml(CALL, "timeout", TENANT, BASE);
        engine.handleDtmfAndBuildTwiml(CALL, "timeout", TENANT, BASE);

        assertQueuedTo(engine.handleDtmfAndBuildTwiml(CALL, "timeout", TENANT, BASE), NODE_QUEUE);
    }

    @Test
    @DisplayName("escalate -> HANGUP jest respektowany, kontakt dostaje escalation_unfulfilled")
    void explicitHangupAfterEscalation() {
        tree(bot(null, "escalate", "h"), node("h", IvrNodeType.HANGUP, "Po godzinach", null));
        start();

        assertThat(resume(BotExit.ESCALATE)).contains("Po godzinach</Say><Hangup/>");

        verify(events).mergeVoicebotMetadata(CONTACT, TENANT, Map.of("escalation_unfulfilled", true));
        verifyNoInteractions(rabbit);
    }

    @Test
    @DisplayName("next -> HANGUP: bez znacznika escalation_unfulfilled")
    void hangupOnNext() {
        tree(bot(null, "next", "h"), node("h", IvrNodeType.HANGUP, null, null));
        start();

        assertThat(resume(BotExit.NEXT)).contains("<Hangup/>");

        verify(events, never()).mergeVoicebotMetadata(any(), any(), any());
    }

    @Test
    @DisplayName("powrot do bota po wylaczeniu konfiguracji tenanta: kolejka, nie <Record>")
    void backToTheBotAfterDisable() {
        tree(bot(null, "next", "bot"));
        start();
        when(availability.isActive(TENANT)).thenReturn(false);

        assertQueuedTo(resume(BotExit.NEXT), NODE_QUEUE);
    }

    @Test
    @DisplayName("brak sesji IVR lub wezla po bocie: kolejka wezla, nie rozlaczenie")
    void lostSessionOrTree() {
        tree(bot(null, "next", "h"), node("h", IvrNodeType.HANGUP, null, null));
        start();
        redisData.clear();
        assertQueuedTo(resume(BotExit.NEXT), NODE_QUEUE);

        org.mockito.Mockito.clearInvocations(rabbit);
        start();
        tree(node("other", IvrNodeType.HANGUP, null, null));
        assertQueuedTo(resume(BotExit.NEXT), NODE_QUEUE);
    }

    @Test
    @DisplayName("brak jakiejkolwiek kolejki: przeprosiny w TwiML, bez rozlaczania przez REST")
    void noQueueAtAll() {
        tree(bot(null, "escalate", "nie-ma"));
        start();
        when(queues.findQueueEntity(any(), eq(TENANT))).thenReturn(Optional.empty());
        when(queues.getAllQueues(TENANT)).thenReturn(List.of());

        assertThat(resume(BotExit.ESCALATE)).contains("nie możemy teraz połączyć", "<Hangup/>");

        verifyNoInteractions(rabbit, telephony);
        assertThat(redisData).doesNotContainKey(SESSION_KEY);
    }

    @Test
    @DisplayName("drzewo bez bota: PLAY_AUDIO -> QUEUE_TRANSFER przez DTMF dziala jak dotad")
    void treesWithoutTheBotAreUnchanged() {
        tree(node("menu", IvrNodeType.MENU, "Wybierz", null, "1", "a"),
                node("a", IvrNodeType.PLAY_AUDIO, "Komunikat", null, "next", "q"),
                node("q", IvrNodeType.QUEUE_TRANSFER, null, OTHER_QUEUE));
        start();

        String twiml = engine.handleDtmfAndBuildTwiml(CALL, "1", TENANT, BASE);

        assertThat(twiml).contains("contact-" + CONTACT).doesNotContain("Komunikat");
        verify(rabbit, atLeastOnce()).convertAndSend(anyString(), anyString(), any(ContactQueuedMessage.class));
    }
}
