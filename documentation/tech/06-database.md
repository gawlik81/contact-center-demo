# Baza danych – dokumentacja techniczna

> Dokument onboardingowy dla warstwy danych Contact Center SaaS.
> Silnik: **PostgreSQL 16** (Docker), migracje **Flyway** (`backend/src/main/resources/db/migration/`,
> obecnie **73 pliki**, `V001`…`V073`), izolacja multi-tenant przez kolumnę `tenant_id`
> + **Row Level Security (RLS)**.

---

## 1. Konwencje migracji (Flyway)

### 1.1 Lokalizacja i nazewnictwo

- Katalog: `backend/src/main/resources/db/migration/`
- Format nazwy: `V<numer>__<opis_snake_case>.sql`, np. `V069__create_custom_disposition.sql`.
- Numeracja jest **sekwencyjna i ciągła** – każda nowa migracja dostaje kolejny wolny numer
  (`V074`, `V075`, ...). Nie ma "podnumerów" (`V069_1`).
- Plik seedów developerskich (dane testowe, **nie** część łańcucha walidowanego checksumami
  w taki sam sposób co migracje produkcyjne) leży osobno: `backend/src/main/resources/db/seed/`.

### 1.2 ZŁOTA ZASADA – nigdy nie edytuj zastosowanej migracji

> **Nigdy nie edytuj pliku migracji, który już został zastosowany** (czyli ma wpis w tabeli
> `flyway_schema_history`). Flyway liczy checksum (CRC32) treści każdego pliku przy starcie
> aplikacji (`validate-on-migrate: true`) – jakakolwiek zmiana w już zastosowanym pliku
> spowoduje błąd walidacji i **zablokuje start aplikacji**.

Zamiast edytować – zawsze tworzysz **nowy plik** `V0xx__fix_something.sql`, który:
- naprawia/koryguje strukturę wprowadzoną wcześniej (np. `ALTER TABLE ... DROP CONSTRAINT`,
  `DROP POLICY` + `CREATE POLICY` na nowo),
- lub idempotentnie dogania stan (`CREATE INDEX IF NOT EXISTS`, `ADD COLUMN IF NOT EXISTS`).

Przykład z rzeczywistej historii projektu: `V070__fix_custom_disposition_rls_and_indexes.sql`
naprawia błędy wprowadzone w `V069__create_custom_disposition.sql` (błędna nazwa zmiennej RLS,
brakujący `WITH CHECK`, brak `FORCE ROW LEVEL SECURITY`) – **bez modyfikacji V069**.

### 1.3 Ustawienia Flyway per profil

Konfiguracja: `backend/app/src/main/resources/application.yml` (+ `application-dev.yml`,
`application-prod.yml`).

```yaml
spring:
  flyway:
    locations:
      - classpath:db/migration
    baseline-on-migrate: false
    validate-on-migrate: true
    encoding: UTF-8
    default-schema: public
    table: flyway_schema_history
```

| Profil | `clean-on-validation-error` | `clean-disabled` |
|---|---|---|
| `dev`  | `false` | `true` |
| `prod` | (nieustawione → domyślne `false`) | `true` |

**Krytyczne:**
- `clean-disabled: true` jest ustawione na **obu** profilach – `flyway clean` jest zablokowany,
  nie da się przypadkowo wyczyścić bazy.
- `clean-on-validation-error: false` (dev) oznacza, że błąd checksumy **nie** wyzwala
  automatycznego czyszczenia bazy – aplikacja po prostu **nie wstanie**. To jest *sygnał*
  (nie błąd do "naprawienia przez wyłączenie walidacji"), że ktoś naruszył zasadę z 1.2.
- Następujące ustawienia **nigdy nie mogą trafić na żaden profil**, a zwłaszcza prod:
  `clean-on-validation-error: true`, `clean-disabled: false`.

### 1.4 Jak naprawić błąd checksumy "ręcznie" (sytuacja wyjątkowa)

Jeśli migracja już trafiła do współdzielonej bazy (np. dev) z błędem, a poprawiony plik
`Vxxx__fix_*.sql` nie wystarcza (np. trzeba poprawić zarejestrowany checksum), operację
wykonuje się **ręcznie przez psql** na tabeli `flyway_schema_history` – tak jak
udokumentowano dla `V070` (ręczny `INSERT` z poprawnym checksumem CRC32). To wyjątek,
nie standardowa praktyka – domyślnie zawsze wystarcza nowy plik `Vxxx__fix_*.sql`.

### 1.5 Zasady migracji przy rolling deploy i wielu instancjach (BE-182)

#### Kto migruje

| Tryb | Ustawienie | Zachowanie |
|---|---|---|
| Start migruje (domyślny, local-demo) | `DB_MIGRATE_ON_START=true` | Każda instancja woła `migrate()`; blokada Flyway szereguje je. |
| Osobny job (zalecany przy > 1 instancji) | `DB_MIGRATE_ON_START=false` | Najpierw `java -jar app.jar migrate` (kod wyjścia 0 albo 1), potem instancje. Instancja tylko sprawdza schemat. |

**Job `migrate`** uruchamia wyłącznie Flyway z konfiguracją profilu (bez serwera WWW, schedulerów, listenerów
i zadań startowych). **Wymaga jawnie aktywnego profilu**: `SPRING_PROFILES_ACTIVE=prod` (albo
`--spring.profiles.active=prod`); bez niego kończy się kodem 1 i niczego nie rusza, bo domyślny profil `dev` dokłada
seed deweloperski (konta ze znanym hasłem). Obraz Dockera ustawia `prod` sam; przy `java -jar` ustaw zmienną:

```bash
SPRING_PROFILES_ACTIVE=prod java -jar app.jar migrate   # lokalnie na bazie dev: SPRING_PROFILES_ACTIVE=dev
```

Poza `migrate` i opcjami `--klucz=wartość` aplikacja nie przyjmuje argumentów: literówka (`migrat`, `--migrate`) kończy
proces kodem 1 zamiast uruchomić całą aplikację. Job potrzebuje tylko bazy: `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, opcjonalnie
`SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD`. Nie potrzebuje Redis, RabbitMQ, ClickHouse ani
sekretów aplikacji. Jest idempotentny: po błędzie (np. `lock_timeout`) można go powtórzyć.

**Instancja z `DB_MIGRATE_ON_START=false`** niczego w schemacie nie zmienia i:

* **odmawia startu**, gdy schemat jest starszy niż jej migracje (także pusta baza), gdy zmieniła się suma kontrolna,
  gdy migracja (także nowsza niż znane tej wersji) jest oznaczona jako nieudana albo gdy brakuje jej migracji z numerem niższym niż najwyższy, który zna;
* **startuje z ostrzeżeniem**, gdy schemat jest **nowszy** (wersje powyżej najwyższej znanej). To normalny stan
  starej instancji w trakcie rolling deploy i po rollbacku aplikacji. Tak samo zachowuje się tryb domyślny
  (Flyway ignoruje migracje „future”).

Wynikają z tego dwie reguły: nowa migracja ma zawsze numer wyższy od wszystkich wydanych (hotfix też) i nie
używamy migracji powtarzalnych `R__` (ich zmiana zablokowałaby restart starej instancji).

#### Połączenie i rola migracyjna

* Migracje idą **bezpośrednio do PostgreSQL**, nigdy przez pooler w trybie transaction (PgBouncer): ustaw
  `SPRING_FLYWAY_URL`.
* Rola migracyjna (`SPRING_FLYWAY_USER`) może być inna niż aplikacyjna. Musi być właścicielem obiektów schematu,
  mieć `CREATEROLE` (świeża baza, `V012`) i **`BYPASSRLS`** (tabele mają `FORCE ROW LEVEL SECURITY`; bez tego
  migracja danych po cichu zmieni 0 wierszy). Aplikacja potrzebuje wtedy tylko `SELECT` na
  `flyway_schema_history`. Dane tej roli dostaje **tylko job**, nie działająca aplikacja: trzymaj je poza
  `.env.prod` (`DEPLOYMENT.md`, sekcja 14). Podział ról na produkcji: BE-148.

#### Expand / deploy / contract

Po migracji, a przed zakończeniem wdrożenia, **stara wersja działa na nowym schemacie**. Dlatego:

1. **Expand** (wydanie N): tylko zmiany zgodne wstecz. Nowe tabele, kolumny `NULL` lub z `DEFAULT`, indeksy.
   Kod N czyta stare i nowe, pisze tak, żeby N-1 nadal rozumiało dane.
2. **Deploy**: wszystkie instancje na N. Uzupełnienie danych (backfill) partiami, powtarzalne.
3. **Contract** (najwcześniej wydanie N+1, po wycofaniu N-1 z planu rollbacku): `DROP`, `NOT NULL`, zawężenie typu,
   usunięcie starych funkcji i uprawnień.

W jednym wydaniu **nie wolno**: usuwać ani zmieniać nazwy tabeli/kolumny/funkcji używanej przez N-1, zmieniać typu
na niezgodny (Hibernate `ddl-auto: validate` wywróci restart N-1), dodawać `NOT NULL` bez `DEFAULT` ani
ograniczenia, którego zapisy N-1 nie spełniają, zmieniać znaczenia lub formatu istniejących wartości, zaostrzać
polityk RLS tak, że N-1 traci dostęp.

#### Blokady i długie migracje

* Każdy DDL na istniejącej tabeli zaczyna od `SET LOCAL lock_timeout = '10s';`: lepiej przerwać job i powtórzyć go,
  niż kolejkować ruch za blokadą `ACCESS EXCLUSIVE`. `lock_timeout` nie czyni zmiany zgodną wstecz.
* `CREATE INDEX CONCURRENTLY` wymaga `executeInTransaction=false` **oraz**
  `spring.flyway.postgresql.transactional-lock=false` (inaczej zawiesi się na blokadzie Flyway). Dziś nie używane.
* Drugi migrator czeka na blokadę Flyway: job do 600 prób co sekundę, instancje migrujące przy starcie domyślnie 50.
  Dłuższa migracja przy `DB_MIGRATE_ON_START=true` wywróci czekające instancje; to powód, by używać joba.

#### Wyjątki: wydania „stop-all, potem start”

Nie każdą zmianę da się wdrożyć krocząco. Takie wydanie musi być opisane jako wyjątek w `DEPLOYMENT.md`
(sekcja 14) wraz z procedurą: zatrzymaj wszystkie instancje, backup, job `migrate`, start. Przykład: **BE-375**
(szyfrowanie ziaren MFA) - stara wersja nie rozumie zaszyfrowanych wartości. Zmiany w danych robione przez
aplikację przy starcie (backfill MFA, kanarek klucza) wykonuje instancja, nie job; zły `APP_ENCRYPTION_SECRET`
ujawni się więc dopiero przy starcie instancji, po udanym jobie.

---

## 2. Multi-tenancy w bazie danych

Izolacja danych jest realizowana **dwuwarstwowo**:

1. **Warstwa aplikacji** – każde repozytorium rozszerza `TenantAwareRepository` i przed
   każdym zapisem wywołuje `assertSameTenant(entity.getTenantId())` (patrz `04-backend.md`).
2. **Warstwa bazy danych** – **Row Level Security (RLS)**, wprowadzona w `V012`, jako
   **druga linia obrony** (defense in depth) – nawet błąd w warstwie repozytorium nie
   spowoduje wycieku danych między tenantami.

### 2.1 Kolumna `tenant_id`

Każda tabela domenowa zawiera kolumnę `tenant_id UUID NOT NULL` (komentarz schematu z `V001`:
*"Multi-tenant: każda tabela zawiera kolumnę tenant_id UUID NOT NULL"*). Wyjątki:
- `audit_log.tenant_id` jest **nullable** – `NULL` oznacza zdarzenie globalne (np. utworzenie
  tenanta), widoczne dla wszystkich.
- Tabele referencyjne bez kontekstu tenanta (np. `cron_log`) nie mają `tenant_id`.

### 2.2 Role bazodanowe (V012)

```sql
-- Rola aplikacyjna: podlega RLS
CREATE ROLE app_user NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;

