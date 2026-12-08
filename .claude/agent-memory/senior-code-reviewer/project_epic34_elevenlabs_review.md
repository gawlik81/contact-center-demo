---
name: epic34-elevenlabs-review
description: ElevenLabs PoC reviews BE-304/305 and BE-306 (2026-12-08), both 4/5 committable; open items to re-check at BE-307/308/310
metadata:
  type: project
---

Details in CR-BACKEND.md (EPIC-34 sections).

BE-306 open: H1 unknown redirect result tells bot "transferred" and blocks retry; M1 retry trusts inherited TenantContext on shared scheduler; M2 hangup while contact still IVR can queue a dead call.

**Why:** these only show on real calls (BE-310), unit tests pass.

**How to apply:** re-check before BE-310 / marking BE-306 done. From BE-304/305: no TwiML verb allow-list; bot-ended calls leave IVR/VOICEBOT stages open (BE-307).

Reusable facts (Twilio SDK 10.9.1): network IOException surfaces as ApiException with null code/status (`e.getCode() == 20404` NPEs); TwilioRestClient auto-retries 5xx up to 3 attempts, POST included.
