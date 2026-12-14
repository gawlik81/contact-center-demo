---
name: be322-voicebot-secrets
description: BE-322 sekrety voicebota - VoicebotSecretService, VoicebotToolSecrets (weryfikacja dla BE-325), limiter rotacji w Redis, kontrakt endpointow
metadata:
  type: project
---

BE-322 (EPIC-35): `VoicebotSecretServiceImpl` (rotate/revokePrevious/set+clear webhook secret) w `domain.voicebot`, kontroler `VoicebotSecretsController` pod `/api/supervisor/voicebot-config` (ADMIN, regula SecurityConfig `/**` juz pokrywa). Sekret jawny tylko w `ToolSecretRotationResponse` (no-store); w bazie SHA-256 hex-stringa. `VoicebotToolSecrets.matches(runtimeConfig, presented, now)` = helper dla BE-325 (isEqual po WSZYSTKICH skrotach). Limiter rotacji `VoicebotToolSecretRotationLimiter` (Redis INCR, 5/h, fail-open, 429 + Retry-After). Audyt przez wspolny `VoicebotAuditPublisher` (wyciagniety z BE-321). `VoicebotConfigServiceImpl` dostal Clock (konstruktor 8-arg) i pole `previousToolSecretValidUntil` w GET.

**Why:** zapisy musza isc przez `save(config, expectedVersion)`; wersja wymagana dla istniejacej konfiguracji (400), pierwsza rotacja/webhook tworzy pusty wiersz (version null).
**How to apply:** BE-325/326 uzywaja `VoicebotToolSecrets` i `acceptedToolSecretDigests`; uwierzytelnienie+limit PRZED `VoicebotConfigProvider#find`. Wygasly poprzedni skrot zostaje w bazie do nastepnej rotacji/revoke (brak sweepera - RLS). Testy: `MutableClock` w harnessie, mock limitera w IT, Redis Testcontainers tylko w limiter test.
