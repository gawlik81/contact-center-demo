-- =============================================================================
-- V175__tenant_mobile_presence_max_silence.sql
-- BE-358 (EPIC-36, Q-13): obecnosc agenta mobilnego - maksymalny czas ciszy.
--
-- tenant.mobile_presence_max_silence_minutes: jak dlugo agent mobilny moze nie odswiezac agent_mobile_device.last_seen_at
-- (aplikacja w tle, telefon w kieszeni), zanim sweeper obecnosci przelaczy go na OFFLINE. Do tego czasu agent jest
-- dostepny i dostaje polaczenia na telefon. Konfigurowalne per tenant (decyzja wlasciciela 2026-12-28), domyslnie 480 min
-- (8 h), zakres 15-1440 min (15 min - 24 h). Zmienia go SUPER_ADMIN lub ADMIN wlasnego tenanta przez
-- PATCH /api/tenants/{id}/mobile-presence-max-silence. Tabela tenant jest globalna (klasa GLOBAL, bez RLS) - polityk
-- ani GRANT-ow nie zmieniamy (GRANT tabelowy obejmuje nowa kolumne).
--
-- Blokady: ADD COLUMN ze stala domyslna (NOT NULL DEFAULT 480) nie przepisuje tabeli (PG 11+). CHECK dodany w tym samym
-- ALTER (inline) NIE jest jednak zmiana wylacznie metadanych: PostgreSQL weryfikuje go na istniejacych wierszach (skan
-- tabeli) pod ACCESS EXCLUSIVE. Tabela tenant jest mala, wiec skan jest krotki; przy duzej tabeli nalezaloby uzyc
-- ADD CONSTRAINT ... NOT VALID + VALIDATE CONSTRAINT. lock_timeout chroni przed kolejka zapytan za dlugim
-- ACCESS EXCLUSIVE. Bez backfillu: istniejacy tenanci dostaja 480.
--
-- Indeksy: nie dodajemy. Sweeper czyta agent_mobile_device tylko dla aktywnych urzadzen (revoked_at IS NULL), a takich
-- jest co najwyzej jedno na uzytkownika (uq_amd_one_active_per_user z V171, indeks czesciowy), czyli tyle, ilu agentow
-- mobilnych; prog ciszy jest per tenant, wiec i tak jest porownywany po zlaczeniu z tenant, a nie jako stala po last_seen_at.
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE tenant
    ADD COLUMN IF NOT EXISTS mobile_presence_max_silence_minutes SMALLINT NOT NULL DEFAULT 480
        CONSTRAINT chk_tenant_mobile_presence_max_silence CHECK (mobile_presence_max_silence_minutes BETWEEN 15 AND 1440);

COMMENT ON COLUMN tenant.mobile_presence_max_silence_minutes IS
    'BE-358: maksymalny czas (minuty) bez sygnalu z aplikacji mobilnej agenta (brak odswiezenia last_seen_at), po ktorym sweeper obecnosci przelacza go na OFFLINE; 15-1440, domyslnie 480 (8 h). Per tenant; zmienia SUPER_ADMIN lub ADMIN wlasnego tenanta (PATCH /api/tenants/{id}/mobile-presence-max-silence).';
