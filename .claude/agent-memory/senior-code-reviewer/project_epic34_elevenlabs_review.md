---
name: epic34-elevenlabs-review
description: BE-304/305 ElevenLabs PoC review (2026-12-08) 4/5 committable; open items to re-check at BE-306/307/308
metadata:
  type: project
---

BE-304/305 reviewed 2026-12-08: 4/5, no blockers. Details in CR-BACKEND.md (EPIC-34 section).

**Why:** several gaps only become live once escalate/post-call endpoints exist.

**How to apply:** at BE-306/307/308 re-check: third-party TwiML has no verb allow-list and http base-url is accepted; `ELEVENLABS_POC_ENABLED=1` binds true but creates no beans; bot session not deleted on failed register-call; bot-ended calls leave IVR/VOICEBOT stages open.
