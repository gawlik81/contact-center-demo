# Voicebot: dokumentacja dla programistów

Ścieżki Java są względne do `backend/app/src/main/java/com/contactcenter/`.

## 1. Architektura

Integracja używa **register-call**: telefonia zostaje na naszym koncie Twilio, backend rejestruje połączenie w ElevenLabs i oddaje Twilio otrzymany TwiML (`<Connect><Stream>`). Audio płynie bezpośrednio Twilio ↔ ElevenLabs, nie przez nasz backend.

| Element | Klasa | Rola |
|---|---|---|
| Węzeł IVR | `domain/ivr/IvrEngineServiceImpl#buildVoicebotTwiml` | wybór: bot ElevenLabs, kolejka lub ścieżka `<Record>`/Whisper |
| Dostępność | `domain/voicebot/VoicebotAvailability` | czy nowa rozmowa może trafić do bota (fail closed) |
| Konfiguracja runtime | `VoicebotConfigProvider(Impl)`, `VoicebotRuntimeConfig` | odszyfrowana konfiguracja w cache procesu (Caffeine, `voicebot.config-cache.ttl`, domyślnie 60 s, maks. 5 min), inwalidacja przez `CacheInvalidationBus` po commicie |
| Start rozmowy | `domain/voicebot/elevenlabs/ElevenLabsVoicebot#connect` | slot, token sesji, register-call, etap `VOICEBOT` |
| Klient HTTP | `ElevenLabsClient` | register-call, odczyt rozmowy, live-count, odczyt agenta; bez redirectów, odpowiedź do 2 MB |
| Eskalacja i fallback | `ElevenLabsEscalationService` | przekierowanie do konferencji, kolejkowanie, zamknięcie etapów |
| Koniec strumienia | `ElevenLabsStreamEndService` | decyzja po zamknięciu strumienia |
| Post-call | `ElevenLabsPostCallService` | transkrypt i metadane |
| Sloty | `VoicebotSlotServiceImpl` | limit równoległych rozmów (Redis, Lua) |
| Auth webhooków | `VoicebotWebhookAuthenticator`, `VoicebotKnownTenants` | sekret narzędzia i HMAC per tenant |
| REST panelu | `api/supervisor/voicebot/*`, `VoicebotConfigServiceImpl`, `VoicebotSecretServiceImpl`, `VoicebotConnectionTestServiceImpl`, `VoicebotUsageServiceImpl` | konfiguracja, sekrety, test, wykorzystanie |
| Frontend | `frontend/src/app/features/supervisor/pages/settings/voicebot/`, `features/agent/components/voicebot-context/` | formularz i panel konsultanta |

Nie mylić z `voicebot.enabled` / `domain/voicebot/VoicebotClient`: to osobna usługa Python ASR+NLU (BE-014), używana na ścieżce `<Record>`.

## 2. Przebieg rozmowy

```mermaid
sequenceDiagram
    autonumber
    participant C as Dzwoniący
    participant T as Twilio (nasze konto)
    participant B as Backend
    participant R as Redis
    participant E as ElevenLabs
    participant A as Konsultant

    C->>T: połączenie
    T->>B: POST /api/telephony/webhook/twilio/voice?tenantId
    B->>B: IVR, węzeł VOICEBOT, VoicebotAvailability
    B->>R: pobranie slotu (callSid)
    alt limit, pauza, sufit lub błąd Redis
        B-->>T: komunikat i konferencja oczekiwania (kolejka)
    else slot pobrany
        B->>R: sesja bota (token)
        B->>E: POST /v1/convai/twilio/register-call (cc_session_token)
        alt błąd register-call
            B->>R: zwolnienie slotu i tokenu
            B-->>T: komunikat i kolejka
        else TwiML
            B-->>T: Connect/Stream i Redirect na voicebot-stream-end
            T->>E: strumień audio (WSS)
        end
    end

    opt agent wywołuje escalate
        E->>B: POST .../elevenlabs/tools/tenantId/escalate (X-CC-Tool-Secret)
        B->>R: sesja po tokenie, blokada, znacznik
        B->>T: REST redirect do konferencji contact-ID
        B->>B: kontakt w kolejce, RabbitMQ contact.queued
        B-->>E: status transferred
        B->>A: routing przydziela kontakt
    end

    opt strumień zamknięty, połączenie trwa
        T->>B: POST .../twilio/voicebot-stream-end?tenantId (X-Twilio-Signature)
        B->>E: GET /v1/convai/conversations/ID
        alt węzeł ma wyjście next/escalate/fallback dla tego zdarzenia
            B-->>T: TwiML węzła docelowego (IVR)
        else bot zakończył przez end_call i nie było eskalacji
            B-->>T: Hangup (kontakt COMPLETED)
        else
            B-->>T: komunikat i kolejka
        end
    end

    E->>B: POST .../elevenlabs/post-call/tenantId (HMAC)
    B->>B: transkrypt i metadane etapu VOICEBOT
    B-->>E: 200
```

### Szczegóły

