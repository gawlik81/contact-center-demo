package com.contactcenter.domain.messaging;

import com.contactcenter.infrastructure.config.RabbitMQConfig;
import com.contactcenter.infrastructure.json.JsonMappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Konsument Dead Letter Queue (DLQ) – loguje wiadomości odrzucone przez inne kolejki.
 *
 * <p>Wiadomości trafiają do DLQ ({@code cc.queue.dead-letter}) gdy:
 * <ul>
 *   <li>konsument odrzuca je po wyczerpaniu retry (nack bez requeue)</li>
 *   <li>TTL wiadomości w kolejce wygaśnie (x-message-ttl)</li>
 *   <li>kolejka jest pełna (x-max-length)</li>
 * </ul>
 *
 * <p>Konsument loguje na poziomie ERROR wyłącznie metadane (kolejka, exchange, routing key, powód, typ,
 * rozmiar) oraz identyfikatory z listy dozwolonych pól, o ile mają postać UUID. Treść nie trafia do logów, bo
 * może zawierać dane klientów (BE-344). Konsument opróżnia DLQ, więc po zalogowaniu wiadomości nie da się już
 * obejrzeć ani odtworzyć z brokera - do diagnozy służą tylko zalogowane identyfikatory.
 * W docelowej implementacji produkcyjnej można dodać zapis do tabeli {@code dead_letter_log}
 * lub wysłanie alertu do systemu monitoringu.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class DeadLetterConsumer {

    /** Top-level body fields that may be logged, and only when the value has the UUID form. */
    private static final List<String> ID_FIELDS = List.of(
            "tenantId", "contactId", "queueId", "agentId", "userId", "entityId", "messageId", "installationId");

    private static final Pattern UUID_FORM = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static final ObjectMapper JSON = JsonMappers.legacy();

    @RabbitListener(queues = RabbitMQConfig.QUEUE_DLQ)
    public void handleDeadLetter(Message message) {
        MessageProperties properties = message.getMessageProperties();
        // Nagłówek x-death: historia odrzuceń; pierwszy wpis to ostatnie odrzucenie
        Map<?, ?> death = lastDeath(properties);

        log.error("[DeadLetter] Wiadomość trafiła do DLQ. Oryginalna kolejka: {}, exchange: {}, routingKey: {}, "
                        + "powód: {}, licznik: {}, typ: {}, rozmiar: {} B, identyfikatory: {}",
                death.get("queue"), death.get("exchange"), death.get("routing-keys"),
                death.get("reason"), death.get("count"), properties.getHeaders().get("__TypeId__"),
                message.getBody() == null ? 0 : message.getBody().length, identifiers(message));
    }

    private Map<String, String> identifiers(Message message) {
        Map<String, String> ids = new LinkedHashMap<>();
        putIfUuid(ids, "amqpMessageId", message.getMessageProperties().getMessageId());
        try {
            JsonNode body = JSON.readTree(message.getBody());
            for (String field : ID_FIELDS) {
                JsonNode value = body.get(field);
                if (value != null && value.isString()) {
                    putIfUuid(ids, field, value.asString());
                }
            }
        } catch (Exception e) {
            // not JSON: no identifiers; the exception message may quote the body, so it is not logged
            log.debug("[DeadLetter] Treść nie jest czytelnym JSON: {}", e.getClass().getName());
        }
        return ids;
    }

    private static void putIfUuid(Map<String, String> ids, String name, String value) {
        if (value != null && UUID_FORM.matcher(value).matches()) {
            ids.put(name, value);
        }
    }

    private Map<?, ?> lastDeath(MessageProperties properties) {
        Object xDeath = properties.getHeaders().get("x-death");
        if (xDeath instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> first) {
            return first;
        }
        return Map.of();
    }
}
