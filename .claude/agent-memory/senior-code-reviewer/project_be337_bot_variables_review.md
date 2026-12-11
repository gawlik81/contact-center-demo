---
name: be337-bot-variables-review
description: BE-337 bot_* IVR variables review (2026-12-11), 4/5 approve; open LOW items to re-check in BE-338/339
metadata:
  type: project
---

BE-337 reviewed uncommitted on 2026-12-11: 4/5, approve. Open LOWs: markRequested before saveBotData (race with stream-end), IF log leaks value via constant cmp/result, retry escalate overwrites bot data, 20-entry cap before declared-key filter.

**Why:** BE-338/339 add more data writers for the same Redis key and more bot sessions per call.
**How to apply:** when reviewing BE-338/339, check bot-data merge/clear between sessions and that new variables go through setBotDataVariable.
