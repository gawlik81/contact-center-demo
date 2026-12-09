-- =============================================================================
-- V157__create_tenant_voicebot_config.sql
-- DB-109 (EPIC-35, OD-1/OD-3/OD-4/OD-11/OD-15/OD-16): konfiguracja voicebota ElevenLabs PER TENANT.
--
-- Osobna tabela, NIE rozszerzenie tenant_ai_config (V064: dostawca LLM do podsumowan; uzycie jej kolumn dla
-- ElevenLabs = przeciazenie kolumn). Wzorzec jak tenant_ai_config/tenant_twilio_config: jeden wiersz na tenanta,
-- RLS po tenant_id, sekrety szyfrowane aplikacyjnie (EncryptedStringConverter, AES-256-GCM).
--
-- SEKRETY (nigdy nie eksponowac przez REST/logi/audyt):
--   api_key_encrypted         - klucz API konta ElevenLabs tenanta (OD-1: konto per tenant), szyfrowany.
--   webhook_secret_encrypted  - sekret post-call webhooka generowany przez ElevenLabs; potrzebny jawnie do HMAC,
--                               wiec szyfrowany; NULLABLE (powstaje po reszcie konfiguracji).
--   tool_secret_sha256        - SHA-256 sekretu narzedzi (escalate) generowanego przez serwer i pokazywanego raz;
--                               sekret jawny NIE jest przechowywany (wysoka entropia, tylko porownanie).
--   tool_secret_previous_sha256 + tool_secret_previous_expires_at - okno przejsciowe rotacji (24 h, OD-11),
--                               bo zmiana naglowka w agencie ElevenLabs nie jest atomowa.
--
-- region (BE-318): region konta ElevenLabs jest atrybutem konta/klucza API (US, EU, IN, SG); platforma wyprowadza z niego
-- adres bazowy API, tenant nigdy nie wpisuje URL (SSRF, OD-10). DEFAULT 'US' - import PoC i istniejace przeplywy dzialaja bez zmian.
-- Sekret webhooka: brak ograniczenia formatu w bazie (ElevenLabs nie dokumentuje formatu).
--
-- max_concurrent_calls (OD-4): NULL = bez limitu tenanta (obowiazuje sufit platformy), 0 = bot wstrzymany,
-- N > 0 = limit rozmow rownoleglych. Gorna granica (1000) jest walidowana w warstwie aplikacji (BE-321),
-- nie w bazie - zmiana granicy nie wymaga migracji. Liczniki sesji zyja w Redis (BE-327), nie tutaj.
--
-- Dwie warstwy przelacznikow (OD-3): tenant.ai_agents_enabled (V156, platforma) oraz enabled (administrator tenanta).
-- Audyt zmian w audit_log (OD-15), bez tabeli historii; optymistyczne blokowanie przez version (@Version).
--
-- RLS: wzorzec V082/V125/V136 - GUC app.current_tenant_id (V090 ujednolicil nazwe; app.tenant_id z V064 jest historyczne),
-- USING + WITH CHECK, ENABLE + FORCE. GRANT SELECT/INSERT/UPDATE/DELETE dla app_user wynika z ALTER DEFAULT PRIVILEGES
-- wlasciciela (V012) - jawny GRANT zbedny, nie jest to tabela partycjonowana.
-- Brak is_deleted: wiersz to singleton konfiguracji tenanta (jak tenant_ai_config/V136), nie encja biznesowa -
-- twardy DELETE (BE-321, OD-16: twarde usuniecie sekretow) i CASCADE z tenant; soft-delete trzymalby sekrety.
-- Brak triggera updated_at (jak V136/V051): updated_at ustawia aplikacja.
-- updated_by: FK do app_user ON DELETE SET NULL jak w V136 (literowka/obcy UUID odrzucone, usuniecie uzytkownika nie blokuje).
-- Idempotencja: CREATE TABLE IF NOT EXISTS pomija tworzenie, gdy tabela istnieje (nie naprawia rozjazdu ksztaltu);
-- polityka i FORCE sa odtwarzane. Test ponownie stosuje SQL migracji.
-- GUC: polityka identyczna z rodzenstwem (bez NULLIF) - na polaczeniu, ktore wczesniej ustawilo GUC, odczyt bez ponownego
-- ustawienia daje 22P02 (''::uuid), nie 0 wierszy (fail-closed). Kazda sciezka (webhook/tool) musi ustawic GUC przed odczytem.
-- Indeksy: UNIQUE (tenant_id) obsluguje jedyny wzorzec dostepu (odczyt po tenantId z kontekstu/adresu webhooka) -
-- dodatkowy indeks bylby zbedny.
-- =============================================================================

