---
name: fe218-break-reason-review
description: FE-218 review 2026-12-29, 4.5/5 after fixes; roleGuard/authGuard parallel race is real
metadata:
  type: project
---

FE-218 review 4/5, re-review 4.5/5 (CR-FRONTEND.md, 2026-12-29): refetch and navbar width fixed. Open NIT: silent refetch can overwrite a WS event received in flight.

Pre-existing: `canActivate: [authGuard, roleGuard]` runs both in parallel, so a hard reload lands on /forbidden.

**Why:** verified in Angular router source; matches the /forbidden-on-hard-navigate symptom seen in browser testing.

**How to apply:** check whether a follow-up ticket fixed it before reviewing guards or reload behaviour. WebSocketService has no ref counting: each live page owns connect/disconnect.
