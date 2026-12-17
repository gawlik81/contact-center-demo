package com.contactcenter.domain.ivr;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

/**
 * Dane sesji IVR przechowywane w Redis.
 *
 * <p>Klucz Redis: {@code ivr:session:{callId}} z TTL 30 minut.
 * Sesja jest tworzona przy odebraniu połączenia i usuwana po zakończeniu
 * przepływu IVR (HANGUP lub QUEUE_TRANSFER).
 *
 * <p>Pola COLLECT_DTMF:
 * <ul>
 *   <li>{@code collectingDtmfForNodeId} – gdy != null, silnik oczekuje na cyfry dla tego węzła</li>
 *   <li>{@code dtmfBuffer} – akumulowane cyfry w trybie COLLECT_DTMF</li>
 *   <li>{@code variables} – słownik zebranych zmiennych IVR (np. {@code {"account_number": "12345"}})</li>
 * </ul>
 */
public class IvrSessionData {

    @JsonProperty("call_id")
    private String callId;

    @JsonProperty("ivr_id")
    private UUID ivrId;

    @JsonProperty("current_node_id")
    private String currentNodeId;

    @JsonProperty("tenant_id")
    private UUID tenantId;

    @JsonProperty("retry_count")
    private int retryCount;

    /** Gdy != null, silnik jest w trybie zbierania cyfr dla węzła COLLECT_DTMF. */
    @JsonProperty("collecting_dtmf_for_node_id")
    private String collectingDtmfForNodeId;

    /** Bufor akumulujący cyfry w trybie COLLECT_DTMF. Persystowany jako String (JSON-serializable). */
    @JsonProperty("dtmf_buffer")
    private String dtmfBuffer;

    /** Zmienne zebrane przez węzły COLLECT_DTMF, przekazywane dalej do routingu. */
    @JsonProperty("variables")
    private Map<String, String> variables;

    /**
     * UUID rekordu contact w DB – ustawiane przy starcie sesji IVR z webhookiem Twilio.
     * Null w trybie MockTelephonyAdapter (brak rekordu contact w DB).
     */
    @JsonProperty("contact_id")
    private UUID contactId;

    /**
     * Gdy true, sesja działa w trybie TwiML (Twilio webhook) – wewnętrzny timer DTMF nie jest
     * planowany; Twilio zarządza timeoutem przez {@code <Gather timeout="N">}.
     */
    @JsonProperty("twiml_mode")
    private boolean twimlMode;

    /**
     * Wizyty w węźle VOICEBOT obsługiwanym przez agenta ElevenLabs (BE-336), także te, w których bota pominięto z
     * powodu limitu rozmów równoległych lub pauzy. Więcej niż zero = połączenie jest „po bocie”.
     */
    @JsonProperty("voicebot_visits")
    private int voicebotVisits;

    /**
     * Zużyte sesje bota w tym połączeniu (BE-339): każda próba połączenia z agentem, także nieudana; pominięcie bota
     * z powodu limitu rozmów równoległych lub pauzy sesji nie zużywa. Numer bieżącej sesji = ta wartość. Limit: 3.
     */
    @JsonProperty("bot_sessions_used")
    private int botSessionsUsed;

    /**
     * Do węzła VOICEBOT doszliśmy po wyjściu bota (fallback, eskalacja) i od tej pory rozmówca niczego nie wybrał
     * (DTMF w MENU / COLLECT_DTMF): ponowne wejście w VOICEBOT bez wyboru idzie do kolejki (BE-339).
     */
    @JsonProperty("bot_reentry_needs_input")
    private boolean botReentryNeedsInput;

    /** Bot poprosił o konsultanta: ślepe końce IVR kończą się w kolejce (BE-336, OD-21). */
    @JsonProperty("bot_escalated")
    private boolean botEscalated;

    /** Kolejka węzła VOICEBOT (lub domyślna) ustalona przy łączeniu z botem (BE-336). */
    @JsonProperty("bot_queue_id")
    private UUID botQueueId;

