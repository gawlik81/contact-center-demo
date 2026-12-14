package com.contactcenter.domain.voicebot.elevenlabs;

import com.contactcenter.domain.ivr.IvrEngineService;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * What the agent tells the consultant when escalating. The values are written by an LLM from what the caller said, so
 * the compact constructor bounds them (truncates, never rejects: the caller must still reach a human) and removes
 * characters PostgreSQL {@code jsonb} refuses (NUL, unpaired surrogates).
 */
public record ElevenLabsHandoffContext(String reason, String summary, Map<String, String> collectedData,
                                       Map<String, String> scalarData, int omittedEntries) {

    public static final int MAX_REASON = 500;
    public static final int MAX_SUMMARY = 2000;
    public static final int MAX_ENTRIES = 20;
    public static final int MAX_KEY = 64;
    public static final int MAX_VALUE = 200;

    public ElevenLabsHandoffContext(String reason, String summary, Map<String, String> collectedData) {
        this(reason, summary, collectedData, collectedData);
    }

    public ElevenLabsHandoffContext(String reason, String summary, Map<String, String> collectedData,
                                    Map<String, String> scalarData) {
        this(reason, summary, collectedData, scalarData, 0);
    }

    public ElevenLabsHandoffContext {
        reason = clean(reason, MAX_REASON);
        summary = clean(summary, MAX_SUMMARY);
        Map<String, String> bounded = new LinkedHashMap<>();
        if (collectedData != null) {
            for (Map.Entry<String, String> entry : collectedData.entrySet()) {
                String key = clean(entry.getKey(), MAX_KEY);
                String value = clean(entry.getValue(), MAX_VALUE);
                if (!key.isEmpty() && !value.isEmpty()) {
                    if (bounded.size() < MAX_ENTRIES) {
                        bounded.put(key, value);
                    } else {
                        omittedEntries++;
                    }
                }
            }
        }
        collectedData = Collections.unmodifiableMap(bounded);

        // For the IVR (BE-337): not capped, so that a declared key cannot be pushed out by undeclared ones or by
        // objects. The request body is size-limited and only declared keys (at most 20) become variables.
        Map<String, String> scalar = new LinkedHashMap<>();
        if (scalarData != null) {
            scalarData.forEach((name, text) -> {
                String key = clean(name, MAX_KEY).toLowerCase(Locale.ROOT);
                String value = clean(text, MAX_VALUE);
                if (!key.isEmpty() && !value.isEmpty()) {
                    scalar.putIfAbsent(key, value);
                }
            });
        }
        scalarData = Collections.unmodifiableMap(scalar);
    }

    /** What the IVR may use as variables (BE-337); {@code scalarData} has no objects or arrays. */
    IvrEngineService.BotData toBotData() {
        return new IvrEngineService.BotData(reason, summary, scalarData);
    }

    /** At most {@code max} code points; control characters other than line breaks and tabs are dropped. */
    private static String clean(String text, int max) {
        if (text == null) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        text.strip().codePoints()
                .filter(c -> c == '\n' || c == '\t'
                        || (!Character.isISOControl(c) && Character.getType(c) != Character.SURROGATE))
                .limit(max)
                .forEach(result::appendCodePoint);
        return result.toString();
    }

    /** Metadata of the VOICEBOT stage - the contract read by the agent desktop (FE-190). */
    Map<String, Object> toStageMetadata() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put(ElevenLabsVoicebot.META_BOT_PROVIDER, ElevenLabsVoicebot.BOT_PROVIDER);
        metadata.put("handoff_reason", reason);
        metadata.put("handoff_summary", summary);
        metadata.put("collected_data", collectedData);
        return metadata;
    }
}
