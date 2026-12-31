# TASKS-MOBILE.md
# Contact Center SaaS – Zadania deweloperskie: aplikacja mobilna agenta (React Native / Expo; v1 = Android)

**Data:** 2026-12-12
**Zakres v1: tylko Android** (decyzja właściciela 2026-12-20); iOS odłożony — `EPIC-36-PLAN.md` §18. Tickety zawężone do Androida: MOB-001, 002, 003, 005, 010, 011, 013, 014, 018, 019, 020. Żaden ticket aplikacji nie został odłożony w całości.  
**2026-12-22:** spike W0 zrobiony na jednym telefonie (Samsung Galaxy S24, Android 17): MOB-001 i MOB-002 ✅; bramka MOB-003 otwarta (drugi telefon). Z wniosków spike'u nowe tickety MOB-021…MOB-025 (wyniki i decyzje: `EPIC-36-PLAN.md` §19, ADR-23, ADR-24).  
**2026-12-23:** właściciel zaliczył bramkę MOB-003 **warunkowo** (status 🔧): prace backendowe i bazodanowe (W1–W2) mogą ruszać, a test na drugim telefonie przeniesiono do nowego ticketu MOB-026, który musi być ✅ **przed startem W3** (MOB-004 i dalsze). Uzasadnienie i ryzyko resztkowe: `EPIC-36-PLAN.md` §19.6.  
**2026-12-24:** MOB-026 ✅ (test na Xiaomi Redmi Note 14 Pro+ 5G, HyperOS 3.0, Android 16: telefon dzwoni we wszystkich stanach poza „Wymuś zatrzymanie”, zgodnie z Androidem); właściciel zdecydował **GO dla W3**; bramka MOB-003 ✅ w pełni zaliczona; MOB-004 odblokowany. Wyniki: `EPIC-36-PLAN.md` §19.7. Z obserwacji nowy ticket MOB-027 (wskazówka o głośności dzwonka) oraz dopiski w MOB-011, MOB-014, MOB-021, MOB-022, MOB-023, MOB-025 i w BE-355, BE-356, BE-358, BE-400.  
**2026-12-24:** MOB-004 ✅ (szkielet `mobile/`: Expo 58.1.5 / React Native 0.88.2, warianty dev/staging/prod, i18n, klient API, `VoiceClient` z mockiem; start sprawdzony na telefonie przez USB przeciw lokalnemu demo, Samsung Galaxy S24). Decyzje właściciela: kryterium uruchomienia na telefonie z lokalnym demo zamiast emulatora przeciw staging (emulator → MOB-005), Expo 58 zamiast 57, nazwa „KMN Agent”, czcionka Geist od MOB-006. Odblokowane: MOB-005, MOB-006, MOB-021, MOB-024. Dopiski z code review w MOB-005, MOB-006, MOB-010; opis stosu i bramka SDK: `EPIC-36-PLAN.md` §6.1 i §19.8.  
**2026-12-24:** MOB-005 ✅ (CI dla `mobile/`: filtr ścieżek, lint/typy/testy, debug APK arm64+x86_64, start na emulatorze, bramka `Mobile (gate)`; ręczny workflow `mobile-release` z podpisem z sekretów albo plikiem oznaczonym jako testowy); pierwszy przebieg CI na PR #163 w całości zielony (APK 99 MB z arm64-v8a i x86_64 zbudowany w ok. 9 min, start na emulatorze API 35 w ok. 2 min, bramka `Mobile (gate)` zielona). Zostaje jedno sprawdzenie po merge: pierwsze ręczne uruchomienie `mobile-release` (kryterium build release, próba w MOB-020). Decyzje właściciela: prawdziwy klucz upload dopiero w MOB-020 (na razie build testowy), start emulatora przy każdym PR zmieniającym `mobile/**`, bez filtra ścieżek na jobach Backend i Frontend. Nowy ticket MOB-028 (podbicie akcji GitHub i dependabot). Dopiski w MOB-010 i MOB-020.  
**2026-12-24:** MOB-006 ✅ (logowanie, wybór organizacji, MFA, wymuszona zmiana hasła i bezpieczna sesja w `mobile/`; test na telefonie przez USB przeciw lokalnemu demo, Samsung Galaxy S24; NIE sprawdzone na telefonie: kod MFA, wymuszona zmiana hasła i wybór z dwiema organizacjami — pokryte tylko testami Jest, bo lokalne demo nie ma takich danych i właściciel wybrał zakres podstawowy). Kryterium „tenant bez flagi `mobile_app_enabled` dostaje komunikat” NIE jest spełnione i przechodzi do MOB-010 (wymaga BE-407). Z przeglądu nowe tickety backendowe BE-406 (okno tolerancji przy rotacji refresh) i BE-407 (kody 403 przy rejestracji urządzenia + `mobileAppEnabled` przy wyborze organizacji), oba przed MOB-010; MOB-010 przejmuje też kolejkę ponowień `/logout` i test 30-dniowej sesji. Odblokowane: MOB-007, MOB-008. Decyzje właściciela: bez FLAG_SECURE / MDM / biometrii, MFA nieobowiązkowe na mobile, logo w MOB-006, wylogowanie offline w v1 przyjęte (lokalne czyszczenie + jedna próba `/logout`).  
**2026-12-25:** MOB-007 ✅ (status agenta i zdarzenia na żywo: STOMP `/ws-native`, dolna nawigacja Status / Klienci / Konto, NetInfo; test na telefonie Samsung Galaxy S24 z webowym dashboardem supervisora; code review APPROVE 4,5/5; Jest 413 testów). Z testu: do czasu BE-358 serwer przełącza agenta na `OFFLINE` krótko po zejściu aplikacji w tło (BE-358 przejmuje odświeżanie `last_seen_at` i obecność bez WS oraz sprawdzenie origin handshake WS). Decyzje właściciela: bez automatycznego „Dostępny” do MOB-010, ręcznie tylko Dostępny / Przerwa / Offline, NetInfo już teraz. Zależność od MOB-007 spełniona dla MOB-009, MOB-010, MOB-023 i MOB-025 (MOB-010 czeka jeszcze na BE-406 i BE-407).  
**2026-12-25:** MOB-008 ✅ (wyszukiwanie klienta i karta klienta z historią kontaktów: debounce 300 ms, historia stronicowana po 20, dane tylko w pamięci i czyszczone przy końcu sesji; test na telefonie Samsung Galaxy S24, klient z 456 kontaktami; code review APPROVE 4,5/5 po re-review; Jest 502 testy na połączonej gałęzi z MOB-007). Z przeglądu sześć nowych ticketów backendowych BE-408…BE-413 (zatwierdzone przez właściciela), wszystkie przed MOB-013; zależność MOB-013 i MOB-017 od MOB-008 spełniona. Otwarte na później (Low): odczyt statusu wyszukiwania przez TalkBack (N1).  
**2026-12-26:** MOB-009 ✅ (dyspozycja po rozmowie i odtworzenie zaległej po restarcie: lista zaległych z `GET /api/agent/me/active-contacts` odświeżana po logowaniu, przywróceniu sesji, ponownym połączeniu STOMP, powrocie na pierwszy plan i ok. 1,5 s po `CALL_HANGUP` / zmianie statusu na „Po rozmowie”; formularz `/acw/[id]` z dyspozycją, notatką i opcjonalnym oddzwonieniem z natywnym pickerem Androida, nowa zależność natywna `@react-native-community/datetimepicker` 9.2.1; zapis: sprawdzenie `GET /api/contacts/{id}/related`, `POST /callback` tylko gdy brak oddzwonienia, potem `PATCH /disposition`; commit eb5bdeeb na develop 99197d56, niewypchnięty; code review 4/5, po poprawkach re-review 4,5/5 APPROVE; Jest 565 testów w 36 zestawach, ESLint, typecheck i Prettier czyste; test na telefonie Samsung Galaxy S24). Decyzje właściciela 2026-12-25/26: Przerwa po zapisie przechodzi do MOB-010 (teraz „Przerwa” tylko z „Po rozmowie”); natywny picker Androida; `/related` sprawdzane przed każdym `POST /callback`, anulowane i nieudane pomijane; różnice względem web (notatka oddzwonienia, schowek) bez zmian; test błędu sieci przy zapisie na telefonie pominięty (pokrywają go testy jednostkowe). NIE sprawdzone na telefonie: przejście „Po rozmowie” → „Przerwa” (agent był już Offline, bo wylogowanie sesji ustawiło OFFLINE przed zapisem; pokryte testami na prawdziwym `AgentStatusStore`, do potwierdzenia przy teście MOB-010), TalkBack, skala czcionki 1,3, wylogowanie z otwartym pickerem (testy). Zależność MOB-018 od MOB-009 spełniona.  
**2026-12-27:** MOB-010 ✅ (`VoiceClient` w `mobile/`: `@twilio/voice-react-native-sdk` 1.9.0 na Expo 58 / RN 0.88 / New Architecture, rejestracja urządzenia (`PUT`), token Voice i `voice.register`, przejęcie kanału „Odbieraj na tym urządzeniu”, automatyczny status „Dostępny”, świadome wylogowanie i kolejka unieważnień po wylogowaniu offline; gałąź `feature/epic36-mobile-voice-client`, commit w PR; code review 4/5 → re-review 4,5/5 → re-review 2 4,5/5 bez must-fix; Jest 709 testów w 42 zestawach, ESLint, typecheck i Prettier czyste; test na telefonie Samsung Galaxy S24). Trzy kryteria dotyczące dzwonienia (podzbiór MOB-026 na S24 i Redmi, SIP 480 po wylogowaniu, brak dzwonienia po zdalnym unieważnieniu urządzenia lub zmianie klucza JWT) przeniesione do MOB-011, bo wymagają ring-first po stronie backendu (BE-355…BE-358). Szczegóły: sekcja „Wynik” w MOB-010.  
**2026-12-28:** MOB-029 ✅ (aplikacja: `PresenceHeartbeat` wysyła `POST /api/agent/me/mobile-devices/{installationId}/heartbeat` przy każdym powrocie na pierwszy plan i co 5 min na pierwszym planie; 403 `MOBILE_DEVICE_NOT_ACTIVE` → ponowna rejestracja i jedna ponowna próba; gałąź `feature/epic36-mobile-heartbeat`; code review 4/5; Jest 753 testy w 43 zestawach, lint, typecheck i Prettier czyste; test ręczny na telefonie przeniesiony do MOB-011). Zob. MOB-029 „Wynik”.  
**2026-12-28:** BE-359 ✅ (backend: serwerowe `BUSY`/`AFTER_CONTACT` dla agenta mobilnego po rozmowie na telefonie i automatyczny powrót na `AVAILABLE` po `tenant.mobile_after_contact_seconds`, domyślnie 30 s, 0–600 s; migracja V176 = DB-135 ✅; wpływ na MOB-011: ekran po rozmowie i zdarzenia statusu, zob. jego kryteria). Zob. BE-359 „Wynik”.  
**2026-12-28:** BE-358 ✅ (backend: obecność agenta mobilnego bez WebSocketu, limit ciszy per tenant domyślnie 8 h, endpoint `POST /api/agent/me/mobile-devices/{installationId}/heartbeat`, routing głosu tylko do osiągalnego urządzenia; migracja V175 = DB-134 ✅). Nowy ticket MOB-029 (aplikacja woła heartbeat przy powrocie na pierwszy plan), przed MOB-011; MOB-011 zależy od BE-358 ✅ i MOB-029. Zob. BE-358 „Wynik”.  
**2026-12-31:** FE-226 ✅ (web i backend: „Odrzuć” na nieaktualnej kopii nie rozłącza odebranej rozmowy). Nowy ticket MOB-030 (sygnał „odbieram” z aplikacji), zatwierdzony przez właściciela, po MOB-011.  
**Plan:** `EPIC-36-PLAN.md` · **Architektura:** `ARCHITECTURE.md` §12 · **PRD:** §5.7  
**Start realizacji:** reszta epica po zakończeniu EPIC-35 (decyzja właściciela 2026-12-12). **2026-12-20:** właściciel zezwolił na start części przygotowawczej: BE-363, BE-370, BE-371 (✅ na `feature/epic36-mobile-prep`; od nich zależą MOB-008, MOB-017 i MOB-018). Stan ticketów zgodny z `develop` f12c0010; MFA (DB-124, BE-347, FE-200) i BE-361 są zrobione.

## Konwencje

- Prefiks ID: `MOB-`; priorytety i złożoność jak w pozostałych plikach TASKS-*.md.
- Kod w `mobile/` (własny lockfile); commitlint scope `mobile`.
- Tickety DB / BE / FE (web) tego epica są w odpowiednich plikach TASKS-*.md.

## Indeks

| Fala | Tickety |
|---|---|
| W0 | MOB-001, MOB-002, MOB-003 (✅ 2026-12-24; warunkowo od 2026-12-23), MOB-026 (✅ 2026-12-24) |
| W1 | — |
| W2 | — |
| W3 | MOB-004 (✅ 2026-12-24), MOB-005 (✅ 2026-12-24; po merge zostaje ręczny przebieg `mobile-release`), MOB-006 (✅ 2026-12-24), MOB-007 (✅ 2026-12-25), MOB-008 (✅ 2026-12-25), MOB-009 (✅ 2026-12-26), MOB-028 (Could Have, po MOB-005) |
| W4 | BE-406 ✅, BE-407 ✅, BE-414 ✅ (backend, przed MOB-010), BE-408…BE-413 (backend, przed MOB-013), MOB-010 (✅ 2026-12-27), MOB-029 (✅ 2026-12-28, przed MOB-011), MOB-011, MOB-012, MOB-013, MOB-014, MOB-021, MOB-022, MOB-023, MOB-024, MOB-025, MOB-027, MOB-030 |
| W5 | MOB-015, MOB-016 |
| W6 | MOB-017 |
| W7 | MOB-018, MOB-019, MOB-020 |

**Ukończone 12/30** (MOB-001, MOB-002 ✅ 2026-12-22; MOB-003, MOB-026, MOB-004, MOB-005, MOB-006 ✅ 2026-12-24; MOB-007, MOB-008 ✅ 2026-12-25; MOB-009 ✅ 2026-12-26; MOB-010 ✅ 2026-12-27; MOB-029 ✅ 2026-12-28); pozostałe 18 ⬜ (w tym nowe MOB-027, MOB-028, MOB-030)

## EPIC-36 – Mobilna aplikacja agenta

### MOB-001 – SPIKE: minimalna aplikacja Expo + Twilio Voice SDK, dev build na Androida

**Typ:** Spike
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** brak
**Status:** ✅ Zrealizowane (2026-12-22 na Samsung Galaxy S24, Android 17; drugi telefon — Xiaomi Redmi Note 14 Pro+ 5G, HyperOS 3.0, Android 16 — 2026-12-24 w MOB-026); `voice.unregister` sprawdzone 2026-12-22
**Blokuje:** BE-349, MOB-002
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W0
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** Tylko Android (iOS: plan §18). Kod jednorazowy (osobny katalog lub gałąź). Expo development build, `@twilio/voice-react-native-sdk` z config pluginem (spike użył 1.8.2; produkcja: 1.9.x, ADR-16), `voice.register()`, token wystawiony ręcznie. Android budowany lokalnie na Linuksie, instalowany przez ADB na dwóch fizycznych telefonach (aktualny Android oraz telefon producenta z agresywnym oszczędzaniem baterii). Potrzebne dostawy właściciela z §11 planu (pkt 1–6).

**Założenie do potwierdzenia (§14 pyt. 14):** minimalne wersje systemów wg minimum Expo/SDK.

**Kryteria akceptacji:**
- [x] Dev build działa na telefonie z aktualnym Androidem (S24, Android 17, API 37) — wersje zapisane: Expo 57 / RN 0.86 / SDK Twilio 1.8.2, build debug bez `expo-dev-client`
- [x] Dev build działa także na telefonie innego producenta z agresywnym oszczędzaniem baterii (2026-12-24, MOB-026: Xiaomi Redmi Note 14 Pro+ 5G, HyperOS 3.0, Android 16, build `spike/mobile-voice-190` na SDK 1.9.0 + łatka; instalacja przez ADB wymaga na HyperOS opcji „Instaluj przez USB”, konta Mi i karty SIM oraz „Debugowanie USB (ustawienia zabezpieczeń)”)
- [x] `voice.register()` z poświadczeniem FCM kończy się sukcesem (S24); rozmowa testowa ma dwukierunkowe audio (po odebraniu: sygnał w obu kierunkach, mikrofon sprawdzony poziomem sygnału)
- [x] Notatka: wersje Expo/RN/SDK, kroki budowania z Linuksa, uprawnienia (mikrofon, powiadomienia, pełny ekran), napotkane ograniczenia — dostarczone lokalnie, poza repozytorium (wnioski: `EPIC-36-PLAN.md` §19); w szczególności blokada dzwonka SDK i jej łatka (ADR-24)
- [x] Sprawdzone, czy `voice.unregister` działa bez świeżego tokenu Voice (MOB-006, pkt 6) — 2026-12-22: z wygasłym tokenem SDK zgłasza sukces, ale powiązanie pusha zostaje (telefon dzwonił); ze świeżym tokenem działa (brak `ringing`, natychmiastowe `no-answer`, SIP 480). Skutki: MOB-010, ADR-22

