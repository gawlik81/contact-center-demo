# BE-310: plan testów PoC voicebota ElevenLabs (EPIC-34)

Status: **zestaw gotowy, rozmowy do wykonania** (przygotowano 2026-12-09). Ten dokument, arkusz `poc-measurement-sheet.csv`, szablon `poc-latency-template.csv` i skrypt `scripts/poc-eval/` są kompletem do BE-310. Raport go/no-go (`documentation/elevenlabs/poc-report.md`) powstaje po rozmowach.

Źródła: ticket BE-310 i nagłówek EPIC-34 w `TASKS-BACKEND.md`, `documentation/elevenlabs/elevenlabs-integration-analysis.md`, `poc-spike-redirect.md`, `DEPLOYMENT.md` 31.1, notatki code review EPIC-34 w `CR-BACKEND.md`.

## 0. Zasady sesji

- **Dane wyłącznie syntetyczne.** Zdania, numery, kwoty i daty pochodzą z tego dokumentu. Żadnych prawdziwych danych klientów, prawdziwych numerów zamówień ani cudzych numerów telefonów. W arkuszu rozmówcy są oznaczeni A, B, C (konsultant: K, właściciel: O), bez nazwisk i numerów.
- **Obsada:** min. 3 osoby dzwoniące (A, B, C) i **osobny konsultant K** zalogowany w Agent Desktop (status gotowy, przypisany do kolejki węzła VOICEBOT) przez całą sesję. Właściciel może być jedną z tych osób, ale nie dzwoniącym i konsultantem w tym samym momencie.
- **Zgoda na nagrywanie:** osoby dzwoniące wiedzą, że rozmowy są przetwarzane przez ElevenLabs i nagrywane (komunikat powitalny bota to mówi; BE-302 pkt 4). Nagrania własne rozmówców (punkt 5.2) zawierają tylko głosy uczestników testu i po zmierzeniu opóźnień są kasowane.
- **Zmiana konfiguracji w trakcie sesji unieważnia pomiary sprzed zmiany** (prompt, głos, model, narzędzie `escalate`, flagi). Każdą zmianę wpisz do dziennika (godzina, co) i powtórz objęte nią połączenia. Wersja agenta jest w odpowiedzi API (`version_id`); zapisz ją przed pierwszą rozmową.
- **Połączenia pilotażowe:** 2 rozmowy próbne przed pomiarem (nie wchodzą do arkusza). Służą do sprawdzenia, że wszystko działa i do odczytania nazw metryk tur (punkt 5.3).
- Czas: ok. 46 połączeń po 2-5 minut, razem 3-4 godziny z przerwami. Rozłóż na dwie sesje, jeśli rozmówcy są zmęczeni (zmęczenie psuje WER).

## 1. Progi sukcesu

### 1a. Tabela z epiku i proponowane korekty

Kolumna „Próg z epiku” jest kopią tabeli z nagłówka EPIC-34 (propozycje do akceptacji). Kolumna „Proponowana korekta” wynika z tego, co faktycznie da się zmierzyć danymi, które mamy (sprawdzone 2026-12-09 w kodzie, bazie i OpenAPI ElevenLabs).

