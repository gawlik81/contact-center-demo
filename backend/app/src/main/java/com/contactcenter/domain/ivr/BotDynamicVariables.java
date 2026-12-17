package com.contactcenter.domain.ivr;

import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The ElevenLabs dynamic variables of a new bot session (BE-340): {@code ivr_<name>} for the IVR variables the
 * VOICEBOT node declares in {@code bot_input_variables} (never the whole session map), {@code bot_reason},
 * {@code bot_summary} and {@code bot_<key>} for its {@code bot_variables}. Every name is always present, so that a
 * placeholder of the agent's prompt is never left without its variable. The values are personal data sent to the
 * provider: never logged.
 */
@Slf4j
final class BotDynamicVariables {

    /**
     * Value of a variable without data. ElevenLabs does not document what an empty value does and it has not been
     * tried on a live agent yet: change to {@code "brak"} here if the empty text turns out to do harm.
     */
    static final String NO_DATA_VALUE = "";
    static final String IVR_PREFIX = "ivr_";
    static final int MAX_VALUE = 200;
    /** Limit of all values together, in UTF-8 bytes; the names are not counted. */
    static final int MAX_TOTAL_BYTES = 4096;
    /** {@code ${name}} in the value of a SET node, as the IVR engine resolves it. */
    private static final Pattern VARIABLE_REFERENCE = Pattern.compile("\\$\\{([^${}]*)}");

    private BotDynamicVariables() {
    }

    /**
     * Names of the variables whose values are not logged because of {@code bot_input_variables}: the declared ones of
     * any VOICEBOT node, everything that feeds them through SET nodes and everything SET computes from any of those,
     * both transitively. Read from the definition, so a value is hidden already before it reaches the declared name.
     */
    static Set<String> confidentialNames(IvrDefinition definition) {
        if (definition == null || definition.nodes() == null) {
            return Set.of();
        }
        List<IvrNode> nodes = definition.nodes().stream().filter(Objects::nonNull).toList();
        Set<String> names = nodes.stream()
                .flatMap(node -> list(node.botInputVariables()).stream())
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        if (names.isEmpty()) {
            return names;
        }
        Map<String, Set<String>> sources = new HashMap<>();
        for (IvrNode node : nodes) {
            if (node.type() == IvrNodeType.SET && node.variableName() != null && node.value() != null) {
                VARIABLE_REFERENCE.matcher(node.value()).results().forEach(reference ->
                        sources.computeIfAbsent(node.variableName(), target -> new HashSet<>())
                                .add(reference.group(1)));
            }
        }
        // Each pass adds names or stops, so cycles end. Backwards first: what flows into a declared variable.
        boolean grown = true;
        while (grown) {
            grown = false;
            for (Map.Entry<String, Set<String>> set : sources.entrySet()) {
                if (names.contains(set.getKey())) {
                    grown |= names.addAll(set.getValue());
                }
            }
        }
        // Then forwards: copies of any of them
        grown = true;
        while (grown) {
            grown = false;
            for (Map.Entry<String, Set<String>> set : sources.entrySet()) {
                if (!Collections.disjoint(set.getValue(), names)) {
                    grown |= names.add(set.getKey());
                }
            }
        }
        return names;
    }

    /**
     * @return all variables of the node, in the order of priority: {@code ivr_*} first, so that they are the last to
     *         be dropped when the total limit is exceeded; the ones that do not fit, and all after them, carry
     *         {@link #NO_DATA_VALUE}
     */
    static Map<String, String> build(IvrSessionData session, IvrNode node) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String name : list(node.botInputVariables())) {
            // Customer data never goes to the provider, also for trees saved before it was forbidden
            values.put(IVR_PREFIX + name,
                    session.isWithheldFromBot(name) ? "" : limited(session.getVariable(name), MAX_VALUE));
        }
        putBotData(values, session, "reason", BotIvrVariables.MAX_SUMMARY);
        putBotData(values, session, "summary", BotIvrVariables.MAX_SUMMARY);
        for (String key : list(node.botVariables())) {
            putBotData(values, session, key, MAX_VALUE);
        }

        int total = 0;
        int omitted = 0;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String value = entry.getValue();
            if (value.isEmpty()) {
                entry.setValue(NO_DATA_VALUE);
                continue;
            }
            total += value.getBytes(StandardCharsets.UTF_8).length;
            if (total > MAX_TOTAL_BYTES) {
                entry.setValue(NO_DATA_VALUE);
                omitted++;
            }
        }
        if (omitted > 0) {
            log.warn("[IVR] Dynamic variables of the bot over {} bytes, values left out: count={}, callId={}",
                    MAX_TOTAL_BYTES, omitted, session.getCallId());
        }
        return values;
    }

    private static void putBotData(Map<String, String> values, IvrSessionData session, String key, int max) {
        values.put(BotIvrVariables.PREFIX + key, limited(session.rememberedBotData(key), max));
    }

    private static String limited(String value, int max) {
        return BotIvrVariables.truncate(BotIvrVariables.sanitize(value), max);
    }

    private static List<String> list(List<String> names) {
        return names == null ? List.of() : names;
    }
}