SET LOCAL lock_timeout = '10s';

CREATE TABLE IF NOT EXISTS tenant_voicebot_config (
    id                              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id                       UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,

    provider                        VARCHAR(30) NOT NULL DEFAULT 'ELEVENLABS',
    region                          VARCHAR(2) NOT NULL DEFAULT 'US',
    enabled                         BOOLEAN NOT NULL DEFAULT FALSE,

    agent_id                        VARCHAR(100),
    api_key_encrypted               TEXT,
    webhook_secret_encrypted        TEXT,

    tool_secret_sha256              BYTEA,
    tool_secret_rotated_at          TIMESTAMPTZ,
    tool_secret_previous_sha256     BYTEA,
    tool_secret_previous_expires_at TIMESTAMPTZ,

    max_concurrent_calls            INTEGER,

    version                         BIGINT NOT NULL DEFAULT 0,
    updated_by                      UUID REFERENCES app_user(user_id) ON DELETE SET NULL,
    created_at                      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at                      TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_tenant_voicebot_config UNIQUE (tenant_id),
    CONSTRAINT chk_tvc_provider CHECK (provider IN ('ELEVENLABS')),
    CONSTRAINT chk_tvc_region CHECK (region IN ('US', 'EU', 'IN', 'SG')),
    CONSTRAINT chk_tvc_max_concurrent_calls CHECK (max_concurrent_calls IS NULL OR max_concurrent_calls >= 0),
    CONSTRAINT chk_tvc_tool_secret_len CHECK (tool_secret_sha256 IS NULL OR octet_length(tool_secret_sha256) = 32),
    CONSTRAINT chk_tvc_tool_secret_prev_len
        CHECK (tool_secret_previous_sha256 IS NULL OR octet_length(tool_secret_previous_sha256) = 32),
    -- para poprzedni skrot <-> data wygasniecia: oba albo zadne (skrot bez terminu = wieczne okno rotacji)
    CONSTRAINT chk_tvc_tool_secret_prev_pair
        CHECK ((tool_secret_previous_sha256 IS NULL) = (tool_secret_previous_expires_at IS NULL)),
    -- okno rotacji ma sens tylko przy istniejacym aktualnym skrocie i rozni sie od niego (rotacja no-op = blad)
    CONSTRAINT chk_tvc_tool_secret_prev_needs_current
        CHECK (tool_secret_previous_sha256 IS NULL OR tool_secret_sha256 IS NOT NULL),
    CONSTRAINT chk_tvc_tool_secret_prev_differs
        CHECK (tool_secret_previous_sha256 IS NULL OR tool_secret_previous_sha256 <> tool_secret_sha256),
    -- aktualny skrot <-> moment jego wygenerowania (UI "ostatnia rotacja"): oba albo zadne
    CONSTRAINT chk_tvc_tool_secret_rotated_pair
        CHECK ((tool_secret_sha256 IS NULL) = (tool_secret_rotated_at IS NULL)),
    -- puste/biale wartosci nie licza sie jako konfiguracja
    CONSTRAINT chk_tvc_agent_id_not_blank CHECK (agent_id IS NULL OR btrim(agent_id) <> ''),
    CONSTRAINT chk_tvc_api_key_not_blank CHECK (api_key_encrypted IS NULL OR btrim(api_key_encrypted) <> ''),
    -- spojnosc egzekwowana przez baze: wlaczony bot ma agenta, klucz i tool secret
    CONSTRAINT chk_tvc_enabled_requires_complete
        CHECK (NOT enabled OR (agent_id IS NOT NULL AND api_key_encrypted IS NOT NULL AND tool_secret_sha256 IS NOT NULL))
);

ALTER TABLE tenant_voicebot_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_voicebot_config FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS tenant_voicebot_config_isolation ON tenant_voicebot_config;
CREATE POLICY tenant_voicebot_config_isolation ON tenant_voicebot_config
    USING      (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid)
    WITH CHECK (tenant_id = current_setting('app.current_tenant_id', TRUE)::uuid);

