# Plan wdrożenia produkcyjnego: Java 21 / Spring Boot 3.3.5 → Java 25 / Spring Boot 4.0.x (BE-291)

Status: **plan, do przećwiczenia na kopii produkcji przed wdrożeniem.** Data opracowania: 2026-12-19, stan kodu: `develop`
po PR #139 (migracje do V166).

> **Wydanie (wypełnij przed próbą generalną i NIE zmieniaj do końca okna):**
> SHA / tag wydania: `____________________` (40 znaków SHA lub tag wskazujący na niego).
> Ten sam SHA jest budowany w próbie generalnej (4.3), na serwerze przed oknem (4.4) i weryfikowany w kroku 5 okna
> (`git rev-parse HEAD`). Lista migracji (V155–V166), wymagane zmienne i checklista weryfikacji w tym dokumencie dotyczą
> stanu `develop` po PR #139; jeśli wybrany SHA jest nowszy, porównaj `git diff --stat <SHA z PR #139>..<SHA wydania>`
> (nowe migracje, `.env`, `docker-compose.yml`) i skoryguj dokument przed próbą.

Dokument jest jednorazowym runbookiem dla skoku z wersji sprzed PR #103 (Java 21, Boot 3.3.5) na bieżący `develop`.
Powtarzalną procedurę aktualizacji opisuje `DEPLOYMENT.md` (sekcja 14), a zasady zgodności migracji
`documentation/tech/06-database.md` (sekcja 1.5). Tu nie powtarzamy ich treści, tylko odsyłamy. Punkt wyjścia techniczny:
`MIGRACJA-JAVA25.md` (migracja na local demo; ten plik nie jest tu zmieniany).

> **Założenie startowe (DO POTWIERDZENIA na prod):** produkcja działa na wersji z `develop` tuż przed PR #103 (schemat
> Flyway do `V154`, już z podpisem HMAC kopert `cc:ws:*`, BE-242/BE-249). Wersję sprawdź w kroku 0 poniżej. Jeśli prod jest
> starsza, plan zostaje (stop-all i tak jest obowiązkowy), ale migracji będzie więcej, a sekcje o kopertach trzeba
> zweryfikować od początku.

---

## 1. Decyzja: rolling deploy dla tego skoku NIE jest możliwy

Zgodność kopert `cc:ws:*` (sekcja 2) nie wystarcza: rolling deploy blokują inne zmiany zawarte w tym przeskoku oraz topologia
produkcyjnego compose. Dlatego **wdrożenie to stop-all z oknem serwisowym** (sekcja 6). Poniżej osobno: powody rzeczywiste,
ograniczenia zależne od stanu produkcji i rzeczy, które rolling deploy tylko ułatwiają (spójnie z `DEPLOYMENT.md` sekcja 14).

**Powody rzeczywiste (każdy sam wystarcza):**

| # | Ticket / fakt | Dlaczego blokuje rolling deploy | Źródło |
|---|---|---|---|
| 1 | BE-375 (V164, V165) | Nowa instancja szyfruje ziarna TOTP w bazie przy starcie, więc w bazie są dane w innym formacie niż rozumie stara wersja: stara traktuje szyfrogram jak ziarno, kody MFA są odrzucane i zużywają limit prób. Dwie wersje naraz = dwa formaty danych. | `DEPLOYMENT.md` sekcja 14 |
| 2 | BE-385 (V166) | Prod musi mieć własną parę RSA (stara instalacja miała parę z repozytorium). Dwie wersje z różnymi kluczami wzajemnie odrzucają swoje tokeny, a pierwszy start z własnym kluczem unieważnia **wszystkie** refresh tokeny. | `DEPLOYMENT.md` sekcja 8 i 14 |
| 3 | Topologia | `container_name: cc-backend` w `docker-compose.prod.yml` uniemożliwia drugą instancję bez zmiany compose (i bez load balancera przed nią: Nginx ma jeden upstream). Przy jednej instancji i tak nie ma co "kroczyć". | `DEPLOYMENT.md` sekcja 7.5 |

**Ograniczenia zależne od wyniku kroku 4.0 (nie cechy rolling deployu jako takiego):**

| Ticket | Kiedy ma znaczenie |
|---|---|
| BE-382 | Tylko jeśli prod zmienia klucz e-mail/social z domyślnego na własny (wynik 4.0): instancje z różnymi kluczami nie odczytają nawzajem wartości, a wartości zapisane kluczem domyślnym trzeba usunąć i wpisać ponownie (krok okna "Czyszczenie sekretów"). |
| BE-386 | Bez `TELEPHONY_WEBHOOK_SECRET` (min. 32 znaki) nowa wersja nie wystartuje; sekret trzeba ustawić także u nadawcy zdarzeń (jeśli istnieje). To warunek startu, nie przeszkoda dla rolling. `S3_*` nie blokuje startu, ale bez poprawnych wartości zapis nagrań może nie działać. |

**Co rolling deploy umożliwia w przyszłości:** BE-182 (osobny job `migrate`, `DB_MIGRATE_ON_START=false`) jest mechanizmem,
który pozwala wymieniać kolejne instancje bez wyścigu migracji (`06-database.md` 1.5). Nie jest powodem blokady; dla tego skoku
po prostu nie ma drugiej instancji do wymiany.

Dodatkowo nowa wersja jest zgodna wstecz ze schematem tylko w jedną stronę w sensie praktycznym (stara na nowym schemacie
raczej wstanie, patrz sekcja 3, ale nie rozumie danych zapisanych przez nową: MFA, klucze).

**Czas niedostępności.** Okno obejmuje: zatrzymanie backendu, backup, job migracji, czyszczenie sekretów (jeśli dotyczy),
start (Flyway + backfill MFA + kontrola kluczy), smoke test. Obrazy buduj **przed oknem** (4.4). Czasu migracji nie zmierzono:
V162 (pętla po tenantach z odczytem `audit_log`) i V163 (indeks na `contact`) mogą być wolne przy dużych tabelach. **Zmierz na
kopii produkcji** (sekcja 4, "Próba generalna") i dobierz okno z zapasem; do czasu pomiaru zakładaj co najmniej godzinę.

---

## 2. Zgodność kopert Redis/AMQP między starą a nową wersją (zweryfikowane w kodzie)

Mimo że rolling deploy odpada, zgodność ma znaczenie: (a) przy rollbacku starego obrazu na działający Redis/RabbitMQ,
(b) gdy po błędzie operatora obie wersje na chwilę współistnieją, (c) dla kolejek, które zostają pełne w czasie okna.

Wyniki sprawdzenia (kod + testy uruchomione w tej sesji: `RedisEnvelopeGoldenJsonTest`, `RedisCacheGoldenJsonTest`,
`AmqpMessageGoldenJsonTest`, `WebSocketChannelSignerTest`: 52 testy, 0 błędów, JDK 25):

| Kanał / dane | Co sprawdzono | Wynik |
|---|---|---|
| `cc:ws:fanout:<env>`, `cc:ws:session-control:<env>`, `cc:plugin:sync:<env>` (koperty) | Pliki wzorcowe `golden/redis/*` zapisano 2026-12-06 na Boot 3.3.5 / Jackson 2 (BE-277) i **nie zmieniono ich od tamtej pory** (`git diff 0cd69a4d HEAD -- golden/redis` puste). Testy na obecnym kodzie (Jackson 3) są zielone: ten sam JSON bajt w bajt, te same pola, ta sama sygnatura. | **Zgodne w obie strony.** |
| Podpis HMAC | Podpis obejmuje tekst kanoniczny pól (stała kolejność, separator NUL) i nazwę kanału, nie bajty JSON; test "known-answer" zamrożył sygnaturę policzoną starą wersją i weryfikuje ją nowym kodem. Algorytm i klasy podpisujące bez zmian merytorycznych (`git diff ee67a289^ HEAD` na kopertach: tylko import Jackson 2→3, `JsonMappers.legacy()`, wyjątki). | **Zgodne**, pod warunkiem tego samego `WEBSOCKET_HMAC_SECRET` na obu wersjach. |
| Jackson 2→3 | Koperty używają `JsonMappers.legacyBuilder()` (`configureForJackson2()` + widoczność kreatorów i nazwy parametrów jak w Jackson 2), a `FAIL_ON_UNKNOWN_PROPERTIES` wyłączone: nieznane pola z nowszej wersji są ignorowane. | **Zgodne.** |
| Payload fan-out (zdarzenie WS jako tekst w kopercie) | Podpisany i przekazywany bez zmian (instancja odbierająca nie parsuje go ponownie). Kształt zdarzenia: `Instant` na STOMP to ISO-8601 zarówno na Boot 3.x, jak i 4 (poprawka w `golden/websocket/README.md`). Jedyna zmiana: BE-280 usunął pole `@class` z `CALL_INCOMING.lastContacts[]` (frontend go nie czytał). | **Zgodne** (stary frontend ignoruje brak `@class`). |
| AMQP | Format ciała i nagłówek `__TypeId__` bez zmian. **Zmiana BE-280:** `Instant` jest teraz zapisywany jako ISO-8601, wcześniej jako liczba dziesiętna (epoch seconds). Nowa wersja czyta oba kształty (test na surowych bajtach, `legacy-numeric/`). Stara wersja czyta ISO, bo jej mapper z `JavaTimeModule` robi to samo (i `statusSince` zawsze było ISO). | Nowa czyta stare: **zweryfikowane testem**. Stara czyta nowe: **wnioskowane z kodu i opisu BE-280, nie uruchamiano starego obrazu**. Topologia kolejek (`RabbitMQConfig`) bez zmian. |
| Cache Redis (`@class`) | Wpisy zapisane starą wersją czyta nowa (`RedisCacheGoldenJsonTest`, zamrożone wpisy). Cache mają krótkie TTL (5 s do 20 min), wyjątek `tts-audio` (24 h). Białą listę typów poszerzono o `java.time.` (BE-279), czego stara wersja nie rozumie, ale żaden produkcyjny pisarz tego dziś nie zapisuje. | **Zgodne.** Opcjonalnie przed startem: `redis-cli --scan --pattern 'tts-audio::*'` i usunięcie (regenerowalne). |
| Klucze bezpieczeństwa w Redis (blacklista JWT, `ws:revoked-since:*`, liczniki prób TOTP) | Wartości tekstowe/liczbowe z krótkim TTL (blacklista 16 min). Po zmianie klucza JWT blacklista nie ma znaczenia (stare tokeny i tak są nieważne). | Bez ryzyka; **Redis nie wymaga czyszczenia ani przywracania.** |

