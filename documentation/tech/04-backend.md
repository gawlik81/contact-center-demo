# Backend – dokumentacja techniczna

> Dokument onboardingowy dla warstwy backendowej Contact Center SaaS (`backend/`).
> Stack: **Java 25 + Spring Boot 4.0.x**, **PostgreSQL 16** (Flyway, Row Level Security),
> **Redis** (sesje IVR, cache, rate limiting, blacklisty), **RabbitMQ** (eventy domenowe,
> async processing), **MinIO/S3** (nagrania rozmów), **Twilio Programmable Voice** (CPaaS),
> opcjonalna mikrousługa **Python/FastAPI** (`voicebot/`) do ASR+NLU.

Build: Maven (`mvn package -pl app -am`). Główny moduł: `backend/app`, kod produkcyjny w
`backend/app/src/main/java/com/contactcenter/`, migracje SQL w
`backend/src/main/resources/db/migration/` (146 plików, V001…V073+).

---

## 1. Struktura modułów

Pakiety główne pod `com.contactcenter`:

```
api/             – kontrolery REST + DTO (warstwa wejścia/wyjścia)
app/             – ContactCenterApplication (main class)
domain/          – logika biznesowa, podzielona na pakiety per domena (zob. 1.x)
infrastructure/  – konfiguracja Spring, AOP, integracje (S3, ETL, social adapters)
security/        – JWT, TenantContext, filtry, MFA
```

Każdy moduł domenowy w `api/<moduł>` zawiera kontroler(y) + pakiet `dto/`. Logika
biznesowa żyje w `com.contactcenter.domain.<domena>` – dedykowanym pakiecie per domena
(np. `domain.campaign`, `domain.routing`, `domain.voicebot`, `domain.etl`, ...). Encje JPA,
repozytoria i serwisy danej domeny znajdują się w jej pakiecie. Wyjątkiem są dwa wspólne
"jądra" współdzielone przez wszystkie domeny:

- `domain.repository` – zawiera tylko `TenantAwareRepository` (klasa bazowa repozytoriów, RLS).
- `domain.messaging` – wspólne klasy bazowe dla konsumentów RabbitMQ
  (`TenantAwareConsumer`, `DeadLetterConsumer`).

Aktualna lista pakietów domenowych: `agentbreak`, `agentgroup`, `audit`, `campaign`,
`contact`, `customer`, `disposition`, `email`, `etl`, `exception`, `gdpr`, `ivr`,
`messaging`, `phonenumber`, `queue`, `recording`, `reporting`, `repository`, `retention`, `routing`,
`social`, `telephony`, `tenant`, `user`, `voicebot`, `websocket`.

### 1.0 Konwencje pakietów domenowych i enkapsulacja

Każda domena w `com.contactcenter.domain.<nazwa>` stosuje następujący wzorzec enkapsulacji
(obowiązujący także dla nowych domen/refaktorów):

1. **Repozytoria** (`extends TenantAwareRepository`, `@Repository`) są **package-private**
   (brak modyfikatora `public`) – dostępne tylko wewnątrz własnej domeny.
2. **Serwisy** są dzielone na `public interface XxxService` (kontrakt dla innych domen i dla
   `api/`) oraz package-private `class XxxServiceImpl implements XxxService` (`@Service`) –
   implementacja jest szczegółem domeny.
3. **Dostęp cross-domain** odbywa się wyłącznie przez `public interface XxxService` domeny
   właścicielskiej – nigdy bezpośrednio przez repozytorium lub konkretną klasę implementacyjną
   innej domeny.
4. **Cykliczne zależności** między domenami (gdy `ServiceA` potrzebuje `ServiceB`, a `ServiceB`
   potrzebuje `ServiceA`) rozwiązywane są przez `@Autowired @Lazy` setter injection.
5. **Wyjątki od podziału interfejs+Impl** są dopuszczalne dla klas czysto wewnętrznych, bez
   cross-domain DI po nazwie konkretnej klasy – np. `@Scheduled` joby, `@RabbitListener`
   konsumenci, klienci HTTP/integracji. Przykłady: `AgentBreakActivator`,
   `RecordingRetentionJob`, `SupervisorMetricsService`, `AiSummaryClient`, `EmailEmlService`,
   `AuditLogConsumer`, `DeadLetterConsumer`.
6. **Encje JPA, DTO, wyjątki i enumy** mogą być `public` – są to typy danych współdzielone
   pomiędzy warstwami (`api/`, `domain/`), nie implementacje logiki.

Przykład (domena `agentgroup`):

```
domain/agentgroup/
├── AgentGroup.java              – encja JPA (public)
├── AgentGroupOverview.java      – DTO/projekcja (public)
├── AgentGroupRepository.java    – package-private, extends TenantAwareRepository
├── AgentGroupService.java        – public interface
└── AgentGroupServiceImpl.java   – package-private @Service implements AgentGroupService
```

---

### 1.1 admin

**Cel:** metryki administracyjne (przegląd wszystkich tenantów) oraz status pipeline'u ETL.

| Klasa | Rola |
|---|---|
| `AdminMetricsController` | `/api/admin/metrics` – agregaty po tenantach |
| `EtlStatusController` | `/api/admin/etl` – status i ręczne wywołanie synchronizacji DW |
| `AdminMetricsService` (`domain.tenant`, interfejs + `AdminMetricsServiceImpl`) | logika agregacji metryk |

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/admin/metrics` | ADMIN | zbiorcze metryki wszystkich tenantów |
| GET | `/api/admin/metrics/tenants/{id}` | ADMIN | szczegółowe metryki jednego tenanta |
| GET | `/api/admin/etl/status` | ADMIN | status ostatniej synchronizacji ETL → DW |
| POST | `/api/admin/etl/trigger` | ADMIN | ręczne wywołanie cyklu ETL |

Relacje: `AdminMetricsService` odpytuje repozytoria innych modułów (cross-tenant –
endpoint nie jest scope'owany do jednego tenanta, dlatego rola ADMIN).

---

### 1.2 agentbreak

**Cel:** zarządzanie przerwami agentów (lunch, szkolenie itd.) i kalendarzem agenta
(przerwy + zaplanowane oddzwonienia + kampanie).

| Klasa | Rola |
|---|---|
| `AgentBreakController` | CRUD przerw agenta |
| `AgentCalendarController` | zagregowany widok kalendarza |
| `AgentBreak` (entity) | tabela `agent_break` |
| `AgentBreakRepository` | `TenantAwareRepository`, package-private |
| `AgentBreakService` (interfejs + `AgentBreakServiceImpl`) | logika CRUD + walidacja kolizji czasowych |
| `AgentCalendarService` (interfejs + `AgentCalendarServiceImpl`) | agreguje breaks + `ScheduledCallback` + kampanie |
| `AgentBreakActivator` | `@Scheduled` – automatyczna aktywacja/kończenie przerw |
| `BreakStatus`, `BreakType` | enumy |

Wszystkie powyższe klasy znajdują się w `com.contactcenter.domain.agentbreak`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/agent/breaks` | AGENT | lista przerw bieżącego agenta |
| POST | `/api/agent/breaks` | AGENT | utworzenie przerwy |
| PUT | `/api/agent/breaks/{id}` | AGENT | edycja przerwy |
| DELETE | `/api/agent/breaks/{id}` | AGENT | usunięcie przerwy |
| GET | `/api/agent/calendar` | AGENT | widok kalendarza (breaks + callbacks + kampanie) |

**Scheduler:** `AgentBreakActivator` (`agent.breaks.activator.enabled`, interwał
`agent.breaks.activator.interval-ms`, domyślnie 30s) – ustawia status agenta na
`ON_BREAK`/`AVAILABLE` w zależności od czasu rozpoczęcia/zakończenia przerwy.

---

### 1.3 agentgroup

**Cel:** grupowanie agentów (do przypisań kolejek/kampanii i widoczności w raportach).

| Klasa | Rola |
|---|---|
| `AgentGroupController` | `/api/agent-groups` (SUPERVISOR/ADMIN) |
| `AgentGroup` (entity) | tabela `agent_group` |
| `AgentGroupRepository` | CRUD + zarządzanie członkami, package-private |
| `AgentGroupService` (interfejs + `AgentGroupServiceImpl`) | logika domenowa |

Pakiet: `com.contactcenter.domain.agentgroup`.

| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/agent-groups` | lista grup |
| POST | `/api/agent-groups` | utworzenie grupy |
| PUT | `/api/agent-groups/{groupId}` | edycja |
| DELETE | `/api/agent-groups/{groupId}` | usunięcie |
| GET | `/api/agent-groups/{groupId}/members` | lista członków |
| PUT | `/api/agent-groups/{groupId}/members` | zamiana całej listy członków (`ReplaceMembersRequest`) |

Relacje: grupy są referowane przez `Queue`/`Campaign` (przypisania – patrz moduły
`queue`, `campaign`) i wykorzystywane przez `RoutingEngine` (skill-based routing).

---

### 1.4 auditlog

**Cel:** dziennik audytu (CRUD na encjach wrażliwych: user, tenant, customer itd.).

| Klasa | Rola |
|---|---|
| `AuditLogController` | `/api/audit-logs` (ADMIN) – odczyt z paginacją |
| `AuditLog`, `AuditLogId`, `AuditLogEvent` | model encji + event RabbitMQ |
| `AuditLogRepository` | odczyt (tabela partycjonowana po czasie), package-private |
| `AuditLogService` (interfejs + `AuditLogServiceImpl`) | publikacja eventów do `cc.audit` |
| `AuditLogConsumer` | `@RabbitListener` na `cc.queue.audit-log` (extends `TenantAwareConsumer` z `domain.messaging`) – zapis do DB |
| `infrastructure/aspect/AuditAspect` + `@Audited` | AOP – przechwytuje metody serwisów oznaczone `@Audited` |

Pakiet: `com.contactcenter.domain.audit`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/audit-logs` | ADMIN | paginowana lista wpisów audytu z filtrami |

**Przepływ audytu:**
```
Serwis @Audited metoda
   → AuditAspect.around()
       → (opcjonalnie) EntityManager.find() – stary stan (old_value)
       → proceed() – wykonanie metody biznesowej
       → serializacja new_value (bez pól: password, mfaSecret, token, refreshToken...)
       → AuditLogService.publish(AuditLogEvent) → exchange cc.audit (routing key audit.#)
           → AuditLogConsumer (@RabbitListener QUEUE_AUDIT_LOG) → INSERT audit_log
```
Błędy audytu (serializacja/publikacja) są logowane, ale **nie przerywają** operacji
biznesowej.

---

### 1.5 auth

**Cel:** logowanie, refresh tokenów, MFA (TOTP), zmiana/reset hasła, rate limiting.

| Klasa | Rola |
|---|---|
| `AuthController` | `/api/auth/**` |
| `AuthService` (interfejs + `AuthServiceImpl`, pakiet `domain.user`) | logika logowania, refresh, MFA, blacklist |
| `JwtService` / `JwtParser` | wystawianie / parsowanie JWT RS256 (`security/`) |
| `MfaService` | TOTP (RFC 6238) (`security/`) |
| `LoginRateLimiter` | limit prób logowania (Redis, `security/`): 15 min: 5 prób per (IP, konto), 100 per konto (niezależnie od IP), 50 per IP; konto = kanoniczny tenantId + e-mail haszowany SHA-256; odrzucone próby konta nie zużywają sufitu IP; sukces czyści licznik (IP, konto) i odejmuje 1 od licznika IP; adres klienta z `X-Forwarded-For` tylko od zaufanego proxy (`SERVER_TRUSTED_PROXIES`); `auth.login-rate-limit.*` |
| `TenantLookupRateLimiter` | limit żądań publicznego `POST /api/public/tenants-by-email` (BE-414, `security/`): 15 min, 200 per IP klienta i 10 per znormalizowany e-mail (klucz Redis = SHA-256 e-maila, nigdy adres); liczone jest KAŻDE żądanie przed wyszukaniem konta, więc 429 (ProblemDetail + `Retry-After`) zależy tylko od ruchu, nie od istnienia konta; odmowa licznika IP nie nabija licznika e-maila; adres z `getRemoteAddr()` jak w limicie logowania (`SERVER_TRUSTED_PROXIES`); adres IPv6 liczony po prefiksie /64; Redis niedostępny = błąd (fail-closed, świadomie jak w logowaniu); `null` ze skryptu przepuszcza i liczy metrykę `security.tenant-lookup.script-null`; znany kompromis: znając e-mail można 10 żądaniami zablokować jego wyszukiwanie na jedno okno (logowanie hasłem nie jest blokowane); `auth.tenant-lookup-rate-limit.*` (`TENANT_LOOKUP_MAX_REQUESTS_PER_IP`, `..._PER_EMAIL`, `TENANT_LOOKUP_RATE_WINDOW_SECONDS`). Druga warstwa: nginx, strefa `tenant_lookup_limit` (5 r/s, burst 10, `limit_req_status 429` tylko w tej lokacji) na `location = /api/public/tenants-by-email` |
| `TokenBlacklistService` | blacklista access tokenów po logout (Redis) (`security/`) |
| `RefreshToken` (entity), `RefreshTokenRepository` | tabela `refresh_token`, pakiet `domain.user`, repozytorium package-private |

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/auth/login` | publiczny | logowanie (email+hasło → access+refresh token) |
| POST | `/api/auth/refresh` | publiczny | odnowienie access tokenu z refresh tokenu |
| POST | `/api/auth/logout` | auth | unieważnienie pojedynczego refresh tokenu + blacklista access tokenu |
| POST | `/api/auth/logout-all` | auth | unieważnienie wszystkich sesji użytkownika |
| GET | `/api/auth/mfa/setup` | auth | generuje TOTP secret + QR code (`qrCodeUri` = data URI PNG, gotowy do `<img src>`); 409 gdy MFA już aktywne |
| POST | `/api/auth/mfa/verify` | auth | weryfikacja kodu TOTP, aktywacja MFA |
| POST | `/api/auth/change-password` | auth | zmiana własnego hasła |
| POST | `/api/auth/force-reset/{userId}` | SUPER_ADMIN/ADMIN | wymuszenie resetu hasła innego użytkownika |
| POST | `/api/auth/mfa/reset/{userId}` | SUPER_ADMIN/ADMIN | reset MFA użytkownika (BE-373), 204; patrz sekcja 2.3 |

Szczegóły JWT i MFA – patrz sekcja 2 (Security).

---

### 1.6 campaign

**Cel:** kampanie outbound (predictive/progressive dialer), import kontaktów CSV,
przypisania agentów/grup, historia połączeń per rekord kampanii.

| Klasa | Rola |
|---|---|
| `CampaignController` | CRUD + lifecycle (start/pause/stop/draft) |
| `CampaignAssignmentController` | przypisania agentów/grup do kampanii |
| `CampaignContactHistoryController` | historia prób połączeń per rekord |
| `CampaignImportController` | async import CSV |
| `Campaign` (entity) | tabela `campaign` |
| `CampaignRepository`, `CampaignAssignmentRepository`, `CampaignContactRepository` | package-private |
| `CampaignService` (interfejs + `CampaignServiceImpl`) | CRUD, walidacja stanów (`DRAFT/RUNNING/PAUSED/STOPPED`) |
| `CampaignAssignmentService` (interfejs + `CampaignAssignmentServiceImpl`) | logika przypisań |
| `CampaignImportService` (interfejs + `CampaignImportServiceImpl`) | async import (Redis job status, `ImportJobStatus`) |
| `CampaignWindowActivator` | `@Scheduled` – aktywacja kampanii wg okna czasowego |
| `ProgressiveDialerService` (interfejs + `ProgressiveDialerServiceImpl`) | silnik wybierania numerów (patrz sekcja 5) |

Pakiet: `com.contactcenter.domain.campaign`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/campaigns` | ADMIN/SUPERVISOR | utworzenie kampanii |
| GET | `/api/campaigns/check-name` | ADMIN/SUPERVISOR | sprawdzenie unikalności nazwy |
| GET | `/api/campaigns` | ADMIN/SUPERVISOR | lista (paginacja, filtry) |
| GET | `/api/campaigns/{id}` | ADMIN/SUPERVISOR | szczegóły |
| PATCH | `/api/campaigns/{id}` | ADMIN/SUPERVISOR | edycja |
| POST | `/api/campaigns/{id}/start` \| `/pause` \| `/stop` \| `/draft` | ADMIN/SUPERVISOR | zmiana stanu kampanii |
| POST | `/api/campaigns/{id}/import` (multipart) | ADMIN/SUPERVISOR | import CSV kontaktów (async) |
| GET | `/api/campaigns/{id}/import-status/{jobId}` | ADMIN/SUPERVISOR | status importu (Redis) |
| GET | `/api/campaigns/{id}/contacts` | ADMIN/SUPERVISOR | lista rekordów kampanii |
| GET | `/api/campaigns/{campaignId}/assignment` | SUPERVISOR/ADMIN | przypisani agenci/grupy |
| PUT | `/api/campaigns/{campaignId}/assignment` | SUPERVISOR/ADMIN | zamiana przypisań |
| GET | `/api/campaigns/{campaignId}/contacts/{recordId}/attempts` | SUPERVISOR/ADMIN | historia prób połączeń rekordu |

**Import CSV (BE-023):** `CampaignImportService` → batch insert przez `JdbcTemplate`,
status zapisywany w Redis (`QUEUED/PROCESSING/COMPLETED/FAILED_PARTIAL`), unikalny
indeks z V027 zapobiega duplikatom.

---

### 1.7 contact

**Cel:** centralna historia kontaktów (calls, email, social, callbacks) – tabela
partycjonowana `contact`. To "rdzeń" CRM-owy, do którego odwołuje się większość modułów.

| Klasa | Rola |
|---|---|
| `ContactController` | główny kontroler – CRUD, dyspozycje, AI summary, recordingi |
| `Contact`, `ContactId`, `ContactEvent`, `ContactAiSummary` | encje |
| `ContactRepository` (rozszerzony przez wiele BE-xxx) | `TenantAwareRepository`, INSERT/UPDATE z `CAST(:x AS VARCHAR)` (po V025 – patrz uwagi) |
| `ContactEventRepository`, `ContactAiSummaryRepository`, `ContactTranscriptionRepository` | |
| `ContactService` (interfejs + `ContactServiceImpl`) | logika domenowa: tworzenie, dyspozycje, akceptacja/abandon, transfery |
| `ContactEventService` (interfejs + `ContactEventServiceImpl`) | log zdarzeń (timeline) kontaktu |
| `AiSummaryService` (interfejs + `AiSummaryServiceImpl`) / `AiSummaryClient` | generowanie podsumowań AI |

Pakiet: `com.contactcenter.domain.contact`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/contacts` | ADMIN/SUPERVISOR/AGENT | lista z filtrami (`ContactFilterParams`: queueId, campaignId, remoteAddress, durationMin/Max...) |
| GET | `/api/contacts/{id}` | ADMIN/SUPERVISOR/AGENT | szczegóły |
| POST | `/api/contacts` | ADMIN/SUPERVISOR/AGENT | utworzenie kontaktu (ręczne / spoza telefonii) |
| PATCH | `/api/contacts/{id}` | ADMIN/SUPERVISOR/AGENT | edycja |
| PATCH | `/api/contacts/{id}/disposition` | ADMIN/SUPERVISOR/AGENT | ustawienie dyspozycji (kod zakończenia) |
| GET | `/api/contacts/customer/{customerId}` | ADMIN/SUPERVISOR/AGENT | historia kontaktów klienta |
| GET | `/api/contacts/{id}/recording` | ADMIN/SUPERVISOR/AGENT | URL nagrania (presigned S3) |
| GET | `/api/contacts/{id}/events` | ADMIN/SUPERVISOR/AGENT | timeline zdarzeń |
| GET | `/api/contacts/{id}/email-preview` | ADMIN/SUPERVISOR/AGENT | podgląd treści email |
| POST | `/api/contacts/{contactId}/callback` | ADMIN/SUPERVISOR/AGENT | zaplanowanie oddzwonienia (inbound callback, BE-040) |
| GET | `/api/contacts/{id}/related` | ADMIN/SUPERVISOR/AGENT | powiązane zasoby (np. wątek email/social) |
| POST | `/api/contacts/{id}/accept` | AGENT/SUPERVISOR/ADMIN | przyjęcie przydzielonego kontaktu (status ASSIGNED → ACTIVE) |
| POST | `/api/contacts/{id}/abandon` | AGENT/SUPERVISOR/ADMIN | odrzucenie przydziału |
| GET | `/api/contacts/{contactId}/available-dispositions` | AGENT/SUPERVISOR/ADMIN | dostępne kody dyspozycji (z `DispositionSet`) |
| POST | `/api/contacts/{contactId}/ai-summary` | ADMIN/SUPERVISOR/AGENT | generowanie podsumowania AI (wymaga `TenantAiConfig`) |

**Uwagi historyczne (ważne dla migracji/zapytań):**
- Tabela `contact` jest **partycjonowana** (JPA: `@IdClass` + native INSERT przez
  `@Modifying @Query(nativeQuery=true)`).
- `contact.channel/direction/status` były ENUM (V007), skonwertowane na
  VARCHAR+CHECK w V025 → repozytorium musi rzucać `CAST(:x AS VARCHAR)`, **nie**
  `CAST(:x AS contact_status)` (typ już nie istnieje).
- Brak `is_deleted` – aktywne statusy to `QUEUED/ACTIVE/ON_HOLD/ASSIGNED`.
- `customer.phone` to JSONB array – zapytania przez `phone @> to_jsonb(...)`.

---

### 1.8 customer

**Cel:** baza klientów (CRM), fuzzy search, import CSV, RODO (eksport/anonimizacja).

| Klasa | Rola |
|---|---|
| `CustomerController` | CRUD + lookup |
| `CustomerImportController` | async import CSV |
| `GdprController` | eksport danych / anonimizacja |
| `Customer` (entity) | tabela `customer`, `phone`/`email` jako JSONB array |
| `CustomerRepository` | fuzzy search (pg_trgm), wyszukiwanie po telefonie (JSONB) |
| `CustomerService` (interfejs + `CustomerServiceImpl`) | CRUD + walidacja |
| `CustomerImportService` (interfejs + `CustomerImportServiceImpl`) | async import (`DeduplicationMode`: SKIP/OVERWRITE) |
| `GdprService` (interfejs + `GdprServiceImpl`, pakiet `domain.gdpr`) | eksport/anonimizacja |
| `CliLookupService` (interfejs + `CliLookupServiceImpl`) | rozpoznawanie numeru dzwoniącego (CLI) → klient |

Pakiet: `com.contactcenter.domain.customer` (oraz `domain.gdpr` dla `GdprService`).

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/customers` | ADMIN/SUPERVISOR | utworzenie |
| GET | `/api/customers` | ADMIN/SUPERVISOR/AGENT | lista + fuzzy search |
| GET | `/api/customers/lookup` | ADMIN/SUPERVISOR/AGENT | wyszukanie po numerze telefonu |
| GET | `/api/customers/lookup/email` | ADMIN/SUPERVISOR/AGENT | wyszukanie po email |
| GET | `/api/customers/{id}` | ADMIN/SUPERVISOR | szczegóły |
| PATCH | `/api/customers/{id}` | ADMIN/SUPERVISOR | edycja |
| DELETE | `/api/customers/{id}` | ADMIN/SUPERVISOR | usunięcie |
| POST | `/api/customers/import` (multipart) | ADMIN/SUPERVISOR | import CSV |
| GET | `/api/customers/import/{jobId}` | ADMIN/SUPERVISOR | status importu |
| GET | `/api/customers/import/{jobId}/errors` | ADMIN/SUPERVISOR | szczegóły błędów importu |
| POST | `/api/customers/{id}/gdpr/export` | ADMIN/SUPERVISOR | eksport danych osobowych |
| POST | `/api/customers/{id}/gdpr/anonymize` | ADMIN/SUPERVISOR | anonimizacja (RODO) |

**Integracja:** przy nieznanym numerze przychodzącym (`call.unknown_caller`,
kolejka `cc.queue.unknown-caller`) automatycznie tworzony jest profil klienta (BE-025).

---

### 1.9 dialer

**Cel:** Progressive Dialer (automatyczne wybieranie numerów kampanii) + zaplanowane
oddzwonienia (scheduled callbacks) + ręczne połączenia agenta.

| Klasa | Rola |
|---|---|
| `DialerController` | status dialera, CRUD callbacków, manual dial |
| `ManualCallbackController` | ręczne planowanie oddzwonienia przez agenta |
| `ScheduledCallback` (entity) | tabela `scheduled_callback` |
| `ScheduledCallbackRepository` | package-private |
| `ScheduledCallbackService` (interfejs + `ScheduledCallbackServiceImpl`) | CRUD/reschedule callbacków |
| `ProgressiveDialerService` (interfejs + `ProgressiveDialerServiceImpl`) | `@RabbitListener agent.status.changed` – wybiera numer gdy agent staje się AVAILABLE |
| `DialerCallbackHandler` (interfejs + `DialerCallbackHandlerImpl`) | `@RabbitListener call.hangup` (dedykowana kolejka `cc.queue.dialer-hangup`) |
| `ScheduledCallbackExecutor` | `@Scheduled` – wykonuje zaplanowane oddzwonienia |

Wszystkie powyższe klasy znajdują się w `com.contactcenter.domain.campaign` (moduł `dialer`
w `api/` korzysta z serwisów domeny `campaign`).

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/dialer/status` | ADMIN/SUPERVISOR | status dialera (liczba aktywnych połączeń, kampanie) |
| GET | `/api/dialer/callbacks` | ADMIN/SUPERVISOR/AGENT | lista zaplanowanych oddzwonień |
| POST | `/api/dialer/callbacks` | ADMIN/SUPERVISOR/AGENT | utworzenie callbacku |
| PUT \| PATCH | `/api/dialer/callbacks/{callbackId}` | ADMIN/SUPERVISOR/AGENT | edycja / reschedule |
| DELETE | `/api/dialer/callbacks/{callbackId}` | ADMIN/SUPERVISOR/AGENT | usunięcie |
| GET | `/api/dialer/manual/records` | AGENT | rekordy kampanii do ręcznego wybrania |
| POST | `/api/dialer/manual/call` | AGENT | inicjacja ręcznego połączenia z rekordu kampanii |
| POST | `/api/callbacks/manual` | AGENT/SUPERVISOR | ręczne planowanie oddzwonienia (BE-048, `sourceType=AGENT_MANUAL`) |

**Mechanizm Progressive Dialer (BE-024):**
```
agent.status.changed (AVAILABLE) ──▶ ProgressiveDialerService
                                          │ Redis SET NX (guard – jeden agent = jedno wybieranie)
                                          ▼
                              SELECT campaign_contact FOR UPDATE SKIP LOCKED
                                          │
                                          ▼
                          TelephonyAdapter.initiateCall(...)
