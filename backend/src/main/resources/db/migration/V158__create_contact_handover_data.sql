-- =============================================================================
-- V158__create_contact_handover_data.sql
-- BE-345 (EPIC-35): data collected in the IVR and by the bot, kept for the consultant who takes the contact over.
-- ONLY the variables declared on VOICEBOT nodes (bot_input_variables, bot_variables) plus bot_reason and bot_summary;
-- the application filters before writing. Personal data.
--
-- Retention / deletion: contact is partitioned (PK contact_id + started_at), so there is no FK. An AFTER DELETE row
-- trigger on contact (cloned to every partition) removes the row on every deletion path; tenant deletion cascades.
-- Partition reclaim drops EMPTY contact partitions only.
-- GDPR Art. 17: anonymize_customer is redefined below = the V146 body plus the deletion from the new table
-- (counts key 'contact_handover_data').
-- =============================================================================

SET LOCAL lock_timeout = '10s';

CREATE TABLE contact_handover_data (
    tenant_id     UUID NOT NULL REFERENCES tenant(tenant_id) ON DELETE CASCADE,
    contact_id    UUID NOT NULL,
    ivr_variables JSONB NOT NULL DEFAULT '{}'::jsonb,
    bot_variables JSONB NOT NULL DEFAULT '{}'::jsonb,
    bot_reason    TEXT,
    bot_summary   TEXT,
    captured_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, contact_id)
);

ALTER TABLE contact_handover_data ENABLE ROW LEVEL SECURITY;
ALTER TABLE contact_handover_data FORCE ROW LEVEL SECURITY;

