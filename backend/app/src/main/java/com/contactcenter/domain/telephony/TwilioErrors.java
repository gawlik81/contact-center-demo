package com.contactcenter.domain.telephony;

import com.twilio.exception.ApiConnectionException;
import com.twilio.exception.ApiException;
import com.contactcenter.domain.telephony.TelephonyAdapter.TelephonyException;
import com.twilio.exception.TwilioException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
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

    private static final int MAX_CAUSE_DEPTH = 10;

    private TwilioErrors() {
    }

    /**
     * BE-469: a text about {@code error} that is safe to log, store or return. Twilio quotes the dialled number in its
     * messages, so a failure that involves the SDK is reduced to its type, error code and HTTP status. Anything else
     * keeps its own message (a {@link TelephonyException} message is safe by construction).
     */
    public static String describe(Throwable error) {
        if (!involvesTwilio(error, 0)) {
            return error == null ? null : error.getMessage();
        }
        Throwable t = error;
        for (int depth = 0; t != null && depth < MAX_CAUSE_DEPTH; t = t.getCause(), depth++) {
            if (t instanceof TwilioException) {
                return label(t);
            }
        }
        return label(error);
    }

    /**
     * BE-469: {@code error} itself when the SDK is not involved; otherwise a copy without any message, with the same
     * stack traces. Only {@link ApiException} (with code and status), {@link ApiConnectionException} and the
     * {@link IOException} types that {@link #isNetworkError} / {@link #certainlyNotApplied} look at keep their type;
     * everything else becomes a {@code RuntimeException}.
     */
    @SuppressWarnings("unchecked")
    public static <T extends Throwable> T scrub(T error) {
        return involvesTwilio(error, 0) ? (T) copy(error, 0) : error;
    }

    private static boolean involvesTwilio(Throwable t, int depth) {
        if (t == null || depth >= MAX_CAUSE_DEPTH || t instanceof TelephonyException) {
            return false;
        }
        if (t instanceof TwilioException || involvesTwilio(t.getCause(), depth + 1)) {
            return true;
        }
        for (Throwable suppressed : t.getSuppressed()) {
            if (involvesTwilio(suppressed, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static String label(Throwable t) {
        String type = t.getClass().getSimpleName();
        return t instanceof ApiException api
                ? type + " code=" + api.getCode() + " status=" + api.getStatusCode()
                : type;
    }

    private static Throwable copy(Throwable t, int depth) {
        if (t == null || depth >= MAX_CAUSE_DEPTH) {
            return null;
        }
        Throwable cause = copy(t.getCause(), depth + 1);
        Throwable copy;
        if (t instanceof ApiException api) {
            copy = new ApiException(label(t), api.getCode(), null, api.getStatusCode(), cause);
        } else if (t instanceof ApiConnectionException) {
            copy = new ApiConnectionException(label(t), cause);
        } else if (t instanceof IOException) {
            copy = copyIo((IOException) t);
            if (cause != null) {
                copy.initCause(cause);
            }
        } else {
            copy = new RuntimeException(label(t), cause);
        }
        copy.setStackTrace(t.getStackTrace());
        for (Throwable suppressed : t.getSuppressed()) {
            Throwable safe = copy(suppressed, depth + 1);
            if (safe != null) {
                copy.addSuppressed(safe);
            }
        }
        return copy;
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

    /** The network exception types classification depends on, with the type name as the only message. */
    private static IOException copyIo(IOException e) {
        String message = label(e);
        if (e instanceof ConnectTimeoutException) {
            return new ConnectTimeoutException(message);
        }
        if (e instanceof ConnectException) {
            return new ConnectException(message);
        }
        if (e instanceof UnknownHostException) {
            return new UnknownHostException(message);
        }
        if (e instanceof SocketTimeoutException) {
            return new SocketTimeoutException(message);
        }
        return new IOException(message);
    }
}
