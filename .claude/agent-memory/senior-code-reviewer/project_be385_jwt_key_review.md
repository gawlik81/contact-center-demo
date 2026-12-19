---
name: be385-jwt-key-review
description: BE-385 JwtKeyGuard + JwtKeyChangeRevocation + V166 review 2026-12-18, 4/5; open items to re-check
metadata:
  type: project
---

BE-385 review (worktree be385): 4/5. Logic sound (fingerprint of public key, pair check, ON CONFLICT + FOR UPDATE, global table like V165).
Open: (1) KeyProblem echoes `*_LOCATION` value, so a PEM pasted into LOCATION leaks into the log; (2) DEPLOYMENT.md: 700 dir not readable by ccapp, `run backend id -u` hits exec ENTRYPOINT (needs --entrypoint), local-demo compose lacks /run/secrets/jwt mount; (3) surefire-wide env flag + no prod test on real application.yml (use property in @SpringBootTest, higher precedence than OS env); (4) rollback-to-old-image then forward misses revocation.
**How to apply:** re-check these before trusting BE-385 closed; same "echoed location in exception" pattern may exist in other key loaders. See [[project_recurring_antipatterns]].
