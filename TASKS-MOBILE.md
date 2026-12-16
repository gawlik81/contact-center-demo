# TASKS-MOBILE.md
# Contact Center SaaS – Zadania deweloperskie: aplikacja mobilna agenta (React Native / Expo)

**Data:** 2026-12-12
**Plan:** `EPIC-36-PLAN.md` · **Architektura:** `ARCHITECTURE.md` §12 · **PRD:** §5.7  
**Start realizacji:** po zakończeniu EPIC-35 (decyzja właściciela 2026-12-12; dotyczy też ticketów MFA).

## Konwencje

- Prefiks ID: `MOB-`; priorytety i złożoność jak w pozostałych plikach TASKS-*.md.
- Kod w `mobile/` (własny lockfile); commitlint scope `mobile`.
- Tickety DB / BE / FE (web) tego epica są w odpowiednich plikach TASKS-*.md.

## Indeks

| Fala | Tickety |
|---|---|
| W0 | MOB-001, MOB-002, MOB-003 |
| W1 | — |
| W2 | — |
| W3 | MOB-004, MOB-005, MOB-006, MOB-007, MOB-008, MOB-009 |
| W4 | MOB-010, MOB-011, MOB-012, MOB-013, MOB-014 |
| W5 | MOB-015, MOB-016 |
| W6 | MOB-017 |
| W7 | MOB-018, MOB-019, MOB-020 |

**Ukończone 0/20**

## EPIC-36 – Mobilna aplikacja agenta

### MOB-001 – SPIKE: minimalna aplikacja Expo + Twilio Voice SDK, dev build na Androida i iOS

**Typ:** Spike
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** brak
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** BE-349, MOB-002
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W0
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** Kod jednorazowy (osobny katalog lub gałąź). Expo development build, `@twilio/voice-react-native-sdk` 1.8.x z config pluginem, `voice.register()`, token wystawiony ręcznie. Android budowany lokalnie, iOS przez EAS na fizycznym iPhonie. Potrzebne dostawy właściciela z §11 planu.

**Założenie do potwierdzenia (§14 pyt. 8):** EAS Build + wypożyczony Mac na czas spike.
**Założenie do potwierdzenia (§14 pyt. 14):** minimalne wersje systemów wg minimum Expo/SDK.

**Kryteria akceptacji:**
- [ ] Dev build działa na fizycznym telefonie z Androidem i na iPhonie
- [ ] `voice.register()` kończy się sukcesem na obu platformach; rozmowa testowa ma dwukierunkowe audio
- [ ] Notatka: wersje Expo/RN/SDK, kroki budowania z Linuksa, napotkane ograniczenia

**Testy:** Ręczne na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-002 – SPIKE: CallKit przy auto-akceptacji (wychodzące), zachowanie po zerwaniu sieci, `Origin` na `/ws-native`

**Typ:** Spike
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-001, BE-349
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-003
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W0
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** Trzy pytania z planu: (1) czy iOS pokazuje ekran połączenia przychodzącego dla nogi agenta przy wychodzącym i czy alternatywa `voice.connect()` jest potrzebna (ADR-20); (2) co dzieje się z klientem w konferencji po zerwaniu nogi agenta (`endConferenceOnExit`, R36-09); (3) jaki nagłówek `Origin` wysyła klient STOMP React Native i czy `/ws-native` go przyjmuje.

**Kryteria akceptacji:**
- [ ] Decyzja zapisana dla każdego z trzech pytań, z dowodem (log / nagranie ekranu)
- [ ] Jeśli `Origin` wymaga zmiany w backendzie: opisana zmiana dopisana do BE-358

**Testy:** Ręczne na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-003 – Bramka go/no-go: wyniki spike i aktualizacja planu oraz ticketów

**Typ:** Spike / decyzja
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-348, BE-349, MOB-002
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** DB-125, DB-126, BE-356, MOB-004, MOB-011, DB-127, DB-128
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W0
**Agent:** `architecture-designer`

