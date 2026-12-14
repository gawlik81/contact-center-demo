---
name: be345-handover-data
description: BE-345 - IVR/bot data for the consultant (contact_handover_data, V158), capture points, access rule, open GDPR gaps
metadata:
  type: project
---

Owner decision 2026-12-13: the consultant sees only variables declared on VOICEBOT nodes of the tree plus bot_reason and bot_summary; no other IVR variables, ever.

**Why:** IVR session may hold anything typed on the keypad (PIN).

Retention (owner decision 2026-12-13): category TRANSCRIPTS by captured_at (purge + eligibility; V159 index). V158 is applied on the local demo DB: never edit it.

**How to apply:** new capture paths go through BotHandoverData.collect. Capture must never break a call. Deletion is an AFTER DELETE trigger on contact (contact is partitioned, no FK) plus anonymize_customer (V158 redefines the V146 body; future redefinitions must start from V158).

Open gaps noticed (not in scope): export_customer_data does not include the table; anonymize_customer does not clean VOICEBOT stage metadata in contact_event; consult-transfer target agent is not contact.agent_id so gets 403.
