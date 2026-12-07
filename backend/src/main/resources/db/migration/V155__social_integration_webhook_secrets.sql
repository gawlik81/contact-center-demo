-- =============================================================================
-- V155__social_integration_webhook_secrets.sql
-- BE-299: Meta webhook authenticity (Facebook / Instagram / WhatsApp) - per-integration secrets.
--
-- WHY: /api/webhooks/{facebook,instagram,whatsapp} did not verify X-Hub-Signature-256 and accepted any
-- hub.verify_token. Verification needs two per-integration secrets. Each gets its own, descriptively named
-- column (CLAUDE.md: no overloaded columns - access_token_encrypted and platform_config are NOT reused).
--
--   app_secret_encrypted    - Meta App Secret; key of HMAC SHA-256 over the RAW POST body (X-Hub-Signature-256)
--   verify_token_encrypted  - token compared (constant time) with hub.verify_token on the subscription GET
--
-- ENCRYPTION: same scheme as access_token_encrypted - application-side AES-256-GCM
-- (SocialTokenEncryptionService, key = property social.token-encryption-key), stored as BYTEA
-- [12 B IV][ciphertext + 128-bit GCM tag]. No pgcrypto, no DB-side key. Never plaintext, never logged.
--
-- Both columns are NULL-able and have no backfill: existing integrations keep working; with signature
-- validation enabled a NULL secret means the webhook is rejected (application decision, not a DB constraint).
-- ADD COLUMN of a nullable column without DEFAULT is a catalog-only change (no table rewrite); SET LOCAL
-- lock_timeout (10 s, as in V129/V150/V151/V154) aborts instead of queueing live traffic behind a lock.
-- No RLS change: V012/V041 policies + V125 FORCE RLS are table-level and cover new columns.
-- No index: lookups are by (platform, page_id), already served by uq_social_integration_global_platform_page (V092).
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE social_integration
    ADD COLUMN IF NOT EXISTS app_secret_encrypted   BYTEA,
    ADD COLUMN IF NOT EXISTS verify_token_encrypted BYTEA;

COMMENT ON COLUMN social_integration.app_secret_encrypted IS
    'BE-299: Meta App Secret zaszyfrowany aplikacyjnie AES-256-GCM (jak access_token_encrypted; format IV12B||ciphertext+tag). Klucz HMAC SHA-256 weryfikujacy X-Hub-Signature-256 na webhookach POST. NULL = brak sekretu (webhook odrzucany przy wlaczonej walidacji). Nigdy plaintext, nigdy w logach.';
COMMENT ON COLUMN social_integration.verify_token_encrypted IS
    'BE-299: token weryfikacyjny subskrypcji webhooka (hub.verify_token) zaszyfrowany aplikacyjnie AES-256-GCM (jak access_token_encrypted; format IV12B||ciphertext+tag). NULL = brak tokenu (GET verify odrzucany). Nigdy plaintext, nigdy w logach.';
