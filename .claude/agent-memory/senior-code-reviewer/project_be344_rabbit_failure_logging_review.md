---
name: be344-rabbit-failure-logging-review
description: BE-344 review 4/5 (2026-12-12) - RabbitMQ no-body logging; open dev DEBUG payload leak and DLQ without identifiers
metadata:
  type: project
---
BE-344 reviewed uncommitted, 4/5. Open at review time: `org.springframework.amqp: DEBUG` (dev yml) logs converted payloads via `MessagingMessageListenerAdapter` "Processing [...]" (proven by probe); DeadLetterConsumer logs no identifiers while draining the DLQ.

**Why:** `Message.setMaxBodyLength(0)` and custom error handler/recoverer do not cover the converted spring-messaging payload.

**How to apply:** when reviewing "no PII in logs" for listeners, check DEBUG levels and `toString` of the payload type, not only the AMQP `Message`.
