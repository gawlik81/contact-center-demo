---
name: epic36-mobile-tickets
description: EPIC-36 (mobilna aplikacja agenta) rozpisany 2026-12-12 - numeracja, TASKS-MOBILE.md, pilne tickety MFA, luki planu
metadata:
  type: project
---

EPIC-36 rozpisany 2026-12-12: DB-124..128, BE-347..372, FE-200..203, MOB-001..020 (nowy plik TASKS-MOBILE.md). Wolne: DB-129, BE-368, FE-202, MOB-021. Tabela fal w EPIC-36-PLAN.md §17.
Pilne poza falami: DB-124 + BE-347 + FE-200 (MFA nieegzekwowane na serwerze, a web pomija krok TOTP przez niezgodny kontrakt).

**Why:** aplikacja mobilna powiększa powierzchnię ataku; plan wymaga spike W0 przed doprecyzowaniem W2/W4.
**How to apply:** po spike (MOB-003) przejrzeć tickety W2/W4; założenia z §14 planu są w ticketach oznaczone jako niepotwierdzone.
