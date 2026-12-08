---
name: epic34-elevenlabs-poc
description: EPIC-34 ElevenLabs voicebot PoC - stan po BE-304/305/306 i szwy dla BE-307/308
metadata:
  type: project
---

BE-304/305/306 zaimplementowane 2026-12-08 na `feature/elevenlabs-poc` (`domain/voicebot/elevenlabs`, `api/voicebot`), bez prawdziwego połączenia przez aplikację; BE-306 po poprawkach z code review (H1, M1, M2, L1, S1); NPE z review = BE-311.

**Why:** flaga off = brak beanów (`@ConditionalOnElevenLabsPoc` wiąże Boolean), więc ścieżka Whisper jest nietknięta.

**How to apply:**
- BE-308: używać `ElevenLabsHandoffStore` (lock po contactId), `IvrEngineService#buildQueueWaitTwiml`, `TelephonyAdapter#redirectCall`; szew wejściowy w `IvrEngineServiceImpl#buildVoicebotTwiml`.
- BE-307: `mergeVoicebotMetadata`; zamknąć też etap IVR (B4); nie nadpisywać `outcome=ESCALATED`.
- Twilio SDK 10.9.1: błędy I/O to też `ApiException` (statusCode null, cause=IOException), więc "ApiException = Twilio odrzuciło" nie jest prawdą (dotyczy też kontraktu initiateCall z BE-238, niezweryfikowane tam).
- ElevenLabs: przy domyślnej obsłudze błędów odpowiedź błędu webhooka jest ukryta przed agentem, dlatego porażki biznesowe to HTTP 200.
- Nieznany wynik przekierowania żywego połączenia: nie kolejkować bez potwierdzenia (`hasActiveConference`); SDK ponawia 5xx (także POST), jeden strzał daje `SingleAttemptHttpClient`.