```
`ScheduledCallbackExecutor` (`@Scheduled fixedDelay`, `dialer.callback-executor.interval-ms`)
atomowo oznacza callback jako `IN_PROGRESS` (`updateStatusIfPending`) przed
zainicjowaniem połączenia – chroni przed podwójnym przetworzeniem.

---

### 1.10 disposition

**Cel:** kody dyspozycji (np. "Sprzedano", "Nie zainteresowany") oraz zestawy
dyspozycji przypisywane do kampanii/kolejek.

| Klasa | Rola |
|---|---|
| `CustomDispositionController` | `/api/dispositions/**` – dyspozycje per kampania/kolejka |
| `DispositionSetController` | `/api/disposition-sets` – zestawy + ich elementy |
| `CustomDisposition`, `DispositionSet`, `DispositionSetItem` | encje |
| `CustomDispositionRepository`, `DispositionSetRepository`, `DispositionSetItemRepository` | package-private |
| `CustomDispositionService` (interfejs + `CustomDispositionServiceImpl`), `DispositionSetService` (interfejs + `DispositionSetServiceImpl`) | logika domenowa |

Pakiet: `com.contactcenter.domain.disposition`.

| Metoda | Ścieżka | Opis |
|---|---|---|
| GET/POST | `/api/dispositions/campaigns/{campaignId}` | dyspozycje kampanii |
| PUT/DELETE | `/api/dispositions/campaigns/{campaignId}/{id}` | edycja/usunięcie |
| GET/POST | `/api/dispositions/queues/{queueId}` | dyspozycje kolejki |
| PUT/DELETE | `/api/dispositions/queues/{queueId}/{id}` | edycja/usunięcie |
| GET/POST | `/api/disposition-sets` | zestawy dyspozycji |
| GET/PUT/DELETE | `/api/disposition-sets/{setId}` | szczegóły/edycja/usunięcie zestawu |
| GET/POST | `/api/disposition-sets/{setId}/items` | elementy zestawu |
| PUT/DELETE | `/api/disposition-sets/{setId}/items/{itemId}` | edycja/usunięcie elementu |
| POST | `/api/disposition-sets/{setId}/apply-to-campaign/{campaignId}` | przypisanie zestawu do kampanii |
| POST | `/api/disposition-sets/{setId}/apply-to-queue/{queueId}` | przypisanie zestawu do kolejki |

Relacje: `ContactController.GET /{contactId}/available-dispositions` odczytuje
zestaw dyspozycji przypisany do kolejki/kampanii kontaktu.

---

### 1.11 email

**Cel:** kanał e-mail – IMAP polling (odbieranie), SMTP (wysyłka), szablony
(Mustache), routing wiadomości do kolejek/kontaktów.

| Klasa | Rola |
|---|---|
| `EmailController` | wiadomości, wątki, konfiguracja IMAP/SMTP |
| `EmailTemplateController` | CRUD szablonów + podgląd renderowania |
| `EmailMessage`, `EmailTemplate`, `EmailRoutingRule` | encje |
| `EmailMessageRepository`, `EmailTemplateRepository`, `EmailRoutingRuleRepository` | package-private |
| `EmailMessageService` (interfejs + `EmailMessageServiceImpl`) | CRUD/odczyt wiadomości i wątków |
| `EmailAccountConfig`, `EmailEncryptionService` (interfejs + `EmailEncryptionServiceImpl`) | konfiguracja kont (AES-256-GCM dla haseł) |
| `EmailPollingService` (interfejs + `EmailPollingServiceImpl`) | `@Scheduled` – polling IMAP (`email.poll-delay-ms`, domyślnie 60s) |
| `EmailSendService` (interfejs + `EmailSendServiceImpl`) | wysyłka SMTP |
| `EmailRoutingService` | przypisanie wiadomości do kolejki/kontaktu wg reguł (wewnętrzny helper, package-private) |
| `EmailContactCreator` | tworzenie rekordu `contact` dla nowej wiadomości (wewnętrzny helper, package-private) |
| `EmailTemplateService` (interfejs + `EmailTemplateServiceImpl`), `MustacheTemplateEngine`, `TemplateVariableResolver` (interfejs + `TemplateVariableResolverImpl`), `PredefinedTemplateVariable` | renderowanie szablonów |
| `EmailEventPublisher` | publikacja eventów `email.#` do `cc.events` (wewnętrzny helper, package-private) |
| `EmailEmlService` | eksport/import `.eml` (wewnętrzny helper, package-private) |

Pakiet: `com.contactcenter.domain.email`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/email/messages` | auth | lista wiadomości |
| GET | `/api/email/messages/{id}` | auth | szczegóły wiadomości |
| GET | `/api/email/contacts/{contactId}/message` | auth | wiadomość powiązana z kontaktem |
| GET | `/api/email/threads/{messageIdHeader}` | auth | wątek wiadomości |
| POST | `/api/email/messages/{id}/reply` | auth | odpowiedź na wiadomość |
| POST | `/api/email/messages/outbound` | AGENT/SUPERVISOR/ADMIN | nowa wiadomość wychodząca; opcjonalny nagłówek `Idempotency-Key` (BE-391, patrz `07-data-flows.md`) |
| GET | `/api/email/config` | SUPERVISOR/ADMIN | konfiguracja IMAP/SMTP tenanta |
| PUT | `/api/email/config` | SUPERVISOR/ADMIN | zapis konfiguracji |
| POST | `/api/email/config/test` | SUPERVISOR/ADMIN | test połączenia |
| GET | `/api/email-templates/available-variables` | auth | lista zmiennych `${...}` dostępnych w szablonach |
| GET | `/api/email-templates` | auth | lista szablonów |
| GET | `/api/email-templates/{id}` | auth | szczegóły |
| POST | `/api/email-templates` | ADMIN/SUPERVISOR | utworzenie |
| PATCH | `/api/email-templates/{id}` | ADMIN/SUPERVISOR | edycja |
| DELETE | `/api/email-templates/{id}` | ADMIN/SUPERVISOR | usunięcie |
| POST | `/api/email-templates/{id}/preview` | auth | podgląd renderowania (rzuca `TemplateRenderException` przy brakujących zmiennych → HTTP 422) |

**Async eventy:** `EXCHANGE_EVENTS` routing key `email.#` → `QUEUE_EMAIL_EVENTS`
(received, queued, sent, assigned).

---

### 1.12 ivr

**Cel:** silnik IVR (drzewa decyzyjne, DTMF, integracja z voicebotem).

| Klasa | Rola |
|---|---|
| `IvrController` | CRUD drzew IVR + lifecycle + endpoint DTMF |
| `IvrTree`, `IvrAudio`, `IvrDefinition`, `IvrNode`, `IvrNodePosition`, `IvrOption`, `IvrNodeType` | model drzewa (JSONB) |
| `IvrTreeRepository`, `IvrAudioRepository` | package-private |
| `IvrEngineService` (interfejs + `IvrEngineServiceImpl`) | silnik – interpretacja drzewa, sesje Redis, TTS cache |
| `IvrService` (interfejs + `IvrServiceImpl`) | CRUD + walidacja drzew |
| `IvrCallListener` | `@RabbitListener` na `cc.queue.ivr-handler` (routing key `call.incoming`) |
| `IvrSessionData` | stan sesji w Redis (`ivr:session:{callId}`) |
| `IvrPendingStateStore` (interfejs) + `RedisIvrPendingStateStore` | stan krótkotrwały między webhookami Twilio tej samej rozmowy (BE-177), patrz niżej |

Pakiet: `com.contactcenter.domain.ivr`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/ivr` | SUPERVISOR/ADMIN | lista drzew IVR |
| POST | `/api/ivr` | SUPERVISOR/ADMIN | utworzenie drzewa |
| GET | `/api/ivr/{ivrId}` | SUPERVISOR/ADMIN | szczegóły (definicja JSONB z pozycjami węzłów) |
| PATCH | `/api/ivr/{ivrId}` | SUPERVISOR/ADMIN | edycja |
| DELETE | `/api/ivr/{ivrId}` | SUPERVISOR/ADMIN | usunięcie |
| POST | `/api/ivr/{ivrId}/activate` \| `/deactivate` | SUPERVISOR/ADMIN | lifecycle |
| POST | `/api/ivr/dtmf` | SUPERVISOR/ADMIN | (legacy/test) symulacja wejścia DTMF |

**Przepływ połączenia przychodzącego z IVR:**
```
Twilio webhook (call.incoming) → cc.events (routing key call.incoming)
   → QUEUE_IVR_HANDLER → IvrCallListener
       → IvrEngineService: ładuje aktywne IvrTree tenanta
           → tworzy sesję Redis ivr:session:{callId}
           → renderuje pierwszy węzeł (TTS – cache ivr:tts:{hash})
           → fallback do kolejki (RoutingEngine) gdy brak drzewa / błąd / VOICEBOT niedostępny
```
Typ węzła `VOICEBOT` (`IvrNodeType.VOICEBOT`) wywołuje `VoicebotClient` (sekcja 5).
Timeout DTMF realizowany przez `TaskScheduler` z `AsyncConfig`.

**Stan oczekujący między webhookami (BE-177).** Kolejny webhook Twilio (action URL) tej samej rozmowy może trafić na
INNĄ instancję backendu, dlatego kontekst przekazywany między krokami nie jest trzymany w pamięci JVM, tylko w Redis
(`IvrPendingStateStore`; w `IvrEngineServiceImpl` nie ma już `ConcurrentHashMap` ze stanem rozmowy):

| Klucz | Zawartość (JSON) | Zapis → odczyt |
|---|---|---|
| `ivr:pending:conference:{tenantId}:{callSid}` | `tenantId`, `contactId`, `queueId`, `prompt` | `QUEUE_TRANSFER` (oraz fallback do domyślnej kolejki w trybie TwiML) → webhook DTMF / nagranie VOICEBOT (kieruje klienta do konferencji) |
| `ivr:pending:hangup:{tenantId}:{callSid}` | `tenantId`, `prompt` | `HANGUP` w trybie TwiML → następny webhook (zapowiedź + `<Hangup/>`) |
| `ivr:pending:audio:{tenantId}:{callSid}` | `tenantId`, `prompt` | `PLAY_AUDIO` w trybie TwiML → TwiML następnego węzła (zapowiedź doklejana na początku) |

- **Odczyt jednorazowy:** `GETDEL` (atomowo pobierz + usuń); drugi odczyt (retry webhooka Twilio, wyścig duplikatów)
  zwraca pusty wynik i idzie ścieżką "brak stanu". Konferencja to jeden klucz, więc nie ma stanu częściowego.
- **TTL:** `ivr.pending-state.ttl` (ISO-8601 lub `2m`; domyślnie 2 min, jedyne źródło wartości domyślnej to
  `RedisIvrPendingStateStore.DEFAULT_TTL`; musi być > 0). Stan jest zużywany po sekundach (action URL Twilio);
  krótki TTL minimalizuje czas, przez jaki dane leżą jawnie w Redis, i chroni przed wyciekiem kluczy porzuconej rozmowy.
- **Izolacja tenantów:** `tenantId` jest w KLUCZU (webhook z cudzym `tenantId` z query URL-a nie trafia w klucz i nie
  niszczy stanu prawdziwej rozmowy) i dodatkowo w wartości; brak tenanta po którejkolwiek stronie albo niezgodna wartość
  = pusty wynik (fail-closed, licznik `tenant_mismatch`).
- **Dane:** UUID-y oraz tekst zapowiedzi PO podstawieniu zmiennych sesji, czyli może zawierać wartości zebrane przez
  `COLLECT_DTMF` (np. numer klienta), jeśli drzewo osadza je w zapowiedzi. Traktować jak dane osobowe (jawny JSON,
  bez szyfrowania) - stąd krótki TTL. Alternatywa na później: trzymać `nodeId` + zmienne sesji zamiast gotowego tekstu.
- **Awaria Redis (wybór świadomy):** odczyt = *fail-open* (log `ERROR`, licznik `cc.ivr.pending.store.errors{op,type}`,
  pusty wynik = dotychczasowa ścieżka "brak stanu", bez wyjątku); zapis konferencji = *fail-closed* — silnik zapisuje stan
  PRZED publikacją kontaktu do kolejki, więc błąd uruchamia istniejący fallback do domyślnej kolejki i kontakt nie jest
  publikowany dwa razy. Przy martwym Redis kontakt TRAFIA do agenta (fallback publikuje go do kolejki domyślnej), ale klient NIE trafia do
  konferencji: fallback też nie ma gdzie zapisać stanu, więc klient dostaje TwiML zakończenia z `<Pause>` — to ograniczenie awarii Redis, nie zabezpieczenie kontaktu; zapis
  zapowiedzi (hangup/audio) = *fail-open* (zapowiedź pominięta). Sesja IVR (`ivr:session:*`) leży w tym samym Redis,
  więc jego awaria i tak zatrzymuje IVR.
- **Błąd PO zapisie stanu:** gdy `closeIvr`/`openQueue`/RabbitMQ rzuci po udanym zapisie, `catch` usuwa klucz
  (`discardConference`) przed fallbackiem (pomijane, gdy sam zapis się nie udał - nic nie zapisano); fallback w trybie TwiML zapisuje własny stan z kolejką domyślną (best-effort),
  więc klient trafia do konferencji kontaktu w kolejce, do której faktycznie został przekazany. Błąd usunięcia sesji po
  udanej publikacji nie uruchamia fallbacku (brak drugiego `contact.queued`).
- **Pozostałe stany w pamięci JVM (inwentarz BE-177):** (1) `TaskScheduler.schedule` dla timeoutu DTMF w
  `IvrEngineServiceImpl` (tylko tryb nie-TwiML; timer ginie przy restarcie/innej instancji - ścieżka produkcyjna Twilio
  używa `<Gather timeout>`, więc ryzyko niskie), (2) `MockTelephonyAdapter` (`sessions`, `contactIdToCallId` - wyłącznie
  `telephony.provider=mock`, dev/test), (3) `TwilioTelephonyAdapter.clientCache` (Caffeine, unieważnianie między
  instancjami zrealizowane w BE-179). `static` w `domain/ivr`/`domain/telephony` nie trzyma stanu rozmowy.

---

### 1.13 phonenumber

**Cel:** zarządzanie numerami telefonów tenanta (E.164) oraz reguły routingu
numerów (np. godziny pracy → kolejka/IVR).

| Klasa | Rola |
|---|---|
| `PhoneNumberController` | CRUD numerów |
| `PhoneRoutingRuleController` | CRUD reguł routingu per numer |
| `PhoneNumber`, `PhoneRoutingRule` (entity) | |
| `PhoneNumberRepository`, `PhoneRoutingRuleRepository` | package-private |
| `PhoneNumberService` (interfejs + `PhoneNumberServiceImpl`), `PhoneRoutingRuleService` (interfejs + `PhoneRoutingRuleServiceImpl`) | walidacja kolizji harmonogramów |

Pakiet: `com.contactcenter.domain.phonenumber`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/phone-numbers` | ADMIN/SUPERVISOR | rejestracja numeru |
| GET | `/api/phone-numbers` | ADMIN/SUPERVISOR | lista |
| GET | `/api/phone-numbers/{id}` | ADMIN/SUPERVISOR | szczegóły |
| PATCH | `/api/phone-numbers/{id}` | ADMIN/SUPERVISOR | edycja |
| DELETE | `/api/phone-numbers/{id}` | ADMIN/SUPERVISOR | usunięcie (blokowane gdy aktywne reguły routingu) |
| POST | `/api/phone-numbers/{numberId}/routing-rules` | ADMIN/SUPERVISOR | nowa reguła |
| GET | `/api/phone-numbers/{numberId}/routing-rules` | ADMIN/SUPERVISOR | lista reguł |
| PATCH | `/api/phone-numbers/{numberId}/routing-rules/{ruleId}` | ADMIN/SUPERVISOR | edycja |
| DELETE | `/api/phone-numbers/{numberId}/routing-rules/{ruleId}` | ADMIN/SUPERVISOR | usunięcie |

**Kolizje reguł:** wykrywane dwuwarstwowo – aplikacyjnie (`RoutingRuleConflictException`
→ HTTP 409 z listą `collidingRuleIds`) oraz przez trigger PostgreSQL
`trg_routing_rule_collision` (last-resort, `DataIntegrityViolationException` z
komunikatem `routing_rule_collision`).

---

### 1.14 public_

**Cel:** endpointy bez JWT – ekran logowania (lista tenantów).

| Klasa | Rola |
|---|---|
| `PublicController` | `/api/public/**` |

| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/public/tenants` | lista aktywnych tenantów (do wyboru na ekranie logowania) |
| POST | `/api/public/tenants-by-email` | tenanty powiązane z danym adresem email; każda organizacja niesie `mobileAppEnabled` (BE-407, ustawienie tenanta; ten sam zestaw organizacji co wcześniej, GET `/tenants` bez flagi) |

---

### 1.15 queue

**Cel:** kolejki obsługi (skill-based routing), przypisania agentów/grup, statystyki
oczekiwania (EWT).

| Klasa | Rola |
|---|---|
| `QueueController` | CRUD kolejek, strategie routingu, statystyki |
| `QueueAssignmentController` | przypisania agentów/grup do kolejki |
| `Queue` (entity), `QueueAssignmentRepository`, `QueueRepository` | repozytoria package-private |
| `QueueService` (interfejs + `QueueServiceImpl`), `QueueAssignmentService` (interfejs + `QueueAssignmentServiceImpl`) | logika domenowa |
| `WaitTimeEstimationService` (interfejs + `WaitTimeEstimationServiceImpl`) | EWT (estimated wait time) – `@Scheduled` co 30s |
| `QueueWaitUpdatePayload` | payload WebSocket `QUEUE_WAIT_UPDATE` |

Pakiet: `com.contactcenter.domain.queue`.

| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/queues` | lista kolejek |
| GET | `/api/queues/routing-strategies` | dostępne strategie (skill-based, round-robin, sticky agent...) |
| POST | `/api/queues` | utworzenie |
| GET | `/api/queues/{id}` | szczegóły |
| PATCH | `/api/queues/{id}` | edycja |
| GET | `/api/queues/{id}/stats` | statystyki (EWT, liczba w kolejce) |
| DELETE | `/api/queues/{id}` | usunięcie |
| GET | `/api/queues/{queueId}/assignment` | przypisani agenci/grupy |
| PUT | `/api/queues/{queueId}/assignment` | zamiana przypisań |

Wszystkie endpointy: `@PreAuthorize hasAnyRole('SUPERVISOR','ADMIN')`.

---

### 1.16 recording

**Cel:** dostęp do nagrań rozmów (S3/MinIO, presigned URL) oraz retencja.

| Klasa | Rola |
|---|---|
| `RecordingController` | `/api/recordings/{contactId}` (SUPERVISOR/ADMIN) |
| `RecordingService` (interfejs + `RecordingServiceImpl`) | generowanie presigned URL, upload |
| `RecordingRetentionJob` | `@Scheduled` (cron `s3.retention-cron`, domyślnie 02:00 UTC) – usuwa nagrania starsze niż `s3.retention-days` |
| `TwilioRecordingDownloadService` (interfejs + `TwilioRecordingDownloadServiceImpl`) | pobiera nagranie z Twilio i zapisuje do S3 |

Pakiet: `com.contactcenter.domain.recording`.

| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/recordings/{contactId}` | presigned URL nagrania kontaktu |

Konferencje Twilio (`TwilioWebhookController` → `/recording`) wywołują
`TwilioRecordingDownloadService` po zakończeniu nagrywania.

**RODO – spóźnione nagranie po anonimizacji (BE-314).** Sygnałem „kontakt zanonimizowany” jest wyłącznie
`contact.anonymized_at IS NOT NULL` (ustawiane przez funkcję `anonymize_customer` dla wszystkich kontaktów podmiotu);
puste `channel_metadata` ani `customer.is_deleted` nie są wiarygodne. Po ustawieniu znacznika kontakt nie dostaje
z powrotem nagrania, transkryptu ani `sip_call_id`:

- `downloadAndStoreSync` i `RecordingServiceImpl#onCallHangup` sprawdzają znacznik PRZED pobraniem i uploadem
  (pominięcie logowane z `contactId`, bez treści); zapis `recording_url` to `UPDATE … AND anonymized_at IS NULL`
  zwracający liczbę wierszy – gdy 0 (anonimizacja w trakcie), wysłany już obiekt S3 jest usuwany;
- zapis transkryptu (Whisper i post-call ElevenLabs) w jednej transakcji najpierw bierze `SELECT … FOR SHARE` wiersza
  kontaktu z `anonymized_at IS NULL`; `anonymize_customer` aktualizuje ten sam wiersz jako pierwszą mutację, więc blokada
  serializuje oba zapisy (wygrywa anonimizacja → nic nie wstawiamy; wygrywa zapis → anonimizacja usuwa wstawiony wiersz
  kolejną instrukcją);
- `backfillCallSidInMetadata` ma warunek `anonymized_at IS NULL` w UPDATE;
- `ElevenLabsPostCallService` używa tego samego znacznika (`Contact#getAnonymizedAt`).

Pole `Contact.anonymizedAt` jest tylko do odczytu (`insertable/updatable = false`) – nigdy nie ustawia go kod aplikacji.

---

### 1.17 reports

**Cel:** raporty agregowane (agenci, kampanie) + eksport CSV/XLSX.

| Klasa | Rola |
|---|---|
| `ReportsController` | `/api/reports/**` |
| `ReportsService` (interfejs + `ReportsServiceImpl`, pakiet `domain.reporting`) | agregacje SQL |
| `AgentReportParams`, `AgentReportRow` | DTO |

| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/reports/agents` | raport per agent (czas pracy, liczba kontaktów, AHT...) |
| GET | `/api/reports/campaigns` | raport per kampania |
| GET | `/api/reports/agents/export` | eksport CSV |
| GET | `/api/reports/agents/export/xlsx` | eksport XLSX |

Wszystkie: `hasAnyRole('SUPERVISOR','ADMIN')`.

---

### 1.18 social

**Cel:** integracje Facebook Messenger / Instagram / WhatsApp Business – OAuth,
webhooki, wysyłka/odbiór wiadomości.

| Klasa | Rola |
|---|---|
| `SocialContactController` | wysyłka/odczyt wiadomości w kontekście kontaktu |
| `SocialOAuthController` | inicjacja OAuth, callback, lista integracji |
| `SocialWebhookController` | webhooki FB/IG/WhatsApp (publiczne) |
| `SocialIntegration`, `SocialMessage`, `SocialPlatform` (entity/enum) | |
| `SocialIntegrationRepository`, `SocialMessageRepository` | package-private |
| `SocialIntegrationService` (interfejs + `SocialIntegrationServiceImpl`) | zarządzanie integracjami, `@Scheduled` refresh tokenów co 1h |
| `SocialMessageService` (interfejs + `SocialMessageServiceImpl`) | wysyłka/odbiór |
| `SocialTokenEncryptionService` | AES-256-GCM (BYTEA) dla tokenów OAuth |
| `infrastructure/social/{Facebook,Instagram,WhatsApp}Adapter` + `SocialAdapterRegistry` | adaptery per platforma |
| `domain/social/{IncomingSocialMessage, SocialMediaAdapter, SocialMessageConsumer}`, `SocialMessagePublisher` (interfejs + `SocialMessagePublisherImpl`) | abstrakcje + consumer RabbitMQ |

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/contacts/{contactId}/social/message` | AGENT/SUPERVISOR/ADMIN | wysyłka wiadomości w wątku kontaktu |
| GET | `/api/contacts/{contactId}/social/messages` | AGENT/SUPERVISOR/ADMIN | historia wiadomości |
| GET | `/api/integrations` | ADMIN/SUPERVISOR | lista integracji social tenanta |
| POST | `/api/integrations/{platform}/initiate` | ADMIN/SUPERVISOR | start OAuth (zapis `state` w Redis: `oauth:state:{state}` → tenantId, TTL 10 min) |
| GET | `/api/oauth/{platform}/callback` | **publiczny** | callback OAuth (weryfikacja `state`, ustawia TenantContext) |
| DELETE | `/api/integrations/{integrationId}` | ADMIN/SUPERVISOR | usunięcie integracji |
| GET/POST | `/api/webhooks/facebook` \| `/instagram` \| `/whatsapp` | **publiczne** | webhook verification (GET) i odbiór wiadomości (POST) |

**Async webhook pattern:** handler webhooka odpowiada natychmiast (200), wiadomość
trafia do `QUEUE_SOCIAL_INCOMING` (routing przez `SocialMessagePublisher`), a
`SocialMessageConsumer` przetwarza ją asynchronicznie (tworzy/aktualizuje `contact` +
`social_message`, cross-tenant `findByPlatformAndPageId`).

---

### 1.19 supervisor

**Cel:** panel supervisora – konfiguracja AI (podsumowania) i Twilio per tenant,
metryki real-time (WebSocket).

| Klasa | Rola |
|---|---|
| `TenantAiConfigController` | `/api/supervisor/ai-config` |
| `TenantTwilioConfigController` | `/api/supervisor/twilio-config` |
| `SupervisorMetricsPayload` | payload WebSocket (KPI real-time) |
| `TenantAiConfig`, `TenantTwilioConfig` (entity) | konfiguracje per-tenant (szyfrowane klucze), pakiet `domain.tenant` |
| `TenantAiConfigService` (interfejs + `TenantAiConfigServiceImpl`), `TenantAiConfigDecrypted`, `AiProvider` | pakiet `domain.tenant` |
| `TenantTwilioConfigService` (interfejs + `TenantTwilioConfigServiceImpl`), `TenantTwilioConfigDecrypted` | upsert + masking + decrypt + delete + event `TwilioConfigChangedEvent`, pakiet `domain.tenant` |
| `SupervisorMetricsService` | agregacja KPI (czas oczekiwania, liczba w IVR, w kolejce...), pakiet `domain.reporting` |

| Metoda | Ścieżka | Opis |
|---|---|---|
| GET/PUT/DELETE | `/api/supervisor/ai-config` | konfiguracja dostawcy AI (klucz API, model) – SUPERVISOR |
| GET/PUT/DELETE | `/api/supervisor/twilio-config` | per-tenant Twilio (account SID, auth token – szyfrowane) – SUPERVISOR |
| GET | `/api/supervisor/twilio-config/phone-numbers` | lista numerów z konta Twilio tenanta |
| POST | `/api/supervisor/twilio-config/test` | test połączenia z Twilio |

Dodatkowo, w `TenantController`: `GET/PATCH /api/tenants/{id}/config` –
`hasAnyRole('ADMIN','SUPERVISOR')` – odczyt/zapis ogólnej konfiguracji tenanta
(zawiera maskowane dane Twilio).

`SupervisorMetricsService` publikuje KPI na WebSocket
(`/topic/tenant/{tenantId}/supervisor`) – patrz sekcja 5.

---

### 1.20 telemetry

**Cel:** odbiór logów z frontendu (debugging w produkcji).

| Klasa | Rola |
|---|---|
| `FrontendLogController` | `/api/logs` (publiczny – FE wysyła logi nawet przed zalogowaniem) |

| Metoda | Ścieżka | Opis |
|---|---|---|
| POST | `/api/logs` | przyjmuje `FrontendLogRequest` (poziom, komunikat, stack trace) i loguje po stronie backendu |

---

### 1.21 telephony

**Cel:** integracja z CPaaS (Twilio), kontrola połączeń przez agenta, webhooki,
transfer.

| Klasa | Rola |
|---|---|
| `AgentCallController` | `/api/telephony/calls/**` – sterowanie połączeniem przez agenta |
| `AgentSelfController` | `/api/agent/me/**` – self-service (assigned contact, KPI) |
| `MockCallController` | `/api/dev/telephony/**` – symulacja połączeń (tylko `telephony.provider=mock`) |
| `TelephonyWebhookController` | generyczny webhook VoIP (`X-Webhook-Secret`) |
| `TransferController` | `/api/telephony/transfer/**` – listy agentów/kolejek do transferu |
| `TwilioVoiceController` | feature flags, Voice Access Token (JS SDK), hold music TwiML |
| `TwilioWebhookController` | `/api/telephony/webhook/twilio/**` – webhooki Twilio (TwiML, DTMF, status, conference, recording, voicebot) |
| `domain/telephony/{TelephonyAdapter, MockTelephonyAdapter, TwilioTelephonyAdapter}` | implementacje adaptera |
| `CallEvent`, `CallSession`, `CallEventEnricher`, `TelephonyEventPublisher` (interfejs + `TelephonyEventPublisherImpl`) | model eventów + publikacja do RabbitMQ, pakiet `domain.telephony` |
| `TransferRequest`, `TransferTargetType` | model żądania transferu |
| `TransferService` (interfejs + `TransferServiceImpl`, pakiet `domain.telephony`), `TransferAgentQueueRepository` (pakiet `domain.queue`) | logika transferu (BE-075/077) |
| `IncomingCallRoutingService` (interfejs + `IncomingCallRoutingServiceImpl`, pakiet `domain.routing`) | routing połączeń przychodzących (numer → IVR/kolejka) |

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/telephony/calls/outbound` | AGENT/SUPERVISOR/ADMIN | inicjacja połączenia wychodzącego |
| POST | `/api/telephony/calls/{callId}/answer` | AGENT/SUPERVISOR/ADMIN | odebranie |
| POST | `/api/telephony/calls/{callId}/hangup` | AGENT/SUPERVISOR/ADMIN | zakończenie |
| POST | `/api/telephony/calls/{callId}/hold` | AGENT/SUPERVISOR/ADMIN | hold/unhold |
| POST | `/api/telephony/calls/{callId}/mute` | AGENT/SUPERVISOR/ADMIN | mute/unmute |
| POST | `/api/telephony/calls/{callId}/transfer` | AGENT/SUPERVISOR/ADMIN | transfer (BLIND/ATTENDED → PHONE/AGENT/QUEUE) |
| POST | `/api/telephony/calls/{callId}/bridge/{secondCallId}` | AGENT/SUPERVISOR/ADMIN | połączenie dwóch nóg po attended transfer |
| GET | `/api/telephony/calls/{callId}/session` | AGENT/SUPERVISOR/ADMIN | aktualny stan sesji |
| GET | `/api/agent/me/assigned-contact` | AGENT/SUPERVISOR/ADMIN | aktualnie przydzielony kontakt (resilience – BE WS) |
| GET | `/api/agent/me/kpi` | AGENT/SUPERVISOR/ADMIN | KPI agenta (AHT, liczba kontaktów dzisiaj...) |
| GET | `/api/telephony/transfer/agents` | AGENT/SUPERVISOR/ADMIN | dostępni agenci do transferu (UNION 3 źródeł kolejek) |
| GET | `/api/telephony/transfer/queues` | AGENT/SUPERVISOR/ADMIN | dostępne kolejki do transferu |
| GET | `/api/telephony/features` | AGENT/SUPERVISOR/ADMIN | feature flags (np. czy Twilio aktywny) |
| GET | `/api/telephony/voice-token` | AGENT/SUPERVISOR/ADMIN | Twilio Access Token dla Voice JS SDK |
| GET | `/api/telephony/hold-music` | **publiczny** | TwiML hold music (waitUrl Conference) |
| POST | `/api/telephony/webhook` | **publiczny** (`X-Webhook-Secret`) | generyczny webhook VoIP |
| POST | `/api/dev/telephony/simulate` | dev | symulacja zdarzenia połączenia |
| GET | `/api/dev/telephony/sessions/count` \| `/sessions/{callId}` | dev | introspekcja sesji mock |

Webhooki Twilio – patrz sekcja 5.

---

### 1.22 tenant

**Cel:** zarządzanie tenantami (ADMIN), limity zasobów, konfiguracja per-tenant.

| Klasa | Rola |
|---|---|
| `TenantController` | `/api/tenants/**` |
| `Tenant` (entity) | tabela `tenant` |
| `TenantRepository` | package-private |
| `TenantService` (interfejs + `TenantServiceImpl`) | CRUD + walidacja |
| `TenantResourceLimitService` (interfejs + `TenantResourceLimitServiceImpl`) | limity (agenci/kolejki/kampanie) – `get_tenant_limit()` w DB |

Pakiet: `com.contactcenter.domain.tenant`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/tenants` | ADMIN | utworzenie tenanta |
| GET | `/api/tenants` | ADMIN | lista |
| GET | `/api/tenants/{id}` | ADMIN | szczegóły |
| PATCH | `/api/tenants/{id}` | ADMIN | edycja |
| POST | `/api/tenants/{id}/deactivate` | ADMIN | deaktywacja |
| GET | `/api/tenants/{id}/config` | ADMIN/SUPERVISOR | konfiguracja (Twilio maskowane itd.) |
| PATCH | `/api/tenants/{id}/config` | ADMIN/SUPERVISOR | zapis konfiguracji |
| GET | `/api/tenants/check-name` \| `/{id}/check-name` | ADMIN | sprawdzenie unikalności nazwy |

Przekroczenie limitu zasobu → `ResourceLimitExceededException` → HTTP 422
(`resourceType`, `limit`, `current` w odpowiedzi).

---

### 1.23 user

**Cel:** zarządzanie użytkownikami (agenci/supervisorzy/admini), statusy agenta,
preferencje UI.

| Klasa | Rola |
|---|---|
| `UserController` | CRUD + status agenta |
| `AdminUserController` | `/api/admin/users` – zarządzanie użytkownikami przez ADMIN |
| `UserPreferencesController` | `/api/users/me/preferences` |
| `AppUser` (entity) | tabela `app_user` |
| `AppUserRepository` | package-private |
| `UserService` (interfejs + `UserServiceImpl`), `AdminUserService` (interfejs + `AdminUserServiceImpl`), `UserPreferencesService` (interfejs + `UserPreferencesServiceImpl`) | |
| `AgentStatusChangedEvent` | event publikowany do `cc.events` (routing key `agent.status.#`) |

Pakiet: `com.contactcenter.domain.user`.

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| POST | `/api/users` | ADMIN/SUPERVISOR | utworzenie użytkownika |
| GET | `/api/users` | ADMIN/SUPERVISOR | lista |
| GET | `/api/users/me` | wszyscy (także SUPER_ADMIN, BE-373) | profil zalogowanego, z `mfaEnabled` |
| GET | `/api/users/skills` | ADMIN/SUPERVISOR | lista dostępnych skilli (routing) |
| GET | `/api/users/{id}` | ADMIN/SUPERVISOR | szczegóły |
| PATCH | `/api/users/{id}` | ADMIN/SUPERVISOR | edycja (firstName/lastName/skills); `mfaEnabled` niedozwolone: 400 (BE-373) |
| DELETE | `/api/users/{id}` | ADMIN/SUPERVISOR | usunięcie |
| PATCH | `/api/users/me/status` | wszyscy | zmiana własnego statusu (AVAILABLE/BREAK/...) → publikuje `agent.status.changed` |
| PATCH | `/api/users/{id}/status` | wszyscy* | zmiana statusu innego użytkownika (np. supervisor wymusza) |
| GET/PUT | `/api/users/me/preferences` | wszyscy | preferencje UI (np. layout, powiadomienia) |
| GET | `/api/admin/users` | ADMIN | lista (widok administracyjny) |
| POST | `/api/admin/users` | ADMIN | utworzenie |
| PATCH | `/api/admin/users/{id}` | ADMIN | edycja |
| DELETE | `/api/admin/users/{id}` | ADMIN | usunięcie |
| POST | `/api/admin/users/{id}/force-password-reset` | ADMIN | wymuszenie resetu hasła |

**Eventy:** zmiana statusu agenta (`agent.status.changed`) konsumowana przez
`RoutingService` (`QUEUE_AGENT_STATUS`), `ProgressiveDialerService`
(`QUEUE_DIALER_AGENT_STATUS`) – patrz RabbitMQ w sekcji 6.

---

### 1.24 websocket

**Cel:** kanał real-time do Agent Desktop (STOMP over WebSocket).

| Klasa | Rola |
|---|---|
| `WebSocketController` (api) | `@MessageMapping`/`@SubscribeMapping` – ping/pong, walidacja subskrypcji |
| `WebSocketConfig` (infrastructure) | konfiguracja brokera STOMP, endpointy `/ws`, `/ws-native` |
| `WebSocketAuthInterceptor` (security) | autentykacja JWT przy STOMP CONNECT |
| `StompPrincipal` (security) | principal z `tenantId`, `userId`, `role` |
| `domain/websocket/{WebSocketEvent, RabbitToWebSocketRelay}`, `WebSocketEventBroadcaster` (interfejs + `WebSocketEventBroadcasterImpl`) | model eventu, broadcaster, relay RabbitMQ→WebSocket |

Szczegóły – sekcja 5.

---

### 1.25 retention – okres archiwizacji kontaktów kampanii (EPIC-30, BE-151)

**Cel:** konfigurowalny **per tenant** okres, po którym kontakty zakończonych kampanii
(`COMPLETED`/`STOPPED`) są przenoszone z `campaign_contact` do `campaign_contact_archive`, oraz
cykliczny job, który to wykonuje. Pakiet `com.contactcenter.domain.retention` zawiera też inne klasy
retencji (polityki, purge, partycje) – tu opisano wyłącznie ten fragment; model danych: `06-database.md`
(sekcja 3.4, „Okres archiwizacji kontaktów kampanii per tenant”).

| Klasa | Rola |
|---|---|
| `CampaignArchiveSettingController` (`api/retention`) | `/api/tenants/{tenantId}/retention/campaign-archive` |
| `CampaignArchiveSettingService` (interfejs, public: stałe `DEFAULT_ARCHIVE_AFTER_DAYS=180`, `MIN…=30`, `MAX…=730`) + `CampaignArchiveSettingServiceImpl` (package-private) | odczyt/zapis ustawienia, podgląd skutku, audyt |
| `TenantCampaignArchiveSetting` + `TenantCampaignArchiveSettingRepository` | encja/repozytorium tabeli `tenant_campaign_archive_setting` (natywny SQL) |
| `CampaignArchiveJob` + `CampaignArchiveJobRepository` | `@Scheduled` – woła `archive_completed_campaign_contacts()` |

| Metoda | Ścieżka | Rola | Opis |
|---|---|---|---|
| GET | `/api/tenants/{tenantId}/retention/campaign-archive` | ADMIN | okres efektywny |
| PUT | `/api/tenants/{tenantId}/retention/campaign-archive` | ADMIN | ustawienie okresu (body `{"archiveAfterDays": N}`) |
| GET | `/api/tenants/{tenantId}/retention/campaign-archive/preview?archiveAfterDays=N` | ADMIN | podgląd skutku (tylko odczyt) |

**Bezpieczeństwo:** `@PreAuthorize("hasRole('ADMIN')")` + istniejąca reguła
`/api/tenants/*/retention/**` w `SecurityConfig` (nowych publicznych ścieżek brak). `{tenantId}` z URL
musi być równe tenantowi z JWT (`assertOwnTenant`), inaczej `CrossTenantAccessException` → 403.

**Kształty odpowiedzi (DTO):**
- `CampaignArchiveSettingDto` (GET/PUT): `archiveAfterDays`, `isDefault` (true = brak wiersza w bazie,
  obowiązuje 180), `defaultDays`, `minDays`, `maxDays`, `updatedBy` (nullable), `updatedAt` (nullable),
  `warning` (stały tekst ostrzeżenia o skutkach skrócenia okresu).
- `CampaignArchivePreviewDto` (preview): `currentDays`, `newDays`, `campaignsToArchive`,
  `contactsToArchive` (dla `newDays`), `campaignsToArchiveAtCurrentDays`, `contactsToArchiveAtCurrentDays`,
  `additionalCampaigns`, `additionalContacts` (różnica względem okresu bieżącego, ujemna przy
  wydłużeniu), `shortensPeriod` (`newDays < currentDays`).

**Walidacja:** `archiveAfterDays` musi być liczbą całkowitą z zakresu 30–730; naruszenie (brak/`null`,
tekst, ułamek, poza zakresem – także w `preview`) daje **HTTP 422** (`validation-failed`). Body przechodzi
przez `StrictIntegerDeserializer` (odrzuca ułamki), a lokalne `@ExceptionHandler`-y kontrolera
(`HttpMessageNotReadableException`, `MethodArgumentTypeMismatchException` dla `archiveAfterDays`) mapują
nieczytelne body i nienumeryczny parametr na 422 (globalny handler dałby 500/400). Serwis powtarza
sprawdzenie zakresu (obrona w głąb), a baza ma `CHECK` (V136).

**Zapis (`PUT`) i audyt:** `TenantCampaignArchiveSettingRepository#upsertReturningPrevious` działa atomowo
w jednej transakcji (`INSERT … ON CONFLICT DO NOTHING`, a przy konflikcie `SELECT … FOR UPDATE` +
`UPDATE`) i zwraca poprzednią wartość – równoległe `PUT` serializują się na wierszu. `PUT` z wartością już
obowiązującą nic nie zapisuje (idempotentny no-op, bez audytu). Przy zmianie wartości **efektywnej**
publikowany jest `AuditLogEvent` o akcji `CAMPAIGN_ARCHIVE_PERIOD_CHANGED` (`entityType`
`TENANT_CAMPAIGN_ARCHIVE_SETTING`, `entityId` = `tenantId`; `oldValue` `{archiveAfterDays, isDefault}`,
`newValue` `{archiveAfterDays, shortened}`). Pierwszy jawny zapis wartości równej domyślnej tworzy wiersz,
ale nie jest audytowany. **Audyt jest best-effort:** `AuditLogService#publishAuditEvent` jest `@Async`
i połyka błędy brokera, więc zmiana może zostać zapisana bez wpisu w `audit_log` (utrata logowana na ERROR).

**Semantyka podglądu:** `preview` liczy (`countArchivable`) kampanie `COMPLETED`/`STOPPED` tenanta z
`COALESCE(ended_at, updated_at, created_at) < NOW() - N dni` – predykat zgodny z funkcją SQL `archive_completed_campaign_contacts()` od V140 (oba zapytania `countArchivable`: kampanie i kontakty; wiersze z `ended_at` i `updated_at` jednocześnie `NULL` są liczone wg `created_at`) – ale **tylko te,
które mają jeszcze wiersze w `campaign_contact`** (kampanie już zarchiwizowane nie mają nic do przeniesienia
i dawałyby wiecznie niezerowy wynik). Nic nie zapisuje i nie uruchamia archiwizacji.

**`CampaignArchiveJob`:** `@Scheduled` wg `retention.campaign-archive-cron` (domyślnie `0 0 4 * * *`, UTC);
flaga `retention.campaign-archive.enabled` jest **domyślnie `false`** (decyzja D8) – wyłączony job tylko loguje
INFO i nie wykonuje SQL. Włączenie wymaga zgody właściciela produktu (po archiwizacji kontakty znikają z UI,
statystyk i dialera; pierwszy przebieg archiwizuje całą zaległość). Wyjątek nie zatrzymuje schedulera; ślad
awarii zapisuje `CronFailureLogRepository` w osobnej transakcji. Funkcja jest cross-tenant, więc rola DB
musi widzieć wszystkich tenantów (obecnie `BYPASSRLS`).

> **Ostrzeżenie:** **skrócenie** okresu archiwizacji powoduje masową archiwizację przy najbliższym
> przebiegu joba (kontakty wszystkich kampanii zakończonych dawniej niż nowy okres znikną z UI, statystyk
> i dialera) – przed zapisem użyj `preview`. Okres archiwizacji (dni od zakończenia kampanii) to coś innego
> niż retencja kategorii `CAMPAIGN_DATA` (miesiące od `archived_at`, usuwanie wierszy archiwum).

---

## 2. Warstwa security

### 2.1 Kolejność filtrów (krytyczne)

```
HTTP Request
   │
   ▼
JwtAuthFilter        – parsuje JWT, sprawdza blacklistę Redis, ustawia SecurityContext (Authentication)
   │
   ▼
TenantFilter         – ponownie parsuje JWT, ustawia TenantContext (tenantId, userId, role) + MDC
   │
   ▼
UsernamePasswordAuthenticationFilter  – pomijany (STATELESS, brak sesji)
   │
   ▼
ExceptionTranslationFilter – AccessDeniedException / AuthenticationException
   │
   ▼
Kontroler (@PreAuthorize sprawdzane przez @EnableMethodSecurity)
```

Plik: `security/SecurityConfig.java:142-146` – `addFilterBefore(jwtAuthFilter, ...)`,
`addFilterAfter(tenantFilter, JwtAuthFilter.class)`.

**Dlaczego dwa filtry parsują ten sam JWT?** `JwtAuthFilter` odpowiada za
autoryzację Spring Security (role, `@PreAuthorize`), `TenantFilter` za
multi-tenancy (`TenantContext` ThreadLocal + RLS w DB). Rozdzielenie odpowiedzialności
ułatwia testowanie i pozwala `TenantFilter` zwracać RFC 7807 bezpośrednio (przed
`ExceptionTranslationFilter`).

### 2.2 JWT – claims i lifecycle

`JwtService` (wystawianie, RS256, klucz prywatny) / `JwtParser` (weryfikacja, klucz
publiczny):

| Claim | Opis |
|---|---|
| `sub` | email użytkownika |
| `tenant_id` | UUID tenanta |
| `tenant_name` | nazwa tenanta (do UI) |
| `user_id` | UUID użytkownika |
| `role` | `SUPER_ADMIN` \| `ADMIN` \| `SUPERVISOR` \| `AGENT` (`SUPER_ADMIN` bez `tenant_id`/`tenant_name`) |
| `email` | email (duplikat `sub`, do czytelności) |
| `jti` | BE-347: losowy identyfikator unikalny dla każdego tokenu (podpis RS256 jest deterministyczny, więc identyczne claimy w tej samej sekundzie dawały identyczny napis tokenu, który wpis blacklisty poprzedniego tokenu unieważniał) |
| `sid` | identyfikator sesji logowania (rodzina refresh tokenów), stały po rotacji |
| `mfaVerified` | `true` po przejściu TOTP (informacyjny: nic go nie egzekwuje) |
| `pending` | BE-347: `MFA` \| `PASSWORD_CHANGE`, TYLKO na tokenie niedokończonego logowania; brak = token pełny |
| `iss` | `jwt.issuer` (domyślnie `contact-center`) |
| `exp` / `iat` | access token TTL = 900s (15 min) |

**Refresh token:** UUID v4 (`JwtService.generateRefreshTokenValue()`), przechowywany
w tabeli `refresh_token` (TTL = 604800s / 7 dni). `POST /api/auth/refresh` wymienia
refresh token na nowy access token (+ rotacja refresh tokenu). Każda rotacja wystawia wiersz z pełnym TTL
(przesuwna bezczynność). Rodzina powiązana z aktywnym urządzeniem mobilnym (`agent_mobile_device.auth_session_id`)
dostaje `auth.mobile-session.refresh-token-ttl` (domyślnie 30 dni): przy rejestracji urządzenia (wiersz z logowania miał
TTL web) i przy każdej rotacji (`MobileDeviceService.mobileRefreshTtl`, tenant z właściciela tokenu, bez `TenantContext`).
Unieważnione urządzenie = kolejna rotacja wraca do TTL web (7 dni). Przy unieważnieniu urządzenia (`MobileDeviceServiceImpl.revoke`, ta sama transakcja) rodzina jest od razu obniżana do `LEAST(expires_at, teraz + TTL web)` (REPLACED, UNREGISTERED, SESSION_ENDED, reasony zamykające sesję); przy `MOBILE_APP_DISABLED` wiersze rodziny telefonu są unieważniane (sesja kończy się, rodzina webowa agenta nietknięta). Rodzina rejestrowana w tej chwili i rodzina z jeszcze aktywnym urządzeniem są pomijane. `mobileRefreshTtl` wymaga też włączonej aplikacji mobilnej tenanta i czyta wiązanie `FOR SHARE` na wierszu urządzenia, ZANIM rotacja dotknie wierszy refresh (kolejność blokad: wiersz urządzenia, potem wiersze refresh; równoległe unieważnienie urządzenia czeka na commit rotacji i widzi jej nowy wiersz).

403 aplikacji mobilnej niesie stabilne pole `code` (`MobileAccessDeniedException`, `GlobalExceptionHandler`): `MOBILE_APP_DISABLED` (tenant bez `mobile_app_enabled`; `PUT /api/agent/me/mobile-devices/{id}` i token Voice), `MOBILE_ROLE_NOT_ALLOWED` (konto nie jest aktywnym agentem tenanta; `PUT` i `DELETE` urządzenia, BE-407), do tego kody tokenu Voice BE-352 (`MOBILE_DEVICE_NOT_ACTIVE`, `MOBILE_DEVICE_SESSION_MISMATCH`) bez zmian.

**Okno tolerancji rotacji (BE-406):** rotacja unieważnia stary wiersz w sposób atomowy
(`RefreshTokenRepository.claimForRotation`: `UPDATE ... WHERE is_revoked = false` bierze blokadę wiersza, więc z równoległych
rotacji jednego tokenu wygrywa jedna), zapisuje `rotated_at` i po wystawieniu następcy `replaced_by_id` (V173, FK `ON DELETE SET NULL`).
Gdy odpowiedź zginie, ponowienie ze starym tokenem w ciągu `auth.refresh.rotation-grace` (env `AUTH_REFRESH_ROTATION_GRACE`,
domyślnie 60 s, `0` = wyłączone) dostaje TEGO SAMEGO następcę: ten sam refresh token, świeży access token, bez drugiej rotacji i
bez przesunięcia jego `expires_at`; stan pending/MFA jest wyliczany z rodziny jak przy rotacji, a bramki konta i tenanta działają
jak zawsze. Okno dotyczy WYŁĄCZNIE wierszy obróconych (`rotated_at` ustawione): wiersz unieważniony wylogowaniem, resetem
hasła/MFA, dezaktywacją, `MOBILE_APP_DISABLED`, limitem sesji lub zmianą klucza JWT nie ma `rotated_at`, a następca takiej rodziny
jest sam unieważniony (albo wygasły / już obrócony), więc okna nie ma i obowiązuje stare zachowanie (401 `REVOKED_TOKEN` +
`revokeDeviceOfDeadFamily`). Po oknie: 401 bez nowego następcy. Przegrany wyścig o rotację (claim = 0) dostaje następcę zwycięzcy.
Metryka `auth.refresh.grace.hit`; log bez wartości tokenów. Kolejność blokad bez zmian: wiersz urządzenia, potem wiersze refresh.
`refresh_token` jest tabelą globalną bez RLS (V081), ścieżka publiczna działa bez `TenantContext`. Testy:
`RefreshRotationGraceIntegrationTest` (prawdziwa baza, rola bez BYPASSRLS, sterowany zegar, dwa wątki).

**Logout:** `POST /api/auth/logout` – unieważnia refresh token w DB + wpisuje access
token na blacklistę Redis (`TokenBlacklistService`, TTL = pozostały czas życia
tokenu). `JwtAuthFilter` sprawdza blacklistę przy każdym żądaniu.

### 2.3 MFA (TOTP)

`MfaService` – RFC 6238, SHA1, 6 cyfr, okres 30s, tolerancja ±1 krok (90s razem).
Ochrona przed replay attack: użyty kod zapisywany w Redis
(`mfa:used:{userId}:{code}`, TTL 90s).

Przepływ:
```
GET /api/auth/mfa/setup   → generateSecret() + generateQrCodeDataUri() (data:image/png;base64, kod QR otpauth://)
                              użytkownik skanuje QR w Google Authenticator/Authy
POST /api/auth/mfa/verify → verifyCode(secret, code, userId)
                              sukces → JWT z mfaVerified=true (bez claimu pending)
```

**Egzekwowanie (BE-347).** Login konta z MFA lub z `passwordResetRequired` zwraca token z claimem `pending`
(`PendingAuth`): najpierw `PASSWORD_CHANGE`, potem `MFA`. Token `pending` otwiera wyłącznie: `MFA` -> `POST
/api/auth/mfa/verify` i `POST /api/auth/logout`; `PASSWORD_CHANGE` -> `POST /api/auth/change-password` i `POST
/api/auth/logout`. Każde inne żądanie uwierzytelnione dostaje **403** `application/problem+json` z polem `code` =
`MFA_REQUIRED` / `PASSWORD_CHANGE_REQUIRED` (nie 401, żeby klient nie odświeżał tokenu). Egzekwuje to jedno miejsce,
`JwtAuthFilter` (po sprawdzeniu blacklisty i użytkownika, więc unieważniony token nadal dostaje 401), a STOMP CONNECT
`WebSocketAuthInterceptor` (kod `AUTH_INCOMPLETE`). Ścieżki publiczne (`/api/auth/login`, `/api/auth/refresh`, ...) nie
sprawdzają tokenu. Konta bez MFA i bez wymuszonej zmiany hasła: tokeny bez claimu `pending`, zachowanie bez zmian.

Stan TOTP żyje w rodzinie refresh tokenów (`refresh_token.mfa_verified`, V161): `mfa/verify` oznacza całą rodzinę
(`sid` z tokenu pending), a każda rotacja dziedziczy flagę. `/refresh` rodziny niezweryfikowanej konta z MFA zwraca token
`pending` i `mfaRequired=true`; konta z wymuszoną zmianą hasła - token `pending` i `passwordResetRequired=true`.
`change-password` w sesji już zweryfikowanej nie żąda drugiego kodu (flaga przenoszona do nowej rodziny wierszy).

**Reset MFA przez administratora (BE-373).** `POST /api/auth/mfa/reset/{userId}` -> 204 (`AuthController`,
`AuthService#resetMfa`), dla SUPER_ADMIN (dowolny użytkownik) i ADMIN (tylko własny tenant; konto SUPER_ADMIN ma
`tenant_id IS NULL`, więc dla ADMIN to 403 tak jak obcy tenant). SUPERVISOR i AGENT: 403; nieistniejący użytkownik: 422
(jak `force-reset`). Odmowy stanu to 409 problem+json z polem `code`: `MFA_RESET_SELF` (własne konto) i
`MFA_NOT_ENABLED` (brak aktywnego MFA; operacja nie jest idempotentna, żeby UI odświeżył stan). Skutek:
`mfa_enabled=false`, `mfa_secret=NULL`, wszystkie refresh tokeny unieważnione (przed zapisem encji, tak jak w
`forcePasswordReset`), znacznik revoked-since (access tokeny wystawione przed resetem dają 401) i zamknięcie sesji
WebSocket (`SessionCloseReason.MFA_RESET`), wyzerowany licznik `MfaAttemptLimiter`. Audyt `USER_MFA_RESET`
(`userId` = administrator, `entity_id` = cel, `new_value` = `{userId, tenantId, role, mfaEnabled:false}` bez sekretu;
`tenant_id` wpisu to tenant wywołującego, dla SUPER_ADMIN pusty, dlatego tenant celu jest w `new_value`). Endpoint nie
jest publiczny, a token `pending` (MFA lub zmiana hasła) go nie otwiera (domyślna odmowa `PendingAuth`). Ponowne
włączenie: zwykły `mfa/setup` + `mfa/verify`. `PATCH /api/users/{id}` z `mfaEnabled` (false lub true) zwraca 400
(dawna gałąź ustawiała tylko flagę i zostawiała sekret oraz sesje). Znacznik revoked-since ma rozdzielczość 1 s
(`iat < marker`): access token wystawiony w tej samej sekundzie co reset nie jest odrzucony.

Dodatkowe gwarancje i ograniczenia resetu (BE-373, po review):
- **Unieważnienie access tokenów jest best-effort i po commicie** (tak samo jak przy `force-reset`): znacznik
  revoked-since zapisuje asynchronicznie `WebSocketSessionTerminator`. Refresh tokeny są unieważniane synchronicznie w
  tej samej transakcji, więc ekspozycja skradzionego access tokenu jest ograniczona jego TTL, a przy awarii Redisa
  także do wygaśnięcia tokenu. Błąd zapisu znacznika jest liczony metryką `auth.token.revocation.mark.failures`
  (tag `scope`), a odrzucenie zadania przez pełną kolejkę metryką `ws.session.control.async.rejected`; obie
  obejmują `force-reset`, reset MFA i inne zdarzenia zamykające sesje. Alert na utrzymujący się wzrost. Operacja
  nie jest celowo synchroniczna ani nie kończy się 503 przy awarii Redisa.
- **Wyścig z `mfa/verify` i kolejność blokad:** reset, `forcePasswordReset` i `verifyMfaWithResult` biorą blokadę
  wiersza użytkownika (`AppUserRepository#lockByIdForUpdate`) jako PIERWSZY krok, przed odczytem stanu, więc
  kolejność blokad jest wszędzie ta sama: `app_user` -> `refresh_token` (`changePassword` zaczyna od zapisu
  `app_user`, więc też jest zgodne). Bez tego `force-reset` blokował najpierw `refresh_token` i równoległe wywołanie
  dla tego samego konta mogło dać deadlock (500). Verify, który czekał na zatwierdzony reset, czyta już stan po nim
  (brak sekretu) i jest odrzucany (409), więc nie wyda tokenu `mfaVerified=true` po resecie. Tryb
  `PESSIMISTIC_WRITE` to na PostgreSQL (Hibernate 7.2) `SELECT ... FOR NO KEY UPDATE`, a nie `FOR UPDATE`: nie
  koliduje z `FOR KEY SHARE`, które FK `refresh_token.user_id` zakłada na wierszu użytkownika przy INSERT tokenu
  (login, `refresh()`), więc `refresh()` nie czeka i nie tworzy cyklu; natywne `FOR UPDATE` by kolidowało. Nie
  zamieniać na zapytanie natywne. Blokada zapisu, a nie współdzielona: verify konta w trakcie konfiguracji robi potem
  `enableMfa` (zapis) i dwie współdzielone blokady podnoszone do zapisu zakleszczałyby się. Blokada trwa do końca
  krótkiej transakcji. Równoległe resety tego samego konta są serializowane tą samą blokadą (drugi dostaje 409
  `MFA_NOT_ENABLED`, nie konflikt OCC).
- **Użytkownik w trakcie konfiguracji** (`mfa_enabled=false`, sekret zapisany przez `mfa/setup`) dostaje 409
  `MFA_NOT_ENABLED`; może po prostu powtórzyć setup (nowy sekret nadpisuje stary).
- **Wyrocznia 403/422 (świadomie zaakceptowana):** zakres sprawdzany jest po znalezieniu użytkownika (jak w
  `force-reset`): nieistniejący id daje 422, a istniejący poza zakresem ADMIN-a (obcy tenant, konto SUPER_ADMIN) 403,
  więc ADMIN może rozpoznać istnienie UUID-a. Identyfikatory są UUID-ami, a zachowanie jest spójne z `force-reset`.
- **Ślad odmów:** audyt `USER_MFA_RESET` powstaje tylko po sukcesie. Odmowa 403 zwiększa licznik
  `security.mfa.reset.denied` (tag `reason`: `FOREIGN_TENANT` | `SUPER_ADMIN_TARGET`) i zapisuje ustrukturyzowany
  `WARN` `[Auth][Security]` z `actorId`, `actorRole`, `actorTenantId`, `targetId`, `targetTenantId` (bez e-maila).
  W projekcie nie ma wzorca audytu odmów autoryzacji w serwisach.
- Licznik prób TOTP celu (`MfaAttemptLimiter`) jest zerowany dopiero po commicie transakcji resetu.
- `PATCH /api/users/{id}` z `mfaEnabled` odrzuca `MfaFieldNotSupportedException` (400, mapa `errors`) PRZED
  załadowaniem użytkownika, SUPERVISOR nadal dostaje 403 przed 400. Zmiana łamiąca dla zewnętrznych klientów, którzy
  wysyłali `mfaEnabled:false` (do release notes).
- `GET /api/auth/mfa/setup` zwraca `Cache-Control: no-store` i `Pragma: no-cache` ustawione jawnie w kontrolerze
  (odpowiedź niesie sekret TOTP i kod QR; nie polegamy na domyślnym nagłówku Spring Security).

Limit prób: `MfaAttemptLimiter` - 5 prób kodu na użytkownika na 15 min (Redis `rate:mfa:{userId}`, jedno atomowe
wywołanie Lua zwracające też pozostały TTL), potem 429 z `Retry-After` = faktyczna liczba sekund do końca okna (ten sam
kształt co limiter logowania); poprawny kod zeruje licznik. Jeśli administrator wymusił zmianę hasła po rozpoczęciu
logowania, `mfa/verify` zwraca token PASSWORD_CHANGE-pending i `passwordResetRequired: true` w treści (poza tym pola nie
ma). Wylogowanie sesji `pending` unieważnia rodzinę i token, ale nie zmienia statusu agenta ani znacznika oczekującego
logowania użytkownika (logowanie się nie zakończyło).

- **Zablokowanie użytkownika:** limit jest per użytkownik (per IP lub per sesja pozwoliłyby zgadywać bez ograniczeń przez
  nowe logowania), więc każdy, kto zna hasło, może wyczerpać 5 prób i zablokować prawdziwego użytkownika w `mfa/verify`
  na maks. 15 min (wielokrotnie); sesje już zweryfikowane działają dalej. Każda zablokowana próba zwiększa licznik
  `security.mfa.attempts.blocked` (alert na utrzymującym się tempie) i daje WARN w logu.
- **Eviction Redis:** wyeksmitowany klucz `rate:mfa:*` po cichu zeruje limit. Pliki compose używają `allkeys-lru`, które
  może go usunąć (`volatile-*` też, bo klucze mają TTL; prefiks klucza niczego nie chroni, polityka jest globalna dla
  instancji). Klucze bezpieczeństwa (`rate:*`, `mfa:used:*`, `jwt:blacklist:*`, znaczniki revoked-since) powinny leżeć na
  instancji z `noeviction` (minimum: alert `evicted_keys > 0` i pamięć > 80%). BE-347 nie zmienia plików compose.
- **Wdrożenie / rollback:** tokeny wystawione przed wdrożeniem nie mają claimu `pending` i nowa instancja akceptuje je do
  wygaśnięcia (TTL 15 min); w trakcie rolling deploy stare instancje też przyjmują tokeny bez `pending`. Rollback otwiera
  to okno ponownie (stary kod ignoruje `pending`, więc token pending staje się pełnym). Po wdrożeniu sesje kont z MFA
  (istniejące wiersze mają `mfa_verified=false`) i użytkownicy z `password_reset_required` są pytani raz, przy najbliższym
  refresh. Backend i frontend wdrażać razem (nowy backend ze starym frontendem uniemożliwia MFA-owcom dokończenie
  logowania w webie).

### 2.4 Role i autoryzacja

`@EnableMethodSecurity(prePostEnabled = true)` + `@PreAuthorize` na poziomie metod
kontrolerów. Role: `ADMIN`, `SUPERVISOR`, `AGENT` (z claim `role`, prefiks `ROLE_`
dodawany automatycznie przez `AppUserDetails.getAuthorities()`).

Reguły URL-level w `SecurityConfig` (kolejność ma znaczenie – Spring Security
dopasowuje pierwszy matching matcher):
- `/api/admin/**` → `ADMIN`
- `GET/PATCH /api/tenants/*/config` → `ADMIN` lub `SUPERVISOR` (musi być **przed**
  ogólną regułą `/api/tenants/**`)
- `/api/tenants/**` → `ADMIN`
- `/api/supervisor/twilio-config/**`, `/api/supervisor/ai-config/**` → `SUPERVISOR`
- `POST /api/contacts/*/ai-summary` → `AGENT`/`SUPERVISOR`/`ADMIN`
- pozostałe → `authenticated()`

### 2.5 Publiczne ścieżki – dwa miejsca synchronizacji

Każdy nowy publiczny endpoint wymaga wpisu w **obu** miejscach:

1. `SecurityConfig.securityFilterChain()` – `requestMatchers(...).permitAll()`
2. `TenantFilter` → `PublicPathsConfig.PUBLIC_PREFIXES` (lista współdzielona)
3. (jeśli endpoint wymaga pominięcia `JwtAuthFilter`) –
   `JwtAuthFilter.PUBLIC_PATH_PREFIXES` – osobna, podobna lista

Aktualne publiczne prefiksy: `/actuator/health`, `/api-docs`, `/swagger-ui`,
`/api/auth/login`, `/api/auth/refresh`, `/api/public/`, `/webhooks/`,
`/api/webhooks/`, `/api/telephony/webhook/**`, `/api/telephony/hold-music`,
`/api/oauth/*/callback`, `/ws/**`, `/ws-native/**`, `/api/logs`.

### 2.6 WebSocket – autentykacja STOMP

Endpoint `/ws` i `/ws-native` są publiczne w `SecurityConfig` (HTTP upgrade), ale
`WebSocketAuthInterceptor` (kanał inbound STOMP) weryfikuje JWT przy ramce
`CONNECT` i tworzy `StompPrincipal(userId, tenantId, role)`. Brak/nieprawidłowy JWT
→ odmowa CONNECT.

**Kontrakt kodów błędów w ramce STOMP `ERROR` (BE-236, BE <-> FE).** Każda odrzucona ramka kończy się ramką `ERROR` z
natywnym nagłówkiem `code` (stabilny; nie zmieniać nazw — FE-171 klasyfikuje po nim zamiast po tekście `message`).
Nagłówek `message` dla oczekiwanych odrzuceń pozostaje bez zmian. `StompErrorCodeHandler` (rejestrowany przez
`registry.setErrorHandler(...)` w `WebSocketConfig`) rozpakowuje łańcuch przyczyn w pętli po `getCause()` (ograniczona
głębokość, odporna na cykle); interceptory rzucają `StompRejectedException(WsErrorCode, message)`.

| `code` | Znaczenie | Źródło |
|---|---|---|
| `WS_TOKEN_MISSING` | CONNECT/STOMP bez tokenu JWT | `WebSocketAuthInterceptor` |
| `WS_TOKEN_EXPIRED` | token JWT wygasł (`exp`); klient powinien odświeżyć token i połączyć się ponownie | `WebSocketAuthInterceptor` |
| `WS_TOKEN_INVALID` | token JWT nieprawidłowy (podpis, issuer, claims, format) | `WebSocketAuthInterceptor` |
| `WS_NO_SESSION` | SUBSCRIBE/SEND w sesji bez uwierzytelnionego principala (brak wcześniejszego poprawnego CONNECT) | `StompDestinationAuthorizationInterceptor` (`no_principal`) |
| `WS_FORBIDDEN` | destynacja/komenda niedozwolona dla roli lub tenanta (pozostałe odrzucenia autoryzacji) | `StompDestinationAuthorizationInterceptor` |
| `WS_INTERNAL` | każdy inny wyjątek; ramka ma ogólny `message` bez szczegółów wewnętrznych, przyczyna logowana na ERROR | `StompErrorCodeHandler` |
| `AUTH_INCOMPLETE` | BE-347: token niedokończonego logowania (claim `pending`: TOTP albo wymuszona zmiana hasła); to NIE sygnał do odświeżenia tokenu ani pętli reconnect - klient najpierw kończy logowanie | `WebSocketAuthInterceptor` |

Po każdej ramce ERROR sesja jest zamykana. Klient traktuje nieznany (przyszły) kod jak `WS_INTERNAL`.
**Kod w `CloseStatus.reason` (BE-268, fallback dla zgubionej ramki ERROR):** zamknięcie po ramce ERROR ma status `1002`
(PROTOCOL_ERROR, jak w Springu) i `reason` równy DOKŁADNIE kodowi z ramki (np. `WS_FORBIDDEN`; bez prefiksu, spacji, identyfikatorów).
Close po PROTOCOL_ERROR bez zapisanego kodu (np. nieparsowalna ramka) niesie `WS_INTERNAL`. Zamknięcia sesji po
unieważnieniu/terminie (`WebSocketSessionCloser`): `WS_TOKEN_INVALID` (logout, dezaktywacja, zmiana roli/hasła, dezaktywacja
tenanta) lub `WS_TOKEN_EXPIRED` (exp tokenu, twardy limit). Ramka ERROR pozostaje ścieżką główną; `reason` jest best-effort
(proxy mogą go obciąć). Nagłówek `message` przy odrzuceniu JWT jest STAŁY (`Nieprawidłowy token JWT`) - komunikat parsera
nie wycieka do klienta (BE-236 N1); klient klasyfikuje wyłącznie po `code`/`reason`.
Uwagi: `WS_TOKEN_EXPIRED` jest zgłaszany WYŁĄCZNIE przy CONNECT/STOMP (wygaśnięcie tokenu w trakcie otwartej sesji nie
generuje żadnego ERROR); `WS_NO_SESSION` to błąd protokołu klienta (SUBSCRIBE/SEND przed poprawnym CONNECT), a NIE sygnał
do odświeżenia tokenu — klient łączy się ponownie z backoffem; ramki nieparsowalne też dostają `WS_INTERNAL` (log: WARN bez
stack trace, max 1 / 10 s); ramki ERROR wysyłane przez aplikację/broker (`handleErrorMessageToClient`) również dostają
`code` (domyślnie `WS_INTERNAL`, gdy brak), więc KAŻDA ramka ERROR ma `code`. Uwaga: dla tej ścieżki nagłówek `message` to zachowanie bazowe Springa (treść ERROR zbudowana przez aplikację/broker, NIE sanityzowana — w odróżnieniu od `WS_INTERNAL` z kanału wejściowego); aplikacja nie powinna wkładać do takich ramek szczegółów wewnętrznych. Dodatkowo Spring
(`StompSubProtocolHandler`) przy każdym odrzuconym SUBSCRIBE/SEND loguje ERROR „Failed to send message to MessageChannel
...” (poziom zaszyty w kodzie Springa, nie do zmiany konfiguracją); `ExpectedStompRejectionLogFilter` (logback
`turboFilter` w `logback-spring.xml`) odrzuca WYŁĄCZNIE ten duplikat, gdy kończy się stałym komunikatem odrzucenia
autoryzacji — odrzucenie pozostaje widoczne jako WARN interceptora (1/10 s na powód) i licznik `ws.stomp.rejected` (świadoma utrata: `sessionId` nie jest już logowany przy każdym odrzuceniu, tylko przy próbkowanym WARN);
pozostałe błędy tego loggera nie są ruszane. Testy kontraktowe: `StompSubscribeAuthorizationE2ETest` (po jednym przypadku
na kod, surowe ramki STOMP), `StompErrorCodeHandlerTest`.

**Życie sesji WS a życie tokenu (BE-233).** Principal jest ustawiany raz, przy CONNECT, więc sesja żyła do rozłączenia
niezależnie od ważności tokenu. Teraz:

- **Blacklista JWT, znacznik „unieważnione od” i status tenanta przy CONNECT/STOMP** (`WebSocketAuthInterceptor`; te same
  warunki co `JwtAuthFilter` dla HTTP): token z blacklisty (`TokenBlacklistService`), wystawiony PRZED znacznikiem
  (`TokenRevocationService`, BE-249) albo użytkownika `INACTIVE` tenanta (`TenantStatusGate`) = ERROR `WS_TOKEN_INVALID`
  (FE: jedna próba refresh, po logout/dezaktywacji refresh się nie powiedzie -> `SESSION_EXPIRED`, brak pętli).
  Redis/baza niedostępne = fail-closed, ERROR `WS_INTERNAL` (FE: reconnect z backoffem). Bez nowego kodu błędu (kontrakt
  z FE-173: `WS_TOKEN_INVALID` / `WS_TOKEN_EXPIRED`). Metryka `ws.connect.rejected{code}` liczy każde odrzucenie (alert na
  martwy Redis niezależny od logów: przyrost `code="WS_INTERNAL"`). Po `register` sprawdzenie jest powtarzane (wyścig z
  logoutem); `register` zwracający `null` (rozłączenie wyprzedziło CONNECT, tombstone) nie psuje CONNECT.
- **Rejestr sesji po `userId` i po sesji logowania** (`WebSocketSessionRegistry`, lokalny per instancja; wpis `Entry` przy
  CONNECT niesie claim `sid`, usunięcie przy `SessionDisconnectEvent`). Gauge `ws.sessions.active` (bez tagów),
  `ws.sessions.tombstones`, licznik `ws.sessions.tombstone.dropped{reason=capacity|register_refused}` (przy nasyceniu
  limitu 10 000 wypada NAJSTARSZY tombstone; `restoreForRetry` sprawdza tombstone i nie wskrzesza rozłączonej sesji).
- **Sesja logowania (`sid`, BE-249, migracja V152).** Rodzina refresh tokenów (`refresh_token.session_id`): login zakłada
  nową, rotacja ją dziedziczy, claim `sid` trafia do każdego access tokenu rodziny i do `Entry`. Dzięki temu `logout`
  zamyka sesje WS TEGO urządzenia (także gdy sesja WS powstała starszym access tokenem sprzed odświeżenia), a `logoutAll`
  wszystkie. `sid` ustala `AuthServiceImpl#identifyCaller`: z podpisanego access tokenu, a gdy go brak (token sprzed BE-249
  lub wygasły) — z rodziny przekazanego refresh tokenu, WYŁĄCZNIE gdy należy do tego samego użytkownika; gdy nie da się
  ustalić — zamykane są sesje wszystkich urządzeń (bezpieczniej niż zostawić sesję wylogowanego). Wpisy rejestru BEZ `sid`
  (token sprzed BE-249) są zamykane przy każdym zamknięciu per `sid` (jednorazowy nadmiar zamknięć w oknie wdrożenia).
- **Znacznik „unieważnione od” (`TokenRevocationService`, BE-249, W2).** Zamknięcie sesji nie unieważnia tokenu, więc po
  zdarzeniu zapisujemy w Redis czas zdarzenia (epoch sekundy, czas COMMITU, TTL = TTL access tokenu + 1 min):
  `ws:revoked-since:{userId}` (dezaktywacja, zmiana roli, reset hasła, `logoutAll`) albo `ws:revoked-since:sid:{sid}`
  (logout jednego urządzenia; hasła: inne urządzenia). Odrzucany jest token z `iat` STARSZYM niż znacznik (porównanie w
  sekundach, `iat < znacznik`; token z tej samej sekundy przed zdarzeniem przechodzi — okno do 1 s, a znany access token jest
  też blacklistowany po skrócie); nowy token po ponownym logowaniu/refreshu działa. Jeden `MGET` na sprawdzenie (na ścieżce HTTP razem z wpisem blacklisty JWT). Awaria
  Redis na ścieżce HTTP zachowuje się TAK SAMO jak awaria blacklisty (wyjątek w `try` `JwtAuthFilter` = brak
  uwierzytelnienia = 401), CONNECT jest fail-closed (`WS_INTERNAL`); zapis znacznika nigdy nie rzuca (logout nie może
  zawieść przez Redis) — przy awarii zapisu stary token żyje do `exp`.
- **Bramka statusu tenanta (`TenantStatusGate`, BE-249).** `login` (po weryfikacji hasła), `refresh`, CONNECT i
  `JwtAuthFilter` pytają jedną bramkę: lokalny cache Caffeine, TTL 30 s (`tenant.status-gate.ttl`), czyta tylko kolumnę
  `status`; `INACTIVE` blokuje (SUSPENDED i nieznany tenant NIE blokują: SUSPENDED jest w modelu tylko statusem informacyjnym — alert w panelu admina — bez zdefiniowanej semantyki dostępu; koperta `CLOSE_TENANT` unieważnia wpis bramki na każdej instancji od razu) (403 `DisabledException` w login/refresh, brak uwierzytelnienia w filtrze, `WS_TOKEN_INVALID`
  w CONNECT); SUPER_ADMIN (bez tenanta) pomijany bez odczytu. `updateTenant`/`deactivateTenant` unieważniają wpis na własnej
  instancji (przed i po commicie), pozostałe instancje po najwyżej TTL; reaktywacja działa tak samo. Koszt w filtrze HTTP:
  wyszukanie w mapie, odczyt z bazy raz na tenant na TTL na instancję.
- **Zamykanie sesji na WSZYSTKICH instancjach** (`WebSocketSessionTerminator` -> `WebSocketSessionTerminatorImpl`): po
  commicie transakcji przekazuje JEDNO zadanie do ograniczonego executora (`websocket.session.control.publish-threads`/
  `publish-queue-capacity`; wątek żądania i transakcja nie czekają na Redis, W4), które w tej kolejności: zamyka sesje
  lokalnie (działa bez Redis), zapisuje znacznik (monotonicznie: skrypt Lua „tylko jeśli większy”, kolejność zapisów nie
  cofa znacznika), ZNOWU zamyka lokalnie (sesja otwarta tym samym tokenem między pierwszym zamknięciem a znacznikiem),
  publikuje kopertę na kanał Redis `cc:ws:session-control:<env>`
  (`WebSocketSessionControlBus`, wzorzec BE-175/BE-178). Kroki są izolowane (awaria jednego nie pomija następnych); przy
  nasyconym executorze zamykane są tylko sesje lokalne (znacznik i koperta pomijane, licznik
  `ws.session.control.async.rejected`). Typy kopert: `CLOSE_USER`, `CLOSE_SESSION {sid}` (logout urządzenia),
  `CLOSE_USER_EXCEPT_SESSION {sid}` (zmiana hasła: pozostałe urządzenia), `CLOSE_TENANT`. Odbiorca dopasowuje PARĘ
  tenant/user do principala sesji (obcy tenant = nic nie zamyka). Wywołania: `AuthServiceImpl.logout/logoutAll/
  forcePasswordReset/changePassword`, `AdminUserServiceImpl.updateUser` (zmiana roli, `active=false`) / `deleteUser` /
  `forcePasswordReset`, `UserServiceImpl.deleteUser`, `TenantServiceImpl.deactivateTenant` oraz `updateTenant` ze statusem
  INACTIVE. Samodzielna zmiana hasła (`changePassword`) wylogowuje POZOSTAŁE urządzenia (refresh tokeny, sesje WS, znaczniki
  per `sid`), bieżące dostaje nową parę tokenów w tej samej sesji logowania.
- **HMAC kopert (BE-242/BE-249).** Wszystkie koperty `cc:ws:*` (fan-out i sterowanie sesjami) niosą pole `sig`
  (`WebSocketChannelSigner`, HMAC-SHA256, base64url): jeden wspólny sekret `WEBSOCKET_HMAC_SECRET`, nazwa kanału i wszystkie
  pola (w tym `ts`) w podpisanych danych, porównanie w stałym czasie, okno świeżości 5 min. Rotacja: sekret bieżący +
  opcjonalny `WEBSOCKET_HMAC_PREVIOUS_SECRET` (podpisujemy zawsze bieżącym). Tryb przejściowy
  `WEBSOCKET_HMAC_ACCEPT_UNSIGNED` akceptuje koperty bez podpisu (zły podpis zawsze odrzucany). Na profilu `prod` sekret
  jest wymagany (`websocket.hmac.required=true`, min. 32 bajty — twarda podłoga niezależna od konfiguracji; okno świeżości
  ma górną granicę 15 min; inaczej start kończy się błędem), poza prod podpisywanie jest wyłączone przy braku sekretu.
  Ochrona przed powtórką: pamięć ostatnich podpisów (`WebSocketReplayGuard`, drop `reason=replay`) oraz `Entry.registeredAt`
  — zamknięcie z koperty obejmuje tylko sesje zarejestrowane do `ts` koperty + `replay-tolerance` (5 s), więc powtórzona
  koperta nie zamknie sesji powstałych po ponownym logowaniu/reaktywacji. Gauge `ws.channel.accept_unsigned` = 1 przy
  włączonym trybie przejściowym (alarm). Metryki: `ws.channel.signature.rejected{channel,reason}` (`bad_signature`,
  `missing_signature`, `stale_signature`), `ws.channel.signature.unsigned.accepted{channel}`; odrzucenie liczy się też w
  `ws.fanout.dropped` / `ws.session.control.dropped`. Kanał wtyczek (BE-245) użyje tego samego komponentu później.
  Operacyjnie (generowanie, rotacja, Redis ACL): `DEPLOYMENT.md`, sekcja „Kanały Redis cc:ws:*”.
- **Zamknięcie** = ramka `ERROR` z `code` (`WebSocketSessionCloser` wysyła ją przez `clientOutboundChannel`; Spring zamyka
  transport po wychodzącym ERROR): `WS_TOKEN_INVALID` dla logout/dezaktywacji/zmiany roli/resetu i zmiany hasła/dezaktywacji
  tenanta (FE odświeża token: po zmianie roli dostaje token z nową rolą i łączy się ponownie, po logout/dezaktywacji
  refresh jest odrzucony), `WS_TOKEN_EXPIRED` dla terminu życia. Treść ramki ogólna, bez powodu i identyfikatorów.
- **Ponowienia zamknięcia.** Zamknięcie, którego ramka nie weszła do `clientOutboundChannel`, wraca do rejestru z terminem
  `min(5 s * 2^n, 60 s)` (`websocket.session.close-retry-base`/`close-retry-max`), po `close-max-attempts` (10) sesja jest
  NIE porzucana (fail-open): ponawianie trwa co `close-retry-max`, a `ws.sessions.close.abandoned{reason}` rośnie przy każdej
  kolejnej porażce jako alarm (+ zagregowany WARN na cykl), obok `ws.sessions.close.failures`.
- **Maksymalny czas życia sesji**: termin = wcześniejszy z `exp` tokenu z CONNECT i twardego limitu; jeden współdzielony
  `@Scheduled` (bez ShedLock — każda instancja zamyka SWOJE sesje) co `websocket.session.sweep-interval-ms`; metryki
  sweepu: `ws.sessions.sweep.duration` (timer), `ws.sessions.sweep.expired` (liczba wygasłych w cyklu), `ws.sessions.sweep.errors`.
  Konfiguracja `websocket.session.*` (`WEBSOCKET_SESSION_MAX_LIFETIME` domyślnie PT12H, `..._CLOSE_AT_TOKEN_EXPIRY`
  true, `..._TOKEN_EXPIRY_GRACE` PT0S, `..._CLOSE_JITTER` PT30S, `..._SWEEP_INTERVAL_MS` 5000) oraz
  `websocket.session.control.*` (`WEBSOCKET_SESSION_CONTROL_ENABLED`, `..._CHANNEL`, `WEBSOCKET_SESSION_ENV` — na prod
  WYMAGANA jawnie, bez wartości domyślnej, `..._INSTANCE_ID`).
- Ograniczenia: utrata koperty (Redis down) zostawia sesje INNYCH instancji do `exp` tokenu / limitu; tokeny wystawione
  przed BE-249 nie mają `sid`, więc per-urządzeniowy znacznik ich nie obejmuje (do `exp`, max TTL access tokenu); zapis
  znacznika przy martwym Redis jest pomijany (licznik `auth.token.revocation.mark.failures`).

**Heartbeat STOMP serwera (BE-274, warunek FE-155).** `WebSocketConfig` włącza heartbeat SimpleBrokera: CONNECTED zwraca
`heart-beat:10000,30000` (`sx` = serwer wysyła co 10 s, `sy` = serwer oczekuje od klienta co 30 s). Konfiguracja
`websocket.heartbeat.*`: `WEBSOCKET_HEARTBEAT_SERVER_OUTGOING_MS` (10000), `WEBSOCKET_HEARTBEAT_SERVER_INCOMING_MS` (30000),
`0` wyłącza dany kierunek, oba `0` = brak heartbeatu (i brak schedulera).
Heartbeat obsługuje dedykowany `ThreadPoolTaskScheduler` (`wsHeartbeatTaskScheduler`, 1 wątek `cc-ws-heartbeat-*`, izolacja od `messageBrokerTaskScheduler`/SockJS i od `taskScheduler` aplikacji, koszt: 1 wątek; zamykany przez `shutdownNow()`) zadeklarowany
z `autowireCandidate=false` - nie zmienia wstrzykiwania `TaskScheduler` (IVR, sweeper obecności) i jest przekazywany do brokera
jawnie.

- **Negocjacja** (klient `heart-beat:cx,cy`; w @stomp/stompjs `cx` = `heartbeatOutgoing`, `cy` = `heartbeatIncoming`):
  serwer->klient co `max(cy, sx)`, klient->serwer co `max(cx, sy)`; kierunek jest aktywny tylko gdy OBIE strony podały >0.
  Zadanie brokera tyka co `min(sx, sy)` (10 s). Uwaga na zachowanie Springa 6.1: po wysłaniu heartbeatu nie odświeża
  znacznika zapisu, więc w bezczynności heartbeat idzie co TICK (10 s), a nie co negocjowane `max(cy, sx)` - klient dostaje ramki
  częściej niż prosił (bezpieczne); pierwszy heartbeat nie wcześniej niż `max(cy, sx)` po CONNECT.
- **Brak heartbeatów klienta**: gdy klient podał `cx>0` i milczy dłużej niż `3 x max(cx, sy)` (domyślnie 90 s; wykrycie
  do kolejnego ticku, max ok. +10 s), broker usuwa subskrypcje i serwer wysyła ERROR `message:Session closed.`
  `code:WS_INTERNAL`, po czym zamyka transport `1002` z `reason=WS_INTERNAL` (brak kodu w `WsCloseReasonRegistry` ->
  ścieżka `WS_INTERNAL`; FE: reconnect z backoffem). **Obserwowalność**: licznik `ws.heartbeat.timeout` (bez tagów) rośnie przy każdym takim zamknięciu (rozpoznanie: ERROR `Session closed.` bez `code` w `StompErrorCodeHandler`, dopasowanie dokładne) i jest log INFO z sessionId (max 1 / 10 s; sufiks „; N more suppressed” tylko gdy N > 0; licznik liczy każde zdarzenie). SessionId nie ma w ramce ERROR (Spring buduje ją od zera z DISCONNECT_ACK), więc `StompErrorCodeHandler.outboundSessionInterceptor()` (`ExecutorChannelInterceptor` na kanale wyjściowym, rejestrowany w `WebSocketConfig.configureClientOutboundChannel`) udostępnia id przez ThreadLocal na czas obsługi wiadomości (BE-275); ten sam id trafia do `WsCloseReasonRegistry` (stos, bo zagnieżdżona obsługa na tym samym wątku nie dziedziczy ani nie kasuje id zewnętrznej wiadomości). Gdy id nie da się ustalić, log pokazuje „Session unknown” (bez NPE, rejestr ignoruje null). Licznik rośnie też dla DISCONNECT BEZ `receipt` od klientów innych niż stompjs (Spring odpowiada wtedy tym samym ERROR „Session closed.”; stompjs zawsze wysyła `receipt`); przy starcie WARN, gdy `server-incoming-ms` w (0, 15000). Klient z `cx=0` nigdy nie jest zamykany z tego powodu. Ramka heartbeat od klienta
  (`\n`) przechodzi przez `StompDestinationAuthorizationInterceptor` (dopuszczony wyjątek) i odświeża czas odczytu.
  Heartbeat nie jest obecnością: obecność agenta nadal odświeża tylko `/app/ping` (BE-210); martwa sesja bez heartbeatu jest
  zamykana i wtedy `SessionDisconnectEvent` czyści rejestry (`WebSocketSessionRegistry`, presence).
- **Wymagania dla klienta (FE-155)**: `HEARTBEAT_OUTGOING_MS` = **30000** (>= `sy`; niższe zostanie podniesione do `sy`, `0` wyłącza
  kontrolę ciszy po stronie serwera) i `HEARTBEAT_INCOMING_MS` = **10000** (>= `sx`; klient uznaje połączenie za martwe po 3 x
  max(incoming, sx) = 30 s). Klient MUSI faktycznie wysyłać heartbeaty co `HEARTBEAT_OUTGOING_MS`, inaczej serwer zamknie sesję po
  90 s. Dlaczego `sy`=30 s: Chrome „intensive throttling” w ukrytej karcie (po ok. 5 min) ogranicza timery do ok. 1/min, więc
  heartbeat klienta co 20 s mógłby przychodzić co ~60 s, a przy progu 3x20 = 60 s serwer zamykałby sesje agentów z aplikacją
  w tle; przy 3x30 = 90 s jest zapas.
- **Proxy**: `proxy_read_timeout`/`proxy_send_timeout` dla `/ws` (obejmuje `/ws-native`) musi być > najdłuższy interwał
  ciszy (30 s); `nginx/nginx-local-demo.conf` ma 3600 s - OK. Przy własnym ingressie/LB ustaw idle timeout > 90 s (np. 120 s).
- Testy: `StompHeartbeatE2ETest` (surowy klient WS, skrócone wartości 200/300 ms): CONNECTED z `heart-beat`, ramki `\n`,
  negocjacja, zamknięcie milczącego klienta, podtrzymanie sesji heartbeatami klienta, dedykowany scheduler, licznik `ws.heartbeat.timeout`; `WebSocketProdConfigurationTest` (domyślne 10000/30000, ostrzeżenie dla zbyt niskiego `sy`).

---

## 3. Multi-tenancy

### 3.1 TenantContext

`security/TenantContext.java` – `InheritableThreadLocal<UUID>` dla `tenantId`,
`userId`, `tenantName`, `userRole`. Ustawiany przez `TenantFilter` na początku
żądania HTTP, **czyszczony w `finally`** (zapobiega cross-tenant leakage przy
reużyciu wątków z puli).

API:
- `getTenantId()` / `getUserId()` – rzuca `IllegalStateException` gdy nie ustawiono
- `getTenantIdOrNull()` / `getUserIdOrNull()` – bezpieczne dla anonimowych żądań
- `snapshot()` → `Snapshot` (record, immutable) – do propagacji między wątkami
- `restore(Snapshot)` – przywraca kontekst w wątku roboczym
- `clear()` – **obowiązkowe** w `finally` po `restore()`

### 3.2 Wzorzec propagacji do @Async / RabbitMQ listenerów

```java
// Wątek wywołujący (HTTP):
TenantContext.Snapshot snapshot = TenantContext.snapshot();
asyncExecutor.execute(() -> {
    TenantContext.restore(snapshot);
    try {
        doAsyncWork();
    } finally {
        TenantContext.clear();
    }
});
```

**Uwaga:** serwisy konsumujące z RabbitMQ (`@RabbitListener`) działają w wątkach
**niepowiązanych** z HTTP – `TenantContext` nie jest tam ustawiony automatycznie.
Te serwisy muszą jawnie wywołać `TenantContext.setTenantId(...)` (np. na podstawie
`tenantId` z payloadu eventu) i wyczyścić w `finally`
(`TenantAwareConsumer` – bazowa klasa pomocnicza dla takich konsumentów).
`infrastructure/aspect/CrossTenantAspect` celowo **wyklucza** pakiet
`domain.websocket` z monitoringu, bo te klasy działają w wątkach RabbitMQ bez
`TenantContext`.

### 3.3 TenantAwareRepository i RLS

`domain/repository/TenantAwareRepository.java` – klasa bazowa dla repozytoriów:

- `setTenantContextInDb()` – `SELECT set_tenant_context(CAST(:tenantId AS uuid))`
  (musi być wywołane w ramach `@Transactional`, bo `set_config(..., TRUE)` jest
  per-transakcja)
- `assertSameTenant(entityTenantId, resourceId)` – rzuca `CrossTenantAccessException`
  (HTTP 403) gdy `tenant_id` encji ≠ `TenantContext.getTenantId()`
- `denyAccess(resourceId)` – jawna odmowa (gdy zasób istnieje, ale innego tenanta)

### 3.4 PostgreSQL RLS

- Funkcja `set_tenant_context(uuid)` (V023) – `set_config('app.current_tenant_id', ..., TRUE)`
  (ustawienie **lokalne dla transakcji**, resetowane po COMMIT/ROLLBACK)
- Polityki RLS (V012, rozszerzane w późniejszych migracjach) – wzorzec:
  ```sql
  CREATE POLICY pol_<table>_select ON <table>
      FOR SELECT
      USING (tenant_id = current_setting('app.current_tenant_id', TRUE)::UUID);
  ```
  Tabele z RLS: `customer`, `contact`, `campaign`, `queue`, `app_user`, `ivr_tree`,
  `email_message`, `social_message`, `social_integration`, `audit_log` (+ dalsze w
  V032, V041, V042, V069-V072 dla nowych modułów).

RLS jest **drugą linią obrony** – `assertSameTenant()` w warstwie aplikacji jest
pierwszą (chroni przed błędami logiki przed wysłaniem zapytania do DB).

---

## 4. Wzorce i konwencje

### 4.1 GlobalExceptionHandler (RFC 7807)

`api/GlobalExceptionHandler.java` – `@RestControllerAdvice`, wszystkie błędy w
formacie `ProblemDetail`:

```json
{
  "type": "https://contactcenter.io/errors/{error-code}",
  "title": "...",
  "status": 422,
  "detail": "...",
  "timestamp": "2026-06-12T10:00:00Z",
  "errors": { "field": "message" }
}
```

| Wyjątek | HTTP | Uwagi |
|---|---|---|
| `MethodArgumentNotValidException` (@Valid) | 422 | mapa field→message; BE-273: **każde** naruszenie body daje to samo 422, także gdy Spring zgłasza je jako `HandlerMethodValidationException`/`ConstraintViolationException` (np. `List<@Valid X>`, constraint na innym parametrze); przy naruszeniu body i parametru naraz wygrywa 422 |
| `ConstraintViolationException` (@RequestParam/@PathVariable, kontroler z `@Validated`) | 400 | `type` `validation-failed`; `errors` = nazwa parametru HTTP → komunikat (BE-272) |
| `HandlerMethodValidationException` (constraint na parametrze, kontroler bez `@Validated`; m.in. `ReportsController`, `AdminMetricsController` – `days`/`weeks`) | 400 | ten sam `type` `validation-failed` i kształt co wyżej; od BE-272 (wcześniej `validation-error`) – zmiana kontraktu API |
| `CrossTenantAccessException` | 403 | komunikat generyczny – nie ujawnia istnienia zasobu |
| `AccessDeniedException` (Spring Security) | 403 | |
| `BadCredentialsException` | 401 | |
| `DisabledException` | 403 | konto nieaktywne |
| `AuthService.InvalidTokenException` | 401 | refresh token |
| `RateLimitExceededException` | 429 | `Retry-After: 900` |
| `ResourceLimitExceededException` | 422 | limity tenanta (agenci/kolejki/kampanie) |
| `ResourceNotFoundException` / `EntityNotFoundException` | 404 | |
| `ObjectOptimisticLockingFailureException` | 409 | `@Version` konflikt |
| `MethodArgumentTypeMismatchException` | 400 | np. UUID zamiast string |
| `RoutingRuleConflictException` | 409 | `collidingRuleIds` |
| `DataIntegrityViolationException` | 409 | fallback dla trigger `routing_rule_collision` |
| `ConflictException` / `InvalidOperationException` | 409 | konflikty stanu domeny |
| `TemplateRenderException` | 422 | `missingVariables` |
| `TelephonyAdapter.TelephonyException` | 404 | sesja połączenia nie istnieje |
| `UnsupportedOperationException` | 501 | operacja nieobsługiwana przez adapter |
| `TwilioApiException` / `AiSummaryGenerationException` | 502 | błąd usługi zewnętrznej |
| `AiConfigNotFoundException` | 422 | brak konfiguracji AI tenanta |
| `Exception` (catch-all) | 500 | bez szczegółów w odpowiedzi |

### 4.2 DTO i mapowanie

- DTO jako `record` w pakietach `api/<moduł>/dto/`
- Walidacja przez Jakarta Bean Validation (`@NotNull`, `@Pattern`, `@Email`...)
  na rekordach DTO + `@Valid` w kontrolerach
- Brak generycznego mappera (MapStruct) – mapowanie ręczne w serwisach/kontrolerach
  (konstruktory DTO / statyczne fabryki `XxxResponse.from(entity)`)

### 4.3 Paginacja – PagedResponse<T>

`api/PagedResponse.java` – generyczny wrapper nad Spring Data `Page<T>`:

```json
{
  "content": [...],
  "page": 0, "size": 20,
  "totalElements": 150, "totalPages": 8,
  "first": true, "last": false
}
```

Globalny limit: `spring.data.web.pageable.max-page-size: 100`,
`default-page-size: 20` (application.yml).

### 4.4 Audyt (`@Audited` + `AuditAspect`)

Metody serwisów oznaczone `@Audited(entityType="USER", captureOldValue=true)` są
przechwytywane przez `infrastructure/aspect/AuditAspect`:

1. (opcjonalnie) `EntityManager.find()` – stary stan (`old_value`), z L1 cache gdy
   możliwe (mapowanie `entityType` → klasa JPA w `ENTITY_CLASS_MAP`)
2. wykonanie metody biznesowej
3. serializacja `new_value` (JSON, bez pól: `password`, `passwordHash`, `mfaSecret`,
   `token`, `refreshToken`)
4. `AuditLogService.publish(AuditLogEvent)` → exchange `cc.audit` → `AuditLogConsumer`
   → INSERT do `audit_log`

Błędy audytu nie przerywają operacji biznesowej (logowane jako WARN/ERROR).

`@Audited(detailParams = {...})`: `new_value` zawiera wyłącznie wskazane parametry typu UUID, a wynik metody
nie jest serializowany. Użyte w `EMAIL_EML_DOWNLOADED` (BE-199: pobranie EML, `contactId` + `messageId`,
bez presigned URL). Wpis powstaje tylko, gdy metoda zakończy się sukcesem.

### 4.5 Optimistic locking

Encje z `@Version` (np. `Campaign`, `Queue`) – konflikt równoczesnej edycji →
`ObjectOptimisticLockingFailureException` → HTTP 409 (klient odświeża i ponawia).

### 4.6 Zadania cykliczne i blokady rozproszone (ShedLock, BE-171/BE-172)

Przy więcej niż jednej instancji backendu każda metoda `@Scheduled` uruchomiłaby się na każdej instancji.
Joby singletonowe są serializowane przez **ShedLock** (`shedlock-spring` + `shedlock-provider-jdbc-template`,
wersja w property `shedlock.version` w `backend/pom.xml`), tabela platformowa `shedlock` (migracja V149, bez RLS i
`tenant_id`, GRANT DML dla `app_user`).

> **Bramka wdrożeniowa (twarda): więcej niż 1 replika backendu dopiero po BE-175 (broker WebSocket współdzielony)
> i BE-179 (stan lokalny cache).** WebSocket używa dziś wbudowanego `SimpleBroker` w pamięci JVM
> (`WebSocketConfig`, `enableSimpleBroker`): zdarzenie opublikowane na jednej replice trafia tylko do sesji
> podłączonych do TEJ repliki. Przed ShedLock każda replika publikowała do własnych subskrybentów (poprawnie); po
> ShedLock publikuje tylko zwycięzca blokady, więc sesje na pozostałych replikach przestają dostawać zdarzenia.
> Joby publikujące WS bezpośrednio przez `SimpleBroker` i objęte tą bramką: `SupervisorMetricsService#broadcastMetrics`
> (metryki RT - supervisorzy na replice-przegranej nie dostają ich wcale), `WaitTimeEstimationServiceImpl#broadcastWaitTimeUpdates`
> (EWT + lokalny `lastKnownAgentCounts`, BE-179) oraz `ContactAssignmentMonitor#checkStaleAssignments` (ponowne
> `CONTACT_ASSIGNED` do agenta, którego sesja WS jest na innej replice, nie dotrze, a licznik prób w Redis rośnie ->
> reset kontaktu do QUEUED mimo żywej sesji). Pośrednio (zdarzenie przez RabbitMQ do konsumenta WS, który też
> wypuszcza je przez własny `SimpleBroker`): `AgentBreakActivator`, `AgentPresenceSweeper`. Do czasu BE-175/BE-179
> produkcja i compose zostają przy JEDNEJ instancji.
>
> **Status (2026-11-14):** część WebSocket bramki zamknięta przez BE-175 (fan-out Redis do lokalnego brokera każdej
> repliki, §4.8); BE-179 gotowy. BE-175 i BE-230 (wyłączność agenta: routing PHONE, dialer, dwie kolejki, manual dialer, pod blokadą per agent) są
> zrobione, więc bramka >1 repliki jest zamknięta. Pozostałe okna (bramka callbacku bez rezerwacji, outbound agenta i
> transfer bezpośredni poza blokadą, §4.6) nie zależą od liczby replik - występują też przy jednej instancji - i są
> opisane jako follow-upy BE-230b-d (nazwy robocze; finalne numery nada aktualizacja TASKS).

**Konfiguracja** (`infrastructure/config/ShedLockConfig.java`):

- `JdbcTemplateLockProvider` z `usingDbTime()` opakowany w `MeteredLockProvider` (BE-228, metryki: sekcja „Obserwowalność
  blokad (BE-228)” niżej) - czas blokady liczy zegar bazy (UTC), więc rozjazd zegarów instancji nie
  skraca ani nie wydłuża blokady. Kolumny `shedlock.lock_until/locked_at` są celowo `TIMESTAMP` bez strefy
  (provider zapisuje `timezone('utc', CURRENT_TIMESTAMP)`) - nie zmieniać typów.
- `@EnableSchedulerLock(interceptMode = PROXY_METHOD, order = HIGHEST_PRECEDENCE, proxyTargetClass = true)`:
  advisor AOP wokół metody z `@SchedulerLock`, **najbardziej zewnętrzny** (blokada przed otwarciem `@Transactional`
  joba; provider sam używa `REQUIRES_NEW`). Skutek uboczny `PROXY_METHOD`: **bezpośrednie wywołanie metody z
  `@SchedulerLock` na beanie Springa też jest blokowane** (pominięte, gdy blokada jest trzymana lub trwa
  `lockAtLeastFor`); na obiekcie z `new` (testy jednostkowe) blokady nie ma. Testy integracyjne wołające joby przez
  beana muszą to uwzględnić (czyścić `DELETE FROM shedlock WHERE name LIKE ...`).
- Bean `LockingTaskExecutor` do blokad programowych (polling e-mail per skrzynka).
- Scheduling w testach: pełny kontekst `@SpringBootTest` nie jest dziś uruchamiany (`ContactCenterApplicationIT` nie
  jest wykonywany przez surefire); testy jobów budują małe konteksty (`ShedLockTestInstance`) z prawdziwym
  providerem i `@EnableScheduling`. Profil `test` nie wyłącza schedulingu - nie ma potrzeby, bo nie ładuje całej aplikacji.

**Konwencja nazw:** `<Klasa>_<metoda>` (kolumna `name` to VARCHAR(64)); wyjątek: `EmailPolling_pollInbox_<tenantId>`
(59 znaków). Test `SchedulerLockCoverageTest` pilnuje konwencji, unikalności, `lockAtLeastFor <= lockAtMostFor` i tego,
że KAŻDA metoda `@Scheduled` ma blokadę albo wpis na liście wyjątków i wiersz w tabeli poniżej.

**Dobór `lockAtMostFor` / `lockAtLeastFor`:**

- `lockAtMostFor` to bezpiecznik na wypadek padniętej instancji, a nie limit czasu pracy: musi być dłuższy niż realny
  maksymalny przebieg (inaczej drugi węzeł wejdzie w trakcie), ale nie tak długi, by po awarii joby długo stały.
  Joby cron (raz dziennie): `atMost` 30 min - 2 h; krótkie interwały: 2-3x interwał, ETL i polling e-mail dłużej
  (cykl ETL to do 100 tys. wierszy, IMAP + S3 trwa minuty).
- `lockAtLeastFor` ogranicza częstotliwość między instancjami (dwie instancje w przesuniętych fazach nie dadzą 2x na
  interwał) i chroni cron przed rozjazdem zegarów JVM między węzłami (cron liczy zegar JVM, blokada zegar bazy; węzeł z zegarem +2 min odpaliłby job po wygaśnięciu krótkiego `atLeast` jeszcze raz) - dla cronów dziennych **10 min**, bo przy jednym przebiegu na dobę nic to nie kosztuje. **Przy `fixedDelay` nie może zablokować
  własnego następnego przebiegu:** kolejny start tej samej instancji następuje po `interwał + czas pracy`, więc
  `lockAtLeastFor < interwał` jest bezpieczne. Przyjęto **~0,8x interwału** (a nie 0,5x z tickietu): przy 0,5x dwie
  instancje w przeciwfazie wykonują job co 0,5 interwału (2x na interwał), przy 0,8x co >= 0,8 interwału; margines 0,2
  absorbuje różnicę zegara JVM vs baza. `lockAtLeastFor == interwał` jest NIEbezpieczne (job o czasie pracy bliskim 0
  i zegar bazy przed zegarem JVM -> instancja pominęłaby własny przebieg). Dla `fixedRate` (SupervisorMetrics, 5 s)
  przyjęto 3 s.
- Interwał ETL ma jedną nazwę env **`ETL_SYNC_FIXED_DELAY_MS`** (`etl.sync.fixed-delay-ms`); stara nazwa `ETL_SYNC_DELAY_MS` działa jako fallback (`${ETL_SYNC_FIXED_DELAY_MS:${ETL_SYNC_DELAY_MS:60000}}` w `application.yml`, `-dev`, `-prod`). Test `SchedulerLockCoverageTest#lockAtLeastForIsBelowTheInterval` sprawdza, że dla domyślnych interwałów (profile base/dev/prod) `lockAtLeastFor < interwał`.
- Wartości dla interwałów konfigurowalnych idą przez placeholdery z domyślnymi (`${shedlock.etl.at-most-for:PT10M}`
  itd.; klucze w tabeli). **Obniżenie interwału joba (env/property) poniżej domyślnego WYMAGA obniżenia odpowiedniego `shedlock.<job>.at-least-for` (np. `SHEDLOCK_ETL_AT_LEAST_FOR`) - inaczej blokada po cichu spowolni job do kadencji `at-least`; nie ma automatycznej walidacji dla wartości z env, tylko dla domyślnych** (np. dev:
  `agent.breaks.activator.interval-ms=10000` ma `shedlock.break-activator.at-least-for=PT8S` w `application-dev.yml`);
  podwyższenie interwału nie wymaga zmian.
- Wygaśnięcie blokady w trakcie przebiegu nie zwalnia z idempotencji (kolumna „Idempotencja" poniżej).
  `unlock()` wykonuje `... WHERE name = ? AND locked_by = ?`, więc instancja z wygasłą blokadą NIE zwolni blokady
  przejętej przez inny węzeł, o ile `locked_by` obu jest różne: stąd `locked_by = host:pid:uuid` (uuid na start JVM;
  domyślny hostname nie odróżniałby dwóch JVM na jednym hoście). `lockAtMostFor` nadal ma być zapasowe, a nie robocze.
- Cron raz dziennie + awaria instancji w trakcie przebiegu = przebieg tego dnia przepada (inne instancje już go
  pominęły); nadrabia go następny dzień. Bez ShedLock każda instancja wykonałaby job - tu świadomie wybieramy
  pojedynczy przebieg.
- Rolling deploy: instancje starej wersji (bez ShedLock) nie biorą blokad - w oknie wdrożenia joby mogą wykonać się
  podwójnie; przed wdrożeniem V149 musi być zastosowana.

**Klasyfikacja WSZYSTKICH metod `@Scheduled`** (weryfikacja: `grep -rnE '^\s*@Scheduled\b' backend/app/src/main` = 30 wierszy
tabeli). S = singleton globalny (ShedLock), I = per instancja (bez blokady, świadomie), T = shardowalny per
tenant/kampania/kolejka (BE-173, zrealizowane: blokada per kampania/kolejka wewnątrz przebiegu, patrz „Dialer i routing" niżej). Podsumowanie: **S = 26, I = 2, T = 2**.

| # | Metoda | Harmonogram | Kl. | Blokada / klucze property | atMost / atLeast | Idempotencja przy wygaśnięciu blokady w trakcie przebiegu | Stan |
|---|--------|-------------|-----|---------------------------|------------------|-----------------------------------------------------------|------|
| 1 | `RecordingRetentionJob#runRetentionJob` | cron 02:00 UTC | S | `RecordingRetentionJob_runRetentionJob` | PT2H / PT10M | Usuwanie nagrań po progu: drugi przebieg nie znajdzie już wyczyszczonych `recording_url`; DELETE obiektu S3 idempotentny | zrealizowane (BE-171) |
| 2 | `RefreshTokenCleanupJob#run` | cron 03:30 UTC | S | `RefreshTokenCleanupJob_run` | PT30M / PT10M | Pojedynczy `DELETE ... WHERE wygasły/odwołany` - bezpieczny | zrealizowane (BE-171) |
| 3 | `PendingAttachmentSweepJob#runSweep` | cron 02:30 UTC | S | `PendingAttachmentSweepJob_runSweep` | PT1H / PT10M | Re-sprawdza referencje przed usunięciem, DELETE S3 idempotentny; domyślnie dry-run | zrealizowane (BE-171) |
| 4 | `CampaignArchiveJob#run` | cron 04:00 UTC | S | `CampaignArchiveJob_run` | PT1H / PT10M | Funkcja SQL `archive_completed_campaign_contacts()` idempotentna (V015); job domyślnie wyłączony. Odczyt `cron_log` „najnowszy wpis" patrz `CampaignArchiveJobRepository` | zrealizowane (BE-171) |
| 5 | `PartitionReclaimJob#runReclaimJob` | cron niedz. 03:00 UTC | S | `PartitionReclaimJob_runReclaimJob` | PT1H / PT10M | `DROP TABLE IF EXISTS` + strażnik niepustych partycji (BE-145) | zrealizowane (BE-171) |
| 6 | `RetentionEvaluationJob#runEvaluationJob` | cron 01:00 UTC | S | `RetentionEvaluationJob_runEvaluationJob` | PT2H / PT10M | Cutoffy liczone na nowo, DELETE-y po cutoffie idempotentne; brak własnej serializacji (tylko `retention_purge_log` RUNNING) - drugi przebieg dubluje co najwyżej wpisy logu, nie dane. Uwaga: auto-purge startuje przez `purgeAsync` (`@Async`) i PRZEŻYWA blokadę (zwalniana po powrocie z `runForAllActiveTenants`); ochroną przed równoległym purge jest własna serializacja EPIC-30, nie ShedLock | zrealizowane (BE-171) |
| 7 | `PartitionMaintenanceJob#ensureFuturePartitions` | cron 00:30 UTC | S | `PartitionMaintenanceJob_ensureFuturePartitions` | PT30M / PT10M | Funkcje `create_*_partition` z `IF NOT EXISTS` | zrealizowane (BE-171) |
| 8 | `EtlSyncServiceImpl#runContactSync` | fixedDelay `etl.sync.fixed-delay-ms` (60 s) | S | `EtlSyncServiceImpl_runContactSync`; `shedlock.etl.at-most-for` / `.at-least-for` | PT10M / PT48S | Upsert DW po kluczu (ON CONFLICT / ReplacingMergeTree), znacznik przesuwany monotonicznie (BE-213) - drugi przebieg czyta te same batche, nie duplikuje i nie cofa znacznika (test `EtlSyncShedLockIntegrationTest`). ClickHouse: od BE-228 wersją wiersza (`updated_at`) jest czas zmiany ZE ŹRÓDŁA, nie zegar zapisu - wygaśnięcie blokady (dwóch writerów) nie odwraca wyniku `argMax` (sekcja „Obserwowalność blokad (BE-228)” niżej). Ręczny trigger (`POST /api/admin/etl/trigger`) bierze TĘ SAMĄ blokadę (`EtlSyncService.LOCK_CONTACT_SYNC`, `lockAtLeastFor=0`) i przy zajętej zwraca 409 `ETL_SYNC_IN_PROGRESS` | zrealizowane (BE-172) |
| 9 | `EtlSyncServiceImpl#runCampaignContactSync` | j.w. | S | `EtlSyncServiceImpl_runCampaignContactSync`; klucze j.w. | PT10M / PT48S | j.w. | zrealizowane (BE-172) |
| 10 | `EtlSyncServiceImpl#runAgentDimSync` | j.w. | S | `EtlSyncServiceImpl_runAgentDimSync`; klucze j.w. | PT10M / PT48S | Pełny snapshot wymiaru, ReplacingMergeTree(snapshot_at) - idempotentny | zrealizowane (BE-172) |
| 11 | `EtlSyncServiceImpl#runQueueDimSync` | j.w. | S | `EtlSyncServiceImpl_runQueueDimSync`; klucze j.w. | PT10M / PT48S | j.w. | zrealizowane (BE-172) |
| 12 | `EtlSyncServiceImpl#checkJobLiveness` | fixedDelay `etl.sync.liveness-check-interval-ms` (60 s) | S | `EtlSyncServiceImpl_checkJobLiveness`; `shedlock.etl-liveness.at-most-for` / `.at-least-for` | PT3M / PT48S | Czysty odczyt + alert; duplikat alertu tłumi cooldown Redis (BE-214) | zrealizowane (BE-172) |
| 13 | `EmailPollingServiceImpl#pollAllTenants` | fixedDelay `email.poll-delay-ms` (60 s) | S | programowo, per skrzynka: `EmailPolling_pollInbox_<tenantId>` (`LockingTaskExecutor`) | max(3x interwał, 5 min) / 0,8x interwał | Deduplikacja po `Message-ID` pod advisory lockiem (BE-134) - wygaśnięcie blokady nie tworzy duplikatów; wyjątek: wiadomość BEZ nagłówka `Message-ID` mogłaby zostać zapisana dwa razy | zrealizowane (BE-172) |
| 14 | `SocialIntegrationServiceImpl#refreshExpiringTokens` | fixedDelay 1 h | S | `SocialIntegrationServiceImpl_refreshExpiringTokens` | PT2H / PT45M | Podwójna wymiana tokenu: ostatni zapis wygrywa, dodatkowy wpis audytu; ryzyko niskie | zrealizowane (BE-172) |
| 15 | `ScheduledCallbackExecutor#executeScheduledCallbacks` | fixedDelay `dialer.callback-executor.interval-ms` (60 s) | S | `ScheduledCallbackExecutor_executeScheduledCallbacks`; `shedlock.callback-executor.*` | PT3M / PT48S | Atomowe `PENDING -> PROCESSING` (`updateStatusIfPending`) - drugi węzeł dostaje 0 zmienionych wierszy | zrealizowane (BE-172) |
| 16 | `DialerCallbackHandlerImpl#checkRingTimeouts` | fixedDelay `dialer.ring-timeout-check-interval-ms` (5 s) | S | `DialerCallbackHandlerImpl_checkRingTimeouts`; `shedlock.ring-timeout.*` | PT30S / PT4S | Redis `GETDEL` na `dialer:call:{callSid}` - tylko jeden wykonawca przetwarza połączenie | zrealizowane (BE-172) |
| 17 | `CampaignWindowActivator#activateScheduledCampaigns` | fixedDelay `campaign.window-activator.interval-ms` (60 s) | S | `CampaignWindowActivator_activateScheduledCampaigns`; `shedlock.window-activator.*` | PT3M / PT48S | `SCHEDULED -> RUNNING` ustawia tę samą wartość; wyścig z ręczną zmianą statusu - ostatni zapis wygrywa (ryzyko niskie) | zrealizowane (BE-172) |
| 18 | `ContactAssignmentMonitor#checkStaleAssignments` | fixedDelay 10 s | S | `ContactAssignmentMonitor_checkStaleAssignments` | PT30S / PT8S | Licznik prób w Redis (`cc:assign-retry:*`) - bez blokady dwie instancje liczą 2x szybciej i dublują `CONTACT_ASSIGNED`; reset do QUEUED warunkowy (`resetAssignmentIfAssigned`, BE-159) | zrealizowane (BE-172) |
| 19 | `AgentBreakActivator#activateAndCompleteBreaks` | fixedDelay `agent.breaks.activator.interval-ms` (30 s; dev 10 s, prod 60 s) | S | `AgentBreakActivator_activateAndCompleteBreaks`; `shedlock.break-activator.*` | PT90S / PT24S (dev PT30S / PT8S) | `UPDATE ... RETURNING` zwraca przerwy tylko raz; zmiana statusu agenta warunkowa (`changeAgentStatusIfBreak`) | zrealizowane (BE-172) |
| 20 | `SupervisorMetricsService#broadcastMetrics` | fixedRate 5 s | S | `SupervisorMetricsService_broadcastMetrics` | PT15S / PT3S | Tylko odczyt + publikacja WS; podwójny przebieg = zdublowany event (odbiorca nadpisuje stan). Jedna instancja publikuje; po BE-175 broker dostarczy zdarzenie wszystkim sesjom | zrealizowane (BE-172) |
| 21 | `WaitTimeEstimationServiceImpl#broadcastWaitTimeUpdates` | fixedDelay 30 s (initialDelay 5 s) | S | `WaitTimeEstimationServiceImpl_broadcastWaitTimeUpdates` | PT90S / PT24S | Odczyt + `SET` statystyk w Redis (ostatni wygrywa) + WS - bezpieczne. **Stan lokalny:** `lastKnownAgentCounts` (cache JVM używany przez `getQueueStats`) odświeża tylko instancja, która wygrała blokadę - na pozostałych `getQueueStats` zwróci 0 agentów do czasu BE-179 (przeniesienie do Redis) | zrealizowane (BE-172); dług: BE-179 |
| 22 | `AgentPresenceSweeper#scheduledSweep` | fixedDelay `agent.presence.sweep-interval-ms` (30 s) | S | `AgentPresenceSweeper_scheduledSweep`; `shedlock.presence-sweeper.*` | PT90S / PT24S | Compare-and-set `markOfflineOnPresenceTimeout` - dwie instancje dają najwyżej jedno przejście i jedno zdarzenie. Przebieg startowy (`onApplicationReady`) świadomie NIE jest blokowany (per instancja, własny `startedAt`) | zrealizowane (BE-172) |
| 23 | `ProgressiveDialerServiceImpl#pollAvailableAgents` | fixedDelay `dialer.agent-poll-interval-ms` (30 s) | T | brak `@SchedulerLock` (świadomie); `pg_try_advisory_xact_lock(0x43430173, hashtext(campaignId))` per kampania w krótkiej transakcji claim | - | Redis `SET NX` per agent + warunkowy `DIALING` (`status IN (PENDING,NO_ANSWER)`, sprawdzenie liczby wierszy) + `SKIP LOCKED`; claim cofany przy błędzie po claim | zrealizowane (BE-173) |
| 24 | `RoutingServiceImpl#pollAvailableAgents` | fixedDelay `dialer.agent-poll-interval-ms` (30 s) | T | brak `@SchedulerLock` (świadomie); ShedLock `RoutingQueue_<queueId>` (programowo, `RoutingQueueLock`) per kolejka wewnątrz przebiegu | atMost PT2M (`routing.queue-lock.at-most-for-ms`) / 0 | Przydział warunkowy (BE-159); koalescencja per tenant w JVM zostaje, między instancjami wyklucza blokada kolejki | zrealizowane (BE-173) |
| 25 | `OrphanedDialingReaper#reapOrphanedDialing` | fixedDelay `dialer.dialing-reaper.interval-ms` (5 min) | S | `OrphanedDialingReaper_reapOrphanedDialing`; `shedlock.dialing-reaper.*` | PT15M / PT4M | Idempotentne UPDATE-y warunkowe na `status='DIALING'` starszych niż `dialer.dialing-reaper.stale-after-minutes` (10); powtórka po wygaśnięciu blokady nic nie zmienia | zrealizowane (BE-173 review S3) |
| 26 | `PluginRuntimeSyncServiceImpl#syncTick` | fixedDelay `plugins.sync.tick-ms` (5 s); pełna rekoncyliacja co `plugins.sync.reconcile-interval-ms` (30 s) i po każdej (re)subskrypcji kanału Redis | I | brak `@SchedulerLock` (świadomie): rekoncyliuje pamięć KAŻDEJ instancji | - | Idempotentna, tylko odczyty DB + `load`/`unload` jednoinstalacyjne (single-flight per instalacja); ochrona przed nakładaniem się przebiegów `AtomicBoolean` | zrealizowane (BE-178) |
| 27 | `WebSocketSessionCloser#sweep` | fixedDelay `websocket.session.sweep-interval-ms` (5 s) | I | brak `@SchedulerLock` (świadomie): zamyka sesje WS trzymane przez KAŻDĄ instancję (rejestr lokalny) | - | Idempotentna: wpisy są atomowo zdejmowane z rejestru (`takeExpired`), więc sesja jest zamykana raz; ramka `ERROR` + zamknięcie transportu | zrealizowane (BE-233) |
| 28 | `ShedLockOrphanCleanupJob#run` | cron 03:45 UTC (`shedlock.cleanup.cron`) | S | `ShedLockOrphanCleanupJob_run` | PT10M / PT5M | Pojedynczy `DELETE` wierszy `shedlock` rodzin dynamicznych (`RoutingQueue_*`, `EmailPolling_pollInbox_*`) z `lock_until` starszym niż `shedlock.cleanup.retention-days` (7); powtórka nic nie zmienia | zrealizowane (BE-228) |
| 29 | `IdempotencyKeyPurgeJob#run` | cron 03:15 UTC (`idempotency.purge-cron`) | S | `IdempotencyKeyPurgeJob_run` | PT30M / PT5M | `DELETE ... WHERE expires_at <= NOW()` per aktywny tenant (RLS, `TenantContext` ustawiany i czyszczony w każdej iteracji); powtórka nic nie zmienia. Wygasły klucz i tak jest ignorowany przez `IdempotencyService` | zrealizowane (BE-391) |
| 30 | `MobileDeviceRetentionJob#run` | cron 03:45 UTC (`mobile-device.retention-cron`) | S | `MobileDeviceRetentionJob_run` | PT30M / PT5M | Per tenant (wszystkie, RLS, `TenantContext` ustawiany i czyszczony w każdej iteracji): unieważnia aktywne urządzenia z martwą rodziną refresh i usuwa wiersze unieważnione dawniej niż `mobile-device.retention` (90 dni); powtórka nic nie zmienia | zrealizowane (BE-350) |
| 31 | `MobileAfterContactReturnJob#returnDue` | fixedDelay `mobile.after-contact.poll-interval-ms` (5 s) | S | `MobileAfterContactReturnJob_returnDue`; `shedlock.mobile-after-contact.*` | PT30S / PT4S | Kolejka opóźnień w Redis (`cc:acw:due`): wymagalne wpisy przywracają agenta mobilnego z `AFTER_CONTACT` na `AVAILABLE` przez compare-and-set po statusie i `status_changed_at` (ręczna zmiana, BREAK, OFFLINE i nowa rozmowa unieważniają wpis); tenant ustawiany jawnie per wpis, bez `TenantContext` w jobie; powtórka nic nie zmienia | zrealizowane (BE-359) |

Klasa **I** zawiera dwie pozycje (#26, rekoncyliacja runtime wtyczek, BE-178, oraz #27, zamykanie sesji WS po terminie życia, BE-233 - stan w pamięci KAŻDEJ instancji, więc blokada byłaby błędem); poza nią żadna metoda `@Scheduled` nie wymaga wykonywania na każdej instancji (drugi taki przypadek to
przebieg startowy `AgentPresenceSweeper#onApplicationReady`, nie `@Scheduled`). Inne mechanizmy czasowe poza
`@Scheduled`: timeouty DTMF IVR (`taskScheduler.schedule` per rozmowa, stan w pamięci JVM - BE-177).

**Decyzje (BE-172):**

- **Polling e-mail - blokada per skrzynka, nie globalna.** Pętla już iteruje po tenantach, a skrzynka IMAP należy do
  tenanta (jedna na tenanta), więc `tenantId` == skrzynka. Blokada globalna zserializowałaby cały polling na jednej
  instancji; per tenant dwie instancje dzielą się skrzynkami (kto pierwszy, ten bierze). `TenantContext` jest ustawiany
  i czyszczony wewnątrz blokady, na tym samym wątku schedulera.
- **`EtlSyncServiceImpl.readAndLockSyncState` - martwy `@Transactional` usunięty, nie „naprawiony".** Adnotacja na
  metodzie package-private wołanej self-invocation nigdy nie działała, więc `SELECT ... FOR UPDATE` szedł w autocommit
  i blokada wiersza zwalniała się od razu. Zamiast otwierać transakcję na cały cykl (do 100 tys. wierszy + zapisy do DW,
  heartbeat i znacznik aktualizują ten sam wiersz) wzajemne wykluczanie przejął ShedLock na `run*Sync`; z metody usunięto
  `@Transactional` i `FOR UPDATE`, a komentarze mówią, że `RUNNING` to tylko stan dla liveness (BE-212).
- **Single-writer ClickHouse (BE-215).** Blokada per metoda `run*Sync` daje jednego writera na tabelę (kontakty i
  `campaign_contact` mogą pracować równolegle na różnych instancjach - różne tabele DW). Okno dwóch writerów:
  wygaśnięcie blokady w trakcie cyklu (stąd zapas `PT10M`). **Ręczny trigger** `POST /api/admin/etl/trigger`
  (tylko tabela `contact`) przechodzi przez `LockingTaskExecutor` z tą samą nazwą blokady co zaplanowany cykl
  (`lockAtLeastFor=0`); gdy blokada zajęta (cykl trwa tu lub na innej instancji) odpowiedź to **409 Conflict**
  (`ProblemDetail`, `code=ETL_SYNC_IN_PROGRESS`), więc trigger nie jest już drugim writerem.
- **Monitory (`ContactAssignmentMonitor`, `AgentBreakActivator`, `WaitTimeEstimationServiceImpl`) - S.** Pierwszy ma
  semantykę „raz na interwał" opartą o licznik w Redis (bez blokady liczy 2x szybciej), drugi jest bezpieczny dzięki
  `UPDATE ... RETURNING`, ale daje podwójną pracę, trzeci publikuje zdarzenia WS i zapis Redis (stan lokalny: BE-179).
  `TenantContext` w jobach wielotenantowych: ShedLock wykonuje zadanie inline na wątku schedulera (brak granicy wątków),
  więc obowiązuje istniejący wzorzec `setTenantId(...)` + `clear()` w `finally` per tenant/rekord - bez
  snapshot/restore (te służą przekraczaniu wątków, `@Async`/`CompletableFuture`).

**Otwarte kwestie / dług:**

1. ~~ClickHouse `argMax` vs dwóch writerów (S6)~~ - rozwiązane w BE-228 (sekcja „Obserwowalność blokad (BE-228)” niżej).
2. ~~`WaitTimeEstimationServiceImpl.lastKnownAgentCounts`~~ - usunięte w BE-179 (patrz §4.7). Joby klasy T (dialer/routing) - zrealizowane w BE-173 (sekcja niżej).
3. ~~Brak metryki/alertu „job pominięty / blokada przejęta po wygaśnięciu”~~ - rozwiązane w BE-228 (niżej).
4. Skan `SchedulerLockCoverageTest` nie widzi schedulingu programowego (`taskScheduler.schedule`,
   `SchedulingConfigurer`, np. IVR DTMF) - tylko adnotacji `@Scheduled`.
5. ~~Dowód startu pełnego kontekstu na dev/prod~~ - rozwiązane w BE-227: `FullApplicationContextStartupTest`
   (profil prod, rola bez BYPASSRLS, uruchamiany w `mvn verify`); martwy `ContactCenterApplicationIT` usunięty.

**Obserwowalność blokad (BE-228).** `MeteredLockProvider` (`infrastructure/lock`) dekoruje `JdbcTemplateLockProvider`.
Zachowanie względem gołego providera jest prawie takie samo: provider budowany jest z `throwUnexpectedException=true`
wyłącznie po to, by dekorator WIDZIAŁ błędy, które goły provider połyka. Dekorator mapuje na „blokada niezałożona”
(+ licznik + log ERROR) dokładnie `DataIntegrityViolation`, `UncategorizedSQL` i `TransactionSystem` (zweryfikowane w
źródłach ShedLock 6.10.0: tyle połyka goły provider i przy INSERT, i przy UPDATE); pozostałe wyjątki - także
`BadSqlGrammar`, którego goły provider przy UPDATE nie połykał - lecą dalej jak dotąd. Dwie świadome różnice: (1) po
nieudanym INSERT goły provider zapamiętywał „wiersz istnieje” i szedł do UPDATE nieistniejącego wiersza, tu kolejna
próba robi INSERT ponownie (przejściowy błąd INSERT nie zostawia blokady niedostępnej do wyrzucenia wpisu z cache);
(2) pełny stack trace w logu ERROR tylko raz na minutę na typ blokady (retry co 50 ms w `RoutingQueueLock` dawało do 40
wpisów na wywołanie), reszta na DEBUG - wolumen niesie licznik. Ograniczenia pomiaru: `expired` jest emitowane dopiero, gdy job się
zakończy (job zawieszony na zawsze nie wyemituje nic - pokrywa to alert „brak `acquired`”); `not_taken` nie odróżnia „nikt nie przejął” od „przejął inny wątek TEJ SAMEJ JVM” (identyczny
`locked_by`).

| Metryka | Tagi | Znaczenie |
|---|---|---|
| `scheduler.lock.attempts` | `lock`, `result` = `acquired` / `busy` / `error` | każde `LockProvider#lock`; `busy` = pominięty przebieg (blokada trzymana gdzie indziej), `error` = awaria providera (DB niedostępna, zły SQL) |
| `scheduler.lock.expired` | `lock`, `outcome` = `taken_over` / `not_taken` / `unknown` | job trwał dłużej niż `lockAtMostFor`; `taken_over` = potwierdzone nakładanie się (wiersz ma już innego `locked_by`); wykrywane u pierwotnego właściciela przy `unlock` (jedyny moment, gdy znane są oba fakty bez dodatkowego zapytania na każdą próbę) |

Tag `lock` to **typ blokady**, nie nazwa: końcowy UUID jest odcinany (`RoutingQueue_<queueId>` → `RoutingQueue`,
`EmailPolling_pollInbox_<tenantId>` → `EmailPolling_pollInbox`), brak tagu tenanta/kolejki; strażnik kardynalności:
powyżej 100 typów nowe trafiają do `other`. Log strukturalny: `provider_error`, `lock_expired_while_running` (ERROR),
`lock_busy` (DEBUG).

*Relacja do `scheduler.lock.skipped{type=dialer|routing}` (BE-173) - nie duplikat, inny poziom:* `skipped` liczy
PRZEBIEGI pominięte na poziomie dialera/routingu (dialer używa advisory xact lock, NIE ShedLock - `attempts` go nie
widzi; routing liczy po wyczerpaniu `routing.queue-lock.wait-ms`). `attempts{lock=RoutingQueue,result=busy}` liczy
PRÓBY (pętla retry co 50 ms daje wiele prób na jeden pominięty przebieg), więc do alertu o pominiętych przebiegach
routingu służy `skipped{type=routing}`, a dla jobów `@Scheduled` - `attempts{result=busy}` (jedna próba = jeden przebieg).

*Reguły alertów (BE-183: w `deploy/observability/alert-rules.yml`, kroki reakcji w `deploy/observability/README.md`; dwie ostatnie obejmują tylko joby ETL):*
- `increase(scheduler_lock_attempts_total{result="error"}[5m]) > 0` - warning; `> 3` przez 10 min - critical (joby nie są wykonywane);
- `increase(scheduler_lock_expired_total{outcome="taken_over"}[1h]) > 0` - warning: job przekroczył `lockAtMostFor` i inna instancja go powtórzyła (podnieść `lockAtMostFor` albo skrócić job);
- `SchedulerLockBusyWithSingleReplica`: `busy` na blokadach `EtlSyncServiceImpl_*` przez 30 min przy JEDNEJ replice - sygnał osieroconej blokady (przy N replikach `busy` jest normalne);
- `SchedulerLockNotAcquired`: blokada `EtlSyncServiceImpl_*` próbowana od startu, ale przez 30 min nikt jej nie założył (`acquired`) - job nie działa na żadnej instancji.

*Dług S6 (`argMax` ClickHouse) - rozwiązany wersją ze źródła, nie `KeepAliveLockProvider`.* `ContactDwRow` i
`CampaignDwRow` niosą `sourceUpdatedAt` (`COALESCE(updated_at, created_at)` wiersza źródłowego, już wcześniej liczone
jako znacznik CDC), a `ClickHouseDwWriter` zapisuje je jako kolumnę wersji `updated_at`. O zwycięstwie decyduje więc
czas ZMIANY w źródle, nie kolejność zapisu: wolniejszy writer po wygaśnięciu blokady nie wygra z nowszą wersją (test
`ClickHouseDwDedupIntegrationTest#lateWriterWithOlderSourceVersionDoesNotOverrideNewer` na prawdziwym ClickHouse, z
kontrolą pokazującą, że bez wersji źródłowej spóźniony writer wygrywa). Dlaczego nie `KeepAliveLockProvider`: nie
eliminuje problemu (zawieszona instancja lub utrata połączenia z DB i tak pozwala blokadzie wygasnąć), wymaga puli
wątków i zarządzania cyklem życia, a przedłużanie blokady to drugie, ukryte źródło prawdy o „kto jest właścicielem”.
Ograniczenia (świadome): (0) wersja źródłowa to `NOW()` triggera, czyli START transakcji, nie commit: przy dwóch
nakładających się transakcjach na tym samym wierszu późniejszy commit może dostać STARSZĄ wersję (B startuje t0, A startuje
t1>t0 i commituje, B robi UPDATE -> `updated_at = t0 < t1`) - po BE-228 to trwała przegrana w `argMax` (ta sama dziura co
kursor CDC, BE-216); opcja na później: monotoniczna wersja (`clock_timestamp()` w triggerze albo licznik); (a) `DateTime64(3)` obcina do ms - dwie zmiany tego samego wiersza w tej samej milisekundzie
mają remis wersji (praktycznie nieosiągalne; poszerzenie do `DateTime64(6)` = migracja DW, osobny ticket); (b) okno
przejściowe przy wdrożeniu: wiersz zapisany przez STARY kod ma wersję = ZEGAR APLIKACJI przy zapisie, nowy = zegar bazy;
gdy zegar hosta aplikacji wyprzedza bazę o δ, każda zmiana źródła w ciągu δ po ostatnim zapisie starym kodem (oraz zmiana
zaszła między odczytem a zapisem, rząd jednego cyklu ETL) przegrywa aż do następnej zmiany wiersza; przy NTP to ms, w
dev/demo (osobne hosty) może być sekundy - znane ograniczenie; (N6) `PostgresDwWriter` zostaje przy „ostatni zapis
wygrywa” (`ON CONFLICT DO UPDATE` bez warunku wersji); (c) tabele wymiarów (`agent_dim`, `queue_dim`) zostają na `snapshot_at = now()` - to pełny snapshot odświeżany
co cykl, więc ewentualna odwrócona kolejność dwóch zapisów samoleczy się w następnym cyklu. Follow-upy: `DateTime64(6)`
(migracja DW) i warunkowy upsert w `PostgresDwWriter` (`WHERE excluded.<wersja> >= dw.<wersja>`).

*Sprzątanie wierszy `shedlock` (BE-228).* Nazwy dynamiczne zostawiały wiersz na zawsze po usuniętej lub nieaktywnej
kolejce/skrzynce. `ShedLockOrphanCleanupJob` (wiersz 28 tabeli) kasuje raz dziennie wiersze rodzin dynamicznych
(`RoutingQueue_%`, `EmailPolling_pollInbox_%`) z `lock_until` starszym niż `shedlock.cleanup.retention-days` (7).
Kryterium wyłącznie czasowe, bez złączenia z `routing_queue` (RLS wymagałby kontekstu tenanta; żywa kolejka sama
odtworzy wiersz INSERT-em). Po usunięciu czyszczony jest cache providera („wiersz istnieje”) - bez tego zapamiętany
wiersz byłby tylko UPDATE-owany i blokada byłaby „zajęta” do wyrzucenia wpisu z cache. Migracja nie jest potrzebna: V149
daje `DELETE` roli aplikacyjnej.

*Wariant do decyzji właściciela (NIE zaimplementowany): ponowienie dziennego crona po awarii instancji.* Cron dzienny +
awaria instancji w trakcie przebiegu = przebieg dnia przepada (inne instancje pominęły go przez `lockAtLeastFor`).
Wariant: job zapisuje „ostatni udany przebieg” (np. `cron_log`), a dodatkowy lekki `@Scheduled` co 15-30 min (pod
ShedLock) uruchamia go ponownie, jeśli dziś nie ma wpisu sukcesu i minął czas crona. Koszt: potrzebna idempotencja każdego
joba na PONOWNE uruchomienie tego samego dnia (jest dla większości z tabeli), nowa tabela/kolumna stanu (migracja) i
decyzja, które joby (retencja, partycje) mają być nadrabiane. Alternatywa bez zmian w kodzie: alert „brak `acquired`
dla joba w ciągu doby” + ręczny trigger.

**Dialer i routing: blokada per kampania / per kolejka (BE-173).** Obie pętle (`pollAvailableAgents`, plus ścieżki
event-driven `onAgentStatusChanged`/`onContactQueued`) mogą chodzić na wielu instancjach równolegle dla RÓŻNYCH
kampanii/kolejek, nigdy dla tej samej. Dwa różne mechanizmy, bo różne są granice transakcji:

| | Dialer (kampania) | Routing (kolejka) |
|---|---|---|
| Mechanizm | `pg_try_advisory_xact_lock(int, int)`: key1 = `AdvisoryLockKeys.NAMESPACE_DIALER_CAMPAIGN` (0x43430173), key2 = `hashtext(campaignId)` | ShedLock programowy (`RoutingQueueLock`, `LockingTaskExecutor`), nazwa `RoutingQueue_<queueId>` (49 znaków, limit 64), atLeast 0, atMost `routing.queue-lock.at-most-for-ms` (PT2M) |
| Dlaczego | Przydział to krótka transakcja (agent nadal wolny + `FOR UPDATE SKIP LOCKED` + warunkowy `DIALING`); blokada zwalnia się z commitem, ZANIM ruszy telefonia; brak wycieku przy awarii; zgodne z PgBouncer (BE-181) | Przebieg routingu świadomie NIE jest jedną transakcją (każdy przydział = krótka transakcja, patrz uwaga w `RoutingServiceImpl#routeContact`); advisory xact lock wymagałby transakcji na cały przebieg (blokady per agent z BE-156 trzymane przez całą pętlę = ryzyko deadlocku), advisory sesyjny odpada przy PgBouncer |
| Poziom | kampania. Blokada kampanii to USZEREGOWANIE i ochrona przed zbędną pracą, NIE mechanizm poprawności: poprawność dają `FOR UPDATE SKIP LOCKED` + warunkowy `DIALING` + blokada per agent (ten sam klucz co `assignIfQueued`; od BE-230 bierze ją także routing PHONE, więc szereguje też dialer × routing i kolejka A × kolejka B) z ponowną weryfikacją „agent wolny" i zapisem `dialing_agent_id` (V151; niezmiennik: ważne tylko przy `DIALING`, pilnują go zapisy Java, trigger i `CHECK`); token Redis `dialer:agent:<id>` (TTL 60 s) to dodatkowy pas bezpieczeństwa i ogranicza zbędne zapytania | kolejka (nie tenant: ticket wymaga równoległości różnych kolejek) |
| Oczekiwanie | krótkie, ograniczone: `dialer.campaign-lock.wait-ms` (500 ms, retry co 25 ms; sekcja krytyczna to ms, bo nie obejmuje telefonii); po upływie przebieg pomijany, agent wolny do następnego wyzwalacza | pętla pollingu: brak; ścieżka event-driven (nowy kontakt, pętla po evencie): do `routing.queue-lock.wait-ms` (2 s) |
| Metryka | `scheduler.lock.skipped{type=dialer}` | `scheduler.lock.skipped{type=routing}` |

Klucze advisory: dotychczasowe użycia to wyłącznie forma jednoargumentowa `bigint` (`hashtextextended(<tekst>, 0)`:
limit async agenta `tenantId:agentId` w `ContactRepository`, dedup e-mail w `EmailMessageRepository`). Forma
dwuargumentowa `(int, int)` ma w PostgreSQL ODRĘBNĄ przestrzeń kluczy, więc nie koliduje z nimi (test
`twoKeyAdvisoryLockDoesNotCollideWithBigintForm`); rejestr przestrzeni: `infrastructure/lock/AdvisoryLockKeys`. Kolizja
32-bitowego hasha między dwiema kampaniami powoduje tylko chwilowe uszeregowanie ich przebiegów (poprawność
gwarantują zapisy warunkowe, nie blokada).

Dialer, granice transakcji: `initiateDialForAgent` NIE jest już `@Transactional`. Claim (`claimNextContact`) =
`set_tenant_context` + agent nadal wolny (`AVAILABLE` i brak otwartego połączenia PHONE w
`OccupiedSlot.AGENT_LOAD_STATUSES_SQL`) + blokada kampanii + `FOR UPDATE SKIP LOCKED` + warunkowy `DIALING` ze sprawdzeniem
liczby wierszy; commit zwalnia blokadę; dopiero potem `telephonyAdapter.initiateCall` (poza transakcją). Błąd telefonii
oznacza kontakt `ERROR` (jak dotąd), nieoczekiwany wyjątek z `initiateCall` to wynik nieznany: rekord idzie do NO_ANSWER/NOT_REACHED (BE-266, nigdy PENDING; świadomy kompromis - dotyczy to też błędów sprzed wysłania żądania do Twilio, które kiedyś wracały do PENDING). Granica bezpieczeństwa:
awaria JVM między commitem claim a zakończeniem wywołania zostawia rekord w `DIALING` (wcześniej cofała go transakcja);
osierocone `DIALING` sprząta `OrphanedDialingReaper` (V151: `campaign_contact.dialing_agent_id`; wiersz 25 tabeli). Błąd zapisu stanu Redis po udanym `initiateCall` przenosi rekord do NO_ANSWER/NOT_REACHED (nigdy PENDING: dubel połączenia), licznik `dialer.call_state_lost{source=dialer|manual}`. Manual dialer (BE-238, R1 - nigdy drugie połączenie): `TelephonyException` (Twilio odrzuciło żądanie) -> `ERROR`; każdy inny wyjątek z `initiateCall` (timeout / `ApiConnectionException`, błąd po `create()`) to WYNIK NIEZNANY i, tak samo jak awaria Redis po udanym `initiateCall`, zwalnia rekord do NO_ANSWER (opóźnienie kampanii, min. 5 min) / NOT_REACHED, nigdy PENDING, agent wolny od razu (otwarty kontakt nadal go trzyma w VOICE_LOAD); liczniki `dialer.call_outcome_unknown{source=manual}` i `dialer.call_state_lost{source=manual}`. `TwilioTelephonyAdapter.initiateCall` po udanym `create()` już nie rzuca (Redis/RabbitMQ/status: WARN). **Reguła „nieznany wynik połączenia nigdy nie prowadzi do ponownego dzwonienia" obowiązuje we wszystkich ścieżkach (BE-266)**: (1) dialer progresywny (`dialClaimedContact`): wyjątek inny niż `TelephonyException` -> to samo rozstrzygnięcie co manual (`releaseMayHaveBeenPlaced`: NO_ANSWER z opóźnieniem `max(retry_delay_minutes, 5 min)` / NOT_REACHED, `dialing_agent_id` wyczyszczone, WARN bez PII, `dialer.call_outcome_unknown{source=dialer}`; wyjątek propagowany, token agenta zwalnia `finally`); minimum 5 min (stała `MAY_HAVE_BEEN_PLACED_MIN_DELAY_MINUTES`) obejmuje też awarię Redis po udanym połączeniu (decyzja właściciela: ten sam floor dla dialera progresywnego, kampanie o małej liczbie kontaktów ponawiają później). (2) Webhook rozłączenia (`DialerCallbackHandlerImpl`, ścieżka hangup / ring timeout) aktualizuje tylko rekord tego połączenia: `DIALING`/`CONNECTED` (właściciel `dialing_agent_id` lub NULL dla callbacku) albo `NO_ANSWER`/`NOT_REACHED` zwolniony przez release (gdy znany kontakt połączenia; późne rozłączenie odebranego połączenia -> `COMPLETED`); stany końcowe (`COMPLETED`, `CALLBACK`, `ERROR`, ...) zostają nietknięte. Rozróżnienie rekordu ponownie przejętego bez migracji: każdy claim ustawia `last_attempt_at = NOW()`, a kontakt połączenia powstaje po własnym claimie, więc `last_attempt_at <= contact.created_at` zachodzi dokładnie wtedy, gdy to połączenie jest ostatnią próbą rekordu. (3) `ScheduledCallbackExecutor`: błąd zapisu kluczy Redis / `COMPLETED` PO udanym `initiateCall` nigdy nie cofa callbacku ani rekordu (callback `COMPLETED`, rekord wg reguły „mogło wyjść", `dialer.call_state_lost{source=callback}`); wyjątek runtime z samego `initiateCall` = wynik nieznany -> callback `FAILED` (bez automatycznego ponowienia) + rekord NO_ANSWER/NOT_REACHED, `dialer.call_outcome_unknown{source=callback}`; tylko `TelephonyException` (jednoznaczne odrzucenie) nadal cofa `DIALING -> CALLBACK`. Reaper reaper liczy rekordy w `dialer.orphaned_dialing.reaped{source=manual|dialer|callback|callback_completed}` (manual = kampania `dialer_type=MANUAL`). Limit kanałów kampanii progresywnej =
liczba wolnych agentów (jedno połączenie wychodzące na agenta; brak kolumny „max linii").

**Idempotencja `initiateCall` po stronie Twilio (BE-232).** `Calls.create` nie ma klucza idempotencji, a zasób Call nie niesie żadnego pola, które kontrolujemy (konferencja `contact-<contactId>` powstaje dopiero po odebraniu), więc NIE ma deterministycznej korelacji - jest zaostrzona heurystyka. Utraconą odpowiedź (`ApiConnectionException`: timeout / reset połączenia; `ApiException` to jednoznaczne odrzucenie i lookupu nie uruchamia) rozstrzyga adapter JEDNYM zapytaniem listy połączeń (`TwilioTelephonyAdapter.recoverCallAfterLostCreate`): `To` + `From`, najnowsze pierwsze, `date_created >= start próby - 5 s` (stała `TelephonyAdapter.LOOKUP_CLOCK_SKEW_SECONDS`, wspólna z mockiem; to wyłącznie skew zegarów - większy margines adoptowałby wcześniejsze połączenie: poprzednia próba, inna kampania, manual), bez kandydatów, których SID jest już powiązany z kontaktem (`sip_call_id`). Dokładnie JEDEN kandydat = adopcja (dalej jak po normalnej odpowiedzi: kontakt, sesja Redis, zdarzenie; `contactId` jest wygenerowany przed `create()` i wbudowany w TwiML); zero albo więcej niż jeden (niejednoznaczne) = stan nieustalony: wyjątek leci dalej, wołający stosują regułę „nieznany wynik" (BE-238/BE-266). Zapytanie idzie własnym klientem HTTP z krótkimi timeoutami (`twilio.lookup.connect-timeout-ms`=3000, `twilio.lookup.read-timeout-ms`=4000; globalny klient `create()` bez zmian), więc czas dodatkowy po utraconym `create()` to ok. connect + read; tylko na ścieżce niepewnej (R2). Wyścig webhook <-> adopcja jest best-effort: między `create()` a `persistOutboundContact()` webhook może zapisać minimalną sesję (`contactId=null`) i nawet utworzyć stan ACTIVE/ENDED; adopcja nie cofa tego stanu (`mergeWithWebhookSession` przenosi status i znaczniki czasu z sesji webhooka) i dopina `contactId`, natomiast webhooki sprzed `persist` nadal nie znajdą kontaktu po SID (okno do ok. minuty w skrajnym przypadku). Liczniki dla jednego zdarzenia „utracona odpowiedź": `dialer.call_lookup{source=adapter,result}` zawsze (wynik zapytania); `dialer.call_state_lost{source=adapter}` tylko gdy stanu nie ustalono (brak adopcji); `dialer.call_outcome_unknown{source=dialer|manual|callback}` dodatkowo u wołającego, bo wyjątek dotarł do niego. Przy adopcji liczy się wyłącznie `call_lookup{FOUND}`. Reaper (reguła „brak kontaktu") pyta providera przez `TelephonyAdapter.findOutboundCall` POZA transakcją jako TELEMETRIA: `dialer.call_lookup{source=reaper}` i `dialer.call_state_lost{source=reaper}` przy UNKNOWN; wynik NIE zmienia reguły zwolnienia (zawsze NO_ANSWER min. 5 min / NOT_REACHED, nigdy PENDING - dopasowanie jest heurystyczne: format numeru, spójność listy Twilio; decyzja właściciela: nieznany wynik = nie dzwonić ponownie). Reaper liczy FOUND już przy ≥1 niepowiązanym kandydacie, a adapter adoptuje tylko przy DOKŁADNIE jednym (różnica zamierzona: telemetria vs. decyzja o przejęciu połączenia). Ograniczenia: `dialer.dialing-reaper.twilio-lookup.max-per-pass`=5 zapytań (lookup to telemetria - jeśli po kilku tygodniach `call_lookup{reaper,FOUND}`=0, do usunięcia) i `budget-seconds`=60 na przebieg tenanta, a pierwszy UNKNOWN (błąd połączenia / 429 / timeout) przerywa lookupy przebiegu (reszta liczona jako UNKNOWN bez zapytań); `max-per-pass=0` wyłącza lookup. Bez migracji.
Routing: przebieg pogrupowany po kolejkach (faza 1 bez blokady: kolejka social/ERROR; faza 2: kolejka pod blokadą);
skrót „agent z telefonem zajęty do następnego wyzwalacza" pozostaje wspólny dla przebiegu.
Metryki bez tagów tenantId/campaignId/queueId (kardynalność), szczegóły w logu DEBUG pominiętego przebiegu.

Agent z osieroconym `DIALING` jest blokowany własną sondą do `stale-after-minutes` + interwał reapera (10 + 5 min) - świadomy kompromis. Reaper DIALING (z właścicielem) nigdy nie cofa rekordu do PENDING: brak kontaktu to „mogło wyjść" (awaria między API Twilio a INSERT-em kontaktu jest nieodróżnialna od „nie wykonano"), więc rekord dostaje `NO_ANSWER` z `next_attempt_at = now + max(retry_delay, 5 min)` albo `NOT_REACHED` (`next_attempt_at = NULL`) po wyczerpaniu prób, `dialing_agent_id` czyszczone, a próba z claimu zostaje zużyta (nie jest oddawana). Wszystkie trzy gałęzie liczone w `dialer.orphaned_dialing.reaped{source=manual|dialer}`.

**Wyłączność agenta: routing PHONE × dialer × kolejka A × kolejka B (BE-230).** Blokada kolejki i kampanii nie
chroni agenta współdzielonego między nimi, więc KAŻDY przydział głosowy bierze ten sam `pg_advisory_xact_lock` per agent
(`AdvisoryLockKeys.AGENT_ASSIGNMENT_LOCK_SQL`, klucz `tenantId:agentId`) i ponownie weryfikuje obciążenie POD blokadą,
w tej samej transakcji co zapis: `ContactRepository#assignIfQueued(..., exclusiveVoice=true)` (ustawiane w
`ContactServiceImpl#assignQueuedContact` dla kanału PHONE i legacy bez kanału) oraz `claimNextContact` dialera. Wspólny
predykat: `OccupiedSlot.VOICE_LOAD_EXISTS_SQL` (otwarty kontakt PHONE `QUEUED/ASSIGNED/ACTIVE/ON_HOLD` lub rekord
`campaign_contact` w `DIALING` z `dialing_agent_id`). Wynik `AssignmentResult.AGENT_BUSY` = routing wyklucza agenta
w przebiegu i pyta silnik o kolejnego (jak `AGENT_AT_LIMIT`); kontakt zostaje `QUEUED`. Wybrano advisory lock, a nie CAS
na `app_user`: brak nowej kolumny/migracji, brak blokady wiersza `app_user` (rywalizują o nią zmiany statusu, logowania
i FK z `contact.agent_id`), blokada transakcyjna = bezpieczna z PgBouncer (BE-181), a obciążenie jest już liczone z
`contact`/`campaign_contact` (DB-100); CAS na `status` nie widziałby zresztą `ASSIGNED` w `contact`. Kolejność blokad
(stała): ShedLock kolejki | advisory kampanii -> advisory agenta; transakcja trzyma co najwyżej JEDNĄ blokadę agenta
(krótka transakcja na przydział), więc cykl oczekiwania jest niemożliwy. Jeden źródłowy predykat (S1): fragment `OccupiedSlot.VOICE_LOAD_CONDITION_SQL` buduje `VOICE_LOAD_EXISTS_SQL` (routing),
`ProgressiveDialerServiceImpl.AGENT_STILL_FREE_SQL` (dialer; dodatkowo status `AVAILABLE` z `app_user`, którego routing nie
sprawdza, bo status bierze z sesji Redis) i wsadowy `VOICE_LOAD_AGENTS_SQL` silnika routingu; zgodność na macierzy stanów
pilnuje `AgentVoiceExclusivityGatesIntegrationTest`. Poprawność wymaga izolacji READ COMMITTED (domyślnej; nic w aplikacji jej
nie podnosi): sonda obciążenia po blokadzie dostaje świeży snapshot i widzi commit poprzedniego posiadacza blokady - przy
REPEATABLE READ snapshot byłby zamrożony przed blokadą i wyłączność cicho by się zepsuła.

*Ograniczony czas oczekiwania (S5).* Blokada agenta jest pobierana z `lock_timeout` (`agent-assignment.lock-timeout-ms`,
domyślnie 500 ms, spójnie z `dialer.campaign-lock.wait-ms`) w SAVEPOINT (`AgentAssignmentLock`): `55P03` nie zatruwa
transakcji, wołający dostaje `AGENT_LOCK_TIMEOUT` (routing: agent pominięty jak przy `AGENT_BUSY`; dialer:
`ClaimOutcome.AGENT_LOCK_TIMEOUT`; callback wraca do `PENDING`; manual: **503 + `Retry-After: 2`**, `error=AGENT_LOCK_TIMEOUT` - BE-238; `AGENT_BUSY`/`RECORD_UNAVAILABLE` zostają 409) i nic nie jest zapisane. `lock_timeout` jest
przywracany zaraz po pobraniu, więc nie wycieka na blokady wierszy kolejnych zapisów.

*Metryki.* `agent.assignment.contention{source=routing|dialer|callback|manual}` = WYŁĄCZNIE prawdziwa konkurencja (agent ma już
połączenie głosowe / `DIALING`). `agent.assignment.skipped{source, reason=status_changed|lock_timeout}` = pominięcie z innego
powodu (zmiana statusu agenta między wyzwalaczem a claimem w dialerze; zawieszona blokada). Dashboard: BE-183.

*Tani filtr w silniku (S7).* `DefaultRoutingEngine` dla kontaktów głosowych odrzuca (jednym zapytaniem wsadowym,
`ContactService#findAgentIdsWithVoiceLoad`) agentów z obciążeniem głosowym, w tym sticky; jest to optymalizacja z fail-open,
gwarancją pozostaje blokada + sprawdzenie przy zapisie. Bez niego agent z dzwoniącym `ASSIGNED`, wciąż `AVAILABLE` w Redis,
byłby wybierany raz po raz (transakcja + blokada na próbę, do `MAX_ROUTING_ATTEMPTS`).

*Ścieżki objęte wyłącznością:* routing PHONE (każda kolejka, w tym ponowienia i polling), dialer progresywny, przydział z
limitem async (ta sama blokada), manual dialer `POST /api/dialer/manual/call` (P1: blokada + sprawdzenie +
`dialing_agent_id` w jednej transakcji = ten sam claim co dialer; agent z połączeniem lub `DIALING` dostaje 409).

*Ścieżki POZA blokadą (pełna lista; wszystkie to stan sprzed BE-230, nie regresja):*
1. **Transfer bezpośredni do agenta** (`TwilioTelephonyAdapter`: INSERT od razu `ASSIGNED`; starszy adapter / ponowna
   dostawa: `RoutingServiceImpl#onDirectAgentAssignment` -> `ContactService#assignQueuedContactForTransfer`, `exclusiveVoice=false`).
   Świadoma decyzja (S3): cel wybrał człowiek, a klient jest już w konferencji agenta - odmowa `AGENT_BUSY` zostawiłaby go na
   `QUEUED` bez agenta; obie ścieżki jednego transferu zachowują się teraz tak samo. Agent docelowy może dostać drugi kontakt
   głosowy także sekwencyjnie. Follow-up: kontrola/ostrzeżenie w UI przed transferem do zajętego agenta albo sprawdzenie pod blokadą.
2. **Połączenie wychodzące inicjowane przez agenta** (INSERT `QUEUED` + `agent_id` po `initiateCall` w adapterze telefonii).
   Zapis jest widziany jako obciążenie przez pozostałe ścieżki, ale sam nie bierze blokady; okno wyścigu = od decyzji do
   commitu INSERT-a (setki ms przy wywołaniu Twilio przed INSERT-em).
3. **Callback agenta (`ScheduledCallbackExecutor`) - domknięty (P1 + BE-237).** Przed inicjacją idzie bramka
   `CampaignContactRepository#checkAgentVoiceFree` (blokada agenta + sprawdzenie; zajęty/lock timeout -> callback wraca do
   `PENDING`). Okno od zwolnienia blokady do INSERT-a kontaktu w `initiateCall` (pełny RTT Twilio) pokrywa sam wiersz
   `scheduled_callback`: trzecia część predykatu `OccupiedSlot.VOICE_LOAD_CONDITION_SQL` traktuje `status = 'PROCESSING'`
   z `updated_at` młodszym niż `OccupiedSlot.CALLBACK_RESERVATION_TTL_SECONDS` (120 s) jako obciążenie głosowe agenta
   (routing, dialer, manual, batch routingu - jedno źródło SQL). Bramka callbacku wyklucza własny `callback_id`
   (`IS DISTINCT FROM`), więc callback nie blokuje sam siebie. `updated_at` ustawia trigger `trg_callback_updated_at`
   (każdy UPDATE), więc zawieszony `PROCESSING` przestaje blokować po TTL, a `OrphanedDialingReaper` resetuje go po
   `dialer.dialing-reaper.stale-after-minutes` (min. 5 min): jest kontakt z `callback_id` -> `COMPLETED`, brak -> `FAILED` (decyzja właściciela: crash między Twilio a INSERT-em kontaktu jest nieodróżnialny od „nie wykonano", a drugie połączenie do klienta jest gorsze - bez automatycznego ponowienia, supervisor planuje ręcznie; WARN z id bez PII, licznik `callback.processing.reset{outcome=completed|failed}`; `FAILED` dopuszcza V154). Dla callbacku kampanijnego w tej samej instrukcji zwalniany jest powiązany `campaign_contact` (DIALING bez właściciela, którego reaper DIALING nie widzi) wg reguły reapera DIALING: `NO_ANSWER` z opóźnieniem kampanii albo `NOT_REACHED` po wyczerpaniu prób, nigdy `PENDING`/`CALLBACK`; tylko rekord nadal w DIALING bez `dialing_agent_id` (licznik `dialer.orphaned_dialing.reaped`). Luka crash między INSERT-em kontaktu a zapisem kluczy Redis `dialer:call:*` (BE-265): callback `PROCESSING` -> `COMPLETED` (kontakt istnieje), ale rekord kampanii zostawał w DIALING bez właściciela (handler rozłączenia nie ma klucza Redis, reaper DIALING wymaga właściciela). Zamyka ją trzecia reguła reapera (`RELEASE_AFTER_FINISHED_CALLBACK_SQL`, wykonywana w tej samej pętli zaraz po resecie `PROCESSING`, więc jeden przebieg rozstrzyga oba): rekord DIALING z `dialing_agent_id IS NULL` i `updated_at` starszym niż `max(5, stale-after-minutes)`, powiązany z callbackiem przez istniejące `scheduled_callback.campaign_contact_record_id` + `campaign_id` (V054; bez nowej kolumny), którego callback jest zakończony (`COMPLETED`/`FAILED`/`CANCELLED`, także soft-deleted: usunięty zakończony callback nadal dowodzi dialu) i zakończony dla TEGO dialu - heurystyka `scheduled_callback.updated_at >= campaign_contact.last_attempt_at` (`markAsDialingForCallback` ustawia `last_attempt_at`, późniejszy zapis COMPLETED/FAILED przesuwa `updated_at` callbacku ponad nią, więc starszy callback zwykle nie pasuje; twardego klucza per dial brak). Callback BIEŻĄCEGO dialu jest w locie `PENDING`/`PROCESSING`, a każdy taki niekasowany callback rekordu blokuje regułę (NOT EXISTS; soft-deleted PENDING nie blokuje). Reguła trójdrożna na kontaktach z `contact.callback_id` (V040) tego callbacku: kontakt OTWARTY (QUEUED/ASSIGNED/ACTIVE/ON_HOLD) albo zamknięty/zmieniony później niż próg temu (webhook rozłączenia może jeszcze rozliczać rekord) -> rekord nietknięty (zwolnienie dałoby drugie połączenie); tylko zamknięte kontakty -> zwolnienie; BRAK kontaktu (callback `FAILED` ustawiony przed crashem, kontakt usunięty) -> też zwolnienie jak „mogło wyjść" (nieodróżnialne od utraconego INSERT-u, a drugie połączenie jest gorsze), nigdy PENDING/CALLBACK. Zwolnienie: `NO_ANSWER` albo `NOT_REACHED` po wyczerpaniu prób; opóźnienie: kontakt zamknięty (połączenie na pewno się odbyło) = zwykłe `retry_delay` jak `PLACED_CLOSED_SQL`, brak kontaktu („mogło wyjść") = `max(retry_delay, 5 min)`; CTE N1 (BE-237, zawieszony PROCESSING bez kontaktu) też ma floor 5 min. Kompromis: crash po zapisie FAILED po jednoznacznym odrzuceniu Twilio (`TelephonyException`), a przed `revertDialingToCallback`, zwalnia rekord do NO_ANSWER z opóźnieniem zamiast CALLBACK (nieodróżnialne od nieznanego wyniku). Pozostałe: `dialing_agent_id` czyszczone, `next_attempt_at` czyszczone przy NOT_REACHED (`next_attempt_at` czyszczone), `dialing_agent_id` wyczyszczone; późne rozłączenie nadal zamienia taki rekord w `COMPLETED` (reguła BE-266). WARN z id rekordów (bez PII), licznik `dialer.orphaned_dialing.reaped{source=callback_completed}`. Bez migracji: lookup kontaktu po `idx_contact_callback_id`, zbiór kandydatów (stare DIALING bez właściciela) jest normalnie pusty.
   DIALING callbacku nadal ma `dialing_agent_id = NULL` CELOWO (BE-173 M-1). Bez migracji (indeks
   `idx_scheduled_callback_agent_status`). Ograniczenie: dwa callbacki tego samego agenta brane równolegle przez DWIE
   instancje widzą nawzajem swój `PROCESSING` i oba cofają się do `PENDING` na ten tick - w praktyce wyklucza to
   ShedLock `ScheduledCallbackExecutor_executeScheduledCallbacks` (jedna instancja na cykl).
4. **Okno „INSERT kontaktu po claimie"** dialera/manual: między commitem claimu a INSERT-em kontaktu agenta chroni go rekord
   `DIALING` z `dialing_agent_id` (widoczny w predykacie), więc to nie jest dziura; dziurą jest tylko to, czego rekord
   nie obejmuje (pkt 2).
5. **Predictive:** brak (kampanie PREDICTIVE wykluczone z `dialPass`). **IVR:** wstawia `QUEUED` bez agenta i idzie przez
   routing (objęty). `acceptIfAssigned` (ASSIGNED -> ACTIVE) nie zwiększa obciążenia, a reset `ASSIGNED -> QUEUED` je zwalnia.

*Wydajność (S4, follow-up, nie zrobione).* Sonda obciążenia dotyka wszystkich partycji `contact` (brak `started_at`) i
wykonuje się w sekcji krytycznej per agent; plan z indeksem `idx_contact_agent_phone_load` potwierdzony tylko `EXPLAIN` na małej
bazie dev. Do zrobienia: `EXPLAIN (ANALYZE, BUFFERS)` na danych zbliżonych do produkcji (wiele partycji) i ewentualne
ograniczenie `started_at >= now() - interval`.

Testy: `AgentVoiceExclusivityIntegrationTest`, `AgentVoiceExclusivityDialerRaceIntegrationTest`,
`AgentVoiceExclusivityGatesIntegrationTest`, `AgentAssignmentLockIntegrationTest` (prawdziwy Postgres, x100 + kontrole).
Kontrola „check bez locka" (ten sam check i UPDATE, bariera między nimi, bez advisory locka) daje podwójny przydział w
każdej iteracji - to ona dowodzi, że blokada jest konieczna; kontrola „bez checku i locka" tylko sprawdza, że asercja
niezmiennika potrafi się odpalić.
Dług: wiersze `shedlock` usuniętych kolejek (`RoutingQueue_*`) nie są
czyszczone (do BE-228). `initiateCall` nie ma klucza idempotencji: timeout HTTP PO utworzeniu połączenia po stronie Twilio
cofa claim do PENDING i numer może zostać wybrany ponownie (zachowanie sprzed BE-173).

### 4.7 Cache lokalne a wiele instancji (BE-179)

Przy więcej niż jednej replice backendu każdy stan trzymany w pamięci JVM jest per instancja. Dwa przypadki
rozwiązane w BE-179, reszta - inwentarz z oceną ryzyka.

**Unieważnianie `TwilioTelephonyAdapter.clientCache` (Caffeine, max 100, TTL 15 min):**

- `TenantTwilioConfigServiceImpl` (`saveConfig`, `deleteConfig` - jedyne ścieżki zapisu/rotacji/usunięcia
  `TenantTwilioConfig`, czyli poświadczeń klienta REST; `TenantServiceImpl.updateTwilioConfig` zapisuje tylko numer i
  callback w `tenant.config` i klienta nie dotyczy) publikuje lokalnie `TwilioConfigChangedEvent(tenantId)`.
- Dwa niezależne listenery `@TransactionalEventListener(AFTER_COMMIT, fallbackExecution = true)` (kolejność
  wykonania nieistotna i niegwarantowana, wyjątek w AFTER_COMMIT nie cofa commitu): adapter unieważnia wpis lokalnie
  (działa także gdy Redis leży), `TwilioConfigInvalidationPublisher` publikuje przez `CacheInvalidationBus` na kanał
  Redis pub/sub `cc:cache:invalidate:twilio-client`.
- Komunikat = wyłącznie `tenantId` (UUID jako tekst); poświadczenia nigdy nie opuszczają bazy/serwisu. Zdarzenie jest
  per tenant - masowa zmiana to N małych komunikatów, bez globalnego przeładowania.
- Każda instancja, także nadawca, ma subskrypcję zarejestrowaną w `init()` adaptera. Echo do nadawcy jest zamierzone
  (idempotentne; `instanceId` w payloadzie złamałby zasadę "sam tenantId").
- **Wyścig odbudowy:** `resolveRestClient` używa atomowego `clientCache.get(key, loader)`. Caffeine wykonuje loader pod
  blokadą klucza, a `invalidate` czeka na jego koniec, więc unieważnienie w trakcie ładowania (konfiguracja czytana
  przed commitem) nie zostanie nadpisane późnym `put` starego klienta (`TwilioClientCacheRaceTest`). Zostaje
  nieusuwalne okno commit -> odbiór komunikatu na innych instancjach (milisekundy), w którym inna instancja może
  jeszcze użyć starego klienta.
- **Odporność:** `CacheInvalidationBus.publish` nigdy nie rzuca. Awaria Redis = log WARN + licznik
  `cc.cache.invalidation.publish.failures{channel}`, zapis konfiguracji (już zacommitowany) nie jest cofany.
  Pub/sub jest fire-and-forget, więc TTL 15 min zostaje siatką bezpieczeństwa dla zgubionego komunikatu (także dla
  instancji odłączonej od Redis w chwili publikacji). Metryki: `cc.cache.invalidation.published|received|
  handler.failures`. Zły payload (nie-UUID, pusty, binarny) jest liczony i logowany jako klasa wyjątku + obcięty,
  zsanityzowany fragment (max 64 znaki), listener działa dalej. Brak debouncingu per tenant jest świadomy:
  unieważnienie jest idempotentne i kosztuje jedną odbudowę klienta, a debounce z przednią krawędzią mógłby połknąć
  drugą zmianę tuż po pierwszej i zostawić stare poświadczenia.
- **Założenie bezpieczeństwa:** Redis działa w sieci zaufanej, a ACL nie daje `PUBLISH` nieuprzywilejowanym klientom.
  Spreparowany komunikat może co najwyżej unieważnić wpis (koszt: odbudowa klienta z bazy); nie podmieni poświadczeń.
  Zalew komunikatów ogranicza ograniczony executor (niżej).
- Dodanie kolejnego cache lokalnego per tenant: nowa wartość `CacheInvalidationChannel`, `bus.subscribe(...)` w
  inicjalizacji beana (przed startem kontenera) i `bus.publish(...)` po commicie zmiany.

**Kontener subskrypcji Redis (`PubSubListenerContainer`, wspólny dla BE-175):**

- W spring-data-redis 3.3.5 `RedisMessageListenerContainer.start()` czeka na rejestrację pierwszej subskrypcji
  (do 2 s) i przy nieosiągalnym Redis rzuca od razu `RedisListenerExecutionFailedException`: pierwsza próba nie jest
  ponawiana, ponawiane są dopiero odzyskiwania po udanej subskrypcji (`recoveryInterval`). Samo uruchomienie kontenera
  jako beana (SmartLifecycle) wywaliłoby `refresh()` kontekstu przy martwym Redis, więc kontener nie startuje
  automatycznie (`isAutoStartup() == false`); startuje go `PubSubListenerContainerSupervisor` po zakończeniu
  refreshu, w wątku w tle, z retry/backoffem 1 s do 30 s (`stop()` + `start()` przy każdej próbie). Aplikacja wstaje
  więc bez Redis, a subskrypcje podnoszą się po jego powrocie (test `contextStartsWithRedisDown...`).
  Po pierwszym sukcesie utratę i powrót połączenia obsługuje sam kontener (`recoveryInterval` 5 s).
- Executory są ograniczone: jeden wątek trzyma subskrypcję (`redis-pubsub-subscription-`), pula 2 wątków z kolejką 256
  wykonuje listenery (`redis-pubsub-dispatch-`). Pełna kolejka odrzuca komunikat (log co 10 s +
  `cc.pubsub.dispatch.rejected`) - akceptowalne dla idempotentnych unieważnień z TTL jako siatką. Komunikaty NIE są
  dostarczane w kolejności (2 wątki). Dlatego fan-out WebSocket (BE-175, §4.8) NIE reużywa tego beana, tylko tworzy
  własną instancję tej samej klasy z jednym wątkiem dispatchu i większą kolejką (ten bean jest `@Primary`).

**`WaitTimeEstimationServiceImpl`:** lokalny `lastKnownAgentCounts` usunięto. `getQueueStats` czyta
`availableAgents` ze współdzielonego `cache:queue:stats:{queueId}` (zapisuje go job EWT co 30 s, TTL 60 s, więc dane
mają do ok. 60 s przy opóźnionym jobie; weryfikowane jest pole `tenantId`). Gdy wpisu brak (stan normalny: kolejka lub
tenant nieaktywny, pierwsze 30 s kolejki, job stoi) czyta krótki cache `cache:queue:agents:{tenantId}` (TTL 15 s, w
Redis, więc współdzielony), a dopiero gdy i jego brak - liczy z sesji agentów (SCAN `session:agent:*`) i zapisuje
wynik do tego cache. Klucze sesji nie zawierają tenanta, więc SCAN nie da się zawęzić; zamiast tego jego
częstotliwość spada do ok. raz na tenant na 15 s. Użycie fallbacku: `cc.ewt.stats.fallback{result=cache_hit|scan}`.
Uzasadnienie: stan już istnieje w Redis (zero dodatkowych zapisów w ścieżce normalnej), jeden GET na żądanie jest
tani, a wynik nie zależy od zwycięzcy blokady ShedLock.

**Inwentarz stanu lokalnego (stan na BE-179):**

| Miejsce | Co trzyma | Ryzyko nieaktualności per instancja | Rekomendacja |
|---|---|---|---|
| `TwilioTelephonyAdapter.clientCache` (Caffeine) | `TwilioRestClient` per tenant (klient REST) | było wysokie (stare poświadczenia do 15 min) | rozwiązane w BE-179 (pub/sub + TTL) |
| `WaitTimeEstimationServiceImpl.lastKnownAgentCounts` | liczba agentów per tenant | było wysokie (0 na instancjach bez joba) | rozwiązane w BE-179 (Redis) |
| `@Cacheable` (`AdminMetricsServiceImpl`, 4 cache names) przez `RedisCacheManager` | metryki admina | niskie - cache współdzielony w Redis, TTL 30 s-20 min | OK |
| `ReportsServiceImpl` (ręczny cache `StringRedisTemplate`) | raporty | niskie - Redis, TTL 5 min | OK |
| `AgentPresenceRegistry.lastTouch` (`ConcurrentHashMap`) | throttling zapisu obecności per sesja WS | niskie - sesja WS jest związana z jedną instancją; to tylko throttle, prawda w Redis | OK |
| `RoutingServiceImpl.passesRunning/passesDirty` | tenanci z trwającym przebiegiem backlogu | niskie - wyłącznie dedup w JVM; poprawność chroni blokada Redis/DB (BE-173) | OK |
| `AgentPresenceSweeper.running` (`AtomicBoolean`) | reentrancja joba | niskie - per instancja z założenia; wykluczenie między instancjami przez ShedLock | OK |
| `AgentPresenceSweeper.startedAt/redisUnhealthy/redisRecoveredAt` (`volatile`) | karencja obecności po starcie i stan zdrowia Redis tej instancji | niskie-średnie - per instancja z założenia; przy rolling deploy każda replika ma własne okno karencji (`startedAt`), stan zdrowia Redis może się chwilowo różnić między replikami | OK, świadomie per instancja |
| `CircuitBreakerState.consecutiveFailuresByInstallation` | licznik błędów wtyczki | było średnie - bezpiecznik otwierał się niezależnie na każdej instancji | rozwiązane w BE-178 (licznik lokalny + propagacja OPEN/CLOSED, §4.9) |
| `PluginRegistryImpl`, `PluginRuntimeManagerImpl.activeHandles` | załadowane wtyczki i classloadery | było wysokie - instalacja/revoke/upgrade na jednej instancji nie zmieniały rejestru pozostałych do restartu | rozwiązane w BE-178 (zdarzenia Redis + rekoncyliacja z DB + leniwe ładowanie, §4.9) |
| `IvrEngineServiceImpl.pending*` (5 map) | kontekst konferencji/promptów między webhookami Twilio | wysokie - kolejny webhook tego samego połączenia może trafić na inną replikę (brak sticky) i zgubić kontekst | ticket BE-177 (już w planie EPIC-33) |
| `MockTelephonyAdapter.sessions/contactIdToCallId` | sesje atrapy telefonii | nie dotyczy produkcji (profil mock/dev) | OK |
| `SimpleBroker` WebSocket (STOMP) | subskrypcje i dostarczanie zdarzeń WS | było wysokie (zdarzenie z jobu/instancji A nie docierało do sesji na B) | rozwiązane w BE-175 (ADR-14, opcja B: Redis pub/sub -> lokalny SimpleBroker, §4.8) |

Brak nowych ticketów: wszystkie ryzyka wysokie/średnie są już pokryte przez BE-175/177/178.

### 4.8 Fan-out zdarzeń WebSocket między instancjami (BE-175, ADR-14 opcja B)

Każda instancja ma własny `SimpleBroker` (sesje WS są zawsze lokalne). Zdarzenie opublikowane przez
`WebSocketEventBroadcaster` (jedyny punkt wejścia; `RabbitToWebSocketRelay`, `SupervisorMetricsService`,
`WaitTimeEstimationServiceImpl`, `ContactAssignmentMonitor` itd. wołają wyłącznie jego) trafia do sesji na KAŻDEJ
instancji. Destynacje (`/topic/user/{id}/events`, `/topic/tenant/{id}/queue|agents|supervisor`); od BE-235 snapshot kolejki idzie jedną publikacją na
`/topic/tenant/{id}/queue`, a `agents` (tylko SUPERVISOR/ADMIN) nie ma producenta.

```
broadcaster.sendToX(...)                                  (WebSocketEventBroadcasterImpl: try/catch, nie rzuca)
 -> WebSocketFanoutPublisher.publish(dest, tenantId, event)
      1. walidacja dest (StompDestinations) + zgodność tenanta; IllegalArgumentException = błąd programisty
      2. serializacja RAZ konwerterem SimpMessagingTemplate (ten sam JSON co przed BE-175)
      3. WebSocketLocalDispatcher.deliver -> lokalny SimpleBroker (synchronicznie, niezależnie od Redis)
      4. (fanout.enabled) koperta {v,src,dest,tenantId,ts,payload} -> kolejka 4096 -> JEDEN wątek -> Redis PUBLISH
Redis kanał cc:ws:fanout (websocket.fanout.channel)
 -> wsFanoutListenerContainer (1 wątek dispatchu, kolejka 8192) -> WebSocketFanoutSubscriber.onMessage
      rozmiar -> JSON -> wersja -> src == własny? ignoruj -> dest w allow-liście -> tenant koperty == tenant dest
      -> WebSocketLocalDispatcher.deliver -> lokalny SimpleBroker
```

**Dlaczego tak.**
- *Lokalna dostawa przed Redis, echo własnej koperty ignorowane (`src`)*: brak duplikatu lokalnie i działanie przy
  martwym Redis. Wywołujący nigdy nie czeka na Redis (komenda ma timeout 2 s): odbiorcy to konsumenci RabbitMQ, joby i
  wątki żądań.
- *Jeden wątek publikujący i jeden wątek dispatchu + `setPreservePublishOrder(true)`*: model wątków Springa:
  `brokerChannel` jest SYNCHRONICZNY (`ExecutorSubscribableChannel` bez executora - `SimpleBroker` wykonuje się w
  wątku nadawcy: lokalnie wątek wywołujący, zdalnie jedyny wątek dispatchu), a do przetasowania dochodzi dopiero na
  wielowątkowym `clientOutboundChannel` (zapis do sesji). Stąd: 1 wątek publikujący -> 1 połączenie Redis -> 1 wątek
  dispatchu zachowuje kolejność jednego nadawcy do wejścia brokera odbiorcy, a `WebSocketConfig` włącza
  `registry.setPreservePublishOrder(true)` (dekorator `OrderedMessageChannelDecorator` na `clientOutboundChannel`,
  kolejność per sesja), co daje kolejność end-to-end do klienta (test `noDuplicatesAndOrderPreservedEndToEnd`: 40
  zdarzeń, 3 sesje na 2 instancjach, dokładna kolejność). Koszt dekoratora do zmierzenia w BE-184 (razem z
  przepustowością jednego wątku dispatchu: instancja odbiorcza wykonuje całą pracę `SimpleBroker` na jednym wątku -
  wąskie gardło szeregowe przy tenantach z setkami sesji na `/queue`). Między różnymi nadawcami kolejność nie jest
  określona (competing consumers, zegary). Wspólny kontener BE-179 (2 wątki dispatchu) przestawiałby zdarzenia, dlatego
  fan-out ma własną instancję `PubSubListenerContainer` (`WebSocketFanoutConfig`) z tym samym cyklem życia (bez
  autostartu, `PubSubListenerContainerSupervisor`, recovery 5 s).
- *Koperta niesie JSON gotowy do wysłania*: odbiorca nie deserializuje zdarzenia, tylko przekazuje bajty do brokera
  (`MESSAGE` frame identyczny z lokalnym).
- *RabbitMQ relay bez zmian*: kolejki `cc.queue.ws-relay-*` mają stałe nazwy (competing consumers), więc zdarzenie
  konsumuje jedna instancja i dopiero ona rozsyła je przez Redis. Kolejki per instancja zdublowałyby dostawę.
- *Duplikaty z jobów `@Scheduled` bez locka (review M1)*: "raz" dotyczy zdarzeń z Rabbita i jobów z ShedLock. Jedyny
  job publikujący na WS bez `@SchedulerLock` to `RoutingServiceImpl#pollAvailableAgents` (klasa T; przegląd wszystkich
  `@Scheduled` korzystających z broadcastera: `SupervisorMetricsService`, `ContactAssignmentMonitor`,
  `WaitTimeEstimationServiceImpl` mają ShedLock). Jego snapshot `QUEUE_UPDATE` szedłby z N instancji do każdej
  sesji N razy, więc poll publikuje przez `WebSocketEventBroadcaster#sendToTenantQueueOncePerWindow`: bramka
  `WebSocketOncePerWindowGate` (Redis `SET NX PX`, klucz `ws:once:queue-agent-update:{tenantId}`, okno = 0,8 x
  `dialer.agent-poll-interval-ms`) przepuszcza jedną instancję na okno klastra, pozostałe nie budują nawet snapshotu
  (oszczędzają zapytanie). Wybór: najtańszy poprawny - bez nowego ShedLocka i bez zmiany semantyki jobu; snapshot jest
  idempotentny, a bramka stosuje się WYŁĄCZNIE do pollu (zdarzeniowe aktualizacje zawsze wychodzą, bo
  stłumione byłoby utracone). Redis niedostępny = fail open (i tak lokalnie). Alternatywa "nie broadcastuj przy pustej
  kolejce" odrzucona: poll jest siatką bezpieczeństwa także dla czyszczenia sidebaru.

**Środowiska na wspólnym Redis.** Kanał (`cc:ws:fanout:<env>`) i klucze bramki (`ws:once:<env>:...`) niosą segment
środowiska. Domyślnie to pierwszy aktywny profil, więc dwa środowiska z tym samym profilem (np. staging i prod na
profilu `prod`) na jednym Redis MUSZĄ mieć różne `WEBSOCKET_FANOUT_ENV`, inaczej wymieniają zdarzenia WS i tłumią sobie
snapshoty. Bramka raz-na-okno przy błędzie Redis wchodzi w backoff (`publish-backoff-ms`) i przy
`websocket.fanout.enabled=false` jest pomijana, żeby nie blokować wątku `@Scheduled` na timeoucie komendy (2 s).
Unicast: koperta MUSI nieść tenant (nadawca bez tenanta dostarcza tylko lokalnie, `dropped{publish,tenant_missing}`;
odbiorca dropuje `tenant_missing` i `principal_unknown`); brak lokalnej sesji to `ignored{no_local_session}`.
Przebieg routingu wymuszony koalescencją (`passesDirty`) w trakcie pollu publikuje snapshot bezpośrednio, tylko pierwszy
przebieg pollu przechodzi przez bramkę.

**Zamykanie.** `@PreDestroy` publishera dopycha zakolejkowane koperty (`awaitTermination` ok. 2 s, potem `shutdownNow`),
kontener dispatchu robi to samo; zdarzenia po zamknięciu liczone jako `shutdown`, nie `publish_queue_full`.

**Odporność (Redis niedostępny).** Aplikacja startuje (supervisor), sesje WS nie są zrywane, zdarzenia dochodzą do
sesji instancji publikującej. Pierwszy nieudany PUBLISH uruchamia backoff `websocket.fanout.publish-backoff-ms`
(2 s): w tym czasie zdarzenia nie są wysyłane do Redis, tylko liczone (`ws.fanout.dropped{direction=publish,
reason=redis_unavailable}`, WARN co 10 s). Po powrocie Redis subskrypcja podnosi się sama (recovery kontenera), a
publikacja wznawia po backoffie. Zdarzeń z przerwy NIE odtwarzamy (at-most-once, FE-152 przeładowuje stan po
reconnect). Pełna kolejka publikacji (`publish_queue_full`) i pełna kolejka dispatchu (`dispatch_queue_full`) też
odrzucają z licznikiem.

**Konfiguracja** (`websocket.fanout.*`, patrz `application.yml`): `enabled` (domyślnie `true`; `false` = tylko
dostawa lokalna, poprawne wyłącznie dla jednej repliki), `channel` + `environment` (kanał = `<channel>:<środowisko>`, domyślnie pierwszy aktywny profil, `WEBSOCKET_FANOUT_ENV`),
`instance-id` (opcjonalny prefiks; losowy sufiks per proces jest ZAWSZE doklejany, więc repliki ze wspólną konfiguracją
nie ignorują siebie nawzajem),
`max-message-bytes` (262144; nadawca nie rozsyła większych - dostarcza lokalnie i liczy `oversize`, odbiorca odrzuca),
`publish-queue-capacity`, `publish-queue-max-bytes` (budżet bajtowy kolejki publikacji, 32 MiB; same sztuki x 256 KiB to
~1 GiB), `dispatch-queue-capacity` (2048; worst case 512 MiB przy zdarzeniach o maksymalnym rozmiarze, typowo ~2 MiB;
budżetu bajtowego po stronie odbiorcy nie ma, bo kolejka należy do executora kontenera - do rozważenia w BE-184),
`publish-backoff-ms`. Limit `max-message-bytes` zostaje 256 KiB (nie 64 KiB): snapshot `QUEUE_AGENT_UPDATE` dużej
kolejki (setki kontaktów x ~200 B) łatwo przekracza 64 KiB, a przekroczenie = cicha utrata synchronizacji między
instancjami; rozmiary mierzy histogram `ws.fanout.envelope.bytes{direction}`.

**Metryki:** `ws.fanout.published{topic}`, `received{topic}`, `delivered{origin=local|remote}`,
`dropped{direction,reason}` (powody: `oversize`, `redis_unavailable`, `publish_queue_full`, `publish_queue_bytes`,
`shutdown`, `invalid_destination`, `malformed`, `unsupported_version`, `tenant_mismatch`, `no_local_session`,
`delivery_error`, `dispatch_queue_full`), `ignored{reason=self}` (własne koperty; przy N>1 repliki skok albo
"wszystko ignorowane" = zdublowane id), `coalesced{key}` (bramka okna), `envelope.bytes{direction}`, `lag` (timer;
zawiera skew zegarów między hostami), gauge `ws.fanout.publish.queue.size`. Zdrowie: komponent
`webSocketFanout` w `/actuator/health` (zawsze UP; `listening=false` = tryb lokalny/zdegradowany - instancja nie jest
wyjmowana z rotacji, bo nadal obsługuje swoje sesje).

**TenantContext.** Ścieżka nie korzysta z bazy ani RLS. `TenantContext` jest `InheritableThreadLocal`, więc wątki
robocze fan-outu (tworzone leniwie z dowolnego wątku wywołującego) czyszczą odziedziczony kontekst przy starcie
(publisher) i na początku `onMessage` (subscriber); nic nie jest ustawiane, więc nie ma `restore`.

**Izolacja tenantów i zaufanie do kanału.** Odbiorca stosuje tę samą allow-listę destynacji co SUBSCRIBE
(`StompDestinations`); dla tematów tenanta wymaga zgodności tenanta koperty z tenantem destynacji. Dla
`/topic/user/{id}/events` wymaga lokalnej sesji użytkownika w `SimpUserRegistry` (brak = drop `no_local_session`,
czyli też optymalizacja N x fan-in) i zgodności tenanta koperty z tenantem principala sesji (`StompPrincipal`;
`null` w kopercie nie da się zweryfikować i przechodzi). **Podpis HMAC (BE-242):** nadawca podpisuje kopertę
(`sig`, `WebSocketChannelSigner`, HMAC-SHA256 po nazwie kanału i polach `v,src,dest,tenantId,ts,payload`), odbiorca weryfikuje
podpis ZANIM zaufa jakiemukolwiek polu (zły/brak = drop `bad_signature`/`missing_signature`/`stale_signature`, licznik
`ws.channel.signature.rejected{channel="fanout"}`); sekret wspólny z kanałem sterowania sesjami (opis, rotacja i tryb przejściowy:
rozdział 2.6 i `DEPLOYMENT.md`). Poprawny podpis nie zastępuje walidacji odbiorcy (allow-lista, tenant, lokalna sesja).
Zostaje założenie sieci zaufanej + hasła Redis (ACL: BE-241). Nie stosować `convertAndSendToUser` do unicastu między instancjami
(regułą jest `/topic/user/{id}/events` przez broadcaster).

**Kryteria BE-176 - co zamknięto, a czego nie.**
- ZAMKNIĘTE: A -> B dla `/user/...` (tj. `/topic/user/{id}/events`) i `/topic/...`; zdarzenie dla agenta bez sesji bez
  błędu i bez odtwarzania po reconnect; brak wycieku między tenantami; awaria/powrót Redis bez restartu aplikacji
  (zamiast "restart brokera" z oryginału: opcja B nie ma brokera STOMP); test w zwykłym `mvn verify` (ok. 45 s);
  2 konteksty Spring na wspólnym Redis (Testcontainers); nowe: raz-na-okno dla snapshotu z pollu bez locka (M1) na
  2 instancjach.
- NIE ZAMKNIĘTE / odstępstwa: (1) "SupervisorMetricsService publikuje raz na interwał mimo 2 instancji" - brak testu
  na 2 instancjach ze współdzielonym ShedLockiem (wymaga Postgresa i dwóch pełnych kontekstów; ShedLock jobów jest
  pokryty testami BE-171/BE-172, a fan-out go nie zmienia); (2) IT nie używa Postgresa (fan-out go nie dotyka;
  Postgres + Redis + RabbitMQ w jednym pełnym kontekście pokrywa tylko `FullApplicationContextStartupTest`, jedna
  instancja); (3) RabbitMQ w IT niepotrzebny (kontekst slice nie ma relay) - relay nie jest testowany między
  instancjami; (4) 5000 sesji i obciążenie (BE-184).

**Testy.** `WebSocketFanoutPublisherTest`, `WebSocketFanoutSubscriberTest` (w tym podpisy, rotacja, tryb przejściowy),
`WebSocketChannelSignerTest`, `StompDestinationsTest` (jednostkowe);
`WebSocketFanoutPropertiesTest`, `WebSocketOncePerWindowGateTest`, `RoutingServiceTest` (poll vs zdarzenie),
`WebSocketFanoutCrossInstanceIntegrationTest` (BE-176: 2-3 konteksty Spring na wspólnym Redis z Testcontainers, prawdziwy
Tomcat/STOMP/`WebSocketConfig`; dostawa A->B dla trzech tematów, brak duplikatów i kolejność, izolacja tenantów,
sfałszowane koperty, brak odtwarzania, `enabled=false`, awaria Redis przez `TcpForwarder`: start instancji przy
martwym Redis, degradacja, powrót bez restartu, brak zdarzeń z przeszłości); `FullApplicationContextStartupTest`
sprawdza beany fan-outu w pełnym kontekście prod (Postgres + Redis + RabbitMQ).

### 4.9 Synchronizacja runtime wtyczek między instancjami (BE-178, ADR-09)

Wtyczki działają in-process (ADR-09), więc `PluginRegistryImpl`, `PluginRuntimeManagerImpl.activeHandles` (classloadery!)
i `CircuitBreakerState` są stanem KAŻDEJ instancji. Przed BE-178 instalacja/odwołanie na instancji A nie zmieniały B do
restartu. **Źródło prawdy to DB** (`tenant_plugin_installation.enabled`, `plugin_version.status`); instancje
zbiegają do niej trzema niezależnymi mechanizmami, więc żadna pojedyncza awaria nie zostawia instancji nieaktualnej na stałe.

```
admin (instancja A)                     Redis cc:plugin:sync:<env>                 instancja B
 enable/disable/rollback/uninstall  ->  INSTALLATION_CHANGED{tenant,installation} -> reconcileInstallation(DB) -> load/unload/reload
 revoke                             ->  VERSION_REVOKED{pluginVersionId}          -> (weryfikacja w DB) unloadByVersion
 licznik błędów >= 5                ->  CIRCUIT_OPENED / CIRCUIT_CLOSED           -> CircuitBreakerState.applyRemote
okresowo, na KAŻDEJ instancji (syncTick co 5 s, pełny przebieg co 30 s i po (re)subskrypcji): DB -> load/unload/reload
leniwie: brak handle w ścieżce wywołania -> DB (cooldown per tenant) -> load
```

- **Zdarzenia** (`PluginSyncBus`, `PluginSyncEnvelope`): kanał z sufiksem środowiska (`plugins.sync.channel` +
  `PLUGINS_SYNC_ENV`), id instancji z losowym sufiksem, ignorowanie własnych zdarzeń, limit rozmiaru, walidacja kształtu,
  metryki `plugin.sync.{published,received,ignored,dropped,lag,publish.failures}`. Koperta niesie WYŁĄCZNIE identyfikatory
  (tenant, instalacja, wersja) - nigdy konfigurację ani uprawnienia. Zdarzenie to PODPOWIEDŹ: odbiorca zawsze czyta DB
  (stan, nie delta), więc zgubienie, duplikat i zmiana kolejności nie psują stanu. Dedykowany kontener pub/sub
  (`pluginSyncListenerContainer`, 1 wątek, supervisor z backoffem - aplikacja startuje bez Redis); publikacja po commicie DB
  w kontrolerach (`PluginAdminController`, `PluginRevokeController`), nigdy nie rzuca (awaria Redis = log + licznik).
- **Podpis HMAC koperty (BE-245).** Koperta niesie pole `sig` (HMAC-SHA256, base64url) po nazwie kanału i polach
  `v,src,type,tenantId,installationId,pluginVersionId,ts`. Mechanizm i sekret są WSPÓLNE z kanałami `cc:ws:*`
  (`WebSocketChannelSigner`/`WebSocketHmacProperties`: `WEBSOCKET_HMAC_SECRET`, `..._PREVIOUS_SECRET` przy rotacji,
  `..._ACCEPT_UNSIGNED` w trybie przejściowym; porównanie w stałym czasie, okno świeżości, brak sekretu na prod = brak
  startu - jeden bean, więc kanał wtyczek nie może zostać bez ochrony). `sig` musi być KANONICZNYM base64url (bez paddingu,
  białych znaków i niezerowych nieużywanych bitów ostatniego znaku - inaczej `bad_signature`), a klucz guarda powtórek to
  kanoniczna postać bajtów podpisu (`WebSocketChannelSigner#canonicalSignature`) - jeden podpis ma dokładnie jeden wpis, więc
  jego warianty tekstowe nie omijają ochrony przed powtórką (dotyczy też kanałów `cc:ws:*`). Własne zdarzenia (`self`) są
  rozpoznawane DOPIERO po weryfikacji podpisu: sfałszowana koperta z `src` = id tej instancji liczy się jako `bad_signature`.
  Dwie identyczne koperty tej samej instancji w tej samej milisekundzie mają identyczny podpis - druga jest `replay`
  (zachowanie świadome: zdarzenie to podpowiedź, stan czyta się z DB). Guard jest w pamięci instancji: po restarcie jest
  pusty (okno powtórki = okno świeżości, maks. 5 min; skutek dla wtyczek = jedna zbędna rekoncyliacja). `PluginSyncBus` weryfikuje podpis (i powtórkę
  tego samego podpisu, `WebSocketReplayGuard`) PRZED przekazaniem koperty do serwisu; odrzucenie liczą: wspólna metryka
  `ws.channel.signature.rejected{channel=plugin-sync,reason}` oraz `plugin.sync.ignored{reason}`
  (`missing_signature|bad_signature|stale_signature|replay`). Odrzucona koperta jest nieszkodliwa dla spójności -
  rekoncyliacja z DB nadrabia ją w <= 30 s.
- **Zmiana `installationConfig` (BE-245).** `PluginAdminController#updateConfig` woła po commicie
  `PluginRuntimeSync#installationConfigChanged`: instancja admina sama planuje rekoncyliację tej instalacji (własne zdarzenie
  jest ignorowane jako `self`), pozostałe dostają `INSTALLATION_CHANGED`. Rozstrzyga ODCISK konfiguracji
  (`PluginConfigFingerprint`, SHA-256 odszyfrowanego `installation_config`, zapamiętany w `PluginInstanceHandle` przy
  `load()`): gdy odcisk w DB różni się od odcisku uchwytu, `applyDesiredState` odładowuje wtyczkę (`onDeactivate`), zeruje
  obwód i ładuje ją od nowa (`onActivate` z nową konfiguracją; akcja `plugin.sync.correction{action=reload_config}`).
  Odcisk jest liczony z KANONICZNEJ postaci JSON (klucze posortowane na każdym poziomie; `null`/puste/`{}`/JSON `null` to
  jedno „brak konfiguracji"), więc inna kolejność kluczy nie wywołuje zbędnego przeładowania. Przeładowanie (unload + load)
  wykonuje JEDNO wywołanie pod jedną blokadą instalacji na wykonawcy priorytetowym `load` (BE-244; wcześniej bulk) -
  wykonawca zdarzeń niczego nie odładowuje, więc stara instancja obsługuje ruch do chwili podmiany (brak okna bez
  uchwytu, także przy pełnej kolejce `load`).
  To samo robi okresowa rekoncyliacja (`needsAction`), więc zgubione zdarzenie jest nadrabiane w <= 30 s. Odcisk, a nie
  `updated_at`: kolumna jest przesuwana także przez aktualizacje `health_status`, a szyfrogram AES-GCM zmienia się przy
  każdym zapisie. Brak migracji. Odcisk żyje tylko w pamięci i nie jest nigdzie wystawiany. Jeśli nowa konfiguracja
  uniemożliwia `onActivate`, wtyczka zostaje niezaładowana na wszystkich instancjach (backoff `failed-load-backoff-ms`)
  do poprawienia konfiguracji; ŚWIADOMIE bez automatycznego rollbacku konfiguracji, ale NIE po cichu (R1/W2, patrz
  „Koordynacja `health_status`" niżej). Wpis w `plugin_invocation_log` świadomie NIE jest tworzony: wiersz wymaga punktu
  rozszerzenia i statusu wywołania, a aktywacja nie jest wywołaniem. `PluginAdminController#updateConfig` zwraca 200 także
  wtedy, gdy samo rozgłoszenie zmiany rzuci (zapis jest już zacommitowany; WARN, rekoncyliacja nadrobi).
- **Koordynacja `health_status` w DB (BE-245 W2, V153).** `DEGRADED` ma dwie przyczyny, które nie mogą się nawzajem
  nadpisywać, a stan w pamięci jednej instancji nie może być źródłem prawdy (wyścig A/B, restart). Przyczyna ma własną kolumnę
  `tenant_plugin_installation.degraded_reason` (V153; enum `DegradedReason`): `CIRCUIT_OPEN` (obwód po
  `CIRCUIT_FAILURE_THRESHOLD`=5 kolejnych błędach wywołań) albo `CONFIG_LOAD_FAILED` (porażka ładowania po zmianie
  `installation_config`; zero nieudanych WYWOŁAŃ - wtyczka nie została załadowana). `consecutive_failure_count` jest
  WYŁĄCZNIE licznikiem porażek (wcześniejsze kodowanie przyczyny licznikiem było przeciążoną kolumną). Niezmiennik
  „`degraded_reason IS NOT NULL` <=> `health_status = 'DEGRADED'`" pilnuje APLIKACJA (miękki CHECK w V153 - rolling deploy):
  KAŻDY UPDATE zmieniający `health_status` ustawia/czyści przyczynę w TYM SAMYM zapytaniu. Wszystkie zapisy to warunkowe UPDATE-y (CAS) w
  `TenantPluginInstallationRepository`: `markDegradedByConfigLoad` (tylko `HEALTHY -> DEGRADED/CONFIG_LOAD_FAILED`, nie rusza
  licznika; nie nadpisuje obwodu ani `DISABLED_BY_ADMIN`; idempotentne), `clearDegraded(includeCircuit)` (tylko z `DEGRADED`;
  bez `includeCircuit` tylko przyczyna `CONFIG_LOAD_FAILED`; czyści przyczynę i licznik), `clearCircuitDegraded` (tylko
  `DEGRADED/CIRCUIT_OPEN` + zalegający licznik `HEALTHY`; czyści przyczynę). Obwód zapisuje `DEGRADED/CIRCUIT_OPEN` przez
  `PluginRegistrationService#markDegradedByCircuit` -> `TenantPluginInstallationRepository#markDegradedByCircuit`
  (UPDATE pary z warunkiem `health_status <> 'DISABLED_BY_ADMIN'`: opóźniony zapis obwodu nie wskrzesza wyłączonej przez admina
  wtyczki; ogólny `updateHealthStatus` usunięty - miał jednego wołającego i furtkę poza CAS). `insert` z `DEGRADED` bez przyczyny
  rzuca `IllegalArgumentException` (jak niespójna para). Przejście do `HEALTHY` lub
  `DISABLED_BY_ADMIN` zawsze zeruje przyczynę; `enable`/`disable` (`updateEnabled`) nie zmieniają statusu, więc i pary.
  Semantyka:
  1. **Porażka ładowania po zmianie samej konfiguracji** (flaga `configReloadInstallations` związana z wersją i checksumem JAR;
     porażka po zmianie wersji/JAR nie jest „konfiguracyjna") -> KAŻDA nieudana próba robi CAS
     `HEALTHY -> DEGRADED/CONFIG_LOAD_FAILED` (instancja, która nadal zawodzi, oznacza wiersz ponownie po tym, jak inna go
     zdjęła). Metryka `plugin.sync.config_reload.failed` liczy SERIĘ raz, kolejne próby serii to
     `plugin.sync.config_reload.retry`.
  2. **Udane ładowanie** zdejmuje `DEGRADED/CONFIG_LOAD_FAILED` (restart, leniwy load, nowa instancja). Jeśli stan obwodu
     został wcześniej zresetowany (zmiana instalacji przez admina / przeładowanie - bramka skasowana na każdej instancji),
     zdejmuje `DEGRADED` KAŻDEJ przyczyny: naprawa konfiguracji przy otwartym obwodzie kończy się `HEALTHY`.
  3. **Restart:** handle załadowany przez `PluginRuntimeStartupLoader` nie przechodzi przez `tryLoad`, więc rekoncyliacja
     JEDNORAZOWO na handle porównuje wiersz z DB: aktualny handle + efektywna przyczyna `CONFIG_LOAD_FAILED` = nieaktualny
     znacznik konfiguracji -> CAS go zdejmuje (jednorazowo, żeby nie „migać" z instancją, która zawodzi gdzie indziej).
  4. **Obwód** (`CircuitBreakerState`) zapisuje `HEALTHY` wyłącznie przez `clearCircuitDegraded`: nie zdejmuje
     `CONFIG_LOAD_FAILED`. `DEGRADED/CIRCUIT_OPEN` pozostaje widokiem administracyjnym (obwód nie czyta DB, decyzja właściciela).
  5. Zapis DB obwodu jest best-effort (BE-246 R-A): zdarzenie `CIRCUIT_OPENED/CLOSED` jest publikowane PRZED zapisem, a wyjątek
     DB jest łapany (WARN) - nie gubi wyniku wtyczki i nie wychodzi z listenera (duplikat wywołania).
  **Pierwszeństwo przyczyn (zamyka dawną „znaną granicę"):** obwód NADPISUJE `CONFIG_LOAD_FAILED` przez `CIRCUIT_OPEN` (żywa
  wtyczka, która zawodzi >= 5 razy, to świeższy i mocniejszy sygnał; zapis jest bezwarunkowy), a porażka konfiguracji NIGDY
  nie nadpisuje `CIRCUIT_OPEN` (CAS tylko z `HEALTHY`). Po powrocie obwodu na `HEALTHY` trwająca porażka konfiguracji
  samonaprawia widok: najbliższa nieudana próba ładowania znów robi CAS `HEALTHY -> DEGRADED/CONFIG_LOAD_FAILED`. Przyczyna
  jest teraz jawna, więc zmiana przyczyny nie jest już efektem ubocznym kodowania licznikiem.
  **Fallback legacy (rolling deploy):** `DEGRADED` z `degraded_reason IS NULL` (zapis starej instancji) jest interpretowany z
  licznika (`>= CIRCUIT_FAILURE_THRESHOLD` -> `CIRCUIT_OPEN`, inaczej `CONFIG_LOAD_FAILED`) w jednym miejscu w Javie
  (`TenantPluginInstallation#effectiveDegradedReason`) i jego bliźniaku SQL w repozytorium (`CIRCUIT_DEGRADED`/`CONFIG_DEGRADED`);
  przyczynę ignoruje się, gdy `health_status <> 'DEGRADED'`. Oba miejsca oznaczone „remove after strict CHECK migration
  (DB follow-up)" - po zaostrzeniu CHECK (plan w nagłówku V153) fallback usuwamy. API admina (`TenantPluginInstallationDto`)
  wystawia `degradedReason` (nullable, wartość efektywna); frontend może pokazać przyczynę przy badge `DEGRADED`.
- **Flapping `clearDegraded(includeCircuit=true)` vs `CONFIG_LOAD_FAILED` innej instancji (samonaprawialne).** Po resecie
  obwodu (zmiana admina + udane ładowanie) `clearDegraded(includeCircuit=true)` zdejmuje KAŻDĄ przyczynę, także
  `CONFIG_LOAD_FAILED` ustawione chwilę wcześniej przez INNĄ instancję, której ładowanie właśnie zawiodło. Skutek: przejściowe
  `HEALTHY <-> DEGRADED` do następnej nieudanej próby tej instancji (<= `failed-load-backoff-ms`, 60 s), która ponownie robi CAS
  `HEALTHY -> DEGRADED/CONFIG_LOAD_FAILED`. Świadomie bez dodatkowej koordynacji (stan konfiguracji i tak zbiega z DB);
  precedencja obwód > konfiguracja bez zmian.
- **Kwarantanna `onActivate` a `enable`/`rollback` (BE-244).** `PluginAdminController#enable` i `#rollback` (jedyne endpointy
  admina wołające `PluginRuntimeManager#load`; 409 opisany w OpenAPI z ProblemDetail) przy `PluginQuarantinedException` (kwarantanna LUB limit osieroconych) zwracają
  409 Conflict z ProblemDetail (`type=.../plugin-quarantined`, `detail` z pozostałym czasem kwarantanny albo liczbą osieroconych) zamiast ogólnego 500
  (`GlobalExceptionHandler`); stan DB i rozgłoszenie zmiany pozostają nietknięte. Pozostałe `PluginActivationException` nadal 500.
- **Uszkodzony `installation_config` (BE-245 W3).** Lista „wszystkie włączone" pomija pojedynczy nieczytelny wiersz (ERROR z
  id, metryka `plugin.sync.installation.skipped{reason=decrypt|format}`), ale awaria SYSTEMOWA (rotacja/zły klucz
  `app.encryption.secret`) nie może wyglądać jak „zero wtyczek": gdy pominięto wszystkie wiersze (>= 1) albo więcej niż
  połowę, `InstallationConfigUnreadableException` przerywa odczyt tenanta. Odczyt cross-tenant pomija nieczytelnego tenanta
  (wynik częściowy + ERROR), a rzuca dopiero gdy nigdzie nic nie dało się odczytać - rekoncyliacja kończy się wtedy
  `plugin.sync.reconcile{result=error}` i nic nie zmienia w załadowanych wtyczkach; `PluginRuntimeStartupLoader` loguje ERROR
  „NIE ZAŁADOWANO ŻADNEJ wtyczki" (start nie pada, rekoncyliacja ponawia).
- **Rekoncyliacja** (`PluginRuntimeSyncServiceImpl#syncTick`): `@Scheduled` na KAŻDEJ instancji, **świadomie bez ShedLock**
  (klasa I w tabeli §4.6 - ShedLock uruchomiłby ją na jednej instancji, a rekoncyliowany jest stan pamięci każdej).
  Bezpieczna na wielu instancjach: tylko odczyty DB + `load`/`unload` jednej instalacji (single-flight, striped locks).
  Uruchamia się też natychmiast po (re)subskrypcji kanału (zdarzenia z czasu awarii Redis przepadły, DB nie). Koszt: jedno
  zapytanie per tenant co 30 s per instancja (`findAllEnabledAcrossAllTenants`; pre-check bez pełnego skanu - follow-up, wymaga
  obejścia RLS niezgodnego z CLAUDE.md). Karencja `plugins.sync.unload-grace-ms` (60 s) chroni WYŁĄCZNIE handle załadowane poza
  serwisem synchronizacji (admin `enable` ładuje runtime PRZED flagą w DB); handle załadowany przez rekoncyliację/leniwą ścieżkę
  (DB mówiła `enabled`) jest zwalniany bez karencji. Odwołana wersja zawsze bez karencji.
- **Wyścigi (po CR BE-178):** każda zmiana stanu JEDNEJ instalacji (zdarzenie, rekoncyliacja, leniwe ładowanie) biegnie pod
  blokadą per instalacja i czyta DB WEWNĄTRZ sekcji krytycznej tuż przed działaniem; ładuje tylko gdy instalacja nadal
  `enabled` (nieaktualna migawka/zdarzenie nie wskrzesi wyłączonej wtyczki). `PluginAdminController#disable` odładowuje
  ponownie PO commicie flagi. Model wykonawców - patrz „Model wykonawców (BE-244)" niżej: disable i enable nie stoją za
  wolnym ładowaniem ani za przebiegiem okresowym. Faza 2 odwołania
  (`onDeactivate`) biegnie równolegle per uchwyt (pula `plugin-dispose`). Publikacja zdarzeń: `afterCommit`, gdy aktywna
  transakcja (egzekwowane w `PluginRuntimeSyncServiceImpl`, nie konwencją wołających). Wywołanie z fazy `afterCommit` INNEJ
  synchronizacji (R6) też publikuje: Spring nie wywoła `afterCommit` świeżo zarejestrowanej synchronizacji, więc ta sama
  akcja jest rejestrowana także na `afterCompletion(STATUS_COMMITTED)` (dokładnie raz; rollback nic nie publikuje).
  `PluginInvocationConsumer` stosuje limit raportu `FAILED` PRZED deserializacją payloadu (R4).
- **Walidacja zdarzeń:** para (tenantId, installationId) musi zgadzać się z lokalnym handle (inaczej `plugin.sync.ignored
  {reason=tenant_mismatch}`); zdarzenia obwodu dla instalacji niezaładowanej są ignorowane; `VERSION_REVOKED` dla wersji
  nieistniejącej w DB jest ignorowane (nie jest potwierdzeniem); przy awarii DB odładowanie jest fail-safe, ale blokada
  ponownego ładowania wersji to wpis z TTL 120 s (zbiór ograniczony do 256 wpisów tymczasowych) - trwałe wpisy tylko po
  potwierdzeniu `REVOKED` w DB lub z lokalnego endpointu. `load()` wycofujące się po odwołaniu bezwarunkowo wyrejestrowuje
  uchwyt (brak "ducha" w `PluginRegistry`).
- **Kill switch (`REVOKED`)**: `VERSION_REVOKED` obsługiwany na osobnym wątku (nigdy za wolnym `load`), po tanim
  potwierdzeniu `REVOKED` w DB (podrobiony komunikat nie wyłączy wtyczek; awaria weryfikacji = odwołanie stosowane mimo to).
  `unloadByVersion` jest dwufazowe: najpierw wyrejestrowanie WSZYSTKICH uchwytów wersji (od tej chwili nikt ich nie wywoła),
  potem `onDeactivate` (do 10 s/wtyczkę). Lokalny zbiór odwołanych wersji zamyka wyścig z `load()` w toku.
  **Opóźnienie:** zwykle dziesiątki ms (pub/sub); przy zgubionym zdarzeniu lub awarii Redis - najbliższy `syncTick`
  (`reconcile-interval-ms`, domyślnie 30 s). Zmiana kolejności w `unload()` (wyrejestrowanie PRZED `onDeactivate`) sprawia, że
  `disable`/`uninstall` też są skuteczne natychmiast, a nie po `onDeactivate`.
- **Circuit breaker - decyzja: licznik LOKALNY + propagacja stanu.** `isOpen` jest na ścieżce krytycznej
  (`PRE_CONTACT_CONNECT`, 2 s) i pozostaje odczytem pamięci. Instancja, której licznik osiągnie próg (5), publikuje
  `CIRCUIT_OPENED`; pozostałe otwierają obwód lokalnie. Zmiana instalacji przez administratora resetuje obwód na wszystkich
  instancjach. Odrzucone: licznik w Redis (round-trip na każde wywołanie, także udane, i awaria Redis i tak wymusza licznik
  lokalny). Stan NIE jest odtwarzany z `health_status=DEGRADED` (decyzja właściciela, tury 80 i 83; DB to widok
  administracyjny, po restarcie obwód startuje zamknięty).
- **Half-open / TTL obwodu (BE-246).** Otwarty obwód - lokalny ORAZ otwarty zdalnie - po `plugins.circuit-breaker.open-ttl`
  (`PLUGINS_CIRCUIT_BREAKER_OPEN_TTL`, domyślnie 60 s; liczone od otwarcia lokalnego albo od ostatniego `CIRCUIT_OPENED`)
  przepuszcza JEDNO próbne wywołanie naraz na instancję. API jest jawne: `tryAcquire(id)` zwraca `Permit`
  (`CLOSED` = zwykłe wywołanie, `PROBE` = jedyna próba z unikalnym tokenem dzierżawy, `DENIED` = pomiń jako `CIRCUIT_OPEN`);
  `isOpenReadOnly(id)` to odczyt BEZ efektu ubocznego (health/UI). Wołający (`ExtensionPointPublisherImpl`,
  `PluginInvocationConsumer`) rejestrują wynik przez `recordResult(permit, ...)` i w `finally` wołają `release(permit)`, więc
  niezłapany wyjątek (np. `CancellationException`) nie zostawia dzierżawy (gdyby i to zawiodło, wygasa po kolejnym TTL).
  Wynik liczy się WYŁĄCZNIE wywołaniu z tokenem próby: wynik starego wywołania `CLOSED` (rozpoczętego przed otwarciem obwodu)
  nie zamyka go ani nie odnawia TTL, a wynik próby z wygasłą/zresetowaną dzierżawą jest ignorowany (brak flappingu). Udana próba
  zamyka obwód, zeruje licznik, publikuje `CIRCUIT_CLOSED` (zamyka obwód na pozostałych instancjach) i zapisuje `HEALTHY` w DB (CAS, best-effort, po publikacji);
  nieudana otwiera go ponownie z nowym TTL i publikuje `CIRCUIT_OPENED` (pozostałe odnawiają własny TTL). TTL każdego otwarcia
  ma jitter (`plugins.circuit-breaker.open-ttl-jitter`, domyślnie +/-10%), żeby instancje otwarte jednym zdarzeniem nie próbowały
  w tej samej milisekundzie; każda instancja ma własną dzierżawę, więc po TTL idzie co najwyżej N równoległych prób (N = liczba
  instancji), nie jedna globalna. Okresowa rekoncyliacja sprząta bramki/liczniki instalacji niezaładowanych lokalnie
  (`retainOnly`); zdarzenie `CIRCUIT_OPENED` dla instalacji niezaładowanej lokalnie jest ignorowane już przy odbiorze. Obwód otwarty zdalnie NIE czeka już na restart - zamyka go udana próba na dowolnej instancji. Half-open dotyczy
  WYŁĄCZNIE obwodu: `REVOKED`/kill switch (wyładowanie wtyczki) i wyłączenie instalacji są bez zmian. Konsekwencja: co TTL
  jedno realne wywołanie (także `PRE_CONTACT_CONNECT` z budżetem 2 s) trafia do wtyczki, która ostatnio zawodziła.
- **Checksum JAR (BE-246).** `load()` liczy SHA-256 pobranych bajtów JAR i porównuje z `plugin_version.checksum_sha256`
  PRZED zapisem na dysk i zbudowaniem classloadera; niezgodność = odmowa załadowania (`PluginActivationException`, backoff
  `failed-load-backoff-ms`) - magazyn obiektów nie rewaliduje treści przy odczycie, a nadpisanie wersji w miejscu
  (`overwrite=true`) zmienia wiersz i klucz obiektu w osobnych krokach. Uchwyt pamięta zweryfikowany checksum oraz
  rozmiar+mtime lokalnej kopii. Rekoncyliacja (zdarzenie i okresowa) przeładowuje wtyczkę (akcja
  `plugin.sync.correction{action=reload_jar}`), gdy (a) checksum wersji w katalogu różni się od zapamiętanego (porównanie
  napisów, bez I/O - to wykrywa nadpisanie JAR tej samej wersji `plugin_version.id`), albo (b) lokalna kopia zniknęła lub
  zmieniła się: tani `stat` (rozmiar+mtime) co przebieg, pełny hash TYLKO gdy `stat` różni się od zaakceptowanego (sam
  `touch` z tą samą treścią jest zapamiętany i nie jest hashowany ponownie). Bez migracji (kolumna istnieje od V074).
  **Weryfikacja PRZED wyładowaniem (review BE-246 W3).** Przy przeładowaniu z powodu zmiany JAR/wersji/konfiguracji
  rekoncyliacja najpierw woła `PluginRuntimeManager#verifyJarBeforeReload` (pobranie + SHA-256 względem katalogu; poprawny JAR
  jest zachowany dla następnego `load()`, więc bez drugiego pobrania), dopiero potem `unload` + `load` pod jednym lockiem
  instalacji (R2 z BE-245). Niezgodność = odmowa przeładowania: stary uchwyt dalej obsługuje ruch, WARN +
  `plugin.sync.reload.refused`, backoff `failed-load-backoff-ms` (zmiana administratora go kasuje). Dzięki temu nadpisany w S3,
  a niezacommitowany/wycofany JAR nie zamienia działającej wtyczki w wyładowaną na wszystkich instancjach. `REVOKED` i
  wyłączenie NIE przechodzą tej weryfikacji (wyładowanie natychmiast). Stan `jarStatAccepted`/backoffu jest sprzątany przy
  każdym wyładowaniu i w okresowej rekoncyliacji.
- **`PluginAssetController` a instancja niezrekoncyliowana (BE-246).** Gdy `findActiveHandle` jest puste, kontroler woła
  `PluginRuntimeSync#ensureInstallationLoaded(installationId)` zamiast zwracać 404: rozwiązuje tenant po id (żądanie nie ma
  tenantu - `PluginCatalogQueryService#findEnabledInstallationAcrossTenants`, pętla po tenantach jak
  `findAllEnabledAcrossAllTenants`, bez obchodzenia RLS), ładuje zwykłą rekoncyliacją jednej instalacji (więc `REVOKED`,
  wyłączona i będąca w backoffie kończą jako 404) na wykonawcy `bulk`, a wątek HTTP czeka co najwyżej
  `plugins.sync.asset-lazy-load-timeout-ms` (3 s); po limicie 503 + `Retry-After: 2` (ładowanie trwa w tle, kolejne żądanie
  dostaje 200). Endpoint jest publiczny, więc koszt O(tenanci) na nieznane id jest ograniczony: cache negatywny
  (Caffeine: `maximumSize` 10 000 + `expireAfterWrite` = `lazy-sync-cooldown-ms`; po zapełnieniu nadal zapamiętuje nowe wpisy,
  wcześniej ręczna mapa przestawała), współbieżne żądania o to samo id współdzielą jedno ładowanie, max
  `asset-lazy-load-max-inflight` (8) RÓŻNYCH id naraz (nadmiar = od razu 503 + `Retry-After`, `result=shed`; BE-244 N1), a liczba wątków HTTP czekających na TO SAMO
  wolne ładowanie jest ograniczona (`asset-lazy-load-max-waiters`, 4; nadmiar = od razu 503 + `Retry-After`, metryka
  `result=waiters_shed`). Metryka `plugin.sync.asset.lazy{result}`. Od BE-244 ta ścieżka ma WŁASNY wykonawca `asset` i
  globalny rate limit PRZED skanem (patrz niżej) - atakujący z losowymi UUID nasyci co najwyżej `asset`, nigdy rekoncyliacji
  ani kill switcha.
- **Model wykonawców (BE-244).** Pięć niezależnych pul w `PluginRuntimeSyncServiceImpl`, każda z JEDNYM rodzajem pracy
  (wątki są demonami, startują z czystym `TenantContext`):

  | Wykonawca | Wątki / kolejka (domyślnie) | Co robi | Pełna kolejka |
  |---|---|---|---|
  | `event` | `sync-threads` 2 / `sync-queue-capacity` 256 | szybka część zdarzenia `INSTALLATION_CHANGED`: unload wyłączonej/odwołanej instalacji (`dispose` SYNCHRONICZNIE pod blokadą instalacji); klucz koalescencji trzymany do KOŃCA zadania | `dropped{reason=sync_queue_full}` + WARN; rekoncyliacja nadrabia |
  | `load` (priorytetowy) | `load-threads` 2 / `load-queue-capacity` 64 | (prze)ładowanie po zdarzeniu: enable, zmiana wersji/JAR/konfiguracji - unload starej i load nowej instancji w JEDNYM wywołaniu pod blokadą | `dropped{reason=load_queue_full}` + WARN; rekoncyliacja nadrabia |
  | `bulk` | 1 / 64 | przebieg okresowy `reconcileAll` i synchronizacja tenanta w tle (`requestTenantSync`) | `dropped{reason=sync_queue_full}` |
  | `asset` | `asset-lazy-load-threads` 2 / `asset-lazy-load-queue-capacity` 16 | leniwe rozwiązanie instalacji po id dla publicznego `PluginAssetController` (skan O(tenanci)) | `dropped{reason=asset_queue_full}`, odpowiedź 503 + `Retry-After` (N1; wcześniej 404) |
  | `revoke` | 1 / 64 | faza 1 kill switcha (weryfikacja `REVOKED` w DB + `unloadByVersion`) | `dropped{reason=revoke_queue_full}` + ERROR; rekoncyliacja odładowuje wersję `REVOKED` |

  Konsekwencje: (1) zdarzenie `enable`/zmiana wersji nie czeka za `reconcileAll`, który może trwać minuty przy wielu JAR-ach
  (wcześniej obie ścieżki dzieliły jednowątkowy `bulk`); (2) `unload` zdarzenia nie jest wyprzedzany przez `enable` tej samej
  instalacji - obie ścieżki biorą tę samą blokadę instalacji, a `PluginRuntimeManagerImpl#unload` robi `detach` (natychmiast,
  instancja przestaje obsługiwać ruch) ORAZ `dispose` (`onDeactivate` do `plugins.lifecycle.callback-timeout-ms`) pod JEDNĄ
  blokadą `KeyedLocks`, więc `load()` tej samej instalacji (także wołany bezpośrednio przez admin `enable`) startuje dopiero po
  zamknięciu classloadera starej instancji; (3) kill switch (`unloadByVersion`) świadomie NIE bierze tej blokady - jest
  dwufazowy (faza 1 natychmiast na `revoke`, `onDeactivate` równolegle na `plugin-dispose`) i nigdy nie czeka na wolną wtyczkę.
  **Brak head-of-line blocking jednej instalacji (BE-244 W1).** Klucz koalescencji `pendingInstallations` (tenant:instalacja)
  jest trzymany do KOŃCA zadania, nie do jego startu: kolejne zdarzenia tej samej instalacji w trakcie przebiegu tylko
  ustawiają flagę "dirty" i nie zajmują wątku; po zakończeniu zadanie atomowo zdejmuje klucz i - jeśli flaga była ustawiona -
  planuje JEDEN dodatkowy przebieg (czyta DB od nowa, więc nic nie ginie). Wiszący `onDeactivate`/`onActivate` instalacji X
  zajmuje więc co najwyżej JEDEN wątek `event`, a unload/disable instalacji Y nie czeka (test: wiszący unload X + 2 zdarzenia X,
  unload Y kończy się natychmiast). Duplikaty ładowań tej samej instalacji w kolejce `load` są koalescowane (`pendingLoads`,
  `plugin.sync.reconcile{result=coalesced}`), a odrzucenie przez pełną kolejkę `load` liczy też
  `plugin.sync.reconcile{result=load_queue_full}` (obok `dropped{load_queue_full}`). Znane ograniczenie: N RÓŻNYCH wiszących
  instalacji zajmuje N wątków `event` (do timeoutu 10 s + oczekiwanie w kolejce lifecycle); zwiększ `PLUGINS_SYNC_THREADS`,
  jeśli to obserwujesz. Ruch jest wtedy już odłączony, opóźnione są tylko kolejne zdarzenia.
  **Hierarchia blokad (R1)** - zawsze w tej kolejności, nigdy odwrotnie: `tenantLocks` (serwis) -> `installationLocks`
  (serwis) -> `loadLocks` (manager). Manager nie woła serwisu synchronizacji, a callbacki wtyczek biegną na puli lifecycle BEZ
  żadnej z tych blokad (wołający czeka z timeoutem), więc nawet callback wołający runtime kończy się timeoutem, nie zakleszczeniem.
  Kill switch nie bierze żadnej. Zapisane też w Javadocu `KeyedLocks`.
  **Zamknięcie (R4).** `@PreDestroy` serwisu zamyka 5 pul i czeka `awaitTermination` (wspólny limit 2 s); `@PreDestroy`
  menedżera robi to samo dla pul lifecycle i `plugin-dispose` (zadania w locie czytają DB/magazyn, które zamykają się zaraz po).
- **Rate limit leniwego ładowania assetów (BE-244, W2 z review BE-246).** Token bucket (`TokenBucket`, globalny dla
  instancji) sprawdzany PO cache'u negatywnym i po dołączeniu do ładowania już trwającego, a PRZED zleceniem skanu tenantów
  (N2: token jest pobierany dopiero po WYGRANIU slotu `putIfAbsent` i zwracany, gdy `asset` odrzuci zadanie). Konfiguracja
  `PluginSyncProperties` jest walidowana przy starcie (`@Validated`, `@Positive`; rate/burst/wątki/kolejki/timeouty > 0, N3):
  `asset-lazy-load-rate-per-second` (10) i `asset-lazy-load-rate-burst` (20). Nadmiar = 503 + `Retry-After` BEZ zapytania do
  DB (`plugin.sync.asset.lazy{result=rate_limited}`); odpowiedź nie zależy od istnienia id, więc nie jest wyrocznią. Limit
  jest globalny, nie per IP (publiczny endpoint za proxy - nagłówki źródła są podrabialne); jeden agresywny klient może więc
  chwilowo odbierać 503 także legalnym żądaniom o nieznane id, ale nie wpływa na rekoncyliację ani na ścieżki już załadowane
  (`findActiveHandle` poprzedza całą logikę). Docelowo jedno zapytanie po id poza RLS zamiast pętli po tenantach: BE-247.
- **Kwarantanna po timeoucie `onActivate` (BE-244, N2).** Callbacki cyklu życia biegną na ograniczonej puli
  (`plugins.lifecycle.max-threads`, 16, kolejka 64). JVM nie zatrzyma wątku wtyczki (`cancel(true)` tylko przerywa), więc
  timeout zostawia WĄTEK OSIEROCONY. Bez kwarantanny każda ponowna próba (backoff 60 s x każda instancja) parkowałaby kolejny
  wątek, aż pula się wyczerpie i żadna wtyczka żadnego tenanta nie da się załadować. Teraz `invokeWithTimeout` rozróżnia trzy
  porażki: (a) kolejka puli pełna albo zadanie nie dostało wątku przed timeoutem (czekało za osieroconymi) =
  `PluginLifecycleCapacityException` (metryka `plugin.lifecycle.rejected{callback}`) - NIE jest winą wtyczki i NIE zakłada
  kwarantanny; (b) callback wystartował i nie skończył = `PluginActivationTimeoutException` (`plugin.lifecycle.timeout{callback}`),
  a dla `onActivate` kwarantanna instalacji; (c) wyjątek/przerwanie = `PluginActivationException`. Kwarantanna jest związana z
  WERSJĄ i ODCISKIEM konfiguracji, z którymi nastąpił timeout (nowa wersja albo nowa konfiguracja to inne wejście = świeża próba
  od razu), trwa `plugins.lifecycle.quarantine-ttl-ms` (10 min), a kolejny timeout tego samego wejścia podwaja TTL do
  `quarantine-max-ttl-ms` (1 h). W kwarantannie `load()` rzuca `PluginQuarantinedException` PRZED pobraniem JAR i bez wątku
  puli (`plugin.lifecycle.quarantine{result=rejected}`; wejście: `result=entered` + jeden WARN). Udana aktywacja kasuje
  eskalację. Osierocone wątki zlicza gauge `plugin.lifecycle.orphaned` (maleje, gdy wątek faktycznie wróci); alarm na wartość
  `>= max-threads / 2`. Stan kwarantanny jest per instancja w pamięci (restart = świeża próba).
- **Osierocone wątki: odwołanie kontekstu i limity (BE-244 review, W2/W3).**
  *Odwołanie kontekstu (W2).* Osierocony wątek (timeout, kill switch, unload) trzyma `PluginContextImpl` z uprawnieniami
  tenanta, a zamknięcie classloadera blokuje tylko NOWE klasy. Dlatego każda instancja ma flagę `PluginRevocation`
  (współdzieloną przez uchwyt, konteksty `onActivate` i per-wywołanie oraz klientów), ustawianą PRZED zamknięciem classloadera:
  w `dispose` (unload, po `onDeactivate`), w fazie 1 `unloadByVersion` (kill switch - natychmiast, jeszcze przed
  `onDeactivate`) i przy timeoucie/błędzie `onActivate`. Sprawdza ją KAŻDA metoda kontekstu (`getCustomer`,
  `updateCustomerFields`, `getContact`, `appendContactNote`, `httpClient`, `dbClient`, `logger`, `config`) ORAZ obiekty,
  które wtyczka mogła zachować (`HttpEgressClient`, `DbEgressClient`, `PluginLogger`, `PluginConfig`, w tym odczyt
  odszyfrowanych sekretów): po odwołaniu `PluginRevokedException`. Zatrzymanie samego wątku nadal niemożliwe (ADR-09) - to
  odcięcie od API platformy, nie zabicie.
  *Limity osieroconych (W3).* Licznik osieroconych jest prowadzony per (tenant, `pluginKey`) i łącznie; klucz NIE zależy od
  odcisku konfiguracji, więc zmiana konfiguracji (dowolny fragment JSON, dostępny dla admina tenanta) nie daje darmowej
  kolejnej próby. `plugins.lifecycle.max-orphans-per-plugin` (2): po przekroczeniu `load()` tej wtyczki jest odrzucany
  (`PluginQuarantinedException`, 409) BEZ dotykania puli i pobrania JAR, do czasu aż sieroty faktycznie wrócą
  (`plugin.lifecycle.quarantine{result=orphan_limit}`). `plugins.lifecycle.max-orphans-total` (8): po jego osiągnięciu
  odrzucane są tylko wtyczki, które JUŻ mają osieroconego (zdrowa wtyczka nie płaci za cudzą). Timeout `onDeactivate`
  zakłada kwarantannę tak samo jak `onActivate` (wersja + odcisk). Pula lifecycle (16 wątków wspólnych) nie może więc zostać
  zapchana cyklami zmiany konfiguracji ani enable/disable jednej wiszącej wtyczki. Anulowane zadanie, które nie dostało wątku,
  jest usuwane z kolejki (`ThreadPoolExecutor#remove`, R3) - kolejka 64 nie zapełnia się zombie, a
  `PluginLifecycleCapacityException` z `RejectedExecutionException` oznacza naprawdę pełną kolejkę.
  *Niezmiennik "load po zakończeniu dispose" (R2).* Obowiązuje dla `unload` (disable, przeładowanie, unload admina: detach +
  `onDeactivate` + zamknięcie classloadera pod jednym lockiem). NIE obowiązuje dla ścieżki REVOKED: `unloadByVersion` odpina
  uchwyt bez locka, a `dispose` biegnie asynchronicznie na `plugin-dispose`, więc `load` nowej wersji tej samej instalacji może
  ruszyć przed końcem starego `onDeactivate`. Świadomy kompromis kill switcha (nie czeka nigdy); stara instancja ma już
  odwołaną flagę i własny classloader, więc nie ma dostępu do platformy.
- **`PluginInvocationConsumer`** (RabbitMQ): pusty `PluginRegistry.lookup` NIE znaczy "brak wtyczki". Konsument woła
  `ensureTenantLoaded(tenantId)` (leniwe doładowanie z DB: jedno zapytanie per tenant na `lazy-sync-cooldown-ms`,
  współbieżni wołający czekają na pierwszego, nieudana instalacja nie jest ponawiana przez `failed-load-backoff-ms`), potem
  ponawia lookup. Wynik: sukces; albo instalacja `enabled`, ale niezaładowalna -> kontrolowany wpis `FAILED` w
  `plugin_invocation_log` i ack (bez requeue - zepsuta wtyczka nie może krążyć retry -> DLQ; punkty fire-and-forget są
  at-most-once, a rekoncyliacja ponawia ładowanie; wpis jest JEDEN na (instalacja, punkt) na 60 s, tylko dla punktów
  deklarowanych w manifeście wtyczki, a `reason` to stały tekst + klasa wyjątku, nigdy tekst z kodu wtyczki); awaria samej DB propaguje się (retry/DLQ jak każdy błąd infrastruktury).
  Ścieżki z twardym budżetem (`PRE_CONTACT_CONNECT`, `MANUAL_ACTION`) NIE ładują synchronicznie - zlecają
  `requestTenantSync` w tle (to samo cooldown); bieżące wywołanie idzie bez wtyczki, następne ją widzi.
- **Izolacja tenantów:** klucze rejestru zawierają `tenantId`; każda jednostka pracy dotykająca wierszy tenanta przechodzi
  przez `withTenant` (zapisuje i PRZYWRACA kontekst wołającego - konsument RabbitMQ nie traci swojego `TenantContext`).
- **Inne zmiany:** `PluginRegistryImpl` na `CopyOnWriteArrayList` (zdarzenia z innych wątków czytają i zapisują rejestr
  współbieżnie); `PluginRuntimeManagerImpl.load()` jest idempotentne (zwraca istniejący uchwyt) i szeregowane per instalacja;
  `lifecycleExecutor` ograniczony (`plugins.lifecycle.max-threads`, domyślnie 16, kolejka 64) zamiast `newCachedThreadPool`
  (reszta budżetu zasobów: BE-180).
- **Follow-upy (poza zakresem):** pre-check kosztu rekoncyliacji O(tenanci) (BE-247/BE-180); wartości pul zależą od budżetu
  zasobów z BE-180 (domyślne są konfigurowalne i zachowawcze).
- **Ograniczenia znane:** (1) rolling deploy ze starą wersją (bez BE-178) - stara instancja nie nasłuchuje kanału i nie
  rekoncyliuje do restartu; (BE-246: tylko procedura w `DEPLOYMENT.md`, bez wersjonowania koperty; instancja ze stanem z
  BE-178, ale bez podpisu BE-245, jest nadrabiana rekoncyliacją <= 30 s przy `WEBSOCKET_HMAC_ACCEPT_UNSIGNED=true` na nowych);
  (2) lazy load `PluginAssetController` kosztuje jedno przejrzenie tenantów na nieznane id (ograniczone cache'em negatywnym
  i limitem, ale O(tenanci) - trwałe rozwiązanie wymaga zapytania poza RLS, ten sam temat co BE-247); (3) każda instancja trzyma
  własny cache JAR-ów na dysku i własne classloadery (pamięć x liczba instancji - zob. BE-180).
- **Testy:** `PluginRuntimeSyncCrossInstanceIntegrationTest` (dwa-trzy konteksty Springa, wspólny Redis z Testcontainers,
  wspólna "baza" i prawdziwe classloadery): włączenie/wyłączenie A -> B, odwołanie wersji A -> B w <= 5 s, instancja
  startująca po instalacji, zgubione zdarzenie naprawione rekoncyliacją, otwarcie/zamknięcie obwodu, wywołanie RabbitMQ
  na instancji bez handle (sukces) i z niezaładowalną instalacją (kontrolowany `FAILED`, bez burzy ładowań); testy
  jednostkowe `PluginSyncBusTest`, `PluginRuntimeSyncServiceImplTest`, `PluginRuntimeManagerImplSyncTest`,
  `CircuitBreakerStatePropagationTest`, `PluginInvocationConsumerLazyLoadTest`.
  BE-246: `CircuitBreakerStateHalfOpenTest` (zegar sztuczny: jedna próba naraz także współbieżnie, sukces/porażka próby, obwód zdalny,
  wygasanie dzierżawy, zwolnienie dzierżawy, stary in-flight wynik nie zamyka/nie otwiera obwodu, jitter TTL),
  `HalfOpenLeaseLeakTests` w `ExtensionPointPublisherImplTest`/`PluginInvocationConsumerTest` (wyciek dzierżawy po wyjątku), `PluginRuntimeSyncServiceImplJarTest` (zmiana checksumu/lokalnej kopii, `touch`, lazy load po id, limit czasu i
  współbieżności, odmowa przeładowania przy niezgodnym nowym JAR, limit czekających), `PluginCatalogQueryServiceImplTest`/
  `TenantPluginInstallationRepositoryTest` (pętla po tenantach z jawnym kontekstem RLS - jednostkowo, bo wariant na bazie wymaga Dockera), `PluginAssetControllerTest` (200 po lazy load, 503), rozszerzone IT (half-open + propagacja OPEN/CLOSED między
  instancjami, nadpisanie JAR bez zdarzenia, odmowa JAR niezgodnego z checksumem, `ensureInstallationLoaded`).

---

## 5. Integracje zewnętrzne

### 5.1 Telephony – Twilio Programmable Voice

`telephony.provider` (`mock` | `twilio`) wybiera implementację `TelephonyAdapter`:

- **`MockTelephonyAdapter`** (695 linii) – symulacja w pamięci + Redis, do dev/test.
  Aktywny przez `@ConditionalOnProperty(telephony.provider=mock)`. Tworzy rekord
  `contact` w DB **przed** publikacją `call.incoming` – UUID z DB staje się
  `contactId` w payloadzie WebSocket (obok `callId` jako String).
- **`TwilioTelephonyAdapter`** (3101 linii, `@Primary` gdy `twilio.enabled=true`) –
  integracja z Twilio REST API (`CallCreator`, `Call.UpdateStatus` – Twilio SDK
  10.1.5, `create/update(TwilioRestClient)`).

**Wzorzec konferencji Twilio** (zestawienie audio klient-agent + nagrywanie):
każde połączenie agenta tworzy dedykowaną konferencję `contact-{contactId}`;
`<Conference record="record-from-start">` + `recordingStatusCallback` →
`/api/telephony/webhook/twilio/recording`.

**Webhook handlery** (`TwilioWebhookController`, prefix
`/api/telephony/webhook/twilio`):

| Endpoint | Opis |
|---|---|
| `POST /voice` | TwiML dla połączenia przychodzącego (XML response) |
| `POST /dtmf` | obsługa wejścia DTMF (`<Gather>`) – zwraca TwiML |
| `POST /` (status callback, form-urlencoded) | status połączenia (ringing/in-progress/completed) |
| `POST /conference` | eventy konferencji (join/leave/end) |
| `POST /recording` | `recordingStatusCallback` → `TwilioRecordingDownloadService` → S3 |
| `POST /voicebot-recording` | nagranie segmentu audio dla voicebota |

**Wzorzec async webhook:** handler zwraca HTTP 204 natychmiast; logika wymagająca
wywołań Twilio REST API (`Conference.fetcher` itp.) wykonywana w `@Async`.
Bezpieczeństwo: weryfikacja `X-Twilio-Signature` przez `RequestValidator`
(`twilio.signature-validation-enabled`, domyślnie `true`, wyłączone w dev).

**Voice Access Token (JS SDK):** `GET /api/telephony/voice-token` –
`TwilioVoiceController` generuje token z `twilio.api-key-sid` /
`twilio.api-key-secret` / `twilio.twiml-app-sid`, z fallbackiem per-tenant
(`TenantTwilioConfig` – BE-059; klucze testowe muszą mieć ≥32 znaków).

**Per-tenant Twilio config (BE-056/057/059):** `TenantTwilioConfigService` –
upsert + maskowanie (UI nie widzi pełnego auth tokenu) + odszyfrowane DTO (tylko
do użytku wewnętrznego, np. `TwilioTelephonyAdapter`) + `TwilioConfigChangedEvent`
(odświeżenie cache adaptera).

**Transfer (BE-075/077):** `TransferController.GET /agents` –
`TransferAgentQueueRepository` (UNION 3 źródeł kolejek, batch query bez N+1).
`AgentCallController.POST /{callId}/transfer` deleguje do
`ContactService.initiateTransfer()` → `TelephonyAdapter.initiateTransfer()`.

### 5.2 WebSocket – kanały i eventy

```
Destinations (broker /topic, /user):
  /topic/tenant/{tenantId}/supervisor   – broadcast KPI/eventy do supervisorów
  /topic/tenant/{tenantId}/queue        – snapshot kolejki (QUEUE_UPDATE), wszystkie role tenanta (BE-235)
  /topic/tenant/{tenantId}/agents       – tylko SUPERVISOR/ADMIN; obecnie bez producenta
  /user/{userId}/events                 – unicast (np. PONG, przydział kontaktu)

App destinations (klient → serwer, prefix /app):
  /app/ping                             – heartbeat → odpowiedź PONG na /user/{userId}/events
```

**Relay RabbitMQ → WebSocket** (`domain/websocket/RabbitToWebSocketRelay`,
`WebSocketEventBroadcaster`, `WebSocketEvent`): eventy z `cc.events` (np.
`call.incoming`, `contact.assigned`, `agent.status.changed`,
`QUEUE_WAIT_UPDATE` z `WaitTimeEstimationService`,
`SupervisorMetricsPayload` z `SupervisorMetricsService`) są tłumaczone na
wiadomości STOMP i wysyłane na odpowiednie topiki/kolejki użytkownika.

**Resilience (status ASSIGNED):** gdy przydział kontaktu przez WebSocket nie
dotrze do agenta (np. rozłączenie), `ContactAssignmentMonitor` + status
`ASSIGNED` + `GET /api/agent/me/assigned-contact` pozwalają agentowi odzyskać
przydzielony kontakt po reconnect (V046).

### 5.3 Voicebot (Python/FastAPI, ASR+NLU)

Katalog `voicebot/app/` (FastAPI): `main.py`, `asr.py` (rozpoznawanie mowy –
Whisper), `nlu.py` (intencje), `summarize.py` (podsumowania), `session.py`,
`rabbit.py`.

Backend komunikuje się przez `domain/voicebot/VoicebotClient`
(`@ConditionalOnProperty(voicebot.enabled=true)`, domyślnie **wyłączone**):

```
HTTP POST {voicebot.url}/... (java.net.http.HttpClient, connectTimeout=1s)
  TurnRequest  { session_id, tenant_id, contact_id, audio_base64, audio_format, turn_number }
  TurnResponse { transcript, intent, confidence, escalate, response_text, continue_conversation, ... }

  TranscribeRequest  { audio_base64, audio_format }
  TranscribeResponse { transcript, language, confidence }
```

Naming: SNAKE_CASE (Pydantic) ↔ camelCase (Java) przez `ObjectMapper` z
`PropertyNamingStrategies.SNAKE_CASE`. Przy błędzie/timeout – `Optional.empty()`
+ WARN log → `IvrEngineService` wykonuje graceful degradation (fallback node,
np. przekierowanie do kolejki/agenta). Aktywowane przez `IvrNodeType.VOICEBOT`
w drzewie IVR. Uruchomienie: `docker compose --profile ai up -d`.

---

## 6. Async / messaging (RabbitMQ)

Konfiguracja: `infrastructure/config/RabbitMQConfig.java`.

### 6.1 Exchanges

| Exchange | Typ | Opis |
|---|---|---|
| `cc.events` | topic | eventy domenowe (call, contact, agent, campaign, email) |
| `cc.audit` | topic | eventy audytu |
| `cc.notifications` | topic | notyfikacje |
| `cc.dlx` | direct | dead letter exchange (wszystkie kolejki mają DLQ) |

### 6.2 Kolejki i konsumenci

| Kolejka | Routing key | Konsument | Cel |
|---|---|---|---|
| `cc.queue.call-events` | `call.#` | `RabbitToWebSocketRelay` | broadcast eventów połączeń do WS |
| `cc.queue.contact-routing` | `contact.queued` | `RoutingService` | przydział kontaktu do agenta (TTL 30s) |
| `cc.queue.agent-status` | `agent.status.#` | `RoutingService` | odświeżenie kolejki po zmianie statusu agenta |
| `cc.queue.audit-log` | `audit.#` | `AuditLogConsumer` | zapis do `audit_log` |
| `cc.queue.campaign-dialer` | `campaign.contact.#` | (dialer-related) | eventy wybierania numerów kampanii |
| `cc.queue.notifications` | `#` | – | ogólne notyfikacje |
| `cc.queue.csv-import` | – | – | (rezerwa importu CSV) |
| `cc.queue.dead-letter` | `dlq` | – | DLQ dla wszystkich kolejek |
| `cc.queue.unknown-caller` | `call.unknown_caller` | `CustomerService`/`CliLookupService` | auto-tworzenie profilu klienta (BE-025) |
| `cc.queue.ivr-handler` | `call.incoming` | `IvrCallListener` | przechwycenie połączenia przed routingiem (BE-013) |
| `cc.queue.dialer-hangup` | `call.hangup` | `DialerCallbackHandler` | zakończenie połączenia kampanijnego |
| `cc.queue.email-events` | `email.#` | – | eventy email (received/queued/sent/assigned) |
| `cc.queue.dialer-agent-status` | `agent.status.#` | `ProgressiveDialerService` | trigger wybierania numeru po AVAILABLE |
| `cc.queue.social-incoming` | – (bind w `SocialAdapterRegistry`) | `SocialMessageConsumer` | przychodzące wiadomości social |
| `cc.queue.routing-hangup` | `call.hangup` | `RoutingService` | odświeżenie kolejki po rozłączeniu |
| `cc.queue.agent-direct` | `contact.agent.direct` | `RoutingService` | bezpośredni przydział po BLIND transfer do agenta (TTL 30s) |

**Dlaczego tyle osobnych kolejek dla tego samego eventu (np. `call.hangup`)?**
RabbitMQ przy standardowej kolejce dostarcza wiadomość **tylko jednemu**
konsumentowi (round-robin). Gdy kilka niezależnych serwisów musi otrzymać **każdy**
egzemplarz eventu, każdy serwis dostaje własną kolejkę z bindingiem na ten sam
routing key (np. `call.hangup` → `dialer-hangup` + `routing-hangup` +
`call-events` dla relay WS).

**Konwencja:** każda kolejka ma `x-dead-letter-exchange: cc.dlx`,
`x-dead-letter-routing-key: dlq`. Wiadomości niedostarczone (publisher
returns/mandatory) są logowane jako WARN.

### 6.3 Wzorzec implementacji kolejki

```java
// 1. Stała nazwy w RabbitMQConfig
public static final String QUEUE_XXX = "cc.queue.xxx";

// 2. @Bean Queue + @Bean Binding w RabbitMQConfig
@Bean public Queue xxxQueue() { return QueueBuilder.durable(QUEUE_XXX)...build(); }
@Bean public Binding bindingXxx(Queue xxxQueue, TopicExchange eventsExchange) {...}

// 3. Listener w serwisie domenowym
@RabbitListener(queues = RabbitMQConfig.QUEUE_XXX)
public void onEvent(SomeEvent event) {
    TenantContext.setTenantId(event.tenantId());
    try { ... } finally { TenantContext.clear(); }
}
```

---

## 7. Konfiguracja

Hierarchia: `application.yml` (base) → `application-{dev|prod}.yml` (override).
Profil domyślny: `dev` (`spring.profiles.default`).

### 7.1 Kluczowe sekcje `application.yml`

| Sekcja | Klucz | Domyślna wartość | Opis |
|---|---|---|---|
| JPA | `spring.jpa.hibernate.ddl-auto` | `validate` | Flyway = jedyne źródło schematu |
| JPA | `jakarta.persistence.query.timeout` | `5000` ms | globalny timeout zapytań |
| Flyway | `spring.flyway.locations` | `classpath:db/migration` | |
| Flyway | `spring.flyway.validate-on-migrate` | `true` | |
| Paginacja | `spring.data.web.pageable.max-page-size` | `100` | |
| JWT | `jwt.issuer` | `contact-center` | |
| JWT | `jwt.access-token-ttl-seconds` | `900` (15 min) | |
| JWT | `jwt.refresh-token-ttl-seconds` | `604800` (7 dni) | |
| Telephony | `telephony.provider` | `twilio` | `mock` w dev/testach |
| Telephony | `telephony.webhook.secret` | `dev-secret` | `X-Webhook-Secret` |
| Twilio | `twilio.enabled` | `true` | wymaga `account-sid`, `auth-token`, `phone-number` |
| Twilio | `twilio.signature-validation-enabled` | `true` | wyłączone w dev |
| App | `app.encryption.secret` | (dev: zera, **zmienić w prod**) | AES-256 dla danych szyfrowanych (Twilio creds per tenant) |
| ETL | `etl.sync.fixed-delay-ms` | `60000` | cykl synchronizacji do DW |
| S3 | `s3.endpoint` / `bucket` / `retention-days` | MinIO localhost / `contact-center-recordings` / `90` | nagrania |
| Email | `email.poll-delay-ms` | `60000` | IMAP polling |
| Email | `email.encryption-key` | (dev: zera; prod wymaga własnego) | AES-256 hasła IMAP/SMTP |
| Social | `social.token-encryption-key` | dev fallback (prod wymaga własnego hex) | AES-256 tokeny OAuth |
| Voicebot | `voicebot.enabled` | `false` | aktywuje `VoicebotClient` |
| Retention | `retention.campaign-archive.enabled` / `retention.campaign-archive-cron` | `false` / `0 0 4 * * *` (UTC) | `CampaignArchiveJob` (sekcja 1.25); włączenie wymaga zgody właściciela |
| Dialer | `dialer.enabled` | `true` | Progressive Dialer + ScheduledCallbackExecutor |
| Dialer | `dialer.callback-executor.interval-ms` | `60000` | |
| Agent breaks | `agent.breaks.activator.enabled` | `true` | |

### 7.2 Sekrety produkcyjne (ENV vars)

`JWT_PRIVATE_KEY_VALUE` / `JWT_PUBLIC_KEY_VALUE` (lub `JWT_*_KEY_LOCATION`; własna para RSA: na `prod` `JwtKeyGuard`
odrzuca parę z repozytorium, a zmiana klucza unieważnia wszystkie refresh tokeny, `JwtKeyChangeRevocation`, V166, BE-385),
`TWILIO_ACCOUNT_SID`,
`TWILIO_AUTH_TOKEN`, `TWILIO_API_KEY_SID/SECRET`, `APP_ENCRYPTION_SECRET`,
`EMAIL_ENCRYPTION_KEY`, `SOCIAL_TOKEN_ENCRYPTION_KEY`, `S3_ACCESS_KEY/SECRET_KEY`,
`CORS_ALLOWED_ORIGINS`, `WEBSOCKET_ALLOWED_ORIGINS`. **Nigdy** nie commitować
realnych wartości – domyślne wartości w `application.yml` są bezpieczne tylko
dla `dev`.

---

## 8. Testy backendowe

Lokalizacja: `backend/app/src/test/java/com/contactcenter/` (83 klasy `*Test.java`
+ 1 `*IT.java`).

### 8.1 Struktura

```
api/                – testy kontrolerów (MockMvc / standalone)
  supervisor/, telephony/
domain/
  – jeden pakiet testowy per pakiet domenowy, np.
    agentbreak/, agentgroup/, audit/, campaign/, contact/, customer/,
    disposition/, email/, etl/, gdpr/, ivr/, phonenumber/, queue/,
    recording/, reporting/, repository/, routing/, social/, telephony/,
    tenant/, user/, websocket/
infrastructure/
  persistence/
security/
ContactCenterApplicationIT.java   – smoke test (Spring context + actuator/health)
```

### 8.2 Konwencje

- **Brak H2** – repozytoria (`*Repository extends TenantAwareRepository`) testowane
  przez `Mockito` na `EntityManager` + `ReflectionTestUtils` (nie pełny kontekst
  Spring/JPA). Uwaga przy `thenReturn(List<Object[]>)` – pułapka generics.
- **Testy integracyjne** (`ContactCenterApplicationIT`) – `@SpringBootTest` z
  `webEnvironment = RANDOM_PORT`, profil `test`, Flyway wyłączony
  (`spring.flyway.enabled=false` w `@TestPropertySource`) – obecnie **bez**
  Testcontainers (TODO w kodzie: PostgreSQL+Redis+RabbitMQ przez Testcontainers
  planowane, gdy środowisko CI będzie gotowe).
- **`@Transactional` self-invocation** – serwisy wywołujące własne metody
  `@Transactional` przez `this` nie przechodzą przez proxy Springa; fix:
  `@Autowired @Lazy NazwaSerwisu self` + `self.metoda()`.
- **Mockito + `@InjectMocks` + Lombok `@RequiredArgsConstructor`** – pola
  non-final bywają pomijane przez Mockito 5; fix: ręczne wywołanie settera w
  `@BeforeEach`.
- **`@Nested` + `@BeforeEach`** – pola inicjalizowane w `@BeforeEach` klasy
  zewnętrznej mogą nie być widoczne, gdy Surefire uruchamia klasy `@Nested`
  osobno; rozwiązanie: `@MockitoSettings(Strictness.LENIENT)` + przeniesienie
  `setUp()` do `@Nested`.
- Znany flaky test: `SupervisorMetricsServiceTest$KpiCallsInIvrTests`
  (order-dependent, nie traktować jako regresji).

### 8.3 Uruchamianie

```bash
mvn test -pl app -am                       # wszystkie testy
mvn test -pl app -am -Dtest=JwtServiceTest -Dsurefire.failIfNoSpecifiedTests=false  # jedna klasa
mvn verify -pl app -am                     # pełna weryfikacja (bez pakowania)
```

---

## Dodatek: szybka mapa "od żądania do bazy danych"

```
HTTP Request (Authorization: Bearer <JWT>)
   │
   ▼
JwtAuthFilter        → SecurityContext (role z claim 'role')
   ▼
TenantFilter         → TenantContext.setTenantId/setUserId/setUserRole + MDC
   ▼
DispatcherServlet → @PreAuthorize (rola) → Controller
   ▼
Service (@Transactional, opcjonalnie @Audited)
   ▼
Repository extends TenantAwareRepository
   │   setTenantContextInDb()  → SELECT set_tenant_context(tenantId)  [per-transakcja]
   │   assertSameTenant(entity.tenantId)
   ▼
EntityManager / JdbcTemplate → PostgreSQL
   │   RLS POLICY: tenant_id = current_setting('app.current_tenant_id')::uuid
   ▼
Response (DTO record) ── lub ── ProblemDetail (GlobalExceptionHandler)
   ▼
finally: TenantContext.clear() + MDC.remove(...)
```
