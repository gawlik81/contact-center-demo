---
name: project-be323-platform-properties
description: BE-323 (EPIC-35) VoicebotPlatformProperties, kill switch voicebot.platform.enabled (NIE voicebot.enabled), klient ElevenLabs na VoicebotRuntimeConfig, tymczasowy most PoC
metadata:
  type: project
---

`voicebot.enabled` (default false) jest zajęte przez Python ASR/NLU (BE-014, `VoicebotClientImpl` @ConditionalOnProperty) - kill switch BE-323 to `voicebot.platform.enabled` (default true). Adres ElevenLabs tylko z mapy `voicebot.platform.base-urls.<REGION>`.

**Why:** zmiana domyślnej `voicebot.enabled` na true uruchomiłaby klienta Python wszędzie.

**How to apply:** most `ElevenLabsPocBridge`/`ElevenLabsPocProperties` (@Deprecated, TODO BE-324/BE-331) zasila ścieżkę PoC; trasy na starych sekretach pod `@ConditionalOnElevenLabsPocBridge`. Testy HTTP: JDK `HttpServer` (brak MockWebServer w projekcie). Pełny `mvn clean verify -pl app` ~13 min (5395 testów); nie ma sleepa/Monitor - czekaj `tail --pid=<mvn pid> -f /dev/null`.
