---
name: be273-be199-review
description: "BE-273 422 body validation + BE-199 EML audit reviewed 2026-12-17 (4.5/5); open: RECORDING_URL_REQUESTED still stores EML presigned URL in audit_log"
metadata:
  type: project
---

BE-273/BE-199 reviewed 2026-12-17: approved, no must-fix.

Open (pre-existing): `getRecordingUrl` serves `.eml` for EMAIL contacts and its `@Audited` serializes the presigned URL into audit_log (accepted in BE-142).

**Why:** BE-199's "no URL in audit" guarantee covers only EMAIL_EML_DOWNLOADED.
**How to apply:** in audit/GDPR reviews suggest `detailParams` there; verify it is still open first.
