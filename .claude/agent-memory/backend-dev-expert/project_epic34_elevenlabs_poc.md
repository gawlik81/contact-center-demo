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

BE-308 (2026-12-08): retry register-call w ramach `read-timeout`, `fallbackToQueue` (wspólna blokada z escalate), `<Redirect>` po `<Connect>` na `voicebot-stream-end`; rozłączenie tylko przy `end_call` w GET conversation. Do potwierdzenia na żywo: timing `end_call` w API i uprawnienie klucza. Cykl IVR<->escalation rozwiązany przez `ObjectProvider`. Outcome `FALLBACK`/`ESCALATED` - BE-307 nie nadpisuje.
Po code review BE-308: znacznik `requested` w HandoffStore wygrywa z `end_call`; błąd Redis/DB = jedno ponowienie (`retried=true`); na żywo: w `processing` transkrypt pusty, `end_call` dopiero przy `done` (3,3-4,3 s), dlatego główny sygnał to `termination_reason`.

BE-307 (2026-12-08): post-call zaimplementowany, ticket "W toku" do potwierdzenia podpisu prawdziwą dostawą i code review. Podpis wg SDK (strona docs go nie opisuje): `t=..,v0=..`, HMAC-SHA256 z `t.body`, 30 min. Niewiadoma: czy ponowienia są podpisywane nowym `t`. Luka RODO przed produkcją: `contact_event.metadata` (kontekst bota) poza `anonymize_customer` i `export_customer_data`. Bot transkrypt ma `created_at` = start kontaktu, żeby nie przesłaniał transkryptu nagrania.
Po code review BE-307: post-call pomija kontakt z pustym `channel_metadata` (zanonimizowany); `mergeVoicebotMetadataOrThrow` dla ścieżek, które można ponowić.