-- Rola administracyjna/migracyjna: omija RLS
CREATE ROLE admin_user NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE BYPASSRLS;
```

- `app_user` (rola DB, **nie** mylić z tabelą `app_user`!) – ma `SELECT/INSERT/UPDATE/DELETE`,
  **podlega** wszystkim politykom RLS. Tego konta używa aplikacja Spring Boot w runtime.
- `admin_user` – `BYPASSRLS = TRUE`, pełne `ALL PRIVILEGES`. Tego konta używa **Flyway**
  i operacje administracyjne/ETL cross-tenant. **Nigdy nie używaj roli `app_user` w migracjach.**

### 2.3 Ustawienie kontekstu tenanta

Aplikacja ustawia zmienną sesji/transakcji przed każdym zapytaniem:

```sql
SET LOCAL app.current_tenant_id = '<uuid tenanta>';
```

Polityki RLS odczytują tę wartość przez `current_setting('app.current_tenant_id', TRUE)::UUID`.
Funkcja pomocnicza `set_tenant_context()` (utworzona w `V023__create_set_tenant_context_function.sql`)
opakowuje to ustawienie po stronie bazy.

> **UWAGA – znana niekonsekwencja w schemacie:** część nowszych migracji (`V059`, `V064`,
> `V067`, `V068`) używa zmiennej `app.tenant_id` (bez `current_`) w politykach RLS, podczas
> gdy konwencja ustalona w `V012` i utrwalona w `V042`/`V048`/`V051`/`V070` to
> `app.current_tenant_id`. Jeśli dodajesz nową tabelę z RLS – **zawsze używaj
> `app.current_tenant_id`** (zgodnie z tym, co faktycznie ustawia aplikacja) i jeśli
> natrafisz na tabelę z `app.tenant_id`, zgłoś to jako kandydata do migracji `Vxxx__fix_*`.

### 2.4 Przykładowe polityki RLS (z `V012`)

```sql
ALTER TABLE customer ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer FORCE ROW LEVEL SECURITY;  -- nawet właściciel tabeli podlega RLS

CREATE POLICY pol_customer_select ON customer
    FOR SELECT
    USING (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);

CREATE POLICY pol_customer_insert ON customer
    FOR INSERT
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);

CREATE POLICY pol_customer_update ON customer
    FOR UPDATE
    USING      (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);
```

Wzorzec "jedna polityka `ALL`" (nowszy, prostszy, używany od `V042`):

```sql
ALTER TABLE agent_group ENABLE ROW LEVEL SECURITY;

CREATE POLICY agent_group_tenant_isolation ON agent_group
    USING (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid);
