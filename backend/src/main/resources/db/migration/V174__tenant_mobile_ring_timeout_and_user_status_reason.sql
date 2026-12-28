-- =============================================================================
-- V174__tenant_mobile_ring_timeout_and_user_status_reason.sql
-- BE-357 (EPIC-36): obsluga braku odpowiedzi w ring-first dla agenta mobilnego.
--
-- 1) tenant.mobile_ring_timeout_seconds: jak dlugo dzwoni noga mobilna agenta, zanim system uzna to za brak odpowiedzi
--    i przekaze kontakt innemu agentowi. Konfigurowalne per tenant (decyzja wlasciciela 2026-12-28), domyslnie 30 s,
--    zakres 10-60 s. Zmienia go SUPER_ADMIN lub ADMIN wlasnego tenanta przez
--    PATCH /api/tenants/{id}/mobile-ring-timeout. Obok tenant.mobile_app_enabled (V171, tylko SUPER_ADMIN). Tabela tenant jest globalna (klasa GLOBAL, bez RLS).
-- 2) app_user.status_reason: powod, dla ktorego SYSTEM przelaczyl agenta na BREAK po nieodebranym polaczeniu mobilnym
--    (NO_ANSWER / REJECTED / UNREACHABLE); trwaly, wiec agent i supervisor widza go po odswiezeniu. NULL = brak powodu
--    systemowego; backend zeruje kolumne przy kazdej pozniejszej zmianie statusu. Nowa kolumna - nie przeciaza zadnej
--    istniejacej (np. status_changed_at z V144).
--
-- Blokady: ADD COLUMN ze stala domyslna (NOT NULL DEFAULT 30) i kolumna NULL bez domyslnej nie przepisuja tabeli
-- (PG 11+). CHECK dodany w tym samym ALTER (inline) NIE jest jednak zmiana wylacznie metadanych: PostgreSQL
-- weryfikuje go na istniejacych wierszach (skan tabeli) pod ACCESS EXCLUSIVE. Tabele tenant i app_user sa male,
-- wiec skan jest krotki; przy duzej tabeli nalezaloby uzyc ADD CONSTRAINT ... NOT VALID + VALIDATE CONSTRAINT. lock_timeout chroni przed kolejka
-- zapytan za dlugim ACCESS EXCLUSIVE. Bez backfillu: istniejacy tenanci dostaja 30, uzytkownicy NULL.
-- RLS: app_user ma ENABLE+FORCE z istniejacymi politykami (per wiersz, nie per kolumna) - nowa kolumna je dziedziczy,
-- polityk i GRANT-ow nie zmieniamy (GRANT tabelowy obejmuje nowe kolumny). Indeksow nie dodajemy (brak zapytan po
-- tych kolumnach).
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE tenant
    ADD COLUMN IF NOT EXISTS mobile_ring_timeout_seconds SMALLINT NOT NULL DEFAULT 30
        CONSTRAINT chk_tenant_mobile_ring_timeout CHECK (mobile_ring_timeout_seconds BETWEEN 10 AND 60);

ALTER TABLE app_user
    ADD COLUMN IF NOT EXISTS status_reason VARCHAR(32)
        CONSTRAINT chk_app_user_status_reason
            CHECK (status_reason IS NULL OR status_reason IN ('NO_ANSWER', 'REJECTED', 'UNREACHABLE'));

COMMENT ON COLUMN tenant.mobile_ring_timeout_seconds IS
    'BE-357: czas dzwonienia nogi mobilnej agenta (sekundy) przed uznaniem braku odpowiedzi i przekazaniem kontaktu dalej; 10-60, domyslnie 30. Per tenant; zmienia SUPER_ADMIN lub ADMIN wlasnego tenanta (PATCH /api/tenants/{id}/mobile-ring-timeout).';
COMMENT ON COLUMN app_user.status_reason IS
    'BE-357: powod systemowego przelaczenia agenta na BREAK po nieodebranym polaczeniu mobilnym: NO_ANSWER | REJECTED | UNREACHABLE; NULL = brak powodu systemowego. Zerowane przez backend przy kazdej pozniejszej zmianie statusu.';
