package com.contactcenter.domain.contact;

import java.time.Instant;
import java.util.Map;

/**
 * Data of the IVR and the voicebot shown to the consultant who takes a contact over (BE-345). Holds only the variables
 * declared on VOICEBOT nodes plus {@code bot_reason} and {@code bot_summary}. Personal data: never logged, so
 * {@link #toString()} shows no values.
 *
 * @param reason       {@code bot_reason}, null when unknown
 * @param summary      {@code bot_summary}, null when unknown
 * @param ivrVariables declared {@code bot_input_variables} by name
 * @param botVariables declared {@code bot_variables} by key (without the {@code bot_} prefix)
 * @param capturedAt   first capture; null on data not yet stored
 * @param updatedAt    last capture; null on data not yet stored
 */
public record ContactHandoverData(String reason, String summary, Map<String, String> ivrVariables,
                                  Map<String, String> botVariables, Instant capturedAt, Instant updatedAt) {

    /** New data to be captured. */
    public static ContactHandoverData of(String reason, String summary, Map<String, String> ivrVariables,
                                         Map<String, String> botVariables) {
        return new ContactHandoverData(reason, summary, ivrVariables, botVariables, null, null);
    }

    public boolean isEmpty() {
        return isBlank(reason) && isBlank(summary) && ivrVariables.isEmpty() && botVariables.isEmpty();
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    @Override
    public String toString() {
        return "ContactHandoverData[ivrVariables=" + ivrVariables.size() + ", botVariables=" + botVariables.size() + "]";
    }
}
