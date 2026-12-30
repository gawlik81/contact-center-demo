---
name: verify
description: Runs full lint + format check + tests for both frontend and backend. Use once per branch, after the last review-fix round, before the final commit/PR — not after every iteration.
---

Run the following verification steps for this contact-center-demo project. Report each result separately.

This is the full gate (backend alone takes 17–28 min). During implementation and review-fix rounds run targeted tests instead — see "Kiedy pełny `mvn verify`" in `CLAUDE.md`. Run it again only if code changed after the last full run (docs-only changes do not need it). Make sure no other full build is running on the machine first (`pgrep -af 'maven|surefire'`); run Maven in the foreground.

## Frontend (run from `frontend/`)

Skip when the branch does not touch `frontend/`.

```bash
cd frontend && npm run lint
cd frontend && npm run format:check
cd frontend && npm test
```

## Backend (run from `backend/`)

Skip when the branch does not touch `backend/`.

```bash
cd backend && mvn verify -pl app -am
```

Report a summary: which checks passed, which failed, and the relevant error output for any failures. If all pass, say "All checks passed."
