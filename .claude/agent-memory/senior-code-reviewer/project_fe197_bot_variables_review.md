---
name: fe197-bot-variables-review
description: FE-197 IVR editor bot_* variables review (2026-12-13), 4.5/5, open Low items
metadata:
  type: project
---

FE-197 approved 4.5/5 (2026-12-13), no blockers; client rules match `BotIvrVariables.java`.

Open Low: invalid typed name silently dropped on Save; focus not restored after 400 dialog (Save disabled); `SKIP_ERROR_TOAST` on `updateIvr` hides status 0/403/detail.

**How to apply:** when a later ticket touches `IvrService.updateIvr` callers or the editor dialog, re-check these. The app is zoneless: `change` fires before change detection after a node mousedown.
