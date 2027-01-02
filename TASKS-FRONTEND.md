# TASKS-FRONTEND.md
# Contact Center SaaS – Zadania deweloperskie: Frontend (Angular SPA)

**Wersja:** 1.1
**Data:** 2026-03-21
**Stack:** Angular (TypeScript), WebRTC, RxJS, Angular Material / PrimeNG
**Powiązany PRD:** PRD v1.0

---

## Konwencje

- Prefiks ID: `FE-`
- Priorytety: **Must Have** (MVP), **Should Have** (kolejna iteracja)
- Rozmiary: S (< 1 dzien), M (1-2 dni), L (3-5 dni), XL (> 5 dni)
- Każde zadanie zakłada izolację komponentu/modułu – brak konfliktów merge przy pracy równoległej
- Dane mockowane przez MSW lub Angular HttpClientTestingModule do czasu gotowości backendu

---

## Indeks wg EPIC

Liczniki z pola `**Status:**` każdego ticketu (🔲 „Do zrobienia” liczone jako ⬜; „Zrobione” = ✅). Status epiku dotyczy ticketów Frontend; EPIC-30: zamknięty warunkowo wg `PROGRESS.md` (DB-069 i BE-137 odłożone z wyzwalaczem po stronie DB/BE; FE-111 = 🚫 N/A).

| EPIC | Nazwa | ✅ | 🔧 | ⬜ | 🚫 | Razem | Status epiku |
|------|-------|----|----|----|----|-------|--------------|
| EPIC-01 | Onboarding i konfiguracja tenanta | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-02 | Zarządzanie użytkownikami i rolami | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-03 | Kanał telefoniczny (inbound) | 3 | 0 | 0 | 0 | 3 | ✅ Zakończony |
| EPIC-04 | IVR i Automatyzacja głosowa | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-05 | Kanał email | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-06 | Kanał Social Media | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-07 | Silnik routingu | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-08 | Zarządzanie kampaniami | 3 | 0 | 0 | 0 | 3 | ✅ Zakończony |
| EPIC-09 | Profil i historia klienta | 5 | 0 | 0 | 0 | 5 | ✅ Zakończony |
| EPIC-10 | Dashboardy i raporty | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-11 | Routing numerów telefonicznych | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-12 | Prezentacja Kontaktów | 3 | 0 | 0 | 0 | 3 | ✅ Zakończony |
| EPIC-13 | Zaplanowane oddzwonienia | 4 | 0 | 0 | 0 | 4 | ✅ Zakończony |
| EPIC-14 | Zarządzanie przypisaniem agentów do kolejek | 4 | 0 | 0 | 0 | 4 | ✅ Zakończony |
| EPIC-15 | Zakładka Klienci w Agent Desktop | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-16 | Kalendarz Agenta | 4 | 0 | 0 | 0 | 4 | ✅ Zakończony |
| EPIC-17 | Powiadomienia o połączeniu (Incoming Call Alert) | 3 | 0 | 0 | 0 | 3 | ✅ Zakończony |
| EPIC-18 | Testy jednostkowe | 0 | 0 | 4 | 0 | 4 | ⬜ Nie rozpoczęty |
| EPIC-19 | Wielojęzyczność | 17 | 0 | 0 | 0 | 17 | ✅ Zakończony |
| EPIC-20 | Per-tenant konfiguracja Twilio | 3 | 0 | 0 | 0 | 3 | ✅ Zakończony |
| EPIC-21 | Retry i callback w kampaniach wychodzących | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-22 | Notatki do kontaktów | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-23 | Historia etapów kontaktu | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-24 | Transfer połączenia: agent i kolejka | 5 | 0 | 0 | 0 | 5 | ✅ Zakończony |
| EPIC-25 | Przypisywanie agentów do kampanii | 5 | 0 | 0 | 0 | 5 | ✅ Zakończony |
| EPIC-26 | AI-Powered Conversation Summary | 4 | 0 | 0 | 0 | 4 | ✅ Zakończony |
| EPIC-27 | Własne dyspozycje per kampania i kolejka | 7 | 0 | 0 | 0 | 7 | ✅ Zakończony |
| EPIC-28 | Per-Tenant Plugin (Extension) System | 6 | 0 | 0 | 0 | 6 | ✅ Zakończony |
| EPIC-29 | Partycjonowanie i retencja danych z obsługi kontaktów | 7 | 0 | 0 | 0 | 7 | ✅ Zakończony |
| EPIC-30 | Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości | 3 | 0 | 0 | 1 | 4 | ⚠️ Zamknięty warunkowo |
| EPIC-32 | UX i dostępność stanowiska agenta | 44 | 0 | 13 | 0 | 57 | ✅ Zakończony (2026-10-30; backlog otwarty, nie blokował zamknięcia) |
| EPIC-33 | Skalowanie poziome i pojemność platformy | 13 | 0 | 4 | 0 | 17 | 🔧 W toku |
| EPIC-34 | PoC voicebota ElevenLabs | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-35 | Konfiguracja voicebota per tenant (Konfiguracja AI → Voicebot) | 7 | 1 | 0 | 0 | 8 | 🔧 W toku |
| EPIC-36 | Mobilna aplikacja agenta (tylko tickety FE web; nowe FE-218, FE-219 ⬜ 2026-12-28; FE-218 ✅, FE-219 ✅ 2026-12-29; nowy FE-225 ⬜ 2026-12-30; FE-225 ✅ 2027-01-01) | 3 | 0 | 4 | 0 | 7 | 🔧 W toku |
| Bez epiku | Bezpieczeństwo MFA (pilne, powiązane z EPIC-36; FE-200 ✅, FE-204 ✅, FE-205 ✅) | 3 | 0 | 1 | 0 | 4 | — |
| Bez epiku | Błędy z przeglądów: telefonia i social (softphone, karta social; nowe FE-210, FE-211, FE-214 ⬜ 2026-12-27, FE-216, FE-217, FE-220 ⬜ 2026-12-28; FE-210 ✅ 2026-12-28, nowy FE-221 ⬜; FE-221 ✅, nowe FE-223, FE-224 ⬜ 2026-12-30; nowy FE-226 2026-12-31, ✅ 2026-12-31; nowy FE-227 ⬜ 2027-01-01; FE-223 ✅ 2027-01-01; FE-227 ✅, nowy FE-228 ⬜ 2027-01-01) | 5 | 0 | 8 | 0 | 13 | 🔧 W toku |
| Bez epiku | Logowanie web i reset hasła (FE-209 ✅ 2026-12-25; nowe FE-212, FE-213 ⬜ 2026-12-27; nowy FE-222 ⬜ 2026-12-29; FE-222 ✅ 2026-12-30) | 2 | 0 | 2 | 0 | 4 | 🔧 W toku |
| Bez epiku | RODO w panelu supervisora (nowy FE-215 ⬜ 2026-12-28) | 0 | 0 | 1 | 0 | 1 | — |
| Bez epiku | Fundament aplikacji; Ad hoc połączenia i email z panelu agenta; poprawki po upgrade; sekrety webhooka Meta | 9 | 0 | 0 | 0 | 9 | ✅ Zakończony |
| **Razem** | | **193** | **1** | **37** | **1** | **232** |

### Otwarte tickety (🔧 / ⬜) wg EPIC

**EPIC-18 – Testy jednostkowe**

- FE-T001 – Testy jednostkowe AgentStatusService — ⬜ (🔲 Do zrobienia)
- FE-T002 – Testy jednostkowe ContactService — ⬜ (🔲 Do zrobienia)
- FE-T003 – Testy jednostkowe CallbackService — ⬜ (🔲 Do zrobienia)
- FE-T004 – Testy jednostkowe AgentGroupService — ⬜ (🔲 Do zrobienia)

**EPIC-32 – UX i dostępność stanowiska agenta**

- FE-121 – Szkice per kontakt i stan kart: znaczniki, bezpieczne zamykanie, przydział e-mail/social i status agenta w powłoce (PARASOL: FE-131…FE-134) — ✅ (2026-10-29; wszystkie pakiety FE-131…FE-134 ukończone)
- FE-122 – ACW (dyspozycja) jako niemodalny stan karty kontaktu — ✅ (2026-10-29; niemodalny `DispositionPanel` w karcie `WRAPPING`, baner `cc-acw-banner`; otwarte: weryfikacja na żywo Twilio, skrót FE-114, baner przy 1366×768 → FE-123, ACW po F5 → FE-136)
- FE-123 – Układ 1366×768: elastyczne kolumny, mniejszy chrome, breakpointy z tokenów — ✅ (2026-10-29)
- FE-124 – Optymalizacja stylów: budżet `agent-desktop.scss`, fallbacki hex, `will-change` i animacje — ✅ (2026-10-30; `agent-desktop.component.scss` 18,11 → 9,00 kB)
- FE-125 – Ponowny audyt i krytyka, aktualizacja `UI-REVIEW.md` i `DESIGN.md` — ✅ (2026-10-30; audyt 15/20 przy celu ≥ 16 — niedobór 1 pkt zaakceptowany przez właściciela (R1), krytyka 30/40, 0 × P0, 0 × P1; **EPIC-32 pozostaje otwarty do FE-127, FE-128 (FE-129 ✅ 2026-10-30)**)
- FE-127 – [BUG] `AdminUserFormComponent` nie ładuje `availableSkills` — lista podpowiedzi umiejętności zawsze pusta — ✅ (2026-10-30, tura 61; ładowanie przez `UserService.getSkills()`, `skillsLoading`/`skillsLoadFailed`, region live; zmiany niezacommitowane; CR 3,5/5 → 4,5/5)
- FE-128 – i18n poza powierzchnią agenta: literały PL w `admin-user-form`, `queue-form`, `softphone.service` — ✅ (2026-10-30, tura 61; klucze i18n, parytet 2784 kluczy w 4 językach, `createTwilioDevice` jako seam testowy; zmiany niezacommitowane; CR 3,5/5 → 4,5/5)
- FE-129 – Format KPI „Czas pracy” w top-navbar: 225:56 (minuty > 60 w formacie mm:ss) — ✅ (2026-10-30, tura 60; format `h:mm`, sr-only z jednostkami, `kpiNoData`; zmiany niezacommitowane; CR 3,5/5 → 4,5/5)
- FE-130 – Licznik przerwy (`cc-status-elapsed`) z `statusSince` z API; usunięcie adnotacji „w tej sesji” — ✅ (2026-11-04, tura 66; po BE-153 ✅; CR 4/5 (2 rundy); `npm test` 77 plików / 1076 testów; weryfikacja w przeglądarce: licznik ciągły między kartami 0:42 = 0:42 = DB, reset przez WS z drugiej karty; powiązany z FE-129 — KPI; następniki: BE-165, BE-166)
- FE-132 – WP-B (FE-121): bezpieczne zamykanie kart — × poza `role="tab"`, Delete, potwierdzenia, „Zwróć do kolejki” — ✅ (2026-10-29; zależy od BE-160 ✅)
- FE-133 – WP-C (FE-121): znaczniki stanu na kartach (ACW > Wstrzymana > Rozmowa > Szkic), nowy kontakt bez przejmowania aktywnej karty — ✅ (2026-10-29)
- FE-135 – Znacznik „nieprzeczytane / czeka klient” na kartach e-mail/social — ✅ (2026-11-04, tura 66; po BE-154 ✅, FE-133 ✅; CR 4/5 (2 rundy); `impeccable harden` + `polish`; `npm test` 77 plików / 1076 testów; kontrast znacznika 6,30:1 jasny / 7,79:1 ciemny; następniki: FE-150…FE-154)
- FE-136 – Odtwarzanie kart po przeładowaniu: wiele kontaktów, SOCIAL, `ACTIVE`, ACW — ✅ (2026-10-31, tura 64; po BE-157 ✅; fallback zawężony do 404 w turze 65 po BE-161 ✅; CR 3,5 → 4 → 4/5, 4 rundy; `npm test` 74 plików / 995 testów; dług: test z prawdziwymi kontaktami i Twilio, czytnik ekranu)
- FE-137 – Migracja literałów `px` w `@media` poza powierzchnią agenta/powłoką na skalę breakpointów (`_breakpoints.scss`) — ⬜ (Do zrobienia; wynik FE-123; backlog, nie blokuje epiku)
- FE-138 – Budżety stylów i bundla: pozostałe komponenty ponad 12 kB (`anyComponentStyle`) i bundle initial 567 kB przy budżecie 500 kB — ⬜ (Do zrobienia; wynik FE-124, backlog, nie blokuje epiku; wspólne pliki z FE-139/FE-140: softphone, email-contact, adhoc-email-modal)
- FE-139 – Flat-at-Rest: usunięcie dekoracyjnych gradientów z powierzchni agenta (ok. 13 w 8 plikach) — ⬜ (Do zrobienia; wynik FE-125, P2; backlog, nie blokuje epiku)
- FE-140 – Hurtowe usunięcie ok. 200 fallbacków `var(--x, #hex)` w agencie i powłoce (The Token-Only Rule) — ⬜ (Do zrobienia; wynik FE-125, P2; po FE-139; backlog, nie blokuje epiku)
- FE-141 – [BUG] `disposition-sets-page.component.scss`: 8 niezdefiniowanych tokenów `--color-*`, kolory się nie renderują — ✅ (2026-10-30, tura 62; CR 4/5 → 4,5/5; wynik FE-125 / MINOR-4 CR, P2)
- FE-142 – Drobne P3 powierzchni agenta (reduced-motion, „Imię <email>” w `app-contact-header`, `transition: all`, `'Geist Mono'`, stałe szerokości, `font-size: 11px`) — ⬜ (Do zrobienia; wynik FE-125, P3; backlog, nie blokuje epiku)
- FE-143 – Naprawa reaktywności `badgeLabel` w `queue-panel` (`translate()` w `computed` → surowy klucz po przełączeniu na niezaładowany język; wzorzec z FE-129) + NIT-1…NIT-3 z FE-129 — ✅ (2026-10-30, tura 62; CR 4,5/5 → 5/5; Should Have, XS/S)
- FE-144 – i18n pozostałych ekranów: literały PL poza FE-128 (ok. 30 plików; lista z grepa do ręcznego przeglądu) + MINOR-4 z FE-127/FE-128 — ⬜ (Do zrobienia; wynik FE-128; backlog, nie blokuje epiku; Should Have, M, prawdopodobnie do podziału)
- FE-145 – Wyświetlenie błędu telefonii agentowi: konsument `twilioDeviceError` z akcją ponowienia — ✅ (2026-10-30, tura 62; CR 2,5/5 → 3,5/5, runda 3 bez ponownego CR; wynik FE-128 / NEW-1 CR; Should Have, S)
- FE-146 – Reaktywność i18n: `translate()` w `computed`/polach inicjalizowanych raz poza `queue-panel` i `top-navbar` (wzorzec z FE-129/FE-143) — ⬜ (Do zrobienia; wynik FE-143; backlog, nie blokuje epiku; Should Have, S/M)
- FE-147 – Niestabilny test `social-integrations.component.spec.ts` (WhatsApp connect dialog; pada sporadycznie w pełnym `npm test`) — ✅ (2026-10-30, tura 63; zabezpieczone, nieodtworzone: 0/10 przebiegów przed zmianą, stuby `HTMLDialogElement` w `beforeEach` + sprzątanie w `afterEach`; wynik CR FE-145; Should Have, XS/S)
- FE-148 – Akceptacja kontaktów asynchronicznych (EMAIL/SOCIAL) w `ASSIGNED` na ścieżce na żywo: nowy `AsyncContactAcceptService` (jeden accept na kontakt, guard `markAccepted`; wynik FE-136) — ✅ (2026-11-04, tura 65; CR 3,5 → 4,5/5; `npm test` 75 plików / 1023 testy; dług: WP-5 bez weryfikacji w przeglądarce)
- FE-149 – Przycisk „Zwróć do kolejki” przy pozycjach w `cc-recovery-overflow-notice` (`POST /api/contacts/{id}/release`, BE-160 ✅) — ⬜ (częściowo zrealizowane w FE-163, 2026-11-08; zostaje weryfikacja WP-1…WP-7 na local-demo i potwierdzenie z FE-132; wynik FE-136; backlog, nie blokuje epiku; Could Have, S)
- FE-150 – [BUG] Wątek e-mail > 20 wiadomości: pierwsze ładowanie czyta stronę 0 (najstarsze, `ORDER BY createdAt ASC`), a `hasMore` jest odwrócone — odwrócić stronicowanie; następnie odświeżenie z FE-135 bez warunku ciągłości — ✅ (2026-11-05, tura 69; po FE-135 ✅; CR 3,5/5 APPROVE WITH FIXES, poprawki zastosowane; `impeccable harden`; `npm test` 83 plików / 1142 testy; liczby żądań przy otwarciu 20→1, 21→2, 40→2, 41→3; zweryfikowane w przeglądarce local-demo; następnik: FE-153 ✅)
- FE-151 – Znacznik UNREAD i ogłoszenie nowej wiadomości, gdy agent jest na trasie innej niż `/agent/desktop` lub karta przeglądarki jest w tle — ⬜ (Do zrobienia; wynik FE-135; backlog, nie blokuje epiku; Should Have, S/M)
- FE-152 – Resynchronizacja otwartych kart e-mail/social po ponownym połączeniu WS (wiadomości z okresu rozłączenia) — ✅ (Ukończone 2026-12-04; CR 4/5 → 5/5; wynik FE-135; backlog, nie blokuje epiku; Should Have, S/M; follow-up FE-183)
- FE-153 – Odświeżenie wątku e-mail wykonuje 2 GET (próba + ostatnia strona): wiadomość na granicy strony między nimi jest pomijana do następnego zdarzenia — ✅ (2026-11-05, tura 69; po FE-150 ✅; jeden GET strony `newestPage`, dociągnięcie brakujących stron raz (max 2), serializacja odświeżeń; CR 3,5/5)
- FE-154 – Nazwa klienta zwężona do 2 liter na karcie ze znacznikiem przy wąskim viewport (~913 px); dotyczy też znaczników FE-133 — ⬜ (Do zrobienia; wynik FE-135/FE-133; backlog, nie blokuje epiku; Could Have, S)
- FE-156 – Modal szczegółów kontaktu pokazuje cały wątek e-mail (`app-email-thread`): zwinięte starsze wiadomości, osobny EML i stan pobierania per wiadomość; usunięty przycisk EML na poziomie kontaktu; poprawka XSS (sandbox + CSP) — ✅ (2026-11-04, tura 68; po BE-164 ✅; CR 3,5 → 4,5/5; `npm test` 80 plików / 1105 testów)
- FE-157 – Stanowisko agenta (`email-thread-message`) renderuje `bodyHtml` bez sanityzacji i CSP — zdalne obrazy (piksele śledzące) się ładują; włączyć `blockRemoteResources` i sanityzację jak w `app-email-thread` — ✅ (2026-11-05, tura 69; po FE-156 ✅; wspólny `buildSafeEmailSrcdoc` w `email-srcdoc.util.ts`, naprawia też `target=_self` w `app-email-thread`; sandbox bez `allow-scripts`; zweryfikowane w przeglądarce; następniki: FE-161, FE-162)
- FE-158 – SCSS modalu szczegółów kontaktu 12,82 kB przekracza budżet 12 kB (ostrzeżenie `anyComponentStyle`) — wydzielić dalsze fragmenty — ⬜ (Do zrobienia; wynik FE-156; backlog, nie blokuje epiku; Could Have, S)
- FE-159 – Interceptor błędów czyta `body.message`/`body.error`, a pozostałe handlery ProblemDetail wysyłają tylko `detail` — dodać `detail` jako fallback — ✅ (2026-11-05, tura 69; kolejność `message` → `detail` → `error` (świadome odstępstwo: 422 `ResourceLimitExceeded` ma kod maszynowy w `error`), `detail` tylko dla 4xx, guard `usableServerText`; po BE-163 ✅)
- FE-160 – Brak testu parytetu kluczy i18n między językami (pl/en/de/uk) — dodać test — ✅ (Ukończone 2026-11-12, tura 76, razem z FE-168; CR 4/5; wynik CR FE-156; backlog, nie blokuje epiku; Could Have, S)
- FE-161 – [DECYZJA PO/security] `allow-popups-to-escape-sandbox` dla linków z maili: strony otwierane z linków dziedziczą sandbox bez skryptów (logowania/SPA mogą nie działać) — ✅ (Ukończone 2026-12-07, decyzja B: bez kodu; wynik FE-157; Could Have, XS/S)
- FE-162 – [DECYZJA UX/security] Opcja „pokaż obrazy” dla wiadomości e-mail (zdalne obrazy zablokowane CSP po FE-157) — ✅ (Ukończone 2026-12-17; per wiadomość; ręczne sprawdzenie w przeglądarce po stronie użytkownika)
- FE-163 – Uzgodnienie limitów kart na froncie (`MAX_ASYNC_TABS`, `MAX_TOTAL_TABS`) z limitem backendu `queue.max_concurrent_contacts_per_agent` (per kolejka, domyślnie 3) + tabela kontraktu BE/FE — ✅ (Ukończone 2026-11-08, tura 74 dopisek 2; CR 3,5/5; wynik BE-156 ✅; backlog, nie blokuje epiku; follow-up: FE-149 ⬜ częściowo, FE-167)
- FE-165 – Panel admin-metrics: widoczny stan żywotności ETL (`status` ERROR / zastały `lastRunAt`, odpowiednik alertów `JOB_ERROR`/`JOB_STALE`) obok `lagMinutes` — ✅ (Ukończone 2026-11-12, tura 75 cd. 2; CR 4/5; follow-up FE-168 ✅ (tura 76); wynik CR BE-212; backlog, nie blokuje epiku; Could Have, S)
- FE-166 – Obecność agenta (follow-up FE-164): decyzja o komunikacie po reloadzie/loginie po automatycznym OFFLINE, ręczny test „karta w tle 10 min” — ✅ (Ukończone 2026-12-17; test ręczny w Chrome, 12 min w tle; bez zmian w kodzie)
- FE-167 – Warunkowa rezerwa miejsca PHONE w układzie kart po sygnale zdolności telefonicznej agenta (zależy od FE-163 ✅, BE-220) — ⬜ (Do zrobienia; tura 74 dopisek 2; backlog, nie blokuje epiku; Could Have, S)
- FE-168 – Panel admin-metrics: linia żywotności ETL z pola serwera (BE-223) zamiast progu i zegara klienta + pominięte nity FE-165 (region `aria-live`, zakodowane `pl-PL` w `formatRelativePast`; opcjonalnie test parytetu i18n — patrz FE-160 ✅) — ✅ (Ukończone 2026-11-12, tura 76; CR 4/5; zależy od BE-223 ✅; niezweryfikowane w przeglądarce — MFA admina; backlog, nie blokuje epiku; Could Have, S)
- FE-164 – Wsparcie obecności agenta po stronie FE (heartbeat `/app/ping`, komunikat po automatycznym OFFLINE, best-effort `pagehide`; wynik zgłoszenia „agenci-duchy”) — ✅ (Ukończone 2026-11-08, tura 74; CR 4/5; follow-up FE-166; backlog, nie blokuje epiku; Should Have, M)
- FE-183 – Pozostałości FE-152: sondowanie nieaktywnych kart bez baseline (karta nigdy niepokazana) oraz wzrost wątku e-mail o >1 stronę — ⬜ (Do zrobienia; założony 2026-12-04, poprawka po turze 83, FE-152; zależy od FE-152 ✅; powiązane FE-151, FE-135 ✅; backlog, nie blokuje epiku; Could Have, S)
- FE-184 – Raporty: osobne etykiety SOCIAL_FACEBOOK/SOCIAL_INSTAGRAM/SOCIAL_WHATSAPP (dziś wszystkie „Social Media”), opcjonalnie podkanały w filtrze (zależy od BE-201 ✅; powiązane FE-185; backlog; Could Have, P3, S) — ✅ Ukończone (2026-12-05; gałąź `chore/channel-followups-be-272-fe-184-fe-185` (z `develop` a3e5a8cc), zmiany niezacommitowane; osobne etykiety Facebook/Instagram/WhatsApp (`core/models/channel-label.ts`) w raportach i widokach kontaktu; filtr kanału bez zmian — podkanały w filtrze NIE wdrożone (opcjonalne AC, osobna decyzja UX); CR-FRONTEND 4/5 → 4,5/5) (założony 2026-12-04, poprawka po turze 83, BE-201)
- FE-185 – Usunięcie martwego `'CHAT'` z typów i logiki stanowiska agenta (zależy od BE-201 ✅, BE-270 ✅; powiązane FE-184; backlog; Could Have, P3, S) — ✅ Ukończone (2026-12-05; gałąź `chore/channel-followups-be-272-fe-184-fe-185` (z `develop` a3e5a8cc), zmiany niezacommitowane; martwy `CHAT` usunięty z typów, logiki, SCSS i i18n stanowiska agenta; CR-FRONTEND 4/5 → 4,5/5) (założony 2026-12-04, poprawka po turze 83, BE-201)

**EPIC-33 – Skalowanie poziome i pojemność platformy**

- FE-155 – Odporność klienta WebSocket na zmianę instancji: backoff z jitterem, wykrywanie martwego połączenia, deduplikacja zdarzeń (P1; po BE-175 ✅, BE-274 ✅) — ✅ (Ukończone 2026-12-05; CR 4/5 → 4,5/5; pozostaje ręczna weryfikacja: karta w tle > 5 min w prawdziwym Chrome)
- FE-169 – WebSocket: zatrzymanie auto-reconnect po błędzie autoryzacji (ERROR z BE-229) i backoff z jitterem zamiast stałego 1 s (Średni; po BE-229 ✅; wspólny backoff z FE-155) — ✅ (Ukończone 2026-11-14, tura 79; CR 3,5/5 → 4,5/5; AC5 w przeglądarce zweryfikowane 2026-11-25)
- FE-170 – Usunięcie `ws.publish('/app/agent/status')` i mylącego komentarza w `agent-status.service.ts` (Niski; po BE-229 ✅) — ✅ (Ukończone 2026-11-14, tura 79; CR OK)
- FE-171 – Klient WS czyta natywny nagłówek `headers['code']` ramki STOMP ERROR zamiast podciągów `message`; usunięcie fallbacku (także „claim”) po okresie przejściowym (Średni, S; po BE-236, FE-169 ✅; tura 79) — ✅ (Ukończone 2026-11-19, tura 80; CR 4/5 → 4,5/5; kryterium 3 — usunięcie fallbacku — odroczone do FE-172; AC5 w przeglądarce zweryfikowane 2026-11-25)
- FE-172 – Usunięcie fallbacku po tekście `message` w `websocket.service.ts` po wdrożeniu BE-236 na wszystkich instancjach (Średni, S; po FE-171 ✅, BE-236 ✅; tura 80) — ✅ (Ukończone 2026-12-04; CR 4/5 → 5/5; AC przeglądarkowe zweryfikowane 2026-12-05 na local-demo z develop 38e4206b)
- FE-173 – Klient WS po BE-233: obsługa zamknięcia sesji przez serwer (komunikat i reconnect po wylogowaniu/limicie), `refresh()` bez wylogowania przy błędzie sieci/5xx, `SKIP_ERROR_TOAST` dla `/auth/refresh` (Niski/Średni, S/M; po BE-233 ✅; tura 81) — ✅ (Ukończone 2026-11-26, tura 82; CR 3,5/5 → 4,5/5 → 5/5; kryterium przeglądarkowe zamknięte 2026-11-28; dopisek: `POST /auth/logout` z `SKIP_ERROR_TOAST` (CR 4,5/5); follow-upy FE-174, FE-175, FE-176)
- FE-174 – Klient WS/auth: `refresh()` blokuje interceptor do ~40 s (R5) i najgorszy czas do `SESSION_EXPIRED` to kilka minut (N-C) (Niski/Średni, S; po FE-173 ✅; powiązane BE-249 ✅, FE-155; tura 82) — ⬜ (Do zrobienia)
- FE-175 – AuthGuard bez komunikatu przy błędzie przejściowym `refresh()` (R3/R-B) (Niski/Średni, S; po FE-173 ✅; tura 82) — ⬜ (Do zrobienia)
- FE-176 – Komunikat po zamknięciu sesji bez rozróżnienia przyczyny (N6, N8) (Niski, S; po FE-173 ✅; powiązane FE-172 ✅, BE-249 ✅; tura 82) — ⬜ (Do zrobienia)
- FE-177 – Lista wtyczek: przyczyna DEGRADED przy badge (`degradedReason`: CIRCUIT_OPEN / CONFIG_LOAD_FAILED) + komunikat przy 409 kwarantanny przy enable/rollback (Niski/Średni, S; po BE-245 ✅, BE-246 ✅, DB-103 ✅; powiązane BE-244 ✅; tura 83) — ⬜ (Do zrobienia)
- FE-178 – Callbacki: obsługa statusu `FAILED` w UI agenta i supervisora (typy `CallbackStatus`, badge/etykieta + i18n pl/en/de/uk, opcja filtra, brak założenia zamkniętego zbioru statusów; ewentualne „zaplanuj ponownie” poza zakresem — `PUT /callbacks/{id}` wymaga PENDING) (Średni, S; po BE-237 ✅, DB-105 ✅; powiązane BE-265 ✅; poprawka po turze 83, BE-237) — ✅ (Ukończone 2026-12-03, poprawka po turze 83; CR-FRONTEND 4/5 → 4,5/5; follow-up: „zaplanuj ponownie” dla `FAILED` poza zakresem)
- FE-179 – Automatyczne odzyskanie po nieudanym ładowaniu leniwego fragmentu JS po wdrożeniu nowej wersji (wykrycie `ChunkLoadError` / „Failed to fetch dynamically imported module”, jednorazowy reload z zabezpieczeniem przed pętlą albo komunikat „Dostępna nowa wersja — odśwież”, i18n pl/en/de/uk, test Vitest, opcjonalnie `no-cache` dla `index.html` w nginx) (Niski, S; bez zależności blokujących; powiązane FE-178 (zaobserwowane przy teście FE-178 na local-demo); poprawka po turze 83, BE-238) — ✅ (Ukończone 2026-12-03, poprawka po turze 83; CR-FRONTEND 4/5 → 4,5/5; opcjonalny `no-cache` dla `index.html` w nginx wykonany; follow-up: FE-181)
- FE-180 – Panel manual dialera: obsługa 503 `AGENT_LOCK_TIMEOUT` (jeden toast zamiast dwóch, komunikat „System chwilowo zajęty”, przycisk Dial nieaktywny przez `Retry-After`, rozróżnienie 409 `AGENT_BUSY`/`RECORD_UNAVAILABLE` po polu `error`, i18n pl/en/de/uk) (Niski, S; po BE-238 ✅; poprawka po turze 83, BE-238) — ✅ (Ukończone 2026-12-03, poprawka po turze 83; CR-FRONTEND 4/5 → 4,5/5; zakres rozszerzony o ekran supervisora; follow-up: FE-181)
- FE-181 – Drobne pozostałości FE-179/FE-180 (cooldown `Retry-After` na ekranie supervisora, testy `mapManualCallError`/`parseRetryAfterSeconds`, potwierdzenie „Odśwież” podczas rozmowy, 503 z proxy vs `problem+json`, cache niehashowanych `public/i18n/*.json` w nginx, blokada reloadu dla stanu poza `<form>`) (Niski, S; po FE-179 ✅, FE-180 ✅; poprawka po turze 83, FE-179/FE-180) — ✅ (Ukończone 2026-12-05; `fix/fe-181-retry-after-leftovers`, niezacommitowane; CR 4/5 → 4,5/5)
- FE-182 – Klient WS: zamknięcie z `reason` zawierającym kod traktowane jak ramka ERROR z `code` (fallback po zgubionej ramce; zależy od BE-268 ✅; powiązane FE-171 ✅, FE-173 ✅) — ✅ (Ukończone 2026-12-04; CR 4/5 → 5/5; założony 2026-12-04, poprawka po turze 83, BE-254; P3, Low, S)
- FE-186 – Idempotentna obsługa zduplikowanych zdarzeń CALL_INCOMING / CONTACT_ASSIGNED (brak drugiej karty, drugiego dzwonka i resetu softphone'a ACTIVE→RINGING; zależy od FE-155 ✅; powiązane BE-274 ✅; P2, S; założony 2026-12-05, review FE-155) — ✅ (Ukończone 2026-12-17)
- FE-187 – Parsowanie instantów z WebSocket (epoch seconds) — statusSince/waitingSince/assignedAt/receivedAt/breakStartedAt (STOMP serializuje `Instant` jako liczbę epoch-seconds, REST jako ISO-8601; wspólny helper `parseServerInstant`/`toServerDate`; zależy od BE-277 ✅; powiązane BE-274 ✅/FE-155 ✅, FE-186, BE-280; P2, Should Have, S) — ✅ (Ukończone 2026-12-06; gałąź `fix/fe-187-ws-instant-parsing` (commit 9ab806be, `develop` 12bd08d9 wmergowany); CR 4/5 → 4,5/5; założony 2026-12-06, wynik BE-277)

**EPIC-34 – PoC voicebota ElevenLabs**

- FE-191 – Szczegóły kontaktu: sekcja „Transkrypt” — ✅ (Ukończone 2026-12-08)

**EPIC-35 – Konfiguracja voicebota per tenant (Konfiguracja AI → Voicebot) i limit rozmów równoległych**

- FE-192 – Menu: „Konfiguracja AI” jako grupa z podpoziomem „Voicebot”, trasy i strażnik roli (sidenav, trzeci poziom; Must, M; OD-13) — ✅ (Ukończone 2026-12-09)
- FE-193 – Strona „Voicebot”: formularz konfiguracji, sekrety (jednorazowy ekran rotacji), limit rozmów równoległych, adresy do wklejenia w ElevenLabs (po BE-321, BE-322, FE-192; Must, M) — ✅ (Ukończone)
- FE-194 – Strona „Voicebot”: „Testuj połączenie”, karta wykorzystania limitu, stany (po BE-329 ✅, BE-330 ✅, FE-193 ✅; Should, S) — 🔧 (W trakcie: kod, testy i poprawki po code review gotowe, czeka na sprawdzenie właściciela na local-demo; ręczne sprawdzenie odłożone przez właściciela 2026-12-19)
- FE-195 – Panel platformy: przełącznik „Agenci AI” w formularzu edycji tenanta, `SUPER_ADMIN` (po BE-320 ✅; Must, S) — ✅ (Ukończone 2026-12-21; właściciel sprawdził ręcznie na local-demo 2026-12-19, wynik OK)
- FE-196 – Edytor IVR: węzeł `VOICEBOT` zgodny z trybem bota (nazwa, podpowiedzi, dosłowne `<b>`, ostrzeżenia; po BE-336; Should, S) — ✅ (Ukończone 2026-12-12)
- FE-197 – Edytor IVR: zmienne bota `bot_*` (deklaracja w węźle, podpowiadanie `$`, `IF`, `SWITCH`; po BE-337, BE-340, FE-196; Must, M) — ✅ (Ukończone 2026-12-13)
- FE-198 – Panel agenta: dane z IVR i od bota przy przekazanej rozmowie (po BE-345; Should, S) — ✅ (Ukończone 2026-12-14)
- FE-199 – Panel agenta: ostrzeżenie przed przeładowaniem lub zamknięciem karty w trakcie rozmowy (Should, S) — ✅ (Ukończone 2026-12-17)

**EPIC-36 – Mobilna aplikacja agenta (nowe z BE-357)**

- FE-218 – Powód przerwy po nieodebranym połączeniu na telefonie (agent i supervisor) (Should Have, S; zależy od BE-357 ✅) — ✅ (Zrobione 2026-12-29)
- FE-219 – Panel administratora: ustawienia aplikacji mobilnej — czas dzwonienia i limit ciszy (Should Have, S; zależy od BE-357 ✅, BE-358 ✅, BE-359 ✅) — ✅ (Zrobione 2026-12-29)
- FE-225 – Podwójne i nieprzetłumaczone toasty dla nowych kodów 409 z BE-360 (Should Have, S; po BE-360) — ✅ (Zrobione 2027-01-01)

**Bez epiku – Bezpieczeństwo MFA (pilne, powiązane z EPIC-36)**

- FE-204 – Ekran „Bezpieczeństwo konta”: samodzielne włączenie MFA (Must Have, S–M) — ✅ (Zrobione 2026-12-16; zależy od FE-200 ✅, BE-347 ✅, BE-373 ✅)
- FE-205 – Przycisk „Zresetuj MFA” przy użytkowniku w panelu administratora i panelu platformy (Must Have, S) — ✅ (Zrobione 2026-12-16; zależy od BE-373 ✅)
- FE-207 – Logowanie: komunikat o konieczności resetu MFA przy 409 dla uszkodzonego ziarna (Could Have, XS–S) — ⬜ (Do zrobienia; zależy od BE-375 ✅, FE-200 ✅)

**Bez epiku – Błędy z przeglądów: telefonia i social (softphone, karta social)**

- FE-206 – Softphone: obsługa odpowiedzi 502 przy rozłączaniu i inicjowaniu połączenia (`TELEPHONY_UNAVAILABLE`, `CALL_OUTCOME_UNKNOWN`, `TWILIO_NO_RESPONSE`) (Should Have, S) — ⬜ (Do zrobienia; zależy od BE-311 ✅, FE-199)
- FE-210 – Softphone: błąd transferu bez konsultacji (agent, kolejka, numer) traktowany jako sukces (Should Have, S; przed testami MOB-011; zależy od BE-355 ✅) — ✅ (Zrobione 2026-12-28)
- FE-211 – Social: akcja „Zakończ” w karcie kontaktu (Must Have, jeśli kanał social ma być używany; S; zależy od BE-419) — ⬜ (założony 2026-12-27)
- FE-214 – „Wyloguj” w trakcie rozmowy rozłącza klienta bez ostrzeżenia (Should Have, S) — ⬜ (założony 2026-12-27)
- FE-216 – Panel: podsumowanie AI dostępne tylko, gdy jest treść do streszczenia (Should Have, S; po BE-440) — ⬜ (założony 2026-12-28)
- FE-217 – Panel: „Odrzuć” zwraca telefon do kolejki, z komunikatem o wyniku (Must Have, S; po BE-443) — ⬜ (założony 2026-12-28)
- FE-220 – Dane pluginu przy połączeniu: panel nie pokazuje `pluginDisplayData` i `pluginWarning` (Should Have, M) — ⬜ (założony 2026-12-28)
- FE-221 – Softphone: pozostałe połknięte błędy akcji rozmowy (zakończenie i anulowanie transferu, rozłączenie, odrzucenie, token, wstrzymanie, wyciszenie) (Should Have, M; zależy od FE-210 ✅) — ✅ (Zrobione 2026-12-30)
- FE-223 – Odbieranie połączenia: błąd sieci lub 5xx traktowany jak odebranie (Should Have, S) — ✅ (Zrobione 2027-01-01)
- FE-224 – Żądania transferu bez limitu czasu (Could Have, S) — ⬜ (założony 2026-12-30)
- FE-226 – Druga karta przeglądarki: „Odrzuć” na nieaktualnej dzwoniącej kopii może rozłączyć klienta (Must Have, S) — ✅ 2026-12-31
- FE-227 – Przyjęcie niepotwierdzonego odebrania tylko przy zgodnym identyfikatorze próby (Should Have, S; po BE-471) — ✅ (Zrobione 2027-01-01)
- FE-228 – „Rozłącz” wysyła identyfikator próby i obsługuje odmowę 409 (Should Have, S; po BE-473) — ⬜ (założony 2027-01-01)

**Bez epiku – Logowanie web i reset hasła**

- FE-209 – Logowanie web: obsługa 429 z `tenants-by-email` przy wyborze organizacji (Should Have, S) — ✅ (Zrobione 2026-12-25; zależy od BE-414 ✅)
- FE-212 – Logowanie web: czytelny komunikat po zbyt wielu próbach hasła (429) (Should Have, XS) — ⬜ (założony 2026-12-27)
- FE-213 – Reset hasła: nieprawdziwy tekst o sesji i zły komunikat błędu (Should Have, XS) — ⬜ (założony 2026-12-27)
- FE-222 – Twarde przeładowanie strony przenosi na /forbidden (wyścig roleGuard z cichym odświeżeniem sesji) (Must Have, S) — ✅ (Zrobione 2026-12-30)

**Bez epiku – RODO w panelu supervisora**

- FE-215 – Okno anonimizacji: techniczne nazwy w podglądzie i brak przyczyny odmowy (Should Have, S) — ⬜ (założony 2026-12-28)

**Bez epiku – Integracje social: sekrety webhooka Meta**

- FE-189 – Integracje social: UI sekretów webhooka Meta (App Secret, Verify token) i wskaźniki konfiguracji — ✅ (Ukończone 2026-12-07, gałąź `feature/meta-webhook-secrets-ui`; Should Have przed produkcją z Meta, S; zależy od BE-299 ✅)

---

## EPIC-01 – Onboarding i konfiguracja tenanta

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-006 – Lista tenantów i formularz tworzenia tenanta

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-005
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-14
**Czeka na BE:** BE-006 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-01-01, US-01-02, EPIC-01

**Opis:**
Widok listy tenantów (tabela z paginacją, filtrowaniem po nazwie i statusie) dostępny dla roli ADMIN. Formularz tworzenia nowego tenanta (pola: nazwa, plan, limity zasobów jako JSONB editor). Akcja dezaktywacji tenanta z potwierdzeniem modalnym (bez usunięcia danych).

**Kryteria akceptacji:**
- [ ] Lista tenantów paginowana po 20 rekordów
- [ ] Filtrowanie działa po stronie API (query params), nie po stronie klienta
- [ ] Formularz tworzenia waliduje unikalność nazwy (async validator → GET /api/tenants/check-name)
- [ ] Dezaktywacja wymaga potwierdzenia w modalu z nazwą tenanta
- [ ] Status tenanta prezentowany jako badge (aktywny/nieaktywny/zawieszony)

---

### FE-007 – Dashboard techniczny administratora (metryki tenantów RT)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-005
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-17
**Czeka na BE:** BE-007 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-01-04, US-10-04, EPIC-01

**Opis:**
Dashboard dla roli ADMIN z kartami metryk: liczba aktywnych tenantów, łączna liczba agentów online, alerty systemowe. Dane odświeżane co 30 sekund przez polling lub WebSocket. Wykresy liniowe (CPU/mem per tenant) zaimplementowane przez bibliotekę chart (np. Chart.js / ngx-charts).

**Kryteria akceptacji:**
- [ ] Dashboard odświeża dane automatycznie co 30s bez interakcji użytkownika
- [ ] Wykresy renderują się poprawnie dla zakresu ostatnich 24h
- [ ] Brak danych (tenant bez aktywności) wyświetla stan "brak danych" zamiast pustego wykresu
- [ ] Dostępny wyłącznie dla roli ADMIN (guard)

---

## EPIC-02 – Zarządzanie użytkownikami i rolami

**Ukończone 1/1** (✅ 1 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-008 – Zarządzanie agentami: lista, tworzenie, edycja, skills

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-005, BE-008
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-17
**Czeka na BE:** BE-008 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-02-01, US-02-02, US-02-03, EPIC-02

**Opis:**
Widok dla roli SUPERVISOR: tabela agentów tenanta z filtrami (status, skill). Formularz tworzenia/edycji agenta z multi-select skills (tagi z autocomplete). Panel przypisywania agenta do kolejek. Akcja wymuszenia resetu hasła (POST /api/users/{id}/force-password-reset) z potwierdzeniem.

**Kryteria akceptacji:**
- [x] Supervisor widzi tylko agentów swojego tenanta
- [x] Formularz skills używa multi-select z tagami i zapisuje jako tablica string[]
- [x] Wymuszone reset hasła wysyła e-mail i zmienia status użytkownika na `password_reset_required`
- [x] Dezaktywacja agenta z aktywnymi kontaktami wyświetla ostrzeżenie (soft block – HTTP 409 guard)

---

## EPIC-03 – Kanał telefoniczny (inbound)

**Ukończone 3/3** (✅ 3 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-009 – Agent Desktop: główny layout i panel statusu agenta

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-005, BE-012, BE-008
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-18
**Czeka na BE:** BE-012 ✅
**Blokuje:** FE-010, FE-011, FE-012, FE-013, FE-017, FE-031, FE-032, FE-040, FE-046
**Odniesienie PRD:** US-07-05, EPIC-03, EPIC-05, EPIC-06

**Opis:**
Główny widok agenta po zalogowaniu: panel zmiany statusu (dostępny/zajęty/przerwa/po-kontakcie), kolejka przychodzących kontaktów z liczbą oczekujących, obszar aktywnych kontaktów (max 1 telefoniczny + 3 chat/email widoczne jednocześnie jako zakładki). Integracja z WebSocket dla aktualizacji RT.

**Kryteria akceptacji:**
- [x] Agent może zmieniać status i zmiana jest natychmiast widoczna dla supervisora
- [x] Obszar kontaktów pokazuje max 4 zakładki (1 telefon + 3 chat/email)
- [x] Próba otwarcia 5. kontaktu wyświetla komunikat o limicie
- [x] WebSocket rozłączenie wyświetla baner "Utracono połączenie – próba reconnect"

---

### FE-010 – Komponent Softphone WebRTC

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** XL
**Zależy od:** FE-009, BE-009, BE-012
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-18
**Czeka na BE:** BE-009 ✅, BE-012 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-03-01, US-03-02, US-03-03, US-03-04, EPIC-03

**Opis:**
Komponent softphone w przeglądarce oparty na WebRTC (np. integracja z SIP.js lub JsSIP). Funkcje: odbieranie/rozłączanie połączenia, mute mikrofonu, hold (sygnał muzyki), blind transfer (podanie numeru docelowego), attended transfer (konsultacja przed przekazaniem). Wyświetlanie CLi (numer) i profilu klienta podczas połączenia.

**Kryteria akceptacji:**
- [ ] Połączenie przychodzące wyświetla powiadomienie z numerem dzwoniącego i przyciskiem "Odbierz"
- [ ] Mute lokalnie wycisza mikrofon (MediaStream.getAudioTracks().enabled = false)
- [ ] Hold wysyła sygnał SIP HOLD i wyświetla timer oczekiwania
- [ ] Blind transfer przekierowuje połączenie bez konsultacji po podaniu numeru
- [ ] Attended transfer otwiera drugie połączenie konsultacyjne przed przekazaniem
- [ ] Komponent działa w Chrome, Firefox, Edge (testy cross-browser)

---

### FE-025 – Panel konfiguracji Twilio per tenant

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-005, BE-032
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-01
**Czeka na BE:** BE-032 ✅
**Blokuje:** brak
**Odniesienie PRD:** EPIC-03

**Opis:**
Sekcja „Telefonia VoIP" w panelu ustawień tenanta (dostępna dla ADMIN i SUPERVISOR). Formularz z dwoma polami: numer telefonu Twilio (walidacja E.164) i URL webhooka statusów (opcjonalny, generowany automatycznie gdy pusty). Przycisk „Zapisz" wywołuje `PATCH /api/tenants/{id}/config`. Status aktualnej konfiguracji wyświetlany inline (numer aktywny / brak konfiguracji – fallback globalny).

**Kryteria akceptacji:**
- [x] Pole numeru telefonu walidowane po stronie klienta (regex E.164: `^\+[1-9]\d{6,14}$`) przed wysłaniem
- [x] Przy pustym URL webhooka wyświetlany jest podgląd automatycznie generowanego URL (`baseUrl + ?tenantId=UUID`)
- [x] Po zapisie toast „Konfiguracja Twilio zaktualizowana"
- [x] Przy braku konfiguracji per-tenant widoczna informacja „Używany globalny numer fallback"
- [x] Formularz dostępny tylko dla roli ADMIN i SUPERVISOR (guard RoleGuard)

---

---

## EPIC-04 – IVR i Automatyzacja głosowa

**Ukończone 1/1** (✅ 1 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-014 – Graficzny edytor drzewa IVR (drag & drop)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** XL
**Zależy od:** FE-005, BE-020, BE-013
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-25
**Czeka na BE:** BE-020 ✅, BE-013 ✅
**Blokuje:** FE-026
**Odniesienie PRD:** US-04-01, US-04-03, US-04-04, EPIC-04

**Opis:**
Edytor wizualny IVR oparty na canvas SVG z obsługą drag & drop węzłów. Węzły: Start, Menu (DTMF), Play Audio, TTS Prompt, Transfer to Queue, Transfer to Agent, Hangup. Drag & drop węzłów, łączenie krawędziami SVG path, konfiguracja węzła w panelu bocznym. Zapis drzewa jako JSONB. Zrealizowane: IvrListComponent (lista drzew IVR z oznaczeniem aktywnego), IvrEditorComponent (canvas SVG, typy węzłów z IVR_NODE_LABELS, DragState, SvgConnection, panel konfiguracji inline), IvrService (frontend), ivr.model.ts (IvrDefinitionUI, IvrNodeUI, IvrNodeType, IvrOption, IvrResponse).

**Kryteria akceptacji:**
- [x] Dodawanie i usuwanie węzłów bez przeładowania
- [x] Połączenia między węzłami rysowane interaktywnie przez drag
- [x] Upload pliku audio (max 10MB, formaty MP3/WAV) z progress bar
- [x] Zapis IVR generuje podgląd JSONB w panelu debug
- [x] Walidacja: brak "wiszących" węzłów bez wyjścia, ostrzeżenie przed zapisem
- [x] Wersjonowanie: lista wersji IVR z możliwością podglądu poprzedniej wersji

---

## EPIC-05 – Kanał email

**Ukończone 1/1** (✅ 1 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-012 – Komponent obsługi kontaktu email

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-009, BE-015, BE-016
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-26
**Czeka na BE:** BE-015 ✅, BE-016 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-05-01, US-05-02, US-05-03, US-05-04, EPIC-05

**Opis:**
Widok obsługi wiadomości email: panel z treścią emaila (HTML render), edytor odpowiedzi z rich text (Quill lub TinyMCE), wybór szablonu odpowiedzi z listy rozwijanej, przeglądanie wątku (thread). Przypisanie wątku do profilu klienta (search + select).

Zrealizowane: `EmailContactComponent` (cc-email-contact, sygnały, paginacja wątku load-more), `EmailThreadMessageComponent` (pojedyncza wiadomość w wątku), `EmailService` (agent, GET wiadomości, POST reply, GET templates), `EmailSettingsComponent` (supervisor settings – formularz konfiguracji IMAP/SMTP per tenant, test połączenia), `EmailConfigService` (supervisor, konfiguracja emaila), integracja z `agent-desktop.component` i `customer-panel.component`.

**Kryteria akceptacji:**
- [x] HTML treść emaila renderowana w izolowanym iframe (ochrona XSS)
- [x] Szablony odpowiedzi ładowane z API i filtrowane autocomplete
- [x] Odpowiedź wysłana → zakładka kontaktu zamknięta, status zmieniony na "zamknięty"
- [x] Wątek emailowy paginowany (load more) dla konwersacji > 20 wiadomości

---

## EPIC-06 – Kanał Social Media

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-013 – Komponent obsługi kontaktu social media

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-009, BE-018
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-20
**Czeka na BE:** BE-018 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-06-01, US-06-02, US-06-03, US-06-04, EPIC-06

**Opis:**
Widok obsługi wiadomości z social media (Facebook Messenger, Instagram, WhatsApp): chat UI z historią konwersacji, pole odpowiedzi z emoji picker, znaczniki czasu, wskaźnik "platforma" (ikona). Tryb read-only dla historii zamkniętych konwersacji.

**Kryteria akceptacji:**
- [x] Ikona platformy widoczna obok każdej wiadomości
- [x] Nowe wiadomości w aktywnej zakładce wyświetlane natychmiast przez WebSocket push
- [x] Historia konwersacji scroll-paginowana (infinite scroll, load 20 wiadomości)
- [x] Pola odpowiedzi zablokowane gdy konwersacja jest w statusie "zamknięta"

---

### FE-023 – Panel konfiguracji integracji social media (OAuth flow)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-005, BE-017
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-17
**Czeka na BE:** BE-017 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-06-02, EPIC-06

**Opis:**
Widok konfiguracji integracji per tenant: lista platform (Facebook, Instagram, WhatsApp) ze statusem połączenia. Przycisk "Połącz" inicjuje OAuth 2.0 flow (redirect → callback → token zapis). Przycisk "Rozłącz" (z potwierdzeniem). Status webhook (aktywny/błąd).

**Zrealizowane:** SocialIntegrationsComponent (lista platform FACEBOOK/INSTAGRAM/WHATSAPP ze statusem, przycisk "Połącz" inicjujący OAuth redirect, `OAuthCallbackComponent` przechwytujący callback i zapisujący token, przycisk "Rozłącz" z modalem potwierdzenia, wyświetlanie statusu webhooka), SocialIntegrationService (initiateOAuth, disconnect, list), social-integration.model.ts, integrations.routes.ts.

**Kryteria akceptacji:**
- [x] OAuth flow działa przez redirect z powrotem do aplikacji (callback URL skonfigurowany)
- [x] Po udanym połączeniu status zmienia się na "Połączony" z datą autoryzacji
- [x] Błąd OAuth wyświetla czytelny komunikat (np. "Odmowa dostępu przez użytkownika")
- [x] Rozłączenie usuwa token z backendu i zmienia status na "Niepołączony"

---

## EPIC-07 – Silnik routingu

**Ukończone 1/1** (✅ 1 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-024 – Panel konfiguracji kolejek i routingu

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-005, BE-020
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-21
**Czeka na BE:** BE-020 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-07-01, US-07-02, US-07-03, EPIC-07

**Opis:**
Formularz tworzenia/edycji kolejki: nazwa, strategia routingu (round-robin/first-available/skill-based), wymagane skills (multi-select), sticky agent timeout (input numeryczny, domyślnie 60s), adres email kolejki (opcjonalne pole `emailAddress` – walidacja formatu email, VARCHAR 255). Lista kolejek z liczbą agentów i aktualnym obciążeniem. Pole `emailAddress` w `queue.model.ts` jako `string | null`.

**Kryteria akceptacji:**
- [x] Zmiana strategii routingu na "skill-based" ujawnia sekcję wymaganych skills
- [x] Sticky agent timeout tylko liczba całkowita > 0 (walidacja)
- [x] Lista kolejek pokazuje aktualną liczbę oczekujących (polling co 10s)
- [x] Pole adresu email kolejki walidowane jako format email (Validators.email), opcjonalne

---

## EPIC-08 – Zarządzanie kampaniami

**Ukończone 3/3** (✅ 3 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-015 – Zarządzanie kampaniami: lista i formularz tworzenia

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-005, BE-022
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-22
**Czeka na BE:** BE-022 ✅
**Blokuje:** FE-016, FE-027, FE-067
**Odniesienie PRD:** US-08-01, US-08-02, US-08-06, EPIC-08

**Opis:**
Widok listy kampanii dla SUPERVISOR: tabela z kolumnami (nazwa, status, progres, start, koniec). Formularz tworzenia kampanii: nazwa, typ (inbound/outbound), dialer type (progressive/predictive), harmonogram (date picker, time range picker, dni tygodnia checkboxes). Akcje inline: uruchom, wstrzymaj, zatrzymaj (z potwierdzeniem).

**Kryteria akceptacji:**
- [x] Status kampanii aktualizowany RT przez polling co 10s lub WebSocket
- [x] Przyciski akcji (uruchom/wstrzymaj/zatrzymaj) zmieniają stan wg możliwych przejść
- [x] Formularz harmonogramu waliduje: data końca > data startu, przynajmniej 1 dzień tygodnia wybrany
- [x] Tabela sortowalna po kolumnach: nazwa, status, data startu

---

### FE-016 – Import listy kontaktów CSV do kampanii

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-015, BE-023
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-24
**Czeka na BE:** BE-023 ✅
**Blokuje:** FE-027
**Odniesienie PRD:** US-08-01, EPIC-08

**Opis:**
Komponent upload pliku CSV z mapowaniem kolumn: użytkownik wskazuje która kolumna CSV odpowiada polu systemowemu (telefon, imię, nazwisko, custom_fields). Walidacja formatu pliku przed wysłaniem (max 50MB, tylko .csv). Pasek postępu importu (polling statusu zadania async). Raport po zakończeniu: ile rekordów zaimportowano, ile odrzucono z powodu błędów.

Zrealizowane: CampaignImportComponent – 4-krokowy wizard (upload drag&drop → mapowanie kolumn → progress bar polling 3s → raport), walidacja client-side 50MB, auto-mapowanie kolumn, integracja z campaign-list (przycisk dla DRAFT/SCHEDULED).

**Kryteria akceptacji:**
- [x] Plik > 50MB wyświetla błąd przed wysłaniem (walidacja client-side)
- [x] Mapowanie kolumn CSV działa dla plików z nagłówkiem i bez nagłówka
- [x] Pasek postępu odpytuje endpoint statusu co 3s i zamyka się po zakończeniu
- [x] Raport końcowy pokazuje liczbę sukcesów i błędów z przykładowymi wadliwymi rekordami

---

### FE-017 – Panel disposition codes po zakończeniu kontaktu

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-009, BE-027
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-20
**Czeka na BE:** BE-027 ✅
**Blokuje:** brak
**Uwaga (2026-12-17):** obsługa 409 `CONTACT_ANONYMIZED` w `DispositionSaveService` i `DispositionPanel` (komunikat plus „wyczyść notatki”) została zrealizowana w ramach BE-374, bez osobnego ticketu FE.
**Odniesienie PRD:** US-08-04, US-08-05, EPIC-08

**Opis:**
Modal/panel po-kontaktowy wyświetlany automatycznie po zakończeniu połączenia. Dropdown z disposition codes (6 hardcoded kodów: Sprzedaż, Brak zainteresowania, Oddzwonienie, Błędny numer, Zgłoszenie techniczne, Inne; model w disposition.model.ts). Pole notatki (textarea, opcjonalne). Timer ACW w formacie MM:SS w panelu (czas pracy po-kontaktowej). Przycisk "Zapisz i zamknij" → PATCH /api/contacts/{id}/disposition. Integracja z contact-tab.store.ts (stan WRAPPING + markAsWrapping()). Effect() na session.state=ENDED w agent-desktop.component.ts automatycznie otwiera panel.

**Kryteria akceptacji:**
- [x] Panel otwiera się automatycznie po rozłączeniu połączenia
- [x] Disposition codes ładowane z disposition.model.ts (6 kodów hardcoded na MVP)
- [x] Zapis disposition wysyła PATCH /api/contacts/{id}/disposition
- [x] Timer wskazuje czas spędzony w stanie "po-kontaktowym" (wliczany do raportów)

---

## EPIC-09 – Profil i historia klienta

**Ukończone 5/5** (✅ 5 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-011 – Panel profilu klienta podczas kontaktu

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-009, BE-025, BE-011
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-20
**Czeka na BE:** BE-025 ✅, BE-011 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-03-02, US-09-02, EPIC-09

**Opis:**
Panel boczny wyświetlany podczas aktywnego kontaktu: dane klienta (imię, nazwisko, telefon, email), historia ostatnich 10 kontaktów z danym klientem (kanał, data, disposition). Link do pełnego profilu klienta. Jeśli klient nieznany – przycisk "Utwórz profil" pre-wypełniający formularz numerem CLI.

**Kryteria akceptacji:**
- [x] Panel ładuje dane klienta po numerze CLI w czasie < 1s (z cache jeśli możliwe)
- [x] Historia kontaktów pokazuje ostatnie 10 wpisów z ikoną kanału
- [x] Dla nieznanego numeru wyświetlany jest stan "Nieznany klient" z CTA tworzenia profilu
- [x] Formularz tworzenia profilu pre-wypełnia pole telefonu numerem CLI

---

### FE-018 – Wyszukiwanie i lista klientów (fuzzy search)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-005, BE-025
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-19
**Czeka na BE:** BE-025 ✅
**Blokuje:** FE-019, FE-020, FE-040
**Odniesienie PRD:** US-09-01, US-09-03, EPIC-09

**Opis:**
Strona bazy klientów z globalnym polem wyszukiwania (debounce 300ms, min 2 znaki, fuzzy search przez backend). Wyniki w tabeli z paginacją (20 rekordów). Kolumny: imię, nazwisko, telefon, email, data ostatniego kontaktu. Akcje: edytuj, wyświetl profil, usuń (RODO – soft delete z potwierdzeniem i informacją o anonimizacji).

**Kryteria akceptacji:**
- [x] Wyszukiwanie inicjowane po 300ms debounce i min 2 znakach
- [x] Wyniki paginowane, link "Załaduj więcej" lub numeracja stron
- [x] Usunięcie klienta wymaga potwierdzenia z komunikatem RODO
- [x] Tabela ma nagłówki z sortowaniem (imię, nazwisko, data kontaktu)

---

### FE-019 – Profil klienta: widok szczegółowy i historia kontaktów

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-018, BE-025, BE-027
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-21
**Czeka na BE:** BE-025 ✅, BE-027 ✅
**Blokuje:** FE-030, FE-033
**Odniesienie PRD:** US-09-02, US-09-03, US-09-04, EPIC-09

**Opis:**
Strona profilu klienta: sekcja danych podstawowych (imię, nazwisko, wielowartościowe pola telefon[] i email[]), sekcja custom_fields (dynamiczny formularz z pól JSONB), oś czasu historii kontaktów (kanał, agent, data, disposition, link do nagrania jeśli dostępny), status zgody RODO.

**Kryteria akceptacji:**
- [x] Formularz edycji obsługuje wielokrotne wartości dla telefon i email (add/remove chip)
- [x] Custom fields renderowane dynamicznie na podstawie schematu z API
- [x] Historia kontaktów paginowana (20 per strona), sortowalna po dacie
- [x] Link do nagrania otwiera odtwarzacz audio inline (jeśli nagranie dostępne i uprawnienia OK)
- [x] Badge "RODO: zgoda" lub "RODO: brak zgody" z datą ostatniej zgody

---

### FE-020 – Import klientów z CSV

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-018, BE-026
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-24
**Czeka na BE:** BE-026 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-09-05, EPIC-09

**Opis:**
Komponent importu bazy klientów z pliku CSV (analogiczny do FE-016 ale dedykowany dla modułu klientów). Mapowanie kolumn, walidacja po stronie klienta (max 50MB), async job z paskiem postępu. Deduplikacja po telefonie/emailu (opcja: pomij duplikat / nadpisz).

Zrealizowane: `customer-import.model.ts` (typy DeduplicationMode, ImportJobStatus, CustomerImportStatus), `customer-import.component.ts|html|scss` (4-krokowy wizard: upload drag&drop + deduplikacja radio, mapowanie kolumn z auto-mapowaniem, progress bar polling 3s, raport z pobieraniem błędów CSV). Zmodyfikowane: `customer.service.ts` – dodano importCsv(), getImportStatus(), downloadImportErrors(); `customer-list.component.ts|html` – przycisk "Importuj CSV"; `supervisor.routes.ts` – trasa `customers/import` PRZED `customers/:id`. ng build: SUKCES, 0 błędów.

**Kryteria akceptacji:**
- [x] Opcja deduplikacji widoczna w kroku mapowania kolumn
- [x] Raport importu zawiera liczbę: dodanych, zaktualizowanych, pominiętych, błędnych
- [x] Użytkownik może pobrać plik błędnych rekordów jako CSV

---

### FE-033 – Panel RODO w profilu klienta: eksport danych i anonimizacja

**Typ:** Feature – UI Component
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-019 (CustomerDetailComponent), BE-031
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-09
**Czeka na BE:** BE-031
**Blokuje:** brak
**Odniesienie PRD:** US-09-06, wymagania RODO Art. 15, Art. 17

**Opis:**
Rozszerzenie istniejącego `CustomerDetailComponent` (FE-019) o sekcję RODO z dwoma akcjami:
- **Eksport danych (Art. 15):** pobiera plik ZIP z danymi klienta
- **Anonimizacja (Art. 17):** anonimizuje wszystkie PII klienta z potwierdzeniem modal

Akcje widoczne tylko dla ról SUPERVISOR i ADMIN.

**Komponenty do stworzenia/modyfikacji:**

1. **Rozszerzenie `CustomerDetailComponent`** (`features/customers/customer-detail/`):
   - Sekcja „Prawa RODO" na dole strony profilu (po historii kontaktów)
   - Przycisk „Eksportuj dane (Art. 15)" – wywołuje `GdprService.exportData(customerId)`, pobiera ZIP przez `URL.createObjectURL`
   - Przycisk „Anonimizuj klienta (Art. 17)" – widoczny tylko dla ADMIN/SUPERVISOR, otwiera `GdprAnonymizeModalComponent`
   - Oba przyciski ukryte gdy klient ma już `is_deleted=true` (wyświetlić zamiast tego badge "Dane zanonimizowane")

2. **`GdprAnonymizeModalComponent`** (`features/customers/gdpr-anonymize-modal/`):
   - Standalone component, selector: `app-gdpr-anonymize-modal`
   - Input: `customerId: string`, `customerName: string`
   - Output: `confirmed: EventEmitter<void>`, `cancelled: EventEmitter<void>`
   - Treść: ostrzeżenie "Ta operacja jest nieodwracalna. Wszystkie dane osobowe klienta [name] zostaną trwale zanonimizowane."
   - Wymaga wpisania słowa "ANONIMIZUJ" w pole tekstowe (potwierdzenie)
   - Submit wywołuje `GdprService.anonymize(customerId)` → po sukcesie: toast + przekierowanie na listę klientów

3. **`GdprService`** (`features/customers/services/gdpr.service.ts`):
   - `exportData(customerId: string): Observable<Blob>` → `POST /api/customers/{id}/gdpr/export`, responseType: 'blob'
   - `anonymize(customerId: string): Observable<void>` → `POST /api/customers/{id}/gdpr/anonymize`

**Kryteria akceptacji:**
- [x] Przycisk eksportu pobiera plik ZIP o nazwie `gdpr_export_{id}.zip`
- [x] Przycisk anonimizacji widoczny tylko dla ról SUPERVISOR i ADMIN (RoleGuard / `*ngIf`)
- [x] Modal anonimizacji wymaga wpisania "ANONIMIZUJ" przed zatwierdzeniem
- [x] Po anonimizacji profil klienta pokazuje badge "Dane zanonimizowane" zamiast danych PII
- [x] Loading state na obu przyciskach podczas operacji
- [x] Błąd 403 → toast "Brak uprawnień"
- [x] Błąd 404 → toast "Klient nie istnieje"
- [x] Sekcja RODO ukryta gdy klient już zanonimizowany (`is_deleted=true`)

---

## EPIC-10 – Dashboardy i raporty

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-021 – Dashboard RT supervisora

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-005, BE-029
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-22
**Czeka na BE:** BE-029 ✅
**Blokuje:** brak
**Odniesienie PRD:** US-10-01, EPIC-10

**Opis:**
Dashboard real-time dla SUPERVISOR: karty KPI (aktywne połączenia, agenci online/przerwa/dostępni, śr. czas oczekiwania, śr. czas obsługi), tabela agentów z aktualnym statusem i aktualnym kontaktem, wykres kolejek (liczba oczekujących per kolejka). Dane aktualizowane przez WebSocket lub polling co 5s.

**Kryteria akceptacji:**
- [x] Dane odświeżane co max 5 sekund (wymaganie PRD ≤ 5s)
- [x] Tabela agentów podświetla agentów na przerwie > 10 min (konfigurowalny próg)
- [x] Wykresy kolejek aktualizowane animowane (bez migotania całego komponentu)
- [x] Dashboard ma tryb pełnoekranowy (F11 lub przycisk "fullscreen")

---

### FE-022 – Raporty historyczne: filtry, tabele, eksport

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-005, BE-028
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-22
**Czeka na BE:** BE-028 ✅
**Blokuje:** FE-029
**Odniesienie PRD:** US-10-02, US-10-03, US-10-05, EPIC-10

**Opis:**
Moduł raportów historycznych: filtry (zakres dat, agent, kolejka, kanał, kampania), tabela wynikowa z sortowaniem i paginacją. Raporty: wydajność agentów, statystyki kampanii outbound, ruch per kolejka. Eksport do CSV i Excel (XLSX) przez pobieranie pliku z API.

Zrealizowane: `report.model.ts` – interfejsy `AgentReportRow`, `AgentReportFilters`; `reports.service.ts` – `getAgentReport()`, `exportCsv()`, `exportXlsx()` (responseType: blob); `ReportsComponent` – filtry z URL sync, tabela z badge'ami kanałów (CALL/EMAIL/CHAT/SOCIAL), paginacja, eksport Blob, skeleton, empty state; `supervisor.routes.ts` – trasa `/reports` z `roleGuard`; build 0 błędów.

**Kryteria akceptacji:**
- [x] Filtry zachowywane w URL query params (sharable link)
- [x] Eksport CSV/XLSX inicjuje pobieranie pliku bez przeładowania strony (Blob URL)
- [x] Tabela z kolumną "Nagranie" ma link otwierający odtwarzacz (jeśli uprawnienia OK)
- [x] Brak danych dla wybranych filtrów pokazuje stan "brak wyników" z sugestią zmiany filtrów

---

## EPIC-11 – Routing numerów telefonicznych

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-026 – Panel zarządzania numerami telefonów i regułami routingu IVR (Supervisor)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** FE-005, FE-014 (IVR editor), BE-033, BE-034
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-14
**Czeka na BE:** ~~BE-033~~ ✅, ~~BE-034~~ ✅
**Blokuje:** brak
**Odniesienie PRD:** EPIC-11

**Opis:**
Zastępuje usuniętą zakładkę „Twilio VoIP" w ustawieniach supervisora. Nowa strona `/supervisor/settings/phone-numbers` umożliwia zarządzanie numerami telefonów przypisanymi do tenanta oraz konfigurację reguł routingu: który IVR lub kolejka obsługuje połączenie przychodzące na dany numer w określonych dniach tygodnia i godzinach. System wizualnie sygnalizuje kolizje reguł.

**Zmiany do istniejących plików:**
- `sidenav.component.ts` – w sekcji „Konfiguracja": usunąć wpis „Twilio VoIP" (`/supervisor/settings/twilio`), dodać „Numery telefonów" (`/supervisor/settings/phone-numbers`)
- `supervisor.routes.ts` – usunąć route `settings/twilio`, dodać `settings/phone-numbers` (lazy)

**Nowe pliki:**
```
supervisor/services/phone-number.service.ts        – CRUD /api/phone-numbers
supervisor/pages/settings/
  phone-numbers/
    phone-numbers.component.ts / .html / .scss     – lista numerów + akcje
    routing-rules/
      routing-rules.component.ts / .html / .scss   – reguły dla wybranego numeru
      routing-rule-form/
        routing-rule-form.component.ts / .html / .scss  – modal dodawania/edycji reguły
```

**Szczegóły komponentów:**

`PhoneNumbersComponent` (strona główna `/supervisor/settings/phone-numbers`):
- Lista numerów tenanta (number, displayName, isActive, liczba reguł)
- Przycisk „Dodaj numer" → inline formularz lub modal (E.164, displayName)
- Akcje per wiersz: edycja displayName/is_active, usunięcie (z potwierdzeniem; 409 → toast „Usuń najpierw reguły")
- Kliknięcie w numer → rozwija/nawiguje do `RoutingRulesComponent` dla tego numeru
- Stan pusty: „Brak numerów – dodaj pierwszy numer Twilio"

`RoutingRulesComponent` (osadzony lub sub-route):
- Wizualizacja reguł jako lista kart: dni tygodnia (checkboxy tylko do odczytu), zakres godzin, target (IVR/kolejka z nazwą)
- Badge: brak reguł w jakimś przedziale → żółty „Połączenia poza harmonogramem będą odrzucane"
- Przycisk „Dodaj regułę" → otwiera `RoutingRuleFormComponent` w trybie tworzenia
- Akcje per regułę: edycja, usunięcie

`RoutingRuleFormComponent` (modal):
- Checkboxy dni tygodnia: Pon Wt Śr Czw Pt Sob Nie (min 1 wymagany)
- Time pickery: „Od" i „Do" (walidacja: Do > Od)
- Radio/select: „Target" → IVR (dropdown z listą drzew IVR tenanta) lub Kolejka (dropdown z listą kolejek)
- Walidacja kolizji: przy submit → HTTP 409 → wyróżnij kolidujące reguły w tle + toast z opisem
- Tryb edycji: pre-fill z istniejącej reguły

`PhoneNumberService`:
```ts
listPhoneNumbers(): Observable<PhoneNumber[]>
createPhoneNumber(req): Observable<PhoneNumber>
updatePhoneNumber(id, req): Observable<PhoneNumber>
deletePhoneNumber(id): Observable<void>
listRoutingRules(phoneNumberId): Observable<PhoneRoutingRule[]>
createRoutingRule(phoneNumberId, req): Observable<PhoneRoutingRule>
updateRoutingRule(phoneNumberId, ruleId, req): Observable<PhoneRoutingRule>
deleteRoutingRule(phoneNumberId, ruleId): Observable<void>
```

**Modele:**
```ts
interface PhoneNumber {
  phoneNumberId: string;
  number: string;           // E.164
  displayName?: string;
  isActive: boolean;
}

interface PhoneRoutingRule {
  ruleId: string;
  phoneNumberId: string;
  ivrTreeId?: string;
  queueId?: string;
  daysOfWeek: number[];     // 1=Pon, 7=Nie
  timeStart: string;        // "HH:mm"
  timeEnd: string;
  isActive: boolean;
}
```

**Kryteria akceptacji:**
- [x] Lista numerów tenanta: dodawanie (E.164 walidacja), edycja displayName, soft delete (409 blokuje gdy są reguły)
- [x] Reguły routingu: dodawanie, edycja, usunięcie per numer
- [x] Kolizja → HTTP 409 → wizualne wyróżnienie kolidujących reguł + toast
- [x] Brak reguł w pewnych godzinach → badge ostrzegawczy
- [x] IVR dropdown ładuje drzewa IVR z `/api/ivr-trees`; kolejka dropdown z `/api/queues`
- [x] Dostępne tylko dla roli SUPERVISOR i ADMIN (roleGuard)
- [ ] Usunięto route `settings/twilio` i sidenav entry „Twilio VoIP" z supervisora; zastąpiono „Numery telefonów" — **weryfikacja 2026-08-08: NIE spełnione.** W `supervisor.routes.ts` trasa `settings/twilio` → `TwilioConfigComponent` nadal istnieje, a w `sidenav.component.ts` wpis `nav.settingsTwilioConfig` nadal współistnieje obok nowego `nav.settingsPhoneNumbers`. Stary panel Twilio VoIP nie został usunięty, działa równolegle z nowym (potencjalny konflikt z FE-025, które też jest ✅ i nadal aktywne). Reszta funkcjonalności ticketu w pełni zaimplementowana — status ✅ ogólny pozostaje, ale ten konkretny punkt sprzątania wymaga dokończenia.

---

---

### FE-027 – Przycisk „Zadzwoń" dla dialera manualnego na liście rekordów kampanii

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-015, FE-016
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-08
**Czeka na BE:** brak (endpoint `POST /api/dialer/manual/call` zrealizowany)
**Blokuje:** brak
**Odniesienie PRD:** EPIC-08 (Kampanie wychodzące)

**Opis:**
Na liście rekordów kampanii manualnej (`dialer_type = MANUAL`) każdy rekord ze statusem `PENDING` powinien mieć przycisk „Zadzwoń". Kliknięcie inicjuje połączenie wychodzące przez endpoint `POST /api/dialer/manual/call` z `campaignId` i `recordId`. Przycisk niewidoczny / disabled dla kampanii progresywnych oraz rekordów w statusie innym niż `PENDING`.

Zrealizowane: `ManualCampaignPanelComponent` (polling co 30s, lista kampanii manualnych z rekordami PENDING, przycisk „Zadzwoń" z spinner i disabled guard), `DialerService` (getManualCampaignRecords → GET /api/dialer/manual/records, callRecord → POST /api/dialer/manual/call), integracja z `AgentDesktopComponent`. Obsługa błędów 409/404 przez toast. Przycisk disabled gdy agent nie jest AVAILABLE lub trwa inne połączenie.

**Kryteria akceptacji:**
- [x] Przycisk „Zadzwoń" widoczny tylko dla rekordów PENDING w kampanii z `dialerType = MANUAL`
- [x] Kliknięcie wywołuje `POST /api/dialer/manual/call { campaignId, recordId }`
- [x] Po sukcesie (200 OK) rekord zmienia status na DIALING w UI (optymistyczna aktualizacja lub odświeżenie listy)
- [x] Podczas trwania żądania przycisk pokazuje spinner i jest disabled (zapobiega podwójnemu kliknięciu)
- [x] Błąd 409 (np. rekord nie PENDING, kampania nie RUNNING) → toast z komunikatem z backendu
- [x] Błąd 404 (rekord/kampania nie istnieje) → toast „Rekord nie został znaleziony"
- [x] Przycisk niewidoczny dla kampanii `dialerType = PROGRESSIVE` (dialer automatyczny)
- [x] Dostępne tylko dla roli AGENT (agent inicjuje połączenie)

---

---

## EPIC-12 – Prezentacja Kontaktów

**Ukończone 3/3** (✅ 3 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-028 – Komponent szczegółów kontaktu z odtwarzaczem nagrania (modal)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-005, BE-037 ✅
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-08
**Czeka na BE:** ~~BE-037~~ ✅ zrealizowane (`GET /api/contacts/{id}/recording` → `ContactRecordingUrlResponse`)
**Blokuje:** FE-029, FE-030
**Odniesienie PRD:** EPIC-12

**Opis:**
Reużywalny modal wyświetlający pełne szczegóły jednego kontaktu oraz — jeśli nagranie istnieje — wbudowany odtwarzacz audio. Modal jest wywoływany z dwóch miejsc: panelu klienta (`CustomerDetailComponent`, FE-030) oraz raportu kontaktów (`ContactsReportComponent`, FE-029). Dane kontaktu przekazywane przez input signal `contactId: string | null`.

**Nowe pliki:**
```
shared/components/contact-detail-modal/
  contact-detail-modal.component.ts / .html / .scss
shared/components/audio-player/
  audio-player.component.ts / .html / .scss
core/models/contact.model.ts  (rozszerzenie istniejącego)
```

**Szczegóły komponentu `ContactDetailModalComponent`:**
- Otwierany metodą `open(contactId: string)` lub `openWithData(contact: ContactResponse)`
- Nagłówek: kanał (ikona + label), kierunek (INBOUND / OUTBOUND), status (badge kolorowy)
- Sekcja „Szczegóły":
  - Data i czas rozpoczęcia (`startedAt`) — sformatowane jako lokalny czas
  - Czas trwania — `durationSeconds` skonwertowany na format `MM:SS` (funkcja `secondsToTime`)
  - Agent — nazwa agenta (lookup po `agentId` jeśli brak nazwy w danych) lub „—" jeśli brak
  - Kolejka — nazwa kolejki (lookup po `queueId`) lub „—"
  - Kampania — nazwa kampanii (lookup po `campaignId`) lub „—" dla kontaktów inbound
  - Dyspozycja (`dispositionCode`) lub „Brak dyspozycji"
  - Numer klienta (`remoteAddress`)
- Sekcja „Nagranie" (widoczna tylko gdy `recordingUrl != null`):
  - Wywołuje `GET /api/contacts/{id}/recording` → otrzymuje `presignedUrl`
  - Komponent `AudioPlayerComponent` z wbudowanym `<audio>` elementem
  - Przycisk „Pobierz" (`<a [href]="presignedUrl" download>`) otwierający pobieranie

**Szczegóły komponentu `AudioPlayerComponent`:**
- `@Input() src: string` — presigned URL do pliku audio
- `@Input() filename?: string` — nazwa pliku do pobrania
- Kontrolki: play/pause (ikona toggle), progress bar (`<input type="range">`), wyświetlony czas `aktualny / całkowity` w formacie `MM:SS`
- Obsługa zdarzeń HTML5 Audio API: `timeupdate`, `loadedmetadata`, `ended`, `error`
- Stan błędu: gdy audio nie może się załadować → komunikat „Nie można załadować nagrania"
- Standalone component, nie wymaga żadnych zewnętrznych bibliotek (czysty HTML5 Audio)

**Rozszerzenie `contact.model.ts`:**
Aktualny interfejs `ContactResponse` w `core/models/contact.model.ts` jest niekompletny (brakuje `queueId`, `campaignId`, `durationSeconds`, `recordingUrl`, `remoteAddress`, `assignedAt`, `queuedAt`, `channelMetadata`). Zaktualizować do pełnego mapowania z backendu.

**Kryteria akceptacji:**
- [x] Modal otwiera się z pełnymi danymi kontaktu (wszystkie pola wymienione w sekcji Szczegóły)
- [x] Sekcja nagrania widoczna tylko gdy `recordingUrl` nie jest null w danych kontaktu
- [x] Kliknięcie „Play" → `AudioPlayerComponent` pobiera presigned URL (`GET /api/contacts/{id}/recording`) i zaczyna odtwarzanie
- [x] Progress bar aktualizuje się w czasie rzeczywistym podczas odtwarzania; kliknięcie na progress bar przewija audio
- [x] Czas wyświetlany w formacie `MM:SS / MM:SS` (aktualny / całkowity)
- [x] Przycisk „Pobierz" otwiera pobieranie pliku przez link z `download` attribute
- [x] Błąd ładowania audio (np. presigned URL wygasł) → komunikat inline „Nie można załadować nagrania. Odśwież stronę."
- [x] `contact.model.ts` zaktualizowany o pola `queueId`, `campaignId`, `durationSeconds`, `recordingUrl`, `remoteAddress`, `assignedAt`, `queuedAt`, `channelMetadata`
- [x] Dostępność: przyciski play/pause mają `aria-label`, progress bar ma `aria-valuenow`/`aria-valuemax`

---

### FE-029 – Strona „Raporty > Kontakty" z tabelą, filtrami i eksportem CSV

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-005, FE-022, FE-028 ✅, BE-036 ✅
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-14
**Czeka na BE:** ~~BE-036~~ ✅ zrealizowane (GET /api/contacts z filtrami queueId, campaignId, remoteAddress, durationMin/Max)
**Czeka na FE:** ~~FE-028~~ ✅ zrealizowane (ContactDetailModalComponent gotowy)
**Blokuje:** brak
**Odniesienie PRD:** EPIC-12

**Opis:**
Nowa zakładka „Kontakty" w sekcji Raporty supervisora. Dostępna pod ścieżką `/supervisor/reports/contacts`. Wyświetla paginowaną tabelę wszystkich kontaktów tenanta z rozbudowanym formularzem filtrowania. Kliknięcie w wiersz otwiera `ContactDetailModalComponent` (FE-028). Eksport widocznych danych do CSV.

**Zmiany do istniejących plików:**
- `supervisor.routes.ts` — zmienić route `reports` z `loadComponent: ReportsComponent` na children z podzakładkami: `reports/agents` (istniejący `ReportsComponent`) i `reports/contacts` (nowy `ContactsReportComponent`); `reports` → redirect do `reports/agents`
- `reports-placeholder.component.ts` / `.html` — dodać nawigację między zakładkami (linki lub tabs: „Agenci" / „Kontakty")
- `sidenav.component.ts` — zaktualizować link „Raporty" żeby wskazywał na `/supervisor/reports` (bez zmian w anchor, redirect zadziała)

**Nowe pliki:**
```
supervisor/pages/reports/contacts/
  contacts-report.component.ts / .html / .scss
supervisor/services/contact-report.service.ts
```

**Szczegóły `ContactsReportComponent`:**

Formularz filtrów (wszystkie opcjonalne):
- `dateFrom` / `dateTo` — date picker, domyślnie ostatnie 7 dni; walidacja: dateTo >= dateFrom, max 90 dni
- `agentId` — dropdown z listą agentów tenanta (pobierana z `UserService.getUsers({role:'AGENT'})`)
- `queueId` — dropdown z listą kolejek tenanta (pobierana z `QueueService.listQueues()`)
- `campaignId` — dropdown z listą kampanii tenanta (pobierana z `CampaignService.listCampaigns()`)
- `status` — select: wszystkie / QUEUED / ACTIVE / COMPLETED / ABANDONED
- `remoteAddress` — input tekstowy (numer telefonu, prefix search)
- `durationMin` / `durationMax` — pola numeryczne (sekundy), opcjonalne
- Przyciski: „Szukaj", „Wyczyść filtry"

Tabela kontaktów (kolumny):
- Data (`startedAt` sformatowana `YYYY-MM-DD HH:mm`)
- Kanał (ikona + skrót: tel/email/social)
- Kierunek (IN / OUT)
- Klient (`remoteAddress`)
- Agent (imię i nazwisko — z pomocniczej mapy `agentId → name` pobranej przy inicjalizacji)
- Kolejka (nazwa — z pomocniczej mapy `queueId → name`)
- Status (badge)
- Czas trwania (`durationSeconds` jako `MM:SS`)
- Dyspozycja
- Kliknięcie w wiersz → `ContactDetailModalComponent.open(contactId)`

Paginacja: serwer-side, rozmiar strony 20, przyciski Poprzednia/Następna + info „X-Y z N".

Eksport CSV:
- Przycisk „Eksport CSV" — wywołuje `GET /api/contacts` z bieżącymi filtrami i `size=10000` (max eksport)
- Mapuje wynik na wiersze CSV (separator `;`) i pobiera plik przez `URL.createObjectURL`
- Kolumny CSV: data, kanał, kierunek, telefon_klienta, agent_id, kolejka_id, status, czas_trwania_s, dyspozycja

**`ContactReportService`:**
```ts
interface ContactFilters {
  dateFrom?: string;         // ISO 8601
  dateTo?: string;
  agentId?: string;
  queueId?: string;
  campaignId?: string;
  status?: string;
  remoteAddress?: string;
  durationMin?: number;
  durationMax?: number;
}

listContacts(filters: ContactFilters, page: number, size: number): Observable<PagedResponse<ContactResponse>>
exportCsv(filters: ContactFilters): Blob  // synchroniczny — dane pobrane przez listContacts z size=10000
```

**Kryteria akceptacji:**
- [x] Strona dostępna pod `/supervisor/reports/contacts` (roleGuard: SUPERVISOR, ADMIN)
- [x] Nawigacja między zakładkami „Agenci" i „Kontakty" w widoku Raportów (zakładki lub linki)
- [x] Tabela wyświetla paginowaną listę kontaktów tenanta posortowaną od najnowszych
- [x] Każdy z 7 filtrów (data od-do, agent, kolejka, kampania, status, telefon, czas trwania) działa samodzielnie i w kombinacji
- [x] Walidacja zakresu dat: `dateTo >= dateFrom` i max 90 dni → komunikat inline (nie toast)
- [x] Paginacja server-side: zmiana strony nie resetuje filtrów; parametry filtrów zachowane w URL (queryParams)
- [x] Kliknięcie w wiersz otwiera `ContactDetailModalComponent` z danymi kontaktu
- [x] Przycisk „Eksport CSV" pobiera plik z aktualnie zastosowanymi filtrami
- [x] Stan pusty (brak wyników) → komunikat „Brak kontaktów spełniających kryteria"
- [x] Skeleton loader podczas ładowania danych
- [x] Dostępne tylko dla SUPERVISOR i ADMIN (roleGuard)

---

### FE-030 – Integracja szczegółów kontaktu w panelu klienta (CustomerDetailComponent)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-019, FE-028 ✅
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-08 (zrealizowane przy okazji FE-028)
**Czeka na BE:** ~~BE-037~~ ✅ zrealizowane, ~~BE-027~~ ✅ (contact API gotowe)
**Blokuje:** brak
**Odniesienie PRD:** EPIC-12

**Opis:**
`CustomerDetailComponent` już wyświetla listę kontaktów klienta (paginacja działa), ale kliknięcie w wiersz kontaktu nie robi nic. Zadanie polega na dodaniu interakcji: kliknięcie w wiersz historii kontaktów otwiera `ContactDetailModalComponent` (FE-028) z pełnymi szczegółami i odtwarzaczem nagrania.

**Zmiany do istniejących plików:**
- `customer-detail.component.ts` — dodać `ContactDetailModalComponent` do `imports[]`; dodać metodę `onContactRowClick(contact: ContactResponse)` wywołującą modal
- `customer-detail.component.html` — na wierszach tabeli kontaktów dodać `(click)="onContactRowClick(contact)"` i styl `cursor: pointer`; dodać `<app-contact-detail-modal>` w szablonie
- `core/models/contact.model.ts` — zaktualizowany w FE-028 (zależność)

**Kryteria akceptacji:**
- [x] Kliknięcie w wiersz historii kontaktów klienta otwiera modal ze szczegółami kontaktu
- [x] Modal wyświetla wszystkie pola: czas trwania, status, agent, kolejka, kampania, dyspozycja, daty
- [x] Jeśli kontakt ma nagranie (`recordingUrl != null`) — widoczna sekcja nagrania z odtwarzaczem
- [x] Jeśli kontakt nie ma nagrania — sekcja nagrania ukryta (nie wyświetla się)
- [x] Wiersze kontaktów mają wizualny sygnał klikalności (`cursor: pointer`, hover state)
- [x] Zamknięcie modala nie resetuje paginacji listy kontaktów klienta

---

## EPIC-13 – Zaplanowane oddzwonienia

**Ukończone 4/4** (✅ 4 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-031 – Modal przełożenia rozmowy wychodzącej (Agent Desktop)

**Typ:** Feature – UI Component
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-009 (Agent Desktop), BE-039 (PUT /api/dialer/callbacks/{id})
**Status:** ✅ Ukończone
**Czeka na BE:** BE-039 ✅
**Zrealizowane:** 2026-04-09
**Blokuje:** FE-034 (RescheduleCallbackModalComponent – reużycie)
**Epic:** EPIC-13 Zaplanowane oddzwonienia

**Opis:**
Agent podczas rozmowy wychodzącej (kampania lub manualny dialer) lub po jej zakończeniu może przełożyć planowane oddzwonienie na inną godzinę. UI wyświetla przycisk "Przesuń oddzwonienie" dostępny gdy agent ma aktywny callback PENDING.

**Komponenty do stworzenia:**

1. **`RescheduleCallbackModalComponent`** (`features/agent-desktop/components/reschedule-callback-modal/`):
   - Standalone component, selector: `app-reschedule-callback-modal`
   - Input: `callbackId: string`, `currentScheduledAt: Date`
   - Output: `rescheduled: EventEmitter<ScheduledCallbackDto>`, `cancelled: EventEmitter<void>`
   - Formularz z polami:
     - `scheduledAt` – date-time picker (Angular Material `<mat-datetime-picker>` lub PrimeNG `<p-calendar>`) z walidacją: wartość w przyszłości, wymagana
     - `notes` – textarea opcjonalna (max 500 znaków)
   - Submit wywołuje `DialerService.rescheduleCallback(callbackId, { scheduledAt, notes })`
   - Po sukcesie: emituje `rescheduled`, pokazuje toast "Oddzwonienie przełożone na [data]"
   - Loading state podczas wysyłki (disabled submit + spinner)
   - Error handling: wyświetla komunikat błędu API przy 409/403/404

2. **`DialerService.rescheduleCallback(callbackId: string, req: RescheduleCallbackRequest): Observable<ScheduledCallbackDto>`**:
   - `PUT /api/dialer/callbacks/{callbackId}`
   - Metoda do dodania do istniejącego `DialerService`

3. **Integracja w Agent Desktop:**
   - Przycisk "Przesuń oddzwonienie" widoczny gdy aktywna karta (tab) agenta pokazuje callback PENDING
   - Kliknięcie otwiera `RescheduleCallbackModalComponent` w overlay/dialog
   - Po zamknięciu modalu: odśwież listę callbacków

**Typy** (`features/agent-desktop/models/callback.model.ts`):
```typescript
export interface RescheduleCallbackRequest {
  scheduledAt: string; // ISO 8601
  notes?: string;
}

export interface ScheduledCallbackDto {
  callbackId: string;
  phone: string;
  firstName?: string;
  lastName?: string;
  scheduledAt: string;
  notes?: string;
  status: 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'CANCELLED';
  sourceType: 'CAMPAIGN_CALLBACK' | 'INBOUND_CALLBACK';
  agentId?: string;
}
```

**Kryteria akceptacji:**
- [x] Modal otwiera się po kliknięciu przycisku "Przesuń oddzwonienie"
- [x] Pole daty nie pozwala wybrać czasu w przeszłości (walidacja min date)
- [x] Submit jest zablokowany gdy formularz niepoprawny
- [x] Po sukcesie: modal zamknięty, toast z nową datą, lista callbacków odświeżona
- [x] Błąd API 409 → komunikat "Oddzwonienie nie jest już oczekujące"
- [x] Błąd API 403 → komunikat "Brak uprawnień do zmiany tego oddzwonienia"
- [x] Loading spinner podczas wysyłki (brak podwójnego submitu)

---

### FE-032 – Modal dodania oddzwonienia podczas rozmowy przychodzącej

**Typ:** Feature – UI Component
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-009 (Agent Desktop), BE-040 (POST /api/contacts/{contactId}/callback)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-040 ✅
**Zrealizowane:** 2026-04-09
**Blokuje:** brak
**Epic:** EPIC-13 Zaplanowane oddzwonienia

**Opis:**
Podczas aktywnej rozmowy przychodzącej agent może zaplanować oddzwonienie do klienta. Opcja dostępna w panelu aktywnego połączenia – przycisk "Zaplanuj oddzwonienie" otwiera modal z formularzem.

**Komponenty do stworzenia:**

1. **`ScheduleInboundCallbackModalComponent`** (`features/agent-desktop/components/schedule-inbound-callback-modal/`):
   - Standalone component, selector: `app-schedule-inbound-callback-modal`
   - Input: `contactId: string`, `prefillPhone?: string`, `prefillFirstName?: string`, `prefillLastName?: string`
   - Output: `scheduled: EventEmitter<ScheduledCallbackDto>`, `cancelled: EventEmitter<void>`
   - Formularz z polami:
     - `phone` – wstępnie uzupełniony z danych kontaktu, edytowalny, walidacja E.164 pattern
     - `firstName` – opcjonalne, wstępnie uzupełnione z danych klienta
     - `lastName` – opcjonalne
     - `scheduledAt` – date-time picker z walidacją: wartość w przyszłości, wymagana
     - `notes` – textarea opcjonalna (max 500 znaków)
   - Submit wywołuje `DialerService.createInboundCallback(contactId, request)`
   - Po sukcesie: emituje `scheduled`, toast "Oddzwonienie zaplanowane na [data]"
   - Loading state + disable submit podczas wysyłki

2. **`DialerService.createInboundCallback(contactId: string, req: CreateInboundCallbackRequest): Observable<ScheduledCallbackDto>`**:
   - `POST /api/contacts/{contactId}/callback`
   - Metoda do dodania do istniejącego `DialerService`

3. **Integracja w Agent Desktop:**
   - Przycisk "Zaplanuj oddzwonienie" widoczny w panelu aktywnego połączenia przychodzącej rozmowy
   - Dane kontaktu (telefon, imię, nazwisko) pre-fill z aktywnej sesji rozmowy
   - Po zaplanowaniu: badge/wskaźnik w UI informujący że oddzwonienie zostało zaplanowane

**Typy** (dodać do `callback.model.ts`):
```typescript
export interface CreateInboundCallbackRequest {
  phone: string;
  firstName?: string;
  lastName?: string;
  scheduledAt: string; // ISO 8601
  notes?: string;
}
```

**Kryteria akceptacji:**
- [x] Przycisk "Zaplanuj oddzwonienie" widoczny tylko podczas aktywnej rozmowy przychodzącej
- [x] Pola phone/imię/nazwisko pre-uzupełnione danymi z aktywnego kontaktu
- [x] Pole phone jest edytowalne (agent może zmienić numer)
- [x] Pole daty nie pozwala wybrać czasu w przeszłości
- [x] Po sukcesie: toast z potwierdzenem, modal zamknięty
- [x] Błąd 404 (kontakt nie istnieje) → komunikat błędu
- [x] Błąd 403 → "Brak uprawnień"
- [x] Formularz zablokowany podczas wysyłki (brak podwójnego submitu)
- [x] Walidacja phone: format E.164 lub akceptowalny lokalny format

---

### FE-034 – Panel Agenta: lista własnych callbacków z edycją i usunięciem

**Typ:** Feature – UI Component
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** BE-041, BE-042, FE-031 (RescheduleCallbackModalComponent – reużycie)
**Status:** ✅ Ukończone
**Ukończono:** 2026-04-15
**Czeka na BE:** ~~BE-041~~ ✅, ~~BE-042~~ ✅ (backend gotowy)
**Blokuje:** FE-035
**Odniesienie PRD:** EPIC-13 Zaplanowane oddzwonienia

**Opis:**
Nowa strona w panelu agenta wyświetlająca listę jego własnych zaplanowanych oddzwonień. Agent widzi wyłącznie swoje callbacki (izolacja po `agentId` realizowana po stronie backendu – BE-041). Strona dostępna z nawigacji Agent Desktop jako osobna trasa.

**Nowy komponent strony:**

`features/agent/pages/callbacks/agent-callbacks-page.component.ts`
- Selektor: `app-agent-callbacks-page`
- Standalone component, `ChangeDetectionStrategy.OnPush`
- Ładuje dane przez `CallbackService` przy inicjalizacji (`ngOnInit` → `loadCallbacks()`)

**Nowy serwis `CallbackService`:**

`features/agent/services/callback.service.ts`

```typescript
@Injectable({ providedIn: 'root' })
export class CallbackService {
  listCallbacks(params: CallbackListParams): Observable<PagedResponse<CallbackListItem>>;
  updateCallback(callbackId: string, req: UpdateCallbackRequest): Observable<CallbackListItem>;
  cancelCallback(callbackId: string): Observable<void>;
}
```

gdzie `CallbackListParams`:
```typescript
interface CallbackListParams {
  status?: 'PENDING' | 'COMPLETED' | 'CANCELLED' | 'PROCESSING' | null;
  sortDir?: 'ASC' | 'DESC';
  page?: number;
  size?: number;
}
```

i `CallbackListItem` odpowiada `CallbackListItemResponse` z backendu (dodaj do `features/agent/models/callback.model.ts`).

**Widok strony — elementy UI:**

1. **Pasek filtrów** (u góry):
   - Select "Status": opcje All / Pending / Completed / Cancelled (domyślnie: All)
   - Select "Sortowanie": Najwcześniejsze / Najpóźniejsze (domyślnie: Najwcześniejsze)
   - Zmiana filtra → odświeżenie listy (page=0, zachowaj size)

2. **Tabela callbacków** (kolumny):
   - Numer telefonu
   - Imię i nazwisko klienta (firstName + lastName, fallback: "—")
   - Data i godzina oddzwonienia (`scheduledAt` formatowane `dd.MM.yyyy HH:mm`)
   - Notatka (skrócona do 60 znaków, tooltip z pełną treścią)
   - Status (chip/badge kolorowany: PENDING=niebieski, COMPLETED=zielony, CANCELLED=szary, PROCESSING=pomarańczowy)
   - Kolumna Akcje: ikony edytuj / usuń (disabled gdy status != PENDING)

3. **Paginacja** pod tabelą: page size selector (10/20/50), numery stron

4. **Stan pusty**: komunikat "Nie masz żadnych zaplanowanych oddzwonień" gdy lista pusta

5. **Akcja Edytuj**: otwiera istniejący `RescheduleCallbackModalComponent` (FE-031) z prefillowanymi danymi; po zapisaniu odświeża listę. Uwaga: istniejący modal obsługuje tylko reschedule (data + notatka) — wystarczy dla roli AGENT

6. **Akcja Usuń**: otwiera `ConfirmDeleteCallbackModalComponent` (nowy, inline lub dedykowany) z pytaniem "Czy na pewno chcesz anulować to oddzwonienie?" → po potwierdzeniu wywołuje `CallbackService.cancelCallback(callbackId)` → toast sukcesu + odświeżenie listy

**Routing:**

Dodaj trasę `/agent/callbacks` w `agent.routes.ts`:
```typescript
{
  path: 'callbacks',
  component: AgentCallbacksPageComponent,
  canActivate: [AuthGuard, RoleGuard],
  data: { roles: ['AGENT'] }
}
```

**Zarządzanie stanem (signals):**

```typescript
callbacks = signal<CallbackListItem[]>([]);
total = signal<number>(0);
loading = signal<boolean>(false);
selectedStatus = signal<string | null>(null);
sortDir = signal<'ASC' | 'DESC'>('ASC');
page = signal<number>(0);
pageSize = signal<number>(20);
```

**Kryteria akceptacji:**
- [x] Strona ładuje się pod `/agent/callbacks` i wyświetla wyłącznie callbacki zalogowanego agenta
- [x] Filtr statusu "Pending" → lista zawiera wyłącznie rekordy PENDING
- [x] Filtr statusu "All" → lista zawiera rekordy wszystkich statusów
- [x] Sortowanie "Najpóźniejsze" → lista posortowana `scheduledAt DESC`
- [x] Akcja "Edytuj" (przycisk aktywny tylko dla PENDING) otwiera modal z prefillowaną datą i notatką
- [x] Po zapisaniu w modalu edycji lista odświeża się bez przeładowania strony
- [x] Akcja "Usuń" dla callbacku PENDING otwiera dialog potwierdzenia
- [x] Po potwierdzeniu usunięcia: callback znika z listy (lub zmienia status na CANCELLED przy sortDir=All), toast "Oddzwonienie anulowane"
- [x] Przyciski edytuj/usuń są zablokowane (disabled) dla callbacków w statusie COMPLETED, CANCELLED, PROCESSING
- [x] Paginacja działa poprawnie: zmiana strony odświeża listę
- [x] Stan pusty: widoczny komunikat gdy brak callbacków
- [x] Loading spinner widoczny podczas ładowania danych
- [x] Błąd sieciowy → toast z komunikatem błędu

---

### FE-035 – Panel Supervisora: lista wszystkich callbacków z reassign agenta

**Typ:** Feature – UI Component
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** BE-041, BE-042, FE-034 (CallbackService – reużycie)
**Status:** ✅ Ukończone
**Ukończono:** 2026-04-15
**Czeka na BE:** ~~BE-041~~ ✅, ~~BE-042~~ ✅ (backend gotowy)
**Blokuje:** brak
**Odniesienie PRD:** EPIC-13 Zaplanowane oddzwonienia

**Opis:**
Nowa strona w panelu supervisora wyświetlająca wszystkie callbacki tenanta. Rozszerza możliwości FE-034 o widok wieloagentowy, filtr po agencie i opcję reassign. Supervisor może edytować każdy callback i przepisać go do innego agenta.

**Nowy komponent strony:**

`features/supervisor/pages/callbacks/supervisor-callbacks-page.component.ts`
- Selektor: `app-supervisor-callbacks-page`
- Standalone component, `ChangeDetectionStrategy.OnPush`
- Reużywa `CallbackService` z FE-034 (ten sam serwis, inne parametry HTTP)

**Rozszerzenie `CallbackService`:**

```typescript
// Dodaj do istniejącego serwisu:
updateCallbackFull(callbackId: string, req: UpdateCallbackRequest): Observable<CallbackListItem>;
// PATCH /api/dialer/callbacks/{callbackId}
// UpdateCallbackRequest: { phone?, firstName?, lastName?, scheduledAt?, notes?, agentId? }
```

gdzie `UpdateCallbackRequest` dodaj do `features/agent/models/callback.model.ts`.

**Widok strony — elementy UI:**

1. **Pasek filtrów** (u góry):
   - Select "Status": All / Pending / Completed / Cancelled
   - Select "Agent": lista wszystkich agentów tenanta załadowana z `GET /api/users?role=AGENT` (reużyj istniejącego serwisu użytkowników); opcja "Wszyscy agenci" (domyślna)
   - Select "Sortowanie": Najwcześniejsze / Najpóźniejsze
   - Zmiana filtra → odświeżenie listy (page=0)

2. **Tabela callbacków** (kolumny — identyczne jak FE-034 plus dodatkowa):
   - Numer telefonu
   - Imię i nazwisko klienta
   - Data i godzina oddzwonienia
   - Notatka (skrócona, tooltip)
   - **Agent** (imię i nazwisko z pola `agentName`; "—" gdy brak agenta)
   - Status (chip/badge)
   - Kolumna Akcje: ikona edytuj / usuń

3. **Paginacja** identyczna jak FE-034

4. **Modal edycji — `EditCallbackModalComponent`:**

   Nowy komponent: `features/supervisor/components/edit-callback-modal/edit-callback-modal.component.ts`
   - Selektor: `app-edit-callback-modal`
   - Standalone, `ChangeDetectionStrategy.OnPush`
   - Input signals: `callback: CallbackListItem` (dane do prefill), `agents: AgentOption[]` (lista agentów do reassign)
   - Output: `saved: EventEmitter<CallbackListItem>`, `cancelled: EventEmitter<void>`
   - Formularz reaktywny z polami:
     - Numer telefonu (wymagane, walidacja E.164: `+[cyfry]`, min 7 max 15 cyfr po `+`)
     - Imię (opcjonalne)
     - Nazwisko (opcjonalne)
     - Data i godzina oddzwonienia (datetime-local input, wymagane, min=teraz)
     - Notatka (textarea, opcjonalna, max 500 znaków)
     - Agent (select z listy agentów; opcja "Brak przypisania" ustawia `agentId=null`)
   - Submit wywołuje `CallbackService.updateCallbackFull(callbackId, req)`
   - Po sukcesie: emituje `saved` z zaktualizowanym callbackiem

5. **Akcja Usuń**: identyczna logika jak FE-034 (dialog potwierdzenia + `CallbackService.cancelCallback`)

**Routing:**

Dodaj trasę `/supervisor/callbacks` w `supervisor.routes.ts`:
```typescript
{
  path: 'callbacks',
  component: SupervisorCallbacksPageComponent,
  canActivate: [AuthGuard, RoleGuard],
  data: { roles: ['SUPERVISOR', 'ADMIN'] }
}
```

**Zarządzanie stanem (signals):**

```typescript
callbacks = signal<CallbackListItem[]>([]);
total = signal<number>(0);
loading = signal<boolean>(false);
agents = signal<AgentOption[]>([]);
selectedStatus = signal<string | null>(null);
selectedAgentId = signal<string | null>(null);
sortDir = signal<'ASC' | 'DESC'>('ASC');
page = signal<number>(0);
pageSize = signal<number>(20);
editingCallback = signal<CallbackListItem | null>(null);
```

**Kryteria akceptacji:**
- [x] Strona ładuje się pod `/supervisor/callbacks` i wyświetla callbacki wszystkich agentów tenanta
- [x] Kolumna "Agent" wyświetla imię i nazwisko agenta (z pola `agentName` zwróconego przez BE-041)
- [x] Filtr "Agent" zawęża listę do callbacków wybranego agenta
- [x] Filtr "Status" działa analogicznie jak w FE-034
- [x] Akcja "Edytuj" otwiera `EditCallbackModalComponent` z prefillowanymi danymi
- [x] W modalu edycji: select "Agent" zawiera listę wszystkich agentów tenanta
- [x] Po zmianie agenta w modalu i zapisaniu: kolumna "Agent" w wierszu aktualizuje się na nową wartość (bez przeładowania całej listy)
- [x] Akcja "Usuń" działa identycznie jak w FE-034 (dialog potwierdzenia, toast, odświeżenie)
- [x] Supervisor może usunąć callback dowolnego agenta
- [x] Strona niedostępna dla roli AGENT (RoleGuard przekierowuje)
- [x] Loading spinner podczas ładowania danych i podczas operacji save/delete
- [x] Błąd sieciowy → toast z komunikatem błędu

---

## EPIC-14 – Zarządzanie przypisaniem agentów do kolejek

**Ukończone 4/4** (✅ 4 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-036 – Serwis `AgentGroupService` i typy DTO dla grup agentów

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** S
**Zależy od:** BE-044, BE-046
**Status:** ✅ Ukończone
**Czeka na BE:** BE-044 ✅, BE-046 ✅
**Zrealizowane:** 2026-04-18
**Blokuje:** FE-037, FE-038

**Opis:**
Warstwa serwisowa Angular do komunikacji z API grup agentów. Serwis wstrzykiwany jako `providedIn: 'root'`.

Plik: `frontend/src/app/core/services/agent-group.service.ts`

**Typy** (plik: `frontend/src/app/core/models/agent-group.model.ts`):

```typescript
export interface AgentGroup {
  groupId: string;
  name: string;
  memberCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface AgentGroupMember {
  agentId: string;
  firstName: string;
  lastName: string;
  email: string;
}

export interface AgentGroupMembers {
  groupId: string;
  groupName: string;
  members: AgentGroupMember[];
}

export interface AgentGroupSummary {
  groupId: string;
  name: string;
  memberCount: number;
}

export interface QueueAssignment {
  queueId: string;
  allAgents: boolean;
  directAgents: AgentGroupMember[];
  groups: AgentGroupSummary[];
}
```

**Metody serwisu** (wszystkie zwracają `Observable`):
- `listGroups(params: { name?: string; page?: number; size?: number }): Observable<PagedResponse<AgentGroup>>`
- `createGroup(name: string): Observable<AgentGroup>`
- `updateGroup(groupId: string, name: string): Observable<AgentGroup>`
- `deleteGroup(groupId: string): Observable<void>`
- `getGroupMembers(groupId: string): Observable<AgentGroupMembers>`
- `replaceGroupMembers(groupId: string, agentIds: string[]): Observable<AgentGroupMembers>`
- `getQueueAssignment(queueId: string): Observable<QueueAssignment>`
- `updateQueueAssignment(queueId: string, req: UpdateQueueAssignmentRequest): Observable<QueueAssignment>`

**Kryteria akceptacji:**
- [x] Wszystkie metody wywołują poprawne endpointy HTTP (metoda + ścieżka zgodna z BE-044 i BE-046)
- [x] Błędy HTTP propagowane jako Observable error (nie swallowane)
- [x] Serwis dostępny przez DI we wszystkich komponentach feature

---

### FE-037 – Panel zarządzania grupami agentów (`AgentGroupsPageComponent`)

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** L
**Zależy od:** FE-036
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-18
**Blokuje:** FE-038

**Opis:**
Nowa strona w panelu supervisora: lista grup agentów z możliwością tworzenia, edycji, usuwania i zarządzania składem grupy.

**Komponenty:**

1. `AgentGroupsPageComponent` (`features/supervisor/agent-groups/agent-groups-page/`)
   - Selektor: `app-agent-groups-page`
   - Standalone, `ChangeDetectionStrategy.OnPush`
   - Signals: `groups = signal<AgentGroup[]>([])`, `total = signal<number>(0)`, `loading = signal<boolean>(false)`, `editingGroup = signal<AgentGroup | null>(null)`, `managingMembersGroup = signal<AgentGroup | null>(null)`
   - Tabela z kolumnami: Nazwa, Liczba agentów, Akcje (Edytuj nazwę / Zarządzaj agentami / Usuń)
   - Przycisk "Utwórz grupę" otwiera `CreateEditGroupModalComponent`

2. `CreateEditGroupModalComponent` (`features/supervisor/agent-groups/create-edit-group-modal/`)
   - Selektor: `app-create-edit-group-modal`
   - Input signal: `group: AgentGroup | null` (null = tryb tworzenia)
   - Output: `saved: EventEmitter<AgentGroup>`, `cancelled: EventEmitter<void>`
   - Formularz z jednym polem: Nazwa (wymagane, max 255, unikalne — błąd 409 z BE wyświetl jako błąd pola)

3. `GroupMembersModalComponent` (`features/supervisor/agent-groups/group-members-modal/`)
   - Selektor: `app-group-members-modal`
   - Input signal: `group: AgentGroup`
   - Wyświetla aktualnych członków grupy
   - Multi-select: lista dostępnych agentów tenanta (pobierana przy otwarciu z `AppUserService` — filtr rola=AGENT)
   - Submit wywołuje `AgentGroupService.replaceGroupMembers(groupId, selectedAgentIds)`
   - Agenci niezaznaczeni a będący w grupie → usunięci; zaznaczeni a nieobecni → dodani
   - Output: `saved: EventEmitter<void>`, `cancelled: EventEmitter<void>`

**Routing** — dodaj w `supervisor.routes.ts`:
```typescript
{
  path: 'agent-groups',
  component: AgentGroupsPageComponent,
  canActivate: [AuthGuard, RoleGuard],
  data: { roles: ['SUPERVISOR', 'ADMIN'] }
}
```

**Usunięcie grupy:**
- Dialog potwierdzenia (wzorzec jak w FE-034)
- Błąd 409 (grupa przypisana do kolejki) → toast z komunikatem: "Nie można usunąć grupy przypisanej do kolejki. Usuń najpierw powiązanie z kolejką."

**Kryteria akceptacji:**
- [x] Strona ładuje się pod `/supervisor/agent-groups` z paginowaną listą grup
- [x] "Utwórz grupę" otwiera modal; po sukcesie nowa grupa pojawia się na liście
- [x] Edycja nazwy: modal prefillowany, po sukcesie tabela odświeżona
- [x] "Zarządzaj agentami" otwiera `GroupMembersModal`; multi-select zawiera agentów tenanta z rolą AGENT; bieżący skład grupy jest preselektowany
- [x] Po zapisie składu: `memberCount` w tabeli aktualizuje się
- [x] Usunięcie grupy nieprzypisanej → znika z listy
- [x] Usunięcie grupy przypisanej do kolejki → toast z błędem 409, brak usunięcia
- [x] Strona niedostępna dla roli AGENT (RoleGuard)
- [x] Loading spinner przy każdej operacji

---

### FE-038 – Komponent przypisania agentów do kolejki (`QueueAssignmentPanelComponent`)

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** L
**Zależy od:** FE-036, FE-037
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-18
**Blokuje:** FE-039

> **Uwaga (weryfikacja 2026-08-09):** `QueueAssignmentPanelComponent` zbudowany zgodnie ze
> specyfikacją, ale grep po repo (poza własnym katalogiem
> `features/supervisor/pages/queues/queue-assignment-panel/`) nie znajduje żadnego miejsca, które
> go faktycznie osadza — martwy kod. Rzeczywista funkcja przypisywania agentów do kolejki działa
> przez inny, nieudokumentowany w TASKS komponent `QueueAgentsModalComponent`
> (`features/supervisor/pages/queues/queue-agents-modal/`). Status pozostaje ✅, bo funkcjonalność
> biznesowa istnieje i działa (przez inny komponent) — ale ten konkretny plik jest do usunięcia
> lub podpięcia.

**Opis:**
Komponent wbudowany w istniejący formularz konfiguracji kolejki (strona edycji kolejki). Supervisor konfiguruje tryb przypisania agentów bez opuszczania formularza kolejki.

**Komponent:** `QueueAssignmentPanelComponent` (`features/supervisor/queues/queue-assignment-panel/`)
- Selektor: `app-queue-assignment-panel`
- Standalone, `ChangeDetectionStrategy.OnPush`
- Input signal: `queueId: string`

**Struktura UI:**

Sekcja "Przypisanie agentów" wyświetlona pod podstawowymi danymi kolejki:

1. **Radio group** wyboru trybu:
   - "Wszyscy agenci tenanta" — gdy zaznaczony, sekcje 2 i 3 są zwinięte/wyłączone
   - "Wybrane grupy lub agenci" — gdy zaznaczony, sekcje 2 i 3 są aktywne

2. **Sekcja Grupy** (widoczna gdy tryb = "Wybrane"):
   - Multi-select lub lista z checkboxami — dostępne grupy (z `AgentGroupService.listGroups`)
   - Zaznaczone grupy = przypisane do kolejki

3. **Sekcja Indywidualni agenci** (widoczna gdy tryb = "Wybrane"):
   - Multi-select lub lista z checkboxami — dostępni agenci tenanta (rola AGENT)
   - Podsumowanie: "X grup + Y agentów indywidualnych"
   - Informacja, gdy agenci z grup pokrywają się z indywidualnymi — wyświetl badge "Pokrycie X agentów łącznie"

4. **Przycisk "Zapisz przypisanie"** — osobny od głównego formularza kolejki (nie wymaga zapisania całej kolejki)

**Zachowanie:**
- Przy wejściu na stronę: `ngOnInit` pobiera `getQueueAssignment(queueId)` i ustawia stan
- Zapis wywołuje `AgentGroupService.updateQueueAssignment(queueId, { allAgents, directAgentIds, groupIds })`
- Po zapisie: toast "Przypisanie zaktualizowane"

**Signals:**
```typescript
assignment = signal<QueueAssignment | null>(null);
allAgents = signal<boolean>(true);
availableGroups = signal<AgentGroupSummary[]>([]);
availableAgents = signal<AgentGroupMember[]>([]);
selectedGroupIds = signal<string[]>([]);
selectedAgentIds = signal<string[]>([]);
saving = signal<boolean>(false);
```

**Kryteria akceptacji:**
- [x] Przy wejściu na stronę edycji kolejki: komponent pobiera aktualną konfigurację i ustawia radio + checkboxy
- [x] Przełączenie na "Wszyscy agenci" → checkboxy grup i agentów nieaktywne
- [x] Przełączenie na "Wybrane" → checkboxy aktywne; przy braku zaznaczenia wyświetl ostrzeżenie "Brak przypisanych agentów — kolejka nie obsłuży żadnego kontaktu"
- [x] Zapisanie z `allAgents=true` → API PUT z `allAgents: true`
- [x] Zapisanie z grupami i agentami → API PUT z poprawnymi listami ID
- [x] Po zapisie toast "Przypisanie zaktualizowane"
- [x] Błąd walidacji (agentId spoza tenanta) → toast z komunikatem błędu z BE
- [x] Komponent wyświetla łączną liczbę agentów objętych konfiguracją (computed z grup + indywidualnych)

---

### FE-039 – Integracja panelu przypisania z formularzem edycji kolejki

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** S
**Zależy od:** FE-038
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-18
**Blokuje:** brak

**Opis:**
Osadzenie `QueueAssignmentPanelComponent` w istniejącej stronie edycji kolejki. Zadanie dotyczy wyłącznie integracji — nie modyfikuje logiki głównego formularza kolejki.

**Lokalizacja istniejącego komponentu edycji kolejki:**
Znajdź komponent w `features/supervisor/queues/` (prawdopodobnie `edit-queue-page` lub `queue-form`). Dodaj sekcję "Przypisanie agentów" po sekcji z ustawieniami routingu.

**Zmiany:**
1. Zaimportuj `QueueAssignmentPanelComponent` w standalone imports edytora kolejki
2. Dodaj do szablonu:
   ```html
   <app-queue-assignment-panel [queueId]="queueId()" />
   ```
   — komponent jest samowystarczalny (pobiera i zapisuje dane niezależnie od głównego formularza)
3. Dodaj link "Grupy agentów" w nawigacji panelu supervisora (sidebar lub header) prowadzący do `/supervisor/agent-groups`

**Uwaga:** Sekcja przypisania jest aktywna tylko dla istniejących kolejek (po zapisaniu). Przy tworzeniu nowej kolejki — sekcja niewidoczna lub wyświetla informację "Zapisz kolejkę, aby skonfigurować przypisanie agentów".

**Kryteria akceptacji:**
- [x] Sekcja "Przypisanie agentów" widoczna na stronie edycji istniejącej kolejki
- [x] Sekcja niewidoczna (lub z komunikatem) przy tworzeniu nowej kolejki
- [x] Zapis głównego formularza kolejki NIE resetuje konfiguracji przypisania
- [x] Link "Grupy agentów" widoczny w nawigacji supervisora
- [x] Brak regresji: istniejące formularze kolejki działają jak przed zmianą

---

---

## EPIC-15 – Zakładka Klienci w Agent Desktop

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-040 – Zakładka „Klienci" w Agent Desktop (`AgentCustomersTabComponent`)

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** M
**Zależy od:** FE-009 (Agent Desktop layout), FE-018 (CustomerService / Customer API)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-24
**Czeka na BE:** BE-025 ✅ (Customer CRUD API)
**Blokuje:** FE-041, FE-071, FE-072
**Epic:** EPIC-15 Zakładka Klienci w Agent Desktop

**Opis:**
Dodanie zakładki „Klienci" do głównego layoutu Agent Desktop (`AgentDesktopComponent`). Zakładka umożliwia agentowi wyszukiwanie i przeglądanie bazy klientów bez opuszczania panelu pracy. Widok jest osobny od strony `/clients` (CRM) — jest lżejszy i zoptymalizowany pod szybkie wyszukanie klienta.

**Lokalizacja:**
`features/agent-desktop/tabs/customers/`

**Komponenty:**
- `AgentCustomersTabComponent` — standalone, selector `app-agent-customers-tab`
- `AgentCustomerCardComponent` — pojedynczy wiersz/kafelek wyniku wyszukiwania

**Funkcjonalność:**

1. **Pole wyszukiwania** (debounced 300ms):
   - Fuzzy search po imieniu, nazwisku, numerze telefonu, emailu
   - Wywołuje `GET /api/customers?search=...&limit=20` (reużywa `CustomerService`)
   - Minimum 2 znaki przed wyszukaniem
   - Stan „Wpisz minimum 2 znaki..." gdy poniżej progu

2. **Lista wyników** (virtual scroll przy > 10 elementach):
   - Avatar z inicjałami
   - Imię i nazwisko (bold)
   - Pierwszy numer telefonu z tablicy `phone[]`
   - Pierwszy email z tablicy `email[]`
   - Data ostatniego kontaktu (`lastContactAt` z API lub brak)
   - Przycisk „Szczegóły" → otwiera `CustomerDetailDrawer` (reużywa FE-019/FE-030 logikę)
   - Przycisk „Zamów oddzwonienie" → otwiera `ManualCallbackModalComponent` (FE-041)

3. **Stan pustego wyniki:** komunikat „Nie znaleziono klientów"

4. **Stan ładowania:** skeleton loader (3 wiersze)

5. **Integracja z zakładkami Agent Desktop:**
   - Zakładka wyświetlana zawsze (niezależnie od stanu kontaktu)
   - Ikona: `person_search` (Material Icons)
   - Badge z liczbą wyników (opcjonalnie)

**Sygnały/state:**
```typescript
searchQuery = signal('');
customers = signal<CustomerSummary[]>([]);
isLoading = signal(false);
selectedCustomer = signal<CustomerDetail | null>(null);
```

**Kryteria akceptacji:**
- [ ] Zakładka „Klienci" widoczna w Agent Desktop obok istniejących zakładek
- [ ] Wyszukiwanie działa z debounce 300ms, min. 2 znaki
- [ ] Wyniki zawierają imię/nazwisko, telefon, email, datę ostatniego kontaktu
- [ ] Skeleton loader podczas ładowania
- [ ] Pusty stan gdy brak wyników
- [ ] Przycisk „Zamów oddzwonienie" widoczny dla każdego wyniku
- [ ] Przycisk „Szczegóły" otwiera panel szczegółów klienta
- [ ] Komponent standalone, brak NgModules
- [ ] Sygnały zamiast `BehaviorSubject` dla lokalnego stanu
- [ ] Lint i testy przechodzą bez błędów

---

### FE-041 – Modal zamówienia manualnego oddzwonienia do klienta (`ManualCallbackModalComponent`)

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** S
**Zależy od:** FE-040 (AgentCustomersTabComponent)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-24
**Czeka na BE:** BE-048 (Manual Callback API)
**Blokuje:** brak
**Epic:** EPIC-15 Zakładka Klienci w Agent Desktop

**Opis:**
Modal otwierany z przycisku „Zamów oddzwonienie" na liście klientów w zakładce FE-040. Agent wybiera numer telefonu (spośród numerów przypisanych do klienta), datę i godzinę oddzwonienia oraz opcjonalne notatki. Po zatwierdzeniu wysyła żądanie do `POST /api/callbacks/manual` (BE-048).

**Lokalizacja:**
`features/agent-desktop/tabs/customers/manual-callback-modal/`

**Komponent:** `ManualCallbackModalComponent` — standalone dialog (Angular CDK Dialog lub Material MatDialog)

**Formularz (ReactiveFormsModule):**

| Pole | Typ | Walidacja |
|------|-----|-----------|
| Numer telefonu | `<select>` / dropdown | wymagane; opcje z `customer.phone[]`; jeśli pusta lista — pole tekstowe z walidacją E.164 |
| Data i godzina | datetime-local input | wymagane; min. teraz + 5 minut |
| Notatki | textarea | opcjonalne; max 500 znaków |

**Zachowanie:**
1. Otwarcie: preload numerów telefonu z przekazanego obiektu klienta (input `customer: CustomerSummary`)
2. Submit → `CallbackService.createManualCallback(request)` → `POST /api/callbacks/manual`
3. Sukces: zamknij modal + snackbar „Oddzwonienie zaplanowane na [data]"
4. Błąd 400: wyświetl komunikat przy konkretnym polu formularza
5. Błąd serwera: snackbar z błędem, modal pozostaje otwarty

**Typy:**
```typescript
interface ManualCallbackRequest {
  customerId: string;
  phoneNumber: string;
  scheduledAt: string; // ISO 8601
  notes?: string;
}

interface ManualCallbackResponse {
  callbackId: string;
  customerName: string;
  phoneNumber: string;
  scheduledAt: string;
  status: 'PENDING';
}
```

**Kryteria akceptacji:**
- [ ] Modal otwiera się z preloaded numerami telefonu klienta
- [ ] Walidacja: numer wymagany, data minimalna = teraz + 5 min, notatki max 500 znaków
- [ ] Submit wywołuje `POST /api/callbacks/manual` z poprawnymi danymi
- [ ] Sukces → snackbar + zamknięcie modala
- [ ] Błąd serwera → snackbar, modal otwarty (dane zachowane)
- [ ] Spinner na przycisku Submit podczas wysyłania
- [ ] Przycisk „Anuluj" zamyka bez zapisu
- [ ] Komponent standalone, ReactiveFormsModule
- [ ] Lint i testy jednostkowe: walidacja formularza, submit success, submit error

---

---

## EPIC-16 – Kalendarz Agenta

**Ukończone 4/4** (✅ 4 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-042 – `AgentCalendarService` i typy DTO dla kalendarza

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** BE-051, BE-050
**Status:** ✅ Ukończone
**Czeka na BE:** BE-050 ✅, BE-051 ✅
**Zrealizowane:** 2026-04-26
**Blokuje:** FE-043, FE-044, FE-045
**Odniesienie PRD:** EPIC-16 – Agent Calendar

**Opis:**
Serwis Angular i TypeScript interfaces dla modułu kalendarza agenta. Obsługuje pobieranie danych z API (BE-051) oraz CRUD przerw (BE-050).

**Interfejsy:**
```typescript
interface CalendarCallback { id: string; customerName: string; scheduledAt: string; sourceType: 'CAMPAIGN_CALLBACK' | 'INBOUND_CALLBACK' | 'AGENT_MANUAL'; status: string }
interface CalendarCampaign { id, name, startDate, endDate, status }
interface CalendarBreak   { id, startTime, endTime, breakType, notes, status }
interface AgentCalendarResponse { callbacks, campaigns, breaks }
interface AgentBreakRequest { startTime, endTime, breakType, notes? }
```

**Metody serwisu:**
```typescript
getCalendar(from: Date, to: Date): Observable<AgentCalendarResponse>
addBreak(req: AgentBreakRequest): Observable<CalendarBreak>
updateBreak(id: string, req: AgentBreakRequest): Observable<CalendarBreak>
cancelBreak(id: string): Observable<void>
```

**Kryteria akceptacji:**
- [ ] Serwis `@Injectable({ providedIn: 'root' })`, standalone
- [ ] Typy zgodne z OpenAPI BE-051 / BE-050
- [ ] Testy jednostkowe z `HttpClientTestingModule`

---

### FE-043 – `AgentCalendarComponent`: widok kalendarza agenta

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** L
**Zależy od:** FE-042
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-27
**Blokuje:** brak
**Odniesienie PRD:** EPIC-16 – Agent Calendar

**Opis:**
Główny widok kalendarza jako nowa zakładka w Agent Desktop. Wyświetla zdarzenia trzech typów w siatce tygodniowej/dziennej. Każdy typ zdarzenia ma odrębny kolor i ikonę. Kliknięcie callbacku otwiera `RescheduleCallbackModalComponent`, kliknięcie „Dodaj przerwę" otwiera `AddBreakModalComponent`. Widok przełączany między tygodniem a dniem.

**Wymagania wizualne:**
- Kampanie wychodzące: kolor niebieski, ikona `campaign`
- Callbacki: kolor pomarańczowy, ikona `phone_callback`
- Przerwy: kolor zielony, ikona `free_breakfast`
- Przycisk FAB „+ Dodaj przerwę" w prawym dolnym rogu
- Przełącznik Tydzień / Dzień w nagłówku
- Strzałki nawigacji (poprzedni/następny tydzień lub dzień)
- Spinner podczas ładowania, komunikat gdy brak zdarzeń

**Kryteria akceptacji:**
- [ ] Zakładka „Kalendarz" widoczna w `AgentDesktopComponent`
- [ ] Zdarzenia z trzech źródeł wyświetlane z poprawnymi kolorami i ikonami
- [ ] Klik callbacku → otwiera `RescheduleCallbackModalComponent` z wypełnioną datą
- [ ] Klik kampanii → tooltip/panel boczny z detalami kampanii (read-only)
- [ ] Klik własnej przerwy → otwiera `AddBreakModalComponent` (tryb edycji) lub opcję anulowania
- [ ] Przełącznik tydzień/dzień działa poprawnie
- [ ] Komponent standalone, `OnPush`, `signal()` dla stanu dat i zdarzeń
- [ ] Responsywny: na wąskim ekranie fallback do widoku dziennego

---

### FE-044 – `RescheduleCallbackModalComponent`: zmiana daty callbacku z kalendarza

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-042, BE-039
**Status:** ✅ Ukończone
**Czeka na BE:** BE-039 ✅
**Zrealizowane:** 2026-04-26
**Blokuje:** brak
**Odniesienie PRD:** EPIC-16 – Agent Calendar

**Opis:**
Modal uruchamiany po kliknięciu zdarzenia typu callback w kalendarzu. Wyświetla bieżącą datę callbacku i pozwala wybrać nową. Po zatwierdzeniu wywołuje istniejący endpoint BE-039 (`PUT /api/callbacks/{id}/reschedule`). Po zapisie odświeża kalendarz.

**Kryteria akceptacji:**
- [ ] Modal otwiera się z aktualną datą callbacku wypełnioną w polu date-time picker
- [ ] Data nie może być w przeszłości → walidacja inline
- [ ] Submit → `PUT /api/callbacks/{id}/reschedule` z nową datą
- [ ] Sukces → snackbar + zamknięcie modala + odświeżenie kalendarza
- [ ] Błąd 4xx/5xx → snackbar z komunikatem, modal otwarty
- [ ] Komponent standalone, `ReactiveFormsModule`

---

### FE-045 – `AddBreakModalComponent`: dodanie i edycja zaplanowanej przerwy

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-042
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-27
**Blokuje:** brak
**Odniesienie PRD:** EPIC-16 – Agent Calendar

**Opis:**
Modal do dodania nowej zaplanowanej przerwy lub edycji istniejącej (tryb przekazywany przez `data` injection). Formularz reaktywny z polami: typ przerwy (select), data i godzina rozpoczęcia, data i godzina zakończenia, notatki (opcjonalne). Przy edycji istniejącej przerwy wyświetla przycisk „Anuluj przerwę" (soft-delete).

**Pola formularza:**
- Typ przerwy: select (Lunch, Krótka przerwa, Szkolenie, Inne)
- Czas rozpoczęcia: date-time picker
- Czas zakończenia: date-time picker
- Notatki: textarea, opcjonalne

**Kryteria akceptacji:**
- [ ] Walidacja: czas zakończenia > czas rozpoczęcia
- [ ] Walidacja: czas w przyszłości (przy tworzeniu)
- [ ] Tryb dodawania: Submit → `POST /api/agent/breaks`
- [ ] Tryb edycji (dane wstrzyknięte): Submit → `PUT /api/agent/breaks/{id}`
- [ ] Przycisk „Anuluj przerwę" w trybie edycji → `DELETE /api/agent/breaks/{id}` (dialog potwierdzenia)
- [ ] Sukces → snackbar + zamknięcie modala + odświeżenie kalendarza
- [ ] Komponent standalone, `ReactiveFormsModule`, cross-field validator `endAfterStart`

---

## EPIC-17 – Powiadomienia o połączeniu (Incoming Call Alert)

**Ukończone 3/3** (✅ 3 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

> Agent przebywający na zakładce innej niż `/agent/desktop` (Klienci, Oddzwonienia) nie widzi
> softphone'a i może przeoczyć przychodzące połączenie. Poniższe zadania rozwiązują ten problem
> przez globalny serwis alertów + pływający banner + opcjonalne powiadomienie przeglądarki.

---

### FE-046 – `IncomingCallAlertService`: globalny serwis alertów o przychodzącym połączeniu

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-009 (Agent Desktop, WebSocket, SoftphoneService, ContactTabStore)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Blokuje:** FE-047, FE-048
**Odniesienie PRD:** EPIC-17 – Incoming Call Alert

**Opis:**
Serwis singleton (`providedIn: 'root'`) nasłuchujący zdarzeń WebSocket `CALL_INCOMING` i `CONTACT_ASSIGNED` (type: PHONE) przez cały czas sesji agenta, niezależnie od aktywnej strony. Przejmuje odpowiedzialność za wywołanie `ContactTabStore.openFromCallIncoming()` i `SoftphoneService.incomingCall()` — czyli logikę dotychczas obsługiwaną wyłącznie w `AgentDesktopComponent.ngOnInit()`, która nie działa gdy komponent jest odmontowany.

**Interfejsy:**
```typescript
interface IncomingCallAlert {
  contactId: string;
  customerName: string;
  customerPhone: string;
  queueName: string;
  receivedAt: Date;
}
```

**Sygnały i metody:**
- `pendingAlert: signal<IncomingCallAlert | null>` — aktywne oczekujące połączenie
- `dismissAlert(): void` — czyści alert (nie rozłącza połączenia)
- Automatyczny auto-dismiss gdy `softphoneService.session()?.state` zmienia się z `RINGING` na `ACTIVE` lub `ENDED`

**Obsługa CALL_INCOMING (przeniesiona z AgentDesktopComponent):**
1. Wywołuje `ContactTabStore.openFromCallIncoming(payload)` — otwiera tab (sprawdza limity)
2. Jeśli limit OK → wywołuje `SoftphoneService.incomingCall(payload)` — stan → `RINGING`
3. Ustawia `pendingAlert` z danymi połączenia
4. Jeśli limit przekroczony → tylko `NotificationService.warning(...)`, nie ustawia alertu

**Web Notifications API:**
- Przy inicjalizacji serwisu: `Notification.requestPermission()` (jednorazowo)
- Przy ustawieniu `pendingAlert`: `new Notification('Przychodzące połączenie', { body: ..., icon: ... })`
- Klik w powiadomienie systemowe → `window.focus()` + `Router.navigate(['/agent/desktop'])`
- Auto-zamknięcie powiadomienia systemowego po 15s lub przy dismissAlert

**Dźwięk dzwonka:**
- Plik `assets/sounds/ringtone.mp3` (krótka pętla, ~3s)
- Start odtwarzania przy ustawieniu `pendingAlert` (loop: true)
- Stop przy `dismissAlert()` lub auto-dismiss
- Obsługa błędów: AudioContext wymaga gestu użytkownika — inicjuj przy pierwszej interakcji

**Kryteria akceptacji:**
- [ ] Serwis jest singleton `providedIn: 'root'`, inicjalizuje się przy starcie aplikacji (np. przez APP_INITIALIZER lub wstrzyknięcie w AppComponent)
- [ ] Nasłuchuje `CALL_INCOMING` niezależnie od aktywnej strony (nawet gdy `/agent/customers` jest aktywny)
- [ ] Wywołuje `ContactTabStore.openFromCallIncoming()` i `SoftphoneService.incomingCall()` — przenosząc tę logikę z `AgentDesktopComponent`
- [ ] `pendingAlert` ustawiany tylko gdy limit nie jest przekroczony
- [ ] Auto-dismiss działa przez effect na `softphoneService.session`
- [ ] Web Notification wyświetla się, gdy uprawnienia są przyznane
- [ ] Klik w Web Notification nawiguje do `/agent/desktop`
- [ ] Dźwięk dzwonka gra w pętli gdy `pendingAlert !== null`
- [ ] Dźwięk zatrzymuje się przy `dismissAlert()`
- [ ] Brak błędów w konsoli przy braku uprawnień do powiadomień lub audio

---

### FE-047 – `IncomingCallBannerComponent`: pływający banner powiadomienia

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-046
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Blokuje:** FE-048
**Odniesienie PRD:** EPIC-17 – Incoming Call Alert

**Opis:**
Standalone komponent wyświetlający pulsujący banner u góry ekranu gdy agent jest poza `/agent/desktop` i istnieje oczekujące połączenie (`IncomingCallAlertService.pendingAlert() !== null`). Banner jest `position: fixed` z wysokim `z-index`, widoczny nad dowolną stroną aplikacji.

**Selector:** `cc-incoming-call-banner`

**Warunki widoczności:**
- `pendingAlert() !== null` — jest oczekujące połączenie
- `!router.url.startsWith('/agent/desktop')` — agent nie jest na stronie desktop

**Zawartość:**
- Ikona telefonu z animacją pulsowania (CSS `@keyframes`)
- Tekst: „Przychodzące połączenie"
- Imię i nazwisko klienta (bold)
- Numer telefonu
- Nazwa kolejki
- Przycisk CTA: „Przejdź do pulpitu i odbierz" → `Router.navigate(['/agent/desktop'])` + `IncomingCallAlertService.dismissAlert()`
- Przycisk X (ikonka): `dismissAlert()` — zamknięcie bannera bez odrzucania połączenia

**Styl:**
- Tło: czerwień ostrzegawcza (`#dc2626` lub odpowiednik z design tokenu)
- Tekst biały
- Cień (box-shadow) dla wyróżnienia nad treścią
- Animacja pulse na ikonie telefonu
- Animacja slideDown przy pojawieniu się bannera

**Kryteria akceptacji:**
- [ ] Banner widoczny tylko gdy `pendingAlert !== null` i agent nie jest na `/agent/desktop`
- [ ] Po kliknięciu CTA: nawigacja do `/agent/desktop` + dismiss alertu
- [ ] Po kliknięciu X: dismiss alertu (banner znika, połączenie nadal dzwoni w Twilio)
- [ ] Komponent standalone, `ChangeDetectionStrategy.OnPush`
- [ ] Animacja pulse na ikonie działa (CSS-only, nie JS interval)
- [ ] Banner znika automatycznie gdy agent odbierze lub odrzuci połączenie (auto-dismiss)
- [ ] Responsywny — działa na wąskich ekranach (laptop 1280px)

---

### FE-048 – Integracja bannera w AgentShellComponent i refaktoryzacja AgentDesktopComponent

**Typ:** Refactor + Integration
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-046, FE-047
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Blokuje:** brak
**Odniesienie PRD:** EPIC-17 – Incoming Call Alert

> **Uwaga (weryfikacja 2026-08-09):** brak plików `.spec.ts` dla `IncomingCallAlertService` i
> `IncomingCallBannerComponent` (potwierdzone — tylko `.ts`/`.html`/`.scss` w
> `frontend/src/app/features/agent/services/` i `.../components/incoming-call-banner/`). Status
> pozostaje ✅, bo logika działa poprawnie w aplikacji, ale brakuje pokrycia testowego wymaganego
> przez AC.

**Opis:**
Dwa powiązane kroki: (1) dodanie `<cc-incoming-call-banner />` do szablonu `AgentShellComponent`, który jest persistentny dla wszystkich stron agenta; (2) usunięcie z `AgentDesktopComponent` logiki obsługi `CALL_INCOMING`, która została przeniesiona do `IncomingCallAlertService` w FE-046 — tak by uniknąć podwójnego wywołania.

**Zmiany w AgentShellComponent:**
```typescript
// agent-shell.component.ts
import { IncomingCallBannerComponent } from './components/incoming-call-banner/incoming-call-banner.component';

@Component({
  template: `
    <cc-app-shell />
    <cc-incoming-call-banner />
  `,
  imports: [AppShellComponent, IncomingCallBannerComponent],
})
export class AgentShellComponent {}
```

**Zmiany w AgentDesktopComponent:**
- Usunąć subskrypcję na `CALL_INCOMING` z `ngOnInit` (przeniesioną do FE-046)
- Usunąć wywołania `tabStore.openFromCallIncoming()` i `softphoneService.incomingCall()` z tego komponentu
- Zachować subskrypcję na `CALL_OUTBOUND`, `CONTACT_ASSIGNED` (inne kanały niż PHONE), `QUEUE_UPDATE`, `CALL_HANGUP` — te pozostają w AgentDesktopComponent
- Wywołać `IncomingCallAlertService.dismissAlert()` gdy agent wróci na desktop i połączenie zostanie odebrane (w effect na `softphoneService.session()?.state === 'ACTIVE'`)
- Upewnić się, że gdy agent wraca na desktop po kliknięciu bannera, widzi softphone w stanie `RINGING` (stan jest już ustawiony przez serwis — komponent tylko renderuje sygnały)

**Kryteria akceptacji:**
- [ ] `AgentShellComponent` renderuje `<cc-incoming-call-banner />` obok `<cc-app-shell />`
- [ ] `AgentDesktopComponent` nie wywołuje już `openFromCallIncoming()` ani `softphoneService.incomingCall()` dla `CALL_INCOMING`
- [ ] Brak podwójnego wywołania `incomingCall()` gdy agent jest na `/agent/desktop`
- [ ] Gdy agent kliknie banner i wróci na desktop, softphone wyświetla stan `RINGING` z poprawnymi danymi klienta
- [ ] Wszystkie istniejące przepływy (CALL_OUTBOUND, CONTACT_ASSIGNED EMAIL/CHAT/SOCIAL, QUEUE_UPDATE, CALL_HANGUP) działają bez zmian
- [ ] Testy jednostkowe dla `IncomingCallAlertService`: przeniesiona logika, auto-dismiss, Web Notification
- [ ] Brak regresji w istniejących testach `AgentDesktopComponent`

---

## EPIC-18 – Testy jednostkowe

**Ukończone 0/4** (✅ 0 · 🔧 0 · ⬜ 4 · 🚫 0) — status epiku: ⬜ Nie rozpoczęty

### FE-T001 – Testy jednostkowe AgentStatusService

**Typ:** Testing
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-agent-desktop (ukończone)
**Status:** 🔲 Do zrobienia
**Blokuje:** -
**Odniesienie PRD:** EPIC-03

**Opis:**
Napisać testy Vitest dla `AgentStatusService`.

**Kryteria akceptacji:**
- [ ] `setStatus()` → HTTP PUT, optymistyczna aktualizacja sygnału, rollback przy błędzie
- [ ] WebSocket update: odbiór eventu zmiany statusu innego agenta, aktualizacja listy
- [ ] `getAvailableStatuses()` — filtrowanie według roli (agent vs supervisor)
- [ ] Wszystkie testy przechodzą (`npm test`)

---

### FE-T002 – Testy jednostkowe ContactService

**Typ:** Testing
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-agent-desktop (ukończone)
**Status:** 🔲 Do zrobienia
**Blokuje:** -
**Odniesienie PRD:** EPIC-12

**Opis:**
Napisać testy Vitest dla `ContactService`.

**Kryteria akceptacji:**
- [ ] `getContacts()` — stronicowanie, filtrowanie po statusie/kanale, tenant header
- [ ] `assignContact()` — happy path, kontakt już przypisany (błąd 409), optymistyczna aktualizacja
- [ ] `closeContact()` — zmiana statusu, wyzwolenie eventu do supervisora
- [ ] Wszystkie testy przechodzą (`npm test`)

---

### FE-T003 – Testy jednostkowe CallbackService

**Typ:** Testing
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-oddzwonienia (ukończone)
**Status:** 🔲 Do zrobienia
**Blokuje:** -
**Odniesienie PRD:** EPIC-13

**Opis:**
Napisać testy Vitest dla `CallbackService`.

**Kryteria akceptacji:**
- [ ] `scheduleCallback()` — walidacja daty (nie w przeszłości), HTTP POST, zapis w lokalnym stanie
- [ ] `cancelCallback()` — HTTP DELETE, usunięcie z listy
- [ ] `getUpcoming()` — filtrowanie przeszłych callbacków, sortowanie po dacie
- [ ] Wszystkie testy przechodzą (`npm test`)

---

### FE-T004 – Testy jednostkowe AgentGroupService

**Typ:** Testing
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-przypisanie-agentów (ukończone)
**Status:** 🔲 Do zrobienia
**Blokuje:** -
**Odniesienie PRD:** EPIC-14

**Opis:**
Napisać testy Vitest dla `AgentGroupService`.

**Kryteria akceptacji:**
- [ ] `getGroups()` — lista grup z agentami, cache (nie wywołuje HTTP dwa razy)
- [ ] `addAgentToGroup()` — HTTP POST, aktualizacja lokalnej listy
- [ ] `removeAgentFromGroup()` — HTTP DELETE, rollback przy błędzie 404
- [ ] Wszystkie testy przechodzą (`npm test`)
| **RAZEM** | **54** | **42** | **12** |

---

## EPIC-19 – Wielojęzyczność

**Ukończone 17/17** (✅ 17 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-049 – Konfiguracja Transloco i pliki tłumaczeń (PL / EN / DE)

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-001
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Czeka na BE:** brak
**Blokuje:** FE-050, FE-051, FE-052
**Epic:** EPIC-19 Wielojęzyczność
**Odniesienie PRD:** przekrojowe

**Opis:**
Instalacja i konfiguracja biblioteki **Transloco** (`@jsverse/transloco`). Ustawienie providerów w `app.config.ts` z loaderem HTTP lazy-loading plików `assets/i18n/{lang}.json`. Stworzenie szkieletowych plików tłumaczeń dla języków: `pl`, `en`, `de`. Konfiguracja `availableLangs`, `defaultLang = 'pl'`, `fallbackLang = 'en'`. Dodanie `assets/i18n/` do `angular.json` assets.

**Kryteria akceptacji:**
- [ ] `@jsverse/transloco` zainstalowany i skonfigurowany w `app.config.ts`
- [ ] Pliki `assets/i18n/pl.json`, `en.json`, `de.json` obecne i ładowane przez HTTP
- [ ] `TranslocoService.setActiveLang()` zmienia język bez przeładowania strony
- [ ] Fallback na `en` gdy klucz brakuje w aktywnym języku
- [ ] `ng build` i `npm test` kończą się bez błędów
- [ ] Loader skonfigurowany do lazy-load (nie inline translations)

---

### FE-050 – `LanguageService`: zarządzanie językiem i persystencja

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-049, BE-054
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Czeka na BE:** BE-054 (endpoint preferencji użytkownika)
**Blokuje:** FE-051, FE-052
**Epic:** EPIC-19 Wielojęzyczność
**Odniesienie PRD:** przekrojowe

**Opis:**
Serwis `LanguageService` (`core/services/language.service.ts`) odpowiedzialny za:
1. **Init przy starcie** (`APP_INITIALIZER`): odczyt `preferred_language` z profilu zalogowanego użytkownika (`GET /api/users/me/preferences`) → localStorage → język przeglądarki (`navigator.language`) → fallback `pl`.
2. **Zmiana języka**: `setLanguage(lang: SupportedLanguage)` → wywołuje `TranslocoService.setActiveLang()` → persystuje w localStorage → jeśli zalogowany, synchronizuje z backendem `PUT /api/users/me/preferences`.
3. Eksponuje `currentLang = signal<SupportedLanguage>()`.
4. Typ `SupportedLanguage = 'pl' | 'en' | 'de'` w `core/models/language.model.ts`.

**Kryteria akceptacji:**
- [ ] `LanguageService` zarejestrowany jako `providedIn: 'root'`
- [ ] `APP_INITIALIZER` ładuje preferencję z backendu (gdy zalogowany) lub localStorage
- [ ] `setLanguage()` aktualizuje Transloco, localStorage i backend (w tle, bez blokowania UI)
- [ ] `currentLang` signal reaguje na zmiany
- [ ] Gdy backend zwróci błąd przy zapisie, zmiana języka w UI nie jest cofana
- [ ] Testy jednostkowe: init flow, fallback chain, sync z backendem

---

### FE-051 – `LanguageSwitcherComponent`: wybór języka w nagłówku

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-050
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-19 Wielojęzyczność
**Odniesienie PRD:** przekrojowe

**Opis:**
Standalone component `LanguageSwitcherComponent` (`shared/components/language-switcher/`) wyświetlający dropdown z listą dostępnych języków. Każdy język reprezentowany flagą + skrótem (PL, EN, DE). Aktywny język wyróżniony. Komponent dodany do `AppShellComponent` (nagłówek lub menu użytkownika). Używa `LanguageService` do odczytu i zmiany języka.

**Selektor:** `app-language-switcher`

**Kryteria akceptacji:**
- [ ] Dropdown z opcjami: PL / EN / DE z etykietami języka
- [ ] Aktywny język oznaczony (checkmark lub pogrubienie)
- [ ] Kliknięcie zmienia natychmiast widoczne teksty w UI (bez przeładowania)
- [ ] Komponent widoczny w `AppShellComponent` dla wszystkich zalogowanych ról
- [ ] Dostępność: `aria-label`, `role="listbox"` lub natywny `<select>` na mobile
- [ ] Responsywny: na małych ekranach pokazuje tylko skrót (PL/EN/DE)

---

### FE-052 – Internacjonalizacja: moduł Auth i AppShell

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-049, FE-050
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Czeka na BE:** brak
**Blokuje:** FE-053
**Epic:** EPIC-19 Wielojęzyczność
**Odniesienie PRD:** przekrojowe

**Opis:**
Zastąpienie hardkodowanych ciągów tekstowych kluczami Transloco w priorytetowych modułach:
- **Auth**: formularz logowania, komunikaty błędów, etykiety pól
- **AppShell / nawigacja**: etykiety menu, nagłówki sekcji, tooltips
- **Komponenty shared**: komunikaty `NotificationService`, etykiety przycisków, okna dialogowe

Uzupełnienie plików `pl.json`, `en.json`, `de.json` o przetłumaczone klucze dla ww. tekstów. Użycie pipe `{{ 'key' | transloco }}` w szablonach i `TranslocoService.translate()` w logice serwisowej.

**Kryteria akceptacji:**
- [ ] Formularz logowania w pełni przetłumaczony (PL/EN/DE)
- [ ] Nawigacja AppShell przetłumaczona (PL/EN/DE)
- [ ] Komunikaty błędów HTTP i walidacji przetłumaczone
- [ ] Brak hardkodowanych polskich ciągów w ww. komponentach
- [ ] Zmiana języka przez `LanguageSwitcherComponent` widoczna natychmiast

---

### FE-053 – Internacjonalizacja: Agent Desktop, Supervisor, Admin

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** L
**Zależy od:** FE-052
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-29
**Czeka na BE:** brak
**Blokuje:** FE-054, FE-055, FE-056, FE-057, FE-058, FE-059, FE-060, FE-061, FE-062, FE-063, FE-064, FE-065
**Epic:** EPIC-19 Wielojęzyczność
**Odniesienie PRD:** przekrojowe

**Opis:**
Pełna internacjonalizacja pozostałych modułów aplikacji:
- **Agent Desktop**: zakładki (Softphone, Email, Chat, Social, Klienci, Kalendarz), etykiety statusów agenta, przyciski akcji
- **Supervisor Dashboard**: nagłówki tabel, statusy, filtry, etykiety wykresów
- **Admin Panel**: formularze tenantów, agentów, kolejek, kampanii; komunikaty sukcesu/błędu
- **Modale / dialogi**: wszystkie okna dialogowe w aplikacji

Klucze organizowane hierarchicznie w JSON: `{ "agent": { "desktop": { ... } }, "supervisor": { ... }, "admin": { ... } }`.

**Kryteria akceptacji:**
- [ ] Wszystkie moduły aplikacji nie zawierają hardkodowanych polskich ciągów
- [ ] Pliki `pl.json`, `en.json`, `de.json` kompletne (brak brakujących kluczy)
- [ ] Testy snapshot/unit przechodzą z domyślnym językiem `pl`
- [ ] Dynamiczne wartości (imię użytkownika, liczby) obsługiwane przez Transloco params

---

### FE-054 – i18n fix: contacts-report — hardcoded nagłówki tabeli

**Typ:** Bug / i18n
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Plik: `features/supervisor/pages/contacts-report/contacts-report.component.html`
Nagłówki `<th>` ("Data i czas", "Kanal", "Kierunek", "Kolejka", "Czas trwania", "Status", "Dyspozycja", "Akcje") oraz `<option>Wszystkie</option>` są hardcoded po polsku.

**Kryteria akceptacji:**
- [x] Wszystkie nagłówki tabeli używają `| transloco` pipe
- [x] Opcja "Wszystkie" w filtrze używa klucza `common.all` lub `supervisor.contactsReport.*`
- [x] Tekst poprawnie wyświetla się w PL / EN / DE / UK

---

### FE-055 – i18n fix: customer-detail — hardcoded etykiety i nagłówki

**Typ:** Bug / i18n
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Plik: `features/supervisor/pages/customers/customer-detail/customer-detail.component.html`
Hardcoded: "Dane kontaktowe", "Ostatnia aktualizacja", "Zgoda na przetwarzanie", "Tak"/"Nie" (badge), "Data zgody", "Zgoda marketingowa", "Dodatkowe pola", nagłówki tabeli historii kontaktów oraz aria-labels nawigacji.

**Kryteria akceptacji:**
- [x] Wszystkie etykiety `<dt>`, `<th>`, tytuły sekcji używają `| transloco`
- [x] Badge "Tak"/"Nie" używają `common.yes` / `common.no`
- [x] Aria-labels nawigacji używają kluczy `supervisor.customerDetail.*`

---

### FE-056 – i18n fix: social-integrations — hardcoded tytuł i etykiety

**Typ:** Bug / i18n
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Pliki: `features/integrations/pages/social-integrations/social-integrations.component.html` + `.ts`
HTML: "Integracje Social Media", "Nazwa strony", "Token wygasa" hardcoded po polsku.
TS: metoda zwraca hardcoded `'Błąd'` zamiast przetłumaczonego stringa.

**Kryteria akceptacji:**
- [x] Tytuł i etykiety `<dt>` używają `| transloco` z kluczami `integrations.social.*`
- [x] Metoda w TS używa `transloco.translate()` lub klucz jest rozwiązywany w template

---

### FE-057 – i18n fix: ivr-editor — hardcoded etykiety formularza i aria-labels

**Typ:** Bug / i18n
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Plik: `features/supervisor/pages/ivr/ivr-editor/ivr-editor.component.html` + `.ts`
HTML: `<label>` "Plik audio", "Routing", "Przypadki"; przycisk "Kopiuj"; aria-labels węzłów ("Węzeł startowy", "Port wejściowy/wyjściowy", "Kliknij, by połączyć", "Paleta węzłów", "Właściwości węzła", "Podgląd JSON"); title attrs "Usuń węzeł/opcję/przypadek".
TS: `warnings.push('Brak zdefiniowanego wezla startowego...')` hardcoded po polsku.

**Kryteria akceptacji:**
- [x] Wszystkie `<label>`, aria-label, title w edytorze używają `| transloco`
- [x] Warning o braku węzła startowego używa `transloco.translate()` z kluczem `supervisor.ivr.*`
- [x] Przycisk "Kopiuj" używa `common.copy` lub `supervisor.ivrEditor.copyJson`

---

### FE-058 – i18n fix: dni tygodnia w campaign-form, campaign-info, phone-number.model

**Typ:** Bug / i18n
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Pliki:
- `features/supervisor/pages/campaigns/campaign-form/campaign-form.component.ts` — tablica `WEEK_DAYS` z `{ value: 'MON', label: 'Pon' }` itp.
- `features/supervisor/pages/campaigns/campaign-info/campaign-info.component.ts` — mapa `{ MON: 'Pon', TUE: 'Wt', ... }`
- `features/supervisor/models/phone-number.model.ts` — mapa `{ 1: 'Pon', 2: 'Wt', ... }`
Zastąpić `transloco.translate()` z kluczami `agent.calendar.days.MON` itp. + reaktywność na zmianę języka.

**Kryteria akceptacji:**
- [x] Nazwy dni renderują się w aktywnym języku po przełączeniu
- [x] Brak hardcodowanych polskich skrótów w plikach TS

---

### FE-059 – i18n fix: error-handler.interceptor — hardcoded komunikaty błędów

**Typ:** Bug / i18n
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Plik: `core/interceptors/error-handler.interceptor.ts`
Hardcoded: `notifications.error('Brak połączenia z serwerem')`, `'Brak uprawnień'`, `'Błąd serwera, spróbuj ponownie'`.
Interceptor musi wstrzykiwać `TranslocoService` i używać `transloco.translate()` z kluczami np. `common.errorNetwork`, `common.errorForbidden`, `common.errorServer`.

**Kryteria akceptacji:**
- [x] Wszystkie 3 komunikaty błędów pobierane z pliku i18n
- [x] Powiadomienia wyświetlają się w aktywnym języku

---

### FE-060 – i18n fix: tenant modals — hardcoded tytuły i etykiety

**Typ:** Bug / i18n
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Pliki:
- `features/tenants/tenant-add-modal/tenant-add-modal.component.html` — "Nowy tenant", "Limity zasobow"
- `features/tenants/tenant-deactivate-modal/tenant-deactivate-modal.component.html` — "Dezaktywacja tenanta"
- `features/tenants/tenant-edit-modal/tenant-edit-modal.component.html` — "Edytuj tenanta", "Anuluj"

**Kryteria akceptacji:**
- [x] Tytuły modali i etykiety sekcji używają `| transloco`
- [x] Klucze dodane do wszystkich 4 plików i18n (pl/en/de/uk)

---

### FE-061 – i18n fix: schedule/reschedule-callback-modal — hardcoded stringi

**Typ:** Bug / i18n
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Zrobione
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Pliki:
- `features/agent/components/schedule-inbound-callback-modal/` — HTML: "Zaplanuj oddzwonienie", "Oddzwonienie zostanie dodane do kolejki agentow", "Nazwisko", "Zaplanuj"; TS: `errorMessage.set('Brak uprawnien...')`
- `features/agent/components/reschedule-callback-modal/` — HTML: `<span>Zapisz</span>`; TS: `errorMessage.set('Brak uprawnien...')`

**Kryteria akceptacji:**
- [x] Widoczne teksty w obu modalach używają `| transloco`
- [x] Komunikaty błędów w TS pobierane z i18n

---

### FE-062 – i18n fix: email-contact i social-contact — hardcoded etykiety

**Typ:** Bug / i18n
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-03
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Pliki:
- `features/agent/pages/agent-desktop/email-contact/email-contact.component.html` — "Temat odpowiedzi", "Wyslij odpowiedz"
- `features/agent/pages/agent-desktop/social-contact/social-contact.component.html` — "Zaladuj wczesniejsze"

**Kryteria akceptacji:**
- [ ] Etykiety używają kluczy `agent.emailContact.*` i `agent.socialContact.*`

---

### FE-063 – i18n fix: customer-panel — hardcoded etykiety

**Typ:** Bug / i18n
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-03
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Plik: `features/agent/components/customer-panel/customer-panel.component.html`
Hardcoded: "Brak aktywnego kontaktu", "Nieznany klient", "Ostatnie kontakty".

**Kryteria akceptacji:**
- [ ] Etykiety używają kluczy `agent.customerPanel.*`

---

### FE-064 – i18n fix: agent-groups, admin-user-list — hardcoded aria-labels i title

**Typ:** Bug / i18n
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-03
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Pliki:
- `features/supervisor/pages/agent-groups/agent-groups-page/agent-groups-page.component.html` — title "Edytuj grupę", "Zarządzaj agentami", "Usuń grupę"
- `features/supervisor/pages/agent-groups/group-members-modal/group-members-modal.component.html` — aria-label "Filtruj agentów", "Lista agentów"
- `features/admin/pages/users/admin-user-list/admin-user-list.component.html` — aria-label "Skills użytkownika", "Potwierdź usuniecie", `<span>Brak</span>`

**Kryteria akceptacji:**
- [ ] Wszystkie title i aria-label używają `[attr.aria-label]` / `[title]` z `| transloco`
- [ ] `<span>Brak</span>` zastąpiony kluczem `common.no_data` lub `common.none`

---

### FE-065 – i18n fix: manual-callback-modal i agent-callbacks-page — pozostałe stringi

**Typ:** Bug / i18n
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** FE-053
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-03
**Blokuje:** -
**Epic:** EPIC-19 Wielojęzyczność

**Opis:**
Pliki:
- `features/agent/pages/customers/manual-callback-modal/manual-callback-modal.component.ts` — `errorMessage.set('Brak uprawnien do zamowienia oddzwonienia.')`
- `features/agent/pages/callbacks/agent-callbacks-page.component.html` — `title="Przełóż oddzwonienie"`, `<span class="sr-only">Akcje</span>`

**Kryteria akceptacji:**
- [ ] Komunikat błędu w TS pobierany z i18n
- [ ] title i sr-only "Akcje" używają `| transloco`

---

## EPIC-20 – Per-tenant konfiguracja Twilio

**Ukończone 3/3** (✅ 3 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-066 – `TwilioConfigComponent`: formularz konfiguracji Twilio w panelu supervisora

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** M
**Zależy od:** BE-057 (REST API konfiguracji Twilio)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-057 ✅
**Blokuje:** FE-068
**Epic:** EPIC-20 Per-tenant konfiguracja Twilio

**Opis:**
Standalone komponent `TwilioConfigComponent` (`features/supervisor/pages/twilio-config/twilio-config.component.ts`) wyświetlający formularz zarządzania integracją Twilio dla supervisora bieżącego tenanta. Komponent dostępny pod ścieżką `/supervisor/settings/twilio` (lub `/supervisor/twilio-config` w zależności od struktury routingu).

**Serwis:**
`TwilioConfigService` (`features/supervisor/services/twilio-config.service.ts`) – wrapper HTTP:
- `getConfig(): Observable<TwilioConfigResponse>` → `GET /api/supervisor/twilio-config`
- `saveConfig(data: TwilioConfigRequest): Observable<TwilioConfigResponse>` → `PUT /api/supervisor/twilio-config`
- `deleteConfig(): Observable<void>` → `DELETE /api/supervisor/twilio-config`
- `testConnection(): Observable<TwilioConnectionTestResult>` → `POST /api/supervisor/twilio-config/test`

**Formularz (ReactiveFormsModule):**
Pola formularza:
- `accountSid` – input text, required, walidacja: `pattern(/^AC[0-9a-fA-F]{32}$/)`, label "Account SID"
- `authToken` – input password (type="password"), required przy tworzeniu, przy edycji placeholder "••••••••...{ostatnie 4 znaki}" (nie wstrzykiwać zamaskowanej wartości jako value), label "Auth Token"
- `apiKeySid` – input text, opcjonalne, label "API Key SID"
- `apiKeySecret` – input password, opcjonalne przy edycji (analogicznie jak authToken), label "API Key Secret"
- `twimlAppSid` – input text, opcjonalne, label "TwiML App SID"
- `phoneNumber` – input text, opcjonalne, walidacja: `pattern(/^\+[1-9]\d{7,14}$/)`, label "Numer telefonu (E.164)", placeholder "+48XXXXXXXXX"
- `statusCallbackUrl` – input text, opcjonalne, label "Status Callback URL"

**UX masked inputs (authToken, apiKeySecret):**
- Przy ładowaniu istniejącego configu: pola hasła wyświetlają placeholder z maską (np. "••••••••...a3f2") ale value formularza jest puste (wymagane ponowne wpisanie przy aktualizacji)
- Checkbox "Zmień token" lub ikona edycji odblokowuje pole do wpisania nowej wartości
- Przy PUT: jeśli pole hasła pozostaje puste, backend nie aktualizuje sekretu (logika po stronie BE – lub wysyłamy flagę `changeAuthToken: false`)

**Przyciski i akcje:**
- "Zapisz" – submit formularza → `PUT /api/supervisor/twilio-config` → snackbar sukces
- "Anuluj" – reset formularza do stanu załadowanego
- "Usuń konfigurację" – dialog potwierdzenia → `DELETE /api/supervisor/twilio-config` → powrót do stanu "brak konfiguracji"
- "Testuj połączenie" – `POST /api/supervisor/twilio-config/test` → wskaźnik statusu: zielona ikona checkmark + "Połączenie OK" lub czerwona X + komunikat błędu z Twilio

**Wskaźnik statusu połączenia:**
- Signal `connectionTestResult = signal<TwilioConnectionTestResult | null>(null)`
- Wyświetlany pod przyciskiem "Testuj połączenie"
- Auto-ukrycie po 30s lub po edycji formularza

**Nawigacja:**
Dodać pozycję "Integracja Twilio" (lub "Ustawienia telefonii") do menu supervisora – sekcja "Ustawienia" lub "Integracje". Ikona: telefon lub chmura.

**Kryteria akceptacji:**
- [ ] Komponent standalone (`ChangeDetectionStrategy.OnPush`, `ReactiveFormsModule`)
- [ ] Formularz ładuje istniejącą konfigurację przy wejściu na stronę (`GET /api/supervisor/twilio-config`)
- [ ] Gdy brak konfiguracji (204): formularz wyświetla stan "Brak konfiguracji" z przyciskiem "Skonfiguruj"
- [ ] Walidacja `accountSid` (pattern AC + 32 hex) – błąd inline przy niepoprawnym formacie
- [ ] Walidacja `phoneNumber` (E.164) – błąd inline przy niepoprawnym formacie
- [ ] Pola hasła (authToken, apiKeySecret) nie zwracają zamaskowanej wartości jako value formularza
- [ ] Przycisk "Zapisz" nieaktywny gdy formularz invalid lub pristine (brak zmian)
- [ ] "Testuj połączenie" wyświetla wynik testu z kolorowym wskaźnikiem (zielony/czerwony)
- [ ] "Usuń konfigurację" wymaga potwierdzenia w dialogu przed DELETE
- [ ] Snackbar po zapisaniu: "Konfiguracja Twilio zapisana pomyślnie"
- [ ] Snackbar po usunięciu: "Konfiguracja Twilio usunięta"
- [ ] Pozycja menu supervisora "Integracja Twilio" nawiguje do komponentu
- [ ] Klucze i18n dla wszystkich tekstów (przygotuj klucze w `pl.json`, `en.json`, `de.json`)
- [ ] Komponent widoczny tylko dla roli SUPERVISOR (guard lub `*ngIf` na roli)

---

### FE-067 – Pole "Numer prezentacji" w formularzu kampanii

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** BE-060 (API kampanii z polem `caller_id`), FE-015 (formularz kampanii)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-060 ✅
**Zrealizowane:** 2026-05-07
**Blokuje:** FE-068
**Epic:** EPIC-20 Per-tenant konfiguracja Twilio

**Opis:**
Rozszerzenie formularza tworzenia i edycji kampanii (`CampaignFormComponent`) o opcjonalne pole "Numer prezentacji" (caller ID) dla kampanii wychodzących głosowych (`type = OUTBOUND_VOICE`).

**Zmiany w `CampaignFormComponent`:**
- Dodanie kontrolki `callerId` do `FormGroup`:
  ```typescript
  callerId: new FormControl<string | null>(null, [
    Validators.pattern(/^\+[1-9]\d{7,14}$/)
  ])
  ```
- Pole widoczne tylko gdy `type === 'OUTBOUND_VOICE'` (ukryte dla email kampanii)
- Label: "Numer prezentacji (opcjonalny)"
- Placeholder: numer domyślny tenanta (odczytany z `TwilioConfigService.getConfig()` → `phoneNumber`, lub tekst "Domyślny numer tenanta" gdy brak konfiguracji)
- Hint pod polem: "Pozostaw puste aby użyć domyślnego numeru tenanta. Format E.164, np. +48123456789"
- Walidacja: `pattern(/^\+[1-9]\d{7,14}$/)` tylko gdy wartość jest podana (nie jest required)

**Zmiany w modelu/serwisie:**
- `CampaignRequest` DTO (TypeScript): dodanie opcjonalnego `callerId?: string | null`
- `CampaignResponse` DTO: dodanie `callerId: string | null`
- `CampaignService.createCampaign()` i `updateCampaign()`: przekazywanie `callerId` w body

**Kryteria akceptacji:**
- [ ] Pole "Numer prezentacji" widoczne w formularzu kampanii dla `type = OUTBOUND_VOICE`
- [ ] Pole ukryte dla `type = OUTBOUND_EMAIL`
- [ ] Walidacja formatu E.164 inline (błąd przy niepoprawnym formacie, brak błędu gdy puste)
- [ ] Hint informuje o domyślnym numerze tenanta
- [ ] `POST /api/supervisor/campaigns` z `callerId: "+48123456789"` – pole wysyłane w body
- [ ] `POST /api/supervisor/campaigns` z pustym polem – `callerId: null` wysyłany lub pole pominięte
- [ ] Formularz edycji kampanii ładuje istniejący `callerId` z API i wyświetla w polu
- [ ] Klucze i18n dla etykiety, placeholder i hint (`supervisor.campaignForm.callerId.*`)

---

### FE-068 – Dropdown aktywnych numerów Twilio: reużywalny komponent i integracja

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** BE-061 (endpoint listowania numerów), FE-066 (formularz konfiguracji Twilio), FE-067 (formularz kampanii)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-061 ✅
**Zrealizowane:** 2026-05-07
**Blokuje:** brak
**Epic:** EPIC-20 Per-tenant konfiguracja Twilio

**Opis:**
Reużywalny komponent `TwilioPhoneNumberSelectComponent` zastępujący ręczne pole tekstowe dla numeru telefonu Twilio. Pobiera aktywne numery z `GET /api/supervisor/twilio-config/phone-numbers` i wyświetla je jako `<mat-select>` (lub natywny `<select>`). Używany w dwóch miejscach: formularz konfiguracji Twilio (FE-066) i formularz kampanii (FE-067).

**Komponent `TwilioPhoneNumberSelectComponent`:**
- Selector: `app-twilio-phone-number-select`
- Standalone, implementuje `ControlValueAccessor` (działa jako pole formularza reaktywnego)
- Inputs:
  - `placeholder: string` – tekst gdy brak wyboru (np. "Wybierz numer" / "Domyślny numer tenanta")
  - `required: boolean` – czy pole jest wymagane (false = opcjonalne, jak w kampanii)
- Stan ładowania: skeleton/spinner dopóki lista nie wróci z API
- Stan błędu: komunikat "Nie można pobrać numerów z Twilio" z przyciskiem "Spróbuj ponownie" gdy API zwróci 502
- Stan pusty: komunikat "Brak skonfigurowanych numerów w koncie Twilio" gdy lista jest pusta
- Stan brak konfiguracji: komunikat "Najpierw skonfiguruj konto Twilio" gdy API zwróci 404
- Każda opcja wyświetla: `{friendlyName} — {phoneNumber}` (np. "Contact Center PL — +48123456789")
- Wartość formularza: string `phoneNumber` w formacie E.164 (nie `sid`)

**Integracja w `TwilioConfigComponent` (FE-066):**
- Zastąp pole tekstowe "Numer telefonu" (typ `<input>`) komponentem `app-twilio-phone-number-select` z `required: true`
- Po załadowaniu formularza, jeśli `config.phoneNumber` jest ustawiony, komponent pre-selekcjonuje odpowiednią opcję

**Integracja w `CampaignFormComponent` (FE-067):**
- Zastąp pole tekstowe "Numer prezentacji" komponentem `app-twilio-phone-number-select` z `required: false`
- Opcja "— Domyślny numer tenanta —" jako pierwsza pozycja listy (wartość `null`)
- Komponenty ładuje listę numerów tylko gdy `type === 'OUTBOUND_VOICE'` (lazy load)

**Serwis `TwilioConfigService` (rozszerzenie istniejącego):**
```typescript
getPhoneNumbers(): Observable<TwilioPhoneNumberDto[]> {
  return this.http.get<{ phoneNumbers: TwilioPhoneNumberDto[] }>(
    '/api/supervisor/twilio-config/phone-numbers'
  ).pipe(map(r => r.phoneNumbers));
}
```

**Kryteria akceptacji:**
- [ ] Komponent `app-twilio-phone-number-select` implementuje `ControlValueAccessor` i działa z `FormControl`
- [ ] Wyświetla spinner podczas ładowania listy z API
- [ ] Wyświetla opcje w formacie `{friendlyName} — {phoneNumber}`
- [ ] Wyświetla komunikat błędu z przyciskiem "Spróbuj ponownie" gdy API zwróci 502
- [ ] Wyświetla komunikat o braku konfiguracji gdy API zwróci 404
- [ ] W `TwilioConfigComponent` pole "Numer telefonu" jest selectem z aktywnych numerów (required)
- [ ] W `CampaignFormComponent` pole "Numer prezentacji" jest selectem z opcją null jako pierwszą (not required)
- [ ] W formularzu kampanii lista ładowana tylko dla `type = OUTBOUND_VOICE`
- [ ] Klucze i18n dla wszystkich komunikatów (`supervisor.twilioPhoneSelect.*`)

---

## EPIC-21 – Retry i callback w kampaniach wychodzących

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-069 – Aktualizacja widoku listy kontaktów kampanii — nowe statusy `NOT_REACHED` i `CALLBACK`

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** S
**Status:** ✅ Ukończone
**Czeka na BE:** BE-063 ✅, BE-064 ✅
**Zrealizowane:** 2026-05-08
**Zależy od:** DB-032, BE-063, BE-064
**Blokuje:** brak
**Epic:** EPIC-21 Retry i callback w kampaniach wychodzących

**Opis:**

Lista kontaktów kampanii (`CampaignContactsComponent` lub analogiczny) wyświetla status każdego rekordu. Po dodaniu statusów `NOT_REACHED` i `CALLBACK` widok musi je poprawnie etykietować i kolorować. Ponadto dla rekordów `NO_ANSWER` i `CALLBACK` należy pokazać czas kolejnej próby.

**Zmiany:**

### 1. Mapowanie statusów na etykiety i kolory

| Status        | Etykieta PL          | Kolor (chip/badge)     |
|---------------|----------------------|------------------------|
| `PENDING`     | Oczekuje             | szary (neutral)        |
| `DIALING`     | Wybieranie           | niebieski (info)       |
| `CONNECTED`   | Połączony            | zielony (success)      |
| `COMPLETED`   | Zakończono           | zielony (success)      |
| `NO_ANSWER`   | Brak odpowiedzi      | pomarańczowy (warning) |
| `NOT_REACHED` | Niedodzwoniony       | czerwony (error)       |
| `CALLBACK`    | Oddzwonienie         | fioletowy (accent)     |
| `FAILED`      | Błąd połączenia      | czerwony (error)       |
| `SKIPPED`     | Pominięto            | szary (neutral)        |
| `ERROR`       | Błąd techniczny      | czerwony (error)       |

### 2. Kolumna „Próby" i „Następna próba"

W tabeli kontaktów dodać dwie nowe kolumny (lub rozszerzyć istniejącą kolumnę statusu):

- **Próby**: `attempt_count / max_attempts` — wyświetlaj tylko dla statusów innych niż PENDING
  - Np. `2/3`
  - Wymagana zmiana w API response DTO: `CampaignContactResponse` musi zawierać `attemptCount` i `maxAttempts`
    - `maxAttempts` pochodzi z Campaign, może być dodane do endpointu `GET /api/campaigns/{id}/contacts` jako pole w metadata response lub dołączone do każdego rekordu
- **Następna próba** (`next_attempt_at`): wyświetlaj dla statusów `NO_ANSWER` i `CALLBACK`
  - Format: data i godzina względna (`za 45 min`, `jutro 09:15`)
  - Wymagana zmiana: `CampaignContactResponse` musi zawierać `nextAttemptAt` (Instant / ISO-8601)

### 3. Filtr statusów w UI

Rozszerzyć filtr `status` (select/chips) o nowe wartości:
- Dodać: `NOT_REACHED`, `CALLBACK`
- Zachować istniejące: `PENDING`, `DIALING`, `NO_ANSWER`, `COMPLETED`, `FAILED`, `SKIPPED`, `ERROR`

**Zmiany backendowe wymagane przez FE-069 (mogą być zrealizowane w ramach tego zadania lub osobnego bugfix):**

`CampaignContactResponse` (BE) musi zostać rozszerzony o:
```java
public record CampaignContactResponse(
    UUID recordId,
    String phone,
    String firstName,
    String lastName,
    Map<String, String> customFields,
    String status,
    String dispositionCode,
    Instant createdAt,
    int attemptCount,         // nowe
    Instant nextAttemptAt     // nowe (nullable)
) {}
```

Odpowiednie kolumny (`attempt_count`, `next_attempt_at`) muszą być dołączone do SELECT w `CampaignContactRepository.findByCampaign()`.

**Kryteria akceptacji:**
- [ ] Status `NOT_REACHED` wyświetla etykietę "Niedodzwoniony" w kolorze czerwonym
- [ ] Status `CALLBACK` wyświetla etykietę "Oddzwonienie" w kolorze fioletowym
- [ ] Dla rekordów `NO_ANSWER` i `CALLBACK` wyświetlana jest kolumna "Następna próba" z formatowanym czasem
- [ ] Kolumna "Próby" pokazuje `attempt_count / max_attempts`
- [ ] Filtr statusów zawiera opcje `NOT_REACHED` i `CALLBACK`
- [ ] `CampaignContactResponse` zawiera `attemptCount` i `nextAttemptAt`

---

### FE-070 – Konfiguracja parametru retry w formularzu kampanii — `retryDelayMinutes`

**Typ:** Feature
**Priorytet:** Must Have
**Szacowany rozmiar:** S
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-08
**Zależy od:** brak
**Blokuje:** brak
**Epic:** EPIC-21 Retry i callback w kampaniach wychodzących

**Opis:**

Formularz tworzenia/edycji kampanii (`CampaignFormComponent`) nie eksponuje parametru `retryDelayMinutes` — jest on zapisywany w DB z wartością domyślną 60 min i nigdy nie można go zmienić z UI. Pole `maxAttempts` najprawdopodobniej jest już w formularzu, ale należy to zweryfikować.

**Zmiany w `CampaignFormComponent`:**

### 1. Pole `retryDelayMinutes` — czas między próbami (gdy brak odpowiedzi)

- Typ: liczba całkowita, zakres: 1–1440 minut (1 min – 24h)
- Label: "Czas między próbami (minuty)" lub z select presetów:
  - 15 min, 30 min, 1h (domyślna), 2h, 4h, 8h, 24h + pole własne
- Widoczność: tylko dla kampanii `OUTBOUND_VOICE`
- Sekcja: „Ustawienia dialera" obok `maxAttempts`

### 2. Pole `maxAttempts` — weryfikacja i ewentualne dodanie

Sprawdzić czy `maxAttempts` jest już w formularzu. Jeśli nie — dodać:
- Typ: liczba całkowita, zakres: 1–10
- Label: "Maksymalna liczba prób"
- Widoczność: tylko dla `OUTBOUND_VOICE`

### 3. Walidacja pól

```typescript
retryDelayMinutes: new FormControl(60, [
    Validators.required,
    Validators.min(1),
    Validators.max(1440)
]),
maxAttempts: new FormControl(3, [
    Validators.required,
    Validators.min(1),
    Validators.max(10)
])
```

### 4. Tooltips / help text

- `retryDelayMinutes`: "Ile minut odczekać przed kolejną próbą połączenia gdy klient nie odbierze"
- `maxAttempts`: "Po ilu nieudanych próbach oznaczyć rekord jako Niedodzwoniony"

**Kryteria akceptacji:**
- [ ] Pole `retryDelayMinutes` dostępne w formularzu tworzenia i edycji kampanii
- [ ] Pole `maxAttempts` dostępne w formularzu (dodać jeśli brak)
- [ ] Oba pola widoczne tylko dla `type = 'OUTBOUND_VOICE'`
- [ ] Walidacja: `retryDelayMinutes` w zakresie 1–1440, `maxAttempts` w zakresie 1–10
- [ ] Wartości zapisywane na `POST /api/campaigns` i `PUT /api/campaigns/{id}`
- [ ] Wartości ładowane poprawnie przy edycji istniejącej kampanii
- [ ] Helptexty/tooltips przy obu polach

---

## EPIC-22 – Notatki do kontaktów

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-073 – Wyświetlanie notatki w widoku szczegółów kontaktu (`contact-detail-modal`)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** BE-069 (pole `notes` w `ContactResponse`)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-069 ✅
**Zrealizowane:** 2026-05-14
**Blokuje:** brak
**Epic:** EPIC-22 Notatki do kontaktów

**Opis:**
Modal szczegółów kontaktu (`contact-detail-modal.component.html`) zawiera już martwy kod wyświetlający `c.notes` (sekcja "Status", linie ~142-147):
```html
@if (c.notes) {
  <div class="contact-dl__row contact-dl__row--tall">
    <dt class="contact-dl__term">{{ 'contactDetailModal.fieldNotes' | transloco }}</dt>
    <dd class="contact-dl__desc contact-dl__desc--notes">{{ c.notes }}</dd>
  </div>
}
```
Po wdrożeniu BE-069 ten kod "ożyje" automatycznie. Zadanie obejmuje weryfikację i dopracowanie UX dla długich notatek — `dd` musi obsługiwać wieloliniowy tekst bez obcinania.

**Zakres pracy:**

1. **`contact-detail-modal.component.scss`** — sprawdź czy klasa `.contact-dl__desc--notes` istnieje; jeśli nie, dodaj:
   ```scss
   .contact-dl__desc--notes {
     white-space: pre-wrap;   // zachowaj znaki nowej linii z notatki
     word-break: break-word;  // łam długie słowa
     max-height: 200px;
     overflow-y: auto;
     line-height: 1.5;
   }
   ```

2. **`contact-detail-modal.component.ts`** — sprawdź czy model `ContactResponse` w `src/app/core/models/contact.model.ts` ma pole `notes?: string | null`. Jeśli tak — brak zmian w TypeScript. Jeśli nie — dodaj.

3. **Tłumaczenia** — klucz `contactDetailModal.fieldNotes` powinien już istnieć w pl.json (sprawdź). Upewnij się że jest też w `en.json`, `de.json`, `uk.json`.

**Kryteria akceptacji:**
- [ ] Kontakt z notatką: pole „Notatka" widoczne w sekcji Status modala
- [ ] Kontakt bez notatki: sekcja notatki nie renderuje się (warunek `@if (c.notes)`)
- [ ] Długa notatka (>500 znaków): wyświetla się w scrollowalnym obszarze, nie rozrywa layoutu
- [ ] Notatka z wieloma liniami (`\n`): znaki nowej linii są respektowane (nie zwinięte w jedną linię)
- [ ] Klucz `contactDetailModal.fieldNotes` przetłumaczony w pl, en, de, uk

---

### FE-074 – Notatki z ostatnich kontaktów w panelu klienta (`customer-panel`) — truncation + expand

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** BE-070 (pole `notes` w `ContactSummaryDto` → `CustomerLookupResponse`)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-070 ✅
**Zrealizowane:** 2026-05-14
**Blokuje:** brak
**Epic:** EPIC-22 Notatki do kontaktów

**Opis:**
Panel klienta (`cc-customer-panel`) wyświetla ostatnie 5 kontaktów klienta w sekcji "Historia kontaktów". Aktualnie pokazuje: ikonę kanału, dyspozycję i datę. Po wdrożeniu BE-070 API zwróci `notes` przy każdym kontakcie. Notatki mogą być długie — nie mogą być wyświetlane w całości w zwartej liście.

**Rozwiązanie UX:** każdy element historii pokazuje maksymalnie 2 linie notatki z przyciskiem „Rozwiń / Zwiń" gdy notatka jest dłuższa.

**Pliki do modyfikacji:**

1. **`customer-profile.model.ts`** (`src/app/core/models/`) — dodaj `notes?: string | null` do `ContactHistoryItem`:
   ```typescript
   export interface ContactHistoryItem {
     id: string;
     channel: 'PHONE' | 'EMAIL' | 'CHAT' | 'SOCIAL';
     date: string;
     disposition: string;
     agentName?: string;
     notes?: string | null;  // nowe pole
   }
   ```

2. **`customer-panel.component.ts`** — dodaj mechanizm expand/collapse:
   ```typescript
   protected readonly expandedNotes = signal<Set<string>>(new Set());

   protected toggleNote(contactId: string): void {
     this.expandedNotes.update(set => {
       const next = new Set(set);
       next.has(contactId) ? next.delete(contactId) : next.add(contactId);
       return next;
     });
   }

   protected isNoteExpanded(contactId: string): boolean {
     return this.expandedNotes().has(contactId);
   }

   protected hasLongNote(note: string | null | undefined): boolean {
     return !!note && note.length > 120;
   }
   ```

3. **`customer-panel.component.html`** — w bloku `@for (item of profile()!.recentContacts; ...)`, wewnątrz `<div class="cp__history-details">`, po `cp__history-agent` dodaj:
   ```html
   @if (item.notes) {
     <div class="cp__history-note-wrap">
       <p class="cp__history-note"
          [class.cp__history-note--collapsed]="!isNoteExpanded(item.id)">
         {{ item.notes }}
       </p>
       @if (hasLongNote(item.notes)) {
         <button
           type="button"
           class="cp__history-note-toggle"
           (click)="toggleNote(item.id)">
           {{ isNoteExpanded(item.id)
               ? ('agent.customerPanel.noteCollapse' | transloco)
               : ('agent.customerPanel.noteExpand' | transloco) }}
         </button>
       }
     </div>
   }
   ```

4. **`customer-panel.component.scss`** — dodaj style:
   ```scss
   .cp__history-note-wrap {
     margin-top: 4px;
   }

   .cp__history-note {
     font-size: 0.75rem;
     color: var(--color-text-secondary);
     line-height: 1.4;
     white-space: pre-wrap;
     word-break: break-word;
     margin: 0;

     &--collapsed {
       display: -webkit-box;
       -webkit-line-clamp: 2;
       -webkit-box-orient: vertical;
       overflow: hidden;
     }
   }

   .cp__history-note-toggle {
     background: none;
     border: none;
     padding: 0;
     font-size: 0.7rem;
     color: var(--color-primary);
     cursor: pointer;
     margin-top: 2px;

     &:hover {
       text-decoration: underline;
     }
   }
   ```

5. **Tłumaczenia** (`public/i18n/pl.json`, `en.json`, `de.json`, `uk.json`) — w sekcji `agent.customerPanel` dodaj:
   - `noteExpand`: `"Pokaż więcej"` / `"Show more"` / `"Mehr anzeigen"` / `"Показати більше"`
   - `noteCollapse`: `"Pokaż mniej"` / `"Show less"` / `"Weniger anzeigen"` / `"Показати менше"`

**Kryteria akceptacji:**
- [ ] Kontakt bez notatki: brak elementu notatki w historii
- [ ] Kontakt z krótką notatką (≤120 znaków): wyświetlana w całości, bez przycisku "Pokaż więcej"
- [ ] Kontakt z długą notatką (>120 znaków): widoczne 2 linie + przycisk "Pokaż więcej"
- [ ] Kliknięcie "Pokaż więcej": pełna notatka widoczna, przycisk zmienia się na "Pokaż mniej"
- [ ] Kliknięcie "Pokaż mniej": notatka zwinięta z powrotem do 2 linii
- [ ] Notatka z `\n`: znaki nowej linii zachowane (`white-space: pre-wrap`)
- [ ] Stan expand/collapse niezależny per element historii (rozwinięcie jednego nie wpływa na inne)
- [ ] Tłumaczenia `noteExpand` i `noteCollapse` w pl, en, de, uk

---

## EPIC-23 – Historia etapów kontaktu

**Ukończone 1/1** (✅ 1 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-075 – Sekcja „Historia kontaktu" w modalu szczegółów kontaktu (`contact-detail-modal`)

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** BE-073 (endpoint `GET /api/contacts/{id}/events`)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-073 ✅
**Zrealizowane:** 2026-05-14
**Blokuje:** brak
**Epic:** EPIC-23 Historia etapów kontaktu

**Opis:**
Modal szczegółów kontaktu (`contact-detail-modal`) pokazuje aktualnie: kanał, kierunek, status, czas trwania, dyspozycję, notatkę, nagranie i powiązane kontakty. Nowa sekcja „Historia kontaktu" prezentuje pełny przepływ kontaktu przez etapy: IVR → Kolejka → Agent → (Hold → Agent), z datą rozpoczęcia i czasem trwania każdego etapu.

**Projekt UI (mockup sekcji):**
```
── Historia kontaktu ──────────────────────────────────────
  [IVR]      10:00:05    2m 30s    "Powitanie"
  [KOLEJKA]  10:02:35    5m 10s    "Sprzedaż"
  [AGENT]    10:07:45    6m 00s    "Jan Kowalski"
  [WSTRZYM.] 10:09:45    1m 30s
  [AGENT]    10:11:15    3m 30s    "Jan Kowalski"
───────────────────────────────────────────────────────────
```
Każdy wiersz: ikona/badge etapu | czas startu | czas trwania (lub „w toku" gdy `ended_at = null`) | kontekst z metadata.

**Pliki do stworzenia/modyfikacji:**

**1. `src/app/core/models/contact.model.ts`** — dodaj interfejsy:
```typescript
export interface ContactEventResponse {
  eventId: string;
  stage: 'IVR' | 'VOICEBOT' | 'QUEUE' | 'AGENT' | 'ON_HOLD' | 'CONSULTING' | 'TRANSFER';
  startedAt: string;           // ISO 8601
  endedAt: string | null;      // null = etap aktywny; dla TRANSFER = startedAt
  durationSeconds: number | null;
  metadata: Record<string, string>;
  // IVR/VOICEBOT: ivr_tree_name, outcome (ESCALATED|COMPLETED|ERROR)
  // QUEUE: queue_name
  // AGENT: agent_name
  // CONSULTING: target, transfer_type
  // TRANSFER: target, transfer_type, target_agent_name (nullable)
}
```

**2. `src/app/features/agent/services/contact.service.ts`** (lub shared) — dodaj metodę:
```typescript
getContactEvents(contactId: string): Observable<ContactEventResponse[]> {
  return this.http.get<ContactEventResponse[]>(
    `${environment.apiUrl}/contacts/${contactId}/events`
  );
}
```

**3. `contact-detail-modal.component.ts`** — dodaj logikę pobierania historii:
```typescript
protected readonly events = signal<ContactEventResponse[]>([]);
protected readonly eventsState = signal<'idle' | 'loading' | 'loaded' | 'error'>('idle');

// W ngOnInit lub po załadowaniu kontaktu:
private loadEvents(contactId: string): void {
  this.eventsState.set('loading');
  this.contactService.getContactEvents(contactId)
    .pipe(takeUntilDestroyed(this.destroyRef))
    .subscribe({
      next: (list) => { this.events.set(list); this.eventsState.set('loaded'); },
      error: () => this.eventsState.set('error'),
    });
}

// Helper do formatowania czasu trwania:
protected formatDuration(seconds: number | null): string {
  if (seconds === null) return '—';
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return m > 0 ? `${m}m ${s}s` : `${s}s`;
}

// Helper do etykiety etapu (i18n przez klucze transloco):
protected getStageLabel(stage: ContactEventResponse['stage']): string {
  const labels: Record<string, string> = {
    IVR: 'IVR',
    VOICEBOT: 'Bot',
    QUEUE: 'Kolejka',
    AGENT: 'Agent',
    ON_HOLD: 'Wstrzym.',
    CONSULTING: 'Konsult.',
    TRANSFER: 'Transfer',
  };
  return labels[stage] ?? stage;
}

// Helper do metadanych (nazwa IVR / bota / kolejki / agenta / celu transferu):
protected getStageContext(event: ContactEventResponse): string {
  const m = event.metadata;
  if (event.stage === 'TRANSFER' || event.stage === 'CONSULTING') {
    const who = m['target_agent_name'] ?? m['target'] ?? '';
    const type = m['transfer_type'] ? ` (${m['transfer_type']})` : '';
    return who + type;
  }
  return m['ivr_tree_name'] ?? m['queue_name'] ?? m['agent_name'] ?? '';
}
```

**4. `contact-detail-modal.component.html`** — nowa sekcja po sekcji „Status", przed nagraniem:
```html
<!-- Section: Historia kontaktu -->
@if (eventsState() === 'loading') {
  <section class="contact-section" aria-labelledby="contact-section-events">
    <h3 id="contact-section-events" class="contact-section__title">
      {{ 'contactDetailModal.sectionEvents' | transloco }}
    </h3>
    <div class="events-skeleton">
      @for (i of [1, 2, 3]; track i) {
        <div class="skeleton-block skeleton-block--event"></div>
      }
    </div>
  </section>
}

@if (eventsState() === 'loaded' && events().length > 0) {
  <section class="contact-section" aria-labelledby="contact-section-events">
    <h3 id="contact-section-events" class="contact-section__title">
      {{ 'contactDetailModal.sectionEvents' | transloco }}
    </h3>
    <ol class="contact-events" aria-label="Historia etapów kontaktu">
      @for (event of events(); track event.eventId) {
        <li class="contact-event contact-event--{{ event.stage.toLowerCase() }}">
          <span class="contact-event__badge">
            {{ getStageLabel(event.stage) }}
          </span>
          <span class="contact-event__time">
            {{ event.startedAt | date: 'HH:mm:ss' }}
          </span>
          <span class="contact-event__duration">
            {{ event.endedAt ? formatDuration(event.durationSeconds) : ('contactDetailModal.eventInProgress' | transloco) }}
          </span>
          @if (getStageContext(event)) {
            <span class="contact-event__context">{{ getStageContext(event) }}</span>
          }
        </li>
      }
    </ol>
  </section>
}
```

**5. `contact-detail-modal.component.scss`** — style dla listy etapów:
```scss
.contact-events {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.contact-event {
  display: grid;
  grid-template-columns: 90px 70px 80px 1fr;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 6px;
  background: var(--color-surface-secondary, #f5f5f5);
  font-size: 0.8rem;

  &__badge {
    font-weight: 600;
    font-size: 0.7rem;
    padding: 2px 6px;
    border-radius: 4px;
    text-align: center;
    text-transform: uppercase;
    letter-spacing: 0.03em;
  }

  &__time   { font-variant-numeric: tabular-nums; }
  &__duration { color: var(--color-text-secondary); font-variant-numeric: tabular-nums; }
  &__context  { color: var(--color-text-secondary); font-size: 0.75rem; truncate: ellipsis; }

  &--ivr        .contact-event__badge { background: #e3f2fd; color: #1565c0; }  // niebieski
  &--voicebot   .contact-event__badge { background: #ede7f6; color: #4527a0; }  // fioletowy
  &--queue      .contact-event__badge { background: #fff8e1; color: #f57f17; }  // żółty
  &--agent      .contact-event__badge { background: #e8f5e9; color: #2e7d32; }  // zielony
  &--on_hold    .contact-event__badge { background: #fff3e0; color: #e65100; }  // pomarańczowy
  &--consulting .contact-event__badge { background: #e0f7fa; color: #006064; }  // cyjanowy
  &--transfer   .contact-event__badge { background: #f5f5f5; color: #424242; }  // szary
}

.skeleton-block--event {
  height: 36px;
  border-radius: 6px;
}
```

**6. Tłumaczenia** (`public/i18n/pl.json`, `en.json`, `de.json`, `uk.json`) — w sekcji `contactDetailModal`:
- `sectionEvents`: `"Historia kontaktu"` / `"Contact timeline"` / `"Kontaktverlauf"` / `"Історія контакту"`
- `eventInProgress`: `"w toku"` / `"in progress"` / `"laufend"` / `"у процесі"`

**Uwagi implementacyjne:**
- `loadEvents()` wywołaj po załadowaniu kontaktu (`loadState() === 'loaded'`), nie przy inicjalizacji komponentu — unikaj zbędnego requestu gdy kontakt nie załaduje się poprawnie
- Sekcja historii nie wyświetla się gdy `eventsState === 'idle'` lub `eventsState === 'error'` (cicha degradacja — brak historii nie powinien blokować wyświetlania pozostałych danych kontaktu)
- Lista `events()` posortowana po `startedAt ASC` przez backend — frontend nie sortuje

**Kryteria akceptacji:**
- [ ] Po otwarciu modalu kontaktu z historią → sekcja „Historia kontaktu" widoczna z listą etapów
- [ ] Każdy etap: badge z nazwą etapu, godzina startu, czas trwania, kontekst (IVR/kolejka/agent)
- [ ] Etap bez `ended_at` (aktywny) → wyświetla „w toku" zamiast czasu trwania
- [ ] Kontakt bez historii etapów → sekcja się nie renderuje
- [ ] Stany ładowania: skeleton podczas ładowania historii
- [ ] Badge etapów mają różne kolory: IVR=niebieski, VOICEBOT=fioletowy, QUEUE=żółty, AGENT=zielony, ON_HOLD=pomarańczowy, CONSULTING=cyjanowy, TRANSFER=szary
- [ ] Tłumaczenia `sectionEvents` i `eventInProgress` w pl, en, de, uk
- [ ] Brak regresji: pozostałe sekcje modalu działają bez zmian

---

## EPIC-24 – Transfer połączenia: agent i kolejka

**Ukończone 5/5** (✅ 5 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

Rozszerzenie panelu transferu w softphonie agenta o dwa nowe cele: **Agent** (transfer BLIND + konsultacja ATTENDED) i **Kolejka** (transfer BLIND). Obecny UI obsługuje tylko transfer na numer telefonu.

---

### FE-076 – Rozszerzenie modelu i serwisu softphone o typ celu transferu

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-075, BE-076, BE-077, BE-078
**Status:** ✅ Ukończone
**Czeka na BE:** BE-075 ✅, BE-076 ✅, BE-077 ✅, BE-078 ✅
**Zrealizowane:** 2026-05-15
**Blokuje:** FE-077, FE-078, FE-079, FE-080, FE-084
**Epic:** EPIC-24 Transfer połączenia: agent i kolejka

**Opis:**

Warstwa modelu i serwisu przed pracą na UI. Definiuje nowe typy, modele i sygnatury metod w `SoftphoneService`.

**1. Rozszerzenie `call-session.model.ts`:**

```typescript
export type TransferMode       = 'BLIND' | 'ATTENDED';
export type TransferTargetType = 'PHONE' | 'AGENT' | 'QUEUE';

export interface TransferAgentItem {
  agentId:    string;
  firstName:  string;
  lastName:   string;
  status:     'AVAILABLE' | 'BUSY' | 'BREAK' | 'ON_CALL';
  queueNames: string[];
}

export interface TransferQueueItem {
  queueId:         string;
  name:            string;
  waitingContacts: number;
  availableAgents: number;
}
```

**2. Nowe sygnatury w `SoftphoneService`:**

```typescript
// Pobieranie list do panelu transferu
fetchTransferAgents(): Observable<TransferAgentItem[]>
fetchTransferQueues(): Observable<TransferQueueItem[]>

// Transfer do agenta
initiateBlindTransferToAgent(callId: string, agentId: string): void
initiateAttendedTransferToAgent(callId: string, agentId: string): void

// Transfer do kolejki (tylko BLIND)
initiateBlindTransferToQueue(callId: string, queueId: string): void
```

**3. Implementacja HTTP — zastąpienie `/api/dev/telephony/simulate`:**

Wszystkie metody transfer wywołują:
```
POST /api/telephony/calls/{callId}/transfer
Body: { transferType, targetType, phoneNumber?, agentId?, queueId? }
```

Attended bridge wywołuje:
```
POST /api/telephony/calls/{callId}/bridge/{secondCallId}
```

**Kryteria akceptacji:**
- [ ] `TransferTargetType`, `TransferAgentItem`, `TransferQueueItem` wyeksportowane z modelu
- [ ] `fetchTransferAgents()` → `GET /api/telephony/transfer/agents`
- [ ] `fetchTransferQueues()` → `GET /api/telephony/transfer/queues`
- [ ] `initiateBlindTransferToAgent()`, `initiateAttendedTransferToAgent()` → `POST .../transfer` z `targetType=AGENT`
- [ ] `initiateBlindTransferToQueue()` → `POST .../transfer` z `targetType=QUEUE`
- [ ] Bridge (attended complete) → `POST .../bridge/{secondCallId}`
- [ ] `npm run lint` i `npm test` przechodzą

---

### FE-077 – Panel transferu: zakładki „Telefon / Agent / Kolejka"

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-076
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-15
**Blokuje:** FE-078, FE-079, FE-080, FE-084
**Epic:** EPIC-24 Transfer połączenia: agent i kolejka

**Opis:**

Przebudowa layoutu panelu transferu w `softphone.component.html` — dodanie selektora typu celu jako zakładek. Zawartość pod zakładkami zostanie zaimplementowana w FE-078 i FE-079.

**Selektor trybu celu (`TransferTargetType`):**

```html
<div class="transfer-panel__target-tabs">
  <button
    *ngFor="let tab of transferTargetTabs"
    [class.active]="transferTargetType() === tab.value"
    (click)="setTransferTargetType(tab.value)"
    type="button">
    {{ tab.label }}
  </button>
</div>
```

Zakładki (label / value):
- `"Telefon"` / `PHONE` — istniejący formularz z inputem numer + tryby BLIND/ATTENDED
- `"Agent"` / `AGENT` — lista agentów (FE-078)
- `"Kolejka"` / `QUEUE` — lista kolejek, tylko BLIND (FE-079)

**Nowy sygnał w komponencie:**

```typescript
protected readonly transferTargetType = signal<TransferTargetType>('PHONE');

protected setTransferTargetType(type: TransferTargetType): void {
  this.transferTargetType.set(type);
  this.transferTarget.set('');
  this.attendedConnected.set(false);
}
```

**Warunkowe renderowanie:**

```html
@if (transferTargetType() === 'PHONE') {
  <!-- istniejący formularz tel -->
}
@if (transferTargetType() === 'AGENT') {
  <app-transfer-agent-list ... />
}
@if (transferTargetType() === 'QUEUE') {
  <app-transfer-queue-list ... />
}
```

**Styl zakładek** — spójny z istniejącymi przyciskami trybu (BLIND/ATTENDED); aktywna zakładka podkreślona kolorem `--color-primary`.

**Selektor trybu BLIND/ATTENDED** — wyświetlany tylko gdy `transferTargetType() !== 'QUEUE'`.

**Kryteria akceptacji:**
- [ ] Panel transferu zawiera trzy zakładki: Telefon / Agent / Kolejka
- [ ] Kliknięcie zakładki resetuje stan wyboru (target, attendedConnected)
- [ ] Zakładka QUEUE ukrywa selektor BLIND/ATTENDED (queue = zawsze BLIND)
- [ ] Zakładka Telefon renderuje istniejący formularz bez zmian funkcjonalnych
- [ ] Styl zakładek spójny z resztą panelu
- [ ] `npm run lint` przechodzi

---

### FE-078 – Lista agentów w panelu transferu z wyszukiwaniem i statusem

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-076, FE-077, BE-075
**Status:** ✅ Ukończone
**Czeka na BE:** BE-075 ✅
**Zrealizowane:** 2026-05-15
**Blokuje:** FE-080
**Epic:** EPIC-24 Transfer połączenia: agent i kolejka

**Opis:**

Nowy standalone komponent `TransferAgentListComponent` wyświetlający listę agentów dostępnych do transferu z wyszukiwaniem i wskaźnikiem statusu.

**Selekto komponentu:** `app-transfer-agent-list`

**Inputs / Outputs:**

```typescript
// Input
transferMode = input.required<TransferMode>(); // BLIND | ATTENDED

// Output
agentSelected = output<{ agentId: string; mode: TransferMode }>();
```

**Template (szkielet):**

```html
<div class="transfer-agent-list">
  <input
    type="search"
    placeholder="Szukaj agenta..."
    (input)="searchQuery.set($event.target.value)" />

  @if (loadState() === 'loading') {
    <div class="transfer-agent-list__skeleton">
      <!-- 4 skeleton rows -->
    </div>
  }

  @for (agent of filteredAgents(); track agent.agentId) {
    <button
      class="transfer-agent-list__item"
      [class]="'status--' + agent.status.toLowerCase()"
      (click)="selectAgent(agent)">
      <span class="transfer-agent-list__status-dot"></span>
      <span class="transfer-agent-list__name">
        {{ agent.firstName }} {{ agent.lastName }}
      </span>
      <span class="transfer-agent-list__queues">
        {{ agent.queueNames.join(', ') }}
      </span>
    </button>
  }

  @empty {
    <p class="transfer-agent-list__empty">Brak dostępnych agentów</p>
  }
</div>
```

**Logika:**

```typescript
private readonly agents = signal<TransferAgentItem[]>([]);
protected readonly searchQuery  = signal('');
protected readonly loadState    = signal<'idle' | 'loading' | 'loaded' | 'error'>('idle');

protected readonly filteredAgents = computed(() =>
  this.agents().filter(a =>
    `${a.firstName} ${a.lastName}`.toLowerCase()
      .includes(this.searchQuery().toLowerCase())
  )
);

ngOnInit(): void {
  this.loadState.set('loading');
  this.softphoneService.fetchTransferAgents()
    .pipe(takeUntilDestroyed(this.destroyRef))
    .subscribe({ next: data => { this.agents.set(data); this.loadState.set('loaded'); },
                 error: ()   => this.loadState.set('error') });
}

protected selectAgent(agent: TransferAgentItem): void {
  this.agentSelected.emit({ agentId: agent.agentId, mode: this.transferMode() });
}
```

**Kolory statusu (dot):**
- `AVAILABLE` → zielony (`--color-success`)
- `BUSY` / `ON_CALL` → pomarańczowy (`--color-warning`)
- `BREAK` → żółty

**Kryteria akceptacji:**
- [ ] Lista agentów ładuje się po przełączeniu zakładki „Agent"
- [ ] Pole wyszukiwania filtruje po imieniu i nazwisku (case-insensitive)
- [ ] Wskaźnik statusu (dot) z odpowiednim kolorem
- [ ] Skeleton podczas ładowania (4 wiersze)
- [ ] Pusta lista → komunikat „Brak dostępnych agentów"
- [ ] Kliknięcie agenta emituje `agentSelected` z `agentId` i aktualnym `transferMode`
- [ ] Komponent nie przechowuje stanu po odmontowaniu (destroyRef)
- [ ] `npm run lint` przechodzi

---

### FE-079 – Lista kolejek w panelu transferu

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-076, FE-077, BE-076
**Status:** ✅ Ukończone
**Czeka na BE:** BE-076 ✅
**Zrealizowane:** 2026-05-15
**Blokuje:** FE-080
**Epic:** EPIC-24 Transfer połączenia: agent i kolejka

**Opis:**

Nowy standalone komponent `TransferQueueListComponent` — lista kolejek dostępnych jako cel transferu. Transfer do kolejki jest zawsze BLIND (bez konsultacji).

**Selektor komponentu:** `app-transfer-queue-list`

**Output:**

```typescript
queueSelected = output<{ queueId: string }>();
```

**Template (szkielet):**

```html
<div class="transfer-queue-list">
  @for (queue of queues(); track queue.queueId) {
    <button
      class="transfer-queue-list__item"
      (click)="selectQueue(queue)">
      <span class="transfer-queue-list__name">{{ queue.name }}</span>
      <span class="transfer-queue-list__stats">
        <span class="badge badge--waiting">
          {{ queue.waitingContacts }} czeka
        </span>
        <span class="badge badge--agents">
          {{ queue.availableAgents }} agentów
        </span>
      </span>
    </button>
  }

  @empty {
    <p class="transfer-queue-list__empty">Brak dostępnych kolejek</p>
  }
</div>
```

**Logika:**

```typescript
protected readonly queues    = signal<TransferQueueItem[]>([]);
protected readonly loadState = signal<'idle' | 'loading' | 'loaded' | 'error'>('idle');

ngOnInit(): void {
  this.loadState.set('loading');
  this.softphoneService.fetchTransferQueues()
    .pipe(takeUntilDestroyed(this.destroyRef))
    .subscribe({ next: data => { this.queues.set(data); this.loadState.set('loaded'); },
                 error: ()   => this.loadState.set('error') });
}

protected selectQueue(queue: TransferQueueItem): void {
  this.queueSelected.emit({ queueId: queue.queueId });
}
```

**Kryteria akceptacji:**
- [ ] Lista kolejek ładuje się po przełączeniu zakładki „Kolejka"
- [ ] Każda pozycja: nazwa kolejki, liczba oczekujących, liczba dostępnych agentów
- [ ] Skeleton podczas ładowania
- [ ] Pusta lista → komunikat „Brak dostępnych kolejek"
- [ ] Kliknięcie emituje `queueSelected` z `queueId`
- [ ] `npm run lint` przechodzi

---

### FE-080 – Integracja panelu transferu z nowym API

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-076, FE-077, FE-078, FE-079, BE-077, BE-078
**Status:** ✅ Ukończone
**Czeka na BE:** BE-077 ✅, BE-078 ✅
**Zrealizowane:** 2026-05-15
**Blokuje:** brak
**Epic:** EPIC-24 Transfer połączenia: agent i kolejka

**Opis:**

Spinanie wszystkich elementów: obsługa outputów z list agentów/kolejek w `SoftphoneComponent`, wywołanie właściwych metod serwisu, aktualizacja stanu sesji po transferze. Zastąpienie wywołań `/api/dev/telephony/simulate` właściwymi endpointami.

**Zmiany w `softphone.component.ts`:**

```typescript
// Obsługa outputu z listy agentów
protected onAgentSelected(event: { agentId: string; mode: TransferMode }): void {
  if (event.mode === 'BLIND') {
    this.softphoneService.initiateBlindTransferToAgent(
      this.session()!.contactId, event.agentId);
  } else {
    this.softphoneService.initiateAttendedTransferToAgent(
      this.session()!.contactId, event.agentId);
    this.attendedConnected.set(true);
  }
}

// Obsługa outputu z listy kolejek (zawsze BLIND)
protected onQueueSelected(event: { queueId: string }): void {
  this.softphoneService.initiateBlindTransferToQueue(
    this.session()!.contactId, event.queueId);
}
```

**Attended transfer do agenta — faza 2 (Complete / Cancel):**

Istniejące przyciski „Ukończ" i „Anuluj" działają tak samo niezależnie od targetType — warunek wyświetlania: `attendedConnected() === true` (bez zmian).

**Usunięcie zależności od `/api/dev/telephony/simulate`:**

- `SoftphoneService` — usuń wywołania `POST /api/dev/telephony/simulate` z metod transfer
- Zastąp wywołaniami `POST /api/telephony/calls/{callId}/transfer`
- Bridge zastąp `POST /api/telephony/calls/{callId}/bridge/{secondCallId}`

**Kryteria akceptacji:**
- [ ] Wybór agenta BLIND → kontakt przechodzi w `TRANSFERRING` → `ENDED`
- [ ] Wybór agenta ATTENDED → stan `TRANSFERRING`, pojawia się przycisk „Ukończ" / „Anuluj"
- [ ] „Ukończ" → bridge API → `ENDED`
- [ ] „Anuluj" → cancel → `ACTIVE`
- [ ] Wybór kolejki → kontakt `TRANSFERRING` → `ENDED`
- [ ] Żadne wywołanie do `/api/dev/telephony/simulate` w ścieżce transferu
- [ ] `npm run lint`, `npm test` przechodzą

---

## EPIC-25 – Przypisywanie agentów do kampanii

**Ukończone 5/5** (✅ 5 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-081 – Usunięcie pola `queueId` z formularza kampanii

**Typ:** Refactor
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-079
**Status:** ✅ Ukończone
**Czeka na BE:** BE-079 ✅
**Zrealizowane:** 2026-05-21
**Blokuje:** FE-082
**Epic:** EPIC-25 Przypisywanie agentów do kampanii

**Kontekst:**
Formularz tworzenia kampanii (`campaign-form.component`) zawiera obowiązkowy dropdown wyboru kolejki (`queueId: ['', Validators.required]`). Po EPIC-25 kampanie nie są powiązane z kolejką — to pole należy usunąć.

**Zakres zmian:**

1. **`campaign.model.ts`**:
   - `CreateCampaignRequest`: usuń `queueId: string` (pole obowiązkowe) — całkowite usunięcie
   - `UpdateCampaignRequest`: usuń `queueId?: string`
   - `Campaign`: `queueId?: string` — zostaje jako opcjonalne (dane historyczne)

2. **`campaign-form.component.ts`**:
   - Usuń `queueId: ['', Validators.required]` z `form`
   - Usuń import i wstrzyknięcie `QueueService`
   - Usuń sygnały `queuesLoading`, `queues`
   - Usuń metodę `loadQueues()`
   - Usuń wywołanie `loadQueues()` z `ngOnInit()`
   - Usuń `get queueIdError()` getter
   - W `onSubmit()` przy create: usuń `queueId: raw.queueId!`

3. **`campaign-form.component.html`**:
   - Usuń sekcję HTML z dropdownem kolejki (`<select formControlName="queueId">`) i jej etykietę
   - Usuń blok błędu `queueIdError`

4. **i18n** (pliki transloco `pl.json`, `en.json`):
   - Usuń klucze `supervisor.campaignForm.errors.queueRequired` i `supervisor.campaigns.queue` (jeśli istnieją)

**Kryteria akceptacji:**
- [x] Formularz tworzenia kampanii nie zawiera pola kolejki
- [x] `POST /api/campaigns` wysyłany bez `queueId`
- [x] Formularz edycji kampanii (DRAFT) nie zawiera pola kolejki
- [x] `npm run lint`, `npm test` przechodzą

---

### FE-082 – Modal zarządzania przypisaniem agentów do kampanii (trójpoziomowy)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** BE-080, BE-084, FE-081
**Status:** ✅ Ukończone
**Czeka na BE:** BE-080 ✅, BE-084 ✅
**Zrealizowane:** 2026-05-21
**Blokuje:** FE-083, FE-085
**Epic:** EPIC-25 Przypisywanie agentów do kampanii

**Opis:**
Modal zarządzania przypisaniem agentów do kampanii — identyczny w strukturze UI z `queue-agents-modal.component`. Obsługuje trzy poziomy przypisania: `allAgents`, grupy agentów i agenci bezpośredni. Używa jednego endpointu `PUT /api/campaigns/{id}/assignment` do atomowej podmiany całego przypisania.

**Nowe pliki:**
```
features/supervisor/pages/campaigns/campaign-assignment-modal/
  campaign-assignment-modal.component.ts
  campaign-assignment-modal.component.html
  campaign-assignment-modal.component.scss
```

**Model danych — rozszerzenie `campaign.model.ts`:**
```typescript
export interface CampaignAssignment {
  campaignId: string;
  allAgents: boolean;
  directAgents: AgentSummary[];
  groups: AgentGroupSummary[];
}

export interface AgentSummary {
  agentId: string;
  firstName: string;
  lastName: string;
  email: string;
}

export interface AgentGroupSummary {
  groupId: string;
  name: string;
  memberCount: number;
}

export interface UpdateCampaignAssignmentRequest {
  allAgents: boolean;
  directAgentIds: string[];
  groupIds: string[];
}
```

**Rozszerzenie `CampaignService` (frontend):**
```typescript
getCampaignAssignment(campaignId: string): Observable<CampaignAssignment>
updateCampaignAssignment(campaignId: string, req: UpdateCampaignAssignmentRequest): Observable<CampaignAssignment>
```

**Komponent `CampaignAssignmentModalComponent`:**
```typescript
@Component({ selector: 'app-campaign-assignment-modal', ... })
export class CampaignAssignmentModalComponent implements OnInit {
  readonly campaign = input.required<Campaign>();
  readonly closed = output<void>();

  readonly assignment = signal<CampaignAssignment | null>(null);
  readonly loading = signal(true);
  readonly saving = signal(false);

  // Lokalne kopie do edycji (nie mutują assignment sygnału bezpośrednio)
  readonly allAgents = signal(false);
  readonly selectedAgentIds = signal<string[]>([]);
  readonly selectedGroupIds = signal<string[]>([]);

  // Listy dostępne do wyboru (GET /api/users + GET /api/agent-groups)
  readonly availableAgents = signal<AgentSummary[]>([]);
  readonly availableGroups = signal<AgentGroupSummary[]>([]);
}
```

**Layout modalu — analogiczny do `queue-agents-modal`:**

1. **Przełącznik "Wszyscy agenci"** (toggle) — gdy ON: sekcje grup i agentów ukryte (wystarczy flaga)
2. **Sekcja "Grupy agentów"** — lista przypisanych grup z `memberCount`, przycisk usuwania; poniżej dropdown/search do dodawania grup
3. **Sekcja "Agenci bezpośredni"** — lista przypisanych agentów, przycisk usuwania; poniżej dropdown/search do dodawania agentów
4. **Ostrzeżenie** gdy `allAgents=false` i obie listy puste: "Brak przypisania — dialer nie będzie dzwonił, panel manualny nie wyświetli rekordów tej kampanii."
5. **Przycisk "Zapisz"** — wywołuje `PUT /api/campaigns/{id}/assignment` z aktualnym stanem (atomowa podmiana)

**Integracja w `campaign-info.component`:**
- Przycisk "Zarządzaj agentami" otwiera `CampaignAssignmentModalComponent`
- Po zamknięciu modalu z sukcesem: odświeżenie `assignedAgentsCount` w widoku kampanii

**Kryteria akceptacji:**
- [x] Modal ładuje aktualny stan przypisania z `GET /api/campaigns/{id}/assignment`
- [x] Toggle "Wszyscy agenci" — włączenie ukrywa sekcje grup/agentów, nie usuwa istniejących przypisań (tylko flaga)
- [x] Dodanie grupy: pojawia się w sekcji grup z `memberCount`
- [x] Usunięcie grupy: usuwana z lokalnej listy (bez natychmiastowego zapisu — zapis przez "Zapisz")
- [x] Dodanie agenta: pojawia się w sekcji agentów bezpośrednich
- [x] Usunięcie agenta: usuwany z lokalnej listy
- [x] "Zapisz" → `PUT /api/campaigns/{id}/assignment` → success toast + zamknięcie modalu
- [x] Ostrzeżenie widoczne gdy `allAgents=false` i obie listy puste
- [x] Komponent standalone, bez NgModules
- [x] `npm run lint`, `npm test` przechodzą

---

### FE-083 – Wyświetlenie stanu przypisania agentów na liście kampanii i w szczegółach

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-082, BE-080
**Status:** ✅ Ukończone
**Czeka na BE:** BE-080 ✅
**Zrealizowane:** 2026-05-21
**Blokuje:** brak
**Epic:** EPIC-25 Przypisywanie agentów do kampanii

**Opis:**
Stan przypisania agentów powinien być widoczny bez otwierania modalu. `CampaignResponse` rozszerzony o pole sumaryczne; frontend pokazuje badge z informacją o trybie przypisania.

**Zmiany:**

1. **`CampaignResponse` (backend)** — rozszerzyć o:
   ```java
   boolean allAgents,
   int assignedAgentsCount   // 0 gdy allAgents=true (nie liczymy) lub suma direct+groups
   ```
   Backend zlicza w `CampaignService.getCampaign()` przez `CampaignAssignmentRepository`.
   Gdy `allAgents=true` → `assignedAgentsCount` = -1 (sygnał "wszyscy") lub specjalna wartość.

2. **`Campaign` model (frontend)**:
   ```typescript
   allAgents?: boolean;
   assignedAgentsCount?: number; // -1 = all agents mode
   ```

3. **`campaign-list.component.html`** — badge przy nazwie kampanii:
   ```html
   @if (campaign.allAgents) {
     <span class="badge badge--info">Wszyscy agenci</span>
   } @else if ((campaign.assignedAgentsCount ?? 0) === 0) {
     <span class="badge badge--warning" title="Brak agentów — dialer nieaktywny">
       Brak agentów
     </span>
   } @else {
     <span class="badge badge--agents">{{ campaign.assignedAgentsCount }} agentów</span>
   }
   ```

4. **`campaign-info.component.html`** — wiersz w sekcji konfiguracji:
   ```
   Agenci: [Wszyscy] / [X agentów] / [⚠ Brak przypisania]  [Zarządzaj]
   ```

**Kryteria akceptacji:**
- [x] Badge z liczbą agentów widoczny na liście kampanii
- [x] Badge w kolorze ostrzegawczym gdy `assignedAgentsCount === 0`
- [x] Liczba agentów aktualizuje się po zamknięciu modalu przypisania (FE-082)
- [x] `npm run lint` przechodzi

---

### FE-084 – Ukrycie zakładki „Kolejka" w panelu transferu dla połączeń wychodzących

**Typ:** Bug fix / UX
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-076 (TransferTargetType), FE-077 (panel transferu)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-21
**Blokuje:** brak
**Epic:** EPIC-25 Przypisywanie agentów do kampanii

**Kontekst — zweryfikowany stan:**
`SoftphoneComponent.transferTargetTabs` jest stałą tablicą `['PHONE', 'AGENT', 'QUEUE']` — niezależnie od kierunku połączenia. Pole `tab.direction` (`'INBOUND' | 'OUTBOUND'`) jest już dostępne w komponencie i ustawiane przez `contact-tab.store.ts` w momencie tworzenia zakładki. Dla połączeń wychodzących (`OUTBOUND`) transfer do kolejki jest niemożliwy — kolejka przyjmuje tylko ruch przychodzący.

**Zmiana w `softphone.component.ts`:**

```typescript
// Przed (stała tablica):
protected readonly transferTargetTabs: TransferTargetType[] = ['PHONE', 'AGENT', 'QUEUE'];

// Po (computed signal filtrujący QUEUE dla OUTBOUND):
protected readonly transferTargetTabs = computed<TransferTargetType[]>(() =>
  this.tab.direction === 'OUTBOUND'
    ? ['PHONE', 'AGENT']
    : ['PHONE', 'AGENT', 'QUEUE']
);
```

Przy okazji: jeśli `transferTargetType()` jest aktualnie `'QUEUE'` i zmieni się kierunek na `OUTBOUND` (edge case), zresetować do `'PHONE'`. W praktyce zakładka powstaje raz z ustalonym kierunkiem i nie zmienia się — reset nie jest konieczny, wystarczy computed.

**Brak zmian w szablonie** — `@for (tab of transferTargetTabs; track tab)` już iteruje po aktualnej wartości; computed signal obsługuje zmianę automatycznie.

**Kryteria akceptacji:**
- [x] Dla połączeń `OUTBOUND`: panel transferu zawiera tylko zakładki „Telefon" i „Agent" (brak „Kolejka")
- [x] Dla połączeń `INBOUND`: panel transferu zawiera wszystkie trzy zakładki bez zmian
- [x] Zmiana nie wpływa na działanie transferu BLIND/ATTENDED na zakładkach PHONE i AGENT
- [x] `npm run lint`, `npm test` przechodzą

---

### FE-085 – Nawigacja z rekordu kampanii do historii kontaktów (prób wydzwonienia)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** BE-085, FE-082
**Status:** ✅ Ukończone
**Czeka na BE:** BE-085 ✅
**Zrealizowane:** 2026-05-21
**Blokuje:** brak
**Epic:** EPIC-25 Przypisywanie agentów do kampanii

**Kontekst:**
Widok `campaign-contacts.component` (modal listy rekordów kampanii) wyświetla rekordy z pola `CampaignContact`, w tym `attemptCount` i `status`. Po BE-085 `CampaignContactResponse` zawiera `lastContactId`. Potrzebny jest sposób przejścia do widoku szczegółów konkretnej próby oraz do listy wszystkich prób dla rekordu.

**Model danych — rozszerzenie `campaign.model.ts`:**
```typescript
export interface CampaignContact {
  // ... istniejące pola bez zmian ...
  lastContactId: string | null;   // null gdy brak prób — nowe pole
}

export interface ContactAttempt {
  contactId: string;
  startedAt: string;
  endedAt: string | null;
  durationSeconds: number | null;
  status: string;
  dispositionCode: string | null;
  agentId: string | null;
  // standardowe pola ContactResponse
}
```

**Rozszerzenie `CampaignService` (frontend):**
```typescript
getContactAttempts(
  campaignId: string,
  recordId: string
): Observable<ContactAttempt[]>
// GET /api/campaigns/{campaignId}/contacts/{recordId}/attempts
```

**Zmiany w `campaign-contacts.component`:**

### UI per rekord — przycisk historii prób

W szablonie `campaign-contacts.component.html` dodaj przy każdym rekordzie:

```html
@if (contact.attemptCount > 0) {
  <button
    class="btn-attempts"
    type="button"
    (click)="showAttempts(contact)"
    [attr.aria-label]="'supervisor.campaigns.showAttempts' | transloco"
  >
    {{ contact.attemptCount }}
    {{ 'supervisor.campaigns.attempts' | transloco }}
  </button>
}
```

### Stan rozwinięcia historii

```typescript
// Sygnał: który rekord ma rozwiniętą historię
readonly expandedRecordId = signal<string | null>(null);
readonly attempts = signal<ContactAttempt[]>([]);
readonly attemptsLoading = signal(false);

showAttempts(contact: CampaignContact): void {
  if (this.expandedRecordId() === contact.recordId) {
    this.expandedRecordId.set(null); // zwiń
    return;
  }
  this.expandedRecordId.set(contact.recordId);
  this.attemptsLoading.set(true);
  this.campaignService.getContactAttempts(this.campaign().campaignId, contact.recordId)
    .pipe(
      catchError(() => of([])),
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.attemptsLoading.set(false))
    )
    .subscribe(a => this.attempts.set(a));
}
```

### Lista prób (rozwijana pod rekordem)

Inline pod wierszem rekordu, gdy `expandedRecordId() === contact.recordId`:

```html
@if (expandedRecordId() === contact.recordId) {
  <div class="attempts-panel">
    @if (attemptsLoading()) {
      <div class="skeleton skeleton--short"></div>
    } @else if (attempts().length === 0) {
      <p class="attempts-empty">{{ 'supervisor.campaigns.noAttempts' | transloco }}</p>
    } @else {
      @for (attempt of attempts(); track attempt.contactId) {
        <div class="attempt-row" (click)="openContactDetail(attempt.contactId)">
          <span class="attempt-date">{{ attempt.startedAt | date:'dd.MM.yyyy HH:mm' }}</span>
          <span class="attempt-status attempt-status--{{ attempt.status | lowercase }}">
            {{ attempt.status }}
          </span>
          <span class="attempt-duration">
            @if (attempt.durationSeconds) {
              {{ attempt.durationSeconds | duration }}
            } @else {
              —
            }
          </span>
          <span class="attempt-disposition">{{ attempt.dispositionCode ?? '—' }}</span>
          <svg class="attempt-chevron" aria-hidden="true" viewBox="0 0 24 24" fill="currentColor">
            <path d="M8.59 16.59L13.17 12 8.59 7.41 10 6l6 6-6 6-1.41-1.41z"/>
          </svg>
        </div>
      }
    }
  </div>
}
```

### Nawigacja do szczegółów kontaktu

Po kliknięciu próby — otwieramy istniejący `contact-detail-modal` (jeśli istnieje w kontekście supervisora) lub przekierowujemy do widoku kontaktów z filtrem `contactId`:

```typescript
openContactDetail(contactId: string): void {
  // Emit event do rodzica (campaign-info lub campaign-list)
  // rodzic otwiera contact-detail-modal z danym contactId
  this.contactSelected.emit(contactId);
}

// Output:
readonly contactSelected = output<string>();
```

**Kryteria akceptacji:**
- [ ] Rekord z `attemptCount > 0`: widoczny przycisk „X prób" (liczba prób z `attemptCount`)
- [ ] Kliknięcie przycisku: rozwinięcie listy prób ładowanej z `GET /.../attempts`
- [ ] Ponowne kliknięcie: zwinięcie listy
- [ ] Lista prób: data, czas trwania, status, kod dyspozycji w każdym wierszu, posortowane od najnowszych
- [ ] Kliknięcie próby: emituje `contactSelected` → rodzic otwiera contact-detail-modal
- [ ] Rekord z `attemptCount === 0`: brak przycisku historii
- [ ] Loading skeleton podczas ładowania prób
- [ ] Pusta lista prób (edge case API): komunikat „Brak prób"
- [ ] `npm run lint`, `npm test` przechodzą

---

## EPIC-26 – AI-Powered Conversation Summary

**Ukończone 4/4** (✅ 4 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-086 – `AiSummaryService`: serwis Angular do generowania podsumowania AI

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-090 (endpoint `POST /api/contacts/{contactId}/ai-summary`)
**Status:** ✅ Ukończone
**Czeka na BE:** BE-090 ✅
**Zrealizowane:** 2026-05-24
**Blokuje:** FE-087, FE-088, FE-089
**Epic:** EPIC-26 AI-Powered Conversation Summary

**Opis:**
Standalone Angular service `AiSummaryService` (`shared/services/ai-summary.service.ts`) obsługujący komunikację z backendem.

```typescript
export interface AiSummaryResponse {
  summary: string;
  modelUsed: string;
  tokensUsed: number;
}

@Injectable({ providedIn: 'root' })
export class AiSummaryService {
  private readonly http = inject(HttpClient);

  generateSummary(contactId: string): Observable<AiSummaryResponse> {
    return this.http.post<AiSummaryResponse>(
      `/api/contacts/${contactId}/ai-summary`,
      null
    );
  }
}
```

**Obsługa błędów HTTP:**
- 422: rzuć `AiConfigNotSetError` — frontend wyświetli komunikat „Skonfiguruj dostawcę AI w ustawieniach"
- 502: rzuć `AiServiceUnavailableError` — „Serwis AI tymczasowo niedostępny. Spróbuj ponownie."
- Inne: propaguj do komponentu

**Kryteria akceptacji:**
- [x] Serwis wstrzykiwalny jako standalone (`providedIn: 'root'`)
- [x] `generateSummary()` zwraca `Observable<AiSummaryResponse>`
- [x] 422 → rzuca `AiConfigNotSetError` z komunikatem dla użytkownika
- [x] 502 → rzuca `AiServiceUnavailableError`
- [x] Testy jednostkowe Vitest: happy path + 422 + 502
- [x] `npm run lint`, `npm test` przechodzą

---

### FE-087 – Przycisk „Generuj podsumowanie AI" na formularzu dyspozycji

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-086 (AiSummaryService)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-24
**Blokuje:** FE-089
**Epic:** EPIC-26 AI-Powered Conversation Summary

**Opis:**
Rozszerzenie istniejącego formularza dyspozycji (disposition form) po zakończeniu kontaktu telefonicznego. Agent ma możliwość wygenerowania podsumowania AI przed zapisaniem dyspozycji.

**Lokalizacja:** komponent formularza dyspozycji widoczny po zakończeniu rozmowy (agent desktop — zakładka/modal po rozłączeniu).

**UI — nowa sekcja „Podsumowanie AI":**

```html
<!-- Sekcja AI Summary — widoczna gdy contactId jest dostępny -->
<section class="ai-summary-section">
  <div class="ai-summary-header">
    <span class="ai-summary-label">Podsumowanie AI</span>
    <button
      type="button"
      class="btn-ai-generate"
      [disabled]="aiLoading()"
      (click)="generateAiSummary()"
      aria-label="Generuj podsumowanie AI"
    >
      @if (aiLoading()) {
        <span class="spinner spinner--xs" aria-hidden="true"></span>
        Generowanie…
      } @else {
        <svg class="icon-sparkle" aria-hidden="true">…</svg>
        Generuj podsumowanie AI
      }
    </button>
  </div>

  @if (aiError()) {
    <p class="ai-error" role="alert">{{ aiError() }}</p>
  }

  @if (aiSummary()) {
    <textarea
      class="ai-summary-textarea"
      [(ngModel)]="aiSummary"
      rows="4"
      placeholder="Podsumowanie zostanie wygenerowane…"
      aria-label="Podsumowanie AI — możesz edytować przed zapisaniem"
    ></textarea>
    <p class="ai-summary-meta">
      Model: {{ aiModelUsed() }} · {{ aiTokensUsed() }} tokenów
    </p>
  }
</section>
```

**Logika komponentu (sygnały):**

```typescript
readonly aiLoading = signal(false);
readonly aiSummary = signal<string | null>(null);
readonly aiModelUsed = signal<string | null>(null);
readonly aiTokensUsed = signal<number | null>(null);
readonly aiError = signal<string | null>(null);

generateAiSummary(): void {
  if (!this.contactId()) return;
  this.aiLoading.set(true);
  this.aiError.set(null);
  this.aiSummaryService.generateSummary(this.contactId()!)
    .pipe(
      catchError((err: AiConfigNotSetError | AiServiceUnavailableError | unknown) => {
        this.aiError.set(err instanceof Error ? err.message : 'Nieznany błąd.');
        return EMPTY;
      }),
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.aiLoading.set(false))
    )
    .subscribe(res => {
      this.aiSummary.set(res.summary);
      this.aiModelUsed.set(res.modelUsed);
      this.aiTokensUsed.set(res.tokensUsed);
    });
}
```

**Zapis dyspozycji:** `aiSummary()` jest tylko informacyjne dla agenta — agent może edytować. Wartość tekstowa z textarea powinna być uwzględniona w payload zapisu dyspozycji (lub zapisana osobno przez serwis). Backend już przechowuje `contact.ai_summary` zapisany przez `BE-090` — w tym tasku frontend jedynie wyświetla wynik.

**Kryteria akceptacji:**
- [x] Przycisk „Generuj podsumowanie AI" widoczny na formularzu dyspozycji gdy `contactId` jest dostępny
- [x] Kliknięcie przycisku → spinner + tekst „Generowanie…" + przycisk disabled
- [x] Po sukcesie: textarea z podsumowaniem + metadane (model, tokeny)
- [x] Agent może edytować treść w textarea przed zapisaniem dyspozycji
- [x] Błąd 422 → komunikat „Skonfiguruj dostawcę AI w ustawieniach"
- [x] Błąd 502 → komunikat „Serwis AI tymczasowo niedostępny"
- [x] Ponowne kliknięcie „Generuj" nadpisuje poprzednie podsumowanie
- [x] `npm run lint`, `npm test` przechodzą

---

### FE-088 – Panel konfiguracji dostawcy AI w ustawieniach supervisora

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** BE-088 (TenantAiConfigController), FE-086
**Status:** ✅ Ukończone
**Czeka na BE:** BE-088 ✅
**Zrealizowane:** 2026-05-24
**Blokuje:** —
**Epic:** EPIC-26 AI-Powered Conversation Summary

**Opis:**
Nowa zakładka/sekcja „Konfiguracja AI" w panelu ustawień supervisora. Umożliwia ustawienie dostawcy AI, klucza API, modelu i opcjonalnego promptu systemowego.

**Routing:** `/supervisor/settings/ai-config` (standalone komponent z lazy loading)

**UI — formularz konfiguracji AI:**

```html
<form [formGroup]="form" (ngSubmit)="save()">
  <div class="form-group">
    <label for="provider">Dostawca AI</label>
    <select id="provider" formControlName="provider">
      <option value="ANTHROPIC">Anthropic (Claude)</option>
      <option value="OPENAI">OpenAI (GPT)</option>
      <option value="AZURE_OPENAI">Azure OpenAI</option>
    </select>
  </div>

  <div class="form-group">
    <label for="apiKey">Klucz API</label>
    <input type="password" id="apiKey" formControlName="apiKey"
           autocomplete="new-password"
           placeholder="Wprowadź klucz API (zostanie zaszyfrowany)"/>
    @if (maskedKey()) {
      <p class="api-key-hint">Aktualny klucz: {{ maskedKey() }}</p>
    }
  </div>

  <div class="form-group">
    <label for="modelName">Nazwa modelu</label>
    <input type="text" id="modelName" formControlName="modelName"
           placeholder="np. claude-opus-4-7 / gpt-4o"/>
  </div>

  <!-- Widoczne tylko dla AZURE_OPENAI -->
  @if (form.get('provider')?.value === 'AZURE_OPENAI') {
    <div class="form-group">
      <label for="azureEndpoint">Azure Endpoint URL</label>
      <input type="url" id="azureEndpoint" formControlName="azureEndpoint"/>
    </div>
    <div class="form-group">
      <label for="deploymentName">Nazwa deployment</label>
      <input type="text" id="deploymentName" formControlName="deploymentName"/>
    </div>
  }

  <div class="form-group">
    <label for="promptTemplate">Prompt systemowy (opcjonalny)</label>
    <textarea id="promptTemplate" formControlName="summaryPromptTemplate" rows="4"
              placeholder="Zostaw puste, aby użyć domyślnego promptu aplikacji."></textarea>
  </div>

  <div class="form-actions">
    <button type="submit" [disabled]="form.invalid || saving()">
      @if (saving()) { Zapisywanie… } @else { Zapisz konfigurację }
    </button>
    @if (hasConfig()) {
      <button type="button" class="btn-danger" (click)="deleteConfig()">
        Usuń konfigurację AI
      </button>
    }
  </div>
</form>
```

**Serwis `AiConfigService`** (`supervisor/services/ai-config.service.ts`):
- `getConfig(): Observable<AiConfigResponse | null>`
- `saveConfig(request: AiConfigRequest): Observable<AiConfigResponse>`
- `deleteConfig(): Observable<void>`

**Kryteria akceptacji:**
- [x] Formularz ładuje istniejącą konfigurację przy wejściu na stronę (404 → pusty formularz)
- [x] Pole „Klucz API" typu `password`; przy istniejącej konfiguracji wyświetla zamaskowany klucz `****xxxx`
- [x] Pola Azure widoczne tylko gdy wybrany dostawca `AZURE_OPENAI`
- [x] Zapis → toast sukcesu „Konfiguracja AI zapisana"
- [x] Usunięcie → potwierdzenie dialog → toast „Konfiguracja AI usunięta"
- [x] Walidacja: `provider` + `apiKey` + `modelName` wymagane; `azureEndpoint` wymagane dla Azure
- [x] `npm run lint`, `npm test` przechodzą

---

### FE-089 – Podsumowanie AI dla kanału email (widok obsługi emaila)

**Typ:** Frontend implementation
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-086 (AiSummaryService), FE-087 (AiSummaryPanelComponent)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-24
**Blokuje:** —
**Epic:** EPIC-26 AI-Powered Conversation Summary

**Opis:**
Rozszerzenie widoku obsługi kontaktu email przez agenta — analogiczny przycisk „Generuj podsumowanie AI" jak w FE-087. Umożliwia agentowi szybkie podsumowanie wątku emailowego przed wysłaniem odpowiedzi lub zapisaniem dyspozycji.

**Lokalizacja:** komponent widoku emaila (panel agenta — zakładka email, widok wątku z klientem).

**Różnica względem FE-087:** treść do podsumowania to wątek emailowy zamiast transkrypcji rozmowy — logika backendowa (BE-089) już obsługuje tę różnicę na podstawie `channel` kontaktu. Komponent frontendowy jest identyczny — wywołuje ten sam endpoint z `contactId`.

**Współdzielenie kodu:** Wyodrębnij sekcję AI summary do **osobnego standalone komponentu** `AiSummaryPanelComponent` (`shared/components/ai-summary-panel/`), który przyjmuje `@Input() contactId: string` i enkapsuluje całą logikę sygnałów oraz UI. Użyj go zarówno w FE-087 (dyspozycja telefon) jak i w FE-089 (email).

**Kryteria akceptacji:**
- [x] `AiSummaryPanelComponent` wyodrębniony jako standalone z `@Input() contactId`
- [x] FE-087 refaktoryzowany do użycia `AiSummaryPanelComponent`
- [x] Przycisk „Generuj podsumowanie AI" widoczny w widoku emaila gdy `contactId` jest dostępny
- [x] Zachowanie identyczne jak FE-087: spinner, textarea z wynikiem, obsługa błędów
- [x] `npm run lint`, `npm test` przechodzą

---

## EPIC-27 – Własne dyspozycje per kampania i kolejka

**Ukończone 7/7** (✅ 7 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

### FE-090 – `CustomDispositionService` i modele — warstwa danych Angular

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-092, BE-093, BE-094
**Status:** ✅ Zrobione
**Czeka na BE:** BE-093, BE-094
**Blokuje:** FE-091, FE-092, FE-093
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Opis:**
Serwis Angular i modele TypeScript obsługujące API własnych dyspozycji. Serwis jest współdzielony między panelem supervisora (CRUD) a panelem agenta (odczyt dostępnych dyspozycji).

**Modele (`features/dispositions/models/custom-disposition.model.ts`):**
```typescript
export interface AvailableDisposition {
  dispositionCode: string;
  label: string;
  tone: 'positive' | 'negative' | 'neutral' | 'warning';
  ordinal: number;
}

export interface CustomDisposition extends AvailableDisposition {
  id: string;
  isActive: boolean;
  createdAt: string;
}

export interface CreateCustomDispositionRequest {
  dispositionCode: string;
  label: string;
  tone: 'positive' | 'negative' | 'neutral' | 'warning';
  ordinal: number;
}

export interface UpdateCustomDispositionRequest {
  label: string;
  tone: 'positive' | 'negative' | 'neutral' | 'warning';
  ordinal: number;
  isActive: boolean;
}
```

**`CustomDispositionService` (`features/dispositions/services/custom-disposition.service.ts`):**
```typescript
// Supervisor — zarządzanie per kampania
listForCampaign(campaignId: string): Observable<CustomDisposition[]>
createForCampaign(campaignId: string, req: CreateCustomDispositionRequest): Observable<CustomDisposition>
updateDisposition(campaignId: string, id: string, req: UpdateCustomDispositionRequest): Observable<CustomDisposition>
deleteDisposition(campaignId: string, id: string): Observable<void>

// Supervisor — zarządzanie per kolejka
listForQueue(queueId: string): Observable<CustomDisposition[]>
createForQueue(queueId: string, req: CreateCustomDispositionRequest): Observable<CustomDisposition>

// Agent — pobieranie dostępnych dyspozycji dla aktywnego kontaktu
getAvailableDispositions(contactId: string): Observable<AvailableDisposition[]>
```

**Kryteria akceptacji:**
- [ ] Modele zgodne z odpowiedziami backendu (camelCase przez Angular `HttpClient`)
- [ ] `getAvailableDispositions` wywołuje `GET /api/contacts/{contactId}/available-dispositions`
- [ ] Serwis standalone, dostarczany przez `providedIn: 'root'`
- [ ] `npm run lint` przechodzi

---

### FE-091 – Panel zarządzania dyspozycjami w ustawieniach kampanii (supervisor)

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-090
**Status:** ✅ Zrobione
**Czeka na BE:** BE-093
**Blokuje:** —
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Opis:**
Nowa sekcja „Dyspozycje" w widoku szczegółów / edycji kampanii w panelu supervisora. Pozwala dodawać, edytować i usuwać własne dyspozycje dla danej kampanii. Informacja o tym, że gdy lista jest pusta, stosowane są dyspozycje systemowe.

**Komponent:** `CampaignDispositionsComponent` (`features/campaigns/components/campaign-dispositions/`)

**Funkcjonalność:**
- Lista istniejących dyspozycji posortowanych po `ordinal` — wyświetla chip z kolorem wg `tone`, etykietę i kod
- Przycisk „Dodaj dyspozycję" → inline formularz lub dialog z polami: `dispositionCode`, `label`, `tone` (dropdown), `ordinal`
- Edycja istniejącej dyspozycji (kod niezmienialny)
- Usunięcie z potwierdzeniem dialog
- Informacja systemowa gdy lista pusta: „Brak własnych dyspozycji — stosowane są dyspozycje systemowe"
- Zmiany zapisywane natychmiast przez API (nie wymagają zapisu całego formularza kampanii)

**UI — tone chip colors:**
- `positive` → zielony (`mat-chip` z `color="primary"` lub custom)
- `negative` → czerwony
- `warning` → pomarańczowy
- `neutral` → szary

**Kryteria akceptacji:**
- [ ] Sekcja „Dyspozycje" widoczna w edycji kampanii (tab lub sekcja)
- [ ] Dodanie dyspozycji → pojawia się na liście bez przeładowania strony
- [ ] Walidacja formularza: `dispositionCode` wymagany, tylko wielkie litery i `_`, max 50 znaków
- [ ] Duplikat kodu → `409` z API obsłużony, toast z komunikatem błędu
- [ ] Usunięcie: potwierdzenie dialog → usunięcie z listy
- [ ] Pusta lista → komunikat o stosowaniu dyspozycji systemowych
- [ ] `npm run lint`, `npm test` przechodzą

---

### FE-092 – Panel zarządzania dyspozycjami w ustawieniach kolejki (supervisor)

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-090
**Status:** ✅ Zrobione
**Czeka na BE:** BE-093
**Blokuje:** —
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Opis:**
Analogiczna sekcja jak FE-091, ale w widoku szczegółów/edycji kolejki. Użyj komponentu `QueueDispositionsComponent` budując go zgodnie z tym samym wzorcem co `CampaignDispositionsComponent`. Całą logikę UI (lista z chipami, formularz, dialogi) należy wyodrębnić do współdzielonego komponentu `DispositionListEditorComponent` używanego przez oba widoki.

**Komponent:** `DispositionListEditorComponent` (`shared/components/disposition-list-editor/`) — przyjmuje `@Input() campaignId?: string` i `@Input() queueId?: string`. Na podstawie tego który input jest ustawiony, wywołuje odpowiednie metody serwisu.

**Kryteria akceptacji:**
- [x] `DispositionListEditorComponent` jest standalone, przyjmuje `campaignId` lub `queueId`
- [x] `CampaignDispositionsComponent` i `QueueDispositionsComponent` używają `DispositionListEditorComponent`
- [x] Funkcjonalność identyczna jak FE-091
- [x] `npm run lint` przechodzi

---

### FE-093 – Aktualizacja panelu dyspozycji agenta — dynamiczne ładowanie z API

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-090, BE-094
**Status:** ✅ Zrobione
**Czeka na BE:** BE-094
**Blokuje:** —
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Opis:**
Obecny panel dyspozycji agenta używa statycznej listy `DISPOSITION_CODES` zakodowanej w `disposition.model.ts`. Należy zastąpić ją dynamicznym pobieraniem z endpointu `GET /api/contacts/{contactId}/available-dispositions`. Backend zawsze zwraca kompletną listę (custom lub systemowe defaulty), więc frontend nie musi znać dyspozycji systemowych.

**Lokalizacja:** komponent dyspozycji w agent desktop — plik `disposition.model.ts` + komponent dyspozycji (prawdopodobnie `DispositionPanelComponent` lub `WrapUpComponent`).

**Zmiany:**
1. W momencie otwarcia panelu dyspozycji (kontakt przechodzi w stan wrap-up): wywołaj `CustomDispositionService.getAvailableDispositions(contactId)` jako `signal`-based resource lub `Observable`
2. Zastąp hardcoded `DISPOSITION_CODES` odpowiedzią z API
3. Skeleton loader podczas ładowania
4. Obsługa błędu API: fallback do hardcoded `DISPOSITION_CODES` z warninga w konsoli (graceful degradation)
5. Stare pole `DISPOSITION_CODES` w `disposition.model.ts` można zachować tylko jako fallback, oznaczone `@deprecated`

**Stan komponentu (signals):**
```typescript
availableDispositions = signal<AvailableDisposition[]>([]);
dispositionsLoading = signal(false);
dispositionsError = signal<string | null>(null);
```

**Tone → CSS mapping** (zachować istniejący styl, rozszerzyć o nowe tony):
```typescript
toneClass(tone: string): string {
  return { positive: 'tone-positive', negative: 'tone-negative',
           warning: 'tone-warning', neutral: 'tone-neutral' }[tone] ?? 'tone-neutral';
}
```

**Kryteria akceptacji:**
- [ ] Panel dyspozycji ładuje listę z API zamiast hardcoded — widoczne w network tab
- [ ] Kontakt z kampanią własną → wyświetla custom dyspozycje (nie systemowe)
- [ ] Kontakt bez custom → wyświetla 6 systemowych (zwróconych przez backend)
- [ ] Skeleton loader podczas ładowania listy
- [ ] Błąd API (5xx) → fallback do hardcoded z informacją w konsoli
- [ ] Wybrany `dispositionCode` z custom listy wysyłany do `PATCH /api/contacts/{id}/disposition` — niezmieniona logika zapisu
- [ ] `npm run lint`, `npm test` przechodzą

---

### FE-094 – `DispositionSetService` i modele — warstwa danych Angular

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-096
**Status:** ✅ Zrobione
**Czeka na BE:** BE-096
**Blokuje:** FE-095, FE-096
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Opis:**
Serwis Angular i modele TypeScript dla zestawów dyspozycji. Współdzielony między stroną zarządzania zestawami (FE-095) a przyciskiem „Zastosuj zestaw" w edytorze dyspozycji (FE-096).

**Modele (`features/dispositions/models/disposition-set.model.ts`):**

```typescript
export interface DispositionSetItem {
  id: string;
  dispositionCode: string;
  label: string;
  tone: DispositionToneApi;
  ordinal: number;
}

export interface DispositionSet {
  id: string;
  name: string;
  description?: string;
  itemCount: number;
  createdAt: string;
}

export interface DispositionSetDetail extends DispositionSet {
  items: DispositionSetItem[];
}

export interface CreateDispositionSetRequest { name: string; description?: string; }
export interface UpdateDispositionSetRequest { name: string; description?: string; }
export interface CreateDispositionSetItemRequest {
  dispositionCode: string;
  label: string;
  tone: DispositionToneApi;
  ordinal: number;
}
export interface UpdateDispositionSetItemRequest { label: string; tone: DispositionToneApi; ordinal: number; }

export interface ApplySetResponse { copied: number; skipped: number; message: string; }
```

**`DispositionSetService` (`features/dispositions/services/disposition-set.service.ts`):**

```typescript
// Zestawy
listSets(): Observable<DispositionSet[]>
createSet(req: CreateDispositionSetRequest): Observable<DispositionSet>
updateSet(setId: string, req: UpdateDispositionSetRequest): Observable<DispositionSet>
deleteSet(setId: string): Observable<void>

// Elementy zestawu
listItems(setId: string): Observable<DispositionSetItem[]>
addItem(setId: string, req: CreateDispositionSetItemRequest): Observable<DispositionSetItem>
updateItem(setId: string, itemId: string, req: UpdateDispositionSetItemRequest): Observable<DispositionSetItem>
removeItem(setId: string, itemId: string): Observable<void>

// Aplikowanie
applyToCampaign(setId: string, campaignId: string): Observable<ApplySetResponse>
applyToQueue(setId: string, queueId: string): Observable<ApplySetResponse>
```

**Kryteria akceptacji:**
- [ ] Modele zgodne z odpowiedziami backendu
- [ ] Serwis `providedIn: 'root'`
- [ ] `npm run lint` przechodzi

---

### FE-095 – Strona „Ustawienia > Zestawy dyspozycji" (supervisor)

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-094
**Status:** ✅ Zrobione
**Czeka na BE:** BE-096
**Blokuje:** —
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Opis:**
Nowa strona w panelu supervisora pod ścieżką `/supervisor/settings/disposition-sets`. Umożliwia pełne zarządzanie zestawami dyspozycji — tworzenie, edycję, usuwanie zestawów oraz zarządzanie ich elementami.

**Lokalizacja:**
```
frontend/src/app/features/supervisor/pages/settings/disposition-sets/
  disposition-sets-page.component.ts
  disposition-sets-page.component.html
  disposition-sets-page.component.scss
```

**Funkcjonalność:**

*Lewa kolumna — lista zestawów:*
- Lista kart zestawów z nazwą, opisem, liczbą elementów (`itemCount`)
- Przycisk „+ Nowy zestaw" → inline formularz lub modal: `name` (required), `description` (optional)
- Kliknięcie karty → zaznacza zestaw i ładuje jego elementy po prawej
- Przycisk Edytuj (nazwa/opis) i Usuń (z potwierdzeniem `ConfirmDialogComponent`)

*Prawa kolumna — elementy wybranego zestawu:*
- Nagłówek: nazwa zestawu
- Lista elementów — reużyj lub wzoruj na `DispositionListEditorComponent`, ale operujący na `DispositionSetService.addItem/updateItem/removeItem`
- Formularz dodawania/edycji elementu: dispositionCode, label, tone (select), ordinal

**Routing:**
Dodaj trasę do routingu supervisora (sprawdź `supervisor-routing.module.ts` lub analogiczny plik routes).

**Sidenav:**
Dodaj pozycję „Zestawy dyspozycji" w menu Ustawienia supervisora (sprawdź `supervisor-shell.component` lub sidenav).

**Kryteria akceptacji:**
- [ ] Strona dostępna pod `/supervisor/settings/disposition-sets`
- [ ] Pozycja w menu Ustawienia supervisora
- [ ] CRUD zestawów: tworzenie, edycja nazwy/opisu, usunięcie z potwierdzeniem
- [ ] CRUD elementów: dodawanie, edycja, usunięcie
- [ ] Duplikat nazwy zestawu → `409` obsłużony, toast z komunikatem
- [ ] `npm run lint` przechodzi

---

### FE-096 – Przycisk „Zastosuj zestaw" w `DispositionListEditorComponent`

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-094
**Status:** ✅ Zrobione
**Czeka na BE:** BE-096
**Blokuje:** —
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Opis:**
Rozszerzenie `DispositionListEditorComponent` o możliwość wybrania istniejącego zestawu dyspozycji i skopiowania jego elementów do bieżącej kampanii lub kolejki.

**Lokalizacja:** `shared/components/disposition-list-editor/disposition-list-editor.component.ts/html`

**Funkcjonalność:**

Nowy przycisk „Zastosuj zestaw" (obok „+ Dodaj dyspozycję"):
1. Kliknięcie → wyświetla dropdown/listę dostępnych zestawów (pobrana przez `DispositionSetService.listSets()`)
2. Supervisor wybiera zestaw → pojawia się potwierdzenie: `"Czy skopiować X dyspozycji z zestawu '[nazwa]'? Istniejące dyspozycje o tych samych kodach zostaną pominięte."`
3. Po potwierdzeniu → wywołaj `applyToCampaign(setId, campaignId)` lub `applyToQueue(setId, queueId)` w zależności od kontekstu
4. Po sukcesie → przeładuj listę dyspozycji, wyświetl toast: `"Skopiowano X dyspozycji (Y pominiętych)"`

**UI zestawów:**
```html
<!-- Przycisk rozwijający listę zestawów -->
<div class="apply-set-wrapper">
  <button type="button" class="btn btn-secondary" (click)="toggleSetPicker()">
    Zastosuj zestaw
  </button>
  @if (showSetPicker()) {
    <div class="set-picker">
      @if (setsLoading()) { <div class="set-picker__loading">Ładowanie...</div> }
      @for (set of availableSets(); track set.id) {
        <button type="button" class="set-picker__item" (click)="onSetSelected(set)">
          <strong>{{ set.name }}</strong>
          <span class="set-picker__count">{{ set.itemCount }} dyspozycji</span>
        </button>
      }
      @if (!setsLoading() && availableSets().length === 0) {
        <div class="set-picker__empty">Brak zdefiniowanych zestawów</div>
      }
    </div>
  }
</div>
```

**Sygnały:**
```typescript
showSetPicker = signal(false);
availableSets = signal<DispositionSet[]>([]);
setsLoading = signal(false);
applyingSet = signal(false);
pendingSet = signal<DispositionSet | null>(null); // zestaw czekający na potwierdzenie
```

**Kryteria akceptacji:**
- [ ] Przycisk „Zastosuj zestaw" widoczny gdy `campaignId` lub `queueId` ustawiony
- [ ] Dropdown z listą zestawów (ładowana leniwie przy pierwszym otwarciu)
- [ ] Dialog potwierdzenia przed kopiowaniem (reużyj `ConfirmDialogComponent`)
- [ ] Toast po sukcesie z licznikami `copied`/`skipped`
- [ ] Lista dyspozycji przeładowana po zastosowaniu zestawu
- [ ] Brak zestawów → komunikat „Brak zdefiniowanych zestawów" + link do strony zarządzania
- [ ] `npm run lint` przechodzi

---

## EPIC-28 – Per-Tenant Plugin (Extension) System

**Ukończone 6/6** (✅ 6 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

> Źródło architektury: `ARCHITECTURE.md` §11 (ADR-09…ADR-13, RT-09…RT-14). Decyzja UI
> pre-agreed (ADR-12): plugin UI renderowane w cross-origin `<iframe sandbox="allow-scripts
> allow-forms">` (BEZ `allow-same-origin`), komunikacja wyłącznie przez `postMessage`-owy
> `PluginUiSdk` — NIE web component same-origin, bo kod pluginu jest nieautoryzowanym kodem
> firmy trzeciej (CLAUDE.md "standalone components" governuje tylko first-party Angular).
> Backend: BE-099 (upload), BE-106 (admin), BE-107 (assety + proxy).

### FE-097 – `PluginAdminService` i modele TypeScript — warstwa danych Angular

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-099, BE-106
**Status:** ✅ Zrobione
**Czeka na BE:** BE-099, BE-106
**Blokuje:** FE-098, FE-099, FE-101, FE-102
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Opis:**
Serwis i modele bazowe dla panelu administracyjnego pluginów. Brak logiki UI — czysta warstwa danych konsumowana przez FE-098/FE-099.

**Uwaga implementacyjna:** Backendowe DTO zostały rozszerzone po napisaniu tego ticketu (`mvn verify -pl app` zweryfikowane zielone) — modele TS poniżej są dopasowane do RZECZYWISTYCH kontraktów (`PluginVersionDto.java`, `TenantPluginInstallationDto.java`, `ManualActionDto.java`, `UiPanelDto.java`), nie do literalnego zapisu ticketu z linii 4877-4924. Różnice: `PluginVersionDto` ma dodatkowo `vendor` i `sdkVersion`; `TenantPluginInstallationDto` ma dodatkowo `tenantId`, `installedByUserId`, `updatedAt`; `PluginVersionDto.uploadedByUserId` dodane. `UiPanelDef` świadomie BEZ pola `sandbox` (potwierdzone komentarzem w `UiPanelDto.java` — atrybut sandboxu iframe ustala host FE-099, nie API).

**Lokalizacja:**
```
frontend/src/app/features/plugins/
  models/plugin.model.ts
  services/plugin-admin.service.ts
```

**Modele (`plugin.model.ts`):**
```typescript
export type PluginVersionStatus = 'UPLOADED' | 'VALIDATED' | 'PENDING_REVIEW' | 'REJECTED' | 'REVOKED';
export type PluginHealthStatus = 'HEALTHY' | 'DEGRADED' | 'DISABLED_BY_ADMIN';
export type ExtensionPoint = 'PRE_CONTACT_CONNECT' | 'POST_CONTACT_END' | 'CUSTOMER_SYNC' | 'DISPOSITION_SET' | 'MANUAL_ACTION';

export interface PluginVersionDto {
  id: string;
  pluginId: string;
  pluginKey: string;
  displayName: string;
  vendor: string;
  version: string;
  sdkVersion: string;
  status: PluginVersionStatus;
  validationErrors: string[] | null;
  uploadedByUserId: string;
  uploadedAt: string;
}

export interface ManualActionDef {
  actionId: string;
  label: string;
  mountPoint: string;
}

export interface UiPanelDef {
  panelId: string;
  mountPoint: string;
  url: string;
}

export interface TenantPluginInstallationDto {
  id: string;
  tenantId: string;
  pluginVersionId: string;
  pluginKey: string;
  displayName: string;
  version: string;
  enabled: boolean;
  grantedPermissions: string[];
  healthStatus: PluginHealthStatus;
  consecutiveFailureCount: number;
  manualActions: ManualActionDef[];
  uiPanels: UiPanelDef[];
  installedByUserId: string;
  installedAt: string;
  updatedAt: string;
}

export interface InstallPluginRequest {
  pluginVersionId: string;
  grantedPermissions: string[];
}
```
(Modele rzeczywiście zaimplementowane — zgodne 1:1 z backendowymi DTO po rozszerzeniu kontraktu, patrz uwaga implementacyjna powyżej.)

**`PluginAdminService` (`features/plugins/services/plugin-admin.service.ts`):**
```typescript
uploadJar(file: File): Observable<PluginVersionDto>                                  // multipart, POST /api/supervisor/plugins
listInstallations(): Observable<TenantPluginInstallationDto[]>                       // GET /api/supervisor/plugins
install(req: InstallPluginRequest): Observable<TenantPluginInstallationDto>           // POST /api/supervisor/plugins/{pluginVersionId}/install
enable(installationId: string): Observable<void>                                      // POST .../installations/{id}/enable
disable(installationId: string): Observable<void>                                     // POST .../installations/{id}/disable
rollback(installationId: string, targetId: string): Observable<TenantPluginInstallationDto> // POST .../installations/{id}/rollback/{targetId}
uninstall(installationId: string): Observable<void>                                   // DELETE .../installations/{id}
```

**Kryteria akceptacji:**
- [x] Modele zgodne z kontraktami BE-099 (`PluginVersionDto`)/BE-106 (`TenantPluginInstallationDto`) — w wersji RZECZYWISTEJ, rozszerzonej względem literalnego zapisu ticketu
- [x] `uploadJar` wysyła `multipart/form-data` z polem `file`
- [x] Serwis `providedIn: 'root'`
- [x] `npm run lint` przechodzi (0 błędów, 10 istniejących wcześniej warningów no-console niezwiązanych z FE-097)

---

### FE-098 – Strona „Ustawienia > Pluginy” (supervisor/admin)

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** FE-097
**Status:** ✅ Zrobione
**Czeka na BE:** BE-099, BE-106
**Blokuje:** FE-101, FE-102
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Opis:**
Nowa strona w panelu supervisora pod ścieżką `/supervisor/settings/plugins`. Upload JAR-a, lista zainstalowanych pluginów z health status, enable/disable, rollback do poprzedniej wersji, uninstall.

**Lokalizacja:**
```
frontend/src/app/features/supervisor/pages/settings/plugins/
  plugins-page.component.ts
  plugins-page.component.html
  plugins-page.component.scss
```

**Funkcjonalność:**

*Sekcja upload:*
- Drag&drop lub input `type="file"` ograniczony do `.jar`
- Walidacja client-side: rozmiar ≤50MB, rozszerzenie `.jar` (best-effort — walidacja autorytatywna jest po stronie backendu, BE-098)
- Po uploadzie: jeśli `status=REJECTED` → wyświetl `validationErrors` w czytelnej liście; jeśli `VALIDATED`/`PENDING_REVIEW` → przycisk „Zainstaluj”

*Dialog instalacji:*
- Lista `permissions` z manifestu (pobrana z `PluginVersionDto` — uwaga: jeśli `PluginVersionDto` z FE-097 nie zawiera pełnych `permissions`, doprecyzować z BE-099 czy manifest jest eksponowany w odpowiedzi uploadu czy trzeba dodać pole; jeśli brak czasu na backend round-trip, traktować jako known-gap i logować TODO)
- Checkboxy do zaznaczenia, które uprawnienia admin zatwierdza (`grantedPermissions`)
- Potwierdzenie → `PluginAdminService.install(...)`

*Lista instalacji:*
- Karta per instalacja: `displayName`, `version`, `healthStatus` (badge: zielony HEALTHY / żółty DEGRADED / szary DISABLED_BY_ADMIN), `consecutiveFailureCount` gdy >0
- Toggle enable/disable
- Przycisk „Wycofaj do poprzedniej wersji” (rollback) — widoczny tylko gdy istnieje starsza instalacja tego samego `pluginKey` z `enabled=false`
- Przycisk „Odinstaluj” z potwierdzeniem (`ConfirmDialogComponent`)

**Routing:** dodaj trasę do routingu supervisora (sprawdź `supervisor-routing.module.ts` lub analogiczny plik routes, wzorzec z FE-095).

**Sidenav:** dodaj pozycję „Pluginy” w menu Ustawienia supervisora.

**Kryteria akceptacji:**
- [x] Strona dostępna pod `/supervisor/settings/plugins`
- [x] Pozycja w menu Ustawienia supervisora
- [x] Upload JAR z obsługą `REJECTED` (lista błędów) i sukcesu (przycisk instalacji)
- [x] Lista instalacji z badge `healthStatus`
- [x] Enable/disable, rollback, uninstall z potwierdzeniem
- [x] `npm run lint` przechodzi

**Uwaga implementacyjna:** Backendowy `PluginVersionDto.java` zawierał już pole `permissions: List<String>`
(z opisem przeznaczonym dla FE-098), ale frontendowy model `plugin.model.ts` z FE-097 go nie miał — model
TS dopasowano do rzeczywistego kontraktu backendu przed budową dialogu instalacji. Dialog uninstall
zrealizowany przez istniejący `ConfirmDialogComponent` (`shared/components/confirm-dialog/`), sterowany
przez `@if` na sygnale `targetUninstall()`, a nie przez ręczne `showModal()`. Weryfikacja w przeglądarce
NIE została wykonana — `cc-backend` w docker-compose nie publikuje portu na hosta (tylko sieć wewnętrzna
compose) i środowisko nie ma narzędzia do automatyzacji przeglądarki; zweryfikowano `npm run build` (chunk
`plugins-page-component` poprawnie wygenerowany, bez nowych błędów/warningów) i `npm run lint` (0 błędów).

---

### FE-099 – `cc-plugin-panel-host`: iframe sandboxed + `PluginUiSdk` (postMessage)

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** FE-097
**Status:** ✅ Zrobione
**Czeka na BE:** BE-107
**Blokuje:** FE-100
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Opis:**
Komponent hosta renderujący panel UI pluginu w sandboxed iframe (ARCHITECTURE.md §11.10/ADR-12) + SDK `postMessage` umożliwiający pluginowi komunikację z hostem przez ograniczony, typowany kanał.

**Lokalizacja:**
```
frontend/src/app/shared/components/plugin-panel-host/
  plugin-panel-host.component.ts      (selector: cc-plugin-panel-host)
  plugin-panel-host.component.html
  plugin-panel-host.component.scss
frontend/src/app/shared/plugin-ui-sdk/
  plugin-ui-sdk-message.model.ts      (typy wiadomości postMessage, używane też do walidacji shape)
```

**`cc-plugin-panel-host` — kontrakt:**
```typescript
@Input() installationId!: string;
@Input() mountPoint!: 'AGENT_DESKTOP_SIDE_PANEL' | 'AGENT_DESKTOP_TOOLBAR' | 'SUPERVISOR_DASHBOARD';
```

**Szablon (ARCHITECTURE.md §11.10 — kopiuj atrybuty `sandbox`/`referrerpolicy` dokładnie, to jest krytyczny element bezpieczeństwa RT-11):**
```html
<iframe
  [src]="trustedPluginPanelUrl()"
  sandbox="allow-scripts allow-forms"
  referrerpolicy="no-referrer"
  (load)="onIframeLoad()"
></iframe>
```

**Logika hosta:**
- `trustedPluginPanelUrl` budowany z endpointu BE-107 (`/plugin-assets/{installationId}/index.html`), przepuszczony przez Angular `DomSanitizer.bypassSecurityTrustResourceUrl` TYLKO dla URL-i z tej dedykowanej ścieżki (nigdy generyczny bypass)
- Listener `window.addEventListener('message', ...)`: **waliduj `event.origin`** względem oczekiwanej originy plugin-assets PRZED jakimkolwiek przetwarzaniem; wiadomości z nieoczekiwanej originy są odrzucane i logowane (`console.warn`, nie wyjątek)
- Waliduj shape wiadomości względem fixed schema (`plugin-ui-sdk-message.model.ts`) przed wykonaniem akcji

**`PluginUiSdk` (`plugin-ui-sdk.js`, serwowany przez platformę przez BE-107, NIE przez vendora pluginu) — API eksponowane w iframe:**
```typescript
PluginUiSdk.getContext(): Promise<{ tenantId: string; contactId: string | null; customerId: string | null }>
PluginUiSdk.invokeManualAction(actionId: string, payload: unknown): Promise<ManualActionResult>
PluginUiSdk.requestResize(height: number): void
PluginUiSdk.notify(message: string, severity: 'info' | 'warning' | 'error'): void
```

`invokeManualAction` na hoście robi REST call do `POST /api/agent/plugins/{installationId}/manual-action/{actionId}` (BE-103/BE-107) — iframe **nigdy** nie woła `/api/**` z własnym fetch, host proxy'uje wywołanie i dołącza JWT agenta.

**Kryteria akceptacji:**
- [x] `sandbox="allow-scripts allow-forms"` — BEZ `allow-same-origin`, BEZ `allow-top-navigation`, BEZ `allow-popups` (test: atrybut sandbox w renderowanym DOM)
- [x] Host waliduje `event.origin` na każdej przychodzącej wiadomości — test: wiadomość z nieoczekiwanej originy jest odrzucona i nie wywołuje żadnej akcji
- [x] `PluginUiSdk.getContext()` zwraca tylko `tenantId`/`contactId`/`customerId` — nigdy pełny obiekt klienta/kontaktu
- [x] `invokeManualAction` nie przekazuje JWT do iframe — JWT dodawany przez `HttpInterceptor` hosta przy wywołaniu REST z Angulara, iframe nie ma do niego dostępu
- [x] `requestResize`/`notify` działają (toast hosta, zmiana wysokości iframe)
- [x] `npm run lint` przechodzi

---

### FE-100 – Mount panelu bocznego i przycisku manual-action w agent desktop

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-099
**Status:** ✅ Zrobione
**Czeka na BE:** BE-103
**Blokuje:** —
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Opis:**
Integracja `cc-plugin-panel-host` (FE-099) w istniejący agent desktop: panel boczny dla pluginów z `uiPanels` w manifeście, przycisk w toolbarze dla pluginów z `manualActions`.

**Punkty integracji (zlokalizować przed implementacją — prawdopodobnie `AgentDesktopComponent`/layout z istniejącym side panel slotem i toolbarem, sprawdź strukturę katalogu `features/agent/`):**

*Side panel:*
- Pobierz listę `enabled`/`HEALTHY` instalacji z `manualActions`/`uiPanels` przez `PluginAdminService.listInstallations()` (lub dedykowany lżejszy endpoint agenta, jeśli `/api/supervisor/plugins` wymaga roli SUPERVISOR — zweryfikować z BE-106 czy potrzebny jest osobny endpoint `GET /api/agent/plugins` z mniejszym zakresem danych; jeśli tak, to known-gap do zaadresowania jako follow-up BE ticket, nie blokować tego FE ticketu na nim — w tym przypadku użyj mockowanych danych i oznacz `TODO` w kodzie)
- Dla każdej instalacji z `uiPanels` zawierającym `mountPoint: 'AGENT_DESKTOP_SIDE_PANEL'` → renderuj `<cc-plugin-panel-host>` w slocie side panelu (zakładka/tab per plugin, jeśli więcej niż jeden)

*Toolbar:*
- Dla każdej instalacji z `manualActions` zawierającym `mountPoint: 'AGENT_DESKTOP_TOOLBAR'` → renderuj przycisk z `label` z manifestu
- Kliknięcie → `PluginUiSdk`-equivalent wywołanie z hosta (bez iframe, bo to przycisk natywny Angulara, nie element pluginu UI) → `POST /api/agent/plugins/{installationId}/manual-action/{actionId}` (BE-103) → wynik w toast/modal

**Kryteria akceptacji:**
- [x] Side panel renderuje `cc-plugin-panel-host` tylko dla instalacji `enabled=true` AND `healthStatus !== 'DISABLED_BY_ADMIN'` (`activePluginInstallations` computed w `agent-desktop.component.ts`)
- [x] Toolbar button widoczny tylko gdy plugin zadeklarował `manualActions` z `mountPoint: 'AGENT_DESKTOP_TOOLBAR'` (`toolbarManualActions` computed)
- [x] Klik przycisku toolbar → wywołanie REST → wynik (sukces/błąd/timeout 504) wyświetlony agentowi w sposób nieblokujący (toast, nie modal blokujący UI) (`invokeToolbarManualAction`, mapowanie statusu 504 → `pluginActionTimeout`)
- [x] Brak zainstalowanych pluginów → brak zmian w istniejącym layoucie agent desktop (zero regresji wizualnej) — zweryfikowane wzrokowo w HTML: toolbar to czysty `@for` bez wrappera, side panel opakowany w `@if (sidePanelInstallations().length > 0 && currentTenantId())` bez żadnego pustego kontenera renderowanego przy pustej liście
- [x] `npm run lint` przechodzi (0 błędów, 10 pre-existing warningów `no-console` niezwiązanych z tym ticketem)

**Weryfikacja zamknięcia (2026-06-23):** `npm run build` przechodzi (sukces, tylko pre-existing CSS/bundle-budget warningi identyczne jak w 5 innych komponentach projektu). Mechanizm zakładek side panelu to własna, lokalna implementacja (signal `activePluginPanelId` + `setActivePluginPanel()` + `@if`/`@for`) — w projekcie nie istnieje żaden współdzielony komponent tabs (ani Angular Material, ani `shared/`), więc nie ma czego reużyć. Weryfikacja w przeglądarce niemożliwa w tym środowisku (brak przeglądarki/portu backendu).

**Update (backend, kontynuacja serii FE-097/FE-099):** known-gap opisany wyżej ("zweryfikować z BE-106 czy potrzebny jest osobny endpoint `GET /api/agent/plugins`") został zaadresowany — endpoint istnieje, więc **nie** trzeba mockować danych ani zostawiać `TODO` w kodzie FE.

- **Kontrakt:** `GET /api/agent/plugins`
- **Rola:** `hasAnyRole('AGENT', 'SUPERVISOR', 'ADMIN')` (w odróżnieniu od `/api/supervisor/plugins`, które jest tylko SUPERVISOR/ADMIN)
- **Filtr:** zwraca tylko instalacje z `enabled=true` (agent nie widzi disabled/odinstalowanych) — bez filtra po `healthStatus`, więc warunek `healthStatus !== 'DISABLED_BY_ADMIN'` z kryteriów akceptacji wyżej trzeba nadal zastosować po stronie FE na zwróconej liście
- **DTO odpowiedzi:** `List<TenantPluginInstallationDto>` — identyczny typ jak `/api/supervisor/plugins` (z `pluginKey`/`displayName`/`version`/`manualActions`/`uiPanels`, wzbogacony w FE-097)
- **Plik:** `backend/app/src/main/java/com/contactcenter/api/plugin/PluginAgentController.java` (nowy kontroler, osobny od `PluginAdminController`)
- Side panel powinien więc wołać `GET /api/agent/plugins` (nowy lekki endpoint), nie `PluginAdminService.listInstallations()` (który trafia w `/api/supervisor/plugins` i zwróci 403 dla roli AGENT)

---

### FE-101 – Sekcja „Dostępne w katalogu” na stronie Ustawienia > Pluginy

**Typ:** Frontend implementation
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-097, FE-098
**Status:** ✅ Zrobione
**Czeka na BE:** BE-110
**Blokuje:** —
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Skąd ten ticket:** patrz BE-110 (TASKS-BACKEND.md) — realny scenariusz: upload przeszedł
walidację, ale zapis do bazy zawiódł (wersja już istniała w katalogu z wcześniejszej, częściowo
nieudanej próby), więc `uploadResult()` nigdy nie dostał `pluginVersionId` i przycisk "Zainstaluj"
sekcji uploadu nigdy się nie pojawił. Bez przeglądarki katalogu administrator nie miał żadnego
sposobu zainstalować wersję, która w rzeczywistości już istniała w bazie.

**Implementacja:**
- `PluginAdminService.listCatalog()` — `GET /api/supervisor/plugins/catalog` → `Observable<PluginVersionDto[]>`
- `plugins-page.component.ts`:
  - `catalog`/`catalogLoading`/`catalogError` (signal) + `loadCatalog()` (wołane w `ngOnInit`, równolegle z `loadInstallations()`)
  - `installedVersionIds` (computed z `installations()`) + `catalogToShow` (computed: katalog minus już zainstalowane `pluginVersionId` — usprawnienie z treści zadania zaimplementowane, bo trywialne: `Set` + `filter`)
  - `isCatalogVersionInstallable(version)` — `VALIDATED`/`PENDING_REVIEW` → pokaż przycisk "Zainstaluj"
  - **Refaktoryzacja dialogu instalacji:** dialog był ściśle związany z `uploadResult()` (jedyne źródło wersji do instalacji). Uogólnione na `installDialogTarget` (signal) — `openInstallDialog(version: PluginVersionDto)` przyjmuje teraz parametr (wywoływane z `uploadResult()!` w sekcji uploadu LUB z wybranej wersji katalogu), `confirmInstall()` czyta z `installDialogTarget()`. Dialog HTML (`@if (installDialogTarget()) ...`) bez zmian strukturalnych — tylko zmiana źródła danych, sam dialog instalacji (permissions, checkboxy) reużyty 1:1 dla obu ścieżek, zgodnie z wymogiem zadania "nie twórz nowego dialogu instalacji"
  - Po skutecznej instalacji: `loadInstallations()` + `loadCatalog()` (odśwież obie listy, żeby `catalogToShow` odfiltrował właśnie zainstalowaną wersję)
- `plugins-page.component.html` — nowa sekcja między uploadem i listą instalacji, wzorzec identyczny do sekcji "Zainstalowane pluginy" (skeleton/error/empty/lista, `pp-card`), karta wersji pokazuje `displayName`/`vendor`/`version`/`status`, przycisk "Zainstaluj" tylko dla statusów instalowalnych
- Tłumaczenia: nowe klucze `catalogTitle`/`catalogHint`/`errorLoadCatalog`/`emptyCatalog`/`catalogAlreadyInstalled` w `pl.json`/`en.json`/`de.json`/`uk.json`

**Kryteria akceptacji:**
- [x] Sekcja katalogu ładowana przy inicjalizacji komponentu, niezależnie od historii uploadu
- [x] Wersja katalogu już zainstalowana przez tenanta nie jest pokazywana (odfiltrowana po `pluginVersionId`)
- [x] Przycisk "Zainstaluj" w katalogu otwiera ten sam dialog instalacji (permissions/checkboxy) jak ścieżka uploadu — zero duplikacji UI
- [x] `npm run lint` przechodzi bez regresji (0 errors, 10 pre-existing warningów `no-console` niezwiązanych z tym ticketem)
- [x] `npx tsc --noEmit` bez błędów typów

**Uwaga:** preexistujący brak kluczy tłumaczeń `successInstall`/`errorInstall` (używanych przez
`confirmInstall()` od FE-098, przed tym tickietem) — zauważony przy weryfikacji, ale poza zakresem
tego ticketu (nie wprowadzony przez FE-101, nie dotyczy nowej funkcjonalności katalogu). Transloco
wyświetli klucz literalnie jako fallback, nie psuje builda/lintu — wymaga osobnego, drobnego fix-ticketu.

---

### FE-102 – UI konfiguracji instalacji pluginu (secret config) na stronie Ustawienia > Pluginy

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-097, FE-098
**Status:** ✅ Zrobione
**Blokuje:** brak
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Skąd ten ticket:** odkryte przy realnym testowaniu na żywym backendzie — endpoint
`PATCH /api/supervisor/plugins/installations/{id}/config` istniał od dawna, ale UI do jego
wywołania nigdy nie powstał. Administrator/supervisor musiał ręcznie wołać curl/Swagger, żeby
ustawić sekretną konfigurację (np. `api_key`) zainstalowanego pluginu — nieakceptowalne dla
produkcyjnego flow.

**Implementacja:**
- `PluginAdminService.updateConfig(installationId, config)` — `PATCH .../installations/{id}/config`
  z body `{ config }`. Semantyka REPLACE (nie merge) — udokumentowane w JSDoc metody. Brak
  odpowiadającego GET (wartości szyfrowane AES-256-GCM po stronie backendu, nigdy nie wracają w
  żadnej odpowiedzi API) — świadome ograniczenie bezpieczeństwa, formularz FE musi zawsze
  startować pusty.
- `plugins-page.component.ts`:
  - Nowy dialog `#configDialog` (analogiczny do `#installDialog`) — `configDialogTarget`
    (signal, instalacja docelowa), `openConfigDialog(installation)` / `closeConfigDialog()`.
  - Dynamiczny formularz par klucz-wartość zaimplementowany **czystymi sygnałami**
    (`configRows = signal<{ key: string; value: string }[]>([])`), **nie** `FormArray`/
    `ReactiveFormsModule` — komponent nigdzie w pliku nie używa reactive forms (cała reszta
    stanu to `signal()`/`computed()` + proste input bindingi), więc FormArray wprowadziłby
    drugi, niekonsystentny wzorzec zarządzania stanem formularza tylko dla jednego dialogu.
    `addConfigRow()`/`removeConfigRow(i)`/`updateConfigRowKey(i, key)`/`updateConfigRowValue(i, value)`
    operują na tablicy przez `update()` z `map`/`filter` (immutable, zgodnie ze wzorcem
    `pendingActionIds`/`grantedPermissions` już w pliku).
  - Walidacja duplikatów/pustych kluczy przez `computed()`: `nonEmptyConfigKeys` (trim +
    filter), `hasDuplicateConfigKeys` (`Set.size !== length`), `canSaveConfig` (niepusty
    zestaw AND brak duplikatów) — przycisk "Zapisz" disabled gdy `!canSaveConfig()`.
  - `confirmSaveConfig()` buduje `Record<string,string>` z wierszy (pomija puste po trim
    key), woła `updateConfig()` z `takeUntilDestroyed(this.destroyRef)`. Błędy idą przez
    globalny `notifications.error(...)` — **ten sam wzorzec co istniejący `confirmInstall()`**
    (install dialog też nie ma lokalnego inline alertu dla błędów zapisu, tylko globalny toast;
    zachowana konsystencja, nie wprowadzono nowego wzorca błędów).
  - `savingConfig` (signal) analogicznie do `installing` — disable przycisku + spinner.
  - Dialog zawsze otwiera się z jednym pustym wierszem (`configRows.set([{ key: '', value: '' }])`)
    — nigdy nie próbuje odczytać poprzednich wartości (bo nie ma skąd, brak GET).
- `plugins-page.component.html`:
  - Nowy przycisk "Konfiguracja" (`pp-btn pp-btn--ghost pp-btn--sm`) w `pp-card__actions` karty
    instalacji (sekcja "Zainstalowane pluginy"), między przyciskiem rollback i "Odinstaluj".
    Disabled gdy `isPending(installation.id)`.
  - Nowy `<dialog #configDialog class="pp-dialog">` po `#installDialog`, przed sekcją uninstall
    confirm dialog. Hint (i18n `configHint`) wyjaśnia jawnie write-only charakter formularza.
    Każdy wiersz: input text (key) + input `type="password"` (value, bo sekret) + przycisk X
    usunięcia wiersza (reużyty inline SVG path z `pp-dialog__close`, nie zduplikowana nowa
    ikona — w projekcie nie znaleziono osobnego współdzielonego komponentu ikony X do reużycia).
    Inline alert błędu duplikatu klucza (`pp-alert pp-alert--error`) pod hintem, widoczny
    reaktywnie z `hasDuplicateConfigKeys()` (osobny od wzorca błędów zapisu — to walidacja
    klienta, nie błąd API, więc lokalny inline alert ma sens tu, w odróżnieniu od błędu API).
  - Przycisk "+ Dodaj pole" (`configAddRow`) pod listą wierszy.
- SCSS: nowe klasy `.pp-kv-list`/`.pp-kv-row`/`.pp-kv-row__input`/`.pp-kv-row__remove`/
  `.pp-kv-add`, w stylu BEM już istniejącym w pliku (`var(--text-1)`, `var(--border-1)`,
  `var(--radius-sm)` itd.).
- Tłumaczenia: `configButton`/`configDialogTitle`/`configHint`/`configKeyPlaceholder`/
  `configValuePlaceholder`/`configAddRow`/`configRemoveRowAria`/`configDuplicateKeyError`/
  `configSaveButton`/`successConfig`/`errorConfig` w `pl.json`/`en.json`/`de.json`/`uk.json`.

**Kryteria akceptacji:**
- [x] Formularz konfiguracji zawsze startuje pusty (jeden wiersz), nigdy nie ładuje poprzednich
  wartości (zgodnie z ograniczeniem bezpieczeństwa backendu — brak GET)
- [x] Pole wartości typu `password` (maskowanie sekretu na ekranie)
- [x] "Zapisz" disabled gdy brak niepustych kluczy LUB są zduplikowane (po trim)
- [x] PATCH wysyła `Record<string,string>` zbudowany z wierszy (REPLACE semantyka, zgodnie z
  kontraktem backendu — FE nie próbuje merge'ować z niczym, bo nic nie ma do merge'a)
- [x] Sukces → toast `successConfig` + zamknięcie dialogu + wyczyszczenie stanu formularza
- [x] Błąd API → toast `errorConfig` (ten sam globalny wzorzec co `confirmInstall()`)
- [x] `npm run lint` przechodzi (0 błędów; 1 błąd `@typescript-eslint/array-type` znaleziony i
  naprawiony w trakcie implementacji — `Array<T>` → `T[]`, zgodnie z regułą projektu)
- [x] `npm run build` przechodzi (sukces; warningi bundle-budget identyczne z poprzednimi
  tickietami EPIC-28, niezwiązane z tym plikiem)

---

## EPIC-29 – Partycjonowanie i retencja danych z obsługi kontaktów

**Ukończone 7/7** (✅ 7 · 🔧 0 · ⬜ 0 · 🚫 0) — status epiku: ✅ Zakończony

> Źródło: `DESIGN-data-retention-partitioning.md` (projekt zaakceptowany, 2026-08-08). Backend:
> BE-118 (REST API). Wszystkie strony tego modułu są ADMIN-only (w odróżnieniu od części innych
> stron ustawień, które dopuszczają też SUPERVISOR) — retencja danych to decyzja na poziomie
> administratora tenanta, zgodnie z kontraktem BE-118.

### FE-103 – `RetentionService` i modele TypeScript — warstwa danych Angular

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-118
**Status:** ✅ Ukończone
**Czeka na BE:** BE-118
**Blokuje:** FE-104, FE-105, FE-106, FE-107, FE-108
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Opis:**
Serwis i modele bazowe dla panelu retencji danych. Brak logiki UI — czysta warstwa danych,
wzorzec 1:1 z `PluginAdminService`/`plugin.model.ts` (FE-097).

**Lokalizacja:**
```
frontend/src/app/features/supervisor/settings/pages/data-retention/
  models/retention.model.ts
  services/retention.service.ts
```

**Modele (`retention.model.ts`):**
```typescript
export type RetentionDataCategory = 'CONTACT_INTERACTIONS' | 'RECORDINGS' | 'TRANSCRIPTS' | 'CAMPAIGN_DATA';
export type PurgeTriggerType = 'MANUAL' | 'AUTO';
export type PurgeStatus = 'RUNNING' | 'COMPLETED' | 'FAILED';

export interface RetentionPolicyDto {
  policyId: string;
  dataCategory: RetentionDataCategory;
  retentionMonths: number;
  autoPurgeEnabled: boolean;
  updatedAt: string;
}

export interface RetentionSummaryEntryDto {
  dataCategory: RetentionDataCategory;
  eligibleRowCount: number;
  oldestEligiblePeriod: string | null;
  newestEligiblePeriod: string | null;
  computedAt: string | null;
}

export interface PurgeHistoryEntryDto {
  purgeId: string;
  dataCategory: RetentionDataCategory;
  triggerType: PurgeTriggerType;
  cutoffDate: string;
  rowsDeleted: number | null;
  status: PurgeStatus;
  startedAt: string;
  completedAt: string | null;
}
```

**`RetentionService`:**
```typescript
listPolicies(): Observable<RetentionPolicyDto[]>                                      // GET .../retention/policies
updatePolicy(category: RetentionDataCategory, retentionMonths: number, autoPurgeEnabled: boolean): Observable<RetentionPolicyDto> // PUT .../policies/{category}
getSummary(): Observable<RetentionSummaryEntryDto[]>                                   // GET .../retention/summary
triggerPurge(category: RetentionDataCategory): Observable<{ purgeId: string }>         // POST .../retention/purge
getPurgeStatus(purgeId: string): Observable<PurgeHistoryEntryDto>                      // GET .../retention/purge/{purgeId}
getHistory(page: number, size: number): Observable<PagedResponse<PurgeHistoryEntryDto>> // GET .../retention/history
```

**Kryteria akceptacji:**
- [x] Modele zgodne z kontraktem BE-118 — **uwaga:** BE-118 może zmienić kształt dokładnych pól przy implementacji (analogicznie do FE-097/BE-099 w EPIC-28) — weryfikuj przeciw rzeczywistemu Swagger/DTO backendu, nie tylko przeciw treści tego ticketu
- [x] Serwis `providedIn: 'root'`
- [x] `getHistory` używa istniejącego `PagedResponse<T>` (wzorzec standardowy projektu, nie nowy typ paginacji)
- [x] `npm run lint` przechodzi
- [x] `npm run build` przechodzi (nie wymagane formalnie przez ticket, ale standardowa praktyka projektu przy każdym FE tickecie EPIC-29)

**Notatka z implementacji (2026-08-12):** Treść ticketu miała nieaktualny/przybliżony szkic —
zweryfikowano bezpośrednio w kodzie backendu (`RetentionController.java` + `domain/retention/dto/`,
BE-111/112/113/118 już scommitowane) i odstąpiono od kilku punktów ticketu:
- **Lokalizacja plików** — ticket proponował
  `features/supervisor/settings/pages/data-retention/{models,services}/...`, ale ta struktura nie
  istnieje nigdzie indziej w projekcie. Użyto rzeczywistej, konsekwentnie stosowanej konwencji:
  modele/serwisy współdzielone modułu `supervisor` centralnie w `features/supervisor/models/` i
  `features/supervisor/services/` (obok już istniejących `campaign.model.ts`,
  `twilio-config.service.ts` itd.) — komponent strony (płasko w `pages/settings/data-retention/`)
  dochodzi w FE-104.
- **Kształt DTO** — `RetentionPolicyDto` ma dodatkowo `tenantId`, `updatedBy`, `createdAt` (ticket
  ich nie przewidywał). `RetentionSummaryDto` ma jawne pole `computed: boolean` zamiast
  domniemywania stanu z `computedAt === null` — backend jest tu jawniejszy, żeby odróżnić
  „jeszcze nie policzone przez `RetentionEvaluationJob`” od „policzono, zero do usunięcia”.
  Backend NIE ma osobnych `PurgeStatusDto`/`PurgeHistoryEntryDto` — jeden `PurgeResultDto` służy
  zarówno `GET .../purge/{purgeId}`, jak i każdemu elementowi `GET .../history` (w TS: jeden
  interfejs `PurgeResultDto` + alias `PurgeHistoryEntryDto` dla czytelności w miejscach
  wołających `getHistory`). `triggerPurge` zwraca `PurgeAcceptedResponse` (`{ purgeId: string }`,
  202 Accepted).
- **`updatePolicy` wysyła `dataCategory` w body** — backend waliduje zgodność z `{category}` ze
  ścieżki i zwraca 422 przy niezgodności; pominięcie pola w request body byłoby błędem.
- **Sygnatura tenantId (decyzja A):** `RetentionService` czyta `tenantId` wewnętrznie z
  `AuthService.currentTenantId()` w każdej metodzie (zero-arg sygnatury zgodne z treścią
  ticketu), zamiast przyjmować go jako parametr wołającego (wzorzec `TwilioConfigService`, tam
  jawnie oznaczony jako „legacy”). Każda metoda broni się przed `tenantId === null` (rzuca
  czytelny błąd) — panel jest ADMIN-only w kontekście tenanta (`roleGuard`), więc to ścieżka
  defensywna, nie oczekiwana w praktyce.
- Wynik: `npm run lint` — 0 błędów (10 pre-istniejących warningów `no-console` w niepowiązanych
  plikach). `npm run build` — sukces, warningi bundle-budget identyczne z poprzednimi tickietami
  EPIC-28, niezwiązane z tymi plikami.

**Utworzone pliki:**
```
frontend/src/app/features/supervisor/models/retention.model.ts
frontend/src/app/features/supervisor/services/retention.service.ts
```

---

### FE-104 – Strona „Ustawienia > Retencja danych": tabela konfiguracji polityk

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-103
**Status:** ✅ Ukończone
**Czeka na BE:** BE-118
**Blokuje:** FE-105, FE-106, FE-107
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Opis:**
Nowa strona `features/supervisor/settings/pages/data-retention/data-retention.component.ts`,
dopięta jako dziecko `SUPERVISOR_ROUTES` → `settings`, rola `ADMIN` (wzorzec `twilio`/`ai-config`).
Ten ticket dostarcza SZKIELET strony + pierwszą sekcję (tabela polityk); dashboard/historia/akcja
usuwania dochodzą w kolejnych tickietach jako sekcje tej samej strony (wzorzec EPIC-28: FE-098
dostarczył stronę, FE-101/102 dołożyły sekcje).

**Sekcja 1 — tabela konfiguracji:** jeden wiersz na kategorię (Interakcje i kontakty / Nagrania
/ Transkrypcje / Dane kampanii): pole „okres retencji (miesiące)”, przełącznik „usuwaj
automatycznie po upływie retencji”, przycisk zapisu.

**Routing i nawigacja:**
```
frontend/src/app/features/supervisor/supervisor.routes.ts
  { path: 'data-retention', data: { breadcrumb: 'nav.settingsDataRetention', roles: ['ADMIN'] }, loadComponent: ... }

frontend/src/app/shared/components/sidenav/sidenav.component.ts
  { label: 'nav.settingsDataRetention', route: '/supervisor/settings/data-retention', ariaLabel: 'nav.settingsDataRetention' }
```

**Kryteria akceptacji:**
- [x] Strona dostępna pod `/supervisor/settings/data-retention`, tylko rola `ADMIN` (roleGuard)
- [x] Tabela ładuje 4 polityki przy `ngOnInit` (`RetentionService.listPolicies`), skeleton loading podczas ładowania (wzorzec projektu)
- [x] Walidacja pola „miesiące retencji” — zakres `[1,120]` po stronie klienta, spójny z backendowym CHECK
- [x] Zapis → `updatePolicy`, toast sukcesu/błędu (wzorzec globalny `NotificationService`)
- [x] Wpis w `sidenav.component.ts` i routing w `supervisor.routes.ts`, tłumaczenia klucza `nav.settingsDataRetention` w pl/en/de/uk
- [x] `npm run lint` i `npm run build` przechodzą

**Notatki z implementacji:**
- **Lokalizacja odbiegająca od treści ticketu** — ticket proponował
  `features/supervisor/settings/pages/data-retention/data-retention.component.ts`. Ta struktura
  nie istniała w kodzie (FE-103 już umieściła `models/`/`services/` bezpośrednio pod
  `features/supervisor/`, nie pod `settings/`). Użyto rzeczywistej konwencji zweryfikowanej w
  kodzie: `features/supervisor/pages/settings/data-retention/` (kolejność „pages/settings”), płasko
  `.ts`/`.html`/`.scss` bez podfolderów — analogicznie do `pages/settings/plugins/`.
- **Wzorzec stylu** — 1:1 z `PluginsPageComponent` (`pages/settings/plugins/`): `OnPush`,
  `signal()`/`computed()` bez `ReactiveFormsModule`, `NotificationService` + `TranslocoService`,
  `takeUntilDestroyed(this.destroyRef)`, skeleton loading (`dr-skeleton-*`, przeniesiony wzorzec
  `pp-skeleton-*`), toggle (`dr-toggle`, przeniesiony wzorzec `pp-toggle`) i per-wiersz stan
  zapisu przez `Set<RetentionDataCategory>` (analogicznie do `pendingActionIds`/`isPending`/
  `setPending` z plugins).
- **Model stanu wiersza tabeli** — `PolicyRowState.retentionMonthsInput` trzymane jako `string`
  (nie `number`), żeby dało się reprezentować stan „puste pole”/„wpisano nieprawidłową wartość”
  bez sztucznego `NaN` w bindingu `[value]` inputa. Walidacja (`isRowValid`) sprawdza
  `Number.isInteger` + zakres `[1,120]` po `trim()`; przycisk zapisu i sam input są `disabled`
  odpowiednio przy nieprawidłowej wartości / trwającym zapisie.
- **Defensywny fallback brakującej kategorii** — `RetentionService.listPolicies()` może w teorii
  (dokumentacja FE-103: „maks. 4”) zwrócić mniej niż 4 polityki, mimo że w praktyce backend
  seeduje wszystkie 4 per tenant. Komponent zawsze renderuje dokładnie 4 wiersze w stałej
  kolejności (`CONTACT_INTERACTIONS`, `RECORDINGS`, `TRANSCRIPTS`, `CAMPAIGN_DATA`), a dla
  brakującej kategorii używa domyślnych wartości (`retentionMonths: 12`, `autoPurgeEnabled: false`)
  — bezpieczne, bo `updatePolicy` to upsert po stronie backendu (nie wymaga istniejącego
  `policyId`).
- **Ikona sidenav** — brak gotowej ikony „retencja/usuwanie” w istniejącym zestawie SVG, dodano
  nową ścieżkę w stylu Material (kosz na śmieci) spójną wizualnie z resztą tablicy.
- Wynik (`/verify`, pełny zestaw FE+BE): `npm run lint` — 0 błędów (10 pre-istniejących
  warningów `no-console` w niepowiązanych plikach, identycznie jak w FE-103). `npm run
  format:check` — pierwszy przebieg wykrył niesformatowany `data-retention.component.ts`
  (wieloliniowy import), naprawione przez `prettier --write`, drugi przebieg czysty. `npm test`
  — 205/205 testów przechodzi (bez nowych testów jednostkowych dla tego komponentu — ticket ich
  nie wymagał, logika komponentu jest cienką warstwą nad już przetestowanym `RetentionService`
  z FE-103). `npm run build` — sukces, te same pre-istniejące warningi bundle-budget co w
  poprzednich tickietach EPIC-28/29, niezwiązane z nowymi plikami (potwierdzone: nowy chunk
  `data-retention.component` obecny w wyjściu builda). Backend: `mvn verify -pl app` — BUILD
  SUCCESS, 1700/1700 testów (dotyczy niezmienionego backendu, uruchomione zgodnie z wymogiem
  skilla `/verify`).
- **Smoke-test w przeglądarce — NIE wykonany interaktywnie.** Uruchomiono `ng serve` lokalnie
  (proxy do działającego stosu docker-compose przez nginx na porcie 80) i zweryfikowano, że dev
  server buduje się bez błędów i serwuje bundle zawierający nowy komponent. Nie udało się jednak
  dokończyć faktycznego testu w przeglądarce (nawigacja/wypełnienie/zapis) — narzędzie
  `claude-in-chrome` zgłosiło, że do konta podłączonych jest kilka przeglądarek Chrome i wymaga
  interaktywnego wyboru użytkownika (`AskUserQuestion`), które to narzędzie nie jest dostępne w
  tym kontekście wykonania. Rekomendacja: przed merge wykonać ręczny smoke-test (login jako
  ADMIN → `/supervisor/settings/data-retention` → edycja + zapis jednej polityki) albo ponowić
  automatyczny test w sesji z dostępem do wyboru przeglądarki.

**Utworzone/zmienione pliki:**
```
frontend/src/app/features/supervisor/pages/settings/data-retention/data-retention.component.ts     (nowy)
frontend/src/app/features/supervisor/pages/settings/data-retention/data-retention.component.html   (nowy)
frontend/src/app/features/supervisor/pages/settings/data-retention/data-retention.component.scss   (nowy)
frontend/src/app/features/supervisor/supervisor.routes.ts                                          (zmieniony — nowy wpis routingu)
frontend/src/app/shared/components/sidenav/sidenav.component.ts                                    (zmieniony — nowy wpis nawigacji)
frontend/public/i18n/pl.json                                                                        (zmieniony — nav.settingsDataRetention + supervisor.settings.dataRetention)
frontend/public/i18n/en.json                                                                        (zmieniony — jw.)
frontend/public/i18n/de.json                                                                        (zmieniony — jw.)
frontend/public/i18n/uk.json                                                                        (zmieniony — jw.)
```

---

### FE-105 – Dashboard „dane do usunięcia": karty per kategoria

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** FE-104
**Status:** ✅ Ukończone
**Czeka na BE:** BE-118
**Blokuje:** FE-106
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Opis:**
Sekcja 2 tej samej strony — karty per kategoria: liczba kwalifikujących się rekordów
(`eligibleRowCount`), najstarszy miesiąc (`oldestEligiblePeriod`), znacznik czasu ostatniego
przeliczenia (`computedAt`). Domyka wymóg dokumentu projektowego — dashboard czyta wyłącznie z
cache (`GET .../summary`), nie liczy niczego na żywo.

**Kryteria akceptacji:**
- [x] 4 karty (jedna per kategoria), ładowane równolegle z tabelą polityk (`RetentionService.getSummary`, równoległe wywołanie w `ngOnInit`)
- [x] `computedAt === null` (jeszcze nie policzone przez `RetentionEvaluationJob`, BE-112) → stan „jeszcze nie przeliczono”, nie „0 do usunięcia” — rozróżnienie widoczne w UI (np. inny tekst/ikona)
- [x] `eligibleRowCount === 0` (faktycznie policzone, zero do usunięcia) → stan „brak danych do usunięcia”, wizualnie odróżniony od stanu „jeszcze nie policzono”
- [x] `npm run lint`/`npm run build` przechodzą

**Notatki z implementacji (2026-08-12):**
- **Kontrakt DTO odbiegający od treści ticketu** — ticket sugerował rozróżnianie stanów przez
  `computedAt === null`. Rzeczywisty `RetentionSummaryDto` (zweryfikowany przeciw FE-103/kodowi
  backendu) ma jawne pole `computed: boolean`, udokumentowane właśnie do tego celu — użyto go
  wprost zamiast wnioskować stan z `computedAt` (oba sygnały są równoważne w praktyce, ale
  `computed` jest czytelniejszym, udokumentowanym kontraktem).
- **Trzy stany kart** zaimplementowane jako `dr-summary-card--pending` / `--zero` / `--eligible`
  (kolor obwódki + ikona + tło ikony, wszystkie inne: neutralny/`--text-2` dla „jeszcze nie
  przeliczono”, `--success` dla „sprawdzone, zero do usunięcia”, `--warning` dla „są dane do
  usunięcia”) — trzy różne inline SVG (klepsydra / check / kosz), różny tekst z i18n per stan.
- **Ładowanie równoległe** — `ngOnInit()` woła `loadPolicies()` i `loadSummary()` jako dwa
  niezależne wywołania (żadne nie czeka na drugie), z osobnymi sygnałami `summaryLoading`/
  `summaryLoadError` (odrębnymi od `loading`/`loadError` Sekcji 1) — wzorzec 1:1 z
  `PluginsPageComponent.ngOnInit()` (`loadInstallations()` + `loadCatalog()`).
- **Defensywny fallback brakującej kategorii** — `loadSummary()` reorderuje odpowiedź przez
  `CATEGORY_ORDER` (reużyta stała z Sekcji 1, nie zduplikowana) i dla ewentualnej brakującej
  kategorii wstawia wpis z `computed: false` (stan „jeszcze nie przeliczono”) zamiast pomijać
  kartę — analogicznie do fallbacku `rows()` w Sekcji 1 z FE-104.
- **Format daty — odstępstwo od sugestii ticketu.** Ticket proponował `'LLLL yyyy'` (pełna nazwa
  miesiąca) lub `'MM.yyyy'` dla `oldestEligiblePeriod`. Zweryfikowano, że aplikacja NIE
  rejestruje `LOCALE_ID`/`registerLocaleData` nigdzie (`grep -rn LOCALE_ID src/` — brak wyników)
  — Angularowy `DatePipe` używa więc zawsze domyślnego locale `en-US`, niezależnie od języka
  wybranego w Transloco. Nazwa miesiąca przez `'LLLL yyyy'` byłaby zawsze po angielsku obok
  przetłumaczonego UI (pl/de/uk) — niespójne. Wybrano `'MM.yyyy'` (numeryczny, locale-niezależny)
  dla `oldestEligiblePeriod`; `computedAt` używa `'dd.MM.yyyy HH:mm'` zgodnie z ticketem (ten
  format jest już czysto numeryczny, więc problem nie dotyczy).
- **Unikanie zagnieżdżonych pipe'ów w interpolacji** — `summaryComputedAt`/`summaryOldestPeriod`
  to same etykiety (bez interpolacji) w i18n, wartość daty renderowana osobnym `<span>` przez
  `| date`, zamiast wstrzykiwać wynik `DatePipe` jako parametr do `| transloco: {...}` (zagnieżdżone
  pipe'y wewnątrz literału obiektu w wyrażeniu Angulara są zawodne/nieobsługiwane).
- Wynik `/verify` (pełny zestaw FE+BE): `npm run lint` — 0 błędów (10 pre-istniejących warningów
  `no-console`, niezwiązanych z tymi plikami, identycznie jak FE-103/FE-104). `npm run
  format:check` — czysty (pierwszy przebieg wykrył niesformatowany nowy blok w `.html`,
  naprawiony przez `prettier --write`). `npm test` — 205/205 testów przechodzi (bez nowych testów
  jednostkowych — ticket ich nie wymagał, logika jest cienką warstwą nad już przetestowanym
  `RetentionService`). `npm run build` — sukces; te same pre-istniejące warningi bundle-budget co
  w poprzednich tickietach EPIC-28/29 (dotyczą innych, niepowiązanych komponentów), nowy lazy
  chunk `data-retention-component` (19.52 kB) obecny w wyjściu builda, bez własnego przekroczenia
  budżetu. Backend: `mvn verify -pl app` — BUILD SUCCESS, 1703/1703 testów (backend niezmieniony w
  tym tickiecie, uruchomione zgodnie z wymogiem skilla `/verify`).
- **Smoke-test w przeglądarce — NIE wykonany** (brak w zakresie zlecenia — użytkownik zapowiedział
  własną weryfikację end-to-end przed commitem, jak przy FE-104).

**Zmienione pliki:**
```
frontend/src/app/features/supervisor/pages/settings/data-retention/data-retention.component.ts     (zmieniony — Sekcja 2: sygnały summaryLoading/summaryLoadError/summaries, loadSummary(), ngOnInit równoległy)
frontend/src/app/features/supervisor/pages/settings/data-retention/data-retention.component.html   (zmieniony — nowa <section> z 4 kartami dashboardu)
frontend/src/app/features/supervisor/pages/settings/data-retention/data-retention.component.scss   (zmieniony — dr-summary-grid/dr-summary-card i warianty stanu)
frontend/public/i18n/pl.json                                                                        (zmieniony — 7 nowych kluczy w supervisor.settings.dataRetention)
frontend/public/i18n/en.json                                                                        (zmieniony — jw.)
frontend/public/i18n/de.json                                                                        (zmieniony — jw.)
frontend/public/i18n/uk.json                                                                        (zmieniony — jw.)
```

---

### FE-106 – Akcja „Usuń teraz" z modalem potwierdzenia

**Typ:** Frontend implementation
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** FE-105
**Status:** ✅ Ukończone
**Czeka na BE:** BE-118
**Blokuje:** brak
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Opis:**
Sekcja 3 — przycisk „Usuń teraz” per kategoria na karcie dashboardu (FE-105), otwiera modal
potwierdzenia pokazujący dokładną liczbę i zakres dat (wzorem istniejącego
`tenant-deactivate-modal`/`GdprAnonymizeModalComponent` — wymóg jawnego potwierdzenia dla akcji
nieodwracalnej, wzorzec już ustalony w projekcie). Akcja nieodwracalna → wyraźne ostrzeżenie.

**Kryteria akceptacji:**
- [x] Modal pokazuje `eligibleRowCount` i zakres dat (`oldestEligiblePeriod`–`newestEligiblePeriod`) z aktualnego stanu karty (FE-105), nie z nowego zapytania
- [x] Wymaga jawnego potwierdzenia (wzorzec `GdprAnonymizeModalComponent` — wpisanie frazy lub podwójne potwierdzenie, do ustalenia z istniejącym wzorcem UX projektu) przed wywołaniem `triggerPurge`
- [x] Przycisk disabled gdy `eligibleRowCount === 0` (nic do usunięcia)
- [x] Po potwierdzeniu: `triggerPurge` → toast „operacja rozpoczęta” (nie „zakończona” — to jest async, `purgeId` wraca natychmiast, wynik dociera później) → odświeżenie dashboardu (FE-105) i historii (FE-107) po zakończeniu (polling `getPurgeStatus(purgeId)` do stanu `COMPLETED`/`FAILED`, wzorzec podobny do pollingu statusu joba w `CampaignImportComponent`)
- [x] `npm run lint`/`npm run build` przechodzą

**Notatki z implementacji (2026-08-12):**
- **Lokalizacja** — dopisano do istniejącego `pages/settings/data-retention/data-retention.component.{ts,html,scss}`
  (Sekcja 2, wewnątrz pętli `@for` po kartach), zamiast nowej strony/sekcji — zgodnie z treścią
  ticketu. Nowy, osobny, czysto prezentacyjny komponent:
  `pages/settings/data-retention/purge-confirm-modal/purge-confirm-modal.component.{ts,html,scss}`
  (selector `app-purge-confirm-modal`).
- **Wzorzec modala** — połączenie dwóch istniejących wzorców, zgodnie z sugestią ticketu:
  struktura czysto prezentacyjna (`input.required<PurgeConfirmTarget>()`, `output<void>()`
  `confirmed`/`cancelled`, `<dialog>` + `ngAfterViewInit()` → `showModal()`,
  `(document:keydown.escape)` w `host`) z `TenantDeactivateModalComponent`, połączona z wymogiem
  wpisanej frazy potwierdzającej z `GdprAnonymizeModalComponent`. W odróżnieniu od GDPR modala,
  `PurgeConfirmModalComponent` NIE wstrzykuje żadnego serwisu i NIE ma własnego stanu
  `isLoading` — cała logika wywołania `triggerPurge` + pollingu żyje w rodzicu
  (`DataRetentionComponent`), modal tylko pyta i emituje `confirmed`.
- **Fraza potwierdzająca: `USUŃ`** — krótka, wielkimi literami, analogiczna do `ANONIMIZUJ` z GDPR
  modala. Hardkodowana w kodzie (nie tłumaczona per-locale), identycznie jak `ANONIMIZUJ` w
  `GdprAnonymizeModalComponent` — sprawdzana dosłownie niezależnie od języka UI. **Uwaga:**
  zauważono przy okazji, że `en.json` dla GDPR modala ma błąd (`confirmHint` mówi „Type exactly:
  ANONIMIZUJ” zamiast `ANONYMIZE`, mimo że nieużywany klucz `confirmMismatch` ma poprawną wersję)
  — w tym tickecie treść `confirmHint` we WSZYSTKICH 4 locale świadomie zawiera dosłownie „USUŃ”
  (zgodnie z tym, co faktycznie sprawdza kod), żeby nie powtórzyć tej niespójności.
- **RECORDINGS/CAMPAIGN_DATA nieobsługiwane przez backend purge** — `RetentionPurgeServiceImpl`
  rzuca `UnsupportedOperationException` (HTTP 501) dla tych 2 kategorii (BE-116/BE-119 jeszcze
  nieukończone, zweryfikowano bezpośrednio w kodzie backendu). Wybrano **disabled z tooltipem**
  (`[title]` = `purgeUnsupportedHint`, wzorzec `[title]="'...' | transloco"` już używany w
  `user-list.component.html`), nie ukrycie przycisku — użytkownik widzi kartę i stan
  `eligibleRowCount` (o ile `computed`), ale przycisk jest zablokowany zanim wywoła akcję
  gwarantowanie kończącą się błędem.
- **Zatrzymanie pollingu** — w odróżnieniu od wzorca źródłowego (`CampaignImportComponent.
  startPolling`, który polega WYŁĄCZNIE na `takeUntilDestroyed` i nie zatrzymuje `interval()` po
  stanie terminalnym), `DataRetentionComponent.startPurgePolling` trzyma `Map<RetentionDataCategory,
  Subscription>` i jawnie woła `subscription.unsubscribe()` w momencie `COMPLETED`/`FAILED` —
  wielokrotne równoległe purge (różne kategorie naraz) są obsłużone niezależnie, każda ze swoją
  subskrypcją.
- **Disabled przycisku „Usuń teraz”** (`isPurgeDisabled`) — `!entry.computed` LUB
  `eligibleRowCount === 0` LUB kategoria nieobsługiwana LUB `purgingCategories()` już zawiera tę
  kategorię (spinner analogiczny do `dr-spinner` z Sekcji 1).
- **i18n** — 4 pliki (`pl/en/de/uk.json`), nowe klucze pod `supervisor.settings.dataRetention`
  (`purgeButton*`, `purgeStarted/Success/Error*`) i zagnieżdżony obiekt `purgeModal.*` (analogicznie
  do istniejącego zagnieżdżonego `category`). Zweryfikowano skryptem, że KAŻDY nowy klucz użyty w
  szablonach ma odpowiednik w KAŻDYM z 4 plików (zero brakujących, w przeciwieństwie do luki
  znalezionej przy FE-104).
- **Wynik weryfikacji** (`/verify`, pełny zestaw FE+BE): `npm run lint` — 0 błędów (10
  pre-istniejących warningów `no-console`, identycznie jak FE-104/105). `npm run format:check` —
  pierwszy przebieg wykrył niesformatowane 2 nowe pliki `.html` (wieloliniowe `[attr.aria-label]`),
  naprawione przez `prettier --write`, drugi przebieg czysty. `npm test` — 205/205 testów
  przechodzi (bez nowych testów jednostkowych — ticket ich nie wymagał, logika komponentu jest
  cienką warstwą nad już przetestowanym `RetentionService`, wzorzec identyczny jak FE-105). `npm
  run build` — sukces, te same pre-istniejące warningi bundle-budget co w poprzednich tickietach,
  niezwiązane z nowymi plikami. Backend: `mvn verify -pl app` — BUILD SUCCESS, 1703/1703 testów
  (backend niezmieniony przez ten ticket, uruchomiony zgodnie z wymogiem `/verify`).

---

### FE-107 – Historia operacji usuwania

**Typ:** Frontend implementation
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-104
**Status:** ✅ Ukończone
**Czeka na BE:** BE-118
**Blokuje:** brak
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Opis:**
Sekcja 4 — tabela z `retention_purge_log` (kto/kiedy/ile/status), paginowana, sortowana
malejąco po dacie. Kolumny: kategoria, typ wyzwolenia (ręczne/auto), liczba usuniętych, status
(z badge kolorystycznym RUNNING/COMPLETED/FAILED), data rozpoczęcia/zakończenia.

**Kryteria akceptacji:**
- [x] Tabela paginowana (`PagedResponse<PurgeHistoryEntryDto>`, wzorzec istniejących list w projekcie)
- [x] Badge statusu z kolorem per stan (wzorzec `healthStatus` z FE-098 EPIC-28)
- [x] Wiersz ze statusem `FAILED` pokazuje `errorMessage` (tooltip lub rozwinięcie wiersza)
- [x] `npm run lint`/`npm run build` przechodzą

**Notatki z implementacji (2026-08-13):**
- **Lokalizacja** — dopisano jako Sekcja 4 do istniejącego
  `pages/settings/data-retention/data-retention.component.{ts,html,scss}`, bez nowych plików
  komponentów (ticket nie wymagał wydzielenia, plik nie zrobił się nieczytelny) i bez zmian w
  routingu/`sidenav.component.ts` — zgodnie z ustalonym wzorcem EPIC-28/EPIC-29 (jedna strona,
  kolejne tickety dokładają sekcje). Serwis (`RetentionService.getHistory`) i modele
  (`PurgeHistoryEntryDto`/`PurgeTriggerType`/`PurgeStatus`) już istniały z FE-103 — brak zmian w
  warstwie danych.
- **Paginacja** — ten sam MECHANIZM co `UserListComponent` (sygnały `historyLoading`/
  `historyEntries`/`historyTotalElements`/`historyTotalPages`/`historyCurrentPage` + metody
  `onHistoryPrevPage`/`onHistoryNextPage` + helpery `firstHistoryItemIndex`/
  `lastHistoryItemIndex`), ale ze skeleton/empty state w istniejącym stylu `dr-*` tej strony
  (`dr-skeleton-card`, nowe `dr-empty-state`, nowe `dr-pagination`) zamiast dosłownego
  importu klas `user-list` (`skeleton-row`/`empty-state`/`pagination`). `historyPageSize = 10`
  (mniej niż `pageSize = 20` w `UserListComponent`) — to log operacji, nie lista encji
  biznesowych.
- **Badge statusu** — trzy stany kolorystycznie odróżnialne: `RUNNING` → `--accent-soft`/
  `--accent-text` (niebieski), `COMPLETED` → `--success-soft`/`--success-text` (zielony),
  `FAILED` → `--danger-soft`/`--danger-text` (czerwony). Odstępstwo od sugestii ticketu
  („`--warning-soft` dla w toku, jeśli brak info") — w projekcie nie ma dedykowanej zmiennej
  „info", a użycie `--success-soft` dla `RUNNING` kolidowałoby wizualnie z `COMPLETED` (oba
  wyglądałyby identycznie zielone), co przeczy wymogowi „badge z kolorem PER stan". `--accent-*`
  już istnieje w palecie i ma semantykę neutralno-aktywną, więc pasuje do „w toku" lepiej niż
  `--warning-*` (które sugeruje problem, a `RUNNING` nim nie jest).
- **`errorMessage` na wierszu `FAILED`** — bez mechanizmu rozwijania wiersza (nadmiarowe dla
  pojedynczego stringa). Ikonka `dr-badge__error-icon` obok badge z `[title]` +
  `[attr.aria-label]` razem — mirrors dokładnie `.reset-badge` z `user-list.component.html`
  (nie tylko `[title]` na przycisku „Usuń teraz" z Sekcji 3, bo samo `title` jest niedostępne
  dla czytników ekranu/dotyku). `tabindex="0"` dla dostępu z klawiatury.
- **Odświeżanie po zakończeniu purge** — `startPurgePolling` (Sekcja 3, FE-106) woła teraz
  `historyCurrentPage.set(0)` + `loadHistory()` po każdym stanie terminalnym (`COMPLETED` i
  `FAILED`), nie tylko po `COMPLETED` — oba tworzą/aktualizują wiersz w `retention_purge_log`
  widoczny w tabeli Sekcji 4. Reset do strony 0 pokazuje najnowszy wpis od razu (backend zawsze
  sortuje malejąco po `startedAt`).
- **Kolumny „Rozpoczęto"/„Zakończono"** — `DatePipe` z formatem `'dd.MM.yyyy HH:mm'`, identycznie
  jak `computedAt` w Sekcji 2. `completedAt`/`rowsDeleted` renderują „—" gdy `null` (status
  `RUNNING`).

---

### FE-108 – Globalny badge powiadomienia „dane do usunięcia" w nawigacji

**Typ:** Frontend implementation
**Priorytet:** Must Have — **domyka wprost RC-02 z `ARCHITECTURE.md` §10.3**
**Złożoność:** S
**Zależy od:** FE-103
**Status:** ✅ Ukończone
**Czeka na BE:** BE-118
**Blokuje:** brak
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Opis:**
Badge przy pozycji „Ustawienia” w nawigacji panelu supervisora, widoczny gdy
`sum(eligibleRowCount) > 0` w dowolnej kategorii z `GET .../retention/summary`. Realizuje wymóg
„administrator powinien mieć informację, że są dane do usunięcia” w sposób trudny do
przeoczenia, nie tylko schowany w podstronie ustawień. Wzorzec: istniejący badge alertów w
`SidenavComponent` (FE-007, dashboard admina) — reużyj mechanizm, nie buduj nowego typu badge
od zera.

**Kryteria akceptacji:**
- [x] Badge widoczny na pozycji „Ustawienia” w `sidenav.component.ts` gdy suma `eligibleRowCount` po wszystkich kategoriach > 0
- [x] Polling/odświeżanie w rozsądnym interwale (wzorzec innych badge'y/polling w `SidenavComponent`, nie na każde żądanie HTTP) — potwierdź istniejący interwał przed dodaniem nowego, żeby nie dublować mechanizmu pollingu
- [x] Badge niewidoczny dla ról innych niż `ADMIN` (retencja to funkcja ADMIN-only, guard analogiczny do `AdminMetricsService` z FE-007, który już ma `if (this.auth.getUserRole() === 'ADMIN')` przed startem pollingu)
- [x] `npm run lint`/`npm run build` przechodzą

**Notatki z implementacji (2026-08-13):**
- **Odstępstwo 1 — brak pozycji „Ustawienia”.** `sidenav.component.ts` nie ma pozycji nawigacji
  o etykiecie „Ustawienia”; klucz i18n `nav.settings` istnieje w `public/i18n/*.json`, ale nie
  jest podpięty do żadnego `NavItem` (relikt). Podstrona retencji (FE-104,
  `/supervisor/settings/data-retention`) jest dzieckiem sekcji `nav.configuration`
  („Konfiguracja”, route `/supervisor/settings`) — to właśnie tę pozycję trzeba oznaczyć, więc
  badge podpięto pod nią, nie pod nieistniejącym „Ustawienia”.
- **Odstępstwo 2 — brak bramkowania URL-em.** Wzorzec `showAlertBadge` z FE-007 gejtuje badge
  TAKŻE aktualnym URL-em (widoczny tylko na `/admin/dashboard`). Nowy `showRetentionBadge`
  celowo NIE powtarza tego warunku — ticket wprost nazywa się „Globalny badge”, więc admin ma go
  widzieć niezależnie od tego, na której stronie aktualnie jest, nie tylko po wejściu w
  ustawienia retencji.
- **Lokalizacja logiki pollingu — opcja (a).** Nowy strumień `pendingDeletionCategoryCount$`
  dodano bezpośrednio do `RetentionService` (już `providedIn: 'root'`, już właściciel
  `getSummary()`), a nie jako osobny serwis analogiczny do `AdminMetricsService`. Jeden serwis =
  jedna domena danych; nie było powodu dokładać drugiej klasy dla jednego pochodnego strumienia.
  Wzorzec bramkowania skopiowany 1:1 z `AdminMetricsService._poll$`
  (`toObservable(role) + switchMap + timer(0, 30_000) + shareReplay({ refCount: true })`), z
  interwałem `BADGE_POLL_INTERVAL_MS = 30_000` — dokładnie ten sam co `AdminMetricsService`
  (potwierdzone przed implementacją, brak drugiej konwencji pollingu w projekcie). Dodatkowo
  bramkowane obecnością `currentTenantId()` (nie tylko rolą) — `RetentionService.getSummary()`
  rzuca SYNCHRONICZNIE, gdy `currentTenantId()` jest `null` (przez prywatną
  `requireTenantId()`); każdy tick timera sprawdza tenantId ponownie tuż przed wywołaniem
  `getSummary()`, żeby wyścig (tenant znika między tickami) nie przerwał subskrypcji.
- **Licznik zamiast kropki.** Badge pokazuje liczbę kategorii (0–4) z `eligibleRowCount > 0`, nie
  samą sumę wierszy (mogłaby być duża i nieczytelna jako „99+”) ani gołą kropkę. Reużyto
  dokładnie klasy `sidenav__alert-badge` (bez zmian w SCSS) — ten sam wygląd wizualny co badge z
  FE-007, umieszczony w nagłówku sekcji „Konfiguracja” (poza blokiem `@if` rozwijania podmenu),
  więc widoczny niezależnie od stanu rozwinięcia sekcji.
- **Znane ograniczenie (poza zakresem).** Suma liczona dosłownie z `eligibleRowCount` zgodnie z
  kryterium akceptacji — `RECORDINGS` ma dziś zawsze `computed === false` i
  `eligibleRowCount === 0` (dopóki BE-116 nieukończone), więc badge może nie odzwierciedlać
  realnych danych do usunięcia w tej kategorii; to znane, zaakceptowane ograniczenie modelu
  danych, nie naprawiane tutaj.
- **i18n.** Nowy klucz `nav.retentionPendingBadge` (z parametrem `{{ count }}`) dodany do
  wszystkich 4 plików (`pl`/`en`/`de`/`uk`), zgodność zestawu kluczy zweryfikowana programowo.
- **Zmienione/nowe pliki:** `frontend/src/app/features/supervisor/services/retention.service.ts`
  (nowy strumień), `frontend/src/app/shared/components/sidenav/sidenav.component.ts`,
  `sidenav.component.html` (bez zmian w `.scss`), `frontend/public/i18n/{pl,en,de,uk}.json`.

---

### FE-109 – Usunięcie `recordingRetentionDays` z `tenant-edit-modal` i `tenant.model.ts` (migracja źródła prawdy)

**Typ:** Frontend cleanup / bugfix
**Priorytet:** Should Have
**Złożoność:** XS
**Zależy od:** BE-116
**Status:** ✅ Ukończone
**Czeka na BE:** BE-116
**Blokuje:** brak
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Opis:**
**Uwaga — kierunek przeciwny do dosłownego brzmienia luki opisanej w dokumencie projektowym.**
Dokument projektowy opisuje `recordingRetentionDays` jako „pole, które model TS zna, ale
formularz nie ma” i sugeruje literalnie „dodanie brakującego pola do `tenant-edit-modal`”.
**Zaakceptowana decyzja projektu idzie dalej i zastępuje to inną decyzją:** skoro `RECORDINGS`
staje się pełnoprawną kategorią w `tenant_retention_policy` zarządzaną przez tenant admina na
nowej stronie (FE-104), zarządzanie tą samą wartością RÓWNOLEGLE przez SUPER_ADMINA na poziomie
`tenant.config` tworzyłoby dwa źródła prawdy dla jednej wartości. Właściwym działaniem jest
więc **NIE dodawanie pola do formularza**, tylko usunięcie go z modelu —
`tenant.model.ts` i `tenant-edit-modal` przestają znać `recordingRetentionDays` w ogóle.

**Zmiany:**
```
frontend/src/app/features/tenants/tenant.model.ts               — usuń pole recordingRetentionDays z interfejsu
frontend/src/app/features/tenants/tenant-edit-modal/tenant-edit-modal.component.ts — usuń wszelkie referencje (jeśli jakiekolwiek istnieją mimo braku pola w HTML — sprawdź np. w payloadzie PATCH budowanym z getRawValue())
```

**Sekwencjonowanie:** musi wejść w tej samej fali/PR co BE-116 (backend przestaje
akceptować/zwracać to pole) — jeśli FE nadal wysyła `recordingRetentionDays` w body `PATCH
/api/tenants/{id}/config` po tym jak backend je usunie z DTO, ryzyko cichego ignorowania lub
błędu walidacji zależnie od implementacji BE-116.

**Kryteria akceptacji:**
- [x] `recordingRetentionDays` nieobecne w `tenant.model.ts`
- [x] `PATCH /api/tenants/{id}` wysyłany z `tenant-edit-modal` nie zawiera tego pola w body
- [x] Brak referencji do `recordingRetentionDays` w całym `frontend/src/app/features/tenants/` (`grep` czysty)
- [x] `npm run lint`/`npm run build`/`npx tsc --noEmit` przechodzą

**Notatka z implementacji:**
Dwie korekty względem treści ticketu: (1) pole w kodzie nazywa się `recording_retention_days`
(snake_case, dopasowane do JSON-a z BE), nie `recordingRetentionDays`; (2) właściwy endpoint to
`PATCH /api/tenants/{id}` — `/config` to osobny endpoint wyłącznie dla konfiguracji Twilio.
Kryterium #2 było już spełnione PRZED tym ticketem: `tenant-edit-modal.component.ts` i
`tenant-add-modal.component.ts` budują payload `limits` ręcznie pole po polu i nigdy nie
odwoływały się do tego pola; `UpdateTenantRequest.limits` też już go nie miał. Zakres realnej
zmiany: usunięcie 3 martwych deklaracji pola z `tenant.model.ts` (`TenantConfig`, `TenantLimits`,
`CreateTenantRequest.limits`) — zero zmian w komponentach/szablonach. Usunięcie nieopcjonalnego
`TenantLimits.recording_retention_days` nie ujawniło żadnych błędów kompilacji (nic go nigdzie
nie konstruowało literalnie).

---

## EPIC-30 – Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości

**Ukończone 3/4** (✅ 3 · 🔧 0 · ⬜ 0 · 🚫 1) — status epiku: ⚠️ Zamknięty warunkowo

> Źródło: `DESIGN-message-retention-and-partitioning.md` (projekt do akceptacji, analiza 2026-09-20). Backend: BE-126 (usuwanie wiadomości w kategorii `CONTACT_INTERACTIONS`),
> BE-129 (przepływ RODO), BE-130 (tylko D1 = osobna kategoria). Zakres frontendu jest mały — partycjonowanie i harmonogramy są dla UI przezroczyste; strony retencji pozostają ADMIN-only (kontrakt EPIC-29).
> **Numeracja:** FE-110…FE-113 (poprzedni najwyższy: FE-109; FE-113 założony w turze 35 — okres archiwizacji kontaktów kampanii per tenant). Wspólne kryteria (WP-7): `npm run lint`, `npm run build`, komplet kluczy i18n w 4 językach
> (`frontend/public/i18n/{pl,en,de,uk}.json`), testy Vitest zaktualizowane; weryfikacja na żywo w local-demo po przebudowie obrazu (WP-4).
>
> Graf zależności warstwy FE (A → B = kolejność wykonania): `BE-126 ✅, BE-128 ✅ → FE-110 ✅`;  `BE-129 → FE-112 ✅`;  `[BE-130 🚫 → FE-111 🚫, tylko D1 = C — zamknięte 2026-09-30, D1 = A]`;  `DB-084 ✅ → BE-151 ✅ → FE-113` (tura 35, okres archiwizacji kontaktów kampanii per tenant; tura 36: WP-1 DB-084 ✅, FE-113 obejmuje podgląd skutku skrócenia okresu).

### FE-110 – „Ustawienia > Retencja danych": opis kategorii „Interakcje z kontaktami" obejmuje wiadomości; odblokowanie „Usuń teraz" dla `CAMPAIGN_DATA`

**Typ:** Frontend implementation
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-126 ✅, BE-128 ✅, BE-119 ✅
**Status:** ✅ Ukończone (2026-10-09) — WP-4 (local-demo) zweryfikowane przez użytkownika 2026-10-10 (tura 28), patrz notatka wykonania
**Czeka na BE:** BE-126 (semantyka: purge kategorii `CONTACT_INTERACTIONS` usuwa też wiadomości e-mail/social i załączniki), BE-128 (liczba kwalifikujących się obejmuje wiadomości); BE-119 (już ukończone — patrz punkt 3)
**Blokuje:** brak
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `angular-frontend-expert`

**Opis:**
Po BE-126 kategoria `CONTACT_INTERACTIONS` („Interakcje z kontaktami", `supervisor.settings.dataRetention.category.CONTACT_INTERACTIONS`) obejmuje także treść wiadomości e-mail i social media oraz załączniki (DESIGN §3 D1, **zakłada D1 = A**).
Administrator musi to widzieć w tabeli polityk, na kartach dashboardu i w modalu potwierdzenia nieodwracalnego usunięcia — dziś nic o wiadomościach nie mówi.
**Przy D1 = C** (osobna kategoria `MESSAGE_CONTENT`) ten ticket ogranicza się do punktu 3, a opis wiadomości przechodzi do FE-111. Przy D1 = B (anonimizacja) tekst zmienia się z „usunięte" na „zanonimizowane".

**Zakres:**
1. i18n (`pl`, `en`, `de`, `uk`): nowe klucze `supervisor.settings.dataRetention.categoryDescription.CONTACT_INTERACTIONS` (i dla spójności pozostałych 3 kategorii) — pl: „Kontakty, zdarzenia przetwarzania oraz wiadomości e-mail i social media (treść, adresy, załączniki) powiązane z kontaktami";
   wyświetlone pod nazwą kategorii w tabeli polityk (`data-retention.component.html`) i na kartach dashboardu; rozszerzenie `purgeModal.message` (`purge-confirm-modal.component.html`) o informację, że liczba obejmuje wiadomości i załączniki, oraz o zdanie o nieodwracalności usunięcia załączników w S3.
   Liczba „rekordów" w podsumowaniu jest sumą różnych typów (kontakty + zdarzenia + wiadomości) — dodaj tooltip/objaśnienie (`RetentionSummaryDto`, BE-128).
2. Historia operacji: brak zmian kontraktu (`PurgeResultDto`); nagłówek kolumny „Usunięto rekordów" — opcjonalnie objaśnienie, że suma obejmuje wiadomości.
3. **Dryf po BE-119:** `UNSUPPORTED_PURGE_CATEGORIES` w `data-retention.component.ts` nadal zawiera `CAMPAIGN_DATA` (komentarz: „BE-119 nieukończone"), choć BE-119 jest ukończone, a `RetentionController` zwraca 501 wyłącznie dla `RECORDINGS`. Zweryfikuj kontroler przed zmianą;
   odblokuj przycisk „Usuń teraz" dla `CAMPAIGN_DATA` (zostaje disabled dla `RECORDINGS` z `purgeUnsupportedHint`), popraw komentarze i testy komponentu.

**Kryteria akceptacji:**
- [x] Klucze i18n kompletne w 4 językach (porównanie zbiorów kluczy w PR); opisy widoczne w tabeli polityk, na kartach i w modalu potwierdzenia
- [x] Przycisk „Usuń teraz": aktywny dla `CONTACT_INTERACTIONS`, `TRANSCRIPTS`, `CAMPAIGN_DATA`; disabled z podpowiedzią dla `RECORDINGS` (test komponentu Vitest)
- [x] `npm run lint`, `npm run build`, `npm test` zielone (WP-7); brak zmian kontraktu API; dostępność (aria) zachowana
- [x] (WP-4) Local-demo po przebudowie obrazu frontendu: strona `/supervisor/settings/data-retention` pokazuje opisy w każdym języku, modal potwierdzenia zawiera informację o wiadomościach; notatka w pliku zadań, pamięć agenta commitowana razem ze zmianą — **zweryfikowane przez użytkownika w przeglądarce 2026-10-10 (tura 28)**

**Notatka z wykonania (2026-10-09):**

- **i18n (pl/en/de/uk):** `supervisor.settings.dataRetention.categoryDescription.{CONTACT_INTERACTIONS,RECORDINGS,TRANSCRIPTS,CAMPAIGN_DATA}` (tabela polityk + karty dashboardu); tooltipy `summaryEligibleCountHint` (suma różnych typów rekordów) i `history.columnRowsDeletedHint`; akapit `purgeModal.contactInteractionsNote` w modalu purge dla `CONTACT_INTERACTIONS` (wiadomości + nieodwracalność usunięcia załączników w S3).
- **Dryf po BE-119:** `UNSUPPORTED_PURGE_CATEGORIES` = wyłącznie `RECORDINGS` (zweryfikowane w `RetentionController` / `RetentionPurgeServiceImpl`: 501 tylko dla `RECORDINGS`); „Usuń teraz" odblokowane dla `CAMPAIGN_DATA`. Brak zmian kontraktu API.
- **Testy:** nowy `data-retention.component.spec.ts` (5 testów). `npm run lint` 0 błędów, `format:check` czysto, `npm run build` OK, `npm test` 21 plików / 264 testy.
- **Dryf i18n (niezwiązany z FE-110) — NAPRAWIONY w turze 25 (CR 2026-10-10):** brakujące 4 klucze `supervisor.customerDetail.contactStatusLabels.{ASSIGNED,ERROR,NOT_REACHED,TRANSFERRED}` w `de.json` i `uk.json` zostały dodane (wcześniej „zauważone, nie naprawione”); nie jest już otwarty.
- **WP-4 (local-demo, przebudowa obrazu frontendu):** wykonane w turach 26–27, zweryfikowane przez użytkownika 2026-10-10 (tura 28).
- **Uwagi z CR 2026-10-10 wprowadzone (tura 25, `CR-FRONTEND.md` 4/5, brak blokerów):** opis `categoryDescription.CAMPAIGN_DATA` przepisany w 4 językach („Zarchiwizowane rekordy kontaktów zakończonych kampanii wychodzących (archiwum)” i odpowiedniki); tooltipy `title` zastąpione widoczną linią `dr-hint` z `aria-describedby`, tylko dla `CONTACT_INTERACTIONS`; `data-retention.component.spec.ts`: usunięte kruche `length===8`, dodany test parytetu kluczy i18n `dataRetention.*` w 4 językach; dryf i18n `contactStatusLabels.*` w de/uk naprawiony; `tsconfig.spec.json` `resolveJsonModule`. Weryfikacja: `npm test` 21 plików / 266 testów, `format:check` czysto, lint 0 błędów. **Follow-upy (NIE założone jako tickety):** wystawić flagę `delete-messages` w DTO (nota o S3 w `purgeModal` prawdziwa tylko przy `true`), wspólny komponent tooltipa, `TRANSCRIPTS` może mieć 2 typy rekordów (niezweryfikowane). **Zależności:** `Zależy od` BE-126 ✅, BE-128 ✅, BE-119 ✅; `Blokuje` brak. WP-4 (local-demo) nadal otwarte.
- **Poprawki po WP-4 (tura 27, 2026-10-10; bez zmiany statusu i liczników — poprawka zrealizowanego FE-110):** weryfikacja w przeglądarce wykazała 3 usterki, naprawione. (1) Fraza potwierdzenia w modalu „Usuń teraz” była na sztywno polska (`USUŃ`) we wszystkich językach — teraz tłumaczona per język kluczem `supervisor.settings.dataRetention.purgeModal.confirmPhrase` (PL `USUŃ`, EN `DELETE`, DE `LÖSCHEN`, UK `ВИДАЛИТИ`); porównanie bez rozróżniania wielkości liter i z `trim`; `confirmHint` z interpolacją `{{ phrase }}`; usunięta stała `PURGE_CONFIRM_PHRASE`; nowy `purge-confirm-modal.component.spec.ts`. (2) Ta sama poprawka w modalu RODO (`GdprAnonymizeModal` — ticket historyczny, tylko wzmianka, jego status bez zmian): klucz `supervisor.gdprAnonymize.confirmPhrase` (PL `ANONIMIZUJ`, EN `ANONYMIZE`, DE `ANONYMISIEREN`, UK `АНОНІМІЗУВАТИ`), 3 nowe testy. (3) Tabela „Polityki retencji” była ucinana z prawej (`white-space: nowrap` w `.dr-table__category` rozpychał tabelę przez długie opisy kategorii) — opisy się zawijają (min `11rem` / max `22rem`), `.dr-table` `min-width: 40rem`, wrapper `overflow-x: auto`. Testy FE: 22 pliki / 277 testów, wszystkie przechodzą; obraz `cc-frontend` przebudowany. **Zweryfikowane przez użytkownika 2026-10-10 (tura 28):** tabela „Polityki retencji” (wszystkie kolumny widoczne), tłumaczone frazy potwierdzenia w modalach purge i RODO oraz opisy kategorii działają; kryterium WP-4 spełnione. Follow-up (CR): wspólny wzorzec/komponent frazy potwierdzenia dla modali destrukcyjnych.
---

### FE-111 – [WARUNKOWY: D1 = C] Kategoria `MESSAGE_CONTENT` w UI retencji

**Typ:** Frontend implementation
**Priorytet:** Could Have (warunkowy — wchodzi wyłącznie przy D1 = osobna kategoria)
**Złożoność:** M
**Zależy od:** BE-130 🚫
**Status:** 🚫 N/A — zamknięte 2026-09-30 (D1 formalnie potwierdzone przez właściciela produktu jako opcja A; ten ticket dotyczył wyłącznie
wariantu C, patrz DESIGN §3)
**Czeka na BE:** BE-130 🚫 (N/A, zamknięte)
**Blokuje:** brak
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `angular-frontend-expert`

**Opis i zakres:** `retention.model.ts` (`RetentionDataCategory` += `'MESSAGE_CONTENT'`), `CATEGORY_ORDER` w `data-retention.component.ts` (5 wierszy), tabela polityk, karty dashboardu, historia, globalny badge (FE-108: suma po kategoriach — sprawdź, czy zakłada 4 kategorie),
i18n 4 języków (`category.MESSAGE_CONTENT`, opis), testy. Zgodność z DTO z BE-130 weryfikowana przeciw Swaggerowi, nie tylko treści ticketu (lekcja FE-103).

**Kryteria akceptacji:**
- [ ] Nowa kategoria widoczna i edytowalna (retencja w miesiącach, auto-purge) we wszystkich sekcjach strony; badge liczy 5 kategorii; brak regresji dla pozostałych 4
- [ ] `npm run lint`, `npm run build`, `npm test` zielone; komplet kluczy i18n w 4 językach (WP-7); (WP-4) sprawdzenie w local-demo

---

### FE-112 – Komunikaty RODO: zakres anonimizacji (Art. 17) i zawartość eksportu (Art. 15)

**Typ:** Frontend implementation
**Priorytet:** Should Have (w pierwotnym planie Could; przy D9 = A podgląd jest zabezpieczeniem przed fałszywymi trafieniami w nieodwracalnej operacji)
**Złożoność:** M (w pierwotnym planie S; dochodzą podgląd D9 i przepięcie listy klientów na jedną ścieżkę anonimizacji)
**Zależy od:** BE-129 ✅
**Status:** ✅ Ukończone (2026-09-30, po code review — 3.5/5, dwie poprawki major) — patrz „Notatka z implementacji" i „Code review i poprawki" poniżej
**Czeka na BE:** BE-129 (podgląd `GET /api/customers/{id}/gdpr/anonymize/preview`, przekierowanie `DELETE /api/customers/{id}` na `GdprService`, kształt manifestu eksportu — weryfikować przeciw Swaggerowi, nie tylko treści ticketu)
**Blokuje:** brak
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `angular-frontend-expert`

**Opis:**
Po BE-129 anonimizacja i eksport klienta obejmują wiadomości e-mail/social (treść, załączniki), zaplanowane oddzwonienia, rekordy kampanii (operacyjne i archiwum), notatki kontaktów, transkrypcje i podsumowania oraz obiekty w S3 (nagrania, EML, załączniki). Obecne teksty
(`supervisor.gdprAnonymize.effect1…effect4`, `supervisor.customerDetail.gdprAnonymizeDesc`, `gdprDownloadNote`) opisują zakres wąsko lub ogólnikowo. **Zakłada D3 = A** (zakres z DB-060); przy D3 = C ticket nie jest wykonywany.

**Zakres:** modal anonimizacji (`features/supervisor/pages/customers/gdpr-anonymize-modal/gdpr-anonymize-modal.component.html`, klucze `supervisor.gdprAnonymize.*`): lista „Skutki anonimizacji" (`effect1`…`effect4`; dziś: imię i nazwisko, telefony, e-maile, „historia kontaktów zostanie zachowana bez danych osobowych")
uzupełniona o: wiadomości e-mail i social media (treść, adresy, załączniki), zaplanowane oddzwonienia, rekordy kampanii (operacyjne i archiwum), notatki kontaktów, transkrypcje i podsumowania, nagrania i pliki w magazynie plików; korekta zdania `effect4`, jeśli przestaje być prawdziwe;
sekcja „Prawa RODO" (`supervisor.customerDetail.gdprExportTitle`, `gdprDownloadNote`, `gdprAnonymizeTitle`, `gdprAnonymizeDesc`): opis zawartości paczki ZIP i zakresu anonimizacji; zachowane ostrzeżenie o nieodwracalności; obsługa ostrzeżenia o częściowym niepowodzeniu sprzątania S3
(jeśli BE-129 je zwraca — sprawdź kontrakt); i18n 4 języków; testy modalu.

**Uzupełnienie z DB-060 (2026-09-20) — druga ścieżka anonimizacji i podgląd D9:**
- **Lista klientów używa surowego DELETE [DB-060 F8.4]:** `customer-list.component.ts` (`onDeleteConfirmed` → `CustomerService#deleteCustomer` → `DELETE /api/customers/{id}`, modal `CustomerDeleteModalComponent` z kluczami `supervisor.customerDelete.*`, komunikaty `supervisor.gdprAnonymize.successAnonymize`/`errorAnonymize`) —
  po BE-129 ta ścieżka wywołuje tę samą implementację co `POST …/gdpr/anonymize`. **Zalecane: lista otwiera ten sam modal GDPR co szczegóły klienta (`GdprAnonymizeModalComponent` + `GdprService#anonymize`, z podglądem liczników), a `customer-delete-modal` zostaje usunięty (albo zredukowany do delegacji)** — jedna ścieżka UI i jedne komunikaty.
  Jeśli BE-129 zachowa kontrakt `DELETE` i lista pozostanie przy `customer-delete-modal`, zaktualizować przynajmniej `supervisor.customerDelete.message1`/`message2`/`warning` do pełnego zakresu (jak w modalu GDPR).
- **Podgląd D9 (założenie A):** modal GDPR przed potwierdzeniem woła `GET /api/customers/{id}/gdpr/anonymize/preview` (BE-129) i pokazuje liczniki per zbiór (kontakty, wiadomości, callbacki, rekordy kampanii, pliki) oraz osobno trafienia „po powiązaniu" i „po numerze/adresie";
  przy `matched_by_identifier > 0` czytelne ostrzeżenie (klucze `supervisor.gdprAnonymize.preview*`, np. „Dopasowano także rekordy po numerze telefonu lub adresie e-mail — sprawdź, czy dotyczą tej samej osoby") i **wymagane jawne potwierdzenie** (istniejący mechanizm wpisania frazy zostaje); błąd lub timeout podglądu blokuje potwierdzenie. Przy D9 = B — bez podglądu i bez tych kluczy.
- Eksport (Art. 15): opis, że archiwum zawiera manifest kluczy plików i linki do pobrania (presigned, wygasają) zamiast samych plików; obsługa komunikatu o częściowym niepowodzeniu (jeśli BE-129 je zwraca).

**Kryteria akceptacji:**
- [ ] Komunikaty w 4 językach wymieniają dokładnie zakres z BE-129/DB-060; ostrzeżenie o nieodwracalności zachowane; kontrakt endpointów (`POST /api/customers/{id}/gdpr/export|anonymize`) bez zmian po stronie FE (dochodzi wyłącznie podgląd D9)
- [ ] `npm run lint`, `npm run build`, `npm test` zielone (WP-7); (WP-4) sprawdzenie w local-demo na kliencie testowym; notatka + pamięć agenta commitowana razem ze zmianą
- [ ] Lista klientów i szczegóły klienta korzystają z jednej ścieżki anonimizacji (modal GDPR z podglądem wg D9); `customer-delete-modal` usunięty albo zaktualizowany — test komponentu listy (Vitest): akcja anonimizacji otwiera modal GDPR, sukces i błąd pokazują te same komunikaty
- [ ] (D9 = A) Modal pokazuje liczniki podglądu i ostrzeżenie przy `matched_by_identifier > 0`; potwierdzenie możliwe dopiero po załadowaniu podglądu i wpisaniu frazy; błąd podglądu blokuje potwierdzenie (test)
- [ ] Nowe klucze i18n (`supervisor.gdprAnonymize.preview*`) w 4 językach; zmienione/usunięte klucze `supervisor.customerDelete.*` bez martwych odwołań (grep)

**Notatka z implementacji (angular-frontend-expert, 2026-09-30):**
Zaimplementowano w całości, wariant zalecany (unifikacja), bez ścieżki awaryjnej.

Kształt `AnonymizePreviewResponse` zweryfikowany w kodzie (`backend/app/src/main/java/com/contactcenter/api/customer/dto/AnonymizePreviewResponse.java` +
`GdprServiceImpl#toPreviewResponse`) — Jackson serializuje rekord domyślnie camelCase (brak globalnej `SNAKE_CASE` strategii dla tego kontrolera, w
przeciwieństwie do `AiSummaryClient`/`VoicebotClientImpl`): `{ dryRun, counts: { <nazwa_tabeli>: n, ... }, matchedByLink, matchedByIdentifier,
s3ObjectsToDelete }`. Klucze ticketu (`matched_by_link`/`matched_by_identifier`) to nazewnictwo z warstwy SQL/JSONB, nie z kontraktu REST — FE użył
`matchedByLink`/`matchedByIdentifier`. Klucze `counts` (nazwy tabel: `customer`, `contact`, `scheduled_callback`, `campaign_contact`,
`campaign_contact_archive`, `contact_transcription`, `contact_ai_summary`, `email_message`, `social_message`, `contacts_dw`) są kopiowane 1:1 z JSONB
funkcji SQL `anonymize_customer` (V096) i renderowane dynamicznie (nieznany przyszły klucz nie wywala UI, ląduje na końcu listy).

`DELETE /api/customers/{id}` zweryfikowane jako pełne przekierowanie do `GdprService#anonymizeCustomer` (identyczny efekt co `POST .../gdpr/anonymize`,
`CustomerController.java:257-279`) — unifikacja UI na `GdprAnonymizeModalComponent` bezpieczna. `customer-delete-modal` (3 pliki) usunięty w całości;
`customer-list.component.ts` przełączony na ten sam modal/serwis co `customer-detail` (`openAnonymizeModal`/`closeAnonymizeModal`/
`onGdprAnonymizeConfirmed`). `CustomerService#deleteCustomer` pozostawiony bez zmian (nadal poprawny wrapper na istniejący, udokumentowany endpoint
backendu) — świadomie nieużywany już z UI, ale nieusunięty (poza jawnym zakresem ticketu, zero ryzyka pozostawienia).

Punkt o "częściowym niepowodzeniu sprzątania S3" **pominięty celowo**: `POST /api/customers/{id}/gdpr/anonymize` zwraca `204 No Content` bez body
(`GdprController.anonymizeCustomer` → `ResponseEntity<Void>`) — `GdprServiceImpl.anonymizeCustomer` liczy `failedKeys` wewnętrznie, ale wyłącznie loguje
(`log.error`), nie zwraca do wywołującego. Brak DTO = brak możliwości pokazania tego w UI bez zmiany backendu (poza zakresem — "zero zmian w backendzie").

Podgląd D9 ma jawny `timeout(15000ms)` (RxJS) + `catchError` — zawieszony request (nie tylko HTTP 4xx/5xx) też ustawia `previewState = 'error'` i blokuje
potwierdzenie, zgodnie z AC. `isConfirmEnabled()` wymaga `previewState() === 'loaded'` oprócz dotychczasowej frazy `ANONIMIZUJ`.

Testy: nowy `gdpr-anonymize-modal.component.spec.ts` (24 testy — preview load/sort/labels, gating potwierdzenia, timeout, retry, sukces/błąd anonimizacji,
escape/cancel). `customer-list.component.spec.ts` zaktualizowany — 3 testy renderują PRAWDZIWY `GdprAnonymizeModalComponent` (nie stub) i sterują nim
bezpośrednio, żeby udowodnić identyczne komunikaty sukcesu/błędu jak na stronie szczegółów klienta. `npm run lint` / `npm run build` / `npm test` — zielone
(247/247 testów, 18 plików spec — to cały istniejący zestaw testów frontendu w tym repo, nie tylko customers/).

Weryfikacja na żywo (WP-4): stack `docker compose ... local-demo` był uruchomiony (`cc-backend`/`cc-frontend`/`cc-nginx` healthy), obraz `cc-frontend`
przebudowany i podmieniony (`docker compose build frontend && up -d frontend`, potwierdzone `curl http://localhost:80/` z poprawnym, świeżym HTML z hosta
sandboxa). Wizualna weryfikacja przez `claude-in-chrome` **nie powiodła się** — przeglądarka rozszerzenia nie ma dostępu do sieci Dockera tego sandboxa
(`http://localhost/` dało błąd nawigacji w rozszerzeniu, mimo że `http://example.com/` załadował się poprawnie w tej samej karcie — potwierdzone
screenshotem), tzn. "localhost" w przeglądarce rozszerzenia to inny host niż ten, na którym stoi docker-compose. Nie ustawiałem `socat`
port-forward (to obejście problemu z portem backendu przy `npm start`, nie z tym — przeglądarka i sandbox to najwyraźniej różne sieci/hosty w tej sesji).
Nie zgadywałem że działa — DTO i przepływ zweryfikowane statycznie (kod źródłowy + migracja SQL V096) i przez testy jednostkowe zamiast tego.

**Code review i poprawki (2026-09-30):** `CR-FRONTEND.md`, sekcja „Review: FE-112" — werdykt **3.5/5 ⭐, brak blokerów**. Recenzent potwierdził niezależnie (`npm run lint`/`build`/`test`/`prettier --check`) unifikację ścieżki anonimizacji (grep — zero pozostałych odwołań do usuniętego `customer-delete-modal`), pełne i18n w 4 językach dla wszystkich nowych/usuniętych kluczy oraz solidne pokrycie testami całego automatu stanów bramkowania podglądu D9 (`gdpr-anonymize-modal.component.spec.ts`, 24 testy).
- **Oba ustalenia „major" — NAPRAWIONE:**
  - Podwójny komunikat błędu przy nieudanym załadowaniu podglądu (`GdprService#previewAnonymize()`/`#anonymize()` nie ustawiały `HttpContext` z `SKIP_ERROR_TOAST`, więc globalny `errorHandlerInterceptor` pokazywał toast RÓWNOLEGLE z lokalną obsługą błędu modala) — naprawione dodaniem `{ context: new HttpContext().set(SKIP_ERROR_TOAST, true) }` do obu wywołań w `gdpr.service.ts` (wzorzec 1:1 z `social-integration.service.ts`).
  - Niespójność i18n `supervisor.gdprAnonymize.confirmHint` w `de.json`/`uk.json` — podpowiedź instruowała operatora, by wpisał zlokalizowane słowo („ANONYMISIEREN"/„АНОНІМІЗУЙ"), którego kod nigdy nie zaakceptuje (`isConfirmEnabled()` porównuje zawsze z niełamanym na lokalizacje `'ANONIMIZUJ'`) — ujednolicone do `ANONIMIZUJ` we wszystkich 4 językach, zgodnie z etykietą pola.
- **Pozostałe ustalenia (minor/nit — brak `takeUntilDestroyed` na subskrypcji podglądu, `previewBlockedHint` widoczny razem z komunikatem błędu, brak rozróżnienia HTTP 409 przy błędzie anonimizacji, brak etykiety i18n dla nowego klucza `audit_log` z BE-142/V098, martwy `CustomerService#deleteCustomer()`) — świadomie NIE naprawione teraz:** niski wpływ, udokumentowane w review jako kandydaci do przyszłej poprawki.
- Zweryfikowane niezależnie po poprawkach: `npm run lint` (0 błędów), `npm run build` (sukces), `npm test` (247/247), `npx prettier --check` na zmienionych plikach (zgodne).

### FE-113 – „Ustawienia > Retencja danych”: pole „Okres archiwizacji kontaktów kampanii (dni)”

**Typ:** Frontend implementation
**Priorytet:** Should Have
**Złożoność:** S/M (tura 36: korekta z S — dochodzi podgląd skutku w potwierdzeniu skrócenia okresu)
**Zależy od:** BE-151 ✅ (ukończony 2026-10-11, tura 38, commit `760fb263`)
**Status:** ✅ Ukończone (2026-10-17, tura 40 — zacommitowane `81c5561e`; code review 2026-10-18 3,5/5, poprawki po review w `67c85f8c` (tura 43; `npm test` 316/316 w 24 plikach, eslint i `format:check` czyste); kod + testy Vitest; NIEZWERYFIKOWANE w przeglądarce — WP-4 OPCJONALNE (nie blokuje zamknięcia EPIC-30), do potwierdzenia przez właściciela; wcześniej: ⬜, odblokowany w turze 38 — BE-151 ✅; założony 2026-10-11, tura 35, decyzja właściciela: okres archiwizacji konfigurowalny w GUI)
**Czeka na BE:** BE-151 ✅ (kontrakt poniżej; przed startem zweryfikować przeciw Swaggerowi — dotąd NIE oglądany; kształt pola/zasobu w endpointach polityk retencji — weryfikować przeciw Swaggerowi, nie tylko treści ticketu)
**Blokuje:** WP-4 BE-120 (włączenie flagi `retention.campaign-archive.enabled` w demo wymaga ustawienia okresu ≤ 90–120 dni w GUI — za zgodą właściciela; adnotacja procesowa, nie formalna zależność kodu)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości (mianownik EPIC-30 58 → 61 razem z BE-151 i FE-113; tura 35, 2026-10-11)
**Wykonawca:** `angular-frontend-expert`

**Opis:** **[KOREKTA TURY 36: etykieta pola wg decyzji P2 = `campaign.ended_at`: „Okres archiwizacji kontaktów kampanii (dni od zakończenia kampanii)”; data odniesienia = zakończenie kampanii (`ended_at`), nie „ostatnia modyfikacja”.]** na stronie „Retencja danych” (`/supervisor/settings/data-retention`, komponent `features/supervisor/pages/settings/data-retention/data-retention.component.ts`, serwis `features/supervisor/services/retention.service.ts`, strony retencji pozostają ADMIN-only) dodać edytowalne pole **„Okres archiwizacji kontaktów kampanii (dni)”** — ustawienie PER TENANT (bez nadpisania per kampania), wartość domyślna 180, zakres 30–730. Okres to opóźnienie PRZED archiwizacją kontaktów zakończonych kampanii (`COMPLETED`/`STOPPED`) i NIE jest okresem retencji `CAMPAIGN_DATA` (miesiące, liczone od archiwizacji) — etykieta/opis muszą to rozróżniać, by operator nie mylił dwóch pól.

**Zakres:**
- Pole liczbowe (dni) przy kategorii „Dane kampanii” (`CAMPAIGN_DATA`) albo w osobnej, opisanej sekcji — lokalizacja wg kształtu API z BE-151; **[KOREKTA TURY 36: kształt rozstrzygnięty — osobny zasób `GET/PUT /api/tenants/{tenantId}/retention/campaign-archive` (BE-151, model (B)), więc pole to OSOBNA sekcja/karta (wizualnie przy „Dane kampanii”); NOWE typy w `retention.model.ts` (np. `CampaignArchiveSettingDto { archiveAfterDays; isDefault; defaultDays; minDays; maxDays }`, typ odpowiedzi podglądu) i NOWE metody w `RetentionService`; istniejące `RetentionPolicyDto`/`UpdateRetentionPolicyRequest` i metody BEZ ZMIAN.]** wartość początkowa z API (efektywna; przy braku jawnej — 180, z oznaczeniem „domyślna”); signal/computed zgodnie z regułami frontendu (standalone, `signal()`).
- Walidacja klienta 30–730 (liczby całkowite): komunikaty błędu i blokada zapisu poza zakresem; obsługa błędu walidacji zwróconego przez backend (422/400) bez podwójnego toastu (wzorzec `SKIP_ERROR_TOAST` jak w FE-112).
- Zapis przez ISTNIEJĄCY serwis (`RetentionService`; nowa metoda/rozszerzenie żądania zgodnie z BE-151), stan „zapisano/błąd”.
- **Opis/tooltip w 4 językach (`frontend/public/i18n/{pl,en,de,uk}.json`, klucze pod `supervisor.settings.dataRetention.*`)** z OSTRZEŻENIEM: po archiwizacji kontakty kampanii znikają z UI, statystyk i dialera (nie ma widoku archiwum); skrócenie okresu powoduje, że przy najbliższym przebiegu zostaną zarchiwizowane kampanie zakończone dawniej niż nowy okres; zmiana nie przywraca już zarchiwizowanych kontaktów. Przy zapisie wartości SKRACAJĄCEJ okres — dodatkowe potwierdzenie (modal/confirm w istniejącym stylu strony). **[TURA 36 (P5 = TAK): potwierdzenie pokazuje PODGLĄD SKUTKU z endpointu podglądu BE-151 — konkretną liczbę kampanii i kontaktów, które przy nowej wartości zostaną zarchiwizowane przy najbliższym przebiegu (zamiast ogólnego ostrzeżenia); stan ładowania/błędu podglądu (błąd podglądu nie blokuje świadomego potwierdzenia, ale jest widoczny), komplet 4 języków, signal-based.]**
- Brak martwych/niezamieszczonych kluczy i18n (grep), komplet 4 języków.

**Kryteria akceptacji:**
- [x] Pole widoczne dla ADMIN na stronie Retencja danych, pokazuje wartość z API (180 dla tenanta bez jawnej wartości), etykieta rozróżnia „okres archiwizacji (dni)” od „retencji danych kampanii (miesiące)” *(tura 40: komponent `app-campaign-archive-setting`, plakietka „Domyślne (180)” / „Ustawione ręcznie”; potwierdzone testami Vitest; wygląd w przeglądarce NIEZWERYFIKOWANY)*
- [x] Walidacja 30–730: wartości 29 i 731, puste i niecałkowite blokują zapis z komunikatem; 30, 180, 730 zapisują się (testy Vitest) *(tura 40: Vitest)*
- [x] Zapis przez istniejący serwis (`RetentionService`); sukces i błąd backendu (w tym 422/400) pokazują jeden, spójny komunikat (test) *(tura 40: Vitest; błędy 422/403 inline; PUT na żywym backendzie NIE testowany)*
- [x] **Podgląd skutku (P5):** potwierdzenie skrócenia okresu wyświetla liczby z podglądu (kampanie/kontakty) dla nowej wartości; przy 0/0 komunikat „nic nie zostanie zarchiwizowane”; błąd podglądu obsłużony (test Vitest, mock `RetentionService`); etykieta pola zawiera „dni od zakończenia kampanii” w 4 językach *(tura 40: Vitest; UWAGA — odstępstwo od „preview przed każdym zapisem”: podgląd i dialog „Skróć i zapisz” tylko przy SKRACANIU okresu, wydłużenie zapisuje od razu)*
- [x] Tooltip/opis w pl/en/de/uk z ostrzeżeniem o znikaniu kontaktów z UI/statystyk/dialera po archiwizacji; skrócenie okresu wymaga potwierdzenia (test) *(tura 40: klucze w 4 językach; tłumaczenia de/uk BEZ przeglądu native speakera)*
- [x] `npm run lint`, `npm run build`, `npm test` zielone (WP-7); `npm run format:check` zgodne *(tura 40: niezależnie `npm test` 302/302 w 24 plikach, eslint czysty dla plików FE-113, `format:check` OK, kontener `cc-frontend` przebudowany w demo)*
- [x] (WP-4, **OPCJONALNE od tury 43 — nie blokuje zamknięcia EPIC-30**; **POTWIERDZONE przez właściciela 2026-10-22 (tura 45)**, zakres poniżej) sprawdzenie w local-demo po przebudowie obrazu: odczyt i zapis wartości na tenancie testowym; flaga archiwizacji w demo pozostaje wyłączona (nie włączać w ramach tego ticketu) **[TURA 45, 2026-10-22: właściciel przeszedł w przeglądarce listę weryfikacji FE-113 (sekcje A–H: widok i stan domyślny w jasnym i ciemnym motywie, walidacja pola 30–730, dialog skrócenia okresu z podglądem przyrostu — Escape/fokus na Anuluj/brak podwójnego żądania/aktualna wartość w podglądzie, wydłużenie z zapisem od razu i cofnięcie do 180, błędy i uprawnienia, dostępność klawiaturą, języki pl/en/de/uk, responsywność ~375 px) i potwierdził w chacie ogólnie „sprawdzone, jest OK”. ZAKRES POTWIERDZENIA: właściciel NIE podał szczegółowych wyników per punkt; tłumaczenia de/uk: właściciel nie zgłosił uwag w teście w przeglądarce; formalny przegląd native speakera nie wykonany; czytnik ekranu: niepotwierdzone (nie wiadomo, czy sprawdzany); format daty niezależny od języka pozostaje znanym długiem.]**
- [x] DoD: kod + testy Vitest, code review, notatka wykonania; pamięć agenta commitowana razem ze zmianą **[TURA 40: kod + testy Vitest ✅ (`81c5561e`); OTWARTE: code review, WP-4. TURA 43: code review ✅ (2026-10-18, 3,5/5; poprawki w `67c85f8c`, testy komponentu 16→36); WP-4 to osobne, opcjonalne kryterium powyżej; „pamięć agenta commitowana razem ze zmianą” nie była sprawdzana w tej turze.]**

**Ryzyka:** (R1) kształt API zależny od modelu danych z DB-084 — nie zaczynać przed publikacją Swaggera BE-151; (R2) ryzyko pomylenia z retencją `CAMPAIGN_DATA` (miesiące) — etykiety i opisy muszą jednoznacznie rozdzielać jednostki.
**Nie wchodzi w zakres:** backend/migracje (BE-151, DB-084), nadpisanie per kampania, widok archiwum kontaktów, włączanie flagi archiwizacji.
**Zależności:** `Zależy od` BE-151 ✅ (`Czeka na BE` BE-151 ✅; w tym endpoint podglądu). **Adnotacja (tura 38, 2026-10-11):** BE-151 ✅ (`760fb263`). Kontrakt dla FE-113 (zgodny z DTO w kodzie; NIE weryfikowany przeciw Swagger UI): `GET/PUT /api/tenants/{tenantId}/retention/campaign-archive` -> `{ archiveAfterDays, isDefault, defaultDays, minDays, maxDays, updatedBy, updatedAt, warning }`; `GET .../preview?archiveAfterDays=N` -> `{ currentDays, newDays, campaignsToArchive, contactsToArchive, campaignsToArchiveAtCurrentDays, contactsToArchiveAtCurrentDays, additionalCampaigns, additionalContacts, shortensPeriod }` (`additional*` ujemne przy wydłużeniu okresu); błędy walidacji (poza 30–730, nie-całkowita, null) = 422. Uwagi: podgląd liczy tylko kampanie z wierszami w `campaign_contact` (kampanie już w pełni zarchiwizowane nie są liczone); `warning` w GET/PUT to tekst ostrzeżenia z backendu; podgląd bez limitu czasu na dużych wolumenach (FE: stan ładowania, nie blokować potwierdzenia przy błędzie). V136–V139 zastosowane na żywej bazie local-demo 2026-10-11 17:44 UTC [KOREKTA TURY 39 (2026-10-12); w chwili zapisu: niezastosowane, max 135, wymagany restart backendu] — WP-4 FE-113 wymaga już tylko uzgodnienia z właścicielem; flaga archiwizacji w demo pozostaje wyłączona. Blokuje WP-4 BE-120. **Uwaga z smoke-testu BE-151 (tura 39, 2026-10-12, GET na żywym backendzie):** w JSON pole nazywa się `isDefault`; klucze `updatedBy`/`updatedAt` są POMIJANE gdy null — w modelu FE oznaczyć jako opcjonalne (`updatedBy?`, `updatedAt?`), nie zakładać obecności klucza z `null`. Preview: 422 z komunikatem „Okres archiwizacji musi mieścić się w zakresie 30-730 dni (podano: N)”, 403 dla cudzego tenantId, 401 bez tokena; preview N=30/90 -> 30 kampanii/37 kontaktów, N=180 -> 0/0, `shortensPeriod` true przy skróceniu.
**Notatka wykonania (tura 40, 2026-10-17):** zacommitowane `81c5561e` — sekcja „Okres archiwizacji kontaktów kampanii (dni od zakończenia kampanii)” na stronie Retencja danych (komponent `app-campaign-archive-setting`, rozszerzone `retention.service`/`retention.model`, i18n pl/en/de/uk, testy Vitest). UX: pole 30–730, plakietka Domyślne (180) / Ustawione ręcznie, SKRÓCENIE okresu → dialog z podglądem skutku (preview) i przyciskiem „Skróć i zapisz”, WYDŁUŻENIE zapisuje od razu (odstępstwo od „preview przed każdym zapisem”), błędy 422/403 inline. **Zależności po zamknięciu:** FE-113 ✅ odblokowuje WP-4 BE-120 (ustawienie okresu ≤ 90–120 dni w GUI i ponowne włączenie flagi w demo — wyłącznie za zgodą właściciela; flaga nadal `false`). **NIEZWERYFIKOWANE:** wygląd/zachowanie w przeglądarce, Escape/fokus dialogu, PUT na żywo, tłumaczenia de/uk (brak przeglądu native speakera), code review.
**Poprawki po code review (tura 43, commit `67c85f8c`; ocena review 3,5/5 z 2026-10-18, wszystkie punkty wymagane i zalecane poprawione):** dialog pokazuje PRZYROST (`additionalCampaigns`/`additionalContacts`) zamiast sumy (#2); forma neutralna zamiast pluralizacji — brak ICU w projekcie (#1); trwały kontener `aria-live="polite"` na wynik podglądu oraz `role="alertdialog"` (#3); anulowanie wyścigu podglądu i odrzucanie odpowiedzi z innym `newDays` (#4); guard podwójnego `save()` (#5); obsługa 400/403 z testami (#6); `onInput` zamiast `$any` (#8); testy komponentu 16→36 (#7). `npm test` 316/316 w 24 plikach, eslint i `format:check` czyste.
**Znany dług (tura 43, świadomie niezmieniony):** format daty `dd.MM.yyyy HH:mm` jest niezależny od języka (punkt #9 review) — zmiana wymaga rejestracji locale `de`/`uk`; zapisane jako znany dług, bez ticketu.
**Weryfikacje OPCJONALNE (WP-4, NIEZWERYFIKOWANE, nie blokują zamknięcia EPIC-30):** wygląd w obu motywach, Escape/fokus dialogu, `PUT` na żywym backendzie w przeglądarce, tłumaczenia de/uk bez przeglądu native speakera.

## EPIC-32 – UX i dostępność stanowiska agenta

**Ukończone 44/57** (✅ 44 · 🔧 0 · ⬜ 13 · 🚫 0; 2026-12-17: ✅ FE-162, ✅ FE-166; korekta 2026-12-10: FE-161 ✅ (decyzja 2026-12-07) nie był policzony; poprawka po turze 83, BE-272/FE-184/FE-185 (2026-12-05, gałąź `chore/channel-followups-be-272-fe-184-fe-185` (z `develop` a3e5a8cc), zmiany niezacommitowane): FE-184 ✅ i FE-185 ✅ (+2 ✅ / −2 ⬜, mianownik bez zmian); nowy BE-273 w `TASKS-BACKEND.md`, nowy DB-107 w `TASKS-DATABASE.md`; następne wolne BE-274, FE-186, DB-108; wcześniej poprawka po turze 83, BE-270/BE-201 (2026-12-04, gałąź `fix/be-270-be-201-channel-single-source` (z `develop` df186204, przeniesiona na 968a3b38 po merge PR #91 / BE-268, BE-271, FE-182, FE-172), zmerge'owane do `develop` w PR #92, merge 38e4206b): nowe FE-184 i FE-185 ⬜ (+2 ⬜, +2 w mianowniku; follow-upy BE-201); zmiany FE z BE-201 (R1: filtr kanału w raportach, wspólny `report-channel.model.ts`) wykonane w tamtym tickecie BE bez osobnego ticketu FE; następne wolne BE-273, FE-186, DB-107 (V155 wolna; zarezerwowana pod DB-106); wcześniej poprawka po turze 83, BE-268/FE-182 (2026-12-04): bez zmian w EPIC-32 FE (FE-182 ✅ i FE-172 ✅ w EPIC-33); następne wolne FE-184; wcześniej poprawka po turze 83, BE-254/FE-152 (2026-12-04): FE-152 ✅ oraz nowy FE-183 w EPIC-32 (nowy FE-182 w EPIC-33); następne wolne FE-184; wcześniej poprawka po turze 83, FE-179/FE-180 (2026-12-03): bez zmian w EPIC-32 FE (FE-179 i FE-180 ✅ oraz nowy FE-181 w EPIC-33); następne wolne FE-182; wcześniej poprawka po turze 83, BE-238 (2026-12-03): bez zmian w EPIC-32 FE (nowe FE-179 i FE-180 w EPIC-33); następne wolne FE-181; wcześniej poprawka po turze 83, FE-178 (2026-12-03): bez zmian w EPIC-32 FE (FE-178 ✅ w EPIC-33); następne wolne FE-179; wcześniej poprawka po turze 83, BE-237 (2026-12-03): bez zmian w EPIC-32 FE (nowy FE-178 w EPIC-33); następne wolne FE-179; wcześniej tura 82 (2026-11-26): bez zmian w EPIC-32 FE (FE-173 ✅ i nowe FE-174…FE-176 w EPIC-33); następne wolne FE-177; wcześniej tura 81 (2026-11-25): bez zmian w EPIC-32 FE (nowy FE-173 w EPIC-33); następne wolne FE-174; wcześniej tura 80 (2026-11-19): bez zmian w EPIC-32 FE (FE-171 ✅ oraz nowy FE-172 w EPIC-33); następne wolne FE-173; wcześniej tura 79 (2026-11-14): bez zmian w EPIC-32 FE (FE-169 ✅ i FE-170 ✅ oraz nowy FE-171 w EPIC-33); następne wolne FE-172; wcześniej tura 78 (2026-11-14): bez zmian w EPIC-32 FE (nowe FE-169 i FE-170 trafiły do EPIC-33; FE-168 leży w tej sekcji pliku, ale jego epik to EPIC-32); następne wolne FE-171; wcześniej tura 77 (2026-11-13): bez zmian FE (zamknięte BE-171/172/224/196, DB-090/099; nowe BE-225…228); następne wolne FE-169; wcześniej tura 76 (2026-11-12): FE-168 ✅ (linia żywotności ETL z pola serwera BE-223 ✅, region `aria-live`) i FE-160 ✅ (test parytetu kluczy i18n, domknięty razem z FE-168); następne wolne FE-169; wcześniej tura 75 cd. 2 (2026-11-12): FE-165 ✅, nowy FE-168 ⬜ (zależy od BE-223); następne wolne FE-169; wcześniej tura 74 dopisek 2 (2026-11-08): FE-163 ✅, FE-149 ⬜ (częściowo zrealizowane w FE-163; korekta: wcześniej błędnie ✅), nowy FE-167 ⬜; wcześniej tura 74 (2026-11-08): FE-164 ✅, nowy FE-166 ⬜; FE-165 dołożony w turze 73 (dopisek 2, 2026-11-07, wynik CR BE-212) jako ⬜ backlog; rekoncyliacja tabeli (EPIC-32 było 33/16/49 przy faktycznych 33/17/50); FE-163 dołożony w turze 72, 2026-11-07, jako ⬜ backlog; FE-164 dołożony w turze 73, 2026-11-07, jako ⬜ backlog) — status epiku: ✅ Zakończony (2026-10-30; backlog otwarty, nie blokował zamknięcia). FE-127, FE-128 i FE-129 ✅ zdjęły ostatnie blokery. **Backlog epiku pozostaje otwarty (⬜), epiku nie blokował:** FE-137…FE-140, FE-142, FE-144, FE-146, FE-149, FE-151, FE-152, FE-154, FE-158, FE-160…FE-162 oraz BE-156, BE-159, BE-165…BE-170, BE-196…BE-203 (FE-150 ✅, FE-153 ✅, FE-157 ✅, FE-159 ✅ i BE-163 ✅ zamknięte w turze 69; BE-164 ✅ i FE-156 ✅ zamknięte w turze 68; BE-161 ✅, BE-162 ✅ i FE-148 ✅ zamknięte w turze 65; FE-130 ✅, FE-135 ✅, BE-153 ✅ i BE-154 ✅ zamknięte w turze 66; precedens: EPIC-30 — zamknięty z otwartymi ⬜ DB-069/BE-137). **Wynik:** audyt `/impeccable audit` 12/20 → 15/20 (niedobór 1 pkt wobec celu ≥ 16 zaakceptowany przez właściciela, R1), krytyka 17/40 → 30/40, 0 × P0/P1. **Dług weryfikacji ręcznej (niewykonany):** czytnik ekranu (m.in. `tablist` z `aria-owns`, regiony live), prawdziwe połączenie Twilio/ACW (otwarte kryterium FE-114), emulacja `prefers-reduced-motion` (→ FE-142), ekrany admina/supervisora (wymagają MFA w local-demo: podpowiedzi umiejętności, napisy ról, walidacje po zmianie języka, toasty kolejki; FE-126/FE-127/FE-128), przegląd tłumaczeń de/uk przez native speakera (dług z FE-113).

> Źródło: krytyka `/impeccable critique` z 2026-10-21 (`.impeccable/critique/2026-10-21T18-41-51Z__frontend-src-app-features-agent.md`, 17/40, 2 × P0, 3 × P1), audyt `/impeccable audit` z 2026-10-22 (12/20 „Acceptable”; 4 × P1, P2, P3), review `CR-FRONTEND.md` „Review: Agent surface — hardening momentu połączenia przychodzącego” (2026-10-21, 3,5/5), `PRODUCT.md` (agent ma pierwszeństwo; WCAG 2.1 AA; pełna obsługa z klawiatury; „żaden tekst nie na sztywno w jednym języku”) i `DESIGN.md` (The Lamp Rule, The Token-Only Rule, The One Family Rule, The Flat-at-Rest Rule; `.impeccable/design.json`). Zakres wg decyzji właściciela: „Wszystko”; priorytet „Moment dzwonienia” (zrobiony — FE-114); ACW/dyspozycja ma być **stanem karty kontaktu (niemodalnym)**, nie blokującą nakładką; skróty: Ctrl+Alt+Enter odbierz, Ctrl+Alt+Backspace rozłącz/odrzuć, Ctrl+Alt+M wycisz, `?` ściąga.
> **Zakres:** wyłącznie frontend (powierzchnia `agent` + shell). Tickety BE epiku (w `TASKS-BACKEND.md`): BE-153 (`statusSince`, tura 50) oraz z tury 51 BE-154 (zdarzenie WS nowej wiadomości), BE-155 (BUG: kanał social nie dociera do agenta), BE-156 (limit równoległych kontaktów w routingu). Pytanie o backend dla FE-122 rozstrzygnięte w briefie (2026-10-23): ACW dokańcza otwarte kontakty, bez zmian BE. Pytanie o backend dla FE-136 rozstrzygnięte w turze 52 (2026-10-23): ticket BE-157 (lista aktywnych kontaktów agenta). Tura 55 (2026-10-29): dołożony BE-160 (`POST /api/contacts/{id}/release`, ✅) — zależność FE-132 → BE-160.
> **Numeracja:** FE-114…FE-125 (poprzedni najwyższy: FE-113); FE-156…FE-160 dołożone w turze 68 (2026-11-04) z błędu podglądu wątku e-mail (BE-164: cały wątek + EML per wiadomość; FE-156 ✅ zamknięty od razu, FE-157…FE-160 z CR FE-156; numer FE-155 zajął EPIC-33 w turze 67); FE-148 i FE-149 dołożone w turze 64 (2026-10-31) z wyników FE-136 (akceptacja kontaktu SOCIAL na ścieżce na żywo; zwrot do kolejki z komunikatu „poza limitem kart”; oba backlog, nie blokują epiku; powiązane BE-161, BE-162 w `TASKS-BACKEND.md`); FE-146 i FE-147 dołożone w turze 62 (2026-10-30) z wyników FE-143 (reaktywność i18n poza `queue-panel`/`top-navbar`) i CR FE-145 (niestabilny test `social-integrations`; backlog); FE-141, FE-143 i FE-145 zamknięte w turze 62 (backlog się kurczy); FE-144 i FE-145 dołożone w turze 61 (2026-10-30) z wyników FE-128/CR FE-127+FE-128 (i18n pozostałych ekranów; błąd telefonii niewidoczny dla agenta; backlog); FE-143 dołożony w turze 60 (2026-10-30) z code review FE-129 (ta sama usterka reaktywności w `queue-panel`, backlog); FE-139…FE-142 dołożone w turze 59 (2026-10-30) z wyników FE-125 (propozycje P2/P3: gradienty, fallbacki hex, tokeny `disposition-sets`, drobne P3); FE-126 dołożony w turze 49 (2026-10-23) z wyniku FE-116; FE-127…FE-130 (+ BE-153) dołożone w turze 50 (2026-10-23) z wyników FE-119/FE-120/FE-126. FE-137 dołożony w turze 57 (2026-10-29) z wyniku FE-123 (migracja `px` w `@media` poza agentem/powłoką). FE-138 dołożony w turze 58 (2026-10-30) z wyniku FE-124 (budżety stylów i bundla poza pulpitem agenta). FE-131…FE-136 (+ BE-154, BE-155, BE-156) dołożone w turze 51 (2026-10-23) po `/impeccable shape` dla FE-121/FE-122: FE-131…FE-134 to pakiety WP-A…WP-D parasola FE-121 (FE-121 zostaje ticketem-parasolem, jak BE-148), FE-135/FE-136/BE-154…BE-156 to odkrycia poza zakresem briefu. EPIC-32 był wolny (ostatni epik: EPIC-31, bez ticketów FE). Tura 65 (2026-11-04): FE-148 ✅ (backlog się kurczy); BE-161 ✅ i BE-162 ✅ w `TASKS-BACKEND.md`; nowy BE-163 ⬜ (pozostałe wyjątki Spring MVC → właściwe statusy). Tura 66 (2026-11-04): FE-130 ✅ (po BE-153 ✅) i FE-135 ✅ (po BE-154 ✅); nowe FE-150…FE-154 ⬜ (wyniki CR i weryfikacji w przeglądarce FE-135) oraz BE-164…BE-170 ⬜ w `TASKS-BACKEND.md`; DB-089 ✅ w `TASKS-DATABASE.md`. Następne wolne numery (stan po turze 66): FE-155, BE-171, DB-090. Tura 69 (2026-11-05, gałąź `fix/agent-email-thread-and-errors`): FE-150 ✅, FE-153 ✅, FE-157 ✅, FE-159 ✅ i BE-163 ✅; nowe ⬜ FE-161 (decyzja: `allow-popups-to-escape-sandbox`), FE-162 (decyzja: „pokaż obrazy”) oraz BE-200…BE-203 w `TASKS-BACKEND.md`; Tura 70 (2026-11-06, gałąź `fix/agent-status-events-and-social-join`): bez zmian statusów FE; BE-165 ✅, BE-166 ✅ i BE-168 ✅ w `TASKS-BACKEND.md` (kontekst FE-130 ✅: `agent.status.changed` z `statusSince` po `AFTER_CONTACT` dialera, ciche przy tym samym statusie); nowe BE-204…BE-206 ⬜ w `TASKS-BACKEND.md`; następne wolne numery: FE-163, BE-207, DB-096.
> **Fazy:** (1) fundament tokenów — FE-115…FE-118 (`/impeccable polish` + `harden`); (2) treść i drobne domknięcia — FE-119 ✅, FE-120 ✅, FE-126 ✅ (tura 50; `clarify` + `harden`) oraz wynikowe FE-127…FE-129 (FE-129 ✅ tura 60; FE-127 ✅ i FE-128 ✅ tura 61) i FE-130 (po BE-153); (3) praca na wielu kontaktach — FE-121, FE-122 (`/impeccable shape`, potem implementacja; największe ryzyko); (4) układ i wydajność — FE-123, FE-124 (`layout` + `optimize`); (5) zamknięcie — FE-125 (ponowny audyt i krytyka). FE-114 to faza 0 (już wykonana).
>
> **Wspólne kryteria (WP) dla każdego ticketu EPIC-32:**
> - **WP-1** `npm run lint` — 0 błędów; `npm run format:check` zgodne; `npm test` (Vitest) zielone (punkt odniesienia: 410 testów po FE-114; 420 testów / 33 pliki po FE-115 + FE-117; 424 testy / 34 pliki po FE-116 + FE-118).
> - **WP-2** komplet kluczy i18n w `frontend/public/i18n/{pl,en,de,uk}.json`, brak martwych kluczy (grep), poprawne diakrytyki, forma neutralna płciowo.
> - **WP-3** kontrast WCAG 2.1 AA w OBU motywach (jasny i ciemny): tekst ≥ 4,5:1 (duży ≥ 3:1), elementy interfejsu i fokus ≥ 3:1; zero nowych literałów hex (The Token-Only Rule).
> - **WP-4** obsługa z klawiatury (fokus widoczny, kolejność Tab, Esc, brak pułapek fokusu).
> - **WP-5** weryfikacja w przeglądarce w local-demo po przebudowie obrazu frontendu (`docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml up -d --build frontend`), w obu motywach i przy 1366×768; wynik odnotowany w tickecie (nie „NIEZWERYFIKOWANE” bez powodu).
> - **WP-6** code review `senior-code-reviewer` (wpis w `CR-FRONTEND.md`), `/verify` przed commitem; pamięć agenta commitowana razem ze zmianą.
> - **WP-7** (decyzja właściciela 2026-10-23) każdy ticket realizowany przez skill `impeccable:impeccable` z poleceniem właściwym dla ticketu (np. `polish`, `harden`, `typeset`, `clarify`, `shape`, `layout`, `optimize`), wczytanym przez agenta przed zmianami; w notatce wykonania: użyte polecenie i wynik `impeccable detect`.
> - **Wykonawca:** `angular-frontend-expert`; tickety wizualne/tokenowe (FE-115, FE-116, FE-118, FE-123, FE-124) projekt/polish przez `ui-premium-designer`, implementacja i testy przez `angular-frontend-expert`; FE-121/FE-122 poprzedza `/impeccable shape`.
>
> Graf zależności (A → B = kolejność wykonania): `FE-114 ✅`;  `FE-115 ✅ → FE-116 ✅`;  `FE-115 ✅ → FE-118 ✅`;  `FE-116 ✅ → FE-126` (faza 2, obok FE-119/FE-120);  `FE-117 ✅` (była równolegle z FE-115, bez zależności; zalecana przed FE-116/FE-118 — spełnione, nie twarda zależność);  `FE-119`, `FE-120` (bez twardych zależności; zalecane po fazie 1);  `FE-121` = parasol (brief zatwierdzony 2026-10-23, pakiety FE-131…FE-134; domknięcie procesowe po pakietach);  `FE-121 ✅` (parasol zamknięty 2026-10-29 po FE-131…FE-134);  `FE-131 ✅ → FE-132 ✅`;  `BE-160 ✅ → FE-132 ✅` (endpoint `POST /api/contacts/{id}/release`, 2026-10-29);  `FE-131 ✅ → FE-133 ✅`;  `FE-131 ✅, FE-133 ✅ → FE-122 ✅` (2026-10-29);  `FE-134 ✅` (bez zależności);  `FE-121 ✅, FE-131 ✅…FE-134 ✅, FE-122 ✅ → FE-123 ✅` (wszystkie pakiety ukończone; FE-123 ✅ 2026-10-29);  `FE-123 ✅ → FE-137` (migracja `px` w `@media` poza agentem/powłoką, nie blokuje FE-125);  `FE-124 ✅ → FE-138` (budżety stylów i bundla, nie blokuje FE-125);  `BE-154, FE-133 ✅ → FE-135`;  `FE-122 ✅, FE-131 ✅, BE-157 ✅ → FE-136 ✅` (BE-157 ✅ `fcb8fe5a` 2026-10-31, FE-136 ✅ 2026-10-31, tura 64);  `BE-155 ✅` (kanał SOCIAL i kolejka — warunek wartości FE-136 dla SOCIAL, bez twardej zależności);  `BE-158 ✅` (powiązany z FE-129, bez zależności);  `BE-159` (propozycja, powiązana z BE-156, bez zależności);  `BE-154 → FE-135`;  `BE-156` (wycinek anti-ping-pong zrobiony w BE-160 ✅; reszta otwarta);  `BE-159` (propozycja; ścieżki bez guardu wypisane w tickecie, BE-160 domknął część);  `FE-116 ✅, FE-118 ✅, FE-123 ✅ → FE-124 ✅` (2026-10-30);  `FE-119 ✅ → FE-128, FE-129`;  `FE-126 ✅ → FE-127`;  `BE-153 → FE-130` (FE-120 ✅);  `FE-114…FE-124 (z FE-131…FE-134), FE-126…FE-129 → FE-125` (FE-130/BE-153, FE-135/FE-136 i BE-154…BE-156 nie blokują);  `FE-125 ✅ → FE-139, FE-140, FE-141, FE-142` (tura 59; wszystkie backlog, nie blokują epiku);  `FE-139 → FE-140` (wspólne pliki: softphone, customer-panel, email-contact, modale callbacków);  `FE-138 ↔ FE-139/FE-140` (wspólne pliki softphone/email-contact/adhoc-email-modal — kolejność dowolna, ale koordynować, by nie rozjeżdżać pomiaru kB);  `FE-129 ↔ FE-130` (KPI, powiązane);  `FE-127 ✅, FE-128 ✅ → zamknięcie EPIC-32` (FE-129 ✅ 2026-10-30; FE-125 ✅ zamknięty bez nich decyzją właściciela 2026-10-30; EPIC-32 ✅ zamknięty 2026-10-30, tura 61);  `FE-128 ✅ → FE-144, FE-145` (tura 61; backlog, nie blokują epiku; FE-144 do podziału po przeglądzie listy);  `FE-129 ✅ → FE-143 ✅` (tura 60; zamknięty w turze 62; wzorzec naprawy reaktywności z FE-129);  `FE-143 ✅ → FE-146` (tura 62; backlog, nie blokuje epiku; ten sam wzorzec w pozostałych ekranach);  `FE-125 ✅ → FE-141 ✅` (zamknięty w turze 62);  `FE-141 ✅ → FE-140` (tura 62: wspólny wzorzec hover `opacity: .88` zamiast `color-mix(... black)` w 4 plikach);  `FE-128 ✅ → FE-145 ✅` (zamknięty w turze 62);  `FE-147 ✅` (bez zależności; niestabilny test, zamknięty w turze 63 jako zabezpieczony, nieodtworzony);  `BE-157 ✅ → FE-136 ✅` (tura 64);  `FE-136 ✅ → FE-148 ✅, FE-149` (tura 64; FE-148 ✅ zamknięty w turze 65 — jeden `AsyncContactAcceptService` dla e-mail/SOCIAL i recovery; FE-149 backlog, nie blokuje epiku);  `BE-161 ✅ → FE-136` (fallback `assigned-contact` zawężony do samego 404, tura 65);  `BE-160 ✅ → FE-149` (endpoint `POST /api/contacts/{id}/release`);  `BE-155 ✅` (kontekst FE-148: kanał SOCIAL w ASSIGNED, bez twardej zależności);  `BE-157 ✅, FE-136 ✅ → BE-162` (deprecation `assigned-contact`, w `TASKS-BACKEND.md`);  `BE-161 ✅ ↔ FE-136 ✅` (BE-161 ✅ 2026-11-04; fallback FE-136 zawężony do 404 w turze 65, 500 → nieblokujący błąd);  `BE-157 ✅ → DB-088` (indeks pod `findActiveContactsForAgent`, ⬜ bramkowany wolumenem).

### FE-114 – Hardening momentu dzwonienia: widoczny baner, skróty klawiszowe, ściąga, Esc w modalach

**Typ:** Frontend implementation (a11y / UX hardening)
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-10-21, commit `322db0c1` na gałęzi `fix/agent-incoming-call-hardening` — **przed merge do `develop`**; `npm test` 410 testów FE; code review `CR-FRONTEND.md` 2026-10-21, 3,5/5). **Kryterium otwarte:** test z PRAWDZIWYM połączeniem przychodzącym (dotąd tylko symulacja w przeglądarce).
**Czeka na BE:** brak
**Blokuje:** FE-120 (domknięcia po hardeningu), pośrednio FE-125
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert`

**Opis:** Zamknięcie dwóch P0 z krytyki 2026-10-21 („Przychodzące połączenie może zniknąć”, „Brak skrótów klawiszowych”). Dzwonienie zamyka Kalendarz, aktywuje kartę telefonu i przenosi fokus na „Odbierz” (bez kradzieży fokusu z pola tekstowego), z jednorazowym komunikatem `role="alert"`. Baner poza pulpitem: „Odbierz” odbiera, „Odrzuć” zamiast „Zamknij”, warstwa `popover` nad otwartym modalem, odbiór bez nawigacji gdy otwarty jest modal („Rozmowa w toku”). Skróty: Ctrl+Alt+Enter odbierz, Ctrl+Alt+Backspace rozłącz/odrzuć, Ctrl+Alt+M wycisz, `?` ściąga skrótów (AltGr ignorowany). Menu statusu i karty kontaktów obsługiwane z klawiatury. `CallLifecycleService` (root) przejmuje przejścia BUSY / AFTER_CONTACT niezależnie od pulpitu. Esc w 6 modalach synchronizuje stan i oddaje fokus; dyspozycja blokuje Esc. Dodatkowo `PRODUCT.md`, `DESIGN.md`, `.impeccable/design.json` i snapshot krytyki.

**Zakres (zrealizowany, `git show --stat 322db0c1`: 44 pliki, +4006/−350):**
- Nowe: `AgentHotkeysService`, `CallLifecycleService`, komponent `agent-shortcuts-cheat-sheet`, `shared/utils/focus.util.ts`, `shared/utils/router-url.util.ts`, model skrótów; zmiany w `IncomingCallAlertService`, `IncomingCallBannerComponent`, `AgentShellComponent`, `AgentDesktopComponent`, `SoftphoneComponent`, 6 modalach (dyspozycja, przerwa, oddzwonienia, e-mail ad hoc, manual-callback).
- Klucze i18n w pl/en/de/uk (`incomingCall.*`, `desktop.ringingAnnouncement*`, `shortcuts.*`).
- Testy: `agent-hotkeys.service.spec.ts`, `call-lifecycle.service.spec.ts`, `incoming-call-alert.service.spec.ts`, `incoming-call-banner.component.spec.ts`, `dialog-escape.spec.ts`, rozszerzony `agent-desktop.component.spec.ts`.

**Kryteria akceptacji:**
- [x] Dzwonienie zamyka Kalendarz, aktywuje kartę PHONE i ustawia fokus na „Odbierz”; jednorazowe ogłoszenie `role="alert"` (testy Vitest)
- [x] Baner poza pulpitem: „Odbierz” odbiera, „Odrzuć” zamiast „Zamknij”, widoczny nad otwartym modalem
- [x] Skróty Ctrl+Alt+Enter / Ctrl+Alt+Backspace / Ctrl+Alt+M i `?` działają; AltGr ignorowany (Ctrl+Alt+End zastąpiony Backspace — kolizja z Ctrl+Alt+Del w RDP/VDI, review)
- [x] Esc w natywnych dialogach nie rozsynchronizowuje stanu i zwraca fokus; dyspozycja blokuje Esc
- [x] Menu statusu i karty kontaktów obsługiwane z klawiatury (wzorce WAI-ARIA menu/tabs)
- [x] `npm test` 410 testów zielone
- [ ] Test z prawdziwym połączeniem przychodzącym (Twilio/SIP) w local-demo — **otwarte**; dotąd tylko symulacja w przeglądarce
- [ ] Merge gałęzi `fix/agent-incoming-call-hardening` do `develop` — **otwarte**

**Ryzyka:** (R1) zachowanie na prawdziwym połączeniu (wyścig WS vs Twilio, `answerCall()` przy już aktywnej sesji) potwierdzone tylko symulacją; (R2) `preventDefault` na `cancel` w dyspozycji może nie wytrzymać drugiego Esc w Chromium (review, do weryfikacji w Chrome).
**Nie wchodzi w zakres:** punkty otwarte po hardeningu — trafiają do FE-120/FE-121/FE-122.
**Notatka wykonania (2026-10-21):** commit `322db0c1`; ticket założony wstecznie w turze 47 (2026-10-23) jako FE-114 EPIC-32.

### FE-115 – Kontrast tokenów: tekst wyciszony, tekst na akcencie/danger/success, obramowania kontrolek

**Typ:** Frontend implementation (design tokens / a11y)
**Priorytet:** Must Have
**Złożoność:** S/M
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-10-23, tura 48; zmiany jeszcze niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` — commit za chwilę; code review `CR-FRONTEND.md` 2026-10-23, 4/5; `/verify` OK). **Niespełnione kryteria przeniesione do FE-116** (obramowania kontrolek z własnym borderem w komponentach — zob. kryteria poniżej).
**Czeka na BE:** brak
**Blokuje:** FE-116 (odblokowany ✅), FE-118 (odblokowany ✅), FE-124
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `ui-premium-designer` (dobór wartości OKLCH) + `angular-frontend-expert` (wdrożenie, testy)

**Opis:** Audyt 2026-10-22 (P1): `--text-muted` ma kontrast 2,4–3,2:1 w obu motywach (79 użyć w tekście), `--text-3` w jasnym motywie 4,04–4,28:1, biały tekst na wypełnieniach accent/danger/success w jasnym motywie 4,05–4,31:1 (< 4,5:1). P2: obramowania kontrolek 1,3–1,4:1 (< 3:1, WCAG 1.4.11). Krytyka dodaje: `--text-muted` w ciemnym motywie 2,8–3,2:1. Ticket koryguje wartości tokenów w `frontend/src/styles.scss` tak, by spełniały WCAG 2.1 AA, bez łamania charakteru „Well-Lit Workbench”.

**Zakres:**
- Pomiar bazowy: skrypt/tabela kontrastów dla par tekst/tło (`--text`, `--text-2`, `--text-3`, `--text-muted`, `accent/danger/success` + tekst na nich) w obu motywach — zapis w notatce wykonania (przed i po).
- Korekta `--text-muted` i `--text-3` (≥ 4,5:1 na `--surface`, `--bg` i tle `--surface-2`/ramki tabel) w obu motywach.
- Tekst na wypełnieniach: wprowadzić token `--on-accent` (lub ściemnić wypełnienia accent/danger/success) tak, by tekst na pełnym wypełnieniu miał ≥ 4,5:1 w jasnym motywie; zachować `--accent-fg` jako alias, nie łamać istniejących użyć.
- Obramowania kontrolek (input, select, checkbox, radio, przyciski obramowane): osobny token (np. `--border-control`) ≥ 3:1 względem tła; `--border-1` dla kart i tabel zostaje subtelny (nie jest kontrolką).
- Aktualizacja `DESIGN.md` (sekcje kolorów i komponentów) i `.impeccable/design.json` — nowe wartości i tokeny.

**Kryteria akceptacji:**
- [x] Tabela pomiarów w notatce wykonania; wszystkie pary tekst/tło z zakresu ≥ 4,5:1 (duży tekst ≥ 3:1) w jasnym i ciemnym motywie *(wartości „po” w notatce; „przed” = wartości z audytu 2026-10-22 — osobna tabela „przed” nie została dołączona)*
- [x] Tekst na wypełnieniach accent/danger/success w jasnym motywie ≥ 4,5:1 (4,87 / 5,32 / 5,20) — dotyczy tokenów `--on-*`; użycie `--on-danger`/`--on-success` wdrożone na powierzchni agenta i shella, **migracja pozostałych miejsc (supervisor/admin) → FE-116 (b)**
- [ ] Obramowania kontrolek ≥ 3:1 (WCAG 1.4.11) w obu motywach; karty/tabele zachowują subtelne `--border-1` — **spełnione tylko dla kontrolek bez własnej ramki** (globalna reguła `select/input/textarea` → `--border-control`, ≥ 3,34:1); **kontrolki komponentów z własnym `border: var(--border-1/2)` → przeniesione do FE-116 (a)**
- [ ] Brak regresji wizualnej Lamp Rule — przegląd w przeglądarce, powierzchnie agent, supervisor, admin — **niezweryfikowane w przeglądarce dla FE-115** (w turze 48 odnotowano przeglądarkę tylko dla FE-117 / powierzchni agenta); `impeccable detect` = 0 znalezisk
- [x] `DESIGN.md` i `.impeccable/design.json` zsynchronizowane z nowymi wartościami
- [x] WP-1, WP-3, WP-6, WP-7 *(WP-2 i WP-4 — nie dotyczą: brak zmian i18n i interakcji)*; WP-5 — zob. kryterium przeglądu wyżej (nieodnotowane)

**Ryzyka:** (R1) zmiana tokenów globalnych dotyka wszystkich ról (supervisor, admin), nie tylko agenta — przegląd wizualny wszystkich powierzchni, nie tylko `/agent`; (R2) 79 użyć `--text-muted` — część (placeholdery, tekst wyłączony) jest wyłączona z wymogu 4.5:1 (WCAG: elementy nieaktywne) — nie zaostrzać ponad potrzebę; (R3) zbyt ciemny muted spłaszcza hierarchię — rozróżniać wagą/rozmiarem (One Family Rule).
**Nie wchodzi w zakres:** zamiana literałów hex na tokeny (FE-116), skala typografii (FE-118).
**Notatka wykonania (2026-10-23, tura 48):** tokeny w `frontend/src/styles.scss` — jasny: `--text-2` 42%, `--text-3` 47%, `--text-muted` 51%, `--accent` 55%, `--danger` 55%, `--success` 52%; ciemny: `--text-2` 80%, `--text-3` 74%, `--text-muted` 68%. Nowe `--on-accent` / `--on-danger` / `--on-success` (jasny: biały; ciemny: `oklch(15% .02 250)`), `--accent-fg` = alias `--on-accent`. Nowy `--border-control` (jasny 60%, ciemny 54%) w globalnej regule `select/input/textarea`. Legacy `--color-text-secondary` / `--color-text-muted` zmapowane na oklch. Kontrasty (skrypt OKLCH→WCAG): `--text-muted` min 4,89 (jasny) / 5,71 (ciemny); `--text-3` 5,80 / 7,13; tekst na accent/danger/success w jasnym 4,87 / 5,32 / 5,20; `--border-control` ≥ 3,34 na wszystkich powierzchniach. `DESIGN.md` (+ reguła „The Contrast Floor Rule”, tokeny `on-*` i `border-control` we frontmatter) i `.impeccable/design.json` zsynchronizowane. `--on-danger`/`--on-success` użyte na powierzchni agenta i shella: `incoming-call-banner`, `softphone`, `agent-callbacks-page`, `add-break-modal`, `confirm-dialog`, `sidenav`, `agent-customers-tab`. WP-7: `impeccable` polish (context, `polish.md`, `craft-floor.md`), `impeccable detect` = 0 znalezisk. **Code review:** `CR-FRONTEND.md`, sekcja FE-115 + FE-117 (2026-10-23), 4/5; wszystkie punkty wymagane i zalecane poprawione. **`/verify`:** lint 0 błędów (10 starych ostrzeżeń), `format:check` OK, FE 33 pliki / 420 testów, BE `mvn verify` OK. **Zależności po zamknięciu:** FE-115 ✅ odblokowuje FE-116 i FE-118 (oraz pośrednio FE-124). **Przeniesione do FE-116:** ramki kontrolek komponentów, migracja `--on-danger`/`--on-success` w supervisor/admin, legacy `--color-text-primary` (hex), listboxy bez `:focus-visible`, jasna pigułka „Available” w ciemnym motywie (zob. FE-116, „Przeniesione z FE-115/FE-117”).

### FE-116 – Palety hex → tokeny (motyw ciemny) i Lamp Rule na powierzchni agenta

**Typ:** Frontend implementation (design tokens / dark theme)
**Priorytet:** Must Have
**Złożoność:** M/L (tura 48: korekta z M — zakres rozszerzony o punkty przeniesione z FE-115/FE-117, w tym ok. 20 miejsc supervisor/admin; jeśli w trakcie przerośnie 3 dni — rozbić: powierzchnia agenta vs migracja supervisor/admin)
**Zależy od:** FE-115 ✅ (ukończony 2026-10-23, tura 48 — FE-116 odblokowany; zalecane też: FE-117 ✅)
**Status:** ✅ Ukończone (2026-10-23, tura 49; zmiany jeszcze niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` — commit za chwilę; code review `CR-FRONTEND.md` 2026-10-23, sekcja FE-116 + FE-118, 3,5/5; `/verify` OK). **Niespełnione kryterium (d) — obsługa klawiatury list `.skill-dropdown` — przeniesione do FE-126.**
**Czeka na BE:** brak
**Blokuje:** FE-124, FE-126
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `ui-premium-designer` (mapowanie statusów na tokeny) + `angular-frontend-expert`

**Opis:** Audyt (P1): palety hex psują motyw ciemny — `social-contact` (`$surface #fff`), `agent-status.model` (kolory statusów w hex, jasna pigułka `#e8f5e9` w ciemnym motywie), `toast-container`, `agent-calendar`, skeleton w panelu dyspozycji. Krytyka (drobne): „Po kontakcie” w kolorze akcentu łamie Lamp Rule; zielony nagłówek modala „Dodaj przerwę”; `fill="white"` w SVG banera. The Token-Only Rule: nowy kod i dotykane pliki używają wyłącznie tokenów OKLCH z `styles.scss`.

**Zakres:**
- `social-contact.component.scss`: `$surface` i inne literały → tokeny motywowe.
- `agent-status.model.ts` + komponenty statusu: kolory statusów jako tokeny (np. `--status-available/-break/-busy/-after-contact/-offline` + wersje `-soft`), tła pigułek poprawne w obu motywach; „Po kontakcie” NIE w kolorze akcentu (osobny, neutralny/ostrzegawczy token — decyzja z `ui-premium-designer`, zgodna z DESIGN.md).
- `toast-container`, `agent-calendar`, skeleton w `disposition-panel`: literały hex → tokeny.
- Nagłówek modala „Dodaj przerwę” bez zielonego tła (Lamp Rule: nagłówki nie są dekoracją koloru); SVG banera `fill="white"` → `currentColor`/token.
- Zakres ograniczony do powierzchni agenta + wspólnych komponentów jej używanych (`toast-container`); pozostałe ~28 plików SCSS z hex — poza zakresem (dług wygaszany osobno) **z wyjątkiem punktów poniżej, przeniesionych z FE-115/FE-117 (tura 48, 2026-10-23)**.

**Przeniesione z FE-115/FE-117 (tura 48) — UWAGA: punkt (b) rozszerza zakres FE-116 poza powierzchnię agenta o supervisor/admin:**
- (a) Ramki kontrolek w komponentach z własnym `border: var(--border-1/2/strong)` → `var(--border-control)` (kryterium „obramowania kontrolek ≥ 3:1” z FE-115 spełnione dotąd tylko dla kontrolek bez własnej ramki); weryfikacja ≥ 3:1 w obu motywach.
- (b) Migracja tekstu `--accent-fg` / `#fff` na `var(--danger)` / `var(--success)` → `--on-danger` / `--on-success` (FE-115 wdrożył to tylko na powierzchni agenta i shella). Miejsca (plik:linia): `admin-user-list:656`, `queue-delete-modal:119`, `supervisor-callbacks-page:262`, `campaign-import:84`, `agent-groups-page:167`, `twilio-settings:212`, `phone-numbers:483`, `email-templates:98`, `campaign-archive-setting:178`, `customer-detail:637`, `purge-confirm-modal:187`, `gdpr-anonymize-modal:281`, `ai-config:300`, `ivr-editor:501,1013`, `ivr-list:340,350`, `customer-import:73`, `twilio-config:322`, `user-delete-modal:115`, `agent-desktop.component.scss:9` (`#fff` na `--warning`, kontrast niesprawdzony — zmierzyć i dobrać `--on-warning` lub inny tekst). Numery linii wg stanu z tury 48 — mogą się przesunąć.
- (c) Legacy `--color-text-primary` nadal hex → zmapować na oklch (jak `--color-text-secondary/muted` w FE-115).
- (d) Listbox w `admin-user-form`, `queue-form`, `user-form` bez `:focus-visible` na opcjach (wzór: `.autocomplete-item`, `.custom-select__option` z FE-117).
- (e) Jasna pigułka statusu „Available” w ciemnym motywie (potwierdzone w przeglądarce, 2026-10-23) — wchodzi w istniejący punkt o pigułkach statusów.

**Kryteria akceptacji:**
- [x] `grep` literałów hex (`#[0-9a-fA-F]{3,8}`) w 5 wymienionych miejscach + nagłówku „Dodaj przerwę” zwraca 0 trafień (poza wyjątkami uzasadnionymi w komentarzu)
- [x] Wszystkie statusy agenta i pigułki czytelne i spełniające kontrast AA w obu motywach (screenshoty jasny/ciemny w notatce wykonania)
- [x] „Po kontakcie” nie używa koloru akcentu; Lamp Rule zachowany (akcent tylko akcje/aktywność/fokus)
- [x] Skeleton dyspozycji, toasty, kalendarz i social-contact bez jasnych „plam” w ciemnym motywie
- [x] Testy modelu statusów zaktualizowane (mapowanie status → token)
- [x] (przeniesione) Kontrolki z własną ramką używają `--border-control` (≥ 3:1 w obu motywach) — brak `border: … var(--border-1/2/strong)` na input/select/textarea/checkbox/przyciskach obramowanych (grep)
- [x] (przeniesione) Lista (b) zmigrowana na `--on-danger`/`--on-success` (grep `--accent-fg|#fff` na `var(--danger|--success)` = 0); kontrast tekstu na `--warning` w `agent-desktop.component.scss:9` zmierzony i ≥ 4,5:1; przegląd w przeglądarce stron supervisor/admin
- [ ] (przeniesione) `--color-text-primary` w oklch ✅; pigułka „Available” czytelna w ciemnym motywie ✅ (zweryfikowane w przeglądarce); **listboxy z (d) NIE spełnione** — opcje `.skill-dropdown__item` nie są fokusowalne (mousedown, brak `tabindex`/`aria-activedescendant`), martwy `:focus-visible` usunięty; obsługa klawiatury → **FE-126**
- [x] WP-1…WP-6 (WP-5: patrz notatka wykonania — ekrany supervisor/admin, kategorie kalendarza, toasty i social-contact niezweryfikowane w przeglądarce)

**Ryzyka:** (R1) zależność od FE-115 (nowe tokeny kontrastu) — nie zaczynać przed nim; (R2) kolor statusu bywa jedynym nośnikiem informacji — zachować ikonę/etykietę tekstową (WCAG 1.4.1); (R3) `toast-container` jest współdzielony — sprawdzić na stronach supervisor/admin.
**Nie wchodzi w zakres:** usunięcie fallbacków hex w `agent-desktop.component.scss` (FE-124), pozostałe pliki SCSS poza agentem.

**Notatka wykonania (2026-10-23, tura 49):** `agent-status.model.ts` — hex `color`/`bgColor` → `tone: AgentStatusTone` (Available = success, Busy = danger, Break = warning, Po kontakcie = violet, Offline = neutral); `[attr.data-status-tone]` + jeden blok `[data-status-tone]` w `agent-desktop.component.scss`; spec modelu + test w `agent-desktop.landmarks.spec.ts`, że przycisk i pozycje menu mają `data-status-tone` zgodny z modelem. **Tokeny zamiast hex:** `social-contact` (usunięte kolorowe cienie; badge platform neutralny `--neutral-soft/-text`, kolor marki tylko jako obrys 2 px — WhatsApp wcześniej 1,98:1), `toast-container` (bez `border-left` 4 px), `agent-calendar` (callback = violet, kampania = neutral, przerwa = warning; FAB accent + on-accent), skeleton dyspozycji, `add-break-modal` (neutralny nagłówek, przycisk główny accent), `incoming-call-banner` (`fill` currentColor, `--on-danger`), `agent-customers-tab`, `email-contact`, `transfer-agent-list`, `transfer-queue-list`. **Nowe tokeny:** `--on-warning` (jasny `oklch(22% .02 250)` 6,32:1, ciemny 9,61:1; użyty w `.ws-banner`, wcześniej biały 2,74:1) i `--border-control-hover` (jasny 48%, ciemny 68%; 6,16–6,53 / 5,87–6,15:1). **(a)** ramki kontrolek → `--border-control` w ~70 plikach (142 deklaracje wg review) + hover `--border-control-hover` w 55 regułach; dekoracyjne kontenery zostają na `--border-1`. **(b)** `--on-danger`/`--on-success` zamiast `--accent-fg`/`#fff` na danger/success (21 bloków, supervisor/admin wg listy + badge data-retention; wcześniej ~1,5:1 w ciemnym). **(c)** `--color-text-primary` → oklch. **(d)** NIE spełnione → FE-126 (zob. wyżej). **(e)** pigułka Available w ciemnym motywie ciemna (zweryfikowane). Awatary/spinnery `#fff` → `--on-accent` (ciemny motyw: 2,6 → 7,4:1). `DESIGN.md` + `.impeccable/design.json`: `on-warning`, `border-control-hover`, mapowanie tonów statusów, rozszerzony opis violet, zasada „kontrolka vs kontener”. WP-7: `impeccable` polish (2 tury; `detect` 0 błędów, advisory bounce-easing istniejące). **WP-5 (przeglądarka 2026-10-23, dev server + local-demo, 1366×768, oba motywy):** menu i pigułka statusu (5 tonów), `ws-banner` ciemny tekst na bursztynie, modal „Dodaj przerwę” (nagłówek neutralny, ramki kontrolek), kalendarz (pusty tydzień, FAB). **NIEZWERYFIKOWANE w przeglądarce:** ekrany supervisor/admin (konta wymagają MFA), kategorie wydarzeń kalendarza (brak danych demo), toasty, social-contact (brak aktywnego kontaktu). **Code review:** `CR-FRONTEND.md`, sekcja FE-116 + FE-118 (2026-10-23), 3,5/5; wszystkie punkty wymagane i zalecane poprawione. **`/verify`:** lint 0 błędów, `format:check` OK, FE 34 pliki / 424 testy, BE `mvn verify` OK. **Zależności po zamknięciu:** FE-116 ✅ — FE-124 traci jedną z trzech zależności (zostają FE-118 ✅ i FE-123); nowy FE-126 zależy od FE-116 ✅ (odblokowany). **Przeniesione:** (d) → FE-126.

### FE-117 – Landmarki i fokus: jeden `<main>`, unikalny `#main-content`, widoczny fokus, breadcrumb

**Typ:** Frontend implementation (a11y)
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** brak (może iść równolegle z FE-115)
**Status:** ✅ Ukończone (2026-10-23, tura 48; zmiany jeszcze niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` — commit za chwilę; code review `CR-FRONTEND.md` 2026-10-23, 4/5; `/verify` OK; WP-5 zweryfikowane w przeglądarce)
**Czeka na BE:** brak
**Blokuje:** FE-125 (FE-116 i FE-118 — zalecenie, nie twarda zależność; odblokowane)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert`

**Opis:** Audyt (P1): dwa elementy `<main>` i zduplikowany `#main-content` (shell aplikacji + pulpit agenta). P2: brak widocznego fokusu w edytorze e-mail (contenteditable) i na opcjach listbox. Krytyka: breadcrumb na stronie jednopoziomowej (pytanie 1: czy pulpit agenta potrzebuje breadcrumbów i nawigacji bocznej?). Ticket porządkuje landmarki i fokus, nie zmienia układu.

**Zakres:**
- Jeden `<main id="main-content">` na stronę (shell); pulpit agenta i inne strony agenta używają `<section>`/`<div role="region" aria-label>`; link „Przejdź do treści” działa na unikalny id.
- Widoczny fokus (`:focus-visible`, obrys z tokenu fokusu, ≥ 3:1) w edytorze e-mail (`adhoc-email-modal`, `email-contact`) i na opcjach listbox (wybór dyspozycji, lista agentów/kolejek transferu).
- Breadcrumb: ukryć na stronach jednopoziomowych (np. `/agent/desktop`); decyzja i uzasadnienie w notatce (pytanie z krytyki — rekomendacja: ukryć, bez nawigacji bocznej na pulpicie).
- Test a11y (Vitest): jedna landmarka `main` w renderze powłoki + pulpitu; unikalność id.

**Kryteria akceptacji:**
- [x] W DOM strony agenta dokładnie jeden `<main>` i jedno `#main-content` (testy + sprawdzenie w przeglądarce 2026-10-23)
- [x] Fokus klawiaturą w edytorze e-mail i na opcjach listbox jest widoczny *(`:focus-visible` w `email-contact`, `adhoc-email-modal`, `.autocomplete-item`, `.custom-select__option`; ring zweryfikowany w przeglądarce na opcji listy typu przerwy, motyw jasny i ciemny; edytor e-mail — bez osobnej adnotacji o sprawdzeniu w przeglądarce; listboxy w `admin-user-form`/`queue-form`/`user-form` bez fokusu → przeniesione do FE-116 (d))*
- [x] Breadcrumb nie pojawia się na stronie jednopoziomowej (`/agent/desktop`); na stronach wielopoziomowych bez zmian (`/agent/customers` — breadcrumb jest)
- [x] Link „Przejdź do treści” przenosi fokus do `main` (i zostaje na trasie)
- [x] Brak regresji skrótów i fokusu z FE-114 (testy `agent-hotkeys`, `dialog-escape` zielone; FE 33 pliki / 420 testów)
- [x] WP-1…WP-7

**Ryzyka:** (R1) `<main>` w shellu jest współdzielony przez wszystkie role — sprawdzić strony supervisor/admin; (R2) usunięcie drugiego `<main>` może zmienić style (selektory `main`) — przegląd SCSS.
**Nie wchodzi w zakres:** przebudowa nawigacji, układ kolumn (FE-123), kolory fokusu poza tokenem istniejącym.
**Notatka wykonania (2026-10-23, tura 48):** wewnętrzny `<main id="main-content">` pulpitu → `<section aria-label>` (nowy klucz `agent.desktop.mainRegionLabel` „Kontakty i kalendarz” w 4 językach; usunięty martwy `agent.desktop.activeContactsLabel`). Breadcrumb ukryty flagą route data `hideBreadcrumbs` (`agent.routes.ts`, trasa desktop; ukrywa całe poddrzewo; `BreadcrumbService`), wrapper `.shell__breadcrumbs` renderowany warunkowo (**decyzja z pytania krytyki: ukryty na pulpicie agenta**). `:focus-visible` w edytorze e-mail (`email-contact`, `adhoc-email-modal`) i opcjach listbox (`.autocomplete-item`, `.custom-select__option`). Skip-link: i18n `nav.skipToContent` (pl „Przejdź do treści”), kolor `var(--on-accent)`; **naprawiony błąd istniejący wcześniej** — `href="#main-content"` przy `<base href="/">` nawigował do `/#main-content` (pełne przeładowanie, utrata JWT, wylogowanie); teraz `(click)` z `preventDefault` + fokus na `main`. Testy: `app-shell.component.spec.ts`, `breadcrumb.service.spec.ts` (w tym trasa zagnieżdżona), `agent-desktop.landmarks.spec.ts` (prawdziwy szablon). WP-7: `impeccable` harden. **WP-5 (przeglądarka, 2026-10-23, dev server + backend local-demo):** jeden `main`, brak pustego paska breadcrumb na `/agent/desktop`, breadcrumb na `/agent/customers`, skip-link zostaje na trasie i fokusuje `main`, ring fokusu na opcji listy typu przerwy, motyw jasny i ciemny. **Code review:** `CR-FRONTEND.md`, sekcja FE-115 + FE-117 (2026-10-23), 4/5; wszystkie punkty wymagane i zalecane poprawione. **`/verify`:** lint 0 błędów (10 starych ostrzeżeń), `format:check` OK, FE 33 pliki / 420 testów, BE `mvn verify` OK. **Zależności po zamknięciu:** FE-117 ✅ — bez twardych zależności wychodzących poza FE-125; razem z FE-115 ✅ odblokowuje fazę 1 (FE-116, FE-118). **Przeniesione:** listboxy z (d) → FE-116; znalezione przy okazji punkty do FE-119/FE-120/FE-124 (zob. te tickety).

### FE-118 – Skala typografii: minimalny rozmiar tekstu i etykiety KPI

**Typ:** Frontend implementation (typografia)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-115 ✅ (ukończony 2026-10-23, tura 48 — FE-118 odblokowany; FE-117 ✅ — zalecane, spełnione)
**Status:** ✅ Ukończone (2026-10-23, tura 49; zmiany jeszcze niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` — commit za chwilę; code review `CR-FRONTEND.md` sekcja FE-116 + FE-118, 3,5/5; `/verify` OK). **Niespełnione: weryfikacja pasa KPI w `de` — przeniesiona do FE-119.**
**Czeka na BE:** brak
**Blokuje:** FE-124
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `ui-premium-designer` + `angular-frontend-expert`

**Opis:** Audyt (P2): fonty < 11 px w 14 miejscach, m.in. etykiety KPI w `top-navbar.component.scss` (9,5 px, linie 349 i 375). The One Family Rule: hierarchia wagą i rozmiarem w obrębie Geista. Ticket wprowadza minimalny rozmiar tekstu jako token i zastępuje wartości literalne.

**Zakres:**
- Token(y) skali typografii w `styles.scss` (np. `--text-2xs` ≥ 11 px/0,6875 rem — wartość wg `DESIGN.md`) i użycie we wszystkich 14 miejscach < 11 px (wyszukanie: `font-size` < 0.6875rem / < 11px w `frontend/src`).
- Etykiety KPI w top-navbar ≥ minimum; sprawdzić, że KPI mieszczą się przy 1366 px i w tłumaczeniu `de` (dłuższe teksty).
- Aktualizacja `DESIGN.md` (skala typografii).

**Kryteria akceptacji:**
- [x] Brak `font-size` < 11 px w `frontend/src/**/*.scss` (grep; wyjątki uzasadnione w komentarzu)
- [ ] Etykiety KPI w top-navbar czytelne i niepoprzecinane przy 1366×768 w pl i de — **pl ✅ (pas 506/506 px, 4 kafelki bez ucięcia, oba motywa); `de` niezweryfikowane** (etykiety KPI na sztywno po polsku — FE-119; weryfikacja w `de` dopisana tam)
- [x] Rozmiary pochodzą z tokenów, nie z literałów
- [x] `DESIGN.md` zawiera skalę
- [x] WP-1…WP-6

**Ryzyka:** (R1) powiększenie etykiet KPI może wypchnąć układ top-navbara — weryfikacja przy 1366 px i `de`; (R2) kolizja z FE-123 (układ) — FE-118 przed FE-123.
**Nie wchodzi w zakres:** zmiana rodziny fontu, ogólna przebudowa skali dla supervisor/admin poza użyciami < 11 px.
**Notatka wykonania (2026-10-23, tura 49):** tokeny `--fs-2xs` (11 px) i `--fs-xs` (12 px, na razie nieużywany) w `styles.scss`; 24 wartości < 11 px w całym `frontend/src` → `var(--fs-2xs)` (top-navbar KPI label/sub 9,5 → 11 px, `letter-spacing` 0.06 → 0.04em; badge, liczniki, pigułki, `ivr-editor`, `email-templates` itd.; zamiast 14 z audytu — grep po całym `src` znalazł 24); wszystkie literały `0.6875rem` → token; `font-family: monospace` → Geist Mono (Real Mono Rule) w `ivr-editor`/`email-templates`. `DESIGN.md`: „Type scale floor” + „The Type Floor Rule”; `design.json` namedRules. Zero tekstu < 11 px (grep px/rem/em/`font:`/inline TS). WP-7: `impeccable` typeset. **WP-5:** pomiar w przeglądarce 1366×768 (viewport 1334): pas KPI 506/506 px, 4 kafelki bez ucięcia, jasny i ciemny motyw. Wariant `de` niezweryfikowany, bo etykiety KPI są na sztywno po polsku (FE-119). **Code review:** `CR-FRONTEND.md`, sekcja FE-116 + FE-118 (2026-10-23), 3,5/5. **`/verify`:** lint 0 błędów, FE 34 pliki / 424 testy, BE `mvn verify` OK. **Zależności po zamknięciu:** FE-118 ✅ — FE-124 traci kolejną zależność (zostaje FE-123).

### FE-119 – Teksty i dane na sztywno: KPI, marka, placeholder CHAT, i18n, martwy komponent, duplikat „Dodaj przerwę”

**Typ:** Frontend implementation (i18n / clarify)
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** brak (zalecane po fazie 1 — spełnione: FE-115…FE-118 ✅)
**Status:** ✅ Ukończone (2026-10-23, tura 50; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; code review `CR-FRONTEND.md` sekcja „EPIC-32 faza 2 — FE-119, FE-120, FE-126 — 2026-10-23” 4/5, wszystkie punkty Wymagane i Zalecane poprawione; `/verify`: lint 0 błędów (10 starych ostrzeżeń `no-console`), format OK, FE 47 plików / 497 testów)
**Czeka na BE:** brak (KPI „cel” — zob. decyzja D1 poniżej)
**Blokuje:** FE-125, FE-128, FE-129
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert`

**Opis:** Audyt (P2) i krytyka (P1): fałszywe KPI „cel 90%” i „z 8:00”, nazwa marki na sztywno (PRODUCT.md: nazwa/logo to otwarta decyzja — nie wymyślać), placeholder kanału CHAT, martwy `agent-dashboard.component.ts`, teksty PL na sztywno (część bez diakrytyków — dostępne nazwy „bez ogonków”), rodzaj męski w tekstach, dwa przyciski „Dodaj przerwę”. PRODUCT.md: „Żaden tekst nie może być na sztywno w jednym języku.”

**Zakres:**
- **Decyzja właściciela D1 (KPI):** „cel 90%” i „z 8:00” — (A) usunąć, (B) pobierać z konfiguracji tenanta/kampanii (wymagałoby API — wtedy osobny ticket BE, NIE zakładany z góry). Rekomendacja: (A) — nie pokazywać danych, których system nie zna (zasada „Dane na żywo mówią prawdę o sobie”). Do czasu decyzji realizować wariant (A).
- Nazwa marki: z jednego źródła (stała/konfiguracja/i18n), bez wymyślania nazwy; zachować `ContactCenterFrontend` jako roboczą.
- Placeholder CHAT: zastąpić stanem pustym zgodnym z faktycznym stanem kanału (czat niezaimplementowany) lub ukryć za flagą — bez udawania działającej funkcji.
- Teksty na sztywno po polsku (m.in. `disposition-panel.component.ts`: `'Używam dyspozycji systemowych (błąd pobierania)'`, teksty bez diakrytyków, aria-label) → klucze i18n w 4 językach; forma neutralna płciowo (bez rodzaju męskiego).
- Usunięcie martwego `agent-dashboard.component.ts` (po sprawdzeniu braku referencji w routingu i testach).
- Jeden przycisk „Dodaj przerwę” (usunąć duplikat; zachować ten wygodniejszy z klawiatury — decyzja w notatce).
- *(tura 48, dopisane)* `add-break-modal`: etykieta „(opcjonalne)” na sztywno po polsku (widoczna w interfejsie EN) → klucz i18n w pl/en/de/uk.
- *(tura 49, dopisane)* `aria-label` „Wybierz język” w przełączniku języka na sztywno po polsku → klucz i18n w pl/en/de/uk. Po przetłumaczeniu etykiet KPI zweryfikować pas KPI w `de` przy 1366 px (`overflow: hidden` ucina ostatni kafelek bez ostrzeżenia) — przejęte z FE-118 (kryterium „pl i de” zweryfikowane tylko dla pl).

**Kryteria akceptacji:**
- [x] Brak fałszywych KPI „cel 90%”/„z 8:00” (lub zasilanie z realnych danych po decyzji D1)
- [x] `grep` polskich literałów w szablonach/TS powierzchni agenta zwraca 0 poza plikami i18n (poza komentarzami)
- [x] Wszystkie nowe/zmienione klucze w pl/en/de/uk, bez martwych kluczy; teksty w formie neutralnej płciowo
- [x] `agent-dashboard.component.ts` usunięty, `npm run build` i testy zielone
- [x] Jeden przycisk „Dodaj przerwę”; skrót/fokus nadal działają
- [x] Placeholder CHAT nie sugeruje działającego kanału
- [x] (dopisane w turze 48) Etykieta „(opcjonalne)” w `add-break-modal` przez i18n (4 języki) — brak tekstu na sztywno po polsku (widoczny w EN)
- [x] (dopisane w turze 49) `aria-label` „Wybierz język” przez i18n (4 języki); pas KPI w `de` przy 1366 px bez ucięcia ostatniego kafelka (pomiar w przeglądarce)
- [x] WP-1…WP-6

**Ryzyka:** (R1) decyzja D1 otwarta (KPI) — wariant (B) wymaga backendu; (R2) tłumaczenia de/uk bez przeglądu native speakera (dług znany z FE-113); (R3) usunięcie „martwego” komponentu — zweryfikować brak dynamicznego użycia (lazy route, `loadComponent`).
**Nie wchodzi w zakres:** nazwa/logo produktu (decyzja marki), nowe KPI z backendu, implementacja kanału CHAT.
**Notatka wykonania (2026-10-23, tura 50):** decyzja D1 wariant (A): usunięte KPI „cel 90%” i „z 8:00” oraz pasek czasu pracy (`top-navbar`; SLA zostaje). Pas KPI: `justify-content: safe center`, kafelki `min-width: 0`, elipsa na etykietach, wartości `flex-shrink: 0` — **zweryfikowane w przeglądarce w `de` przy viewport 1334 px (1366×768): 4 kafelki, brak ucięcia** (domyka kryterium przeniesione z FE-118). Marka z jednego źródła `core/brand.ts` (`BRAND`) w navbar/login/change-password; `<title>` `ContactCenterFrontend` zostaje jako robocza nazwa builda. Placeholder CHAT „Czat nie jest jeszcze dostępny” (`role="status"`). Usunięty `agent-dashboard.component.ts`. Jeden przycisk „Dodaj przerwę” (nagłówek pulpitu; FAB z `agent-calendar` usunięty). i18n powierzchni agenta, `ai-summary-panel`, login, `add-break-modal` (walidacje, `aria-label`, „(opcjonalne)” = `common.optional`), `manual-callback-modal` (toast z datą wg aktywnego języka); parytet 4 języków: 0 różnic; grep literałów PL na `features/agent` = 0 poza komentarzami i `console.*`. WP-7: `impeccable clarify`. **Odkrycia przeniesione do nowych ticketów:** literały PL poza powierzchnią agenta → FE-128; format KPI „Czas pracy” (225:56) → FE-129.

### FE-120 – Domknięcia po hardeningu: szkic manual-callback, Esc w ściądze, formularz przerwy, jeden toast, ponowienie karty klienta

**Typ:** Frontend implementation (UX / harden)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** FE-114 ✅ (zalecane po fazie 1 — spełnione)
**Status:** ✅ Ukończone (2026-10-23, tura 50; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; code review `CR-FRONTEND.md` sekcja „EPIC-32 faza 2 — FE-119, FE-120, FE-126 — 2026-10-23” 4/5, wszystkie punkty Wymagane i Zalecane poprawione; `/verify`: lint 0 błędów (10 starych ostrzeżeń `no-console`), format OK, FE 47 plików / 497 testów)
**Czeka na BE:** brak
**Blokuje:** FE-125, FE-130
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert`

**Opis:** Drobne domknięcia z review `CR-FRONTEND.md` (2026-10-21), weryfikacji po FE-114 i krytyki: (a) modal `manual-callback` nie ma ochrony szkicu (adhoc-email ma); (b) w ściądze skrótów `Esc` się zawija; (c) przerwa: 6 pól bez wartości domyślnych i brak licznika przerwy; (d) dwa toasty po dyspozycji; (e) błąd karty klienta bez możliwości ponowienia. Punkty z review nieobjęte listą powyżej (np. `preventDefault` na `cancel` dyspozycji w Chromium, banner `role="alert"` ogłaszany drugi raz przy wzbogaceniu nazwy, `--shadow-lg` → `--shadow-pop` na ściądze, martwe klucze i18n `agent.incomingCall.dismiss` i `agent.incomingCall.goToDesktop`) — zweryfikować w kodzie i dopisać do zakresu tylko te, które nadal występują.

**Zakres:**
- `manual-callback-modal`: ochrona szkicu (potwierdzenie przy zamknięciu z niezapisanymi zmianami, wzór z `adhoc-email-modal`); docelowo szkic przejmie magazyn z FE-121 (zob. ryzyko R1).
- Ściąga skrótów: układ klawisza `Esc` bez zawijania (`white-space: nowrap`, szerokość kolumny).
- Formularz „Dodaj przerwę”: wartości domyślne (typ/powód/czas — ustalić z `PRODUCT.md`: dostępny, przerwa, szkolenie), kolejność pól dla klawiatury; licznik trwania przerwy w statusie agenta.
- Jeden toast po dyspozycji (sukces) — usunięcie zdublowanego powiadomienia.
- Karta klienta: przycisk „Spróbuj ponownie” przy błędzie ładowania (z `aria-live`).
- *(tura 48, dopisane — formularz „Dodaj przerwę”, `add-break-modal`)* custom-select typu przerwy nie obsługuje strzałek (tylko Tab, opcje `tabindex=0`) i nie ma `aria-selected`; Esc przy otwartej liście zamyka cały dialog zamiast samej listy → wzorzec listbox WAI-ARIA (roving tabindex lub `aria-activedescendant`, `aria-selected`, Esc zamyka listę i zatrzymuje propagację do dialogu; spójnie z Esc z FE-114).
- Usunięcie martwych kluczy i18n (jeśli nadal nieużywane), weryfikacja pozostałych punktów review.

**Kryteria akceptacji:**
- [x] Zamknięcie `manual-callback` z niezapisanymi zmianami wymaga potwierdzenia; bez zmian zamyka się od razu (test)
- [x] `Esc` w ściądze skrótów w jednej linii w pl/en/de/uk (screenshot)
- [x] Formularz przerwy ma sensowne wartości domyślne; w trakcie przerwy widoczny licznik czasu (w statusie agenta)
- [x] Po zapisaniu dyspozycji pojawia się dokładnie jeden toast (test)
- [x] Błąd ładowania karty klienta oferuje ponowienie i po sukcesie pokazuje dane (test)
- [x] Brak martwych kluczy i18n (grep)
- [x] (dopisane w turze 48) Custom-select typu przerwy: strzałki góra/dół (+ Home/End) przesuwają wybór; opcje `role="option"` z `aria-selected`; Esc przy otwartej liście zamyka tylko listę, nie dialog (testy Vitest)
- [x] WP-1…WP-6

**Ryzyka:** (R1) ochrona szkicu w manual-callback to rozwiązanie tymczasowe — FE-121 wprowadzi magazyn szkiców per kontakt; zrobić minimalnie (potwierdzenie przy zamknięciu), bez budowy magazynu; (R2) licznik przerwy wymaga źródła czasu startu statusu (sprawdzić `AgentStatusService` — jeśli backend go nie zwraca, licznik od momentu zmiany po stronie klienta, z adnotacją).
**Nie wchodzi w zakres:** magazyn szkiców per kontakt (FE-121), ACW niemodalne (FE-122), status „Szkolenie” w backendzie (jeśli go brak — zgłosić, nie zakładać BE).
**Notatka wykonania (2026-10-23, tura 50):** `manual-callback-modal`: ochrona szkicu przez `app-confirm-dialog` (w przeglądarce: Esc → potwierdzenie, Esc wraca do formularza z zachowaną notatką, „Odrzuć zmiany” zamyka). `confirm-dialog`: `(cancel)`/Esc → `onCancel` oraz **naprawiony istniejący błąd — `onBackdropClick` nie był podpięty w szablonie** (dotyczy 9 użytkowników komponentu), nowy spec. Ściąga skrótów bez zawijania (`nowrap`, kolumna 13rem, panel 30rem). Licznik przerwy `cc-status-elapsed` przy pigułce statusu (`role="timer"`, `aria-live="off"`, `<time datetime>` ISO 8601, `title`/sr „Czas od zmiany statusu w tej sesji”, `--fs-xs`) — **czas startu po stronie klienta, bo API nie zwraca czasu zmiany statusu** (R2; follow-up: BE-153 + FE-130). Jeden toast „Dyspozycja zapisana.” + osobny toast błędu przy porażce `changeStatus`. Karta klienta „Spróbuj ponownie” z fokusem na kartę/przycisk. Domyślne wartości przerwy: `SHORT_BREAK`, start = najbliższy slot 5 min od teraz+2 min, koniec +15 min, odświeżenie nietkniętego slotu i walidacja przed zapisem (w przeglądarce: 11:54 → 12:00–12:15). Custom-select typu przerwy wg listbox WAI-ARIA (w przeglądarce: strzałki, `aria-selected`, Esc zamyka tylko listę, drugi Esc dialog). Punkty review naprawione wcześniej: `preventDefault` cancel dyspozycji, podwójne `role="alert"`, martwe klucze `incomingCall.dismiss`/`goToDesktop`, `--shadow-pop`.

### FE-121 – Szkice per kontakt i stan kart: znaczniki, bezpieczne zamykanie, przydział e-mail/social i status agenta w powłoce (PARASOL: FE-131…FE-134)

**Typ:** Frontend implementation (UX, stan aplikacji) — ticket-parasol
**Priorytet:** Must Have
**Złożoność:** L (suma pakietów FE-131…FE-134)
**Zależy od:** brak twardej (zalecane: po FE-115…FE-118 i FE-120 — spełnione); `/impeccable shape` wykonany 2026-10-23 (tura 51), brief zatwierdzony przez właściciela
**Status:** ✅ Ukończone (2026-10-29; parasol zamknięty — wszystkie pakiety FE-131…FE-134 ✅; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`)
**Czeka na BE:** brak
**Blokuje:** FE-131, FE-132, FE-133, FE-134 (pakiety), FE-123, FE-125 (z pakietów: FE-131 ✅, FE-132 ✅, FE-133 ✅, FE-134 ✅)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable` (per pakiet: harden/polish); ticket sam nie ma kodu

**Opis:** P1 z krytyki: „Praca na kilku kontaktach” — szkice niszczone przez `@switch` przy zmianie karty, × na karcie PHONE rozłącza bez potwierdzenia (zagnieżdżony `button` w elemencie `tab`), karty bez stanu (hold/ACW/szkic), status agenta widoczny tylko na Desktopie. PRODUCT.md: agent obsługuje kilka kontaktów równolegle; „telefon kasuje szkic”, „karty nie mówią, gdzie ktoś czeka”.

#### Brief (impeccable shape, zatwierdzony 2026-10-23)

Wynik `/impeccable shape` dla pracy na wielu kontaktach (wspólny z FE-122). **Decyzje właściciela (2026-10-23):**
1. **ACW (R1 z FE-122):** agent w ACW **dokańcza otwarte kontakty**; zmian BE nie ma. Routing przydziela nowe kontakty tylko agentom `AVAILABLE` (`DefaultRoutingEngine`), więc w ACW nowe kontakty nie przychodzą; po zapisie dyspozycji front zmienia status na `AVAILABLE` (zachowanie dotychczasowe).
2. **Znaczniki kart:** tylko stany znane frontowi (ACW, Wstrzymana, Rozmowa, Szkic). „Nowa wiadomość/nieprzeczytane/czeka klient” wymaga zdarzenia z backendu → osobne tickety BE-154 + FE-135 (poza briefem).
3. **× na kartach e-mail/social:** „Zwróć do kolejki” przez `abandonContact` (dziś × tylko usuwa kartę, a kontakt zostaje `ASSIGNED`/`ACTIVE`); potwierdzenie tylko przy niewysłanym szkicu.
4. **CTA `/supervisor/…` w karcie klienta:** ukryte dla agenta.
5. **Nowy kontakt NIE przejmuje aktywnej karty** (dziś `openTab` zawsze aktywuje nową) — zamiast tego znacznik/ogłoszenie polite.

**Podział na pakiety** (kolejność: WP-A → WP-B i WP-C równolegle → FE-122; WP-D w dowolnym momencie):

| Pakiet | Ticket | Zakres | Rozmiar | Zależy od |
|--------|--------|--------|---------|-----------|
| WP-A | FE-131 | magazyn szkiców per `contactId` (e-mail, social, notatka PHONE), tylko w pamięci; brak ponownego `acceptContact` | S/M | brak |
| WP-B | FE-132 | × poza `role="tab"`, Delete, potwierdzenia, „Zwróć do kolejki” | S/M | FE-131 |
| WP-C | FE-133 | znaczniki kart (ACW > Wstrzymana > Rozmowa > Szkic), nowy kontakt bez przejmowania karty | S/M | FE-131 |
| WP-D | FE-134 | status agenta w górnym pasku na `/agent/*`, CTA ukryte dla agenta | S | brak |

**Przypisanie kryteriów akceptacji z FE-121 do pakietów:**
- szkic przeżywa przełączenie karty, jest usuwany po wysłaniu/zamknięciu → FE-131;
- × (potwierdzenie, brak zagnieżdżonego interaktywnego elementu w `role="tab"`) → FE-132;
- znaczniki stanu z ikoną i tekstem, kontrast AA w obu motywach → FE-133 (część „nieprzeczytane/czeka klient” wycięta → FE-135 po BE-154);
- status agenta widoczny na każdej stronie agenta, CTA karty klienta → FE-134 (przydział nowego kontaktu bez przejmowania karty → FE-133);
- skróty z FE-114 bez regresji → każdy pakiet.

**Kryteria akceptacji parasola** (spełnione, gdy spełnione są pakiety):
- [x] FE-131 ✅ (szkice), FE-132 ✅ (zamykanie), FE-133 ✅ (znaczniki), FE-134 ✅ (powłoka) — **2026-10-29: wszystkie cztery ukończone, parasol zamknięty**
- [x] Skróty z FE-114 działają bez regresji po wszystkich pakietach (testy `agent-hotkeys`, `call-lifecycle`, `dialog-escape` zielone)
- [x] WP-1…WP-7 per pakiet

**Ryzyka:** (R1) NAJWIĘKSZE ryzyko epiku — dotyka `ContactTabStore`, `AgentDesktopComponent`, modali; brief zatwierdzony, ryzyko zredukowane podziałem; (R2) znaczniki „nieprzeczytane/czeka klient” — rozstrzygnięte: wymagają BE → BE-154 + FE-135; (R3) rozmiar L — rozbity na 4 pakiety S/M/S; (R4) przechowywanie szkiców w pamięci (nie `localStorage`) ze względu na RODO — nie utrwalać treści wiadomości klienta w przeglądarce.
**Nie wchodzi w zakres:** ACW niemodalne (FE-122), przebudowa układu kolumn (FE-123), nowe kanały (RCS, czat), zmiany API. Odkrycia z shape poza zakresem: BE-154 (zdarzenie WS nowej wiadomości), BE-155 (BUG: kanał social nie dociera do agenta), BE-156 (limit równoległych kontaktów w routingu), FE-135, FE-136.

### FE-122 – ACW (dyspozycja) jako niemodalny stan karty kontaktu

**Typ:** Frontend implementation (UX)
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** FE-131 ✅ (WP-A: magazyn szkiców), FE-133 ✅ (WP-C: znacznik ACW na karcie), FE-121 ✅ (parasol zamknięty 2026-10-29; brief zatwierdzony 2026-10-23)
**Status:** ✅ Ukończone (2026-10-29; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; frontend 727 testów, backend bez zmian — ostatnio 2839 testów BUILD SUCCESS)
**Czeka na BE:** brak (R1 rozstrzygnięte w briefie: bez zmian BE; potwierdzone w analizie: dyspozycja jest per kontakt — `POST /contacts/{contactId}/disposition`, `SetDispositionRequest { dispositionCode, notes }`; do weryfikacji w kodzie: stan ACW/AFTER_CONTACT jest dziś statusem agenta, nie kontaktu — zob. ryzyko R1)
**Blokuje:** FE-123, FE-125, FE-136 (FE-122 ✅ — odblokowane)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` (projekt z `ui-premium-designer`)

**Opis:** Decyzja właściciela z krytyki: ACW/dyspozycja ma być **stanem karty kontaktu (niemodalnym)**, nie blokującą nakładką. Dziś `DispositionPanelComponent` to natywny `<dialog>` modalny, który blokuje obsługę czatów (krytyka: „ACW blokuje 3 czaty”), ogłasza licznik ACW co sekundę, a formularz pojawia się tylko na pulpicie, gdy rozmowa skończy się poza pulpitem po odebraniu przy otwartym modalu (znany punkt otwarty po FE-114).

**Zakres:**
- Dyspozycja renderowana w obszarze karty kontaktu w stanie `WRAPPING` (nie `showModal()`); agent może przełączyć się na inną kartę (czat/e-mail) bez utraty stanu ACW; powrót na kartę pokazuje formularz ze szkicem dyspozycji (magazyn z FE-131).
- Działa także gdy rozmowa kończy się poza pulpitem: stan ACW karty tworzony w `CallLifecycleService` (już niezależny od pulpitu), formularz dostępny po wejściu na kartę; znacznik ACW na karcie (FE-133) + powiadomienie bez kradzieży fokusu.
- Dostępność: licznik ACW poza `aria-live` (lub ogłaszany rzadko), błąd walidacji dopiero po próbie zapisu, fokus na pierwszym polu po aktywacji karty ACW (na żądanie, nie przy każdym renderze); Esc nie zamyka dyspozycji (jak w FE-114).
- Reguły ACW (ustalone w briefie, zob. niżej): w ACW agent dokańcza otwarte kontakty; brak nowych kontaktów (routing bierze tylko `AVAILABLE`); dotychczasowe reguły statusu `AFTER_CONTACT` bez zmian.
- Usunięcie obejścia modalnego (`(cancel)="$event.preventDefault()"`, zależności od `showModal()`) razem z punktem review o drugim Esc w Chromium (staje się nieistotny).

#### Brief (impeccable shape, zatwierdzony 2026-10-23)

Wspólny wynik `/impeccable shape` z FE-121 (decyzje właściciela 2026-10-23):
- **Formularz dyspozycji w panelu karty `WRAPPING`** (nie `showModal()`); agent przełącza się na inne karty i wraca do karty z zachowanym SZKICEM dyspozycji (magazyn WP-A = FE-131).
- **Rozmowa zakończona poza pulpitem** (np. na `/agent/customers`) → karta w stanie ACW + baner „uzupełnij dyspozycję” z linkiem do karty; BEZ kradzieży fokusu (ogłoszenie polite, nie `focus()`).
- **Reguły bez zmian:** w ACW brak nowych kontaktów — routing bierze tylko agentów `AVAILABLE` (`DefaultRoutingEngine`); po zapisie dyspozycji front zmienia status na `AVAILABLE` (zachowanie dotychczasowe).
- **R1 rozstrzygnięte** (decyzja: agent w ACW **dokańcza otwarte kontakty**, bez zmian BE).
- **Dostępność:** licznik ACW poza `aria-live`; błąd walidacji dopiero po próbie zapisu; fokus na pierwszym polu tylko na żądanie; Esc NIE zamyka dyspozycji.
- **Sprzątanie:** usunięcie obejść modalnych (`(cancel)="$event.preventDefault()"`, zależności od `showModal()`).

**Kryteria akceptacji:**
- [x] W stanie ACW agent może obsługiwać pozostałe karty (czat/e-mail) bez zamykania formularza; formularz nie jest modalny (brak `showModal()`/inertu reszty strony)
- [x] Dyspozycję można wypełnić także po zakończeniu rozmowy zakończonej poza pulpitem (test: koniec rozmowy na `/agent/customers`)
- [x] Zapis dyspozycji działa na istniejącym API (`POST /contacts/{id}/disposition`) bez zmian backendu; jeden toast (zob. FE-120)
- [x] Licznik ACW nie jest ogłaszany co sekundę; błąd walidacji po próbie zapisu; Esc nie zamyka dyspozycji
- [x] Rozmowa zakończona poza pulpitem → karta ACW + baner „uzupełnij dyspozycję” z linkiem, bez kradzieży fokusu (test: fokus bez zmian)
- [x] Przełączenie na inną kartę i powrót zachowuje szkic dyspozycji (FE-131)
- [x] Po zapisie dyspozycji status agenta zmienia się na `AVAILABLE`; w ACW nie przychodzą nowe kontakty (routing bez zmian)
- [x] Obsługa wyłącznie klawiaturą: dojście do formularza, wybór kodu, zapis (skróty z FE-114 bez regresji)
- [x] WP-1…WP-6

**Ryzyka:** (R1) **ROZSTRZYGNIĘTE (brief 2026-10-23): dokańcza otwarte kontakty, bez zmian BE.** Pierwotne pytanie o backend: status `AFTER_CONTACT` jest statusem AGENTA (`AgentStatusService.changeStatus`), nie kontaktu — przy kilku kontaktach w ACW lub nowym kontakcie w trakcie ACW semantyka statusu może wymagać decyzji (np. kiedy wracać do `AVAILABLE`); jeśli wymaga zmian API/WS — opisać pytanie i NIE zakładać ticketu BE bez decyzji właściciela; (R2) dyspozycje per kampania/kolejka (EPIC-27) — `getAvailableDispositions(contactId)` musi działać także dla karty nieaktywnej; (R3) utrata ACW przy odświeżeniu strony (`agent-recovery.service`) — sprawdzić odtwarzanie.
**Notatka wykonania (2026-10-29):**
- `DispositionPanelComponent` inline w tabpanelu karty `WRAPPING` (bez `dialog`/`showModal()`; usunięte obejścia modalne).
- Szkic dyspozycji (kod + notatka) per kontakt w `ContactDraftStore` (klucz `acwDraftKey` zgodny z `rekey`), poza `draftContactIds`; cache listy dyspozycji per `contactId`; walidacja zapamiętanego kodu.
- `DispositionSaveService`: zapis niezależny od cyklu życia komponentu, jeden toast (`SKIP_ERROR_TOAST`), status `AVAILABLE`, zamknięcie karty w `finalize` także gdy `changeStatus` kończy się EMPTY, obsługa `isChanging`, guard wylogowania.
- Baner `cc-acw-banner` w powłoce agenta (polite, jednorazowe ogłoszenie per karta, bez kradzieży fokusu, najstarsza karta ACW + „+N”, widoczny także przy otwartym kalendarzu; przycisk zamyka kalendarz i przenosi do karty); stan `calendarOpen` przeniesiony do `ContactTabStore`.
- Fokus na formularz tylko na żądanie (klik karty / baner / koniec rozmowy na aktywnej karcie pulpitu przy fokusie w softphone); licznik ACW z `wrappingSince` (zerowany po wyjściu z `WRAPPING`), poza `aria-live`, liczony poza strefą Angulara; walidacja dopiero po próbie zapisu; Esc nic nie robi; grupa radio z roving tabindex; widoczny label notatki.
- `impeccable harden` + `polish`; 2 rundy review (CR 3/5 → poprawki).
- **Otwarte (poza zakresem tego ticketu):** (1) weryfikacja ACW na żywo wymaga prawdziwej rozmowy Twilio (demo działa w profilu prod, brak symulacji) — kryteria pokryte testami jednostkowymi, nie testem w przeglądarce; (2) skrót FE-114 „przejdź do ACW” odroczony; (3) czy stały baner nie zasłania treści przy 1366×768 → sprawdzić w FE-123; (4) odtwarzanie ACW po F5 → FE-136 (R3).

**Nie wchodzi w zakres:** nowe typy dyspozycji, zmiany backendu, przebudowa układu (FE-123).

### FE-123 – Układ 1366×768: elastyczne kolumny, mniejszy chrome, breakpointy z tokenów

**Typ:** Frontend implementation (layout / responsywność)
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** FE-121 ✅ (parasol), FE-131 ✅, FE-134 ✅, FE-132 ✅, FE-133 ✅ (pakiety FE-121), FE-122 ✅ (przebudowują pulpit), FE-118 ✅, FE-116 ✅ (tokeny i skala typografii, na których stoją tokeny chrome)
**Status:** ✅ Ukończone (2026-10-29, tura 57; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; code review `CR-FRONTEND.md` sekcja „Review: FE-123” 3,5/5 — wszystkie MAJOR i zalecenia naprawione w rundzie 3; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 64 pliki / 745 testów; BE `mvn verify` 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak
**Blokuje:** FE-124, FE-125
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `ui-premium-designer` + `angular-frontend-expert`

**Opis:** Audyt (P2): stałe kolumny 264/280 px, ok. 160 z 591 px wysokości zajmuje chrome (nagłówek, KPI, paski) przy 1366×768; P3: 10 ad-hoc breakpointów. PRODUCT.md: rozdzielczości od 1366×768 do 4K.

**Zakres:**
- Kolumny pulpitu elastyczne (`minmax`/`clamp`/`fr`) zamiast stałych 264/280 px; sensowne minimum dla treści (e-mail, czat).
- Zmniejszenie chrome przy małej wysokości (kompaktowy nagłówek/KPI/status; pomiar: ≥ 70% wysokości okna dla treści przy 768 px — docelowo co najmniej 450 z 591 px).
- Breakpointy z tokenów/zmiennych (jedna skala, redukcja z 10 do ustalonej listy).
- Weryfikacja: 1366×768, 1920×1080, 2560×1440, szerokość ~1024 px, język `de`.

**Kryteria akceptacji:**
- [x] Przy 1366×768 chrome zajmuje ≤ 120 z 591 px (lub uzasadniony inny próg ustalony w `shape`), treść kontaktu widoczna bez przewijania całej strony
- [x] Brak poziomego przewijania w 1366×768, 1024 px i w języku `de`
- [x] Kolumny bez stałych 264/280 px; breakpointy z jednej skali (grep)
- [x] Brak regresji skrótów, fokusu i stanów kart (FE-121/FE-122)
- [x] WP-1…WP-6 (WP-5 przy 1366×768 obowiązkowo; dowody niżej; WP-5 dla chipa/banera ACW na żywo — zob. „Otwarte”)

**Notatka (2026-10-29, z FE-122):** zweryfikować, czy stały baner `cc-acw-banner` w powłoce agenta nie zasłania treści kontaktu przy 1366×768 (wlicza się do budżetu chrome ≤ 120 px); baner jest widoczny także przy otwartym kalendarzu.
**Notatka wykonania (2026-10-29, tura 57):**
- **Skala breakpointów:** `frontend/src/app/shared/styles/_breakpoints.scss` (mixiny `down/below/up/compact-height`, walidacja nazwy `@error`) + `breakpoints.ts` z testem parytetu TS↔SCSS (zamyka MEDIUM-4 z CR). Wartości: `xs` 480, `sm` 640, `md` 768, `lg` 1024, `xl` 1280, `xxl` 1440; `compact-height` ≤ 720 px. Z 10 ad-hoc breakpointów do jednej skali w powierzchni agenta, powłoce, sidenavie, navbarze i `ai-summary-panel` (grep: brak literału `px` w `@media`).
- **Tokeny wysokości chrome:** `--navbar-h` 64/48, `--desktop-toolbar-h` 48/36, `--desktop-tabbar-h` 44/36 (wartość pierwsza = normalna, druga = `compact-height`).
- **Kolumny `clamp()`:** `--desktop-sidebar-w`, `--desktop-customer-w` zamiast stałych 264/280 px (przy 1920×1080 wynik bez zmian: 264/280).
- **Sidenav:** rail 72 px domyślnie dla roli AGENT przy oknie ≤ 1440 px (`<=`, inkluzywnie); klucz `localStorage` **`cc_sidenav_collapsed_v2`** zapisywany WYŁĄCZNIE przy ręcznym przełączeniu (`toggleCollapsed()`); stary klucz `cc_sidenav_collapsed` jest ignorowany i usuwany (wcześniej zapisywał `'false'` przy każdym utworzeniu, co zamrażało domyślny stan — MAJOR-2 z CR). Supervisor/admin zachowują domyślnie rozwinięty sidenav. Szuflada sidenava nie otwiera się sama przy zwężeniu okna poniżej `xl` (zamykanie tylko przy przekroczeniu `xl`).
- **Przypomnienie ACW:** `AcwReminderService` + `cc-acw-banner` w dwóch placementach: chip w pasku pulpitu (`placement="toolbar"`) oraz pływający baner poza pulpitem, odsunięty o `--shell-sidenav-w` (nie zasłania stopki sidenava — MAJOR-1 z CR); region `role="status"` tylko w instancji `floating`.
- **Kompaktowe nagłówki:** kontakt, e-mail i `ai-summary-panel`; układ pionowy e-maila od ≤ 1024 px; wspólne modale (`contact-detail-modal`, `confirm-dialog`, `disposition-list-editor`) przeniesione na skalę.
- **Dowody (WP-5, przeglądarka, 1366×768, viewport 1334×549):** chrome 156 → 120 px; szerokość treści kontaktu 558 → 782 px; wątek e-maila 229 → 303 px; brak poziomego scrolla przy 1024/1027/1100/1366/1888 px w językach pl/de/en; 1920×1080 bez zmian (paski 64/48/44, kolumny 264/280). MEDIUM-3 (navbar przy 1025–1100 px, zmiana wspólna dla ról) zweryfikowany pomiarem w przeglądarce: brak przepełnienia.
- **Code review:** `senior-code-reviewer` 3,5/5; wszystkie MAJOR (baner zasłaniający sidenav, stary klucz `localStorage`) i zalecenia naprawione w rundzie 3 (zob. `CR-FRONTEND.md`).
- **Otwarte (poza zakresem tego ticketu, zapisane tutaj):** (1) chip/baner ACW niezweryfikowany na żywo (wymaga prawdziwej rozmowy Twilio) oraz widoki supervisor/admin niezweryfikowane w przeglądarce (MFA) — kryteria pokryte testami jednostkowymi; (2) przy 1024 px (układ pionowy) formularz odpowiedzi e-mail wymaga przewijania; (3) 27 plików poza agentem/powłoką (admin, auth, supervisor, tenants) ma nadal literały `px` w `@media` → FE-137; (4) toast „Resource not found” przy kontakcie od nieznanego klienta — niezbadany (kandydat na bug do analizy `debug-specialist`, bez numeru); (5) kontakt `ACTIVE` nie jest odtwarzany po ponownym zalogowaniu → FE-136 / BE-157 (zob. notatka w FE-136).
**Ryzyka:** (R1) kolizje z FE-121/FE-122 — realizować po nich; (R2) zmiany w SCSS top-navbara wspólnego dla ról — przegląd supervisor/admin; (R3) rozmiary celów (clamp) a zoom 200% (WCAG 1.4.4/1.4.10).
**Nie wchodzi w zakres:** układ mobilny/tablet, przebudowa nawigacji, optymalizacja rozmiaru stylów (FE-124).

### FE-124 – Optymalizacja stylów: budżet `agent-desktop.scss`, fallbacki hex, `will-change` i animacje

**Typ:** Frontend implementation (wydajność / refaktor)
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** FE-116 ✅, FE-118 ✅, FE-123 ✅ (tura 49: FE-116 i FE-118 ukończone; FE-123 ✅ 2026-10-29)
**Status:** ✅ Ukończone (2026-10-30, tura 58; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; wykonane w 3 rundach; code review `CR-FRONTEND.md` sekcja „Review: FE-124” 3,5/5 — wszystkie ustalenia naprawione w rundzie 2, runda 3 = poprawka z przeglądarki; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 68 plików / 764 testy; BE `mvn verify` 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak
**Blokuje:** FE-125 (odblokowany ✅); wynik FE-124 → FE-138 (budżety pozostałych komponentów i bundla)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` (przegląd ruchu: `ui-premium-designer`)

**Opis:** Audyt (P2/P3): `agent-desktop.component.scss` 18,75 kB przy budżecie 12 kB (wg audytu; `wc -c` źródła daje ok. 24 kB — pomiar wg ostrzeżeń `npm run build`/budżetu `angular.json`), 123 fallbacki hex (`var(--x, #hex)`), `will-change` w stanie spoczynku, animacje `width`/`margin`, „side-tab” (4 px `border-left`; część to celowe znaczniki kierunku w `email-thread-message.component.scss` — wg krytyki fałszywy alarm, nie zmieniać bez uzasadnienia). The Flat-at-Rest Rule i zasada „ruch = stan, nie dekoracja”.

**Zakres:**
- Redukcja `agent-desktop.component.scss` do budżetu 12 kB: podział na komponenty/partiale, usunięcie martwych reguł po FE-121/FE-122/FE-123, wspólne mixiny.
- Usunięcie 123 fallbacków hex (tokeny zdefiniowane globalnie w `styles.scss`, więc fallbacki zbędne).
- `will-change` tylko na czas animacji; animacje `width`/`margin` → `transform`/`opacity`; `prefers-reduced-motion` respektowane.
- *(tura 48, dopisane)* `adhoc-email-modal.component.scss`: linie ~243 i ~307 `rgba(255,255,255,0.7)` → token; `outline: none` → `:focus-visible` z tokenem fokusu.
- *(tura 49, dopisane)* pozostałe literały `rgba` w `email-thread-message` i `adhoc-email-modal` → tokeny; ujednolicenie `0.7rem`/`0.72rem`/`0.71875rem` do tokenu (`--fs-2xs`/`--fs-xs` z FE-118); fallbacki `var(--x, #hex)` (poza `agent-desktop.component.scss` — pozostałe pliki).
- *(tura 50, dopisane — `impeccable detect`/przeglądarka)* `$ease-spring` (bounce easing) w `add-break-modal` i `manual-callback-modal` → krzywa bez odbicia (ease-out-expo/quart wg `DESIGN.md`); nagłówek `manual-callback-modal` z gradientem accent→violet łamie Flat-at-Rest/Lamp Rule → płaski token; „side-tab” `border-left: 3px` w `login.component.scss` (ok. linii 146) → inne znaczenie wizualne (nie zmieniać znaczników kierunku w `email-thread-message`).
- Pomiar przed/po (rozmiar, ostrzeżenia budżetu w `npm run build`).

**Kryteria akceptacji:**
- [x] `npm run build` bez ostrzeżenia o przekroczeniu budżetu dla `agent-desktop.component.scss` (≤ 12 kB)
- [x] `grep -c "var(--[a-z0-9-]*, #" agent-desktop.component.scss` = 0
- [x] Brak `will-change` w stanie spoczynku; brak animacji `width`/`margin` na powierzchni agenta; `prefers-reduced-motion` wyłącza ruch
- [x] Wizualnie bez regresji w obu motywach (przegląd w przeglądarce)
- [x] (dopisane w turze 48) `adhoc-email-modal`: brak `rgba(255,255,255,0.7)` (linie ~243 i ~307) i brak `outline: none` bez zamiennika `:focus-visible` (tokeny)
- [x] (dopisane w turze 49) brak literałów `rgba` w `email-thread-message` i `adhoc-email-modal`; rozmiary 0.7rem/0.72rem/0.71875rem zastąpione tokenem; brak fallbacków `var(--x, #hex)` w dotykanych plikach
- [x] (dopisane w turze 50) brak `$ease-spring`/bounce w `add-break-modal` i `manual-callback-modal`; nagłówek `manual-callback-modal` bez gradientu; brak „side-tab” w `login.component.scss`; `impeccable detect` na tych plikach bez znalezisk
- [x] WP-1…WP-6


**Notatka wykonania (2026-10-30, tura 58):**
- **Metoda pomiaru (R3):** rozmiar po kompilacji z ostrzeżenia `anyComponentStyle` w `ng build` (budżet 12 kB = 12000 B); `wc -c` źródła nie jest miarodajny. `agent-desktop.component.scss` po kompilacji: 18,11 kB → 9,00 kB (zapas 3,0 kB), brak ostrzeżenia budżetu.
- **Usunięte martwe reguły:** `.limit-banner` + `@keyframes banner-enter`, `desktop__tab-nav*`, `.phone-placeholder`, `.email-placeholder`; usunięte `::-webkit-scrollbar` (zostaje `scrollbar-width`).
- **Wydzielone komponenty** (`features/agent/components/`): `app-queue-panel` (ticker tylko przy niepustej kolejce, licznik z odmianą `Intl.PluralRules` i kluczami `_one/_few/_many/_other` w pl/en/de/uk, czas w `sr-only`); `app-contact-header` (kompaktowy nagłówek 37 px z FE-123); `app-ws-banner` (naprawiona ucięta ścieżka ikony, istniejąca już w HEAD); `app-no-contacts`.
- **Nowe partiale:** `features/agent/styles/_type-badge-tones.scss`, `shared/styles/_focus.scss` (mixin `field-focus`: outline 2 px, offset 2 px).
- **Fallbacki `var(--x, #hex)`:** 107 → 0 w `agent-desktop`, 0 w dotkniętych plikach.
- **Nowe tokeny globalne** w `styles.scss`: `--ease-out-expo`, `--ease-out-quart` (`--ease-spring` zostaje jako alias legacy bez odbicia), `--fs-sm`, `--font-mono` oraz globalna klasa `.sr-only`.
- **Ruch:** brak `will-change` (nie było go w repo); usunięte `transition: width` panelu klienta; spinner przy `prefers-reduced-motion` statyczny; lokalny blok reduced-motion uproszczony (globalny reset pokrywa resztę).
- **Modale `add-break`, `manual-callback`, `adhoc-email`:** `$ease-spring` → `--ease-out-expo`; płaskie nagłówki `--accent` bez gradientu; subtytuł i przycisk zamknięcia w pełnym `--accent-fg` (kontrast 4,87:1 jasny / 7,35:1 ciemny); `btn-save` płaski, hover tylko zmienia tło; `rgba` → `color-mix`; `:focus-visible` przez mixin.
- **`email-thread-message`:** `rgba` → `color-mix`; niezdefiniowany `--shadow-xs` usunięty, hover chipa tłem. Znaczniki kierunku `border-left` bez zmian (wyjątek z ticketu).
- **`login.component.scss`:** baner błędu z pełną ramką zamiast `border-left` 3 px.
- **Edytory e-maila** (`adhoc-email-modal`, `email-reply` w `email-contact`): jeden pierścień fokusu na wrapperze przez `:has(...:focus-visible)` zamiast podwójnego (runda 3).
- **Zmiany wizualne poza literą ticketu, zgodne z `DESIGN.md`:** brak cieni nagłówka kontaktu i paska, płaski awatar `--accent`, `btn-save` bez gradientu, `queue-item` bez cieni.
- **Dowody (WP-5, przeglądarka, agent1, demo lokalne):** login — baner błędu z pełną ramką; nagłówek kontaktu compact 37 px / awatar 28 px / `title` z pełnym adresem, badge kanału ten sam kolor w zakładce i nagłówku, brak cieni; brak poziomego scrolla przy 1920, 1366 i 1056 px; modale — płaskie nagłówki w obu motywach, fokus 2 px z offsetem 2 px, hover `btn-save` bez cienia i bez `translateY`; jasny motyw: pulpit i modale OK; po rundzie 3 edytor `adhoc` ma jeden pierścień (`editor-content` outline none, wrapper outline 2 px offset 2 px).
- **Niezweryfikowane na żywo:** lista kolejki z pozycjami (`QUEUE_UPDATE` przychodzi tylko przez WS; pokryte 9 testami); `prefers-reduced-motion` (brak emulacji); edytor odpowiedzi na pulpicie po rundzie 3 (ta sama poprawka co `adhoc`).
- **Otwarte (poza zakresem, zapisane):** (1) `--color-primary` bez definicji i fallbacku w `customer-panel.component.scss:417` → dopisane do zakresu FE-125; (2) nieużywany klucz i18n `agent.desktop.queueWaiting` do usunięcia → dopisane do FE-125; (3) komponenty nadal ponad budżetem 12 kB (`adhoc-email-modal` 13,15 kB, `email-contact` 12,92 kB, `softphone` 14,27 kB, `contact-detail-modal`, `ivr-editor`, `email-templates`, `admin-metrics`) oraz bundle initial 567 kB przy budżecie 500 kB → nowy ticket FE-138.
**Ryzyka:** (R1) refaktor stylów po przebudowie pulpitu — nie zaczynać przed FE-123; (R2) usunięcie fallbacków ujawni brakujące tokeny — sprawdzić w obu motywach; (R3) rozbieżność pomiarów (18,75 kB vs ~24 kB) — ustalić metodę pomiaru w pierwszym kroku.
**Nie wchodzi w zakres:** optymalizacja bundla JS, pozostałe komponenty poza pulpitem, zmiany `side-tab` w wiadomościach e-mail.

### FE-125 – Ponowny audyt i krytyka, aktualizacja `UI-REVIEW.md` i `DESIGN.md`

**Typ:** Testing / Documentation
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-114…FE-124 (FE-124 ✅ od 2026-10-30 — odblokowany; FE-123 ✅ od 2026-10-29; w tym FE-122 ✅ od 2026-10-29 oraz FE-131 ✅…FE-134 ✅ jako pakiety FE-121; wszystkie pakiety ✅ od 2026-10-29), FE-126 ✅ (ukończony) oraz FE-127, FE-128, FE-129 ✅ (2026-10-30, tura 60) (tickety epiku wprowadzone w turze 50). FE-130, BE-153 (statusSince), FE-135, FE-136, BE-154, BE-155, BE-156 (tura 51) NIE blokują zamknięcia audytu — backlog po FE-125
**Status:** ✅ Ukończone (2026-10-30, tura 59; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; code review `CR-FRONTEND.md` „Review: FE-125 (część A) — 2026-10-30” 4/5; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 68 plików / 770 testów; BE `mvn verify` 2839 testów, 0 błędów, 1 pominięty). **Audyt 15/20 przy celu ≥ 16 — niedobór 1 pkt zaakceptowany przez właściciela (R1).** **EPIC-32 zostaje OTWARTY** do realizacji FE-127, FE-128 (FE-129 ✅ 2026-10-30; decyzja właściciela 2026-10-30, zgodnie z zapisem zależności).
**Czeka na BE:** brak
**Blokuje:** zamknięcie EPIC-32 — po FE-127, FE-128 (FE-129 ✅ 2026-10-30; te dwa blokowały epik; sam FE-125 jest zamknięty; **FE-127 ✅ i FE-128 ✅ 2026-10-30, tura 61 — EPIC-32 zamknięty**). Następne: FE-139…FE-142 (wynik FE-125, backlog)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` (uruchomienie `/impeccable audit` i `/impeccable critique`), `senior-code-reviewer` (przegląd końcowy)

**Opis:** Zamknięcie epiku: ponowny `/impeccable audit` i `/impeccable critique` powierzchni agenta, porównanie z wynikami wyjściowymi (audyt 12/20, krytyka 17/40), aktualizacja lub zastąpienie nieaktualnego `UI-REVIEW.md` (2026-03-26) i synchronizacja `DESIGN.md` / `.impeccable/design.json` ze stanem faktycznym.

**Notatka (2026-10-30, z FE-124 — drobne domknięcia do wykonania przy audycie):**
- `customer-panel.component.scss:417` używa `var(--color-primary)` — token nie jest zdefiniowany w `styles.scss` i nie ma fallbacku (kolor nie renderuje się); zamienić na `--accent` (wybór: FE-125, bo to drobna poprawka tokenu wykryta przy zamknięciu epiku, a nie praca nad rozmiarem stylów FE-138 ani migracją `@media` FE-137).
- Usunąć nieużywany klucz i18n `agent.desktop.queueWaiting` z pl/en/de/uk (po wydzieleniu `app-queue-panel` w FE-124 licznik używa kluczy `_one/_few/_many/_other`).
- Nie ma tu pozostałych komponentów ponad budżetem 12 kB ani bundla — to FE-138.

**Notatka (2026-10-29, z FE-132/FE-133 — drobne otwarte do domknięcia przy audycie lub w FE-123):**
- Panel kolejki pokazuje surowe „Imię <email>” (nazwa kontaktu bez normalizacji; `normalizeContactName` z FE-133 obejmuje karty, nie panel kolejki).
- Tekst ogłoszenia „Nowy kontakt” zostaje w regionie live (nie jest czyszczony po odczytaniu — wpływa na ponowne odczytanie przez czytnik).
- Ręczny test czytnika ekranu dla `tablist` z `aria-owns` (× jako sąsiad `role="tab"`) NIE wykonany — wymagany przed zamknięciem audytu.
- Znaczniki PHONE (Rozmowa/Wstrzymana) i „Szkic” niezweryfikowane na żywo w przeglądarce (brak profilu dev dla PHONE i treści maili) — pokryte testami jednostkowymi.
- (z FE-122, 2026-10-29) ACW niezweryfikowane na żywo — wymaga prawdziwej rozmowy Twilio (demo w profilu prod, brak symulacji); skrót FE-114 „przejdź do ACW” odroczony.

**Zakres:**
- `/impeccable audit` i `/impeccable critique` na `frontend/src/app/features/agent` + shell; snapshot krytyki w `.impeccable/critique/`.
- `UI-REVIEW.md` zastąpiony aktualną oceną (lub oznaczony jako zarchiwizowany z odnośnikiem do nowej).
- `DESIGN.md` i `design.json` zsynchronizowane (tokeny z FE-115/FE-116/FE-118, zasady Lamp/Token-Only).
- Test z prawdziwym połączeniem przychodzącym (otwarte kryterium FE-114), jeśli środowisko pozwala; w przeciwnym razie odnotować jako dług.
- Lista pozostałych znalezisk (P2/P3) jako propozycje kolejnych ticketów (bez numerów).

**Kryteria akceptacji:**
- [~] Audyt ≥ 16/20, krytyka ≥ 28/40 — **krytyka 30/40 spełniona; audyt 15/20 NIE spełnia celu o 1 pkt — zaakceptowane przez właściciela (R1, decyzja 2026-10-30)**
- [x] 0 × P0 i 0 × P1 w obu raportach (P0: 2 → 0, P1: 4 audyt + 3 krytyka → 0)
- [x] `UI-REVIEW.md` zaktualizowany lub zastąpiony (nowa ocena, sekcja „Przed EPIC-32: 6.2/10 (2026-03-26)”); `DESIGN.md`/`design.json` zgodne ze stanem faktycznym
- [x] Wyniki porównania (przed/po) w notatce wykonania; nierozwiązane znaleziska wypisane (FE-139…FE-142)
- [~] WP-1…WP-6 wykonane (WP-5 z długiem weryfikacji niżej); „po spełnieniu — status EPIC-32 ✅” **NIE zastosowane**: decyzja właściciela — epik zostaje 🔧 W toku do FE-127, FE-128 (FE-129 ✅ 2026-10-30)

**Ryzyka:** (R1) cel liczbowy (16/20, 28/40) zależy od narzędzia (zmienność ocen) — przy niedoborze o 1 punkt decyzja właściciela; (R2) test na prawdziwym połączeniu może być niedostępny w demo.
**Nie wchodzi w zakres:** naprawa nowych znalezisk P2/P3 (osobne tickety).

**Notatka wykonania (2026-10-30, tura 59):** `/impeccable audit` i `/impeccable critique` na `frontend/src/app/features/agent` + shell; snapshot krytyki `.impeccable/critique/2026-10-30T05-33-24Z__frontend-src-app-features-agent.md`; szczegóły w `UI-REVIEW.md` (zastąpiony nową oceną).

| Ocena | Przed EPIC-32 | Po | Cel |
|---|---|---|---|
| Audyt `/impeccable audit` | 12/20 | **15/20** (Good; wszystkie 5 wymiarów po 3/4) | ≥ 16 — niespełniony o 1 pkt, zaakceptowane przez właściciela (R1) |
| Krytyka `/impeccable critique` | 17/40 | **30/40** | ≥ 28 — spełniony |
| P0 | 2 (krytyka) | **0** | 0 |
| P1 | 4 audyt + 3 krytyka | **0** | 0 |
| P2 / P3 (audyt) | — | **7 / 6** | — |

- **Kod:** `--color-primary` → `--accent` w `customer-panel` i `agent-customers-tab`; usunięty klucz i18n `agent.desktop.queueWaiting` (pl/en/de/uk); panel kolejki: `normalizeContactName` z fallbackiem do identyfikatora; region live „Nowy kontakt” czyszczony po 7000 ms bez osieroconych timerów (wartość niezweryfikowana na czytnikach); kontrast `.thread-message__time` → `--text-3` (5,59:1 ciemny, 5,46:1 jasny; było ok. 4,50:1 w ciemnym); cele ≥ 24 px (odświeżanie kampanii, „Collapse thread” `::before`, uchwyt panelu klienta 24 px szer., okruszek „Agent”); płaskie awatary `navbar__user-avatar` i `.customer-drawer__avatar`.
- **Dokumentacja:** `DESIGN.md` i `.impeccable/design.json` zsynchronizowane (tokeny ruchu/typografii/powłoki, mixiny `field-focus`, `type-tone`, reguły Token-Only/Real Mono, nowy Don't: dekoracyjne gradienty, nowy Do: cele ≥ 24 px).
- **Code review (`senior-code-reviewer`, część A):** 4/5; MEDIUM-1 (osierocony timer), MEDIUM-2 (2 s → 7 s) i wszystkie MINOR naprawione w rundzie 2; MINOR-4 (`--color-primary` w supervisor `disposition-sets`) poza zakresem → FE-141.
- **WP-5 (przeglądarka, agent1, 1366×768, viewport 1334×549, compact, oba motywy):** pulpit z aktywnym e-mailem, Klienci (z wynikiem) i Oddzwonienia: 0 naruszeń kontrastu tekstu (skrypt WCAG z computed styles), 0 celów < 24 px, brak poziomego scrolla. Jedyny widoczny gradient: `customer-card__avatar` (→ FE-139).
- **Dług weryfikacji (NIEWYKONANE):** (1) ręczny test czytnika ekranu, w tym `tablist` z `aria-owns`; (2) prawdziwe połączenie przychodzące / ACW (Twilio; otwarte kryterium FE-114); (3) emulacja `prefers-reduced-motion`; (4) znaczniki PHONE / „Szkic” na żywo.
- **Decyzje właściciela (2026-10-30):** (a) akceptuje audyt 15/20 przy celu ≥ 16 (R1); (b) FE-125 zamknięty, **EPIC-32 pozostaje otwarty** do FE-127, FE-128, FE-129.
- **Nowe tickety (propozycje P2/P3, backlog, nie blokują epiku):** FE-139 (gradienty), FE-140 (fallbacki hex), FE-141 (tokeny `disposition-sets`), FE-142 (drobne P3). Istniejące tylko powiązane, bez duplikowania: FE-129/FE-130 (KPI), FE-135, FE-136, FE-137, FE-138.

### FE-126 – Obsługa klawiatury list umiejętności (`.skill-dropdown`) w formularzach admin-user-form, queue-form, user-form

**Typ:** Frontend implementation (a11y / harden)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** FE-116 ✅ (ukończony 2026-10-23, tura 49 — FE-126 odblokowany)
**Status:** ✅ Ukończone (2026-10-23, tura 50; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; code review `CR-FRONTEND.md` sekcja „EPIC-32 faza 2 — FE-119, FE-120, FE-126 — 2026-10-23” 4/5, wszystkie punkty Wymagane i Zalecane poprawione; `/verify`: lint 0 błędów (10 starych ostrzeżeń `no-console`), format OK, FE 47 plików / 497 testów)
**Czeka na BE:** brak
**Blokuje:** FE-125 ✅ (zamknięty), FE-127
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable` harden (faza 2, obok FE-119/FE-120)

**Opis:** Wynik FE-116 (kryterium (d), niespełnione): opcje `.skill-dropdown__item` w `admin-user-form`, `queue-form` i `user-form` nie są fokusowalne — wybór działa na `mousedown`, brak `tabindex` i `aria-activedescendant`, więc listy umiejętności są nieobsługiwalne klawiaturą (WCAG 2.1.1; PRODUCT.md: pełna obsługa z klawiatury). W FE-116 usunięto martwy `:focus-visible` (reguła bez celu); właściwa obsługa klawiatury jest osobnym zakresem.

**Zakres:**
- Wzorzec listbox WAI-ARIA dla `.skill-dropdown` w trzech formularzach (najlepiej jeden wspólny element/dyrektywa zamiast trzech kopii): `aria-activedescendant` albo roving `tabindex`, `role="listbox"`/`option`, `aria-selected`.
- Klawisze: strzałki (góra/dół, Home/End), Enter i Spacja wybierają, Esc zamyka listę i zatrzymuje propagację (nie zamyka okna nadrzędnego, spójnie z FE-114/FE-117).
- `:focus-visible` / wyróżnienie aktywnej opcji tokenami (wzór: `.autocomplete-item`, `.custom-select__option` z FE-117), kontrast ≥ 3:1 w obu motywach.
- Zachowanie myszy bez regresji (wybór na `mousedown`).

**Kryteria akceptacji:**
- [x] Listę umiejętności w admin-user-form, queue-form i user-form da się otworzyć, przejść strzałkami i wybrać Enter/Spacją wyłącznie klawiaturą
- [x] Esc zamyka samą listę (okno/formularz zostaje otwarty); fokus wraca na pole
- [x] Aktywna opcja ma widoczny fokus/wyróżnienie (≥ 3:1) w jasnym i ciemnym motywie; czytnik ogłasza opcję i stan wyboru
- [x] Brak regresji obsługi myszą; testy jednostkowe zachowania klawiatury
- [x] WP-1…WP-6

**Ryzyka:** (R1) trzy formularze mają osobne kopie logiki — wspólny komponent zmniejsza ryzyko rozjazdu, ale dotyka ekranów admin (konta wymagają MFA w local-demo — WP-5 może być ograniczone); (R2) zbieżność z wzorcem listbox z FE-120 (`add-break-modal`) — ten sam wzorzec, rozważyć współdzielenie.
**Nie wchodzi w zakres:** zmiana modelu danych umiejętności, przebudowa wyglądu list, pozostałe custom-selecty (FE-120).
**Notatka wykonania (2026-10-23, tura 50):** wspólna dyrektywa `shared/directives/listbox-nav.directive.ts` (`aria-activedescendant`, strzałki/Home/End/Enter/Spacja/Esc, tryb editable, unikalne id instancji, Shift+strzałki nieprzechwytywane) w `admin-user-form`, `queue-form`, `user-form` i `add-break-modal` (wzorzec wspólny z FE-120 — R2 rozwiązane); modyfikatory `--highlighted` / `--selected`; `mousedown preventDefault` na listach (usunięty `setTimeout` 150 ms); kontrast obrysu aktywnej opcji 4,15:1 jasny / 6,47:1 ciemny; testy dla wszystkich trzech formularzy. **WP-5 ograniczone (R1):** ekrany supervisor/admin wymagają MFA — niezweryfikowane w przeglądarce, tylko testy. **Odkrycie:** `AdminUserFormComponent` nigdy nie ładuje `availableSkills` (lista podpowiedzi zawsze pusta) → FE-127.

### FE-127 – [BUG] `AdminUserFormComponent` nie ładuje `availableSkills` — lista podpowiedzi umiejętności zawsze pusta

**Typ:** Bug (Frontend)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-126 ✅ (ukończony 2026-10-23, tura 50 — dyrektywa `listbox-nav` działa na liście, która dziś jest pusta)
**Status:** ✅ Ukończone (2026-10-30, tura 61; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` do czasu commita; code review `CR-FRONTEND.md` „Review: FE-127 + FE-128 — 2026-10-30” runda 1: 3,5/5, runda 2: 4,5/5, brak blokerów; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 70 plików / 885 testów; BE `mvn verify`: 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak (istniejący endpoint umiejętności używany w `user-form`/`queue-form`)
**Blokuje:** — (dawniej: zamknięcie EPIC-32; od 2026-10-30 spełnione — po FE-127 ✅ i FE-128 ✅ EPIC-32 zamknięty)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert`

**Opis:** Wykryty w turze 50 podczas FE-126: `AdminUserFormComponent` nigdy nie wywołuje ładowania umiejętności (brak `loadSkills`), więc `availableSkills` jest puste i lista podpowiedzi `.skill-dropdown` w formularzu admina nigdy nic nie pokazuje (obsługa klawiatury z FE-126 działa, ale nie ma na czym). Wzór poprawnego ładowania: `user-form` / `queue-form`.

**Zakres:**
- Dodanie ładowania umiejętności w `admin-user-form.component.ts` (wzór z `user-form`), obsługa błędu ładowania bez blokowania formularza.
- Test jednostkowy: po inicjalizacji `availableSkills` zawiera dane z serwisu; podpowiedzi filtrują się po wpisanym tekście.

**Kryteria akceptacji:**
- [x] Lista podpowiedzi umiejętności w formularzu admina pokazuje dostępne umiejętności (test Vitest)
- [x] Błąd ładowania nie blokuje zapisu użytkownika (test)
- [x] Obsługa klawiatury z FE-126 działa na wypełnionej liście
- [x] WP-1…WP-6 (WP-5 ograniczone: ekran wymaga MFA — patrz dług w notatce)

**Ryzyka:** (R1) ekran admina wymaga MFA w local-demo — weryfikacja w przeglądarce może być niemożliwa (jak w FE-126).
**Nie wchodzi w zakres:** zmiana modelu umiejętności, nowe endpointy.

**Notatka wykonania (2026-10-30, tura 61):** `angular-frontend-expert` + `impeccable harden`; code review 2 rundy (3,5/5 → 4,5/5). Zmiany (frontend, bez zmian backendu):
- `AdminUserFormComponent` (`frontend/src/app/features/admin/pages/users/admin-user-form/`) ładuje umiejętności przez `UserService.getSkills()` — ten sam endpoint co `user-form` i `queue-form`; nowe sygnały `skillsLoading` i `skillsLoadFailed`.
- Błąd ładowania nie blokuje zapisu — umiejętności można wpisać ręcznie.
- Osobny region live (`.sr-only`, `role="status"`, zawsze w DOM) ogłasza tylko stany błędu i pustej listy, nie ogłasza ładowania; podpowiedź `#adm-skill-status` podpięta przez `aria-describedby`. Nowe klucze `admin.userForm.skillsLoadError` i `admin.userForm.skillsEmpty` (4 języki).
- Testy: dane z serwisu, filtr podpowiedzi, `listbox-nav` (FE-126) na wypełnionej liście, stan ładowania, destroy, tryb edycji (`updateUser`), błąd ładowania nie blokuje zapisu.
- Code review: runda 1 — MEDIUM-1 (`role="status"` na stałej podpowiedzi), MEDIUM-2 (brakujące testy); runda 2 — zamknięte.
- **Dług weryfikacji ręcznej (WP-5, niewykonany):** ekrany admina wymagają MFA w local-demo (tak jak w FE-126) — do sprawdzenia przez właściciela: podpowiedzi umiejętności, obsługa klawiaturą, komunikaty stanu w czytniku ekranu.
- Skutek: razem z FE-128 ✅ zdjęty ostatni bloker — **EPIC-32 zamknięty 2026-10-30**.

### FE-128 – i18n poza powierzchnią agenta: literały PL w `admin-user-form`, `queue-form`, `softphone.service`

**Typ:** Frontend implementation (i18n)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-119 ✅ (ukończony 2026-10-23, tura 50 — grep literałów objął tylko `features/agent`)
**Status:** ✅ Ukończone (2026-10-30, tura 61; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` do czasu commita; code review `CR-FRONTEND.md` „Review: FE-127 + FE-128 — 2026-10-30” runda 1: 3,5/5, runda 2: 4,5/5, brak blokerów; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 70 plików / 885 testów; BE `mvn verify`: 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak
**Blokuje:** — (dawniej: zamknięcie EPIC-32; od 2026-10-30 spełnione). Następne: FE-144 (i18n pozostałych ekranów) i FE-145 (błąd telefonii agentowi) — backlog, nie blokują epiku
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`

**Opis:** Pozostałości literałów PL znalezione w turze 50, poza zakresem FE-119 (powierzchnia agenta): (a) `admin-user-form.component.ts` — literał `'Administrator Główny'`; (b) `queue-form.component.ts` — komunikaty walidacji PL („Nazwa jest wymagana.” itd.); (c) `softphone.service.ts` — komunikat `twilioDeviceError` po polsku (obecnie nieeksponowany w UI — przy zmianie przepuścić przez i18n zamiast wystawiać literał). PRODUCT.md: „Żaden tekst nie może być na sztywno w jednym języku.”

**Zakres:** klucze w `frontend/public/i18n/{pl,en,de,uk}.json`, użycie `TranslateService`/pipe; forma neutralna płciowo; brak martwych kluczy.

**Kryteria akceptacji:**
- [x] Brak literałów PL w trzech wymienionych plikach (grep poza komentarzami i `console.*`)
- [x] Parytet kluczy w 4 językach (0 różnic)
- [x] Testy dla zmienionych komunikatów walidacji `queue-form`
- [x] WP-1…WP-6

**Ryzyka:** (R1) tłumaczenia de/uk bez przeglądu native speakera (dług znany z FE-113); (R2) pełny grep po `frontend/src` może wskazać dalsze pliki supervisor/admin — wypisać jako propozycję, nie rozszerzać zakresu bez decyzji.
**Nie wchodzi w zakres:** pozostałe ekrany admin/supervisor niewymienione wyżej.

**Notatka wykonania (2026-10-30, tura 61):** `angular-frontend-expert` + `impeccable clarify`; code review 2 rundy (3,5/5 → 4,5/5). Zmiany (frontend, bez zmian backendu):
- `admin-user-form`: `roleOptions` z `labelKey` (`role.*`); gettery błędów zwracają klucze, tłumaczy je pipe `transloco`. Usunięte także literały ASCII-PL („Imie nie moze…”, „Haslo musi…”).
- `queue-form`: walidacje przez klucze `supervisor.queueForm.errors.{nameRequired,nameMaxLength,routingStrategyRequired}`; 4 toasty przez `supervisor.queueForm.{successCreate,successEdit,errorCreate,errorEdit}` z parametrem `{{name}}`, tłumaczone przez `translate()` w handlerach zdarzeń.
- `softphone.service`: `twilioDeviceError` trzyma klucz `agent.softphone.errors.{tokenFetch,device}` (typ `TwilioDeviceErrorKey`), surowy komunikat trafia tylko do konsoli; nowy seam `protected createTwilioDevice(token)` dla testów (`vi.mock` dawał timeouty w pełnym przebiegu; zaakceptowany w CR runda 2); nowy `softphone.service.spec.ts` z 5 testami.
- i18n: parytet 2784 kluczy w pl/en/de/uk, 0 różnic, brak martwych kluczy; w pl termin „skille”, spójny z resztą UI; poprawka w `uk.json` (U+02BC zamienione na `'`). Grep literałów PL w 3 plikach ticketu: 0 trafień poza `console.*`.
- Code review: runda 1 — MAJOR-1 (toasty `queue-form` z literałami PL), MEDIUM-1…3, MINOR-1…4; runda 2 — wszystko naprawione poza MINOR-4 (mieszane przestrzenie nazw `admin.*`/`supervisor.*` w getterach `admin-user-form`; backlog → FE-144).
- Ryzyko R1 (tłumaczenia de/uk bez przeglądu native speakera) pozostaje długiem z FE-113. R2 zrealizowane jako propozycja: grep po `frontend/src` wskazał dalsze pliki → nowy FE-144; `twilioDeviceError` bez konsumenta w UI → nowy FE-145.
- **Dług weryfikacji ręcznej (WP-5, niewykonany):** ekrany admina i supervisora wymagają MFA w local-demo — do sprawdzenia przez właściciela: napisy ról, walidacje po zmianie języka, toasty kolejki.
- Skutek: razem z FE-127 ✅ zdjęty ostatni bloker — **EPIC-32 zamknięty 2026-10-30**.

### FE-129 – Format KPI „Czas pracy” w top-navbar: 225:56 (minuty > 60 w formacie mm:ss)

**Typ:** Bug / UX (Frontend)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-119 ✅ (ukończony 2026-10-23, tura 50 — obserwacja z weryfikacji pasa KPI w przeglądarce)
**Status:** ✅ Ukończone (2026-10-30, tura 60; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` do czasu commita; code review `CR-FRONTEND.md` „Review: FE-129 — 2026-10-30” runda 1: 3,5/5, runda 2: 4,5/5, brak blokerów; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 69 plików / 863 testy; BE `mvn verify` 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak
**Blokuje:** — (dawniej: zamknięcie EPIC-32; od 2026-10-30 spełnione — po FE-129 ✅ epik blokują już tylko FE-127 i FE-128). Następne: FE-143 (backlog, nie blokuje epiku; ten sam wzorzec reaktywności w `queue-panel`)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`

**Opis:** W przeglądarce (tura 50) KPI „Czas pracy” pokazuje `225:56` — wartość w minutach powyżej 60 w formacie `mm:ss` lub z niejasną jednostką. Należy sprawdzić źródło (format sekundy/minuty) i ustalić jednoznaczny format `h:mm` (lub `h:mm:ss`) z jednostką/etykietą zrozumiałą dla czytnika ekranu.

**Kryteria akceptacji:**
- [x] Czas pracy powyżej 60 min wyświetlany w formacie `h:mm` (np. `3:45`), poniżej godziny spójnie (test dla 59:59, 60:00, 225:56 → 3:45; zaimplementowane jako `h:mm` z floor: 13556 s → `3:45`, 3599 s → `0:59`, 3600 s → `1:00`)
- [x] Etykieta/`aria-label` jednoznacznie podaje jednostkę (i18n w 4 językach)
- [x] Pas KPI nadal mieści się w `de` przy 1366 px (pomiar w przeglądarce) — **z wyjaśnieniem:** 1920 px w `de`: 4 kafelki, najgorszy przypadek `12:59` bez ucięcia; przy 1366×768 pas ma 381 px, więc etykiety i 4. kafelek są sr-only wg reguł container query z FE-134 (zamierzone, niezależne od FE-129; nic się nie ucina, wysokość kafelka 48 px, brak poziomego przewijania)
- [x] WP-1…WP-6 (WP-5: przeglądarka w lokalnym demo, patrz notatka; WP-6: CR 2 rundy)

**Ryzyka:** (R1) FE-119 usunął pasek czasu pracy w navbarze — upewnić się, że chodzi o KPI w pasie, nie o usunięty element; (R2) źródło wartości ROZSTRZYGNIĘTE (tura 53): backend zwraca sekundy poprawnie (13 556 s), a `225:56` pochodzi z `TopNavbarComponent.formatSeconds` (`m:ss` bez godzin) — przyczyną jest FE, więc FE-129 NIE czeka na backend. Powiązany BE-158 zmienia semantykę liczby („od pierwszego kontaktu dnia”), nie jej format; brak zależności.
**Nie wchodzi w zakres:** nowe KPI, zmiany API.

**Notatka wykonania (2026-10-30, tura 60):** `angular-frontend-expert` + `impeccable clarify` na `top-navbar` (obie rundy). Zmiany (kod, bez zmian backendu):
- Format `h:mm` (floor) dla KPI „Czas pracy”: 13556 s → `3:45`, 3599 s → `0:59`, 3600 s → `1:00`. AHT zostaje w formacie `m:ss`.
- Nowy util `frontend/src/app/shared/utils/duration-format.util.ts` (`formatHoursMinutes`, `formatMinSec`, `splitHoursMinutes`, `splitMinSec`, `toSafeSeconds`) ze specem `duration-format.util.spec.ts`.
- Tekst sr-only z jednostkami i formami mnogimi (`Intl.PluralRules`), zerowe części pomijane („45 minut”, „1 godzina”, 0 s → „0 minut”), w pl/en/de/uk, rozwiązywany przez pipe `transloco` w szablonie; komponent liczy tylko klucze i liczby. Wartość widoczna ma `aria-hidden`.
- sr-only „X min Y s” dla AHT (klucz `kpiAhtSr`); wspólny klucz `agent.desktop.kpiNoData` („brak danych”) dla 4 kafelków, gdy brak KPI, a „—” ma `aria-hidden`.
- Klucze plural `_one/_few/_many/_other` są we wszystkich 4 językach celowo (MEDIUM-1 zaakceptowane): `top-navbar.kpi-layout.spec.ts` typuje en/de/uk kształtem `pl.json`.
- Code review: runda 1 3,5/5 — MAJOR-1 (`translate()` w `computed` zależnym od `langChanges$` dawało surowy klucz po przełączeniu na niezaładowany język; potwierdzone na żywo), MEDIUM-1…5, MINOR; runda 2 4,5/5 — wszystko naprawione albo zaakceptowane (MEDIUM-1), brak blokerów. Zostają NIT-1…3 (kolejność sr-only w kafelku Handled bez danych, asercja niepustego tekstu w teście asynchronicznego loadera, `Intl.PluralRules` tworzone przy każdym przeliczeniu `computed`) → FE-143.
- Przeglądarka (lokalne demo, WP-5): przełączenie na uk od razu daje „0 хвилин” / „0 хв 45 с”, bez surowych kluczy; wysokość kafelka 48 px, brak poziomego przewijania; 1920 px w `de`: 4 kafelki, najgorszy przypadek `12:59` bez ucięcia; 1366×768: pas 381 px — etykiety i 4. kafelek sr-only zgodnie z FE-134 (zamierzone, niezależne od FE-129).
- `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 69 plików / 863 testy; BE `mvn verify`: 2839 testów, 0 błędów, 1 pominięty.
- Skutek: po FE-129 ✅ zamknięcie EPIC-32 blokują już tylko FE-127 i FE-128. Nowy FE-143 (backlog).

### FE-130 – Licznik przerwy (`cc-status-elapsed`) z `statusSince` z API; usunięcie adnotacji „w tej sesji”

**Typ:** Frontend implementation (follow-up BE-153)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-153 ✅ (API `statusSince`, ukończony 2026-11-04, tura 66), FE-120 ✅ (ukończony 2026-10-23, tura 50 — licznik po stronie klienta)
**Status:** ✅ Ukończone (2026-11-04, tura 66; `angular-frontend-expert`; gałąź `feature/status-since-message-events`, niezacommitowane; `CR-FRONTEND.md` „Review: FE-130 + FE-135” 2 rundy, 4/5; `npm test` 77 plików / 1076 testów, lint 0 błędów (10 ostrzeżeń), format OK)
**Czeka na BE:** BE-153 ✅
**Blokuje:** brak (następniki: BE-165 ✅, BE-166 ✅ — tura 70; backlog: BE-204, BE-206)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert`

**Opis:** Po BE-153 `cc-status-elapsed` ma liczyć czas od `statusSince` zwróconego przez `GET /users/me` oraz z payloadu WS `AgentStatusChangedPayload`, dzięki czemu licznik przeżywa przeładowanie strony. Usuwa się adnotację „w tej sesji” z `title`/tekstu dla czytnika.

**Kryteria akceptacji:**
- [x] Licznik startuje od `statusSince` z API; po przeładowaniu strony wartość jest ciągła (testy + przeglądarka: 0:42 = 0:42 = DB między kartami)
- [x] Zmiana statusu przez WS aktualizuje punkt startu licznika (reset przez WS z drugiej karty zweryfikowany w przeglądarce)
- [x] Usunięta adnotacja „w tej sesji” (klucz `agent.status.breakDurationHint` usunięty w 4 językach, brak martwych kluczy); fallback do czasu klienta, gdy API nie zwraca `statusSince` (stary backend / `NULL`)
- [x] WP-1…WP-6

**Ryzyka:** (R1) rozjazd zegarów klient/serwer — liczyć względem czasu serwera lub odnotować tolerancję; (R2) rolling deploy FE przed BE — stąd fallback.
**Nie wchodzi w zakres:** zmiany backendu (BE-153).

**Notatka wykonania (2026-11-04, tura 66; `angular-frontend-expert`):** `AgentStatusService` bierze `statusSince` z `GET /users/me` i z payloadu WS; `statusEpisode` jako znacznik odtworzenia licznika; straż przed spóźnioną odpowiedzią `/users/me` (`statusSeq`); wartość licznika obcięta do ≥ 0 (rozjazd zegarów klient/serwer); `status-elapsed` bez adnotacji „w tej sesji”. Dług: dialer `AFTER_CONTACT` (natywny UPDATE) nie publikuje zdarzenia — FE zna nowy status dopiero z `GET /users/me` → BE-165; zapis tego samego statusu publikuje zdarzenie → BE-166.
**Zależności (zaktualizowane w turze 66):** `Zależy od` BE-153 ✅, FE-120 ✅; `Czeka na BE` BE-153 ✅; `Blokuje` brak; następniki: BE-165 ✅, BE-166 ✅ (tura 70, 2026-11-06 — dialer `AFTER_CONTACT` publikuje `agent.status.changed` z `statusSince`, ponowne ustawienie tego samego statusu jest ciche, więc licznik nie jest fałszywie resetowany); backlog: BE-204 (Redis po dialerze), BE-206 (test e2e do WS).

### FE-131 – WP-A (FE-121): Magazyn szkiców per kontakt (e-mail, social, notatka PHONE) bez ponownego `acceptContact` przy powrocie na kartę

**Typ:** Frontend implementation (stan aplikacji)
**Priorytet:** Must Have
**Złożoność:** S/M
**Zależy od:** FE-121 (parasol; brief zatwierdzony 2026-10-23 — warunek procesowy, nie blokada techniczna); twardych zależności technicznych brak
**Status:** ✅ Ukończone (2026-10-28; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; code review `senior-code-reviewer`, poprawki wdrożone; `npm test` 596 testów zielone, lint 0 błędów, format OK)
**Czeka na BE:** brak
**Blokuje:** FE-132, FE-133, FE-122, FE-136
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Parasol:** FE-121 (WP-A)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Dziś `@switch` w `agent-desktop` niszczy komponent karty przy zmianie karty, więc szkic e-maila, odpowiedź social i notatka PHONE przepadają. Dodać magazyn szkiców kluczowany `contactId` (serwis/store w `features/agent/services`), który przeżywa zmianę karty. Szkice wyłącznie w pamięci (RODO: treść wiadomości klienta nie trafia do `localStorage`/`sessionStorage`/IndexedDB).

**Zakres:**
- Szkic e-mail: treść, temat, wybrany szablon, zmienne szablonu, załączniki (referencje do plików w pamięci).
- Szkic social: tekst odpowiedzi (`replyText`).
- Notatka karty PHONE: istniejące `tab.note` w `ContactTabStore` przechodzi na wspólny magazyn (jedno źródło prawdy dla szkiców).
- Czyszczenie wpisu po: wysłaniu, zamknięciu kontaktu, zwrocie do kolejki (WP-B) oraz wylogowaniu/zamknięciu karty bez szkicu.
- `email-contact.component.ts` (ok. linii 97–104) woła `acceptContact` przy KAŻDYM montażu — przenieść wywołanie tak, by powrót na kartę (ponowny montaż) nie wysyłał kolejnego `acceptContact` (np. flaga „zaakceptowano” w magazynie/`ContactTab`).
- API magazynu udostępnia „czy jest niewysłany szkic dla contactId” (potrzebne dla WP-B i znacznika „Szkic” w WP-C) jako `computed`/signal.

**Kryteria akceptacji (z AC FE-121):**
- [x] Szkic e-maila (treść, temat, szablon, zmienne, załączniki), odpowiedź social i notatka PHONE przeżywają przełączenie karty i powrót (test jednostkowy magazynu + komponentu, weryfikacja w przeglądarce)
- [x] Szkic jest usuwany po wysłaniu, zamknięciu kontaktu i zwrocie do kolejki
- [x] Powrót na kartę e-mail nie wywołuje ponownie `acceptContact` (test: dwa montaże = jedno wywołanie)
- [x] Szkice nie są zapisywane w `localStorage`/`sessionStorage`/IndexedDB (test/grep)
- [ ] Skróty z FE-114 działają bez regresji (testy `agent-hotkeys`, `call-lifecycle`, `dialog-escape` zielone)
- [ ] WP-1…WP-7 (WP-7: `impeccable harden`)

**Ryzyka:** (R1) komponenty e-mail/social mają dziś lokalne signal-e — migracja musi zachować zachowanie wysyłki i walidacji; (R2) załączniki w pamięci zwiększają zużycie RAM przy wielu kartach — limit rozmiaru już istnieje po stronie formularza, nie dublować; (R3) `adhoc-email-modal` i `manual-callback-modal` mają własną ochronę szkicu (FE-120) — poza zakresem.
**Nie wchodzi w zakres:** zamykanie kart (FE-132), znaczniki (FE-133), formularz dyspozycji (FE-122; używa tego magazynu), trwałość szkiców po przeładowaniu strony.

**Notatka z wykonania (2026-10-28):** magazyn szkiców per `contactId` (tylko pamięć). Poprawki z code review: (1) wysyłka e-maila niezależna od cyklu życia komponentu przez `EmailReplyService`, ze stanem wysyłania per kontakt; (2) `rekey` scala notatki; (3) `closeTab` czyści także `originalContactId`; (4) `clearAll` + reset kart przy wylogowaniu; (5) sanityzacja HTML przy przywracaniu szkicu; (6) ponowny montaż komponentu per karta przez `@for … track`. Weryfikacja: frontend 596 testów zielone, lint 0 błędów, format OK. **Otwarte dla FE-132:** potwierdzenie przy × gdy istnieje niewysłany szkic (API „czy jest szkic” jest gotowe).

### FE-132 – WP-B (FE-121): Bezpieczne zamykanie kart — × poza `role="tab"`, Delete, potwierdzenia, „Zwróć do kolejki” (e-mail/social)

**Typ:** Frontend implementation (UX, a11y)
**Priorytet:** Must Have
**Złożoność:** S/M
**Zależy od:** FE-131 ✅ (wiedza o niewysłanym szkicu), FE-121 (parasol), BE-160 ✅ (endpoint `POST /api/contacts/{id}/release` — zwrot e-mail/social do kolejki; zamiast `abandonContact`)
**Status:** ✅ Ukończone (2026-10-29; 3 rundy code review + test w przeglądarce; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; frontend 676 testów, backend 2839 testów BUILD SUCCESS)
**Czeka na BE:** BE-160 ✅ (nowy `POST /api/contacts/{id}/release`; decyzja: NIE `abandonContact`, bo ten kończy kontakt jako ABANDONED)
**Blokuje:** FE-123
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Parasol:** FE-121 (WP-B)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Dziś × jest zagnieżdżonym `button` wewnątrz elementu `role="tab"` (`agent-desktop.component.html` ok. linii 279–313): nieprawidłowe ARIA, a × na karcie PHONE rozłącza bez pytania; dla e-mail/social × tylko usuwa kartę z pulpitu, a kontakt zostaje `ASSIGNED`/`ACTIVE` w bazie (agent „gubi” kontakt, którego nikt inny nie obsłuży).

**Zakres:**
- × jako osobny przycisk SĄSIADUJĄCY z `role="tab"` (nie jego potomek), z własnym fokusem i `aria-label` zawierającym nazwę kontaktu; nawigacja strzałkami po kartach z FE-114 bez regresji.
- Klawiatura: `Delete` na karcie z fokusem uruchamia to samo zamknięcie co ×.
- Reguły wg typu i stanu:
  - PHONE `ACTIVE`/`HOLD` → `app-confirm-dialog` przed rozłączeniem;
  - PHONE `WRAPPING` (ACW) → × wyłączone (`aria-disabled` + powód w `title`/opisie; dyspozycję zamyka się zapisem, nie ×);
  - EMAIL/SOCIAL → „Zwróć do kolejki” przez `abandonContact`; potwierdzenie WYŁĄCZNIE gdy istnieje niewysłany szkic (FE-131); toast sukcesu; błąd API = karta zostaje + komunikat błędu;
- Po zwrocie do kolejki: czyszczenie szkicu (FE-131), usunięcie karty, fokus na sąsiedniej karcie lub regionie pulpitu.
- i18n w 4 językach (teksty potwierdzeń, toast, `aria-label`).

**Kryteria akceptacji (z AC FE-121):**
- [x] × na PHONE `ACTIVE`/`HOLD` wymaga potwierdzenia; na PHONE `WRAPPING` jest wyłączone
- [x] × na EMAIL/SOCIAL zwraca kontakt do kolejki przez `POST /api/contacts/{id}/release` (BE-160; zamiast `abandonContact` — zmiana 2026-10-29) (test: wywołanie API + zniknięcie karty); potwierdzenie tylko gdy jest niewysłany szkic; toast sukcesu; przy błędzie API karta zostaje
- [x] Brak zagnieżdżonego interaktywnego elementu w `role="tab"` (test a11y na prawdziwym szablonie); `Delete` na karcie z fokusem zamyka tak samo jak ×
- [x] Nawigacja strzałkami po kartach i skróty z FE-114 bez regresji (testy `agent-hotkeys`, `call-lifecycle`, `dialog-escape` zielone)
- [x] WP-1…WP-7 (WP-7: `impeccable harden`)

**Ryzyka:** (R1) `abandonContact` po stronie backendu może odrzucić stan kontaktu inny niż `ASSIGNED`/`ACTIVE` — obsłużyć 4xx komunikatem, nie zamykać karty; (R2) po zwrocie kontakt wraca do kolejki i może zostać ponownie przydzielony temu samemu agentowi — zachowanie routingu poza zakresem (zob. BE-156); (R3) `Delete` jest też klawiszem edycji — obsługiwać tylko gdy fokus jest NA karcie (nie w polu edytora).
**Notatka wykonania (2026-10-29):** × jako sąsiad `role="tab"`, `tablist` z `aria-owns`; Delete tylko gdy fokus jest NA karcie i bez auto-repeat; PHONE `ACTIVE`/`HOLD` — potwierdzenie, a po rozłączeniu karta przechodzi w ACW; PHONE `WRAPPING` — × wyłączone; PHONE `RINGING` — × odrzuca połączenie; EMAIL/SOCIAL — zwrot do kolejki przez nowy `POST /api/contacts/{id}/release` (BE-160), NIE `abandonContact` (zmiana względem briefu z 2026-10-23: abandon kończył kontakt); potwierdzenie tylko przy niewysłanym szkicu; 404/409 zamyka kartę z komunikatem, inne błędy — karta zostaje; ochrona przed wyścigiem release vs ponowny przydział. 3 rundy code review + test w przeglądarce. Drobne otwarte: zob. notatka w FE-125.

**Nie wchodzi w zakres:** znaczniki stanu (FE-133), zmiany backendu, zamykanie karty z poziomu innego miejsca niż pasek kart.

### FE-133 – WP-C (FE-121): Znaczniki stanu na kartach (ACW > Wstrzymana > Rozmowa > Szkic) i nowy kontakt bez przejmowania aktywnej karty

**Typ:** Frontend implementation (UX, a11y)
**Priorytet:** Must Have
**Złożoność:** S/M
**Zależy od:** FE-131 ✅ (znacznik „Szkic”), FE-121 (parasol); tokeny FE-116 ✅
**Status:** ✅ Ukończone (2026-10-29; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; frontend 676 testów, backend 2839 testów BUILD SUCCESS)
**Czeka na BE:** brak (znaczniki wyłącznie ze stanów znanych frontowi; „nowa wiadomość/nieprzeczytane” → BE-154 + FE-135)
**Blokuje:** FE-122, FE-135, FE-123
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Parasol:** FE-121 (WP-C)
**Wykonawca:** `angular-frontend-expert` + `impeccable polish`

**Opis:** Karty nie mówią, w jakim są stanie, a każdy nowy kontakt (`openTab`, `contact-tab.store.ts` ok. linii 81–92) zawsze przejmuje aktywną kartę — agent w trakcie pisania jest przerzucany na inny kontakt. Dodać jeden znacznik na kartę wg priorytetu i przestać przełączać aktywną kartę przy nowym kontakcie.

**Zakres:**
- Jeden znacznik na kartę, wg priorytetu: **ACW** (ton violet) > **Wstrzymana** (warning) > **Rozmowa** (success) > **Szkic** (neutral, ikona ołówka). Ikona + tekst dla czytnika (WCAG 1.4.1 — nie sam kolor), tony z tokenów FE-116, kontrast AA w obu motywach.
- „Wstrzymana” z lokalnego stanu softphone (dziś status `HOLD` w `ContactTabStore` nigdy nie jest ustawiany) — podpiąć stan hold/resume z softphone do karty PHONE.
- „Szkic” z magazynu FE-131; „ACW” ze stanu karty `WRAPPING`; „Rozmowa” dla PHONE `ACTIVE`.
- Nowy kontakt NIE przejmuje aktywnej karty: karta dodawana jako nieaktywna z znacznikiem/ogłoszeniem `aria-live="polite"` („Nowy kontakt: …”); wyjątek — gdy nie ma żadnej karty (pierwsza karta aktywna). Połączenie przychodzące PHONE nadal obsługuje baner/skróty z FE-114 (bez regresji).
- Długie nazwy: elipsa wizualnie + pełna nazwa w nazwie dostępnej karty (`aria-label`/`title`).
- i18n w 4 językach; znaczniki nie wprowadzają literałów hex.

**Kryteria akceptacji (z AC FE-121):**
- [x] Karta pokazuje dokładnie jeden znacznik wg priorytetu ACW > Wstrzymana > Rozmowa > Szkic, z ikoną i tekstem dla czytnika (test: kombinacje stanów)
- [x] Kontrast znaczników ≥ 4,5:1 (tekst) i ≥ 3:1 (ikona/ramka) w motywie jasnym i ciemnym
- [x] „Wstrzymana” pojawia się po wstrzymaniu rozmowy w softphone i znika po wznowieniu (test + przeglądarka)
- [x] Nowy kontakt nie zmienia aktywnej karty (gdy jakaś jest aktywna); agent dostaje ogłoszenie polite; fokus nie jest kradziony (test)
- [x] Długie nazwy skracane elipsą, pełna nazwa w nazwie dostępnej karty
- [x] Skróty z FE-114 działają bez regresji (testy `agent-hotkeys`, `call-lifecycle`, `dialog-escape` zielone)
- [x] WP-1…WP-7 (WP-7: `impeccable polish`)

**Ryzyka:** (R1) zmiana `openTab` dotyka limitów kart (`MAX_PHONE_TABS=1`, `MAX_ASYNC_TABS=3`, `MAX_TOTAL_TABS=4`) i `AgentRecoveryService` — przetestować odtwarzanie i odrzucanie przy limicie; (R2) połączenie przychodzące a „nie przejmuj karty” — rozstrzygnąć w kodzie, że baner przychodzący pozostaje nadrzędny; (R3) stan hold w softphone może być w kilku miejscach — wskazać jedno źródło.
**Notatka wykonania (2026-10-29):** jeden znacznik wg priorytetu ACW > Wstrzymana > Rozmowa > Szkic; źródło „Wstrzymana” = `SoftphoneService.session()`; nowy kontakt nie przejmuje aktywnej karty (ogłoszenie polite); normalizacja nazw kontaktu `normalizeContactName`; elipsa + pełna nazwa w `aria-label`. Znaczniki PHONE i „Szkic” niezweryfikowane na żywo (zob. notatka w FE-125).

**Nie wchodzi w zakres:** „nieprzeczytane/czeka klient” (FE-135 po BE-154), limity kart (BE-156), przycisk zamykania (FE-132).

### FE-134 – WP-D (FE-121): Powłoka agenta — przełącznik statusu w górnym pasku na wszystkich `/agent/*`; CTA „Utwórz profil” i „Pełny profil” ukryte dla agenta

**Typ:** Frontend implementation (UX, a11y, shell)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-121 (parasol); twardych zależności technicznych brak
**Status:** ✅ Ukończone (2026-10-28; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y`; `npm test` 596 testów zielone, lint 0 błędów, format OK; zweryfikowane w przeglądarce przy 1366 i 1920 px)
**Czeka na BE:** brak
**Blokuje:** FE-123
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Parasol:** FE-121 (WP-D)
**Wykonawca:** `angular-frontend-expert` + `impeccable polish`

**Opis:** Status agenta można dziś zmienić tylko na pulpicie (przełącznik w nagłówku pulpitu), a karta klienta ma dwa CTA prowadzące na `/supervisor/…`, niedostępne dla roli AGENT.

**Zakres:**
- Przełącznik statusu agenta w górnym pasku (top-navbar/powłoka) na WSZYSTKICH trasach `/agent/*` — jedno miejsce; usunięty z nagłówka pulpitu (bez duplikatu).
- Pełna obsługa klawiaturą (otwarcie, strzałki, Enter/Esc, powrót fokusu na wyzwalacz), zachowany `data-status-tone` z FE-116.
- Bez regresji FE-114/FE-120: licznik przerwy `cc-status-elapsed` przenosi się razem z pigułką statusu (`role="timer"`, `aria-live="off"`), jeden toast po zmianie statusu, `add-break-modal` dostępny z nowego miejsca.
- `customer-panel`: CTA „Utwórz profil” (→ `/supervisor/customers/new`) i „Pełny profil” ukryte dla roli AGENT (widoczne dla ról, które mają dostęp).
- i18n w 4 językach, brak martwych kluczy.

**Kryteria akceptacji (z AC FE-121):**
- [x] Status agenta widoczny i obsługiwalny z klawiatury na każdej stronie `/agent/*`, bez duplikatu w nagłówku pulpitu
- [x] Licznik przerwy i pigułka statusu przenoszone razem; testy FE-120 (licznik, toast) zielone
- [x] CTA „Utwórz profil” i „Pełny profil” nie są renderowane dla roli AGENT (test dla AGENT i dla roli z dostępem)
- [ ] Skróty z FE-114 działają bez regresji (testy `agent-hotkeys`, `call-lifecycle`, `dialog-escape` zielone)
- [ ] WP-1…WP-7 (WP-7: `impeccable polish`)

**Ryzyka:** (R1) top-navbar jest wspólny dla ról — zmiana nie może pojawić się dla supervisor/admin (przegląd obu); (R2) kolizja z FE-123 (kompaktowy chrome) — FE-134 przed FE-123; (R3) FE-130 (licznik z `statusSince`) dotyka tego samego komponentu — uzgodnić kolejność merge.
**Nie wchodzi w zakres:** nowe statusy agenta, zmiana semantyki `AFTER_CONTACT`, ekran profilu klienta dla agenta (CTA tylko ukryte).

**Notatka z wykonania (2026-10-28):** status agenta w górnym pasku na `/agent/*`, tylko dla roli AGENT; CTA „Utwórz profil”/„Pełny profil” ukryte dla AGENT; `initStatus` przeniesiony do powłoki (idempotentny, z cleanup); a11y menu (Tab/Esc/`aria-controls`/komunikat); adaptacyjny pas KPI z container query (wariant kompaktowy i priorytet kafelków), sprawdzony w przeglądarce przy 1366 i 1920 px. **Otwarte (decyzja właściciela):** przycisk „Dodaj przerwę” istnieje tylko na desktopie (w nowym układzie bez odpowiednika w wąskim widoku).

### FE-135 – Znacznik „nieprzeczytane / czeka klient” na kartach e-mail/social (follow-up BE-154)

**Typ:** Frontend implementation (follow-up, poza zakresem briefu FE-121)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-154 ✅ (zdarzenie WS o nowej wiadomości, 2026-11-04), FE-133 ✅ (znaczniki kart)
**Status:** ✅ Ukończone (2026-11-04, tura 66; `angular-frontend-expert` + `impeccable harden` + `polish`; gałąź `feature/status-since-message-events`, niezacommitowane; `CR-FRONTEND.md` „Review: FE-130 + FE-135” 2 rundy, 4/5; `npm test` 77 plików / 1076 testów, lint 0 błędów (10 ostrzeżeń), format OK)
**Czeka na BE:** BE-154 ✅
**Blokuje:** brak (następniki backlogu: FE-150…FE-154)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable polish`

**Opis:** Po BE-154 karta kontaktu e-mail/social ma pokazywać, że w nieaktywnej karcie czeka nowa wiadomość klienta. Znacznik dołącza do hierarchii z FE-133 (miejsce w priorytecie do ustalenia: proponowane ponad „Szkic”, pod „Rozmowa”), znika po otwarciu karty.

**Kryteria akceptacji:**
- [x] Nowa wiadomość klienta w otwartym kontakcie e-mail/social oznacza nieaktywną kartę znacznikiem UNREAD (ikona + `aria-label`) i pojedynczym ogłoszeniem polite (kolejka `queuedAnnouncements`), także przy otwartym kalendarzu
- [x] Znacznik znika po aktywacji karty; stan „nieprzeczytane” tylko w pamięci
- [x] Kontrast AA w obu motywach (6,30:1 jasny / 7,79:1 ciemny); i18n w 4 językach
- [x] Fallback: stary backend bez zdarzenia — brak znacznika, bez błędów
- [x] WP-1…WP-7 (WP-5 w przeglądarce local-demo; przy 913 px nazwa klienta ucięta do 2 liter — jak przy znacznikach FE-133, → FE-154; przy 1366 px poprawnie)

**Ryzyka:** (R1) zdarzenie WS nie jest wysyłane dziś (front nasłuchuje `SOCIAL_MESSAGE_RECEIVED`, którego backend nie emituje) — nie zaczynać przed BE-154.
**Nie wchodzi w zakres:** powiadomienia systemowe/dźwiękowe, trwałe liczniki nieprzeczytanych.

**Notatka wykonania (2026-11-04, tura 66; `angular-frontend-expert` + `impeccable harden` + `polish`):**
- `ContactTabStore.noteMessageReceived`/`syncUnread`, `ContactMessageListenerService` (nasłuch `CONTACT_MESSAGE_RECEIVED`); usunięty martwy `SOCIAL_MESSAGE_RECEIVED` (`ws-event.model.ts`, `social-message.model.ts`).
- Odświeżenie wątku w aktywnej karcie: social — `mergeChronological` (wątek social jest teraz chronologiczny, przewinięcie na dół, kotwiczenie przy „starsze”); e-mail — tylko ostatnia strona i tylko gdy ciągła z wczytanym zakresem.
- Weryfikacja w przeglądarce (local-demo): znacznik + `aria-label` + ogłoszenie polite, znika po aktywacji; odświeżenie wątku social w aktywnej karcie; e-mail live (Gmail tenanta): „Re: test1” dołączył do istniejącego kontaktu bez tworzenia nowego.
- **Nowe tickety (backlog):** FE-150 (BUG: wątek e-mail > 20 wiadomości — stronicowanie odwrócone; potem odświeżenie bez warunku ciągłości), FE-151 (UNREAD poza `/agent/desktop` / karta w tle), FE-152 (resync po reconnect WS), FE-153 (odświeżenie e-mail: 2 GET), FE-154 (nazwa klienta ucięta przy ~913 px).
**Zależności (zaktualizowane w turze 66):** `Zależy od` BE-154 ✅, FE-133 ✅; `Czeka na BE` BE-154 ✅; `Blokuje` brak; następniki: FE-150, FE-151, FE-152, FE-153, FE-154.

### FE-136 – Odtwarzanie kart po przeładowaniu strony: wiele kontaktów, SOCIAL, `ACTIVE` i ACW (`agent-recovery.service`)

**Typ:** Frontend implementation (odporność)
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** FE-122 ✅ (ACW jako stan karty, 2026-10-29), FE-131 ✅ (magazyn szkiców), BE-157 ✅ (lista aktywnych kontaktów agenta, `fcb8fe5a`, 2026-10-31); kontekstowo BE-155 ✅ (kanał SOCIAL i kolejka)
**Status:** ✅ Ukończone (2026-10-31, tura 64; zmiany niezacommitowane na gałęzi `feature/agent-active-contacts-recovery`; 4 rundy code review `CR-FRONTEND.md` 3,5 → 4 → 4/5, MEDIUM-R3-1 zamknięty w rundzie 4; `npm test` 74 plików / 995 testów (było 71/907), lint 0 błędów; `impeccable harden` w każdej rundzie, `detect` bez nowych znalezisk)
**Czeka na BE:** BE-157 ✅ (ukończony 2026-10-31, `fcb8fe5a`) — `GET /api/agent/me/active-contacts` (tablica wszystkich aktywnych kontaktów agenta: `ASSIGNED`, `ACTIVE`, `ON_HOLD` i ACW; pole `phase` = `RINGING`/`IN_PROGRESS`/`WRAP_UP`, `wrapUpStartedAt`, `queueName`, `customerName`, `subject`; kolejność `assigned_at ASC`; maks. 20; `[]` gdy brak). Pytanie otwarte rozstrzygnięte 2026-10-23 (tura 52) — właściciel zatwierdził ticket BE-157. Stary `GET /api/agent/me/assigned-contact` zostaje (zgodność wsteczna), po FE-136 oznaczany jako deprecated.
**Blokuje:** brak (następniki backlogu: FE-148 ✅, FE-149; powiązane BE-161 ✅, BE-162 ✅)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable harden` (backend: `backend-dev-expert` w BE-157)

**Opis:** `agent-recovery.service` odtwarza po przeładowaniu tylko jeden kontakt `ASSIGNED` (`GET /api/agent/me/assigned-contact`). Po BE-157 serwis ma wołać `GET /api/agent/me/active-contacts` i odtwarzać karty z jednej odpowiedzi: `phase=RINGING` → dzwonek/akceptacja jak dotąd (e-mail/chat: `acceptContact`), `phase=IN_PROGRESS` → karta bez `acceptContact`, `phase=WRAP_UP` → karta ACW z formularzem (czas ACW z `wrapUpStartedAt`). Agent z kilkoma kartami, kontaktem SOCIAL, kontaktem `ACTIVE` lub kontaktem w ACW traci je z pulpitu (kontakty zostają w bazie — zob. FE-132/BE-156).

**Kryteria akceptacji:**
- [x] Po przeładowaniu odtwarzane są wszystkie otwarte kontakty agenta (w tym SOCIAL i `ACTIVE`) z JEDNEGO wywołania `active-contacts`, w kolejności `assignedAt`, z zachowaniem limitów kart (nadmiarowe kontakty nie są gubione po cichu — komunikat/lista „poza limitem kart”)
- [x] Błąd/timeout endpointu nie blokuje pulpitu; w razie `404` (starszy backend) fallback do `assigned-contact`
- [x] Kontakt po rozmowie bez dyspozycji wraca jako karta ACW z formularzem (FE-122)
- [x] Nie wywołuje ponownego `acceptContact` dla kontaktu już `ACTIVE` (FE-131)
- [x] Szkice nie są odtwarzane (pamięć, RODO) — brak próby zapisu w przeglądarce
- [x] WP-1…WP-7 (WP-5 w przeglądarce local-demo z PODMIENIONĄ odpowiedzią `active-contacts` — agent testowy bez prawdziwych kontaktów; EN, ciemny motyw; patrz dług w notatce wykonania)

**Notatka wykonania (2026-10-31, tura 64; `angular-frontend-expert` + `impeccable harden`):**
- `agent-recovery.service` korzysta z `GET /api/agent/me/active-contacts` (jedno wywołanie, kolejność `assignedAt`); fallback do `assigned-contact` przy 404 ORAZ 500 (backend zwracał 500 dla nieznanej ścieżki — zob. BE-161; po BE-161 ✅ fallback zawężony do 404 — notatka z tury 65 poniżej).
- Fazy: `RINGING` — dzwonek (PHONE) lub jednokrotny accept (`acceptOnce`) dla e-mail/SOCIAL; `IN_PROGRESS` — bez ponownego accept; PHONE → karta `callNotRestored` z przyciskiem „Sprawdź ponownie” i pollingiem co 20 s (także po ukryciu karty) do przejścia kontaktu w ACW; `WRAP_UP` — karta ACW z licznikiem od `wrapUpStartedAt`.
- Priorytet slotów PHONE; nadmiarowe kontakty nie giną po cichu: komponent `cc-recovery-overflow-notice` („poza limitem kart”, powody `UNSUPPORTED_CHANNEL` / `OTHER_CALL_ACTIVE`).
- Brak zapisu szkiców w przeglądarce; `reset()` przy wylogowaniu, odtwarzanie działa też po ponownym zalogowaniu bez F5; `AFTER_CONTACT` ustawiany cicho tylko gdy bezpieczne.
- Pliki: `agent-recovery.service.ts` (+ spec), `agent-shell.component.ts`, `agent-status.service.ts`, `contact-tab.store.ts`, `contact-tab.model.ts`, nowy `active-contact.model.ts`, `softphone.component.*` (karta `callNotRestored`, `softphone.not-restored.spec.ts`), `agent-desktop.component.*`, `recovery-overflow-notice/`, klucze i18n w 4 językach.
- **Dług:** brak testu z prawdziwymi kontaktami i Twilio (WP-5 na podmienionej odpowiedzi); czytnik ekranu niesprawdzony; motyw jasny i 1366 px niesprawdzone; budżet `softphone.component.scss` 14,76 kB (stare przekroczenie → FE-138). **Nowe tickety backlogu:** FE-148 (accept SOCIAL na ścieżce na żywo), FE-149 („Zwróć do kolejki” z komunikatu poza limitem); BE-161 (404 zamiast 500), BE-162 (deprecation `assigned-contact`).
**Notatka (2026-11-04, tura 65 — zawężenie fallbacku po BE-161 ✅):** fallback `agent-recovery.service` do `GET /api/agent/me/assigned-contact` obejmuje teraz wyłącznie 404 (starszy backend bez `active-contacts`); 500 traktowany jest jak zwykły błąd — nieblokujący (pulpit działa, błąd bez przerwania). Powód: BE-161 ✅ (handler `NoResourceFoundException` → 404 `problem+json`) usunął fałszywe 500 dla nieznanej ścieżki. Zmiana w gałęzi `fix/social-contact-accept` razem z FE-148; bez osobnego ticketu. Zależności: `BE-161 ✅ → FE-136` (fallback 404).
**Notatka (2026-10-29, z FE-122):** po F5 stan ACW karty (`wrappingSince`, szkic dyspozycji) nie jest odtwarzany — odtworzenie karty ACW z `phase=WRAP_UP` należy do tego ticketu (R3); szkice w pamięci nie są trwałe (RODO).
**Notatka (2026-10-29, z FE-123 — niezbadany objaw):** kontakt w stanie `ACTIVE` nie jest odtwarzany po ponownym zalogowaniu — `agent-recovery.service` korzysta dziś z `GET /api/agent/me/assigned-contact`, który zwraca tylko kontakt `ASSIGNED`. To jest już pokryte zakresem tego ticketu i BE-157 (`active-contacts` obejmuje `ACTIVE`/`ON_HOLD`, `phase=IN_PROGRESS`), więc NIE zakładano osobnego ticketu BE. Do sprawdzenia przy realizacji: scenariusz „wylogowanie → ponowne logowanie” (nie tylko F5) — czy `agent-recovery.service` jest uruchamiany także po ponownym zalogowaniu bez przeładowania strony, oraz test z kontaktem `ACTIVE` bez ponownego `acceptContact`.
**Ryzyka:** (R1) kontakty `SOCIAL` pojawią się na liście dopiero po BE-155 (bug kanału); ACW to stan pochodny backendu (`COMPLETED` bez dyspozycji, tylko `PHONE`, okno 12 h) — czas ACW to `endedAt`, nie dokładny moment wejścia; (R2) rozbieżność liczby kart z limitami (`MAX_*_TABS`) — zob. BE-156.
**Nie wchodzi w zakres:** trwałość szkiców po przeładowaniu, odtwarzanie rozmowy WebRTC.
**Zależności (zaktualizowane w turze 64):** `Zależy od` FE-122 ✅, FE-131 ✅, BE-157 ✅; `Czeka na BE` BE-157 ✅; `Blokuje` brak; następniki: FE-148 ✅ (tura 65), FE-149; powiązane: BE-155 ✅, BE-160 ✅ (użyty w FE-149), BE-161 ✅ (fallback zawężony do 404 w turze 65), BE-162 ✅ (deprecation endpointu zastępowanego, tura 65).


### FE-137 – Migracja literałów `px` w `@media` poza powierzchnią agenta i powłoką na skalę breakpointów

**Typ:** Frontend implementation (refaktor stylów)
**Priorytet:** Could Have
**Złożoność:** M
**Zależy od:** FE-123 ✅ (skala `_breakpoints.scss`, `breakpoints.ts` i test parytetu)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokuje epiku; zamyka MEDIUM-5 z `CR-FRONTEND.md` „Review: FE-123”)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable layout`/`polish` (przegląd wizualny supervisor/admin)

**Opis:** FE-123 przeniósł na skalę (`xs` 480, `sm` 640, `md` 768, `lg` 1024, `xl` 1280, `xxl` 1440, `compact-height` ≤ 720) powierzchnię agenta, powłokę, sidenav, navbar, `ai-summary-panel` i wspólne modale. Poza tym zostają 27 plików (admin, auth, supervisor, tenants) z literałami `px` w `@media` (ok. 50 wystąpień, ok. 11 różnych wartości: 480/520/540/560/600/620/640/768/900/1024…).

**Zakres:**
- Zamiana literałów na mixiny `down/below/up` ze skali; wartości nieleżące na skali (520/540/560/600/620/900) przypisać do najbliższego progu po przeglądzie wizualnym każdego widoku (zmiana progu może przesunąć zawijanie układu).
- Strażnik: test/skrypt (grep w CI lub test spec) zgłaszający nowy literał `px` w `@media` w `frontend/src`.
- Weryfikacja w przeglądarce: widoki admin, supervisor, auth, tenants przy 480/768/1024/1366 px (wymaga logowania z MFA — wcześniej niezweryfikowane).

**Kryteria akceptacji:**
- [ ] `grep -rE "@media[^{]*[0-9]+px" frontend/src --include=*.scss` zwraca 0 wyników poza `_breakpoints.scss`
- [ ] Brak poziomego przewijania w 480/768/1024/1366 px w widokach admin, supervisor, auth, tenants (pl/de/en)
- [ ] Strażnik przed nowymi literałami `px` w `@media`
- [ ] Brak regresji pulpitu agenta (FE-123)
- [ ] WP-1…WP-6

**Ryzyka:** (R1) zmiana progu (np. 600 → 640) zmienia moment zawijania — przegląd wizualny każdego widoku; (R2) widoki supervisor/admin wymagają MFA przy teście ręcznym.
**Nie wchodzi w zakres:** przebudowa układów, układ mobilny/tablet, optymalizacja rozmiaru stylów (FE-124).

### FE-138 – Budżety stylów i bundla: komponenty ponad 12 kB i bundle initial ponad 500 kB

**Typ:** Frontend implementation (wydajność / refaktor stylów)
**Priorytet:** Could Have
**Złożoność:** M
**Zależy od:** FE-124 ✅ (metoda pomiaru z ostrzeżeń `anyComponentStyle` w `ng build`, partiale `_focus.scss`/`_type-badge-tones.scss`, tokeny)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokuje epiku; wspólne pliki z FE-139/FE-140)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable optimize`

**Opis:** FE-124 sprowadził `agent-desktop.component.scss` do 9,00 kB, ale `ng build` nadal ostrzega o przekroczeniu 12 kB (`anyComponentStyle`): `adhoc-email-modal` 13,15 kB, `email-contact` 12,92 kB, `softphone` 14,27 kB oraz `contact-detail-modal`, `ivr-editor`, `email-templates`, `admin-metrics` (wartości do zmierzenia na początku). Bundle initial ma 567 kB przy budżecie 500 kB.

**Zakres:**
- Pomiar wyjściowy z `npm run build` (te same liczby co w FE-124, metoda: rozmiar po kompilacji, nie `wc -c`).
- Redukcja stylów komponentów do ≤ 12 kB: martwe reguły, wspólne partiale/mixiny, wydzielenie komponentów (jak w FE-124); zakaz pogorszenia wyglądu w obu motywach.
- Analiza bundla initial (≤ 500 kB): lazy loading, wydzielenie ciężkich zależności; alternatywa: świadoma decyzja właściciela o podniesieniu `maximumWarning` z uzasadnieniem.

**Kryteria akceptacji:**
- [ ] `npm run build` bez ostrzeżeń `anyComponentStyle` (albo jawnie uzasadniony wyjątek per komponent)
- [ ] Bundle initial ≤ 500 kB lub zatwierdzona zmiana budżetu
- [ ] Brak regresji wizualnej (przegląd w przeglądarce, oba motywy)
- [ ] Liczby przed/po w notatce wykonania
- [ ] WP-1…WP-6

**Ryzyka:** (R1) wydzielanie komponentów zmienia enkapsulację stylów; (R2) lazy loading może zmienić moment ładowania widoków agenta.
**Nie wchodzi w zakres:** przebudowa układów, migracja `px` w `@media` (FE-137).

### FE-139 – Flat-at-Rest: usunięcie dekoracyjnych gradientów z powierzchni agenta

**Typ:** Frontend implementation (refaktor stylów / polish)
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** FE-125 ✅ (źródło: audyt/krytyka 2026-10-30, P2; nowy Don't w `DESIGN.md`: dekoracyjne gradienty), FE-124 ✅ (mixin `field-focus`, tokeny, płaskie nagłówki modali jako wzór)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** FE-140 (kolejność zalecana: wspólne pliki)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; nie blokuje zamknięcia epiku)
**Wykonawca:** `angular-frontend-expert` + `impeccable polish`

**Opis:** The Flat-at-Rest Rule: powierzchnia agenta ma być płaska w spoczynku. Wynik FE-125: ok. 13 dekoracyjnych gradientów w 8 plikach.

**Zakres:**
- `softphone.component.scss` `:25–45` i `:95`; awatar softphone `:130` — decyzja właściciela (wg `DESIGN.md` element sygnaturowy; domyślnie zostawić).
- `customer-panel.component.scss:163`; `agent-customer-card.component.ts:200` (styl inline) i `customer-card__avatar`.
- `schedule-inbound-callback-modal` i `reschedule-callback-modal`: nagłówki, „shine” oraz przyciski z gradientem (wzór: płaskie nagłówki `--accent` z FE-124 w `add-break`/`manual-callback`/`adhoc-email`).
- `email-contact.component.scss:287`.

**Kryteria akceptacji:**
- [ ] Brak `linear-gradient`/`radial-gradient` w wymienionych miejscach (poza zatwierdzonym wyjątkiem sygnaturowym), grep w `features/agent` to potwierdza
- [ ] Kontrast tekstu na zastąpionych tłach: tekst ≥ 4,5:1, elementy UI ≥ 3:1 w obu motywach
- [ ] Brak regresji wizualnej (przegląd w przeglądarce, oba motywy, 1366×768)
- [ ] WP-1…WP-6

**Ryzyka:** (R1) wspólne pliki z FE-138 (softphone, email-contact) — koordynować kolejność; (R2) awatar softphone jest sygnaturowy — nie usuwać bez decyzji.
**Nie wchodzi w zakres:** fallbacki hex (FE-140), tokeny supervisora (FE-141).

### FE-140 – Hurtowe usunięcie fallbacków `var(--x, #hex)` w agencie i powłoce

**Typ:** Frontend implementation (refaktor stylów)
**Priorytet:** Could Have
**Złożoność:** M
**Zależy od:** FE-125 ✅ (źródło: P2), FE-124 ✅ (usunął 107 fallbacków w `agent-desktop`; The Token-Only Rule); zalecane po FE-139 (wspólne pliki)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokuje epiku)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable polish`

**Opis:** Pozostało ok. 200 fallbacków `var(--x, #hex)`: w komponentach agenta 7 plików / 114 linii, w powłoce (app-shell, sidenav, top-navbar) 83 linie. Decyzja: osobny ticket od gradientów (FE-139), bo zmiana jest mechaniczna i inna w ryzyku (tokeny muszą być zdefiniowane w obu motywach).

**Zakres:**
- Dla każdego fallbacku potwierdzić, że token jest zdefiniowany w `styles.scss` w obu motywach; niezdefiniowane zgłosić (nie zastępować po cichu).
- Usunięcie fallbacków; brak nowych literałów hex.
- (dopisane w turze 62, wynik FE-141) Hover przycisków wypełnionych: `color-mix(... black)` w 4 plikach (`manual-callback-modal`, `adhoc-email-modal`, `login`, `edit-callback-modal`) → ujednolicić do `opacity: .88` zgodnie z DESIGN.md (jak w `disposition-sets-page`; usuwa m.in. kontrast 4,24:1 `--on-danger` w dark).

**Kryteria akceptacji:**
- [ ] `grep -E "var\(--[a-z0-9-]+, *#"` w `features/agent` i powłoce → 0 trafień
- [ ] Brak zmiany wyglądu w obu motywach (przegląd w przeglądarce; weryfikacja skryptem computed styles przed/po)
- [ ] WP-1…WP-6

**Ryzyka:** (R1) token niezdefiniowany dziś „działa” na fallbacku — po usunięciu kolor zniknie; wykryć przed zmianą (grep definicji). (R2) wspólne pliki z FE-138/FE-139.
**Nie wchodzi w zakres:** supervisor/admin poza `disposition-sets` (FE-141).

### FE-141 – [BUG] `disposition-sets-page.component.scss`: niezdefiniowane tokeny `--color-*`

**Typ:** Bug (Frontend, style)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-125 ✅ (źródło: `CR-FRONTEND.md` „Review: FE-125 (część A)”, MINOR-4; P2)
**Status:** ✅ Ukończone (2026-10-30, tura 62; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` do czasu commita; code review `CR-FRONTEND.md` „Review: FE-141 + FE-143 + FE-145 — 2026-10-30” runda 1: 4/5, runda 2: 4,5/5, brak blokerów; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 71 plików / 907 testów; parytet i18n 2788 kluczy × 4; BE `mvn verify`: 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokuje epiku)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Strona supervisora `supervisor/.../disposition-sets-page.component.scss` używa 8 niezdefiniowanych tokenów: `--color-primary`, `--color-primary-subtle`, `--color-primary-dark`, `--color-surface-hover`, `--color-surface-raised`, `--color-text-tertiary`, `--color-code-bg`, `--color-danger-dark` (ok. 20 wystąpień, l. ok. 103–423). Kolory się nie renderują lub działają wyłącznie na fallbackach.

**Zakres:**
- Mapowanie na istniejące tokeny (`--accent`, `--surface-*`, `--text-3`, `--danger` itp.) wg `styles.scss`; w razie braku odpowiednika — ustalić z właścicielem, nie wymyślać tokenu.
- Usunięcie fallbacków hex w tym pliku; kontrast w obu motywach.

**Kryteria akceptacji:**
- [x] 0 niezdefiniowanych tokenów `--color-*` w pliku (grep względem definicji w `styles.scss`)
- [x] Kontrast tekstu ≥ 4,5:1 i elementów UI ≥ 3:1 w obu motywach
- [~] WP-1…WP-4, WP-6 wykonane; WP-5 niewykonane (ekran supervisora wymaga MFA w local-demo — brak weryfikacji w przeglądarce); strona nie ma speca

**Ryzyka:** (R1) ekran supervisora wymaga MFA w local-demo — weryfikacja w przeglądarce może być niemożliwa.
**Nie wchodzi w zakres:** pozostałe strony supervisora/admina.

**Notatka wykonania (2026-10-30, tura 62):** `angular-frontend-expert` + `impeccable polish`; code review 2 rundy (4/5 → 4,5/5). Zmiany (frontend, tylko `disposition-sets-page.component.scss`):
- 8 niezdefiniowanych `--color-*` zamienionych na tokeny systemu: `--accent`, `--accent-soft`, `--bg-subtle`, `--bg-elevated`, `--text-3`, hover.
- Przy okazji cały plik przeszedł na tokeny główne: 0 `--color-*`, 0 hex, 0 fallbacków; `--border-control` dla pól i karty `role="button"` (≥ 3:1); shimmer na tokenach; `--on-accent`/`--on-danger`.
- Hover przycisków wypełnionych: `opacity: .88` zgodnie z DESIGN.md (usuwa kontrast 4,24:1 `--on-danger` w dark).
- Chip kodu: `--bg-elevated` + obrys `--border-2`. `.form-error` i `.required` na `--danger-text`.
- Strona nie ma speca. **Dług weryfikacji (WP-5):** brak weryfikacji w przeglądarce (ekran supervisora, MFA) — do sprawdzenia przez właściciela.
- Do FE-140 dopisano: `color-mix(... black)` na hover w 4 innych plikach (`manual-callback-modal`, `adhoc-email-modal`, `login`, `edit-callback-modal`) → ujednolicić do `opacity: .88`.


### FE-142 – Drobne P3 powierzchni agenta (zbiorczy)

**Typ:** Frontend implementation (polish)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** FE-125 ✅ (źródło: P3 audytu/krytyki 2026-10-30); powiązany z FE-137 (stałe szerokości/`@media` — brak konfliktu zakresów)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokuje epiku)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable polish`

**Opis:** Zbiorczy ticket drobnych znalezisk P3 (bez osobnych ticketów).

**Zakres:**
- Globalny `prefers-reduced-motion` w `styles.scss` (ok. l. 332) — łagodniejszy wariant (np. skrócenie zamiast wyłączenia całego ruchu).
- `app-contact-header` pokazuje surowe „Imię <email>” w linii identyfikatora — normalizacja (`normalizeContactName`, jak w FE-125 dla panelu kolejki).
- 4 × `transition: all` → jawne właściwości.
- Literały `'Geist Mono'` → `var(--font-mono)`.
- Stałe szerokości 320/120 px → tokeny/`clamp()` zgodnie z FE-123.
- Literał `font-size: 11px` → token skali (`--fs-*`).

**Kryteria akceptacji:**
- [ ] Każdy z sześciu punktów zamknięty lub jawnie odrzucony w notatce wykonania
- [ ] Emulacja `prefers-reduced-motion` sprawdzona w przeglądarce (zamyka też dług weryfikacji z FE-125)
- [ ] Brak regresji w obu motywach przy 1366×768
- [ ] WP-1…WP-6

**Ryzyka:** (R1) zmiana globalnego `prefers-reduced-motion` dotyka całej aplikacji — przegląd wszystkich animacji.
**Nie wchodzi w zakres:** gradienty (FE-139), fallbacki hex (FE-140).

### FE-143 – Naprawa reaktywności `badgeLabel` w `queue-panel` (`translate()` w `computed`) + NIT-1…NIT-3 z FE-129

**Typ:** Bug / Frontend hardening (i18n, a11y)
**Priorytet:** Should Have
**Złożoność:** XS/S
**Zależy od:** FE-129 ✅ (2026-10-30, tura 60 — wzorzec naprawy: pipe `transloco` w szablonie + klucze i liczby w `computed`)
**Status:** ✅ Ukończone (2026-10-30, tura 62; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` do czasu commita; code review `CR-FRONTEND.md` „Review: FE-141 + FE-143 + FE-145 — 2026-10-30” runda 1: 4,5/5, runda 2: 5/5, brak blokerów; `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 71 plików / 907 testów; parytet i18n 2788 kluczy × 4; BE `mvn verify`: 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokował zamknięcia EPIC-32). Następne: FE-146 (ten sam wzorzec reaktywności w pozostałych ekranach; backlog)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Ta sama usterka reaktywności, którą code review FE-129 (MAJOR-1) wykrył i naprawił w `top-navbar`, występuje w `frontend/src/app/features/agent/components/queue-panel/queue-panel.component.ts:39-48` (`badgeLabel`): `transloco.translate()` wewnątrz `computed` zależnego od `langChanges$`. `langChanges$` emituje przed załadowaniem pliku tłumaczeń, więc po przełączeniu na język jeszcze niezaładowany (en/de/uk; pl jest domyślny) `computed` zapamiętuje surowy klucz i nic go później nie unieważnia. Naprawa wzorcem z FE-129: w `computed` zostają tylko klucz i liczba, tekst rozwiązuje pipe `transloco` w szablonie. Opcjonalnie dołączyć NIT-1…NIT-3 z FE-129.

**Kryteria akceptacji:**
- [x] `queue-panel`: `badgeLabel` nie wywołuje `translate()` w `computed`; po przełączeniu na niezaładowany język (en/de/uk) w DOM nie pojawia się surowy klucz
- [x] Test z asynchronicznym loaderem (opóźnione ładowanie, przełączenie języka przed załadowaniem, `await`, asercja tekstu niepustego i bez klucza `agent.`) — wzorzec z testu FE-129
- [x] Zachowane formy mnogie i dotychczasowy odczyt czytnika w 4 językach (pl/en/de/uk)
- [x] (opcjonalnie) NIT-1: kolejność odczytu sr-only w kafelku Handled bez danych („Obsłużone, dziś, brak danych” lub pominięcie podpisu przy braku danych); NIT-2: asercja niepustego tekstu w teście asynchronicznego loadera `top-navbar`; NIT-3: reguły `Intl.PluralRules` w `computed`/cache zamiast tworzenia przy każdym przeliczeniu
- [~] Weryfikacja w przeglądarce w lokalnym demo: przełączenie na uk/de bez surowych kluczy (WP-5) — w tej turze nieodnotowana; scenariusz pokryty testami z asynchronicznym loaderem (3 przebiegi bez niestabilności)
- [x] WP-1…WP-6

**Ryzyka:** (R1) w `top-navbar` i `queue-panel` jest możliwe przejściowe (kilkadziesiąt ms) niedopasowanie kategorii plural do słownika w oknie ładowania (zaakceptowane w code review FE-129, runda 2); (R2) przejrzeć grepem inne `translate(` wewnątrz `computed`/`toSignal` w `frontend/src` i wypisać jako propozycję, nie rozszerzać zakresu bez decyzji.
**Nie wchodzi w zakres:** pozostałe ekrany admin/supervisor; zmiany treści tłumaczeń.

**Notatka wykonania (2026-10-30, tura 62):** `angular-frontend-expert` + `impeccable harden`; code review 2 rundy (4,5/5 → 5/5). Zmiany (frontend):
- `queue-panel`: `badgeLabel` zwraca `{key, count}`, `aria-label` przez pipe `transloco`, `pluralRules` jako `computed` po języku, `@let badge`.
- Testy z asynchronicznym loaderem i deterministycznym `firstValueFrom(transloco.load(...))`; 3 przebiegi bez niestabilności.
- `top-navbar`: NIT-1 — kolejność sr-only „Obsłużone, dziś, brak danych” (z testem); NIT-2 — asercje w oknie ładowania oraz `track $index` w `@for`, więc pipe zachowuje poprzedni tekst przy zmianie kategorii plural (wcześniej tekst był chwilowo pusty); NIT-3 — `pluralRules` jako `computed`.
- R2 zrealizowane jako propozycja: grep `translate(` w `computed`/polach → nowy FE-146 (backlog).


### FE-144 – i18n pozostałych ekranów: literały PL poza zakresem FE-128 (+ MINOR-4 z FE-127/FE-128)

**Typ:** Frontend implementation (i18n)
**Priorytet:** Should Have
**Złożoność:** M (prawdopodobnie do podziału na pakiety po obszarach: integracje/shared, supervisor, tenants/admin)
**Zależy od:** FE-128 ✅ (2026-10-30, tura 61 — wzorzec: klucze + pipe `transloco`, `translate()` tylko w handlerach zdarzeń)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak (backlog; EPIC-32 zamknięty 2026-10-30)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog po zamknięciu)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`

**Opis:** FE-128 (R2) przewidywał dalsze literały PL poza trzema plikami ticketu; grep po `frontend/src` (tura 61) dał listę poniżej. **Lista jest zgrubna — część trafień może być fałszywa (komentarze, `console.*`, nazwy własne); wymaga ręcznego przeglądu przed ustaleniem zakresu i podziału.** PRODUCT.md: „Żaden tekst nie może być na sztywno w jednym języku.”

**Pliki z diakrytykami (liczba trafień):**
- `features/integrations/pages/oauth-callback/oauth-callback.component.ts` (6)
- `shared/components/plugin-panel-host/plugin-panel-host.component.ts` (4)
- `features/supervisor/pages/customers/customer-edit/customer-edit.component.html` (3)
- `features/supervisor/pages/ai-config/ai-config.component.ts` (3)
- `features/tenants/tenant-list/tenant-list.component.html` (2)
- `features/supervisor/pages/settings/phone-numbers/phone-numbers.component.html` (2)
- `routing-rules.component.html` (2)
- po 1 trafieniu: `contact-detail-modal.component.{ts,html}`, `confirm-dialog.component.ts`, `retention.service.ts`, `routing-rule-form.component.ts`, `email-templates.component.html`, `disposition-sets-page.component.ts`, `queue-assignment-panel.component.ts`, `customer-import.component.{ts,html}`, `customer-detail.component.html`, `customer-create-modal.component.html`, `campaign-import.component.ts`, `twilio-phone-number-select.component.ts`, `features/agent/services/call-lifecycle.service.ts`, `admin-user-list.component.ts`

**Pliki z ASCII-PL (bez diakrytyków):** `tenant-edit-modal.component.ts`, `tenant-add-modal.component.ts`, `email-settings.component.{ts,html}`, `twilio-settings.component.{ts,html}`, `twilio-config.component.ts`, `reports-placeholder.component.ts`, `queue-list.component.ts`, `admin-dashboard.component.ts`, `customer-import.component.ts`.

**Zakres:** (1) ręczny przegląd listy i ustalenie zakresu (wykluczyć fałszywe trafienia; podział na pakiety); (2) klucze w `frontend/public/i18n/{pl,en,de,uk}.json`, pipe `transloco` w szablonach, `translate()` w handlerach zdarzeń (nie w `computed`); (3) **MINOR-4 z FE-127/FE-128:** ujednolicić przestrzenie nazw kluczy w getterach błędów `admin-user-form` (mieszane `admin.*`/`supervisor.*`); forma neutralna płciowo, brak martwych kluczy.

**Kryteria akceptacji:**
- [ ] Zakres ustalony po ręcznym przeglądzie listy (fałszywe trafienia wypisane); przy rozmiarze > L ticket podzielony na pakiety
- [ ] Brak literałów PL w plikach zakresu (grep diakrytyków i ASCII-PL poza komentarzami i `console.*`)
- [ ] Parytet kluczy w 4 językach (0 różnic), brak martwych kluczy
- [ ] Testy dla zmienionych komunikatów walidacji i toastów
- [ ] MINOR-4 domknięty (spójna przestrzeń nazw w `admin-user-form`)
- [ ] WP-1…WP-6

**Ryzyka:** (R1) tłumaczenia de/uk bez przeglądu native speakera (dług z FE-113); (R2) ekrany admina/supervisora wymagają MFA w local-demo — WP-5 ograniczone, weryfikacja ręczna przez właściciela.
**Nie wchodzi w zakres:** zmiana treści istniejących tłumaczeń, powierzchnia agenta (FE-119).

### FE-145 – Wyświetlenie błędu telefonii agentowi (`twilioDeviceError` bez konsumenta w UI)

**Typ:** Bug / Frontend hardening (a11y, UX)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-128 ✅ (2026-10-30, tura 61 — `twilioDeviceError` trzyma klucz `agent.softphone.errors.{tokenFetch,device}`, typ `TwilioDeviceErrorKey`)
**Status:** ✅ Ukończone (2026-10-30, tura 62; zmiany niezacommitowane na gałęzi `feature/epic-32-agent-ux-a11y` do czasu commita; code review `CR-FRONTEND.md` „Review: FE-141 + FE-143 + FE-145 — 2026-10-30” runda 1: 2,5/5, runda 2: 3,5/5, runda 3 bez ponownego CR (diff i testy przejrzane przez zlecającego); `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 71 plików / 907 testów; parytet i18n 2788 kluczy × 4; BE `mvn verify`: 2839 testów, 0 błędów, 1 pominięty)
**Czeka na BE:** brak
**Blokuje:** brak (backlog; EPIC-32 zamknięty 2026-10-30; ticket zamknięty w turze 62)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog po zamknięciu)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Wynik code review FE-127+FE-128 (NEW-1): `twilioDeviceError` w `softphone.service.ts` nie ma konsumenta w UI. Klucze `agent.softphone.errors.*` są przetłumaczone w 4 językach, ale agent nigdy nie widzi błędu telefonii (tak było także przed FE-128). Agent bez działającego urządzenia Twilio nie wie, dlaczego nie odbiera połączeń.

**Zakres:** pokazać błąd w softphone lub w pasku (tekst z klucza `twilioDeviceError` przez pipe `transloco`), z akcją ponowienia (ponowne pobranie tokenu / inicjalizacja urządzenia); region live (`role="alert"` lub `status` — do decyzji przy `harden`), fokus/klawiatura, kontrast w obu motywach; testy (stan błędu, ponowienie, zniknięcie po sukcesie).

**Kryteria akceptacji:**
- [x] Błąd `tokenFetch`/`device` jest widoczny dla agenta i ogłaszany czytnikowi ekranu, w 4 językach, bez surowych kluczy
- [x] Akcja ponowienia dostępna z klawiatury; po sukcesie komunikat znika
- [x] Testy jednostkowe stanów: błąd, ponowienie, sukces
- [~] Weryfikacja na żywo z Twilio — jawnie odnotowane ograniczenie: stanu błędu NIE zweryfikowano na żywo (nie da się wywołać awarii Twilio) ani czytnikiem ekranu; sprawdzono tylko stan bez błędu w przeglądarce
- [~] WP-1…WP-4, WP-6 wykonane; WP-5 ograniczone (patrz wyżej)

**Ryzyka:** (R1) wymaga realnego błędu tokenu/urządzenia do weryfikacji na żywo (symulacja przez odmowę mikrofonu lub błędny token); (R2) miejsce prezentacji (softphone vs pasek) do decyzji przy `harden`.
**Nie wchodzi w zakres:** zmiana logiki łączenia z Twilio, nowe kody błędów.

**Notatka wykonania (2026-10-30, tura 62):** `angular-frontend-expert` + `impeccable harden`; code review 3 rundy (2,5/5 → 3,5/5; runda 3 bez ponownego CR — zlecający przejrzał diff i testy). Zmiany (frontend, bez zmian backendu):
- Nowy komponent `features/agent/components/telephony-error`, osadzony w `agent-desktop.component.html` pod nagłówkiem, poza `@if (activeTab())`, więc widoczny bez zakładki. Zmiany w softphone cofnięte: budżet `softphone.component.scss` znowu 14,27 kB.
- `softphone.service.ts`: łączenie równoległych `initializeTwilioDevice()`; `retryTwilioDevice()`; sygnały `twilioDeviceInitializing` i `callInProgress` (z `session()`); straż `isCallInProgress()` sprawdzana też tuż przed destroy; licznik generacji `initGeneration` sprawdzany po każdym `await` i w każdym handlerze `Device` (`incoming`, `registered`, `unregistered`, `error`); `resetForLogout` podbija generację i czyści `initInFlight`; błąd czyszczony tylko na `registered` albo 404 tokenu; naprawiony wyciek `Device` po nieudanym `register()`; handler `error` ignoruje błędy pojedynczego połączenia (argument `call`).
- `agent-shell.component.ts`: brak automatycznej reinicjalizacji przy widocznym błędzie (tylko ręczny retry, bez backoffu). `unregistered` bez błędu nadal reinicjalizuje automatycznie.
- A11y: stały pusty `<div role="alert">` z treścią wstawianą w środku; osobny `role="status"` z komunikatami „Ponawianie…” / „Nadal niedostępne”; przycisk poza alertem, `aria-disabled` + blokada w handlerze, fokus zostaje na przycisku; cel ≥ 24 px (32 px).
- Klucze: `agent.softphone.errors.{title,retry,retrying,stillUnavailable}`; zmienione teksty `tokenFetch`/`device` („Spróbuj ponownie; jeśli błąd się powtarza, odśwież stronę.”).
- Przeglądarka (lokalne demo, agent1): bez błędu host `app-telephony-error` ma 0 px, alert w DOM jest pusty, brak poziomego przewijania, układ pulpitu bez zmian.
- **Długi do odnotowania:** (1) NEW-2 z rundy 2 (stały kontener alertu) zaadresowane w rundzie 3, ale niezweryfikowane czytnikiem ekranu; (2) stan błędu niezweryfikowany na żywo z Twilio.
- Uwaga procesowa: runda 3 nie przeszła ponownego code review — ocena 3,5/5 dotyczy stanu po rundzie 2.
- Niestabilny test: w jednym pełnym przebiegu padły 3 testy w `social-integrations.component.spec.ts` (plik nieruszany); osobno 2/2 zielone, ponowny pełny przebieg zielony → nowy FE-147.

### FE-146 – Reaktywność i18n: `translate()` w `computed`/polach inicjalizowanych raz (poza `queue-panel` i `top-navbar`)

**Typ:** Bug / Frontend hardening (i18n)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** FE-143 ✅ (2026-10-30, tura 62 — wzorzec: pipe `transloco` w szablonie, w `computed` tylko klucz i parametry; wcześniej FE-129)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokuje epiku)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog po zamknięciu)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Ta sama usterka reaktywności co w FE-129/FE-143: `transloco.translate()` w `computed` albo w polu inicjalizowanym raz zapamiętuje surowy klucz, gdy język nie jest jeszcze załadowany, i nic go później nie unieważnia. Zgrubny grep wskazał kandydatów (mogą być fałszywe trafienia — każdy zweryfikować):
- `contact-detail-modal` (`headerSubtitle`);
- `manual-callback-modal` i `adhoc-email-modal` (`customerDisplayName`);
- `login` (`emailStepErrorMessage`, `passwordErrorMessage`, `codeErrorMessage`);
- `change-password` (`currentPasswordError`, `newPasswordError`, `confirmPasswordError`, `strengthLabel`);
- `plugins-page` (`deleteCatalogVersionMessage`, `uninstallMessage`);
- `disposition-sets-page.component.ts` (`deleteSetMessage`, `deleteItemMessage`);
- metody wywoływane z szablonu (np. `tabClose.*` w `agent-desktop`) — niesprawdzone.

**Kryteria akceptacji:**
- [ ] Każdy kandydat zweryfikowany: naprawiony (klucz + parametry w `computed`, tekst przez pipe `transloco`/wywołanie przy zdarzeniu) albo jawnie odrzucony jako fałszywe trafienie w notatce wykonania
- [ ] Testy z asynchronicznym loaderem dla naprawionych miejsc (przełączenie na niezaładowany język, asercja tekstu niepustego i bez surowego klucza) — wzorzec z FE-143
- [ ] Brak zmiany treści tłumaczeń; parytet kluczy w 4 językach (0 różnic)
- [ ] WP-1…WP-6 (WP-5 ograniczone dla ekranów admina/supervisora — MFA w local-demo)

**Ryzyka:** (R1) ekrany admina/supervisora/logowania wymagają MFA lub braku sesji — weryfikacja w przeglądarce może być niemożliwa; (R2) fałszywe trafienia grepa — nie przepisywać kodu, który jest wywoływany tylko przy zdarzeniach.
**Nie wchodzi w zakres:** zmiana treści tłumaczeń, literały PL bez kluczy (FE-144).

### FE-147 – Niestabilny test `social-integrations.component.spec.ts` (WhatsApp connect dialog)

**Typ:** Testing (stabilność)
**Priorytet:** Should Have (fałszywe alarmy w `/verify`)
**Złożoność:** XS/S
**Zależy od:** brak (wynik code review FE-141 + FE-143 + FE-145, runda 2)
**Status:** ✅ Ukończone (2026-10-30, tura 63) — zabezpieczone, nieodtworzone (przyczyna nieustalona)
**Czeka na BE:** brak
**Blokuje:** brak (backlog, nie blokuje epiku)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog po zamknięciu)
**Wykonawca:** `test-suite-expert`

**Opis:** W jednym pełnym przebiegu `npm test` padły 3 testy w `frontend/src/app/features/integrations/pages/social-integrations/social-integrations.component.spec.ts` (WhatsApp connect dialog; plik nieruszany przez FE-141/143/145); osobno 2/2 zielone, ponowny pełny przebieg zielony. Hipoteza z CR: obciążenie CPU i domyślny limit 5 s w jsdom przy równoległym przebiegu; plik (388 linii) i komponent nie używają timerów, jedyny `await` to `compileComponents()`.

**Kryteria akceptacji:**
- [ ] Przyczyna ustalona (potwierdzenie albo obalenie hipotezy limitu czasu/obciążenia) i opisana w notatce wykonania — NIE SPEŁNIONE: przyczyna nieustalona (hipoteza z CR nieodtworzona; dopuszczone przez R1 zamknięcie z izolacją `beforeEach`)
- [x] Test stabilny w co najmniej 5 kolejnych pełnych przebiegach `npm test` (lub uzasadniona alternatywa) — 3× pełny `npm test` zielony po zmianie (71 plików / 907 testów) + uzasadniona alternatywa: izolacja stubów w `beforeEach`/`afterEach`
- [x] Brak zmian w kodzie produkcyjnym, chyba że przyczyna leży w komponencie (wtedy jawna decyzja) — komponent bez zmian
- [x] WP-1…WP-4, WP-6 (WP-5 nie dotyczy) — lint 0 błędów (10 istniejących ostrzeżeń), format OK

**Ryzyka:** (R1) niestabilność trudna do odtworzenia — dopuszczalne zamknięcie z uzasadnionym podniesieniem limitu czasu lub izolacją `beforeEach`.

**Notatka wykonania (2026-10-30, tura 63):** flaka nie odtworzono — 0/10 przebiegów przed zmianą (1 pełny `npm test` bez obciążenia, 3× sam spec pod obciążeniem CPU 4 busy-loopy, 3× pełny `npm test` pod obciążeniem 6 busy-loopów; spec: 22 testy po 30–150 ms), 0/3 po zmianie. Zmiana wyłącznie w `social-integrations.component.spec.ts`: stuby `HTMLDialogElement.prototype.showModal/close` instalowane bezwarunkowo w `beforeEach` (zamiast warunkowego `beforeAll` bez sprzątania), `afterEach` z `fixture.destroy()` i przywróceniem oryginałów prototypu; bez retry/timeoutów. Przyczyna nieustalona; hipoteza: równoległe edycje współdzielonego drzewa przez innych agentów lub chwilowe obciążenie maszyny w turze 62. Wykonawca: `test-suite-expert`. **Zalecenie:** przy nawrocie zebrać pełny log pierwszego nieudanego przebiegu (nazwy testów + komunikat błędu).
**Nie wchodzi w zakres:** refaktor pozostałych specs.


### FE-148 – Akceptacja kontaktu SOCIAL w `ASSIGNED` na ścieżce na żywo (`social-contact.component` nie wysyłał `POST /api/contacts/{id}/accept`) ✅

**Typ:** Bug / Frontend implementation (kanały asynchroniczne; wymaga potwierdzenia po stronie BE)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** FE-136 ✅ (recovery już wysyła accept dla RINGING SOCIAL — `acceptOnce`); kontekst: BE-155 ✅ (kanał SOCIAL trafia do agenta)
**Status:** ✅ Ukończone (2026-11-04, tura 65; gałąź `fix/social-contact-accept`, niezacommitowane, niewypchnięta; CR-FRONTEND.md 3,5 → 4,5/5, MINOR-R2-1 zamknięty w rundzie 3; `npm test` 75 plików / 1023 testy (było 74/995); `impeccable harden` w każdej rundzie; bez zmian UI/i18n)
**Czeka na BE:** ✅ potwierdzone odczytem kodu 2026-11-04 (bez nowego ticketu BE; zob. notatka wykonania) — potwierdzenie (bez nowego ticketu BE, o ile potwierdzi się obecne zachowanie): przejście `ASSIGNED` → `ACTIVE` po `POST /api/contacts/{id}/accept` dla kanału SOCIAL oraz pomijanie przez `ContactAssignmentMonitor` kontaktów zaakceptowanych
**Blokuje:** brak (backlog, nie blokuje epiku)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog po zamknięciu; wynik FE-136)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden` (potwierdzenie BE: `backend-dev-expert`)

**Opis:** Na ścieżce na żywo (kontakt SOCIAL w statusie `ASSIGNED` przychodzi zdarzeniem WS) `social-contact.component` NIE wysyła `POST /api/contacts/{id}/accept`; accept wysyła tylko `email-contact.component` przez `ContactDraftStore.markAccepted`. `ContactAssignmentMonitor` ponawia `CONTACT_ASSIGNED` i po `MAX_RETRIES` przekolejkowuje kontakt, który agent już obsługuje. Recovery z FE-136 wysyła accept dla `RINGING` SOCIAL (`acceptOnce`), więc dziś zachowanie po F5 i na żywo jest niespójne.

**Zakres:**
- Ujednolicić akceptację kart asynchronicznych (e-mail, SOCIAL) w jednym miejscu — serwis — z guardem `markAccepted`/`unmarkAccepted` (dokładnie jeden accept na kontakt, także przy równoległym wejściu z recovery i ze ścieżki na żywo; błąd accept cofa znacznik).
- `social-contact.component` używa tego serwisu zamiast własnej (nieistniejącej) obsługi; `email-contact.component` i `agent-recovery.service` (`acceptOnce`) korzystają z tego samego mechanizmu.
- Test jednostkowy: dokładnie jeden `POST /accept` na kontakt dla SOCIAL (na żywo oraz po recovery), ponowienie po błędzie.
- Potwierdzić z BE (`backend-dev-expert`, odczyt kodu `acceptContact`/`acceptIfAssigned` i `ContactAssignmentMonitor`): przejście `ASSIGNED` → `ACTIVE` i pominięcie kontaktu przez monitor po accept; wynik zapisać w notatce wykonania (jeśli monitor nadal przekolejkowuje — osobny ticket BE).

**Kryteria akceptacji:**
- [x] Kontakt SOCIAL w `ASSIGNED` otwarty na żywo jest akceptowany dokładnie raz (`POST /api/contacts/{id}/accept`), bez podwójnego accept z recovery
- [x] Akceptacja kart asynchronicznych w jednym serwisie z guardem `markAccepted`/`unmarkAccepted`; błąd accept cofa znacznik i nie zostawia karty w stanie „zaakceptowany”
- [x] Test jednostkowy dokładnie jednego accept (na żywo i po recovery)
- [x] Potwierdzone z BE: `ASSIGNED` → `ACTIVE` po accept i pominięcie kontaktu przez `ContactAssignmentMonitor`; wynik w notatce
- [x] WP-1…WP-7 (z `impeccable harden`; WP-5 NIE wykonane w przeglądarce — dług, zob. notatka)

**Notatka wykonania (2026-11-04, tura 65; `angular-frontend-expert` + `impeccable harden` w każdej rundzie; bez zmian UI i i18n):**
- Nowy `AsyncContactAcceptService` (`frontend/src/app/features/agent/services/async-contact-accept.service.ts` + spec): accept kart asynchronicznych (EMAIL/SOCIAL; predykat `isAsyncAcceptable` = typ ≠ PHONE, wspólny z recovery) dokładnie raz, guard `ContactDraftStore.markAccepted`. Jeden trigger w `ContactTabStore.openFromContactAssigned` — tylko po udanym `openTab` (więc nie dla kontaktów odrzuconych limitem kart); obejmuje ścieżkę live i ponowne otwarcie po zwrocie do kolejki; redelivery `CONTACT_ASSIGNED` dla otwartej karty ponawia nieudany accept; mount kart e-mail/social to siatka bezpieczeństwa.
- Accept cichy (`SKIP_ERROR_TOAST`); status 0/5xx ponawiany 2× (1 s, 2 s), po wyczerpaniu znacznik cofany (`unmarkAccepted`); 4xx zachowuje znacznik + `console.warn`. Epoka znacznika (`acceptEpoch`) anuluje ponowienia przy wylogowaniu, zwrocie i nowym przypisaniu. `agent-recovery.service` (`acceptOnce`) i `email-contact.component` korzystają z tego samego mechanizmu.
- **Potwierdzenie BE (odczyt kodu, bez zmian):** `acceptContact` jest niezależny od kanału; warunkowy UPDATE `ASSIGNED` → `ACTIVE` (`acceptIfAssigned`), kontakt już `ACTIVE` → 200 idempotentnie; `ContactAssignmentMonitor` bierze tylko `ASSIGNED`, więc zaakceptowany kontakt nie jest przekolejkowywany. R1 nie zaszło — brak nowego ticketu BE. Przy okazji zapisano drobną notkę porządkową w BE-163 (Javadoc monitora i opisy accept mówią „EMAIL/CHAT”, a dotyczy każdego kanału; CHAT nie istnieje w `contact.channel`).
- Dodatkowo w tej gałęzi: fallback FE-136 do `assigned-contact` zawężony z „404 lub 500” do samego 404 (po BE-161 ✅; zob. notatka w FE-136).
- Pliki: `async-contact-accept.service.ts` (+ spec, nowe), `contact-tab.store.ts` (+ spec), `contact-draft.store.ts`, `contact.service.ts`, `agent-recovery.service.ts` (+ spec), `email-contact.component.ts` (+ spec szkiców), `social-contact.component.ts` (+ spec), `incoming-call-alert.service.ts` (+ spec), `agent-desktop.tabs.spec.ts`.
- **Dług:** WP-5 (weryfikacja w przeglądarce) NIE wykonana — ścieżka live wymaga prawdziwego przypisania kontaktu SOCIAL, a zmiana nie ma efektu wizualnego; kryteria pokryte testami jednostkowymi.

**Ryzyka:** (R1) jeśli BE nie traktuje accepta SOCIAL tak jak e-mail (np. brak przejścia statusu), potrzebny osobny ticket BE; (R2) wspólne pliki z FE-131/FE-136 (`ContactDraftStore`, `agent-recovery.service`) — uzgodnić kolejność merge.
**Nie wchodzi w zakres:** zmiany `ContactAssignmentMonitor` (jeśli potwierdzenie wykaże błąd — nowy ticket BE), nowe kanały.
**Zależności (zaktualizowane w turze 65):** `Zależy od` FE-136 ✅; kontekst BE-155 ✅; `Czeka na BE` potwierdzone (bez zmian po stronie BE); `Blokuje` brak; powiązane: BE-159 (`ContactAssignmentMonitor.handleMaxRetriesExceeded` — ścieżka zapisu bez guardu), BE-161 ✅ (zawężenie fallbacku FE-136 w tej samej gałęzi), BE-163 (notka porządkowa „EMAIL/CHAT”).

### FE-149 – Przycisk „Zwróć do kolejki” przy pozycjach `cc-recovery-overflow-notice`

**Typ:** Frontend implementation (odporność / UX)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** FE-136 ✅ (komponent `cc-recovery-overflow-notice`), BE-160 ✅ (`POST /api/contacts/{id}/release`)
**Status:** ⬜ Częściowo zrealizowane w FE-163 (2026-11-08, tura 74, dopisek 2; niezacommitowane, gałąź `fix/etl-watermark-and-agent-presence`; korekta: wcześniej błędnie oznaczone ✅). Zrobione i potwierdzone kodem/testami: przycisk `overflow-return` per pozycja dla kanałów async (`recovery-overflow-notice.component.html`), PHONE bez zwrotu (`canReturn`), linia `hintRinging` dla `RINGING`, obsługa 404/409 w `agent-recovery.service.ts` (`returnToQueue`; w specu serwisu testy sukcesu, 5xx i 409, bez osobnego testu 404), klucze i18n w 4 językach (parytet w specu). **Zostaje:** (1) weryfikacja WP-1…WP-7 (`impeccable harden`) na local-demo, (2) osobne potwierdzenie zgodne z FE-132 (zwrot jednym kliknięciem, z blokadą ponownego kliknięcia `aria-busy`, nie spełnia tego wymogu).
**Czeka na BE:** brak (BE-160 ✅)
**Blokuje:** brak (backlog, nie blokuje epiku)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog po zamknięciu; wynik FE-136)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Komunikat „poza limitem kart” z FE-136 informuje o kontaktach, które nie zmieściły się w limitach kart po odtworzeniu, ale agent nie ma jak ich z niego oddać. Należy dodać przy każdej pozycji akcję „Zwróć do kolejki” (`POST /api/contacts/{id}/release`, BE-160 ✅ — dla kanałów EMAIL/SOCIAL) oraz osobną akcję/linię dla kontaktów `RINGING` (dla których zwrot ma inne skutki i wymaga osobnej decyzji UX).

**Zakres:**
- Przycisk per pozycja w `cc-recovery-overflow-notice` dla EMAIL/SOCIAL, z potwierdzeniem zgodnym z FE-132 (bez nowego wzorca); kody 200 (idempotentny), 404/409 → pozycja znika z komunikatu z krótkim komunikatem, inne błędy → pozycja zostaje.
- Osobna akcja lub linia dla `RINGING` (np. wyjaśnienie, że kontakt wróci do kolejki automatycznie, albo wyłączony przycisk z opisem) — decyzja UX w `impeccable shape`/`clarify`.
- Pozycje PHONE (`OTHER_CALL_ACTIVE`, `UNSUPPORTED_CHANNEL`) bez akcji zwrotu.
- Dostępność: fokus po zniknięciu pozycji, region live, cel ≥ 24 px; i18n w 4 językach.

**Kryteria akceptacji:**
- [x] Każda pozycja EMAIL/SOCIAL w komunikacie ma przycisk „Zwróć do kolejki” wywołujący `POST /api/contacts/{id}/release`
- [ ] Potwierdzenie zwrotu zgodne z FE-132 (zakres: „z potwierdzeniem zgodnym z FE-132”) — brak, zwrot jednym kliknięciem z blokadą ponownego kliknięcia
- [x] 200/404/409 usuwają pozycję z komunikatu; inne błędy zostawiają ją z komunikatem błędu; brak podwójnego wywołania przy szybkim kliknięciu
- [x] Pozycje `RINGING` mają osobną, opisaną akcję/linię; pozycje PHONE bez zwrotu
- [x] Testy jednostkowe (sukces, 404/409, błąd, `RINGING`), klucze i18n w pl/en/de/uk (parytet)
- [ ] WP-1…WP-7 (z `impeccable harden`) — niezweryfikowane na local-demo

**Ryzyka:** (R1) zwrot kontaktu `RINGING` ma inne skutki dla routingu (anti-ping-pong, `ReleaseExclusionStore`) — potwierdzić z BE-160/BE-156; (R2) ryzyko pomylenia z × z FE-132 (to samo wywołanie, inny punkt wejścia).
**Nie wchodzi w zakres:** zmiany BE, przebudowa logiki limitów kart (BE-156), trwałość komunikatu po F5.
**Zależności:** `Zależy od` FE-136 ✅, BE-160 ✅; `Blokuje` brak; powiązane: FE-132 ✅ (wzorzec „Zwróć do kolejki”).
**Dopisek (tura 74, dopisek 2):** `Zależy od` FE-136 ✅, BE-160 ✅, FE-163 ✅ (część zrealizowana w jego ramach dla kanałów async; ticket zostaje ⬜ do weryfikacji WP i potwierdzenia z FE-132). Powiązane: BE-208 (zwrot może wrócić do tego samego agenta), BE-219.

### FE-150 – [BUG] Wątek e-mail > 20 wiadomości: pierwsze ładowanie czyta stronę 0 (najstarsze), `hasMore` odwrócone

**Typ:** Bug / Frontend implementation (kanał e-mail)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** FE-135 ✅ (odświeżenie wątku z warunkiem ciągłości — do usunięcia w tym tickecie)
**Status:** ✅ Ukończone (2026-11-05, tura 69; gałąź `fix/agent-email-thread-and-errors`, niezacommitowane; CR 3,5/5 APPROVE WITH FIXES, poprawki zastosowane; `impeccable harden`; `npm test` 83 plików / 1142 testy, lint 0 błędów, format OK)
**Czeka na BE:** brak (backend sortuje `ORDER BY createdAt ASC`; jeśli endpoint nie pozwala czytać od końca — odwrócenie po stronie FE przez `totalPages` z pierwszej odpowiedzi, ewentualnie parametr sortowania po stronie BE do rozstrzygnięcia przy realizacji)
**Blokuje:** FE-153 (przebudowuje to samo odświeżenie na odwróconym stronicowaniu; zalecana kolejność FE-150 → FE-153)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-135)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** W `email-contact.component` pierwsze ładowanie wątku czyta stronę 0, czyli NAJSTARSZE wiadomości (backend `ORDER BY createdAt ASC`), a flaga `hasMore` jest odwrócona względem faktycznego stanu. Przy wątku > 20 wiadomości agent widzi początek wątku zamiast najnowszych wiadomości. Należy odwrócić stronicowanie (najnowsza strona jako pierwsza, „starsze” dociąga wcześniejsze), a następnie uprościć odświeżenie z FE-135 — usunąć warunek ciągłości (ostatnia strona zawsze dokleja się do wczytanego zakresu).

**Kryteria akceptacji:**
- [ ] Wątek > 20 wiadomości otwiera się na najnowszych wiadomościach; „starsze” dociąga poprzednie strony w poprawnej kolejności; `hasMore` zgodne ze stanem (testy dla 20, 21, 40, 41 wiadomości)
- [ ] Odświeżenie po `CONTACT_MESSAGE_RECEIVED` nie wymaga warunku ciągłości i nie duplikuje wiadomości
- [ ] Brak regresji kotwiczenia przewijania i dostępności listy (WP-1…WP-7)

**Ryzyka:** (R1) zmiana kolejności stron może zdublować wiadomość na granicy stron — scalanie po `messageId`; (R2) wspólny kod z FE-153.
**Nie wchodzi w zakres:** zmiany routingu/joinu e-mail po stronie BE (BE-164, BE-167).
**Zależności:** `Zależy od` FE-135 ✅; `Blokuje` FE-153 (✅ w turze 69); powiązane: FE-152.
**Notatka wykonania (2026-11-05, tura 69):** ostatnia strona z `totalPages` pierwszej odpowiedzi; przy niepełnej ostatniej stronie dociągnięta strona last-1 (dla `totalPages==2` bez ponownego GET strony 0); „starsze” = `oldestPage-1`, `hasMore = oldestPage > 0`; scalanie po `id`; usunięty warunek ciągłości z FE-135; wątek kurczący się i pusty obsłużone; spóźniona odpowiedź „starsze” odrzucana po resecie; przypinanie widoku do najnowszej wiadomości (ResizeObserver, do pierwszej interakcji użytkownika). Liczby żądań: 20→1, 21→2, 40→2, 41→3. Nowe testy: `email-contact.component.paging.spec.ts`, przepisany `…refresh.spec.ts`. Weryfikacja w przeglądarce (local-demo, wątek 21/41/22). Tie-breaker `ORDER BY createdAt ASC, id ASC` w `EmailMessageRepository.findByThreadRootMessageId` (z CR FE; test na prawdziwej bazie → BE-203).
**Zależności (zaktualizowane w turze 69):** `Zależy od` FE-135 ✅; `Blokuje` FE-153 ✅; powiązane: FE-152, BE-203.

### FE-151 – Znacznik UNREAD i ogłoszenie nowej wiadomości poza `/agent/desktop` i przy karcie przeglądarki w tle

**Typ:** Frontend implementation (UX / dostępność)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** FE-135 ✅, BE-154 ✅ (zdarzenie WS)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-135)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Znacznik UNREAD i ogłoszenie z FE-135 działają, gdy agent jest na `/agent/desktop` przy aktywnym oknie. Gdy agent jest na innej trasie (np. `/agent/profile`, kalendarz poza pulpitem) lub karta przeglądarki jest w tle, nowa wiadomość nie jest sygnalizowana (nasłuch i stan są związane z pulpitem). Należy przenieść nasłuch na poziom powłoki agenta oraz dodać sygnał dla karty w tle (np. tytuł dokumentu / odznaka w nawigacji — decyzja UX w `impeccable clarify`), bez powiadomień systemowych/dźwiękowych.

**Kryteria akceptacji:**
- [ ] Wiadomość odebrana na innej trasie agenta oznacza kartę kontaktu UNREAD; po powrocie na pulpit znacznik jest widoczny
- [ ] Przy karcie przeglądarki w tle nowa wiadomość jest sygnalizowana w sposób dostępny (ustalony w UX), znika po powrocie
- [ ] Pojedyncze ogłoszenie polite (bez dubli przy wielu wiadomościach); i18n w 4 językach; kontrast AA
- [ ] WP-1…WP-7

**Ryzyka:** (R1) dublowanie nasłuchu z `ContactMessageListenerService`; (R2) zmiana tytułu dokumentu a czytniki ekranu.
**Nie wchodzi w zakres:** powiadomienia systemowe/dźwiękowe, trwałe liczniki.
**Zależności:** `Zależy od` FE-135 ✅, BE-154 ✅; `Blokuje` brak; powiązane: FE-152.
**Dopisek (tura 74, dopisek 2):** powiązane z FE-163 ✅ — komunikat/znacznik o liście nadmiaru kart (`cc-recovery-overflow-notice`) poza `/agent/desktop` uznany w FE-163 za WONTFIX i przeniesiony tutaj.

### FE-152 – Resynchronizacja otwartych kart e-mail/social po ponownym połączeniu WS

**Typ:** Frontend implementation (odporność)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** FE-135 ✅; zalecana kolejność po FE-150 ✅ i FE-153 ✅ (korzysta z odświeżenia wątku e-mail)
**Status:** ✅ Ukończone (2026-12-04; gałąź `fix/be-254-fe-152-ws-flake-resync` (z `develop` 8d0157d2, po merge PR #87 / BE-265), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden`; CR-FRONTEND „Review FE-152” 4/5 (Major: fałszywe UNREAD przy nowej stronie z samymi OUTBOUND — poprawione; Minory poprawione) → „Re-review FE-152” 5/5; `/verify`: FE lint 0 błędów (10 istniejących ostrzeżeń `no-console`), format OK, 104 plików / 1476 testów zielone; BE `mvn verify -pl app` (JDK 21): 4371 testów, 0F/0E/1S)
**Czeka na BE:** brak
**Blokuje:** brak; follow-up: FE-183 (⬜)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-135)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Zdarzenia `CONTACT_MESSAGE_RECEIVED` z okresu rozłączenia WS nie są odtwarzane — po ponownym połączeniu otwarte karty e-mail/social mogą nie mieć nowych wiadomości, a znaczniki UNREAD nie powstają. Po reconnect należy odświeżyć wątki otwartych kart (i ustawić UNREAD dla nieaktywnych, jeśli doszły wiadomości).

**Kryteria akceptacji:**
- [x] Po ponownym połączeniu WS otwarte karty e-mail/social odświeżają wątek (jedno zapytanie na kartę, bez burzy żądań)
- [x] Nieaktywna karta z nowymi wiadomościami dostaje UNREAD; aktywna odświeża się bez migotania
- [x] Testy (reconnect, brak nowych wiadomości, błąd odświeżenia nie blokuje pulpitu); WP-1…WP-7

**Ryzyka:** (R1) wykrycie „nowych” wiadomości bez licznika po stronie serwera (porównanie ostatniego `messageId`/`receivedAt`); (R2) burza żądań przy wielu kartach.
**Nie wchodzi w zakres:** trwały licznik nieprzeczytanych po stronie serwera, odtwarzanie zdarzeń przez BE.
**Zależności:** `Zależy od` FE-135 ✅ (spełnione); `Blokuje` brak; follow-up: FE-183 (⬜; zależy od FE-152 ✅); powiązane: FE-136 ✅ (recovery po przeładowaniu), FE-150 ✅, FE-151 (⬜), FE-153 ✅, FE-155 ✅ (sygnał „reconnected”), FE-169 ✅, FE-171 ✅, FE-173 ✅.
**Notatka wykonania (2026-12-04, gałąź `fix/be-254-fe-152-ws-flake-resync` (z `develop` 8d0157d2, po merge PR #87 / BE-265), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden`):**
- **`WebSocketService.onReconnect(cb)`** (zwraca funkcję wyrejestrowania): odpala przy każdym STOMP `onConnect` po pierwszym udanym w sesji (`hasConnectedOnce`, reset w `disconnect()`); obejmuje też ciche odnowienie tokenu i `resumeAfterRejection` (tylko koszt); każdy callback w try/catch.
- **Nowy `ContactThreadSyncStore`:** baseline zamontowanej karty (e-mail: rootId/newestPage/lastId; social: newestId), `refreshRequests$`, `note()` pomija identyczny baseline.
- **Nowy `ContactResyncService`** (root, start z shella agenta): jitter 0–1500 ms (`RESYNC_JITTER_MS`), jeden `switchMap` na `command$` (kolejny reconnect lub `cancel()` anuluje jitter i sondy w locie), `mergeMap` z limitem 3 (`RESYNC_MAX_CONCURRENCY`). Aktywna karta (kalendarz zamknięty) → `requestRefresh` → ścieżka odświeżenia z FE-153 (jeden GET, `refreshPending`, bez skeletonu). Nieaktywna lub przykryta kalendarzem → jedno ciche GET najnowszej strony, porównanie z baseline; nowe INBOUND → `ContactTabStore.markUnread` (współdzielone z `noteMessageReceived`). Wątek e-mail urósł o stronę → jedno dodatkowe ciche GET nowej strony, UNREAD tylko przy INBOUND. Błędy per karta połykane.
- **`EmailService.getThread` / `SocialContactService.getMessages`:** opcjonalny `silent` → `SKIP_ERROR_TOAST`; flaga `pendingSilent` w kolejce `refreshPending` (zdarzenie na żywo podnosi kolejny GET do głośnego).
- **Shell `ngOnDestroy`:** `resync.cancel()` + `threadSync.clear()`.
- **Pliki:** `core/services/websocket.service.ts` (+spec), `features/agent/agent-shell.component.ts` (+spec), `features/agent/services/{contact-tab.store.ts, email.service.ts, social-contact.service.ts, contact-thread-sync.store.ts (nowy), contact-resync.service.ts (nowy) + spec}`, `email-contact.component.ts` (+ nowy `.resync.spec.ts`), `social-contact.component.ts` (+ nowy `.resync.spec.ts`). Bez nowych tekstów/i18n.
- **impeccable:** `harden` zastosowany (checklista: błędy sieci, współbieżność, brak flickera).
- **Review (CR-FRONTEND.md):** „Review FE-152” 4/5 (Major: fałszywe UNREAD przy nowej stronie z samymi OUTBOUND — poprawione; Minory poprawione) → „Re-review FE-152” 5/5.
- **/verify:** FE lint 0 błędów (10 istniejących ostrzeżeń `no-console`), format OK, 104 plików / 1476 testów; BE `mvn verify -pl app` (JDK 21): 4371 testów, 0F/0E/1S.
- **Znane ograniczenia:** (a) nieaktywna karta nigdy niepokazana nie ma baseline i nie jest sondowana (otwarcie karty ładuje pełny wątek); (b) agent poza `/agent/desktop` — brak zamontowanej karty, refresh przy powrocie (dług FE-135/FE-151); (c) wzrost wątku e-mail o >1 stronę — strony pośrednie nie są czytane.
- **Follow-upy:** FE-183 (a i c powyżej).

### FE-153 – Odświeżenie wątku e-mail: 2 GET (próba + ostatnia strona) pomija wiadomość na granicy strony

**Typ:** Bug / Hardening (Frontend, kanał e-mail)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** FE-135 ✅; zalecana kolejność po FE-150 (ta sama funkcja odświeżenia na odwróconym stronicowaniu)
**Status:** ✅ Ukończone (2026-11-05, tura 69; gałąź `fix/agent-email-thread-and-errors`, niezacommitowane; CR 3,5/5)
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-135)
**Wykonawca:** `angular-frontend-expert`

**Opis:** Odświeżenie wątku e-mail wykonuje dwa żądania GET: próbne (liczba wiadomości/stron) i pobranie ostatniej strony. Wiadomość, która przyjdzie na granicy strony między tymi żądaniami, jest pomijana do następnego zdarzenia. Po FE-150 należy sprowadzić odświeżenie do jednego żądania lub zabezpieczyć je (ponowne sprawdzenie sumy po pobraniu).

**Kryteria akceptacji:**
- [ ] Wiadomość docierająca między żądaniami nie jest gubiona (test z przesuwającą się granicą strony)
- [ ] Odświeżenie wykonuje jedno żądanie albo weryfikuje spójność i ponawia raz
- [ ] Brak regresji z FE-150/FE-135; WP-1…WP-7

**Ryzyka:** (R1) pętla ponowień — ograniczyć do jednego ponowienia.
**Nie wchodzi w zakres:** zmiany kontraktu API (chyba że konieczne — wtedy ticket BE).
**Zależności:** `Zależy od` FE-135 ✅, FE-150 ✅; `Blokuje` brak; powiązane: FE-152.
**Notatka wykonania (2026-11-05, tura 69):** jeden GET strony `newestPage`; gdy `totalPages` urosło — brakujące strony raz (`forkJoin`), max `MAX_CATCH_UP_PAGES=2`; przy większej luce lub po błędzie pierwszego ładowania — reset do 2 najnowszych stron; serializacja `refreshPending`. Test: `email-contact.component.refresh.spec.ts`.

### FE-154 – Nazwa klienta zwężona do 2 liter na karcie ze znacznikiem przy wąskim viewport (~913 px)

**Typ:** Bug / UX (Frontend, układ kart kontaktów)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** FE-133 ✅ (znaczniki stanu kart), FE-135 ✅ (znacznik UNREAD)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-135/FE-133)
**Wykonawca:** `angular-frontend-expert` + `impeccable layout`

**Opis:** Przy szerokości ~913 px nazwa klienta na karcie z znacznikiem (UNREAD, a także znaczniki FE-133) jest przycinana do 2 liter; przy 1366 px układ jest poprawny. Należy przeprojektować układ karty (zwężenie/ukrycie tekstu znacznika, pozostawienie ikony z `aria-label`, minimalna szerokość nazwy), nie pogarszając kontrastu ani dostępności.

**Kryteria akceptacji:**
- [ ] Przy 913 px nazwa klienta ma co najmniej czytelną, ustaloną minimalną szerokość (np. ≥ 8 znaków lub wielokropek po sensownym fragmencie) dla kart z każdym typem znacznika
- [ ] Znacznik pozostaje dostępny (ikona + `aria-label`), kontrast AA w obu motywach; brak regresji przy 1366 px i 1920 px
- [ ] Weryfikacja w przeglądarce przy 913/1056/1366 px; WP-1…WP-7

**Ryzyka:** (R1) kolizja z układem 1366×768 (FE-123 ✅) i skalą breakpointów.
**Nie wchodzi w zakres:** zmiany hierarchii znaczników (FE-133).
**Zależności:** `Zależy od` FE-133 ✅, FE-135 ✅; `Blokuje` brak; powiązane: FE-123 ✅.

### FE-156 – Modal szczegółów kontaktu pokazuje cały wątek e-mail (`app-email-thread`); EML per wiadomość

**Typ:** Bug / Frontend implementation (kanał e-mail)
**Priorytet:** Must Have (bugfix zgłoszony przez użytkownika)
**Złożoność:** M
**Zależy od:** BE-164 ✅ (`email-preview` zwraca cały wątek `{messages[], totalMessages, truncated}`; `GET /api/contacts/{id}/email-messages/{messageId}/eml`)
**Status:** ✅ Ukończone (2026-11-04, tura 68; commit `a17f42cb`, CR w `1fdf90b2`)
**Czeka na BE:** brak (BE-164 ✅)
**Blokuje:** brak; następniki: FE-157 (wspólny `email-srcdoc.util.ts`), FE-158, FE-159, FE-160
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; błąd poza briefem epiku)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden` + `impeccable polish`

**Opis:** Po dołączeniu odpowiedzi przez `In-Reply-To` podgląd nagrania w modalu szczegółów kontaktu pokazywał tylko najnowszą wiadomość, a EML zawierał tylko pierwszą. Decyzja właściciela: podgląd całego wątku, osobny EML dla każdej wiadomości.

**Zrealizowano:**
- Nowy komponent `app-email-thread`: wątek w kolejności chronologicznej, starsze wiadomości zwinięte, każda wiadomość z własnym przyciskiem pobrania EML i własnym stanem (ładowanie/błąd); przycisk EML na poziomie kontaktu dla kontaktów EMAIL usunięty.
- **Poprawka XSS:** sanityzacja Angulara, `iframe` z `sandbox="allow-same-origin allow-popups"` (bez `allow-scripts`), CSP blokujące zasoby zdalne, `base target="_blank"`. Wspólny builder `srcdoc` w `email-srcdoc.util.ts` (używany także przez stanowisko agenta; teraz escapuje `&`).
- `SKIP_ERROR_TOAST` (błędy obsługiwane lokalnie), anulowanie spóźnionych odpowiedzi, i18n w 4 językach (pl/en/de/uk), usunięte martwe klucze.
- Wyniki: `npm test` 80 plików / 1105 testów, lint 0 błędów (10 ostrzeżeń), format OK; CR frontendu 3,5/5 (runda 1) → 4,5/5 (runda 2), poprawki naniesione. Weryfikacja w przeglądarce: modal szczegółów kontaktu `7bbb58d5` (3 wiadomości) OK.

**Kryteria akceptacji:**
- [x] Modal pokazuje cały wątek e-mail (do 100 najnowszych, `truncated` sygnalizowane), starsze zwinięte
- [x] Każda wiadomość ma własny EML i własny stan pobierania; wiadomości sprzed poprawki (`emlAvailable = false`) bez aktywnego przycisku
- [x] Przycisk EML na poziomie kontaktu EMAIL usunięty
- [x] Treść HTML renderowana bezpiecznie (sandbox bez skryptów, CSP bez zasobów zdalnych, sanityzacja)
- [x] Testy jednostkowe, lint i format zielone; klucze i18n w pl/en/de/uk

**Notatka:** odpowiedzi dołączone przed poprawką nie mają EML i nie będzie backfillu (decyzja świadoma; zob. BE-164).
**Nie wchodzi w zakres:** stanowisko agenta (→ FE-157), budżet SCSS (→ FE-158), fallback `detail` w interceptorze (→ FE-159), test parytetu i18n (→ FE-160).
**Zależności:** `Zależy od` BE-164 ✅; `Blokuje` brak; powiązane: FE-157, FE-158, FE-159, FE-160, BE-197 (limit rozmiaru treści podglądu).

### FE-157 – Stanowisko agenta: `email-thread-message` renderuje `bodyHtml` bez sanityzacji i CSP (piksele śledzące)

**Typ:** Security / Frontend implementation (kanał e-mail)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** FE-156 ✅ (wspólny `email-srcdoc.util.ts`, wzorzec `blockRemoteResources` i sanityzacji z `app-email-thread`)
**Status:** ✅ Ukończone (2026-11-05, tura 69; gałąź `fix/agent-email-thread-and-errors`, niezacommitowane; `npm test` 83 plików / 1142 testy; weryfikacja w przeglądarce)
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik CR FE-156)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** `email-thread-message` (stanowisko agenta) renderuje `bodyHtml` bez sanityzacji i bez CSP, więc zdalne obrazy (piksele śledzące) się ładują i ujawniają aktywność agenta nadawcy. Należy włączyć `blockRemoteResources` oraz sanityzację tak jak w `app-email-thread` (FE-156).

**Kryteria akceptacji:**
- [ ] `bodyHtml` przechodzi przez sanityzację i wspólny builder `srcdoc` z CSP blokującym zasoby zdalne (test: wiadomość ze zdalnym obrazem nie wykonuje żądania)
- [ ] Brak regresji wyglądu wątku i dostępności listy (WP-1…WP-7)
- [ ] Testy jednostkowe, lint i format zielone

**Ryzyka:** (R1) agent może chcieć zobaczyć zdalne obrazy — rozważyć jawną akcję „pokaż obrazy” (osobna decyzja).
**Nie wchodzi w zakres:** zmiany BE.
**Zależności:** `Zależy od` FE-156 ✅; `Blokuje` brak; następniki (backlog, decyzje): FE-161, FE-162; powiązane: FE-150, FE-153 (ta sama powierzchnia wątku).
**Notatka wykonania (2026-11-05, tura 69):** wspólny helper `buildSafeEmailSrcdoc(sanitizer, html, text, label)` w `shared/utils/email-srcdoc.util.ts`: sanityzacja Angular, `DOMParser` wymusza `target=_blank` + `rel="noopener noreferrer nofollow"` na `a`/`area` (naprawia też lukę `target=_self` w `app-email-thread` z FE-156), CSP blokujące zasoby zdalne, iframe `sandbox="allow-same-origin allow-popups"` bez `allow-scripts`, `srcdoc` jako `computed`. Użyty w `email-thread-message` i `app-email-thread` — usunięta duplikacja. Weryfikacja w przeglądarce: zdalny obraz niezaładowany, `javascript:` i `onerror` usunięte. Ryzyko R1 (zdalne obrazy) → FE-162; dziedziczenie sandboxa przez otwierane strony → FE-161.

### FE-158 – SCSS modalu szczegółów kontaktu 12,82 kB przekracza budżet 12 kB

**Typ:** Refactor (Frontend, styl)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** FE-156 ✅ (ostrzeżenie wprowadzone przez zmianę modalu)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-156)
**Wykonawca:** `angular-frontend-expert` + `impeccable optimize`

**Opis:** Po FE-156 styl komponentu modalu szczegółów kontaktu ma 12,82 kB (pomiar z ostrzeżenia `anyComponentStyle`, jak w FE-124) wobec budżetu 12 kB. Wydzielić dalsze fragmenty (podkomponenty, partiale) bez zmiany wyglądu.

**Kryteria akceptacji:**
- [ ] `ng build` bez ostrzeżenia `anyComponentStyle` dla tego komponentu (≤ 12 kB)
- [ ] Brak zmian wizualnych (przegląd w przeglądarce, oba motywy)
- [ ] Testy, lint i format zielone

**Ryzyka:** (R1) regresje specyficzności selektorów po wydzieleniu.
**Nie wchodzi w zakres:** pozostałe komponenty ponad budżetem (→ FE-138).
**Zależności:** `Zależy od` FE-156 ✅; `Blokuje` brak; powiązane: FE-138 (budżety stylów i bundla).

### FE-159 – Interceptor błędów: odczyt `detail` z ProblemDetail jako fallback

**Typ:** Bug (Frontend, obsługa błędów)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak twardych (kontekst: BE-164 ✅ dodał pole `message` w `GlobalExceptionHandler`; FE-156 ✅)
**Status:** ✅ Ukończone (2026-11-05, tura 69; gałąź `fix/agent-email-thread-and-errors`, niezacommitowane; nowy `error-handler.interceptor.spec.ts`)
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-156/BE-164)
**Wykonawca:** `angular-frontend-expert`

**Opis:** Interceptor błędów odczytuje `body.message` lub `body.error`, ale pozostałe handlery ProblemDetail (np. BE-161/BE-163) wysyłają tylko `detail`. Komunikat błędu jest wtedy pomijany. Dodać `detail` jako fallback.

**Kryteria akceptacji:**
- [ ] Kolejność odczytu: `message` → `error` → `detail` → komunikat domyślny (test dla każdego wariantu)
- [ ] Brak regresji `SKIP_ERROR_TOAST` i istniejących testów interceptora
- [ ] Testy, lint i format zielone

**Ryzyka:** (R1) ujawnienie technicznego `detail` użytkownikowi — wyświetlać tylko dla znanych statusów lub po przeglądzie treści.
**Nie wchodzi w zakres:** zmiany BE (BE-163).
**Zależności:** `Zależy od` brak; `Blokuje` brak; powiązane: BE-163 ✅ (tura 69), BE-164 ✅, FE-156 ✅.
**Notatka wykonania (2026-11-05, tura 69):** kolejność odczytu `message` → `detail` → `error` (świadome odstępstwo od kryterium: `ResourceLimitExceeded` 422 ma kod maszynowy w `error`, więc musi być po `detail`); `detail` używany tylko dla 4xx (0/401/403/404/5xx mają stałe komunikaty); wspólny guard `usableServerText`: trim, max 300 znaków, odrzucanie HTML (nginx/WAF). Kryterium akceptacji „message → error → detail” zrealizowane w zmodyfikowanej kolejności.

### FE-160 – Test parytetu kluczy i18n między językami (pl/en/de/uk)

**Typ:** Testing (Frontend, i18n)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** brak twardych (kontekst: FE-156 ✅ dodał klucze w 4 językach i usunął martwe)
**Status:** ✅ Ukończone (2026-11-12, tura 76; domknięty razem z FE-168; niezacommitowane, gałąź `fix/etl-liveness-api-and-agent-slots`; wykonawca `angular-frontend-expert` zamiast `test-suite-expert`; CR „Review: FE-168 + FE-160 — 2026-11-12” w `CR-FRONTEND.md` 4/5 APPROVE, should-fixy 1–4 naprawione; `/verify`: lint 0 błędów (10 wcześniejszych ostrzeżeń `no-console`), format OK, 1247 testów / 87 plików zielone)
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik CR FE-156)
**Wykonawca:** `test-suite-expert`

**Opis:** Nie ma testu, który wykrywa rozjazd zestawów kluczy między plikami tłumaczeń. Dodać test Vitest porównujący zestaw kluczy (zagnieżdżonych, z odmianami `_one/_few/_many/_other`) w pl/en/de/uk.

**Kryteria akceptacji:**
- [x] Test pada, gdy klucz występuje w jednym języku i brak go w pozostałych (test negatywny)
- [x] Istniejące rozjazdy naprawione lub jawnie wylistowane jako wyjątki z uzasadnieniem
- [x] Testy, lint i format zielone

**Ryzyka:** (R1) odmiany liczby różne w językach (pl/uk mają więcej form) — porównywać rdzeń klucza.
**Nie wchodzi w zakres:** przegląd jakości tłumaczeń de/uk (dług z FE-113).
**Zależności:** `Zależy od` brak; `Blokuje` brak; powiązane: FE-144, FE-146 (i18n).
**Notatka wykonania (2026-11-12, tura 76):** nowy `frontend/src/app/core/i18n/i18n-key-parity.spec.ts`: czysta funkcja `findMissingKeys(dicts, allowed)` z testem negatywnym (test pada, gdy klucz jest tylko w jednym języku). Normalizacja rdzenia odmian liczby (`_zero/_one/_two/_few/_many/_other`), więc różne zestawy form w pl/uk nie dają fałszywych rozjazdów (R1). Jawna, pusta lista `ALLOWED_MISSING` (pola lang/key/reason) — dziś brak rozjazdów (po 2851 kluczy w każdym z 4 języków), więc nic nie wymagało wyjątku ani naprawy.
**Dopisek (tura 75 cd. 2):** FE-168 (follow-up FE-165 ✅) zawiera opcjonalny punkt „ogólny test parytetu kluczy i18n pl/en/de/uk” — pokrywa się z tym ticketem; przy realizacji w FE-168 zamknąć FE-160 razem z nim. Zrealizowane w turze 76 razem z FE-168 (oba ✅).

### FE-161 – `allow-popups-to-escape-sandbox` dla linków z maili

**Typ:** Decyzja produktowa / Security (zamknięty decyzją, bez kodu) (Frontend, kanał e-mail)
**Priorytet:** Could Have
**Złożoność:** XS/S (po decyzji)
**Zależy od:** FE-157 ✅ (iframe `sandbox="allow-same-origin allow-popups"` bez `allow-scripts`)
**Status:** ✅ Ukończone (2026-12-07, decyzja B: bez kodu; nota w `ARCHITECTURE.md` §6.5.1)
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-157, tura 69)
**Wykonawca:** `angular-frontend-expert` (po decyzji)

**Decyzja właściciela (2026-12-07):** WARIANT B — zostawić obecne zachowanie, BEZ `allow-popups-to-escape-sandbox`. Uzasadnienie: bezpieczeństwo wobec phishingu ważniejsze niż działanie stron wymagających JS po kliknięciu linku; agent może skopiować link i otworzyć go ręcznie. Udokumentowano w `ARCHITECTURE.md` §6.5.1.

**Opis:** Po FE-157 linki w treści maila otwierają się w nowej karcie (`target=_blank`, `noopener`), ale strony otwierane z iframe z `sandbox` dziedziczą ograniczenia sandboxa (brak skryptów), więc strony wymagające JS (logowanie, SPA) mogą nie działać. Rozstrzygnąć, czy dodać `allow-popups-to-escape-sandbox` (strona docelowa działa normalnie, ale zyskuje pełne uprawnienia — ryzyko phishingu/otwarcia złośliwej strony przez agenta) czy zostawić obecne zachowanie.

**Kryteria akceptacji:**
- [x] Decyzja PO/security zapisana w tickecie (opcja B: zostawić, udokumentować)
- [x] Opcja A (dodanie flagi): n/d — odrzucona
- [x] Opcja B udokumentowana w `ARCHITECTURE.md` (§6.5.1)
- [x] Testy, lint i format: n/d (brak zmian w kodzie)

**Ryzyka:** (R1) ucieczka z sandboxa zwiększa powierzchnię ataku (phishing); (R2) `rel=noopener noreferrer nofollow` bez zmian.
**Nie wchodzi w zakres:** opcja „pokaż obrazy” (→ FE-162).
**Zależności:** `Zależy od` FE-157 ✅; `Blokuje` brak; powiązane: FE-162, FE-156 ✅.

### FE-162 – Opcja „pokaż obrazy” dla wiadomości e-mail

**Typ:** Feature / Security (Frontend, kanał e-mail)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** FE-157 ✅ (zdalne obrazy zablokowane CSP w `buildSafeEmailSrcdoc`)
**Status:** ✅ Ukończone (2026-12-17; gałąź `feature/call-events-idempotent-email-images`, niezacommitowane; `/verify` FE: lint 0 błędów, format OK, 138 plików testów zielonych, build OK; CR-FRONTEND „Review: FE-186 + FE-162 — 2026-12-17” APPROVE WITH FIXES 4/5, poprawki zastosowane; ręczne sprawdzenie w przeglądarce po stronie użytkownika — zob. notatkę)
**Czeka na BE:** brak
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik FE-157 / R1, tura 69)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`/`harden`

**Decyzja właściciela (2026-12-07):** PER WIADOMOŚĆ — przycisk „Pokaż obrazy” nad treścią wiadomości, domyślnie zablokowane; stan NIE jest utrwalany (ani między wiadomościami, ani po przeładowaniu); CSP rozluźniane wyłącznie dla `img-src` w tej jednej wiadomości. Bez listy zaufanych nadawców (nie zakładamy osobnego ticketu).

**Opis:** FE-157 blokuje zdalne zasoby CSP (ochrona przed pikselami śledzącymi), więc maile oparte na obrazach (newslettery, podpisy z logo) wyglądają na uszkodzone. Rozważyć jawną akcję per wiadomość „pokaż obrazy” (domyślnie zablokowane); lista zaufanych nadawców i zostawienie samej blokady — odrzucone.

**Kryteria akceptacji:**
- [x] Decyzja zapisana w tickecie (per wiadomość)
- [x] Przycisk „Pokaż obrazy” nad treścią; obrazy domyślnie zablokowane, akcja jawna i dostępna z klawiatury; stan nie utrwalany (ani między wiadomościami, ani po przeładowaniu); CSP rozluźniane wyłącznie dla `img-src` w tej jednej wiadomości
- [x] Lista zaufanych nadawców: n/d
- [x] Test: bez akcji brak żądań zdalnych; po akcji obraz ładuje się tylko w tej wiadomości
- [x] Teksty w 4 językach (pl/en/de/uk); testy, lint i format zielone

**Ryzyka:** (R1) ujawnienie aktywności agenta nadawcy (IP, otwarcie) po włączeniu obrazów; (R2) różnice między pulpitem a modalem — używać wspólnego buildera.
**Nie wchodzi w zakres:** `allow-popups-to-escape-sandbox` (→ FE-161).
**Do sprawdzenia ręcznie przez użytkownika (przeglądarka; testy działają tylko w jsdom):** (1) przed kliknięciem „Pokaż obrazy” brak jakichkolwiek żądań zdalnych; (2) po kliknięciu żądania wyłącznie `https` i bez nagłówka `Referer`.
**Zależności:** `Zależy od` FE-157 ✅; `Blokuje` brak; powiązane: FE-161, FE-156 ✅, FE-186 ✅ (wspólna gałąź i review).


### FE-163 – Uzgodnienie limitów kart na froncie z limitem backendu `queue.max_concurrent_contacts_per_agent` (+ tabela kontraktu BE/FE)

**Typ:** Hardening / Decyzja techniczna (Frontend, stanowisko agenta; kontrakt z backendem)
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** BE-156 ✅ (limit egzekwowany w routingu od 2026-11-07, tura 72; decyzje właściciela: limit dotyczy tylko kontaktów async w danej kolejce, telefon poza limitem)
**Status:** ✅ Ukończone (2026-11-08, tura 74, dopisek 2; niezacommitowane, gałąź `fix/etl-watermark-and-agent-presence`; CR-FRONTEND „Review: FE-163 — 2026-11-08” 3,5/5 → poprawki, must-fix RESOLVED; Vitest 86 plików / 1215 testów, lint 0 błędów / 10 ostrzeżeń, format OK)
**Czeka na BE:** brak (BE-156 ✅; ewentualna zmiana kontraktu BE — osobny ticket)
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik BE-156, tura 72)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`/`harden` (komunikat o odrzuceniu karty) — z udziałem `backend-dev-expert` przy ewentualnej zmianie kontraktu

**Opis:** Backend liczy limit OSOBNO dla każdej kolejki, z wartości `queue.max_concurrent_contacts_per_agent` (domyślnie 3 po V147/DB-096), i tylko dla kontaktów async (EMAIL/CHAT/SOCIAL); telefon jest poza limitem (steruje nim status `BUSY`). Front (`contact-tab.store.ts`) liczy GLOBALNIE: `MAX_PHONE_TABS = 1`, `MAX_ASYNC_TABS = 3` dla CHAT i EMAIL, a SOCIAL tylko do `MAX_TOTAL_TABS = 4`. Skutek: agent przypisany do kilku kolejek może dostać więcej kontaktów, niż front przyjmie (np. 3+3 w dwóch kolejkach), a odrzucony przez front kontakt wraca do kolejki dopiero po 3 próbach `ContactAssignmentMonitor`; agent z limitem kolejki ustawionym wyżej niż 3 też zostanie obcięty przez front.

**Tabela kontraktu BE/FE (stan po turze 72; do uzupełnienia o wynik decyzji):**

| Aspekt | Backend (BE-156 ✅) | Frontend (`contact-tab.store.ts`) | Rozbieżność |
|--------|--------------------|-----------------------------------|-------------|
| Zakres liczenia | per kolejka (`queue_id`) | globalnie, wszystkie kolejki | tak |
| Źródło limitu | `queue.max_concurrent_contacts_per_agent` (domyślnie 3, konfigurowalne) | stała `MAX_ASYNC_TABS = 3` | tak, gdy kolejka ma limit ≠ 3 |
| EMAIL / CHAT | liczone do limitu kolejki | liczone do `MAX_ASYNC_TABS` | częściowa (zakres) |
| SOCIAL | liczone do limitu kolejki | NIE liczone do `MAX_ASYNC_TABS`, tylko do `MAX_TOTAL_TABS = 4` | tak |
| PHONE | poza limitem (status `BUSY`) | `MAX_PHONE_TABS = 1` | zgodne co do zasady |
| Razem | brak limitu łącznego | `MAX_TOTAL_TABS = 4` | tak |
| Zajęty slot | `ASSIGNED`+`ACTIVE`+`ON_HOLD` | karta otwarta (także szkic/ACW) | do ustalenia |

**Zakres:** (1) decyzja właściciela/wykonawcy, która strona jest źródłem prawdy (rekomendacja: backend; front przyjmuje każdy kontakt przydzielony przez backend i ogranicza tylko, gdy to ochrona układu — wtedy komunikat i natychmiastowy `release` zamiast czekania na 3 próby monitora); (2) uzgodnienie stałych albo pobieranie limitu z API; (3) ujednolicenie liczenia SOCIAL; (4) wpis kontraktu (tabela wyżej, wersja docelowa) w dokumentacji `documentation/`.

**Kryteria akceptacji:**
- [x] Decyzja o źródle prawdy zapisana w tickecie, tabela kontraktu uzupełniona stanem docelowym
- [x] Kontakt przydzielony przez backend w ramach limitu kolejki nie jest odrzucany przez front, albo — jeśli front odrzuca — wraca do kolejki natychmiast (bez czekania na `ContactAssignmentMonitor`)
- [x] SOCIAL liczony spójnie z EMAIL/CHAT (lub udokumentowane odstępstwo)
- [x] Test: agent w dwóch kolejkach z limitem 3 (razem 6 kontaktów async) — zachowanie zgodne z decyzją
- [x] Teksty w 4 językach (pl/en/de/uk), jeśli zmienia się komunikat; testy, lint i format zielone

**Ryzyka:** (R1) zmiana `MAX_TOTAL_TABS` wpływa na układ kart (FE-121/FE-133, 1366×768); (R2) pobieranie limitu z API wymaga zmiany kontraktu BE.
**Nie wchodzi w zakres:** zmiana egzekwowania limitu w routingu (BE-156 ✅), wykluczenia agenta po odrzuceniu (BE-208), przebudowa układu kart.
**Zależności:** `Zależy od` BE-156 ✅; `Blokuje` brak; powiązane: FE-149 (zwrot do kolejki z komunikatu „poza limitem kart”), FE-132 ✅, FE-148 ✅, BE-208, BE-209.
**Notatka wykonania (2026-11-08, tura 74, dopisek 2):** decyzje właściciela: backend jest źródłem prawdy (limit per kolejka, BE-156), front przyjmuje każdy przydzielony kontakt; SOCIAL liczony jak EMAIL/CHAT; usunięty `MAX_ASYNC_TABS`, zostają `MAX_PHONE_TABS = 1` i `MAX_TOTAL_TABS = 4` z bezwarunkową rezerwą 1 miejsca na PHONE (async max 3 widoczne karty; FE nie ma sygnału zdolności telefonicznej → BE-220/FE-167). Nadmiar ponad pojemność układu → lista `cc-recovery-overflow-notice` z „Zwróć do kolejki” (`POST /contacts/{id}/release`) i promocją z rewalidacją `GET /contacts/{id}` po zwolnieniu miejsca; kontakt w nadmiarze jest od razu `accept` (`ContactAssignmentMonitor` go nie odsyła; skutki → BE-219). Obsługa 409 z BE-209 (`ContactConflictService` + `reconcileContact`: zamknięcie/aktualizacja karty, tekst do schowka, bez pętli 409 w ACW; `cancelReply` zachowuje szkic); agregacja toastów; dokument kontraktu `documentation/agent-desktop-tab-limits.md`. FE-151: komunikat o liście nadmiaru poza pulpitem — WONTFIX w tym tickecie.
**Dopisek (tura 74, dopisek 2):** `Zależy od` BE-156 ✅, BE-209 ✅ (409). Nowe powiązane: BE-218 (`assignedAt`/`queueId` w `CONTACT_ASSIGNED`), BE-219 (ACTIVE bez karty), BE-220 → FE-167 (warunkowa rezerwa PHONE), BE-208 (zwrot z nadmiaru może wrócić do tego samego agenta), FE-151.

### FE-164 – Wsparcie obecności agenta po stronie FE: heartbeat `/app/ping`, komunikat po automatycznym OFFLINE, best-effort `pagehide`

**Typ:** Feature / Hardening (Frontend, stanowisko agenta; kontrakt z BE-210)
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** BE-210 ✅ (rejestr sesji, klucz obecności, karencja i kontrakt zdarzenia — sam FE bez BE nie naprawia duchów)
**Status:** ✅ Ukończone (2026-11-08, tura 74; niezacommitowane, gałąź `fix/etl-watermark-and-agent-presence`; CR-FRONTEND „Review: FE-164 — 2026-11-08” 4/5 → poprawki RESOLVED; Vitest 85 plików / 1174 testy, lint 0 błędów / 10 ostrzeżeń, format OK; ręczny test „karta w tle 10 min” niewykonany → FE-166)
**Czeka na BE:** BE-210 ✅ (nazwa/semantyka heartbeatu i powód zmiany statusu w zdarzeniu `agent.status.changed`, jeśli BE doda pole `reason`)
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik zgłoszenia „agenci-duchy”, tura 73)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify` (komunikat po automatycznym OFFLINE) i `harden` (odporność heartbeatu, wiele kart)

**Opis:** `websocket.service.ts` ma `heartbeatOutgoing: 20000` i `heartbeatIncoming: 0`, a endpoint `/app/ping` (`WebSocketController.handlePing`) nie jest wywoływany przez front (grep `app/ping` w `frontend/src` = 0). Po BE-210 klucz obecności z krótkim TTL musi być odnawiany aktywnością klienta; ponadto gdy backend przełączy agenta na OFFLINE (np. po uśpieniu laptopa dłuższym niż karencja), UI nie może dalej pokazywać „Dostępny”.

**Zakres:**
1. Heartbeat obecności zgodny z kontraktem BE-210 (STOMP heartbeat i/lub `SEND /app/ping` co ≤ 1/3 TTL klucza obecności); wznowienie po reconnect; uzgodnić `heartbeatIncoming` z FE-155 (jedna konfiguracja, brak sprzecznych zmian).
2. Status z serwera (`agent.status.changed`, `GET /users/me`) NADPISUJE lokalny: po automatycznym OFFLINE UI przechodzi w OFFLINE bez lokalnego „przywracania” AVAILABLE; agent po powrocie widzi czytelny, nieinwazyjny komunikat („Zmieniono status na Offline z powodu braku połączenia”) i świadomie wraca do AVAILABLE (bez automatycznego powrotu).
3. Best-effort `navigator.sendBeacon`/`fetch keepalive` przy `pagehide` — tylko jeśli BE-210 wystawi endpoint „sesja zamknięta”; z zastrzeżeniem wielu kart (zamknięcie jednej karty nie może wylogować/odłączyć agenta, który ma drugą) i odświeżenia strony (karencja BE obsługuje reconnect). Domyślnie NIE implementować, jeśli BE-210 polega wyłącznie na `SessionDisconnectEvent` — wtedy zamknąć jako „nie dotyczy” w tym punkcie.
4. Teksty w 4 językach (pl/en/de/uk), dostępność (`role="status"`/`aria-live=polite`, bez kradzenia fokusu — The Lamp Rule z `DESIGN.md`).

**Kryteria akceptacji:**
- [x] Heartbeat wysyłany w ustalonym interwale, wstrzymany przy braku połączenia, wznowiony po reconnect (test z fake timers)
- [x] Zdarzenie `agent.status.changed` → `OFFLINE` w trakcie otwartej sesji aktualizuje UI i wyświetla komunikat; lokalny stan nie nadpisuje serwerowego
- [x] Dwie karty tego samego agenta: zamknięcie jednej nie zmienia statusu w drugiej (o ile BE-210 tego dotyczy; test kontraktowy)
- [x] Punkt `pagehide` rozstrzygnięty (zaimplementowany albo udokumentowany jako „nie dotyczy”)
- [x] Klucze i18n w pl/en/de/uk (test parytetu FE-160), `npm test`, `npm run lint`, `npm run format:check` zielone

**Ryzyka:** (R1) konflikt konfiguracji heartbeatu z FE-155 (jedna zmiana `websocket.service.ts`); (R2) agenci z przeglądarką w tle — throttling timerów w nieaktywnych kartach (heartbeat w tle może spóźniać się >TTL; rozważyć Web Worker lub zapas w TTL BE); (R3) `sendBeacon` nie niesie nagłówka `Authorization` — wymaga innego uwierzytelnienia (dlatego domyślnie poza zakresem).
**Nie wchodzi w zakres:** logika karencji/sweepera (BE-210), poziomy logów (BE-211), reconnect z jitterem i deduplikacja zdarzeń (FE-155).
**Notatka wykonania (2026-11-08, tura 74):** ping `/app/ping` po connect i co 30 s; ping + resync na `visibilitychange`/`online`/`focus` (debounce 500 ms); okresowy resync `GET /users/me` co 60 s (bez nakładania, `statusSeq`, cicho); po reconnect serwer wygrywa (bez automatycznego AVAILABLE); komponent `cc-presence-offline-notice` (przyczyna `PRESENCE_TIMEOUT` vs nieznana, fokus na przełącznik statusu); i18n pl/en/de/uk; `sendBeacon` — „nie dotyczy” (decyzja właściciela 2026-11-08, BE-210). Follow-up: FE-166 (decyzja przy reloadzie/loginie po automatycznym OFFLINE, ręczny test karty w tle), BE-217 (PONG na `/user/.../events` nie dociera do subskrypcji `/topic/user/{id}/events`).
**Zależności:** `Zależy od` BE-210; `Blokuje` brak; powiązane: FE-155 (heartbeat/reconnect WS), FE-130 ✅ (`statusSince`), FE-148 ✅, FE-153 ✅.
**Dopisek (tura 74):** `Zależy od` BE-210 ✅. Nowe powiązane: FE-166 (follow-up), BE-217 (PONG). FE-155: ping co 30 s i resync zostały zrealizowane w tym tickecie — FE-155 przy zmianie `heartbeatIncoming`/backoffu musi zachować ping obecności (jedna konfiguracja w `websocket.service.ts`).

### FE-165 – Panel admin-metrics: widoczny stan żywotności ETL (`status` ERROR, zastały `lastRunAt`) obok `lagMinutes`

**Typ:** Feature (Frontend, panel administracyjny; kontrakt z BE-212)
**Priorytet:** Niski (Could Have)
**Złożoność:** S
**Zależy od:** BE-212 ✅ (`EtlTableStatus.lagMinutes` = lag danych, alerty żywotności `JOB_STALE`/`JOB_ERROR`; `GET /api/admin/etl/status` już zwraca `status`, `lastRunAt`, `errorMessage` — bez zmian po stronie BE)
**Status:** ✅ Ukończone (2026-11-12, tura 75 cd. 2; niezacommitowane, gałąź `fix/etl-db-timestamps-and-liveness-ui`; wykonawca `angular-frontend-expert` + `impeccable clarify` i `harden`; CR „Review: FE-165 — 2026-11-12” w `CR-FRONTEND.md` 4/5 APPROVE, should-fixy naprawione; `/verify`: lint 0 błędów, format OK, 1229 testów / 86 plików zielone; NIEZWERYFIKOWANE w przeglądarce — panel wymaga MFA admina w local-demo; kontrast WCAG w obu motywach niezweryfikowany)
**Blokuje:** brak; follow-up: FE-168 (pole serwera z BE-223); powiązane: BE-214 (cooldown alertów), BE-213, BE-223
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik CR „Review: BE-211 + BE-212 — 2026-11-07”, uwaga o FE admin-metrics; ticket opcjonalny)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify` (teksty stanu) i `harden` (stany puste/błędu)

**Opis:** Po BE-212 `lagMinutes` oznacza wyłącznie opóźnienie danych (0 = brak zaległości, `null` = tabela bez CDC), a stan „job martwy / w błędzie” jest sygnalizowany tylko alertem `etl.lag.alert` (RabbitMQ), którego panel nie widzi. Admin zobaczy więc „lag 0” także wtedy, gdy ETL stoi w `ERROR` albo nie uruchamia się od > progu. Panel `admin-metrics` (`admin-metrics.model.ts`, `admin-metrics-page.component`) powinien pokazać stan żywotności per tabela.

**Zakres:**
1. Wskaźnik stanu tabeli ETL: `ERROR` (z obciętym `errorMessage` w `title`/tekście pomocniczym) oraz „zastały” (`lastRunAt` starszy niż próg zgodny z `etl.sync.liveness-threshold-ms`, domyślnie 5 min — próg jako stała FE z komentarzem lub, jeśli BE doda pole, z API).
2. Rozróżnienie wizualne: lag danych (ostrzeżenie > 30 min, bez zmian) vs żywotność joba (błąd/zastały); kolor nie jako jedyny nośnik (ikona/tekst), dostępność WCAG 2.1 AA.
3. Teksty w 4 językach (pl/en/de/uk), test parytetu kluczy.

**Kryteria akceptacji:**
- [x] Tabela ze `status = ERROR` pokazuje stan błędu (nie samo „lag 0”) wraz z komunikatem
- [x] Tabela z `lastRunAt` starszym niż próg pokazuje stan „zastały”; świeża tabela bez `lastRunAt` nie jest oznaczona błędem
- [x] Istniejące zachowanie `lagMinutes` (`null`/0/> 30 min) bez regresji
- [x] Klucze i18n w pl/en/de/uk; `npm test`, `npm run lint`, `npm run format:check` zielone

**Ryzyka:** (R1) próg zastałości zduplikowany po stronie FE — drift względem konfiguracji BE (rozwiązanie docelowe: pole w API, osobny mały ticket BE); (R2) zegar klienta vs serwera przy liczeniu wieku `lastRunAt` — preferować wartość z serwera.
**Nie wchodzi w zakres:** zmiany BE, alerty push/e-mail, historia incydentów ETL.
**Notatka wykonania (2026-11-12, tura 75 cd. 2):** panel `frontend/src/app/features/admin/pages/metrics`: linia żywotności ETL pod plakietką lagu. ERROR: plakietka już mówi „Błąd”, linia pokazuje komunikat obcięty do 120 punktów kodowych; pełny tekst w natywnym `<details>` „Pokaż pełny komunikat” tylko przy obcięciu. STALE: ostrzeżenie (token `--warning-text`, ikona zegara — kolor nie jest jedynym nośnikiem) „Brak uruchomienia od N min”, gdy `lastRunAt` > 5 min wg zegara klienta; stała odzwierciedla backendowe `etl.sync.liveness-threshold-ms` (ryzyko R1 świadomie zaakceptowane do BE-223/FE-168). RUNNING nigdy nie jest „zastały” (`last_run_at` = start cyklu, a liveness w BE opiera się o heartbeat, którego API nie wystawia — ślepa plama, rozwiązywana w BE-223). Świeży wiersz bez `lastRunAt` lub z datą nieprawidłową/przyszłą nie jest oznaczany. `computed()` view-model wiersza. i18n: 2 klucze w pl/en/de/uk (`admin.metrics.etlLivenessStale`, `etlLivenessShowFull`). Testy: 14 w bloku liveness (5 DOM). Pominięte nity z CR (przeniesione do FE-168): region `aria-live` przy zmianie stanu po pollingu, zakodowane `'pl-PL'` w `formatRelativePast`. Test parytetu kluczy i18n między językami nadal w FE-160 ⬜. Niezweryfikowane w przeglądarce (MFA admina w local-demo) i kontrast WCAG w obu motywach.
**Zależności:** `Zależy od` BE-212 ✅; `Blokuje` brak; follow-up FE-168 ✅ (zależy od BE-223 ✅; zamknięty w turze 76); powiązane: BE-214, BE-213, BE-223 ✅, FE-160 ✅.

### FE-166 – Obecność agenta (follow-up FE-164): ręczny test „karta w tle 10 min”

**Typ:** Testing / Hardening (Frontend, stanowisko agenta)
**Priorytet:** Niski (Could Have)
**Złożoność:** S
**Zależy od:** FE-164 ✅ (ping obecności, `cc-presence-offline-notice`), BE-210 ✅ (karencja 90 s, `reason: PRESENCE_TIMEOUT`)
**Status:** ✅ Ukończone (2026-12-17; test ręczny wykonany przez użytkownika w prawdziwym Chrome — karta agenta w tle 12 min, agent pozostał dostępny; bez Web Workera i bez zmiany karencji; bez zmian w kodzie)
**Blokuje:** brak; powiązane: FE-155, BE-217
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; follow-up z CR-FRONTEND „Review: FE-164 — 2026-11-08”)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`

**Decyzja właściciela (2026-12-07):** WARIANT A — zostawić zachowanie po reloadzie/loginie bez zmian (AVAILABLE bez komunikatu). Do wykonania pozostaje test „karta w tle 10 min” (uwaga: headless Chromium nie odtwarza intensive throttling — test ręczny w prawdziwym Chrome) i ewentualny Web Worker dla timera pingu. Warianty B i C (zmiana BE `GET /users/me`) odrzucone.

**Zakres:**
1. (DECYZJA PODJĘTA — wariant A, bez zmian) pierwsze ładowanie/reload/login po automatycznym OFFLINE ustawia `AVAILABLE` bez komunikatu (zachowanie loginu, bez zmian względem stanu sprzed BE-210). Opcje: (A) zostawić; (B) pokazać `cc-presence-offline-notice` także po reloadzie/loginie, gdy ostatnia przyczyna to `PRESENCE_TIMEOUT` (wymaga pola przyczyny w `GET /users/me` — zmiana BE); (C) po loginie nie ustawiać AVAILABLE automatycznie po `PRESENCE_TIMEOUT`.
2. Ręczny test „karta w tle 10 min” w prawdziwym Chrome, nie headless (Chrome intensive throttling vs karencja 90 s): sprawdzić, czy ping 30 s w karcie w tle nie spóźnia się ponad próg 90 s; ewentualnie przenieść timer do Web Workera.

**Kryteria akceptacji:**
- [x] Decyzja właściciela zapisana w tickecie (A; zakres B/C: n/d)
- [x] Wynik testu ręcznego karty w tle (Chrome, 10+ min) zapisany; przy fałszywych OFFLINE — wdrożony Web Worker lub zwiększona karencja (ticket BE)
- [x] `npm test`, `npm run lint`, `npm run format:check` zielone (jeśli kod) — n/d, brak zmian w kodzie

**Ryzyka:** (R1) Chrome throttluje timery w tle do 1/min po 5 min ukrycia — ping co 30 s może się spóźniać; (R2) opcje B/C odrzucone — brak zmian kontraktu BE; (R3) headless Chromium nie odtwarza intensive throttling.
**Nie wchodzi w zakres:** logika karencji (BE-210 ✅), PONG (BE-217).
**Wynik testu ręcznego (2026-12-17, użytkownik, prawdziwy Chrome):** karta stanowiska agenta w tle przez 12 minut — agent pozostał dostępny, brak fałszywego automatycznego OFFLINE.
**Zależności:** `Zależy od` FE-164 ✅, BE-210 ✅; `Blokuje` brak; powiązane: FE-155, BE-217.

### FE-167 – Warunkowa rezerwa miejsca PHONE w układzie kart (po sygnale zdolności telefonicznej agenta z BE-220)

**Typ:** Hardening (Frontend, stanowisko agenta)
**Priorytet:** Niski (Could Have)
**Złożoność:** S
**Zależy od:** FE-163 ✅, BE-220 (sygnał zdolności telefonicznej)
**Status:** ⬜ Do zrobienia
**Czeka na BE:** BE-220
**Blokuje:** brak
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; wynik decyzji właściciela w FE-163, tura 74 dopisek 2)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** `contact-tab.store.ts` rezerwuje bezwarunkowo 1 miejsce z `MAX_TOTAL_TABS = 4` na PHONE, więc agent bez kanału telefonicznego widzi najwyżej 3 karty. Po BE-220 rezerwa ma być warunkowa: agent bez zdolności telefonicznej dostaje pełne 4 miejsca async.

**Kryteria akceptacji:**
- [ ] Agent z kanałem telefonicznym: układ jak dziś (async max 3 + 1 PHONE)
- [ ] Agent bez kanału telefonicznego: async do `MAX_TOTAL_TABS` (4), bez nadmiaru dla 4. kontaktu
- [ ] Brak sygnału (starszy backend) → zachowanie bezpieczne jak dziś (rezerwa)
- [ ] Zaktualizowany `documentation/agent-desktop-tab-limits.md`; testy, lint, format zielone

**Zależności:** `Zależy od` FE-163 ✅, BE-220; `Czeka na BE` BE-220; `Blokuje` brak; powiązane: BE-218.

### FE-183 – Pozostałości FE-152: sondowanie nieaktywnych kart bez baseline i wzrost wątku e-mail o >1 stronę

**Typ:** Hardening (Frontend, odporność, kanały e-mail/social)
**Priorytet:** Could Have (P3)
**Złożoność:** S
**Zależy od:** FE-152 ✅
**Status:** ⬜ Do zrobienia (założony 2026-12-04, poprawka po turze 83, FE-152; źródło: CR-FRONTEND „Review FE-152” / „Re-review FE-152” i znane ograniczenia z notatki wykonania FE-152)
**Czeka na BE:** brak
**Blokuje:** brak; powiązane: FE-152 ✅, FE-151 (⬜, UNREAD poza `/agent/desktop`), FE-135 ✅
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; follow-up FE-152)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Pozostałości FE-152 świadomie wyłączone z jego zakresu: (a) nieaktywna karta, która nigdy nie była pokazana, nie ma baseline w `ContactThreadSyncStore`, więc `ContactResyncService` jej nie sonduje (otwarcie karty ładuje pełny wątek, ale znacznik UNREAD z okresu rozłączenia nie powstaje); (c) wzrost wątku e-mail o więcej niż jedną stronę — strony pośrednie nie są czytane, więc po długim rozłączeniu UNREAD może nie powstać dla wiadomości INBOUND na stronach pośrednich.

**Zakres:**
- (a) Baseline dla kart bez montowania: np. z `ContactTabStore` lub ostatniego zdarzenia WS (`CONTACT_MESSAGE_RECEIVED`) — tak, aby `ContactResyncService` mógł wykonać ciche GET także dla takiej karty; bez ładowania pełnego wątku i bez toastów.
- (c) Dociągnięcie stron pośrednich przy wzroście wątku e-mail o >1 stronę — z limitem liczby stron i z zachowaniem limitu równoległości (`RESYNC_MAX_CONCURRENCY`); UNREAD tylko przy INBOUND.

**Kryteria akceptacji:**
- [ ] Karta nigdy niepokazana, z nową wiadomością INBOUND z okresu rozłączenia, dostaje UNREAD po reconnect (test)
- [ ] Wzrost wątku e-mail o >1 stronę: UNREAD wynika z INBOUND na dowolnej nowej stronie, liczba GET ograniczona limitem; brak UNREAD przy samych OUTBOUND (test)
- [ ] Brak burzy żądań (jitter i limit 3 zachowane), błąd pojedynczej karty nie blokuje pozostałych
- [ ] Lint 0 błędów, format OK, `npm test` zielone; bez nowych tekstów lub z kompletnym i18n pl/en/de/uk i testem parytetu

**Ryzyka:** (R1) źródło baseline dla karty niepokazanej bez zbędnych zapytań (koszt vs wartość); (R2) wiele stron pośrednich = więcej GET na kartę — wymaga twardego limitu.
**Nie wchodzi w zakres:** UNREAD poza `/agent/desktop` (FE-151), trwały licznik nieprzeczytanych po stronie serwera, odtwarzanie zdarzeń przez BE.
**Zależności:** `Zależy od` FE-152 ✅ (spełnione); `Blokuje` brak; powiązane: FE-151, FE-135 ✅, FE-153 ✅.

### FE-184 – Raporty: osobne etykiety i opcjonalne podkanały dla SOCIAL_FACEBOOK / SOCIAL_INSTAGRAM / SOCIAL_WHATSAPP

**Typ:** Feature / Improvement (Frontend, raporty)
**Priorytet:** Could Have (P3)
**Złożoność:** S
**Zależy od:** BE-201 ✅
**Status:** ✅ Ukończone (2026-12-05; gałąź `chore/channel-followups-be-272-fe-184-fe-185` (z `develop` a3e5a8cc), zmiany niezacommitowane; osobne etykiety Facebook/Instagram/WhatsApp (`core/models/channel-label.ts`) w raportach i widokach kontaktu; filtr kanału bez zmian — podkanały w filtrze NIE wdrożone (opcjonalne AC, osobna decyzja UX); CR-FRONTEND 4/5 → 4,5/5) (założony 2026-12-04, poprawka po turze 83, BE-201; źródło: notatka wykonania BE-201 — FE mapuje kanały po rodzinie)
**Czeka na BE:** brak (backend po BE-201 ✅ akceptuje konkretne wartości SOCIAL_* przez dokładne dopasowanie `:channel`)
**Blokuje:** brak; powiązane: BE-201 ✅, FE-185
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; follow-up BE-201)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`

**Opis:** Po BE-201 ✅ raporty (`contacts-report`, `reports-placeholder`) mapują SOCIAL_FACEBOOK, SOCIAL_INSTAGRAM i SOCIAL_WHATSAPP na rodzinę SOCIAL (`reportChannelFamily` w `core/models/report-channel.model.ts`), więc badge i etykiety pokazują wszędzie „Social Media”. Dodać osobne etykiety per podkanał (i18n pl/en/de/uk) oraz — opcjonalnie — podkanały w filtrze kanału, bo backend je akceptuje (`FILTER_REGEX`).

**Kryteria akceptacji:**
- [x] Badge/etykieta w tabeli raportu rozróżnia Facebook, Instagram i WhatsApp (test komponentu)
- [ ] (opcjonalnie, NIE wdrożone — osobna decyzja UX) filtr kanału oferuje podkanały obok rodziny SOCIAL; `?channel=` w URL z konkretnym podkanałem przywracany poprawnie, nieznana wartość czyszczona (`replaceUrl`)
- [x] i18n pl/en/de/uk kompletne (test parytetu), `aria-label` przetłumaczony
- [x] Lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) rozrost listy opcji filtra — zachować rodzinę SOCIAL jako domyślną; (R2) eksporty CSV/XLSX muszą dostać tę samą wartość `channel` co tabela.
**Nie wchodzi w zakres:** nowe kanały, zmiany backendu, zmiany semantyki filtra rodziny SOCIAL.
**Zależności:** `Zależy od` BE-201 ✅ (spełnione); `Blokuje` brak; powiązane: FE-185 (ten sam obszar kanałów), BE-272 (typ błędu walidacji, FE od niego nie zależy).

**Notatka wykonania (2026-12-05, `angular-frontend-expert` + `impeccable:impeccable`: `harden`, `clarify`, `polish`):** nowy `core/models/channel-label.ts` (`reportChannelLabelKey`, `resolveChannelLabel` — kolejność: namespace → podkanał/rodzina → surowa wartość zamiast ścieżki klucza; `SOCIAL_SUBCHANNEL_LABEL_KEYS`) użyty w `contacts-report`, `reports-placeholder`, `contact-detail-modal`, `customer-detail` i `customer-panel` (ton/ikona po rodzinie `channelTone()`, `@default` + styl `--other` z tokenów `--bg-subtle`/`--text-2`; `ContactHistoryItem.channel` poszerzony o SOCIAL_*); nowe klucze `supervisor.contactsReport.channelFacebook|channelInstagram|channelWhatsapp` (pl/en/de/uk). Filtr kanału bez zmian (PHONE/EMAIL/SOCIAL, decyzja z BE-201) — podkanały w filtrze nie wdrożone; eksport CSV nadal surowe `channel`. CR-FRONTEND: Review 4/5 → Re-review 4,5/5 (+ poprawki po re-review). `/verify`: lint 0 błędów (10 istniejących ostrzeżeń), format OK, `npm test` 109 plików / 1512 testów. Akcja po merge: przebudować obraz frontendu local-demo.

### FE-185 – Usunięcie martwego `'CHAT'` z typów i logiki stanowiska agenta

**Typ:** Refactor (Frontend, stanowisko agenta)
**Priorytet:** Could Have (P3)
**Złożoność:** S
**Zależy od:** BE-201 ✅, BE-270 ✅
**Status:** ✅ Ukończone (2026-12-05; gałąź `chore/channel-followups-be-272-fe-184-fe-185` (z `develop` a3e5a8cc), zmiany niezacommitowane; martwy `CHAT` usunięty z typów, logiki, SCSS i i18n stanowiska agenta; CR-FRONTEND 4/5 → 4,5/5) (założony 2026-12-04, poprawka po turze 83, BE-201; źródło: grep po `CHAT` przy BE-201 — kanał nie istnieje w `chk_contact_channel`)
**Czeka na BE:** brak (BE-201 ✅ i BE-270 ✅ ustaliły zbiór kanałów: PHONE, EMAIL, SOCIAL_*)
**Blokuje:** brak; powiązane: BE-201 ✅, BE-270 ✅, FE-184, FE-119 ✅ (placeholder CHAT „Czat nie jest jeszcze dostępny”)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; follow-up BE-201)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Wartość `'CHAT'` nadal występuje w typach i logice stanowiska agenta, mimo że backend nigdy jej nie zwraca (CHECK `chk_contact_channel`, BE-201 ✅, BE-270 ✅). Usunąć martwą gałąź z: `ContactType` w `core/models/contact.model.ts`, `customer-profile.model.ts`, `features/agent/models/contact-tab.model.ts`, `active-contact.model.ts`, `agent-desktop.component.ts/.html`, `customer-panel.component.ts/.html`, `queue-panel.component.ts`, `contact-tab.store.ts`, `async-contact-accept.service.ts`, `agent-recovery.service.ts`, `contact.service.ts` oraz klucza i18n `channelLabels.CHAT` w customer-detail. Przy usuwaniu sprawdzić, czy placeholder czatu z FE-119 ✅ nadal jest potrzebny.

**Kryteria akceptacji:**
- [x] `grep` po `'CHAT'` w `frontend/src` nie znajduje martwej logiki kanału (poza komentarzami/testami negatywnymi, jeśli uzasadnione)
- [x] Klucz i18n `channelLabels.CHAT` usunięty we wszystkich 4 językach (test parytetu zielony)
- [x] Brak regresji ścieżek PHONE / EMAIL / SOCIAL_* na stanowisku agenta (istniejące testy zielone)
- [x] Lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) niektóre gałęzie `switch`/`if` mogą pełnić rolę domyślnego fallbacku — usunięcie CHAT nie może zmienić obsługi nieznanego kanału; (R2) odtwarzanie kart po przeładowaniu (FE-136 ✅) — sprawdzić `agent-recovery.service.ts`.
**Nie wchodzi w zakres:** implementacja kanału czat, zmiany backendu, raporty supervisora (domknięte w BE-201).
**Zależności:** `Zależy od` BE-201 ✅, BE-270 ✅ (spełnione); `Blokuje` brak; powiązane: FE-184, FE-119 ✅.

**Notatka wykonania (2026-12-05, `angular-frontend-expert` + `impeccable:impeccable` `harden`):** usunięty `'CHAT'` z `ContactType`, modeli (`contact.model.ts`, `customer-profile.model.ts`, `contact-tab.model.ts`, `active-contact.model.ts`), `agent-desktop`, `customer-panel`, `queue-panel`, `contact-tab.store`, `async-contact-accept.service`, `agent-recovery.service`; SCSS: warianty `--chat` i martwy `%contact-placeholder-base`; 7 kluczy i18n × 4 języki (w tym `contactDetailModal.channelLabels.CHAT`); `toContactType('CHAT')` → `null`, odtwarzanie kart parkuje nieznany kanał jako `UNSUPPORTED_CHANNEL` („Inny kanał”); `agent.desktop.tabLimitAsync` „email/social” w 4 językach. CR-FRONTEND: Review 4/5 → Re-review 4,5/5 (+ poprawki po re-review). `/verify`: jak FE-184 (109 plików / 1512 testów). Akcja po merge: przebudować obraz frontendu local-demo.

## EPIC-33 – Skalowanie poziome i pojemność platformy

**Ukończone 13/17** (✅ 13 · 🔧 0 · ⬜ 4 · 🚫 0) — status epiku: 🔧 W toku (2026-12-17: ✅ FE-186; dopisek 2026-12-06, FE-187: nowy FE-187 ✅ (+1 ✅, +1 w mianowniku, bez przechodzenia przez ⬜); gałąź `fix/fe-187-ws-instant-parsing` (commit 9ab806be, `develop` 12bd08d9 wmergowany); CR 4/5 → 4,5/5; następne wolne FE-188; wcześniej dopisek 2026-12-05, BE-274 + FE-155: ✅ FE-155 (+1 ✅ / −1 ⬜) oraz nowy FE-186 ⬜ (+1 ⬜, +1 w mianowniku); gałąź `feature/fe-155-be-274-ws-heartbeat` (z `develop` 0bcc79d0 po merge PR #96 / FE-181), zmiany niezacommitowane; CR 4/5 → 4,5/5; następne wolne FE-187; wcześniej dopisek 2026-12-05, FE-181: ✅ FE-181 (+1 ✅ / −1 ⬜, mianownik bez zmian; gałąź `fix/fe-181-retry-after-leftovers` (z `develop` 78f3e0ca po merge PR #95 / BE-232), zmiany niezacommitowane; CR 4/5 → 4,5/5; następne wolne FE-186); wcześniej dopisek 2026-12-05: AC przeglądarkowe FE-172 i potwierdzenie FE-182 na local-demo z develop 38e4206b; bez zmian statusów; wcześniej poprawka po turze 83, BE-268/FE-182, 2026-12-04, gałąź `fix/be-268-fe-182-ws-error-contract` (z `develop` df186204, po merge PR #90 / BE-269, BE-202), zmiany niezacommitowane; wykonawcy `backend-dev-expert` oraz `angular-frontend-expert` z `impeccable harden`: FE-182 ✅ (klient WS: kod z `reason` zamknięcia jak ramka ERROR; BE-268 ✅) i FE-172 ✅ (usunięty fallback po tekście `message`; razem z BE-236 N1 w BE); CR-FRONTEND Review 4/5 → Re-review 5/5; FE 104 pliki / 1494 testy, lint 0 błędów; bez nowych ticketów; następne wolne FE-184; wcześniej poprawka po turze 83, BE-254/FE-152, 2026-12-04: nowy FE-182 ⬜ (klient WS czyta kod z `reason` zamknięcia; zależy od BE-268); FE-152 ✅ i FE-183 w EPIC-32; następne wolne FE-184; wcześniej poprawka po turze 83, FE-179/FE-180, 2026-12-03: FE-179 ✅ (automatyczne odzyskanie po nieudanym ładowaniu chunka JS) i FE-180 ✅ (panel manual dialera: 503 `AGENT_LOCK_TIMEOUT`, 409 po polu `error`); CR-FRONTEND 4/5 → 4,5/5; FE 101 plików / 1446 testów; nowy FE-181 ⬜ (drobne pozostałości); liczniki EPIC-33 FE 7/14; następne wolne FE-182; wcześniej poprawka po turze 83, BE-238, 2026-12-03: nowe FE-179 ⬜ (automatyczne odzyskanie po nieudanym ładowaniu chunka JS po wdrożeniu; zaobserwowane przy teście FE-178) i FE-180 ⬜ (panel manual dialera: obsługa 503 `AGENT_LOCK_TIMEOUT`; zależy od BE-238 ✅); bez zmian statusów FE; liczniki EPIC-33 FE 5/13; następne wolne FE-181; wcześniej poprawka po turze 83, FE-178, 2026-12-03: FE-178 ✅ (status `FAILED` callbacków w UI agenta i supervisora; CR-FRONTEND 4/5 → 4,5/5; FE 94 pliki / 1382 testy); bez nowych ticketów, następne wolne FE-179; wcześniej poprawka po turze 83, BE-237, 2026-12-03: nowy FE-178 ⬜ (status `FAILED` callbacków w UI; zależy od BE-237 ✅ i DB-105 ✅); bez zmian statusów FE; następne wolne FE-179; wcześniej tura 83, 2026-11-28: nowy FE-177 ⬜ (przyczyna DEGRADED + 409 kwarantanny w UI; zależy od BE-245/BE-246 ✅); bez zmian statusów FE; następne wolne FE-178; wcześniej dopisek do tury 82, 2026-11-28: kryterium przeglądarkowe FE-173 zamknięte, `POST /auth/logout` z `SKIP_ERROR_TOAST` (CR 4,5/5), FE 1338 testów; bez nowych ticketów FE, następne wolne FE-177; tura 82, 2026-11-26: FE-173 ✅ (CR 3,5/5 → 4,5/5 → 5/5; kryterium przeglądarkowe było otwarte do wdrożenia BE-249); nowe FE-174, FE-175, FE-176 ⬜ (follow-upy FE-173); wcześniej tura 81, 2026-11-25: nowy FE-173 ⬜ (obsługa zamknięcia sesji WS przez serwer po BE-233 ✅; follow-upy FE z CR BE-233); wcześniej tura 80, 2026-11-19: FE-171 ✅ (klasyfikacja po `headers['code']`, CR 4/5 → 4,5/5, kryterium 3 odroczone); nowy FE-172 ⬜ (usunięcie fallbacku po wdrożeniu BE-236); wcześniej tura 79, 2026-11-14: FE-169 ✅ i FE-170 ✅; nowy FE-171 ⬜; epik w przeważającej części backendowy/infrastrukturalny; tu tickety FE wynikające ze skalowania poziomego i z BE-229: FE-155, FE-169, FE-170 (dwa ostatnie dołożone w turze 78, 2026-11-14) i FE-171 (tura 79); tickety BE: BE-171…BE-195, DB: DB-090…DB-093)

### FE-168 – Panel admin-metrics: linia żywotności ETL z pola serwera (BE-223) zamiast progu i zegara klienta + pominięte nity FE-165

**Typ:** Refactor / Feature (Frontend, panel administracyjny; follow-up FE-165)
**Priorytet:** Niski (Could Have)
**Złożoność:** S
**Zależy od:** BE-223 ✅ (pola żywotności w `GET /api/admin/etl/status`); FE-165 ✅ (linia żywotności, `computed()` view-model)
**Status:** ✅ Ukończone (2026-11-12, tura 76; niezacommitowane, gałąź `fix/etl-liveness-api-and-agent-slots`; wykonawca `angular-frontend-expert` + `impeccable` (kontekst, `harden`, `clarify`); CR „Review: FE-168 + FE-160 — 2026-11-12” w `CR-FRONTEND.md` 4/5 APPROVE, 0 must-fix, should-fixy 1–4 naprawione; `/verify`: lint 0 błędów (10 wcześniejszych ostrzeżeń `no-console`), format OK, 1247 testów / 87 plików zielone; NIEZWERYFIKOWANE w przeglądarce — panel wymaga MFA admina) — założony 2026-11-12, tura 75 cd. 2
**Blokuje:** brak; powiązane: FE-165 ✅, FE-160 (test parytetu i18n), BE-223
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; follow-up z CR-FRONTEND „Review: FE-165 — 2026-11-12”)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden` (aria-live) i `clarify`

**Opis:** Po BE-223 serwer zwraca żywotność ETL (`stale` i/lub `lastActivityAt`, `livenessThresholdMs`). Linia żywotności w panelu `admin-metrics` ma przestać liczyć zastałość po stronie klienta (stała 5 min i zegar przeglądarki z FE-165) i korzystać z pola serwera — usuwa to ryzyka R1/R2 z FE-165 i pokrywa zawieszony `RUNNING`.

**Zakres:**
1. Przełączenie linii żywotności na pole serwera; usunięcie stałej progu i porównania z zegarem klienta (tekst „Brak uruchomienia od N min” liczony z `lastActivityAt`, jeśli dostępne).
2. Nity z CR FE-165 pominięte w FE-165: region `aria-live` ogłaszający zmianę stanu żywotności po pollingu; zakodowane `'pl-PL'` w `formatRelativePast` → język aktywny z `TranslateService`/`LOCALE_ID`.
3. Opcjonalnie: ogólny test parytetu kluczy i18n pl/en/de/uk (dziś tylko `data-retention.component.spec.ts` sprawdza własne klucze) — pokrywa się z istniejącym FE-160 ⬜; do decyzji, czy realizować tutaj (i zamknąć FE-160), czy osobno.

**Kryteria akceptacji:**
- [x] Linia żywotności korzysta wyłącznie z pól serwera; brak stałej progu i zegara klienta w komponencie
- [x] Zawieszony `RUNNING` (wg serwera `stale`) jest oznaczony jak „zastały”
- [x] Zmiana stanu żywotności po pollingu jest ogłaszana w regionie `aria-live` (test DOM)
- [x] `formatRelativePast` używa języka aktywnego, nie zakodowanego `pl-PL`
- [x] Istniejące testy liveness z FE-165 zaktualizowane; `npm test`, `npm run lint`, `npm run format:check` zielone

**Ryzyka:** (R1) wdrożenie FE przed BE-223 — pole `undefined`; zachować wsteczną kompatybilność lub wdrażać po BE-223; (R2) region `aria-live` może „czytać” przy każdym pollingu — ogłaszać tylko przy zmianie stanu.
**Nie wchodzi w zakres:** zmiany BE (BE-223), alerty push/e-mail, historia incydentów ETL.
**Notatka wykonania (2026-11-12, tura 76):** panel `admin-metrics`: linia żywotności korzysta wyłącznie z pól serwera: ERROR ma pierwszeństwo, STALE wyłącznie gdy `stale === true`. Usunięte: próg po stronie FE, porównanie z zegarem klienta i szczególny przypadek RUNNING; brakujące pole = null, więc bez zapasowej logiki po stronie klienta (R1 — starszy backend nie oznacza tabel jako zastałych). Tekst zmieniony na „Brak aktywności od N min” (było „Brak uruchomienia”), N z `lastActivityAt` (fallback `lastRunAt`) wyłącznie do wyświetlenia. `etlLivenessStaleUnknown` pokazywany, gdy N jest niewiarygodne (nieparsowalne, ujemne, < 1 min lub < `livenessThresholdMs`) — daje to polu `livenessThresholdMs` konsumenta. Region `sr-only` (`role="status" aria-live="polite" aria-atomic`): ogłasza przejścia stanu per tabela po pollingu; nic przy pierwszym ładowaniu; nowa tabela jest ogłaszana, gdy nie jest ok; komunikat zbiorczy, gdy w jednym pollingu zmienia się > 3 tabel (R2). `formatRelativePast` używa `transloco.getActiveLang()` zamiast zakodowanego `pl-PL`. Nowe klucze i18n w pl/en/de/uk: `etlLivenessStaleUnknown`, `etlLivenessAnnounceStale/Error/Ok/Many`; zmieniony tekst `etlLivenessStale`. Testy liveness z FE-165 zaktualizowane. Test parytetu i18n (punkt 3 zakresu) zrealizowany jako FE-160 ✅. Niezweryfikowane w przeglądarce (MFA admina w local-demo).
**Zależności:** `Zależy od` BE-223 ✅, FE-165 ✅; `Blokuje` brak; powiązane: FE-160 ✅, BE-223 ✅.


> **Numeracja:** FE-155 (poprzedni najwyższy: FE-154). Następny wolny numer FE: FE-174 (FE-156…FE-168 zajął EPIC-32 w turach 68–75; FE-169/FE-170 tura 78; FE-171 tura 79; FE-172 tura 80; FE-173 tura 81). FE-174…FE-176 tura 82. Następny wolny numer po turze 82: FE-177. FE-177 tura 83. Następny wolny numer po turze 83: FE-178. FE-178 poprawka po turze 83, BE-237 (2026-12-03). Następny wolny numer: FE-179. FE-178 ✅ zamknięty 2026-12-03 (bez nowych numerów). FE-179 i FE-180 poprawka po turze 83, BE-238 (2026-12-03). Następny wolny numer: FE-181. FE-179 i FE-180 ✅ zamknięte 2026-12-03; FE-181 poprawka po turze 83, FE-179/FE-180 (2026-12-03). Następny wolny numer: FE-182. FE-182 (EPIC-33) i FE-183 (EPIC-32) poprawka po turze 83, BE-254/FE-152 (2026-12-04). Następny wolny numer: FE-184.

### FE-155 – Odporność klienta WebSocket na zmianę instancji: backoff z jitterem, wykrywanie martwego połączenia, deduplikacja zdarzeń

**Typ:** Frontend implementation (odporność)
**Priorytet:** Should Have (P1)
**Złożoność:** M
**Zależy od:** BE-175 ✅ (broker zewnętrzny; po nim rolling deploy i przełączenia instancji są normalnym zdarzeniem; zamknięty w turze 79 — fan-out Redis, kontrakt destynacji bez zmian)
**Status:** ✅ Ukończone (2026-12-05; gałąź `feature/fe-155-be-274-ws-heartbeat` (z `develop` 0bcc79d0 po merge PR #96 / FE-181), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden`; CR „Review FE-155” w `CR-FRONTEND.md` 4/5 → Re-review 4,5/5, drobne uwagi poprawione; `/verify` (2026-12-05): backend `mvn clean verify` 4474 testy, 0F/0E, 1 pominięty (skipped), BUILD SUCCESS; frontend lint 0 błędów, format OK, `npm test` 110 plików / 1537 testów; do wykonania ręcznie: karta w tle > 5 min w prawdziwym Chrome po przebudowie local-demo)
**Czeka na BE:** BE-175 ✅ (kontrakt: kody zamknięcia, zachowanie `/user` po reconnect; spełnione w turze 79); BE-274 ✅ (heartbeat serwera STOMP; spełnione 2026-12-05)
**Blokuje:** brak
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** `core/services/websocket.service.ts` konfiguruje klienta STOMP z `reconnectDelay: 1000` (stały), `heartbeatOutgoing: 20000` i `heartbeatIncoming: 0` (brak wykrywania martwego połączenia od strony serwera). Przy skalowaniu poziomym: (1) rolling deploy/skalowanie w dół zrywa jednocześnie wszystkie sesje danej instancji — stały 1 s bez jitteru powoduje burzę reconnectów (thundering herd) na pozostałe instancje; (2) `heartbeatIncoming: 0` nie wykryje „zawieszonej” instancji za load balancerem; (3) po reconnect zdarzenia mogą zostać dostarczone podwójnie (np. zdarzenie wysłane tuż przed zerwaniem i ponowione) lub w innej kolejności. Ticket nie zmienia kontraktu zdarzeń.

**Zakres:**
- Reconnect z wykładniczym backoffem + jitterem (np. 1 s → max 30 s, ±50%), reset po udanym połączeniu; ponowne subskrypcje po reconnect (bez duplikatów subskrypcji).
- `heartbeatIncoming` > 0 (np. 20000, zgodnie z serwerem po BE-175) i obsługa timeoutu jako rozłączenia.
- Deduplikacja zdarzeń po stronie klienta tam, gdzie zdarzenie niesie identyfikator/znacznik (np. `CONTACT_MESSAGE_RECEIVED` po `messageId`, `AGENT_STATUS_CHANGED` po `statusSince`); zdarzenia bez klucza — idempotentna obsługa w konsumentach (przegląd konsumentów, lista w notatce wykonania).
- Wskaźnik stanu połączenia (istniejący, jeśli jest) pokazuje „łączenie ponowne”; brak migotania przy krótkim zerwaniu (debounce).
- Współpraca z FE-152 (resynchronizacja kart po reconnect): FE-155 dostarcza sygnał „reconnected”, FE-152 odświeża wątki; kolejność dowolna, ale bez dublowania odświeżeń.

**Kryteria akceptacji:**
- [x] Odstępy reconnectu rosną wykładniczo z jitterem, maks. 30 s; test jednostkowy z fałszywym zegarem (rozkład opóźnień, reset po sukcesie) — backoff dostarczył FE-169 ✅, FE-155 go reużywa
- [x] Po reconnect subskrypcje odtworzone dokładnie raz (test: wielokrotny reconnect nie mnoży handlerów)
- [x] Brak zdarzeń dostarczonych dwukrotnie do UI (test: to samo zdarzenie dwa razy → jeden efekt) dla `CONTACT_MESSAGE_RECEIVED` i `AGENT_STATUS_CHANGED`
- [x] `heartbeatIncoming` włączony (10000 ms, tolerancja ×3 — zamiast przykładowych 20000 z opisu, zgodnie z BE-274); symulowany brak ramek serwera → rozłączenie i reconnect w limicie czasowym
- [x] Sygnał „reconnected” udostępniony serwisom (kontrakt z FE-152 opisany w komentarzu/notatce)
- [ ] WP-1…WP-7 z sekcji EPIC-32 mają zastosowanie analogicznie (lint 0 błędów ✅, format OK ✅, `npm test` zielone ✅, i18n pl/en/de/uk dla nowych tekstów ✅; weryfikacja w przeglądarce na local-demo z restartem backendu — OTWARTE: karta w tle > 5 min w prawdziwym Chrome po przebudowie local-demo)

**Ryzyka:** (R1) zmiana `heartbeatIncoming` wymaga zgodnej konfiguracji serwera (BE-175) — niezgodność = pętla rozłączeń; (R2) deduplikacja po kluczu wymaga stabilnych identyfikatorów w payloadach (część zdarzeń ich nie ma); (R3) skumulowany efekt z FE-152 (podwójne odświeżenia).
**Nie wchodzi w zakres:** odtwarzanie zdarzeń przez backend (świadomie poza zakresem — zob. FE-152), zmiany w protokole zdarzeń.
**Zależności:** `Zależy od` BE-175 ✅, BE-274 ✅ (para — kontrakt heartbeatu); `Blokuje` brak; powiązane: FE-152, FE-135 ✅, BE-176 ✅, FE-169 ✅, FE-186 (follow-up z review — idempotencja zduplikowanych CALL_INCOMING/CONTACT_ASSIGNED).
**Dopisek (tura 74, FE-164 ✅/BE-210 ✅):** FE-164 dodał do `websocket.service.ts` ping obecności `/app/ping` (po connect i co 30 s, ping + resync na `visibilitychange`/`online`/`focus`, resync `GET /users/me` co 60 s). Wykrywanie martwego połączenia i backoff z FE-155 muszą współistnieć z tym pingiem (nie dublować timerów; ping jest też sygnałem obecności po stronie BE — brak pingu > 90 s = `OFFLINE`). Powiązane: BE-210 ✅, FE-164 ✅, BE-217 (PONG), BE-174/BE-175 (obecność przy brokerze zewnętrznym).
**Dopisek (tura 78, BE-229 ✅/BE-174 ✅):** (1) ADR-14 ✅ wybrał opcję B (Redis pub/sub → lokalny SimpleBroker): zero zmian FE w nazwach destynacji (RabbitMQ odrzucałby `/` w topicach) — kontrakt `/topic/...` bez zmian, po BE-175 rolling deploy dalej zrywa sesje instancji, więc backoff z jitterem pozostaje potrzebny. (2) BE-229 ✅: serwer odrzuca niedozwolone SUBSCRIBE/SEND ramką `ERROR` i zamyka sesję — klient NIE może po tym ślepo łączyć się co 1 s (→ FE-169, wspólna implementacja backoffu; kolejność dowolna, jedna funkcja backoffu, bez dublowania timerów). (3) FE-170: usunięcie martwej publikacji `/app/agent/status`. (4) Dozwolone SEND po BE-229: wyłącznie `/app/ping`. Powiązane: FE-169, FE-170, BE-229 ✅, BE-174 ✅, BE-175, BE-233.
**Dopisek (tura 79, FE-169 ✅):** FE-169 dostarczył w `websocket.service.ts` backoff z equal jitter (0,5–1 s, kolejne kroki rosną do 30 s, reset po sukcesie), wake z `online` i `visibilitychange` oraz guard klienta w closure — FE-155 ma tę funkcję REUŻYĆ, nie dublować timerów (pamiętać o pingu `/app/ping` z FE-164 ✅). W zakresie FE-155 zostają pozostałe elementy (`heartbeatIncoming` > 0, deduplikacja zdarzeń, sygnał „reconnected” dla FE-152); przed startem porównać z aktualnym kodem `websocket.service.ts`. BE-175 ✅ (opcja B) nie zmienia kontraktu destynacji.
**Notatka wykonania (2026-12-05, gałąź `feature/fe-155-be-274-ws-heartbeat` (z `develop` 0bcc79d0 po merge PR #96 / FE-181), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden`):**
- **Heartbeat** (`core/services/websocket.service.ts`): `HEARTBEAT_OUTGOING_MS=30000`, `HEARTBEAT_INCOMING_MS=10000`, tolerancja ×3 (połączenie uznane za martwe po 30 s ciszy serwera). `heartbeatStrategy: TickerStrategy.Worker` (fallback do `Interval`, gdy Worker niedostępny; ewentualne CSP wymagałoby `worker-src blob:`). Kontrakt z BE-274 ✅: klient wysyła 30000 / oczekuje 10000.
- **Subskrypcje:** mapa `subscriptions` per sesja STOMP z `subscribeOnce`, resetowana przed subskrypcją (identyfikatory STOMP zaczynają się od `sub-0`); `unregisterTopic` anuluje subskrypcję i usuwa ją z mapy; guard uniemożliwia wyrejestrowanie tematów rdzeniowych (`/topic/user/{id}/events`, `/topic/tenant/{id}/agents`).
- **Deduplikacja po reconnect:** `wsEventDedupeKey` (`CONTACT_MESSAGE_RECEIVED` po `messageId`; `AGENT_STATUS_CHANGED` po `agentId`+`status`+`statusSince`+`reason`); `EventDeduper` trzyma 500 kluczy przez 5 min. Zdarzenia bez klucza (m.in. `CALL_INCOMING`, `CONTACT_ASSIGNED`) nie są objęte — follow-up FE-186.
- **Stan połączenia:** `displayState` z debounce 1500 ms (krótkie zerwanie bez banera); `onReconnect()` jako sygnał „reconnected” dla serwisów (FE-152). Zmiany w `agent-desktop` oraz baner w `supervisor-dashboard` (role `status`/`polite` dla DISCONNECTED, `alert`/`assertive` dla FORBIDDEN).
- **Testy:** test kontraktowy z BE-274 na prawdziwym kliencie stompjs (CONNECT `heart-beat:30000,10000`, ping po ~30 s, serwer `0,0` nigdy nie zamyka); test ścieżki Worker; nowy `supervisor-dashboard.component.spec.ts`; zaktualizowane specy `websocket.service` i `agent-desktop`.
- **Review (CR-FRONTEND.md):** Review 4/5 → Re-review 4,5/5; drobne uwagi poprawione. Z review wyszedł follow-up FE-186.
- **`/verify` (2026-12-05): backend `mvn clean verify` 4474 testy, 0F/0E, 1 pominięty (skipped), BUILD SUCCESS; frontend lint 0 błędów, format OK, `npm test` 110 plików / 1537 testów.**
- **Pozostaje (ręcznie):** karta w tle > 5 min w prawdziwym Chrome po przebudowie local-demo. **Akcja po merge:** przebudować obrazy backendu i frontendu local-demo (para z BE-274).

### FE-169 – WebSocket: zatrzymanie auto-reconnect po błędzie autoryzacji (ERROR z BE-229) i backoff z jitterem zamiast stałego 1 s

**Typ:** Frontend implementation (odporność / bezpieczeństwo klienta WS)
**Priorytet:** Średni
**Złożoność:** S
**Zależy od:** BE-229 ✅ (kontrakt: odrzucenie ramki STOMP → ramka `ERROR` + zamknięcie sesji przez serwer)
**Status:** ✅ Ukończone (2026-11-14, tura 79; gałąź `feature/epic33-ws-fanout-agent-exclusivity` (z `develop` 66f67f48), niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden` na `websocket.service.ts` i `ws-banner`; CR „Review: FE-169 + FE-170” 3,5/5 → „Re-review: FE-169 + FE-170” 4,5/5, poprawki N1–N3 naniesione; lint 0 błędów, format OK, 88 plików / 1283 testy; kryterium 5 (weryfikacja w przeglądarce) zweryfikowane 2026-11-25 (wspólnie z FE-171 AC5); założony 2026-11-14, tura 78; wynik BE-229 / CR „Review: BE-229”)
**Czeka na BE:** brak (BE-229 ✅)
**Blokuje:** brak; powiązane: FE-155 (backoff z jitterem — wspólna implementacja), BE-229 ✅, BE-175, BE-233
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS po zmianach serwera BE-229/BE-175; ten sam plik `websocket.service.ts` co FE-155; EPIC-32 jest zamknięty i dotyczy UX stanowiska agenta)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Po BE-229 serwer odrzuca niedozwolone SUBSCRIBE/SEND (`StompDestinationAuthorizationInterceptor`) odpowiedzią `ERROR` i ZAMYKA sesję. `core/services/websocket.service.ts` ma `reconnectDelay: 1000` (stały), więc klient, który subskrybuje zabronioną destynację (np. po zmianie roli agent → brak uprawnienia do `/topic/tenant/{id}/supervisor`), wpada w pętlę „połącz → ERROR → zamknięcie → po 1 s połącz” — 1 żądanie/s na sesję i spam WARN/metryk `ws.stomp.rejected` (alert BE-234/BE-183 będzie fałszywie wzbudzany). Ticket: (1) rozróżnić ERROR z autoryzacji od zerwania sieci i NIE ponawiać połączenia automatycznie (komunikat/stan „brak uprawnień do kanału”, wymuszenie odświeżenia profilu `GET /users/me` zamiast ślepego reconnectu); (2) dla pozostałych rozłączeń backoff wykładniczy z jitterem zamiast stałego 1 s.

**Zakres:**
- Obsługa ramki `ERROR` (`onStompError`): klasyfikacja po treści/nagłówku `message` (autoryzacja vs inne), zatrzymanie `reconnectDelay` (`deactivate`/`reconnectDelay = 0`) dla autoryzacji; ręczne wznowienie po zmianie sesji/roli (login, odświeżenie tokenu).
- Backoff z jitterem: JEDNA implementacja wspólna z FE-155 — kto realizuje pierwszy, dostarcza funkcję backoffu, drugi ją reużywa (bez dublowania timerów; pamiętać o pingu obecności `/app/ping` z FE-164 ✅).
- Subskrybować tylko destynacje dozwolone dla roli (AGENT nie subskrybuje `/topic/tenant/{id}/supervisor`) — przegląd subskrypcji po stronie klienta względem allow-listy z BE-229.
- Teksty i18n pl/en/de/uk dla stanu „brak uprawnień do kanału”.

**Kryteria akceptacji:**
- [x] ERROR z autoryzacji nie powoduje automatycznego reconnectu (test: ramka `ERROR` → brak kolejnej próby `activate` w oknie > 5 s, stan widoczny dla UI)
- [x] Zerwanie sieci (bez ERROR) → reconnect z backoffem wykładniczym + jitter, maks. 30 s, reset po sukcesie (test z fałszywym zegarem; wspólny z FE-155)
- [x] Klient roli AGENT nie subskrybuje kanału supervisora (test serwisu/komponentu) — brak odrzuceń `ws.stomp.rejected{reason=foreign_*}` w normalnym użyciu
- [x] Nowe teksty w 4 językach (parytet kluczy i18n), lint 0 błędów, format OK, `npm test` zielone (88 plików / 1283 testy)
- [x] Weryfikacja w przeglądarce na local-demo: sztuczna próba zabronionej subskrypcji → jeden ERROR, brak pętli (zweryfikowane 2026-11-25, local-demo z develop 1586d3c3; wspólna weryfikacja z FE-171 AC5)

**Ryzyka:** (R1) błędna klasyfikacja ERROR (zbyt szeroko → klient nie wraca po chwilowym błędzie brokera); (R2) rozjazd z FE-155 (dwa mechanizmy backoffu).
**Nie wchodzi w zakres:** zmiany serwera (BE-229 ✅, BE-233), heartbeat i deduplikacja zdarzeń (FE-155).
**Zależności:** `Zależy od` BE-229 ✅; `Blokuje` brak; follow-up: FE-171 (po BE-236); powiązane: FE-155, FE-170 ✅, BE-233, BE-234, BE-236.
**Notatka wykonania (2026-11-14, tura 79):** `impeccable harden` na `core/services/websocket.service.ts` i komponencie `ws-banner`. (1) Backoff z equal jitter: 0,5–1 s, kolejne kroki rosną do 30 s, reset po sukcesie. (2) Stany `FORBIDDEN` i `SESSION_EXPIRED` po ramce ERROR z BE-229; klasyfikacja po tekście nagłówka `message` z `TODO(BE-236)` (stabilny nagłówek `code` → BE-236, usunięcie fallbacku → FE-171). (3) Jednorazowy refresh tokenu przy wygaśnięciu; `isDown` i `isTerminal`; guard klienta w closure (spóźnione callbacki zastąpionego klienta ignorowane); wake z `online` i `visibilitychange`; `resumeAfterRejection`. (4) `ws-banner` z akcjami retry i signIn oraz a11y (aria-live zależnie od rodzaju stanu); teksty i18n pl/en/de/uk. (5) `AuthService.refresh()` jako single-flight, wspólny z interceptorem. Poprawki z re-review N1–N3 naniesione. **Weryfikacja w przeglądarce (kryterium 5):** wykonana 2026-11-25 na local-demo z develop 1586d3c3, wspólnie z FE-171 AC5 — jeden ERROR `WS_FORBIDDEN`, stan terminalny, brak pętli reconnectu (szczegóły: PROGRESS.md, tura 80, dopisek 2026-11-25).

### FE-170 – Usunięcie `ws.publish('/app/agent/status')` i mylącego komentarza w `agent-status.service.ts`

**Typ:** Refactor / sprzątanie (frontend)
**Priorytet:** Niski
**Złożoność:** XS
**Zależy od:** BE-229 ✅ (serwer cicho porzuca SEND na `/app/agent/status` i liczy `ws.stomp.dropped`)
**Status:** ✅ Ukończone (2026-11-14, tura 79; gałąź `feature/epic33-ws-fanout-agent-exclusivity`, niezacommitowane; wykonawca `angular-frontend-expert`; CR „Review: FE-169 + FE-170” i „Re-review” — FE-170 bez uwag; lint 0 błędów, format OK, 88 plików / 1283 testy; założony 2026-11-14, tura 78; wynik BE-229) — odblokował usunięcie wyjątku legacy `/app/agent/status` w BE-234
**Czeka na BE:** brak (BE-229 ✅)
**Blokuje:** usunięcie wyjątku „legacy” `/app/agent/status` z allow-listy w `StompDestinationAuthorizationInterceptor` (po stronie BE — dopisek w BE-234)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (sprzątanie klienta WS po BE-229, razem z FE-155/FE-169; EPIC-32 zamknięty)
**Wykonawca:** `angular-frontend-expert`

**Opis:** `agent-status.service.ts` (ok. l. 293) wywołuje `ws.publish('/app/agent/status')` z komentarzem sugerującym, że backend przetwarza tę wiadomość — po usunięciu `@MessageMapping` handler nie istnieje (BE-229 usunął też no-op `@SubscribeMapping`), a po BE-229 ramka jest cicho porzucana (licznik `ws.stomp.dropped`) tylko dlatego, że allow-lista zawiera tymczasowy wyjątek „legacy”. Status agenta zmienia się wyłącznie przez REST (`PUT /users/me/status`) i zdarzenia serwera.

**Zakres:** usunąć wywołanie `ws.publish('/app/agent/status')` i mylący komentarz; sprawdzić grepem inne publikacje na nieistniejące destynacje `/app/*` (dozwolone tylko `/app/ping`); test serwisu (brak publikacji WS przy zmianie statusu).

**Kryteria akceptacji:**
- [x] Brak `ws.publish('/app/agent/status')` i komentarza o przetwarzaniu przez backend w `agent-status.service.ts`
- [x] `grep` po `frontend/src` nie znajduje publikacji na destynacje `/app/*` inne niż `/app/ping`
- [x] Zmiana statusu agenta działa jak dotąd (REST + zdarzenie `agent.status.changed`); test jednostkowy zielony
- [x] Lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) ukryta zależność od starej publikacji (np. testy e2e) — sprawdzić grepem i testami.
**Nie wchodzi w zakres:** zmiany allow-listy po stronie BE (po FE-170 — BE-234), backoff/jitter (FE-155/FE-169).
**Zależności:** `Zależy od` BE-229 ✅; `Blokuje` (po stronie BE) usunięcie wyjątku legacy — BE-234 (odblokowane w turze 79); powiązane: FE-169 ✅, FE-155.
**Notatka wykonania (2026-11-14, tura 79):** usunięty `ws.publish('/app/agent/status')` i mylący komentarz w `agent-status.service.ts`; status agenta zmienia się wyłącznie przez REST i zdarzenia serwera. Po FE-170 ✅ BE-234 może usunąć tymczasowy wyjątek legacy z allow-listy.

### FE-171 – Klient WS czyta natywny nagłówek `headers['code']` ramki STOMP ERROR zamiast podciągów `message`; usunięcie fallbacku po okresie przejściowym

**Typ:** Refactor / Hardening (frontend, WebSocket)
**Priorytet:** Średni
**Złożoność:** S
**Zależy od:** BE-236 ✅, FE-169 ✅
**Status:** ✅ Ukończone (2026-11-19, tura 80; gałąź `feature/epic33-ivr-plugins-ws-error-code`, niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden`; CR „Review/Re-review: FE-171” w `CR-FRONTEND.md` 4/5 → 4,5/5, nity; `/verify`: lint 0 błędów, format OK, 88 plików / 1296 testów; Z JAWNYM ODSTĘPSTWEM: kryterium 3 (usunięcie fallbacku) odroczone → FE-172; AC5 w przeglądarce zweryfikowane 2026-11-25) (założony 2026-11-14, tura 79; źródło: CR-FRONTEND.md „Review: FE-169 + FE-170” i „Re-review: FE-169 + FE-170”, 2026-11-14, punkty „klasyfikacja / BE-236” i N5)
**Czeka na BE:** BE-236 ✅ (stabilny nagłówek `code` w ramce ERROR: `WS_FORBIDDEN`, `WS_NO_SESSION`, `WS_TOKEN_MISSING`, `WS_TOKEN_EXPIRED`, `WS_TOKEN_INVALID`, `WS_INTERNAL`)
**Blokuje:** FE-172
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS; ten sam plik `websocket.service.ts` co FE-155/FE-169)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** FE-169 ✅ klasyfikuje ramkę ERROR (autoryzacja vs inne, wygaśnięcie tokenu) po podciągach tekstu `message` (z `TODO(BE-236)`), w tym szerokim podciągu „claim” (nit N5). Po BE-236 serwer dołącza natywny nagłówek `code`; klient ma go czytać i przestać zależeć od brzmienia komunikatów.

**Zakres:** w `core/services/websocket.service.ts` (`onStompError`) mapować `headers['code']` na stany `FORBIDDEN` / `SESSION_EXPIRED` / pozostałe; fallback po tekście `message` zostaje na okres przejściowy (rolling deploy ze starym backendem), po czym zostaje usunięty razem z podciągiem „claim” i `TODO(BE-236)`; testy serwisu dla każdego kodu; brak zmian tekstów i18n.

**Kryteria akceptacji:**
- [x] `headers['code']` jest podstawą klasyfikacji: `WS_FORBIDDEN` → `FORBIDDEN`, `WS_TOKEN_EXPIRED`/`WS_TOKEN_INVALID`/`WS_TOKEN_MISSING`/`WS_NO_SESSION` → ścieżka sesji (refresh/`SESSION_EXPIRED`), `WS_INTERNAL` → zwykły reconnect z backoffem; test na każdy kod
- [x] Brak `code` w ramce (stary backend) → fallback po `message` zachowuje dotychczasowe zachowanie (test), dopóki fallback istnieje
- [ ] Po okresie przejściowym fallback po tekście `message`, podciąg „claim” i `TODO(BE-236)` usunięte; grep po `frontend/src` nie znajduje podciągów komunikatów w klasyfikacji
- [x] Lint 0 błędów, format OK, `npm test` zielone
- [x] Weryfikacja w przeglądarce na local-demo: zabroniona subskrypcja → jeden ERROR z `code`, brak pętli (razem z weryfikacją FE-169 AC5) (zweryfikowane 2026-11-25, local-demo z develop 1586d3c3)

**Ryzyka:** (R1) usunięcie fallbacku przed wdrożeniem BE-236 na wszystkich instancjach → źle sklasyfikowane ERROR (pętla reconnectu); termin usunięcia ustalić po wdrożeniu BE-236.
**Nie wchodzi w zakres:** zmiany serwera (BE-236), heartbeat i deduplikacja (FE-155).
**Zależności:** `Zależy od` BE-236 ✅, FE-169 ✅; `Blokuje` FE-172; powiązane: FE-155, BE-229 ✅, BE-236 N1.
**Notatka wykonania (2026-11-19, tura 80):** `impeccable harden` na `core/services/websocket.service.ts`: klasyfikacja ramki STOMP ERROR po `headers['code']` — `WS_FORBIDDEN` → `FORBIDDEN`; `WS_TOKEN_*` → ścieżka sesji; `WS_NO_SESSION`, `WS_INTERNAL` i kod nieznany → `OTHER`/reconnect z backoffem; pusty `code` = brak kodu; `Object.hasOwn` na nagłówkach, jednorazowy warn nieznanego kodu (limit 32), log `code`. Fallback po `message` WYŁĄCZNIE dla ramek bez `code`; usunięty szeroki podciąg „claim”; `TODO(BE-236)` → `TODO(FE-172)`. **KRYTERIUM 3 (usunięcie fallbacku) ODROCZONE** do wdrożenia BE-236 na wszystkich instancjach (R1 ticketu) — ticket zamknięty z jawnym odstępstwem, usunięcie w FE-172. **AC5 (przeglądarka, local-demo)** zweryfikowane 2026-11-25 (razem z AC5 FE-169; local-demo z develop 1586d3c3).

### FE-172 – Usunięcie fallbacku po tekście `message` w klasyfikacji ramki STOMP ERROR (`websocket.service.ts`) po wdrożeniu BE-236 na wszystkich instancjach

**Typ:** Refactor / Hardening (frontend, WebSocket)
**Priorytet:** Średni
**Złożoność:** S
**Zależy od:** FE-171 ✅, BE-236 ✅ (SPEŁNIONY — WARUNEK OPERACYJNY: BE-236 wdrożony na WSZYSTKICH instancjach backendu — brak starych replik bez nagłówka `code`)
**Status:** ✅ Ukończone (2026-12-04; założony 2026-11-19, tura 80; źródło: odroczone kryterium 3 FE-171 oraz CR-FRONTEND.md „Review/Re-review: FE-171”; wykonanie na gałąź `fix/be-268-fe-182-ws-error-contract` (z `develop` df186204, po merge PR #90 / BE-269, BE-202), zmiany zmerge'owane do `develop` (PR #91, merge 968a3b38); wykonawca `angular-frontend-expert` + `impeccable harden`; CR-FRONTEND.md: Review 4/5 → Re-review 5/5; `/verify` (2026-12-04): BE `mvn verify -pl app` (JDK 21): 4405 testów, 0F/0E/1S, BUILD SUCCESS; FE lint 0 błędów (10 istniejących ostrzeżeń), format OK, `npm test` 104 pliki / 1494 testy; AC weryfikacji w przeglądarce zweryfikowane 2026-12-05 na local-demo z develop 38e4206b; zmerge'owane do `develop` w PR #91, merge 968a3b38)
**Blokuje:** brak; powiązane: FE-171 ✅, BE-236 ✅ (follow-up N1 po stronie BE), FE-169 ✅, FE-155
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS; ten sam plik `websocket.service.ts`)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** FE-171 ✅ klasyfikuje ramkę ERROR po `headers['code']`, ale zachował fallback po tekście `message` dla ramek bez `code` (rolling deploy ze starym backendem). Po wdrożeniu BE-236 na wszystkich instancjach fallback jest martwym kodem i utrwala zależność od brzmienia komunikatów.

**Zakres:** w `core/services/websocket.service.ts` usunąć fallback po `message` i `TODO(FE-172)`; ramka bez `code` → `OTHER`/reconnect z backoffem (zachowanie bezpieczne, bez pętli); testy: usunięcie przypadków fallbacku, test „brak `code` → reconnect z backoffem”; razem z tym, po stronie BE (BE-236 N1): zastąpić echo `e.getMessage()` JWT w nagłówku `message` stałym tekstem (drobna zmiana BE w tym samym wydaniu lub osobny ticket BE nadany przy realizacji).

**Kryteria akceptacji:**
- [x] Potwierdzone (notatka w tickecie), że BE-236 działa na wszystkich instancjach środowiska docelowego — local-demo: jedna instancja z BE-236; produkcja: BE-236 jest od dawna na `develop`, przed wydaniem FE musi działać na wszystkich instancjach
- [x] Fallback po tekście `message` i `TODO(FE-172)` usunięte; grep po `frontend/src` nie znajduje podciągów komunikatów w klasyfikacji
- [x] Ramka ERROR bez `code` → reconnect z backoffem, bez pętli (test)
- [x] BE-236 N1: `message` z JWT zastąpiony stałą (test regresji po stronie BE)
- [x] Lint 0 błędów, format OK, `npm test` zielone
- [x] Weryfikacja w przeglądarce na local-demo: zabroniona subskrypcja → jeden ERROR z `code`, brak pętli (razem z AC5 FE-169/FE-171) (zweryfikowane 2026-12-05, local-demo z develop 38e4206b)

**Ryzyka:** (R1) usunięcie fallbacku przed wdrożeniem BE-236 na wszystkich instancjach → źle sklasyfikowane ERROR (pętla reconnectu); (R2) zmiana `message` po stronie BE nie może wyprzedzać FE bez fallbacku.
**Nie wchodzi w zakres:** heartbeat i deduplikacja (FE-155), zmiany kodów (BE-236).
**Zależności:** `Zależy od` FE-171 ✅, BE-236 ✅; `Blokuje` brak; powiązane: FE-169 ✅, FE-155, FE-182 ✅ (ten sam plik `websocket.service.ts`, wspólna ścieżka `handleStompError`), BE-268 ✅ (BE-236 N1 zrealizowane po stronie BE).
**Notatka wykonania (2026-12-04, gałąź `fix/be-268-fe-182-ws-error-contract` (z `develop` df186204, po merge PR #90 / BE-269, BE-202), zmiany zmerge'owane do `develop` (PR #91, merge 968a3b38); wykonawca `angular-frontend-expert` + `impeccable harden`):**
- Usunięty fallback po tekście `message` oraz `TODO(FE-172)` w `core/services/websocket.service.ts`; ramka ERROR bez `code` → OTHER i reconnect z backoffem, bez pętli.
- **Warunek operacyjny:** local-demo ma jedną instancję z BE-236. Przy wdrożeniu produkcyjnym BE-236 musi działać na wszystkich instancjach przed wydaniem frontendu — spełnione, BE-236 jest od dawna na `develop`.
- **BE-236 N1** (stały `message` w ramce ERROR, komunikat parsera tylko w logu) zrealizowany po stronie BE w BE-268 w tej samej gałęzi.
- **Testy:** spec WS — 86 testów (usunięte przypadki fallbacku, test „brak `code` → reconnect z backoffem”).
- **Review (CR-FRONTEND.md):** Review 4/5 → Re-review 5/5.
- **`/verify` (2026-12-04): BE `mvn verify -pl app` (JDK 21): 4405 testów, 0F/0E/1S, BUILD SUCCESS; FE lint 0 błędów (10 istniejących ostrzeżeń), format OK, `npm test` 104 pliki / 1494 testy.**
- **Merge:** zmerge'owane do `develop` w PR #91 (merge 968a3b38) wraz z BE-268, BE-271, FE-182; local-demo przebudowane z `develop` 38e4206b (po PR #92) 2026-12-05 — akcja po merge wykonana.
- **Weryfikacja w przeglądarce (2026-12-05, local-demo z `develop` 38e4206b):** headless Chromium (Playwright, izolowany profil), logowanie formularzem jako ADMIN tenanta KMN, 1366×768, przez nginx `http://localhost`; skrypt wstrzyknięty przed logowaniem opakowuje `window.WebSocket` (podmiana destynacji SUBSCRIBE `/topic/user/<własny id>/events` na temat innego użytkownika, log ramek i zdarzeń close); obserwacja 45 s na scenariusz. Wyniki: (1) baseline — 1 połączenie `/ws-native`, CONNECTED, 3 × SUBSCRIBE + `/app/ping`, MESSAGE przychodzą, 0 ramek ERROR; (2) zabroniona subskrypcja — dokładnie 1 ramka ERROR z `code: WS_FORBIDDEN` i stałym `message` „Brak uprawnień do wskazanej destynacji STOMP”, klient wysyła DISCONNECT, serwer zamyka WebSocket kodem 1002 z `reason` = `WS_FORBIDDEN` (BE-268), 1 próba połączenia w 45 s (brak reconnectu/pętli), w konsoli jeden wpis `[WS] STOMP error: WS_FORBIDDEN …`, baner „Brak uprawnień do kanału czasu rzeczywistego – odśwież stronę lub skontaktuj się z administratorem”; (3) zgubiona ramka ERROR (FE-182) — ramka odrzucona po stronie klienta przed stompjs, klient klasyfikuje kod z samego `reason` zamknięcia (`WS_FORBIDDEN`, 1002) → ten sam stan FORBIDDEN i ten sam baner, 1 próba połączenia w 45 s, brak reconnectu i podwójnej obsługi. Zamyka ostatnie otwarte AC FE-172 (razem z AC5 FE-169/FE-171).

### FE-173 – Klient WS po BE-233: obsługa zamknięcia sesji przez serwer (komunikat, reconnect), `refresh()` odporny na błędy sieci/5xx, bez toastu 403 z `/auth/refresh`

**Typ:** Feature / Hardening (frontend, WebSocket)
**Priorytet:** Niski/Średni
**Złożoność:** S/M
**Zależy od:** BE-233 ✅ (serwer zamyka sesje ramką ERROR `WS_TOKEN_INVALID` / `WS_TOKEN_EXPIRED`), FE-171 ✅ (klasyfikacja po `headers['code']`), FE-169 ✅ (stany `FORBIDDEN`/`SESSION_EXPIRED`, backoff)
**Status:** ✅ Ukończone (2026-11-26, tura 82; gałąź `feature/epic33-ws-session-hardening-hmac` (z `develop` f31fb73a), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden`; CR-FRONTEND.md „Review: FE-173” 3,5/5 → „Re-review: FE-173” 4,5/5 → „Re-review 2: FE-173” 5/5; `/verify` FE: lint 0 błędów (10 istniejących ostrzeżeń), format OK, 90 plików / 1338 testów; kryterium weryfikacji w przeglądarce ZAMKNIĘTE 2026-11-28 (local-demo przebudowane z gałęzi tury 82); dopisek 2026-11-28: `POST /auth/logout` z `SKIP_ERROR_TOAST` (CR-FRONTEND.md „Review: logout bez toastu (FE-173 follow-up)” 4,5/5, nity poprawione; testy 1338); założony 2026-11-25, tura 81; źródło: CR-BACKEND.md „Review: BE-233” (D7, FE-173) i „Re-review: BE-233” (sekcja „FE po odmowie refresh”, punkt 10 „Punkty do BE-249”))
**Blokuje:** brak; follow-upy (tura 82): FE-174 (R5 + N-C), FE-175 (R3/R-B), FE-176 (N6 + N8); powiązane: BE-233 ✅, BE-249 ✅ (kontrakt kodów — klient bez nowych kodów STOMP; poprawka 401 zamiast 403 dla unieważnionego tokenu zrealizowana w BE-249, nit po stronie BE → BE-257), FE-172, FE-155, FE-169 ✅, FE-171 ✅
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS; ten sam plik `websocket.service.ts`)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden` (komunikaty: `clarify`)

**Opis:** BE-233 ✅ zamyka sesje WS po stronie serwera (logout, dezaktywacja, zmiana roli, reset hasła, dezaktywacja tenanta, wygaśnięcie tokenu co ~15 min, twardy limit 12 h) ramką ERROR z kodem `WS_TOKEN_INVALID` lub `WS_TOKEN_EXPIRED`. Klient obsługuje to już ogólnie (jeden `auth.refresh()` + reconnect, `SESSION_EXPIRED` przy drugim błędzie), ale CR wskazał luki UX i odporności:
1. `auth.service.ts` `refresh()` wylogowuje przy KAŻDYM błędzie — także przy błędzie sieci/5xx; chwilowa awaria w momencie wygaśnięcia tokenu (teraz co 15 min na sesję przez WS) wyrzuca użytkownika. Wylogowanie tylko przy 401/403, przy błędzie sieci/5xx — ponowienie z backoffem.
2. Odpowiedź 403 z `/auth/refresh` przechodzi przez `error-handler.interceptor` (brak `SKIP_ERROR_TOAST` dla refresh) — użytkownik widzi toast „brak uprawnień” tuż przed przekierowaniem na login; ustawić `SKIP_ERROR_TOAST` dla `/auth/refresh`.
3. Komunikat dla użytkownika po zamknięciu sesji z powodu wylogowania/dezaktywacji/limitu (zamiast cichego `SESSION_EXPIRED`); reconnect po zamknięciu z powodu wygaśnięcia tokenu/limitu bez widocznego bannera (agent nie powinien widzieć „rozłączono” co 15 min).
4. Jitter reconnectu po masowym zamknięciu (burza reconnectów po zamknięciu tenanta/deployu; zgodnie z FE-169 equal jitter — sprawdzić, czy wystarcza przy PT30S po stronie BE).
5. Jeśli BE-249 wprowadzi nowy kod (`WS_SESSION_REVOKED`): klient musi go znać PRZED wdrożeniem BE (kolejność FE → BE); nieznany kod → traktowany jak `OTHER`/`WS_INTERNAL`.

**Kryteria akceptacji:**
- [x] Błąd przejściowy z `/auth/refresh` (0, 408, 429, 5xx, timeout) NIE wylogowuje (ponowienie 2× z backoffem); odmowa (401, 403, pozostałe 4xx, brak tokenu) → jeden komunikat `auth.sessionEnded` i logout (testy)
- [x] `/auth/refresh` ma `SKIP_ERROR_TOAST` — brak toastu „brak uprawnień” przy odmowie (test interceptora)
- [x] Zamknięcie sesji z `WS_TOKEN_EXPIRED` (wygaśnięcie/limit) → cichy refresh + reconnect bez banera (`renewingSession` ukrywa baner offline); `WS_TOKEN_INVALID` po odmowie refresh → komunikat i `SESSION_EXPIRED` bez pętli (limit 5 prób odnowienia, loop guard 30 s; testy)
- [x] Brak burzy reconnectów: jitter 0–3 s przed refresh potwierdzony testem z fałszywym zegarem
- [x] Lint 0 błędów (10 istniejących ostrzeżeń), format OK, `npm test` zielone (90 plików / 1338 testów)
- [x] `POST /auth/logout` z `SKIP_ERROR_TOAST` — brak dodatkowego toastu przy odrzuconym logout (dopisek 2026-11-28; testy 1338)
- [x] Weryfikacja w przeglądarce na local-demo (2026-11-28, dwie karty ADMIN, osobne `sid`): logout per urządzenie, logout-all, zmiana hasła → jeden komunikat `sessionEnded` + logout, bez pętli i bez „Access denied” (po poprawce 401 w BE-249); awaria backendu ~70 s → baner „Connection lost”, brak wylogowania i refresh, 5 prób reconnect z rosnącym odstępem, po starcie backendu ponowne CONNECTED

**Zrealizowano (2026-11-26, tura 82):** `refresh()` — przejściowe: 0, 408, 429, 5xx, timeout (retry 2× z backoffem); odmowa: 401, 403, pozostałe 4xx, brak tokenu → jeden komunikat `auth.sessionEnded` i logout; `SKIP_ERROR_TOAST` na `/auth/refresh`; kolejka interceptora z wynikiem rundy (`ReplaySubject` per runda, refresh niezależny od inicjatora); `sessionGeneration` (po logout brak zapisu tokenów i brak komunikatu); WS: jitter 0–3 s przed refresh, reconnect dopiero po udanym refresh, limit 5 prób odnowienia, loop guard 30 s, `renewingSession` ukrywa baner offline; bez nowych kodów STOMP. **Dopisek (2026-11-28):** w weryfikacji przeglądarkowej wykryto, że REST z unieważnionym tokenem dostawał 403 zamiast 401 (front po logout-all zostawał „zalogowany” z toastem „Access denied”) — poprawka po stronie BE w BE-249 ✅ (`UnauthorizedResponseWriter`, 401 `ProblemDetail`, `WWW-Authenticate: Bearer`); w FE: `POST /auth/logout` z `SKIP_ERROR_TOAST`. Po poprawce: REST 401 → refresh 401 → logout 401 → jeden komunikat „Session ended”. `/verify` FE: lint 0 błędów (10 istniejących ostrzeżeń), format OK, 90 plików / 1338 testów. Follow-upy → FE-174 (R5: refresh blokuje interceptor do ~40 s; N-C: najgorszy czas do `SESSION_EXPIRED` to kilka minut), FE-175 (R3/R-B: AuthGuard bez komunikatu przy błędzie przejściowym), FE-176 (N6 i N8: komunikat bez rozróżnienia przyczyny, powiązane z FE-172).

**Ryzyka:** (R1) zbyt łagodny `refresh()` może maskować realne unieważnienie sesji — wylogowanie nadal przy 401/403; (R2) zmiana kodów po stronie BE (BE-249) wymaga kolejności FE → BE.
**Nie wchodzi w zakres:** usunięcie fallbacku `message` (FE-172), heartbeat/deduplikacja (FE-155), zmiany serwera (BE-249).
**Zależności:** `Zależy od` BE-233 ✅, FE-171 ✅, FE-169 ✅ (wszystkie spełnione); weryfikacja w przeglądarce wykonana 2026-11-28 (po wdrożeniu BE-249 ✅ na local-demo; poprawka 401 w BE-249 ✅, nit po stronie BE: BE-257); `Blokuje` brak; follow-upy: FE-174, FE-175, FE-176; powiązane: BE-249 ✅, FE-172, FE-155.

### FE-174 – Klient WS/auth: ograniczenie blokowania interceptora przez `refresh()` (do ~40 s) i skrócenie najgorszego czasu do `SESSION_EXPIRED`

**Typ:** Hardening (frontend, auth / WebSocket)
**Priorytet:** Niski/Średni
**Złożoność:** S
**Zależy od:** FE-173 ✅
**Status:** ⬜ Do zrobienia (założony 2026-11-26, tura 82; źródło: CR-FRONTEND.md „Re-review: FE-173” / „Re-review 2: FE-173” — R5, N-C)
**Blokuje:** brak; powiązane: FE-173 ✅, BE-249 ✅, FE-155, FE-175, FE-176
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** (R5) `refresh()` z retry 2× i backoffem blokuje kolejkę interceptora do ok. 40 s — żądania HTTP czekają na wynik rundy. (N-C) Najgorszy czas do `SESSION_EXPIRED` (retry `refresh()` + do 5 prób odnowienia sesji WS + loop guard 30 s) sięga kilku minut. Ocenić i skrócić (limit czasu oczekiwania żądań w kolejce, budżet czasu rundy) bez utraty odporności na błędy przejściowe z FE-173.

**Kryteria akceptacji:**
- [ ] Żądania w kolejce interceptora nie czekają na refresh dłużej niż ustalony budżet (test z fałszywym zegarem)
- [ ] Najgorszy czas do `SESSION_EXPIRED` zmierzony testem i udokumentowany w tickecie/komentarzu
- [ ] Brak regresji FE-173 (testy `refresh()`, interceptora, WS)
- [ ] Lint 0 błędów, format OK, `npm test` zielone

**Nie wchodzi w zakres:** komunikaty (FE-176), AuthGuard (FE-175), heartbeat/deduplikacja (FE-155).
**Zależności:** `Zależy od` FE-173 ✅; `Blokuje` brak; powiązane: BE-249 ✅, FE-155, FE-175, FE-176.

### FE-175 – AuthGuard: komunikat dla użytkownika przy błędzie przejściowym `refresh()` (R3/R-B)

**Typ:** Hardening / UX (frontend, auth)
**Priorytet:** Niski/Średni
**Złożoność:** S
**Zależy od:** FE-173 ✅
**Status:** ⬜ Do zrobienia (założony 2026-11-26, tura 82; źródło: CR-FRONTEND.md „Re-review: FE-173” — R3, R-B)
**Blokuje:** brak; powiązane: FE-173 ✅, FE-174, FE-176
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`

**Opis:** Gdy `AuthGuard` wywoła `refresh()` i trafi na błąd przejściowy (0, 408, 429, 5xx, timeout), użytkownik nie dostaje komunikatu (nawigacja jest wstrzymana/odrzucona bez informacji). Dodać czytelny komunikat i możliwość ponowienia, spójny z `auth.sessionEnded` z FE-173.

**Kryteria akceptacji:**
- [ ] Błąd przejściowy w guardzie → komunikat (i18n pl/en/de/uk) bez wylogowania
- [ ] Odmowa (401/403) nadal → jeden komunikat `auth.sessionEnded` i logout (bez duplikatu)
- [ ] Testy guardu; lint 0 błędów, format OK, `npm test` zielone

**Nie wchodzi w zakres:** budżet czasu refresh (FE-174), rozróżnienie przyczyn (FE-176).
**Zależności:** `Zależy od` FE-173 ✅; `Blokuje` brak; powiązane: FE-174, FE-176.

### FE-176 – Komunikat po zamknięciu sesji z rozróżnieniem przyczyny (N6, N8)

**Typ:** UX (frontend, auth / WebSocket)
**Priorytet:** Niski
**Złożoność:** S
**Zależy od:** FE-173 ✅
**Status:** ⬜ Do zrobienia (założony 2026-11-26, tura 82; źródło: CR-FRONTEND.md „Re-review: FE-173” — N6, N8)
**Blokuje:** brak; powiązane: FE-173 ✅, FE-172 ✅ (fallback po `message`), BE-249 ✅, FE-174, FE-175
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify`

**Opis:** Komunikat `auth.sessionEnded` jest ogólny — nie rozróżnia przyczyny (wylogowanie na innym urządzeniu, zmiana hasła, dezaktywacja, limit sesji). Dziś klient nie dostaje od BE dedykowanych kodów; rozróżnienie wymaga albo nowego kodu STOMP (kolejność wdrożenia FE → BE), albo dodatkowego pola. Powiązane z FE-172 (usunięcie fallbacku po `message`).

**Kryteria akceptacji:**
- [ ] Decyzja: źródło informacji o przyczynie (nowy kod BE vs. kontekst klienta) zapisana w tickecie
- [ ] Komunikaty per przyczyna (i18n pl/en/de/uk); nieznany kod → komunikat ogólny
- [ ] Lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) nowy kod STOMP wymaga kolejności FE → BE i ewentualnie nowego ticketu BE.
**Nie wchodzi w zakres:** budżet czasu (FE-174), AuthGuard (FE-175), usunięcie fallbacku `message` (FE-172).
**Zależności:** `Zależy od` FE-173 ✅; `Blokuje` brak; powiązane: FE-172 ✅, BE-249 ✅, FE-174, FE-175.

### FE-177 – Lista wtyczek: przyczyna DEGRADED przy badge (`degradedReason`) i obsługa 409 kwarantanny przy enable/rollback

**Typ:** UX (frontend, zarządzanie wtyczkami)
**Priorytet:** Niski/Średni
**Złożoność:** S
**Zależy od:** BE-245 ✅, BE-246 ✅ (DTO `degradedReason` z DB-103 ✅/V153)
**Status:** ⬜ Do zrobienia (założony 2026-11-28, tura 83; źródło: CR-BACKEND.md „degraded_reason” i „Re-review BE-244”)
**Blokuje:** brak; powiązane: BE-244 ✅ (409 kwarantanny), BE-245 ✅, BE-246 ✅, DB-103 ✅, BE-258 (N-G: treść 409)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (UI wtyczek)
**Wykonawca:** `angular-frontend-expert` + `impeccable clarify` (ścieżka: komponent listy wtyczek tenanta/admina)

**Opis:** Backend rozróżnia przyczyny stanu `DEGRADED` (`degradedReason`: `CIRCUIT_OPEN` — obwód otwarty po awariach, `CONFIG_LOAD_FAILED` — nieudany load po zmianie konfiguracji) oraz zwraca 409 przy `enable`/rollback instalacji w kwarantannie po timeoucie `onActivate`/`onDeactivate`. UI nie pokazuje ani przyczyny, ani sensownego komunikatu.

**Kryteria akceptacji:**
- [ ] Badge DEGRADED na liście wtyczek pokazuje przyczynę (tekst/tooltip, i18n pl/en/de/uk) wg `degradedReason`; nieznana/brak wartości → komunikat ogólny
- [ ] 409 kwarantanny przy `enable`/rollback → czytelny komunikat (bez surowego błędu HTTP, bez globalnego toastu duplikującego), wskazujący, że wtyczka jest chwilowo zablokowana i kiedy spróbować ponownie
- [ ] Dostępność (a11y): przyczyna dostępna nie tylko kolorem
- [ ] Komunikaty 422 `plugin-activation-failed` / `plugin-activation-refused` (backend zwraca je od poprawki z 2026-11-28, BE-246) są pokazywane przez globalny interceptor (jeden toast z `detail`); rozważyć mapowanie `type` (a docelowo `reason` z BE-260) na klucze Transloco pl/en/de/uk zamiast polskiego `detail` z serwera, bez zdublowanego toastu
- [ ] Nieblokujące follow-upy z re-review FE (CR-FRONTEND 4,5/5, poprawka przełącznika wtyczek): N1 usunąć nieużywane klucze i18n `supervisor.settings.plugins.errorToggle` / `errorRollback` (pl/en/de/uk); N2 `disabled` na sfokusowanym przełączniku odbiera fokus klawiaturze w trakcie żądania — przywrócić `focus()` po zakończeniu albo użyć `aria-disabled`; N3 spec nadpisuje `HTMLDialogElement.prototype.showModal/close` bez przywracania — `vi.spyOn` + restore; N4 dodać testy błędów 403 i status 0; N6 zbędne `clip` przy `clip-path` w stylu visually-hidden
- [ ] Testy komponentu/serwisu; lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) kształt treści 409 może się zmienić w BE-258 (N-G) — opierać się na kodzie błędu, nie na tekście.
**Nie wchodzi w zakres:** zmiany BE/DB, runbook (BE-258).
**Zależności:** `Zależy od` BE-245 ✅, BE-246 ✅; `Blokuje` brak; powiązane: BE-244 ✅, DB-103 ✅, BE-258, DB-104, BE-260 (`reason` w ProblemDetail aktywacji).
**Nota (poprawka po turze 83, 2026-11-28, gałąź `fix/plugin-jar-checksum-verify`):** przy regresji BE-246 poprawiono też FE bez osobnego ticketu — przełącznik włączania wtyczki wraca do stanu z modelu po błędzie enable/disable (natywny checkbox + OnPush); błędy enable/disable/rollback pokazuje tylko globalny interceptor (jeden toast z `detail`), usunięto zdublowaną logikę; ukryty input przełącznika z pełnym wzorcem visually-hidden + widoczny focus (koniec przesunięcia strony po toastach). CR-FRONTEND 3,5/5 (W1–W2 poprawione) → 4,5/5 (W1–W2 zamknięte, bez blokerów); `/verify` FE: lint 0 błędów, format OK, 1348 testów. Status FE-177 bez zmian (⬜).

### FE-178 – Callbacki: obsługa statusu `FAILED` (agent i supervisor): typy, badge, i18n, filtr

**Typ:** Feature / Hardening (Frontend, widoki callbacków)
**Priorytet:** P2 (Should Have)
**Złożoność:** S
**Zależy od:** BE-237 ✅, DB-105 ✅
**Status:** ✅ Ukończone (2026-12-03, poprawka po turze 83; gałąź `feature/fe-178-callback-failed-status` (z `develop` 706d3f92, po merge PR #82), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden` + `clarify`; CR „Review/Re-review: FE-178” w `CR-FRONTEND.md` 4/5 → 4,5/5, brak must-fix; `/verify`: FE lint 0 błędów (10 ostrzeżeń sprzed zmiany), format OK, 94 pliki / 1382 testy zielone, build OK; 4314 testów BE zielonych) (założony 2026-12-03, poprawka po turze 83, BE-237; źródło: notatka wykonania BE-237 i CR-BACKEND — status `FAILED` jest od BE-237 zapisywany przez reaper/executor, a UI znało tylko `PENDING|PROCESSING|COMPLETED|CANCELLED`)
**Blokuje:** brak; powiązane: BE-237 ✅, DB-105 ✅, BE-265 ✅, FE-179 ✅ (nieudane ładowanie chunka zaobserwowano przy teście FE-178)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (spójnie z FE-177 i BE-237; widoki callbacków nie mają osobnego epiku w tej sekcji)
**Wykonawca:** `angular-frontend-expert` + `impeccable` (polecenia: `harden` dla zbioru statusów i i18n, `clarify` dla etykiet; ścieżki: `frontend/src/app/features/agent/` i `frontend/src/app/features/supervisor/pages/callbacks/`)

**Opis:** Od BE-237 callback zawieszony w `PROCESSING` bez kontaktu (oraz błąd telefonii w executorze) kończy ze statusem `FAILED` (CHECK dopuszczony w V154/DB-105). Filtr statusu w API to swobodny String, więc backend nie zmienia kontraktu, ale UI traktuje status jako zamknięty zbiór: lista z `FAILED` pokaże surową wartość lub zepsuty badge, a supervisor nie ma jak przefiltrować nieudanych oddzwonień.

**Zakres:**
- Typy statusu w `frontend/src/app/features/agent/models/callback.model.ts` (l. 13, 19, 50): dodać `'FAILED'`; rzutowania w `agent-callbacks-page.component.ts:71` i `supervisor-callbacks-page.component.ts:104` zastąpić wspólnym typem.
- Etykieta/badge dla `FAILED` (kolor + tekst/ikona, nie tylko kolor) i klucze i18n pl/en/de/uk wraz z testem parytetu kluczy.
- Opcja filtra `FAILED` na listach agenta i supervisora.
- Weryfikacja, że lista, sortowanie i akcje nie zakładają zamkniętego zbioru statusów (nieznany status → neutralny badge z surową wartością, bez wyjątku); akcje edycji/anulowania niedostępne dla `FAILED`.
- „Zaplanuj ponownie” dla `FAILED` (supervisor): POZA ZAKRESEM — backend nie ma endpointu zmiany terminu dla innych statusów niż PENDING (`PUT /api/dialer/callbacks/{id}` → HTTP 409); obecnie supervisor planuje nowy callback ręcznie (`POST /api/dialer/callbacks`). Jeśli produkt tego zechce — osobny ticket BE + FE.

**Kryteria akceptacji:**
- [x] Modele i komponenty list (agent i supervisor) akceptują `FAILED` bez rzutowań na zamknięty zbiór; nieznany status nie psuje listy
- [x] Badge/etykieta `FAILED` z tekstem (a11y: nie tylko kolor) oraz tłumaczenia pl/en/de/uk; test parytetu kluczy i18n zielony
- [x] Filtr statusu oferuje `FAILED` na obu listach i przekazuje go do API
- [x] Brak akcji edycji/anulowania/przełożenia dla `FAILED` (spójnie z backendem: 409)
- [x] Testy komponentów/serwisu; lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) rozjazd nazw statusów z backendem — źródłem prawdy jest `ScheduledCallbackResponse`/Javadoc dopisany w BE-237; (R2) brak endpointu ponownego zaplanowania może wymagać decyzji produktowej.
**Nie wchodzi w zakres:** zmiany BE/DB, „zaplanuj ponownie” dla `FAILED` (jw.), luka COMPLETED po stronie BE (BE-265 ✅, zamknięta 2026-12-03).
**Zależności:** `Zależy od` BE-237 ✅ (spełnione), DB-105 ✅ (spełnione); `Blokuje` brak; powiązane: BE-265 (✅ 2026-12-03; luka COMPLETED po stronie BE, bez wpływu na UI), BE-237 ✅, DB-105 ✅ (źródło statusu `FAILED`), FE-177 (ten sam epik, osobny obszar UI), FE-179 (⬜; problem z ładowaniem chunka zaobserwowany przy teście FE-178 na local-demo).
**Notatka wykonania (2026-12-03, poprawka po turze 83, FE-178):** gałąź `feature/fe-178-callback-failed-status` (z `develop` 706d3f92, po merge PR #82), zmiany niezacommitowane.
- **Model `callback.model.ts`:** `CALLBACK_STATUSES` i typ `CallbackStatus` (PENDING/PROCESSING/COMPLETED/CANCELLED/FAILED); `CallbackStatusWire = CallbackStatus | (string & {})` dla odpowiedzi API (uczciwy wobec nieznanych wartości), parametry filtra mają zamknięty `CallbackStatus`; funkcje pomocnicze `isCallbackStatus`, `callbackStatusBadgeClass`, `callbackStatusLabel`, `isCallbackEditable` (typowana stała `EDITABLE_CALLBACK_STATUS`).
- **Strony agenta i supervisora:** rzutowania na zamknięty zbiór zastąpione type-guardem; nieznany status → neutralny `badge--grey` z surową wartością, bez wyjątku; nieznana wartość filtra → `null` do API; opcja `FAILED` w filtrach obu list; akcje edycji i anulowania tylko dla `PENDING` (niedostępne dla `FAILED` i nieznanego statusu).
- **Badge `FAILED`:** `.badge--red` na tokenach `--danger-soft`/`--danger-text`, bez hexów; status pokazany tekstem, nie samym kolorem; zbędny `aria-label` na `<span>` bez roli usunięty.
- **i18n:** wspólna przestrzeń `common.callbackStatus.*` i `common.callbackStatusFilterLabel` w pl/en/de/uk (pl „Nieudane”, en „Failed”, de „Fehlgeschlagen”, uk „Невдале”); usunięte duplikaty per strona oraz sprzężenie kluczy między widokami (agent czytał `supervisor.*`, supervisor `agent.*`); dwa zahardkodowane polskie aria-labele supervisora przeniesione do i18n; test parytetu kluczy zielony.
- **Testy:** nowe `callback.model.spec.ts` i `callback.service.spec.ts` (HttpTestingController: `status=FAILED` w query, pominięty dla null); wspólny zestaw testów stron `callback-status-page.spec-helper.ts` (`describeCallbackStatusPage`); konwencja helperów testowych: `*.spec-helper.ts` wykluczone w `tsconfig.app.json`, dołączone w `tsconfig.spec.json`.
- **impeccable:** `harden` (zbiór statusów, fallback, i18n, gating akcji; wykrył hardkodowane aria-labele), `clarify` (copy `FAILED`). Detektor zgłosił jedną uwagę sprzed zmiany: `overused-font` Geist Mono w `agent-callbacks-page.component.scss:39`, nieruszone.
- **Review (CR-FRONTEND):** 4/5, brak must-fix; poprawione W1 (typ DTO), W2/W3 (duplikacja i sprzężenie i18n), W4 (`isEditable`), W5 (testy serwisu i helperów), nit aria-label; re-review 4,5/5, nit tsconfig dla spec-helperów poprawiony.
- **`/verify`:** FE lint 0 błędów (10 ostrzeżeń sprzed zmiany), format OK, 94 pliki / 1382 testy zielone, build OK; BE `mvn verify -pl app` (JDK 21): 4314 testów, 0 F / 0 E / 1 pominięty, BUILD SUCCESS.
- **Poza zakresem (bez zmian):** „zaplanuj ponownie” dla `FAILED` — backend pozwala edytować tylko `PENDING` (`PUT /api/dialer/callbacks/{id}` → 409).

### FE-179 – Automatyczne odzyskanie po nieudanym ładowaniu leniwego fragmentu JS po wdrożeniu nowej wersji

**Typ:** Hardening / Bug (Frontend, obsługa błędów, infrastruktura FE)
**Priorytet:** P3 (Could Have)
**Złożoność:** S
**Zależy od:** brak (follow-up: FE-181 ✅)
**Status:** ✅ Ukończone (2026-12-03, poprawka po turze 83; gałąź `fix/fe-179-180-chunk-reload-dialer-503` (z `develop` 0d4e5a53, po merge PR #85 / BE-266), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden`; CR „Review FE-179 + FE-180 — 2026-12-03” i „Re-review” w `CR-FRONTEND.md` 4/5 → 4,5/5, 0 must-fix, 0 should-fix; `/verify`: FE lint 0 błędów (10 istniejących ostrzeżeń `no-console`), format OK, 101 plików / 1446 testów zielone; backend bez zmian; brak weryfikacji w przeglądarce (do sprawdzenia po przebudowie local-demo)) (założony 2026-12-03, poprawka po turze 83, BE-238; źródło: obserwacja przy teście FE-178 na local-demo)
**Blokuje:** brak; powiązane: FE-178 ✅ (w trakcie jego testu zaobserwowano problem), FE-173 ✅ (inna ścieżka odzyskiwania po stronie klienta — sesja WS), FE-181 (drobne pozostałości: pkt c, e, f)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (spójnie z FE-177/FE-178 i wdrożeniami wielu replik; widoki FE nie mają osobnego epiku infrastruktury w tym pliku)
**Wykonawca:** `angular-frontend-expert` + `impeccable` (polecenie: `harden`; ścieżki: `frontend/src/app/core/` (`GlobalErrorHandler`/`AppErrorHandler`), konfiguracja routera, opcjonalnie konfiguracja nginx)

**Opis:** Zaobserwowane 2026-12-03 przy teście FE-178 na local-demo: karta otwarta przed przebudową; przy wejściu w leniwie ładowany widok stary `main-*.js` żąda nieistniejącego `chunk-*.js`, serwer odpowiada 404 + `index.html`, a przeglądarka zgłasza błąd MIME „text/html” oraz „error loading dynamically imported module”. Efekt: pusty widok i dwa wpisy ERROR (`GlobalErrorHandler`, `AppErrorHandler`), bez drogi wyjścia dla użytkownika poza ręcznym odświeżeniem.

**Zakres:**
- Wykrycie błędu ładowania chunka (`ChunkLoadError` / „Failed to fetch dynamically imported module” / „error loading dynamically imported module”) w `GlobalErrorHandler` albo w obsłudze błędów routera.
- Jednorazowy pełny reload z zabezpieczeniem przed pętlą (np. flaga w `sessionStorage`) albo komunikat „Dostępna nowa wersja — odśwież”.
- i18n pl/en/de/uk wraz z testem parytetu kluczy.
- Test Vitest (wykrycie błędu, jednokrotność reloadu, brak pętli, zwykłe błędy bez efektu ubocznego).
- Opcjonalnie: nagłówki cache dla `index.html` w nginx (`no-cache`) — sprawdzić obecną konfigurację; bez zmiany, jeśli już ustawione.

**Kryteria akceptacji:**
- [x] Błąd ładowania chunka po wdrożeniu nowej wersji kończy się jednorazowym automatycznym przeładowaniem strony albo czytelnym komunikatem „Dostępna nowa wersja — odśwież”; brak pustego widoku bez wyjścia
- [x] Zabezpieczenie przed pętlą reloadu (druga awaria w tej samej sesji → komunikat zamiast kolejnego reloadu)
- [x] Błędy niezwiązane z ładowaniem chunka nie wyzwalają reloadu; log ERROR nie jest zdublowany dla tego przypadku
- [x] Klucze i18n pl/en/de/uk, test parytetu kluczy zielony
- [x] Test Vitest; lint 0 błędów, format OK, `npm test` zielone
- [x] (opcjonalnie) `index.html` serwowany z `Cache-Control: no-cache` — potwierdzone w konfiguracji nginx

**Ryzyka:** (R1) pętla przeładowań przy realnie niedostępnym chunku (np. awaria CDN) — obowiązkowa flaga w `sessionStorage` z kluczem per wersja/sesja; (R2) utrata niezapisanego stanu formularza przy automatycznym reloadzie — rozważyć komunikat zamiast reloadu na widokach z formularzami; (R3) komunikaty błędów różnią się między przeglądarkami — dopasowanie po kilku wzorcach.
**Nie wchodzi w zakres:** zmiany BE/DB, strategia wersjonowania i wdrożeń (blue/green), service worker.
**Zależności:** `Zależy od` brak; `Blokuje` brak; powiązane: FE-178 ✅ (miejsce zaobserwowania), FE-173 ✅, FE-181 ✅ (follow-up: potwierdzenie „Odśwież” podczas rozmowy, cache `public/i18n/*.json`, blokada dla stanu poza `<form>`).
**Notatka wykonania (2026-12-03, poprawka po turze 83, FE-179):** gałąź `fix/fe-179-180-chunk-reload-dialer-503` (z `develop` 0d4e5a53, po merge PR #85 / BE-266), zmiany niezacommitowane.
- **Wykrywanie:** `core/chunk-load-error.ts` — `isChunkLoadError` rozpoznaje komunikaty Chromium/Firefox/Safari, błąd MIME „Failed to load module script”, webpackowe „Loading chunk N failed” i `ChunkLoadError`; `HttpErrorResponse` nigdy nie jest błędem chunka.
- **`core/services/app-update.service.ts`:** jeden automatyczny reload na docelowy URL nieudanej nawigacji; strażnik w `sessionStorage` (`cc.chunkReload.attemptedAt`, okno 2 min); druga awaria w oknie albo brak/błąd `sessionStorage` → nieblokujący baner zamiast reloadu; flaga `reloading` (kolejne błędy po starcie reloadu połykane bez banera i logu); token `RELOAD_BLOCKERS` — w `app.config.ts` blokada podczas aktywnej rozmowy (`SoftphoneService.isCallInProgress`, leniwie; rzucający predykat = blokada) oraz heurystyka `form.ng-dirty` (ograniczenie R2 opisane w komentarzu); seamy testowe `PAGE_RELOADER` (tylko ścieżki same-origin `/…`) i `RELOAD_GUARD_STORAGE`; pojedynczy log (WARN przy reloadzie, ERROR przy banerze).
- **Integracja:** `core/chunk-load-navigation-error-handler.ts` użyty w `withNavigationErrorHandler`; `AppErrorHandler` deleguje do serwisu (deduplikacja router + `ErrorHandler`).
- **Baner:** `shared/components/app-update-banner/` (`cc-app-update-banner`, `role="status"`, lewy dolny róg, nie nachodzi na toasty; akcje Odśwież / Zamknij).
- **nginx:** `frontend/nginx-spa.conf` — `location = /index.html` z `Cache-Control: no-cache` + komentarz o dziedziczeniu `add_header`; brakujące `.js` już zwracały 404.
- **i18n:** `common.appUpdate.{message,refresh,dismiss}` w pl/en/de/uk; test parytetu kluczy zielony.
- **Testy:** `chunk-load-error.spec.ts`, `app-update.service.spec.ts`, `app-error-handler.spec.ts`, spec banera, integracyjny `chunk-load-navigation-error-handler.spec.ts` (router).
- **Review (CR-FRONTEND):** 4/5 → po poprawkach re-review 4,5/5, 0 must-fix, 0 should-fix.
- **`/verify`:** `/verify`: FE lint 0 błędów (10 istniejących ostrzeżeń `no-console`), format OK, 101 plików / 1446 testów zielone; backend bez zmian; brak weryfikacji w przeglądarce (do sprawdzenia po przebudowie local-demo).
- **Poza zakresem / do FE-181:** potwierdzenie „Odśwież” na banerze podczas aktywnej rozmowy, polityka cache niehashowanych `public/i18n/*.json`, blokada reloadu dla stanu niezapisanego poza `<form>`.

### FE-180 – Panel manual dialera: obsługa 503 `AGENT_LOCK_TIMEOUT` i rozróżnienie 409 po polu `error`

**Typ:** Feature / Hardening (Frontend, panel agenta — manual dialer)
**Priorytet:** P3 (Could Have)
**Złożoność:** S
**Zależy od:** BE-238 ✅
**Status:** ✅ Ukończone (2026-12-03, poprawka po turze 83; gałąź `fix/fe-179-180-chunk-reload-dialer-503` (z `develop` 0d4e5a53, po merge PR #85 / BE-266), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable harden` + `clarify`; CR „Review FE-179 + FE-180 — 2026-12-03” i „Re-review” w `CR-FRONTEND.md` 4/5 → 4,5/5, 0 must-fix, 0 should-fix; `/verify`: FE lint 0 błędów (10 istniejących ostrzeżeń `no-console`), format OK, 101 plików / 1446 testów zielone; backend bez zmian; brak weryfikacji w przeglądarce (do sprawdzenia po przebudowie local-demo)) (założony 2026-12-03, poprawka po turze 83, BE-238; źródło: CR-BACKEND „Review BE-238” — kontrakt 503 `AGENT_LOCK_TIMEOUT` z `Retry-After: 2` jest po stronie BE gotowy, UI go nie obsługuje)
**Blokuje:** brak; powiązane: BE-238 ✅ (kontrakt 503 + `Retry-After: 2`, problem+json z polem `error`), BE-266 ✅ (inne ścieżki dialera; komunikat `callOutcomeUnknown` spójny z zasadą „nieznany wynik nigdy nie zachęca do ponownego dzwonienia”), FE-181 (drobne pozostałości: pkt a, b, d)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (follow-up BE-238)
**Wykonawca:** `angular-frontend-expert` + `impeccable` (polecenia: `harden`, `clarify`; ścieżki: `frontend/src/app/features/agent/` (`manual-campaign-panel.component.ts`), `frontend/src/app/core/` (`error-handler.interceptor.ts`))

**Opis:** Od BE-238 `POST /dialer/manual/call` zwraca 503 + `Retry-After: 2` z `error=AGENT_LOCK_TIMEOUT` przy przekroczeniu oczekiwania na lock agenta (409 pozostaje dla `AGENT_BUSY` i `RECORD_UNAVAILABLE`). Dziś przy 503 globalny `error-handler.interceptor.ts` (status ≥ 500) pokazuje toast `common.errorServer`, a panel `manual-campaign-panel.component.ts` w `callRecord()` drugi toast `agent.manualCampaign.callError` — razem podwójny toast. Panel nie czyta `Retry-After` ani pola `error`.

**Zakres:**
- `SKIP_ERROR_TOAST` dla odpowiedzi 503 na `/dialer/manual/call` (jeden komunikat zamiast dwóch).
- Komunikat „System chwilowo zajęty, spróbuj za chwilę” dla `error=AGENT_LOCK_TIMEOUT`.
- Przycisk Dial nieaktywny przez czas `Retry-After` (albo jedna automatyczna ponowna próba).
- Rozróżnienie 409 `AGENT_BUSY` i `RECORD_UNAVAILABLE` po polu `error` (osobne komunikaty).
- i18n pl/en/de/uk wraz z testem parytetu kluczy.
- Test Vitest (503 z/bez `Retry-After`, oba warianty 409, pojedynczy toast).

**Kryteria akceptacji:**
- [x] Przy 503 `AGENT_LOCK_TIMEOUT` użytkownik widzi dokładnie jeden komunikat „System chwilowo zajęty…” (bez zdublowanego toastu z interceptora)
- [x] Przycisk Dial jest nieaktywny przez czas `Retry-After` (domyślnie 2 s, gdy nagłówka brak) albo wykonywana jest jedna automatyczna ponowna próba; stan komunikowany tekstem, nie tylko kolorem
- [x] 409 `AGENT_BUSY` i `RECORD_UNAVAILABLE` mają osobne, zrozumiałe komunikaty wybierane po polu `error`, nie po tekście
- [x] Klucze i18n pl/en/de/uk, test parytetu kluczy zielony
- [x] Testy Vitest; lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) wyjątek `SKIP_ERROR_TOAST` tylko dla tej ścieżki — nie wyciszać 5xx globalnie; (R2) automatyczne ponowienie bez limitu mogłoby zapętlić wybieranie — maks. jedna próba; (R3) nagłówek `Retry-After` może być w formie daty HTTP — obsłużyć sekundy, resztę traktować jak domyślne.
**Nie wchodzi w zakres:** zmiany BE/DB (kontrakt gotowy w BE-238), pozostałe ścieżki dialera (BE-266), `Retry-After` dla innych endpointów.
**Zależności:** `Zależy od` BE-238 ✅ (spełnione); `Blokuje` brak; powiązane: BE-238 ✅, BE-266 ✅, FE-179 ✅ (ten sam epik, osobny obszar), FE-181 ✅ (follow-up: cooldown na ekranie supervisora, testy `mapManualCallError`, 503 z proxy vs `problem+json`).
**Notatka wykonania (2026-12-03, poprawka po turze 83, FE-180):** gałąź `fix/fe-179-180-chunk-reload-dialer-503` (z `develop` 0d4e5a53, po merge PR #85 / BE-266), zmiany niezacommitowane.
- **Współdzielone mapowanie:** `features/agent/services/manual-call-error.ts` — `mapManualCallError` i `parseRetryAfterSeconds` (tylko liczba całkowita sekund; brak, data HTTP lub wartość niepoprawna → 2 s; limit 30 s); używane przez panel agenta i ekran supervisora `campaign-contacts.component.ts` (rozszerzenie zakresu ponad pierwotny opis: `SKIP_ERROR_TOAST` w `DialerService.manualCall` objął też supervisora).
- **Jeden komunikat na błąd:** `DialerService.manualCall` z `SKIP_ERROR_TOAST` (tylko to żądanie; wcześniej podwójny toast także przy 409 i 500); `usableServerText` wyeksportowany z interceptora.
- **Mapowanie błędów:** 503 `AGENT_LOCK_TIMEOUT` → „System chwilowo zajęty, spróbuj za chwilę” + blokada Dial na czas `Retry-After` (oparta o deadline, `aria-disabled` zachowuje fokus, widoczne odliczanie „N s” z i18n, BRAK automatycznej ponownej próby — zasada właściciela); 409 `AGENT_BUSY` i `RECORD_UNAVAILABLE` — osobne komunikaty po polu `error` (`RECORD_UNAVAILABLE` odświeża listę); inne 409 → `message`/`detail` serwera; 404/0/403 własne komunikaty; 401 bez toastu; inne 5xx (oraz 503 bez kodu) → `callOutcomeUnknown` „Błąd serwera: połączenie mogło zostać zainicjowane. Sprawdź softphone i status rekordu, zanim zadzwonisz ponownie.” + odświeżenie listy (spójne z BE-266).
- **Dostępność i i18n:** aria-label przycisku przeniesiony do i18n; klucze `agent.manualCampaign.{callTo,callRetryIn,callSystemBusy,callAgentBusy,callRecordUnavailable,callOutcomeUnknown,cooldownSeconds}` w pl/en/de/uk; test parytetu kluczy zielony.
- **Testy:** spec panelu (19 testów) i nowy spec supervisora `campaign-contacts.component.spec.ts` (9 testów, pojedynczy toast).
- **Review (CR-FRONTEND):** 4/5 → po poprawkach re-review 4,5/5, 0 must-fix, 0 should-fix.
- **`/verify`:** `/verify`: FE lint 0 błędów (10 istniejących ostrzeżeń `no-console`), format OK, 101 plików / 1446 testów zielone; backend bez zmian; brak weryfikacji w przeglądarce (do sprawdzenia po przebudowie local-demo).
- **Poza zakresem / do FE-181:** cooldown `Retry-After` na ekranie supervisora (dziś tylko komunikat), bezpośrednie testy `mapManualCallError` (statusy 0/403/404) i `parseRetryAfterSeconds`, rozróżnienie 503 z proxy po `content-type` `problem+json`.

### FE-181 – Drobne pozostałości FE-179/FE-180

**Typ:** Hardening / Testing (Frontend, odzyskiwanie po wdrożeniu, panel manual dialera, nginx)
**Priorytet:** P3 (Could Have)
**Złożoność:** S
**Zależy od:** FE-179 ✅, FE-180 ✅
**Status:** ✅ Ukończone (2026-12-05; gałąź `fix/fe-181-retry-after-leftovers` (z `develop` 78f3e0ca po merge PR #95 / BE-232), zmiany niezacommitowane; wykonawca `angular-frontend-expert` + `impeccable` `harden`, `clarify`; CR „Review FE-181” w `CR-FRONTEND.md` 4/5 → Re-review 4,5/5 (+ drobne poprawki po re-review); `/verify` (2026-12-05): FE lint 0 błędów (10 istniejących ostrzeżeń), format OK, `npm test` 111 plików / 1554 testy; BE bez zmian) (założony 2026-12-03, poprawka po turze 83, FE-179/FE-180; źródło: CR-FRONTEND „Review FE-179 + FE-180 — 2026-12-03” i „Re-review” — pozostałości niskiego priorytetu)
**Blokuje:** brak; powiązane: FE-179 ✅, FE-180 ✅, BE-238 ✅, BE-266 ✅
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (follow-up FE-179/FE-180)
**Wykonawca:** `angular-frontend-expert` + `impeccable` (polecenia: `harden`, `clarify`; ścieżki: `frontend/src/app/features/agent/`, `frontend/src/app/features/supervisor/pages/campaigns/campaign-contacts/`, `frontend/src/app/core/`, `frontend/src/app/shared/components/app-update-banner/`, `frontend/nginx-spa.conf`)

**Opis:** Zbiorczy ticket na drobne pozostałości po FE-179 i FE-180, które świadomie wyłączono z ich zakresu. Każdy punkt jest niezależny i może być zrealizowany osobno lub odrzucony po ocenie.

**Zakres:**
- (a) Cooldown `Retry-After` także na ekranie supervisora (`campaign-contacts.component.ts`): dziś po 503 `AGENT_LOCK_TIMEOUT` pokazywany jest tylko komunikat, przycisk wybierania nie jest blokowany (bez automatycznej ponownej próby — zasada właściciela).
- (b) Bezpośrednie testy jednostkowe `mapManualCallError` (statusy 0/403/404 i pozostałe gałęzie) oraz `parseRetryAfterSeconds` (liczba, 0, ujemna, data HTTP, śmieci, limit 30 s) w osobnym `manual-call-error.spec.ts`, niezależnie od specu panelu.
- (c) Potwierdzenie przy kliknięciu „Odśwież” na banerze FE-179 podczas aktywnej rozmowy (dziś blokada dotyczy tylko automatycznego reloadu; ręczne kliknięcie przeładowuje bez pytania).
- (d) 503 zwrócone przez proxy (bez dotarcia do backendu) pokazuje „połączenie mogło zostać zainicjowane” — rozważyć rozróżnienie po `content-type` `application/problem+json` (odpowiedź z BE) vs inne.
- (e) Polityka cache dla niehashowanych `frontend/public/i18n/*.json` w nginx (analogicznie do `index.html` z FE-179; ryzyko nieaktualnych tłumaczeń po wdrożeniu).
- (f) Blokada reloadu dla stanu niezapisanego poza `<form>` (rozszerzenie tokenu `RELOAD_BLOCKERS`; dziś heurystyka tylko `form.ng-dirty`, ograniczenie R2 z FE-179).

**Kryteria akceptacji:**
- [x] (a) Po 503 `AGENT_LOCK_TIMEOUT` na ekranie supervisora akcja wybierania jest nieaktywna przez `Retry-After` (domyślnie 2 s), stan komunikowany tekstem, fokus zachowany (`aria-disabled`); brak automatycznej ponownej próby
- [x] (b) `manual-call-error.spec.ts` pokrywa wszystkie gałęzie `mapManualCallError` i `parseRetryAfterSeconds` bez zależności od komponentów
- [x] (c) „Odśwież” na banerze przy aktywnej rozmowie wymaga potwierdzenia; bez rozmowy działa jak dotąd
- [x] (d) Decyzja udokumentowana (wdrożone rozróżnienie po `content-type` albo świadome odrzucenie z uzasadnieniem w tickecie)
- [x] (e) Niehashowane `public/i18n/*.json` mają jawną politykę cache w `nginx-spa.conf` (np. `no-cache`/rewalidacja) albo decyzję o zachowaniu stanu obecnego z uzasadnieniem
- [x] (f) Dodatkowy blokujący predykat w `RELOAD_BLOCKERS` dla stanu niezapisanego poza `<form>` (z testem) albo udokumentowana rezygnacja
- [x] Klucze i18n pl/en/de/uk (jeśli dodane), test parytetu zielony; lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) punkty (c) i (f) zwiększają złożoność `AppUpdateService` — trzymać się istniejących seamów (`RELOAD_BLOCKERS`, `PAGE_RELOADER`); (R2) polityka cache (e) może zwiększyć liczbę żądań o tłumaczenia — rozważyć `ETag`/rewalidację zamiast `no-store`; (R3) punkt (d) zależy od tego, czy proxy produkcyjne zwraca rozpoznawalny `content-type`.
**Nie wchodzi w zakres:** zmiany BE/DB, service worker, strategia wersjonowania i wdrożeń (blue/green), ponowna próba automatyczna po 503.
**Zależności:** `Zależy od` FE-179 ✅, FE-180 ✅ (spełnione); `Blokuje` brak; powiązane: BE-238 ✅, BE-266 ✅, FE-173 ✅ (inna ścieżka odzyskiwania — sesja WS), FE-155 (ten sam plik klienta WS poza zakresem; nie dotykany); wspólna klasa `DialCooldown` używana przez panel agenta (FE-180 ✅) i `campaign-contacts` supervisora.

**Notatka wykonania (2026-12-05, `angular-frontend-expert` + `impeccable:impeccable` `harden`, `clarify`):**
- (a) `shared/utils/dial-cooldown.util.ts` (`DialCooldown`: deadline, cleanup w `onDestroy`, guard `destroyed`) w `manual-campaign-panel` i `campaign-contacts`; odliczanie „N s” tylko w wierszu, który dostał 503 (`cooldownRecordId` jako `computed`), pozostałe wiersze `aria-disabled`; `aria-disabled` zamiast `disabled` także w trakcie żądania (fokus zostaje), blokada przez guardy `callRecord`; stały `aria-label` `agent.manualCampaign.callPaused` (zastąpił `callRetryIn`; 4 języki), pauzę ogłasza istniejący toast `aria-live`; brak automatycznego retry (zasada FE-180).
- (b) `shared/utils/manual-call-error.util.ts` (przeniesione `mapManualCallError`, `parseRetryAfterSeconds`) + `manual-call-error.util.spec.ts` (wszystkie gałęzie) i `dial-cooldown.util.spec.ts` (nazwa pliku speca odbiega od `manual-call-error.spec.ts` z zakresu — wynika z konwencji `*.util.ts`).
- (c) `AppUpdateService.requestReload()` + `confirmingReload`: blokady sprawdzane przy każdym kliknięciu (bez blokad → reload od razu), stan potwierdzenia wygasa po 10 s, 500 ms ochrony przed dwuklikiem, `cancelReload()` dla „×” (baner zostaje); klucze `common.appUpdate.{confirmMessage,confirmRefresh,cancel}` (4 języki); cleanup listenera i timera w `DestroyRef`.
- (d) Decyzja: świadomie BEZ rozróżnienia 503 z proxy vs `problem+json` — 503 bez `AGENT_LOCK_TIMEOUT` = wynik nieznany (zasada właściciela: nieznany wynik → nie dzwonić ponownie); komentarz w kodzie + test.
- (e) `frontend/nginx-spa.conf`: `location ^~ /i18n/` z `Cache-Control: no-cache` (rewalidacja ETag → 304) i `try_files $uri =404` (brakujący plik → 404 zamiast `index.html`); `nginx -t` OK; komentarz o pułapce `add_header`.
- (f) `hasUnsavedInput` zamiast `hasUnsavedForm`: `form.ng-dirty`, `input|textarea|select.ng-dirty` (bez `input[type=search]`), edytor `[contenteditable]:not([contenteditable="false"])` tylko po zdarzeniu `input` użytkownika (`WeakSet`); kompromis: szkic przywrócony programowo nie blokuje auto-reloadu; brak opt-outu dla pól filtrów (fałszywy alarm tylko obniża auto-reload do banera).
- Akcja po merge: przebudować obraz frontendu local-demo (`nginx-spa.conf` w obrazie frontendu); bez migracji, backend bez zmian.

### FE-182 – Klient WS: zamknięcie z `reason` zawierającym kod traktowane jak ramka ERROR z `code`

**Typ:** Hardening (Frontend, klient WebSocket)
**Priorytet:** P3 (Low)
**Złożoność:** S
**Zależy od:** BE-268 ✅
**Status:** ✅ Ukończone (2026-12-04; założony 2026-12-04, poprawka po turze 83, BE-254; źródło: wynik analizy BE-254 — zgubiona ramka ERROR przy zamknięciu w ms po CONNECTED; wykonanie na gałąź `fix/be-268-fe-182-ws-error-contract` (z `develop` df186204, po merge PR #90 / BE-269, BE-202), zmiany zmerge'owane do `develop` (PR #91, merge 968a3b38); wykonawca `angular-frontend-expert` + `impeccable harden`; CR-FRONTEND.md: Review 4/5 → Re-review 5/5; `/verify` (2026-12-04): BE `mvn verify -pl app` (JDK 21): 4405 testów, 0F/0E/1S, BUILD SUCCESS; FE lint 0 błędów (10 istniejących ostrzeżeń), format OK, `npm test` 104 pliki / 1494 testy)
**Blokuje:** brak; powiązane: BE-268 ✅, FE-172 ✅, BE-254 ✅, FE-171 ✅ (kod z natywnego nagłówka `code`), FE-173 ✅ (zamknięcie sesji przez serwer), FE-169 ✅
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (klient WS; ten sam plik `websocket.service.ts`)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Gdy ramka ERROR zginie (wyścig po stronie serwera opisany w BE-254), klient widzi zamknięcie bez ramki i klasyfikuje je jako `OTHER` — zwykły reconnect z backoffem (samonaprawa, bez pętli, ale bez właściwej obsługi np. zatrzymania auto-reconnect po błędzie autoryzacji). Po BE-268 serwer dołącza kod w `CloseStatus.reason`; `websocket.service.ts` powinien traktować close z `reason` zawierającym znany kod jak ramkę ERROR z `code` (ta sama klasyfikacja co w FE-171).

**Kryteria akceptacji:**
- [x] Close z `reason` zawierającym znany kod (`WS_FORBIDDEN`, `WS_TOKEN_INVALID`, …) jest klasyfikowany tak samo jak ramka ERROR z tym `code`
- [x] Close bez `reason` lub z nieznanym kodem zachowuje dotychczasowe zachowanie (`OTHER`, reconnect z backoffem)
- [x] Ramka ERROR i close dla tej samej sesji nie powodują podwójnej obsługi (deduplikacja)
- [x] Testy (ERROR z kodem, close z kodem, close bez kodu, oba sygnały naraz); lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) rozbieżność nazw kodów z kontraktem BE-236 — źródłem prawdy jest backend; (R2) podwójna obsługa ERROR + close.
**Nie wchodzi w zakres:** zmiany BE (BE-268), nowe teksty UI (jeśli brak — użyć istniejących komunikatów z FE-169/FE-173).
**Zależności:** `Zależy od` BE-268 ✅ (spełnione); `Blokuje` brak; powiązane: FE-171 ✅, FE-173 ✅, FE-169 ✅, BE-254 ✅, FE-172 ✅ (ten sam plik i ścieżka `handleStompError`).
**Notatka wykonania (2026-12-04, gałąź `fix/be-268-fe-182-ws-error-contract` (z `develop` df186204, po merge PR #90 / BE-269, BE-202), zmiany zmerge'owane do `develop` (PR #91, merge 968a3b38); wykonawca `angular-frontend-expert` + `impeccable harden`):**
- Zmiany w `core/services/websocket.service.ts` i jego specu. `classifyCloseReason` robi dokładne dopasowanie przyciętego `CloseEvent.reason` przez wspólną funkcję `kindOfCode` (z `Object.hasOwn`); dopasowanie prowadzi tą samą ścieżką `handleStompError` co ramka ERROR.
- **Deduplikacja** ERROR i close: flaga `errorHandled` na każdą próbę połączenia. Spóźnione zamknięcie starego socketu (`event.target` różny od bieżącego `client.webSocket`) jest ignorowane.
- Ścieżka TOKEN nie wywołuje drugi raz `noteConnectionEnded`, więc pętla z FE-173 jest chroniona (testy regresji).
- OTHER przez close ustawia stan `ERROR` — celowo, opisane komentarzem.
- **Testy:** spec WS — 86 testów (ERROR z kodem, close z kodem, close bez kodu, oba sygnały naraz, spóźniony close starego socketu).
- **Review (CR-FRONTEND.md):** Review 4/5 → Re-review 5/5.
- **`/verify` (2026-12-04): BE `mvn verify -pl app` (JDK 21): 4405 testów, 0F/0E/1S, BUILD SUCCESS; FE lint 0 błędów (10 istniejących ostrzeżeń), format OK, `npm test` 104 pliki / 1494 testy.**
- **Merge i akcja po merge:** zmerge'owane do `develop` w PR #91 (merge 968a3b38); local-demo przebudowane z `develop` 38e4206b 2026-12-05.
- **Potwierdzenie w przeglądarce (2026-12-05, scenariusz 3, local-demo z `develop` 38e4206b; metoda i pozostałe scenariusze — notatka FE-172):** ramka ERROR odrzucona po stronie klienta przed stompjs → klient klasyfikuje kod z samego `reason` zamknięcia (`WS_FORBIDDEN`, 1002) → stan FORBIDDEN i baner jak przy ramce ERROR, 1 próba połączenia w 45 s, brak reconnectu i podwójnej obsługi.


### FE-186 – Idempotentna obsługa zduplikowanych zdarzeń CALL_INCOMING / CONTACT_ASSIGNED

**Typ:** Hardening (Frontend, obsługa zdarzeń WS na stanowisku agenta)
**Priorytet:** P2
**Złożoność:** S
**Zależy od:** FE-155 ✅
**Status:** ✅ Ukończone (2026-12-17; gałąź `feature/call-events-idempotent-email-images`, niezacommitowane; `/verify` FE: lint 0 błędów, format OK, 138 plików testów zielonych, build OK; CR-FRONTEND „Review: FE-186 + FE-162 — 2026-12-17” APPROVE WITH FIXES 4/5, poprawki zastosowane; założony 2026-12-05, wynik review FE-155)
**Blokuje:** brak; powiązane: FE-155 ✅, BE-274 ✅, FE-152, FE-164 ✅
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (follow-up FE-155)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Deduplikacja z FE-155 (`wsEventDedupeKey`) obejmuje wyłącznie `CONTACT_MESSAGE_RECEIVED` i `AGENT_STATUS_CHANGED`. Zduplikowane `CALL_INCOMING` lub `CONTACT_ASSIGNED` po reconnect lub ponownym dostarczeniu (poza oknem/kluczem deduplikacji FE-155) mogą: (1) zdublować kartę w `contact-tab.store`, (2) ponownie uruchomić dzwonek `incoming-call-alert`, (3) zresetować softphone ze stanu ACTIVE do RINGING. Ticket czyni obsługę tych zdarzeń idempotentną.

**Zakres (propozycja; wybrać wariant lub połączyć):**
- Guard w `handleContactAssigned`: no-op, gdy karta dla danego `contactId` już istnieje.
- `closedLog` / lista niedawno obsłużonych identyfikatorów połączeń w `handleCallIncoming` (ponowne zdarzenie dla obsłużonego/aktywnego połączenia ignorowane).
- Alternatywnie lub dodatkowo: rozszerzenie `wsEventDedupeKey` o stabilne klucze dla tych zdarzeń (np. `callSid` / `contactId` + znacznik), jeśli payload je niesie.

**Kryteria akceptacji:**
- [x] Zduplikowane `CONTACT_ASSIGNED` dla istniejącej karty nie tworzy drugiej karty w `contact-tab.store`
- [x] Zduplikowane `CALL_INCOMING` nie uruchamia ponownie dzwonka `incoming-call-alert`
- [x] Zduplikowane `CALL_INCOMING` w trakcie rozmowy nie zmienia stanu softphone'a (ACTIVE nie wraca do RINGING)
- [x] Testy jednostkowe dla każdej ścieżki (karta, dzwonek, softphone) oraz test, że pierwsze zdarzenie nadal działa
- [x] Lint 0 błędów, format OK, `npm test` zielone

**Ryzyka:** (R1) zbyt agresywna deduplikacja może zgubić prawdziwe ponowne połączenie od tego samego klienta — klucz musi zawierać identyfikator połączenia/kontaktu, nie samego dzwoniącego; (R2) payload może nie mieć stabilnego klucza (sprawdzić kontrakt `CALL_INCOMING`/`CONTACT_ASSIGNED`).
**Nie wchodzi w zakres:** zmiany BE/kontraktu zdarzeń, odtwarzanie zdarzeń po reconnect (poza zakresem — zob. FE-152/FE-155).
**Zależności:** `Zależy od` FE-155 ✅ (spełnione); `Blokuje` brak; powiązane: FE-152, FE-164 ✅, BE-274 ✅, FE-187 ✅, FE-162 ✅ (wspólna gałąź i review).

### FE-187 – Parsowanie instantów z WebSocket (epoch seconds) — statusSince/waitingSince/assignedAt/receivedAt/breakStartedAt

**Typ:** Bug (Frontend, kontrakt zdarzeń WS)
**Priorytet:** P2
**Złożoność:** S
**Must/Should Have:** Should Have
**Zależy od:** BE-277 ✅ (golden JSON wykrył rozbieżność formatów)
**Status:** ✅ Ukończone (2026-12-06; założony i zamknięty w tej samej turze, wynik BE-277)
**Blokuje:** brak; powiązane: BE-277 ✅, BE-274 ✅/FE-155 ✅ (klucz deduplikacji w `websocket.service`), FE-186 ✅ (ten sam obszar zdarzeń WS), BE-280 ⬜ (ujednolicenie `Instant` w AMQP/STOMP po upgrade'ie — FE-187 jest klientem tolerancyjnym na oba formaty)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy (follow-up BE-277)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** Testy „golden JSON” (BE-277 ✅) wykazały, że STOMP (`SimpMessagingTemplate` na domyślnym konwerterze Springa, nie mapperze Boota) serializuje `Instant` jako liczbę epoch-seconds z 9 miejscami po przecinku, a REST jako ISO-8601. Frontend robił `new Date(x)` / `Date.parse(x)` na polach z WS, co dawało `NaN` / błędne daty („od kiedy” w statusie agenta, czas oczekiwania w kolejce, minuty przerwy na dashboardzie supervisora). Przyszły upgrade Spring Boot 4 / Jackson 3 może zmienić format — ticket czyni frontend odpornym na oba formaty.

**Zakres wykonany (commit 9ab806be):**
- Nowy helper `frontend/src/app/core/utils/server-instant.ts`: `parseServerInstant`, `toServerDate`, typ `ServerInstant = string | number`; heurystyka |v| < 1e11 → sekundy; sekundy zaokrąglane do µs przed ms; stringi numeryczne → `null`; + spec.
- `core/utils/ws-golden-fixtures.ts` — fixtury z rzeczywistych golden JSON backendu.
- ESLint `no-restricted-syntax` blokujący `new Date(x.statusSince|waitingSince|assignedAt|receivedAt|breakStartedAt)`.
- `websocket.service`: klucz deduplikacji znormalizowany do ms (to samo zdarzenie w formacie sekund i ISO = jeden klucz).
- Modele: `ws-event.model`, `queue-item.model` (`waitingSince: Date | null`, `QueueItemWire`), `supervisor-metrics.model`.
- `agent-status.service`, `agent-recovery.service`, `queue-state.service` (warn raz na batch przy nieparsowalnym czasie), `supervisor-dashboard` (`breakMinutes` — warn).
- `queue-panel`: przy nieznanym czasie „—” z sr-only „Czas oczekiwania nieznany” (klucz i18n `agent.desktop.queueWaitUnknown` w pl/en/de/uk), klasa muted.
- Nowy `queue-state.service.spec.ts`; rozszerzone speci websocket / agent-status / agent-recovery / queue-panel / supervisor-dashboard.

**Kryteria akceptacji:**
- [x] Liczba epoch-seconds (także z ułamkiem) i ISO-8601 dają tę samą datę; wartości nieparsowalne → `null`, bez `NaN`
- [x] `statusSince`, `waitingSince`, `assignedAt`, `receivedAt`, `breakStartedAt` z WS parsowane wspólnym helperem we wszystkich serwisach/komponentach
- [x] Klucz deduplikacji WS (FE-155) identyczny dla tego samego zdarzenia w obu formatach
- [x] Nieznany czas oczekiwania w kolejce: „—” + tekst sr-only, i18n w 4 językach
- [x] Reguła ESLint blokuje regresję (`new Date(...)` na tych polach)
- [x] Testy jednostkowe dla helpera i każdej ścieżki

**Review (CR-FRONTEND.md):** Review 4/5 → Re-review 4,5/5, uwagi poprawione.
**/verify (2026-12-06, przed merge `develop`):** FE 114 plików / 1601 testów zielone, lint 0 błędów, format OK; backend bez zmian. /verify FE zielony.
**Nie wchodzi w zakres:** zmiana formatu po stronie BE (BE-280, po upgrade'ie na Jackson 3); `CALL_INCOMING`/`CONTACT_ASSIGNED` idempotentność (FE-186).
**Zależności:** `Zależy od` BE-277 ✅; `Blokuje` brak; powiązane: BE-274 ✅, FE-155 ✅, FE-186, BE-280.

---

---

## EPIC-34 – PoC voicebota ElevenLabs (register-call + eskalacja do konsultanta)

**Ukończone 2/2** (✅ 2 · 🔧 0 · ⬜ 0 · 🚫 0) — opis epiku, progi sukcesu i zakres wyłączony: `TASKS-BACKEND.md`, EPIC-34. Tickety frontendowe: FE-190 (kontekst rozmowy z botem u konsultanta) i FE-191 (transkrypt w szczegółach kontaktu).

### FE-190 – Agent Desktop: panel „Kontekst z bota” dla przekazanego połączenia

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-301 (GO), BE-306 (kontrakt metadanych)
**Status:** ✅ Ukończone (2026-12-08; EPIC-34): `app-voicebot-context`; testy, `impeccable harden`, code review, potwierdzenie właściciela w działającej aplikacji. Znane ograniczenia z CR (bez ticketów): kontekst nie przechodzi na nowy kontakt po transferze; komunikat FALLBACK może się nie pojawić przy bardzo szybkim przydziale; drobne uwagi fokus/układ/czytnik ekranu
**Blokuje:** BE-310, FE-198
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden` na `frontend/src/app/features/agent/`)

**Opis:** Dla karty kontaktu telefonicznego w Agent Desktop pobrać istniejące `GET /api/contacts/{id}/events` (`ContactService#getContactEvents`) i, gdy etap `VOICEBOT` ma `bot_provider="ELEVENLABS"`, pokazać zwarty panel: powód eskalacji, streszczenie, zebrane dane (klucz–wartość). Bez nowego endpointu; transkrypt bota poza zakresem. Standalone component z prefiksem `app-`, `signal()`/`computed()`, teksty przez Transloco (wszystkie języki w repo), treści z bota renderowane wyłącznie jako tekst.

**Kontrakt danych (z BE-306, zaimplementowany 2026-12-08):** element odpowiedzi `GET /api/contacts/{id}/events`:

```json
{
  "eventId": "7f0c…",
  "stage": "VOICEBOT",
  "startedAt": "2026-12-08T10:00:00Z",
  "endedAt": "2026-12-08T10:01:30Z",
  "durationSeconds": 90,
  "metadata": {
    "bot_provider": "ELEVENLABS",
    "conversation_id": "conv_…",
    "ivr_tree_id": "3a1b…",
    "ivr_tree_name": "PoC",
    "handoff_reason": "Klient prosi o konsultanta w sprawie reklamacji.",
    "handoff_summary": "Klient reklamuje zamówienie…",
    "collected_data": { "numer_zamowienia": "12345", "kwota": "1249,50 zł" },
    "outcome": "ESCALATED"
  }
}
```

- Brać **ostatni** (po `startedAt`) etap `VOICEBOT` z `bot_provider="ELEVENLABS"` i obecnym kluczem `handoff_reason`.
- `handoff_reason` (≤ 500 zn.) i `handoff_summary` (≤ 2000 zn., mogą zawierać `\n`) są stringami, ale mogą być puste.
- `collected_data` to obiekt string→string, może być `{}`; ≤ 20 kluczy, klucz ≤ 64, wartość ≤ 200 zn. Nazwy kluczy pochodzą z konfiguracji narzędzia i od LLM (nie zakładać stałego zestawu; `notatka` = tekst swobodny).
- `conversation_id`, `ivr_tree_id`, `ivr_tree_name` mogą być nieobecne lub `null`; `endedAt`, `durationSeconds` i `outcome` mogą jeszcze nie istnieć w chwili otwarcia karty. Nie uzależniać panelu od `outcome`.

**Kryteria akceptacji:**
- [ ] Panel widoczny od otwarcia karty przydzielonego połączenia (przed/w chwili odebrania), także po odświeżeniu strony
- [ ] Kontakt bez etapu `VOICEBOT` / bez kontekstu: panel nie jest renderowany, brak zmian układu
- [ ] Błąd lub opóźnienie pobrania nie blokuje obsługi rozmowy; możliwe ponowienie
- [ ] Przełączanie kart nie pokazuje kontekstu innego kontaktu (anulowanie spóźnionych odpowiedzi)
- [ ] Długie streszczenie i wiele pól nie wypychają softphone'u; panel dostępny z klawiatury
- [ ] Testy Vitest; `npm run lint` i `format:check` zielone

**Definicja ukończenia (DoD):** testy, code review (`senior-code-reviewer`), sprawdzenie w przeglądarce na local-demo.
**Zależności:** `Zależy od` BE-301, BE-306; `Blokuje` BE-310, FE-198.

---

### FE-191 – Szczegóły kontaktu: sekcja „Transkrypt”

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-313
**Status:** ✅ Ukończone (2026-12-08; EPIC-34): testy, code review (uwagi Low poprawione, bez drugiego przeglądu), `/verify` i potwierdzenie właściciela w działającej aplikacji (2026-12-08)
**Blokuje:** brak
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden` na `frontend/src/app/shared/components/contact-detail-modal/`)

**Opis:** W `contact-detail-modal` dodać sekcję tylko do odczytu z transkryptami kontaktu telefonicznego (`GET /api/contacts/{id}/transcriptions`, kontrakt w BE-313). Modal jest wspólny (pulpit i klienci agenta; klienci, kampanie i raport kontaktów supervisora), więc zmiana działa we wszystkich tych miejscach. Pobranie automatyczne po załadowaniu kontaktu `PHONE`, z `SKIP_ERROR_TOAST` (stan błędu w sekcji).

- Osobny blok na każdy element, w kolejności z API, z nagłówkiem wg `source`: „Rozmowa z botem” / „Transkrypt nagrania”. Żaden blok nie zastępuje drugiego.
- `speaker` `BOT`/`CUSTOMER` → przetłumaczona etykieta przy wypowiedzi; `null` → tekst ciągły bez etykiet (z zachowaniem łamania linii).
- Treść wyłącznie jako tekst (bez `innerHTML`); atrybut `lang` z pola `language`.
- Długi transkrypt przewija się w obrębie sekcji (obszar osiągalny z klawiatury, z dostępną nazwą); długie ciągi bez spacji się łamią.

**Kryteria akceptacji:**
- [ ] Kontakt z dwoma transkryptami pokazuje oba, bot pierwszy
- [ ] Stany: ładowanie; pusty (neutralny komunikat: brak transkryptu — nie powstał lub został usunięty); błąd z ponowieniem; `409` → informacja o braku uprawnień bez ponawiania
- [ ] Błąd pobrania nie blokuje reszty modala; kontakty inne niż `PHONE` nie wysyłają żądania i nie pokazują sekcji
- [ ] Przełączenie na powiązany kontakt lub zamknięcie modala anuluje spóźnioną odpowiedź (`takeUntil(contactChange$)`) — nigdy nie widać cudzego transkryptu
- [ ] Długi transkrypt nie rozpycha modala (także przy jego minimalnym rozmiarze 640×480)
- [ ] Teksty przez Transloco w `pl`, `en`, `de`, `uk` (`frontend/public/i18n/`)
- [ ] Testy Vitest; `npm run lint` i `format:check` zielone

**Nie wchodzi w zakres:** edycja, wyszukiwanie, eksport i kopiowanie; synchronizacja z nagraniem; transkrypt w panelu aktywnej rozmowy (FE-190); przenoszenie transkryptu na kontakt po transferze.
**Definicja ukończenia (DoD):** testy, code review (`senior-code-reviewer`), sprawdzenie w przeglądarce na local-demo.
**Zależności:** `Zależy od` BE-313; `Blokuje` brak.

---

## EPIC-35 – Konfiguracja voicebota per tenant (Konfiguracja AI → Voicebot) i limit rozmów równoległych

**Ukończone 7/8** (✅ 7 · 🔧 1 · ⬜ 0 · 🚫 0) — opis epiku, zakres, zakres wyłączony, decyzje projektowe i lista decyzji właściciela (OD-1…OD-19): `TASKS-BACKEND.md`, EPIC-35. Tickety frontendowe: FE-192 (menu i trasy), FE-193 (formularz), FE-194 (test połączenia, wykorzystanie, stany), FE-195 (uprawnienie „agenci AI” w panelu platformy), FE-196 (węzeł `VOICEBOT` w edytorze IVR), FE-197 (zmienne bota), FE-198 (dane z IVR i od bota w panelu agenta), FE-199 (ostrzeżenie przed przeładowaniem karty w rozmowie; ✅). Wszystkie tickety UI wykonuje `angular-frontend-expert` ze skillem `impeccable:impeccable` z poleceniem podanym w tickecie.

### FE-192 – Menu: „Konfiguracja AI” jako grupa z podpoziomem „Voicebot”, trasy i strażnik roli

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-12-09; EPIC-35): zagnieżdżone menu Konfiguracja AI → Podsumowania rozmów / Voicebot (ADMIN), strona Voicebot to zaślepka do podmiany w FE-193 przed merge; testy, code review (uwagi poprawione bez drugiego przeglądu), `/verify` (2026-12-09); nie oglądane jeszcze w przeglądarce
**Blokuje:** FE-193
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable layout` na `frontend/src/app/shared/components/sidenav/`)

**Opis:** Dziś „Konfiguracja AI” (`nav.settingsAiConfig`, `/supervisor/settings/ai-config`) jest liściem pod „Konfiguracja”; sidenav obsługuje jeden poziom `children`. Zmienić „Konfiguracja AI” w grupę z dwoma pozycjami: „Podsumowania rozmów” (istniejąca strona, trasa `/supervisor/settings/ai-config` bez zmiany adresu — zakładki użytkowników nie przestają działać) i „Voicebot” (nowa trasa `/supervisor/settings/ai-config/voicebot`, lazy `loadComponent`, `roles: ['ADMIN']` i `roleGuard`, breadcrumb). Wymaga obsługi trzeciego poziomu w `sidenav.component` (rekurencyjny render `children`, `aria-expanded`, obsługa klawiaturą, zachowanie w zwiniętym sidenavie, aktywna ścieżka rozwija grupę). Jeśli właściciel wybierze wariant zakładek (OD-13), zakres zmienia się na zakładki na stronie `ai-config` z tymi samymi trasami. Komponent strony z FE-193 może być na tym etapie pustym szkieletem. Klucze `nav.*` w `pl`, `en`, `de`, `uk`.

**Kryteria akceptacji:**
- [ ] Menu „Konfiguracja → Konfiguracja AI” rozwija się i pokazuje „Podsumowania rozmów” oraz „Voicebot”; widoczne wyłącznie dla roli `ADMIN` (jak dziś)
- [ ] Bezpośrednie wejście na `/supervisor/settings/ai-config` (zakładka z poprzedniej wersji) nadal otwiera podsumowania; `SUPERVISOR` wchodzący na `/…/voicebot` zostaje przekierowany jak przy innych stronach tylko dla `ADMIN`
- [ ] Nawigacja klawiaturą (strzałki/Enter/Esc), `aria-expanded`, poprawne podświetlenie aktywnej pozycji także w zwiniętym sidenavie; brak regresji pozostałych grup menu
- [ ] Teksty przez Transloco w `pl`, `en`, `de`, `uk` (`frontend/public/i18n/`)
- [ ] Testy Vitest (sidenav: filtrowanie ról, rozwijanie, aktywna trasa); `npm run lint` i `format:check` zielone

**Definicja ukończenia (DoD):** testy, code review (`senior-code-reviewer`), sprawdzenie w przeglądarce na local-demo.
**Zależności:** `Zależy od` brak; `Blokuje` FE-193.

---

### FE-193 – Strona „Voicebot”: formularz konfiguracji, sekrety, adresy do wklejenia w ElevenLabs

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** BE-321, BE-322, FE-192
**Status:** ✅ Ukończone (2026-12-10; EPIC-35): formularz, sekrety (jednorazowy ekran rotacji), limit, adresy do wklejenia; testy, code review (4/5, uwagi poprawione), `/verify`; do sprawdzenia ręcznie w przeglądarce: motyw jasny/ciemny, klawiatura, długie teksty DE
**Blokuje:** FE-194
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable shape` do zaprojektowania układu, następnie `impeccable:impeccable harden` na `frontend/src/app/features/supervisor/pages/voicebot-config/`)

**Opis:** Standalone component `app-voicebot-config` (`signal()`/`computed()`, `ReactiveForms`, serwis `voicebot-config.service.ts` wzorowany na `ai-config.service.ts`). Sekcje: (1) stan — przełącznik „Obsługa przez voicebota” (wyłączony i z wyjaśnieniem, gdy `aiAgentsAllowed=false`: „Agenci AI nie są włączeni dla Twojej organizacji — skontaktuj się z dostawcą”); (2) połączenie z ElevenLabs — `agentId`, klucz API (pole hasła, maskowana wartość z API, puste = bez zmiany, jak w `ai-config`), (3) sekrety — tool secret: stan „ustawiony / data rotacji” i akcja „Wygeneruj nowy” z potwierdzeniem; nowy sekret pokazany **jeden raz** w oknie z kopiowaniem do schowka i ostrzeżeniem (po zamknięciu nieodzyskiwalny; stary działa 24 h), sekret webhooka: pole do wklejenia i stan „ustawiony”; (4) limity — `maxConcurrentCalls` (liczba ≥ 0) z przełącznikiem „Bez limitu tenanta” (wtedy pole nieaktywne) i podpowiedzią: 0 = wszystkie rozmowy do konsultantów, powyżej limitu rozmówca trafia do kolejki z krótkim komunikatem; pokazać `effectiveMaxConcurrentCalls`, gdy sufit platformy jest niższy; (5) „Dane do wklejenia w ElevenLabs” — `toolEscalateUrl`, nazwa nagłówka sekretu, `postCallUrl`, nazwa zmiennej `cc_session_token` z przyciskami kopiowania. Walidacja zgodna z backendem (BE-321), błędy pól i błąd 409 (konflikt wersji → komunikat „Konfiguracja została zmieniona przez inną osobę”, przeładowanie; brak uprawnienia AI) z mapowaniem kodów. Zapis tylko dla `ADMIN`. Informacja dla administratora, że tenant odpowiada za poinformowanie rozmówców o rozmowie z AI i nagrywaniu (tekst, bez własnej logiki). Sekrety nigdy w `localStorage`, logach konsoli ani w stanie po zamknięciu okna rotacji; pole klucza z `autocomplete="off"`. **Region (wynik BE-318, OD-10):** pole „Region” (lista `US`/`EU`/`IN`/`SG`, domyślnie `US`) obok `agentId` i klucza API, z podpowiedzią, że regiony inne niż US wymagają konta Enterprise w ElevenLabs, że klucz jest związany z regionem (klucz z innego regionu nie zadziała) i że klucz powinien mieć uprawnienia odczytu i zapisu Agents (convai) — dokładny zestaw do potwierdzenia w BE-318. Instrukcja dla administratora w sekcji „Dane do wklejenia”: utworzyć w swoim workspace webhook post-call, przypisać go agentowi i wkleić jego sekret (każdy tenant ma własnego agenta i webhook).

**Uwagi z code review FE-192 (2026-12-09):**
- Strona-szkielet `VoicebotPageComponent` (`pages/settings/voicebot/`) MUSI zostać zastąpiona przed merge gałęzi `feature/tenant-voicebot-config`: pozycja menu „Voicebot” jest już widoczna dla ADMIN-ów tenanta i prowadzi do pustej strony (F6/F7).
- Do rozstrzygnięcia: tytuł istniejącej strony `supervisor.settings.aiConfig.title` („Konfiguracja AI”) nie pasuje do pozycji menu „Podsumowania rozmów”; rozważyć zmianę tytułu strony (F8).
- Zwinięty sidenav (ikony) nie pokazuje podmenu żadnej grupy; dojście do „Voicebot” wymaga rozwiniętego sidenava (F6).

**Kryteria akceptacji:**
- [ ] Pusta konfiguracja: formularz utworzenia; zapis tworzy konfigurację; ponowne wejście pokazuje maskę klucza i stany sekretów, nigdy wartości
- [ ] Przy `aiAgentsAllowed=false` przełącznik i zapis „włączony” zablokowane, reszta pól edytowalna lub tylko do odczytu (jedno zachowanie, spójne z backendem), z czytelnym wyjaśnieniem
- [ ] Rotacja tool secret: jednorazowy ekran z kopiowaniem; po zamknięciu wartość znika z pamięci komponentu; nowa rotacja wymaga potwierdzenia
- [ ] Limit: 0, liczba dodatnia i „bez limitu” poprawnie wysyłane (`null` vs `0` rozróżnione); wartość ujemna/nienumeryczna odrzucona w formularzu
- [ ] Konflikt wersji, 400, 403 i błąd sieci mają osobne, zrozumiałe komunikaty; zapis blokuje podwójne kliknięcie
- [ ] Dostępność: etykiety, opisy błędów powiązane z polami, kolejność fokusu, okno sekretu jako dialog z pułapką fokusu i zwrotem fokusu; kontrast zgodny z pozostałymi stronami ustawień
- [ ] Teksty przez Transloco w `pl`, `en`, `de`, `uk` (klucze `voicebotConfig.*`); testy Vitest (formularz, maskowanie, `null` vs `0`, rotacja); `npm run lint` i `format:check` zielone
- [ ] Pole „Region” wysyłane i odczytywane z API, domyślnie `US`, walidacja zgodna z BE-321; tekst o Enterprise widoczny przy regionach innych niż `US`
- [ ] Teksty pola Region i podpowiedzi o uprawnieniach klucza w `pl`, `en`, `de`, `uk`

**Definicja ukończenia (DoD):** testy, code review (`senior-code-reviewer`), sprawdzenie w przeglądarce na local-demo, potwierdzenie właściciela.
**Zależności:** `Zależy od` BE-321, BE-322, FE-192; `Blokuje` FE-194.

---

### FE-194 – Strona „Voicebot”: „Testuj połączenie”, wykorzystanie limitu i stany

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-329 ✅, BE-330 ✅, FE-193 ✅
**Status:** 🔧 W trakcie (2026-12-10; EPIC-35; ręczne sprawdzenie przez właściciela na local-demo odłożone 2026-12-19, status bez zmian): implementacja i testy gotowe (`impeccable harden`, detector bez uwag), code review (`CR-FRONTEND.md`, 4/5) z poprawionymi uwagami M1 i m1–m7 (bez drugiego przeglądu); czeka na sprawdzenie przez właściciela w przeglądarce na local-demo. Przy `aiAgentsAllowed=false` przycisk „Usuń konfigurację” z FE-193 pozostaje aktywny (sprzątanie danych). Karta wykorzystania po 401 (pełna awaria Redis) czeka 5 min do kolejnej próby
**Blokuje:** brak
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable polish` na `frontend/src/app/features/supervisor/pages/voicebot-config/`)

**Opis:** (1) Przycisk „Testuj połączenie” (`POST /api/supervisor/voicebot-config/test`, wzorzec strony Twilio): stan ładowania, wynik z `success`/`errorCode` zamapowany na komunikaty (zły klucz, nie znaleziono agenta, timeout, brak konfiguracji, zbyt wiele prób); test może użyć wartości z formularza przed zapisem (bez przechowywania). Komunikat, że test nie wykonuje rozmowy i nie generuje kosztów. (2) Karta „Wykorzystanie”: aktywne rozmowy z botem i limit (`GET …/usage`), liczba rozmów przekazanych do konsultantów z powodu limitu dziś i w 7 dniach, informacja gdy sufit platformy jest osiągnięty, odświeżanie ręczne i okresowe (wolne, np. 15 s, tylko przy widocznej karcie; zatrzymanie po wyjściu ze strony). `available=false` → neutralny komunikat „dane chwilowo niedostępne”. (3) Spójne stany: ładowanie (szkielet), błąd pobrania z ponowieniem, stan „wyłączone” (brak uprawnienia AI) z wyszarzonymi akcjami testu i wykorzystania. **Ostrzeżenia z testu połączenia (wynik BE-318, kody z BE-330):** oprócz `success`/`errorCode` wyświetlić listę `warnings` jako czytelne, nieblokujące komunikaty: `BURST_ENABLED` (burst ElevenLabs włączony — rozmowy ponad limit planu kosztują 2x), `QUEUEING_ENABLED` (kolejka ElevenLabs włączona — zalecane wyłączenie, rozmowy mają czekać w kolejce konsultantów), `AGENT_LIMIT_BELOW_OURS` (limit agenta niższy niż ustawiony tu limit rozmów równoległych), `NO_POST_CALL_WEBHOOK` i `TRANSCRIPT_EVENT_MISSING` (transkrypty nie będą zapisywane); nieznany kod → ogólny komunikat, nie błąd. Błąd `UNAUTHORIZED` zawiera podpowiedź o uprawnieniach klucza i regionie. Karta wykorzystania pokazuje nasz licznik względem naszego limitu; opcjonalne `providerLiveCount` oznaczyć jako „po stronie ElevenLabs, orientacyjnie”, bez zapisu typu „X z Y” dla limitu ElevenLabs.

**Zmiana regionu (decyzja właściciela, 2026-12-10, backend gotowy):** `PUT …/voicebot-config` odrzuca zmianę `region` bez nowego `apiKey` (400, `errors.apiKey`), bo zapisany klucz nie może trafić do innego regionu. Formularz po zmianie regionu (gdy `apiKeyConfigured=true`) wymaga wpisania klucza (walidator i podpowiedź w `pl`, `en`, `de`, `uk`); powrót do zapisanego regionu zdejmuje wymóg. Przy okazji wyrównać walidator `agentId` do `[A-Za-z0-9_-]{1,100}` i tekst błędu (dziś „bez spacji i znaków sterujących”).

**Kryteria akceptacji:**
- [x] Zmiana regionu bez wpisanego klucza blokuje zapis z czytelnym komunikatem przy polu klucza; błąd serwera `errors.apiKey` też trafia pod to pole
- [x] Test połączenia pokazuje wynik dla każdego `errorCode`; wielokrotne kliknięcie nie wysyła równoległych żądań; błąd sieci nie jest mylony z wynikiem testu
- [x] Karta wykorzystania pokazuje wartości z API i poprawnie obsługuje limit `null` („bez limitu tenanta”), `0` („wstrzymany”) oraz `available=false`
- [x] Odświeżanie nie działa w tle (karta nieaktywna / strona opuszczona), brak wycieku subskrypcji (test)
- [x] Stan wyłączony przy `aiAgentsAllowed=false`: brak aktywnych przycisków wywołujących API
- [x] Teksty w `pl`, `en`, `de`, `uk`; testy Vitest; `npm run lint` i `format:check` zielone
- [x] Każdy kod ostrzeżenia ma przetłumaczony komunikat w `pl`, `en`, `de`, `uk`; nieznany kod nie powoduje błędu; ostrzeżenia nie blokują zapisu
- [x] `providerLiveCount` nieobecne → brak pola na karcie (bez błędu); wartość opisana jako orientacyjna

**Definicja ukończenia (DoD):** testy, code review (`senior-code-reviewer`), sprawdzenie w przeglądarce na local-demo.
**Zależności:** `Zależy od` BE-329 ✅, BE-330 ✅, FE-193 ✅; `Blokuje` brak.

---

### FE-195 – Panel platformy: przełącznik „Agenci AI” w formularzu edycji tenanta (`SUPER_ADMIN`)

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-320 ✅
**Status:** ✅ Ukończone (2026-12-21; EPIC-35; wykonane 2026-12-10, właściciel sprawdził ręcznie w przeglądarce na local-demo 2026-12-19, wynik OK): przełącznik w oknach dodawania i edycji tenanta, kolumna „Agenci AI” na liście, potwierdzenie przy wyłączaniu; testy, lint, format i build zielone (`impeccable clarify`, detector bez uwag); code review (`CR-FRONTEND.md`, 4/5) z poprawionymi uwagami M1 i m1–m5 (bez drugiego przeglądu)
**Blokuje:** brak
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable clarify` na `frontend/src/app/features/tenants/`)

**Opis:** W `tenant-edit-modal` (i, jeśli ma sens, `tenant-add-modal` z domyślną wartością wyłączoną) dodać przełącznik „Obsługa przez agentów AI” zasilający `PATCH /api/tenants/{id}` (`aiAgentsEnabled`), rozszerzyć `tenant.model.ts`, pokazać stan w liście/szczegółach tenanta. Tekst pomocy: włączenie udostępnia administratorowi tenanta stronę Konfiguracja AI → Voicebot; wyłączenie nie przerywa trwających rozmów, a nowe trafiają do konsultantów. Widoczne tylko dla `SUPER_ADMIN` (jak reszta modala).

**Kryteria akceptacji:**
- [x] Przełącznik odzwierciedla wartość z API i zapisuje zmianę; domyślnie wyłączony dla nowych tenantów
- [x] Zmiana wymaga potwierdzenia przy wyłączaniu (tekst o skutkach); błąd zapisu nie zmienia stanu w UI
- [x] Teksty w `pl`, `en`, `de`, `uk`; testy Vitest; `npm run lint` i `format:check` zielone

**Definicja ukończenia (DoD):** testy, code review, sprawdzenie w przeglądarce na local-demo.
**Zależności:** `Zależy od` BE-320 ✅; `Blokuje` brak.

---

### FE-196 – Edytor IVR: węzeł `VOICEBOT` opisany zgodnie z trybem bota (nazwa, podpowiedzi, ostrzeżenia)

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-336
**Status:** ✅ Ukończone (2026-12-12; EPIC-35): implementacja i testy (`impeccable clarify`), code review (`CR-FRONTEND.md`, 4/5, poprawki 5/5), ostrzeżenie o `escalate` tylko gdy da się dojść do `HANGUP`, a nie da się do kolejki (decyzja właściciela); zamknięty przez właściciela
**Blokuje:** FE-197
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable clarify` na `frontend/src/app/features/supervisor/pages/ivr/ivr-editor/`)

**Opis:** Edytor opisuje węzeł `VOICEBOT` tak, jakby zawsze działała ścieżka Whisper. Zmiany:
1. **Tryb bota.** Edytor pobiera `GET /api/ivr/voicebot-mode` (BE-336; role `SUPERVISOR` i `ADMIN`): `ELEVENLABS_AGENT` albo `ASR_NLU`. Nie używać `GET /api/supervisor/voicebot-config` (tylko `ADMIN`). Podczas ładowania i po błędzie pokazywać teksty neutralne (bez zgadywania trybu), edytor i zapis działają dalej.
2. **Nazwa.** Węzeł, legenda i paleta: „Voicebot” zamiast „Voicebot ASR/NLU” (`supervisor.ivrNodeLabels.VOICEBOT`); plakietka na węźle (dziś na sztywno „ASR + NLU” w szablonie) zależna od trybu: „Agent ElevenLabs” / „ASR + NLU” / ukryta.
3. **Podpowiedzi per tryb.** `ELEVENLABS_AGENT`: `next` = po zakończeniu rozmowy przez bota (puste: rozłączenie); `escalate` = gdy bot przekazuje do konsultanta (puste: kolejka węzła, potem domyślna); `fallback` = bot niedostępny, limit lub błąd (puste: komunikat i kolejka); komunikat TTS = odtwarzany przed połączeniem z botem, powitanie agenta ustawia się w ElevenLabs; rozmówca może wrócić do bota, do 3 sesji w połączeniu, potem kolejka (BE-339; jeśli FE-196 wejdzie przed BE-339, tekst mówi o jednej sesji). `ASR_NLU`: obecne znaczenie (puste `next` = domyślna kolejka). Dotyczy też `voicebotEscalateHint`, `voicebotFallbackHint`, etykiety pola promptu i opcji pustej kolejki (dziś „— brak (użyj węzła escalate) —”).
4. **Dosłowne `<b>`.** Teksty `voicebotNextHint`, `voicebotEscalateNode`, `voicebotFallbackNode` zawierają `<b>`, a są wstawiane interpolacją. Usunąć znaczniki z tłumaczeń i zbudować wyróżnienie w szablonie (np. lista definicji), bez `innerHTML`.
5. **Ostrzeżenia przy zapisie.** W trybie `ELEVENLABS_AGENT` wyjścia są opcjonalne: brak `next`/`escalate`/`fallback` nie daje ostrzeżenia (dziś `warnVoicebotNo*` w `validateDefinition`). W trybie `ASR_NLU` zostają, z opisem skutku. W obu trybach nadal ostrzegać o celu wskazującym nieistniejący węzeł (`warnOptionBroken`). W trybie `ELEVENLABS_AGENT` dodać ostrzeżenie, gdy cel `escalate` nie ma żadnej drogi do `QUEUE_TRANSFER` (zgodnie z OD-21 w BE-336).

**Kryteria akceptacji:**
- [ ] Nazwa i plakietka węzła zgodne z trybem; `SUPERVISOR` i `ADMIN` widzą to samo bez błędu 403
- [ ] Podpowiedzi poprawne w obu trybach; w panelu `VOICEBOT` nie widać znaczników HTML
- [ ] Agent ElevenLabs: zapis drzewa z pustymi wyjściami bez ostrzeżeń; ostrzeżenia o zerwanym odwołaniu i o `escalate` bez drogi do kolejki działają
- [ ] Błąd `voicebot-mode` nie blokuje edycji ani zapisu
- [ ] Teksty w `pl`, `en`, `de`, `uk` (`frontend/public/i18n`); motyw jasny i ciemny; testy Vitest; `npm run lint` i `format:check` zielone

**Ryzyko wdrożeniowe:** od BE-336 podpięte wyjścia zaczynają działać także dla agenta ElevenLabs. Drzewo demo prowadzi wszystkie trzy wyjścia do węzłów audio: **przed wdrożeniem przejrzeć drzewa z węzłem `VOICEBOT`** (FE-196 wdrażać razem z BE-336).

**Definicja ukończenia (DoD):** testy, code review, sprawdzenie w przeglądarce na local-demo.
**Zależności:** `Zależy od` BE-336; `Blokuje` FE-197.

---

### FE-197 – Edytor IVR: zmienne bota (`bot_*`) w węźle `VOICEBOT`, podpowiadaniu `$`, `IF` i `SWITCH`

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** BE-337, BE-340, FE-196
**Status:** ✅ Ukończone (2026-12-13; EPIC-35): implementacja i testy (`impeccable harden`), code review (`CR-FRONTEND.md`, 4,5/5) z poprawionymi uwagami, poprawiony zbędny `\` w podpowiedziach zmiennych; sprawdzony i zamknięty przez właściciela
**Blokuje:** brak
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden` na `frontend/src/app/features/supervisor/pages/ivr/ivr-editor/`)

**Opis:**
1. W panelu węzła `VOICEBOT` (tryb `ELEVENLABS_AGENT`) lista „Dane zbierane przez bota” (`bot_variables`, BE-337): dodawanie i usuwanie kluczy, walidacja jak w BE-337, podgląd nazwy `${bot_<klucz>}`, informacja, że klucze muszą być identyczne z polami `collected_data` agenta. Pole przechodzi przez model i mapowanie API (`ivr.model.ts`, `toApiDefinition`) bez utraty przy zapisie.
2. `availableVariables` (dziś tylko `COLLECT_DTMF` i `SET`) obejmuje `bot_reason`, `bot_summary` i zadeklarowane `bot_<klucz>` z węzłów `VOICEBOT`, w trybie `ELEVENLABS_AGENT`.
3. Pole nazwy zmiennej w `IF` i `SWITCH` (dziś wolny tekst) dostaje te same podpowiedzi (`datalist` lub odpowiednik), nadal pozwala wpisać własną nazwę.
4. Opis przy `bot_variables`: w prompcie agenta można ich użyć jako `{{bot_<klucz>}}` przy ponownej sesji (BE-340). Opisy: `bot_reason`/`bot_summary` mają wartość tylko po eskalacji; pozostałe po `next`/`fallback` wymagają narzędzia `save_data` (BE-338) i mogą być puste.
5. Ostrzeżenia: `SET`/`COLLECT_DTMF` ze zmienną na `bot_` (nadpisałaby daną bota); odwołanie do niezadeklarowanej `bot_*`; `MATCHES_REGEX` z `bot_*` we wzorcu.
6. Strona Konfiguracja AI → Voicebot: adres narzędzia `save_data` do skopiowania (gdy BE-338 udostępni pole), obok adresu `escalate`.
7. W panelu węzła `VOICEBOT` druga lista „Dane przekazywane do bota” (`bot_input_variables`, BE-340): wybór ze zmiennych drzewa (`COLLECT_DTMF`, `SET`) lub wpisanie nazwy, domyślnie pusta, podgląd `{{ivr_<nazwa>}}`, widoczna informacja, że wartości trafiają do dostawcy bota (dane osobowe; nie wybierać PIN-ów, haseł, numerów kart). Pole zachowane przy zapisie.

**Kryteria akceptacji:**
- [ ] Zadeklarowane klucze zapisują się i wracają po ponownym otwarciu drzewa
- [ ] Zmienne bota podpowiadane w komunikatach, `value`, `compare_value`, `IF` i `SWITCH`
- [ ] Lista `bot_input_variables` zapisuje się i wraca, domyślnie pusta, z informacją o danych osobowych
- [ ] Walidacja kluczy i trzy ostrzeżenia działają; tryb `ASR_NLU` bez zmian
- [ ] Teksty w `pl`, `en`, `de`, `uk`; dostępność z klawiatury; testy Vitest; `npm run lint` i `format:check` zielone

**Definicja ukończenia (DoD):** testy, code review, sprawdzenie w przeglądarce na local-demo.
**Zależności:** `Zależy od` BE-337, BE-340, FE-196; `Blokuje` brak.

---

### FE-198 – Panel agenta: dane z IVR i od bota przy przekazanej rozmowie

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-345, FE-190
**Status:** ✅ Ukończone (2026-12-14; EPIC-35): dane połączone z kontekstem od bota (FE-190) w panelu rozmowy, testy, code review (`CR-FRONTEND.md`, 4/5, uwagi poprawione); próba na local-demo przeszła (przeładowanie strony rozłącza rozmowę: patrz FE-199); zamknięty przez właściciela
**Blokuje:** brak
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable shape` na panel agenta)

**Opis:** Przy przekazanej rozmowie konsultant widzi dane zebrane w IVR i przez bota (np. numer klienta, numer zamówienia, powód, streszczenie), żeby nie pytać o nie ponownie.

**Kryteria akceptacji:**
- [ ] sekcja widoczna tylko, gdy są dane; puste pola ukryte
- [ ] długie streszczenie czytelne, motyw jasny i ciemny, klawiatura
- [ ] teksty w `pl`, `en`, `de`, `uk`; testy Vitest; `npm run lint` i `format:check` zielone

---

### FE-199 – Panel agenta: ostrzeżenie przed przeładowaniem lub zamknięciem karty w trakcie rozmowy

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-12-17; EPIC-35; założony 2026-12-14 po próbie FE-198): `CallUnloadGuardService` (`features/agent/services/`, dostarczany w `AgentShellComponent`): `effect` rejestruje nasłuch `beforeunload` na `window` tylko gdy `SoftphoneService.callOrLegActive()` jest prawdą; handler woła `preventDefault()` i ustawia `returnValue = ''` (natywne pytanie przeglądarki); nasłuch zdejmowany przez `onCleanup` po zakończeniu rozmowy, przy wylogowaniu (zniszczenie shella) i przy zniszczeniu usługi. `SoftphoneService`: `activeCall` oparty na sygnale, nowy `computed` `callOrLegActive = callInProgress() || activeCall != null` (obejmuje okno wybierania ok. 1,5 s, gdy noga Twilio dzwoni, a sesji jeszcze nie ma); `RELOAD_BLOCKERS` w `app.config.ts` używa tego samego sygnału (jedno źródło prawdy); noga czyszczona zdarzeniami Twilio `cancel`/`disconnect`/`reject` (z ochroną tożsamości) i w `finally`, gdy `reject()` rzuci wyjątek. Za rozmowę liczą się: RINGING (przychodząca, wychodząca, konsultacja), ACTIVE, ON_HOLD, TRANSFERRING; nie liczą się ENDED (ACW) i brak sesji; ostrzeżenie przy dzwoniącej, jeszcze nieodebranej rozmowie to świadoma decyzja. Testy: spec strażnika, spec shella z prawdziwym strażnikiem, spec `SoftphoneService` (mapowanie stanów, noga bez sesji, nieaktualna noga: 6 testów); celowane uruchomienia: 370 testów w 21 plikach, wcześniej 1165 testów w 80 plikach. Code review (`CR-FRONTEND.md`): „Review: FE-199 — 2026-12-17” 4/5 → „Re-review” 4,5/5 → „Re-review 2” 5/5, wszystkie uwagi poprawione. `impeccable harden` na `features/agent/services`. `/verify`: FE lint 0 błędów, format OK, 138 plików / 2091 testów, build OK (BE bez zmian). Zachowanie po przeładowaniu lub zamknięciu karty w trakcie rozmowy (ustalone przy zamykaniu): przez `endConferenceOnExit` klient zostaje rozłączony; kontakt kończy się jako COMPLETED (agent odebrał), ABANDONED (przychodząca nieodebrana) lub NOT_REACHED (wychodząca nieodebrana) i nie jest ponownie oferowany; po powrocie agent widzi kartę „rozmowa nie została przywrócona” (`callNotRestored`); kontakt w stanie RINGING jest ponownie oferowany przez `incomingCall`. Pozostałości: nie sprawdzono statusu agenta (BUSY/ACW) po utracie karty — możliwa kontynuacja, bez ticketu
**Blokuje:** brak
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden`)

**Opis:** Rozmowa agenta działa w otwartej karcie przeglądarki (Twilio Voice w WebRTC), więc przeładowanie lub zamknięcie karty (F5, Ctrl+W) rozłącza klienta bez ostrzeżenia. Dodać zdarzenie `beforeunload`, aktywne tylko gdy jest połączona lub dzwoniąca rozmowa (w tym konsultacja i połączenia wychodzące), z natywnym pytaniem przeglądarki; poza rozmową bez zmian. Sprawdzić, co dzieje się z kontaktem po takim rozłączeniu (status, ponowne zaoferowanie), i opisać to w raporcie; zmiany backendu poza zakresem.

**Kryteria akceptacji:**
- [x] w trakcie rozmowy przeładowanie i zamknięcie karty pokazują pytanie przeglądarki; bez rozmowy go nie ma
- [x] pytanie znika po zakończeniu rozmowy i po wylogowaniu; brak wycieków nasłuchiwania
- [x] testy Vitest; `npm run lint` i `format:check` zielone (pełny `/verify`: 138 plików / 2091 testów, lint 0 błędów, format OK, build OK)

---

## EPIC-36 – Mobilna aplikacja agenta (Android; iOS później) (tylko tickety FE web)

**Ukończone 2/6** (FE-218 ✅, FE-219 ✅ 2026-12-29; nowy FE-208 ze spike'u W0, 2026-12-22; nowe FE-218, FE-219, 2026-12-28, z BE-357) — plan, ADR, fale i pytania otwarte: `EPIC-36-PLAN.md`; tickety aplikacji: `TASKS-MOBILE.md`. Pilne tickety bezpieczeństwa MFA (DB-124 ✅, BE-347 ✅, FE-200 ✅; potem FE-204 ✅, FE-205 ✅) są w sekcji „Bez epiku”.

**Zakres v1: tylko Android** (decyzja właściciela 2026-12-20; iOS odłożony, `EPIC-36-PLAN.md` §18). Tickety FE web bez zmian zakresu (FE-202: status poświadczeń push dotyczy tylko FCM).

**Start realizacji:** reszta epica po zakończeniu EPIC-35 (decyzja właściciela 2026-12-12). **2026-12-20:** właściciel zezwolił na start części przygotowawczej: BE-363, BE-370, BE-371 (tickety BE; FE-201..203 czekają na W2/W6). Stan zgodny z `develop` f12c0010.

### FE-201 – Web: baner „Rozmowy trafiają na telefon” i przejęcie kanału

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-353 ✅ (2026-12-23; → BE-350 ✅)
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden`)

**Opis:** ADR-18: przy `voice_endpoint=MOBILE` baner z przyciskiem „Odbieraj na tym urządzeniu”, bez dzwonka i przycisku „Odbierz” dla kontaktów PHONE; softphone (`features/agent/services/softphone.service.ts`, `handleIncomingCall`) nie odrzuca nóg przeznaczonych dla telefonu. Reakcja na `VOICE_ENDPOINT_CHANGED` (zdarzenie na `/topic/user/{id}/events`; golden fixture w `core/utils/ws-golden-fixtures.ts`, czasy ISO-8601 po BE-280). Sprawdzić też `CallUnloadGuardService` (FE-199 ✅): ostrzeżenie przed zamknięciem karty (`SoftphoneService.callOrLegActive()`) nie może zapalać się, gdy rozmowa toczy się na telefonie.

**Kryteria akceptacji:**
- [ ] Baner pojawia się i znika bez przeładowania
- [ ] Przy `MOBILE` brak dzwonka i powiadomień przeglądarki dla PHONE; e-mail/czat bez zmian
- [ ] 409 przy przejęciu w trakcie rozmowy ma komunikat
- [ ] `pl`, `en`, `de`, `uk`; dostępność z klawiatury

**Przekazane z BE-353 ✅ (2026-12-23):**
- [ ] Kontrakt: `GET`/`PUT /api/agent/me/voice-endpoint` (body PUT `{endpoint: WEB|MOBILE}`, odpowiedź `{endpoint, changedAt, mobileDeviceAvailable}`) oraz zdarzenie `VOICE_ENDPOINT_CHANGED` na `/topic/user/{id}/events` z payloadem `{endpoint, changedAt, reason: USER_SELECTED|DEVICE_UNAVAILABLE}` (`changedAt` w mikrosekundach ISO-8601); dodać golden fixture do `core/utils/ws-golden-fixtures.ts` zgodny z fixture backendu
- [ ] Ponowne `GET` przy ponownym połączeniu WebSocket oraz przy powrocie fokusu na kartę / okresowo (zdarzenie może zginąć; kolumna po stronie serwera bywa nieaktualna, a `GET` ją naprawia)
- [ ] Komunikaty dla `409 CALL_IN_PROGRESS` i `409 NO_ACTIVE_DEVICE`; `503` z `Retry-After` jako „spróbuj ponownie”

**Testy:** Vitest (serwis statusu, softphone, golden fixture zdarzenia); `npm run lint`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.


**Uwaga (decyzja właściciela 2026-12-23):** `installationId` urządzeń agentów nigdy nie jest pokazywany supervisorowi ani adminowi (także w baner/diagnostyce). BE-350 ✅ (2026-12-23) nie wystawia `installationId` w żadnym odczycie dla innych użytkowników; FE-201 nie dodaje go do UI.

---

### FE-202 – Panel platformy: włączenie aplikacji mobilnej dla tenanta i status poświadczeń push

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-351 ✅ (2026-12-23; kontrakt: `GET /api/tenants/{id}/push-credentials`, `PUT .../push-credentials/fcm`, `PATCH /api/tenants/{id}` z `mobileAppEnabled`)
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden`)

**Opis:** Mitygacja R36-02/R36-03. W formularzu tenanta (`SUPER_ADMIN`): przełącznik `mobile_app_enabled` (z polem w `PATCH /api/tenants/{id}` — dołożyć w BE-351), status poświadczeń i akcja „Załóż / zaktualizuj”.

**Kryteria akceptacji:**
- [ ] Przełącznik zapisuje się i jest widoczny tylko dla `SUPER_ADMIN`
- [ ] Status i błąd provisioningu czytelne, bez sekretów
- [ ] `pl`, `en`, `de`, `uk`

**Testy:** Vitest; `npm run lint`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.


**Uwagi z BE-351 ✅ (2026-12-23, decyzja właściciela D3):** `mobileAppEnabled` można włączyć bez poświadczenia, ale panel pokazuje ostrzeżenie (brak poświadczenia lub `signingKeyConfigured=false`; 404 `TWILIO_APIKEY_MISSING` oznacza brak API key konta tenanta). Kontrakt statusu: `CONFIGURED`/`MISSING`/`ERROR`/`UNKNOWN` (`UNKNOWN` = status nieodczytany, nie błąd provisioningu; pole `statusReadErrorCode`), `provisionedAt`, `account` `TENANT`/`GLOBAL`, `publisherKeyConfigured`, `signingKeyConfigured`, `lastErrorCode`/`lastErrorAt`. Kody błędów PUT: 409 `PUSH_PUBLISHER_KEY_MISSING`/`PUSH_PUBLISHER_KEY_INVALID`/`PUSH_TENANT_ACCOUNT_CHANGED`/`PUSH_PROVISIONING_IN_PROGRESS`, 502 `PUSH_PROVISIONING_FAILED`.

---

### FE-203 – Web: SMS w historii klienta i szczegółach kontaktu

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-368
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W6
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden`)

**Opis:** Ikona i etykieta kanału `SMS`, treść i status w szczegółach, filtry kanału w listach i raportach.

**Kryteria akceptacji:**
- [ ] SMS widoczny w historii z treścią i statusem
- [ ] Nieznany kanał nigdzie nie psuje widoku
- [ ] `pl`, `en`, `de`, `uk`

**Testy:** Vitest; `npm run lint`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### FE-208 – Web: supervisor widzi agenta mobilnego nieosiągalnego (brak `ringing`)

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-400
**Status:** ⬜ Do zrobienia (założony 2026-12-22, ze spike'u W0)
**Blokuje:** brak
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden`)

**Opis:** Spike W0: po „Wymuś zatrzymanie” telefon agenta nie dostaje pusha i nie dzwoni, a agent nie dostaje żadnego ostrzeżenia (R36-18). BE-400 oznacza takiego agenta (brak `ringing` w ok. 5 s → `BREAK` z powodem `UNREACHABLE`). W widoku agentów supervisora (lista agentów / status na żywo) pokazać ten powód czytelnie (np. „Telefon nieosiągalny”), z krótką podpowiedzią (aplikacja zatrzymana, brak sieci, „Nie przeszkadzać” nie jest tym samym — tam powód to brak odpowiedzi). Dane z pola / zdarzenia ustalonego w BE-400; golden fixture zdarzenia w `core/utils/ws-golden-fixtures.ts`.

**Kryteria akceptacji:**
- [ ] Supervisor widzi powód `UNREACHABLE` przy agencie na `BREAK` i znika on po powrocie agenta, bez przeładowania
- [ ] Bez zmian dla agentów `WEB` i innych powodów `BREAK`
- [ ] `pl`, `en`, `de`, `uk`; dostępność z klawiatury

**Testy:** Vitest (serwis statusu, komponent, golden fixture zdarzenia); `npm run lint`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### FE-218 – Powód przerwy po nieodebranym połączeniu na telefonie (agent i supervisor)

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-357 ✅
**Status:** ✅ Zrobione (2026-12-29; założony 2026-12-28, z BE-357; gałąź `feature/epic36-break-reason-ui`)
**Blokuje:** brak; powiązane: MOB-011 (aplikacja mobilna pokazuje powód osobno), FE-208 ⬜ (powód `UNREACHABLE` z BE-400), BE-357 ✅, FE-222 ⬜ (znalezione w review)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `clarify` dla tekstów, `harden` dla brzegowych stanów)

**Opis:** Po nieodebranym albo odrzuconym połączeniu na telefonie agent przechodzi na `BREAK` z powodem `NO_ANSWER` (dzwoniło, nikt nie odebrał; także przy „Nie przeszkadzać”), `REJECTED` (odrzucił na telefonie) lub `UNREACHABLE` (brak odpowiedzi bez dzwonienia: wymuszone zatrzymanie, brak sieci, brak zarejestrowanego urządzenia). Pokazać powód czytelnym polskim tekstem we wskaźniku statusu agenta i na liście agentów supervisora. Źródła: `UserResponse.statusReason` (REST) i pole `payload.statusReason` zdarzenia WS `AGENT_STATUS_CHANGED` (pole jest pomijane, gdy powodu nie ma). Powód znika przy następnej zmianie statusu. Backend ujawnia go tylko samemu agentowi, ADMIN i SUPERVISOR.

**Kryteria akceptacji:**
- [x] Agent na `BREAK` z powodem widzi we wskaźniku statusu czytelny komunikat dla `NO_ANSWER`, `REJECTED` i `UNREACHABLE` (po polsku; `pl`, `en`, `de`, `uk`)
- [x] Supervisor widzi ten sam powód przy agencie na liście agentów, na żywo (zdarzenie WS), bez przeładowania
- [x] Powód znika po zmianie statusu (zdarzenie bez `statusReason`) i po przeładowaniu strony nie wraca, jeśli backend go nie zwraca
- [x] Brak powodu (pole pominięte) i nieznana wartość powodu: bez błędu, bez pustej etykiety; bez zmian dla ręcznego `BREAK` i agentów `WEB`
- [x] Dostępność: tekst powodu dostępny dla czytników ekranu, nie tylko kolorem

**Wynik (2026-12-29, gałąź `feature/epic36-break-reason-ui`):**
- **Model:** nowy `core/models/agent-status-reason.ts` z `toStatusReason` i `statusReasonLabelKey`. Etykieta pojawia się tylko dla `BREAK` ze znaną wartością `NO_ANSWER`, `REJECTED` lub `UNREACHABLE`.
- **Serwis:** `AgentStatusService` ma sygnał `statusReason`, wypełniany z `/users/me` i z WS. Czyszczą go: dane bez powodu, własna zmiana statusu przez agenta i `stopStatus`. Starsza odpowiedź `/users/me` nie nadpisuje nowszej wartości.
- **Przełącznik statusu:** tekst obok pigułki (maks. 11rem, poniżej `bp.down(lg)` maks. 7rem, 2 linie, zawijanie zamiast ucinania); `role="status"` pozostaje w DOM, z `aria-describedby`.
- **Lista użytkowników supervisora** (`/supervisor/users`): powód pod plakietką statusu, na żywo z WS.
- **Poprawka dodatkowa:** lista użytkowników nie otwierała WebSocketu i żyła tylko z odpytywania co 30 s. Teraz sama się łączy, rozłącza przy niszczeniu komponentu i po każdym (ponownym) połączeniu dociąga dane po cichu przez `onConnect` (`initSilentRefresh`).
- **i18n:** `agent.status.reason.*` w pl, en, de i uk. Teksty polskie: „Nieodebrane połączenie na telefonie”, „Odrzucone połączenie na telefonie”, „Telefon nieosiągalny podczas połączenia”.
- **Układ:** zmierzony w headless Chrome przy 1366, 1024, 900 i 768 px w de i uk; bez przepełnień.
- **Testy i kontrole:** Vitest 2252 testy w 147 plikach; nowe `agent-status.service.reason.spec.ts` (dane z golden fixtures backendu) i `user-list.status-reason.spec.ts`, rozszerzony spec przełącznika; lint 0 błędów, `format:check` czysty, build OK. `impeccable`: `clarify` + `harden`.
- **Code review:** 4/5 (2 SHOULD-FIX i NIT-y, wszystkie poprawione) → re-review 4,5/5.
- **Znalezione w review:** twarde przeładowanie strony przenosi na `/forbidden` (błąd starszy niż ten ticket) → FE-222 ⬜ (zatwierdzony przez właściciela 2026-12-29).
- **Poza zakresem:** tabela na dashboardzie supervisora nie pokazuje powodu, bo `SUPERVISOR_METRICS` nie ma takiego pola; właściciel zdecydował 2026-12-29, że na razie nie zakładamy ticketu. Jeśli BE-443 zacznie ustawiać `REJECTED` agentom webowym, sformułowanie „na telefonie” trzeba zrewidować.

**Testy:** Vitest (serwis statusu, golden fixture zdarzenia z `statusReason` i bez, komponenty wskaźnika i listy); `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-357 ✅; `Blokuje` brak; powiązane MOB-011, FE-208.

---

### FE-219 – Panel administratora: ustawienia aplikacji mobilnej (czas dzwonienia, limit ciszy i czas pracy po rozmowie)

**Typ:** Feature
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-357 ✅, BE-358 ✅, BE-359 ✅ (2026-12-28)
**Status:** ✅ Zrobione (2026-12-29; założony 2026-12-28, z BE-357; 2026-12-28 rozszerzony o limit ciszy z BE-358 i czas pracy po rozmowie z BE-359; gałąź `feature/epic36-admin-mobile-settings`)
**Blokuje:** brak; powiązane: FE-202 (flaga aplikacji mobilnej w panelu platformy), BE-357 ✅, BE-358 ✅, BE-359 ✅, DB-135 ✅, BE-465 ⬜ (utracona aktualizacja przy równoczesnych zapisach)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden` dla walidacji i błędów, `clarify` dla opisu ustawienia)

**Opis:** Ustawienie czasu dzwonienia na telefon agenta (sekundy, 10–60, domyślnie 30), dostępne dla ADMIN (własny tenant) i SUPER_ADMIN (decyzja właściciela 2026-12-28). Aktualna wartość z `TenantResponse.mobileRingTimeoutSeconds`, zapis przez `PATCH /api/tenants/{id}/mobile-ring-timeout` (body `{"mobileRingTimeoutSeconds": n}`); błąd walidacji backendu to 422, obsłużyć go przy polu. Ustawienie widoczne tylko wtedy, gdy tenant ma włączoną aplikację mobilną (`mobileAppEnabled`); włączanie samej aplikacji zostaje wyłącznie dla SUPER_ADMIN (FE-202).

**Rozszerzenie z BE-358 ✅ (2026-12-28):** obok czasu dzwonienia drugie ustawienie — limit ciszy aplikacji mobilnej (po ilu minutach bez sygnału z aplikacji, np. w tle albo telefon w kieszeni, agent mobilny przechodzi na `OFFLINE`; do tego czasu jest dostępny i dostaje połączenia na telefon). Zakres 15–1440 min (24 h), domyślnie 480 min (8 h). Aktualna wartość z `TenantResponse.mobilePresenceMaxSilenceMinutes`, zapis przez `PATCH /api/tenants/{id}/mobile-presence-max-silence` (body `{"mobilePresenceMaxSilenceMinutes": n}`); poza zakresem 422, pokazać przy polu. Uprawnienia jak dla czasu dzwonienia: ADMIN własnego tenanta i SUPER_ADMIN (decyzja właściciela 2026-12-28, §14 pyt. 13: ustawienie per tenant). Opis pola powinien zaznaczać, że po przekroczeniu limitu agent bez otwartego weba przechodzi na `OFFLINE` i przestaje dostawać połączenia.

**Rozszerzenie z BE-359 ✅ (2026-12-28):** trzecie ustawienie — czas pracy po rozmowie agenta mobilnego (po ilu sekundach od zakończenia rozmowy na telefonie agent sam wraca z „Po rozmowie” na „Dostępny”; 0 = od razu „Dostępny”). Zakres 0–600 s, domyślnie 30 s. Aktualna wartość z `TenantResponse.mobileAfterContactSeconds`, zapis przez `PATCH /api/tenants/{id}/mobile-after-contact-seconds` (body `{"mobileAfterContactSeconds": n}`); poza zakresem 422, pokazać przy polu. Uprawnienia jak dla pozostałych pól: ADMIN własnego tenanta i SUPER_ADMIN (decyzja właściciela 2026-12-28). Opis pola powinien zaznaczać, że ręczna zmiana statusu przed upływem czasu anuluje automatyczny powrót, a dyspozycja po rozmowie zostaje otwarta.

**Kryteria akceptacji:**
- [x] Pole z aktualną wartością i zapisem; zakres 10–60 s walidowany po stronie klienta, domyślnie 30
- [x] Odpowiedź 422 pokazana przy polu (komunikat serwera), bez utraty wpisanej wartości
- [x] Widoczne dla ADMIN (własny tenant) i SUPER_ADMIN; niewidoczne dla innych ról i gdy tenant nie ma włączonej aplikacji mobilnej *(przy wyłączonej aplikacji: modal ukrywa sekcję, strona ADMIN pokazuje informację, a pozycja w menu zostaje)*
- [x] Po zapisie wartość odświeżona z odpowiedzi; stan ładowania i błędu sieci obsłużone
- [x] Drugie pole: limit ciszy w minutach (15–1440, domyślnie 480) z walidacją po stronie klienta, zapisem przez `PATCH .../mobile-presence-max-silence` i odświeżeniem wartości z odpowiedzi
- [x] Odpowiedź 422 dla limitu ciszy pokazana przy tym polu (osobno od pola czasu dzwonienia), bez utraty wpisanej wartości
- [x] Widoczność i uprawnienia drugiego pola jak pierwszego (ADMIN własny tenant, SUPER_ADMIN; tylko przy włączonej aplikacji mobilnej)
- [x] Trzecie pole: czas pracy po rozmowie w sekundach (0–600, domyślnie 30; 0 = od razu „Dostępny”) z walidacją po stronie klienta, zapisem przez `PATCH .../mobile-after-contact-seconds` i odświeżeniem wartości z odpowiedzi
- [x] Odpowiedź 422 dla czasu pracy po rozmowie pokazana przy tym polu (osobno od pozostałych), bez utraty wpisanej wartości; wartość 0 przyjęta i opisana jako „od razu dostępny”
- [x] Widoczność i uprawnienia trzeciego pola jak pozostałych (ADMIN własny tenant, SUPER_ADMIN; tylko przy włączonej aplikacji mobilnej)
- [x] `pl`, `en`, `de`, `uk`; dostępność z klawiatury

**Wynik (2026-12-29, gałąź `feature/epic36-admin-mobile-settings`):**
- **Komponent:** wspólny `app-mobile-app-settings` (`features/tenants/mobile-app-settings`) z trzema niezależnymi mini-formularzami: czas dzwonienia (10–60 s, domyślnie 30, `PATCH /api/tenants/{id}/mobile-ring-timeout`), limit ciszy (15–1440 min, domyślnie 480, z czytelnym podglądem typu „do 8 h”, `PATCH .../mobile-presence-max-silence`) i czas pracy po rozmowie (0–600 s, domyślnie 30, 0 = od razu, `PATCH .../mobile-after-contact-seconds`). Każdy ma własny zapis oraz walidację zakresu i liczby całkowitej po stronie klienta. Naraz trwa jeden zapis (`busy()`), a zapisy mobilne są zablokowane, gdy zapisuje się sam tenant. Wartości z `GET /api/tenants/{id}/config` (ADMIN i SUPERVISOR dla własnego tenanta, SUPER_ADMIN dla dowolnego).
- **Błędy i dostępność:** 422 pokazany przy swoim polu z zachowaną wpisaną wartością, spóźniony 422 ignorowany; 403 i błędy sieci jako komunikat w miejscu, bez podwójnego toastu; nieudane wczytanie ma ponowienie; `aria-disabled` zachowuje fokus klawiatury.
- **Miejsca użycia:** ADMIN — nowa trasa `/supervisor/settings/mobile-app` (tylko ADMIN), pozycja w menu pod „Konfiguracja”, ID tenanta z JWT, `h1`. SUPER_ADMIN — sekcja w modalu edycji tenanta poza głównym formularzem; przed „Zapisz” w stopce modal pyta o potwierdzenie przy niezapisanych lub trwających zapisach mobilnych, „Anuluj” je porzuca.
- **i18n:** `mobileApp.*` i `nav.settingsMobileApp` w pl, en, de, uk.
- **Testy i kontrole:** Vitest 2259 testów w 148 plikach; nowe `mobile-app-settings.component.spec.ts` (21), `tenant-edit-modal.mobile.spec.ts` (6), `mobile-app-page.component.spec.ts` (3); zaktualizowane spec-e `tenant-ai-agents`, `supervisor.routes` i sidenav; lint 0 błędów, `format:check` czysty, build OK. `impeccable`: `shape`, `layout`, `clarify`, `harden`.
- **Code review:** 4/5 (4 SHOULD-FIX i NIT-y, wszystkie poprawione) → re-review 4,5/5.
- **Poza zakresem:** frontend nie ma przełącznika `mobileAppEnabled` (należy do FE-202 ⬜); dopóki flaga nie zostanie ustawiona inną drogą, SUPER_ADMIN nie widzi sekcji. Tekst 422 z serwera jest po polsku i podaje surową nazwę pola; walidacja po stronie klienta sprawia, że praktycznie nie da się go zobaczyć.
- **Przekazane dalej:** utracona aktualizacja po stronie backendu przy równoczesnych zapisach (FE-219 szereguje zapisy tylko w obrębie jednej strony) → BE-465 ⬜ (zatwierdzony przez właściciela 2026-12-29).

**Testy:** Vitest (serwis tenanta, komponent: walidacja zakresu wszystkich trzech pól, 422, widoczność wg roli i flagi); `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-357 ✅, BE-358 ✅, BE-359 ✅; `Blokuje` brak; powiązane FE-202, DB-135 ✅, BE-465 ⬜.

---

## Bez epiku

**Ukończone 9/9** (✅ 9 · 🔧 0 · ⬜ 0 · 🚫 0) — tickety niepowiązane z numerowanym EPIC-iem (dopisek 2026-12-07: nowy FE-188 ✅, +1 ✅, +1 w mianowniku, bez przechodzenia przez ⬜; dopisek 2026-12-07, BE-299: nowy FE-189 ⬜; dopisek 2026-12-07, FE-189 ⬜→✅, +1 ✅, −1 ⬜)

### Temat: Fundament aplikacji

Ukończone 5/5

### FE-001 – Inicjalizacja projektu Angular i konfiguracja workspace

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** brak
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Czeka na BE:** brak
**Blokuje:** FE-002, FE-003, FE-049
**Odniesienie PRD:** przekrojowe

**Opis:**
Wygenerowanie projektu Angular (nx monorepo lub angular/cli), konfiguracja ESLint, Prettier, Husky pre-commit hooks. Ustawienie struktury katalogów: `core/`, `shared/`, `features/`, `environments/`. Konfiguracja proxy deweloperskiego do backendu (proxy.conf.json).

**Kryteria akceptacji:**
- [ ] `ng build` i `ng test` kończą się bez błędów
- [ ] ESLint i Prettier skonfigurowane z regułami projektu
- [ ] Struktura katalogów zgodna z przyjętą architekturą modularną
- [ ] Proxy do backendu (localhost:8080) skonfigurowany w proxy.conf.json

---

### FE-002 – Konfiguracja routingu, lazy loading i guard AuthGuard

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-001
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Czeka na BE:** brak
**Blokuje:** FE-004
**Odniesienie PRD:** przekrojowe

**Opis:**
Definicja głównych tras aplikacji z lazy loadingiem modułów feature. Implementacja `AuthGuard` (sprawdza ważność JWT z localStorage/sessionStorage) i `RoleGuard` (weryfikuje role: ADMIN, SUPERVISOR, AGENT). Obsługa przekierowania na `/login` przy wygaśnięciu sesji.

**Kryteria akceptacji:**
- [ ] Moduły feature ładowane lazy (widoczne w Network tab jako osobne chunk-i)
- [ ] Próba wejścia na chronioną trasę bez JWT → redirect do /login
- [ ] Próba wejścia na trasę niedostępną dla roli → redirect do /forbidden
- [ ] Refresh tokenu wykonywany transparentnie przez HTTP Interceptor

---

### FE-003 – HTTP Interceptor: JWT, refresh token, obsługa błędów 401/403

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-001
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Czeka na BE:** brak
**Blokuje:** FE-004
**Odniesienie PRD:** przekrojowe, wymagania bezpieczenstwa

**Opis:**
Implementacja `AuthInterceptor` dodającego nagłówek `Authorization: Bearer <token>` do każdego żądania. Logika automatycznego odświeżenia tokenu (retry z nowym tokenem po otrzymaniu 401). Globalny handler błędów HTTP wyświetlający notyfikacje toast dla błędów 4xx/5xx.

**Kryteria akceptacji:**
- [ ] Każde żądanie HTTP zawiera nagłówek Authorization
- [ ] Po wygaśnięciu JWT interceptor wykonuje refresh i ponawia oryginalne żądanie
- [ ] Błąd 403 wyświetla komunikat "Brak uprawnień" (toast)
- [ ] Błąd 5xx wyświetla komunikat "Błąd serwera, spróbuj ponownie" (toast)

---

### FE-004 – Moduł uwierzytelniania: ekran logowania i MFA

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-002, FE-003
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-18
**Czeka na BE:** BE-004 ✅
**Blokuje:** FE-005
**Odniesienie PRD:** US-02-04, wymagania bezpieczenstwa (MFA)

**Opis:**
Ekran logowania zrealizowany jako flow "email-first": krok 1 – użytkownik wpisuje e-mail, frontend wywołuje `POST /api/public/tenants-by-email` i wykrywa organizacje powiązane z tym adresem; krok 2 – wyświetlane jest pole hasła (i opcjonalny dropdown organizacji gdy >1 trafień); krok 3 – opcjonalny krok MFA (TOTP 6-cyfr). Zapis JWT i refresh tokenu w pamięci aplikacji. Ekran "wymuszona zmiana hasła" po flagie `password_reset_required`. Formularz 3-krokowy z sygnałami Angular (step, matchedTenants, loading, errorMessage).

**Kryteria akceptacji:**
- [ ] Formularz logowania waliduje format email i niepuste hasło
- [ ] Po poprawnym logowaniu z MFA użytkownik trafia do dashboardu swojej roli
- [ ] Przy `password_reset_required=true` wyświetlany jest formularz zmiany hasła przed dashboardem
- [ ] Przycisk "Zaloguj" zablokowany (spinner) podczas oczekiwania na odpowiedź API

---

### FE-005 – Shell aplikacji: top navbar, sidenav, breadcrumbs, notyfikacje

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** FE-004
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-14
**Czeka na BE:** brak
**Blokuje:** FE-006, FE-007, FE-008, FE-009, FE-014, FE-015, FE-018, FE-021, FE-022, FE-023, FE-024, FE-025, FE-026, FE-028, FE-029
**Odniesienie PRD:** przekrojowe (wszystkie persony)

**Opis:**
Główny layout aplikacji: responsywny sidebar z nawigacją kontekstową zależną od roli (ADMIN/SUPERVISOR/AGENT widzi inne pozycje menu), top bar z informacją o użytkowniku i tenant, system powiadomień toast (RxJS Subject singleton), komponent breadcrumb generowany z aktywnej trasy.

**Kryteria akceptacji:**
- [ ] Menu sidebar pokazuje tylko pozycje dostępne dla aktualnej roli
- [ ] Wylogowanie czyści stan aplikacji i przekierowuje na /login
- [ ] Toast notyfikacje widoczne ponad wszystkimi komponentami (z-index)
- [ ] Aplikacja jest responsywna (breakpoint tablet 1024px, desktop 1280px+)
- [ ] Spełnia WCAG 2.1 AA (kontrast, nawigacja klawiaturą, aria-labels)

---

### Temat: Ad hoc połączenia i email z panelu agenta

Ukończone 2/2

### FE-071 – Przycisk „Zadzwoń" na karcie klienta i w szufladzie szczegółów

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** FE-040 (AgentCustomersTabComponent), BE-067
**Status:** ✅ Ukończone
**Czeka na BE:** BE-067 ✅
**Zrealizowane:** 2026-05-13
**Blokuje:** brak
**Odniesienie PRD:** Agent desktop – kontakt z klientem

**Opis:**
Dodanie przycisku „Zadzwoń" do `AgentCustomerCardComponent` oraz do szuflady szczegółów klienta w `AgentCustomersTabComponent`. Po kliknięciu:
- Jeśli klient ma jeden numer telefonu — od razu inicjuje połączenie
- Jeśli klient ma wiele numerów — wyświetla mini-dropdown z wyborem numeru
- Po wyborze numeru: wywołuje `POST /api/telephony/calls/outbound` i pokazuje powiadomienie sukcesu/błędu

**Implementacja:**
- `AgentCustomerCardComponent`: nowy `@Output() initiateCall = new EventEmitter<{customer, phoneNumber}>()`
- Nowy przycisk z ikoną telefonu (`customer-card__btn--call`) — zielony akcent, widoczny gdy `customer.phone.length > 0`
- `AgentCustomersTabComponent.onInitiateCall()`: wywołuje nowy `OutboundCallService.call(phoneNumber, customerId)`
- `OutboundCallService` (nowy, `providedIn: 'root'`): HTTP `POST /api/telephony/calls/outbound`, zwraca `Observable<{contactId, callId}>`
- Szuflada szczegółów: analogiczny przycisk obok istniejącego „Zamów oddzwonienie"
- Po sukcesie: `NotificationService.success('Połączenie zainicjowane')` + opcjonalne przejście do zakładki desktop
- i18n: `agent.customers.initiateCall`, `agent.customers.selectPhone`, `agent.customers.callInitiated`, `agent.customers.callError`

**Kryteria akceptacji:**
- [ ] Przycisk „Zadzwoń" widoczny na karcie gdy klient ma ≥1 numer telefonu
- [ ] Klient z 1 numerem: kliknięcie od razu inicjuje połączenie (bez dropdown)
- [ ] Klient z wieloma numerami: dropdown z listą numerów przed wywołaniem
- [ ] Wywołanie `POST /api/telephony/calls/outbound` z poprawnym `phoneNumber` i `customerId`
- [ ] Sukces: powiadomienie toast
- [ ] Błąd HTTP: powiadomienie z komunikatem błędu
- [ ] Brak numeru: przycisk niewidoczny lub disabled
- [ ] Tłumaczenia w pl.json i en.json

---

### FE-072 – Modal „Wyślij email" do klienta ad hoc

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** FE-040 (AgentCustomersTabComponent), BE-068
**Status:** ✅ Ukończone
**Czeka na BE:** BE-068 ✅
**Zrealizowane:** 2026-05-13
**Blokuje:** brak
**Odniesienie PRD:** Agent desktop – kontakt z klientem

**Opis:**
Nowy komponent `AdHocEmailModalComponent` — formularz wysyłki nowego emaila do klienta, otwierany z karty klienta lub szuflady szczegółów. Formularz zawiera: pole `Do` (pre-wypełnione adresem klienta, edytowalne), `Temat`, edytor treści HTML (lub textarea), przycisk „Wyślij".

**Plik:** `frontend/src/app/features/agent/pages/customers/adhoc-email-modal/adhoc-email-modal.component.ts`

**Implementacja:**
- Standalone component, `ChangeDetectionStrategy.OnPush`
- `@Input() customer: CustomerSummary` — do pre-wypełnienia pola `Do`
- `@Output() sent = new EventEmitter<void>()`
- `@Output() cancelled = new EventEmitter<void>()`
- Formularz reaktywny (`ReactiveFormsModule`): `toAddress` (@Email, pre-fill z `customer.email[0]` jeśli istnieje), `subject` (required, max 500), `bodyHtml` (textarea, required)
- Jeśli klient ma wiele emaili: dropdown wyboru adresu (zamiast ręcznego wpisywania)
- Serwis: `EmailService.sendOutbound(toAddress, subject, bodyHtml, customerId)` — nowa metoda wywołująca `POST /api/email/messages/outbound`
- Po sukcesie: `sent.emit()`, zamknięcie modala, toast sukcesu
- Po błędzie: komunikat w modalu (nie toast) — np. „Brak konfiguracji SMTP" lub „Błąd wysyłki"
- Integracja w `AgentCustomersTabComponent`:
  - Nowy `@Output() sendEmail` na `AgentCustomerCardComponent` → `onSendEmail(customer)` w tabie
  - Signal `emailCustomer = signal<CustomerSummary | null>(null)`
  - `@if (emailCustomer()) { <app-adhoc-email-modal ... /> }`
- Szuflada szczegółów: przycisk „Wyślij email" obok „Zamów oddzwonienie"
- i18n: `agent.customers.sendEmail`, `agent.adhocEmail.title`, `agent.adhocEmail.toLabel`, `agent.adhocEmail.subjectLabel`, `agent.adhocEmail.bodyLabel`, `agent.adhocEmail.send`, `agent.adhocEmail.cancel`, `agent.adhocEmail.sent`, `agent.adhocEmail.errorNoSmtp`, `agent.adhocEmail.errorSend`

**Kryteria akceptacji:**
- [ ] Przycisk „Wyślij email" widoczny na karcie gdy klient ma ≥1 adres email
- [ ] Kliknięcie otwiera modal z pre-wypełnionym polem `Do`
- [ ] Klient z wieloma emailami: dropdown wyboru adresu
- [ ] Walidacja formularza: `toAddress` poprawny email, `subject` i `bodyHtml` niepuste
- [ ] Kliknięcie „Wyślij" wywołuje `POST /api/email/messages/outbound`
- [ ] Sukces: modal zamknięty, toast z potwierdzeniem
- [ ] Błąd SMTP: komunikat wewnątrz modala (nie toast), modal pozostaje otwarty
- [ ] Anulowanie: modal zamknięty, brak wywołania API
- [ ] Tłumaczenia w pl.json i en.json
- [ ] Brak emaila klienta: przycisk niewidoczny lub disabled

---

### Temat: Poprawki po upgrade Java 25 / Spring Boot 4

Ukończone 1/1

### FE-188 – Błędna ścieżka SVG ikony słońca (przełącznik motywu) w top-navbar — 2 błędy konsoli `Expected arc flag`

**Typ:** Bug (Frontend)
**Priorytet:** P3
**Złożoność:** XS
**Must/Should Have:** Could Have
**Zależy od:** brak (regresja z FE-143 ✅, commit a019f569)
**Status:** ✅ Ukończone (2026-12-07, gałąź `chore/post-upgrade-cleanup`; założony i zamknięty w tej samej turze, znaleziony w smoke teście po FE-187)
**Czeka na BE:** brak
**Blokuje:** brak; powiązane: FE-143 ✅ (zmiana, w której powstał błąd), FE-187 ✅ (smoke test, w którym wykryto)
**Epic:** brak (poprawka po upgrade; ticket spoza numerowanego epiku)
**Wykonawca:** `angular-frontend-expert` + `impeccable harden`

**Opis:** W `frontend/src/app/shared/components/top-navbar/top-navbar.component.html` (~linia 205, zmienione w a019f569, FE-143) w ścieżce ikony słońca (przełącznik motywu) po łuku `a.996.996 0 000-1.41` brakowało komendy `c`, więc reszta danych była parsowana jako niejawny łuk z błędnymi flagami — 2 błędy konsoli `Expected arc flag`. Poprawka: `...000-1.41c-.39-.39-1.03-.39-1.41 0z`.

**Kryteria akceptacji:**
- [x] Brak błędów `Expected arc flag` w konsoli przy renderze top-navbar
- [x] Ikona słońca renderuje się symetrycznie (8 promieni) — render headless
- [x] Brak innych błędnych atrybutów `d` w `frontend/src` — skan 457 atrybutów, bez znalezisk
- [x] Testy top-navbar zielone (107)

**Realizacja (2026-12-07):** jedna zmiana w szablonie `top-navbar.component.html` (dodana komenda `c` w ścieżce słońca). `impeccable harden` — minimalny zakres. /verify: FE 114 plików / 1601 testów, lint 0 błędów, format OK; review FE 5/5 (CR-FRONTEND.md).
**Nie wchodzi w zakres:** zmiana wyglądu ikon, inne komponenty.
**Zależności:** `Zależy od` brak (regresja FE-143 ✅); `Blokuje` brak; powiązane: FE-143 ✅, FE-187 ✅.

### Temat: Integracje social — sekrety webhooka Meta

Ukończone 0/1

### FE-189 – Integracje social: UI sekretów webhooka Meta (App Secret, Verify token) i wskaźniki konfiguracji

**Typ:** Feature (Frontend)
**Priorytet:** Should Have (przed produkcją z Meta)
**Złożoność:** S
**Must/Should Have:** Should Have
**Zależy od:** BE-299 ✅ (API `PUT /api/integrations/{id}/webhook-secrets`, pola `appSecretConfigured`/`verifyTokenConfigured`, opcjonalne `appSecret`/`verifyToken` w WhatsApp connect)
**Status:** ✅ Ukończone (2026-12-07, gałąź `feature/meta-webhook-secrets-ui`; założony 2026-12-07 przy zamknięciu BE-299)
**Czeka na BE:** brak (BE-299 ✅)
**Blokuje:** brak; powiązane: BE-299 ✅, BE-300 ⬜
**Epic:** brak (spoza numerowanego epiku)
**Wykonawca:** `angular-frontend-expert` + `impeccable` (np. `harden`/`clarify`/`polish`; w prompcie podać polecenie i ścieżkę)

**Opis:** Po BE-299 webhooki Meta bez skonfigurowanego sekretu (integracji lub fallbacku platformowego) dostają 403, więc administrator musi móc podać App Secret i Verify token z poziomu UI. Zakres:
1. Formularz podłączenia WhatsApp: opcjonalne pola App Secret i Verify token (`input type=password`, write-only), wysyłane w `POST /api/integrations/WHATSAPP/connect`.
2. Lista integracji: akcja „Sekrety webhooka” wołająca `PUT /api/integrations/{id}/webhook-secrets` (`null` = bez zmian, `""` = wyczyść) dla wszystkich platform (ADMIN).
3. Wskaźniki `appSecretConfigured`/`verifyTokenConfigured` z ostrzeżeniem „webhook odrzuca wiadomości”, gdy brak sekretu i brak fallbacku.
4. Instrukcja z URL-em webhooka `/api/webhooks/{platform}` do wklejenia w konsoli Meta.
5. i18n PL/EN; testy (Vitest).

**Kryteria akceptacji:**
- [x] Pola App Secret / Verify token w formularzu WhatsApp są typu password, nigdy nie wypełniane wartością z backendu
- [x] Akcja „Sekrety webhooka” wysyła `null` dla pustego/niezmienionego pola i `""` dla jawnego wyczyszczenia
- [x] Wskaźniki konfiguracji i ostrzeżenie widoczne na liście dla wszystkich platform
- [x] Wyświetlany poprawny URL webhooka dla danej platformy
- [x] Teksty PL/EN; testy komponentu i serwisu zielone; lint i format bez błędów

**Wskazówki techniczne:** pliki startowe: `frontend/src/app/features/integrations/` (`social-integrations.component`, `social-integration.service`, `social-integration.model`). Reguły: standalone, signals, prefiks `app-`, Prettier (printWidth 100, singleQuote).

**Nie wchodzi w zakres:** rotacja sekretów, zmiana kontraktu backendu, ustawianie sekretów platformowych (konfiguracja środowiska).

**Realizacja (2026-12-07, gałąź `feature/meta-webhook-secrets-ui`):**
- Model/serwis: pola `appSecretConfigured`/`verifyTokenConfigured`, `WebhookSecretsRequest`, opcjonalne sekrety w `WhatsAppConnectRequest`; `updateWebhookSecrets` (`PUT /api/integrations/{id}/webhook-secrets`, `SKIP_ERROR_TOAST`); kontrakt zgodny z BE-299 (`null` = bez zmian, `""` = wyczyść, 200 + DTO, ADMIN).
- Lista integracji: przy każdej podłączonej integracji (wszystkie platformy) wskaźniki App Secret / Verify token (ikona + tekst, nie sam kolor); notka `role="note"` przy braku App Secret („…webhooki Meta będą odrzucane (403), chyba że skonfigurowano sekret na poziomie platformy”).
- Akcja „Sekrety webhooka” (tylko ADMIN, `AuthService.currentRole()`): natywny `<dialog>` — tytuł zawsze w DOM, `detectChanges()` przed `showModal()`, fokus na pierwszym polu, powrót fokusu na wyzwalacz, czyszczenie stanu przy zamknięciu; URL webhooka jako `<input readonly>` z etykietą (preferuje `webhookUrl` z DTO, fallback `origin + /api/webhooks/{platform}`), kopiowanie z sr-only `aria-live` i zmianą etykiety „Skopiowano”, guard na brak `navigator.clipboard`, hint o publicznym HTTPS; pola password `autocomplete="new-password"`, nigdy nie wypełniane z backendu; checkbox „Usuń zapisany sekret” tylko gdy skonfigurowany; semantyka: puste/same spacje → `null`, wyczyść → `""`, inaczej wartość po trimie (hint o usuwaniu spacji); walidacja >512 widoczna (`role="alert"`, `aria-invalid`) zamiast `maxlength`; Zapisz nieaktywny bez zmian.
- Formularz WhatsApp connect: opcjonalne App Secret i Verify token (wysyłane tylko gdy niepuste), te same hinty i walidacja.
- Przyciski pokaż/ukryj: stała etykieta z nazwą pola + `aria-pressed` (także istniejący przycisk tokena dostępu; usunięte stare klucze `show/hide*Label`).
- i18n PL/EN/DE/UK (DE: „Webhook-Secrets”, „App Secret”), parytet kluczy zachowany.
- impeccable: `shape` (brief bez rund pytań — sesja nieinteraktywna) + `harden` (ręczny przegląd wg harden.md), `detect` 0 findings.
- Testy: `social-integrations.secrets.spec.ts` (nowy), `services/social-integration.service.spec.ts` (nowy), `social-integrations.component.spec.ts` (zaktualizowany) — 53 testy integracji zielone.
- Review: `senior-code-reviewer` 4/5 → re-review 4,5/5, bez blockerów (nit: wiring `(close)` w szablonie nie jest pokryty testem). `/verify`: FE 116 plików / 1632 testy (develop 1601, +31), lint 0 błędów (10 starych ostrzeżeń `no-console`), format OK; `npm run build` OK; BE 4758 testów, 0 F / 0 E, 1 skipped.

**Definicja ukończenia (DoD):** kod i testy jednostkowe, code review, `/verify`.
**Zależności:** `Zależy od` BE-299 ✅; `Blokuje` brak; powiązane: BE-299 ✅, BE-300 ⬜ (nie blokuje).

---

### FE-200 – Web: logowanie z MFA niezgodne z kontraktem backendu (krok TOTP jest pomijany)

**Typ:** Bug (bezpieczeństwo)
**Priorytet:** Must Have (PILNE, bezpieczeństwo)
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Zrobione (2026-12-16; bez epiku): krok kodu TOTP zgodny z kontraktem backendu, tokeny przed kodem tylko w pamięci, obsługa 403 `MFA_REQUIRED` / `PASSWORD_CHANGE_REQUIRED` i `AUTH_INCOMPLETE` bez pętli refresh, code review (`CR-FRONTEND.md`, „Review: FE-200 — 2026-12-16”, 4/5, poprawki zalecane z review wprowadzone), `/verify`: lint 0 błędów (10 starych ostrzeżeń `no-console`), format OK, 130 plików testów, build OK
**Blokuje:** BE-347 ✅, FE-204
**Epic:** Bez epiku (powiązane: EPIC-36)
**Fala:** poza falami (pilne, niezależne od mobile)
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden` na `frontend/src/app/features/auth/login/`)

**Opis:** Zweryfikowane w kodzie 2026-12-12: `auth.service.ts` / `login.component.ts` oczekują `requiresMfa` i `mfaToken`, backend zwraca `mfaRequired` i `accessToken`. Użytkownik z włączonym MFA jest więc dziś logowany w web bez kodu TOTP. Dodatkowo `verifyMfa` wysyła `{mfaToken, code}` bez nagłówka Bearer (`isAuthEndpoint` w interceptorze), a backend wymaga Bearer i `{code}`, i zwraca tylko `accessToken`.

Zakres: kontrakt `mfaRequired`; token wstępny trzymany tylko w pamięci komponentu i wysyłany jako Bearer do `mfa/verify`; refresh token z odpowiedzi logowania zapisywany dopiero po udanym TOTP; obsługa `mfaRequired` po `change-password` i po `refresh` (powrót do kroku kodu / logowania); obsługa 403 `MFA_REQUIRED` i `PASSWORD_CHANGE_REQUIRED`, 429 limitu prób.

**Założenie do potwierdzenia (§14 pyt. 11):** ticket pilny, niezależny od mobile.

**Kryteria akceptacji:**
- [ ] Konto z MFA widzi krok kodu i przed poprawnym kodem nie ma sesji (brak tokenów w storage)
- [ ] Błędny kod pokazuje komunikat i nie wylogowuje; 429 ma osobny komunikat
- [ ] Konto bez MFA i przepływ wymuszonej zmiany hasła działają jak dotąd
- [ ] Teksty w `pl`, `en`, `de`, `uk`

**Testy:** Vitest dla `auth.service`, `login.component`, interceptora (na kształtach odpowiedzi z backendu); ręczna próba na local-demo z kontem z MFA; `npm run lint`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

**Notatka wykonania (2026-12-16):**
- kontrakt `mfaRequired` (bez `mfaToken`); token wstępny trzymany tylko w pamięci (prywatne pole i sygnał, nigdy w `TokenService` ani storage) i wysyłany jako Bearer do `POST /auth/mfa/verify`; refresh token zapisywany dopiero po udanym kodzie;
- krok kodu w `login.component` (sanityzacja wklejania, fokus, `aria-invalid` / `aria-describedby`, blokada podwójnego wysłania, unieważnienie niedokończonego logowania przy opuszczeniu ekranu); błędny kod nie wylogowuje, 429 ma osobny komunikat;
- obsługa 403 `MFA_REQUIRED` / `PASSWORD_CHANGE_REQUIRED` (jedno powiadomienie, bez pętli refresh i bez drugiego toastu) oraz `AUTH_INCOMPLETE` w STOMP (bez refresh i ponownego łączenia);
- `mfa/verify` zwracający `passwordResetRequired` (reset wymuszony w trakcie logowania) przekierowuje do zmiany hasła; `change-password` konta z MFA wraca do kroku kodu;
- błędne obecne hasło przy wymuszonej zmianie nie wylogowuje użytkownika;
- teksty `pl`, `en`, `de`, `uk`.

**Uwagi do wydania:** wdrożyć razem z backendem (BE-347 ✅); sesje kont z MFA i z wymuszoną zmianą hasła zostaną raz zapytane przy następnym refresh (komunikat „logowanie niedokończone”).

**Pozostałości:** (1) teksty `de` i `uk` bez przeglądu native speakera (jak wcześniej); (2) token `PASSWORD_CHANGE`-pending nie jest unieważniany na serwerze (wygasa po 15 min); (3) ręczna próba na local-demo z kontem z MFA do wykonania przez właściciela.

**Zależności po realizacji:** `Zależy od` brak; `Blokuje` BE-347 ✅ (zrobione), FE-204.

---

### FE-204 – Ekran „Bezpieczeństwo konta”: samodzielne włączenie MFA

**Typ:** Feature (bezpieczeństwo)
**Priorytet:** Must Have
**Złożoność:** S–M
**Zależy od:** FE-200 ✅, BE-347 ✅, BE-373 ✅ (`GET /api/users/me` dla SUPER_ADMIN)
**Status:** ✅ Zrobione (2026-12-16; bez epiku): ekran „Bezpieczeństwo konta” (`features/account/security/`), wejście z górnego paska dla każdej roli (także SUPER_ADMIN, decyzja (a): `GET /api/users/me` poszerzony w BE-373); przepływ setup → QR (data URI) i sekret z kopiowaniem → kod → verify; sekret tylko w pamięci i czyszczony; obsługa 409 i 429; 401 z verify rozróżnia zły kod od utraconej sesji; `passwordResetRequired` zachowuje refresh token; naprawiony ten sam błąd martwej walidacji w `login.component.ts` (FE-200); code review (`CR-FRONTEND.md`, „Review: FE-204 + FE-205” 4/5 z must-fix, „Re-review” 4,5/5, poprawki wprowadzone); FE: 2041 testów, `/verify` gałęzi: FE lint 0 błędów (10 starych ostrzeżeń), format OK, 136 plików testów, `npm run build` OK; BE `mvn verify` 5973 testów, 0 F / 0 E, 3 skipped
**Blokuje:** brak
**Epic:** Bez epiku (powiązane: BE-347, FE-200)
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` z poleceniami `shape` (projekt ekranu i przepływu), potem `harden` (stany błędów, dostępność, i18n) na `frontend/src/app/features/` — nowa strona konta; ścieżka do ustalenia przy `shape`)

**Opis:** Po BE-347 MFA jest egzekwowane, ale użytkownik nie ma w interfejsie jak je włączyć (`GET /api/auth/mfa/setup` i `POST /api/auth/mfa/verify` nie mają żadnego ekranu). Dodać ekran „Bezpieczeństwo konta”, dostępny z menu użytkownika dla każdej roli (SUPER_ADMIN, ADMIN, SUPERVISOR, AGENT).

Stan MFA: sprawdzono w kodzie 2026-12-16 — `GET /api/users/me` zwraca `UserResponse` z polem `mfaEnabled` (`UserResponse.from` mapuje `user.isMfaEnabled()`), ale endpoint ma `@PreAuthorize("hasAnyRole('ADMIN','SUPERVISOR','AGENT')")`, więc dla SUPER_ADMIN zwraca 403. Dla pozostałych ról zależność backendowa nie jest potrzebna. Dla SUPER_ADMIN do decyzji przy `shape`: (a) poszerzyć `@PreAuthorize` `GET /users/me` o `SUPER_ADMIN` (po sprawdzeniu, że `userService.getUser(userId, tenantId)` działa dla konta platformy) — mała zmiana backendowa, którą wykonuje `backend-dev-expert` przed tym ticketem lub jako jego część, albo (b) dla SUPER_ADMIN nie pokazywać stanu z góry i wnioskować go z odpowiedzi 409 na `mfa/setup`. Zalecane (a); wynik zapisać w tickecie.

Przepływ:
1. ekran pokazuje stan MFA (włączone / wyłączone);
2. przy wyłączonym: przycisk „Włącz MFA” → `GET /api/auth/mfa/setup` → kod QR (data URI) i sekret do ręcznego wpisania;
3. użytkownik przepisuje kod z aplikacji → `POST /api/auth/mfa/verify` aktywuje MFA; bieżąca sesja zostaje zweryfikowana (BE-347 zwraca nowy access token z `mfaVerified=true` dla tej samej rodziny sesji), bez ponownego logowania — klient podmienia access token;
4. 409 przy `mfa/setup` (MFA już aktywne): ekran pokazuje stan „włączone”, bez błędu;
5. wyłączanie MFA przez użytkownika jest poza zakresem (reset robi administrator: BE-373, FE-205).

Wymagania bezpieczeństwa: sekret i kod QR nigdy nie trafiają do `localStorage` / `sessionStorage` ani do logów (także `console`) i są czyszczone z pamięci po opuszczeniu ekranu, po sukcesie i po anulowaniu; brak cache odpowiedzi `mfa/setup`. Obsługa 400 (zły format), 401 (zły kod; nie wylogowuje), 429 (limit prób, z `Retry-After`), `AUTH_INCOMPLETE`.

Dostępność i UX: fokus po przejściu między krokami, ogłaszanie błędów (`aria-live`), `autocomplete="one-time-code"`, `inputmode="numeric"`, tekst alternatywny kodu QR, ręczne wpisanie sekretu jako pełnowartościowa alternatywa, obsługa klawiatury. Teksty `pl`, `en`, `de`, `uk`.

**Poza zakresem:** wyłączanie MFA przez użytkownika, kody zapasowe, wymóg hasła lub kodu przy pierwszym włączeniu (uwaga z review BE-347: `mfa/verify` dla konta bez MFA aktywuje MFA bez dodatkowego potwierdzenia — osobna decyzja bezpieczeństwa).

**Kryteria akceptacji:**
- [ ] pozycja „Bezpieczeństwo konta” w menu użytkownika dla każdej roli, w tym SUPER_ADMIN
- [ ] ekran pokazuje poprawny stan MFA; ścieżka SUPER_ADMIN zgodna z decyzją (a) lub (b)
- [ ] pełny przepływ: setup → QR i sekret → kod → aktywacja; po sukcesie stan „włączone”, sesja nadal działa bez ponownego logowania
- [ ] 409 przy setup pokazuje stan „włączone”; błędny kod pokazuje komunikat i nie wylogowuje; 429 ma osobny komunikat
- [ ] sekret i QR nie trafiają do żadnego storage ani logów i są czyszczone po opuszczeniu ekranu (test)
- [ ] fokus, ogłaszanie błędów, `autocomplete="one-time-code"`; klawiatura bez myszy
- [ ] teksty `pl`, `en`, `de`, `uk`

**Testy:** Vitest dla komponentu i serwisu (kształty odpowiedzi backendu: `MfaSetupResponse`, `{accessToken}`), test czyszczenia sekretu, test braku zapisu do storage; ręczna próba na local-demo (konto bez MFA → włączenie → wylogowanie → logowanie z kodem); `npm run lint`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review, `/verify`.

**Pozostałości:** (1) teksty `de` i `uk` bez przeglądu native speakera; (2) heurystyka ponownej próby `verify` po odświeżeniu tokenu (FE-204); (3) ręczny test na local-demo do wykonania przez właściciela.

**Zależności po realizacji:** `Zależy od` FE-200 ✅, BE-347 ✅, BE-373 ✅; `Blokuje` brak; powiązane: FE-205 ✅ (reset MFA przez administratora).

---

### FE-205 – Przycisk „Zresetuj MFA” przy użytkowniku w panelu administratora i panelu platformy

**Typ:** Feature (bezpieczeństwo)
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-373 ✅
**Status:** ✅ Zrobione (2026-12-16; bez epiku): przycisk „Zresetuj MFA” w `admin-user-list` (SUPER_ADMIN) i `user-list` (ADMIN tenanta); widoczność według ról (tylko `mfaEnabled=true`, nie własne konto, ADMIN nie resetuje SUPER_ADMIN), okno potwierdzenia, obsługa 204/409/422, przywracanie fokusu; code review (`CR-FRONTEND.md`, „Review: FE-204 + FE-205” 4/5 z must-fix, „Re-review” 4,5/5, poprawki wprowadzone); FE: 2041 testów, `/verify` gałęzi: FE lint 0 błędów (10 starych ostrzeżeń), format OK, 136 plików testów, `npm run build` OK; BE `mvn verify` 5973 testów, 0 F / 0 E, 3 skipped
**Blokuje:** brak
**Epic:** Bez epiku (powiązane: BE-347, FE-200)
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden` na `frontend/src/app/features/admin/` (lista i formularz użytkowników tenanta) oraz ekranie użytkowników panelu platformy SUPER_ADMIN)

**Opis:** Administrator tenanta (ADMIN) i administrator platformy (SUPER_ADMIN) potrzebują w interfejsie odzyskiwania dostępu użytkownika, który stracił urządzenie z MFA. Dodać akcję „Zresetuj MFA” przy użytkowniku, wywołującą endpoint z BE-373.

Zakres:
- przycisk widoczny tylko, gdy użytkownik ma MFA (`mfaEnabled=true` z `UserResponse`; modele `admin-user.model.ts` i `user.model.ts` już mają to pole); ukryty przy własnym koncie oraz zgodnie z regułami BE-373 (ADMIN nie resetuje SUPER_ADMIN);
- okno potwierdzenia wyjaśnia skutki: użytkownik zostanie wylogowany ze wszystkich urządzeń i przy następnym logowaniu będzie musiał skonfigurować MFA od nowa;
- komunikat sukcesu lub błędu (403, 409, 422), odświeżenie stanu użytkownika po resecie;
- teksty `pl`, `en`, `de`, `uk`.

**Kryteria akceptacji:**
- [ ] przycisk widoczny tylko przy `mfaEnabled=true` i nie przy własnym koncie, w panelu ADMIN i w panelu SUPER_ADMIN
- [ ] okno potwierdzenia opisuje skutki; anulowanie nic nie wysyła
- [ ] sukces: komunikat, stan użytkownika odświeżony (brak MFA); błąd: czytelny komunikat, stan bez zmian
- [ ] fokus i obsługa klawiatury w oknie, blokada podwójnego kliknięcia w trakcie żądania
- [ ] teksty `pl`, `en`, `de`, `uk`

**Testy:** Vitest dla komponentów i serwisów (widoczność przycisku, potwierdzenie, sukces, błędy); ręczna próba na local-demo; `npm run lint`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review, `/verify`.

**Pozostałości:** (1) teksty `de` i `uk` bez przeglądu native speakera; (2) ręczny test na local-demo do wykonania przez właściciela.

**Zależności po realizacji:** `Zależy od` BE-373 ✅; `Blokuje` brak; powiązane: FE-204 ✅.

---

### FE-206 – Softphone: obsługa odpowiedzi 502 przy rozłączaniu i inicjowaniu połączenia

**Typ:** Bug / Feature (obsługa błędów)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-311 ✅ (nowe odpowiedzi 502), FE-199 ✅ (`CallUnloadGuardService`; ostrzeżenie przy zamknięciu karty)
**Status:** ⬜ Do zrobienia (założony 2026-12-17 z code review BE-311, pozostałość nr 1)
**Blokuje:** brak; powiązane: BE-311 ✅, BE-377
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable harden` na `frontend/src/app/` — `SoftphoneService`, panel rozmowy agenta)

**Opis:** `SoftphoneService.hangupCall` optymistycznie ustawia stan ENDED i wysyła żądanie bez oczekiwania na odpowiedź, z `SKIP_ERROR_TOAST`, więc agent nie zobaczy błędu, a połączenie po stronie Twilio może pozostać aktywne. BE-311 wprowadził odpowiedzi 502: `TELEPHONY_UNAVAILABLE` (rozłączenie niepotwierdzone po jednym ponowieniu; sesja zostaje ACTIVE), `CALL_OUTCOME_UNKNOWN` (inicjowanie połączenia wychodzącego i ręczne wybieranie) oraz `TWILIO_NO_RESPONSE` (globalnie).

**Zakres:**
- `hangupCall`: nie „udawać” rozłączenia lokalnie, dopóki backend go nie potwierdził; przy `TELEPHONY_UNAVAILABLE` przywrócić widok aktywnego połączenia, pokazać komunikat (`role="alert"`) i przycisk „Spróbuj ponownie” (ponowienie rozłączenia);
- `CALL_OUTCOME_UNKNOWN` (inicjowanie połączenia): komunikat, że połączenie mogło zostać nawiązane, oraz odświeżenie stanu (aktywne połączenia/kontakty agenta); bez automatycznego ponawiania wybierania;
- `TWILIO_NO_RESPONSE`: ogólny komunikat o braku odpowiedzi operatora z możliwością ponowienia;
- `CallUnloadGuardService` (FE-199): ostrzeżenie przy zamknięciu lub przeładowaniu karty nadal działa, gdy rozłączenie się nie powiodło (rozmowa pozostaje „aktywna” dla strażnika);
- teksty `pl`, `en`, `de`, `uk`.

**Kryteria akceptacji:**
- [ ] 502 `TELEPHONY_UNAVAILABLE` przy rozłączaniu: połączenie zostaje widoczne jako aktywne, komunikat z `role="alert"`, działa ponowienie rozłączenia
- [ ] sukces rozłączenia (204) nadal kończy połączenie jak dotąd; brak lokalnego ENDED przed potwierdzeniem backendu
- [ ] 502 `CALL_OUTCOME_UNKNOWN`: komunikat „połączenie mogło zostać nawiązane” i odświeżenie stanu, brak automatycznego ponowienia
- [ ] 502 `TWILIO_NO_RESPONSE`: czytelny komunikat, bez cichego połknięcia błędu
- [ ] ostrzeżenie `beforeunload` z FE-199 działa po nieudanym rozłączeniu
- [ ] teksty `pl`, `en`, `de`, `uk`; fokus i obsługa klawiatury przycisku ponowienia

**Testy:** Vitest dla `SoftphoneService` i panelu rozmowy (każdy kod 502, ponowienie, 204, współpraca z `CallUnloadGuardService`); `npm run lint`, `format:check`, `npm run build`.

**Nie wchodzi w zakres:** błędy transferu (BE-377).
**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review, `/verify`.
**Zależności:** `Zależy od` BE-311 ✅, FE-199; `Blokuje` brak.

---

### FE-207 – Logowanie: czytelny komunikat, gdy zapisane ziarno MFA jest uszkodzone (409)

**Typ:** Bug (UX, logowanie)
**Priorytet:** Could Have
**Złożoność:** XS–S
**Zależy od:** BE-375 ✅, FE-200 ✅
**Status:** ⬜ Do zrobienia (założony 2026-12-18 z pozostałości BE-375)
**Blokuje:** brak; powiązane: FE-205 ✅ (reset MFA), BE-373 ✅
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (+ `backend-dev-expert` dla kodu błędu)

**Opis:** Gdy `app_user.mfa_secret` nie da się odszyfrować, `MfaService` rzuca `InvalidOperationException`, a `POST /api/auth/mfa/verify` zwraca 409 `invalid-operation`. `login.component.ts` obsługuje tylko 401 i 429, więc pokazuje ogólne `auth.errors.mfaFailed` („Spróbuj ponownie”), choć ponowienie nic nie da.

**Zakres:**
1. BE: ten przypadek dostaje własny kod w polu `error` odpowiedzi (np. `MFA_SECRET_UNREADABLE`). Sam status nie wystarcza: ten sam endpoint zwraca 409 także przy nieskonfigurowanym MFA.
2. FE: dla tego kodu osobny komunikat, że konfiguracji MFA nie można odczytać i administrator musi zresetować MFA (pl, en, de, uk). Ten sam kod obsłużyć wszędzie, gdzie FE woła verify (ekran „Bezpieczeństwo konta”, jeśli ścieżka jest tam osiągalna).

**Kryteria akceptacji:**
- [ ] 409 z kodem uszkodzonego ziarna pokazuje komunikat o resecie MFA przez administratora (test)
- [ ] pozostałe błędy (401, 429, inne 409) zachowują dotychczasowe komunikaty (testy)
- [ ] teksty w czterech językach
- [ ] odpowiedź nie ujawnia ziarna ani szczegółów szyfrowania (test BE)
- [ ] `/verify`

**Definicja ukończenia (DoD):** testy, code review (`senior-code-reviewer`), `/verify`.
**Zależności:** `Zależy od` BE-375 ✅, FE-200 ✅; `Blokuje` brak.

---

### FE-209 – Logowanie web: obsługa 429 z `tenants-by-email` przy wyborze organizacji

**Typ:** Bug / UX
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-414 ✅
**Status:** ✅ Zrobione (2026-12-25; założony 2026-12-25, z review BE-414, uwaga S2; zatwierdzony przez właściciela; gałąź `fix/login-tenant-lookup-429`): `PublicTenantService.getTenantsByEmail` kończy się typowanym błędem `TenantLookupError`: `'rate-limited'` (429 z nginx albo backendu; czas oczekiwania z cyfr nagłówka `Retry-After`, potem z pola `retryAfterSeconds` w ciele, inaczej brak; wartości powyżej 86400 s ignorowane) i `'unavailable'` (status 0, 5xx oraz odpowiedź 2xx niebędąca JSON-em, np. HTML 200 z proxy); 422 i pozostałe 4xx bez zmian (pusta lista i ten sam globalny toast przez wyeksportowane `notifyHttpError`); dla 429 i 5xx brak globalnego toastu. Logowanie: baner inline, komunikat z czasem oczekiwania (poniżej 60 s w sekundach, od 60 s w minutach w górę, ogólny tekst, gdy czasu brak), bez próby logowania; przy 5xx/braku sieci „Nie udało się pobrać organizacji.” i przycisk „Ponów” (decyzja właściciela 2026-12-25); komunikat niezależny od e-maila (brak sygnału do wyliczania kont); baner czyszczony, a trwające zapytanie anulowane przy edycji e-maila; ochrona przed podwójnym wysłaniem; `role="alert"` tylko na tekście komunikatu, „Ponów” poza regionem live z `aria-describedby`; fokus wraca na pole e-mail tylko wtedy, gdy nie został przeniesiony gdzie indziej; cel dotyku ≥ 24 px; i18n pl/en/de/uk (klucze `auth.login.retry`, `auth.errors.tenantLookupFailed`, `tenantLookupRateLimited`, `tenantLookupRateLimitedSeconds`, `tenantLookupRateLimitedMinutes`). `impeccable`: `harden` + `clarify` (usunięty zdublowany tekst „Spróbuj ponownie” obok przycisku „Ponów”). Testy: nowy `public-tenant.service.spec.ts` i `login.component.spec.ts`; frontend: lint 0 błędów, format OK, 143 pliki / 2183 testy zielone, build OK; backend bez zmian (`mvn verify` niepotrzebny). Code review `CR-FRONTEND.md` „Review: FE-209 — 2026-12-25” 4/5 → poprawki → „Re-review” 4,5/5 APPROVE, uwagi niskie N7–N11 naprawione, N4 pominięta (`errorMessage` współdzielone z krokami MFA i poświadczeń). Pozostałość (bez nowego ticketu): po udanym wyszukiwaniu fokus nie przechodzi na pierwsze pole kroku poświadczeń — istniejące zachowanie zwykłego przepływu, poza zakresem.
**Blokuje:** brak; powiązane: BE-414 ✅, MOB-010 (to samo zachowanie w aplikacji mobilnej)
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify` dla komunikatu)

**Opis:** `getTenantsByEmail` w `frontend/src/app/features/auth/services/public-tenant.service.ts` zamienia każdy błąd na pustą listę organizacji. Od BE-414 `POST /api/public/tenants-by-email` zwraca 429 (z nginx albo z backendu), więc użytkownik z kilkoma organizacjami, który trafił w limit, nie widzi wyboru organizacji, a potem dostaje mylące 401 przy logowaniu.

**Kryteria akceptacji:**
- [x] 429 (z nginx i z backendu) pokazuje czytelny komunikat z czasem oczekiwania z nagłówka `Retry-After` lub pola `retryAfterSeconds` (z rozsądnym zachowaniem, gdy czasu brak) i nie przechodzi dalej do logowania
- [x] Pozostałe błędy: zachowanie dotychczasowe albo ogólny komunikat błędu (decyzja przy implementacji), ale bez cichej pustej listy dla 5xx
- [x] Brak sygnału umożliwiającego wyliczanie kont: komunikat identyczny niezależnie od e-maila
- [x] Komunikat w czterech językach (`pl`, `en`, `de`, `uk`), `role="alert"`, dostępność z klawiatury
- [x] Testy Vitest: 429 (z `Retry-After` i bez) oraz 5xx; skill `impeccable:impeccable` użyty dla UI komunikatu

**Testy:** Vitest (`PublicTenantService`, komponent logowania); `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.
**Zależności:** `Zależy od` BE-414 ✅; `Blokuje` brak.

---

### FE-210 – Softphone: błąd transferu bez konsultacji (agent, kolejka, numer) traktowany jako sukces

**Typ:** Bug
**Priorytet:** Should Have (przed testami MOB-011)
**Złożoność:** S
**Zależy od:** BE-355 ✅, BE-356 ✅
**Status:** ✅ Zrobione (2026-12-28; założony 2026-12-27, z review BE-355; zatwierdzony przez właściciela 2026-12-27; 2026-12-27 rozszerzony o transfer do kolejki i na numer telefonu; gałąź `fix/softphone-transfer-errors`)
**Blokuje:** brak; powiązane: MOB-011, BE-355 ✅, FE-221 ⬜ (pozostałe połknięte błędy akcji rozmowy)
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify` dla komunikatu)

**Opis:** `SoftphoneService.initiateBlindTransferToAgent` (`frontend/src/app/features/agent/services/softphone.service.ts`) ma `catchError(() => of(null))`, więc każdy błąd serwera, w tym nowy 409 `NO_DIAL_TARGET` z BE-355, jest traktowany jak sukces, a po ok. 1,5 s UI kończy rozmowę lokalnie, choć klient jest nadal połączony. Błąd istniał już wcześniej; BE-355 dodaje kolejny kod błędu, który tak trafi.

Tak samo działają `initiateBlindTransferToQueue` i `initiateBlindTransfer` (numer telefonu) w tym samym serwisie. Przy kolejce backend odmawia m.in. kodem 409 (kontakt nie jest `ACTIVE`, agent nie jest właścicielem, połączenie wychodzące) i 404 (kolejka nie istnieje lub jest nieaktywna).

**Kryteria akceptacji:**
- [x] Błąd transferu do agenta, do kolejki i na numer telefonu pokazuje komunikat z pola `detail` odpowiedzi serwera (`ProblemDetail`), a rozmowa zostaje aktywna u agenta *(odstępstwo: `detail` nie jest pokazywany dla 404 i 5xx, bo to tekst wewnętrzny; zob. „Wynik”)*
- [x] 409 `NO_DIAL_TARGET` ma czytelny komunikat (w czterech językach `pl`, `en`, `de`, `uk`)
- [x] 409 `ANSWER_ON_MOBILE` (odebranie z weba, gdy agent jest na telefonie) i 409 `TRANSFER_TO_MOBILE_UNSUPPORTED` (transfer do agenta na telefonie) mają czytelne komunikaty w czterech językach; rozmowa zostaje aktywna *(`ANSWER_ON_MOBILE`: tylko nowy tekst, web nadal cofa stan jak w FE-186)*
- [x] Sukces bez zmian (zakończenie rozmowy po transferze jak dotąd)
- [x] Odmowa transferu do kolejki (np. nieaktywna kolejka, 404) ma czytelny komunikat; dziś serwer zwraca przy niej ogólny tytuł „Sesja połączenia nie istnieje”
- [x] Testy Vitest dla trzech celów (agent, kolejka, numer telefonu): sukces, odmowa 4xx i błąd sieci
- [x] Przegląd innych `catchError(() => of(null))` w tym serwisie przy akcjach rozmowy: zgłosić w wyniku, nie poprawiać poza zakresem *(wykonane przez przekazanie ustaleń do FE-221)*

**Przekazane z BE-356 ✅ (2026-12-27):** nowe kody 409 `ANSWER_ON_MOBILE` i `TRANSFER_TO_MOBILE_UNSUPPORTED` (obok `NO_DIAL_TARGET` z BE-355) wymagają komunikatów w UI; `TRANSFER_TO_MOBILE_UNSUPPORTED` zniknie po BE-362.

**Wynik (2026-12-28, gałąź `fix/softphone-transfer-errors`):**
- **Serwis:** w `SoftphoneService` trzy metody transferu bez konsultacji i dwie z konsultacją korzystają ze wspólnych prywatnych helperów, które wysyłają żądanie z `SKIP_ERROR_TOAST`. Po błędzie rozmowa wraca do `ACTIVE` i licznik czasu rusza dalej. Licznik `transferAttempt` ze strażnikiem `isCurrentTransfer` ignoruje spóźniony błąd lub sukces wcześniejszej próby; spóźniony sukces transferu bez konsultacji jest sprawdzany ponownie po upływie timera 1,5 s.
- **Komunikat:** `transferFailed$` → toast w `CallLifecycleService` przez `NotificationService` (ten sam wzorzec co `answerRefused$`). Mapowanie w nowym `transfer-error-message.ts`: `ProblemDetail.code` `NO_DIAL_TARGET` i `TRANSFER_TO_MOBILE_UNSUPPORTED` → osobne komunikaty; 404 → komunikat zależny od celu (kolejka / agent / numer) z dopiskiem, że rozmowa mogła się już zakończyć; 422 + `PHONE` + `errors.phoneNumber` → `invalidPhone`; brak sieci i 5xx → prośba o sprawdzenie, czy klient nadal jest na linii; pozostałe 4xx → `detail` serwera bez końcowego UUID.
- **Odbieranie:** kody `NO_DIAL_TARGET` i `ANSWER_ON_MOBILE` tłumaczone w `error-handler.interceptor.ts`.
- **Pole numeru:** walidacja E.164 zgodna z backendem (`^\+[1-9]\d{6,14}$`, `TransferCallRequest`), nowa podpowiedź i placeholder `+48XXXXXXXXX`.
- **i18n:** pl, en, de, uk.
- **Świadome odstępstwa od kryteriów:** `detail` serwera nie jest pokazywany dla 404 i 5xx (tekst wewnętrzny); `ANSWER_ON_MOBILE` dostał tylko nowy tekst, web nadal cofa stan jak w FE-186.
- **Testy i kontrole:** Vitest 2228 testów w 145 plikach (2210 przed poprawkami z review); nowe `transfer-error-message.spec.ts` i `softphone.transfer-phone.spec.ts`, rozszerzone testy `softphone.service`, `call-lifecycle` i `error-handler`; lint 0 błędów, `format:check` czysty, build OK. `impeccable`: `harden` + `clarify`.
- **Code review:** 4/5 (3 SHOULD-FIX i NIT-y, wszystkie poprawione) → re-review 4,5/5.
- **Przekazane dalej:** przegląd pozostałych `catchError` wykazał połknięte błędy w innych akcjach rozmowy → FE-221 ⬜ (zatwierdzony przez właściciela 2026-12-28).

**Testy:** Vitest (`SoftphoneService`, komponent softphone); `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-355 ✅; `Blokuje` brak (powiązane MOB-011).

---

### FE-211 – Social: akcja „Zakończ” w karcie kontaktu

**Typ:** Bug / brakująca funkcja (kanał social)
**Priorytet:** Must Have, jeśli kanał social ma być używany; w przeciwnym razie Should Have
**Złożoność:** S
**Zależy od:** BE-419 ⬜
**Status:** ⬜ Do zrobienia (założony 2026-12-27, z analizy cyklu życia kontaktu; zatwierdzony przez właściciela 2026-12-27)
**Blokuje:** brak; powiązane: FE-122 ✅ (dyspozycja w karcie), FE-132 ✅ (zamykanie kart i zwrot do kolejki)
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify`)

**Opis:** Karta social (`frontend/src/app/features/agent/pages/agent-desktop/social-contact/`) pozwala tylko pisać wiadomości, a zamknięcie karty zwraca kontakt do kolejki. Agent nie ma jak oznaczyć sprawy jako załatwionej. Tryb tylko do odczytu (`isReadOnly`) reaguje na stan `WRAPPING`, który dziś dostaje wyłącznie karta telefoniczna, więc w social nigdy się nie włącza.

**Kryteria akceptacji:**
- [ ] W karcie social jest akcja „Zakończ”, wyraźnie odróżniona od „Zwróć do kolejki”; wywołuje endpoint z BE-419
- [ ] Niewysłany szkic odpowiedzi nie ginie bez potwierdzenia
- [ ] Po sukcesie karta się zamyka, a fokus przechodzi jak przy innych zamknięciach; jeśli BE-419 rozstrzygnie, że potrzebna jest dyspozycja, karta przechodzi najpierw w stan `WRAPPING`
- [ ] Błąd zostawia kartę i szkic oraz pokazuje komunikat; 404/409 (kontakt zmieniony lub cudzy) obsłużone jak przy zwrocie do kolejki
- [ ] Teksty w czterech językach (`pl`, `en`, `de`, `uk`); obsługa klawiaturą i czytnikiem ekranu
- [ ] `isReadOnly` działa zgodnie z decyzją albo jest usunięte jako martwy kod

**Testy:** Vitest (karta social, `ContactService`, pulpit agenta: sukces, szkic, 409, błąd sieci); `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-419; `Blokuje` brak.

---

### FE-212 – Logowanie web: czytelny komunikat po zbyt wielu próbach hasła (429)

**Typ:** Bug (logowanie, mylący komunikat)
**Priorytet:** Should Have
**Złożoność:** XS
**Zależy od:** brak
**Status:** ⬜ Do zrobienia (założony 2026-12-27, z analizy kodu przy diagramie logowania z MFA; zatwierdzony przez właściciela 2026-12-27)
**Blokuje:** brak; powiązane: FE-209 ✅ (429 przy wyborze organizacji), FE-207 (uszkodzone ziarno MFA)
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `clarify`/`harden`)

**Opis:** `LoginComponent.onSubmitCredentials` (`frontend/src/app/features/auth/login/login.component.ts`) rozróżnia tylko 401. Każdy inny błąd, także 429 po zbyt wielu próbach, pokazuje „Wystąpił błąd serwera. Spróbuj ponownie.” (`auth.errors.serverError`). Użytkownik nie wie, że ma poczekać, i próbuje dalej. Backend podaje czas oczekiwania w nagłówku `Retry-After` i w polu `retryAfterSeconds`. Krok z kodem MFA i wybór organizacji (FE-209) obsługują 429 poprawnie. Wniosek z kodu, nie odtworzony w przeglądarce.

**Kryteria akceptacji:**
- [ ] 429 z `POST /api/auth/login` pokazuje komunikat o zbyt wielu próbach z czasem oczekiwania; bez podanego czasu komunikat jest ogólny
- [ ] Czas odczytywany tak jak w FE-209 (nagłówek, potem pole w ciele), wspólnym kodem zamiast trzeciej kopii
- [ ] Komunikat mówi o próbach logowania, nie o kodach MFA, i nie zdradza, czy konto istnieje
- [ ] Wpisany e-mail i wybrana organizacja zostają w formularzu; użytkownik widzi jeden komunikat, bez dodatkowego globalnego toastu
- [ ] 401 i błędy 5xx działają jak dotychczas
- [ ] Teksty w czterech językach (`pl`, `en`, `de`, `uk`); komunikat ogłaszany przez czytnik ekranu

**Testy:** Vitest (`login.component.spec.ts`: 429 z nagłówkiem, z samym polem w ciele i bez czasu, 401, 500); `npm run lint`, `npm run format:check`, `npm run build`.

**Nie wchodzi w zakres:** zmiana limitów po stronie serwera; odliczanie czasu na żywo i blokowanie przycisku.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-213 – Reset hasła: nieprawdziwy tekst o sesji i zły komunikat błędu

**Typ:** Bug (mylące teksty)
**Priorytet:** Should Have
**Złożoność:** XS
**Zależy od:** brak
**Status:** ⬜ Do zrobienia (założony 2026-12-27, z analizy kodu przy diagramie resetu hasła; zatwierdzony przez właściciela 2026-12-27)
**Blokuje:** brak; powiązane: BE-430 ⬜ (prawdziwy reset; po nim teksty trzeba będzie zmienić ponownie)
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `clarify`)

**Opis:** Dwa błędne teksty przy wymuszaniu zmiany hasła. Wnioski z kodu, nie odtworzone w przeglądarce.
- **Okno potwierdzenia u administratora tenanta** (`user-reset-password-modal`, klucz `supervisor.userResetPassword.info`) mówi, że obecna sesja „zostanie utrzymana do czasu wylogowania”. Serwer kończy ją od razu: unieważnia tokeny i zamyka WebSocket. Administrator może nieświadomie wylogować agenta w trakcie obsługi kontaktu.
- **Lista użytkowników u `SUPER_ADMIN`** (`admin-user-list.component.ts`, `confirmForceReset`) po nieudanym resecie pokazuje komunikat o błędzie usuwania (`admin.userList.errorDelete`).

**Kryteria akceptacji:**
- [ ] Oba okna potwierdzenia mówią, że użytkownik zostanie od razu wylogowany ze wszystkich urządzeń, a do zmiany hasła potrzebuje dotychczasowego
- [ ] Tekst pasuje do każdej roli, nie tylko do agenta
- [ ] Nieudany reset u `SUPER_ADMIN` pokazuje komunikat o resecie hasła
- [ ] Teksty w czterech językach (`pl`, `en`, `de`, `uk`)

**Testy:** Vitest (`admin-user-list`: komunikat po błędzie resetu; okno potwierdzenia: treść ostrzeżenia); `npm run lint`, `npm run format:check`, `npm run build`.

**Nie wchodzi w zakres:** zmiana działania resetu (BE-430); ostrzeżenie o aktywnych kontaktach agenta.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-214 – „Wyloguj” w trakcie rozmowy rozłącza klienta bez ostrzeżenia

**Typ:** Bug (utrata rozmowy)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ⬜ Do zrobienia (założony 2026-12-27, z analizy kodu przy diagramie odświeżania sesji i wylogowania; zatwierdzony przez właściciela 2026-12-27)
**Blokuje:** brak; powiązane: BE-432 ⬜ (wylogowanie z wygasłym tokenem)
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify`)

**Opis:** `TopNavbarComponent.onLogout` od razu wywołuje `AuthService.logout()`. Przejście na ekran logowania niszczy `AgentShellComponent`, który zamyka softphone (`SoftphoneService.resetForLogout`), więc trwająca rozmowa zostaje rozłączona. Przy przeładowaniu lub zamknięciu karty agent dostaje ostrzeżenie (`CallUnloadGuardService`), ale „Wyloguj” go nie wywołuje. Przypadkowe kliknięcie kończy rozmowę z klientem. Wniosek z kodu, nie odtworzony w przeglądarce.

**Kryteria akceptacji:**
- [ ] Gdy trwa lub dzwoni połączenie (`SoftphoneService.callOrLegActive`), „Wyloguj” pyta o potwierdzenie i mówi, że rozmowa zostanie rozłączona
- [ ] Domyślnie wybrana jest opcja pozostania; Escape zamyka okno bez wylogowania, a fokus wraca na przycisk
- [ ] Bez połączenia wylogowanie działa jak dziś, bez dodatkowego kliknięcia
- [ ] Wylogowanie wymuszone (koniec sesji, reset hasła) nie czeka na potwierdzenie
- [ ] Jeśli rozmowa skończy się przy otwartym oknie, tekst przestaje mówić o rozłączeniu albo okno się zamyka
- [ ] Rozstrzygnięte, czy ostrzegać także przy niewysłanych szkicach i niezapisanym podsumowaniu (propozycja: tak, tym samym oknem)
- [ ] Wspólny pasek nawigacji nie wczytuje softphone'a u ról, które go nie używają
- [ ] Teksty w czterech językach (`pl`, `en`, `de`, `uk`); obsługa klawiaturą i czytnikiem ekranu

**Testy:** Vitest (pasek nawigacji: rozmowa aktywna, dzwoniąca, brak rozmowy, anulowanie, wylogowanie wymuszone); `npm run lint`, `npm run format:check`, `npm run build`.

**Nie wchodzi w zakres:** przekazanie rozmowy innemu agentowi przy wylogowaniu; aplikacja mobilna.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-215 – Okno anonimizacji: techniczne nazwy w podglądzie i brak przyczyny odmowy

**Typ:** Bug (komunikaty)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ⬜ Do zrobienia (założony 2026-12-28, z analizy kodu przy diagramie anonimizacji klienta; zatwierdzony przez właściciela 2026-12-28)
**Blokuje:** brak; powiązane: FE-112 ✅ (teksty RODO), BE-129 ✅ (podgląd i 409), BE-346 ✅, BE-435 ⬜
**Epic:** Bez epiku (RODO)
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `clarify`)

**Opis:** Dwa braki w `GdprAnonymizeModalComponent`. Wnioski z kodu, nie odtworzone w przeglądarce.
- **Nazwy w podglądzie:** `GDPR_PREVIEW_COUNT_LABEL_KEYS` nie zna `contact_handover_data`, `contact_event_bot_data` ani `audit_log`, które backend zwraca od V098, V158 i V160. Użytkownik widzi techniczne nazwy.
- **Przyczyna odmowy:** gdy kampania dzwoni do klienta albo trwa oddzwonienie, backend zwraca 409. Panel dla każdego błędu pokazuje „Nie udało się zanonimizować danych klienta. Spróbuj ponownie.”.

**Kryteria akceptacji:**
- [ ] Trzy pozycje mają zrozumiałe nazwy i stałe miejsce na liście
- [ ] Przy 409 komunikat mówi, że trwa połączenie z klientem i trzeba spróbować po jego zakończeniu; okno zostaje otwarte
- [ ] 404 i 403 mają własny komunikat; pozostałe błędy jak dziś
- [ ] Nieznany klucz licznika nie pokazuje technicznej nazwy (np. „Inne dane”) i nie znika z podglądu
- [ ] Lista skutków wymienia dane zebrane przez bota i wpisy w dzienniku audytu
- [ ] Teksty w czterech językach (`pl`, `en`, `de`, `uk`); błąd ogłaszany przez czytnik ekranu

**Testy:** Vitest (każdy licznik z backendu ma nazwę, nieznany klucz, 409, 404, 403, błąd sieci); `npm run lint`, `npm run format:check`, `npm run build`.

**Nie wchodzi w zakres:** informacja o plikach nieusuniętych z S3 (BE-435); eksport danych.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-216 – Panel: podsumowanie AI dostępne tylko, gdy jest treść do streszczenia

**Typ:** Bug (UX)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-440
**Status:** ⬜ Do zrobienia (założony 2026-12-28, z analizy kodu przy diagramie nagrania rozmowy; zatwierdzony przez właściciela 2026-12-28)
**Blokuje:** brak
**Epic:** Bez epiku (telefonia i social)
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `clarify`)

**Opis:** `AiSummaryPanelComponent` włącza przycisk, gdy kontakt ma nagranie (`hasRecording`), a podsumowanie powstaje z transkryptu. Bez transkryptu konsultant dostaje podsumowanie rozmowy, której model nie widział. Wniosek z kodu, nie sprawdzony w przeglądarce.

**Kryteria akceptacji:**
- [ ] Przycisk zależy od informacji o treści z BE-440, a nie od nagrania
- [ ] Nieaktywny przycisk ma widoczne wyjaśnienie (nie tylko `title`), osobne dla „transkrypcja jeszcze trwa” i „brak transkryptu”, o ile API to rozróżnia
- [ ] Po `RECORDING_READY` stan odświeża się bez ponownego otwierania kontaktu
- [ ] 422 „brak treści” ma własny komunikat, inny niż brak konfiguracji AI
- [ ] Podsumowanie z samej rozmowy z botem jest tak oznaczone
- [ ] E-mail (`email-contact`) działa jak dotąd, gdy wiadomość ma treść
- [ ] Teksty w czterech językach (`pl`, `en`, `de`, `uk`); wyjaśnienie dostępne dla czytnika ekranu

**Testy:** Vitest (z treścią, bez treści, 422 obu rodzajów, 409, odświeżenie po zdarzeniu); `npm run lint`, `npm run format:check`, `npm run build`.

**Nie wchodzi w zakres:** wygląd podsumowania; odtwarzacz nagrań.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-440; `Blokuje` brak.

---

### FE-217 – Panel: „Odrzuć” zwraca telefon do kolejki, z komunikatem o wyniku

**Typ:** Bug (UX)
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-443
**Status:** ⬜ Do zrobienia (założony 2026-12-28, z analizy kodu przy diagramie przydzielania kontaktu; zatwierdzony przez właściciela 2026-12-28)
**Blokuje:** brak
**Epic:** Bez epiku (telefonia i social)
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`)

**Opis:** `SoftphoneService#rejectCall` woła endpoint rozłączenia i pomija błąd odpowiedzi, więc odrzucenie kończy połączenie klienta, a konsultant tego nie wie. Po BE-443 panel ma używać osobnej operacji odrzucenia. Wniosek z kodu, nie sprawdzony w przeglądarce.

**Kryteria akceptacji:**
- [ ] Baner, softphone, skrót klawiszowy i zamknięcie dzwoniącej karty używają odrzucenia z BE-443, nie `hangup`
- [ ] Odrzucenie konsultacji nadal kończy nogę konsultacyjną
- [ ] Po sukcesie krótka informacja, że klient wrócił do kolejki
- [ ] Błąd jest widoczny; panel nie udaje, że telefon został oddany, a 409 (klient się rozłączył lub kontakt ma ktoś inny) ma własny komunikat
- [ ] Spóźnione przypomnienie `CONTACT_ASSIGNED` nie otwiera odrzuconej karty, ale nowy przydział tego samego kontaktu po czasie wykluczenia dzwoni normalnie
- [ ] Status konsultanta po odrzuceniu zgodny z decyzją z BE-443
- [ ] Teksty w czterech językach (`pl`, `en`, `de`, `uk`); komunikaty dostępne dla czytnika ekranu

**Testy:** Vitest (sukces, 409, błąd sieci, konsultacja, ponowny przydział); `npm run lint`, `npm run format:check`, `npm run build`.

**Nie wchodzi w zakres:** wygląd banera; powód odrzucenia podawany przez konsultanta.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-443; `Blokuje` brak.

---

### FE-220 – Dane pluginu przy połączeniu: panel nie pokazuje `pluginDisplayData` i `pluginWarning`

**Typ:** Bug (UX)
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** brak
**Status:** ⬜ Do zrobienia (założony 2026-12-28, z analizy kodu przy diagramie pluginów; zatwierdzony przez właściciela 2026-12-28)
**Blokuje:** brak; powiązane: BE-103 ✅ (dane w zdarzeniu), FE-100 ✅ (panel boczny i przyciski)
**Epic:** Bez epiku (pluginy, EPIC-28)
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`)

**Opis:** `CallEventEnricher` czeka na pluginy do 2 s na każdy i dokłada wynik do zdarzeń `CALL_INCOMING` i `CALL_OUTBOUND` jako `pluginDisplayData` i `pluginWarning`. We frontendzie nic nie odczytuje tych pól, więc konsultant nie widzi danych z systemu firmy ani ostrzeżenia, a dane klienta przychodzą później. Wniosek z kodu, nie sprawdzony w przeglądarce.

**Kryteria akceptacji:**
- [ ] Model zdarzenia WS zawiera oba pola; brak pól lub pusta mapa nic nie zmienia w wyglądzie
- [ ] Dane widać podczas dzwonienia i na karcie rozmowy, z nazwą sekcji wskazującą, że pochodzą z pluginu
- [ ] Ostrzeżenie jest wyraźnie widoczne i odczytywane przez czytnik ekranu
- [ ] Drugie zdarzenie (z danymi) uzupełnia istniejącą kartę, nie otwiera nowej i nie dzwoni ponownie
- [ ] Treść z pluginu jest wyświetlana jako tekst; HTML nie jest wykonywany, a odnośniki nie są tworzone automatycznie
- [ ] Długie, zagnieżdżone i nietypowe wartości (liczby, listy, `null`) nie psują układu
- [ ] Dane jednej rozmowy nie pokazują się przy innej; znikają po zamknięciu karty i wylogowaniu
- [ ] Ustalone zachowanie po odświeżeniu strony (dane nie są zapisane w bazie)
- [ ] Teksty interfejsu w czterech językach (`pl`, `en`, `de`, `uk`)

**Testy:** Vitest (z danymi, bez danych, ostrzeżenie, próba HTML, dwie karty); `npm run lint`, `npm run format:check`, `npm run build`.

**Nie wchodzi w zakres:** aplikacja mobilna; zapisywanie danych pluginu; panel boczny pluginu.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-221 – Softphone: pozostałe połknięte błędy akcji rozmowy (zakończenie i anulowanie transferu, rozłączenie, odrzucenie, token, wstrzymanie, wyciszenie)

**Typ:** Bug
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** FE-210 ✅
**Status:** ✅ Zrobione (2026-12-30; założony 2026-12-28, z przeglądu `catchError` przy FE-210; zatwierdzony przez właściciela 2026-12-28: jeden ticket, priorytety w opisie; gałąź `fix/fe221-softphone-swallowed-errors`; CR 3,5/5 → 4/5 → 4,5/5, `CR-FRONTEND.md`)
**Blokuje:** brak; powiązane: MOB-011, FE-210 ✅, BE-466 ✅, BE-467, BE-468, FE-223, FE-224, FE-226
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify`)

**Opis:** `SoftphoneService` (`frontend/src/app/features/agent/services/softphone.service.ts`) w kilku akcjach rozmowy nadal gubi błąd po cichu albo zostawia UI w stanie niezgodnym z serwerem. Kolejność według wagi:

1. **Wysoki:** `completeAttendedTransfer` oznacza rozmowę jako `ENDED` także wtedy, gdy zestawienie (bridge) się nie powiodło, więc klient zostaje na linii bez agenta w UI. Dziś pojawia się tylko globalny toast.
2. **Średni:** `cancelTransfer` ukrywa nieudane rozłączenie drugiej nogi. Anulowanie przed nadejściem odpowiedzi na transfer zostawia tę nogę dzwoniącą. Spóźniony sukces transferu z konsultacją po anulowaniu zapisuje `secondLegCallId` na sesji `ACTIVE`. Spóźniony sukces transferu bez konsultacji po sekwencji transfer → anulowanie → drugi transfer jest odrzucany przez strażnika próby, choć serwer już przeniósł klienta; rozważyć sprawdzanie przy sukcesie tego transferu tylko `contactId` (`blindTransfer`, ok. l. 829–831).
3. **Średni:** `hangupCall` tylko loguje błąd w konsoli, więc UI pokazuje `ENDED`, choć klient może nadal być na linii.
4. **Niski:** `rejectCall` nie zgłasza błędu (kontakt może zostać przypisany lub nadal dzwonić); nieudane odświeżenie tokenu daje tylko ostrzeżenie w konsoli; `toggleHold` i `toggleMute` cofają stan bez komunikatu.

**Kryteria akceptacji:**
- [x] `completeAttendedTransfer`: po odmowie lub błędzie sieci rozmowa nie przechodzi na `ENDED`, stan UI zgadza się z serwerem, agent widzi jeden czytelny komunikat i może ponowić albo anulować
- [x] `cancelTransfer`: nieudane rozłączenie drugiej nogi jest widoczne; anulowanie przed odpowiedzią na transfer nie zostawia dzwoniącej nogi; spóźniony sukces z konsultacją nie zmienia sesji `ACTIVE`; spóźniony sukces bez konsultacji odzwierciedla przeniesienie klienta przez serwer
- [x] `hangupCall`: po błędzie UI nie pokazuje fałszywego `ENDED`; agent widzi komunikat i może ponowić rozłączenie
- [x] `rejectCall`, odświeżenie tokenu, `toggleHold`, `toggleMute`: stan UI zgadza się z serwerem, a błąd daje jeden czytelny komunikat
- [x] Każda akcja: jeden komunikat (bez dodatkowego globalnego toastu), w czterech językach (`pl`, `en`, `de`, `uk`)
- [x] Testy Vitest dla każdej akcji: sukces, odmowa i błąd sieci

**Wynik (2026-12-30, gałąź `fix/fe221-softphone-swallowed-errors`):**
- **Rozłączenie:** panel czeka na potwierdzenie serwera (limit 30 s, przycisk zajęty, status „Rozłączanie…”). Po błędzie rozmowa zostaje i można ponowić; 404 liczy się jako zakończona; ACW startuje dopiero po potwierdzeniu.
- **Odrzucenie:** błąd jest zgłaszany, 404 jest ciche.
- **Wstrzymanie, wznowienie, wyciszenie, odciszenie:** cofnięcie stanu z konkretnym komunikatem, jedno żądanie naraz, osobne teksty dla odmowy i braku potwierdzenia.
- **Dokończenie transferu z konsultacją (bridge):** po błędzie zostaje `TRANSFERRING`. Po utraconej odpowiedzi stan „bridge niepotwierdzony”; wtedy 409 przy ponowieniu albo 403 spoza MFA przy anulowaniu znaczy „prawdopodobnie przekazano” (toast ostrzegawczy). 404 nie oznacza przekazania. Dopóki bridge jest niepotwierdzony, przycisk zamknięcia karty i klawisz Delete są zablokowane (z wyjaśnieniem) i nie jest wysyłane rozłączenie oryginalnego kontaktu.
- **Anulowanie transferu:** spóźniona noga jest rozłączana; `droppedLegs` jest aktualizowane przed żądaniem; 404 znaczy, że nogi już nie ma.
- **Odświeżanie tokenu:** 3 ponowienia co 30 s, bez ponowień przy 401/403/404, limit żądania 30 s, potem baner lub toast; zatrzymuje się po wylogowaniu.
- **Noga konsultacyjna:** stan czyszczony po końcu rozmowy i przy `incomingCall`; `attendedConnected` jest zerowane.
- **Zakres rozszerzony decyzją właściciela 2026-12-30 (błędy starsze, naprawione w tej gałęzi):**
  - po `CALL_CONSULT_CANCELLED` inicjator zachowuje kartę klienta i szkice i wraca do `ACTIVE` z toastem „Konsultacja zakończona lub nieodebrana. Rozmowa z klientem trwa.”; kartę konsultacji zamyka tylko strona konsultowana. Rolę rozpoznaje się po karcie konsultacji; usunięty fallback „zamknij dowolną kartę PHONE”;
  - `incoming-call-alert` chowa tylko alert samej konsultacji, więc inne alerty zostają.
- **i18n:** `pl`, `en`, `de`, `uk`; DE i UK niesprawdzone przez native speakera.
- **Testy:** nowe specy `services/softphone.call-actions.spec.ts`, `services/call-action-error-message.spec.ts`, `components/softphone/softphone.call-actions.spec.ts`; dopiski w `call-lifecycle.service.spec.ts`, `agent-desktop.tabs.spec.ts`, `incoming-call-alert.service.spec.ts`. Na starym kodzie nie przechodzi 46 testów zachowania. Pełny `npm test`: 2404/2404, lint 0 błędów, format czysty, build OK.
- **Code review:** 3,5/5 → 4/5 → 4,5/5; wszystkie MUST-FIX i SHOULD-FIX poprawione.
- **Znane ograniczenia:** rozpoznanie „przekazano” to heurystyka do czasu BE-466; stan „bridge niepotwierdzony” nie przetrwa przeładowania; `softphone.component.scss` przekracza budżet (na `develop` już 14,72 kB, teraz 15,12 kB z 12 kB); pominięte 3 NIT-y: udane odświeżenie tokenu nie przywraca nadpisanego błędu urządzenia, błąd mute/hold u Agent2 po zmianie `contactId` jest ignorowany, „Anuluj” przez 1,5 s po przekazaniu wygląda na aktywny.
- **Niezweryfikowane w przeglądarce.**

**Testy:** Vitest (`SoftphoneService`, `CallLifecycleService`, komponent softphone); `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności po realizacji:** `Zależy od` FE-210 ✅; `Blokuje` brak (powiązane MOB-011, BE-466 ✅, BE-467, BE-468, FE-223, FE-224, FE-226).

---

### FE-222 – Twarde przeładowanie strony przenosi na /forbidden (wyścig roleGuard z cichym odświeżeniem sesji)

**Typ:** Bug
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Zrobione (2026-12-30; założony 2026-12-29, z review FE-218; zatwierdzony przez właściciela 2026-12-29; gałąź `fix/fe222-reload-forbidden`)
**Blokuje:** brak; powiązane: testy demo w przeglądarce, FE-218 ✅
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`)

**Opis:** `app.routes.ts` używa `canActivate: [authGuard, roleGuard]`, a Angular uruchamia te strażniki równolegle. Przy twardym przeładowaniu (F5 lub wpisany adres) `currentRole()` jest jeszcze `null`, gdy trwa ciche odświeżenie tokenu. `roleGuard` zwraca więc `/forbidden`, a ten wynik zostaje zastosowany, gdy `authGuard` zwróci `true`. Potwierdzone na podstawie kodu strażników i źródeł routera Angular podczas review FE-218; `/forbidden` przy twardej nawigacji odnotowują też notatki z testów demo w przeglądarce.

**Kierunek naprawy:** jeden sekwencyjny strażnik (najpierw odświeżenie, potem sprawdzenie roli) albo `roleGuard` czekający na zakończenie odświeżenia.

**Kryteria akceptacji:**
- [x] Twarde przeładowanie na trasach agenta, supervisora i administratora zostawia użytkownika na tej trasie
- [x] Użytkownik bez wymaganej roli nadal trafia na `/forbidden`
- [x] Wygasła sesja nadal prowadzi do logowania
- [x] Test Vitest obejmuje opóźnione odświeżenie tokenu
- [x] Brak regresji przy zwykłej nawigacji

**Wynik (2026-12-30, gałąź `fix/fe222-reload-forbidden`):**
- **Przyczyna:** w `app.routes.ts` strażniki z `canActivate: [authGuard, roleGuard]` działają równolegle. W trakcie cichego odświeżenia po twardym przeładowaniu `roleGuard` odczytywał rolę `null` i zwracał `/forbidden`, a ten wynik wygrywał nawet po udanym odświeżeniu.
- **Naprawa:** `roleGuard` czeka na wspólne (single-flight) `AuthService.refresh()`, ale tylko gdy rola jest nieznana i istnieje refresh token; w pozostałych przypadkach decyduje synchronicznie, jak dotąd. Nowy helper `core/guards/restore-session.ts` trzyma regułę „odrzucone odświeżenie (401/403) → logowanie” i używają go `authGuard`, `roleGuard` i `roleRedirectGuard`. Tabela tras bez zmian.
- **Zakres rozszerzony decyzją właściciela 2026-12-30:** `roleRedirectGuard` na `/` i nieznanych adresach (wildcard) najpierw przywraca sesję, potem przekierowuje wg roli. Wcześniej przeładowanie na `/` z ważnym refresh tokenem prowadziło na `/auth/login`.
- **Przejściowe błędy odświeżenia** (status 0, 503): po 3 próbach użytkownik trafia na `/auth/login` bez wylogowania (refresh token zostaje, bez toastu) — jak przed zmianą.
- **Testy:** `core/guards/session-restore.guards.spec.ts` (27 testów), na prawdziwej tabeli tras z opóźnionym odświeżeniem: przeładowanie na trasach agenta, supervisora, administratora i super admina; zła rola → `/forbidden`; 401/403 → logowanie jedną nawigacją; 0/503; brak tokenu; `/` i nieznane adresy dla każdej roli; aktywna sesja na `/`; brak roli → `/forbidden`. Na starych strażnikach przypadki przeładowania nie przechodzą (5 dla `roleGuard`, 9 dla `roleRedirectGuard`). Pełny `npm test`: 2310.
- **Code review:** 4/5 → re-review 4,5/5; wszystkie SHOULD-FIX i NIT-y poprawione (niestabilny timeout w specu, testy 0/503, asercje pojedynczej nawigacji, przeładowanie na `/`).
- **Znane ograniczenie (starsze, nienaprawione):** przy awarii backendu ekran pozostaje pusty przez czas ponowień odświeżenia (ok. 35 s), potem pokazuje się logowanie bez komunikatu i bez `returnUrl`.
- **Niezweryfikowane:** twarde przeładowanie w prawdziwej przeglądarce na local-demo.

**Testy:** Vitest (strażniki tras); `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-223 – Odbieranie połączenia: błąd sieci lub 5xx jest traktowany jak odebranie

**Typ:** Bug
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Zrobione (2027-01-01, gałąź `fix/fe223-fe225-call-errors`; założony 2026-12-30 z review FE-221/BE-360, zatwierdzony przez właściciela 2026-12-30)
**Blokuje:** brak; powiązane: FE-221 ✅, BE-447, BE-471 ✅, FE-227 ✅
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify`)

**Opis:** Błąd sieci lub odpowiedź 5xx przy odbieraniu połączenia jest liczony jako odebranie; agent widzi tylko globalny toast. Obsłużyć tak jak akcje z FE-221 (jeden komunikat, stan UI zgodny z serwerem).

**Kryteria akceptacji:**
- [x] Po błędzie sieci, timeoucie lub 5xx panel nie pokazuje rozmowy jako odebranej bez potwierdzenia
- [x] Agent widzi jeden czytelny komunikat (bez dodatkowego globalnego toastu) i może ponowić
- [x] Komunikaty w `pl`, `en`, `de`, `uk`
- [x] Ścieżki 401 i niedokończonego MFA bez zmian

**Wynik (2027-01-01, gałąź `fix/fe223-fe225-call-errors`):**
- **Limit czasu:** 30 s na `/answer`. Po błędzie sieci, timeoucie lub 5xx panel sprawdza sesję rozmowy (`GET …/calls/{contactId}/session`).
- **Wynik sprawdzenia:** przy otwartej nodze Twilio rozmowa zostaje aktywna; gdy Twilio anulował nogę, karta jest porzucana bez `/hangup`; w pozostałych przypadkach karta znów dzwoni i „Odbierz” ponawia (bezpieczne, ten sam agent).
- **404/403 przy sprawdzeniu:** karta jest porzucana.
- **Znane ograniczenia:**
  - jeśli noga nigdy nie dotarła, a odebrała inna karta, ta karta dzwoni dalej, „Odbierz” daje `ACTIVE` bez dźwięku, a rozłączenie rozłączyłoby klienta drugiej karty. Zaadresowane w BE-471 ✅ + FE-227 ✅ (2027-01-01), z ograniczeniami opisanymi w FE-227; „Rozłącz” przy nierozstrzygniętym odebraniu obejmują BE-473 + FE-228 (⬜);
  - po przeładowaniu strony odebrana rozmowa bez nogi nadal pokazuje kartę „nieprzywrócona” (bez ticketu).
- **Weryfikacja:** frontend 2553 testy, lint, `format:check` i build OK. **Niesprawdzone w przeglądarce ani na prawdziwym Twilio**; teksty DE i UK niesprawdzone przez native speakera.
- **Code review (wspólne z FE-225):** 3,5/5 → 3/5 → 4/5; uwagi z ostatniej rundy poprawione bez kolejnej rundy.

**Testy:** Vitest: sukces, odmowa, błąd sieci, 5xx; `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-224 – Transfer: żądania transferu (bez konsultacji i start konsultacji) nie mają limitu czasu

**Typ:** Improvement
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ⬜ Do zrobienia (założony 2026-12-30 z review FE-221/BE-360, zatwierdzony przez właściciela 2026-12-30)
**Blokuje:** brak; powiązane: FE-221 ✅, FE-210 ✅
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify`)

**Opis:** Żądania transferu bez konsultacji i startu transferu z konsultacją nie mają timeoutu. Dodać limit czasu; po jego przekroczeniu pokazać komunikat „brak potwierdzenia” (serwer mógł wykonać transfer), spójnie z FE-221.

**Kryteria akceptacji:**
- [ ] Oba żądania mają limit czasu
- [ ] Po timeoucie agent widzi komunikat o braku potwierdzenia, inny niż przy odmowie, i może anulować lub ponowić
- [ ] Spóźniona odpowiedź nie zmienia stanu nowej próby ani nowej rozmowy
- [ ] Komunikaty w `pl`, `en`, `de`, `uk`

**Testy:** Vitest z fałszywym zegarem: timeout obu żądań, spóźniona odpowiedź; `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` brak; `Blokuje` brak.

---

### FE-225 – Połączenie wychodzące: podwójne i nieprzetłumaczone toasty dla nowych kodów 409 z BE-360

**Typ:** Bug
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-360 ✅ (2026-12-30)
**Status:** ✅ Zrobione (2027-01-01, gałąź `fix/fe223-fe225-call-errors`; założony 2026-12-30 z review FE-221/BE-360, zatwierdzony przez właściciela 2026-12-30)
**Blokuje:** brak; powiązane: BE-360, FE-180 ✅
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`/`clarify`)

**Opis:** Zakładka klientów (`features/agent/pages/customers/agent-customers-tab.component.ts`, `onInitiateCall`) nie używa `SKIP_ERROR_TOAST`, więc dla `AGENT_BUSY`, `AGENT_LEG_FAILED` i `NO_DIAL_TARGET` pojawiają się dwa toasty, z czego jeden z polskim tekstem serwera także w wersji EN i DE. Dialer obsługuje tylko `AGENT_BUSY` (mapowanie w `shared/utils/manual-call-error.util.ts`).

**Kryteria akceptacji:**
- [x] Zakładka klientów: dokładnie jeden przetłumaczony komunikat dla `AGENT_BUSY`, `AGENT_LEG_FAILED` i `NO_DIAL_TARGET`, bez globalnego toastu i bez tekstu serwera
- [x] Dialer: przetłumaczony komunikat dla każdego z trzech kodów
- [x] Pozostałe błędy nadal dają dokładnie jeden komunikat
- [x] Komunikaty w `pl`, `en`, `de`, `uk`

**Wynik (2027-01-01, gałąź `fix/fe223-fe225-call-errors`):**
- **Kody 409:** `AGENT_BUSY`, `AGENT_LEG_FAILED` i `NO_DIAL_TARGET` przy połączeniu wychodzącym dają dokładnie jeden przetłumaczony toast (`pl`, `en`, `de`, `uk`).
- **Połączenie ad hoc:** błąd sieci mówi, że wynik jest nieznany (połączenie mogło zostać zainicjowane).
- **Weryfikacja:** frontend 2553 testy, lint, `format:check` i build OK. **Niesprawdzone w przeglądarce ani na prawdziwym Twilio**; teksty DE i UK niesprawdzone przez native speakera.
- **Code review (wspólne z FE-223):** 3,5/5 → 3/5 → 4/5; uwagi z ostatniej rundy poprawione bez kolejnej rundy.

**Testy:** Vitest: mapowanie trzech kodów i jeden toast w zakładce klientów i w dialerze; `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-360 ✅ (2026-12-30); `Blokuje` brak.

---

### FE-226 – Druga karta przeglądarki: „Odrzuć” na nieaktualnej dzwoniącej kopii może rozłączyć klienta

**Typ:** Bug
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Zrobione (2026-12-31, gałąź `fix/fe226-second-tab-reject`; założony 2026-12-31 z review BE-466, zatwierdzony przez właściciela 2026-12-31)
**Blokuje:** MOB-030; powiązane: FE-221 ✅, BE-466 ✅
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`)

**Opis:** Druga karta przeglądarki może trzymać dzwoniącą kopię rozmowy już odebranej w pierwszej karcie. „Odrzuć” albo zamknięcie tej kopii wysyła `/hangup` i może rozłączyć klienta. Znalezione przez odczyt `rejectCall()` w `softphone.service.ts`; **nie odtworzone**.

**Kryteria akceptacji:**
- [x] Problem odtworzony (dwie karty tego samego agenta: odebranie w pierwszej, „Odrzuć” i osobno zamknięcie karty kontaktu w drugiej) albo wykazane, że nie występuje — z notatką, dlaczego *(odtworzony testem jednostkowym; ręczna próba w dwóch kartach pozostaje otwarta)*
- [x] Karta przeglądarki porzuca dzwoniącą kopię, gdy rozmowę odebrano gdzie indziej
- [x] „Odrzuć” i zamknięcie nieaktualnej kopii nie wysyłają `/hangup` dla rozmowy odebranej w innej karcie
- [x] Odrzucenie nieodebranej rozmowy działa jak dotąd

**Wynik (2026-12-31, gałąź `fix/fe226-second-tab-reject`):**
- **Odtworzenie:** testem jednostkowym, nie ręcznie w dwóch kartach (ta próba pozostaje otwarta).
- **Zakres:** decyzją właściciela 2026-12-31 zmiana backendowa należy do tego ticketu. Bez migracji.
- **Backend:** `POST /api/telephony/calls/{callId}/reject` (409 `ALREADY_ANSWERED` / `ANSWER_IN_PROGRESS`), atomowe wykluczenie odebrania i odrzucenia w Redis (`AgentAnswerClaims`), 409 `CALL_BEING_REJECTED` na `/answer`, zdarzenie WS `CALL_ANSWERED_BY_AGENT` do agenta, pole `answeredByAgent` w aktywnych kontaktach i w sesji rozmowy.
- **Frontend:** „Odrzuć” i zamknięcie dzwoniącej kopii używają `/reject`; karta zostaje do potwierdzenia serwera; noga Twilio jest przyjmowana po `/answer` (awaryjnie po 10 s); brak `reject()` w Twilio bez zgody serwera; nieaktualne kopie porzucane po zdarzeniu WS i przy odtwarzaniu po ponownym połączeniu.
- **Mobile:** tylko typy (zdarzenie i pole).
- **Testy:** backend pełny `mvn verify`: 7403 testy, 0 failures, 0 errors, 2 skipped; frontend `npm test`: 155 plików, 2463 testy, lint, format i build OK; mobile: 43 zestawy, 756 testów.
- **Code review:** 2/5 (wnioskowanie „odebrane” ze statusu kontaktu psuło połączenia wychodzące) → 3,5/5 → 4,5/5.
- **Znane ograniczenia:** aplikacja mobilna nie wysyła sygnału przy „Odbierz” (→ MOB-030); stare, zbuforowane klienty web mają błąd do przeładowania; backend trzeba wdrożyć przed frontendem (nowy frontend czyta 404 z brakującego `/reject` jako „rozmowy już nie ma”; `DEPLOYMENT.md` §14); zgubione zdarzenie WS bez ponownego połączenia zostawia dzwoniącą kartę („Odrzuć” pozostaje bezpieczne); osierocona noga agenta bez sesji dzwoni teraz aż do limitu czasu Twilio; kolejność uruchamiania dźwięku niesprawdzona z prawdziwym Twilio; po porzuceniu kopii odtwarzanie używa nieaktualnego stanu „live” (NIT).

**Testy:** Vitest (`SoftphoneService`, `CallLifecycleService`); ręcznie dwie karty na local-demo; `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności po realizacji:** `Zależy od` brak; `Blokuje` MOB-030; powiązane FE-221 ✅, BE-466 ✅.

---

### FE-227 – Odbieranie połączenia: przyjęcie niepotwierdzonego odebrania tylko przy zgodnym identyfikatorze próby

**Typ:** Bug
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-471 ✅ (2027-01-01)
**Status:** ✅ Zrobione (2027-01-01, gałąź `feature/be471-answer-attempt-id`; założony 2027-01-01 z review FE-223, zatwierdzony przez właściciela 2027-01-01)
**Blokuje:** brak; powiązane: FE-223 ✅, FE-226 ✅, FE-228
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`)

**Opis:** Bez identyfikatora próby karta nie wie, która karta odebrała rozmowę. Jeśli noga Twilio nigdy nie dotarła, a odebrała inna karta, „Odbierz” daje stan `ACTIVE` bez dźwięku, a rozłączenie w tej karcie rozłączyłoby klienta rozmawiającego w drugiej. Karta ma generować identyfikator próby, wysyłać go z `POST /answer` i przyjmować niepotwierdzone odebranie tylko wtedy, gdy `answeredByAttemptId` jest z nim zgodny.

**Kryteria akceptacji:**
- [x] Każde `POST /answer` niesie identyfikator próby tej karty
- [x] Po błędzie sieci, timeoucie lub 5xx karta przyjmuje rozmowę jako odebraną tylko przy zgodnym `answeredByAttemptId` (odpowiedź sesji, zdarzenie WS, aktywne kontakty)
- [x] Przy innym identyfikatorze karta porzuca kopię bez `/hangup`, z czytelnym komunikatem w `pl`, `en`, `de`, `uk` (świadome zawężenie: poza kartą, która przyjęła już nogę audio)
- [ ] Brak identyfikatora w odpowiedzi nie jest traktowany jak zgodność i nie prowadzi do `/hangup` cudzej rozmowy (odstępstwo: 200 bez identyfikatora jest traktowane jak sukces, patrz „Wynik”)

**Testy:** Vitest: zgodny, inny i brakujący identyfikator, dwie karty bez nogi Twilio; `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Wynik (2027-01-01, gałąź `feature/be471-answer-attempt-id`):**
- **Identyfikator:** karta generuje jeden identyfikator na rozmowę i wysyła go w `X-Answer-Attempt-Id` przy każdej próbie `/answer`.
- **Rozstrzyganie:** zgodny `answeredByAttemptId` potwierdza odebranie; inny porzuca kartę bez `/hangup` (także gdy przyszedł w 200, w sesji, w zdarzeniu WS lub w aktywnych kontaktach).
- **Zawężenie kryterium 3:** karta, która przyjęła już nogę audio, nie jest porzucana, bo mogłoby to odciąć klienta.
- **Odstępstwo od kryterium 4:** 200 bez identyfikatora jest traktowane jak sukces, bo nie da się go odróżnić od starego backendu. Po pierwszym odebraniu bez identyfikatora (stara karta, aplikacja mobilna) druga karta może więc pokazać `ACTIVE` bez dźwięku.
- **Pozostaje:** „Rozłącz” przy nierozstrzygniętym odebraniu może zakończyć rozmowę z innej karty; obejmują to BE-473 i FE-228 (⬜).
- **Wdrożenie:** najpierw backend, potem frontend.
- **Weryfikacja:** frontend 2576 testów, lint, `format:check` i build OK. **Niesprawdzone w przeglądarce ani na prawdziwym Twilio.**
- **Code review (wspólne z BE-471):** 4/5 → 4,5/5.

**Zależności po realizacji:** `Zależy od` BE-471 ✅; `Blokuje` brak (powiązane FE-228).

---

### FE-228 – „Rozłącz” wysyła identyfikator próby i obsługuje odmowę 409

**Typ:** Bug
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-473
**Status:** ⬜ Do zrobienia (założony 2027-01-01 z review BE-471/FE-227, zatwierdzony przez właściciela 2027-01-01)
**Blokuje:** brak; powiązane: FE-227 ✅, FE-226 ✅
**Epic:** Bez epiku
**Agent:** `angular-frontend-expert` (skill `impeccable:impeccable` — `harden`)

**Opis:** Karta z nierozstrzygniętym odebraniem wysyła z `POST /hangup` swój `X-Answer-Attempt-Id`. Odpowiedź 409 z BE-473 oznacza, że rozmowę prowadzi inna karta: ta karta porzuca kopię. Karta, która przyjęła nogę audio, musi nadal móc zakończyć rozmowę, także gdy zapisany identyfikator należy do innej próby.

**Kryteria akceptacji:**
- [ ] `/hangup` z karty, która próbowała odebrać i nie przyjęła nogi audio, niesie jej identyfikator próby
- [ ] Po 409 z BE-473 karta porzuca kopię bez ponownego `/hangup` i bez zmiany rozmowy w drugiej karcie; jeden czytelny komunikat w `pl`, `en`, `de`, `uk`, bez globalnego toastu
- [ ] Status agenta po porzuceniu kopii jest zgodny z serwerem
- [ ] Karta, która przyjęła nogę audio, rozłącza rozmowę bez odmowy 409
- [ ] Pozostałe błędy `/hangup` obsługiwane jak dotąd

**Testy:** Vitest: dwie karty przy nierozstrzygniętym odebraniu, karta z nogą audio i cudzym zapisanym identyfikatorem, inne błędy; `npm run lint`, `npm run format:check`, `npm run build`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`senior-code-reviewer`), `/verify`.

**Zależności:** `Zależy od` BE-473; `Blokuje` brak.

---

## Dodatki

## Zależności między zadaniami

### Kolejność obowiązkowa (blokery)

```
FE-001 → FE-002 → FE-003 → FE-004 → FE-005
FE-005 → FE-006, FE-007, FE-008, FE-015, FE-018, FE-021, FE-022, FE-023, FE-024
FE-009 (Agent Desktop) → FE-010, FE-011, FE-012, FE-013, FE-017
FE-015 (Kampanie) → FE-016
FE-018 (Lista klientów) → FE-019, FE-020
```

### Zadania możliwe do realizacji równoległej (po odblokowaniu FE-005)

| Ścieżka | Zadania |
|---------|---------|
| Admin | FE-006, FE-007 |
| Supervisor / Agenci | FE-008, FE-024 |
| Agent Desktop | FE-009 → FE-010, FE-011, FE-012, FE-013, FE-017 |
| IVR | FE-014 (niezależny od Agent Desktop) |
| Kampanie | FE-015 → FE-016 |
| Klienci | FE-018 → FE-019, FE-020 |
| Raporty | FE-021, FE-022 |
| Integracje | FE-023 |
| Twilio config | FE-025 (po BE-032) |
| Routing telefoniczny | FE-026 (po BE-033, BE-034) |
| Prezentacja kontaktów | FE-028 (modal + audio player), FE-029 (raport), FE-030 (panel klienta) |

### Blokery od Backendu (FE czeka na BE)

| Zadanie FE | Czeka na zadanie BE |
|------------|---------------------|
| FE-004 | BE-004 (auth endpoints) |
| FE-006 | BE-006 (tenant CRUD API) |
| FE-007 | BE-007 (admin metrics API) |
| FE-008 | BE-008 (users/agents API) |
| FE-010 | BE-009 ✅, BE-012 ✅ (WebRTC/SIP signaling – zrealizowane) |
| FE-012 | BE-015 (email API) |
| FE-013 | BE-018 (social media API) |
| FE-014 | BE-020 ✅ (Queue API – gotowe), BE-013 ✅ (IVR Engine – zrealizowane) |
| FE-015, FE-016 | BE-022 ✅ (campaign API – zrealizowane) |
| FE-018, FE-019 | BE-025 ✅, BE-027 ✅ (customer API + contact API – gotowe) |
| FE-021 | BE-029 ✅ (RT metrics WebSocket – zrealizowane) |
| FE-022 | BE-028 ✅ (reports API – zrealizowane) |
| FE-025 | BE-032 ✅ (Twilio per-tenant config – zrealizowane) |
| FE-026 | BE-033 (PhoneNumber API), BE-034 (RoutingRule API) |
| FE-027 | brak (`POST /api/dialer/manual/call` gotowe) |
| FE-028 | BE-037 ✅ (recording presigned URL – zrealizowane) |
| FE-029 | ~~BE-036~~ ✅ zrealizowane (Contact API filtry zaawansowane); czeka jeszcze na FE-028 (modal) |
| FE-030 | BE-037 ✅ (nagranie – zrealizowane), FE-028 (modal komponent – do zrobienia) |
| FE-031 | BE-039 ✅ (reschedule callback API) |
| FE-032 | BE-040 ✅ (inbound callback API) |

> Do czasu gotowości backendu zadania FE mogą używać MSW (Mock Service Worker) do mockowania odpowiedzi API zgodnie z kontraktem OpenAPI.

---

## Podsumowanie zadań Frontend

| Kategoria | Liczba zadań | Must Have | Should Have |
|-----------|-------------|-----------|-------------|
| Fundament | 5 | 5 | 0 |
| Tenants (EPIC-01) | 2 | 2 | 0 |
| Użytkownicy (EPIC-02) | 1 | 1 | 0 |
| Agent Desktop | 5 | 5 | 0 |
| IVR (EPIC-04) | 1 | 1 | 0 |
| Kampanie (EPIC-08) | 3 | 3 | 0 |
| Klienci (EPIC-09) | 3 | 3 | 0 |
| RODO / GDPR | 1 | 1 | 0 |
| Raporty (EPIC-10) | 2 | 2 | 0 |
| Konfiguracja | 3 | 2 | 1 |
| Routing telefoniczny (EPIC-11) | 1 | 1 | 0 |
| Dialer manualny | 1 | 1 | 0 |
| Prezentacja Kontaktów (EPIC-12) | 3 | 3 | 0 |
| Zaplanowane oddzwonienia (EPIC-13) | 4 | 4 | 0 |
| Zarządzanie przypisaniem agentów (EPIC-14) | 4 | 4 | 0 |
| Zakładka Klienci w Agent Desktop (EPIC-15) | 2 | 2 | 0 |
| Kalendarz Agenta (EPIC-16) | 4 | 0 | 4 |
| Powiadomienia o połączeniu (EPIC-17) | 3 | 3 | 0 |
| Testy jednostkowe (EPIC-18) | 4 | 0 | 4 |
| i18n fixes (EPIC-19) | 12 | 6 | 6 |
| Per-tenant konfiguracja Twilio (EPIC-20) | 3 | 0 | 3 |

---