```

Tabele z RLS aktywnym (`ENABLE ROW LEVEL SECURITY`) – pełna lista wg migracji:
`customer`, `contact`, `campaign`, `queue`, `app_user`, `ivr_tree`, `audit_log`,
`email_message`, `social_message`, `social_integration` (V012), `agent_group` (V042),
`agent_break` (V048), `tenant_twilio_config` (V051), `phone_number`,
`phone_routing_rule` (V039), `tenant_ai_config` (V064), `contact_transcription` (V067),
`contact_ai_summary` (V068), `custom_disposition` (V069/V070), `disposition_set`,
`disposition_set_item` (V071), `contact_event` (V059).

### 2.5 `assertSameTenant` – konwencja aplikacyjna

Każde repozytorium dziedziczy po `TenantAwareRepository` i przed `save()`/`update()`
wywołuje `assertSameTenant(entity.getTenantId())`, które porównuje `tenant_id` encji
z `TenantContext` aktualnego żądania i rzuca wyjątek przy niezgodności – RLS jest
warstwą zapasową, ten check wyłapuje błędy *przed* zapytaniem SQL.

---

## 3. Mapa schematu per domena

> Konwencja PK: w tym projekcie klucze główne **nie** nazywają się `id` (z wyjątkiem
> nowszych tabel z `V042+`, gdzie spotyka się zarówno `id`, jak i `<encja>_id` – patrz
> tabela poniżej). Przed pisaniem `REFERENCES` zawsze zweryfikuj realną nazwę PK przez
> `\d <tabela>` w psql.

### 3.1 Tenant / User / Auth (V002, V003, V012, V018, V020, V021, V050)

| Tabela | PK | Opis |
|---|---|---|
| `tenant` | `tenant_id` (UUID) | Klienci SaaS. `status` ENUM→VARCHAR (`ACTIVE/INACTIVE/SUSPENDED`, V019). `config JSONB` – limity (`max_agents`, `max_queues`, `max_campaigns`, `recording_retention_days`, `timezone`), walidowane CHECK-ami. |
| `app_user` | `user_id` (UUID) | Użytkownicy (ADMIN/SUPERVISOR/AGENT). Nazwa `app_user`, bo `user` jest słowem zarezerwowanym PG. `role`, `status` ENUM→VARCHAR (V019). `skills JSONB` (array, GIN index) – do skill-based routingu. `mfa_secret`, `mfa_enabled`, `is_deleted` (soft delete, V018), `first_name`/`last_name` (V020), `preferred_language` (V050), `is_active` (V018, status konta vs. dostępność – patrz V021 dla statusu OFFLINE). |
| `refresh_token` | `token_id` (UUID) | Tokeny JWT refresh. `token_hash` (SHA-256 hex, UNIQUE), `expires_at`, `is_revoked`, `user_agent`, `ip_address`, `session_id` (rodzina tokenów = sesja/urządzenie, V152, nullable), `mfa_verified` (BOOLEAN NOT NULL DEFAULT FALSE, V161/DB-124: rodzina `session_id` przeszła TOTP, dziedziczona przy rotacji; istniejące wiersze FALSE celowo). |

**Kluczowe indeksy:**
- `uq_user_tenant_email` – UNIQUE `(tenant_id, email) WHERE is_deleted=FALSE` – login per tenant.
- `idx_user_tenant_status` – `(tenant_id, status) WHERE is_deleted=FALSE` – routing (agenci AVAILABLE).
- `idx_user_skills_gin` – GIN na `skills` (operator `@>`/`?|`) – skill matching.
- `uq_refresh_token_hash` – lookup po hashu przy odświeżaniu sesji.
- `idx_refresh_token_cleanup` – `(expires_at, is_revoked)` (bez predykatu `WHERE NOW()...` – nie IMMUTABLE), czyszczone przez `RefreshTokenCleanupJob` (Java `@Scheduled`, codziennie 03:30 UTC, BE-122; usuwa wygasłe i unieważnione po karencji). Funkcja SQL `cleanup_expired_refresh_tokens()` (V014) zostaje jako nieaktywny backstop – pg_cron nie jest zainstalowany.

**Enumy/statusy `app_user.status`** (po V019 jako VARCHAR + CHECK):
`ACTIVE`, `INACTIVE` (konto), `AVAILABLE`, `BUSY`, `BREAK`, `AFTER_CONTACT`, `OFFLINE` (V021).

**Role (`app_user.role`):** `ADMIN` (platforma, cross-tenant), `SUPERVISOR`, `AGENT`.

---

### 3.2 Customer (V006, V016, V017, V024, V025, V035)

| Tabela | PK | Opis |
|---|---|---|
| `customer` | `customer_id` (UUID) | Profil klienta końcowego. `phone JSONB` (array), `email JSONB` (array), `custom_fields JSONB` (object), `gdpr_consent JSONB` (`{"consent_given": bool, ...}`), `source` (`MANUAL/CSV_IMPORT/INBOUND_*/API`), `is_deleted` (soft delete – RODO anonimizacja). |

**Kluczowe indeksy (wyszukiwanie < 1s, US-09-01):**
- `idx_customer_name_trgm` – GIN trigram na `COALESCE(first_name,'')||' '||COALESCE(last_name,'')`, operator `%` (fuzzy search, wymaga `pg_trgm`).
- `idx_customer_phone_gin` / `idx_customer_email_gin` – GIN `jsonb_path_ops`, operator `@>`.
- `idx_customer_tenant_created`, `idx_customer_tenant_source`.

**Funkcja `search_customers(tenant_id, query, limit)`** – `STABLE SQL`, łączy trigram
similarity + exact match na `phone`/`email`, `ORDER BY similarity(...) DESC`. Poprawiona
w `V024__fix_search_customers_prefix_search.sql`.

**RODO:** anonimizacja przez `anonymize_customer()` (V013/V017, przebudowana w V096), eksport danych
przez `export_customer_data()` (V017, przebudowany w V095) – obie wołane z Javy przez `GdprService`
(szczegóły w sekcji 3.11), widok historii klienta `v_customer_timeline` (UNION ALL
CONTACT + EMAIL + SOCIAL, V017).

---

### 3.3 Contact – rdzeń interakcji (V007, V040, V046, V054, V056, V058, V060, V061, V063, V065→V068, V073)

| Tabela | PK | Opis |
|---|---|---|
| `contact` | `(contact_id, started_at)` | **Partycjonowana RANGE po `started_at` (miesięcznie)**. Jeden kontakt = jedna interakcja (połączenie, email, chat). Kolumna `anonymized_at` (`TIMESTAMPTZ NULL`, V162, BE-314): znacznik, że kontakt należy do podmiotu zanonimizowanego (art. 17); ustawia go wyłącznie `anonymize_customer` (pierwszy czas zostaje, dla wszystkich kontaktów podmiotu – po `customer_id` i po identyfikatorze, także tych bez czego czyścić); spóźnione zapisy nagrania, transkryptu i `sip_call_id` muszą go respektować. Bez indeksu (odczyt po PK). |
| `contact_event` | `event_id` (UUID) | Historia etapów kontaktu (V059) – `IVR/VOICEBOT/QUEUE/AGENT/ON_HOLD/CONSULTING/TRANSFER`. |
| `contact_transcription` | `transcription_id` (UUID) | Transkrypcja Whisper (V067), bez FK do `contact` (partycjonowana). |
| `contact_ai_summary` | `ai_summary_id` (UUID) | Podsumowanie AI (V068, wyodrębnione z `contact`), bez FK. |

**Kolumny `contact` (najważniejsze):**
- `tenant_id`, `customer_id` (nullable, `ON DELETE SET NULL` – anonimizacja RODO),
  `agent_id` (nullable, `ON DELETE SET NULL`), `queue_id`, `campaign_id`.
- `channel` ENUM→VARCHAR: `PHONE`, `EMAIL`, `SOCIAL_FACEBOOK`, `SOCIAL_INSTAGRAM`, `SOCIAL_WHATSAPP` (V025).
- `direction`: `INBOUND` / `OUTBOUND`.
- `status` (V025 → VARCHAR + CHECK, rozszerzany wielokrotnie – V030, V046, V056, V060, V073):
  `IVR` (V073 – w drzewie IVR, jeszcze nie w kolejce), `QUEUED`, `ASSIGNED`, `ACTIVE`, `ON_HOLD`,
  `COMPLETED`, `ABANDONED`, `ERROR`, `NOT_REACHED`, `TRANSFERRED`.
- `remote_address` (CLI/numer/email nadawcy – lookup bez JOIN).
- `queued_at` (**nullable od V073** – NULL dla statusu `IVR`), `assigned_at`, `started_at`
  (klucz partycjonowania), `ended_at`, `duration_seconds` (denormalizacja, liczona triggerem).
- `disposition_code`, `recording_url` (S3), `channel_metadata JSONB`, `notes` (V058),
  `callback_id` (V040 – link do `scheduled_callback`), `transferred_from_contact_id` (V061),
  `campaign_contact_record_id` (V063 – link do `campaign_contact`).

**Partycjonowanie:** `contact_2026_03`, `contact_2026_04`, `contact_2026_05`, `contact_default`
(fallback). Nowe partycje twórz funkcją `create_contact_partition(year, month)`.

**Kluczowe indeksy** (dziedziczone przez partycje):
- `idx_contact_customer_history` – `(tenant_id, customer_id, started_at DESC) WHERE customer_id IS NOT NULL`.
- `idx_contact_agent_history` – `(tenant_id, agent_id, started_at DESC) WHERE agent_id IS NOT NULL`.
- `idx_contact_tenant_status` – `(tenant_id, status) WHERE status IN ('QUEUED','ACTIVE','ON_HOLD')` – dashboard RT.
- `idx_contact_campaign`, `idx_contact_remote_address`, `idx_contact_channel_date`,
  `idx_contact_disposition`.
- `idx_contact_queue_date` / `idx_contact_duration` (V035, raporty kontaktów EPIC-12).

**Triggery:** `trg_contact_on_update` – auto-`updated_at` + auto-`duration_seconds`
(`EXTRACT(EPOCH FROM ended_at - started_at)`) gdy `ended_at` przechodzi z NULL na wartość.

**Pułapka indeksowa (rozwiązana):** nigdy `started_at::DATE`, `AT TIME ZONE`, `DATE_TRUNC`
w wyrażeniach indeksowych na `timestamptz` – te funkcje są `STABLE`, nie `IMMUTABLE`
(wynik zależy od `TimeZone` GUC), PostgreSQL odrzuci `CREATE INDEX`. Patrz poprawki
w `V007` i `V011`.

---

### 3.4 Campaign / Dialer / Scheduled callback (V009, V015, V027, V032–V038, V045, V047, V052–V057, V062)

| Tabela | PK | Opis |
|---|---|---|
| `campaign` | `campaign_id` (UUID) | Kampanie wychodzące. `type` (`OUTBOUND_VOICE`/`OUTBOUND_EMAIL`), `dialer_type` (`PROGRESSIVE`/`PREDICTIVE`/`MANUAL`), `status` (`DRAFT/SCHEDULED/RUNNING/PAUSED/STOPPED/COMPLETED`) – ENUM→VARCHAR V026. `schedule JSONB` (daty, godziny, dni tygodnia, timezone), `disposition_codes JSONB`, `max_attempts`, `retry_delay_minutes`, `queue_id` (FK→queue), `caller_id` (V052, E.164, fallback do `tenant_twilio_config.phone_number`), `ring_timeout` (V055), `all_agents BOOLEAN` (V062), `ended_at TIMESTAMPTZ` (V137, DB-084 – moment przejścia do `COMPLETED`/`STOPPED`, patrz „Okres archiwizacji kontaktów kampanii” niżej). |
| `campaign_contact` | `(record_id, campaign_id)` | **Partycjonowana LIST po `campaign_id`** – lista kontaktów kampanii (do 100k/kampania). `status` (`PENDING/DIALING/CONNECTED/NO_ANSWER/FAILED/COMPLETED/SKIPPED` + `ERROR`, `NOT_REACHED`, `CALLBACK`, `ASSIGNED` – rozszerzane w V034/V046/V053). `attempt_count`, `next_attempt_at`, `custom_fields JSONB`, `last_contact_id`. `dialing_agent_id` (V151) – właściciel rekordu w `DIALING` (wymóg wyłączności agenta; ważny tylko przy `DIALING`: trigger + CHECK). **Uwaga – komentarz kolumny w V151 („NULL for callback/manual dials”) jest nieaktualny** (zastosowanej migracji nie edytujemy): od BE-230 ścieżka manualna i dialer progresywny zapisują właściciela (`markAsDialingForAgent`), a `NULL` w `DIALING` mają rekordy ze ścieżki callbacku kampanijnego (`markAsDialingForCallback`, BE-237/BE-265) – ich sprząta reaper reguły callbackowej (`RELEASE_AFTER_FINISHED_CALLBACK_SQL`, stuck `PROCESSING`), a nie główna reguła reapera DIALING (wymaga właściciela). Reaper i handler rozłączenia zwalniają rekord do `NO_ANSWER`/`NOT_REACHED`/`COMPLETED` z `dialing_agent_id = NULL`. |
| `campaign_contact_archive` | – | Archiwum nie-partycjonowane (retencja kategorii `CAMPAIGN_DATA`, domyślnie 60 mies.). Wypełniane funkcją SQL `archive_completed_campaign_contacts()` (V015; od V138 z progiem per tenant) wołaną przez `CampaignArchiveJob` (04:00 UTC) – job jest **domyślnie wyłączony** flagą `retention.campaign-archive.enabled=false` (D8), więc archiwum jest puste (demo: 0 wierszy). RLS: pełna izolacja tenantów + `FORCE` (V111, DB-072); purge partiami – patrz niżej. |
| `tenant_campaign_archive_setting` | `tenant_id` (UUID, FK→`tenant` `ON DELETE CASCADE`) | Okres archiwizacji kontaktów zakończonych kampanii **per tenant** (V136, DB-084). `archive_after_days INT NOT NULL DEFAULT 180` z `CHECK` 30–730 (`chk_tcas_archive_after_days`), `updated_by` (FK→`app_user`, `ON DELETE SET NULL`), `created_at`/`updated_at`. **Brak wiersza = 180 dni** (bez backfillu). RLS po GUC `app.current_tenant_id` (`USING` + `WITH CHECK`) + `FORCE ROW LEVEL SECURITY`. |
| `scheduled_callback` | `callback_id` (UUID) | Zaplanowane oddzwonienia (US-08-05). `status` (`PENDING/PROCESSING/COMPLETED/CANCELLED` + `NOT_REACHED`, V053, + `FAILED`, V154: błąd telefonii / zawieszony `PROCESSING` bez kontaktu zresetowany przez `OrphanedDialingReaper`; bez automatycznego ponowienia). `campaign_id`/`agent_id`/`customer_id` nullable. `source`/`source_context` (V037/V038/V047 – pochodzenie: kampania, agent manual, inbound). `campaign_contact_record_id` (V054). |
| `campaign_agent` | `(campaign_id, agent_id)` | M:N kampania ↔ agent bezpośrednio (V062). |
| `campaign_agent_group` | `(campaign_id, group_id)` | M:N kampania ↔ grupa agentów (V062). |

**Partycjonowanie LIST `campaign_contact`:** tabela jest deklaratywnie partycjonowana LIST po
`campaign_id`, ale istnieje **wyłącznie partycja `campaign_contact_default`**. Aplikacja ani żadna
migracja nie tworzy partycji per kampania (brak `PARTITION OF` w kodzie; komentarz w V009 jest
nieprawdziwy, ale migracji nie edytujemy) – decyzja DB-070 (opcja A, 2026-10-07): partycjonowanie
zostaje bez zmian, nie jest dźwignią wydajności. Zakaz ręcznego `CREATE TABLE … PARTITION OF
campaign_contact`; próg do rewizji: ≥ ok. 50 mln wierszy albo więcej niż 1 partycja. Szczegóły i
skrypt progu: `TASKS-DATABASE.md` DB-070 oraz `DESIGN-message-retention-and-partitioning.md` (U13).

**RLS i purge archiwum kampanii (EPIC-30):** `campaign_contact_archive` (V111, DB-072) i
`campaign_contact` (V112, DB-073) mają polityki `FOR ALL … WITH CHECK` po GUC
`app.current_tenant_id` oraz `FORCE ROW LEVEL SECURITY`; partycja `campaign_contact_default` ma
odebrany `GRANT` dla `app_user`. Retencja archiwum (kategoria `CAMPAIGN_DATA`) działa **per tenant,
partiami**: `purge_campaign_contact_archive(p_tenant_id, p_cutoff_date, p_batch_size DEFAULT 10000)`
(V126, DB-056; aktualna definicja: V143, DB-087 – patrz niżej) usuwa najwyżej `p_batch_size`
najstarszych wierszy tenanta (wybór partii `ORDER BY archived_at` z `FOR UPDATE SKIP LOCKED`, indeks
`idx_cca_tenant_archived_at`, usuwanie po kluczu głównym) i zwraca liczbę usuniętych w tej partii; pętlę do wyniku 0 prowadzi Java
(`CampaignArchiveRetentionRepository#purgeEligible`, każda partia w osobnej transakcji, parametry
`retention.campaign-archive.purge-batch-size` / `purge-max-batches`), wywoływana z
`RetentionPurgeService` po `RetentionEvaluationJob` (01:00 UTC). Funkcja jest `SECURITY INVOKER`
i filtruje jawnie po `p_tenant_id` – pod rolą bez `BYPASSRLS` wymaga ustawionego GUC tenanta.

**Purge archiwum kontaktów – plan zapytania (EPIC-30, DB-056/DB-087: V126, V142, V143):** sygnatura
`purge_campaign_contact_archive(UUID, TIMESTAMPTZ, INT DEFAULT 10000) RETURNS INT`, `SECURITY INVOKER`,
walidacja `p_batch_size` 1..100000 (SQLSTATE `22023`), wpis w `cron_log` tylko gdy usunięto > 0 – bez zmian
od V126. Zmieniał się sposób usuwania partii:

- **V126** (DB-056) – `WITH batch AS (SELECT … LIMIT … FOR UPDATE SKIP LOCKED) DELETE … USING batch`.
  Planer wybierał **Hash Join z Seq Scan całej tabeli** archiwum (koszt O(rozmiar tabeli), nie O(partia)).
  Pomiar na scratch (600 tys. wierszy, 20 tenantów × 30 tys.): **ok. 490–720 ms** na partię 10 000;
  koszt rośnie z rozmiarem tabeli, a pętla Javy (BE-121) woła funkcję wielokrotnie.
- **V142** (DB-087) – dwa kroki w funkcji plpgsql:
  - *Krok 1:* ten sam `SELECT` partii (`tenant_id`, `archived_at < cutoff`, `ORDER BY archived_at`,
    `LIMIT p_batch_size`, `FOR UPDATE SKIP LOCKED`) zbierany przez `array_agg` do tablic równoległych
    (`record_id[]`, `campaign_id[]`). Zablokowane wiersze zostają zablokowane do końca transakcji, więc
    równoległe wywołania nadal biorą rozłączne partie.
  - *Krok 2:* `DELETE … USING unnest(tablice)` po pełnym kluczu głównym (nie po `ctid`).
  - *Atrybuty funkcji* `SET enable_hashjoin = off`, `SET enable_mergejoin = off` (wpis w `proconfig`):
    obowiązują **wyłącznie w czasie wykonania funkcji** i są przywracane przy wyjściu – sesja wywołującego
    (np. połączenie z puli) nie jest dotykana. Planer ma wtedy do wyboru tylko Nested Loop.
  - *Wynik:* Nested Loop + Index Scan `pk_campaign_contact_archive`, partia 10 000 = **ok. 80–105 ms**
    (samo `DELETE` ok. 60 ms), ok. 5–6× szybciej; koszt rośnie z rozmiarem partii, nie tabeli.
  - *Warianty odrzucone:* `USING unnest(…)` bez atrybutów (nadal Hash Join); `IN (SELECT … unnest)`
    (niestabilny – przy partii 30 000 wraca Hash Join + Seq Scan); pętla `FOR` po wierszach (wolniej);
    `ctid = ANY(…)` (dwuznaczny po partycjonowaniu – kolizje `ctid` między partycjami).
