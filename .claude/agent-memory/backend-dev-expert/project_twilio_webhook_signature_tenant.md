---
name: twilio-webhook-signature-tenant
description: Reguły podpisu webhooków Twilio per tenant, własność CallSid w Redis i pobierania nagrań; znane luki dla tenantów z własnym kontem
metadata:
  type: project
---

Naprawa z 2026-12-07 (gałąź fix/twilio-webhook-tenant-signature; sprawdź, czy zmergowana): podpis weryfikuje `TwilioWebhookSignatureVerifier` (pełny URL z query; token globalny lub token tenanta z `?tenantId`), pobieranie nagrań idzie przez `TwilioMediaAccess`.

**Why:** token własnego konta Twilio ustawia supervisor tenanta, więc zna go i może sam podpisać dowolny webhook. Poprawny podpis nie dowodzi, że `CallSid`, `ConferenceSid` czy `RecordingUrl` należą do tego tenanta.

**How to apply:** nowy webhook Twilio działający na stanie kluczowanym samym `CallSid` musi sprawdzić właściciela (sesja telefonii i IVR), a identyfikatory rozwiązywane przez API Twilio muszą być zweryfikowane względem tenanta. Błąd wykrył właściciel z lektury kodu, nie był odtwarzany na żywym Twilio.

Po code review (ten sam dzień): CallSid/ConferenceSid tylko w formacie SID Twilio (UUID kontaktu rozwiązywał się do cudzej sesji przez `contact-session-index`); przy nieustalonym właścicielu odrzucane są tylko żądania podpisane tokenem tenanta (awaria Redis nie może odrzucać połączeń platformy); `RecordingUrl` musi leżeć pod kontem użytych credentials.

Otwarte w chwili naprawy (zweryfikuj w kodzie): URL callbacku nadpisany per tenant na innym hoście nie przechodzi weryfikacji (S3 w CR-BACKEND.md); tenant z własnym configiem i ruchem na koncie platformy nie pobierze nagrania.
