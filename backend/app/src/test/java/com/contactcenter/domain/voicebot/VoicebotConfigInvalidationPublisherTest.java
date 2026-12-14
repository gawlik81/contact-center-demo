package com.contactcenter.domain.voicebot;

import com.contactcenter.infrastructure.cache.CacheInvalidationBus;
import com.contactcenter.infrastructure.cache.CacheInvalidationChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

@DisplayName("BE-319: VoicebotConfigInvalidationPublisher - po commicie, lokalnie i między instancjami")
class VoicebotConfigInvalidationPublisherTest {

    @Test
    @DisplayName("zdarzenie: lokalna invalidacja + publikacja na VOICEBOT_CONFIG z samym tenantId")
    void publishesLocalAndCrossInstance() {
        VoicebotConfigProvider provider = mock(VoicebotConfigProvider.class);
        CacheInvalidationBus bus = mock(CacheInvalidationBus.class);
        UUID tenant = UUID.randomUUID();

        new VoicebotConfigInvalidationPublisher(provider, bus).onVoicebotConfigChanged(new VoicebotConfigChangedEvent(tenant));

        InOrder order = inOrder(provider, bus);
        order.verify(provider).invalidate(tenant);
        order.verify(bus).publish(CacheInvalidationChannel.VOICEBOT_CONFIG, tenant);
    }

    @Test
    @DisplayName("błąd Redis (bus.publish nigdy nie rzuca) nie unieważnia lokalnej invalidacji - ta idzie pierwsza")
    void localInvalidationDoesNotDependOnRedis() {
        VoicebotConfigProvider provider = mock(VoicebotConfigProvider.class);
        CacheInvalidationBus bus = mock(CacheInvalidationBus.class);
        org.mockito.Mockito.when(bus.publish(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(false);
        UUID tenant = UUID.randomUUID();

        new VoicebotConfigInvalidationPublisher(provider, bus).onVoicebotConfigChanged(new VoicebotConfigChangedEvent(tenant));

        org.mockito.Mockito.verify(provider).invalidate(tenant);
    }

    @Test
    @DisplayName("listener działa dopiero AFTER_COMMIT (z fallbackExecution dla zapisów bez transakcji)")
    void listensAfterCommit() throws Exception {
        TransactionalEventListener listener = VoicebotConfigInvalidationPublisher.class
                .getDeclaredMethod("onVoicebotConfigChanged", VoicebotConfigChangedEvent.class)
                .getAnnotation(TransactionalEventListener.class);

        assertThat(listener.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
        assertThat(listener.fallbackExecution()).isTrue();
    }
}
