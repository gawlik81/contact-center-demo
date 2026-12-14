---
name: project-epic34-elevenlabs-poc
description: EPIC-34 PoC voicebota ElevenLabs (BE-301..310, FE-190, bez DB), założony 2026-12-07; bramka go/no-go BE-301; pułapki z weryfikacji kodu
metadata:
  type: project
---

EPIC-34 rozpisany 2026-12-07 na prośbę właściciela ("rozpisz PoC voicebota na zadania"): BE-301..BE-310 + FE-190, bez ticketów DB, wszystko ⬜, niezacommitowane. PROGRESS.md NIE zaktualizowany. Następne wolne: BE-311, FE-191.

**Why:** BE-301 (przekierowanie strumienia ElevenLabs do konferencji) to bramka go/no-go; progi sukcesu w nagłówku epiku to PROPOZYCJE, nie decyzje właściciela.

**How to apply:** `ContactQueuedMessage.ivrVariables` nie miał konsumenta (analiza w documentation/elevenlabs zakładała inaczej); nie zakładać, że przenosi kontekst. `/api/webhooks/**` jest już publiczny. `.env.local-demo` jest śledzony w git, więc nie na sekrety.
