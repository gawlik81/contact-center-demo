# Test Suite Expert Memory

- [Project test conventions](project-test-conventions.md) — patterns, helpers, test structure established in this codebase
- [Frontend test fixes](frontend-test-fixes.md) — bugs found and fixed in existing frontend tests
- [Backend test patterns](backend-test-patterns.md) — Mockito/JUnit5 patterns specific to this project
- [Contact Center Race Condition Pattern](race_condition_webhook_pattern.md) — Wzorzec testu race condition: hangup handler vs conference-end webhook, conditional UPDATE przez JdbcTemplate mock
- [BE-250 pg_locks await pattern](be250-pg-locks-await-pattern.md) — Awaitility + pg_locks instead of sleep for lock-wait tests
- [Golden JSON tests (BE-277)](golden-json-tests.md) — contract tests for WS/Redis/REST JSON; which mapper each path uses, pitfalls
- [Full-context E2E and DB roles](full-context-e2e-db-roles.md) — RLS-role failures that are not feature bugs, per-test BYPASSRLS toggle
- [ElevenLabs PoC eval kit (BE-310)](elevenlabs-poc-eval-kit.md) — cost is credits not USD, latency API caveats, script/test layout
- [Voicebot multi-tenant E2E traps](voicebot-multi-tenant-e2e.md) — mock hides @Version auto-flush bug, Redis outage switch, log-leak search
