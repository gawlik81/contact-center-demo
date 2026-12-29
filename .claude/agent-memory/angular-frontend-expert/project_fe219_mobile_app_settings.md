---
name: fe219-mobile-app-settings
description: Per-tenant settings editable by ADMIN read through GET /tenants/{id}/config; GET /tenants/{id} is SUPER_ADMIN only
metadata:
  type: project
---

FE-219 (2026-12-29): `app-mobile-app-settings` (features/tenants) is shared by the tenant edit modal (SUPER_ADMIN) and `/supervisor/settings/mobile-app` (ADMIN).

**Why:** `TenantController` is `SUPER_ADMIN` at class level; a tenant ADMIN can only read `TenantResponse` through `GET /tenants/{id}/config`.

**How to apply:** any new ADMIN-editable tenant setting loads through `/config`. A new child of the tenant edit modal that does HTTP on init needs a flush in `tenant-ai-agents.spec.ts`.
