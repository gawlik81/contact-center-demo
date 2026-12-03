-- =============================================================================
-- V154__scheduled_callback_failed_status.sql
-- DB-105 (BE-237): allow status 'FAILED' on scheduled_callback.
--
-- WHY: V032 limited chk_scheduled_callback_status to PENDING/PROCESSING/COMPLETED/CANCELLED, but
-- ScheduledCallbackExecutor already writes FAILED on telephony / unexpected errors (the UPDATE violated the CHECK),
-- and the BE-237 reaper sets FAILED for callbacks stuck in PROCESSING without a contact
-- (decision: never risk a second call to the customer -> terminal FAILED, no automatic retry).
--
--   PENDING     - waiting for scheduled_at
--   PROCESSING  - claimed by the executor, call being placed
--   COMPLETED   - call placed / handled
--   CANCELLED   - cancelled by agent/supervisor
--   FAILED      - terminal: telephony/unexpected error or orphaned PROCESSING reaped (NOT retried automatically)
--
-- Only widens the allowed set: every existing row already satisfies the new CHECK.
-- ADD CONSTRAINT scans the (small) table under ACCESS EXCLUSIVE; SET LOCAL lock_timeout (10 s, the same value as
-- V129/V150/V151) aborts the migration instead of queueing live traffic behind a lock it cannot get.
-- No index/RLS change: partial indexes filter on status = 'PENDING' only; FAILED rows are not touched by them.
-- =============================================================================

SET LOCAL lock_timeout = '10s';

ALTER TABLE scheduled_callback
    DROP CONSTRAINT IF EXISTS chk_scheduled_callback_status;

ALTER TABLE scheduled_callback
    ADD CONSTRAINT chk_scheduled_callback_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'CANCELLED', 'FAILED'));
