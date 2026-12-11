package com.contactcenter.domain.voicebot.elevenlabs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Key-by-key merge of {@code collected_data} on the VOICEBOT stage (BE-338). A stored item is never removed, only
 * replaced by a newer value of the same key (any letter case). Items of {@code escalate} take precedence over those
 * of {@code save_data}, whatever the order of the writes; their keys are remembered in {@code escalate_keys}.
 */
final class CollectedDataMerge {

    static final String DATA = "collected_data";
    static final String ESCALATE_KEYS = "escalate_keys";

    /** @param omitted new items left out because the stage is full */
    record Result(Map<String, Object> metadata, int omitted) {}

    private CollectedDataMerge() {
    }

    /**
     * New keys are added while there are fewer than {@link ElevenLabsHandoffContext#MAX_ENTRIES}. Those of
     * {@code escalate} and those the IVR declares may go up to twice as many, so that others cannot push them out.
     *
     * @param current  metadata of the stage now
     * @param patch    top-level keys to set; its {@code collected_data} is merged item by item
     * @param declared lower-case keys of {@code bot_variables}
     */
    static Result merge(Map<String, Object> current, Map<String, Object> patch, boolean fromEscalate,
                        Set<String> declared) {
        Map<String, Object> data = new LinkedHashMap<>(map(current.get(DATA)));
        Set<String> escalateKeys = new LinkedHashSet<>();
        if (current.get(ESCALATE_KEYS) instanceof List<?> keys) {
            keys.forEach(key -> escalateKeys.add(String.valueOf(key)));
        }
        List<Map.Entry<String, Object>> incoming = new ArrayList<>(map(patch.get(DATA)).entrySet());
        // declared first: they get the free places before anything else does
        incoming.sort((a, b) -> Boolean.compare(!declared.contains(lower(a.getKey())),
                !declared.contains(lower(b.getKey()))));
        int omitted = 0;
        for (Map.Entry<String, Object> entry : incoming) {
            String key = lower(entry.getKey());
            if (!fromEscalate && escalateKeys.contains(key)) {
                continue;
            }
            boolean known = data.keySet().removeIf(existing -> lower(existing).equals(key));
            int limit = ElevenLabsHandoffContext.MAX_ENTRIES
                    * (fromEscalate || declared.contains(key) ? 2 : 1);
            if (!known && data.size() >= limit) {
                omitted++;
                continue;
            }
            data.put(entry.getKey(), entry.getValue());
            if (fromEscalate) {
                escalateKeys.add(key);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>(current);
        result.putAll(patch);
        result.put(DATA, data);
        if (!escalateKeys.isEmpty()) {
            result.put(ESCALATE_KEYS, List.copyOf(escalateKeys));
        }
        return new Result(result, omitted);
    }

    private static Map<String, Object> map(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> source) {
            source.forEach((key, item) -> result.put(String.valueOf(key), item));
        }
        return result;
    }

    private static String lower(String key) {
        return key.toLowerCase(Locale.ROOT);
    }
}