**Testy:** Ręczne na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-002 – SPIKE: auto-akceptacja nogi wychodzącej na Androidzie, zachowanie po zerwaniu sieci, `Origin` na `/ws-native`

**Typ:** Spike
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-001, BE-349
**Status:** ✅ Zrealizowane na jednym telefonie (2026-12-22; S24, Android 17); wyniki w `EPIC-36-PLAN.md` §19; drugi telefon (pytanie 4, tabela stan × telefon) sprawdzony 2026-12-24 w MOB-026 (`EPIC-36-PLAN.md` §19.7)
**Blokuje:** MOB-003
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W0
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** Pytania z planu po zawężeniu do Androida (pytanie CallKit odłożone, plan §18): (1) czy zaproszenie nogi agenta przy wychodzącym, auto-akceptowane na pierwszym planie, nie pokazuje pełnoekranowego powiadomienia ani nie dubluje dzwonka, i czy alternatywa `voice.connect()` jest potrzebna — **ADR-20 jest ponownie przejrzany: reguła „agent inicjuje każde wychodzące” zostaje niezależnie od platformy, rozstrzygany jest tylko mechanizm** (plan §4, ADR-20); (2) co dzieje się z klientem w konferencji po zerwaniu nogi agenta (`endConferenceOnExit`, R36-09); (3) jaki nagłówek `Origin` wysyła klient STOMP React Native i czy `/ws-native` go przyjmuje; (4) pełnoekranowe powiadomienie na aktualnym Androidzie: wynik `canUseFullScreenIntent` w dev buildzie, zachowanie na ekranie blokady po zgodzie i po odmowie (R36-14), oraz zachowanie po „Wymuś zatrzymanie” i po Doze (ekran wyłączony > 30 min) na obu telefonach.

**Kryteria akceptacji:**
- [x] Decyzja zapisana dla każdego z czterech pytań, z dowodem (log / nagranie ekranu; dowody lokalnie): (1) ADR-20 zostaje, `voice.connect()` niepotrzebne, luki auto-akceptacji w JS → MOB-022; (2) klient odcięty po ok. 65 s ciszy → ADR-23, BE-399, MOB-025; (3) `Origin` = origin API, bez zmiany kodu → kryterium w BE-358; (4) pełny ekran, „Wymuś zatrzymanie”, Doze → R36-14, R36-18, MOB-023, BE-400
- [x] Jeśli `Origin` wymaga zmiany w backendzie: opisana zmiana dopisana do BE-358 (brak zmiany kodu; dopisana notatka o `WEBSOCKET_ALLOWED_ORIGINS`)
- [x] Tabela: stan aplikacji × telefon × wynik (dzwoni / opóźnienie / nie dzwoni), w tym czas od utworzenia nogi do dzwonienia — dla S24 (1,1–2,6 s)
- [ ] **Otwarte:** ta sama tabela dla telefonu innego producenta z agresywnym oszczędzaniem baterii, z łatką dzwonka i głębokim Doze

**Testy:** Ręczne na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-003 – Bramka go/no-go: wyniki spike i aktualizacja planu oraz ticketów

**Typ:** Spike / decyzja
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-348, BE-349, MOB-002
**Status:** ✅ Zaliczona w pełni 2026-12-24 (po MOB-026 ✅ i decyzji właściciela „GO dla W3”; wcześniej, 2026-12-23, zaliczona warunkowo ze statusem 🔧: backend i baza W1–W2 mogły ruszać, a start W3 wymagał dodatkowo MOB-026). Tickety zależne od MOB-003 mają w polu „Zależy od” zapis „MOB-003 ✅ (warunkowo, 2026-12-23)” — to zapis historyczny, od 2026-12-24 bramka jest zaliczona bez warunku
**Blokuje:** DB-125, DB-126, BE-356, MOB-004, MOB-011, DB-127, DB-128
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W0
**Agent:** `architecture-designer`

**Opis:** Podsumowanie W0 (tylko Android): potwierdzenie lub zmiana ADR-17, ADR-20, ADR-21; korekta ticketów W2 i W4 (§15 planu zakłada ich doprecyzowanie po spike'u). Bramka go/no-go wymaga dowodu, że telefon dzwoni przy zamkniętej aplikacji i zablokowanym ekranie na aktualnym Androidzie **oraz** na telefonie producenta z agresywnym oszczędzaniem baterii (także po Doze), z wynikiem pełnoekranowego powiadomienia (R36-14). Wynik ADR-20 po przeglądzie z MOB-002. Zmiana zakresu na iOS = osobny plan (§18). Kod spike'ów nie przechodzi do produkcji.

**Kryteria akceptacji:**
- [x] Wyniki spike'u na S24 wpisane do `EPIC-36-PLAN.md` (§19, ADR-23, ADR-24) i `ARCHITECTURE.md` §12 (2026-12-22); wyniki z drugiego telefonu uzupełnione 2026-12-24 (`EPIC-36-PLAN.md` §19.7, `ARCHITECTURE.md` §12)
- [x] **(PRZENIESIONE do MOB-026, zrobione 2026-12-24 — wyniki w `EPIC-36-PLAN.md` §19.7)** Test na drugim telefonie (innego producenta, agresywne oszczędzanie baterii), z SDK 1.9.x + łatką: powtórzone próby dzwonienia (pierwszy plan, tło, zablokowany ekran, ubity proces), dzwonek z łatką (ADR-24: dźwięk, wibracja, zatrzymanie przy odebraniu/anulowaniu), głęboki Doze, pełnoekranowe powiadomienie, „uśpione aplikacje” producenta; **ponownie sprawdzić tryby dzwonka VIBRATE/SILENT i „Nie przeszkadzać” (R7)** — na S24 testowane na 1.8.2 (ta sama klasa dzwonka), nie powtórzone na 1.9.0; wynik w tabeli stan × telefon
- [x] `voice.unregister` bez świeżego tokenu sprawdzone (2026-12-22): z wygasłym tokenem nie działa (sukces w SDK, push zostaje), ze świeżym działa; skutki w ADR-22 i MOB-010
- [x] Ocena SDK 1.9.0 i decyzja (właściciel, 2026-12-22): **SDK 1.9.x (dokładna wersja) + natywna łatka**; łatka dzwonka (ADR-24, R36-16) sprawdzona na 1.9.0 na S24 (`EPIC-36-PLAN.md` §19.5, ADR-16)
- [x] Tickety W2 i W4 przejrzane i poprawione po spike'u na S24 (ponowny przegląd po drugim telefonie zrobiony 2026-12-24 w MOB-026) (po spike'u na S24 dopisane BE-399, BE-400, FE-208, MOB-021…MOB-025 oraz zmiany BE-356, BE-357, BE-358, MOB-011, MOB-013, MOB-014, MOB-020; po drugim telefonie przejrzeć ponownie)
- [x] Zapisana decyzja właściciela: kierunkowe R36-09 (2026-12-21), DND (2026-12-22) oraz **warunkowe zaliczenie bramki (2026-12-23)** — `EPIC-36-PLAN.md` §19.6
- [x] **(PRZENIESIONE do MOB-026, zrobione 2026-12-24)** Sprzątanie: usunięta aplikacja TwiML `cc-mobile-spike` z konta deweloperskiego (założona tylko na spike; Push Credential i klucz API dla developmentu zostają)

**Testy:** Nie dotyczy (dokumentacja).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-004 – Szkielet `mobile/`: Expo, warianty środowisk, nawigacja, i18n, klient API, modele

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-003 ✅ (2026-12-24), MOB-026 ✅ (2026-12-24)
**Status:** ✅ Zrobione 2026-12-24 (założony 2026-12-12; odblokowany 2026-12-24: bramka MOB-003 i MOB-026 ✅, decyzja właściciela „GO dla W3”; gałąź `feature/epic36-mobile-skeleton`)
**Blokuje:** MOB-005, MOB-006, MOB-021, MOB-024 (zależność ✅ od 2026-12-24)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** Układ z §6.1 (własny lockfile), expo-router, warianty dev/staging/prod, i18n `pl/en/de/uk`, klient HTTP z obsługą ProblemDetail (`application/problem+json`; pole `code` m.in. `MFA_REQUIRED`, `PASSWORD_CHANGE_REQUIRED`; błędy walidacji zawsze 422, BE-273), modele TS skopiowane z web, interfejs `VoiceClient` (mock). `.gitignore` dla sekretów; commitlint scope `mobile`.

**Kryteria akceptacji:**
- [x] `npm run lint`, `npx tsc --noEmit`, `npm test`, `npx expo-doctor` przechodzą (Jest + RNTL 117 testów, lint/tsc/prettier czyste, expo-doctor 20/20)
- [x] Aplikacja (build dev) startuje na fizycznym telefonie przez USB przeciw lokalnemu demo (`adb reverse tcp:8080 tcp:80` przez nginx) i pokazuje „Serwer odpowiada.” (decyzja właściciela 2026-12-24 zamiast emulatora przeciw staging; Samsung Galaxy S24: nazwa pod ikoną „KMN Agent (dev)”, tryb ciemny czytelny, przełączanie języka, skala czcionki 1,3 bez rozjechania układu)
- [x] Brak `google-services.json`, `*.p8`, `*.p12`, keystore w repo

**Przeniesione do MOB-005:** pierwotne kryterium „aplikacja startuje na emulatorze przeciw staging” — aplikacja nie ma środowiska staging, a dotychczasowe buildy są tylko arm64; emulator (x86_64) wejdzie w CI przez `CC_ANDROID_ARCHS=arm64-v8a,x86_64`.

**Zrealizowano (2026-12-24):** Expo 58.1.5 / React Native 0.88.2 / React 19.3.0 (Hermes, New Architecture; compileSdk 37, targetSdk 36, minSdk 24); expo-router z natywnym `Stack`; `react-native-reanimated`, `react-native-worklets` i `react-native-gesture-handler` wyłączone z autolinkingu (expo-router 58 ściąga je tranzytywnie przez Drawer) + reguła ESLint `no-restricted-imports` pilnująca tego; warianty dev/staging/prod w `config/app-variant.js` (staging i prod wymagają `https`, dev tylko `localhost`/`127.0.0.1`/`10.0.2.2`, IPv6 nieobsługiwane), nazwa „KMN Agent” (+ „(dev)”/„(staging)”); i18n `pl/en/de/uk`; klient HTTP z ProblemDetail (błędy pól 422 tylko dla `validation-failed` lub niepustych `errors`, kody 403 aplikacji mobilnej, `Retry-After`, odrzucenie odpowiedzi z obcego origin); interfejs `VoiceClient` + `MockVoiceClient` (SDK Twilio dopiero w MOB-010); ekran sprawdzenia połączenia z `GET /api/public/mobile/config`; debug APK 57 MB (arm64, `scripts/build-apk.sh`, ok. 22 min przy ograniczonym Gradle). Code review: APPROVE 4/5, po poprawkach ponowny przegląd APPROVE 4,5/5. Opis uruchamiania i ograniczeń: `mobile/README.md`. Wniosek z testu na telefonie: nagłówek w aplikacji („KMN Agent”) poprawiony i pokryty testami, na telefonie będzie widoczny po następnym buildzie.

**Testy:** Jest + RNTL (smoke, klient API); ręcznie: telefon przez USB (S24) przeciw lokalnemu demo.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-005 – CI: job `mobile` w `ci.yml` (lint, typy, testy, APK)

