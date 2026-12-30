---
name: fe222-guard-race-review
description: FE-222 reload/forbidden guard race review and re-review (2026-12-30), 4/5 then 4.5/5; router guard priority facts, test-run pitfalls
metadata:
  type: project
---

FE-222: first review 4/5, re-review 2026-12-30 4.5/5. Flaky timeout, 0/503 tests and reload on `/` / unknown URL all fixed. Open: test NITs only (no authenticated-`/` or no-role test, vacuous `notifications.error` assertion) and the pre-existing blank screen during refresh retries.

**Why:** same-route `canActivate` guards run concurrently and results apply in array order; child guards run only after parent guards pass.

**How to apply:** check any new guard reading `currentRole()` against this, and any lazy-route spec for a raised test timeout. Under a parallel Maven build a single `ng test` can take 1-2 min wall clock, so do not chain several in one foreground call.
