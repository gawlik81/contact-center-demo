# Golden JSON files (BE-277)

Snapshots of the JSON contracts that the Angular frontend and the other backend instances (Redis fan-out, rolling
deploy) depend on. They were recorded BEFORE the Spring Boot 4 / Jackson 3 / Hibernate 7 / Java 25 upgrade and pin the
CURRENT behaviour (Spring Boot 3.3.5, Jackson 2.17).

**A failing golden test after a dependency upgrade is a CONTRACT CHANGE.** Do not just regenerate the file to make the
build green: the change must be approved by the frontend (WebSocket/REST) and, for `redis/`, checked for compatibility
with instances running the previous version (rolling deploy, HMAC signatures). Only then update the file, and record the
decision in the ticket.

Comparison is semantic and STRICT (`org.skyscreamer.jsonassert`, `JSONCompareMode.STRICT`: no extra/missing fields,
array order matters, a number is not a string). Byte for byte comparison is used only for `redis/` (envelopes and cache
values) and for ONE WebSocket test that pins the exact Instant text format.
Helper: `src/test/java/com/contactcenter/golden/GoldenJson.java`. All values are fake fixtures (no real tokens/secrets).

| Directory    | Pins                                                                 | Test class                                  |
|--------------|----------------------------------------------------------------------|---------------------------------------------|
| `websocket/` | STOMP events sent to the frontend (see `websocket/README.md`)        | `WebSocketEventGoldenJsonTest`              |
| `redis/`     | `cc:ws:*` / plugin-sync envelopes + HMAC, cache values with `@class` | `RedisEnvelopeGoldenJsonTest`, `RedisCacheGoldenJsonTest` |
| `amqp/`      | RabbitMQ messages (`Jackson2JsonMessageConverter`): props + body     | `AmqpMessageGoldenJsonTest`                 |
| `rest/`      | REST responses and the RFC 7807 error body (see `rest/README.md`)    | `RestDtoGoldenJsonTest`                     |

Request-side tolerance (unknown fields, coercions) has no golden file: `RequestDeserializationToleranceTest`.

## Order of steps after the upgrade (Spring Boot 4 / Jackson 3)

1. Rewrite the Jackson 2 -> 3 imports/packages in the tests 1:1 (`com.fasterxml.jackson...` -> `tools.jackson...`,
   exception types, `JsonProcessingException` etc.) WITHOUT touching any assertion or golden file.
2. Run the golden tests and READ the diffs (the assertion messages show expected vs actual). Do not regenerate yet.
3. Decide per file whether the change is acceptable, as a contract decision: `websocket/` and `rest/` need the
   frontend's approval; `amqp/` and `redis/` need an instance-compatibility decision.
4. For `redis/` envelopes and cache values (and `amqp/`) plan a dual-read strategy for the rolling deploy: the new
   version must read what the old one wrote (the "frozen" tests) and, while both versions run, keep WRITING the old
   format, or version the channel/cache keys, or flush the cache at cutover. Only then change the format.
5. Only after the decision: regenerate the approved files (below) and review `git diff` line by line.

## Regenerating files

`mvn test -pl app -Dtest=<class> -Dgolden.update=true` (from `backend/`, opt-in, OFF by default) overwrites the golden
files used by that class with the actual output and ALWAYS fails with "golden updated - review git diff". Refused when
the `CI` environment variable is set. `problem-validation-failed.json` (dynamic `timestamp`) is edited by hand.
