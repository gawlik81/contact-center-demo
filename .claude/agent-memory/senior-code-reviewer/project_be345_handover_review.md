---
name: be345-handover-review
description: BE-345 IVR/bot handover data review (2026-12-13) - 4/5; open pre-existing gaps (contact_event not anonymized, PATCH agentId self-assign, Art.15 export)
metadata:
  type: project
---

BE-345 (V158 contact_handover_data) reviewed 2026-12-13: 4/5, approve.

Open, not caused by the ticket: `anonymize_customer` never touches `contact_event` (VOICEBOT metadata survives Art. 17); AGENT can PATCH `agentId`=self on unassigned contacts; Art. 15 export omits the new table.

**Why:** these defeat per-agent access rules and GDPR scope of later features.
**How to apply:** check whether tickets exist before re-flagging; when reviewing a new `anonymize_customer` redefinition, script-diff the function body against the latest previous one.
