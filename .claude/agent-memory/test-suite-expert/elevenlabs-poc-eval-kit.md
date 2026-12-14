---
name: elevenlabs-poc-eval-kit
description: BE-310 evaluation kit facts (ElevenLabs API cost units, latency metrics, script layout) to reuse when the report is written
metadata:
  type: project
---

BE-310 kit lives in `documentation/elevenlabs/poc-*` and `scripts/poc-eval/` (stdlib Python, `python3 -m unittest discover -s scripts/poc-eval/tests`).

- Our `contact_event` VOICEBOT metadata `cost` is ElevenLabs **credits (integer), not USD**; USD comes from API `metadata.cost_fiat`. The epic's USD thresholds need that conversion.
- ElevenLabs GET conversation has per-turn `conversation_turn_metrics.metrics` (free-form key map, server-side stage timings only); key names are not in the OpenAPI, so confirm on a pilot call. End-to-end latency must come from recordings.
- Test convention: resolve default network callables at call time (a default arg bound to `urllib.request.urlopen` made a mock ineffective and a test hit the real API once with a fake key).
