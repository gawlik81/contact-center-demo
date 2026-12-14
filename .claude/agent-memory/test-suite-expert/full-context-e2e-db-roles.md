---
name: full-context-e2e-db-roles
description: Full-context E2E under a restricted DB role - which paths fail under RLS, how to toggle the role per test
metadata:
  type: project
---

A `@SpringBootTest` on profile `prod` with a NOBYPASSRLS role (as in `FullApplicationContextStartupTest`) is not a full copy of the deployment: the deployment connects as `ccapp` (superuser/BYPASSRLS).

Seen failing under the restricted role (2026-12-08, BE-309): `JwtAuthFilter` user lookup (every authenticated REST call returns 401), `ContactRepository#updateContactStatusIfNotTerminal` (Twilio status and conference-end callbacks), `AuditLogConsumer`. Typical message: `invalid input syntax for type uuid: ""` (pooled GUC, see DB-074 note). Belongs to EPIC-31 / BE-149.

**Why:** without knowing this, such failures look like bugs of the feature under test.

**How to apply:** run the flow under the restricted role to prove the feature sets the tenant itself, and switch only the affected steps with `ALTER ROLE ... BYPASSRLS` plus `HikariPoolMXBean#softEvictConnections()`, restoring in `@AfterEach`. Working example: `ElevenLabsPocFlowE2ETest` (loopback `HttpServer` as the provider, `@MockitoSpyBean TwilioTelephonyAdapter` for REST calls, signed webhooks, a temporary queue bound to `cc.events` to assert publications). `set_tenant_context` is transaction-local, so raw-JDBC RLS probes need autocommit off. Related: [[backend-test-patterns]].
