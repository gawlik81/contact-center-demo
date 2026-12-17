package com.contactcenter.domain.telephony;

import com.twilio.exception.ApiException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import org.apache.http.conn.ConnectTimeoutException;

/**
 * Null-safe helpers for {@link ApiException}.
 *
 * <p>In Twilio SDK 10.x {@code NetworkHttpClient.makeRequest} wraps an {@code IOException} (timeout, connection
 * reset) in an {@code ApiException} whose {@code code} and {@code statusCode} are both {@code null}. Comparing them
 * with {@code ==} auto-unboxes and throws an NPE, so every comparison has to go through this class.
 */
public final class TwilioErrors {

    /** Twilio error code: the requested resource (e.g. a call) does not exist. */
    public static final int RESOURCE_NOT_FOUND_CODE = 20404;

    private TwilioErrors() {
    }

    /** True when Twilio answered "not found" (error code 20404 or HTTP 404). False for network errors. */
    public static boolean isNotFound(ApiException e) {
        return Integer.valueOf(RESOURCE_NOT_FOUND_CODE).equals(e.getCode())
                || Integer.valueOf(404).equals(e.getStatusCode());
    }

    /**
     * True when there was no answer from Twilio at all: no error code, no HTTP status and an {@link IOException}
     * cause (what {@code NetworkHttpClient} wraps). The outcome of the request is unknown.
     */
    public static boolean isNetworkError(ApiException e) {
        return e.getCode() == null && e.getStatusCode() == null && e.getCause() instanceof IOException;
    }

    /**
     * True when the request certainly did not take effect: Twilio answered 4xx, or the connection was never
     * established (connect failure, unknown host, connect timeout). Anything else leaves the outcome unknown.
     */
    public static boolean certainlyNotApplied(RuntimeException e) {
        if (e instanceof ApiException api && api.getStatusCode() != null) {
            return api.getStatusCode() >= 400 && api.getStatusCode() < 500;
        }
        Throwable cause = e.getCause();
        return cause instanceof ConnectException
                || cause instanceof UnknownHostException
                || cause instanceof ConnectTimeoutException;
    }
}
