# Obserwowalność backendu (BE-183): metryki, dashboard, alerty

| Plik | Zawartość |
|---|---|
| `alert-rules.yml` | reguły alertów Prometheusa (walidacja: `promtool check rules alert-rules.yml`) |
| `prometheus-scrape.example.yml` | przykładowa konfiguracja scrapowania |
| `grafana-dashboard.json` | dashboard „Contact Center - capacity” (Grafana → Dashboards → Import) |

Prometheus, Alertmanager i Grafana nie są częścią repozytorium ani plików compose.

## Konfiguracja

| Zmienna | Domyślnie | Znaczenie |
|---|---|---|
| `METRICS_SCRAPE_PORT` | puste (wyłączone) | port serwujący WYŁĄCZNIE `GET /actuator/prometheus`, bez uwierzytelniania |
| `METRICS_SCRAPE_ADDRESS` | `127.0.0.1` | adres nasłuchu; w Dockerze/Kubernetes `0.0.0.0` |
| `PROMETHEUS_ENABLED` | `true` | rejestr Prometheus; `false` razem z ustawionym portem blokuje start |
| `METRICS_SAMPLE_INTERVAL` | `30s` | próbkowanie głębokości kolejek RabbitMQ i kluczy IVR w Redis |

Portu metryk NIE wolno publikować na hoście (`ports:`) ani przekazywać przez Nginx: kto się z nim połączy, czyta
wszystkie metryki. Na porcie aplikacji `/actuator/prometheus` nadal wymaga tokenu `SUPER_ADMIN`. Healthchecki
(`/actuator/health` na porcie 8080) się nie zmieniają.

## Metryki i tagi

Brak tagów `tenantId`/`agentId`. Instancję rozróżnia etykieta `instance` nadawana przez Prometheusa.
`cc_rabbitmq_*`, `cc_ivr_redis_keys` i `voicebot_slots_active` to wartości wspólne dla klastra: agreguj `max()`,
nie `sum()`. `NaN` oznacza, że źródła (RabbitMQ, Redis) nie dało się odczytać. Liczniki zdarzeń powstają przy
pierwszym zdarzeniu, więc brak serii oznacza zero. `cc_metrics_sample_last_success_seconds{source}` to czas (epoch)
ostatniej pełnej próbki RabbitMQ/Redis; przed pierwszą próbką jest to czas startu instancji.

Tylko na dashboardzie, bez alertu: `ws_stomp_dropped_total{reason}` (ignorowane ramki starego frontendu) i
`cc_ewt_stats_fallback_total{result}` (`scan` = kosztowne liczenie EWT z bazy zamiast cache).

Limity portu metryk (właściwości JVM, ustawiane przy starcie, o ile nie podano ich przez `-D`):
`sun.net.httpserver.maxReqTime=10`, `sun.net.httpserver.maxRspTime=30`, `jdk.httpserver.maxConnections=20`.

## Alerty: progi i kroki reakcji

Progi są wartościami startowymi; do korekty po testach obciążeniowych (BE-185).

### ContactCenterInstanceDown (brak scrape przez 2 min)
Sprawdź kontener i `/actuator/health`, logi startu, czy `METRICS_SCRAPE_ADDRESS=0.0.0.0` i czy Prometheus jest w tej samej sieci.

### HikariConnectionsPending (> 0 przez 1 min) i HikariConnectionTimeouts
Panel „DB connections”. Znajdź długie zapytania i transakcje (`pg_stat_activity`, `state <> 'idle'`, sortuj po `xact_start`).
Sprawdź limit `max_connections` i sumę pul wszystkich instancji. Dopiero potem zwiększaj `DB_POOL_MAX_SIZE`.

### DwConnectionTimeouts (warning, pula `clickhouse-dw`)
ClickHouse (hurtownia ETL) nie przyjmuje połączeń: zapisy ETL kończą się `DataWarehouseException`, a opóźnienie DW rośnie (zob.
alert `etl.lag`). Sprawdź kontener/usługę ClickHouse i `CLICKHOUSE_URL`. Nie dotyczy transakcyjnej bazy PostgreSQL.

### AsyncExecutorQueueNearCapacity (kolejka > 80% z 500)
Po zapełnieniu zadania `@Async` (audyt, importy, retencja, pobieranie nagrań) są odrzucane. Sprawdź, czy trwa duży import
albo purge, czy pula DB nie jest nasycona; wstrzymaj importy, dodaj instancję.

### SchedulerOverdue (> 10 s przez 2 min)
Wszystkie 4 wątki schedulera są zajęte: opóźniają się joby i timeouty IVR. Zrób zrzut wątków (`jcmd <pid> Thread.print`,
wątki `cc-scheduler-*`), na panelu „Scheduled job duration” znajdź długi job.

