package com.contactcenter.domain.ivr;

import com.contactcenter.domain.contact.ContactHandoverData;
import com.contactcenter.domain.ivr.IvrEngineService.BotData;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What the consultant may see of a call (BE-345): the variables the VOICEBOT nodes of the tree declare
 * ({@code bot_input_variables}, {@code bot_variables}), {@code bot_reason} and {@code bot_summary}. Never any other
 * variable of the IVR session, which may hold anything typed on the keypad.
 */
final class BotHandoverData {

    private BotHandoverData() {
    }

    /**
     * @param session the IVR session of the call, null when it is lost
     * @param latest  data of the current bot session that may not be in the IVR session
     */
    static ContactHandoverData collect(IvrDefinition definition, IvrSessionData session, BotData latest) {
        Set<String> inputs = new LinkedHashSet<>();
        Set<String> keys = new LinkedHashSet<>();
        boolean hasBot = false;
        for (IvrNode node : definition == null || definition.nodes() == null ? List.<IvrNode>of() : definition.nodes()) {
            if (node == null || node.type() != IvrNodeType.VOICEBOT) {
                continue;
            }
            hasBot = true;
            addAll(inputs, node.botInputVariables());
            addAll(keys, node.botVariables());
        }
        if (!hasBot) {
            return ContactHandoverData.of(null, null, Map.of(), Map.of());
        }

        Map<String, String> ivrVariables = new LinkedHashMap<>();
        if (session != null) {
            inputs.stream().filter(name -> !session.isWithheldFromBot(name)).forEach(name ->
                    put(ivrVariables, name, session.getVariable(name), BotDynamicVariables.MAX_VALUE));
        }

        Map<String, String> collected = new LinkedHashMap<>();
        latest.collected().forEach((key, value) -> collected.putIfAbsent(key.toLowerCase(Locale.ROOT), value));
        Map<String, String> botVariables = new LinkedHashMap<>();
        keys.forEach(key -> put(botVariables, key, newest(collected.get(key), session, key),
                BotDynamicVariables.MAX_VALUE));

        Map<String, String> texts = new LinkedHashMap<>();
        put(texts, "reason", newest(latest.reason(), session, "reason"), BotIvrVariables.MAX_SUMMARY);
        put(texts, "summary", newest(latest.summary(), session, "summary"), BotIvrVariables.MAX_SUMMARY);
        return ContactHandoverData.of(texts.get("reason"), texts.get("summary"), ivrVariables, botVariables);
    }

    private static String newest(String latest, IvrSessionData session, String key) {
        if (!BotIvrVariables.sanitize(latest).isEmpty()) {
            return latest;
        }
        return session == null ? null : session.rememberedBotData(key);
    }

    private static void put(Map<String, String> target, String name, String value, int max) {
        String clean = BotIvrVariables.truncate(BotIvrVariables.sanitize(value), max);
        if (!clean.isEmpty()) {
            target.put(name, clean);
        }
    }

    private static void addAll(Set<String> target, List<String> names) {
        if (names != null) {
            names.stream().filter(Objects::nonNull).forEach(target::add);
        }
    }
}
