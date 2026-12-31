---
name: project-mob021-mob024-review
description: MOB-021/024 Twilio SDK patch review (ringer + native call screen), 3.5/5 on 2026-12-31, open findings to re-check
metadata:
  type: project
---

Reviewed uncommitted worktree mob021 (patch-package on voice-react-native-sdk 1.9.0): first pass 3.5/5, re-review after fixes 4.5/5 (2026-12-31), only NITs left.

Fixed in re-review: autoCancel, proximity lock, short signal for a second invite, masked label in notifications, trampolines removed from manifest. Device checks (S24, Redmi) still pending.

**Why:** MainActivity no longer shows over the keyguard; CallScreenActivity is the only call UI until MOB-011/012.
**How to apply:** on SDK upgrades or MOB-011/012/022 reviews, check these were fixed. Ring-first legs use the tenant number as From, so `${from}` is not customer PII there.
