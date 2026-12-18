---
name: be375-mfa-secret-encryption-review
description: BE-375 review (2026-12-18) 3/5; public default APP_ENCRYPTION_SECRET, one corrupt ciphertext blast radius, backward incompatibility
metadata:
  type: project
---

BE-375 reviewed uncommitted on 2026-12-18, 3/5. Raised: no prod fail-fast for the default `APP_ENCRYPTION_SECRET` (also absent from DEPLOYMENT.md env template); 1-of-1 unreadable seed aborts startup; converter failure breaks every `AppUser` load; no rollback/rolling-deploy note; no test for the startup hook; pool-leak test vacuous.

**Why:** re-check before trusting the fixes or any later key-rotation work.
**How to apply:** any new `@Convert` encryption: check default key, rotation path and entity-load blast radius.

Re-review 2026-12-18: 4/5, earlier blockers fixed (canary, prod guard, decrypt on verify). Open: DEPLOYMENT.md SQL silently affects 0 rows under FORCE RLS without `SET row_security = off` (check this in any operator runbook SQL); first start with a wrong non-default key pins the canary; FE shows generic error on 409.
