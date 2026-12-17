package com.contactcenter.domain.ivr;

import com.contactcenter.domain.ivr.IvrEngineService.BotData;
import com.contactcenter.domain.queue.Queue;
import com.contactcenter.domain.contact.ContactEventService;
import com.contactcenter.domain.contact.ContactHandoverDataService;
import com.contactcenter.domain.contact.ContactService;
import com.contactcenter.domain.queue.QueueService;
import com.contactcenter.domain.contact.Contact;
import com.contactcenter.domain.customer.Customer;
import com.contactcenter.domain.customer.CustomerService;
import com.contactcenter.domain.routing.ContactQueuedMessage;
import com.contactcenter.domain.routing.IncomingCallRoutingService;
import com.contactcenter.domain.telephony.TelephonyAdapter;
import com.contactcenter.domain.telephony.TwilioMediaAccess;
import com.contactcenter.domain.voicebot.VoicebotAvailability;
import com.contactcenter.domain.voicebot.VoicebotClient;
import com.contactcenter.domain.voicebot.VoicebotPlatformProperties;
import com.contactcenter.domain.voicebot.VoicebotSlotService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsBotSession;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsEscalationService;
import com.contactcenter.domain.voicebot.elevenlabs.ElevenLabsVoicebot;
import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.security.TenantContext;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Slf4j
@Service
@RequiredArgsConstructor
class IvrEngineServiceImpl implements IvrEngineService {

