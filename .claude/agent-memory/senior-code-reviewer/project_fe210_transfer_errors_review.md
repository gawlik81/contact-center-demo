---
name: fe210-transfer-errors-review
description: FE-210 softphone transfer-error review (2026-12-28), 4/5, open items and swallowed-error follow-ups; how to run frontend tests
metadata:
  type: project
---
FE-210 (branch fix/softphone-transfer-errors): 4/5, no must-fix. Raised: 422 phone-format message, 404 copy, no ATTENDED tests; follow-ups: completeAttendedTransfer ends session on bridge error, cancelTransfer in-flight orphan leg, silent hangupCall.

**Why:** follow-ups were outside the ticket. **How to apply:** verify in code before re-flagging. Frontend specs run via `npx ng test --watch=false --include=...`; plain `npx vitest run` fails (no Angular compiler). Related: [[be235-agents-topic-review]]

Re-review same day: 4.5/5, S1-S3 and NITs closed. Left: stale blind *success* is ignored after cancel + second transfer (NIT); cancel then late ATTENDED success orphans the leg (follow-up). Repo is public: never quote realistic phone numbers in reports, use +48XXXXXXXXX. Write CR and memory in the worktree under review, not the main tree.
