---
name: epic34-elevenlabs-poc
description: EPIC-34 ElevenLabs voicebot PoC - stan po BE-304/305 i szwy dla BE-306/307/308
metadata:
  type: project
---

BE-304/305 zaimplementowane 2026-12-08 na `feature/elevenlabs-poc` (pakiet `domain/voicebot/elevenlabs`), bez prawdziwego połączenia i bez code review.

**Why:** flaga off = brak beanów (`@ConditionalOnElevenLabsPoc` — wiąże Boolean; `@ConditionalOnProperty` gubił `1/yes/on`), więc ścieżka Whisper jest nietknięta; BE-308 celowo nie zrobione.

**How to apply:**
- BE-306/307: kontrolery też z `@ConditionalOnElevenLabsPoc` (test 404 przy wyłączonej fladze jest w `FullApplicationContextStartupTest`); tam dodać walidację `tool-secret`/`webhook-secret`; tenant i kontakt tylko z `ElevenLabsBotSessionStore.find(token)`.
- BE-308: szew w `IvrEngineServiceImpl#buildVoicebotTwiml` (dziś fallback na `<Record>`).
- register-call zwraca surowy TwiML (SDK czyta `.text`), pola: `agent_id`, `from_number`, `to_number`, `direction`.
