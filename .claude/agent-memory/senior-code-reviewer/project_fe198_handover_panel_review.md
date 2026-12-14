---
name: fe198-handover-panel-review
description: FE-198 IVR/bot data panel review (2026-12-14) - 4/5; partial-response merge bug in apply(), 403-until-assigned edge
metadata:
  type: project
---

FE-198 reviewed 2026-12-14: 4/5, no blockers, no cross-contact leak. Details in CR-FRONTEND.md.

Open at review time: Medium - `apply()` discards a whole incomplete response when data is on screen; Low - no refetch if agentId is set on answer without CONTACT_ASSIGNED (not runtime-verified).

**Why:** panel merges two sources, so keep-on-failure must be per source. **How to apply:** verify the fix before closing FE-198; see [[fe190-voicebot-panel-review]].
