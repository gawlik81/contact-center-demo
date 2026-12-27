package com.contactcenter.domain.telephony;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

/** BE-355 (M3): the resolver is a required dependency of the adapter, a missing one never means "dial the browser". */
@DisplayName("TwilioTelephonyAdapter - wymagany resolver adresu agenta (BE-355)")
class TwilioAdapterNoDialTargetTest {

    @Test
    @DisplayName("bez resolvera: IllegalStateException, nie cichy adres WEB")
    void missingResolverFailsLoudly() {
        TwilioTelephonyAdapter adapter = mock(TwilioTelephonyAdapter.class, CALLS_REAL_METHODS);

        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(adapter, "resolveAgentAddress",
                UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AgentVoiceAddressResolver");
    }
}
