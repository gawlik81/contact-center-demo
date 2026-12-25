-- =============================================================================
-- V173__refresh_token_rotation_grace.sql
-- BE-406 (EPIC-36): okno tolerancji przy rotacji refresh tokenu (zgubiona odpowiedz).
--
-- WHY: rotacja (POST /api/auth/refresh) unieważnia stary wiersz i wystawia nastepce. Gdy odpowiedz zginie (slaba siec
-- mobilna, aplikacja ubita przed zapisem), ponowienie starym tokenem konczylo sie 401 i wylogowaniem. Serwer musi
-- odroznic "uniewazniony ROTACJA" od "uniewazniony wylogowaniem / resetem / wylaczeniem / limitem" - tylko pierwszy
-- przypadek moze dostac tego samego nastepce w krotkim oknie (auth.refresh.rotation-grace, domyslnie 60 s).
--
--   rotated_at     - kiedy wiersz zostal obrocony (NULL = nigdy nie obrocony; wiersze sprzed V173 zostaja NULL, wiec
--                    nie dostana okna - zachowanie jak dotad).
--   replaced_by_id - nastepca wystawiony przy tej rotacji; FK ON DELETE SET NULL (cleanup moze usunac nastepce
--                    wczesniej niz poprzednika; wtedy okna po prostu nie ma).
--
-- Nowe, opisowo nazwane kolumny (bez przeciazania is_revoked). Bez backfillu. Tabela refresh_token jest globalna
-- (bez RLS, V081) - polityk nie dotykamy. ROLLING DEPLOY: stare instancje nie znaja kolumn i zostawiaja NULL (= brak
-- okna, bezpieczna strona).
--
-- Indeks czesciowy na replaced_by_id: bez niego kazde usuniecie wiersza (RefreshTokenCleanupJob) skanowaloby tabele
-- w poszukiwaniu referencji FK. Idempotentne; krotki lock_timeout (ADD COLUMN = chwilowy ACCESS EXCLUSIVE).
-- =============================================================================

SET LOCAL lock_timeout = '5s';

ALTER TABLE refresh_token
    ADD COLUMN IF NOT EXISTS rotated_at     TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS replaced_by_id UUID;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_refresh_token_replaced_by') THEN
        ALTER TABLE refresh_token
            ADD CONSTRAINT fk_refresh_token_replaced_by
                FOREIGN KEY (replaced_by_id) REFERENCES refresh_token (token_id) ON DELETE SET NULL;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_refresh_token_replaced_by
    ON refresh_token (replaced_by_id) WHERE replaced_by_id IS NOT NULL;

COMMENT ON COLUMN refresh_token.rotated_at IS
    'When this row was rotated into replaced_by_id (BE-406). NULL = never rotated (also revoked by logout/reset/limit).';
COMMENT ON COLUMN refresh_token.replaced_by_id IS
    'Successor issued by the rotation of this row (BE-406); the same successor is returned within the grace window.';
