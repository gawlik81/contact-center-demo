-- =============================================================================
-- V167__rls_policies_nullif_empty_tenant_guc.sql
-- BE-387: polityki RLS app_user (V012/V123) i audit_log (V012/V122) rzutowaly
-- current_setting('app.current_tenant_id', TRUE) bezposrednio na uuid.
--
-- Problem: set_config(..., is_local => true) (set_tenant_context, V023) po
-- zakonczeniu transakcji NIE usuwa zmiennej z sesji -- zostaje wartosc '' (pusty
-- napis). Pod rola bez BYPASSRLS kazde nastepne zapytanie na tym samym polaczeniu
-- z puli (bez ustawionego kontekstu) konczy sie bledem SQLSTATE 22P02
-- "invalid input syntax for type uuid" -- takze dla wierszy SUPER_ADMIN
-- (tenant_id IS NULL), bo OR nie chroni przed wyliczeniem drugiej galezi.
--
-- Zmiana: NULLIF(current_setting(..., TRUE), '')::uuid. Pusty/nieustawiony kontekst
-- daje NULL, a "tenant_id = NULL" jest nieprawda: zero wierszy tenantow, wiersze z
-- tenant_id IS NULL nadal widoczne (identyczne wyniki jak przy swiezym polaczeniu
-- z NULL). Nie otwiera dostepu do niczego nowego -- izolacja tenantow bez zmian.
-- Sama migracja NIE sprawia, ze wiersze tenantow staja sie widoczne bez kontekstu:
-- to robi kod aplikacji (TenantGuc, BE-387).
--
-- V012, V122 i V123 pozostaja bez zmian (nie edytujemy zastosowanych migracji).
-- Definicje (nazwy, komendy, wyrazenia) skopiowane 1:1 z V012/V122/V123, poza
-- opakowaniem NULLIF. Zadna pozniejsza migracja tych polityk nie zmieniala
-- (sprawdzone grepem: tylko V012, V122, V123).
-- =============================================================================

SET LOCAL lock_timeout = '10s';

-- ---------------------------------------------------------------------------
-- app_user
-- ---------------------------------------------------------------------------
DROP POLICY IF EXISTS pol_app_user_select ON app_user;

CREATE POLICY pol_app_user_select ON app_user
    FOR SELECT
    USING (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

DROP POLICY IF EXISTS pol_app_user_insert ON app_user;

CREATE POLICY pol_app_user_insert ON app_user
    FOR INSERT
    WITH CHECK (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

DROP POLICY IF EXISTS pol_app_user_update ON app_user;

CREATE POLICY pol_app_user_update ON app_user
    FOR UPDATE
    USING (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    )
    WITH CHECK (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

DROP POLICY IF EXISTS pol_app_user_delete ON app_user;

CREATE POLICY pol_app_user_delete ON app_user
    FOR DELETE
    USING (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

-- ---------------------------------------------------------------------------
-- audit_log (ta sama zmiana jednej linii; V012 select + V122 insert/update/delete)
-- ---------------------------------------------------------------------------
DROP POLICY IF EXISTS pol_audit_log_select ON audit_log;

CREATE POLICY pol_audit_log_select ON audit_log
    FOR SELECT
    USING (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

DROP POLICY IF EXISTS pol_audit_log_insert ON audit_log;

CREATE POLICY pol_audit_log_insert ON audit_log
    FOR INSERT
    WITH CHECK (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

DROP POLICY IF EXISTS pol_audit_log_update ON audit_log;

CREATE POLICY pol_audit_log_update ON audit_log
    FOR UPDATE
    USING (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    )
    WITH CHECK (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

DROP POLICY IF EXISTS pol_audit_log_delete ON audit_log;

CREATE POLICY pol_audit_log_delete ON audit_log
    FOR DELETE
    USING (
        tenant_id IS NULL
        OR tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid
    );

-- ---------------------------------------------------------------------------
-- Weryfikacja koncowa. Blad = ROLLBACK calej migracji.
-- ---------------------------------------------------------------------------
DO $$
DECLARE
    v_bad TEXT;
BEGIN
    -- Kazda z 8 polityk: dokladnie jedna, wlasciwa komenda, NULLIF i galaz IS NULL w kazdym wyrazeniu, a ksztalt
    -- wyrazen zgodny z komenda (SELECT/DELETE: tylko qual; INSERT: tylko with_check; UPDATE: qual i with_check).
    WITH expected(tbl, pol, command, has_qual, has_check) AS (VALUES
        ('app_user',  'pol_app_user_select',  'SELECT', TRUE,  FALSE),
        ('app_user',  'pol_app_user_insert',  'INSERT', FALSE, TRUE),
        ('app_user',  'pol_app_user_update',  'UPDATE', TRUE,  TRUE),
        ('app_user',  'pol_app_user_delete',  'DELETE', TRUE,  FALSE),
        ('audit_log', 'pol_audit_log_select', 'SELECT', TRUE,  FALSE),
        ('audit_log', 'pol_audit_log_insert', 'INSERT', FALSE, TRUE),
        ('audit_log', 'pol_audit_log_update', 'UPDATE', TRUE,  TRUE),
        ('audit_log', 'pol_audit_log_delete', 'DELETE', TRUE,  FALSE))
    SELECT string_agg(e.tbl || '.' || e.pol, ', ') INTO v_bad
    FROM expected e
    LEFT JOIN pg_policies p ON p.tablename = e.tbl AND p.policyname = e.pol
    WHERE p.policyname IS NULL
       OR p.cmd <> e.command
       OR (p.qual IS NOT NULL) <> e.has_qual
       OR (p.with_check IS NOT NULL) <> e.has_check
       OR (e.has_qual  AND NOT (p.qual       LIKE '%tenant_id IS NULL%' AND p.qual       LIKE '%NULLIF%'))
       OR (e.has_check AND NOT (p.with_check LIKE '%tenant_id IS NULL%' AND p.with_check LIKE '%NULLIF%'));
    IF v_bad IS NOT NULL THEN
        RAISE EXCEPTION 'V167: brak lub zla definicja polityk: %', v_bad;
    END IF;

    IF (SELECT COUNT(*) FROM pg_policies
        WHERE (tablename = 'app_user' AND policyname LIKE 'pol\_app\_user\_%')
           OR (tablename = 'audit_log' AND policyname LIKE 'pol\_audit\_log\_%')) <> 8 THEN
        RAISE EXCEPTION 'V167: oczekiwano dokladnie 8 polityk app_user/audit_log';
    END IF;

    IF (SELECT COUNT(*) FROM pg_class
        WHERE relname IN ('app_user', 'audit_log') AND relrowsecurity AND relforcerowsecurity) <> 2 THEN
        RAISE EXCEPTION 'V167: app_user/audit_log musza miec ENABLE+FORCE ROW LEVEL SECURITY';
    END IF;

    RAISE NOTICE 'V167: OK -- polityki app_user i audit_log odporne na pusty app.current_tenant_id';
END $$;
