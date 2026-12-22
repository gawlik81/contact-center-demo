-- =============================================================================
-- V169__create_idempotency_key.sql
-- BE-391: generic idempotency keys for non-idempotent HTTP operations (first user:
-- POST /api/email/messages/outbound; SMS BE-368 reuses it with another `operation`).
--
-- One row = one (tenant, user, operation, client key). The row is inserted BEFORE the side effect
-- (INSERT ... ON CONFLICT), so two parallel requests with the same key cannot both pass: the primary key
-- decides, on any application instance. No in-memory lock.
--
-- state: IN_PROGRESS     side effect started (or the instance died meanwhile)
--        COMPLETED       side effect done, response_ref points at the result
--        OUTCOME_UNKNOWN side effect may or may not have happened (e.g. SMTP error after the data was sent);
--                        never retried silently
--
-- No PII: request_hash is SHA-256 of the request, response_ref holds ids only (e.g. message id + partition key).
-- Rows are short-lived: expires_at (TTL set by the application, default 24 h); an expired row is reusable at once
-- and the nightly job IdempotencyKeyPurgeJob deletes it (per tenant, because of RLS).
-- =============================================================================

SET LOCAL lock_timeout = '10s';

CREATE TABLE idempotency_key (
    tenant_id       UUID         NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    user_id         UUID         NOT NULL REFERENCES app_user(user_id) ON DELETE CASCADE,
    operation       VARCHAR(64)  NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    state           VARCHAR(16)  NOT NULL,
    response_ref    JSONB,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (tenant_id, user_id, operation, idempotency_key),
    CONSTRAINT chk_idempotency_key_state CHECK (state IN ('IN_PROGRESS', 'COMPLETED', 'OUTCOME_UNKNOWN'))
);

-- Purge: per tenant, oldest first.
CREATE INDEX idx_idempotency_key_tenant_expires ON idempotency_key (tenant_id, expires_at);

ALTER TABLE idempotency_key ENABLE ROW LEVEL SECURITY;
ALTER TABLE idempotency_key FORCE ROW LEVEL SECURITY;

CREATE POLICY idempotency_key_isolation ON idempotency_key
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON idempotency_key TO app_user;

COMMENT ON TABLE idempotency_key IS
    'BE-391: idempotency keys (Idempotency-Key header) per tenant + user + operation. No PII: request hash and result reference only. Short-lived (expires_at).';
COMMENT ON COLUMN idempotency_key.operation IS 'Operation name, e.g. EMAIL_OUTBOUND; one namespace of keys per operation.';
COMMENT ON COLUMN idempotency_key.request_hash IS 'SHA-256 (hex) of the canonical request; the same key with another hash is refused (409).';
COMMENT ON COLUMN idempotency_key.state IS 'IN_PROGRESS | COMPLETED | OUTCOME_UNKNOWN (the side effect may have happened; not retried silently).';
COMMENT ON COLUMN idempotency_key.response_ref IS 'Reference to the first result (ids only), used to replay it; set when COMPLETED.';
