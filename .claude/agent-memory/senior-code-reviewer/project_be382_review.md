---
name: be382-encryption-keys-guard-review
description: BE-382 review (2026-12-18) 4/5 approve; open Lows on runbook hash step, grep check, EmailEncryptionServiceImpl logging key
metadata:
  type: project
---

BE-382 (prod guard for e-mail/social keys) reviewed uncommitted on 2026-12-18: 4/5, approve. Open Lows: `EmailEncryptionServiceImpl.hexToBytes` puts the whole key into its exception; DEPLOYMENT pre-start grep misses absent variables; social SHA-256 conversion should hash the container's env value. No canary for these two keys.

**Why:** follow-ups may or may not land before commit.
**How to apply:** verify in code before repeating; see [[be375-mfa-secret-encryption-review]].
