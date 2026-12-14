---
name: be341-abandonment-source
description: Skad bierze sie "porzucony" (contact.status) i regula BE-341 po rozlaczeniu w IVR po bocie
metadata:
  type: project
---

"Porzucony" = `contact.status='ABANDONED'`, liczony przy zapisie. Raporty Java i KPI supervisora nie licza porzucen; ClickHouse liczy po statusie z CDC. Nie zapisuj ABANDONED z zamiarem pozniejszej poprawki (MV w CH).

BE-341: po wyjsciu `next` rozlaczenie w IVR daje COMPLETED (`ContactService#completeIfHandledByBot`), na podstawie `outcome` najnowszego etapu VOICEBOT w `contact_event`, bez migracji.

**Why:** decyzja wlasciciela 2026-12-11; sesja IVR w Redis ma TTL, status Twilio bywa spozniony.
**How to apply:** nowy punkt zapisu ABANDONED dla rozlaczenia rozmowcy w IVR musi najpierw wolac te metode; kazda sesja bota musi miec etap z `outcome`.
