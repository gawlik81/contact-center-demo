---
name: be336-bot-outputs-review
description: BE-336 VOICEBOT node outputs review (2026-12-11) 4/5, open findings and pre-existing IVR entry-node bug
metadata:
  type: project
---

BE-336 reviewed 2026-12-11, 4/5; details in CR-BACKEND.md. Open at review time: stale/duplicate DTMF while node is VOICEBOT queues the caller and holds the slot; stream-end retry after partial resume can hang up a queued caller. Pre-existing HIGH: entry node leading straight to QUEUE_TRANSFER/HANGUP runs before contactId is in the IVR session (phantom contact.queued + error TwiML).

**Why:** live call flow; BE-337/339 build on this.
**How to apply:** re-check these in BE-337/BE-339 or any IVR engine change; verify against code first.
