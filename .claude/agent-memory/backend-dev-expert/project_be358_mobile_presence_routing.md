---
name: project_be358_mobile_presence_routing
description: BE-358 obecnosc i routing agenta MOBILE: limit ciszy per tenant, AgentChannelEligibility, heartbeat, sweeper bez TenantContext
metadata:
  type: project
---

Obecnosc MOBILE = live device (findMobileAgentStates, SQL) + last_seen_at mlodsze niz tenant.mobile_presence_max_silence_minutes (V175, 15-1440, def 480). Sweeper pyta tylko o agentow bez WS, per tenant, batch, bez TenantContext (serwis ustawia RLS z argumentu); blad odczytu = tenant pominiety. BUSY zostaje przy regule BE-210 (BE-359 zajmie sie serwerowym BUSY).

**Why:** decyzje wlasciciela 2026-12-28: Q-13 limit per tenant, Q-12 MOBILE bez EMAIL/SOCIAL (nawet z otwartym webem).

**How to apply:** polityka kanalu w jednym miejscu `AgentChannelEligibility.canTake` (domain/routing), memoizowana w VoiceLoadSnapshot (1 zapytanie na przebieg). Heartbeat: `POST /api/agent/me/mobile-devices/{installationId}/heartbeat` (204, throttling 60 s w SQL, 403 MOBILE_DEVICE_NOT_ACTIVE). Pulapka SQL: `CAST(:now AS timestamptz) - make_interval(...)` (bez rzutowania param = interval), konkatenacja text blockow wymaga pustej linii przed WHERE. Zob. [[project_be357_ring_no_answer]] dla konwencji PATCH tenant.
