---
name: project-ivr-customer-variables-review
description: IVR variable dictionary and customer_* variables review (2026-12-17) - open items on PII egress and FE/BE prompt mismatch
metadata:
  type: project
---

Reviewed 2026-12-17 (uncommitted then). Open: customer_* allowed in `bot_input_variables` (PII to ElevenLabs);
caller-ID based lookup read out by TTS; ASR_NLU prompt FE/i18n still says no substitution; pre-existing
`session.contactId` set only after the entry chain; `voicebot_transcript` not sensitive.

**Why:** need a product decision or fix; re-check before trusting them as closed.
**How to apply:** on any IVR variable or VOICEBOT change, check the egress paths: ContactQueuedMessage,
BotDynamicVariables, BotHandoverData, logs. Migrations live in `backend/src/main/resources/db/migration` (not under app/).
