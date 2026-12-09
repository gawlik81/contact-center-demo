---
name: be309-poc-tests-review
description: BE-309 test review (2026-12-08) - contact_event partition time bomb, telephony status writes without RLS GUC and untracked by BE-149
metadata:
  type: project
---

BE-309 tests reviewed 4/5 on 2026-12-08 (details in CR-BACKEND.md).

- Migrations create `contact_event` partitions only up to 2026_10; later dates land in DEFAULT in a fresh test container. Any test deriving "two partitions" from `now()` offsets is a time bomb.
- Three `ContactRepository#updateContactStatus*` telephony writes set no RLS GUC; WP-1 inventory #29 wrongly rates Twilio webhooks safe, and BE-149/BE-150 did not list them at review time.

**Why:** both are invisible with the current BYPASSRLS role and the current date.

**How to apply:** check whether these were fixed/ticketed before any `cc_app` switch (EPIC-31); flag `now()`-relative partition assumptions in new tests.
