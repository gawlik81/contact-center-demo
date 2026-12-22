---
name: pattern-app-user-rls-restricted-role
description: BE-387 – pod rola bez BYPASSRLS app_user (FORCE RLS) nie dziala poza SUPER_ADMIN; NULL GUC ukrywa wiersze, '' GUC daje 22P02 (tez dla SUPER_ADMIN)
metadata:
  type: project
---

Zreprodukowane 2026-12-21 (AppUserRlsRestrictedRoleReproIT, pelny kontekst, pula 1): login/REST/refresh tenanta = 401 (NULL GUC) lub 401/409 + 22P02 (GUC '' po set_tenant_context); STOMP CONNECT NIE czyta app_user (dziala). Dotkniete tez wszystkie zapisy/odczyty app_user w UserServiceImpl (TenantContext jest, GUC nie) i audit_log (JpaRepository bez GUC).

**Why:** DEPLOYMENT.md §18.1 (CREATE USER cc_app) tworzy dokladnie taka rola; MfaSecretEncryptionBackfill to jedyny poprawny wzorzec (GUC per tenant, NIL UUID dla SUPER_ADMIN, eksmisja polaczenia).

**How to apply:** przy debugowaniu 401 pod nie-superuserem sprawdz najpierw RLS/GUC; pelna diagnoza w documentation/tech/BE-387-diagnosis.md (branch fix/app-user-rls-auth).
