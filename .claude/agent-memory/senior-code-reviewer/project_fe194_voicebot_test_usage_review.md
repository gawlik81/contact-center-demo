---
name: fe194-voicebot-test-usage-review
description: FE-194 review 2026-12-10 - 4/5; stale test result after delete/reload/save (M1); results keyed only on request values
metadata:
  type: project
---

FE-194 (voicebot test connection + usage card) reviewed 2026-12-10 on uncommitted tree: 4/5, approve after M1. Findings in CR-FRONTEND.md.

**Why:** M1 - result cleared only when the request body changes, but "use stored value" is all-null, so a changed stored config keeps the old success. Minor: vacuous focus assertion in page spec, poll spinner flicker.

**How to apply:** on re-review check M1 fix. General pattern: any "test/preview" result whose request means "use stored values" must also be keyed on the stored config version.