    /** Zmienne ustawione z danych bota (BE-337); kolejna sesja bota może je zastąpić. */
    @JsonProperty("bot_data_variables")
    private Set<String> botDataVariables = new HashSet<>();

    /** Zmienne wyliczone przez SET z danych bota (BE-337): tak samo poufne jak {@code bot_*}. */
    @JsonProperty("bot_derived_variables")
    private Set<String> botDerivedVariables = new HashSet<>();

    /** Variables still holding the customer's data ({@code customer_*}): personal data, never logged nor published. */
    @JsonProperty("customer_data_variables")
    private Set<String> customerDataVariables = new HashSet<>();

    /** Variables computed by SET from customer data, directly or through other ones. */
    @JsonProperty("customer_derived_variables")
    private Set<String> customerDerivedVariables = new HashSet<>();

    /**
     * What the bot sessions of the call have told, by key without the {@code bot_} prefix: the newest non-empty value
     * of each (BE-340). Unlike the {@code bot_*} variables it survives the start of the next session, which gets it.
     * Personal data: never logged nor published.
     */
    @JsonProperty("bot_memory")
    private Map<String, String> botMemory = new HashMap<>();

    // Domyślny konstruktor dla Jackson
    public IvrSessionData() {}

    public IvrSessionData(String callId, UUID ivrId, String currentNodeId, UUID tenantId) {
        this.callId = callId;
        this.ivrId = ivrId;
        this.currentNodeId = currentNodeId;
        this.tenantId = tenantId;
        this.retryCount = 0;
        this.dtmfBuffer = "";
        this.variables = new HashMap<>();
    }

    // =========================================================================
    // Gettery / settery podstawowe
    // =========================================================================

    public String getCallId()        { return callId; }
    public UUID   getIvrId()         { return ivrId; }
    public String getCurrentNodeId() { return currentNodeId; }
    public UUID   getTenantId()      { return tenantId; }
    public int    getRetryCount()    { return retryCount; }

    public void setCallId(String callId)               { this.callId = callId; }
    public void setIvrId(UUID ivrId)                   { this.ivrId = ivrId; }
    public void setCurrentNodeId(String currentNodeId) { this.currentNodeId = currentNodeId; }
    public void setTenantId(UUID tenantId)             { this.tenantId = tenantId; }
    public void setRetryCount(int retryCount)          { this.retryCount = retryCount; }

    public UUID getContactId() { return contactId; }
    public void setContactId(UUID contactId) { this.contactId = contactId; }

    public boolean isTwimlMode() { return twimlMode; }
    public void setTwimlMode(boolean twimlMode) { this.twimlMode = twimlMode; }

    public int getVoicebotVisits() { return voicebotVisits; }
    public void setVoicebotVisits(int voicebotVisits) { this.voicebotVisits = voicebotVisits; }

    public int getBotSessionsUsed() { return botSessionsUsed; }
    public void setBotSessionsUsed(int botSessionsUsed) { this.botSessionsUsed = botSessionsUsed; }

    public boolean isBotReentryNeedsInput() { return botReentryNeedsInput; }
    public void setBotReentryNeedsInput(boolean botReentryNeedsInput) { this.botReentryNeedsInput = botReentryNeedsInput; }

    public boolean isBotEscalated() { return botEscalated; }
    public void setBotEscalated(boolean botEscalated) { this.botEscalated = botEscalated; }

    public UUID getBotQueueId() { return botQueueId; }
    public void setBotQueueId(UUID botQueueId) { this.botQueueId = botQueueId; }

    /** Inkrementuje licznik prób. */
    public void incrementRetryCount() {
        this.retryCount++;
    }

    // =========================================================================
    // Gettery / settery COLLECT_DTMF
    // =========================================================================

    public String getCollectingDtmfForNodeId() { return collectingDtmfForNodeId; }
    public void   setCollectingDtmfForNodeId(String nodeId) { this.collectingDtmfForNodeId = nodeId; }

    public String getDtmfBuffer() {
        return dtmfBuffer != null ? dtmfBuffer : "";
    }

