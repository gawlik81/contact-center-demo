---
name: be307-postcall-review
description: BE-307 ElevenLabs post-call webhook review (2026-12-08) 4/5; open findings and traps (swallowing mergeVoicebotMetadata, anonymisation marker)
metadata:
  type: project
---

BE-307 reviewed 2026-12-08: 4/5, no blockers; details in CR-BACKEND.md. Open at review time: merge-metadata failure answered 200; redelivery after anonymisation rewrites transcript; ElevenLabs retry timestamp behaviour unverified.

**Why:** `ContactEventService` methods swallow exceptions by design (best effort), so callers that need retry semantics silently get none.

**How to apply:** flag any webhook relying on `ContactEventService` for "500 means redeliver". For late writers of PII, empty `contact.channel_metadata` is a usable "was anonymised" marker for inbound calls. See [[project_epic34_elevenlabs_review]].
