-- =============================================================================
-- BE-310 (EPIC-34): eksport danych rozmow PoC ElevenLabs do skryptu poc_eval.py
-- TYLKO ODCZYT. Skrypt nie zmienia stanu bazy.
--
-- Wynik: jedna linia JSON (tablica), jeden element na kontakt z etapem VOICEBOT
-- dostawcy ELEVENLABS w oknie czasu. NIE zawiera numerow telefonow, tresci
-- transkryptu, streszczen ani danych zebranych przez bota (tylko flagi i liczniki).
--
-- Uruchomienie (wejscie przez stdin, bez hasla - wewnatrz kontenera; wynik poza repozytorium):
--   docker exec -i cc-postgres psql -U ccapp -d contact_center -X -q -A -t -v ON_ERROR_STOP=1 \
--     -v tenant='<UUID tenanta PoC>' -v since='2026-12-10 08:00+00' -v until='2026-12-10 20:00+00' \
--     < scripts/poc-eval/poc-eval-export.sql > /tmp/poc-export.json
--
-- Czasy w UTC. Rola MUSI miec BYPASSRLS lub byc superuserem (w demo: ccapp); rola
-- aplikacyjna bez GUC app.current_tenant_id widzi 0 wierszy BEZ BLEDU:
--   SELECT rolbypassrls FROM pg_roles WHERE rolname = current_user;
-- =============================================================================
SET default_transaction_read_only = on;
SET TIME ZONE 'UTC';

WITH vb AS (
    SELECT DISTINCT ON (e.contact_id)
           e.contact_id, e.started_at, e.ended_at, e.metadata
    FROM contact_event e
    WHERE e.tenant_id = :'tenant'::uuid
      AND e.stage = 'VOICEBOT'
      AND e.metadata->>'bot_provider' = 'ELEVENLABS'
      AND e.started_at >= :'since'::timestamptz
      AND e.started_at <  :'until'::timestamptz
    ORDER BY e.contact_id, e.started_at DESC
)
SELECT COALESCE(json_agg(json_build_object(
    'contact_id',          vb.contact_id,
    'contact_status',      c.status,
    'contact_started_at',  c.started_at,
    'voicebot_started_at', vb.started_at,
    'voicebot_ended_at',   vb.ended_at,
    'queue_started_at',    (SELECT min(q.started_at) FROM contact_event q
                             WHERE q.tenant_id = :'tenant'::uuid AND q.contact_id = vb.contact_id
                               AND q.stage = 'QUEUE' AND q.started_at >= vb.started_at),
    'agent_started_at',    (SELECT min(a.started_at) FROM contact_event a
                             WHERE a.tenant_id = :'tenant'::uuid AND a.contact_id = vb.contact_id
                               AND a.stage = 'AGENT' AND a.started_at >= vb.started_at),
    'conversation_id',     vb.metadata->>'conversation_id',
    'call_duration_secs',  vb.metadata->'call_duration_secs',
    'cost',                vb.metadata->'cost',
    'termination_reason',  vb.metadata->>'termination_reason',
    'outcome',             vb.metadata->>'outcome',
    'has_handoff_reason',  COALESCE(length(btrim(vb.metadata->>'handoff_reason')), 0) > 0,
    'has_handoff_summary', COALESCE(length(btrim(vb.metadata->>'handoff_summary')), 0) > 0,
    'collected_data_keys', CASE WHEN jsonb_typeof(vb.metadata->'collected_data') = 'object'
                                THEN (SELECT count(*) FROM jsonb_object_keys(vb.metadata->'collected_data'))
                                ELSE 0 END,
    'transcript_rows',     (SELECT count(*) FROM contact_transcription t
                             WHERE t.tenant_id = :'tenant'::uuid AND t.contact_id = vb.contact_id),
    'transcript_chars',    (SELECT COALESCE(sum(length(t.content)), 0) FROM contact_transcription t
                             WHERE t.tenant_id = :'tenant'::uuid AND t.contact_id = vb.contact_id),
    'same_callsid_contacts', (SELECT count(*) FROM contact c2
                             WHERE c2.tenant_id = :'tenant'::uuid
                               AND c2.started_at >= :'since'::timestamptz - interval '1 hour'
                               AND c2.channel_metadata->>'sip_call_id' IS NOT NULL
                               AND c2.channel_metadata->>'sip_call_id' = c.channel_metadata->>'sip_call_id')
) ORDER BY vb.started_at), '[]'::json)
FROM vb
JOIN contact c ON c.tenant_id = :'tenant'::uuid AND c.contact_id = vb.contact_id
              AND c.started_at >= :'since'::timestamptz - interval '1 hour';
