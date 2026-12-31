package com.contactcenter.domain.telephony;

import java.util.function.Supplier;

/**
 * BE-433: whether the {@code CALL_OUTBOUND} published for the call being placed on this thread rings in the agent's
 * browser. The dialer and scheduled callbacks switch it off for a MOBILE agent: that call rings on the phone only
 * (supervisors still get the event).
 */
public final class WebOffer {

    /** {@code CallEvent} metadata key; value {@code "false"} = not offered to the agent's browser. */
    public static final String METADATA_KEY = "webOffer";

    private static final ThreadLocal<Boolean> SUPPRESSED = new ThreadLocal<>();

    private WebOffer() {
    }

    public static <T> T suppressed(Supplier<T> placeCall) {
        SUPPRESSED.set(Boolean.TRUE);
        try {
            return placeCall.get();
        } finally {
            SUPPRESSED.remove();
        }
    }

    /** Whether the event must not be shown as a ringing card in the agent's browser. */
    public static boolean isNotOffered(CallEvent event) {
        return event.getMetadata() != null && "false".equals(event.getMetadata().get(METADATA_KEY));
    }

    public static boolean isSuppressed() {
        return SUPPRESSED.get() != null;
    }
}
