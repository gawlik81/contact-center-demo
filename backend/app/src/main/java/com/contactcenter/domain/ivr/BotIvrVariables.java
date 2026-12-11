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

    private BotIvrVariables() {
    }

    /**
     * Validates the fields BE-337 added or restricted, before a tree is saved.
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
            String name = PREFIX + key;
            if (session.getVariables().containsKey(name) && !session.isBotDataVariable(name)) {
                log.warn("[IVR] Variable set by the tree is not replaced by bot data: name={}, callId={}",
                        name, session.getCallId());
                return;
            }
            session.setBotDataVariable(name, sanitize(value));
        });
    }

    /** No variable references and no characters TwiML (XML 1.0) refuses. */
    private static String sanitize(String value) {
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
