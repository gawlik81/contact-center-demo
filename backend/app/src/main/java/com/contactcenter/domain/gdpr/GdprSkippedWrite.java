package com.contactcenter.domain.gdpr;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

import java.util.UUID;

/**
 * Makes a system write that was skipped because the contact is anonymised (BE-374) visible: a plugin or another
 * background path tried to write personal data back to an anonymised contact and the conditional write refused it.
 * Same style as {@code GdprOrphanS3Object}: a fixed log marker plus a counter tagged with the code path. The log line
 * carries the contact id only (a UUID, no personal data).
 */
@Slf4j
public final class GdprSkippedWrite {

    /** Fixed marker to grep for. */
    public static final String LOG_MARKER = "GDPR_WRITE_SKIPPED";

    /** Micrometer counter name; tagged with the code path whose write was skipped. */
    public static final String METRIC = "gdpr.skipped.writes";

    private GdprSkippedWrite() {
    }

    /**
     * @param registry  may be null (no metrics in a bare context)
     * @param contactId the anonymised contact
     * @param source    code path, e.g. {@code contact.notes}
     */
    public static void report(MeterRegistry registry, UUID contactId, String source) {
        log.info("{} contactId={}, source={} - the contact is anonymised, the write was skipped",
                LOG_MARKER, contactId, source);
        if (registry != null) {
            registry.counter(METRIC, "source", source).increment();
        }
    }
}