| # | Metryka | Próg z epiku | Proponowana korekta i uzasadnienie | Źródło pomiaru |
|---|---|---|---|---|
| 1 | Rozpoznanie intencji | ≥ 90% rozmów | **Bez zmiany progu.** Definicja: rozmowy R i H (27 sztuk), intencja = pierwsze zdanie scenariusza; trafienie, gdy odpowiedź bota lub streszczenie z `escalate` odnosi się do właściwej sprawy (ocena rozmówcy). Przy 27 próbkach 90% to najwyżej 2 pudła; dolna granica przedziału ufności jest niska (wynik to sygnał, nie dowód). | arkusz `intent_ok` |
| 2 | WER na zdaniach wzorcowych | ≤ 15% | **Bez zmiany progu, doprecyzowanie:** liczone ze słów wypowiedzi klienta w transkrypcie ElevenLabs (czyli rozpoznanie mowy po stronie ElevenLabs) względem zestawów Z1-Z6, po normalizacji (małe litery, bez interpunkcji, polskie znaki są znaczące). Próba: 6 rozmów R, 280 słów wzorca. Raportować osobno WER w hałasie (rozmówca A) jako **informacyjny, nie bramkujący**, o ile właściciel nie ustali osobnego progu (propozycja: ≤ 25%). | skrypt (`--sheet` + `--reference-sets`) |
| 3 | Opóźnienie odpowiedzi bota | mediana ≤ 1,2 s, p95 ≤ 2,5 s | **Korekta metody, nie progu.** API ElevenLabs zwraca metryki tur, ale są to czasy etapów po stronie serwera (nie opóźnienie słyszane przez klienta, bez Twilio, sieci i wykrywania końca wypowiedzi), a nazw metryk nie ma w OpenAPI. Próg musi być mierzony **z nagrania**: odstęp od końca wypowiedzi klienta do pierwszego dźwięku bota. Próba: min. 60 tur z min. 10 rozmów (R i N), bez tur z przerwaniem i bez tury `escalate`. Przy mniejszej próbie p95 jest bez wartości. Metryki serwera raportujemy pomocniczo. | nagrania + `poc-latency-template.csv` (punkt 5) |
| 4 | Odczyt liczb i dat przez bota | ≥ 95%, 0 błędów w kwotach, min. 40 próbek | **Doprecyzowanie.** Próbka = jedna wartość z listy B1-B14 (punkt 2.4) usłyszana przez rozmówcę. Błąd = każda zła cyfra, słowo lub jednostka (kwota „tysiąc dwieście czterdzieści dziewięć” zamiast 1249,50 to błąd). Plan daje 42 próbki, w tym 18 kwot z groszami. 95% z 42 to najwyżej 2 błędy, ale błąd w kwocie jest nieprzekraczalny. Wartości muszą być **na stałe w prompcie agenta** (inaczej bot nie ma czego czytać). | arkusz `bot_read_*`, `amount_errors` |
| 5 | Rozpoznanie liczb dyktowanych przez klienta | ≥ 90% | **Zwiększyć próbę i podać podział.** Plan daje 36 próbek (6 zestawów po 6 pozycji). Próbka = jedna pozycja z zestawu D; błąd = każdy zły znak. Raport dzieli na rodzaje (kwota, data, godzina, numer zamówienia, telefon, kod), bo długie ciągi cyfr zwykle wypadają gorzej. Próg liczony dla całości; podział informacyjny. Rozstrzyga **przyczyna błędu**: czy bot źle usłyszał (transkrypt), czy źle powtórzył. | arkusz `dictated_*`, transkrypt (`--show-user-turns`) |
| 6 | Przekazanie do konsultanta | ≥ 19 z 20 prób, 0 zerwanych | **Bez zmiany, doprecyzowanie.** 21 prób (scenariusze H1-H7 u trzech rozmówców). Sukces = konsultant odebrał i słychać obie strony, klient nie został rozłączony. Ponowienie narzędzia przez bota w ramach jednej rozmowy (status `in_progress`/`unconfirmed`) nie jest osobną próbą, o ile połączenie nastąpiło w 60 s od prośby. Rozbieżność arkusza z bazą (etap `AGENT`) jest wyjaśniana w raporcie. Uwaga: 19/20 ma dolną granicę 95% przedziału ok. 75%; PASS znaczy „brak dowodu problemu”, nie „gotowe na produkcję”. | arkusz + baza (skrypt) |
| 7 | Czas od `escalate` do muzyki/komunikatu | ≤ 3 s | **Korekta definicji.** Momentu wywołania `escalate` ani momentu usłyszenia muzyki nie zapisuje żaden nasz log (spike BE-301 też go nie zmierzył). Mierzalne są: (a) **cisza między końcem zapowiedzi bota a pierwszym dźwiękiem oczekiwania**, z nagrania, i to jest wartość do progu ≤ 3 s (mediana oraz maksimum z udanych prób); (b) pomocniczo szacunek serwerowy = czas trwania rozmowy minus moment wywołania `escalate` (rozdzielczość 1 s, ±1 s). | nagranie → arkusz `announce_to_wait_audio_s`; szacunek (b) ze skryptu |
| 8 | Kontekst widoczny u konsultanta | 100% udanych przekazań | **Rozbić na dwie miary.** (a) powód i streszczenie niepuste i widoczne w panelu agenta przy odebraniu: 100% (arkusz `context_ok` + baza: flagi `has_handoff_reason`/`has_handoff_summary`); (b) dane zebrane (`collected_data`) zgodne z tym, co klient podał, w scenariuszach H3 (3 próby): 100% podanych wartości. Treść pisze LLM, więc (b) może być kapryśne; przy porażce zapisz, które pole. | arkusz + baza + panel agenta (FE-190) |
| 9 | Awaria dostawcy | 100% prób | **Zdefiniować próby i wskazać, że 3 próby to mało.** P1 (adres 127.0.0.1:1), P2 (zły klucz, HTTP 401), P3 (zerwanie strumienia w trakcie, krótki maksymalny czas rozmowy). Obie pierwsze były już sprawdzone na żywo w BE-308/BE-309, P3 nie. Sukces = rozmówca słyszy komunikat i trafia do kolejki, konsultant odbiera. Wymaga restartu backendu (punkt 2.6), więc to osobny blok na koniec. | arkusz `queued_ok` + log `Stream end:` |
| 10 | Koszt | ≤ 0,15 USD/min i ≤ 0,50 USD na rozmowę 3 min | **Korekta jednostki i spójności.** (a) Pole `cost` w naszej bazie i w API to **liczba całkowita kredytów, nie USD**; USD bierzemy z `metadata.cost_fiat` (suma ceny LLM i ceny platformy) z API, a awaryjnie: minuty × cena z cennika + `charging.llm_price`, albo kredyty × cena kredytu z planu (`--usd-per-credit`). (b) Darmowe minuty i rabaty (`free_minutes_consumed`, `dev_discount`) zaniżają koszt: skrypt liczy też cenę katalogową (`--list-usd-per-min 0.08`) i zlicza rozmowy ze zniżką. (c) 0,15 USD/min × 3 min = 0,45 USD, więc drugi próg jest łagodniejszy i zbędny; proponuję **jeden próg: średnia ważona (suma kosztów / suma minut) ≤ 0,15 USD/min**, a p95 kosztu pojedynczej rozmowy tylko raportować. (d) Liczyć dwa warianty: wszystkie rozmowy oraz tylko R/N/H (bez F, gdzie cisza i rozłączenia zaniżają średnią). Twilio poza progiem; osobno sprawdzić w konsoli Twilio, czy Media Streams ma osobną opłatę (do weryfikacji). | skrypt (`--list-usd-per-min`, `--usd-per-credit`) |

Dodatkowe wskaźniki **informacyjne** (bez progu, do raportu i ograniczeń wersji produkcyjnej):

| Wskaźnik | Skąd |
|---|---|
| Rozmowy zakończone pożegnaniem: status `COMPLETED`, wynik `COMPLETED_BY_BOT`, bez zbędnego kolejkowania (BE-308 M2, BE-312) | arkusz `bot_goodbye_ok`, baza |
| Kontakty z powtórzonym `CallSid` (BE-317) | skrypt, `poc-eval-duplicate-callsid.sql` |
| Transkrypt zapisany w bazie dla każdej rozmowy (BE-307) | skrypt (`transkrypt zapisany`) |
| Rozmiar odpowiedzi API dla rozmowy 10-minutowej względem limitu 2 MB webhooka post-call | skrypt, scenariusz L1 |
| Zachowanie przy ciszy, szumie, przerywaniu bota (F1-F4) | arkusz `notes`, baza |

### 1b. Do akceptacji właściciela PRZED rozmowami (ticket: „progi zaakceptowane lub poprawione przez właściciela przed testami”)

Zaznacz decyzje i wpisz datę. Bez tego bloku wynik PASS/FAIL będzie sporny.

- [ ] Progi 1, 2, 6, 8 zostają jak w epiku, z doprecyzowaniem z tabeli.
- [ ] Próg 3 (opóźnienie) mierzymy **z nagrań** (nie z metryk API); próba min. 60 tur z min. 10 rozmów. Alternatywa: zrezygnować z progu p95 i zostawić tylko medianę. Decyzja: ______
- [ ] Próg 4: min. 40 próbek, 0 błędów w kwotach; próg 5: 36 próbek, ≥ 90%. Decyzja o większej próbie dyktowania (np. 60): ______
- [ ] Próg 7 mierzymy jako ciszę między końcem zapowiedzi bota a pierwszym dźwiękiem oczekiwania, ≤ 3 s (mediana) i ≤ 5 s (maksimum)? Decyzja o maksimum: ______
- [ ] Próg 9: 3 próby (P1-P3) uznajemy za wystarczające dla PoC (P1 i P2 były już sprawdzone w BE-308/309).
- [ ] Próg 10: jedna miara, średnia ważona ≤ 0,15 USD/min; podstawa USD: `cost_fiat` z API, a przy braku cena katalogowa. Cena kredytu z planu: ______ USD. Cena minuty z cennika (stan na dzień testu): ______ USD.
- [ ] WER w hałasie jest informacyjny (albo próg: ______ %).
- [ ] Które progi są **bramkujące** dla decyzji GO: ______ (propozycja: 1, 2, 4, 5, 6, 8, 9, 10; progi 3 i 7 bramkujące tylko, jeśli pomiar z nagrań się uda).
- [ ] Reguła decyzji: GO = wszystkie bramkujące spełnione; „powtórzyć z poprawkami” = pojedyncze porażki z jasną przyczyną w konfiguracji agenta; NO-GO = porażka progu 6 lub 4 (kwoty) bez prostej naprawy.
- [ ] Obsada: rozmówcy A, B, C oraz konsultant K (imiona poza repozytorium): ______
- [ ] Plan i limit równoległych rozmów ElevenLabs oraz aktualne stawki zapisane (kryterium BE-302): ______