**Start (`connect`).** Slot pobierany jest przed register-call. Token sesji (32 losowe bajty, Base64url) zapisywany jest w Redis przed wywołaniem, a ElevenLabs dostaje go jako zmienną dynamiczną `cc_session_token`. Całość (z jednym ponowieniem przy timeoucie lub 5xx i nowym tokenem) mieści się w `voicebot.platform.read-timeout` (maks. 4 s), bo Twilio czeka na odpowiedź. TwiML przechodzi przez listę dozwolonych elementów: tylko `<Response><Connect><Stream url="wss://..."><Parameter/>`. Na końcu dopisywany jest `<Redirect>` na `voicebot-stream-end`.

**Eskalacja.** Wspólna blokada i znacznik „done” dla `escalate` i fallbacku, więc kontakt trafia do kolejki raz. Kontekst (powód, streszczenie, dane) zapisywany jest przed redirectem. Kolejkowanie następuje dopiero po potwierdzonym redirectcie. Przy nieznanym wyniku (brak odpowiedzi Twilio, 5xx) odpowiedź to `unconfirmed`, a backend w tle sprawdza istnienie konferencji (opóźnienia 6, 6, 10, 20, 40, 60 s). Nieudane kroki po redirectcie są ponawiane (1, 3, 10, 30 s). Te zadania żyją w `TaskScheduler` procesu.

**Koniec strumienia.** Decyzje: `HANGUP_END_CALL`, `RECHECK` (ponowny odczyt rozmowy, okno ok. 5 s, maks. 6), `QUEUE`, `BUSY_RETRY`, `ERROR_RETRY`, `UNAVAILABLE`. Rozłączenie następuje tylko przy dowodzie `end_call` (powód zakończenia lub wywołanie narzędzia w transkrypcie) i tylko gdy agent nie prosił o konsultanta. Rozłączenie klienta nie wywołuje tej trasy; obsługuje je Status Callback.

**Wyjścia węzła (BE-336).** Sesja bota niesie `ivrTreeId` i `ivrNodeId` (sesje bez nich kończą się po staremu). Węzeł docelowy wykonuje `IvrEngineService#resumeAfterBot`; idempotencja jest w `ElevenLabsEscalationService#resumeIvr`: wspólna blokada przekazania, a TwiML wznowienia zapisany jest w `…handoff:resumed:<contactId>` i powtórzone żądanie dostaje tę samą odpowiedź (nody nie są wykonywane ponownie). Kontakt czekający już na konsultanta (`QUEUED`, `ASSIGNED`, `ACTIVE`, `ON_HOLD`), np. gdy poprzednia próba padła po `QUEUE_TRANSFER`, dostaje TwiML konferencji, nigdy `<Hangup/>`. Ponowione DTMF na węźle `VOICEBOT` nie kolejkuje: czeka (do 8 s) na odpowiedź pierwszego żądania i ją powtarza. Błąd odczytu drzewa przy sprawdzaniu wyjść liczy się jak brak wyjścia. `escalate` z wyjściem `escalate` nie kolejkuje: przekierowuje połączenie TwiML-em `<Redirect>` na `voicebot-stream-end` i stawia znacznik `ivr-redirect`; samo wejście na tę trasę jest dowodem przekierowania, więc nie ma sprawdzania konferencji w tle. Nowych tras publicznych nie ma. Fallback przy starcie węzła obsługuje silnik IVR bezpośrednio. W sesji IVR: `voicebot_visits` (wszystkie wizyty), `bot_sessions_used` (sesje liczone do limitu 3; numer bieżącej), `bot_reentry_needs_input` (po `fallback` lub nieudanym starcie; zdejmowane wyborem z menu lub cyframi `COLLECT_DTMF`), `bot_escalated`, `bot_queue_id`. `outcome` etapu `VOICEBOT` przy wznowieniu: `COMPLETED_BY_BOT` (`next`), `ESCALATED` (`escalate`), `FALLBACK`; etap `IVR` zostaje otwarty do kolejki lub rozłączenia.

**Rozłączenie w IVR po bocie (BE-341).** Gdy Status Callback kończy połączenie, które wyszłoby jako `ABANDONED`, `TwilioTelephonyAdapter` najpierw woła `ContactService#completeIfHandledByBot`. To jeden warunkowy `UPDATE`: kontakt w `IVR`, `outcome` najnowszego etapu `VOICEBOT` równy `COMPLETED_BY_BOT` i brak etapu `QUEUE` dają `COMPLETED` (kontakt nie jest nigdy zapisywany jako `ABANDONED`, więc ETL i ClickHouse widzą od razu stan końcowy). Źródłem jest `contact_event`, nie sesja IVR w Redis (TTL). Dlatego każda sesja bota musi mieć etap z `outcome`: gdy scalenie się nie uda, `resumeIvr` otwiera etap.

