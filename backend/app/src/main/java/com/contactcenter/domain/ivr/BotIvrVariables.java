package com.contactcenter.domain.ivr;

import com.contactcenter.domain.ivr.IvrEngineService.BotData;
import lombok.extern.slf4j.Slf4j;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Data collected by the bot as IVR session variables {@code bot_*} (BE-337). The values are written by an LLM from what
 * the caller said: they are untrusted and personal, so only keys declared in the VOICEBOT node become variables, and
 * their values are never logged nor published.
 */
@Slf4j
public final class BotIvrVariables {

    public static final String PREFIX = "bot_";
    static final int MAX_DECLARED = 20;
    static final int MAX_SUMMARY = 500;
    private static final String REASON = "reason";
    private static final String SUMMARY = "summary";
    private static final Pattern KEY = Pattern.compile("[a-z0-9_]{1,40}");
    private static final Pattern INPUT_NAME = Pattern.compile("[A-Za-z0-9_]{1,40}");
    /** Internal and ElevenLabs system variables, which {@code bot_input_variables} must not name (BE-340). */
    private static final List<String> FORBIDDEN_INPUT_PREFIXES = List.of("voicebot_", PREFIX, "cc_", "system__",
            CustomerIvrVariables.PREFIX);

    private BotIvrVariables() {
    }

    /**
     * Validates the fields BE-337 and BE-340 added or restricted, before a tree is saved.
     *
     * @throws IvrDefinitionValidationException with {@code nodes.<node_id>.<field>} as keys
     */
    static void validate(IvrDefinition definition) {
        if (definition == null || definition.nodes() == null) {
            return;
        }
        Map<String, String> errors = new LinkedHashMap<>();
        for (IvrNode node : definition.nodes()) {
            if (node == null) {
                continue;
            }
            String error = declarationError(node.botVariables());
            if (error != null) {
                errors.put("nodes." + node.nodeId() + ".bot_variables", error);
            }
            String inputError = inputDeclarationError(node.botInputVariables());
            if (inputError != null) {
                errors.put("nodes." + node.nodeId() + ".bot_input_variables", inputError);
            }
            if ("MATCHES_REGEX".equals(node.operator()) && node.compareValue() != null
                    && node.compareValue().contains("${" + PREFIX)) {
                errors.put("nodes." + node.nodeId() + ".compare_value",
                        "Zmienna bot_* nie może być częścią wyrażenia regularnego");
            }
        }
        if (!errors.isEmpty()) {
            throw new IvrDefinitionValidationException(errors);
        }
    }

    private static String declarationError(List<String> keys) {
        if (keys == null) {
            return null;
        }
        if (keys.size() > MAX_DECLARED) {
            return "Można zadeklarować najwyżej " + MAX_DECLARED + " zmiennych";
        }
        Set<String> seen = new HashSet<>();
        for (String key : keys) {
            if (key == null || !KEY.matcher(key).matches()) {
                return "Nazwa może zawierać tylko a-z, 0-9 i _ (1-40 znaków, bez prefiksu bot_)";
            }
            if (REASON.equals(key) || SUMMARY.equals(key)) {
                return "Nazwy reason i summary są zarezerwowane";
            }
            if (!seen.add(key)) {
                return "Nazwy nie mogą się powtarzać";
            }
        }
        return null;
    }

    private static String inputDeclarationError(List<String> names) {
        if (names == null) {
            return null;
        }
        if (names.size() > MAX_DECLARED) {
            return "Można zadeklarować najwyżej " + MAX_DECLARED + " zmiennych";
        }
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            if (name == null || !INPUT_NAME.matcher(name).matches()) {
                return "Nazwa może zawierać tylko litery a-z i A-Z, cyfry i _ (1-40 znaków)";
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (FORBIDDEN_INPUT_PREFIXES.stream().anyMatch(lower::startsWith)) {
                return "Nazwa nie może zaczynać się od " + String.join(", ", FORBIDDEN_INPUT_PREFIXES);
            }
            if (!seen.add(name)) {
                return "Nazwy nie mogą się powtarzać";
            }
        }
        return null;
    }

    /**
     * Sets {@code bot_reason}, {@code bot_summary} and every declared {@code bot_<key>}, empty when there is no data. A
     * variable the tree has set itself (SET, COLLECT_DTMF) keeps its value; one from an earlier bot session is replaced.
     */
    static void apply(IvrSessionData session, IvrNode botNode, BotData data) {
        Map<String, String> collected = new LinkedHashMap<>();
        data.collected().forEach((key, value) -> collected.putIfAbsent(key.toLowerCase(Locale.ROOT), value));

        Map<String, String> values = new LinkedHashMap<>();
        values.put(REASON, data.reason());
        values.put(SUMMARY, truncate(sanitize(data.summary()), MAX_SUMMARY));
        if (botNode.botVariables() != null) {
            botNode.botVariables().forEach(key -> values.put(key, collected.get(key)));
        }
        values.forEach((key, value) -> {
            String clean = sanitize(value);
            // For the next bot session of the call (BE-340): an item an earlier session had is kept
            session.rememberBotData(key, clean);
            String name = PREFIX + key;
            if (session.getVariables().containsKey(name) && !session.isBotDataVariable(name)) {
                log.warn("[IVR] Variable set by the tree is not replaced by bot data: name={}, callId={}",
                        name, session.getCallId());
                return;
            }
            session.setBotDataVariable(name, clean);
        });
    }

    /**
     * Keeps reason, summary and the declared items in the memory of the session, without setting any variable of the
     * tree, so that they reach the consultant also when the call is queued directly (BE-345).
     */
    static void remember(IvrSessionData session, Set<String> declared, BotData data) {
        session.rememberBotData(REASON, sanitize(data.reason()));
        session.rememberBotData(SUMMARY, truncate(sanitize(data.summary()), MAX_SUMMARY));
        data.collected().forEach((key, value) -> {
            String lower = key.toLowerCase(Locale.ROOT);
            if (declared.contains(lower)) {
                session.rememberBotData(lower, sanitize(value));
            }
        });
    }

    /** No variable references and no characters TwiML (XML 1.0) refuses. */
    static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        String result = value.codePoints()
                .filter(c -> c == '\t' || c == '\n' || c >= 0x20 && !(c >= 0xD800 && c <= 0xDFFF)
                        && c != 0xFFFE && c != 0xFFFF)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
        while (result.contains("${")) {
            result = result.replace("${", "");
        }
        return result.strip();
    }

    /** At most {@code max} chars, without cutting a surrogate pair in half. */
    static String truncate(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }
}
