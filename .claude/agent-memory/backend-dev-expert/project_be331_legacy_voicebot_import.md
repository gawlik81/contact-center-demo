---
name: be331-legacy-voicebot-import
description: BE-331 one-off env import of the PoC voicebot config, transition-period behaviour, test pitfall with logback additivity
metadata:
  type: project
---

BE-331 (2026-12-10): `VoicebotLegacyImporter` (flag `VOICEBOT_LEGACY_IMPORT_ENABLED`, one start) copies `elevenlabs.poc.*` into the PoC tenant's config; owner still has to run it on local-demo and switch the ElevenLabs URLs.

**Why:** until the URLs are switched, the PoC flow works only with `ELEVENLABS_POC_ENABLED=true` plus tool/webhook secrets kept in env (legacy routes).

**How to apply:** do not suggest removing `ELEVENLABS_*` or doing BE-333 before the switch is confirmed. Test pitfall: attach log appenders to `com.contactcenter`, not ROOT (after Spring Boot tests the full suite stops propagating to ROOT).
