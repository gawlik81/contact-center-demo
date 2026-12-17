-- =============================================================================
-- V163__contact_sip_call_id_index.sql
-- BE-317: contact of a voice call is looked up by (tenant, Twilio Call SID) on every /voice, status callback and
-- recording webhook (ContactRepository#findContactIdByCallSid), and, since BE-317, under an advisory lock. Without an
-- index each lookup scanned the whole contact table. A unique index is not possible: contact is partitioned by
-- started_at, so uniqueness is enforced by the advisory lock instead.
--
-- Created on the partitioned parent (propagates to every partition, also future ones); CONCURRENTLY is not allowed
-- there, hence the short lock_timeout (as V159). The expression is exactly the one the queries use, and the partial
-- predicate is implied by their "= :callSid" (strict comparison), so the planner can use the index.
-- =============================================================================

-- Rollback (manual; Flyway Community has no undo): DROP INDEX IF EXISTS idx_contact_tenant_sip_call_id;
--
-- Deployment note: CREATE INDEX on the partitioned parent builds every partition inside one transaction and holds a
-- SHARE lock on each partition for the whole build (reads continue, writes to the contact table wait). Deploy
-- off-peak. For a large contact table use the online variant instead: CREATE INDEX ... ON ONLY contact (...) (an
-- invalid parent index), then per partition CREATE INDEX CONCURRENTLY and ALTER INDEX parent ATTACH PARTITION child;
-- the parent becomes valid once all partitions are attached.

SET LOCAL lock_timeout = '10s';

CREATE INDEX IF NOT EXISTS idx_contact_tenant_sip_call_id
    ON contact (tenant_id, (channel_metadata->>'sip_call_id'))
    WHERE channel_metadata->>'sip_call_id' IS NOT NULL;