**Wniosek:** koperty i AMQP nie są przeszkodą. O niemożności rolling deployu decydują dane i klucze (sekcja 1), nie sieć.

**Uwaga operacyjna (poza zakresem zmiany, ale ważna po wdrożeniu).** `docker-compose.prod.yml` z `DEPLOYMENT.md` (sekcja 7.5)
ustawia Redis na `allkeys-lru`. Pod presją pamięci Redis może wyeksmitować klucze bezpieczeństwa (liczniki prób TOTP, czarną
listę). Rekomendacja: `noeviction` albo `volatile-lru` (patrz też `DEPLOYMENT.md` 31.2). Nie zmieniaj tego w oknie
migracji, zrób osobno.

---

## 3. Zmiany schematu bazy od wersji produkcyjnej (V155 – V166)

Zdanie z ticketu "migracja nie zmieniła schematu" dotyczyło tylko PR #103 (ostatnia migracja tam to V154). Od tamtej pory
doszło **12 migracji**. Wszystkie wykonuje job `migrate` / start aplikacji. Charakter zmian: addytywne tabele i kolumny
oraz **podmienione funkcje SQL** (`CREATE OR REPLACE FUNCTION`, zachowana sygnatura): `anonymize_customer` w V158, V160 i V162,
`export_customer_data` w V160.

| Migracja | Zmiana | Odwracalna / stary obraz na nowym schemacie |
|---|---|---|
| V155 | `social_integration`: kolumny `app_secret_encrypted`, `verify_token_encrypted` (NULL) | Addytywna; stara wersja ignoruje. |
| V156 | `tenant.ai_agents_enabled BOOLEAN NOT NULL DEFAULT FALSE` | Addytywna (DEFAULT). |
| V157 | nowa tabela `tenant_voicebot_config` (RLS) | Addytywna; stara ignoruje. |
| V158 | nowa tabela `contact_handover_data` (FORCE RLS) + trigger `AFTER DELETE ON contact` (SECURITY INVOKER) + nowa wersja funkcji `anonymize_customer` | Tabela addytywna. **Trigger** działa także dla starej wersji i wykonuje `DELETE ... WHERE tenant_id = OLD.tenant_id` w uprawnieniach roli wykonującej usunięcie kontaktu. `GRANT` jest nadany `app_user`; rola z szablonu prod (`DB_USERNAME=ccapp` = `POSTGRES_USER`) jest superuserem i omija RLS. Dla roli **nie-superuser** polityka RLS bez ustawionego `app.current_tenant_id` nie zgłasza błędu, tylko nie widzi wierszy: `DELETE FROM contact` z zadania systemowego bez kontekstu tenanta zostawi sieroty PII w `contact_handover_data`. Rolę sprawdza krok 4.0, zachowanie sprawdza P5. |
| V159 | indeks `contact_handover_data(tenant_id, captured_at)` | Addytywna. |
| V160, V162 | nowe wersje `anonymize_customer` (V160 także `export_customer_data`; ta sama sygnatura; wynik JSONB z dodatkowymi polami) | Stara wersja woła je z tą samą sygnaturą. Z kodu: `GdprRepository` (stary) czyta wynik jako tekst, a `GdprServiceImpl` parsuje go przez `ObjectMapper.readTree` (drzewo), więc dodatkowe pola nie przeszkadzają (`git show ed0af57a:backend/app/src/main/java/com/contactcenter/domain/gdpr/GdprServiceImpl.java`). Że nowa funkcja nadal zwraca wszystkie klucze, których stary kod oczekuje (np. lista kluczy S3), **nie zweryfikowano uruchomieniem**: P3 obejmuje test anonimizacji klienta testowego starym obrazem. |
| V161 | `refresh_token.mfa_verified BOOLEAN NOT NULL DEFAULT FALSE` | Addytywna; stara wersja ignoruje. |
| V162 | `contact.anonymized_at TIMESTAMPTZ NULL` + backfill z `audit_log` (pętla po tenantach) | Addytywna; **potencjalnie wolna** (patrz sekcja 1). |
| V163 | indeks `contact(tenant_id, (channel_metadata->>'sip_call_id'))` (nie `CONCURRENTLY`) | Addytywna; blokuje zapisy do `contact` na czas budowy (aplikacja i tak stoi). |
| V164 | `app_user.mfa_secret` VARCHAR(32) → VARCHAR(255) | Poszerzenie typu: stara wersja dalej startuje (walidacja Hibernate nie sprawdza długości), ale **nie odczyta zaszyfrowanych ziaren**. |
| V165 | nowa tabela `app_encryption_key_canary` | Addytywna; stara ignoruje. Ważna przy ponownym wdrożeniu (kanarek pamięta klucz). |
| V166 | nowa tabela `jwt_signing_key_state` | Addytywna; stara ignoruje (patrz rollback: `DEPLOYMENT.md` sekcja 8). |

