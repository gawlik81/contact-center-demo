---
name: be360-outbound-mobile-agent-leg
description: BE-360 outbound calls for mobile agents - gate, Idempotency-Key, agent leg intent=outbound; open owner decision on answer timeout
metadata:
  type: project
---

BE-360 (EPIC-36, 2026-12-30, branch feature/epic36-mobile-outbound): ad hoc and dialer manual calls share `domain/telephony/outbound/OutboundCallService`; ring-first `onOutboundCall` dials the agent leg without assigning or requeueing. Idempotency reuses BE-391 (`idempotency_key`, no new migration).

Owner decisions 2026-12-30: agent-leg timeout = tenant ring time (property default 0); no BREAK on unanswered own leg; after `agent-leg-failed` no second CALL_HANGUP (Redis `call-hangup-reported:{tenant}:{contact}`); abandoned reservations released by `OccupiedSlot.ORPHANED_DIAL_RESERVATION_SQL` (marker + QUEUED + no sip_call_id + 120 s), callback URL carries `contactId`.

**Why:** age alone must never release a contact whose call exists.

**How to apply:** any new pre-inserted-before-dial path that wants the TTL must set the `dial_reservation` marker and pass contactId in the status callback URL. Contact status updates in ContactRepository set no RLS GUC, so restricted-role tests must set it (known gap). Progressive dialer and callbacks belong to BE-433.

Review fix round (2026-12-30): outbound legs are never ASSIGNED, so they are watched in Redis ZSET `cc:agent-leg:outbound-watch` and reconciled from `ContactAssignmentMonitor` (`reconcileOutboundLegs`). `updateContactStatusIfNotTerminal` now sets the RLS GUC itself; the two sibling update methods still do not.

Third round: `abortOutboundCall` is retryable - `call-abort-pending:{tenant}:{contact}` overrides the ENDED guard until the customer leg is ended and the event published; watch retries back off 10 s -> 5 min.

Round 4: the abort marker is upgraded left -> failed (Lua, KEEPTTL); customer's final webhook under a `failed` marker publishes at once; `AgentLeg.orphanEndPending` retries a refused orphan-leg end. Adapter tests run the markers on a real Redis and need a stateful session stub to judge retries.