    public void setDtmfBuffer(String dtmfBuffer) {
        this.dtmfBuffer = dtmfBuffer != null ? dtmfBuffer : "";
    }

    /** Dołącza cyfrę do bufora DTMF. */
    public void appendDtmfDigit(String digit) {
        if (this.dtmfBuffer == null) this.dtmfBuffer = "";
        this.dtmfBuffer += digit;
    }

    /** Czyści bufor DTMF i pole collectingDtmfForNodeId (koniec zbierania). */
    public void clearDtmfCollection() {
        this.dtmfBuffer = "";
        this.collectingDtmfForNodeId = null;
    }

    // =========================================================================
    // Zmienne IVR
    // =========================================================================

    /**
     * Zwraca null-safe kopię mapy zmiennych IVR.
     * Nigdy nie zwraca null – pusta mapa gdy brak zmiennych.
     */
    public Map<String, String> getVariables() {
        if (variables == null) variables = new HashMap<>();
        return variables;
    }

    public void setVariables(Map<String, String> variables) {
        this.variables = variables != null ? variables : new HashMap<>();
    }

    /**
     * Ustawia wartość zmiennej IVR pod podaną nazwą.
     *
     * @param name  nazwa zmiennej (np. {@code "account_number"})
     * @param value wartość do zapisania
     */
    public void setVariable(String name, String value) {
        if (variables == null) variables = new HashMap<>();
        variables.put(name, value);
        botDataVariables.remove(name);
        botDerivedVariables.remove(name);
        customerDataVariables.remove(name);
        customerDerivedVariables.remove(name);
    }

    /** A variable holding data of the calling customer. */
    void setCustomerDataVariable(String name, String value) {
        setVariable(name, value);
        customerDataVariables.add(name);
    }

    /** The value just set was computed from customer data. */
    void markCustomerDerived(String name) {
        customerDerivedVariables.add(name);
    }

    /** True when the value is data of the calling customer or was computed from it. */
    boolean isCustomerData(String name) {
        return customerDataVariables.contains(name) || customerDerivedVariables.contains(name);
    }

    /**
     * True when the value must not leave for the bot provider nor be stored for the consultant: any
     * {@code customer_*} name and everything computed from customer data.
     */
    boolean isWithheldFromBot(String name) {
        return name != null && (name.regionMatches(true, 0, CustomerIvrVariables.PREFIX, 0,
                CustomerIvrVariables.PREFIX.length()) || isCustomerData(name));
    }

    void rememberBotData(String key, String value) {
        if (value != null && !value.isEmpty()) {
            botMemory.put(key, value);
        }
    }

    String rememberedBotData(String key) {
        return botMemory.get(key);
    }

    /** A variable holding data collected by the bot (BE-337). */
    void setBotDataVariable(String name, String value) {
        setVariable(name, value);
        botDataVariables.add(name);
    }

    /** A new bot session starts: what an earlier one has told is not valid for the flow any more (BE-339). */
    void clearBotDataVariables() {
        if (variables != null) {
            botDataVariables.forEach(variables::remove);
        }
        botDataVariables.clear();
    }

    /** A variable computed from sensitive ones: bot data (BE-337) or customer data. */
    void setBotDerivedVariable(String name, String value) {
        setVariable(name, value);
        botDerivedVariables.add(name);
    }

    boolean isBotDataVariable(String name) {
        return botDataVariables.contains(name);
    }

    /** True when the value must not be logged nor published: {@code bot_*}, customer data and what comes from them. */
    boolean isSensitiveVariable(String name) {
        return name != null && (name.startsWith(BotIvrVariables.PREFIX) || botDerivedVariables.contains(name)
                || isCustomerData(name));
    }

    /**
     * Pobiera wartość zmiennej IVR po nazwie.
     *
     * @param name nazwa zmiennej
     * @return wartość lub null gdy nie istnieje
     */
    public String getVariable(String name) {
        if (variables == null) return null;
        return variables.get(name);
    }
}
