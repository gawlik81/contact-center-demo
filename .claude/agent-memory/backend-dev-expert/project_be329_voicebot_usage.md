---
name: project-be329-voicebot-usage
description: BE-329 GET /api/supervisor/voicebot-config/usage - VoicebotUsageService, providerLiveCount, gauge voicebot.slots.active; Redis całkowicie leżący = 401 z JwtAuthFilter
metadata:
  type: project
---

BE-329 (2026-12-10): `VoicebotUsageService` (domain.voicebot) + `VoicebotUsageController`; `VoicebotProviderUsage` zaimplementowane przez `ElevenLabsLiveCount` (AsyncCache 15 s). Odpowiedź ma `@JsonInclude(ALWAYS)`, bo globalnie `default-property-inclusion: non_null`.

**Why:** FE-194 oczekuje jawnych null. Przy pełnej awarii Redis `JwtAuthFilter` daje 401, więc "200 available=false" dotyczy tylko błędów odczytu po uwierzytelnieniu.

**How to apply:** kontrakt jest w sekcji BE-329 w TASKS-BACKEND.md; zob. [[project-be327-be328-voicebot-slots]].

Po review: `/actuator/**` (poza health) = `hasRole("SUPER_ADMIN")`; metryki bez tagu tenanta są platformowe. Test `ActuatorAccessSecurityMvcTest` (SpringBootTest bez bazy: health.defaults.enabled=false + db/redis/rabbit=false, ping=true). Logger `com.contactcenter` nie jest addytywny do root - appender w testach przypinaj do loggera pakietu.
