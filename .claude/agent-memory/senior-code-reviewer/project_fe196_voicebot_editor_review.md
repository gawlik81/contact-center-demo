---
name: project-fe196-voicebot-editor-review
description: FE-196 IVR editor VOICEBOT review 4/5; ASR_NLU empty escalate "" bug in IvrEngineServiceImpl; after-bot dead ends queue the caller
metadata:
  type: project
---

FE-196 reviewed 2026-12-12: 4/5, details in CR-FRONTEND.md.

Follow-up 2026-12-12: BE-342 (`hasTarget`) and the warning fix re-reviewed, 5/5, nothing open.

**Why:** after a bot, only an explicit HANGUP loses the caller (OD-21); other dead ends queue. **How to apply:** check this before accepting any editor/graph warning about "no queue".
