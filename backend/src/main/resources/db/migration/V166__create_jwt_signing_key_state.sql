-- =============================================================================
-- V166__create_jwt_signing_key_state.sql
-- BE-385: fingerprint (SHA-256 of the PUBLIC key, hex) of the JWT signing key the database last saw.
--
-- WHY: replacing the RS256 key pair invalidates access tokens, but refresh tokens are opaque rows in
-- refresh_token that do not depend on the key, so a client would silently get a new session. At every start the
-- application compares the fingerprint of the configured key with this row and, when it differs, revokes ALL
-- refresh tokens in the same transaction that records the new fingerprint.
--
-- Platform-wide (one row per key name), no tenant_id, no RLS: it describes the installation, not a tenant.
-- Holds a hash of public data only; key material never reaches the database. The application role reads, inserts
-- and updates; deleting the row is a manual operator action (the next start then treats the key as new and revokes
-- every session, which is the safe side).
-- =============================================================================

CREATE TABLE jwt_signing_key_state (
    key_name                VARCHAR(64)  NOT NULL PRIMARY KEY,
    public_key_fingerprint  VARCHAR(64)  NOT NULL
        CONSTRAINT chk_jwt_signing_key_fingerprint CHECK (public_key_fingerprint ~ '^[0-9a-f]{64}$'),
    changed_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

REVOKE ALL ON jwt_signing_key_state FROM PUBLIC;

-- Same pattern as V149/V165: cc_app is granted only where the role exists, no role is created here.
DO $$
DECLARE
    r TEXT;
BEGIN
    FOREACH r IN ARRAY ARRAY['app_user', 'cc_app'] LOOP
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
            EXECUTE format('REVOKE DELETE ON TABLE jwt_signing_key_state FROM %I', r);
            EXECUTE format('GRANT SELECT, INSERT, UPDATE ON TABLE jwt_signing_key_state TO %I', r);
        END IF;
    END LOOP;
END
$$;

COMMENT ON TABLE jwt_signing_key_state IS
    'BE-385: SHA-256 fingerprint of the public JWT signing key last used with this database. A different key at start revokes all refresh tokens.';
