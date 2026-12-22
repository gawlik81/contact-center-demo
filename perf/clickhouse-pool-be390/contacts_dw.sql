-- contacts_dw as in dw/migrations/V001 (without the materialized views from V002/V003)
CREATE TABLE contacts_dw (
    contact_id UUID, tenant_id UUID, agent_id UUID,
    queue_id UUID DEFAULT toUUID('00000000-0000-0000-0000-000000000000'),
    campaign_id UUID DEFAULT toUUID('00000000-0000-0000-0000-000000000000'),
    started_at DateTime64(3, 'UTC'), ended_at Nullable(DateTime64(3, 'UTC')),
    contact_date Date MATERIALIZED toDate(started_at), contact_year_month UInt32 MATERIALIZED toYYYYMM(started_at),
    channel LowCardinality(String), direction LowCardinality(String), status LowCardinality(String),
    disposition_code LowCardinality(String) DEFAULT '',
    duration_seconds Nullable(Int32), wait_time_seconds Nullable(Int32),
    updated_at DateTime64(3, 'UTC') DEFAULT now64()
) ENGINE = ReplacingMergeTree(updated_at) PARTITION BY toYYYYMM(started_at) ORDER BY (tenant_id, contact_id) SETTINGS index_granularity = 8192;
