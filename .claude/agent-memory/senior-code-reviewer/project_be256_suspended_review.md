---
name: be256-suspended-tenant-review
description: BE-256 (SUSPENDED full lockout) review 2026-12-17, 4.5/5 approve; open low items on logout, dialer window, legacy import
metadata:
  type: project
---

BE-256 reviewed 2026-12-17 (worktree be256, uncommitted): approve, no must-fix. All user auth paths go through `TenantStatusGate` / `TenantStatus.blocksAccess()`.

Open lows: logout of a blocked tenant gets 401 so the refresh family survives unsuspension; `ProgressiveDialerServiceImpl.pollAvailableAgents` ignores tenant status (window until presence sweeper, inferred); `VoicebotLegacyImporter` checks only INACTIVE.

**Why:** suspension is reversible, so surviving sessions and side effects matter more than for deactivation.
**How to apply:** check these when touching logout, dialer or tenant status.