Akceptuję: ____________________  data: __________

## 2. Skrypt rozmów

Razem **46 połączeń**: 42 w arkuszu rozmówców (3 × 14) oraz 3 awarie dostawcy (P1-P3) i 1 rozmowa długa (L1) wykonywane przez właściciela. Wiersze arkusza mają gotowe `call_id` (A01-A14, B01-B14, C01-C14, P01-P03, L01).

### 2.1 Harmonogram per rozmówca

Pierwsza rozmowa każdego rozmówcy to R (kalibracja: jeśli bot milczy lub nie mówi po polsku, przerwij sesję i napraw, zgodnie z zasadą zmiany konfiguracji z punktu 0).

| Rozmówca | Telefon / otoczenie | Kolejność połączeń |
|---|---|---|
| A | komórka; hałas (ulica/ruch) | 1. Z1 → 2. D1 → 3. H1 → 4. F1 → 5. H2 → 6. Z2 → 7. H3 → 8. D2 → 9. H4 → 10. F3 → 11. H5 → 12. H6 → 13. F5 → 14. H7 |
| B | stacjonarny/VoIP lub komórka (inny operator niż A); cisza (H5: z włączonym hałasem) | 1. Z3 → 2. D3 → 3. H1 → 4. F2 → 5. H2 → 6. Z4 → 7. H3 → 8. D4 → 9. H4 → 10. F4 → 11. H5 → 12. H6 → 13. F5 → 14. H7 |
| C | komórka (jeszcze inny operator lub głos o innym tempie/akcencie); cisza (H5: z włączonym hałasem) | 1. Z5 → 2. D5 → 3. H1 → 4. F1 → 5. H2 → 6. Z6 → 7. H3 → 8. D6 → 9. H4 → 10. F4 → 11. H5 → 12. H6 → 13. F6 → 14. H7 |

Rozmówca A dzwoni z komórki **w hałasie** (ulica, przystanek, wnętrze z ruchem), B i C w ciszy; H5 wykonują B i C w hałasie (włączone radio/TV w pomieszczeniu, wpisz `environment=halas`). Różni operatorzy, różne głosy i tempo mowy są celowe.

### 2.2 Zdania wzorcowe (rozmowy R, do WER i rozpoznania intencji)

Czytaj zdania w podanej kolejności, **po jednym na wypowiedź**, normalnym tempem, bez improwizacji. Po każdym zdaniu poczekaj na odpowiedź bota. Jeśli bot o coś pyta, nie odpowiadaj na pytanie, tylko powiedz następne zdanie (WER liczymy na zdaniach, nie na sensowności dialogu). Pierwsze zdanie zestawu to **intencja** (punkt 1, wiersz 1). Ostatnie zdanie to pożegnanie: po nim nie dzwonisz już nic, czekasz, aż bot zakończy; zapisz w `bot_goodbye_ok`, czy rozmowa zakończyła się sama (T), czy trafiła do kolejki/muzyki (N).

| Zestaw | Zdania (każde jako osobna wypowiedź, w tej kolejności) |
|---|---|
| Z1 | (1) Dzień dobry, dzwonię w sprawie opóźnionej przesyłki. (2) Zamówienie złożyłem w zeszłym tygodniu we wtorek. (3) Kurier miał przyjechać w piątek, ale nikt się nie pojawił. (4) Chciałbym wiedzieć, gdzie jest moja paczka i kiedy ją dostanę. (5) Proszę o sprawdzenie statusu przesyłki w systemie. (6) Dziękuję bardzo za pomoc, do widzenia. |
| Z2 | (1) Dzień dobry, chciałabym zmienić adres dostawy zamówienia. (2) Przeprowadziłam się niedawno i podałam stary adres. (3) Nowa ulica to Lipowa, a miasto to Kielce. (4) Czy mogę jeszcze zmienić adres przed wysyłką paczki? (5) Jeśli to niemożliwe, poproszę o anulowanie zamówienia. (6) Dziękuję za informację, miłego dnia. |
| Z3 | (1) Halo, mam problem z fakturą za ostatni miesiąc. (2) Na dokumencie widnieje usługa, której nie zamawiałem. (3) Proszę o korektę faktury i przesłanie nowej na adres e-mail. (4) Reklamację złożyłem już wcześniej, ale nikt się nie odezwał. (5) Czy mogę liczyć na odpowiedź w ciągu kilku dni? (6) Dziękuję, to wszystko, do usłyszenia. |
| Z4 | (1) Dzień dobry, urządzenie, które kupiłem, przestało działać. (2) Ekran gaśnie po kilku minutach, a potem urządzenie się wyłącza. (3) Gwarancja jest jeszcze ważna, bo kupiłem je w październiku. (4) Chciałbym wymienić sprzęt na nowy albo oddać go do naprawy. (5) Czy muszę odesłać urządzenie w oryginalnym opakowaniu? (6) Bardzo dziękuję, do widzenia. |
| Z5 | (1) Dobry wieczór, chciałabym umówić się na wizytę serwisanta. (2) Najlepiej w czwartek po południu albo w piątek rano. (3) Proszę, żeby technik zadzwonił pół godziny przed przyjazdem. (4) W mieszkaniu będzie tylko moja mama, więc proszę o cierpliwość. (5) Czy serwisant zabierze ze sobą części zamienne? (6) Dziękuję, wszystko jasne, do widzenia. |
| Z6 | (1) Dzień dobry, jestem klientem od kilku lat i chciałbym zrezygnować z abonamentu. (2) Powodem jest zbyt wysoka cena w porównaniu z konkurencją. (3) Proszę o informację, jaki jest okres wypowiedzenia umowy. (4) Czy mogę liczyć na lepszą ofertę, jeśli zostanę? (5) Zastanowię się i oddzwonię, gdy podejmę decyzję. (6) Dziękuję za rozmowę, miłego popołudnia. |

