---
name: be433-offer-withdrawn
description: BE-433 frontend (dialer/callback offers to web agents) - deferred BUSY, CALL_OFFER_WITHDRAWN, 409 codes; worktree test setup
metadata:
  type: project
---

BE-433: BUSY is sent only after `/answer` settles (or the 10 s leg fallback), never on the click.
**Why:** a withdrawn offer puts the agent on BREAK server-side; an early BUSY overwrites it.
**How to apply:** do not move the BUSY PATCH back to the optimistic ACTIVE. After an offer is lost, call `AgentStatusService.resync()`, never restore the previous status.

`CALL_OFFER_WITHDRAWN` can overtake `CALL_OUTBOUND` (different server paths), hence the tombstone via `markContactClosed` / `closedWithin`.
Domain 409s carry the code in `error`, telephony handlers in `code`.

Fresh worktree: `npm ci` in `frontend/` and use `npm test` / `npm run build` (plain `ng test` lacks the generated `environments/version.ts`).
