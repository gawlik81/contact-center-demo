---
name: project-be240-cleanup-voice-snapshot
description: BE-240 porządki po BE-230 - VoiceLoadSnapshot (cache filtra S7 na przebieg), routeContact bez @Transactional, test wyścigu pod rolą bez BYPASSRLS, EXPLAIN sondy contact
metadata:
  type: project
---

`VoiceLoadSnapshot` (domain.routing) memoizuje werdykt "agent zajęty głosowo" per agent w obrębie jednego przebiegu (`runRetryPass`) lub jednego `routeContact`; niesiony w `RoutingRequest.voiceLoadSnapshot` (nullable, `withVoiceLoadSnapshot`). Sonda pyta tylko o agentów jeszcze nieznanych; `markBusy` po przydziale PHONE.

**Why:** NF4 z CR BE-230 - jedno zapytanie na `findBestAgent` = N zapytań na przebieg.
**How to apply:** nowe wywołania silnika w pętli przebiegu muszą przekazywać ten sam snapshot; publiczne `routeContact` tworzy własny. Prywatny przeciążony `routeContact(..., snapshot)` omija ewentualne spy na publicznej metodzie.

EXPLAIN sondy `contact` (35 partycji): brak `started_at` => każda partycja odwiedzona (indeks częściowy V151), planowanie ~13 ms >> wykonanie <1 ms; zawężenie po started_at NIE wdrożone (otwarty kontakt dowolnego wieku = obciążenie; zawężenie przełącza planner na (tenant_id, started_at) zamiast indeksu częściowego).
