package com.contactcenter.domain.telephony.ringfirst;

/**
 * The only data about the customer that leaves the server for the agent's phone before the agent answers (BE-356).
 *
 * <p><strong>Owner decision 2026-12-27 (Q-4, EPIC-36-PLAN section 14):</strong> the call parameters carry the queue
 * name and the number MASKED to its last three digits, nothing else. They travel in Twilio's request, in the push
 * payload (Google) and appear on the lock screen, so never the customer's first / last name and never the full number.
 * Any new field here needs a new owner decision.
 */
public final class CallerLabel {

    /** Shown instead of a number that is missing or too short to mask meaningfully. */
    static final String UNKNOWN_NUMBER = "\u2022\u2022\u2022";
    /** Digits of the number that stay readable. */
    static final int VISIBLE_DIGITS = 3;
    /** Longest queue name put into the label (the rest is cut): the label must stay short on a lock screen. */
    static final int MAX_QUEUE_NAME = 40;
    private static final String MASK_GROUP = "\u2022\u2022\u2022";
    private static final String SEPARATOR = " \u00b7 ";

    private CallerLabel() {
    }

    /**
     * Masks a phone number to its last {@value #VISIBLE_DIGITS} digits: {@code +48123456789} gives
     * {@code ••• ••• 789}. The country prefix is NOT kept (it cannot be told from the subscriber digits without a
     * numbering-plan library, and the fewer digits leave the server the better). A number with fewer than
     * {@code VISIBLE_DIGITS + 1} digits is masked completely, so a short number is never revealed in full.
     */
    public static String maskNumber(String number) {
        if (number == null) {
            return UNKNOWN_NUMBER;
        }
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < number.length(); i++) {
            char c = number.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            }
        }
        if (digits.length() <= VISIBLE_DIGITS) {
            return UNKNOWN_NUMBER;
        }
        String tail = digits.substring(digits.length() - VISIBLE_DIGITS);
        return MASK_GROUP + " " + MASK_GROUP + " " + tail;
    }

    /** {@code <queue name> · ••• ••• 789}; a missing queue name leaves only the masked number. */
    public static String label(String queueName, String number) {
        String masked = maskNumber(number);
        String queue = sanitizeQueueName(queueName);
        return queue.isEmpty() ? masked : queue + SEPARATOR + masked;
    }

    private static String sanitizeQueueName(String queueName) {
        if (queueName == null) {
            return "";
        }
        // control characters out; whitespace collapsed
        String cleaned = queueName.replaceAll("\\p{Cntrl}", " ").trim().replaceAll("\\s+", " ");
        if (cleaned.length() > MAX_QUEUE_NAME) {
            cleaned = cleaned.substring(0, MAX_QUEUE_NAME).trim();
        }
        return cleaned;
    }
}
