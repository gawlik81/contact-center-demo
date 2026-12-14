# Voicebot: dokumentacja operacyjna

## 1. Zmienne i właściwości platformy

Konfiguracja tenantów (agent, klucz, region, sekrety, limit) jest w bazie. Zmienne środowiskowe dotyczą tylko platformy. Źródło: `backend/app/src/main/resources/application.yml`.

| Zmienna | Właściwość | Domyślnie | Uwagi | W `docker-compose.local-demo.yml` |
|---|---|---|---|---|
| `VOICEBOT_PLATFORM_ENABLED` | `voicebot.platform.enabled` | `true` | przełącznik awaryjny | tak |
| `VOICEBOT_PLATFORM_CONNECT_TIMEOUT` | `…connect-timeout` | `2s` | maks. 2 s | tak |
| `VOICEBOT_PLATFORM_READ_TIMEOUT` | `…read-timeout` | `4s` | maks. 4 s | tak |
| `VOICEBOT_PLATFORM_SLOT_TTL` | `…slot-ttl` | `PT45M` | min. 5 min, ostrzeżenie poniżej 30 min | tak |
| `VOICEBOT_GLOBAL_MAX_CONCURRENT_CALLS` | `…global-max-concurrent-calls` | puste | puste lub 0 = brak sufitu | tak |
| `VOICEBOT_PLATFORM_BASEURLS_US` | `…base-urls.US` | `https://api.elevenlabs.io` | tylko do symulacji awarii, dotyczy wszystkich tenantów US | tak |
| `VOICEBOT_TOOL_SECRET_GRACE` | `…tool-secret-grace` | `PT24H` | maks. 7 dni | nie |
| `VOICEBOT_TOOL_SECRET_ROTATION_LIMIT`, `…_WINDOW` | `voicebot.tool-secret.*` | `5` / `PT1H` | | nie |
| `VOICEBOT_CONNECTION_TEST_LIMIT`, `…_WINDOW` | `voicebot.connection-test.*` | `10` / `PT1M` | | nie |
| `VOICEBOT_WEBHOOK_KNOWN_TENANTS_TTL` | `voicebot.webhook.known-tenants-ttl` | `60s` | | nie |
| `VOICEBOT_LEGACY_IMPORT_ENABLED` | `voicebot.legacy-import.enabled` | `false` | jednorazowy import PoC | tak |
| `ELEVENLABS_*` | `elevenlabs.poc.*` | puste | przestarzałe (BE-333) | tak |

„Nie” w ostatniej kolumnie: zmienna przekazana tylko przez dodatkowy `--env-file` nie trafi do kontenera. Dotrze tam przez `env_file` usługi (`.env.local-demo`, plik śledzony przez git, więc bez sekretów) albo przez dopisanie do `environment`.

Inne wymagane ustawienia:

- `APP_BASE_URL`: publiczny adres HTTPS. Z niego powstają adresy w panelu, `<Redirect>` do `voicebot-stream-end` i adresy konferencji.
- `APP_ENCRYPTION_SECRET` (`app.encryption.secret`): szyfruje klucze API i sekrety webhooków. Jego zmiana lub utrata uniemożliwia odszyfrowanie; bot przechodzi w fail closed i tenanci muszą wpisać sekrety ponownie.
- Ruch wychodzący HTTPS do `api.elevenlabs.io` i `api.{eu,in,sg}.residency.elevenlabs.io`.
- Redis i Twilio muszą działać; bez Redis nowe rozmowy trafiają do kolejki.

`VOICEBOT_ENABLED` to **inna** funkcja (usługa Python ASR/NLU).

Zawsze używaj pełnej komendy compose (z `CLAUDE.md`):

```bash
docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml up -d --remove-orphans
```

## 2. Przełącznik awaryjny i łagodniejsze opcje

| Działanie | Zasięg | Restart | Skutek |
|---|---|---|---|
| Wyłączenie w panelu tenanta | tenant | nie | nowe rozmowy omijają bota, trwające się kończą |
| `aiAgentsEnabled=false` (SUPER_ADMIN) | tenant | nie | jak wyżej, panel tylko do odczytu |
| Limit `0` | tenant | nie | nowe rozmowy z komunikatem do kolejki |
| `VOICEBOT_PLATFORM_ENABLED=false` | wszyscy | tak | nowe rozmowy omijają bota; węzeł idzie ścieżką `<Record>`/Whisper |
| Usunięcie konfiguracji | tenant | nie | także `escalate` i post-call dostają 401 (transkrypty w locie przepadają) |

