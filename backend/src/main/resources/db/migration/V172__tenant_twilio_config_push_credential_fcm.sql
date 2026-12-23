-- =============================================================================
-- V172__tenant_twilio_config_push_credential_fcm.sql
-- DB-126 (EPIC-36): identyfikator Push Credential FCM w koncie Twilio tenanta (BE-351).
--
-- push_credential_sid_fcm: SID poswiadczenia (identyfikator zasobu Twilio, NIE sekret) zalozonego przez platforme w
-- koncie tenanta. NULL = nie zaprowizjonowane. push_credentials_provisioned_at: czas ostatniego zalozenia/aktualizacji.
-- Sekrety wydawcy (JSON service account FCM) NIE trafiaja do bazy - zyja w secret store / env platformy.
-- Kolumny APN (push_credential_sid_apn, push_credential_sid_apn_sandbox) odlozone razem z iOS (plan sekcja 18).
-- Istniejace konfiguracje: NULL (bez backfillu). Tabela ma juz RLS (V051, FORCE od V125) - polityk nie dotykamy.
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE tenant_twilio_config
    ADD COLUMN IF NOT EXISTS push_credential_sid_fcm         VARCHAR(64),
    ADD COLUMN IF NOT EXISTS push_credentials_provisioned_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_ttc_push_credential_pair
        CHECK ((push_credential_sid_fcm IS NULL) = (push_credentials_provisioned_at IS NULL));

COMMENT ON COLUMN tenant_twilio_config.push_credential_sid_fcm IS
    'DB-126: SID Push Credential FCM (zasob Twilio, nie sekret) w koncie tenanta; NULL = niezaprowizjonowane. Sekret wydawcy nie jest przechowywany w bazie.';
COMMENT ON COLUMN tenant_twilio_config.push_credentials_provisioned_at IS
    'DB-126: czas ostatniego zalozenia/aktualizacji poswiadczenia push; NULL = nigdy.';
