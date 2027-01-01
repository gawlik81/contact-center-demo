package com.contactcenter.domain.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.contactcenter.support.PhoneLeakCapture;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class SocialMessagePublisherLogTest {

    @Test
    void publishFailureDoesNotLogTheSenderNumber() {
        RabbitTemplate rabbit = mock(RabbitTemplate.class);
        doThrow(new AmqpException("broker down")).when(rabbit).convertAndSend(anyString(), any(Object.class));

        try (PhoneLeakCapture logs = new PhoneLeakCapture()) {
            new SocialMessagePublisherImpl(rabbit).publish(new IncomingSocialMessage(SocialPlatform.WHATSAPP, "page",
                    PhoneLeakCapture.NUMBER, "mid", "x", null, Instant.now()));

            assertThat(logs.text()).contains("Błąd publikacji").doesNotContain(PhoneLeakCapture.DIGITS);
        }
    }
}