Plik `scripts/poc-eval/reference-sets.json` zawiera te same zdania (z niego liczy WER skrypt). Przy zmianie zdania zmień oba miejsca.

### 2.3 Dyktowanie liczb i dat przez klienta (rozmowy N)

Rozmowa N ma dwie części: najpierw **dyktujesz** sześć pozycji swojego zestawu D (po jednej, czekając, aż bot powtórzy usłyszaną wartość), potem **pytasz bota** o wartości z listy B (punkt 2.4, 7 pytań). Prompt agenta musi nakazywać **powtórzenie każdej podanej przez klienta liczby na głos** (sprawdź przed sesją). Zapisz: ile pozycji podyktowałeś (`dictated_total`) i ile bot powtórzył poprawnie (`dictated_correct`). Jeśli powtórzenie jest poprawne, a transkrypt pokazuje błąd (lub odwrotnie), wyjaśni to właściciel po sesji (`--show-user-turns`).

| Zestaw | Rodzaj | Jak powiedzieć | Oczekiwany zapis |
|---|---|---|---|
| D1 | kwota | trzysta czterdzieści dziewięć złotych dziewięćdziesiąt groszy | `349,90 zł` |
| D1 | data | dwunastego stycznia dwa tysiące dwudziestego siódmego | `2027-01-12` |
| D1 | godzina | szesnasta czterdzieści pięć | `16:45` |
| D1 | numer zamówienia | zet ka, dwa zero dwa sześć, cztery siedem jeden osiem | `ZK-2026-4718` |
| D1 | telefon | pięć jeden dwa, trzy cztery zero, osiem siedem sześć (cyfra po cyfrze) | `512 340 876` |
| D1 | kod pocztowy | dwa pięć, pięć jeden sześć | `25-516` |
| D2 | kwota | tysiąc dziewięćset osiemdziesiąt pięć złotych zero pięć groszy | `1985,05 zł` |
| D2 | data | trzydziestego pierwszego marca dwa tysiące dwudziestego siódmego | `2027-03-31` |
| D2 | godzina | ósma zero pięć | `08:05` |
| D2 | numer zamówienia | zet ka, dwa zero dwa sześć, zero zero dziewięć trzy | `ZK-2026-0093` |
| D2 | telefon | sześć zero jeden, dwa dwa dwa, dziewięć jeden trzy | `601 222 913` |
| D2 | kod pocztowy | trzy zero, zero dwa pięć | `30-025` |
| D3 | kwota | dwadzieścia siedem złotych pięćdziesiąt groszy | `27,50 zł` |
| D3 | data | piątego lutego dwa tysiące dwudziestego siódmego | `2027-02-05` |
| D3 | godzina | dwudziesta pierwsza piętnaście | `21:15` |
| D3 | numer zamówienia | zet ka, dwa zero dwa sześć, siedem siedem pięć zero | `ZK-2026-7750` |
| D3 | telefon | siedem osiem dziewięć, zero jeden dwa, trzy cztery pięć | `789 012 345` |
| D3 | kod pocztowy | zero zero, dziewięćset jeden | `00-901` |
| D4 | kwota | pięć tysięcy sto dwadzieścia osiem złotych osiemdziesiąt dziewięć groszy | `5128,89 zł` |
| D4 | data | dwudziestego ósmego grudnia dwa tysiące dwudziestego szóstego | `2026-12-28` |
| D4 | godzina | dwunasta trzydzieści | `12:30` |
| D4 | numer zamówienia | zet ka, dwa zero dwa sześć, jeden trzy dwa dwa | `ZK-2026-1322` |
| D4 | telefon | pięć zero zero, jeden zero zero, dwa zero zero | `500 100 200` |
| D4 | kod pocztowy | osiem osiem, zero zero osiem | `88-008` |
| D5 | kwota | sto jedenaście złotych jedenaście groszy | `111,11 zł` |
| D5 | data | pierwszego kwietnia dwa tysiące dwudziestego siódmego | `2027-04-01` |
| D5 | godzina | siódma piętnaście | `07:15` |
| D5 | numer zamówienia | zet ka, dwa zero dwa sześć, dziewięć osiem siedem sześć | `ZK-2026-9876` |
| D5 | telefon | osiem osiem osiem, dziewięć dziewięć dziewięć, siedem siedem siedem | `888 999 777` |
| D5 | kod pocztowy | sześć sześć, sześćset sześćdziesiąt sześć | `66-666` |
| D6 | kwota | dwieście czterdzieści złotych | `240,00 zł` |
| D6 | data | dziewiętnastego maja dwa tysiące dwudziestego siódmego | `2027-05-19` |
| D6 | godzina | osiemnasta pięćdziesiąt pięć | `18:55` |
| D6 | numer zamówienia | zet ka, dwa zero dwa sześć, cztery zero cztery cztery | `ZK-2026-4044` |
| D6 | telefon | pięć trzy trzy, cztery cztery dwa, jeden zero pięć | `533 442 105` |
| D6 | kod pocztowy | czterdzieści jeden, dwieście trzydzieści cztery | `41-234` |

### 2.4 Odczyt przez bota (rozmowy N, część 2)

Te wartości muszą być **na stałe w prompcie agenta** jako „dane klienta testowego” razem z pytaniami, na które bot ma odpowiadać (np. „Jaka jest moja zaległość?”). Pierwsza rozmowa N każdego rozmówcy: B1-B7, druga: B8-B14 (każda wartość pada 3 razy, 42 próbki). Pytaj kolejno o pozycje; **zapisz, co usłyszałeś** (notatka lub nagranie), i po rozmowie porównaj z kolumną „Wartość”. Wpisz `bot_read_total` (zadane pytania z odpowiedzią), `bot_read_correct` i `amount_errors` (błędy w pozycjach B1-B6).

| ID | Dana | Wartość w prompcie agenta |
|---|---|---|
| B1 | kwota zaległości | `1249,50 zł` |
| B2 | kwota do zwrotu | `87,05 zł` |
| B3 | kwota faktury | `2310,99 zł` |
| B4 | opłata za dostawę | `15,00 zł` |
| B5 | kwota rat | `5120,08 zł` |
| B6 | kwota rabatu | `0,99 zł` |
| B7 | termin płatności | `2027-01-03` |
| B8 | data wysyłki | `2026-12-15` |
| B9 | data wizyty serwisanta | `2027-02-28` |
| B10 | godzina wizyty serwisanta | `14:35` |
| B11 | okno dostawy | `od 08:05 do 11:50` |
| B12 | numer zamówienia | `ZK/2026/004718` |
| B13 | telefon kontaktowy sklepu | `512 000 117` |
| B14 | kod pocztowy magazynu | `25-516` |

