---
name: be330-voicebot-connection-test
description: BE-330 test polaczenia voicebota - decyzje o regionie, 429, sonda ElevenLabs; testy JSON a non_null
metadata:
  type: project
---

POST /api/supervisor/voicebot-config/test (2026-12-10, EPIC-35). Kontrakt w sekcji BE-330 w TASKS-BACKEND.md.

**Why:** zapisany klucz jest zwiazany z regionem konta, wiec nie wolno go wysylac do innego regionu; opis ticketu (zawsze 200) i kryterium (limit = 429) byly sprzeczne, przyjeto 429 tylko dla wlasnego limitu.

**How to apply:** DTO z jawnymi null wymaga @JsonInclude(ALWAYS) (globalnie non_null). Walidacja PUT dopuszcza agentId ze znakami `/?` - kazde nowe uzycie agentId w sciezce URL musi miec wlasna biala liste.