- **V143** (DB-087, poprawki po code review V142 – DB87-R2, R3, R4, R8, R9; V142 była już zastosowana,
  więc poprawki poszły w nowej migracji):
  - *Pełna tożsamość wiersza (R3):* krok 1 zbiera **trzecią tablicę `archived_at`**, a `DELETE` dostaje
    warunek `a.archived_at = b.archived_at`. Dziś PK = `(record_id, campaign_id)`, więc planer nadal używa
    Index Scan po PK (dwie kolumny indeksu + filtr). Po DB-069 (PK = `(record_id, campaign_id,
    archived_at)`, partycjonowanie po `archived_at`) predykat jest pełnym PK: `DELETE` nie skasuje nowszych
    wersji tej samej pary `(record_id, campaign_id)` i możliwy jest partition pruning. Teza V142
    „odporne na przyszłe partycjonowanie” jest prawdziwa dopiero od V143.
  - *Guard izolacji tenantów, fail-closed (R2):* `DELETE` stoi w CTE z `RETURNING a.tenant_id`; jeśli
    usunięto wiersz innego tenanta niż `p_tenant_id`, funkcja kończy się błędem SQLSTATE `23000`
    (`integrity_constraint_violation`) i **cała partia jest wycofana**. Jest to obrona w głąb: rola
    aplikacji ma `BYPASSRLS`, więc RLS (V111) nie jest tu siatką bezpieczeństwa.
    **Świadome odstępstwo od rekomendacji review:** review (DB87-R2) proponował predykat
    `AND a.tenant_id = p_tenant_id` w `WHERE`. Pomiar pokazał, że stały predykat `tenant_id` zaniża
    estymatę wierszy archiwum na tabeli bez statystyk (świeżo po bulk-insercie, przed autoanalyze,
    `rows=12`), a planer wybiera wtedy Nested Loop + Materialize + Bitmap Heap Scan po
    `idx_cca_tenant_archived_at` z Join Filter – O(n²), **ok. 7 s na partię** zamiast ok. 55 ms. Guard
    przez `RETURNING` nie wpływa na plan `DELETE`.
  - *Skorygowana teza o stabilności planu (R8):* `enable_hashjoin/mergejoin = off` tylko **wyklucza**
    Hash/Merge Join; wybór Index Scan vs Seq Scan wewnątrz Nested Loop nadal jest kosztowy. Nested Loop +
    Index Scan po PK wygrywa kosztowo dla każdej realnej relacji rozmiaru partii do tabeli (potwierdzone
    testem, także dla generic plan i wielu wywołań w sesji).
  - *Rozszerzony końcowy blok `DO` (R9):* sprawdza jedną sygnaturę 3-argumentową, `prosecdef = false`,
    typ zwracany `int4` oraz obie flagi w `proconfig`.

  *Ostrzeżenie dla kolejnych migracji tej funkcji (DB87-R4):* `CREATE OR REPLACE FUNCTION` bez klauzul
  `SET` **zeruje `proconfig`** i po cichu przywraca Hash Join + Seq Scan. Każda następna wersja musi
  zachować **oba** `SET enable_hashjoin = off` i `SET enable_mergejoin = off` (albo zmieniać funkcję przez
  `ALTER FUNCTION`). Funkcja z klauzulą `SET` nie może też zostać przekształcona w `PROCEDURE` z `COMMIT`
  wewnątrz; dokładane do niej joiny będą wykonywane bez hash/merge join.

  *Uwaga o planerze:* przy unikalnym `archived_at` w obrębie tenanta planer może wybrać
  `idx_cca_tenant_archived_at` zamiast PK; przy wspólnych znacznikach `archived_at` jednego przebiegu
  archiwizacji i aktualnych statystykach wybiera PK.

  *Testy:* klasa `Db056PurgeCampaignContactArchivePkNestedLoopMigrationTest` (17 testów, przepisana w
  ramach V143): baza „pre” = migracja tuż przed V142, baza „post” = **pełny łańcuch Flyway** (dzięki temu
  test jest też guardem na `proconfig` przy późniejszych migracjach); parytet pre/post z fingerprintem
  zbioru po każdej partii (kolejność „najstarsze pierwsze” na stałych `archived_at`); plan przez
  `auto_explain` w formacie JSON (typy węzłów, nazwa indeksu) przy ok. 200 tys. wierszy – dla wielu
  wywołań w jednej sesji, z `plan_cache_mode = force_generic_plan`, bez statystyk tabeli oraz pod rolą
  nie-superuser `app_user` z GUC tenanta (RLS V111); `SHOW enable_hashjoin/mergejoin` = `on` także po błędzie
  `22023`; test R3 na zmienionym PK (nowsza wersja pary przeżywa) i test R2 guardu (obcy tenant → `23000`,
  partia wycofana).

  *Stan na żywej bazie (sprawdzony 2026-10-22):* **V142 zastosowana** (`flyway_schema_history` wersja 142,
  `success = t`, 2026-10-22 18:31:23 UTC, `proconfig` ustawione); **V143 zastosowana 2026-10-22 19:21:32 UTC**
  (weryfikacja read-only: wersja 143 `success = t`, `proconfig` `{enable_hashjoin=off,enable_mergejoin=off}`, guard
  tenanta i `a.archived_at = b.archived_at` w treści funkcji; plan na żywej bazie niezmierzony – archiwum puste).

  *Punkt twardy dla DB-069:* po zmianie PK archiwum na `(record_id, campaign_id, archived_at)` należy
  zweryfikować `purge_campaign_contact_archive` (V143 jest na to przygotowana dzięki `archived_at`);
  przy każdej zmianie funkcji zachować `SET enable_hashjoin/enable_mergejoin = off`.

**Okres archiwizacji kontaktów kampanii per tenant (EPIC-30, DB-084/DB-085/DB-086: V136–V141):** od V138 próg
archiwizacji nie jest już zaszyty w funkcji (wcześniej 30 dni od `updated_at`), tylko jest
ustawieniem tenanta:

- **V136** – tabela `tenant_campaign_archive_setting` (opis w tabeli wyżej; domyślne 180 dni żyje w trzech
  miejscach: `DEFAULT` w DDL, `COALESCE(…, 180)` w funkcji i stała w Javie – spójność DDL ↔ funkcja
  pilnuje test migracyjny).
- **V137** – kolumna `campaign.ended_at` + trigger `trg_campaign_ended_at`
  (`BEFORE UPDATE OF status`, funkcja `fn_campaign_set_ended_at()`): przy przejściu na
  `COMPLETED`/`STOPPED` ustawia `ended_at = NOW()`, przy wyjściu ze stanu terminalnego zeruje;
  reaguje tylko na zmianę statusu (w wersji V137 wiersz wstawiony od razu jako terminalny miał
  `ended_at IS NULL` – naprawione w V140).
  Backfill istniejących terminalnych kampanii: `ended_at = updated_at` (na czas backfillu wyłączany
  jest `trg_campaign_updated_at`).
- **V138** – `archive_completed_campaign_contacts()` (`CREATE OR REPLACE`): pętla po kampaniach
  `COMPLETED`/`STOPPED` z `LEFT JOIN tenant_campaign_archive_setting` po `tenant_id` i warunkiem
  `COALESCE(c.ended_at, c.updated_at) < NOW() - make_interval(days => COALESCE(s.archive_after_days, 180))`.
  Reszta logiki bez zmian (kopia do `campaign_contact_archive` z `ON CONFLICT DO NOTHING`, `DELETE` z
  `campaign_contact`, `DROP` ewentualnej partycji, `cron_log` + `scheduled_job`); komunikat w `cron_log`
  zawiera dodatkowo minimalny/maksymalny użyty okres (dni). Join po `tenant_id` bez GUC – funkcja nadal
  jest cross-tenant (działa pod rolą z `BYPASSRLS`; patrz BE-148/DB-083).
- **V139** – korekta `scheduled_job.description` wpisu `archive_completed_campaign_contacts`
  (V133 mówił „> 30 dni”; nowa treść wskazuje okres per tenant, domyślnie 180 dni, zakres 30–730).
  Idempotentna (`REPLACE` fragmentu).
- **V140** (DB-085) – trzy zmiany:
  - *Trigger `trg_campaign_ended_at`* jest od teraz `BEFORE INSERT OR UPDATE OF status` (funkcja
    `fn_campaign_set_ended_at()`, przebudowa przez `DROP TRIGGER IF EXISTS` + `CREATE TRIGGER`). Reguły:
    `INSERT` terminalny (`COMPLETED`/`STOPPED`) z `ended_at IS NULL` → `NOW()`, jawna wartość zostaje;
    `INSERT` nieterminalny → `ended_at` zawsze `NULL` (także gdy podano jawnie); `UPDATE`
    nieterminalny → terminalny → `NOW()`, chyba że ten sam `UPDATE` jawnie ustawia inny `ended_at` niż
    poprzedni; `UPDATE` terminalny → terminalny zachowuje `ended_at`, a gdy jest `NULL` ustawia `NOW()`;
    wyjście ze stanu terminalnego → `NULL` (jawny `ended_at` w tym `UPDATE` jest ignorowany);
    `UPDATE` bez kolumny `status` w `SET` nie odpala triggera. Uchyla to ograniczenie V137 („trigger nie
    obejmuje `INSERT`” i przejścia terminal → terminal).
  - *Zegar archiwizacji* w funkcji `archive_completed_campaign_contacts()` to teraz
    `COALESCE(ended_at, updated_at, created_at)` (wiersze z `updated_at IS NULL` nie są już „nigdy
    archiwizowane”); z `SELECT` pętli usunięto nieużywane kolumny `status`, `updated_at`, `tenant_id`.
    Pozostała treść funkcji bez zmian względem V138.
  - *`tenant_campaign_archive_setting`*: trigger `trg_tenant_campaign_archive_setting_updated_at`
    (`BEFORE UPDATE`, `fn_set_updated_at()`), jawny idempotentny
    `GRANT SELECT, INSERT, UPDATE, DELETE … TO app_user` (nie zależy od `ALTER DEFAULT PRIVILEGES` roli
    migrującej) oraz komentarz o świadomym wyjątku od niezmiennika `is_deleted` (ustawienie 1:1 z tenantem,
    usunięcie wiersza = powrót do 180 dni).
