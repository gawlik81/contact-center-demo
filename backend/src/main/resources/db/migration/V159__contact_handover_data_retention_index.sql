-- =============================================================================
-- V159__contact_handover_data_retention_index.sql
-- BE-345: contact_handover_data (V158) follows the TRANSCRIPTS retention category (owner decision 2026-12-13), by
-- captured_at. Index for the per-tenant count and batched purge (as V089 does for contact_transcription).
-- =============================================================================

SET LOCAL lock_timeout = '10s';

CREATE INDEX IF NOT EXISTS idx_contact_handover_data_tenant_captured
    ON contact_handover_data (tenant_id, captured_at);