Przełącznik awaryjny nie wyłącza tras per tenant ani `voicebot-stream-end`, więc rozmowy w toku się kończą. **Usuwa natomiast stare trasy PoC.** Zmiany w panelu docierają do innych instancji przez Redis, a w razie zgubienia komunikatu po `voicebot.config-cache.ttl` (60 s).

## 3. Nginx i ngrok

`nginx/nginx-local-demo.conf` ma osobny blok `location ^~ /api/webhooks/elevenlabs/` z `client_max_body_size 2m` (tyle samo co limit aplikacji). Po zmianie pliku odtwórz kontener nginx (`up -d --force-recreate nginx` z pełnymi flagami). Konfiguracja produkcyjna w `DEPLOYMENT.md` (sekcja 7.4) nie ma tego bloku; trasy trafiają do `location /api/`.

Zalecenia z `DEPLOYMENT.md` 31.1, **niewdrożone** w `nginx-local-demo.conf`: osobna strefa `limit_req_zone` dla webhooków ElevenLabs, `real_ip` za ngrok lub load balancerem, `client_body_timeout`.

ngrok: instalacja i usługa w [`DEPLOYMENT.md`](../../DEPLOYMENT.md), sekcje 26–32 i 36. Po zmianie adresu tunelu: zaktualizuj `APP_BASE_URL`, odtwórz backend, popraw adresy w Twilio, URL narzędzia w każdym agencie i utwórz webhooki post-call od nowa. Statyczna domena pozwala tego uniknąć.

**Adresy webhooków w panelu.** `VoicebotConfigServiceImpl` ukrywa je (`BASE_URL_NOT_CONFIGURED`), gdy `app.base-url` jest pusty, zawiera `PLACEHOLDER` (niewypełniony szablon z `DEPLOYMENT.md`) albo gdy w profilu `prod` nie ustawiono `APP_BASE_URL` i obowiązuje wbudowany adres domyślny z `application.yml`. Adres ustawiony jawnie jest pokazywany, także tunel ngrok (np. local-demo, które działa z profilem `prod`). Panel nie sprawdza, czy adres jest osiągalny: po zmianie tunelu zaktualizuj `APP_BASE_URL`.

## 4. Metryki

`/actuator/**` (poza `health`) wymaga tokenu `SUPER_ADMIN`; nginx dodatkowo wpuszcza `/actuator` tylko z localhost i sieci Docker. Przykład: `GET /actuator/metrics/voicebot.slots.active`.

| Metryka | Tagi | Znaczenie |
|---|---|---|
| `voicebot.slots.active` | | rozmowy z botem na platformie (wspólny Redis: agreguj `max`, nie `sum`; `NaN` = Redis nieczytelny) |
| `voicebot.slots.acquired`, `voicebot.slots.released` | | pobrane i zwolnione sloty |
| `voicebot.slots.rejected` | `reason` (`TENANT_LIMIT`, `GLOBAL_CEILING`, `PAUSED`, `UNAVAILABLE`, `INVALID_LIMIT`) | odmowy slotu |
| `voicebot.slots.script` | | czas skryptu Redis |
| `voicebot.calls.skipped` | `reason` (`CAPACITY`, `PAUSED`) | rozmowy skierowane od razu do kolejki |
| `voicebot.webhook.auth.rejected` | `route`, `reason` | odrzucone webhooki |
| `cc.voicebot.availability.errors` | | błąd ustalania dostępności (bot traktowany jako nieaktywny) |

Alerty warte ustawienia: przyrost `slots.rejected` z `GLOBAL_CEILING` lub `UNAVAILABLE`, przyrost `availability.errors`, przyrost `webhook.auth.rejected`, w Redis `evicted_keys > 0`. Prometheus i brak statycznego tokenu dla scrapera: `DEPLOYMENT.md` 31.2.

## 5. Logi