    private static final String SESSION_KEY_PREFIX = "ivr:session:";
    private static final String TTS_CACHE_KEY_PREFIX = "ivr:tts:";
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);
    private static final Duration TTS_TTL = Duration.ofHours(24);
    private static final String ROUTING_KEY_CONTACT_QUEUED = "contact.queued";
    /** Do trzech sesji z agentem ElevenLabs na połączenie, każda próba połączenia się liczy (BE-339, OD-20). */
    private static final int MAX_BOT_SESSIONS_PER_CALL = VoicebotSlotService.MAX_BOT_SESSIONS_PER_CALL;
    private static final Pattern VARIABLE_REFERENCE = Pattern.compile("\\$\\{([^${}]*)}");
    private static final int MAX_SAY_LENGTH = 4096;
    private static final String HIDDEN = "***";
    /** TwiML answered when the bot was started, for Twilio's repeats of that request (BE-336). */
    private static final String BOT_ANSWER_PREFIX = "ivr:bot-answer:";
    private static final Duration BOT_ANSWER_TTL = Duration.ofMinutes(2);
    /** Above the register-call time budget, below Twilio's 15 s webhook timeout. */
    private static final Duration BOT_ANSWER_WAIT = Duration.ofSeconds(8);
    private static final Duration BOT_ANSWER_POLL = Duration.ofMillis(100);
    private static final String UNAVAILABLE_TWIML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>"
            + "<Say language=\"pl-PL\">Przepraszamy, nie możemy teraz połączyć z konsultantem. "
            + "Prosimy zadzwonić później.</Say><Hangup/></Response>";

    @Value("${app.base-url:http://localhost:8080}")
    private String appBaseUrl;

    private final IvrTreeRepository ivrTreeRepository;
    private final IvrAudioRepository ivrAudioRepository;
    private final QueueService queueService;
    private final ContactService contactService;
    private final TelephonyAdapter telephonyAdapter;
    private final RabbitTemplate rabbitTemplate;
    private final StringRedisTemplate stringRedisTemplate;
    private final TaskScheduler taskScheduler;
    private final ObjectMapper objectMapper;
    private final ContactEventService contactEventService;
    /** Stan między webhookami Twilio (BE-177) - Redis, współdzielony między instancjami; nie pamięć JVM. */
    private final IvrPendingStateStore pendingStateStore;

    /**
     * Reguły pobierania nagrań z Twilio (dozwolony URL, credentials). Używane wyłącznie przez
     * {@link #handleVoicebotRecordingAndBuildTwiml}. Bez niego (testy) nagranie nie jest pobierane.
     */
    @Autowired(required = false)
    TwilioMediaAccess twilioMediaAccess;

    /** Nie śledzi przekierowań (domyślnie) – nagłówek Authorization nie może trafić poza Twilio. */
    private final HttpClient recordingHttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /** Limit całego pobrania (nagłówki i treść) – webhook trzyma wątek żądania. Package-private dla testów. */
    Duration recordingDownloadTimeout = Duration.ofSeconds(10);

    /**
     * Opcjonalny klient voicebota – aktywny tylko gdy {@code voicebot.enabled=true}.
     * Package-private żeby umożliwić wstrzyknięcie w testach jednostkowych.
     * Wstrzykiwany przez setter, żeby nie blokować startu aplikacji gdy serwis Python jest wyłączony.
     */
    @Autowired(required = false)
    VoicebotClient voicebotClient;

    /** ElevenLabs voicebot (EPIC-34/35) - null only when the platform kill switch {@code voicebot.platform.enabled=false} is set. */
    @Autowired(required = false)
    ElevenLabsVoicebot elevenLabsVoicebot;

    /** Per-tenant decision whether a NEW call goes to the ElevenLabs agent (BE-324). */
    @Autowired
    VoicebotAvailability voicebotAvailability;

    /** Only for the TTL of the IVR session while the bot talks (BE-336). */
    @Autowired(required = false)
    VoicebotPlatformProperties voicebotPlatform;

    /** Data of the IVR and the bot for the consultant (BE-345); null only in tests. */
    @Autowired(required = false)
    ContactHandoverDataService handoverData;

    /** Source of the {@code customer_*} variables; null only in tests. */
    @Autowired
    CustomerService customerService;

    /** A provider, because the service itself depends on this one. */
    @Autowired
    ObjectProvider<ElevenLabsEscalationService> elevenLabsEscalation;

    // =========================================================================
    // Publiczne API
    // =========================================================================

    /**
     * Startuje sesję IVR dla przychodzącego połączenia.
     *
     * <p>Przepływ:
     * <ol>
     *   <li>Pobiera aktywne drzewo IVR dla tenanta</li>
     *   <li>Tworzy sesję w Redis z węzłem wejściowym</li>
     *   <li>Wykonuje węzeł wejściowy</li>
     * </ol>
     *
     * <p>Gdy brak aktywnego drzewa IVR: wywołuje {@link #fallbackToDefaultQueue(String, UUID)}.
     *
     * @param callId   identyfikator sesji połączenia
     * @param tenantId UUID tenanta
     * @param ivrId    UUID konkretnego drzewa IVR (null = użyj aktywnego dla tenanta)
     */
    @Override
    public void startIvrSession(String callId, UUID tenantId, UUID ivrId) {
        startIvrSession(callId, tenantId, ivrId, false);
    }

    /**
     * Startuje sesję IVR z możliwością wyboru trybu TwiML.
     *
     * @param callId    identyfikator sesji połączenia
     * @param tenantId  UUID tenanta
     * @param ivrId     UUID konkretnego drzewa IVR (null = użyj aktywnego dla tenanta)
     * @param twimlMode gdy true, wewnętrzny timer DTMF nie jest planowany –
     *                  Twilio zarządza timeoutem przez {@code <Gather timeout="N">}
     */
    public void startIvrSession(String callId, UUID tenantId, UUID ivrId, boolean twimlMode) {
        startIvrSession(callId, tenantId, ivrId, twimlMode, null, null);
    }

    @Override
    public void startIvrSession(String callId, UUID tenantId, UUID ivrId, UUID contactId, String callerNumber) {
        startIvrSession(callId, tenantId, ivrId, false, contactId, callerNumber);
    }

    private void startIvrSession(String callId, UUID tenantId, UUID ivrId, boolean twimlMode,
                                 UUID contactId, String callerNumber) {
        log.info("[IVR] Startowanie sesji IVR: callId={}, tenantId={}, ivrId={}, twimlMode={}",
            callId, tenantId, ivrId, twimlMode);

        try {
            Optional<IvrTree> ivrOpt = resolveIvrTree(tenantId, ivrId);

            if (ivrOpt.isEmpty()) {
                log.warn("[IVR] Brak aktywnego drzewa IVR dla tenanta: tenantId={}", tenantId);
                fallbackToDefaultQueue(callId, tenantId);
                return;
            }

            startIvrSessionWithTree(callId, tenantId, ivrOpt.get(), twimlMode, contactId, callerNumber);

        }
        catch (Exception e) {
            log.error("[IVR] Błąd podczas startowania sesji IVR: callId={}, error={}", callId, e.getMessage(), e);
            fallbackToDefaultQueue(callId, tenantId);
        }
    }

    /**
     * Startuje sesję IVR na podstawie już załadowanego drzewa IVR.
     *
     * <p>Wydzielona z {@link #startIvrSession} aby uniknąć podwójnego wywołania
     * {@link #resolveIvrTree} w metodach TwiML (np. {@link #startIvrSessionAndBuildTwiml}).
     *
     * @param callId    identyfikator sesji połączenia
     * @param tenantId  UUID tenanta
     * @param ivr       już załadowane drzewo IVR (nie woła resolveIvrTree)
     * @param twimlMode gdy true, wewnętrzny timer DTMF nie jest planowany
     * @param contactId    kontakt rozmowy, źródło zmiennych {@code customer_*} (może być null)
     * @param callerNumber numer dzwoniącego, gdy nie ma kontaktu (może być null)
     */
    private void startIvrSessionWithTree(String callId, UUID tenantId, IvrTree ivr, boolean twimlMode,
                                         UUID contactId, String callerNumber) {
        IvrDefinition definition = ivr.getDefinition();

        if (definition == null || definition.entryNodeId() == null) {
            log.warn("[IVR] Nieprawidłowa definicja IVR: ivrId={}", ivr.getIvrId());
            fallbackToDefaultQueue(callId, tenantId);
            return;
        }

        // Utwórz sesję w Redis
        IvrSessionData session = new IvrSessionData(callId, ivr.getIvrId(),
            definition.entryNodeId(), tenantId);
        session.setTwimlMode(twimlMode);
        // Before the entry node, which may already read them
        applyCustomerData(session, contactId, callerNumber);
        saveSession(session);

        // Wykonaj węzeł wejściowy
        IvrNode entryNode = definition.findNode(definition.entryNodeId()).orElse(null);
        if (entryNode == null) {
            log.error("[IVR] Węzeł wejściowy nie istnieje: entryNodeId={}, ivrId={}",
                definition.entryNodeId(), ivr.getIvrId());
            fallbackToDefaultQueue(callId, tenantId);
            return;
        }

        executeNode(callId, entryNode, session, twimlMode);
    }

    /**
     * Przetwarza wejście DTMF od dzwoniącego.
     *
     * <p>Rozróżnia dwa tryby pracy:
     * <ul>
     *   <li><b>COLLECT_DTMF</b> – gdy {@code session.getCollectingDtmfForNodeId() != null};
     *       akumuluje cyfry w buforze, kończy zbieranie po {@code finishOnKey} lub {@code maxDigits}</li>
     *   <li><b>MENU / domyślny</b> – szuka opcji w aktualnym węźle po pojedynczym klawiszu DTMF</li>
     * </ul>
     *
     * @param callId  identyfikator sesji połączenia
     * @param dtmfKey klawisz DTMF ("0"–"9", "*", "#", "timeout", "no-input")
     */
    @Override
    public void handleDtmfInput(String callId, String dtmfKey) {
        // The key is logged once it is known whether it is (part of) a value that must not be logged (BE-340)
        String shownKey = HIDDEN;
        try {
            IvrSessionData session = loadSession(callId);
            if (session == null) {
                log.warn("[IVR] Brak sesji IVR dla callId={}", callId);
                return;
            }

            IvrTree ivr = resolveIvrTree(session.getTenantId(), session.getIvrId())
                    .orElse(null);
            shownKey = loggableDtmf(dtmfKey, session, ivr);
            log.info("[IVR] DTMF input: callId={}, key={}", callId, shownKey);
            if (ivr == null || ivr.getDefinition() == null) {
                log.error("[IVR] Nie można załadować drzewa IVR dla sesji: callId={}, ivrId={}",
                        callId, session.getIvrId());
                fallbackToDefaultQueue(callId, session.getTenantId());
                return;
            }

            // ----------------------------------------------------------------
            // Tryb COLLECT_DTMF – sesja jest w trakcie zbierania cyfr
            // ----------------------------------------------------------------
            if (session.getCollectingDtmfForNodeId() != null) {
                handleCollectDtmfInput(callId, dtmfKey, session, ivr);
                return;
            }

            // ----------------------------------------------------------------
            // Tryb MENU (domyślny) – pojedynczy klawisz DTMF
            // ----------------------------------------------------------------
            IvrNode currentNode = ivr.getDefinition().findNode(session.getCurrentNodeId())
                    .orElse(null);
            if (currentNode == null) {
                log.error("[IVR] Aktualny węzeł nie istnieje: nodeId={}, callId={}",
                        session.getCurrentNodeId(), callId);
                fallbackToDefaultQueue(callId, session.getTenantId());
                return;
            }

            // ----------------------------------------------------------------
            // Brak wyboru (timeout / no-input) lub nieznany klawisz – licz próby;
            // po wyczerpaniu przejdź na wyjście "timeout" węzła (jeśli skonfigurowane),
            // zamiast od razu kierować na domyślną kolejkę.
            // ----------------------------------------------------------------
            if ("timeout".equals(dtmfKey) || "no-input".equals(dtmfKey)) {
                handleMenuRetryOrTimeoutExit(callId, shownKey, currentNode, session, ivr);
                return;
            }

            // Szukaj opcji dla klawisza DTMF
            IvrOption option = currentNode.findOption(dtmfKey);

            // An unconnected exit (next_node_id "") counts as no exit (BE-343)
            if (!hasTarget(option)) {
                log.info("[IVR] Brak zdefiniowanego wyjścia dla wartości '{}' w węźle: nodeId={}, callId={}",
                        shownKey, currentNode.nodeId(), callId);
                handleMenuRetryOrTimeoutExit(callId, shownKey, currentNode, session, ivr);
                return;
            }

            // A choice of the caller: a return to the bot is allowed from here (BE-339)
            session.setBotReentryNeedsInput(false);
            transitionToNextNode(callId, option.nextNodeId(), session, ivr);

        } catch (Exception e) {
            log.error("[IVR] Błąd podczas przetwarzania DTMF: callId={}, key={}, error={}",
                    callId, shownKey, e.getClass().getSimpleName(), e);
            // Wczytaj tenantId z sesji jeśli to możliwe
            IvrSessionData session = loadSession(callId);
            UUID tenantId = session != null ? session.getTenantId() : null;
            if (tenantId != null) {
                fallbackToDefaultQueue(callId, tenantId);
            }
        }
    }

    // =========================================================================
    // TwiML – generowanie odpowiedzi XML dla Twilio webhook
    // =========================================================================

    /**
     * Startuje sesję IVR i zwraca TwiML reprezentujący aktualny węzeł IVR.
     *
     * <p>Wywołaj z Voice URL endpointu Twilio zamiast hardkodowanego TwiML.
     * Metoda wewnętrznie wywołuje {@link #startIvrSession} (zarządzanie sesją Redis),
     * następnie odczytuje sesję i buduje dynamiczny TwiML dla bieżącego węzła.
     *
     * @param callId   Twilio Call SID (identyfikator połączenia)
     * @param tenantId UUID tenanta
     * @param baseUrl  publiczny bazowy URL aplikacji (np. https://example.ngrok.io)
     *                 – używany do budowania {@code action} URL w {@code <Gather>}
     * @return TwiML string gotowy do zwrotu jako {@code application/xml}
     */
    public String startIvrSessionAndBuildTwiml(String callId, UUID tenantId, String baseUrl) {
        return startIvrSessionAndBuildTwiml(callId, tenantId, baseUrl, null);
    }

    /**
     * Startuje sesję IVR w trybie TwiML i zwraca TwiML reprezentujący aktualny węzeł IVR.
     *
     * <p>Przekazuje {@code twimlMode=true} do {@link #startIvrSession} aby wewnętrzny timer
     * DTMF nie był planowany – Twilio zarządza timeoutem przez {@code <Gather timeout="N">}.
     *
     * @param callId    Twilio Call SID
     * @param tenantId  UUID tenanta
     * @param baseUrl   publiczny bazowy URL aplikacji
     * @param contactId UUID rekordu contact w DB (może być null jeśli nie udało się utworzyć)
     * @return TwiML string
     */
    public String startIvrSessionAndBuildTwiml(String callId, UUID tenantId, String baseUrl, UUID contactId) {
        return startIvrSessionAndBuildTwiml(callId, tenantId, baseUrl, contactId, null);
    }

    /**
     * Startuje sesję IVR w trybie TwiML dla konkretnego drzewa IVR i zwraca TwiML.
     *
     * <p>Wariant z jawnym {@code ivrTreeId} – używany przez silnik routingu połączeń przychodzących
     * ({@link IncomingCallRoutingService}) gdy reguła harmonogramu wskazuje konkretne drzewo IVR
     * zamiast domyślnego aktywnego drzewa tenanta.
     *
     * <p>Gdy {@code ivrTreeId} jest {@code null}, zachowuje się identycznie jak
     * {@link #startIvrSessionAndBuildTwiml(String, UUID, String, UUID)} – używa aktywnego drzewa tenanta.
     *
     * @param callId    Twilio Call SID
     * @param tenantId  UUID tenanta
     * @param baseUrl   publiczny bazowy URL aplikacji
     * @param contactId UUID rekordu contact w DB (może być null)
     * @param ivrTreeId UUID konkretnego drzewa IVR (null = użyj aktywnego dla tenanta)
     * @return TwiML string gotowy do zwrotu jako {@code application/xml}
     */
    @Override
    public String startIvrSessionAndBuildTwiml(String callId, UUID tenantId, String baseUrl, UUID contactId,
                                               UUID ivrTreeId) {
        // Ładuj drzewo IVR raz – przekazywane do startIvrSessionWithTree i do budowania TwiML
        IvrTree ivr = resolveIvrTree(tenantId, ivrTreeId).orElse(null);
        if (ivr == null || ivr.getDefinition() == null) {
            log.warn("[IVR] Brak aktywnego drzewa IVR dla TwiML: tenantId={}, ivrTreeId={}", tenantId, ivrTreeId);
            return buildFallbackTwiml();
        }

        startIvrSessionWithTree(callId, tenantId, ivr, true, contactId, null);

        IvrSessionData session = loadSession(callId);
        // Zapisz contactId w sesji (może być null – w trybie mock brak rekordu contact)
        if (session != null && contactId != null) {
            session.setContactId(contactId);
            saveSession(session);
            // BE-317: a repeated /voice for the same CallSid restarts the whole flow. Twilio runs the new TwiML from
            // its first node, so the session above is reset on purpose (the caller hears the menu from the start).
            // The IVR stage of the first request must not stay open next to the new one (close + open is atomic).
            contactEventService.openIvrReplacingOpen(contactId, tenantId, ivr.getIvrId(), ivr.getName());
        }
        if (session == null) {
            // Sesja nie istnieje – fallback musiał usunąć sesję i przekazać do kolejki
            return buildFallbackTwiml();
        }

        // Użyj już załadowanego drzewa – brak drugiego wywołania resolveIvrTree()
        IvrNode currentNode = ivr.getDefinition().findNode(session.getCurrentNodeId()).orElse(null);
        if (currentNode == null) {
            return buildFallbackTwiml();
        }
        return buildTwimlForNode(currentNode, callId, tenantId, baseUrl, session);
    }

    /**
     * Kieruje przychodzące połączenie bezpośrednio do kolejki bez przechodzenia przez IVR.
     *
     * <p>Odpowiednik węzła {@code QUEUE_TRANSFER} w IVR, ale synchroniczny – zwraca TwiML
     * bezpośrednio. Używany gdy reguła routingu wskazuje kolejkę bez skonfigurowanego IVR.
     *
     * <p>Przepływ:
     * <ol>
     *   <li>Weryfikuje istnienie kolejki w bazie danych</li>
     *   <li>Aktualizuje {@code contact.queue_id} w DB (wymagane dla retry-routingu agentów)</li>
     *   <li>Publikuje {@link ContactQueuedMessage} do RabbitMQ</li>
     *   <li>Zwraca TwiML kierujący dzwoniącego do konferencji Twilio (czeka na agenta)</li>
     * </ol>
     *
     * @param callSid   Twilio Call SID
     * @param tenantId  UUID tenanta
     * @param queueId   UUID kolejki (z reguły routingu)
     * @param contactId UUID rekordu contact (może być null jeśli nie udało się utworzyć)
     * @param baseUrl   publiczny bazowy URL aplikacji
     * @return TwiML string gotowy do zwrotu jako {@code application/xml}
     */
    @Override
    public String routeDirectlyToQueue(String callSid, UUID tenantId, UUID queueId,
                                       UUID contactId, String baseUrl) {
        log.info("[DirectQueue] Kierowanie do kolejki: callSid={}, queueId={}, contactId={}",
            callSid, queueId, contactId);
        try {
            Optional<Queue> queueOpt = queueService.findQueueEntity(queueId, tenantId);
            if (queueOpt.isEmpty()) {
                log.warn("[DirectQueue] Kolejka nie istnieje: queueId={}, tenantId={}", queueId, tenantId);
                return buildFallbackTwiml();
            }

            // Fallback na deterministyczny UUID gdy brak rekordu contact (tryb mock)
            UUID resolvedContactId = contactId != null ? contactId : deriveContactId(callSid);

            // BE-317: false when the contact is no longer QUEUED/IVR (updateQueueId touches only those): a late
            // repeat after an agent took the call or the call ended must not reopen the stage or publish again.
            boolean stillQueueable = true;

            // Zapisz queue_id do DB – wymagane dla retry-routingu w RoutingService
            if (contactId != null) {
                try {
                    TenantContext.setTenantId(tenantId);
                    int rows = contactService.updateQueueId(contactId, tenantId, queueId);
                    if (rows == 0) {
                        stillQueueable = false;
                        log.warn("[DirectQueue] updateQueueId: brak zaktualizowanych wierszy: contactId={}, queueId={}",
                            contactId, queueId);
                    }
                } catch (Exception e) {
                    log.error("[DirectQueue] Błąd aktualizacji queue_id: contactId={}, queueId={}, error={}",
                        contactId, queueId, e.getMessage(), e);
                } finally {
                    TenantContext.clear();
                }
            }

            // BE-317: a repeated /voice for the same CallSid reaches this point with the contact of the first
            // request. The QUEUE stage is written once (idempotent, also against parallel repeats) and the contact is
            // queued once; the TwiML below is still built, because Twilio executes the answer of the repeat.
            boolean alreadyQueued = contactId != null
                && (!stillQueueable || contactEventService.openQueueIdempotent(contactId, tenantId,
                    queueId, queueOpt.get().getName(), Instant.now()));

            if (alreadyQueued) {
                log.info("[DirectQueue] Powtorzone zadanie, kontakt juz w kolejce - bez ponownej publikacji: "
                    + "callSid={}, queueId={}, contactId={}", callSid, queueId, resolvedContactId);
            } else {
                // Opublikuj event – agenci w kolejce zostaną powiadomieni
                ContactQueuedMessage message = new ContactQueuedMessage(resolvedContactId, queueId, tenantId, null);
                rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, ROUTING_KEY_CONTACT_QUEUED, message);

                log.info("[DirectQueue] Opublikowano ContactQueuedMessage: callSid={}, queueId={}, contactId={}",
                    callSid, queueId, resolvedContactId);
            }

            return buildWaitInConferenceTwiml(resolvedContactId, queueId, tenantId, baseUrl);

        } catch (Exception e) {
            log.error("[DirectQueue] Błąd kierowania do kolejki: callSid={}, queueId={}, error={}",
                callSid, queueId, e.getMessage(), e);
            return buildFallbackTwiml();
        }
    }

    /**
     * Przetwarza wejście DTMF i zwraca TwiML dla następnego węzła IVR.
     *
     * <p>Wywołaj z DTMF action URL (endpoint {@code /dtmf}).
     * Metoda wewnętrznie wywołuje {@link #handleDtmfInput} (aktualizacja stanu sesji),
     * następnie odczytuje zaktualizowaną sesję i buduje TwiML dla nowego bieżącego węzła.
     *
     * @param callId    Twilio Call SID
     * @param dtmfInput naciśnięte klawisze DTMF (np. "1", "2", "#")
     * @param tenantId  UUID tenanta (potrzebny do budowania action URL)
     * @param baseUrl   publiczny bazowy URL aplikacji
     * @return TwiML string gotowy do zwrotu jako {@code application/xml}
     */
    @Override
    public String handleDtmfAndBuildTwiml(String callId, String dtmfInput, UUID tenantId, String baseUrl) {
        IvrSessionData before = loadSession(callId);
        if (before != null && isAtElevenLabsBot(before, tenantId)) {
            // The agent's TwiML has no <Gather>: this is a repeat of the request that started the bot (BE-336).
            // It gets the same answer; queueing here would take the caller away from a bot that is connecting.
            log.info("[IVR] Repeated DTMF request while the bot has the call: callId={}", callId);
            return awaitBotAnswer(callId).orElseGet(() -> renderPosition(callId, tenantId, baseUrl));
        }
        boolean afterBot = before != null && before.getVoicebotVisits() > 0;
        handleDtmfInput(callId, dtmfInput);
        if (afterBot) {
            // BE-336: komunikaty PLAY_AUDIO nie giną przed kolejką ani rozłączeniem, brak kolejki = przeprosiny
            return renderPosition(callId, tenantId, baseUrl);
        }
        IvrSessionData session = loadSession(callId);
        if (session == null) {
            // Sesja usunięta przez QUEUE_TRANSFER – sprawdź czy klient powinien czekać w konferencji
            Optional<IvrPendingStateStore.PendingConference> conference = pendingStateStore.takeConference(callId, tenantId);
            if (conference.isPresent()) {
                IvrPendingStateStore.PendingConference pc = conference.get();
                log.info("[IVR] QUEUE_TRANSFER zakończony – kieruję klienta do konferencji: callId={}, contactId={}, queueId={}",
                    callId, pc.contactId(), pc.queueId());
                return buildWaitInConferenceTwiml(pc.contactId(), pc.queueId(), tenantId, baseUrl, pc.prompt());
            }
            Optional<String> hangupPrompt = pendingStateStore.takeHangupPrompt(callId, tenantId);
            if (hangupPrompt.isPresent()) {
                return buildHangupTwiml(hangupPrompt.get());
            }
            return buildCompletedTwiml();
        }
        IvrTree ivr = resolveIvrTree(session.getTenantId(), session.getIvrId()).orElse(null);
        if (ivr == null || ivr.getDefinition() == null) {
            return buildFallbackTwiml();
        }
        IvrNode currentNode = ivr.getDefinition().findNode(session.getCurrentNodeId()).orElse(null);
        if (currentNode == null) {
            return buildFallbackTwiml();
        }
        return buildTwimlForNode(currentNode, callId, tenantId, baseUrl, session);
    }

    /**
     * Obsługuje callback nagrania voicebota i zwraca TwiML dla kolejnego węzła IVR.
     *
     * <p>Wywoływany przez endpoint {@code POST /voicebot-recording} po tym jak Twilio
     * zakończy nagranie wypowiedzi dzwoniącego. Przepływ:
     * <ol>
     *   <li>Ładuje sesję IVR z Redis.</li>
     *   <li>Pobiera plik WAV z URL nagrania Twilio (Basic Auth: AccountSid:AuthToken).</li>
     *   <li>Koduje bajty do Base64 i zapisuje jako zmienną sesji {@code voicebot_audio_base64}.</li>
     *   <li>Wywołuje {@link #executeVoicebot} który kontaktuje się z serwisem Python ASR+NLU.</li>
     *   <li>Odczytuje zaktualizowaną sesję i zwraca TwiML dla nowego bieżącego węzła.</li>
     * </ol>
     *
     * <p>Graceful degradation: gdy brak {@code recordingUrl}, brak sesji, błąd pobierania
     * lub wyjątek – metoda zwraca {@link #buildFallbackTwiml()} i kieruje do domyślnej kolejki.
     * Twilio nie powiadamia o błędach HTTP 5xx z action URL – dlatego każdy wyjątek musi
     * być obsłużony tutaj i zwrócić prawidłowy TwiML.
     *
     * @param callId            Twilio Call SID
     * @param tenantId          UUID tenanta
     * @param baseUrl           publiczny bazowy URL aplikacji
     * @param recordingUrl      URL nagrania Twilio (bez rozszerzenia lub z .wav/.mp3)
     * @param recordingDuration czas trwania nagrania w sekundach (informacyjny)
     * @return TwiML string gotowy do zwrotu jako {@code application/xml}
     */
    @Override
    public String handleVoicebotRecordingAndBuildTwiml(
            String callId, UUID tenantId, String baseUrl,
            String recordingUrl, String recordingDuration) {

        log.info("[IVR] VOICEBOT recording callback: callId={}, recordingUrl={}, duration={}s",
                callId, recordingUrl, recordingDuration);

        // 1. Załaduj sesję
        IvrSessionData session = loadSession(callId);
        if (session == null) {
            log.warn("[IVR] VOICEBOT recording: brak sesji IVR dla callId={}", callId);
            return buildFallbackTwiml();
        }

        // 2. Pobierz nagranie HTTP → bajty → Base64
        if (org.springframework.util.StringUtils.hasText(recordingUrl)) {
            try {
                String wavUrl = recordingUrl.endsWith(".wav") ? recordingUrl : recordingUrl + ".wav";
                byte[] audioBytes = downloadRecording(wavUrl, session.getTenantId());
                String audioBase64 = Base64.getEncoder().encodeToString(audioBytes);
                session.setVariable("voicebot_audio_base64", audioBase64);
                log.debug("[IVR] VOICEBOT recording: pobrano {} bajtów, zakodowano do Base64; callId={}",
                        audioBytes.length, callId);
            } catch (Exception ex) {
                log.warn("[IVR] VOICEBOT recording: błąd pobierania nagrania (graceful degradation); " +
                         "callId={}, url={}, error={}", callId, recordingUrl, ex.getMessage());
                // Brak audio – executeVoicebot zastosuje fallback przez brak zmiennej sesji
            }
        } else {
            log.warn("[IVR] VOICEBOT recording: brak RecordingUrl w callbacku; callId={}", callId);
        }

        // 3. Zapisz sesję z nową zmienną (lub bez – graceful degradation w executeVoicebot)
        saveSession(session);

        // 4. Znajdź bieżący węzeł VOICEBOT i wykonaj
        IvrTree ivr = resolveIvrTree(session.getTenantId(), session.getIvrId()).orElse(null);
        if (ivr == null || ivr.getDefinition() == null) {
            log.error("[IVR] VOICEBOT recording: brak drzewa IVR; callId={}", callId);
            return buildFallbackTwiml();
        }

        IvrNode voicebotNode = ivr.getDefinition().findNode(session.getCurrentNodeId()).orElse(null);
        if (voicebotNode == null) {
            log.error("[IVR] VOICEBOT recording: węzeł nie istnieje: nodeId={}, callId={}",
                    session.getCurrentNodeId(), callId);
            return buildFallbackTwiml();
        }

        executeVoicebot(callId, voicebotNode, session);

        // 5. Załaduj sesję po execucie (stan mógł się zmienić)
        IvrSessionData updatedSession = loadSession(callId);

        if (updatedSession == null) {
            // Sesja usunięta przez QUEUE_TRANSFER lub HANGUP
            Optional<IvrPendingStateStore.PendingConference> pendingConference =
                    pendingStateStore.takeConference(callId, tenantId);
            if (pendingConference.isPresent()) {
                UUID pendingContactId = pendingConference.get().contactId();
                UUID pendingQueueId = pendingConference.get().queueId();
                log.info("[IVR] VOICEBOT QUEUE_TRANSFER – kieruję klienta do konferencji: callId={}, contactId={}, queueId={}",
                        callId, pendingContactId, pendingQueueId);
                contactEventService.closeVoicebot(pendingContactId, tenantId, "ESCALATED");
                contactEventService.openQueue(pendingContactId, tenantId, pendingQueueId, null, Instant.now());
                return buildWaitInConferenceTwiml(pendingContactId, pendingQueueId, tenantId, baseUrl);
            }
            return buildCompletedTwiml();
        }

        IvrTree updatedIvr = resolveIvrTree(updatedSession.getTenantId(), updatedSession.getIvrId()).orElse(null);
        if (updatedIvr == null || updatedIvr.getDefinition() == null) {
            return buildFallbackTwiml();
        }

        IvrNode nextNode = updatedIvr.getDefinition().findNode(updatedSession.getCurrentNodeId()).orElse(null);
        if (nextNode == null) {
            return buildFallbackTwiml();
        }

        // Wykryj multi-turn: jeśli nadal jesteśmy w węźle VOICEBOT i mamy odpowiedź do odtworzenia
        if (nextNode.type() == com.contactcenter.domain.ivr.IvrNodeType.VOICEBOT) {
            String pendingResponseText = updatedSession.getVariable("voicebot_pending_response_text");
            if (pendingResponseText != null && !pendingResponseText.isBlank()) {
                // Wyczyść zmienną – już użyta
                updatedSession.setVariable("voicebot_pending_response_text", null);
                saveSession(updatedSession);
                log.info("[IVR] VOICEBOT multi-turn: generuję TwiML dla kolejnej tury z responseText; callId={}", callId);
                return buildVoicebotRecordTwiml(nextNode, callId, tenantId, baseUrl, pendingResponseText);
            }
        }

        if (nextNode.type() != com.contactcenter.domain.ivr.IvrNodeType.VOICEBOT
                && updatedSession.getContactId() != null) {
            contactEventService.closeVoicebot(updatedSession.getContactId(), tenantId, "COMPLETED");
            // The IVR stage from before the voicebot is still open: only one may be.
            contactEventService.closeIvrIfOpen(updatedSession.getContactId(), tenantId);
            contactEventService.openIvr(updatedSession.getContactId(), tenantId,
                updatedIvr != null ? updatedIvr.getIvrId() : null,
                updatedIvr != null ? updatedIvr.getName() : null);
        }

        return buildTwimlForNode(nextNode, callId, tenantId, baseUrl, updatedSession);
    }

    /**
     * Pobiera plik audio z Twilio Recording API przez HTTP GET z Basic Auth (credentials tenanta,
     * w razie braku globalne). URL pochodzi z webhooka, więc dozwolone są tylko adresy API Twilio.
     *
     * <p>Timeout: connect 5s, całe pobranie 10s. Limit egzekwuje oczekiwanie na future, bo
     * {@code HttpRequest.timeout} nie obejmuje odczytu treści odpowiedzi.
     *
     * @param recordingUrl pełny URL pliku nagrania (np. https://api.twilio.com/…/Recordings/RE….wav)
     * @param tenantId     tenant sesji IVR – wybiera credentials
     * @return bajty pliku audio
     * @throws IllegalStateException gdy URL nie wskazuje na Twilio, brak credentials lub status != 200
     */
    private byte[] downloadRecording(String recordingUrl, UUID tenantId) throws IOException, InterruptedException {
        if (twilioMediaAccess == null) {
            throw new IllegalStateException("Twilio media access is not available");
        }
        TwilioMediaAccess.AuthorizedRequest authorized = twilioMediaAccess.authorize(recordingUrl, tenantId);
        HttpRequest request = HttpRequest.newBuilder(authorized.uri())
                .header("Authorization", authorized.authorization())
                .GET()
                .build();

        CompletableFuture<HttpResponse<byte[]>> pending =
                recordingHttpClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            response = pending.get(recordingDownloadTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new IllegalStateException("Przekroczono limit czasu pobierania nagrania", e);
        } catch (ExecutionException e) {
            throw new IOException("Błąd pobierania nagrania", e.getCause());
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Twilio zwrócił HTTP " + response.statusCode() + " dla nagrania");
        }
        return response.body();
    }

    /**
     * Buduje TwiML dla podanego węzła IVR.
     *
     * <p>Mapowanie typów węzłów na TwiML:
     * <ul>
     *   <li>MENU / COLLECT_DTMF → {@code <Gather>} z promptem i action URL wskazującym na endpoint DTMF</li>
     *   <li>PLAY_AUDIO → {@code <Play>} (URL audio) lub {@code <Say>} (tekst TTS/prompt)</li>
     *   <li>QUEUE_TRANSFER / SET / IF / SWITCH / HANGUP → {@code <Say>} + {@code <Hangup>}
     *       (węzeł już przetworzony przez silnik, sesja może być usunięta)</li>
     * </ul>
     *
     * @param node     węzeł IVR do wyrenderowania jako TwiML
     * @param callId   identyfikator połączenia (przekazywany do action URL)
     * @param tenantId UUID tenanta (przekazywany do action URL)
     * @param baseUrl  bazowy URL aplikacji (np. https://example.ngrok.io)
     * @return TwiML string
     */
    private String buildTwimlForNode(IvrNode node, String callId, UUID tenantId, String baseUrl) {
        return buildTwimlForNode(node, callId, tenantId, baseUrl, null);
    }

    private String buildTwimlForNode(IvrNode node, String callId, UUID tenantId, String baseUrl,
                                     IvrSessionData session) {
        String dtmfActionUrl = baseUrl
            + "/api/telephony/webhook/twilio/dtmf?tenantId=" + tenantId
            + "&callId=" + callId;

        String twiml = switch (node.type()) {
            case MENU -> buildGatherTwiml(node, dtmfActionUrl, false, session);
            case COLLECT_DTMF -> buildGatherTwiml(node, dtmfActionUrl, true, session);
            case PLAY_AUDIO -> buildPlayAudioTwiml(node, session);
            case HANGUP -> "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Hangup/></Response>";
            case VOICEBOT -> buildVoicebotTwiml(node, callId, tenantId, baseUrl, session);
            // SET / IF / SWITCH / QUEUE_TRANSFER są węzłami przejściowymi – silnik przetwarza je
            // synchronicznie i przechodzi do kolejnego węzła. Gdy sesja wciąż istnieje po ich
            // wywołaniu, currentNode wskazuje już na następny węzeł. Ten case jest safety net.
            default -> buildFallbackTwiml();
        };
        String audioPrefix = pendingStateStore.takeAudioPrompt(callId, tenantId).orElse(null);
        if (audioPrefix != null && !audioPrefix.isBlank()) {
            twiml = twiml.replace("<Response>",
                "<Response><Say language=\"pl-PL\">" + escapeXml(audioPrefix) + "</Say>");
        }
        return twiml;
    }

    /**
     * TwiML of a VOICEBOT node. Tenant with an active voicebot configuration ({@link VoicebotAvailability}): the
     * ElevenLabs agent, or the node's queue when the agent cannot be started (never the Whisper path). Others:
     * {@code <Record>} (Whisper).
     */
    private String buildVoicebotTwiml(IvrNode node, String callId, UUID tenantId, String baseUrl,
                                      IvrSessionData session) {
        boolean elevenLabsAvailable = elevenLabsVoicebot != null && voicebotAvailability.isActive(tenantId);
        if (session != null && (session.getBotSessionsUsed() >= MAX_BOT_SESSIONS_PER_CALL
                || session.isBotReentryNeedsInput()
                || (session.getVoicebotVisits() > 0 && !elevenLabsAvailable))) {
            // Bez bota i bez wyjścia fallback: dzięki temu nie ma rekursji między węzłami (BE-336). Powód: limit
            // sesji na połączenie, wejście tu po wyjściu bota bez żadnego wyboru rozmówcy albo bot wyłączony w trakcie
            // połączenia, które już z niego korzystało: nigdy ścieżka Whisper (BE-339).
            log.info("[IVR] VOICEBOT: no new bot session (sessions={}, needsInput={}, available={}) - queueing; "
                            + "callId={}, nodeId={}", session.getBotSessionsUsed(), session.isBotReentryNeedsInput(),
                    elevenLabsAvailable, callId, node.nodeId());
            asTenant(tenantId, () -> queueAfterBot(callId, nodeQueueId(node), session));
            // Not renderPosition(): a session that could not be deleted still points at this node
            return renderAfterIvr(callId, tenantId, baseUrl);
        }
        if (elevenLabsAvailable) {
            String answer = startElevenLabsBot(node, callId, tenantId, baseUrl, session);
            // Taken here, not in buildTwimlForNode, so that the remembered answer is the complete one
            answer = withLeadingSay(answer, pendingStateStore.takeAudioPrompt(callId, tenantId).orElse(null));
            rememberBotAnswer(callId, answer);
            return answer;
        }
        return buildVoicebotRecordTwiml(node, callId, tenantId, baseUrl);
    }

    private String startElevenLabsBot(IvrNode node, String callId, UUID tenantId, String baseUrl,
                                      IvrSessionData session) {
        // Every attempt is a session of the call, a failed one too; the number is stable for repeated requests (BE-339)
        int attempt = 1;
        if (session != null) {
            attempt = session.getBotSessionsUsed() + 1;
            session.setBotSessionsUsed(attempt);
            session.setVoicebotVisits(session.getVoicebotVisits() + 1);
            saveSession(session);
        }
        ElevenLabsVoicebot.ConnectResult connection = connectElevenLabsAgent(node, callId, tenantId, session, attempt);
        boolean skipped = session != null && connection.twiml().isEmpty() && connection.fallbackReason() != null
                && connection.fallbackReason().skippedReason() != null;
        if (skipped) {
            // Skipped because of the concurrency limit or the pause: the bot was never tried, the session is not used
            // and its number is not given to the stage (the next real session takes it)
            session.setBotSessionsUsed(attempt - 1);
            saveSession(session);
        } else if (session != null) {
            // The session was really attempted: an earlier session's data is not the data of this one
            session.clearBotDataVariables();
            session.setBotEscalated(false);
            saveSession(session);
        }
        int stageNumber = skipped ? 0 : attempt;
        if (connection.twiml().isPresent()) {
            // The bot may talk longer than the IVR session lives (BE-336)
            if (session != null) {
                saveSession(session, botSessionTtl());
            }
            String twiml = connection.twiml().get();
            return node.prompt() == null || node.prompt().isBlank()
                    ? twiml
                    : withLeadingSay(twiml, session != null
                            ? resolveVariables(node.prompt(), session) : node.prompt());
        }
        IvrOption fallbackExit = node.findOption(BotExit.FALLBACK.optionKey());
        if (hasTarget(fallbackExit) && session != null && session.getContactId() != null
                && tenantId.equals(session.getTenantId())) {
            int failedAttempt = stageNumber;
            asTenant(tenantId, () -> followFallbackExit(
                    node, callId, session, fallbackExit.nextNodeId(), connection.fallbackReason(), failedAttempt));
            return renderPosition(callId, tenantId, baseUrl);
        }
        return queueWithoutElevenLabs(node, callId, tenantId, session, connection.fallbackReason(), stageNumber);
    }

    private boolean isAtElevenLabsBot(IvrSessionData session, UUID tenantId) {
        if (elevenLabsVoicebot == null || !tenantId.equals(session.getTenantId())) {
            return false;
        }
        boolean atVoicebotNode = resolveIvrTree(tenantId, session.getIvrId())
                .map(IvrTree::getDefinition)
                .flatMap(definition -> definition.findNode(session.getCurrentNodeId()))
                .filter(node -> node.type() == IvrNodeType.VOICEBOT)
                .isPresent();
        return atVoicebotNode
                && (session.getVoicebotVisits() > 0 || voicebotAvailability.isActive(tenantId));
    }

    private void rememberBotAnswer(String callId, String twiml) {
        try {
            stringRedisTemplate.opsForValue().set(BOT_ANSWER_PREFIX + callId, twiml, BOT_ANSWER_TTL);
        } catch (Exception e) {
            log.warn("[IVR] Bot answer not remembered: callId={}, error={}", callId, e.getClass().getSimpleName());
        }
    }

    private void forgetBotAnswer(String callId) {
        try {
            stringRedisTemplate.delete(BOT_ANSWER_PREFIX + callId);
        } catch (Exception e) {
            log.warn("[IVR] Bot answer not removed: callId={}, error={}", callId, e.getClass().getSimpleName());
        }
    }

    /** The first request may still be registering the call with the agent, so wait for its answer. */
    private Optional<String> awaitBotAnswer(String callId) {
        long deadline = System.nanoTime() + BOT_ANSWER_WAIT.toNanos();
        String answer = stringRedisTemplate.opsForValue().get(BOT_ANSWER_PREFIX + callId);
        while (answer == null && System.nanoTime() < deadline) {
            try {
                Thread.sleep(BOT_ANSWER_POLL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            answer = stringRedisTemplate.opsForValue().get(BOT_ANSWER_PREFIX + callId);
        }
        return Optional.ofNullable(answer);
    }

    /** The bot was not started and the node has a "fallback" output: no announcement, no queue (BE-336). */
    private void followFallbackExit(IvrNode node, String callId, IvrSessionData session, String targetNodeId,
                                    ElevenLabsEscalationService.FallbackReason reason, int sessionNumber) {
        UUID contactId = session.getContactId();
        UUID tenantId = session.getTenantId();
        try {
            IvrTree tree = resolveIvrTree(tenantId, session.getIvrId()).orElse(null);
            Map<String, Object> stage = new HashMap<>();
            stage.put("bot_provider", "ELEVENLABS");
            stage.put("outcome", "FALLBACK");
            if (sessionNumber > 0) {
                stage.put(ContactEventService.VOICEBOT_SESSION_KEY, sessionNumber);
            }
            if (reason.skippedReason() != null) {
                stage.put("bot_skipped_reason", reason.skippedReason());
            }
            contactEventService.openVoicebot(contactId, tenantId, tree != null ? tree.getIvrId() : null,
                    tree != null ? tree.getName() : null, stage);
            contactEventService.closeVoicebotIfOpen(contactId, tenantId);
            session.setBotQueueId(resolveEscalationQueueId(node, callId, tenantId));
            saveSession(session);
            if (tree == null || tree.getDefinition() == null) {
                queueAfterBot(callId, nodeQueueId(node), session);
                return;
            }
            BotIvrVariables.apply(session, node, BotData.EMPTY);
            // No caller input led here: a return to the bot needs a choice first (BE-339)
            session.setBotReentryNeedsInput(true);
            transitionToNextNode(callId, targetNodeId, session, tree);
        } catch (Exception e) {
            log.error("[IVR] VOICEBOT fallback exit failed: callId={}, error={}", callId, e.getMessage(), e);
            queueAfterBot(callId, nodeQueueId(node), session);
        }
    }

    // =========================================================================
    // Powrót do IVR po bocie (BE-336)
    // =========================================================================

    @Override
    public BotExitState botExitState(UUID tenantId, UUID ivrTreeId, String nodeId, BotExit exit) {
        if (ivrTreeId == null || nodeId == null) {
            return BotExitState.NOT_CONFIGURED;
        }
        IvrNode node = resolveIvrTree(tenantId, ivrTreeId)
                .map(IvrTree::getDefinition)
                .flatMap(definition -> definition.findNode(nodeId))
                .orElse(null);
        if (node == null) {
            return BotExitState.NODE_GONE;
        }
        return hasTarget(node.findOption(exit.optionKey()))
                ? BotExitState.CONFIGURED : BotExitState.NOT_CONFIGURED;
    }

    @Override
    public Set<String> botVariables(UUID tenantId, UUID ivrTreeId, String nodeId) {
        if (ivrTreeId == null || nodeId == null) {
            return Set.of();
        }
        return resolveIvrTree(tenantId, ivrTreeId)
                .map(IvrTree::getDefinition)
                .flatMap(definition -> definition.findNode(nodeId))
                .map(IvrNode::botVariables)
                .<Set<String>>map(HashSet::new)
                .orElse(Set.of());
    }

    @Override
    public String resumeAfterBot(BotResume resume) {
        String callId = resume.callSid();
        UUID tenantId = resume.tenantId();
        String[] twiml = new String[1];
        asTenant(tenantId, () -> {
            IvrSessionData session = loadSession(callId);
            boolean usable = session != null && tenantId.equals(session.getTenantId())
                    && resume.contactId().equals(session.getContactId());
            if (!usable) {
                log.warn("[IVR] No IVR session after the bot - queueing; callId={}", callId);
                session = new IvrSessionData(callId, resume.ivrTreeId(), resume.nodeId(), tenantId);
                session.setContactId(resume.contactId());
                session.setTwimlMode(true);
                applyCustomerData(session, resume.contactId(), null);
            }
            forgetBotAnswer(callId);
            session.setVoicebotVisits(Math.max(1, session.getVoicebotVisits()));
            // A session of an earlier version has no number: it counts as one
            session.setBotSessionsUsed(Math.max(session.getBotSessionsUsed(), Math.max(1, resume.sessionNumber())));
            session.setBotQueueId(resume.queueId());
            session.setBotEscalated(resume.exit() == BotExit.ESCALATE);
            // No caller input has led to the node the IVR goes to: another bot needs a choice first (BE-339). After
            // "escalate" the caller asked for a consultant, after "next" a tree that leads straight back would only
            // burn the sessions; botEscalated stays as set above (it is not cleared by this rule).
            session.setBotReentryNeedsInput(true);
            // Also for a path that queues without applying the data to the tree (BE-345)
            rememberForHandover(session, resume);
            try {
                saveSession(session);
                IvrTree tree = usable ? resolveIvrTree(tenantId, session.getIvrId()).orElse(null) : null;
                IvrOption exit = tree == null || tree.getDefinition() == null ? null
                        : tree.getDefinition().findNode(resume.nodeId())
                                .map(node -> node.findOption(resume.exit().optionKey()))
                                .orElse(null);
                if (hasTarget(exit)) {
                    BotIvrVariables.apply(session,
                            tree.getDefinition().findNode(resume.nodeId()).orElseThrow(), resume.data());
                    transitionToNextNode(callId, exit.nextNodeId(), session, tree);
                } else {
                    queueAfterBot(callId, resume.queueId(), session);
                }
            } catch (Exception | StackOverflowError e) {
                log.error("[IVR] Resume after the bot failed - queueing; callId={}, error={}",
                        callId, e.toString(), e);
                queueAfterBot(callId, resume.queueId(), session);
            }
            twiml[0] = renderPosition(callId, tenantId, resume.baseUrl());
        });
        return twiml[0];
    }

    /**
     * Sets the {@code customer_*} variables: the customer linked to the contact, else the one with the caller's
     * number. When several customers have that number, nobody knows who calls and the variables stay empty, also with
     * a linked customer: inbound calls are linked to any of them. Only an outbound contact's customer was chosen
     * explicitly. Never throws and logs no value: the call goes on with empty variables.
     */
    private void applyCustomerData(IvrSessionData session, UUID contactId, String callerNumber) {
        Customer[] customer = new Customer[1];
        String[] number = {callerNumber};
        UUID tenantId = session.getTenantId();
        if (customerService != null && tenantId != null) {
            try {
                asTenant(tenantId, () -> {
                    UUID customerId = null;
                    boolean outbound = false;
                    if (contactId != null) {
                        Optional<Contact> contact = contactService.findContactEntity(contactId, tenantId);
                        customerId = contact.map(Contact::getCustomerId).orElse(null);
                        number[0] = contact.map(Contact::getRemoteAddress).orElse(callerNumber);
                        outbound = contact.map(c -> "OUTBOUND".equals(c.getDirection())).orElse(false);
                    }
                    boolean hasNumber = number[0] != null && !number[0].isBlank();
                    if (hasNumber && !(outbound && customerId != null)
                            && customerService.countByPhoneNumber(number[0], tenantId) > 1) {
                        return;
                    }
                    if (customerId != null) {
                        // An anonymized or deleted customer is not looked for again by the number
                        customer[0] = customerService.findById(customerId, tenantId).orElse(null);
                    } else if (hasNumber) {
                        customer[0] = customerService.findByPhoneNumber(number[0], tenantId).orElse(null);
                    }
                });
            } catch (Exception e) {
                log.warn("[IVR] Customer data not loaded: callId={}, error={}",
                        session.getCallId(), e.getClass().getSimpleName());
            }
        }
        try {
            CustomerIvrVariables.apply(session, customer[0], number[0]);
        } catch (Exception e) {
            // Unexpected JSONB content, e.g. a number among the phones. Class name only: the message may quote data
            log.warn("[IVR] Customer data not usable: callId={}, error={}",
                    session.getCallId(), e.getClass().getSimpleName());
            CustomerIvrVariables.apply(session, null, null);
        }
    }

    private void rememberForHandover(IvrSessionData session, BotResume resume) {
        try {
            BotIvrVariables.remember(session, botVariables(resume.tenantId(), resume.ivrTreeId(), resume.nodeId()),
                    resume.data());
        } catch (Exception e) {
            log.warn("[IVR] Bot data not kept for the consultant; callId={}, error={}",
                    resume.callSid(), e.getClass().getSimpleName());
        }
    }

    // =========================================================================
    // Data for the consultant (BE-345)
    // =========================================================================

    @Override
    public void captureHandoverData(UUID tenantId, UUID contactId, String callId, UUID ivrTreeId, BotData latest) {
        try {
            asTenant(tenantId, () -> {
                IvrSessionData session = loadSession(callId);
                if (session != null && !(tenantId.equals(session.getTenantId())
                        && contactId.equals(session.getContactId()))) {
                    session = null;
                }
                UUID treeId = ivrTreeId != null || session == null ? ivrTreeId : session.getIvrId();
                captureHandover(tenantId, contactId, treeId, session, latest);
            });
        } catch (Exception e) {
            log.warn("[IVR] Data for the consultant not captured: contactId={}, error={}",
                    contactId, e.getClass().getSimpleName());
        }
    }

    /** Never throws: it must not stop a call on its way to the queue. No values in the log. */
    private void captureHandover(UUID tenantId, UUID contactId, UUID ivrTreeId, IvrSessionData session,
                                 BotData latest) {
        if (handoverData == null || ivrTreeId == null) {
            return;
        }
        try {
            resolveIvrTree(tenantId, ivrTreeId).ifPresent(tree -> handoverData.capture(tenantId, contactId,
                    BotHandoverData.collect(tree.getDefinition(), session, latest)));
        } catch (Exception e) {
            log.warn("[IVR] Data for the consultant not captured: contactId={}, error={}",
                    contactId, e.getClass().getSimpleName());
        }
    }

    /** TwiML of where the call stands after the nodes have been executed; runs no node logic of its own. */
    private String renderPosition(String callId, UUID tenantId, String baseUrl) {
        IvrSessionData session = loadSession(callId);
        if (session != null) {
            IvrNode node = resolveIvrTree(session.getTenantId(), session.getIvrId())
                    .map(IvrTree::getDefinition)
                    .flatMap(definition -> definition.findNode(session.getCurrentNodeId()))
                    .orElse(null);
            if (node != null) {
                return buildTwimlForNode(node, callId, tenantId, baseUrl, session);
            }
            asTenant(tenantId, () -> queueAfterBot(callId, null, session));
        }
        return renderAfterIvr(callId, tenantId, baseUrl);
    }

    /** TwiML of a call that has left the IVR: the queue, the hang-up, or the apology when there is neither. */
    private String renderAfterIvr(String callId, UUID tenantId, String baseUrl) {
        String audio = pendingStateStore.takeAudioPrompt(callId, tenantId).orElse("");
        Optional<IvrPendingStateStore.PendingConference> conference =
                pendingStateStore.takeConference(callId, tenantId);
        if (conference.isPresent()) {
            IvrPendingStateStore.PendingConference pc = conference.get();
            return withLeadingSay(
                    buildWaitInConferenceTwiml(pc.contactId(), pc.queueId(), tenantId, baseUrl, pc.prompt()), audio);
        }
        return pendingStateStore.takeHangupPrompt(callId, tenantId)
                .map(prompt -> withLeadingSay(buildHangupTwiml(prompt), audio))
                .orElse(UNAVAILABLE_TWIML);
    }

    /** Queue transfer outside the tree: {@code preferredQueueId}, else the bot's queue, else the default one. */
    private void queueAfterBot(String callId, UUID preferredQueueId, IvrSessionData session) {
        UUID tenantId = session.getTenantId();
        UUID queueId = existingQueue(preferredQueueId, tenantId)
                .or(() -> existingQueue(session.getBotQueueId(), tenantId))
                .orElse(null);
        if (queueId == null) {
            fallbackToDefaultQueue(callId, tenantId);
            return;
        }
        executeQueueTransfer(callId, new IvrNode("voicebot_auto_transfer", IvrNodeType.QUEUE_TRANSFER,
                null, null, null, queueId.toString(), 0, 0, null, 0, 0, null, null, null, null), session);
    }

    private Optional<UUID> existingQueue(UUID queueId, UUID tenantId) {
        return queueId != null && queueService.findQueueEntity(queueId, tenantId).isPresent()
                ? Optional.of(queueId) : Optional.empty();
    }

    /** PLAY_AUDIO bez dalszego ciągu po bocie: po eskalacji kolejka, inaczej komunikat i zakończenie kontaktu. */
    private void endAfterBot(String callId, IvrNode node, IvrSessionData session) {
        if (session.isBotEscalated()) {
            keepPrompt(callId, node, session);
            queueAfterBot(callId, null, session);
        } else {
            executeHangup(callId, node, session);
        }
    }

    /** Zapamiętuje komunikat PLAY_AUDIO dla następnego TwiML; po bocie kolejne komunikaty się sumują. */
    private void keepPrompt(String callId, IvrNode node, IvrSessionData session) {
        if (node.prompt() == null || node.prompt().isBlank()) {
            return;
        }
        String prompt = resolveVariables(node.prompt(), session);
        if (session.getVoicebotVisits() > 0) {
            prompt = pendingStateStore.takeAudioPrompt(callId, session.getTenantId())
                    .map(earlier -> earlier + " ")
                    .orElse("") + prompt;
            prompt = BotIvrVariables.truncate(prompt, MAX_SAY_LENGTH);
        }
        pendingStateStore.saveAudioPrompt(callId, session.getTenantId(), prompt);
    }

    private static boolean hasTarget(IvrOption option) {
        return option != null && option.nextNodeId() != null && !option.nextNodeId().isBlank();
    }

    private Duration botSessionTtl() {
        Duration slotTtl = voicebotPlatform != null ? voicebotPlatform.getSlotTtl() : null;
        return slotTtl != null && slotTtl.compareTo(SESSION_TTL) > 0 ? slotTtl : SESSION_TTL;
    }

    /** Webhooki wywołują silnik bez TenantContext; zapis kontaktu i zdarzeń wymaga tenanta (RLS). */
    private static void asTenant(UUID tenantId, Runnable task) {
        boolean wasSet = TenantContext.isSet();
        try {
            if (!wasSet) {
                TenantContext.setTenantId(tenantId);
            }
            task.run();
        } finally {
            if (!wasSet) {
                TenantContext.clear();
            }
        }
    }

    private String withLeadingSay(String twiml, String text) {
        int start = twiml.indexOf("<Response");
        if (text == null || text.isBlank() || start < 0) {
            return twiml;
        }
        int end = twiml.indexOf('>', start) + 1;
        return twiml.substring(0, end) + "<Say language=\"pl-PL\">" + escapeXml(text) + "</Say>"
                + twiml.substring(end);
    }

    /**
     * BE-308. Without a contact nobody can be assigned to the call (routing drops unknown contacts), so waiting in
     * a queue would never end: the caller is asked to call again instead.
     */
    private String queueWithoutElevenLabs(IvrNode node, String callId, UUID tenantId, IvrSessionData session,
                                          ElevenLabsEscalationService.FallbackReason reason, int sessionNumber) {
        if (session != null && session.getContactId() != null && tenantId.equals(session.getTenantId())) {
            ElevenLabsBotSession botSession = new ElevenLabsBotSession(tenantId, session.getContactId(), callId,
                    nodeQueueId(node), null, null, null, sessionNumber, Instant.now());
            ElevenLabsEscalationService.Fallback fallback = elevenLabsEscalation.getObject()
                    .fallbackToQueue(botSession, reason);
            if (fallback.twiml() != null) {
                return fallback.twiml();
            }
            if (fallback.status() == ElevenLabsEscalationService.FallbackStatus.ERROR) {
                Optional<String> retry = elevenLabsVoicebot.retryQueueingTwiml(botSession);
                if (retry.isPresent()) {
                    return retry.get();
                }
            }
        }
        log.error("[IVR] VOICEBOT: bot unavailable and the caller cannot be queued; callId={}", callId);
        return buildHangupTwiml("Przepraszamy, nie możemy teraz połączyć z konsultantem. Prosimy zadzwonić później.");
    }

    /** The queue configured on the node, null when there is none or the value is not a UUID. */
    private UUID nodeQueueId(IvrNode node) {
        if (node.queueId() != null && !node.queueId().isBlank()) {
            try {
                return UUID.fromString(node.queueId());
            } catch (IllegalArgumentException e) {
                log.debug("[IVR] VOICEBOT: queueId is not a UUID; nodeId={}", node.nodeId());
            }
        }
        return null;
    }

    private ElevenLabsVoicebot.ConnectResult connectElevenLabsAgent(IvrNode node, String callId, UUID tenantId,
                                                                    IvrSessionData session, int sessionNumber) {
        if (session == null || session.getContactId() == null || !tenantId.equals(session.getTenantId())) {
            log.warn("[IVR] VOICEBOT: no contact for this call - ElevenLabs agent skipped; callId={}", callId);
            return ElevenLabsVoicebot.ConnectResult.notConnected(ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE);
        }
        // The voice webhook has already cleared TenantContext at this point.
        boolean wasTenantContextSet = TenantContext.isSet();
        try {
            if (!wasTenantContextSet) {
                TenantContext.setTenantId(tenantId);
            }
            IvrTree tree = resolveIvrTree(tenantId, session.getIvrId()).orElse(null);
            session.setBotQueueId(resolveEscalationQueueId(node, callId, tenantId));
            return elevenLabsVoicebot.connect(new ElevenLabsVoicebot.Handoff(
                    tenantId, session.getContactId(), callId,
                    session.getBotQueueId(),
                    tree != null ? tree.getIvrId() : null,
                    tree != null ? tree.getName() : null,
                    node.nodeId(), sessionNumber, BotDynamicVariables.build(session, node)));
        } catch (Exception e) {
            log.error("[IVR] VOICEBOT: ElevenLabs handoff failed; callId={}, error={}", callId, e.getMessage(), e);
            return ElevenLabsVoicebot.ConnectResult.notConnected(ElevenLabsEscalationService.FallbackReason.BOT_UNAVAILABLE);
        } finally {
            if (!wasTenantContextSet) {
                TenantContext.clear();
            }
        }
    }

    /** The node's queue, or the tenant's default queue when the node has none; null without any queue. */
    private UUID resolveEscalationQueueId(IvrNode node, String callId, UUID tenantId) {
        UUID queueId = nodeQueueId(node);
        if (queueId != null && queueService.findQueueEntity(queueId, tenantId).isPresent()) {
            return queueId;
        }
        UUID defaultQueueId = findDefaultQueue(tenantId).map(Queue::getQueueId).orElse(null);
        log.warn("[IVR] VOICEBOT: node without a usable queue - escalation goes to the default queue; " +
                 "callId={}, nodeId={}, defaultQueueId={}", callId, node.nodeId(), defaultQueueId);
        return defaultQueueId;
    }

    /**
     * Buduje TwiML {@code <Record>} dla węzła VOICEBOT.
     *
     * <p>Twilio nagrywa wypowiedź dzwoniącego (max 30s, beep na początku) i wysyła
     * nagranie jako callback POST na endpoint {@code /voicebot-recording}.
     * Silnik IVR kontynuuje przepływ dopiero po odebraniu callbacku nagrania –
     * nigdy wcześniej. Odpowiedź TwiML z tego endpointu decyduje co Twilio zrobi dalej.
     *
     * <p>Uwaga: {@code recordingStatusCallback} kieruje do istniejącego endpointu
     * {@code /recording} który obsługuje zapis nagrania konferencji. Voicebot używa
     * oddzielnego parametru {@code action} – to jest główny callback po zakończeniu nagrania.
     *
     * @param node     węzeł VOICEBOT
     * @param callId   Twilio Call SID
     * @param tenantId UUID tenanta
     * @param baseUrl  publiczny bazowy URL aplikacji
     * @return TwiML string z {@code <Record>}
     */
    private String buildVoicebotRecordTwiml(IvrNode node, String callId, UUID tenantId, String baseUrl) {
        return buildVoicebotRecordTwiml(node, callId, tenantId, baseUrl, null);
    }

    /**
     * Buduje TwiML dla węzła VOICEBOT z opcjonalną odpowiedzią voicebota przed {@code <Record>}.
     *
     * <p>Gdy {@code responseText} nie jest null/blank, dodaje {@code <Say>} z odpowiedzią
     * voicebota PRZED nowym {@code <Record>} (kolejna tura multi-turn dialogu).
     * Gdy {@code responseText} jest null/blank, dodaje {@code <Say>} z promptem węzła
     * (pierwsza tura – standardowe zachowanie).
     *
     * @param node         węzeł VOICEBOT z konfiguracją
     * @param callId       Twilio Call SID
     * @param tenantId     UUID tenanta
     * @param baseUrl      publiczny bazowy URL aplikacji
     * @param responseText opcjonalna odpowiedź voicebota (kolejne tury); null → użyj promptu
     * @return TwiML string z {@code <Say>} + {@code <Record>}
     */
    private String buildVoicebotRecordTwiml(IvrNode node, String callId, UUID tenantId, String baseUrl,
                                             String responseText) {
        IvrSessionData voicebotSession = loadSession(callId);
        if (voicebotSession != null && voicebotSession.getContactId() != null) {
            IvrTree voicebotTree = resolveIvrTree(tenantId, voicebotSession.getIvrId()).orElse(null);
            // Every turn opens a stage, so the previous turn's one ends here.
            contactEventService.closeVoicebotIfOpen(voicebotSession.getContactId(), tenantId);
            contactEventService.openVoicebot(voicebotSession.getContactId(), tenantId,
                voicebotTree != null ? voicebotTree.getIvrId() : null,
                voicebotTree != null ? voicebotTree.getName() : null);
        }

        String voicebotRecordingActionUrl = baseUrl
            + "/api/telephony/webhook/twilio/voicebot-recording?tenantId=" + tenantId
            + "&callId=" + callId;
        String recordingStatusCallbackUrl = baseUrl
            + "/api/telephony/webhook/twilio/recording?tenantId=" + tenantId;

        // Pierwsza tura: użyj promptu węzła; kolejne tury: użyj odpowiedzi voicebota
        String prompt = voicebotSession != null ? resolveVariables(node.prompt(), voicebotSession) : node.prompt();
        String sayText = (responseText != null && !responseText.isBlank())
            ? responseText
            : ((prompt != null && !prompt.isBlank()) ? prompt : "Proszę mówić po sygnale.");

        int maxLength = node.timeoutSeconds() > 0 ? Math.min(node.timeoutSeconds(), 120) : 30;

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>");
        sb.append("<Say voice=\"Polly.Ewa\" language=\"pl-PL\">")
            .append(escapeXml(sayText))
            .append("</Say>");
        sb.append("<Record");
        sb.append(" action=\"").append(escapeXml(voicebotRecordingActionUrl)).append("\"");
        sb.append(" method=\"POST\"");
        sb.append(" maxLength=\"").append(maxLength).append("\"");
        sb.append(" playBeep=\"true\"");
        sb.append(" timeout=\"5\"");
        sb.append(" recordingStatusCallback=\"").append(escapeXml(recordingStatusCallbackUrl)).append("\"");
        sb.append(" recordingStatusCallbackMethod=\"POST\"");
        sb.append("/>");
        sb.append("</Response>");
        return sb.toString();
    }

    /**
     * Buduje TwiML z {@code <Gather>} dla węzłów MENU i COLLECT_DTMF.
     *
     * @param node          węzeł IVR
     * @param dtmfActionUrl URL do wywołania po zebraniu DTMF
     * @param multiDigit    true = zbieranie wielu cyfr (COLLECT_DTMF), false = jeden klawisz (MENU)
     * @return TwiML string
     */
    private String buildGatherTwiml(IvrNode node, String dtmfActionUrl, boolean multiDigit,
                                    IvrSessionData session) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>");
        sb.append("<Gather action=\"").append(escapeXml(dtmfActionUrl)).append("\"");
        sb.append(" method=\"POST\"");
        // actionOnEmptyResult="true" – domyślnie Twilio NIE wywołuje action URL przy ciszy,
        // więc timeout/maxRetries z konfiguracji węzła nigdy by się nie uruchomiły, a połączenie
        // kończyłoby się od razu po wygaśnięciu <Gather>.
        sb.append(" actionOnEmptyResult=\"true\"");
        // Minimalny timeout to 10s – Twilio musi mieć wystarczająco czasu aby odebrać odpowiedź
        sb.append(" timeout=\"").append(Math.max(node.timeoutSeconds(), 10)).append("\"");
        if (multiDigit) {
            sb.append(" numDigits=\"").append(node.maxDigits()).append("\"");
            if (node.finishOnKey() != null && !node.finishOnKey().isEmpty()) {
                sb.append(" finishOnKey=\"").append(node.finishOnKey()).append("\"");
            }
        }
        else {
            sb.append(" numDigits=\"1\"");
        }
        sb.append(">");
        // Prompt: preferuj tekst prompt, fallback na pusty (TTS z audioId obsługiwany osobno)
        if (node.prompt() != null && !node.prompt().isBlank()) {
            String resolvedPrompt = session != null ? resolveVariables(node.prompt(), session) : node.prompt();
            sb.append("<Say language=\"pl-PL\">")
                .append(escapeXml(resolvedPrompt))
                .append("</Say>");
        }
        sb.append("</Gather>");
        sb.append("</Response>");
        return sb.toString();
    }

    /**
     * Buduje TwiML z {@code <Say>} lub {@code <Pause>} dla węzła PLAY_AUDIO (terminal – bez opcji next).
     */
    private String buildPlayAudioTwiml(IvrNode node, IvrSessionData session) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>");
        if (node.prompt() != null && !node.prompt().isBlank()) {
            String resolvedPrompt = session != null ? resolveVariables(node.prompt(), session) : node.prompt();
            sb.append("<Say language=\"pl-PL\">")
                .append(escapeXml(resolvedPrompt))
                .append("</Say>");
        } else {
            sb.append("<Pause length=\"1\"/>");
        }
        sb.append("</Response>");
        return sb.toString();
    }

    /**
     * TwiML fallback – informuje o błędzie technicznym i rozłącza.
     */
    private String buildFallbackTwiml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<Response>"
            + "<Say language=\"pl-PL\">Przepraszamy, wystąpił błąd techniczny. "
            + "Spróbuj ponownie później.</Say>"
            + "<Hangup/>"
            + "</Response>";
    }

    /**
     * TwiML sygnalizujący zakończenie przepływu IVR (połączenie przekazane do kolejki).
     * Używany jako fallback gdy brak contactId lub gdy sesja zakończona przez HANGUP.
     */
    private String buildCompletedTwiml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<Response>"
            + "<Say language=\"pl-PL\">Łączymy z konsultantem. Proszę czekać.</Say>"
            + "<Pause length=\"30\"/>"
            + "</Response>";
    }

    private String buildHangupTwiml(String prompt) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>");
        if (!prompt.isBlank()) {
            sb.append("<Say language=\"pl-PL\">").append(escapeXml(prompt)).append("</Say>");
        }
        sb.append("<Hangup/></Response>");
        return sb.toString();
    }

    /**
     * Buduje TwiML kierujący klienta do nazwanej konferencji Twilio w trybie oczekiwania.
     *
     * <p>Klient wchodzi do konferencji o nazwie {@code contact-{contactId}} z parametrem
     * {@code startConferenceOnEnter="false"} – konferencja nie startuje dopóki agent
     * (moderator) nie dołączy. Nagranie startuje od momentu wejścia agenta.
     *
     * <p>Agent wchodzi do tej samej konferencji przez {@link com.contactcenter.domain.telephony.TwilioTelephonyAdapter#answerCall}
     * z parametrem {@code startConferenceOnEnter="true"}.
     *
     * <p>Parametr {@code queueId} jest dołączany do {@code waitUrl} jako query param, co pozwala
     * endpointowi hold-music odczytać EWT z Redis i odtwarzać dzwoniącemu szacowany czas oczekiwania.
     *
     * @param contactId UUID kontaktu – podstawa nazwy konferencji
     * @param queueId   UUID kolejki – przekazywany do waitUrl dla odczytu EWT z Redis (może być null)
     * @param tenantId  UUID tenanta – przekazywany jako parametr do recordingStatusCallback
     * @param baseUrl   publiczny bazowy URL aplikacji
     * @return TwiML z {@code <Conference>} w trybie oczekiwania
     */
    private String buildWaitInConferenceTwiml(UUID contactId, UUID queueId, UUID tenantId, String baseUrl) {
        return buildWaitInConferenceTwiml(contactId, queueId, tenantId, baseUrl, null);
    }

    private String buildWaitInConferenceTwiml(UUID contactId, UUID queueId, UUID tenantId, String baseUrl, String customPrompt) {
        String conferenceName = "contact-" + contactId.toString();
        String recordingCallbackUrl = baseUrl
            + "/api/telephony/webhook/twilio/recording?tenantId=" + tenantId.toString();
        String conferenceStatusCallbackUrl = baseUrl
            + "/api/telephony/webhook/twilio/conference?tenantId=" + tenantId.toString();
        String waitUrl = baseUrl + "/api/telephony/hold-music"
            + (queueId != null ? "?queueId=" + queueId.toString() : "");
        String sayText = (customPrompt != null && !customPrompt.isBlank())
            ? customPrompt
            : "Łączymy z konsultantem, proszę czekać.";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<Response>"
            + "<Say language=\"pl-PL\">" + escapeXml(sayText) + "</Say>"
            + "<Dial>"
            + "<Conference"
            + " startConferenceOnEnter=\"false\""
            + " endConferenceOnExit=\"true\""
            + " record=\"record-from-start\""
            + " recordingStatusCallback=\"" + recordingCallbackUrl + "\""
            + " recordingStatusCallbackMethod=\"POST\""
            + " statusCallback=\"" + conferenceStatusCallbackUrl + "\""
            + " statusCallbackEvent=\"end\""
            + " statusCallbackMethod=\"POST\""
            + " waitUrl=\"" + waitUrl + "\""
            + " waitMethod=\"GET\">"
            + conferenceName
            + "</Conference>"
            + "</Dial>"
            + "</Response>";
    }

    /**
     * Escapuje znaki specjalne XML w wartościach atrybutów i treści elementów.
     */
    private String escapeXml(String text) {
        if (text == null)
            return "";
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;");
    }

    /**
     * Obsługuje wejście DTMF w trybie zbierania cyfr (węzeł COLLECT_DTMF).
     *
     * <p>Możliwe scenariusze:
     * <ul>
     *   <li>"timeout" (brak wejścia) – licz próby; po wyczerpaniu {@code maxRetries}
     *       przejście do wyjścia "timeout" węzła (tak samo jak w MENU)</li>
     *   <li>klawisz równy {@code finishOnKey} – kończy zbieranie i przechodzi do opcji "success"</li>
     *   <li>cyfra – dodaje do bufora; po osiągnięciu {@code maxDigits} auto-zakończenie</li>
     * </ul>
     */
    private void handleCollectDtmfInput(String callId, String dtmfKey,
                                         IvrSessionData session, IvrTree ivr) {
        String collectNodeId = session.getCollectingDtmfForNodeId();
        IvrNode collectNode = ivr.getDefinition().findNode(collectNodeId).orElse(null);

        if (collectNode == null) {
            log.error("[IVR] COLLECT_DTMF: węzeł zbierania nie istnieje: nodeId={}, callId={}",
                    collectNodeId, callId);
            fallbackToDefaultQueue(callId, session.getTenantId());
            return;
        }

        // --- Obsługa braku wejścia (timeout / no-input) ---
        if ("timeout".equals(dtmfKey) || "no-input".equals(dtmfKey) || dtmfKey.isEmpty()) {
            handleCollectRetryOrTimeoutExit(callId, dtmfKey, collectNode, session, ivr);
            return;
        }

        // --- Obsługa finishOnKey (np. "#") ---
        String finishOnKey = collectNode.finishOnKey();
        if (!finishOnKey.isEmpty() && finishOnKey.equals(dtmfKey)) {
            String collected = session.getDtmfBuffer();
            log.debug("[IVR] COLLECT_DTMF: finishOnKey='{}' – zebrano='{}', callId={}",
                    finishOnKey, loggable(collectNode.variableName(), collected, session, ivr), callId);
            finishDtmfCollection(callId, collected, collectNode, session, ivr);
            return;
        }

        // W trybie TwiML Twilio dostarcza kompletny zebrany ciąg w jednym żądaniu
        if (session.isTwimlMode()) {
            // Mniej cyfr niż minDigits – Gather wygasł zanim dzwoniący skończył wpisywać.
            // Traktuj jak "timeout" zamiast fałszywie kończyć zbieranie jako "success".
            if (dtmfKey.length() < collectNode.minDigits()) {
                log.debug("[IVR] COLLECT_DTMF: zebrano '{}' (<{} minDigits) przed timeoutem; callId={}",
                        loggable(collectNode.variableName(), dtmfKey, session, ivr), collectNode.minDigits(), callId);
                handleCollectRetryOrTimeoutExit(callId, "timeout", collectNode, session, ivr);
                return;
            }
            finishDtmfCollection(callId, dtmfKey, collectNode, session, ivr);
            return;
        }

        // --- Akumulacja cyfry (tryb non-TwiML: cyfry napływają jedna po jednej) ---
        session.appendDtmfDigit(dtmfKey);
        String buffer = session.getDtmfBuffer();
        log.debug("[IVR] COLLECT_DTMF: bufor='{}' ({}/{}), callId={}",
                loggable(collectNode.variableName(), buffer, session, ivr), buffer.length(), collectNode.maxDigits(),
                callId);

        if (buffer.length() >= collectNode.maxDigits()) {
            // Osiągnięto maxDigits – automatyczne zakończenie zbierania
            log.debug("[IVR] COLLECT_DTMF: maxDigits={} osiągnięte – kończę zbieranie; callId={}",
                    collectNode.maxDigits(), callId);
            finishDtmfCollection(callId, buffer, collectNode, session, ivr);
        } else {
            // Czekaj na kolejne cyfry
            saveSession(session);
        }
    }

    /**
     * Obsługuje brak wejścia (timeout) w węźle COLLECT_DTMF.
     *
     * <p>Liczy próby; dopóki nie osiągnięto {@code maxRetries}, ponawia węzeł (odtwarza
     * komunikat i rozpoczyna zbieranie od nowa). Po wyczerpaniu prób przechodzi na wyjście
     * "timeout" węzła (jeśli skonfigurowane), w przeciwnym razie kieruje na domyślną kolejkę.
     * Zasada działania identyczna jak w węźle MENU ({@link #handleMenuRetryOrTimeoutExit}).
     */
    private void handleCollectRetryOrTimeoutExit(String callId, String dtmfKey,
                                                  IvrNode collectNode, IvrSessionData session, IvrTree ivr) {
        session.incrementRetryCount();
        if (session.getRetryCount() < collectNode.maxRetries()) {
            log.debug("[IVR] COLLECT_DTMF: brak wejścia ('{}') dla węzła: nodeId={}, retry={}/{}",
                    dtmfKey, collectNode.nodeId(), session.getRetryCount(), collectNode.maxRetries());
            session.clearDtmfCollection();
            saveSession(session);
            executeNode(callId, collectNode, session, session.isTwimlMode());
            return;
        }

        log.warn("[IVR] COLLECT_DTMF: przekroczono liczbę prób (brak wejścia) dla węzła: nodeId={}, callId={}",
                collectNode.nodeId(), callId);
        session.clearDtmfCollection();
        IvrOption timeoutOption = collectNode.findOption("timeout");
        if (hasTarget(timeoutOption)) {
            transitionToNextNode(callId, timeoutOption.nextNodeId(), session, ivr);
        } else {
            saveSession(session);
            fallbackToDefaultQueue(callId, session.getTenantId());
        }
    }

    /**
     * Finalizuje zbieranie cyfr: zapisuje zmienną sesji, czyści stan COLLECT_DTMF
     * i przechodzi do opcji "success" węzła.
     */
    private void finishDtmfCollection(String callId, String collected,
                                       IvrNode collectNode, IvrSessionData session, IvrTree ivr) {
        // Zapisz zebraną wartość do zmiennych sesji
        if (collectNode.variableName() != null && !collectNode.variableName().isBlank()) {
            session.setVariable(collectNode.variableName(), collected);
            log.info("[IVR] COLLECT_DTMF: zapisano zmienną '{}' = '{}'; callId={}",
                    collectNode.variableName(), loggable(collectNode.variableName(), collected, session, ivr), callId);
        }

        session.clearDtmfCollection();
        // Digits entered by the caller are input: a return to the bot is allowed from here (BE-339)
        session.setBotReentryNeedsInput(false);

        // Przejdź do węzła "success"
        IvrOption successOption = collectNode.findOption("success");
        if (!hasTarget(successOption)) {
            log.warn("[IVR] COLLECT_DTMF: brak opcji 'success' w węźle={}, fallback; callId={}",
                    collectNode.nodeId(), callId);
            saveSession(session);
            fallbackToDefaultQueue(callId, session.getTenantId());
            return;
        }

        transitionToNextNode(callId, successOption.nextNodeId(), session, ivr);
    }

    /**
     * Przechodzi do następnego węzła IVR: aktualizuje sesję i wywołuje {@link #executeNode}.
     */
    private void transitionToNextNode(String callId, String nextNodeId,
                                       IvrSessionData session, IvrTree ivr) {
        IvrNode nextNode = ivr.getDefinition().findNode(nextNodeId).orElse(null);

        if (nextNode == null) {
            log.error("[IVR] Następny węzeł nie istnieje: nextNodeId={}, callId={}", nextNodeId, callId);
            fallbackToDefaultQueue(callId, session.getTenantId());
            return;
        }

        session.setCurrentNodeId(nextNodeId);
        session.setRetryCount(0);
        saveSession(session);

        // Propaguj twimlMode z sesji – zachowuje tryb przez cały przepływ IVR
        executeNode(callId, nextNode, session, session.isTwimlMode());
    }

    /**
     * Obsługuje brak wyboru (timeout / no-input) lub nieznany klawisz w węźle MENU.
     *
     * <p>Liczy próby; dopóki nie osiągnięto {@code maxRetries}, ponawia węzeł (odtwarza
     * komunikat ponownie). Po wyczerpaniu prób przechodzi na wyjście "timeout" węzła
     * (jeśli skonfigurowane), w przeciwnym razie kieruje na domyślną kolejkę.
     */
    private void handleMenuRetryOrTimeoutExit(String callId, String shownKey,
                                               IvrNode currentNode, IvrSessionData session, IvrTree ivr) {
        session.incrementRetryCount();
        if (session.getRetryCount() < currentNode.maxRetries()) {
            log.debug("[IVR] Brak dopasowania ('{}') dla węzła: nodeId={}, retry={}/{}",
                    shownKey, currentNode.nodeId(), session.getRetryCount(), currentNode.maxRetries());
            saveSession(session);
            // Ponów ten sam węzeł (odtwórz komunikat ponownie) – propaguj twimlMode z sesji
            executeNode(callId, currentNode, session, session.isTwimlMode());
            return;
        }

        log.warn("[IVR] Przekroczono liczbę prób (brak dopasowania '{}') dla węzła: nodeId={}, callId={}",
                shownKey, currentNode.nodeId(), callId);
        IvrOption timeoutOption = currentNode.findOption("timeout");
        if (hasTarget(timeoutOption)) {
            transitionToNextNode(callId, timeoutOption.nextNodeId(), session, ivr);
        } else {
            fallbackToDefaultQueue(callId, session.getTenantId());
        }
    }

    // =========================================================================
    // Wykonanie węzła
    // =========================================================================

    /**
     * Wykonuje logikę węzła IVR w zależności od jego typu.
     *
     * @param callId  identyfikator sesji połączenia
     * @param node    węzeł do wykonania
     * @param session aktualny stan sesji IVR
     */
    void executeNode(String callId, IvrNode node, IvrSessionData session) {
        executeNode(callId, node, session, false);
    }

    /**
     * Wykonuje logikę węzła IVR w zależności od jego typu.
     *
     * @param callId    identyfikator sesji połączenia
     * @param node      węzeł do wykonania
     * @param session   aktualny stan sesji IVR
     * @param twimlMode gdy true, węzły MENU/COLLECT_DTMF nie planują wewnętrznego timera DTMF
     *                  (Twilio zarządza timeoutem przez {@code <Gather timeout="N">})
     */
    void executeNode(String callId, IvrNode node, IvrSessionData session, boolean twimlMode) {
        log.debug("[IVR] Wykonywanie węzła: callId={}, nodeId={}, type={}, twimlMode={}",
            callId, node.nodeId(), node.type(), twimlMode);

        switch (node.type()) {
            case PLAY_AUDIO -> {
                IvrOption nextOpt = node.findOption("next");
                if (session.isTwimlMode() && hasTarget(nextOpt)) {
                    keepPrompt(callId, node, session);
                    IvrTree ivr2 = resolveIvrTree(session.getTenantId(), session.getIvrId()).orElse(null);
                    if (ivr2 == null) { fallbackToDefaultQueue(callId, session.getTenantId()); return; }
                    transitionToNextNode(callId, nextOpt.nextNodeId(), session, ivr2);
                } else if (session.isTwimlMode() && session.getVoicebotVisits() > 0) {
                    endAfterBot(callId, node, session);
                } else {
                    executePlayAudio(callId, node, session);
                }
            }
            case MENU -> executeMenu(callId, node, session, twimlMode);
            case COLLECT_DTMF -> executeCollectDtmf(callId, node, session, twimlMode);
            case QUEUE_TRANSFER -> executeQueueTransfer(callId, node, session);
            case HANGUP -> executeHangup(callId, node, session);
            case SET -> executeSet(callId, node, session);
            case IF -> executeIf(callId, node, session);
            case SWITCH -> executeSwitch(callId, node, session);
            // Węzeł interaktywny – czeka na callback nagrania Twilio (/voicebot-recording).
            // executeVoicebot wywoływane jest w handleVoicebotRecordingAndBuildTwiml po odebraniu audio.
            case VOICEBOT -> log.debug("[IVR] VOICEBOT: węzeł interaktywny – oczekiwanie na recording callback; callId={}", callId);
            default -> {
                log.error("[IVR] Nieznany typ węzła: type={}, callId={}", node.type(), callId);
                fallbackToDefaultQueue(callId, session.getTenantId());
            }
        }
    }

    // =========================================================================
    // Implementacje węzłów
    // =========================================================================

    private void executePlayAudio(String callId, IvrNode node, IvrSessionData session) {
        String audioUrl = null;

        if (node.audioId() != null) {
            // Próba pobrania URL z tabeli ivr_audio
            try {
                UUID audioId = UUID.fromString(node.audioId());
                Optional<IvrAudio> audioOpt = ivrAudioRepository.findByAudioIdAndTenantId(
                        audioId, session.getTenantId());

                if (audioOpt.isPresent()) {
                    IvrAudio audio = audioOpt.get();

                    if ("TTS".equals(audio.getAudioType()) && audio.getTtsText() != null) {
                        audioUrl = resolveTtsUrl(audio.getTtsText(), audio.getAudioId().toString());
                    } else {
                        audioUrl = audio.getS3Url();
                    }
                } else {
                    log.warn("[IVR] Plik audio nie znaleziony: audioId={}, callId={}", node.audioId(), callId);
                }
            } catch (IllegalArgumentException e) {
                log.warn("[IVR] Nieprawidłowy format audioId: audioId={}, callId={}", node.audioId(), callId);
            }
        }

        // Fallback: jeśli brak URL – użyj promptu tekstowego
        if (audioUrl == null) {
            log.info("[IVR] Playing audio (text prompt): callId={}, prompt={}", callId, node.prompt());
        } else {
            log.info("[IVR] Playing audio: callId={}, url={}", callId, audioUrl);
        }
        // Mock: adapter nie ma metody playAudio – logujemy operację
    }

    /**
     * Wykonuje węzeł MENU – oczekuje na pojedynczy klawisz DTMF z opcji węzła.
     *
     * <p>Logika:
     * <ol>
     *   <li>Odtwarza prompt</li>
     *   <li>Planuje timeout – po {@code timeoutSeconds} wywołuje {@link #handleDtmfInput} z "timeout"</li>
     * </ol>
     */
    private void executeMenu(String callId, IvrNode node, IvrSessionData session) {
        executeMenu(callId, node, session, false);
    }

    private void executeMenu(String callId, IvrNode node, IvrSessionData session, boolean twimlMode) {
        // Odtwórz komunikat (jeśli istnieje)
        if (node.prompt() != null || node.audioId() != null) {
            executePlayAudio(callId, node, session);
        }

        log.debug("[IVR] MENU: oczekiwanie na DTMF: callId={}, nodeId={}, timeout={}s, twimlMode={}",
                callId, node.nodeId(), node.timeoutSeconds(), twimlMode);

        // W trybie TwiML Twilio zarządza timeoutem przez <Gather timeout="N">.
        // Nie planujemy wewnętrznego timera – uniknięcie wyścigu dwóch timerów.
        if (!twimlMode) {
            scheduleTimeoutForDtmf(callId, node);
        }
    }

    /**
     * Wykonuje węzeł COLLECT_DTMF – zbiera sekwencję cyfr od dzwoniącego.
     *
     * <p>Różni się od MENU tym, że:
     * <ul>
     *   <li>Ustawia w sesji {@code collectingDtmfForNodeId} – silnik wie, że jest w trybie akumulacji cyfr</li>
     *   <li>Resetuje bufor DTMF</li>
     *   <li>Zbieranie kończy się po: naciśnięciu {@code finishOnKey}, zebraniu {@code maxDigits} cyfr
     *       lub timeoucie</li>
     * </ul>
     */
    private void executeCollectDtmf(String callId, IvrNode node, IvrSessionData session) {
        executeCollectDtmf(callId, node, session, false);
    }

    private void executeCollectDtmf(String callId, IvrNode node, IvrSessionData session, boolean twimlMode) {
        // Odtwórz komunikat
        if (node.prompt() != null || node.audioId() != null) {
            executePlayAudio(callId, node, session);
        }

        log.debug("[IVR] COLLECT_DTMF: start zbierania cyfr: callId={}, nodeId={}, "
                        + "variableName={}, minDigits={}, maxDigits={}, finishOnKey={}, timeout={}s, twimlMode={}",
                callId, node.nodeId(), node.variableName(),
            node.minDigits(), node.maxDigits(), node.finishOnKey(), node.timeoutSeconds(), twimlMode);

        // Ustaw tryb zbierania cyfr – bufor jest już "" po setCollectingDtmfForNodeId
        session.setDtmfBuffer("");
        session.setCollectingDtmfForNodeId(node.nodeId());
        saveSession(session);

        // W trybie TwiML Twilio zarządza timeoutem przez <Gather timeout="N">.
        // Nie planujemy wewnętrznego timera – uniknięcie wyścigu dwóch timerów.
        if (!twimlMode) {
            scheduleTimeoutForDtmf(callId, node);
        }
    }

    /**
     * Współdzielona logika planowania timeout-zadania DTMF dla MENU i COLLECT_DTMF.
     */
    private void scheduleTimeoutForDtmf(String callId, IvrNode node) {
        TenantContext.Snapshot snapshot = TenantContext.isSet() ? TenantContext.snapshot() : null;

        taskScheduler.schedule(
                () -> {
                    if (snapshot != null) {
                        TenantContext.restore(snapshot);
                    }
                    try {
                        log.debug("[IVR] Timeout DTMF: callId={}, nodeId={}", callId, node.nodeId());
                        handleDtmfInput(callId, "timeout");
                    } catch (Exception e) {
                        log.error("[IVR] Błąd timeoutu DTMF: callId={}, error={}", callId, e.getMessage(), e);
                    } finally {
                        if (snapshot != null) {
                            TenantContext.clear();
                        }
                    }
                },
                Instant.now().plusSeconds(node.timeoutSeconds())
        );

        log.debug("[IVR] Zaplanowano timeout DTMF za {}s dla callId={}", node.timeoutSeconds(), callId);
    }

    private void executeQueueTransfer(String callId, IvrNode node, IvrSessionData session) {
        if (node.queueId() == null || node.queueId().isBlank()) {
            log.error("[IVR] Brak queueId w węźle QUEUE_TRANSFER: nodeId={}, callId={}", node.nodeId(), callId);
            fallbackToDefaultQueue(callId, session.getTenantId());
            return;
        }

        boolean conferenceStateSaved = false;
        try {
            UUID queueId = UUID.fromString(node.queueId());

            // Weryfikacja kolejki
            Optional<Queue> queueOpt = queueService.findQueueEntity(queueId, session.getTenantId());
            if (queueOpt.isEmpty()) {
                log.warn("[IVR] Kolejka nie istnieje: queueId={}, callId={}", queueId, callId);
                fallbackToDefaultQueue(callId, session.getTenantId());
                return;
            }

            // Użyj contactId z sesji IVR (ustawionego przez TwilioWebhookController) lub
            // wygeneruj deterministyczny UUID jako fallback dla trybu MockTelephonyAdapter
            UUID contactId = session.getContactId() != null
                ? session.getContactId()
                : deriveContactId(callId);

            // Zapisz queue_id do DB przed publikacją eventu.
            // Bez tej aktualizacji kolumna queue_id pozostaje NULL, co trwale blokuje
            // retry routingu w RoutingService.onAgentStatusChanged() (pomija kontakty z queue_id=NULL).
            if (contactId != null) {
                try {
                    int rows = contactService.updateQueueId(contactId, session.getTenantId(), queueId);
                    if (rows == 0) {
                        log.warn("[IVR] updateQueueId: brak zaktualizowanych wierszy – " +
                                "kontakt może nie istnieć lub mieć inny status: contactId={}, queueId={}",
                                contactId, queueId);
                    } else {
                        log.debug("[IVR] Zaktualizowano queue_id w DB: contactId={}, queueId={}",
                                contactId, queueId);
                    }
                } catch (Exception updateEx) {
                    log.error("[IVR] Błąd aktualizacji queue_id w DB: contactId={}, queueId={}, error={}",
                            contactId, queueId, updateEx.getMessage(), updateEx);
                    // Kontynuuj – routing może działać z eventu RabbitMQ dla bieżącego wywołania,
                    // ale retry (onAgentStatusChanged) będzie zablokowany jeśli nie ma agentów
                }
            }

            // Zapisz contactId, queueId i prompt dla handleDtmfAndBuildTwiml – klient będzie skierowany do konferencji.
            // Stan w Redis (BE-177), zapis PRZED efektami ubocznymi (zdarzenia kontaktu, publikacja do kolejki):
            // gdy Redis niedostępny, wyjątek trafia do catch poniżej i uruchamia fallback do domyślnej kolejki
            // zamiast cichego osierocenia kontaktu.
            if (contactId != null) {
                pendingStateStore.saveConference(callId, session.getTenantId(), contactId, queueId,
                        resolveVariables(node.prompt() != null ? node.prompt() : "", session));
                conferenceStateSaved = true;
            }

            if (contactId != null) {
                contactEventService.closeIvr(contactId, session.getTenantId());
                String queueName = queueOpt.map(q -> q.getName()).orElse(null);
                contactEventService.openQueue(contactId, session.getTenantId(), queueId, queueName, Instant.now());
                captureHandover(session.getTenantId(), contactId, session.getIvrId(), session, BotData.EMPTY);
            }

            // Przekaż zmienne zebrane przez COLLECT_DTMF; bez bot_* i wyliczonych z nich (BE-337)
            ContactQueuedMessage message = new ContactQueuedMessage(
                contactId, queueId, session.getTenantId(), publishableVariables(session));

            rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, ROUTING_KEY_CONTACT_QUEUED, message);

            log.info("[IVR] Przekazano do kolejki: callId={}, queueId={}, contactId={}",
                    callId, queueId, contactId);

            // Usuń sesję IVR – IVR przepływ zakończony. Osobny try: błąd Redis przy usuwaniu sesji PO udanej
            // publikacji nie może uruchomić fallbacku (drugi contact.queued); sesję wyczyści TTL.
            try {
                deleteSession(callId);
            } catch (Exception deleteEx) {
                log.warn("[IVR] Nie usunieto sesji po QUEUE_TRANSFER (TTL ja wyczysci): callId={}, error={}",
                        callId, deleteEx.getMessage());
            }

        } catch (IllegalArgumentException e) {
            log.error("[IVR] Nieprawidłowy format queueId: queueId={}, callId={}", node.queueId(), callId);
            if (conferenceStateSaved) {
                pendingStateStore.discardConference(callId, session.getTenantId());
            }
            fallbackToDefaultQueue(callId, session.getTenantId());
        } catch (Exception e) {
            log.error("[IVR] Błąd QUEUE_TRANSFER: callId={}, error={}", callId, e.getMessage(), e);
            // Wyjątek mógł wystąpić PO zapisie stanu konferencji (closeIvr/openQueue/RabbitMQ): stan wskazuje
            // kolejkę docelową, a fallback przekaże kontakt do domyślnej - usuń, fallback zapisze własny.
            if (conferenceStateSaved) { // gdy sam zapis się nie udał, nic nie zapisano - nie ma czego usuwać
                pendingStateStore.discardConference(callId, session.getTenantId());
            }
            fallbackToDefaultQueue(callId, session.getTenantId());
        }
    }

    private void executeHangup(String callId, IvrNode node, IvrSessionData session) {
        log.info("[IVR] Rozłączanie połączenia: callId={}", callId);

        if (session.getContactId() != null) {
            if (session.getVoicebotVisits() > 0) {
                // Po bocie (BE-336) także z end-of-stream: ten zapis sam ustawia tenanta w bazie
                contactService.completeIvrContact(session.getContactId(), session.getTenantId(), Instant.now());
            } else {
                contactService.updateContactStatusIfNotTerminal(
                    session.getContactId(), session.getTenantId(), "COMPLETED", Instant.now());
            }
            contactEventService.closeIvr(session.getContactId(), session.getTenantId());
            if (session.isBotEscalated()) {
                log.warn("[IVR] HANGUP after the bot asked for a consultant: callId={}, contactId={}",
                        callId, session.getContactId());
                // The stage of the session that asked for the consultant (BE-339); a session without a number
                // (started before the numbering) has a stage without one
                Map<String, Object> unfulfilled = Map.of("escalation_unfulfilled", true);
                if (!contactEventService.mergeVoicebotMetadata(session.getContactId(), session.getTenantId(),
                        session.getBotSessionsUsed(), unfulfilled)) {
                    contactEventService.mergeVoicebotMetadata(session.getContactId(), session.getTenantId(),
                            unfulfilled);
                }
            }
        }

        if (session.isTwimlMode()) {
            pendingStateStore.saveHangupPrompt(callId, session.getTenantId(),
                    resolveVariables(node.prompt() != null ? node.prompt() : "", session));
        } else {
            try {
                telephonyAdapter.hangupCall(callId);
            } catch (Exception e) {
                log.warn("[IVR] Błąd podczas hangup (ignorowany): callId={}, error={}", callId, e.getMessage());
            }
        }

        deleteSession(callId);
        log.info("[IVR] Sesja IVR zakończona (HANGUP): callId={}", callId);
    }

    /**
     * Wykonuje węzeł SET – ustawia zmienną sesji i natychmiast przechodzi do opcji {@code next}.
     *
     * <p>Pole {@code value} może zawierać interpolację {@code ${zmienna}} – wartości zostaną
     * rozwinięte z aktualnych zmiennych sesji przed zapisem.
     */
    private void executeSet(String callId, IvrNode node, IvrSessionData session) {
        String varName = node.variableName();
        String rawValue = node.value() != null ? node.value() : "";
        String resolvedValue = resolveVariables(rawValue, session);
        IvrTree ivr = resolveIvrTree(session.getTenantId(), session.getIvrId()).orElse(null);

        if (varName != null && !varName.isBlank()) {
            // Both read before the variable is replaced: it may refer to itself
            boolean fromSensitive = referencesSensitive(rawValue, session);
            boolean fromCustomer = referencesCustomerData(rawValue, session);
            if (fromSensitive) {
                session.setBotDerivedVariable(varName, resolvedValue);
            } else {
                session.setVariable(varName, resolvedValue);
            }
            if (fromCustomer) {
                session.markCustomerDerived(varName);
            }
            // bot_* and what comes from it is never logged (BE-337), nor what is sent to a bot (BE-340)
            log.info("[IVR] SET: {}='{}' (resolved); callId={}",
                    varName, loggable(varName, resolvedValue, session, ivr), callId);
        } else {
            log.warn("[IVR] SET: puste variableName – pomijam; callId={}", callId);
        }

        if (ivr == null) { fallbackToDefaultQueue(callId, session.getTenantId()); return; }

        IvrOption nextOpt = node.findOption("next");
        if (!hasTarget(nextOpt)) {
            log.warn("[IVR] SET: brak opcji 'next'; callId={}", callId);
            fallbackToDefaultQueue(callId, session.getTenantId());
            return;
        }
        transitionToNextNode(callId, nextOpt.nextNodeId(), session, ivr);
    }

    /**
     * Wykonuje węzeł IF – testuje wartość zmiennej sesji przy użyciu operatora logicznego.
     *
     * <p>Obsługiwane operatory:
     * {@code EQUALS}, {@code NOT_EQUALS}, {@code CONTAINS}, {@code STARTS_WITH},
     * {@code IS_EMPTY}, {@code NOT_EMPTY}, {@code MATCHES_REGEX}.
     *
     * <p>Wyjścia: opcja {@code true} lub {@code false}.
     */
    private void executeIf(String callId, IvrNode node, IvrSessionData session) {
        String varName = node.variableName();
        String varValue = varName != null ? session.getVariable(varName) : null;
        String compareValue = resolveVariables(node.compareValue() != null ? node.compareValue() : "", session);
        String operator = node.operator() != null ? node.operator() : "EQUALS";

        IvrTree ivr = resolveIvrTree(session.getTenantId(), session.getIvrId()).orElse(null);
        boolean confidential = isConfidential(varName, session, ivr)
                || referencesConfidential(node.compareValue(), session, ivr);
        boolean sensitiveCompare = referencesSensitive(node.compareValue(), session);
        boolean result;
        if (sensitiveCompare && "MATCHES_REGEX".equals(operator)) {
            // Data written by an LLM (BE-337) or coming from a customer record is never used as a pattern
            log.warn("[IVR] IF: bot or customer data cannot be a regular expression; callId={}, nodeId={}", callId, node.nodeId());
            result = false;
        } else {
            result = evaluateCondition(varValue, operator, compareValue, confidential);
        }
        // The compared constant and the outcome together reveal a sensitive value, so both are hidden (BE-337)
        boolean hidden = sensitiveCompare || confidential;
        log.info("[IVR] IF: var='{}' value='{}' op='{}' cmp='{}' → {}; callId={}",
                varName, confidential ? HIDDEN : varValue, operator,
                hidden ? HIDDEN : compareValue, hidden ? HIDDEN : result, callId);

        if (ivr == null) { fallbackToDefaultQueue(callId, session.getTenantId()); return; }

        IvrOption branch = node.findOption(result ? "true" : "false");
        if (!hasTarget(branch)) {
            log.warn("[IVR] IF: brak opcji '{}'; callId={}", hidden ? HIDDEN : result ? "true" : "false", callId);
            fallbackToDefaultQueue(callId, session.getTenantId());
            return;
        }
        transitionToNextNode(callId, branch.nextNodeId(), session, ivr);
    }

    /**
     * Wykonuje węzeł SWITCH – routing wielowariantowy na podstawie wartości zmiennej sesji.
     *
     * <p>Szuka opcji o kluczu równym bieżącej wartości zmiennej; gdy brak dopasowania – używa
     * opcji o kluczu {@code default}. Gdy i ta nie istnieje – fallback do domyślnej kolejki.
     */
    private void executeSwitch(String callId, IvrNode node, IvrSessionData session) {
        String varName = node.variableName();
        String varValue = varName != null ? session.getVariable(varName) : null;

        IvrTree ivr = resolveIvrTree(session.getTenantId(), session.getIvrId()).orElse(null);
        if (ivr == null) { fallbackToDefaultQueue(callId, session.getTenantId()); return; }

        // Szukaj dokładnego dopasowania
        IvrOption matched = varValue != null ? node.findOption(varValue) : null;

        // Fallback do "default" (także gdy dopasowana opcja ma puste wyjście - BE-343)
        if (!hasTarget(matched)) {
            matched = node.findOption("default");
        }

        if (!hasTarget(matched)) {
            log.warn("[IVR] SWITCH: brak dopasowania i brak 'default' dla var='{}' value='{}'; callId={}",
                    varName, loggable(varName, varValue, session, ivr), callId);
            fallbackToDefaultQueue(callId, session.getTenantId());
            return;
        }

        log.info("[IVR] SWITCH: var='{}' value='{}' → opcja='{}'; callId={}",
                varName, loggable(varName, varValue, session, ivr), loggable(varName, matched.key(), session, ivr),
                callId);
        transitionToNextNode(callId, matched.nextNodeId(), session, ivr);
    }

    /**
     * Wykonuje węzeł VOICEBOT – wywołuje serwis Python ASR+NLU i podejmuje decyzję
     * o eskalacji do kolejki lub kontynuacji przepływu IVR.
     *
     * <p>Opcje węzła:
     * <ul>
     *   <li>{@code next}     – następny węzeł gdy voicebot zwraca {@code escalate=false}</li>
     *   <li>{@code escalate} – węzeł (lub queueId w {@code node.queueId()}) gdy {@code escalate=true};
     *                          brak opcji "escalate" → używa {@code node.queueId()} do QUEUE_TRANSFER</li>
     *   <li>{@code fallback} – węzeł gdy voicebot wyłączony lub niedostępny (graceful degradation)</li>
     * </ul>
     *
     * <p>Dane audio pobierane są ze zmiennej sesji {@code voicebot_audio_base64}.
     * Jeśli voicebot jest wyłączony ({@code voicebotClient == null}) lub rzuca wyjątek,
     * silnik przechodzi do węzła {@code fallback}. Brak węzła fallback → domyślna kolejka.
     */
    void executeVoicebot(String callId, IvrNode node, IvrSessionData session) {
        IvrTree ivr = resolveIvrTree(session.getTenantId(), session.getIvrId()).orElse(null);
        if (ivr == null) { fallbackToDefaultQueue(callId, session.getTenantId()); return; }

        // Graceful degradation – voicebot wyłączony lub niedostępny
        if (voicebotClient == null) {
            log.info("[IVR] VOICEBOT: klient wyłączony (voicebot.enabled=false) – graceful degradation; callId={}", callId);
            goToFallbackOrDefaultQueue(callId, node, session, ivr);
            return;
        }

        String audioBase64 = session.getVariable("voicebot_audio_base64");
        if (audioBase64 == null || audioBase64.isBlank()) {
            log.warn("[IVR] VOICEBOT: brak zmiennej sesji 'voicebot_audio_base64'; callId={}", callId);
            goToFallbackOrDefaultQueue(callId, node, session, ivr);
            return;
        }

        // Pobierz numer bieżącej tury z sesji (domyślnie 1)
        int turnNumber = parseTurnNumber(session.getVariable("voicebot_turn_number"));

        VoicebotClient.TurnRequest turnRequest = new VoicebotClient.TurnRequest(
                callId,
                session.getTenantId().toString(),
                session.getVariable("contact_id") != null ? session.getVariable("contact_id") : callId,
                audioBase64,
                "wav",
                turnNumber
        );

        Optional<VoicebotClient.TurnResponse> responseOpt = voicebotClient.processTurn(turnRequest);

        // Wyczyść audio z sesji po każdej turze – nie akumulować starych nagrań
        session.setVariable("voicebot_audio_base64", null);

        if (responseOpt.isEmpty()) {
            log.warn("[IVR] VOICEBOT: brak odpowiedzi (timeout/błąd) – graceful degradation; callId={}", callId);
            goToFallbackOrDefaultQueue(callId, node, session, ivr);
            return;
        }

        VoicebotClient.TurnResponse resp = responseOpt.get();

        // Zapisz wynik w zmiennych sesji (dostępny dla kolejnych węzłów)
        session.setVariable("voicebot_transcript", resp.transcript());
        session.setVariable("voicebot_intent", resp.intent());
        session.setVariable("voicebot_confidence", String.valueOf(resp.confidence()));

        log.info("[IVR] VOICEBOT: intent={}, confidence={}, escalate={}, continueConversation={}, turn={}/{}; callId={}",
                resp.intent(), resp.confidence(), resp.escalate(), resp.continueConversation(),
                turnNumber, node.maxRetries(), callId);

        if (resp.continueConversation() && turnNumber < node.maxRetries()) {
            // Multi-turn: voicebot chce kolejnej tury – zwiększ licznik i zostań w węźle VOICEBOT
            int nextTurn = turnNumber + 1;
            session.setVariable("voicebot_turn_number", String.valueOf(nextTurn));
            // Zapisz sesję z nowym licznikiem – handleVoicebotRecordingAndBuildTwiml
            // załaduje sesję i wywoła buildVoicebotRecordTwiml z response_text
            session.setVariable("voicebot_pending_response_text", resp.responseText());
            saveSession(session);
            log.info("[IVR] VOICEBOT multi-turn: tura {}/{}, kontynuacja dialogu; callId={}",
                    nextTurn, node.maxRetries(), callId);
            // NIE przechodzimy do kolejnego węzła – pozostajemy w VOICEBOT
            // handleVoicebotRecordingAndBuildTwiml wykryje brak zmiany currentNodeId
            // i wygeneruje TwiML dla kolejnej tury przez buildVoicebotRecordTwiml
        } else if (resp.escalate()) {
            // Eskalacja: opcja "escalate" → węzeł, lub queueId → QUEUE_TRANSFER
            IvrOption escalateOpt = node.findOption("escalate");
            if (hasTarget(escalateOpt)) {
                transitionToNextNode(callId, escalateOpt.nextNodeId(), session, ivr);
            } else if (node.queueId() != null && !node.queueId().isBlank()) {
                // Przekaż do kolejki zdefiniowanej bezpośrednio w węźle VOICEBOT
                IvrNode queueNode = new IvrNode(
                        "voicebot_auto_transfer",
                        com.contactcenter.domain.ivr.IvrNodeType.QUEUE_TRANSFER,
                        null, null, null,
                        node.queueId(),
                        0, 0, null, 0, 0, null, null, null, null
                );
                executeQueueTransfer(callId, queueNode, session);
            } else {
                log.warn("[IVR] VOICEBOT: eskalacja bez docelowego węzła/kolejki – fallback; callId={}", callId);
                fallbackToDefaultQueue(callId, session.getTenantId());
            }
        } else {
            // Kontynuacja zakończona (continueConversation=false, brak eskalacji) – opcja "next"
            // Odtwórz odpowiedź voicebota jeśli nie pusta (potwierdzenie zakończenia dialogu)
            if (resp.responseText() != null && !resp.responseText().isBlank()) {
                session.setVariable("voicebot_final_response_text", resp.responseText());
            }
            IvrOption nextOpt = node.findOption("next");
            if (!hasTarget(nextOpt)) {
                log.warn("[IVR] VOICEBOT: brak opcji 'next'; callId={}", callId);
                fallbackToDefaultQueue(callId, session.getTenantId());
                return;
            }
            transitionToNextNode(callId, nextOpt.nextNodeId(), session, ivr);
        }
    }

    /**
     * Parsuje numer tury z wartości zmiennej sesji.
     * Zwraca 1 gdy wartość jest null, pusta lub nie jest liczbą całkowitą.
     */
    private int parseTurnNumber(String value) {
        if (value == null || value.isBlank()) return 1;
        try {
            return Math.max(1, Integer.parseInt(value));
        } catch (NumberFormatException ex) {
            return 1;
        }
    }

    /**
     * Przechodzi do węzła {@code fallback} lub – gdy brak – do domyślnej kolejki.
     * Używany przez executeVoicebot przy błędzie/braku dostępności voicebota.
     */
    private void goToFallbackOrDefaultQueue(String callId, IvrNode node, IvrSessionData session, IvrTree ivr) {
        IvrOption fallbackOpt = node.findOption("fallback");
        if (hasTarget(fallbackOpt)) {
            transitionToNextNode(callId, fallbackOpt.nextNodeId(), session, ivr);
        } else {
            fallbackToDefaultQueue(callId, session.getTenantId());
        }
    }

    /**
     * Rozwiązuje interpolację zmiennych w szablonie tekstowym.
     *
     * <p>Wzorzec: {@code ${nazwaZmiennej}} zastępowany wartością z {@code session.getVariables()}.
     * Jeden przebieg: {@code ${...}} wewnątrz wartości nie jest rozwijane. Nieznane zmienne pozostawiane jako
     * literał, z wyjątkiem {@code bot_*} (BE-337) i {@code customer_*} (pusty tekst). Wynik ograniczony do limitu {@code <Say>} Twilio.
     *
     * @param template tekst zawierający opcjonalne wyrażenia {@code ${...}}
     * @param session  aktualny stan sesji IVR ze zmiennymi
     * @return tekst z rozwiązanymi zmiennymi; nigdy null
     */
    private String resolveVariables(String template, IvrSessionData session) {
        if (template == null || !template.contains("${")) return template != null ? template : "";
        Matcher reference = VARIABLE_REFERENCE.matcher(template);
        StringBuilder result = new StringBuilder();
        while (reference.find()) {
            String name = reference.group(1);
            String value = session.getVariables().get(name);
            if (value == null) {
                value = name.startsWith(BotIvrVariables.PREFIX) || name.startsWith(CustomerIvrVariables.PREFIX)
                        ? "" : reference.group();
            }
            reference.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        reference.appendTail(result);
        return BotIvrVariables.truncate(result.toString(), MAX_SAY_LENGTH);
    }

    private static boolean referencesSensitive(String template, IvrSessionData session) {
        return template != null && VARIABLE_REFERENCE.matcher(template).results()
                .anyMatch(reference -> session.isSensitiveVariable(reference.group(1)));
    }

    private static boolean referencesCustomerData(String template, IvrSessionData session) {
        return template != null && VARIABLE_REFERENCE.matcher(template).results()
                .anyMatch(reference -> session.isCustomerData(reference.group(1)));
    }

    /**
     * True when the value of the variable must not be logged: bot data (BE-337), a variable the tree sends to a bot,
     * one that feeds it or one computed from those (BE-340). Without the tree nobody can tell, so all is hidden.
     */
    private static boolean isConfidential(String name, IvrSessionData session, IvrTree ivr) {
        return ivr == null || ivr.getDefinition() == null
                || session.isSensitiveVariable(name)
                || name != null && BotDynamicVariables.confidentialNames(ivr.getDefinition()).contains(name);
    }

    private static boolean referencesConfidential(String template, IvrSessionData session, IvrTree ivr) {
        return template != null && VARIABLE_REFERENCE.matcher(template).results()
                .anyMatch(reference -> isConfidential(reference.group(1), session, ivr));
    }

    private static String loggable(String name, String value, IvrSessionData session, IvrTree ivr) {
        return isConfidential(name, session, ivr) ? HIDDEN : value;
    }

    /**
     * DTMF input as logged. Shown only for timeouts and while digits are collected into a variable that is not
     * confidential: with no collection going on, it can be a late or repeated request carrying collected digits.
     */
    private static String loggableDtmf(String input, IvrSessionData session, IvrTree ivr) {
        if ("timeout".equals(input) || "no-input".equals(input)) {
            return input;
        }
        String collectingNodeId = session.getCollectingDtmfForNodeId();
        if (ivr == null || ivr.getDefinition() == null || collectingNodeId == null) {
            return HIDDEN;
        }
        return ivr.getDefinition().findNode(collectingNodeId)
                .map(node -> loggable(node.variableName(), input, session, ivr))
                .orElse(HIDDEN);
    }

    private static Map<String, String> publishableVariables(IvrSessionData session) {
        Map<String, String> variables = new HashMap<>(session.getVariables());
        variables.keySet().removeIf(session::isSensitiveVariable);
        return variables.isEmpty() ? null : variables;
    }

    /**
     * Ocenia warunek logiczny dla węzła IF.
     *
     * @param varValue     aktualna wartość zmiennej sesji (może być null)
     * @param operator     operator porównania (np. EQUALS, CONTAINS, MATCHES_REGEX)
     * @param compareValue wartość porównania (już po rozwinięciu zmiennych)
     * @return wynik ewaluacji warunku
     */
    private boolean evaluateCondition(String varValue, String operator, String compareValue, boolean confidential) {
        return switch (operator) {
            case "EQUALS"        -> compareValue.equals(varValue != null ? varValue : "");
            case "NOT_EQUALS"    -> !compareValue.equals(varValue != null ? varValue : "");
            case "CONTAINS"      -> varValue != null && varValue.contains(compareValue);
            case "STARTS_WITH"   -> varValue != null && varValue.startsWith(compareValue);
            case "IS_EMPTY"      -> varValue == null || varValue.isBlank();
            case "NOT_EMPTY"     -> varValue != null && !varValue.isBlank();
            case "MATCHES_REGEX" -> {
                try { yield varValue != null && varValue.matches(compareValue); }
                catch (Exception e) {
                    log.warn("[IVR] IF: nieprawidłowy regex '{}': {}", confidential ? HIDDEN : compareValue,
                            confidential ? e.getClass().getSimpleName() : e.getMessage());
                    yield false;
                }
            }
            default -> {
                log.warn("[IVR] IF: nieznany operator '{}' – traktuję jako EQUALS", operator);
                yield compareValue.equals(varValue != null ? varValue : "");
            }
        };
    }

    // =========================================================================
    // Fallback
    // =========================================================================

    /**
     * Fallback – przekazanie do domyślnej kolejki tenanta w przypadku błędu IVR.
     *
     * <p>Jeśli nie ma żadnej aktywnej kolejki, loguje error i kończy przepływ.
     *
     * @param callId   identyfikator sesji połączenia
     * @param tenantId UUID tenanta
     */
    void fallbackToDefaultQueue(String callId, UUID tenantId) {
        log.warn("[IVR] Fallback do domyślnej kolejki: callId={}, tenantId={}", callId, tenantId);

        try {
            // Wczytaj pierwszą aktywną kolejkę tenanta jako domyślną
            // Po bocie (BE-336) pierwszeństwo ma kolejka węzła VOICEBOT, a bez kolejki nie rozłączamy przez REST,
            // żeby dzwoniący usłyszał przeprosiny z TwiML.
            IvrSessionData botSession = loadSession(callId);
            boolean afterBot = botSession != null && botSession.getVoicebotVisits() > 0;
            Optional<Queue> defaultQueue = Optional.empty();
            if (afterBot && botSession.getBotQueueId() != null) {
                defaultQueue = queueService.findQueueEntity(botSession.getBotQueueId(), tenantId);
            }
            if (defaultQueue.isEmpty()) {
                defaultQueue = findDefaultQueue(tenantId);
            }

            if (defaultQueue.isPresent()) {
                // Wczytaj sesję aby pobrać contactId (może być null gdy sesja już usunięta)
                IvrSessionData sessionForFallback = loadSession(callId);
                UUID contactId = (sessionForFallback != null && sessionForFallback.getContactId() != null)
                    ? sessionForFallback.getContactId()
                    : deriveContactId(callId);

                if (contactId != null && defaultQueue.isPresent()) {
                    // Zapisz queue_id do DB i przełącz status IVR -> QUEUED (z queued_at=NOW())
                    // analogicznie do executeQueueTransfer() – bez tego kontakt pozostaje
                    // trwale w statusie IVR z queue_id=NULL.
                    // Zapewnij TenantContext bez naruszania ewentualnego kontekstu wywołującego
                    // (np. async timeout DTMF przywraca własny snapshot wokół całego wywołania).
                    boolean wasTenantContextSet = TenantContext.isSet();
                    try {
                        if (!wasTenantContextSet) {
                            TenantContext.setTenantId(tenantId);
                        }
                        int rows = contactService.updateQueueId(contactId, tenantId, defaultQueue.get().getQueueId());
                        if (rows == 0) {
                            log.warn("[IVR] Fallback: updateQueueId: brak zaktualizowanych wierszy: contactId={}, queueId={}",
                                contactId, defaultQueue.get().getQueueId());
                        }
                    } catch (Exception updateEx) {
                        log.error("[IVR] Fallback: błąd aktualizacji queue_id: contactId={}, error={}",
                            contactId, updateEx.getMessage(), updateEx);
                    } finally {
                        if (!wasTenantContextSet) {
                            TenantContext.clear();
                        }
                    }

                    contactEventService.closeIvr(contactId, tenantId);
                    contactEventService.openQueue(contactId, tenantId,
                        defaultQueue.get().getQueueId(), defaultQueue.get().getName(), Instant.now());
                    if (sessionForFallback != null) {
                        captureHandover(tenantId, contactId, sessionForFallback.getIvrId(), sessionForFallback,
                                BotData.EMPTY);
                    }
                }

                ContactQueuedMessage message = new ContactQueuedMessage(
                    contactId, defaultQueue.get().getQueueId(), tenantId);

                rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_EVENTS, ROUTING_KEY_CONTACT_QUEUED, message);

                log.info("[IVR] Fallback: przekazano do kolejki: callId={}, queueId={}",
                        callId, defaultQueue.get().getQueueId());

                // Klient w trybie TwiML ma trafić do konferencji także po fallbacku (inaczej dostałby tylko
                // TwiML zakończenia z Pause i agent łączyłby się z pustą konferencją). Best-effort: przy martwym
                // Redis zostaje dotychczasowe zachowanie (TwiML zakończenia).
                if (contactId != null && sessionForFallback != null && sessionForFallback.isTwimlMode()) {
                    try {
                        pendingStateStore.saveConference(callId, tenantId, contactId,
                                defaultQueue.get().getQueueId(), "");
                    } catch (IvrPendingStateUnavailableException storeEx) {
                        log.error("[IVR] Fallback: brak stanu konferencji (Redis niedostepny) - klient nie trafi do konferencji: callId={}",
                                callId);
                    }
                }
            } else {
                log.error("[IVR] Fallback: brak aktywnej kolejki dla tenanta={}, callId={}", tenantId, callId);
                // Rozłącz połączenie jako ostateczność
                if (!afterBot) {
                    try {
                        telephonyAdapter.hangupCall(callId);
                    } catch (Exception ex) {
                        log.warn("[IVR] Fallback hangup nieudany: callId={}", callId);
                    }
                }
            }

        } catch (Exception e) {
            log.error("[IVR] Błąd podczas fallback: callId={}, tenantId={}, error={}",
                    callId, tenantId, e.getMessage(), e);
        } finally {
            deleteSession(callId);
        }
    }

    // =========================================================================
    // TTS cache
    // =========================================================================

    /**
     * Pobiera URL audio TTS z cache Redis lub generuje (MVP: mock).
     *
     * <p>Klucz Redis: {@code ivr:tts:{md5(ttsText)}} TTL 24h.
     * W MVP generacja TTS jest mockowana – zapisywany jest placeholder URL.
     *
     * @param ttsText  tekst do syntezy mowy
     * @param audioId  identyfikator audio (dla logowania)
     * @return URL pliku audio TTS
     */
    String resolveTtsUrl(String ttsText, String audioId) {
        String cacheKey = TTS_CACHE_KEY_PREFIX + md5(ttsText);

        // Sprawdź cache
        String cachedUrl = stringRedisTemplate.opsForValue().get(cacheKey);
        if (cachedUrl != null) {
            log.debug("[IVR] TTS cache hit: audioId={}", audioId);
            return cachedUrl;
        }

        // Cache miss – mock generacji TTS (brak prawdziwego providera)
        log.info("[IVR] TTS generation skipped (no provider configured) – using text prompt: audioId={}", audioId);
        String mockUrl = "mock-tts-url";

        // Zapisz do cache na 24h
        stringRedisTemplate.opsForValue().set(cacheKey, mockUrl, TTS_TTL);
        log.debug("[IVR] TTS URL zapisany w cache: audioId={}, key={}", audioId, cacheKey);

        return mockUrl;
    }

    // =========================================================================
    // Redis – zarządzanie sesją
    // =========================================================================

    private void saveSession(IvrSessionData session) {
        saveSession(session, SESSION_TTL);
    }

    private void saveSession(IvrSessionData session, Duration ttl) {
        String key = SESSION_KEY_PREFIX + session.getCallId();
        try {
            String json = objectMapper.writeValueAsString(session);
            stringRedisTemplate.opsForValue().set(key, json, ttl);
            log.trace("[IVR] Sesja zapisana: callId={}, nodeId={}", session.getCallId(), session.getCurrentNodeId());
        } catch (JacksonException e) {
            log.error("[IVR] Błąd serializacji sesji: callId={}, error={}", session.getCallId(),
                    e.getClass().getSimpleName());
        }
    }

    IvrSessionData loadSession(String callId) {
        String key = SESSION_KEY_PREFIX + callId;
        String json = stringRedisTemplate.opsForValue().get(key);
        if (json == null) return null;
        try {
            return objectMapper.readValue(json, IvrSessionData.class);
        } catch (JacksonException e) {
            // Class name only: parser errors can quote the stored values
            log.error("[IVR] Błąd deserializacji sesji: callId={}, error={}", callId, e.getClass().getSimpleName());
            return null;
        }
    }

    @Override
    public Optional<UUID> findSessionTenantId(String callId) {
        String json = stringRedisTemplate.opsForValue().get(SESSION_KEY_PREFIX + callId);
        if (json == null) {
            return Optional.empty();
        }
        // Not loadSession(): an unreadable session must not look like "no session" to an ownership check.
        UUID tenantId = objectMapper.readValue(json, IvrSessionData.class).getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("IVR session without tenantId: callId=" + callId);
        }
        return Optional.of(tenantId);
    }

    @Override
    public String buildQueueWaitTwiml(UUID contactId, UUID queueId, UUID tenantId, String baseUrl) {
        return buildWaitInConferenceTwiml(contactId, queueId, tenantId, baseUrl);
    }

    @Override
    public String buildQueueWaitTwiml(UUID contactId, UUID queueId, UUID tenantId, String baseUrl,
                                      String announcement) {
        return buildWaitInConferenceTwiml(contactId, queueId, tenantId, baseUrl, announcement);
    }

    @Override
    public void endSession(String callId) {
        deleteSession(callId);
    }

    private void deleteSession(String callId) {
        String key = SESSION_KEY_PREFIX + callId;
        stringRedisTemplate.delete(key);
        log.debug("[IVR] Sesja usunięta z Redis: callId={}", callId);
    }

    // =========================================================================
    // Pomocnicze
    // =========================================================================

    private Optional<IvrTree> resolveIvrTree(UUID tenantId, UUID ivrId) {
        if (ivrId != null) {
            return ivrTreeRepository.findByIvrIdAndTenantId(ivrId, tenantId);
        }
        return ivrTreeRepository.findActiveByTenantId(tenantId);
    }

    /**
     * Pobiera pierwszą aktywną kolejkę tenanta jako "domyślną".
     * W produkcji powinna być konfiguracja domyślnej kolejki per tenant.
     */
    private Optional<Queue> findDefaultQueue(UUID tenantId) {
        try {
            // Używamy istniejącej metody – pobieramy pierwszą aktywną kolejkę
            return queueService.getAllQueues(tenantId)
                    .stream()
                    .findFirst();
        } catch (Exception e) {
            log.error("[IVR] Błąd pobierania domyślnej kolejki: tenantId={}, error={}", tenantId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Tworzy deterministyczny UUID z callId (mock – w produkcji powinien być UUID kontaktu z DB).
     */
    private UUID deriveContactId(String callId) {
        return UUID.nameUUIDFromBytes(callId.getBytes());
    }

    /**
     * Oblicza MD5 hash tekstu dla klucza cache TTS.
     */
    private String md5(String text) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] hash = md.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            // MD5 zawsze dostępne w JVM
            return Integer.toHexString(text.hashCode());
        }
    }
}
