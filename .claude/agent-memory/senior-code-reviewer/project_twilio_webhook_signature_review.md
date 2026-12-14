---
name: twilio-webhook-signature-review
description: Review of fix/twilio-webhook-tenant-signature (2026-12-07), 4/5, open items on CallSid validation, Redis fail-closed, per-tenant URL, global-credential fallback
metadata:
  type: project
---

Reviewed uncommitted 2026-12-07, 4/5, no blockers; details in CR-BACKEND.md (S1-S8).

**Why:** a tenant ADMIN can save any Twilio authToken, so every tenant ADMIN can sign webhooks for its own tenant.

**How to apply:** on re-review check S1 (CallSid format; UUID resolves via contact-session-index), S2 (Redis failure rejects global-signed /voice), S3 (per-tenant callback URL), S4 (BYOT conference recording uses global client). Separate pre-existing issue: TelephonyWebhookController default secret `dev-secret`.

JDK 25 fact verified by execution: `HttpRequest.timeout` does not cover the response body.
