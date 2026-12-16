package com.contactcenter.domain.recording;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

import java.util.UUID;

/**
 * Makes a failed BE-314 compensation visible: an object was uploaded for a contact that has been anonymised in the
 * meantime, the write that should reference it was rejected, and deleting the object failed as well. The object stays
 * in S3 until somebody removes it, so it is reported with a fixed log marker and a counter that ops can alert on.
 * No retry mechanism exists yet (out of scope); the marker line carries what a reconciliation needs: the contact id and
 * the key (both only UUIDs and a path, no content or personal data).
 */
@Slf4j
public final class GdprOrphanS3Object {

    /** Fixed marker to grep or alert on. */
    public static final String LOG_MARKER = "GDPR_ORPHAN_S3_OBJECT";

    /** Micrometer counter name; tagged with the code path that failed to compensate. */
    public static final String METRIC = "gdpr.orphan.s3.objects";

    private GdprOrphanS3Object() {
    }

    /**
     * @param registry  may be null (no metrics in a bare context)
     * @param contactId the anonymised contact; null when the caller does not know it
     * @param s3Key     the object that could not be deleted
     * @param source    code path, e.g. {@code recording} or {@code eml}
     */
    public static void report(MeterRegistry registry, UUID contactId, String s3Key, String source) {
        log.error("{} contactId={}, s3Key={}, source={} - deleting the object of an anonymised contact failed, "
                + "manual removal needed", LOG_MARKER, contactId, s3Key, source);
        if (registry != null) {
            registry.counter(METRIC, "source", source).increment();
        }
    }
}