| Fragment | Znaczenie |
|---|---|
| `Voicebot active (voicebot.platform.enabled=true)` | bot zarejestrowany przy starcie |
| `Call handed over to the agent` | udany start rozmowy |
| `Cannot hand the call over` | register-call lub konfiguracja zawiodły; powód w `error=` |
| `register-call failed, one retry` | ponowienie |
| `Bot skipped, the caller goes to the queue` | limit, sufit, pauza (najwyżej co 30 s na tenanta) |
| `Bot failed, queueing the caller` | fallback z `reason=` |
| `Caller moved to the wait conference`, `Contact queued after the bot` | udane przekazanie |
| `Stream end: decision=...` | jedna linia na każdą decyzję po zamknięciu strumienia (`IVR_RESUME`, `IVR_REPLAY`: wyjścia węzła) |
| `IVR resumed after the bot`, `Caller returned to the IVR to escalate` | IVR przejął połączenie po bocie |
| `Aktualizacja statusu kontaktu na COMPLETED: ..., answeredAt=null` | rozłączenie w IVR po wyjściu `next` bota: obsłużony, nie porzucony (BE-341) |
| `HANGUP after the bot asked for a consultant`, `Resume after the bot failed` | **sprawdź drzewo IVR** |
| `escalate rejected`, `escalate: ...` | odrzucenia i błędy narzędzia |
| `save_data: ... outcome=...`, `save_data rejected` | zapis danych przez bota (BE-338); `TOO_LATE` = wywołanie po tym, jak rozmowa poszła dalej; bez wartości w logu |
| `redirect result unknown`, `Redirect never confirmed`, `Giving up queueing` | **wymagają uwagi**: klient mógł utknąć |
| `post-call processed: ..., transcriptSaved=true` | transkrypt zapisany |
| `post-call ignored`, `post-call not stored`, `post-call rejected` | pominięty, błąd zapisu, odrzucony |
| `rejected: missing or wrong tool secret`, `wrong signature` | złe sekrety (najwyżej raz na minutę na przyczynę) |
| `[VoicebotSlots] Slot not taken, Redis failed` | Redis |
| `[VoicebotAvailability] ... fail closed` | baza lub odszyfrowanie |
| `[VoicebotConfig] app.base-url is blank, a template placeholder or the built-in default` | adresy ukryte w panelu |

```bash
docker logs cc-backend --since 15m 2>&1 | grep -E "ElevenLabs|Voicebot"
```

Nie włączaj `logging.level.org.hibernate=DEBUG` (BE-334: sekrety trafiają do logu).

## 6. Wdrożenie

1. Kopia bazy. Migracje `V156` i `V157` wykonują się przy starcie (`DEPLOYMENT.md`, sekcja 14).
2. Sprawdź `APP_BASE_URL`, `APP_ENCRYPTION_SECRET`, ruch wychodzący, nginx.
3. Instalacja z botem PoC: najpierw import i przełączenie adresów wg `DEPLOYMENT.md` 31.1 („Jednorazowy import” i dalej). Nie usuwaj `ELEVENLABS_*`, dopóki agent woła stare adresy. Flaga importu tylko na jeden start: pozostawiona przywraca usuniętą konfigurację i cofnięte uprawnienie.
4. Włącz uprawnienie jednemu tenantowi, ustaw limit 1, wykonaj rozmowę testową: rozmowa z botem, pożegnanie (kontakt `COMPLETED`), eskalacja, transkrypt.
5. Sprawdź metryki i logi, potem włączaj kolejnych tenantów.
6. Jeśli tenanci dzielą jedno konto ElevenLabs, ustaw `VOICEBOT_GLOBAL_MAX_CONCURRENT_CALLS`.

## 7. Wycofanie

Od najłagodniejszego:

1. Wyłączenie bota w panelu tenanta.
2. `PATCH /api/tenants/<tenantId>` z `{"aiAgentsEnabled": false}`.
3. `VOICEBOT_PLATFORM_ENABLED=false` i restart backendu.
4. Usunięcie konfiguracji (twarde usunięcie sekretów).
5. Wycofanie wersji aplikacji: `DEPLOYMENT.md` sekcja 23. Zachowania starszej wersji na bazie po `V156`/`V157` nie weryfikowano.

Powrót na stare trasy PoC po imporcie: `DEPLOYMENT.md` 31.1 („Wycofanie”); wymaga ponownego dostarczenia zmiennych `ELEVENLABS_*`.

## 8. Nieaktualne fragmenty `DEPLOYMENT.md`

`DEPLOYMENT.md` nie został zmieniony. Czytając sekcję 31.1, pamiętaj:

- Konfiguracja przez `ELEVENLABS_*` to etap PoC. Na lokalnym demo plik `.env.elevenlabs.local` **został usunięty**, więc komendy z drugim `--env-file .env.elevenlabs.local` nie zadziałają w podanej postaci. Użyj standardowej komendy z punktu 1. Plik trzeba by utworzyć na nowo tylko na potrzeby importu lub powrotu na stare trasy.
- Tabela narzędzia `escalate` i opis post-call webhooka pokazują **stare adresy bez `tenantId`** i sekrety z env. Obowiązują adresy per tenant i sekrety z panelu ([instrukcja administratora](voicebot-admin.md)).
- Przykłady API ElevenLabs (`cc-poc-post-call`) używają starego adresu.
- Tabela numeru Twilio mówi o „tenancie PoC”; dotyczy każdego tenanta z botem.
- Symulacja awarii przez `VOICEBOT_PLATFORM_BASEURLS_US` jest podana z drugim plikiem env; wystarczy standardowa komenda poprzedzona tą zmienną.
- Opis narzędzia nie wspomina o wymaganym opisie body.
