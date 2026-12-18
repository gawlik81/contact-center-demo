---
name: be182-migrate-review
description: BE-182 migrate command review 3.5/5 (2026-12-18); bare java -jar runs default dev profile and seeds test users
metadata:
  type: project
---

BE-182 review (2026-12-18, uncommitted in worktree be182): REQUEST CHANGES. H1: `java -jar app.jar migrate` without profile = dev, applies db/seed V999 (proven on packaged JAR). M: DEPLOYMENT.md standard update lacks migrate step when DB_MIGRATE_ON_START=false.

**Why:** application.yml sets profiles.default=dev; only the Docker ENTRYPOINT forces prod.
**How to apply:** for any new CLI/job entry point or ops doc, check which profile it runs under; verify H1 is closed before trusting the command.
