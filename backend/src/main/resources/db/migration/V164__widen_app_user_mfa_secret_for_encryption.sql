-- =============================================================================
-- V164__widen_app_user_mfa_secret_for_encryption.sql
-- BE-375: app_user.mfa_secret (TOTP seed) is encrypted at rest by the application
-- (EncryptedStringConverter, AES-256-GCM, Base64(IV || ciphertext || tag)).
--
-- Schema only. The existing plaintext values are NOT encrypted here: the key lives
-- in the application and must never reach the database. The application encrypts
-- them at startup (MfaSecretEncryptionBackfill), before it accepts traffic.
--
-- Widening VARCHAR is a catalog-only change (no table rewrite).
--
-- A value of at most 32 characters (the previous column width) is legacy plaintext;
-- ciphertext is always longer (40+ characters).
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE app_user ALTER COLUMN mfa_secret TYPE VARCHAR(255);

COMMENT ON COLUMN app_user.mfa_secret IS
    'BE-375: TOTP seed (RFC 6238, Base32) encrypted by the application with AES-256-GCM (app.encryption.secret), Base64(IV12||ciphertext+tag). NULL when MFA is not configured. A value of length <= 32 is legacy plaintext waiting for the startup backfill. Never log or expose.';