- **V141** (DB-086) – nowa wersja `archive_completed_campaign_contacts()` (`CREATE OR REPLACE` na bazie
  V140) usuwająca z `campaign_contact` **wyłącznie wiersze mające w archiwum identyczną kopię**:
  - `INSERT … SELECT … FOR UPDATE … ON CONFLICT (record_id, campaign_id) DO NOTHING` – wiersze źródłowe
    są blokowane do końca transakcji funkcji (równoległy `UPDATE` czeka; dialer używa `SKIP LOCKED`).
  - `DELETE FROM campaign_contact cc USING campaign_contact_archive a` po `(record_id, campaign_id)` **oraz**
    z warunkiem równości stanu (`status`, `attempt_count`, `last_attempt_at`, `disposition_code`,
    `last_contact_id`, `updated_at` – `IS NOT DISTINCT FROM`). Zastępuje to `DELETE … WHERE campaign_id`
    oraz warunek `v_batch_count > 0 OR NOT EXISTS (…)` (który przy 0 wstawionych wierszy nie kasował nic,
    a przy dopisanym w trakcie wierszu kasował go bez kopii). Wiersz dopisany po `INSERT`, zmieniony po
    skopiowaniu albo z rozjechaną kopią zostaje w `campaign_contact`.
  - `DROP` dedykowanej partycji LIST tylko gdy w `campaign_contact` nie został żaden wiersz tej kampanii
    (dziś żadna taka partycja nie istnieje – ADR DB-070).
  - `cron_log.message` zawiera dodatkowo `Usuniete: N`; `cron_log.rows_affected` nadal = liczba rekordów
    **wstawionych** do archiwum (nie usuniętych) – Java czyta tylko to pole.
  - Sygnatura bez parametrów, `RETURNS void`, blok `EXCEPTION WHEN OTHERS … RAISE` (kontrakt DB-082 /
    `log_cron_failure`) bez zmian.

  *Skutek uboczny:* wiersz z rozjechaną kopią w `campaign_contact_archive` zostaje w `campaign_contact`
  (kampania jest przetwarzana co noc, ale dane nie giną) i **wymaga interwencji operatora** – odziedziczone
  `ON CONFLICT DO NOTHING` świadomie nie nadpisuje kopii, aby nie ruszać `archived_at` (zegara retencji
  `CAMPAIGN_DATA`).

  *Uwaga dla DB-083 (EPIC-31):* `CREATE OR REPLACE` w V140 i V141 resetuje `SECURITY DEFINER` i
  `SET search_path`; dziś funkcja jest `SECURITY INVOKER` bez `proconfig`. DB-083 musi użyć
  `ALTER FUNCTION archive_completed_campaign_contacts() … SECURITY DEFINER` na wersji z V141 (nie
  kolejnego `CREATE OR REPLACE` na starszej definicji).

**Uwaga – dwa różne „okresy”:** *okres archiwizacji* (`archive_after_days`, w **dniach**, liczony od
zakończenia kampanii; po nim kontakty przechodzą z `campaign_contact` do archiwum i znikają z UI,
statystyk i dialera) to coś innego niż *retencja `CAMPAIGN_DATA`* (w **miesiącach**, liczona od
`archived_at`, po niej wiersze archiwum są usuwane – `purge_campaign_contact_archive`). Skrócenie okresu
archiwizacji powoduje masową archiwizację przy najbliższym przebiegu joba.

**Krytyczny indeks dialera** (naprawiony w V033 po regresji z V031):
```sql
CREATE INDEX idx_campaign_contact_dialer
    ON campaign_contact (campaign_id, status, next_attempt_at)
    WHERE status IN ('PENDING', 'NO_ANSWER');  -- retry NO_ANSWER też w zasięgu dialera
```
Zapytanie dialera (`ProgressiveDialerServiceImpl`): `WHERE campaign_id=? AND status IN ('PENDING','NO_ANSWER') AND (next_attempt_at IS NULL OR next_attempt_at <= NOW()) ORDER BY created_at ASC LIMIT 1 FOR UPDATE SKIP LOCKED` (sortowanie po `created_at`, nie po `next_attempt_at`).

**Trójpoziomowe przypisanie agentów (V062, wzorzec analogiczny do `queue_agent_group` z V043):**
- `campaign.all_agents = TRUE` → dialer/panel manualny dostępny dla wszystkich agentów tenanta.
- `all_agents = FALSE` → tylko agenci z `campaign_agent` i/lub `campaign_agent_group`
  (przez `agent_group_member`). Indeksy `INCLUDE` dla efektywnego `UNION`
  (`idx_campaign_agent_group_lookup`, `idx_agent_group_member_lookup`).

**Disposition (V069–V072):**

| Tabela | PK | Opis |
|---|---|---|
| `custom_disposition` | `id` (UUID) | Własne dyspozycje per kampania **lub** kolejka (CHECK – dokładnie jedno z `campaign_id`/`queue_id`). `tone` (`positive/negative/neutral/warning`), `ordinal`, `is_active`. Unikalność `disposition_code` per zakres (partial unique indexes). |
| `disposition_set` | `id` (UUID) | Nazwane szablony zestawów dyspozycji (`UNIQUE(tenant_id, name)`). |
| `disposition_set_item` | `id` (UUID) | Elementy szablonu. Przypisanie zestawu **kopiuje** elementy do `custom_disposition` (snapshot, nie referencja). |

---

### 3.5 Queue / Routing / IVR (V008, V039, V042–V044)

| Tabela | PK | Opis |
|---|---|---|
| `queue` | `queue_id` (UUID) | Kolejki. `routing_strategy` (`ROUND_ROBIN/FIRST_AVAILABLE/SKILL_BASED`). `required_skills JSONB` (array, GIN), `sticky_agent_timeout_seconds`, `max_concurrent_contacts_per_agent`, `wait_config JSONB`, `email_address` (V029, UNIQUE per tenant, CHECK format email). |
| `queue_agent` | `(queue_id, agent_id)` | M:N agent ↔ kolejka. |
| `agent_group` | `group_id` (UUID) | Nazwane grupy agentów (`UNIQUE(tenant_id, name)`), V042. |
| `agent_group_member` | `(group_id, agent_id)` | M:N grupa ↔ agent. |
| `phone_number` | `phone_number_id` (UUID) | Numery telefonów tenanta (E.164, CHECK regex), V039. |
| `phone_routing_rule` | `rule_id` (UUID) | Harmonogram routingu numeru → IVR **albo** kolejka (CHECK – dokładnie jedno), `days_of_week INTEGER[]`, `time_start/time_end`. Trigger `check_routing_rule_collision()` – `CONSTRAINT TRIGGER DEFERRABLE` wykrywający nakładające się reguły dla tego samego numeru. |
| `ivr_tree` | `ivr_id` (UUID) | Drzewa IVR. `definition JSONB` (struktura nodes, patrz 5.3), `version INT` (auto-increment przez trigger przy zmianie `definition`), `is_active`. |
| `ivr_audio` | `audio_id` (UUID) | Pliki audio IVR (`UPLOADED`/`TTS`), `ivr_id` nullable (audio globalne tenanta). |

**Kluczowe indeksy:**
- `idx_queue_skills_gin` – GIN na `required_skills`.
- `idx_ivr_definition_gin` – GIN na całym `definition` JSONB.
- `idx_routing_rule_phone` / `idx_routing_rule_tenant` – partial `WHERE is_active`.
- `idx_agent_group_member_agent` / `_group` – obie strony relacji M:N.

**Widok `v_queue_available_agents`** (V008, przebudowany w V019 po enum→varchar) –
agenci `AVAILABLE`, `is_deleted=FALSE`, `queue.is_active=TRUE`; aplikacja dofiltrowuje
`agent_skills @> queue_required_skills` dla `SKILL_BASED`.

---

### 3.6 Email / Social (V010, V028, V029, V041)

| Tabela | PK | Opis |
|---|---|---|
| `email_message` | `message_id` (UUID) | Wiadomości email w ramach `contact` (1 contact = 1 wątek = N wiadomości). `contact_id` **nullable od V028** (np. email bez powiązanego kontaktu). `message_id_header`/`in_reply_to` (RFC 2822, deduplikacja IMAP – `UNIQUE(tenant_id, message_id_header) DEFERRABLE`). `attachments JSONB` (klucz S3 w `s3_key`), `delivery_status`. **Partycjonowana RANGE po `message_at`, miesięcznie (V101/V102, DB-067)**; pełne RLS (`FOR ALL` + `WITH CHECK` + `FORCE`, V099). |
| `email_template` | `template_id` (UUID) | Szablony odpowiedzi (`UNIQUE(tenant_id, name)`), `variables JSONB`, `category`. |
| `email_routing_rule` | `rule_id` (UUID) | Reguły routingu emaili → `queue_id`, `conditions JSONB` (lista warunków `field/operator/value`), `priority`. |
| `social_integration` | `integration_id` (UUID) | Konfiguracja kont social media per tenant (`FACEBOOK/INSTAGRAM/WHATSAPP`). `access_token_encrypted BYTEA` (AES-256-GCM, szyfrowanie aplikacyjne `SocialTokenEncryptionService`, format `IV 12B‖ciphertext+tag`). Od V155 (BE-299) także `app_secret_encrypted BYTEA` (Meta App Secret – klucz HMAC SHA-256 dla `X-Hub-Signature-256` na webhookach POST) i `verify_token_encrypted BYTEA` (token `hub.verify_token` dla GET subskrypcji); oba NULL-owalne, to samo szyfrowanie, NULL = webhook odrzucany przy włączonej walidacji; bez nowych indeksów (lookup po `(platform, page_id)` – `uq_social_integration_global_platform_page`, V092). `UNIQUE(tenant_id, platform, page_id)`. RLS DML policies dodane w V041. |
| `social_message` | `message_id` (UUID) | Wiadomości social media, `contact_id` (FK do contact), `external_message_id` – idempotentność webhooków (`UNIQUE(tenant_id, external_message_id)`). **Partycjonowana RANGE po `sent_at`, miesięcznie (V100, DB-065)**; RLS jak `email_message` (V099); brak obiektów S3. |

**Indeks EML (V150, BE-196/BE-224):** `idx_email_message_eml_contact` – `(tenant_id, contact_id, message_at) WHERE eml_s3_key IS NOT NULL`, na rodzicu partycjonowanym (propaguje się na istniejące i przyszłe partycje, `create_email_message_partition` bez zmian; potomne nazywają się `email_message_YYYY_MM_tenant_id_contact_id_message_at_idx`). Obsługuje `EmailMessageRepository.EXPIRED_EML_CONTACTS_SQL` (keyset po `contact_id`, `message_at < cutoff` sprawdzane w indeksie bez wizyty w heap) i `findTenantIdsWithEml` (pełny uporządkowany skan indeksu – PG nie ma skip scan; koszt proporcjonalny do liczby żywych kluczy EML, indeks kurczy się po `clearEmlS3Keys`). Koszt zapisu tylko dla wierszy z kluczem EML.

---

### 3.7 Konfiguracja integracji per tenant (V051, V064)

| Tabela | PK | Opis |
|---|---|---|
| `tenant_twilio_config` | `config_id` (UUID) | Jeden wiersz per tenant (`UNIQUE(tenant_id)`). Pola wrażliwe (`account_sid`, `auth_token`, `api_key_sid`, `api_key_secret`) szyfrowane AES-256-GCM przez JPA `AttributeConverter` – baza przechowuje `Base64(IV‖ciphertext)`. Plaintext: `twiml_app_sid`, `phone_number` (E.164), `status_callback_url`. |
| `tenant_ai_config` | `id` (UUID) | Konfiguracja dostawcy AI (`ANTHROPIC/OPENAI/AZURE_OPENAI`), `UNIQUE(tenant_id)`. `api_key_encrypted` – AES-256-GCM przez `EncryptedStringConverter`. Pola tylko-Azure: `azure_endpoint`, `azure_deployment_name`. `summary_prompt_template` (NULL = domyślny prompt aplikacji). |

Obie tabele: partial index `WHERE is_active`, RLS `USING (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)`.

---

### 3.8 Agent groups / breaks (V042, V048)