CREATE POLICY contact_handover_data_isolation ON contact_handover_data
    USING      (tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON contact_handover_data TO app_user;

COMMENT ON TABLE contact_handover_data IS
    'PII. IVR and voicebot data shown to the consultant after a handover (BE-345): only variables declared on VOICEBOT nodes, bot_reason, bot_summary. Deleted with the contact (trigger) and by anonymize_customer.';

CREATE FUNCTION fn_delete_contact_handover_data()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    DELETE FROM contact_handover_data
    WHERE tenant_id = OLD.tenant_id AND contact_id = OLD.contact_id;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_contact_delete_handover_data
    AFTER DELETE ON contact
    FOR EACH ROW EXECUTE FUNCTION fn_delete_contact_handover_data();

-- -----------------------------------------------------------------------------
-- anonymize_customer: V146 body + contact_handover_data (the function comment of V146 stays)
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION anonymize_customer(
    p_customer_id UUID,
    p_tenant_id   UUID,
    p_user_id     UUID DEFAULT NULL,
    p_dry_run     BOOLEAN DEFAULT FALSE
) RETURNS JSONB
LANGUAGE plpgsql
AS $$
DECLARE
    v_entity_types TEXT[];
    v_entity_ids   UUID[];
    v_contact_ids  UUID[];
    v_matched_link       BIGINT;
    v_matched_identifier BIGINT;

    v_s3_keys JSONB;

    v_n_customer               INT := 0;
    v_n_contact                INT := 0;
    v_n_callback               INT := 0;
    v_n_campaign_contact       INT := 0;
    v_n_campaign_contact_arch  INT := 0;
    v_n_transcription          INT := 0;
    v_n_ai_summary             INT := 0;
    v_n_email                  INT := 0;
    v_n_social                 INT := 0;
    v_n_contacts_dw            INT := 0;
    v_n_audit_log              INT := 0;
    v_n_handover               INT := 0;

    v_has_contacts_dw_remote_address BOOLEAN;
    v_old_value JSONB;
    v_counts    JSONB;
BEGIN
    -- ------------------------------------------------------------------
    -- Guard (code review CR-DATABASE.md DB062-01, blocker): DEFAULT FALSE
    -- chroni wylacznie POMINIETY argument, nie jawny SQL NULL -- "IF NULL
    -- THEN" w PL/pgSQL zachowuje sie jak "IF FALSE" (blok pomijany), wiec
    -- wywolanie z p_dry_run = NULL przelecialoby do rzeczywistej,
    -- nieodwracalnej mutacji zamiast bezpiecznego podgladu. Zweryfikowane
    -- dzialaniem w recenzji: SELECT anonymize_customer(id, tenant, NULL,
    -- NULL::boolean) anonimizowalo klienta i zwrocilo "dry_run": false, bez
    -- bledu. Ten sam blad klasy co guard DB061-08 -- glosne odrzucenie
    -- zamiast cichego blednego zachowania.
    -- ------------------------------------------------------------------
    IF p_dry_run IS NULL THEN
        RAISE EXCEPTION
            'anonymize_customer: p_dry_run nie moze byc NULL (uzyj TRUE albo FALSE jawnie) -- '
            'NULL bylby po cichu traktowany jak FALSE przez PL/pgSQL i wykonalby rzeczywista, '
            'nieodwracalna anonimizacje zamiast bezpiecznego podgladu (DB062-01).';
    END IF;

    -- ------------------------------------------------------------------
    -- Zbior podmiotu (D9 = A) -- RAZ, przed jakakolwiek mutacja. Istnienie
    -- klienta w tenancie jest walidowane WEWNATRZ fn_customer_subject_ids
    -- (bez filtra is_deleted -- pozwala dosanityzowac klienta juz
    -- zanonimizowanego, patrz pkt 8 naglowka V096).
    -- ------------------------------------------------------------------
    SELECT array_agg(entity_type), array_agg(entity_id),
           count(*) FILTER (WHERE matched_by = 'link'),
           count(*) FILTER (WHERE matched_by = 'identifier')
    INTO v_entity_types, v_entity_ids, v_matched_link, v_matched_identifier
    FROM fn_customer_subject_ids(p_customer_id, p_tenant_id);

    -- BE-142/V098: podzbior CONTACT z JUZ zamrozonego zbioru podmiotu, do uzycia
    -- w mask_audit_log_pii (krok 10) -- NIE wolac fn_customer_subject_ids ponownie
    -- pozniej w tej funkcji (progressive narrowing, patrz naglowek migracji).
    SELECT array_agg(eid) INTO v_contact_ids
    FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) s
    WHERE s.et = 'CONTACT';

    -- ------------------------------------------------------------------
    -- Guard DB061-08: kolizja record_id miedzy kampaniami tego samego
    -- tenanta -- wykryta PRZED jakakolwiek mutacja, w OBU trybach (dry-run
    -- tez ma prawo ostrzec zamiast pokazac mylacy podglad).
    -- ------------------------------------------------------------------
    IF EXISTS (
        SELECT 1
        FROM campaign_contact cc
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CAMPAIGN_CONTACT' AND subj.eid = cc.record_id
        WHERE cc.tenant_id = p_tenant_id
        GROUP BY cc.record_id
        HAVING count(DISTINCT cc.campaign_id) > 1
    ) THEN
        RAISE EXCEPTION
            'anonymize_customer: DB061-08 -- wiecej niz jedna kampania tenanta % dzieli ten sam record_id campaign_contact dla klienta % -- wymagana reczna interwencja, zero zmian wykonano.',
            p_tenant_id, p_customer_id;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM campaign_contact_archive cca
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CAMPAIGN_CONTACT_ARCHIVE' AND subj.eid = cca.record_id
        WHERE cca.tenant_id = p_tenant_id
        GROUP BY cca.record_id
        HAVING count(DISTINCT cca.campaign_id) > 1
    ) THEN
        RAISE EXCEPTION
            'anonymize_customer: DB061-08 -- wiecej niz jedna kampania tenanta % dzieli ten sam record_id campaign_contact_archive dla klienta % -- wymagana reczna interwencja, zero zmian wykonano.',
            p_tenant_id, p_customer_id;
    END IF;

    -- ------------------------------------------------------------------
    -- contacts_dw.remote_address istnieje dzis -- guard na przyszlosc
    -- (DB-078 planuje usuniecie kolumny). Statyczne SQL w galezi IF nizej
    -- jest planowane leniwie przez PL/pgSQL dopiero przy wykonaniu tej
    -- galezi -- gdy guard jest FALSE, ta galaz nigdy nie jest osiagana,
    -- wiec brakujaca kolumna po DB-078 nie zepsuje tej funkcji.
    -- ------------------------------------------------------------------
    SELECT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'contacts_dw' AND column_name = 'remote_address'
    ) INTO v_has_contacts_dw_remote_address;

    -- ------------------------------------------------------------------
    -- Klucze S3 -- zebrane PRZED jakimkolwiek wyzerowaniem, wspolne dla
    -- obu trybow. Naturalnie idempotentne: po pierwszym wywolaniu
    -- recording_url jest NULL i attachments = '[]', wiec drugie wywolanie
    -- zwraca pusty zbior samo z siebie (bez dodatkowego warunku).
    -- ------------------------------------------------------------------
    SELECT COALESCE(jsonb_agg(DISTINCT key ORDER BY key), '[]'::jsonb)
    INTO v_s3_keys
    FROM (
        SELECT c.recording_url AS key
        FROM contact c
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CONTACT' AND subj.eid = c.contact_id
        WHERE c.tenant_id = p_tenant_id
          AND c.recording_url IS NOT NULL AND c.recording_url <> ''
        UNION ALL
        SELECT em.eml_s3_key AS key
        FROM email_message em
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'EMAIL_MESSAGE' AND subj.eid = em.message_id
        WHERE em.tenant_id = p_tenant_id
          AND em.eml_s3_key IS NOT NULL AND em.eml_s3_key <> ''
        UNION ALL
        SELECT (att->>'s3_key') AS key
        FROM email_message em
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'EMAIL_MESSAGE' AND subj.eid = em.message_id,
             jsonb_array_elements(em.attachments) att
        WHERE em.tenant_id = p_tenant_id
          AND jsonb_typeof(att->'s3_key') = 'string' AND (att->>'s3_key') <> ''
        UNION ALL
        SELECT (att->>'s3_key') AS key
        FROM social_message sm
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'SOCIAL_MESSAGE' AND subj.eid = sm.message_id,
             jsonb_array_elements(sm.attachments) att
        WHERE sm.tenant_id = p_tenant_id
          AND jsonb_typeof(att->'s3_key') = 'string' AND (att->>'s3_key') <> ''
    ) keys;

    -- ==================================================================
    -- TRYB PODGLADU: liczy DOKLADNIE te same predykaty co mutacje nizej,
    -- ale nie zmienia zadnego wiersza i nie zapisuje audytu.
    -- ==================================================================
    IF p_dry_run THEN
        SELECT count(*) INTO v_n_contact
        FROM contact c
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CONTACT' AND subj.eid = c.contact_id
        WHERE c.tenant_id = p_tenant_id
          AND (c.remote_address IS NOT NULL OR c.notes IS NOT NULL
               OR c.recording_url IS NOT NULL OR c.channel_metadata <> '{}'::jsonb);

        SELECT count(*) INTO v_n_callback
        FROM scheduled_callback sb
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'SCHEDULED_CALLBACK' AND subj.eid = sb.callback_id
        WHERE sb.tenant_id = p_tenant_id
          AND (sb.phone <> 'ANONYMIZED' OR sb.first_name IS DISTINCT FROM 'ANONYMIZED'
               OR sb.last_name IS DISTINCT FROM 'ANONYMIZED' OR sb.notes IS NOT NULL
               OR sb.status IN ('PENDING', 'PROCESSING'));

        SELECT count(*) INTO v_n_campaign_contact
        FROM campaign_contact cc
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CAMPAIGN_CONTACT' AND subj.eid = cc.record_id
        WHERE cc.tenant_id = p_tenant_id
          AND (cc.phone IS NOT NULL OR cc.first_name IS DISTINCT FROM 'ANONYMIZED'
               OR cc.last_name IS DISTINCT FROM 'ANONYMIZED' OR cc.email IS NOT NULL
               OR cc.custom_fields <> '{}'::jsonb OR cc.status IN ('PENDING', 'NO_ANSWER', 'CALLBACK'));

        SELECT count(*) INTO v_n_campaign_contact_arch
        FROM campaign_contact_archive cca
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CAMPAIGN_CONTACT_ARCHIVE' AND subj.eid = cca.record_id
        WHERE cca.tenant_id = p_tenant_id
          AND (cca.phone IS NOT NULL OR cca.first_name IS DISTINCT FROM 'ANONYMIZED'
               OR cca.last_name IS DISTINCT FROM 'ANONYMIZED' OR cca.email IS NOT NULL
               OR cca.custom_fields <> '{}'::jsonb);

        SELECT count(*) INTO v_n_transcription
        FROM contact_transcription t
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CONTACT' AND subj.eid = t.contact_id
        WHERE t.tenant_id = p_tenant_id;

        SELECT count(*) INTO v_n_ai_summary
        FROM contact_ai_summary a
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CONTACT' AND subj.eid = a.contact_id
        WHERE a.tenant_id = p_tenant_id;

        SELECT count(*) INTO v_n_handover
        FROM contact_handover_data h
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'CONTACT' AND subj.eid = h.contact_id
        WHERE h.tenant_id = p_tenant_id;

        SELECT count(*) INTO v_n_email
        FROM email_message em
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'EMAIL_MESSAGE' AND subj.eid = em.message_id
        WHERE em.tenant_id = p_tenant_id
          AND (em.from_address <> 'anonymized@example.com' OR em.to_address <> 'anonymized@example.com'
               OR em.cc_address IS NOT NULL OR em.bcc_address IS NOT NULL
               OR em.subject IS DISTINCT FROM '[ANONYMIZED]' OR em.body_html IS NOT NULL
               OR em.body_text IS DISTINCT FROM '[Dane osobowe usuniete zgodnie z RODO Art. 17]'
               OR em.attachments <> '[]'::jsonb OR em.eml_s3_key IS NOT NULL);

        SELECT count(*) INTO v_n_social
        FROM social_message sm
        JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
          ON subj.et = 'SOCIAL_MESSAGE' AND subj.eid = sm.message_id
        WHERE sm.tenant_id = p_tenant_id
          AND (sm.content IS DISTINCT FROM '[Dane osobowe usuniete zgodnie z RODO Art. 17]'
               OR sm.attachments <> '[]'::jsonb OR sm.sender_external_id IS DISTINCT FROM 'ANONYMIZED');

        IF v_has_contacts_dw_remote_address THEN
            SELECT count(*) INTO v_n_contacts_dw
            FROM contacts_dw dw
            JOIN (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
              ON subj.et = 'CONTACT' AND subj.eid = dw.contact_id
            WHERE dw.tenant_id = p_tenant_id AND dw.remote_address IS NOT NULL;
        END IF;

        -- BE-142/V098: podglad liczby wierszy audit_log, ktore ZOSTALYBY
        -- zamaskowane -- ta sama funkcja, p_dry_run = TRUE (SELECT count, bez mutacji).
        v_n_audit_log := mask_audit_log_pii(p_customer_id, p_tenant_id, v_contact_ids, TRUE);

        v_counts := jsonb_build_object(
            'customer', 1,
            'contact', v_n_contact,
            'scheduled_callback', v_n_callback,
            'campaign_contact', v_n_campaign_contact,
            'campaign_contact_archive', v_n_campaign_contact_arch,
            'contact_transcription', v_n_transcription,
            'contact_ai_summary', v_n_ai_summary,
            'contact_handover_data', v_n_handover,
            'email_message', v_n_email,
            'social_message', v_n_social,
            'contacts_dw', v_n_contacts_dw,
            'audit_log', v_n_audit_log
        );

        RETURN jsonb_build_object(
            'dry_run', TRUE,
            'counts', v_counts,
            'matched_by_link', v_matched_link,
            'matched_by_identifier', v_matched_identifier,
            's3_keys', v_s3_keys
        );
    END IF;

    -- ==================================================================
    -- TRYB RZECZYWISTY: mutacje. Kolejnosc: contact i pochodne PRZED
    -- customer (pkt 5 naglowka V096). Kazdy warunek WHERE ma dwie czesci:
    -- dopasowanie do zbioru podmiotu (subj) ORAZ "jest jeszcze co
    -- zanonimizowac" (idempotencja, pkt 6 naglowka V096).
    -- ==================================================================

    -- 1) CONTACT: notes, recording_url (klucze juz zebrane), remote_address,
    --    channel_metadata.
    UPDATE contact c SET
        remote_address   = NULL,
        channel_metadata = '{}'::jsonb,
        notes            = NULL,
        recording_url    = NULL,
        updated_at       = NOW()
    FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'CONTACT' AND subj.eid = c.contact_id AND c.tenant_id = p_tenant_id
      AND (c.remote_address IS NOT NULL OR c.notes IS NOT NULL
           OR c.recording_url IS NOT NULL OR c.channel_metadata <> '{}'::jsonb);
    GET DIAGNOSTICS v_n_contact = ROW_COUNT;

    -- 2) SCHEDULED_CALLBACK: phone/imie/nazwisko -> 'ANONYMIZED', notes -> NULL,
    --    PENDING/PROCESSING -> CANCELLED (inaczej ScheduledCallbackExecutor
    --    wybralby "numer" ANONYMIZED).
    UPDATE scheduled_callback sb SET
        phone      = 'ANONYMIZED',
        first_name = 'ANONYMIZED',
        last_name  = 'ANONYMIZED',
        notes      = NULL,
        status     = CASE WHEN sb.status IN ('PENDING', 'PROCESSING') THEN 'CANCELLED' ELSE sb.status END,
        updated_at = NOW()
    FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'SCHEDULED_CALLBACK' AND subj.eid = sb.callback_id AND sb.tenant_id = p_tenant_id
      AND (sb.phone <> 'ANONYMIZED' OR sb.first_name IS DISTINCT FROM 'ANONYMIZED'
           OR sb.last_name IS DISTINCT FROM 'ANONYMIZED' OR sb.notes IS NOT NULL
           OR sb.status IN ('PENDING', 'PROCESSING'));
    GET DIAGNOSTICS v_n_callback = ROW_COUNT;

    -- 3) CAMPAIGN_CONTACT: phone -> NULL (indeks czesciowy idx_campaign_contact_
    --    phone_unique (campaign_id, phone) WHERE phone IS NOT NULL nie obejmuje
    --    NULL -- placeholder tekstowy zlamalby unikalnosc przy 2+ rekordach tej
    --    samej kampanii), imie/nazwisko -> 'ANONYMIZED', email -> NULL,
    --    custom_fields -> '{}', PENDING/NO_ANSWER/CALLBACK -> SKIPPED,
    --    next_attempt_at -> NULL (fetchNextPendingContact filtruje status IN
    --    ('PENDING','NO_ANSWER') bez warunku phone IS NOT NULL).
    UPDATE campaign_contact cc SET
        phone           = NULL,
        first_name      = 'ANONYMIZED',
        last_name       = 'ANONYMIZED',
        email           = NULL,
        custom_fields   = '{}'::jsonb,
        status          = CASE WHEN cc.status IN ('PENDING', 'NO_ANSWER', 'CALLBACK') THEN 'SKIPPED' ELSE cc.status END,
        next_attempt_at = CASE WHEN cc.status IN ('PENDING', 'NO_ANSWER', 'CALLBACK') THEN NULL ELSE cc.next_attempt_at END,
        updated_at      = NOW()
    FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'CAMPAIGN_CONTACT' AND subj.eid = cc.record_id AND cc.tenant_id = p_tenant_id
      AND (cc.phone IS NOT NULL OR cc.first_name IS DISTINCT FROM 'ANONYMIZED'
           OR cc.last_name IS DISTINCT FROM 'ANONYMIZED' OR cc.email IS NOT NULL
           OR cc.custom_fields <> '{}'::jsonb OR cc.status IN ('PENDING', 'NO_ANSWER', 'CALLBACK'));
    GET DIAGNOSTICS v_n_campaign_contact = ROW_COUNT;

    -- 4) CAMPAIGN_CONTACT_ARCHIVE: jak wyzej, bez next_attempt_at/status
    --    operacyjny -- archiwum nie ma next_attempt_at (V015), a status jest juz
    --    finalny w chwili archiwizacji (nie jest odczytywany przez zaden
    --    aktywny harmonogram/dialer -- DESIGN U11).
    UPDATE campaign_contact_archive cca SET
        phone         = NULL,
        first_name    = 'ANONYMIZED',
        last_name     = 'ANONYMIZED',
        email         = NULL,
        custom_fields = '{}'::jsonb,
        updated_at    = NOW()
    FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'CAMPAIGN_CONTACT_ARCHIVE' AND subj.eid = cca.record_id AND cca.tenant_id = p_tenant_id
      AND (cca.phone IS NOT NULL OR cca.first_name IS DISTINCT FROM 'ANONYMIZED'
           OR cca.last_name IS DISTINCT FROM 'ANONYMIZED' OR cca.email IS NOT NULL
           OR cca.custom_fields <> '{}'::jsonb);
    GET DIAGNOSTICS v_n_campaign_contact_arch = ROW_COUNT;

    -- 5) Transkrypcje i podsumowania AI (D3 = A -- traktowane jako PII, tresc
    --    rozmowy/e-maila). DELETE po contact_id, tabele partycjonowane --
    --    predykat contact_id dziala poprawnie na tabeli partycjonowanej (planner
    --    odpyta indeksy poszczegolnych partycji), bez ctid. Naturalnie
    --    idempotentne (drugi DELETE po usunietych wierszach = 0).
    DELETE FROM contact_transcription t
    USING (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'CONTACT' AND subj.eid = t.contact_id AND t.tenant_id = p_tenant_id;
    GET DIAGNOSTICS v_n_transcription = ROW_COUNT;

    DELETE FROM contact_ai_summary a
    USING (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'CONTACT' AND subj.eid = a.contact_id AND a.tenant_id = p_tenant_id;
    GET DIAGNOSTICS v_n_ai_summary = ROW_COUNT;

    -- V158 (BE-345): data of the IVR and the bot kept for the consultant -- DELETE, like transcripts.
    DELETE FROM contact_handover_data h
    USING (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'CONTACT' AND subj.eid = h.contact_id AND h.tenant_id = p_tenant_id;
    GET DIAGNOSTICS v_n_handover = ROW_COUNT;

    -- 6) EMAIL_MESSAGE: jak V013 + cc_address/bcc_address (pomijane przez V013).
    --    message_id_header NIE jest czyszczony (klucz dedup IMAP, wzorzec V013).
    UPDATE email_message em SET
        from_address = 'anonymized@example.com',
        to_address   = 'anonymized@example.com',
        cc_address   = NULL,
        bcc_address  = NULL,
        subject      = '[ANONYMIZED]',
        body_html    = NULL,
        body_text    = '[Dane osobowe usuniete zgodnie z RODO Art. 17]',
        attachments  = '[]'::jsonb,
        eml_s3_key   = NULL
    FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'EMAIL_MESSAGE' AND subj.eid = em.message_id AND em.tenant_id = p_tenant_id
      AND (em.from_address <> 'anonymized@example.com' OR em.to_address <> 'anonymized@example.com'
           OR em.cc_address IS NOT NULL OR em.bcc_address IS NOT NULL
           OR em.subject IS DISTINCT FROM '[ANONYMIZED]' OR em.body_html IS NOT NULL
           OR em.body_text IS DISTINCT FROM '[Dane osobowe usuniete zgodnie z RODO Art. 17]'
           OR em.attachments <> '[]'::jsonb OR em.eml_s3_key IS NOT NULL);
    GET DIAGNOSTICS v_n_email = ROW_COUNT;

    -- 7) SOCIAL_MESSAGE: jak V013 (bez zmian zakresu -- juz kompletne tam).
    UPDATE social_message sm SET
        content            = '[Dane osobowe usuniete zgodnie z RODO Art. 17]',
        attachments        = '[]'::jsonb,
        sender_external_id = 'ANONYMIZED'
    FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
    WHERE subj.et = 'SOCIAL_MESSAGE' AND subj.eid = sm.message_id AND sm.tenant_id = p_tenant_id
      AND (sm.content IS DISTINCT FROM '[Dane osobowe usuniete zgodnie z RODO Art. 17]'
           OR sm.attachments <> '[]'::jsonb OR sm.sender_external_id IS DISTINCT FROM 'ANONYMIZED');
    GET DIAGNOSTICS v_n_social = ROW_COUNT;

    -- 8) contacts_dw.remote_address -- guard istnienia kolumny (DB-078).
    IF v_has_contacts_dw_remote_address THEN
        UPDATE contacts_dw dw SET remote_address = NULL
        FROM (SELECT unnest(v_entity_types) et, unnest(v_entity_ids) eid) subj
        WHERE subj.et = 'CONTACT' AND subj.eid = dw.contact_id AND dw.tenant_id = p_tenant_id
          AND dw.remote_address IS NOT NULL;
        GET DIAGNOSTICS v_n_contacts_dw = ROW_COUNT;
    END IF;

    -- 9) CUSTOMER -- OSTATNIA instrukcja mutujaca dane "zrodlowe" (pkt 5
    --    naglowka V096, zawsze bezwarunkowo dosanityzowywana (pkt 8 naglowka
    --    V096: brak filtra "is_deleted = FALSE", zeby poprawic custom_fields/
    --    gdpr_consent/external_id nawet u klienta zanonimizowanego wczesniej
    --    tylko przez Jave). Stary stan do audytu -- bez PII, tylko metadane
    --    (wzorzec V013).
    SELECT jsonb_build_object(
        'customer_id', customer_id,
        'tenant_id',   tenant_id,
        'had_phone',   (jsonb_array_length(phone) > 0),
        'had_email',   (jsonb_array_length(email) > 0),
        'was_already_deleted', is_deleted,
        'source',      source,
        'created_at',  created_at
    )
    INTO v_old_value
    FROM customer
    WHERE customer_id = p_customer_id AND tenant_id = p_tenant_id;

    UPDATE customer SET
        first_name    = 'ANONYMIZED',
        last_name     = 'ANONYMIZED',
        phone         = '[]'::jsonb,
        email         = '[]'::jsonb,
        external_id   = NULL,
        custom_fields = '{}'::jsonb,
        gdpr_consent  = '{"consent_given": false, "marketing_consent": false, "anonymized": true}'::jsonb,
        is_deleted    = TRUE,
        updated_at    = NOW()
    WHERE customer_id = p_customer_id AND tenant_id = p_tenant_id;
    GET DIAGNOSTICS v_n_customer = ROW_COUNT;

    -- 10) BE-142/V098 -- audit_log: maskowanie kluczy PII w wierszach PODMIOTU
    --     (CUSTOMER + CONTACT), D10. Wolane PRZED nowym wpisem CUSTOMER_ANONYMIZED
    --     ponizej (ten wpis nie zawiera zadnego klucza z listy PII, kolejnosc bez
    --     znaczenia funkcjonalnego, ale czytelniejsza: najpierw maskujemy STARE,
    --     potem dodajemy NOWY wpis). v_contact_ids to zbior CONTACT zamrozony na
    --     starcie funkcji -- patrz naglowek migracji.
    v_n_audit_log := mask_audit_log_pii(p_customer_id, p_tenant_id, v_contact_ids, FALSE);

    v_counts := jsonb_build_object(
        'customer', v_n_customer,
        'contact', v_n_contact,
        'scheduled_callback', v_n_callback,
        'campaign_contact', v_n_campaign_contact,
        'campaign_contact_archive', v_n_campaign_contact_arch,
        'contact_transcription', v_n_transcription,
        'contact_ai_summary', v_n_ai_summary,
        'contact_handover_data', v_n_handover,
        'email_message', v_n_email,
        'social_message', v_n_social,
        'contacts_dw', v_n_contacts_dw,
        'audit_log', v_n_audit_log
    );

    -- Audit log: tylko gdy NIE dry-run (juz zagwarantowane przez wczesny RETURN
    -- powyzej), bez PII w old_value/new_value (wzorzec V013).
    INSERT INTO audit_log (
        tenant_id, user_id, action, entity_type, entity_id, old_value, new_value, created_at
    ) VALUES (
        p_tenant_id,
        p_user_id,
        'CUSTOMER_ANONYMIZED',
        'CUSTOMER',
        p_customer_id,
        v_old_value,
        jsonb_build_object(
            'customer_id',    p_customer_id,
            'anonymized_at',  NOW(),
            'legal_basis',    'GDPR_ART_17',
            'counts',         v_counts,
            'matched_by_link',       v_matched_link,
            'matched_by_identifier', v_matched_identifier
        ),
        NOW()
    );

    RETURN jsonb_build_object(
        'dry_run', FALSE,
        'counts', v_counts,
        'matched_by_link', v_matched_link,
        'matched_by_identifier', v_matched_identifier,
        's3_keys', v_s3_keys
    );

EXCEPTION WHEN OTHERS THEN
    RAISE EXCEPTION 'Blad anonimizacji klienta %: %', p_customer_id, SQLERRM;
END;
$$;
