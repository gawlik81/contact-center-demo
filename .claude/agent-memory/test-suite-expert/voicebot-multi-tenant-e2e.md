---
name: voicebot-multi-tenant-e2e
description: Traps when writing full-context voicebot E2E (BE-332) - mocked-collaborator blind spot, Redis outage, log search
metadata:
  type: project
---

- A service integration test with a mocked collaborator that issues JPQL can hide a version bug: in the full application the auto-flush check of an unrelated query bumps `@Version` in memory (found by BE-332 in the voicebot config PUT). Test updates of versioned entities through HTTP on the full context.
- To take Redis away from one application context only, point `spring.data.redis.port` at `TcpForwarder` (see `VoicebotMultiTenantIsolationE2ETest`). With Redis fully down no IVR call can start at all.
- Log-leak assertions: a root appender plus positive controls, otherwise the search can be vacuously green.

**Why:** each cost a debugging round or would have given false confidence.

**How to apply:** new full-context tests; related: [[full-context-e2e-db-roles]].
