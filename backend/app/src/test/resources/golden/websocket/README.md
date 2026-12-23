# WebSocket event goldens

What the broker's messaging converter writes to STOMP clients (`/topic/user/{id}/events`, tenant topics): the
`WebSocketEvent` envelope `{eventType, tenantId, payload, timestamp}` for CONTACT_ASSIGNED, CALL_INCOMING,
AGENT_STATUS_CHANGED (with/without `reason` and `statusSince`), the dialer AFTER_CONTACT status change,
CONTACT_MESSAGE_RECEIVED, VOICE_ENDPOINT_CHANGED (BE-353: `endpoint` WEB|MOBILE, `changedAt`, `reason` USER_SELECTED|DEVICE_UNAVAILABLE) and PONG. `timestamp` is fixed in the tests (production uses `Instant.now()`).

Pinned on purpose: ISO-8601 instants with the exact fractional digits, null vs absent optional fields, nested lists,
`@class` type ids (if any) inside payload objects, plugin data maps.

A change here is a contract change: the frontend (`AgentDesktop`, supervisor dashboard) parses these payloads and must
approve it.

## Known facts of the CURRENT wire format (pinned as-is, not endorsed)

- **Correction (Boot 4 upgrade):** the first recording of these files was made WITHOUT Spring Boot's
  `WebSocketMessagingAutoConfiguration` (bare Spring default converter: numeric epoch seconds, explicit nulls) and did not
  match production. Verified on Spring Boot 3.5.16 with the full application context: the broker's converter is
  `MappingJackson2MessageConverter` over the auto-configured Boot ObjectMapper. The files were therefore re-recorded
  on the Boot 3.5.16 code with a faithful context; Boot 4 (`JacksonWebSocketMessageConverterConfiguration`, Jackson 3 JsonMapper with
  `spring.jackson.use-jackson2-defaults=true`) produces the same bytes. Production wire format did NOT change.
- Instants (`timestamp`, `statusSince`, `receivedAt`, `lastContacts[].startedAt`) are ISO-8601 strings, exactly like on
  the REST API. Nulls are omitted (`spring.jackson.default-property-inclusion: non_null`).
- `lastContacts[]` items no longer carry `@class` (BE-280): the WS payload uses its own `WebSocketEvent.LastContactPayload`
  instead of `CustomerCliResult.ContactSummary` (which keeps `@JsonTypeInfo(CLASS)` for Redis / AMQP). The frontend never read it.
- STOMP already writes ISO-8601 instants (since the Boot 4 migration); BE-280 changed only AMQP and `lastContacts[]`.
- Files are compared with JSONAssert STRICT (field order is not significant); one test additionally pins the exact text
  of the Instant format (`agent-status-changed-reason.json`). The same bytes are signed and forwarded verbatim by
  the Redis fan-out (`payload` of `redis/fanout-envelope.json`), see `redis/README.md`.
