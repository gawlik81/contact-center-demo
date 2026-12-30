---
name: project-be360-outbound-review
description: BE-360 reviews 3.5 then 4/5 - outbound leg reconciliation added; abort failure paths open
metadata:
  type: project
---

BE-360 reviewed 2026-12-30: 3.5/5. MUST-FIX M1: `ContactAssignmentMonitor` reconciles only `ASSIGNED` contacts, outbound ones are QUEUED/ACTIVE, so OUTCOME_UNKNOWN / lost callback leaves the customer in an empty conference. SHOULD: lost `@Transactional` on `markRecordAsDialingForAgent`, untested Twilio `hangupCall` suppression and dialer idempotency branch (mutations survive), FE double toast.

**Why:** BE-433 (progressive dialer, callbacks) will reuse ring-first for outbound and inherits M1.

**How to apply:** on any new ring-first path, check who reconciles the leg when no callback arrives. Verify status before trusting; see CR-BACKEND.md BE-360.

Re-review 2026-12-30: 4/5, M1 closed. Open: R1 `abortOutboundCall` marks session ENDED before effects, so a Rabbit/Twilio failure leaves the customer on the line with no retry; R2 `settleOutbound` max-attempts branch can hang up an ANSWERED leg. Both were reproduced by probe.

Re-review 2 (2026-12-30): 4.5/5, R1-R7 closed. Open: N1 `call-abort-pending` value `left` never upgraded to `failed` (double Twilio failure leaves answered customer, proven by probe); T1 retry after ENDED session is untested (mutation survives); TelephonyException raw Twilio message in logs = ticket.

**How to apply:** adapter tests stub the call session as always live; use a stateful Redis stub when judging retry or idempotency coverage.

