---
name: be330-connection-test-review
description: BE-330 voicebot "test connection" review 2026-12-10, approved 5/5; open low items and a Jackson 3 asInt() fact
metadata:
  type: project
---

BE-330 approved (2026-12-10), no blockers. Open LOW: unbounded `BodyHandlers.ofString` in ElevenLabsClient; `asInt()` overflow in ElevenLabsConnectionProbe; PUT accepts any non-space `agentId`; PUT can change region keeping the stored key.

**Why:** carry-over items for FE-194 and later voicebot tickets.
**How to apply:** verify against code before re-flagging. Reusable fact: Jackson 3 `JsonNode.asInt()` without a default throws `JsonNodeException` for out-of-range integers (verified by execution), so watch for it outside try blocks.