**Typ:** Infrastructure
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** MOB-004 ✅ (2026-12-24)
**Status:** ✅ Zrobione 2026-12-24 (założony 2026-12-12; odblokowany 2026-12-24; gałąź `feature/epic36-mobile-ci`, PR #163: pierwszy przebieg CI w całości zielony; zostaje jedno sprawdzenie po merge: pierwsze ręczne uruchomienie `mobile-release`, patrz kryterium build release i próba w MOB-020)
**Blokuje:** MOB-020 (próba `mobile-release`, klucz upload), MOB-028
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** §6.3: filtr ścieżek `mobile/**`; build APK na ubuntu dla PR; wydania (AAB) ręcznie lub tagiem na ubuntu.

**Dopiski po MOB-004 ✅ (2026-12-24):** (1) `scripts/build-apk.sh` w CI z `CC_ANDROID_ARCHS=arm64-v8a,x86_64`, żeby APK działał na emulatorze x86_64 (tu trafiło pierwotne kryterium MOB-004 „start na emulatorze”; aplikacja nie ma środowiska staging, więc przeciw lokalnemu serwerowi albo mockowi); lokalnie budowane są tylko arm64 (ok. 22 min, 57 MB). (2) Build release jest dziś podpisany kluczem debug z szablonu Expo (ostrzeżenie w `mobile/README.md`); właściwy podpis z sekretów CI. (3) `npm audit` w `mobile/`: 24 pozycje, wszystkie w zależnościach deweloperskich — monitorować i nie blokować CI na nich bez decyzji.

**Kryteria akceptacji:**
- [x] PR zmieniający tylko `mobile/**` uruchamia job mobile, inne go nie uruchamiają (własny filtr `git diff` w jobie `Detect changed areas`; sprawdzony lokalnie na prawdziwej historii: #162 → mobile=true, #161 → false, zmiana samych docs → false; `mobile/**/*.md` pominięte, zmiana `ci.yml` uruchamia mobile)
- [x] Keystore i sekrety podpisywania tylko w GitHub Secrets (`CC_UPLOAD_*` czytane w Gradle w czasie budowy przez plugin `mobile/plugins/withReleaseSigning.js`, żadnych wartości w plikach; test Jest; częściowy komplet sekretów = błąd workflow)
- [x] Job buduje APK z `CC_ANDROID_ARCHS=arm64-v8a,x86_64`, a start aplikacji na emulatorze x86_64 jest sprawdzony (przeniesione z MOB-004) — potwierdzone w CI na PR #163 (2026-12-24): `Mobile (Android debug APK)` 9 min 4 s (Gradle BUILD SUCCESSFUL w 8 min 5 s; APK 99 MB z `arm64-v8a` i `x86_64`), `Mobile (emulator start check)` 2 min 17 s (API 35 x86_64: `MainActivity` wystartowała, proces żywy po 20 s, bez awarii i błędu JS); skrypt `mobile/scripts/ci-emulator-smoke.sh` dodatkowo przetestowany lokalnie na 9 scenariuszach z atrapą `adb`
- [ ] Build release nie jest podpisany kluczem debug (podpis z sekretów CI) albo jest wyraźnie oznaczony jako testowy (bez sekretów workflow `mobile-release.yml` daje artefakt `…-TEST-debug-signed`; weryfikacja `apksigner`/`keytool`) — **czeka na pierwsze ręczne uruchomienie `mobile-release` po merge** (próba z jednorazowym keystore w MOB-020; workflow_dispatch działa tylko z gałęzi domyślnej; lokalnie sprawdzone: plugin, test Jest, `expo prebuild`)
- [x] Bramka `Mobile (gate)` działa na prawdziwym PR: zielona dla PR z `mobile/**` (job mobile zakończone) i dla PR bez `mobile/**` (joby pominięte) — PR #163 (z `mobile/**`): `Detect changed areas` 8 s (mobile=true), `Mobile (lint, types, tests)` 54 s, `Mobile (gate)` 4 s, wszystko zielone, także `Backend (Maven)` 23 min 38 s i `Frontend (Angular)` 2 min 39 s. Druga połowa (PR bez `mobile/**`, joby pominięte) potwierdzona tylko pośrednio testem filtra na historii (#161 → mobile=false); na prawdziwym PR potwierdzi ją pierwszy PR bez zmian w `mobile/`

**Zrealizowano (2026-12-24, potwierdzone w CI na PR #163):** `.github/workflows/ci.yml`: `permissions: contents: read`, `cancel-in-progress` tylko dla PR; job `changes` (własny filtr `git diff`: baza PR `${GITHUB_SHA}^1`, push `event.before`, nieznana baza → uruchom wszystko); `Mobile (lint, types, tests)` (npm ci, lint, tsc, `format:check`, `jest --ci`, `expo-doctor@1.21.9`, `npm audit` tylko jako ostrzeżenie); `Mobile (Android debug APK)` (JDK 17, `setup-gradle` przypięte do SHA v4.4.4, cache tylko do odczytu na PR, sprawdzenie ABI `arm64-v8a` + `x86_64` przez `unzip -Z1`, artefakt `mobile-dev-debug-apk`, retencja 7 dni); `Mobile (emulator start check)` (`reactivecircus/android-emulator-runner` v2.38.0 przypięty do SHA, API 35 `google_apis` x86_64, `mobile/scripts/ci-emulator-smoke.sh`); `Mobile (gate)` (`if: always()`, zbiera wyniki). Nowy `.github/workflows/mobile-release.yml` (`workflow_dispatch`, staging/production, APK + AAB tylko `arm64-v8a`). `scripts/build-apk.sh`: zapasowe wykrywanie JDK, `CC_GRADLE_TASKS`, `CC_UPLOAD_*` ukryte przed `npm ci` i `expo prebuild`. Opis: `mobile/README.md`, sekcja „CI (GitHub Actions)”. Code review (`CR-FRONTEND.md`): APPROVE Z POPRAWKAMI (1 High: przestarzały pin emulator-runnera; 4 Medium; 8 Low) → wszystko poprawione → ponowny przegląd APPROVE 4,5/5. Świadomie przyjęta uwaga Low: PR zmieniający wyłącznie `.md` w `mobile/` pomija `format:check` dla `mobile/README.md` (wyłapie go następny PR dotykający kodu mobile). Lokalnie: `actionlint` 1.7.12 i `shellcheck` 0.11.0 czyste na obu workflow, lint/tsc/format czyste, Jest 123/123, `expo-doctor` 20/20.

**Decyzje właściciela (2026-12-24):** podpis release prawdziwym kluczem upload odłożony do MOB-020 (na razie build testowy); start emulatora przy każdym PR zmieniającym `mobile/**`; bez filtra ścieżek na jobach Backend i Frontend; kryteria wymagające prawdziwego przebiegu CI odhaczane po zielonym CI na PR (w tym samym PR).

**Do zrobienia po merge (właściciel):** w ochronie gałęzi (branch protection) dodać `Mobile (gate)` jako wymagany status (sam wystarczy: bramka zależy od `Detect changed areas` i zawiera jego wynik; wymagać jej zamiast poszczególnych jobów mobile, bo te bywają pominięte); `mobile-release` pojawi się na liście workflow dopiero po scaleniu do gałęzi domyślnej.

**Testy:** przebieg CI na PR #163 zielony (czasy: APK ok. 9 min, emulator ok. 2 min, bramka 4 s); lokalnie: `actionlint`, `shellcheck`, filtr ścieżek na historii, skrypt emulatora na atrapie `adb`, Jest.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-006 – Logowanie, organizacja, MFA, zmiana hasła i bezpieczna sesja

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-004 ✅ (2026-12-24), BE-347 ✅, BE-354 ✅ (2026-12-24)
**Status:** ✅ Zrobione (2026-12-24; założony 2026-12-12, zależności i kontrakt zaktualizowane 2026-12-20; gałąź `feature/epic36-mobile-login`); jedno kryterium (tenant bez flagi aplikacji mobilnej) PRZENIESIONE do MOB-010, a ręczna próba ze zmienionym kluczem JWT zostaje otwarta (zob. kryteria)
**Blokuje:** MOB-007, MOB-008 (zależność ✅ od 2026-12-24); kryterium „tenant bez flagi” przeniesione do MOB-010
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** ADR-22 i kontrakt z `EPIC-36-PLAN.md` §2.1 (stan `develop` f12c0010; MFA egzekwowane serwerowo od 2026-12-16):
1. `POST /api/public/tenants-by-email` → wybór organizacji → `POST /api/auth/login` `{tenantId, email, password}`.
2. Odpowiedź `passwordResetRequired=true`: ekran zmiany hasła (`POST /api/auth/change-password`, Bearer = token `pending`); po sukcesie, gdy odpowiedź ma `mfaRequired=true`, krok TOTP.
3. Odpowiedź `mfaRequired=true`: ekran kodu → `POST /api/auth/mfa/verify` `{code}`; odpowiedź niesie tylko nowy access (refresh z logowania pozostaje ważny); `429` z `Retry-After` pokazuje odliczanie; `409` (nieczytelne ziarno MFA) — komunikat o kontakcie z administratorem.
4. Do ukończenia kroków sesja jest **niedokończona**: nie łączyć WS, nie wołać innych endpointów (zwrócą `403` `MFA_REQUIRED` / `PASSWORD_CHANGE_REQUIRED`, nie 401 — to nie jest sygnał do odświeżania). Tylko rola `AGENT`; tenant bez `mobile_app_enabled` (BE-350/BE-352) dostaje czytelny komunikat.
5. Refresh token w Keychain/Keystore (`expo-secure-store`), access w pamięci, pojedynczy lot odświeżania (rotacja). Wynik `refresh`: 200 → zapis nowego refresh przed użyciem access; **401 lub 403 → koniec sesji** (punkt 6); błąd sieci / timeout / 5xx → sesja zostaje, ponowienie z backoffem.
6. **Odrzucony refresh (m.in. po zmianie klucza JWT, BE-385, unieważnieniu sesji, deaktywacji konta lub tenanta, zresetowaniu MFA/hasła przez administratora):** ekran logowania z komunikatem „sesja wygasła”; wyczyszczenie Keychain/Keystore, pamięci (access, dane klientów, szkice), lokalnych przypomnień i kolejki żądań; wyrejestrowanie Voice na ile to możliwe bez ważnego JWT (`VoiceClient.unregister` z ostatnim znanym tokenem Voice, jeśli jeszcze ważny; w przeciwnym razie tylko lokalny stan i wyłączenie obsługi pushy). Aplikacja **nie** próbuje `/logout` ani `DELETE` urządzenia bez ważnego access (zwróciłyby 401); to serwer unieważnia wiązanie urządzenia razem z sesją (BE-350, ADR-18), więc telefon przestaje być celem dzwonienia także przy nieudanym lokalnym wyrejestrowaniu.
7. Wylogowanie świadome: `voice.unregister` + `DELETE` urządzenia + `POST /api/auth/logout` (wymaga ważnego access, a przy wygasłym najpierw refresh; gdy refresh jest odrzucony — jak w punkcie 6).

**Dopiski po MOB-004 ✅ (2026-12-24):** (1) czcionka Geist i Geist Mono z design systemu (`expo-font`; decyzja właściciela 2026-12-24; dziś systemowy Roboto, `mobile/README.md`), w tym styl `value` dla danych o stałej szerokości; (2) logowanie musi odróżnić złe dane logowania (401 przy `POST /api/auth/login`) od wygaśnięcia sesji (401 przy odświeżaniu): 401 przy logowaniu nie może uruchamiać ścieżki „sesja wygasła” (pkt 6); (3) rozważyć pełny zakaz `no-console` w ESLint, gdy w aplikacji pojawią się tokeny; (4) zapamiętywanie wybranego języka (dziś i18n bierze język systemu); (5) sprawdzić na Hermesie, czy działa `Intl.PluralRules` dla `pl`/`uk` (liczby mnogie), w razie braku dodać polyfill.

**Założenie do potwierdzenia (§14 pyt. 14):** bez MDM i bez blokady zrzutów ekranu; bez biometrii (poza zakresem).
**Założenie do potwierdzenia (§14 pyt. 15):** MFA nie jest obowiązkowe dla agentów mobilnych; aplikacja nie włącza MFA (robi to użytkownik w web, FE-204).

**Uwaga z BE-354 ✅ (2026-12-24; kontrakt sesji mobilnej):**
- Sesja mobilna ma przesuwny TTL bezczynności 30 dni (każde udane odświeżenie przesuwa go od nowa), web zostaje przy 7 dniach; aplikacja nie zakłada stałego terminu wygaśnięcia refresh. 30 dni działa tylko dla rodziny związanej z aktywnym urządzeniem, czyli od MOB-010; do tego czasu sesja aplikacji ma webowe 7 dni (CR MOB-006 A3), więc testy MOB-006 nie sprawdzają 30 dni.
- Po wyłączeniu aplikacji mobilnej dla tenanta (`MOBILE_APP_DISABLED`) serwer unieważnia rodzinę refresh telefonu od razu: kolejne odświeżenie dostaje 401 → koniec sesji wg punktu 6 (ekran logowania, czyszczenie danych); po innych powodach unieważnienia urządzenia (podmiana, wyrejestrowanie) sesja żyje najwyżej tyle co sesja web (7 dni).
- `POST /api/auth/login` ma limit prób (okno 15 min): 5 na (adres, konto), 50 na adres (udane logowanie odejmuje próbę), 100 na konto niezależnie od adresu; po przekroczeniu `429` z `Retry-After`. Aplikacja pokazuje odliczanie (jak przy `mfa/verify`), a nie ogólny błąd sieci; ten sam adres operatora (CGNAT) dzieli sufit 50 z innymi agentami, więc `429` bywa chwilowe i nie oznacza złych danych.
- Po BE-405 (twardy limit sesji 180 dni od logowania) odświeżenie po przekroczeniu limitu da 401 (powód `SESSION_MAX_LIFETIME`, bez osobnego kodu dla aplikacji): ten sam ekran „sesja wygasła” i ponowne logowanie; test z tym przypadkiem dopisać, gdy BE-405 będzie ✅.

**Zrealizowano (2026-12-24):**
- Ekrany w `mobile/`: logowanie (e-mail → wybór organizacji → hasło), zmiana hasła (reguły na żywo), kod weryfikacyjny (6 cyfr, automatyczne wysłanie, odliczanie przy 429 z liczbami mnogimi), sesja (przywracanie, „Brak połączenia z serwerem” z ponowieniami co 5/15/30/60 s), sekcja konta na ekranie głównym (profil z `/api/users/me`, wylogowanie); logo marki (geometria przeniesiona dosłownie z `logo-geometry.ts` web, `react-native-svg` 15.16.0) obok „KMN Agent” i na ekranach sesji; czcionki Geist i Geist Mono (`expo-font`); zapamiętywany język (SecureStore); reguła ESLint `no-console`; polyfill `@formatjs/intl-pluralrules` (pl/en/de/uk), bo Hermes nie ma `Intl.PluralRules`; `.impeccable/config.json` z wyjątkiem detektora dla GeistMono.
- Menedżer sesji: refresh token tylko w `expo-secure-store` (Keystore Androida), access w pamięci, tokeny `pending` (MFA / zmiana hasła) tylko w pamięci i nigdy nie zapisywane (także po claimie JWT `pending`); pojedynczy lot odświeżania; 401 → jedno odświeżenie i ponowienie, 403 nigdy nie odświeża; odświeżenie kończy sesję tylko przy 401/403 (inne 4xx, 5xx, błąd sieci, timeout i nieczytelne 200 zostawiają sesję); zapis rotowanego tokenu przed użyciem; wygaśnięcie liczone od chwili odbioru + (exp − iat), niezależnie od zegara telefonu; idempotentne `restore()`; przy końcu sesji najpierw stan końcowy, potem lokalne czyszczenie (Keystore, dane lokalne), a część zdalna (hak Voice, `/logout`) w tle — nowe logowanie czeka tylko na czyszczenie lokalne; rola inna niż AGENT → wylogowanie z komunikatem; 403 `MOBILE_APP_DISABLED` w dowolnym miejscu → wylogowanie z komunikatem; 401 przy logowaniu = błędne dane (nie „sesja wygasła”).
- Nowe zależności: `expo-secure-store` ~58.0.4, `expo-font` ~58.0.12, `@expo-google-fonts/geist` ~0.4.2, `@expo-google-fonts/geist-mono` ~0.4.3, `@formatjs/intl-pluralrules` ~8.0.0, `react-native-svg` 15.16.0.
- Weryfikacja: lint, `tsc` i Prettier czyste; Jest 248 testów w 18 zestawach (w tym 6 z MOB-005); `expo-doctor` 20/20; debug APK 62 MB zbudowany lokalnie. Code review (`CR-FRONTEND.md`): APPROVE Z POPRAWKAMI 4/5 (3 Medium, 5 Low, 1 Info), wszystko poprawione → ponowny przegląd APPROVE 4,5/5 → 2 nowe Low poprawione (logowanie nie czeka na zdalne czyszczenie; nieznany `pending` przy odświeżeniu kończy sesję).
- **Test na telefonie 2026-12-24** (Samsung Galaxy S24, Android 17, USB, lokalne demo, bez zmian danych demo): logowanie kontem AGENT z demo; złe hasło → czytelny komunikat o błędnych danych, klawiatura zostaje (sprawdzone przyciskiem i klawiszem ✓ na klawiaturze); ekran konta z profilem; tryb jasny i ciemny oraz skala czcionki 1,3 OK; logo w obu motywach; „Wymuś zatrzymanie” + ponowne uruchomienie → od razu ekran konta, wybrany język zachowany, zimny start 0,6 s; zimny start przy niedostępnym serwerze → „Brak połączenia z serwerem” z odliczaniem i automatyczny powrót po powrocie serwera (ok. 31 s, zgodnie z harmonogramem ponowień); wylogowanie → tokeny refresh po stronie serwera unieważnione (sprawdzone w bazie); konto SUPERVISOR → komunikat o roli, jego refresh token także unieważniony po stronie serwera; menedżer haseł proponuje autouzupełnianie. Obserwacja: TTL sesji 7 dni (TTL web) — 30-dniowy przesuwny TTL mobilny zacznie działać dopiero po powiązaniu urządzenia w MOB-010.
- **NIE sprawdzone na telefonie** (brak danych w demo; właściciel wybrał zakres podstawowy): wpisanie kodu MFA, wymuszona zmiana hasła, wybór organizacji przy dwóch tenantach — pokryte wyłącznie testami Jest.
- **Decyzje właściciela 2026-12-24:** bez FLAG_SECURE, MDM i biometrii; MFA nieobowiązkowe na mobile; logo dodane w MOB-006; wylogowanie offline w v1 przyjęte (lokalne czyszczenie + jedna próba `/logout`), kolejka ponowień `/logout` przechodzi do MOB-010; kryterium „tenant bez `mobile_app_enabled` dostaje komunikat” NIE spełnione → MOB-010 (zależy od BE-407).
- **Nowe tickety backendowe z tego ticketu:** BE-406 ✅ 2026-12-25 (zgubiona odpowiedź przy rotacji refresh wylogowuje użytkownika, choć rodzina i powiązanie urządzenia żyją; test „server rotated, answer lost” w `session-manager.test.ts` odwrócony w BE-406) i BE-407 (kody 403 `MOBILE_APP_DISABLED` / `MOBILE_ROLE_NOT_ALLOWED` przy rejestracji urządzenia i `mobileAppEnabled` w odpowiedzi wyboru organizacji); oba Must Have przed MOB-010.

**Kryteria akceptacji:**
- [x] Konto z MFA nie wchodzi do aplikacji bez kodu; do czasu kodu żadne wywołanie poza `mfa/verify`/`logout` nie jest wysyłane, a WS nie jest łączony (testy Jest; na telefonie nie sprawdzane)
- [x] Wymuszona zmiana hasła przed MFA: kolejność hasło → TOTP zgodna z serwerem (testy Jest; na telefonie nie sprawdzane)
- [x] Równoległe 401 wywołują dokładnie jeden refresh; błąd sieci i 5xx nie wylogowują (testy Jest; na telefonie sprawdzony tylko zimny start bez serwera: komunikat z odliczaniem i automatyczny powrót)
- [x] **Odrzucony refresh (401 `invalid-token` i 403 `account-disabled`) kończy sesję: ekran logowania, wyczyszczony SecureStore, pamięć i lokalne przypomnienia, wywołane `VoiceClient.unregister` (z obsługą jego błędu); brak wywołań `/logout` i `DELETE` urządzenia bez ważnego access** (testy Jest; na telefonie nie sprawdzane — sprawdzone tylko świadome wylogowanie i unieważnienie tokenów po stronie serwera)
- [ ] **Po zmianie klucza JWT na serwerze (test na stagingu/local-demo z podmienionym kluczem) pierwsze odświeżenie kończy sesję czytelnie, a serwer nie dzwoni już na to urządzenie (sprawdzenie z BE-350: urządzenie z martwą rodziną refresh jest nieważne)** — NIE sprawdzone (część aplikacji pokrywają testy Jest odrzuconego refresh); ręczna próba wymaga urządzenia powiązanego z rodziną, więc zostaje do MOB-010 (zob. tam kryterium „zmiana klucza JWT”)
- [x] Inna rola niż AGENT dostaje czytelny komunikat (telefon: konto SUPERVISOR → komunikat o roli i unieważniony refresh token po stronie serwera; testy Jest)
- [ ] Tenant bez flagi `mobile_app_enabled` dostaje czytelny komunikat — **PRZENIESIONE do MOB-010** (NIE spełnione w MOB-006: wymaga BE-407, czyli `mobileAppEnabled` przy wyborze organizacji i kodów 403 przy rejestracji urządzenia; w MOB-006 działa tylko wylogowanie z komunikatem po 403 `MOBILE_APP_DISABLED`, pokryte testami Jest)
- [x] Tokeny nie pojawiają się w logach ani w AsyncStorage (reguła ESLint `no-console`, refresh tylko w SecureStore, `pending` tylko w pamięci; testy Jest; na telefonie nie sprawdzane)
- [x] Ekrany używają czcionki Geist / Geist Mono; nieprawidłowe hasło (401 przy logowaniu) daje komunikat o błędnych danych, a nie „sesja wygasła”; liczby mnogie w `pl`/`uk` działają na Hermesie (telefon: błędne hasło ✓; liczby mnogie: polyfill `@formatjs/intl-pluralrules` + testy Jest, odliczenie 429 na telefonie nie wywołane)

**Testy:** Jest: maszyna stanów auth/refresh — ścieżki: bez MFA, MFA, hasło+MFA, `429`, `403 MFA_REQUIRED` bez odświeżania, refresh 200/401/403/timeout, równoległe 401, odrzucony refresh z błędem `unregister` (mock `VoiceClient`) — ✅ (248 testów / 18 zestawów); ręcznie: zmiana klucza JWT na stagingu — nie wykonane (→ MOB-010).

**Definicja ukończenia (DoD):** kryteria i testy spełnione (z wyjątkami opisanymi wyżej), code review ✅ (APPROVE 4,5/5).

---

### MOB-007 – Status agenta i zdarzenia na żywo (STOMP `/ws-native`)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-006 ✅ (2026-12-24), BE-358 ✅ (2026-12-28)
**Status:** ✅ Zrobione (2026-12-25; założony 2026-12-12; gałąź `feature/epic36-mobile-status`; code review APPROVE 4,5/5 po re-review; test na telefonie). Kod gotowy bez BE-358: do czasu jego wdrożenia serwer przełącza agenta na `OFFLINE` krótko po zejściu aplikacji w tło (zob. „Przekazane do BE-358”)
**Blokuje:** MOB-009, MOB-010, MOB-023, MOB-025
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Zmiana `AVAILABLE/BREAK/BUSY/AFTER_CONTACT`, subskrypcja `/topic/user/{id}/events` (jedyna potrzebna; `/topic/tenant/{id}/agents` i `/supervisor` są odrzucane dla roli AGENT, BE-235), `/app/ping` na pierwszym planie, reconnect, odświeżenie stanu i `last_seen_at` przy powrocie na pierwszy plan. CONNECT dopiero z pełnym tokenem (token `pending` → ramka ERROR `AUTH_INCOMPLETE`); odrzucony token po zmianie sesji → ścieżka z MOB-006. Pola czasu w zdarzeniach są ISO-8601 (BE-280).

**Kryteria akceptacji:**
- [x] Status widoczny dla supervisora jak z web (test na telefonie 2026-12-25, Samsung Galaxy S24, z webowym dashboardem supervisora: zmiany `AVAILABLE` i `BREAK` widoczne od razu; obecność utrzymana 2–3 min przy otwartej aplikacji dzięki `/app/ping`)
- [x] Po powrocie z tła stan zgadza się z serwerem (po ok. 2,5 min w tle serwer ustawił `OFFLINE` — zgodnie z oczekiwaniem przed BE-358; aplikacja po powrocie pokazała `OFFLINE`, komunikat o automatycznym przełączeniu i przycisk „Ustaw status Dostępny”, który przywrócił `AVAILABLE`)
- [x] Kontrakt zdarzeń testowany na tych samych golden JSON co web (Jest czyta wszystkie `backend/app/src/test/resources/golden/websocket/*.json`; filtr `changes` w CI uruchamia joby mobilne przy zmianie tych plików)

**Testy:** Jest: klient WS i golden fixtures.

**Wynik (2026-12-25):**
- Dolna nawigacja: Status / Klienci / Konto (`expo-router` w wariancie `js-tabs`, bez zależności natywnej).
- STOMP: `@stomp/stompjs` ~7.5 (czysty JS; polyfill `TextEncoder`/`TextDecoder` dla Hermesa). Subskrypcja tylko `/topic/user/{id}/events`, CONNECT z pełnym tokenem, `/app/ping` na pierwszym planie, odświeżenie stanu i `last_seen_at` przy powrocie na pierwszy plan.
- Stan sieci: `@react-native-community/netinfo` 12.0.1 (moduł natywny; stan offline, ponowne połączenie ok. 3 s po powrocie sieci — sprawdzone w trybie samolotowym). Uprawnienie `ACCESS_WIFI_STATE` zablokowane w manifeście (aplikacja go nie potrzebuje).
- Weryfikacja: Jest 413 testów na gałęzi.
- **Decyzje właściciela 2026-12-25:** bez automatycznego „Dostępny” przy wejściu do aplikacji do czasu MOB-010; ręcznie tylko `AVAILABLE` / `BREAK` / `OFFLINE` (`BUSY` i `AFTER_CONTACT` ustawia system, w aplikacji tylko do odczytu); NetInfo dodane już teraz.
- **Przekazane do BE-358 (✅ 2026-12-28; odświeżanie `last_seen_at` z aplikacji: MOB-029 ✅ 2026-12-28):** odświeżanie `last_seen_at` przy każdym powrocie na pierwszy plan oraz obecność bez WebSocketu (dziś agent przechodzi na `OFFLINE` krótko po zejściu aplikacji w tło, o ile nie jest otwarty web); ustalenie z lokalnego demo — origin handshake WS (zob. BE-358 i `mobile/README.md`).
- **Przekazane do MOB-010:** zob. blok „Przejęte z MOB-007” w MOB-010.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-008 – Wyszukiwanie klienta i karta klienta z historią

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-006 ✅ (2026-12-24), BE-363 ✅
**Status:** ✅ Zrobione (2026-12-25; założony 2026-12-12; gałąź `feature/epic36-mobile-customers`; code review APPROVE 4,5/5 po re-review; test na telefonie Samsung Galaxy S24)
**Blokuje:** MOB-013, MOB-017 (zależność od MOB-008 spełniona; MOB-013 czeka jeszcze na BE-408…BE-413)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** `GET /api/customers?q=`, `/{id}`, `GET /api/contacts/customer/{customerId}`. Bez trwałego cache PII (R36-05). Nagrania i transkrypcje poza zakresem.

**Kryteria akceptacji:**
- [x] Wyszukiwanie z opóźnieniem (debounce), stany pusty/błąd/ładowanie (minimum 2 znaki, debounce 300 ms, przy doprecyzowaniu frazy poprzednie wyniki zostają widoczne bez migotania szkieletu, stany pusty/błąd/ładowanie, klawiatura zostaje otwarta; sprawdzone na S24)
- [x] Historia stronicowana (klient z 456 kontaktami: strony po 20 doczytywane przy przewijaniu, pull-to-refresh, daty poprawne na Hermesie mimo mikrosekundowych ułamków ISO, powrót wstecz zachowuje frazę i wyniki; sprawdzone na S24)
- [x] Po wylogowaniu dane klientów znikają z pamięci aplikacji (dane tylko w pamięci, R36-05; czyszczone przez `sessionCleanup` zaraz po ostatecznym stanie sesji, bez czekania na Keystore; kontrole generacji chronią przed spóźnionymi odpowiedziami; na S24 po wylogowaniu i ponownym zalogowaniu zakładka Klienci jest pusta; testy Jest)

**Testy:** Jest + RNTL.

**Wynik (2026-12-25):**
- `src/services/customers`: tolerancyjne parsowanie odpowiedzi i minimalizacja danych osobowych (pola administracyjne, `customFields`, `recordingUrl`, `channelMetadata` nie są przechowywane); `limit+1` dla dokładnego komunikatu „wyniki ograniczone”; wiodące `00` zamieniane na `+`; podpowiedź o pełnym numerze z prefiksem kraju i pełnym adresie e-mail.
- `src/bootstrap/session-data.ts`: czyszczenie danych klientów przy końcu sesji; region dynamiczny `polite` dla komunikatów wyszukiwania.
- Weryfikacja: Jest 502 testy na połączonej gałęzi (MOB-007 + MOB-008).
- **Otwarte na później (Low, bez blokera):** odczyt przez TalkBack wizualnie ukrytej linii statusu wyszukiwania (N1) do sprawdzenia na telefonie.
- **Nowe tickety backendowe z tego ticketu (zatwierdzone przez właściciela 2026-12-25), wszystkie przed MOB-013:** BE-408 (lista klientów zwraca agentowi pełny `CustomerResponse`), BE-409 (`%`/`_` w `search_customers` omijają minimum 2 znaków), BE-410 (brak jednoznacznego klucza sortowania historii kontaktów → pominięte lub zdublowane wiersze przy stronicowaniu), BE-411 [DECYZJA PRODUKTOWA] (agent widzi pełną historię kontaktów w tenancie z `notes` i `recordingUrl`), BE-412 [DECYZJA PRODUKTOWA] (fraza wyszukiwania z danymi osobowymi w adresie URL i logach), BE-413 (wielkość liter w e-mailach klientów). Aplikacja już dziś ignoruje pola, których agent nie powinien widzieć.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-009 – Dyspozycja po rozmowie i odtworzenie zaległej po restarcie

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-007 ✅ (2026-12-25)
**Status:** ✅ Zrobione (2026-12-26; założony 2026-12-12; gałąź `feature/epic36-mobile-disposition`, commit eb5bdeeb; code review 4/5, re-review 4,5/5 APPROVE; test na telefonie Samsung Galaxy S24)
**Blokuje:** MOB-018
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** `available-dispositions`, `PATCH .../disposition` z notatką i opcjonalnym callbackiem; po starcie `active-contacts` / `assigned-contact`; po zapisie `AVAILABLE` jak web.

**Kryteria akceptacji:**
- [x] Te same kody co w web (telefon: kody z `available-dispositions` jak w web, z zapasowym zestawem systemowym)
- [x] Po ubiciu aplikacji zaległy ACW pojawia się po starcie (telefon: zaległy wynik widoczny po starcie, licznik (1) na zakładce Status)
- [x] Błąd zapisu nie gubi wpisanej notatki (pokryte testami jednostkowymi; test błędu sieci na telefonie świadomie pominięty decyzją właściciela)
- [ ] Po zapisie status „Przerwa” (zamiast `AVAILABLE` z opisu) tylko z „Po rozmowie” — pokryte testami na prawdziwym `AgentStatusStore`; przejścia nie obserwowano na telefonie (agent był Offline), do potwierdzenia przy teście MOB-010, który przełącza status po zapisie na `AVAILABLE` jak web (stała `POST_DISPOSITION_STATUS`); MOB-010 zmienił cel na `AVAILABLE` (gdy telefon jest aktywnym kanałem), sprawdzenie na telefonie przeniesione do MOB-011 (wymaga rozmowy, BE-355…358)

**Testy:** Jest + RNTL.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-010 – `VoiceClient`: rejestracja push, rejestracja urządzenia i przejęcie kanału

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-007, BE-352 ✅ (2026-12-24), BE-353 ✅ (2026-12-23), BE-406 ✅ (2026-12-25; okno tolerancji 60 s przy rotacji refresh), BE-407 ✅ (2026-12-25; kody 403 i `mobileAppEnabled` przy wyborze organizacji), BE-414 ✅ (2026-12-25; własny limit żądań publicznego `tenants-by-email`: nginx i backend, 429)
**Status:** ✅ Zrobione (2026-12-27; założony 2026-12-12; 2026-12-24 dopisane BE-406, BE-407 i kryteria przejęte z MOB-006; 2026-12-25 dopisane kryterium 429 z BE-414; gałąź `feature/epic36-mobile-voice-client`, commit w PR); trzy kryteria dotyczące dzwonienia przeniesione do MOB-011
**Blokuje:** MOB-011, MOB-023
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Implementacja interfejsu na SDK: uprawnienia (mikrofon, powiadomienia, Bluetooth, pełny ekran), FCM, `PUT` urządzenia, token mobilny, `voice.register`, odnowienie tokenu, przycisk „Odbieraj na tym urządzeniu”, `unregister` przy wylogowaniu i metoda `unregister` wywoływana także przy odrzuconym refresh (MOB-006, pkt 6; błąd wyrejestrowania nie blokuje czyszczenia sesji). **Wynik spike'u (2026-12-22):** `voice.unregister` z wygasłym tokenem Voice zgłasza sukces, ale powiązanie pusha zostaje (telefon nadal dzwoni), więc zdarzenia `unregistered` nie wolno traktować jako dowodu; ze świeżym tokenem działa. Dlatego świadome wylogowanie (pkt 7) pobiera świeży token Voice tuż przed `unregister`, a po odrzuconym refresh (pkt 6) zostaje czyszczenie lokalne, opieranie się na ADR-18 (serwer dzwoni tylko na aktywne urządzenie) oraz odrzucanie / ignorowanie zaproszeń, gdy aplikacja nie ma sesji (jak klient web) (ADR-22).

**Uwaga (BE-353 ✅, 2026-12-23):** zdarzenie `VOICE_ENDPOINT_CHANGED` traktować jako podpowiedź i po nim (oraz po powrocie na pierwszy plan i po ponownym połączeniu) pobrać `GET /api/agent/me/voice-endpoint`; źródłem prawdy jest odpowiedź GET, nie payload zdarzenia. Rejestracja urządzenia na serwerze resetuje nieaktualne `MOBILE` do `WEB` (decyzja właściciela), więc po rejestracji agent świadomie naciska „Odbieraj na tym urządzeniu” (`PUT`).

**Uwaga (BE-352 ✅, 2026-12-24):** `POST /api/telephony/voice-token/mobile` (`{installationId, platform: "ANDROID"}`, token Voice 3600 s, tylko `incoming`) zwraca przy 403 jeden z kodów w polu `code` (decyzja właściciela O2): `MOBILE_DEVICE_NOT_ACTIVE` i `MOBILE_DEVICE_SESSION_MISMATCH` → zarejestrować urządzenie ponownie (`PUT`) w bieżącej sesji i ponowić; `MOBILE_APP_DISABLED` → pokazać „Aplikacja wyłączona przez administratora”, bez pętli rejestracji. 422 (brak sesji w tokenie dostępu albo `platform` inna niż `ANDROID`) → traktować jak błąd sesji (odświeżyć token dostępu i ponowić raz, potem wylogować lokalnie). 409 `PUSH_NOT_CONFIGURED` / `PUSH_*` i 404 `TWILIO_APIKEY_MISSING` → instrukcja dla agenta; 502 `PUSH_PROVISIONING_FAILED` → ponowić z backoffem, bez ponownej rejestracji. Token nie jest odwoływalny (O1), więc o dzwonieniu decyduje stan urządzenia w bazie, nie ważność tokenu.

**Przejęte z MOB-007 (2026-12-25):**
- Wrócić do automatycznego „Dostępny” przy wejściu do aplikacji, gdy telefon zacznie odbierać połączenia (w MOB-007 decyzja właściciela: bez automatu; ręcznie `AVAILABLE` / `BREAK` / `OFFLINE`).
- `VOICE_ENDPOINT_CHANGED` → `GET /api/agent/me/voice-endpoint` (źródło prawdy to odpowiedź GET); klient STOMP z MOB-007 już dostarcza zdarzenia z `/topic/user/{id}/events`.
- Heartbeat w tle podczas rozmowy należy do MOB-025 (nie do MOB-010 ani MOB-007).

**Przejęte z MOB-006 i nowe wymagania sesji (2026-12-24):**
- **Tenant bez flagi `mobile_app_enabled`** (kryterium przeniesione z MOB-006, zależy od BE-407): ekran wyboru organizacji blokuje logowanie komunikatem przed hasłem (na podstawie `mobileAppEnabled` z odpowiedzi wyboru organizacji), a `PUT` urządzenia z 403 `MOBILE_APP_DISABLED` / `MOBILE_ROLE_NOT_ALLOWED` daje czytelny komunikat bez pętli rejestracji. Po MOB-006 aplikacja wylogowuje się z komunikatem po każdym 403 `MOBILE_APP_DISABLED`.
- **Kolejka ponowień `/logout`** (wylogowanie offline w v1 przyjęte przez właściciela 2026-12-24: lokalne czyszczenie + jedna próba): token odwołania w SecureStore pod kluczem „do unieważnienia”, ponawiany przy starcie i po powrocie sieci, usuwany po sukcesie lub po 401/403 (serwer i tak unieważnił rodzinę).
- **Z BE-407 ✅ (2026-12-25):** adnotacja `@PreAuthorize("hasRole('AGENT')")` na poziomie klasy nadal zwraca zwykłe 403 bez `code` dla tokenu bez roli AGENT, więc aplikacja traktuje 403 bez `code` jako ogólny „brak dostępu”; `mobileAppEnabled` czytać z `POST /api/public/tenants-by-email` (nowy `TenantByEmailDto`), żeby zablokować logowanie przed hasłem. Kod `MOBILE_ROLE_NOT_ALLOWED` występuje także przy `DELETE` urządzenia.
- **Z BE-414 ✅ (2026-12-25):** `POST /api/public/tenants-by-email` ma własny limit żądań (nginx: 5 r/s, burst 10; backend: 200 / IP i 10 / e-mail na 15 min, 429 ProblemDetail z `Retry-After`); aplikacja obsługuje 429 na ekranie wyboru organizacji komunikatem „spróbuj za chwilę” z czasem oczekiwania, bez pętli ponowień i bez przejścia dalej, a komunikat jest identyczny niezależnie od e-maila. 429 z nginx ma inny kształt (bez ProblemDetail) niż z backendu, więc aplikacja opiera się na statusie i `Retry-After`. Ta sama luka na webie: FE-209.
- **Okno tolerancji refresh (BE-406 ✅, 2026-12-25):** aplikacja może polegać na oknie tolerancji (60 s, konfigurowalne po stronie serwera, `0` wyłącza): ponowienie zgubionego odświeżenia w ciągu 60 s zwraca tego samego następcę i sesja zostaje. Test „server rotated, answer lost” w `mobile/__tests__/services/auth/session-manager.test.ts` został odwrócony w BE-406 (sesja przeżywa), dawny wariant 401 pozostał jako kontrast. Po oknie nadal 401 (koniec sesji).
- **Sesja 30-dniowa:** przesuwny TTL mobilny (BE-354) zaczyna działać dopiero, gdy rodzina refresh jest powiązana z urządzeniem, czyli od tego ticketu; w MOB-006 sesja ma 7 dni (TTL web).

**Uwaga o artefakcie CI (MOB-005, 2026-12-24):** CI publikuje debug APK jako artefakt `mobile-dev-debug-apk` (retencja 7 dni; dostępny dla każdego, kto ma dostęp do przebiegów Actions w repozytorium). Od tego ticketu build zawiera wartości z `google-services.json` (identyfikatory projektu Firebase); przy podpinaniu FCM utrzymać krótką retencję i ocenić, czy artefakt nadal publikować (np. tylko dla PR z etykietą), a sam plik `google-services.json` dostarczać z sekretu CI, nigdy z repozytorium.

**Bramka SDK po MOB-004 ✅ (2026-12-24):** szkielet jest na Expo 58.1.5 / React Native 0.88.2 (compileSdk 37, targetSdk 36, New Architecture), ale `@twilio/voice-react-native-sdk` 1.9.x nie jest jeszcze podpięty; Twilio deklaruje 1.9.0 dla Expo 52–58 i RN do 0.88.2 tylko w README paczki, bez testu w tym repozytorium. **Pierwszy build z SDK jest bramką:** sprawdzić zgodność z RN 0.88, compileSdk 37, `libc++_shared` (`pickFirst`) i New Architecture. Spike W0 dzwonił na Expo 57, więc po podpięciu SDK powtórzyć na Expo 58 podzbiór testów MOB-026 (tło, zablokowany ekran, ubity proces, tryby dzwonka) na Samsungu S24 i Xiaomi Redmi. Jeśli bramka nie przejdzie: decyzja właściciela o przypięciu starszego Expo (57) — ADR-16, `EPIC-36-PLAN.md` §19.8.

**Kryteria akceptacji:**
- [x] Pierwszy build z `@twilio/voice-react-native-sdk` 1.9.x na Expo 58 / RN 0.88.2 przechodzi (compileSdk 37, `libc++_shared`, New Architecture) — ✅ 2026-12-26 (SDK 1.9.0, `pickFirst` niepotrzebny)
- [ ] ~~Podzbiór testów MOB-026 (tło, zablokowany ekran, ubity proces, tryby dzwonka) powtórzony na S24 i Redmi daje wyniki jak w §19.7~~ *(przeniesione do MOB-011, 2026-12-27: wymaga ring-first, BE-355…358)*
- [x] Po zalogowaniu telefon jest zarejestrowany i może przejąć kanał
- [x] Kody 403 `MOBILE_DEVICE_NOT_ACTIVE` / `MOBILE_DEVICE_SESSION_MISMATCH` (ponowna rejestracja w bieżącej sesji i ponowienie), `MOBILE_APP_DISABLED` (komunikat „wyłączone przez administratora”, bez pętli) i 422 (błąd sesji) są obsłużone osobno (test jednostkowy na mocku API)
- [x] Odmowa uprawnień i `PUSH_NOT_CONFIGURED` mają instrukcję dla agenta
- [ ] ~~Po zdalnym unieważnieniu sesji (także zmianie klucza JWT) telefon przestaje dzwonić, nawet gdy lokalne `unregister` się nie powiodło~~ *(przeniesione do MOB-011, 2026-12-27: wymaga ring-first, BE-355…358)*
- [ ] ~~Świadome wylogowanie pobiera świeży token Voice bezpośrednio przed `voice.unregister`; po nim kolejne połączenie na to identity kończy się natychmiastowym `no-answer` (SIP 480), bez dzwonienia (test ręczny)~~ *(przeniesione do MOB-011, 2026-12-27: wymaga ring-first, BE-355…358)*
- [x] Aplikacja bez sesji (po odrzuconym refresh, po wylogowaniu) odrzuca lub ignoruje przychodzące zaproszenia Voice i nie pokazuje ekranu połączenia ani nie dzwoni; zdarzenie sukcesu `unregister` nie jest uznawane za dowód wyrejestrowania (test jednostkowy na mocku SDK + ręczny po odrzuconym refresh) — test jednostkowy ✅ (`invite-guard.test.ts`); część ręczna wymaga dzwonienia i wchodzi w kryteria „brak dzwonienia” przeniesione do MOB-011
- [x] Tenant bez `mobile_app_enabled` (przejęte z MOB-006): ekran wyboru organizacji blokuje logowanie czytelnym komunikatem przed hasłem (`mobileAppEnabled` z BE-407), a 403 `MOBILE_APP_DISABLED` i `MOBILE_ROLE_NOT_ALLOWED` przy `PUT` urządzenia mają osobne komunikaty, bez pętli rejestracji (test jednostkowy na mocku API + ręczny z wyłączoną flagą w demo)
- [x] 429 z `tenants-by-email` (z nginx albo z backendu, BE-414 ✅) przy wyborze organizacji pokazuje czytelny komunikat z czasem oczekiwania (`Retry-After`) i nie przechodzi dalej do logowania, bez pętli ponowień; komunikat identyczny niezależnie od e-maila (test jednostkowy na mocku API: 429 z nagłówkiem, 429 bez nagłówka)
- [x] Wylogowanie bez sieci: sesja lokalna wyczyszczona od razu, token odwołania trafia do kolejki w SecureStore i jest ponawiany przy starcie i po powrocie sieci; po sukcesie lub 401/403 wpis znika (test jednostkowy + ręczny w trybie samolotowym)
- [x] Odpowiedź odświeżenia zgubiona w sieci (BE-406): ponowienie ze starym tokenem w oknie tolerancji nie wylogowuje; test „server rotated, answer lost” w `session-manager.test.ts` odwrócony i zielony (spełnione w BE-406 ✅, 2026-12-25)
- [x] Test ręczny po powiązaniu urządzenia: po odświeżeniu sesji wiersz `refresh_token` rodziny powiązanej z urządzeniem ma `expires_at` ok. 30 dni od teraz (zapytanie do bazy local-demo), a sesja webowa nadal 7 dni; po 30 dniach bezczynności (zegar sterowany lub wiersz zestarzony w bazie) odświeżenie daje 401 i ekran „sesja wygasła”
- [ ] ~~Ręczna próba ze zmienionym kluczem JWT (przeniesiona z MOB-006): pierwsze odświeżenie kończy sesję czytelnie, a serwer nie dzwoni już na to urządzenie (rodzina refresh martwa → urządzenie nieważne, BE-350)~~ *(przeniesione do MOB-011, 2026-12-27: wymaga ring-first, BE-355…358)*

**Testy:** Jest z mockiem SDK; ręcznie na urządzeniach.

**Wynik (2026-12-27):**
- **Bramka SDK:** `@twilio/voice-react-native-sdk` przypięty dokładnie na 1.9.0; build na Expo 58 / RN 0.88 / New Architecture przeszedł; `pickFirst` dla `libc++_shared` niepotrzebny.
- **Decyzje właściciela:** jedna gałąź i jeden PR. Prawdziwy `google-services.json` nigdy nie trafia do repozytorium, CI ani artefaktów: CI generuje fikcyjny plik zastępczy, lokalny build bierze plik przez zmienną `CC_GOOGLE_SERVICES_FILE`. Automatyczny status „Dostępny” tylko gdy ten telefon jest aktywnym kanałem (`MOBILE`) i rejestracja Voice się udała (z uprawnieniami): przy logowaniu, zimnym starcie i każdym powrocie na pierwszy plan (tylko z OFFLINE), po udanym przejęciu „Odbieraj na tym urządzeniu” oraz po zapisie ACW („Dostępny” zamiast „Przerwa”). Ręczny OFFLINE wybrany w aplikacji w tej sesji blokuje automat (serwerowy auto-OFFLINE i OFFLINE z weba nie). Artefakt `mobile-release` ma sufiks `-no-push`, a workflow ostrzeżenie do MOB-020.
- **Testy na telefonie (Samsung Galaxy S24, 2026-12-26/27), wszystkie OK:** blokada przy wyłączonej aplikacji mobilnej dla organizacji (krok e-mail); komunikat przy nieskonfigurowanym pushu (`PUSH_NOT_CONFIGURED`); rejestracja urządzenia i przejęcie kanału → `MOBILE` i automatycznie „Dostępny”; refresh związany z urządzeniem 30 dni, sesja bez urządzenia 7 dni; kolejność świadomego wylogowania (token Voice → wyrejestrowanie urządzenia → OFFLINE → logout); wylogowanie offline (natychmiast lokalnie, po powrocie sieci kolejka unieważnień wykonała refresh i logout: rodzina unieważniona, urządzenie `REVOKED`/`LOGOUT`, kanał `WEB`); 429 przy wyborze organizacji („zbyt wiele prób”, odliczanie, przycisk zablokowany); ADMIN → „brak dostępu” i wylogowanie; po poprawkach F1/F2: przejęcie bez okna uprawnień → „Dostępny” (ok. 0,1 s po zmianie kanału), kilka szybkich powrotów na pierwszy plan → jedna rejestracja urządzenia w 30 s.
- **Poprawki z testów:** F1 (koalescencja `PUT` urządzenia przy powrocie na pierwszy plan: brak `PUT` gdy jeden w toku, debounce 30 s, brak `PUT` dla przejść wywołanych własnym oknem uprawnień); F2 (po przejęciu kanału status nie przechodził na „Dostępny”); F3 (ostrzeżenia o brakujących tłumaczeniach w logcat nie pochodzą z naszej aplikacji — sprawdzone logcatem filtrowanym po PID).
- **Review:** 4/5 → re-review 4,5/5 → re-review 2 4,5/5 bez must-fix (`CR-FRONTEND.md`). Jest 709 testów w 42 zestawach, ESLint, typecheck i Prettier czyste.
- **Poza zakresem MOB-010:** dzwonek (ADR-24) to MOB-021, ekran rozmowy to MOB-011. Test dzwonienia z drugiego telefonu nie dzwonił, bo backend nie ma jeszcze ring-first (BE-355…BE-358) — oczekiwane; trzy kryteria dotyczące dzwonienia przeniesione do MOB-011.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-011 – Połączenia przychodzące: tło, ubita aplikacja, zablokowany ekran

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** MOB-010 ✅ (2026-12-27), BE-355 ✅, BE-356 ✅, BE-357 ✅ (z BE-416 ✅, 2026-12-28), BE-358 ✅ (2026-12-28), BE-359 ✅ (2026-12-28), MOB-029 ✅ (2026-12-28), MOB-003 (warunkowo zaliczona 2026-12-23), MOB-021, MOB-024
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-012, MOB-030
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Powiadomienie pełnoekranowe + foreground service (Android; CallKit/iOS: plan §18); obsługa odmowy uprawnienia pełnoekranowego (heads-up + instrukcja; po odmowie spike pokazał tylko małą plakietkę bez przycisków, MOB-023); odbierz / odrzuć / anulowanie; `customParameters` na ekranie połączenia. Nie wysyłać własnych pushy VoIP. **Po spike'u W0:** dzwonek robi MOB-021 (SDK Twilio, także 1.9.x, nie ma użytecznego dzwonka), ekran blokady nie może odsłaniać reszty aplikacji (MOB-024); zdarzenie `notificationTapped` bywa emitowane bez dotknięcia (zablokowany ekran, sama intencja pełnoekranowa) — nie opierać na nim logiki; po zimnym starcie zaproszenie nie przychodzi jako zdarzenie, trzeba odczytać `getCallInvites()` (i `getCalls()`); bez zgody na mikrofon SDK pomija połączenie przychodzące (błąd 31401 do JS, bez powiadomienia i dzwonka).

**Założenie do potwierdzenia (§14 pyt. 2):** na Androidzie mechanizm SDK, bez `ConnectionService`.
**Założenie do potwierdzenia (§14 pyt. 4):** na ekranie blokady kolejka i zamaskowany numer.

**Kryteria akceptacji:**
- [ ] Dzwoni i daje dwukierunkowe audio w każdym stanie aplikacji na Androidzie (obie klasy telefonów z W0: S24 i Xiaomi Redmi Note 14 Pro+ z HyperOS; stany ze spike'u: pierwszy plan, tło, zablokowany ekran, ubity proces, głęboki Doze, tryb ograniczony HyperOS — `EPIC-36-PLAN.md` §19.7)
- [ ] Odrzucenie i brak odpowiedzi → agent widzi status `BREAK` z wyjaśnieniem
- [ ] Aplikacja w tle (telefon w kieszeni) nie przechodzi na `OFFLINE` przed limitem ciszy tenanta (domyślnie 8 h) i dalej dostaje połączenia; po limicie przechodzi na `OFFLINE` (test ręczny; w teście skrócić limit przez `PATCH /api/tenants/{id}/mobile-presence-max-silence`, minimum 15 min; z MOB-029 i BE-358 ✅)
- [ ] Rozłączenie klienta natychmiast kończy dzwonienie
- [ ] Na ekranie blokady brak imienia i nazwiska klienta
- [ ] Dzwonek, wibracja i ich zatrzymanie działają w każdym stanie aplikacji (MOB-021); nad blokadą widoczny tylko ekran rozmowy (MOB-024)
- [ ] Pełnoekranowe powiadomienie na zablokowanym telefonie pozwala odebrać bez odblokowania (S24 i Redmi); czas od utworzenia nogi do pełnego ekranu w spike'u: do ok. 3 s, w trybie ograniczonym HyperOS (zabijany proces, „Ogranicz aplikacje w tle”, Autostart wyłączony) ok. 6 s — mieści się w czasie dzwonienia, ale ma zapas tylko przy rozsądnym limicie no-answer (BE-400)
- [ ] Podzbiór scenariuszy MOB-026 (tło, zablokowany ekran, ubity proces, tryby dzwonka) powtórzony na Expo 58 na S24 i Redmi (dzwonienie, odbiór) daje wyniki jak w §19.7 — przeniesione z MOB-010 (2026-12-27), wymagają BE-355…358 (ring-first backend)
- [ ] Po świadomym wylogowaniu kolejne połączenie na to identity kończy się natychmiastowym `no-answer` (SIP 480), bez dzwonienia na wylogowanym telefonie (test ręczny) — przeniesione z MOB-010 (2026-12-27), wymagają BE-355…358 (ring-first backend)
- [ ] Po zdalnym unieważnieniu sesji urządzenia telefon przestaje dzwonić, nawet gdy lokalne `unregister` się nie powiodło — przeniesione z MOB-010 (2026-12-27), wymagają BE-355…358 (ring-first backend)
- [ ] Po zmianie klucza JWT na serwerze (test na local-demo z podmienionym kluczem) pierwsze odświeżenie kończy sesję czytelnie, a serwer nie dzwoni już na to urządzenie (rodzina refresh martwa → urządzenie nieważne, BE-350); dodatkowo aplikacja bez sesji nie dzwoni po odrzuconym refresh (część ręczna kryterium `NoSessionInviteGuard`) — przeniesione z MOB-010 (2026-12-27), wymagają BE-355…358 (ring-first backend)
- [ ] Po zapisie dyspozycji z „Po rozmowie” status przechodzi na Dostępny (gdy telefon jest aktywnym kanałem i gotowy), a bez tego na Przerwa (test ręczny po prawdziwej rozmowie) — przeniesione z MOB-009/MOB-010 (2026-12-27), wymagają BE-355…358 (ring-first backend)

**Przekazane z MOB-029 ✅ (2026-12-28; test ręczny na telefonie, niezrobiony w MOB-029):**
- [ ] Z aplikacją w tle agent nie przechodzi na `OFFLINE` przed limitem ciszy tenanta i przechodzi na `OFFLINE` po jego przekroczeniu (skrócić limit przez `PATCH /api/tenants/{id}/mobile-presence-max-silence`, np. do 15 min)
- [ ] Po powrocie do aplikacji status zostaje `OFFLINE`, bo heartbeat go nie przywraca
- [ ] Przy otwartej aplikacji timer (co 5 min) utrzymuje agenta jako obecnego
- [ ] Unieważnione urządzenie jest po powrocie rejestrowane ponownie, heartbeat dostaje 204 i nie ma powtarzanych `PUT`
- [ ] Bez sieci powrót do aplikacji daje jeden nieudany heartbeat i nic więcej

**Przekazane z BE-359 ✅ (2026-12-28):** serwer sam ustawia agenta `MOBILE` w `AFTER_CONTACT` po rozmowie na telefonie i po `tenant.mobile_after_contact_seconds` (domyślnie 30 s, 0–600 s, 0 = od razu `AVAILABLE`) przywraca `AVAILABLE`; ręczna zmiana statusu wcześniej anuluje powrót; dyspozycja zostaje zaległa w `GET /api/agent/me/active-contacts`.
- [ ] Po rozmowie aplikacja pokazuje czas pracy po rozmowie i zaległą dyspozycję z `active-contacts`
- [ ] Aplikacja obsługuje zdarzenia `BUSY→AFTER_CONTACT` i `AFTER_CONTACT→AVAILABLE`; to drugie może przyjść, gdy dyspozycja jest jeszcze otwarta (formularz nie znika, dyspozycja nadal do zapisania)
- [ ] Test na telefonie: czas 0 s (od razu „Dostępny”), 30 s (powrót po czasie) oraz ręczna zmiana statusu anulująca powrót (czas ustawiany przez `PATCH /api/tenants/{id}/mobile-after-contact-seconds`)

**Powiązane (2026-12-28):** FE-221 ⬜ (web: połknięte błędy akcji rozmowy, m.in. zakończenie transferu i rozłączenie) — transfer i rozłączenie z weba, gdy agent rozmawia na telefonie. FE-210 ✅ (komunikaty błędów transferu, w tym `NO_DIAL_TARGET` i `TRANSFER_TO_MOBILE_UNSUPPORTED`).

**Uwaga z MOB-026 (2026-12-24):** na HyperOS aplikacja zainstalowana z ADB ma domyślnie Autostart wyłączony i „Oszczędzanie baterii (zalecane)”, a mimo to push i zimny start działają (także w trybie „Ogranicz aplikacje w tle”); uprawnienie pełnoekranowe było domyślnie przyznane. „Wymuś zatrzymanie” nadal nie dzwoni (zgodnie z Androidem; MOB-023, BE-400).

**Testy:** Jest: maszyna stanów połączenia; ręcznie na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-012 – Ekran rozmowy: rozłącz, wycisz, hold, głośnik/Bluetooth, `reconnecting`

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-011, BE-361 ✅
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-013, MOB-025
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Sterowanie przez `POST /calls/{id}/hangup|hold|mute` i SDK (trasy audio, zdarzenia reconnect). Transfer z telefonu poza zakresem.

**Kryteria akceptacji:**
- [ ] Stan hold/mute zgodny z serwerem po powrocie z tła
- [ ] Przełączanie słuchawka/głośnik/Bluetooth działa
- [ ] Utrata sieci pokazuje stan i kończy się reconnect albo czytelnym zakończeniem
- [ ] Rozmowa GSM w trakcie nie zostawia zawieszonego stanu

**Testy:** Jest; ręcznie (LTE/Wi-Fi/Bluetooth).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-013 – Połączenie wychodzące z karty klienta i odtwarzanie stanu rozmowy

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-008 ✅ (2026-12-25), MOB-012, BE-360 ✅ (2026-12-30), MOB-022, BE-408, BE-409, BE-410, BE-411, BE-412, BE-413 (z MOB-008: bezpieczne wyszukiwanie i historia klienta przed „Zadzwoń” z karty klienta)
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-014, MOB-015, MOB-016, MOB-018
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** „Zadzwoń” z `Idempotency-Key`, auto-akceptacja zaproszenia `intent=outbound` na pierwszym planie (zachowanie powiadomienia na Androidzie wg MOB-002), po restarcie odtworzenie trwającej rozmowy.

**Kryteria akceptacji:**
- [ ] Jedno dotknięcie = jedno połączenie (także przy powtórzeniu po błędzie sieci)
- [ ] Klient po odebraniu słyszy agenta bez ciszy
- [ ] Po zakończeniu otwiera się dyspozycja
- [ ] Połączenie wychodzące (auto-akceptacja `intent=outbound`) sprawdzone także na telefonie z HyperOS (Redmi): w MOB-026 nie testowano ścieżki wychodzącej, tylko przychodzące; tryb ograniczony i zimny start sprawdzić razem z MOB-022

**Testy:** Jest; ręcznie na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-014 – Macierz urządzeń dla rozmów (kryterium wyjścia W4)

**Typ:** Testing
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-013, BE-362, MOB-023, MOB-025
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `test-suite-expert` + właściciel (urządzenia)

**Opis:** §6.4: Android (aktualny system i telefon producenta z agresywnym oszczędzaniem baterii) × {pierwszy plan, tło, zamknięta przesunięciem, po „Wymuś zatrzymanie”, zablokowany ekran, ekran wyłączony > 30 min, po restarcie telefonu} × {Wi-Fi, LTE, zmiana sieci, Bluetooth, rozmowa GSM, Nie przeszkadzać, oszczędzanie baterii}.

**Kryteria akceptacji:**
- [ ] Wypełniona macierz z wynikami i wersjami systemów
- [ ] Każda porażka ma ticket lub udokumentowane ograniczenie
- [ ] Równoległe web + mobile: dzwoni tylko aktywny kanał
- [ ] Dwa telefony zarejestrowane na jednym koncie agenta: dzwoni wyłącznie urządzenie aktywne (osobna identity per urządzenie, ADR-18; w MOB-026 dwa telefony na jednej identity dzwoniły oba — to potwierdza wymóg routingu w BE-355 / BE-358)
- [ ] Wiersze z MOB-026 (S24 i Redmi: pierwszy plan, tło, zablokowany ekran, ubity proces, głęboki Doze wymuszony `dumpsys deviceidle force-idle`, tryb ograniczony HyperOS, „Wymuś zatrzymanie”) powtórzone na produkcyjnej aplikacji; **jeszcze nie sprawdzone:** naturalny głęboki Doze na odłączonym telefonie > 30 min (w MOB-026 tylko Doze wymuszony), inni producenci niż Samsung i Xiaomi

**Testy:** Ręczne.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-015 – Rekordy kampanii: dzwoń / pomiń (MANUAL) i oferty PROGRESSIVE

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-013, BE-364, BE-365, BE-367
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W5
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Uwaga 2026-12-31:** po BE-433 ✅ dialer progresywny sam dzwoni na telefon; część o ofertach PROGRESSIVE zależy od decyzji o zakresie BE-365. Zdarzenie `CALL_OFFER_WITHDRAWN` jest w modelu WS aplikacji.

**Opis:** Lista rekordów, wybór powodu pominięcia, ekran oferty z odliczaniem.

**Założenie do potwierdzenia (§14 pyt. 5):** oferta tylko przy aplikacji na pierwszym planie.

**Kryteria akceptacji:**
- [ ] Wygasła oferta znika i nie da się jej przyjąć
- [ ] Pominięcie wymaga powodu
- [ ] Podwójne dotknięcie „Dzwoń” nie tworzy dwóch połączeń

**Testy:** Jest + RNTL.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-016 – Callbacki: lista, zadzwoń, przełóż, anuluj, utwórz i lokalne przypomnienia

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-013, BE-366
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W5
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Uwaga 2026-12-31:** po BE-433 ✅ oddzwonienie w terminie dzwoni na telefon automatycznie; „zadzwoń teraz” (BE-366) pozostaje.

**Opis:** Istniejące `/api/dialer/callbacks`, `/api/contacts/{id}/callback`, `/api/callbacks/manual` + „zadzwoń teraz”. Przypomnienie jako lokalne powiadomienie, synchronizowane z listą.

**Założenie do potwierdzenia (§14 pyt. 5):** bez pushy z backendu — przypomnienie tylko lokalne.

**Kryteria akceptacji:**
- [ ] Przypomnienie o terminie działa przy zamkniętej aplikacji
- [ ] Przełożenie/anulowanie aktualizuje powiadomienie; wylogowanie usuwa wszystkie
- [ ] Treść powiadomienia bez imienia, nazwiska i pełnego numeru

**Testy:** Jest (planowanie przypomnień); ręcznie.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-017 – Ekrany SMS i e-mail do klienta

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-008 ✅ (2026-12-25), BE-368, BE-370 ✅, BE-391 ✅
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Powiązane:** BE-401 (limity czasu SMTP; Should Have, przed MOB-017)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W6
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Z karty klienta; szablony e-mail z `/api/email-templates`; bez załączników i szablonów SMS. E-mail: `POST /api/email/messages/outbound` z `customerId` i polem `bodyText` (zwykły tekst; serwer escapuje i bierze adres z karty klienta, `toAddress` opcjonalny i musi być na karcie); NIE używać `bodyHtml` (to HTML webu). Jedno z pól treści, nie oba (BE-370).

**Założenie do potwierdzenia (§14 pyt. 10):** brak zgody blokuje wysyłkę SMS z wyjaśnieniem.

**Kryteria akceptacji:**
- [ ] Licznik znaków/segmentów SMS
- [ ] Błąd wysyłki zachowuje treść; ponowienie nie duplikuje
- [ ] Wysłane wiadomości pojawiają się w historii

**Testy:** Jest + RNTL.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-018 – Wymuszenie aktualizacji, dostępność i crash reporting bez PII

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-009 ✅ (2026-12-26), MOB-013, BE-371 ✅
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W7
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Ekran blokujący poniżej minimalnej wersji (nie przerywa trwającej rozmowy), czytnik ekranu TalkBack i rozmiary dotyku, raportowanie awarii z filtrowaniem danych osobowych.

**Kryteria akceptacji:**
- [ ] Stara wersja widzi ekran aktualizacji; trwająca rozmowa nie jest przerywana
- [ ] Kluczowe ścieżki obsługiwalne z TalkBack
- [ ] Raport testowej awarii nie zawiera numerów, nazwisk ani tokenów

**Testy:** Jest; ręcznie.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-019 – E2E Maestro i pełna macierz urządzeń (bramka wydania)

**Typ:** Testing
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-014, MOB-015, MOB-016, MOB-017, MOB-018
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-020
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W7
**Agent:** `test-suite-expert`

**Opis:** Maestro na emulatorze Android (logowanie, status, klient, dyspozycja, SMS); powtórzona macierz z MOB-014 (Android) rozszerzona o akcje wychodzące; kryteria §12 planu.

**Kryteria akceptacji:**
- [ ] Scenariusze Maestro przechodzą
- [ ] Wszystkie kryteria §12 planu odhaczone z dowodem
- [ ] Build **release** (z R8 / minifikacją) sprawdzony na telefonie z połączeniem przychodzącym (znany problem SDK 1.9.0: crash przy pierwszym połączeniu przychodzącym; R36-19)
- [ ] Regresja web: `mvn verify -pl app`, testy frontendu

**Testy:** Maestro + ręczne.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-020 – Publikacja: Google Play, deklaracje uprawnień, closed testing, dokumentacja

**Typ:** Release
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-019, MOB-005 (workflow `mobile-release`), BE-372, BE-405 (twardy limit sesji mobilnej 180 dni; DB-131 → BE-405, dodane 2026-12-24)
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W7
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert` + właściciel (konta)

**Opis:** §10 planu (Google Play): `USE_FULL_SCREEN_INTENT` (deklaracja, R36-14), foreground service `microphone`, Data safety, polityka prywatności, konto demo z opisem wywołania połączenia, instrukcja dla agentów (oszczędzanie baterii producentów, „Wymuś zatrzymanie” — po nim telefon nie dzwoni do ponownego otwarcia aplikacji, „Nie przeszkadzać” — agent nic nie usłyszy i nie zobaczy, uprawnienie pełnoekranowe; treść zgodna z ostrzeżeniami z MOB-023); lista zależności SDK i łatki natywnej (ADR-24) w dokumentacji wydania. Wymaga konta organizacji Google Play (D-U-N-S, R36-15).

**Dopiski po MOB-005 (2026-12-24):** workflow `.github/workflows/mobile-release.yml` istnieje, ale bez sekretów daje tylko artefakt testowy (`…-TEST-debug-signed`); prawdziwy klucz upload wchodzi tu (decyzja właściciela). Kolejność: (1) przed podpisem produkcyjnym jedna próba `mobile-release` z jednorazowym keystore z `keytool -genkeypair`, ustawionym jako sekrety (sprawdza całą ścieżkę podpisu bez ryzyka dla prawdziwego klucza); (2) sekrety `CC_UPLOAD_*` przenieść do GitHub Environment `android-release` z wymaganymi recenzentami i ograniczeniem do gałęzi `main`; (3) wyzwalanie tagiem odłożone tutaj (tagi `v*` należą do release-please), na razie `workflow_dispatch`; (4) AAB jest na razie tylko `arm64-v8a` — zdecydować o ABI dla Google Play (np. dodać `x86_64`/`armeabi-v7a`).

**Założenie do potwierdzenia (§14 pyt. 1):** rekomendacja: zamknięte testy → publiczna z logowaniem B2B (konto organizacji).
**Założenie do potwierdzenia (§14 pyt. 14):** minimalna wersja Androida wg minimum Expo/SDK (`minSdk` 24).

**Kryteria akceptacji:**
- [ ] Build w closed testing Google Play
- [ ] Konfiguracja buildu release: reguły keep dla SDK Twilio (albo minifikacja wyłączona dla SDK) — znany problem 1.9.0 z R8 (R36-19); sprawdzone przed pilotażem (MOB-019)
- [ ] Akceptacja w Google Play (deklaracje zatwierdzone)
- [ ] README `mobile/` i instrukcja wydania
- [ ] Próba `mobile-release` z jednorazowym keystore (`keytool -genkeypair`) przeszła przed użyciem prawdziwego klucza; `CC_UPLOAD_*` w GitHub Environment `android-release` (wymagani recenzenci, tylko gałąź `main`); ABI w AAB dla Google Play zdecydowane

**Testy:** Ręczne (recenzja sklepów).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-021 – Dzwonek połączeń przychodzących: natywna łatka SDK Twilio (ADR-24)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** MOB-004 ✅ (2026-12-24), MOB-003 ✅ (2026-12-24; warunkowo od 2026-12-23)
**Status:** ⬜ Do zrobienia (założony 2026-12-22, ze spike'u W0; MOB-004 ✅ 2026-12-24)
**Blokuje:** MOB-011, MOB-022
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert` (kod natywny Kotlin/Java w łatce)

**Opis:** SDK Twilio Voice (1.8.2, potwierdzone na 1.9.0; produkcja: 1.9.x) na Androidzie nie ma użytecznego dzwonka (blokada ze spike'u W0: kanał powiadomienia z dźwiękiem `silent`; właściwy dzwonek to `SoundPool` z `USAGE_VOICE_COMMUNICATION` po `AudioSwitch.activate()`, czyli w słuchawce, zatrzymywany przez pełnoekranową intencję — właściciel słyszał „jeden sygnał”). Produkcyjna wersja sprawdzonej łatki (`patch-package`, plik w `mobile/patches/`, nakładany w `postinstall`; spike: klasa `SpikeRinger`): domyślny dzwonek telefonu (`RingtoneManager`, na końcu dzwonek z zasobów SDK) przez `MediaPlayer` z `USAGE_NOTIFICATION_RINGTONE` w pętli + powtarzana wibracja (`VibrationAttributes.USAGE_RINGTONE`), zgodnie z trybem dzwonka (normalny = dźwięk + wibracja, wibracje = tylko wibracja, cichy = nic), **bez** omijania „Nie przeszkadzać”; `AudioSwitch.activate()` przeniesione z `incomingCall` do akceptacji (`deactivate()` nie wywoływane przy odrzuceniu/anulowaniu, gdy nic nie aktywowano); dzwonek nie jest zatrzymywany przez ścieżkę pełnoekranową ani dotknięcie powiadomienia; zatrzymanie przy odebraniu (JS, powiadomienie, brak zgody na mikrofon), odrzuceniu, anulowaniu / braku odpowiedzi, `onConnected` / `onConnectFailure` / `onDisconnected`, zdjęciu powiadomienia, `VoiceService.onDestroy`; drugie zaproszenie najpierw wycisza poprzednie; bezpiecznik 120 s. Dzwonek musi być natywny: przy ubitej aplikacji JS nie startuje.

**Wymagania ponad spike:** (1) nie uruchamiać dzwonka dla zaproszeń z `customParameters.intent=outbound` (spike R6: jedna wibracja przy każdym auto-akceptowanym wychodzącym; parametr czytany natywnie w `VoiceService.incomingCall`) — wspólnie z MOB-022; (2) przycisk głośności / zasilania wycisza dzwonek; (3) audio focus: Android 15+/17 („AudioHardening”) odmawia focusu aplikacji w tle (żądanie zwraca 0), ale odtwarzanie działa — brak focusu nie jest błędem; **potwierdzone na HyperOS (Redmi, Android 16, MOB-026):** `requestAudioFocus` zwraca 1 na pierwszym planie, a 0 w tle i przy ubitym procesie — dzwonek gra, ale inna aplikacja (muzyka) nie jest wyciszana; nie traktować tego jako błędu i nie obiecywać agentowi wyciszenia innych dźwięków; (4) SDK przypięte do sprawdzonej wersji, test dzwonka po każdej aktualizacji SDK (R36-16), opis łatki i procedury aktualizacji w README `mobile/`, rozważyć zgłoszenie problemu / PR do Twilio; (5) nie opierać logiki na zdarzeniu `notificationTapped` (bywa emitowane bez dotknięcia). Wersja SDK: **1.9.x, dokładna, przypięta** (decyzja właściciela 2026-12-22, ADR-16); port łatki na 1.9.0 sprawdzony na S24 (zmiany tylko w `VoiceApplicationProxy`); kod 1.9.0 do uwzględnienia w łatce: ścieżka pełnoekranowa przez aktywność pośredniczącą, `notificationTapped` tylko po uwidocznieniu aplikacji.

**Kryteria akceptacji:**
- [ ] Telefon dzwoni (domyślny dzwonek, w pętli) i wibruje w stanach: aplikacja w tle, zablokowany ekran, ubity proces (nie „Wymuś zatrzymanie”); sprawdzone na słuch na S24 i telefonie drugiej klasy z bramki MOB-003 (Redmi / HyperOS: wynik ze spike'u w `EPIC-36-PLAN.md` §19.7 — powtórzyć na produkcyjnej łatce)
- [ ] Dzwonek podąża za głośnością dzwonka systemu (na Redmi ustawioną na 1/15 był cichy — to nie błąd łatki; wskazówka dla agenta: MOB-027) oraz za trybem dzwonka na HyperOS: „Tryb cichy” z wyłączonymi „Wibracjami w trybie cichym” system zgłasza aplikacji jako `RINGER_MODE_VIBRATE`, łatka uruchamia wibrację, a HyperOS ją tłumi — zachowanie systemu, bez zmian w łatce
- [ ] Tryb dzwonka (normalny / wibracje / cichy) zmienia zachowanie; „Nie przeszkadzać” nie jest omijane (R36-17)
- [ ] Dzwonek cichnie po odebraniu, odrzuceniu, anulowaniu, braku odpowiedzi, błędzie połączenia, po naciśnięciu przycisku głośności/zasilania i po 120 s; po odebraniu jest dwukierunkowe audio (głos w słuchawce / zgodnie z trasą audio)
- [ ] Zaproszenie `intent=outbound` nie wywołuje ani dźwięku, ani wibracji
- [ ] `patch-package` stosowany w `postinstall`, CI sprawdza, że łatka nakłada się na przypiętą wersję SDK (job `mobile`, MOB-005); procedura po aktualizacji SDK opisana

**Testy:** Jednostkowe części logiki w Kotlinie tam, gdzie się da (stan dzwonka, zatrzymania); ręcznie na urządzeniach, na słuch (scenariusze R3–R7 ze spike'u: `EPIC-36-PLAN.md` §19).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-022 – Auto-akceptacja nogi `intent=outbound`: odporna, natywna w SDK

**Typ:** Feature
**Priorytet:** Must Have (**obowiązkowe**, nie opcjonalne: test W6 na 1.9.0 + łatka, 2026-12-22)
**Złożoność:** M
**Zależy od:** MOB-021
**Status:** ⬜ Do zrobienia (założony 2026-12-22, ze spike'u W0)
**Blokuje:** MOB-013
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** ADR-20 zostaje (spike MOB-002, S24: `accept()` w JS 4 ms po zaproszeniu, `connected` po 0,77 s, bez heads-up i bez pełnego ekranu; `voice.connect()` niepotrzebne). Podejście z JS ma luki: zaproszenie odebrane w tle nie jest akceptowane po powrocie aplikacji (deduplikacja), przy zimnym starcie `AppState` nie jest jeszcze `active`, możliwe podwójne `accept()` przy synchronizacji zdarzenia i `getCallInvites()`. Produkcja: akceptacja zaproszeń z `customParameters.intent=outbound` robiona natywnie w tej samej łatce SDK co dzwonek (MOB-021; bez dzwonka i bez wibracji), z ochroną przed podwójnym `accept()` i regułą, kiedy zaproszenie jest jeszcze ważne (np. odrzucone, gdy minęło więcej niż kilka sekund od utworzenia nogi lub gdy użytkownik nie zainicjował wychodzącego). JS tylko dostaje zdarzenie `connected`. Zaproszenia bez `intent=outbound` zachowują się jak dzwonek z MOB-021.

**Dowód z 1.9.0 + łatka (2026-12-22, S24):** telefon zablokowany, aplikacja w tle → dzwonek poprawnie pominięty, ale auto-akceptacja w JS pominięta (`app=background`), a zaproszenia nie oceniono ponownie po tym, jak ścieżka pełnoekranowa uaktywniła aplikację → Twilio `no-answer` po 25 s, agent bez żadnego sygnału (cichy błąd). Aplikacja na ekranie: auto-akceptacja działa (`accept()` po 163 ms, `connected` po 0,7 s, bez dzwonka, sygnału i wibracji). Dlatego akceptacja musi być natywna i działać niezależnie od stanu ekranu i aplikacji; do tego siatka bezpieczeństwa w backendzie (BE-360 / BE-400): noga agenta `intent=outbound` nieodebrana w ciągu kilku sekund → błąd do agenta / aplikacji, nie ciche czekanie.

**Kryteria akceptacji:**
- [ ] Wychodzące (`intent=outbound`) łączy się bez dzwonka, wibracji i pełnego ekranu, z aplikacją na pierwszym planie i po zimnym starcie aplikacji
- [ ] **Natywna auto-akceptacja działa przy zablokowanym telefonie i aplikacji w tle lub ubitej** (scenariusz W6 ze spike'u: `connected` po ok. 1 s, bez `no-answer`); nie zależy od `AppState` ani od JS
- [ ] Zaproszenie odebrane w tle nie zostaje „zawieszone”: jest zaakceptowane albo jednoznacznie odrzucone, a backend dostaje spójny callback nogi agenta
- [ ] Brak podwójnego `accept()` (test zdarzenie + `getCallInvites()` w jednym wyścigu)
- [ ] Zaproszenie bez `intent=outbound` nie jest auto-akceptowane
- [ ] Natywna auto-akceptacja sprawdzona także na Redmi (HyperOS): ubity proces i tryb ograniczony („Ogranicz aplikacje w tle”, Autostart wyłączony), gdzie zimny start od pusha trwał do ok. 6 s (MOB-026 testował tylko ścieżkę przychodzącą)

**Testy:** Jest (logika po stronie JS: mock SDK); ręcznie na urządzeniach (pierwszy plan, tło, zimny start).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-023 – Gotowość telefonu do dzwonienia: „Nie przeszkadzać”, pełny ekran, oszczędzanie baterii, „Wymuś zatrzymanie”

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-007, MOB-010
**Status:** ⬜ Do zrobienia (założony 2026-12-22, ze spike'u W0; decyzja właściciela o „Nie przeszkadzać” z 2026-12-22)
**Blokuje:** MOB-014
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`clarify`, `harden`)

**Opis:** Aplikacja sprawdza i pokazuje agentowi, że telefon może nie zadzwonić (wnioski spike'u W0, R36-14, R36-17, R36-18): (1) **„Nie przeszkadzać”** (decyzja właściciela 2026-12-22): respektujemy DND, nie prosimy o uprawnienie do jego omijania; gdy agent jest „dostępny” (lub próbuje być) przy włączonym DND, wyraźne ostrzeżenie z prowadzeniem do ustawień; odczyt stanu DND/trybu dzwonka (`NotificationManager.getCurrentInterruptionFilter()`, tryb dzwonka); z DND agent nie dostaje dźwięku, wibracji ani włączenia ekranu, mimo że Twilio zgłasza `ringing`. (2) **Uprawnienie pełnoekranowe (Android 14+):** `NotificationManager.canUseFullScreenIntent()` przy starcie i po wznowieniu; przy odmowie pojawia się tylko mała plakietka bez przycisków i odebranie wymaga odblokowania (w spike'u ok. 18 s) — ostrzeżenie i przycisk do odpowiedniego ustawienia systemowego. (3) **Oszczędzanie baterii producenta** i **„Wymuś zatrzymanie”**: instrukcja przy pierwszym uruchomieniu; po „Wymuś zatrzymanie” telefon nie dzwoni do ponownego otwarcia aplikacji (rejestracja zostaje ważna), czego aplikacja nie wykryje — wykrywa to backend (BE-400); aplikacja po ponownym otwarciu odświeża stan i pokazuje, że była nieosiągalna, jeśli backend to zgłosi. Teksty `pl/en/de/uk`; ten sam komplet ostrzeżeń w instrukcji z MOB-020. **Po MOB-026 (HyperOS, 2026-12-24):** instrukcja dla Xiaomi / HyperOS: aplikacja po instalacji ma domyślnie Autostart wyłączony i „Oszczędzanie baterii (zalecane)”, a mimo to dzwoni także w trybie „Ogranicz aplikacje w tle” (do ok. 3 s dłuższy start), więc te ustawienia są zalecane, nie warunkiem; jedyny stan, w którym telefon na pewno nie dzwoni, to „Wymuś zatrzymanie” (do ponownego otwarcia aplikacji). Ostrzeżenie o „Wymuś zatrzymanie” i komunikat po ponownym otwarciu już tu są (ta sama obsługa po stronie backendu: BE-400). Wskazówkę o głośności dzwonka robi MOB-027.

**Kryteria akceptacji:**
- [ ] Przy włączonym DND i statusie „dostępny” widoczne ostrzeżenie z przejściem do ustawień; aplikacja nie prosi o omijanie DND
- [ ] Przy odmowie uprawnienia pełnoekranowego widoczne ostrzeżenie i przejście do ustawienia; ostrzeżenie znika po przyznaniu, bez restartu
- [ ] Onboarding zawiera krótkie instrukcje: oszczędzanie baterii producenta i „Wymuś zatrzymanie”
- [ ] Ostrzeżenia mają `pl`, `en`, `de`, `uk`, są dostępne (czytnik ekranu, kontrast), nie blokują pracy

**Testy:** Jest (maszyna stanów ostrzeżeń, mock modułu natywnego); ręcznie na urządzeniach (DND, odmowa pełnego ekranu).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-024 – Prywatność ekranu blokady: nad blokadą tylko ekran rozmowy

**Typ:** Feature / Bezpieczeństwo
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-004 ✅ (2026-12-24)
**Status:** ⬜ Do zrobienia (założony 2026-12-22, ze spike'u W0; MOB-004 ✅ 2026-12-24)
**Blokuje:** MOB-011
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** (SDK 1.9.x: opcje pluginu Expo `launcherWindowFlags` i `launcherPermissionPrompt`, domyślnie `true`, decydują o fladze nad blokadą i prośbie o uprawnienie — uwzględnić przy wyborze rozwiązania.) `MainActivity` w SDK 1.8.2 ma na stałe `FLAG_SHOW_WHEN_LOCKED` i `FLAG_KEEP_SCREEN_ON`: podczas połączenia cała aplikacja (karty klientów, historia) jest widoczna i używalna bez odblokowania (potwierdzone zrzutem w spike'u). Produkcja pokaże dane klientów (R36-06). Wymagane: nad blokadą wolno pokazać wyłącznie ekran połączenia (odbierz/odrzuć, w rozmowie rozłącz/wycisz) z minimalnymi danymi (kolejka + zamaskowany numer, §14 pyt. 4); pozostała nawigacja i ekrany z danymi wymagają odblokowania telefonu (np. osobna aktywność ekranu połączenia z flagą `showWhenLocked`, zdejmowanie flag w głównej aktywności, albo `setShowWhenLocked(false)` poza rozmową; rozwiązanie wybiera implementacja). `FLAG_KEEP_SCREEN_ON` tylko na czas rozmowy.

**Kryteria akceptacji:**
- [ ] Przy zablokowanym telefonie podczas połączenia widoczny jest tylko ekran połączenia; próba przejścia dalej (np. do karty klienta) wymaga odblokowania
- [ ] Po zakończeniu rozmowy aplikacja nie jest dostępna bez odblokowania; ekran nie zostaje włączony bez końca
- [ ] Odebranie z zablokowanego ekranu nadal działa bez odblokowania (kryterium MOB-011)
- [ ] Zrzut ekranu z zablokowanego telefonu nie zawiera imienia i nazwiska klienta ani danych z karty
- [ ] Sprawdzone na obu telefonach (S24 i Redmi / HyperOS): na Redmi pełnoekranowe powiadomienie dało się odebrać bez odblokowania (MOB-026), więc to samo dotyczy ograniczenia widoku nad blokadą

**Testy:** Ręcznie na urządzeniach (zablokowany ekran, odebranie, rozmowa, powrót); Jest dla logiki wyboru ekranu.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-025 – Utrata sieci w rozmowie: heartbeat na `/ws-native` i raport kodu `disconnected` (ADR-23)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-012, MOB-007, BE-399
**Status:** ⬜ Do zrobienia (założony 2026-12-22, ze spike'u W0; decyzja właściciela R36-09 z 2026-12-21)
**Blokuje:** MOB-014
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`harden`)

**Opis:** Część aplikacyjna ADR-23. (1) W trakcie aktywnej rozmowy aplikacja utrzymuje heartbeat STOMP na `/ws-native` także w tle (proces trzyma foreground service SDK; do zmierzenia na urządzeniach), tak aby backend mógł wykryć utraconego agenta (BE-399). (2) Po odzyskaniu sieci aplikacja zgłasza backendowi kod błędu zakończenia połączenia (`disconnected`, spike: 31530 po ok. 25 s długiej utraty), żeby próba została poprawnie sklasyfikowana. (3) UI: stan `reconnecting` (SDK `reconnecting` 53001/53405 → `reconnected`) i czytelne zakończenie, gdy rozmowa została zdjęta przez backend (informacja dla agenta, że klient dostał komunikat i wraca do kolejki z priorytetem — decyzja 2026-12-22, Q-17 zamknięte). Zmierzone w spike'u: przełączenie Wi-Fi → dane i przerwa 10 s nie przerywają rozmowy.

**Kryteria akceptacji:**
- [ ] W rozmowie heartbeat idzie co ustalony interwał, także przy aplikacji w tle i zablokowanym ekranie
- [ ] Po utracie sieci dłuższej niż N (30 s, decyzja 2026-12-22, Q-16) i powrocie aplikacja zgłasza kod `disconnected`; agent widzi, że rozmowa została zakończona i co stało się z klientem
- [ ] Przełączenie Wi-Fi → dane i przerwa 10 s nie wywołują fałszywego zgłoszenia utraty
- [ ] Zgłoszenie jest idempotentne (powtórzenie po ponownym połączeniu nie zmienia stanu)

**Uwaga z MOB-026:** heartbeat w tle nie był sprawdzany na Redmi (HyperOS). Zmierzyć go na tym telefonie przy zablokowanym ekranie i w trybie ograniczonym („Ogranicz aplikacje w tle”), bo producent może ograniczać pracę procesu w tle bardziej niż Samsung.

**Testy:** Jest (maszyna stanów połączenia, mock SDK i WS); ręcznie na urządzeniach (`svc wifi/data` przez adb, przerwy 10 s i 90 s; także Redmi z HyperOS).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

---

### MOB-026 – Test na drugim telefonie innego producenta: warunek przed startem W3

**Typ:** Spike / test na urządzeniu
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** MOB-003 (warunkowo zaliczona 2026-12-23, od 2026-12-24 ✅); test używa łatki dzwonka ze spike'u (ADR-24), nie ticketu MOB-021 (unikamy cyklu: MOB-021 zależy od MOB-004, a ten od MOB-026)
**Status:** ✅ Zrobione 2026-12-24 (test właściciela z agentem na Xiaomi Redmi Note 14 Pro+ 5G, HyperOS 3.0, Android 16, 09:30–09:57; decyzja właściciela: **GO dla W3**; założony 2026-12-23). Wyniki: `EPIC-36-PLAN.md` §19.7
**Blokuje:** MOB-004 (a przez niego całą falę W3 i dalsze)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W0 (warunek przed W3)
**Agent:** `claude` / `general-purpose` (test ręczny na urządzeniu) ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** Pozostałe kryteria bramki MOB-003 przeniesione do osobnego ticketu: spike W0 był na jednym telefonie (Samsung Galaxy S24, Android 17). Test na telefonie innego producenta z agresywnym oszczędzaniem baterii trzeba zrobić **przed startem W3**, bo dopiero wynik może zmienić założenia aplikacji. Jeśli drugi telefon zawiedzie, poprawki mają dotyczyć aplikacji, łatki SDK lub konfiguracji (nie backendu): backend i baza (W1–W2) są niezależne od zachowania konkretnego telefonu. Ryzyko resztkowe: jeśli drugi telefon nie potrafi niezawodnie dzwonić w tle, może zmienić się decyzja produktowa o obsługiwanych urządzeniach (`EPIC-36-PLAN.md` §19.6, R36-01); wykonana praca backendowa pozostaje ważna.

**Kryteria akceptacji:**
- [x] Wynik testu na drugim telefonie (innego producenta, agresywne oszczędzanie baterii), z SDK 1.9.x + łatką: powtórzone próby dzwonienia (pierwszy plan, tło, zablokowany ekran, ubity proces), dzwonek z łatką (ADR-24: dźwięk, wibracja, zatrzymanie przy odebraniu/anulowaniu), głęboki Doze, pełnoekranowe powiadomienie, „uśpione aplikacje” producenta; wyniki wpisane do `EPIC-36-PLAN.md` §19.7 (tabela stan × telefon). **Wynik:** Xiaomi Redmi Note 14 Pro+ dzwoni (dzwonek + wibracja, pełny ekran) w pierwszym planie, w tle, na zablokowanym ekranie, po ubiciu procesu, przy wymuszonym głębokim Doze i w trybie ograniczonym HyperOS (czas do dzwonka 1–6 s); nie dzwoni tylko po „Wymuś zatrzymanie” (zgodnie z Androidem, jak S24). **Nie zrobiono (decyzja właściciela):** naturalny Doze na odłączonym telefonie > 30 min
- [x] Ponownie sprawdzone tryby dzwonka VIBRATE/SILENT i „Nie przeszkadzać” (R7) na SDK 1.9.x + łatka (na S24 testowane na 1.8.2): tryb normalny = dźwięk + wibracja; wibracje = tylko wibracja; „Tryb cichy” HyperOS z wyłączonymi „Wibracjami w trybie cichym” = system zgłasza VIBRATE, wibracja uruchomiona przez łatkę jest tłumiona przez HyperOS (bez zmian w łatce); „Nie przeszkadzać” = aplikacja widzi SILENT, brak dźwięku i wibracji, pełny ekran nadal się pokazuje
- [x] Decyzja (właściciel, 2026-12-24): **GO dla W3**; poprawki w aplikacji / łatce / konfiguracji nie są potrzebne, lista obsługiwanych urządzeń bez zmian (przy braku niezawodnego dzwonienia w tle byłaby decyzja właściciela o liście urządzeń — nie zaszła)
- [x] Tickety W2 i W4 przejrzane ponownie po drugim telefonie (BE-356, BE-357, BE-358, BE-399, BE-400, MOB-011, MOB-013, MOB-014, MOB-021…MOB-025) i poprawione: dopiski w BE-355, BE-356, BE-358, BE-400, MOB-011, MOB-013, MOB-014, MOB-021, MOB-022, MOB-023, MOB-024, MOB-025; nowy MOB-027; BE-357 i BE-399 bez zmian
- [x] Zaktualizowane R36-01 w `EPIC-36-PLAN.md` (status mitygacji: Xiaomi sprawdzone, ryzyko resztkowe — inni producenci, naturalny Doze, „Wymuś zatrzymanie”) i `ARCHITECTURE.md` §12
- [x] Sprzątanie: usunięta aplikacja TwiML `cc-mobile-spike` z konta deweloperskiego (2026-12-24; założona tylko na spike; Push Credential i klucz API dla developmentu zostają)

**Testy:** Nie dotyczy (test ręczny na urządzeniu, dokumentacja).

**Definicja ukończenia (DoD):** kryteria spełnione, wyniki udokumentowane, decyzja zapisana.

---

### MOB-027 – Wskazówka o głośności dzwonka: agent wie, że telefon będzie cichy

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** MOB-023
**Status:** ⬜ Do zrobienia (założony 2026-12-24, z obserwacji w MOB-026)
**Blokuje:** MOB-014
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`clarify`)

**Opis:** W MOB-026 dzwonek z łatki (ADR-24) podążał za głośnością dzwonka systemu: telefon ustawiony na 1/15 dzwonił bardzo cicho, choć wszystko działało poprawnie (push, pełny ekran, wibracja). Agent, który ma głośność dzwonka na zero albo blisko zera, przegapi rozmowę, a backend zobaczy `ringing` (BE-357 skończy to jako brak odpowiedzi). Aplikacja czyta głośność dzwonka (`AudioManager.getStreamVolume(STREAM_RING)` względem `getStreamMaxVolume`) przy starcie, po wznowieniu i przy zmianie statusu agenta na „dostępny” i pokazuje ostrzeżenie (nie blokujące) z podpowiedzią, jak ją podnieść; ostrzeżenie dodaje się do zestawu z MOB-023 (DND, pełny ekran, oszczędzanie baterii) i znika bez restartu po zmianie. Nie zmieniamy głośności sami i nie prosimy o dodatkowe uprawnienia. Próg „za cicho” (np. poniżej 30%) jest ustawieniem w aplikacji; przy trybie dzwonka „wibracje” lub „cichy” obowiązuje to, co robi MOB-023 (odczyt trybu dzwonka).

**Kryteria akceptacji:**
- [ ] Przy głośności dzwonka poniżej progu i statusie „dostępny” widoczne ostrzeżenie z podpowiedzią; po podniesieniu głośności znika bez restartu
- [ ] Aplikacja nie zmienia głośności i nie prosi o dodatkowe uprawnienia
- [ ] Ostrzeżenie ma `pl`, `en`, `de`, `uk`, jest dostępne (czytnik ekranu, kontrast), nie blokuje pracy
- [ ] Dołączone do instrukcji z MOB-020 (jedno zdanie o głośności dzwonka)

**Testy:** Jest (maszyna stanów ostrzeżeń, mock modułu natywnego); ręcznie na urządzeniach (głośność 0, 1/15, połowa, max).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-028 – CI: podbicie akcji GitHub i dependabot dla `github-actions`

**Typ:** Chore (utrzymanie)
**Priorytet:** Could Have (nie blokuje EPIC-36)
**Złożoność:** S
**Zależy od:** MOB-005
**Status:** ⬜ Do zrobienia (założony 2026-12-24, decyzja właściciela po code review MOB-005)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3 (poza ścieżką krytyczną)
**Agent:** `claude` / `general-purpose`

**Opis:** Wszystkie workflow w repozytorium używają akcji `actions/*@v4` (m.in. `actions/checkout`, `actions/setup-node`), a aktualne wersje główne to v6–v7. Podbić je osobnym PR-em we wszystkich workflow (`ci.yml`, `release.yml`, `mobile-release.yml` i pozostałe w `.github/workflows/`), zachowując akcje firm trzecich przypięte do pełnego SHA (z komentarzem z wersją). Dodać `.github/dependabot.yml` z ekosystemem `github-actions` (co tydzień), żeby podbicia przychodziły same. Sprawdzić, czy runtime Node akcji nie jest przestarzały (ostrzeżenia w logach przebiegów) i czy nowe wersje nie zmieniają zachowania `upload-artifact`/`download-artifact` (artefakt `mobile-dev-debug-apk`). Wyniki code review MOB-005 (`CR-FRONTEND.md`) zalecały osobny ticket, bo podbicie w całym repozytorium wykracza poza zakres MOB-005.

**Kryteria akceptacji:**
- [ ] Wszystkie akcje `actions/*` w `.github/workflows/` w aktualnych wersjach głównych; akcje firm trzecich przypięte do pełnego SHA
- [ ] `.github/dependabot.yml` z `package-ecosystem: github-actions`, harmonogram tygodniowy
- [ ] `actionlint` czysty; pełny przebieg CI zielony (Backend, Frontend, Mobile), w tym `upload-artifact`/`download-artifact` w jobach mobile
- [ ] Brak ostrzeżeń o przestarzałym runtime Node w logach przebiegu

**Testy:** Przebieg CI na PR; `actionlint`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

---

### MOB-029 – Aplikacja: sygnał obecności przy powrocie na pierwszy plan

**Typ:** Feature
**Priorytet:** Must Have (przed MOB-011)
**Złożoność:** S
**Zależy od:** BE-358 ✅ (2026-12-28), MOB-007 ✅, MOB-010 ✅
**Status:** ✅ Zrobione (2026-12-28, gałąź `feature/epic36-mobile-heartbeat`; założony 2026-12-28, z BE-358)
**Blokuje:** MOB-011
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4 (przygotowanie do MOB-011)
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** BE-358 ✅ liczy obecność agenta mobilnego z `last_seen_at` urządzenia i limitu ciszy tenanta (domyślnie 8 h, 15 min – 24 h). Dziś aplikacja dotyka `last_seen_at` tylko przy `PUT` rejestracji i `POST voice-token/mobile`, więc bez nowego sygnału agent z aplikacją w tle odpadłby na `OFFLINE` po limicie. Aplikacja wywołuje `POST /api/agent/me/mobile-devices/{installationId}/heartbeat` (204; zapis ograniczony po stronie serwera do jednego na 60 s, `mobile-device.last-seen-write-interval`) przy każdym powrocie `AppState` na pierwszy plan i, opcjonalnie, w timerze na pierwszym planie (nie częściej niż co 60 s). Heartbeat NIE przywraca statusu po `OFFLINE` wywołanym ciszą: po powrocie aplikacja pokazuje `OFFLINE` i agent ustawia status sam (jak w MOB-007/MOB-010).

**Kryteria akceptacji:**
- [x] Heartbeat wywoływany przy każdym przejściu `AppState` do `active` (z `installationId` zapisanego przy rejestracji z MOB-010) i, jeśli włączony timer, co najwyżej raz na 60 s na pierwszym planie; bez ponowień w pętli przy błędzie sieci
- [x] Odpowiedź 403 `MOBILE_DEVICE_NOT_ACTIVE` (urządzenie unieważnione albo niezarejestrowane) → ponowna rejestracja przez `PUT`, potem jedna ponowna próba heartbeatu; przy kolejnym błędzie ścieżka z MOB-006/MOB-010 (bez pętli)
- [x] Brak danych osobowych w logach (bez tokenów, `installationId` skrócony lub pominięty)
- [x] Test jednostkowy na mocku `AppState` i klienta HTTP: wywołanie przy powrocie, brak wywołania w tle, obsługa 403 z ponowną rejestracją, brak pętli
- [ ] Test ręczny na telefonie (łączy się z MOB-011): aplikacja w tle nie przechodzi na `OFFLINE` przed limitem ciszy tenanta i przechodzi po jego przekroczeniu (skrócony limit przez `PATCH /api/tenants/{id}/mobile-presence-max-silence`) — NIE zrobione w MOB-029, przeniesione do MOB-011 (zob. „Przekazane z MOB-029”)

**Testy:** Jest (zachowanie przy `AppState`, 403, brak pętli); ręcznie na telefonie w MOB-011; `npm run lint`, typecheck.

**Wynik (2026-12-28):**
- **Co dodaje MOB-029:** nowa klasa `PresenceHeartbeat` (`mobile/src/features/voice/presence-heartbeat.ts`), podpięta w `voice.ts` w `startVoice`, oraz `device-api.sendHeartbeat` → `POST /api/agent/me/mobile-devices/{installationId}/heartbeat`.
- **Kiedy wysyła:** przy każdym powrocie `AppState` na pierwszy plan (`isForeground` = wszystko poza `background`; `inactive` nie liczy się jako powrót); tylko gdy użytkownik jest zalogowany i urządzenie zarejestrowane; jedno żądanie naraz (single-flight); nie przy starcie, bo `PUT` rejestracji i tak odświeża `last_seen`; timer na pierwszym planie co 5 min (nie częściej niż co 60 s), zatrzymywany w tle i uruchamiany ponownie po powrocie. Interwał 5 min wybrał wykonawca; ticket mówił tylko „co najwyżej raz na 60 s”.
- **Błędy:** błędy sieci, 5xx i 429 są porzucane, bez pętli ponowień; 403 `MOBILE_DEVICE_NOT_ACTIVE` → `store.registerDeviceAgain()` (dołącza do trwającego `PUT`, ponownie odczytuje endpoint voice) → dokładnie jedna ponowna próba; drugie odrzucenie → `heartbeatRefused`: urządzenie oznaczone jako niezarejestrowane, `lastDevicePutAt = null` (bez debounce F1), dalej działa ścieżka błędu z MOB-010 z backoffem; osobny licznik `heartbeatRefusals`, zerowany tylko przez przyjęty heartbeat (204), ponowną próbę lub nową sesję, zatrzymuje się na 5 w `deviceRefused`; inne kody 403 zostają obserwatorowi sesji.
- **Bezpieczeństwo sesji:** licznik generacji odrzuca spóźnione odpowiedzi po wylogowaniu, zmianie sesji lub zatrzymaniu.
- **Brak logowania:** żadnych logów, więc ani tokenów, ani `installationId`.
- **Testy:** Jest, cały zestaw 753 testy w 43 zestawach (MOB-010 miał 709); `presence-heartbeat.test.ts` 31; zestaw sklepu 75. Lint, typecheck i `format:check` czyste.
- **Code review:** 4/5 (2 SHOULD-FIX i NIT-y, wszystko poprawione); re-review 4,5/5 (bez MUST-FIX i SHOULD-FIX; 2 ostatnie NIT-y poprawione).
- **Poza zakresem:** test ręczny na telefonie przeniesiony do MOB-011 (zob. „Przekazane z MOB-029”).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-030 – Aplikacja: sygnał „odbieram” do serwera przed przyjęciem połączenia

**Typ:** Bug
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** MOB-011, FE-226 ✅ (2026-12-31)
**Status:** ⬜ Do zrobienia (założony 2026-12-31 z review FE-226, zatwierdzony przez właściciela 2026-12-31)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4 (po MOB-011, które buduje odbieranie w aplikacji)
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; część serwerowa `backend-dev-expert`

**Opis:** FE-226 ✅ wyklucza w Redis odebranie i odrzucenie (`AgentAnswerClaims`). Dla odebrania na telefonie serwer zapisuje je dopiero po callbacku Twilio o nodze agenta, więc „Odrzuć” z drugiego klienta tuż po „Odbierz” na telefonie może jeszcze rozłączyć klienta. Aplikacja ma powiadomić serwer, że agent odbiera, przed `accept()`, tak by claim istniał przed callbackiem. Dzisiejsze `POST /api/telephony/calls/{callId}/answer` odpowiada agentowi `MOBILE` 409 `ANSWER_ON_MOBILE`, więc ticket obejmuje też potrzebny sygnał po stronie backendu.

**Kryteria akceptacji:**
- [ ] Aplikacja zgłasza serwerowi „odbieram” przed przyjęciem połączenia; claim istnieje przed callbackiem Twilio
- [ ] Po zgłoszeniu `POST /reject` z innego klienta nie rozłącza rozmowy
- [ ] Odpowiedź 409 `CALL_BEING_REJECTED` jest obsłużona: aplikacja nie przyjmuje połączenia i pokazuje czytelny komunikat
- [ ] Brak sieci lub wolna odpowiedź nie blokuje odebrania na dłużej niż ustalony limit
- [ ] Nieudane odebranie nie zostawia trwałego claimu

**Testy:** Jest (maszyna stanów połączenia, 409, limit czasu); test integracyjny backendu (sygnał a `/reject`); ręcznie na telefonie i w przeglądarce.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---
