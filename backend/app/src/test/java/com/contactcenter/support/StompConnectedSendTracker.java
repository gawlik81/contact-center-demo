package com.contactcenter.support;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.awaitility.Awaitility.await;

/**
 * Test-only server-side signal "the CONNECTED frame has been FULLY written to the socket" (BE-254).
 *
 * <p>Why it exists: a STOMP client receives CONNECTED while the server thread that sent it still holds the send lock
 * of Spring's {@code ConcurrentWebSocketSessionDecorator} (the lock is released a moment AFTER the bytes left). When
 * the client then immediately causes a server-side ERROR (rejected SUBSCRIBE, closing the session) the ERROR is only
 * buffered behind the in-flight send, and {@code StompSubProtocolHandler} closes the session right after the ERROR, which
 * discards the buffer: the client sees a closed transport and NO ERROR frame. Production behaviour is fine (the session is
 * closed, only the diagnostic frame is lost), but a test that asserts on the ERROR frame must not provoke that
 * window. Waiting for this tracker (executor interceptor of {@code clientOutboundChannel}: it runs after the
 * handler, i.e. after {@code sendMessage} released the lock) closes it deterministically.
 *
 * <p>Register it as a bean of the test application (it is a {@link WebSocketMessageBrokerConfigurer}). The counter is
 * per Spring context; take {@link #connectedSent()} BEFORE opening a connection and call
 * {@link #awaitConnectedSentAfter(int)} once the client has its CONNECTED (connections of one test are opened
 * sequentially).
 *
 * <p><b>WARNING: the counter is global per context, NOT per connection.</b> {@code count > baseline} identifies "my"
 * CONNECTED only when connections are opened and awaited ONE AT A TIME (baseline read, connect, await, next connect).
 * Do not use it with parallel/concurrent connects or reconnecting clients: another connection's CONNECTED could
 * release the wait too early. A CONNECT rejected by the interceptors never produces a CONNECT_ACK, so a failed connect
 * adds nothing to the counter (callers skip the await then); only a connect that timed out on the client while the
 * server still completed it could leave a late increment, which is why callers must not time out and move on.
 */
public class StompConnectedSendTracker implements WebSocketMessageBrokerConfigurer {

    private final AtomicInteger connectedSent = new AtomicInteger();

    public int connectedSent() {
        return connectedSent.get();
    }

    /** Waits until the server finished sending the CONNECTED frame of a connection opened after {@code baseline}. */
    public void awaitConnectedSentAfter(int baseline) {
        // 10 s: a healthy server finishes sending CONNECTED within milliseconds; a broken tracker must fail fast
        await().alias("server finished sending CONNECTED (tracker baseline " + baseline + ")")
                .atMost(Duration.ofSeconds(10)).until(() -> connectedSent.get() > baseline);
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ExecutorChannelInterceptor() {
            @Override
            public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                            Exception ex) {
                if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.CONNECT_ACK) {
                    connectedSent.incrementAndGet();
                }
            }
        });
    }
}
