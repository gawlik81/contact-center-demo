-- =============================================================================
-- V176__tenant_mobile_after_contact_seconds.sql
-- BE-359 (EPIC-36): praca po rozmowie (ACW) agenta mobilnego - czas w AFTER_CONTACT.
--
-- tenant.mobile_after_contact_seconds: po zakonczeniu rozmowy na telefonie serwer ustawia agenta mobilnego w AFTER_CONTACT,
-- a po tym czasie automatycznie przywraca go do AVAILABLE (wtedy dostaje kolejne polaczenie). Konfigurowalne per tenant
-- (decyzja wlasciciela 2026-12-28), domyslnie 30 s, zakres 0-600 s. 0 oznacza powrot do AVAILABLE natychmiast po
-- rozmowie. Zmienia go SUPER_ADMIN lub ADMIN wlasnego tenanta przez PATCH /api/tenants/{id}/mobile-after-contact-seconds.
-- Tabela tenant jest globalna (klasa GLOBAL, bez RLS) - polityk ani GRANT-ow nie zmieniamy (GRANT tabelowy obejmuje
-- nowa kolumne).
--
-- Blokady: ADD COLUMN ze stala domyslna (NOT NULL DEFAULT 30) nie przepisuje tabeli (PG 11+). CHECK dodany w tym samym
-- ALTER (inline) NIE jest jednak zmiana wylacznie metadanych: PostgreSQL weryfikuje go na istniejacych wierszach (skan
-- tabeli) pod ACCESS EXCLUSIVE. Tabela tenant jest mala, wiec skan jest krotki; przy duzej tabeli nalezaloby uzyc
-- ADD CONSTRAINT ... NOT VALID + VALIDATE CONSTRAINT. lock_timeout chroni przed kolejka zapytan za dlugim
-- ACCESS EXCLUSIVE. Bez backfillu: istniejacy tenanci dostaja 30.
--
-- Indeksy: nie dodajemy. Wartosc jest czytana punktowo po tenant_id (PK) w momencie konca rozmowy.
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE tenant
    ADD COLUMN IF NOT EXISTS mobile_after_contact_seconds SMALLINT NOT NULL DEFAULT 30
        CONSTRAINT chk_tenant_mobile_after_contact_seconds CHECK (mobile_after_contact_seconds BETWEEN 0 AND 600);

COMMENT ON COLUMN tenant.mobile_after_contact_seconds IS
    'BE-359: czas (sekundy) pracy po rozmowie (AFTER_CONTACT) agenta mobilnego po rozmowie na telefonie; po nim serwer automatycznie przywraca go do AVAILABLE; 0-600, domyslnie 30, 0 = powrot natychmiast. Per tenant; zmienia SUPER_ADMIN lub ADMIN wlasnego tenanta (PATCH /api/tenants/{id}/mobile-after-contact-seconds).';
