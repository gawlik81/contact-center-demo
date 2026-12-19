---
name: project-be386-review
description: BE-386 telephony webhook secret guard + MinIO S3_* docs review, 4/5 (2026-12-18)
metadata:
  type: project
---
BE-386 reviewed 2026-12-18, 4/5. Open: no controller test for 401 paths (AC), S3_PUBLIC_ENDPOINT missing from DEPLOYMENT §8 template, MinIO root rotation claim likely wrong (_OLD env vars, not mc admin user), MessageDigest.isEqual leaks length, guard trims but controller does not. Overlaps with fix/jwt-default-key (be385) in DEPLOYMENT.md and docker-compose.local-demo.yml (same anchors).
