-- =============================================================================
-- BE-317 (obserwacja w BE-310): czy w oknie testow powstaly kontakty z tym samym CallSid
-- (ponowione /voice od Twilio). TYLKO ODCZYT. Wynik: liczba kontaktow na CallSid > 1,
-- bez numerow telefonow (CallSid pokazany skrotem: 6 pierwszych znakow md5).
--
--   docker exec -i cc-postgres psql -U ccapp -d contact_center -X -v ON_ERROR_STOP=1 \
--     -v tenant='<UUID tenanta PoC>' -v since='2026-12-10 08:00+00' -v until='2026-12-10 20:00+00' \
--     < scripts/poc-eval/poc-eval-duplicate-callsid.sql
--
-- Rola z BYPASSRLS (patrz poc-eval-export.sql). Brak wierszy = brak duplikatow w oknie.
-- =============================================================================
SET default_transaction_read_only = on;
SET TIME ZONE 'UTC';

SELECT left(md5(c.channel_metadata->>'sip_call_id'), 6) AS callsid_hash,
       count(*)                                         AS contacts,
       string_agg(c.status::text, ',' ORDER BY c.started_at) AS statuses,
       min(c.started_at)                                AS first_started_at
FROM contact c
WHERE c.tenant_id = :'tenant'::uuid
  AND c.started_at >= :'since'::timestamptz
  AND c.started_at <  :'until'::timestamptz
  AND c.channel_metadata->>'sip_call_id' IS NOT NULL
GROUP BY c.channel_metadata->>'sip_call_id'
HAVING count(*) > 1
ORDER BY first_started_at;
