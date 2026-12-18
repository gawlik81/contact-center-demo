-- =============================================================================
-- V165__create_app_encryption_key_canary.sql
-- BE-375: a known constant encrypted with app.encryption.secret, written once by the
-- application. At every start it proves that the configured key is the one this
-- database was initialised with, independently of how many accounts use MFA.
--
-- Platform-wide (one row per application key), no tenant_id, no RLS. The row holds
-- ciphertext only; the key never reaches the database. The application role may
-- read and insert; changing or deleting the row is a manual operator action.
-- =============================================================================

CREATE TABLE app_encryption_key_canary (
    key_name    VARCHAR(64)  NOT NULL PRIMARY KEY,
    ciphertext  TEXT         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

REVOKE ALL ON app_encryption_key_canary FROM PUBLIC;

-- Same pattern as V149: cc_app is granted only where the role exists, no role is created here.
DO $$
DECLARE
    r TEXT;
BEGIN
    FOREACH r IN ARRAY ARRAY['app_user', 'cc_app'] LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
            EXECUTE format('REVOKE UPDATE, DELETE ON TABLE app_encryption_key_canary FROM %I', r);
            EXECUTE format('GRANT SELECT, INSERT ON TABLE app_encryption_key_canary TO %I', r);
        END IF;
    END LOOP;
END
$$;

COMMENT ON TABLE app_encryption_key_canary IS
    'BE-375: key check of app.encryption.secret (AES-256-GCM of a fixed text). Delete the row only when the configured key is intentionally a new one.';
