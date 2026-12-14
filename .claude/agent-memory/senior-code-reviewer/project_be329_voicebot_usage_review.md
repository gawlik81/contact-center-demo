---
name: be329-voicebot-usage-review
description: BE-329 usage endpoint review (2026-12-10) 4/5; /actuator/** is only authenticated(), so platform metrics leak to any tenant user
metadata:
  type: project
---

BE-329 (voicebot usage endpoint + gauge) reviewed 2026-12-10: 4/5, approve with fixes. Open: actuator restriction, single-flight test.

**Why:** `SecurityConfig` has `/actuator/**` only `.authenticated()`; base yml also exposes `env` and `loggers` (pre-existing).
**How to apply:** on every new platform-wide metric or actuator exposure, check whether any tenant user can read it. Verify the rule still exists before flagging.