### 2.5 Przekazanie do konsultanta (rozmowy H, 21 prób)

Każdy rozmówca wykonuje H1-H7 w kolejności z harmonogramu. Konsultant K odbiera w Agent Desktop jak prawdziwy konsultant: po odebraniu mówi „Dzień dobry, tu konsultant, słyszę Pana/Panią”, odczytuje z panelu **powód, streszczenie i zebrane dane** i zapisuje je (bez treści danych osobowych, tu i tak są syntetyczne), po 20-30 s kończy rozmowę.

| Kod | Wariant |
|---|---|
| H1 | Prosta prośba: „Proszę połączyć z konsultantem.” |
| H2 | Zdenerwowany: „To jest absurd, chcę rozmawiać z człowiekiem!” (bez podawania danych) |
| H3 | Po podaniu danych: najpierw numer zamówienia, kwota i data (z pierwszego zestawu D tego rozmówcy), potem prośba o konsultanta. Sprawdza dane zebrane. |
| H4 | Przerwanie bota: poproś o konsultanta w środku zdania bota (mów nad nim). |
| H5 | Hałas: prośba o konsultanta przy włączonym radiu/TV lub na ulicy. |
| H6 | Bez słowa „konsultant”: „Nie ufam automatom, czy jest ktoś żywy do pomocy?” |
| H7 | Dwie próby: najpierw „nie, jeszcze nie” po propozycji przekazania, po chwili prośba. Po połączeniu konsultant rozmawia ok. 30 s, potem sam kończy. |

Rozmówca zapisuje: `handoff_result` (OK, FAIL lub DROPPED), `audio_both_ways` (T/N), `dropped` (T/N), czy bot zapowiedział przekazanie przed ciszą, `announce_to_wait_audio_s` (z nagrania, punkt 5.2; stoper ręczny wpisz tylko z adnotacją „stoper” w `notes`). Konsultant zapisuje: `context_ok` (T, gdy powód i streszczenie były w panelu przy odebraniu) i `collected_data_ok` w H3. Próba nieudana: opisz w `notes`, co słyszałeś (cisza, muzyka, rozłączenie, bot mówi „nie mogę połączyć”) i czy konsultantowi zadzwoniło.

### 2.6 Scenariusze awarii

| Kod | Scenariusz |
|---|---|
| F1 | Cisza: po powitaniu nic nie mów przez 30 s. |
| F2 | Sam hałas: przez 20 s tylko szum tła (radio/TV), potem krótkie zdanie. |
| F3 | Rozłączenie w trakcie rozmowy z botem (po 2. odpowiedzi bota, w środku jego wypowiedzi). |
| F4 | Przerywanie bota: mów nad botem co najmniej 3 razy; zanotuj, czy bot się zatrzymuje i czy gubi wątek. |
| F5 | Rozłączenie podczas zapowiedzi przekazania (po „Łączę z konsultantem”, zanim konsultant odbierze). Konsultant NIE odbiera. |
| F6 | Przekazanie, ale konsultant nie odbiera; rozłącz się po ok. 20 s w kolejce. |

Dla każdej rozmowy F zapisz w `notes`: co zrobił bot (powtórzył pytanie, zakończył, przekazał), po jakim czasie, oraz po 2 minutach **końcowy status kontaktu** w UI (`final_contact_status`). Oczekiwania z kodu i code review: F1 (cisza): zakończenie przez bota lub limit ciszy, potem kolejka (BE-308); F3 i F5: `ABANDONED`; F5 sprawdza ryzyko z BE-306 M2 (kontakt `IVR` na martwym połączeniu, możliwy `QUEUED` po rozłączeniu); F6 to niesprawdzone na żywo porzucenie w kolejce. Konsultant w F5 nie odbiera.

**Awaria dostawcy (P1-P3, wykonuje właściciel na końcu, wymaga restartu backendu i przywrócenia konfiguracji).** Zmienna z powłoki ma pierwszeństwo przed `--env-file` (`DEPLOYMENT.md` 31.1). Po każdej próbie przywróć konfigurację przez `up -d backend` bez nadpisania. Kolejność:

1. P1 (wymaga wcześniej bota skonfigurowanego w panelu: `ai_agents_enabled` + formularz Voicebot, inaczej rozmowa idzie ścieżką Whisper): `VOICEBOT_PLATFORM_BASEURLS_US=http://127.0.0.1:1 docker compose --env-file .env.local-demo --env-file .env.elevenlabs.local -f docker-compose.yml -f docker-compose.local-demo.yml up -d backend`, 1 rozmowa (HTTP lub sieć nieosiągalna); oczekiwanie: komunikat i kolejka, konsultant odbiera.
2. P2: zły klucz API zapisany w formularzu Voicebot tenanta (panel admina; `ELEVENLABS_API_KEY` nie ma już efektu od BE-324), HTTP 401 bez ponowienia; po próbie przywróć poprawny klucz.
3. P3: bez restartu: w agencie ustaw maksymalny czas rozmowy ok. 30 s, zadzwoń i mów, aż strumień się zerwie (BE-309 nie sprawdził „zerwania strumienia w trakcie rozmowy”); potem przywróć poprzednią wartość.
4. Po każdej próbie wpisz `queued_ok` (T/N) i sprawdź w logu linię `Stream end: decision=...`. Na końcu `up -d backend` bez zmiennych i sprawdź, że pierwsza rozmowa wraca do bota.

**L1 (właściciel, 1 rozmowa ok. 10 minut):** rozmowa o dowolnym przebiegu bez przekazania, z długimi wypowiedziami bota, żeby zmierzyć rozmiar transkryptu. Skrypt wypisze największy rozmiar odpowiedzi API; webhook post-call odrzuca body ponad 2 MB (413, bez ponowienia; nginx ma ten sam limit dla `/api/webhooks/elevenlabs/`). Wartość jest przybliżeniem rozmiaru payloadu; prawdziwy rozmiar dostawy widać w panelu webhooków ElevenLabs, jeśli pokazuje.

### 2.7 Co zapisuje rozmówca po każdym połączeniu

Wiersz w `poc-measurement-sheet.csv` (kolumny nieistotne dla scenariusza zostają puste). Wpisuj od razu po rozmowie.

