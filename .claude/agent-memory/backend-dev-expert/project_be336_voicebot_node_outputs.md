---
name: project-be336-voicebot-node-outputs
description: BE-336 (EPIC-35) wyjscia next/escalate/fallback wezla VOICEBOT dla ElevenLabs - gdzie idempotencja, czego pilnowac w BE-337..340
metadata:
  type: project
---

IVR przejmuje rozmowe po bocie przez `IvrEngineService#resumeAfterBot`; idempotencja w `ElevenLabsEscalationService#resumeIvr` (blokada handoff + klucz `...handoff:resumed:<contactId>` z TwiML). `escalate` z wyjsciem = `<Redirect>` na `voicebot-stream-end` (bez nowej trasy), znacznik `ivr-redirect`. Sesja IVR: `voicebot_visits` (limit 1), `bot_escalated`, `bot_queue_id`; zachowania "po bocie" tylko gdy visits>0.

Ponowione DTMF na wezle VOICEBOT dostaje zapamietana odpowiedz (`ivr:bot-answer:<callSid>`, 2 min, kasowana w resumeAfterBot); kontakt czekajacy na agenta po stream-end zawsze dostaje konferencje.

**How to apply:** BE-339 musi przekluczowac znaczniki (done/requested/unconfirmed/ivr-redirect/resumed) po sesji bota i podniesc `MAX_BOT_SESSIONS_PER_CALL`. Kod wykonywany ze stream-end biegnie pod RLS bez TenantContext z filtra: `updateContactStatusIfNotTerminal` nie dziala pod rola RLS (uzyto `completeIvrContact`). `fallbackToDefaultQueue` po bocie preferuje kolejke wezla.