**Sumy kontrolne Flyway: sprawdzone.** `git diff --name-status ed0af57a..HEAD -- backend/src/main/resources/db/migration`
(ed0af57a = merge PR #102, ostatnia migracja V154) zawiera wyłącznie dodane pliki (12 × `A`, V155–V166), zero zmian w V1–V154;
ryzyko niezgodności sum kontrolnych (`validate-on-migrate`) odpada. Powtórz to polecenie dla wybranego SHA wydania.

**Stary obraz na schemacie V166: wniosek z konfiguracji, nie z uruchomienia.** Konfiguracja Flyway sprzed #103
(`validate-on-migrate: true`, brak `ignoreMigrationPatterns`; `application-prod.yml`: `out-of-order: false`, `clean-disabled: true`)
i domyślne `*:future` we Flyway 10.20.1 oznaczają, że stary obraz powinien zignorować migracje V155–V166 i wystartować, a
Hibernate `ddl-auto: validate` sprawdza typy, nie długości (`mfa_secret` VARCHAR(255) przejdzie). Oczekiwany wpis w logu:
`Schema ... has a version (166) that is newer than the latest available migration (154)`. Stary obraz nie zna też
`DB_MIGRATE_ON_START` (BE-182 powstało później), więc sam migruje przy starcie i nie ma nic do zrobienia. Ponieważ to wniosek,
a nie wynik uruchomienia, **P3 w próbie generalnej jest obowiązkowe**: od niego zależy, czy rollback obrazu bez restore bazy
(8.2) w ogóle istnieje.

Zmiany spoza bazy, bez wpływu na schemat: ClickHouse (`dw/`) bez zmian od PR #103, RabbitMQ (topologia) bez zmian, wersje
obrazów infrastruktury bez zmian (Postgres 16, Redis 7, RabbitMQ 3.13, ClickHouse 24.3). Zmienił się tylko obraz backendu
(`maven:3.9.11-eclipse-temurin-25-alpine` / `eclipse-temurin:25-jre-alpine`, flaga `--enable-native-access=ALL-UNNAMED`).
W `docker-compose.yml` dane dostępowe MinIO i `minio-init` pochodzą teraz z `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY`
(domyślnie `minioadmin`; `docker-compose.prod.yml` z `DEPLOYMENT.md` już to ustawiał).

---

## 4. Lista kontrolna przed oknem (T-7 dni do T-1 dzień)

Zrób wszystko, co da się zrobić bez zatrzymywania produkcji. **Nie zmieniaj `.env.prod` ani plików compose na serwerze
produkcyjnym, dopóki nie jesteś gotów wdrożyć** (restart starego backendu z nowym `.env.prod` nie jest przewidziany); przygotuj
kopię `.env.prod.new` obok.

### 4.A Zmienne powłoki (jedna definicja na cały dokument)

Wklej na początku **każdej** sesji SSH. `CC` i `B` są używane w sekcjach 4.4, 5, 6, 7 i 8; nigdzie indziej nie są redefiniowane.

```bash
cd /opt/contact-center
# Wywołanie compose. --env-file jest OBOWIĄZKOWE: docker-compose.prod.yml interpoluje ${DB_USERNAME}, ${DB_PASSWORD},
# ${REDIS_PASSWORD}, ${RABBITMQ_*}, ${MINIO_*}, a szablon z DEPLOYMENT.md nie tworzy pliku `.env`. Bez źródła zmiennych
# `up` odtworzyłby postgres/redis/minio z PUSTYMI hasłami (i mógłby zniszczyć dane).
CC="docker compose --env-file .env.prod -f docker-compose.yml -f docker-compose.prod.yml"
B=/backups/java25-$(date +%Y%m%d)      # katalog backupu okna (poza wolumenami Dockera i poza /opt/contact-center)
DBU=$(grep '^DB_USERNAME=' .env.prod | tail -n 1 | cut -d= -f2-)   # rola bazodanowa z .env.prod (nie wypisuj hasła)
REL=<SHA-wydania-z-nagłówka>           # ten sam SHA we wszystkich krokach
# OLD_SHA (SHA kodu działającego prod) ustawiasz w 4.4; w nowej sesji (np. rollback) wpisz wartość zapisaną w 4.0
```

Sprawdzenie przed **pierwszym** użyciem `$CC` (i po każdej podmianie `.env.prod`). Polecenie nie wypisuje wartości
(`--quiet`; **nigdy** `$CC config` bez `--quiet`: wydrukuje wszystkie sekrety):

```bash
$CC config --quiet 2>&1 | grep -i 'is not set' ; echo "grep exit=$? (1 = brak ostrzeżeń = OK)"
```

Każde ostrzeżenie `The "X" variable is not set` = **stop**: zmienna nie ma źródła, nie rób żadnego `up`. Ograniczenia tego
testu: zmienne z wartością domyślną w pliku bazowym (`${MINIO_ACCESS_KEY:-minioadmin}` w `minio-init` w `docker-compose.yml`)
nie dają ostrzeżenia, tylko po cichu spadają na `minioadmin`, dlatego `MINIO_*` sprawdza też skrypt "Weryfikacja przed startem"
z `DEPLOYMENT.md` sekcja 8. Parser `--env-file` (interpolacja) różni się od `env_file:` kontenera w obsłudze cudzysłowów i `$`;
wartości z takimi znakami sprawdź w próbie generalnej. Jeśli dziś prod uruchamiasz inaczej (np. istnieje `.env` w katalogu),
ustal, **które wartości** compose dziś interpoluje: `$CC up -d --dry-run` (bez nazw usług) pokazuje, które kontenery compose
uznałby za zmienione ("Recreate"); dla działającej infrastruktury oczekiwane jest "Running". Zachowanie `--dry-run` na tym serwerze
**niezweryfikowane**: sprawdź w próbie generalnej.

### 4.0 Stan wyjściowy i ankieta

- [ ] Zapisz wersję działającą na prod: `docker inspect cc-backend --format '{{.Image}} {{.Config.Image}} {{.Created}}'`, SHA commita
  z `git -C /opt/contact-center log -1 --format=%H` (to `OLD_SHA`: potrzebny do rollbacku kodu), wynik `SELECT max(version::int), count(*) FILTER (WHERE NOT success)
  FROM flyway_schema_history WHERE version ~ '^[0-9]+$';` (oczekiwane: 154 i 0; inaczej plan trzeba skorygować). Sprawdź też, że
  prod ma już podpis HMAC kopert (`WEBSOCKET_HMAC_SECRET` ustawiona w działającym kontenerze, wynik poniżej): `WebSocketChannelSigner`
  i koperty z HMAC trafiły do repozytorium 2026-11-28 (commit 690a48b4). **Jeśli prod jest starszy, cała sekcja 2 i
  `WEBSOCKET_HMAC_ACCEPT_UNSIGNED` wymagają innego traktowania** (zapisz wniosek tutaj: `____________`).
- [ ] Sprawdź, czy prod ma już własne klucze (determinuje krok okna "Czyszczenie sekretów"): wynik dla każdej zmiennej
  to tylko "ustawiona / brak", bez wypisywania wartości:
  `for v in APP_ENCRYPTION_SECRET EMAIL_ENCRYPTION_KEY SOCIAL_TOKEN_ENCRYPTION_KEY TELEPHONY_WEBHOOK_SECRET JWT_PRIVATE_KEY_LOCATION JWT_PRIVATE_KEY_VALUE WEBSOCKET_HMAC_SECRET; do docker exec cc-backend sh -c "[ -n \"\$$v\" ] && echo $v: ustawiona || echo $v: BRAK"; done`
  **Zapisz wynik w tabeli decyzyjnej** (bramka kroku okna "Czyszczenie sekretów"):

  | Zmienna | Wynik | Konsekwencja |
  |---|---|---|
  | `APP_ENCRYPTION_SECRET` | ustawiona / BRAK | BRAK = prod na kluczu domyślnym: czyszczenie `tenant_twilio_config`, `tenant_ai_config`, wtyczek (i voicebota) **obowiązkowe** |
  | `EMAIL_ENCRYPTION_KEY` | ustawiona / BRAK | BRAK = czyszczenie haseł e-mail (`tenant.config`) obowiązkowe |
  | `SOCIAL_TOKEN_ENCRYPTION_KEY` | ustawiona / BRAK | BRAK = czyszczenie tokenów social obowiązkowe; ustawiona, ale nie 64 znaki hex: policz skrót z kontenera (`DEPLOYMENT.md` sekcja 8) |

  Prod zbudowany według starego szablonu `.env.prod` (bez zmiennych EMAIL/SOCIAL) jest właśnie na kluczach domyślnych:
  to ścieżka **prawdopodobna**, nie wyjątek. Jeśli któraś zmienna jest BRAK, **już teraz** (na schemacie V154) zapisz dane
  niesekretne i przygotuj wartości z konsol dostawców, wg `DEPLOYMENT.md` sekcja 8 krok 1 odpowiedniej procedury, **z
  pominięciem** zapytań o obiekty, których na V154 nie ma (`tenant_voicebot_config`, kolumny `app_secret_encrypted` /
  `verify_token_encrypted` w `social_integration`). Zapisz wyniki poza serwerem.
- [ ] **Rola bazodanowa aplikacji** (dotyczy trigera V158, backupu i czyszczenia sekretów). Uruchom jako rola aplikacyjna:
  `docker exec cc-postgres psql -U "$(grep '^DB_USERNAME=' .env.prod | cut -d= -f2-)" -d contact_center -Atc "SELECT rolname, rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user;"`
  i zapisz wynik. Szablon `.env.prod` ma `DB_USERNAME=ccapp` = `POSTGRES_USER` z prod-compose, czyli **superuser** (omija RLS):
  wtedy kolumna "nie zweryfikowano uprawnień roli do V158" w sekcji 10 odpada, a `pg_dump` ma pełne dane mimo FORCE RLS.
  Dla roli nie-superuser: sekcja 3, wiersz V158 (sieroty PII bez kontekstu tenanta) i P5.
- [ ] `grep -E '^(SPRING_|MANAGEMENT_|SERVER_)' .env.prod`: ręczne nadpisania właściwości Springa mogły zmienić nazwy w Boot 4.
  W repozytorium zmieniły się tylko: `management.prometheus.metrics.export.enabled` (dawniej `management.metrics.export.prometheus.enabled`)
  i `spring.rabbitmq.listener.simple.retry.max-attempts` → `max-retries` (teraz liczba ponowień PO pierwszej próbie).
  Nieznane nadpisania `SPRING_*` na serwerze: **niezweryfikowane**.

### 4.1 Klucze i sekrety (wygeneruj zawczasu, trzymaj poza serwerem aplikacji; nie wpisuj tu żadnych wartości)

| Zmienna / zasób | Ticket | Procedura | Pułapka |
|---|---|---|---|
| Para RSA (`JWT_PRIVATE_KEY_LOCATION`, `JWT_PUBLIC_KEY_LOCATION`) + montowanie `/opt/contact-center/secrets/jwt:/run/secrets/jwt:ro` w `docker-compose.prod.yml` | BE-385 | `DEPLOYMENT.md` sekcja 8, "Klucze podpisu JWT" | PKCS#8 (`genpkey`), właściciel pliku = UID `ccapp` w obrazie (**UID sprawdź na NOWYM obrazie**; porównaj ze starym: P3), kopia pary poza serwerem. Pierwszy start unieważni wszystkie sesje. |
| `APP_ENCRYPTION_SECRET` | BE-375 | sekcja 8, "APP_ENCRYPTION_SECRET" | **Musi być identyczny z tym, którego używa działający backend**, jeśli prod miał własny (porównaj skróty, nie wartości, patrz niżej). Prod na kluczu domyślnym (wynik 4.0 = BRAK): **krok okna "Czyszczenie sekretów" jest obowiązkowy** (Twilio, AI, voicebot, wtyczki). |
| `EMAIL_ENCRYPTION_KEY`, `SOCIAL_TOKEN_ENCRYPTION_KEY` | BE-382 | sekcja 8, "EMAIL_ENCRYPTION_KEY i SOCIAL_TOKEN_ENCRYPTION_KEY" | Jak wyżej; własny klucz social nie-hex: wylicz skrót **z działającego kontenera**. Obowiązkowe także bez e-maila i social. |
| `TELEPHONY_WEBHOOK_SECRET` | BE-386 | sekcja 8, "TELEPHONY_WEBHOOK_SECRET" | Ta sama wartość u nadawcy zdarzeń (jeśli istnieje) w tym samym oknie; przejrzyj log pod kątem `[TelephonyWebhook] Odebrano zdarzenie` z nieznanych źródeł. |
| `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_BUCKET`, `S3_PUBLIC_ENDPOINT` oraz `MINIO_*` | BE-386 | sekcja 8, "MinIO: S3_* i MINIO_*" | Jeśli `.env.prod` miał tylko `MINIO_*`, aplikacja działała na `minioadmin`: ustaw `S3_*` na dane, które MinIO faktycznie przyjmuje. |
| `WEBSOCKET_HMAC_SECRET`, `WEBSOCKET_SESSION_ENV` | BE-242/BE-249 | sekcja 8, "Kanały Redis cc:ws:*" | **Bez zmiany wartości** względem działającej wersji. Porównaj skróty. `WEBSOCKET_HMAC_ACCEPT_UNSIGNED` zostaw `false`. |
| `DB_MIGRATE_ON_START` | BE-182 | sekcja 14 "Osobny job migracji" | Przy jednej instancji domyślne `true` wystarcza, ale w oknie i tak uruchom job `migrate` osobno (czytelna granica błędu). |
| `PROMETHEUS_ENABLED`, `METRICS_SCRAPE_PORT`, `METRICS_SCRAPE_ADDRESS` | BE-183 | sekcja 31.3 | `PROMETHEUS_ENABLED` domyślnie `true`; `false` przy ustawionym porcie blokuje start. Port metryk nie publikuj. Opcjonalne. |

Porównanie klucza starego i nowego bez wypisywania wartości (powtórz dla `EMAIL_ENCRYPTION_KEY`, `SOCIAL_TOKEN_ENCRYPTION_KEY`,
`WEBSOCKET_HMAC_SECRET`; różne skróty = prod zmieni klucz, patrz krok okna "Czyszczenie sekretów"). **Nie wykonuj pliku `.env`
jako skryptu powłoki** (`. ./.env.prod.new`): wartość z `&`, `;`, `|`, `(`, `$(` lub backtickiem uruchomiłaby polecenia na
serwerze produkcyjnym. Użyj wzorca z `DEPLOYMENT.md` (`grep | tail -n 1 | cut`), tego samego parsera co skrypt weryfikacji w sekcji 8:

```bash
V=APP_ENCRYPTION_SECRET
docker exec cc-backend printenv "$V" | head -c -1 | sha256sum | cut -c1-12
grep "^$V=" .env.prod.new | tail -n 1 | cut -d= -f2- | head -c -1 | sha256sum | cut -c1-12
```

(Wartość w pliku musi być bez cudzysłowów i bez `$`; jeśli ma znaki specjalne albo cudzysłowy, parser compose `env_file`
potraktuje ją inaczej niż `grep|cut` i możesz dostać fałszywe "różne skróty" albo fałszywą zgodność: wtedy porównaj wartość
widzianą przez kontener w próbie generalnej.)

### 4.2 Konfiguracja zewnętrzna

- [ ] **Adresy webhooków bez końcowego ukośnika** (Spring 7 nie dopasowuje `/ścieżka/`): Twilio (`/api/telephony/webhook/twilio[/voice|/dtmf|/conference|/recording]`,
  `tenant_twilio_config.status_callback_url`), Meta (`/api/webhooks/{facebook,instagram,whatsapp}`), ElevenLabs, nadawca zdarzeń telefonii.
  Zweryfikowane na local demo w BE-290; produkcyjne adresy sprawdź w konsolach dostawców.
- [ ] Meta/social: od BE-299 podpis POST i `hub.verify_token` są wymagane (`SOCIAL_WEBHOOK_SIGNATURE_VALIDATION_ENABLED=true`
  domyślnie). Dla każdej aktywnej integracji ustaw app secret i verify token w panelu (V155) albo platformowe
  `WHATSAPP_APP_SECRET` / `META_WEBHOOK_VERIFY_TOKEN`, inaczej webhooki będą odrzucane po wdrożeniu.
- [ ] Twilio: walidacja podpisu per tenant wymaga zgodnego `APP_BASE_URL`; `TWILIO_SIGNATURE_VALIDATION_ENABLED` na prod
  zostaw `true`.
- [ ] Porównaj serwerowy `docker-compose.prod.yml` z sekcją 7.5 `DEPLOYMENT.md` (montowanie katalogu kluczy JWT, `minio` z `MINIO_*`).
  Plik nie jest w repozytorium, więc jego aktualność jest **niezweryfikowana**. To samo dotyczy `nginx/nginx.conf` (plik lokalny,
  nieśledzony w git: wydanie go nie zmienia, ale zrób kopię, patrz sekcja 5).
- [ ] Wtyczki: lista zainstalowanych (`tenant_plugin_installation`, wersje; **wersja JDK użyta do budowy nie jest zapisana w bazie**,
  dlatego zapisz `installed_at`, `plugin_version_id` i nazwę wersji z `plugin_version` jako stan wyjściowy). Wtyczki zbudowane na JDK 21
  działają dalej (bytecode 65 jest ładowany przez JVM 25). Dostawcom wyślij komunikat z sekcji 9 z wyprzedzeniem.
- [ ] Uprzedź użytkowników: okno serwisowe i **wymuszone ponowne logowanie wszystkich** (BE-385). Agentom w trakcie rozmowy
  nie przerwie się sesja głosowa po stronie telefonii, ale panel wymaga logowania; połączenia przychodzące w czasie okna
  trafią do ścieżki awaryjnej telefonii (Twilio zwróci błąd/awaryjny komunikat), więc okno ustaw poza godzinami pracy.
  Wyłącz też kampanie wychodzące na czas okna.
- [ ] Zamroź zmiany wtyczek i **wgrywanie nowych wersji wtyczek zbudowanych na JDK 25** do czasu uznania wdrożenia za udane
  (powód: rollback, sekcja 8).
- [ ] **Miejsce na dysku** (oszacuj przed oknem, `df -h` na partycji Dockera i na partycji `$B`): obrazy (stary + nowy backend,
  stary + nowy frontend, warstwy buildu Maven/Node) + dump bazy (`pg_dump -Fc`: rozmiar bazy / 3 do 1:1, zależnie od danych) +
  tar MinIO (rozmiar wolumenu `minio`) + **w rollbacku 8.3 (wariant B) na wolumenie Postgresa jednocześnie `contact_center_old` i `contact_center_restore`, czyli drugą pełną kopię bazy (rozmiar bazy ×2 w zapasie)** + tar ClickHouse + tar Redis + w trakcie migracji: indeks V163 na `contact` i WAL
  generowany przez V162/V163 (rzędu rozmiaru indeksu; **nie zmierzono**, zmierz w P2). Zasada: wolne miejsce na `$B` co najmniej
  rozmiar wolumenów Postgres + MinIO + ClickHouse, a na partycji Dockera zapas na dwa pełne obrazy backendu i frontendu oraz WAL.

### 4.3 Próba generalna (zdecydowanie zalecana; bez niej czasu okna i rollbacku obrazu nie da się obiecać)

Na osobnej maszynie / osobnym projekcie compose (nie na produkcyjnym Postgresie ani Redisie), **z tego samego SHA wydania
(`REL`) co okno**:

- [ ] P1. Odtwórz ostatni backup prod do świeżego Postgresa 16 (`pg_restore`, rola superuser).
- [ ] P2. Uruchom job `migrate` nowym obrazem na tej kopii, **zmierz czas** (i przyrost WAL / miejsca) i sprawdź
  `flyway_schema_history` (V155–V166 `success`). W czasie migracji nic inne nie może łączyć się z bazą: `SET LOCAL lock_timeout = '5s'`
  w V158/V162/V163 przerwie migrację przy konflikcie blokad; przed jobem na prod sprawdź `pg_stat_activity` (backend zatrzymany; ETL do
  ClickHouse działa w backendzie, więc też stoi).
- [ ] P3. Uruchom na tej samej (zmigrowanej) kopii **stary obraz** z **nowym** `.env.prod` (to konfiguracja rollbacku, 8.2):
  czy startuje, czy ignoruje nieznane zmienne i czy loguje `has a version (166) that is newer than the latest available
  migration (154)`? Rozstrzyga to, czy rollback obrazu bez restore bazy działa (sekcja 8, wariant A). Dodatkowo:
  anonimizacja klienta testowego starym obrazem (sekcja 3, V160/V162) oraz **UID użytkownika `ccapp` w obu obrazach**:
  `docker run --rm --entrypoint id cc-backend:pre-java25 ccapp` i to samo dla nowego obrazu. Przy różnych UID stary backend nie
  odczyta klucza prywatnego JWT (plik ma właściciela dobranego pod UID nowego obrazu) i nie wstanie: wtedy rollback A wymaga
  `chown` klucza na UID starego obrazu (8.2 krok 3).
- [ ] P4. Uruchom nowy obraz z docelowym `.env.prod.new` i własnymi kluczami: sprawdź komunikaty startu (sekcja 7), backfill MFA
  (`[MFA] Encrypted N of M plaintext TOTP seeds`) i **komunikat o pierwszym zapisaniu skrótu klucza** (tabela
  `jwt_signing_key_state` jest pusta, więc to NIE jest `The signing key has changed`; patrz sekcja 6, krok 8). Job `migrate` **nie sprawdza
  kluczy** (potrzebuje tylko bazy), więc błędy kluczy (BE-375/382/385/386) ujawnią się dopiero tu albo przy prawdziwym starcie.
- [ ] P5. Usuń kontakt testowy (trigger V158) **kontekstem aplikacji** (przez API jako użytkownik tenanta i osobno przez zadanie
  systemowe, jeśli rola aplikacyjna nie jest superuserem). Potem (rola superuser): `SET row_security = off; SELECT count(*) FROM contact_handover_data h WHERE NOT EXISTS (SELECT 1 FROM contact c WHERE c.tenant_id = h.tenant_id AND c.contact_id = h.contact_id);` oczekiwane **0** (sieroty PII).
- [ ] P6. Sprawdź upload wtyczki zbudowanej na JDK 25 i działanie wtyczki zbudowanej na JDK 21.
- [ ] P7. Sprawdź, że przepis rollbacku wariantu B (8.3) działa na kopii: restore do nowej bazy, `max(version) = 154`.

### 4.4 Obrazy i bufor na rollback (T-1 dzień lub tuż przed oknem, **zanim zbudujesz nowy obraz**)

Wszystko poniżej zakłada zmienne z 4.A. Obrazy starego backendu **i frontendu** taguj po ID (compose z `build:` nadpisałby
tag przy buildzie). Rollback musi cofnąć oba: stary backend z nowym bundlem Angulara (nowe tematy WS i endpointy) to znany z BE-235
efekt niezgodności (`WS_FORBIDDEN`/stale bundle).

```bash
OLD_BE=$(docker inspect cc-backend --format '{{.Image}}')
OLD_FE=$(docker inspect cc-frontend --format '{{.Image}}')
docker tag "$OLD_BE" cc-backend:pre-java25
docker tag "$OLD_FE" cc-frontend:pre-java25
docker image inspect cc-backend:pre-java25 cc-frontend:pre-java25 --format '{{.RepoTags}} {{.Id}} {{.Created}}'

# Stary plik zmiennych na wszelki wypadek (8.2): kopia z uprawnieniami 600 od pierwszej chwili
install -m 600 .env.prod .env.prod.pre-java25
OLD_SHA=$(git rev-parse HEAD); echo "OLD_SHA=$OLD_SHA"   # stan kodu działającego prod; zapisz też poza serwerem (potrzebny w rollbacku)
```

**Kod wydania: jedna ścieżka, bez sprzeczności.** Działający prod nie zależy od drzewa źródeł (obrazy są już zbudowane;
`.env.prod`, `docker-compose.prod.yml` i `nginx/nginx.conf` są plikami lokalnymi, nieśledzonymi w git, więc checkout ich nie
zmienia). Zmienia się tylko `docker-compose.yml` i źródła do builda. Dlatego checkout wydania i budowę robisz **przed oknem**,
bez `pull` na gałęzi i bez dotykania plików lokalnych:

```bash
git status -sb                                   # tylko pliki nieśledzone; zmiany w śledzonych: stop i wyjaśnij
git fetch origin
git checkout --detach "$REL"                     # konkretny SHA/tag, nie "main"
test "$(git rev-parse HEAD)" = "$(git rev-parse "$REL^{commit}")" && echo "wydanie OK: $(git rev-parse --short HEAD)"
git diff --stat "$OLD_SHA" HEAD -- docker-compose.yml   # przejrzyj: minio ${MINIO_*:-minioadmin}, minio-init
$CC build backend frontend
```

Nie wykonuj `up` w tym kroku. Do chwili okna **nie rób `up` ani `restart` infrastruktury** (nowy `docker-compose.yml` miałby
zastosowanie, np. do `minio`). Pierwsza budowa pobiera obrazy Maven/Temurin 25: sprawdź, że tagi z `Dockerfile.backend` istnieją i
że dysk ma zapas (4.2). Budowa obciąża CPU/RAM VPS: rób ją poza szczytem. Powrót kodu przy rollbacku: `git checkout --detach "$OLD_SHA"`.

---

## 5. Backup (w oknie, po zatrzymaniu backendu, przed migracją)

Backup bazy robi się **po zatrzymaniu backendu**, żeby kopia odpowiadała stanowi z chwili przełączenia. Katalog `$B` (zmienna z
4.A) leży poza wolumenami Dockera i poza `/opt/contact-center`. Backupy zawierają jawne dane osobowe, jawne ziarna TOTP (do czasu
wdrożenia) oraz hashe haseł ról (`pg_dumpall --globals-only`): katalog ma `700`, pliki `600` (kod niżej robi to jawnie), a poza
serwer kopiuj je zaszyfrowane.

Każdy blok jest jedną podpowłoką z `set -euo pipefail`: pierwszy błąd przerywa blok i wypisuje kod wyjścia. **Niezerowy kod =
backup nieważny: usuń urwany plik i nie przechodź dalej.**

```bash
# (zmienne CC, B i DBU z 4.A)
install -d -m 700 "$B"

# 1. PostgreSQL (dump + role klastra). `pg_restore --list` sprawdza tylko spis treści, nie kompletność: kluczowy jest kod wyjścia.
( set -euo pipefail; umask 077
  docker exec cc-postgres pg_dump -U "$DBU" -Fc contact_center > "$B/contact_center.dump"
  docker exec cc-postgres pg_dumpall -U "$DBU" --globals-only > "$B/globals.sql"
  test -s "$B/contact_center.dump" && test -s "$B/globals.sql"
  pg_restore --list "$B/contact_center.dump" | wc -l ) ; echo "backup-pg exit=$?"
# (jeśli pg_restore nie jest na hoście: docker exec -i cc-postgres pg_restore --list < "$B/contact_center.dump" | wc -l)

# 2. MinIO: zawsze zatrzymaj kontener na czas kopii (xl.meta, multipart i .minio.sys w działającym MinIO bywają niespójne w tar)
$CC stop minio
MV=$(docker inspect cc-minio --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Name}}{{end}}{{end}}')
( set -euo pipefail; umask 077
  docker run --rm --entrypoint tar -v "$MV":/data:ro -v "$B":/backup redis:7-alpine czf /backup/minio.tgz -C /data .
  tar tzf "$B/minio.tgz" | head -3 ) ; echo "backup-minio exit=$?"
$CC start minio

# 3. ClickHouse: DW jest wtórne wobec Postgresa, ale odbudowa z Postgresa nie była sprawdzana (sekcja 10); kopia przy zatrzymanym
#    kontenerze (backend stoi, więc ETL nie pisze)
$CC stop clickhouse
CV=$(docker inspect cc-clickhouse --format '{{range .Mounts}}{{if eq .Destination "/var/lib/clickhouse"}}{{.Name}}{{end}}{{end}}')
( set -euo pipefail; umask 077
  docker run --rm --entrypoint tar -v "$CV":/data:ro -v "$B":/backup redis:7-alpine czf /backup/clickhouse.tgz -C /data . ) ; echo "backup-ch exit=$?"
$CC start clickhouse

# 4. Konfiguracja (z sekretami: 600/700)
( set -euo pipefail; umask 077
  install -d -m 700 "$B/config"
  cp -a .env.prod docker-compose.prod.yml "$B/config/"
  cp -a nginx/nginx.conf "$B/config/nginx.conf"
  # katalog kluczy JWT nie istnieje na prod sprzed BE-385 (stary prod używał pary z repozytorium): brak = nie błąd
  if [ -d /opt/contact-center/secrets/jwt ]; then cp -a /opt/contact-center/secrets/jwt "$B/config/jwt"; fi ) ; echo "backup-config exit=$?"
```

| Zasób | Weryfikacja |
|---|---|
| PostgreSQL | `pg_restore --list ... \| wc -l` > 0, `ls -l "$B"` (rozmiar > 0), **próbne odtworzenie** w próbie generalnej (P1, P7). |
| Role klastra | `globals.sql` niepusty, zawiera role (`app_user`, ...). |
| MinIO (nagrania, EML, JAR-y wtyczek) | `tar tzf` listuje obiekty; rozmiar zbliżony do `du` wolumenu. |
| ClickHouse | plik `clickhouse.tgz` niepusty. Wolumen jest też potrzebny w wariancie B (8.3 krok 4). |
| Konfiguracja | `.env.prod`, `docker-compose.prod.yml`, `nginx/nginx.conf`, katalog kluczy JWT; kopie zaszyfrowane, poza serwerem. `nginx.conf` jest plikiem lokalnym, więc przywracasz go z tej kopii. |
| Redis (opcjonalnie) | Redis nie jest źródłem prawdy (sekcja 2), kopia służy tylko do analizy. Bez zatrzymywania Redisa: `export REDISCLI_AUTH=$(grep '^REDIS_PASSWORD=' .env.prod \| tail -n 1 \| cut -d= -f2-)`, potem `docker exec -e REDISCLI_AUTH cc-redis redis-cli BGSAVE` (`-e` bez wartości bierze zmienną z Twojej powłoki: hasło nie trafia do listy argumentów), poczekaj na `rdb_bgsave_in_progress:0` w `... redis-cli INFO persistence`, `unset REDISCLI_AUTH`; potem tar wolumenu (`redis_data`: `dump.rdb` + AOF) jak dla MinIO. Hasło idzie do kontenera redis wyłącznie przez `command: redis-server --requirepass ...` (compose), więc `REDIS_PASSWORD` **nie** istnieje w jego środowisku: samo `REDISCLI_AUTH="$REDIS_PASSWORD"` wewnątrz kontenera nie zadziała. Pominięcie tego kroku jest dopuszczalne. |

**Spójność DB ↔ MinIO.** Zadania retencji (`RetentionPurge*`) usuwają także obiekty S3. Kopię bazy i MinIO zrób w tym samym
oknie i **nie przywracaj samej bazy ze starej kopii bez MinIO z tego samego momentu**, jeśli w międzyczasie działały
zadania retencji (wiersze wskazywałyby na usunięte obiekty). Nie ma nowych domyślnych zadań usuwania w tym przeskoku:
`retention.purge.delete-messages` miało domyślnie `true` już przed PR #103 (do potwierdzenia, czy prod go nie nadpisuje).

---

## 6. Procedura w oknie (stop-all)

Zmienne: `CC`, `B`, `REL` z 4.A (sesja SSH z wklejonym blokiem). Każdy krok ma weryfikację; przy porażce przejdź do sekcji 8.

1. **Ogłoś okno, wyłącz kampanie wychodzące, zatrzymaj ruch z zewnątrz.** Zapisz nazwę działającego bundla frontendu do porównania
   w sekcji 7: `curl -s https://TWOJA_DOMENA/ | grep -o 'src="[^"]*\.js"' | head -3`. Opcjonalnie: strona serwisowa w Nginx
   (`return 503` na `/api` i `/ws`) albo `$CC stop nginx` (wtedy też frontend niedostępny).
2. **Zatrzymaj backend** (jedna instancja, albo wszystkie):
   `$CC stop backend && docker ps --filter name=cc-backend --format '{{.Names}} {{.Status}}'` (oczekiwane: brak działającego).
   Infrastruktura (postgres, redis, rabbitmq, minio, clickhouse) **zostaje uruchomiona**. Sprawdź, że nikt inny nie trzyma połączeń:
   `docker exec cc-postgres psql -U "$DBU" -d contact_center -Atc "SELECT count(*) FROM pg_stat_activity WHERE datname='contact_center' AND pid <> pg_backend_pid();"` (oczekiwane 0; inaczej `lock_timeout` w V158/V162/V163 przerwie migrację).
3. **Backup** (sekcja 5). Nie przechodź dalej bez zweryfikowanego `pg_dump`.
4. **Podmień konfigurację**: `.env.prod.new` → `.env.prod` (wszystkie klucze z 4.1; **`cp`, nie `mv`**: `install -m 600 .env.prod.new .env.prod`,
   żeby nowe klucze zostały na serwerze także jako `.env.prod.new`, a rollback 8.3 dodatkowo zachowuje kopię `.env.prod.java25`), katalog `secrets/jwt` i montowanie w
   `docker-compose.prod.yml`, `chown` klucza prywatnego na UID nowego obrazu. Sprawdź listę zmiennych skryptem z `DEPLOYMENT.md`
   sekcja 8 ("Weryfikacja przed startem") **oraz** `$CC config --quiet 2>&1 | grep -i 'is not set'` (4.A: puste = OK).
5. **Zweryfikuj wydanie** (kod i obraz zbudowane przed oknem w 4.4):
   `test "$(git rev-parse HEAD)" = "$(git rev-parse "$REL^{commit}")" && echo OK`. Brak "OK" = stop: to nie jest wydanie, które
   przećwiczono i na które patrzy ta lista migracji. Jeśli obraz nie był zbudowany wcześniej: `$CC build backend frontend`
   z tego samego SHA (nie `git pull origin main`).
6. **Migracje jobem** (schemat V155–V166; mierz czas):
   `time $CC run --rm --no-deps backend migrate; echo exit=$?`
   Oczekiwane `exit=0`. Przy niepowodzeniu **nie startuj backendu**; job jest idempotentny, po usunięciu przyczyny (np. `lock_timeout`)
   można powtórzyć. Weryfikacja:
   ```bash
   docker exec cc-postgres psql -U "$DBU" -d contact_center -Atc \
     "SELECT max(version::int), count(*) FILTER (WHERE NOT success) FROM flyway_schema_history WHERE version ~ '^[0-9]+\$';"
   ```
   (oczekiwane: `166|0`, lub wyższa wartość, jeśli wydanie jest nowsze).
7. **Czyszczenie sekretów zapisanych kluczem domyślnym** (bramka: tabela decyzyjna z 4.0; wykonaj **po migracji, przy zatrzymanym
   backendzie, po backupie i PRZED startem nowej wersji**; pomiń tylko, jeśli **wszystkie trzy** zmienne z 4.0 były "ustawiona" i
   prod nie zmienia żadnego klucza, czyli skróty z 4.1 są takie same jak dotychczasowe).

   > **UWAGA, operacja destrukcyjna.** Blok `APP_ENCRYPTION_SECRET` wykonuje `DELETE FROM tenant_twilio_config; DELETE FROM
   > tenant_ai_config;` **bez WHERE: usuwa konfiguracje WSZYSTKICH tenantów** (Twilio, AI), wyłącza wtyczki z konfiguracją i
   > voicebota. Blok e-mail usuwa hasła IMAP/SMTP, blok social usuwa tokeny i wyłącza integracje. Po tym kroku funkcje tych
   > integracji nie działają, dopóki każdy tenant nie wpisze konfiguracji od nowa (wartości z konsol Twilio, ElevenLabs, dostawcy AI,
   > Meta i z konfiguracji wtyczek musisz mieć **spisane z góry**, patrz 4.0). Tego kroku nie da się cofnąć inaczej niż przez restore.

   Procedura: SQL **bierzesz z `DEPLOYMENT.md` sekcja 8, krok 3** odpowiedniej procedury (nie kopiuj go tutaj: źródłem prawdy jest
   tamten plik), tylko dla klucza/kluczy, które w 4.0 miały wynik BRAK **albo których skrót z 4.1 jest inny niż dotychczasowy** (zmiana własnego klucza A na własny B
   też czyni zapisane dane nieczytelnymi):
   * `APP_ENCRYPTION_SECRET` BRAK → "APP_ENCRYPTION_SECRET", sekcja "Instalacja, która działała na kluczu domyślnym", krok 3;
   * `EMAIL_ENCRYPTION_KEY` BRAK → "EMAIL_ENCRYPTION_KEY i SOCIAL_TOKEN_ENCRYPTION_KEY", krok 3, blok "Tylko gdy zmieniasz `EMAIL_ENCRYPTION_KEY`";
   * `SOCIAL_TOKEN_ENCRYPTION_KEY` BRAK → ten sam krok 3, blok "Tylko gdy zmieniasz `SOCIAL_TOKEN_ENCRYPTION_KEY`".

   Wykonanie (rola superuser lub `BYPASSRLS`, patrz 4.0; bloki zawierają `SET row_security = off`; bez niego rola bez tych uprawnień po
   cichu zmieniłaby 0 wierszy):
   ```bash
   # wklej wybrane bloki SQL do pliku (600), uruchom z zatrzymaniem na pierwszym błędzie
   ( umask 077; $EDITOR "$B/cleanup-secrets.sql" )
   docker exec -i cc-postgres psql -U "$DBU" -d contact_center -v ON_ERROR_STOP=1 < "$B/cleanup-secrets.sql"; echo "cleanup exit=$?"
   ```
   Weryfikacja (rola superuser; oczekiwane `0` dla każdej wyczyszczonej tabeli):
   `docker exec cc-postgres psql -U "$DBU" -d contact_center -Atc "SET row_security = off; SELECT (SELECT count(*) FROM tenant_twilio_config), (SELECT count(*) FROM tenant_ai_config);"`.
   Backupy z kroku 3 nadal zawierają te sekrety w postaci odszyfrowywalnej kluczem domyślnym: wymień je u dostawców
   (`DEPLOYMENT.md` sekcja 8).
8. **Start backendu** (nowy obraz; przy `DB_MIGRATE_ON_START=true` migracje i tak są już wykonane):
   `$CC up -d --no-deps backend && docker logs -f --tail=200 cc-backend`
   Czekaj na `Started ContactCenterApplication`. Spodziewane wpisy (jednorazowe, **dokładne brzmienie z kodu**
   `JwtKeyChangeRevocation`; tabela `jwt_signing_key_state` jest pusta, więc to pierwszy zapis skrótu, a NIE komunikat o zmianie klucza):
   `[JWT] Signing key fingerprint recorded for the first time with a key of your own: N refresh tokens revoked, users must log in again (fingerprint=...)`
   (przy N = 0: `... recorded for the first time with a key of your own (no refresh tokens to revoke, fingerprint=...)`)
   oraz `[MFA] Encrypted N of M plaintext TOTP seeds`. Komunikat `The signing key has changed: N refresh tokens revoked`
   pojawi się dopiero przy **kolejnej** zmianie klucza. **Przerwij i nie ignoruj**, jeśli backend odmawia startu
   (komunikat nazywa zmienną: klucz JWT z repozytorium, `APP_ENCRYPTION_SECRET`, `EMAIL_ENCRYPTION_KEY`, `SOCIAL_TOKEN_ENCRYPTION_KEY`,
   `TELEPHONY_WEBHOOK_SECRET`, `WEBSOCKET_HMAC_SECRET`): popraw `.env.prod` i uruchom ponownie. Pętla restartów przez
   `restart: unless-stopped` jest bezpieczna dla danych (odmowa następuje przed zapisami), ale zatrzymaj ją: `$CC stop backend`.
9. **Frontend i Nginx**: `$CC up -d --no-deps frontend nginx` (jeśli były zatrzymane lub przebudowane).
10. **Weryfikacja** (sekcja 7). Dopiero po niej odblokuj kampanie i ogłoś koniec okna.
11. **Sprzątanie po okresie obserwacji**, nie w oknie: `docker image prune` dopiero po sekcji 8 ("punkt bez powrotu").
    Obrazy `cc-backend:pre-java25` i `cc-frontend:pre-java25`, plik `.env.prod.pre-java25` oraz backup trzymaj co najmniej do końca
    okresu retencji z sekcji 8.

---

## 7. Weryfikacja po wdrożeniu

| Co | Polecenie / kryterium |
|---|---|
| Kontener i zdrowie | `$CC ps` (`cc-backend` healthy); `curl -sf https://TWOJA_DOMENA/api/actuator/health` → publicznie tylko `{"status":"UP"}`. **Ograniczenie:** `management.endpoint.health.show-components: when_authorized`, więc komponentów db/redis/rabbit **nie widać** w publicznej odpowiedzi. Komponenty sprawdź tokenem SUPER_ADMIN (`/api/actuator/health` z nagłówkiem `Authorization`) albo `docker inspect cc-backend --format '{{.State.Health.Status}}'` i `$CC ps` dla `cc-postgres`/`cc-redis`/`cc-rabbitmq`. |
| Java | `docker exec cc-backend java -version` → 25; w logu `Started ContactCenterApplication` (wiarygodniejsze niż grep po bannerze Spring Boot, który zależy od konfiguracji logów). |
| Frontend | `curl -s https://TWOJA_DOMENA/ \| grep -o 'src="[^"]*\.js"' \| head -3` zwraca **inną** nazwę bundla niż zapisana w kroku 1 okna; `index.html` nie jest cache'owany przez Nginx (`curl -sI https://TWOJA_DOMENA/ \| grep -i cache-control`); w przeglądarce twarde odświeżenie (Ctrl+F5) i logowanie. |
| Flyway | `max(version)=166`, 0 niepowodzeń (krok 6). |
| MFA zaszyfrowane (rola superuser lub `BYPASSRLS`) | `SET row_security = off; SELECT count(*) FROM app_user WHERE length(mfa_secret) <= 32;` → **0**. |
| Klucz JWT | w logu brak ostrzeżenia `The signing key is the PUBLIC key pair from the repository`; logowanie ADMIN i SUPER_ADMIN (także z MFA) działa. |
| Koperty `cc:ws:*` | gauge `ws_channel_accept_unsigned` = 0; `ws_channel_signature_rejected_total` nie rośnie; z przeglądarki: logowanie, połączenie WS, zdarzenie statusu agenta, wylogowanie zamyka sesję WS. Przy jednej instancji fan-out nie jest ćwiczony (nie ma kto odbierać): pełny test dopiero przy drugiej instancji. |
| Sesje | użytkownik zalogowany przed oknem jest wylogowany (oczekiwane). |
| Webhooki | testowe połączenie Twilio (podpis, adresy bez `/` na końcu), webhook Meta (jeśli używany). Endpoint zdarzeń telefonii **tylko test negatywny**: `curl -s -o /dev/null -w '%{http_code}\n' -X POST https://TWOJA_DOMENA/api/telephony/webhook -H 'Content-Type: application/json' -d '{"eventType":"CALL_HANGUP","callId":"cc-check","tenantId":"00000000-0000-0000-0000-000000000000"}'` → **401** (bez nagłówka `X-Webhook-Secret`; treść musi być poprawna, bo walidacja ciała `@Valid` odpowiada 400 przed sprawdzeniem sekretu). **Nie** wysyłaj testu pozytywnego z sekretem: poprawna odpowiedź to **204**, a zdarzenie jest realnie publikowane na `cc.events` dla podanego `tenantId` (popup/zdarzenie u agentów). Poprawność sekretu u nadawcy sprawdź po jego stronie albo pierwszym prawdziwym zdarzeniem. |
| MinIO | nagranie testowe zapisuje się i odtwarza przez `S3_PUBLIC_ENDPOINT`; odczyt starego nagrania. |
| RabbitMQ | kolejki bez zalegania, `cc.queue.dead-letter` pusta, brak `MessageConversionException` w logu. |
| Wtyczki | zainstalowane wersje HEALTHY (JAR sprzed migracji zbudowane na JDK 21 ładują się); porównaj z listą zapisaną w 4.2. |
| Dialer / retencja / ETL | kampania testowa; `cc.events/etl.lag` nie rośnie. LZ4 na `eclipse-temurin:25-jre-alpine`: zmierzone w BE-292, patrz niżej ("Uwaga: `/tmp` a LZ4"); ETL domyślnie w ogóle nie kompresuje zapisu do ClickHouse. |
| Metryki | `/actuator/prometheus` przez port metryk (jeśli ustawiony), alerty z `deploy/observability/`. |

**Uwaga: `/tmp` a LZ4 (BE-292, pomiar 2026-12-19; `documentation/tech/08-infrastructure.md` sekcja 8.9).** Na `eclipse-temurin:25-jre-alpine`
biblioteka `lz4-java` ładuje **natywną bibliotekę JNI** (rozpakowuje ją do `/tmp` i stamtąd ładuje); na zwykłym obrazie Alpine
(musl) nie ma więc spadku do wolniejszego `JavaSafe`. Spadek następuje wyłącznie, gdy `/tmp` nie jest wykonywalny (`noexec`) albo
rootfs jest tylko do odczytu bez zapisywalnego `/tmp`. Jeśli kontener ma `readOnlyRootFilesystem` (K8s) albo `read_only: true`
(compose), zapewnij zapisywalny **i wykonywalny** `/tmp` (np. `emptyDir` bez `noexec`; w compose `tmpfs: /tmp` bez opcji `noexec`),
lub ustaw `-Djava.io.tmpdir`. Nasz `docker-compose.prod.yml` nie ustawia takich ograniczeń, więc nic nie trzeba zmieniać. (Sekcja 8.9
powstaje w gałęzi BE-292: do czasu jej scalenia odnośnik w tym punkcie może jeszcze nie istnieć w `develop`.)

Okres obserwacji przed uznaniem wdrożenia za zakończone ("punkt bez powrotu", patrz niżej): **minimum jedna pełna doba z
nocnymi zadaniami** (retencja 01:00 UTC, archiwizacja, ETL).

---

## 8. Rollback

### 8.1 Co jest odwracalne, a co nie

| Skutek wdrożenia | Odwracalne? | Uwagi |
|---|---|---|
| Obraz backendu (Java/Boot) **i frontendu** | Tak, tagi `cc-backend:pre-java25` i `cc-frontend:pre-java25` (4.4). | Zależy od P3 (stary obraz na schemacie V166). Cofanie samego backendu zostawiłoby nowy bundle Angulara na starym API/WS: **cofaj oba**. |
| Migracje V155–V166 | **Nie** (Flyway Community nie cofa). Zostawiane (addytywne tabele i kolumny oraz podmienione funkcje o tej samej sygnaturze). | Pełny powrót stanu = restore `pg_restore` z kopii z kroku 3. |
| Refresh tokeny unieważnione przez BE-385 | **Nie** (wiersze oznaczone). | Wszyscy i tak logują się ponownie; to skutek jednorazowy. Zostaw własną parę kluczy także na starym obrazie (stara wersja czyta `JWT_PRIVATE_KEY_LOCATION`/`JWT_PUBLIC_KEY_LOCATION`; sprawdzone w `application.yml` sprzed #103: `jwt.private-key-location: ${JWT_PRIVATE_KEY_LOCATION:classpath:keys/private.pem}`), wtedy tokeny z nowej wersji nie wymagają kolejnego wylogowania. Powrót do klucza z repozytorium wylogowuje wszystkich jeszcze raz i przywraca skompromitowaną parę: nie rób tego. |
| Konfiguracje usunięte w kroku okna "Czyszczenie sekretów" (Twilio, AI, wtyczki, voicebot, hasła e-mail, tokeny social) | **Nie** przy rollbacku samego obrazu (A): zostają usunięte, tenanci wpisują je od nowa także na starym obrazie. Przy restore (B): wracają, zaszyfrowane kluczem domyślnym (jawne dla każdego z dostępem do bazy). | Wartości z konsol dostawców spisz przed oknem (4.0); zakładaj, że sekrety z backupu wymieniasz u dostawców. |
| Ziarna MFA zaszyfrowane (BE-375) | **Nie** bez restore lub resetu MFA. Stary obraz nie odczyta szyfrogramu: **użytkownicy z MFA (także SUPER_ADMIN) nie zalogują się**. | `DEPLOYMENT.md` sekcja 23 (rollback poniżej MFA): roll forward / restore / wyłączenie MFA w SQL. Wariant pośredni, **niezweryfikowany**: odtwórz tylko `app_user.mfa_secret` z kopii (pg_restore do bazy tymczasowej, `UPDATE` po `user_id`), co działa dla użytkowników, którzy nie zmieniali MFA po wdrożeniu; przećwicz w próbie generalnej. |
| Sekrety w bazie zaszyfrowane nowymi kluczami (Twilio, AI, voicebot, wtyczki, e-mail, social) | Tak tylko, gdy prod **miał już te same klucze** przed wdrożeniem. | Jeśli klucze zmieniono z domyślnych i po wdrożeniu wpisano konfiguracje ponownie, stary obraz uruchomiony ze starymi (domyślnymi) kluczami ich nie odczyta; wtedy wariant B (restore bazy). Nie ma narzędzia do przeszyfrowania. |
| Kanarek klucza (V165) i skrót klucza JWT (V166) | Zostają w bazie. | Późniejsze ponowne wdrożenie nowej wersji wymaga **tego samego** `APP_ENCRYPTION_SECRET` i tego samego klucza JWT (inaczej odmowa startu / kolejne wylogowanie). Po restore z kopii sprzed wdrożenia tabel nie ma. |
| Dane zapisane po wdrożeniu (konfiguracje voicebota `tenant_voicebot_config`, `contact_handover_data`, wiadomości, kontakty) | Nie przy restore z kopii: tracone. Przy rollbacku samego obrazu: zostają, stara wersja je ignoruje. | |
| Wtyczki zbudowane na JDK 25 wgrane po wdrożeniu | **Nie ładują się na JVM 21** (`UnsupportedClassVersionError`, bytecode 69). | Dlatego zamrożenie wgrywania nowych wersji do końca obserwacji (4.2). Wersja JDK nie jest zapisana w bazie, więc rozpoznajesz je po **czasie wgrania** (`plugin_version.uploaded_at` po końcu okna). Lista i wyłączenie przy rollbacku (rola superuser): `SET row_security = off; SELECT i.tenant_id, i.id AS installation_id, pl.display_name, v.version, v.uploaded_at, i.enabled FROM tenant_plugin_installation i JOIN plugin_version v ON v.id = i.plugin_version_id JOIN plugin pl ON pl.id = v.plugin_id WHERE v.uploaded_at >= TIMESTAMPTZ '<koniec okna>';` a potem `UPDATE tenant_plugin_installation SET enabled = false WHERE plugin_version_id IN (SELECT id FROM plugin_version WHERE uploaded_at >= TIMESTAMPTZ '<koniec okna>');`. Poprzednią wersję wtyczki (wiersz `enabled=false` z upgrade'u) włącz w panelu. |
| Wiadomości AMQP z ISO `Instant` zalegające w kolejkach | Stary obraz powinien je czytać (sekcja 2, **niezweryfikowane uruchomieniem**). | Sprawdź DLQ po rollbacku. |
| Cache Redis, klucze bezpieczeństwa, koperty `cc:ws:*` | Nie wymagają działań (sekcja 2). | Ten sam `WEBSOCKET_HMAC_SECRET`. |

### 8.2 Wariant A: rollback samego obrazu (bez restore bazy)

Kiedy: błąd aplikacji (nie danych), P3 potwierdziło, że stary obraz startuje na V166, a nikt nie polega już na nowych
danych. **Skutek:** nowy schemat zostaje, użytkownicy z MFA nie zalogują się (patrz tabela), wtyczki z JDK 25 nie działają,
konfiguracje usunięte w kroku "Czyszczenie sekretów" pozostają usunięte. Cofasz **backend i frontend razem**.

1. `$CC stop backend frontend`.
2. Plik override `docker-compose.rollback.yml` (nieśledzony, obok pozostałych plików compose; do przetestowania w P3; `!reset` jak w
   `docker-compose.prod.yml`; składnia sprawdzona `docker compose config` v5.6.0):
   ```yaml
   services:
     backend:
       image: cc-backend:pre-java25
       build: !reset null
     frontend:
       image: cc-frontend:pre-java25
       build: !reset null
   ```
3. **Zmienne: zostaw NOWY `.env.prod`** (nie przywracaj ręcznie starego i nie dopisuj kluczy JWT: to podatne na błąd). Stary obraz
   ignoruje nieznane zmienne i czyta te same `JWT_*_KEY_LOCATION` oraz te same klucze szyfrowania, które i tak muszą zgadzać
   się z danymi w bazie; potwierdza to P3 (stary obraz uruchomiony z nowym `.env.prod`). `.env.prod.pre-java25` jest awaryjny: użyj
   go tylko, jeśli P3 wykazało, że stary obraz odrzuca nowy plik (wtedy dopisz do niego `JWT_PRIVATE_KEY_LOCATION=file:/run/secrets/jwt/private.pem`
   i `JWT_PUBLIC_KEY_LOCATION=file:/run/secrets/jwt/public.pem`, żeby nie wylogowywać wszystkich drugi raz).
   **Właściciel klucza prywatnego JWT:** plik `private.pem` ma właściciela dobranego pod UID `ccapp` w NOWYM obrazie, a Alpine
   `adduser -S` nie gwarantuje tego samego UID w obu obrazach bazowych. Jeśli P3 pokazało różne UID, przed startem:
   `chown <uid-ccapp-w-starym-obrazie> /opt/contact-center/secrets/jwt/private.pem` (i przy ponownym wdrożeniu nowej wersji odwrotnie).
   Bez tego stary backend nie odczyta klucza i nie wstanie.
4. Kod: `git checkout --detach "$OLD_SHA"` (stan z 4.0). `nginx/nginx.conf` jest plikiem lokalnym, który wydanie zmienia tylko
   wtedy, gdy zmieniłeś go ręcznie: porównaj `diff nginx/nginx.conf "$B/config/nginx.conf"` i jeśli różni się, przywróć
   (`cp -a "$B/config/nginx.conf" nginx/nginx.conf`) i przeładuj `$CC exec nginx nginx -s reload`.
5. Start (compose nie buduje, obrazy są lokalne):
   ```bash
   CCR="$CC -f docker-compose.rollback.yml"
   $CCR config --quiet 2>&1 | grep -i 'is not set'     # puste = OK
   $CCR up -d --no-build --no-deps backend frontend
   ```
6. Rozwiąż MFA (roll forward, odtworzenie ziaren albo `UPDATE app_user SET mfa_enabled=false, mfa_secret=NULL ...` z sekcji 23
   `DEPLOYMENT.md`).
7. Wyłącz wtyczki wgrane po cutoverze (tabela 8.1), zweryfikuj: logowanie, WS, webhooki, nagrania, hash bundla frontendu = sprzed okna.

### 8.3 Wariant B: pełne cofnięcie (restore z kopii)

Kiedy: wariant A niemożliwy (stary obraz nie startuje na V166, sekrety wpisane ponownie nowymi kluczami) lub uszkodzenie danych.
**Skutek: tracisz wszystko zapisane po kroku 3 okna** (połączenia, kontakty, wiadomości, konfiguracje).

> **UWAGA: NIE rób `pg_restore --clean --if-exists` na działającej bazie.** `--clean` usuwa tylko obiekty z dumpa, a
> `DROP TABLE tenant` (bez CASCADE) zawodzi, bo tabele z V157/V158 (`tenant_voicebot_config`, `contact_handover_data`, FK do `tenant`)
> istnieją i od niej zależą. `pg_restore` bez `--exit-on-error` idzie wtedy dalej: `CREATE TABLE ... already exists`, `COPY` z
> duplikatami PK, baza w stanie mieszanym; zostają też tabele V155+ przy historii Flyway cofniętej do V154, więc następne wdrożenie
> padnie na `CREATE TABLE contact_handover_data` (V158 bez `IF NOT EXISTS`). Wzorzec poniżej (nowa pusta baza + podmiana nazw) jest bezpieczny
> i odwracalny aż do chwili usunięcia starej bazy. Ten sam błąd był w `DEPLOYMENT.md` 23.3 (poprawiono).

1. `$CC stop backend frontend nginx`; zatrzymaj też zapisy do bazy z innych źródeł. Brak połączeń do bazy:
   `docker exec cc-postgres psql -U "$DBU" -d postgres -Atc "SELECT count(*) FROM pg_stat_activity WHERE datname='contact_center';"` → 0.
2. **Baza** (rola superuser; `globals.sql` odtwarzaj tylko na nowym klastrze):
   ```bash
   docker exec cc-postgres createdb -U "$DBU" -T template0 contact_center_restore
   docker exec -i cc-postgres pg_restore -U "$DBU" -d contact_center_restore --exit-on-error --single-transaction < "$B/contact_center.dump"
   echo "restore exit=$?"          # musi być 0; inaczej NIE podmieniaj: DROP DATABASE contact_center_restore i zbadaj błąd
   docker exec cc-postgres psql -U "$DBU" -d contact_center_restore -Atc \
     "SELECT max(version::int), count(*) FILTER (WHERE NOT success) FROM flyway_schema_history WHERE version ~ '^[0-9]+\$';"   # oczekiwane 154|0
   # podmiana: stara (nowa-wersja) baza zostaje jako contact_center_old do końca okresu obserwacji
   docker exec cc-postgres psql -U "$DBU" -d postgres -c "ALTER DATABASE contact_center RENAME TO contact_center_old;"
   docker exec cc-postgres psql -U "$DBU" -d postgres -c "ALTER DATABASE contact_center_restore RENAME TO contact_center;"
   ```
   `RENAME` kończy się błędem przy aktywnych sesjach: to zamierzone zabezpieczenie (wróć do punktu 1). Po restore historia Flyway
   kończy się na V154 i **nie ma tabel V155+**; to dokładnie stan, który zna stary obraz.
3. **MinIO** z `minio.tgz` z tego samego momentu (spójność, sekcja 5). **Destruktywne dla bieżących obiektów** (po wdrożeniu mogły
   dojść nowe nagrania/załączniki, które znikną razem z bazą):
   ```bash
   $CC stop minio
   MV=$(docker inspect cc-minio --format '{{range .Mounts}}{{if eq .Destination "/data"}}{{.Name}}{{end}}{{end}}')
   docker run --rm --entrypoint sh -v "$MV":/data -v "$B":/backup:ro redis:7-alpine \
     -c 'find /data -mindepth 1 -delete && tar xzf /backup/minio.tgz -C /data'
   $CC start minio
   ```
4. **ClickHouse** (po restore Postgresa DW zostaje w stanie z nowej wersji, rozjechany z ETL): odtwórz wolumen z `clickhouse.tgz` tak
   samo jak MinIO (`$CC stop clickhouse`, wolumen `/var/lib/clickhouse`, `$CC start clickhouse`). Świadoma alternatywa: wyczyścić DW i
   odbudować ETL-em z Postgresa; **czy ETL w pełni odbuduje DW, nie sprawdzano** (sekcja 10), więc domyślnie przywracaj z tar.
5. **Uruchom stary obraz backendu, frontendu i nginx jak w 8.2** (override `docker-compose.rollback.yml`, `--no-build`), ale ze zmiennymi z
   **`.env.prod.pre-java25`**: odtworzona baza zawiera sekrety zaszyfrowane starymi kluczami, więc klucze szyfrowania muszą być stare.
   Parę JWT zostaw **własną**, dopisując do przywróconego pliku dwie linie ze ścieżkami (nie sekrety). **Najpierw zachowaj kopię nowego
   `.env.prod`** (nowe klucze APP_ENCRYPTION_SECRET, TELEPHONY_WEBHOOK_SECRET, JWT muszą być dokładnie te same przy ponownym wdrożeniu):
   ```bash
   install -m 600 .env.prod .env.prod.java25          # kopia nowego pliku PRZED nadpisaniem
   install -m 600 .env.prod.pre-java25 .env.prod
   printf 'JWT_PRIVATE_KEY_LOCATION=file:/run/secrets/jwt/private.pem\nJWT_PUBLIC_KEY_LOCATION=file:/run/secrets/jwt/public.pem\n' >> .env.prod
   git checkout --detach "$OLD_SHA"                   # kod ze stanu 4.0 (jak 8.2 krok 4)
   # nginx.conf: jeśli różni się od kopii z okna, przywróć (jak 8.2 krok 4)
   diff nginx/nginx.conf "$B/config/nginx.conf" >/dev/null || cp -a "$B/config/nginx.conf" nginx/nginx.conf
   CCR="$CC -f docker-compose.rollback.yml"
   $CCR config --quiet 2>&1 | grep -i 'is not set'     # puste = OK
   $CCR up -d --no-build --no-deps backend frontend nginx
   ```
   (montowanie `secrets/jwt` w `docker-compose.prod.yml` musi zostać; właściciel klucza jak w 8.2 krok 3). Nginx został zatrzymany w kroku 1,
   więc bez `nginx` w `up` serwis byłby niedostępny z zewnątrz mimo zdrowych kontenerów. Baza z kopii nie ma
   `jwt_signing_key_state`; refresh tokeny w kopii nie zależą od klucza (są wierszami w bazie), więc sesje sprzed okna mogą się odnowić,
   a access tokeny z nowej wersji wystawione własnym kluczem pozostają ważne do wygaśnięcia.
6. Redis zostaje bez zmian; jeśli chcesz zacząć od czystych kluczy bezpieczeństwa, **nie** rób `FLUSHALL` bez zgody właściciela
   (kasuje także czarną listę i liczniki prób TOTP).
7. Po stabilizacji (koniec okresu obserwacji): `DROP DATABASE contact_center_old;` dopiero po decyzji właściciela.

### 8.4 Punkt bez powrotu

Przyjmij, że po upływie doby obserwacji (sekcja 7) i po wgraniu pierwszej wtyczki zbudowanej na JDK 25 powrót do Javy 21
oznacza wariant B (utrata danych) albo roll forward. Od tej chwili usuwaj bufor rollbacku (`cc-backend:pre-java25`,
`.env.prod.pre-java25`) zgodnie z polityką retencji kopii. Backupy sprzed wdrożenia zawierają jawne ziarna TOTP i sekrety
zaszyfrowane starymi kluczami: usuń je zgodnie z retencją (a przy podejrzeniu wycieku zresetuj MFA i wymień sekrety u dostawców).

---

## 9. Komunikat dla dostawców wtyczek (do wysłania z wyprzedzeniem)

> **Wymóg: `javac` 25 przy budowie wtyczek względem nowego SDK.**
> Platforma przechodzi na Javę 25 (Spring Boot 4) **od dnia cutoveru: [DATA CUTOVERU: ____-__-__, numer wydania ____; uzupełnij przed wysłaniem]**.
> **Do tego dnia produkcja działa na Javie 21: buduj wtyczki dla wersji JDK działającej na platformie, na którą je wgrywasz.** Moduł `contact-center-plugin-sdk` jest budowany na JDK 25
> (class file major 69), więc **kompilacja wtyczki względem tego SDK wymaga `javac` 25** (`maven.compiler.release=25`).
> `javac` 21 odrzuci klasy SDK błędem „class file has wrong version 69.0, should be 65.0".
>
> - Wtyczki **już zbudowane i zainstalowane** na JDK 21 (bytecode 65) działają dalej: JVM 25 ładuje starszy bytecode.
>   Nie trzeba ich przebudowywać z powodu migracji.
> - **Nowe wersje** wtyczek buduj na JDK 25 z SDK z tego wydania. Wersja SDK w manifeście (`sdkVersion: "1.x"`) nie zmienia się:
>   API SDK jest to samo, zmienił się tylko poziom bytecode.
> - Wtyczki zbudowane na JDK 25 **nie uruchomią się na starszej platformie (JVM 21)** (`UnsupportedClassVersionError`): nie wgrywaj
>   ich przed cutoverem ani w oknie migracji (wgrywanie nowych wersji jest wtedy wstrzymane aż do końca okresu obserwacji).
>   Wymóg `javac` 25 z przewodnika obowiązuje od daty cutoveru, nie wcześniej.
> - Checksum JAR-a zależy od środowiska budowy (JDK, Maven, OS): po zmianie JDK przelicz `checksumSha256` w manifeście na tym samym
>   środowisku, na którym budujesz finalny artefakt.
> - Pozostałe reguły (lista zabronionych API, skan bytecode ASM) bez zmian; skaner potwierdzono testem na klasach bytecode 69.
>
> Przewodnik: `documentation/plugin/plugin-development-guide.md` (sekcja 2) i `documentation/tech/10-plugin-development.md`.

Przykładowe wtyczki w `examples/plugins/*` mają `maven.compiler.release=25`; ich README opisuje ten sam wymóg.
Przewodnik `documentation/plugin/plugin-development-guide.md` (sekcja 2) mówi to samo i wprost podaje, że JDK 25 obowiązuje od cutoveru;
nie scalaj tej zmiany przewodnika do publikowanej dokumentacji dla dostawców wcześniej niż komunikat z tej sekcji.

---

## 10. Czego nie zweryfikowano

- **Wersja produkcji** (założone: przed PR #103, V154, już z HMAC kopert): potwierdź w kroku 4.0.
- **Rolling deploy na prawdziwych dwóch instancjach** (stara + nowa): nie wykonano; wnioski o kopertach pochodzą z kodu i z testów
  na plikach wzorcowych zapisanych starą wersją. Z tego samego powodu: nie uruchamiano starego obrazu na schemacie V166 (P3; wniosek
  z konfiguracji Flyway opisany w sekcji 3), ani odczytu kolejki AMQP z ISO `Instant` przez starą wersję, ani anonimizacji RODO
  starym kodem na nowej funkcji `anonymize_customer`.
- **Czas migracji i okna, przyrost WAL i miejsca** (V162, V163 na dużych tabelach): do zmierzenia w próbie generalnej.
- **Uprawnienia własnej roli bazodanowej** produkcji: z szablonu `.env.prod` to superuser (odpada), ale rzeczywistą rolę potwierdza
  krok 4.0; dla roli nie-superuser zachowanie triggera V158 bez kontekstu tenanta (sieroty PII) sprawdza P5.
- **Ręczne nadpisania `SPRING_*` / `MANAGEMENT_*`** w `.env.prod` na serwerze, aktualność `docker-compose.prod.yml` i `nginx/nginx.conf` na serwerze.
- **Składnia `build: !reset null`** sprawdzona tylko lokalnie (`docker compose config`, v5.6.0), nie na serwerze produkcyjnym; powrót
  odtworzonych ziaren MFA (wariant pośredni 8.1); zachowanie `$CC up --dry-run` (4.A) i działanie `--env-file` na tym serwerze.
- **Nazwy wolumenów Docker** pobierane są z `docker inspect` (nie zgadywane), ale cała procedura backupu/restore tar nie była
  uruchamiana na serwerze; sprawdza ją P1/P7 i próbny restore. Możliwość pełnej odbudowy ClickHouse z Postgresa: niesprawdzona.
- **Pierwsza budowa obrazów Temurin 25 na serwerze** (dostępność tagów, miejsce, czas).
