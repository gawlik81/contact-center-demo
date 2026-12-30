---
name: be465-tenant-lock-review
description: BE-465 review 4.5/5 (2026-12-30) - tenant lost update; DynamicUpdate verified, open test gaps and pre-existing config exposure
metadata:
  type: project
---

BE-465 approved 4.5/5 (2026-12-30): `@DynamicUpdate` on Tenant plus `refreshForUpdate` for merges into `tenant.config`. Verified by execution that Hibernate 7 compares the JSONB map by value (unchanged config is not written).

Re-review same day: 4.5/5. Test gaps closed; `tenant.config` secret exposure (`email_password`) fixed via allowlist `TenantConfigSanitizer` (API + audit write/read).

Open at re-review: `social_default_queue_id` not allowlisted, `Tenant` `@ToString` includes `config`, old `audit_log` rows still hold the ciphertext (a data fix must deal with FORCE RLS on audit_log).

**Why:** these can stay open after merge.

**How to apply:** a new `tenant.config` key must be classified in the sanitizer (hidden by default), and a new merge into `config` must take the row lock. Run mutation checks on a copy of `backend/` in the scratchpad, never in the reviewed tree.
