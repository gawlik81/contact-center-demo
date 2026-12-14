---
name: project-be327-be328-slots-review
description: BE-327/BE-328 voicebot slot counter (Redis Lua ZSET) + enforcement review, 2026-12-09; verdict 4/5, no blockers, open items
metadata:
  type: project
---

BE-327/328 reviewed 2026-12-09 (uncommitted on feature/tenant-voicebot-config): 4/5, all 8 relevant test classes green (run foreground).
Lua acquire/release atomic, hash tag `{slots}`, tenant-scoped release, all end paths release. Open: acquire cannot tell "newly taken" from "already held" (second /voice's failure frees first call's slot); slot-ttl 20 min vs long calls (recommend release-on-terminal + larger TTL backstop, no heartbeat); Redis `allkeys-lru` in docker-compose/DEPLOYMENT.md (256-512mb, shared with sessions/JWT blacklist) can evict slot keys; skip-WARN rate limiter is global but names one tenant; BE-329 expects Redis `voicebot:skipped:*` counters "incremented in BE-328" that BE-328 never wrote.
**Why:** carry to BE-329 / BE-332. **How to apply:** re-check these before approving BE-329.
Note: findings were returned in the handback message, not written to CR-BACKEND.md (system rule: no report files).
