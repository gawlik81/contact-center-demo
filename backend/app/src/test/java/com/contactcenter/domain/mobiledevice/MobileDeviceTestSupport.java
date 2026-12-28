package com.contactcenter.domain.mobiledevice;

import com.contactcenter.domain.websocket.WebSocketEventBroadcaster;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.Clock;
import java.time.Duration;

import static org.mockito.Mockito.mock;

/**
 * Test bridge into the package-private device registry (repository, event publisher) for tests of other packages
 * (BE-358: the presence sweeper over the real SQL). Public surface: the classes to add to a JPA test context and a
 * function that registers a real {@link MobileDeviceServiceImpl} on it.
 */
public final class MobileDeviceTestSupport {

    private MobileDeviceTestSupport() {
    }

    public static Class<?> entity() {
        return AgentMobileDevice.class;
    }

    public static Class<?> repository() {
        return AgentMobileDeviceRepository.class;
    }

    /** Registers a real {@link MobileDeviceServiceImpl} (60 s last-seen throttle) on the clock given. */
    public static void registerService(AnnotationConfigApplicationContext c, Clock clock) {
        c.registerBean(WebSocketEventBroadcaster.class, () -> mock(WebSocketEventBroadcaster.class));
        c.registerBean(VoiceEndpointEventPublisher.class,
                () -> new VoiceEndpointEventPublisher(c.getBean(WebSocketEventBroadcaster.class)));
        c.registerBean("mobileDeviceService", MobileDeviceServiceImpl.class,
                () -> new MobileDeviceServiceImpl(c.getBean(AgentMobileDeviceRepository.class),
                        c.getBean(VoiceEndpointEventPublisher.class), Duration.ofSeconds(60), Duration.ofDays(90),
                        Duration.ofDays(30), Duration.ofDays(7), clock));
    }
}
