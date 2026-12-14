---
name: project-be346-gdpr-bot-data
description: BE-346 V160 - anonymize_customer czysci klucze bota z contact_event.metadata, export_customer_data zwraca handover_data i bot_stage_data
metadata:
  type: project
---

V160 redefiniuje anonymize_customer (V158 + krok contact_event, licznik `contact_event_bot_data`) i export_customer_data (V146 + `handover_data`, `bot_stage_data`). Klucze usuwane: handoff_reason, handoff_summary, collected_data, escalate_keys (bez filtra stage, bez ctid, bez ograniczenia started_at). ZIP w GdprServiceImpl dostal handover_data.json i bot_stage_data.json. Test: GdprBotDataIntegrationTest (rola NOBYPASSRLS przez PostgresTestDatabase).

**Why:** art. 17/15; dane przezywaly anonimizacje. Retencja metadanych (CONTACT_INTERACTIONS vs TRANSCRIPTS) to otwarta decyzja wlasciciela (pkt 3), nie zmieniana.

**How to apply:** kolejna zmiana funkcji RODO startuje z V160 (nie V158/V146); dowod "nic poza dodatkami" = diff z poprzednia definicja (same linie `>`).
