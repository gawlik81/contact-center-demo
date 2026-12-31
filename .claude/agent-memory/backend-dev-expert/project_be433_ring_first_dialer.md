---
name: be433-ring-first-dialer
description: BE-433 dialer/callback ring-first for MOBILE agents - owner decisions, takeover design, test pitfalls
metadata:
  type: project
---

Owner decisions (2026-12-31, override ADR-20 for dialer and scheduled callbacks): the phone rings automatically; no answer / reject = agent BREAK and another free agent takes over the same customer call (each once, no cap); nobody left = attempt not counted, callback back to the list with a retry limit; hold music up to the ring time per agent.

**Why:** a server-originated call cannot wait for a click the agent is not there to make.

**How to apply:** `AgentLeg.takeover` marks dialer/callback legs; `DialerAgentLegs` does the takeover to MOBILE and WEB agents (owner confirmed WEB belongs to BE-433). `AgentLeg.web` marks a server-dialled browser leg: card = CALL_OUTBOUND, /answer only claims, /reject declines the leg, CALL_OFFER_WITHDRAWN removes the card (frontend follows). MOBILE dialer calls suppress the web card via `WebOffer`. Rolling upgrade needs DIALER_ENABLED=false.

Test pitfalls: MockTelephonyAdapter call ids restart at mock-1 per instance, so flush `dialer:*` Redis keys between tests; `inv.getArgument(n)` passed to `jdbc.update(sql, ...)` varargs is inferred as `Object[]` - type it explicitly.

Re-review (2026-12-31): webhooki Twilio czyszcza TenantContext, wiec kazde wejscie DialerAgentLegs ustawia tenanta nogi (asTenant); testy tych sciezek bez kontekstu w setUp. Zapisy CallSession z webhookow ida przez updateSession (WATCH) - w testach z mockiem RedisTemplate uzyc support/RedisSessionCasStub. /reject oferty web: BREAK synchronicznie, przekazanie na applicationTaskExecutor. CallEventEnricher tez wysyla CALL_OUTBOUND do agenta (musi respektowac webOffer=false).