COMMENT ON TABLE tenant_voicebot_config IS
    'Konfiguracja voicebota (ElevenLabs) PER TENANT, jeden wiersz na tenanta (EPIC-35, DB-109). ZAWIERA SEKRETY: api_key_encrypted, webhook_secret_encrypted (szyfrowane aplikacyjnie) oraz skroty tool_secret_*_sha256 - nigdy nie eksponowac przez REST, logi ani audyt. Efektywna dostepnosc = tenant.ai_agents_enabled AND enabled AND konfiguracja kompletna. Nie mylic z tenant_ai_config (dostawca LLM do podsumowan). Puste klucze odrzuca aplikacja PRZED szyfrowaniem (baza widzi tylko szyfrogram).';
COMMENT ON COLUMN tenant_voicebot_config.provider IS
    'Dostawca voicebota. Dzis tylko ELEVENLABS (CHECK); kolejny dostawca = nowa migracja rozszerzajaca CHECK.';
COMMENT ON COLUMN tenant_voicebot_config.region IS
    'Region konta ElevenLabs (US, EU, IN, SG) - atrybut konta/klucza API. Platforma wyprowadza z niego adres bazowy API; tenant nie podaje URL. Domyslnie US.';
COMMENT ON COLUMN tenant_voicebot_config.enabled IS
    'Przelacznik ADMINA TENANTA (druga warstwa). Pierwsza warstwa to uprawnienie platformy tenant.ai_agents_enabled. TRUE wymaga agent_id, api_key_encrypted i tool_secret_sha256 (CHECK).';
COMMENT ON COLUMN tenant_voicebot_config.agent_id IS
    'Identyfikator agenta ElevenLabs (jeden agent na tenanta). Nie jest sekretem.';
COMMENT ON COLUMN tenant_voicebot_config.api_key_encrypted IS
    'SEKRET: klucz API konta ElevenLabs tenanta, AES-256-GCM przez EncryptedStringConverter. Nigdy nie eksponowac plaintext (REST zwraca tylko maske). UWAGA: pusty/bialy klucz musi odrzucic APLIKACJA PRZED szyfrowaniem - po zaszyfrowaniu (base64 IV+ciphertext+tag) CHECK chk_tvc_api_key_not_blank go nie zlapie.';
COMMENT ON COLUMN tenant_voicebot_config.webhook_secret_encrypted IS
    'SEKRET: sekret post-call webhooka (HMAC) wygenerowany przez ElevenLabs, szyfrowany aplikacyjnie. NULL = nieustawiony (post-call odrzucany do czasu ustawienia).';
COMMENT ON COLUMN tenant_voicebot_config.tool_secret_sha256 IS
    'SEKRET (skrot): SHA-256 (32 bajty) sekretu narzedzi escalate generowanego przez serwer i pokazywanego raz. Jawny sekret nie jest przechowywany; skrotu nie da sie odszyfrowac - zmiana modelu wymaga nowej kolumny.';
COMMENT ON COLUMN tenant_voicebot_config.tool_secret_rotated_at IS
    'Moment ostatniego wygenerowania/rotacji tool secret (informacja dla UI, nie sekret).';
COMMENT ON COLUMN tenant_voicebot_config.tool_secret_previous_sha256 IS
    'SEKRET (skrot): poprzedni SHA-256 tool secret, wazny do tool_secret_previous_expires_at (okno przejsciowe rotacji, 24 h). Para z tool_secret_previous_expires_at (CHECK).';
COMMENT ON COLUMN tenant_voicebot_config.tool_secret_previous_expires_at IS
    'Koniec okna przejsciowego rotacji: po tym momencie poprzedni skrot nie jest akceptowany.';
COMMENT ON COLUMN tenant_voicebot_config.max_concurrent_calls IS
    'Limit rozmow rownoleglych przekazywanych do bota. NULL = bez limitu tenanta (obowiazuje sufit platformy), 0 = bot wstrzymany (wszystko do kolejki), N > 0 = limit. Gorna granica 1000 walidowana w aplikacji. Licznik aktywnych sesji jest w Redis (BE-327).';
COMMENT ON COLUMN tenant_voicebot_config.version IS
    'Optymistyczne blokowanie (@Version) - dwoch administratorow nie nadpisze sobie zmian (OD-15).';
COMMENT ON COLUMN tenant_voicebot_config.updated_by IS
    'Uzytkownik, ktory ostatnio zmienil konfiguracje; NULL po usunieciu uzytkownika (FK ON DELETE SET NULL, jak V136).';
