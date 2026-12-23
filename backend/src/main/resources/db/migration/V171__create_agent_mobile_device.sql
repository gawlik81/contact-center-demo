-- =============================================================================
-- V171__create_agent_mobile_device.sql
-- DB-125 (EPIC-36, plan sekcja 5): rejestr urzadzen mobilnych agenta, kanal glosowy agenta (app_user.voice_endpoint)
-- oraz flaga mobilna per tenant (tenant.mobile_app_enabled, mitygacja R36-02).
--
-- agent_mobile_device: tabela tenant-scoped, RLS ENABLE + FORCE, USING + WITH CHECK (wzor V157/V169, z NULLIF - fail-closed
-- bez bledu 22P02 na polaczeniu, ktore wczesniej ustawilo GUC). GRANT dla app_user jawnie (jak V169; tabela nie jest
-- partycjonowana). Brak tokenow push i jakichkolwiek sekretow: token urzadzenia SDK rejestruje bezposrednio w Twilio
-- (plan sekcja 5), tabela to rejestr urzadzen. Kolumny na token dojda dopiero z wlasnym kanalem push (Q-5).
--
-- Wazność urzadzenia wynika z zywej rodziny refresh (ADR-18, BE-350): auth_session_id laczy sie z refresh_token.session_id
-- (wiersze sprzed V152 maja session_id NULL: rodzina = token_id). refresh_token jest tabela globalna bez RLS, dlatego
-- BEZ klucza obcego (relacja logiczna; cykl zycia rodziny jest niezalezny od wiersza urzadzenia). revoked_at/revoke_reason
-- ustawiaja haki i leniwe sprzatanie, ale poprawnosc nie moze od nich zalezec.
--
-- Unikaty:
--   uq_amd_tenant_installation_user  (tenant_id, installation_id, user_id): jeden wiersz na pare instalacja+uzytkownik
--                                     (reaktywacja po uniewaznieniu = UPDATE tego samego wiersza); wspoldzielony telefon
--                                     = ten sam installation_id u wielu uzytkownikow; prefiks (tenant_id, installation_id)
--                                     obsluguje tez uniewaznianie wszystkich wierszy instalacji.
--   uq_amd_one_active_per_user       (tenant_id, user_id) WHERE revoked_at IS NULL: jedno aktywne urzadzenie na agenta.
-- Indeks idx_amd_auth_session: uniewaznianie urzadzenia przy zamknieciu sesji (SessionCloseReason) po rodzinie refresh.
--
-- platform: w v1 jedyna wartosc ANDROID (iOS rozszerzy CHECK osobna migracja, plan sekcja 18); BEZ push_environment.
-- user_id: ON DELETE CASCADE (usuniecie uzytkownika/RODO czysci urzadzenia; dezaktywacja = unieważnienie w BE-350).
--
-- app_user.voice_endpoint: WEB (domyslnie) | MOBILE; istniejacy uzytkownicy = WEB. voice_endpoint_changed_at NULL do
-- pierwszej zmiany. Stala wartosc domyslna nie przepisuje tabeli (PostgreSQL 11+).
-- tenant.mobile_app_enabled: BOOLEAN NOT NULL DEFAULT FALSE; tabela tenant jest globalna (klasa GLOBAL, bez RLS), flage
-- ustawia tylko SUPER_ADMIN (BE-351). Brak backfillu TRUE.
--
-- Swiadome odstepstwo od niezmiennika projektu (is_deleted / created_at / updated_at): agent_mobile_device NIE ma
-- is_deleted ani updated_at, a created_at zastepuje registered_at. Cykl zycia niosa registered_at / last_seen_at /
-- revoked_at: wiersze sa uniewazniane (revoked_at), nie usuwane miekko; twarde usuwanie wylacznie retencyjne.
-- Ta sama zasada co przy idempotency_key (V169).
--
-- voice_identity: tylko znaki dozwolone przez Twilio Voice (alfanumeryczne i _, max 121), CHECK chk_amd_voice_identity.
-- Format mobilny (ADR-18): agent_<userId bez myslnikow>_<8 znakow instalacji>; web (agent-{userId}) tu nie trafia.
-- =============================================================================

SET LOCAL lock_timeout = '10s';

