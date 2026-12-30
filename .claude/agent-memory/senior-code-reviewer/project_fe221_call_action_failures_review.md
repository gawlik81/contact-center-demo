---
name: fe221-call-action-failures-review
description: FE-221 softphone swallowed errors review (2026-12-30), 3.5/5, lost bridge response leaves initiator stuck in TRANSFERRING; backend bridge facts
metadata:
  type: project
---

FE-221 (branch fix/fe221-softphone-swallowed-errors), reviewed uncommitted 2026-12-30: 3.5/5. M1 = bridge succeeded server-side but response lost (retry 409, cancel 403, tab x would hang up the customer). S1-S5 in CR-FRONTEND.md.

**Why:** backend sends the initiator no WS event after `bridgeCalls` and bridge is not idempotent; it also marks TRANSFERRED before redirecting the customer. TelephonyException maps to 404.

**How to apply:** re-check M1/S1-S5 on re-review; for any softphone change ask "server did it, response lost: how does the agent get out?".

Re-review 2026-12-30: 4/5. Open M1a: 404 treated as "handed over" (only 409 bridge retry / 403 cancel prove success). Pre-existing: CALL_CONSULT_CANCELLED closes the initiator's PHONE tab (needs ticket). Backend mapping: TelephonyException -> 404, InvalidOperationException -> 409; endCall() does not disconnect the Twilio leg.

Re-review 2 (2026-12-30): 4.5/5, M1a and initiator consult-cancel fixed; only NITs. Tickets: alert service dismisses any alert on CALL_CONSULT_CANCELLED; backend hangupCall of a consult leg notifies only the leg's agent (target), never the initiator.
