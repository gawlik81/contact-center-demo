# Agent Memory Index

## Project

- [Frontend Angular patterns and known issues](./project_frontend_patterns.md) — Angular 21 frontend: critical bugs (localStorage token, module-level interceptor state), major issues (pagination, stub routes, DOM listener bypass, agent role boundary), recurring anti-patterns (missing ngOnDestroy for setInterval, bare subscribe in OnChanges, missing Polish diacritics — 5th+ occurrence 2026-07-05, double error toast from missing SKIP_ERROR_TOAST — 2nd occurrence 2026-09-30), positive patterns (OnPush, lazy loading, signal store, trackBy). Reviews: 2026-03-17 (full), 2026-03-20 (FE-011, FE-017), 2026-07-05 x2 (Customer externalId; CustomerImportComponent), 2026-09-30 (FE-112 GDPR anonymize preview + modal unification — 3.5/5, no blockers, double-toast + pre-existing i18n confirmHint mismatch).
- [Backend Java/Spring Boot patterns and known issues](./project_backend_patterns.md) — Spring Boot 3.3.5 / Java 21 backend: critical bugs (N+1 in deactivateTenant, wrong blacklist TTL, mfaVerified bypass on refresh, admin metrics always 0), security issues (TOTP replay, LaissezFaire Redis deserializer), architecture violations (repositories not extending TenantAwareRepository, missing clearAutomatically), and positive patterns (filter chain, SHA-256 blacklist, TenantContext lifecycle). First full review 2026-03-17; 2026-07-05 x2 (Customer externalId — CSV import ON CONFLICT DO NOTHING silent data loss; CustomerImportServiceImpl multi-column/consent — partial-map baseline-default gap for gdpr_consent, hasConsentMapping compute-once pattern confirmed correct).
- [Telecom layer (Twilio) patterns and known issues](./project_telecom_patterns.md) — TwilioTelephonyAdapter, webhooks, SoftphoneService: per-tenant RestClient cache, conference naming, known bugs (HttpClient leak, wrong restore/clear order, global credentials in recording download, Header Injection in holdMusic). Reviewed 2026-05-29.
- [EPIC-28 plugin system (ClassLoader isolation) patterns and known issues](./project_plugin_epic28_patterns.md) — domain.plugin.runtime, RT-10. Critical: TCCL not reset at plugin invocation boundary (bypasses PlatformApiClassLoader). High: temp JAR file leak. Reviewed 2026-06-20 (BE-101); 2026-10-01 fix/plugin-version-overwrite 3/5, open blocker (S3 key reuse before commit) + major (no audit trail for overwrite) — re-check status before BE-102+ or before trusting overwrite.
- [RLS Inconsistency: V069 dead policy](./project_rls_inconsistency.md) — V069 custom_disposition uses wrong RLS setting name 'app.tenant_id'; V023 sets 'app.current_tenant_id'
- [Recurring Anti-Patterns](./project_recurring_antipatterns.md) — Missing @Transactional, rollback-only trap, N+1 in listSets, TOCTOU uniqueness checks, maxLength mismatch, Polish pluralization, em.detach() in native-SQL repos, DB-only (non-batch-aware) bulk-import dedup, partial i18n migration, JSON-array `null`-element crashes whole import job, `customFields` corrupted via `String.valueOf()`, TenantContext.isSet() false alarms for nullable-tenant roles, PL/pgSQL `DEFAULT` on a dry-run boolean doesn't protect against explicit NULL (#13, DB-062 blocker, confirmed fixed in BE-129), TOCTOU guard vs. `FOR UPDATE`/`SKIP LOCKED` claimer (#14, BE-129 major), same-key S3 overwrite before DB commit breaks rollback atomicity (#15, plugin-version-overwrite blocker, 2026-10-01)
- [SUPER_ADMIN role refactor context](./project_super_admin_role_refactor.md) — what changed (SUPER_ADMIN/ADMIN/SUPERVISOR/AGENT), review outcome and ratings (2026-07-12)
- [Tracked env file with real secrets](./project_tracked_env_file_secrets.md) — .env.local-demo is git-tracked with placeholders; check diffs for real secrets before any commit (recurred 2026-09-21)
- [EPIC-30 purge contract — open items](./project_epic30_purge_contract_open_items.md) — BE-125/DB-079 (2026-09-21) + BE-126 4/5, BE-143 5/5 (2026-09-22, both approved) + DB-061 4/5, DB-062 2/5→fixed, BE-129 3/5 (2026-09-24) + BE-127 4/5, BE-145 4/5, BE-128 4/5 (2026-09-26) + FE-112 3.5/5, BE-142 4.5/5 (2026-09-30); BE127-01 fixed by BE-145; open: BE145-01 (no partition-skip escalation), BE128-01 (auto-purge fires on message-only count but legacy purge can't remove messages), BE128-02 (eligibleRowCount mixes exact + conservative-approx counts under one "exact" label), BE129-02 (409 contract still unproven at HTTP layer — FE-112 didn't need/add discrimination), BE142-01 (UUID regex before ::uuid cast proven insufficient by execution, low real risk), BE142-02 (entity-type set CUSTOMER/CONTACT not covered by Java↔SQL consistency test, only the PII key list is)
- [DB-061 export_customer_data + fn_customer_subject_ids review](./project_db061_export_subject_helper_review.md) — 4/5 approved-with-fixes (2026-09-24); no bugs in SQL (tenant isolation, dedup, matched_by math all verified), but test-suite gaps (Set-masked dedup assertions, weak bridge-rule fixture, no empty-customer test) to close before/at DB-062, which reuses this function as-is
- [DB-062 anonymize_customer extension review](./project_db062_anonymize_customer_extension_review.md) — 2/5 REQUIRES CHANGES (2026-09-24); blocker proven by execution on scratch DB: `p_dry_run=NULL` silently performs irreversible real anonymization instead of preview (`DEFAULT FALSE` doesn't protect against explicit NULL). Everything else in V096 checked sound. Confirmed fixed in BE-129 review (SQL + Java defense in depth).
- [BE-129 GdprRepository/GdprServiceImpl Java integration review](./project_be129_gdpr_java_integration_review.md) — 3/5 approve-with-fixes (2026-09-24); DB062-01 confirmed closed 2 layers deep; new major TOCTOU gap in the DIALING/PROCESSING 409 guard (no `FOR UPDATE` vs. real claimers' `SKIP LOCKED`/conditional UPDATE) and major test-coverage gap (zero MockMvc tests for `GdprController` or `ConflictException`→409 anywhere in repo) — both open, carry to BE-131/FE-112

## Feedback

- [Manual security fixes verified](./feedback_manual_security_fixes_verified.md) — TenantServiceImpl + AuthServiceImpl IDOR fixes confirmed correct, don't re-flag
- [FE-116/FE-118 token migration review](./project_fe116_fe118_token_migration_review.md) — 3.5/5 (2026-10-23): hover lighter than rest, misclassified/missed controls, WA badge 2:1, KPI@1366 unverified
- [EPIC-32 phase 2 review (FE-119/120/126)](project_epic32_phase2_review.md) — 4/5 (2026-10-23): stale add-break validation, confirm-dialog no spec, KPI de@1366 unmeasured
- [FE-132/FE-133 tabs review](project_fe132_fe133_tabs_review.md) — 3/5 (2026-10-29): hangup skips ACW, dialog state race, Delete repeat, focus steal, remount announcement
- [BE-210/FE-164 presence review](project_be210_fe164_presence_review.md) — 2026-11-08: BE 3.5/5 (Redis flush mass-OFFLINE must-fix), FE 4/5
- [BE-175/176 WS fan-out review](project_be175_be176_ws_fanout_review.md) — 4/5 (2026-11-14): routing poll duplicates, instance-id collision, no HMAC, brokerChannel is synchronous
- [BE-178 re-review](project_be178_rereview.md) — 4/5 (2026-11-19): striped lock flaky test, S5/N2/N7 open, no deadlocks
- [Boot 4.0 PR 2 review](project_boot4_pr2_review.md) — 4/5 (2026-12-06): wire format/HMAC/golden WS verified OK; open: untested JacksonConfig, 5s Tomcat close timeout, bare mappers
- [Twilio webhook signature review](project_twilio_webhook_signature_review.md) — 4/5 (2026-12-07): SID validation, Redis fail-closed, per-tenant URL, global-cred fallback
- [EPIC-34 ElevenLabs reviews](project_epic34_elevenlabs_review.md) — BE-304/305/306/308 4/5; open BE-308 M1/M2; Twilio SDK ApiException/retry facts
- [FE-190 bot context panel review](project_fe190_voicebot_panel_review.md) — 4/5 (2026-12-08): transfer loses context, FALLBACK written after QUEUED
- [BE-307 post-call webhook review](project_be307_postcall_review.md) — 4/5 (2026-12-08): swallowed metadata error, anonymisation rewrite fix
- [BE-313/FE-191 transcripts review](project_be313_fe191_transcripts_review.md) — 4/5 (2026-12-08): OD-1 bypass via ai-summary and PATCH agentId (pre-existing)
- [BE-309 PoC tests review](project_be309_poc_tests_review.md) — 4/5 (2026-12-08): partition-date time bomb, telephony status writes lack RLS GUC, not in BE-149
- [BE-327/328 slots review](project_be327_be328_slots_review.md) — 4/5 (2026-12-09): ALREADY_HELD ambiguity, slot-ttl, allkeys-lru, BE-329 skipped-counter gap
- [BE-331 legacy voicebot import](project_be331_legacy_import_review.md) — 4/5 (2026-12-10): unguarded system method, flag-left-on, no rollback docs
- [BE-329 voicebot usage review](project_be329_voicebot_usage_review.md) — 4/5 (2026-12-10): /actuator/** only authenticated() (metrics/env/loggers open to any tenant), no single-flight test
- [BE-330 connection test review](project_be330_connection_test_review.md) — 5/5 (2026-12-10): open LOWs; Jackson 3 asInt() throws on overflow
- [BE-332 voicebot E2E + auto-flush fix](project_be332_review.md) — 4/5 (2026-12-10): vacuous audit wait, query-after-mutation bumps @Version
- [FE-194 voicebot test/usage review](project_fe194_voicebot_test_usage_review.md) — 4/5 (2026-12-10): stale test result after delete/reload (M1)
- [FE-195 AI agents toggle review](project_fe195_ai_agents_toggle_review.md) — 4/5 (2026-12-10): revert-on-error makes retry a silent no-op (M1)
- [BE-336 bot outputs review](project_be336_bot_outputs_review.md) — 4/5 (2026-12-11): DTMF-retry queues, resume retry hang-up; entry QUEUE_TRANSFER bug
- [BE-337 bot_* variables review](project_be337_bot_variables_review.md) — 4/5 (2026-12-11): save-order race, IF log leak, re-check in BE-338/339
- [BE-338 save_data review](project_be338_save_data_review.md) — 4/5 (2026-12-11): empty-view overwrite, SuperAdmin bootstrap vs RLS latent
- [BE-339 multi-session review](project_be339_sessions_review.md) — 3.5/5 (2026-12-11): stale-hangup gap, escalate redirect hijack, pointer = last SUCCESSFUL session, session 0 post-call hits newest stage
- [BE-341 hangup classification review](project_be341_review.md) — 4/5 (2026-12-12): skipped-bot stage overrides next, duplicate stage on merge error
- [FE-196 voicebot editor review](project_fe196_voicebot_editor_review.md) — 4/5 then follow-up 5/5 (2026-12-12, BE-342 closed)
- [BE-340 dynamic variables review](project_be340_review.md) — 4/5 (2026-12-12): backward SET redaction gap, late DTMF log, empty placeholder untested
- [BE-344 rabbit failure logging review](project_be344_rabbit_failure_logging_review.md) — 4/5 (2026-12-12): dev DEBUG logs payload, DLQ log has no ids
- [FE-197 bot variables review](project_fe197_bot_variables_review.md) — 4.5/5 (2026-12-13): open Lows (dropped invalid name, focus after 400, silent error detail)
- [BE-345 handover data review](project_be345_handover_review.md) — 4/5 (2026-12-13): contact_event not anonymized, PATCH agentId bypass, Art.15 gap
- [FE-198 handover panel review](project_fe198_handover_panel_review.md) — 4/5 (2026-12-14): partial responses discarded in apply(), 403-until-assigned edge
- [IVR customer_* variables review](project_ivr_customer_variables_review.md) — 3.5/5 (2026-12-17): PII to ElevenLabs, ASR_NLU prompt FE mismatch, contactId order
- [BE-256 suspended tenant review](project_be256_suspended_review.md) — 4.5/5 (2026-12-17): logout keeps refresh family, dialer ignores status
- [BE-273/BE-199 review](project_be273_be199_review.md) — 4.5/5 (2026-12-17): RECORDING_URL_REQUESTED still logs EML presigned URL
- [FE-186/FE-162 review](project_fe186_fe162_review.md) — 4/5 (2026-12-17): ACW revive branch risks draft loss; no same-contactId re-offer in BE
- [BE-235 agents topic review](project_be235_agents_topic_review.md) — BE 3.5/5, FE 4.5/5 (2026-12-17): stale FE bundle WS_FORBIDDEN on deploy, 1+N queue fan-out
- [BE-375 MFA secret encryption review](project_be375_review.md) — 3/5, re-review 4/5 (2026-12-18): open RLS silent no-op in DEPLOYMENT SQL
- [BE-378 recording audit review](project_be378_recording_audit_review.md) — 5/5 (2026-12-18): open log leaks of S3 key / Twilio URL, old audit rows unmasked
- [BE-382 e-mail/social key guard review](project_be382_review.md) — 4/5 (2026-12-18): open Lows (key in EmailEncryption exception, runbook checks)
- [BE-182 migrate job review](project_be182_migrate_review.md) — 3.5/5 (2026-12-18): no-profile run seeds dev data; update procedure lacks migrate step
- [BE-183 capacity metrics review](project_be183_metrics_review.md) — 4/5 (2026-12-18): scrape-port slowloris, taskScheduler gauge untested, non-BYPASSRLS auth fails
- [BE-385 JWT key guard review](project_be385_jwt_key_review.md) — 4/5 (2026-12-18): location echoed in exception, DEPLOYMENT.md perms/entrypoint bugs, surefire env flag
- [BE-386 review](project_be386_review.md) — 4/5 (2026-12-18): no controller test, S3_PUBLIC_ENDPOINT missing, MinIO rotation claim
- [BE-291 prod runbook review](project_be291_prod_runbook_review.md) — 3/5 then 4/5 re-review (2026-12-19): open M1 .env.prod overwrite in rollback B, M2 nginx not restarted, L1 23.3 -U postgres
- [BE-292 LZ4/musl review](project_be292_lz4_musl_review.md) — 4/5 (2026-12-19): JNI loads on alpine, silent JavaSafe fallback; follow-up targets wrong files; run.sh untested
- [FE-210 transfer errors review](project_fe210_transfer_errors_review.md) — 4/5 (2026-12-28): 422/404 copy, ATTENDED untested, swallowed-error follow-ups
- [FE-218 break reason review](project_fe218_break_reason_review.md) — re-review 4.5/5 (2026-12-29): roleGuard race real, separate ticket
- [FE-219 mobile settings review](project_fe219_review.md) — 4.5/5 after fixes (2026-12-29): Tenant full-row UPDATE race = BE-465
- [BE-465 tenant lost update review](project_be465_tenant_lock_review.md) — 4.5/5 (2026-12-30): test gaps (limits lock, email PUT), config exposes email_password
- [FE-222 guard race review](project_fe222_guard_race_review.md) — 4/5, re-review 4.5/5 (2026-12-30): only test NITs open
