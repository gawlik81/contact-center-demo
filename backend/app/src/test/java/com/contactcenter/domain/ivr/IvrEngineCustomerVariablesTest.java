package com.contactcenter.domain.ivr;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.ivr.IvrEngineService.BotExit;
import com.contactcenter.domain.ivr.IvrEngineService.BotResume;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.voicebot.VoicebotAvailability;
import com.contactcenter.infrastructure.json.JsonMappers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("IVR - zmienne customer_* z danymi dzwoniacego klienta")
class IvrEngineCustomerVariablesTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID IVR = UUID.randomUUID();
    private static final UUID CONTACT = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID QUEUE = UUID.randomUUID();
    private static final String CALL = "CA0123456789abcdef0123456789abcdef";
    private static final String SESSION_KEY = "ivr:session:" + CALL;
    private static final String BASE = "https://cc.example.com";
    private static final String CALLER = "+48600100200";
    private static final String ALL = "[${customer_first_name}|${customer_last_name}|${customer_phone}|"
            + "${customer_email}|${customer_external_id}]";

    private final IvrTreeRepository trees = mock(IvrTreeRepository.class);
    private final QueueService queues = mock(QueueService.class);
    private final ContactService contacts = mock(ContactService.class);
    private final CustomerService customers = mock(CustomerService.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final Map<String, String> redisData = new HashMap<>();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(IvrEngineServiceImpl.class);
    private Level previousLevel;
    private IvrEngineServiceImpl engine;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doAnswer(i -> redisData.put(i.getArgument(0), i.getArgument(1)))
                .when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenAnswer(i -> redisData.get(i.<String>getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(i -> redisData.remove(i.<String>getArgument(0)) != null);
        engine = new IvrEngineServiceImpl(trees, mock(IvrAudioRepository.class), queues, contacts,
                mock(TelephonyAdapter.class), rabbit, redis, mock(TaskScheduler.class), JsonMappers.legacy(),
                mock(ContactEventService.class), new InMemoryIvrPendingStateStore());
        engine.customerService = customers;
        engine.voicebotAvailability = mock(VoicebotAvailability.class);
        Queue queue = new Queue();
        queue.setQueueId(QUEUE);
        queue.setTenantId(TENANT);
        when(queues.findQueueEntity(QUEUE, TENANT)).thenReturn(Optional.of(queue));
        when(queues.getAllQueues(TENANT)).thenReturn(List.of(queue));
        previousLevel = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logger.setLevel(previousLevel);
    }

    private static Customer customer() {
        return Customer.builder().customerId(CUSTOMER).tenantId(TENANT)
                .firstName("Zofia").lastName("Wrzos").externalId("CRM-77")
                .phone(List.of("+48111222333", CALLER))
                .email(List.of("zofia@example.com", "inny@example.com"))
                .build();
    }

    private void linkedCustomer(Customer customer) {
        contact(CUSTOMER);
        when(customers.findById(CUSTOMER, TENANT)).thenReturn(Optional.of(customer));
    }

    private void contact(UUID customerId) {
        Contact contact = new Contact();
        contact.setContactId(CONTACT);
        contact.setTenantId(TENANT);
        contact.setCustomerId(customerId);
        contact.setRemoteAddress(CALLER);
        when(contacts.findContactEntity(CONTACT, TENANT)).thenReturn(Optional.of(contact));
    }

    private static IvrNode node(String id, IvrNodeType type, String prompt, String variable, String operator,
                                String compare, String value, String... options) {
        List<IvrOption> list = new ArrayList<>();
        for (int i = 0; i < options.length; i += 2) {
            list.add(new IvrOption(options[i], options[i + 1]));
        }
        return new IvrNode(id, type, prompt, null, list,
                type == IvrNodeType.QUEUE_TRANSFER || type == IvrNodeType.VOICEBOT ? QUEUE.toString() : null,
                0, 3, variable, 0, 0, null, value, operator, compare);
    }

    private static IvrNode menu(String id, String prompt, String... options) {
        return node(id, IvrNodeType.MENU, prompt, null, null, null, null, options);
    }

    private static IvrNode set(String id, String variable, String value, String next) {
        return node(id, IvrNodeType.SET, null, variable, null, null, value, "next", next);
    }

    private void tree(IvrNode... nodes) {
        IvrTree ivr = new IvrTree();
        ivr.setIvrId(IVR);
        ivr.setName("Drzewo");
        ivr.setTenantId(TENANT);
        ivr.setDefinition(new IvrDefinition(List.of(nodes), nodes[0].nodeId()));
        when(trees.findByIvrIdAndTenantId(IVR, TENANT)).thenReturn(Optional.of(ivr));
        when(trees.findActiveByTenantId(TENANT)).thenReturn(Optional.of(ivr));
    }

    private String start() {
        return engine.startIvrSessionAndBuildTwiml(CALL, TENANT, BASE, CONTACT, IVR);
    }

    private IvrSessionData session() {
        return engine.loadSession(CALL);
    }

    @Test
    @DisplayName("wezel wejsciowy czyta dane klienta kontaktu; telefon = numer dzwoniacego, email = pierwszy")
    void entryNodeReadsCustomerData() {
        linkedCustomer(customer());
        tree(menu("m", ALL));

        assertThat(start()).contains("[Zofia|Wrzos|" + CALLER + "|zofia@example.com|CRM-77]");
    }

    @Test
    @DisplayName("custom_fields: skalary z zachowana wielkoscia liter; obiekty, tablice i klucze z $ {} pomijane")
    void customFields() {
        Customer customer = customer();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("VipTier", "gold");
        fields.put("points", 12);
        fields.put("balance", 12500000.0d);
        fields.put("active", true);
        fields.put("long", "x".repeat(CustomerIvrVariables.MAX_VALUE + 10));
        fields.put("nested", Map.of("a", "b"));
        fields.put("list", List.of("a"));
        fields.put("bad{key}", "a");
        fields.put("bad$", "a");
        fields.put("empty", null);
        customer.setCustomFields(fields);
        linkedCustomer(customer);
        tree(menu("m", "[${customer_custom_VipTier}|${customer_custom_points}|${customer_custom_balance}|"
                + "${customer_custom_active}|${customer_custom_viptier}|${customer_custom_nested}|"
                + "${customer_custom_missing}|${customer_whatever}]"));

        assertThat(start()).contains("[gold|12|12500000|true||||]").doesNotContain("${");
        assertThat(session().getVariables().keySet())
                .filteredOn(name -> name.startsWith(CustomerIvrVariables.CUSTOM_PREFIX))
                .containsExactlyInAnyOrder("customer_custom_VipTier", "customer_custom_points",
                        "customer_custom_balance", "customer_custom_active", "customer_custom_long");
        assertThat(session().getVariable("customer_custom_long")).hasSize(CustomerIvrVariables.MAX_VALUE);
    }

    @Test
    @DisplayName("liczba pol custom_fields w sesji jest ograniczona")
    void customFieldsCapped() {
        Customer customer = customer();
        Map<String, Object> fields = new HashMap<>();
        for (int i = 0; i < CustomerIvrVariables.MAX_CUSTOM_FIELDS + 5; i++) {
            fields.put("f" + i, i);
        }
        customer.setCustomFields(fields);
        linkedCustomer(customer);
        tree(menu("m", null));

        start();

        assertThat(session().getVariables())
                .hasSize(CustomerIvrVariables.NAMES.size() + CustomerIvrVariables.MAX_CUSTOM_FIELDS);
    }

    @Test
    @DisplayName("kontakt bez klienta: wyszukanie po numerze dzwoniacego")
    void lookupByCallerNumber() {
        contact(null);
        when(customers.findByPhoneNumber(CALLER, TENANT)).thenReturn(Optional.of(customer()));
        tree(menu("m", ALL));

        assertThat(start()).contains("[Zofia|Wrzos|" + CALLER);
    }

    @Test
    @DisplayName("numer pasuje do kilku klientow: puste wartosci, takze gdy kontakt przychodzacy ma klienta")
    void ambiguousNumber() {
        linkedCustomer(customer());
        when(customers.countByPhoneNumber(CALLER, TENANT)).thenReturn(2L);
        tree(menu("m", ALL));

        assertThat(start()).contains("[||||]");

        contact(null);
        assertThat(start()).contains("[||||]");
        verify(customers, never()).findByPhoneNumber(anyString(), any());
    }

    @Test
    @DisplayName("kontakt wychodzacy: wybrany klient obowiazuje mimo wspolnego numeru")
    void outboundCustomerStaysValid() {
        linkedCustomer(customer());
        contacts.findContactEntity(CONTACT, TENANT).orElseThrow().setDirection("OUTBOUND");
        when(customers.countByPhoneNumber(CALLER, TENANT)).thenReturn(2L);
        tree(menu("m", ALL));

        assertThat(start()).contains("[Zofia|Wrzos|");
    }

    @Test
    @DisplayName("dane klienta i ich kopie przez SET nie ida do bota ani do danych dla konsultanta")
    void customerDataWithheldFromBot() {
        linkedCustomer(customer());
        List<String> inputs = List.of("Customer_First_Name", "customer_phone", "copy", "chain", "plain");
        IvrNode bot = new IvrNode("bot", IvrNodeType.VOICEBOT, null, null, List.of(), QUEUE.toString(),
                0, 3, null, 0, 0, null, null, null, null, null, inputs);
        tree(set("a", "copy", "x ${customer_first_name}", "b"), set("b", "chain", "${copy}", "c"),
                set("c", "plain", "jawne", "d"), set("d", "Customer_First_Name", "z-drzewa", "bot"), bot);

        start();

        assertThat(BotDynamicVariables.build(session(), bot)).containsExactly(
                entry("ivr_Customer_First_Name", ""), entry("ivr_customer_phone", ""), entry("ivr_copy", ""),
                entry("ivr_chain", ""), entry("ivr_plain", "jawne"), entry("bot_reason", ""),
                entry("bot_summary", ""));
        assertThat(BotHandoverData.collect(trees.findByIvrIdAndTenantId(IVR, TENANT).orElseThrow()
                .getDefinition(), session(), IvrEngineService.BotData.EMPTY).ivrVariables())
                .containsOnly(entry("plain", "jawne"));
    }

    @Test
    @DisplayName("zapis drzewa: customer_* w bot_input_variables odrzucone bez wzgledu na wielkosc liter")
    void customerInputsRejectedOnSave() {
        for (String name : List.of("customer_phone", "Customer_custom_tier")) {
            IvrNode bot = new IvrNode("bot", IvrNodeType.VOICEBOT, null, null, List.of(), null,
                    0, 0, null, 0, 0, null, null, null, null, null, List.of(name));
            assertThatThrownBy(() -> BotIvrVariables.validate(new IvrDefinition(List.of(bot), "bot")))
                    .isInstanceOf(IvrDefinitionValidationException.class);
        }
    }

    @Test
    @DisplayName("klient usuniety: puste wartosci, bez ponownego szukania po numerze")
    void deletedCustomer() {
        contact(CUSTOMER);
        tree(menu("m", ALL));

        assertThat(start()).contains("[||||]");
        verify(customers).findById(CUSTOMER, TENANT);
    }

    @Test
    @DisplayName("bez kontaktu i przy bledzie wyszukiwania rozmowa trwa z pustymi wartosciami")
    void noContactAndFailure() {
        tree(menu("m", ALL));
        assertThat(engine.startIvrSessionAndBuildTwiml(CALL, TENANT, BASE, null, IVR)).contains("[||||]");
        verifyNoInteractions(customers);

        when(contacts.findContactEntity(CONTACT, TENANT)).thenThrow(new IllegalStateException(CALLER));
        assertThat(start()).contains("[||||]");
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(message -> message.contains("Customer data not loaded"))
                .noneMatch(message -> message.contains(CALLER));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    @DisplayName("nieoczekiwana zawartosc JSONB (liczba w telefonach) nie przerywa rozmowy, wartosci puste")
    void unexpectedCustomerData() {
        Customer customer = customer();
        customer.setPhone((List) List.of(48111222333L));
        linkedCustomer(customer);
        tree(menu("m", ALL));

        assertThat(start()).contains("[||||]");
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(message -> message.contains("Customer data not usable"))
                .noneMatch(message -> message.contains("48111222333") || message.contains("Zofia"));
    }

    @Test
    @DisplayName("kontakt innego tenanta: puste wartosci, zadnego wyszukiwania klienta")
    void contactOfAnotherTenant() {
        UUID otherTenant = UUID.randomUUID();
        Contact contact = new Contact();
        contact.setContactId(CONTACT);
        contact.setTenantId(otherTenant);
        contact.setCustomerId(CUSTOMER);
        contact.setRemoteAddress(CALLER);
        when(contacts.findContactEntity(CONTACT, otherTenant)).thenReturn(Optional.of(contact));
        tree(menu("m", ALL));

        assertThat(start()).contains("[||||]");
        verify(contacts).findContactEntity(CONTACT, TENANT);
        verifyNoInteractions(customers);
    }

    @Test
    @DisplayName("prompt wezla VOICEBOT (Whisper) ma podstawione zmienne")
    void whisperVoicebotPrompt() {
        linkedCustomer(customer());
        tree(node("bot", IvrNodeType.VOICEBOT, "Witaj ${customer_first_name}${customer_custom_x}!",
                null, null, null, null));

        // contactId reaches the session only after the entry node, so the data comes from the contact lookup
        assertThat(start()).contains(">Witaj Zofia!</Say>", "<Record").doesNotContain("${");
    }

    @Test
    @DisplayName("sesja sprzed zmiany: ${customer_*} to pusty tekst")
    void sessionWithoutCustomerVariables() {
        tree(menu("start", null, "1", "m"), menu("m", ALL + "${customer_custom_x}"));
        redisData.put(SESSION_KEY, "{\"call_id\":\"" + CALL + "\",\"ivr_id\":\"" + IVR + "\",\"current_node_id\":"
                + "\"start\",\"tenant_id\":\"" + TENANT + "\",\"twiml_mode\":true,\"variables\":{}}");

        assertThat(engine.handleDtmfAndBuildTwiml(CALL, "1", TENANT, BASE))
                .contains("[||||]").doesNotContain("${");
    }

    @Test
    @DisplayName("IF i SWITCH na zmiennych klienta; wartosci nie trafiaja do logow ani do zdarzenia; SET wygrywa")
    void conditionsPrivacyAndTreeValues() {
        Customer customer = customer();
        customer.setCustomFields(Map.of("tier", "platinum"));
        linkedCustomer(customer);
        tree(node("if", IvrNodeType.IF, null, "customer_first_name", "EQUALS", "Zofia", null,
                        "true", "sw", "false", "m"),
                node("sw", IvrNodeType.SWITCH, null, "customer_custom_tier", null, null, null,
                        "platinum", "copy", "default", "m"),
                set("copy", "greeting", "Witaj ${customer_first_name} ${customer_custom_tier}", "own"),
                set("own", "customer_last_name", "z-drzewa", "q"),
                node("q", IvrNodeType.QUEUE_TRANSFER, null, null, null, null, null),
                menu("m", "zle"));

        start();

        ArgumentCaptor<ContactQueuedMessage> message = ArgumentCaptor.forClass(ContactQueuedMessage.class);
        verify(rabbit).convertAndSend(anyString(), eq("contact.queued"), message.capture());
        assertThat(message.getValue().ivrVariables()).containsOnly(entry("customer_last_name", "z-drzewa"));
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains("Zofia") || line.contains("platinum") || line.contains(CALLER)
                        || line.contains("zofia@example.com"));
    }

    @Test
    @DisplayName("sesja odtworzona po bocie ma zmienne klienta")
    void recreatedSessionAfterBot() {
        linkedCustomer(customer());
        tree(node("bot", IvrNodeType.VOICEBOT, null, null, null, null, null));
        // It goes straight to the queue and the session is gone, so only the lookup is observable
        engine.resumeAfterBot(new BotResume(CALL, TENANT, CONTACT, IVR, "bot", QUEUE, BotExit.NEXT, BASE));

        verify(customers).findById(CUSTOMER, TENANT);
    }

    @Test
    @DisplayName("sciezka call.incoming (bez TwiML) ustawia zmienne z kontaktu")
    void eventPath() {
        linkedCustomer(customer());
        tree(menu("m", null));

        engine.startIvrSession(CALL, TENANT, null, CONTACT, CALLER);

        assertThat(session().getVariable("customer_first_name")).isEqualTo("Zofia");
        assertThat(session().isSensitiveVariable("customer_first_name")).isTrue();
    }
}