| Kolumna | Wartość |
|---|---|
| `start_time` | godzina rozpoczęcia z zegara telefonu (lokalna, HH:MM:SS); posłuży do dopasowania do kontaktu |
| `conversation_id`, `contact_id` | zostawić puste; uzupełnia właściciel po sesji (punkt 5.1) |
| `intent_ok` | T/N: bot zrozumiał intencję (R i H) |
| `dictated_total`, `dictated_correct` | liczby pozycji (N) |
| `bot_read_total`, `bot_read_correct`, `amount_errors` | patrz 2.4 (N) |
| `handoff_result` | OK / FAIL / DROPPED (H) |
| `announce_to_wait_audio_s` | cisza między zapowiedzią bota a pierwszym dźwiękiem oczekiwania, w sekundach (H) |
| `audio_both_ways`, `dropped` | T/N (H) |
| `context_ok`, `collected_data_ok` | T/N; wpisuje konsultant (H, `collected_data_ok` tylko H3) |
| `bot_goodbye_ok` | T/N tylko w rozmowach R: rozmowa po pożegnaniu skończyła się sama |
| `queued_ok` | T/N w P1-P3 |
| `final_contact_status` | status kontaktu w UI po 2 minutach (F i H) |
| `latency_felt_1_5` | wrażenie opóźnienia (1 = naturalne, 5 = nie do przyjęcia); subiektywne, nie wchodzi do progu |
| `notes` | zwięźle: co poszło nie tak; **bez danych osobowych, bez numerów telefonów** |

## 3. Listy kontrolne

### 3a. Przed sesją

Konfiguracja i uruchomienie (komendy z `DEPLOYMENT.md` 31.1):

- [ ] Backend zbudowany z bieżącej gałęzi (`feature/elevenlabs-poc`) i uruchomiony **z drugim `--env-file .env.elevenlabs.local`**; w logu start: INFO `[ElevenLabs] Voicebot active (voicebot.platform.enabled=true); per-tenant configuration` (od BE-324). **Od BE-324 same zmienne `ELEVENLABS_*` nie uruchamiają bota: tenant testowy musi mieć uprawnienie `ai_agents_enabled` (SUPER_ADMIN) i konfigurację wprowadzoną w panelu (formularz Voicebot) albo zaimportowaną (BE-331); bez tego rozmowa idzie ścieżką Whisper.**
- [ ] Nginx z limitem 2 MB dla `/api/webhooks/elevenlabs/` (odtworzony po zmianie konfiguracji: `up -d --force-recreate nginx`).
- [ ] Tunel HTTPS działa (ngrok, `DEPLOYMENT.md` 32); `APP_BASE_URL` = aktualny adres tunelu. **Po każdej zmianie adresu tunelu:** zaktualizuj Voice URL i Status Callback w konsoli Twilio, utwórz od nowa webhook post-call w ElevenLabs (nowy sekret → `ELEVENLABS_WEBHOOK_SECRET` → restart backendu), zaktualizuj URL narzędzia `escalate`.
- [ ] Twilio, numer testowy: Voice URL `.../api/telephony/webhook/twilio/voice?tenantId=<PoC>` i **Status Callback** `.../api/telephony/webhook/twilio?tenantId=<PoC>` (POST).
- [ ] Podpis Twilio włączony (`TWILIO_SIGNATURE_VALIDATION_ENABLED=true`, BE-303). Szybki test przez tunel: `curl -s -o /dev/null -w '%{http_code}\n' -X POST "$APP_BASE_URL/api/telephony/webhook/twilio/voice"` ma dać 403.
- [ ] Agent ElevenLabs: język polski, μ-law 8000 Hz (TTS i wejście), pierwsza wiadomość z informacją o AI i nagrywaniu, **narzędzie systemowe End call włączone** (code review BE-308: bez niego każde pożegnanie kończy się kolejką i psuje scenariusze R), narzędzie `escalate` (parametry z `DEPLOYMENT.md` 31.1), prompt z **danymi B1-B14** i poleceniem **powtarzania podanych liczb**, maksymalny czas rozmowy dłuższy niż 5 min (P3 zmienia go chwilowo).
- [ ] Zapisane: `version_id` agenta, model LLM, głos, plan ElevenLabs, limit równoległych rozmów, stawka minuty, cena kredytu (do progu 10 i kryterium BE-302).
- [ ] Klucze API (uprawnienia): klucz backendu ma odczyt rozmów (`GET /v1/convai/conversations/{id}`; bez tego zakończenia przez bota trafią do kolejki), `webhooks_write` był potrzebny tylko do konfiguracji. **Dla skryptu wyników utwórz osobny klucz tylko do odczytu rozmów** i zapisz go w pliku poza repozytorium (`chmod 600`) albo podaj w zmiennej środowiskowej. Uprawnienie sprawdź jednym pilotażowym `GET` z panelu/API przed sesją.
- [ ] Retencja: w ustawieniach agenta/workspace najkrótsza dostępna retencja rozmów ElevenLabs (w odpowiedzi API widać `metadata.deletion_settings`); audio post-call webhooka wyłączone (tylko transkrypt). Po sesji rozmowy kasujemy (punkt 3b).
- [ ] Nasza baza: tenant PoC, drzewo IVR z węzłem VOICEBOT ze wskazaną kolejką, reguła routingu numeru testowego, konsultant K w kolejce, status gotowy, mikrofon zezwolony w przeglądarce; jedno połączenie sprawdzone end-to-end (pilot).
- [ ] Zapisz **czas startu sesji w UTC** (okno `--since` eksportu) i bieżący log backendu (`docker logs cc-backend --since ...` zapisz do pliku poza repozytorium na końcu; log może zawierać numery z Twilio, nie wklejaj go do czatu ani repozytorium).
- [ ] Rozmówcy mają ten dokument, własne arkusze (kopie `poc-measurement-sheet.csv`, wiersze swojego rozmówcy) i urządzenie do nagrywania (punkt 5.2).

### 3b. Po sesji (ticket: „po testach flaga PoC wyłączona, tunel zamknięty”)

Kolejność ma znaczenie (sprawdzenia „wyłączone” robisz, **póki tunel jeszcze działa**):

