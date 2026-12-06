---
name: project-boot4-pr2-review
description: Boot 4.0.10 upgrade (PR 2) review 2026-12-06, 4/5, no blockers; open majors and verified facts to avoid re-checking
metadata:
  type: project
---

Review of Boot 3.5.16 -> 4.0.10 (Jackson 3, Security 7, Hibernate 7.2, JDK 21), written to CR-BACKEND.md section "Boot 4.0 upgrade (PR 2) — 2026-12-06". Verdict 4/5, no blockers.

Verified facts (do not re-derive):
- Wire format: JsonMappers.legacy() output == Jackson 2 byte-for-byte (tested on many types, Redis @class typing both directions). HMAC canonicalForSigning() is mapper-independent. Golden WS files changed only numeric-instant -> ISO and nulls dropped; old goldens were wrong (test ctx lacked WebSocketMessagingAutoConfiguration; Boot 3.5.16 used Boot ObjectMapper). FE parseServerInstant accepts both.
- max-retries semantics: dev 3->2, prod 5->4 preserve total attempts; max-attempts is deprecation level=error.
- Tomcat 11 ABNORMAL_SESSION_CLOSE_SEND_TIMEOUT read via `instanceof Long`, default 50 ms.
- hideUserNotFoundExceptions with explicit ProviderManager gives identical 401 (run in isolation).

Open items (re-check before trusting): (1) GoldenWebMvcConfig does not import JacksonConfig — production Jackson customizer untested, and without it Boot mapper cannot read CallEvent; (2) 5000 ms Tomcat close timeout can starve default clientOutboundChannel pool, no unit test of the property; (3) 3 bare `new tools.jackson...ObjectMapper()` (EmailRoutingService, SocialMessageServiceImpl, IvrTreeRepository); (4) networknt 1.5.6->3.0.9 message changes; (5) stale comments (server-instant.ts etc.).

Working tree hygiene: untracked *.dump DB dumps, .mcp.json, modified .env.local-demo with real secrets — never stage. See [[project-tracked-env-file-secrets]].