### JvmHeapHigh (> 85% przez 5 min)
Sprawdź GC (`jvm_gc_pause_seconds`), liczbę sesji WS i trwające importy/eksporty. Przy rosnącym zużyciu po GC zrób
`jcmd <pid> GC.heap_dump` (plik zawiera dane osobowe) i restartuj; inaczej zwiększ limit pamięci kontenera.

### WebSocketReconnectStorm (> 50 CONNECT w 2 min i > połowy aktywnych sesji)
Sprawdź restart/deploy instancji, proxy (timeouty `/ws`), `ws_heartbeat_timeout_total`, `ws_sessions_closed_total{reason}`.
Po zaplanowanym deployu alert jest spodziewany i powinien sam zniknąć.

### WebSocketConnectInternalErrors
Najczęściej niedostępny Redis (blacklista tokenów). Sprawdź Redis, potem logi `ws.connect`.

### WebSocketFanoutRedisUnavailable
Zdarzenia nie docierają na inne instancje. Sprawdź Redis (`PING`, pamięć, `client list type pubsub`) i komponent
`webSocketFanout` w `/actuator/health`.

### WebSocketForeignDestination
Próba subskrypcji cudzego tenanta lub użytkownika. W logach WARN odczytaj `userId`, `tenantId` i adres docelowy; ustal, czy to
błąd frontendu, czy atak; w razie ataku zablokuj konto i unieważnij sesje.

### WebSocketBadSignature / WebSocketAcceptUnsignedEnabled
Porównaj `WEBSOCKET_HMAC_SECRET` na wszystkich instancjach (rotacja: `DEPLOYMENT.md`, sekcja o HMAC). Jeśli sekrety są
zgodne, ktoś publikuje do Redis: sprawdź dostęp i ACL. `accept-unsigned` wyłącz po zakończeniu rolling deploy.

### RabbitQueueBacklog (> 500 przez 5 min) i RabbitQueueWithoutConsumers
Panel „RabbitMQ queue depth” i „Listener mean processing time”; UI RabbitMQ (`:15672`). Sprawdź błędy consumera i pulę DB,
dodaj instancję. Kolejki `cc.queue.campaign-dialer`, `cc.queue.notifications` i `cc.queue.csv-import` nie mają dziś
consumera w aplikacji: rosnąca liczba w nich oznacza, że ktoś do nich publikuje (usuń/purge po analizie).

### PubSubDispatchRejected
Kolejka obsługi Redis pub/sub była pełna i wiadomość odrzucono. Sprawdź zrzut wątków, czas obsługi listenerów i Redis.

### MetricsSamplerStalled (brak pełnej próbki przez 5 min)
Gauge `cc_rabbitmq_*` / `cc_ivr_redis_keys` mogą być nieaktualne. Sprawdź brokera (alarmy zasobów w UI) lub Redis oraz
wątek `cc-metrics-sampler` w zrzucie wątków. Próg zakłada `METRICS_SAMPLE_INTERVAL` wyraźnie poniżej 5 min.

### DialerCallStateLost
Połączenie zestawiono, ale nie zapisano jego stanu. Sprawdź Redis i logi dialera (tag `source`), zweryfikuj rekord
kampanii i rozmowę w konsoli Twilio.

### RabbitDeadLetters
Wiadomość przetworzona nieudanie mimo ponowień. Szukaj w logach `DeadLetterConsumer` (tylko metadane), usuń przyczynę.
Alert dotyczy wspólnej kolejki `cc.queue.dead-letter`, więc obejmuje też zdarzenia e-mail (`cc.queue.email-events`);
źródło wskazuje pole „Oryginalna kolejka” w logu (osobnego alertu dla e-mail nie ma, bo `x-death` nie jest metryką).

**Ponowienie zdarzenia e-mail z DLQ (BE-402).** `DeadLetterConsumer` opróżnia DLQ, więc samej wiadomości nie da się wskrzesić
z brokera; zostają `messageId` i `tenantId` z logu. Zdarzenie odtwarzasz z wiersza `email_message` i publikujesz ponownie
(UI RabbitMQ, „Publish message”, exchange `cc.events`, `content_type: application/json`, bez nagłówka `__TypeId__`;
odbiorca wnioskuje typ z parametru metody `@RabbitListener`: `JacksonJsonMessageConverter` ma domyślnie
`TypePrecedence.INFERRED`, a `content_type` musi zawierać `json`). Ciało to rekord `EmailEvent`: `eventType`, `messageId`, `tenantId`, `contactId`,
`agentId`, `queueId`, `fromAddress`, `subject`, `direction`, `timestamp`, `metadata` (dla wysyłki z karty klienta
`{"customerId": "…"}`), `messageAt` (pełny klucz wiadomości, `email_message.message_at`).
- `email.sent` (routing key `email.sent`): ponowienie jest idempotentne. Ad hoc: kontakt już istnieje dla `emailMessageId`
  (`channel_metadata`), więc duplikat jest pomijany. Odpowiedź: to samo dla `inboundContactId`. Gdy klient został w międzyczasie
  zanonimizowany, zdarzenie idzie ścieżką BE-392: bez kontaktu, wiadomość zostaje zanonimizowana.
