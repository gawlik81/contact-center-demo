---
name: project-be332-review
description: BE-332 two-tenant voicebot E2E + save() auto-flush fix, 4/5 (2026-12-10); open test-determinism items; Hibernate auto-flush bumps @Version pattern
metadata:
  type: project
---

BE-332 reviewed 2026-12-10: 4/5, approve. Open at review time: `asAdmin` audit wait in VoicebotMultiTenantIsolationE2ETest is vacuous; region rule runs before version check (400 instead of 409).

**Why:** a query between entity mutation and a version-comparing repository save bumps `@Version` in memory (always 409); mocks of the querying service hide it.

**How to apply:** in any `save(entity, expectedVersion)` path check for queries after the first setter, and require a test with the real collaborator. Re-check the open items before relying on them.
