---
name: be340-dynamic-variables
description: BE-340 zmienne dynamiczne register-call (ivr_*, bot_*); zachowanie ElevenLabs dla pustych wartosci niezweryfikowane
metadata:
  type: project
---

`BotDynamicVariables` (domain.ivr) buduje ivr_*/bot_*; `NO_DATA_VALUE=""` to jedno miejsce do zmiany na "brak".
Dane poprzednich sesji bota zyja w `IvrSessionData.bot_memory` (bot_* sa czyszczone przy nowej sesji).

**Why:** dokumentacja ElevenLabs (2026-12-12) nie opisuje pustej/brakujacej/nieuzytej zmiennej; potrzebna probna rozmowa wlasciciela.

**How to apply:** logujac zmienne IVR uzywaj `isConfidential` z IvrEngineServiceImpl.

Otwarte (sprzed BE-340): niepuste `ContactQueuedMessage.ivrVariables` psuje konwersje w `RabbitToWebSocketRelay` (`Map<String,String>`), body trafia do logow (DeadLetterConsumer, recoverer). Poufnosc nazw: `BotDynamicVariables.confidentialNames` (statyczne domkniecie po SET).

Pelny `mvn verify` trwa ok. 15 min: uruchamiaj w tle z logiem do pliku, bez `timeout`.
