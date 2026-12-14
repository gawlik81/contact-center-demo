---
name: project-be327-be328-voicebot-slots
description: BE-327/BE-328 (EPIC-35) sloty rozmow z botem w Redis (Lua ZSET) i egzekwowanie limitu w connect(); gdzie zwalniany slot, pulapki testow
metadata:
  type: project
---

`VoicebotSlotService(Impl)` w `domain.voicebot`: ZSET `voicebot:{slots}:tenant:<id>` + `voicebot:{slots}:all`, skrypt Lua (ZSCORE najpierw = idempotencja i rozmowa w toku przechodzi po obnizeniu limitu). `acquire(tenant, callSid, Integer limit)`: null = bez limitu, 0 = PAUSED.

`ElevenLabsVoicebot#connect` zwraca `ConnectResult(twiml, fallbackReason)`; slot PRZED register-call, zwalniany w obu catch. Zwolnienie tez: stream-end (na poczatku, tenant z URL), eskalacja TRANSFERRED/`confirmed()`, fallback QUEUED, post-call, status Twilio terminalny (`TwilioWebhookController`, field-inject required=false).

**Why:** slot przed register-call jest jedyna ochrona przed kolejka/burstem ElevenLabs (BE-318). **How to apply:** nowa sciezka konczaca rozmowe z botem = dodaj `slots.release(tenant, callSid)` (idempotentne); nowy konstruktor `ElevenLabsVoicebot/StreamEndService/PostCallService/EscalationService` wymaga `VoicebotSlotService` (testy: `PocBridgeFixtures.slots()`).

Pulapki: klucz globalny wspolny dla calej JVM testow -> `redis.delete(GLOBAL_KEY)` w @BeforeEach; `ElevenLabsPocConfigurationTest` (ApplicationContextRunner) wymaga mocka `VoicebotSlotService` i `MeterRegistry`; `mvn test-compile` bez `clean` nie wykrywa niezgodnych konstruktorow w testach (stale classes) - uzyj `clean`.