**Zmienne dynamiczne sesji (BE-340).** `BotDynamicVariables#build` (pakiet `domain.ivr`) składa w `connectElevenLabsAgent` mapę `ivr_*` (z `bot_input_variables` bieżącego węzła), `bot_reason`, `bot_summary`, `bot_<klucz>` i przekazuje ją w `ElevenLabsVoicebot.Handoff#dynamicVariables` (`toString` bez wartości); `ElevenLabsVoicebot` dopisuje `cc_session_token` na końcu, więc nie da się go nadpisać. Dane z rozmów pochodzą z `bot_memory` w sesji IVR (najnowsza niepusta wartość każdej pozycji, wypełniana w `BotIvrVariables#apply`), bo zmienne `bot_*` są czyszczone przy starcie kolejnej sesji. Pozycja jest zapamiętana tylko, gdy węzeł, po którym przyszły dane, miał ją w `bot_variables`. Limity: 200 / 500 znaków, 4096 bajtów UTF-8 wartości łącznie. Wartość „brak danych”: `NO_DATA_VALUE` (pusty tekst). Dokumentacja ElevenLabs ([link](https://elevenlabs.io/docs/eleven-agents/customization/personalization/dynamic-variables), 2026-12-12) nie opisuje pustych i nieużytych zmiennych; na żywym agencie z placeholderami pusty tekst nie blokuje rozmowy (2026-12-12), agent bez placeholderów jest niesprawdzony. Zmienne z `bot_input_variables` (z dowolnego węzła drzewa), wszystkie, które je zasilają przez `SET`, i wszystkie z nich wyliczone (`BotDynamicVariables#confidentialNames`, domknięcie przechodnie po definicji drzewa) są w logach IVR jako `***`; kontrolery DTMF nie logują cyfr, a silnik pokazuje klawisz tylko przy timeoucie i przy zbieraniu do jawnej zmiennej (wybór w `MENU` to `***`). Publikacja w `ContactQueuedMessage.ivrVariables` bez zmian i **może trafić do logów błędów brokera** (`DEPLOYMENT.md` 31.1). Błąd walidacji: klucz `nodes.<node_id>.bot_input_variables`.

**Zmienne `bot_*` (BE-337).** `ElevenLabsEscalationService#escalate` zapisuje na początku żądania `reason`, `summary` i skalarne pozycje `collected_data` w `…handoff:bot-data:<contactId>` (`BotData`, `toString` bez wartości); `resumeIvr` przekazuje je w `BotResume`, a `BotIvrVariables#apply` ustawia zadeklarowane zmienne przed węzłem docelowym (także puste na wyjściu `fallback` przy starcie). Sesja IVR pamięta `bot_data_variables` (można je zastąpić) i `bot_derived_variables` (wyliczone przez `SET`). Poufne są nazwy `bot_*` i wyliczone: w logach `***`, poza `ContactQueuedMessage.ivrVariables`. Komunikat z niepustym `ivrVariables` relay obsługuje od BE-344 (parametr `Map<String, Object>`), a `ContactQueuedMessage#toString` ukrywa wartości. Błędy listenerów RabbitMQ (`RabbitListenerFailureConfig`, `DeadLetterConsumer`) logują tylko metadane: nie loguj treści komunikatów ani komunikatów wyjątków konwersji. `resolveVariables` działa w jednym przebiegu, nierozwiązane `${bot_*}` daje pusty tekst, wynik do 4096 znaków. Nowe zmienne z danych bota dodawaj przez `setBotDataVariable`, nie logując wartości.

**Pole `bot_variables` i błąd walidacji (kontrakt dla FE-197).** Węzeł w `definition.nodes[]`: `"bot_variables": ["numer_zamowienia"]` (pole pomijane, gdy puste). `POST`/`PATCH /api/ivr` z błędną deklaracją: HTTP 400 `application/problem+json`, `type=.../validation-failed`, `errors` = `{"nodes.<node_id>.bot_variables": "<komunikat po polsku>"}`; `compare_value` z `${bot_...}` przy `MATCHES_REGEX` daje klucz `nodes.<node_id>.compare_value`.

**Powody fallbacku** (`FallbackReason`): `BOT_UNAVAILABLE`, `ESCALATION_REQUESTED`, `STREAM_DROPPED`, `CAPACITY_REACHED`, `BOT_PAUSED`. Komunikaty są po polsku i zapisane w kodzie.

**Etap `VOICEBOT`** (metadane): `bot_provider=ELEVENLABS`, `conversation_id`, `outcome` (`ESCALATED`, `FALLBACK`, `COMPLETED_BY_BOT`), `handoff_reason`, `handoff_summary`, `collected_data`, `bot_skipped_reason` (`CAPACITY`, `PAUSED`), `call_duration_secs`, `cost` (kredyty ElevenLabs), `termination_reason`, `escalation_unfulfilled` (jawny `HANGUP` po prośbie o konsultanta).

**Dane dla konsultanta (BE-345).** `BotHandoverData#collect` (pakiet `domain.ivr`) bierze sumę `bot_input_variables` i `bot_variables` wszystkich węzłów `VOICEBOT` drzewa oraz `bot_reason`/`bot_summary` (z sesji IVR: zmienne i `bot_memory`, plus dane bieżącej sesji bota). Zapis (`ContactHandoverDataService#capture`, własna transakcja, nie rzuca) przy przekazaniu do kolejki: `executeQueueTransfer`, `fallbackToDefaultQueue` i `ElevenLabsEscalationService#confirmed` (przez `IvrEngineService#captureHandoverData`). Kolejny zapis scala: wygrywa najnowsza niepusta wartość. `GET /api/contacts/{contactId}/handover-data`: 200 `{contactId, reason?, summary?, ivrVariables, botVariables, capturedAt, updatedAt}`, 204 bez danych, 403 dla agenta spoza kontaktu, 404 poza tenantem. Po transferze odpowiedź obejmuje dane kontaktów źródłowych (`transferred_from_contact_id`, do 5 wstecz). Retencja: kategoria `TRANSCRIPTS` wg `captured_at` (licznik na pulpicie i purge razem z transkrypcjami). Usuwanie także przez trigger `AFTER DELETE` na `contact` i `anonymize_customer` (V158). Eksport danych klienta (Art. 15) zwraca ją jako `handover_data` (plik `handover_data.json` w ZIP), a dane etapu `VOICEBOT` w `contact_event` jako `bot_stage_data` (BE-346, V160). Anonimizacja usuwa z `contact_event.metadata` klucze `handoff_reason`, `handoff_summary`, `collected_data`, `escalate_keys` (tylko dla metadanych typu obiekt). Poza zakresem anonimizacji (BE-346): w metadanych zostają `conversation_id` (odsyła do rozmowy u ElevenLabs) i `termination_reason` (tekst od dostawcy); usunięcie rozmowy u ElevenLabs nie jest częścią tej migracji (zgłoszenie do procesora). Dane sesji bota i IVR w Redis (wygasają z TTL) oraz opublikowana wiadomość kolejki są poza migracją. Wyścig: sesja bota trwająca w chwili anonimizacji może jeszcze dopisać `collected_data` do etapu (ta sama klasa co zapis `contact_handover_data`); ponowna anonimizacja klienta sprząta takie dane.

## 3. Model danych

Migracje w `backend/src/main/resources/db/migration/`:

- `V156__tenant_ai_agents_enabled.sql`: `tenant.ai_agents_enabled BOOLEAN NOT NULL DEFAULT FALSE` (zmienia tylko `SUPER_ADMIN`).
- `V160__gdpr_bot_data_in_contact_event_and_export.sql`: `anonymize_customer` czyści klucze bota z `contact_event.metadata` (licznik `contact_event_bot_data`), `export_customer_data` zwraca `handover_data` i `bot_stage_data` (BE-346).
- `V159__contact_handover_data_retention_index.sql`: indeks `(tenant_id, captured_at)` pod retencję.
- `V158__create_contact_handover_data.sql`: tabela `contact_handover_data` (klucz `tenant_id, contact_id`, `FORCE ROW LEVEL SECURITY`), dane osobowe jawnym tekstem (BE-345).
- `V157__create_tenant_voicebot_config.sql`: tabela `tenant_voicebot_config`, jeden wiersz na tenanta, `ENABLE` + `FORCE ROW LEVEL SECURITY`.

| Kolumna | Uwagi |
|---|---|
| `tenant_id` | `UNIQUE`, FK z `ON DELETE CASCADE` |
| `provider`, `region` | `ELEVENLABS`; `US`/`EU`/`IN`/`SG` |
| `enabled` | `CHECK`: włączony wymaga agenta, klucza i skrótu sekretu narzędzia |
| `agent_id` | do 100 znaków |
| `api_key_encrypted`, `webhook_secret_encrypted` | `EncryptedStringConverter` (AES-256-GCM, `app.encryption.secret`) |
| `tool_secret_sha256`, `tool_secret_rotated_at` | tylko skrót |
| `tool_secret_previous_sha256`, `tool_secret_previous_expires_at` | okno rotacji |
| `max_concurrent_calls` | `NULL` = bez limitu, `0` = pauza; górna granica 1000 w aplikacji |
| `version`, `updated_by`, `created_at`, `updated_at` | blokowanie optymistyczne i ślad zmian |

Usunięcie konfiguracji jest twarde. Audyt (`audit_log`, typ `VOICEBOT_CONFIG`): `VOICEBOT_CONFIG_CREATED/UPDATED/DELETED`, `VOICEBOT_TOOL_SECRET_ROTATED`, `VOICEBOT_TOOL_SECRET_PREVIOUS_REVOKED`, `VOICEBOT_WEBHOOK_SECRET_SET/CLEARED`; bez wartości sekretów.

## 4. REST API panelu

JWT Bearer, rola `ADMIN` (reguła w `SecurityConfig` i `@PreAuthorize`). Tenant wyłącznie z tokenu. Odpowiedzi z konfiguracją, sekretami, testem i wykorzystaniem mają `Cache-Control: no-store`.

Baza: `/api/supervisor/voicebot-config`

| Metoda i ścieżka | Żądanie | Odpowiedź / błędy |
|---|---|---|
| `GET` | | konfiguracja bez sekretów; bez wiersza `configured=false`, `version=null` |
| `PUT` | `enabled` (wymagane), `region`, `agentId`, `apiKey`, `maxConcurrentCalls` albo `unlimited=true`, `version` | 200; 400 `errors`; 409 `code`: `VERSION_CONFLICT`, `AI_AGENTS_NOT_ALLOWED`, `CONFIGURATION_INCOMPLETE` |
| `DELETE ?version=` | | 204; 400, 409 |
| `POST /test` | opcjonalnie `apiKey`, `agentId`, `region` | zawsze 200: `success`, `errorCode`, `warnings`, `missing`, `hint`; 400; 429 `VOICEBOT_CONNECTION_TEST_RATE_LIMITED` + `Retry-After` |
| `GET /usage` | | `available`, `platformEnabled`, `configured`, `enabled`, `activeCalls`, `maxConcurrentCalls`, `effectiveMaxConcurrentCalls`, `globalCeilingReached`, `skippedToday`, `skippedLast7Days`, opcjonalnie `providerLiveCount` |
| `POST /tool-secret/rotate` | `{version}` (wymagane, gdy wiersz istnieje) | `toolSecret` (jedyny raz), `toolSecretHeaderName`, `previousToolSecretValidUntil`, `version`; 409; 429 |
| `DELETE /tool-secret/previous?version=` | | konfiguracja; 400, 409 |
| `PUT /webhook-secret` | `{secret, version}` (1–512 znaków, bez znaków sterujących) | konfiguracja; 400, 409 |
| `DELETE /webhook-secret?version=` | | konfiguracja; 400, 409 |

Pola odpowiedzi konfiguracji: `configured`, `aiAgentsAllowed`, `enabled`, `region`, `agentId`, `apiKeyMasked`, `apiKeyConfigured`, `toolSecretConfigured`, `toolSecretRotatedAt`, `webhookSecretConfigured`, `maxConcurrentCalls`, `unlimited`, `effectiveMaxConcurrentCalls`, `version`, `updatedAt`, `updatedBy`, `status` (`NOT_CONFIGURED`, `INCOMPLETE`, `DISABLED`, `NOT_ALLOWED`, `ACTIVE`), `warnings`, `toolEscalateUrl`, `toolSaveDataUrl`, `postCallUrl`, `toolSecretHeaderName`, `sessionTokenVariable`, `previousToolSecretValidUntil`.

**Tryb bota dla edytora IVR (kontrakt dla FE-196).** `GET /api/ivr/voicebot-mode`, JWT, role `SUPERVISOR` i `ADMIN` (`AGENT` 403, brak tokenu 401), tenant wyłącznie z tokenu, bez parametrów. Odpowiedź 200: `{"botMode": "ELEVENLABS_AGENT" | "ASR_NLU"}`. `ELEVENLABS_AGENT` oznacza dokładnie to samo co w trakcie rozmowy (`VoicebotAvailability#isActive`): przełącznik platformy, aktywny tenant, uprawnienie AI, włączona i kompletna konfiguracja. Wtedy w węźle `VOICEBOT` działają: komunikat przed botem, kolejka i wyjścia `next`/`escalate`/`fallback`. `ASR_NLU` oznacza ścieżkę `<Record>`/Whisper. Błąd odczytu konfiguracji daje `ASR_NLU` (jak w trakcie rozmowy).

Powiązane: `PATCH /api/tenants/{id}` z `aiAgentsEnabled` (`SUPER_ADMIN`), `GET /api/contacts/{id}/events`, `GET /api/contacts/{id}/transcriptions`.

## 5. Webhooki (trasy publiczne)

### `POST /api/webhooks/elevenlabs/tools/{tenantId}/escalate`

Uwierzytelnienie: `X-CC-Tool-Secret`, porównanie skrótów SHA-256 w stałym czasie z bieżącym i (w oknie) poprzednim. Kolejność jest istotna: sekret tenanta z URL, potem odczyt body (maks. 32 KB), potem sesja, która musi należeć do tego samego tenanta.

Żądanie: `{"session_token": "...", "reason": "...", "summary": "...", "collected_data": {...}}`. `collected_data` może przyjść jako obiekt, JSON w stringu lub wolny tekst (zapisywany jako `notatka`).

| Status | Znaczenie |
|---|---|
| 200 | `{"status": "transferred" \| "unconfirmed" \| "in_progress" \| "failed", "retryAllowed": bool, "message": "..."}`; błędy biznesowe celowo jako 200, aby model je widział |
| 400 | brak `session_token` / niepoprawny JSON |
| 401 | nieznany tenant, brak konfiguracji, brak lub zły sekret (pusta odpowiedź) |
| 404 | nieznana lub wygasła sesja, sesja innego tenanta |
| 413 | body ponad 32 KB |

### `POST /api/webhooks/elevenlabs/tools/{tenantId}/save-data` (BE-338)

Uwierzytelnienie, kolejność i limit body jak w `escalate`. Żądanie: `{"session_token": "...", "collected_data": {...}}` (`reason` i `summary` są ignorowane). Nie przekierowuje i nie kolejkuje.

| Status | Znaczenie |
|---|---|
| 200 | `{"status": "saved" \| "partial" \| "ignored" \| "failed", "retryAllowed": bool, "message": "..."}`; `partial`: część pól ponad limit nie trafiła na etap; `ignored`: brak niepustych danych albo kontakt nie czeka już na IVR |
| 400, 401, 404, 413 | jak w `escalate` |

`ElevenLabsEscalationService#saveData` zapisuje tylko, gdy kontakt ma status `IVR`, nie ma znaczników `done`/`resumed`, a dane nie zostały zamknięte. Do hasha `collected` (Redis, atomowo skryptem Lua) trafiają wyłącznie skalary dla kluczy z `bot_variables` węzła (`IvrEngineService#botVariables`), więc limit nie może ich wypchnąć. `botData()` daje IVR te wartości przykryte danymi `escalate`. `deleteBotData` usuwa oba klucze i stawia `bot-data-closed` (48 h); po nim ani `save_data`, ani spóźniony `escalate` nie zapiszą danych. BE-339: kolejna sesja bota tego samego kontaktu musi ten znacznik zdjąć.

Etap `VOICEBOT`: oba narzędzia scalają `collected_data` klucz po kluczu (`ContactEventService#updateVoicebotMetadata`, wiersz pod `FOR UPDATE`, logika w `CollectedDataMerge`). Zapisany klucz nigdy nie znika; klucze `escalate` (pamiętane w `metadata.escalate_keys`) nie są nadpisywane przez `save_data`. Nowe obce klucze wchodzą do 20, klucze z `escalate` i `bot_variables` do 40.

### `POST /api/webhooks/elevenlabs/post-call/{tenantId}`

Uwierzytelnienie: `ElevenLabs-Signature: t=<sekundy>,v0=<hex>`, HMAC-SHA256 sekretem webhooka tenanta z `<t>.<surowe body>`. Okno czasu: do 30 min wstecz i 5 min w przód. Nagłówek sprawdzany jest przed odczytem body.

| Status | Znaczenie |
|---|---|
| 200 | zapisano albo świadomie pominięto (inny `type`, brak sesji, obcy tenant, niezgodny `conversation_id`, kontakt zanonimizowany, nie-JSON) |
| 401 | nieznany tenant, brak konfiguracji, zły nagłówek lub podpis |
| 413 | body ponad 2 MB (`Content-Length` sprawdzany od razu) |
| 500 | błąd zapisu, ElevenLabs powinien ponowić |
| 503 | konfiguracja istnieje, ale nie ma sekretu webhooka |

Przetwarzany jest tylko `type = post_call_transcription`. Tenant i kontakt pochodzą z naszej sesji (token w `data.conversation_initiation_client_data.dynamic_variables`), nigdy z treści payloadu. Ponowna dostawa jest idempotentna (transkrypt datowany początkiem kontaktu, wstawiany raz). Z wypowiedzi agenta usuwane są znaczniki TTS typu `[slow]`.

### `POST /api/telephony/webhook/twilio/voicebot-stream-end`

Parametry: `tenantId`, `CallSid`, `attempt`, `since`, `retried`. Uwierzytelnienie: `X-Twilio-Signature`; przy braku podpisu lub złym formacie `CallSid` odpowiedź 403 z `<Reject/>`. Odpowiedź: TwiML.

### Trasy PoC (do usunięcia w BE-333)

`/api/webhooks/elevenlabs/tools/escalate` i `/api/webhooks/elevenlabs/post-call` z globalnymi sekretami z env. Istnieją tylko przy `elevenlabs.poc.enabled=true` i `voicebot.platform.enabled=true`.

### Wywołania wychodzące do ElevenLabs

Host wynika z regionu (mapa platformy), nigdy z danych tenanta. Nagłówek `xi-api-key`.

| Wywołanie | Kiedy |
|---|---|
| `POST /v1/convai/twilio/register-call` (`agent_id`, `from_number`, `to_number`, `direction=inbound`, zmienne dynamiczne) | start rozmowy |
| `GET /v1/convai/conversations/{id}` | koniec strumienia (limit maks. 2 s) |
| `GET /v1/convai/analytics/live-count?agent_id=` | karta wykorzystania (cache 15 s) |
| `GET /v1/convai/agents/{id}` | test połączenia |

## 6. Klucze Redis

| Klucz | Typ / TTL | Zawartość |
|---|---|---|
| `voicebot:{slots}:tenant:<tenantId>` | ZSET (score = wygaśnięcie), TTL = `slot-ttl` | aktywne `callSid` tenanta |
| `voicebot:{slots}:all` | ZSET | aktywne `callSid` platformy |
| `voicebot:skipped:<tenantId>:<yyyyMMdd>` | hash, 8 dni | liczniki `CAPACITY`/`PAUSED` |
| `elevenlabs:poc:session:<token>` | 48 h | sesja bota (tenant, kontakt, CallSid, kolejka, `conversation_id`) |
| `elevenlabs:poc:call:<callSid>` | 48 h | ta sama sesja po CallSid |
| `elevenlabs:poc:handoff:lock:<contactId>` | 30 s | blokada przekazania |
| `elevenlabs:poc:handoff:{requested,unconfirmed,done,ivr-redirect}:<contactId>` | 48 h | znaczniki |
| `elevenlabs:poc:handoff:resumed:<contactId>` | 2 min | TwiML wznowienia IVR po bocie (może zawierać zmienne z komunikatów) |
| `elevenlabs:poc:handoff:bot-data:<contactId>` | do chwili, gdy IVR nie będzie ich potrzebował (patrz DEPLOYMENT.md 31.1); TTL 48 h jako zabezpieczenie | `reason`, `summary`, skalarne `collected_data` dla zmiennych `bot_*` (dane osobowe); ponowiony `escalate` scala dane (ostatnia niepusta wartość) |
| `elevenlabs:poc:handoff:collected:<contactId>` | jak `bot-data`; TTL 48 h | hash: wartości `save_data` dla kluczy z `bot_variables` (dane osobowe) |
| `elevenlabs:poc:handoff:bot-data-closed:<contactId>` | 48 h | znacznik: danych nie wolno już zapisać |
| `ivr:bot-answer:<callSid>` | 2 min | odpowiedź na żądanie, które uruchomiło bota; zwracana przy ponowionym DTMF, usuwana po powrocie z bota |
| `rate:voicebot:tool-secret-rotate:<tenantId>` | okno 1 h | limit rotacji |
| `rate:voicebot:connection-test:<tenantId>` | okno 1 min | limit testów |

Przedrostek `poc` w nazwach jest historyczny; dotyczy też rozmów na konfiguracji per tenant.

**Sloty.** Skrypt Lua atomowo usuwa wygasłe wpisy, przepuszcza już posiadany `callSid` (powtórzone `/voice` nie zajmuje drugiego slotu), sprawdza pauzę, limit tenanta i sufit, dodaje wpis. Zwalnianie (idempotentne): koniec strumienia, potwierdzona eskalacja lub fallback, post-call, terminalny status Twilio (`completed`, `busy`, `no-answer`, `failed`, `canceled`, wymaga `?tenantId=`), nieudany start, wreszcie TTL. Przy błędzie Redis rozmowa idzie do kolejki. Limiter rotacji i testów przy błędzie Redis przepuszcza (fail open).

## 7. Wielodostęp i bezpieczeństwo

- RLS z `FORCE` na `tenant_voicebot_config`; repozytorium ustawia kontekst jawnie. Na ścieżkach webhooków `TenantContext` jest ustawiany i czyszczony w `finally`; provider przywraca poprzedni kontekst.
- Trasy `/api/webhooks/**` i `/api/telephony/webhook/**` są publiczne (`PublicPathsConfig`, `SecurityConfig`), każda uwierzytelnia się sama.
- Brak wyroczni: nieznany tenant, brak konfiguracji i zły sekret dają tę samą odpowiedź 401 (porównanie z wartością zastępczą). Wyjątek świadomy: 503 przy braku sekretu webhooka.
- Losowe UUID w URL są odrzucane z pamięci (`VoicebotKnownTenants`), bez zapytania do bazy i bez licznika blokującego prawdziwego tenanta.
- Token sesji innego tenanta traktowany jak nieznany.
- Wyłączona konfiguracja, cofnięte `ai_agents_enabled` i tenant `INACTIVE` nadal obsługują webhooki z poprawnym sekretem (rozmowy w toku się kończą). Usunięcie konfiguracji odrzuca dostawy.
- SSRF: tenant wybiera tylko region; adresy bazowe to https bez ścieżki (http wyłącznie dla loopback).
- Sekrety nie są zwracane (poza jednorazowym sekretem narzędzia), logowane ani audytowane; DTO i `VoicebotRuntimeConfig` mają bezpieczne `toString()`. Znany wyjątek: BE-334 (poniżej).
- Treść rozmowy nie jest logowana. Dane od bota (LLM) renderować wyłącznie jako tekst.

## 8. Testy

Wymagany JDK 25 i Docker (Testcontainers). Z katalogu `backend/`:

```bash
mvn test -pl app -am -Dtest='*Voicebot*Test,ElevenLabs*Test,IvrEngineElevenLabsTest,Db108Db109TenantVoicebotMigrationsTest' -Dsurefire.failIfNoSpecifiedTests=false
mvn verify -pl app -am
```

| Obszar | Przykładowe klasy |
|---|---|
| E2E i izolacja | `VoicebotMultiTenantIsolationE2ETest`, `ElevenLabsTwoTenantsFlowTest`, `ElevenLabsPocFlowE2ETest` |
| Webhooki (MVC) | `ElevenLabsTenantToolControllerMvcTest`, `ElevenLabsTenantPostCallControllerMvcTest`, `ElevenLabsStreamEndControllerMvcTest` |
| Przebieg | `ElevenLabsVoicebotTest`, `ElevenLabsEscalationServiceTest`, `ElevenLabsStreamEndServiceTest`, `ElevenLabsPostCallServiceTest`, `IvrEngineElevenLabsTest` |
| Baza i Redis | `TenantVoicebotConfigRepositoryIntegrationTest`, `VoicebotSlotServiceIntegrationTest` |

Wzorzec `-Dtest` nie obejmuje wszystkich klas powiązanych (np. `ContactEventVoicebot*` pasuje, ale testy tenantów już nie); przed oddaniem zmian uruchom `mvn verify`. Frontend: specyfikacje Vitest obok komponentów (`npm test` w `frontend/`). Ewaluacja PoC: `scripts/poc-eval/`.

## 9. Znane ograniczenia

- Jeden dostawca i jeden agent na tenanta; treść agenta (prompt, głos, narzędzia) konfiguruje się po stronie ElevenLabs.
- Komunikaty fallbacku i język transkryptu (`pl`) są zapisane w kodzie.
- Fragment rozmowy z botem nie jest nagrywany po naszej stronie; zapisywany jest tylko transkrypt z post-call.
- Brak rezerwacji pojemności per tenant; limitu planu ElevenLabs nie da się odczytać z API.
- Slot nie ma heartbeatu: rozmowa dłuższa niż `slot-ttl` przestaje być liczona. Eksmisja kluczy w Redis zaniża licznik.
- Zaplanowane sprawdzenia niepotwierdzonego redirectu i ponowienia kolejkowania giną przy restarcie instancji.
- Przy eskalacji bez kolejki w węźle używana jest pierwsza kolejka tenanta.
- Test połączenia sprawdza webhook tylko w nadpisaniu agenta (`workspace_overrides`), więc domyślny webhook workspace da ostrzeżenie `NO_POST_CALL_WEBHOOK`.
- Do 3 sesji bota na połączenie (BE-339). Numer sesji (`ElevenLabsBotSession#sessionNumber`, 0 = sesja sprzed wdrożenia) klucze: `…handoff:*:<contactId>#N`, member slotu `<CallSid>#N`, parametr `session=N` w `voicebot-stream-end`, `bot_session` w metadanych etapu `VOICEBOT` (scalanie adresowane numerem, bez fallbacku do innego etapu). Wskaźnik `elevenlabs:poc:call:<CallSid>` wskazuje tylko najnowszą sesję; sesja o niższym numerze jest przestarzała (`SUPERSEDED`/`TOO_LATE`/`STALE_REPLAY`/`STALE_HANGUP`). Znacznik `bot-data-closed` jest per sesja (nie trzeba go zdejmować). Transkrypcje: data = start sesji, `findTranscriptionContent` łączy wszystkie transkrypcje bota (transkrypcja nagrania, jeśli najnowsza, czytana jak dotąd). Po `escalate`/`next` węzeł `VOICEBOT` osiągnięty bez wejścia rozmówcy idzie do kolejki (`bot_reentry_needs_input`). Numer ostatniej próby: `elevenlabs:poc:attempt:<tenantId>:<callSid>` (`ElevenLabsBotSessionStore#markAttempt/latestNumber`, ustawiany w `ElevenLabsVoicebot#connect` przed `register-call`); `isSuperseded` i `stream-end` porównują z nim. Spóźniony `stream-end` starszej sesji: odczekanie do 3 s na zapisaną odpowiedź, potem `Pause`+`Redirect` na najnowszą sesję (`STALE_REDIRECT`), nigdy `<Hangup/>`; zapisana odpowiedź z `<Connect>` jest zastępowana takim redirectem. Scalanie metadanych sesji 0 dotyczy tylko etapu bez `bot_session`. Kontekst konsultanta (FE, `voicebot-context.model.ts`) wybiera najnowszy etap `VOICEBOT` z treścią, więc działa z etapami per sesja; zmiana FE poza zakresem.
- Zachowanie `register-call` po przekroczeniu limitu ElevenLabs i przy ich kolejce jest nieznane; każdy błąd traktowany jest jak niedostępność bota.
- Usunięcie konfiguracji w trakcie rozmowy: po inwalidacji cache `escalate` i post-call dostają 401.

## 10. Otwarte tickety

| Ticket | Treść |
|---|---|
| BE-333 | Usunięcie tras globalnych, importera i zmiennych `ELEVENLABS_*` (po jednym wydaniu, gdy ElevenLabs używa tylko adresów per tenant); usunięcie „Poc” z nazw |
| BE-334 | `logging.level.org.hibernate=DEBUG` wypisuje odszyfrowane sekrety encji; do naprawy, do tego czasu nie włączać |
| BE-335 | Ręczne sprawdzenie minimalnych uprawnień klucza API ElevenLabs |

Powiązane (poza EPIC-35, patrz `TASKS-BACKEND.md`): BE-314 (RODO: spóźnione nagrania i transkrypty po anonimizacji), BE-317 (ponowione `/voice` tworzy drugi kontakt), BE-302 i BE-310 (kroki ręczne i ewaluacja PoC).