- `email.queued` (routing key `email.queued`): bez strażnika duplikatów. Ponów tylko wtedy, gdy
  `SELECT contact_id FROM email_message WHERE message_id = … AND message_at = …` zwraca `NULL`; inaczej powstałby drugi kontakt.
- Tryb awarii `email.queued` (BE-402): konsument bierze blokadę `FOR SHARE` na kliencie nadawcy. Gdy trwa długa
  `anonymize_customer` tego klienta i oczekiwanie na blokadę przekroczy 5 s (limit zapytania JPA), zdarzenie jest ponawiane,
  po wyczerpaniu ponowień trafia do DLQ i **nie powstaje kontakt** (mail nie dociera do agenta, poza ogólnym alertem
  `RabbitDeadLetters` nikt nie jest powiadamiany). Wiadomość leży wtedy z jawnymi danymi, więc **wymazanie danych klienta jest
  niepełne do czasu ponowienia zdarzenia albo sweepa osieroconych wiadomości (BE-127)**. Osobno: nowy mail od nadawcy
  zanonimizowanego w trakcie przetwarzania jest świadomie pomijany (bez kontaktu); widać to w metryce
  `email.event.skipped{reason="customer_anonymised",path="inbound|reply|adhoc"}` oraz w logu `warn`.
- Dopóki zdarzenie nie zostanie przetworzone, wiadomość leży bez kontaktu z jawnymi danymi. Jeśli klient ma być
  zanonimizowany przed ponowieniem, ponowienie jest nadal bezpieczne (ścieżka BE-392); bez ponowienia dane usunie dopiero sweep
  osieroconych wiadomości po okresie retencji (BE-127).
- Częsta przyczyna to oczekiwanie na blokadę klienta dłuższe niż limit zapytania (równoległa, długa anonimizacja):
  po jej zakończeniu ponowienie przechodzi.

### RabbitQueueDepthUnreadable
RabbitMQ niedostępny albo kolejka nie istnieje. Sprawdź brokera i komponent `rabbit` w `/actuator/health`.

### SchedulerLockError / SchedulerLockErrorPersistent / SchedulerLockExpiredAndTakenOver
`error`: baza niedostępna, brak uprawnień do tabeli `shedlock` lub błąd SQL (log `provider_error`). `taken_over`: job trwał
dłużej niż `lockAtMostFor` i wykonał się drugi raz; skróć job albo podnieś limit (log `lock_expired_while_running`).

### SchedulerLockNotAcquired i SchedulerLockBusyWithSingleReplica
Joby ETL nie działają: żadna instancja nie bierze blokady (zawieszony scheduler, baza) albo trzyma ją osierocony wpis.
Sprawdź wiersz w tabeli `shedlock` (`lock_until`, `locked_by`), `SchedulerOverdue` i `etl_sync_state.last_run_at`.

### RoutingPassesSkipped (> 20 w 5 min)
Blokada kolejki routingu jest zajęta dłużej niż `routing.queue-lock.wait-ms`. Sprawdź czas zapytań routingu i pulę DB.

### TwilioWebhookSlow (p95 > 2 s) i TwilioWebhookErrors (> 3 odpowiedzi 5xx w 5 min)
Twilio po 15 s przerywa żądanie (błąd w konsoli Twilio 11200). Sprawdź pulę DB, Redis (stan IVR) i logi kontrolera.

### VoicebotSlotsRejected
`GLOBAL_CEILING`: osiągnięty sufit `VOICEBOT_GLOBAL_MAX_CONCURRENT_CALLS`. `UNAVAILABLE`: Redis. Rozmowy idą do konsultantów.

### UnauthorizedRevokedOrBlocked (> 20 w 5 min)
`revoked`: użycie unieważnionych tokenów (po „wyloguj wszędzie” spodziewane krótko). `tenant_blocked`: ruch z wyłączonego
tenanta. Sprawdź źródłowe adresy w logach proxy.

### AuthUnavailable
Nie można zweryfikować uwierzytelnienia (baza/Redis): użytkownicy dostają 401. Sprawdź `/actuator/health`.
