---
name: project_boot4_migration_pr2
description: Boot 3.5.16 -> 4.0.10 on JDK 21 (branch chore/boot-4-upgrade) - Jackson 3 legacy mappers, WS golden files, Tomcat 11 close timeout
metadata:
  type: project
---

Boot 4.0.10 / Spring 7 / Security 7 / Hibernate 7 / Jackson 3 migration (PR 2), JDK 21 kept.

- Wire format preserved via `infrastructure/json/JsonMappers` (`legacyBuilder()` = `configureForJackson2()` + creator visibility ANY + DETECT_PARAMETER_NAMES) and `JacksonConfig` customizer for the Boot mapper. Without it Lombok package-private ctors give "no Creators" (J3 default PUBLIC_ONLY).
- Redis (`@class` default typing, cc:ws HMAC envelopes), AMQP `__TypeId__` use legacy mappers; golden JSON expected files unchanged. jsonb stays Jackson 2 (Hibernate) -> explicit jackson-databind 2 dependency.
- The old `golden/websocket/*.json` were NOT production-faithful (test context lacked Boot mapper); re-recorded on Boot 3.5.16 copy; MiniBroker imports WebSocketMessagingAutoConfiguration.
- Tomcat 11 sends non-1000 close frames with 50 ms timeout (`org.apache.tomcat.websocket.ABNORMAL_SESSION_CLOSE_SEND_TIMEOUT` user property, Long). Race with in-flight ERROR frame -> client saw 1006 instead of 1002+reason. Fix: `WsCloseReasonDecoratorFactory` sets the property to 5 s per session via NativeWebSocketSession.
- Always `rm -rf backend/app/target` before mvn (VS Code Java LS pollutes it).
- Rabbit `max-retries` semantics changed (retries after first delivery) -> dev 2 / prod 4.
- `clean-on-validation-error` removed from application-dev.yml (not in Boot 4 Flyway).

**Why:** future work on this branch must not undo the legacy-mapper compat. **How to apply:** new ObjectMapper usage on wire data -> `JsonMappers.legacyBuilder()`.
