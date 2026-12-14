---
name: be321-voicebot-config-api
description: BE-321 GET/PUT/DELETE /api/supervisor/voicebot-config - serwis w domain.voicebot (repo package-private), 400/409 z kodem, audyt po commit bez sekretow
metadata:
  type: project
---

BE-321 (EPIC-35): `VoicebotConfigService(Impl)` w `domain.voicebot` (repozytorium jest package-private, wiec kontroler nie moze go uzyc), kontroler `api/supervisor/voicebot`. Walidacja w serwisie -> `VoicebotConfigValidationException` (400 + mapa errors, nie Bean Validation = 422 w tym projekcie); stan -> `VoicebotConfigConflictException` z `Code` (VERSION_CONFLICT, AI_AGENTS_NOT_ALLOWED, CONFIGURATION_INCOMPLETE), handlery w `GlobalExceptionHandler`. Regula SecurityConfig `/api/supervisor/voicebot-config/**` hasRole ADMIN (SUPER_ADMIN dostaje 403).

**Why:** ticket wymagal 400 dla regionu/limitu, a globalny handler mapuje @Valid na 422; stary `save(config, expectedVersion)` z BE-319 wymaga wersji z zadania.

**How to apply:** BE-322 (rotacja tool secret, sekret webhooka) ma rozszerzac ten serwis; audyt publikowany `afterCommit` jako flagi + `changedSecrets` (nazwy), nigdy wartosci; PUT bez zmian pol to no-op (brak UPDATE i bumpu wersji) - w testach wyscigu uzywaj roznych wartosci. Sufit platformy opcjonalny `voicebot.platform.global-max-concurrent-calls` (docelowo BE-323/327). Testy: `VoicebotConfigServiceIntegrationTest` (RealHibernateFixture + Wiring z mockami TenantService/AuditLogService).
