-- =============================================================================
-- V161__refresh_token_mfa_verified.sql
-- DB-124 (source for BE-347): TOTP state of a login session (refresh-token family).
--
-- WHY: /refresh always issued mfaVerified=false, so once MFA is enforced an agent with MFA would have
-- to enter a TOTP code every access-token TTL. The state must live with the family (session_id, V152):
-- set to TRUE after a successful POST /api/auth/mfa/verify, inherited by every rotation.
--
-- Deliberately a NEW, descriptively named column (no overloading of existing ones).
--
-- DEFAULT FALSE + NOT NULL: existing rows become FALSE ON PURPOSE. Until now no session was ever really
-- verified (the web client skipped the TOTP step), so sessions of MFA accounts existing at deploy time
-- must prove the second factor again at their next refresh. With a constant DEFAULT, ADD COLUMN is a
-- metadata-only change (PostgreSQL 11+), no table rewrite.
--
-- ROLLING DEPLOY: old instances insert rows without this column; the DEFAULT makes them FALSE (unverified),
-- which is the safe side. No trigger, no index (read together with the row found by token_hash),
-- RLS/ACL unchanged (ADD COLUMN keeps them).
--
-- Idempotent (ADD COLUMN IF NOT EXISTS). Short lock_timeout: ADD COLUMN needs a brief ACCESS EXCLUSIVE lock.
-- =============================================================================

SET LOCAL lock_timeout = '5s';

ALTER TABLE refresh_token
    ADD COLUMN IF NOT EXISTS mfa_verified BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN refresh_token.mfa_verified IS
    'TRUE = the login session (family session_id) has passed TOTP; inherited on rotation (DB-124, BE-347). '
    'Existing rows are FALSE on purpose: those sessions were never really verified.';
