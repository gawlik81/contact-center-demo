package com.contactcenter.domain.ivr;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Węzeł drzewa IVR.
 *
 * <p>Reprezentuje pojedynczy krok przepływu IVR. Typ węzła ({@link IvrNodeType}) decyduje
 * o logice wykonania. Pola opcjonalne (audioId, options, queueId) są używane zależnie od typu.
 *
 * @param nodeId         unikalny identyfikator węzła (UUID jako string)
 * @param type           typ węzła – decyduje o zachowaniu silnika IVR
 * @param prompt         tekst komunikatu (fallback gdy brak audioId, lub dla TTS)
 * @param audioId        UUID pliku audio z tabeli ivr_audio (opcjonalne)
 * @param options        opcje wyboru DTMF (dla MENU i COLLECT_DTMF)
 * @param queueId        UUID kolejki docelowej (dla QUEUE_TRANSFER)
 * @param timeoutSeconds czas oczekiwania na wejście DTMF w sekundach (domyślnie 10)
 * @param maxRetries     maksymalna liczba prób ponownego odtworzenia komunikatu (domyślnie 3)
 * @param variableName   nazwa zmiennej sesji (COLLECT_DTMF – zapis zebranych cyfr; SET/IF/SWITCH – zmienna operacji)
 * @param minDigits      minimalna liczba cyfr wymagana do zakończenia zbierania (domyślnie 1)
 * @param maxDigits      maksymalna liczba cyfr – po osiągnięciu auto-zakończenie (domyślnie 1)
 * @param finishOnKey    klawisz kończący zbieranie cyfr (domyślnie "#"; pusty string = auto po maxDigits)
 * @param value          wartość do ustawienia (SET); może zawierać interpolację {@code ${zmienna}}
 * @param operator       operator porównania dla IF: EQUALS, NOT_EQUALS, CONTAINS, STARTS_WITH,
 *                       IS_EMPTY, NOT_EMPTY, MATCHES_REGEX (domyślnie EQUALS)
 * @param compareValue   wartość porównania dla IF; może zawierać interpolację {@code ${zmienna}}
 * @param botVariables   VOICEBOT: klucze {@code collected_data} bota, które stają się zmiennymi {@code bot_<klucz>}
 *                       (BE-337)
 * @param botInputVariables VOICEBOT: nazwy zmiennych IVR przekazywanych agentowi jako {@code ivr_<nazwa>} (BE-340);
 *                       pusta lista = nic
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record IvrNode(
        @JsonProperty("node_id") String nodeId,
        @JsonProperty("type") IvrNodeType type,
        @JsonProperty("prompt") String prompt,
        @JsonProperty("audio_id") String audioId,
        @JsonProperty("options") List<IvrOption> options,
        @JsonProperty("queue_id") String queueId,
        @JsonProperty("timeout_seconds") int timeoutSeconds,
        @JsonProperty("max_retries") int maxRetries,
        @JsonProperty("variable_name") String variableName,
        @JsonProperty("min_digits") int minDigits,
        @JsonProperty("max_digits") int maxDigits,
        @JsonProperty("finish_on_key") String finishOnKey,
        @JsonProperty("value") String value,
        @JsonProperty("operator") String operator,
        @JsonProperty("compare_value") String compareValue,
        @JsonProperty("bot_variables") @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> botVariables,
        @JsonProperty("bot_input_variables") @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> botInputVariables
) {
    /** A node without {@code bot_input_variables}. */
    public IvrNode(String nodeId, IvrNodeType type, String prompt, String audioId, List<IvrOption> options,
                   String queueId, int timeoutSeconds, int maxRetries, String variableName, int minDigits,
                   int maxDigits, String finishOnKey, String value, String operator, String compareValue,
                   List<String> botVariables) {
        this(nodeId, type, prompt, audioId, options, queueId, timeoutSeconds, maxRetries, variableName, minDigits,
                maxDigits, finishOnKey, value, operator, compareValue, botVariables, null);
    }

    /** A node without {@code bot_variables} and {@code bot_input_variables}. */
    public IvrNode(String nodeId, IvrNodeType type, String prompt, String audioId, List<IvrOption> options,
                   String queueId, int timeoutSeconds, int maxRetries, String variableName, int minDigits,
                   int maxDigits, String finishOnKey, String value, String operator, String compareValue) {
        this(nodeId, type, prompt, audioId, options, queueId, timeoutSeconds, maxRetries, variableName, minDigits,
                maxDigits, finishOnKey, value, operator, compareValue, null, null);
    }

    /**
     * Wartości domyślne dla pól opcjonalnych.
     */
    public IvrNode {
        if (timeoutSeconds <= 0) timeoutSeconds = 10;
        if (maxRetries <= 0)     maxRetries = 3;
        if (minDigits <= 0)      minDigits = 1;
        if (maxDigits <= 0)      maxDigits = 1;
        if (finishOnKey == null) finishOnKey = "#";
        if (operator == null)    operator = "EQUALS";
    }

    /**
     * Wyszukuje opcję odpowiadającą podanemu kluczowi DTMF.
     *
     * @param key klawisz DTMF lub specjalna wartość ("timeout", "no-input")
     * @return opcja lub null gdy nie znaleziono
     */
    public IvrOption findOption(String key) {
        if (options == null || key == null) return null;
        return options.stream()
                .filter(opt -> key.equals(opt.key()))
                .findFirst()
                .orElse(null);
    }
}
