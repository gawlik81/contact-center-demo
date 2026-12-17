package com.contactcenter.domain.telephony;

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
}