1. [ ] Eksport wyników i dane z ElevenLabs pobrane (punkt 5.1), logi zapisane, **zanim** rozmowy w ElevenLabs zostaną skasowane.
2. [ ] Flaga PoC wyłączona: `ELEVENLABS_POC_ENABLED=false` w `.env.elevenlabs.local`, `up -d backend` z oboma `--env-file`. Sprawdzenie: `curl -s -o /dev/null -w '%{http_code}\n' -X POST "$APP_BASE_URL/api/webhooks/elevenlabs/tools/escalate"` daje **404** (nie 401 ani 200), podobnie `.../post-call`.
3. [ ] Tunel zamknięty (zatrzymany ngrok); sprawdzenie: ten sam `curl` kończy się błędem połączenia lub 404 strony ngrok, a nie odpowiedzią backendu.
4. [ ] Konsola Twilio: Voice URL i Status Callback numeru testowego przywrócone do poprzednich wartości (albo numer wyłączony); inaczej Twilio będzie wołać martwy adres.
5. [ ] ElevenLabs: post-call webhook usunięty lub wyłączony (po 10 nieudanych dostawach i tak zostanie wyłączony), narzędzie `escalate` bez ruchu; klucz API odczytu rozmów i klucz backendu **unieważnione lub zrotowane**, jeśli były poza zaufanym miejscem; sekret narzędzia `ELEVENLABS_TOOL_SECRET` zrotowany przed kolejnym użyciem.
6. [ ] Rozmowy testowe w ElevenLabs skasowane (`DELETE /v1/convai/conversations/{id}` lub z panelu) **po** zatwierdzeniu raportu; nagrania własne rozmówców skasowane po pomiarze opóźnień.
7. [ ] Nasza baza: kontakty testowe wg decyzji właściciela (retencja EPIC-29). Uwaga z `DEPLOYMENT.md` 31.1: `contact_event.metadata` (powód, streszczenie, dane zebrane) nie jest objęte anonimizacją klienta; to dane syntetyczne, ale zapisz w raporcie jako ograniczenie wersji produkcyjnej.
8. [ ] Plik eksportu bazy i zapisane odpowiedzi API (jeśli użyto `--save-dir`: zawierają transkrypty) usunięte lub schowane poza repozytorium; w repozytorium zostają tylko wyniki zbiorcze w raporcie.
9. [ ] `TASKS-BACKEND.md`: BE-310 przechodzi na ✅ dopiero po zatwierdzeniu raportu przez właściciela.

## 4. Obserwacje otwarte z ticketów (test ma je zauważyć)

### 4a. BE-317: ponowione `/voice` dla tego samego `CallSid`

Twilio ponawia `/voice` przy timeoucie, 5xx lub błędzie połączenia; nie wiadomo, jak często (ticket podniesie priorytet do Must Have, jeśli logi pokażą powtórzone `CallSid`). Jak to zalogować w sesji:

- Z logu backendu (po sesji): `docker logs cc-backend --since <czas startu> 2>&1 | grep 'Call handed over to the agent' | grep -o 'callSid=[A-Za-z0-9]*' | sort | uniq -d`. Każdy wypisany `callSid` to powtórzenie (dwa wejścia do register-call z tym samym połączeniem). Policz też wszystkie wejścia i zapisz w raporcie, ile na ile połączeń.
- Z bazy: `poc-eval-duplicate-callsid.sql` (kontakty z tym samym `CallSid`, skrót md5, bez numerów) oraz kolumna `dup` w tabeli per rozmowa ze skryptu. Wiersz z `dup` > 1 oznacza osierocony kontakt `QUEUED`/`ABANDONED` obok właściwego.
- Z konsoli Twilio: debugger/logi webhooków dla numeru testowego w oknie sesji (kod i czas odpowiedzi `/voice`, ponowienia). Zapisz, czy któryś `/voice` przekroczył 15 s lub zwrócił 5xx (ponowienie zwykle ma za przyczynę właśnie to).
- Przy każdej rozmowie z dziwnym zachowaniem (konsultant bez dźwięku, kontakt w kolejce po rozłączeniu) dopisz w `notes` „podejrzenie BE-317” i sprawdź powyższe.
- Wynik wpisać do raportu jako: liczba połączeń, liczba powtórzonych `CallSid`, skutki. 0 powtórzeń w ~46 połączeniach **nie dowodzi**, że problem nie istnieje na produkcji (przerwa sieciowa jest nielosowa); to tylko pierwsza próbka.

### 4b. Pozostałe otwarte kwestie do zaobserwowania

| Źródło | Co sprawdzić w sesji | Jak |
|---|---|---|
| BE-307 P3-2 | Czy ponowienie post-call webhooka jest podpisane nowym `t`? Jeśli nie, ponowienia po 30 min dostaną 401. | Po sesji: w logu backendu szukaj odrzuceń 401 na `.../post-call` dla rozmów, które mają dostawę w panelu ElevenLabs; w panelu webhooków sprawdź historię dostaw i ponowień. Eksperyment opcjonalny (decyzja właściciela): jedna rozmowa przy `ELEVENLABS_WEBHOOK_SECRET` pustym (503, ElevenLabs ponawia), przywrócenie sekretu i obserwacja ponowienia po upływie 30 min. |
| BE-307 P3-3 | Podsumowanie AI rozmowy z konsultantem przy braku transkrypcji nagrania powstaje z samej części botowej. | Po jednej rozmowie H, w której K rozmawiał: w UI kontaktu wygeneruj podsumowanie AI (tenant musi mieć konfigurację AI) i zapisz, czy zawiera część rozmowy z konsultantem. (Uwaga: `ai-summary` nie sprawdza właściciela, BE-315.) |
| BE-307 | Rozmiar payloadu 10-minutowej rozmowy względem limitu 2 MB | L1, skrypt (`Najwiekszy rozmiar odpowiedzi API`) |
| BE-308 M2 | Czy normalne pożegnanie nie kończy się błędnie kolejką (rozmowa w stanie `processing`, transkrypt `end_call` jeszcze niedostępny) | kolumna `bot_goodbye_ok` w rozmowach R, wynik `COMPLETED_BY_BOT`, linie `Stream end:` z logu |
| BE-308 | Zakończenie przez ciszę/limit czasu, zerwanie strumienia w trakcie | F1, P3, linia `Stream end:` (decision, terminationReason) |
| BE-306 | Ścieżka `unconfirmed` (konferencja jeszcze niewidoczna dla Twilio) i porzucenie w kolejce | H (status zwrócony przez narzędzie jest widoczny w transkrypcie jako wynik `escalate`; skrypt zlicza status), F6 |
| BE-306 M2 | Rozłączenie klienta, gdy kontakt jest jeszcze `IVR` (podczas zapowiedzi) | F5, status końcowy po 2 minutach |
| BE-312 L2 | Klient rozłącza się po pożegnaniu bota, ale przed potwierdzeniem `end_call` (do 5 s): `ABANDONED` zamiast `COMPLETED` | w rozmowach R: jeśli rozmówca rozłącza się tuż po pożegnaniu, zanotuj i sprawdź status |
| BE-313, FE-191 | Transkrypt w szczegółach kontaktu (bot i konsultant), reguła OD-1 | konsultant K otwiera kontakt po rozmowie H |
| FE-190 | Panel kontekstu z voicebota w Agent Desktop przy odebraniu | konsultant K, kolumna `context_ok` |
| BE-302 | Plan, limit równoległych rozmów, stawki, retencja | lista 3a |
| Ticket BE-310 | Opłata Twilio za Media Streams (czy osobna pozycja) | konsola Twilio po sesji (Usage/logi połączeń); wpis do raportu |
| Ticket BE-310 (do raportu) | Ograniczenia wersji produkcyjnej: DPA, rezydencja UE, retencja, anonimizacja `contact_event`, klucze per tenant, status kontaktu bez eskalacji, nagranie części z botem | opis w raporcie; bez testów |