| Tabela | PK | Opis |
|---|---|---|
| `agent_group` / `agent_group_member` | patrz 3.5 | – |
| `agent_break` | `id` (UUID) | Przerwy agentów. `break_type` CHECK (`LUNCH/SHORT_BREAK/TRAINING/OTHER` + `MEETING` z V057), `status` CHECK (`PLANNED/ACTIVE/COMPLETED/CANCELLED`), `chk_agent_break_time: end_time > start_time`. Indeks `(tenant_id, agent_id, start_time)`. |

---

### 3.9 Audit / GDPR / ETL / Cron (V004, V013, V014, V015, V017, V036, V045)

| Tabela | PK | Opis |
|---|---|---|
| `audit_log` | `(log_id, created_at)` | **Partycjonowana RANGE po `created_at` (miesięcznie)**. `tenant_id`/`user_id` nullable (operacje globalne/systemowe). `old_value`/`new_value JSONB` (GIN). Brak retencji per tenant – partycje starsze niż horyzont platformowy (domyślnie 24 mies., `retention.platform.audit-log-months`) dropuje `PartitionReclaimJob` (BE-123, niedziela 03:00 UTC); funkcja `drop_old_audit_log_partitions()` to nieaktywny backstop. PII w `old_value`/`new_value` maskują `mask_audit_log_pii` (V098) i `AuditPiiKeys`. |
| `cron_log` | `log_id` (BIGSERIAL) | Log wykonań zadań maintenance (wpisy zapisują funkcje SQL wołane przez joby Java; pg_cron nie jest zainstalowany). |
| `scheduled_job` | `job_id` (UUID) | Rejestr zadań maintenance (V014) uzgodniony z rzeczywistymi wykonawcami w V133 (DB-076) – patrz niżej. Nic w Javie go nie czyta; `last_run_at`/`last_run_status` aktualizują wyłącznie same funkcje SQL po `job_name`: `create_next_month_partitions()`, `archive_completed_campaign_contacts()`, `cleanup_expired_refresh_tokens()` oraz 6× `rotate_*_partitions()` (te ostatnie to nieaktywne backstopy – aktualizują wiersz tylko gdy ktoś je wywoła ręcznie). Wykonawcy Java (`@Scheduled`) wiersza nie dotykają. |
| `etl_sync_state` | – | Stan synchronizacji ETL → ClickHouse (V036), rozszerzony o `campaign_contact` w V045. |
| `shedlock` | `name` (VARCHAR(64)) | **Tabela platformowa (V149, DB-090)**: blokady rozproszone ShedLock JDBC dla jobów `@Scheduled` (jeden wiersz na nazwę joba; zapewnia wykonanie na jednej instancji backendu, EPIC-33). Bez `tenant_id`, bez RLS (poza klasą TENANT w `RlsValidationService`), `REVOKE ALL FROM PUBLIC`, DML dla `app_user`. Kolumny `lock_until`/`locked_at` to `TIMESTAMP(3)` **bez strefy, zawsze UTC** – kontrakt `JdbcTemplateLockProvider.usingDbTime()` (`timezone('utc', CURRENT_TIMESTAMP)`); `TIMESTAMPTZ` przesunęłby blokady o offset strefy sesji. Wiersze nadpisuje biblioteka – nie edytować ręcznie, nie czyścić. Przy zmianie wersji ShedLock sprawdź, czy DDL się nie zmienił. |

**Funkcje GDPR (V013, V017, V095, V096):** `anonymize_customer()` (zwraca JSONB, tryb `p_dry_run`),
`export_customer_data()`, pomocnicza `fn_customer_subject_ids`, widok `v_customer_timeline` (historia
klienta: CONTACT + EMAIL + SOCIAL przez `UNION ALL`). Funkcje są wołane z Javy (`GdprService`,
BE-129) – opis ścieżek w sekcji 3.11.

**Zadania okresowe (stan po EPIC-30; pg_cron – nieaktywne, zastąpione przez Java `@Scheduled`):**
rozszerzenie `pg_cron` **nie jest zainstalowane** (obraz `postgres:16-alpine`; wywołania
`cron.schedule` w V014 są tylko w komentarzu), więc wpisy „pg_cron" z V014 nigdy nie działały.
Zadania wykonują klasy Java (czasy UTC, crony konfigurowalne przez `application.yml`); rejestr
`scheduled_job` został uzgodniony z tym stanem w V133 (DB-076):

| Zadanie (`scheduled_job.job_name` / wykonawca) | Cron (UTC) | Co robi |
|---|---|---|
| `create_next_month_partitions` → `PartitionMaintenanceJob` | codziennie 00:30 | tworzy partycje miesięczne 8 tabel (bufor 3 mies.): `contact`, `audit_log`, `plugin_invocation_log`, `contact_event`, `contact_transcription`, `contact_ai_summary`, `social_message`, `email_message` |
| `purge_campaign_contact_archive` → `RetentionEvaluationJob` → `RetentionPurgeService` | codziennie 01:00 | purge Poziomu 1 per tenant (m.in. archiwum kampanii partiami, V126) |
| *(bez wpisu)* `RecordingRetentionJob`, `PendingAttachmentSweepJob` | 02:00, 02:30 | nagrania S3; sweep porzuconych `pending/` (dry-run domyślnie) |
| `cleanup_expired_refresh_tokens` → `RefreshTokenCleanupJob` | codziennie 03:30 | czyszczenie `refresh_token` (BE-122) |
| *(bez wpisu)* `PartitionReclaimJob` | niedziela 03:00 | Poziom 2: `DROP` pustych partycji po horyzoncie retencji; `audit_log`/`plugin_invocation_log` dropowane po horyzoncie platformowym (domyślnie 24 mies., BE-123) |
| `archive_completed_campaign_contacts` → `CampaignArchiveJob` | codziennie 04:00 | archiwizacja kampanii COMPLETED/STOPPED, gdy od zakończenia (`COALESCE(ended_at, updated_at, created_at)`) minął okres archiwizacji tenanta (domyślnie 180 dni, zakres 30–730; V136–V141); **domyślnie wyłączony** (`retention.campaign-archive.enabled=false`) |
| `rotate_*_partitions` (6 wpisów) | – | **brak wykonawcy** – nieaktywny backstop SQL (`is_active=FALSE`), zastąpiony przez `PartitionMaintenanceJob` + `PartitionReclaimJob` |

Wpis `refresh_materialized_views` został usunięty (V133) razem z funkcją i widokami (V132, DB-058).
Funkcje SQL (`drop_old_*`, `rotate_*`, `cleanup_expired_refresh_tokens`) zostają jako backstop.
Pełne uzasadnienie: `DESIGN-message-retention-and-partitioning.md` (U10).

---

### 3.10 Widoki diagnostyczne i raportowe (V011, V016)

- `v_active_contacts` – aktywne kontakty (status `QUEUED/ACTIVE/ON_HOLD`).
- `v_queue_realtime_stats` – statystyki kolejek na żywo (przebudowany po V019).
- `v_rls_status` – status RLS per tabela (diagnostyka administracyjna).
- `v_index_health` – kondycja indeksów (bloat, usage – diagnostyka DBA).
- ~~`mv_campaign_stats` / `mv_agent_daily_stats`~~ – widoki materializowane **usunięte w V132**
  (DB-058): nigdy nie były odświeżane (brak pg_cron), nikt ich nie czytał, a nie mogły mieć RLS.
  Funkcja `refresh_materialized_views()` również usunięta. Statystyki kampanii liczy aplikacja
  zapytaniami do `campaign_contact`.

### 3.11 Retencja treści wiadomości, S3 i RODO (EPIC-30)

Pełny projekt, dowody i decyzje: [`DESIGN-message-retention-and-partitioning.md`](../../DESIGN-message-retention-and-partitioning.md).
Retencja ma dwa poziomy (wspólne z EPIC-29):

- **Poziom 1 – `DELETE` wierszy per tenant** (`RetentionPurgeService`, uruchamiany przez
  `RetentionEvaluationJob` 01:00 UTC). Kategoria `CONTACT_INTERACTIONS` (domyślnie 60 mies.) usuwa
  `contact`, `contact_event` oraz – przy `retention.purge.delete-messages=true` (domyślnie od
  2026-10-07, D1 = A) – wiadomości `email_message`/`social_message` usuniętych kontaktów **wraz z
  obiektami S3** załączników e-mail, a także wiadomości osierocone (`contact_id IS NULL`) starsze niż
  cutoff (indeksy częściowe V097). Kategoria `TRANSCRIPTS` (domyślnie 3 mies.) obejmuje
  `contact_transcription` **i `contact_ai_summary`**. Kategoria `CAMPAIGN_DATA` – archiwum kampanii
  (patrz 3.4). Kategoria `RECORDINGS` – nagrania S3 (`RecordingRetentionJob`, 02:00 UTC).
- **Poziom 2 – `DROP` partycji** (`PartitionReclaimJob`, niedziela 03:00 UTC): odzyskuje miejsce po
  Poziomie 1. Dla tabel per tenant (`contact`, `contact_event`, `social_message`, `email_message`,
  `contact_transcription`, `contact_ai_summary`) `DROP` jest **zablokowany, gdy partycja nie jest
  pusta** (WARN – sygnał, że Poziom 1 nie zadziałał); `DROP` nie usuwa obiektów S3, dlatego wiersze
  muszą zniknąć wcześniej. Tabele platformowe (`audit_log`, `plugin_invocation_log`) nie mają
  Poziomu 1 – partycje po horyzoncie (domyślnie 24 mies.) są dropowane niezależnie od liczby wierszy.

**Semantyka obiektów S3 (zweryfikowana w kodzie, BE-124):**

- `email-attachments/{tenantId}/pending/{uuid}/…` to **docelowe klucze załączników wysłanych
  wiadomości OUTBOUND** (uploadowanych przez agenta), a nie obiekty tymczasowe – wiadomość odwołuje
  się do klucza `pending/` w `attachments[*].s3_key` bez przenoszenia obiektu. Dlatego
  `PendingAttachmentSweepJob` (02:30 UTC; domyślnie dry-run,
  `email.attachments.pending-sweep-delete-enabled=false`) nigdy nie usuwa klucza wciąż wskazywanego
  przez jakąkolwiek wiadomość.
- Klucz załącznika w JSONB to **`s3_key`**, nie `s3_url` (komentarz kolumny poprawiony w V102).
- Kontakt e-mail ma w `contact.recording_url` klucz **pełnej kopii wiadomości w formacie EML**
  (`{tenantId}/{rrrr}/{MM}/{contactId}.eml`, treść + załączniki); należy do kategorii `RECORDINGS`
  i jest sprzątany jak nagranie (nie przez Poziom 1 wiadomości) – ryzyko osieroconych EML opisuje
  DESIGN (R6).
- Domena social (`social_message`) **nie ma obiektów S3** – tylko URL-e platformy w `attachments`.

