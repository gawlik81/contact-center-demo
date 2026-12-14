---
name: rabbit-listener-no-bodies-in-logs
description: RabbitMQ listener failures must not log bodies or exception messages; Map<String,String> listener params break on nested JSON (BE-344)
metadata:
  type: feedback
---

Spring AMQP defaults log message bodies (recoverer, fatal exception strategy) and exception chains can quote the payload. `RabbitListenerFailureConfig` logs metadata, class names and stack frames only; do not pass listener payloads or conversion exceptions to a logger.

**Why:** IVR variables (customer data) leaked into logs when the relay's `Map<String, String>` could not read `ContactQueuedMessage.ivrVariables`.
**How to apply:** new `@RabbitListener` on a topic pattern: use a type that accepts every message the pattern matches, and test with `jacksonMessageConverter()`. Without listener retry, a throwing listener is requeued forever (broker tests need `default-requeue-rejected=false`).