CREATE TABLE agent_mobile_device (
    device_id        UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id        UUID         NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    user_id          UUID         NOT NULL REFERENCES app_user(user_id) ON DELETE CASCADE,
    installation_id  UUID         NOT NULL,
    platform         VARCHAR(16)  NOT NULL,
    voice_identity   VARCHAR(128) NOT NULL,
    auth_session_id  UUID,
    app_version      VARCHAR(32),
    os_version       VARCHAR(32),
    device_model     VARCHAR(128),
    registered_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    last_seen_at     TIMESTAMPTZ,
    revoked_at       TIMESTAMPTZ,
    revoke_reason    VARCHAR(32),
    CONSTRAINT chk_amd_platform CHECK (platform IN ('ANDROID')),
    CONSTRAINT chk_amd_revoke_pair CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL)),
    CONSTRAINT chk_amd_voice_identity CHECK (voice_identity ~ '^[A-Za-z0-9_]{1,121}$'),
    CONSTRAINT uq_amd_tenant_installation_user UNIQUE (tenant_id, installation_id, user_id)
);

CREATE UNIQUE INDEX uq_amd_one_active_per_user
    ON agent_mobile_device (tenant_id, user_id) WHERE revoked_at IS NULL;

CREATE INDEX idx_amd_auth_session
    ON agent_mobile_device (tenant_id, auth_session_id) WHERE auth_session_id IS NOT NULL AND revoked_at IS NULL;

ALTER TABLE agent_mobile_device ENABLE ROW LEVEL SECURITY;
ALTER TABLE agent_mobile_device FORCE ROW LEVEL SECURITY;

CREATE POLICY agent_mobile_device_isolation ON agent_mobile_device
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON agent_mobile_device TO app_user;

-- CHECK inline w ADD COLUMN: PostgreSQL waliduje go razem z dodaniem kolumny (stala wartosc domyslna, bez osobnego
-- przebiegu ADD CONSTRAINT po calej tabeli pod ACCESS EXCLUSIVE).
ALTER TABLE app_user
    ADD COLUMN IF NOT EXISTS voice_endpoint            VARCHAR(16) NOT NULL DEFAULT 'WEB'
        CONSTRAINT chk_app_user_voice_endpoint CHECK (voice_endpoint IN ('WEB', 'MOBILE')),
    ADD COLUMN IF NOT EXISTS voice_endpoint_changed_at TIMESTAMPTZ;

ALTER TABLE tenant
    ADD COLUMN IF NOT EXISTS mobile_app_enabled BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON TABLE agent_mobile_device IS
    'DB-125: rejestr urzadzen mobilnych agenta (jedno aktywne na agenta). Bez tokenow push i sekretow - token rejestruje SDK bezposrednio w Twilio.';
COMMENT ON COLUMN agent_mobile_device.installation_id IS 'Losowy identyfikator instalacji aplikacji (UUID generowany przez aplikacje); ten sam telefon u wielu uzytkownikow = ten sam installation_id.';
COMMENT ON COLUMN agent_mobile_device.voice_identity IS 'Identity klienta Twilio Voice (client:<identity>), generowane przez backend: agent_<userId bez myslnikow>_<8 znakow instalacji>.';
COMMENT ON COLUMN agent_mobile_device.auth_session_id IS 'Rodzina refresh tokenow (claim sid) = refresh_token.session_id, a dla wierszy sprzed V152 token_id. Relacja logiczna bez FK (refresh_token jest globalna, bez RLS). Wazność urzadzenia = zywa rodzina (ADR-18).';
COMMENT ON COLUMN agent_mobile_device.revoked_at IS 'Ustawiane przez haki SessionCloseReason i leniwe sprzatanie; poprawnosc nie moze od niego zalezec (JwtKeyChangeRevocation, TTL i RefreshTokenCleanupJob nie ustawiaja).';
COMMENT ON COLUMN agent_mobile_device.revoke_reason IS 'Powod uniewaznienia (np. wartosc SessionCloseReason lub REPLACED); NOT NULL wtedy i tylko wtedy, gdy revoked_at NOT NULL.';
COMMENT ON COLUMN app_user.voice_endpoint IS 'DB-125: kanal glosowy agenta: WEB (adapter przegladarkowy, domyslnie) | MOBILE (noga client:<identity> w aplikacji mobilnej). Ostatnie swiadome przejecie wygrywa (ADR-18).';
COMMENT ON COLUMN app_user.voice_endpoint_changed_at IS 'DB-125: czas ostatniej zmiany voice_endpoint; NULL = nigdy nie zmieniany.';
COMMENT ON COLUMN tenant.mobile_app_enabled IS 'DB-125 (R36-02): flaga per tenant wlaczajaca aplikacje mobilna agenta; ustawia tylko SUPER_ADMIN (BE-351). Domyslnie FALSE, bez backfillu. Nie przenosic do tenant.config (JSONB edytowalnego przez ADMIN).';