**RODO – anonimizacja i eksport (BE-129):** obie ścieżki REST anonimizacji –
`POST /api/customers/{id}/gdpr/anonymize` i `DELETE /api/customers/{id}` – wołają **tę samą
implementację** `GdprService#anonymizeCustomer`, czyli funkcję SQL
`anonymize_customer(…, p_dry_run)` (V096, DB-062) w jednej transakcji, a po `COMMIT` best-effort
usuwają wskazane obiekty S3 (nagrania, EML, załączniki e-mail/social). Funkcja zapisuje **jeden wpis
audytu** `CUSTOMER_ANONYMIZED` atomowo z anonimizacją (Java nie publikuje własnego). Podgląd:
`GET …/gdpr/anonymize/preview` (`p_dry_run = TRUE`, bez efektów ubocznych). Eksport
(`export_customer_data`, V095) i anonimizacja korzystają z tej samej funkcji pomocniczej zbioru
podmiotu `fn_customer_subject_ids` (dopasowanie kluczem obcym **oraz** znormalizowanym
telefonem/e-mailem). Rekord „w toku" (`campaign_contact` w `DIALING`, `scheduled_callback` w
`PROCESSING`) kończy rzeczywistą anonimizację HTTP 409. Funkcje `anonymize_customer`/
`export_customer_data` nie są martwe – są wołane z Javy.
Od V162 `anonymize_customer` ustawia też `contact.anonymized_at = COALESCE(anonymized_at, now())` na każdym kontakcie
podmiotu (zamrożony zbiór CONTACT); licznik `counts.contact` nadal liczy tylko wiersze, z których usunięto dane.
Backfill V162 (pętla po tenantach z `app.current_tenant_id`, działa też bez BYPASSRLS) oznaczył kontakty po `customer_id` klientów z wpisem `CUSTOMER_ANONYMIZED` w `audit_log`, utworzone nie później niż pierwszy taki wpis; kontaktów
dopasowanych tylko po identyfikatorze nie da się odtworzyć.
Od V170 (DB-130) `anonymize_customer` w trybie rzeczywistym zaczyna od `SELECT 1 FROM customer WHERE customer_id = … AND tenant_id = … FOR NO KEY UPDATE`
(przed `fn_customer_subject_ids`, blokadą kontaktów i zebraniem wiadomości; dry-run niczego nie blokuje). Konsument zdarzeń e-mail
(`EmailContactCreator`: `email.sent` ad hoc OUTBOUND z jawnym `customerId` (DB-130) i z klientem znalezionym po adresie odbiorcy,
`email.sent` jako odpowiedź (`createOutboundContact`, klient z kontaktu przychodzącego; blokada przed zamknięciem tego kontaktu)
oraz `email.queued` z klientem znalezionym po adresie nadawcy (BE-402)) bierze na tym samym wierszu `FOR SHARE`
(`CustomerRepository#lockActiveForShare`, `is_deleted = false`) w tej samej transakcji, przed INSERT `contact` i powiązaniem
`email_message.contact_id`. Te dwa tryby kolidują, więc konsument albo kończy przed zebraniem danych przez anonimizację, albo
czeka na jej COMMIT i (READ COMMITTED przelicza wiersz) widzi `is_deleted = true` – wtedy anonimizuje wiadomość sam (BE-392) i nie tworzy kontaktu.
`FOR NO KEY UPDATE` (nie `FOR UPDATE`) świadomie: nie koliduje z `FOR KEY SHARE` brania przez FK przy INSERT/UPDATE dzieci klienta.
Poza protokołem zostają ścieżki głosowe i REST tworzące kontakt z `customer_id` (bez treści wiadomości; gorąca ścieżka rozmowy, blokada mogłaby zerwać połączenie) oraz social (kontakt bez `customer_id`); uzasadnienie w BE-402.
Kolejność blokad każdego piszącego: `customer` → `contact` → `contact_transcription` / `email_message` / `social_message`.
Blokada `FOR SHARE` konsumenta trwa do końca całej transakcji `onEmailEvent` (łącznie z budową EML i zapisem do S3), więc równoległa anonimizacja czeka tak długo; globalny timeout zapytań JPA (5 s) przerywa oczekiwanie konsumenta wyjątkiem (ponowienie RabbitMQ, zdarzenie idempotentne).

---

## 4. Diagramy ER (Mermaid)

### 4.1 Campaign + Dialer + Contact

```mermaid
erDiagram
    TENANT ||--o{ CAMPAIGN : "ma"
    TENANT ||--o{ CUSTOMER : "ma"
    CAMPAIGN ||--o{ CAMPAIGN_CONTACT : "lista kontaktow (LIST partition)"
    CAMPAIGN }o--o| QUEUE : "queue_id"
    CAMPAIGN ||--o{ CAMPAIGN_AGENT : "M:N"
    CAMPAIGN ||--o{ CAMPAIGN_AGENT_GROUP : "M:N"
    AGENT_GROUP ||--o{ CAMPAIGN_AGENT_GROUP : ""
    AGENT_GROUP ||--o{ AGENT_GROUP_MEMBER : ""
    APP_USER ||--o{ CAMPAIGN_AGENT : ""
    APP_USER ||--o{ AGENT_GROUP_MEMBER : ""
    CAMPAIGN_CONTACT }o--o| CUSTOMER : "customer_id (nullable)"
    CAMPAIGN_CONTACT ||--o| CONTACT : "last_contact_id"
    CAMPAIGN_CONTACT ||--o{ CAMPAIGN_CONTACT_ARCHIVE : "po okresie archiwizacji tenanta od COMPLETED/STOPPED (domyślnie 180 dni)"
    CONTACT }o--o| SCHEDULED_CALLBACK : "callback_id"
    SCHEDULED_CALLBACK }o--o| CAMPAIGN : ""
    SCHEDULED_CALLBACK }o--o| APP_USER : "agent_id (sticky)"
    CAMPAIGN ||--o{ CUSTOM_DISPOSITION : "scope=campaign"
    QUEUE ||--o{ CUSTOM_DISPOSITION : "scope=queue"
    DISPOSITION_SET ||--o{ DISPOSITION_SET_ITEM : "template"

    TENANT {
        uuid tenant_id PK
        varchar name
        varchar status
        jsonb config
    }
    CAMPAIGN {
        uuid campaign_id PK
        uuid tenant_id FK
        varchar type
        varchar dialer_type
        varchar status
        jsonb schedule
        uuid queue_id FK
        boolean all_agents
        varchar caller_id
    }
    CAMPAIGN_CONTACT {
        uuid record_id PK
        uuid campaign_id PK_FK
        uuid tenant_id FK
        uuid customer_id FK
        varchar status
        int attempt_count
        timestamptz next_attempt_at
    }
    SCHEDULED_CALLBACK {
        uuid callback_id PK
        uuid tenant_id FK
        uuid campaign_id FK
        uuid customer_id FK
        uuid agent_id FK
        timestamptz scheduled_at
        varchar status
    }
```

### 4.2 Customer + Contact (historia interakcji, multi-kanał)

```mermaid
erDiagram
    CUSTOMER ||--o{ CONTACT : "customer_id (SET NULL on delete)"
    CONTACT ||--o{ CONTACT_EVENT : "etapy: IVR/QUEUE/AGENT/..."
    CONTACT ||--o| CONTACT_TRANSCRIPTION : "Whisper"
    CONTACT ||--o| CONTACT_AI_SUMMARY : "AI summary"
    CONTACT ||--o{ EMAIL_MESSAGE : "channel=EMAIL"
    CONTACT ||--o{ SOCIAL_MESSAGE : "channel=SOCIAL_*"
    APP_USER ||--o{ CONTACT : "agent_id (SET NULL on delete)"
    QUEUE ||--o{ CONTACT : "queue_id"
    CAMPAIGN ||--o{ CONTACT : "campaign_id (outbound)"

    CUSTOMER {
        uuid customer_id PK
        uuid tenant_id FK
        jsonb phone
        jsonb email
        jsonb gdpr_consent
        boolean is_deleted
    }
    CONTACT {
        uuid contact_id PK_part1
        timestamptz started_at PK_part2
        uuid tenant_id FK
        uuid customer_id FK
        uuid agent_id FK
        uuid queue_id FK
        uuid campaign_id FK
        varchar channel
        varchar direction
        varchar status
        int duration_seconds
    }
    CONTACT_EVENT {
        uuid event_id PK
        uuid contact_id
        varchar stage
        timestamptz started_at
        timestamptz ended_at
        jsonb metadata
    }
```

> Uwaga: `CONTACT` jest tabelą partycjonowaną (RANGE po `started_at`), więc `CONTACT_EVENT`,
> `CONTACT_TRANSCRIPTION` i `CONTACT_AI_SUMMARY` **nie mają fizycznego FK** do `contact` –
> powiązanie `contact_id` jest logiczne (PostgreSQL nie wspiera FK do partycjonowanej tabeli
> ze strony child).

### 4.3 Queue + Routing + IVR

```mermaid
erDiagram
    TENANT ||--o{ PHONE_NUMBER : ""
    PHONE_NUMBER ||--o{ PHONE_ROUTING_RULE : "harmonogram"
    PHONE_ROUTING_RULE }o--o| IVR_TREE : "target=IVR"
    PHONE_ROUTING_RULE }o--o| QUEUE : "target=QUEUE"
    IVR_TREE ||--o{ IVR_AUDIO : "pliki audio"
    IVR_TREE }o--o| QUEUE : "QUEUE_TRANSFER node (w definition JSONB)"
    QUEUE ||--o{ QUEUE_AGENT : "M:N"
    APP_USER ||--o{ QUEUE_AGENT : ""
    QUEUE ||--o{ CUSTOM_DISPOSITION : "scope=queue"

    PHONE_NUMBER {
        uuid phone_number_id PK
        uuid tenant_id FK
        varchar number
        boolean is_active
    }
    PHONE_ROUTING_RULE {
        uuid rule_id PK
        uuid phone_number_id FK
        uuid ivr_tree_id FK
        uuid queue_id FK
        int[] days_of_week
        time time_start
        time time_end
    }
    IVR_TREE {
        uuid ivr_id PK
        uuid tenant_id FK
        varchar name
        jsonb definition
        int version
        boolean is_active
    }
    QUEUE {
        uuid queue_id PK
        uuid tenant_id FK
        varchar routing_strategy
        jsonb required_skills
    }
```

---

## 5. Wzorce projektowe w schemacie

### 5.1 Soft delete

- `customer.is_deleted`, `app_user.is_deleted`, `scheduled_callback.is_deleted` (V032),
  `phone_number.is_deleted` (V039) – `BOOLEAN NOT NULL DEFAULT FALSE`.
- Indeksy filtrujące zawsze z `WHERE is_deleted = FALSE` (partial index) – mniejszy indeks,
  szybsze zapytania na "żywych" rekordach.
- Prawdziwe (nieodwracalne) usunięcie danych osobowych klienta realizuje
  `anonymize_customer()` (RODO) – nie `DELETE`.

### 5.2 Audyt: `created_at`/`updated_at` + trigger

Wzorzec powtarzany w prawie każdej tabeli:

```sql
created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
updated_at TIMESTAMPTZ,
...
CREATE TRIGGER trg_<table>_updated_at
    BEFORE UPDATE ON <table>
    FOR EACH ROW
    EXECUTE FUNCTION fn_set_updated_at();
```

`fn_set_updated_at()` (zdefiniowana raz w `V002`) jest generyczną funkcją triggera
ustawiającą `NEW.updated_at = NOW()`.

Pełny audyt zmian (kto/co/kiedy, stan przed/po) trafia do `audit_log` (`old_value`/`new_value JSONB`)
– osobny mechanizm niż `updated_at`, używany do zdarzeń biznesowych (np. `CUSTOMER_ANONYMIZED`,
`CAMPAIGN_STARTED`), nie do każdego UPDATE.

### 5.3 Wersjonowanie

- `ivr_tree.version INT` – inkrementowane automatycznie przez `fn_ivr_version_increment()`
  **tylko gdy** `OLD.definition IS DISTINCT FROM NEW.definition` (czyli zmiana metadanych
  bez zmiany drzewa nie podnosi wersji).
