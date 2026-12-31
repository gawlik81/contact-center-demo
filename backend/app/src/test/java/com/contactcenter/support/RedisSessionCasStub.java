package com.contactcenter.support;

import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SessionCallback;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

/** Makes a mocked {@code RedisTemplate} run a {@code WATCH / MULTI} callback against itself, never conflicting. */
public final class RedisSessionCasStub {

    private RedisSessionCasStub() {
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void stub(RedisTemplate<String, Object> redis) {
        lenient().when(redis.execute(any(SessionCallback.class)))
                .thenAnswer(inv -> ((SessionCallback<Object>) inv.getArgument(0)).execute(redis));
        lenient().when(redis.exec()).thenReturn((List) List.of(true));
    }
}
