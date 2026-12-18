---
name: be183-capacity-metrics-review
description: BE-183 Prometheus/capacity metrics review 4/5 (2026-12-18), open scrape-port slowloris, RLS auth failure on non-BYPASSRLS roles
metadata:
  type: project
---

BE-183 reviewed 4/5 (2026-12-18, branch feature/capacity-metrics). Open: slow client blocks the 2-thread JDK HttpServer scrape port (proven by execution); taskScheduler overdue gauge untested because FullApplicationContextStartupTest mocks the `taskScheduler` bean; 2 alert rules from 04-backend §4.6 not ported.

**Why:** carry to BE-184/BE-194 and any follow-up.
**How to apply:** do not trust FullApplicationContextStartupTest for anything about `taskScheduler`. Pre-existing: under a DB role without superuser/BYPASSRLS auth fails (V123 `''::uuid`, AppUserRepository sets no GUC); DEPLOYMENT.md §18.1 `cc_app` recipe is affected, compose is not. See [[rls-inconsistency-v069]].
