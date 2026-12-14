package com.contactcenter.domain.telephony;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("TwilioTelephonyAdapter.findSessionTenantId")
class CallSessionOwnerLookupTest {

    private static final String CALL_SID = "CA0123456789abcdef0123456789abcdef";

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, Object> values = mock(ValueOperations.class);

    private TwilioTelephonyAdapter adapterStoring(Object stored) {
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get("call-session:" + CALL_SID)).thenReturn(stored);
        TwilioTelephonyAdapter adapter = mock(TwilioTelephonyAdapter.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(adapter, "redisTemplate", redis);
        return adapter;
    }

    @Test
    void returnsOwnerOrEmptyWhenThereIsNoSession() {
        UUID tenantId = UUID.randomUUID();

        assertThat(adapterStoring(CallSession.builder().callId(CALL_SID).tenantId(tenantId).build())
                .findSessionTenantId(CALL_SID)).contains(tenantId);
        assertThat(adapterStoring(null).findSessionTenantId(CALL_SID)).isEmpty();
    }

    @Test
    @DisplayName("sesja bez tenanta lub innego typu nie udaje braku sesji")
    void unreadableOwnerThrows() {
        assertThatThrownBy(() -> adapterStoring(CallSession.builder().callId(CALL_SID).build())
                .findSessionTenantId(CALL_SID)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> adapterStoring(Map.of("callId", CALL_SID))
                .findSessionTenantId(CALL_SID)).isInstanceOf(IllegalStateException.class);
    }
}
