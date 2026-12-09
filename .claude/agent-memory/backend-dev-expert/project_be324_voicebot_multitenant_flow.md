---
name: project-be324-voicebot-multitenant-flow
description: BE-324 (EPIC-35) - sciezka glosowa bota na konfiguracji tenanta; most PoC usuniety, stream-end poza kill switchem, env BASEURLS
metadata:
  type: project
---

BE-324: `IvrEngineServiceImpl` pyta `VoicebotAvailability#isActive` (null-check `ElevenLabsVoicebot`). `ElevenLabsPocBridge` USUNIETY; `ElevenLabsPocProperties` zostaje tylko dla starych tras na globalnych sekretach i importera BE-331 (`getTenantId` tylko tam).

**Why:** kill switch + restart nie moze zrywac rozmow w toku (OD-16), a stary `handles(tenantId)` ograniczal bota do jednego tenanta.

**How to apply:**
- Poza `@ConditionalOnVoicebotEnabled`: Client, BotSessionStore, HandoffStore, EscalationService, StreamEndService, PostCallService, StreamEndController. Za przelacznikiem tylko `ElevenLabsVoicebot` + stare trasy (ConditionalOnElevenLabsPocBridge).
- `twimlAfterStream(tenantId, callSid, ...)`: tenant z podpisanego `?tenantId=` musi == tenant sesji; konfiguracja przez `VoicebotConfigProvider#find` BEZ filtra enabled (rozmowa w toku konczy sie mimo wylaczenia).
- Env nadpisujacy adres US: `VOICEBOT_PLATFORM_BASEURLS_US` (BEZ podkreslenia w BASEURLS - relaxed binding; `BASE_URLS` nie zadziala). `ELEVENLABS_BASE_URL` usunieta.
- Demo KMN Software miedzy BE-324 a BE-331: bot nieaktywny, dopoki konfiguracja nie wprowadzona w panelu (ai_agents_enabled przez SUPER_ADMIN, potem formularz Voicebot).
- Seed config w testach na prawdziwej bazie: `tool_secret_sha256` wymaga `tool_secret_rotated_at` (CHECK chk_tvc_tool_secret_rotated_pair); klucze szyfrowane `EncryptedStringConverter(JpaTestContext.TEST_ENCRYPTION_SECRET)` + `app.encryption.secret` w DynamicPropertySource.
