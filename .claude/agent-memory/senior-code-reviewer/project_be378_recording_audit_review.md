---
name: be378-recording-audit-review
description: BE-378 review (2026-12-18) 5/5; open pre-existing log leaks of S3 keys and Twilio recording URLs
metadata:
  type: project
---
BE-378 (RECORDING_URL_REQUESTED / RECORDING_ACCESS store only contactId) approved 5/5.

Open, pre-existing, outside the ticket: S3 key logged at INFO in RecordingServiceImpl.generatePresignedUrlForKey; Twilio recordingUrl logged in IvrEngineServiceImpl VOICEBOT callback; old audit rows keep presignedUrl/fileName (not in AuditPiiKeys, so anonymisation skips them).

**Why:** the ticket covered audit_log only.
**How to apply:** verify against current code before re-raising. When reviewing @Audited methods returning Optional<String>: serialization falls back to an error stub, so the value was never stored.
