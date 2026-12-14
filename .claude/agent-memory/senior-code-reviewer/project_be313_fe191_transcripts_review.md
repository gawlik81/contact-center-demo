---
name: be313-fe191-transcripts-review
description: BE-313/FE-191 transcript read review (2026-12-08, both 4/5); pre-existing holes around the OD-1 agent restriction
metadata:
  type: project
---

BE-313 / FE-191 reviewed 2026-12-08, both 4/5, no blockers. Owner decision OD-1: AGENT reads transcripts only of contacts assigned to them.

**Why:** two older paths defeat OD-1 (found by reading code, not executed): `POST /api/contacts/{id}/ai-summary` has no ownership check, and `PATCH /api/contacts/{id}` lets an AGENT set `agentId` on an unowned contact.

**How to apply:** when reviewing anything exposing contact content (transcript, summary, recording), check ownership on every sibling path; verify whether these two were closed before relying on OD-1.