- `V049__add_version_columns.sql` – dodaje kolumny optimistic-locking (`@Version` w JPA)
  do wybranych encji.

### 5.4 JSONB – kluczowe struktury

| Tabela.kolumna | Struktura | Walidacja |
|---|---|---|
| `tenant.config` | `{"max_agents": int, "max_queues": int, "max_campaigns": int, "recording_retention_days"?: int, "timezone"?: string}` | CHECK: wymagane klucze + `>= 0` |
| `app_user.skills` | `["SALES", "TECH_SUPPORT", ...]` (array) | `jsonb_typeof = 'array'` |
| `customer.phone` / `.email` | `["+48...", ...]` (array) | `jsonb_typeof = 'array'` |
| `customer.gdpr_consent` | `{"consent_given": bool, "consent_date": ts, "consent_source": str, "marketing_consent": bool, "data_processing_consent": bool}` | `jsonb_typeof = 'object'` |
| `customer.custom_fields` | dowolne pola definiowane przez supervisora | `jsonb_typeof = 'object'` |
| `campaign.schedule` | `{"start_date", "end_date", "active_hours": {"from","to"}, "active_days": [...], "timezone"}` | `jsonb_typeof = 'object'` |
| `campaign.disposition_codes` | `[{"code": "SALE", "label": "Sprzedaż"}, ...]` | – |
| `queue.required_skills` | `["SALES", "POLISH"]` | `jsonb_typeof = 'array'`, GIN index |
| `queue.wait_config` | `{"announce_wait_time": bool, "announce_interval_seconds": int}` | – |
| **`ivr_tree.definition`** | `{"nodes": [{"node_id","type": "MENU\|PLAY_AUDIO\|COLLECT_INPUT\|QUEUE_TRANSFER\|HANGUP\|VOICEBOT", "prompt", "audio_id"?, "options": [{"key","next_node_id"}], "queue_id"?, "timeout_seconds", "max_retries"}], "entry_node_id"}` | CHECK: `nodes` array + `entry_node_id` istnieje |
| `email_message.attachments` | `[{"filename","content_type","size_bytes","s3_key"}]` – klucz obiektu S3 to **`s3_key`** (nie `s3_url`; komentarz V010 jest nieaktualny, kolumna ma poprawny komentarz od V102) | `jsonb_typeof = 'array'` |
| `social_message.attachments` | `[{"type","url",...}]` – URL-e platformy; **brak obiektów S3** dla social | `jsonb_typeof = 'array'` |
| `contact.channel_metadata` | SIP Call-ID, email thread-id, social conversation_id | – |
| `contact_event.metadata` | zależne od `stage` – patrz komentarz kolumny w `V059` (np. `{"ivr_tree_id","outcome"}`, `{"queue_id","queue_name"}`, `{"agent_id","agent_name"}`, `{"target","transfer_type"}`) | – |
| `email_routing_rule.conditions` | `[{"field","operator": "CONTAINS\|REGEX\|EQUALS","value"}]` | `jsonb_typeof = 'array'` |

### 5.5 ENUM → VARCHAR + CHECK (V019, V025, V026)

Pierwotnie typy domenowe (`tenant_status`, `user_role`, `contact_channel`, `campaign_status`
itd.) były natywnymi `CREATE TYPE ... AS ENUM`. Hibernate 6 binduje wartości enum jako
`VARCHAR` (JDBC type 12), co przy natywnym `ENUM` w Postgresie powoduje błąd
`column X is of type some_enum but expression is of type character varying`.

**Rozwiązanie:** konwersja kolumn na `VARCHAR(50)` + `CHECK (col IN (...))`. Te same
gwarancje integralności, zero problemów z JDBC. **Każda nowa kolumna "enumowa" w tym
projekcie powinna być od razu `VARCHAR + CHECK`, nie `CREATE TYPE ... AS ENUM`.**

Skutek praktyczny: dodanie nowej wartości statusu = nowa migracja `DROP CONSTRAINT` +
`ADD CONSTRAINT` z rozszerzoną listą (patrz V030, V046, V053, V056, V060, V073 dla
`contact.status` i `campaign_contact.status`).

### 5.6 Partycjonowanie – trzy strategie w jednym schemacie

| Tabela | Strategia | Powód |
|---|---|---|
| `audit_log` | RANGE po `created_at`, miesięcznie | Retencja 2 lata, duży wolumen, dane "append only". |
| `contact` | RANGE po `started_at`, miesięcznie | Historia wieloletnia, raporty zakresowe po datach. |
| `campaign_contact` | LIST po `campaign_id` | Deklaracja bez praktycznego efektu: istnieje tylko `campaign_contact_default`; archiwizacja kończy się `DELETE`, nie `DROP` partycji (decyzja DB-070, opcja A). |
| `contact_event`, `contact_transcription`, `contact_ai_summary`, `plugin_invocation_log` | RANGE miesięcznie (V085–V087, V077) | Retencja per tenant (Poziom 1 `DELETE`) + odzysk miejsca (Poziom 2 `DROP`). |
| `social_message` (V100), `email_message` (V101/V102) | RANGE po `sent_at` / `message_at`, miesięcznie | Retencja treści wiadomości (EPIC-30) – patrz sekcja 3.11. |

Tabele RANGE mają funkcję pomocniczą `create_<tabela>_partition(rok, miesiąc)` wołaną przez
`PartitionMaintenanceJob` (Java, nie pg_cron) i partycję `*_default` jako fallback. Dla
`campaign_contact` **nie istnieje** funkcja tworząca partycje i aplikacja nie tworzy partycji
"na żądanie" – patrz 3.4.

---

## 6. Anti-pattern: zakaz przeciążonych kolumn (overloaded columns)

> **Zakaz:** nie używaj istniejącej kolumny do przechowywania semantycznie innej wartości
> tylko dlatego, że typ się zgadza.

**Przykład błędu (do czego to prowadzi):** `scheduled_callback.customer_id` (FK → `customer`)
użyty do przechowywania `campaign_contact.record_id` – dwie zupełnie różne encje, jeden typ
UUID, zero czytelności w kodzie i w danych. Każdy kolejny developer czytający
`scheduled_callback.customer_id = 'xxx'` zakłada (słusznie, wg nazwy!) że to FK do `customer`
– błędne dane prowadzą do złych JOIN-ów, błędnych raportów, a w najgorszym wypadku do
przecieku danych między encjami przy nieuważnym `SELECT`.

**Reguła:** każde nowe powiązanie = nowa kolumna z opisową nazwą (np.
`campaign_contact_record_id` dodana w `V054` jako osobna kolumna w `scheduled_callback`,
zamiast nadpisywać `customer_id`). Koszt migracji (`ADD COLUMN` + ewentualny `UPDATE`
przepisujący dane) jest jednorazowy; koszt utrzymania przeciążonej kolumny jest wieczny –
każdy nowy developer musi na nowo odkryć "tajne" znaczenie kolumny, a statyczna analiza
(IDE, code review, ORM) jest bezsilna wobec takiej niejednoznaczności.

Inny przykład **poprawnego** podejścia z historii projektu: gdy `ai_summary*` zaczęło
"przeciążać" partycjonowaną tabelę `contact` dodatkowymi kolumnami niezwiązanymi z core
modelem kontaktu, `V068` wyodrębnił je do osobnej tabeli `contact_ai_summary` – zamiast
dalej rozszerzać `contact` o coraz więcej opcjonalnych, rzadko wypełnionych kolumn.

---

## 7. Jak dodać nową tabelę/kolumnę – krok po kroku

1. **Sprawdź najwyższy istniejący numer migracji:**
   ```bash
   ls backend/src/main/resources/db/migration/ | sort -V | tail -1
   ```
   Twój plik to `V<numer+1>__<opis>.sql`.

2. **Zweryfikuj realne nazwy PK tabel, do których chcesz dodać FK** (przez psql lub grep
   po istniejących migracjach – nazwa PK to zwykle `<tabela>_id`, ale nie zawsze, patrz
   `agent_break.id`, `custom_disposition.id`):
   ```bash
   psql -U ccapp -d contact_center -c '\d <tabela>'
   ```

3. **Napisz DDL zgodnie z konwencjami:**
   - `tenant_id UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE|RESTRICT`
     (CASCADE dla danych "podrzędnych" tenanta, RESTRICT gdy chcesz zablokować usunięcie
     tenanta z danymi).
   - Statusy/typy: `VARCHAR(N) + CHECK (col IN (...))`, **nie** `CREATE TYPE ... AS ENUM`
     (patrz 5.5).
   - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`, `updated_at TIMESTAMPTZ` +
     `CREATE TRIGGER ... EXECUTE FUNCTION fn_set_updated_at()`.
   - Pola JSONB: dodaj `CHECK (jsonb_typeof(col) = 'array'|'object')` i opisz strukturę
     w komentarzu `COMMENT ON COLUMN`.
   - Nowe powiązanie do innej encji = **nowa, opisowo nazwana kolumna** (sekcja 6), nigdy
     nadpisanie istniejącej.

4. **RLS dla nowej tabeli z `tenant_id`:**
   ```sql
   ALTER TABLE moja_tabela ENABLE ROW LEVEL SECURITY;
   ALTER TABLE moja_tabela FORCE ROW LEVEL SECURITY;  -- jeśli tabela krytyczna

   CREATE POLICY moja_tabela_tenant_isolation ON moja_tabela
       USING      (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID)
       WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);
   ```
   Użyj `app.current_tenant_id` (nie `app.tenant_id` – patrz 2.3).

5. **Indeksy** – zaprojektuj pod konkretne zapytania (nie "na wszelki wypadek"):
   - Filtr po `tenant_id` zawsze jako pierwsza kolumna złożonego indeksu.
   - `WHERE is_active`/`WHERE is_deleted = FALSE`/`WHERE status = 'X'` jako partial index,
     jeśli zapytanie zawsze filtruje po tym warunku.
   - Nigdy `::DATE`, `AT TIME ZONE`, `DATE_TRUNC` na `timestamptz` w wyrażeniu indeksu (5.6/2.3).

6. **Migracja istniejących danych** (jeśli dotyczy) – `UPDATE`/`INSERT ... SELECT` w tym
   samym pliku, **po** `CREATE TABLE`/`ALTER TABLE ADD COLUMN`, **przed** ewentualnym
   `DROP COLUMN` (wzorzec z `V068`: create → index → RLS → migracja danych → drop column).

7. **Build i testy:**
   ```bash
   cd backend
   mvn package -pl app -am -DskipTests  # weryfikacja, że migracja się aplikuje przy starcie
   mvn test -pl app -am                 # testy integracyjne (Testcontainers + Flyway)
   ```
   Jeśli aplikacja nie wstaje z błędem walidacji checksumy – **ktoś edytował już
   zastosowaną migrację**. Nie wyłączaj walidacji – znajdź i napraw przyczynę (sekcja 1.2).

8. **Aktualizacja seedów dev** (`backend/src/main/resources/db/seed/V999__dev_seed.sql`)
   jeśli nowa tabela/kolumna wymaga danych testowych dla obu tenantów demo.

9. **Jeśli coś poszło źle w już zastosowanej migracji** – nowy plik `V<n+1>__fix_*.sql`,
   nigdy edycja `V<n>`. Wzorzec: `V070__fix_custom_disposition_rls_and_indexes.sql` jako
   przykład poprawnego "fix" patcha (DROP POLICY + CREATE POLICY na nowo, dodatkowe
   `CREATE INDEX IF NOT EXISTS`).
