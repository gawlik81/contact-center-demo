package com.contactcenter.domain.telephony;

import java.io.StringWriter;
import java.io.PrintWriter;
import com.twilio.exception.ApiConnectionException;
import com.contactcenter.support.PhoneLeakCapture;
import static org.assertj.core.api.Assertions.assertThat;

import com.twilio.exception.ApiException;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;

class TwilioErrorsTest {

    private static ApiException network() {
        return new ApiException("timeout", new SocketTimeoutException());
    }

    @Test
    void networkErrorHasNoCodeAndIsNotNotFound() {
        ApiException e = network();
        assertThat(TwilioErrors.isNetworkError(e)).isTrue();
        assertThat(TwilioErrors.isNotFound(e)).isFalse();
    }

    @Test
    void notFoundByCodeOrStatus() {
        assertThat(TwilioErrors.isNotFound(new ApiException("x", 20404, null, null, null))).isTrue();
        assertThat(TwilioErrors.isNotFound(new ApiException("x", null, null, 404, null))).isTrue();
        assertThat(TwilioErrors.isNetworkError(new ApiException("x", 20404, null, 404, null))).isFalse();
    }

    @Test
    void otherErrorsAreNeither() {
        ApiException e = new ApiException("x", 21211, null, 400, null);
        assertThat(TwilioErrors.isNotFound(e)).isFalse();
        assertThat(TwilioErrors.isNetworkError(e)).isFalse();
    }

    @Test
    void apiExceptionWithoutIoCauseIsNotANetworkError() {
        assertThat(TwilioErrors.isNetworkError(new ApiException("no cause"))).isFalse();
        assertThat(TwilioErrors.isNetworkError(new ApiException("x", new IllegalStateException()))).isFalse();
    }

    @Test
    void certainlyNotAppliedFor4xxAndConnectFailuresOnly() {
        assertThat(TwilioErrors.certainlyNotApplied(new ApiException("x", 21211, null, 400, null))).isTrue();
        assertThat(TwilioErrors.certainlyNotApplied(new ApiException("x", 0, null, 500, null))).isFalse();
        assertThat(TwilioErrors.certainlyNotApplied(
                new ApiException("x", new java.net.ConnectException("refused")))).isTrue();
        assertThat(TwilioErrors.certainlyNotApplied(
                new ApiException("x", new java.net.UnknownHostException("h")))).isTrue();
        assertThat(TwilioErrors.certainlyNotApplied(network())).isFalse();
    }

    @Test
    void certainlyNotAppliedIsFalseForRuntimeExceptionWithoutCause() {
        assertThat(TwilioErrors.certainlyNotApplied(new ApiException("no cause"))).isFalse();
        assertThat(TwilioErrors.certainlyNotApplied(new RuntimeException("boom"))).isFalse();
    }

    private static String stackTrace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    private static ApiException quoting() {
        return new ApiException("The 'To' number " + PhoneLeakCapture.NUMBER + " is not valid", 21211, null, 400,
                new IllegalStateException("To=" + PhoneLeakCapture.NUMBER));
    }

    @Test
    void scrubbedTwilioFailureKeepsTypeCodeAndStatusButNoMessage() {
        ApiConnectionException lost = new ApiConnectionException("GET ?To=" + PhoneLeakCapture.NUMBER);
        lost.addSuppressed(quoting());

        ApiConnectionException safe = TwilioErrors.scrub(lost);
        ApiException safeApi = TwilioErrors.scrub(quoting());

        assertThat(stackTrace(safe)).doesNotContain(PhoneLeakCapture.DIGITS).contains("code=21211 status=400");
        assertThat(safeApi.getCode()).isEqualTo(21211);
        assertThat(safeApi.getStatusCode()).isEqualTo(400);
        assertThat(TwilioErrors.describe(quoting())).isEqualTo("ApiException code=21211 status=400");
        assertThat(TwilioErrors.describe(new IllegalStateException("wrapper " + PhoneLeakCapture.NUMBER, quoting())))
                .doesNotContain(PhoneLeakCapture.DIGITS);
    }

    @Test
    void failureWithoutTwilioKeepsItsMessage() {
        IllegalStateException other = new IllegalStateException("redis down");

        assertThat(TwilioErrors.scrub(other)).isSameAs(other);
        assertThat(TwilioErrors.describe(other)).isEqualTo("redis down");
    }

    @Test
    void telephonyExceptionDropsTheTwilioMessageAndKeepsCodeAndStatus() {
        ApiException cause = quoting();

        TelephonyAdapter.TelephonyException e = new TelephonyAdapter.TelephonyException("call-1",
                "failed: " + TwilioErrors.describe(cause), cause);

        assertThat(stackTrace(e)).doesNotContain(PhoneLeakCapture.DIGITS);
        assertThat(e.getTwilioCode()).isEqualTo(21211);
        assertThat(e.getHttpStatus()).isEqualTo(400);
    }

    @Test
    void scrubKeepsTheNetworkExceptionTypesClassificationDependsOn() {
        ApiException timeout = new ApiException("To=" + PhoneLeakCapture.NUMBER,
                new SocketTimeoutException("To=" + PhoneLeakCapture.NUMBER));
        com.twilio.exception.ApiConnectionException refused = new ApiConnectionException("x",
                new java.net.ConnectException("To=" + PhoneLeakCapture.NUMBER));

        ApiException safeTimeout = TwilioErrors.scrub(timeout);
        ApiConnectionException safeRefused = TwilioErrors.scrub(refused);

        assertThat(safeTimeout.getCause()).isInstanceOf(SocketTimeoutException.class);
        assertThat(TwilioErrors.isNetworkError(safeTimeout)).isTrue();
        assertThat(safeRefused.getCause()).isInstanceOf(java.net.ConnectException.class);
        assertThat(TwilioErrors.certainlyNotApplied(safeRefused)).isTrue();
        assertThat(stackTrace(safeTimeout) + stackTrace(safeRefused)).doesNotContain(PhoneLeakCapture.DIGITS);
    }

    @Test
    void describeSurvivesACyclicCauseChain() {
        RuntimeException first = new RuntimeException("a");
        RuntimeException second = new RuntimeException("b", first);
        first.initCause(second);
        first.addSuppressed(quoting());

        assertThat(TwilioErrors.describe(first)).isEqualTo("RuntimeException");
    }
}
