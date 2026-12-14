---
name: golden-json-tests
description: BE-277 golden JSON contract tests (WS events, Redis envelopes, REST DTOs) - where they live, which ObjectMapper each path uses, pitfalls
metadata:
  type: project
---

Golden JSON tests pin serialization before the Boot 4 / Jackson 3 upgrade. Files: `backend/app/src/test/resources/golden/{websocket,redis,rest}/` (+ READMEs), helper `com.contactcenter.golden.GoldenJson` (JSONAssert STRICT).

- There is NO custom ObjectMapper bean: REST uses Boot's auto-configured mapper (application.yml `spring.jackson.*`). Reproduce it with a minimal `@SpringBootConfiguration @EnableAutoConfiguration` + `@WebMvcTest` (see `GoldenWebMvcConfig`).
- STOMP events are NOT written by the Boot mapper: `SimpMessagingTemplate`'s default converter (Spring's own builder) - build a mini `@EnableWebSocketMessageBroker` context + real `WebSocketLocalDispatcher`.
- Redis envelopes own a private static `new ObjectMapper()`; call `toJson()/fromJson()` directly. Signer's clock ctor is package-private -> test lives in `com.contactcenter.infrastructure.websocket`.
- `RabbitToWebSocketRelay` is package-private -> WS golden test lives in `com.contactcenter.domain.websocket`.
- MockMvc `getContentAsString()` decodes problem+json as ISO-8859-1; use `getContentAsString(UTF_8)`.

**Why:** upgrade regression detection (Jackson 3 changed defaults/packages). **How to apply:** when adding a new contract test, reuse GoldenJson and cross-check HMAC known-answer values independently (python `hmac`).
