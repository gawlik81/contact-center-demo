-- =============================================================================
-- V156__tenant_ai_agents_enabled.sql
-- DB-108 (EPIC-35, OD-2/OD-3): uprawnienie tenanta do obslugi przez agentow AI (voicebot).
--
-- WHY osobna kolumna, a nie klucz w tenant.config (JSONB): PATCH /api/tenants/{id}/config jest dostepny dla
-- ADMIN/SUPERVISOR tenanta, wiec administrator moglby sam sobie nadac uprawnienie. Kolumna jest zmieniana
-- wylacznie przez PATCH /api/tenants/{id} (SUPER_ADMIN, BE-320), a typ i wartosc domyslna egzekwuje baza.
--
-- Efektywna dostepnosc bota = tenant.ai_agents_enabled AND tenant_voicebot_config.enabled (V157) AND konfiguracja kompletna.
--
-- DEFAULT FALSE: kazdy istniejacy tenant dostaje FALSE. BRAK backfillu TRUE - istniejacy tenant PoC dostaje TRUE
-- przez jawny krok operatora/importer z BE-331 (OD-17), nie przez migracje.
-- Stala wartosc domyslna nie przepisuje tabeli (PostgreSQL 11+); ACCESS EXCLUSIVE trzymany tylko na czas zmiany
-- katalogu, a SET LOCAL lock_timeout (10 s, jak V129/V150/V151/V154) przerywa migracje zamiast kolejkowac ruch.
-- Tabela tenant jest globalna (klasa GLOBAL w DB-071, bez RLS) - polityk nie dotykamy.
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE tenant
    ADD COLUMN IF NOT EXISTS ai_agents_enabled BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN tenant.ai_agents_enabled IS
    'Uprawnienie KOMERCYJNE nadawane przez platforme (SUPER_ADMIN, PATCH /api/tenants/{id}): czy tenant moze byc obslugiwany przez agentow AI (voicebot). To NIE jest przelacznik tenanta - ten to tenant_voicebot_config.enabled. Nie przenosic do tenant.config (JSONB edytowalnego przez ADMIN/SUPERVISOR). Domyslnie FALSE.';
