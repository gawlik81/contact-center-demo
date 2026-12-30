---
name: project-be465-tenant-lost-update
description: Tenant writes use @DynamicUpdate; merges into tenant.config need TenantRowLock#refreshForUpdate (BE-465)
metadata:
  type: project
---

BE-465 (2026-12-30): `Tenant` has `@DynamicUpdate` (different settings = different columns). No `@Version`, no FE change.

**Why:** `config` JSONB is one column shared by limits, Twilio and email settings, so `@DynamicUpdate` alone is not enough there.

**How to apply:** any new read-merge-write of `tenant.config` calls `tenantRowLock.refreshForUpdate(tenant)` first (flush + `FOR NO KEY UPDATE`). `updateTenantConfig` takes changes + removed keys, never a whole map. A new setting in its own column needs nothing.

Follow-up in the same branch (owner decision 2026-12-30): tenant `config` leaves the server only through the
allowlist `domain/tenant/TenantConfigSanitizer` (TenantResponse, AuditAspect TENANT snapshots, AuditLogResponse for
old rows). The only secret stored there was `email_password`.

**Why:** ADMIN/SUPERVISOR received the encrypted mailbox password from `/api/tenants/{id}/config`.

**How to apply:** a new config key that the UI must read has to be added to `PUBLIC_KEYS`, otherwise it is silently
hidden. Never put a secret on that list. Stored audit_log rows still contain the value (filtered on read only).

`TenantRowLock` is a standalone `@Repository` class on purpose, not a repository fragment: the `...Impl` fragment broke
test slices with filtered `@EnableJpaRepositories` or a hand-built `JpaRepositoryFactory` (found by the full verify).
Manual `TenantServiceImpl` wirings need it as a bean/mock.
