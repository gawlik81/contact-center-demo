---
name: project-be235-be381
description: BE-235 zamknięte 2026-12-17 (temat /queue), nowy BE-381; BE-378..380 zajęte na innych gałęziach
metadata:
  type: project
---

2026-12-17: BE-235 ✅ (QUEUE_UPDATE jedną publikacją na `/topic/tenant/{id}/queue`, `/agents` tylko SUPERVISOR/ADMIN bez producenta). Nowy BE-381 (zawężenie listy kolejki agenta + usunięcie `/agents` wydanie później). BE-378..BE-380 istnieją na innych gałęziach — nie zakładać ich ponownie. Liczniki BE 287/2/90/3=382, RAZEM 705.

**Why:** równoległe gałęzie przydzielają numery; premisa BE-235 (statusy kolegów na `/agents`) była błędna.

**How to apply:** nowy BE od BE-382 po sprawdzeniu innych gałęzi; opisy ticketów o zdarzeniach WS weryfikować w kodzie publikującym.
