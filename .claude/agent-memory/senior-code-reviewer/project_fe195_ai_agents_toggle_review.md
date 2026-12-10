---
name: project-fe195-ai-agents-toggle-review
description: FE-195 tenant "AI agents" toggle review (2026-12-10) 4/5, open M1 revert-on-error makes retry a silent no-op
metadata:
  type: project
---

FE-195 reviewed 2026-12-10, 4/5, approve after M1: edit modal reverts the switch on save error, so the retry sends nothing and reports success. Also open: en/de "agents" ambiguity, unnamed shared confirm-dialog, `Tenant` entity lacks @Version/@DynamicUpdate (BE-320, unverified race).

**Why:** revert-on-error plus "send only if changed" is a recurring trap pair.
**How to apply:** whenever a form omits unchanged fields from PATCH, check that error handling does not reset the user's choice.
