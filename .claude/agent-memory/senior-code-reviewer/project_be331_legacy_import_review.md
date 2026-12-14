---
name: be331-legacy-import-review
description: BE-331 voicebot env import review (2026-12-10) 4/5, no blockers; open guard, rollback docs and flag-left-on items
metadata:
  type: project
---

BE-331 (VoicebotLegacyImporter) reviewed 2026-12-10 while uncommitted: 4/5, no blockers.
Open: no guard on public `TenantService#enableAiAgentsForLegacyImport`; flag left on re-grants revoked AI permission; DEPLOYMENT 31.1 lacks rollback; INACTIVE tenant not refused.

**Why:** the importer and legacy routes are scheduled for removal in BE-333.
**How to apply:** in BE-333 check that the system method and repository update are removed too.
