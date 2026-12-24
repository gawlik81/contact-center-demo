# Architecture Document – Contact Center SaaS Platform

**Version:** 2.0
**Date:** 2026-06-12
**Status:** As-Built (updated from original Phase-1 plan)
**Based on:** PRD v1.0, TECH-STACK v1.0, and the `documentation/` as-built technical docs

> **Note on this revision:** Version 1.0 of this document (2026-03-12, "Approved") was
> written *before implementation* and described the planned architecture. This version 2.0
> updates the document to reflect the **actual state of the implemented system** as of
> 2026-06-12, based on the verified technical documentation in
> [`documentation/`](documentation/tech/00-index.md) (which is itself cross-checked against the
> code). Where the original plan diverged from what was actually built, this document now
> describes "as-built" reality and marks unrealized parts of the original plan as
> **"Future / not yet implemented"**.
>
> For detailed, module-by-module documentation (backend modules, frontend routing, database
> schema, data flows, infrastructure), see [`documentation/tech/00-index.md`](documentation/tech/00-index.md) —
> that directory is the primary source of truth for implementation details; this document
> remains the high-level architectural reference and historical decision record (ADRs).

---

## Table of Contents

1. [Overview](#1-overview)
2. [System Architecture](#2-system-architecture)
3. [Component Structure](#3-component-structure)
4. [Data Architecture](#4-data-architecture)
5. [API Design](#5-api-design)
6. [Security Architecture](#6-security-architecture)
7. [Infrastructure and Deployment](#7-infrastructure-and-deployment)
8. [Cross-cutting Concerns](#8-cross-cutting-concerns)
9. [Key Architectural Decisions](#9-key-architectural-decisions)
10. [Risks and Mitigations](#10-risks-and-mitigations)
11. [EPIC-28 — Per-Tenant Plugin (Extension) System](#11-epic-28--per-tenant-plugin-extension-system)
12. [EPIC-36 — Agent Mobile App (Planned)](#12-epic-36--agent-mobile-app-planned)

---

## 1. Overview

### 1.1 System Purpose

The Contact Center SaaS Platform is a multi-tenant, multi-channel communication management system. It enables organizations (tenants) to manage inbound and outbound customer interactions across telephone (VoIP/WebRTC), email, and social media channels from a single unified agent desktop.

The system targets three user personas: a global **Administrator** who manages the platform and all tenants, per-tenant **Supervisors** who manage agents and campaigns, and **Agents** who handle customer contacts.

### 1.2 Architectural Goals

| Goal | Description |
|------|-------------|
| Multi-tenancy | Logical data isolation between tenants with tenant_id-scoped queries enforced at the repository layer |
| Replaceability | Telephone provider and social media channels implemented via the Adapter pattern, swappable without code rewrites |
| High Availability | 99.9% SLA; no single point of failure in critical paths |
| Horizontal Scalability | Stateless application layer scales out; async communication decouples services |
| GDPR Compliance | Right to erasure, data portability, retention policies, and processing registry built in from day one |
| Real-time Capability | WebSocket-based live dashboards; routing decisions under 500 ms |

### 1.3 Key Architectural Decisions Summary

| ID | Decision | Status (as-built, 2026-06-12) |
|----|----------|--------------------------------|
| ADR-01 | Modular monolith in Phase 1, with module boundaries designed for future microservice extraction | ✅ Current — single Spring Boot app (`backend/app`), 24 domain modules under `com.contactcenter.api.<domain>` |
| ADR-02 | Single shared PostgreSQL database with logical multi-tenancy via tenant_id + Row-Level Security | ✅ Current — PostgreSQL 16, `tenant_id` + RLS via `app.current_tenant_id` (see `documentation/tech/06-database.md`) |
| ADR-03 | RabbitMQ as the message broker (confirmed in TECH-STACK) | ✅ Current — RabbitMQ 3.13, extensive exchange/queue topology for domain events, voicebot escalation, social/email |
| ADR-04 | Redis for distributed caching, session state, agent presence, and queue state | ✅ Current — Redis 7: cache, agent presence, JWT blacklist, IVR sessions, rate limiting |
| ADR-05 | Telephony via external CPaaS provider behind an Adapter interface (provider selected separately) | ✅ Current — implemented for **Twilio Programmable Voice** (`TelephonyAdapter` / `TwilioTelephonyAdapter` / `MockTelephonyAdapter`) |
| ADR-06 | Python microservice for all AI/NLP/voicebot/chatbot workloads, called via REST from Spring Boot | ✅ Current — `voicebot/` (FastAPI): ASR (Whisper), NLU, AI summaries (Anthropic/OpenAI), REST + RabbitMQ escalation |
| ADR-07 | Data Warehouse fed by Change Data Capture (CDC) + RabbitMQ event streaming | ⚠️ Modified — implemented as a **periodic ETL** (`EtlSyncService`, `@Scheduled` every 60s) into **ClickHouse 24.3**, not CDC/outbox |
| ADR-08 | WebRTC for in-browser softphone; TURN/STUN servers managed internally | ⚠️ Partially — softphone uses **Twilio Voice JS SDK** (WebRTC under the hood, Twilio-managed media/TURN); no self-hosted coturn/TURN-STUN exists in the codebase or `docker-compose.yml` |

**New elements not present in the original plan:**
- **MinIO** (S3-compatible object storage) for call recordings (`recording` module, `S3Config`/`S3Properties`).
- **ClickHouse** as the Data Warehouse engine (ADR-07 originally left this unspecified).
- `ivr` and `dialer` as fully-developed, independent domains (drag-and-drop IVR editor with
  node positioning, zoom/fit-to-view; progressive dialer with `SKIP LOCKED` queue semantics).
- `social` module with adapters for Facebook Messenger, Instagram, and WhatsApp Cloud API.

See `documentation/tech/02-architecture.md` §2.7 for the full ADR status table.

---

## 2. System Architecture

### 2.1 Architecture Style

**Phase 1 (MVP): Modular Monolith**

The backend is a single deployable Spring Boot application divided into strictly bounded modules. Each module owns its domain logic, exposes internal interfaces, and has no direct cross-module database access. This approach reduces operational complexity while preserving the ability to extract modules into independent microservices in Phase 2+.

The Python AI service is the sole external service from day one, given the fundamentally different runtime requirements of ML/NLP workloads.

### 2.2 High-Level Architecture Diagram (As-Built)

```
                         BROWSER (Angular SPA)
            Agent Desktop | Supervisor Dashboard | Admin Panel
                 HTTP/REST (/api/*)  +  WebSocket (STOMP, /ws-native)
                              |
                         NGINX (reverse proxy; TLS in prod, ngrok in local-demo)
                              |
                 +------------+-------------+
                 |                          |
        Spring Boot Backend          Angular static (Nginx)
        (modular monolith, :8080)
                 |
   +-----------------------------------------------------------+
   | JwtAuthFilter -> TenantFilter -> UsernamePasswordAuthFilter |
   +-----------------------------------------------------------+
        |        |          |          |        |       |
     auth/    tenant/     queue/     campaign/  ivr/    recording/
     user     agentgroup  routing    dialer     telephony  email/
                                                            social/  ...
        |        |          |          |        |       |
        v        v          v          v        v       v
   +----------------------------------------------------------+
   |                PostgreSQL 16 (RLS, tenant_id)             |
   +----------------------------------------------------------+

        |                    |                    |
        v                    v                    v
     Redis 7              RabbitMQ 3.13         MinIO (S3)
  (cache/presence/    (domain events,        (call recordings,
   JWT blacklist,      voicebot escalation)    files)
   IVR sessions)

        |                                          |
        v                                          v
   Voicebot (FastAPI, Python)               ClickHouse 24.3 (DWH)
   - ASR (Whisper)                          fed by EtlSyncService
   - NLU / intent detection                 (@Scheduled, every 60s)
   - AI summaries (Anthropic/OpenAI)
        |
        v
   RabbitMQ (escalation to agent) / Redis (conversation session)

   External: Twilio (Programmable Voice) — HTTP webhooks to
   TwilioWebhookController / TwilioVoiceController
```

**Phase 2 (plan, not yet implemented):** an API Gateway tier (Spring Cloud Gateway) in front
of the backend, and a dedicated WebRTC Media Service with self-hosted coturn (STUN/TURN)
were part of the original Phase-1 plan but do not exist in the codebase or
`docker-compose.yml`. Today, Nginx performs reverse-proxy/TLS-termination duties, and the
softphone relies on the Twilio Voice JS SDK (Twilio-managed WebRTC media/TURN), not a
self-hosted TURN server.

### 2.3 Real-Time Communication Architecture

```
Angular SPA  <--STOMP over native WebSocket (/ws-native)-->  Spring Boot (WebSocketController)
                                     |
                          WebSocketAuthInterceptor
                          (validates JWT on STOMP CONNECT,
                           builds StompPrincipal)
                                     |
                          Routing/Queue/Supervisor services
                          publish events to:
                            /topic/user/{userId}/events
                            /topic/tenant/{tenantId}/queue
                            /topic/tenant/{tenantId}/agents
                            /topic/tenant/{tenantId}/supervisor
```

Agent presence, queue depths, and real-time dashboard metrics are maintained in Redis (and
the operational PostgreSQL tables) and broadcast to connected Angular clients via STOMP over
a native WebSocket endpoint (`/ws-native`; legacy `/ws` also exists). The frontend
`WebSocketService` (`@stomp/stompjs`, no SockJS) maintains a single event stream
(`events$: Observable<WsEvent>`), with automatic reconnect and topic re-subscription. Domain
events that need to be broadcast are typically relayed from RabbitMQ to WebSocket
(`RabbitToWebSocketRelay`, queue `cc.queue.call-events`) or published directly by the owning
service (e.g., `SupervisorMetricsService`, `QueueController`/`WaitTimeEstimationService`).

---

## 3. Component Structure

### 3.1 Angular Frontend (SPA)

The frontend is **a single Angular project** (`frontend/`) — not a monorepo with separate
apps/libs. Angular 21, **standalone components only** (no NgModules), Signals + RxJS.

```
frontend/
  src/app/
    app.config.ts          # global providers (router, HttpClient, Transloco, error handler)
    app.routes.ts           # root routes, role-based lazy loading
    core/                    # cross-cutting: guards, interceptors, services, models
      guards/                # authGuard, roleGuard, roleRedirectGuard
      interceptors/          # authInterceptor (JWT + silent refresh), errorHandlerInterceptor
      services/              # AuthService, TokenService, WebSocketService, NotificationService, ...
      models/                # JwtPayload, PagedResponse, contact/customer/agent-group models
    shared/                  # shared components/services/styles
      components/            # cc-app-shell, cc-top-navbar, cc-sidenav, cc-breadcrumbs, ...
      styles/                # design tokens (oklch palettes, light/dark theme)
    features/                # feature modules per domain/role
      auth/                  # login, MFA, change password, forbidden
      admin/                 # ADMIN: dashboard, cross-tenant users, metrics
      supervisor/            # SUPERVISOR: agents, queues, campaigns, customers, reports,
                              #   settings (email, phone numbers, IVR, disposition sets,
                              #   Twilio config, AI config), agent groups, callbacks, IVR editor
      agent/                  # AGENT: desktop (softphone, customer panel, dispositions,
                              #   email/social contact panels, calendar), customers, callbacks
      tenants/                # tenant CRUD (routed from admin)
      dispositions/           # disposition set / custom disposition CRUD (shared)
      integrations/           # social media OAuth integrations (FB/IG/WhatsApp)
      campaigns/, customers/, reports/  # currently placeholders — real implementations
                              #   live under features/supervisor/pages/*
  public/i18n/                # pl.json, en.json, de.json, uk.json (Transloco)
```

**Routing:** top-level routes are role-scoped and lazy-loaded (`/admin/**`, `/supervisor/**`,
`/agent/**`, `/auth/**`), guarded by `authGuard` + `roleGuard`. `roleRedirectGuard` sends an
authenticated user to their role's default route.

**State management:** `signal()` / `computed()` / `effect()` for local/component state
(e.g., `ContactTabStore`, `SoftphoneService`). `BehaviorSubject` / RxJS only for continuous
streams (WebSocket events, polling), bridged to signals via `toSignal()` where convenient.
**No NgRx** is used.

**Softphone:** `SoftphoneService` is a signal-based state machine wrapping the **Twilio Voice
JS SDK** (`@twilio/voice-sdk`), handling call states (idle/ringing/connecting/active/ended)
and blind/attended transfer. There is no custom WebRTC peer-connection management or
self-hosted signaling — Twilio's SDK handles the WebRTC/SIP layer.

**i18n:** `@jsverse/transloco`, 4 languages (`pl` default, `en`, `de`, `uk`), loaded from
`public/i18n/*.json` via a custom `TranslocoHttpLoader`.

**UI:** no Angular Material/Bootstrap — custom CSS design system (`styles.scss`, oklch color
tokens, light/dark theme via `data-theme` attribute), native `<dialog>` elements for modals.

See `documentation/tech/05-frontend.md` for full routing tables, component inventories, and
WebSocket event flows.

### 3.2 Spring Boot Backend (Modular Monolith)

Single Maven multi-module project (`backend/pom.xml` parent + `backend/app`), Java 25 /
Spring Boot 4.0.x (Spring 7, Security 7, Hibernate 7.2, Jackson 3). Code is organized by **technical layer first**, with domain modules as
packages within each layer:

```
backend/app/src/main/java/com/contactcenter/
  api/             # REST controllers + DTOs, one package per domain module
  app/             # ContactCenterApplication (main class)
  domain/          # business logic: model, repository, service, routing, telephony, social, ...
  infrastructure/  # Spring config, AOP (audit aspect), S3, ETL, social adapters
  security/        # JWT, TenantContext, filters, MFA
```

**24 domain modules** (under `api/<module>`, each with its own controllers + `dto/`, backed
by `domain/service` and `domain/repository`):

| Module | Responsibility |
|--------|-----------------|
| `tenant` | Tenant CRUD, resource limits, per-tenant config |
| `user`, `auth` | Users, login, JWT, MFA, password management |
| `agentgroup`, `agentbreak` | Agent groups; agent breaks / unavailability + calendar |
| `queue` | Queues, routing strategies, assignments, wait-time estimation |
| `telephony`, `dialer`, `ivr` | Twilio integration, progressive dialer, IVR trees |
| `campaign` | Outbound campaigns, CSV import, agent/group assignment |
| `contact`, `customer` | Contact (interaction) lifecycle; customer CRM + GDPR |
| `disposition` | Disposition codes and disposition set templates |
| `email`, `social` | Email channel (IMAP/SMTP); social media channels (FB/IG/WhatsApp) |
| `recording` | Call recording access (MinIO/S3 presigned URLs), retention |
| `reports`, `telemetry`, `admin` | Historical reports, frontend log ingestion, cross-tenant admin metrics + ETL status |
| `auditlog` | Append-only audit log (AOP-driven via `@Audited`) |
| `phonenumber` | Phone number (DID) management + routing rules |
| `websocket` | STOMP/WebSocket controller and auth interceptor |
| `public_` | Public endpoints (tenant list for login screen) |

**Module isolation rules:**
- Each module's repositories extend `TenantAwareRepository` and call
  `assertSameTenant(entity.getTenantId())` before writes.
- Cross-module communication primarily happens via in-process service calls and RabbitMQ
  domain events (e.g., `agent.status.changed`, `call.incoming`, `call.hangup`,
  `contact.queued`).
- Flyway migrations are shared across the whole application (single sequential numbering
  `V001`–`V073+`, not per-module prefixes).

See `documentation/tech/04-backend.md` and `documentation/tech/01-overview.md` §1.3 for full module
detail (classes, endpoints, RabbitMQ bindings).

### 3.3 Python AI Service (Voicebot, FastAPI)

`voicebot/` is a standalone FastAPI service — the only non-JVM runtime, per ADR-06.

```
voicebot/
  app/
    main.py            # FastAPI app; endpoints below
    nlu.py             # detect_intent — intent/NLU detection
    summarize.py       # AI conversation summaries (anthropic / openai SDKs)
    session.py         # Redis-backed session get/update/delete
    rabbit.py          # aio_pika robust connection; publish_escalation()
    config.py          # pydantic-settings configuration
  tests/               # pytest + pytest-asyncio
```

**Actual endpoints (`voicebot/app/main.py`):**

```
POST /voicebot/turn      # one turn of an IVR voicebot conversation:
                          # ASR (if audio) -> NLU -> response text/action,
                          # may trigger escalation to an agent via RabbitMQ
POST /ai/summarize       # generate an AI summary of a contact's transcript
POST /ai/transcribe      # speech-to-text via openai-whisper
GET  /health             # health check
```

Communication with Spring Boot: synchronous HTTP (`VoicebotClient` in the `ivr` module) for
ASR/NLU/summary calls, plus RabbitMQ for escalation events (voicebot -> agent) and Redis for
shared conversation-session state (`ivr:session:{callId}`).

> The original plan's `/chatbot/process`, `/tts/synthesize`, `/classify/intent` endpoints,
> Rasa/Dialogflow integrations, and a separate text chatbot do **not** exist in the codebase.
> A text-based chatbot for social/chat channels remains a **planned, unimplemented** feature
> (see `documentation/tech/07-data-flows.md` §7.13).

### 3.4 Channel Adapters

**Telephony — Twilio (module `telephony`):**
- `TelephonyAdapter` interface with `TwilioTelephonyAdapter` (production) and
  `MockTelephonyAdapter` (dev/testing, `telephony.provider=mock`) implementations.
- Inbound: Twilio webhooks (TwiML) -> `TwilioWebhookController` / `TwilioVoiceController` ->
  `call.incoming` RabbitMQ event -> IVR / routing.
- Outbound: backend -> Twilio REST API (`com.twilio.sdk`), with a per-tenant
  `TwilioRestClient` cached via Caffeine.
- Recordings downloaded from Twilio and stored in MinIO/S3 by
  `TwilioRecordingDownloadService`.

**Email (module `email`):**
- Inbound: IMAP polling (`EmailPollingService`, `@Scheduled`, default every 60s) per tenant
  mailbox configuration (Jakarta Mail / `angus-mail`).
- Outbound: SMTP (`EmailSendService`). Reply templates rendered with Mustache
  (`MustacheTemplateEngine`, `email_template` table).
- Routing of inbound messages to queues/contacts via `EmailRoutingService` +
  `email_routing_rule`.

**Social media (module `social`):**
- Adapters for **Facebook Messenger, Instagram, and WhatsApp Cloud API** under
  `infrastructure/social/{Facebook,Instagram,WhatsApp}Adapter`, registered in
  `SocialAdapterRegistry`.
- OAuth2 connect flow (`SocialOAuthController`), webhooks (`SocialWebhookController`,
  public). Inbound messages are queued (`cc.queue.social-incoming`) and processed
  asynchronously by `SocialMessageConsumer`, which creates/updates `contact` +
  `social_message` rows.
- OAuth tokens encrypted at rest (AES-256-GCM, `SocialTokenEncryptionService`), stored in
  `social_integration`.
- **Webhook authenticity (BE-299):** `SocialWebhookController` reads the RAW POST body and
  `SocialWebhookAuthService` verifies `X-Hub-Signature-256` (HMAC-SHA256, constant-time compare,
  `MetaSignatureVerifier`) with the app secret of the integration resolved from the payload
  (`entry[].id`, WhatsApp: `metadata.phone_number_id`; one IN-query; batch semantics: the request is authentic
  if the signature matches one effective secret, only entries sharing it are processed, others are skipped).
  Cheap checks (body cap -> 413, header `sha256=`+64 hex, <= 50 ids) precede any DB access. The GET
  handshake compares `hub.verify_token` with the integration/platform verify tokens and reflects
  `hub.challenge` only on a match. Rejections are a uniform HTTP 403 (reason only in WARN log, no secrets).
  Per-integration secrets live in `social_integration.app_secret_encrypted` / `verify_token_encrypted`
  (AES-256-GCM, V155), set write-only via `PUT /api/integrations/{id}/webhook-secrets`. Optional
  platform fallback (existing `social.{facebook,instagram,whatsapp}.app-secret` and
  `social.webhook.verify-token` = `META_WEBHOOK_VERIFY_TOKEN`) applies only when the integration has no own value. Flag
  `social.webhook.signature-validation-enabled` (default `true`, `false` only in `application-dev.yml`).

> A common `ChannelAdapter` interface as originally envisioned is realized in spirit (each
> channel has its own adapter/registry), but the concrete interface shapes differ per channel
> rather than sharing one generic Java interface across telephony/email/social.

### 3.5 Routing Engine

Implemented as `RoutingService` within the `queue` module, driven by RabbitMQ events rather
than a single synchronous in-process call chain:

```
contact.queued (RabbitMQ, cc.queue.contact-routing)
      |
      v
RoutingService: looks up queue config (routing_strategy: SKILL_BASED | ROUND_ROBIN |
                FIRST_AVAILABLE), available agents (v_queue_available_agents,
                AVAILABLE status + skills match for SKILL_BASED)
      |
      v
Assign contact to agent -> update contact.status=ASSIGNED -> publish assignment
      via WebSocket (/topic/user/{agentId}/events, type=CONTACT_ASSIGNED)
```

- `agent.status.changed` events (cc.queue.agent-status) trigger re-evaluation of the queue.
- `call.hangup` (cc.queue.routing-hangup) triggers queue cleanup/refresh.
- `contact.agent.direct` (cc.queue.agent-direct) handles direct assignment after a BLIND
  transfer to a specific agent.
- `WaitTimeEstimationService` (`@Scheduled`, every 30s) computes estimated wait time (EWT)
  per queue, published via WebSocket (`QUEUE_WAIT_UPDATE`).

Queue/agent availability reads are primarily against PostgreSQL (`v_queue_available_agents`
view, GIN-indexed `app_user.skills`/`queue.required_skills`) rather than a pure Redis-only
model as originally envisioned, though Redis is used for agent presence/heartbeats and for
guarding against duplicate dialer attempts (`SET NX`).

### 3.6 Data Warehouse Pipeline

```
PostgreSQL (operational: contact, campaign_contact, app_user, queue, ...)
      |
      |  EtlSyncService — @Scheduled(fixedDelayString = "${etl.sync.fixed-delay-ms:60000}")
      |  runContactSync() / runCampaignContactSync() / runAgentDimSync() / runQueueDimSync()
      v
ClickHouse 24.3 (DWH)
  - ContactDwRow (fact table for contacts)
  - CampaignDwRow (campaign attempt facts)
  - agent / queue dimension tables
      |
      v
Reporting / Admin UI (reports module, AdminMetricsController, EtlStatusController)
```

Each synced table tracks its own sync state (`etl_sync_state`, `markDone`/`markError`/
`checkLagAndAlert`), visible in the admin panel (`/api/admin/etl/status`,
`/api/admin/etl/trigger` for manual re-sync).

This corresponds to ADR-07 (replication to a DWH), but implemented as a **periodic polling
ETL**, not a transactional outbox + CDC pipeline. The DWH consumer (`EtlSyncService`) writes
via the ClickHouse JDBC driver (`ClickHouseDwWriter`). There is no `outbox` table and no
`dwh.cdc` RabbitMQ exchange in the implementation.

---

## 4. Data Architecture

> **As-built note:** the model below reflects the real schema (PostgreSQL 16, Flyway
> `V001`-`V073+`). For full table-by-table detail, indexes, ER diagrams and known schema
> inconsistencies, see `documentation/tech/06-database.md`.

### 4.1 Multi-Tenancy Strategy

**Approach (unchanged from ADR-02): shared schema, `tenant_id` column on every tenant-scoped
table, enforced in two layers.**

1. **Application layer:** every repository extends `TenantAwareRepository` and calls
   `assertSameTenant(entity.getTenantId())` before `save()`/`update()`, comparing the
   entity's `tenant_id` against `TenantContext` (ThreadLocal, populated by `TenantFilter`
   from the validated JWT). This check catches mistakes *before* the SQL is issued.
2. **PostgreSQL Row-Level Security (RLS):** introduced in `V012` as defense-in-depth. The
   application executes `SET LOCAL app.current_tenant_id = '<uuid>'` (via
   `set_tenant_context()`, `V023`) at the start of each transaction; RLS policies read this
   via `current_setting('app.current_tenant_id', TRUE)::UUID`. Tables with RLS enabled
   include `customer`, `contact`, `campaign`, `queue`, `app_user`, `ivr_tree`, `audit_log`,
   `email_message`, `social_message`, `social_integration`, `agent_group`, `agent_break`,
   `tenant_twilio_config`, `tenant_ai_config`, `phone_number`, `phone_routing_rule`,
   `contact_transcription`, `contact_ai_summary`, `custom_disposition`, `disposition_set(_item)`,
   `contact_event`.
3. **Database roles:** `app_user` (DB role, NOBYPASSRLS — used by the running application)
   vs. `admin_user` (BYPASSRLS — used by Flyway and cross-tenant ETL/admin operations).
4. **Known inconsistency:** a few newer migrations (`V059`, `V064`, `V067`, `V068`) use
   `app.tenant_id` instead of the established `app.current_tenant_id` convention — flagged
   as a fix candidate, not yet corrected.
5. `audit_log.tenant_id` is nullable (NULL = global/system event, e.g. tenant creation).

### 4.2 Core Data Model (simplified)

```
TENANT (1) ──────────────────────────────── (N) APP_USER
    |   config JSONB (limits, channels)          role: ADMIN | SUPERVISOR | AGENT
    |                                             status: ACTIVE/AVAILABLE/BUSY/BREAK/
    |                                                      AFTER_CONTACT/OFFLINE/INACTIVE
    |                                             skills JSONB (GIN) — skill-based routing
    |
    ├─── (N) CUSTOMER (phone/email JSONB arrays, gdpr_consent, soft-delete)
    |         └─ (N) CONTACT  ── partitioned by started_at (monthly)
    |                  ├─ channel: PHONE | EMAIL | SOCIAL_FACEBOOK | SOCIAL_INSTAGRAM |
    |                  |           SOCIAL_WHATSAPP
    |                  ├─ status: IVR|QUEUED|ASSIGNED|ACTIVE|ON_HOLD|COMPLETED|ABANDONED|
    |                  |          ERROR|NOT_REACHED|TRANSFERRED
    |                  ├─ (N) CONTACT_EVENT (stage history: IVR/QUEUE/AGENT/...)
    |                  ├─ (0..1) CONTACT_TRANSCRIPTION, CONTACT_AI_SUMMARY
    |                  ├─ (N) EMAIL_MESSAGE  (channel=EMAIL)
    |                  └─ (N) SOCIAL_MESSAGE (channel=SOCIAL_*)
    |
    ├─── (N) CAMPAIGN ── (N) CAMPAIGN_CONTACT (LIST-partitioned per campaign; only the DEFAULT partition exists)
    |         ├─ dialer_type: PROGRESSIVE|PREDICTIVE|MANUAL
    |         ├─ M:N CAMPAIGN_AGENT / CAMPAIGN_AGENT_GROUP (or all_agents=TRUE)
    |         └─ queue_id (nullable FK -> QUEUE)
    |
    ├─── (N) QUEUE (routing_strategy, required_skills JSONB GIN, wait_config)
    |         └─ M:N QUEUE_AGENT, AGENT_GROUP / AGENT_GROUP_MEMBER
    |
    ├─── (N) SCHEDULED_CALLBACK (campaign_id/agent_id/customer_id nullable)
    |
    ├─── (N) IVR_TREE (definition JSONB: nodes/transitions, versioned) + IVR_AUDIO
    |
    ├─── (N) PHONE_NUMBER -> PHONE_ROUTING_RULE (-> IVR_TREE or QUEUE)
    |
    ├─── (N) CUSTOM_DISPOSITION (scope: campaign XOR queue) / DISPOSITION_SET(_ITEM)
    |
    ├─── (N) EMAIL_TEMPLATE, EMAIL_ROUTING_RULE
    |
    ├─── (N) SOCIAL_INTEGRATION (OAuth tokens, AES-256 encrypted)
    |
    ├─── (N) AGENT_BREAK
    |
    ├─── (1) TENANT_TWILIO_CONFIG, (1) TENANT_AI_CONFIG (both AES-256-GCM encrypted secrets)
    |
    └─── (N) AUDIT_LOG (partitioned by created_at, monthly)
```

### 4.3 Key Entity Notes

- **`app_user`** (not `user` — reserved word in PostgreSQL): `role` (ADMIN/SUPERVISOR/AGENT),
  `status` (account vs. availability), `skills JSONB` (GIN-indexed array for skill-based
  routing), `mfa_secret`/`mfa_enabled`, soft-delete via `is_deleted`.
- **`customer`**: GDPR-aware — `phone`/`email` as JSONB arrays, `custom_fields JSONB`,
  `gdpr_consent JSONB`, `is_deleted` + `anonymize_customer()`/`export_customer_data()`
  functions, fuzzy search via `pg_trgm` (`search_customers()`).
- **`contact`**: the core interaction record, **RANGE-partitioned monthly on `started_at`**
  (composite PK `(contact_id, started_at)`). `agent_id`/`customer_id` are `ON DELETE SET NULL`
  to support GDPR erasure without losing aggregate history. `duration_seconds` is
  trigger-maintained.
- **`campaign_contact`**: declaratively **LIST-partitioned per `campaign_id`**, but only the
  `campaign_contact_default` partition exists — nothing creates per-campaign partitions
  (ADR DB-070, option A: leave as is; do not add `PARTITION OF` manually). Archiving to
  `campaign_contact_archive` is done by `archive_completed_campaign_contacts()` (V015), called
  by `CampaignArchiveJob` (04:00 UTC), which is **disabled by default**
  (`retention.campaign-archive.enabled=false`). Message-content retention (EPIC-30):
  `DESIGN-message-retention-and-partitioning.md`.
- Secrets (`tenant_twilio_config`, `tenant_ai_config`) are encrypted at rest with
  AES-256-GCM via JPA `AttributeConverter`s, stored as `Base64(IV‖ciphertext)`.

Full DDL, indexes, partitioning helper functions and Mermaid ER diagrams:
`documentation/tech/06-database.md` §3-4.

### 4.4 Redis Data Structures

| Key Pattern | Type | Content |
|-------------|------|---------|
| `jwt:blacklist:{jti}` | String (TTL = token expiry) | revoked access-token marker |
| `session:agent:{userId}` | Hash (TTL 8 h) | agent status snapshot (status, break start) |
| `presence:sessions:{tenantId}:{userId}` | Sorted set | live STOMP sessions → epoch ms of last signal (CONNECTED/SUBSCRIBE/`/app/ping`); alive within `agent.presence.session-ttl-ms` (BE-210) |
| `presence:last-seen:{tenantId}:{userId}`, `presence:closed:*`, `presence:epoch` | String | last presence signal, closed-session markers (late ping ignored), registry epoch sentinel (detects a flushed Redis) |
| `ivr:session:{callId}` | Hash/String | voicebot conversation session state (shared with `voicebot/`) |
| `ivr:pending:{conference\|hangup\|audio}:{tenantId}:{callSid}` | String (JSON, TTL `ivr.pending-state.ttl`, default 2 min) | IVR state handed between consecutive Twilio webhooks of one call (conference context after QUEUE_TRANSFER, hangup / play-audio prompts); read once with atomic `GETDEL`, so any instance can serve the next webhook; tenant is part of the key (a foreign `tenantId` never hits or destroys the state); value = UUIDs + prompt text AFTER variable substitution, so it may contain values collected by `COLLECT_DTMF` - treat as personal data, hence the short TTL (BE-177) |
| Dialer de-duplication locks | String (`SET NX`) | prevents double-dialing the same `campaign_contact` record |
| `etl:alert:{table}:{alertType}` | String (`SET NX PX`, TTL = `etl.sync.alert-cooldown-ms`, default 15 min) | cooldown slot of an `etl.lag.alert` (`alertType` = `DATA_LAG` \| `JOB_STALE` \| `JOB_ERROR`); shared by all instances, deleted on recovery (BE-214) |
| Tenant/queue config caches | Hash/String | short-TTL caches to avoid repeated PostgreSQL reads |

> The original plan's Redis-only "queue depth / sorted-set of waiting contacts" model is
> **not** the primary mechanism in the as-built system — queue/agent availability is read
> primarily from PostgreSQL (`v_queue_available_agents`), with Redis used for presence,
> session/auth state, and dialer locking. See `documentation/tech/02-architecture.md` §2.5 and
> `documentation/tech/06-database.md`.

### 4.5 Data Warehouse Schema (ClickHouse)

Populated by `EtlSyncService` (periodic, not CDC — see §3.6):

```
ContactDwRow      -- fact table: one row per contact (channel, direction, status,
                  -- durations, disposition, agent/queue/campaign references)
CampaignDwRow     -- fact table: campaign attempt outcomes
agent dimension   -- via runAgentDimSync()
queue dimension   -- via runQueueDimSync()
```

Sync status/lag is tracked per table in `etl_sync_state` (PostgreSQL) and surfaced via
`EtlStatusController` / `AdminMetricsController` (`/api/admin/etl/status`).

- **Data lag** (BE-212) = age of the oldest source change not yet synced to the DW
  (`MIN(effective_ts) WHERE effective_ts > last_synced_at`, same CDC source/filters as the fetch);
  `0` when nothing is pending. `last_synced_at` is the CDC watermark, not the run time, so an idle
  source never raises a lag alert.
- **Job liveness** (`checkJobLiveness`, every `etl.sync.liveness-check-interval-ms`, default 60 s):
  alerts when `status = ERROR` or the newest of `last_run_at` / `updated_at` (heartbeat refreshed
  after every written batch) is older than `etl.sync.liveness-threshold-ms` (default 5 min, keep
  ≥ 3 × `etl.sync.fixed-delay-ms`).
- **Liveness in the status API** (BE-223): `GET /api/admin/etl/status` additionally returns per table
  `stale` (Boolean, computed by the same `EtlSyncServiceImpl#evaluateStale` as `JOB_STALE`; `null` when the
  job never ran), `lastActivityAt` (`max(last_run_at, updated_at)`, ISO-8601 UTC) and `livenessThresholdMs`
  (`etl.sync.liveness-threshold-ms`). There is no separate ETL on/off flag: when the jobs do not run, the
  heartbeat is not written and `stale` turns `true` after the threshold. The age is computed against the
  DB clock (`NOW()` read in the same query as the timestamps), for both the status and the alert. `stale` uses
  the same time predicate as `JOB_STALE`, but the alert additionally skips non-CDC tables and `ERROR` rows
  (alerted as `JOB_ERROR`), while the status reports `stale` for every row. Null fields are omitted in JSON
  (`non_null`). Known limitation: a job that never ran (`last_run_at` NULL) yields no `stale` and no alert, so
  a scheduler dead since install is not detected.
- Alerts are logged as `[ETL][ALERT]` and published to `cc.events` / `etl.lag.alert` with
  `alertType` = `DATA_LAG` | `JOB_STALE` | `JOB_ERROR` (`errorMessage` truncated to 200 chars).
- **Alert cooldown** (BE-214): the broker message for a `(table, alertType)` pair is sent once per
  `etl.sync.alert-cooldown-ms` (default 15 min) via Redis `SET NX PX` on `etl:alert:{table}:{alertType}`
  (shared by all instances, so duplicate alerts from several instances are also suppressed). Recovery
  (cycle `DONE`, liveness OK, lag below threshold) deletes the key, so the next entry into the state
  (e.g. `DONE` → `ERROR`) alerts at once; a persistent state re-alerts after the TTL. A `RUNNING` sample
  does not count as recovery. The slot value is a unique owner token: after taking the slot the service
  re-reads the job state, and if it recovered in the meantime (a cycle ended `DONE` between the liveness
  read and the `SET NX`) it drops the alert and deletes the slot only if it still holds its own token, so
  a late thread can neither send a false alert nor leave a slot that mutes the next real one (`JOB_STALE`
  gets the same check; `DATA_LAG` is evaluated and cleared by the same per-table cycle thread). Redis
  failure = fail-open (alert sent, WARN logged); a failed slot delete (recovery) only delays the next
  alert for that state until the TTL; `0` disables the cooldown. Accepted behaviour: a job flapping
  `ERROR`/`DONE` alerts on every new `ERROR` (each one follows a real recovery), i.e. at most one alert per
  cycle per table — the pre-BE-214 rate, never worse — so no extra "last sent" spacing key is kept. The `[ETL][ALERT]` WARN log is written on every check; payload contract unchanged. Cross-instance
  exclusion of the ETL cycles is provided by ShedLock (BE-172, see §8.6); the cooldown above remains the guard against
  duplicate alerts.
- **CDC cursor** (BE-213): the watermark is derived only from rows actually fetched and written
  (no table-wide `MAX`). `runCdcLoop` pages with a keyset cursor `(effective_ts, id)` up to
  `etl.sync.max-batches-per-cycle` × `etl.sync.fetch-limit` rows per cycle; after a full batch the
  watermark stops just below the last timestamp, so a cut tie group is re-read (DW upserts are
  idempotent). The watermark is advanced monotonically after every written batch. After a mid-cycle
  failure the lag check uses the marker persisted by the last successful advance (BE-216).
  ClickHouse aggregates fed by materialized views over-count re-read rows (BE-215).
- **Upper bound of the fetch and long transactions** (BE-213, BE-216): `updated_at`/`created_at` are
  stamped with `NOW()` = transaction *start* (triggers V002/V007, `DEFAULT NOW()`), so a transaction that
  commits late would land below an already advanced watermark. A row is fetched only when
  `effective_ts <= LEAST(NOW(), oldest open write transaction start) - etl.sync.safety-window-ms`
  (default 60 s). The bound is computed by a separate statement executed *before* each fetch and passed as
  a parameter (autocommit, READ COMMITTED: every statement takes its own snapshot): reading
  `pg_stat_activity` inside the fetch itself would happen after the data snapshot, and a long transaction
  committing in between would be invisible both in the data and in the guard. "Open write transaction" = a `client backend` of this database in `pg_stat_activity`
  with `backend_xid IS NOT NULL`, excluding the ETL's own backend
  (`etl.sync.open-transaction-guard-enabled`, default `true`). A row written by such a transaction has
  `effective_ts >= xact_start`, so the cursor cannot pass it before the commit, however long the
  transaction runs (e.g. a bulk update); it is delivered in the cycle after the commit. No schema change.
  Since BE-222 every *application* writer of the CDC tables stamps the timestamps in the database inside the
  writing transaction: the `campaign_contact` import INSERT sets `created_at = clock_timestamp()` (always >=
  `xact_start`, yet distinct per row, so the CSV order inside a 1000-row chunk survives for the dialer pick and
  pagination; every ORDER BY on `created_at` also has a `record_id` tiebreaker); its `ON CONFLICT DO UPDATE`
  path sets `updated_at = NOW()` explicitly (trigger V009 confirms it); `ContactRepository#insert` writes
  `created_at` (and `updated_at` when the caller asks) as `NOW()` and reads them back with `RETURNING` into the
  entity; all UPDATEs go through the V007/V009 triggers (`NEW.updated_at := NOW()`, overriding any value the
  application sends). The guarantee `effective_ts >= xact_start` therefore holds for every such row,
  independent of the safety window. Caveats: one-off migrations that copy old timestamps (V088 move from
  `contact_default`) do not obey it, and the trigger guarantee is void while triggers are off
  (`session_replication_role = replica`, `DISABLE TRIGGER`, as V137 does once for `campaign`). The window stays
  subtracted from the guard as defence in depth (a future writer stamping the time in Java, manual SQL with an
  explicit timestamp). The CDC keyset cursor orders by `(effective_ts, id)`, so ties stay deterministic.
  Limits: (1) any long-lived write transaction — even an unrelated one (retention purge, bulk
  maintenance) — holds the cursor back for its duration; the lag grows and `DATA_LAG` fires after 30 min
  (its WARN log names the blocking backend: pid, state, `application_name`, `xact_start`). A connection
  stuck `idle in transaction` after a write blocks the cursor indefinitely, so set
  `idle_in_transaction_session_timeout` (e.g. a few minutes) on the application role (relates to BE-150).
  No Micrometer gauge for the age of the blocking transaction exists: the ETL service has no
  `MeterRegistry` today, so this is left as a follow-up;
  (2) a transaction that has only read so far has no xid and is invisible to the guard — if it writes
  later, only the window protects it (read-only phase longer than the window, then a write);
  (3) `pg_stat_activity` masks `xact_start`/`backend_xid` of sessions of *other roles* unless the reading
  role is a superuser or a member of `pg_read_all_stats` (same-role sessions stay visible). Today the
  application role is a superuser/BYPASSRLS role (full visibility); for the future `cc_app` role
  (BE-150, EPIC-31) either every writer — application, Flyway owner, DBA sessions — must run as that
  role or `cc_app` must be granted `pg_read_all_stats` (otherwise the guard silently degrades to the
  window-only behaviour). At startup (`ApplicationReadyEvent`) the service checks
  `rolsuper OR pg_has_role(current_user, 'pg_read_all_stats', 'USAGE')` and logs a loud WARN when the guard
  would be blind (the application keeps running); a WARN is also logged when
  `etl.sync.open-transaction-guard-enabled=false`; (4) prepared (2PC) transactions are not listed in `pg_stat_activity` (not
  used); (5) with `safety-window-ms = 0` two transactions started in the very same microsecond could tie
  at the cap (irrelevant with the default window).

---

## 5. API Design

### 5.1 API Style and Conventions

- **Style:** REST over HTTPS
- **Format:** JSON (application/json); multipart/form-data for file uploads (CSV import,
  IVR audio upload)
- **Path prefix:** `/api/...` — **no `/api/v1/` version prefix** in the implementation
  (versioning is not yet a concern; revisit if/when a breaking v2 is needed)
- **Documentation:** springdoc-openapi, Swagger UI at `/swagger-ui.html`
- **Authentication:** Bearer JWT in `Authorization` header (except endpoints listed in
  `TenantFilter.PUBLIC_PATH_PREFIXES` and `SecurityConfig` permit-list, e.g. `/api/auth/**`,
  `/api/public/**`, Twilio/social webhook callbacks)
- **Pagination:** Spring Data `Pageable` (`?page=&size=&sort=`) for list endpoints
- **Error format:** standard Spring `ProblemDetail`/exception-handler JSON
  (`status`, `error`, `message`, `path`, `timestamp`)

### 5.2 Key Endpoint Groups (representative, not exhaustive)

```
Authentication (auth, public)
  POST   /api/auth/login
  POST   /api/auth/refresh
  POST   /api/auth/logout
  POST   /api/auth/mfa/verify
  POST   /api/auth/password/reset-request
  POST   /api/auth/password/reset
  GET    /api/public/tenants               # tenant list for login screen (no auth)

Tenants (tenant, admin-only)
  GET    /api/tenants
  POST   /api/tenants
  GET    /api/tenants/{tenantId}
  PATCH  /api/tenants/{tenantId}
  GET    /api/admin/metrics                 # cross-tenant admin dashboard
  GET    /api/admin/etl/status              # EtlSyncService lag per table
  POST   /api/admin/etl/trigger

Users (user)
  GET    /api/users
  POST   /api/users
  GET    /api/users/{userId}
  PATCH  /api/users/{userId}
  PUT    /api/users/{userId}/status         # agent sets own presence (AVAILABLE/BUSY/...)
  PUT    /api/users/{userId}/skills

Customers (customer)
  GET    /api/customers?q={search}          # fuzzy search via pg_trgm
  POST   /api/customers
  GET    /api/customers/{customerId}
  PATCH  /api/customers/{customerId}
  DELETE /api/customers/{customerId}/gdpr-erase
  GET    /api/customers/{customerId}/export # GDPR Art. 20
  GET    /api/customers/{customerId}/contacts (v_customer_timeline)

Contacts (contact)
  GET    /api/contacts
  GET    /api/contacts/{contactId}
  PATCH  /api/contacts/{contactId}/disposition
  POST   /api/contacts/{contactId}/transfer

Campaigns (campaign)
  GET    /api/campaigns
  POST   /api/campaigns
  GET    /api/campaigns/{campaignId}
  PATCH  /api/campaigns/{campaignId}
  POST   /api/campaigns/{campaignId}/start
  POST   /api/campaigns/{campaignId}/pause
  POST   /api/campaigns/{campaignId}/stop
  POST   /api/campaigns/{campaignId}/contacts (multipart CSV import)
  PUT    /api/campaigns/{campaignId}/agents          # campaign_agent / campaign_agent_group

Queues / Agent Groups / Breaks (queue, agentgroup, agentbreak)
  GET    /api/queues
  POST   /api/queues
  GET    /api/queues/{queueId}
  PUT    /api/queues/{queueId}
  GET    /api/queues/{queueId}/agents       # v_queue_available_agents
  GET    /api/agent-groups
  POST   /api/agent-groups
  GET    /api/agent-breaks?agentId=&from=&to=
  POST   /api/agent-breaks

IVR / Telephony / Dialer / Phone Numbers (ivr, telephony, dialer, phonenumber)
  GET    /api/ivr
  POST   /api/ivr
  GET    /api/ivr/{ivrId}
  PUT    /api/ivr/{ivrId}
  POST   /api/ivr/{ivrId}/activate
  POST   /api/telephony/webhooks/voice      # Twilio TwiML webhook (public)
  POST   /api/telephony/calls               # initiate outbound call
  GET    /api/phone-numbers
  PUT    /api/phone-numbers/{id}/routing-rules

Recordings (recording)
  GET    /api/recordings/{recordingId}
  GET    /api/recordings/{recordingId}/stream  # presigned MinIO/S3 URL redirect

Reports / Telemetry / Admin (reports, telemetry, admin)
  GET    /api/reports/agents?from=&to=
  GET    /api/reports/campaigns/{campaignId}
  GET    /api/reports/export?type=&from=&to=
  POST   /api/telemetry/logs                # frontend log ingestion

Email / Social (email, social)
  GET    /api/email/templates
  POST   /api/email/messages/{id}/reply
  GET    /api/social/integrations
  POST   /api/social/oauth/connect
  POST   /api/social/webhooks/{platform}    # public webhook callbacks

Dispositions (disposition)
  GET    /api/disposition-sets
  POST   /api/disposition-sets
  GET    /api/custom-dispositions?campaignId=|queueId=

Audit Log (auditlog)
  GET    /api/audit-log?from=&to=&entityType=
```

> For the full per-module endpoint inventory (request/response DTOs, query params,
> `@PreAuthorize` rules), see `documentation/tech/04-backend.md`.

### 5.3 WebSocket API

```
STOMP over native WebSocket, endpoint: /ws-native (no SockJS fallback)

Auth: WebSocketAuthInterceptor validates the JWT on STOMP CONNECT and builds a
      StompPrincipal (userId, tenantId, role) used for topic authorization.

Subscriptions (server -> client):
  /topic/user/{userId}/events            # per-agent: assignments, call state, notifications
  /topic/tenant/{tenantId}/queue          # every role of the tenant (BE-235): QUEUE_UPDATE queued-contact snapshot
  /topic/tenant/{tenantId}/agents         # SUPERVISOR/ADMIN only (BE-235); currently has no publisher
  /topic/tenant/{tenantId}/supervisor     # supervisor: live KPI/dashboard updates
  (Not existing: /topic/tenant/{id}/queue/{queueId} — QUEUE_WAIT_UPDATE goes through .../supervisor. SUBSCRIBE is
   allow-listed per principal, see §6.4; KPI metrics travel on .../supervisor as SUPERVISOR_METRICS.)

AGENT role subscribes its own /topic/user/{userId}/events and its tenant's .../queue, nothing else (BE-235).
  user topic (unicast): AGENT_STATUS_CHANGED (own only), CONTACT_ASSIGNED, CALL_INCOMING (only when assigned to it),
  CALL_OUTBOUND, CALL_HANGUP, CALL_TRANSFER_CONSULT, CALL_CONSULT_CANCELLED, CALL_CONSULT_ANSWERED,
  CALL_BRIDGE_COMPLETE, CONTACT_MESSAGE_RECEIVED, RECORDING_READY, VOICE_ENDPOINT_CHANGED.
  queue topic: QUEUE_UPDATE - one publication per refresh, visible to every role of the tenant.
CALL_INCOMING without an agent (before routing) goes to supervisors only. Colleague statuses are not pushed to agents;
the transfer list reads them over REST (GET /api/telephony/transfer/agents).
Release note (BE-235 deployment): deploy the backend first (all instances), then the frontend; roll back in the
reverse order (frontend first, then backend). After the backend deploy, and after any rollback, users must reload open
tabs: an old agent tab still subscribes .../agents, gets WS_FORBIDDEN and stops receiving ALL events until reload.
A new frontend against an old backend breaks every role (.../queue is refused). There is no compatibility shim.

Representative WsEvent types (server -> client):
  CONTACT_ASSIGNED     { contactId, channel, customerId, customerName, remoteAddress }
  CONTACT_ENDED        { contactId, durationSeconds }
  AGENT_STATUS_CHANGED { agentId, status, statusSince, reason? }   # reason = PRESENCE_TIMEOUT on auto-OFFLINE
  QUEUE_WAIT_UPDATE    { queueId, depth, estimatedWaitSeconds }
  SYSTEM_NOTIFICATION  { severity, message }

Presence (BE-210, FE-164): the client sends STOMP SEND /app/ping after connect and every 30 s
(plus on visibilitychange/online/focus). AgentPresenceSweeper (every
agent.presence.sweep-interval-ms, and once after startup) switches agents without presence
to OFFLINE: AVAILABLE/AFTER_CONTACT/BREAK after agent.presence.grace-period-ms (90 s), BUSY
only without an ACTIVE/ON_HOLD PHONE contact after agent.presence.busy-orphan-timeout-ms
(10 min). The write is a conditional UPDATE on the previously read status; a Redis outage or
flush restarts the grace period. The client also resyncs its own status via GET /users/me
every 60 s and never auto-restores AVAILABLE after a reconnect.

Internal relay: RabbitToWebSocketRelay consumes the cc.queue.ws-relay-* queues (fixed names = one shared queue
per event group, competing consumers: each Rabbit event is handled by exactly ONE instance) and passes it to
WebSocketEventBroadcaster. All publishers (the relay, SupervisorMetricsService, WaitTimeEstimationService,
ContactAssignmentMonitor, ...) go through WebSocketEventBroadcaster - it is the only user of the broker template.

Multi-instance delivery (BE-175, ADR-14 option B, §11.14): every instance keeps its own in-memory SimpleBroker;
WebSocketEventBroadcasterImpl -> WebSocketFanoutPublisher delivers the event to the local broker and publishes an
envelope to the Redis channel cc:ws:fanout:<environment>; WebSocketFanoutSubscriber on every OTHER instance validates it and hands
it to its local broker. Destinations and the frontend are unchanged.

   publisher instance A                         Redis pub/sub                    instance B (and C ...)
   broadcaster.sendToX(...)                   channel cc:ws:fanout
     |- serialize once (messaging converter)        |                         WebSocketFanoutSubscriber (1 ordered thread)
     |- local SimpleBroker.send  --> sessions on A  |                          |- size / JSON / version checks
     '- envelope {v,src,dest,tenantId,ts,payload}  |                          |- src == own id?  ignore (no duplicate)
         -> 1 ordered publisher thread -- PUBLISH ->'-- every instance ------>|- dest in the SUBSCRIBE allow-list (§6.4)
                                                                              |- tenant topics: envelope tenant == dest tenant
                                                                              '- local SimpleBroker.send --> sessions on B
```

### 5.4 Voicebot API (internal network only)

```
POST /voicebot/turn
  Request:  { tenantId, callId, sessionId, audio? | text?, context }
  Response: { responseText, audioUrl?, action, escalate: bool }

POST /ai/summarize
  Request:  { tenantId, contactId, transcript }
  Response: { summary }

POST /ai/transcribe
  Request:  audio (multipart) / { tenantId, callId }
  Response: { text, segments[] }

GET /health
  Response: { status: "ok" }
```

> Original plan's `/chatbot/process`, `/tts/synthesize`, `/classify/intent` are **not
> implemented**; a text chatbot for social/chat channels remains a future feature.

---

## 6. Security Architecture

### 6.1 Filter Chain (critical order)

```
HTTP Request
   |
   v
JwtAuthFilter        -- parses JWT (RS256), checks Redis blacklist, sets SecurityContext
   |
   v
TenantFilter         -- re-parses JWT, sets TenantContext (tenantId, userId, role) + MDC;
   |                     skips verification for PUBLIC_PATH_PREFIXES
   v
UsernamePasswordAuthenticationFilter -- effectively a no-op (stateless, no sessions)
   |
   v
ExceptionTranslationFilter -- AccessDeniedException / AuthenticationException -> RFC 7807
   |
   v
Controller (@PreAuthorize, @EnableMethodSecurity)
```

This exact order (`JwtAuthFilter -> TenantFilter -> UsernamePasswordAuthenticationFilter`)
is enforced in `SecurityConfig` and is a **hard project rule** (see `CLAUDE.md`) — `JwtAuthFilter`
handles Spring Security authorization (roles/`@PreAuthorize`), `TenantFilter` handles
multi-tenancy (`TenantContext` ThreadLocal + DB session variable for RLS).

### 6.2 Authentication (JWT)

`JwtService`/`JwtParser` issue and verify **RS256**-signed JWTs. Claims:

| Claim | Meaning |
|---|---|
| `sub`, `email` | user's email |
| `tenant_id`, `tenant_name` | tenant UUID and display name |
| `user_id` | user UUID |
| `role` | `SUPER_ADMIN` \| `ADMIN` \| `SUPERVISOR` \| `AGENT` (`SUPER_ADMIN` has no `tenant_id`/`tenant_name`) |
| `jti` | BE-347: random id, unique per token (RS256 signing is deterministic, so identical claims in the same second used to give an identical token string, which a blacklist entry of the previous token would then revoke) |
| `sid` | login session id (refresh-token family), stable across rotation |
| `mfaVerified` | `true` once TOTP has been completed (informational, not enforced) |
| `pending` | BE-347: `MFA` \| `PASSWORD_CHANGE`, present ONLY on tokens of an unfinished login; absent = full token |
| `iss` | `jwt.issuer` (default `contact-center`) |
| `exp`/`iat` | access token TTL = 900s (15 min) |

- **Refresh token:** UUID v4, stored hashed (SHA-256) in `refresh_token`, TTL 604800s
  (7 days). `POST /api/auth/refresh` exchanges it for a new access token and rotates the
  refresh token.
- **Logout:** `POST /api/auth/logout` revokes the refresh token in PostgreSQL and adds the
  access token's JTI to the Redis blacklist (`TokenBlacklistService`, TTL = remaining token
  lifetime). `JwtAuthFilter` checks this blacklist on every request.
- **MFA (TOTP, RFC 6238):** `MfaService` — SHA1, 6 digits, 30s period, ±1 step tolerance.
  Replay protection via `mfa:used:{userId}:{code}` in Redis (TTL 90s). Flow:
  `GET /api/auth/mfa/setup` (generates secret + QR code) -> user scans in an authenticator
  app -> `POST /api/auth/mfa/verify` -> JWT reissued with `mfaVerified=true` (no `pending`).
- **Enforcement (BE-347):** login of an MFA account or one with a forced password change returns a token carrying
  `pending` (password change first, then MFA). Such a token opens only `mfa/verify` / `change-password` (per step) and
  `logout`; any other authenticated request gets **403** `application/problem+json` with `code` =
  `MFA_REQUIRED` / `PASSWORD_CHANGE_REQUIRED` (not 401, so clients do not loop on refresh). One gate, `JwtAuthFilter`;
  STOMP CONNECT is refused with `AUTH_INCOMPLETE`. TOTP state is kept per refresh-token family
  (`refresh_token.mfa_verified`): `mfa/verify` marks the family, rotation inherits it, `/refresh` of an unverified family
  of an MFA account returns a pending token with `mfaRequired=true`. `mfa/verify` allows 5 codes per user per 15 min
  (Redis, one atomic Lua call), then 429 with `Retry-After` = the real remaining seconds of the window. If an
  administrator forced a password change after the login started, `mfa/verify` returns a PASSWORD_CHANGE-pending token
  and `passwordResetRequired: true` in the body (absent otherwise). A logout with a pending token revokes the family
  and blacklists the token, but changes neither the agent status nor the user's pending-login marker.
  - **Lockout trade-off:** the limit is per user (per IP or per session would allow unlimited guessing through new
    logins), so anyone who knows the password can burn the 5 attempts and block the real user from `mfa/verify` for up to
    15 minutes, repeatedly. Sessions already verified are unaffected. Every blocked attempt increments
    `security.mfa.attempts.blocked` (alert on a sustained rate); there is also a WARN log.
  - **Redis eviction:** the counter (`rate:mfa:*`) lives in Redis; an evicted key silently resets the budget. The
    compose files use `allkeys-lru`, which can evict it (a `volatile-*` policy can too, the keys carry a TTL, and a key
    prefix cannot protect anything because the policy is instance-wide). Ops must run the security keys (`rate:*`,
    `mfa:used:*`, `jwt:blacklist:*`, revoked-since markers) on an instance with `noeviction` (or at least alert on
    `evicted_keys > 0` and memory above 80%). Not changed in the compose files by BE-347.
- **Rollout / rollback (BE-347):** tokens issued before the rollout have no `pending` claim and are accepted by a new
  instance until they expire (access TTL 15 min); during a rolling deploy old instances also accept tokens without
  `pending`. A rollback reopens that window (old code ignores `pending`, so a pending token becomes a full token). After
  the deploy, sessions of MFA accounts (existing refresh-token rows have `mfa_verified=false`) and users with
  `password_reset_required` are asked once, at their next refresh. Deploy backend and frontend together: a new backend
  with an old frontend leaves MFA users unable to complete the web login.

### 6.3 Authorization (RBAC)

`@EnableMethodSecurity(prePostEnabled = true)` + `@PreAuthorize` at controller-method level.
Roles (`ADMIN`, `SUPERVISOR`, `AGENT`) come from the `role` JWT claim
(`AppUserDetails.getAuthorities()` adds the `ROLE_` prefix). `tenant_id` is **never** trusted
from the request body — always sourced from `TenantContext`.

URL-level rules in `SecurityConfig` (order matters — first matching matcher wins):
- `/api/admin/**` -> `ADMIN`
- `GET/PATCH /api/tenants/*/config` -> `ADMIN` or `SUPERVISOR` (must precede the general
  `/api/tenants/**` rule)
- `/api/tenants/**` -> `ADMIN`
- `/api/supervisor/twilio-config/**`, `/api/supervisor/ai-config/**` -> `SUPERVISOR`
- `POST /api/contacts/*/ai-summary` -> `AGENT`/`SUPERVISOR`/`ADMIN`
- everything else -> `authenticated()`

**New public endpoint = changes in two places** (project rule, see `CLAUDE.md`):
1. `SecurityConfig.securityFilterChain()` — `requestMatchers(...).permitAll()`
2. `TenantFilter.PUBLIC_PATH_PREFIXES` (and, if `JwtAuthFilter` itself must be skipped,
   `JwtAuthFilter.PUBLIC_PATH_PREFIXES` too)

Current public prefixes: `/actuator/health`, `/api-docs`, `/swagger-ui`, `/api/auth/login`,
`/api/auth/refresh`, `/api/public/`, `/webhooks/`, `/api/webhooks/`,
`/api/telephony/webhook/**`, `/api/telephony/hold-music`, `/api/oauth/*/callback`, `/ws/**`,
`/ws-native/**`, `/api/logs`.

### 6.4 WebSocket Authentication

`/ws` and `/ws-native` are public at the HTTP-upgrade level (`SecurityConfig`), but
`WebSocketAuthInterceptor` validates the JWT on the STOMP `CONNECT` frame and builds a
`StompPrincipal(userId, tenantId, role)`; a missing/invalid JWT rejects the CONNECT.

**SUBSCRIBE/SEND authorization (BE-229).** `StompDestinationAuthorizationInterceptor` (registered after the auth
interceptor) enforces an allow-list from the CONNECT principal only (client headers are ignored): SUBSCRIBE
`/topic/user/{ownUserId}/events` (any role), `/topic/tenant/{ownTenantId}/queue` (any role of that tenant, BE-235),
`/topic/tenant/{ownTenantId}/agents` and
`/topic/tenant/{ownTenantId}/supervisor` (SUPERVISOR/ADMIN only; `agents` since BE-235, an AGENT gets
`insufficient_role`), exact lowercase-UUID regex; everything else (wildcards, foreign user/tenant, `/user/**`, `/app/**`)
-> ERROR frame + session closed, WARN log and counter `ws.stomp.rejected{command,reason}`. SEND is allowed only to
`/app/ping` (legacy `/app/agent/status` has no handler and is dropped silently); SEND to `/topic/**` is rejected.
The command set is default-deny (CONNECT/STOMP via JWT; SUBSCRIBE, UNSUBSCRIBE, SEND, ACK, NACK, DISCONNECT; BEGIN/COMMIT/ABORT rejected).
Role and tenant are frozen at CONNECT for the lifetime of the session, so a role change by an admin closes the
user's sessions on all instances (`ROLE_CHANGED`, BE-233) and revokes the tokens issued before it; the client has to
refresh the token and reconnect, and must choose its subscriptions from the role in the new token.
A new destination must be added to this allow-list (and its tests) together with `WebSocketEventBroadcasterImpl`.

**STOMP ERROR code contract (BE-236, BE <-> FE).** Every rejected frame gets an `ERROR` frame carrying a native header
`code` (stable, do not rename; FE-171 classifies by it instead of matching the `message` text). The `message` header is
unchanged for expected rejections. `StompErrorCodeHandler` (registered via `registry.setErrorHandler`) unwraps the cause
chain (`MessageDeliveryException` -> ... -> `StompRejectedException`, bounded depth, cycle-safe); the interceptors throw
`StompRejectedException(WsErrorCode, message)`.

| `code` | Meaning | Source |
|---|---|---|
| `WS_TOKEN_MISSING` | CONNECT/STOMP without a JWT | `WebSocketAuthInterceptor` |
| `WS_TOKEN_EXPIRED` | JWT expired (`exp`); client should refresh the token and reconnect | `WebSocketAuthInterceptor` |
| `WS_TOKEN_INVALID` | JWT invalid (signature, issuer, claims, format) | `WebSocketAuthInterceptor` |
| `WS_NO_SESSION` | SUBSCRIBE/SEND on a session without an authenticated principal (no prior valid CONNECT) | `StompDestinationAuthorizationInterceptor` (`no_principal`) |
| `WS_FORBIDDEN` | destination/command not allowed for the role or tenant (all other authorization rejections) | `StompDestinationAuthorizationInterceptor` |
| `WS_INTERNAL` | any other exception; the frame carries a generic `message` with no internal details, the cause is logged on ERROR | `StompErrorCodeHandler` |
| `AUTH_INCOMPLETE` | BE-347: token of an unfinished login (`pending` claim: TOTP or forced password change still to do); NOT a signal to refresh the token or reconnect in a loop | `WebSocketAuthInterceptor` |

The session is closed after every ERROR frame. Unknown future codes must be treated by clients like `WS_INTERNAL`.
Notes: `WS_TOKEN_EXPIRED` is raised only at CONNECT/STOMP (a token expiring during an open session produces no ERROR);
`WS_NO_SESSION` is a client protocol error (SUBSCRIBE/SEND before a valid CONNECT), NOT a signal to refresh the token -
reconnect with backoff; unparsable frames also map to `WS_INTERNAL` (logged as a rate-limited WARN without stack trace,
1 per 10 s). ERROR frames sent by the application/broker via `handleErrorMessageToClient` get `code` too (default
`WS_INTERNAL` when absent), so every ERROR frame carries `code`. On that path the `message` header is Spring's base behavior (application/broker-built text, not sanitized, unlike `WS_INTERNAL` from the inbound channel).
Spring's `StompSubProtocolHandler` additionally logs an ERROR "Failed to send message to MessageChannel ..." for every
rejected SUBSCRIBE/SEND (hard-coded level, includes the sessionId); `ExpectedStompRejectionLogFilter` (logback turbo filter, `logback-spring.xml`)
drops only that duplicate when it ends with the fixed authorization-rejection message - the rejection stays visible as the
interceptor's rate-limited WARN and the `ws.stomp.rejected` counter, other errors of that logger are untouched.

**Cross-instance fan-out is not trusted blindly (BE-175).** The allow-list lives in one class, `StompDestinations`
(shared by the SUBSCRIBE interceptor and the fan-out): the receiver of a Redis envelope accepts only the three
broadcast destination shapes, requires for `/topic/tenant/{id}/...` that the envelope's `tenantId` equals the tenant in
the destination, enforces a size limit (`websocket.fanout.max-message-bytes`, default 256 KiB) and a format version,
and ignores envelopes carrying its own instance id. Anything else is dropped and counted
(`ws.fanout.dropped{direction=receive,reason}`), never logged with payload. Client SUBSCRIBE authorization still runs on
the inbound channel of the instance that holds the session, so a fan-out message cannot reach a session that could not
subscribe to its destination. Residual trust: whoever can `PUBLISH` on Redis can inject a valid event into an allowed
destination (Redis is on the trusted network with a password; same assumption as BE-179).

### 6.5 Data Protection

| Layer | Mechanism |
|-------|-----------|
| Transport | TLS terminated at Nginx/ngrok (prod: TLS 1.2+, HSTS) |
| Database | PostgreSQL RLS (`app.current_tenant_id`) as defense-in-depth — see §4.1 |
| Passwords | bcrypt |
| MFA secrets | encrypted in `app_user.mfa_secret` |
| Tenant integration secrets | AES-256-GCM (`tenant_twilio_config`, `tenant_ai_config`, social OAuth tokens) via JPA `AttributeConverter`s |
| Call recordings | stored in MinIO/S3 (`recording`), accessed via presigned URLs |

> The original plan's reference to HashiCorp Vault for secrets management is **not
> implemented** — secrets are environment variables (Docker Compose `.env*`) plus the
> AES-256-GCM application-level encryption above. Centralized secrets management remains a
> future consideration.

#### 6.5.1 E-mail content rendering (sandboxed iframe)

E-mail bodies are rendered in an `<iframe>` built by `buildSafeEmailSrcdoc` with
`sandbox="allow-same-origin allow-popups"` (no `allow-scripts`) and a CSP that blocks remote
resources (tracking-pixel protection). **Decision (owner, 2026-12-07, FE-161):** the
`allow-popups-to-escape-sandbox` flag is deliberately **not** added. Links open in a new tab
(`target=_blank`, `rel=noopener noreferrer nofollow`) but inherit the sandbox restrictions, so
target pages that require JavaScript (logins, SPAs) may not work. Phishing resistance takes
precedence over this convenience; an agent who needs the page can copy the link and open it
manually. Remote images stay blocked by default; the per-message "show images" action is
tracked in FE-162 (CSP relaxed for `img-src` of that single message only, state not persisted).

### 6.6 GDPR / RODO Compliance

| Requirement | Implementation |
|-------------|----------------|
| Right to erasure (Art. 17) | `GdprService` / `anonymize_customer()` (PostgreSQL function) nulls PII on `customer`, sets `is_deleted=TRUE`; `contact` rows keep `customer_id` via `ON DELETE SET NULL` for statistical integrity |
| Data portability (Art. 20) | `export_customer_data()` + `GET /api/customers/{id}/export` |
| Customer history view | `v_customer_timeline` (UNION ALL of contact/email/social) |
| Marketing consent | `customer.gdpr_consent JSONB` |

### 6.7 Audit Log

Service methods annotated `@Audited(entityType=..., captureOldValue=true)` are intercepted by
`AuditAspect` (`infrastructure/aspect`) and written to `audit_log`
(RANGE-partitioned monthly by `created_at`):

```
audit_log (
  log_id        UUID,
  created_at    TIMESTAMPTZ   -- partition key
  tenant_id     UUID NULLABLE, -- NULL = global/system event
  user_id       UUID NULLABLE,
  action        TEXT,
  entity_type   TEXT,
  entity_id     UUID,
  old_value     JSONB,
  new_value     JSONB,
  ...
)
```

Retention: 24 months by default (`retention.platform.audit-log-months`); old partitions are
dropped by the Java `PartitionReclaimJob` (Sundays 03:00 UTC, BE-123). The SQL function
`drop_old_audit_log_partitions()` remains only as an inactive backstop — `pg_cron` is not
installed (see §8.6).

---

## 7. Infrastructure and Deployment

> **As-built note:** the implemented deployment is **Docker Compose**, not Kubernetes. §7.3
> ("Production Infrastructure (Kubernetes)") and §7.4 (HA design) below describe a **future
> target state** that has not been built; treat them as forward-looking planning, not current
> reality. See `documentation/tech/08-infrastructure.md` for the actual local/local-demo setup.

### 7.1 Environments (current)

| Environment | Purpose | Notes |
|-------------|---------|-------|
| local (dev) | Developer workstation | `docker compose up -d` for infra services (Postgres, Redis, RabbitMQ, MinIO, ClickHouse, voicebot); backend (`mvn spring-boot:run`) and frontend (`npm start`) run natively with hot reload |
| local-demo | Full containerized stack for demos | Adds `docker-compose.local-demo.yml`: backend + frontend containers, `cc-nginx` reverse proxy, ngrok for TLS — only port 80 exposed |

Staging/production environments as described in §7.3/§7.4 are **not yet implemented**.

### 7.2 Docker Compose (As-Built)

```bash
docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml up -d --remove-orphans
```

`docker-compose.yml` (base infrastructure):

| Service | Image | Host port | Role |
|---------|-------|-----------|------|
| `postgres` | `postgres:16-alpine` | 5432 | OLTP, multi-tenant (RLS) |
| `redis` | `redis:7-alpine` | 6379 | cache, sessions, presence, JWT blacklist |
| `rabbitmq` | `rabbitmq:3.13-management-alpine` | 5672 (AMQP), 15672 (UI) | domain events, backend <-> voicebot |
| `minio` + `minio-init` | `minio/minio:latest` / `minio/mc:latest` | 9000 (S3), 9001 (console) | call recordings, files |
| `clickhouse` + `clickhouse-init` | `clickhouse/clickhouse-server:24.3` | 8123 (HTTP/JDBC), 9002 (native) | DWH, fed by `EtlSyncService` |
| `voicebot` | build from `voicebot/` (FastAPI) | 8001 | ASR/NLU/summaries |

`docker-compose.local-demo.yml` overrides:

| Service | Change |
|---------|--------|
| `backend` | build `Dockerfile.backend`, Spring profile `prod`, healthcheck `/actuator/health`, internal-only (`expose: 8080`) |
| `frontend` | build `Dockerfile.frontend`, served by an internal Nginx (`expose: 80`) |
| `nginx` (`cc-nginx`) | reverse proxy, **only port 80 exposed to host** (TLS via ngrok) |
| `postgres`, others | host ports removed — internal-only on `cc-network` |

All services share the `cc-network` Docker bridge network. `depends_on: condition:
service_healthy` ensures Postgres/Redis/RabbitMQ are healthy before backend start; backend
healthcheck has `start_period: 120s` to allow Flyway migrations to complete.

**Volumes:** `postgres_data`, `redis_data`, plus default volumes for RabbitMQ/MinIO/ClickHouse,
and `backend_logs`/`nginx_logs` in local-demo. `docker compose down` preserves volumes;
`down -v` deletes them (see `CLAUDE.md`).

**Key environment variable groups** (`.env.local-demo`): database (`DB_*`), Redis
(`REDIS_*`), RabbitMQ (`RABBITMQ_*`), S3/MinIO (`S3_*`), ClickHouse (`CLICKHOUSE_*`,
`ETL_DW_TYPE`), JWT/security (`JWT_*`, `APP_ENCRYPTION_SECRET`, `EMAIL_ENCRYPTION_KEY`,
`SOCIAL_TOKEN_ENCRYPTION_KEY`), Meta webhooks (`SOCIAL_WEBHOOK_SIGNATURE_VALIDATION_ENABLED`, `FACEBOOK_APP_SECRET`, `INSTAGRAM_APP_SECRET`, `WHATSAPP_APP_SECRET`, `META_WEBHOOK_VERIFY_TOKEN`), Twilio (`TWILIO_*`), voicebot (`VOICEBOT_ENABLED`,
`VOICEBOT_URL`), dialer (`DIALER_AGENT_POLL_INTERVAL_MS`), and general
(`SPRING_PROFILES_ACTIVE`, `CORS_ALLOWED_ORIGINS`, `WEBSOCKET_ALLOWED_ORIGINS`,
`PROMETHEUS_ENABLED`, `APP_BASE_URL`).

### 7.3 Production Infrastructure (Kubernetes) — Future / Not Yet Implemented

```
Kubernetes Cluster (EU region)
├── Namespace: contact-center-prod
│   ├── Deployment: backend (Spring Boot)
│   │     replicas: 3+ (HPA: scale on CPU > 70%)
│   │     readinessProbe: /actuator/health/readiness
│   │     livenessProbe:  /actuator/health/liveness
│   ├── Deployment: voicebot (FastAPI)
│   │     replicas: 2+ (HPA: scale on CPU > 60%)
│   ├── Deployment: frontend (Nginx)
│   │     replicas: 2
│   ├── Service: ingress (LoadBalancer / Ingress with cert-manager)
│   └── CronJob: gdpr-retention-cleanup (daily)
│
├── Managed Services (cloud provider)
│   ├── PostgreSQL: Managed HA (primary + replica(s))
│   ├── Redis: Managed Redis Cluster
│   ├── RabbitMQ: Managed or self-hosted cluster
│   ├── Object Storage: S3-compatible (EU region), replacing self-hosted MinIO
│   └── ClickHouse Cloud or self-hosted ClickHouse cluster
│
└── Observability Namespace
    ├── Prometheus + Alertmanager
    ├── Grafana
    └── Loki (log aggregation)
```

> Note: the original plan's `coturn`/TURN StatefulSet and `api-gateway` are dropped from this
> future picture — see §2.2 and ADR-08 status; the Twilio Voice JS SDK handles WebRTC media,
> so no self-hosted TURN server is needed.

### 7.4 High Availability Design — Future / Not Yet Implemented

| Component | Target HA Strategy | RTO Impact |
|-----------|-------------|------------|
| Spring Boot | 3+ replicas, rolling updates, HPA | Zero-downtime deploys |
| PostgreSQL | Primary + sync replica; automatic failover (Patroni or cloud HA) | < 60s automatic failover |
| Redis | Cluster with replication; sentinel for failover | < 30s failover |
| RabbitMQ | 3-node cluster, quorum queues | Survives 1 node loss |
| Object Storage | Cloud-native HA (multi-AZ) | Transparent |

**Target overall RTO:** < 1 hour (NFR-A03). None of this is implemented in the current
single-node Docker Compose deployment — there is no HA, automated failover, or PITR backup
configured for local/local-demo.

### 7.5 CI/CD Pipeline — Future / Not Yet Implemented

```
Developer pushes branch
        |
        v
CI (GitHub Actions or similar)
  1. Unit tests (JUnit 5 / Vitest / Pytest)
  2. Integration tests (Testcontainers: Postgres, Redis, RabbitMQ)
  3. Cross-tenant isolation tests
  4. Static analysis / lint (Checkstyle, ESLint, Ruff)
  5. Build Docker images
        |
        v (merge to develop/main)
  Deploy to DEV / STAGING
        |
        v (manual approval gate)
  Deploy to PRODUCTION
```

No CI/CD pipeline currently exists in the repository; tests are run locally
(`mvn test`, `npm test`, `pytest`).

### 7.6 Database Migrations

Flyway manages schema migrations: `backend/src/main/resources/db/migration/`,
sequential `V001`...`V073+` (current count), naming `V<number>__<description>.sql`.

Rules (see `CLAUDE.md` and `documentation/tech/06-database.md` §1):
- **Never edit an applied migration** — Flyway validates checksums (`validate-on-migrate:
  true`) and refuses to start on mismatch. Always add a new `Vxxx__fix_*.sql`.
- `clean-disabled: true` on all profiles — `flyway clean` is blocked.
- `clean-on-validation-error: true` / `clean-disabled: false` must **never** be set, especially
  not on `prod`.
- Single sequential numbering across the whole application — not per-module.

---

## 8. Cross-cutting Concerns

> **As-built note:** the items below mix implemented capabilities with future plans.
> `spring-boot-starter-actuator` is present and `/actuator/health` is used for Docker
> healthchecks. A Prometheus registry, alert rules and a Grafana dashboard exist (BE-183,
> `deploy/observability/`), but Prometheus/Grafana themselves are not part of the compose stacks. Distributed tracing
> (Jaeger/Tempo/OpenTelemetry), centralized log aggregation (Loki), Alertmanager, and a
> dedicated metrics dashboard remain **future / not yet implemented**.

### 8.1 Logging

Standard Spring Boot logging (Logback), written to `backend_logs` volume in local-demo
(`LOG_PATH`/`LOG_FILE` env vars). `TenantFilter` populates MDC with `tenantId`/`userId`/`role`
so log lines can be correlated per tenant/request. The frontend has a `POST /api/telemetry/logs`
(`/api/logs`, public) endpoint via the `telemetry` module for client-side error/log ingestion.

Structured JSON logging, log shipping to a central store (Loki/ELK), and sensitive-data
masking converters described in earlier drafts are **not implemented**.

### 8.2 Distributed Tracing — Future / Not Yet Implemented

No tracing instrumentation (Micrometer Tracing / OpenTelemetry / Jaeger / Tempo) exists in the
codebase today. `traceId` propagation in API error responses is limited to whatever Spring
Boot's default `ProblemDetail`/exception handling provides.

### 8.3 Metrics and Monitoring (current state + future plan)

**Implemented today:**
- `spring-boot-starter-actuator`, base path `/actuator`, `/actuator/health` used by Docker
  Compose healthchecks.
- Prometheus registry (`micrometer-registry-prometheus`, `PROMETHEUS_ENABLED`, default `true`).
  `/actuator/prometheus` needs SUPER_ADMIN on the application port; a metrics-only listener for
  scraping is opt-in (`METRICS_SCRAPE_PORT`, internal network only).
- Alert rules and dashboard in `deploy/observability/` (BE-183).
- Application-level dashboards: `admin` module (`AdminMetricsController`, cross-tenant) and
  `supervisor` module (`SupervisorMetricsService`, per-tenant KPIs pushed over WebSocket) —
  these read directly from PostgreSQL/Redis, not from a metrics/observability stack.
- `EtlStatusController` exposes ETL sync lag per table.

**Future (not implemented):** deployment of Prometheus/Alertmanager/Grafana, replica-lag and
agent-availability alerts.

### 8.4 Error Handling

Spring's standard exception-handling/`ProblemDetail` mechanism returns structured JSON error
responses (`status`, `error`, `message`, `path`, `timestamp`). `TenantFilter` and
`JwtAuthFilter` can short-circuit with RFC 7807 responses before reaching
`ExceptionTranslationFilter` (see §6.1). `AccessDeniedException`/`AuthenticationException`
are handled by Spring Security's `ExceptionTranslationFilter`.

Calls to the voicebot service (`VoicebotClient`, `ivr` module) use standard `RestClient`/
`WebClient` calls with timeouts; a circuit breaker (Resilience4j) as described in earlier
drafts is **not confirmed as implemented** — verify in code before relying on this.

### 8.5 Caching Strategy

| Cache Layer | Technology | What is Cached |
|-------------|-----------|----------------|
| JWT blacklist | Redis | revoked access-token JTIs (TTL = remaining token life) |
| Per-tenant Twilio REST client | Caffeine (in-process) | `TwilioRestClient` instances, keyed by tenant |
| Agent presence / dialer locks | Redis | presence heartbeats, `SET NX` dialer de-dup locks |
| Voicebot conversation session | Redis | `ivr:session:{callId}` |
| MFA replay protection | Redis | `mfa:used:{userId}:{code}` (TTL 90s) |

The Redis-backed "queue routing state" and "report aggregates" caches from earlier drafts are
**not the primary mechanism** — queue/agent availability and reporting read mostly from
PostgreSQL views (`v_queue_available_agents`; the materialized views `mv_campaign_stats`/`mv_agent_daily_stats` were dropped in V132) and ClickHouse (via
`EtlSyncService`). See §4.4/§4.5.

### 8.6 Background Jobs and Scheduling

| Job | Schedule | Description |
|-----|----------|-------------|
| `EtlSyncService` (contact/campaign-contact/agent-dim/queue-dim sync) | `@Scheduled(fixedDelayString="${etl.sync.fixed-delay-ms:60000}")` (60s) | Sync operational data to ClickHouse |
| `WaitTimeEstimationService` | `@Scheduled` (~30s) | Recompute estimated wait time per queue, push via WebSocket |
| `EmailPollingService` | `@Scheduled` (~60s, per-tenant mailbox config) | IMAP polling for inbound email |
| `PartitionMaintenanceJob` | `@Scheduled` cron `0 30 0 * * *` UTC | Create next-month (and 3-month buffer) partitions for the 8 partitioned tables via `create_*_partition()` / `create_next_month_partitions()` |
| `RetentionEvaluationJob` | `@Scheduled` cron `0 0 1 * * *` UTC | Per-tenant retention evaluation and auto-purge (Level 1 `DELETE`, incl. message content and the campaign archive) |
| `RecordingRetentionJob` | `@Scheduled` cron `0 0 2 * * *` UTC | Delete recordings past retention (S3 + `recording_url`) |
| `PendingAttachmentSweepJob` | `@Scheduled` cron `0 30 2 * * *` UTC | Sweep abandoned `email-attachments/{tenantId}/pending/` objects (dry-run by default) |
| `RefreshTokenCleanupJob` | `@Scheduled` cron `0 30 3 * * *` UTC | Clean up expired/revoked `refresh_token` rows (BE-122) |
| `PartitionReclaimJob` | `@Scheduled` cron `0 0 3 * * SUN` UTC | Level 2: `DROP` of expired partitions (BE-115/BE-123) |
| `CampaignArchiveJob` | `@Scheduled` cron `0 0 4 * * *` UTC | Archive finished campaigns' contacts; **disabled by default** (`retention.campaign-archive.enabled=false`) |

`pg_cron` is **not installed** (`postgres:16-alpine`), so no database-side scheduler exists: the
`scheduled_job` table (V014, reconciled with these executors in V133/DB-076) is only a registry,
and the SQL maintenance functions (`rotate_*`, `drop_old_*`, `cleanup_expired_refresh_tokens`) are
inactive backstops. Design: `DESIGN-message-retention-and-partitioning.md`.

All `@Scheduled` jobs that touch tenant-scoped data must follow the `TenantContext.snapshot()`/
`restore()`/`clear()` pattern documented in `CLAUDE.md` and `documentation/tech/04-backend.md`,
since `@Scheduled` methods run outside the normal request thread and filter chain.

**Deployment gate: more than one backend replica only after BE-175 (shared WebSocket broker) and BE-179.** WebSocket uses the in-memory `SimpleBroker`; with ShedLock only the lock winner publishes, so sessions on other replicas would miss the events of `SupervisorMetricsService` (metrics), `WaitTimeEstimationServiceImpl` (EWT) and `ContactAssignmentMonitor` (repeated `CONTACT_ASSIGNED`; the retry counter would still grow and reset the contact to QUEUED despite a live session), and indirectly of `AgentBreakActivator`/`AgentPresenceSweeper` status events. Production and compose stay at ONE instance until then.

**Gate status (2026-11-14):** the WebSocket half of the gate is closed by BE-175 (Redis fan-out into every local broker, §5.3/§11.14) and BE-179 is done; BE-230 (agent exclusivity routing PHONE <-> dialer <-> two queues <-> manual dialer, under a per-agent advisory lock) is done as well, so the deployment gate for more than one replica is closed. The remaining windows (scheduled-callback gate without a reservation, agent outbound call and direct transfer outside the lock, listed in `documentation/tech/04-backend.md` section 4.6) do not depend on the replica count - they exist with a single instance too - and are tracked as follow-ups BE-230b-d (working names; final numbers are assigned by the TASKS update).

**Distributed locks (ShedLock, BE-171/BE-172).** Every `@Scheduled` method runs on every backend instance, so with
more than one replica the singleton jobs are serialized through the platform table `shedlock` (V149, no RLS, no
`tenant_id`) using `@SchedulerLock` (Spring AOP advisor around the method, DB-clock based `usingDbTime()`; configuration
in `infrastructure/config/ShedLockConfig`). All 25 `@Scheduled` methods are classified as S (singleton, ShedLock), I
(per instance) or T (shardable per tenant/campaign/queue, BE-173): 23 are S, 2 are T (dialer/routing agent polling,
deliberately without `@SchedulerLock`: per-campaign / per-queue exclusion since BE-173, see below), none is I. Lock names follow `<Class>_<method>`; e-mail polling takes one lock per tenant
mailbox (`EmailPolling_pollInbox_<tenantId>`). `lockAtMostFor` is a crash safety net, not a run-time limit, so every
job must stay idempotent when a lock expires mid-run; `lockAtLeastFor` caps the cross-instance cadence and must stay below the job interval (~0.75-0.8x for short intervals; 10 min for the daily crons, to absorb JVM clock skew between nodes). Details, per-job values and the idempotency audit:
**Per-campaign / per-queue exclusion (BE-173).** The dialer and routing loops may run on several instances at once, for
DIFFERENT campaigns/queues, never for the same one. Dialer: `pg_try_advisory_xact_lock(namespace, hashtext(campaignId))`
(two-int form, key space disjoint from the existing `bigint` advisory locks; registry in `infrastructure/lock/AdvisoryLockKeys`)
taken in the SHORT claim transaction (agent still free + contact `FOR UPDATE SKIP LOCKED` -> conditional `DIALING`); it is
released at commit, BEFORE the telephony call, and is PgBouncer-transaction-mode safe. The campaign lock orders work and avoids redundant effort; correctness comes from `SKIP LOCKED`, the conditional
`DIALING` write, the per-agent advisory lock (same key as `assignIfQueued`) with a re-check of "agent still free"
(`campaign_contact.dialing_agent_id`, V151) and the Redis `SET NX dialer:agent:<id>` token (60 s). Orphaned `DIALING`
records are reaped by `OrphanedDialingReaper`. Agent exclusivity between two queues and between routing and the dialer (BE-230): PHONE routing
takes the same per-agent advisory lock (bounded by `agent-assignment.lock-timeout-ms`) and re-verifies the agent's voice load under it
(one shared predicate, `OccupiedSlot.VOICE_LOAD_CONDITION_SQL`); the manual dialer takes the same claim, the callback executor a lock + check gate.
Paths deliberately outside the lock (direct transfer, agent-initiated outbound, the callback gap) are listed in `documentation/tech/04-backend.md` section 4.6. Routing: ShedLock `RoutingQueue_<queueId>` (programmatic,
`RoutingQueueLock`) around the queue's "pick agent + conditional write" step, because the routing pass is deliberately not one
transaction. A pass that finds the lock busy is skipped and counted in the Micrometer counter `scheduler.lock.skipped`
(tag `type=dialer|routing`, no tenant/campaign/queue tags - unbounded cardinality).

`documentation/tech/04-backend.md` §4.6. The manual ETL trigger takes the same lock as the scheduled contact cycle (409 `ETL_SYNC_IN_PROGRESS` when busy). Known limits: a lock that expires mid-cycle can briefly allow two ClickHouse writers (`argMax` by write time, tracked as debt); instance-local state read by other instances (`WaitTimeEstimationServiceImpl`) is tracked in BE-179.

---

## 9. Key Architectural Decisions

> The ADRs below are kept as the **historical record** of the original design rationale.
> See §1.3 for the as-built status of each (✅ current / ⚠️ modified / ⚠️ partial), and
> `documentation/tech/02-architecture.md` §2.7 for the as-built summary.

### ADR-01: Modular Monolith in Phase 1

**Decision:** Deploy all Spring Boot modules as a single application in Phase 1.

**Rationale:** The team is internal and limited in size (PRD 12.3). Operating a distributed microservices system demands significant DevOps maturity (service discovery, distributed tracing, network policies, independent deployments). The modular monolith delivers the same bounded-context discipline with a fraction of the operational overhead. Module boundaries are enforced by package visibility and internal interface contracts, not network calls.

**Consequences:** Modules must not share database tables directly. All cross-module communication uses in-process service interfaces or domain events via RabbitMQ. The Python AI service is the exception — it is genuinely a separate runtime requirement.

**Migration path:** Each module can be extracted into an independent Spring Boot service by replacing its in-process calls with HTTP/gRPC calls and moving its Flyway scripts to its own schema, without changing business logic.

### ADR-02: Shared PostgreSQL with Logical Multi-tenancy

**Decision:** Single PostgreSQL cluster; all tenant-scoped tables include `tenant_id`. Row-Level Security (RLS) as defense-in-depth.

**Rationale:** At the target scale of 50 tenants, database-per-tenant would mean 50 Flyway migration targets, 50 connection pools, and 50× the schema maintenance burden. Logical isolation is sufficient and validated by penetration testing (PRD acceptance criterion). RLS provides a second enforcement layer that survives application-layer bugs.

**Risk mitigation:** RLS policies defined and tested in CI. Cross-tenant isolation test suite runs on every build.

### ADR-03: RabbitMQ as Message Broker

**Decision:** RabbitMQ (confirmed in TECH-STACK).

**Rationale:** RabbitMQ is a mature, operationally well-understood broker. For the event volumes expected (50 tenants × ~200 events/second peak), RabbitMQ quorum queues provide sufficient throughput with strong durability guarantees. Kafka would be a better fit at higher throughput volumes (Faza 2 option), but adds operational complexity (ZooKeeper/KRaft, partitioning, consumer group management) that is not justified in Phase 1.

**Exchange topology (original plan):**
```
contact.events     (topic exchange)  → routing_engine, dwh_consumer, reporting_consumer
campaign.events    (topic exchange)  → dialer, dwh_consumer
channel.inbound    (direct exchange) → channel-specific handler queues
audit.events       (fanout exchange) → audit_log_writer, compliance_consumer
dwh.cdc            (direct exchange) → dwh_loader
notifications      (topic exchange)  → websocket_broadcaster
```

> **As-built:** the actual topology is queue-centric rather than the exchange layout above,
> e.g. `cc.queue.contact-routing`, `cc.queue.agent-status`, `cc.queue.agent-direct`,
> `cc.queue.routing-hangup`, `cc.queue.call-events`, `cc.queue.social-incoming`, plus
> voicebot escalation queues. There is no `dwh.cdc` exchange — DWH sync is a periodic ETL
> (ADR-07). See `documentation/tech/02-architecture.md` and `documentation/tech/04-backend.md` for the
> real bindings.

### ADR-04: Redis for Agent Presence and Real-Time State

**Decision:** Redis is the system of record for agent presence and queue state (not PostgreSQL).

**Rationale:** Real-time routing requires sub-millisecond reads of agent availability and skills. PostgreSQL is authoritative for durable data; Redis is authoritative for ephemeral operational state. Agent presence is maintained via heartbeats (30s TTL on Redis keys). If an agent's browser disconnects, the Redis key expires within 60s and the agent is automatically set offline — no stale routing assignments.

### ADR-05: Adapter Pattern for Telephony Provider

**Decision:** All telephony provider interactions go through the `TelephonyAdapter` interface.

**Rationale:** PRD explicitly requires the ability to swap VoIP providers without rewriting code (PRD 4.4). The adapter layer translates provider-specific webhook payloads and SDK calls to internal domain events and commands. Provider selection (Twilio, Telnyx, Vonage) is a configuration concern, not a code concern.

**Interface contract:**
```java
interface TelephonyAdapter {
    CallSession initiateCall(String from, String to, CallOptions options);
    void answerCall(String callId, AgentSession agentSession);
    void transferCall(String callId, TransferTarget target, TransferMode mode);
    void hangupCall(String callId);
    void startRecording(String callId);
    void stopRecording(String callId);
    HealthStatus checkHealth();
}
```

### ADR-06: Python AI Service for NLP Workloads

**Decision:** Voicebot, chatbot, intent classification, and TTS integration run in a separate Python FastAPI service.

**Rationale:** The Python ML ecosystem (HuggingFace Transformers, Rasa, spaCy) is fundamentally incompatible with the JVM runtime. Running NLP models in a Python process allows independent scaling (GPU nodes for inference), independent deployment, and access to the full Python ML toolchain. The Spring Boot backend calls this service synchronously over HTTP with a circuit breaker.

### ADR-07: Outbox Pattern for DWH Replication

**Decision:** Events destined for the Data Warehouse are written to an outbox table in the same transaction as the originating business data, then relayed to RabbitMQ asynchronously.

**Rationale:** Prevents the dual-write problem: if the application writes to PostgreSQL and then publishes to RabbitMQ in two separate operations, a crash between the two leaves the DWH out of sync. The outbox guarantees atomicity with the business transaction. The relay process (polling or Debezium) provides at-least-once delivery. The DWH consumer must be idempotent (contact_id as deduplication key).

> **As-built (⚠️ modified):** implemented as a periodic polling ETL (`EtlSyncService`,
> `@Scheduled` every 60s) directly to **ClickHouse**, not an outbox + CDC/RabbitMQ pipeline.
> There is no `outbox` table. Idempotency/incremental sync is tracked via `etl_sync_state`
> per table rather than a dedup key on `contact_id`. See §3.6 and §4.5.

### ADR-08: Modular Social Media Plugin Architecture

**Decision:** Each social media platform is a separate plugin loaded via Spring's component scanning, implementing the `ChannelAdapter` interface.

**Rationale:** PRD 6.2 notes platform API instability as a risk. Isolating each platform in its own plugin class means a breaking API change at one provider affects only that plugin. New platforms (TikTok, Telegram) are added as new plugins without modifying any existing code.

> **As-built (⚠️ partial):** the `social` module implements adapters for Facebook
> Messenger, Instagram, and WhatsApp Cloud API under `infrastructure/social/`, registered in
> a `SocialAdapterRegistry` — the isolation goal is achieved, but there is no single shared
> `ChannelAdapter` Java interface spanning telephony/email/social; each channel has its own
> adapter shape. See §3.4.

> **Later ADRs:** ADR-09…ADR-13 (EPIC-28, plugins) and **ADR-14** (WebSocket delivery across backend
> instances, EPIC-33 / BE-174, *Accepted — option B*) are recorded in §11.14.

---

## 10. Risks and Mitigations

> **As-built note:** several mitigations below assume infrastructure that is **not yet
> implemented** (k6 load tests, Kubernetes HPA/Redis Cluster HA, Alertmanager, a TURN
> server). These remain valid as a future hardening plan; the current single-node Docker
> Compose deployment does not provide most of these safety nets. RT-04 (WebRTC/TURN) is
> largely superseded — the Twilio Voice JS SDK handles WebRTC media, removing the
> self-hosted TURN dependency (see ADR-08 status and §2.2).

### 10.1 Technical Risks

| ID | Risk | Probability | Impact | Mitigation |
|----|------|-------------|--------|------------|
| RT-01 | VoIP provider API differences requiring significant integration work | High | High | Adapter pattern (ADR-05); POC with 2 providers before committing; interface contract defined first |
| RT-02 | Routing engine performance degradation under load | Medium | High | Routing state in Redis (ADR-04); load tests (50 tenants × 100 agents) as Definition of Done gate; routing decision latency metric alerted at 300ms |
| RT-03 | Data inconsistency between PostgreSQL and DWH | Medium | Medium | Outbox pattern (ADR-07); idempotent DWH consumer; replication lag metric alerted when > 30 minutes |
| RT-04 | WebRTC audio quality issues across diverse network configurations | High | Medium | TURN/STUN server in infrastructure; MOS score monitoring per call; fallback SIP dial-in number documented |
| RT-05 | Social media API instability (policy changes, rate limits) | Medium | High | Plugin isolation (ADR-08); health checks per adapter; graceful degradation (channel marked unavailable, supervisor alerted) |
| RT-06 | Cross-tenant data leak via application bug | Low | Critical | RLS as second enforcement layer (ADR-02); penetration testing gate before production; cross-tenant isolation tests in CI |
| RT-07 | Redis unavailability breaks routing and agent presence | Medium | High | Redis Cluster with 3 nodes; fallback: routing falls back to PostgreSQL query (slower but available); graceful degradation documented |
| RT-08 | RabbitMQ quorum queue performance under peak load | Low | Medium | Load tests include RabbitMQ consumer lag monitoring; queue depth alert at 1000 messages; horizontal scaling of consumers |

### 10.2 Architectural Risks Introduced by Decisions

| Decision | Risk | Mitigation |
|----------|------|------------|
| Modular monolith (ADR-01) | A bug in one module can crash all modules | Module-level exception isolation; circuit breakers around external calls; graceful degradation patterns |
| Shared PostgreSQL (ADR-02) | Noisy-neighbor: one tenant's heavy queries affect others | Per-tenant query timeout (statement_timeout); connection pool limits per tenant; read replicas for report queries |
| Redis as system of record for presence (ADR-04) | Redis unavailability means agents cannot be routed | Redis Cluster HA; fallback routing mode documented in runbook |

### 10.3 Compliance Risks

| ID | Risk | Mitigation |
|----|------|------------|
| RC-01 | GDPR erasure not propagated to DWH | GDPR erase command publishes anonymization event to DWH pipeline; DWH consumer anonymizes corresponding dimension records |
| RC-02 | Recording retention policy not enforced | Daily GDPR cleanup job with alerting if job fails; supervisor UI shows pending deletions |
| RC-03 | Outbound contact initiated without marketing consent | Campaign dialer checks GDPR_CONSENT before each call attempt; contact skipped and flagged if no valid consent |

---

## Appendix A: Technology Decisions Summary (As-Built)

| Layer | Technology | Version (as-built) | Notes |
|-------|-----------|----------------|----------------|
| Frontend framework | Angular | ^21.2.0, standalone components, no NgModules | |
| Frontend language/tooling | TypeScript ~5.9.2, RxJS ~7.8.0, `@jsverse/transloco` ^8.3.0, Vitest, ESLint+Prettier | | |
| Backend runtime | Java + Spring Boot | Java 25, Spring Boot 4.0.x (Spring 7, Security 7, Hibernate 7.2, Jackson 3) | Maven multi-module (`backend/pom.xml` + `backend/app`) |
| Backend libs | JJWT (RS256), MapStruct, Lombok, springdoc-openapi, Resilience4j (where used), Caffeine | | |
| AI / Voicebot service | Python + FastAPI + Uvicorn | `voicebot/` | Whisper (ASR), Anthropic/OpenAI SDKs (summaries), `aio_pika`, `pydantic-settings` |
| Relational database | PostgreSQL | 16 (alpine) | Flyway `V001`-`V073+`, RLS |
| Cache / presence | Redis | 7 (alpine) | sessions, JWT blacklist, presence, voicebot sessions |
| Message broker | RabbitMQ | 3.13 (management-alpine) | domain events, backend <-> voicebot |
| Data Warehouse | ClickHouse | 24.3 | fed by `EtlSyncService` (periodic ETL) |
| Object Storage | MinIO (S3-compatible) | `minio/minio:latest` | call recordings, files |
| Telephony | Twilio Programmable Voice + Twilio Java SDK + Twilio Voice JS SDK | | webhooks + REST + browser softphone |
| Email | Jakarta Mail (`angus-mail`) + Mustache templates | | IMAP polling + SMTP |
| Social media | Facebook Graph API, Instagram, WhatsApp Cloud API (OAuth2 + webhooks) | | |
| Reverse proxy | Nginx (`nginx/nginx-local-demo.conf`) | | local-demo: only port 80 exposed |
| Local TLS | ngrok | | local-demo only |
| Containerization | Docker / Docker Compose | `docker-compose.yml` + `docker-compose.local-demo.yml` | |

**Items from the original plan not present in the as-built system** (kept here as a future
backlog, not a current gap to "fix"):

| Item | Original role | As-built status |
|------|----------------|------------------|
| Coturn (TURN/STUN) | WebRTC media relay | Not needed — Twilio Voice JS SDK handles WebRTC (ADR-08 status) |
| API Gateway (Spring Cloud Gateway / Nginx routing layer) | Central ingress/routing | Nginx does reverse-proxy only; no gateway-level auth/rate-limiting layer |
| Kubernetes | Container orchestration | Docker Compose only (§7.3 is a future target) |
| Service mesh | — | Not applicable (modular monolith, no inter-service mesh needed) |
| Prometheus + Grafana + Loki | Observability stack | Backend metrics, alert rules and dashboard in repo (BE-183); Prometheus/Grafana/Loki not deployed |
| Micrometer + OpenTelemetry / Jaeger / Tempo | Tracing | Not implemented |
| CI/CD (GitHub Actions/GitLab CI) | Pipeline | Not implemented — tests run locally |
| HashiCorp Vault / Sealed Secrets | Secret management | Env vars (`.env*`) + application-level AES-256-GCM encryption for sensitive config fields |

---

## Appendix B: Module Dependency Rules (As-Built, 24 modules)

The original ArchUnit-enforced dependency table below described a *planned* set of ~13
coarse-grained modules. The as-built system has **24 domain modules** under
`com.contactcenter.api.<module>` (see §3.2), organized by technical layer
(`api/`/`domain/`/`infrastructure/`/`security/`) rather than one Java package per module with
ArchUnit-enforced boundaries. Indicative dependency directions (in-process service calls +
RabbitMQ events):

```
auth, user        -> (foundational; no dependencies on other domain modules)
tenant            -> auth, user
agentgroup,
agentbreak        -> user, tenant
customer          -> tenant (GDPR functions live in PostgreSQL, called via customer module)
contact           -> tenant, customer, user, queue, campaign (FK references)
queue             -> tenant, user, agentgroup            (routing reads v_queue_available_agents)
telephony         -> tenant, contact, queue, ivr, recording
dialer            -> campaign, contact, queue, telephony
ivr               -> tenant, contact, telephony, voicebot (HTTP client)
campaign          -> tenant, customer, contact, queue, agentgroup, disposition
disposition       -> tenant (campaign/queue-scoped via custom_disposition)
email, social     -> tenant, contact, customer
recording         -> tenant, contact (MinIO/S3)
reports,
telemetry, admin  -> read-only across modules + ClickHouse (EtlSyncService)
auditlog          -> cross-cutting, via @Audited AOP (called by all modules)
phonenumber       -> tenant, telephony, ivr, queue (routing rules)
websocket         -> cross-cutting (security/STOMP), used by queue/supervisor/agent modules
public_           -> tenant (read-only, unauthenticated)
```

> No ArchUnit cycle-detection tests are confirmed to exist for this 24-module layout —
> verify in `backend/app/src/test` before relying on this as an enforced constraint. All
> repositories extend `TenantAwareRepository` (§4.1) regardless of module.

---

## Appendix C: Performance Budget

> Largely unchanged from the original plan; treat as **target NFRs**, not yet validated by
> load testing (no k6/load-test suite exists — see §7.5).

| Operation | Target | Measurement Point |
|-----------|--------|-------------------|
| API CRUD operations | p95 < 200 ms | Backend response time |
| Customer search (fuzzy, `pg_trgm`) | p95 < 1000 ms | API response (NFR, `search_customers()`) |
| Routing decision | p95 < 500 ms | `RoutingService` internal metric |
| WebSocket dashboard update | <= 5s between updates | Client-side measurement |
| Voicebot turn (`POST /voicebot/turn`) | p95 < 800 ms | Backend -> voicebot round trip |
| Call connection setup | < 3s | Agent desktop to call connected (Twilio) |
| DWH sync lag (`EtlSyncService`) | < 1 hour (target < 15 min) | `etl_sync_state` / `EtlStatusController` |
| CSV import (campaign contacts, up to 100k) | < 2 minutes | API response (async) |
| Report export | < 30 seconds | API response (async) |

---

## 11. EPIC-28 — Per-Tenant Plugin (Extension) System

> **Status:** Planned (design stage, not yet implemented). This section is additive to the
> rest of this document and does not change any as-built behavior described in §1-10. It
> introduces a **new, runtime, JAR-based extension mechanism** that must not be confused with
> **ADR-08** (§9): ADR-08 is a *compile-time* plugin pattern for social-media channel adapters,
> registered via Spring component scanning at build time, with no per-tenant runtime upload.
> The system below allows a **tenant administrator to upload a JAR at runtime** through the
> admin panel; the JAR is loaded into the running JVM behind a dedicated `ClassLoader`,
> scoped to that tenant, and invoked at well-defined extension points in the agent/supervisor
> workflow.

### 11.1 Goals and Non-Goals

| | |
|---|---|
| **Goal** | Let a tenant integrate with their own external systems (customer CRM, ticketing, data sync) without a backend code change or redeploy. |
| **Goal** | Let a plugin extend the agent/supervisor UI (a button, a side panel) without a frontend build per tenant. |
| **Goal** | Contain a buggy or hostile plugin so it cannot destabilize the platform or read another tenant's data. |
| **Non-goal** | Full sandboxing equivalent to a separate process/container — explicitly out of scope per the agreed in-process `ClassLoader` isolation model (see §11.3 and RT-10). |
| **Non-goal** | A plugin marketplace/catalog shared across tenants in this epic — each installation is tenant-private; a shared catalog is a future epic. |
| **Non-goal** | Arbitrary plugin-to-plugin communication — not supported; every plugin only talks to the Plugin SDK facade. |

### 11.2 Plugin Manifest

Every plugin JAR must contain `META-INF/plugin-manifest.json` (chosen over `MANIFEST.MF`
attributes so it can hold structured, nested data and be validated with a JSON Schema before
any class is touched):

```json
{
  "pluginKey": "acme-crm-sync",
  "displayName": "Acme CRM Sync",
  "version": "1.3.0",
  "vendor": "Acme Sp. z o.o.",
  "vendorContact": "support@acme.example",
  "sdkVersion": "1.x",
  "entryPointClass": "com.acme.contactcenter.plugin.AcmeCrmPlugin",
  "extensionPoints": [
    "PRE_CONTACT_CONNECT",
    "POST_CONTACT_END",
    "CUSTOMER_SYNC",
    "DISPOSITION_SET",
    "MANUAL_ACTION"
  ],
  "permissions": [
    "customer:read",
    "customer:update",
    "contact:read",
    "http:egress:api.acme-crm.example"
  ],
  "uiPanels": [
    {
      "panelId": "acme-crm-side-panel",
      "mountPoint": "AGENT_DESKTOP_SIDE_PANEL",
      "url": "classpath:/plugin-ui/index.html",
      "sandbox": "allow-scripts"
    }
  ],
  "manualActions": [
    { "actionId": "open-in-crm", "label": "Otwórz w CRM", "mountPoint": "AGENT_DESKTOP_TOOLBAR" }
  ],
  "checksumSha256": "<sha-256 of the JAR, computed by the build tool that produced it>"
}
```

**Validation rules (enforced at upload time, §11.4):**
- `pluginKey` is globally unique per tenant installation (`tenant_plugin_installation.plugin_key`,
  unique per tenant) but the same `pluginKey` can be installed by many tenants independently.
- `extensionPoints` and `permissions` must be drawn from a fixed, backend-defined enum — a
  plugin cannot declare a permission the platform doesn't know about.
- `entryPointClass` must implement the SDK's `PluginEntryPoint` interface (§11.6) and must be
  the **only** class in the JAR directly instantiated by the host; everything else is reached
  through it.
- `sdkVersion` is checked against the host's supported SDK range; a plugin compiled against an
  incompatible major SDK version is rejected at upload, not at first invocation.

### 11.3 Execution and Isolation Model

**Decision (pre-agreed, not renegotiated here): in-process execution, one dedicated
`ClassLoader` per installed plugin, inside the same JVM as the Spring Boot application.**

```
ContactCenterApplication JVM
 ├── Spring ApplicationContext (beans, repositories, services)   <- never exposed to plugins
 ├── PluginRuntimeManager
 │     ├── PluginClassLoader[tenant=A, pluginKey=acme-crm-sync]  -- parent: a narrow
 │     │     "platform-api" ClassLoader exposing ONLY the plugin-sdk module's
 │     │     interfaces/DTOs, not the full application classpath
 │     ├── PluginClassLoader[tenant=A, pluginKey=other-plugin]
 │     └── PluginClassLoader[tenant=B, pluginKey=acme-crm-sync]  -- separate instance even
 │           though it is "the same plugin" as tenant A's; no shared static state
 └── PluginInvocationExecutor (bounded thread pool + per-call timeout, §11.7)
```

Key isolation mechanisms and their explicit limits:

1. **Dedicated `ClassLoader` per `(tenant_id, plugin_key)` pair.** Each installation gets its
   own loader instance — even the same JAR installed twice (two tenants) is loaded twice, so
   static fields, caches, and singletons inside the plugin cannot leak between tenants through
   class-level state. The loader's parent is **not** the application classloader; it is a thin
   `platform-api` classloader that exposes only `com.contactcenter.pluginsdk.*` (interfaces and
   immutable DTOs — see §11.6), so a plugin cannot simply `Class.forName("com.contactcenter...")`
   its way into a Spring bean or a JPA repository class.
2. **No direct access to `ApplicationContext`, JPA repositories, or any Spring bean.** The
   *only* object passed into the plugin is a `PluginContext` facade backed by the SDK. This is
   the single most important control: even if a plugin obtains a reference to *some* object via
   reflection, the object graph reachable from the SDK facade contains no repository, no
   `EntityManager`, no `TenantContext` mutator, and no other tenant's data, by construction
   (the facade is instantiated per-call with the calling tenant's ID baked in, not looked up by
   the plugin).
3. **Per-tenant data scoping is enforced in the SDK implementation, not by the plugin.** Every
   `PluginContext` method that touches data (e.g., `getCustomer(id)`, `updateCustomer(...)`)
   is implemented by a backend class that calls the normal tenant-aware repositories with
   `tenantId` taken from the invocation's `TenantContext` snapshot (§11.8), identical to how a
   normal request-scoped service call would — the plugin never supplies or controls the
   `tenantId` used for the underlying query.
4. **What this model does *not* fully prevent (accepted residual risk, tracked as RT-10):**
   reflection against JDK classes (`java.lang.reflect`, `sun.misc.Unsafe`-style tricks where
   still reachable), classloader manipulation to reach sibling classloaders via thread-context
   classloader swapping, or resource exhaustion (CPU/memory) from within the same JVM. A
   `SecurityManager`-style hard sandbox is not provided by the JDK going forward (deprecated for
   removal since JDK 17+), so this is mitigated procedurally (code review gate + signing,
   §11.4) and operationally (timeouts, thread pool isolation, resource quotas, §11.7), not
   eliminated. This is the explicit trade-off of choosing in-process isolation over
   process/container isolation, and is the single largest architectural risk in this epic.

### 11.4 Upload, Validation, and Activation Flow

```
Tenant Admin (Angular admin panel)
   |  multipart/form-data: POST /api/supervisor/plugins  (JAR + manifest already inside JAR)
   v
PluginUploadController
   |
   v
PluginValidationService
   ├─ 1. Size/MIME guard (reject >50MB, reject non-JAR/ZIP magic bytes)
   ├─ 2. Compute SHA-256 of the uploaded bytes; compare against manifest.checksumSha256
   │      (detects accidental corruption; NOT a substitute for signing, see below)
   ├─ 3. Open as ZIP, read META-INF/plugin-manifest.json, validate against JSON Schema
   ├─ 4. Static scan of the JAR's class list (ASM, no class loading yet):
   │      - reject if it references blacklisted packages (java.lang.reflect.* beyond
   │        normal use, java.lang.ProcessBuilder, java.nio.file.* outside an allowed
   │        temp scratch dir, sun.misc.*, custom ClassLoader subclasses)
   │      - reject if entryPointClass is missing or does not implement PluginEntryPoint
   │      - confirm declared extensionPoints/permissions are a subset of the platform enum
   ├─ 5. (Optional, recommended for production — flagged as OQ in §11.10) verify a detached
   │      signature against a vendor's registered public key, or require platform-side
   │      signing after a manual admin review step before activation
   └─ 6. Persist JAR bytes to object storage (MinIO/S3, same bucket family as `recording`,
          §3.1 of TECH-STACK) + insert `plugin_version` row, status = PENDING_REVIEW or
          VALIDATED depending on whether signing is required (§11.10)
   |
   v
PluginRegistrationService (on tenant admin clicking "Install"/"Enable")
   ├─ creates/updates tenant_plugin_installation (tenant_id, plugin_version_id, enabled=true,
   │    granted_permissions = subset of manifest permissions the admin approved)
   ├─ PluginRuntimeManager.load(tenantId, pluginVersionId):
   │    - downloads JAR from object storage (cached on local disk per node)
   │    - creates a new PluginClassLoader, loads entryPointClass, instantiates it via a
   │      no-arg constructor (enforced — no DI into the plugin's own constructor)
   │    - calls entryPoint.onActivate(PluginContext) — first and only privileged callback
   │      that may run setup logic (e.g., test the external CRM connection)
   └─ registers the instance's declared extensionPoints in PluginRegistry, keyed by
        (tenant_id, extension_point) -> ordered list of active plugin instances

   ... later, during normal operation (see §11.5) ...

Agent picks up a call / customer record is fetched
   v
ExtensionPointPublisher.PRE_CONTACT_CONNECT(tenant, contact, customer)
   v
PluginRegistry.lookup(tenantId, PRE_CONTACT_CONNECT) -> [AcmeCrmPlugin instance]
   v
PluginInvocationExecutor.invoke(instance, event, timeout=2s)
   |     (runs on a dedicated bounded executor, TenantContext snapshot/restore, §11.8)
   v
plugin.onPreContactConnect(ctx, event) -> PluginResult (success/data | error)
   v
PluginInvocationLogService.record(...)   (always, success or failure, §11.9)
   v
Result merged back into the contact-connect flow (non-blocking on plugin failure
unless the extension point is explicitly configured as "blocking", §11.5)
```

### 11.5 Hook Mechanism: Event-Driven, Not a Generic Interceptor Chain

**Decision:** extension points are modeled as a fixed, backend-defined set of **typed
domain events with a synchronous-call contract**, dispatched by an `ExtensionPointPublisher`,
not as a generic AOP/interceptor chain woven into arbitrary service methods.

**Rationale:**
- A generic interceptor (e.g., a `@Pointcut` around every service method) would let plugin
  authors implicitly depend on internal method signatures that are free to change — it
  couples the SDK contract to the implementation, which violates the same "stable interface"
  principle behind ADR-05's `TelephonyAdapter`. A fixed, versioned set of named extension
  points (`PRE_CONTACT_CONNECT`, `POST_CONTACT_END`, `CUSTOMER_SYNC`, `DISPOSITION_SET`,
  `MANUAL_ACTION` — directly mapping to the four integration points agreed for this epic) is
  a deliberately small, explicit surface that can be versioned independently of the rest of
  the codebase.
- Each extension point has an explicit **blocking vs. fire-and-forget** classification:
  - `PRE_CONTACT_CONNECT` — **blocking with timeout** (agent desktop waits briefly for a CRM
    lookup before connect; on timeout/error, connect proceeds anyway — never blocks core
    telephony on a plugin, see RT-12);
  - `POST_CONTACT_END`, `DISPOSITION_SET`, `CUSTOMER_SYNC` — **fire-and-forget**, published as
    a RabbitMQ message (`cc.queue.plugin-invocation`) and consumed asynchronously by
    `PluginInvocationConsumer`, decoupling plugin latency entirely from the agent-facing
    request;
  - `MANUAL_ACTION` — **blocking**, since it is a direct user-initiated request/response (the
    agent clicked "Open in CRM" and expects a result), but still timeout-bounded.
- This mirrors the existing RabbitMQ domain-event pattern already used for
  `agent.status.changed` / `call.incoming` (§3.5) rather than introducing a second, competing
  extensibility mechanism.

### 11.6 Plugin SDK (`plugin-sdk` module)

A new, minimal Maven module, `backend/plugin-sdk`, published as the **only** compile-time
dependency a third-party plugin developer needs (no dependency on `backend/app`, Spring, or
JPA). It contains interfaces and immutable DTOs only — no implementations, no Spring
annotations, so it cannot be used to reach into the host application even via the classpath.

```java
// Entry point every plugin must implement
public interface PluginEntryPoint {
    void onActivate(PluginContext context);     // called once on install/enable
    void onDeactivate();                          // called once on disable/uninstall
    default PreContactConnectResult onPreContactConnect(PluginContext ctx, ContactEvent e) { ... }
    default void onPostContactEnd(PluginContext ctx, ContactEvent e) { }
    default CustomerSyncResult onCustomerSync(PluginContext ctx, CustomerSyncRequest req) { ... }
    default void onDispositionSet(PluginContext ctx, DispositionEvent e) { }
    default ManualActionResult onManualAction(PluginContext ctx, ManualActionRequest req) { ... }
}

// The ONLY object through which a plugin reaches the platform.
// Implemented by backend/app, instantiated per-invocation with the calling tenant baked in.
public interface PluginContext {
    CustomerView getCustomer(UUID customerId);            // read-only DTO, scoped to caller's tenant
    void updateCustomerFields(UUID customerId, Map<String, Object> customFields); // customer.custom_fields only
    ContactView getContact(UUID contactId);
    void appendContactNote(UUID contactId, String note);
    HttpEgressClient httpClient();                         // restricted egress, see below
    PluginLogger logger();                                 // writes into plugin_invocation_log, not app logs
    PluginConfig config();                                  // tenant-scoped key/value config the admin set in UI
}

// Egress is allow-listed per plugin, per the manifest's "http:egress:<host>" permissions —
// a plugin cannot make an arbitrary outbound call to a host it didn't declare.
public interface HttpEgressClient {
    HttpResponse get(String url, Map<String, String> headers);
    HttpResponse post(String url, Map<String, String> headers, byte[] body);
}
```

Notable constraints baked into the SDK contract, not left to plugin discipline:
- `CustomerView`/`ContactView` are immutable DTOs (records), never JPA entities — a plugin
  can never obtain a Hibernate-managed entity, a `Session`, or trigger lazy-loading against
  the real schema.
- `updateCustomerFields` only ever writes into `customer.custom_fields JSONB` (already a
  flexible, tenant-owned bag of data per §4.3) — a plugin can never write to a core platform
  column directly, which also keeps this consistent with the project's "no overloaded
  columns" rule (CLAUDE.md): plugin data lives in its own namespaced JSONB key
  (`custom_fields.plugins.<pluginKey>`), never repurposing an existing typed column.
- `HttpEgressClient` enforces the manifest's declared egress hosts at the SDK implementation
  layer (host allow-list checked before every call) and applies a platform-wide circuit
  breaker per `(tenant_id, plugin_key, host)` so a failing external CRM degrades gracefully
  instead of accumulating hanging connections.

### 11.7 Fault Containment: Timeouts, Thread Pools, Crash Isolation

The backend must never be destabilized by a plugin, by design, not by hope:

| Mechanism | Detail |
|---|---|
| Dedicated executor | `PluginInvocationExecutor` is a bounded `ThreadPoolExecutor` (separate from Tomcat's request threads and from the existing `@Async`/`@Scheduled` pools), sized independently so plugin slowness cannot starve normal request handling |
| Per-call timeout | Every `PluginEntryPoint` callback is invoked via `Future.get(timeout)`; default timeouts per extension point (`PRE_CONTACT_CONNECT` 2s, `MANUAL_ACTION` 5s, async ones 30s) are configurable per installation, capped by a platform-wide maximum |
| Timeout = no kill | The JVM cannot forcibly stop a runaway thread; on timeout the invocation is marked `TIMED_OUT` in `plugin_invocation_log`, the result is discarded/ignored by the caller, and the orphaned thread is left to finish into a "fire and forget" sink — repeated timeouts trip a per-installation circuit breaker (see below) |
| Circuit breaker per installation | After N consecutive timeouts/exceptions (default 5) within a rolling window, `tenant_plugin_installation.health_status` flips to `DEGRADED`; the registry stops invoking that installation until an admin re-enables it or a cooldown elapses — surfaced in the admin/supervisor UI |
| Exception containment | Every invocation path wraps the call in `try/catch (Throwable)` — a plugin throwing `Error`/`OutOfMemoryError`-adjacent conditions cannot propagate past the executor boundary; caught and logged as `FAILED` |
| Resource quotas (best-effort) | No hard per-plugin CPU/memory quota is achievable with in-process isolation (JDK has no per-classloader resource control); mitigated operationally via JVM-wide memory limits, GC pause monitoring, and the circuit breaker above — tracked as residual risk RT-10/RT-13, not solved |

### 11.8 Multi-tenancy and Thread-Boundary Rules

Plugin invocation almost always crosses a thread boundary (executor pool, or the
`cc.queue.plugin-invocation` RabbitMQ consumer for async extension points), so it must follow
the project's mandatory `TenantContext` pattern (CLAUDE.md) exactly as `@Async`/`@Scheduled`
code does today (§8.6):

```
Calling thread (request thread or RabbitMQ listener thread):
    TenantContext.Snapshot snapshot = TenantContext.snapshot();
    pluginInvocationExecutor.submit(() -> {
        try {
            TenantContext.restore(snapshot);
            // construct PluginContext with tenantId from TenantContext — never from the
            // plugin or from any value the plugin can influence
            entryPoint.onXxx(pluginContext, event);
        } finally {
            TenantContext.clear();
        }
    });
```

In addition, the `PluginClassLoader` boundary gives a second, independent isolation layer on
top of `TenantContext`: even if a bug caused `TenantContext` to leak or be misread, the
plugin instance handling tenant A's invocation is a physically different object (different
classloader, different heap-resident static state) from the instance handling tenant B's
invocation, because installations are loaded per-`(tenant_id, plugin_key)` (§11.3). All
repositories reached through `PluginContext` still extend `TenantAwareRepository` and still
call `assertSameTenant(...)` before any write — the plugin boundary does not bypass this
project-wide invariant, it sits in front of it.

### 11.9 Data Model

New tables, all tenant-scoped where noted, following the project's RLS pattern (§4.1) — `app.current_tenant_id` set per transaction, RLS policy added in the same migration that creates the table, no overloaded columns (CLAUDE.md):

```
PLUGIN (global catalog entry — NOT tenant-scoped; a plugin definition can be installed by many tenants)
  plugin_id          UUID PK
  plugin_key         TEXT UNIQUE NOT NULL        -- from manifest, immutable across versions
  display_name       TEXT NOT NULL
  vendor             TEXT NOT NULL
  vendor_contact     TEXT
  created_at         TIMESTAMPTZ

PLUGIN_VERSION (global — one row per uploaded JAR version; NOT tenant-scoped)
  plugin_version_id    UUID PK
  plugin_id            UUID FK -> PLUGIN
  version              TEXT NOT NULL              -- semver, from manifest
  jar_object_key        TEXT NOT NULL              -- MinIO/S3 object key
  checksum_sha256        TEXT NOT NULL
  manifest_json          JSONB NOT NULL             -- full parsed manifest, for audit/replay
  sdk_version            TEXT NOT NULL
  status                 TEXT NOT NULL              -- UPLOADED|VALIDATED|PENDING_REVIEW|REJECTED|REVOKED
  validation_errors      JSONB                       -- populated if status=REJECTED
  uploaded_by_user_id    UUID FK -> APP_USER
  uploaded_at            TIMESTAMPTZ
  UNIQUE (plugin_id, version)

TENANT_PLUGIN_INSTALLATION (tenant-scoped; RLS enabled)
  tenant_plugin_installation_id  UUID PK
  tenant_id                       UUID FK -> TENANT NOT NULL
  plugin_version_id               UUID FK -> PLUGIN_VERSION NOT NULL
  enabled                          BOOLEAN NOT NULL DEFAULT FALSE
  granted_permissions              JSONB NOT NULL      -- admin-approved subset of manifest permissions
  health_status                    TEXT NOT NULL        -- HEALTHY|DEGRADED|DISABLED_BY_ADMIN
  consecutive_failure_count        INT NOT NULL DEFAULT 0
  installation_config              JSONB                -- tenant-supplied config (API keys for the
                                                          --   external CRM, etc.) — encrypted at rest,
                                                          --   AES-256-GCM, same converter pattern as
                                                          --   tenant_twilio_config / tenant_ai_config (§4.3)
  installed_by_user_id             UUID FK -> APP_USER
  installed_at, updated_at         TIMESTAMPTZ
  UNIQUE (tenant_id, plugin_version_id)    -- a tenant installs a given version at most once;
                                            -- upgrading creates a new row pointing at a new
                                            -- plugin_version_id (see §11.11 rollback)

TENANT_PLUGIN_EXTENSION_BINDING (tenant-scoped; RLS enabled)
  tenant_plugin_extension_binding_id  UUID PK
  tenant_plugin_installation_id       UUID FK -> TENANT_PLUGIN_INSTALLATION NOT NULL
  extension_point                      TEXT NOT NULL    -- PRE_CONTACT_CONNECT|POST_CONTACT_END|...
  invocation_mode                      TEXT NOT NULL     -- BLOCKING|ASYNC
  timeout_ms                           INT NOT NULL
  display_order                        INT NOT NULL DEFAULT 0  -- when >1 plugin binds the same point
  UNIQUE (tenant_plugin_installation_id, extension_point)

PLUGIN_INVOCATION_LOG (tenant-scoped; RLS enabled; RANGE-partitioned monthly on invoked_at,
                         same pattern as audit_log/contact, §4.2-4.3)
  plugin_invocation_log_id   UUID
  invoked_at                  TIMESTAMPTZ    -- partition key
  tenant_id                   UUID NOT NULL
  tenant_plugin_installation_id UUID FK -> TENANT_PLUGIN_INSTALLATION
  extension_point              TEXT NOT NULL
  related_contact_id           UUID NULLABLE   -- ON DELETE SET NULL, same GDPR-safe pattern as contact.agent_id
  status                       TEXT NOT NULL    -- SUCCESS|FAILED|TIMED_OUT|CIRCUIT_OPEN
  duration_ms                  INT
  error_summary                 TEXT
  request_payload_redacted      JSONB           -- PII-redacted snapshot for debugging
  PRIMARY KEY (plugin_invocation_log_id, invoked_at)
```

Relations: `PLUGIN (1) -> (N) PLUGIN_VERSION -> (N) TENANT_PLUGIN_INSTALLATION (per tenant) ->
(N) TENANT_PLUGIN_EXTENSION_BINDING` and `(N) PLUGIN_INVOCATION_LOG`. `PLUGIN`/`PLUGIN_VERSION`
are intentionally **not** tenant-scoped (the catalog is global; only the *installation* is
tenant-private) — RLS is applied starting at `TENANT_PLUGIN_INSTALLATION`, matching the
existing precedent of global vs. tenant-scoped tables already in the schema (e.g.
`disposition_set` templates vs. `custom_disposition`, §4.3).

### 11.10 UI Integration: Hybrid Hooks + Sandboxed iframe Panels

**(a) Data hooks (Angular calling existing REST endpoints):** for the four extension points
that don't need custom UI (e.g., "show CRM sync status"), the plugin only implements backend
logic; the existing Angular components (agent desktop customer panel, disposition dialog)
call **existing, generic** endpoints —
`GET /api/agent/plugins/{installationId}/extension-points/{point}` — that the frontend already
has, with no plugin-specific frontend code required. This covers `CUSTOMER_SYNC` status
display and `DISPOSITION_SET` side effects without any custom UI.

**(b) Plugin-provided UI panel (iframe / web component):**

```
Angular host (agent desktop / supervisor dashboard)
  <cc-plugin-panel-host [installationId]="..." [mountPoint]="'AGENT_DESKTOP_SIDE_PANEL'">
    <iframe
      [src]="trustedPluginPanelUrl"                 -- served from a separate, plugin-only
                                                       origin (e.g. plugins.<tenant-domain>),
                                                       NEVER same-origin as the main app
      sandbox="allow-scripts allow-forms"            -- explicitly NOT allow-same-origin,
                                                       NOT allow-top-navigation,
                                                       NOT allow-popups
      referrerpolicy="no-referrer"
    ></iframe>
  </cc-plugin-panel-host>
```

- **Origin isolation:** plugin UI assets (extracted from the JAR's `plugin-ui/` resources at
  install time) are served from a dedicated, plugin-specific subdomain/path that is a
  **different origin** from the main Angular app, so the browser's same-origin policy alone
  blocks the iframe from reading the host page's DOM, cookies, or `localStorage` even without
  relying on the `sandbox` attribute.
- **`sandbox` attribute:** `allow-scripts allow-forms` only — no `allow-same-origin` (keeps
  the iframe's origin opaque/null if served same-origin by mistake, as a defense-in-depth
  backstop), no `allow-top-navigation`, no `allow-popups`, no `allow-pointer-lock`.
- **CSP:** the host page sets `frame-src` to the specific plugin-asset origin pattern only
  (not `*`); the plugin asset response itself sets a strict CSP (`default-src 'self'`,
  `connect-src` limited to the same egress allow-list declared in the manifest) so the panel's
  own JS cannot be used to exfiltrate data to arbitrary third parties even if compromised.
- **postMessage SDK (`window.postMessage`-based, host <-> iframe):** the *only* communication
  channel between the iframe and the host Angular app. A small `plugin-ui-sdk.js` (shipped by
  the platform, not by the plugin vendor) is injected into the iframe and exposes a typed,
  promise-based API to the plugin's own UI code:
  ```
  PluginUiSdk.getContext()              -> { tenantId, contactId, customerId } (read-only,
                                              minimal — never the full customer/contact record)
  PluginUiSdk.invokeManualAction(actionId, payload) -> Promise<ManualActionResult>
                                              (routes through the SAME backend
                                               PluginInvocationExecutor path as §11.7 —
                                               the iframe never calls the plugin's backend
                                               logic directly, only via this REST round trip)
  PluginUiSdk.requestResize(height)     -> host adjusts iframe height
  PluginUiSdk.notify(message, severity) -> host shows a toast
  ```
  The host validates `event.origin` against the expected plugin-asset origin on every
  received message and validates the message shape against a fixed schema before acting on
  it; messages from unexpected origins are dropped and logged.
- **No direct backend access from the iframe's own JS to anything outside the manual-action
  REST endpoint** — the iframe cannot call arbitrary `/api/**` endpoints with the agent's
  session, because it never receives the host's JWT (the SDK proxies the one allowed call
  through the host page, which attaches auth).

### 11.11 Versioning, Enable/Disable, and Rollback

- **Versioning:** semver in the manifest; `PLUGIN_VERSION` rows are immutable once `VALIDATED`
  (never edited in place — mirrors the Flyway "never edit an applied migration" rule in
  CLAUDE.md). A new version is always a new `plugin_version` row.
- **Upgrade flow:** admin uploads a new version of an already-known `plugin_key`; on
  "Install"/"Activate", a **new** `TENANT_PLUGIN_INSTALLATION` row is created pointing at the
  new `plugin_version_id`; the old installation row is flipped to `enabled=false` but kept
  (not deleted) — this is the rollback mechanism: re-enabling the prior row's `enabled` flag
  and disabling the new one is an instant, no-redeploy rollback if the new version misbehaves
  (surfaced by the circuit breaker in §11.7 going `DEGRADED` shortly after an upgrade).
- **Disable per tenant:** `tenant_plugin_installation.enabled=false` immediately removes all
  of that installation's bindings from `PluginRegistry`'s lookup table; in-flight async
  invocations already queued in `cc.queue.plugin-invocation` are still processed but logged
  with a `status=SKIPPED_DISABLED` if they arrive after the disable, not silently dropped.
- **Uninstall:** calls `entryPoint.onDeactivate()` (best-effort, also timeout-bounded), then
  unloads the `PluginClassLoader` (drops the last strong reference so it becomes eligible for
  GC) and deletes the `TENANT_PLUGIN_INSTALLATION` + bindings; `PLUGIN_INVOCATION_LOG` history
  is retained (`tenant_plugin_installation_id` FK uses `ON DELETE SET NULL`, consistent with
  the GDPR-safe FK pattern already used for `contact.agent_id`/`contact.customer_id`, §4.3) so
  audit history survives uninstall.
- **Platform-level kill switch:** `plugin_version.status` can be flipped to `REVOKED` by a
  global system administrator (not a tenant admin) — e.g. a vendor's plugin is found to be
  malicious — which immediately disables every tenant's installation of that version
  regardless of their individual `enabled` flag, checked at lookup time in `PluginRegistry`.

### 11.12 Audit and Observability

- Every invocation (success, failure, timeout, circuit-open skip) is written to
  `plugin_invocation_log` (§11.9) — this is the plugin-specific equivalent of the platform's
  `@Audited`/`audit_log` mechanism (§6.7), kept as a separate table rather than overloading
  `audit_log` because the volume/shape (per-call latency, payload snapshots) and retention
  needs differ materially from administrative audit events.
- Install/uninstall/enable/disable/permission-grant actions on
  `tenant_plugin_installation` additionally go through the existing `@Audited` AOP mechanism
  into `audit_log` (§6.7), since those are exactly the kind of administrative state changes
  `audit_log` already exists to capture — this is intentionally **not** duplicated into
  `plugin_invocation_log`.
- `health_status`/`consecutive_failure_count` on `tenant_plugin_installation` are surfaced in
  the supervisor/admin plugin management screen, following the same pattern as
  `EtlStatusController` (§3.6/§8.3) for operational visibility of an async background
  mechanism.

### 11.13 Sequence Diagram: Upload to First Invocation

```mermaid
sequenceDiagram
    participant Admin as Tenant Admin (Angular)
    participant API as PluginUploadController
    participant Val as PluginValidationService
    participant Store as MinIO/S3
    participant Reg as PluginRegistrationService
    participant RT as PluginRuntimeManager
    participant Registry as PluginRegistry
    participant Agent as Agent Desktop (Angular)
    participant Pub as ExtensionPointPublisher
    participant Exec as PluginInvocationExecutor
    participant Plugin as Plugin instance (own ClassLoader)
    participant Log as PluginInvocationLogService

    Admin->>API: POST /api/supervisor/plugins (JAR)
    API->>Val: validate(jarBytes)
    Val->>Val: checksum, manifest schema, ASM static scan
    Val->>Store: store JAR (if VALIDATED)
    Val-->>API: PLUGIN_VERSION (status=VALIDATED|REJECTED)
    API-->>Admin: 201 Created / 400 with validation_errors

    Admin->>API: POST /api/supervisor/plugins/{id}/install
    API->>Reg: install(tenantId, pluginVersionId, grantedPermissions)
    Reg->>RT: load(tenantId, pluginVersionId)
    RT->>Store: download JAR
    RT->>RT: new PluginClassLoader; load entryPointClass
    RT->>Plugin: onActivate(PluginContext)
    RT->>Registry: register bindings (tenant, extensionPoints)
    Reg-->>Admin: installation ENABLED

    Note over Agent,Log: Later — agent handles an incoming call
    Agent->>Pub: contact about to connect (PRE_CONTACT_CONNECT)
    Pub->>Registry: lookup(tenantId, PRE_CONTACT_CONNECT)
    Registry-->>Pub: [installation: acme-crm-sync]
    Pub->>Exec: invoke(plugin, event, timeout=2s)
    Exec->>Plugin: onPreContactConnect(ctx, event)
    Plugin-->>Exec: PreContactConnectResult
    Exec->>Log: record SUCCESS/FAILED/TIMED_OUT
    Exec-->>Pub: result (or empty on timeout — never blocks connect)
    Pub-->>Agent: enriched contact data (or none)
```

### 11.14 New ADRs

### ADR-09: In-Process ClassLoader Isolation for Tenant Plugins (Not a Separate Process/Container)

**Decision:** plugins execute in the same JVM as the Spring Boot application, each installation
behind its own `ClassLoader`, rather than in a separate process (e.g., a sidecar JVM) or a
container (e.g., gVisor/Firecracker microVM per plugin).

**Rationale:** at the target scale (50 tenants, a handful of plugins per tenant), per-plugin
process/container isolation would multiply operational surface area (process supervision,
IPC/RPC serialization for every SDK call, container image management for arbitrary
tenant-uploaded code) disproportionately to the actual threat model for a B2B SaaS platform
where plugin vendors are vetted business partners, not anonymous third parties. In-process
isolation accepts a smaller but non-zero residual risk (RT-10) in exchange for materially
lower latency (no IPC marshaling on every `PluginContext` call, important for the
`PRE_CONTACT_CONNECT` blocking path's 2s budget) and lower operational cost.

**Consequences:** the platform cannot offer a hard security boundary against a fully
malicious plugin author; mitigations are procedural (manifest permission review, optional
signing, RT-10/RT-13) and operational (timeouts, circuit breakers, §11.7), not absolute.
This must be communicated in the plugin vendor agreement/terms of service — a non-engineering
consequence worth flagging to product/legal stakeholders.

**Migration path:** the `PluginContext` facade (§11.6) is deliberately the *only* surface a
plugin touches; if a future epic needs harder isolation (e.g., a regulated tenant requires
container-per-plugin), the SDK contract does not need to change — only `PluginRuntimeManager`'s
implementation of "how is `entryPoint.onXxx` actually invoked" would be replaced with an
RPC call into a sidecar/container, with `PluginContext` calls proxied the same way
`TelephonyAdapter` (ADR-05) abstracts the provider underneath a stable interface.

**Addendum — several backend instances (BE-178, EPIC-33).** In-process means the runtime (`PluginRegistry`,
`PluginRuntimeManager` handles/ClassLoaders, circuit-breaker state) is per instance. The database stays the source of
truth (`tenant_plugin_installation.enabled`, `plugin_version.status`); every instance converges its own memory by (1)
Redis pub/sub hints on `cc:plugin:sync:<env>` published after the DB commit (`INSTALLATION_CHANGED`, `VERSION_REVOKED`,
`CIRCUIT_OPENED/CLOSED`; the receiver re-reads the DB, so loss/duplication/reordering is harmless), (2) a periodic
per-instance reconciliation against the DB — deliberately without ShedLock, because it reconciles each instance's own
memory — also run on every (re)subscription, and (3) lazy loading in the invocation path (RabbitMQ consumer; the
latency-budgeted blocking paths only trigger a background sync). The `REVOKED` kill switch is applied on every instance in
tens of milliseconds normally and within one reconciliation interval (default 30 s) if the event is lost. The circuit
breaker keeps a local counter (no Redis round-trip on the 2 s `PRE_CONTACT_CONNECT` path) and propagates the OPEN/CLOSED
state. Hardening after code review: each installation's state changes run under a per-installation lock with a fresh DB read
inside it (a stale snapshot never resurrects a disabled plugin); event pairs (tenantId, installationId) are verified
against the local handle; revocation requires DB confirmation (unknown version = ignored, DB outage = unload with a
TTL-bounded block only); the slow `onDeactivate` phase of a revocation runs in parallel and the fast unload path of
events never queues behind loads. BE-245: the envelopes are HMAC-signed with the SAME secret and mechanism as the
`cc:ws:*` channels (no new variable; a missing secret blocks the prod start), and an administrator's change of
`installationConfig` reloads the plugin on every instance (configuration fingerprint in the handle, repaired by the
reconciliation if the event is lost). Details: `documentation/tech/04-backend.md` §4.9.

**Addendum (BE-244, executor model and lifecycle quarantine).** The runtime sync uses five single-purpose executors so that no
kind of work can starve another: `event` (fast unload part of an event), `load` (priority path: the reload an event asked for
— an `enable` or version change no longer waits behind a full reconciliation pass, which takes minutes with many JARs),
`bulk` (periodic reconciliation, one thread), `asset` (the lazy load behind the PUBLIC asset endpoint, with a global token
bucket in front of the tenant scan) and `revoke` (kill switch phase 1). A full queue never loses state: it is counted
(`plugin.sync.dropped{reason}`), logged, and the DB-driven reconciliation catches up. `unload` now detaches AND disposes the
old instance under one per-installation `KeyedLocks` lock, so a later `load` of the same installation cannot overtake it; the
kill switch (`unloadByVersion`) stays two-phase and lock-free. An `onActivate` that times out leaves an unstoppable thread
(the in-process model has no hard kill, as ADR-09 states), so the installation is quarantined (TTL, doubling on repeats,
keyed to the version and configuration it hung with) instead of retried in a loop, orphans are counted
(`plugin.lifecycle.orphaned`), and pool saturation is told apart from a plugin timeout (never quarantines the victim).
This bounds, but does not remove, the residual risk ADR-09 accepts: a hostile plugin can still burn lifecycle threads once per
(version, configuration, TTL) per instance.

**Addendum (BE-244 review, orphaned threads).** Two limits tighten that residual risk. (1) *Revocation of the context:* every
loaded instance has a one-way `PluginRevocation` flag shared by its `PluginContext`s and the clients/config/logger they hand
out; it is set BEFORE the class loader is closed (unload, kill switch phase 1, timeout of a callback) and every platform API
reachable from plugin code checks it, so an orphaned thread of a revoked or timed-out plugin can no longer touch the tenant's
data, egress or decrypted secrets (it cannot be stopped, but it is cut off). (2) *Bounded orphans:* orphans are counted per
(tenant, plugin) and globally, keyed independently of the configuration fingerprint, so an administrator changing the
configuration cannot mint fresh attempts; past `plugins.lifecycle.max-orphans-per-plugin` (2) the plugin's `load` is refused
without touching the pool (the global cap only refuses plugins that already have an orphan), and a hanging `onDeactivate`
quarantines the installation like `onActivate` does. The residual risk is now: a hostile plugin can burn at most
`max-orphans-per-plugin` lifecycle threads per instance until they really return. The invariant "a load starts only after the
old instance was disposed" holds for `unload` but deliberately not for the REVOKED path (the kill switch never waits); the old
instance is already cut off by its revocation flag. Also: one hanging installation can no longer starve the event executor
(coalescing key held to the end of the task), and the lock hierarchy tenant -> installation -> load is documented in
`KeyedLocks`. Details: `documentation/tech/04-backend.md` §4.9.

**Addendum (BE-246, owner decisions of 2026-11-28).** (a) The circuit breaker now half-opens: after
`plugins.circuit-breaker.open-ttl` (default 60 s) an open circuit — local or opened remotely — lets exactly ONE probe call per
instance through; a success closes it (and propagates `CIRCUIT_CLOSED`), a failure reopens it with a fresh TTL (and propagates
`CIRCUIT_OPENED`). Half-open never applies to `REVOKED`/the kill switch. The circuit state is still NOT restored from
`health_status=DEGRADED` in the database (decision of round 80 confirmed): a restart starts closed. (b) The JAR is verified
against `plugin_version.checksum_sha256` before it is loaded (mismatch = refusal), the handle remembers the verified checksum, and
the reconciliation reloads a plugin whose version row was overwritten in place (catalog checksum changed) or whose local copy
changed (stat pre-check, hash only on a changed stat). (c) The public `PluginAssetController` lazily loads an installation this
instance has not reconciled yet (bounded wait, 503 + `Retry-After` on timeout, negative cache and an in-flight cap against id
scans, plus a cap on HTTP threads waiting for the same slow load) instead of answering 404. (d) Rolling deploy from a version without the sync listener is a documented procedure
(`DEPLOYMENT.md`), not an envelope-versioning feature: the old instance catches up by reconciliation (<= 30 s) or at restart.
(e) Review hardening: half-open is an explicit contract — `tryAcquire` returns a permit carrying a probe token, `isOpenReadOnly`
reads without side effects, callers release the probe in a `finally`, and only the call that holds the token decides the probe
(a stale in-flight result neither closes nor reopens the circuit, so a partially failing plugin cannot flap it). The open TTL carries
a +/-10% jitter, and since each instance holds its own lease at most N probes (N = instances) run per TTL after a shared opening,
not one globally; that is accepted (a failed probe re-publishes `CIRCUIT_OPENED`, which renews the TTL elsewhere, so there is no
cascade). A reload caused by a changed JAR/version/configuration first downloads and verifies the new JAR and only then unloads the old
instance: on a mismatch the old handle keeps serving (WARN, `plugin.sync.reload.refused`, backoff), whereas `REVOKED`/disable still
unload at once.

### ADR-10: Event-Driven Extension Points Over a Generic Interceptor Chain

**Decision:** a fixed, versioned set of named extension points (`PRE_CONTACT_CONNECT`,
`POST_CONTACT_END`, `CUSTOMER_SYNC`, `DISPOSITION_SET`, `MANUAL_ACTION`) dispatched by
`ExtensionPointPublisher`, rather than a generic AOP-based interceptor woven into arbitrary
service methods.

**Rationale:** see §11.5. A fixed extension-point enum is independently versionable and keeps
the SDK contract decoupled from internal method signatures, the same way `TelephonyAdapter`
(ADR-05) decouples telephony provider details from the routing engine.

**Consequences:** adding a new extension point in a future epic requires a backend code
change (a new enum value + publisher call site) — by design, this is a deliberate gate against
extension-point sprawl, not an oversight.

### ADR-11: JAR Upload with Manifest + Static Scan as the Primary Gate; Signing as a Hardening Option, Not a Day-1 Requirement

**Decision:** the upload pipeline (§11.4) enforces manifest schema validation, checksum
verification, and an ASM-based static bytecode scan against a package blacklist as the
mandatory gate. Cryptographic signing of the JAR by the vendor is supported by the data model
(`plugin_version.status=PENDING_REVIEW`) but is **not** a hard Day-1 requirement — left as an
open question for the security/compliance review before production rollout (§11.16, OQ-28-1).

**Rationale:** signing requires a key-distribution and vendor-onboarding process that does not
yet exist for this platform's partner ecosystem; gating the entire epic on building that
process first would block the integration use cases (CRM sync) that are the actual business
driver. The static-scan + manual-review-before-activation combination is a pragmatic
intermediate control appropriate for an initial rollout with a small, known set of vetted
integration partners.

**Consequences:** until signing is mandatory, the platform is relying on (a) the static scan,
(b) the in-process containment controls in §11.3/§11.7, and (c) administrative trust in
whichever tenant admin clicks "Install" — equivalent in spirit to how browser extensions or
IDE plugins are typically trusted today. This is recorded as RT-13 below and should be
revisited before onboarding any tenant's plugin vendor that the platform operator has not
vetted directly.

### ADR-12: Plugin UI via Cross-Origin Sandboxed iframe + postMessage SDK, Not a Web Component Loaded Same-Origin

**Decision:** plugin-provided UI panels are rendered in a `sandbox`-restricted `<iframe>`
served from a separate origin, communicating with the Angular host exclusively through a
purpose-built `postMessage`-based SDK (§11.10), rather than loading plugin-supplied JS as a
same-origin Angular web component / custom element.

**Rationale:** a same-origin web component would execute with the full privileges of the host
page — access to `localStorage`, cookies, the agent's JWT in memory, and the DOM of the rest
of the application. Given that plugin code is third-party and uploaded at runtime (the exact
opposite trust level of the platform's own first-party Angular code, which is the only code
the project's "standalone components only, no NgModules" frontend rules — CLAUDE.md — were
designed to govern), cross-origin iframe isolation is the only option consistent with not
trusting plugin UI code at the same level as first-party code.

**Consequences:** plugin UI panels cannot directly manipulate the host DOM or access host
application state beyond what `PluginUiSdk.getContext()` deliberately exposes (§11.10);
plugin vendors must build their panel as a standalone static web app (any framework, since it
runs in an isolated iframe) rather than as an Angular component — a constraint that must be
documented in the plugin developer guide.

### ADR-13: Plugin Data Tables Are Tenant-Scoped Starting at the Installation Level, Not at the Catalog Level

**Decision:** `PLUGIN` and `PLUGIN_VERSION` are global (no `tenant_id`, no RLS);
`TENANT_PLUGIN_INSTALLATION`, `TENANT_PLUGIN_EXTENSION_BINDING`, and `PLUGIN_INVOCATION_LOG`
are tenant-scoped with RLS enabled (§11.9).

**Rationale:** mirrors the existing precedent for global-vs-tenant-scoped tables in the schema
(e.g. global `disposition_set` templates vs. tenant-scoped `custom_disposition`, §4.3) — the
*definition* of a plugin (what code, what version, what it declares it can do) is shared
infrastructure metadata, while the *decision to run it, with what permissions, for which
tenant* is exactly the kind of data that must never leak across tenants and therefore gets
the full RLS treatment from §4.1.

**Consequences:** a single buggy or malicious plugin *version* can be globally revoked
(ADR-11/§11.11) without per-tenant cleanup, while each tenant's choice to install/configure/
enable it remains fully isolated and independently auditable.

### ADR-14: WebSocket Delivery Across Backend Instances — Redis Pub/Sub Fan-out into the Local Simple Broker (Accepted); RabbitMQ STOMP Relay as the Escalation Path

> Numbered after ADR-13 and recorded here (next to ADR-09…ADR-13); it is a platform-wide decision of EPIC-33
> (ticket BE-174), not a plugin decision. Spike code/method/raw numbers:
> `documentation/tech/adr-14-ws-broker-spike.md`.

**Status:** **Accepted (owner, 2026-11-13) — option B.** This deviates from the default originally assumed in BE-175/BE-176
(RabbitMQ STOMP relay); the relay option stays fully specified below as the escalation path.

**Context.** `WebSocketConfig` uses `enableSimpleBroker("/topic", "/user")`: an in-memory broker per JVM.
`WebSocketEventBroadcasterImpl` (the only user of `SimpMessagingTemplate`; verified by grep) therefore reaches only
the sessions connected to the instance that called it, which blocks running more than one replica (§8.6 gate: more than
1 replica only after BE-175 and BE-179). Today's destinations: `/topic/user/{userId}/events` (unicast — *not* a
`/user/...` destination), `/topic/tenant/{tenantId}/agents`, `/topic/tenant/{tenantId}/supervisor`
(+ `/supervisor/metrics`). Target scale (PRD NFR-P05, ADR-03): ~100 agents x ~50 tenants = **~5,000 sessions**, 2–5 instances.

**Finding F-1 (existing defect, independent of the broker choice).** There is **no SUBSCRIBE authorization**:
`WebSocketAuthInterceptor` acts only on CONNECT and the `@SubscribeMapping("/topic/...")` in `WebSocketController` is
never invoked for broker destinations (and only logs). Reproduced in the spike with the production-equivalent
setup (SimpleBroker + CONNECT-only auth): an `AGENT` of tenant 1 subscribed to `/topic/**`, `/topic/tenant/*/agents`
and `/topic/user/{otherUser}/events` (Ant patterns are honoured by the simple broker) **and received tenant 2's and another
user's events**. This is fixed independently of the broker choice in ticket **BE-229** (P0, SUBSCRIBE allow-list + SEND control; requirement R1).

**Options.**

| Criterion | A: `enableStompBrokerRelay` -> RabbitMQ `rabbitmq_stomp` | B: Redis pub/sub fan-out into the local SimpleBroker | C: separate WS gateway service |
|---|---|---|---|
| Unicast to one agent | works; `/user/queue/...` also works across instances only with `setUserDestinationBroadcast` (verified), but leaks one **durable** queue per session (below); `/topic/user.{id}.events` works | works with today's `/topic/user/{id}/events` (every instance receives it, only the owner has a session); `convertAndSendToUser` across instances not supported (unused by the app) | same as A or B inside the gateway |
| `/topic` broadcast | native | native | native |
| Destination names | **must change**: RabbitMQ rejects `/` inside a topic name (`'/user/…/events' is not a valid topic destination`); dots required -> FE + BE rename | unchanged | unchanged or renamed |
| Authentication (inbound interceptor) | stays in the app (verified: CONNECT + SUBSCRIBE interceptor runs before the relay) | stays | moves/duplicates in gateway (JWT validation twice) |
| Per-tenant subscription authorization | app allow-list is **mandatory**: the broker itself honours `#`/`*` (raw STOMP client subscribed `/topic/#` and received other tenants' events); STOMP port must never be reachable by clients | app allow-list mandatory too (simple broker honours Ant patterns, F-1) | in gateway |
| Latency (light load, 100 msg/s) | p50 5.8 / p95 16.3 ms (+2.8 / +7.8 ms vs. local) | p50 9.7 / p95 30.5 ms (untuned Lettuce listener; same order of magnitude) | extra hop |
| Broker restart | **all sessions dropped**; recovery 38.9 s (broker boot ~25–35 s) + reconnect storm: 11,155 closes / 500 sessions | no session drop; events lost only during the gap (at-most-once, consistent with FE-152) | gateway restarts drop sessions |
| Resources at 500 sessions | 502 TCP conns + 502 channels, **1,004 queues/consumers**, ~10k Erlang procs, ~1 fd/session, +240–290 MB RAM, ~77 % of one core at 5.1k deliveries/s | Redis: 5 connections, ~4 MB, ~1.4 % CPU | new deployable + still needs A or B behind it |
| Ops cost | plugin on all nodes, `cc_relay` user/vhost, TLS on 61613, `nofile` raise, memory sizing, FE rename | none new (spring-data-redis already present) | highest (new service, CI/CD, scaling) |
| Custom code | ~config only | ~150 LOC (publisher + subscriber + metrics) | large |
| Presence events (BE-210) | unchanged (verified) | unchanged | must move into the gateway |

**Spike results** (single host, 4 vCPU, everything incl. RabbitMQ/Redis and 500 simulated clients on one machine and one
JVM, so absolute latencies are pessimistic and tails are harness-bound; Spring Boot 3.3.5, RabbitMQ 3.13.7; 2 app instances,
500 sessions = 10 tenants x 50, 250 per instance, each tenant 10 events/s to its topic (fan-out 50) + 100 unicasts/s, publishers alternate
instances so ~50 % of deliveries cross instances, 60 s):

| Scenario | Deliveries (expected/received) | p50 | p95 | p99 | max |
|---|---|---|---|---|---|
| Today: 1 instance, SimpleBroker (baseline) | 314,160 / 314,160 | 50.9 ms | 204.8 ms | 431.5 ms | 972 ms |
| A: relay, 2 instances | 285,550 / 285,600 (0 lost) | 137.0 ms | 390.5 ms | 527.1 ms | 883 ms |
| A, same-instance vs cross-instance deliveries | 142.7k / 142.9k | 137.8 / 136.0 ms | 392.7 / 388.6 ms | 525.8 / 528.2 ms | – |
| B: Redis fan-out, 2 instances | 312,120 / 312,120 | 34.5 ms | 402.8 ms | 946.2 ms | 1,813 ms |
| Light load (100 unicast/s): local / A / B | 3,010 / 3,130 / 3,010, 0 lost | 3.0 / 5.8 / 9.7 ms | 8.5 / 16.3 / 30.5 ms | 14.4 / 25.5 / 58.7 ms | – |

Delivery A -> B for `/topic/...` (and `/user/queue/events` with `setUserDestinationBroadcast`) was confirmed, cross-tenant
subscriptions were denied by the allow-list (cross-tenant, cross-user, `#`, `*`, `tenant.#`, legacy slash names, relay-internal
topics), presence events (`SessionConnectedEvent` with principal, `SessionSubscribeEvent`, `SessionDisconnectEvent`, also on TCP abort) fire
**on the instance holding the WebSocket, never on the other** — the relay only changes the app<->broker leg, the browser's
socket still terminates in the app (so the BE-174 premise that CONNECT/DISCONNECT become visible only to the broker does not hold).
Under A at 500 sessions: broker RAM 161 MB idle -> 201 MB (sessions, no traffic) -> 397–449 MB (under load); with the container's default
`nofile`=1024 the broker reports `sockets_total`=832, i.e. a hard ceiling of ~830 sessions (500 sessions used 549 fds).
Extrapolation to 5,000 sessions: ~5,000 connections, ~10,000 queues, ~100k Erlang processes, +0.4–2.9 GB RAM (0.08 MB/session idle … 0.57 MB/session
under load) against a 1.6 GB high watermark of a 4 GB node (DEPLOYMENT §20), where hitting the watermark **blocks publishers of the business
queues too**. Not measured beyond 500 sessions (single 4-core host shared with other workloads); to be verified in BE-184/BE-175.

**Decision (accepted by the owner, 2026-11-13).** Adopt **Option B** for the current scale: keep `SimpleBroker` per instance, publish every WebSocket event once to
a Redis pub/sub channel and have every instance re-inject it into its local broker (sessions are always local to one instance). Reasons:
(1) no session loss when the infrastructure restarts (A: 500 sessions x ~22 reconnects each during a 35 s broker restart; Redis blips are invisible to sockets);
(2) zero new infrastructure and no destination rename or FE change, so BE-175 shrinks and FE-155 becomes independent;
(3) WS fan-out (~5k deliveries/s at 500 sessions, ~50k at 5,000) stays off the RabbitMQ nodes that carry routing/telephony events — under A a
WS-induced memory alarm would stall contact routing; under B the extra Redis load is ~1 % CPU;
(4) A's per-session cost (2 queues, 1 TCP connection, ~1 fd) and operational surface (plugin, TLS, ulimits, vhost/permissions, `/user/queue` leak) buys nothing the app uses today:
no `convertAndSendToUser` across instances, no replay, no durable user queues;
(5) presence (BE-210/BE-217) and the `WebSocketAuthInterceptor` stay untouched.
**C is deferred**: it still needs A or B behind it and adds a service to deploy; revisit when WS-tier deploys dropping sessions or connection counts justify a separate tier.
**Escalate to A** if any of: > ~10 instances or > ~20k sessions (B fans every message into every instance); a need for delivery guarantees/replay or durable per-user queues;
total WS publish rate > ~2,000 msg/s (each instance would ingest all of it); multi-datacentre WS. If the owner prefers A now, apply the "A requirements" below.

**Consequences.** At-most-once delivery (as today; resync on reconnect is FE-152/FE-155). Every instance receives every WS event (N x fan-in; trivial at
~500 publishes/s). Redis becomes a runtime dependency of event delivery (it already is for presence, ShedLock §8.6, caches): publish failures fall back to
local-only delivery with a metric. Rolling deployments drop sockets of the restarted instance exactly as today. `convertAndSendToUser` must not be used for cross-instance
unicast (documented rule: unicast = `/topic/user/{id}/events` through the broadcaster).

**Requirements for BE-175 (Option B).**
- **R1 (P0, owned by BE-229, delivered in parallel with/ahead of BE-175, not part of BE-175):** SUBSCRIBE allow-list in the inbound interceptor — only `/topic/user/{ownUserId}/events`, `/topic/tenant/{ownTenantId}/agents` (BE-235: SUPERVISOR/ADMIN only; plus `.../queue` for every tenant role),
  `/topic/tenant/{ownTenantId}/supervisor[/metrics]` (SUPERVISOR/ADMIN only), strict regex with UUIDs (no `*`, `**`, `?`, `{`, `#`); everything else (including `/app/**` and `/user/**` unless justified) -> ERROR + close;
  negative tests (cross-tenant, cross-user, patterns, role). Replace the no-op `@SubscribeMapping`.
- `WebSocketEventBroadcasterImpl` publishes an envelope {destination, JSON payload, tenantId, originInstance, ts} to one Redis channel (single choke point; keep method contracts and the
  swallow-and-log error handling); a `RedisMessageListenerContainer` subscriber (reconnect/resubscribe built in) calls `SimpMessagingTemplate.convertAndSend` locally with the same content type; bounded hand-off + drop counter instead of unbounded buffering;
  accept only the three known destination prefixes from the channel.
- On publish failure: deliver locally and count it; no double delivery when publish succeeded. Metrics `ws.fanout.{published,received,dropped,local_fallback}`; Redis listener state in `/actuator/health`.
- Verify Redis `client-output-buffer-limit pubsub` (default 32mb/8mb/60 s) in compose/DEPLOYMENT; channel name from config, no secrets involved.
- Keep `/topic/**` destinations, `/app/ping`, heartbeat and `AgentPresenceEventListener` unchanged; remove the `/user` simple-broker prefix only if the PONG `@SendToUser` is deliberately dropped or moved to `/topic/user/{id}/events` (the FE does not subscribe to `/user/events` today).
- BE-176: 2 Spring contexts + Redis (+ Postgres) Testcontainers; A->B delivery for user and tenant topics; tenant isolation negatives; events from ShedLock jobs reach sessions on every instance; Redis restart -> sessions stay connected, delivery resumes; presence events local to the holding instance.
- Load check in BE-175/BE-184: 500 sessions at 10 events/s/tenant (this ADR's profile) and a 5,000-session extrapolation run.

**A requirements (only if the owner selects the relay).** `reactor-netty-http` dependency (absent today — `enableStompBrokerRelay` fails at start with "No compatible version of Reactor Netty");
`rabbitmq_stomp` in `enabled_plugins` on every node (compose local/local-demo via mounted `enabled_plugins`; DEPLOYMENT §20; Kubernetes statefulset config) and STOMP port 61613 reachable **only** from the app network (the broker enforces no
destination ACL: raw STOMP `/topic/#` received other tenants); dedicated vhost (e.g. `/contact-center-ws`) and user `cc_relay` (no management tag) with least privilege — validated in the spike:
configure `^(stomp-subscription-.*|events-user.*)$`, write `^(amq\.topic|amq\.default|stomp-subscription-.*|events-user.*)$`, read `^(amq\.topic|stomp-subscription-.*|events-user.*)$` — credentials only via `.env`/secret store
(`websocket.relay.login/passcode`, set `setClientLogin/Passcode` and `setSystemLogin/Passcode`), never in the repo; TLS on the STOMP listener (61614) with a custom `ReactorNettyTcpClient` (`setTcpClient`), also to list several broker nodes;
raise `nofile` for the RabbitMQ container/pods (>= 65,536; default 1024 caps at ~830 sessions) and size memory for ~0.6 MB/session or run a dedicated broker/vhost-isolated node for WS;
rename destinations to `/topic/user.{userId}.events`, `/topic/tenant.{tenantId}.agents|supervisor|supervisor.metrics` (touch points: `WebSocketEventBroadcasterImpl`, `SupervisorMetricsService.METRICS_DESTINATION`, FE `websocket.service.ts`,
`supervisor-metrics.service.ts`, `user-list.component.ts`, specs); for the rolling deploy rewrite legacy slash SUBSCRIBE destinations to the dotted form in the interceptor for one release (old FE builds would otherwise loop on ERROR);
do **not** use `/user/queue/...` (RabbitMQ `/queue/` queues are durable and not auto-deleted: 500 sessions left 500 queues behind) or, if unavoidable, inject `auto-delete:true` server-side; omit `setUserDestinationBroadcast/RegistryBroadcast` when `/user` is unused (verified to work when needed);
heartbeats are passed through to the broker (a client that stops sending heartbeats is cut by the broker with "Connection to broker closed") — FE-155/FE-164 must keep `heartbeatOutgoing` alive in background tabs, set `setSystemHeartbeatSendInterval/ReceiveInterval` (10 s used in the spike);
broker down: every session is closed and rejected until the relay reconnects (BrokerAvailabilityEvent false/true observed on both instances, 350 `MessageDeliveryException`s in 35 s) -> health indicator on `BrokerAvailabilityEvent`, rate-limited error logging, FE reconnect backoff with jitter **before** production (fixed 1 s produced ~320 reconnects/s), and the presence grace period (90 s) must stay above the broker restart time (~35 s measured);
presence listeners must be idempotent (duplicate `SessionDisconnectEvent`s seen); BE-176 additionally covers the broker restart.

**Owner decisions and open items.** Resolved 2026-11-13: (1) option B approved as the default for BE-175/BE-176; (2) R1 is shipped as its own P0 ticket BE-229. **Still open:** (3) Is ~5,000 sessions / 2–5 instances the right design envelope, and may BE-175 acceptance include a 5,000-session test? (4) For A: dedicated RabbitMQ (vhost-isolated node) for WS acceptable?

**Implementation status (BE-175 ✅ / BE-176 ✅, 2026-11-14) — option B delivered.** Code: `infrastructure/websocket/*`
(`WebSocketFanoutPublisher`, `WebSocketFanoutSubscriber`, `WebSocketLocalDispatcher`, `WebSocketFanoutMetrics`,
`WebSocketFanoutProperties`, `WebSocketFanoutHealthIndicator`), `infrastructure/config/WebSocketFanoutConfig`,
`security/StompDestinations`; `WebSocketEventBroadcasterImpl` is the single entry. Details in
`documentation/tech/04-backend.md` §4.8.
- *Container/executor (requirement (a)):* same `PubSubListenerContainer` + `PubSubListenerContainerSupervisor` pattern as
  BE-179 (no autostart, recovery 5 s, supervisor backoff 1–30 s, so the app boots without Redis), but a **dedicated
  instance** `wsFanoutListenerContainer` with ONE dispatch thread (the shared 2-thread container would reorder events of
  one sender) and a larger bounded queue (8192; overflow = drop + `ws.fanout.dropped{reason=dispatch_queue_full}`), so a
  burst of WS events cannot starve cache invalidations. The BE-179 container is `@Primary`.
- *Duplicates from unlocked jobs (review M1):* "exactly once" holds for RabbitMQ events and ShedLock jobs. The only
  job publishing to WebSocket without `@SchedulerLock` is `RoutingServiceImpl#pollAvailableAgents`; its periodic
  QUEUE_AGENT_UPDATE snapshot goes through `sendToTenantQueueOncePerWindow` (Redis `SET NX PX` gate, window = 0.8 x poll
  interval, event-driven updates never gated), so each session gets one copy per interval.
- *Channel/instance id (review S1/S2):* channel = `cc:ws:fanout:<environment>` (default first active profile); instance
  id always carries a random per-process suffix. `/topic/user/{id}/events` envelopes are delivered only to users with a
  local session, with the envelope tenant checked against the session principal. HMAC signing is a follow-up.
- *Ordering:* `brokerChannel` is synchronous; reordering happened on `clientOutboundChannel`, now
  `setPreservePublishOrder(true)` (per-session order end-to-end, cost to be measured in BE-184).
- *RabbitMQ relay:* unchanged. The `cc.queue.ws-relay-*` queues have fixed names, i.e. competing consumers: each
  event is consumed by one instance only, which publishes it through the broadcaster -> Redis -> all instances. No
  duplicates arise, and per-instance (anonymous) queues, which WOULD multiply deliveries, were deliberately not introduced.
- *Local delivery first:* the publishing instance delivers synchronously to its own broker (independent of Redis) and
  the Redis hand-off is asynchronous (one ordered publisher thread, bounded queue 4096), so a hung Redis never stalls
  RabbitMQ listeners, schedulers or request threads. After a failed publish the sender backs off
  (`websocket.fanout.publish-backoff-ms`, 2 s) and drops/counts instead of piling up; no replay after recovery (at-most-once,
  FE-152).
- *Metrics:* `ws.fanout.published{topic}`, `ws.fanout.received{topic}`, `ws.fanout.delivered{origin=local|remote}`,
  `ws.fanout.dropped{direction=publish|receive,reason}`, `ws.fanout.lag` (timer; clock skew between hosts shows up in
  it), gauge `ws.fanout.publish.queue.size`; `/actuator/health` component `webSocketFanout` (always UP, `listening=false` =
  local-only degraded mode). `local_fallback` from the requirements is `dropped{publish,redis_unavailable}`.
- *Not done / open:* the 5,000-session test (open question 3 of the owner is still unanswered; BE-184), verification of
  Redis `client-output-buffer-limit pubsub` in compose/DEPLOYMENT, and the unicast `/topic/user/{id}/events` is delivered to
  every instance (N x fan-in, as accepted in the Decision). The `/user` simple-broker prefix stays (PONG `@SendToUser`).

### 11.15 Risks and Mitigations (RT-09 through RT-14)

| ID | Risk | Probability | Impact | Mitigation |
|----|------|-------------|--------|------------|
| RT-09 | A plugin hangs indefinitely (infinite loop, blocked I/O) and exhausts the plugin executor pool, starving other plugins/tenants | Medium | Medium | Dedicated bounded `PluginInvocationExecutor` separate from request/async pools (§11.7); per-call timeout via `Future.get(timeout)`; circuit breaker opens after N consecutive timeouts per installation, isolating the blast radius to that one installation |
| RT-10 | Malicious plugin uses reflection/classloader manipulation to reach another tenant's data or platform internals despite the `ClassLoader`/SDK-facade boundary — the JDK provides no hard sandbox (`SecurityManager` deprecated for removal) | Low-Medium | Critical | Layered, not absolute, mitigation: narrow parent classloader exposing only `plugin-sdk` interfaces (§11.3); static bytecode scan rejecting reflection/`ProcessBuilder`/classloader-manipulation patterns at upload (§11.4); `PluginContext` never exposes a Spring bean, `EntityManager`, or repository — only immutable DTOs; manual review gate before activation (ADR-11) for any vendor not already vetted; explicitly tracked as the epic's largest residual risk — escalate to a process/container isolation model (ADR-09 migration path) if a tenant's compliance requirements demand a hard boundary |
| RT-11 | A plugin's iframe UI is compromised (vendor's own supply chain) and attempts to exfiltrate agent/customer data visible to it | Medium | High | Cross-origin iframe (not same-origin web component, ADR-12); `sandbox="allow-scripts allow-forms"` with no `allow-same-origin`; strict CSP on the plugin-asset response limiting `connect-src` to the manifest's declared egress hosts; `PluginUiSdk.getContext()` exposes only minimal IDs, never full customer/contact records; host validates `event.origin` on every postMessage |
| RT-12 | A slow/unavailable external CRM behind a `PRE_CONTACT_CONNECT` plugin delays call connection, degrading the core telephony experience | Medium | High | `PRE_CONTACT_CONNECT` is timeout-bounded (default 2s) and explicitly non-blocking on failure — call connect proceeds with or without plugin enrichment (§11.5); circuit breaker on the `HttpEgressClient` per `(tenant, plugin, host)` (§11.6) avoids repeated slow calls once a downstream is known-bad |
| RT-13 | Unsigned/unvetted plugin JAR from a compromised or careless vendor is installed by a tenant admin before a signing requirement exists (ADR-11) | Medium | High | Static scan + manifest permission allow-list as the Day-1 gate; `granted_permissions` requires explicit admin approval per installation (not auto-granted from the manifest); platform-level `REVOKED` kill switch (§11.11) for rapid global response; flagged as OQ-28-1 (§11.16) to formalize a signing requirement before onboarding un-vetted vendors |
| RT-14 | Plugin data written into `customer.custom_fields` (via `updateCustomerFields`, §11.6) from multiple plugins collides or is overwritten | Low | Medium | SDK enforces a namespaced JSONB path per plugin (`custom_fields.plugins.<pluginKey>`), never a flat merge — collisions between distinct plugins are structurally impossible; a single plugin overwriting its own prior data is treated as expected behavior, not a defect |

### 11.16 Open Questions

- **OQ-28-1:** should JAR signing be a hard requirement before allowing any tenant to install
  a plugin in production, or is the static-scan + manual-review gate (ADR-11) sufficient for
  the initial rollout's vetted-partner-only scope? Needs a decision from security/compliance
  before the first non-pilot tenant onboarding.
- **OQ-28-2:** is a shared, cross-tenant plugin marketplace/catalog UI in scope for a later
  epic, or does every tenant independently source and upload its own vendor's JAR
  indefinitely? Affects whether `PLUGIN`/`PLUGIN_VERSION` need a public-facing discovery API.
- **OQ-28-3:** what is the expected concurrency ceiling for `PluginInvocationExecutor` at
  target scale (50 tenants x N plugins x agent concurrency, §1.2/Appendix C performance
  budget) — needed to size the bounded thread pool and choose default timeout values with
  actual load-test data rather than estimates.

---

## 12. EPIC-36 — Agent Mobile App (Planned; v1 = Android)

**Status: planned; the W0 spike ran on one phone (Samsung Galaxy S24, Android 17) on 2026-12-22, the go/no-go gate MOB-003 was passed conditionally by the owner on 2026-12-23 (backend and database waves W1–W2 could start), and the second-phone test (ticket MOB-026) was completed on 2026-12-24 on a Xiaomi Redmi Note 14 Pro+ (HyperOS 3.0, Android 16, SDK 1.9.0 + ringer patch): the phone rings (ringtone loop, vibration, full-screen) in the foreground, in the background, on a locked screen, after the process is killed, under forced deep Doze and in the restricted HyperOS mode (cold start up to about 6 s), and does not ring only after "Force stop", as on the S24 (expected Android behaviour). The owner decided GO for W3, so the gate is fully passed and the app work (W3) may start. Residual risk (R36-01): other manufacturers, natural deep Doze over 30 minutes (only forced Doze was tested), force stop. Results: `EPIC-36-PLAN.md` section 19.7.** Production implementation is under way on the backend and database side: the preparatory tickets BE-363, BE-370, BE-371 (`feature/epic36-mobile-prep`) and the wave W1 tickets DB-125, DB-126, BE-350, BE-351, BE-352, BE-353 are done; the app (W3) has not started. Full plan, spike results (section 19), API gap, data model and risks: `EPIC-36-PLAN.md`.

A React Native (Expo development build) client for the AGENT role, **Android only in v1** (owner decision 2026-12-20; iOS is postponed, see
`EPIC-36-PLAN.md` §18: APNs/PushKit/CallKit, macOS builds, App Store), using the
existing REST API, `/ws-native` STOMP events and Twilio Voice (`@twilio/voice-react-native-sdk` 1.9.x, exact version pinned + native patch).

```mermaid
flowchart LR
    APP[Mobile app] -->|REST + STOMP, Bearer JWT| BE[Spring Boot]
    BE -->|agent leg client:identity, at assignment| TW[Twilio account of the tenant]
    TW -->|push| FCM[FCM]
    FCM --> APP
    APP <-->|WebRTC audio| TW
    TW -->|agent leg status callbacks| BE
```

| ADR | Decision (proposed unless noted) |
|-----|----------|
| ADR-16 | React Native + Expo config plugin + Twilio Voice RN SDK 1.9.x, exact version pinned (React Native and VoIP: owner decision; 2026-12-22 owner moved the SDK from 1.8.x to 1.9.x with the native patch) |
| ADR-17 | Ring-first for mobile agents: the backend creates the Twilio agent leg at assignment; its status callbacks drive contact and agent state. The web path (dial after `/answer`) is unchanged |
| ADR-18 | One active voice endpoint per agent (`WEB` or `MOBILE`); per-device Twilio identity; one address resolver; a device is valid only while its refresh-token family is alive (covers JWT key change, expiry and cleanup, which bypass `SessionCloseReason`) |
| ADR-19 | Mobile presence is based on device registration, not on a live WebSocket; mobile agents get voice contacts only; `BUSY`/`AFTER_CONTACT` are set server-side |
| ADR-20 | On `MOBILE` every outbound call is agent-initiated (preview offer for progressive campaigns, no auto-dialled callbacks) |
| ADR-21 | Push Credentials (FCM v1 in v1) are provisioned by the platform into each tenant's Twilio account |
| ADR-22 | Existing JWT/refresh flow; refresh token in Keychain/Keystore; session revocation revokes the device; a rejected refresh (401/403) ends the session, clears local state and the local Voice registration as far as possible without a valid JWT; `voice.unregister` works only with a fresh Voice token (an expired one reports success but leaves the push binding), so logout fetches a fresh token first and the app ignores invites when it has no session |
| ADR-23 | Lost mobile agent during a call (owner direction 2026-12-21): the backend detects it (STOMP heartbeat on `/ws-native`), removes the agent leg after N seconds and handles the customer instead of letting Twilio cut the customer off after ~65 s of silence; a `MOBILE` agent leg does not use `endConferenceOnExit=true`. **Decided 2026-12-22 (Q-16, Q-17 closed):** N = 30 s (configurable property, default 30 s; the app gives up by itself after ~25 s, outages up to 10 s are survived); the customer hears "Przepraszamy, połączenie z konsultantem zostało przerwane. Łączymy z kolejnym wolnym konsultantem." (per tenant if the announcement mechanism allows, otherwise default text, i18n-ready) and returns to the queue with priority (head of the queue; normal queue overflow handling if nobody is available, no separate callback path). Accepted side effect: because a `MOBILE` leg has no `endConferenceOnExit=true`, the backend ends the call explicitly (customer leg) when the mobile agent hangs up normally; `WEB` agents are unchanged |
| ADR-24 | Incoming-call ring: the Twilio Voice RN SDK (1.8.2, confirmed on 1.9.0; target 1.9.x) gives no usable ring on Android, so a native `patch-package` patch plays the device default ringtone with vibration (follows ringer mode, no Do Not Disturb bypass), skips the ring for `intent=outbound` invites (and auto-accepts them natively, regardless of screen/app state) and stops it on accept/reject/cancel; SDK version pinned, ring re-verified on every SDK upgrade |

**New data:** `agent_mobile_device` (RLS), `app_user.voice_endpoint`, the FCM push credential SID in
`tenant_twilio_config`, preview reservation columns on `campaign_contact`, `campaign_record_skip`,
`sms_message`, channel `SMS`. The backend stores no push tokens (the SDK registers them with Twilio).

**Push Credential provisioning (BE-351).** `PUT /api/tenants/{id}/push-credentials/fcm` (SUPER_ADMIN) creates or updates
the FCM v1 credential in the tenant's own Twilio account (complete `tenant_twilio_config`) or, without one, in the global
fallback account; `GET .../push-credentials` returns CONFIGURED / MISSING / ERROR / UNKNOWN (status unreadable, not a failed
provisioning) with a date and `signingKeyConfigured`. Parallel PUTs for one Twilio account are serialized by a Redis lock
(`push-credential:fcm:lock:{sha256(accountSid)}`; the loser gets 409 `PUSH_PROVISIONING_IN_PROGRESS`). The publisher's
service-account JSON comes only from `MOBILE_PUSH_FCM_SERVICE_ACCOUNT_KEY` (never stored, logged, audited or returned).
Update-in-place keeps the SID (found by stored SID, else by friendly name; never deleted). Changing the tenant's Twilio
ACCOUNT SID clears `push_credential_sid_fcm` and `push_credentials_provisioned_at` in the same transaction (rotating a
token or API key within the same account keeps them). `TwilioAccountResolver` decides the account for the whole credential
set from ONE source (tenant OR global, never field by field); the app path calls `PushCredentialService.requireFcmCredential`,
which returns the credential together with that account (the token must be signed with its API key): 409
`PUSH_NOT_CONFIGURED` when missing, 404 `TWILIO_APIKEY_MISSING` when the account has no API key (no fallback to another
account's key).

**Voice channel of the agent (BE-353).** `GET/PUT /api/agent/me/voice-endpoint` (AGENT only) read and switch
`app_user.voice_endpoint` (`WEB`/`MOBILE`). `MOBILE` needs a LIVE device (`MobileDeviceService.findActiveDevice`: live refresh
family, active agent, tenant flag) and is never granted from the column alone; `GET` reports the effective channel and
repairs a stale `MOBILE`. 409 `CALL_IN_PROGRESS` (an open PHONE contact, a DIALING dialer record or a callback being
placed - `OccupiedSlot.VOICE_LOAD_CONDITION_SQL`, probed under the per-agent assignment lock) and 409 `NO_ACTIVE_DEVICE`; 503
when the assignment lock stays busy. Lock order of the switch: advisory `amd:user:{tenant}:{user}` (same key as registration,
which takes the installation lock first) -> assignment lock -> FOR SHARE row lock of the live device -> `app_user` update. A
revocation by another transaction (hook, or another agent registering the same phone) waits for that row lock and then
switches the agent to `WEB` in a SECOND statement with a fresh snapshot, so a committed `MOBILE` never survives a finished
revocation and the shared-phone rewrite needs no lock on the other agent. Every change of the column (the switch and every
automatic switch to `WEB`: session-close hooks, lazy sweeps, tenant flag off, shared phone, unregister, retention) publishes
`VOICE_ENDPOINT_CHANGED` `{endpoint, changedAt, reason: USER_SELECTED|DEVICE_UNAVAILABLE}` to `/topic/user/{id}/events`
after commit (all sessions, all instances). A device that dies without any write (refresh family expired) leaves the column
stale until the next read: consumers must verify liveness.

**Security prerequisite: met.** MFA and a forced password change are enforced server-side since 2026-12-16
(BE-347, DB-124 `refresh_token.mfa_verified`, FE-200; BE-373 admin MFA reset, BE-375 encrypted TOTP seed): a token of an
unfinished login carries the `pending` claim and opens only the finishing step and logout (403 `MFA_REQUIRED` /
`PASSWORD_CHANGE_REQUIRED`; STOMP CONNECT: `AUTH_INCOMPLETE`). The login, MFA, password-change and refresh contract the
app uses is described in §6.2 above (enforcement) and `EPIC-36-PLAN.md` §2.1 (contract). MFA is optional per user (mandatory MFA for mobile
agents: open question Q-15).

**Session invalidation by JWT key change (BE-385):** on a changed signing-key fingerprint the backend revokes every
refresh token at startup (`jwt_signing_key_state`, V166). The app must treat a rejected refresh as the end of the session
(ADR-22) and the server must treat a device without a live refresh family as invalid (ADR-18). Staging and prod need their
own JWT key pair and secrets (`JWT_PRIVATE_KEY_LOCATION`/`JWT_PUBLIC_KEY_LOCATION`, `TELEPHONY_WEBHOOK_SECRET`, encryption
keys; `DEPLOYMENT.md` section 8), and a database role that can read `app_user` before the tenant context exists (BE-387, open).

**W0 spike findings that shape the design (details: `EPIC-36-PLAN.md` section 19):**
- Ring-first works on the S24 in every app state (foreground, background, locked, killed process, forced deep Doze): Twilio `ringing` 1.1-2.6 s after the leg is created. `ringing` means the phone received the invite; after a force stop there is no push and no `ringing` (rule: no `ringing` within ~5 s = phone unreachable, BE-400). Agent-leg callbacks: answered `completed` 200, no answer `no-answer` 487, rejected `busy` 600, cancelled `canceled` 487; an answered leg must be ended with `Status=completed` (`canceled` has no effect).
- Do Not Disturb silences everything on the phone while Twilio still reports `ringing`; owner decision 2026-12-22: DND is respected (no bypass permission), the app warns an "available" agent, and a no-answer sends the contact back to the queue and the agent to `BREAK` (ADR-17).
- Without the full-screen-intent permission (Android 14+) only a small button-less "incoming call" pill appears; the app checks `canUseFullScreenIntent()` and guides the agent to settings.
- The SDK activity is shown over the lock screen; only the call screen may be visible there (privacy, MOB-024).
- Outbound auto-accept (ADR-20 unchanged) works in JS in 4 ms but has gaps; it moves into the patched SDK together with the ring (MOB-022).
- `/ws-native` accepts the React Native `Origin` (the API's own origin); no code change, the API's origin must be in `WEBSOCKET_ALLOWED_ORIGINS` (BE-358).
