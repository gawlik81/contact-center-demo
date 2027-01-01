---
name: be471-answer-attempt-id
description: BE-471 X-Answer-Attempt-Id - first confirmed answer's id lives next to the Redis answer claim; where it is returned
metadata:
  type: project
---

BE-471 (2027-01-01): `/answer` header `X-Answer-Attempt-Id`; the id is stored by the `CONFIRM` Lua script of `AgentAnswerClaims`, atomically with the first confirmation, and never replaced.

**Why:** FE-227 accepts an unconfirmed answer only if the id is the tab's own, so "first answer had no id" must stay empty forever.

**How to apply:** every new path that confirms an answer or sends CALL_ANSWERED_BY_AGENT must pass on the value returned by `confirm`/`recordAnswered` (the ring-first leg event comes after `/answer`). See [[be433-ring-first-dialer]].
