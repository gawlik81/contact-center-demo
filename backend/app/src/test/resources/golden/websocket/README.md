# WebSocket event goldens

What the broker's messaging converter writes to STOMP clients (`/topic/user/{id}/events`, tenant topics): the
`WebSocketEvent` envelope `{eventType, tenantId, payload, timestamp}` for CONTACT_ASSIGNED, CALL_INCOMING,
AGENT_STATUS_CHANGED (with/without `reason` and `statusSince`), the dialer AFTER_CONTACT status change,
CONTACT_MESSAGE_RECEIVED and PONG. `timestamp` is fixed in the tests (production uses `Instant.now()`).

Pinned on purpose: ISO-8601 instants with the exact fractional digits, null vs absent optional fields, nested lists,
`@class` type ids (if any) inside payload objects, plugin data maps.

A change here is a contract change: the frontend (`AgentDesktop`, supervisor dashboard) parses these payloads and must
approve it.

## Known facts of the CURRENT wire format (pinned as-is, not endorsed)

- Instants (`timestamp`, `statusSince`, `receivedAt`, `lastContacts[].startedAt`) are written as NUMERIC epoch seconds with
  9 fractional digits (`1793787330.123456000`), NOT as ISO-8601 strings like on the REST API. The STOMP converter is not
  the Spring Boot ObjectMapper. `agent-status.service.ts#parseServerInstant` expects an ISO string for `statusSince`
  (declared `string | null` in the TS model), so over WS it currently falls back to the client clock.
  Jackson 3 writes ISO strings by default: expect these files to change after the upgrade (a contract change for the FE).
- Absent optional fields are explicit `null`s (`customerId`, `statusSince`, `pluginDisplayData`, `payload` of PONG),
  except `reason`, which is omitted (`@JsonInclude(NON_NULL)` on that one field). REST omits all nulls.
- `lastContacts[]` items carry `"@class": "com.contactcenter.domain.customer.CustomerCliResult$ContactSummary"`
  (`@JsonTypeInfo(use = CLASS)` on a DTO that is also cached in Redis): an internal class name leaks to the client.
- Files are compared with JSONAssert STRICT (field order is not significant); one test additionally pins the exact text
  of the numeric Instant format (`agent-status-changed-reason.json`). The same bytes are signed and forwarded verbatim by
  the Redis fan-out (`payload` of `redis/fanout-envelope.json`), see `redis/README.md`.
