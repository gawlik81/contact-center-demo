---
name: be235-agents-topic-review
description: BE-235 (agents topic SUPERVISOR/ADMIN only) review 2026-12-17 - BE 3.5/5, FE 4.5/5; open deploy and fan-out findings
metadata:
  type: project
---

Reviewed 2026-12-17 (worktree be235, uncommitted). No authz bypass.

Open at review time: (B1) old FE tabs hit terminal WS_FORBIDDEN after BE deploy; (B2) QUEUE_UPDATE became 1+N unicasts (all active agents incl. OFFLINE) through the shared fan-out publish (4096/32 MiB) and dispatch (2048) queues.

**Why:** tightening a STOMP allow-list breaks already-open clients, and per-user fan-out can starve critical events of other tenants.

**How to apply:** for any WS allow-list tightening or per-user loop publish, check both; verify whether B1/B2 were fixed before trusting them.

Re-review same day: owner chose one publish to `/topic/tenant/{id}/queue` (all tenant roles), no shim for old FE. BE 4.5/5, FE 5/5; B2 closed. Remaining: release note must say deploy BE before FE (new FE + old BE = terminal WS_FORBIDDEN for every role); `agents` topic now has no publisher (cleanup later).
