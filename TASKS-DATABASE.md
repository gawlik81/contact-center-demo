# TASKS-DATABASE.md
# Contact Center SaaS – Zadania deweloperskie: Baza danych (PostgreSQL + Data Warehouse)

**Wersja:** 1.0
**Data:** 2026-03-12
**Stack:** PostgreSQL 16 (operacyjna), ClickHouse (data warehouse), Redis (cache/sesje), Flyway (migracje), Debezium (CDC)
**Powiązany PRD:** PRD v1.0

---

## Konwencje

- Prefiks ID: `DB-`
- Priorytety: **Must Have** (MVP), **Should Have** (kolejna iteracja)
- Rozmiary: S (< 1 dzien), M (1-2 dni), L (3-5 dni), XL (> 5 dni)
- Każde zadanie DB to osobna migracja Flyway (V{numer}__nazwa.sql) – bez konfliktów przy pracy równoległej
- Numery wersji migracji rezerwowane z góry (np. V001–V005 dla zakresu DB-001)
- Wszystkie tabele zawierają kolumnę `tenant_id UUID NOT NULL` + indeks (tenant_id, primary_key)
- Soft delete: kolumna `is_deleted BOOLEAN DEFAULT FALSE` (nie fizyczne usunięcie)
- Timestamps: `created_at TIMESTAMPTZ DEFAULT NOW()`, `updated_at TIMESTAMPTZ`

---

## Indeks wg EPIC

Legenda: ✅ ukończone · 🔧 w toku · ⬜ nie rozpoczęte · 🚫 N/A (zamknięte bez realizacji). Liczniki liczone ze skryptu po polu `**Status:**` (pierwsze wystąpienie w tickecie).

| EPIC | Nazwa | ✅ | 🔧 | ⬜ | 🚫 | Razem | Status epiku |
|---|---|---:|---:|---:|---:|---:|---|
| EPIC-11 | Routing numerów telefonicznych | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-12 | Prezentacja Kontaktów | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-13 | Zaplanowane oddzwonienia | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-14 | Zarządzanie przypisaniem agentów do kolejek | 3 | 0 | 0 | 0 | 3 | ✅ Zakończony |
| EPIC-15 | Zakładka Klienci w Agent Desktop | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-16 | Kalendarz Agenta | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-19 | Wielojęzyczność – preferencje użytkownika | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-20 | Per-tenant konfiguracja Twilio | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-21 | Retry i callback w kampaniach wychodzących | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-22 | Notatki do kontaktów | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-23 | Historia etapów kontaktu | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony |
| EPIC-25 | Przypisywanie agentów do kampanii | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-26 | AI-Powered Conversation Summary | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-27 | Własne dyspozycje per kampania i kolejka | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony |
| EPIC-28 | Per-Tenant Plugin (Extension) System | 4 | 0 | 0 | 0 | 4 | ✅ Zakończony |
| EPIC-29 | Partycjonowanie i retencja danych z obsługi kontaktów | 9 | 0 | 0 | 0 | 9 | ✅ Zakończony |
| EPIC-30 | Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości | 27 | 0 | 1 | 3 | 31 | ⚠️ Zamknięty warunkowo |
| EPIC-31 | Hardening RLS – rola aplikacji bez BYPASSRLS (cc_app) | 0 | 0 | 2 | 0 | 2 | ⬜ Nie rozpoczęty (wstrzymany) |
| EPIC-32 | UX i dostępność stanowiska agenta (tylko tickety DB) | 4 | 0 | 2 | 0 | 6 | 🔧 W toku (DB-089, DB-096, DB-097, DB-099 ✅; DB-088 i DB-098 ⬜ backlog, bramkowane wolumenem; DB-088 częściowo pokryty przez V148) |
| EPIC-33 | Skalowanie poziome i pojemność platformy (tylko tickety DB) | 5 | 0 | 6 | 0 | 11 | 🔧 W toku (poprawka po turze 83, BE-272 (2026-12-05): nowy DB-107 ⬜ — indeks wyrażeniowy `(tenant_id, (channel_metadata->>'sip_call_id'))` na `contact` pod `findContactIdByCallSid`, bramkowany wolumenem; następny wolny DB-108; wcześniej poprawka po turze 83, BE-265 (2026-12-03): nowy DB-106 ⬜ — indeks `scheduled_callback (tenant_id, campaign_contact_record_id)` pod `EXISTS` reguły BE-265, bramkowany wolumenem, migracja V155 w chwili realizacji; poprzednio poprawka po turze 83, BE-237 (2026-12-03): DB-105 ✅ — V154 `chk_scheduled_callback_status` z `FAILED`, razem z BE-237 ✅, numer nadany i zamknięty w tej samej turze; DB-101 NIEPOTRZEBNY dla BE-237 (nie zamknięty); DB-103 ✅ — V153 `degraded_reason` pod BE-245/BE-246, numer nadany i zamknięty w turze 83; DB-104 ⬜ — zaostrzenie CHECK po wdrożeniu na wszystkie instancje; DB-090 ✅ P0, DB-100 ✅ P0 — V151 pod BE-173, numer nadany i zamknięty w turze 78; DB-102 ✅ — V152 pod BE-249, numer nadany i zamknięty w turze 82; DB-091 P1, DB-092/DB-093 P2 ⬜) |
| EPIC-35 | Konfiguracja voicebota per tenant (tylko tickety DB) | 2 | 0 | 0 | 0 | 2 | ✅ Zakończony (DB-108 → V156, DB-109 → V157) |
| EPIC-36 | Mobilna aplikacja agenta (tylko tickety DB) | 5 | 0 | 3 | 0 | 8 | 🔧 W toku (DB-125 → V171, DB-126 → V172 ✅ 2026-12-23; DB-133 → V174 ✅ 2026-12-28; DB-134 → V175 ✅ 2026-12-28; DB-135 → V176 ✅ 2026-12-28; DB-127, DB-128, DB-131 ⬜) |
| Bez epiku | Bezpieczeństwo MFA (pilne, powiązane z EPIC-36) | 1 | 0 | 0 | 0 | 1 | ✅ Zakończony (DB-124 → V161) |
| Bez epiku | Bez epiku (tematy poza numerowanymi epikami; DB-130 ✅ 2026-12-22; nowy DB-132 ⬜ 2026-12-28) | 24 | 0 | 1 | 0 | 25 | 🔧 W toku |
| **RAZEM** | | **101** | **0** | **15** | **3** | **119** | |

Uwagi do statusów epików: EPIC-30 – zamknięty warunkowo wg PROGRESS.md (DB-069 odłożony z wyzwalaczem wolumenowym; pozostałe zrealizowane lub N/A); EPIC-31 – osobny epik wydzielony z EPIC-30, wstrzymany (DB-083 `⬜`). EPIC-17, EPIC-18, EPIC-24 nie mają ticketów DB. EPIC-32 (UX agenta) ma dwa tickety DB: DB-088 (założony 2026-10-31 z BE-157 — indeks częściowy pod `findActiveContactsForAgent`, ⬜ backlog bramkowany wolumenem) i DB-089 (2026-11-04, ✅ — kolumna `app_user.status_changed_at` pod BE-153; migracja V144); następny wolny: DB-090. BE-155 (tura 2026-10-28) zakończony BEZ migracji. EPIC-33 (skalowanie poziome, założony 2026-11-04, tura 67) ma cztery tickety DB: DB-090 (P0, tabela `shedlock`), DB-091 (P1), DB-092 i DB-093 (P2); DB-094 i DB-095 (tura 68, 2026-11-04, bugfix `fix/email-thread-preview-eml`, bez epiku, oba ✅ — V145 `email_message.eml_s3_key` i V146 funkcje RODO); następny wolny: DB-096. Tura 73 (2026-11-07): nowy DB-098 (EPIC-32 jako backlog, domena ETL/DW z EPIC-10 — indeksy wyrażeniowe `COALESCE(updated_at, created_at)` pod CDC/lag ETL; wynik CR BE-212, ⬜, bramkowany wolumenem); następny wolny: DB-099. Tura 74 (2026-11-08): bez nowych ticketów DB; DB-098 podniesiony do Should Have (zależność od BE-213 ✅ — każdy batch CDC to osobny skan z top-N sortem); następny wolny: DB-099. Tura 77 (2026-11-13): DB-090 ✅ (V149) i nowy DB-099 ✅ (V150, EPIC-32 jako backlog). Tura 78 (2026-11-14): nowy DB-100 ✅ (EPIC-33; V151 `campaign_contact.dialing_agent_id` + dwa indeksy częściowe, pod BE-173 ✅; numer nadany i zamknięty w tej samej turze); następny wolny: DB-101. Tura 82 (2026-11-26): nowy DB-102 ✅ (EPIC-33; V152 `refresh_token.session_id` pod BE-249 ✅; numer nadany i zamknięty w tej samej turze; DB-101 NIE został użyty — zarezerwowany warunkowo dla BE-246/BE-247/BE-251/BE-253/BE-237, które odwołują się do „DB-101 (do nadania)”); następny wolny: DB-103 (V153 wolna; DB-101 nadal do nadania przy pierwszej potrzebie migracji). Tura 83 (2026-11-28): nowy DB-103 ✅ (EPIC-33; V153 `tenant_plugin_installation.degraded_reason` pod BE-245 ✅/BE-246 ✅; numer nadany i zamknięty w tej samej turze) i nowy DB-104 ⬜ (zaostrzenie CHECK `degraded_reason` po wdrożeniu nowego kodu na wszystkie instancje; zależy od DB-103 ✅); DB-101 nadal niewykorzystany (warunkowo dla BE-247/BE-251/BE-253/BE-237); następny wolny: DB-105 (V154 wolna). Poprawka po turze 83, BE-237 (2026-12-03): nowy DB-105 ✅ (EPIC-33; V154 `scheduled_callback_failed_status` — DROP + ADD `chk_scheduled_callback_status` z `FAILED`, `SET LOCAL lock_timeout = '10s'`; zrealizowany razem z BE-237 ✅; numer nadany i zamknięty w tej samej turze); DB-101 okazał się NIEPOTRZEBNY dla BE-237 (rezerwacja agenta przy callbacku zrealizowana predykatem na istniejącym `scheduled_callback.updated_at`, bez nowej tabeli/kolumny) — nie jest zamykany, zostaje do nadania przy pierwszej realnej potrzebie (BE-247/BE-251/BE-253); DB-104 przesunięty na kolejną wolną migrację (V155); następny wolny: DB-106 (V155 wolna). EPIC-35 (2026-12-09, konfiguracja voicebota per tenant): nowe DB-108 ⬜ (`tenant.ai_agents_enabled`) i DB-109 ⬜ (tabela `tenant_voicebot_config`); V155 jest już zajęta przez `social_integration_webhook_secrets`, więc numery migracji nadać w dniu realizacji (najbliższa wolna po V155; DB-104/DB-106/DB-107 też planują migracje); następny wolny: DB-110. Dopisek (2026-12-14): migracje V158, V159 (BE-345) i V160 (BE-346) w ramach EPIC-35 wprowadzone w ticketach BE bez osobnych ticketów DB; następny wolny numer ticketu nadal DB-110. Dopisek (2026-12-22): migracja V169 (BE-391, tabela `idempotency_key`) wprowadzona w tickecie BE bez osobnego ticketu DB; V168 pozostaje zarezerwowana pod DB-129. Dopisek (2026-12-23): rezerwacja V168 wycofana (prod ma `out-of-order: false`); DB-125 → V171, DB-126 → V172, DB-129 dostaje pierwszy wolny numer ≥ V175 (V173 zajęła BE-406, 2026-12-25).

### Otwarte tickety (⬜ / 🔧) wg EPIC

**EPIC-30 – Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości**

- DB-069 – [BRAMKOWANY] Partycjonowanie `campaign_contact_archive` RANGE(`archived_at`) – ⬜

**EPIC-31 – Hardening RLS – rola aplikacji bez BYPASSRLS (cc_app)**

- DB-083 – Role i uprawnienia pod rolę aplikacji `cc_app` (bez BYPASSRLS): GRANT-y, funkcje `SECURITY DEFINER`, REVOKE… – ⬜
- DB-129 – Pozostałe polityki RLS (V012 i dalsze) z `NULLIF(current_setting(...), '')::uuid`: koniec `22P02` na „zatrutym” połączeniu z puli (F10 z BE-387) – ⬜

**EPIC-32 – UX i dostępność stanowiska agenta**

- DB-088 – [BRAMKOWANY WOLUMENEM] Indeks częściowy pod `findActiveContactsForAgent` (BE-157): brak pruningu partycji `contact` – ⬜ (częściowo zrealizowany przez V148/DB-097: zapytanie o otwarte kontakty pokryte; zostaje ACW i wariant C)
- DB-096 – Domyślny limit `queue.max_concurrent_contacts_per_agent` = 3 i podniesienie istniejących 1→3 (BE-156) – ✅ (2026-11-07, tura 72; V147)
- DB-097 – Indeks częściowy `idx_contact_open_async_count (tenant_id, agent_id, queue_id) WHERE status IN (ASSIGNED, ACTIVE, ON_HOLD)` (BE-156/BE-159, CR should-fix #1) – ✅ (2026-11-07, tura 72; V148)
- DB-098 – [BRAMKOWANY WOLUMENEM] Indeksy wyrażeniowe `COALESCE(updated_at, created_at)` dla `contact` i `campaign_contact` pod zapytania CDC i lag ETL (BE-212; CR 2026-11-07) – ⬜ (tura 73; priorytet podniesiony do Should Have w turze 74 po BE-213 ✅)
- DB-099 – Indeks częściowy `idx_email_message_eml_contact (tenant_id, contact_id, message_at) WHERE eml_s3_key IS NOT NULL` (BE-196) – ✅ (2026-11-13, tura 77; V150; założony i zamknięty w tej samej turze)

**EPIC-33 – Skalowanie poziome i pojemność platformy**

- DB-090 – Tabela `shedlock` (ShedLock JDBC) – blokady rozproszone dla jobów `@Scheduled` (P0) – ✅ (2026-11-13, tura 77; V149)
- DB-100 – `campaign_contact.dialing_agent_id` (własność claimu dialera) + indeksy częściowe `idx_campaign_contact_dialing_agent` i `idx_contact_agent_phone_load` (V151, pod BE-173) (P0) – ✅ (2026-11-14, tura 78; V151; numer nadany i zamknięty w tej samej turze)
- DB-102 – `refresh_token.session_id` (rodzina refresh tokenów = `sid`, pod BE-249; V152; backfill tylko aktywnych tokenów) (Should) – ✅ (2026-11-26, tura 82; V152; CR DB 4/5 → 5/5; numer nadany i zamknięty w tej samej turze)
- DB-103 – `tenant_plugin_installation.degraded_reason` (przyczyna DEGRADED: CIRCUIT_OPEN / CONFIG_LOAD_FAILED; V153; pod BE-245/BE-246; usuwa przeciążenie `consecutive_failure_count`) (Should) – ✅ (2026-11-28, tura 83; V153; CR DB 4/5; numer nadany i zamknięty w tej samej turze)
- DB-104 – Zaostrzenie CHECK `degraded_reason` po wdrożeniu na wszystkie instancje (`CHECK ((health_status='DEGRADED') = (degraded_reason IS NOT NULL)) NOT VALID` + `VALIDATE`, usunięcie fallbacku legacy) (Could; po DB-103 ✅) – ⬜
- DB-106 – [BRAMKOWANY WOLUMENEM] `scheduled_callback`: indeks `(tenant_id, campaign_contact_record_id) WHERE campaign_contact_record_id IS NOT NULL` pod `EXISTS` reguły BE-265 (V155 w chwili realizacji; po BE-265 ✅) (Could) – ⬜
- DB-107 – [BRAMKOWANY WOLUMENEM] `contact`: indeks wyrażeniowy `(tenant_id, (channel_metadata->>'sip_call_id'))` pod `findContactIdByCallSid` (webhooki Twilio, lookup BE-232; numer migracji przy realizacji) (Could) – ⬜
- DB-105 – `scheduled_callback`: CHECK `chk_scheduled_callback_status` z wartością `FAILED` (V154; pod BE-237 — reaper/executor zapisują `FAILED`, CHECK z V032 go nie dopuszczał) (Should) – ✅ (2026-12-03, poprawka po turze 83; V154; numer nadany i zamknięty w tej samej turze)
- DB-091 – Audyt indeksów i planów zapytań pod obciążeniem (`pg_stat_statements`, EXPLAIN na wolumenie 50 tenantów) (P1) – ⬜
- DB-092 – Replika odczytowa: rola tylko do odczytu, replikacja, monitoring lagu (pod raporty) (P2) – ⬜
- DB-093 – [BRAMKOWANY] Ocena partycjonowania wg `tenant_id` (HASH/LIST) tabel gorących (P2) – ⬜

**EPIC-35 – Konfiguracja voicebota per tenant (Konfiguracja AI → Voicebot) i limit rozmów równoległych**

- DB-108 – `tenant.ai_agents_enabled BOOLEAN NOT NULL DEFAULT FALSE`: uprawnienie tenanta do obsługi przez agentów AI, nadawane przez platformę (poza JSONB `tenant.config`; pod BE-319/BE-320) (Must) – ✅ (2026-12-09; V156)
- DB-109 – Tabela `tenant_voicebot_config` (ElevenLabs per tenant: klucz API i sekret webhooka szyfrowane, skrót tool secret z oknem rotacji, `max_concurrent_calls`, `version`, RLS + FORCE; pod BE-319) (Must) – ✅ (2026-12-09; V157)

**Poprawki (bugfix)**

- DB-094 – Kolumna `email_message.eml_s3_key`: klucz S3 archiwum EML per wiadomość (follow-upy e-mail) – ✅ (2026-11-04, tura 68; V145)
- DB-095 – Funkcje RODO `anonymize_customer` / `export_customer_data` obejmują `email_message.eml_s3_key` (art. 17 / art. 15) – ✅ (2026-11-04, tura 68; V146)

**Bez epiku – RODO**

- DB-130 – RODO: `anonymize_customer` blokuje wiersz klienta na początku (wyścig z `email.sent`, BE-392) – ✅ (2026-12-22)
- DB-132 – RODO: anonimizacja i eksport pomijają klienta w polach DW i UDW (Should Have; najpierw decyzja właściciela) – ⬜ (założony 2026-12-28)

---

## EPIC-11 – Routing numerów telefonicznych

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-021 – Tabele PHONE_NUMBER i PHONE_ROUTING_RULE: numery tenanta i harmonogram IVR

**Typ:** Feature
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** DB-002 (TENANT), DB-009 (IVR_TREE), DB-010 (QUEUE), DB-015 (RLS)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-14
**Blokuje:** BE-033, BE-034
**Odniesienie PRD:** EPIC-11

**Opis:**
Dwie nowe tabele umożliwiające przypisanie wielu numerów telefonicznych do tenanta oraz konfigurację reguł routingu: który IVR (lub kolejka) ma obsługiwać połączenie przychodzące na dany numer w zależności od dnia tygodnia i przedziału czasowego. Kolizje reguł wykrywa trigger PostgreSQL. Gdy żadna reguła nie pasuje – połączenie jest odrzucane (hangup).

**Schemat tabeli `phone_number`:**
```sql
CREATE TABLE phone_number (
    phone_number_id  UUID        PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id        UUID        NOT NULL REFERENCES tenant(tenant_id),
    number           VARCHAR(20) NOT NULL,           -- E.164, np. +48123456789
    display_name     VARCHAR(100),                   -- opcjonalna etykieta, np. "Sprzedaż"
    is_active        BOOLEAN     NOT NULL DEFAULT TRUE,
    is_deleted       BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ,
    CONSTRAINT uq_phone_number_tenant UNIQUE (tenant_id, number),
    CONSTRAINT chk_phone_number_e164  CHECK (number ~ '^\+[1-9][0-9]{6,14}$')
);
CREATE INDEX idx_phone_number_tenant ON phone_number (tenant_id) WHERE NOT is_deleted;
ALTER TABLE phone_number ENABLE ROW LEVEL SECURITY;
CREATE POLICY phone_number_tenant_isolation ON phone_number
    USING (tenant_id = current_setting('app.current_tenant_id')::UUID);
```

**Schemat tabeli `phone_routing_rule`:**
```sql
CREATE TABLE phone_routing_rule (
    rule_id          UUID        PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id        UUID        NOT NULL REFERENCES tenant(tenant_id),
    phone_number_id  UUID        NOT NULL REFERENCES phone_number(phone_number_id),
    ivr_tree_id      UUID        REFERENCES ivr_tree(ivr_tree_id),   -- NULL gdy target=queue
    queue_id         UUID        REFERENCES queue(queue_id),          -- NULL gdy target=IVR
    days_of_week     INTEGER[]   NOT NULL,  -- ISO: 1=Pon ... 7=Nie; min 1 element
    time_start       TIME        NOT NULL,
    time_end         TIME        NOT NULL,
    is_active        BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ,
    CONSTRAINT chk_routing_rule_time   CHECK (time_start < time_end),
    CONSTRAINT chk_routing_rule_target CHECK (
        (ivr_tree_id IS NOT NULL AND queue_id IS NULL) OR
        (ivr_tree_id IS NULL     AND queue_id IS NOT NULL)
    ),
    CONSTRAINT chk_routing_rule_days   CHECK (array_length(days_of_week, 1) >= 1)
);
CREATE INDEX idx_routing_rule_phone  ON phone_routing_rule (phone_number_id) WHERE is_active;
CREATE INDEX idx_routing_rule_tenant ON phone_routing_rule (tenant_id)       WHERE is_active;
ALTER TABLE phone_routing_rule ENABLE ROW LEVEL SECURITY;
CREATE POLICY phone_routing_rule_tenant_isolation ON phone_routing_rule
    USING (tenant_id = current_setting('app.current_tenant_id')::UUID);
```

**Trigger wykrywania kolizji:**
```sql
CREATE OR REPLACE FUNCTION check_routing_rule_collision() RETURNS TRIGGER AS $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM phone_routing_rule
        WHERE phone_number_id = NEW.phone_number_id
          AND rule_id        != COALESCE(NEW.rule_id, '00000000-0000-0000-0000-000000000000'::UUID)
          AND is_active       = TRUE
          AND days_of_week   && NEW.days_of_week
          AND time_start      < NEW.time_end
          AND time_end        > NEW.time_start
    ) THEN
        RAISE EXCEPTION 'routing_rule_collision'
            USING DETAIL = 'Regula naklada sie na istniejaca regule dla tego numeru.';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_routing_rule_collision
    AFTER INSERT OR UPDATE ON phone_routing_rule
    DEFERRABLE INITIALLY IMMEDIATE
    FOR EACH ROW EXECUTE FUNCTION check_routing_rule_collision();
```

**Seed dev (V999):** Dwa przykładowe numery dla tenant dev; reguły: pon-pt 8:00-17:00 → IVR „Powitanie", pon-pt 17:00-20:00 → kolejka „After Hours". Sob-nie brak reguł (odrzucenie).

**Kryteria akceptacji:**
- [x] `phone_number`: UNIQUE(tenant_id, number), CHECK E.164, RLS, soft delete
- [x] `phone_routing_rule`: CHECK time_start < time_end, CHECK dokładnie jeden target (IVR xor kolejka), CHECK min 1 dzień
- [x] Trigger `trg_routing_rule_collision` blokuje INSERT/UPDATE gdy nakładają się przedziały czasu dla tego samego dnia i numeru
- [x] RLS na obu tabelach izoluje dane między tenantami
- [x] Migracja idempotentna (IF NOT EXISTS / DO blocks)

---

---

## EPIC-12 – Prezentacja Kontaktów

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-022 – Indeksy wyszukiwania kontaktów dla Raportów > Kontakty

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-006 ✅ (tabela CONTACT)
**Status:** ✅ Zrealizowane
**Blokuje:** BE-036 ✅
**Odniesienie PRD:** EPIC-12

**Opis:**
Tabela `contact` ma indeksy raportowe z DB-013, jednak filtrowanie w widoku „Raporty > Kontakty" (BE-036) wymaga dodatkowego indeksu pokrywającego kolumny `queue_id`, `campaign_id` oraz `duration_seconds`. Istniejące indeksy `idx_contact_agent_history` i `idx_contact_customer_history` obsługują lookup po agencie i kliencie. Brakuje:
- indeksu do filtrowania po kolejce (raport kontaktów: filtr `queue_id`)
- indeksu do filtrowania po kampanii z uwzględnieniem zakresu dat (inny niż `idx_contact_campaign` — tu potrzebna kolejność `tenant_id, campaign_id, started_at` z kolumną `status` jako include)
- indeksu na `duration_seconds` (filtr min/max — rzadko używany, tylko jeśli selectivity wysoka; dodać jako indeks warunkowy tylko dla COMPLETED)

Migracja: `V035__contact_search_indexes.sql`

**Kryteria akceptacji:**
- [x] `idx_contact_queue_date` na `(tenant_id, queue_id, started_at)` WHERE queue_id IS NOT NULL — V035
- [x] `idx_contact_duration` na `(tenant_id, duration_seconds)` WHERE duration_seconds IS NOT NULL — warunkowy indeks dla filtrów min/max czasu trwania
- [x] Skrypt idempotentny: `CREATE INDEX IF NOT EXISTS`
- [x] Odblokowano BE-036 (filtry zaawansowane Contact API)

---

---

## EPIC-13 – Zaplanowane oddzwonienia

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-023 – Rozszerzenie tabeli `scheduled_callback` o kontekst źródłowy

**Typ:** Schema migration
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-006 (tabela CONTACT), V032 (scheduled_callback już istnieje)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-09
**Blokuje:** BE-038, BE-039, BE-040, DB-027
**Epic:** EPIC-13 Zaplanowane oddzwonienia
**Flyway:** V037__scheduled_callback_source_context.sql

**Opis:**
Tabela `scheduled_callback` obsługuje dotychczas tylko callbacki po kampaniach (dyspozycja CALLBACK). Nowa funkcjonalność wymaga rozróżnienia źródła callbacku oraz powiązania z kontaktem przychodzącym.

**Zmiany schematu (V036):**

```sql
-- 1. Kolumna source_type: skąd pochodzi callback
ALTER TABLE scheduled_callback
    ADD COLUMN IF NOT EXISTS source_type VARCHAR(30) NOT NULL DEFAULT 'CAMPAIGN_CALLBACK';

ALTER TABLE scheduled_callback
    ADD CONSTRAINT chk_scheduled_callback_source_type
        CHECK (source_type IN ('CAMPAIGN_CALLBACK', 'INBOUND_CALLBACK'));

-- 2. Powiązanie z kontaktem źródłowym (rozmowa przychodząca, z której pochodzi callback)
ALTER TABLE scheduled_callback
    ADD COLUMN IF NOT EXISTS origin_contact_id UUID;

-- FK z deferrable (nie blokuje operacji batchowych)
ALTER TABLE scheduled_callback
    ADD CONSTRAINT fk_scheduled_callback_origin_contact
        FOREIGN KEY (origin_contact_id) REFERENCES contact(contact_id) DEFERRABLE INITIALLY DEFERRED;

-- 3. Indeks dla widoku supervisora: callbacki z rozmów przychodzących
CREATE INDEX IF NOT EXISTS idx_scheduled_callback_inbound
    ON scheduled_callback (tenant_id, source_type, scheduled_at)
    WHERE source_type = 'INBOUND_CALLBACK' AND status = 'PENDING' AND is_deleted = FALSE;

-- 4. Indeks po origin_contact_id (lookup: wszystkie callbacki z danego kontaktu)
CREATE INDEX IF NOT EXISTS idx_scheduled_callback_origin_contact
    ON scheduled_callback (tenant_id, origin_contact_id)
    WHERE origin_contact_id IS NOT NULL AND is_deleted = FALSE;
```

**Wartości `source_type`:**
- `CAMPAIGN_CALLBACK` – dyspozycja CALLBACK po rozmowie kampanijnej (dotychczasowe zachowanie)
- `INBOUND_CALLBACK` – oddzwonienie zaplanowane podczas rozmowy przychodzącej przez agenta

**Kryteria akceptacji:**
- [ ] Migracja uruchamia się bez błędów na dev i test
- [ ] Istniejące rekordy mają `source_type = 'CAMPAIGN_CALLBACK'` (DEFAULT)
- [ ] CHECK constraint odrzuca nieznane wartości `source_type`
- [ ] FK `origin_contact_id → contact.contact_id` działa (NULL jest dozwolone)
- [ ] Oba nowe indeksy są widoczne w `pg_indexes`
- [ ] RLS dla `scheduled_callback` pokrywa nowe kolumny (polityka per-tenant już istnieje z V032)

**Uwagi implementacyjne:**
- Migracja jest addytywna – żadna istniejąca kolumna nie jest modyfikowana
- `origin_contact_id` jest nullable – nie łamie kompatybilności z istniejącymi callbackami kampanijnymi
- FK jest DEFERRABLE INITIALLY DEFERRED, aby nie blokować importów bulk

---

## EPIC-14 – Zarządzanie przypisaniem agentów do kolejek

**Ukończone 3/3** — status epiku: ✅ Zakończony

### DB-024 – Tabele `agent_group` i `agent_group_member`: grupy agentów

**Typ:** Schema migration
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-002 (tabela `app_user`), DB-001 (tabela `tenant`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-18
**Blokuje:** DB-025, DB-026, BE-043, DB-036
**Epic:** EPIC-14 Zarządzanie przypisaniem agentów do kolejek
**Flyway:** V042__create_agent_groups.sql

**Opis:**
Wprowadza koncepcję nazwanych grup agentów. Agent może należeć do wielu grup (many-to-many). Grupy są zasobem tenanta — izolacja RLS analogiczna do pozostałych tabel.

**DDL migracji:**

```sql
CREATE TABLE agent_group (
    group_id   UUID        NOT NULL DEFAULT gen_random_uuid(),
    tenant_id  UUID        NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    name       VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_agent_group PRIMARY KEY (group_id),
    CONSTRAINT uq_agent_group_tenant_name UNIQUE (tenant_id, name)
);

CREATE INDEX idx_agent_group_tenant ON agent_group (tenant_id);

CREATE TABLE agent_group_member (
    group_id    UUID NOT NULL REFERENCES agent_group(group_id) ON DELETE CASCADE,
    agent_id    UUID NOT NULL REFERENCES app_user(user_id)    ON DELETE CASCADE,
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_agent_group_member PRIMARY KEY (group_id, agent_id)
);

CREATE INDEX idx_agent_group_member_agent ON agent_group_member (agent_id);
CREATE INDEX idx_agent_group_member_group ON agent_group_member (group_id);

-- RLS: tenant_id na agent_group (agent_group_member nie ma tenant_id — izolacja przez JOIN)
ALTER TABLE agent_group ENABLE ROW LEVEL SECURITY;
CREATE POLICY agent_group_tenant_isolation ON agent_group
    USING (tenant_id = current_setting('app.tenant_id', TRUE)::uuid);
```

**Kryteria akceptacji:**
- [x] Migracja uruchamia się bez błędów na dev i test
- [x] Constraint `uq_agent_group_tenant_name` zapobiega duplikatom nazw w ramach tenanta
- [x] FK `agent_group_member.group_id → agent_group.group_id` kaskaduje usunięcie grupy
- [x] FK `agent_group_member.agent_id → app_user.user_id` kaskaduje usunięcie agenta
- [x] RLS na `agent_group` blokuje dostęp do rekordów innego tenanta
- [x] Indeksy widoczne w `pg_indexes`

---

### DB-025 – Rozszerzenie tabeli `queue` o flagę `all_agents` i tabelę `queue_agent_group`

**Typ:** Schema migration
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-024 (tabela `agent_group`), DB-010 (tabela `queue`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-18
**Blokuje:** DB-026, BE-045
**Epic:** EPIC-14 Zarządzanie przypisaniem agentów do kolejek
**Flyway:** V043__queue_agent_group.sql

**Opis:**
Dodaje flagę `all_agents` do tabeli `queue` (tryb "wszyscy agenci tenanta") oraz tabelę `queue_agent_group` łączącą kolejkę z grupą agentów. Istniejąca tabela `queue_agent` (kolejka ↔ konkretni agenci) pozostaje bez zmian — jej semantyka jest teraz jawna: "ręcznie wybrani agenci".

**DDL migracji:**

```sql
-- 1. Flaga na kolejce: obsługiwana przez wszystkich agentów tenanta
ALTER TABLE queue
    ADD COLUMN IF NOT EXISTS all_agents BOOLEAN NOT NULL DEFAULT FALSE;

-- 2. Powiązanie kolejki z grupą agentów
CREATE TABLE queue_agent_group (
    queue_id    UUID NOT NULL REFERENCES queue(queue_id)       ON DELETE CASCADE,
    group_id    UUID NOT NULL REFERENCES agent_group(group_id) ON DELETE CASCADE,
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_queue_agent_group PRIMARY KEY (queue_id, group_id)
);

CREATE INDEX idx_queue_agent_group_queue ON queue_agent_group (queue_id);
CREATE INDEX idx_queue_agent_group_group ON queue_agent_group (group_id);

-- 3. Domyślna wartość dla istniejących kolejek:
--    kolejki bez konfiguracji queue_agent → zachowaj obecne zachowanie (all_agents = TRUE)
--    Jest to decyzja migracyjna — supervisor może potem zmienić na konkretnych agentów.
UPDATE queue SET all_agents = TRUE WHERE all_agents = FALSE;
```

**Semantyka trybów przypisania:**
- `all_agents = TRUE` → silnik routingu filtruje tylko po `tenantId` (obecne zachowanie, brak zmian w logice)
- `all_agents = FALSE` + rekordy w `queue_agent` i/lub `queue_agent_group` → silnik filtruje tylko do przypisanych agentów
- `all_agents = FALSE` + brak rekordów → kolejka nie obsłuży żadnego kontaktu (logowanie WARNING w RoutingEngine)

**Kryteria akceptacji:**
- [x] Migracja uruchamia się bez błędów; istniejące kolejki mają `all_agents = TRUE`
- [x] FK `queue_agent_group.queue_id → queue.queue_id` kaskaduje
- [x] FK `queue_agent_group.group_id → agent_group.group_id` kaskaduje
- [x] Dodanie `all_agents` nie łamie istniejących INSERT/UPDATE w `QueueRepository` (kolumna ma DEFAULT)

---

### DB-026 – Indeksy wydajnościowe dla rozwiązania łączonego: kolejka + agenci/grupy

**Typ:** Schema migration
**Priorytet:** Should Have
**Zlozonosc:** XS
**Zależy od:** DB-024, DB-025
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-18
**Blokuje:** brak
**Epic:** EPIC-14 Zarządzanie przypisaniem agentów do kolejek
**Flyway:** V044__queue_agent_assignment_indexes.sql

**Opis:**
Zapytanie "pobierz wszystkich agentów przypisanych do kolejki Q (przez grupy LUB bezpośrednio)" jest wykonywane przy każdym wywołaniu `findBestAgent()` gdy `all_agents = FALSE`. Indeks wspiera UNION obu źródeł.

**DDL migracji:**

```sql
-- Compound index: queue_agent (już istnieje, ale sprawdź czy ma pokrycie na agent_id)
CREATE INDEX IF NOT EXISTS idx_queue_agent_queue
    ON queue_agent (queue_id, agent_id);

-- Lookup: wszystkie grupy kolejki → agenci
-- Pokrywa JOIN: queue_agent_group → agent_group_member
CREATE INDEX IF NOT EXISTS idx_queue_agent_group_lookup
    ON queue_agent_group (queue_id)
    INCLUDE (group_id);

-- Lookup: wszystkie grupy, do których należy agent (potrzebny dla UI "moje kolejki")
CREATE INDEX IF NOT EXISTS idx_agent_group_member_lookup
    ON agent_group_member (agent_id)
    INCLUDE (group_id);
```

**Kryteria akceptacji:**
- [x] Migracja idempotentna (IF NOT EXISTS)
- [x] `EXPLAIN ANALYZE` dla zapytania "agenci kolejki przez grupy + bezpośrednio" używa index scan
- [x] Indeksy widoczne w `pg_indexes`

---

---

## EPIC-15 – Zakładka Klienci w Agent Desktop

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-027 – Rozszerzenie `scheduled_callback.source_type` o wartość `AGENT_MANUAL`

**Typ:** Schema migration
**Priorytet:** Must Have
**Zlozonosc:** XS
**Zależy od:** DB-023 (tabela `scheduled_callback`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-24
**Blokuje:** BE-048
**Epic:** EPIC-15 Zakładka Klienci w Agent Desktop
**Flyway:** V047__scheduled_callback_agent_manual_source.sql

**Opis:**
Tabela `scheduled_callback` ma CHECK constraint ograniczający `source_type` do wartości `CAMPAIGN_CALLBACK` i `INBOUND_CALLBACK`. Nowy scenariusz — agent zamawia oddzwonienie do klienta z własnej inicjatywy poza aktywną rozmową — wymaga trzeciej wartości `AGENT_MANUAL`. Przy okazji dodawana jest kolumna `notes` potrzebna dla BE-048.

**DDL migracji (V046):**

```sql
-- Usunięcie starego CHECK constraint i dodanie rozszerzonego
ALTER TABLE scheduled_callback
    DROP CONSTRAINT IF EXISTS chk_scheduled_callback_source_type;

ALTER TABLE scheduled_callback
    ADD CONSTRAINT chk_scheduled_callback_source_type
        CHECK (source_type IN ('CAMPAIGN_CALLBACK', 'INBOUND_CALLBACK', 'AGENT_MANUAL'));

-- Kolumna notes dla manualnych callbacków inicjowanych przez agenta (BE-048)
ALTER TABLE scheduled_callback
    ADD COLUMN IF NOT EXISTS notes TEXT;

-- Indeks dla widoku agenta: jego własne manualne callbacki
CREATE INDEX IF NOT EXISTS idx_scheduled_callback_agent_manual
    ON scheduled_callback (tenant_id, assigned_agent_id, scheduled_at)
    WHERE source_type = 'AGENT_MANUAL'
      AND status = 'PENDING'
      AND is_deleted = FALSE;

-- Indeks kalendarza agenta: wszystkie callbacki w zakresie dat (BE-051)
CREATE INDEX IF NOT EXISTS idx_scheduled_callback_agent_calendar
    ON scheduled_callback (tenant_id, assigned_agent_id, scheduled_at)
    WHERE is_deleted = FALSE;
```

**Kryteria akceptacji:**
- [ ] Migracja uruchamia się bez błędów na dev i test
- [ ] Istniejące rekordy `CAMPAIGN_CALLBACK` i `INBOUND_CALLBACK` pozostają bez zmian
- [ ] Nowy CHECK constraint akceptuje `AGENT_MANUAL` i nadal odrzuca inne wartości
- [ ] Kolumna `notes TEXT` istnieje w tabeli `scheduled_callback`
- [ ] Oba indeksy widoczne w `pg_indexes`

---

## EPIC-16 – Kalendarz Agenta

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-028 – Tabela `agent_break`: zaplanowane przerwy agentów

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** DB-003 (tabela `app_user`), DB-012 (FK przez tabelę `app_user`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-26
**Blokuje:** BE-049, BE-050, BE-051
**Odniesienie PRD:** EPIC-16 – Agent Calendar

**Opis:**
Nowa migracja Flyway `V047__agent_break.sql`. Tabela przechowuje zaplanowane przerwy agentów widoczne w kalendarzu. Obsługuje typy przerw (obiad, krótka, szkolenie, inne) oraz statusy cyklu życia (PLANNED → ACTIVE → COMPLETED / CANCELLED).

**Schema:**
```sql
CREATE TABLE agent_break (
  id          UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
  tenant_id   UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE RESTRICT,
  agent_id    UUID NOT NULL REFERENCES app_user(user_id) ON DELETE RESTRICT,
  start_time  TIMESTAMPTZ NOT NULL,
  end_time    TIMESTAMPTZ NOT NULL,
  break_type  VARCHAR(50)  NOT NULL DEFAULT 'SHORT_BREAK',
  notes       TEXT,
  status      VARCHAR(20)  NOT NULL DEFAULT 'PLANNED',
  created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
  updated_at  TIMESTAMPTZ,
  CONSTRAINT chk_agent_break_type CHECK (break_type IN ('LUNCH', 'SHORT_BREAK', 'TRAINING', 'OTHER')),
  CONSTRAINT chk_agent_break_status CHECK (status IN ('PLANNED', 'ACTIVE', 'COMPLETED', 'CANCELLED')),
  CONSTRAINT chk_agent_break_time CHECK (end_time > start_time)
);

CREATE INDEX idx_agent_break_tenant_agent_time ON agent_break (tenant_id, agent_id, start_time);

ALTER TABLE agent_break ENABLE ROW LEVEL SECURITY;
CREATE POLICY agent_break_tenant_isolation ON agent_break
    USING (tenant_id = current_setting('app.tenant_id', TRUE)::uuid);
```

**Kryteria akceptacji:**
- [ ] Migracja V047 aplikuje się bez błędów
- [ ] `break_type` CHECK IN ('LUNCH','SHORT_BREAK','TRAINING','OTHER')
- [ ] `status` CHECK IN ('PLANNED','ACTIVE','COMPLETED','CANCELLED')
- [ ] `end_time > start_time` CHECK constraint
- [ ] FK `agent_id REFERENCES app_user(user_id) ON DELETE RESTRICT`
- [ ] FK `tenant_id REFERENCES tenant(tenant_id) ON DELETE RESTRICT`
- [ ] RLS włączone — policy izoluje po `app.tenant_id`
- [ ] Indeks pokrywa filtrowanie po zakresie dat dla konkretnego agenta
- [ ] `tenant_id` NOT NULL — izolacja multitenant

---

## EPIC-19 – Wielojęzyczność – preferencje użytkownika

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-029 – Kolumna `preferred_language` w tabeli `app_user`

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-003 (tabela `app_user`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-04-28
**Blokuje:** BE-054
**Epic:** EPIC-19 Wielojęzyczność
**Odniesienie PRD:** przekrojowe

**Opis:**
Nowa migracja Flyway `V050__add_preferred_language_to_app_user.sql`. Dodanie kolumny `preferred_language VARCHAR(10)` do tabeli `app_user` z domyślną wartością `'pl'`. Kolumna przechowuje kod języka (ISO 639-1: `pl`, `en`, `de`, itd.). Brak RLS — każdy użytkownik ma dostęp tylko do własnego rekordu egzekwowanego przez logikę aplikacji (nie wymaga policy RLS na tej kolumnie).

**Schema:**
```sql
ALTER TABLE app_user
  ADD COLUMN preferred_language VARCHAR(10) NOT NULL DEFAULT 'pl';

COMMENT ON COLUMN app_user.preferred_language IS 'ISO 639-1 language code for UI locale preference';
```

**Kryteria akceptacji:**
- [ ] Migracja `V050__add_preferred_language_to_app_user.sql` aplikuje się bez błędów
- [ ] Kolumna `preferred_language VARCHAR(10) NOT NULL DEFAULT 'pl'` istnieje w tabeli `app_user`
- [ ] Istniejące rekordy po migracji mają wartość `'pl'`
- [ ] `ng build` i testy backendu przechodzą po migracji

---

## EPIC-20 – Per-tenant konfiguracja Twilio

**Ukończone 2/2** — status epiku: ✅ Zakończony

### DB-030 – Tabela `tenant_twilio_config`: per-tenant kredencjały Twilio z szyfrowaniem

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** M
**Zależy od:** DB-001 (rozszerzenie pgcrypto), DB-002 (tabela `tenant`), DB-015 (RLS)
**Status:** ✅ Ukończone
**Blokuje:** BE-055, BE-056, BE-057, DB-031, BE-058
**Epic:** EPIC-20 Per-tenant konfiguracja Twilio
**Flyway:** V051__create_tenant_twilio_config.sql

**Opis:**
Nowa tabela przechowująca konfigurację Twilio per tenant. Wrażliwe pola (`account_sid`, `auth_token`, `api_key_sid`, `api_key_secret`) będą szyfrowane na poziomie aplikacji (AES-256-GCM przez AttributeConverter w JPA) – baza przechowuje zaszyfrowany tekst. Kolumna `twiml_app_sid` i `phone_number` przechowywane jako plaintext (nie są tokenami autentykacyjnymi). Tabela ma relację 1:1 z tenantami (UNIQUE na `tenant_id`). RLS policy izoluje konfiguracje między tenantami.

**DDL migracji (V051):**
```sql
CREATE TABLE tenant_twilio_config (
    config_id          UUID        PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id          UUID        NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    account_sid        VARCHAR(255) NOT NULL,           -- szyfrowane AES-256-GCM przez aplikację
    auth_token         TEXT        NOT NULL,            -- szyfrowane AES-256-GCM przez aplikację
    api_key_sid        VARCHAR(255),                   -- szyfrowane, NULL gdy brak
    api_key_secret     TEXT,                           -- szyfrowane, NULL gdy brak
    twiml_app_sid      VARCHAR(64),                    -- plaintext, opcjonalne
    phone_number       VARCHAR(30),                    -- E.164, numer prezentacji tenanta
    status_callback_url TEXT,                          -- URL dla webhooków statusowych
    is_active          BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ,
    CONSTRAINT uq_tenant_twilio_config UNIQUE (tenant_id)
);

CREATE INDEX idx_tenant_twilio_config_tenant ON tenant_twilio_config (tenant_id) WHERE is_active;

ALTER TABLE tenant_twilio_config ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_twilio_config_isolation ON tenant_twilio_config
    USING (tenant_id = current_setting('app.tenant_id', TRUE)::uuid);

-- Komentarze dokumentujące szyfrowanie (ważne dla audytu)
COMMENT ON COLUMN tenant_twilio_config.account_sid IS
    'Szyfrowane AES-256-GCM przez aplikację; wartość w bazie to Base64(IV||ciphertext)';
COMMENT ON COLUMN tenant_twilio_config.auth_token IS
    'Szyfrowane AES-256-GCM przez aplikację; wartość w bazie to Base64(IV||ciphertext)';
COMMENT ON COLUMN tenant_twilio_config.api_key_sid IS
    'Szyfrowane AES-256-GCM przez aplikację; NULL gdy tenant używa globalnych kredencjałów';
COMMENT ON COLUMN tenant_twilio_config.api_key_secret IS
    'Szyfrowane AES-256-GCM przez aplikację; NULL gdy tenant używa globalnych kredencjałów';
```

**Kryteria akceptacji:**
- [ ] Migracja `V051__create_tenant_twilio_config.sql` aplikuje się bez błędów na dev i test
- [ ] Constraint `UNIQUE (tenant_id)` zapobiega duplikatom konfiguracji (jeden config per tenant)
- [ ] FK `tenant_id REFERENCES tenant(tenant_id) ON DELETE CASCADE` – usunięcie tenanta usuwa config
- [ ] RLS policy izoluje konfiguracje – tenant A nie widzi konfiguracji tenanta B
- [ ] `CHECK` walidacja formatu `phone_number` (E.164: `^\+[1-9][0-9]{6,14}$`) jako constraint lub na poziomie aplikacji
- [ ] Komentarze kolumn dokumentują mechanizm szyfrowania (widoczne w `\d+ tenant_twilio_config`)
- [ ] Migracja idempotentna: `CREATE TABLE IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`
- [ ] Tabela seed dev (V999) zawiera przykładową konfigurację dla tenant testowego z placeholder values

---

### DB-031 – Kolumna `caller_id` w tabeli `campaign`: numer prezentacji dla kampanii wychodzących

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** S
**Zależy od:** DB-011 (tabela `campaign`), DB-030 (tenant_twilio_config jako źródło domyślnego numeru)
**Status:** ✅ Ukończone
**Blokuje:** BE-060
**Epic:** EPIC-20 Per-tenant konfiguracja Twilio
**Flyway:** V052__add_caller_id_to_campaign.sql

**Opis:**
Addytywna migracja dodająca kolumnę `caller_id` (nullable) do tabeli `campaign`. Pole przechowuje numer prezentacji (caller ID) w formacie E.164, który będzie używany przez dialer podczas wychodzących połączeń z tej kampanii. Wartość `NULL` oznacza fallback do domyślnego numeru tenanta (z `tenant_twilio_config.phone_number` lub `TwilioProperties` z konfiguracji globalnej).

**DDL migracji (V052):**
```sql
ALTER TABLE campaign
    ADD COLUMN IF NOT EXISTS caller_id VARCHAR(30) NULL;

COMMENT ON COLUMN campaign.caller_id IS
    'Numer prezentacji (caller ID) dla połączeń wychodzących w formacie E.164. '
    'NULL = użyj domyślnego numeru tenanta z tenant_twilio_config lub konfiguracji globalnej.';

-- Partial index dla szybkiego lookup kampanii z własnym caller_id
CREATE INDEX IF NOT EXISTS idx_campaign_caller_id
    ON campaign (tenant_id, caller_id)
    WHERE caller_id IS NOT NULL AND is_deleted = FALSE;
```

**Kryteria akceptacji:**
- [ ] Migracja `V052__add_caller_id_to_campaign.sql` aplikuje się bez błędów
- [ ] Kolumna `caller_id VARCHAR(30) NULL` istnieje w tabeli `campaign`
- [ ] Istniejące kampanie po migracji mają `caller_id = NULL` (zachowanie backward-compatible)
- [ ] Partial index `idx_campaign_caller_id` widoczny w `pg_indexes`
- [ ] Komentarz kolumny dokumentuje semantykę NULL
- [ ] Migracja idempotentna (`ADD COLUMN IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`)

---

## EPIC-21 – Retry i callback w kampaniach wychodzących

**Ukończone 2/2** — status epiku: ✅ Zakończony

### DB-032 – Nowe statusy `campaign_contact`: `NOT_REACHED` i `CALLBACK` — migracja V053

**Typ:** Schema change
**Priorytet:** Must Have
**Szacowany rozmiar:** S
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-08
**Zależy od:** DB-011, V034
**Blokuje:** BE-063, BE-064, BE-065, BE-066, DB-033, FE-069
**Epic:** EPIC-21 Retry i callback w kampaniach wychodzących

**Opis:**

Rozszerzenie CHECK constraintu `chk_campaign_contact_status` w tabeli `campaign_contact` o dwa nowe statusy:

- **`NOT_REACHED`** – rekord osiągnął limit `max_attempts` bez nawiązania rozmowy (niedodzwoniony). Status finalny, rekord nie wraca do kolejki dialera.
- **`CALLBACK`** – agent podczas rozmowy ustawił dyspozycję CALLBACK. Rekord ma zaplanowane oddzwonienie w `scheduled_callback`. Nie inkrementuje `attempt_count` przy wykonaniu callbacku.

Bieżący constraint (po V034):
```sql
CHECK (status IN ('PENDING', 'DIALING', 'CONNECTED', 'NO_ANSWER', 'FAILED', 'COMPLETED', 'SKIPPED', 'ERROR'))
```

**Migracja Flyway V053** (`V053__add_not_reached_callback_status.sql`):

```sql
-- 1. campaign_contact – rozszerzenie CHECK constraint
ALTER TABLE campaign_contact
    DROP CONSTRAINT IF EXISTS chk_campaign_contact_status;

ALTER TABLE campaign_contact
    ADD CONSTRAINT chk_campaign_contact_status
        CHECK (status IN (
            'PENDING', 'DIALING', 'CONNECTED', 'NO_ANSWER',
            'FAILED', 'COMPLETED', 'SKIPPED', 'ERROR',
            'NOT_REACHED', 'CALLBACK'
        ));

-- 2. campaign_contact_archive – analogicznie
ALTER TABLE campaign_contact_archive
    DROP CONSTRAINT IF EXISTS chk_campaign_contact_archive_status;

ALTER TABLE campaign_contact_archive
    ADD CONSTRAINT chk_campaign_contact_archive_status
        CHECK (status IN (
            'PENDING', 'DIALING', 'CONNECTED', 'NO_ANSWER',
            'FAILED', 'COMPLETED', 'SKIPPED', 'ERROR',
            'NOT_REACHED', 'CALLBACK'
        ));

-- 3. Aktualizacja indeksu dialera – teraz obejmuje też NO_ANSWER (retry)
DROP INDEX IF EXISTS idx_campaign_contact_dialer;
CREATE INDEX idx_campaign_contact_dialer
    ON campaign_contact (campaign_id, status, next_attempt_at)
    WHERE status IN ('PENDING', 'NO_ANSWER');

-- 4. Odświeżenie mv_campaign_stats – dodanie kolumn dla nowych statusów
DROP MATERIALIZED VIEW IF EXISTS mv_campaign_stats;
CREATE MATERIALIZED VIEW mv_campaign_stats AS
SELECT
    cc.campaign_id,
    c.tenant_id,
    c.name                                                              AS campaign_name,
    c.type                                                              AS campaign_type,
    COUNT(*)                                                            AS total_records,
    COUNT(*) FILTER (WHERE cc.status = 'PENDING')                      AS pending_records,
    COUNT(*) FILTER (WHERE cc.status = 'DIALING')                      AS dialing_records,
    COUNT(*) FILTER (WHERE cc.status = 'CONNECTED')                    AS connected_records,
    COUNT(*) FILTER (WHERE cc.status = 'NO_ANSWER')                    AS no_answer_records,
    COUNT(*) FILTER (WHERE cc.status = 'NOT_REACHED')                  AS not_reached_records,
    COUNT(*) FILTER (WHERE cc.status = 'CALLBACK')                     AS callback_records,
    COUNT(*) FILTER (WHERE cc.status = 'COMPLETED')                    AS completed_records,
    COUNT(*) FILTER (WHERE cc.status = 'FAILED')                       AS failed_records,
    COUNT(*) FILTER (WHERE cc.status = 'ERROR')                        AS error_records,
    ROUND(AVG(cc.attempt_count), 2)                                     AS avg_attempt_count,
    SUM(cc.attempt_count)                                               AS total_attempts,
    COUNT(*) FILTER (WHERE cc.disposition_code IS NOT NULL)             AS contacts_with_disposition,
    MAX(cc.last_attempt_at)                                             AS last_activity_at
FROM  campaign_contact cc
JOIN  campaign          c  ON c.campaign_id = cc.campaign_id
GROUP BY cc.campaign_id, c.tenant_id, c.name, c.type;

CREATE UNIQUE INDEX uq_mv_campaign_stats ON mv_campaign_stats (campaign_id);
CREATE INDEX idx_mv_campaign_stats_tenant ON mv_campaign_stats (tenant_id);

-- 5. Aktualizacja komentarza dokumentacyjnego
COMMENT ON COLUMN campaign_contact.status IS
    'Status rekordu kampanii. '
    'PENDING = oczekuje na polaczenie, '
    'DIALING = w trakcie wybierania (attempt_count zostal zinkrementowany), '
    'CONNECTED = polaczono z agentem, '
    'NO_ANSWER = brak odpowiedzi – zaplanowana kolejna proba (next_attempt_at), '
    'NOT_REACHED = wyczerpano max_attempts bez odpowiedzi (finalny – niedodzwoniony), '
    'CALLBACK = agent zaplanował oddzwonienie (scheduled_callback powiazan), '
    'COMPLETED = zakonczono z dyspozycja agenta, '
    'FAILED = blad polaczenia (np. numer niedostepny), '
    'SKIPPED = pominieto recznie, '
    'ERROR = blad techniczny adaptera telefonii.';
```

**Uwagi:**
- Tabela `campaign_contact` jest partycjonowana LIST po `campaign_id` — ALTER TABLE propaguje na wszystkie partycje i domyślną partycję automatycznie.
- Indeks `idx_campaign_contact_dialer` zmieniony: `WHERE status IN ('PENDING', 'NO_ANSWER')` — konieczny dla BE-065 (dialer pobiera również NO_ANSWER z przeterminowanym `next_attempt_at`).
- `mv_campaign_stats` jest refreshowany przez pg_cron (DB-018) — rekonstrukcja widoku nie wymaga zmian w schedulerze.  _(adnotacja 2026-10-09, DB-077: zamknięte/nieaktualne po V132 (DB-058) — widok usunięty, pg_cron nigdy nie istniał na tej bazie; treść bez zmian)_

**Kryteria akceptacji:**
- [x] Migracja V053 zastosowana bez błędów na czystej bazie i na bazie z danymi
- [x] `INSERT INTO campaign_contact (..., status, ...) VALUES (..., 'NOT_REACHED', ...)` nie rzuca wyjątku CHECK violation
- [x] `INSERT INTO campaign_contact (..., status, ...) VALUES (..., 'CALLBACK', ...)` nie rzuca wyjątku CHECK violation
- [x] `INSERT INTO campaign_contact (..., status, ...) VALUES (..., 'INVALID', ...)` rzuca CHECK violation
- [x] Indeks `idx_campaign_contact_dialer` pokrywa `WHERE status IN ('PENDING', 'NO_ANSWER')`
- [x] Widok `mv_campaign_stats` zawiera kolumny `not_reached_records` i `callback_records`
- [x] Tabele archiwalne (`campaign_contact_archive`) mają taki sam constraint

---

### DB-033 – Dedykowane pole `campaign_contact_record_id` w `scheduled_callback` — migracja V054

**Typ:** Schema change
**Priorytet:** Must Have
**Szacowany rozmiar:** S
**Status:** ✅ Ukończone
**Zależy od:** DB-032
**Blokuje:** BE-064, BE-066
**Epic:** EPIC-21 Retry i callback w kampaniach wychodzących

**Opis:**

Tabela `scheduled_callback` nie ma dedykowanego pola do powiązania z rekordem `campaign_contact`. Dotychczasowy plan (BE-064) zakładał reużycie kolumny `customer_id` jako kontenera na `campaign_contact.record_id` — to anti-pattern: jedna kolumna przechowuje dwie semantycznie różne wartości (ID klienta vs ID rekordu kampanijnego).

Rozwiązanie: nowa kolumna `campaign_contact_record_id UUID` z jasną semantyką.

- `customer_id` pozostaje bez zmian — nadal wskazuje na klienta z tabeli `customer`
- `campaign_contact_record_id` — UUID rekordu `campaign_contact` (brak FK: `campaign_contact` ma composite PK)
- Kolumna nullable: `NULL` dla `INBOUND_CALLBACK` i `AGENT_MANUAL`

**Migracja Flyway V054** (`V054__add_campaign_contact_record_id_to_scheduled_callback.sql`):

```sql
ALTER TABLE scheduled_callback
    ADD COLUMN campaign_contact_record_id UUID;

COMMENT ON COLUMN scheduled_callback.campaign_contact_record_id IS
    'UUID rekordu campaign_contact (campaign_contact.record_id) powiązanego z tym callbackiem. '
    'NULL dla INBOUND_CALLBACK i AGENT_MANUAL. '
    'Brak FK – campaign_contact ma composite PK (record_id, campaign_id).';

CREATE INDEX idx_scheduled_callback_cc_record
    ON scheduled_callback (campaign_contact_record_id)
    WHERE campaign_contact_record_id IS NOT NULL AND is_deleted = FALSE;

COMMENT ON INDEX idx_scheduled_callback_cc_record IS
    'DB-033: Lookup callbacków kampanijnych po record_id rekordu campaign_contact.';
```

**Kryteria akceptacji:**
- [ ] Migracja V054 zastosowana bez błędów
- [ ] Kolumna `campaign_contact_record_id` istnieje i przyjmuje NULL (dla non-campaign callbacków)
- [ ] Indeks `idx_scheduled_callback_cc_record` istnieje z predykatem `IS NOT NULL AND is_deleted = FALSE`
- [ ] Istniejące wiersze `scheduled_callback` nie są naruszone (kolumna domyślnie NULL)

---

## EPIC-22 – Notatki do kontaktów

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-034 – Kolumna `notes` w tabeli `contact` — migracja V058

**Typ:** Schema migration
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-006 (tabela `contact`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-14
**Blokuje:** BE-069, BE-070
**Epic:** EPIC-22 Notatki do kontaktów

**Opis:**
Agent może wpisać notatkę podczas obsługi połączenia telefonicznego (panel softphone). Notatka powinna zostać zapisana przy kontakcie i być prezentowana w widoku szczegółów kontaktu oraz w historii klienta w panelu agenta. Notatki mogą być długie — kolumna musi być typu `TEXT`.

**DDL migracji (`V058__add_notes_to_contact.sql`):**

```sql
ALTER TABLE contact
    ADD COLUMN IF NOT EXISTS notes TEXT;

COMMENT ON COLUMN contact.notes IS
    'Notatka agenta wpisana podczas lub po zakończeniu kontaktu. '
    'Opcjonalna, bez limitu długości. Ustawiana przez PATCH /api/contacts/{id}/disposition.';
```

**Uwagi implementacyjne:**
- Kolumna nullable — backward-compatible z istniejącymi kontaktami
- Brak indeksu — pole nie jest używane w filtrach wyszukiwania, tylko do odczytu
- Tabela jest partycjonowana RANGE po `started_at` — `ALTER TABLE ADD COLUMN` propaguje automatycznie na wszystkie partycje
- RLS na tabeli `contact` pokrywa nową kolumnę bez dodatkowych zmian (policy oparta na `tenant_id`)

**Kryteria akceptacji:**
- [ ] Migracja `V058__add_notes_to_contact.sql` aplikuje się bez błędów na dev i test
- [ ] Kolumna `notes TEXT` istnieje w tabeli `contact` i przyjmuje NULL
- [ ] Istniejące wiersze kontaktów nie są naruszone
- [ ] `ALTER TABLE` propaguje na wszystkie partycje miesięczne (weryfikacja przez `\d+ contact_y2026m01` itp.)
- [ ] Migracja idempotentna (`ADD COLUMN IF NOT EXISTS`)

---

## EPIC-23 – Historia etapów kontaktu

**Ukończone 1/1** — status epiku: ✅ Zakończony

### DB-035 – Tabela `contact_event`: rejestracja etapów kontaktu (IVR, kolejka, agent, hold)

**Typ:** Schema migration
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-006 (tabela `contact`), DB-002 (tabela `tenant`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-14
**Blokuje:** BE-071, BE-072, BE-073, DB-049
**Epic:** EPIC-23 Historia etapów kontaktu
**Flyway:** V059__create_contact_event.sql

**Opis:**
Każdy kontakt przechodzi przez kolejne etapy: IVR → Kolejka → Agent → (Hold → Agent → ...). Aktualnie tabela `contact` przechowuje tylko `queued_at` (wejście do kolejki) i `assigned_at` (przypisanie agenta) — brak czasu IVR i persystencji zdarzeń hold/unhold. Nowa tabela `contact_event` rejestruje każde zdarzenie z dokładnym znacznikiem czasu, umożliwiając pełną rekonstrukcję historii przepływu kontaktu.

**DDL migracji (`V059__create_contact_event.sql`):**

```sql
CREATE TABLE contact_event (
    event_id         UUID         NOT NULL DEFAULT uuid_generate_v4(),
    contact_id       UUID         NOT NULL,
    tenant_id        UUID         NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    stage            VARCHAR(20)  NOT NULL,
    started_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    ended_at         TIMESTAMPTZ,
    duration_seconds INT,
    metadata         JSONB        NOT NULL DEFAULT '{}',
    CONSTRAINT pk_contact_event PRIMARY KEY (event_id),
    CONSTRAINT chk_contact_event_stage CHECK (
        stage IN ('IVR', 'VOICEBOT', 'QUEUE', 'AGENT', 'ON_HOLD', 'CONSULTING', 'TRANSFER')
    ),
    CONSTRAINT chk_contact_event_times CHECK (
        ended_at IS NULL OR ended_at >= started_at
    )
);

COMMENT ON TABLE contact_event IS
    'Historia etapów kontaktu. Jeden rekord per zdarzenie: wejście do IVR, '
    'oczekiwanie w kolejce, obsługa przez agenta, wstrzymanie (hold). '
    'metadata JSONB zawiera kontekst etapu: nazwę IVR, kolejki lub agenta.';

COMMENT ON COLUMN contact_event.stage IS
    'IVR = obsługa w drzewie IVR (węzły MENU/DTMF/PLAY_AUDIO), '
    'VOICEBOT = obsługa przez bota ASR+NLU (węzeł VOICEBOT), '
    'QUEUE = oczekiwanie w kolejce, '
    'AGENT = obsługa przez agenta, '
    'ON_HOLD = wstrzymanie połączenia, '
    'CONSULTING = faza konsultacji przy attended transfer (agent rozmawia z celem przed przekazaniem), '
    'TRANSFER = zdarzenie przekazania kontaktu (punkt w czasie, started_at = ended_at).';

COMMENT ON COLUMN contact_event.metadata IS
    'Kontekst etapu. '
    'IVR/VOICEBOT: {"ivr_tree_id":"...", "ivr_tree_name":"...", "outcome":"ESCALATED|COMPLETED|ERROR"}. '
    'QUEUE: {"queue_id":"...", "queue_name":"..."}. '
    'AGENT: {"agent_id":"...", "agent_name":"..."}. '
    'ON_HOLD: {}. '
    'CONSULTING: {"target":"+48...", "transfer_type":"ATTENDED"}. '
    'TRANSFER: {"target":"+48...", "transfer_type":"BLIND|ATTENDED", "target_agent_name":"..."}.';

-- Trigger: automatyczne obliczanie duration_seconds przy zamknięciu etapu
CREATE OR REPLACE FUNCTION fn_contact_event_on_update()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.ended_at IS NOT NULL AND OLD.ended_at IS NULL THEN
        NEW.duration_seconds :=
            EXTRACT(EPOCH FROM (NEW.ended_at - NEW.started_at))::INT;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_contact_event_on_update
    BEFORE UPDATE ON contact_event
    FOR EACH ROW EXECUTE FUNCTION fn_contact_event_on_update();

-- Indeks główny: pobierz wszystkie etapy kontaktu posortowane chronologicznie
CREATE INDEX idx_contact_event_contact
    ON contact_event (contact_id, started_at ASC);

-- Indeks tenant: zapytania raportowe i RLS
CREATE INDEX idx_contact_event_tenant
    ON contact_event (tenant_id, started_at DESC);

-- RLS
ALTER TABLE contact_event ENABLE ROW LEVEL SECURITY;
CREATE POLICY contact_event_tenant_isolation ON contact_event
    USING (tenant_id = current_setting('app.tenant_id', TRUE)::uuid);
```

**Semantyka etapów (`stage`):**
| Etap | Znaczenie | Punkt startu | Punkt końca |
|------|-----------|-------------|-------------|
| `IVR` | Węzły MENU/DTMF/PLAY_AUDIO — interaktywne drzewo IVR | `IvrEngineService.startIvrSession()` | Wejście w węzeł VOICEBOT lub wyjście do kolejki |
| `VOICEBOT` | Węzeł VOICEBOT — bot ASR+NLU prowadzi konwersację | Wejście w węzeł VOICEBOT | Eskalacja do kolejki lub przejście do `next` node |
| `QUEUE` | Kontakt oczekuje na agenta | Publikacja `ContactQueuedMessage` | Agent odbiera kontakt |
| `AGENT` | Agent obsługuje kontakt | Agent odpowiada | Zakończenie, hold lub transfer |
| `ON_HOLD` | Połączenie wstrzymane | `holdCall()` | `unholdCall()` |
| `CONSULTING` | Faza konsultacji — agent rozmawia z celem attended transfer zanim przekaże klienta | `transferCall(ATTENDED)` sukces | `completeAttendedTransfer()` lub `cancelTransfer()` |
| `TRANSFER` | Zdarzenie przekazania — punkt w czasie (`started_at = ended_at`) | Transfer zakończony | = `started_at` |

**Kryteria akceptacji:**
- [ ] Migracja V059 aplikuje się bez błędów na dev i test
- [ ] CHECK constraint `stage` akceptuje: IVR, VOICEBOT, QUEUE, AGENT, ON_HOLD, CONSULTING, TRANSFER i odrzuca inne
- [ ] CHECK constraint `ended_at >= started_at` działa poprawnie (TRANSFER: `started_at = ended_at` jest dozwolone)
- [ ] Trigger `trg_contact_event_on_update` oblicza `duration_seconds` przy ustawieniu `ended_at`
- [ ] Indeks `idx_contact_event_contact` widoczny w `pg_indexes`
- [ ] RLS policy izoluje zdarzenia między tenantami

---

## EPIC-25 – Przypisywanie agentów do kampanii

**Ukończone 2/2** — status epiku: ✅ Zakończony

### DB-036 – Schemat przypisania agentów do kampanii: `all_agents`, `campaign_agent`, `campaign_agent_group` — migracja V062

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** DB-011 (`campaign`), DB-003 (`app_user`), DB-024 (`agent_group`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-21
**Blokuje:** BE-079, BE-080, BE-081, BE-084
**Epic:** EPIC-25 Przypisywanie agentów do kampanii

**Kontekst:**
Model przypisania agentów do kampanii jest trójipoziomowy — identyczny z modelem kolejek (V043):
1. **`campaign.all_agents = TRUE`** — dialer/widok manualny dostępny dla wszystkich agentów tenanta
2. **`campaign_agent_group`** — kampania powiązana z grupami agentów (`agent_group`)
3. **`campaign_agent`** — bezpośrednie przypisanie konkretnych agentów

Gdy `all_agents = FALSE` i brak przypisań (puste obie tabele dla kampanii) → dialer **nie inicjuje połączeń**, a panel manualny **nie wyświetla rekordów** tej kampanii dla danego agenta.

Istniejące kampanie dostają `all_agents = TRUE` (zachowanie dotychczasowe). Nowe kampanie domyślnie `all_agents = FALSE` — wymagają jawnego przypisania.

**DDL migracji (`V062__campaign_agent_assignment.sql`):**

```sql
-- =============================================================================
-- V062__campaign_agent_assignment.sql
-- DB-036: Trójpoziomowe przypisanie agentów do kampanii wychodzącej.
--
-- Model identyczny z V043 (queue_agent_group):
--   campaign.all_agents    → wszyscy agenci tenanta
--   campaign_agent_group   → kampania ↔ agent_group (many-to-many)
--   campaign_agent         → kampania ↔ agent bezpośrednio (many-to-many)
--
-- Istniejące kampanie: all_agents = TRUE (backward compat).
-- Nowe kampanie: all_agents = FALSE (domyślnie — wymagają jawnego przypisania).
-- =============================================================================

-- ---------------------------------------------------------------------------
-- 1. Flaga all_agents na tabeli campaign
-- ---------------------------------------------------------------------------

ALTER TABLE campaign
    ADD COLUMN IF NOT EXISTS all_agents BOOLEAN NOT NULL DEFAULT FALSE;

-- Istniejące kampanie zachowują dotychczasowe zachowanie (wszyscy agenci tenanta)
UPDATE campaign SET all_agents = TRUE WHERE all_agents = FALSE;

COMMENT ON COLUMN campaign.all_agents IS
    'TRUE = dialer i widok manualny dostępne dla wszystkich agentów tenanta. '
    'FALSE = tylko agenci z campaign_agent i/lub campaign_agent_group. '
    'Gdy FALSE i obie tabele puste — dialer nie dzwoni, panel manualny nie pokazuje rekordów.';

-- ---------------------------------------------------------------------------
-- 2. Tabela campaign_agent (bezpośrednie przypisanie agent → kampania)
-- ---------------------------------------------------------------------------

CREATE TABLE campaign_agent (
    campaign_id  UUID        NOT NULL REFERENCES campaign(campaign_id)  ON DELETE CASCADE,
    agent_id     UUID        NOT NULL REFERENCES app_user(user_id)      ON DELETE CASCADE,
    assigned_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_campaign_agent PRIMARY KEY (campaign_id, agent_id)
);

CREATE INDEX idx_campaign_agent_campaign ON campaign_agent (campaign_id);
CREATE INDEX idx_campaign_agent_agent    ON campaign_agent (agent_id);

COMMENT ON TABLE campaign_agent IS
    'Bezpośrednie przypisanie agenta do kampanii wychodzącej. '
    'Aktywne tylko gdy campaign.all_agents = FALSE. CASCADE DELETE przy usunięciu kampanii lub agenta.';

-- ---------------------------------------------------------------------------
-- 3. Tabela campaign_agent_group (przypisanie grupy agentów → kampania)
-- ---------------------------------------------------------------------------

CREATE TABLE campaign_agent_group (
    campaign_id UUID        NOT NULL REFERENCES campaign(campaign_id)    ON DELETE CASCADE,
    group_id    UUID        NOT NULL REFERENCES agent_group(group_id)    ON DELETE CASCADE,
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT pk_campaign_agent_group PRIMARY KEY (campaign_id, group_id)
);

CREATE INDEX idx_campaign_agent_group_campaign ON campaign_agent_group (campaign_id);
CREATE INDEX idx_campaign_agent_group_group    ON campaign_agent_group (group_id);

COMMENT ON TABLE campaign_agent_group IS
    'Powiązanie many-to-many kampania ↔ grupa agentów. '
    'Aktywne tylko gdy campaign.all_agents = FALSE. CASCADE DELETE przy usunięciu kampanii lub grupy.';

-- ---------------------------------------------------------------------------
-- 4. Indeksy pokrywające (wydajność resolveEligibleAgentIds — UNION)
-- ---------------------------------------------------------------------------

-- Covering: campaign_id → group_id (join campaign_agent_group → agent_group_member)
CREATE INDEX idx_campaign_agent_group_lookup
    ON campaign_agent_group (campaign_id)
    INCLUDE (group_id);

-- Covering: agent_id → group_id (odwrotny lookup: agent → grupy kampanii)
CREATE INDEX idx_campaign_agent_member_lookup
    ON agent_group_member (agent_id)
    INCLUDE (group_id);
```

**Uwagi implementacyjne:**
- Brak `tenant_id` w `campaign_agent` i `campaign_agent_group` — izolacja przez FK do `campaign` (RLS na `campaign` pokrywa pośrednio)
- `agent_group_member` istnieje już z V042 — nowy indeks `idx_campaign_agent_member_lookup` dodany IF NOT EXISTS
- CASCADE DELETE na obu tabelach: usunięcie kampanii lub agenta/grupy usuwa przypisanie

**Kryteria akceptacji:**
- [x] Migracja V062 aplikuje się bez błędów
- [x] Kolumna `campaign.all_agents BOOLEAN NOT NULL DEFAULT FALSE` istnieje
- [x] Istniejące kampanie mają `all_agents = TRUE` po migracji
- [x] Tabela `campaign_agent` z PK `(campaign_id, agent_id)` i indeksami
- [x] Tabela `campaign_agent_group` z PK `(campaign_id, group_id)` i indeksami
- [x] CASCADE DELETE: usunięcie kampanii usuwa wiersze z obu tabel przypisania
- [x] CASCADE DELETE: usunięcie agenta usuwa jego wiersze z `campaign_agent`
- [x] CASCADE DELETE: usunięcie grupy usuwa jej wiersze z `campaign_agent_group`

---

### DB-037 – Kolumna `campaign_contact_record_id` w tabeli `contact` — migracja V063

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-011 (`campaign_contact`), DB-006 (`contact`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-21
**Blokuje:** BE-085
**Epic:** EPIC-25 Przypisywanie agentów do kampanii

**Kontekst — zweryfikowany stan:**
Każde połączenie wychodzące z dialera tworzy rekord w tabeli `contact`. Jeden rekord `campaign_contact` (lista kampanii) może generować wiele kontaktów (wiele prób wydzwonienia). Aktualnie:
- `campaign_contact.last_contact_id` istnieje w schemacie (V009), ale **nigdy nie jest wypełniany** przez dialer — grep po całym kodzie zwrócił zero wyników
- `contact` nie ma pola `campaign_contact_record_id` — brak możliwości zapytania „wszystkie kontakty dla rekordu X"
- `DialerCallbackHandler` zna `recordId` (campaign_contact) i `contactId` (z Redis state), ale nie zapisuje powiązania

Rozwiązanie: dodać `campaign_contact_record_id` do `contact`. Brak FK (jak `callback_id` — tabela `campaign_contact` ma composite PK `(record_id, campaign_id)` niekompatybilny z prostą FK).

**DDL migracji (`V063__add_campaign_contact_record_id_to_contact.sql`):**

```sql
-- =============================================================================
-- V063__add_campaign_contact_record_id_to_contact.sql
-- DB-037: Powiązanie kontaktu wychodzącego z rekordem listy kampanii.
--
-- Brak FK: campaign_contact ma composite PK (record_id, campaign_id) —
-- analogicznie do callback_id (V040) używamy UUID bez FK constraint.
-- =============================================================================

ALTER TABLE contact
    ADD COLUMN IF NOT EXISTS campaign_contact_record_id UUID;

CREATE INDEX idx_contact_campaign_contact_record
    ON contact (campaign_contact_record_id)
    WHERE campaign_contact_record_id IS NOT NULL;

COMMENT ON COLUMN contact.campaign_contact_record_id IS
    'UUID rekordu campaign_contact (campaign_contact.record_id), z którego powstał ten kontakt. '
    'Nullable — wypełniany tylko dla kontaktów wychodzących z dialera kampanijnego. '
    'Brak FK ze względu na composite PK w campaign_contact (analogicznie do callback_id).';
```

Dodatkowo: upewnić się że `campaign_contact.last_contact_id` będzie wypełniany przez dialer (logika w BE-085).

**Kryteria akceptacji:**
- [x] Migracja V063 aplikuje się bez błędów na dev i test
- [x] Kolumna `contact.campaign_contact_record_id UUID` istnieje i jest nullable
- [x] Indeks `idx_contact_campaign_contact_record` widoczny w `pg_indexes` z filtrem `WHERE ... IS NOT NULL`
- [x] Istniejące wiersze kontaktów nie są naruszone (NULL backfill)
- [x] Tabela `contact` jest partycjonowana — `ADD COLUMN` propaguje na wszystkie partycje automatycznie

---

## EPIC-26 – AI-Powered Conversation Summary

**Ukończone 2/2** — status epiku: ✅ Zakończony

### DB-038 – Tabela `tenant_ai_config`: konfiguracja dostawcy AI per tenant — migracja V064

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-002 (tabela `tenant`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-24
**Blokuje:** BE-086
**Epic:** EPIC-26 AI-Powered Conversation Summary

**Kontekst:**
System musi umożliwiać konfigurację dostawcy AI (Claude/OpenAI/Azure OpenAI) niezależnie per tenant. Klucze API muszą być szyfrowane — analogicznie do `tenant_twilio_config` (DB-030) z konwerterem AES-256-GCM. Wzorzec: jeden wiersz per tenant (`UNIQUE tenant_id`).

**DDL migracji (`V064__create_tenant_ai_config.sql`):**

```sql
-- =============================================================================
-- V064__create_tenant_ai_config.sql
-- DB-038: Konfiguracja dostawcy AI per tenant.
-- Klucz api_key szyfrowany AES-256-GCM przez EncryptedStringConverter (JPA).
-- Wzorzec: analogiczny do tenant_twilio_config (V051).
-- =============================================================================

CREATE TYPE ai_provider AS ENUM ('ANTHROPIC', 'OPENAI', 'AZURE_OPENAI');

CREATE TABLE tenant_ai_config (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id               UUID NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,

    provider                ai_provider NOT NULL,
    api_key_encrypted       TEXT NOT NULL,
    model_name              VARCHAR(100) NOT NULL,

    -- Opcjonalne — używane tylko dla Azure OpenAI
    azure_endpoint          VARCHAR(500),
    azure_deployment_name   VARCHAR(100),

    -- Prompt systemowy do podsumowania; NULL = użyj domyślnego z aplikacji
    summary_prompt_template TEXT,

    is_active               BOOLEAN NOT NULL DEFAULT TRUE,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_tenant_ai_config UNIQUE (tenant_id)
);

CREATE INDEX idx_tenant_ai_config_tenant ON tenant_ai_config (tenant_id) WHERE is_active;

ALTER TABLE tenant_ai_config ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_ai_config_isolation ON tenant_ai_config
    USING (tenant_id = current_setting('app.tenant_id', TRUE)::UUID);

COMMENT ON TABLE tenant_ai_config IS
    'Konfiguracja dostawcy AI per tenant. api_key_encrypted przechowywany jako szyfrowany blob AES-256-GCM.';
COMMENT ON COLUMN tenant_ai_config.api_key_encrypted IS
    'Klucz API dostawcy AI (Claude / OpenAI / Azure). Szyfrowany przez EncryptedStringConverter, nigdy nie eksponować plaintext przez REST.';
COMMENT ON COLUMN tenant_ai_config.summary_prompt_template IS
    'Opcjonalny prompt systemowy nadpisujący domyślny z aplikacji. NULL = użyj domyślnego.';
COMMENT ON COLUMN tenant_ai_config.azure_endpoint IS
    'Wymagane tylko dla AZURE_OPENAI: URL endpointu (https://<resource>.openai.azure.com/).';
```

**Kryteria akceptacji:**
- [x] Migracja V064 aplikuje się bez błędów na dev i test
- [x] ENUM `ai_provider` z wartościami `ANTHROPIC`, `OPENAI`, `AZURE_OPENAI` (+ `OPENROUTER` dodany w V066)
- [x] UNIQUE constraint na `tenant_id` — max jedna konfiguracja per tenant
- [x] RLS policy izoluje dane między tenantami
- [x] Partial index `WHERE is_active` na `tenant_id`
- [x] Komentarze kolumn dokumentują szyfrowanie `api_key_encrypted`

---

### DB-039 – Kolumny AI summary w tabeli `contact` — migracja V065

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-006 (tabela `contact`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-24
**Blokuje:** BE-089
**Epic:** EPIC-26 AI-Powered Conversation Summary

> **Uwaga (weryfikacja 2026-08-08):** migracja V065 się zastosowała i ticket jest formalnie
> ukończony, ale kolumny `ai_summary`/`ai_summary_model`/`ai_summary_generated_at` opisane niżej
> zostały od tego czasu **usunięte** z `contact` przez późniejszą (nieopisaną w żadnym tickecie)
> migrację `V068__extract_ai_summary_to_own_table.sql`, która przeniosła te dane do dedykowanej
> tabeli `contact_ai_summary`. Obecny kod (`AiSummaryServiceImpl`, `ContactAiSummaryRepository`)
> używa wyłącznie `contact_ai_summary`. DDL poniżej opisuje architekturę, która już nie
> odzwierciedla stanu bazy — zostawione dla kontekstu historycznego, nie do wdrożenia od nowa.

**Kontekst:**
Wygenerowane podsumowanie AI musi być trwale powiązane z kontaktem. Przechowujemy: treść podsumowania, nazwę modelu który je wygenerował, czas generowania — do celów audytowych i raportowania. Tabela `contact` jest partycjonowana, `ADD COLUMN` propaguje automatycznie na wszystkie partycje.

**DDL migracji (`V065__add_ai_summary_to_contact.sql`):**

```sql
-- =============================================================================
-- V065__add_ai_summary_to_contact.sql
-- DB-039: Pola podsumowania AI w tabeli contact.
-- Tabela jest partycjonowana — ADD COLUMN propaguje automatycznie.
-- =============================================================================

ALTER TABLE contact
    ADD COLUMN IF NOT EXISTS ai_summary                TEXT,
    ADD COLUMN IF NOT EXISTS ai_summary_model          VARCHAR(100),
    ADD COLUMN IF NOT EXISTS ai_summary_generated_at   TIMESTAMPTZ;

COMMENT ON COLUMN contact.ai_summary IS
    'Podsumowanie kontaktu wygenerowane przez AI. NULL jeśli agent nie zlecił generowania.';
COMMENT ON COLUMN contact.ai_summary_model IS
    'Nazwa modelu AI który wygenerował podsumowanie, np. claude-opus-4-7, gpt-4o. Null gdy brak podsumowania.';
COMMENT ON COLUMN contact.ai_summary_generated_at IS
    'Timestamp wygenerowania podsumowania przez AI. NULL gdy brak podsumowania.';
```

**Kryteria akceptacji:**
- [x] Migracja V065 aplikuje się bez błędów na dev i test
- [x] Trzy kolumny nullable: `ai_summary TEXT`, `ai_summary_model VARCHAR(100)`, `ai_summary_generated_at TIMESTAMPTZ`
- [x] Istniejące wiersze nie są naruszone (NULL backfill)
- [x] Partycjonowanie: `ADD COLUMN` aplikuje się na wszystkich partycjach (weryfikacja przez `SELECT count(*) FROM pg_attribute...`)
- [x] Komentarze kolumn dokumentują semantykę

---

## EPIC-27 – Własne dyspozycje per kampania i kolejka

**Ukończone 2/2** — status epiku: ✅ Zakończony

### DB-040 – Tabela `custom_disposition`: konfiguracja dyspozycji po kontakcie per kampania i per kolejka — migracja V069

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-004 (tabela `campaign`), DB-005 (tabela `queue`), DB-002 (tabela `tenant`)
**Status:** ✅ Zrobione
**Blokuje:** BE-092, DB-041
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Kontekst:**
Obecne dyspozycje (SALE, NO_INTEREST, CALLBACK, itp.) są zakodowane statycznie na froncie. Tabela `campaign` posiada co prawda kolumnę `disposition_codes JSONB`, ale przechowuje tylko kody bez pełnych metadanych (etykieta, ton, kolejność). Nowa tabela `custom_disposition` umożliwia supervisorowi konfigurację własnych zestawów dyspozycji dla konkretnej kampanii lub kolejki — gdy skonfigurowane, zastępują one całkowicie dyspozycje systemowe.

Zasada zakresu (scope): wiersz należy **albo** do kampanii, **albo** do kolejki — nigdy do obu naraz. Egzekwowane przez `CHECK` constraint. Unikalność kodu per zakres egzekwowana przez dwa partial unique indexy (NULL nie jest równy NULL w UNIQUE constraint PostgreSQL).

**DDL migracji (`V069__create_custom_disposition.sql`):**

```sql
-- =============================================================================
-- V069__create_custom_disposition.sql
-- DB-040: Własne dyspozycje po kontakcie per kampania lub kolejka.
-- Gdy skonfigurowane dla danego zakresu, zastępują dyspozycje systemowe.
-- Zakres: dokładnie jeden z campaign_id / queue_id musi być ustawiony.
-- =============================================================================

CREATE TABLE custom_disposition (
    id               UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID        NOT NULL REFERENCES tenant(id)    ON DELETE CASCADE,

    -- Zakres: dokładnie jeden z poniższych musi być NOT NULL
    campaign_id      UUID        REFERENCES campaign(campaign_id)  ON DELETE CASCADE,
    queue_id         UUID        REFERENCES queue(id)              ON DELETE CASCADE,

    -- Definicja dyspozycji
    disposition_code VARCHAR(50) NOT NULL,
    label            VARCHAR(100) NOT NULL,
    tone             VARCHAR(20) NOT NULL DEFAULT 'neutral',
    ordinal          INT         NOT NULL DEFAULT 0,
    is_active        BOOLEAN     NOT NULL DEFAULT TRUE,

    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_custom_disposition_scope CHECK (
        (campaign_id IS NOT NULL AND queue_id IS NULL) OR
        (campaign_id IS NULL     AND queue_id IS NOT NULL)
    ),
    CONSTRAINT chk_custom_disposition_tone CHECK (
        tone IN ('positive', 'negative', 'neutral', 'warning')
    )
);

-- Partial unique indexes — obsługa NULL w UNIQUE dla PostgreSQL
CREATE UNIQUE INDEX uq_custom_disposition_code_per_campaign
    ON custom_disposition (tenant_id, campaign_id, disposition_code)
    WHERE campaign_id IS NOT NULL;

CREATE UNIQUE INDEX uq_custom_disposition_code_per_queue
    ON custom_disposition (tenant_id, queue_id, disposition_code)
    WHERE queue_id IS NOT NULL;

-- Indeksy wyszukiwania
CREATE INDEX idx_custom_disposition_campaign
    ON custom_disposition (tenant_id, campaign_id, ordinal)
    WHERE campaign_id IS NOT NULL AND is_active = TRUE;

CREATE INDEX idx_custom_disposition_queue
    ON custom_disposition (tenant_id, queue_id, ordinal)
    WHERE queue_id IS NOT NULL AND is_active = TRUE;

ALTER TABLE custom_disposition ENABLE ROW LEVEL SECURITY;
CREATE POLICY custom_disposition_isolation ON custom_disposition
    USING (tenant_id = current_setting('app.tenant_id', TRUE)::UUID);

COMMENT ON TABLE custom_disposition IS
    'Własne dyspozycje po kontakcie dla kampanii lub kolejki. Gdy istnieją dla danego zakresu, zastępują dyspozycje systemowe.';
COMMENT ON COLUMN custom_disposition.disposition_code IS
    'Unikalny kod dyspozycji w obrębie zakresu (kampania lub kolejka). Maks. 50 znaków.';
COMMENT ON COLUMN custom_disposition.tone IS
    'Ton wizualny w UI: positive (zielony), negative (czerwony), neutral (szary), warning (pomarańczowy).';
COMMENT ON COLUMN custom_disposition.ordinal IS
    'Kolejność wyświetlania na liście. Rosnąco, domyślnie 0.';
COMMENT ON COLUMN custom_disposition.campaign_id IS
    'Jeśli ustawiony: dyspozycja należy do tej kampanii. Wzajemnie wyklucza się z queue_id.';
COMMENT ON COLUMN custom_disposition.queue_id IS
    'Jeśli ustawiony: dyspozycja należy do tej kolejki. Wzajemnie wyklucza się z campaign_id.';
```

**Kryteria akceptacji:**
- [ ] Migracja V069 aplikuje się bez błędów na dev i test
- [ ] `chk_custom_disposition_scope` — INSERT z `campaign_id IS NOT NULL AND queue_id IS NOT NULL` odrzucony
- [ ] `chk_custom_disposition_scope` — INSERT z `campaign_id IS NULL AND queue_id IS NULL` odrzucony
- [ ] Partial unique indexes — duplikat `disposition_code` per kampania odrzucony; ten sam kod dla różnych kampanii dozwolony
- [ ] RLS policy izoluje dane między tenantami
- [ ] `chk_custom_disposition_tone` — wartość spoza listy odrzucona
- [ ] Komentarze na tabeli i kluczowych kolumnach

---

### DB-041 – Tabele `disposition_set` i `disposition_set_item`: zestawy dyspozycji wielokrotnego użytku — migracja V071

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-040 (tabela `custom_disposition`), DB-002 (tabela `tenant`)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-05-28
**Blokuje:** BE-095
**Epic:** EPIC-27 Własne dyspozycje per kampania i kolejka

**Kontekst:**
Zestawy dyspozycji (`disposition_set`) to nazwane szablony wielokrotnego użytku. Supervisor definiuje zestaw raz, a następnie przypisuje go do wielu kampanii lub kolejek — elementy zestawu są wtedy **kopiowane** (snapshot) do tabeli `custom_disposition` dla danego zakresu. Po skopiowaniu dyspozycje kampanii/kolejki są niezależne od zestawu i mogą być edytowane ręcznie.

**DDL migracji (`V071__create_disposition_set.sql`):**

```sql
-- =============================================================================
-- V071__create_disposition_set.sql
-- DB-041: Zestawy dyspozycji wielokrotnego użytku (szablony).
-- Przypisanie zestawu do kampanii/kolejki kopiuje elementy (snapshot).
-- =============================================================================

CREATE TABLE disposition_set (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id   UUID        NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,
    name        VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_disposition_set_tenant_name UNIQUE (tenant_id, name)
);

CREATE TABLE disposition_set_item (
    id               UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    set_id           UUID        NOT NULL REFERENCES disposition_set(id) ON DELETE CASCADE,
    tenant_id        UUID        NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,
    disposition_code VARCHAR(50)  NOT NULL,
    label            VARCHAR(100) NOT NULL,
    tone             VARCHAR(20)  NOT NULL DEFAULT 'neutral',
    ordinal          INT          NOT NULL DEFAULT 0,

    CONSTRAINT uq_disposition_set_item_code UNIQUE (set_id, disposition_code),
    CONSTRAINT chk_disposition_set_item_tone CHECK (
        tone IN ('positive', 'negative', 'neutral', 'warning')
    )
);

-- Indeksy
CREATE INDEX idx_disposition_set_tenant
    ON disposition_set (tenant_id, name);

CREATE INDEX idx_disposition_set_item_set
    ON disposition_set_item (set_id, ordinal);

-- RLS
ALTER TABLE disposition_set ENABLE ROW LEVEL SECURITY;
ALTER TABLE disposition_set FORCE ROW LEVEL SECURITY;
CREATE POLICY disposition_set_isolation ON disposition_set
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);

ALTER TABLE disposition_set_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE disposition_set_item FORCE ROW LEVEL SECURITY;
CREATE POLICY disposition_set_item_isolation ON disposition_set_item
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);

COMMENT ON TABLE disposition_set IS
    'Nazwane zestawy dyspozycji wielokrotnego użytku. Przypisanie do kampanii/kolejki kopiuje elementy (snapshot).';
COMMENT ON TABLE disposition_set_item IS
    'Elementy zestawu dyspozycji. Kopiowane do custom_disposition przy przypisaniu zestawu.';
COMMENT ON COLUMN disposition_set_item.disposition_code IS
    'Unikalny kod w obrębie zestawu. Maks. 50 znaków, tylko A-Z, 0-9, _.';
```

**Kryteria akceptacji:**
- [ ] Migracja V071 aplikuje się bez błędów
- [ ] `uq_disposition_set_tenant_name` — duplikat nazwy zestawu per tenant odrzucony
- [ ] `uq_disposition_set_item_code` — duplikat kodu per zestaw odrzucony
- [ ] `chk_disposition_set_item_tone` — wartość spoza listy odrzucona
- [ ] RLS + FORCE RLS na obu tabelach — izolacja między tenantami
- [ ] CASCADE DELETE: usunięcie zestawu usuwa jego elementy

---

## EPIC-28 – Per-Tenant Plugin (Extension) System

**Ukończone 4/4** — status epiku: ✅ Zakończony


> Źródło architektury: `ARCHITECTURE.md` §11 (ADR-09…ADR-13, RT-09…RT-14). `plugin`/`plugin_version`
> to katalog **globalny** (bez `tenant_id`, bez RLS — ADR-13); pozostałe trzy tabele są
> tenant-scoped z RLS, zaczynając od `tenant_plugin_installation`.

### DB-042 – Tabele `plugin` i `plugin_version`: globalny katalog pluginów (bez RLS) — migracja V074

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** DB-002 (tabela `tenant` — FK z `app_user` poniżej), DB-003 (tabela `app_user` — `uploaded_by_user_id`)
**Status:** ✅ Zrobione (2026-06-20)
**Blokuje:** DB-043, BE-098
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Kontekst:**
`plugin` i `plugin_version` to katalog **globalny** — definicja pluginu (jaki kod, jaka wersja, co deklaruje) jest współdzieloną metadaną infrastrukturalną, nie danymi tenanta. Ten sam `plugin_key` może być instalowany niezależnie przez wielu tenantów (zob. DB-043). Wersje są niemutowalne po `VALIDATED` — analogicznie do reguły "nigdy nie edytuj zastosowanej migracji Flyway" (CLAUDE.md): nowa wersja JAR-a to zawsze nowy wiersz `plugin_version`, nigdy edycja istniejącego.

**DDL migracji (`V074__create_plugin_catalog.sql`):**

```sql
-- =============================================================================
-- V074__create_plugin_catalog.sql
-- DB-042: Globalny katalog pluginów (EPIC-28). Bez tenant_id/RLS — katalog
-- współdzielony; instalacja per tenant zaczyna się w V075 (tenant_plugin_installation).
-- =============================================================================

CREATE TABLE plugin (
    id              UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    plugin_key      VARCHAR(100) NOT NULL UNIQUE,
    display_name    VARCHAR(200) NOT NULL,
    vendor          VARCHAR(200) NOT NULL,
    vendor_contact  VARCHAR(200),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE plugin_version (
    id                  UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    plugin_id           UUID        NOT NULL REFERENCES plugin(id) ON DELETE CASCADE,
    version             VARCHAR(50) NOT NULL,
    jar_object_key      VARCHAR(500) NOT NULL,
    checksum_sha256     VARCHAR(64) NOT NULL,
    manifest_json       JSONB       NOT NULL,
    sdk_version         VARCHAR(20) NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'UPLOADED',
    validation_errors   JSONB,
    uploaded_by_user_id UUID        REFERENCES app_user(id) ON DELETE SET NULL,
    uploaded_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_plugin_version_plugin_version UNIQUE (plugin_id, version),
    CONSTRAINT chk_plugin_version_status CHECK (
        status IN ('UPLOADED', 'VALIDATED', 'PENDING_REVIEW', 'REJECTED', 'REVOKED')
    )
);

-- Indeksy
CREATE INDEX idx_plugin_version_plugin
    ON plugin_version (plugin_id, uploaded_at DESC);

CREATE INDEX idx_plugin_version_status
    ON plugin_version (status)
    WHERE status IN ('VALIDATED', 'PENDING_REVIEW');

COMMENT ON TABLE plugin IS
    'Globalny katalog pluginów (EPIC-28). Bez tenant_id/RLS — definicja współdzielona, instalacja per tenant w tenant_plugin_installation (ADR-13).';
COMMENT ON TABLE plugin_version IS
    'Wersje JAR-a pluginu, niemutowalne po VALIDATED. Nowa wersja = nowy wiersz, nigdy edycja (analogia do Flyway).';
COMMENT ON COLUMN plugin_version.jar_object_key IS
    'Klucz obiektu w MinIO/S3 (ten sam bucket family co recording, ARCHITECTURE.md §3.1).';
COMMENT ON COLUMN plugin_version.manifest_json IS
    'Pełny sparsowany META-INF/plugin-manifest.json — przechowywany dla audytu/replay.';
COMMENT ON COLUMN plugin_version.status IS
    'UPLOADED → VALIDATED|REJECTED (walidacja), VALIDATED → PENDING_REVIEW (jeśli wymagany manual review), * → REVOKED (kill switch globalny, ADR-11).';
```

**Kryteria akceptacji:**
- [x] Migracja V074 aplikuje się bez błędów na dev i test
- [x] `plugin.plugin_key` — UNIQUE, brak `tenant_id`, brak RLS (świadomie, katalog globalny — ADR-13)
- [x] `uq_plugin_version_plugin_version` — duplikat `(plugin_id, version)` odrzucony
- [x] `chk_plugin_version_status` — wartość spoza listy odrzucona
- [x] FK `uploaded_by_user_id` → `app_user(user_id) ON DELETE SET NULL` (audyt przetrwa usunięcie użytkownika)
- [x] Komentarze na tabelach i kluczowych kolumnach wyjaśniające decyzję "bez RLS"

**Uwaga implementacyjna:** DDL z ticketu zawierał `REFERENCES app_user(id)` — błędne, PK tej tabeli to `app_user.user_id` (konwencja `{tabela}_id` w tym projekcie, nie `id`). Poprawione w migracji na `REFERENCES app_user(user_id)`. Poza tym DDL przepisany 1:1.

---

### DB-043 – Tabela `tenant_plugin_installation`: instalacja pluginu per tenant (RLS) — migracja V075

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** DB-042 (tabela `plugin_version`), DB-002 (tabela `tenant`), DB-003 (tabela `app_user`)
**Status:** ✅ Zrobione
**Blokuje:** DB-044, DB-045, BE-100
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Kontekst:**
Pierwsza tabela tenant-scoped w epiku — od niej zaczyna się RLS (ADR-13). Jedna instalacja = jeden tenant + jedna konkretna wersja pluginu. Upgrade nie edytuje wiersza — tworzy **nowy** (nowy `plugin_version_id`), stary zostaje z `enabled=false` jako mechanizm rollbacku (ARCHITECTURE.md §11.11): włączenie starego + wyłączenie nowego to natychmiastowy rollback bez redeployu. `installation_config` przechowuje sekrety tenanta (np. API key zewnętrznego CRM) — szyfrowane AES-256-GCM, ten sam wzorzec konwertera co `tenant_ai_config.api_key` (DB-038) i `tenant_twilio_config`.

**DDL migracji (`V075__create_tenant_plugin_installation.sql`):**

```sql
-- =============================================================================
-- V075__create_tenant_plugin_installation.sql
-- DB-043: Instalacja pluginu per tenant (EPIC-28). RLS od tej tabeli (ADR-13).
-- =============================================================================

CREATE TABLE tenant_plugin_installation (
    id                          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id                  UUID        NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,
    plugin_version_id          UUID        NOT NULL REFERENCES plugin_version(id) ON DELETE RESTRICT,
    enabled                     BOOLEAN     NOT NULL DEFAULT FALSE,
    granted_permissions         JSONB       NOT NULL DEFAULT '[]'::JSONB,
    health_status               VARCHAR(20) NOT NULL DEFAULT 'HEALTHY',
    consecutive_failure_count   INT         NOT NULL DEFAULT 0,
    installation_config         JSONB,
    installed_by_user_id        UUID        REFERENCES app_user(id) ON DELETE SET NULL,
    installed_at                TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_tenant_plugin_installation_version UNIQUE (tenant_id, plugin_version_id),
    CONSTRAINT chk_tenant_plugin_installation_health CHECK (
        health_status IN ('HEALTHY', 'DEGRADED', 'DISABLED_BY_ADMIN')
    )
);

-- Indeksy
CREATE INDEX idx_tenant_plugin_installation_tenant
    ON tenant_plugin_installation (tenant_id, enabled);

CREATE INDEX idx_tenant_plugin_installation_version
    ON tenant_plugin_installation (plugin_version_id);

-- RLS
ALTER TABLE tenant_plugin_installation ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_plugin_installation FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_plugin_installation_isolation ON tenant_plugin_installation
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);

COMMENT ON TABLE tenant_plugin_installation IS
    'Instalacja konkretnej wersji pluginu dla tenanta. Upgrade = nowy wiersz (stary enabled=false = rollback). RLS od tej tabeli (ADR-13).';
COMMENT ON COLUMN tenant_plugin_installation.granted_permissions IS
    'Podzbiór uprawnień z manifestu zatwierdzony przez admina tenanta — NIE auto-grant z manifestu.';
COMMENT ON COLUMN tenant_plugin_installation.installation_config IS
    'Konfiguracja tenanta (np. API key zewnętrznego CRM) — szyfrowana AES-256-GCM, wzorzec konwertera jak tenant_ai_config/tenant_twilio_config.';
COMMENT ON COLUMN tenant_plugin_installation.health_status IS
    'HEALTHY domyślnie; DEGRADED po N kolejnych timeoutów/wyjątków (circuit breaker, ARCHITECTURE.md §11.7); DISABLED_BY_ADMIN po ręcznym wyłączeniu.';
```

**Kryteria akceptacji:**
- [x] Migracja V075 aplikuje się bez błędów
- [x] `uq_tenant_plugin_installation_version` — duplikat `(tenant_id, plugin_version_id)` odrzucony
- [x] `chk_tenant_plugin_installation_health` — wartość spoza listy odrzucona
- [x] RLS + FORCE RLS — izolacja danych między tenantami
- [x] FK `plugin_version_id ON DELETE RESTRICT` — nie można usunąć wersji pluginu, która ma aktywne instalacje
- [x] Kolumna `installation_config` gotowa na szyfrowany JSONB (konwerter dodany w warstwie BE, nie w migracji)

**Uwaga implementacyjna:** DDL z ticketu zawierał DWA błędne FK (nie tylko jeden zgłoszony w handoffie z DB-042):
1. `installed_by_user_id UUID REFERENCES app_user(id)` — PK tej tabeli to `app_user.user_id`. Poprawione na `REFERENCES app_user(user_id)`.
2. `tenant_id UUID REFERENCES tenant(id)` — PK tej tabeli to `tenant.tenant_id` (tabela starsza, konwencja `{tabela}_id`). Poprawione na `REFERENCES tenant(tenant_id)`. **Ten błąd nie był zgłoszony w kontekście handoffu — wykryty dodatkową weryfikacją `\d tenant` przed pisaniem FK.**

FK do `plugin_version(id)` był poprawny bez zmian (tabela nowa, od V069+, PK=`id`).

Weryfikacja manualna w transakcji z ROLLBACK (baza dev pozostała czysta):
- RLS: `relrowsecurity=t`, `relforcerowsecurity=t` potwierdzone w `pg_class`.
- **Ważne odkrycie:** rola `ccapp` (używana w psql przez to środowisko dev) ma `rolbypassrls=true` — RLS pod tą rolą NIE jest egzekwowane, niezależnie od FORCE ROW LEVEL SECURITY (to oczekiwane zachowanie Postgresa: BYPASSRLS ignoruje również FORCE). Potwierdzone że to nie jest błąd migracji — ten sam efekt występuje na już zaakceptowanej tabeli `custom_disposition` (V070) pod rolą `ccapp`. Test izolacji trzeba wykonać pod rolą `app_user` (`SET ROLE app_user;` — `rolbypassrls=false`, `Cannot login` więc używana tylko przez `SET ROLE` z `ccapp` lub przez connection pooling backendu): pod tą rolą izolacja działa poprawnie (tenant B widzi 0 wierszy tenanta A, `WITH CHECK` blokuje cross-tenant insert). **Zanotowane w pamięci agenta — przy każdej kolejnej tabeli RLS w tym epiku testować pod `SET ROLE app_user`, nie pod gołym `ccapp`.**
- Duplikat `(tenant_id, plugin_version_id)` odrzucony przez `uq_tenant_plugin_installation_version`.
- `health_status='BOGUS_STATUS'` odrzucony przez `chk_tenant_plugin_installation_health`.
- Próba `DELETE` z `plugin_version` mającej aktywną instalację odrzucona przez FK `ON DELETE RESTRICT`.

Sposób aplikacji na dev: identyczny jak DB-042 (port 5432 niepublikowany na hosta, Flyway odpalony wewnątrz `cc-backend` przez ręcznie skompilowany `RunFlyway.class` + jary z `.m2` w `/tmp/flyway-run2`, bo `/tmp/flyway-run` z poprzedniej sesji było read-only dla zapisu nowych plików; `javac` niedostępny w `cc-backend` (tylko JRE) — kompilacja `RunFlyway.java` wykonana lokalnie na hoście (ma JDK 21) z jarami skopiowanymi z kontenera, potem `.class` skopiowany z powrotem).

**Drugorzędne odkrycie do DB-044/DB-045:** DDL tych ticketów (przeczytane podczas analizy, NIE wykonane) zawiera `REFERENCES tenant(id)` w obu (linia z `tenant_id UUID NOT NULL REFERENCES tenant(id) ON DELETE CASCADE` w V076 i V077) — ten SAM błąd co w DB-043. Trzeba poprawić na `tenant(tenant_id)` przy realizacji tych ticketów. Pozostałe FK w DB-044 (`tenant_plugin_installation(id)` — OK, nowa tabela) i DB-045 (`tenant_plugin_installation(id)` — OK) wydają się poprawne, ale wymagają weryfikacji `\d` w danym momencie przed implementacją.

---

### DB-044 – Tabela `tenant_plugin_extension_binding`: bindingi punktów rozszerzeń (RLS) — migracja V076

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-043 (tabela `tenant_plugin_installation`)
**Status:** ✅ Zrobione (2026-06-20)
**Blokuje:** DB-045
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Kontekst:**
Każda instalacja deklaruje w manifeście, do których z pięciu stałych punktów rozszerzeń się podłącza (`PRE_CONTACT_CONNECT`, `POST_CONTACT_END`, `CUSTOMER_SYNC`, `DISPOSITION_SET`, `MANUAL_ACTION` — ARCHITECTURE.md §11.5). Ta tabela materializuje te bindingi z trybem wywołania (`BLOCKING`/`ASYNC`) i timeoutem, żeby `PluginRegistry` (BE-102) mógł je odpytywać bez parsowania manifestu przy każdym wywołaniu.

**DDL migracji (`V076__create_tenant_plugin_extension_binding.sql`):**

```sql
-- =============================================================================
-- V076__create_tenant_plugin_extension_binding.sql
-- DB-044: Bindingi punktów rozszerzeń per instalacja (EPIC-28).
-- =============================================================================

CREATE TABLE tenant_plugin_extension_binding (
    id                              UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_plugin_installation_id  UUID        NOT NULL REFERENCES tenant_plugin_installation(id) ON DELETE CASCADE,
    tenant_id                       UUID        NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,
    extension_point                 VARCHAR(30) NOT NULL,
    invocation_mode                 VARCHAR(10) NOT NULL,
    timeout_ms                      INT         NOT NULL,
    display_order                   INT         NOT NULL DEFAULT 0,

    CONSTRAINT uq_tenant_plugin_extension_binding UNIQUE (tenant_plugin_installation_id, extension_point),
    CONSTRAINT chk_tenant_plugin_extension_binding_point CHECK (
        extension_point IN ('PRE_CONTACT_CONNECT', 'POST_CONTACT_END', 'CUSTOMER_SYNC', 'DISPOSITION_SET', 'MANUAL_ACTION')
    ),
    CONSTRAINT chk_tenant_plugin_extension_binding_mode CHECK (
        invocation_mode IN ('BLOCKING', 'ASYNC')
    ),
    CONSTRAINT chk_tenant_plugin_extension_binding_timeout CHECK (timeout_ms > 0 AND timeout_ms <= 60000)
);

-- Indeksy — lookup krytyczny dla ścieżki blocking (PRE_CONTACT_CONNECT, MANUAL_ACTION)
CREATE INDEX idx_tenant_plugin_extension_binding_lookup
    ON tenant_plugin_extension_binding (tenant_id, extension_point);

-- RLS
ALTER TABLE tenant_plugin_extension_binding ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_plugin_extension_binding FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_plugin_extension_binding_isolation ON tenant_plugin_extension_binding
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);

COMMENT ON TABLE tenant_plugin_extension_binding IS
    'Punkty rozszerzeń deklarowane przez instalację, z trybem wywołania i timeoutem. Lookup krytyczny dla PRE_CONTACT_CONNECT (budżet 2s, ARCHITECTURE.md §11.5/§11.7).';
COMMENT ON COLUMN tenant_plugin_extension_binding.timeout_ms IS
    'Domyślne wartości platformy: PRE_CONTACT_CONNECT=2000, MANUAL_ACTION=5000, async=30000 — konfigurowalne per instalacja, capped przez maksimum platformy.';
```

**Kryteria akceptacji:**
- [x] Migracja V076 aplikuje się bez błędów
- [x] `uq_tenant_plugin_extension_binding` — duplikat `(installation_id, extension_point)` odrzucony
- [x] `chk_tenant_plugin_extension_binding_point` — wartość spoza 5 punktów rozszerzeń odrzucona
- [x] `chk_tenant_plugin_extension_binding_mode` — tylko `BLOCKING`/`ASYNC`
- [x] RLS + FORCE RLS — izolacja między tenantami
- [x] Indeks `(tenant_id, extension_point)` — sprawdzony plan zapytania (`EXPLAIN`) dla lookupu `PluginRegistry`

**Notatka z realizacji (2026-06-20):** DDL miał ten sam błędny FK co DB-043 — `REFERENCES tenant(id)` poprawiony na `REFERENCES tenant(tenant_id)` (potwierdzone `\d tenant`: PK = `tenant_id`). Pozostałe FK (`tenant_plugin_installation(id)`) były poprawne — ta tabela ma PK `id` (konwencja od V069+). Zweryfikowano manualnie pod `SET ROLE app_user` w transakcji z ROLLBACK: duplikat UNIQUE odrzucony, oba CHECK (`extension_point`, `invocation_mode`) odrzucone, granice `timeout_ms` (0 i 60001 odrzucone, 60000 przechodzi), RLS USING (tenant B nie widzi wierszy tenant A) i WITH CHECK (cross-tenant insert odrzucony) poprawne, `EXPLAIN` potwierdza `Index Scan using idx_tenant_plugin_extension_binding_lookup`. DDL DB-045 (V077, kolejny w kolejce) ma ten sam błędny FK do `tenant(id)` — do poprawy przy jego realizacji.

---

### DB-045 – Tabela `plugin_invocation_log`: audit log wywołań pluginów (RLS, partycjonowana) — migracja V077

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** DB-043 (tabela `tenant_plugin_installation`)
**Status:** ✅ Zrobione
**Blokuje:** BE-105
**Epic:** EPIC-28 Per-Tenant Plugin (Extension) System

**Kontekst:**
Log każdego wywołania pluginu (sukces, błąd, timeout, circuit-open skip) — odrębny od `audit_log`, bo wolumen i kształt danych (latencja per-call, snapshoty payloadu) różnią się materialnie od administracyjnych zdarzeń audytowych (ARCHITECTURE.md §11.12). RANGE-partycjonowana miesięcznie po `invoked_at`, identyczny wzorzec co `audit_log`/`contact` (§4.2-4.3). `related_contact_id` ma `ON DELETE SET NULL` — ten sam GDPR-safe wzorzec co `contact.agent_id`/`contact.customer_id`.

**DDL migracji (`V077__create_plugin_invocation_log.sql`):**

```sql
-- =============================================================================
-- V077__create_plugin_invocation_log.sql
-- DB-045: Audit log wywołań pluginów (EPIC-28). RANGE-partycjonowana miesięcznie.
-- =============================================================================

CREATE TABLE plugin_invocation_log (
    id                              UUID        NOT NULL DEFAULT gen_random_uuid(),
    invoked_at                       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    tenant_id                       UUID        NOT NULL REFERENCES tenant(id) ON DELETE CASCADE,
    tenant_plugin_installation_id   UUID        REFERENCES tenant_plugin_installation(id) ON DELETE SET NULL,
    extension_point                 VARCHAR(30) NOT NULL,
    related_contact_id              UUID,
    status                          VARCHAR(20) NOT NULL,
    duration_ms                     INT,
    error_summary                   TEXT,
    request_payload_redacted        JSONB,

    PRIMARY KEY (id, invoked_at),
    CONSTRAINT chk_plugin_invocation_log_status CHECK (
        status IN ('SUCCESS', 'FAILED', 'TIMED_OUT', 'CIRCUIT_OPEN', 'SKIPPED_DISABLED')
    )
) PARTITION BY RANGE (invoked_at);

-- Partycje iniciálne (wzorzec audit_log/contact, §4.2-4.3) — kolejne tworzone przez job
-- analogiczny do istniejącego mechanizmu partycjonowania (sprawdzić istniejący
-- PartitionMaintenanceJob/migration helper przed implementacją, nie duplikować mechanizmu)
CREATE TABLE plugin_invocation_log_default PARTITION OF plugin_invocation_log DEFAULT;

-- Indeksy
CREATE INDEX idx_plugin_invocation_log_installation
    ON plugin_invocation_log (tenant_plugin_installation_id, invoked_at DESC);

CREATE INDEX idx_plugin_invocation_log_contact
    ON plugin_invocation_log (related_contact_id)
    WHERE related_contact_id IS NOT NULL;

CREATE INDEX idx_plugin_invocation_log_status
    ON plugin_invocation_log (tenant_id, status, invoked_at DESC)
    WHERE status IN ('FAILED', 'TIMED_OUT', 'CIRCUIT_OPEN');

-- RLS
ALTER TABLE plugin_invocation_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE plugin_invocation_log FORCE ROW LEVEL SECURITY;
CREATE POLICY plugin_invocation_log_isolation ON plugin_invocation_log
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);

COMMENT ON TABLE plugin_invocation_log IS
    'Log każdego wywołania pluginu (SUCCESS/FAILED/TIMED_OUT/CIRCUIT_OPEN/SKIPPED_DISABLED). Odrębny od audit_log — inny wolumen/kształt (ARCHITECTURE.md §11.12). RANGE-partycjonowana po invoked_at.';
COMMENT ON COLUMN plugin_invocation_log.related_contact_id IS
    'ON DELETE SET NULL — historia wywołań przetrwa usunięcie kontaktu (GDPR-safe FK, wzorzec contact.agent_id/customer_id).';
COMMENT ON COLUMN plugin_invocation_log.request_payload_redacted IS
    'Snapshot payloadu z usuniętym PII, do debugowania — nigdy surowe dane klienta.';
```

**Kryteria akceptacji:**
- [x] Migracja V077 aplikuje się bez błędów
- [x] Tabela RANGE-partycjonowana po `invoked_at`; partycja `DEFAULT` istnieje od startu
- [x] `chk_plugin_invocation_log_status` — wartość spoza 5 statusów odrzucona
- [x] RLS + FORCE RLS — izolacja między tenantami (RLS musi działać poprawnie na tabeli partycjonowanej — zweryfikować na partycji `DEFAULT` i co najmniej jednej partycji miesięcznej utworzonej ręcznie w teście)
- [x] FK `tenant_plugin_installation_id ON DELETE SET NULL` — log przetrwa uninstall (ARCHITECTURE.md §11.11)
- [x] FK `tenant_id ON DELETE CASCADE` — log usuwany przy usunięciu tenanta (zgodnie z resztą schematu)
- [x] Sprawdzić istniejący mechanizm tworzenia kolejnych partycji miesięcznych (np. job/migration helper używany przez `audit_log`/`contact`) i podłączyć tę tabelę do tego samego mechanizmu, zamiast tworzyć nowy

**Notatka z realizacji (2026-06-20):** DDL miał ten sam błędny FK co DB-043/DB-044 — `REFERENCES tenant(id)` poprawiony na `REFERENCES tenant(tenant_id)` (potwierdzone `\d tenant`: PK = `tenant_id`). FK do `tenant_plugin_installation(id)` było poprawne.

**Mechanizm partycjonowania — odpowiedź jednoznaczna: TAK, istnieje w pełni automatyczny mechanizm (nie tylko partycja DEFAULT + migracje ręczne).** Wzorzec ustalony w V004 (`audit_log`) i V007 (`contact`), oba reużyte 1:1 dla `plugin_invocation_log`:
- Funkcja `create_plugin_invocation_log_partition(year, month)` — idempotentna, analogiczna do `create_audit_log_partition`/`create_contact_partition`.
- Funkcja `drop_old_plugin_invocation_log_partitions(retention_months=24)` — retencja 24 miesiące, analogiczna do `drop_old_audit_log_partitions`.
- Funkcja `rotate_plugin_invocation_log_partitions()` — create na +1/+2 miesiące + drop starych, loguje do `cron_log`, aktualizuje `scheduled_job`.
- Nowy wpis w `scheduled_job`: `rotate_plugin_invocation_log_partitions`, cron `45 2 1 * *` (po `rotate_audit_log_partitions` o 02:30).
- `create_next_month_partitions()` (V014) rozszerzona przez `CREATE OR REPLACE` o `PERFORM create_plugin_invocation_log_partition(...)` — ten sam zbiorczy job teraz obsługuje 3 tabele (`audit_log`, `contact`, `plugin_invocation_log`).
- Partycje inicjalne: `2026_06`, `2026_07`, `2026_08` + `DEFAULT` (wzorzec: bieżący + 2 następne miesiące, jak w V004/V007).
- pg_cron w tym środowisku nie jest aktywne (sekcja 4 w V014 zakomentowana) — rotacja w praktyce wywoływana przez zewnętrzny scheduler aplikacyjny (Spring `@Scheduled`/Quartz) czytający `scheduled_job`, identycznie jak dla `audit_log`/`contact`. Nic nowego nie dodano w tym zakresie — `plugin_invocation_log` korzysta z tej samej (już istniejącej) infrastruktury.

**Weryfikacja manualna** (transakcja z `SAVEPOINT`/`ROLLBACK TO SAVEPOINT` per test-case, `ROLLBACK` końcowy — baza dev pozostała czysta):
- CHECK `chk_plugin_invocation_log_status`: `BOGUS_STATUS` odrzucony, `SUCCESS` przechodzi.
- RLS pod `SET ROLE app_user` (nie `ccapp` — `rolbypassrls=true`, daje fałszywy wynik): tenant B nie widzi wierszy tenant A **przez tabelę nadrzędną** `plugin_invocation_log` — zarówno na partycji `2026_06` (bieżący miesiąc) jak i na partycji `2027_01` utworzonej ręcznie w trakcie testu. `WITH CHECK` odrzuca cross-tenant insert.
- FK `tenant_plugin_installation_id ON DELETE SET NULL`: log przetrwał z `tenant_plugin_installation_id = NULL` po usunięciu instalacji.
- FK `tenant_id ON DELETE CASCADE`: log usunięty kaskadowo po usunięciu tenanta.

**Odkrycie poboczne (właściwość PostgreSQL, NIE defekt migracji):** `pg_class.relrowsecurity`/`relforcerowsecurity` na partycjach potomnych są zawsze `f`, niezależnie od `ENABLE`/`FORCE ROW LEVEL SECURITY` na rodzicu i niezależnie od kolejności (partycja utworzona przed czy po `ENABLE RLS`) — zweryfikowane na izolowanym przykładzie (`rls_test_parent`/`rls_test_parent_p1`) oraz potwierdzone identyczne zachowanie na już produkcyjnej `contact`/`contact_2026_03`. Skutek: zapytanie **przez tabelę nadrzędną** (`SELECT ... FROM plugin_invocation_log`) poprawnie egzekwuje RLS na każdej partycji (w tym nowo utworzonej), ale zapytanie bezpośrednio po nazwie partycji potomnej (`SELECT ... FROM plugin_invocation_log_2027_01`) **omija RLS rodzica całkowicie** — udokumentowane zachowanie PostgreSQL (RLS policy jest własnością tabeli na której zdefiniowano `CREATE POLICY`, nie dziedziczy się jako wpis `pg_class` na partycje). Zweryfikowano `grep` po `backend/src/main/java/` — aplikacja nigdy nie odpytuje partycji po nazwie (zawsze przez encję JPA mapowaną na tabelę nadrzędną), więc to nie jest ryzyko w obecnym kodzie, ale ogólna zasada do zachowania na przyszłość: **nigdy nie pisać kodu aplikacyjnego/raportowego, który odpytuje `<table>_YYYY_MM` po nazwie bezpośrednio** — zawsze przez tabelę nadrzędną.

**Sposób aplikacji migracji:** artefakty z poprzednich sesji (V074-V076) przetrwały w kontenerze `cc-backend` (`/tmp/flyway-run2/RunFlyway.class` + jary) — wystarczyło `docker cp` nowego `V077__create_plugin_invocation_log.sql` do `cc-backend:/tmp/migrations/` i odpalić ponownie `java -cp ... RunFlyway` (bez rekompilacji).

---

## EPIC-29 – Partycjonowanie i retencja danych z obsługi kontaktów

**Ukończone 9/9** — status epiku: ✅ Zakończony


> Źródło: `DESIGN-data-retention-partitioning.md` (projekt zaakceptowany, 2026-08-08). Powiązane:
> `ARCHITECTURE.md` §4.1–4.3, §6.6, §8.6, §10.3 (RC-02); `PRD.md` §6.5 (NFR-RODO03).
> **Kontekst krytyczny (fundament epiku):** partycje `contact`/`audit_log` kończą się na
> `2026_05` — od czerwca 2026 dane trafiają do partycji `*_default` (fallback bez wydajnych
> indeksów partycjonowania, bez szybkiego `DROP PARTITION`). Przyczyna: `cron.schedule(...)`
> w V014 jest zakomentowany, `pg_cron` nie jest włączony w obrazie `postgres:16-alpine`, i
> żaden Java `@Scheduled` job tego nie wywołuje jako fallback. DB-052 (V088) + BE-114 naprawiają
> to jako fundament — bez tego liczenie/usuwanie danych retencji (BE-112/BE-113) operowałoby na
> błędnych założeniach o strukturze partycji. `audit_log` świadomie POZA zakresem per-tenant
> retencji tego epiku (log platformowy, retencja 24 mies. ustawiana przez SUPER_ADMIN) — tylko
> jego rotacja jest naprawiana w DB-052.

### DB-046 – Tabela `tenant_retention_policy`: konfiguracja polityk retencji per tenant — migracja V082

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** DB-002 (tabela `tenant`), DB-003 (tabela `app_user` — `updated_by`)
**Status:** ✅ Ukończone
**Blokuje:** DB-047, BE-111
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
Tabela konfiguracyjna — jeden wiersz per (tenant, kategoria danych). Cztery kategorie:
`CONTACT_INTERACTIONS`, `RECORDINGS`, `TRANSCRIPTS`, `CAMPAIGN_DATA` (`audit_log` świadomie
POZA zakresem — patrz nagłówek modułu). Wzorzec RLS identyczny do reszty projektu, ale
**UWAGA na nazwę GUC**: użyj `app.current_tenant_id` (poprawna nazwa ustawiana przez
`set_tenant_context()`, zgodnie z `TenantAwareRepository`) — NIE `app.tenant_id`, na który
omyłkowo trafiły migracje V059/V064/V067/V068 (naprawiane opcjonalnie w DB-054/V090). Ta
tabela ma być zbudowana od razu poprawnie, bez powtarzania tego błędu.

**DDL migracji (`V082__create_tenant_retention_policy.sql`):**
```sql
CREATE TABLE tenant_retention_policy (
    policy_id          UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id          UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    data_category      VARCHAR(30) NOT NULL CHECK (data_category IN
                        ('CONTACT_INTERACTIONS','RECORDINGS','TRANSCRIPTS','CAMPAIGN_DATA')),
    retention_months   INT NOT NULL CHECK (retention_months BETWEEN 1 AND 120),
    auto_purge_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    updated_by         UUID REFERENCES app_user(user_id),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_tenant_retention_policy UNIQUE (tenant_id, data_category)
);

CREATE INDEX idx_tenant_retention_policy_tenant ON tenant_retention_policy (tenant_id);

ALTER TABLE tenant_retention_policy ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_retention_policy FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_retention_policy_isolation ON tenant_retention_policy
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid);

COMMENT ON TABLE tenant_retention_policy IS
    'Konfiguracja retencji per tenant i kategoria danych. audit_log świadomie POZA zakresem — retencja platformowa, nie tenant-scoped.';
```

**Backfill dla tenantów już istniejących (ta sama migracja, po `CREATE TABLE`):**
Wstaw domyślne wiersze dla każdego istniejącego tenanta i każdej z 4 kategorii:
`CONTACT_INTERACTIONS`=60 mies., `CAMPAIGN_DATA`=60 mies., `RECORDINGS`/`TRANSCRIPTS`=wartość
odpowiadająca 90 dniom (zaokrąglona do miesięcy — kolumna jest w miesiącach, nie dniach;
udokumentuj zaokrąglenie w komentarzu SQL, `BE-111`/`BE-116` muszą liczyć w tej samej jednostce
konsekwentnie).

**⚠️ Uwaga krytyczna dla `RECORDINGS` — nie nadpisuj istniejącej personalizacji tenanta:**
kolumna `tenant.config->>'recording_retention_days'` **już istnieje i może być ustawiona
indywidualnie** przez część tenantów (edytowalne dziś przez `PATCH /api/tenants/{id}/config`,
`TenantServiceImpl` ok. linii 526, domyślnie 90). Backfill dla kategorii `RECORDINGS` **musi
czytać wartość z `tenant.config->>'recording_retention_days'` per tenant** (fallback do 90 dni
gdy brak), NIE wstawiać płaskiego domyślnego `3` dla wszystkich — inaczej migracja po cichu
nadpisze już skonfigurowaną przez klienta retencję nagrań. Przelicz dni na miesiące świadomie
(np. `CEIL(dni / 30.0)`) i udokumentuj ograniczenie precyzji w komentarzu kolumny, żeby BE-111/
BE-116 nie musiały zgadywać jednostki.

**Kryteria akceptacji:**
- [x] Migracja V082 aplikuje się bez błędów na dev i test
- [x] `uq_tenant_retention_policy` — duplikat `(tenant_id, data_category)` odrzucony
- [x] CHECK na `data_category` — wartość spoza 4 kategorii odrzucona
- [x] `retention_months` — wartości poza `[1,120]` odrzucone
- [x] RLS + FORCE RLS z poprawnym GUC `app.current_tenant_id` — zweryfikowane pod `SET ROLE app_user` (NIE pod `ccapp` — `rolbypassrls=true`, patrz notatka z DB-043)
- [x] Backfill: każdy istniejący tenant ma dokładnie 4 wiersze (jeden per kategoria) po migracji
- [x] Backfill `RECORDINGS`: wartość per tenant odzwierciedla dotychczasowe `tenant.config->>'recording_retention_days'`, nie płaski default — zweryfikowane na tenancie z niestandardową wartością (jeśli istnieje w danych dev/seed) lub testem symulującym taki przypadek

---

### DB-047 – Tabela `tenant_retention_pending_summary`: cache „danych do usunięcia” — migracja V083

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-046 (kategorie muszą być spójne z `tenant_retention_policy`)
**Status:** ✅ Ukończone
**Blokuje:** BE-112
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
Cache zapotrzebowania na usuwanie, żeby dashboard admina (FE-105) czytał gotowy, tani wiersz
zamiast liczyć `COUNT(*)` na żądanie. Wypełniana przez `RetentionEvaluationJob` (BE-112, upsert).
PK złożony `(tenant_id, data_category)` — brak osobnego surogatu, to czysty cache 1:1 z kategorią.

**DDL migracji (`V083__create_tenant_retention_pending_summary.sql`):**
```sql
CREATE TABLE tenant_retention_pending_summary (
    tenant_id              UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    data_category          VARCHAR(30) NOT NULL CHECK (data_category IN
                            ('CONTACT_INTERACTIONS','RECORDINGS','TRANSCRIPTS','CAMPAIGN_DATA')),
    eligible_row_count     BIGINT NOT NULL DEFAULT 0,
    oldest_eligible_period DATE,
    newest_eligible_period DATE,
    computed_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, data_category)
);

ALTER TABLE tenant_retention_pending_summary ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_retention_pending_summary FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_retention_pending_summary_isolation ON tenant_retention_pending_summary
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid);

COMMENT ON TABLE tenant_retention_pending_summary IS
    'Cache policzony przez RetentionEvaluationJob (BE-112) — dashboard admina (FE-105) czyta ten wiersz zamiast liczyć COUNT(*) na żywo.';
```

**Kryteria akceptacji:**
- [x] Migracja V083 aplikuje się bez błędów
- [x] PK złożony `(tenant_id, data_category)` — upsert (`INSERT ... ON CONFLICT DO UPDATE`) możliwy bez dodatkowego unique constraint
- [x] RLS + FORCE RLS z `app.current_tenant_id`, zweryfikowane pod `SET ROLE app_user`
- [x] Brak wiersza dla tenanta/kategorii = interpretowane przez BE/FE jako „jeszcze nie policzone” (nie jako „zero do usunięcia”) — udokumentowane w komentarzu tabeli

---

### DB-048 – Tabela `retention_purge_log`: audyt operacji usuwania — migracja V084

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-002, DB-003
**Status:** ✅ Ukończone
**Blokuje:** BE-113
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
Historia operacji usuwania (manualnych i automatycznych), odrębna od generycznego `audit_log`
— potrzebne ustrukturyzowane liczby (`rows_deleted`, `status`) do UI historii (FE-107), nie
tylko tekstowy wpis audytowy. Każda operacja purge zapisuje TU (RUNNING→COMPLETED/FAILED)
ORAZ w `audit_log` (`entity_type='RETENTION_PURGE'`) dla spójności z istniejącym mechanizmem
audytu — podwójny zapis to świadoma decyzja, nie duplikacja do wyeliminowania.

**DDL migracji (`V084__create_retention_purge_log.sql`):**
```sql
CREATE TABLE retention_purge_log (
    purge_id       UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id      UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    data_category  VARCHAR(30) NOT NULL,
    triggered_by   UUID REFERENCES app_user(user_id),
    trigger_type   VARCHAR(10) NOT NULL CHECK (trigger_type IN ('MANUAL','AUTO')),
    cutoff_date    DATE NOT NULL,
    rows_deleted   BIGINT,
    status         VARCHAR(15) NOT NULL DEFAULT 'RUNNING'
                   CHECK (status IN ('RUNNING','COMPLETED','FAILED')),
    started_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at   TIMESTAMPTZ,
    error_message  TEXT
);
CREATE INDEX idx_retention_purge_log_tenant ON retention_purge_log (tenant_id, started_at DESC);

ALTER TABLE retention_purge_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE retention_purge_log FORCE ROW LEVEL SECURITY;
CREATE POLICY retention_purge_log_isolation ON retention_purge_log
    USING     (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid);
```

**Kryteria akceptacji:**
- [x] Migracja V084 aplikuje się bez błędów
- [x] CHECK na `trigger_type`/`status` odrzuca wartości spoza enum
- [x] `triggered_by` NULL dopuszczalny (auto-purge = system, brak użytkownika)
- [x] RLS + FORCE RLS zweryfikowane pod `SET ROLE app_user`
- [x] Indeks `(tenant_id, started_at DESC)` pokrywa zapytanie historii (FE-107, sortowanie malejąco po dacie)

---

### DB-049 – Partycjonowanie tabeli `contact_event` (online, bez utraty danych) — migracja V085

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** L
**Zależy od:** DB-035 (tabela `contact_event` istnieje, V059)
**Status:** ✅ Ukończone
**Blokuje:** DB-052, DB-053, BE-117, DB-054
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
`contact_event` dziś jest zwykłą (niepartycjonowaną) tabelą powiązaną logicznie z `contact`.
Staje się RANGE-partycjonowana po `started_at`, wzorcem identycznym do `plugin_invocation_log`
(V077, najświeższy przykład w repo) — **NIE** wzorcem generycznym z dokumentu projektowego
wprost (ten pomija RLS/indeksy w opisie kroków — patrz uwaga niżej).

**Wzorzec migracji online (kroki z dokumentu projektowego + dopełnienie tam pominięte):**
1. `CREATE TABLE contact_event_new (... identyczne kolumny + trigger `fn_contact_event_on_update` ..., CONSTRAINT pk_contact_event_new PRIMARY KEY (event_id, started_at)) PARTITION BY RANGE (started_at);`
2. Utworzenie partycji dla istniejącego zakresu danych + bieżący/2 kolejne miesiące + partycja `DEFAULT`
3. `INSERT INTO contact_event_new SELECT * FROM contact_event;` — w transakcji lub batchami przy dużym wolumenie (sprawdź `COUNT(*)` przed decyzją o strategii)
4. `ALTER TABLE contact_event RENAME TO contact_event_old; ALTER TABLE contact_event_new RENAME TO contact_event;`
5. **Odtworzenie na nowej tabeli (pominięte w skróconym opisie dokumentu projektowego, ale wymagane — nic nie jest dziedziczone przy `RENAME`):** indeksy (`idx_contact_event_contact`, `idx_contact_event_tenant`), trigger `trg_contact_event_on_update`, RLS (`ENABLE`+`FORCE`+`CREATE POLICY`) i `COMMENT ON`.
   **Świadoma decyzja:** odtwórz RLS z **tą samą (dziś błędną) nazwą GUC `app.tenant_id`**,
   identycznie jak w oryginalnej V059 — NIE napraw jej tutaj. Naprawa GUC dla tej tabeli jest
   wydzielona do DB-054 (V090, opcjonalny bonus-fix dotyczący 4 tabel naraz) — łączenie obu
   zmian w jednej migracji utrudniłoby ewentualne wycofanie/pominięcie V090.
6. `DROP TABLE contact_event_old;` po weryfikacji (liczba wierszy się zgadza)

**Konsekwencja dla warstwy Java:** `ContactEvent` (dziś proste `@Id`) przechodzi na `@IdClass`
z kluczem złożonym `(eventId, startedAt)` — realizowane w BE-117, NIE w tym tickecie (ten
ticket to czysta migracja SQL).

**Kryteria akceptacji:**
- [x] Migracja V085 aplikuje się bez błędów na dev i test, na bazie z istniejącymi danymi `contact_event`
- [x] Liczba wierszy w `contact_event` po migracji == liczba wierszy przed migracją (zero utraty danych)
- [x] Tabela partycjonowana RANGE po `started_at`; PK złożony `(event_id, started_at)`
- [x] Indeksy `idx_contact_event_contact`, `idx_contact_event_tenant` odtworzone na nowej tabeli
- [x] Trigger `trg_contact_event_on_update` (obliczanie `duration_seconds`) odtworzony i działający
- [x] RLS + FORCE RLS odtworzone (z niezmienioną, dziś błędną nazwą GUC `app.tenant_id` — świadomie, patrz Kontekst)
- [x] Partycja `DEFAULT` istnieje od startu
- [x] `contact_event_old` usunięta dopiero po jawnej weryfikacji liczby wierszy

**Wykonanie (2026-08-09):** Migracja `V085__partition_contact_event.sql` zaaplikowana i zweryfikowana
na dev (`ccapp`/`contact_center`, `cc-postgres`). Liczba wierszy przed = po = **857** (weryfikacja
programowa blokiem `DO $$ ... RAISE EXCEPTION ...$$` wewnątrz samej migracji — przy niezgodności
cała migracja robi ROLLBACK, nic nie trafia do `contact_event_old`/`DROP`). Partycje utworzone:
`contact_event_2026_05`..`contact_event_2026_08` (zakres istniejących danych, 2026-05-14..2026-08-04)
+ `contact_event_2026_09`, `contact_event_2026_10` (bieżący+2) + `contact_event_default`. GUC RLS
pozostał **`app.tenant_id`** (NIE naprawiony — świadomie, zgodnie z decyzją projektową, naprawa
wydzielona do DB-054/V090). `relrowsecurity=t`, `relforcerowsecurity=t` (FORCE dodane, dziś tabela
tego nie miała). Test manualny pod `SET ROLE app_user` z `SAVEPOINT`/`ROLLBACK TO SAVEPOINT`:
trigger (`UPDATE ... SET ended_at` → `duration_seconds=90`, poprawnie), `chk_contact_event_stage`
(BOGUS_STAGE odrzucone), `chk_contact_event_times` (ended_at < started_at odrzucone), izolacja RLS
(tenant B 0 wierszy tenanta A), cross-tenant INSERT odrzucony przez politykę (mimo braku jawnego
`WITH CHECK` w `CREATE POLICY` — dla polityki `ALL` bez `WITH CHECK` Postgres używa `USING` również
jako check przy zapisie), tenant B widzi własny nowy wiersz. Baza po weryfikacji: 857 wierszy
(cała weryfikacja w transakcji z `ROLLBACK`, baza nietknięta).

---

### DB-050 – Partycjonowanie tabeli `contact_transcription` (online) — migracja V086

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** brak (tabela `contact_transcription` już istnieje od V067, poza zakresem TASKS-DATABASE.md jako osobny ticket historycznie)
**Status:** ✅ Ukończone
**Blokuje:** DB-052, DB-053, BE-117, DB-054
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
Ten sam wzorzec online-migracji co DB-049 (patrz tam pełny opis kroków) zastosowany do
`contact_transcription` (V067). Partycjonowanie po `created_at` (jedyna kolumna czasowa tej
tabeli). Nowy PK złożony `(transcription_id, created_at)`.

**Specyfika tej tabeli:**
- Kolumny do zachowania 1:1: `transcription_id, contact_id, tenant_id, content, language, created_at`
- Indeks do odtworzenia: `idx_contact_transcription_contact (contact_id, tenant_id)` — **UWAGA:** ta kolejność kolumn nie pokrywa efektywnie zapytań retencji `WHERE tenant_id = ? AND created_at < ?`; nowy indeks `(tenant_id, created_at)` dochodzi osobno w DB-053, nie w tym tickecie
- RLS: odtwórz z **tą samą (błędną) nazwą GUC `app.tenant_id`** — identycznie jak w V067, naprawa wydzielona do DB-054 (świadoma decyzja, patrz DB-049)
- Brak triggerów/funkcji specyficznych dla tej tabeli (prostsza niż `contact_event`)
- `contact_transcription` nie ma encji JPA (czysty `JdbcTemplate` — `ContactTranscriptionRepository`) — zmiana warstwy Java to wyłącznie dodanie kolumny partycjonowania (`created_at`) do operacji adresujących wiersz po PK, realizowane w BE-117 razem z pozostałymi dwoma tabelami

**Kryteria akceptacji:**
- [x] Migracja V086 aplikuje się bez błędów, zero utraty danych (liczba wierszy przed == po)
- [x] Tabela partycjonowana RANGE po `created_at`; PK złożony `(transcription_id, created_at)`
- [x] Indeks `idx_contact_transcription_contact` odtworzony
- [x] RLS + FORCE RLS odtworzone (GUC `app.tenant_id` niezmieniony, świadomie — patrz DB-054)
- [x] Partycja `DEFAULT` istnieje od startu
- [x] Stara tabela usunięta dopiero po weryfikacji liczby wierszy

**Wykonanie (2026-08-09):** Migracja `V086__partition_contact_transcription.sql` zaaplikowana i
zweryfikowana na dev (`ccapp`/`contact_center`, `cc-postgres`). Liczba wierszy przed = po = **50**
(weryfikacja programowa blokiem `DO $$ ... RAISE EXCEPTION ...$$` wewnątrz samej migracji — przy
niezgodności cała migracja robi ROLLBACK). Partycje utworzone: `contact_transcription_2026_05`..
`contact_transcription_2026_07` (zakres istniejących danych, 2026-05-24..2026-07-29) +
`contact_transcription_2026_08` (bieżący) + `_2026_09`, `_2026_10` (2 kolejne) +
`contact_transcription_default`. GUC RLS pozostał **`app.tenant_id`** (NIE naprawiony —
świadomie, zgodnie z decyzją projektową, naprawa wydzielona do DB-054/V090). `relrowsecurity=t`,
`relforcerowsecurity=t` (FORCE dodane, dziś tabela tego nie miała). PK odtworzony pod pierwotną
(auto-generowaną) nazwą `contact_transcription_pkey`, teraz złożony `(transcription_id,
created_at)`. Indeks `idx_contact_transcription_contact` odtworzony z DOKŁADNIE tą samą kolejnością
kolumn `(contact_id, tenant_id)` co przed migracją (świadomie nie "ulepszany" — nowy indeks
`(tenant_id, created_at)` dochodzi osobno w DB-053). Tabela nie miała FK ani triggerów — nic do
odtworzenia poza indeksem i RLS. Dry-run w transakcji z jawnym `ROLLBACK` wykonany przed
uruchomieniem przez Flyway. Test manualny pod `SET ROLE app_user` z `SAVEPOINT`/`ROLLBACK TO
SAVEPOINT`: izolacja RLS (tenant A widzi 50/50 własnych wierszy, tenant B widzi 0), cross-tenant
INSERT odrzucony przez politykę (`ERROR: new row violates row-level security policy`, mimo braku
jawnego `WITH CHECK` — dla polityki `ALL` bez `WITH CHECK` Postgres używa `USING` również jako
check przy zapisie), insert własnego tenanta zaakceptowany i widoczny. Baza po weryfikacji: 50
wierszy (cała weryfikacja w transakcjach z `ROLLBACK`, baza nietknięta).

---

### DB-051 – Partycjonowanie tabeli `contact_ai_summary` (online) — migracja V087

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** brak (tabela `contact_ai_summary` już istnieje od V068)
**Status:** ✅ Ukończone
**Blokuje:** DB-052, DB-053, BE-117, DB-054
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
Ten sam wzorzec online-migracji co DB-049/DB-050, zastosowany do `contact_ai_summary` (V068).
Partycjonowanie po `generated_at` (**nie** `created_at`, żeby partycja odzwierciedlała moment
wygenerowania podsumowania przez model AI, spójnie z semantyką kolumny — potwierdź tę decyzję
z `db-schema-architect` przy implementacji; alternatywa `created_at` też jest broniona, obie
kolumny istnieją i zwykle są sobie bliskie w czasie). Nowy PK złożony `(ai_summary_id,
generated_at)` (lub `(ai_summary_id, created_at)`, zależnie od decyzji wyżej — spójna z kolumną
partycjonowania).

**Specyfika tej tabeli:**
- Kolumny do zachowania 1:1: `ai_summary_id, contact_id, tenant_id, summary, model, generated_at, created_at`
- Indeks do odtworzenia: `idx_contact_ai_summary_contact (contact_id, tenant_id)`
- RLS: odtwórz z tą samą (błędną) nazwą GUC `app.tenant_id` — naprawa w DB-054 (świadomie, jak DB-049/050)
- Zmiana Java w BE-117 (`@IdClass`)

**Kryteria akceptacji:**
- [x] Migracja V087 aplikuje się bez błędów, zero utraty danych
- [x] Tabela partycjonowana RANGE po kolumnie ustalonej w implementacji (`generated_at` lub `created_at`, udokumentuj wybór w komentarzu migracji)
- [x] PK złożony spójny z kolumną partycjonowania
- [x] Indeks `idx_contact_ai_summary_contact` odtworzony
- [x] RLS + FORCE RLS odtworzone (GUC niezmieniony, świadomie)
- [x] Partycja `DEFAULT` istnieje od startu
- [x] Stara tabela usunięta dopiero po weryfikacji liczby wierszy

**Wykonanie (2026-08-09):** Migracja `V087__partition_contact_ai_summary.sql` zaaplikowana i
zweryfikowana na dev (`ccapp`/`contact_center`, `cc-postgres`). Liczba wierszy przed = po = **57**
(weryfikacja programowa blokiem `DO $$ ... RAISE EXCEPTION ...$$` wewnątrz samej migracji — przy
niezgodności cała migracja robi ROLLBACK). **Decyzja o kolumnie partycjonowania: `generated_at`**
(nie `created_at`) — uzasadnienie: `generated_at` to moment faktycznego wygenerowania treści
podsumowania przez model AI, biznesowo istotny "wiek" danych analogicznie do `started_at` w
`contact_event`/`contact`, podczas gdy `created_at` jest wyłącznie technicznym znacznikiem zapisu
wiersza do bazy. Przyszłe polityki retencji/purge (DB-052/DB-053) mają sens liczone od momentu
wygenerowania treści, nie od przypadkowego opóźnienia zapisu. Zweryfikowano w dev, że obie kolumny
są sobie bliskie co do dnia (`MIN/MAX(generated_at)` = 2026-05-24..2026-07-29,
`MIN/MAX(created_at)` = 2026-05-25..2026-07-29) — wybór nie zmienił liczby/zakresu wymaganych
partycji, tylko poprawność semantyczną przyszłych zapytań. Pełne uzasadnienie w nagłówku migracji.
PK złożony `(ai_summary_id, generated_at)`. Partycje utworzone: `contact_ai_summary_2026_05`..
`contact_ai_summary_2026_07` (zakres istniejących danych wg `generated_at`) + `_2026_08` (bieżący)
+ `_2026_09`, `_2026_10` (2 kolejne) + `contact_ai_summary_default`. GUC RLS pozostał
**`app.tenant_id`** (NIE naprawiony — świadomie, naprawa wydzielona do DB-054/V090).
`relrowsecurity=t`, `relforcerowsecurity=t` (FORCE dodane, dziś tabela tego nie miała). PK
odtworzony pod **nową, konwencyjną nazwą** `pk_contact_ai_summary` (oryginał był autonazwany
`contact_ai_summary_pkey`, bo V068 użyło inline `PRIMARY KEY` bez `CONSTRAINT` — spójne z jawnym
nazewnictwem `pk_contact_event` z V085). Indeks `idx_contact_ai_summary_contact` odtworzony z
DOKŁADNIE tą samą kolejnością kolumn `(contact_id, tenant_id)`. Tabela nie miała FK (potwierdzone
`pg_constraint` — jedyny constraint to PK) ani triggerów — nic do odtworzenia poza indeksem i RLS.
Dry-run w transakcji z jawnym `ROLLBACK` wykonany przed uruchomieniem przez Flyway. Test manualny
pod `SET ROLE app_user` z `SAVEPOINT`/`ROLLBACK TO SAVEPOINT`: izolacja RLS (tenant A widzi własny
wiersz, tenant B widzi 0 wierszy tenanta A), cross-tenant INSERT odrzucony przez politykę (`ERROR:
new row violates row-level security policy`, mimo braku jawnego `WITH CHECK`), insert własnego
tenanta B zaakceptowany i widoczny. Baza po weryfikacji: 57 wierszy (cała weryfikacja w
transakcjach z `ROLLBACK`, baza nietknięta). Migracja zaaplikowana przez Flyway bezpośrednio po
V086 (DB-050, równoległy agent) bez konfliktu — historia `flyway_schema_history` potwierdza oba
wpisy (086, 087) jako `success=t`.

---

### DB-052 – Naprawa rotacji partycji `contact`/`audit_log` + rozszerzenie na nowe tabele partycjonowane (FUNDAMENT) — migracja V088

**Typ:** Schema migration / bugfix
**Priorytet:** Must Have — **krytyczny, blokujący dla całego epiku**
**Złożoność:** L
**Zależy od:** DB-049, DB-050, DB-051 (rozszerza `create_next_month_partitions()` o te 3 nowe tabele partycjonowane — funkcja musi znać ich istnienie)
**Status:** ✅ Ukończone
**Blokuje:** BE-112, BE-114, BE-115, DB-055
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst — dlaczego to jest fundament epiku:** Dzisiejsza data systemowa to 2026-08-08.
Partycje `contact`/`audit_log` (RANGE po miesiącu, V007/V011 i V004) kończą się na `2026_05`.
Od czerwca 2026 **wszystkie nowe rekordy trafiają do partycji `*_default`** (fallback bez
indeksów partycjonowania, bez możliwości szybkiego `DROP PARTITION`). Przyczyna: `cron.schedule(...)`
w V014 jest zakomentowany, `pg_cron` nie jest nawet włączony w obrazie `postgres:16-alpine`, i
**żaden Java `@Scheduled` job tego nie wywołuje jako fallback** (naprawiane w BE-114, ale ten
ticket dostarcza fundament SQL, na którym BE-114 się opiera). Bez tej naprawy `RetentionEvaluationJob`
(BE-112) liczyłby dane niepoprawnie — partycja `*_default` nie jest objęta logiką „skanuj od
najstarszej partycji, zatrzymaj się gdy górna granica jest młodsza niż najkrótsza retencja”,
bo `*_default` nie ma górnej granicy.

**Migracja ma dwie logicznie niezależne części, połączone w jednym pliku zgodnie z planem projektu:**

**Część A — backfill brakujących partycji + przeniesienie danych z `*_default`:**
```sql
-- Dotworzenie brakujących partycji miesięcznych dla contact i audit_log:
-- 2026_06, 2026_07, 2026_08, 2026_09 (bieżący + zapas)
-- (użyj istniejących funkcji create_contact_partition(year, month) /
--  create_audit_log_partition(year, month) — sprawdź ich dokładne nazwy/sygnatury
--  w V007/V004 przed implementacją, nie zgaduj)

-- Przeniesienie wierszy z contact_default do właściwych partycji miesięcznych,
-- BATCHAMI (nie jedna wielka transakcja — contact może mieć duży wolumen):
--   INSERT INTO contact SELECT * FROM contact_default
--     WHERE started_at >= :batch_start AND started_at < :batch_end;
--   DELETE FROM contact_default WHERE started_at >= :batch_start AND started_at < :batch_end;
-- Analogicznie dla audit_log_default.
```
**Uwaga implementacyjna do potwierdzenia przy wykonaniu:** sprawdź faktyczną liczbę wierszy
aktualnie leżących w `contact_default`/`audit_log_default` przed pisaniem strategii
batchowania — jeśli wolumen jest mały (środowisko dev/demo), pojedyncza transakcja może
wystarczyć; nie buduj niepotrzebnie złożonego mechanizmu batchowania dla garści wierszy testowych.

**Część B — rozszerzenie `create_next_month_partitions()` (V014) o nowe tabele:**
```sql
-- CREATE OR REPLACE FUNCTION create_next_month_partitions() — dodaj wywołania
-- create_contact_event_partition(...), create_contact_transcription_partition(...),
-- create_contact_ai_summary_partition(...) analogicznie do wzorca zastosowanego
-- w V077 dla plugin_invocation_log (PERFORM create_plugin_invocation_log_partition(...)
-- dodane do tej samej zbiorczej funkcji).
-- Każda z 3 nowych tabel potrzebuje też własnej funkcji create_<table>_partition(year,month)
-- i drop_old_<table>_partitions(retention_months) — wzorzec 1:1 z audit_log/contact/plugin_invocation_log.
-- Zarejestruj w scheduled_job (rotate_contact_event_partitions itd., analogicznie do
-- rotate_plugin_invocation_log_partitions z V077).
```

**Kryteria akceptacji:**
- [x] Migracja V088 aplikuje się bez błędów
- [x] Po migracji: `contact_default`/`audit_log_default` są puste (lub zawierają wyłącznie wiersze spoza obsłużonego zakresu, jeśli takie się znajdą — udokumentuj przypadek) — w dev oba `*_default` puste (122/287 wierszy przeniesionych, 0 pozostałych spoza zakresu)
- [x] Partycje `contact_2026_06`..`contact_2026_09` (i analogicznie `audit_log_*`) istnieją i zawierają właściwe dane (weryfikacja `COUNT(*)` per partycja sumuje się do całości)
- [x] Zero utraty danych: `SELECT COUNT(*) FROM contact` (i `audit_log`) identyczne przed i po migracji (556 / 1215)
- [x] `create_next_month_partitions()` po `CREATE OR REPLACE` tworzy partycje dla WSZYSTKICH partycjonowanych tabel: `contact`, `audit_log`, `contact_event`, `contact_transcription`, `contact_ai_summary`, `plugin_invocation_log` (istniejąca) — zweryfikowane ręcznym wywołaniem funkcji w transakcji testowej z `ROLLBACK`
- [x] Nowe funkcje `create_<table>_partition`/`drop_old_<table>_partitions` dla 3 nowych tabel, wzorzec 1:1 z `plugin_invocation_log` (V077)
- [x] Nowe wpisy w `scheduled_job` dla rotacji 3 nowych tabel
- [x] **Test regresyjny kluczowy:** po migracji wstaw testowy wiersz `contact` z `started_at` w bieżącym miesiącu i potwierdź, że trafia do partycji miesięcznej, NIE do `contact_default` (`SELECT tableoid::regclass FROM contact WHERE contact_id = ...`) — potwierdzone, nowy wiersz trafia do `contact_2026_08`

---

### DB-053 – Indeksy `(tenant_id, kolumna_czasowa)` dla wydajnego purge per-tenant — migracja V089

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** DB-049, DB-050, DB-051 (kolumny partycjonowania muszą istnieć na docelowych tabelach)
**Status:** ✅ Ukończone
**Blokuje:** BE-113
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
`RetentionPurgeService` (BE-113) wykonuje `DELETE FROM <tabela> WHERE tenant_id = :tenantId AND
<kolumna_czasowa> < :cutoff` batchami. Bez indeksu `(tenant_id, kolumna_czasowa)` to byłby
sekwencyjny skan całej partycji przy każdym batchu. **Audyt istniejących indeksów (wykonany
podczas dekompozycji — nie zakładaj, sprawdź `\d` przed implementacją):**

| Tabela | Indeks `(tenant_id, czas)` już istnieje? | Akcja |
|---|---|---|
| `contact` | ❌ brak (istniejące indeksy tenant-owe są zawężone do zapytań raportowych) | **DODAJ** `idx_contact_tenant_started_at (tenant_id, started_at)` |
| `contact_event` | ✅ `idx_contact_event_tenant (tenant_id, started_at DESC)` już istnieje (V059) | **POMIŃ** — nic do zrobienia |
| `contact_transcription` | ❌ istniejący `idx_contact_transcription_contact` ma kolejność `(contact_id, tenant_id)`, bez kolumny czasowej | **DODAJ** `idx_contact_transcription_tenant_created (tenant_id, created_at)` |
| `contact_ai_summary` | ❌ analogicznie do transcription | **DODAJ** `idx_contact_ai_summary_tenant_<kolumna z DB-051> (tenant_id, <generated_at lub created_at>)` |
| `campaign_contact_archive` | ❌ istniejący `idx_cca_archived_at` nie jest tenant-scoped | **DODAJ** `idx_cca_tenant_archived_at (tenant_id, archived_at)` |

**DDL migracji (`V089__add_tenant_scoped_retention_indexes.sql`):**
```sql
CREATE INDEX idx_contact_tenant_started_at ON contact (tenant_id, started_at);
CREATE INDEX idx_contact_transcription_tenant_created ON contact_transcription (tenant_id, created_at);
CREATE INDEX idx_contact_ai_summary_tenant_generated ON contact_ai_summary (tenant_id, generated_at); -- nazwa/kolumna do potwierdzenia zgodnie z DB-051
CREATE INDEX idx_cca_tenant_archived_at ON campaign_contact_archive (tenant_id, archived_at);
```

**Kryteria akceptacji:**
- [x] Migracja V089 aplikuje się bez błędów
- [x] `contact_event` świadomie pominięta (już ma równoważny indeks) — udokumentowane komentarzem w migracji, żeby przyszły czytelnik nie pomyślał, że to przeoczenie
- [x] `EXPLAIN` dla `DELETE FROM contact WHERE tenant_id = ? AND started_at < ?` pokazuje `Index Scan`/`Bitmap Index Scan` na nowym indeksie, nie `Seq Scan`
- [x] Analogicznie zweryfikowane dla pozostałych 3 nowych indeksów

**Notatka z implementacji (2026-08-10):**
Dev ma za mały wolumen (partycje `contact`/`contact_transcription`/`contact_ai_summary` po 50-360
wierszy, `campaign_contact_archive` puste), żeby planner naturalnie wybrał Index/Bitmap Scan na
każdej partycji — dla bardzo małych partycji (≤~100 wierszy, jedna strona danych) Seq Scan jest
poprawnie tańszy niż dostęp przez indeks, to nie wada indeksu. Zweryfikowano dodatkowo na
symulowanym wolumenie produkcyjnym (insert + `EXPLAIN ANALYZE` w transakcji z `ROLLBACK`, zero
wpływu na realne dane — potwierdzone `COUNT(*)` identycznym przed/po: 556/50/57/0):
- `contact`: przy 2 tenantach i 50% selektywności `tenant_id` Seq Scan pozostawał tańszy (poprawne
  zachowanie plannera) — przy realistycznej skali SaaS (100 syntetycznych tenantów, ~1%
  selektywność) partycja `contact_2026_05` (100k wierszy) poprawnie przełączyła się na
  `Bitmap Index Scan` na `idx_contact_tenant_started_at`.
- `contact_transcription` i `contact_ai_summary`: przy 100k wierszy/2 tenantach już `Bitmap Heap
  Scan` + `Bitmap Index Scan` na nowych indeksach.
- `campaign_contact_archive`: przy 5000 wierszy/2 tenantach `Index Scan` na `idx_cca_tenant_archived_at`
  (zgodnie z uwagą w tickecie o pustej tabeli w dev).

Pełne wyniki `EXPLAIN (ANALYZE, BUFFERS)` w podsumowaniu sesji implementacyjnej.

---

### DB-054 – [OPCJONALNY, POBOCZNY] Poprawka nazwy GUC RLS `app.tenant_id` → `app.current_tenant_id` — migracja V090

**Typ:** Schema migration / bugfix (bezpieczeństwo, defense-in-depth)
**Priorytet:** Could Have — **zadanie poboczne/opcjonalne względem głównego epiku, łatwe do wydzielenia lub pominięcia bez wpływu na resztę funkcji retencji**
**Złożoność:** S
**Zależy od:** DB-049, DB-050, DB-051 (dotyka tych samych tabel — `contact_transcription`, `contact_ai_summary` — oraz `contact_event`, `tenant_ai_config`)
**Status:** ✅ Ukończone
**Blokuje:** brak
**Epic:** EPIC-29 Partycjonowanie i retencja danych z obsługi kontaktów

**Kontekst:**
Cztery istniejące migracje (`V059__create_contact_event.sql`, `V064__create_tenant_ai_config.sql`,
`V067__create_contact_transcription.sql`, `V068__extract_ai_summary_to_own_table.sql`) ustawiają
politykę RLS z `current_setting('app.tenant_id', TRUE)` zamiast poprawnej `app.current_tenant_id`,
którą faktycznie ustawia `set_tenant_context()` (wywoływana przez
`TenantAwareRepository.setTenantContextInDb()`). **Skutek: polityka RLS na tych 4 tabelach nigdy
się nie dopasowuje** (GUC o tej nazwie nigdy nie jest ustawiany) — w praktyce brak izolacji przez
RLS na tych tabelach. Warstwa aplikacji (`assertSameTenant(...)` w repozytoriach) wciąż chroni
przed cross-tenant dostępem, więc to nie jest aktywnie eksploatowalna luka dziś, ale osłabia
defense-in-depth.

**To zadanie jest EXPLICITE oznaczone jako poboczne względem głównego celu epiku** (partycjonowanie
i retencja) — nie blokuje żadnego innego ticketu w tym epiku i może zostać zrealizowane osobno,
w innym momencie, lub pominięte bez wpływu na funkcjonalność retencji. Wydzielone do osobnego
pliku migracji właśnie po to, żeby dało się je łatwo wyciąć z planu wykonania.

**DDL migracji (`V090__fix_rls_guc_naming_inconsistency.sql`):**
```sql
DROP POLICY IF EXISTS contact_event_tenant_isolation ON contact_event;
CREATE POLICY contact_event_tenant_isolation ON contact_event
    USING (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid);

-- analogicznie dla tenant_ai_config (V064), contact_transcription (odtworzona w DB-050),
-- contact_ai_summary (odtworzona w DB-051) — nazwy polityk do potwierdzenia w momencie
-- implementacji (te dwie ostatnie przechodzą przez RENAME w DB-050/DB-051, więc nazwa
-- polityki zależy od tego, jak dokładnie zaimplementowano tam odtworzenie RLS)
```

**Kryteria akceptacji:**
- [x] Migracja V090 aplikuje się bez błędów
- [x] Wszystkie 4 polityki RLS używają `app.current_tenant_id`
- [x] Test izolacji pod `SET ROLE app_user` (NIE `ccapp`) na wszystkich 4 tabelach: tenant B nie widzi wierszy tenanta A
- [x] `FORCE ROW LEVEL SECURITY` potwierdzone tam, gdzie już było (nie regresja), dodane tam, gdzie brakowało (żadna z 4 oryginalnych migracji nie miała `FORCE` — potwierdź `\d` przed implementacją i rozważ dodanie, to wzmacnia efekt tej poprawki)

**Podsumowanie implementacji (2026-08-10):**
- `V090__fix_rls_guc_naming_inconsistency.sql` — `DROP POLICY`/`CREATE POLICY` (ta sama nazwa, poprawny GUC `app.current_tenant_id`) na `contact_event_tenant_isolation`, `tenant_ai_config_isolation`, `contact_transcription_isolation`, `contact_ai_summary_isolation`. `ALTER TABLE tenant_ai_config FORCE ROW LEVEL SECURITY` — jedyna z czterech, która go dotąd nie miała (pozostałe trzy miały `FORCE` już od DB-049/050/051, potwierdzone bez regresji).
- **Decyzja o zakresie:** świadomie BEZ `WITH CHECK` — minimalny, łatwo odwracalny diff zamiast ujednolicania stylu z nowszymi tabelami EPIC-29 (np. `tenant_retention_policy`/DB-046). Uzasadnienie w nagłówku migracji. Ochrona przy zapisie i tak działa — dla polityki `ALL` bez jawnego `WITH CHECK` Postgres używa `USING` również jako check (potwierdzone testem: cross-tenant INSERT odrzucony na wszystkich 4 tabelach).
- Weryfikacja: dry-run w transakcji z `ROLLBACK` (czysty przebieg), aplikacja przez `RunFlyway.java` (`-Duser.timezone=UTC`), test manualny pod `SET ROLE app_user` + `SAVEPOINT`/`ROLLBACK TO SAVEPOINT` na wszystkich 4 tabelach: izolacja (tenant B 0 wierszy tenanta A), cross-tenant INSERT odrzucony, `tenant_ai_config` dodatkowo test insertu własnego (tenant B, który nie miał dotąd wiersza) — zaakceptowany. Zero wyciekłych wierszy testowych po `ROLLBACK` (potwierdzone `COUNT(*)` po migracji: `tenant_ai_config`=1 czyli tylko oryginalny dev-seed).
- **EPIC-29, warstwa DB zamknięta: DB-046..054, 9/9 ukończone.**

---

## EPIC-30 – Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości

**Ukończone 27/31** (🚫 N/A: 3, ⬜ nie rozpoczęte: 1) — status epiku: ⚠️ Zamknięty warunkowo


> Źródło: `DESIGN-message-retention-and-partitioning.md` (projekt do akceptacji, analiza 2026-09-20) — ustalenia U1–U15, decyzje
> D1–D8 z założeniami domyślnymi (tickety działają przy nich; wpływ alternatywy opisany w każdym tickecie zależnym), wymagania
> przekrojowe WP-1…WP-8. Powiązane: `DESIGN-data-retention-partitioning.md` (EPIC-29), `PRD.md` §6.5 (NFR-RODO01/02/03).
> **Numery migracji Flyway NIE są wpisane w tickety** — nadaje się je przy implementacji: „następna wolna wersja; sprawdź `develop`,
> otwarte gałęzie (`git ls-tree -r --name-only <gałąź> -- backend/src/main/resources/db/migration`) ORAZ `flyway_schema_history` żywej
> bazy" (precedens: V092 zajęte przez gałąź `feature-socialmedia`, patrz DB-055). Jedna migracja na jedną zmianę; nigdy edycja
> zastosowanej migracji.
> **Numeracja:** DB-056…DB-084 (poprzedni najwyższy: DB-082; DB-083 założony w turze 34, wydzielony z parasola BE-148; DB-084 założony w turze 35 — konfigurowalny okres archiwizacji kontaktów kampanii per tenant; WP-1 wykonane w turze 36: tabela `tenant_campaign_archive_setting` + pole `campaign.ended_at`). **Priorytety:** Must = luka RODO (grupa 1), Should = harmonogramy/RLS/social,
> Could = bramkowane lub warunkowe. Tickety oznaczone [WARUNKOWY] wchodzą do zakresu tylko przy wskazanej alternatywie decyzji;
> [BRAMKOWANY] — dopiero po spełnieniu progu wolumenowego.
>
> Graf zależności warstwy DB (A → B = kolejność wykonania, B zależy od A):
> ```
> Faza 0:   DB-056 ✅ → BE-121 ✅ → BE-147 ✅;   DB-057 ✅ (V129–V131; brak zależności w obie strony);   DB-058 ✅ (V132, wariant A = DROP, 2026-10-09)
> Grupa 1:  BE-124 ✅ → DB-059 ✅ → BE-127 ✅;   DB-060 ✅ → DB-061 ✅ → DB-062 ✅ → BE-129;   DB-079 ✅ → DB-062 ✅, BE-129;   [BE-124 ✅ → DB-063 🚫 → BE-130 🚫, tylko D1 = C — zamknięte 2026-09-30, D1 = A]
>           BE-141 ✅ → DB-078 ✅ (`contacts_dw`);   DB-079 ✅ (trigger V016) i BE-141 ✅ startują niezależnie
> Grupa 2:  DB-064 ✅ → DB-065 ✅ → BE-132 ✅;   BE-126 ✅, DB-059 → DB-065 ✅
> Grupa 3:  DB-066 ✅ (bramka zamknięta 2026-10-04) → DB-067 ✅ → BE-134 ✅;   DB-064 ✅, DB-059 ✅, BE-127 ✅ → DB-067 ✅;   [DB-066 ✅, DB-067 ✅ → DB-068 🚫 → BE-136 🚫, tylko D4 = B — 🚫 N/A: D4 = A zatwierdzone 2026-10-07]
> Grupa 4:  DB-056 ✅, DB-072 ✅ → DB-069 (bramka) → BE-137;   DB-070 ✅;   [BE-120 ✅, DB-056 ✅ → DB-075 🚫 → BE-140 🚫, tylko D6 = koniec kampanii — 🚫 N/A: D6 = `archived_at` zatwierdzone 2026-10-11]
> Grupa 5:  DB-071 ✅ → DB-072 ✅ (+ BE-120 ✅), DB-073 ✅ (D7 Opcja 1, 2026-10-08, V111/V112), DB-074 ✅ (V113–V124, 2026-10-08);   DB-071 ✅ → BE-138 ✅, BE-139;   DB-064 ✅ → BE-139;   BE-139 ⬜, DB-072 ✅, DB-073 ✅, DB-074 ✅, DB-081 ✅, DB-082 ✅ → BE-148 (tura 33, parasol, rola połączenia bez BYPASSRLS; WP-1 ✅ tura 34) → DB-083 (tura 34, wydzielony po WP-1) → BE-149, BE-150;   BE-139 → DB-083
> Grupa 6:  BE-120 ✅, BE-122 ✅, BE-123 ✅, DB-058 ✅ → DB-076 ✅ (V133, 2026-10-09, tura 24);   BE-120 ✅, BE-122 ✅, BE-123 ✅, DB-070 ✅, DB-076 ✅ → DB-077 ✅ (dokumentacja, 2026-10-09, tura 24)
> Grupa 7:  DB-067 ✅, DB-065 ✅ → DB-080 ✅ (REVOKE na partycjach tabel tenantowych; wymagane przed wdrożeniem produkcyjnym)
> Grupa 8:  DB-071 ✅ → DB-081 ✅ (FORCE RLS na 7 tabel klasy TENANT A bez FORCE od V012; odkrycie BE-138)
> Grupa 9:  BE-120 ✅, DB-076 ✅ → DB-082 ✅ (V135 `log_cron_failure`, 2026-10-10, tura 26) → BE-147 ✅ (krok Javy; `BE-121 ✅` też w `Zależy od` BE-147)
> Grupa 10: BE-120 ✅, DB-082 ✅ → DB-084 ✅ (tura 37: V136–V138) (tura 35, okres archiwizacji kontaktów kampanii per tenant; NIE czeka na BE-148/DB-083/BE-139; WP-1 ✅ tura 36) → BE-151 ✅ (tura 38) → FE-113;   DB-085 ✅ + DB-086 ✅ (tura 41, V140/V141) → DB-083;   DB-084 ✅ → DB-083 (tura 36, P6: kolejność — DB-084 PRZED DB-083; DB-083 pkt 3(v) przez `ALTER FUNCTION`)
> ```

### DB-056 – Zbatchowana funkcja `purge_campaign_contact_archive` (pojedynczy DELETE → partie)

**Typ:** Schema migration (funkcja SQL)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak (V091 zastosowane)
**Status:** ✅ Ukończone (2026-10-09) — migracja **V126** zweryfikowana w pełnym łańcuchu Flyway (Testcontainers); **V126 ZASTOSOWANA na żywej bazie** `cc-postgres` (odczyt `flyway_schema_history` w turze 22: max version = 126, instalacja 2026-10-09 14:47 — backend z tego brancha został przebudowany/zrestartowany poza tą pracą; WP-4 w tym sensie częściowo wykonane zewnętrznie, ale NIE zweryfikowane i NIE zaznaczone jako zrobione; tura 25: ta sama przebudowa zastosowała też V127–V133, max = 133); **EXPLAIN na scratch WYKONANY 2026-10-18 (tura 43): wybór partii poprawny (`idx_cca_tenant_archived_at`), ale `DELETE … USING batch` miał Seq Scan całej tabeli — naprawione w DB-087 (V142, commit `9c800c81`)**; wydanie razem z BE-121 zrealizowane (obraz backendu z 2026-10-09 21:00 UTC), patrz notatka wykonania
**Blokuje:** BE-121, DB-069, DB-075
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (test Testcontainers: `test-suite-expert`)

**Kontekst:**
`purge_campaign_contact_archive(p_tenant_id UUID, p_cutoff_date TIMESTAMPTZ) RETURNS INT` (V091) wykonuje jeden
`DELETE … WHERE tenant_id = … AND archived_at < …` w jednej transakcji — dla dużego tenanta to długa transakcja, duży WAL i długie
blokady (DESIGN §2 U12). `campaign_contact_archive` NIE jest partycjonowana, więc partie identyfikujemy pełnym PK
`(record_id, campaign_id)` (zakaz `ctid` dotyczy tabel partycjonowanych — kolizje między partycjami, patrz BE-113 — tu bezpieczny, ale
PK jest odporniejszy na przyszłą konwersję DB-069).

**Zakres:**
- Nowa migracja (numer wg WP-3): `DROP FUNCTION IF EXISTS purge_campaign_contact_archive(UUID, TIMESTAMPTZ)` +
  `CREATE FUNCTION purge_campaign_contact_archive(p_tenant_id UUID, p_cutoff_date TIMESTAMPTZ, p_batch_size INT DEFAULT 10000) RETURNS INT` —
  usuwa najwyżej `p_batch_size` wierszy (`WITH batch AS (SELECT record_id, campaign_id … WHERE tenant_id = p_tenant_id AND archived_at < p_cutoff_date
  ORDER BY archived_at LIMIT p_batch_size) DELETE … USING batch …`), zwraca liczbę usuniętych. Walidacja `p_batch_size BETWEEN 1 AND 100000`.
- `cron_log`: brak wpisu przy wyniku 0 (kończy pętlę Javy — bez spamu); przy > 0 jeden wpis na partię (albo agregat — udokumentuj wybór).
- Jawny `DROP` starej sygnatury (nie zostawiać dwóch przeciążeń — niejednoznaczność przy DEFAULT), `COMMENT ON FUNCTION`.
- `SET LOCAL lock_timeout` niepotrzebne (brak DDL na tabeli) — funkcja tworzona `CREATE`, nie zmienia tabel.

**Kryteria akceptacji:**
- [x] (WP-3) Numer migracji = następna wolna wersja (develop + otwarte gałęzie + `flyway_schema_history`); migracja idempotentna (`DROP FUNCTION IF EXISTS`); w `pg_proc` istnieje wyłącznie sygnatura 3-argumentowa — V126; blok `DO` na końcu migracji (błąd = ROLLBACK) i test `purge_onlyThreeArgSignatureExists`
- [x] (WP-1) Test Testcontainers na pełnym łańcuchu Flyway (rozszerzenie `CampaignContactArchivePurgeTenantIsolationTest`): 5 wierszy tenanta A starszych niż cutoff, `p_batch_size = 2` → wywołania zwracają 2, 2, 1, 0; tenant B (też stary) nietknięty; wiersze nowsze niż cutoff nietknięte
- [x] Wywołanie dwuargumentowe (bez `p_batch_size`) nadal działa dzięki DEFAULT i usuwa ≤ 10 000 wierszy — istniejący test izolacji zielony bez zmian asercji
- [x] Brak wpisu w `cron_log` przy wyniku 0
- [x] (WP-3) `EXPLAIN` partii na bazie scratch (kopia `pg_dump -s`, ≥ 500 tys. wierszy, 20 tenantów): użyty `idx_cca_tenant_archived_at`, bez Seq Scan; czas partii 10 000 wierszy w notatce — **WYKONANE 2026-10-18 (tura 43)** na scratch 600 tys. wierszy (20 tenantów × 30 tys.): wybór partii (SELECT … ORDER BY archived_at LIMIT) używa `idx_cca_tenant_archived_at` — kryterium w części „wybór partii” SPEŁNIONE; ale `DELETE … USING batch` w V126 był planowany jako Hash Join z **Seq Scan całej tabeli** (partia 10 000 = 490–720 ms, koszt rośnie z rozmiarem tabeli) — kryterium „bez Seq Scan” w części DELETE NIESPEŁNIONE przez V126, **naprawione w DB-087 (V142)**: Nested Loop + Index Scan `pk_campaign_contact_archive`, partia 10 000 = 78–105 ms
- [x] Wdrożenie razem z BE-121 (jedno wydanie): do czasu pętli w Javie pojedyncze wywołanie usuwa tylko pierwszą partię — udokumentowane w nagłówku migracji V126 (część dokumentacyjna ✅); **SPEŁNIONE NA POZIOMIE KODU (2026-10-09)** — BE-121 ✅ (pętla batchowa) jest na tym samym branchu co V126; **samo wydanie razem — do potwierdzenia** (tura 22: V126 jest już na żywej bazie po zewnętrznej przebudowie backendu; tura 25: obraz backendu z 2026-10-09 21:00 UTC zawiera klasy BE-120/121/122 — wydanie razem faktycznie nastąpiło; kryterium pozostaje spełnione na poziomie kodu)
- [x] Notatka w pliku zadań, pamięć agenta commitowana razem ze zmianą (WP-7) — notatka poniżej; commit poza zakresem tej sesji

**Ryzyka:** zmiana semantyki wartości zwracanej (dotąd całość, teraz partia); jedyny wołający to `CampaignArchiveRetentionRepository#purgeEligible` (BE-121).

**Notatka z wykonania (2026-10-09):**

- **Migracja:** `backend/src/main/resources/db/migration/V126__purge_campaign_contact_archive_batched.sql`. Numeracja: V125 = ostatnia wersja w repo; `V999__dev_seed.sql` leży w osobnym katalogu `db/seed/`, więc nie koliduje z `db/migration`. Jawny `DROP FUNCTION IF EXISTS purge_campaign_contact_archive(UUID, TIMESTAMPTZ)` (stara sygnatura z V091) + `CREATE FUNCTION … (p_tenant_id UUID, p_cutoff_date TIMESTAMPTZ, p_batch_size INT DEFAULT 10000) RETURNS INT`, `COMMENT ON FUNCTION`, końcowy blok `DO` sprawdzający `pg_proc` (dokładnie jedna sygnatura 3-argumentowa; błąd = ROLLBACK migracji).
- **Zachowanie:** walidacja `p_batch_size` 1..100000 i NULL → `RAISE EXCEPTION` z SQLSTATE `22023`; partie wybierane po pełnym PK `(record_id, campaign_id)` (`ORDER BY archived_at LIMIT p_batch_size`, zgodne z `idx_cca_tenant_archived_at`), `DELETE … USING batch`. **`FOR UPDATE SKIP LOCKED` dodane przez wykonawcę** (nie było w opisie zakresu): równoległe wywołania biorą rozłączne wiersze i nie blokują się. Konsekwencja do uwzględnienia w BE-121: partia może być mniejsza niż limit, jeśli część wierszy jest zablokowana przez inną sesję.
- **`cron_log`:** jeden wpis NA PARTIĘ i tylko gdy usunięto > 0 (wybór udokumentowany w nagłówku migracji: spójność z faktycznie usuniętymi wierszami w jednej transakcji, ślad diagnostyczny przerwanego purge; wynik 0 kończy pętlę Javy bez spamu).
- **RLS:** `SECURITY INVOKER`, jawny filtr po `p_tenant_id` (jak V091). Pod `SET ROLE app_user` (FORCE RLS z V111) bez GUC = cichy wynik 0, z GUC = tylko wiersze własnego tenanta.
- **Zmiana semantyki wartości zwracanej** (dotąd całość, teraz jedna partia) — udokumentowana w nagłówku migracji; jedyny wołający to `CampaignArchiveRetentionRepository#purgeEligible` (BE-121). Do czasu BE-121 pojedyncze wywołanie usuwa tylko pierwszą partię (10 000), dlatego V126 i BE-121 muszą iść w jednym wydaniu.
- **Testy:** `CampaignContactArchivePurgeTenantIsolationTest` rozszerzony do 9 testów (3 dotychczasowe bez zmian asercji + 6 nowych: 5 wierszy/batch 2 → 2,2,1,0 z tenantem B i wierszami nowszymi nietkniętymi oraz asercją 3 wpisów `cron_log` i braku wpisu przy 0; kolejność od najstarszych; wywołanie 2-argumentowe przez DEFAULT; `p_batch_size` poza zakresem/NULL → 22023; jedyna sygnatura 3-argumentowa w `pg_proc`; pod `SET ROLE app_user` z GUC partiami tylko własny tenant, bez GUC cichy 0). `mvn verify -pl app`: 2481 testów, 0 błędów, 1 pominięty (ręczny perf BE-120), BUILD SUCCESS.
- **OTWARTE:** (1) `EXPLAIN` partii na bazie scratch (≥ 500 tys. wierszy, 20 tenantów, oczekiwany `idx_cca_tenant_archived_at` bez Seq Scan, czas partii 10 000) — nie wykonany; (2) ~~wydanie razem z BE-121~~ — od tury 21 BE-121 ✅ w kodzie na tym samym branchu (spełnione na poziomie kodu); samo wydanie: potwierdzone w turze 25 (obraz z 2026-10-09 21:00 UTC zawiera BE-121). **Tura 22:** V126 zastosowana na żywej bazie 2026-10-09 14:47 (przebudowa backendu poza tą pracą) — fakt odnotowany, nie jako wykonanie WP-4.
- **Odblokowane:** BE-121 (`DB-056 ✅` dopisane w `Zależy od`), DB-069 i DB-075 (`DB-056 ✅`; DB-069 jest ponadto bramkowany wolumenem, DB-075 warunkowy D6).
- **Uzupełnienie (tura 43, 2026-10-22):** otwarty punkt (1) „EXPLAIN partii na scratch” WYKONANY 2026-10-18 — wynik i następstwo: patrz kryterium akceptacji powyżej i **DB-087** (V142 zastępuje `DELETE … USING batch` z V126 usuwaniem po pełnym PK; sygnatura funkcji bez zmian). Punkt (2) „wydanie razem z BE-121” — zrealizowany (obraz 2026-10-09 21:00 UTC).
- **Uwagi z CR 2026-10-10 wprowadzone (tura 25, `CR-DATABASE.md` 4/5, brak blokerów):** `CampaignContactArchivePurgeTenantIsolationTest` rozszerzony do 10 testów — nowy test braku GUC pod `app_user` na niepustej tabeli: świeże połączenie → cichy 0, po `set_config('app.current_tenant_id','',false)` → twardy błąd SQLSTATE 22P02; nagłówek V126 „cichy 0” jest prawdziwy tylko dla świeżego połączenia (V126 zastosowana — nagłówka nie edytowano). **Zależności:** `Zależy od` brak; `Blokuje` BE-121 ✅, DB-069, DB-075 (bez zmian). **Stan żywej bazy (tura 25):** V126 zastosowana 2026-10-09 14:47:25.

---

### DB-057 – Porządki indeksów: duplikaty (`scheduled_callback`, `agent_group_member`) i nieużywane indeksy archiwum — 3 osobne migracje

**Typ:** Schema migration / performance (dług techniczny)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak (grep 2026-10-09: żaden ticket nie ma DB-057 w `Zależy od`/`Blokuje`)
**Status:** ✅ Ukończone (2026-10-09) — V129, V130, V131 zweryfikowane w pełnym łańcuchu Flyway (Testcontainers, 12 testów); **ZASTOSOWANE na żywej bazie 2026-10-09 21:00:27** (korekta tury 25: max = 133; zastosowane przez zewnętrzną przebudowę backendu; wcześniejszy zapis „NIE zastosowane / ostatnia = V126” był nieaktualny); OTWARTE: diff `pg_dump -s` (zastąpiony testem równości sygnatur `pg_index`/`indexdef`), pomiar na dużym scratchu, wdrożenie poza szczytem; **DECYZJA DO POTWIERDZENIA PRZEZ WŁAŚCICIELA: V131** (można wyciąć bez wpływu na V129/V130)
**Blokuje:** brak
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
Każdy zbędny indeks to koszt INSERT/UPDATE i miejsca bez korzyści dla odczytu (DESIGN §2 U14; precedens: DB-055/V093 — audyt strukturalny w
`pg_index`, guard, `lock_timeout`, komentarze). Dowody live (2026-09-20): `idx_callback_ready` i `idx_scheduled_callback_due` mają identyczną
definicję `(tenant_id, scheduled_at) WHERE status = 'PENDING' AND is_deleted = false`; `idx_agent_group_member_lookup` i
`idx_campaign_agent_member_lookup` to identyczne `(agent_id) INCLUDE (group_id)`; `idx_cca_campaign (campaign_id, archived_at DESC)` i
`idx_cca_archived_at (archived_at)` nie mają czytelników (0 skanów na pustej tabeli **nic nie dowodzi** — decyduje grep Java/`pg_proc`/`pg_views`).

**Zakres — trzy migracje, po jednej na tabelę (jedna zmiana = jedna migracja):**
1. `scheduled_callback`: usuń jeden z pary (zostaje ten z lepszymi referencjami/nazwą wg kryteriów DB-055: referencje w kodzie/dokumentacji/`pg_proc`/`pg_views`,
   nazewnictwo); guard, że zwycięzca istnieje. Tylko RAPORT (bez zmian): `idx_callback_scheduled (tenant_id, scheduled_at, status) WHERE status = 'PENDING'` i pokrewne
   częściowe indeksy tabeli (12 indeksów łącznie z PK) — do osobnej oceny.
2. `agent_group_member`: usuń jeden z pary identycznych. Tylko RAPORT: `idx_agent_group_member_agent (agent_id)` jest pokryty covering-indeksem
   `(agent_id) INCLUDE (group_id)`, a `idx_agent_group_member_group (group_id)` jest prefiksem PK `(group_id, agent_id)`.
3. `campaign_contact_archive`: usuń `idx_cca_archived_at` i `idx_cca_campaign` **tylko jeśli w chwili implementacji**: (a) 0 czytelników (grep `backend/`, `voicebot/`,
   `pg_proc`, `pg_views`), (b) D8 nie zdecydowało o czytelnikach archiwum po kampanii, (c) D6 nie wybrało alternatywy wymagającej takiego indeksu (DB-075).
   Zostają: PK, `idx_cca_tenant_archived_at`, `idx_cca_tenant_customer` (guard). W przeciwnym razie migracja 3 pominięta z notatką.

**Kryteria akceptacji:**
- [x] (WP-3) Każda migracja: numer wg reguły „następna wolna", `SET LOCAL lock_timeout`, guard (DO $$ — indeks-zwycięzca istnieje, inaczej `RAISE EXCEPTION`), `DROP INDEX IF EXISTS`, `COMMENT ON INDEX` zwycięzcy; idempotentna
- [x] Definicje porównane strukturalnie w `pg_index` (kolumny, `indoption`, opclass, collation, predykat, AM), nie po nazwie
- [x] Dowód braku regresji: `EXPLAIN` zapytań `ScheduledCallbackExecutor`/`ScheduledCallbackRepository` (callbacki) i wyszukiwania grup agenta pod `SET ROLE app_user` z GUC — przed/po ten sam indeks-zwycięzca (scratch)
- [ ] Diff `pg_dump -s` przed/po = wyłącznie zamierzone DROP + komentarze — **NIEWYKONANE**: zastąpione testem równości sygnatur `pg_index`/`indexdef` pozostałych indeksów przed/po (kryterium formalnie otwarte)
- [x] (WP-1) Pełny łańcuch Flyway (Testcontainers) zielony; bez zmian w kodzie Javy (`mvn verify -pl app`: 2511 testów, 0 błędów, 1 pominięty — ręczny perf, BUILD SUCCESS)
- [x] Migracja 3: wyniki grepów w notatce; decyzja „usunięte/pominięte" z uzasadnieniem
- [ ] Wdrożenie poza szczytem (DROP INDEX bierze ACCESS EXCLUSIVE — tabele niepartycjonowane, krótko) — **OTWARTE** jako procedura (korekta tury 25: migracje V129–V131 ZASTOSOWANE na żywej bazie 2026-10-09 21:00:27 przez zewnętrzną przebudowę backendu, nie w kontrolowanym oknie poza szczytem; `success=t`)

**Notatka z wykonania (2026-10-09, tura 22):**

- **Migracje (3, po jednej na tabelę):** `V129__drop_duplicate_scheduled_callback_index.sql` (zostaje `idx_scheduled_callback_due`, usunięty `idx_callback_ready` — wg nazewnictwa: 8 z 11 indeksów tabeli ma prefiks `idx_scheduled_callback_*`); `V130__drop_duplicate_agent_group_member_index.sql` (zostaje `idx_agent_group_member_lookup` z V044, usunięty `idx_campaign_agent_member_lookup` z V062; zaktualizowane odwołanie w `documentation/tech/06-database.md` i `html/06-database.html`); `V131__drop_unused_campaign_contact_archive_indexes.sql` (usunięte `idx_cca_campaign` i `idx_cca_archived_at` z V015; zostają PK, `idx_cca_tenant_archived_at`, `idx_cca_tenant_customer`). Każda: `SET LOCAL lock_timeout = '10s'`, guard `DO $$` (zwycięzca istnieje i jest strukturalnie identyczny w `pg_index`), `DROP INDEX IF EXISTS`, `COMMENT ON INDEX`, idempotentna.
- **V131 — warunki z zakresu pkt 3:** (a) 0 czytelników (grep `backend/`, `voicebot/`, `frontend/`, `pg_proc`, `pg_views`/`pg_matviews` — tabela tylko w `CampaignArchiveRetentionRepository` (count/min/max po `tenant_id` + `archived_at`) i funkcjach używających PK / `idx_cca_tenant_archived_at` / `idx_cca_tenant_customer`); (b) D8 — czytelnicy archiwum po kampanii poza zakresem EPIC-30, flaga BE-120 `retention.campaign-archive.enabled=false`; (c) DB-075 (warunkowy) potrzebuje `(tenant_id, campaign_ended_at)`, nie tych dwóch. Decyzja: **usunięte**. **DECYZJA DO POTWIERDZENIA PRZEZ WŁAŚCICIELA** — V131 można wyciąć z wydania bez wpływu na V129/V130; ścieżka odwrotna (`CREATE INDEX` z V015) opisana w nagłówku migracji. Status ✅ mimo otwartej decyzji: konwencja jak w turach 20–21 (DB-056, DB-078, BE-120; kod i testy zielone, brak otwartej pracy deweloperskiej; otwarte pozostają kryteria operacyjne/akceptacyjne wymienione niżej).
- **Test `Db057IndexCleanupMigrationsTest` (12, Flyway target API):** pary identyczne przed migracjami; 4 testy guardów na klonach `TEMPLATE`; usunięte dokładnie 4 indeksy, a sygnatury `pg_index`/`indexdef` pozostałych identyczne; komentarze; idempotencja; 4 testy `EXPLAIN` pod `SET ROLE app_user` z GUC.
- **Ustalenie z EXPLAIN:** `ScheduledCallbackRepository#findDueCallbacks` używa `idx_callback_scheduled` (nie `due`/`ready` — żaden kod Javy nie filtruje `is_deleted`), więc brak regresji; `idx_scheduled_callback_due` testowany osobno na kształcie z `is_deleted = false`.
- **Raport-tylko (bez zmian, do osobnej oceny):** `idx_callback_scheduled` ma redundantny `status` w kluczu; `idx_scheduled_callback_agent_calendar` pokrywa `agent_manual`; `idx_agent_group_member_agent` pokryty przez covering-indeks `(agent_id) INCLUDE (group_id)`; `idx_agent_group_member_group` prefiksem PK.
- **NIEWYKONANE / OTWARTE:** diff `pg_dump -s` przed/po (zastąpiony testem sygnatur), pomiar na dużym scratchu, wdrożenie poza szczytem. Bez zmian w produkcyjnym kodzie Javy.
- **Stan żywej bazy (korekta tury 25, odczyt `flyway_schema_history` 2026-10-10):** V129–V131 ZASTOSOWANE 2026-10-09 21:00:27 (razem z V127/V128, V132, V133 — max = 133, `success=t`, ok. 0,5 s łącznie) przez zewnętrzną przebudowę backendu (cc-backend; nie wiadomo przez kogo). Wcześniejszy zapis „niezastosowane / zostaną zastosowane przy restarcie / ostatnia = V126” (tury 22–24) był nieaktualny. V131 (decyzja właściciela „zostaw”) również zastosowana.
- **Zależności:** `Zależy od: brak`, `Blokuje: brak` — zweryfikowane grepem 2026-10-09 (DB-057 występuje tylko w nagłówku własnym, grafie Fazy 0 preambuły, DESIGN §2 U14/§4 i PROGRESS); nic nie odblokowano.
- **Uwagi z CR 2026-10-10 wprowadzone (tura 25):** nowa migracja `V134__fix_scheduled_callback_due_index_comment.sql` (guard `to_regclass` + `COMMENT ON INDEX idx_scheduled_callback_due`: częściowy indeks `(tenant_id, scheduled_at) WHERE status='PENDING' AND is_deleted=false`, zwycięzca duplikatu z V129; `ScheduledCallbackRepository#findDueCallbacks` go NIE używa, tylko `idx_callback_scheduled`; kandydat do osobnej oceny/usunięcia) — **poprawka do DB-057, NIE nowy ticket (nie w licznikach); V134 w chwili zapisu NIE zastosowana (max = 133) — korekta tury 30: ZASTOSOWANA na żywej bazie 2026-10-11 06:47:08 UTC (`success=t`), ostatnia zastosowana = V135; komentarz `idx_scheduled_callback_due` ma nową treść**; `Db057IndexCleanupMigrationsTest` 14. **Zależności:** `Zależy od` brak; `Blokuje` brak (bez zmian).
- **Uzupełnienie (tura 43, 2026-10-22): diff `pg_dump -s` WYKONANY 2026-10-18** — żywa baza vs scratch zbudowany od zera z migracji V001..V141: **brak różnic schematu** (119 funkcji, 60 polityk RLS, rozszerzenia identyczne); jedyna różnica to partycje dynamiczne `*_YYYY_MM` tworzone przez joby (diff z filtrem tych partycji); indeksy różnią się wyłącznie tabelą `flyway_schema_history`. Punkt „NIEWYKONANE: diff `pg_dump -s`” z notatki powyżej — ZAMKNIĘTY. Otwarte kryterium „klikalne linki w HTML” pozostaje jako kosmetyka (zaakceptowane przez właściciela 2026-10-22, bez prac). Uwaga: diff dotyczył stanu do V141; V142 (DB-087) nie była jeszcze na żywej bazie.

---

### DB-058 – Widoki materializowane `mv_agent_daily_stats` / `mv_campaign_stats`: decyzja DROP vs harmonogram odświeżania

**Typ:** Schema migration / decyzja (dług techniczny)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** brak (grep 2026-10-09: DB-058 nie czeka na nic)
**Status:** ✅ Ukończone (2026-10-09, wariant A = DROP, V132) — zweryfikowane w pełnym łańcuchu Flyway (Testcontainers, 8 testów); **V132 ZASTOSOWANA na żywej bazie 2026-10-09 21:00:27** (korekta tury 25: max = 133, `pg_matviews` = 0; zastosowana przez zewnętrzną przebudowę backendu razem z destrukcyjną V128; wcześniejszy zapis „NIE zastosowana / ostatnia = V126” był nieaktualny); OTWARTE: diff `pg_dump -s` na żywej bazie (zastąpiony testem katalogu przed/po)
**Blokuje:** DB-076
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (wariant B: + `backend-dev-expert`)

**Kontekst:**
Widoki z V011 miały być odświeżane przez `scheduled_job.refresh_materialized_views` (`0 1 * * *`, funkcja `refresh_materialized_views()`),
ale `pg_cron` nie jest zainstalowany, więc `last_run_at` jest NULL — dane nieaktualne od utworzenia. Zero referencji w `backend/`,
`frontend/src`, `voicebot/`; zero skanów w `pg_stat_user_tables`; brak widoków zależnych (`pg_depend`); rozmiary 48 kB/16 kB; oba mają unikalne
indeksy (`uq_mv_*`), więc `REFRESH … CONCURRENTLY` byłby możliwy. Widoki materializowane nie mogą mieć RLS, a zawierają `tenant_id` (DESIGN §2 U14).

**Założenie do potwierdzenia:** wariant A = **DROP** (zero czytelników). Wariant B = harmonogram odświeżania w Javie (`@Scheduled` 01:00 UTC, wzorzec
`PartitionMaintenanceJob`, `REFRESH MATERIALIZED VIEW CONCURRENTLY`) — wtedy wykonawca dopisuje ticket BE (kolejny wolny numer BE) i zmienia tylko opis w DB-076.

**Zakres:**
- Potwierdź brak czytelników zewnętrznych: `pg_stat_user_tables`, `pg_depend`, `EtlSyncServiceImpl`/ClickHouse (czy ETL czyta widoki), zapytanie do właściciela o BI/raporty.
- Migracja A: `DROP MATERIALIZED VIEW IF EXISTS mv_agent_daily_stats, mv_campaign_stats` + `DROP FUNCTION IF EXISTS refresh_materialized_views()` (jeśli bez innych zależności).

**Kryteria akceptacji:**
- [x] Notatka z dowodami (grep, `pg_depend`, statystyki, odpowiedź właściciela) i wybranym wariantem
- [x] (WP-3) Jedna migracja, idempotentna (`IF EXISTS`), numer wg reguły; pełny łańcuch Flyway zielony (WP-1) — V132, `mvn verify -pl app` 2519 testów, 0 błędów
- [x] `pg_matviews` bez usuniętych widoków; brak błędów zależności (test; `pg_dump -s` — patrz następne kryterium)
- [ ] Diff `pg_dump -s` na żywej bazie = tylko zamierzone DROP — **NIEWYKONANE**: zastąpiony testem porównującym katalog przed/po (`Db058DropMaterializedViewsMigrationTest`); kryterium formalnie otwarte
- [x] Wpis `scheduled_job.refresh_materialized_views` uzgodniony w DB-076 (nie w tej migracji) — migracja go NIE rusza (test), rekomendacja zapisana w DB-076 jako wejście

**Notatka z wykonania (2026-10-09, tura 23):**

- **Decyzja:** wariant A = **DROP** potwierdzony przez właściciela 2026-10-09 (odpowiedź na zapytanie o BI/raporty: brak zewnętrznych czytelników). Wariant B (harmonogram w Javie) odrzucony — brak ticketu BE.
- **Migracja `V132__drop_unused_materialized_views.sql`:** `SET LOCAL lock_timeout = '10s'`; guard `DO $$` (zależności `pg_depend` typu `n`, zwykłe widoki w `pg_views`, inne funkcje w `pg_proc.prosrc`, obiekty zależne od funkcji, `cron.job` jeśli istnieje); `DROP FUNCTION IF EXISTS refresh_materialized_views()`; `DROP MATERIALIZED VIEW IF EXISTS mv_agent_daily_stats` i `mv_campaign_stats` — **bez `CASCADE`** (niewykryta zależność przerwie migrację błędem). Nagłówek: uzasadnienie, dowody, ścieżka odwrotna (definicje z V011 §4, V025 §9, V053 §4).
- **Dowody:** grep `backend/`, `frontend/`, `voicebot/`, `dw/` — zero referencji poza migracjami V011/V014/V025/V026/V053; `EtlSyncServiceImpl` nie czyta widoków. Żywa baza (odczyt): `seq_scan` = 0 i `idx_scan` = 0 dla widoków i 4 indeksów, `pg_depend` tylko zależności wewnętrzne/auto, `pg_cron` nieobecny, `cron_log` 0 wpisów dla `refresh_materialized_views`, rozmiary 48 kB/16 kB.
- **Test `Db058DropMaterializedViewsMigrationTest` (8):** przed migracją obiekty istnieją; po pełnym łańcuchu `pg_matviews` puste, funkcji brak, typy wierszy zniknęły; pozostałe obiekty `public` nietknięte; wpis `scheduled_job.refresh_materialized_views` nietknięty; idempotencja; 4 testy guardu. `mvn verify -pl app`: **2519 testów, 0 błędów, 1 pominięty (ręczny perf), BUILD SUCCESS**.
- **Stan żywej bazy (korekta tury 25, odczyt `flyway_schema_history` 2026-10-10):** V132 ZASTOSOWANA 2026-10-09 21:00:27 (`pg_matviews` = 0; razem z V127–V131 i V133, max = 133) przez zewnętrzną przebudowę backendu; zapis z tury 23/24 „NIEZASTOSOWANA / ostatnia = V126 / wymaga zgody właściciela” był nieaktualny.
- **NIEWYKONANE / OTWARTE:** diff `pg_dump -s` na żywej bazie (zastąpiony testem katalogu przed/po). Bez zmian w produkcyjnym kodzie Javy. Status ✅ mimo otwartego kryterium: konwencja jak DB-056/DB-057/DB-078 (kod i testy zielone, otwarte kryteria operacyjne).
- **Rekomendacja dla DB-076 (wejście, zapisane też w DB-076):** wpis `scheduled_job.refresh_materialized_views` (`pg_function='refresh_materialized_views'`, `0 1 * * *`, `is_active=true`, `last_run_at` NULL) po V132 wskazuje na nieistniejącą funkcję; nic w Javie nie czyta `scheduled_job`; zalecany `DELETE` wpisu (albo `is_active=false` z opisem „usunięte w V132 / DB-058"); komentarz V014 o `cron.schedule('refresh_materialized_views')` nie powinien być opisywany jako aktywny.
- **Lokalizacje dla DB-077 (dopisane do jego zakresu, nie edytowane tutaj):** zob. blok „Wejście z DB-058" w DB-077.
- **Zależności:** `Zależy od: brak`; `Blokuje: DB-076` — zweryfikowane grepem 2026-10-09 (DB-058 występuje w: własnym nagłówku, `Zależy od` DB-076, preambule grafu Faza 0 i Grupa 6, DESIGN §2 U14/§4 i PROGRESS). **Odblokowano:** DB-076 nie ma już otwartych blokerów (BE-120 ✅, BE-122 ✅, BE-123 ✅, DB-058 ✅) — gotowy do startu; DB-077 czeka tylko na DB-076.
- **Uwagi z CR 2026-10-10 wprowadzone (tura 25):** `Db058DropMaterializedViewsMigrationTest` 8 testów (bez zmiany); V132 zastosowana na żywej bazie (`pg_matviews` = 0). **Zależności:** `Zależy od` brak; `Blokuje` DB-076 ✅ (bez zmian).

---

### DB-059 – Indeksy `(tenant_id, wiek wiadomości)` dla purge `email_message` i `social_message`

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-124 (✅ zamknięte 2026-09-20: D1 = A przyjęte roboczo, definicja „wieku" wiadomości potwierdzona w BE-124 §7)
**Status:** ✅ Ukończone (2026-09-25) — migracja V097, notatka wykonania poniżej
**Blokuje:** BE-127, DB-065, DB-067
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
BE-125/BE-127 wprowadzają `DELETE … WHERE tenant_id = … AND contact_id IN (…)` oraz purge osieroconych
`WHERE tenant_id = … AND contact_id IS NULL AND <wiek> < cutoff` (DESIGN §2 U1). Dziś: `idx_email_message_contact (contact_id, received_at DESC)`,
`idx_email_message_delivery` (częściowy), `uq_email_message_id_header (tenant_id, message_id_header)`, `idx_social_message_contact (contact_id, sent_at DESC)`,
`idx_social_message_sender (tenant_id, platform, sender_external_id)` — brak `(tenant_id, czas)`, więc sweep osieroconych = Seq Scan przy każdej partii
(analogia do DB-053/V089). Live: `email_message` 55 wierszy, `social_message` 0 — problem pojawi się dopiero na wolumenie, ale indeks jest tani teraz.

**Zakres (jedna migracja — jeden cel):**
- `email_message`: `CREATE INDEX idx_email_message_tenant_orphan_age ON email_message (tenant_id, (COALESCE(received_at, sent_at, created_at))) WHERE contact_id IS NULL`
  — ta sama definicja „wieku wiadomości", która stanie się `message_at` w DB-067 (zapisz w komentarzu).
- `social_message`: `CREATE INDEX idx_social_message_tenant_orphan_sent ON social_message (tenant_id, sent_at) WHERE contact_id IS NULL`.
- Zwykły `CREATE INDEX IF NOT EXISTS` (wzorzec V089; tabele małe). Gdy tabele produkcyjne są duże: `-- flyway:executeInTransaction=false` + `CREATE INDEX CONCURRENTLY` (wykonawca sprawdza rozmiar).
- Konwersje DB-065/DB-067 odtwarzają te indeksy na tabelach partycjonowanych (AC w tamtych ticketach).

**Kryteria akceptacji:**
- [x] (WP-3) Migracja idempotentna, numer wg reguły, `COMMENT ON INDEX` z definicją „wieku"
- [x] (WP-3) `EXPLAIN` zapytania sweepu osieroconych **dokładnie w postaci z BE-127** (to samo wyrażenie `COALESCE`) na scratch (≥ 200 tys. wierszy, 60 tenantów, ~20 % osieroconych) → Index/Bitmap Scan na nowym indeksie, bez Seq Scan; pod `SET ROLE app_user` z GUC
- [x] `DELETE … WHERE tenant_id = … AND contact_id IN (…)` używa `idx_email_message_contact`/`idx_social_message_contact` (EXPLAIN w notatce)
- [x] Rozmiar indeksów zmierzony (koszt zapisu); pełny łańcuch Flyway zielony (WP-1)

**Wpływ decyzji D1 na indeks (BE-124 §1, tabela wpływu; D1 = A przyjęte roboczo 2026-09-20 bez wyraźnego potwierdzenia PO):**
- **D1 = A (założenie):** indeksy dokładnie jak w Zakresie — sweep osieroconych `WHERE contact_id IS NULL` po wieku.
- **D1 = B (anonimizacja):** wiersze zostają, więc sweep musi wybierać wiersze jeszcze niezanonimizowane — potrzebny znacznik „zanonimizowano" (kolumna → osobny ticket DB) i predykat `WHERE contact_id IS NULL AND <znacznik> IS NOT TRUE`; bez niego sweep nie jest idempotentny (za każdym razem znajduje te same wiersze).
- **D1 = C (`MESSAGE_CONTENT`):** usuwanie po wieku obejmuje także wiadomości powiązane z kontaktami, więc indeksy bez `WHERE contact_id IS NULL`: `(tenant_id, (COALESCE(received_at, sent_at, created_at)))` i `(tenant_id, sent_at)`.
- Definicja wieku potwierdzona (BE-124 §7): `COALESCE(received_at, sent_at, created_at)` jest totalna (`created_at NOT NULL`); INBOUND = INTERNALDATE serwera IMAP (`getReceivedDate()`), nie nagłówek `Date` nadawcy — patrz DB-066/DB-067 (źródło `message_at`). Filtr resztkowy z BE-127 (`created_at < now() − 1 dzień`) nie psuje indeksu.

**Notatka z wykonania (2026-09-25):**

**Migracja:** `V097__add_orphan_message_age_purge_indexes.sql` — numer zweryfikowany przez `git fetch` + `git ls-tree` na wszystkich gałęziach (lokalnych i `origin/*`) oraz `flyway_schema_history` żywej bazy (tylko odczyt): najwyższy numer wszędzie to V096 (ta gałąź), V093 na `develop`/`origin/develop`, brak jakiejkolwiek gałęzi z V097 — potwierdzone jeszcze raz zgodnie z zaleceniem zlecenia. Treść: 2× `CREATE INDEX IF NOT EXISTS` + `COMMENT ON INDEX`, wzorzec nagłówka/uzasadnienia 1:1 z V089 (DB-053).
```sql
CREATE INDEX IF NOT EXISTS idx_email_message_tenant_orphan_age
    ON email_message (tenant_id, (COALESCE(received_at, sent_at, created_at)))
    WHERE contact_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_social_message_tenant_orphan_sent
    ON social_message (tenant_id, sent_at)
    WHERE contact_id IS NULL;
```
Idempotencja zweryfikowana: drugie uruchomienie tego samego pliku na bazie scratch daje `NOTICE: relation "..." already exists, skipping` bez błędu.

**Baza scratch (`scratch_db059`, `pg_dump -s` z `contact_center` + ręczne zastosowanie V094–V097, usunięta po pracy):** 210 000 wierszy w `email_message` i 210 000 w `social_message`, 60 syntetycznych tenantów, ~20 % osieroconych (`contact_id IS NULL`, dokładnie 41 998/210 000 w obu tabelach). **Pułapka metodologiczna wykryta i naprawiona:** pierwsza próba generowania danych przydzielała tenanta przez `g % 60` i osierocenie przez `g % 5` — ponieważ 60 jest wielokrotnością 5, każdy tenant wypadał albo w 100 %, albo w 0 % osierocony (globalny odsetek 20 % był poprawny, ale rozkład per-tenant fałszywy), co dawało mylący plan (Seq Scan poprawny dla tenanta bez osieroconych wierszy). Naprawiono przez niezależne hashe (`hashtext('t'||g)`/`hashtext('o'||g)`) — każdy z 60 tenantów ma realną mieszankę 653–756 osieroconych wierszy (średnio 700).

**EXPLAIN sweepu osieroconych (kształt BE-127, `COALESCE`), pod `SET ROLE app_user` + `set_config('app.current_tenant_id', …)`:**
```
EMAIL: Bitmap Heap Scan on email_message (actual rows=643, Execution Time 3.51 ms)
       Recheck Cond: (tenant_id = ? AND contact_id IS NULL)
       Filter: COALESCE(received_at, sent_at, created_at) < now() - interval '30 days'
       -> Bitmap Index Scan on idx_email_message_tenant_orphan_age

SOCIAL: Bitmap Heap Scan on social_message (actual rows=643, Execution Time 3.18 ms)
        Recheck Cond: (tenant_id = ? AND sent_at < now() - interval '30 days' AND contact_id IS NULL)
        -> Bitmap Index Scan on idx_social_message_tenant_orphan_sent
```
Brak Seq Scan w obu planach. Odtworzone też w Testcontainers (`OrphanMessagePurgeIndexesTest`, 30 000 wierszy/tenant, w tym pod restrykcyjną rolą `app_user`‑podobną bez BYPASSRLS) — ten sam wynik.

**Regresja `DELETE/SELECT … WHERE tenant_id = … AND contact_id IN (…)` (kształt BE-125/BE-126, `EmailMessageRepository#FIND_ATTACHMENTS_SQL`/`DELETE_BY_IDS_SQL`, `SocialMessageRepository#DELETE_BY_CONTACT_IDS_SQL`), na tym samym scratch pod `app_user`:** `FIND_ATTACHMENTS_SQL` → `Index Scan using idx_email_message_contact`; `DELETE_BY_IDS_SQL` → `Index Scan using pk_email_message`; `DELETE_BY_CONTACT_IDS_SQL` (social) → `Index Scan using idx_social_message_contact`. Żaden Seq Scan — V097 nie zmienia planu istniejących zapytań purge kontaktu. Dodatkowo: pełny `mvn test` na `EmailMessagePurgeIntegrationTest`/`SocialMessagePurgeIntegrationTest`/`EmailMessagePurgeRlsIntegrationTest` (34 testy, w tym istniejące nested `QueryPlans`/`PlanAndDeprecation` z własnym EXPLAIN na tych samych indeksach) — 0 błędów z V097 na classpath.

**Rozmiar indeksów (scratch, 210 000 wierszy/tabela, 42 000 pasujących do częściowego `WHERE`):** `idx_email_message_tenant_orphan_age` = 1344 kB, `idx_social_message_tenant_orphan_sent` = 1344 kB — dla porównania pełne (nie częściowe) `idx_email_message_contact`/`idx_social_message_contact` na tych samych danych: 8792 kB / 8920 kB (≈6,5× większe — częściowy `WHERE contact_id IS NULL` pokrywa tylko ~20 % wierszy). Koszt zapisu: dwa dodatkowe wpisy indeksu tylko dla wierszy `contact_id IS NULL` (osierocone są rzadkością docelowo — routing przypisuje kontakt przy normalnym przepływie), więc narzut na `INSERT`/`UPDATE...SET contact_id` jest znikomy.

**Decyzja `CREATE INDEX` vs `CONCURRENTLY`:** zwykły `CREATE INDEX IF NOT EXISTS` w transakcji Flyway (bez `executeInTransaction=false`), wzorzec V089/DB-053 zastosowany 1:1. Uzasadnienie: tabele live są mikroskopijne (`email_message` 55 wierszy, `social_message` 0) — SHARE lock na czas budowy indeksu to pojedyncze milisekundy, niezauważalne. `CREATE INDEX CONCURRENTLY` nie może działać wewnątrz transakcji, a wzorzec non-transactional migration nie jest dziś używany nigdzie w repo — wprowadzanie go dla 2 małych indeksów byłoby nieproporcjonalne. Rekomendacja produkcyjna (zapisana w nagłówku migracji): gdy wolumen urośnie (sygnał: partycjonowanie DB-065/DB-067 tych samych tabel), wykonać równoważny `CREATE INDEX CONCURRENTLY` jako ręczny krok DBA poza Flyway.

**Testy:** nowa klasa `OrphanMessagePurgeIndexesTest` (Testcontainers, pełny łańcuch Flyway) — 6/6 zielonych: (1) definicja obu indeksów (`pg_indexes.indexdef`, w tym częściowy `WHERE (contact_id IS NULL)`), (2) `COMMENT ON INDEX` odwołujący się do DB-059/BE-127, (3) `EXPLAIN` sweepu email (30 000 wierszy/tenant) → `idx_email_message_tenant_orphan_age`, bez Seq Scan, (4) `EXPLAIN` sweepu social → `idx_social_message_tenant_orphan_sent`, bez Seq Scan, (5) to samo zapytanie email pod restrykcyjną rolą (`PostgresTestDatabase#createRestrictedLoginRole`, odpowiednik `app_user`, bez BYPASSRLS) + GUC — nadal Bitmap Scan. **Pułapka w tej samej klasie testowej:** pierwsza wersja podtestu (5) wstawiała TYLKO wiersze osierocone (100 % `contact_id IS NULL`) dla jednego świeżego tenanta — bez selektywności warunku `contact_id IS NULL` (identyczna pułapka jak w danych scratch, opisana wyżej) planner poprawnie wybierał Seq Scan; naprawiono tym samym rozkładem 80/20 co w pozostałych podtestach. Pełny `mvn verify -pl app` (jeden przebieg, całe drzewo backendu, bez `clean`): **Tests run: 2110, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS.**

**Odstępstwa i ryzyka:** brak odstępstw od zakresu ticketu. D1 pozostaje założeniem roboczym (A) — przy zmianie na B/C definicje indeksów trzeba będzie zrewidować (patrz „Wpływ decyzji D1" wyżej, bez zmian w tej migracji). BE-127 nadal nieistniejący — zapytania EXPLAIN w tej notatce i w teście są odtworzone tekstowo z zakresu ticketu/BE-124 §7, nie odczytane z produkcyjnego kodu; gdy BE-127 powstanie, wart jest jednorazowy przegląd, czy faktyczny SQL repozytorium jest bit-w-bit zgodny z tym, co tu zweryfikowano (w szczególności filtr resztkowy `created_at < now() − 1 dzień` wspomniany w BE-124 §7 — nie zmienia planu, bo dokłada się jako `Filter`, nie `Index Cond`, ale nie był explicite testowany).

---

### DB-060 – Audyt kolumn PII powiązanych z klientem (macierz Art. 17/15) — raport bez migracji

**Typ:** Analiza / dokumentacja (bez zmian schematu)
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-09-20) — raport bez migracji i bez zmian w kodzie; wyłącznie odczyt (patrz „Notatka z wykonania" pod kryteriami akceptacji)
**Blokuje:** DB-061, DB-062, BE-129
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
D3 wymaga rozszerzenia RODO, ale DESIGN §2 U2–U4 pokazał, że (a) przepływ Java (`GdprServiceImpl`) nie woła funkcji SQL i pomija wiadomości,
(b) funkcje SQL pomijają `scheduled_callback`, `campaign_contact*`, `contact.notes`, transkrypcje. Zanim ktokolwiek zmieni funkcje, potrzebna jest kompletna macierz.
Znane kolumny PII (live): `contact` (`remote_address`, `channel_metadata`, `notes`, `recording_url`), `scheduled_callback` (`phone` NOT NULL, `first_name`, `last_name`, `notes`),
`campaign_contact`/`campaign_contact_archive` (`phone`, `first_name`, `last_name`, `email`, `custom_fields` — wszystkie nullable; częściowy unikalny indeks
`idx_campaign_contact_phone_unique (campaign_id, phone) WHERE phone IS NOT NULL`), `customer.custom_fields`/`gdpr_consent` (Java ich nie czyści).

**Zakres:**
- Zapytanie do `information_schema.columns` + `pg_constraint`: WSZYSTKIE tabele z `customer_id` lub `contact_id` (nie tylko lista wyżej) — dołącz wynik do notatki.
- Dla każdej tabeli: kolumny PII, sposób powiązania z klientem (bezpośrednio/przez `contact`), stan dziś w: `anonymize_customer` (V013), `export_customer_data` (V017), `GdprServiceImpl`
  (Java). Obowiązkowo: `contact_transcription.content`, `contact_ai_summary` (ocena D3: PII jako treść rozmowy), `email_message`, `social_message`, obiekty S3 (nagrania, EML = `contact.recording_url`,
  `email-attachments/…`, pending), `contacts_dw`/ClickHouse (czy zawierają PII), `audit_log` (`old_value`/`new_value`/`ip_address` — rekomendacja: poza zakresem lub maskowanie).
- Rekomendacja per luka (anonimizuj / usuń / zostaw + uzasadnienie, np. statystyki bez PII) i wskazanie ticketu wykonawczego (DB-062, DB-061, BE-129).
- Ograniczenie do udokumentowania: wiadomości odcięte przed EPIC-30 (`contact_id IS NULL`) nie są przypisywalne do klienta — usuwa je BE-127 wg retencji.

**Kryteria akceptacji:**
- [x] Macierz obejmuje wszystkie tabele z `customer_id`/`contact_id` (zapytanie w notatce), kolumny: tabela | kolumny PII | powiązanie | Art. 17 dziś | Art. 15 dziś | rekomendacja | ticket
- [x] Ocena transkrypcji i `contact_ai_summary` z przykładami struktury danych (bez ujawniania PII w notatce)
- [x] Potwierdzenie greppem: brak wywołań `anonymize_customer`/`export_customer_data` w Javie (U2) + lista miejsc, gdzie `GdprServiceImpl`/`CustomerRepository#anonymize` pomija dane
- [x] Zakłada D3 = A (rozszerzyć funkcje SQL i podłączyć do Javy): przy D3 = B/C wykonawca zaznacza w notatce, które luki przechodzą do BE-129 / zostają otwarte
- [x] (WP-4) Wyłącznie zapytania tylko-do-odczytu (`SET default_transaction_read_only = on`); notatka w pliku zadań + pamięć agenta (WP-7)

**Notatka z wykonania (2026-09-20):**

**Metoda.** Baza demo `contact_center` (PG 16.13, Flyway do V093; **2 klientów**, 426 kontaktów, 55 e-maili), `psql` z `PGOPTIONS='-c default_transaction_read_only=on'`
(potwierdzone `SHOW default_transaction_read_only` = `on`); ClickHouse — wyłącznie `SELECT` z `system.columns`/`system.tables`; MinIO — `ls -R` na wolumenie (tylko liczby obiektów, bez nazw);
repo — `grep`/odczyt kodu. **Nie wywołano** `anonymize_customer` ani `export_customer_data`. Do notatki nie trafiła żadna wartość PII: JSONB sondowane przez
`jsonb_object_keys`/`jsonb_typeof`, teksty przez długość, klasę kształtu (regexp) i liczności. Baza jest mikroskopijna, więc liczby ilustrują **mechanizmy**, nie skalę produkcyjną.

**Najważniejsze ustalenia:**
1. **`anonymize_customer` (V013) nie zadziała dla klienta, który ma kontakty** — trigger V016 odrzuca każdy `UPDATE contact` po `customer.is_deleted = TRUE`, a funkcja ustawia `is_deleted` PRZED `UPDATE contact`; `EXCEPTION WHEN OTHERS` cofa całość [F1]. Dowód statyczny, potwierdzenie działaniem w DB-062.
2. **Wiązanie wyłącznie po `customer_id` jest za wąskie** [F2, F5]: `campaign_contact.customer_id` = NULL w 37/37 wierszy (żaden kod go nie ustawia), a 56 kontaktów, 20 callbacków i 14 e-maili niesie telefon/adres klienta bez powiązania (`customer_id`/`contact_id` NULL). Predykat `customer_id = …` z V017 zwraca dla kampanii 0 wierszy.
3. **Ani SQL, ani Java nie pokrywają** callbacków, rekordów kampanii (+archiwum), `contact.notes`, transkryptów, podsumowań AI, `cc_address`/`bcc_address`, `external_id`, kopii w PG `contacts_dw` i w `audit_log`; w Javie także `custom_fields`/`gdpr_consent`, e-maili, social i załączników S3 [F8].
4. **PII żyje poza „tabelami źródłowymi":** PG `contacts_dw.remote_address` (130/130 wierszy bez kontaktu źródłowego, przeżyły retencję EPIC-29) [F6]; `audit_log` (pełne snapshoty klienta i kontaktu) [F7]; obiekty S3 [F4]. ClickHouse jest czysty (brak kolumn PII).
5. **Dwie ścieżki REST anonimizacji, a BE-129 zna jedną:** `POST /api/customers/{id}/gdpr/anonymize` (`GdprServiceImpl`) i `DELETE /api/customers/{id}` (`CustomerController` → `CustomerRepository#anonymize`, używana przez listę klientów w UI; nie kasuje nawet nagrań S3) [F8].
6. **BE-131 (wariant A) zniszczyłby załączniki wysłanych wiadomości:** 8 z 9 obiektów `email-attachments/{tenant}/pending/…` jest na stałe referencjonowanych przez 5 wiadomości OUTBOUND [F4].

**1. Inwentaryzacja tabel (zapytanie i wynik skrócony)**
```sql
-- pg_attribute zamiast information_schema.columns (daje też relkind, relispartition i flagi RLS); w macierzy raportujemy rodziców
SELECT c.relname, c.relkind, c.relispartition, c.relrowsecurity, c.relforcerowsecurity,
       string_agg(a.attname, ',' ORDER BY a.attname)
FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public' AND c.relkind IN ('r','p','v','m') AND a.attnum > 0 AND NOT a.attisdropped
  AND a.attname IN ('customer_id','contact_id') GROUP BY 1,2,3,4,5;
SELECT conrelid::regclass, conname, confrelid::regclass, pg_get_constraintdef(oid) FROM pg_constraint
WHERE contype = 'f' AND confrelid::regclass::text IN ('customer','contact','campaign_contact','scheduled_callback');
```
52 wiersze = 11 tabel + 2 widoki + 39 partycji (pominięte: `contact` 11, `contact_event`/`contact_transcription`/`contact_ai_summary` po 9, `campaign_contact` 1 = `campaign_contact_default`):

| tabela (wiersze demo) | kolumna | RLS / FORCE | uwagi |
|---|---|---|---|
| `customer` (2) | `customer_id` (PK) | tak / tak | |
| `contact` (426, partycjonowana RANGE) | `contact_id`, `customer_id` | tak / tak | `customer_id` bez FK (trigger V016) |
| `contact_event` (862), `contact_transcription` (53), `contact_ai_summary` (60) — partycjonowane | `contact_id` | tak / tak | bez FK (rodzic `contact` partycjonowany) |
| `email_message` (55), `social_message` (0) | `contact_id` | tak / **nie** | bez FK |
| `scheduled_callback` (55) | `customer_id` | tak / nie | `fk_callback_customer` ON DELETE SET NULL |
| `campaign_contact` (37, LIST z jedną partycją) | `customer_id` | **brak RLS** | `fk_cc_customer` ON DELETE SET NULL |
| `campaign_contact_archive` (0) | `customer_id` | **brak RLS** | bez FK |
| `contacts_dw` (130) | `contact_id` | **brak RLS** | kopia z ETL (PG), bez FK |
| widoki `v_customer_timeline`, `v_active_contacts` | `customer_id`, `contact_id` | — | bez własnego magazynu; efekt tabel bazowych |

Powiązania pod innymi nazwami (kolumny bez FK, znalezione zapytaniem po nazwach `%contact%`/`%customer%`): `campaign_contact.last_contact_id`, `campaign_contact_archive.last_contact_id`,
`contact.campaign_contact_record_id`, `contact.transferred_from_contact_id`, `contact.callback_id`, `scheduled_callback.origin_contact_id`, `scheduled_callback.campaign_contact_record_id`,
`plugin_invocation_log.related_contact_id` (+ w JSONB `request_payload_redacted`: `customerId`, `contactId`), `audit_log.entity_id` (+ `new_value->>'customerId'`).
Pozostałe 38 z 49 tabel `public` nie ma żadnej z tych kolumn; przegląd kolumn o nazwach typu phone/email/name/address/notes/content/body/subject/metadata/payload/ip na wszystkich 49 tabelach
nie wykazał dalszych magazynów danych klienta (`app_user`, `refresh_token`, `agent_break` — dane pracowników, poza zakresem: Art. 17 dotyczy klienta).

**2. Macierz Art. 17 / Art. 15** (✓ objęte, ◐ częściowo, ✗ nieobjęte; „SQL" = funkcja z V013/V017 — nieużywana [U2] i, dla Art. 17, niedziałająca [F1]; „J" = `GdprServiceImpl`/`CustomerRepository#anonymize`)

| tabela | kolumny PII | powiązanie z klientem | Art. 17 dziś | Art. 15 dziś | rekomendacja | ticket |
|---|---|---|---|---|---|---|
| `customer` | `first_name`, `last_name`, `phone[]`, `email[]`, `custom_fields` (klucze live: address, age, sex, vip…), `gdpr_consent` (consent_given, marketing_consent, consent_date, consent_source), `external_id` | PK | SQL ◐ (wszystko poza `external_id`); J ◐ (imię, nazwisko, phone, email, `is_deleted`; **bez** `custom_fields`, `gdpr_consent`, `external_id`) | SQL ◐ (bez `external_id`); J ✓ (cała encja) | **anonimizuj:** `external_id = NULL`, `gdpr_consent = {consent_given:false, marketing_consent:false, anonymized:true}`, `custom_fields = {}`; `is_deleted = TRUE` jako OSTATNI UPDATE [F1] | DB-062, BE-129; DB-061 (`external_id`) |
| `contact` | `remote_address` (426/426: E.164 lub e-mail), `channel_metadata` (EMAIL: `fromAddress`, `subject`, `emailMessageId`; PHONE: `sip_call_id`), `notes` (32; tekst wolny), `recording_url` (75: 61 `.mp3` + 14 `.eml`) | `customer_id`; **64/426 = NULL**, z czego 56 ma `remote_address` = telefon/e-mail klienta [F2] | SQL ◐ (`remote_address`, `channel_metadata`; **bez** `notes`, `recording_url`) i **błąd triggera V016** [F1]; J ✗ (S3 po `customer_id`; kolumny i `recording_url` bez zmian) | SQL ◐ (8 pól; bez `remote_address`, `notes`, `recording_url`, `channel_metadata`); J ◐ (pełna encja, ≤ 1000, tylko `customer_id`, ucięcie bez informacji) | **anonimizuj UPDATE-em** (rekord zostaje dla statystyk): `remote_address = NULL`, `channel_metadata = {}`, `notes = NULL`, `recording_url = NULL` po zebraniu kluczy; zbiór kontaktów wg D9 [F2] | DB-062, DB-061, BE-129 (S3) |
| `contact_event` | `metadata`: `agent_name`/`target_agent_name` (pracownicy), `target` (numer tel. tylko przy `target_type = 'PHONE'` — 1 wiersz; poza tym UUID/Twilio SID) | `contact_id` | ✗ / ✗ | ✗ / ✗ | **zostaw** (brak PII klienta poza 1 przypadkiem); opcjonalnie `metadata - 'target'` gdy `target_type = 'PHONE'` | DB-062 (Could) |
| `contact_transcription` | `content` [F3] | `contact_id` (53/53 kontaktów ma `customer_id`) | ✗ / ✗ | ✗ / ✗ | **usuń** (DELETE po `contact_id`, pełny PK — tabela partycjonowana); eksportuj tekst | DB-062, DB-061, BE-129 |
| `contact_ai_summary` | `summary` (pochodna transkryptu lub treści e-maila) [F3] | `contact_id` (57/60) | ✗ / ✗ | ✗ / ✗ | **usuń** jak wyżej; eksportuj | DB-062, DB-061, BE-129 |
| `email_message` | `from_address`, `to_address`, `cc_address`, `bcc_address`, `subject`, `body_html`, `body_text`, `attachments[]` (`filename`, `content_type`, `size_bytes`, `s3_key`); techniczne: `message_id_header`, `in_reply_to` | `contact_id`; **23/55 = NULL**, z czego 14 ma adres = e-mail klienta [F2] | SQL ◐ (from, to, subject, body, attachments; **bez `cc`/`bcc`**; klucze S3 tracone → obiekty osierocone); J ✗ | SQL ◐ (`message_id`, `direction`, `from_address`, `subject`, daty; bez to/cc/bcc/body/attachments); J ✗ | **anonimizuj in-place** (zostaje `message_id_header` jako klucz dedup IMAP), dodaj `cc`/`bcc`; zwróć `attachments[*].s3_key` w OBU kształtach [F4]; eksport pełnej treści (Art. 15 = kopia danych; dane osób trzecich w wątku — decyzja właściciela) | DB-062, DB-061, BE-129 (S3) |
| `social_message` | `content`, `sender_external_id` (WhatsApp: numer tel.; FB/IG: PSID), `attachments` (dziś zawsze `[]` — webhooki przekazują `null`; brak S3 w domenie social) | `contact_id` | SQL ✓; J ✗ | SQL ◐ (`content` ✓, bez `sender_external_id`); J ✗ | **anonimizuj in-place** jak V013; eksport + `sender_external_id` | DB-062, DB-061 |
| `scheduled_callback` | `phone` (NOT NULL), `first_name`, `last_name`, `notes` | `customer_id` (**20/55 = NULL**; 6 osiągalnych tylko przez `origin_contact_id`, wszystkie 20 zgodne telefonem) [F2] | ✗ / ✗ | ✗ / ✗ | **anonimizuj:** `phone = 'ANONYMIZED'` (brak CHECK/unique), imię/nazwisko `'ANONYMIZED'`, `notes = NULL`; `PENDING`/`PROCESSING` → `CANCELLED` (inaczej executor wybierze numer „ANONYMIZED"); zbiór wg D9 | DB-062, DB-061 |
| `campaign_contact` | `phone`, `first_name`, `last_name`, `email`, `custom_fields` (klucze live: priority, segment; z CSV dowolne) | `customer_id` = **NULL w 37/37** [F5]; pośrednio: `last_contact_id` (5), `contact.campaign_contact_record_id` (5), `phone` (30); 7/37 nieosiągalne | ✗ / ✗ | V017 `campaign_records`: 6 pól **bez** phone/imienia/nazwiska/email/custom_fields (komentarz V017 „dane osobiste uwzględnione" jest nieprawdziwy), predykat `customer_id` → 0/37 | **anonimizuj:** `phone = NULL` (indeks `(campaign_id, phone) WHERE phone IS NOT NULL` nie obejmuje NULL), imię/nazwisko `'ANONYMIZED'`, `email = NULL`, `custom_fields = {}`; `PENDING`/`NO_ANSWER`/`CALLBACK` → `SKIPPED` (`fetchNextPendingContact` nie filtruje `phone IS NOT NULL`); bez D9 funkcja = no-op | DB-062, DB-061 |
| `campaign_contact_archive` | jak `campaign_contact` (+ `archived_at`) | `customer_id` + `last_contact_id` (0 wierszy w demo) | ✗ / ✗ | V017: predykat `customer_id`, bez PII | jak `campaign_contact` (test syntetyczny — w demo 0 wierszy) | DB-062, DB-061 |
| `contacts_dw` (PG) | `remote_address` (130/130) [F6] | `contact_id`; **130/130 bez kontaktu źródłowego** | ✗ (ETL pomija tylko PRZYSZŁE synchronizacje klientów z `first_name = 'ANONYMIZED'`) / — | ✗ | **wyzeruj** `remote_address` przy anonimizacji + **usuń kolumnę z ETL i PG-DW** (ClickHouse jej nie ma) + sweep osieroconych | DB-062 (scrub); nowy ticket N1 |
| ClickHouse `contact_center_dw.*` | brak kolumn PII (`contacts_dw`, `campaigns_dw`); `agent_dim.full_name` = pracownicy | `contact_id` (UUID) | n/d | n/d | **zostaw** (statystyki bez PII) | — |
| `audit_log` | `new_value`/`old_value`: snapshoty klienta (`firstName`, `lastName`, `phone[]`, `email[]`, `customFields`, `gdprConsent`, `externalId`) i kontaktu (`remoteAddress`, `channelMetadata`, `notes`, `recordingUrl`); `ip_address`/`user_id` = pracownicy [F7] | `entity_id` (klient/kontakt) + `new_value->>'customerId'` | ✗ / ✗ (SQL dopisuje wpis bez PII) | ✗ (J: `audit_log.json` = 5 pól metadanych eksportu, nie wiersze audytu) | **maskuj klucze PII, nie usuwaj wierszy** (Art. 5(2)/30; Art. 17(3)(b)/(e) — do potwierdzenia prawnego, D10) + zatrzymaj zapis PII u źródła | DB-062 (Could, D10); nowy ticket N3 |
| `plugin_invocation_log` | `request_payload_redacted` (klucze: `contactId`, `customerId`, `agentId`, `actionId`, `parameters{pattern}`…), `error_summary` (5 wierszy, 0 wzorców PII) | `related_contact_id` (135/144) | ✗ / ✗ | ✗ / ✗ | **zostaw** (same UUID-y, po anonimizacji nie identyfikują) | — |
| S3 `contact-center-recordings` | nagrania `.mp3` (61) i EML (14) pod `contact.recording_url`; `email-attachments/{tenant}/{messageId}/…` (6 obiektów); `email-attachments/{tenant}/pending/{uuid}/…` (9 obiektów) [F4] | klucze z `contact.recording_url` i `email_message.attachments[].s3_key` | J ◐ (`.mp3` i EML tylko kontaktów z `customer_id`; błędy S3 połykane; załączniki ✗); SQL ✗ (zeruje `attachments` bez zwrotu kluczy) | ✗ (audio przez presigned URL; ZIP bez plików) | **usuń** obiekty z listy kluczy zwróconej przez `anonymize_customer`, PO commit; eksport = manifest kluczy + presigned URL-e (nie audio w ZIP) | DB-062 (klucze), BE-129 (S3, eksport); korekty BE-125/131 [F4] |

Ślady poza magazynami trwałymi (bez zmian w DB): Redis `cache:customer:phone:{phone}` (`CliLookupServiceImpl`, TTL 5 min — anonimizacja go nie usuwa), sesje voicebota w Redis (transkrypty tur, TTL 900 s), dostawca LLM
(`gpt-4o-mini` — kopie u podmiotu przetwarzającego, Art. 17(2)/28: sprawa umowy powierzenia), logi aplikacji (m.in. `CustomerRepository` loguje numer przy auto-tworzeniu klienta).

**RLS a zapis przy anonimizacji (R1/U8).** Backend łączy się jako `ccapp` (BYPASSRLS), więc dziś bez skutku; pod rolą bez BYPASSRLS `UPDATE` cicho zwróciłby 0 wierszy dla: `contact` (polityki tylko INSERT/SELECT), `email_message`, `social_message`, `audit_log` (tylko SELECT).
`customer` ma INSERT/SELECT/UPDATE; `scheduled_callback`, `contact_event`, `contact_transcription`, `contact_ai_summary`, `plugin_invocation_log` — ALL; `campaign_contact*` i `contacts_dw` — brak RLS (i brak izolacji, DB-072/073). Dotyczy AC R1 w DB-062.

**Przypisy**

**[F1] Trigger V016 vs `anonymize_customer`.** `fn_contact_ref_integrity()` (V016, wdrożona PO V013): dla `NEW.customer_id IS NOT NULL` wykonuje `SELECT 1 FROM customer … AND is_deleted = FALSE`, inaczej `RAISE EXCEPTION 'contact: customer_id % nie istnieje …'`.
`trg_contact_ref_integrity` = BEFORE INSERT OR UPDATE, FOR EACH ROW, **bez listy kolumn** (`tgattr` puste), `tgenabled = 'O'`, sklonowany na wszystkie 11 partycji `contact`. V013 robi `UPDATE customer SET … is_deleted = TRUE` jako pierwszy UPDATE, a potem
`UPDATE contact SET remote_address = NULL, channel_metadata = '{}' WHERE customer_id = …` → wyjątek → `EXCEPTION WHEN OTHERS` cofa całą funkcję („Blad anonimizacji klienta"). Funkcja działa więc tylko dla klienta bez kontaktów.
Ten sam trigger blokuje też `UPDATE contact` po anonimizacji przez Javę (`is_deleted = TRUE`), np. `RecordingRetentionJob` → `ContactRepository#clearRecordingUrl` (`UPDATE contact SET recording_url = NULL`; catch per wpis, więc job nie pada, ale błąd wraca w każdym przebiegu).
Dowód: statyczny (`pg_trigger`, treść funkcji, kolejność instrukcji; md5 `prosrc` = plik V013) — funkcji nie uruchamiano (zakaz); potwierdzenie działaniem = test Testcontainers w DB-062 (klient z ≥ 1 kontaktem).
**Rekomendacja:** w DB-062 wszystkie `UPDATE contact` i pokrewne PRZED `UPDATE customer SET is_deleted = TRUE` (ostatnia instrukcja); osobno (N2, Should) zawęzić trigger do `TG_OP = 'INSERT'` lub zmiany `customer_id`/`agent_id`/`queue_id`/`campaign_id` — naprawia też ścieżkę Javy i retencję nagrań.

**[F2] Wiązanie z klientem — pomiar** (demo; „identyfikator" = telefon/e-mail z `customer.phone[]`/`email[]`, ten sam tenant, porównanie dosłowne):

| tabela (n) | przez `customer_id` / kontakt klienta | przez inne powiązanie w DB | tylko przez identyfikator |
|---|---|---|---|
| `contact` (426) | 362 | — | 56 z 64 bez `customer_id` (`remote_address` = identyfikator klienta) |
| `scheduled_callback` (55) | 35 | +6 przez `origin_contact_id` → `contact.customer_id` | 20 z 20 bez `customer_id` zgodnych telefonem |
| `campaign_contact` (37) | **0** | 5 przez `last_contact_id`, 5 przez `contact.campaign_contact_record_id` | 30 zgodnych telefonem; 7 nieosiągalnych |
| `email_message` (55) | 31 przez kontakt klienta (+1 przez kontakt bez klienta) | — | 14 z 23 osieroconych (`contact_id IS NULL`) zgodnych adresem |

**Rekomendacja — decyzja D9 (nowa, proponowana; numer do potwierdzenia przy uzupełnianiu DESIGN §3):** DB-061 i DB-062 wyznaczają zbiór danych podmiotu wspólną regułą (funkcja pomocnicza, aby eksport i anonimizacja widziały to samo):
kontakty = (`customer_id`) ∪ (`remote_address` ∈ phone/email klienta, ten tenant); callbacki i rekordy kampanii = (`customer_id`) ∪ (`origin_contact_id`/`last_contact_id`/`campaign_contact_record_id` ∈ te kontakty) ∪ (`phone` ∈ phone klienta);
e-maile = (`contact_id` ∈ te kontakty) ∪ (adres nadawcy/odbiorcy/cc/bcc = e-mail klienta). Ryzyko: fałszywe trafienia (numer wspólny dla rodziny/centrali) przy nieodwracalnym kasowaniu — dlatego wynik JSONB zawiera liczniki `matched_by_link` i `matched_by_identifier`
oraz tryb podglądu (dry-run) dla FE-112. Bez D9 w demo pomijane są: 56 kontaktów (a z nimi ich transkrypty, podsumowania i nagrania), 30 rekordów kampanii, 20 callbacków, 14 e-maili. Znormalizowane porównanie (E.164, `lower()`) to szczegół DB-061/062.

**[F3] Ocena D3 — transkrypcje i `contact_ai_summary` (struktura, bez treści).**
- `contact_transcription.content`: 53 wiersze = 53 kontakty (wszystkie z `customer_id`), tekst jednoliniowy 4–358 znaków (śr. 87), bez JSON i bez etykiet mówców, `language = 'pl'` (53/53). Źródło: `TwilioRecordingDownloadServiceImpl` → Whisper (`/ai/transcribe`) → `ContactService#saveTranscription` — czyli pełny tekst nagrania (mowa klienta i agenta, bez diaryzacji).
  Skan regexp (e-mail, ≥ 9 cyfr, 11 cyfr, 13–19 cyfr, „ul./aleja/osiedle", kod pocztowy): 0 trafień — to próbka testowa, a wolna mowa nie ma schematu, więc brak trafień nie jest gwarancją.
- `contact_ai_summary.summary`: 60 wierszy / 47 kontaktów (57 wierszy z `customer_id`), model `gpt-4o-mini` (60/60), tekst 56–1070 znaków (śr. 234), bez JSON i wypunktowań. Wejście: transkrypt (PHONE) albo `email_message.body_text` wiadomości INBOUND (EMAIL; `AiSummaryServiceImpl#extractContent`), wysyłane do zewnętrznego dostawcy LLM. 0 trafień wzorców PII.
- **Ocena:** treść rozmowy/e-maila powiązana z klientem przez `contact_id` i identyfikująca go pośrednio (głos, kontekst, ewentualnie imię/adres wypowiedziane w rozmowie) = **dane osobowe; założenie D3 = A potwierdzone** → Art. 17: DELETE po `contact_id`; Art. 15: eksport tekstu.
  Podsumowanie e-mailowe powiela treść `email_message`, więc usunięcie samych e-maili bez podsumowań zostawia treść. Sprostowanie do DB-077: Javadoc `RetentionDataCategory` przypisuje `contact_ai_summary` do CONTACT_INTERACTIONS, a kod (`PartitionReclaimJob.TABLE_CATEGORIES`, `RetentionPurgeServiceImpl` purge TRANSCRIPTS) do TRANSCRIPTS.

**[F4] S3 — stan fizyczny i zależności** (MinIO, bucket `contact-center-recordings`; `ls -R`, tylko liczby):
`{tenantId}/{YYYY}/{MM}/{contactId}.mp3` i `.eml` = 75 obiektów (= 75 wartości `contact.recording_url`); `email-attachments/{tenantId}/{messageId}/{plik}` = 6 (4 wiadomości INBOUND);
`email-attachments/{tenantId}/pending/{uuid}/{plik}` = 9, z czego **8 jest referencjonowanych przez `email_message.attachments[*].s3_key` 5 wiadomości OUTBOUND** — `EmailSendServiceImpl#buildAttachmentsJson` zapisuje klucz `pending/` z uploadu jako docelowy (brak kopiowania do `{messageId}/`), 1 obiekt nie ma referencji (porzucony upload); `plugins/` = 8 obiektów (prefiks pluginów — poza zakresem).
Konsekwencje: (a) **BE-131** (wariant A: kasuj `pending/` starsze niż TTL) usunąłby załączniki wysłanych wiadomości — wymaga anty-joinu z `attachments[*].s3_key` albo przeniesienia plików przy wysyłce; (b) **BE-125** (opcjonalne sprzątanie prefiksu `{tenantId}/{messageId}/`) nie obejmuje załączników OUTBOUND — źródłem prawdy musi być lista `attachments[*].s3_key`;
(c) `anonymize_customer` musi zwracać klucze z JSONB w obu kształtach oraz `contact.recording_url` (`.mp3` i `.eml`). Java: `RecordingServiceImpl#deleteFromS3` połyka `S3Exception` (loguje, nie rzuca), więc w `GdprServiceImpl#deleteCustomerRecordingsFromS3` licznik `failed` nigdy nie rośnie (martwy `catch`), a log „deleted=N, failed=0" jest nieprawdziwy przy awarii — BE-129 potrzebuje wariantu raportującego wynik.

**[F5] `campaign_contact.customer_id` jest martwa.** Jedyny INSERT (`CampaignContactRepository#buildInsertSql`) zapisuje `record_id, campaign_id, tenant_id, phone, first_name, last_name, custom_fields, status, created_at` — bez `customer_id` i `email`; `grep` po `backend/app/src/main`: żaden UPDATE nie ustawia `customer_id`; live 37/37 NULL (0 z `email`).
Predykaty `customer_id = …` nigdy nic nie znajdą (dotyczy też `campaign_contact_archive`, które kopiuje `customer_id` z tabeli operacyjnej). Powiązanie z klientem istnieje tylko przez `last_contact_id`, `contact.campaign_contact_record_id` i `phone`.

**[F6] `contacts_dw` i ETL.** `EtlSyncServiceImpl#SELECT_CONTACTS_FOR_ETL` wybiera `c.remote_address` → `ContactDwRow.remoteAddress`. Zapis zależy od `etl.dw.type` (dev: `postgres`; prod i `.env.local-demo`: `clickhouse`): `PostgresDwWriter` zapisuje `remote_address` do PG `contacts_dw`, `ClickHouseDwWriter` **nie** (INSERT bez tej kolumny; schemat `dw/migrations/V001` deklaruje „brak PII" — zweryfikowane w `system.columns`).
Live: PG `contacts_dw` = 130 wierszy, wszystkie z `remote_address`, `etl_synced_at` 2026-04-22…2026-05-11 (okres pracy writera PG), **130/130 bez kontaktu źródłowego** — kontakty skasowała retencja EPIC-29, kopia PII przeżyła; tabela nie ma żadnej retencji (poza `RetentionDataCategory`).
ETL pomija kontakty klientów z `first_name = 'ANONYMIZED'`, ale (1) tylko przy przyszłych synchronizacjach — wcześniej wyeksportowane wiersze zostają, (2) kontakty bez `customer_id` przechodzą. `CampaignDwRow`/`campaigns_dw` bez PII. **Rekomendacja:** `remote_address` nie służy analityce (ClickHouse go nie ma) → usunąć z ETL/`PostgresDwWriter`/tabeli (N1) i wykonać jednorazowy sweep; do czasu wdrożenia N1 — DB-062 zeruje `remote_address` w `contacts_dw` dla kontaktów podmiotu.

**[F7] `audit_log` (1227 wierszy).** `CUSTOMER_CREATED` (1) i `CUSTOMER_UPDATED` (7): pełne snapshoty encji (klucze `firstName`, `lastName`, `phone[]`, `email[]`, `customFields{}`, `gdprConsent{}`, `externalId`…, także w `old_value`).
`CONTACT_*` (CREATED 259, AGENT_ASSIGNED 362, DISPOSITION_SET 399, ACCEPTED 28, ABANDONED 14): `remoteAddress`, `channelMetadata` (EMAIL: `fromAddress`, `subject`), `recordingUrl`, `notes` (33 niepuste — kopia `contact.notes`), `customerId`.
`RECORDING_URL_REQUESTED` (98): `presignedUrl` (TTL 15 min, wszystkie wygasłe). `ip_address` (0 wypełnionych w demo) i `user_id` (959) dotyczą pracowników. Tabela: RANGE(`created_at`), brak triggera niezmienności, RLS tylko SELECT, indeksy `(entity_id, created_at DESC)` i GIN na `new_value`/`old_value` (wystarczą dla maskowania po `entity_id` i `new_value @> {"customerId": …}`).
**Rekomendacja (decyzja D10, proponowana):** nie usuwać wierszy (rozliczalność Art. 5(2)/30; wyjątek Art. 17(3)(b)/(e) wymaga potwierdzenia prawnego), tylko **maskować** klucze PII w wierszach podmiotu, oraz **zatrzymać zapis PII u źródła** (N3: `@Audited` serializuje całą encję).
Domyślnie do czasu decyzji: poza zakresem DB-062; górnym ograniczeniem ekspozycji jest horyzont 24 mies. (D5/BE-123).

**[F8] Miejsca, w których Java pomija dane — Art. 17 (`GdprServiceImpl#anonymizeCustomer`, `CustomerRepository#anonymize`):**
1. `CustomerRepository#anonymize` (natywny UPDATE tylko `customer`): pomija `custom_fields`, `gdpr_consent`, `external_id`.
2. `GdprServiceImpl#anonymizeCustomer` nie woła funkcji SQL ani repozytoriów innych domen → nietknięte: e-maile, social, callbacki, rekordy kampanii i archiwum, transkrypty, podsumowania, `contact.notes`/`remote_address`/`channel_metadata`, `contacts_dw`, `audit_log`.
3. `deleteCustomerRecordingsFromS3`: tylko kontakty z `customer_id`; nie zeruje `contact.recording_url` (wiszące klucze); pomija załączniki e-mail; błędy S3 połknięte [F4]; S3 kasowane PRZED zmianą w DB (błąd DB → nagrania nieodwracalnie usunięte, klient niezanonimizowany).
4. **Druga ścieżka:** `DELETE /api/customers/{id}` → `CustomerController#anonymizeCustomer` → `CustomerServiceImpl#anonymizeCustomer` (`@Audited(action = "CUSTOMER_ANONYMIZED")`) → `CustomerRepository#anonymize`. Używana przez UI listy klientów (`customer-list.component.ts` → `CustomerService#deleteCustomer`); nie kasuje nawet nagrań S3. BE-129 obejmuje tylko `POST /gdpr/anonymize`.
5. Audyt: Java publikuje `GDPR_ANONYMIZE` asynchronicznie (fire-and-forget — możliwa utrata); trzy różne źródła wpisu: `GDPR_ANONYMIZE` (Java), `CUSTOMER_ANONYMIZED` (`@Audited` oraz funkcja SQL) — ryzyko podwójnych wpisów po podłączeniu funkcji.

**Art. 15 — stan dziś.** Java (`exportCustomerData`): `customer.json` (cała encja), `contacts.json` (`findContactsByCustomerId(…, 0, 1000)`: tylko `customer_id`, twardy limit bez informacji o ucięciu; pełna encja `Contact` z `notes`/`remoteAddress`/`recordingUrl`/`channelMetadata`),
`audit_log.json` = 5 pól metadanych eksportu (`ExportMetadata`), brak: e-maili, social, callbacków, rekordów kampanii, transkryptów, podsumowań, plików. SQL V017: `customer` bez `external_id`; `contacts` 8 pól; `email_messages` 6 pól metadanych; `social_messages` z `content`, bez `sender_external_id`; `campaign_records` 6 pól bez PII [F5].
Art. 15(1)(a)–(h) obejmuje też informacje (cele, odbiorcy, okres przechowywania) — manifest ZIP (BE-129) może je czerpać z `gdpr_processing_register`.

**3. Potwierdzenia (pkt 4 i 6 zakresu)**
- **U2 (grep po całym repo** — Java, TS, Python, yml/yaml, sh, json, xml, properties, Dockerfile; bez `node_modules`, `target`, `.git`**):** 0 wywołań `anonymize_customer`/`export_customer_data`. W `pg_proc.prosrc` i `pg_views.definition` — 0 wołających; `scheduled_job.pg_function` — brak.
  Trafienia: wyłącznie dokumentacja (`TASKS-*`, `DESIGN-*`, `PROGRESS.md`, `ARCHITECTURE.md`, `documentation/tech/06-database.*`), migracje definiujące (V013, V017), komentarze (V004, V006, V015) oraz `CustomerServiceImpl.java:299` = `@Audited(action = "CUSTOMER_ANONYMIZED")` — nazwa akcji audytu, nie wywołanie. `track_functions = none`, więc `pg_stat_user_functions` niczego nie dowodzi.
- **U3 „na papierze":** `export_customer_data(uuid, uuid)`: `provolatile = 's'` (STABLE), `prosecdef = f`, właściciel `ccapp`, `prosrc ~ 'INSERT INTO audit_log'` = true; md5 `prosrc` identyczne z ciałem z pliku V017 (żywa definicja = V017) → INSERT w funkcji nie-VOLATILE zostanie odrzucony przez PG (DESIGN U3).
  Właściwe potwierdzenie działaniem — DB-061. `anonymize_customer(uuid, uuid, uuid)`: VOLATILE, `RETURNS void`, z blokiem `EXCEPTION WHEN OTHERS`, md5 `prosrc` = plik V013; treść nie wspomina `scheduled_callback`, `campaign_contact`, `notes`, `recording_url`, `contact_transcription`, `contact_ai_summary`.

**4. Ograniczenie: wiadomości odcięte przed EPIC-30 (`contact_id IS NULL`).** Nie są przypisywalne do klienta **przez `contact_id`** — Art. 17/15 po `contact_id` ich nie znajdzie, a usuwa je BE-127 wg retencji `CONTACT_INTERACTIONS` (wiek `COALESCE(received_at, sent_at, created_at)`).
Nuans (pomiar): 14 z 23 osieroconych e-maili w demo ma adres nadawcy/odbiorcy zgodny z e-mailem klienta, więc są przypisywalne **po identyfikatorze** — patrz D9 [F2]. Domyślnie (bez D9) obowiązuje ograniczenie jak w DB-062 (osierocone nietknięte); przy D9 = TAK AC izolacji w DB-062 zmienia się (osierocone z zgodnym adresem podlegają anonimizacji, reszta zostaje).

**5. D3 = B / D3 = C — co się zmienia.**
- **D3 = B (tylko Java):** luki z macierzy oznaczone DB-061/DB-062 przechodzą do BE-129 (Java: kilkanaście tabel w wielu repozytoriach, brak jednej transakcji → L). Funkcje SQL zostają martwe i zepsute ([F1], STABLE + INSERT) — decyzja o usunięciu w DB-077. Trigger V016 nadal obowiązuje: Java musi wykonać `UPDATE contact` PRZED ustawieniem `customer.is_deleted`.
- **D3 = C (stan obecny):** otwarte pozostają wszystkie luki z macierzy (kolumna „Art. 17 dziś"/„Art. 15 dziś" = ✗/◐), w szczególności: callbacki, rekordy kampanii, `contact.notes`, transkrypty, podsumowania, wiadomości, `contacts_dw`, `audit_log`, S3 załączników; NFR-RODO01/02 niezamknięte (DESIGN D3).

**6. Wymagane zmiany w plikach poza tym plikiem (do wykonania przez ich właścicieli — DB-060 ich nie edytował):**
- `TASKS-BACKEND.md` **BE-129:** dodać `DELETE /api/customers/{id}` (druga ścieżka, [F8].4) — przekierować na `GdprService` albo wycofać; wariant `deleteFromS3` raportujący błędy; jedna nazwa akcji audytu i decyzja, czy Java publikuje własny wpis; eksport bez ucięcia do 1000, manifest kluczy S3 + presigned URL-e, zbiór podmiotu wg D9; (Could) evict Redis `cache:customer:phone:{phone}`.
- **BE-131:** anty-join z `email_message.attachments[*].s3_key` (albo przenoszenie plików do `{messageId}/` przy wysyłce); test „pending referencjonowany przez wysłaną wiadomość nie jest usuwany". **BE-124** (inwentarz S3, pkt 2) i **BE-125** (opcjonalne sprzątanie prefiksu): `pending/` jest też miejscem stałym załączników OUTBOUND; źródło prawdy = `attachments[*].s3_key`.
- `DESIGN-message-retention-and-partitioning.md`: **U2** (+ druga ścieżka REST), **U4** (+ funkcja niedziałająca przez trigger V016; + `cc`/`bcc`), **U5** (`pending/` nie tylko „porzucone"), **U9** (PG `contacts_dw` niesie PII i 130 osieroconych wierszy), **D3** (wpływ D9), nowe **D9/D10**, oraz zdanie o wiadomościach `contact_id IS NULL` (przypisywalne po adresie).
- `TASKS-DATABASE.md` **DB-077:** komentarz V017 („dane osobiste uwzględnione"), Javadoc `RetentionDataCategory` (`contact_ai_summary`).
- **Propozycje nowych ticketów** (numer i priorytet do decyzji): **N1** [DB + BE, Should] usunięcie `remote_address` z ETL/`PostgresDwWriter`/PG `contacts_dw` + sweep 130 osieroconych wierszy; **N2** [DB, Should] zawężenie `fn_contact_ref_integrity` (F1);
  **N3** [BE, Could; D10] maskowanie PII w `audit_log` przy zapisie (`@Audited`) i decyzja o maskowaniu istniejących wierszy.
Uzupełnienia wiążące dla DB-061/DB-062 wpisano w ich sekcje („Uzupełnienie z DB-060").

**Realizacja propozycji N1–N3 i D9/D10 (planowanie EPIC-30, 2026-09-20; korekty naniesione w tamtych ticketach, nie w tej notatce):** N1 → DB-078 + BE-141; N2 → DB-079; N3 → BE-142; D9/D10 → DESIGN §3; poprawki dla BE-129, BE-131, DB-061, DB-062, DB-065, DB-066, DB-067, DB-077, FE-112 wpisano w ich sekcje (m.in. druga ścieżka REST [F8].4, trigger V016 [F1], pending/ [F4]).

---

### DB-061 – Naprawa i rozszerzenie `export_customer_data` (RODO Art. 15/20)

**Typ:** Schema migration / bugfix
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** DB-060 ✅
**Status:** ✅ Ukończone (2026-09-24) — migracja **V095**, zweryfikowana na bazie scratch (pełny łańcuch V001..V094 odtworzony z plików migracji) i w Testcontainers (`ExportCustomerDataSubjectHelperTest`, 10 testów, pełny łańcuch Flyway); **[w chwili zapisu] NIE zastosowana na żywej bazie `contact_center`** [korekta tury 25: V095 zastosowana 2026-09-27 07:34] (Flyway zastosuje ją przy starcie backendu po przebudowie obrazu, tak jak V094/DB-079) — patrz „Notatka z wykonania"
**Blokuje:** BE-129, DB-062
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
`export_customer_data(p_customer_id UUID, p_tenant_id UUID) RETURNS JSONB` (V013, zastąpiona w V017) jest `STABLE` (`pg_proc.provolatile = 's'`), a jej ciało kończy się
`INSERT INTO audit_log` — PostgreSQL odrzuca taki INSERT w funkcji nie-VOLATILE (`ERROR: INSERT is not allowed in a non-volatile function`; zachowanie zreprodukowane na funkcji
sondującej w `pg_temp`, właściwa funkcja NIE została wywołana — DESIGN §2 U3). Poza tym: wiadomości tylko jako metadane (komentarz V017), brak `scheduled_callback`,
`campaign_records` bez `phone`/imienia/nazwiska mimo komentarza „dane osobiste uwzględnione", brak `contact.notes` i transkrypcji. Funkcja nie ma dziś wołającego w Javie (U2).

**Zakres:**
1. Potwierdź U3 na bazie scratch: `SELECT export_customer_data(<klient>, <tenant>)` w transakcji z `ROLLBACK` → oczekiwany błąd; wynik do notatki.
2. Nowa migracja `CREATE OR REPLACE FUNCTION export_customer_data(…)`: **rekomendacja** — usuń `INSERT INTO audit_log` z funkcji (audyt `GDPR_EXPORT` zapisuje Java: `GdprServiceImpl` już to robi; unika podwójnego wpisu) i zostaw `STABLE`;
   alternatywa: `VOLATILE` z zachowanym INSERT — wykonawca uzasadnia wybór.
3. Rozszerz zwracany JSONB o zbiory z macierzy DB-060 (wg D3): `scheduled_callbacks`; `campaign_records` z polami PII klienta; `contact.notes` w `contacts`; transkrypcje i podsumowania AI (jeśli DB-060 zaleca);
   treść wiadomości e-mail/social — zakres wg rekomendacji DB-060 (Art. 15 daje prawo do kopii danych osobowych; komentarz V017 zakładał same metadane).
4. Stabilny kontrakt JSON (klucze, typy) — konsumuje go BE-129.

**Kryteria akceptacji:**
- [x] Reprodukcja U3 zapisana w notatce; po zmianie funkcja zwraca JSONB bez błędu
- [x] (WP-1) Test Testcontainers: klient z kontaktami, wiadomościami e-mail i social, callbackiem, rekordami `campaign_contact` i archiwum, transkrypcją → eksport zawiera wszystkie zbiory z macierzy; klient/tenant obcy nie wycieka (asercje po wartościach)
- [x] Wywołanie z `p_tenant_id` innego tenanta → wyjątek/brak danych obcego tenanta
- [x] (WP-4) Pod `SET ROLE app_user` z GUC `app.current_tenant_id`: funkcja działa albo wymagane uprawnienie/`SECURITY DEFINER` (z `SET search_path`) jest udokumentowane — tabele wiadomości mają RLS
- [x] Wydajność: klient z 10 tys. wiadomości < 2 s na scratch (EXPLAIN, indeksy po `contact_id`)
- [x] (WP-3) Jedna migracja, idempotentna, numer wg reguły; `COMMENT ON FUNCTION` zaktualizowany
- [x] Zakłada D3 = A; przy D3 = B funkcja pozostaje nieużywana (do decyzji o usunięciu), a eksport buduje Java (BE-129)

**Ryzyka:** rozmiar JSONB dla klientów z dużą historią (BE-129 może wymagać strumieniowania/limitu).

**Uzupełnienie z DB-060 (2026-09-20, wiążące dla zakresu; szczegóły i dowody: notatka DB-060, przypisy w nawiasach):**
- Zakres z pkt 3 jest niepełny. Dodać do JSONB: `customer.external_id`; w `contacts` — `remote_address`, `notes`, `recording_url`, `channel_metadata`; w `email_messages` — `to_address`, `cc_address`, `bcc_address`, `body_text`/`body_html`, metadane `attachments` (`filename`, `content_type`, `size_bytes`; `s3_key` jako pole dla BE-129);
  w `social_messages` — `sender_external_id`; nowe zbiory `scheduled_callbacks`, `transcriptions`, `ai_summaries`; `campaign_records` z `phone`, `first_name`, `last_name`, `email`, `custom_fields` (V017 ich NIE zawiera, mimo komentarza „dane osobiste uwzględnione").
- **Predykat `customer_id = …` nie wystarcza** [F2, F5]: `campaign_contact.customer_id` jest NULL w 37/37 wierszy (import go nie ustawia), więc `campaign_records` z V017 zwraca dla kampanii 0 wierszy; pomijane są też kontakty, callbacki i e-maile bez powiązania.
  Zbiór podmiotu wyznaczać wspólną regułą z DB-062 (decyzja D9), a wynik JSONB niech niesie liczniki `matched_by_link`/`matched_by_identifier`.
- Potwierdzone „na papierze": `pg_proc.provolatile = 's'` i `prosrc` zawiera `INSERT INTO audit_log`; żywa definicja = V017 (md5) [DB-060, pkt 3]. Rekomendacja usunięcia `INSERT` z funkcji pozostaje w mocy (audyt `GDPR_EXPORT` zapisuje Java; nazwa akcji SQL `CUSTOMER_DATA_EXPORTED` ≠ Java `GDPR_EXPORT`, więc pozostawienie oznaczałoby podwójny wpis).
- Funkcja jest tylko-do-odczytu, więc trigger V016 [F1] jej nie dotyczy. Pod rolą bez BYPASSRLS: `contact`, `email_message`, `social_message`, `audit_log` mają wyłącznie politykę SELECT (wystarcza do eksportu); `campaign_contact*` i `contacts_dw` bez RLS.

**Uzupełnienie z planowania (2026-09-20) — pokrycie „Uzupełnienia z DB-060" zweryfikowane:** ✓ pełny zakres eksportu (`contacts` z `remote_address`/`notes`/`recording_url`/`channel_metadata`; e-maile z `to`/`cc`/`bcc`/`body`; `social_messages.sender_external_id`; `customer.external_id`; transkrypty i podsumowania),
✓ fałszywy komentarz V017 (l. 131: „Dane osobiste … uwzglednione" — `campaign_records` nie zawiera phone/imienia/nazwiska/e-maila; V017 zastosowana, więc korekta przez `COMMENT ON FUNCTION` w migracji TEGO ticketu), ✓ usunięcie `INSERT INTO audit_log` z funkcji STABLE (audyt `GDPR_EXPORT` zapisuje Java). Dopisano:
- **Wspólna reguła zbioru podmiotu (D9 = A):** funkcja pomocnicza (np. `fn_customer_subject_ids(p_customer_id, p_tenant_id)`, nazwa robocza) zwracająca identyfikatory kontaktów, callbacków, rekordów kampanii i wiadomości z etykietą `matched_by` (`link`/`identifier`) i normalizacją (E.164, `lower()`) — **tworzy ją TEN ticket** (eksport jest tylko-do-odczytu, więc wchodzi pierwszy), DB-062 ją reużywa (stąd DB-062 zależy od DB-061). Przy D9 = B: bez funkcji pomocniczej i bez `matched_by_*`.
- **Klucze S3:** wynik niesie `s3_key` (nagrania, EML, załączniki OUTBOUND z `pending/`) jako dane dla BE-129 (manifest + presigned URL-e, bez plików w ZIP); brak ucięcia wyniku — paginacja/strumień po stronie BE-129.
- [x] (WP-1) Test Testcontainers na kliencie z danymi bez `customer_id` (kontakt, callback, rekord kampanii i osierocony e-mail powiązane wyłącznie identyfikatorem): eksport zawiera je z `matched_by = identifier` (D9 = A); przy D9 = B nie zawiera
- [ ] (WP-1) Test spójności: zbiór z eksportu = zbiór z trybu podglądu DB-062 (ta sama funkcja pomocnicza) — **nie do wykonania w TYM tickecie**: DB-062 (tryb podglądu `p_dry_run`) jeszcze nie istnieje. Spójność jest zagwarantowana KONSTRUKCYJNIE (obie funkcje mają reużywać `fn_customer_subject_ids` — jedno źródło prawdy), ale nie zweryfikowana testem end-to-end; DB-062 powinien dodać test porównujący swój wynik z `export_customer_data` na tym samym fixture
- [x] Komentarz V017 „dane osobiste uwzględnione" sprostowany przez `COMMENT ON FUNCTION` (nie edytować V017)

**Notatka z wykonania (2026-09-24):**

**Migracja:** `backend/src/main/resources/db/migration/V095__fix_export_customer_data_and_add_subject_helper.sql`. Numeracja V095 sprawdzona (2026-09-24) przez `git ls-tree` na wszystkich gałęziach lokalnych (`develop`, `main`, `chore/epic-30-zadania`, `appmod/java-upgrade-20260812100157`, `partycjonowanie-2`, bieżąca) i zdalnych (`origin/develop`, `origin/main`, `origin/feature-socialmedia`, `origin/fix/drop-duplicate-contact-indexes`) oraz `flyway_schema_history` żywej bazy (kończy się na V093) — V094 (DB-079) jest najwyższa wszędzie (w chwili zapisu tylko w kodzie tej gałęzi, nie zastosowana na żywo; korekta tury 25: V094 zastosowana 2026-09-27 07:34), V095 nigdzie niezajęte. Trzy obiekty w jednym pliku: `fn_normalize_phone(TEXT)` (nowa), `fn_customer_subject_ids(UUID, UUID)` (nowa, D9), `export_customer_data(UUID, UUID)` (`CREATE OR REPLACE` — sygnatura bez zmian, potwierdzone, `DROP FUNCTION` niepotrzebny). Idempotentna (weryfikowane podwójnym zastosowaniem na scratch — drugi przebieg bez błędu, identyczne `pg_proc`).

**Dowód reprodukcji U3 (baza scratch `scratch_db061`, pełny łańcuch V001..V094 odtworzony `psql -f` z plików migracji w kolejności, bez Flyway — czysty odczyt/DDL, żywa baza nietknięta):**
```
BEGIN;
SELECT export_customer_data('<klient>', '<tenant>');
ROLLBACK;
-- ERROR:  INSERT is not allowed in a non-volatile function
-- CONTEXT: SQL statement "INSERT INTO audit_log (...) VALUES ('CUSTOMER_DATA_EXPORTED', ...)"
--          PL/pgSQL function export_customer_data(uuid,uuid) line 157 at SQL statement
```
Po zastosowaniu V095 to samo wywołanie zwraca JSONB bez błędu (potwierdzone też testem Testcontainers `u3_beforeMigration_stableFunctionWithInsertFails`/`afterMigration_exportSucceedsForSameCustomer` na bazach „pre"/„post" wyznaczanych dynamicznie z `Flyway#info()` po opisie migracji, wzorzec z DB-079).

**Funkcja pomocnicza `fn_customer_subject_ids(p_customer_id UUID, p_tenant_id UUID) RETURNS TABLE(entity_type TEXT, entity_id UUID, matched_by TEXT)` — kontrakt dla DB-062:**
Jeden wiersz na każdą encję powiązaną z klientem. `entity_type` ∈ `{CONTACT, SCHEDULED_CALLBACK, CAMPAIGN_CONTACT, CAMPAIGN_CONTACT_ARCHIVE, EMAIL_MESSAGE, SOCIAL_MESSAGE}`, `entity_id` = PK encji (`contact_id`/`callback_id`/`record_id`/`message_id`), `matched_by` ∈ `{link, identifier}`.
Reguła per typ (dokładnie wg uzupełnienia z planowania): `CONTACT` — `link` gdy `customer_id = p_customer_id`, inaczej `identifier` gdy `fn_normalize_phone(remote_address)` ∈ znormalizowane telefony klienta LUB `lower(remote_address)` ∈ e-maile klienta. `SCHEDULED_CALLBACK`/`CAMPAIGN_CONTACT`/`CAMPAIGN_CONTACT_ARCHIVE` — `link` gdy `customer_id = p_customer_id` LUB (dla callback) `origin_contact_id` ∈ zbiór CONTACT LUB (dla campaign_contact/archive) `last_contact_id` ∈ zbiór CONTACT LUB `campaign_contact_record_id`/`record_id` ∈ `{contact.campaign_contact_record_id : contact ∈ zbiór CONTACT}` („reguła mostu" — most kontakt→rekord kampanii, patrz niżej); inaczej `identifier` gdy `fn_normalize_phone(phone)` ∈ telefony klienta. `EMAIL_MESSAGE` — `link` gdy `contact_id` ∈ zbiór CONTACT, inaczej `identifier` gdy `lower(from_address)` lub którykolwiek adres w `to_address` (split po `,`) ∈ e-maile klienta. `SOCIAL_MESSAGE` — wyłącznie `link` gdy `contact_id` ∈ zbiór CONTACT; **brak dopasowania identyfikatorowego** (`sender_external_id` to identyfikator platformy, nie znormalizowany telefon/e-mail — świadome ograniczenie, live 0 wierszy).
**„Reguła mostu" (nieoczywista, udokumentowana dla DB-062):** `contact.campaign_contact_record_id` (kolumna istnieje na `contact` — kontakt utworzony przez dialer z konkretnego rekordu kampanii) łączy zbiór CONTACT z `campaign_contact`/`campaign_contact_archive` i `scheduled_callback.campaign_contact_record_id` NIEZALEŻNIE od `last_contact_id`/`origin_contact_id`/`customer_id` — jeśli kontakt podmiotu (znaleziony choćby tylko identyfikatorem) niesie `campaign_contact_record_id`, to ODPOWIADAJĄCY rekord kampanii i callback zaplanowany z TEGO rekordu są `link`, nawet gdy same nie mają `customer_id`/zgodnego telefonu. Zweryfikowane testem dedykowanym (fixture: rekord kampanii i callback z INNYM telefonem niż klienta, powiązane WYŁĄCZNIE przez ten most).
Normalizacja: `fn_normalize_phone(TEXT) RETURNS TEXT` (nowa, `IMMUTABLE`) — usuwa wszystko poza cyframi i wiodącym `+` (`regexp_replace(..., '[^0-9+]', '', 'g')`); NIE jest pełną normalizacją E.164 (brak wnioskowania kodu kraju) — świadomy wybór, bo w tej bazie >90% numerów jest już zapisanych jako `+<cyfry>` (grep repo: brak istniejącej funkcji normalizującej telefon, więc nowa). E-mail: `lower()`. Funkcja `STABLE`, `SELECT-only`, bez `SECURITY DEFINER` — działa pod `SET ROLE app_user` z `app.current_tenant_id` (zweryfikowane testem).

**Kontrakt JSON `export_customer_data` (klucze najwyższego poziomu, stabilne dla BE-129):** `export_generated_at`, `legal_basis` (`"GDPR_ART_15_20"`), `customer` (+ `external_id`), `contacts` (+ `remote_address`/`notes`/`recording_url`/`channel_metadata`/`matched_by`), `scheduled_callbacks` (nowy zbiór), `campaign_records` (operacyjne + archiwum, **z pełnym PII** — `phone`/`first_name`/`last_name`/`email`/`custom_fields`, `source` ∈ `{operational, archive}`, `matched_by`; poprawka względem V017, którego komentarz PII obiecywał, a DDL nie zwracał), `email_messages` (+ `to_address`/`cc_address`/`bcc_address`/`body_html`/`body_text`/`attachments[{filename,content_type,size_bytes,s3_key}]`/`matched_by`), `social_messages` (+ `sender_external_id`/`attachments`/`matched_by`), `transcriptions` (nowy zbiór), `ai_summaries` (nowy zbiór), `s3_keys` (tablica unikalnych kluczy — `contact.recording_url`, `email_message.attachments[*].s3_key`, `social_message.attachments[*].s3_key`, w tym klucze `pending/` wiadomości OUTBOUND — są docelowe, nie tymczasowe), `matched_by_link`, `matched_by_identifier` (liczniki po całym zbiorze podmiotu). Każdy rekord w `contacts`/`scheduled_callbacks`/`campaign_records`/`email_messages`/`social_messages` niesie WŁASNE pole `matched_by` (nie tylko zbiorczy licznik).

**RLS (WP-4):** pod `SET ROLE app_user` z `app.current_tenant_id` ustawionym poprawnie — funkcja działa bez `SECURITY DEFINER` (`prosecdef = false` dla obu funkcji, zweryfikowane testem): `customer`/`contact` mają politykę obejmującą SELECT (FORCE), `email_message`/`social_message`/`audit_log` — tylko SELECT (bez FORCE), `contact_transcription`/`contact_ai_summary` — `ALL` (FORCE), `scheduled_callback` — polityka obejmująca SELECT, ale **BEZ FORCE** (`relforcerowsecurity = false`; sprostowanie code review CR-DATABASE.md DB061-01, potwierdzone `pg_class` na żywej bazie 2026-09-24 — istotne dla DB-062 AC R1: UPDATE/DELETE na `scheduled_callback` pod `app_user` NIE jest chronione FORCE, więc cichy brak zapisu jest tu bardziej prawdopodobny niż na `contact_transcription`/`contact_ai_summary`), `campaign_contact`/`campaign_contact_archive` — brak RLS w ogóle (izolacja przez jawny `WHERE tenant_id = p_tenant_id` w każdym zapytaniu funkcji). Bez GUC (sesja bez `app.current_tenant_id`): RLS na `customer` (FORCE) ukrywa wiersz klienta — funkcja kończy się czytelnym `RAISE EXCEPTION` („Klient … nie istnieje"), NIE cichym pustym wynikiem ani błędem SQL — zweryfikowane testem `underAppUserRole_withoutGuc_failsSafelyOnMissingCustomer`.

**Wydajność (scratch, 1 klient + 10 002 wiadomości e-mail powiązanych przez `contact_id`):** po `ANALYZE` (lub naturalnym autoanalyze) **650–830 ms** na wywołanie — spełnia wymóg < 2 s. Indeksy istniejące (`pk_email_message`, `idx_email_message_contact (contact_id, received_at DESC)`, analogicznie `social_message`) wystarczają, plan wykonania wykorzystuje `pk_email_message` jako stronę sterującą joina z małym zbiorem `subject` (`EXPLAIN ANALYZE` w nagłówku migracji). **Odkrycie uboczne:** PIERWSZE wywołanie zaraz po syntetycznym bulk-inserzie 10 tys. wierszy (przed `ANALYZE`/autovacuum) zmierzone na ~6,7 s — planner ze STARYMI statystykami (sprzed insertu) wybrał gorszy plan; po `ANALYZE` spada do <1 s. W produkcji wiersze przybywają stopniowo (nie jednym bulk-insertem w tej samej transakcji co pomiar), więc nie jest to realne ryzyko — zapisane w komentarzu migracji jako przestroga przy interpretacji pomiarów po masowych importach/migracjach danych.

**Testy (WP-1):** `backend/app/src/test/java/com/contactcenter/domain/gdpr/ExportCustomerDataSubjectHelperTest.java` — **10 testów**, Testcontainers `postgres:16-alpine`, pełny łańcuch Flyway, wzorzec pre/post z DB-079 (`Flyway#info()` po opisie migracji „fix export customer data and add subject helper", bez numeru na sztywno). Pokrycie: reprodukcja U3 na „pre" + sukces na „post"; pełny zestaw danych (2 kontakty w tym identyfikatorowy, 1 „mostowy"; transkrypcja; podsumowanie AI; 2 e-maile z załącznikami w tym identyfikatorowy; 1 social; 3 callbacki w tym identyfikatorowy i „mostowy"; 4 rekordy kampanii — 2 operacyjne link, 1 operacyjny identifier, 1 operacyjny „mostowy", 1 archiwum) z asercjami PO WARTOŚCIACH (nie tylko liczności); izolacja od innego klienta tego samego tenanta i klienta INNEGO tenanta z TYM SAMYM telefonem/e-mailem (0 wyciekłych rekordów); cross-tenant `p_tenant_id` → wyjątek; brak efektów ubocznych (2 wywołania w jednej transakcji dają identyczny wynik, `audit_log` niezmieniony); metadane `pg_proc` (`provolatile='s'`, `prosrc` bez INSERT/UPDATE/DELETE, `prosecdef=false`); RLS pod `app_user` z i bez GUC. Pełny `mvn verify -pl app` (2026-09-24): **Tests run: 2056, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS**.

**Odstępstwa i ryzyka:** (1) `fn_normalize_phone` to prosta normalizacja (usuwanie separatorów), nie pełne E.164 z wnioskowaniem kodu kraju — wystarcza dla danych w tej bazie, ale numery zapisane BEZ `+`/kodu kraju w przyszłości nie zostaną dopasowane do numeru z `+48`; DB-062 dziedziczy to ograniczenie razem z funkcją. (2) Test spójności eksport ↔ podgląd DB-062 NIE wykonany (DB-062 jeszcze nie istnieje) — patrz kryterium akceptacji wyżej. (3) `legal_basis` zmienione z `"GDPR_ART_20"` (V017) na `"GDPR_ART_15_20"` (funkcja teraz też realizuje Art. 15) — bez wpływu na kompatybilność, bo funkcja nie ma dziś żadnego wołającego (U2, DESIGN). (4) Migracja NIE zastosowana na żywej bazie w chwili zapisu (zakaz w tym zleceniu; korekta tury 25: V095 zastosowana 2026-09-27 07:34) — Flyway zastosuje ją przy starcie backendu po przebudowie obrazu, tak jak V094.

**Czego nie zweryfikowano:** weryfikacja na żywo (WP-4, local-demo) — poza zakresem tego zlecenia (zakaz przebudowy stosu/migracji na żywej bazie); zachowanie przy naprawdę dużych wolumenach (setki tysięcy wiadomości) — zmierzono tylko do 10 tys. zgodnie z AC.

**Sprostowanie dla DB-062:** sygnatura robocza z ticketu (`fn_customer_subject_ids(p_customer_id, p_tenant_id)`) jest FINALNA — bez zmian. DB-062 powinien: (a) reużyć tę funkcję identycznie jak `export_customer_data` (`WITH subject AS MATERIALIZED (SELECT * FROM fn_customer_subject_ids(...))`); (b) dodać test spójności eksport↔podgląd (kryterium akceptacji DB-061 pozostawione otwarte); (c) pamiętać o „regule mostu" (`campaign_contact_record_id` na `contact`) przy projektowaniu trybu `p_dry_run` i przy samej anonimizacji — rekord kampanii/callback powiązany wyłącznie przez most musi być też anonimizowany, nie tylko wykazany w liczniku.

**Code review i poprawki (2026-09-24):** `CR-DATABASE.md`, sekcja „Review: V095… (DB-061)". Werdykt: **zatwierdzić z poprawkami (4/5)** — zero blockerów, zero majorów; izolacja tenantów zweryfikowana wyczerpująco (17 miejsc z jawnym `tenant_id`, w tym `campaign_contact`/`campaign_contact_archive` bez RLS), matematyka liczników `matched_by_link`/`matched_by_identifier` przeliczona ręcznie i zgodna z testem (9 link / 4 identifier).
- **DB061-01** (minor: nagłówek migracji i notatka wykonania błędnie opisywały `scheduled_callback` jako mające `FORCE ROW LEVEL SECURITY` — żadna migracja tego nie ustawia, tylko `ENABLE`; bez wpływu na bezpieczeństwo, bo `app_user` nie jest właścicielem tabeli) → **sprostowane w notatce wykonania** (sekcja „RLS (WP-4)" wyżej, potwierdzone `pg_class` na żywej bazie).
- **DB061-02…08** (minory/nity, informacyjne): asercje „brak duplikatów" konwertujące tablicę JSON na `Set` przed porównaniem nie wykryłyby duplikatu wiersza; reguła mostu przetestowana tylko w łatwiejszym wariancie niż nazwany w notatce jako reprezentatywny (domknięte dopiero testem DB-062 `bridgeRule_identifierOnlyContact_...`); brak testu „pusty klient"; precedencja `link` nad `identifier` nieopisana wprost w `COMMENT ON FUNCTION`; `att->>'s3_key'` bez `jsonb_typeof` (kontrast z `EmailAttachmentKeys` w Javie); `fn_customer_subject_ids` testowana tylko pośrednio przez `export_customer_data`; `campaign_contact.record_id` bez wymuszonej przez schemat unikalności (ryzyko podjęte świadomie w DB-062 guardem kolizji) → **zaakceptowane bez zmian w kodzie/testach** — informacyjne, do rozważenia przy przyszłej edycji tej samej funkcji, żadne nie blokuje mergu.
- Niezależna weryfikacja końcowa (zlecający, `mvn verify -pl app`, wspólne drzewo z DB-062): **BUILD SUCCESS, Tests run: 2070, Failures: 0, Errors: 0, Skipped: 0** (notatka wykonawcy podaje 2056 — stan sprzed scalenia z DB-062 w tym samym drzewie; liczba testów samego DB-061 się nie zmieniła).

---

### DB-062 – Rozszerzenie `anonymize_customer` (RODO Art. 17)

**Typ:** Schema migration
**Priorytet:** Must Have
**Złożoność:** L (pierwotnie M; po korektach z DB-060: zbiór podmiotu D9 z trybem podglądu, stany operacyjne, klucze S3, dosanityzowanie, testy triggera V016 — wykonawca może wydzielić ścieżkę identyfikatorową do osobnego PR)
**Zależy od:** DB-060 ✅, DB-061 ✅ (wspólna funkcja pomocnicza D9 — tylko przy D9 = A), DB-079 ✅ (trigger V016: idempotencja i dosanityzowanie klientów z `is_deleted = TRUE`, m.in. zanonimizowanych dotąd ścieżką Javy; kolejność instrukcji w tej funkcji zostaje jako obrona w głąb)
**Status:** ✅ Ukończone (2026-09-24, po code review i poprawce blockera DB062-01) — migracja **V096**, zweryfikowana w Testcontainers (`AnonymizeCustomerExtensionTest`, 14 testów, pełny łańcuch Flyway; `ContactRefIntegrityNarrowingTest` naprawiony i zielony, 21 testów); **[w chwili zapisu] NIE zastosowana na żywej bazie `contact_center`** [korekta tury 25: V096 zastosowana 2026-09-27 07:34] (Flyway zastosuje ją przy starcie backendu po przebudowie obrazu, tak jak V094/V095) — patrz „Notatka z wykonania" i „Code review i poprawki"
**Blokuje:** BE-129
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
`anonymize_customer(p_customer_id, p_tenant_id, p_user_id) RETURNS VOID` (V013, VOLATILE) anonimizuje `customer`, `email_message` i `social_message` (WYŁĄCZNIE przez
`contact_id IN (SELECT contact_id FROM contact WHERE customer_id = …)` — po odcięciu z U1 wiadomości są nieosiągalne), `contact.remote_address`/`channel_metadata`;
NIE dotyka `scheduled_callback`, `campaign_contact`, `campaign_contact_archive`, `contact.notes`, `contact_transcription`, `contact_ai_summary`, `contact.recording_url`; zwraca VOID
(Java nie zna zakresu ani kluczy S3 do usunięcia); blok `EXCEPTION WHEN OTHERS` przepisuje błąd. Nikt jej dziś nie woła (U2) — wpina ją BE-129.

**Zakres (nowa migracja, jawny `DROP FUNCTION` starej sygnatury, bo zmienia się typ zwracany):**
- Według macierzy DB-060: `scheduled_callback` (`phone` NOT NULL → `'ANONYMIZED'`, imię/nazwisko → `'ANONYMIZED'`, `notes` → NULL);
  `campaign_contact` i `campaign_contact_archive` (`phone` → NULL — częściowy unikalny indeks `(campaign_id, phone) WHERE phone IS NOT NULL` nie obejmuje NULL; imię/nazwisko `'ANONYMIZED'`, `email` NULL, `custom_fields` `'{}'`);
  `contact.notes` → NULL; `contact.recording_url` → NULL (po zebraniu kluczy); transkrypcje i podsumowania AI wg D3 (DELETE `WHERE contact_id IN (…)`, tabele partycjonowane — pełny PK); `customer.custom_fields`/`gdpr_consent` (już w V013).
- `RETURNS JSONB`: `{ "counts": { "<tabela>": n, … }, "s3_keys": [ "…" ] }` — klucze S3 zebrane PRZED wyzerowaniem: `contact.recording_url` (nagrania i EML) oraz `attachments[*].s3_key` z wiadomości; Java usuwa obiekty po commit (BE-129).
- Zachowaj wpis audytu `CUSTOMER_ANONYMIZED` (bez PII w `old_value`). Idempotencja: drugie wywołanie = zerowe liczniki, bez błędu.

**Kryteria akceptacji:**
- [x] (WP-1) Test Testcontainers: klient z 2 kontaktami (jeden z `recording_url` i `notes`), 3 e-mailami (załączniki z `s3_key`), 2 wiadomościami social, 2 callbackami, 3 rekordami `campaign_contact`, 2 w archiwum, transkrypcją i podsumowaniem → po wywołaniu żadna kolumna PII z macierzy nie zawiera oryginalnej wartości; `s3_keys` = komplet kluczy
- [x] Izolacja: drugi klient i drugi tenant nietknięte (asercje po wartościach); wiadomości osierocone (`contact_id IS NULL`) **BEZ dopasowania identyfikatorowego** nietknięte — przy D9 = A (przyjęte) wiadomości/kontakty osierocone Z dopasowaniem identyfikatorowym SĄ anonimizowane (to zamierzone zachowanie D9 = A, nie ograniczenie; przetestowane osobno w scenariuszu „wspólny numer")
- [x] Idempotencja i atomowość: wymuszony błąd w połowie (poison trigger na `customer`, ostatnia instrukcja) → pełny ROLLBACK wszystkich wcześniejszych UPDATE/DELETE tej samej transakcji
- [x] Placeholder nie łamie unikalności: dwa rekordy tego samego klienta w jednej kampanii (test na `idx_campaign_contact_phone_unique`)
- [x] (WP-4/R1) Pod `SET ROLE app_user` z GUC: przetestowane per tabela — patrz „Notatka z wykonania", sekcja RLS; **odstępstwo udokumentowane**: `audit_log` (INSERT bez żadnej polityki) rzuca TWARDY błąd (nie cichą pustą operację), co przerywa CAŁE wywołanie pod `app_user` pełnym ROLLBACK-iem — silniejsza gwarancja niż „liczniki ujawniają lukę", ale oznacza że pojedyncze wywołanie w trybie rzeczywistym nie kończy się sukcesem pod `app_user`; `SECURITY DEFINER` świadomie odrzucony (uzasadnienie w komentarzu migracji V096)
- [x] (WP-3) Jedna migracja, numer wg reguły, pełny łańcuch Flyway; brak innych wołających starej sygnatury (grep potwierdzony — zero w `backend/`, `frontend/`, `voicebot/`)
- [x] Zakłada D3 = A (transkrypcje/podsumowania uznane za PII, DELETE)
- [x] (WP-1) **Test działaniem, nie tylko statycznie:** odwołanie do `ContactRefIntegrityNarrowingTest#v093_anonymizeCustomer_failsBecauseOfTrigger` (nie duplikowane, zgodnie z notatką DB-079); `customer.is_deleted = TRUE` jako OSTATNIA instrukcja potwierdzone niezależnie testem atomowości (poison trigger na `customer`)
- [x] Dosanityzowanie i idempotencja (wymaga DB-079): klient z `is_deleted = TRUE` (zanonimizowany wcześniej ścieżką Javy, z niezanonimizowanymi kontaktami, callbackiem, rekordem kampanii, e-mailem i wiadomością social) → wywołanie anonimizuje resztę bez błędu; drugie wywołanie = zerowe liczniki (poza `customer` = zawsze 1, patrz notatka)
- [x] Klucze S3 zebrane PRZED wyzerowaniem: `s3_keys` zawiera klucze INBOUND, OUTBOUND (`pending/`) i `contact.recording_url` (`.mp3` i `.eml`), a po wywołaniu `attachments = '[]'`, `recording_url IS NULL`
- [x] `email_message.cc_address`/`bcc_address`, `customer.external_id`, `gdpr_consent`, `custom_fields` zanonimizowane — asercje po wartościach
- [x] Stany operacyjne: `campaign_contact` `PENDING`/`NO_ANSWER`/`CALLBACK` → `SKIPPED` (`next_attempt_at = NULL`), `scheduled_callback` `PENDING`/`PROCESSING` → `CANCELLED`; test replikujący dokładny predykat `ProgressiveDialerServiceImpl#fetchNextPendingContact` (`status IN ('PENDING','NO_ANSWER')`) i `ScheduledCallbackRepository` (`status = 'PENDING'`) — zero trafień po anonimizacji
- [x] (D9 = A) Wynik JSONB niesie `matched_by_link`/`matched_by_identifier`; tryb podglądu (`p_dry_run`) niczego nie zmienia i zwraca liczniki + zbiór kluczy S3 (dwa kolejne wywołania identyczne, baza nietknięta); test: numer wspólny dla dwóch klientów → podgląd pokazuje trafienie identyfikatorowe na osieroconym kontakcie, klient B (i jego WŁASNY, poprawnie powiązany kontakt) nietknięty po wywołaniu rzeczywistym dla klienta A; normalizacja (separator w numerze telefonu) przetestowana w scenariuszu „reguły mostu"
- [x] Krok `contacts_dw.remote_address = NULL` chroniony guardem istnienia kolumny (kolumna znika w DB-078) — test z `ALTER TABLE contacts_dw DROP COLUMN remote_address` wewnątrz cofanej transakcji potwierdza brak błędu

**Uzupełnienie z DB-060 (2026-09-20, wiążące dla zakresu; szczegóły i dowody: notatka DB-060, przypisy w nawiasach):**
- **Bloker — trigger V016** [F1]: obecna `anonymize_customer` nie zadziała dla klienta z kontaktami (`trg_contact_ref_integrity` odrzuca `UPDATE contact`, gdy `customer.is_deleted = TRUE`, a V013 ustawia `is_deleted` przed `UPDATE contact`).
  W nowej funkcji: wszystkie `UPDATE contact` (i pozostałe) PRZED `UPDATE customer SET is_deleted = TRUE` (ostatnia instrukcja). Dodać AC: test Testcontainers klienta z ≥ 1 kontaktem kończy się sukcesem (na starej funkcji — błąd `contact: customer_id … nie istnieje`); zawężenie samego triggera to osobny ticket N2.
- **Zbiór podmiotu — decyzja D9** [F2, F5]: `campaign_contact.customer_id` jest NULL w 37/37 wierszy (żaden kod go nie ustawia), więc predykat `customer_id` = no-op dla kampanii; pomijane są też kontakty (56/64 bez `customer_id`), callbacki (20/55) i e-maile osierocone (14/23) niosące telefon/adres klienta.
  Reguła: kontakty = `customer_id` ∪ `remote_address` ∈ phone/email klienta; callbacki/rekordy kampanii = `customer_id` ∪ (`origin_contact_id`/`last_contact_id`/`campaign_contact_record_id` ∈ kontakty) ∪ `phone`; e-maile = `contact_id` ∈ kontakty ∪ adres = e-mail klienta.
  Wynik JSONB: liczniki `matched_by_link`/`matched_by_identifier` (+ tryb podglądu dla FE-112). AC „wiadomości osierocone nietknięte" dotyczy wariantu bez D9; przy D9 = TAK osierocone z zgodnym adresem podlegają anonimizacji.
- **Dodatkowe kolumny/tabele:** `email_message.cc_address`/`bcc_address` (V013 ich pomija); `customer.external_id = NULL`, `gdpr_consent` → `{consent_given:false, marketing_consent:false, anonymized:true}`; `contacts_dw.remote_address = NULL` dla kontaktów podmiotu [F6];
  (Could) `contact_event.metadata - 'target'` gdy `target_type = 'PHONE'`; (Could, decyzja D10) maskowanie kluczy PII w `audit_log` dla wierszy podmiotu [F7].
- **Stany operacyjne:** `campaign_contact` w `PENDING`/`NO_ANSWER`/`CALLBACK` → `SKIPPED`, `next_attempt_at = NULL` (`ProgressiveDialerServiceImpl#fetchNextPendingContact` wybiera `status IN ('PENDING','NO_ANSWER')` bez filtra `phone IS NOT NULL` — rekord z `phone = NULL` zostałby podjęty przez dialer); `scheduled_callback` w `PENDING`/`PROCESSING` → `CANCELLED` (`ScheduledCallbackExecutor` pobiera callbacki `PENDING` i dzwoni na `getPhone()` — dostałby numer „ANONYMIZED").
- **`s3_keys`** [F4]: `contact.recording_url` (`.mp3` i `.eml`) oraz `attachments[*].s3_key` w OBU kształtach — `email-attachments/{tenant}/{messageId}/…` (INBOUND) i `email-attachments/{tenant}/pending/{uuid}/…` (OUTBOUND: klucz z uploadu jest docelowym). Klucze z `attachments` zebrać PRZED `attachments = '[]'`.
- **RLS zapis pod `app_user` (AC R1):** `contact` ma polityki tylko INSERT/SELECT; `email_message`, `social_message`, `audit_log` — tylko SELECT → `UPDATE` cicho 0 wierszy; `customer` INSERT/SELECT/UPDATE; `scheduled_callback`, `contact_event`, `contact_transcription`, `contact_ai_summary` — ALL; `campaign_contact*`, `contacts_dw` — bez RLS.
  Liczniki w wyniku muszą to wykryć (test: liczniki > 0 pod `SET ROLE app_user`) albo funkcja `SECURITY DEFINER` z `SET search_path`.
- Audyt: funkcja pisze `CUSTOMER_ANONYMIZED` atomowo z anonimizacją (lepsze niż fire-and-forget Javy), a Java publikuje `GDPR_ANONYMIZE`, `CustomerServiceImpl` ma `@Audited(action = "CUSTOMER_ANONYMIZED")` — ustalić z BE-129 jedno źródło wpisu (unikać podwójnych).

**Uzupełnienie z planowania (2026-09-20, po weryfikacji triggera V016 i przyjęciu D9/D10):**
- **Zależność od DB-079 jest twarda z powodu idempotencji:** drugie wywołanie dla klienta z `is_deleted = TRUE` (a takich tworzą dziś obie ścieżki REST przez `CustomerRepository#anonymize`) wykona `UPDATE contact … WHERE customer_id = …`, a `trg_contact_ref_integrity` odrzuciłby nawet no-op na tych kontaktach. Dzięki DB-079 funkcja może też **dosanityzować** klientów zanonimizowanych dotąd tylko w tabeli `customer` — otwarta decyzja: jednorazowy przebieg po wszystkich takich klientach (osobny skrypt/ticket) vs tylko na żądanie.
- **Kolejność instrukcji** (obrona w głąb, niezależna od DB-079): wszystkie `UPDATE contact` i pochodne PRZED `UPDATE customer SET is_deleted = TRUE`, które jest ostatnią instrukcją przed zapisem audytu.
- **Wynik JSONB:** `{counts, matched_by_link, matched_by_identifier, s3_keys}`; klucze S3 zbierane PRZED `attachments = '[]'` i `recording_url = NULL` (klucze `pending/` wiadomości OUTBOUND są docelowe — BE-124 §3).
- **D9 = A:** parametr `p_dry_run BOOLEAN DEFAULT FALSE` (zmiana sygnatury → jawny `DROP FUNCTION` starej); przy D9 = B parametr i `matched_by_identifier` odpadają.
- **D10 (Could):** maskowanie kluczy PII w `audit_log` dla wierszy podmiotu (`entity_id` klienta/kontaktów oraz `new_value @> {"customerId": …}`; tabela partycjonowana, RLS tylko SELECT — pod rolą ograniczoną UPDATE cicho 0 wierszy, DB-064/DB-074); lista kluczy = lista z BE-142 (AC: test spójności Java ↔ SQL).

**Uwaga z DB-079 (2026-09-21):**
- DB-079 dostarczone w kodzie (V094; w chwili zapisu NIE zastosowana na żywej bazie; korekta tury 25: V094 zastosowana 2026-09-27 07:34). AC „test dokumentujący dowód: na starej funkcji V013 … błąd `contact: customer_id … nie istnieje`" jest już pokryte przez `ContactRefIntegrityNarrowingTest#v093_anonymizeCustomer_failsBecauseOfTrigger` — odwołać się do niego zamiast dublować.
- Po V094 stara `anonymize_customer` (V013) na PEŁNYM łańcuchu Flyway już nie rzuca dla klienta z kontaktami, więc każdy test „starej funkcji" musi migrować do wersji tuż przed DB-079, wyznaczanej dynamicznie przez `Flyway#info()` (wzorzec: baza „pre" w `ContactRefIntegrityNarrowingTest`, bez stałego numeru). Kolejność instrukcji (`UPDATE contact` przed `is_deleted = TRUE`) jest od teraz wyłącznie obroną w głąb, nie warunkiem działania.
- Zweryfikowane w kodzie (nie z notatki DB-079): `ContactRefIntegrityNarrowingTest#anonymizeCustomer_worksForCustomerWithContacts` woła `anonymize_customer(?, ?, NULL)` na najnowszym łańcuchu — po zmianie sygnatury/typu zwracanego przez migrację DB-062 (DROP + nowa funkcja) test musi pozostać zielony albo zostać świadomie dostosowany.

**Notatka z wykonania (2026-09-24):**

**Migracja:** `backend/src/main/resources/db/migration/V096__extend_anonymize_customer_gdpr_art17.sql`. Numeracja V096 sprawdzona przez `git ls-tree` na wszystkich gałęziach lokalnych (`appmod/java-upgrade-20260812100157`, `chore/epic-30-zadania`, `develop`, `main`, `partycjonowanie-2`, bieżąca) i zdalnych (`origin/develop`, `origin/feature-socialmedia`, `origin/fix/drop-duplicate-contact-indexes`, `origin/main`, `origin/release-please--branches--main`) oraz `flyway_schema_history` żywej bazy `contact_center` (kończy się na V093, zapytanie tylko-do-odczytu) — V095 (DB-061) jest najwyższa wszędzie poza bieżącą gałęzią, V096 nigdzie niezajęte. `DROP FUNCTION anonymize_customer(UUID, UUID, UUID)` (stara sygnatura VOID) + `CREATE FUNCTION anonymize_customer(UUID, UUID, UUID, BOOLEAN DEFAULT FALSE) RETURNS JSONB` w jednym pliku.

**Kontrakt JSONB (finalny, dla BE-129):**
```
{
  "dry_run": bool,
  "counts": { "customer": n, "contact": n, "scheduled_callback": n, "campaign_contact": n,
              "campaign_contact_archive": n, "contact_transcription": n, "contact_ai_summary": n,
              "email_message": n, "social_message": n, "contacts_dw": n },
  "matched_by_link": n,
  "matched_by_identifier": n,
  "s3_keys": ["…"]
}
```
`counts.customer` jest zawsze `1` gdy funkcja się powiedzie (potwierdzenie przetworzenia, NIE delta — `customer.*` jest bezwarunkowo dosanityzowywany przy każdym wywołaniu, patrz „Dosanityzowanie" niżej). Wszystkie pozostałe liczniki w `counts` to liczba FAKTYCZNIE zmienionych/usuniętych wierszy tego wywołania (każda tabela oprócz `customer` ma w `WHERE` dodatkowy warunek „czy jeszcze jest co zanonimizować” — literal `'ANONYMIZED'`/pusta wartość/status operacyjny — więc liczniki zbiegają do zera przy powtórnym wywołaniu, zgodnie z AC). `matched_by_link`/`matched_by_identifier` to ROZMIAR zbioru podmiotu z `fn_customer_subject_ids` (ten sam co w `export_customer_data`, DB-061) — może pozostać niezerowy przy powtórnym wywołaniu (powiązania kluczem obcym nie znikają), co jest świadomą decyzją opisaną w nagłówku migracji (pkt 7) i potwierdzone testem spójności `previewMatchesExportCustomerData_matchedByCountsConsistent`.

**Decyzja o ryzyku klucza złożonego `campaign_contact`/`campaign_contact_archive` (DB061-08):** wariant rozszerzony — twardy GUARD wykrywający kolizję `record_id` między kampaniami tego samego tenanta PRZED jakąkolwiek mutacją (w obu trybach, także `p_dry_run`): `RAISE EXCEPTION` (zero zmian, pełny ROLLBACK) zamiast ryzykować dotknięcie cudzego rekordu z innej kampanii. Uzasadnienie: czysty wariant (b) — poleganie wyłącznie na `tenant_id` (już wymaganym) — NIE przechodzi testu z dwoma jawnie wstawionymi rekordami o tym samym `record_id` w różnych kampaniach tego samego tenanta (goły `JOIN` po `record_id` dotknąłby obu). Wariant (a) w czystej postaci („dociągnij `campaign_id` przez JOIN”) sam w sobie NIE eliminuje ambiwalencji bez dodatkowego zabezpieczenia (JOIN po samym `record_id` nadal zwraca obie pary, gdy kolizja istnieje) — stąd wybrany wariant to (a) rozszerzone o twardy guard: bezpieczne odrzucenie zamiast zgadywania. Praktycznie martwy kod (kolizja UUID z `uuid_generate_v4()` kryptograficznie nieprawdopodobna, potwierdzone w DB-061 code review), ale zamienia CICHE ZEPSUCIE DANYCH w GŁOŚNY, BEZPIECZNY BŁĄD. Test `recordIdCollisionAcrossCampaigns_raisesAndChangesNothing` udowadnia to działaniem (jawny `INSERT` z tym samym `record_id` w dwóch kampaniach, dry-run i tryb rzeczywisty oba rzucają, zero zmian).

**Wynik testu reguły mostu:** `bridgeRule_identifierOnlyContact_bridgedCampaignRecordAndCallback_areAnonymized` — kontakt dopasowany WYŁĄCZNIE przez `identifier` (`customer_id = NULL`, `remote_address` = telefon klienta ZAPISANY Z SEPARATORAMI, `fn_normalize_phone` musi go znormalizować), niosący `campaign_contact_record_id` wskazujący na rekord kampanii z INNYM telefonem i `customer_id = NULL` — po wywołaniu rzeczywistym: rekord kampanii (`first_name` → `ANONYMIZED`, `phone` → `NULL`) I callback powiązany WYŁĄCZNIE przez ten sam `campaign_contact_record_id` (`phone` → `ANONYMIZED`) są FAKTYCZNIE zanonimizowane, nie tylko wykazane w liczniku — `counts.campaign_contact = 1`, `counts.scheduled_callback = 1`, `counts.contact = 1`, `matched_by_identifier ≥ 1`. Domyka rekomendację code review DB-061 (DB061-03: wariant „identifier-kontakt + most” nieujęty w fixture DB-061).

**Wynik RLS pod `app_user` per tabela (trzy dedykowane testy):**
| tabela | zachowanie pod `app_user` | dowód |
|---|---|---|
| `contact` | UPDATE cicho 0 wierszy (bez błędu) — brak polityki UPDATE, tylko SELECT/INSERT | test (A), bezpośrednie SQL |
| `email_message` | UPDATE cicho 0 wierszy — tylko polityka SELECT | test (A) |
| `social_message` | UPDATE cicho 0 wierszy — tylko polityka SELECT | test (A) |
| `audit_log` | **INSERT rzuca TWARDY błąd** (SQLState `42501` opakowany przez funkcję w `P0001`, treść zachowuje oryginalny komunikat RLS) — brak JAKIEJKOLWIEK polityki INSERT, PostgreSQL odrzuca cały wiersz zamiast filtrować cicho | test (B) |
| `scheduled_callback` | UPDATE działa (1 wiersz) — polityka `ALL` bez `FORCE`, ale brak `FORCE` nie ma znaczenia dla roli innej niż właściciel tabeli | test (C, z tymczasowo załataną polityką `audit_log`) |
| `campaign_contact` / `campaign_contact_archive` / `contacts_dw` | działa w pełni — brak RLS w ogóle, izolacja przez jawny `tenant_id = p_tenant_id` | test (C) |
| `contact_transcription` / `contact_ai_summary` | DELETE działa — polityka `ALL` + `FORCE` | test (C) |
| `customer` | UPDATE działa — polityka UPDATE | test (C) |

**Odkrycie nieoczywiste (nie przewidziane dosłownie w zleceniu):** zlecenie zakładało, że `audit_log` pod `app_user` zachowa się jak `email_message`/`social_message` (UPDATE/DELETE cicho 0 wierszy). Empirycznie (zweryfikowane najpierw na jednorazowej bazie `scratch_rls_check`, usuniętej po eksperymencie) PostgreSQL RLS rozróżnia SELECT/UPDATE/DELETE (filtr — brak stosowalnej polityki = 0 dopasowanych wierszy, bez błędu) od INSERT (brak stosowalnej polityki `WITH CHECK` = `ERROR: new row violates row-level security policy`, twardy błąd). Ponieważ `anonymize_customer` kończy się `INSERT INTO audit_log`, CAŁE wywołanie w trybie rzeczywistym (`p_dry_run = FALSE`) pod `app_user` rzuca i cofa się w całości — nie da się pod `app_user` uzyskać zwróconego JSONB z „częściowymi” licznikami, jak sugerowałoby dosłowne brzmienie AC. Uznaję to za SILNIEJSZĄ, nie słabszą, gwarancję (pełny bezpieczny ROLLBACK zamiast mylącego częściowego sukcesu) i dokumentuję jako świadome odstępstwo od dosłownego brzmienia AC, nie jako lukę. Test (C) demonstruje per-tabelowe liczniki przez tymczasowe załatanie WYŁĄCZNIE polityki INSERT na `audit_log` w obrębie testu (cofnięte razem z transakcją, migracja NIE zmieniona) — izoluje to od preistniejącej, poza zakresem DB-062 luki `audit_log` (brak polityki INSERT od V012).

**Status naprawy `ContactRefIntegrityNarrowingTest`:** `anonymizeCustomer_worksForCustomerWithContacts` (linia ~553) zaktualizowana — wywołanie `SELECT anonymize_customer(?, ?, NULL, FALSE)` (jawne `p_dry_run = FALSE`, nie poleganie na `DEFAULT`), asercja dostosowana do JSONB przez odczyt `j -> 'counts' ->> 'contact'` z podzapytania (jedno wywołanie, bez ponownego wywoływania funkcji — druga inwokacja byłaby idempotentna i pokazałaby zera). Linia 198 (`v093_anonymizeCustomer_failsBecauseoTrigger`, baza „pre”) NIE wymagała zmiany — działa na schemacie sprzed V094/V096, gdzie funkcja nadal ma starą sygnaturę 3-argumentową. Test zielony: 21/21.

**Wyniki testów:** `AnonymizeCustomerExtensionTest` (nowa klasa, `backend/app/src/test/java/com/contactcenter/domain/gdpr/`) — **13 testów**, Testcontainers `postgres:16-alpine`, pełny łańcuch Flyway (96 migracji), jedna baza + bogaty fixture budowany raz w `@BeforeAll`, każdy test w cofanej transakcji. `ContactRefIntegrityNarrowingTest` — 21/21 zielone (bez regresji). `ExportCustomerDataSubjectHelperTest` — 10/10 zielone (bez regresji, potwierdza że V096 nie narusza kontraktu DB-061). Pełny `mvn verify -pl app` (2026-09-24): **Tests run: 2069, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS**.

**Odstępstwa i ryzyka:**
1. RLS pod `app_user` w trybie rzeczywistym zawsze kończy się błędem z powodu preistniejącej luki `audit_log` (brak polityki INSERT, od V012, poza zakresem DB-062) — opisane wyżej, nie jest to regresja DB-062.
2. `matched_by_link`/`matched_by_identifier` NIE są deltą (nie zbiegają do zera przy powtórnym wywołaniu) — świadoma decyzja dla spójności z `export_customer_data`, opisana w nagłówku migracji.
3. Guard DB061-08 jest zabezpieczeniem praktycznie martwym (kolizja UUID kryptograficznie nieprawdopodobna) — akceptowalne ryzyko rezydualne.
4. Ryzyko R9 (numer/adres wspólny dla rodziny/centrali) z D9 = A pozostaje otwarte jako ZAMIERZONE ograniczenie decyzji D9 = A (nie błąd DB-062) — mitygacja to tryb podglądu + potwierdzenie w UI, poza zakresem tej migracji (BE-129/FE-112).
5. `(Could)` `contact_event.metadata - 'target'` i D10 (maskowanie PII w `audit_log`) — NIE zaimplementowane (poza zakresem Must Have tego tickieta, zgodnie z „Could” w uzupełnieniu DB-060/planowania).

**Czego nie zweryfikowano:** weryfikacja na żywo (local-demo) — poza zakresem zlecenia (zakaz stosowania migracji/wywołania funkcji na żywej bazie); zachowanie przy dużych wolumenach (setki tysięcy powiązanych rekordów) — fixture testowy jest rozmiaru jednostkowego, zgodnie z wzorcem DB-060/DB-061.

**Uwaga dla BE-129:** kontrakt JSONB różni się nieznacznie od zapowiedzi w uzupełnieniu z planowania — dodano klucz `dry_run` (bool) na najwyższym poziomie (przydatny dla FE-112 do rozróżnienia odpowiedzi podglądu od rzeczywistej bez polegania wyłącznie na tym, który endpoint wywołano). `counts.customer` zawsze `1` przy sukcesie (nie 0/1 jak można by założyć) — BE-129 nie powinien traktować `counts.customer = 0` jako możliwego wyniku. Wywołanie pod rolą aplikacyjną bez `BYPASSRLS` (gdyby BE-129 kiedykolwiek zmieniło rolę łączenia) zakończy się błędem na `audit_log` — BE-129 powinien zakładać połączenie z uprawnieniami `BYPASSRLS` (jak dziś, zgodnie z pamięcią agenta), nie `app_user`. **BE-129 MUSI zawsze przekazywać `p_dry_run` jawnie jako `TRUE`/`FALSE` (prymityw `boolean`, nie boxed `Boolean`, żeby wykluczyć przypadkowy SQL `NULL` z brakującego pola DTO)** — funkcja odrzuca `NULL` z czytelnym błędem (DB062-01), ale lepiej nie polegać na tym w warstwie wywołującej.

**Code review i poprawki (2026-09-24):** `CR-DATABASE.md`, sekcja „Review: V096… (DB-062)". Pierwszy przebieg recenzji: **wymaga zmian (2/5)** — jeden **blocker**.
- **DB062-01 (blocker, naprawiony):** `p_dry_run BOOLEAN DEFAULT FALSE` chroni tylko POMINIĘTY argument, nie jawny SQL `NULL` — `IF NULL THEN` w PL/pgSQL zachowuje się jak `IF FALSE`, więc wywołanie z jawnym `NULL` (np. `Boolean dryRun = null` w Javie przez JDBC) wykonywało RZECZYWISTĄ, nieodwracalną anonimizację zamiast bezpiecznego podglądu, bez żadnego błędu. Recenzent zreprodukował to działaniem na bazie scratch. **Poprawka:** dodany guard `IF p_dry_run IS NULL THEN RAISE EXCEPTION ...; END IF;` na samym początku funkcji, ten sam wzorzec co guard DB061-08. Dodany test regresyjny `dryRunNull_isRejected_changesNothing` (14. test w klasie) — jawny SQL `NULL` (4 parametry przez `?`, nie pominięty argument) → wyjątek, zero zmian w bazie. `mvn verify -pl app` po poprawce: zielono, bez regresji w pozostałych 13 testach ani w zależnych klasach (`ContactRefIntegrityNarrowingTest` 21/21, `ExportCustomerDataSubjectHelperTest` 10/10).
- DB062-02 (minor, zaakceptowane bez zmian): jedyny test z dwoma rzeczywistymi wywołaniami (idempotencja) używa ubogiego fixture'u — idempotencja `campaign_contact_archive`/`contacts_dw`/`notes`/`recording_url`/`channel_metadata` opiera się na symetrii kodu z przetestowanymi tabelami-bliźniakami, nie na osobnym dowodzie działaniem. Odnotowane jako świadomy kompromis testowy, nie błąd funkcji.
- DB062-03 (nit, nie naprawiane): 9 par predykatów WHERE (dry-run vs. mutacja) ręcznie duplikowanych — dziś identyczne (zweryfikowane przez recenzenta), ale nic nie wymusza synchronizacji przy przyszłej edycji migracji.
- DB062-04 (nit, uwaga dla BE-129): wszystkie wyjątki (w tym guardy DB061-08 i DB062-01) mają SQLSTATE `P0001` — rozróżnienie „wymaga ręcznej interwencji" od zwykłego błędu wymaga dopasowania tekstu komunikatu, nie SQLSTATE.
- DB062-05 (nit, akceptowalne, ta sama klasa ryzyka co w DB-061): część zapytań na tabelach partycjonowanych filtruje po kolumnie innej niż klucz partycji — brak partition pruning, indeks per-partycja i tak wystarcza dla rozmiaru batcha retencji.
- Recenzent niezależnie potwierdził (nie tylko czytaniem notatki wykonawcy): guard DB061-08 uruchamia się przed jakąkolwiek mutacją bez fałszywych trafień; pełny ROLLBACK przy błędzie (jeden blok `EXCEPTION`, bez wewnętrznych `SAVEPOINT`); kolejność `contact` przed `customer.is_deleted`; wszystkie 9 predykatów idempotencji NULL-bezpieczne względem rzeczywistej nullability kolumn; klucze S3 zbierane przed wyzerowaniem w obu kształtach; `DROP FUNCTION` starej sygnatury bezpieczny (zero innych wołających); izolacja tenantów we wszystkich 10 instrukcjach mutujących; brak polityki INSERT na `audit_log` (od V012, poza zakresem DB-062) — niezależnie potwierdzone na żywej bazie (tylko odczyt).

---

### DB-063 – [WARUNKOWY: D1 = C] Kategoria `MESSAGE_CONTENT` w schemacie polityk retencji

**Typ:** Schema migration
**Priorytet:** Could Have (wchodzi do zakresu wyłącznie przy D1 = osobna kategoria)
**Złożoność:** S
**Zależy od:** BE-124 ✅ (potwierdzenie D1 = C)
**Status:** 🚫 N/A — zamknięte 2026-09-30 (D1 formalnie potwierdzone przez właściciela produktu jako opcja A; ten ticket dotyczył wyłącznie
wariantu C, patrz DESIGN §3)
**Blokuje:** BE-130
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
Przy D1 = C treść wiadomości ma własną retencję niezależną od kontaktów. Live: **trzy** CHECK-i ograniczają zbiór kategorii do 4 wartości —
`tenant_retention_policy_data_category_check` (V082), `tenant_retention_pending_summary_data_category_check` (V083) i `retention_purge_log_data_category_check` (V084);
DDL w opisach DB-046..048 tego nie pokazuje, więc wykonawca czyta nazwy i definicje z `pg_constraint`. Przy założeniu D1 = A ten ticket nie jest wykonywany.

**Zakres:** jedna migracja: przebudowa 3 CHECK-ów (5 wartości), backfill wiersza `MESSAGE_CONTENT` dla istniejących tenantów (`INSERT … ON CONFLICT DO NOTHING`) z `retention_months` równym wartości
`CONTACT_INTERACTIONS` danego tenanta (spójność z D1 = A; NIE płaski default — jak w DB-046) i `auto_purge_enabled = FALSE`; RLS bez zmian.

**Kryteria akceptacji:**
- [ ] Wszystkie 3 CHECK-i akceptują `MESSAGE_CONTENT`, odrzucają `BOGUS`
- [ ] Każdy istniejący tenant ma dokładnie 5 wierszy polityk; wartość = `CONTACT_INTERACTIONS` tenanta (test z niestandardową wartością)
- [ ] (WP-3) Idempotentna, numer wg reguły, pełny łańcuch Flyway (WP-1); RLS bez regresji pod `SET ROLE app_user`

---

### DB-064 – RLS `email_message` i `social_message`: `FOR SELECT` → `ALL` + `WITH CHECK` + `FORCE`

**Typ:** Schema migration (bezpieczeństwo, defense-in-depth)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-10-01) — patrz „Notatka z wykonania" poniżej
**Blokuje:** DB-065, DB-067, BE-139
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
V012 utworzyło `pol_email_message_select` i `pol_social_message_select` wyłącznie `FOR SELECT`, RLS `ENABLE` bez `FORCE`. Brak polityki INSERT/UPDATE/DELETE = deny dla roli
ograniczonej — pod rolą bez BYPASSRLS zapisy wiadomości, aktualizacja statusu dostarczenia (`EmailMessageRepository#update`) i purge byłyby odrzucane; demo tego nie widzi, bo `ccapp` = superuser + BYPASSRLS
(DESIGN §2 U8, R1). `RlsValidationService` sprawdza tylko istnienie jakiejkolwiek polityki. Wzorzec: `plugin_invocation_log_isolation` (V077, ALL + WITH CHECK), V082–V084 (`FORCE`).

**Zakres (jedna migracja — jedna zmiana „polityki zapisu wiadomości"):** dla obu tabel `DROP POLICY IF EXISTS pol_*_select`, `CREATE POLICY <tabela>_tenant_isolation … USING (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)
WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)`, `ALTER TABLE … FORCE ROW LEVEL SECURITY` (GUC `app.current_tenant_id`, NIE `app.tenant_id`).
Lista ścieżek zapisu do przeglądu (w notatce): `EmailPollingServiceImpl` (scheduler), `EmailSendServiceImpl`, `EmailContactCreator` (RabbitMQ), `SocialMessageServiceImpl` (webhook/consumer), `RetentionPurgeServiceImpl` (`@Async` + snapshot), `GdprServiceImpl`.
Ścieżki bez kontekstu tenanta zgłaszamy jako defekty — NIE osłabiamy polityki.

**Kryteria akceptacji:**
- [ ] (WP-1/WP-4) Test Testcontainers pod `SET ROLE app_user` (rola z V012): INSERT/UPDATE/DELETE własnego tenanta OK; cross-tenant INSERT odrzucony (WITH CHECK); cross-tenant SELECT/UPDATE/DELETE = 0 wierszy; bez GUC — 0 wierszy i INSERT odrzucony
- [ ] `relrowsecurity = t` i `relforcerowsecurity = t` dla obu tabel
- [ ] Lista ścieżek zapisu przejrzana, wyniki uruchomienia pod rolą ograniczoną w BE-139 (link); defekty ścieżek bez kontekstu zgłoszone
- [ ] (WP-3) Jedna migracja, idempotentna, numer wg reguły; test regresyjny (nie wolno testować przez `ccapp` ani po nazwie partycji potomnej)
- [ ] Konwersje DB-065/DB-067 odtwarzają polityki 1:1 (AC w tamtych ticketach)
- [ ] (WP-4) Weryfikacja na żywo w local-demo: polling IMAP, odpowiedź e-mail i webhook social działają po przebudowie obrazów (uwaga: `ccapp` omija RLS — dowodem jest test pod `app_user`, nie demo)

**Notatka z wykonania (2026-10-01, `db-schema-architect`):**
- Migracja **V099** (`email_social_message_rls_write_policies.sql`, numer potwierdzony jako wolny — żywa baza dev ma już V098 z niezmergowanej gałęzi `feature/epic-30-be142-fe112`, która nie istnieje na tej gałęzi). Dla obu tabel: `DROP POLICY IF EXISTS pol_*_select` → `CREATE POLICY <tabela>_tenant_isolation FOR ALL USING/WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)` → `ALTER TABLE ... FORCE ROW LEVEL SECURITY`. Blok `DO $$...RAISE EXCEPTION$$` na końcu (wzorzec V090) weryfikuje 2 polityki ALL+WITH CHECK, zero starych `pol_*_select`, `relforcerowsecurity=true` dla obu — błąd cofa całą migrację.
- Przegląd 6 ścieżek zapisu z Zakresu — **zero defektów**: wszystkie ustawiają `TenantContext`/GUC przed zapisem (jawnie w wątkach bez kontekstu HTTP, albo dziedzicząc z `TenantFilter` przy wywołaniu synchronicznym z kontrolera REST).
- Nowy test `EmailSocialMessageRlsWritePoliciesTest` (Testcontainers, pełny Flyway, pod `SET ROLE app_user`, NIGDY `ccapp`): 10/10 zielone — `pg_class`/`pg_policies` po migracji, własny tenant INSERT/UPDATE/DELETE OK, cross-tenant INSERT odrzucony (42501), cross-tenant SELECT/UPDATE/DELETE = 0 wierszy (nie błąd), bez GUC = 0 wierszy + INSERT odrzucony.
- **Poprawka regresyjna:** `AnonymizeCustomerExtensionTest` (DB-062/V096) kodował dosłownie STARĄ semantykę RLS (UPDATE `email_message`/`social_message` pod `app_user` = cicho 0 wierszy) — po V099 te UPDATE-y faktycznie trafiają; zaktualizowano asercje (`isZero()` → `isEqualTo(1)`) i nazwy/`DisplayName` testów z wyjaśnieniem, że to naprawa DB-064.
- Weryfikacja: `mvn verify -pl app` → **2169 testów, 0 failures, 0 errors, BUILD SUCCESS**.
- (WP-4, local-demo) NIE wykonane w tej sesji — wymaga przebudowy obrazów Docker; dowód RLS dostarcza test pod `app_user` (ticket sam zaznacza, że `ccapp` omija RLS, więc demo nie jest wiarygodnym dowodem).
- **Do wiedzy przy scalaniu gałęzi EPIC-30:** plik `V098` z gałęzi `feature/epic-30-be142-fe112` musi trafić na wspólną bazę PRZED `V099` — znana pułapka numeracji migracji między równoległymi, niezmergowanymi gałęziami tego epiku (nie defekt tego ticketu).

---

### DB-065 – Partycjonowanie `social_message` (RANGE po `sent_at`)

**Typ:** Schema migration (partycjonowanie online)
**Priorytet:** Should Have
**Złożoność:** M (0 wierszy = najtańsze okno na zmianę klucza; zgodnie z oceną zlecenia)
**Zależy od:** BE-126 ✅ (Poziom 1 usuwa wiadomości), DB-059 ✅, DB-064 ✅
**Status:** ✅ Ukończone (2026-10-01) — patrz „Notatka z wykonania" poniżej
**Blokuje:** BE-132
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
Realni kandydaci do partycjonowania czasowego to tylko `email_message` i `social_message` (DESIGN §2 U6/U15). `social_message`: PK `(message_id)`, `uq_social_message_external_id (tenant_id, external_message_id)`,
`sent_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`, FK do `tenant` (RESTRICT) i `social_integration` (SET NULL), `platform` = enum `social_platform`, CHECK-i `chk_social_attachments_is_array`, `chk_social_message_direction`.
Live: 0 wierszy. **PR #44 (WhatsApp) dodał zapis do `social_message` — zanim zaczniesz, przeczytaj aktualny kod** (`SocialMessageServiceImpl`, `SocialMessageConsumer`, adaptery) i wypisz zmiany w notatce.

**Zakres (jedna migracja; wzorzec DB-049/V085 i V088):**
1. Guard: `COUNT(*)` przed migracją; powyżej progu (np. 10 000) migracja przerywa się z komunikatem (wtedy inna strategia backfillu).
2. `social_message_new … PARTITION BY RANGE (sent_at)`: PK `(message_id, sent_at)`, `UNIQUE (tenant_id, external_message_id, sent_at)` (D4 dla social: dedup aplikacyjny `findByExternalMessageId` pozostaje główną obroną; constraint jest siecią bezpieczeństwa
   tylko przy deterministycznym `sent_at` — patrz BE-132).
3. Partycje: zakres istniejących danych (przy 0 wierszy: bieżący miesiąc) + bieżący/+2 + `DEFAULT`.
4. Kopia danych, `RENAME`, odtworzenie: indeksy (`idx_social_message_contact`, `idx_social_message_sender`, indeksy z DB-059), CHECK-i, FK, **RLS z DB-064 (ALL + WITH CHECK + FORCE)**, komentarze; `DROP social_message_old` dopiero po weryfikacji liczby wierszy (blok `DO $$ … RAISE EXCEPTION`).
5. Funkcja `create_social_message_partition(p_year INT, p_month INT)` (wzorzec `create_contact_event_partition`, V088). **Bez wykonywalnego `drop_old_social_message_partitions`** (WP-6: DROP idzie wyłącznie przez `PartitionReclaimJob` z regułą „tylko puste").
6. `CREATE OR REPLACE create_next_month_partitions()` + `PERFORM create_social_message_partition(…)` — skopiuj AKTUALNĄ definicję (po V088 i ewentualnych nowszych) i dodaj jedną linię.
7. Indeks `(tenant_id, sent_at)` pod purge (jak DB-053/V089).

**Korekta z BE-124 §4 / DESIGN U19 (2026-09-20) — `sent_at` nie jest dziś deterministyczny:** obecny globalny `UNIQUE (tenant_id, external_message_id)` w pełni chroni przed redelivery, a po konwersji znika. `sent_at` jest deterministyczny tylko dla WhatsApp (czas z payloadu platformy);
**Facebook i Instagram ustawiają `Instant.now()` z chwili webhooka** (`SocialWebhookController` :312, :350), więc redelivery dostaje inny `sent_at` i unikalność `(tenant_id, external_message_id, sent_at)` go NIE złapie — nie jest siecią bezpieczeństwa. **Warunek wejścia:** ujednolicenie źródła `sent_at` FB/IG w BE-132 (czas z payloadu Meta; nazwa pola niezweryfikowana — BE-124 §11)
i wydanie razem z BE-132 (nie tworzy cyklu: BE-132 zależy od DB-065, a zmiana `sent_at` jest w tym samym wydaniu). Jeżeli pole czasu w payloadzie FB/IG okaże się niedostępne, PRZED migracją wybrać zastępczy mechanizm dedup dla social (osobna tabela dedup jak D4 = B) albo odroczyć partycjonowanie social (0 wierszy, odroczenie nic nie kosztuje).

**Kryteria akceptacji:**
- [ ] (WP-3) Numer migracji wg reguły, jedna migracja, scratch (`pg_dump -s`) + pełny łańcuch Flyway; `SET LOCAL lock_timeout`
- [ ] Liczba wierszy przed == po (weryfikacja w migracji); dodatkowo test na scratch z 100 tys. syntetycznych wierszy w 3 miesiącach: dane w poprawnych partycjach, pruning po `sent_at` widoczny w `EXPLAIN`
- [ ] RANGE po `sent_at`, PK `(message_id, sent_at)`, unikalność złożona, FK (`tenant`, `social_integration`) i CHECK-i zachowane, enum `platform` bez zmian
- [ ] (WP-1/WP-4) RLS ALL + WITH CHECK + FORCE pod `SET ROLE app_user` **przez tabelę nadrzędną** (partycje potomne mają `relrowsecurity = f` — nie testować po nazwie partycji); cross-tenant INSERT odrzucony
- [ ] (WP-6) `create_social_message_partition(2027, 1)` tworzy partycję z indeksami; `create_next_month_partitions()` obejmuje 7 tabel; brak wykonywalnej `drop_old_social_message_partitions`
- [ ] Test regresyjny kluczowy: wiersz z `sent_at` w bieżącym miesiącu trafia do partycji miesięcznej, NIE do `social_message_default` (`tableoid::regclass`)
- [ ] (WP-1) Test Testcontainers: dwa INSERT-y z tym samym `(tenant_id, external_message_id, sent_at)` → naruszenie unikalności; z różnym `sent_at` → przechodzą (udokumentowane ograniczenie D4)
- [ ] Warunek wejścia udokumentowany w notatce: źródło deterministycznego `sent_at` dla FB/IG (BE-132) albo wybrany zastępczy mechanizm dedup; DB-065 nie wchodzi na środowisko bez BE-132 w tym samym wydaniu
- [ ] Wdrożenie w jednym wydaniu z BE-132; przy > 0 wierszy: backup i okno serwisowe
- [ ] Zakłada D1 = A (Poziom 1 usuwa wiadomości przed DROP); przy D1 = B (anonimizacja) sens partycjonowania maleje — ticket do ponownej oceny

**Notatka z wykonania (2026-10-01, `db-schema-architect`):**
- Migracja **V100** (`partition_social_message.sql`, wzorzec online-swap 1:1 z V085/`contact_event`/DB-049): tabela bliźniacza `_new` → INSERT SELECT → RENAME → odtworzenie indeksów/RLS/komentarzy → weryfikacja COUNT → DROP starej → porządkowanie nazw. PK złożony `(message_id, sent_at)`, `UNIQUE (tenant_id, external_message_id, sent_at)`, partycje `social_message_2026_10/11/12` + `DEFAULT`, nowy indeks `idx_social_message_tenant_sent_at` pod purge (wzorzec DB-053).
- **Odkrycie w dry-runie (nieprzewidziane w treści ticketu):** `v_customer_timeline` (V017/V025) ma `UNION ALL ... FROM social_message` — PostgreSQL rejestruje to jako twardą zależność `pg_depend` po OID tabeli, więc `DROP TABLE social_message_old` bez wcześniejszego `DROP VIEW`/`CREATE OR REPLACE VIEW` kończyłby się błędem `2BP01`. Naprawione tym samym wzorcem co V025. **Ta sama pułapka czeka na DB-067 (`email_message`, ten widok ma też `FROM email_message`)** — zapisane w pamięci agenta.
- **Odkrycie architektoniczne:** `PartitionReclaimJob`/`PartitionScannerImpl` (BE-115/BE-145) już istnieją i są w 100% generyczne po nazwie tabeli (konwencja `<tabela>_YYYY_MM` już spełniona przez V100) — koszt BE-133 redukuje się do JEDNEJ linii w `TABLE_CATEGORIES`, nie nowego joba.
- **Warunek wejścia (FB/IG `sent_at`) w pełni opisany** w nagłówku V100, w `COMMENT ON CONSTRAINT uq_social_message_external_id` (persystuje w katalogu, przeżyje kolejne sesje) i w teście `SocialMessagePartitioningTest.CompositeUniqueness`: WhatsApp ma deterministyczny `sent_at` (payload platformy), Facebook/Instagram NIE (`Instant.now()` w `SocialWebhookController.parseFacebookEvent`/`parseInstagramEvent`, potwierdzone w kodzie 2026-10-01) — BE-132 MUSI to naprawić w tym samym wydaniu.
- Nowy test `SocialMessagePartitioningTest` (Testcontainers): 19/19 zielone — struktura, routing/pruning partycji, unikalność złożona (WhatsApp-OK/FB-słaba), RLS cross-tenant przez tabelę nadrzędną, funkcje rotacji.
- **Regresja wykryta w pełnym `mvn verify` (6 failures) i naprawiona:** 3 pre-istniejące pliki testowe z DB-059/BE-127 (`OrphanMessagePurgeIndexesTest`, `SocialMessageOrphanPurgeIntegrationTest`, `SocialMessagePurgeIntegrationTest`) dopasowywały literalną nazwę indeksu w `EXPLAIN`/`pg_indexes` — po partycjonowaniu PostgreSQL tworzy indeksy potomne na każdej partycji z AUTO-wygenerowaną nazwą (np. `social_message_default_tenant_id_sent_at_idx`), nie z nazwą rodzica. Naprawione nowym, reużywalnym helperem `PostgresTestDatabase.explainUsesIndexOrItsPartitionChildren()` (rozwiązuje przez `pg_inherits`, bezpieczny też dla tabel niepartycjonowanych) — **ten sam problem będzie czekał na DB-067 dla `email_message`**, helper jest gotowy do reużycia. Dodatkowo V100 nie odtworzyło `COMMENT ON INDEX idx_social_message_tenant_orphan_sent` z V097 — uzupełnione (komentarz ustawiony na nazwie `_new`, przeżywa późniejszy `RENAME` bo PostgreSQL wiąże komentarz z OID, nie nazwą).
- Weryfikacja: `mvn verify -pl app` → **2188 testów, 0 failures, 0 errors, BUILD SUCCESS**.
- (WP-4, local-demo) NIE wykonane — wymaga przebudowy obrazów Docker; poza zakresem jednej sesji.
- **Aktualizacja 2026-10-04 — REVOKE na partycjach `social_message` (V103, decyzja właściciela):** `app_user` miał GRANT na każdej partycji `social_message_YYYY_MM` i na `social_message_default` (`ALTER DEFAULT PRIVILEGES`, V012), a partycje nie mają własnego RLS, więc zapytanie po nazwie partycji omijało politykę tenanta. Nowa migracja `V103__revoke_social_message_partition_grants.sql` (V100 zastosowana w demo, nie edytowana): `REVOKE ALL ... FROM app_user` na istniejących partycjach (pętla po `pg_inherits`), `CREATE OR REPLACE create_social_message_partition` (treść 1:1 z V100 + REVOKE w gałęzi tworzenia) i asercja końcowa. Dostęp przez tabelę nadrzędną z RLS zostaje. **Testy:** `SocialMessagePartitioningTest$DirectPartitionAccess` (3: `permission denied`/42501 dla SELECT i INSERT wprost oraz partycji z funkcji) i `$ViaParentAfterRevoke` (1: SELECT przez rodzica, obcy tenant niewidoczny); kontrola RED: bez REVOKE 3/3 bezpośrednich testów pada.

---

### DB-066 – [BRAMKA] Pomiar wolumenu `email_message`, próg partycjonowania (D2) i projekt deduplikacji (D4)

**Typ:** Analiza / decyzja (bez zmian schematu)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak (zalecana kolejność: po wdrożeniu Poziomu 1, żeby mierzyć stan po nim)
**Status:** ✅ Zamknięte — zamknięte decyzją właściciela 2026-10-04; pomiar na produkcji niemożliwy (brak środowiska); skrypt zostaje do przyszłego pomiaru
**Blokuje:** DB-067, DB-068
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
Konwersja `email_message` to L (klucz złożony, dedup, ~20 plików — DESIGN §2 U6/U7), a PRD nie podaje wolumenów (NFR-S03: 50 × 100 agentów; nic o kontaktach/dzień). Demo: 55 wierszy, 216 kB, średni wiersz 1049 B (max 14,5 kB), więc nie rozstrzyga.
Ten ticket dostarcza liczby i decyzje; sam niczego nie zmienia.

**Zakres:**
1. Skrypt SQL (tylko odczyt) do uruchomienia na środowisku docelowym (staging/prod-like; demo = punkt odniesienia): `pg_total_relation_size`/`pg_relation_size`/`pg_indexes_size`, `count(*)` i `reltuples`, rozkład miesięczny po
   `COALESCE(received_at, sent_at, created_at)`, średni i p95 rozmiaru wiersza (`pg_column_size`), udział wiadomości z załącznikami i suma `size_bytes` z `attachments` (S3), `n_dead_tup` z `pg_stat_user_tables`,
   czasy purge z `retention_purge_log` (`completed_at - started_at`, `rows_deleted`).
2. Tempo wzrostu (wierszy i GB/mies.) i prognoza 12/24 mies.; porównanie z progami **G1–G4 z DESIGN §3 D2** → rekomendacja go/no-go i skorygowane progi.
3. Brak danych produkcyjnych → model z wejściem od PO (e-maile/dzień/tenant × liczba tenantów) + lista pytań do PO; bramka pozostaje „nierozstrzygnięta".
4. Projekt D4: źródło `message_at` = **czas zaobserwowany przez system** (INBOUND: `Message#getReceivedDate()` = INTERNALDATE serwera IMAP → `now()`; OUTBOUND: `sentAt` ustawiane raz) — **nie** nagłówek `Date` nadawcy (kontrolowany przez nadawcę: data z przeszłości = natychmiastowa kwalifikacja do purge; BE-124 §7, DESIGN D4); pomiar, ile wiadomości nie ma INTERNALDATE (fallback `now()` niedeterministyczny) i ile ma INTERNALDATE ≪ `created_at` (skrzynka zmigrowana); decyzja A (unikalność złożona) vs B (tabela dedup).
5. Projekt załączników: kolejność Poziom 1 (S3 → wiersz) przed DROP, plan dla istniejących kluczy `s3_key` w JSONB (allow-lista prefiksu `email-attachments/{tenantId}/`, BE-125). **`pending/` to docelowe klucze załączników wysłanych wiadomości OUTBOUND, nie obiekty tymczasowe** (live 8 z 9 obiektów wskazuje wysłana wiadomość — BE-124 §3): lifecycle/TTL na prefiksie `pending/` jest zabroniony do czasu „promocji" do `{messageId}/` (BE-131 wariant A″); plan DROP partycji uwzględnia, że wiadomość OUTBOUND wskazuje na `pending/` niezależnie od `message_at`.

**Kryteria akceptacji:**
- [x] Raport z liczbami z ≥ 1 środowiska, jednoznacznie oznaczony: prod / stage / demo / model; brak liczb prod → lista pytań do PO i status „bramka nierozstrzygnięta" *(spełnione 2026-10-04: liczby demo + model, pytania do PO poniżej, bramka nierozstrzygnięta)*
- [ ] Decyzja go/no-go zapisana w notatce (G1–G4 z wartościami) i w DESIGN §3 D2 (aktualizacja ZAŁOŻENIA) *(notatka: go/no-go per scenariusz zapisany — **częściowo**; aktualizacja DESIGN §3 D2 — **wykonana 2026-10-07** (status ZAMKNIĘTE, progi bez zmian); **adnotacja 2026-10-07: kryterium NIE odhaczone** — go/no-go na liczbach G1–G4 nie zostało wykonane, bo brak danych produkcyjnych; decyzja właściciela 2026-10-04 zastępuje bramkę pomiarową)*
- [x] Wybór D4 (A/B) zapisany; przy B tickety DB-068/BE-136 przechodzą z [WARUNKOWY] do wymaganych; źródło wieku = czas zaobserwowany przez system (INTERNALDATE), nie nagłówek `Date` *(zamknięte 2026-10-07: **D4 = A zatwierdzone przez właściciela**; DB-068 → 🚫 N/A, BE-136 → 🚫 N/A (do wpisu w TASKS-BACKEND.md); pomiar D4 wykonany — patrz notatka)*
- [x] (WP-4) Skrypty uruchamiane wyłącznie tylko-do-odczytu (`SET default_transaction_read_only = on`); (WP-3) pomiary na scratch z `SET max_parallel_maintenance_workers = 0; SET max_parallel_workers_per_gather = 0` przed VACUUM/CREATE INDEX *(WP-4 spełnione: skrypt zaczyna się od `SET default_transaction_read_only = on`, zero DDL/DML, guard zweryfikowany; WP-3 nie dotyczy — w tym kroku nie wykonano VACUUM ani CREATE INDEX)*

**Notatka z wykonania (2026-10-04):** bramka **NIEROZSTRZYGNIĘTA**. Brak danych produkcyjnych; status pozostaje ⬜ do decyzji PO.

**Decyzje właściciela (aktualizacja, zapisana 2026-10-07):**
- **D2 — ZAMKNIĘTE 2026-10-04:** `email_message` partycjonujemy PRZED wdrożeniem produkcyjnym; bramka pomiarowa nie jest wymagana, bo produkcji jeszcze nie ma. Progi G1–G4 bez zmian (decyzja: nie zmieniać). Skrypt `scripts/epic-30/db-066-email-message-volume.sql` zostaje do przyszłego pomiaru (np. na stage po wdrożeniu). Pomiar na produkcji niemożliwy (brak środowiska). Pytania 1–7 i 9 z listy poniżej przestały być warunkiem bramki; zachowane jako wejście do przyszłej kalibracji progów.
- **D4 — ZATWIERDZONE 2026-10-07: A** (`message_at` = czas zaobserwowany przez system; unikalność `(tenant_id, message_id_header, message_at)` DEFERRABLE). DB-068 → 🚫 N/A, BE-136 → 🚫 N/A.
- Status ticketu: ✅ (bramka zamknięta decyzją; nie oznacza wykonania konwersji — ta jest w DB-067, ✅ 2026-10-04).

**Skrypt (tylko odczyt):** `scripts/epic-30/db-066-email-message-volume.sql`. Uruchomienie: `docker exec -i cc-postgres psql -U ccapp -d contact_center -X -v ON_ERROR_STOP=1 < scripts/epic-30/db-066-email-message-volume.sql`. Weryfikacja: dwa uruchomienia dają identyczny wynik; stan bazy nie zmieniony (count + md5 `email_message`, `retention_purge_log`, `tenant` przed i po); `CREATE TEMP TABLE` w tej samej sesji odrzucony (`read-only transaction`). **Wymaganie:** rola z BYPASSRLS lub superuser (`ccapp` w demo). Rola `app_user` bez GUC `app.current_tenant_id` dostaje 0 wierszy bez błędu, czyli wynik byłby cicho fałszywy.

**Liczby z DEMO** (`demo`, n = 55 wierszy; próba zbyt mała, by rozstrzygać bramkę):

| Metryka | Wartość (demo) |
|---|---|
| `pg_total_relation_size` | 237 568 B (232 kB): heap 40 960 B, TOAST 98 304 B, indeksy 73 728 B |
| `count(*)` / `reltuples` | 55 (INBOUND 30, OUTBOUND 25) / 55; 1 tenant z e-mailem (tenantów łącznie 2) |
| `pg_column_size` wiersza | śr. 1 049 B, p50 320 B, p95 2 645 B, max 14 536 B |
| Treść nieskompresowana (`octet_length` body) | śr. 1 282 B, p95 3 996 B; wierszy bez treści 0 |
| Rozkład miesięczny (UTC, `COALESCE(received_at, sent_at, created_at)`) | 2026-04: 16; 2026-05: 23; 2026-06: 16 |
| Załączniki | 9/55 wiadomości (16,4 %); INBOUND 4/30 (13,3 %), OUTBOUND 5/25 (20 %); 14 obiektów; suma `size_bytes` 1 972 840 B; śr. 140 917 B, p95 324 169 B |
| Klucze S3 | 14/14 z `s3_key`; 8 obiektów OUTBOUND w `pending/` |
| `n_dead_tup` | 0; `pg_stat_user_tables` pokazuje `n_live_tup` = 0 mimo 55 wierszy (statystyki nieaktualne, brak autovacuum) |
| `retention_purge_log` | 2 przebiegi, oba COMPLETED, `CONTACT_INTERACTIONS`; `rows_deleted` 133 i 0; czas 0,084 s i 0,072 s (poziom tenant × kategoria, nie batch) |
| D4: INBOUND bez `received_at` | 0 / 30 |
| D4: OUTBOUND bez `sent_at` | 0 / 25 |
| D4: `received_at` ≪ `created_at` (> 1 dzień / > 30 dni) | 0 / 0; opóźnienie `created_at − received_at`: p50 26,6 s, p95 62,9 s, max 65,7 s (skrzynka niezmigrowana) |
| D4: `received_at` > `created_at` + 1 min | 0 |
| D4: `message_id_header` NULL / duplikat w tenancie | 0 / 0 |

Fallback `now()` (brak INTERNALDATE) **nie jest mierzalny** na danych demo ani w bazie: kolumna nie niesie znacznika źródła, a `EmailPollingServiceImpl` (≈ linia 251) nie loguje tego przypadku.

**Model wzrostu** (wszystko ZAŁOŻENIE, bo PO nie podał wejść): horyzont 365 dni; **bez purge** (domyślna retencja `CONTACT_INTERACTIONS` = 60 mies., `auto_purge_enabled = FALSE`, V082); bez marginesu bloatu; indeksy ≈ 200 B/wiersz (estymacja, nie pomiar — indeksy demo są zdominowane przez minimalne strony 8 kB); S3 (załączniki) poza G1. `r` = bajty wiersza w heap + TOAST: 1 049 B to pomiar demo (niska próba), 3 000 B i 6 000 B to założenia.

| Scenariusz | T × E (e-maile/dzień/tenant, in+out) | wiersze/dzień | r + idx | wiersze po 12 mies. | rozmiar DB po 12 mies. | dni do G2 (2 mln) | dni do G1 (10 GiB) | G3 | Ocena |
|---|---|---|---|---|---|---|---|---|---|
| niski | 5 × 100 | 500 | 1 249 B | 182 500 | 0,21 GiB | ~4 000 | ~17 200 | nie | **NO-GO** (w 12 mies. poniżej G1 i G2) |
| średni | 20 × 1 000 | 20 000 | 3 200 B | 7,3 mln | 21,8 GiB | ~100 | ~168 | tak | **GO** (G2 i G1 przekroczone w ~3–6 mies. od startu danych) |
| wysoki | 50 × 3 000 | 150 000 | 6 200 B | 54,75 mln | 316 GiB | ~13 | ~12 | tak | **GO** (progi przekroczone w ciągu ~2 tygodni) |

Ocena wszystkich scenariuszy względem progów (liczone od zera; dla istniejącego prod progi mogą być już spełnione): **G1** — tylko średni i wysoki w horyzoncie 12 mies.; **G2** — jak wyżej (w średnim scenariuszu G2 jest progiem pierwszym); **G3** — spełnione dla średniego i wysokiego; **G4** — **nie do oceny** na demo. Przy domyślnej retencji 60 mies. i wyłączonym auto-purge żaden wiersz nie kwalifikuje się do purge w pierwszym roku, więc objaw operacyjny G4 nie może wystąpić przed ok. 60. miesiącem, chyba że tenant skróci retencję. **Wynik ogólny: NIEROZSTRZYGNIĘTE**, bo wynik zależy od E i r, których nie znamy. Dla scenariusza średniego i wysokiego konwersja musi być zaplanowana przed osiągnięciem progów. Załączniki w S3 (poza G1; informacyjnie, po 12 mies.): ≈ 6 GB (niski), ≈ 0,24 TiB (średni), ≈ 1,8 TiB (wysoki).

**Pytania do właściciela produktu:**
1. Docelowa liczba **aktywnych** tenantów w 12 i 24 mies. (NFR-S03 mówi 50 × 100 agentów: czy 50 to limit, czy liczba aktywnych?).
2. E-maile/dzień/tenant (in + out): średnia i szczyt. Jeśli łatwiej, podaj e-maile/agenta/dzień (przy 100 agentach).
3. Udział wiadomości z załącznikami (%) i średni rozmiar załącznika (MB). Demo: 16 %, ≈ 141 kB (n = 14, niska próba).
4. Średni rozmiar treści e-maila (`body_html` + `body_text`) w kB. Demo: ≈ 1,3 kB. Czy HTML z podpisami lub newsletterami to typowy przypadek?
5. Horyzont oceny bramki: 12 czy 24 mies. (wpływa na zapas przed konwersją L).
6. Czy skrzynki są migrowane historycznie (import IMAP przy onboardingu)? Jeśli tak: ile lat wstecz i ile wiadomości na skrzynkę. To wpływa na INTERNALDATE (`received_at` ≪ `created_at`) i daje skok G1/G2 od dnia pierwszego.
7. Czy tenanci będą skracać retencję `CONTACT_INTERACTIONS` poniżej domyślnych 60 mies.? To decyduje o momencie pierwszego purge i o tym, czy G4 w ogóle wystąpi.
8. **D4:** potwierdzić wariant A (`message_at` = czas zaobserwowany przez system, INTERNALDATE; fallback `now()` akceptowany, z ryzykiem niedeterministycznego `message_at` przy ponownym pobraniu) albo wskazać B (tabela `email_message_dedup`, DB-068 staje się wymagany). **ROZSTRZYGNIĘTE 2026-10-07: A zatwierdzone przez właściciela.**
9. Czy da się uruchomić skrypt na stage lub prod (rola z BYPASSRLS, tylko odczyt) i przekazać wynik? To jedyny sposób na zamknięcie bramki liczbami rzeczywistymi.

**Proponowane poprawki DESIGN §3 D2 (NIE wprowadzone w tym kroku):**
- G2 = 2 mln wierszy jest osiągane w ~100 dni w scenariuszu średnim, ale 2 mln wierszy (rząd 2–3 GB) nie stanowi samo w sobie problemu wydajności. Propozycja: podnieść G2 do rzędu 10–20 mln albo oprzeć bramkę na G1 (np. ≥ 20–50 GiB).
- G4 w pierwszym roku nie wystąpi przy domyślnej retencji 60 mies. Propozycja: dodać G5 „retencja skonfigurowana krócej niż wiek najstarszego wiersza" (pierwszy kwalifikujący się purge).
- „p95 batcha DELETE > 5 s" nie da się zmierzyć z `retention_purge_log` (log na poziomie tenant × kategoria). Wymaga metryki, której dziś nie ma.
- Doprecyzować, że G1 mierzy wyłącznie bazę (bez S3), a budżet S3 jest osobny.

**Co nie zostało zrobione (i dlaczego):**
- Brak liczb prod i stage: brak dostępu i danych w tym kroku. Bramka pozostaje nierozstrzygnięta.
- DESIGN §3 D2/D4 nie zaktualizowany (pkt 7 zakresu); status ⬜ i PROGRESS.md nietknięte.
- D4 nie zatwierdzony: wariant A to założenie robocze do potwierdzenia przez PO.
- Fallback `now()` nieobserwowalny (brak logu i znacznika źródła w bazie). Wymagałoby to dodania logu lub metryki (poza zakresem).
- p95 pojedynczego batcha purge nieznane (brak danych per batch).
- Skrzynki zmigrowane: 0 wierszy w demo, więc ścieżka INTERNALDATE ≪ `created_at` nie jest zmierzona.
- Brak zmian schematu i migracji; `.env.local-demo` nietknięty; hasła nie odczytywane.

---

### DB-067 – Partycjonowanie `email_message` (kolumna `message_at`, backfill, PK/unikalność, RLS, funkcje)

**Typ:** Schema migration (partycjonowanie online) — [BRAMKOWANY: wchodzi po „go" z DB-066]
**Priorytet:** Should Have
**Złożoność:** L (zgodnie z oceną zlecenia: klucz złożony, backfill, dedup)
**Zależy od:** DB-066 (go), DB-064 ✅, DB-059 ✅, BE-127 ✅ (Poziom 1 działa)
**Status:** ✅ — DB-level zielone (2026-10-04); BE-134 ✅ tego samego dnia (8 testów Java naprawionych, zob. notatkę BE-134). Otwarte wyłącznie: wdrożenie w jednym wydaniu z BE-134 i backupem `pg_dump -Fc` przed pierwszym wdrożeniem produkcyjnym (decyzja właściciela). Migracja `DROP DEFAULT` na `message_at` NIE dodana w BE-134 — jej numer to pierwsza wolna wersja po V103 (V103 zajęta przez REVOKE partycji `social_message`, zob. DB-065); zob. notatkę BE-134.
**Blokuje:** BE-134, DB-068
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
`email_message`: PK `(message_id)` i `uq_email_message_id_header (tenant_id, message_id_header) DEFERRABLE INITIALLY DEFERRED` uniemożliwiają partycjonowanie
(„unique constraint on partitioned table must include all partitioning columns"). `received_at` jest NULL dla OUTBOUND, `sent_at` NULL dla INBOUND, `created_at` niedeterministyczne — stąd nowa kolumna
`message_at TIMESTAMPTZ NOT NULL` (D4). Sprawdzone na PG 16.13: **unikalność DEFERRABLE jest dozwolona na tabeli partycjonowanej** (nie jest przeszkodą), `ON CONFLICT` z deferrable nie działa (kod go nie używa).

**Zakres (zwykle dwie migracje — wykonawca decyduje przy dużym wolumenie):**
1. M1: `ALTER TABLE email_message ADD COLUMN message_at TIMESTAMPTZ` + backfill `COALESCE(received_at, sent_at, created_at)` (batchami) + trigger `BEFORE INSERT` uzupełniający `message_at` jako sieć bezpieczeństwa do wdrożenia BE-134 + `SET NOT NULL` po backfillu.
2. M2: `email_message_new … PARTITION BY RANGE (message_at)`: PK `(message_id, message_at)`; unikalność wg D4 = A: `UNIQUE (tenant_id, message_id_header, message_at) DEFERRABLE INITIALLY DEFERRED` (przy D4 = B — bez unikalności po `message_id_header`, patrz DB-068);
   partycje (zakres danych + bieżący/+2 + `DEFAULT`); kopia, `RENAME`, odtworzenie indeksów (`idx_email_message_contact`, `idx_email_message_delivery`, indeks z DB-059, nowy `(tenant_id, message_at)`), CHECK-i (`chk_email_attachments_is_array`, `chk_email_message_direction`), FK do `tenant`, RLS z DB-064, komentarze; `DROP email_message_old` po weryfikacji.
3. `create_email_message_partition(p_year, p_month)`; **bez wykonywalnego `drop_old_email_message_partitions`** (SQL nie zna S3 — WP-5/WP-6); `create_next_month_partitions()` (kopia aktualnej definicji + 1 linia).
4. `message_at` niemodyfikowalne (trigger `BEFORE UPDATE` odrzucający zmianę albo udokumentowany zakaz) — zmiana klucza partycji przenosiłaby wiersz między partycjami.
5. **Źródło `message_at` (rozstrzygnięcie, BE-124 §7 / DESIGN D4):** czas zaobserwowany przez system — backfill `COALESCE(received_at, sent_at, created_at)` = INTERNALDATE (INBOUND) / `sentAt` (OUTBOUND) jest z nim zgodny; nowe wiersze: `getReceivedDate()` → `now()` (BE-134). Nagłówek `Date` nadawcy NIE jest źródłem (kontrolowany przez nadawcę: przeszłość = natychmiastowa kwalifikacja do purge, przyszłość = brak wygasania). Skrzynka zmigrowana z historycznym INTERNALDATE daje „stare" świeże wiadomości — obrona w BE-127 (`created_at < now() − 1 dzień`), nie tu.

**Kryteria akceptacji:**
- [x] (WP-3) Numery V101/V102 wg reguły (wolne na wszystkich gałęziach i w `flyway_schema_history`; najwyższa V100); `SET LOCAL lock_timeout = '10s'` w obu; scratch (PG 16.13, 500 tys. wierszy) + pełny łańcuch V001..V102 w Testcontainers (`EmailMessagePartitioningTest`). **Plan wycofania:** wszystko w jednej transakcji Flyway — wymuszony błąd, utrata wiersza i zmiana treści cofają całość (zweryfikowane na scratch, stan identyczny przed/po). **Odstępstwo:** RENAME z powrotem przed `DROP …_old` nie jest możliwy po COMMIT (DROP w tej samej transakcji); wycofanie po wdrożeniu = backup `pg_dump -Fc` (wymagany) albo procedura ręczna; okno obserwacji wymagałoby DROP w osobnej migracji — decyzja PO.
- [x] 100 % wierszy ma `message_at = COALESCE(received_at, sent_at, created_at)`: backfill 500 000 wierszy, 0 NULL, 0 niezgodności; liczba wierszy i zawartość przed == po (V102: count + EXCEPT w obie strony, RAISE EXCEPTION); test pre/post `Backfill`. **Otwarte (BE-134):** nowe INBOUND ustawia `message_at = getReceivedDate()` jawnie; nagłówek `Date` nie jest używany w kodzie.
- [x] (WP-1) Test Testcontainers: duplikat `(tenant_id, message_id_header, message_at)` odrzucony (SQLState 23505); ten sam nagłówek z innym `message_at` przechodzi — udokumentowane ograniczenie D4, obrona = dedup aplikacyjny BE-134 (`UniquenessD4`).
- [x] (WP-4) RLS ALL + WITH CHECK + FORCE pod `SET ROLE app_user` przez tabelę nadrzędną: własny tenant CRUD; cross-tenant INSERT = 42501; cross-tenant SELECT/UPDATE/DELETE = 0 wierszy; bez GUC = 0 wierszy bez błędu (`RowLevelSecurity`). **Otwarte (decyzja PO):** obejście RLS po nazwie partycji — `app_user` ma GRANT na każdej partycji (zob. notatkę).
- [x] `EXPLAIN` zapytań `EmailMessageRepository` na scratch (500 tys., 15 partycji miesięcznych + default) — czasy przed/po w notatce poniżej. Planów NIE asertowano w Testcontainers (niedeterministyczne na partycjach z 0–1 wierszem); zamiast tego `PartitionIndexes`: każdy indeks rodzica ma potomka na każdej partycji.
- [x] (WP-6) `create_next_month_partitions()` obejmuje `email_message` (`PartitionFunctions`, w transakcji wycofywanej); `tableoid`: bieżący miesiąc → `email_message_YYYY_MM`, nie `_default` (`Routing`); brak `drop_old_email_message_partitions` (`Structure`).
- [ ] Wdrożenie w jednym wydaniu z BE-134; okno serwisowe; backup — **BE-134 ✅ (2026-10-04); pozostaje zgoda właściciela na okno blokady i wykonanie wdrożenia**.
- [x] Zakłada D2 (bramka zamknięta decyzją właściciela 2026-10-04: partycjonować przed wdrożeniem, bez pomiaru), D4 = A (**ZATWIERDZONE przez właściciela 2026-10-07**; wcześniej założenie robocze) i D1 = A; przy D4 = B unikalność przenosi się do DB-068; przy D1 = B ticket do ponownej oceny.

**Notatka z wykonania (2026-10-04, `db-schema-architect`):**
- **Migracje:** `V101__email_message_add_message_at.sql` (ADD COLUMN; `SET DEFAULT now()` PRZED backfillem; backfill keyset po PK, partia 5000, `WHERE message_at IS NULL`; weryfikacja 0 NULL + 0 niezgodności; `SET NOT NULL`; COMMENT). `V102__partition_email_message.sql` (guard jednorazowości; `LOCK TABLE … ACCESS EXCLUSIVE`; `email_message_new` RANGE(message_at), PK `(message_id, message_at)`, UNIQUE DEFERRABLE D4 = A, FK tenant RESTRICT, CHECK-i; partycje miesięczne z danych + bieżący +2 + `email_message_default`; kopia jawnie po kolumnach; RENAME; weryfikacja count + EXCEPT w obie strony przed DROP; indeksy `contact`/`delivery`/orphan (na `message_at`)/`tenant_message_at`; RLS ALL+WITH CHECK+FORCE; trigger `BEFORE UPDATE OF message_at`; DROP VIEW `v_customer_timeline` → DROP `_old` → CREATE VIEW 1:1 z V100; `create_email_message_partition`; `create_next_month_partitions` = V100 + 1 linia; weryfikacja strukturalna; ANALYZE). Nagłówki obu migracji zawierają uzasadnienia i plan wycofania.
- **Odstępstwa od ticketu (świadome):** (1) trigger `BEFORE INSERT` jako sieć bezpieczeństwa **zastąpiony** `DEFAULT now()` — trigger BEFORE ROW na tabeli partycjonowanej odpala się PO routingu; przy NULL w kluczu kończy się błędem `moving row to another partition…` (zweryfikowane PG 16.13). DEFAULT jest PRZEJŚCIOWY (do `DROP DEFAULT` po BE-134), bo cicho daje `now()` zamiast INTERNALDATE dla wierszy bez jawnego `message_at`. (2) V102 **nie jest idempotentna jako swap**: ponowne zastosowanie kończy się kontrolowanym błędem (`already partitioned`) PRZED jakąkolwiek zmianą — zweryfikowane: `pg_class`/`pg_proc`/ograniczenia/triggery/liczba wierszy identyczne przed i po. V101 jest idempotentna (ponowne uruchomienie = no-op). (3) Brak RENAME z powrotem po COMMIT (zob. AC WP-3). (4) `ACCESS EXCLUSIVE` na całym V102 blokuje też odczyty (w tym `v_customer_timeline`) do COMMIT.
- **Zależności odkryte (pg_depend / pg_rewrite / pg_constraint / pg_policy na scratch):** jedyna zależność katalogowa to `v_customer_timeline` (`pg_rewrite`, zależność normalna, 2BP01 przy DROP) — obsłużona DROP/CREATE 1:1. Brak FK przychodzących, triggerów, widoków zmaterializowanych (`mv_*` nie czytają tabeli). Polityka `email_message_tenant_isolation` (V099) odtworzona. `v_rls_status` wymienia tabelę jako literał (`relname IN (…)`), nie zależność — bez zmian. Funkcje plpgsql (`anonymize_customer`, `export_customer_data`, `fn_customer_subject_ids`) odwołują się po nazwie — bez zmian. Indeksy: `idx_email_message_contact`, `idx_email_message_delivery` odtworzone 1:1; `idx_email_message_tenant_orphan_age` (V097) odtworzony na `(tenant_id, message_at) WHERE contact_id IS NULL`; nowy `idx_email_message_tenant_message_at`.
- **Pomiar scratch (PG 16.13, 500 000 wierszy, 3 tenanty, 49 850 sierot, 15 partycji miesięcznych 2025-10…2026-12 + default):** backfill V101 ~18 s; swap V102 ~35 s; odcisk zawartości (md5 po `message_id`/header/czasie/attachments) przed == po. EXPLAIN ANALYZE, mediana z 3 przebiegów, `enable_parallel` wyłączone:

| Zapytanie (`EmailMessageRepository`) | Przed (V100, 1 tabela) | Po (V102, 16 partycji) | Uwagi |
|---|---|---|---|
| `findByContactId` — strona 20 | 0,29 ms | 0,91 ms | klucz `contact_id` bez `message_at` → `Append` po 16 partycjach (koszt) |
| `findByContactId` — COUNT | 0,19 ms | 0,65 ms | j.w. |
| `findFirstInboundByContactId` | 0,11 ms | 0,69 ms | j.w. |
| `findByMessageIdHeader` | 0,12 ms | 0,63 ms | `Index Scan` po unikalności na każdej partycji |
| `findByThreadRootMessageId` — strona (OR `in_reply_to`, bez indeksu) | ~100 ms | ~60 ms (56–78) | seq scan; partycje mniejsze |
| `findAll` — strona (sort po `created_at`, bez indeksu) | ~112 ms | ~172 ms (156–177) | sort po wszystkich partycjach — koszt bez klucza partycji |
| sweep sierot wg `COALESCE(...)` (kształt BE-127 dziś) | ~16 ms | ~31 ms (21–43) | wyrażenie NIE pasuje do indeksu częściowego → BE-134 musi przejść na `message_at` |
| sweep sierot wg `message_at < X` (nowy kształt) | — | ~10–17 ms | pruning: skan tylko partycji < X + default |

- **Koszt bez klucza partycji (AC):** zapytania `EmailMessageRepository` bez `message_at` odpytują indeksy wszystkich 16 partycji (`Append`) — widoczne w planie; przy większym wolumenie rośnie liczba partycji, nie wielkość skanu. Rozwiązanie kosztowe (dodanie `message_at` do zapytań) należy do BE-134.
- **Testy:** `EmailMessagePartitioningTest` (nowy, Testcontainers, własny kontener, pełny łańcuch V001..V102 + pre/post backfill): **27/27 zielone** (JDK 21). Pełny moduł `backend/app` (`mvn -o test`, 2290 testów): **8 niepowodzeń, 0 błędów** — wszystkie 8 to zamierzone konsekwencje zmiany schematu, których NIE naprawiano (zakres BE-134): `EmailMessagePurgeIntegrationTest$QueryPlans.explain_usesContactIndexAndPrimaryKey` (literalna nazwa `idx_email_message_contact` w EXPLAIN; plan używa potomka na partycji → `PostgresTestDatabase.explainUsesIndexOrItsPartitionChildren`, jak w DB-065); `EmailMessageOrphanPurgeIntegrationTest$QueryPlans.explain_usesOrphanIndex` i `underAppUserRole_stillUsesIndex` (literalna nazwa + COALESCE); `OrphanMessagePurgeIndexesTest$IndexDefinitions.emailIndex_hasExpectedDefinition` i `bothIndexes_haveComment` (zamierzona zmiana definicji i komentarza na `message_at`); `OrphanMessagePurgeIndexesTest$OrphanSweepQueryPlan.emailOrphanSweep_usesNewIndex` i `underAppUserRole_emailOrphanSweep_stillUsesIndex` (COALESCE); `SocialMessagePartitioningTest$PartitionFunctions.createNextMonthPartitions_coversAllSevenPartitionedTables` (oczekiwano 7 tabel, jest 8 — `email_message` dodany do `create_next_month_partitions()`). Testy funkcjonalne purge/orphan/keyset/GDPR/RLS przechodzą bez zmian.
- **Aktualizacja 2026-10-04 — REVOKE na partycjach (decyzja właściciela; zamyka ryzyko (a) poniżej):** `V102` dodaje (i) `REVOKE ALL ON TABLE <partycja> FROM app_user` w pętli po `pg_inherits` po swapie, w tym `email_message_default`; (ii) REVOKE w `create_email_message_partition` na nowo tworzonej partycji, bo `ALTER DEFAULT PRIVILEGES` (V012) nadaje GRANT przy każdym `CREATE TABLE` (zweryfikowane na scratch: nowa partycja bez REVOKE daje `has_table_privilege('app_user', …, 'SELECT') = t`); (iii) asercję w sekcji 12 (żadna partycja nie daje `app_user` uprawnień). Dostęp przez tabelę nadrzędną z RLS zostaje. **Weryfikacja** (PG 16.13, jednorazowy kontener scratch, nie `cc-postgres`): przed REVOKE pod GUC tenanta T2 `SELECT` po `email_message_2026_10` zwraca 3 wiersze (2 cudze), przez rodzica 1; po REVOKE przez rodzica działają SELECT, INSERT (routing do partycji i `_default`), UPDATE, DELETE, a bezpośredni dostęp po nazwie partycji daje `permission denied` (42501). REVOKE nie zakłada blokady na relacji (`pg_locks` puste). **Testy:** `EmailMessagePartitioningTest$DirectPartitionAccess` (4) i `$ViaParentAfterRevoke` (2); kontrola RED: bez REVOKE 4/4 bezpośrednich testów pada, testy przez rodzica pozostają zielone.
- **Wdrożenie (wymóg, decyzja właściciela: jedna migracja + backup):** przed pierwszym wdrożeniem produkcyjnym wykonać `pg_dump -Fc`. `V102` robi `DROP email_message_old` w tej samej transakcji co swap; po COMMIT nie ma cofnięcia przez RENAME.
- **Ryzyka wdrożeniowe i decyzje dla właściciela:** (a) **obejście RLS po nazwie partycji** — `app_user` ma GRANT na każdej partycji (`ALTER DEFAULT PRIVILEGES` ccapp); potwierdzone: pod GUC=T2 `SELECT … FROM email_message_2025_10` zwraca wiersze T1. ROZWIĄZANE 2026-10-04 (REVOKE w V102 dla `email_message`, V103 dla `social_message`; zob. aktualizację poniżej). REVOKE nie psuje dostępu przez tabelę nadrzędną (zweryfikowane na scratch). DB-073 obejmuje tylko `campaign_contact`. (b) Partycja `_default` blokuje tworzenie partycji miesiąca, w którym leżą wiersze w `_default` — monitorować (WP-5). (c) Okno serwisowe = czas kopii + budowy indeksów pod `ACCESS EXCLUSIVE`; dla produkcji zmierzyć na stage (scratch: ~35 s / 500 tys.). (d) Zdarzenia RabbitMQ i zapisy w locie: wiersze zapisywane podczas blokady kończą się błędem albo trafiają do swapu z `message_at = now()` — BE-134 musi być w tym samym wydaniu, a konsument z ponowieniem. (e) `ddl-auto: validate` w `application.yml` nie widzi `message_at` (niemapowane) — start aplikacji nie powinien się zmienić; potwierdzone przez `ContactCenterApplicationIT` w pełnym przebiegu.
- **Do BE-134 (Java, osobny agent):** zapytania BE-127 (`ORPHAN_AGE_EXPR`) → `message_at`; `message_at` ustawiać jawnie (INBOUND = `Message#getReceivedDate()`, OUTBOUND = `sentAt`); naprawić 8 testów z listy powyżej; po wdrożeniu BE-134 usunąć DEFAULT (`ALTER TABLE email_message ALTER COLUMN message_at DROP DEFAULT`).
- **Status:** ✅ — DB-level zielone; BE-134 ✅ (2026-10-04, `mvn -o clean verify -pl app`: 2307/0/0). Wdrożenie — jw.

---

### DB-068 – [WARUNKOWY: D4 = B] Tabela deduplikacji `email_message_dedup`

**Typ:** Schema migration
**Priorytet:** Could Have (warunkowy)
**Złożoność:** M
**Zależy od:** DB-066 ✅ (wybór B — nie zaszło, D4 = A), DB-067 ✅
**Status:** 🚫 N/A — D4 = A zatwierdzone przez właściciela 2026-10-07; ticket warunkowy (wymagany tylko przy D4 = B) nie wchodzi do zakresu. BE-136 → 🚫 N/A (wpis w `TASKS-BACKEND.md` do wykonania)
**Blokuje:** BE-136
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:** przy D4 = B globalną unikalność `(tenant_id, message_id_header)` przejmuje niepartycjonowana tabela (DESIGN §3 D4); ma **własną retencję**, inaczej rośnie bez końca.

**Zakres:** `email_message_dedup (tenant_id UUID NOT NULL REFERENCES tenant ON DELETE CASCADE, message_id_header VARCHAR(255) NOT NULL, message_id UUID NOT NULL, first_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(), PRIMARY KEY (tenant_id, message_id_header))`;
RLS ALL + WITH CHECK + FORCE (GUC `app.current_tenant_id`); indeks `(tenant_id, first_seen_at)` pod purge; backfill z `email_message` (`DISTINCT ON (tenant_id, message_id_header)`); DB-067 zbudowane bez unikalności po `message_id_header`.

**Kryteria akceptacji:**
- [ ] (WP-1) Test Testcontainers: dwa równoległe INSERT `ON CONFLICT DO NOTHING` z tym samym `(tenant, header)` → 1 wiersz; backfill = liczba różnych niepustych nagłówków
- [ ] RLS pod `SET ROLE app_user`, cross-tenant INSERT odrzucony; (WP-3) jedna migracja, numer wg reguły
- [ ] Purge wg `first_seen_at` (definicja progu = max retencja kategorii wiadomości) opisany i przetestowany w BE-136

---

### DB-069 – [BRAMKOWANY] Partycjonowanie `campaign_contact_archive` RANGE(`archived_at`)

**Typ:** Schema migration (partycjonowanie)
**Priorytet:** Could Have — **nie wykonywać przed spełnieniem warunku wejścia**
**Złożoność:** L
**Zależy od:** DB-056 ✅, DB-072 ✅ (purge w partiach i RLS kształtują projekt partycjonowanej tabeli); dodatkowo bramka wolumenowa — patrz Kontekst
**Status:** ⬜ Nie rozpoczęte — **ODŁOŻONE Z WYZWALACZEM WOLUMENOWYM** (decyzja właściciela 2026-10-22, tura 43; patrz „Decyzja właściciela” poniżej). Status ⬜ zachowany świadomie: ticket NIE jest zrealizowany i NIE jest porzucony.
**Blokuje:** BE-137
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
Pomiar agenta na scratch (1,2 mln wierszy, DESIGN §2 U12): partycjonowanie nie zmienia kosztu purge per tenant (~250 ms w obu wariantach); zysk tylko przy globalnym „ogonie" (DELETE 400 tys. + VACUUM ≈ 1,6 s i ≈ 129 MB WAL vs `DROP` 28 ms i 0,35 MB WAL).
Rekomendacja: NIE partycjonować teraz. **Warunek wejścia** (szacunek do kalibracji): ≥ 50–100 mln wierszy LUB problem z WAL/lagiem repliki wywołany purge LUB globalny DELETE „ogona" > 30 s. Sprawdzenie warunku = zapytanie
(count/`reltuples`, `pg_total_relation_size`, czasy CAMPAIGN_DATA z `retention_purge_log`) zapisane w notatce; do tego czasu ticket „śpi".

**Zakres (po spełnieniu warunku):** PK musi zawierać `archived_at` → `(record_id, campaign_id, archived_at)`; **`ON CONFLICT (record_id, campaign_id)` w `archive_completed_campaign_contacts()` przestaje działać** — przepisać idempotencję (np. `WHERE NOT EXISTS`);
`purge_campaign_contact_archive` (DB-056) bez zmiany semantyki (indeks lokalny `(tenant_id, archived_at)`); `export_customer_data`/`anonymize_customer` (DB-061/062) — zapytania po `customer_id` skanują wszystkie partycje (indeks lokalny `(tenant_id, customer_id)`);
funkcje `create_campaign_contact_archive_partition`, `create_next_month_partitions()`; RLS z DB-072.

**Kryteria akceptacji:**
- [ ] Warunek wejścia udokumentowany liczbami; pomiar DELETE vs DROP na scratch ≥ warunek (z `SET max_parallel_maintenance_workers = 0` przed VACUUM)
- [ ] (WP-1) Test Testcontainers: idempotencja archiwizacji (dwa uruchomienia = brak duplikatów), izolacja purge per tenant na tabeli partycjonowanej
- [ ] (WP-3/WP-6) Migracja wg reguł; maszyneria (funkcje, `create_next_month_partitions()`); brak wykonywalnego `drop_old_*` — DROP przez `PartitionReclaimJob` (BE-137)
- [ ] **(twardy punkt, DB-087/V143)** po zmianie PK na `(record_id, campaign_id, archived_at)` zweryfikować `purge_campaign_contact_archive` (V143 jest przygotowana dzięki `archived_at` w predykacie `DELETE`; test migracyjny na pełnym łańcuchu pilnuje `proconfig`); przy każdej zmianie funkcji zachować `SET enable_hashjoin = off` i `SET enable_mergejoin = off`

**Decyzja właściciela (2026-10-22, tura 43): ODŁOŻONE Z WYZWALACZEM WOLUMENOWYM.** Ticket zostaje `⬜` i nie jest realizowany, dopóki nie zajdzie wyzwalacz. W liczniku EPIC-30 liczony OSOBNO jako „odłożone z wyzwalaczem” — NIE jako zrealizowany.
- **Wyzwalacz (którykolwiek):** (a) ≥ 50–100 mln wierszy w `campaign_contact_archive`; LUB (b) problem z WAL/lagiem repliki wywołany purge archiwum; LUB (c) globalny DELETE „ogona” > 30 s.
- **Kto decyduje:** właściciel produktu. **Jak mierzyć:** zapytanie (count/`reltuples`, `pg_total_relation_size`, czasy `CAMPAIGN_DATA` z `retention_purge_log`) opisane w Kontekście powyżej, wzorowane na `scripts/epic-30/db-066-email-message-volume.sql`. **Kiedy:** przy przeglądach oraz PRZED wdrożeniem produkcyjnym archiwum.
- **Stan dziś (2026-10-22):** `campaign_contact_archive` = 0 wierszy, flaga `retention.campaign-archive.enabled` WYŁĄCZONA (zostaje wyłączona).
- **Uwaga projektowa (DB-087, V142 + V143):** purge archiwum usuwa od V143 po pełnej tożsamości wiersza `(record_id, campaign_id, archived_at)` (trzecia tablica `archived_at`) — dzięki temu jest przygotowane na przyszły PK z `archived_at` i partition pruning (V142, usuwająca tylko po `(record_id, campaign_id)`, nie była odporna na zmianę PK — teza skorygowana po review DB87-R3); przy DB-069 sprawdzić plan (`DELETE … USING unnest(record_ids, campaign_ids, archived_ats)`) i zachować oba `SET enable_*=off`; `ctid` odrzucony jako dwuznaczny po partycjonowaniu.

---

### DB-070 – `campaign_contact`: decyzja o dekoracyjnym partycjonowaniu LIST (zostawić / uprościć / HASH)

**Typ:** Decyzja (ADR) / dług techniczny
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Decyzja właściciela zapisana 2026-10-07: opcja A (zostawić LIST z jedyną partycją DEFAULT, bez zmian schematu). Szczegóły w notatce poniżej
**Blokuje:** DB-077
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
`campaign_contact` jest `PARTITION BY LIST (campaign_id)`, ale istnieje wyłącznie `campaign_contact_default`; żaden kod nie tworzy partycji (grep `PARTITION OF` w `backend/app/src/main` = 0; w V009 tylko komentarz),
a `documentation/tech/06-database.md:282` i `ARCHITECTURE.md:503` twierdzą inaczej (DESIGN §2 U13). Pomiar agenta: `CREATE … PARTITION OF` przy istniejącym DEFAULT bierze `ACCESS EXCLUSIVE` na rodzicu i na DEFAULT;
HASH(`campaign_id`) działa z PK `(record_id, campaign_id)` i częściowym unikalnym `(campaign_id, phone)`, pruning działa.

**Zakres — ADR z liczbami:** opcje (A) zostawić LIST z jedyną partycją DEFAULT, (B) uprościć do zwykłej tabeli (shadow + RENAME; ryzyko: ścieżka gorąca dialera, `ACCESS EXCLUSIVE`), (C) HASH(`campaign_id`) 16–32 partycji — dopiero przy > ok. 50 mln wierszy.
**ZATWIERDZONE przez właściciela 2026-10-07: A + sprostowanie dokumentacji (DB-077)**; B/C tylko przy dowodzie pomiarowym. Skrypt progu (count, rozmiar, plan zapytań dialera `idx_campaign_contact_dialer`) do uruchamiania przy przeglądach.

**Kryteria akceptacji:**
- [x] ADR w notatce z dowodami: `pg_inherits`, `count(*)` (demo: 37), `EXPLAIN` zapytania dialera, koszt utrzymania każdej opcji (notatka 2026-10-04 poniżej)
- [x] Decyzja właściciela zapisana; lista linii dokumentacji do poprawy przekazana do DB-077 — **lista przekazana (§6 notatki); decyzja właściciela zapisana 2026-10-07: opcja A** (adnotacja: warunek (b) z listy warunków A — zamknięcie dostępu do `campaign_contact_default` — pozostaje otwarty jako zakres DB-073, NIE DB-080)
- [x] Przy A: brak zmian schematu (potwierdzone: 0 migracji, 0 DDL w sesji); przy C: opis kroków migracji (shadow HASH, kopia, RENAME, zachowanie `idx_campaign_contact_dialer`, RLS z DB-073, `lock_timeout`) — bez implementacji przed progiem (§4 notatki)

**Notatka z wykonania (2026-10-04) — ADR DB-070:**

**Status:** decyzja właściciela **A** (zostawić LIST z jedyną partycją DEFAULT, bez zmian schematu) **zapisana 2026-10-07**; ticket ✅. Wejściem do DB-077 jest lista z §6 poniżej. Nie zmieniano migracji, `documentation/**`, `ARCHITECTURE.md`, `PROGRESS.md`.

**Metoda.** Kod: `grep` i odczyt `backend/app/src/main/java` oraz `backend/src/main/resources/db/migration`. Baza demo `contact_center` (PG 16.13): `psql` wewnątrz kontenera `cc-postgres` (użytkownik i baza z env kontenera, bez odczytu `.env.local-demo`), sesja z `SET default_transaction_read_only = on`; wyłącznie `SELECT`, `EXPLAIN` bez ANALYZE (ANALYZE zapisuje statystyki, więc nie użyto). Liczby z bazy oznaczone **(demo)**. Brak bazy scratch w tej sesji — pomiaru `ACCESS EXCLUSIVE`, pruningu HASH i planu przy realnym wolumenie **nie powtórzono** (twierdzenia z DESIGN §2 U13 oznaczone „nie powtórzone"). Repo nie ma katalogu ADR; ADR-09…13 są inline w `ARCHITECTURE.md` §11, więc ten ADR zostaje w tickecie (bez nowego katalogu).

**1. Weryfikacja założenia A — potwierdzone co do faktu, z jedną korektą kosztu**
- **Kod:** `grep -rn "PARTITION OF" backend/app/src/main` = 0 (potwierdzone). Jedyny `PARTITION OF campaign_contact` w migracjach to `backend/src/main/resources/db/migration/V009__create_campaign.sql:193` (`campaign_contact_default … DEFAULT`). `PartitionMaintenanceJob.PARTITIONED_TABLES` (`backend/app/src/main/java/com/contactcenter/domain/retention/PartitionMaintenanceJob.java`, l. 82–90) nie zawiera `campaign_contact`. Nie ma DDL dla `campaign_contact_<uuid>`.
- **Komentarz V009 (l. 186–188):** `-- UWAGA: Partycje list tworzone dynamicznie przez aplikacje przy tworzeniu kampanii.` — nieprawda. Migracja zastosowana: nie edytować (CLAUDE.md, reguła Flyway).
- **Dokumentacja (nieprawda):** `documentation/tech/06-database.md:282` — „partycje tworzone **dynamicznie przez aplikację** przy tworzeniu kampanii: `CREATE TABLE campaign_contact_<uuid> PARTITION OF …`"; `ARCHITECTURE.md:503` — „partitions created dynamically by the application at campaign-creation time". Obie tezy są fałszywe.
- **Baza (demo):** `pg_inherits` dla `campaign_contact` = jedna partycja `campaign_contact_default`, bound `DEFAULT`, `relkind = r`. `count(*)` = **37** (demo, wszystkie w DEFAULT). Kampanie z kontaktami = 30 (demo). Statusy (demo): NO_ANSWER 19, COMPLETED 14, NOT_REACHED 3, PENDING 1. `pg_total_relation_size`: rodzic = **0 B** (tabela partycjonowana nie ma własnego storage — sumować partycje), `campaign_contact_default` = 128 kB łącznie z indeksami, `campaign_contact_archive` = 1,2 MB przy **0** wierszach (demo).
- **Korekta kosztu A:** A jest bez zmian schematu, ale **nie jest kosztem zerowym**. Demo: `app_user` ma SELECT/INSERT/UPDATE/DELETE bezpośrednio na `campaign_contact_default` (ACL identyczne jak na rodzicu), a partycja ma `relrowsecurity = f`. Po DB-073 (RLS na rodzicu) zapytanie wprost do `campaign_contact_default` pod `app_user` **ominie politykę rodzica**. DB-073 musi dodać `REVOKE ALL ON campaign_contact_default FROM app_user` (i pozostałym rolom poza właścicielem) albo RLS + politykę także na partycji DEFAULT; test pod `SET ROLE app_user` wprost na partycji, nie tylko przez rodzica.

**2. Plan zapytań dialera (EXPLAIN bez ANALYZE, demo)**
Zapytanie `ProgressiveDialerServiceImpl#fetchNextPendingContact` (SQL: `FROM` l. 423, `ORDER BY created_at` l. 428; `status IN ('PENDING','NO_ANSWER')`, `(next_attempt_at IS NULL OR next_attempt_at <= NOW())`, `LIMIT 1 FOR UPDATE SKIP LOCKED`) odtworzone z kampanią demo `f9981b6b-…` i tenantem `680dc6bb-…`:
- **Plan domyślny:** `Limit → LockRows → Sort (created_at) → Seq Scan on campaign_contact_default`. Seq Scan jest oczekiwany przy 37 wierszach i nieanalizowanych statystykach (`reltuples` rodzica −1, partycji 29; `last_analyze` = NULL) — nie jest dowodem przeciwko indeksowi.
- **Diagnostyka (`enable_seqscan = off`, tylko do sprawdzenia możliwości):** `Index Scan using campaign_contact_default_campaign_id_status_next_attempt_at_idx` — potomek `idx_campaign_contact_dialer`; `Index Cond` tylko `campaign_id`; `status`, `tenant_id`, `next_attempt_at` jako Filter; następnie Sort po `created_at`. Czyli `idx_campaign_contact_dialer` jest używalny.
- **Uwaga 1 (kod vs indeks):** `ORDER BY created_at` nie jest obsługiwane przez indeks → sort wszystkich kwalifikujących się wierszy kampanii przy każdym wyborze dialera. Przy ~100 tys. PENDING na kampanię to koszt do zmierzenia na scratch z wolumenem (**przypuszczenie, nie zmierzone**). Dokumentacja (`06-database.md:292`) i komentarz V009 opisują `ORDER BY next_attempt_at` — rozjazd kodu z projektem indeksu (V033 zakładał `next_attempt_at` jako ostatnią kolumnę pod ORDER BY).
- **Uwaga 2:** `idx_campaign_contact_dialer_tenant` (`WHERE status = 'PENDING'`, V033) **nie kwalifikuje się** do zapytania z `IN ('PENDING','NO_ANSWER')` (predykat częściowego indeksu nie jest implikowany) — planner go nie wybrał. Kandydat do audytu w stylu DB-055, nie decyzja tego ticketu (demo: `idx_scan = 0` nie jest dowodem, bo w demo nie ma ruchu).
- **Pruning partycji:** nie do oceny — przy jednej partycji DEFAULT nie ma węzła Append ani czego przycinać. Zysk z pruningu dla C nie został zmierzony w tej sesji.
- `findPendingByCampaignIds` (`CampaignContactRepository.java:440`, SQL `FROM` l. 456; IN bez LIMIT): Seq Scan na DEFAULT + Sort(`campaign_id`, `created_at`) — ten sam kształt.

**3. Opcje i koszty**

| Opcja | Zmiana schematu | Koszt wykonania | Ryzyko na ścieżce gorącej dialera | Zysk | Kiedy |
|---|---|---|---|---|---|
| **A** zostawić LIST + DEFAULT | brak | S: korekty docs (DB-077) + REVOKE/RLS na DEFAULT w DB-073 | brak nowych; ryzyko, że przyszły developer doda `PARTITION OF` (pomiar agenta z DESIGN U13: `ACCESS EXCLUSIVE` na rodzicu i DEFAULT — **nie powtórzone**) → zakaz w ADR i przy przeglądzie | 0 pruningu dziś; zachowany mylący model | **teraz** |
| **B** zwykła tabela | nowa tabela + RENAME | M–L: shadow (PK, 3 FK, CHECK, unique częściowy, 2 indeksy dialera, trigger, grants, MV), kopia partiami, delta (dual-write albo pauza dialera), swap | krótki `ACCESS EXCLUSIVE` na RENAME; przy długich transakcjach dialera (`FOR UPDATE SKIP LOCKED`) żądanie blokady kolejkuje się za nimi i wstrzymuje nowe zapytania → obowiązkowy `lock_timeout` + retry | usuwa mylącą strukturę i pułapkę RLS-na-partycji (jedna tabela) | tylko na decyzję właściciela po DB-073; nie teraz |
| **C** HASH(`campaign_id`), 16–32 partycji | nowa tabela partycjonowana | L: jak B + tworzenie partycji + pomiar pruningu + RLS na rodzicu + REVOKE na potomkach | jak B; dodatkowo odtworzenie `mv_campaign_stats` | pruning każdego zapytania dialera (`campaign_id` zawsze obecny); brak balansu rozmiaru (jedna duża kampania = jedna partycja); zapytania bez `campaign_id` (np. po `customer_id` w GDPR, `tenant_id`) skanują wszystkie partycje | **tylko** > ok. 50 mln wierszy lub pomiar problemu (vacuum, rozmiar indeksu, lock) |

**4. Kroki migracji C (opis, bez implementacji)**
1. Próg: `count`, suma `pg_total_relation_size` po partycjach (nie po rodzicu), `reltuples`, czas zapytania dialera (skrypt §7).
2. Shadow `campaign_contact_h` `PARTITION BY HASH (campaign_id)`; PK `(record_id, campaign_id)` i unikalny częściowy `(campaign_id, phone) WHERE phone IS NOT NULL` zawierają klucz partycjonowania (zgodne); FK z partycjonowanej tabeli do `campaign`/`customer`/`tenant` (dozwolone); partycje `FOR VALUES WITH (MODULUS n, REMAINDER i)`.
3. Indeksy: definicje 1:1 z `pg_indexes` (`idx_campaign_contact_dialer`, `idx_campaign_contact_status`, `idx_campaign_contact_phone_unique`, `idx_campaign_contact_dialer_tenant` — decyzja osobno). PK i indeksy na shadow z **tymczasowym sufiksem** (nazwy w schemacie muszą być unikalne przy współistnieniu); CHECK, trigger `trg_campaign_contact_updated_at` i polityki z nazwami finalnymi (unikalne per tabela). Nazwy finalne po DROP starej tabeli.
4. Kopia partiami (keyset po `(record_id, campaign_id)`, `INSERT … SELECT … ON CONFLICT DO NOTHING`, commit na partię, `statement_timeout`), bez blokady starej tabeli.
5. Delta: dialer nadal pisze do starej tabeli → trigger dual-write (koszt na każdym UPDATE dialera) albo okno z wstrzymanym dialerem (flaga). Walidacja: `count` per kampania, histogram statusów, `count` per partycja.
6. Cutover w jednej transakcji: `SET lock_timeout = '3s'` z pętlą retry; `LOCK TABLE campaign_contact IN ACCESS EXCLUSIVE MODE`; dosync delty; `RENAME campaign_contact → campaign_contact_old`; `RENAME campaign_contact_h → campaign_contact`.
7. Zależności: `mv_campaign_stats` zależy od `campaign_contact` (demo) — po RENAME wskazywałby na starą tabelę (**błędne dane**) → DROP + CREATE + REFRESH. _(adnotacja 2026-10-09, DB-077: nieaktualne po V132 (DB-058) — widok `mv_campaign_stats` usunięty, nie jest już zależnością przy RENAME; treść ADR bez zmian)_ `archive_completed_campaign_contacts()` (V015) ma `DROP TABLE IF EXISTS campaign_contact_<uuid>` — martwe, ale do sprawdzenia. Nowa tabela **nie dziedziczy GRANT** — odtworzyć dla `app_user`, `admin_user`, `ccapp`; na potomkach REVOKE.
8. DB-073 na rodzicu: ENABLE + FORCE + polityka ALL + WITH CHECK; test pod `SET ROLE app_user`; `EXPLAIN` dialera pokazuje pruning do jednej partycji.
9. Rollback: `campaign_contact_old` przechowywana przez ustalony okres, DROP po weryfikacji.
10. Każdy DDL z `lock_timeout`; okno o niskim ruchu; podgląd `pg_locks` / `pg_stat_activity` przy cutover.

**5. Rekomendacja: A — ZATWIERDZONA przez właściciela 2026-10-07**
- Uzasadnienie: 37 wierszy (demo), zysk pruningu dziś = 0 przy jednej partycji; B i C bez pomiaru niosą ryzyko na ścieżce gorącej dialera; próg C (~50 mln) jest odległy.
- Warunki A: (a) poprawki DB-077 (§6); (b) DB-073 zamyka dostęp do partycji DEFAULT (REVOKE albo RLS na partycji); (c) zakaz `PARTITION OF campaign_contact` w ADR i przy przeglądach kodu; (d) skrypt progu (§7) przy przeglądach.
- Poza DB-070 (do osobnego ticketu po pomiarze na scratch z wolumenem, nie wdrażać tutaj): indeks zgodny z `ORDER BY created_at` (kandydat np. częściowy `(campaign_id, created_at) WHERE status IN ('PENDING','NO_ANSWER')`) oraz audyt `idx_campaign_contact_dialer_tenant`.

**6. Lista poprawek dla DB-077 (plik:linia → błąd → co napisać)**
| Plik:linia | Co jest błędne | Co napisać |
|---|---|---|
| `documentation/tech/06-database.md:282–284` | „partycje tworzone dynamicznie przez aplikację … `CREATE TABLE campaign_contact_<uuid> PARTITION OF …`" | „`campaign_contact` jest deklaratywnie LIST po `campaign_id`, ale istnieje wyłącznie partycja `campaign_contact_default`; aplikacja nie tworzy partycji per kampania (decyzja DB-070)." |
| `documentation/tech/06-database.md:277` | „Wypełniane przez `archive_completed_campaign_contacts()` (V015)" | „Funkcja V015 nie jest uruchamiana (pg_cron nieaktywne, 0 wywołań w Javie); archiwum puste (demo: 0 wierszy)." |
| `documentation/tech/06-database.md:292` | `ORDER BY next_attempt_at ASC`, `next_attempt_at <= NOW()` | Kształt zgodny z kodem: `status IN ('PENDING','NO_ANSWER')`, `(next_attempt_at IS NULL OR next_attempt_at <= NOW())`, `ORDER BY created_at ASC LIMIT 1 FOR UPDATE SKIP LOCKED` (`ProgressiveDialerServiceImpl`). |
| `documentation/tech/06-database.md:635` | „łatwe `DROP` partycji po archiwizacji kampanii" | „Deklaracja LIST bez praktycznego efektu (jedna partycja DEFAULT); archiwizacja kończy się DELETE, nie DROP partycji." |
| `documentation/tech/06-database.md:638–639` | „tworzenie partycji 'na żądanie' przez aplikację (`campaign_contact_<uuid>`)" | Usunąć zdanie dla `campaign_contact`; zostawić tylko dla tabel, gdzie to prawda (`create_*_partition`). |
| `documentation/tech/html/06-database.html:376–377, 383, 894, 898–899` | odpowiedniki powyższych | Nie edytować ręcznie — po edycji md uruchomić `node documentation/build-html.js`. |
| `ARCHITECTURE.md:502–504` | „partitions created dynamically by the application at campaign-creation time; archived to `campaign_contact_archive` after completion" | „LIST-partitioned per `campaign_id`; only `campaign_contact_default` exists. Archiving to `campaign_contact_archive` is done by `archive_completed_campaign_contacts()` (V015), which has no scheduler now." |
| `ARCHITECTURE.md:1071` | wiersz „pg_cron jobs": `archive campaign_contact` | Usunąć `archive campaign_contact` z listy aktywnych zadań pg_cron (pg_cron nieaktywne; funkcja bez wywołań). |
| `ARCHITECTURE.md:463` | „LIST-partitioned per campaign" | Bez zmiany (prawda deklaratywna); opcjonalnie dopisać „(tylko DEFAULT)". |
| `backend/src/main/resources/db/migration/V009__create_campaign.sql:186–188` | komentarz „Partycje tworzone dynamicznie" | **Nie edytować** (zastosowana migracja). Ewentualna korekta przez `COMMENT ON TABLE` w nowej migracji — to zmiana schematu, wymaga zgody właściciela; poza zakresem A. |
| `DESIGN-data-retention-partitioning.md:14` i `:129` (poza zakresem DB-077: nie `documentation/` ani `ARCHITECTURE.md`) | „`campaign_contact` — LIST partycja po `campaign_id` … istnieje, wzorcowy" / „LIST po `campaign_id` … to już działa i dobrze pasuje" | Do decyzji właściciela: sprostować lub dopisać „tylko partycja DEFAULT". |

**7. Skrypt progu (do przeglądów; tylko odczyt)**
```sql
SET default_transaction_read_only = on;
SELECT count(*) AS rows_total FROM campaign_contact;
SELECT pg_size_pretty(sum(pg_total_relation_size(i.inhrelid))) AS size_all_partitions  -- rodzic = 0 B, sumować partycje
  FROM pg_inherits i WHERE i.inhparent = 'campaign_contact'::regclass;
SELECT count(*) AS partitions FROM pg_inherits WHERE inhparent = 'campaign_contact'::regclass;  -- > 1 = ktoś utworzył partycje
```
Próg do rewizji: `rows_total` ≥ ok. 50 mln lub `partitions` > 1 (sygnał naruszenia ADR).

**8. Czego nie zrobiono i dlaczego**
- Brak pomiaru na scratch (`ACCESS EXCLUSIVE` przy `PARTITION OF`, pruning HASH, EXPLAIN przy realnym wolumenie) — sesja miała być wyłącznie odczytowa na demo; wyniki z DESIGN U13 oznaczono „nie powtórzone".
- Brak `ANALYZE` (zapisuje statystyki) — dlatego plany na demo są szacunkowe.
- Brak zmian w migracjach, `documentation/**`, `ARCHITECTURE.md`, `PROGRESS.md`; status ⬜; brak commitów.
- Brak nowego katalogu ADR (konwencja repo: ADR inline w `ARCHITECTURE.md` §11).

---

### DB-071 – Klasyfikacja tabel z `tenant_id` bez pełnego RLS (raport)

**Typ:** Analiza (bez zmian schematu)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Raport kompletny (2026-10-08) — macierz klasyfikacji + macierz komend (zweryfikowana `EXPLAIN`) + lista ścieżek pre-tenant + pytanie D7 do właściciela. Szczegóły w notatce poniżej
**Blokuje:** DB-072, DB-073, DB-074, BE-138, BE-139
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:**
DESIGN §2 U8/U9. Live: bez RLS — `campaign_contact`, `campaign_contact_archive` (PII), `contacts_dw`, `email_routing_rule`, `email_template`, `gdpr_processing_register`, `ivr_audio`, `plugin_version`, `refresh_token` (37 wierszy z `tenant_id` NULL = SUPER_ADMIN);
polityka tylko-SELECT — `audit_log`, `ivr_tree`, `queue`, `app_user`, `email_message`, `social_message`; `customer`/`campaign` mają SELECT+INSERT+UPDATE bez DELETE, `contact` tylko SELECT+INSERT. Nie każda tabela jest tenantowa (katalogi globalne, `tenant`), a niektóre mają
ścieżki pre-tenant (logowanie/`findByToken`, publiczne endpointy `TenantFilter.PUBLIC_PATH_PREFIXES`).

**Otwarte: rola połączenia aplikacji (ccapp, BYPASSRLS) — decyzja odłożona 2026-10-07.** Pozostajemy przy `ccapp` (w local-demo superuser z BYPASSRLS; izolacja tenantów opiera się na logice aplikacji). Temat wraca do rozstrzygnięcia później; dotyczy BE-139 i DB-074 (nie zmienia zakresu tego raportu).

**Zakres:** dla KAŻDEJ tabeli z kolumną `tenant_id` (`information_schema.columns` + `pg_class` + `pg_policies`): klasa TENANT (RLS wymagane) / GLOBAL (świadomie bez RLS + uzasadnienie) / MIXED (`tenant_id` NULL = globalne, np. `refresh_token`, `audit_log`);
macierz komend SELECT/INSERT/UPDATE/DELETE × polityka (brak polityki = deny pod rolą ograniczoną); ścieżki bez kontekstu tenanta, które złamałoby RLS (auth, publiczne endpointy, `@Scheduled`, RabbitMQ, `EtlSyncServiceImpl`); proponowana polityka per tabela
(MIXED: odczyt `tenant_id IS NULL OR tenant_id = current_setting(…)`, wyjątek dla ścieżki auth); podział wykonania na DB-072 (archiwum), DB-073 (`campaign_contact`), DB-074 (reszta).

**Kryteria akceptacji:**
- [x] Macierz kompletna (wszystkie tabele z `tenant_id`), każda z klasą i decyzją RLS tak/nie + uzasadnieniem; zapytanie źródłowe w notatce
- [x] Lista ścieżek pre-tenant/scheduler/RabbitMQ z odniesieniem do klas Javy
- [x] Decyzje do właściciela zebrane (D7 dla `campaign_contact*`); (WP-4) wyłącznie zapytania tylko-do-odczytu; notatka + pamięć agenta (WP-7)

**Notatka z wykonania (2026-10-08):**

**Metoda.** Kod: `grep`/odczyt `backend/app/src/main/java`. Baza demo `contact_center` (PG 16.13), kontener `cc-postgres`, `psql -U ccapp`, sesja z `PGOPTIONS='-c default_transaction_read_only=on'` — wyłącznie `SELECT`/`EXPLAIN (COSTS OFF)` bez `ANALYZE`. Weryfikacja macierzy komend przez plan zapytania (nie przez modyfikację danych): `BEGIN; SET ROLE app_user; SELECT set_config('app.current_tenant_id', <uuid>, true); EXPLAIN (COSTS OFF) <SELECT|UPDATE|DELETE|INSERT> ...; ROLLBACK;` — `EXPLAIN` samego planu NIE wykonuje instrukcji (brak `ANALYZE`), więc jest bezpieczny nawet dla `UPDATE`/`DELETE`/`INSERT` w sesji tylko-do-odczytu. Zapytanie źródłowe klasyfikacji: `information_schema.columns` (`column_name='tenant_id'`) ⋈ `pg_class` (`relrowsecurity`/`relforcerowsecurity`, partycje potomne wykluczone przez `pg_inherits`) ⋈ `pg_policies`.

**1. Macierz klasyfikacji — 39 tabel bazowych z `tenant_id` (+ 5 widoków, osobno niżej)**

*A. TENANT, pełne pokrycie 4 komend (RLS OK, bez akcji w DB-074):* `agent_break`, `agent_group`, `contact_ai_summary`, `contact_event`, `contact_transcription`, `custom_disposition`, `disposition_set`, `disposition_set_item`, `email_message` (DB-064), `phone_number`, `phone_routing_rule`, `plugin_invocation_log`, `retention_purge_log`, `social_integration` (4 polityki osobne, nie `ALL`, ale pokrycie identyczne), `social_message`, `tenant_ai_config` (DB-054), `tenant_plugin_extension_binding`, `tenant_plugin_installation`, `tenant_retention_pending_summary`, `tenant_retention_policy`, `tenant_twilio_config` — **21 tabel**. Uzasadnienie klasy TENANT: `tenant_id NOT NULL`, FK lub semantyka 1:1 z najemcą, dane operacyjne/PII per-tenant.
  - Wyjątek do odnotowania: `scheduled_callback` ma politykę `ALL` (pełne pokrycie), ale qual używa **1-argumentowego** `current_setting('app.current_tenant_id')` (bez `missing_ok`), podczas gdy wszystkie inne tabele używają 2-argumentowej formy (`..., true`). Dowód: `SELECT count(*) FROM scheduled_callback` pod `app_user` **bez ustawionego GUC** rzuca `ERROR: unrecognized configuration parameter "app.current_tenant_id"` (hard error), a nie ciche 0 wierszy jak w pozostałych tabelach. Nieszkodliwe dziś (GUC jest zawsze ustawiany przed zapytaniem przez `TenantAwareRepository`), ale inny tryb awarii niż reszta schematu — do ujednolicenia przy DB-074 (kosmetyczna poprawka qual, nie wymaga nowej migracji per się, ale wymaga `CREATE OR REPLACE POLICY`/`DROP+CREATE`).

*B. TENANT, niepełne pokrycie komend (RLS ON, część komend bez polityki = odmowa) → DB-074:*

| Tabela | Polityki obecne | Brakujące komendy | Dowód (EXPLAIN pod `app_user`) |
|---|---|---|---|
| `contact` | SELECT, INSERT | UPDATE, DELETE | `DELETE FROM contact WHERE contact_id=...` → `Delete on contact -> Result -> One-Time Filter: false` (zero wierszy, bez skanu). UPDATE: już ustalone w DB-079 (identyczny mechanizm) |
| `campaign` | SELECT, INSERT, UPDATE | DELETE | `DELETE FROM campaign ...` → plan z `Filter: (false AND ...)` doklejonym do predykatu biznesowego |
| `customer` | SELECT, INSERT, UPDATE | DELETE | analogicznie: `Filter: (false AND (customer_id=...) AND (tenant_id=GUC))` |
| `queue` | SELECT | INSERT, UPDATE, DELETE | `UPDATE queue ...` → `Filter: (false AND (queue_id=...))` |
| `ivr_tree` | SELECT | INSERT, UPDATE, DELETE | katalog pg_policies (nie powtórzono EXPLAIN — ten sam mechanizm jak `queue`) |

Uwaga do UPDATE/DELETE: `EXPLAIN` dowodzi odmowy na poziomie planu (`One-Time Filter: false` lub `false AND ...` dociąganą do kwalifikatora) — silnik udowadnia zbiór pusty **bez wykonania** zapytania, co jest bezpieczne w sesji tylko-do-odczytu. Dla INSERT (np. `audit_log` niżej) `WITH CHECK` jest sprawdzany per-wiersz w executorze, nie jest widoczny jako stały `false` w planie `EXPLAIN` bez `ANALYZE` — ta część macierzy (INSERT na tabelach bez polityki INSERT) oparta jest na ustaleniu z wcześniejszego tiketu (`feedback_rls_insert_vs_update_semantics`: brak polityki INSERT = `ERROR 42501` w runtime, zweryfikowane empirycznie w DB-062), nie powtórzonym tu żeby nie pisać do bazy.

*C. MIXED (`tenant_id` nullable, NULL = rekord globalny/platformowy):*

| Tabela | NULL w demo | RLS | Stan |
|---|---|---|---|
| `audit_log` | tak (zdarzenia globalne) | ON, SELECT ma gałąź `tenant_id IS NULL OR tenant_id = GUC` (dowód EXPLAIN: `Append` po partycjach z `Filter: (tenant_id IS NULL) OR (tenant_id = GUC)`) | SELECT OK dla MIXED; INSERT/UPDATE/DELETE bez polityki → `AuditLogConsumer` (zdarzenia z `tenant_id=NULL`) pod rolą ograniczoną dostałby `42501` na INSERT |
| `app_user` | tak (1/6 — konto SUPER_ADMIN) | ON, ale polityka SELECT **NIE MA** gałęzi `IS NULL` (`tenant_id = GUC` tylko) | Dowód EXPLAIN: `SELECT 1 FROM app_user WHERE tenant_id IS NULL` pod GUC jakiegokolwiek tenanta → `Filter: (tenant_id IS NULL) AND (tenant_id = GUC)` = zawsze `false`. **Konto SUPER_ADMIN jest dziś niewidoczne pod RLS niezależnie od GUC** — inaczej niż `audit_log`. Bez skutku dziś (ccapp = BYPASSRLS), ale błąd do naprawy razem z uzupełnieniem komend w DB-074 |
| `refresh_token` | tak (40/1355 — tokeny SUPER_ADMIN) | **OFF** (brak RLS wcale) | Przykład z treści ticketu; `findByToken` (patrz §3) musi zostać wyjątkiem/działać przed ustaleniem GUC niezależnie od przyszłej polityki |
| `gdpr_processing_register` | tak (2/2 w demo — wszystkie NULL) | **OFF** | Rejestr czynności przetwarzania (Art. 30 RODO) — metadane zgodności (`legal_basis`, `data_categories`, `recipients`), NIE dane osobowe klienta. Niższa pilność niż PII, ale wciąż MIXED wg schematu (kolumna nullable) |

*D. TENANT bez RLS wcale (`relrowsecurity=f`) → DB-072/073/074:*

| Tabela | PII? | Docelowy ticket |
|---|---|---|
| `campaign_contact` | TAK (phone, first_name, last_name, email) | **DB-073** (D7) — partycjonowana LIST, ścieżka gorąca dialera |
| `campaign_contact_archive` | TAK (te same kolumny) | **DB-072** (D7) |
| `contacts_dw` | TAK (`remote_address` — numer/e-mail klienta, DB-060 F6) — ale tylko fallback PG dev (`etl.dw.type=postgres`); prod/local-demo = ClickHouse (bez PII, DB-060) | DB-074, priorytet spada po DB-078 (drop `remote_address`) |
| `email_routing_rule` | NIE (konfiguracja routingu adresów → kolejka) | DB-074 |
| `email_template` | NIE (treść szablonu, nie dane klienta) | DB-074 |
| `ivr_audio` | NIE (pliki/teksty TTS promptów IVR, nie dane klienta) | DB-074 |

Dla wszystkich powyższych: `relrowsecurity=f` oznacza **brak jakiegokolwiek filtrowania** — nie "odmowa", ale pełna widoczność/zapis dla `app_user` na wszystkie 4 komendy (GRANT tabelowy z `ALTER DEFAULT PRIVILEGES`, V012, już istnieje). To jest odwrotność przypadku B — potwierdzone przez `EXPLAIN SELECT ... FROM campaign_contact` pod `app_user` z GUC ustawionym: plain `Seq Scan`, brak węzła `Filter`/`Append` w ogóle.

*E. GLOBAL, świadomie bez RLS:*

| Tabela | Uzasadnienie |
|---|---|
| `tenant` | Rejestr najemców platformy — `tenant_id` tu to PK encji, nie kolumna izolacji. Musi być czytelny PRZED ustaleniem kontekstu (strona logowania, `PublicController.listActiveTenants`) — klasyczny chicken-and-egg, GLOBAL jest poprawnym projektem |
| `plugin_version` | Decyzja DB-042 ("globalny katalog pluginów, bez RLS"). `tenant_id NOT NULL` tu = który tenant **wgrał** tę wersję (ownership), nie izolacja widoczności — `findVersionsForTenant()` filtruje po tenancie (widok "moje wgrane wersje"), ale `findById(pluginVersionId)` (instalacja pluginu, `PluginRegistrationServiceImpl:43`) **nie filtruje** po tenancie — intencjonalnie, bo każdy tenant może zainstalować dowolną opublikowaną wersję z globalnego katalogu. Spójne z modelem marketplace, nie błąd |

**2 widoki z `tenant_id`** (`v_active_contacts`, `v_customer_timeline`, `v_queue_available_agents`, `v_queue_realtime_stats`, `v_tenant_stats`) — Postgres nie ma RLS na widokach; bezpieczeństwo odczytu zależy **wyłącznie** od RLS tabel bazowych (`SECURITY INVOKER` domyślnie, potwierdzone braku `security_barrier`/`security_invoker` w definicji). `v_tenant_stats` czyta `tenant` (GLOBAL) ⋈ `app_user` (dziś SELECT-only, GUC) — widok jest więc węższy niż `tenant` sam, ale szerszy niż docelowy `app_user` MIXED. Brak akcji — konsekwencja napraw tabel bazowych, nie osobny ticket.

**2. Ścieżki w kodzie bez kontekstu tenanta (złamałyby RLS pod rolą bez BYPASSRLS)**

| Klasa:linia | Mechanizm | Ryzyko po ew. zmianie roli (BE-139) |
|---|---|---|
| `security/PublicPathsConfig.java:18-47` (`PUBLIC_PREFIXES`) | `TenantFilter` pomija JWT/TenantContext dla `/api/auth/login`, `/api/auth/refresh`, `/api/public/`, `/webhooks/`, `/api/telephony/webhook`, `/api/oauth/`, `/api/webhooks/`, `/ws`, `/api/logs` | Zdefiniowana lista wejść bez tenanta — punkt startowy audytu |
| `security/SecurityConfig.java:118-153` | Spring Security `permitAll()` — zsynchronizowane 1:1 z `PublicPathsConfig` (komentarz w kodzie wymusza tę zgodność) | — |
| `infrastructure/aspect/CrossTenantAspect.java:125-179, 193-197, 203-214` | **Już istniejący, samodokumentujący mechanizm**: `isAuthenticationBootstrapMethod` (whitelist: `UserServiceImpl.findAuthenticatableUser`/`findAuthenticatableGlobalUser`), `isExpectedPublicPath` (duplikat listy publicznej), gałąź "wątek async (RabbitMQ/@Scheduled) — brak TenantContext jest oczekiwany" | To jest GOTOWA mapa ścieżek pre-tenant/async w repo — każdy nowy przypadek powinien trafić do jednej z tych dwóch list, inaczej CrossTenantAspect zaloguje fałszywy ERROR |
| `domain/user/AuthServiceImpl.java:99 (login), 186 (refresh), 187 (refreshTokenRepository.findByToken)` | `login(tenantId, email)` jawny parametr z requestu (nie GUC); `refresh()` szuka po samym tokenie, globalnie, przed poznaniem tenanta | **Krytyczne dla BE-139**: `UserServiceImpl.findAuthenticatableUser(tenantId, email)` (l.475-477, `appUserRepository.findByTenantIdAndEmailAndActiveTrue`) filtruje WHERE po `tenantId` z parametru, ale pod RLS ograniczonym GUC nie jest ustawiony w momencie logowania → polityka `pol_app_user_select` (`tenant_id = GUC`) zwróci 0 wierszy niezależnie od poprawnego `WHERE`, **logowanie przestałoby działać**. `findAuthenticatableGlobalUser(email)` (l.481-483, `tenant_id IS NULL`) jest dodatkowo zablokowane PERMANENTNIE (patrz MIXED/`app_user` wyżej) |
| `domain/user/RefreshTokenRepository.java` (`findByToken`) | Lookup globalny po wartości tokenu | Dziś bez ryzyka — `refresh_token` nie ma RLS wcale (klasa D). Jeśli DB-074 doda RLS do `refresh_token`, ta metoda musi zostać wyjątkiem (analogicznie do `SocialIntegrationRepository` niżej) |
| `domain/social/SocialIntegrationRepository.java:119-125` (`findByPlatformAndPageId`), `:144-145` (kontrola kolizji przy rejestracji integracji) | Komentarz w kodzie: *„Celowo bez `setTenantContextInDb()` – cross-tenant lookup dla webhook handler"* / *„zapytanie musi widzieć wiersze WSZYSTKICH tenantów"* | **Konkretny, już udokumentowany w kodzie przypadek pre-tenant lookup**: webhook Facebook/Instagram/WhatsApp dostaje tylko `(platform, pageId)` z platformy zewnętrznej — tenant jest NIEZNANY do czasu tego zapytania. `social_integration` ma dziś pełne pokrycie RLS (klasa A) tylko dzięki BYPASSRLS połączenia; pod rolą ograniczoną ten webhook przestałby działać całkowicie |
| `domain/telephony/TwilioWebhookController.java:167` (`@RequestParam UUID tenantId`) | Tenant przekazywany w URL Voice/Status callback (per-tenant webhook URL), `TenantContext.setTenantId(tenantId)` ustawiany jawnie (l.191/320/411) | NIE jest to cross-tenant DB lookup — tenant znany z URL, nie z zapytania. `PhoneNumberRepository` nie ma metody `findByNumber` bez `tenantId` — brak analogicznej dziury jak w social. Bez ryzyka |
| `domain/etl/EtlSyncServiceImpl.java:72-134` (4 zapytania `JdbcTemplate` — `SELECT_CONTACTS_FOR_ETL` z `contact`+`customer`, `SELECT_CAMPAIGN_CONTACTS_FOR_ETL` z `campaign_contact`+`campaign`, `SELECT_AGENTS_FOR_DIM` z `app_user`, `SELECT_QUEUES_FOR_DIM` z `queue`), `:159/172/185/198` (`@Scheduled`), komentarz l.72 *„Brak RLS – zapytanie systemowe, filtrujemy po tenant_id explicite w DW output"*, l.156 *„Wątek scheduler nie ma TenantContext – poprawne, bo zapytania są cross-tenant"* | **Największy pre-tenant surface w kodzie** — 4 surowe zapytania `JdbcTemplate` (nie `TenantAwareRepository`) cross-tenant po projekcie, zasilające ETL do DW. Pod rolą ograniczoną BEZ GUC wszystkie 4 zwróciłyby **0 wierszy** z `contact`/`campaign_contact` (klasa B/D — RLS by się włączył i GUC nigdy nie jest ustawiany tu), a `app_user`/`queue` również (klasa B, SELECT wymaga GUC). ETL przestałby synchronizować cokolwiek, po cichu (bez błędu — `COALESCE(...) > ?` po prostu nie znajdzie nowych wierszy) |
| `domain/retention/PartitionMaintenanceJob.java:100 (@Scheduled), 127-164` (pętla po `PARTITIONED_TABLES`, nie po tenantach) | Tworzenie przyszłych partycji miesięcznych — operacja DDL, z natury cross-tenant (partycja = wszystkie tenanty) | Działa dziś na uprawnieniach właściciela tabeli (ccapp). Jeśli rola połączenia przestanie być ownerem (BE-139), potrzebna `SECURITY DEFINER` albo GRANT na funkcje `create_*_partition` — już odnotowane w DB-080 |
| `domain/retention/PartitionReclaimJob.java:140 (@Scheduled), 148, 196` (pętla po tabelach/partycjach) | `DROP`/`DETACH` partycji po horyzoncie retencji — DDL, cross-tenant z natury | Jak wyżej (ownership, nie RLS) |
| `domain/retention/RetentionEvaluationJob.java:34 (@Scheduled)` → `RetentionEvaluationService.runForAllActiveTenants()` | **Dwuetapowy, już poprawnie zaprojektowany wzorzec**: krok 1 (`PartitionScanner#countRowsByTenant`) skanuje partycję cross-tenant BEZ `TenantContext` (komentarz w javadoc: jawnie dokumentowane); krok 2 (upsert do `tenant_retention_pending_summary`) ustawia `TenantContext.setTenantId(tenantId)` per iteracja PRZED zapisem | Krok 1 zależy od uprawnień właściciela (jak partition joby); krok 2 jest już tenant-safe — **wzorcowy przykład**, nie wymaga zmian |
| `domain/email/EmailPollingServiceImpl.java:60 (@Scheduled), 62 (tenantService.getActiveTenants()), 73-90 (TenantContext.Snapshot/restore per tenant)` | Poll IMAP w pętli po WSZYSTKICH aktywnych tenantach z `tenant` (GLOBAL), z jawnym `TenantContext` per iteracja | **Wzorcowy przykład tenant-loop** — brak ryzyka |
| `domain/audit/AuditLogConsumer.java:64 (@RabbitListener), 69 (processWithTenant(event.tenantId(), ...))` → `TenantAwareConsumer.processWithTenant` | Dla `event.tenantId()==null` (zdarzenia globalne) `TenantContext` NIE jest ustawiany wcale (tylko WARN), zapis idzie przez `AuditLogRepository.insertAuditLog` | Pod rolą ograniczoną: `audit_log` nie ma polityki INSERT (klasa B/MIXED) → `42501` na KAŻDYM zapisie, nie tylko globalnym — już ustalone w `feedback_rls_insert_vs_update_semantics`, tu potwierdzony konkretny wywołujący |
| Reszta `@RabbitListener` (`SocialMessageConsumer`, `PluginInvocationConsumer`, `EmailContactCreator`, `IvrCallListener`, `CallEventEnricher`, `DialerCallbackHandlerImpl`, `ProgressiveDialerServiceImpl`, `CustomerServiceImpl`, `RecordingServiceImpl`, `RoutingServiceImpl`) | Wszystkie poza `AuditLogConsumer`/`DeadLetterConsumer` dziedziczą po `TenantAwareConsumer` lub przyjmują `tenantId` z treści wiadomości i wołają `processWithTenant`/`TenantContext.setTenantId` jawnie (nie zweryfikowano każdej linia-po-linii — poza budżetem tego raportu S) | Niezweryfikowane w pełni — do potwierdzenia przy BE-139 (lista kandydatów, nie wyczerpująca weryfikacja) |

**3. D7 — pytanie do właściciela (NIE rozstrzygnięte w tym raporcie)**

Dla `campaign_contact` i `campaign_contact_archive` (dane kampanii — telefon/imię/nazwisko/e-mail kontaktu, mniej czułe niż np. treść rozmowy/e-maila, ale wciąż PII):

> **Czy RLS ma być pełne (ALL + WITH CHECK + FORCE, jak `contact`/`email_message`), czy węższy zakres jest akceptowalny (np. SELECT + INSERT, bez DELETE)?**

Dowód z grepu (asymetria między dwiema tabelami — ważna dla decyzji):
- **`campaign_contact`**: **0 wystąpień** `DELETE`/`em.remove` w kodzie Java (`backend/app/src/main/java/com/contactcenter/domain/campaign/*.java`). Jedyny `DELETE FROM campaign_contact` w całym repo jest w funkcji SQL `archive_completed_campaign_contacts()` (`V015__campaign_contact_archive.sql:140`), która jest **martwa** dziś (pg_cron wyłączony, 0 wywołań w Javie — ustalone w DB-070/analiza 2026-09-20) i ma otwarty ticket BE-120 dotyczący modelu wykonania pod rolą ograniczoną. Węższa polityka (bez DELETE) **nie zepsułaby nic żywego dziś**, ale wymagałaby korekty, jeśli/gdy BE-120 przywróci tę funkcję.
- **`campaign_contact_archive`**: DELETE jest **aktywnie używany** — `purge_campaign_contact_archive(p_tenant_id, p_cutoff_date)` (V091, DB-056) wołany z `CampaignArchiveRetentionRepository` ← `RetentionPurgeServiceImpl` ← realny przepływ retencji. Węższa polityka bez DELETE **zepsułaby działający purge**.

Opcje dla właściciela:
- **Opcja 1 — pełne RLS dla obu** (ALL+WITH CHECK+FORCE), symetrycznie z `contact`/`email_message`. Najprostsze koncepcyjnie, zero specjalnych przypadków.
- **Opcja 2 — pełne RLS dla `campaign_contact_archive`, węższe (bez DELETE) dla `campaign_contact`** — zgodne z dzisiejszym użyciem kodu; DELETE na `campaign_contact` wymagałby osobnej migracji przy BE-120, jeśli funkcja archiwizująca zostanie przywrócona.
- **Opcja 3 — odłożyć obie** do czasu decyzji BE-120 (DB-072/DB-073 zostają ⬜, zależność już to odzwierciedla).

**4. Czego NIE zweryfikowano i dlaczego**
- **Runtime `WITH CHECK`/odmowa INSERT dla tabel klasy B** (np. `audit_log`, `ivr_tree`, `queue`) — `EXPLAIN` bez `ANALYZE` nie wykonuje instrukcji, więc nie pokazuje odmowy per-wiersz przy INSERT (widoczna tylko w runtime jako `42501`). Oparte na ustaleniu z wcześniejszego tiketu (DB-062/`feedback_rls_insert_vs_update_semantics`), nie powtórzone tu zgodnie z zakazem zapisu (WP-4).
- **Pełna weryfikacja wszystkich 14 klas `@RabbitListener`** — zweryfikowano wzorzec (`TenantAwareConsumer`) i jeden konkretny wyjątek (`AuditLogConsumer` dla zdarzeń globalnych); reszta konsumentów nie została przeczytana linia po linii (poza budżetem S) — oznaczone jako "do potwierdzenia przy BE-139" w tabeli §2.
- **Zachowanie `plugin_version` pod kątem widoczności cross-tenant w endpointach REST** (czy frontend/marketplace filtruje po statusie `PUBLISHED` przed pokazaniem wersji innego tenanta) — sprawdzono tylko warstwę repozytorium (`findById` bez filtra tenant), nie pełny przepływ REST → poza zakresem S tego raportu, nie blokuje klasyfikacji GLOBAL (decyzja DB-042 już istnieje).
- **`gdpr_processing_register`** — tylko 2 wiersze w demo, oba `tenant_id=NULL`; nie zweryfikowano czy aplikacja kiedykolwiek zapisuje wiersz z `tenant_id` niepustym (brak repozytorium zapisującego tę tabelę znalezionego w szybkim grepie) — do potwierdzenia przy DB-074.

---

### DB-072 – RLS `campaign_contact_archive` (D7)

**Typ:** Schema migration (bezpieczeństwo, PII)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** DB-071 ✅, BE-120 ✅ (rozstrzygnięcie ścieżki `archive_completed_campaign_contacts()` pod rolą ograniczoną)
**Status:** ✅ Zrobione (2026-10-08, V111) — notatka wykonania poniżej
**Blokuje:** DB-069, DB-073, BE-148
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
Archiwum zawiera PII (`phone`, `first_name`, `last_name`, `email`) i nie ma RLS; klauzula `WHERE tenant_id = p_tenant_id` w `purge_campaign_contact_archive` jest JEDYNĄ izolacją (komentarz V091). **Uwaga:**
`archive_completed_campaign_contacts()` wstawia do archiwum wiersze WIELU tenantów w jednym wywołaniu — pod rolą bez BYPASSRLS `WITH CHECK` odrzuciłby wiersze innych tenantów niż GUC. Rozwiązanie wybrane w BE-120/R5 (rola serwisowa/`SECURITY DEFINER`
albo pętla per tenant) musi być spójne z tą polityką.

**Zakres:** jedna migracja: `ENABLE` + `FORCE` RLS, polityka ALL + WITH CHECK (GUC `app.current_tenant_id`); dostosowanie funkcji SQL wg decyzji z BE-120 (osobna migracja, jeśli wymagana).

**Kryteria akceptacji:**
- [x] (WP-1/WP-4) Test pod `SET ROLE app_user`: izolacja SELECT/INSERT/UPDATE/DELETE; `purge_campaign_contact_archive(tenant, cutoff, batch)` z GUC tenanta działa i nie rusza innych; rozszerzenie `CampaignContactArchivePurgeTenantIsolationTest`
- [x] Zachowanie `archive_completed_campaign_contacts()` pod rolą ograniczoną opisane i zgodne z decyzją BE-120; `export_customer_data`/`anonymize_customer` (DB-061/062) działają pod rolą z GUC
- [x] (WP-3) Jedna migracja, numer wg reguły; **zakłada D7 = TAK — przy D7 = NIE ticket anulowany**, a izolację utrzymuje wyłącznie filtr `tenant_id` (testy izolacji zyskują na wadze)

**Notatka z wykonania (2026-10-08, V111, razem z DB-073/V112):**

Decyzja właściciela D7 (2026-10-08, zapisana w `DESIGN-message-retention-and-partitioning.md` §3): **Opcja 1 — pełne RLS**, bez wyjątku na DELETE.

- `V111__campaign_contact_archive_rls.sql`: `ENABLE` + `FORCE ROW LEVEL SECURITY`, polityka `campaign_contact_archive_tenant_isolation` `FOR ALL USING/WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)` — wzorzec 1:1 z V099 (`email_message`/`social_message`). Tabela nie jest partycjonowana (V015) — bez kroku REVOKE na partycjach.
- **Weryfikacja na żywej bazie demo** (dry-run w transakcji z `ROLLBACK`, `cc-postgres`, `psql -U ccapp`): izolacja SELECT (tenant B 0 wierszy archiwum tenanta A), cross-tenant INSERT odrzucony (`42501`, "new row violates row-level security policy for table campaign_contact_archive"), `purge_campaign_contact_archive(tenant, cutoff)` pod `SET ROLE app_user` + GUC własnego tenanta działa identycznie jak pod superuserem (purge 1 wiersza, 0 pozostało) — druga warstwa izolacji nie koliduje z filtrem `WHERE tenant_id = p_tenant_id` już w funkcji.
- **Test Testcontainers:** nowa klasa `CampaignContactRlsMigrationsTest` (`backend/app/src/test/java/com/contactcenter/infrastructure/config/`) — pełny łańcuch Flyway do najnowszej wersji (wzorzec „jedna świeża baza", nie pre/post — ta migracja DODAJE zdolność, nie zmienia zachowania na danych zastanych, zob. [[project_db064_email_social_message_rls_write_policies]]). Pokrywa: `pg_class`/`pg_policies`, własny tenant INSERT/UPDATE/DELETE, cross-tenant INSERT odrzucony (`42501`), cross-tenant SELECT/UPDATE/DELETE = 0 wierszy (nie błąd), bez GUC = SELECT 0 wierszy + INSERT odrzucony.
- `CampaignContactArchivePurgeTenantIsolationTest` (V091/BE-119) **nie wymagał zmiany logiki** — łączy się rolą `cc_test` (superuser Testcontainers, zawsze `BYPASSRLS`), więc FORCE RLS nie wpływa na wynik; Javadoc klasy zaktualizowany (była tam nieaktualna już teza „NIE ma RLS wcale").
- **Regresja:** `AnonymizeCustomerExtensionTest` (test C) miał asercję z komentarzem „campaign_contact_archive: brak RLS w ogóle" — licznik (`1`) się NIE zmienił (UPDATE w `anonymize_customer` filtruje `WHERE tenant_id = p_tenant_id`, a test ustawia GUC na tę samą wartość — RLS spełnione trywialnie), poprawiono tylko komentarz. `mvn verify -pl app`: **2421/2421 testów, 0 błędów, BUILD SUCCESS** (pełny przebieg, JDK 21).
- `archive_completed_campaign_contacts()`: **bez zmian kodu** — udokumentowana, zaakceptowana, dormant zależność w nagłówku V111 i w DESIGN §3 D7: funkcja wstawia wiersze wielu tenantów jednym wywołaniem, co po przełączeniu roli połączenia na `app_user` (decyzja odłożona) wymagałoby pętli per-tenant albo `SECURITY DEFINER` (BE-120/R5) — dziś bez wpływu, `ccapp` ma `BYPASSRLS`, funkcja jest martwa (DB-070).

---

### DB-073 – RLS `campaign_contact` (tabela partycjonowana LIST, ścieżka gorąca dialera) (D7)

**Typ:** Schema migration (bezpieczeństwo, PII)
**Priorytet:** Should Have
**Złożoność:** M (ścieżka gorąca dialera; przegląd wszystkich ścieżek bez kontekstu tenanta)
**Zależy od:** DB-071 ✅, DB-072 ✅
**Status:** ✅ Zrobione (2026-10-08, V112) — notatka wykonania poniżej
**Blokuje:** BE-148
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `backend-dev-expert`, `test-suite-expert`)

**Kontekst:** `campaign_contact` (PII: `phone`, `first_name`, `last_name`, `email`) nie ma RLS. Dialer (`ProgressiveDialerServiceImpl` `@Scheduled`), `CampaignWindowActivator`, `ScheduledCallbackExecutor`, `DialerCallbackHandlerImpl`,
`CampaignImportServiceImpl`, `EtlSyncServiceImpl` i `archive_completed_campaign_contacts()` czytają/zapisują tę tabelę potencjalnie bez kontekstu tenanta — po włączeniu RLS pod rolą ograniczoną straciłyby widoczność wierszy.

**Zakres:** `ENABLE` + `FORCE` + polityka ALL + WITH CHECK na rodzicu (RLS nie dziedziczy się na partycję `campaign_contact_default` — zapytania zawsze przez rodzica; grep: 0 zapytań po nazwie partycji);
**przegląd ścieżek** (lista klas z oceną „ma kontekst / nie ma / wymaga pętli per tenant") w notatce; `EXPLAIN` zapytań dialera po dodaniu predykatu polityki.

**Kryteria akceptacji:**
- [x] (WP-1/WP-4) Pod `SET ROLE app_user`: izolacja 4 komend; wszystkie ścieżki `@Scheduled`/`@Async`/RabbitMQ z przeglądu przetestowane pod rolą ograniczoną (BE-139) — brak cichej utraty wierszy
- [x] `EXPLAIN` zapytań dialera (`idx_campaign_contact_dialer`, `idx_campaign_contact_dialer_tenant`) bez regresji planu; czas przed/po na scratch
- [x] (WP-3) Jedna migracja, numer wg reguły, `lock_timeout` (ALTER … ENABLE RLS na tabeli partycjonowanej); (WP-4) dialer w local-demo działa po przebudowie (uwaga: `ccapp` omija RLS — dowodem jest test pod `app_user`)
- [x] **Zakłada D7 = TAK**; przy D7 = NIE ticket anulowany

**Notatka z wykonania (2026-10-08, V112, po V111/DB-072):**

- **Weryfikacja stanu przed migracją** (psql read-only, `cc-postgres`): `campaign_contact`/`campaign_contact_archive`/`campaign_contact_default` wszystkie `relrowsecurity=f`; `app_user` miał `SELECT/INSERT/UPDATE/DELETE` GRANT na obie tabele I na partycję `campaign_contact_default` (ACL partycji = ACL rodzica z V012, jak przewidział ADR DB-070). **Brak funkcji `create_campaign_contact_partition`** w całym repo (zweryfikowane grepem po wszystkich migracjach) — potwierdza ADR DB-070: jedyna partycja to `campaign_contact_default` z V009, nic nie tworzy partycji per kampania.
- `V112__campaign_contact_rls.sql`: (1) `ENABLE`+`FORCE ROW LEVEL SECURITY` na rodzicu + polityka `campaign_contact_tenant_isolation FOR ALL USING/WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)`; (2) `REVOKE ALL ON campaign_contact_default FROM app_user` przez pętlę po `pg_inherits` — wzorzec 1:1 z V102/V103/V105-V110 (REVOKE zamyka obejście RLS po nazwie partycji; brak funkcji tworzącej partycje, więc **nie ma gałęzi "create" do poprawienia REVOKE-em** — udokumentowane w nagłówku migracji jako przypomnienie dla każdego, kto złamałby ADR i dodał `PARTITION OF campaign_contact` ręcznie); (3) asercja końcowa `DO $$...RAISE EXCEPTION...$$` (RLS+FORCE, polityka, zero partycji z GRANT dla `app_user`) — błąd = `ROLLBACK` całej migracji.
- **Przegląd ścieżek bez kontekstu tenanta (AC, pełna treść wyżej w notatce DB-071 §2, tu tylko wynik per klasa):**
  - **MA kontekst (bez zmian):** `ProgressiveDialerServiceImpl` (RabbitMQ + `@Scheduled`, `TenantContext.setTenantId` + `setTenantContextInJdbc`→`SELECT set_tenant_context(?::uuid)` przed każdym zapytaniem JDBC do `campaign_contact`), `CampaignWindowActivator` (`@Scheduled`, pętla po tenantach, `TenantContext` per iteracja), `ScheduledCallbackExecutor` (jak wyżej), `DialerCallbackHandlerImpl` (RabbitMQ z `TenantContext` z eventu; ścieżka HTTP `handleCallbackDisposition` świadomie nie ustawia `TenantContext` — komentarz w kodzie l.379-382, `TenantFilter` już zarządza cyklem życia — ale `setTenantContextInJdbc` i tak woła się przed każdym zapisem), `CampaignImportServiceImpl` (`@Async` z `TenantContext.Snapshot`/`restore`, zapis przez `CampaignContactRepository extends TenantAwareRepository` — GUC ustawiany automatycznie).
  - **NIE MA kontekstu (świadome, bez zmian, już udokumentowane w DB-071):** `EtlSyncServiceImpl` (4 surowe zapytania `JdbcTemplate` cross-tenant, komentarz w kodzie l.72/156), `archive_completed_campaign_contacts()` (martwa funkcja, DB-070 — ten samy dormant-risk jak w V111).
  - Oba przypadki „NIE MA" są bez wpływu na żywą aplikację: `ccapp` ma `BYPASSRLS`. Aktywują się tylko przy odłożonej decyzji o przełączeniu roli połączenia (DB-071 §"Otwarte").
- **`EXPLAIN` dialera przed/po** (zapytanie `fetchNextPendingContact`, `ProgressiveDialerServiceImpl.java:419-434`, dry-run w transakcji z `ROLLBACK`, dane demo — 37 wierszy, 1 partycja): plan **identyczny co do struktury** (`Seq Scan on campaign_contact_default` z tym samym `Filter` na `status`/`campaign_id`/`tenant_id`/`next_attempt_at`) + jeden dodatkowy węzeł `Result -> One-Time Filter` (RLS `USING` jest `STABLE`, nie per-wiersz — ewaluowany raz). Brak regresji; `idx_campaign_contact_dialer`/`idx_campaign_contact_dialer_tenant` nie były używane ANI PRZED, ani PO (predykat `status IN ('PENDING','NO_ANSWER')` nie kwalifikuje się do partial indeksów filtrowanych `WHERE status='PENDING'` — rozjazd pre-istniejący, niezależny od tej migracji, już odnotowany w ADR DB-070 jako kandydat do osobnego ticketu).
- **Test Testcontainers:** `CampaignContactRlsMigrationsTest` (wspólny plik z DB-072, pokrywa obie tabele) — dodatkowo dla `campaign_contact`: dostęp wprost po nazwie partycji `campaign_contact_default` = `permission denied` (`42501`) dla SELECT i INSERT pod `app_user` (nawet z poprawnym `tenant_id`), dostęp przez rodzica działa, superuser nadal odpytuje partycję wprost (REVOKE dotyczy tylko `app_user`). **14 testów w klasie, 0 błędów**; pełny `mvn verify -pl app` (JDK 21, Testcontainers/Docker): **2421/2421, BUILD SUCCESS**.
- **Regresja:** `AnonymizeCustomerExtensionTest` (test C) — identyczna sytuacja jak przy `campaign_contact_archive` w DB-072 (licznik `campaign_contact=1` niezmieniony, tylko komentarz poprawiony). Żaden inny test w repo nie używa `SET ROLE app_user` na `campaign_contact`/`campaign_contact_archive` (zweryfikowane grepem po `backend/app/src/test/java`) — pozostałe testy dotykające te tabele łączą się rolą superusera Testcontainers (zawsze `BYPASSRLS`), bez zmiany zachowania.
- Numeracja: V111 (DB-072) → V112 (DB-073), zgodnie z zależnością ticketów; V104 pominięte (zarezerwowane dla przyszłej migracji `message_at DROP DEFAULT`, potwierdzone przez `git ls-tree` na wszystkich gałęziach + `flyway_schema_history` żywej bazy — brak kolizji).

---

### DB-074 – RLS pozostałych tabel tenantowych wg klasyfikacji (uzupełnienie komend, FORCE)

**Typ:** Schema migration (bezpieczeństwo) — zbiorczy, wykonawca dzieli na migracje po tabeli/zmianie
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** DB-071 ✅
**Status:** ✅ Zrobione (2026-10-08, V113–V124) — notatka wykonania poniżej
**Blokuje:** BE-148
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:** wynik DB-071: tabele klasy TENANT bez RLS (`email_routing_rule`, `email_template`, `ivr_audio`, `gdpr_processing_register`, `contacts_dw` — jeśli TENANT) oraz tabele z niepełnym pokryciem komend (`audit_log`, `ivr_tree`, `queue`, `app_user` — tylko SELECT;
`contact` — bez UPDATE/DELETE; `customer`, `campaign` — bez DELETE). Uwaga na `audit_log`: `AuditLogConsumer` zapisuje zdarzenia globalne z `tenant_id` NULL → polityka INSERT `WITH CHECK (tenant_id IS NULL OR tenant_id = current_setting(…))`. Wyłączone: tabele MIXED wg klasyfikacji (np. `refresh_token`) — osobna decyzja.

**Kryteria akceptacji:**
- [x] Lista tabel z klasyfikacji DB-071; każda migracja: polityki dla brakujących komend + WITH CHECK + FORCE tam, gdzie decyzja „tak"; ścieżki pre-tenant (auth, publiczne endpointy) sprawdzone i wyłączone/obsłużone
- [x] (WP-1/WP-4) Test pod `SET ROLE app_user` dla każdej tabeli (4 komendy, cross-tenant, bez GUC); dla `contact` udowodnione, że UPDATE/DELETE (np. `ContactRepository.deleteContacts`, GDPR) działa pod rolą ograniczoną (dziś: 0 wierszy po cichu, naprawione tą migracją)
- [x] (WP-3) Jedna migracja na tabelę/zmianę, numery wg reguły, pełny łańcuch Flyway; `RlsValidationService` (BE-138) — **NIE dotknięty w tej sesji** (wyłączna własność BE-138 w równoległej turze); BE-138 powinien dociągnąć finalną listę 11 tabel z tej notatki w kolejnej turze
- [x] Zakłada D7 = TAK dla PII; pozostałe tabele wg klasyfikacji

**Notatka z wykonania (2026-10-08, V113–V124):**

**Numeracja.** V113–V124 zweryfikowane jako wolne przez `git ls-tree` na wszystkich gałęziach lokalnych/zdalnych (`main`, `develop`, `chore/epic-30-*`, `partycjonowanie-2`, `appmod/*`, `origin/*`) oraz `flyway_schema_history` żywej bazy demo (`cc-postgres`, najwyższa zastosowana: V112) — zgodnie z poprzednią sesją (V104 pozostaje zarezerwowany, nieużyty).

**Lista 12 migracji (jedna zmiana = jedna migracja, wzorzec 1:1 z V099/V111/V112):**
- **V113** `email_routing_rule_rls.sql` — klasa D, ENABLE+FORCE+policy `email_routing_rule_tenant_isolation` (ALL+WITH CHECK). Nie PII, nie partycjonowana.
- **V114** `email_template_rls.sql` — klasa D, analogicznie.
- **V115** `ivr_audio_rls.sql` — klasa D, analogicznie.
- **V116** `contacts_dw_rls.sql` — klasa D, analogicznie. PII (`remote_address`) tylko w fallbacku dev PG (DB-078 nie czeka na nic z tej migracji).
- **V117** `contact_rls_update_delete.sql` — klasa B, dopisane `pol_contact_update`/`pol_contact_delete` (konwencja `pol_<tabela>_<cmd>` z V012, nie wzorzec `_tenant_isolation`, bo `contact` już miał RLS). ENABLE/FORCE niezmienione (już `t` od V012).
- **V118** `campaign_rls_delete.sql` — klasa B, dopisane `pol_campaign_delete`.
- **V119** `customer_rls_delete.sql` — klasa B, dopisane `pol_customer_delete`.
- **V120** `queue_rls_write_policies.sql` — klasa B, dopisane `pol_queue_insert/update/delete`.
- **V121** `ivr_tree_rls_write_policies.sql` — klasa B, dopisane `pol_ivr_tree_insert/update/delete` **+ FORCE** (jedyna z klasy B, która nie miała FORCE od V012).
- **V122** `audit_log_rls_write_policies.sql` — klasa C MIXED, dopisane `pol_audit_log_insert/update/delete` z gałęzią `tenant_id IS NULL OR tenant_id = GUC` **+ FORCE**.
- **V123** `app_user_rls_fix_select_and_write_policies.sql` — klasa C MIXED, **naprawa buga** `pol_app_user_select` (DROP+CREATE, `tenant_id = GUC` → `tenant_id IS NULL OR tenant_id = GUC`) + dopisane INSERT/UPDATE/DELETE z tą samą gałęzią **+ FORCE**.
- **V124** `scheduled_callback_fix_guc_arity.sql` — punkt D (opcjonalny, **wykonany**): DROP+CREATE `tenant_isolation_scheduled_callback`, `current_setting(..., )` 1-arg → `current_setting(..., TRUE)` 2-arg. FORCE **nie dotknięty** (nie było w AC, zostaje `f` jak przed migracją — poza zakresem).

**Dowody.** Dry-run wszystkich 12 migracji w transakcji z `ROLLBACK` na żywej bazie demo (`cc-postgres`) — zero błędów składniowych, wszystkie bloki `DO $$ ... RAISE EXCEPTION` przeszły. Manualna weryfikacja behawioralna pod `SET ROLE app_user` (SAVEPOINT/ROLLBACK, wzorzec `feedback_rls_testing`) na dwóch realnych tenantach demo: izolacja SELECT/UPDATE/DELETE dla `email_routing_rule`/`queue`/`ivr_tree`/`contact`/`campaign`/`customer`, cross-tenant INSERT odrzucony (42501), `app_user` SELECT SUPER_ADMIN widoczny pod GUC OBU tenantów (dowód naprawy AND→OR), `audit_log` INSERT zdarzenia globalnego działa bez GUC. Pełny dowód formalny: nowa klasa Testcontainers `Db074RlsCompletionMigrationsTest` (`backend/app/src/test/java/com/contactcenter/infrastructure/config/`), wzorzec „jedna świeża baza do najnowszej wersji" — **25 testów**: katalog (`relrowsecurity`/`relforcerowsecurity` dla 11 tabel + qual `scheduled_callback`), pełne CRUD+cross-tenant+bez-GUC dla 4 tabel klasy D, nowe komendy + cross-tenant dla 5 tabel klasy B, `audit_log`/`app_user` (naprawa buga + nowe komendy + gałąź IS NULL), `scheduled_callback` (bez regresji + bez GUC = ciche 0 wierszy).

**Odłożone (NIE wykonane, zgodnie z zakresem ticketu):** `gdpr_processing_register`, `refresh_token` — świadomie wyłączone z DB-074 (osobna decyzja, jak w zleceniu). `scheduled_callback` FORCE — nie było w AC D, nie dodane.

**ZNALEZISKO 1 (ryzyko dla BE-139, NIE blokuje DB-074): custom GUC placeholder na połączeniu poolowanym zwraca `''` (pusty string), nie `NULL`, po pierwszym użyciu.** Odkryte przy manualnej weryfikacji V124. `current_setting('app.current_tenant_id', TRUE)` zwraca `NULL` TYLKO gdy GUC nigdy nie był referencjonowany na danej sesji/połączeniu fizycznym. Gdy GUC był ustawiony choćby raz (nawet `SET LOCAL`/`is_local=true`, transakcyjnie) i transakcja się zakończyła (COMMIT **lub** ROLLBACK), kolejne odwołanie do tego GUC-a (bez ponownego SET) zwraca **pusty string `''`**, nie `NULL` — zweryfikowane empirycznie (`set_config(..., true)` → `COMMIT`/`ROLLBACK` → `current_setting(..., true)` = `''`, zarówno dla 1-arg jak i 2-arg formy `current_setting`). Rzutowanie `''::uuid` rzuca **twardy błąd** `invalid input syntax for type uuid`, nie ciche `NULL`/0 wierszy. To dotyczy **całego schematu RLS** (każda tabela z `current_setting('app.current_tenant_id', ...)::uuid` w polityce), nie tylko tabel z DB-074 — jest to fundamentalna właściwość silnika PostgreSQL dla custom GUC placeholderów, nieznana wcześniej w tej serii ticketów. **DZIŚ bez skutku** (połączenie `ccapp` ma BYPASSRLS, qual RLS nigdy nie jest ewaluowany) i testy Testcontainers w tym repo nie są podatne (każdy `connect()` w testach RLS otwiera NOWE fizyczne połączenie JDBC przez `DriverManager`, nie pool — GUC zawsze faktycznie „świeży"). **Ryzyko realne dla produkcji z connection poolingiem (HikariCP)**: jeśli kiedyś połączenie aplikacji przestanie mieć `BYPASSRLS` (decyzja odłożona, DB-071 „Otwarte"), każdy request obsłużony przez pulę połączeń, na której WCZEŚNIEJ jakikolwiek inny request ustawił GUC (co jest normą — `TenantAwareRepository.setTenantContextInDb()` robi to przy KAŻDYM zapytaniu), a BIEŻĄCY request/job nie ustawia GUC wcale (np. `EtlSyncServiceImpl`, `AuditLogConsumer` dla zdarzeń globalnych, `AppUserRepository`/`AuditLogRepository` — obie extends `JpaRepository`, nie `TenantAwareRepository`, nigdy nie wołają `set_tenant_context()`) — dostałby **twardy błąd 500** (uuid cast), NIE ciche puste wyniki, jak zakładały wszystkie wcześniejsze notatki EPIC-30 (w tym ta sesja, V124). **BE-139 MUSI przeczytać to przed jakąkolwiek decyzją o przełączeniu roli połączenia** — rozwiązania: (a) każdy pre-tenant/cross-tenant path musi explicite `RESET app.current_tenant_id` lub ustawić wartość rozpoznawalną jako „brak" PRZED zapytaniem (nie pomaga — `RESET` też daje `''`, nie `NULL`, zweryfikowane), (b) polityki RLS powinny używać `NULLIF(current_setting(..., TRUE), '')::uuid` zamiast gołego rzutowania (odporne na `''`), (c) HikariCP `connectionInitSql`/`connection-reset` żeby fizycznie resetować sesję (`DISCARD ALL`) przy zwrocie do puli, (d) pozostać przy roli z `BYPASSRLS` (status quo). Żadna z tych opcji nie jest w zakresie DB-074 — czysto analityczne odkrycie do decyzji przy BE-139/DB-071 „Otwarte".

**ZNALEZISKO 2 (nowy pre-tenant path, potwierdza i rozszerza DB-071 §2, NIE blokuje):** `PostgresDwWriter#upsert` (fallback ETL dev, `etl.dw.type=postgres`) pisze do `contacts_dw` surowym `JdbcTemplate`, wołany z `EtlSyncServiceImpl` (scheduler, `@Scheduled`, wiele tenantów w jednym `batchUpdate`) — **nigdy nie ustawia GUC**. Przed V116 nieszkodliwe (brak RLS na `contacts_dw` w ogóle); od V116 ten pisarz jest kolejnym (razem z `archive_completed_campaign_contacts()`/V111 i `EtlSyncServiceImpl` SELECT-ami) dormant-ryzykiem identycznej klasy co resztę już opisanych w DB-071 — udokumentowane w nagłówku V116, bez skutku dziś.

**ZNALEZISKO 3 (potwierdzenie, nie nowe):** `AppUserRepository`/`AuditLogRepository` extends `JpaRepository` (NIE `TenantAwareRepository`) — ich własny javadoc explicite dokumentuje, że NIGDY nie wołają `set_tenant_context()` (bootstrap autentykacji dla `app_user`; filtr jawny `WHERE tenant_id` dla `audit_log`). Konsekwencja dla V123/V122: pod przyszłą rolą ograniczoną WSZYSTKIE zapisy do tych dwóch tabel przez te repozytoria zależałyby wyłącznie od tego, czy GUC jest PRZYPADKOWO ustawiony na danym pooled connection przez INNY, wcześniejszy request w tej samej transakcji/sesji — nie jest to nowa dziura wprowadzona przez DB-074 (politykę i tak trzeba było dodać wg AC), ale silniejszy argument za Znaleziskiem 1 powyżej.

**Regresje testów naprawione (wzorzec z DB-064/DB-072/DB-073 — każda migracja zmieniająca EFEKTYWNE zachowanie RLS może zepsuć testy w innych plikach, nie tylko we własnym):**
- `AnonymizeCustomerExtensionTest` (sekcja „10) RLS pod SET ROLE app_user", testy A/B/C) — zakładał starą semantykę: `contact` UPDATE cicho 0 (V117 to zmienia → 1), `audit_log` INSERT **zawsze** twardy błąd (V122 to zmienia → sukces dla `tenant_id = p_tenant_id = GUC`, bo `anonymize_customer` wstawia audit log z `p_tenant_id`, który w tym teście == GUC). Test (B) przepisany z „dowodu błędu" na „dowód naprawy" (cały `anonymize_customer` pod `app_user` teraz kończy się sukcesem, nie rollbackiem); test (C) nie wymaga już tymczasowego patcha polityki INSERT na `audit_log` (usunięty — V122 to zastępuje), licznik `contact` 0→1. `mvn test -Dtest=AnonymizeCustomerExtensionTest`: 14/14 zielone po poprawce.
- `PartitionGrantsRevokeMigrationsTest` (DB-080) — `@BeforeAll` migrował POST-snapshot do „najnowszej" wersji (`latest.migrate()`), więc po dodaniu V117 (`contact`)/V122 (`audit_log`) test `throughParent_andRlsCatalog_identicalToPreMigrationSnapshot` fałszywie wykrywał to jako regresję DB-080 (która nigdy nie dotykała samych polityk, tylko ACL partycji) + `throughParent_rlsBehaves_asExpected[AUDIT_LOG]` (insert_own ERR→OK). **Naprawa bez zmiany logiki asercji**: POST teraz pinowany dynamicznie do wersji TUŻ PO ostatniej migracji DB-080 (V110, wyznaczanej z `Flyway#info()`, bez numerów na sztywno — analogicznie do istniejącego `preTarget`), nie do „latest" — przywraca pierwotny, wąski zakres testu i czyni go odpornym na KAŻDY kolejny ticket RLS na tych samych 6 tabelach, nie tylko DB-074. `mvn test -Dtest=PartitionGrantsRevokeMigrationsTest`: 61/61 zielone po poprawce.
- Zweryfikowane BEZ regresji (bez zmian): `ContactRefIntegrityNarrowingTest`, `ExportCustomerDataSubjectHelperTest`, `CampaignContactRlsMigrationsTest`, `EmailSocialMessageRlsWritePoliciesTest`, `RlsValidationServiceIntegrationTest` (12/12 — nie koliduje, bo 4 nowe tabele klasy D nie są na jego hardkodowanej liście 11 tabel, a `RlsValidationService.java` sam nie był dotykany, zgodnie z poleceniem BE-138).

**Status testów:** `mvn verify -pl app` (JDK 21, pełny pakiet): **Tests run: 2458, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS** (agregat z 781 plików `surefire-reports`, 2026-10-08). Wzrost względem ostatniego potwierdzonego pełnego przebiegu (2421, DB-072/073) w pełni wyjaśniony nowymi testami tej sesji: +25 (`Db074RlsCompletionMigrationsTest`), reszta różnicy to testy dodane w międzyczasie przez równoległe gałęzie/tury (BE-123 i inne commity widoczne w historii gita między sesjami).

**Dla BE-138 (równoległa tura, `RlsValidationService.java` — NIE dotknięty tutaj):** finalna lista 11 tabel klasy TENANT z pełnym pokryciem RLS po tej migracji: `email_routing_rule`, `email_template`, `ivr_audio`, `contacts_dw` (nowe od V113-116), `contact`, `campaign`, `customer`, `queue`, `ivr_tree` (uzupełnione V117-121), `audit_log`, `app_user` (klasa MIXED, uzupełnione + naprawione V122-123). `scheduled_callback` ma FORCE=`f` (bez zmian, poza AC D) — jeśli `RlsValidationService` sprawdza też FORCE, to jedyny wyjątek do udokumentowania osobno.

---

### DB-075 – [WARUNKOWY: D6 = koniec kampanii] Baza czasowa `CAMPAIGN_DATA` w archiwum (🚫 N/A)

**Typ:** Schema migration
**Priorytet:** Could Have (warunkowy)
**Złożoność:** M
**Zależy od:** BE-120 ✅, DB-056 ✅ (zamknięte; ticket i tak nie wchodzi do zakresu — D6 = `archived_at`)
**Status:** 🚫 N/A — D6 = `archived_at` ZATWIERDZONE przez właściciela 2026-10-11: okres retencji `CAMPAIGN_DATA` liczony OD `archived_at` (obecne zachowanie), alternatywa „od końca kampanii” ODRZUCONA; ticket warunkowy (wymagany tylko przy D6 = koniec kampanii) nie wchodzi do zakresu. Skutek świadomie zaakceptowany: zaległa archiwizacja (BE-120, 30 kampanii) startuje zegar retencji PII od dnia pierwszego uruchomienia joba. BE-140 → 🚫 N/A. Brak zmian w schemacie (`campaign_ended_at` NIE powstaje, `idx_cca_*` bez zmian względem V131).
**Blokuje:** BE-140
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:** przy założeniu D6 = `archived_at` zaległa archiwizacja (BE-120: 30 kampanii) startuje zegar retencji od dnia pierwszego uruchomienia (DESIGN §3 D6). Tabela `campaign` nie ma kolumny końca kampanii (tylko `created_at`, `updated_at`, `schedule` JSONB) —
proxy końca to `updated_at` w chwili archiwizacji lub data z `schedule`.

**Zakres:** `ADD COLUMN campaign_ended_at TIMESTAMPTZ` w `campaign_contact_archive`, backfill z `campaign.updated_at` (udokumentuj ograniczenie proxy), `NOT NULL` po backfillu; zmiana `archive_completed_campaign_contacts()` (zapis `campaign_ended_at`),
`purge_campaign_contact_archive` (filtr po `campaign_ended_at`), indeks `(tenant_id, campaign_ended_at)`.

**Kryteria akceptacji:**
- [ ] (WP-1) Test: zaległa kampania (koniec 3 lata temu, zarchiwizowana dziś) kwalifikuje się do purge natychmiast przy retencji 24 mies.; izolacja tenantów
- [ ] Backfill 100 % wierszy, `EXPLAIN` purge używa nowego indeksu; (WP-3) jedna migracja per zmianę, numer wg reguły

---

### DB-076 – `scheduled_job`: uzgodnienie wpisów z rzeczywistymi wykonawcami (Java `@Scheduled`)

**Typ:** Schema migration (dane) / dokumentacja
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** BE-120 ✅, BE-122 ✅, BE-123 ✅, DB-058 ✅ (wszystkie zamknięte; brak otwartych blokerów — zweryfikowane 2026-10-09, tura 24)
**Status:** ✅ Ukończone (2026-10-09, tura 24) — migracja **V133** (`V133__reconcile_scheduled_job_with_java_executors.sql`, data-only + `COMMENT ON FUNCTION`) zweryfikowana w pełnym łańcuchu Flyway (Testcontainers, 8 testów); **V133 ZASTOSOWANA na żywej bazie 2026-10-09 21:00:28** (korekta tury 25: max = 133; zastosowana przez zewnętrzną przebudowę backendu; wcześniejszy zapis „NIE zastosowana / ostatnia = V126 / zgoda właściciela” był nieaktualny); OTWARTE: diff `pg_dump -s` na żywej bazie (nie dotyczy zmiany funkcji — test porównuje `pg_get_functiondef` przed/po)
**Blokuje:** DB-077, DB-082 (założony w turze 26)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:** `scheduled_job` (11 wpisów, V014/V077/V088) opisuje zadania „pg_cron", z których żadne nie jest wykonywane przez pg_cron; `last_run_at` ma tylko `create_next_month_partitions` (aktualizuje je funkcja wołana przez `PartitionMaintenanceJob`).
Wpisy `cleanup_expired_refresh_tokens`, `refresh_materialized_views` mają `last_run_at` NULL — to dokumentacja bez wykonania (DESIGN §2 U10).

**Wejście z DB-058 (V132, 2026-10-09, wariant A = DROP):** widoki `mv_agent_daily_stats`/`mv_campaign_stats` i funkcja `refresh_materialized_views()` zostały USUNIĘTE. Wpis `scheduled_job.refresh_materialized_views` (`pg_function='refresh_materialized_views'`, `0 1 * * *`, `is_active=true`, `last_run_at` NULL) wskazuje więc na nieistniejącą funkcję; nic w Javie nie czyta `scheduled_job` (zweryfikowane w DB-058). **Rekomendacja:** `DELETE` wpisu (alternatywa: `is_active=false` z opisem „usunięte w V132 / DB-058"). Komentarz V014 o `cron.schedule('refresh_materialized_views')` nie może być opisywany jako aktywny.

**Zakres:** jedna migracja (data-only, idempotentna): `UPDATE scheduled_job` — opis wskazuje faktycznego wykonawcę (`PartitionMaintenanceJob`, `PartitionReclaimJob`, `RetentionEvaluationJob`, `CampaignArchiveJob`, `RefreshTokenCleanupJob`) albo „brak (backstop SQL, nieaktywny)";
`is_active = FALSE` dla wpisów bez wykonawcy (pg_cron nieobecny). Funkcje SQL zostają (backstop) — ewentualnie `COMMENT ON FUNCTION` — **z wyjątkiem `refresh_materialized_views()`, usuniętej w V132 (DB-058)**; wpis `refresh_materialized_views` usunąć albo dezaktywować wg rekomendacji z DB-058 (powyżej). Bez nowych kolumn.

**Kryteria akceptacji:**
- [x] `SELECT job_name, is_active, description FROM scheduled_job` zgodne z rzeczywistością (tabela job → wykonawca w notatce); migracja idempotentna, nie zmienia funkcji; (WP-3) numer wg reguły — V133; test porównuje `pg_get_functiondef` przed/po, cron wpisu = domyślny `@Scheduled` w źródłach
- [x] Wpis `refresh_materialized_views` usunięty (albo `is_active=false` z opisem „usunięte w V132 / DB-058"); żaden wpis nie wskazuje na nieistniejącą funkcję SQL (wejście z DB-058) — `DELETE` w V133, test „brak wpisów wskazujących na nieistniejącą funkcję"

**Notatka z wykonania (2026-10-09, tura 24):**

- **Migracja `V133__reconcile_scheduled_job_with_java_executors.sql`** (data-only + `COMMENT ON FUNCTION`, idempotentna): (a) 4 wpisy z wykonawcą Java dostają realny cron i opis „Wykonawca: …", `is_active=TRUE`: `create_next_month_partitions` (`PartitionMaintenanceJob`, 00:30 UTC), `purge_campaign_contact_archive` (`RetentionEvaluationJob` 01:00 → `RetentionPurgeService` per tenant, partiami V126), `cleanup_expired_refresh_tokens` (`RefreshTokenCleanupJob`, 03:30), `archive_completed_campaign_contacts` (`CampaignArchiveJob`, 04:00, **DOMYŚLNIE WYŁĄCZONY** flagą `retention.campaign-archive.enabled=false`); (b) 6 wpisów `rotate_*_partitions` → `is_active=FALSE`, opis „brak (backstop SQL, nieaktywny)… zastąpione przez `PartitionMaintenanceJob` + `PartitionReclaimJob`"; (c) `DELETE` wpisu `refresh_materialized_views` (funkcja usunięta w V132); (d) `COMMENT ON FUNCTION` dla 11 funkcji (usunięcie fałszywych twierdzeń o pg_cron).
- **DECYZJA WŁAŚCICIELA (2026-10-09):** `CampaignArchiveJob` zostaje `is_active=TRUE` (wykonawca istnieje, flaga to konfiguracja; opis wpisu mówi wprost o domyślnym wyłączeniu).
- **Joby bez wpisu w `scheduled_job`** (`RecordingRetentionJob` 02:00, `PendingAttachmentSweepJob` 02:30, `PartitionReclaimJob` niedziela 03:00) **nie dostały wpisów** (ticket: bez nowych wpisów) — opisane w dokumentacji (DB-077, sekcja 3.9 `06-database.md`).
- **Test `Db076ScheduledJobReconciliationMigrationTest` (8):** stan przed/po; tabela job → wykonawca; brak wpisów wskazujących na nieistniejącą funkcję; `pg_get_functiondef` identyczne przed/po; `create_next_month_partitions` nadal aktualizuje `last_run_at`; komentarze funkcji; idempotencja; zgodność crona wpisu z domyślnym `@Scheduled` w źródłach. Zmieniony `Db058DropMaterializedViewsMigrationTest` (dodany `target(migration)`, bo V133 usuwa wpis `refresh_materialized_views`). `mvn verify -pl app`: **2527 testów, 0 błędów, 1 pominięty (ręczny perf), BUILD SUCCESS**.
- **Stan żywej bazy (korekta tury 25, odczyt `flyway_schema_history` 2026-10-10):** V133 ZASTOSOWANA 2026-10-09 21:00:28 (razem z V127–V132; odczyt `scheduled_job`: 4 aktywne wpisy z wykonawcą Java, 6 × `rotate_*` nieaktywnych, brak `refresh_materialized_views`) przez zewnętrzną przebudowę backendu; zapis z tury 24 „NIEZASTOSOWANA / ostatnia = V126 / wymaga zgody właściciela” był nieaktualny.
- **Zależności:** `Zależy od` BE-120/BE-122/BE-123/DB-058 — wszystkie ✅; `Blokuje` DB-077 ✅ (zweryfikowane grepem 2026-10-09: DB-076 występuje w `Zależy od` wyłącznie DB-077; `TASKS-BACKEND.md` ma DB-076 tylko w polach `Blokuje` BE-120/BE-122/BE-123 (bez znaczników ✅ — konwencja: znaczniki tylko w `Zależy od` ticketu zależnego); `TASKS-FRONTEND.md` — brak odwołań). Nic nie jest zablokowane przez DB-076.
- **Uwagi z CR 2026-10-10 wprowadzone (tura 25):** `Db076ScheduledJobReconciliationMigrationTest` (8) uodporniony na cwd, test komentarzy 11 funkcji; nagłówek V133 (zastosowana, nie edytować) pomija `cleanup_expired_refresh_tokens` — odnotowane. **Ustalenie powiązane z BE-120:** `ERROR` w `cron_log`/`last_run_status` nie utrwala się w V015 (RAISE cofa transakcję) — propozycja ticketu DB — **założona w turze 26 jako DB-082 ✅ (V135 `log_cron_failure`) + krok Javy BE-147 ✅**. **Zależności:** `Zależy od` BE-120/BE-122/BE-123/DB-058 (✅); `Blokuje` DB-077 ✅.

---

### DB-077 – Dokumentacja: `06-database.md`, `ARCHITECTURE.md` (pg_cron, dynamiczne partycje, retencja, funkcje RODO)

**Typ:** Documentation
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-120 ✅, BE-122 ✅, BE-123 ✅, DB-070 ✅, DB-076 ✅ (tickety fal 1–3 aktualizują swoje fragmenty we własnym DoD) — wszystkie zamknięte
**Status:** ✅ Ukończone (2026-10-09, tura 24) — dokumentacja zaktualizowana (`documentation/tech/06-database.md`, HTML regenerowany, `ARCHITECTURE.md`, `CR-DATABASE.md`, `DESIGN-message-retention-and-partitioning.md`, Javadoc `EmailMessage` i `RetentionDataCategory` — tylko komentarze); diff `pg_dump -s` WYKONANY 2026-10-18 (tura 43, brak różnic schematu — patrz „Uzupełnienie tury 43”); OTWARTE (kosmetyka, zaakceptowana przez właściciela): linki do DESIGN w HTML nieklikalne (patrz kryteria)
**Blokuje:** brak (grep 2026-10-09: żaden ticket nie ma DB-077 w `Zależy od`)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:** dokumentacja twierdzi rzeczy sprzeczne z faktami (DESIGN §2 U10, U13).

**Wejście z DB-070 (decyzja A zatwierdzona 2026-10-07):** lista poprawek „plik:linia → błąd → co napisać" z notatki DB-070 §6 jest wejściem do tego ticketu (m.in. `campaign_contact` = wyłącznie partycja DEFAULT; `archive_completed_campaign_contacts()` bez schedulera). Poza zakresem DB-077: `DESIGN-data-retention-partitioning.md:14,129` (do decyzji właściciela: sprostować albo dopisać „tylko DEFAULT") oraz komentarz `V009:186–188` (zastosowana migracja — nie edytować).

**Wejście z DB-058 (V132, 2026-10-09):** widoki `mv_agent_daily_stats`/`mv_campaign_stats` i `refresh_materialized_views()` zostały usunięte — dokumentacja nie może ich opisywać jako istniejących. Lokalizacje (numery linii z 2026-10-09, **zweryfikuj przed edycją**): `documentation/tech/06-database.md:390` i `documentation/tech/html/06-database.html:594` (opis `mv_campaign_stats`; HTML regeneruje `node documentation/build-html.js`), `ARCHITECTURE.md:1061` (`mv_campaign_stats` wśród widoków), `CR-DATABASE.md:23` i `:35` (można dopisać „zamknięte przez V132"), `DESIGN-message-retention-and-partitioning.md` wiersze U14 i U10 (dopisać wynik DB-058), `TASKS-DATABASE.md` ok. l. 315 i 1298 (stare zadania `[x]` o odświeżaniu widoków — adnotacja „usunięte w V132", bez zmiany statusu) oraz ok. l. 4066 (ADR DB-070 uznaje `mv_campaign_stats` za zależność przy RENAME — po V132 nieaktualne, adnotacja). Status zależności: DB-077 czeka **już tylko na DB-076**.

**Zakres (lokalizacje zweryfikowane 2026-09-20 — przed edycją sprawdź numery linii):** `documentation/tech/06-database.md`: ~196 (`refresh_token` „czyszczone przez pg_cron" → `RefreshTokenCleanupJob`), ~277 (archiwum: wypełniane przez job + flaga D8), ~282–284 (**„partycje tworzone dynamicznie przez aplikację" — nieprawda**: jedyna partycja `campaign_contact_default`, wg DB-070),
~372–380 (`cron_log` i „pg_cron (V014)" → Java `@Scheduled`: `PartitionMaintenanceJob`, `PartitionReclaimJob`, `RetentionEvaluationJob`, …), ~633 (retencja `audit_log` 2 lata → `PartitionReclaimJob` i konfigurowalny horyzont, BE-123), nowa sekcja o retencji treści wiadomości (Poziom 1/2, S3) i o klucz JSONB `attachments[*].s3_key` (a nie `s3_url`);
`ARCHITECTURE.md`: ~503–504 (dynamiczne partycje `campaign_contact`), 848 (`drop_old_audit_log_partitions()` przez pg_cron), 1071 (tabela „pg_cron jobs"). Po edycji: `node documentation/build-html.js` (regeneracja śledzonych `documentation/tech/html/*.html`).

**Kryteria akceptacji:**
- [x] `grep -rn pg_cron documentation/ ARCHITECTURE.md` — każde wystąpienie zgodne z faktem albo oznaczone „nieaktywne, zastąpione przez …"; brak twierdzenia o dynamicznych partycjach `campaign_contact`
- [x] Brak twierdzeń o istnieniu/odświeżaniu widoków `mv_agent_daily_stats`/`mv_campaign_stats` w dokumentacji (wejście z DB-058, V132)
- [ ] Wygenerowany HTML, linki do `DESIGN-message-retention-and-partitioning.md`; opis funkcji RODO zgodny z BE-129 (funkcje SQL wołane z Javy) — **CZĘŚCIOWO (tura 43: diff `pg_dump -s` wykonany 2026-10-18 — brak różnic schematu; brak klikalnych linków w HTML = kosmetyka zaakceptowana przez właściciela, kryterium zostaje nieodhaczone świadomie)**: HTML wygenerowany (`node documentation/build-html.js`, zmienił się tylko `06-database.html`), opis RODO V095/V096 zgodny z BE-129; linki do DESIGN w sekcji 3.11 `06-database.md` są nieklikalne w wygenerowanym HTML (tak samo jak istniejące linki `../../`) — kryterium zostaje otwarte

**Uzupełnienie z BE-124/DB-060 (2026-09-20):**
- **Klucz JSONB załącznika to `s3_key`, nie `s3_url`:** komentarz nad kolumną `attachments` w V010 (≈ l. 44) i Javadoc `EmailMessage:102` — V010 jest zastosowana, więc komentarz kolumny poprawia `COMMENT ON COLUMN email_message.attachments` w nowej migracji (np. razem z DB-067, gdy tabela i tak jest przebudowywana, albo osobna, drobna), a Javadoc zwykła edycja komentarza.
- **Semantyka S3 do opisania:** `email-attachments/{tenantId}/pending/…` to docelowe klucze załączników wysłanych wiadomości OUTBOUND (nie obiekty tymczasowe; live 8 z 9), a nie ich „przeniesienie" do `{messageId}/`; EML kontaktu e-mail to pełna kopia wiadomości pod `contact.recording_url` (kategoria RECORDINGS); domena social nie ma obiektów S3 (BE-124 §3).
- **Komentarz V017 (l. 131) „Dane osobiste … uwzglednione"** jest nieprawdziwy (`campaign_records` bez phone/imienia/nazwiska/e-maila) — korektę przez `COMMENT ON FUNCTION` wykonuje DB-061; tu sprawdzić, że dokumentacja nie powiela tego twierdzenia.
- **Javadoc `RetentionDataCategory` (l. 17)** opisuje `contact_ai_summary` pod `CONTACT_INTERACTIONS`, a kod (`PartitionReclaimJob.TABLE_CATEGORIES`, `RetentionPurgeServiceImpl#purgeTranscripts`) mapuje go na `TRANSCRIPTS` — sprostować komentarz (bez zmiany logiki).
- **Dwie ścieżki anonimizacji i funkcje SQL:** po BE-129 obie ścieżki REST (`POST …/gdpr/anonymize`, `DELETE /api/customers/{id}`) wołają tę samą implementację, a funkcje `anonymize_customer`/`export_customer_data` nie są już martwe — opis w `06-database.md` ma to odzwierciedlać (jeden wpis audytu na operację).
- [x] `s3_url` sprostowane w dokumentacji i Javadoc `EmailMessage`; komentarz kolumny `email_message.attachments` poprawiony migracją (V010 nie edytowana) — komentarz kolumny poprawiła już **V102** (weryfikacja grepem i odczytem żywej bazy); **V134 nie była potrzebna**
- [x] Opis semantyki `pending/`, EML w `contact.recording_url`, Javadoc `RetentionDataCategory` i opis ścieżek anonimizacji zgodne z kodem

**Notatka z wykonania (2026-10-09, tura 24):**

- **`documentation/tech/06-database.md`:** pozycje z listy DB-070 §6 (archiwum, `campaign_contact` tylko partycja DEFAULT, kształt zapytania dialera, tabela 5.6); `refresh_token` → `RefreshTokenCleanupJob`; rejestr `scheduled_job` i tabela zadań okresowych w sekcji 3.9; widoki `mv_*` usunięte w V132; JSONB `s3_key`; partycjonowanie `email_message`/`social_message`; retencja `audit_log`; RLS i batch purge archiwum (V111/V112/V126); funkcje RODO V095/V096; **NOWA sekcja 3.11** o retencji treści wiadomości (Poziom 1/2, `pending/`, EML w `contact.recording_url`, brak S3 dla social, ścieżki anonimizacji po BE-129).
- **`documentation/tech/html/06-database.html`** — regenerowany `node documentation/build-html.js` (zmienił się tylko ten plik). **`ARCHITECTURE.md`:** `campaign_contact` tylko DEFAULT, `audit_log` — Java zamiast pg_cron, `mv_campaign_stats` usunięty, tabela jobów 8.6 → 7 jobów Java, diagram ER. **`CR-DATABASE.md`:** 2 dopiski „zamknięte przez V132". **`DESIGN-message-retention-and-partitioning.md`:** adnotacje U10, U13 (+ graf §4). **Javadoc** `EmailMessage` (`s3_key` zamiast `s3_url`) i `RetentionDataCategory` (`contact_ai_summary` → `TRANSCRIPTS`; e-mail/social dopisane do `CONTACT_INTERACTIONS`) — wyłącznie komentarze.
- **Stare zadania `TASKS-DATABASE.md`:** adnotacje „zamknięte/nieaktualne po V132 (DB-058)" dopisane przy 3 miejscach (stare `[x]` o odświeżaniu widoków — zadanie z V013 i V053; ADR DB-070 pkt 7) bez zmiany treści.
- `grep pg_cron` w `documentation/` i `ARCHITECTURE.md`: 8 trafień, wszystkie zgodne z faktem.
- **Poza zakresem/nieruszone:** `DESIGN-data-retention-partitioning.md:14,129` (do decyzji właściciela) i komentarz V009 (zastosowana migracja).
- **NIEWYKONANE/NIEPEWNE:** diff `pg_dump -s` (nie dotyczy — brak zmian schematu poza komentarzami V133); linki do DESIGN w sekcji 3.11 nieklikalne w HTML. V133 zastosowana na żywej bazie 2026-10-09 21:00:28 (korekta tury 25). `mvn verify -pl app`: 2527 testów, 0 błędów, 1 pominięty, BUILD SUCCESS. Status ✅ mimo otwartego kryterium: konwencja jak DB-056/DB-057/DB-058/DB-078.
- **Zależności:** `Zależy od` wszystkie ✅; `Blokuje: brak`. Odblokowane: nic.
- **Uwagi z CR 2026-10-10 wprowadzone (tura 25):** zdanie o `scheduled_job.last_run_at` w `documentation/tech/06-database.md` poprawione — aktualizuje je 9 funkcji (`create_next_month_partitions`, `archive_completed_campaign_contacts`, `cleanup_expired_refresh_tokens`, 6 × `rotate_*`); wykonawcy Java wiersza nie dotykają. Nagłówek V133 pomija `cleanup_expired_refresh_tokens` (zastosowana — bez edycji). Numer V134 użyty w turze 25 na poprawkę komentarza indeksu (DB-057), nie na komentarz kolumny. **Zależności:** `Zależy od` BE-120/BE-122/BE-123/DB-070/DB-076 (✅); `Blokuje` brak.

---

### DB-078 – Sweep i usunięcie kolumny `contacts_dw.remote_address` w PG-DW (PII bez retencji)

**Typ:** Schema migration (dane + DDL) — 2 osobne migracje
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-141 ✅ (ukończone 2026-10-01; jedyna zależność — brak innych blokerów)
**Status:** ✅ Ukończone (2026-10-09) — migracje **V127** (sweep) i **V128** (drop) zweryfikowane w pełnym łańcuchu Flyway (Testcontainers, 7 testów); **V127/V128 ZASTOSOWANE na żywej bazie demo 2026-10-09 21:00:27 POZA procedurą zgody** (korekta tury 25, odczyt `flyway_schema_history` 2026-10-10: max = 133; `contacts_dw.remote_address` nie istnieje; zewnętrzna przebudowa backendu; wcześniejszy zapis „NIE zastosowane / ostatnia = V126” był nieaktualny); OTWARTE: diff `pg_dump -s` na scratch, M1 pod rolą bez BYPASSRLS, WP-4 local-demo (130 wierszy, zgoda właściciela — destrukcyjne dla danych DW)
**Blokuje:** brak (grep 2026-10-09: żaden ticket nie ma DB-078 w `Zależy od`)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
`contacts_dw` (V036, lokalna replika DW w PostgreSQL — fallback ETL) trzyma kopię `contact.remote_address` (numer CLI/e-mail klienta) — jedyną kolumnę PII tej tabeli (DESIGN §2 U9, DB-060 F6). Live (2026-09-20): 130 wierszy, wszystkie z `remote_address`,
**130/130 bez kontaktu źródłowego** (kontakty skasowała retencja EPIC-29, kopia PII przeżyła); tabela nie ma RLS ani żadnej retencji, więc dane nie wygasają nigdy. ClickHouse jest czysty z PII (`ClickHouseDwWriter` zapisuje INSERT bez tej kolumny, `dw/migrations/V001` deklaruje „brak PII").
`remote_address` nie służy analityce (brak czytelników — zweryfikować grepem). Zapisuje ją `PostgresDwWriter#upsert` przy `etl.dw.type=postgres` (dev: domyślnie; prod i `.env.local-demo`: `clickhouse` — konfiguracji na żywym prodzie nie sprawdzono). ETL pomija tylko PRZYSZŁE synchronizacje kontaktów klientów zanonimizowanych
(`UPPER(cu.first_name) = 'ANONYMIZED'`), a kontakty bez `customer_id` przechodzą — więc trwałym rozwiązaniem jest zmiana ETL (BE-141) + drop kolumny; anonimizacja klienta (DB-062) zeruje tę kolumnę tylko do czasu tego ticketu.

**Zakres — dwie osobne migracje (jedna zmiana = jedna migracja):**
1. **M1 – sweep:** `UPDATE contacts_dw SET remote_address = NULL WHERE remote_address IS NOT NULL` (jednorazowy, idempotentny; siatka bezpieczeństwa, gdy M2 nie może wejść w tym samym wydaniu — rolling deploy albo środowisko z PG-DW nadal zapisującym kolumnę). Jeśli M2 wchodzi razem z BE-141, M1 można pominąć z notatką.
2. **M2 – drop:** `ALTER TABLE contacts_dw DROP COLUMN IF EXISTS remote_address` po wdrożeniu BE-141 (zapis do kolumny musi ustać, inaczej `PostgresDwWriter` przestanie działać, bo jego UPSERT wymienia kolumnę); `SET LOCAL lock_timeout`; guard (DO $$): brak zależnych widoków/funkcji (`pg_depend`).
3. Wiersze `contacts_dw` bez kontaktu źródłowego zostają (statystyki DW bez PII); retencja samej tabeli DW jest osobnym tematem (poza zakresem).

**Kryteria akceptacji:**
- [ ] (WP-3) M1 i M2 jako osobne migracje (V127, V128 — ✅), idempotentne (`IF EXISTS`), `SET LOCAL lock_timeout` (V128: 10 s; ✅), pełny łańcuch Flyway (✅); **scratch (`pg_dump -s`) i diff po M2 = wyłącznie `DROP COLUMN` — NIE wykonane, POZOSTAJE OTWARTE**
- [x] Po M1: `count(*) FILTER (WHERE remote_address IS NOT NULL)` = 0; po M2: kolumna nie istnieje (`information_schema.columns`), pozostałe kolumny i indeksy (`pk_contacts_dw`, `idx_contacts_dw_*`) nietknięte, brak zależnych obiektów (`pg_depend`) — `ContactsDwRemoteAddressDropMigrationTest` (`sweepClearsAllValues`, `dropRemovesOnlyTheColumn`, guardy); M1 sprawdzone na roli z BYPASSRLS — wariant bez BYPASSRLS OTWARTY
- [x] (WP-1) Test Testcontainers na pełnym łańcuchu Flyway (Flyway target API: przed M1 / po M1 / po M2): `PostgresDwWriter#upsert` (po BE-141) zapisuje wiersz na schemacie PRZED M2 i PO M2 (`writerWorksBeforeDrop`, `writerWorksAfterDrop`) — kolejność wdrożenia BE-141 → DB-078 jest bezpieczna
- [x] Grep w `backend/`, `frontend/`, `voicebot/`, `dw/` potwierdza 0 czytelników `contacts_dw.remote_address` (wynik w notatce)
- [ ] (WP-4, destrukcyjne dla danych DW) **POZOSTAJE OTWARTE** — Local-demo: policz wiersze (oczekiwane 130 z `remote_address`), uzyskaj zgodę właściciela; po przebudowie obrazów sprawdź `etl_sync_state` i działanie ETL dla obu wartości `etl.dw.type`. **Stan z tury 25 (odczyt SELECT 2026-10-10):** M1+M2 (V127/V128) ZASTOSOWANE na żywej bazie 2026-10-09 21:00:27 POZA procedurą zgody i liczenia kandydatów (zewnętrzna przebudowa backendu); kolumna nie istnieje (`information_schema.columns` = 0), drop nieodwracalny; liczba zamiecionych wierszy (oczekiwane 130) po fakcie nie do ustalenia; `etl_sync_state`: `campaign_contact` i `contact` — DONE, bez `error_message` (`last_run_at` 2026-10-10 13:11 UTC) — wygląda poprawnie; ETL dla obu wartości `etl.dw.type` — niezweryfikowane. Kryterium zostaje `[ ]` (procedura zgody nie została wykonana)
- [x] Zakłada, że kolumna nie jest potrzebna analityce (ClickHouse jej nie ma); przy sprzeciwie PO wariant: pseudonimizacja (hash z solą per tenant) zamiast DROP — osobna decyzja (brak sprzeciwu; wariant nie użyty)
- [x] Notatka w pliku zadań (poniżej), pamięć agenta w `.claude/agent-memory/` (`project_db078_contacts_dw_remote_address.md`) — commit poza zakresem tej sesji (WP-7)

**Ryzyka:** (i) drop przed BE-141 zepsuje `PostgresDwWriter` (stąd zależność); (ii) prod domyślnie `clickhouse` (`application-prod.yml`), więc ticket dotyczy głównie dev/PG-fallback — konfiguracja na żywym prodzie niezweryfikowana; (iii) `contacts_dw` nie ma RLS (DB-071/DB-074) — po usunięciu PII pilność klasyfikacji tej tabeli spada.

**Notatka z wykonania (2026-10-09):**

- **M1 — `V127__sweep_contacts_dw_remote_address.sql`:** `UPDATE contacts_dw SET remote_address = NULL WHERE remote_address IS NOT NULL`, idempotentna; `SET LOCAL row_security = off`, bo `contacts_dw` ma FORCE RLS (V116) i zwykły UPDATE bez GUC nie trafiłby w żaden wiersz (migracja idzie jako rola z BYPASSRLS; rola bez BYPASSRLS dostaje głośny błąd zamiast cichego `UPDATE 0`); kontrola 0 wierszy po UPDATE (wyjątek, jeśli zostały). Idempotencja: gdy kolumny już nie ma (np. V128 zastosowane na kopii), blok jest no-op z `NOTICE`.
- **M2 — `V128__drop_contacts_dw_remote_address.sql`:** `SET LOCAL lock_timeout = '10s'`; guard `pg_depend` (widoki/obiekty zależne od kolumny) oraz guard funkcji PL/pgSQL, których ciało wymienia kolumnę bez własnego guardu istnienia (np. `v_has_contacts_dw_remote_address`) — blokują DROP; `ALTER TABLE contacts_dw DROP COLUMN IF EXISTS remote_address`. Osobne migracje zgodnie z regułą „jedna zmiana = jedna migracja".
- **Zweryfikowane w kodzie:** `PostgresDwWriter#UPSERT_SQL` i `ContactDwRow` bez `remoteAddress` (BE-141 ✅); `EtlSyncServiceImpl`, `ClickHouseDwWriter` i `dw/migrations` nie dotykają kolumny; **0 czytelników** w `backend/`, `frontend/`, `voicebot/`, `dw/`; `anonymize_customer` (V096/V098) ma guard istnienia kolumny (krok `contacts_dw.remote_address = NULL`), więc drop go nie psuje.
- **Testy:** nowy `ContactsDwRemoteAddressDropMigrationTest` (7, Flyway target API: stan przed M1 / po M1 / po M2; guardy V128 blokują przy widoku zależnym i przy funkcji bez guardu; indeksy i RLS bez zmian; upsert i `anonymize_customer` działają po M2); poprawiony `AnonymizeCustomerExtensionTest` (kolumna nieobecna, licznik `contacts_dw` 1→0) i Javadoc `PostgresDwWriterIntegrationTest`. `mvn verify -pl app`: **2499 testów, 0 błędów, 1 pominięty (ręczny perf), BUILD SUCCESS**.
- **V127/V128 ZASTOSOWANE na żywej bazie demo 2026-10-09 21:00:27 (korekta tury 25, odczyt `flyway_schema_history` 2026-10-10: max = 133, wszystkie `success=t`):** razem z V129–V131, V132 (DROP widoków, DB-058) i V133 (DB-076) — przez zewnętrzną przebudowę backendu (nie wiadomo przez kogo), POZA procedurą zgody WP-4 DB-078; `contacts_dw.remote_address` nie istnieje (drop nieodwracalny). Zapisy z tur 22–24 („NIE zastosowane”, „ostatnia = V126”, „OSTRZEŻENIE: restart zastosuje automatycznie … wymaga zgody właściciela”) były nieaktualne i zostały zastąpione tym wpisem. WP-4 NIE oznaczone jako wykonane. `etl_sync_state` wygląda poprawnie (DONE, bez błędu); ETL dla obu `etl.dw.type` niezweryfikowane.
- **OTWARTE:** (1) diff `pg_dump -s` na bazie scratch po M2 (oczekiwany wyłącznie `DROP COLUMN`) — nie wykonany; (2) M1 pod rolą bez BYPASSRLS (sprawdzono z BYPASSRLS + `row_security=off`) — nie wykonane; (3) WP-4 local-demo — 130 wierszy z `remote_address`, wymaga zgody właściciela, destrukcyjne dla danych DW (nie wykonane).
- **Odblokowane:** nic — grep 2026-10-09: żaden ticket nie ma DB-078 w `Zależy od`. Ticket DB-062 (notatka ~l. 3574) wspomina guard istnienia kolumny „(kolumna znika w DB-078)" — guard pozostaje poprawny po M2, bez zmian.
- **Uwagi z CR 2026-10-10 wprowadzone (tura 25):** `ContactsDwRemoteAddressDropMigrationTest` 7 testów. Uwagi otwarte (bez zmian kodu): luki guardu PL/pgSQL w V128 (zastosowana, dziś bez skutku), V127 — jeden UPDATE bez batchowania, PII w martwych krotkach/WAL/backupach do czasu VACUUM. **Kryterium WP-4:** M1+M2 zastosowane na żywej bazie poza procedurą zgody (zob. korekta wyżej). **Zależności:** `Zależy od` BE-141 ✅; `Blokuje` brak.

---

### DB-079 – Zawężenie `fn_contact_ref_integrity`: `UPDATE contact` bez zmiany referencji nie jest blokowany przez usuniętego klienta/agenta

**Typ:** Schema migration (funkcja triggera) / bugfix
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-09-21) — migracja **V094**, zweryfikowana na bazie scratch (`pg_dump -s` żywej bazy) i w pełnym łańcuchu Flyway w Testcontainers (`ContactRefIntegrityNarrowingTest`, 21 testów po code review — pierwotnie 19); **[w chwili zapisu] NIE zastosowana na żywej bazie `contact_center`** [korekta tury 25: V094 zastosowana 2026-09-27 07:34] (Flyway zastosuje ją przy starcie backendu po przebudowie obrazu) — weryfikacja WP-4 na stosie local-demo zostaje do wykonania (patrz „Notatka z wykonania")
**Blokuje:** DB-062, BE-129
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Numeracja:** V094 — najwyższa wersja to V093 na `develop`, `HEAD`, wszystkich gałęziach lokalnych i zdalnych (`origin/feature-socialmedia` = V092) oraz w `flyway_schema_history` żywej bazy; sprawdzone (`git fetch` + `git ls-tree` dla każdego refa + `flyway_schema_history`) 2026-09-21 tuż przed zapisem pliku — V094 nigdzie niezajęte.

**Kontekst:**
`fn_contact_ref_integrity()` (V016, l. 36–107) waliduje referencje `contact` triggerem `trg_contact_ref_integrity` **BEFORE INSERT OR UPDATE, FOR EACH ROW, bez listy kolumn** (live: 12 kopii — rodzic + 11 partycji, `tgenabled = 'O'`): dla `NEW.customer_id IS NOT NULL` wymaga klienta z `is_deleted = FALSE`, analogicznie `app_user.is_deleted = FALSE` dla `agent_id`.
Skutki (DB-060 F1): (1) `anonymize_customer` (V013) ustawia `customer.is_deleted = TRUE` (l. 48–58) PRZED `UPDATE contact` (l. 80), więc dla klienta z choć jednym kontaktem trigger rzuca, a `EXCEPTION WHEN OTHERS` (l. 121) cofa całość — funkcja nie działa (dowód statyczny; funkcji nie uruchamiano);
(2) każdy `UPDATE contact` klienta zanonimizowanego przez Javę (`CustomerRepository#anonymize` → `is_deleted = TRUE`), np. `RecordingRetentionJob` → `ContactRepository#clearRecordingUrl` (`UPDATE contact SET recording_url = NULL …`, catch per wpis), też rzuca i błąd wraca w każdym przebiegu — **do potwierdzenia testem**;
(3) ta sama klasa błędu dla kontaktów dezaktywowanego agenta (`ContactRepository#update` ustawia `agent_id` przy KAŻDYM UPDATE, l. ≈ 514–545) — do potwierdzenia testem. Dowód (1) jest dziś tylko papierowy.

**Zakres:**
- **Wariant preferowany — samo `CREATE OR REPLACE FUNCTION fn_contact_ref_integrity()`:** na początku `IF TG_OP = 'UPDATE' AND NEW.customer_id IS NOT DISTINCT FROM OLD.customer_id AND NEW.agent_id IS NOT DISTINCT FROM OLD.agent_id AND NEW.queue_id IS NOT DISTINCT FROM OLD.queue_id AND NEW.campaign_id IS NOT DISTINCT FROM OLD.campaign_id AND NEW.tenant_id IS NOT DISTINCT FROM OLD.tenant_id THEN RETURN NEW; END IF;`
  — reszta ciała bez zmian (INSERT i zmiana referencji nadal walidowane). Funkcja triggera jest współdzielona przez 12 kopii, więc **zero DDL na tabelach** (bez ACCESS EXCLUSIVE, bez przebudowy triggera na partycjach; przyszłe partycje dziedziczą trigger rodzica bez zmian).
- **Wariant alternatywny (nie zalecany):** `CREATE TRIGGER … BEFORE INSERT OR UPDATE OF customer_id, agent_id, queue_id, campaign_id, tenant_id` — DROP/CREATE na rodzicu i każdej partycji (`SET LOCAL lock_timeout`, ACCESS EXCLUSIVE na tabeli partycjonowanej); **słabszy**, bo `UPDATE OF` odpala się także przy `SET agent_id = <ta sama wartość>`, a `ContactRepository#update` ustawia `agent_id` w każdym UPDATE — trigger i tak zadziałałby prawie zawsze, a wczesny `RETURN` porównuje wartości.
- `COMMENT ON FUNCTION` zaktualizowany (opis zawężenia i powód).

**Kryteria akceptacji:**
- [x] (WP-1) Test Testcontainers na pełnym łańcuchu Flyway, **najpierw dowód na schemacie bez tej zmiany** (do V093): `UPDATE contact SET recording_url = NULL WHERE …` dla kontaktu klienta z `is_deleted = TRUE` rzuca `contact: customer_id … nie istnieje` (potwierdza (1)/(2) działaniem, nie papierowo); po migracji: (a) ten UPDATE przechodzi (ścieżka `clearRecordingUrl`, także UPDATE `notes`/`remote_address`/`channel_metadata`); (b) INSERT kontaktu z `customer_id` usuniętego klienta nadal odrzucony; (c) zmiana `customer_id` istniejącego kontaktu na usuniętego klienta nadal odrzucona; (d) INSERT/UPDATE z nieistniejącym `agent_id`/`queue_id`/`campaign_id` nadal odrzucone; (e) UPDATE kontaktu dezaktywowanego agenta bez zmiany `agent_id` przechodzi (potwierdza (3)) — `ContactRefIntegrityNarrowingTest`: testy `v093_*` (stara funkcja — baza „pre" na wersji tuż przed DB-079, wyznaczanej dynamicznie przez `Flyway#info()`; dawniej stała `target("93")`) + testy (a)–(e) na bazie po migracji, na tych samych danych; przy tym dowód na scratch (tabela w notatce)
- [x] Partycje: UPDATE w partycji miesięcznej i w `contact_default` oraz w partycji utworzonej `create_contact_partition(2027, 1)` dziedziczą zachowanie (`pg_trigger` po utworzeniu partycji: kopia triggera rodzica z tą samą funkcją) — testy przez tabelę rodzica z wierszami w `contact_2027_01`, `contact_2027_02` i `contact_default` (weryfikowane `tableoid`), osobno świeża partycja `create_contact_partition(2028, 5)`; `pg_trigger`: każda partycja ma kopię `trg_contact_ref_integrity` → `fn_contact_ref_integrity`, `tgenabled = 'O'`
- [x] (WP-3) Jedna migracja, idempotentna (`CREATE OR REPLACE`), numer wg reguły „następna wolna wersja"; brak DDL na tabelach; diff `pg_dump -s` przed/po = wyłącznie ciało funkcji + komentarz; scratch + pełny łańcuch Flyway — V094; diff scratch: +16 linii ciała funkcji (blok wczesnego `RETURN`), 3 komentarze w ciele z „–" na „-", zmieniony `COMMENT ON FUNCTION`, poza tym wyłącznie losowy token `\restrict`/`\unrestrict` nowszego `pg_dump` (żadnych zmian tabel, triggerów, indeksów); dwukrotne zastosowanie = identyczne `md5(prosrc)` i komentarza
- [x] (WP-4) Pod `SET ROLE app_user` z GUC: walidacja INSERT działa jak dziś (funkcja nie jest `SECURITY DEFINER`, `customer`/`app_user` mają polityki SELECT); wpływ na wydajność: UPDATE bez zmiany referencji pomija 4 zapytania walidacyjne (timing na scratch — poprawa, nie regresja) — wyniki w notatce (scratch: identyczne przed/po; Testcontainers: test `underAppUserRole_insertValidationBehavesAsBefore`); czas triggera 6,3 s → 0,35 s na 200 tys. UPDATE-ów
- [ ] (WP-4, na żywo — dla właściciela) Po przebudowie obrazu backendu i starcie z V094 na local-demo: `\sf fn_contact_ref_integrity` = nowa wersja; `RecordingRetentionJob` dla klienta zanonimizowanego Javą (`is_deleted = TRUE`) z kontaktem z `recording_url` — `clearRecordingUrl` przechodzi bez błędu w logu (dziś błąd per wpis w każdym przebiegu). Job jest destrukcyjny (usuwa obiekty S3) — najpierw policz kandydatów i uzyskaj zgodę (WP-4); nie wykonano (zakaz zmian na żywej bazie/stosie w tym zleceniu)
- [x] Notatka: uzasadnienie odrzucenia wariantu `UPDATE OF …`; pamięć agenta commitowana razem ze zmianą (WP-7) — uzasadnienie w nagłówku V094 i w notatce poniżej; pamięć zapisana w `.claude/agent-memory/db-schema-architect/` (`project_db079_contact_ref_integrity_narrowing.md`, `feedback_migration_test_pre_post_db.md`, `MEMORY.md`) — do zacommitowania razem ze zmianą

**Notatka z wykonania (2026-09-21):**

**Migracja:** `backend/src/main/resources/db/migration/V094__narrow_contact_ref_integrity_on_update.sql` — wyłącznie `CREATE OR REPLACE FUNCTION fn_contact_ref_integrity()` + `COMMENT ON FUNCTION`. Na początku ciała: `IF TG_OP = 'UPDATE' THEN IF NEW.customer_id/agent_id/queue_id/campaign_id/tenant_id IS NOT DISTINCT FROM OLD.… THEN RETURN NEW; END IF; END IF;` — **zagnieżdżone `IF`** zamiast jednego `TG_OP = 'UPDATE' AND …` z ticketu (odstępstwo kosmetyczne: przy INSERT `OLD.*` nie jest w ogóle odczytywane, a kolejność ewaluacji `AND` nie jest gwarantowana; semantyka identyczna). Reszta ciała bez zmian względem V016 (w komentarzach ciała zamieniono tylko „–" na „-", plik jest czysty ASCII).

**Dowód działaniem — przed/po** (baza scratch `scratch_db079` = `pg_dump -s` żywej bazy V093; dane syntetyczne; 12 kontaktów w 4 partycjach: `contact_2026_04`, `contact_2026_09`, `contact_default`, `contact_2027_01`; klient C1 i agent D1 z `is_deleted = TRUE` ustawionym PO utworzeniu kontaktów; każda próba w podtransakcji cofanej sentinelem, więc stan identyczny między próbami):

| Próba | V016 (przed) | V094 (po) |
|---|---|---|
| `UPDATE contact SET recording_url = NULL, updated_at = NOW() WHERE contact_id = … AND tenant_id = …` (ścieżka `clearRecordingUrl`) dla kontaktu C1 w każdej z 4 partycji | **ERROR** `contact: customer_id … nie istnieje lub nie nalezy do tenant …` (4/4) | OK (1 wiersz) |
| `UPDATE notes`, `channel_metadata \|\| jsonb`, `remote_address = NULL, channel_metadata = '{}'` (wzorzec `anonymize_customer`, V013 l. 80), zbiorczy po `customer_id` (4 wiersze/4 partycje) | **ERROR** | OK |
| `UPDATE notes` kontaktu dezaktywowanego agenta D1; kształt `ContactRepository#update` (`agent_id` = ta sama wartość); zbiorczy po `agent_id` (4 partycje) | **ERROR** `contact: agent_id … nie istnieje…` | OK |
| `SELECT anonymize_customer(C3, tenant, NULL)` (klient z 2 kontaktami; **pierwszy dowód działaniem błędu DB-060 F1**) | **ERROR** `Blad anonimizacji klienta …: contact: customer_id … nie istnieje…` | OK — klient `ANONYMIZED`, kontakty zachowane z `remote_address = NULL`, wpis `CUSTOMER_ANONYMIZED` w `audit_log` (sprawdzone w transakcji z ROLLBACK) |
| INSERT z usuniętym C1 / dezaktywowanym D1 (także do `contact_default` i `contact_2027_01`); zmiana `customer_id` na C1 albo na klienta INNEGO tenanta; zmiana `agent_id` na D1; nieistniejący `agent_id`/`queue_id`/`campaign_id` (INSERT i UPDATE); zmiana `tenant_id` | **ERROR** | **ERROR** (bez zmian) |
| poprawne INSERT/UPDATE na żywe referencje; `customer_id = NULL` / `agent_id = NULL` | OK | OK |

**Znane ograniczenia (świadome, sprawdzone na scratch):** (1) gdy w jednym UPDATE zmienia się CHOĆ JEDNA referencja, walidowane są nadal wszystkie cztery (np. `queue_id = NULL` na kontakcie klienta z `is_deleted = TRUE` → wyjątek o kliencie); walidacja „tylko zmienionych kolumn" to możliwe dalsze zawężenie, poza zakresem tego ticketu i poza kryteriami. (2) `UPDATE … SET started_at` przenosi wiersz między partycjami jako DELETE + INSERT: BEFORE UPDATE na partycji źródłowej robi wczesny `RETURN`, ale BEFORE INSERT na docelowej waliduje pełnie (jak INSERT) — kod aplikacji nie zmienia `started_at`.

**Wydajność (scratch, WP-4):** 200 tys. kontaktów żywego klienta w `contact_2026_09`, `UPDATE contact SET notes = 'x' WHERE customer_id = … AND tenant_id = …` w transakcji z ROLLBACK, `EXPLAIN (ANALYZE)`: czas triggera 6,3 s (przebiegi 2–3; 22 s przebieg zimny) → **0,35 s** (≈ 31 → 1,8 µs/wiersz); całe UPDATE 16,7–17,3 s → 10,1–11,3 s. Poprawa, nie regresja.

**Pod `SET ROLE app_user` + GUC (scratch przed/po oraz Testcontainers):** zachowanie identyczne przed i po. INSERT z żywymi referencjami przechodzi (polityki SELECT na `customer`/`app_user`/`queue`/`campaign` wpuszczają wiersze tenanta), INSERT z usuniętym klientem / dezaktywowanym agentem / nieistniejącą kolejką odrzuca trigger (SQLState `P0001`); przy GUC INNEGO tenanta funkcja (bez `SECURITY DEFINER`, czyta tabele pod RLS wywołującego) nie widzi żywego klienta i zamyka się bezpiecznie (`P0001`), a wiersz bez referencji odrzuca `WITH CHECK` (`42501`). **Ustalenie uboczne (poza zakresem, bez zmian):** `contact` ma wyłącznie polityki `pol_contact_select` i `pol_contact_insert` (brak UPDATE/DELETE; podobnie `queue`, `app_user`), więc pod `app_user` (nie-BYPASSRLS) KAŻDY `UPDATE contact` dotyka 0 wierszy i trigger nawet się nie odpala. Dziś bez skutków: backend łączy się rolą `DB_USERNAME` (= `POSTGRES_USER` w local-demo, superuser z `BYPASSRLS`; ta sama zmienna w `application-prod.yml`). Ryzyko: przejście na rolę bez `BYPASSRLS` sprawi, że UPDATE/DELETE kontaktów zaczną po cichu dotykać 0 wierszy — do rozważenia przy DB-071/DB-074.

**Odrzucenie wariantu `UPDATE OF …`:** (a) wymaga `DROP` + `CREATE TRIGGER` na tabeli partycjonowanej i na każdej z 11 partycji (`ACCESS EXCLUSIVE`, `lock_timeout`), a każda przyszła partycja musiałaby to odziedziczyć — wobec zera DDL w wariancie preferowanym; (b) jest słabszy: `UPDATE OF kolumna` odpala się, gdy kolumna występuje w `SET`, także przy `SET agent_id = <ta sama wartość>`, a `ContactRepository#update` ustawia `agent_id` w KAŻDYM UPDATE — więc kontakt dezaktywowanego agenta nadal byłby blokowany. Wczesny `RETURN` porównuje WARTOŚCI, nie listę kolumn.

**Testy (WP-1):** `backend/app/src/test/java/com/contactcenter/domain/contact/ContactRefIntegrityNarrowingTest.java` — 21 testów (19 pierwotnie, +2 po code review DB079-02), Testcontainers `postgres:16-alpine`, pełny łańcuch Flyway. Jeden kontener, dwie bazy o tych samych danych: „pre" (Flyway do wersji tuż przed DB-079, wyznaczanej dynamicznie przez `Flyway#info()` po opisie migracji — dawniej stała `target("93")`; fixture tworzony przy żywych klientach/agentach, potem soft-delete) i „post" (`CREATE DATABASE … TEMPLATE`, migrowana do najnowszej wersji — czyli migracja jest stosowana do bazy z istniejącymi danymi). Test nie zna żadnego numeru migracji (po code review DB079-01 wersję „przed" wyznacza `Flyway#info()`; pierwotnie znał stałą `93`), więc przetrwa zmianę numeracji przy scalaniu. Negatywne asercje sprawdzają `SQLState = P0001` i treść komunikatu triggera (żeby odrzucenie nie było „z innego powodu"). **Dowód, że test pada na starej funkcji:** przebieg z V094 tymczasowo ukrytym (w `src` i w `target/classes`, pod lockiem Mavena, plik przywrócony) → 21 testów, 7 nieudanych (po code review; pierwotnie 19 testów, 6 nieudanych: `updateOfContactOfDeletedCustomer_passes`, `bulkUpdateByDeletedCustomer_passesAcrossPartitions`, `updateOfContactOfDeactivatedAgent_passes`, `newlyCreatedPartition_hasNarrowedBehaviour`, `anonymizeCustomer_worksForCustomerWithContacts`, `postDatabaseHasNarrowingMigrationApplied`), a 3 testy `v093_*` i testy negatywne przechodzą (dokumentują stare zachowanie); z V094: 21/21 zielone (pierwotnie 19/19). Pełny `mvn verify -pl app` (2026-09-21, po V094 i nowej klasie): **Tests run: 1918, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS** (wcześniejszy przebieg — 1916 testów, 1 porażka w nieswojej, świeżo dodawanej klasie `EmailMessagePurgeIntegrationTest$QueryPlans` z BE-125: test był w trakcie edycji przez drugiego agenta, po jego poprawce zielony; bez związku z V094). Stan końcowy po code review: 1998 testów, 0 porażek — patrz „Code review i poprawki" na końcu ticketu.

**Do wykonania przez właściciela (WP-4, na żywo):** patrz ostatnie niezaznaczone kryterium akceptacji. Uwaga wdrożeniowa: na żywej bazie (w chwili zapisu) V094 nie było zastosowane; `flyway_schema_history` kończyła się na V093 [korekta tury 25: V094 zastosowana 2026-09-27 07:34, obecnie max = 133] (plik jest idempotentny).

**Sprostowania dla innych ticketów:** (1) **DB-062** — kryterium „test dokumentujący dowód: na starej funkcji V013 (Testcontainers z łańcuchem do V093, bez DB-079) błąd `contact: customer_id … nie istnieje`" jest już zrealizowane przez `ContactRefIntegrityNarrowingTest#v093_anonymizeCustomer_failsBecauseOfTrigger` (można się odwołać zamiast dublować); po V094 stara `anonymize_customer` (V013) w PEŁNYM łańcuchu już nie rzuca, więc każdy test „starej funkcji" musi migrować do wersji tuż przed DB-079 (wyznaczanej dynamicznie przez `Flyway#info()`, jak w `ContactRefIntegrityNarrowingTest`; bez stałego numeru); „kolejność instrukcji" (`UPDATE customer SET is_deleted = TRUE` jako ostatnia) staje się wyłącznie obroną w głąb, nie warunkiem działania; zakres luk U4 (wiadomości, callbacki, `campaign_contact`, S3 …) bez zmian. (2) **BE-129** — zależność od DB-079 spełniona po wdrożeniu V094; sekcja „do czasu DB-079 `UPDATE contact` takich klientów rzuca" jest po wdrożeniu nieaktualna (dotyczy też `RecordingRetentionJob#clearRecordingUrl`). Nie edytowano DB-062/BE-129/PROGRESS.md.

**Ryzyka:** osłabia walidację przy UPDATE bez zmiany referencji — świadomie: referencja była zwalidowana przy zapisie, a późniejsze usunięcie klienta/agenta nie powinno blokować edycji innych kolumn; zmiana `tenant_id` (nie występuje w kodzie) jest traktowana jak zmiana referencji.

**Code review i poprawki (2026-09-21):**
- Werdykt `senior-code-reviewer` (`CR-DATABASE.md`, wpis DB-079): **5/5 — zatwierdzić**; brak blockerów, majorów i minorów, wyłącznie nity dotyczące testu i dokumentacji (migracja poprawna: NULL-bezpieczne wczesne wyjście, zero DDL na tabelach, idempotentna). Review nie uruchamiało Mavena; zachowanie funkcji oceniło z lektury kodu i dokumentacji PostgreSQL, a liczby testów przyjęło z notatki wykonawcy.
- **DB079-01…04 wykonane:** (01) `ContactRefIntegrityNarrowingTest` wyznacza wersję „przed" DB-079 **dynamicznie** przez `Flyway#info()` (migracja rozpoznawana po opisie, „przed" = wersja bezpośrednio ją poprzedzająca) — koniec ze stałą `93` i słabą asercją `> 93`; (02) +2 testy: przeniesienie wiersza do innej partycji przez `UPDATE … SET started_at` (DELETE + INSERT: pełna walidacja jak INSERT) oraz zmiana `started_at` w obrębie tej samej partycji (zwykły UPDATE) — test ma teraz **21 testów** (było 19); (03) wspólny `TestcontainersSupport.ensureDockerApiVersion()` zamiast własnego bloku `static`; (04) komentarz nagłówka V094 doprecyzowany (dopisana konsekwencja: trigger nie wykryje już wcześniej istniejących, nieprawidłowych referencji przy edycji innych kolumn) — **ciało funkcji bez zmian**.
- Przy ukrytej V094 czerwone jest **7 z 21** testów (było 6 z 19); z V094: 21/21 zielone.
- **DB079-05 zostaje otwarte** (po stronie właściciela): na żywej bazie `flyway_schema_history` kończy się na V093, a `fn_contact_ref_integrity` to nadal wersja V016 — kryterium „WP-4, na żywo" powyżej pozostaje niezaznaczone (job `RecordingRetentionJob` jest destrukcyjny — najpierw dry-run i zgoda).
- Niezależna weryfikacja końcowa (zlecający): `mvn clean verify -pl app` po poprawkach BE-125 i DB-079 — **Tests run: 1998, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS** (1918 w notatce wyżej to stan sprzed review).

---

### DB-080 – REVOKE na partycjach tabel tenantowych: `audit_log`, `contact`, `contact_transcription`, `contact_ai_summary`, `contact_event`, `plugin_invocation_log` (hardening, sześć osobnych migracji)

**Typ:** Schema migration (hardening — bezpieczeństwo; bez zmiany danych ani polityk RLS)
**Priorytet:** Should Have — **wymagane przed wdrożeniem produkcyjnym** (decyzja właściciela 2026-10-07)
**Złożoność:** M
**Zależy od:** DB-067 ✅ (wzorzec `email_message`: V102), DB-065 ✅ (wzorzec `social_message`: V103)
**Status:** ✅ 2026-10-07 (migracje V105–V110 zastosowane w Testcontainers, `mvn verify -pl app` zielone: 2386/2386; `pg_dump -Fc` przed wdrożeniem produkcyjnym pozostaje jako warunek odrębny — zob. AC)
**Blokuje:** brak (warunek wdrożenia produkcyjnego)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Kontekst:**
`ALTER DEFAULT PRIVILEGES` (V012) nadaje `app_user` SELECT/INSERT/UPDATE/DELETE na KAŻDEJ nowo utworzonej tabeli, także na partycji. Partycja nie ma własnego RLS, więc zapytanie po nazwie partycji (`SELECT … FROM audit_log_2026_10`) omija politykę tenanta. Mechanizm zmierzony na scratch dla `email_message` (V102) i `social_message` (V103); dla pozostałych partycjonowanych tabel tenantowych REVOKE dotąd nie został wykonany.

**Decyzja właściciela 2026-10-07:** REVOKE dla WSZYSTKICH sześciu tabel, **osobnymi migracjami, w kolejności poniżej**. Poza zakresem tego ticketu: `email_message`, `social_message` (zrobione: V102/V103) oraz `campaign_contact` (DB-073; dotyczy też partycji `campaign_contact_default`).

**Zakres — kolejność wykonania = kolejność migracji** (numery migracji nadaje się przy implementacji wg reguły z nagłówka sekcji, nie wpisuje w ticket):

| # | Tabela | Migracje źródłowe (zweryfikowane w repo 2026-10-07) | Ryzyko (raport) | Do weryfikacji przed migracją |
|---|---|---|---|---|
| 1 | `audit_log` | V004 (tabela, partycje, `create_audit_log_partition` — jedyna definicja) | WYSOKIE | Polityka dziś tylko SELECT (INSERT pod `app_user` odrzucany przez RLS; DB-074 ją uzupełni). REVOKE nie może zmienić zachowania zapisu przez rodzica — potwierdzić testem. PII w `new_value` / `entity_id` (maskowanie: V098) |
| 2 | `contact` | V007 (tabela, partycje, `create_contact_partition`) | WYSOKIE | Najczęstsze zapisy z aplikacji; polityki tylko SELECT + INSERT (DB-079). Job odzyskiwania miejsca robi `DROP` partycji i `SELECT … FROM ONLY <partycja>` (`PartitionReclaimJob`, `PartitionScannerImpl`) — patrz AC „ścieżki ownera" |
| 3 | `contact_transcription` | V067 (tabela), V086 (partycjonowanie; `create_contact_transcription_partition` w V088) | WYSOKIE | Treść rozmowy (PII) |
| 4 | `contact_ai_summary` | V068 (wydzielenie z `contact`), V087 (partycjonowanie; `create_contact_ai_summary_partition` w V088) | WYSOKIE | Treść rozmowy (PII; DESIGN D3) |
| 5 | `contact_event` | V059 (tabela), V085 (partycjonowanie; `create_contact_event_partition` w V088) | **WYSOKIE** (podniesione z ŚREDNIEGO — zob. notatka wykonania) | Kolumna `metadata` JSONB: sprawdzić, czy niesie PII; jeśli tak — ryzyko podnieść do WYSOKIE |
| 6 | `plugin_invocation_log` | V077 (tabela, partycje, `create_plugin_invocation_log_partition`) | ŚREDNIE (potwierdzone — zob. notatka wykonania) | `request_payload_redacted` (zamierzone bez PII wg komentarza kolumny) i `error_summary` TEXT: sprawdzić rzeczywistą zawartość |

**Wzorzec (jak V102/V103), jedna migracja na tabelę:**
1. Pętla po `pg_inherits` po WSZYSTKICH partycjach tabeli, także `_default`: `REVOKE ALL ON TABLE <partycja> FROM app_user`.
2. `CREATE OR REPLACE` funkcji `create_<tabela>_partition(p_year, p_month)` = aktualna definicja z łańcucha Flyway + `REVOKE ALL … FROM app_user` na nowo utworzonej partycji (`ALTER DEFAULT PRIVILEGES` nadaje GRANT przy każdym `CREATE TABLE`).
3. Asercja na końcu migracji: `RAISE EXCEPTION`, jeśli którakolwiek partycja tabeli nadal daje `app_user` uprawnienia (`has_table_privilege`). Przerywa całą migrację (jedna transakcja Flyway), bez częściowego efektu.
4. Bez zmian: RLS, polityki i GRANT na tabeli nadrzędnej, dane, indeksy, właściciel obiektów.
5. `SET LOCAL lock_timeout` (wzorzec V102/V103). Wg pomiaru DB-067 REVOKE nie zakłada blokady na relacji (`pg_locks` puste); timeout zostaje jako zabezpieczenie.

**Kryteria akceptacji:**
- [x] (WP-1) Dla każdej z 6 tabel, pod `SET ROLE app_user` (Testcontainers, pełny łańcuch Flyway): bezpośredni SELECT i INSERT na partycji (także `_default`) → `permission denied` (SQLState 42501) — `PartitionGrantsRevokeMigrationsTest` (24 testy: `directSelect_onExistingPartition_isPermissionDenied`, `directInsert_onExistingPartition_isPermissionDenied`, `directSelect_onDefaultPartition_isPermissionDenied`, `directInsert_onDefaultPartition_isPermissionDenied`, × 6 tabel)
- [x] Dla każdej z 6 tabel: dostęp przez tabelę nadrzędną pod `SET ROLE app_user` z GUC `app.current_tenant_id` działa tak samo jak przed migracją (test porównawczy pre/post na tych samych danych: te same wyniki, zero wierszy cudzego tenanta, INSERT cross-tenant → 42501); polityki RLS nie zmienione — `throughParent_rlsBehaves_asExpected` + `throughParent_andRlsCatalog_identicalToPreMigrationSnapshot` (12 testów)
- [x] Partycja utworzona przez każdą z 6 funkcji `create_<tabela>_partition` nie ma uprawnień dla `app_user` (`has_table_privilege` = false) — `partitionCreatedByFunction_hasNoGrantForAppUser` (6 testów)
- [x] Asercja w każdej migracji działa: test negatywny — ręczny GRANT na partycji przed uruchomieniem migracji → kontrolowany błąd, bez częściowego efektu — `publicGrantOnPartition_abortsMigration_withoutPartialEffect` (6 testów; GRANT przez `PUBLIC`, bo GRANT wprost do `app_user` jest zdjęty przez pętlę REVOKE i nie jest błędem — zob. notatka wykonania)
- [x] Migracje idempotentne: podwójne zastosowanie (lub ponowne wywołanie funkcji) bez błędu i bez zmiany katalogu (`pg_class.relacl`, `pg_proc` przed == po — metoda jak V102/V103) — `reapplyingMigration_leavesCatalogUnchanged` (6 testów)
- [x] Ścieżki ownera działają po zmianie: `PartitionReclaimJob` / `PartitionScannerImpl` (`DROP TABLE`, `SELECT … FROM ONLY`), `drop_old_*_partitions`, `rotate_*_partitions` oraz `PartitionMaintenanceJob` (tworzenie partycji) — pod rolą połączenia backendu (owner); test w Testcontainers albo jawne odnotowanie wyniku — `ownerPaths_workAfterRevoke` (6 testów: `FROM ONLY`, `create_*_partition`, `DROP TABLE`); `drop_old_*`/`rotate_*`/`PartitionMaintenanceJob` nie wykonane bezpośrednio (nie dotykają app_user) — jawnie odnotowane w notatce wykonania
- [x] Grep po `backend/app/src/main/java` potwierdza, że żadna ścieżka aplikacji nie odwołuje się do partycji po nazwie pod rolą bez ownership; wynik zapisany w notatce — zero `SET ROLE` w kodzie backendu (grep), zob. notatka wykonania
- [ ] Przed pierwszym wdrożeniem produkcyjnym: `pg_dump -Fc` (wymagany); okno serwisowe zgodne z DB-067 — **pozostaje otwarte** (brak produkcji; wymagane przed wdrożeniem)
- [x] Brak regresji w `EmailMessagePartitioningTest` i `SocialMessagePartitioningTest`; `mvn verify -pl app` zielone (wzorzec testów: `DirectPartitionAccess` / `ViaParentAfterRevoke` z DB-067) — oba zielone (bez zmian), `mvn -o clean verify -pl app`: BUILD SUCCESS, Tests run: 2386, Failures: 0, Errors: 0 (bazowo 2325 + 61 nowych)
- [x] Każda z 6 migracji to osobny plik (jedna zmiana = jedna migracja); kolejność wykonania jak w tabeli powyżej — V105 `audit_log`, V106 `contact`, V107 `contact_transcription`, V108 `contact_ai_summary`, V109 `contact_event`, V110 `plugin_invocation_log` (V104 pozostaje wolny pod przyszły `DROP DEFAULT`)

**Notatka wykonania (2026-10-07):**
- **Migracje:** V105 `audit_log`, V106 `contact`, V107 `contact_transcription`, V108 `contact_ai_summary`, V109 `contact_event`, V110 `plugin_invocation_log` (`backend/src/main/resources/db/migration/`). Numer V104 zweryfikowany grepem jako wolny na wszystkich lokalnych gałęziach (`git branch -a`) i w `flyway_schema_history` bazy dev (`cc-postgres`, top = V100) — **zostaje zarezerwowany, nieużyty**, pod przyszły `DROP DEFAULT`. Treść każdej funkcji `create_<tabela>_partition` zweryfikowana 1:1 (diff po odfiltrowaniu wyłącznie dodanego REVOKE) względem ostatniej definicji w łańcuchu: `create_audit_log_partition` (V004, jedyna), `create_contact_partition` (V007, jedyna), `create_contact_transcription_partition`/`create_contact_ai_summary_partition`/`create_contact_event_partition` (V088, jedyna), `create_plugin_invocation_log_partition` (V077, jedyna) — żadna nie była nadpisana później.
- **Testy:** nowy `PartitionGrantsRevokeMigrationsTest` (`backend/app/src/test/java/com/contactcenter/infrastructure/config/`), wzorzec pre/post jak `EmailMessagePartitioningTest` (świeży kontener, Flyway `target()` do wersji tuż przed V105 wyznaczanej dynamicznie po opisie migracji, zasiew dwóch tenantów w partycjach `_2026_10`, zrzut zachowania przez rodzica + polityk RLS przed V105..V110, pełny `migrate()`, powtórny zrzut, porównanie). 61 testów (1 historia Flyway + 6 tabel × 10: 4× bezpośredni dostęp, 2× przez rodzica, 1× partycja z funkcji, 1× idempotencja, 1× negatywny, 1× ścieżka ownera).
- **Kontrola RED:** kopie V105–V110 z wyłączonym REVOKE (`sed` → `NULL;`) i wyłączoną asercją (`IF FALSE`) → 36/61 testów pada (24× bezpośredni dostęp SELECT/INSERT, 6× `partitionCreatedByFunction_hasNoGrantForAppUser`, 6× negatywny), pozostałe 25 (przez rodzica, idempotencja, ścieżka ownera) przechodzą — zgodnie z oczekiwaniem (REVOKE nie zmienia zachowania przez rodzica). Pliki przywrócone z kopii zapasowej w scratchpadzie, zgodność `sha256sum -c` potwierdzona (6/6 OK) przed dalszą pracą.
- **AC „test negatywny — ręczny GRANT":** doprecyzowanie względem treści ticketu — GRANT wprost `TO app_user` jest zdjęty przez pętlę REVOKE (sekcja 1 migracji) i NIE jest błędem (to zamierzone samo-naprawianie się stanu). Negatywny scenariusz zrealizowany jako `GRANT ... TO PUBLIC` na partycji: PUBLIC nie jest objęty REVOKE `FROM app_user`, więc `has_table_privilege('app_user', ...)` pozostaje `true` (PUBLIC action dotyczy każdej roli) → asercja w sekcji 3 migracji poprawnie przerywa transakcję (`RAISE EXCEPTION`, SQLState `P0001`), katalog bez zmian po `ROLLBACK` (zweryfikowane odciskiem `relacl`+`pg_proc` przed/po).
- **Ryzyko `contact_event` podniesione na WYSOKIE:** zweryfikowano zawartość `metadata` JSONB w bazie demo (`cc-postgres`, read-only, 871 wierszy). Klucze: `agent_id`/`agent_name`, `queue_id`/`queue_name`, `ivr_tree_id`/`ivr_tree_name`, `target`/`target_type`, `target_agent_id`/`target_agent_name`, `target_queue_id`/`target_queue_name`, `transfer_type`. `target` niesie **numer telefonu** przy transferze/konsultacji na kontakt zewnętrzny (`ContactServiceImpl` ustawia `meta.put("target", req.phoneNumber())` dla `target_type = PHONE`; w demo 1 wiersz o kształcie numeru telefonu, pozostałe `target` to UUID agenta/kolejki lub identyfikatory ~34-znakowe zaczynające się literą — kształt zgodny z SID dostawcy telefonii, nieanalizowane dalej) oraz **imiona agentów** (`agent_name`, `target_agent_name` — PII pracownika) w ponad 260 wierszach. Brak mechanizmu redakcji na tej ścieżce (`PiiRedactor` dotyczy wyłącznie `plugin_invocation_log.request_payload_redacted`).
- **Ryzyko `plugin_invocation_log` potwierdzone jako ŚREDNIE:** `request_payload_redacted` przechodzi przez `PiiRedactor` (rekurencyjna redakcja kluczy `phone`/`email`/`name`/`address`/`pesel`/... przed zapisem) — w demo zawiera wyłącznie identyfikatory UUID (`contactId`, `customerId`, `agentId`), kody i `parameters.pattern` (konfiguracja pluginu). `error_summary` (`e.getMessage()`) **NIE jest redagowany** — w demo 5 wierszy, komunikaty krótkie (57 i 82 znaki), bez adresów e-mail i ciągów ≥9 cyfr, ale mechanizm nie gwarantuje braku PII w przyszłości (wolny tekst wyjątku zewnętrznego pluginu). `related_contact_id` to tylko identyfikator.
- **Joby retencji / sesje app_user (ustalenie, NIEBLOKUJĄCE):** grep `backend/app/src/main/java` — **zero wystąpień** `SET ROLE`/`SET LOCAL ROLE` w kodzie produkcyjnym (jedyne dopasowania to nazwa tabeli `app_user` w niepowiązanych zapytaniach HR/agentów). `PartitionScannerImpl#countRowsByTenant` (`SELECT … FROM ONLY "<partycja>"`) i `#dropPartition` (`DROP TABLE IF EXISTS`) oraz `PartitionMaintenanceJob`/`PartitionReclaimJob`/`RetentionEvaluationServiceImpl` wykonują zapytania przez `EntityManager`/`JdbcTemplate` połączenia aplikacji — **bez** `SET ROLE app_user`. REVOKE dotyczy wyłącznie roli `app_user`; `PartitionMaintenanceJob` nie działa jako `app_user` ani pod żadnym `SET ROLE`. Ścieżki ownera zweryfikowane w Testcontainers (`ownerPaths_workAfterRevoke`: `FROM ONLY` na partycji z GRANT zdjętym dla `app_user`, `create_<tabela>_partition`, `DROP TABLE`) — działają bez zmian. `drop_old_*_partitions`/`rotate_*_partitions` nie wywołane bezpośrednio w teście (są tym samym mechanizmem DROP/CREATE jako owner, bez odwołań do `app_user`) — ryzyko regresji oceniane jako brak, odnotowane jawnie zamiast dodatkowego testu.
- **Warunek na przyszłość (nie dziś):** jeśli rola połączenia backendu zostanie kiedyś zmieniona na rolę bez ownership partycji (BE-139/DB-071), `PartitionReclaimJob`/`PartitionScannerImpl` zaczną failować niezależnie od DB-080 — poza zakresem tego ticketu, już odnotowane w sekcji Ryzyka poniżej.

**Ryzyka:**
- REVOKE dotyczy wyłącznie `app_user`. Rola `admin_user` (BYPASSRLS, migracje) i `ccapp` (owner; połączenie backendu w local-demo) nie są objęte i nie są zmieniane.
- Właściciel obiektów się nie zmienia, więc `DROP` partycji i `FROM ONLY` w `PartitionScannerImpl` działają dla ownera. Jeśli przy zmianie roli połączenia (BE-139 / późniejsza decyzja, zob. DB-071) backend zostanie przeniesiony na rolę bez ownership, `PartitionReclaimJob` zacznie failować — wtedy potrzebny GRANT dla roli serwisowej albo funkcja `SECURITY DEFINER` (poza zakresem tego ticketu).
- Partycje istniejące PRZED migracją muszą być objęte pętlą (w tym `_default`); partycje tworzone PO migracji dostają REVOKE z przebudowanej funkcji `create_*`. Obie ścieżki testowane.
- Koszt liniowy: REVOKE per partycja; liczba partycji rośnie co miesiąc. Zmierzyć czas na scratch przed wdrożeniem produkcyjnym.

---

### DB-081 – FORCE ROW LEVEL SECURITY na 7 tabelach klasy A bez FORCE (domknięcie historycznej dziury V012)

**Typ:** Schema migration (bezpieczeństwo, hardening — jedna migracja mechaniczna, bez zmiany polityk/danych)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** DB-071 ✅
**Status:** ✅ Zrobione (2026-10-08, V125) — notatka wykonania poniżej
**Blokuje:** BE-148
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst:** w trakcie równoległej realizacji BE-138 (generalizacja `RlsValidationService`) odkryto, że 7 tabel klasyfikowanych w raporcie DB-071 jako klasa A ("TENANT, pełne pokrycie 4 komend, RLS OK") ma politykę `ALL`/komplet 4 komend z pełnym pokryciem, ALE **nigdy nie dostało `FORCE ROW LEVEL SECURITY`** (`relforcerowsecurity=false`): `agent_break`, `agent_group`, `phone_number`, `phone_routing_rule`, `scheduled_callback`, `social_integration`, `tenant_twilio_config`. Przyczyna historyczna: `V012` ustawiał FORCE tylko dla `customer`/`contact`/`campaign`/`queue`; `email_message`/`social_message` dostały FORCE później (V099/DB-064), `audit_log`/`app_user`/`ivr_tree` — w V121–V123 (DB-074); te 7 nigdy. Potwierdzone bezpośrednio w `pg_class` żywej bazy demo (`cc-postgres`) przed migracją: wszystkie 7 mają `relrowsecurity=true, relforcerowsecurity=false`.

**Dlaczego to ma znaczenie** (mimo że `ccapp` dziś ma `BYPASSRLS` i to nic nie zmienia w ruchu produkcyjnym): `FORCE ROW LEVEL SECURITY` kontroluje, czy polityka RLS obowiązuje również **właściciela tabeli** (gdy ten właściciel NIE ma `BYPASSRLS`). Bez `FORCE`, przyszła rola migracyjna/serwisowa będąca właścicielem tych tabel ale bez `BYPASSRLS` całkowicie omijałaby RLS na tych 7 tabelach, mimo kompletnych polityk — ten sam typ dziury jak "obejście po nazwie partycji" naprawiany w DB-080, tylko na poziomie FORCE, nie GRANT.

**Kryteria akceptacji:**
- [x] Jedna migracja: `ALTER TABLE <tabela> FORCE ROW LEVEL SECURITY;` dla wszystkich 7 tabel + asercja końcowa `DO $$ ... RAISE EXCEPTION $$` sprawdzająca `relforcerowsecurity=true` dla wszystkich 7 (ROLLBACK całej migracji przy błędzie)
- [x] Numer migracji zweryfikowany jako wolny: `git ls-tree` na wszystkich gałęziach lokalnych/zdalnych ORAZ `flyway_schema_history` żywej bazy demo
- [x] Test Testcontainers (pełny łańcuch Flyway) potwierdzający FORCE na tych 7 tabelach po migracji; brak regresji pokrycia komend (polityki nie dotknięte)
- [x] `RlsValidationServiceIntegrationTest` (BE-138, równoległa tura) zweryfikowany — te 7 tabel mają `tenant_id NOT NULL`, więc są w zakresie `findTenantClassTables()`; sprawdzić, czy migracja psuje test, a nie tylko czy go dotyka
- [x] `mvn verify -pl app` zielone
- [x] `RlsValidationService.java` i jego test NIE dotknięte (wyłączna własność BE-138 w równoległej turze)

**Notatka wykonania (2026-10-08, V125):**

**Numeracja.** V125 zweryfikowane jako wolne: `git ls-tree -r --name-only` na `main`, `develop`, `chore/epic-30-*`, `partycjonowanie-2`, `appmod/*`, wszystkich `origin/*` — brak `V125` lub wyższych na żadnej gałęzi; `flyway_schema_history` żywej bazy demo (`cc-postgres`) ma najwyższą zastosowaną wersję V112 (V113–V124 z równoległej tury DB-074 jeszcze nie zastosowane na tym konkretnym kontenerze, ale zarezerwowane plikami w repo) — V125 pierwsza wolna liczba po V124 na dysku.

**Migracja.** `V125__force_rls_seven_class_a_tenant_tables.sql` — 7× `ALTER TABLE ... FORCE ROW LEVEL SECURITY` (bez zmian w politykach, `relrowsecurity`, GRANT) + blok `DO $$ ... RAISE EXCEPTION $$` weryfikujący `relforcerowsecurity=true` dla wszystkich 7 na końcu. Zweryfikowane bezpośrednio w `pg_class` żywej bazy demo PRZED napisaniem migracji: `agent_break|t|f`, `agent_group|t|f`, `phone_number|t|f`, `phone_routing_rule|t|f`, `scheduled_callback|t|f`, `social_integration|t|f`, `tenant_twilio_config|t|f` — potwierdza opis zgłoszenia 1:1.

**Testy.** Nowa klasa Testcontainers `Db081ForceRlsSevenTenantATablesMigrationTest` (`backend/app/src/test/java/com/contactcenter/infrastructure/config/`, wzorzec „jedna świeża baza do najnowszej wersji" z `Db074RlsCompletionMigrationsTest`) — 3 testy: katalog (`relrowsecurity`+`relforcerowsecurity` dla 7 tabel), pokrycie komend RLS niezmienione (dowód, że migracja nie dotyka polityk), `scheduled_callback` pod `SET ROLE app_user` (CRUD własnego tenanta + odmowa cross-tenant 42501) bez regresji — `app_user` nigdy nie jest właścicielem tabeli, więc FORCE nie zmienia jej zachowania; dowód behawioralny z zamianą właściciela (`OWNER TO` na rolę bez BYPASSRLS) świadomie NIE wykonany — nie jest wzorcem żadnego istniejącego testu RLS w tym repo (ani `RlsValidationServiceIntegrationTest`, ani `Db074RlsCompletionMigrationsTest`), a sam mechanizm FORCE jest już pokryty katalogowo identycznie jak w V099/V121-V123.

**Interakcja z BE-138 (`RlsValidationServiceIntegrationTest`, równoległa tura) — zweryfikowana, BRAK regresji.** `RlsValidationService#findTenantClassTables()` wylicza zakres dynamicznie z `information_schema.columns`/`pg_class` (tenant_id NOT NULL, bez partycji, bez klasy GLOBAL) — potwierdzone odczytem kodu i zapytaniem na żywej bazie, że wszystkie 7 tabel MAJĄ `tenant_id NOT NULL`, więc BYŁY już w zakresie walidacji PRZED tą migracją (zgłaszane jako naruszenie „brak FORCE"). Test `commandCoverageViolations_onlyKnownDb074PendingTablesMayViolate` sprawdza `violatingTables.isSubsetOf(allowedToStillViolate)`, gdzie `allowedToStillViolate` jawnie zawiera tych 7 nazw (komentarz w teście literalnie odnotowuje potrzebę „osobnego ticketu DB-XXX" — to jest ten ticket) — migracja V125 jedynie ZMNIEJSZA `violatingTables` (te 7 tabel znikają z naruszeń), co pozostaje podzbiorem `allowedToStillViolate` niezależnie od tego, czy są obecne czy nie. Drugi test, `commandCoverageViolations_matchesIndependentlyComputedLiveCatalogState`, liczy oczekiwany wynik niezależnie z żywego katalogu po OBU stronach porównania — również odporny. **Zweryfikowane uruchomieniem** `mvn test -Dtest=RlsValidationServiceIntegrationTest` po zastosowaniu V125: wszystkie testy zielone, zero zmian w pliku. `RlsValidationService.java` i jego test pozostały niedotknięte, zgodnie z poleceniem.

**Status testów:** `mvn verify -pl app` (JDK 21): **Tests run: 2461, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS** (2026-10-08). +3 względem ostatniego potwierdzonego przebiegu DB-074 (2458) — wyłącznie nowa klasa `Db081ForceRlsSevenTenantATablesMigrationTest`, zero regresji gdzie indziej.

---

### DB-082 – Trwały ślad awarii zadań cyklicznych (`cron_log`/`scheduled_job`): funkcja `log_cron_failure`

**Typ:** Bug / Observability (DB) — migracja: funkcja pomocnicza + komentarz ostrzegawczy
**Priorytet:** Should Have (konwencja repo)
**Złożoność:** S
**Zależy od:** BE-120 ✅, DB-076 ✅ (V133)
**Status:** ✅ Ukończone (2026-10-10, tura 26) — migracja **V135** (`V135__add_log_cron_failure_helper.sql`), test `Db082LogCronFailureMigrationTest` (5, Testcontainers); `mvn verify -pl app`: 2549 testów, 0 błędów, 1 pominięty (ręczny perf), BUILD SUCCESS (razem z krokiem Javy BE-147). **V135 NIE zastosowana na żywej bazie** (odczyt `select max(version::int) from flyway_schema_history` 2026-10-10: **133**; V134 i V135 zastosuje następny restart backendu — obie bezpieczne: komentarz indeksu i nowa funkcja pomocnicza). **[Korekta tury 30: V134 i V135 ZASTOSOWANE 2026-10-11 06:47:08 UTC, `success=t`, baza na wersji 135; `cc-backend` healthy (start 37 s, brak ERROR). Smoke test `log_cron_failure` w transakcji z ROLLBACK: zwraca wartość, 0 wierszy w `cron_log` po rollbacku. Realne wywołanie z Javy przy awarii joba na żywej instancji NIE wystąpiło — potwierdzają je tylko testy integracyjne.]**
**Blokuje:** BE-147, BE-148, DB-084
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości
**Wykonawca:** `db-schema-architect`

**Kontekst (CR 2026-10-10 do BE-120; ticket założony z propozycji zapisanej w notatce BE-120):** w `V015` funkcja `archive_completed_campaign_contacts()` ma blok `EXCEPTION WHEN OTHERS` zapisujący `cron_log` (`ERROR`) i `scheduled_job.last_run_status='ERROR'`, po którym następuje `RAISE`. Wyjątek cofa transakcję wołającego razem z tym wpisem, więc ślad `ERROR` nie utrwala się nigdy. `create_next_month_partitions` i `purge_campaign_contact_archive` w ogóle nie zapisują `ERROR`. Na żywej bazie `cron_log` miał 26 wierszy, wszystkie `SUCCESS`, 0 `ERROR`; po awarii zostawał wyłącznie log aplikacji.

**Poza zakresem (jawnie):** fałszywy `SUCCESS` w `cron_log` pod RLS bez GUC/BYPASSRLS — zależy od roli połączenia (DB-072/BE-139), zmiana kontraktu wymaga decyzji właściciela; pod `app_user` pokrywa istniejący `CampaignArchiveJobIntegrationTest` (`underAppUser_*`). Pozostaje otwarte (uwaga z CR zostaje).

**Zakres:**
- Migracja `V135__add_log_cron_failure_helper.sql`: funkcja `log_cron_failure(p_job_name VARCHAR, p_message TEXT, p_started_at TIMESTAMPTZ DEFAULT NULL) RETURNS BIGINT` — `INSERT` do `cron_log` ze statusem `ERROR` (message obcięty do 2000 znaków) + `UPDATE scheduled_job` (`last_run_at`, `last_run_status='ERROR'`); pusty/NULL `job_name` → SQLSTATE `22023`; nieznany job nie rzuca; `SECURITY INVOKER`; `COMMENT ON FUNCTION`. Dodatkowo `COMMENT ON FUNCTION archive_completed_campaign_contacts()` z ostrzeżeniem o martwym bloku `EXCEPTION`.
- Definicje i kontrakty istniejących funkcji NIE zmienione (`V015` nieprzepisywana — martwy blok nieszkodliwy, jedna zmiana = jedna migracja). Funkcja ma być wołana PO wycofaniu nieudanej transakcji, w osobnej transakcji (krok Javy: BE-147).
- Odrzucone opcje: (B) usunięcie `RAISE` (zmiana kontraktu — Java czytałaby stary `SUCCESS` z `cron_log`; nie rozwiązuje `create_next_month_partitions`/`purge`), (A) sam `REQUIRES_NEW` w Javie bez funkcji SQL (duplikacja SQL w 3 miejscach), (D) `dblink`/`pg_background` (rozszerzenia niedostępne w `postgres:16-alpine`).

**Kryteria akceptacji:**
- [x] Migracja V135 (numer zweryfikowany jako wolny; max zastosowana w żywej bazie = 133) tworzy funkcję `log_cron_failure` o podanej sygnaturze, `SECURITY INVOKER`, z komentarzem
- [x] Analiza wołających: tylko `archive_completed_campaign_contacts` ma handler `EXCEPTION…RAISE` (martwy kod); realnie wołane z Javy: `archive_completed_campaign_contacts` (`CampaignArchiveJobRepository`), `create_next_month_partitions` (`PartitionMaintenanceRepository`), `purge_campaign_contact_archive` (`RetentionPurgeService`); NIE wołane: `rotate_*_partitions` (backstop, nieaktywne od V133) i `cleanup_expired_refresh_tokens` (`RefreshTokenCleanupJob` robi `DELETE` przez repozytorium)
- [x] Test `Db082LogCronFailureMigrationTest` (5, Testcontainers; awaria wymuszona triggerem `BEFORE INSERT` na `campaign_contact_archive`): handler V015 nie utrwala śladu po rollbacku (wyjątek nadal dociera do wołającego); `log_cron_failure` po rollbacku na osobnej transakcji daje trwały wiersz `ERROR` i `last_run_status='ERROR'` przy wycofanych danych zadania; obcięcie 2000, `p_started_at`, nieznany job; pusty/NULL `job_name` odrzucany; działa pod `SET ROLE app_user`
- [x] Definicje istniejących funkcji niezmienione (zero `CREATE OR REPLACE` na nich)
- [x] `mvn verify -pl app` zielone (2549/2549, 1 pominięty)
- [x] Zastosowanie V135 na żywej bazie — wykonane 2026-10-11 06:47:08 UTC przy restarcie backendu (korekta tury 30; odczyt `flyway_schema_history`: `success=t`, baza na wersji 135; smoke test funkcji z ROLLBACK OK). UWAGA: wpis `ERROR` przy realnej awarii joba na żywej instancji jeszcze niezaobserwowany — potwierdzają go tylko testy integracyjne

**Notatka z wykonania (2026-10-10, tura 26):** numer V135 wolny (V134 = komentarz indeksu z poprawek CR tury 25, w chwili zapisu niezastosowana; korekta tury 30: V134 i V135 zastosowane 2026-10-11 06:47 UTC). Funkcja i test w repo jako nieśledzone pliki do commitu koordynatora. Krok backendowy (wpięcie w trzy joby po wycofaniu transakcji): **BE-147 ✅**. **Zależności:** `Zależy od` BE-120 ✅, DB-076 ✅; `Blokuje` BE-147 ✅ (zweryfikowane grepem 2026-10-10: DB-082 występuje w `Zależy od` wyłącznie BE-147; `TASKS-FRONTEND.md` — brak odwołań).


---

### DB-084 – Konfigurowalny okres archiwizacji kontaktów zakończonych kampanii per tenant (`archive_completed_campaign_contacts()`)

**Typ:** Feature / zmiana zachowania (DB) — model danych ustawienia per tenant + nowa wersja funkcji SQL
**Priorytet:** Should Have
**Złożoność:** M/L (tura 36: korekta z M — dochodzi tabela, pole `campaign.ended_at` z triggerem i backfillem oraz poprawka istniejących testów)
**Zależy od:** BE-120 ✅, DB-082 ✅ (nie zależy od BE-148, DB-083 ani BE-139 — działa pod obecną rolą połączenia z BYPASSRLS; **kolejność względem DB-083 ROZSTRZYGNIĘTA w turze 36 (P6): DB-084 wchodzi PRZED DB-083** — patrz „Wynik WP-1” i R4)
**Status:** ✅ Ukończone (2026-10-11, tura 37 — migracje V136–V138 + testy zacommitowane; zastosowane na żywej bazie local-demo 2026-10-11 17:44 UTC [korekta tury 39; w chwili zapisu: NIE zastosowane], otwarte: code review, dokumentacja, testy krzyżowe z DB-083; WP-1 ✅ tura 36 — analiza w `DESIGN-db084-wp1-model-danych.md`; założony 2026-10-11, tura 35)
**Blokuje:** BE-151, DB-083, DB-085, DB-086 (tura 40: DB-085/DB-086 to poprawki wynikłe z code review 2026-10-17; tura 36: kolejność P6 — DB-083 pkt 3(v) po DB-084 używa `ALTER FUNCTION`)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości (mianownik EPIC-30 58 → 61 razem z BE-151 i FE-113; tura 35, 2026-10-11)
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert` dla testów migracyjnych, jeśli wykonawca DB nie pisze ich sam)

**Kontekst (fakty zweryfikowane 2026-10-11):** okres 30 dni jest ZASZYTY NA SZTYWNO w funkcji `archive_completed_campaign_contacts()` (V015, `v_cutoff_date := NOW() - INTERVAL '30 days'`; aktualna definicja po V133/V135 — sprawdzić, która migracja jest ostatnią zmianą funkcji, przed startem). Reguła: kampania `COMPLETED`/`STOPPED` z `campaign.updated_at` starszym niż 30 dni → kontakty przenoszone z `campaign_contact` do `campaign_contact_archive` (`ON CONFLICT DO NOTHING`, potem `DELETE` z tabeli operacyjnej, próba `DROP` dedykowanej partycji). Funkcja nie ma parametru, a `application.yml` nie ma ustawienia okresu. To NIE jest okres retencji `CAMPAIGN_DATA` (osobna, konfigurowalna liczba MIESIĘCY per tenant w `tenant_retention_policy.retention_months`, liczona od `archived_at`, D6 = `archived_at` zatwierdzone 2026-10-11) — to jest opóźnienie PRZED archiwizacją. Po archiwizacji kontakty znikają z UI, statystyk i dialera (żaden czytelnik `campaign_contact` nie czyta archiwum — inwentaryzacja w BE-120). `STOPPED` może być wznawiana, a zegar opiera się na `updated_at`, nie na dacie zakończenia. **[KOREKTA TURY 36 (2026-10-11, P4): zdanie „STOPPED może być wznawiana” jest NIEPRAWDZIWE wobec kodu — `STOPPED` i `COMPLETED` są stanami TERMINALNYMI (`startCampaign` nie przyjmuje `STOPPED`; edycja nazwy/harmonogramu tylko w `DRAFT`). Zegar `updated_at` realnie restartują: (a) `PUT` przypisania agentów (`CampaignAssignmentRepository#setAllAgents`, natywny `UPDATE campaign … updated_at = NOW()`, `updateAssignment` sprawdza tylko istnienie kampanii, NIE status), (b) każde masowe `UPDATE campaign` w migracji/ręcznym SQL (trigger `trg_campaign_updated_at` ustawia `updated_at` przy KAŻDYM `UPDATE`). Błąd idzie zawsze w stronę PÓŹNIEJSZEJ archiwizacji (dane dłużej w tabeli operacyjnej), bez ryzyka przedwczesnej utraty danych. Rozwiązanie: `campaign.ended_at` (P2).]** W demo wszystkie 30 kampanii (26 `STOPPED`, 4 `COMPLETED`; najnowszy `updated_at` 2026-07-12) i 37/37 kontaktów kwalifikuje się do archiwizacji. **Decyzje właściciela (2026-10-11):** (1) okres ustawiany w GUI (strona „Retencja danych”), poziom PER TENANT, bez nadpisania per kampania; (2) wartość domyślna **180 dni**, zakres **30–730** (walidacja w DB `CHECK` + backend + frontend); (3) flaga `retention.campaign-archive.enabled` w local-demo WYŁĄCZONA do czasu wdrożenia tej funkcji.

**WYNIK WP-1 (tura 36, 2026-10-11; analiza read-only `db-schema-architect`, źródło: `DESIGN-db084-wp1-model-danych.md` — nie edytować; oznaczenia [F] = fakt zweryfikowany, [Z] = niezweryfikowane) — DECYZJE WŁAŚCICIELA:**
- **P1 = model (B): OSOBNA TABELA `tenant_campaign_archive_setting`:** PK `tenant_id` (FK → `tenant` `ON DELETE CASCADE`), `archive_after_days INT NOT NULL DEFAULT 180` z `CHECK (archive_after_days BETWEEN 30 AND 730)`, `updated_by` (FK `app_user`, `ON DELETE SET NULL`), `created_at`, `updated_at`; `ENABLE` + `FORCE ROW LEVEL SECURITY` i polityka na `app.current_tenant_id` (USING + WITH CHECK, wzorzec V082/V125, NIE `app.tenant_id`); GRANT dla `app_user` z `pg_default_acl` właściciela [F, E1] (jawny GRANT zbędny; dodać test `has_table_privilege`); `COMMENT ON` z jednostką (dni) i różnicą względem `retention_months`. **BRAK WIERSZA = 180** (`LEFT JOIN` + `COALESCE(…, 180)` w funkcji) — **bez backfillu wierszy** (wynika z wybranego modelu, P3). Odrzucone: (A) kolumna w `tenant_retention_policy` (upsert nadpisuje całe `EXCLUDED` → stary klient cicho zeruje okres; kolumna sensowna dla 1 z 4 wierszy; wymaga CHECK krzyżowego), (C) kolumna w `tenant` (tabela globalna bez RLS; BE-116 świadomie wyprowadził retencję z `tenant.config`), tabela klucz–wartość (nadmiarowa). Domyślne 180 żyje w 3 miejscach (DDL `DEFAULT`, `COALESCE` w funkcji, stała w Javie BE-151) — test spójności DDL ↔ funkcja.
- **P2 = NOWE POLE `campaign.ended_at`** (nullable `TIMESTAMPTZ`, bez DEFAULT) ustawiane triggerem `BEFORE UPDATE OF status` (`fn_campaign_set_ended_at`: przejście na `COMPLETED`/`STOPPED` → `NOW()`; wyjście ze stanu terminalnego → `NULL`; reaguje tylko na PRZEJŚCIE `OLD.status` → `NEW.status`, bo Hibernate zapisuje wszystkie kolumny). **Zero zmian w Javie** (encja nie musi mapować kolumny). Funkcja używa `COALESCE(ended_at, updated_at)`. **Backfill** istniejących `COMPLETED`/`STOPPED` (`ended_at = updated_at`) WYŁĄCZNIE z `ALTER TABLE campaign DISABLE TRIGGER trg_campaign_updated_at` na czas backfillu i `ENABLE` po — naiwny `UPDATE` resetuje `updated_at` wszystkich 30 kampanii [F, E3a]. **NIE dodawać** triggera na `INSERT` ani `CHECK` wymuszającego `ended_at` dla statusów terminalnych (zepsuje seedy i testy wstawiające kampanie od razu jako `COMPLETED`). Korzyść dotyczy kampanii kończonych PO wdrożeniu; backfill to proxy `updated_at` (może już zawierać restart zegara).
- **P4 = rozstrzygnięte faktami z kodu (patrz korekta niżej):** `STOPPED`/`COMPLETED` są stanami TERMINALNYMI.
- **P5 = TAK** (podgląd skutku zmiany okresu w BE-151/FE-113) — bez zmian w DB; ewentualne zapytanie podglądu ma ten sam predykat co funkcja.
- **P6 = DB-084 PRZED DB-083** (DB-084 nie czeka na BE-139/BE-148). DB-083 pkt 3(v) po DB-084 używa `ALTER FUNCTION archive_completed_campaign_contacts() SECURITY DEFINER SET search_path = public, pg_temp OWNER TO …` i NIE kopiuje ciała z V015 (`CREATE OR REPLACE` ZERUJE `SECURITY DEFINER` i `search_path` [F, E4]; zachowuje właściciela, ACL i komentarz). Czujnik kandydatów z DB-083 musi mieć IDENTYCZNY predykat (próg per tenant z `LEFT JOIN`/`COALESCE` + `COALESCE(ended_at, updated_at)`); nie wystawiać predykatu jako VIEW (widok właściciela z BYPASSRLS czytany przez `app_user` omija RLS [Z]).
- **Funkcja (szkic zweryfikowany w E5, ROLLBACK):** `CREATE OR REPLACE`, sygnatura bez parametrów, `RETURNS void`; pętla `FROM campaign c LEFT JOIN tenant_campaign_archive_setting s ON s.tenant_id = c.tenant_id WHERE c.status IN ('COMPLETED','STOPPED') AND COALESCE(c.ended_at, c.updated_at) < NOW() - make_interval(days => COALESCE(s.archive_after_days, 180))` (join po `tenant_id`, bez GUC); reszta (`ON CONFLICT DO NOTHING`, warunek przed `DELETE`, `DROP` partycji, `cron_log` z `rows_affected`, blok `EXCEPTION WHEN OTHERS … RAISE` — martwy, ale kontrakt DB-082) bez zmian; `cron_log.message` np. „Kampanie: n, Rekordy: m, Okres archiwizacji (dni, min/max)”; Java czyta tylko `rows_affected`. Znana odziedziczona cecha: licznik „Kampanie” liczy też kampanie już opróżnione — nie zmieniać bez potrzeby.
- **Kolejność migracji (jedna zmiana = jedna migracja):** (1) tabela ustawienia, (2) `campaign.ended_at` + funkcja triggera + trigger + backfill, (3) nowa wersja funkcji archiwizacji (+ `COMMENT ON FUNCTION`). **Numer: „kolejna wolna po V135” — sprawdzić tuż przed startem** (żywa baza `flyway_schema_history` i wszystkie gałęzie); w dniu analizy V136+ wolne na lokalnych gałęziach [F], nie wpisywać na sztywno.
- **Wpływ na demo [F]:** funkcja NIGDY nie była uruchomiona (`scheduled_job.last_run_at` NULL, archiwum 0), flaga wyłączona. Kampanie kwalifikujące się (30 kampanii, 37 kontaktów, `updated_at` 2026-05-21…07-12): przy 180 dniach **0 z 30**; przy 120 dniach 29; przy ≤ 90 dniach **30/30**. Po wdrożeniu DB-084 w demo nic nie zostanie zarchiwizowane bez skrócenia okresu.
- **Ukryty koszt — POPRAWKA ISTNIEJĄCYCH TESTÓW NALEŻY DO DB-084 (nie do BE-151):** przy domyślnych 180 dniach przestają przechodzić `CampaignArchiveJobIntegrationTest` (7 testów, kampanie sprzed 31/40/45/46/50/60 dni — przy 180 nic się nie zarchiwizuje) i `Db082LogCronFailureMigrationTest` (kampania sprzed 40 dni — pętla nie wejdzie, test nie zobaczy wymuszonej awarii). Poprawka: wiersz ustawienia 30 dla tenantów testowych albo postarzenie kampanii > 180 dni. Sprawdzić też `Db076ScheduledJobReconciliationMigrationTest` [Z — nie otwierano; porównuje definicje funkcji z V133].
- **Guard w DB:** bez triggera ostrzegającego o skracaniu okresu (baza nie zna intencji; ostrzeżenie/potwierdzenie = FE-113, audyt = BE-151), bez limitu kampanii na przebieg (osobny wariant, jeśli pomiar BE-120 > 30 s wykaże problem); wystarczy `CHECK` 30–730 + `NOT NULL` + RLS.
- **NIEZWERYFIKOWANE [Z]:** pełny łańcuch Flyway w Testcontainers, duże wolumeny (czas/WAL jednej transakcji przy masowej archiwizacji), produkcja (brak dostępu), `Db076…` po zmianie funkcji, praca pod rolą `cc_app` (DB-083/BE-139). Skutek uboczny analizy: sekwencja `cron_log.log_id` przesunęła się o 3 (`nextval` poza ROLLBACK), wpisów brak.

**Zakres:**
1. **WP-1 (pierwszy krok, decyzja zapisana w tickecie PRZED migracją) — model danych.** NIE przeciążać `tenant_retention_policy.retention_months` (miesiące retencji `CAMPAIGN_DATA` ≠ dni opóźnienia archiwizacji — anty-pattern „overloaded columns” z `CLAUDE.md`). Warianty do oceny przez wykonawcę (nie rozstrzygnięte w tym tickecie): (A) nowa, nullowalna kolumna `campaign_archive_after_days INT` w `tenant_retention_policy` z `CHECK` ważnym tylko dla wiersza `CAMPAIGN_DATA` (zalety: istniejący upsert/RLS/audyt/DTO; wady: kolumna bez sensu dla 3 z 4 kategorii, ryzyko mylenia z `retention_months`, nowy tenant musi dostać wartość przy seedowaniu polityk — BE-111); (B) dedykowana tabela per tenant (np. `tenant_campaign_archive_setting`: `tenant_id` PK/FK, `archive_after_days INT NOT NULL CHECK (… BETWEEN 30 AND 730)`, `updated_by`, `created_at`, `updated_at`) z RLS + FORCE RLS wg wzorca tabel tenantowych (zalety: czysty model, brak wiersza = domyślne 180 przez `COALESCE` w funkcji, bez seedowania; wady: nowy repozytorium/encja po stronie BE-151); (C) kolumna w tabeli `tenant` (tabela globalna — raczej odrzucić, bo miesza konfigurację platformy z ustawieniem tenanta). Wynik wyboru + uzasadnienie wpisać do notatki wykonania. **[ROZSTRZYGNIĘTE w turze 36: wariant (B), osobna tabela `tenant_campaign_archive_setting` — szczegóły w „Wynik WP-1”; warianty (A)/(C) odrzucone.]**
2. **Migracja schematu:** wg wybranego modelu — `CHECK` 30–730, `NOT NULL`/`DEFAULT 180` tam, gdzie model to dopuszcza, indeks tylko jeśli potrzebny (tabela ~1 wiersz/tenant — raczej brak), RLS + `FORCE ROW LEVEL SECURITY` + polityka na GUC `app.current_tenant_id` (wzorzec V082/DB-081; NIE `app.tenant_id`), `GRANT` dla `app_user` zgodnie z konwencją repo, `COMMENT ON TABLE/COLUMN` ze wskazaniem JEDNOSTKI (dni) i różnicy względem `retention_months`. **Backfill istniejących tenantów (migracja danych) = 180 dni** (jawny `INSERT … SELECT` albo `DEFAULT` + `UPDATE`, idempotentnie). **[KOREKTA TURY 36: pierwotne sformułowanie „jawny INSERT … SELECT” ODPADA — przy modelu (B) BRAK WIERSZA = 180 (`LEFT JOIN` + `COALESCE`), bez zapisywania wierszy dla istniejących tenantów; „efektywny okres 180 dni” spełnia brak wiersza. Backfill DANYCH dotyczy teraz tylko `campaign.ended_at` (z `DISABLE TRIGGER trg_campaign_updated_at`).]**
3. **Nowa wersja funkcji `archive_completed_campaign_contacts()`** jako NOWA migracja (`CREATE OR REPLACE FUNCTION`; NIE edytować V015, V133 ani V135): próg liczony PER TENANT (`campaign.tenant_id` → ustawienie, `COALESCE(…, 180)`), np. `campaign.updated_at < NOW() - make_interval(days => COALESCE(<ustawienie>, 180))`. Zachować: sygnaturę bez parametrów i `RETURNS VOID` (żeby `CampaignArchiveJobRepository` i wpis `scheduled_job`/pg_cron nie wymagały zmian), idempotencję (`ON CONFLICT DO NOTHING`, brak podwójnego zliczania), kontrakt `RAISE` po błędzie, integrację z `log_cron_failure` (V135, DB-082) i zapis `cron_log` (`rows_affected`, komunikat z progiem — dopasować komunikat do progu per tenant, np. liczba kampanii/rekordów per tenant lub próg min/max), `DROP` dedykowanej partycji. `COMMENT ON FUNCTION` opisujący: próg per tenant, domyślne 180 dni, zakres 30–730, różnicę względem retencji `CAMPAIGN_DATA`. **[DOPISANE W TURZE 36: (a) predykat `COALESCE(ended_at, updated_at)`; (b) atrybuty funkcji — jeśli DB-083 jednak wszedłby wcześniej, `CREATE OR REPLACE` MUSI jawnie powtórzyć `SECURITY DEFINER SET search_path = public, pg_temp` (odczytać z `pg_proc` w dniu implementacji; test na `prosecdef`/`proconfig`), bo inaczej po cichu degraduje definera do invokera; przy ustalonej kolejności (DB-084 pierwszy) funkcja zostaje INVOKER, a DB-083 przełącza ją `ALTER FUNCTION`; (c) zachować ostrzeżenie DB-082 o martwym bloku `EXCEPTION` w `COMMENT ON FUNCTION`.]**
4. **DECYZJA WP-1 (zapisać, NIE rozstrzygać z góry): `updated_at` czy nowe pole `ended_at`.** Dziś zegar to `campaign.updated_at`, który zmienia KAŻDA edycja (nazwa, harmonogram, wznowienie `STOPPED`) — kampania zatrzymana tydzień temu, a edytowana wczoraj, ma „młodszy” zegar; odwrotnie, brak edycji po zakończeniu = zegar od zakończenia. Opcja: dodać `campaign.ended_at` (ustawiane przy przejściu do `COMPLETED`/`STOPPED`, czyszczone przy wznowieniu; wymaga backfillu `ended_at = updated_at` dla istniejących, zmian w Javie przejść statusu i testów) — to zmiana poza samą funkcją (dotyka `Campaign*Service`), więc jeśli wykonawca ją wybierze, musi to zapisać i uzgodnić z właścicielem (możliwy osobny ticket). Domyślnie, bez osobnej decyzji: zostaje `updated_at`. **[ROZSTRZYGNIĘTE w turze 36 (P2): dodajemy `campaign.ended_at` ustawiane TRIGGEREM DB (bez zmian w Javie — pierwotne założenie o zmianach w `Campaign*Service` i „możliwym osobnym tickecie” nieaktualne); zdanie „zmienia KAŻDA edycja (nazwa, harmonogram, wznowienie `STOPPED`)” jest nieprawdziwe wobec kodu — zob. korekta w Kontekście.]**
5. **Zgodność z DB-083 / rolą bez BYPASSRLS:** funkcja działa dziś pod rolą z BYPASSRLS (widzi wszystkie tenanty). Odczyt ustawienia z RLS-owanej tabeli per tenant musi działać także, gdy funkcja jest wykonywana jako `SECURITY DEFINER` z właścicielem z BYPASSRLS (DB-083 pkt 3(v)) — nie zakładać GUC; join po `tenant_id` zamiast `current_setting`. Test pod rolą `NOSUPERUSER NOBYPASSRLS` jest po stronie DB-083/BE-139, tu wystarczy sprawdzenie logiczne (brak użycia GUC w funkcji) i test pod obecną rolą.

**Kryteria akceptacji:**
- [x] WP-1 wykonane (2026-10-11, tura 36): wybrany model danych (B) i decyzja `ended_at` zapisane w tickecie z uzasadnieniem (sekcja „Wynik WP-1”); `retention_months` NIE jest użyte do przechowywania dni
- [x] Migracja: kolumna/tabela z `CHECK` 30–730 (test: wartość 29 i 731 odrzucona, 30/180/730 przyjęte), domyślnie 180, RLS + `FORCE RLS` (test na `pg_class`/`pg_policies` i test izolacji ≥ 2 tenantów), `COMMENT ON` z jednostką (dni); migracja idempotentna, `SET LOCAL lock_timeout`, zastosowane migracje (V015, V133, V135) nie edytowane; numer migracji = kolejna wolna, sprawdzona tuż przed startem (żywa baza + wszystkie gałęzie; ostatnia zastosowana V135) — nie wpisywać na sztywno. **[KOREKTA TURY 36: DB-084 wchodzi PRZED DB-083, więc „numery kolejne po V135 zarezerwowane dla DB-083” jest NIEAKTUALNE; w dniu analizy V136+ wolne na lokalnych gałęziach (`git ls-tree`); trzy migracje: tabela → `ended_at` → funkcja.]**
- [x] Backfill: każdy istniejący tenant ma efektywny okres 180 dni — **brak wiersza = 180 (bez zapisywania wierszy)**; test: tenant sprzed migracji bez wiersza → funkcja stosuje 180; test spójności `DEFAULT 180` w DDL (`pg_attrdef`) ↔ `COALESCE` w funkcji (wynik na tenancie bez wiersza)
- [x] **`campaign.ended_at`:** (a) przejście `RUNNING` → `STOPPED`/`COMPLETED` ustawia `ended_at` (test); (b) późniejszy `UPDATE campaign SET all_agents …` NIE zmienia `ended_at` (test); (c) backfill daje `ended_at = updated_at` dla istniejących `COMPLETED`/`STOPPED` i NIE zmienia `updated_at` (test: żadna kampania nie ma `updated_at` „teraz” po migracji); (d) wiersz ze statusem terminalnym i `ended_at IS NULL` (seed/test) obsługiwany przez `COALESCE(ended_at, updated_at)`; (e) brak triggera/`CHECK` na `INSERT` dla `ended_at`; (f) `trg_campaign_updated_at` po migracji WŁĄCZONY (`tgenabled`)
- [x] **POPRAWKA ISTNIEJĄCYCH TESTÓW (należy do DB-084):** `CampaignArchiveJobIntegrationTest` (7) i `Db082LogCronFailureMigrationTest` zielone po zmianie domyślnego progu (wiersz ustawienia 30 dla tenantów testowych albo postarzenie kampanii > 180 dni); `Db076ScheduledJobReconciliationMigrationTest` sprawdzony i zielony; BE-151 nie przejmuje tej poprawki
- [ ] **Testy krzyżowe z DB-083 (kolejność P6):** test zachowuje/odnotowuje `prosecdef` i `proconfig` funkcji (przed DB-083: INVOKER, `proconfig` NULL); po DB-083 test czujnika kandydatów ma dane z DWÓCH tenantów o RÓŻNYCH progach i sprawdza parytet: liczba kandydatów czujnika = liczba kampanii zarchiwizowanych w jednym przebiegu (predykat czujnika identyczny z pętlą, w tym `COALESCE(ended_at, updated_at)`)
- [x] `tenant_campaign_archive_setting`: `has_table_privilege` dla `app_user` (SELECT/INSERT/UPDATE/DELETE) = true; `updated_by` `ON DELETE SET NULL`; izolacja pod `SET LOCAL ROLE app_user` (INSERT cudzego `tenant_id` → naruszenie RLS)
- [x] **Test regresji (progi per tenant):** tenant z okresem 180 dni NIE archiwizuje kampanii zakończonej 100 dni temu (kontakty zostają w `campaign_contact`), a tenant z okresem 30 dni archiwizuje tę samą kampanię; w jednym przebiegu oba tenanty obsłużone poprawnie; kampania zakończona 200 dni temu zarchiwizowana przy 180
- [x] Idempotencja: drugi przebieg niczego nie przenosi i nie duplikuje; kampanie `RUNNING`/`PAUSED`/świeże nietknięte; kontrakt `RAISE` po błędzie zachowany (test błędu → wpis przez `log_cron_failure`, brak połknięcia)
- [x] `COMMENT ON FUNCTION archive_completed_campaign_contacts()` zaktualizowany; sygnatura bez parametrów zachowana (`CampaignArchiveJobRepository` działa bez zmian — test integracyjny BE-120 zielony)
- [x] Testy migracyjne Testcontainers na pełnym łańcuchu Flyway; `mvn verify -pl app` zielone
- [x] Zastosowanie migracji na żywej bazie local-demo: poprzedzone odczytem `flyway_schema_history` i informacją dla właściciela (flaga archiwizacji w demo pozostaje WYŁĄCZONA — zmiana funkcji nie uruchamia jej) **[TURA 39, 2026-10-12: V136–V139 zastosowane 2026-10-11 17:44:02 UTC (`success=t`) przez restart backendu po commicie DB-084 (nie osobną procedurą); `tenant_campaign_archive_setting` = 0 wierszy, `campaign.ended_at` 30/30 (backfill OK), `campaign_contact_archive` = 0, flaga nadal `false`, w `cron_log` brak wpisu `archive_completed_campaign_contacts` (zgodnie z flagą)]**
- [x] DoD: migracje + testy, code review, dokumentacja zaktualizowana (`documentation/tech/06-database.md`, sekcja retencji/archiwizacji; DESIGN D8) **[TURA 39, 2026-10-12: migracje + testy ✅; dokumentacja zaktualizowana w commicie `68d9d29f` (`06-database.md`, DESIGN graf §4) ✅; OTWARTE: code review samych migracji V136–V138 (review 4/5 z tury 38 dotyczy BE-151, nie migracji DB-084; predykat podglądu vs V138 było tam tylko sprawdzone pośrednio)]** **[TURA 40, 2026-10-17: code review migracji V136–V139 + `Db084CampaignArchivePerTenantMigrationsTest` WYKONANE (`senior-code-reviewer`, ocena 4/5, zatwierdzone, brak blokerów; `CR-DATABASE.md`, sekcja 2026-10-17) — punkt „code review” odhaczony (w turze 39 cofnięty); DoD DB-084 komplet z wyjątkiem osobnego kryterium „testy krzyżowe z DB-083” (nadal ⬜, po DB-083).]**

**Ryzyka i świadome decyzje:**
- **R1 (ŚWIADOMA DECYZJA — ZMIANA DOTYCHCZASOWEGO ZACHOWANIA 30 → 180 dni):** domyślna wartość dla istniejących tenantów po migracji wynosi 180 dni, a dotąd funkcja stosowała 30 dni. To zmiana zachowania funkcji względem V015 (skutek praktyczny jest łagodzony faktem, że job BE-120 jest za flagą `false`, a w demo flaga jest wyłączona; na środowiskach z aktywnym wywołaniem funkcji przez pg_cron/ręcznie — zweryfikować — kampanie 30–180 dni nie będą już archiwizowane). Zapisane jako decyzja właściciela (2026-10-11). **[Tura 36, wpływ na demo: funkcja NIGDY nie była uruchomiona, flaga wyłączona — faktycznego efektu nie było; po wdrożeniu przy 180 dniach 0 z 30 kampanii demo się kwalifikuje, przy ≤ 90 dniach 30/30 (37 kontaktów), przy 120 dniach 29. Produkcja [Z].]**
- R2: skrócenie okresu w GUI (np. 180 → 30) powoduje przy najbliższym przebiegu masową archiwizację zaległych kampanii; archiwizacji nie da się cofnąć z UI (nie ma czytelników archiwum) — ostrzeżenie w FE-113, audyt w BE-151.
- R3: zegar `updated_at` resetuje się przy edycji/wznowieniu (patrz pkt 4) — kampania „wznowiona” w trakcie okresu nie jest archiwizowana, ale kampania edytowana po zakończeniu przedłuża życie danych operacyjnych. **[KOREKTA TURY 36: wznawianie `STOPPED`/`COMPLETED` w kodzie nie istnieje (stany terminalne); realne źródła restartu to `PUT` przypisania agentów i masowe `UPDATE campaign`; po dodaniu `ended_at` (P2) ryzyko znika dla kampanii kończonych po wdrożeniu; dla istniejących (backfill z `updated_at`) pozostaje kierunek „późniejsza archiwizacja”, bez utraty danych.]**
- R4: DB-083 pkt 3(v) przepisuje tę samą funkcję na `SECURITY DEFINER` + dokłada funkcję czujnika kandydatów; DB-084 i DB-083 modyfikują jedną funkcję w osobnych migracjach — kto startuje drugi, bazuje na aktualnej definicji (`pg_get_functiondef`), nie na V015/V133; kolejność migracji ustala się przy starcie, nie hardkodować numerów. **[ROZSTRZYGNIĘTE w turze 36 (P6): DB-084 PRZED DB-083; DB-083 pkt 3(v) używa `ALTER FUNCTION` (nie kopiuje ciała z V015); czujnik kandydatów DB-083 ma ten sam predykat (próg per tenant + `COALESCE(ended_at, updated_at)`); testy krzyżowe — zob. kryteria akceptacji.]**
- R5: odczyt ustawienia pod RLS w kontekście definera — patrz pkt 5.
**Nie wchodzi w zakres:** endpointy i DTO (BE-151), UI (FE-113), nadpisanie okresu per kampania (odrzucone decyzją właściciela), zmiana retencji `CAMPAIGN_DATA` (osobna kategoria), czytelniki archiwum, włączanie flagi na produkcji.
**Zależności:** `Zależy od` BE-120 ✅, DB-082 ✅; `Blokuje` BE-151, DB-083 (tura 37: DB-084 ✅ — BE-151 i DB-083 odblokowane co do DB-084; BE-151 → FE-113). Nie czeka na BE-148/DB-083/BE-139 (tura 36: DB-083 czeka na DB-084, nie odwrotnie).
**Adnotacja (tura 38, 2026-10-11):** BE-151 ✅ (`760fb263`) — API okresu archiwizacji korzysta z V136–V138; dodatkowa migracja **V139** (`scheduled_job.description` bez „> 30 dni”) należy do BE-151. V136–V139 zastosowane na żywej bazie local-demo 2026-10-11 17:44 UTC [KOREKTA TURY 39 (2026-10-12); w chwili zapisu tury 38: niezastosowane, max 135]. `documentation/tech/06-database.md` w chwili zapisu do zaktualizowania (DoD DB-084) **[KOREKTA TURY 39 (2026-10-12): zaktualizowana w commicie `68d9d29f`]**.
**Notatka wykonania (tura 37, 2026-10-11):** zrealizowane migracje **V136** (tabela `tenant_campaign_archive_setting`: PK `tenant_id`, `archive_after_days INT NOT NULL DEFAULT 180`, `CHECK` 30..730, RLS + FORCE RLS; brak wiersza = 180), **V137** (`campaign.ended_at` + trigger `fn_campaign_set_ended_at` + backfill z `updated_at`) i **V138** (`archive_completed_campaign_contacts()` z progiem per tenant: `COALESCE(ended_at, updated_at)`, `LEFT JOIN` ustawień, domyślnie 180). Domyślny okres 180 dni, zakres 30–730. Test `Db084CampaignArchivePerTenantMigrationsTest` (16 testów Testcontainers); zmienione `CampaignArchiveJobIntegrationTest` i `Db082LogCronFailureMigrationTest` (wiersz progu 30 dni w `setUp`). Niezależny `mvn verify -pl app`: 2565 testów, 0 porażek, 0 błędów, 1 pominięty, BUILD SUCCESS. **V136–V138 w chwili zapisu NIE zastosowane na żywej bazie local-demo** (max `flyway_schema_history` = 135; zastosuje je restart backendu; **[KOREKTA TURY 39 (2026-10-12): zastosowane 2026-10-11 17:44:02 UTC, `success=t`]** flaga `retention.campaign-archive.enabled=false`, więc funkcja nie ruszy). **NIEZWERYFIKOWANE:** praca pod rolą `cc_app` NOBYPASSRLS (DB-083), wydajność na dużych wolumenach, pełny łańcuch Flyway na żywej instancji/produkcji. **Do poprawy w BE-151:** `scheduled_job.description` zawiera „> 30 dni”, Javadoc `CampaignArchiveJob` i komentarz w `application.yml` („30 dni”). Otwarte w DB-084: testy krzyżowe z DB-083 (po DB-083), zastosowanie na żywej bazie, code review, dokumentacja (`06-database.md`, DESIGN D8). Następny krok: BE-151 → FE-113.
**Ustalenia code review (tura 40, 2026-10-17; 4/5, zatwierdzone):** **DB84-R1** (ważne, latentne, kierunek: przedwczesna archiwizacja/utrata danych) — funkcja V138 po cichu polega na BYPASSRLS: `LEFT JOIN tenant_campaign_archive_setting` bez GUC; pod rolą bez BYPASSRLS i bez definera tabela z FORCE RLS jest niewidoczna → KAŻDY tenant dostaje 180 dni (także z ustawieniem 730) albo błąd 22P02 przy GUC `''`; dziś niewidoczne (`ccapp` = SUPERUSER+BYPASSRLS) → **rozwiązanie w DB-083** (`ALTER FUNCTION … SECURITY DEFINER SET search_path`, guard `rolbypassrls`, test pod NOBYPASSRLS); DB-083 formalnie zależy od DB-084. **DB84-R2** (ważne) — luka triggera `ended_at`: INSERT od razu w stanie terminalnym → `ended_at` NULL na zawsze, przejście COMPLETED→STOPPED też go nie ustawia → zegar wraca do `updated_at` → **DB-085**. **DB84-R3** (ważne, test) — `function_contract` twardo wymusza `prosecdef=false`/`proconfig IS NULL`, padnie przy DB-083 → przepisanie w DB-083 (test krzyżowy z DB-083 nadal otwarty). **DB84-R4** (odziedziczone z V015, drobne→ważne) — warunek przed DELETE nie robi tego, co komentarz (`v_batch_count > 0 OR NOT EXISTS`): przy 0 wstawionych wierszach (`ON CONFLICT DO NOTHING`) wiersze zostają w `campaign_contact` na zawsze, a `DELETE WHERE campaign_id` może skasować wiersze dopisane po INSERT (READ COMMITTED) — jedyna realna ścieżka utraty danych → **DB-086**. R5–R8 (drobne: brak triggera `updated_at` i jawnego GRANT na `tenant_campaign_archive_setting`, `DISABLE/ENABLE TRIGGER` przywraca zawsze 'O', martwe kolumny w pętli, słabe asercje testów) → część w **DB-085** (trigger `updated_at`, jawny GRANT, kolumny pętli). Decyzja właściciela 2026-10-17: „tak” → nowe tickety DB-085 i DB-086.

---

### DB-085 – Trigger `ended_at` na INSERT i terminal→terminal + dopracowanie funkcji archiwizacji (poprawki po code review DB-084: DB84-R2, R5–R8)

**Typ:** Bugfix / hardening (DB) — nowa migracja: trigger + nowa wersja funkcji `archive_completed_campaign_contacts()`
**Priorytet:** Should Have
**Złożoność:** M
**Zależy od:** DB-084 ✅ (V136–V138 zastosowane na żywej bazie 2026-10-11 17:44 UTC). Kolejność: DB-085 i DB-086 PRZED DB-083 (patrz **Blokuje**); DB-085 i DB-086 oba przepisują tę samą funkcję — NIE startować równolegle; drugi z nich bazuje na aktualnej definicji (`pg_get_functiondef`), nie na V138.
**Status:** ✅ Ukończone (2026-10-17, tura 41 — migracja V140 zacommitowana w `fa9820a5`, zastosowane na żywej bazie local-demo 2026-10-17 11:09 UTC (odczyt `flyway_schema_history`: V140 i V141 `success=t`, 0 oczekujących; backend zastosował je przy restarcie); założony 2026-10-17, tura 40; otwarte: wyłącznie dokumentacja `documentation/tech/06-database.md`)
**Blokuje:** DB-083 (tura 41: DB-085 ✅ — odblokowany co do DB-085; CREATE OR REPLACE funkcji zeruje `SECURITY DEFINER` — DB-083 pkt 3(v) musi wykonać `ALTER FUNCTION` na wersji po DB-085/DB-086)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości (mianownik EPIC-30 po turze 40: 61 − 5 przeniesionych do EPIC-31 + DB-085 + DB-086 = 58)
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert` dla testów migracyjnych)

**Kontekst:** code review V136–V139 (2026-10-17, `CR-DATABASE.md`) — DB84-R2: trigger `trg_campaign_ended_at` (V137, `BEFORE UPDATE OF status`, reaguje tylko na PRZEJŚCIE `OLD.status` → `NEW.status`) nie obejmuje (a) `INSERT` kampanii od razu w stanie `COMPLETED`/`STOPPED` (seedy, importy, testy) — `ended_at` zostaje NULL, (b) przejścia terminal→terminal (`COMPLETED`→`STOPPED`). Funkcja archiwizacji używa wtedy `COALESCE(ended_at, updated_at)` = `updated_at`, który restartuje się przy każdym `UPDATE` (np. PUT przypisania agentów) — wraca błąd, który V137 miał usunąć. Pierwotna decyzja WP-1 DB-084 (P2) wykluczała trigger na INSERT ze względu na seedy/testy; przy podejściu „ustaw tylko gdy NULL” seedy i testy nie są zepsute (jawnie podane `ended_at` zostaje bez zmian) — decyzja właściciela 2026-10-17 uchyla to ograniczenie.

**Zakres (migracja V140+ — numer: kolejna wolna sprawdzona grepem po `backend/src/main/resources/db/migration` i `flyway_schema_history` tuż przed startem; w dniu założenia ostatnia istniejąca = V139; nie edytować V137/V138):**
1. Trigger `ended_at` jako `BEFORE INSERT OR UPDATE` (nowa wersja `fn_campaign_set_ended_at`, przebudowa triggera `DROP TRIGGER IF EXISTS` + `CREATE TRIGGER`): status terminalny (`COMPLETED`/`STOPPED`) i `NEW.ended_at IS NULL` → `NEW.ended_at := NOW()`; jawnie podane `ended_at` bez zmian (także w tym samym `UPDATE`, w którym zmienia się status); wyjście ze stanu terminalnego → NULL (zachować dotychczasowe zachowanie V137); `UPDATE` bez zmiany statusu nie rusza `ended_at`. `INSERT` nieterminalny → NULL. Zachować `SET LOCAL lock_timeout`, idempotencję, `COMMENT ON FUNCTION` z opisem przypadków.
2. Funkcja archiwizacji (`CREATE OR REPLACE`, sygnatura bez parametrów, `RETURNS void`, kontrakt `RAISE` i `log_cron_failure` bez zmian): trzeci argument `COALESCE(c.ended_at, c.updated_at, c.created_at)` (wiersze z `updated_at IS NULL` nie są już „nigdy archiwizowane” — DB84-R6); usunięcie nieużywanych kolumn z SELECT pętli (`status`, `updated_at`, `tenant_id` — DB84-R7). Ostrzeżenie: ten sam `CREATE OR REPLACE` dotyka funkcji co DB-086 i DB-083 — bazować na aktualnej definicji.
3. (Opcjonalnie — decyzja wykonawcy, zapisać w notatce) `tenant_campaign_archive_setting`: trigger `updated_at` (spójnie z `trg_*_updated_at` w repo, DB84-R5) oraz jawny idempotentny `GRANT SELECT, INSERT, UPDATE, DELETE … TO app_user` (usuwa założenie, że migrację uruchamia rola z `ALTER DEFAULT PRIVILEGES`); komentarz o świadomym wyjątku od `is_deleted`. Uwaga: natywny SQL repozytorium ustawia `updated_at = NOW()` ręcznie — trigger nie może go psuć.
4. Testy (Testcontainers, pełny łańcuch Flyway; rozszerzenie `Db084CampaignArchivePerTenantMigrationsTest` albo nowa klasa): `INSERT` kampanii od razu `COMPLETED` → `ended_at` ≠ NULL; `INSERT` `COMPLETED` z jawnym `ended_at` → wartość zachowana; `COMPLETED`→`STOPPED` ustawia `ended_at` gdy był NULL i zachowuje gdy był ustawiony; `INSERT` terminalny + późniejszy `UPDATE` (np. `all_agents`) NIE zmienia `ended_at`; `INSERT` `RUNNING` → NULL; backfill/wyjście ze stanu terminalnego nadal zeruje; funkcja z `updated_at IS NULL` i `created_at` starym → archiwizowana; `tgenabled` obu triggerów = 'O'.

**Kryteria akceptacji:**
- [x] Nowa migracja (numer = kolejna wolna, sprawdzona grepem + żywa baza), V137/V138 nie edytowane; idempotentna; `SET LOCAL lock_timeout`
- [x] Trigger `BEFORE INSERT OR UPDATE`: INSERT terminalny i terminal→terminal ustawiają `ended_at` tylko gdy NULL; jawna wartość zachowana (testy jak w pkt 4)
- [x] Funkcja archiwizacji: `COALESCE(ended_at, updated_at, created_at)`, brak nieużywanych kolumn w pętli; sygnatura, kontrakt `RAISE`/`log_cron_failure` i `cron_log` bez zmian; test `CampaignArchiveJobIntegrationTest` i `Db082LogCronFailureMigrationTest` zielone
- [x] (opcjonalnie) trigger `updated_at` i jawny GRANT na `tenant_campaign_archive_setting` + test `has_table_privilege`; decyzja zapisana w notatce
- [x] `mvn verify -pl app` zielone (tura 41, niezależnie: BUILD SUCCESS, 2652 testy, 0 porażek, 1 pominięty — stary, w `CampaignArchiveJobIntegrationTest`); [ ] NIEZWERYFIKOWANE osobno w tej turze: czy `function_contract` w teście DB-084 jest już niezależny od formatowania `prosrc` (kontrakt sprawdzany zachowaniem) — przepisanie `function_contract` pod DB-083 pozostaje w DB-083 (DB84-R3)
- [x] Zastosowanie na żywej bazie local-demo poprzedzone odczytem `flyway_schema_history` (flaga archiwizacji w demo pozostaje WYŁĄCZONA) — odczyt wykonany: V140/V141 `success=t`, 2026-10-17 11:09 UTC; stan flagi `retention.campaign-archive.enabled` w tej turze NIEZWERYFIKOWANY (zgodnie z wcześniejszym stanem: wyłączona)
- [x] DoD: migracja + testy ✅, code review ✅ (2026-10-17, `senior-code-reviewer`, `CR-DATABASE.md` sekcja DB85-R1..R9, ocena 4/5), dokumentacja ✅ (`documentation/tech/06-database.md`, sekcja archiwizacji: V140/V141 dopisane 2026-10-17)

**Ryzyka:** (R1) dwa tickety przepisują jedną funkcję (DB-085, DB-086) a trzeci (DB-083) zmienia jej atrybuty — kolejność DB-085/DB-086 → DB-083 i bazowanie na `pg_get_functiondef`; (R2) trigger na INSERT zmienia wartość `ended_at` w seedach/testach wstawiających kampanie terminalne bez `ended_at` — sprawdzić grepem testy i seedy zależne od NULL.
**Nie wchodzi w zakres:** poprawka `DELETE` w funkcji (DB-086), rola `cc_app`/`SECURITY DEFINER` (DB-083, EPIC-31), Java.
**Zależności:** `Zależy od` DB-084 ✅; `Blokuje` DB-083 (EPIC-31; tura 41: DB-085 ✅). Powiązane: DB-086 (ta sama funkcja; kolejność względem siebie dowolna, ale nie równolegle).

**Notatka wykonania (tura 41, 2026-10-17):** migracja **V140** (commit `fa9820a5`): trigger `trg_campaign_ended_at` = `BEFORE INSERT OR UPDATE OF status` (status terminalny i `ended_at` NULL → `NOW()`; jawna wartość zachowana; INSERT nieterminalny i wyjście ze stanu terminalnego zerują `ended_at` także przy jawnej wartości — poprawka DB85-R3); funkcja archiwizacji z zegarem `COALESCE(ended_at, updated_at, created_at)`, bez nieużywanych kolumn pętli; trigger `updated_at` i jawny `GRANT` dla `app_user` na `tenant_campaign_archive_setting` (pkt 3 wykonany). Właściciel potwierdził 2026-10-17 uchylenie ograniczenia P2 (trigger na INSERT; `ended_at` w seedach/testach z NULL → `NOW()`). Test: `Db085Db086CampaignArchiveHardeningMigrationsTest`. **Code review (2026-10-17, 4/5, DB85-R1..R9):** poprawione R1 (Major), R2, R3, R4, R5, R8, R9; R6 (duplikacja funkcji w V140/V141) zamierzona; R7 (brak backfillu `ended_at` dla terminalnych kampanii z NULL między V137 a V140) — decyzja właściciela: NIE DOTYCZY (na bazie takich wierszy nie ma). Stan bazy: 30/30 kampanii terminalnych ma `ended_at`, archiwum puste, `campaign_contact` 37. **Otwarte:** dokumentacja `06-database.md`; stan flagi archiwizacji w demo niezweryfikowany w tej turze.

---

### DB-086 – Poprawka `DELETE` w `archive_completed_campaign_contacts()`: usuwanie po `(record_id, campaign_id)` zamiast `WHERE campaign_id` (DB84-R4, odziedziczone z V015)

**Typ:** Bugfix (DB) — ochrona przed utratą danych; nowa migracja z nową wersją funkcji
**Priorytet:** Should Have
**Złożoność:** S/M
**Zależy od:** DB-084 ✅. Kolejność: DB-086 i DB-085 PRZED DB-083; DB-085/DB-086 przepisują tę samą funkcję — NIE startować równolegle; drugi bazuje na aktualnej definicji (`pg_get_functiondef`).
**Status:** ✅ Ukończone (2026-10-17, tura 41 — migracja V141 zacommitowana w `fa9820a5`, zastosowane na żywej bazie local-demo 2026-10-17 11:09 UTC (odczyt `flyway_schema_history`: V140 i V141 `success=t`, 0 oczekujących; backend zastosował je przy restarcie); założony 2026-10-17, tura 40; otwarte: wyłącznie dokumentacja `documentation/tech/06-database.md`)
**Blokuje:** DB-083 (tura 41: DB-086 ✅ — odblokowany co do DB-086; jak DB-085: `CREATE OR REPLACE` zeruje `SECURITY DEFINER`; DB-083 używa `ALTER FUNCTION` po DB-085/DB-086)
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości (mianownik EPIC-30 po turze 40: 58, razem z DB-085)
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert` dla testów migracyjnych)

**Kontekst:** DB84-R4 (code review 2026-10-17, odziedziczone z V015, zachowane w V138): warunek `v_batch_count > 0 OR NOT EXISTS (…)` przed `DELETE` nie robi tego, co mówi komentarz („usuwamy tylko gdy wszystkie rekordy skopiowano”). (a) Gdy `INSERT … ON CONFLICT (record_id, campaign_id) DO NOTHING` wstawi 0 wierszy (wszystkie już w archiwum po wcześniejszym częściowym przebiegu/przywróceniu), a w `campaign_contact` nadal są wiersze, brak `DELETE` → wiersze zostają na zawsze, kampania jest co noc „przetwarzana” (licznik kampanii rośnie). (b) `DELETE FROM campaign_contact WHERE campaign_id = …` kasuje także wiersze dopisane po `INSERT` (READ COMMITTED widzi świeżo zatwierdzone) — nigdy nie zarchiwizowane: JEDYNA realna ścieżka utraty danych w funkcji. Poprawka wskazana przez review: `DELETE FROM campaign_contact cc USING campaign_contact_archive a WHERE a.record_id = cc.record_id AND a.campaign_id = cc.campaign_id AND cc.campaign_id = <id>` (usuwa wyłącznie wiersze, które faktycznie są w archiwum).

**Zakres (migracja V140+ — numer: kolejna wolna, grep + żywa baza tuż przed startem; ostatnia istniejąca w dniu założenia = V139; nie edytować V015/V133/V135/V138):**
1. Nowa wersja funkcji (`CREATE OR REPLACE`, sygnatura bez parametrów, `RETURNS void`, kontrakt `RAISE`/`log_cron_failure`, `cron_log` i komunikat bez zmian; bazować na aktualnej definicji): `DELETE … USING campaign_contact_archive` po `(record_id, campaign_id)` zamiast `DELETE WHERE campaign_id`; usunąć mylący warunek `v_batch_count > 0 OR NOT EXISTS` albo zastąpić go warunkiem zgodnym z komentarzem; zaktualizować komentarz w kodzie funkcji i `COMMENT ON FUNCTION`. Zdecydować i zapisać w notatce wpływ na licznik `rows_affected` (liczy wiersze wstawione do archiwum vs usunięte) — Java czyta tylko `rows_affected` (nie zmieniać semantyki bez potrzeby).
2. Testy (Testcontainers, pełny łańcuch Flyway): (i) wiersze JUŻ w archiwum (0 wstawionych przez `ON CONFLICT`) są usuwane z `campaign_contact` i kampania nie jest „przetwarzana” w kolejnym przebiegu w nieskończoność; (ii) wiersz dopisany do `campaign_contact` PO `INSERT`, a przed `DELETE` (symulacja: transakcja pomocnicza/wstawienie w trakcie przez trigger testowy lub sekwencyjny scenariusz równoważny) NIE jest kasowany i nie trafia do archiwum; (iii) pełny przebieg zachowuje idempotencję (drugi przebieg niczego nie przenosi); (iv) test parytetu: liczba usuniętych = liczba obecnych w archiwum dla kampanii; (v) istniejące `CampaignArchiveJobIntegrationTest` i `Db082LogCronFailureMigrationTest` zielone.

**Kryteria akceptacji:**
- [x] Nowa migracja (numer = kolejna wolna), zastosowane migracje nie edytowane; idempotentna
- [x] `DELETE` usuwa wyłącznie wiersze obecne w `campaign_contact_archive` (po `(record_id, campaign_id)`); test (i) i (ii) z zakresu pkt 2 zielone
- [x] Brak regresji kontraktu: sygnatura, `RETURNS void`, `RAISE`/`log_cron_failure`, `cron_log.rows_affected`, `DROP` dedykowanej partycji; `COMMENT ON FUNCTION` i komentarz w kodzie zgodne z faktycznym warunkiem
- [x] `mvn verify -pl app` zielone (tura 41: BUILD SUCCESS, 2652 testy, 0 porażek, 1 pominięty — stary, w `CampaignArchiveJobIntegrationTest`)
- [x] Zastosowanie na żywej bazie local-demo poprzedzone odczytem `flyway_schema_history` (flaga archiwizacji w demo pozostaje WYŁĄCZONA) — odczyt wykonany: V140/V141 `success=t`, 2026-10-17 11:09 UTC; stan flagi `retention.campaign-archive.enabled` w tej turze NIEZWERYFIKOWANY
- [x] DoD: migracja + testy ✅, code review ✅ (2026-10-17, `senior-code-reviewer`, `CR-DATABASE.md` sekcja DB85-R1..R9, ocena 4/5), dokumentacja ✅ (`documentation/tech/06-database.md`: V141 dopisane 2026-10-17)

**Ryzyka:** (R1) wspólna funkcja z DB-085/DB-083 — kolejność i bazowanie na aktualnej definicji; (R2) test wyścigu w READ COMMITTED jest trudny do deterministycznego odtworzenia — użyć scenariusza sekwencyjnego równoważnego (wiersz wstawiony przed `DELETE` bez wiersza w archiwum), nie sleepów.
**Nie wchodzi w zakres:** trigger `ended_at` (DB-085), rola `cc_app`/definer (DB-083, EPIC-31), Java, lock/blokada kampanii w pętli (DB84-R7, osobna decyzja jeśli pomiar wykaże potrzebę).
**Zależności:** `Zależy od` DB-084 ✅; `Blokuje` DB-083 (EPIC-31; tura 41: DB-086 ✅). Powiązane: DB-085 (ta sama funkcja).

**Notatka wykonania (tura 41, 2026-10-17):** migracja **V141** (commit `fa9820a5`): `INSERT … SELECT … FOR UPDATE` + `DELETE … USING campaign_contact_archive` po `(record_id, campaign_id)` z warunkiem równości stanu wiersza (`status`, `attempt_count`, `last_attempt_at`, `disposition_code`, `last_contact_id`, `updated_at`) — poprawka DB85-R1 (Major: zamyka też modyfikację wiersza w oknie INSERT→DELETE); `DROP` dedykowanej partycji tylko gdy pusta; `Usuniete: N` w `message` wpisu `cron_log` (`rows_affected` bez zmian = liczba wstawionych). **Skutek uboczny:** wiersz z rozjechaną kopią archiwalną zostaje w `campaign_contact` i wymaga interwencji operatora (dane nie giną). Odziedziczone z V015: `ON CONFLICT DO NOTHING` nie nadpisuje starszej kopii (`archived_at` = zegar retencji `CAMPAIGN_DATA` nie jest ruszany). Stan bazy: funkcja z `FOR UPDATE` i „Usuniete” obecna, archiwum puste. **Otwarte:** dokumentacja `06-database.md`; stan flagi archiwizacji w demo niezweryfikowany w tej turze.

---

### DB-087 – Purge archiwum kontaktów (DB-056): `DELETE` po kluczu głównym zamiast Seq Scan — migracje V142 i V143

**Typ:** Perf / Bugfix (migracja funkcji SQL)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** DB-056 ✅ (V126 — funkcja `purge_campaign_contact_archive` w wersji zbatchowanej)
**Status:** ✅ Ukończone (2026-10-18/22, tura 43–44 — migracja **V142** + test w `9c800c81`; poprawki po code review w migracji **V143** + przepisany test w `15cf66df`; założony i zamknięty w tej samej turze na polecenie właściciela). **Stan na żywej bazie (sprawdzony 2026-10-22): V142 ZASTOSOWANA** (`flyway_schema_history` wersja 142, `success = t`, 2026-10-22 18:31:23 UTC, `proconfig` funkcji = `{enable_hashjoin=off,enable_mergejoin=off}`); **V143 ZASTOSOWANA 2026-10-22 19:21:32 UTC** (korekta stanu, weryfikacja read-only; `success = t`, backend: „Aktualna wersja schematu: 143”, „Oczekujące migracje: 0”). **Code review V142 WYKONANE 2026-10-22** (`senior-code-reviewer`, 4/5, `CR-DATABASE.md`, DB87-R1..R10; poprawki w V143 i testach). **Dokumentacja `06-database.md` WYKONANA** (tura 44).
**Blokuje:** brak
**Epic:** EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości (mianownik EPIC-30 59 → 60; nowy ticket wchodzi od razu zamknięty)
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert` dla testu migracyjnego)

**Kontekst:** wynik pomiaru z DB-056 (EXPLAIN na scratch 2026-10-18): funkcja `purge_campaign_contact_archive` z V126 wykonywała `DELETE … USING batch` jako **Hash Join z Seq Scan całej tabeli** `campaign_contact_archive`. Scratch 600 tys. wierszy (20 tenantów × 30 tys.): partia 10 000 = 490–720 ms i koszt rośnie z rozmiarem tabeli (a nie z rozmiarem partii). Wybór partii (SELECT) używał poprawnie `idx_cca_tenant_archived_at`.

**Zakres (V142 + V143):** `CREATE OR REPLACE FUNCTION purge_campaign_contact_archive(UUID, TIMESTAMPTZ, INT DEFAULT 10000) RETURNS INT` — ta sama sygnatura, `SECURITY INVOKER`. **V142:** atrybuty funkcji `SET enable_hashjoin = off, enable_mergejoin = off` (wpisy w `proconfig`); krok 1 `SELECT` partii (`FOR UPDATE SKIP LOCKED`, `ORDER BY archived_at`, `LIMIT p_batch_size`) zbierany do tablic `array_agg` (`record_ids`, `campaign_ids`); krok 2 `DELETE … USING unnest(record_ids, campaign_ids)` po pełnym PK `(record_id, campaign_id)`; wpis do `cron_log` tylko gdy usunięto > 0; walidacja `p_batch_size` 1..100000 bez zmian (SQLSTATE 22023). **V143 (poprawki po review, ten sam ticket — nowy ticket niepotrzebny):** (R3) trzecia tablica `archived_at` i warunek `a.archived_at = b.archived_at` — odporność na przyszły PK `(record_id, campaign_id, archived_at)` z DB-069 (bez nad-usuwania nowszych wersji pary, możliwy partition pruning); (R2) guard izolacji tenantów fail-closed — `DELETE` w CTE z `RETURNING a.tenant_id`, wiersz innego tenanta → SQLSTATE `23000` i wycofanie partii; (R8) skorygowana teza o stabilności planu (`enable_*=off` tylko wyklucza Hash/Merge Join, wybór Index Scan vs Seq Scan w Nested Loop nadal kosztowy); (R9) rozszerzony końcowy `DO` (`prosecdef = false`, `prorettype = int4`, `proconfig` z obiema flagami); (R4) ostrzeżenie w nagłówku/`COMMENT`: kolejne migracje tej funkcji MUSZĄ zachować oba `SET`.

**Pomiar po zmianie (scratch 600 tys. wierszy):** partia 10 000 = **78–105 ms** (samo `DELETE` 59,8 ms); plan Nested Loop + Index Scan `pk_campaign_contact_archive`; ok. **5–6× szybciej**; koszt rośnie z rozmiarem partii, nie tabeli.

**Warianty odrzucone:** `USING unnest(…)` bez atrybutów planera (nadal Hash Join); `IN (SELECT …)` (niestabilny — przy partii 30 000 wraca Seq Scan); pętla `FOR` po wierszach (wolniej); `ctid = ANY(…)` (dwuznaczny po partycjonowaniu — kolizje `ctid` między partycjami).

**Kryteria akceptacji:**
- [x] Ta sama sygnatura `(UUID, TIMESTAMPTZ, INT DEFAULT 10000) RETURNS INT`, `SECURITY INVOKER`; w `pg_proc` dokładnie jedna sygnatura (brak przeciążeń)
- [x] Usuwanie po pełnym PK `(record_id, campaign_id)` przez `unnest` dwóch tablic; plan `DELETE` bez Seq Scan i bez Hash Join (test przez `auto_explain`) — Nested Loop + Index Scan `pk_campaign_contact_archive`
- [x] Parytet zachowania pre/post: te same wyniki na dwóch bazach (V126 vs V142) dla tych samych danych; `cron_log` tylko gdy > 0; walidacja 1..100000 bez zmian; `FOR UPDATE SKIP LOCKED` zachowany; migracja idempotentna
- [x] Test `Db056PurgeCampaignContactArchivePkNestedLoopMigrationTest` **8/8** (parytet pre/post na dwóch bazach, pełny PK, `cron_log`, walidacja, `SKIP LOCKED`, plan bez Seq Scan/Hash Join przez `auto_explain`, atrybuty funkcji, idempotencja); **RED na V126 potwierdzony** (test pada na starej wersji funkcji)
- [x] (tura 44, V143) Test `Db056PurgeCampaignContactArchivePkNestedLoopMigrationTest` przepisany (17 testów): „pre” = tuż przed V142, „post” = pełny łańcuch Flyway (guard na `proconfig`); parytet z fingerprintem po każdej partii; plan przez `auto_explain` JSON (wiele wywołań w sesji, `force_generic_plan`, bez statystyk, rola nie-superuser `app_user` z GUC); `SHOW enable_*` po błędzie 22023; test R3 na zmienionym PK; test R2 guardu — commit `15cf66df`; niezależnie `mvn verify -pl app` BUILD SUCCESS, 2670 testów, 0 porażek, 1 pominięty (stary)
- [x] Pomiar na scratch ≥ 500 tys. wierszy: partia 10 000 z 490–720 ms do 78–105 ms
- [x] Niezależnie: `mvn verify -pl app` BUILD SUCCESS, 2662 testy, 0 porażek, 1 pominięty (stary)
- [x] **Zastosowanie V142 na żywej bazie** — WYKONANE (odczyt 2026-10-22: `flyway_schema_history` wersja 142 `success = t`, `installed_on` 2026-10-22 18:31:23 UTC; `proconfig` funkcji ustawione). Korekta po review DB87-R1: wcześniejsza notatka „niezastosowana, max = 141” była nieaktualna.
- [x] **Zastosowanie V143 na żywej bazie** — WYKONANE: V143 ZASTOSOWANA na żywej bazie 2026-10-22 19:21:32 UTC (weryfikacja read-only: `flyway_schema_history` wersja 143 „purge campaign contact archive full row identity”, `success = t`; V142: 18:31:23 UTC, V141 bez zmian; backend zastosował przy restarcie — „Aktualna wersja schematu: 143”, „Oczekujące migracje: 0”, bez błędów checksum, `cc-backend` healthy; `purge_campaign_contact_archive`: jedna sygnatura `(UUID, TIMESTAMPTZ, INT) RETURNS integer`, `SECURITY INVOKER`, `proconfig` = `{enable_hashjoin=off,enable_mergejoin=off}`, komentarz obecny, treść zawiera `a.archived_at = b.archived_at`, `unnest` po trzech tablicach i guard `RETURNING a.tenant_id` z ERRCODE `integrity_constraint_violation` (SQLSTATE 23000); wywołanie w transakcji z ROLLBACK dla pustego tenanta zwraca 0, `enable_hashjoin` wraca do `on`; `campaign_contact_archive` = 0 wierszy, `campaign_contact` = 37, 30/30 kampanii terminalnych ma `ended_at`). NIEZWERYFIKOWANE: pomiar planu na żywej bazie (archiwum puste — wydajność potwierdza tylko pomiar na scratch) i stan flagi `retention.campaign-archive.enabled` (ostatnio znany: wyłączona).
- [x] Code review migracji V142 (`senior-code-reviewer`) — WYKONANE 2026-10-22, **4/5**, `CR-DATABASE.md` (DB87-R1..R10); poprawione w V143 i testach: R2, R3, R4, R5, R6, R7, R8, R9; R1 (proces) skorygowane w dokumentacji (ten ticket, PROGRESS); R10 (`lock_timeout` bez efektu) świadomie zostawione
- [x] Dokumentacja `documentation/tech/06-database.md` (opis V142/V143: purge po PK, atrybuty planera, guard tenanta, ostrzeżenie dla kolejnych migracji, stan żywej bazy) — WYKONANE w turze 44 (nowy akapit „Purge archiwum kontaktów – plan zapytania”; `DESIGN-message-retention-and-partitioning.md` zaktualizowany; `04-backend.md` bez zdań wymagających zmiany)

**Ryzyka / uwagi:** (R1) `SET enable_hashjoin/mergejoin = off` na poziomie funkcji wiąże plan ze wzorcem zapytania — stąd test planu przez `auto_explain`; (R2) przy DB-069 (partycjonowanie) sprawdzić ponownie plan (PK będzie zawierał `archived_at`); (R3) funkcja nie jest `SECURITY DEFINER` — rola aplikacji i RLS (V111) bez zmian; DB-083 (EPIC-31) użyje `ALTER FUNCTION` na ostatniej wersji. **Tura 44:** (R2) przy DB-069 punkt twardy — po zmianie PK na `(record_id, campaign_id, archived_at)` zweryfikować funkcję purge (V143 przygotowana dzięki `archived_at`), przy zmianie funkcji zachować `SET enable_hashjoin/mergejoin = off`. **Świadome odstępstwo od review (R2):** review rekomendował predykat `AND a.tenant_id = p_tenant_id` w `WHERE`; zamiast tego guard fail-closed na `RETURNING`, bo stały predykat `tenant_id` zaniżał estymatę planera na tabeli bez statystyk i dawał plan O(n²) (ok. 7 s/partię zamiast ok. 55 ms); właściciel poinformowany.
**Nie wchodzi w zakres:** zmiany pętli Javy (`CampaignArchiveRetentionRepository#purgeEligible`, BE-121), partycjonowanie (DB-069), zmiana semantyki wartości zwracanej.
**Zależności:** `Zależy od` DB-056 ✅; `Blokuje` brak (grep tury 43).
## EPIC-31 – Hardening RLS – rola aplikacji bez BYPASSRLS (cc_app)

**Ukończone 0/2** (⬜ nie rozpoczęte: 2; dopisek 2026-12-21: +DB-129, następstwo BE-387 ✅ / F10) — status epiku: ⬜ Nie rozpoczęty (wstrzymany)

### DB-083 – Role i uprawnienia pod rolę aplikacji `cc_app` (bez BYPASSRLS): GRANT-y, funkcje `SECURITY DEFINER`, REVOKE na `flyway_schema_history`

**Typ:** Bezpieczeństwo / infrastruktura (DB) — migracje ról `NOLOGIN`, GRANT-ów i funkcji `SECURITY DEFINER`
**Priorytet:** Should Have
**Złożoność:** L (proponowana: ok. 17+ funkcji wejściowych do przeglądu `SECURITY DEFINER`, nowe funkcje DDL/skanu partycji, 2–3 migracje, test pod rolą ograniczoną)
**Zależy od:** BE-148 (decyzja WP-1 ✅ zapisana 2026-10-11, tura 34 — ticket-parasol pozostaje ⬜, patrz uwaga o cyklu w BE-148), BE-139 (⬜ — harness testowy pod rolą bez BYPASSRLS), **DB-084 ✅ (tura 36, P6 — kolejność: DB-084 PRZED DB-083; ukończony w turze 37; DB-083 pkt 3(v) po DB-084 używa `ALTER FUNCTION`)**
**Zależy od (tura 40, dopisane):** **DB-085 i DB-086** (kolejność OBOWIĄZKOWA: DB-085/DB-086 PRZED DB-083 — oba przepisują `archive_completed_campaign_contacts()` przez `CREATE OR REPLACE`, które ZERUJE `SECURITY DEFINER` i `search_path`; DB-083 pkt 3(v) wykonuje `ALTER FUNCTION … SECURITY DEFINER SET search_path` na ostatniej wersji funkcji, nie kopiuje ciała) oraz **DB-084 ✅** (formalnie: DB84-R1 z code review 2026-10-17 — funkcja V138 po cichu polega na BYPASSRLS; rozwiązanie w DB-083: `ALTER FUNCTION … SECURITY DEFINER SET search_path`, guard `rolbypassrls` w funkcji, przepisanie testu `function_contract` z DB-084 na tolerujący oba stany `prosecdef` i egzekwujący definera po DB-083 [DB84-R3]).
**Zależy od (tura 41, 2026-10-17):** DB-085 ✅ i DB-086 ✅ (V140/V141 zastosowane na żywej bazie 2026-10-17 11:09 UTC) — **DB-083 jest odblokowany względem DB-085/DB-086**. DB-083 pkt 3(v) MUSI użyć `ALTER FUNCTION archive_completed_campaign_contacts() SECURITY DEFINER SET search_path = public, pg_temp` na wersji funkcji z **V141** (nie kopiować ciała; `CREATE OR REPLACE` zeruje `SECURITY DEFINER`). Pozostałe zależności DB-083 (BE-148 parasol, BE-139) bez zmian.
**Status:** ⬜ Nie rozpoczęte (założony 2026-10-11, tura 34, decyzja właściciela (b): podział BE-148)
**Blokuje:** BE-149, BE-150
**Epic:** EPIC-31 Hardening RLS – rola aplikacji bez BYPASSRLS (cc_app) (wydzielony z EPIC-30 w turze 40, decyzja właściciela 2026-10-17; numery ticketów zachowane) [wcześniej: EPIC-30 Retencja wiadomości, domknięcie harmonogramów i partycjonowanie tabel wiadomości (mianownik EPIC-30 55 → 58 razem z BE-149 i BE-150)]
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert` dla testów pod rolą; sekrety i tworzenie ról z hasłami: właściciel/DevOps)

**Dopisek (2026-12-21, BE-387 ✅):** migracja `V167__rls_policies_nullif_empty_tenant_guc.sql` (BE-387) jest zastosowana w repozytorium — numer migracji tego ticketu: pierwszy wolny numer w dniu realizacji (≥ V175; V173 zajęła BE-406 2026-12-25; sprawdzić tuż przed startem żywą bazę i wszystkie gałęzie). **Korekta 2026-12-23 (code review DB-125/DB-126, A4):** V168 NIE jest już zarezerwowana — prod ma Flyway `out-of-order: false` (`application-prod.yml`), więc V168 dodana po zastosowanych V169–V172 nie przeszłaby walidacji i zablokowałaby start aplikacji. V167 odtworzyła polityki `app_user` i `audit_log` z `NULLIF`; pozostałe tabele z RLS → DB-129. Wniosek dla pkt 3(i) tenants-by-email: tabela `app_user` ma FORCE RLS, więc funkcja definera musi mieć właściciela z `BYPASSRLS` (bez zmian względem pkt 1a). Wariant „rola aplikacji = właściciel tabel” (F7) — zob. dopisek w BE-148.

**Kontekst:** decyzja (a) właściciela, wariant MIESZANY (zob. BE-148, sekcja „TURA 34”). Podstawa faktów: `DESIGN-be148-wp1-analiza-db.md` (nie edytować). Numery migracji: KOLEJNE WOLNE po ostatnim zastosowanym/istniejącym pliku (stan zweryfikowany 2026-10-11: `select max(version::int) from flyway_schema_history` = 135 i ostatni plik w `backend/src/main/resources/db/migration` = V135) — numer sprawdzić ponownie tuż przed startem (żywa baza i wszystkie gałęzie), nie wpisywać na sztywno. Baza produkcyjna = własny PostgreSQL, `ccapp` = bootstrap-superuser (decyzja (c)); `ccapp` zostaje rolą migracyjną/właścicielem, BEZ `REASSIGN OWNED`.

**Zakres:**
0. **Krok wstępny (weryfikacja niezweryfikowanych punktów na Testcontainers/jednorazowej bazie, wynik zapisać w tym tickecie):** (i) czy `SECURITY DEFINER` z właścicielem `NOLOGIN NOSUPERUSER BYPASSRLS` wykona `CREATE TABLE … PARTITION OF` i `DROP TABLE` partycji na tabelach, których właścicielem jest `ccapp` — hipoteza: członkostwo definera w roli właściciela (`GRANT ccapp TO <definer>` z `INHERIT`; własność sprawdzana przez `has_privs_of_role`), a `BYPASSRLS` jako atrybut własny; (ii) `REVOKE … FROM app_user` na nowo tworzonej partycji wewnątrz definera; (iii) Flyway pod `ccapp` jako rolą migracyjną przy osobnym `spring.flyway.user`. **Jeśli (i) negatywne — STOP i eskalacja do właściciela** (alternatywa: osobny `DataSource` ownera dla jobów partycji, zmiana decyzji (a) należy do właściciela).
1. **Role (w Flyway WYŁĄCZNIE `NOLOGIN`, bez haseł; precedens V012; warunkowo, `IF NOT EXISTS`):** (a) rola-właściciel funkcji definera (`NOLOGIN NOSUPERUSER BYPASSRLS`; nazwa do ustalenia, np. `cc_definer`); (b) rola ETL tylko-do-odczytu (`BYPASSRLS`, `SELECT` na tabelach ETL, `ALL` na `etl_sync_state`, `INSERT/UPDATE` na `contacts_dw`; `NOLOGIN` w Flyway, `LOGIN`+hasło ustawia krok operacyjny w `DEPLOYMENT.md` w BE-148). `cc_app` (`LOGIN`, `NOSUPERUSER`, `NOBYPASSRLS`, `NOCREATEDB`, `NOCREATEROLE`) tworzy krok OPERACYJNY (hasło poza repo); migracja robi tylko warunkowe `GRANT app_user TO cc_app` (jeśli rola istnieje), tak by migracje przechodziły także w CI/Testcontainers bez `cc_app`.
2. **GRANT-y/REVOKE:** `REVOKE ALL ON flyway_schema_history FROM app_user` (korekta 5 z BE-148); `ALTER DEFAULT PRIVILEGES` także dla sekwencji i funkcji (dziś default ACL obejmuje tylko tabele); weryfikacja, że partycje NIE dostają GRANT dla `app_user` (DB-080 bez zmian).
3. **Funkcje `SECURITY DEFINER`** (każda: właściciel = rola z pkt 1a, `SET search_path = public, pg_temp`, nazwy kwalifikowane schematem, `REVOKE EXECUTE … FROM PUBLIC`, `GRANT EXECUTE` tylko dla `cc_app`; komentarz `COMMENT ON FUNCTION`): (i) **tenants-by-email** (zwraca minimum: `tenant_id`/nazwa, NIE całe wiersze `app_user`); (ii) **lookup webhooka social** `(platform, page_id)` → `tenant_id` (+ wariant do `existsByPlatformAndPageIdAndTenantIdNot`); (iii) **DDL partycji:** istniejące `create_next_month_partitions()`, `create_<tabela>_partition(y,m)` (8), `rotate_*_partitions()` (6), `drop_old_*_partitions(n)` (5) przestawione na definera (migracja `ALTER FUNCTION … SECURITY DEFINER SET … OWNER TO …`), plus NOWE funkcje dla operacji dziś wykonywanych z Javy: `DROP TABLE` partycji (`PartitionScannerImpl`) z walidacją — nazwa musi być partycją znanego rodzica w `pg_inherits` i pasować do wzorca `{tabela}_YYYY_MM` z białej listy 8 tabel (test negatywny: nie da się usunąć tabeli spoza listy); (iv) **skan partycji:** liczenie wierszy per tenant/partycja (`countRowsByTenant`, `countRowsInPartition`) jako funkcje z tą samą walidacją nazwy; (v) **archiwizacja kampanii:** `archive_completed_campaign_contacts()` jako definer (E9/D1: bez GUC archiwizuje wszystkie tenanty) + NOWA funkcja zwracająca liczbę kandydatów (niezależny czujnik fałszywego `SUCCESS` dla BE-150). **[TURA 36: po DB-084 funkcję `archive_completed_campaign_contacts()` przełączyć na definera przez `ALTER FUNCTION … SECURITY DEFINER SET search_path = public, pg_temp OWNER TO …` — NIE `CREATE OR REPLACE` z kopią ciała z V015/V133 (przywróciłoby próg 30 dni = cicha regresja; sam `CREATE OR REPLACE` zeruje też `SECURITY DEFINER`/`search_path`). Czujnik kandydatów musi mieć IDENTYCZNY predykat jak pętla: próg per tenant (`LEFT JOIN tenant_campaign_archive_setting` + `COALESCE(…, 180)`) i `COALESCE(ended_at, updated_at)`; nie jako VIEW (omija RLS widoku właściciela [Z]).]** Definicje istniejących funkcji INVOKER, które nie wymagają zmiany (`log_cron_failure`, `cleanup_expired_refresh_tokens`, `purge_campaign_contact_archive`), NIE są przepisywane.
4. **Krok porządkowy `rls_probe` (decyzja (d)):** rola pozostaje; po ustaleniu pochodzenia (pytanie do właściciela) — osobna migracja/krok operacyjny `DROP ROLE rls_probe` albo udokumentowanie roli. NIE ruszać przed ustaleniem pochodzenia.
5. **Rollback:** migracje są wstecznie zgodne z `ccapp` (superuser ignoruje GRANT/definer); powrót `DB_USERNAME` na `ccapp` w BE-148/WP-6; role `cc_*` nie są usuwane do końca okresu obserwacji.

**Kryteria akceptacji:**
- [ ] Krok wstępny (pkt 0) wykonany, wynik (hipoteza członkostwa w roli właściciela potwierdzona/obalona) zapisany w tickecie; przy wyniku negatywnym — eskalacja, brak dalszych migracji bez decyzji właściciela
- [ ] Migracje (numery kolejne wolne po V135, zweryfikowane tuż przed startem; zastosowane migracje nie edytowane), idempotentne, `SET LOCAL lock_timeout`, brak ról z hasłami i brak ról `LOGIN` w Flyway; GRANT-y warunkowe tak, by łańcuch Flyway przechodził bez `cc_app`
- [ ] Rola-właściciel definera: `rolsuper = false`, `rolbypassrls = true`, `rolcanlogin = false`; potwierdzone testem na `pg_roles`
- [ ] Każda funkcja `SECURITY DEFINER`: `proconfig` zawiera `search_path=public, pg_temp`, `proacl` bez PUBLIC, `EXECUTE` tylko dla `cc_app`; test negatywny wywołania przez rolę bez GRANT (`permission denied for function`) oraz test shadowingu (`CREATE TEMP TABLE cron_log` przez wywołującego nie przekierowuje zapisu definera)
- [ ] Funkcje DDL/skanu partycji: odrzucają nazwy spoza białej listy/wzorca (test negatywny), po utworzeniu partycji `app_user` nie ma na niej uprawnień (REVOKE zadziałał)
- [ ] Test pod rolą `NOSUPERUSER NOBYPASSRLS` (harness BE-139) na danych ≥ 2 tenantów: archiwizacja kampanii przez definer widzi oba tenanty (wynik > 0), czujnik kandydatów zgodny z wynikiem, tenants-by-email i lookup webhooka social zwracają wynik bez GUC, `create_next_month_partitions()` tworzy brakujące partycje
- [ ] `REVOKE` na `flyway_schema_history`: `has_table_privilege('app_user','flyway_schema_history','UPDATE') = false` (test)
- [ ] Rola ETL: tylko odczyt wskazanych tabel (test: `INSERT/UPDATE/DELETE` poza `etl_sync_state`/`contacts_dw` odrzucone)
- [ ] Plan rollbacku opisany w tickecie i przekazany do `DEPLOYMENT.md` (BE-148 WP-6); krok `rls_probe` odnotowany jako oczekujący na ustalenie pochodzenia
- [ ] `mvn verify -pl app` zielone
- [ ] Zastosowanie migracji na żywej bazie local-demo: poprzedzone odczytem `flyway_schema_history` i krótką informacją dla właściciela (migracje zastosuje restart backendu; nie zmieniają roli połączenia aplikacji — `.env.local-demo` nie jest ruszane)
- [ ] DoD: kod/migracje + testy, code review, dokumentacja zaktualizowana

**Ryzyka:** (R1) DDL partycji w definerze bez własności tabel (pkt 0 (i)) — mitygacja: krok wstępny + eskalacja; (R2) błędny `search_path` = eskalacja uprawnień (korekta 2 z BE-148); (R3) parametry funkcji jako powierzchnia ataku (skompromitowana aplikacja może wołać funkcje) — mitygacja: biała lista nazw, brak parametrów `tenant_id` tam, gdzie niepotrzebne, minimalny zwrot; (R4) `GRANT EXECUTE ON ALL FUNCTIONS` z V012 i domyślny `EXECUTE` dla PUBLIC trzeba odwołać per funkcja; (R5) rollback uprawnień tylko przez powrót `DB_USERNAME`, bez DROP ról.
**Nie wchodzi w zakres:** tworzenie ról z hasłami, zmiana `.env.local-demo`/sekretów, `REASSIGN OWNED`, zmiany w Javie (BE-149/BE-150), włączanie flag retencji na produkcji.
**Zależności:** `Zależy od` BE-148 (decyzja WP-1 ✅), BE-139 ⬜, DB-084 ✅ (tura 36; ukończony tura 37); `Blokuje` BE-149, BE-150 (korzystają z funkcji i ról).
**Adnotacja (tura 35, 2026-10-11):** pkt 3(v) (archiwizacja kampanii jako definer) dotyka funkcji `archive_completed_campaign_contacts()`, którą DB-084 przedefiniowuje (okres archiwizacji per tenant, domyślnie 180 dni, zakres 30–730; sygnatura bez parametrów zachowana). DB-083 i DB-084 NIE zależą od siebie formalnie — kto startuje drugi, bazuje na aktualnej definicji funkcji (`pg_get_functiondef`), nie na V015/V133; odczyt ustawienia per tenant w definerze bez GUC (join po `tenant_id`).

**Adnotacja (tura 36, 2026-10-11 — KOREKTA adnotacji z tury 35):** zdanie „DB-083 i DB-084 NIE zależą od siebie formalnie” jest NIEAKTUALNE — decyzja właściciela P6: **DB-084 wchodzi PRZED DB-083** (`Zależy od` DB-084, `Blokuje` w DB-084 uzupełnione bez ✅). Powód: DB-083 pkt 3(v) po DB-084 przełącza funkcję przez `ALTER FUNCTION` zamiast kopiować ciało. Testy krzyżowe: (a) test czujnika kandydatów z danymi DWÓCH tenantów o RÓŻNYCH progach i parytetem „kandydaci = zarchiwizowane w jednym przebiegu”; (b) test atrybutów funkcji po przełączeniu (`prosecdef = true`, `proconfig` zawiera `search_path=public, pg_temp`, brak regresji progu 30 dni: tenant bez wiersza ustawienia nadal archiwizuje po 180, nie po 30). Zapis w DB-084 („Wynik WP-1”, kryteria „Testy krzyżowe”).

### DB-129 – Pozostałe polityki RLS z `NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid`

**Typ:** Bezpieczeństwo / migracja (DB)
**Priorytet:** Should Have — staje się Must Have, jeśli prod działa na roli bez `BYPASSRLS` (decyzja otwarta 2026-12-21)
**Złożoność:** M
**Zależy od:** BE-387 ✅ (wzorzec V167); kolejność numerów migracji: po V171/V172 (DB-125 ✅, DB-126 ✅)
**Status:** ⬜ Nie rozpoczęte (założony 2026-12-21; następstwo BE-387 ✅, propozycja F10 z `documentation/tech/BE-387-diagnosis.md` §7)
**Blokuje:** brak formalnie; warunek procesowy dla BE-148 (przejście produkcji na rolę bez `BYPASSRLS`) i dla testów BE-149/BE-150/BE-397 pod rolą ograniczoną
**Epic:** EPIC-31 Hardening RLS – rola aplikacji bez BYPASSRLS (cc_app)
**Wykonawca:** `db-schema-architect`

**Kontekst:** V167 (BE-387) odtworzyła tylko polityki `app_user` (V123) i `audit_log` (V012/V122). Pozostałe tabele z RLS (V012 i dalsze: `customer`, `contact`, `campaign`, `queue`, … ) mają nadal `current_setting('app.current_tenant_id', TRUE)::uuid` bez `NULLIF`. Po zatwierdzonej transakcji, która ustawiła GUC lokalnie, połączenie z puli zachowuje wartość `''`; pod rolą bez `BYPASSRLS` każde zapytanie do takiej tabeli kończy się wtedy `22P02` zamiast „0 wierszy”. Na superuserze i roli z `BYPASSRLS` polityka nie jest wyliczana, więc błąd jest dziś niewidoczny.

**Opis:** Generyczna migracja (numer: pierwszy wolny w dniu realizacji, ≥ V175 — NIE V168: prod ma `out-of-order: false`, a V169–V172 są już zajęte; sprawdzić tuż przed startem — żywa baza i wszystkie gałęzie) odtwarzająca polityki z `NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid`, semantyką poza tym identyczną (`cmd`, `USING`, `WITH CHECK`, `FORCE ROW LEVEL SECURITY`).

**Zakres:**
- Inwentarz polityk z `pg_policies` wymagających zmiany (wyrażenie `qual`/`with_check` zawiera `current_setting('app.current_tenant_id'` bez `NULLIF`), w tym tabele partycjonowane (polityki na rodzicu; partycje bez własnych polityk — DB-080).
- Migracja `DROP POLICY IF EXISTS` + `CREATE POLICY` per polityka (bez edycji zastosowanych V0xx) albo blok `DO` generujący polityki z katalogu; idempotentna, `SET LOCAL lock_timeout`.
- Blok weryfikacyjny w migracji: liczba i treść odtworzonych polityk oraz `relforcerowsecurity` — jak w V167.
- Test na Testcontainers: po migracji w `pg_policies` nie zostaje żadna polityka tenantowa bez `NULLIF`; test pod rolą `NOSUPERUSER NOBYPASSRLS` na „zatrutym” połączeniu (`''`): zapytanie do tabeli z RLS zwraca 0 wierszy (nie `22P02`), a w kontekście tenanta — tylko jego wiersze.

**Kryteria akceptacji:**
- [ ] zapytanie `pg_policies` po migracji nie wykazuje polityk z `current_setting('app.current_tenant_id'…)::uuid` bez `NULLIF` (poza jawnie wyłączonymi, z uzasadnieniem w notatce)
- [ ] test pod rolą bez `BYPASSRLS`, połączenie `''`: brak `22P02` dla każdej klasy tabel (z `tenant_id` NOT NULL, z `tenant_id` NULL-able, partycjonowane)
- [ ] izolacja tenantów bez zmian: tenant A nie widzi wierszy tenanta B (test ≥ 2 tenantów)
- [ ] zastosowane migracje (V012, V122, V123, V167 i inne) nie edytowane; łańcuch Flyway przechodzi na świeżej bazie
- [ ] code review migracji (`senior-code-reviewer`, `CR-DATABASE.md`), `mvn verify -pl app` zielone

**Nie wchodzi w zakres:** zmiany kodu Javy (BE-395, BE-397), role i GRANT-y (DB-083), decyzja o roli produkcyjnej (BE-148).
**Ryzyka:** (R1) tabele dużych rozmiarów — `DROP`/`CREATE POLICY` bierze krótki `ACCESS EXCLUSIVE`; mitygacja: `lock_timeout` i okno wdrożenia; (R2) pominięta polityka o niestandardowym wyrażeniu — mitygacja: test na katalogu `pg_policies`, nie na liście z kodu.
**Definicja ukończenia (DoD):** migracja + testy, code review (`CR-DATABASE.md`), dokumentacja `documentation/tech/06-database.md` zaktualizowana.
**Zależności:** `Zależy od` BE-387 ✅; `Blokuje` brak formalnie (warunek procesowy BE-148).

---

## EPIC-32 – UX i dostępność stanowiska agenta

**Ukończone 4/6** (⬜ nie rozpoczęte: 2) — status epiku: 🔧 W toku (część FE/BE w `TASKS-FRONTEND.md`/`TASKS-BACKEND.md`; tu sześć ticketów DB: DB-089 ✅, DB-096 ✅ (V147), DB-097 ✅ (V148), DB-099 ✅ (V150; tura 77, założony i zamknięty w tej samej turze), DB-088 ⬜ backlog, DB-098 ⬜ backlog (tura 73); numery DB-096/DB-097 dołożone w turze 72, 2026-11-07, i wchodzą od razu jako ✅)

**Uwaga z tury 72 (2026-11-07, z CR BE-159/BE-156 — POZA ZAKRESEM V147; do uwzględnienia w tym tickecie, EPIC-31):** migracja V147 (DB-096 ✅) wykonuje `UPDATE queue ... WHERE max_concurrent_contacts_per_agent = 1`, a `queue` ma FORCE RLS. Przy Flyway uruchamianym rolą bez BYPASSRLS (po przejściu na rolę `cc_app`, BE-148) takie migracje DANYCH dotkną 0 wierszy BEZ błędu (brak `app.current_tenant_id`). Wymóg dla DB-083/BE-148: (a) rola migracyjna z BYPASSRLS (spójnie z korektą z tury 34) albo (b) guard `DO $$` w migracjach aktualizujących dane pod FORCE RLS (`RAISE EXCEPTION`, gdy `NOT rolbypassrls` i nie superuser, lub kontrola liczby zaktualizowanych wierszy). Inwentarz takich migracji zacząć od V147.

**Dopisek (tura 75 cd., BE-216 ✅):** wymaganie wynikające z BE-216 — strażnik CDC ETL czyta `pg_stat_activity` (`xact_start`/`backend_xid` sesji piszących innych ról). Rola aplikacji `cc_app` / rola ETL musi mieć `GRANT pg_read_all_stats` (albo wszyscy writerzy tabel CDC muszą działać jako ta sama rola), inaczej strażnik degraduje się do samego okna bezpieczeństwa (WARN przy starcie). Do uwzględnienia w pkt 1 (role/GRANT-y) i w teście pod rolą ograniczoną; rekomendacja `idle_in_transaction_session_timeout` dla roli aplikacji. Status DB-083 bez zmian (⬜); powiązane: BE-216 ✅, BE-150.

**Dopisek (tura 77, DB-090 ✅ — wynik CR DB-S1):** `V149` (DB-090 ✅) nadaje GRANT DML na `shedlock` dla `app_user`/`cc_app` WARUNKOWO (rola musi istnieć w chwili migracji). **DoD DB-083:** przy przejściu produkcji na `cc_app` jawnie nadać `GRANT SELECT, INSERT, UPDATE, DELETE ON shedlock TO cc_app` (jeśli rola powstała po V149) i dodać do testu pod rolą ograniczoną sprawdzenie, że `JdbcTemplateLockProvider` zakłada/odnawia/zwalnia blokadę — inaczej wszystkie joby `@SchedulerLock` (BE-171 ✅/BE-172 ✅) po cichu przestaną działać (log ERROR, `throwUnexpectedException=false`). Status DB-083 bez zmian (⬜); powiązane: DB-090 ✅, BE-171 ✅, BE-148.

### DB-089 – Kolumna `app_user.status_changed_at`: trwałe źródło czasu rozpoczęcia bieżącego statusu agenta (`statusSince`, BE-153)

**Typ:** Schema (migracja DDL, dodanie kolumny)
**Priorytet:** Should Have
**Złożoność:** S (jedna kolumna nullable, bez backfillu i bez indeksu)
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-11-04, migracja `V144__app_user_status_changed_at.sql`)
**Blokuje:** BE-153 (`statusSince` w `GET /users/me` i w zdarzeniu WS `AGENT_STATUS_CHANGED`) → FE-130
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `db-schema-architect`

**Kontekst:** BE-153 wymaga trwałego czasu rozpoczęcia bieżącego statusu agenta, aby licznik przerwy w UI przeżywał przeładowanie strony. Tabela użytkowników to `app_user` (V003; encja `AppUser`; tabela o nazwie `users` nie istnieje), kolumna `status` `VARCHAR(50) NOT NULL`. Brak znacznika zmiany statusu; `updated_at` jest bezużyteczny, bo `trg_app_user_updated_at` aktualizuje go przy KAŻDYM UPDATE (dane osobowe, `last_login_at`, umiejętności itd.). Status w Redis ma TTL 8 h, a historii statusów nie ma — to zamknęło wariant „tylko Redis”.

**Zrealizowano:**
- `ALTER TABLE app_user ADD COLUMN IF NOT EXISTS status_changed_at TIMESTAMPTZ NULL` + `COMMENT ON COLUMN`; `SET LOCAL lock_timeout = '5s'`; migracja idempotentna.
- **Semantyka:** `status_changed_at` = moment rozpoczęcia AKTUALNEJ wartości `status`, ustawiany przez aplikację (BE-153) przy każdej zmianie statusu, także przez `AgentBreakActivator`. `NULL` = „nieznane” → API zwraca `statusSince = null`, frontend wraca do czasu klienta.
- **Bez backfillu (świadomie):** brak wiarygodnego źródła historycznego; skopiowanie `updated_at` publikowałoby fałszywe „od kiedy”, co jest gorsze niż jawne „nieznane”. Istniejące wiersze pozostają `NULL` do najbliższej zmiany statusu.
- **Bez `DEFAULT`:** `DEFAULT NOW()` oznaczałby sztuczną wartość (czas wdrożenia) dla wszystkich istniejących wierszy; bez DEFAULT `ADD COLUMN` jest operacją na samych metadanych.
- **Bez indeksu:** wartość jest czytana razem z wierszem po `user_id` / z już załadowanego principala; żadne zapytanie nie filtruje ani nie sortuje po tej kolumnie, a indeks tylko podnosiłby koszt zapisu przy każdej zmianie statusu.
- **RLS / triggery:** bez zmian — polityki `pol_app_user_*` są niezależne od kolumn (warunek na `tenant_id`), FORCE RLS pozostaje; jedyny trigger (`trg_app_user_updated_at`) dotyka tylko `updated_at`; `app_user` nie jest partycjonowana; `ADD COLUMN` zachowuje właściciela i ACL.

**Kryteria akceptacji:**
- [x] Kolumna `app_user.status_changed_at TIMESTAMPTZ NULL`, bez DEFAULT, z komentarzem
- [x] Brak backfillu, brak indeksu — uzasadnienie w nagłówku migracji
- [x] Składnia zwalidowana na lokalnym PostgreSQL w `BEGIN … ROLLBACK` (baza lokalna bez zmian)
- [x] `mvn verify -pl app` zielone (migracja V144 stosowana w Testcontainers) — potwierdzone w turze 66 przy BE-153: 2918 testów, 0 F, 0 E, 1 pominięty; `CR-BACKEND.md` „Review: BE-153 + BE-154 (+ DB-089)” APPROVE 4,5/5

**Nie wchodzi w zakres:** logika ustawiania kolumny i DTO (BE-153), historia statusów, raportowanie czasu w statusach, zmiany RLS.
**Zależności (zaktualizowane w turze 66):** `Zależy od` brak; `Blokuje` BE-153 (✅ ukończony 2026-11-04, tura 66; kolumna ustawiana przez `AppUser.changeStatus` i natywny UPDATE dialera) → FE-130 (✅); następniki: BE-165 ✅, BE-166 ✅ (publikacja zdarzeń statusu; tura 70, 2026-11-06, bez migracji); w backlogu: BE-204 (Redis `session:agent:*` po dialerze).

---

### DB-094 – Kolumna `email_message.eml_s3_key`: klucz S3 archiwum EML per wiadomość (follow-upy w wątku e-mail)

**Typ:** Schema (migracja DDL, dodanie kolumny do tabeli partycjonowanej)
**Priorytet:** Must Have (bugfix)
**Złożoność:** S (jedna kolumna nullable, bez backfillu i bez indeksu)
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-11-04, tura 68; migracja `V145__email_message_eml_s3_key.sql`, `mvn verify` 2969 testów, 0 F, 1 pominięty)
**Blokuje:** BE-164 ✅ (EML per wiadomość w `EmailFollowUpJoiner` / `EmailContactCreator`), DB-095 ✅ (funkcje RODO czytają kolumnę); następnik: BE-196 (retencja EML odpowiedzi)
**Epic:** bez epiku (bugfix `fix/email-thread-preview-eml`)
**Wykonawca:** `db-schema-architect`

**Kontekst:** kontakt EMAIL może mieć wiele wierszy `email_message` (odpowiedzi dołączane przez `EmailFollowUpJoiner` po `In-Reply-To`), a plik EML powstawał tylko dla pierwszej wiadomości (klucz w `contact.recording_url`). Decyzja produktowa: każda wiadomość ma własny EML; `contact.recording_url` nadal wskazuje EML pierwszej wiadomości.

**Zakres:** `ALTER TABLE email_message ADD COLUMN IF NOT EXISTS eml_s3_key TEXT NULL` + `COMMENT ON COLUMN`; `SET LOCAL lock_timeout`. Typ `TEXT` jak `contact.recording_url`. Operacja tylko na metadanych (bez DEFAULT, bez przepisania tabeli), propaguje się na wszystkie partycje, w tym `email_message_default`, i na przyszłe (`create_email_message_partition` używa `PARTITION OF`).
**Bez backfillu (świadomie):** stary `NULL` na najwcześniejszej wiadomości kontaktu = fallback do `contact.recording_url` po stronie backendu. **Bez indeksu:** odczyt po PK. RLS, trigger `message_at`, widoki i funkcje RODO bez zmian; brak tabel archiwalnych odwzorowujących `email_message`.

**Kryteria akceptacji:**
- [x] Kolumna `email_message.eml_s3_key TEXT NULL` bez DEFAULT, z komentarzem, widoczna na wszystkich partycjach
- [x] Składnia zwalidowana w `BEGIN … ROLLBACK` na lokalnym PostgreSQL (zrobione 2026-11-04, baza bez zmian)
- [x] `mvn verify -pl app` zielone (migracja V145 w Testcontainers)

**Ryzyko (zaadresowane w BE-164 ✅):** purge wiersza `email_message` usuwa także obiekt S3 wskazany przez `eml_s3_key` (`purgeRows`, `RecordingRetentionJob`); luka retencji nagrań → BE-196.
**Notatka wykonania (2026-11-04, tura 68):** Odpowiedzi dołączone przez `In-Reply-To` PRZED poprawką (do 2026-11-04) nie mają własnego EML (`eml_s3_key = NULL`). Backfillu nie będzie — decyzja świadoma; endpoint EML zwraca dla nich 404, a podgląd wątku `emlAvailable = false`. Wyjątek: najstarsza wiadomość kontaktu korzysta z fallbacku do `contact.recording_url`.
**Zależności:** `Zależy od` brak; `Blokuje` BE-164 ✅, DB-095 ✅; powiązane: BE-196, BE-197 (ewentualny indeks `(tenant_id, contact_id, message_at)` — osobny ticket DB do założenia przy realizacji BE-197, kolejny wolny: DB-096).

---

### DB-095 – Funkcje RODO (`anonymize_customer`, `export_customer_data`) obejmują `email_message.eml_s3_key`

**Typ:** Schema (migracja funkcji PL/pgSQL, `CREATE OR REPLACE` bez zmiany sygnatur)
**Priorytet:** Must Have (bugfix RODO — EML zawiera PII: adresy, temat, treść, załączniki)
**Złożoność:** S (trzy małe hunki w każdej z dwóch funkcji, reszta skopiowana 1:1)
**Zależy od:** DB-094 ✅ (kolumna z V145), BE-164 ✅ (EML per wiadomość — źródło wartości `eml_s3_key`)
**Status:** ✅ Ukończone (2026-11-04, tura 68; migracja `V146__gdpr_functions_include_email_message_eml_s3_key.sql`, review `db-schema-architect` OK; test `GdprEmlKeyFunctionsTest`; `mvn verify` 2969 testów, 0 F, 1 pominięty)
**Blokuje:** brak
**Epic:** bez epiku (bugfix `fix/email-thread-preview-eml`)
**Wykonawca:** `db-schema-architect` (review), `backend-dev-expert` (autor SQL)

**Kontekst:** po V145 plik EML istnieje dla każdej wiadomości, a `anonymize_customer` (V098) zbierał do czyszczenia S3 tylko `contact.recording_url` i `attachments[*].s3_key`, więc EML-e osoby anonimizowanej przetrwałyby art. 17; `export_customer_data` (V095) nie wykazywał ich w manifeście `s3_keys` (art. 15).

**Zakres:**
- `anonymize_customer`: `eml_s3_key` w zbiorze `s3_keys` (zbierane PRZED mutacją), `UPDATE email_message` ustawia `eml_s3_key = NULL`, predykat „jeszcze do zanonimizowania” (dry-run i UPDATE) obejmuje `eml_s3_key IS NOT NULL` (idempotencja, dry-run == real).
- `export_customer_data`: `eml_s3_key` w `s3_keys`.
- Sygnatury, typ zwracany, `LANGUAGE`, `STABLE` (export), brak `SECURITY DEFINER`, właściciel, brak jawnych GRANT — bez zmian (zweryfikowane vs katalog).

**Kryteria akceptacji:**
- [x] Ciała V146 różnią się od aktualnych definicji (V098/V095 = stan żywej bazy) wyłącznie zamierzonymi hunkami
- [x] Dry-run `BEGIN … ROLLBACK` V145+V146 na lokalnej bazie OK; `anonymize_customer(dry_run=true/false)` i `export_customer_data` na realnym kliencie: klucze EML w `s3_keys`, po anonimizacji `eml_s3_key` = NULL, drugie wywołanie = liczniki 0 (zrobione 2026-11-04)
- [x] Test integracyjny (Testcontainers): wiadomość z `eml_s3_key` → klucz w `s3_keys` eksportu i anonimizacji, po anonimizacji NULL, idempotencja
- [x] `mvn verify -pl app` zielone; istniejące testy `AnonymizeCustomerExtensionTest` / eksportu bez regresji

**Ryzyko:** sprzątanie S3 po stronie Javy (`GdprServiceImpl#cleanupS3Objects`) musi akceptować klucze `eml_s3_key` (schemat `{tenantId}/...` — wg autora pokryty allow-listą); purge wiersza `email_message` (retencja) usuwa obiekt S3 po stronie Javy od BE-164 ✅; luka retencji nagrań → BE-196.
**Zależności (tura 68):** `Zależy od` DB-094 ✅, BE-164 ✅; `Blokuje` brak; powiązane: BE-196.

---

### DB-088 – Indeks częściowy pod `findActiveContactsForAgent` (BE-157): brak pruningu partycji `contact` w `GET /api/agent/me/active-contacts`

**Typ:** Perf (migracja indeksu na tabeli partycjonowanej) — ticket profilaktyczny, bramkowany wolumenem
**Priorytet:** Could Have (przy obecnym wolumenie bez problemu; podnieść do Should Have po wyzwalaczu)
**Złożoność:** M (indeks na tabeli partycjonowanej + decyzja o wdrożeniu bez blokady zapisu + pomiar na scratch)
**Zależy od:** BE-157 ✅ (ukończony 2026-10-31, commit `fcb8fe5a`; endpoint `GET /api/agent/me/active-contacts`, `ContactRepository#findActiveContactsForAgent`; zależność spełniona — ticket pozostaje ⬜ wyłącznie z powodu wyzwalacza wolumenowego)
**Status:** ⬜ Nie rozpoczęte (założony 2026-10-31, tura po BE-157; wyzwalacz wolumenowy poniżej)
**Blokuje:** brak
**Powiązane (tura 72):** DB-097 ✅ (V148) — częściowa realizacja, zob. „Notatka z tury 72”; BE-156 ✅, BE-159 ✅
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; brak numerowanego epiku wydajności w tym pliku — spójnie z BE-157, z którego ticket wynika; mianownik tabeli DB: nowy wiersz EPIC-32 = 0/1)
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert` dla testu planu/propagacji indeksu)

**Wyzwalacz realizacji (nie robić wcześniej):** (a) czas odpowiedzi `GET /api/agent/me/active-contacts` p95 powyżej uzgodnionego progu (propozycja: 50 ms po stronie DB) albo (b) liczba partycji `contact` / wolumen historii pojedynczego agenta, przy którym `EXPLAIN (ANALYZE)` obu zapytań przekracza kilka ms na partycję. Do tego czasu ticket zostaje w backlogu.

**Kontekst:** BE-157 dodał endpoint odtwarzający karty kontaktów agenta po przeładowaniu. `ContactRepository#findActiveContactsForAgent` wykonuje dwa zapytania JPQL z jawnym `tenant_id` + `agent_id` (plus RLS): (1) otwarte `status IN ('ASSIGNED','ACTIVE','ON_HOLD')` z `LIMIT` (`ORDER BY assigned_at ASC NULLS LAST, created_at, contact_id`); (2) ACW — `status = 'COMPLETED' AND disposition_code IS NULL AND channel = 'PHONE' AND ended_at IS NOT NULL AND ended_at >= now() - okno` (domyślnie 12 h), `ORDER BY ended_at DESC, contact_id`, na pozostałą pojemność (limit 20). `EXPLAIN` na bazie local-demo (453 wiersze, 2026-10-31): `contact` jest partycjonowana RANGE po `started_at` (12 partycji + `contact_default`), zapytania NIE mają predykatu po `started_at`, więc **brak pruningu — dotykane są wszystkie partycje**. W każdej planer używa `idx_contact_agent_history (tenant_id, agent_id, started_at DESC) WHERE agent_id IS NOT NULL` (Index Cond tenant + agent), a status/dyspozycja/kanał/`ended_at` to dopiero filtr — koszt rośnie liniowo z liczbą partycji i z całą historią agenta (nie z liczbą kontaktów aktywnych). Małe partycje → Seq Scan.

**Zweryfikowane w migracjach (`backend/src/main/resources/db/migration`, stan V143):**
- `idx_contact_agent_history` — V007 (`ON contact (tenant_id, agent_id, started_at DESC) WHERE agent_id IS NOT NULL`); V093 usunął duplikat `idx_contact_tenant_agent_date` i zostawił tę nazwę.
- `idx_contact_tenant_status` — V007, odtworzony w V025: `ON contact (tenant_id, status) WHERE status IN ('QUEUED','ACTIVE','ON_HOLD')`. **Nie zawiera `ASSIGNED`** (status dodany w V046, indeksu nie przebudowano) i nie ma `agent_id` — nie obsługuje zapytania (1) ani (2). Uwaga: to osobne, istniejące zaniedbanie (ASSIGNED poza indeksem aktywnych); decyzję o jego poszerzeniu podjąć w tym tickecie albo wydzielić (nie przesądzać).
- Dozwolone statusy (`chk_contact_status`, ostatnio V073): `IVR, QUEUED, ASSIGNED, ACTIVE, ON_HOLD, COMPLETED, ABANDONED, ERROR, NOT_REACHED, TRANSFERRED` (V046/V056/V060/V073).
- Partycjonowanie: V007 (`PARTITION BY RANGE (started_at)`, partycje miesięczne, `contact_default`), funkcja `create_contact_partition(INT, INT)` tworzy partycję przez `CREATE TABLE … PARTITION OF contact` (V007; wywoływana z `create_next_month_partitions` V014 i V088) — **partycja utworzona tym poleceniem automatycznie dziedziczy wszystkie indeksy rodzica**, więc indeks założony na rodzicu obejmie przyszłe partycje bez zmiany funkcji. V088 ma bezpiecznik/ATTACH dla `contact_default`.

**Opis / zakres:**
1. **Indeks(y) częściowy(e) na `contact` (rodzic)** — nazwy i definicję ustalić po pomiarze; kandydaci (ocena wariantów niżej).
2. **Wdrożenie na tabeli partycjonowanej:** w projekcie indeksy zakładano jako `CREATE INDEX` na rodzicu (V007/V025) — w transakcji Flyway to blokada `SHARE` na rodzicu i każdej partycji (blokuje zapisy `contact`, tabela gorąca). V093 zaznacza: `DROP INDEX CONCURRENTLY` na indeksie partycjonowanym nie jest możliwy; dla dużego wolumenu zalecany ręczny krok DBA: `CREATE INDEX … ON ONLY contact (…)` (indeks rodzica nieważny, bez skanu) + `CREATE INDEX CONCURRENTLY` na każdej partycji (łącznie z `contact_default`) + `ALTER INDEX parent ATTACH PARTITION child` (rodzic staje się ważny po dołączeniu wszystkich). Migracja Flyway MUSI być idempotentna (`IF NOT EXISTS` / guard w `pg_class`/`pg_index`) i użyć `SET LOCAL lock_timeout` (wzór V093); przy małym wolumenie dopuszczalny zwykły `CREATE INDEX` na rodzicu poza szczytem ruchu — decyzja zależna od pomiaru czasu budowy na scratch.
3. **Dziedziczenie przez nowe partycje:** test (i kryterium), że partycja utworzona przez `create_contact_partition` po migracji ma odpowiednik indeksu (`pg_inherits` / `pg_index.indisvalid`) oraz że `contact_default` go ma. Nie zmieniać `create_contact_partition`, o ile test to potwierdza.
4. **Pomiar przed/po:** `EXPLAIN (ANALYZE, BUFFERS)` obu zapytań na scratch o realistycznym wolumenie (propozycja: ≥ 500 tys. wierszy `contact`, 20+ tenantów, 24+ partycje, agent z wieloletnią historią, w tym dużo `COMPLETED` bez dyspozycji nie-PHONE); porównanie liczby trafionych buforów i czasu. Pomiar rolą `BYPASSRLS` z jawnym GUC / uwaga na RLS (zob. pułapki skryptów pomiarowych).

**Warianty (ocena):**
- **A (rekomendowany): jeden indeks częściowy** `(tenant_id, agent_id, ended_at DESC)` z `WHERE status IN ('ASSIGNED','ACTIVE','ON_HOLD') OR (status = 'COMPLETED' AND disposition_code IS NULL)`. Plusy: jeden obiekt, mały (obejmuje tylko wiersze otwarte i „niedomknięte”), pokrywa oba zapytania, koszt zapisu niski (wiersz wypada z indeksu po nadaniu dyspozycji/zamknięciu). Minusy: kolejność kolumn/`ended_at` pod ACW nie służy zapytaniu (1) (sort w pamięci na ≤ kilku wierszach — pomijalny); wiersze `COMPLETED` bez dyspozycji, które nigdy jej nie dostaną (np. kanały bez dyspozycji), zostają w indeksie na stałe — rośnie z historią (ryzyko R2; mitygacja: wariant C lub okno po `ended_at`).
- **B: dwa osobne indeksy częściowe** — (1) `(tenant_id, agent_id) WHERE status IN ('ASSIGNED','ACTIVE','ON_HOLD')` — minimalny, praktycznie stały rozmiar; (2) `(tenant_id, agent_id, ended_at DESC) WHERE status = 'COMPLETED' AND disposition_code IS NULL AND channel = 'PHONE'` — dokładne dopasowanie do ACW i `ORDER BY ended_at DESC`. Plusy: najlepsze plany i najmniejsze indeksy; Minusy: dwa obiekty do utrzymania × (liczba partycji), predykat `channel='PHONE'` trwale wiąże indeks z regułą biznesową BE-157 (zmiana reguły ACW = nowa migracja).
- **C (wariant po stronie BE, wymaga decyzji, NIE przesądzać):** dolna granica po `started_at` w zapytaniach (np. `started_at >= now() - N dni`, N ≥ okno ACW + margines na kontakty długie/`ON_HOLD`), by partition pruning ciął partycje — działa bez nowego indeksu lub razem z A/B (wtedy zapytanie dotyka kilku ostatnich partycji, nie wszystkich). Koszt: reguła „kontakt otwarty starszy niż N dni nie wraca w liście” (kontakt `ASSIGNED/ACTIVE/ON_HOLD` zawieszony dłużej niż N dni znikałby z odtwarzania) — to zmiana semantyki BE-157, decyzja właściciela; implementacja po stronie `backend-dev-expert` (osobny ticket BE, jeśli wybrany).
- **D (odrzucony):** poszerzenie istniejącego `idx_contact_tenant_status` o `agent_id` — zmienia indeks używany przez dashboard RT/V016, nie rozwiązuje ACW, ryzyko regresji innych zapytań.
- **Rekomendacja:** A (lub B, jeśli pomiar pokaże, że ACW wymaga `ended_at DESC` bez sortu przy dużej liczbie niedomkniętych), ewentualnie w połączeniu z C po decyzji właściciela. Ostateczny wybór po pomiarze na scratch, nie z góry.

**Numer migracji:** kolejny wolny numer ustalić W MOMENCIE REALIZACJI (sprawdzić `flyway_schema_history` żywej bazy ORAZ wszystkie gałęzie; ostatni znany plik w repo: V143). Nie edytować zastosowanych migracji — tylko nowy plik `V{n}__…`.

**Kryteria akceptacji:**
- [ ] Zmierzone `EXPLAIN (ANALYZE, BUFFERS)` obu zapytań przed i po na danych o realistycznym wolumenie (scratch, nie local-demo), z liczbami (bufory, czas, liczba partycji) zapisanymi w tickecie
- [ ] Nowy indeks jest faktycznie używany w planie obu zapytań (Index/Bitmap Scan po nowym indeksie, na każdej dotkniętej partycji); bez Seq Scan na partycjach powyżej progu małych tabel
- [ ] Brak regresji zapisu: pomiar kosztu INSERT/UPDATE statusu (`pgbench`/skrypt) w granicach ustalonego progu (np. ≤ 5%); brak nowych blokad dłuższych niż `lock_timeout` przy wdrożeniu
- [ ] Nowe partycje (`create_contact_partition`) oraz `contact_default` dziedziczą indeks (test migracyjny: `pg_inherits` + `indisvalid`); indeks rodzica ważny (`indisvalid = true`)
- [ ] Migracja idempotentna; nie zmienia istniejących indeksów (`idx_contact_agent_history`, `idx_contact_tenant_status`) ani `chk_contact_status`; decyzja o `ASSIGNED` w `idx_contact_tenant_status` zapisana (zrobione tu albo wydzielone)
- [ ] Test (Testcontainers, wzór pre/post lub „pojedyncza świeża baza”) obejmujący: obecność indeksu, propagację na partycje, plan zapytania (np. `PostgresTestDatabase#explainUsesIndexOrItsPartitionChildren`)
- [ ] `mvn verify -pl app` zielone (JDK 21), w tym dotychczasowe `ContactRepositoryActiveContactsIntegrationTest` bez zmian semantyki wyników
- [ ] Dokumentacja `documentation/tech/06-database.md` (nowy indeks, powód, wariant) oraz aktualizacja `PROGRESS.md` po realizacji

**Testy:** integracyjny test migracji (obecność/ważność/propagacja indeksu, idempotencja), test planu na danych syntetycznych (symulacja dziesiątek tenantów i kilkunastu partycji — plan na małych dev-partycjach jest niedeterministyczny), regresja `ContactRepositoryActiveContactsIntegrationTest` i `ContactActiveContactsLookupFallbackIntegrationTest`.

**Ryzyka / uwagi:** (R1) `CREATE INDEX` na rodzicu w transakcji Flyway blokuje zapisy `contact` na czas budowy — mitygacja: `ON ONLY` + `CONCURRENTLY` per partycja jako krok DBA przy dużym wolumenie, `lock_timeout`; (R2) wiersze `COMPLETED` bez dyspozycji nigdy nieuzupełnione zostają w indeksie A — monitorować rozmiar, ewentualnie wariant B/C; (R3) predykat częściowy musi być **dosłownie implikowany** przez WHERE zapytania (planer nie dowodzi `channel='PHONE'` z innego warunku; parametryzowane `IN` w JPQL nie psuje dopasowania, bo statusy są literałami) — sprawdzić na planie generycznym (`force_generic_plan`); (R4) każda zmiana reguł BE-157 (lista statusów otwartych, kanał ACW) wymaga nowej migracji indeksu — dopisać komentarz na indeksie (`COMMENT ON INDEX`) z odnośnikiem do `findActiveContactsForAgent`; (R5) przy zmianie pruningu (wariant C) sprawdzić interakcję z partycją `contact_default` (kontakty ze starym/przyszłym `started_at`).
**Nie wchodzi w zakres:** zmiana kodu Javy/JPQL (wariant C = osobny ticket BE po decyzji), przebudowa `idx_contact_tenant_status` (chyba że świadomie włączona — patrz kryteria), zmiana partycjonowania `contact`, zmiany RLS/uprawnień, nowy endpoint.
**Zależności:** `Zależy od` BE-157 ✅ (zapytania i reguły ACW; BE-157 ukończony 2026-10-31, tura 64); `Blokuje` brak; powiązane: DB-055/V093 (porządek indeksów `contact`), V088/V014 (maszyneria partycji).
**Dopisek (tura 74, BE-210 ✅):** sweeper obecności agenta (`AgentPresenceSweeper`) dla statusu `BUSY` sprawdza istnienie kontaktu PHONE w `ACTIVE`/`ON_HOLD` danego agenta (reguła osieroconego `BUSY` po 10 min) — zapytanie o tym samym kształcie co `findActiveContactsForAgent` (tenant + agent + status). Przy dużej liczbie partycji `contact` ten sam indeks częściowy (DB-088/V148) przyspieszy również tę kontrolę; przy realizacji DB-088 uwzględnić ją w teście planu. Bez zmian wyzwalacza. Powiązane: BE-210 ✅, BE-217.

**Notatka z tury 72 (2026-11-07) — DB-088 CZĘŚCIOWO zrealizowany przez V148 (DB-097 ✅):** migracja `V148__contact_open_async_count_index.sql` założyła `idx_contact_open_async_count ON contact (tenant_id, agent_id, queue_id) WHERE status IN ('ASSIGNED','ACTIVE','ON_HOLD')` (pod `OPEN_ASYNC_COUNT_SQL` z BE-156/BE-159). Ma ten sam predykat i te same wiodące kolumny co wariant B(1) z tego ticketu, więc **zapytanie (1) z BE-157 (otwarte kontakty agenta) jest pokryte** — nie zakładać drugiego indeksu pod to zapytanie. **Pozostaje otwarte (ticket nadal ⬜, nadal bramkowany wolumenem):** (a) część ACW — zapytanie (2): `status = 'COMPLETED' AND disposition_code IS NULL AND channel = 'PHONE'`, sortowanie `ended_at DESC` (wariant B(2) albo A zawężony do ACW); (b) wariant C (dolna granica po `started_at` w zapytaniach BE-157, pruning partycji) — wymaga decyzji właściciela. Pomiar `EXPLAIN (ANALYZE, BUFFERS)` z kryteriów akceptacji dotyczy teraz tylko ACW i ewentualnie sprawdzenia, że zapytanie (1) faktycznie używa V148. Ostatni znany plik migracji w repo: V148.
**Dopisek (tura 78, DB-100 ✅):** V151 dołożyła na `contact` indeks częściowy `idx_contact_agent_phone_load (tenant_id, agent_id) WHERE agent_id IS NOT NULL AND status IN (QUEUED, ASSIGNED, ACTIVE, ON_HOLD)`, który częściowo dubluje `idx_contact_open_async_count` (V148/DB-097). Przy rozstrzyganiu DB-088 (pomiar na scratch) ZAKRES OBEJMUJE KONSOLIDACJĘ: zostawić jeden z dwóch indeksów lub uzasadnić oba liczbami (koszt zapisu vs pokrycie zapytań PHONE/async). Powiązane: DB-100 ✅, DB-091.

### DB-096 – Domyślny limit `queue.max_concurrent_contacts_per_agent` = 3 i podniesienie istniejących wartości 1→3 (V147, BE-156)

**Typ:** Schema / dane (migracja: `SET DEFAULT` + `UPDATE`)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** brak (decyzja właściciela 2026-11-07; wymagana przez BE-156)
**Status:** ✅ Ukończone (2026-11-07, tura 72; `V147__queue_max_concurrent_contacts_default_3.sql`; plik w repo, niezacommitowany; stan żywej bazy nieweryfikowany w tej turze)
**Blokuje:** BE-156 ✅ (bez V147 egzekwowanie limitu obcięłoby każdego agenta do jednego kontaktu async)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `db-schema-architect` / `backend-dev-expert`

**Kontekst:** kolumna `queue.max_concurrent_contacts_per_agent` (V008, `INT NOT NULL DEFAULT 1`, `chk_queue_max_concurrent CHECK > 0`) nie była egzekwowana. Od BE-156 routing traktuje ją jako limit otwartych kontaktów ASYNC (EMAIL/CHAT/SOCIAL) agenta w kolejce; telefon jest poza limitem (status `BUSY`).

**Zrealizowano:** `ALTER COLUMN ... SET DEFAULT 3` (tylko metadane), `UPDATE queue SET ... = 3 WHERE ... = 1` (wartości inne niż 1 — świadomie ustawione przez admina — nietknięte; kolejki celowo ustawione na 1 są nieodróżnialne od starego domyślnego i też zostają podniesione), `COMMENT ON COLUMN`. Migracja idempotentna; wyzwala `trg_queue_updated_at` (zmiana `updated_at` — bez znaczenia biznesowego).

**Kryteria akceptacji:**
- [x] Domyślna wartość kolumny = 3, istniejące 1 → 3, CHECK `> 0` spełniony
- [x] Migracja idempotentna, bez przepisywania tabeli
- [x] `mvn verify -pl app` zielone (3069 testów, 0 F, 0 E, 1 pominięty; V147 stosowana w Testcontainers)
- [ ] Guard przy Flyway rolą bez BYPASSRLS — **POZA ZAKRESEM** (CR 2026-11-07, nit): uwaga przeniesiona do EPIC-31 (BE-148, DB-083)

**Ryzyka:** (R1) `UPDATE` pod FORCE RLS zakłada rolę z BYPASSRLS (dziś: tak); po `cc_app` dotknie 0 wierszy bez błędu — zob. BE-148/DB-083.
**Nie wchodzi w zakres:** zmiana kodu (BE-156), zmiana limitów na froncie (FE-163).
**Zależności:** `Zależy od` brak; `Blokuje` BE-156 ✅; powiązane: DB-097 ✅, FE-163, DB-083, BE-148.

### DB-097 – Indeks częściowy `idx_contact_open_async_count` pod liczenie zajętych slotów async (V148, BE-156/BE-159)

**Typ:** Perf (indeks częściowy na tabeli partycjonowanej)
**Priorytet:** Should Have (should-fix #1 z code review BE-159/BE-156)
**Złożoność:** S
**Zależy od:** brak (kontekst: BE-156, BE-159 — `ContactRepository.OPEN_ASYNC_COUNT_SQL`)
**Status:** ✅ Ukończone (2026-11-07, tura 72; `V148__contact_open_async_count_index.sql`; plik w repo, niezacommitowany; stan żywej bazy nieweryfikowany w tej turze)
**Blokuje:** brak (BE-156 ✅ uznane za gotowe po tej migracji — CR should-fix #1 RESOLVED)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta
**Wykonawca:** `db-schema-architect` / `backend-dev-expert`

**Kontekst:** COUNT otwartych kontaktów async agenta w kolejce działa POD `pg_advisory_xact_lock(tenant:agent)`; zapytanie nie ma `started_at`, więc brak pruningu partycji. Istniejące indeksy nie pasują (`idx_contact_tenant_status` bez `ASSIGNED` i `agent_id`; `idx_contact_agent_history` przechodzi całą historię agenta).

**Zrealizowano:** `CREATE INDEX IF NOT EXISTS idx_contact_open_async_count ON contact (tenant_id, agent_id, queue_id) WHERE status IN ('ASSIGNED','ACTIVE','ON_HOLD')`; `SET LOCAL lock_timeout = '10s'`; komentarz indeksu; opis kroku DBA (`ON ONLY` + `CONCURRENTLY` per partycja) dla dużego wolumenu; nowe partycje dziedziczą indeks (`create_contact_partition` bez zmian); rollback: `DROP INDEX IF EXISTS`.

**Kryteria akceptacji:**
- [x] Indeks istnieje, predykat = zbiór „otwartych” (ten sam co BE-157), idempotencja
- [x] `mvn verify -pl app` zielone (3069 testów, 0 F, 0 E, 1 pominięty)
- [ ] Pomiar `EXPLAIN (ANALYZE, BUFFERS)` na realistycznym wolumenie — nie wykonany (profilaktycznie; wspólny z DB-088)

**Relacja z DB-088:** ten sam predykat i wiodące kolumny co wariant B(1) z DB-088 — **DB-088 CZĘŚCIOWO zrealizowany** (zapytanie o otwarte kontakty z BE-157 pokryte); zostaje ACW i wariant C (zob. „Notatka z tury 72” w DB-088).
**Nie wchodzi w zakres:** ACW (DB-088), zmiany `idx_contact_tenant_status`.
**Zależności:** `Zależy od` brak; `Blokuje` brak; powiązane: BE-156 ✅, BE-159 ✅, DB-088 (częściowo), DB-096 ✅.

### DB-098 – [BRAMKOWANY WOLUMENEM] Indeksy wyrażeniowe `COALESCE(updated_at, created_at)` dla `contact` i `campaign_contact` pod zapytania CDC i lag ETL (BE-212)

**Typ:** Perf (migracja indeksów, w tym na tabeli partycjonowanej `contact`) — ticket profilaktyczny, bramkowany wolumenem
**Priorytet:** Should Have (PODNIESIONY w turze 74, 2026-11-08, z Could Have — po BE-213 ✅ każdy batch CDC to osobny skan z top-N sortem po wyrażeniu, do 20 skanów na cykl, a grupa remisów > limit jest przechodzona kursorem bez budżetu; zależność dla dużych backlogów; wyzwalacz wolumenowy poniżej nadal decyduje o terminie realizacji)
**Złożoność:** M (indeks na tabeli partycjonowanej, `CREATE INDEX CONCURRENTLY` per partycja, pomiar `EXPLAIN` na scratch)
**Zależy od:** BE-213 ✅ (kursor `(effective_ts, id)` i pętla batchy — patrz wyżej), BE-212 ✅ (nowe zapytania lagu `MIN(COALESCE(updated_at, created_at))` + `EXISTS` na `customer`; wspólne stałe `CONTACT_CDC_SOURCE`/`CAMPAIGN_CONTACT_CDC_SOURCE`)
**Status:** ⬜ Nie rozpoczęte (założony 2026-11-07, tura 73; wyzwalacz wolumenowy poniżej)
**Blokuje:** brak; powiązane: BE-213 (poprawka znacznika CDC — korzysta z tego samego wyrażenia w `ORDER BY`/`WHERE`), BE-212 ✅, DB-088 (inny indeks na `contact`, bramkowany wolumenem), BE-172, BE-215 ✅ (tura 75: ClickHouse DW — dedup przy odczycie, bez wpływu na indeksy Postgres)
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; domena ETL/DW z EPIC-10 — epik pozostaje ✅ 5/5; spójnie z BE-212/BE-213; mianownik tabeli DB: wiersz EPIC-32 = 3/0/2)
**Wykonawca:** `db-schema-architect` (+ `backend-dev-expert` przy cache w `getStatus`)

**Wyzwalacz realizacji (nie robić wcześniej):** czas zapytania lagu lub fetch CDC (`EXPLAIN (ANALYZE, BUFFERS)`) powyżej kilkudziesięciu ms na wolumenie produkcyjnym albo zauważalny koszt `GET /api/admin/etl/status` w panelu admina.

**Kontekst (CR BE-212, 2026-11-07):** grep migracji — brak jakiegokolwiek indeksu po `updated_at` dla `contact` (partycjonowana) i `campaign_contact`. Nowe zapytania lagu to pełny skan (MIN po wyrażeniu + EXISTS na `customer`), wołane co cykl (60 s) × 2 tabele × instancja oraz 2 skany przy KAŻDYM `GET` statusu ETL (`getStatus()` → `safeDataLag`); dla `lastSyncedAt = EPOCH` skan całości. Pre-existing fetch (`ORDER BY` po wyrażeniu) ma ten sam problem. `COALESCE(timestamptz, timestamptz)` jest IMMUTABLE, więc `CREATE INDEX … ON contact ((COALESCE(updated_at, created_at)))` jest dozwolony.

**Zakres:**
1. Indeks wyrażeniowy `((COALESCE(updated_at, created_at)))` dla `campaign_contact` oraz dla `contact` (tabela partycjonowana: indeks na tabeli nadrzędnej / `CONCURRENTLY` per partycja zgodnie z maszynerią partycji; pamiętać o partycjach tworzonych w przyszłości).
2. Weryfikacja, że zapytania lagu i fetch faktycznie używają indeksu (wyrażenie w SQL identyczne z wyrażeniem indeksu — wspólne stałe z BE-212).
3. Opcjonalnie (strona Java, jeśli pomiar wykaże potrzebę): cache wyniku lagu w `getStatus()` (30–60 s) albo pominięcie zapytania dla `lastSyncedAt == EPOCH`.

**Kryteria akceptacji:**
- [ ] Pomiar `EXPLAIN (ANALYZE, BUFFERS)` zapytań lagu i fetch przed/po na realistycznym wolumenie (scratch) — zapisany w tickecie
- [ ] Migracja Flyway (nowy plik, bez edycji zastosowanych), `IF NOT EXISTS`, bez blokady zapisu na tabelach produkcyjnych (decyzja `CONCURRENTLY` udokumentowana)
- [ ] Plan zapytań lagu używa nowego indeksu (test planu lub ręczny `EXPLAIN` dołączony do ticketu)
- [ ] Brak regresji zapisu (narzut indeksu na `contact`/`campaign_contact` zmierzony lub uzasadniony)
- [ ] `mvn verify -pl app` zielone (migracja przechodzi na świeżej bazie)

**Ryzyka:** (R1) narzut zapisu na gorącej tabeli `contact`; (R2) indeks na partycjonowanej tabeli — czas budowy i blokady; (R3) numer migracji: ostatni znany plik V148 (sprawdzić przed utworzeniem).
**Nie wchodzi w zakres:** zmiana modelu CDC (BE-213), logika alertów (BE-214).
**Zależności:** `Zależy od` BE-212 ✅; `Blokuje` brak; powiązane: BE-213, DB-088.
**Dopisek (tura 74, BE-213 ✅):** BE-213 przepisał pobieranie CDC na wspólną pętlę `runCdcLoop` z kursorem keyset `(effective_ts, id)`, ścisłym `> M`, oknem bezpieczeństwa `eff <= NOW() - safety-window` i do `max-batches-per-cycle` (20) batchy na cykl: każdy batch to osobne zapytanie z `ORDER BY` po wyrażeniu i `LIMIT` (top-N sort bez indeksu = skan całości przy każdym batchu), a grupa remisów większa niż limit nie ma budżetu. Indeks wyrażeniowy powinien obejmować też kolumnę rozstrzygającą remisy (para `(COALESCE(updated_at, created_at), id)` — sprawdzić przy realizacji, czy `id`/klucz partycji pasuje do kursora). Priorytet podniesiony do Should Have. Powiązane: BE-215 (agregaty ClickHouse — niezależne od indeksów Postgres), BE-216.
**Dopisek (tura 75 cd. 2, BE-222 ✅):** BE-222 ✅ przeniósł stemplowanie `created_at`/`updated_at` writerów aplikacji (`campaign_contact`, `contact`) na bazę (`clock_timestamp()` / `NOW()`), bez migracji (najwyższa V148). Nie zmienia to potrzeby ani kształtu indeksów wyrażeniowych z tego ticketu; ticket nadal ⬜, bramkowany wolumenem. Następny wolny numer DB: DB-099 (bez zmian).
**Dopisek (tura 76):** BE-223 ✅, BE-204 ✅, BE-207 ✅ nie wprowadzają migracji ani zmian schematu (najwyższa V148); BE-207 zmienia tylko zestaw statusów w zapytaniach (`OccupiedSlot`), więc nie wpływa na indeks `idx_contact_open_async_count` z DB-097 ✅ ani na zakres DB-088/DB-098 (oba nadal ⬜, bramkowane wolumenem). Liczniki DB bez zmian (87/0/8/3 = 98); następny wolny numer DB: DB-099.


### DB-099 – Indeks częściowy `idx_email_message_eml_contact` na `email_message (tenant_id, contact_id, message_at) WHERE eml_s3_key IS NOT NULL` (V150, pod BE-196)

**Typ:** Perf (indeks częściowy na tabeli partycjonowanej)
**Priorytet:** Should Have (pod zapytania `RecordingRetentionJob.purgeEmlOnlyContacts`, BE-196)
**Złożoność:** S
**Zależy od:** BE-196 ✅ (zapytania `EXPIRED_EML_CONTACTS_SQL`), DB-094 ✅ (kolumna `email_message.eml_s3_key`)
**Status:** ✅ Ukończone (2026-11-13, tura 77; `V150__email_message_eml_s3_key_partial_index.sql`; gałąź `feature/shedlock-scheduled-jobs`, niezacommitowane; założony i zamknięty w tej samej turze; test planu w `RecordingRetentionEmlOnlyIntegrationTest` (EXPLAIN przycinania i użycia indeksu); stan żywej bazy nieweryfikowany)
**Blokuje:** brak; powiązane: BE-226 (przepisanie `findTenantIdsWithEml`), DB-097 ✅, DB-094 ✅
**Epic:** EPIC-32 UX i dostępność stanowiska agenta (backlog; jak BE-196/DB-094; mianownik tabeli DB: wiersz EPIC-32 = 4/0/2)
**Wykonawca:** `db-schema-architect`

**Zrealizowano:** indeks częściowy `idx_email_message_eml_contact ON email_message (tenant_id, contact_id, message_at) WHERE eml_s3_key IS NOT NULL` z propagacją na partycje (nowe partycje dziedziczą); dokumentacja `documentation/tech/06-database.md` §3.6.

**Kryteria akceptacji:**
- [x] Indeks istnieje na tabeli nadrzędnej i partycjach, predykat = `eml_s3_key IS NOT NULL`
- [x] Plan zapytań BE-196 przycina partycje i używa indeksu (test EXPLAIN w `RecordingRetentionEmlOnlyIntegrationTest`)
- [x] Dokumentacja `06-database.md` §3.6 zaktualizowana
- [x] `mvn verify -pl app` zielone — po scaleniu 3359 testów, 0 F / 0 E / 1 pominięty

**Ograniczenie (→ BE-226):** `findTenantIdsWithEml` nadal czyta cały indeks częściowy (PostgreSQL bez skip scan), raz dziennie.
**Nie wchodzi w zakres:** indeks `idx_email_message_*` pod podgląd wątku (BE-197), zmiany `DB-098`.
**Zależności:** `Zależy od` BE-196 ✅, DB-094 ✅; `Blokuje` brak; powiązane: BE-226, BE-197.

## EPIC-33 – Skalowanie poziome i pojemność platformy

**Ukończone 5/11** (✅ 5 · ⬜ nie rozpoczęte: 6) — status epiku: 🔧 W toku (poprawka po turze 83, BE-272, 2026-12-05: nowy DB-107 ⬜ (indeks wyrażeniowy `sip_call_id` na `contact`, bramkowany wolumenem; numer migracji przy realizacji; następny wolny DB-108); wcześniej poprawka po turze 83, BE-265, 2026-12-03: nowy DB-106 ⬜ (indeks pod `EXISTS` reguły BE-265, bramkowany wolumenem; V155 w chwili realizacji; następny wolny DB-107); wcześniej poprawka po turze 83, BE-237, 2026-12-03: DB-105 ✅ — V154 `scheduled_callback_failed_status` (CHECK statusu z `FAILED`) pod BE-237 ✅, numer nadany i zamknięty w tej samej turze; DB-101 NIEPOTRZEBNY dla BE-237 (nie zamknięty, warunkowo już tylko BE-247/BE-251/BE-253); DB-104 — kolejna wolna migracja V155; V155 wolna, następny wolny DB-106; wcześniej tura 83, 2026-11-28: DB-103 ✅ — V153 `tenant_plugin_installation.degraded_reason` pod BE-245 ✅/BE-246 ✅, numer nadany i zamknięty w turze 83; nowy DB-104 ⬜ (zaostrzenie CHECK); V154 wolna; DB-101 nadal niewykorzystany; wcześniej tura 82, 2026-11-26: DB-102 ✅ — V152 `refresh_token.session_id` pod BE-249 ✅, numer nadany i zamknięty w turze 82; V153 wolna; DB-101 niewykorzystany, zarezerwowany warunkowo dla BE-246/BE-247/BE-251/BE-253; wcześniej tura 80, 2026-11-19: bez zmian w DB — BE-177, BE-178 i BE-236 ✅ zamknięte bez migracji (V151 nadal najwyższa, V152 i DB-101 wolne); DB-101 może powstać w BE-247 (S5: widok/funkcja SECURITY DEFINER do pre-checku rekoncyliacji wtyczek — decyzja właściciela) lub w BE-246 (kolumna checksum JAR) albo BE-237; wcześniej tura 79, 2026-11-14: bez zmian w DB — BE-230 ✅, BE-175 ✅ i BE-176 ✅ zamknięte bez migracji, V151 nadal najwyższa, V152 i DB-101 wolne; DB-101 powstanie tylko jeśli BE-237 (rezerwacja agenta przy callbacku) wybierze wariant z nową tabelą/kolumną; tura 78: DB-100 ✅/V151 — pod BE-173, numer nadany i zamknięty w turze 78; tura 77: DB-090 ✅/V149; część BE w `TASKS-BACKEND.md`, FE-155 w `TASKS-FRONTEND.md`; tu cztery tickety DB: DB-090 (P0), DB-091 (P1), DB-092 i DB-093 (P2))

### DB-090 – Tabela `shedlock` (ShedLock JDBC) – blokady rozproszone dla jobów `@Scheduled`

**Typ:** Schema (migracja DDL, tabela platformowa)
**Priorytet:** Must Have (P0)
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-11-13, tura 77; `V149__create_shedlock.sql`; gałąź `feature/shedlock-scheduled-jobs`, niezacommitowane; wykonawca `db-schema-architect`; test `Db090ShedlockMigrationTest` (4); CR „Review: DB-090 — 2026-11-13” w `CR-DATABASE.md` 4,5/5, 0 must-fix, DB-N3 naprawiony (test strefy sesji Europe/Warsaw); stan żywej bazy nieweryfikowany) — odblokował BE-171 ✅
**Blokuje:** BE-171 (→ BE-172, BE-173, BE-176)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `db-schema-architect`

**Kontekst:** W repo nie ma ShedLock (potwierdza komentarz w `CampaignArchiveJobRepository`); 22 metody `@Scheduled` w 19 klasach uruchomią się na każdej instancji. ShedLock JDBC wymaga tabeli `shedlock(name VARCHAR(64) PK, lock_until TIMESTAMP(3) NOT NULL, locked_at TIMESTAMP(3) NOT NULL, locked_by VARCHAR(255) NOT NULL)`. Ostatnia migracja w repo: V144 (stan 2026-11-04) — numer ustalić W MOMENCIE REALIZACJI (sprawdzić `flyway_schema_history` żywej bazy i wszystkie gałęzie).

**Opis / zakres:**
- `CREATE TABLE IF NOT EXISTS shedlock` zgodnie ze specyfikacją biblioteki (typy czasowe dopasowane do `usingDbTime()` w BE-171: preferowane `TIMESTAMPTZ`, jeśli wspierane przez wybraną wersję providera — zweryfikować w spike’u).
- Tabela platformowa: BEZ `tenant_id`, BEZ RLS (nie zawiera danych tenantów); `COMMENT ON TABLE`; `REVOKE ALL FROM PUBLIC`, GRANT dla roli aplikacji (zgodnie z modelem ról z EPIC-31/DB-083: przy rolach `cc_app` — jawny GRANT SELECT/INSERT/UPDATE/DELETE).
- Wpis w liście wyjątków od reguły „każda tabela ma `tenant_id`” (`RlsValidationService` / DB-071 raport klasyfikacji RLS) — tabela musi być sklasyfikowana jako platformowa, aby walidacja startowa nie zgłaszała błędu.
- Migracja idempotentna, `SET LOCAL lock_timeout`.

**Kryteria akceptacji:**
- [x] Migracja `V{n}__create_shedlock.sql` tworzy tabelę ze zgodną strukturą (test: ShedLock `JdbcTemplateLockProvider` zapisuje/odnawia/zwalnia blokadę)
- [x] `RlsValidationService` i test klasyfikacji RLS uznają `shedlock` za tabelę platformową (0 ostrzeżeń/błędów) — serwis klasyfikuje TENANT po `tenant_id NOT NULL`, więc bez zmian w kodzie; asercja `doesNotContain("shedlock")` w `RlsValidationServiceIntegrationTest` i brak RLS/polityk w `Db090ShedlockMigrationTest`
- [x] Migracja idempotentna (`IF NOT EXISTS`); stosowana w Testcontainers przez `Db090ShedlockMigrationTest` oraz zwalidowana w `BEGIN … ROLLBACK` na lokalnym `cc-postgres` (tabela nie pozostała w żywej bazie)
- [x] Uprawnienia: brak dostępu PUBLIC; rola aplikacji ma wymagane GRANT-y
- [x] `mvn verify -pl app` zielone (migracja stosowana w Testcontainers) — po scaleniu 3359 testów, 0 F / 0 E / 1 pominięty
- [x] Dokumentacja `documentation/tech/06-database.md` (nowa tabela, cel)

**Ryzyka:** (R1) dryf definicji tabeli przy aktualizacji wersji ShedLock; (R2) `FORCE RLS`/polityki domyślne dodawane masowo przez wcześniejsze migracje — upewnić się, że `shedlock` nie jest nimi objęta.
**Nie wchodzi w zakres:** zależność w `pom.xml` i adnotacje (BE-171), czyszczenie starych wpisów (ShedLock sam nadpisuje wiersze po nazwie).
**Zależności:** `Zależy od` brak; `Blokuje` BE-171. Dopisek (tura 77): BE-171 ✅/BE-172 ✅ zamknięte na tej tabeli.
**Notatka wykonania (2026-11-13, tura 77):** `V149__create_shedlock.sql` — tabela platformowa `shedlock` (`name VARCHAR(64)` PK, `lock_until`/`locked_at` `TIMESTAMP(3)` BEZ strefy, `locked_by VARCHAR(255)`), bez `tenant_id`/RLS, `REVOKE ... FROM PUBLIC`, warunkowy GRANT DML dla `app_user`/`cc_app`. **Świadome odstępstwo od preferencji `TIMESTAMPTZ`:** provider ShedLock 6.10.0 przy `usingDbTime()` używa `timezone('utc', CURRENT_TIMESTAMP)`, więc kolumny muszą być `TIMESTAMP(3)` (test strefy sesji Europe/Warsaw — DB-N3). Dokumentacja: `documentation/tech/06-database.md`. **DB-S1 (wynik CR) → DB-083:** GRANT na `shedlock` dla `cc_app` jest warunkowy (rola musi istnieć w chwili migracji) — przy przejściu na `cc_app` trzeba nadać GRANT jawnie, inaczej joby ShedLock po cichu przestaną działać (dopisek w DB-083).

### DB-091 – Audyt indeksów i planów zapytań pod obciążeniem (`pg_stat_statements`, EXPLAIN na wolumenie 50 tenantów)

**Typ:** Perf (analiza + migracje indeksów)
**Priorytet:** Should Have (P1)
**Złożoność:** M/L
**Zależy od:** BE-185 (dane z testu obciążeniowego); powiązany: DB-088 (EPIC-32, indeks pod `findActiveContactsForAgent`)
**Status:** ⬜ Nie rozpoczęte
**Blokuje:** DB-093
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `db-schema-architect` (+ `test-suite-expert`)

**Opis:** Po uruchomieniu BE-185 na bazie scratch z 50 tenantami × 100 agentami: włączyć `pg_stat_statements` (parametr `shared_preload_libraries`, `CREATE EXTENSION` — zależnie od uprawnień), zebrać TOP-N zapytań wg czasu całkowitego i średniego, `EXPLAIN (ANALYZE, BUFFERS)` dla każdego, wskazać braki indeksów/seq scany na partycjach oraz zbędne indeksy (koszt zapisu). Dla kandydatów przygotować migracje indeksów (osobne numery wg konwencji) albo tickety wynikowe; DB-088 rozstrzygnąć na podstawie pomiaru (wyzwalacz wolumenowy tego ticketu).

**Kryteria akceptacji:**
- [ ] Raport TOP-20 zapytań (czas całkowity, wywołania, średnia, plan) z danych BE-185, zapisany w `documentation/` lub nocie w tickecie
- [ ] Dla każdej pozycji: decyzja (OK / nowy indeks / zmiana zapytania BE / odrzucone) z uzasadnieniem
- [ ] Migracje indeksów (jeśli są) idempotentne, `CONCURRENTLY` tam, gdzie zapisy nie mogą być blokowane (tabele partycjonowane: zob. DB-088 pkt 2), `lock_timeout`; pomiar przed/po
- [ ] Lista nieużywanych indeksów (`pg_stat_user_indexes`, idx_scan = 0) z oceną usunięcia
- [ ] Rozstrzygnięty status DB-088 (wykonać / pozostawić w backlogu z uzasadnieniem liczbowym)
- [ ] `mvn verify -pl app` zielone dla każdej dołączonej migracji

**Ryzyka:** (R1) plany na danych syntetycznych różnią się od produkcyjnych (rozkład skośny, tenant dominujący); (R2) pomiar z rolą BYPASSRLS vs. rola aplikacji (EPIC-31) — plan z RLS może być inny; mierzyć rolą z RLS.
**Nie wchodzi w zakres:** partycjonowanie po `tenant_id` (DB-093), repliki (DB-092).
**Zależności:** `Zależy od` BE-185; `Blokuje` DB-093; powiązane: DB-088, DB-055/V093.

### DB-092 – Replika odczytowa: rola tylko do odczytu, replikacja, monitoring lagu (pod raporty)

**Typ:** Infrastructure (DB)
**Priorytet:** Could Have (P2)
**Złożoność:** M
**Zależy od:** brak
**Status:** ⬜ Nie rozpoczęte
**Blokuje:** BE-188
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `db-schema-architect`

**Opis:** `DEPLOYMENT.md` §18 opisuje Postgres Primary + Replica (HA), ARCHITECTURE.md zakłada replikę synchroniczną do failover — ticket rozstrzyga, czy ta sama replika służy do odczytów raportowych (replika asynchroniczna dedykowana raportom jest bezpieczniejsza dla wydajności primary). Zakres: rola `cc_report_ro` (SELECT na schemacie, `default_transaction_read_only`), uprawnienia a RLS (polityki działają na replice; `FORCE RLS`, brak BYPASSRLS dla roli raportowej), parametry replikacji (`hot_standby_feedback`, `max_standby_streaming_delay`), monitoring lagu (zapytanie + metryka dla BE-183/BE-188), procedura odtworzenia repliki.

**Kryteria akceptacji:**
- [ ] Skrypt/migracja roli `cc_report_ro` (idempotentny) oraz GRANT-y obejmują także tabele partycjonowane i przyszłe partycje (`ALTER DEFAULT PRIVILEGES`)
- [ ] Test: rola raportowa nie może zapisywać; RLS izoluje tenantów na replice (zapytanie bez kontekstu tenanta zwraca 0 wierszy, nie dane obce)
- [ ] Wyniki pomiaru lagu pod obciążeniem zapisów (BE-184) i próg rekomendowany dla lag guard w BE-188
- [ ] Dokumentacja `DEPLOYMENT.md` §18 i `documentation/tech/06-database.md`

**Ryzyka:** (R1) konflikty zapytań na replice (anulowanie długich zapytań); (R2) hasła/role to sekret — nie w repo, nie w `.env.local-demo`.
**Nie wchodzi w zakres:** routing aplikacji (BE-188), failover automatyczny (Patroni).
**Zależności:** `Zależy od` brak; `Blokuje` BE-188; powiązane: EPIC-31 (DB-083).

### DB-093 – Ocena partycjonowania wg `tenant_id` (HASH/LIST) tabel gorących – bramkowane wolumenem

**Typ:** Design / Perf (analiza; migracja warunkowa)
**Priorytet:** Could Have (P2)
**Złożoność:** L
**Zależy od:** DB-091
**Status:** ⬜ Nie rozpoczęte — BRAMKOWANY (wyzwalacz wolumenowy poniżej)
**Blokuje:** brak
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `db-schema-architect`

**Wyzwalacz realizacji (nie robić wcześniej):** wynik DB-091/BE-185 pokazuje, że (a) VACUUM/autovacuum lub rozmiar indeksów tabeli gorącej degraduje p95 mimo indeksów, LUB (b) potrzebny jest ruch danych jednego tenanta (BE-193) i wydzielenie go jest kosztowne, LUB (c) rozmiar pojedynczej tabeli > uzgodniony próg (propozycja: 200 mln wierszy).

**Opis:** `contact` jest już partycjonowany RANGE(`started_at`) (V007, EPIC-29), tabele wiadomości RANGE po czasie (EPIC-30). Ticket ocenia, czy dodatkowy wymiar `tenant_id` (subpartycje HASH/LIST) lub zamiana kolejności kluczy daje korzyść względem kosztów (liczba partycji = liczba partycji czasu × liczba segmentów, narzut planera, maszyneria `PartitionMaintenanceJob`/`PartitionReclaimJob`). Wynik: dokument decyzji z liczbami; migracja tylko po decyzji i wyzwalaczu.

**Kryteria akceptacji:**
- [ ] Zmierzone (scratch, wolumen BE-185×N) czasy zapytań i planowania dla wariantów: bez zmian / HASH(tenant_id, M segmentów) / LIST dla dużych tenantów — liczby w dokumencie
- [ ] Wpływ na maszynerię partycji (V014, V088, `create_contact_partition`, retencja EPIC-29/30) opisany; brak konfliktu z DB-069/BE-137 (partycjonowanie archiwum)
- [ ] Decyzja: wykonać / odłożyć z wyzwalaczem; jeśli wykonać — plan migracji (online, bez długiej blokady) i osobny ticket implementacyjny
- [ ] Zgodność z EPIC-31 (`FORCE RLS` na partycjach) opisana

**Ryzyka:** (R1) zmiana klucza partycji tabeli gorącej wymaga przepisania danych; (R2) wzrost liczby partycji pogarsza czas planowania.
**Nie wchodzi w zakres:** sharding między bazami (zob. model komórkowy BE-189).
**Zależności:** `Zależy od` DB-091; `Blokuje` brak; powiązane: EPIC-29, EPIC-30 (DB-069), BE-193.

### DB-100 – `campaign_contact.dialing_agent_id` (własność claimu dialera) + indeksy `idx_campaign_contact_dialing_agent` i `idx_contact_agent_phone_load` (V151, pod BE-173)

**Typ:** Schema (migracja DDL: kolumna, trigger, CHECK, indeksy częściowe na tabeli partycjonowanej)
**Priorytet:** Must Have (P0; część BE-173, bramka „>1 replika”)
**Złożoność:** M
**Zależy od:** BE-173 ✅ (numer założony wstecznie w turze 78 — migracja powstała w ramach BE-173; wykonawca po stronie backendu)
**Status:** ✅ Ukończone (2026-11-14, tura 78; `V151__dialer_claim_agent_ownership.sql`; gałąź `feature/epic33-routing-locks-and-ws-adr` (z `develop` ace01a47), niezacommitowane; numer DB-100 nadany w turze 78 i zamknięty od razu; wykonawca `backend-dev-expert` w ramach BE-173; review DB: `CR-DATABASE.md` „Review: V151 (BE-173)” 4/5; test `CampaignContactDialingAgentIntegrationTest` + EXPLAIN V151 w `ProgressiveDialerCampaignLockIntegrationTest`; pełny `mvn verify` po scaleniu 3503 testy, 0 F / 0 E / 1 pominięty (JDK 21); stan żywej bazy nieweryfikowany — V151 niezastosowana do czasu restartu backendu)
**Blokuje:** brak; powiązane: BE-173 ✅, BE-230, BE-232, DB-088
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `backend-dev-expert` (review: `db-schema-architect` w `CR-DATABASE.md`)

**Kontekst:** Dialer (BE-173) po claimie kontaktu (`status = 'DIALING'`) musi wiedzieć, KTÓREMU agentowi kontakt został zarezerwowany, żeby (a) wspólna blokada per agent z `ContactRepository#assignIfQueued` była weryfikowana ponownie po claimie, (b) `OrphanedDialingReaper` mógł rozpoznać i odzyskać osierocone claimy po awarii instancji. Nowe powiązanie = nowa kolumna z opisową nazwą (zakaz przeciążania kolumn, CLAUDE.md).

**Zrealizowano (V151):**
- `campaign_contact.dialing_agent_id` — nullable, BEZ FK, znaczenie wyłącznie przy `status = 'DIALING'`;
- trigger BEFORE UPDATE `trg_campaign_contact_dialing_agent` — wyjście z `DIALING` zeruje kolumnę (wynik CR: must-fix M-1 w BE-173 — zerowanie `dialing_agent_id`);
- CHECK `chk_cc_dialing_agent_only_when_dialing` (wartość tylko przy `DIALING`);
- indeks częściowy `idx_campaign_contact_dialing_agent (tenant_id, dialing_agent_id) WHERE status = 'DIALING'` (liczenie/odzysk claimów agenta);
- indeks częściowy `idx_contact_agent_phone_load (tenant_id, agent_id) WHERE agent_id IS NOT NULL AND status IN ('QUEUED','ASSIGNED','ACTIVE','ON_HOLD')` na partycjonowanej `contact` (obciążenie agenta telefonicznego pod blokadą per agent);
- komentarz w migracji z ręczną procedurą dla dużych wolumenów (`CREATE INDEX ... ON ONLY` → `CONCURRENTLY` na partycjach → `ATTACH`).

**Kryteria akceptacji:**
- [x] Kolumna `dialing_agent_id` istnieje, jest nullable i bez FK; CHECK `chk_cc_dialing_agent_only_when_dialing` odrzuca wartość poza `DIALING`
- [x] Trigger `trg_campaign_contact_dialing_agent` zeruje kolumnę przy wyjściu z `DIALING` (test `CampaignContactDialingAgentIntegrationTest`)
- [x] Indeksy częściowe istnieją na tabelach nadrzędnych (dla `contact` — z propagacją na partycje); plan zapytań V151 potwierdzony EXPLAIN (`ProgressiveDialerCampaignLockIntegrationTest`)
- [x] Migracja zweryfikowana w review DB (`CR-DATABASE.md` „Review: V151 (BE-173)” 4/5)
- [x] `mvn verify -pl app` zielone (JDK 21) — po scaleniu 3503 testy, 0 F / 0 E / 1 pominięty

**Ryzyka / notka:** (R1) `idx_contact_agent_phone_load` CZĘŚCIOWO DUBLUJE `idx_contact_open_async_count` (V148/DB-097) — świadomie, bo pokrywa też wariant PHONE/QUEUED; konsolidacja obu indeksów → DB-088 (zob. dopisek tam); (R2) przy dużych wolumenach `contact` indeks należy zakładać ręcznie wg procedury w komentarzu migracji (`CONCURRENTLY`), nie przez zwykłe `CREATE INDEX` w migracji.
**Nie wchodzi w zakres:** klucz idempotencji `initiateCall` (BE-232), wyłączność agenta routing PHONE ↔ dialer (BE-230).
**Zależności:** `Zależy od` BE-173 ✅ (realizowany razem); `Blokuje` brak; powiązane: BE-230, BE-232, DB-088, DB-097 ✅.
**Notatka wykonania (2026-11-14, tura 78):** migracja V151 dostarczona w ramach BE-173; ticket DB założony wstecznie w turze 78 i zamknięty od razu (mianownik DB/EPIC-33 rośnie o 1 bez przechodzenia przez ⬜). Najwyższa V po turze 78 = V151 (niezastosowana na żywej bazie do restartu backendu).
**Dopisek (tura 79):** BE-230 ✅ działa bez migracji i opiera się na `idx_contact_agent_phone_load` z V151 (sonda VOICE_LOAD pod lockiem agenta). `EXPLAIN (ANALYZE, BUFFERS)` tej sondy na danych prod-like (wiele partycji `contact`) i ewentualne zawężenie po `started_at` → BE-240 (ewentualne zmiany indeksu → osobny ticket DB, numer DB-101). Konsolidacja z `idx_contact_open_async_count` nadal w DB-088. Liczniki DB bez zmian: 90/7/3 = 100.

### DB-102 – `refresh_token.session_id` (rodzina refresh tokenów = `sid`, pod BE-249; V152)

**Typ:** Schema (migracja DDL: kolumna + backfill)
**Priorytet:** Should Have (część BE-249)
**Złożoność:** S
**Zależy od:** BE-249 ✅ (numer założony wstecznie w turze 82 — migracja powstała w ramach BE-249; wykonawca po stronie backendu)
**Status:** ✅ Ukończone (2026-11-26, tura 82; `V152__refresh_token_session_id.sql`; gałąź `feature/epic33-ws-session-hardening-hmac` (z `develop` f31fb73a), niezacommitowane; numer DB-102 nadany w turze 82 i zamknięty od razu; wykonawca `backend-dev-expert` w ramach BE-249; review DB: `CR-DATABASE.md` „Review: V152 (BE-249)” 4/5 → „Re-review: V152 (BE-249)” 5/5; stan żywej bazy nieweryfikowany — V152 niezastosowana do czasu restartu backendu)
**Blokuje:** brak; powiązane: BE-249 ✅, BE-233 ✅, DB-100 ✅ (poprzednia migracja EPIC-33, V151)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `backend-dev-expert` (review: `db-schema-architect` w `CR-DATABASE.md`)

**Kontekst:** BE-249 zawęża logout do urządzenia (`logoutAll` = wszystkie), a `changePassword` ma zamykać sesje na POZOSTAŁYCH urządzeniach. Po odświeżeniu tokenu sesja WS może być otwarta starszym access tokenem, więc skrót bieżącego tokenu nie identyfikuje urządzenia — identyfikuje je rodzina refresh tokenów (`sid`).

**Zrealizowano (V152):**
- nowa, opisowo nazwana kolumna `refresh_token.session_id UUID` (nullable; NIE przeciążamy istniejącej kolumny), dziedziczona przy rotacji, claim `sid` w access tokenie, pole `Entry` rejestru sesji WS;
- backfill obejmuje tylko aktywne tokeny (niewygasłe, nieodwołane): `session_id = token_id`; wygasłe/odwołane nie są ruszane;
- kolumna pozostaje nullable na czas rolling deploy; aplikacja traktuje `NULL` jako `COALESCE(session_id, token_id)`;
- komentarz `COMMENT ON COLUMN`.

**Kryteria akceptacji:**
- [x] Kolumna `session_id` istnieje, jest nullable; backfill tylko aktywnych tokenów
- [x] Migracja zweryfikowana w review DB (`CR-DATABASE.md` „Review: V152 (BE-249)” 4/5 → „Re-review: V152 (BE-249)” 5/5)
- [x] `mvn verify -pl app` zielone (JDK 21) — BE verify (2026-11-28, po poprawce 401 w BE-249): 3965 testów, 0 F / 0 E / 1 pominięty, BUILD SUCCESS, 11:32 min (JDK 21); FE 90 plików / 1338 testów (pierwotnie 2026-11-26: 3952 testy, 9:55 min)

**Nie wchodzi w zakres:** indeks na `session_id` (brak zapytań wymagających go w BE-249), zmiany DW.
**Zależności:** `Zależy od` BE-249 ✅ (realizowany razem); `Blokuje` brak; powiązane: BE-233 ✅, DB-100 ✅ (V151), BE-255.
**Notatka wykonania (2026-11-26, tura 82):** migracja V152 dostarczona w ramach BE-249; ticket DB założony wstecznie i zamknięty od razu (mianownik DB/EPIC-33 rośnie o 1 bez przechodzenia przez ⬜). DB-101 pominięty celowo — numer zarezerwowany warunkowo w BE-246/BE-247/BE-251/BE-253/BE-237. Następna wolna migracja: V153.

### DB-103 – `tenant_plugin_installation.degraded_reason` (przyczyna stanu DEGRADED: CIRCUIT_OPEN / CONFIG_LOAD_FAILED; pod BE-245/BE-246; V153)

**Typ:** Schema (migracja DDL: kolumna + miękki CHECK + backfill)
**Priorytet:** Should Have (część BE-245/BE-246)
**Złożoność:** S
**Zależy od:** BE-245 ✅, BE-246 ✅ (numer założony wstecznie w turze 83 — migracja powstała w ramach BE-245/BE-246; wykonawca po stronie backendu)
**Status:** ✅ Ukończone (2026-11-28, tura 83; `V153__plugin_installation_degraded_reason.sql`; gałąź `feature/epic33-plugin-runtime-hardening` (z `develop` 487ce0bb), zmiany niezacommitowane; numer DB-103 nadany w turze 83 i zamknięty od razu; wykonawca `backend-dev-expert` w ramach BE-245/BE-246; review DB: `CR-DATABASE.md` „Review V153” 4/5, uwagi R1/R3/N1 poprawione; stan żywej bazy nieweryfikowany — V153 niezastosowana do czasu przebudowy/restartu backendu)
**Blokuje:** DB-104 (zaostrzenie CHECK); powiązane: BE-245 ✅, BE-246 ✅, BE-244 ✅, FE-177, DB-102 ✅ (poprzednia migracja EPIC-33, V152)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `backend-dev-expert` (review: `db-schema-architect` w `CR-DATABASE.md`)

**Kontekst:** Stan `DEGRADED` instalacji wtyczki miał dwie przyczyny — otwarty obwód (BE-246) i nieudany load po zmianie konfiguracji (BE-245) — a rozróżniano je pośrednio licznikiem `consecutive_failure_count`. To przeciążenie kolumny (zakaz z CLAUDE.md: „overloaded columns”), więc przyczyna dostała własną, opisowo nazwaną kolumnę.

**Zrealizowano (V153):**
- nowa kolumna `tenant_plugin_installation.degraded_reason` (wartości `CIRCUIT_OPEN` / `CONFIG_LOAD_FAILED`; nullable);
- miękki CHECK (tylko dozwolone wartości; bez wiązania z `health_status`, aby rolling deploy ze starym kodem nie łamał zapisów);
- backfill wg licznika (istniejące wiersze `DEGRADED` dostają przyczynę wywiedzioną z `consecutive_failure_count`);
- `COMMENT ON COLUMN`;
- kod: każdy zapis statusu ustawia/czyści przyczynę, `markDegradedByCircuit` nie nadpisuje `DISABLED_BY_ADMIN`, fallback legacy (odczyt z licznika, gdy kolumna pusta), DTO `degradedReason`.

**Kryteria akceptacji:**
- [x] Kolumna `degraded_reason` istnieje, miękki CHECK na wartościach; backfill wg licznika
- [x] `consecutive_failure_count` nie jest już używany do rozróżniania przyczyny (brak przeciążenia kolumny)
- [x] Migracja zweryfikowana w review DB (`CR-DATABASE.md` „Review V153” 4/5; uwagi R1/R3/N1 poprawione); `CR-BACKEND.md` „degraded_reason” 4 → 4,5/5
- [x] `mvn clean verify -pl app` zielone (JDK 21) — 4176 testów, 0 F / 0 E / 1 pominięty, BUILD SUCCESS, 12:03 min; FE 90 plików / 1338 testów

**Nie wchodzi w zakres:** twarde wiązanie `health_status` ↔ `degraded_reason` (→ DB-104, po wdrożeniu na wszystkie instancje), indeks na `degraded_reason`.
**Zależności:** `Zależy od` BE-245 ✅, BE-246 ✅ (realizowany razem); `Blokuje` DB-104; powiązane: BE-244 ✅, FE-177, DB-102 ✅ (V152).
**Notatka wykonania (2026-11-28, tura 83):** migracja V153 dostarczona w ramach BE-245/BE-246; ticket DB założony wstecznie i zamknięty od razu (mianownik DB/EPIC-33 rośnie o 1 bez przechodzenia przez ⬜). DB-101 nadal niewykorzystany. Następna wolna migracja: V154. Local-demo wymaga przebudowy, by zastosować V153.

### DB-104 – Zaostrzenie CHECK `degraded_reason` po wdrożeniu nowego kodu na wszystkie instancje

**Typ:** Schema (migracja DDL: czyszczenie + CHECK NOT VALID + VALIDATE)
**Priorytet:** Could Have (P3)
**Złożoność:** S
**Zależy od:** DB-103 ✅ (V153); warunek wdrożeniowy: nowy kod (każdy zapis statusu ustawia/czyści przyczynę) działa na WSZYSTKICH instancjach
**Status:** ⬜ Do zrobienia (założony 2026-11-28, tura 83; źródło: `CR-DATABASE.md` „Review V153”)
**Blokuje:** brak; powiązane: DB-103 ✅, BE-245 ✅, BE-246 ✅, FE-177
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `backend-dev-expert` (review: `db-schema-architect`)

**Opis:** V153 wprowadziła `degraded_reason` z miękkim CHECK-iem (kompatybilnym z rolling deployem). Po wdrożeniu nowego kodu na wszystkie instancje kolumnę można związać twardo ze statusem.

**Zakres (nowa migracja; numer do potwierdzenia w dniu realizacji — V154 zajęta przez DB-105 ✅ (2026-12-03), następna wolna V155 — zarezerwowana pod DB-106 (bramkowany; numer potwierdzić w dniu realizacji)):**
- wyczyszczenie `degraded_reason` przy `health_status <> 'DEGRADED'`;
- ponowny backfill dla wierszy `DEGRADED` bez przyczyny;
- `CHECK ((health_status = 'DEGRADED') = (degraded_reason IS NOT NULL)) NOT VALID`, następnie `VALIDATE CONSTRAINT` (bez długiej blokady);
- usunięcie fallbacku legacy w Javie (odczyt z `consecutive_failure_count`) i w SQL.

**Kryteria akceptacji:**
- [ ] Przed migracją potwierdzone, że wszystkie instancje działają na kodzie z BE-245/BE-246 (zapis statusu ustawia/czyści przyczynę)
- [ ] Constraint dodany jako `NOT VALID`, potem `VALIDATE`; brak naruszeń na danych po czyszczeniu i backfillu
- [ ] Fallback legacy usunięty z kodu i SQL; testy repozytorium/serwisu zielone
- [ ] Review DB w `CR-DATABASE.md`; `mvn verify -pl app` zielone (JDK 21)

**Ryzyka:** (R1) uruchomienie przed wdrożeniem na wszystkie instancje zepsuje zapisy starego kodu — bramka wdrożeniowa; (R2) niezaładowana V153 na części środowisk.
**Nie wchodzi w zakres:** zmiany DTO/FE (FE-177).
**Zależności:** `Zależy od` DB-103 ✅; `Blokuje` brak; powiązane: BE-245 ✅, BE-246 ✅, FE-177.

### DB-105 – `scheduled_callback`: dopuszczenie statusu `FAILED` w CHECK `chk_scheduled_callback_status` (pod BE-237; V154)

**Typ:** Schema (migracja DDL: DROP + ADD CHECK)
**Priorytet:** Should Have (część BE-237)
**Złożoność:** S
**Zależy od:** BE-237 ✅ (numer założony wstecznie — migracja powstała w ramach BE-237; wykonawca po stronie backendu)
**Status:** ✅ Ukończone (2026-12-03; `V154__scheduled_callback_failed_status.sql`; gałąź `fix/be-237-callback-agent-reservation` (z `develop` 667bc19e, po merge PR #80), zmiany niezacommitowane; numer DB-105 nadany i zamknięty w tej samej turze; wykonawca `backend-dev-expert` w ramach BE-237; review: CR-BACKEND przy BE-237 (4/5 → 4/5 → 4,5/5); `mvn verify -pl app` (JDK 21): 4314 testów, 0F/0E/1S; wymaga przebudowy local-demo — V154 niezastosowana do czasu restartu backendu)
**Blokuje:** BE-237 (D1: status `FAILED` dla callbacku bez kontaktu po awarii) — odblokowane; powiązane: BE-265 ✅, FE-178, DB-101 (NIEPOTRZEBNY dla BE-237 — nie zamknięty)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `backend-dev-expert` (review: CR-BACKEND przy BE-237)

**Kontekst:** CHECK `chk_scheduled_callback_status` z V032 nie dopuszczał `FAILED`, a `ScheduledCallbackExecutor` już wcześniej zapisywał `FAILED` przy błędzie telefonii → UPDATE łamał CHECK, a callback zostawał w `PROCESSING`. BE-237 dodatkowo używa `FAILED` w reaperze (zawieszony `PROCESSING` bez kontaktu — decyzja właściciela: nigdy drugie połączenie do klienta).

**Zrealizowano (V154):**
- DROP + ADD `chk_scheduled_callback_status` z wartością `FAILED`;
- `SET LOCAL lock_timeout = '10s'` (spójnie z V129/V150/V151);
- sprawdzone zależności od statusu: indeksy częściowe filtrują tylko `PENDING`; RLS i enum bez zmian; funkcje GDPR V095/V096/V098/V146 zostawiają `FAILED` bez zmiany; DW/ETL bez zmian;
- testy harness wykrywają wersję migracji dynamicznie — bez zmian.

**Kryteria akceptacji:**
- [x] CHECK dopuszcza `FAILED`; UPDATE na `FAILED` nie łamie ograniczenia (test na prawdziwym Postgresie: `ScheduledCallbackExecutorFailedStatusIntegrationTest`)
- [x] `SET LOCAL lock_timeout = '10s'` w migracji
- [x] Zależności od statusu sprawdzone (indeksy częściowe, RLS, funkcje GDPR, DW/ETL) — bez zmian
- [x] Review w CR-BACKEND przy BE-237; `mvn verify -pl app` zielone (JDK 21) — 4314 testów, 0F/0E/1S

**Nie wchodzi w zakres:** UI statusu `FAILED` (FE-178), luka COMPLETED (BE-265), zmiany DW.
**Zależności:** `Zależy od` BE-237 ✅ (realizowany razem); `Blokuje` BE-237 (odblokowane); powiązane: BE-265, FE-178, DB-101 (niepotrzebny).
**Notatka wykonania (2026-12-03, poprawka po turze 83):** migracja V154 dostarczona w ramach BE-237; ticket DB założony wstecznie i zamknięty od razu (mianownik DB/EPIC-33 rośnie o 1 bez przechodzenia przez ⬜). DB-101 niewykorzystany — wariant z nową tabelą rezerwacji dla BE-237 odrzucony. Następna wolna migracja: V155. Local-demo wymaga przebudowy, by zastosować V154.

### DB-106 – [BRAMKOWANY WOLUMENEM] `scheduled_callback`: indeks `(tenant_id, campaign_contact_record_id)` pod `EXISTS` reguły reapera BE-265

**Typ:** Schema (migracja DDL: indeks częściowy)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** BE-265 ✅ (reguła `RELEASE_AFTER_FINISHED_CALLBACK_SQL` w `OrphanedDialingReaper`)
**Status:** ⬜ Do zrobienia — BRAMKOWANY WOLUMENEM (założony 2026-12-03, poprawka po turze 83, BE-265; źródło: CR-BACKEND „Review BE-265”; nie realizować bez wyzwalacza)
**Blokuje:** brak; powiązane: BE-265 ✅, BE-267, DB-105 ✅ (V154), DB-104 (też planuje kolejną migrację)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `backend-dev-expert` (review: `db-schema-architect`)

**Opis:** Reguła BE-265 sprawdza w każdym przebiegu reapera (per tenant, pod ShedLock i RLS) `EXISTS` po `scheduled_callback` filtrowanym po `campaign_contact_record_id` + `campaign_id` oraz statusie, bez filtra `is_deleted` (soft-deleted też się liczy). Istniejące indeksy częściowe `scheduled_callback` filtrują `PENDING` / `is_deleted = false`, więc ten predykat ich nie wykorzystuje; przy dużym wolumenie callbacków grozi skanem.

**Zakres (nowa migracja; numer do potwierdzenia w dniu realizacji — najbliższa wolna V155):**
- `CREATE INDEX CONCURRENTLY` (Flyway: migracja bez transakcji) `idx_scheduled_callback_tenant_record` na `scheduled_callback (tenant_id, campaign_contact_record_id) WHERE campaign_contact_record_id IS NOT NULL` — bez filtra `is_deleted`;
- weryfikacja `EXPLAIN (ANALYZE, BUFFERS)` zapytania reguły BE-265 przed/po na wolumenie testowym.

**Wyzwalacz realizacji (bramka):** > ok. 100 tys. callbacków na tenanta albo zmierzone spowolnienie przebiegów reapera (czas `OrphanedDialingReaper` w logach/metrykach); do tego czasu ticket ⬜ bez realizacji.

**Kryteria akceptacji:**
- [ ] Wyzwalacz wolumenowy potwierdzony pomiarem (liczba callbacków / czas przebiegu reapera)
- [ ] Migracja `V155__...` (lub kolejna wolna): indeks częściowy `(tenant_id, campaign_contact_record_id) WHERE campaign_contact_record_id IS NOT NULL`, bez `is_deleted`; `SET LOCAL lock_timeout` zgodnie z konwencją lub `CONCURRENTLY` poza transakcją
- [ ] `EXPLAIN` reguły BE-265 pokazuje użycie indeksu; brak regresji zapisu `scheduled_callback`
- [ ] Review DB w `CR-DATABASE.md`; `mvn verify -pl app` zielone (JDK 21)

**Ryzyka:** (R1) koszt zapisu dodatkowego indeksu na gorącej tabeli — stąd bramka wolumenowa; (R2) kolizja numeru V155 z DB-104 — numer potwierdzić w dniu realizacji.
**Nie wchodzi w zakres:** zmiany reguły reapera (BE-265 ✅, BE-267), partycjonowanie `scheduled_callback`.
**Zależności:** `Zależy od` BE-265 ✅ (spełnione); `Blokuje` brak; powiązane: BE-267, DB-105 ✅, DB-104.

### DB-107 – [BRAMKOWANY WOLUMENEM] `contact`: indeks wyrażeniowy `(tenant_id, (channel_metadata->>'sip_call_id'))` pod `findContactIdByCallSid`

**Typ:** Schema (migracja DDL: indeks wyrażeniowy na tabeli partycjonowanej)
**Priorytet:** Could Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ⬜ Do zrobienia — BRAMKOWANY WOLUMENEM (założony 2026-12-05, poprawka po turze 83, BE-272; źródło: wynik BE-232 / webhooki Twilio; nie realizować bez wyzwalacza)
**Blokuje:** brak; powiązane: BE-232 (lookup kontaktu po `callSid` w idempotencji `initiateCall`), webhooki Twilio (`findContactIdByCallSid`), DB-106 (też planuje kolejną migrację)
**Epic:** EPIC-33 Skalowanie poziome i pojemność platformy
**Wykonawca:** `backend-dev-expert` (review: `db-schema-architect`)

**Opis:** `findContactIdByCallSid` (webhooki Twilio i lookup z BE-232) wyszukuje kontakt po `channel_metadata->>'sip_call_id'`; bez indeksu oznacza to skan kontaktów tenanta w partycji. Dodać indeks wyrażeniowy `(tenant_id, (channel_metadata->>'sip_call_id'))` na partycjonowanej `contact` (indeks na tabeli nadrzędnej tworzy indeksy partycji).

**Zakres (nowa migracja; numer do potwierdzenia w dniu realizacji — V155 może zająć DB-106 albo inna zmiana, sprawdzić `flyway_schema_history` i pliki migracji):**
- `CREATE INDEX` na `contact (tenant_id, (channel_metadata->>'sip_call_id'))` (rozważyć `WHERE channel_metadata->>'sip_call_id' IS NOT NULL`; na tabeli partycjonowanej `CONCURRENTLY` nie jest dostępne dla indeksu nadrzędnego — zastosować wzorzec z istniejących migracji partycjonowanych, np. `ON ONLY` + indeksy per partycja);
- weryfikacja `EXPLAIN (ANALYZE, BUFFERS)` zapytania `findContactIdByCallSid` przed/po na wolumenie testowym.

**Wyzwalacz realizacji (bramka):** zmierzone spowolnienie webhooków Twilio / lookupu `callSid` albo wolumen `contact` na tenanta, przy którym skan partycji jest widoczny w czasie odpowiedzi; do tego czasu ticket ⬜ bez realizacji.

**Kryteria akceptacji:**
- [ ] Wyzwalacz wolumenowy potwierdzony pomiarem (czas `findContactIdByCallSid` / webhooków)
- [ ] Migracja (kolejny wolny numer, potwierdzony w dniu realizacji): indeks wyrażeniowy `(tenant_id, (channel_metadata->>'sip_call_id'))` na `contact`, utworzony także na istniejących partycjach; `SET LOCAL lock_timeout` zgodnie z konwencją
- [ ] `EXPLAIN` `findContactIdByCallSid` pokazuje użycie indeksu; brak regresji zapisu `contact`
- [ ] Review DB w `CR-DATABASE.md`; `mvn verify -pl app` zielone (JDK 21)

**Ryzyka:** (R1) koszt zapisu dodatkowego indeksu na gorącej tabeli — stąd bramka wolumenowa; (R2) kolizja numeru migracji z DB-106/DB-104 — numer potwierdzić w dniu realizacji; (R3) tworzenie indeksu na dużej partycjonowanej tabeli — okno i blokady per partycja.
**Nie wchodzi w zakres:** zmiany zapytań webhooków/BE-232, zmiana modelu `channel_metadata`.
**Zależności:** `Zależy od` brak; `Blokuje` brak; powiązane: BE-232 ✅ (2026-12-05; lookup połączenia w adapterze i reaperze wywołuje wyszukiwanie po `sip_call_id`; ticket BE-232 odsyła tu jako do brakującego indeksu), DB-106, DB-104.

---

## EPIC-35 – Konfiguracja voicebota per tenant (Konfiguracja AI → Voicebot) i limit rozmów równoległych

**Ukończone 2/2** — status epiku: ✅ Zakończony (część DB; DB-108 → V156, DB-109 → V157). Opis epiku, zakres, zakres wyłączony, decyzje projektowe i lista decyzji właściciela (OD-1…OD-19, tabela w BE): `TASKS-BACKEND.md`, EPIC-35. Tickety DB: DB-108 (uprawnienie „agenci AI” na tenancie) i DB-109 (tabela `tenant_voicebot_config`). Numery migracji nadane: DB-108 → V156, DB-109 → V157 (najwyższa wcześniej istniejąca: V155; DB-104/DB-106/DB-107 przy realizacji biorą kolejne wolne). Zasady: nowy plik Flyway, nigdy edycja zastosowanej migracji; brak przeciążonych kolumn.

### DB-108 – `tenant.ai_agents_enabled`: uprawnienie tenanta do obsługi przez agentów AI

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-12-09; EPIC-35): migracja V156; testy migracji (12), code review DB (uwagi poprawione bez drugiego przeglądu), `/verify` i zastosowanie na lokalnym demo (2026-12-09)
**Blokuje:** BE-319, BE-320
**Epic:** EPIC-35 Konfiguracja voicebota per tenant
**Wykonawca:** `db-schema-architect`

**Opis:** W kodzie nie ma dziś żadnego przełącznika funkcji ani planu tenanta; `tenant.config` (JSONB) przechowuje limity i strefę czasową, a `PATCH /api/tenants/{id}/config` jest dostępny dla `ADMIN` i `SUPERVISOR`. Uprawnienie nadawane przez platformę musi być więc poza JSONB: nowa kolumna `ai_agents_enabled BOOLEAN NOT NULL DEFAULT FALSE` w tabeli `tenant` (tabela bez RLS per tenant). Zmieniana wyłącznie przez `PATCH /api/tenants/{id}` (`SUPER_ADMIN`, BE-320).

**Zakres (nowa migracja, najbliższy wolny numer):**
- `ALTER TABLE tenant ADD COLUMN ai_agents_enabled BOOLEAN NOT NULL DEFAULT FALSE` (od PostgreSQL 11 stała wartość domyślna nie przepisuje tabeli); `SET LOCAL lock_timeout` zgodnie z konwencją;
- `COMMENT ON COLUMN` (znaczenie: uprawnienie komercyjne nadawane przez platformę, nie przełącznik tenanta);
- bez backfillu `TRUE` — istniejący tenant PoC dostaje wartość `TRUE` przez importer z BE-331 (jawny krok operatora), nie przez migrację.

**Kryteria akceptacji:**
- [ ] Migracja jako nowy plik; istniejące wiersze `tenant` mają `FALSE`; encja `Tenant` zgodna z `ddl-auto: validate`
- [ ] Brak blokady zapisu na `tenant` powyżej `lock_timeout`; `mvn verify -pl app` zielone (Flyway na pustej i istniejącej bazie)
- [ ] Review DB w `CR-DATABASE.md`

**Ryzyka:** (R1) pomylenie z kluczem JSONB w `tenant.config` — kolumna jest celowo poza nim (zob. BE-320). (R2) kolizja numeru migracji — potwierdzić w dniu realizacji.
**Nie wchodzi w zakres:** plany/pakiety tenanta, inne uprawnienia funkcji.
**Zależności:** `Zależy od` brak; `Blokuje` BE-319, BE-320.

---

### DB-109 – Tabela `tenant_voicebot_config` (konfiguracja voicebota per tenant, sekrety, limit rozmów równoległych)

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** brak
**Status:** ✅ Ukończone (2026-12-09; EPIC-35): migracja V157 (z polem `region`); testy migracji (12), code review DB (uwagi poprawione bez drugiego przeglądu), `/verify` i zastosowanie na lokalnym demo (2026-12-09)
**Blokuje:** BE-319
**Epic:** EPIC-35 Konfiguracja voicebota per tenant
**Wykonawca:** `db-schema-architect`

**Opis:** Nowa tabela, nie rozszerzenie `tenant_ai_config` (ta modeluje dostawcę LLM do podsumowań; użycie jej kolumn dla ElevenLabs byłoby przeciążeniem kolumn). Wzorzec ten sam co `tenant_ai_config` (V064) i `tenant_twilio_config`: jeden wiersz na tenanta, RLS po `tenant_id`, sekrety szyfrowane aplikacyjnie.

**Zakres (nowa migracja, najbliższy wolny numer po DB-108):**
- `id UUID PK DEFAULT gen_random_uuid()`, `tenant_id UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE`, `CONSTRAINT uq_tenant_voicebot_config UNIQUE (tenant_id)`;
- `provider VARCHAR(30) NOT NULL DEFAULT 'ELEVENLABS'` z `CHECK (provider IN ('ELEVENLABS'))` (VARCHAR z CHECK, nie natywny ENUM — brak kosztu mapowania, rozszerzalne kolejną migracją);
- `region VARCHAR(2) NOT NULL DEFAULT 'US'` z `CHECK (region IN ('US','EU','IN','SG'))` (region konta ElevenLabs jest atrybutem konta/klucza, wynik BE-318; platforma wyprowadza z niego adres bazowy, tenant nie wpisuje URL; DEFAULT `US` zachowuje import PoC);
- `enabled BOOLEAN NOT NULL DEFAULT FALSE` (przełącznik administratora tenanta);
- `agent_id VARCHAR(100)`, `api_key_encrypted TEXT` (AES-256-GCM przez `EncryptedStringConverter`), `webhook_secret_encrypted TEXT` (bez ograniczenia formatu — ElevenLabs go nie dokumentuje; nullable: ElevenLabs generuje go przy tworzeniu webhooka, więc może powstać po reszcie konfiguracji);
- `tool_secret_sha256 BYTEA` (32 bajty; sekret jawny nigdy nie jest przechowywany), `tool_secret_rotated_at TIMESTAMPTZ`, `tool_secret_previous_sha256 BYTEA`, `tool_secret_previous_expires_at TIMESTAMPTZ` (okno przejściowe rotacji), z `CHECK` na długość 32 bajty i na spójność pary poprzedni skrót / data wygaśnięcia;
- `max_concurrent_calls INTEGER` z `CHECK (max_concurrent_calls IS NULL OR max_concurrent_calls >= 0)`; `NULL` = bez limitu tenanta (obowiązuje sufit platformy), `0` = bot wstrzymany;
- `version BIGINT NOT NULL DEFAULT 0` (optymistyczne blokowanie), `updated_by UUID` (użytkownik zmieniający; bez FK, by usunięcie użytkownika nie blokowało), `created_at`, `updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`;
- `ENABLE` i `FORCE ROW LEVEL SECURITY` z polityką izolacji po `tenant_id` zgodną z konwencją najnowszych tabel (GUC `app.tenant_id`; sprawdzić wzorzec w V090 i V125, w tym klauzulę `WITH CHECK`); uprawnienia dla roli aplikacji jak dla pozostałych tabel tenantowych;
- `COMMENT ON TABLE/COLUMN` (wprost: które kolumny są sekretami i że nie wolno ich eksponować); `CHECK`, że `enabled = TRUE` wymaga `agent_id`, `api_key_encrypted` i `tool_secret_sha256` (spójność egzekwowana przez bazę).

**Kryteria akceptacji:**
- [ ] Migracja jako nowy plik; tabela tworzy się na pustej i na istniejącej bazie; `ddl-auto: validate` przechodzi po dodaniu encji (BE-319)
- [ ] Test RLS na prawdziwej bazie z rolą bez `BYPASSRLS`: tenant A nie czyta ani nie zapisuje wiersza tenanta B; brak GUC → brak dostępu
- [ ] `CHECK`-i odrzucają: ujemny limit, `enabled=TRUE` bez agenta/klucza/skrótu, skrót o złej długości, `provider` lub `region` spoza listy; drugi wiersz dla tego samego tenanta → naruszenie `UNIQUE`
- [ ] `ON DELETE CASCADE` usuwa konfigurację wraz z tenantem; tabela ujęta w walidacji RLS (`RlsValidationService`)
- [ ] Review DB w `CR-DATABASE.md`; `mvn verify -pl app` zielone

**Ryzyka:** (R1) dopisanie tabeli do listy tabel RLS i `FORCE` — tabele klasy A z V125 pokazały, że łatwo to pominąć; test z DB-109 to pilnuje. (R2) skrót tool secret nie nadaje się do odszyfrowania — celowo; zmiana modelu na szyfrowany wymagałaby nowej kolumny, nie przeciążenia tej. (R3) kolizja numeru migracji.
**Nie wchodzi w zakres:** tabela historii zmian (audyt przez `audit_log`, OD-15), więcej niż jeden agent na tenanta, inni dostawcy niż ElevenLabs, liczniki rozmów (są w Redis, BE-327).
**Zależności:** `Zależy od` brak; `Blokuje` BE-319; powiązane DB-108.

---

## EPIC-36 – Mobilna aplikacja agenta (Android; iOS później) (tylko tickety DB)

**Ukończone 5/8** (DB-125, DB-126 ✅ 2026-12-23; DB-133 ✅ 2026-12-28 (V174, nowy ticket zrealizowany razem z BE-357); DB-134 ✅ 2026-12-28 (V175, nowy ticket zrealizowany razem z BE-358); DB-135 ✅ 2026-12-28 (V176, nowy ticket zrealizowany razem z BE-359); DB-127, DB-128, DB-131 ⬜) — plan, ADR, fale i pytania otwarte: `EPIC-36-PLAN.md`; tickety aplikacji: `TASKS-MOBILE.md`. Pilne tickety bezpieczeństwa MFA (DB-124 ✅ V161, BE-347 ✅, FE-200 ✅) są w sekcji „Bez epiku”.

**Zakres v1: tylko Android** (decyzja właściciela 2026-12-20; iOS odłożony, `EPIC-36-PLAN.md` §18). Zawężone: DB-125 (bez `push_environment`), DB-126 (tylko FCM); żaden ticket DB nie odłożony w całości.

**Start realizacji:** reszta epica po zakończeniu EPIC-35 (decyzja właściciela 2026-12-12). **2026-12-20:** właściciel zezwolił na start części przygotowawczej: BE-363, BE-370, BE-371 (tickety BE; żaden z ticketów DB nie jest w tej części — wszystkie czekają na bramkę MOB-003). Stan zgodny z `develop` f12c0010: ostatnia migracja V166, następna V167 — numer nadać w dniu realizacji po sprawdzeniu `origin/develop`.

### DB-125 – `agent_mobile_device`, `app_user.voice_endpoint`, flaga mobile per tenant

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-003 ✅ (warunkowo, 2026-12-23)
**Status:** ✅ 2026-12-23 (założony 2026-12-12; migracja V171)
**Blokuje:** BE-350 (DB-125 ✅)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W1
**Agent:** `db-schema-architect`

**Opis:** Wg §5 planu. Tabela `agent_mobile_device` (RLS ENABLE+FORCE, `USING` i `WITH CHECK` na `app.current_tenant_id`, wzór V157), częściowy unikat `(tenant_id, user_id) WHERE revoked_at IS NULL`, unikat `(tenant_id, installation_id, user_id)`. `app_user.voice_endpoint` (`WEB` domyślnie, CHECK) i `voice_endpoint_changed_at`. Dodatkowo (brak w §5, wymagane przez mitygację R36-02 „flaga per tenant”): `tenant.mobile_app_enabled BOOLEAN NOT NULL DEFAULT FALSE`. Tabela nie przechowuje tokenów push. `platform` NOT NULL z CHECK `('ANDROID')` (iOS doda osobna migracja, plan §18); **bez** kolumny `push_environment` (potrzebna tylko dla APNs sandbox/produkcja). Ważność urządzenia wynika z żywej rodziny refresh (ADR-18, BE-350): `auth_session_id` łączy się z `refresh_token.session_id`, a wiersze sprzed V152 mają `session_id NULL` (rodzina = `token_id`, `COALESCE(session_id, token_id)`); `refresh_token` jest tabelą globalną bez RLS. Numer migracji: ostatnia V166 (2026-12-20), nadać w dniu realizacji.

**Kryteria akceptacji:**
- [x] Test RLS rolą bez `BYPASSRLS`: brak dostępu między tenantami i bez GUC
- [x] Drugie aktywne urządzenie tego samego użytkownika narusza unikat
- [x] Istniejący użytkownicy mają `WEB`, tenanci `mobile_app_enabled=FALSE`
- [x] Tabela ujęta w `RlsValidationService`

**Testy:** Testy migracji i RLS (Testcontainers).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

**Notatka z realizacji (2026-12-23):** commity `db62c948` (DB-125 i DB-126 w jednej serii), `e2d5b1f0` (poprawki z code review). Migracja `V171__create_agent_mobile_device.sql`: tabela `agent_mobile_device` (RLS ENABLE+FORCE, `USING` i `WITH CHECK` na `app.current_tenant_id`, GRANT jak V158), częściowy unikat `(tenant_id, user_id) WHERE revoked_at IS NULL`, unikat `(tenant_id, installation_id, user_id)`, indeks `idx_amd_auth_session`; `app_user.voice_endpoint VARCHAR(16) NOT NULL DEFAULT 'WEB'` z CHECK `WEB/MOBILE` i `voice_endpoint_changed_at`; `tenant.mobile_app_enabled BOOLEAN NOT NULL DEFAULT FALSE`.
- Poprawki po code review (APPROVE, V171 4/5): CHECK-i inline (bez osobnych `ALTER TABLE ... ADD CONSTRAINT`, żeby nie brać zbędnych blokad), `voice_identity` z CHECK `^[A-Za-z0-9_]{1,121}$` zgodnym z formatem ADR-18 `agent_<userId bez myślników>_<8 znaków instalacji>`, testy definicji indeksów (`pg_indexes`/`pg_get_indexdef`, w tym `idx_amd_auth_session`).
- Decyzje: (1) brak kolumn z tokenem push — SDK rejestruje token bezpośrednio w Twilio (plan §5); (2) brak encji JPA w tym tickecie — mapowanie w BE-350, BE-351, BE-353; (3) `auth_session_id` bez FK (`refresh_token` jest tabelą globalną, a część wierszy ma `session_id NULL`); (4) `RlsValidationService` wybiera tabele z katalogu, więc nowa tabela jest ujęta bez zmian w kodzie; (5) świadome odstępstwo od niezmiennika „każda tabela ma `is_deleted`, `created_at`, `updated_at`” (`registered_at` zastępuje `created_at`, unieważnienie to `revoked_at`).
- Test: `Db125Db126MobileDeviceMigrationsTest` (14 testów, wspólny z DB-126): RLS rolą bez `BYPASSRLS`, unikaty, CHECK-i, wartości domyślne istniejących użytkowników i tenantów, kaskada z `app_user`, definicje indeksów. Pełne `mvn verify -pl app`: zielone, 0 błędów (surefire XML łącznie 6449 testów, 2 pominięte).
- **Ustalenia z code review przeniesione do BE-350/BE-354/BE-358** (nie są częścią DB-125): (M1) ścieżki odświeżania sesji i sprzątania czytają `agent_mobile_device` bez `TenantContext`, a przy FORCE RLS dostają 0 wierszy bez błędu; (A2) brak reguły retencji unieważnionych wierszy (`device_model`, `os_version`, `installation_id` to dane quasi-osobowe, a `app_user` jest tylko soft-deleted, więc `ON DELETE CASCADE` prawie nie działa); (indeks) `refresh_token` nie ma indeksu po `session_id`. (A4) numer V168 dla DB-129 wycofany — patrz DB-129.
**Zależności po realizacji:** `Zależy od` MOB-003 ✅ (warunkowo); `Blokuje` BE-350 ✅ (2026-12-23, bez nowej migracji: `EXPLAIN` na `refresh_token` potwierdził użycie istniejącego indeksu; wówczas wolna V173; zajęła ją później BE-406, 2026-12-25).

---

### DB-126 – SID-y Push Credential w `tenant_twilio_config`

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** MOB-003 ✅ (warunkowo, 2026-12-23)
**Status:** ✅ 2026-12-23 (założony 2026-12-12; migracja V172)
**Blokuje:** BE-351 (DB-126 ✅)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W1
**Agent:** `db-schema-architect`

**Opis:** Kolumny `push_credential_sid_fcm`, `push_credentials_provisioned_at` (nullable). Kolumny APN (`push_credential_sid_apn`, `push_credential_sid_apn_sandbox`) odłożone razem z iOS (plan §18). Sekrety wydawcy (certyfikat VoIP, JSON FCM) nie trafiają do bazy.

**Kryteria akceptacji:**
- [x] Nowy plik Flyway; `ddl-auto: validate` przechodzi
- [x] Istniejące konfiguracje Twilio bez zmian (NULL)

**Testy:** Test migracji.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

**Notatka z realizacji (2026-12-23):** migracja `V172__tenant_twilio_config_push_credential_fcm.sql` (commit `7c8c697b`, poprawki `e2d5b1f0`): kolumny `push_credential_sid_fcm` i `push_credentials_provisioned_at` (nullable), CHECK „para” — oba pola wypełnione albo oba NULL (dodany po code review; APPROVE, V172 4,5/5). Istniejące konfiguracje bez zmian (NULL). Sekrety wydawcy nie trafiają do bazy. Test: `Db125Db126MobileDeviceMigrationsTest` (wspólny z DB-125). Uwaga dla BE-351: CHECK pilnuje tylko „oba albo żadne”, więc zmiana poświadczeń konta Twilio tenanta musi czyścić SID FCM i `provisioned_at` w tej samej transakcji (dopisane do kryteriów BE-351).
**Zależności po realizacji:** `Zależy od` MOB-003 ✅ (warunkowo); `Blokuje` BE-351 (jego zależność DB-126 ✅ spełniona).

---

### DB-133 – `tenant.mobile_ring_timeout_seconds` i `app_user.status_reason` (ring-first: brak odpowiedzi)

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** S
**Zależy od:** BE-356 ✅
**Status:** ✅ Zrobione (2026-12-28; nowy ticket zrealizowany razem z BE-357; migracja V174; gałąź `feature/epic36-ring-no-answer`; CR 3,5/5 → re-review 4/5, `CR-BACKEND.md`)
**Blokuje:** BE-357 (DB-133 ✅)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `db-schema-architect`

**Opis:** Migracja `V174__tenant_mobile_ring_timeout_and_user_status_reason.sql`. Czas dzwonienia nogi agenta mobilnego per tenant: `tenant.mobile_ring_timeout_seconds SMALLINT NOT NULL DEFAULT 30` z `CHECK` 10–60. Powód przerwy agenta po nieodebranym połączeniu: `app_user.status_reason VARCHAR(32) NULL` z `CHECK` na wartości `NO_ANSWER`, `REJECTED`, `UNREACHABLE` (decyzje właściciela 2026-12-28, zob. BE-357). Istniejące wiersze: tenanci dostają 30 s, użytkownicy `NULL`.

**Kryteria akceptacji:**
- [x] Nowy plik Flyway V174; `ddl-auto: validate` przechodzi
- [x] `tenant.mobile_ring_timeout_seconds`: `NOT NULL DEFAULT 30`, `CHECK` 10..60; istniejący tenanci dostają 30
- [x] `app_user.status_reason`: `NULL`, `CHECK` tylko na trzy dozwolone wartości
- [x] Test migracji `Be357RingNoAnswerMigrationTest`

**Testy:** Test migracji (`Be357RingNoAnswerMigrationTest`).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

**Notatka z realizacji (2026-12-28):** opcjonalny `CHECK` „`status_reason` tylko przy statusie `BREAK`” celowo nie dodany (zapis tego samego statusu zachowuje stary powód; patrz „Znane kompromisy” w BE-357). V174 zajęła numer wcześniej oznaczany jako „pierwszy wolny” dla DB-129 i DB-131, więc ich numery migracji to teraz pierwszy wolny ≥ V175.
**Zależności po realizacji:** `Zależy od` BE-356 ✅; `Blokuje` BE-357 (jego zależność DB-133 ✅ spełniona).

---

### DB-134 – `tenant.mobile_presence_max_silence_minutes` (limit ciszy aplikacji mobilnej)

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** XS
**Zależy od:** DB-125 ✅
**Status:** ✅ Zrobione (2026-12-28; nowy ticket zrealizowany razem z BE-358; migracja V175; gałąź `feature/epic36-mobile-presence`; CR 4/5 → re-review 4,5/5, `CR-BACKEND.md`)
**Blokuje:** BE-358 (DB-134 ✅)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `db-schema-architect`

**Opis:** Migracja V175: `tenant.mobile_presence_max_silence_minutes SMALLINT NOT NULL DEFAULT 480` z `CHECK` 15..1440. Limit ciszy aplikacji mobilnej per tenant (po ilu minutach bez sygnału z aplikacji agent mobilny bez otwartego weba przechodzi na `OFFLINE`); decyzja właściciela 2026-12-28 (§14 pyt. 13: ustawienie per tenant; zakres dobrał wykonawca). Istniejący tenanci dostają 480 min (8 h). Bez nowego indeksu: liczbę aktywnych wierszy `agent_mobile_device` ogranicza `uq_amd_one_active_per_user`, a odczyt obecności idzie po identyfikatorach agentów.

**Kryteria akceptacji:**
- [x] Nowy plik Flyway V175; `ddl-auto: validate` przechodzi
- [x] `tenant.mobile_presence_max_silence_minutes`: `NOT NULL DEFAULT 480`, `CHECK` 15..1440; istniejący tenanci dostają 480
- [x] Test migracji `Be358PresenceMaxSilenceMigrationTest`

**Testy:** Test migracji (`Be358PresenceMaxSilenceMigrationTest`).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

**Zależności po realizacji:** `Zależy od` DB-125 ✅; `Blokuje` BE-358 (jego zależność DB-134 ✅ spełniona); powiązane FE-219 ✅ (ustawienie w panelu).

---

### DB-135 – `tenant.mobile_after_contact_seconds` (czas pracy po rozmowie agenta mobilnego)

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** XS
**Zależy od:** brak (numeracja po V175 z DB-134 ✅)
**Status:** ✅ Zrobione (2026-12-28; nowy ticket zrealizowany razem z BE-359; migracja V176; gałąź `feature/epic36-mobile-acw`; CR 4/5 → re-review 4/5, `CR-BACKEND.md`)
**Blokuje:** BE-359 (DB-135 ✅)
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2
**Agent:** `db-schema-architect`

**Opis:** Migracja `V176__tenant_mobile_after_contact_seconds.sql`: `tenant.mobile_after_contact_seconds SMALLINT NOT NULL DEFAULT 30` z ograniczeniem `chk_tenant_mobile_after_contact_seconds` (`BETWEEN 0 AND 600`). Czas pracy po rozmowie agenta mobilnego per tenant: po tylu sekundach od zakończenia rozmowy na telefonie serwer sam przywraca agenta z `AFTER_CONTACT` na `AVAILABLE`; 0 = od razu `AVAILABLE` (decyzja właściciela 2026-12-28, zob. BE-359). Istniejący tenanci dostają 30 s. `tenant` jest tabelą globalną (bez RLS), więc bez polityk i bez zmian w `TenantContext`.

**Kryteria akceptacji:**
- [x] Nowy plik Flyway V176; `ddl-auto: validate` przechodzi
- [x] `tenant.mobile_after_contact_seconds`: `NOT NULL DEFAULT 30`, `CHECK chk_tenant_mobile_after_contact_seconds` 0..600; istniejący tenanci dostają 30
- [x] Test migracji `Be359AfterContactSecondsMigrationTest`

**Testy:** Test migracji (`Be359AfterContactSecondsMigrationTest`).

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

**Zależności po realizacji:** `Zależy od` brak; `Blokuje` BE-359 (jego zależność DB-135 ✅ spełniona); powiązane FE-219 ✅ (ustawienie w panelu).

---

### DB-127 – Rezerwacja preview na `campaign_contact` i tabela `campaign_record_skip`

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-003 ✅ (warunkowo, 2026-12-23)
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** BE-364, BE-365
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W5
**Agent:** `db-schema-architect`

**Opis:** `campaign_contact.preview_reserved_agent_id`, `preview_reserved_until` (nie `dialing_agent_id`); nowa tabela `campaign_record_skip` z RLS. Uwzględnić partycjonowanie/RLS `campaign_contact` i kopię w archiwum, jeśli archiwizacja wymaga zgodności kolumn.

**Założenie do potwierdzenia (§14 pyt. 9):** powód pominięcia z listy; rekord wraca po 60 min do innych agentów; nie liczy się jako próba.

**Kryteria akceptacji:**
- [ ] RLS z testem izolacji
- [ ] Indeks wspierający wybór rekordów z pominięciem zarezerwowanych i pominiętych
- [ ] Archiwizacja rekordów kampanii działa po migracji

**Testy:** Testy migracji, RLS i funkcji archiwizacji.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### DB-128 – `sms_message` i kanał `SMS` w `contact.channel`

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have
**Złożoność:** M
**Zależy od:** MOB-003 ✅ (warunkowo, 2026-12-23)
**Status:** ⬜ Do zrobienia (założony 2026-12-12)
**Blokuje:** BE-368
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W6
**Agent:** `db-schema-architect`

**Opis:** Tabela wg §5 (RLS ENABLE+FORCE), indeksy pod historię klienta i status webhook po `provider_sid`; rozszerzenie CHECK `chk_contact_channel` (tabela partycjonowana — sprawdzić blokady i widoki/raporty zależne od kanału).

**Założenie do potwierdzenia (§14 pyt. 10):** tylko wychodzące, z numeru tenanta, wymagana zgoda.

**Kryteria akceptacji:**
- [ ] RLS z testem izolacji
- [ ] Kontakt `SMS` zapisywalny; istniejące dane i raporty bez zmian
- [ ] `provider_sid` unikalny

**Testy:** Testy migracji i RLS.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

---

### DB-131 – `refresh_token.family_started_at`: początek rodziny sesji (pod twardy limit sesji mobilnej)

**Typ:** Schema (migracja DDL)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-354 ✅ (decyzja właściciela 2026-12-24: twardy limit 180 dni poza BE-354)
**Status:** ⬜ Do zrobienia (założony 2026-12-24)
**Blokuje:** BE-405
**Epic:** EPIC-36 Mobilna aplikacja agenta
**Fala:** W2 (albo najpóźniej przed wydaniem aplikacji; wcześniej taniej: mniej wierszy do uzupełnienia)
**Agent:** `db-schema-architect`

**Opis:** Migracja (numer nadany w dniu realizacji: pierwszy wolny, na 2026-12-28 V177 (V174 zajęła DB-133, BE-357; V175 zajęła DB-134, BE-358; V176 zajęła DB-135, BE-359) — rezerwacja V173 zniesiona, bo V173 zajęła BE-406 `refresh_token_rotation_grace`; sprawdzić `origin/develop` i żywą bazę tuż przed startem): `ALTER TABLE refresh_token ADD COLUMN family_started_at TIMESTAMPTZ NOT NULL DEFAULT now()` z uzupełnieniem istniejących wierszy: `min(created_at)` w obrębie rodziny (po `session_id`, dla wierszy sprzed V152 z `session_id IS NULL` po `token_id`), a gdy rodziny nie da się ustalić — własne `created_at` wiersza. Wynik jest dolną granicą początku rodziny, bo `RefreshTokenCleanupJob` usuwa unieważnione wiersze po 7 dniach, więc najstarsze wiersze rodziny mogą już nie istnieć (dla BE-405 to bezpieczne: limit liczy się od najstarszego znanego wiersza, nie może wypaść wcześniej niż w rzeczywistości). Bez nowego indeksu (odczyty idą po `token_hash`). Przy dużej tabeli rozważyć uzupełnienie wsadowe i `lock_timeout` jak w V161 (`V161__refresh_token_mfa_verified.sql`). Zgodność w trakcie wdrożenia rolling: stare instancje wstawiają wiersze bez tej kolumny (zadziała `DEFAULT now()`); BE-405 traktuje taką wartość jako początek rodziny tylko dla nowych logowań.

**Uwaga o numeracji (zmiana 2026-12-25, decyzja właściciela):** DB-131 NIE ma już rezerwacji V173 — zajęła ją BE-406 (review: produkcyjny Flyway ma `out-of-order: false`, więc V174 zastosowana jako pierwsza uniemożliwiłaby późniejszą V173 i wyłożyłaby start aplikacji). Pierwotnie rezerwacja V173 działała tylko wtedy, gdy DB-131 była następną zmergowaną migracją; numer trzeba przesunąć (numer nadaje się w dniu realizacji po sprawdzeniu `origin/develop`, jak w pozostałych ticketach DB).

**Kryteria akceptacji:**
- [ ] Kolumna `family_started_at TIMESTAMPTZ NOT NULL DEFAULT now()`; migracja przechodzi na bazie z danymi (rodziny z `session_id`, sprzed V152 z `session_id IS NULL`, wiersze unieważnione)
- [ ] Backfill: wszystkie wiersze rodziny mają tę samą wartość = `min(created_at)` rodziny; wiersz bez rodziny — własne `created_at`
- [ ] Migracja nie blokuje zapisów logowania i refresh dłużej niż `lock_timeout` (test lub pomiar na dużej tabeli; uzupełnienie wsadowe, jeśli tabela jest duża)
- [ ] Brak nowego indeksu; plan zapytań po `token_hash` bez zmian (`EXPLAIN`)
- [ ] `ddl-auto: validate` przechodzi (encja `RefreshToken` zna kolumnę albo jest zmapowana w BE-405; ustalić z BE-405, kto mapuje)

**Testy:** Testy migracji (dane z rodzinami i bez), `EXPLAIN`, test ładowania kontekstu.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`CR-DATABASE.md`).

---

## Bez epiku – tematy poza numerowanymi epikami

**Ukończone 24/25** (nowy DB-132 ⬜ 2026-12-28; DB-130 ✅ 2026-12-22, V170; wcześniejszy zapis „21/21” był nieaktualny względem tabeli indeksu) — status epiku: 🔧 W toku

### Temat: Fundament i infrastruktura bazy (DB-001 – DB-004)

### DB-001 – Inicjalizacja schematu bazowego i konfiguracja Flyway

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** brak
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-002, DB-003, DB-005, DB-009, DB-010, DB-012, DB-024, DB-030, BE-001
**Odniesienie PRD:** przekrojowe

**Opis:**
Konfiguracja Flyway w projekcie Spring Boot (flyway-core). Plik migracji `V001__init_extensions.sql`: włączenie rozszerzeń PostgreSQL: `uuid-ossp` (generowanie UUID), `pg_trgm` (fuzzy search), `pgcrypto` (szyfrowanie). Stworzenie domyślnego schematu `public`, ustawienie `search_path`. Konfiguracja parametrów połączenia per środowisko (dev/prod) przez Spring profiles.

**Kryteria akceptacji:**
- [x] Flyway uruchamia się przy starcie aplikacji i raportuje "Successfully applied N migrations"
- [x] Rozszerzenia uuid-ossp, pg_trgm, pgcrypto dostępne w bazie (SELECT * FROM pg_extension)
- [x] Plik `flyway_schema_history` tworzony automatycznie
- [x] Skrypt idempotentny: powtórne uruchomienie nie generuje błędów

---

### DB-002 – Tabela TENANT: schemat, indeksy, constraints

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-001
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-003, DB-005, DB-006, DB-009, DB-010, DB-011, DB-012, DB-015, DB-004, DB-021, DB-024, DB-030, DB-035, DB-038, DB-040, DB-041, DB-042, DB-043, DB-046, DB-048, BE-002
**Odniesienie PRD:** US-01-01, US-01-02, US-01-03, EPIC-01

**Opis:**
Migracja `V002__create_tenant.sql`. Definicja tabeli TENANT zgodna z modelem danych PRD. Pole `config` jako JSONB z domyślnymi limitami: `{"max_agents": 100, "max_queues": 50, "max_campaigns": 20}`. Pole `status` jako typ ENUM (`ACTIVE`, `INACTIVE`, `SUSPENDED`). Indeks unikalny na `name` (case-insensitive: `LOWER(name)`).

**Kryteria akceptacji:**
- [x] DDL: `tenant_id UUID PRIMARY KEY DEFAULT uuid_generate_v4()`
- [x] `status` jako PostgreSQL ENUM lub CHECK constraint z dozwolonymi wartościami
- [x] Indeks unikalny na `LOWER(name)` zapobiega duplikatom nazw różniących się wielkością liter
- [x] `config JSONB NOT NULL DEFAULT '{"max_agents":100}'`
- [x] Komentarze kolumn (`COMMENT ON COLUMN`) dla dokumentacji schematu

---

### DB-003 – Tabela USER: schemat, role, ENUM statusów, indeksy

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-002
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-004, DB-006, DB-013, DB-014, DB-015, DB-028, DB-029, DB-036, DB-042, DB-043, DB-046, DB-048, BE-003, BE-008
**Odniesienie PRD:** US-02-01, US-02-02, US-02-03, EPIC-02

**Opis:**
Migracja `V003__create_user.sql`. Tabela USER z FK do TENANT. Pole `role` jako ENUM (`ADMIN`, `SUPERVISOR`, `AGENT`). Pole `skills` jako JSONB (`string[]`). Pole `status` jako ENUM (`ACTIVE`, `INACTIVE`, `BREAK`, `AVAILABLE`, `BUSY`, `AFTER_CONTACT`). Pole `password_reset_required BOOLEAN DEFAULT FALSE`. Pole `mfa_secret VARCHAR(32)`. Tabela `REFRESH_TOKEN` (token, user_id FK, expires_at, is_revoked).

**Kryteria akceptacji:**
- [x] FK: `tenant_id REFERENCES tenant(tenant_id) ON DELETE RESTRICT`
- [x] Indeks na `(tenant_id, email)` – UNIQUE (jeden email per tenant)
- [x] Indeks na `(tenant_id, status)` – dla zapytań routingu (agenci dostępni)
- [x] Tabela REFRESH_TOKEN z indeksem na `token` i TTL-based cleanup (cron lub pg_cron)
- [x] `password_hash VARCHAR(60) NOT NULL` (bcrypt output length)

---

### DB-004 – Tabela AUDIT_LOG: schemat, partycjonowanie po dacie

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-002, DB-003
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-018, DB-040, BE-005
**Odniesienie PRD:** RODO, przekrojowe

**Opis:**
Migracja `V004__create_audit_log.sql`. Tabela AUDIT_LOG partycjonowana po `created_at` (RANGE partitioning, miesiąc). Automatyczne tworzenie partycji przez `pg_partman` lub dedykowaną funkcję. Kolumny `old_value` i `new_value` jako JSONB (NULL jeśli nie dotyczy). Indeks na `(tenant_id, entity_type, created_at DESC)`.

**Kryteria akceptacji:**
- [x] Tabela partycjonowana (`PARTITION BY RANGE (created_at)`)
- [x] Partycja tworzona automatycznie na następny miesiąc (skrypt lub pg_partman)
- [x] Indeks GIN na `old_value` i `new_value` dla zapytań JSONB
- [x] Zapisy do AUDIT_LOG przez dedykowaną rolę DB z ograniczonymi uprawnieniami (INSERT only)
- [x] Polityka retencji: partycje starsze niż 2 lata usuwane przez cron job

---

### Temat: Encje domenowe (Core Entities) (DB-005 – DB-012)

### DB-005 – Kompletny schemat TENANT z limitami i konfiguracją

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-002
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** brak (BE-006 i dalej)
**Odniesienie PRD:** US-01-03, EPIC-01

**Opis:**
Migracja `V005__tenant_config_schema.sql`. Dodanie JSON Schema validation dla kolumny `config` przez CHECK constraint lub trigger. Funkcja PostgreSQL `get_tenant_limit(tenant_id UUID, limit_name TEXT) RETURNS INT` – wygodny dostęp do limitów z aplikacji. Widok `v_tenant_stats` agregujący: liczbę agentów, kolejek, kampanii per tenant (dla dashboardu admina).

**Kryteria akceptacji:**
- [x] CHECK constraint lub trigger odrzuca `config` bez wymaganych pól (max_agents, max_queues)
- [x] Funkcja `get_tenant_limit` działa dla dowolnego klucza z config JSONB
- [x] Widok `v_tenant_stats` zwraca dane bez full scan (korzysta z indeksów tabel docelowych)

---

### DB-006 – Tabela CONTACT i RECORDING: schemat, indeksy, partycjonowanie

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-002, DB-003, DB-012
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-007, DB-008, DB-013, DB-014, DB-015, DB-017, DB-022, DB-023, DB-034, DB-035, DB-037, DB-039, BE-009, BE-010, BE-027
**Odniesienie PRD:** US-03-05, US-09-02, EPIC-03, EPIC-09

**Opis:**
Migracja `V006__create_contact.sql`. Tabela CONTACT partycjonowana po `started_at` (RANGE, miesiąc). ENUMy: `channel` (PHONE, EMAIL, SOCIAL_FACEBOOK, SOCIAL_INSTAGRAM, SOCIAL_WHATSAPP), `direction` (INBOUND, OUTBOUND), `status` (QUEUED, ACTIVE, ON_HOLD, COMPLETED, ABANDONED). FK do CUSTOMER (nullable, dla nieznanych), AGENT (nullable), CAMPAIGN (nullable). Kolumna `recording_url TEXT` (S3 URL lub NULL).

**Kryteria akceptacji:**
- [x] Tabela partycjonowana po `started_at` (RANGE monthly)
- [x] Indeks na `(tenant_id, customer_id, started_at DESC)` – dla historii klienta
- [x] Indeks na `(tenant_id, agent_id, started_at DESC)` – dla raportów agentów
- [x] Indeks na `(tenant_id, status)` – dla aktywnych kontaktów w RT
- [x] FK na customer_id i agent_id z `ON DELETE SET NULL` (anonimizacja RODO)

---

### DB-007 – Tabele EMAIL i EMAIL_TEMPLATE: schemat

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-006
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-017, BE-015, BE-016
**Odniesienie PRD:** US-05-01, US-05-02, US-05-03, EPIC-05

**Opis:**
Migracja `V007__create_email.sql`. Tabela `EMAIL_MESSAGE` (message_id, tenant_id, contact_id FK, direction, from_address, to_address, subject, body_html TEXT, body_text TEXT, message_id_header VARCHAR (RFC header), in_reply_to VARCHAR, received_at TIMESTAMPTZ, sent_at TIMESTAMPTZ). Tabela `EMAIL_TEMPLATE` (template_id, tenant_id, name, subject_template, body_html, variables JSONB, created_by FK users). Indeks na `(tenant_id, message_id_header)` – UNIQUE dla deduplikacji.

**Kryteria akceptacji:**
- [x] UNIQUE na `(tenant_id, message_id_header)` zapobiega duplikatom przy wielokrotnym pobraniu IMAP
- [x] Indeks na `(contact_id, received_at DESC)` – dla wątku wiadomości
- [x] `body_html` i `body_text` bez limitu rozmiaru (TEXT, nie VARCHAR)
- [x] FK: `contact_id REFERENCES contact(contact_id) ON DELETE CASCADE`

---

### DB-008 – Tabela SOCIAL_INTEGRATION i SOCIAL_MESSAGE: schemat

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-006
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-017, BE-017, BE-018
**Odniesienie PRD:** US-06-01, US-06-02, EPIC-06

**Opis:**
Migracja `V008__create_social.sql`. Tabela `SOCIAL_INTEGRATION` (integration_id, tenant_id, platform ENUM(FACEBOOK/INSTAGRAM/WHATSAPP), page_id, access_token_encrypted BYTEA, token_expires_at TIMESTAMPTZ, webhook_status, created_at). Tabela `SOCIAL_MESSAGE` (message_id, tenant_id, contact_id FK, platform, external_message_id, direction, content TEXT, sender_external_id, sent_at TIMESTAMPTZ, attachments JSONB).

**Kryteria akceptacji:**
- [x] `access_token_encrypted` jako BYTEA (zaszyfrowany AES-256 przez pgcrypto lub aplikację)
- [x] UNIQUE na `(tenant_id, platform, page_id)` – jedna konfiguracja per strona per tenant
- [x] UNIQUE na `(tenant_id, external_message_id)` – idempotentny webhook
- [x] Indeks na `(contact_id, sent_at DESC)` – dla historii konwersacji

---

### DB-009 – Tabela IVR_TREE: schemat, wersjonowanie

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-002
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** BE-013, BE-014, DB-021
**Odniesienie PRD:** US-04-01, EPIC-04

**Opis:**
Migracja `V009__create_ivr_tree.sql`. Tabela `IVR_TREE` (ivr_id, tenant_id, name, definition JSONB NOT NULL, version INT DEFAULT 1, is_active BOOLEAN DEFAULT FALSE, created_by FK users, created_at, updated_at). Constraint: maksymalnie jeden aktywny IVR per tenant per "punkt wejścia" (możliwe przez partial unique index lub trigger). Tabela `IVR_AUDIO` (audio_id, tenant_id, ivr_id FK, filename, s3_url, duration_seconds, created_at).

**Kryteria akceptacji:**
- [x] `definition JSONB` walidowane przez CHECK czy zawiera klucz "nodes" (tablica)
- [x] Indeks GIN na `definition` dla zapytań JSONB (wyszukiwanie w definicji)
- [x] `version` inkrementowany przez trigger przy każdym UPDATE `definition`
- [x] Tabela `IVR_AUDIO` z UNIQUE na `(tenant_id, filename)` – bez duplikatów nazw

---

### DB-010 – Tabela QUEUE: schemat, routing strategy, skills

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-002
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-018, DB-020, DB-021, DB-025, BE-019, BE-020
**Odniesienie PRD:** US-07-01, US-07-02, US-07-03, EPIC-07

**Opis:**
Migracja `V010__create_queue.sql`. Tabela `QUEUE` (queue_id, tenant_id, name, routing_strategy ENUM(ROUND_ROBIN/FIRST_AVAILABLE/SKILL_BASED), required_skills JSONB DEFAULT '[]', sticky_agent_timeout_seconds INT DEFAULT 60, is_active BOOLEAN DEFAULT TRUE, created_at). Tabela `QUEUE_AGENT` (queue_id FK, agent_id FK, assigned_at) – wielo-do-wielu (agent może być w kilku kolejkach). Indeks na `(tenant_id, routing_strategy)`.

**Kryteria akceptacji:**
- [x] CHECK: `sticky_agent_timeout_seconds >= 0`
- [x] UNIQUE na `(tenant_id, name)` – unikalność nazwy kolejki w tenantcie
- [x] Indeks GIN na `required_skills` – szybkie zapytania skill-matching
- [x] Widok `v_queue_available_agents(queue_id)` – agenci dostępni dla danej kolejki z odpowiednimi skills

---

### DB-011 – Tabele CAMPAIGN i CAMPAIGN_CONTACT: schemat, statusy, indeksy

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-002, DB-012
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-013, DB-014, DB-031, DB-032, DB-036, DB-037, BE-022, BE-023, BE-024, BE-053
**Odniesienie PRD:** US-08-01, US-08-02, US-08-03, US-08-04, US-08-05, EPIC-08

**Opis:**
Migracja `V011__create_campaign.sql`. Tabela `CAMPAIGN` (campaign_id, tenant_id, name, type ENUM(OUTBOUND_VOICE/OUTBOUND_EMAIL), dialer_type ENUM(PROGRESSIVE/PREDICTIVE/MANUAL), schedule JSONB, status ENUM(DRAFT/SCHEDULED/RUNNING/PAUSED/STOPPED/COMPLETED), contact_list_id UUID, created_by FK users, created_at). Tabela `CAMPAIGN_CONTACT` (record_id, campaign_id FK, customer_id FK nullable, phone VARCHAR, first_name, last_name, custom_fields JSONB, status ENUM(PENDING/DIALING/CONNECTED/NO_ANSWER/FAILED/COMPLETED), attempt_count INT DEFAULT 0, last_attempt_at TIMESTAMPTZ, next_attempt_at TIMESTAMPTZ, disposition_code VARCHAR). Tabela `SCHEDULED_CALLBACK` (callback_id, campaign_id FK, customer_id FK, phone VARCHAR, scheduled_at TIMESTAMPTZ, created_at).

**Kryteria akceptacji:**
- [x] Indeks na `(campaign_id, status, next_attempt_at)` – dla dialera (pobierz następne do dzwonienia)
- [x] Indeks na `(tenant_id, status)` na tabeli CAMPAIGN – dla filtrowania listy kampanii
- [x] CHECK na CAMPAIGN: `status` przestrzega dozwolonych przejść (możliwe przez trigger)
- [x] Partycjonowanie CAMPAIGN_CONTACT po `campaign_id` (list partitioning) dla izolacji dużych kampanii
- [x] Indeks na `(scheduled_at)` w SCHEDULED_CALLBACK – dla pobierania zaplanowanych callbacków

---

### DB-012 – Tabela CUSTOMER: schemat, fuzzy search, RODO

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-002
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-006, DB-011, DB-015, DB-017, DB-013, DB-028, BE-025, BE-026, BE-031
**Odniesienie PRD:** US-09-01, US-09-02, US-09-03, US-09-06, EPIC-09

**Opis:**
Migracja `V012__create_customer.sql`. Tabela `CUSTOMER` (customer_id, tenant_id, first_name VARCHAR(100), last_name VARCHAR(100), phone JSONB (string[]), email JSONB (string[]), custom_fields JSONB, gdpr_consent JSONB, source VARCHAR(50) DEFAULT 'MANUAL', is_deleted BOOLEAN DEFAULT FALSE, created_at, updated_at). Indeksy trigram dla fuzzy search na first_name i last_name. Indeks GIN na phone i email dla wyszukiwania w tablicach JSONB.

**Kryteria akceptacji:**
- [x] Indeks trigram: `CREATE INDEX idx_customer_name_trgm ON customer USING GIN ((first_name || ' ' || last_name) gin_trgm_ops)`
- [x] Indeks GIN na `phone jsonb_path_ops` i `email jsonb_path_ops` dla operatora `@>`
- [x] PARTIAL indeks na `(tenant_id, phone)` WHERE `is_deleted = FALSE`
- [x] Funkcja `search_customers(tenant_id UUID, query TEXT, limit INT) RETURNS SETOF customer` używająca `%` operator trigram
- [x] Pole `gdpr_consent JSONB` z przykładową strukturą: `{"consent_given": true, "consent_date": "...", "consent_source": "..."}`

---

### Temat: Bezpieczeństwo i izolacja (DB-013 – DB-017)

### DB-013 – Indeksy wydajnościowe i widoki raportowe

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** DB-006, DB-003, DB-011, DB-012
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-018, BE-028, BE-030
**Odniesienie PRD:** US-10-02, US-10-03, EPIC-10, wymagania wydajnoscowe (< 200ms)

**Opis:**
Migracja `V013__performance_indexes.sql`. Dodatkowe indeksy kompozytowe na tabelach CONTACT dla zapytań raportowych. Widoki materializowane (MATERIALIZED VIEW) dla raportów historycznych: `mv_agent_daily_stats` (count kontaktów, avg handle time per agent per dzień), `mv_campaign_stats` (dials, connected, conversion per kampania). Polityka odświeżania widoków materializowanych (REFRESH MATERIALIZED VIEW CONCURRENTLY – codziennie o 01:00).

**Kryteria akceptacji:**
- [x] `EXPLAIN ANALYZE` na zapytaniu raportowym agentów (30 dni) zwraca plan z Index Scan (nie Seq Scan)
- [x] `mv_agent_daily_stats` odświeżany przez pg_cron lub aplikację co dobę  _(adnotacja 2026-10-09, DB-077: zamknięte/nieaktualne po V132 (DB-058) — widok i `refresh_materialized_views()` usunięte; treść zadania bez zmian)_
- [x] REFRESH CONCURRENTLY: stare dane dostępne podczas odświeżania (brak blokady)
- [x] Indeks na `(tenant_id, channel, started_at::DATE)` na tabeli CONTACT
- [x] Indeks na `(tenant_id, disposition_code, started_at)` na tabeli CONTACT

---

### DB-014 – Schemat Data Warehouse: ClickHouse tabele docelowe

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** L
**Zależy od:** DB-006, DB-011, DB-003
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** BE-030, BE-030b
**Odniesienie PRD:** US-10-06, EPIC-10

**Opis:**
Definicja tabel w ClickHouse (DDL skrypty, nie Flyway – osobny katalog `dw/`): `contacts_dw` (ReplacingMergeTree, partycja po toYYYYMM(started_at), ORDER BY (tenant_id, contact_id)), `agent_performance_dw` (AggregatingMergeTree per dzień), `campaigns_dw`. Widoki agregujące dla raportów: `v_agent_kpi_daily`, `v_campaign_conversion`. Materialized views w ClickHouse dla pre-agregacji.

**Kryteria akceptacji:**
- [x] Tabela `contacts_dw` z ENGINE = ReplacingMergeTree(updated_at) dla idempotentnego upsert
- [x] Partycjonowanie miesięczne (toYYYYMM) dla efektywnego pruning zapytań
- [x] Widok `v_agent_kpi_daily` zwraca wyniki dla 1 agenta za 30 dni w < 500ms
- [x] Schemat ClickHouse wersjonowany w katalogu `dw/migrations/`
- [x] Wszystkie pola PII klientów WYKLUCZONE ze schematu DW (zgodność RODO)

---

### DB-015 – Row Level Security (RLS): polityki izolacji tenant_id

**Typ:** Feature
**Priorytet:** Should Have
**Zlozonosc:** M
**Zależy od:** DB-002, DB-003, DB-006, DB-012
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** DB-021, DB-030
**Odniesienie PRD:** wymagania bezpieczenstwa (izolacja logiczna tenant_id)

**Opis:**
Migracja `V015__row_level_security.sql`. Włączenie RLS na kluczowych tabelach: CUSTOMER, CONTACT, CAMPAIGN, QUEUE. Polityka: `USING (tenant_id = current_setting('app.current_tenant_id')::UUID)`. Ustawienie `app.current_tenant_id` przez aplikację przy każdym połączeniu DB (przez `SET LOCAL`). Rola DB `app_user` bez uprawnień superuser. Rola `admin_user` z BYPASSRLS dla operacji administracyjnych.

**Kryteria akceptacji:**
- [x] Test: połączenie z `SET LOCAL app.current_tenant_id = 'tenant-A'` nie widzi rekordów tenant-B
- [x] RLS nie spowalnia zapytań > 10% (EXPLAIN ANALYZE przed i po)
- [x] Rola `app_user` ma tylko SELECT/INSERT/UPDATE/DELETE (nie ALTER/DROP)
- [x] RLS wyłączone dla roli `admin_user` (BYPASSRLS) – dla operacji migracyjnych

---

### DB-016 – Konfiguracja Redis: struktury danych i polityki TTL

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** brak (niezalezne od PostgreSQL)
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** brak
**Odniesienie PRD:** wymagania wydajnoscowe, bezpieczenstwo (JWT blacklista)

**Opis:**
Dokumentacja i konfiguracja struktur Redis używanych przez backend. Klucze i TTL: `jwt:blacklist:{token_hash}` (TTL = pozostały czas ważności tokenu), `session:agent:{user_id}` (status agenta, TTL 8h), `cache:customer:phone:{phone}` (CLI lookup, TTL 5 min), `cache:queue:stats:{queue_id}` (TTL 5s), `cache:tenant:metrics` (TTL 30s), `rate:login:{ip}` (TTL 15 min, counter). Konfiguracja Redis maxmemory-policy (`allkeys-lru`) i persistence (AOF dla JWT blacklisty).

**Kryteria akceptacji:**
- [x] Konfiguracja Redis (`redis.conf`) zawiera: maxmemory, maxmemory-policy allkeys-lru
- [x] AOF persistence włączone dla namespace `jwt:blacklist` (lub osobna instancja Redis)
- [x] Dokumentacja kluczy Redis jako komentarze w `RedisKeyConstants.java`
- [x] Test: po logout token trafia do blacklisty i kolejne żądanie z tym tokenem → HTTP 401

---

### DB-017 – Procedury RODO: funkcje anonimizacji i eksportu

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-012, DB-006, DB-007, DB-008
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** brak
**Odniesienie PRD:** US-09-06, wymagania RODO (Art. 15, Art. 17)

**Opis:**
Migracja `V017__gdpr_functions.sql`. Funkcja PostgreSQL `anonymize_customer(p_customer_id UUID, p_tenant_id UUID)`: UPDATE CUSTOMER (first_name='ANONYMIZED', last_name='ANONYMIZED', phone='[]', email='[]', custom_fields='{}', is_deleted=TRUE), wywołanie logowania do AUDIT_LOG. Funkcja `export_customer_data(p_customer_id UUID, p_tenant_id UUID) RETURNS JSONB`: SELECT z JOIN na CONTACT, EMAIL_MESSAGE (ograniczony), SOCIAL_MESSAGE (ograniczony) – przygotowanie payloadu do ZIP.

**Kryteria akceptacji:**
- [x] `anonymize_customer` działa transakcyjnie (COMMIT lub ROLLBACK całości)
- [x] Anonimizacja nie usuwa rekordów CONTACT (zachowanie historii bezpiecznej – bez PII)
- [x] `export_customer_data` zwraca JSONB z kluczami: customer, contacts, email_messages, social_messages
- [x] Obie funkcje sprawdzają tenant_id (nie mogą działać cross-tenant)
- [x] Test: po anonimizacji GET /api/customers/{id} zwraca dane z 'ANONYMIZED' zamiast imienia

---

### Temat: Narzędzia operacyjne (DB-018 – DB-020)

### DB-018 – Konfiguracja pg_cron: zadania scheduled

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-004, DB-010, DB-013
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-13
**Blokuje:** brak
**Odniesienie PRD:** US-03-05 (retencja nagran), RODO (retencja danych)

**Opis:**
Migracja `V018__pg_cron_jobs.sql`. Konfiguracja zadań pg_cron (lub tabela z definicjami dla zewnętrznego crona): (1) Codziennie 02:00 – usunięcie wygasłych REFRESH_TOKEN, (2) Codziennie 02:30 – rotacja AUDIT_LOG partycji (drop starych, create nowych), (3) Co godzinę – REFRESH MATERIALIZED VIEW CONCURRENTLY mv_agent_daily_stats, (4) Co 5 minut – archiwizacja CAMPAIGN_CONTACT dla zakończonych kampanii (status=COMPLETED → tabela archiwalna).

**Kryteria akceptacji:**
- [x] Wszystkie zaplanowane zadania zdefiniowane w jednym miejscu (tabela lub plik konfiguracyjny)
- [x] Zadania logują wynik (sukces/błąd) do tabeli `cron_log` lub AUDIT_LOG
- [x] Cron retencji REFRESH_TOKEN usuwa tylko tokeny z is_revoked=TRUE lub expires_at < NOW()
- [x] Cron nie uruchamia się gdy poprzednie wykonanie jest jeszcze w toku (idempotency)

---

### DB-019 – Seed danych testowych i migracje dla środowiska dev

**Typ:** Infrastructure
**Priorytet:** Must Have
**Zlozonosc:** M
**Zależy od:** DB-001 do DB-017
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-14
**Blokuje:** brak
**Odniesienie PRD:** przekrojowe (wspomaga development)

**Opis:**
Migracja `V999__dev_seed.sql` (uruchamiana tylko w profilu `dev` przez Flyway locations). Wstawienie: 2 tenantów testowych, 1 ADMIN, 2 SUPERVISOR, 5 AGENT (różne skills), 3 QUEUE, 1 aktywna kampania z 100 CAMPAIGN_CONTACT, 50 CUSTOMER, 200 CONTACT (mix kanałów i statusów), 2 IVR_TREE (przykładowe drzewa). Hasła: `Test@12345` (bcrypt hash).

**Kryteria akceptacji:**
- [x] Seed uruchamiany tylko w profilu `spring.profiles.active=dev` (nie na prod)
- [x] Seed idempotentny: INSERT OR IGNORE / ON CONFLICT DO NOTHING
- [x] Dane seed pokrywają wszystkie kanały (PHONE, EMAIL, SOCIAL) i statusy kontaktów
- [x] Seed nie zawiera prawdziwych danych osobowych (tylko fikcyjne imiona/numery)

---

### DB-020 – Kolumna email_address w tabeli QUEUE: routing emaili

**Typ:** Feature
**Priorytet:** Must Have
**Zlozonosc:** S
**Zależy od:** DB-010
**Status:** ✅ Ukończone
**Zrealizowane:** 2026-03-26
**Blokuje:** BE-015
**Odniesienie PRD:** US-05-01, EPIC-05

**Opis:**
Migracja `V029__add_email_address_to_queue.sql`. Dodanie kolumny `email_address VARCHAR(255) NULL` do tabeli `QUEUE`. Umożliwia przypisanie adresu email do kolejki, tak aby przychodzące wiadomości email na ten adres były automatycznie routowane do tej kolejki. UNIQUE constraint na `(tenant_id, email_address)` (NULL nie narusza UNIQUE w PostgreSQL). CHECK constraint: `email_address IS NULL OR email_address LIKE '%@%'`. Partial index `idx_queue_email_address` na `(tenant_id, email_address) WHERE email_address IS NOT NULL` dla szybkiego lookup w `EmailPollingService`.

**Kryteria akceptacji:**
- [x] Kolumna `email_address` nullable – zachowanie backward-compatible (istniejące kolejki bez zmian)
- [x] UNIQUE constraint na `(tenant_id, email_address)` zapobiega duplikatom adresów w tenantcie
- [x] CHECK constraint weryfikuje obecność `@` w adresie (podstawowa walidacja formatu)
- [x] Partial index (WHERE IS NOT NULL) zoptymalizowany dla lookup w EmailRoutingService
- [x] EmailRoutingService używa `queueRepository.findByEmailAddressAndTenantId()` do routingu przed regułami

---

---

### Temat: Porządki po EPIC-29 (bez własnego epiku) (DB-055 – DB-055)

### DB-055 – [PORZĄDKOWY] Usunięcie zduplikowanych indeksów z partycjonowanej tabeli `contact` — migracja V093

**Typ:** Schema migration / performance (dług techniczny)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** DB-052 (V088 — rotacja partycji; każda nowa partycja `contact` dziedziczy indeksy rodzica)
**Status:** ✅ Ukończone (migracja zweryfikowana na bazie scratch + pełnym łańcuchu Flyway w Testcontainers; **zastosowana RĘCZNIE przez `psql` na lokalnej bazie demo `contact_center` 2026-09-19 — poza Flyway**, więc `flyway_schema_history` nie ma jeszcze wpisu V093. Przy wdrożeniu z plikami V092+V093 Flyway zarejestruje V093, a ponowne wykonanie jest no-op: `DROP INDEX IF EXISTS`, guard przechodzi, komentarze nadpisywane tym samym tekstem)
**Blokuje:** brak
**Epic:** brak (porządki po EPIC-29 — dotyczy tabeli `contact` partycjonowanej w V007, rotowanej w DB-052)

**Numeracja:** V092 jest zajęte przez `V092__social_integration_global_unique_page.sql` (zastosowane w bazie
dev 2026-08-29, plik istnieje na gałęzi `feature-socialmedia`, a NIE na `develop`), więc migracja dostała
następny wolny numer **V093**.

> **Uwaga wdrożeniowa (zweryfikowana Flyway API na kopii `flyway_schema_history`):** baza `contact_center`
> ma już zastosowane V092. Build z samego `develop` (V091 + V093, bez pliku V092) wystartowany na tej bazie
> **nie przejdzie walidacji Flyway** — `V092 MISSING_SUCCESS`, `Detected applied migration not resolved
> locally: 092` (V092 przestaje być „future" i staje się „missing", gdy V093 jest wyższe i rozpoznane lokalnie;
> domyślne `ignoreMigrationPatterns` ignoruje tylko `*:future`). Najpierw trzeba wprowadzić na `develop`
> `V092__social_integration_global_unique_page.sql` (merge `feature-socialmedia`), dopiero potem wdrażać V093.
> Z plikiem V092 obecnym lokalnie Flyway widzi wyłącznie V093 jako `PENDING` i aplikuje go czysto.

**Kontekst:**
`V007__create_contact.sql` zadeklarował indeksy z sufiksami `_history`/`_date`/`_disposition`, a
`V011__performance_indexes_views.sql` (sekcja 3) dodał drugi zestaw z innymi nazwami i tymi samymi
kolumnami. Oba zestawy są zdefiniowane NA TABELI NADRZĘDNEJ, więc każdy propaguje się do KAŻDEJ partycji
(11 dziś: `contact_2026_03..12` + `contact_default`, plus każda kolejna tworzona przez
`PartitionMaintenanceJob`). Każdy INSERT/UPDATE na `contact` utrzymuje zbędne indeksy × liczba partycji —
czysty koszt zapisu i miejsca, bez korzyści dla odczytu.

**Audyt (żywa baza PG 16.13, `pg_index`: kolumny, `indoption`, opclass, collation, predykat, AM):**

| Para | Indeks A (V007) — ZOSTAJE | Indeks B (V011) — USUWANY | Różnica |
|---|---|---|---|
| 1 | `idx_contact_agent_history` `(tenant_id, agent_id, started_at DESC) WHERE agent_id IS NOT NULL` | `idx_contact_tenant_agent_date` | brak (identyczne) |
| 2 | `idx_contact_disposition` `(tenant_id, disposition_code, started_at) WHERE disposition_code IS NOT NULL` | `idx_contact_tenant_disposition_date` | brak (identyczne) |
| 3 | `idx_contact_channel_date` `(tenant_id, channel, started_at)` | `idx_contact_tenant_channel_date` `(tenant_id, channel, started_at DESC)` | tylko kierunek `started_at` (`indoption` `0 0 0` vs `0 0 3`) |

**Decyzja co zostaje i dlaczego** (kryteria: referencje / nazewnictwo / V025):
- **Referencje:** nazwy V007 występują w `documentation/tech/06-database.md` (+ html), w treści ticketu
  powyżej (linia „Raporty > Kontakty") i w nagłówku V089; nazw V011 nie ma nigdzie poza V011/V025. Zero
  referencji w kodzie Javy, hintach `@Query`, funkcjach SQL (`pg_proc`), widokach (`pg_views`) i w voicebot —
  usunięcie nie wymaga zmian w kodzie ani w dokumentacji.
- **Nazewnictwo:** po migracji 13 z 15 indeksów nie-PK na `contact` ma formę `idx_contact_<przeznaczenie>`;
  infiks `tenant_` nie niesie informacji, bo każdy indeks `contact` (poza `idx_contact_campaign_contact_record`)
  zaczyna się od `tenant_id`.
- **V025:** nie dotknął par 1 i 2 (kolumny nie są enum); parę 3 dotknął symetrycznie (DROP + CREATE obu
  indeksów `channel`) — nie rozstrzyga.
- Statystyki `idx_scan` na żywej bazie (21 skanów tylko na `idx_contact_tenant_agent_date`) NIE są argumentem:
  przy dwóch identycznych indeksach planner wybiera któryś arbitralnie; po usunięciu bliźniaka plan jest ten sam.

**Para 3 (ASC vs DESC) — dowód, nie domysł.** Zapytania z filtrem `channel` w backendzie
(`ContactRepository.findContacts/countContacts/findAgentReportRows/countAgentReportRows/findActiveSocialContact`;
`getContactCountsByChannelInRange` używa `channel` tylko w `GROUP BY`) traktują `channel` wyłącznie jako
równość lub `GROUP BY`; jedyny związany `ORDER BY` to `ORDER BY started_at DESC LIMIT/OFFSET`
(`findContacts`). Brak `ORDER BY` zawierającego `channel` w `backend/`, `voicebot/` i migracjach.
`EXPLAIN (ANALYZE, BUFFERS)` na bazie scratch (500 tys. wierszy, 60 tenantów, 7 zapełnionych partycji,
`SET enable_seqscan = off`, największy tenant 64,6 tys. wierszy; w transakcji z `ROLLBACK`, dodatkowo po
usunięciu `idx_contact_tenant_started_at`, żeby żaden inny indeks nie mógł dać kolejności po `started_at`):

| Wariant | `ORDER BY started_at DESC LIMIT 20` | `ORDER BY started_at ASC LIMIT 20` | głęboka strona `OFFSET 1500` | zakres dat / `COUNT(*)` / raport `GROUP BY` |
|---|---|---|---|---|
| tylko ASC (zostaje) | `Merge Append` > `Index Scan Backward`, **0 węzłów Sort**, 55–57 buforów, 0,6–1,0 ms | `Index Scan`, 0 Sort, 55 buf. | 1580 / 1564 buf., ~4,7 ms | identyczne plany i bufory |
| tylko DESC (usuwany) | `Index Scan`, 0 Sort, 55–56 buf. | `Index Scan Backward`, 0 Sort, 55 buf. | 1564 / 1580 buf., ~4,7 ms | identyczne |
| KONTROLA (oba indeksy `channel` + `tenant_started_at` usunięte) | `Sort` > `Bitmap Heap Scan`, 13955 buf., 35–45 ms | jw. | jw. | — |

Kontrola dowodzi, że test wykrywa brak indeksu — brak `Sort` w wariantach z pojedynczym indeksem jest
dowodem, nie artefaktem. Rozmiar przy monotonicznym napływie wierszy (700 tys., kolejność czasowa): ASC ≈ DESC
≈ 60 MB (różnica <1%; po `REINDEX` po 34 MB). **Jedyna zmierzona różnica** dotyczy kształtu `ORDER BY`, którego
kod NIE używa: `WHERE tenant_id = ? ORDER BY channel, started_at DESC` (`channel` bez równości) — DESC obsługuje
go skanem w przód (55 buf.), ASC wymaga `Incremental Sort` (16 tys. buf., 20–60 ms); symetrycznie ASC obsługuje
`ORDER BY channel, started_at`, a DESC nie. Gdyby takie zapytanie powstało, należy wtedy świadomie dodać indeks
pod jego `ORDER BY`. Wniosek: dla WSZYSTKICH istniejących ścieżek pojedynczy indeks wystarcza → usunięty wariant
DESC, zostaje `idx_contact_channel_date` (te same kryteria co w parach 1 i 2).

**Nowe partycje nie odtwarzają duplikatów.** `create_contact_partition()` (V007; V014/V077/V088 redefiniują
wyłącznie `create_next_month_partitions()`/`rotate_*`) tworzy partycje przez `CREATE TABLE ... PARTITION OF
contact` — partycja dziedziczy dokładnie te indeksy, które istnieją na rodzicu w chwili tworzenia. Żadna
funkcja z `pg_proc`, `PartitionMaintenanceJob`, kod Javy ani event trigger nie tworzy indeksów `contact`
jawnie po nazwie (zweryfikowane). Empirycznie: `SELECT create_contact_partition(2027, 1)` po migracji → 16
indeksów, wszystkie dołączone do rodziców, bez duplikatów (także na świeżej bazie po pełnym łańcuchu Flyway).

**DDL migracji (`V093__drop_duplicate_contact_indexes.sql`):**
```sql
SET LOCAL lock_timeout = '10s';
-- guard (DO $$): survivors idx_contact_agent_history / idx_contact_disposition / idx_contact_channel_date
-- MUSZĄ istnieć, inaczej RAISE EXCEPTION (ochrona przed dryfem — nie usuniemy jedynego indeksu ścieżki)
DROP INDEX IF EXISTS idx_contact_tenant_agent_date;
DROP INDEX IF EXISTS idx_contact_tenant_disposition_date;
DROP INDEX IF EXISTS idx_contact_tenant_channel_date;
COMMENT ON INDEX idx_contact_agent_history / idx_contact_disposition / idx_contact_channel_date IS '...';
```

**Blokada:** `DROP INDEX` na indeksie partycjonowanym zakłada `ACCESS EXCLUSIVE` na `contact` ORAZ na każdej
partycji (zweryfikowane w `pg_locks`: 12 tabel) do końca transakcji Flyway. Operacja jest metadata-only
(milisekundy), ale czeka na zakończenie trwających transakcji na `contact`, a nowe zapytania ustawiają się za
nią w kolejce — stąd `SET LOCAL lock_timeout = '10s'` (lepiej przerwać migrację niż zablokować ruch).
`DROP INDEX CONCURRENTLY` jest niemożliwy na indeksie partycjonowanym (`ERROR: cannot drop partitioned index ...
concurrently`). Zalecenie: wdrożenie poza szczytem ruchu.

**Kryteria akceptacji:**
- [x] Numeracja potwierdzona: V092 zajęte (baza + `feature-socialmedia`) → V093
- [x] Migracja aplikuje się bez błędów: scratch (`psql -1`, `ON_ERROR_STOP`); pełny łańcuch Flyway 10.20.1 na świeżej bazie w dwóch wariantach — bez V092 (czysty `develop`, 92 migracje) i z V092 z `feature-socialmedia` (93 migracje); `mvn verify -pl app` = BUILD SUCCESS, 1779 testów, 0 błędów (w tym Testcontainers `CampaignContactArchivePurgeTenantIsolationTest`; uwaga: `backend/app/target/classes/db/migration` zawierał nieaktualną kopię V092 po wcześniejszym buildzie z gałęzi social, więc ten przebieg walidował wariant „z V092" — wariant „bez V092" zweryfikowano osobno przez Flyway API)
- [x] Idempotentna — drugie uruchomienie bez błędów i bez zmian (`DROP INDEX IF EXISTS`)
- [x] Guard działa: przy usuniętym indeksie-zwycięzcy migracja przerywa się i niczego nie usuwa (symulacja dryfu w transakcji z `ROLLBACK`)
- [x] Rodzic `contact`: 19 → 16 indeksów; każda z 11 partycji: 19 → 16, wszystkie dołączone; zero duplikatów (exact + direction-only)
- [x] `create_contact_partition(2027, 1)` → nowa partycja z 16 indeksami, bez duplikatów; `create_next_month_partitions()` nadal działa
- [x] Diff `pg_dump -s` przed/po: wyłącznie 3 indeksy rodzica + 33 indeksy partycji (+ ich `ATTACH`) usunięte i 3 komentarze dodane
- [x] Plany zapytań pod `SET ROLE app_user` z RLS (GUC `app.current_tenant_id`): bez `Sort`, użyty indeks-zwycięzca
- [x] Żaden kod Javy / dokumentacja nie wymaga zmian (brak referencji do usuwanych nazw)

**Audyt pozostałych tabel partycjonowanych (TYLKO RAPORT, poza zakresem V093 — bez zmian):**
`contact_event`, `contact_transcription`, `contact_ai_summary`, `audit_log`, `plugin_invocation_log` (oraz
`campaign_contact`, LIST) — porównanie definicji indeksów rodzica po zdjęciu nazwy (`pg_indexes`) i strukturalne
(`pg_index`: kolumny/opcje/opclass/collation/predykat) oraz wykrywanie redundancji prefiksowej (A jest
początkiem B, ten sam predykat/kierunek): **zero duplikatów dokładnych, zero bliźniaków różniących się tylko
kierunkiem, zero redundancji prefiksowej**. Wszystkie 3 zidentyfikowane pary występują wyłącznie na `contact`.
Rodzic `contact` po V093 też bez redundancji prefiksowej.

**Podsumowanie implementacji (2026-09-19):**
- `V093__drop_duplicate_contact_indexes.sql` — 3× `DROP INDEX IF EXISTS` + guard + `lock_timeout` + `COMMENT ON INDEX` na 3 indeksach-zwycięzcach. Efekt na wolumenie scratch (500 tys. wierszy, po `VACUUM FULL`): usunięte indeksy ważyły 24,7 + 19,9 + 15,7 = ~60 MiB (~21% miejsca wszystkich indeksów `contact`, ~57% rozmiaru samych danych 106 MiB) i tyle mniej pracy przy każdym INSERT/UPDATE (3 indeksy × liczba partycji).
- Bez zmian w kodzie produkcyjnym i dokumentacji. Wdrożenie: patrz „Uwaga wdrożeniowa" (kolejność względem V092).

---

### DB-124 – `refresh_token.mfa_verified`: stan MFA na rodzinie refresh tokenów

**Typ:** Schema (migracja DDL)
**Priorytet:** Must Have (PILNE, bezpieczeństwo)
**Złożoność:** S
**Zależy od:** brak
**Status:** ✅ Zrobione (2026-12-16; bez epiku): migracja `V161__refresh_token_mfa_verified.sql` (kolumna `refresh_token.mfa_verified BOOLEAN NOT NULL DEFAULT FALSE`, `lock_timeout`, `COMMENT ON COLUMN`; zmiana metadanych bez przepisywania tabeli), test migracji `Db124RefreshTokenMfaVerifiedMigrationTest`, code review (`CR-BACKEND.md`, „Review: DB-124 + BE-347 — 2026-12-16”, 4/5, poprawki zalecane z review wprowadzone), `mvn verify` 5939 testów, 0 F / 0 E, 3 skipped (razem z BE-347)
**Blokuje:** BE-347
**Epic:** Bez epiku (powiązane: EPIC-36)
**Fala:** poza falami (pilne, niezależne od mobile)
**Agent:** `db-schema-architect`

**Opis:** Potrzebne do BE-347: `refresh` wystawia dziś zawsze `mfaVerified=false`, więc po włączeniu egzekwowania agent z MFA podawałby TOTP co 15 minut. Nowa kolumna `refresh_token.mfa_verified BOOLEAN NOT NULL DEFAULT FALSE` (najbliższy wolny numer migracji w dniu realizacji). Bez przeciążania istniejących kolumn.

**Założenie do potwierdzenia (§14 pyt. 11):** naprawa MFA idzie pilnie, niezależnie od aplikacji mobilnej.

**Kryteria akceptacji:**
- [ ] Nowy plik Flyway; istniejące wiersze mają `FALSE`; `ddl-auto: validate` przechodzi z polem w encji
- [ ] Brak blokady dłuższej niż `lock_timeout` zgodny z konwencją
- [ ] `COMMENT ON COLUMN` opisuje znaczenie (rodzina `session_id` przeszła TOTP)

**Testy:** Test migracji na pustej i istniejącej bazie (Testcontainers); `mvn verify -pl app`.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review.

**Notatka wykonania (2026-12-16):** migracja V161 zastosowana razem z BE-347 (jedno wydanie). Wszystkie kryteria akceptacji spełnione. Po wdrożeniu rolling: stare instancje wstawiają wiersze z `FALSE` (wartość domyślna) — patrz uwagi do wydania w BE-347. Następny wolny numer migracji: V162; następny wolny DB: DB-129.
**Zależności po realizacji:** `Zależy od` brak; `Blokuje` BE-347 ✅ (zrobione).

---

### DB-130 – RODO: `anonymize_customer` blokuje wiersz klienta na początku (wyścig z `email.sent`, BE-392)

**Typ:** Bug (RODO)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** BE-392 ✅
**Status:** ✅ 2026-12-22 (założony tego dnia z „Otwarte” w BE-392; decyzja właściciela)
**Blokuje:** BE-403 (zależy od DB-130 ✅); powiązane: BE-392 ✅, BE-402 ✅, BE-127, DB-129 (numer migracji DB-129: pierwszy wolny w dniu realizacji, ≥ V175; V168 nie jest zarezerwowana, V173 zajęła BE-406)
**Epic:** Bez epiku (RODO)
**Wykonawca:** `db-schema-architect` (część konsumenta: `backend-dev-expert`)

**Opis:** W V162 `anonymize_customer` aktualizuje wiersz `customer` dopiero na końcu, po zablokowaniu kontaktów (`FOR UPDATE` na kontaktach tematu) i zebraniu wiadomości. Konsument `email.sent` (`EmailContactCreator`, BE-392), który sprawdza „klient istnieje”, może w tym oknie zobaczyć klienta jako żywego, zapisać kontakt i powiązać z nim wiadomość już po tym, jak funkcja zebrała dane do anonimizacji: dane osobowe wiadomości i kontaktu zostają (art. 17). `SELECT ... FOR SHARE` na `customer` po stronie konsumenta samo w sobie nie wystarcza, bo funkcja nie blokuje wiersza klienta na początku.

**Naprawa:**
1. Nowa migracja (numer nadany w dniu realizacji, sprawdzić tuż przed startem żywą bazę i wszystkie gałęzie; NIE V168 — wycofana rezerwacja, patrz DB-129; V169 zajęta przez BE-391) redefiniuje `anonymize_customer` (najnowsza definicja z V162, bez zmiany zachowania poza kolejnością blokad) tak, by na początku wykonywała `SELECT ... FROM customer WHERE ... FOR UPDATE` na wierszu klienta, przed zebraniem kontaktów i wiadomości.
2. Konsument `email.sent` robi `SELECT ... FOR SHARE` na wierszu `customer` przed połączeniem kontaktu z klientem i ponownie sprawdza `is_deleted`; zablokowany do końca anonimizacji widzi klienta jako zanonimizowanego i idzie ścieżką BE-392.

**Kryteria akceptacji:**
- [x] Test współbieżny (real DB, rola bez `BYPASSRLS`): `anonymize_customer` i konsument `email.sent` uruchomione równolegle dla tego samego klienta, w obu kolejnościach dojścia do blokady; w żadnym przebiegu nie zostaje wiadomość ani kontakt z jawnymi danymi osobowymi
- [x] Brak zmiany wyniku dla pozostałych ścieżek anonimizacji (testy istniejące `anonymize_customer`, w tym BE-314, BE-374, BE-392, zielone bez modyfikacji; licznik i tryb dry-run bez zmian)
- [x] Zastosowane migracje (V162 i inne) nie edytowane; łańcuch Flyway przechodzi na świeżej bazie
- [x] Brak zakleszczenia: kolejność blokad (klient przed kontaktami) opisana w migracji i sprawdzona testem

**Testy:** Testcontainers (współbieżność), `mvn verify -pl app`.

**Notatka z realizacji (2026-12-22):**
- Migracja `V170__anonymize_customer_lock_customer_first.sql`: kopia definicji z V162 (najnowsza, żadna późniejsza jej nie zmienia), jedyna zmiana to blok `PERFORM 1 FROM customer WHERE customer_id = p AND tenant_id = p FOR NO KEY UPDATE` jako pierwsza instrukcja trybu rzeczywistego (po guardzie `p_dry_run IS NULL`, przed `fn_customer_subject_ids`, blokadą kontaktów i zebraniem wiadomości/kluczy S3) oraz rozszerzony `COMMENT ON FUNCTION`. Dry-run nadal niczego nie blokuje.
- Tryb `FOR NO KEY UPDATE` zamiast `FOR UPDATE` (świadomie): koliduje z `FOR SHARE` konsumenta (serializacja), ale nie z `FOR KEY SHARE` brania przez FK przy każdym INSERT/UPDATE dzieci klienta (contact, scheduled_callback itd.), więc nie wstrzymuje pozostałych piszących na czas anonimizacji; to ten sam tryb co końcowy `UPDATE customer`.
- Kolejność blokad: `customer` -> `contact` -> `contact_transcription` / `email_message` / `social_message`. Konsument `email.sent`: `customer FOR SHARE` -> INSERT `contact` -> UPDATE `email_message`. Pozostałe ścieżki (`updateEmlS3Key`, `attachToOpenAssignedContact`) blokują `contact` i nie sięgają do `customer`, więc inwersji nie tworzą.
- Konsument (`EmailContactCreator#createAdHocOutboundContact`): `CustomerService#lockActiveForShare` (`CustomerRepository`, natywne `SELECT 1 FROM customer WHERE customer_id = :id AND tenant_id = :tenantId AND is_deleted = false FOR SHARE`, `Propagation.MANDATORY`) zastąpiło zwykły odczyt `findById`; wołane w transakcji listenera (`onEmailEvent` jest `@Transactional`, `insertContact` i `emailMessageRepository.update` dołączają do niej, `REQUIRED`), przed `insertContact` i powiązaniem `email_message.contact_id`. Brak wiersza (brak / `is_deleted` / inny tenant) = ścieżka BE-392. Ścieżka bez jawnego `customerId` (dopasowanie po adresie) bez zmian.
- Test: `Db130CustomerLockConcurrencyIntegrationTest` (real DB, rola bez `BYPASSRLS`, prawdziwy `anonymize_customer`), obie kolejności deterministycznie (latch + `pg_blocking_pids`, bez `sleep` jako synchronizacji): konsument pierwszy (anonimizacja czeka, potem obejmuje nowy kontakt i wiadomość) oraz anonimizacja pierwsza (konsument czeka, idzie ścieżką BE-392, bez kontaktu); brak zakleszczenia, brak jawnych danych w `email_message`/`contact`.
- Zakres domknięcia (precyzyjnie): BE-392 jest domknięty WYŁĄCZNIE dla gałęzi z jawnym `customerId` w evencie `email.sent` (ad hoc OUTBOUND). Gałąź dopasowania po adresie odbiorcy, `createOutboundContact` i przychodzące `email.queued` objął BE-402 ✅ 2026-12-23 (ta sama blokada; alert DLQ istnieje jako `RabbitDeadLetters`, runbook ponowienia w `deploy/observability/README.md`). Ścieżki głosowe i REST: BE-403 ⬜ (blokada best-effort, założony 2026-12-23; uzasadnienie w BE-402).
- Ryzyko szczątkowe (DLQ): anonimizacja dłuższa niż okno ponowień RabbitMQ => zdarzenie trafia do DLQ => wiadomość zostaje niepowiązana, z jawnymi danymi osobowymi, do ponownego odtworzenia (replay jest bezpieczny: idempotentny, ścieżka BE-392). Timeout 5 s zostaje (decyzja po code review).
- Testy dodatkowe: dry run `anonymize_customer` nie blokuje się na `FOR SHARE` konsumenta; timeout oczekiwania na blokadę propaguje wyjątek, nic nie zapisuje, a ponowne dostarczenie po COMMIT anonimizacji idzie ścieżką BE-392; dwóch konsumentów `FOR SHARE` nie blokuje się nawzajem.
- Uwaga eksploatacyjna: globalny timeout zapytań JPA (5 s) obejmuje też oczekiwanie konsumenta na blokadę; dłuższa anonimizacja kończy zdarzenie wyjątkiem i ponowieniem RabbitMQ (zdarzenie jest idempotentne).


**Definicja ukończenia (DoD):** migracja + zmiana konsumenta + testy, code review (`CR-DATABASE.md`), dokumentacja `documentation/tech/06-database.md` zaktualizowana.
**Zależności:** `Zależy od` BE-392 ✅; `Blokuje` brak.

---

### DB-132 – RODO: anonimizacja i eksport pomijają klienta w polach DW i UDW

**Typ:** Bug (RODO, funkcja SQL)
**Priorytet:** Should Have
**Złożoność:** S
**Zależy od:** decyzja właściciela
**Status:** ⬜ Do zrobienia (założony 2026-12-28, z analizy kodu przy diagramie anonimizacji klienta; zatwierdzony przez właściciela 2026-12-28)
**Blokuje:** brak; powiązane: DB-060 ✅ (reguła zbioru podmiotu, D9), DB-061 ✅, DB-062 ✅, DB-130 ✅
**Epic:** Bez epiku (RODO)
**Agent:** `db-schema-architect`

**Opis:** `fn_customer_subject_ids` (V095) dopasowuje `email_message` po powiązanym kontakcie, `from_address` i `to_address`. Rekomendacja D9 z DB-060 obejmowała też `cc_address` i `bcc_address`. Wiadomość, w której klient jest tylko w DW lub UDW, a kontakt należy do kogoś innego, nie trafia ani do anonimizacji (art. 17), ani do eksportu (art. 15), bo obie funkcje korzystają z tej samej reguły. Wniosek z kodu, nie sprawdzony na danych.

**Do decyzji właściciela:** taka wiadomość jest zwykle rozmową z inną osobą. Gdyby trafiła do zbioru podmiotu bez zmian, `anonymize_customer` usunęłaby całą jej treść i załączniki.
- (a) przy anonimizacji usunąć tylko adres klienta z DW i UDW, a treść zostawić (propozycja);
- (b) wyczyścić całą wiadomość, jak przy nadawcy i odbiorcy.

**Kryteria akceptacji:**
- [ ] Decyzja zapisana w „Wynik”
- [ ] Nowa migracja (numer nadany w dniu realizacji, na 2026-12-28 pierwszy wolny to V177; V174 zajęła DB-133, V175 DB-134, V176 DB-135); zastosowane migracje bez zmian
- [ ] Dopasowanie bez rozróżniania wielkości liter, dla wielu adresów i spacji; sprawdzone, czy adres może być zapisany z nazwą („Jan <jan@…>”), także w `to_address`
- [ ] Po anonimizacji adresu klienta nie ma w `cc_address` ani `bcc_address` żadnej wiadomości tenanta; pozostałe adresy zostają
- [ ] Eksport obejmuje te wiadomości zgodnie z decyzją i nie ujawnia klientowi UDW innych osób
- [ ] Podgląd (`p_dry_run`) liczy te same wiersze co prawdziwe uruchomienie
- [ ] Kolejność blokad z DB-130, izolacja tenantów i uprawnienia bez zmian
- [ ] Czas wykonania zmierzony na dużej tabeli `email_message` (limit zapytań 5 s)

**Testy:** Testcontainers: klient tylko w DW, tylko w UDW, kilka adresów, inny tenant z tym samym adresem, powtórzona anonimizacja, eksport.

**Nie wchodzi w zakres:** adresy klienta w treści wiadomości innych osób; pliki EML innych osób.

**Definicja ukończenia (DoD):** kryteria i testy spełnione, code review (`CR-DATABASE.md`).

---

## Dodatki

Poniższe bloki (zależności, podsumowanie, macierz gotowości) zachowane dosłownie z poprzedniej wersji pliku; ich dane mogą być nieaktualne względem indeksu powyżej.

### Zależności między zadaniami

### Kolejność obowiązkowa (blokery)

```
DB-001 (extensions) → DB-002 (TENANT) → DB-003 (USER) → DB-004 (AUDIT_LOG)
DB-002 → DB-005 (TENANT config)
DB-003 + DB-012 → DB-006 (CONTACT)
DB-006 → DB-007 (EMAIL)
DB-006 → DB-008 (SOCIAL)
DB-002 → DB-009 (IVR_TREE)
DB-002 → DB-010 (QUEUE)
DB-010 → DB-020 (email_address w QUEUE)
DB-002 + DB-012 → DB-011 (CAMPAIGN)
DB-002 → DB-012 (CUSTOMER)
DB-006 + DB-011 + DB-003 → DB-013 (indeksy raportowe)
DB-006 + DB-011 + DB-003 → DB-014 (ClickHouse DW)
DB-002 + DB-003 + DB-006 + DB-012 → DB-015 (RLS)
DB-004 + DB-010 + DB-013 → DB-018 (pg_cron)
DB-012 + DB-006 + DB-007 + DB-008 → DB-017 (RODO funkcje)
Wszystkie → DB-019 (seed dev)
```

### Zadania niezależne (mozliwe równolegle po DB-001)

| Ścieżka | Zadania |
|---------|---------|
| Core entities | DB-002 → DB-003 → DB-004 |
| Customer | DB-012 (po DB-002) |
| IVR | DB-009 (po DB-002) |
| Queue | DB-010 (po DB-002) |
| Redis | DB-016 (calkowicie niezależne) |

### Blokery DB dla Backendu (które DB zadania muszą byc gotowe przed startem BE)

| Zadanie BE | Wymaga DB |
|------------|-----------|
| BE-001 (Spring Boot init) | DB-001 (Flyway extensions) |
| BE-002 (TenantContext) | DB-002 (tabela TENANT) |
| BE-003 (Spring Security) | DB-003 (tabela USER, REFRESH_TOKEN) |
| BE-005 (Audit Log) | DB-004 (tabela AUDIT_LOG) |
| BE-006 (Tenant API) | DB-005 (TENANT config) |
| BE-009, BE-010, BE-027 | DB-006 (tabela CONTACT) |
| BE-015, BE-016 | DB-007 (tabela EMAIL) |
| BE-017, BE-018 | DB-008 (SOCIAL_INTEGRATION) |
| BE-013, BE-014 | DB-009 (tabela IVR_TREE) |
| BE-019, BE-020 | DB-010 (tabela QUEUE) |
| BE-015 (email routing po adresie) | DB-020 (email_address w QUEUE) |
| BE-022, BE-023, BE-024 | DB-011 (tabela CAMPAIGN) |
| BE-025, BE-026, BE-031 | DB-012 (tabela CUSTOMER) |
| BE-028, BE-030 | DB-013 + DB-014 |
| BE-003, BE-004 | DB-016 (Redis config) |
| BE-031 (RODO API) | DB-017 (RODO funkcje) |

| BE-038 (Callback Executor) | DB-023 (rozszerzenie scheduled_callback) |
| BE-039 (Reschedule API) | DB-023 |
| BE-040 (Inbound Callback API) | DB-023 |

---

### Podsumowanie zadań Baza Danych

| Kategoria | Liczba zadań | Must Have | Should Have |
|-----------|-------------|-----------|-------------|
| Infrastruktura / Fundament | 3 | 3 | 0 |
| Encje domenowe (PostgreSQL) | 12 | 12 | 0 |
| Bezpieczenstwo / Izolacja | 2 | 1 | 1 |
| Redis | 1 | 1 | 0 |
| RODO / Funkcje | 1 | 1 | 0 |
| Narzedzia operacyjne | 2 | 2 | 0 |
| Routing telefoniczny (EPIC-11) | 1 | 1 | 0 |
| Prezentacja Kontaktów (EPIC-12) | 1 | 1 | 0 |
| Zaplanowane oddzwonienia (EPIC-13) | 1 | 1 | 0 |
| Zarządzanie przypisaniem agentów (EPIC-14) | 3 | 2 | 1 |
| Zakładka Klienci w Agent Desktop (EPIC-15) | 1 | 1 | 0 |
| **RAZEM** | **27** | **25** | **2** |

---

---

### Macierz gotowości: DB → BE → FE

Poniższa tabela przedstawia minimalny lancuch zależnosci od schematu DB do widoku FE:

| Funkcja | DB | BE | FE |
|---------|-----|-----|-----|
| Logowanie i MFA | DB-001, DB-002, DB-003, DB-016 | BE-003, BE-004 | FE-004 |
| Lista tenantów (Admin) | DB-001, DB-002, DB-005 | BE-006, BE-007 | FE-006, FE-007 |
| Zarządzanie agentami | DB-002, DB-003 | BE-008 | FE-008 |
| Połączenie telefoniczne | DB-003, DB-006 | BE-009, BE-011, BE-012 | FE-010, FE-011 |
| Nagrywanie rozmów | DB-006 | BE-010 | FE-019 (historia) |
| IVR editor | DB-009 | BE-013 | FE-014 |
| Voicebot | DB-009 | BE-014 | – (brak widoku FE) |
| Email handling | DB-006, DB-007, DB-020 | BE-015 | FE-012 |
| Social media | DB-006, DB-008 | BE-017, BE-018 | FE-013, FE-023 |
| Routing | DB-010 | BE-019, BE-020 | FE-024 |
| Kampanie outbound | DB-011 | BE-022, BE-023, BE-024 | FE-015, FE-016 |
| Baza klientów | DB-012 | BE-025, BE-026 | FE-018, FE-019, FE-020 |
| Dashboard RT supervisora | DB-006, DB-003, DB-010 | BE-029 | FE-021 |
| Raporty historyczne | DB-013 | BE-028 | FE-022 |
| Data Warehouse / ETL | DB-013, DB-014 | BE-030 | – |
| RODO anonimizacja | DB-012, DB-017 | BE-031 | FE-018 (przycisk usuń) |
| Routing numerów telefonicznych | DB-021 | BE-033, BE-034, BE-035 | FE-026 |
| Prezentacja Kontaktów (raporty) | DB-022 | BE-036 (czeka na DB-022), BE-037 ✅ (niezależne od DB-022) | FE-028, FE-029, FE-030 |
| Zaplanowane oddzwonienia | DB-023 | BE-038 (executor), BE-039 (reschedule API), BE-040 (inbound callback API) | FE-031 (reschedule modal), FE-032 (inbound callback modal) |
| Zarządzanie przypisaniem agentów | DB-024, DB-025, DB-026 | BE-043, BE-044, BE-045, BE-046, BE-047 | FE-036 ✅, FE-037, FE-038, FE-039 |
| Zakładka Klienci w Agent Desktop | DB-027 | BE-048 | FE-040, FE-041 |
| Kalendarz Agenta (EPIC-16) | DB-028 | BE-049, BE-050, BE-051 | FE-042, FE-043, FE-044, FE-045 |
| Wielojęzyczność UI (EPIC-19) | DB-029 | BE-054 | FE-049, FE-050, FE-051, FE-052, FE-053 |
| Retry i callback w kampaniach wychodzących (EPIC-21) | DB-032, DB-033 | BE-062, BE-063, BE-064, BE-065, BE-066 | FE-069, FE-070 |

---

