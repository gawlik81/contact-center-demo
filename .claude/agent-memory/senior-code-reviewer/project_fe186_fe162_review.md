---
name: fe186-fe162-review
description: FE-186 (idempotent call events) + FE-162 (show remote images) review, 2026-12-17, 4/5
metadata:
  type: project
---

4/5, approve with fixes (2026-12-17, worktree fe186, uncommitted at review time). Open Medium: WRAPPING-card revive on CONTACT_ASSIGNED has no genuine backend trigger; a stale resend rings a dead call and closeTab wipes ACW drafts.

**Why:** backend facts worth reusing: transfers mint a new contactId; contact.assigned comes only from routing (QUEUED), direct transfer, and ContactAssignmentMonitor (ASSIGNED).
**How to apply:** check whether the branch survived before trusting it; question any FE logic that assumes same-contactId re-offer after ACW.
