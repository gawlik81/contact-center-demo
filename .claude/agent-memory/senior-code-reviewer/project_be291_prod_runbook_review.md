---
name: project-be291-prod-runbook-review
description: BE-291 prod cutover runbook (Java 21/Boot 3.3.5 -> Java 25/Boot 4) review 2026-12-19, 3/5 first pass, 4/5 re-review (all High/Medium closed)
metadata:
  type: project
---

MIGRACJA-PROD-JAVA25.md (branch chore/prod-migration-plan) reviewed 2026-12-19: 3/5, requires changes before rehearsal.

Open findings: (1) DEPLOYMENT.md section 8 secret-cleanup SQL (voicebot V157, social V155 columns) fails on V154 schema, so it must run after the migrate job and before backend start; runbook has no such step. (2) Rollback tags/restores only backend image, frontend not. (3) 8.3 `pg_restore --clean` on live DB with V155+ tables breaks on FK from contact_handover_data to tenant. (4) Expected JWT log is "Signing key fingerprint recorded for the first time..." not "has changed". (5) Redis BGSAVE uses $REDIS_PASSWORD not present in redis container. (6) /api/telephony/webhook success is 204 and publishes a real event.

Verified OK: `build: !reset null` works (docker compose config, v5.6.0); V1-V154 unchanged since ed0af57a; old image Flyway config has no ignoreMigrationPatterns so default *:future should ignore V155-V166; refresh tokens are opaque UUIDs in DB; golden/redis unchanged since 0cd69a4d.

**Why:** the user runs this as a real prod cutover; baseline commit of pre-#103 develop is ed0af57a (V154).
**How to apply:** when BE-291 is re-reviewed, check these six items first; prod DB role in the template (ccapp) is POSTGRES_USER = superuser, so RLS/grant worries for V158 are mostly moot there. See also [[project-epic30-purge-contract-open-items]] for unrelated open items. Review text is in CR-BACKEND.md "Review: BE-291".

**Re-review 2026-12-19: 4/5.** All six original items closed. Open: M1 8.3 step 5 overwrites new .env.prod without copy; M2 8.3 stops nginx but `up` in 8.2 omits it; L1 DEPLOYMENT.md 23.3 uses -U postgres + docker-exec/path mismatch; L2 step 7 gate lists only BRAK (not custom->custom key change); L3 disk estimate lacks second DB copy. Verified by execution: pg_restore -Fc --exit-on-error --single-transaction via stdin + RENAME swap works (extensions, partitions, FORCE RLS, grants); RENAME fails with live session.