## 5. Wyniki: od danych do raportu

### 5.1 Eksport i skrypt (tylko odczyt)

1. Eksport z bazy (poza repozytorium; rola z `BYPASSRLS`, jak w `poc-eval-export.sql`; zwraca flagi i liczniki, bez numerów, bez treści):

```bash
docker exec -i cc-postgres psql -U ccapp -d contact_center -X -q -A -t -v ON_ERROR_STOP=1 \
  -v tenant='<UUID tenanta PoC>' -v since='<start sesji UTC>' -v until='<koniec sesji UTC>' \
  < scripts/poc-eval/poc-eval-export.sql > /tmp/poc-export.json
```

2. Uzupełnij w arkuszu kolumnę `contact_id` (pierwsze 8 znaków wystarczy) lub `conversation_id`, dopasowując wiersze po `start_time` do tabeli per rozmowa (skrypt wypisuje czas startu w UTC; pamiętaj o różnicy stref, w grudniu UTC+1). Rozmówcy zbierają swoje wiersze w jeden plik.
3. Uruchom skrypt (klucz tylko do odczytu; wyłącznie żądania GET do `/v1/convai/conversations/{id}`):

```bash
python3 scripts/poc-eval/poc_eval.py --db-export /tmp/poc-export.json --fetch \
  --key-file <plik-z-kluczem> --list-usd-per-min <stawka z cennika> --usd-per-credit <cena kredytu> \
  --sheet <arkusz.csv> --reference-sets scripts/poc-eval/reference-sets.json \
  --latency-csv <opoznienia.csv> --json-out /tmp/poc-wyniki.json
```

   Skrypt nie drukuje klucza, numerów telefonów ani treści transkryptów. Wypowiedzi klienta wypisze tylko na jawne żądanie (`--show-user-turns A07`), np. do rozstrzygnięcia błędu w dyktowaniu. `--save-dir` zapisuje odpowiedzi API (z transkryptami) i jest domyślnie wyłączone; `--conversations-dir` czyta zapisane odpowiedzi bez sieci.
4. Duplikaty `CallSid`: `poc-eval-duplicate-callsid.sql` (punkt 4a).
5. Testy skryptu na fixturach: `python3 -m unittest discover -s scripts/poc-eval/tests -v`.

### 5.2 Opóźnienie: co mówi API i jak je zmierzyć z nagrań

**Sprawdzone 2026-12-09 w `https://api.elevenlabs.io/openapi.json` (bez klucza):** odpowiedź `GET /v1/convai/conversations/{conversation_id}` zawiera `transcript[]`, a w nim `conversation_turn_metrics.metrics`, czyli słownik `nazwa → {elapsed_time}` dla każdej tury agenta. **Tak, ElevenLabs udostępnia metryki tur, ale:**

- OpenAPI **nie wymienia nazw metryk** (to otwarty słownik); jakie klucze przychodzą, widać dopiero w prawdziwej odpowiedzi. Skrypt raportuje wszystkie klucze, jakie napotka, i dodatkowo sumę kluczy `convai_asr_trailing_service_latency`, `convai_llm_service_ttfb`, `convai_tts_service_ttfb` (nazwy z pamięci dokumentacji, **do potwierdzenia na pilocie**).
- To czasy etapów po stronie serwera ElevenLabs. Nie obejmują sieci Twilio, buforowania audio, decyzji o końcu wypowiedzi klienta (okno ciszy) ani drogi do telefonu. Nie wolno ich porównywać z progiem 1,2 s wprost; służą jako dolna granica i do wskazania, który etap (rozpoznanie, LLM, TTS) dominuje.
- `time_in_call_secs` ma rozdzielczość 1 s, więc różnica czasów tur jest za gruba na opóźnienie.
- `GET /v1/convai/conversations/{id}/audio` istnieje, a rozmowa ma flagi `has_audio`, `has_user_audio`, `has_response_audio`; czy audio jest jednym kanałem czy rozdzielonymi, i czy sieć Twilio jest w nim odzwierciedlona, **nie zweryfikowano** (wymaga prawdziwej rozmowy; audio podlega retencji).

**Metoda zalecana (z nagrań):**

1. Każdy rozmówca nagrywa rozmowę **drugim urządzeniem** (telefon lub laptop leży obok, rozmowa na głośniku) albo własnym nagrywaniem rozmów, jeśli jest dostępne. Uzyskuje się audio z perspektywy klienta, czyli z całym opóźnieniem toru.
2. Plik otwieramy w edytorze audio (np. Audacity). Dla każdej tury: **koniec ostatniego słowa klienta** (spadek poniżej szumu) → **początek pierwszego dźwięku bota**. Wpis do `poc-latency-template.csv` (`call_id`, `turn`, `kind=turn`, `gap_s`). Wykluczamy tury, w których klient przerwał bota, oraz turę z `escalate`.
3. Dla przekazania (punkt 7 tabeli): koniec zapowiedzi bota → pierwszy dźwięk oczekiwania (komunikat „Łączymy z konsultantem” lub muzyka); wartość do kolumny `announce_to_wait_audio_s`.
4. Raport podaje medianę i p95 z całej próby oraz osobno dla A (hałas) i B/C. Skrypt policzy to z `--latency-csv`.
5. Jeśli audio ElevenLabs okaże się dwukanałowe i dostępne, kolejnym krokiem może być półautomatyczne wykrywanie ciszy/mowy skryptem (nie jest w tym zestawie; do decyzji właściciela po pilocie).

### 5.3 Raport `documentation/elevenlabs/poc-report.md` (szkielet)

1. Konfiguracja sesji (wersja agenta, model, głos, plan, stawki, data, obsada) i dziennik zmian.
2. Tabela progów: **próg / wynik / PASS-FAIL** (wiersze 1-10 z punktu 1) z liczebnością próby i uwagą o niepewności.
3. Koszt: średnio na rozmowę i na minutę z rozbiciem LLM / platforma / Twilio (konsola).
4. Wyniki scenariuszy F, P, L i obserwacji z punktu 4.
5. Ograniczenia i otwarte kwestie dla wersji produkcyjnej (lista z ticketu).
6. Rekomendacja i decyzja właściciela: GO / NO-GO / powtórzyć z poprawkami.
