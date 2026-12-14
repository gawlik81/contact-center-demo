---
name: be341-hangup-classification-review
description: BE-341 review (2026-12-12), 4/5 approve; open lows on skipped-bot stage and merge-failure duplicate stage
metadata:
  type: project
---

BE-341 (next output + IVR hang-up = COMPLETED) approved 4/5 on 2026-12-12 while still uncommitted.

Open: skipped bot (capacity/paused) stage with outcome FALLBACK overrides an earlier `next` (owner decision); `mergeVoicebotMetadata` false-on-exception can duplicate a VOICEBOT stage; MockTelephonyAdapter lacks the rule.

**Why:** the newest VOICEBOT contact_event now decides abandonment KPI.
**How to apply:** any new writer of VOICEBOT stages must be checked against this rule.
