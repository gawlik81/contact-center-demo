---
name: be338-save-data-review
description: BE-338 save_data review 4/5 (2026-12-11), open items to re-check in BE-339/BE-149
metadata:
  type: project
---

4/5 approve with fixes. Open at review: empty `collectedView` can overwrite stage `collected_data`; `saveBotData` ignores `bot-data-closed`.

**Why:** SuperAdminBootstrapRunner hits `''::uuid` under a NOBYPASSRLS role (V123 policy); latent until BE-148, mocked away in two E2E tests.

**How to apply:** re-check in BE-339 (marker must be reset per bot session) and BE-149/150.