**Opis:** Podsumowanie W0: potwierdzenie lub zmiana ADR-17, ADR-20, ADR-21; korekta ticketów W2 i W4 (§15 planu zakłada ich doprecyzowanie po spike'u). Decyzja właściciela go/no-go. Kod spike'ów nie przechodzi do produkcji.

**Kryteria akceptacji:**
- [ ] `EPIC-36-PLAN.md` i `ARCHITECTURE.md` §12 zaktualizowane o wyniki
- [ ] Tickety W2 i W4 przejrzane i poprawione
- [ ] Zapisana decyzja właściciela

**Testy:** Nie dotyczy (dokumentacja).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-004 – Szkielet `mobile/`: Expo, warianty środowisk, nawigacja, i18n, klient API, modele

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-003
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-005, MOB-006
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** Układ z §6.1 (własny lockfile), expo-router, warianty dev/staging/prod, i18n `pl/en/de/uk`, klient HTTP z obsługą ProblemDetail, modele TS skopiowane z web, interfejs `VoiceClient` (mock). `.gitignore` dla sekretów; commitlint scope `mobile`.

**Kryteria akceptacji:**
- [ ] `npm run lint`, `npx tsc --noEmit`, `npm test`, `npx expo-doctor` przechodzą
- [ ] Aplikacja startuje na emulatorze przeciw staging
- [ ] Brak `google-services.json`, `*.p8`, `*.p12`, keystore w repo

**Testy:** Jest + RNTL (smoke, klient API).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-005 – CI: job `mobile` w `ci.yml` (lint, typy, testy, APK; iOS ręcznie)

**Typ:** Infrastructure
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** MOB-004
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`

**Opis:** §6.3: filtr ścieżek `mobile/**`; build APK na ubuntu dla PR; iOS i wydania przez EAS/macOS ręcznie lub tagiem.

**Kryteria akceptacji:**
- [ ] PR zmieniający tylko `mobile/**` uruchamia job mobile, inne go nie uruchamiają
- [ ] Sekrety podpisywania tylko w EAS / GitHub Secrets

**Testy:** Przebieg CI na PR.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-006 – Logowanie, organizacja, MFA, zmiana hasła i bezpieczna sesja

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-004, BE-347, BE-354
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-007, MOB-008
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** ADR-22: `tenants-by-email`, login, TOTP, wymuszona zmiana hasła, tylko rola `AGENT`; refresh w Keychain/Keystore (`expo-secure-store`), access w pamięci, pojedynczy lot odświeżania; logout = `unregister` + usunięcie urządzenia + `/logout`.

**Założenie do potwierdzenia (§14 pyt. 14):** bez MDM i bez blokady zrzutów ekranu; bez biometrii (poza zakresem).

**Kryteria akceptacji:**
- [ ] Konto z MFA nie wchodzi do aplikacji bez kodu
- [ ] Równoległe 401 wywołują dokładnie jeden refresh; błąd sieci nie wylogowuje
- [ ] Inna rola niż AGENT i tenant bez flagi dostają czytelny komunikat
- [ ] Tokeny nie pojawiają się w logach ani w AsyncStorage

**Testy:** Jest: maszyna stanów auth/refresh.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-007 – Status agenta i zdarzenia na żywo (STOMP `/ws-native`)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-006, BE-358
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-009, MOB-010
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Zmiana `AVAILABLE/BREAK/BUSY/AFTER_CONTACT`, subskrypcja `/topic/user/{id}/events`, `/app/ping` na pierwszym planie, reconnect, odświeżenie stanu i `last_seen_at` przy powrocie na pierwszy plan.

**Kryteria akceptacji:**
- [ ] Status widoczny dla supervisora jak z web
- [ ] Po powrocie z tła stan zgadza się z serwerem
- [ ] Kontrakt zdarzeń testowany na tych samych golden JSON co web

**Testy:** Jest: klient WS i golden fixtures.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-008 – Wyszukiwanie klienta i karta klienta z historią

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-006, BE-363
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-013, MOB-017
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** `GET /api/customers?q=`, `/{id}`, `GET /api/contacts/customer/{customerId}`. Bez trwałego cache PII (R36-05). Nagrania i transkrypcje poza zakresem.

**Kryteria akceptacji:**
- [ ] Wyszukiwanie z opóźnieniem (debounce), stany pusty/błąd/ładowanie
- [ ] Historia stronicowana
- [ ] Po wylogowaniu dane klientów znikają z pamięci aplikacji

**Testy:** Jest + RNTL.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-009 – Dyspozycja po rozmowie i odtworzenie zaległej po restarcie

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-007
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-018
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W3
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** `available-dispositions`, `PATCH .../disposition` z notatką i opcjonalnym callbackiem; po starcie `active-contacts` / `assigned-contact`; po zapisie `AVAILABLE` jak web.

**Kryteria akceptacji:**
- [ ] Te same kody co w web
- [ ] Po ubiciu aplikacji zaległy ACW pojawia się po starcie
- [ ] Błąd zapisu nie gubi wpisanej notatki

**Testy:** Jest + RNTL.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-010 – `VoiceClient`: rejestracja push, rejestracja urządzenia i przejęcie kanału

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-007, BE-352, BE-353
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-011
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Implementacja interfejsu na SDK: uprawnienia (mikrofon, powiadomienia, Bluetooth), PushKit/FCM, `PUT` urządzenia, token mobilny, `voice.register`, odnowienie tokenu, przycisk „Odbieraj na tym urządzeniu”, `unregister` przy wylogowaniu.

**Kryteria akceptacji:**
- [ ] Po zalogowaniu telefon jest zarejestrowany i może przejąć kanał
- [ ] Odmowa uprawnień i `PUSH_NOT_CONFIGURED` mają instrukcję dla agenta
- [ ] Po zdalnym unieważnieniu sesji telefon przestaje dzwonić

**Testy:** Jest z mockiem SDK; ręcznie na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-011 – Połączenia przychodzące: tło, ubita aplikacja, zablokowany ekran

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** MOB-010, BE-356, BE-357, MOB-003
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-012
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** CallKit (iOS), powiadomienie pełnoekranowe + foreground service (Android); odbierz / odrzuć / anulowanie; `customParameters` na ekranie połączenia. Nie wysyłać własnych pushy VoIP.

**Założenie do potwierdzenia (§14 pyt. 2):** na Androidzie mechanizm SDK, bez `ConnectionService`.
**Założenie do potwierdzenia (§14 pyt. 4):** na ekranie blokady kolejka i zamaskowany numer.

**Kryteria akceptacji:**
- [ ] Dzwoni i daje dwukierunkowe audio w każdym stanie aplikacji na iOS i Android
- [ ] Odrzucenie i brak odpowiedzi → agent widzi status `BREAK` z wyjaśnieniem
- [ ] Rozłączenie klienta natychmiast kończy dzwonienie
- [ ] Na ekranie blokady brak imienia i nazwiska klienta

**Testy:** Jest: maszyna stanów połączenia; ręcznie na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-012 – Ekran rozmowy: rozłącz, wycisz, hold, głośnik/Bluetooth, `reconnecting`

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-011, BE-361 ✅
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-013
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
**Zależy od:** MOB-008, MOB-012, BE-360
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-014, MOB-015, MOB-016, MOB-018
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** „Zadzwoń” z `Idempotency-Key`, auto-akceptacja zaproszenia `intent=outbound` na pierwszym planie (zachowanie CallKit wg MOB-002), po restarcie odtworzenie trwającej rozmowy.

**Kryteria akceptacji:**
- [ ] Jedno dotknięcie = jedno połączenie (także przy powtórzeniu po błędzie sieci)
- [ ] Klient po odebraniu słyszy agenta bez ciszy
- [ ] Po zakończeniu otwiera się dyspozycja

**Testy:** Jest; ręcznie na urządzeniach.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-014 – Macierz urządzeń dla rozmów (kryterium wyjścia W4)

**Typ:** Testing
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-013, BE-362
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W4
**Agent:** `test-suite-expert` + właściciel (urządzenia)

**Opis:** §6.4: iOS i Android × {pierwszy plan, tło, ubita, zablokowany, po restarcie telefonu} × {Wi-Fi, LTE, zmiana sieci, Bluetooth, rozmowa GSM, Focus/DND, oszczędzanie baterii (Xiaomi/Samsung)}.

**Kryteria akceptacji:**
- [ ] Wypełniona macierz z wynikami i wersjami systemów
- [ ] Każda porażka ma ticket lub udokumentowane ograniczenie
- [ ] Równoległe web + mobile: dzwoni tylko aktywny kanał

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
**Zależy od:** MOB-008, BE-368, BE-370
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W6
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Z karty klienta; szablony e-mail z `/api/email-templates`; bez załączników i szablonów SMS.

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
**Zależy od:** MOB-009, MOB-013, BE-371
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** MOB-019
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W7
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert`; UI ze skillem `impeccable:impeccable` (`shape`, `harden`)

**Opis:** Ekran blokujący poniżej minimalnej wersji (nie przerywa trwającej rozmowy), czytniki ekranu i rozmiary dotyku, raportowanie awarii z filtrowaniem danych osobowych.

**Kryteria akceptacji:**
- [ ] Stara wersja widzi ekran aktualizacji; trwająca rozmowa nie jest przerywana
- [ ] Kluczowe ścieżki obsługiwalne z VoiceOver/TalkBack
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

**Opis:** Maestro na emulatorze Android (logowanie, status, klient, dyspozycja, SMS); powtórzona macierz z MOB-014 rozszerzona o akcje wychodzące; kryteria §12 planu.

**Kryteria akceptacji:**
- [ ] Scenariusze Maestro przechodzą
- [ ] Wszystkie kryteria §12 planu odhaczone z dowodem
- [ ] Regresja web: `mvn verify -pl app`, testy frontendu

**Testy:** Maestro + ręczne.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### MOB-020 – Publikacja: sklepy, deklaracje uprawnień, TestFlight / closed testing, dokumentacja

**Typ:** Release
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-019, BE-372
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W7
**Agent:** `claude` / `general-purpose` ze skillem `fullstack-dev-skills:react-native-expert` + właściciel (konta)

**Opis:** §10: tryby tła `voip`/`audio`, `USE_FULL_SCREEN_INTENT`, foreground service `microphone`, Data safety i etykiety prywatności, konto demo z opisem wywołania połączenia, wyłączony rynek chiński, instrukcja dla agentów (oszczędzanie baterii, Focus).

**Założenie do potwierdzenia (§14 pyt. 1):** dystrybucja unlisted / publiczna z logowaniem B2B.
**Założenie do potwierdzenia (§14 pyt. 14):** minimalne wersje wg minimum Expo/SDK.

**Kryteria akceptacji:**
- [ ] Build w TestFlight i w closed testing Google Play
- [ ] Akceptacja w obu sklepach
- [ ] README `mobile/` i instrukcja wydania

**Testy:** Ręczne (recenzja sklepów).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

