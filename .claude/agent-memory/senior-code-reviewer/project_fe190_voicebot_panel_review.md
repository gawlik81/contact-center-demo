---
name: fe190-voicebot-panel-review
description: FE-190 bot context panel review (2026-12-08) 4/5 committable; open lows and the transfer-loses-context gap
metadata:
  type: project
---

4/5, committable; details in CR-FRONTEND.md. Open: transfers create a new contact without the VOICEBOT stage (recipient sees no bot context); backend writes FALLBACK outcome after the contact is QUEUED while the panel fetches once per mount; browser check pending.

**Why:** both only show on real calls (BE-310), see [[epic34-elevenlabs-review]].

**How to apply:** re-check before BE-310 or closing FE-190.
