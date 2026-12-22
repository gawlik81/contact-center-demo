# 8. Infrastruktura i wdrożenie

## 8.1 Docker Compose – usługi

Projekt uruchamia się przez dwa pliki compose łączone razem:

```bash
docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml up -d --remove-orphans
```

> **Zawsze** podawaj `--env-file .env.local-demo` i **oba** pliki `-f`. Pominięcie tych flag
> użyje domyślnych/puste haseł (`guest:guest`) i może odtworzyć kontenery z błędną konfiguracją,
> niszcząc dane w wolumenach (patrz `CLAUDE.md`).

### Usługi z `docker-compose.yml` (baza infrastruktury)

| Usługa | Obraz | Port (host) | Rola |
|--------|-------|-------------|------|
| `postgres` | `postgres:16-alpine` | 5432 | Główna baza OLTP, multi-tenant |
| `redis` | `redis:7-alpine` | 6379 | Cache, sesje, presence, JWT blacklist |
| `rabbitmq` | `rabbitmq:3.13-management-alpine` | 5672 (AMQP), 15672 (UI) | Broker eventów (BE ↔ voicebot) |
| `minio` + `minio-init` | `minio/minio:latest` / `minio/mc:latest` | 9000 (S3 API), 9001 (Console) | Object storage – nagrania rozmów. `minio-init` tworzy bucket przy starcie |
| `clickhouse` + `clickhouse-init` | `clickhouse/clickhouse-server:24.3` | 8123 (HTTP/JDBC), 9002→9000 (native TCP) | Data Warehouse (raporty) |
| `voicebot` | build z `voicebot/` (FastAPI) | 8001 | Serwis AI: ASR/NLU/podsumowania |

### Nadpisania z `docker-compose.local-demo.yml`

| Usługa | Zmiana |
|--------|--------|
| `backend` | build z `./backend` (`Dockerfile.backend`), profil Spring `prod`, healthcheck na `/actuator/health`, porty wewnętrzne (`expose: 8080`) |
| `frontend` | build z `./frontend` (`Dockerfile.frontend`), serwowany przez wewnętrzny Nginx (`expose: 80`) |
| `nginx` | dodatkowy reverse-proxy `cc-nginx`, **jedyny port wystawiony na hosta: 80** (SSL terminowany przez ngrok – stąd brak 443 lokalnie); konfiguracja: `nginx/nginx-local-demo.conf` |
| `postgres`, inne | porty hosta zresetowane (`!reset []`) – usługi dostępne tylko w sieci `cc-network`, nie na hoście |

Sieć: wszystkie usługi w `cc-network` (Docker bridge network).

## 8.2 Zmienne środowiskowe (`.env.local-demo`)

Plik `.env.local-demo` definiuje konfigurację dla local-demo. Najważniejsze grupy zmiennych
(nazwy – wartości w pliku lokalnym, nie commitować realnych sekretów produkcyjnych):

| Grupa | Zmienne |
|-------|---------|
| Baza danych | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE` |
| Redis | `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `REDIS_DATABASE`, `REDIS_SSL_ENABLED`, `REDIS_POOL_*` |
| RabbitMQ | `RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USERNAME`, `RABBITMQ_PASSWORD`, `RABBITMQ_VHOST`, `RABBITMQ_SSL_ENABLED` |
| S3/MinIO | `S3_ENDPOINT`, `S3_PUBLIC_ENDPOINT`, `S3_REGION`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_PATH_STYLE_ACCESS` |
| ClickHouse | `CLICKHOUSE_URL`, `CLICKHOUSE_USER`, `CLICKHOUSE_PASSWORD`, `ETL_DW_TYPE` |
| JWT / bezpieczeństwo | `JWT_PRIVATE_KEY_LOCATION`, `JWT_PUBLIC_KEY_LOCATION` (albo `JWT_PRIVATE_KEY_VALUE`, `JWT_PUBLIC_KEY_VALUE`; własna para RSA, para z repozytorium jest odrzucana na `prod`, BE-385; `APP_JWT_ALLOW_REPOSITORY_KEY` tylko local-demo), `JWT_ACCESS_TOKEN_TTL`, `JWT_REFRESH_TOKEN_TTL`, `APP_ENCRYPTION_SECRET`, `EMAIL_ENCRYPTION_KEY`, `SOCIAL_TOKEN_ENCRYPTION_KEY` |
| Twilio | `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_STATUS_CALLBACK_URL`, `TWILIO_SIGNATURE_VALIDATION_ENABLED`, `TWILIO_RECORDING_ENABLED`, `TWILIO_PER_TENANT_CALLBACK_URL_ENABLED` |
| Social webhooks (Meta) | `SOCIAL_WEBHOOK_SIGNATURE_VALIDATION_ENABLED` (domyślnie `true`), `FACEBOOK_APP_SECRET`/`INSTAGRAM_APP_SECRET`/`WHATSAPP_APP_SECRET` (fallback podpisu), `META_WEBHOOK_VERIFY_TOKEN`, `SOCIAL_WEBHOOK_MAX_BODY_BYTES` |
| Social webhooks - limit body | nginx `location ^~ /api/webhooks/` ma `client_max_body_size 1m` (główny strażnik pamięci), aplikacja dodatkowo `SOCIAL_WEBHOOK_MAX_BODY_BYTES` (413) - defense in depth, limity trzymać zgodne |
| Voicebot | `VOICEBOT_ENABLED`, `VOICEBOT_URL` |
| Dialer | `DIALER_AGENT_POLL_INTERVAL_MS` |
| Inne | `SERVER_PORT`, `SPRING_PROFILES_ACTIVE`, `CORS_ALLOWED_ORIGINS`, `WEBSOCKET_ALLOWED_ORIGINS`, `LOG_PATH`, `LOG_FILE`, `PROMETHEUS_ENABLED`, `METRICS_SCRAPE_PORT`, `METRICS_SCRAPE_ADDRESS`, `METRICS_SAMPLE_INTERVAL`, `APP_BASE_URL` |

## 8.3 Lokalne porty (po `docker compose up -d` – usługi bazowe)

| Usługa | Adres lokalny |
|--------|----------------|
| PostgreSQL | `localhost:5432` (db=`contact_center_dev`, user=`postgres`, pass=`postgres`) |
| Redis | `localhost:6379` |
| RabbitMQ | `localhost:5672`, UI: `localhost:15672` (guest/guest) |
| MinIO | `localhost:9000` (S3 API), `localhost:9001` (Console) |
| ClickHouse | `localhost:8123` (HTTP), `localhost:9002` (native TCP) |
| Voicebot | `localhost:8001` |
| Backend (dev, poza Docker) | `localhost:8080`, Swagger: `/swagger-ui.html` |
| Frontend (dev, `npm start`) | `localhost:4200` z proxy → `localhost:8080` |

W trybie **local-demo** (pełny stack w Dockerze + Nginx + ngrok) wystawiony jest tylko port **80**
przez kontener `cc-nginx` – pozostałe usługi komunikują się wewnętrznie przez `cc-network`.

## 8.4 Reverse proxy (Nginx)

`nginx/nginx-local-demo.conf` – konfiguracja Nginx dla local-demo:
- routing `/` → `cc-frontend` (statyczny Angular build),
- routing `/api`, `/ws` (i webhooki Twilio) → `cc-backend:8080`,
- SSL terminowany na zewnątrz (ngrok), Nginx słucha tylko HTTP (port 80).

## 8.5 Persystencja (wolumeny)

| Wolumen | Zawartość |
|---------|-----------|
| `postgres_data` | dane PostgreSQL |
| `redis_data` | dane Redis (AOF/RDB) |
| RabbitMQ, MinIO, ClickHouse | własne wolumeny danych (definiowane w `docker-compose.yml`) |
| `backend_logs`, `nginx_logs` | logi aplikacyjne (local-demo) |

`docker compose down` zachowuje wolumeny; `docker compose down -v` usuwa dane – używać tylko
świadomie.

## 8.6 Build obrazów

- Backend: `backend/Dockerfile.backend` – wieloetapowy build Maven → JRE 25 (Java 25 od PR #103; plan wdrożenia produkcyjnego tego skoku: [`MIGRACJA-PROD-JAVA25.md`](../../MIGRACJA-PROD-JAVA25.md)).
- Frontend: `frontend/Dockerfile.frontend` – `npm run build` → statyczne pliki serwowane przez
  Nginx w kontenerze.
- Voicebot: `voicebot/Dockerfile` (jeśli istnieje) – Python + zależności z `requirements.txt`,
  model Whisper ładowany przy starcie (`lifespan`).

## 8.7 Healthchecki i kolejność startu

`docker-compose.local-demo.yml` definiuje `depends_on` z `condition: service_healthy` dla
`postgres`, `redis`, `rabbitmq` – backend startuje dopiero gdy te usługi są zdrowe. Backend ma
własny healthcheck (`/actuator/health`) z `start_period: 120s` (czas na migracje Flyway i
rozgrzanie).

## 8.8 LZ4 na obrazie Alpine (musl) – pomiar BE-292

Pomiar BE-292 (2026-12-19): wpływ implementacji LZ4 (`at.yawk.lz4:lz4-java` 1.10.4) na ETL do ClickHouse
na runtime `eclipse-temurin:25-jre-alpine` (musl) w porównaniu z `eclipse-temurin:25-jre` (glibc).
Skrypty: [`perf/lz4-be292/`](../../perf/lz4-be292/) (kontenery jednorazowe `cc-be292-*`, poza zwykłym zestawem testów).
`run.sh` przeszedł w całości (exit 0, powtórzenie pomiaru 2026-12-19, digesty obrazów zapisywane do logu `run-*.log`):
alpine `sha256:69c2a26e…`, glibc `sha256:daac5882…`, ClickHouse 24.3 `sha256:85b97f63…`.

**Ustalenia**

1. **Założenie „na musl działa JavaSafe” nie jest prawdziwe dla naszego obrazu.** Biblioteka natywna z JAR-a
   (`liblz4-java.so`, budowana pod glibc) importuje tylko podstawowe symbole libc i ładuje się na musl bez `gcompat`.
   Na `25-jre-alpine` jako użytkownik `ccapp` (uid 100, jak w `backend/Dockerfile.backend`; `MapsCheck` wypisuje uid z
   `/proc/self/status`) `LZ4Factory.fastestInstance()` zwraca **JNI** (`/proc/self/maps` pokazuje `/tmp/liblz4-java-*.so`),
   tak samo jak na glibc. `fastestInstance()` wybiera wyłącznie JNI albo JavaSafe; wariant JavaUnsafe istnieje w JAR-ze
   (`LZ4JavaUnsafe*`), ale jest dostępny tylko jawnie przez `LZ4Factory.unsafeInsecureInstance()` (`unsafeInstance()`
   zwraca JavaSafe), więc realny fallback to **JavaSafe**.
2. **JavaSafe wybierany jest tylko wtedy, gdy nie da się załadować natywnej biblioteki** – biblioteka jest
   rozpakowywana do `java.io.tmpdir` (`/tmp`) i ładowana z niego, więc fallback następuje przy `/tmp` zamontowanym
   `noexec` albo przy `read_only` rootfs bez zapisywalnego `/tmp` (sprawdzone: oba przypadki dają JavaSafe, bez błędu).
   Dla Kubernetes/`readOnlyRootFilesystem` trzeba więc zapewnić zapisywalny, wykonywalny `/tmp` (lub `-Djava.io.tmpdir`).
3. **ETL domyślnie w ogóle nie kompresuje żądań zapisu.** W `clickhouse-jdbc` 0.6.5 `compress=true` jest **domyślne** i
   oznacza kompresję *odpowiedzi serwera* (klient dekompresuje LZ4 odpowiedzi INSERT – rx 2–3 MB/1 mln wierszy, pomijalne),
   a kompresja *żądania klienta* to `decompress=true` (domyślnie `false`). Backend zapisuje do ClickHouse z URL-em bez
   parametrów i niczego z niego nie czyta, więc ścieżka kompresji żądań w produkcji jest nieużywana (licznik bajtów:
   150,9 MB/1 mln wierszy bez kompresji, 80,9 MB z `decompress=true`).
4. **Kruchość: ładowanie glibcowej `.so` na musl działa „przypadkiem”.** Zachowanie nie jest udokumentowane ani gwarantowane
   (musl rozwiązuje SONAME `libc.so.6` do własnej libc, a użyte symbole GLIBC_2.2.5/2.4/2.14 mają odpowiedniki). Kolejne
   wydanie lz4-java zbudowane z innymi symbolami (np. `fcntl64`, `__memcpy_chk`, nowsze GLIBC_2.x) może przestać się
   ładować, a **fallback do JavaSafe jest cichy** (brak błędu i brak ostrzeżenia, tylko ~2,5× wolniejsza kompresja). Przy
   każdej aktualizacji lz4-java uruchomić smoke check na obrazie runtime, np. `java -cp 'lib/*' MapsCheck` z
   `perf/lz4-be292/` albo jednolinijkowiec drukujący `LZ4Factory.fastestInstance()` (oczekiwane `LZ4Factory:JNI`).

**Metoda.** Maszyna: 4 vCPU laptop (x86_64), Docker, każdy klient `--cpus=2`, ClickHouse `clickhouse/clickhouse-server:24.3`
(ten sam tag co `docker-compose.yml`, osobny kontener, `--cpus=2`). (a) mikrobenchmark LZ4 na bloku 500 wierszy
(~73 KB, układ jak w INSERT do `contacts_dw`, 13 kolumn; `--cpus=1`, mediana z 7 serii po 4000 iteracji, rozgrzewka 3000).
(b) end-to-end: 1 mln wierszy, `PreparedStatement` + `executeBatch` co 500 wierszy (`etl.sync.write-batch-size`), to samo
SQL co `ClickHouseDwWriter`, tabela `contacts_dw` z V001, 3 powtórzenia na wariant, **jedno połączenie na cały przebieg**.
Typowy cykl ETL to maks. 100 tys. wierszy (`fetch-limit` 5000 × `max-batches-per-cycle` 20), pomiar to 10× większy wolumen.

**(a) Przepustowość LZ4 (MB/s, 2 przebiegi na obraz)**

| Obraz | Implementacja | Kompresja | Dekompresja |
|---|---|---|---|
| alpine | JNI (wybrana) | 664–666 | 1066–1076 |
| alpine | JavaSafe | 267–269 | 943–1073 |
| glibc | JNI (wybrana) | 650–662 | 985–1077 |
| glibc | JavaSafe | 264–277 | 1058–1063 |

Współczynnik kompresji ~2,4× (JNI 2,36, JavaSafe 2,38). Alpine i glibc są równoważne; różnicę robi tylko JNI vs JavaSafe
(kompresja 2,5× wolniejsza, dekompresja bez różnicy). Kontrolne powtórzenie `run.sh` dało te same proporcje przy niższych
bezwzględnych wartościach (JNI ~540–590 MB/s, JavaSafe ~175–245 MB/s; maszyna była wtedy obciążona).

**(b) 1 mln wierszy, wall / CPU klienta (mediana z 3, pierwszy pomiar)**

| Wariant | Wall [s] | CPU klienta [s] | Wysłane [MB] |
|---|---|---|---|
| alpine, domyślnie (bez kompresji żądań) – **konfiguracja produkcyjna** | 17,55 | 10,62 | 150,9 |
| alpine, `decompress=true`, JNI | 18,10 | 11,91 | 80,9 |
| alpine, `decompress=true`, JavaSafe (`/tmp` noexec) | 19,34 | 13,36 | 80,9 |
| glibc, domyślnie | 18,25 | 10,37 | 150,9 |
| glibc, `decompress=true`, JNI | 18,90 | 11,79 | 80,9 |

Powtórzenie `run.sh` (maszyna obciążona innymi procesami, wall 17–35 s, rozrzut ±30%) potwierdziło kierunek: CPU klienta
alpine 12,86 / 14,48 / 14,92 s (domyślnie / JNI / JavaSafe), glibc 10,95 / 12,35 / 16,38 s; wysłane bajty identyczne.
Liczby z tabeli są wiarygodniejsze (cichsza maszyna); powtórzenie służy sprawdzeniu, że skrypt działa od początku do końca.

**Narzut kompresji w sterowniku (nie „udział LZ4”).** Różnica CPU klienta względem bazy (alpine, mianownik = baza 10,62 s)
to koszt *całej ścieżki kompresji sterownika* (ramkowanie bloków, suma kontrolna ClickHouse, kopie buforów, kompresor):
JNI +1,29 s (~12%), JavaSafe +2,74 s (~26%) na 1 mln wierszy. Sam LZ4 jest wielokrotnie mniejszy – oszacowanie z
mikrobenchmarku (150,9 MB / przepustowość kompresji, ten sam mianownik): JNI ok. 0,23 s (~2%), JavaSafe ok. 0,56 s (~5%).
Różnica JNI↔JavaSafe w e2e (1,45 s) jest ~4× większa niż w mikrobenchmarku (0,33 s), więc dokładnego „udziału LZ4” w
CPU sterownika nie zmierzyliśmy. Czas ścienny prawie bez zmian (zdominowany przez serializację JDBC i serwer, ~10 µs
CPU/wiersz). Dla cyklu 100 tys. wierszy narzut ścieżki kompresji to ok. 0,13 s (JNI) / 0,27 s (JavaSafe) CPU na cykl co
60 s – pomijalne.

**Decyzja (BE-292): zostajemy na `eclipse-temurin:25-jre-alpine`, bez zmian w kodzie i obrazie.**
Przy konfiguracji produkcyjnej kompresja żądań nie bierze udziału w zapisie, a nawet po jej włączeniu narzut to ~12% CPU
klienta (JNI na musl działa) i ≤26% w najgorszym przypadku JavaSafe, bez wpływu na czas ścienny ETL. Zmiana obrazu na glibc
nie przyniosłaby żadnej korzyści (JNI ładuje się na obu). Kryterium ponownej oceny: włączenie `decompress=true` albo
pojawienie się odczytów z ClickHouse.

**Działania towarzyszące (osobne zadania, nie część BE-292):**
- Poprawić błędne założenie „na musl JavaSafe” w opisach BE-292 i BE-291 (`TASKS-BACKEND.md`, `PROGRESS.md`): na alpine
  działa JNI, JavaSafe tylko przy braku wykonywalnego `/tmp`. (`backend/app/pom.xml` i `MIGRACJA-JAVA25.md` takiego
  twierdzenia nie zawierały; komentarz w `pom.xml` doprecyzowano.)
- W planie wdrożenia (BE-291) zaznaczyć: przy `readOnlyRootFilesystem` dodać `emptyDir` na `/tmp` bez `noexec`; fallback jest cichy.
- Smoke check `fastestInstance()` = JNI przy każdej aktualizacji lz4-java (punkt 4 ustaleń).
- Jeśli kiedyś włączymy `decompress=true` (mniejszy ruch do ClickHouse, ~46% mniej bajtów), powtórzyć pomiar na docelowym
  łączu; przy ETL w tej samej sieci korzyść jest znikoma.

**Nie zmierzono:** (1) **koszt połączenia na batch** (zmierzony później w BE-390, §8.9) – produkcja używa `JdbcTemplate.batchUpdate` na `DriverManagerDataSource`
(`ClickHouseDataSourceConfig`, bez puli), czyli tworzy nowe połączenie (nowy klient HTTP sterownika) przy każdym wywołaniu,
co ≤500 wierszy; benchmark używa jednego połączenia na cały przebieg, więc ten koszt (prawdopodobnie większy niż koszt
LZ4) nie jest pokryty; (2) ścieżki odczytu z kompresją odpowiedzi (backend nie czyta z ClickHouse); (3) wpływu MV z
`dw/migrations/V002/V003` na czas zapisu; (4) zachowania przy wielu równoległych cyklach; (5) obsługi `null` w kolumnach
(benchmark ustawia wszystkie pola); (6) profilu CPU samego LZ4 wewnątrz JDBC (patrz wyżej: tylko oszacowanie z
mikrobenchmarku); (7) klient i serwer ClickHouse współdzielą 4 vCPU laptopa (po `--cpus=2`), więc różnice czasu ściennego
poniżej ~5% to szum.

## 8.9 Pula połączeń do ClickHouse – pomiar BE-390

Pomiar BE-390 (2026-12-21): koszt otwierania nowego połączenia (klienta HTTP `clickhouse-jdbc` 0.6.5) przy każdym
`JdbcTemplate.batchUpdate` w `ClickHouseDwWriter`, czyli stan sprzed BE-390 (`DriverManagerDataSource`), wobec ponownie
używanego połączenia. Skrypty: [`perf/clickhouse-pool-be390/`](../../perf/clickhouse-pool-be390/) (kontenery jednorazowe
`be390-*`, poza zwykłym zestawem testów; uruchomienie: `./run.sh`, parametry `ROWS`, `BATCH`, `REPS`).

**Metoda.** Ta sama maszyna i układ co w §8.8: 4 vCPU laptop (x86_64), Docker, klient na `eclipse-temurin:25-jre-alpine`
(`--cpus=2`, sha256:69c2a26e…), ClickHouse `clickhouse/clickhouse-server:24.3` (sha256:85b97f63…, ten sam tag co
`docker-compose.yml`, osobny kontener `--cpus=2`, dane na tmpfs), tabela `contacts_dw` z V001 (bez MV). Zapis przez
`JdbcTemplate.batchUpdate` (jak w `ClickHouseDwWriter`, ten sam INSERT na 13 kolumn), partie po 500 wierszy
(`etl.sync.write-batch-size`), rozgrzewka 5 partii poza pomiarem. Trzy warianty `DataSource`, ten sam kod:
`perbatch` = `DriverManagerDataSource` (stan sprzed BE-390), `single` = jedno połączenie na cały przebieg (górna granica),
`hikari` = `HikariDataSource`, `maximumPoolSize=2` (stan po BE-390). Warianty przeplatane w 3 powtórzeniach.

**Wynik: 300 tys. wierszy (600 partii), 3 powtórzenia – wall / CPU klienta / ms na partię**

| Wariant | Wall [s] | CPU klienta [s] | ms / partię |
|---|---|---|---|
| `perbatch` (przed) | 51,40 / 50,85 / 49,23 (mediana 50,85) | 16,22 / 15,50 / 16,17 (mediana 16,17) | 85,7 / 84,8 / 82,1 |
| `single` (jedno połączenie) | 24,66 / 20,64 / 23,89 (mediana 23,89) | 11,12 / 10,88 / 11,08 (mediana 11,08) | 41,1 / 34,4 / 39,8 |
| `hikari` (po) | 22,41 / 27,22 / 23,48 (mediana 23,48) | 11,06 / 11,00 / 10,38 (mediana 11,00) | 37,4 / 45,4 / 39,1 |

Dodatkowo pełny przebieg 1 mln wierszy (2000 partii, jedno powtórzenie; drugie `perbatch` 170,9 s): `perbatch` 153,7 s wall /
33,4 s CPU, `single` 65,4 s / 23,0 s, `hikari` 77,1 s / 23,0 s. Dalszych powtórzeń 1 mln nie robiono (jeden przebieg
trwa ok. 5 min); 300 tys. × 3 daje powtarzalny wynik.

**Wnioski**

1. Połączenie na partię kosztuje ok. **45,6 ms wall i ok. 8,6 ms CPU klienta na partię** ponad ponownie używane
   połączenie (mediana `perbatch` 84,8 ms vs `hikari` 39,1 ms na partię; wall 50,85 s vs 23,48 s, CPU 16,17 s vs 11,00 s na 600 partii, czyli ok. +47%).
   Zapis jest więc ok. **2,2× dłuższy** (wall) bez puli. To większy koszt niż cała ścieżka LZ4 z §8.8 (+12% CPU), czyli
   hipoteza z BE-292 się potwierdziła.
2. W serii 300 tys. × 3 pula (`hikari`, rozmiar 2) jest w granicach szumu od jednego współdzielonego połączenia (wall 23,5 vs
   23,9 s, CPU 11,0 vs 11,1 s; rozrzut wall między powtórzeniami to 20,6–27,2 s). W pojedynczym przebiegu 1 mln `hikari` wyszedł
   o 18% wolniej niż `single` (77,1 vs 65,4 s wall przy tym samym CPU 23,0 s) - jedno powtórzenie, nie wyciągamy z niego wniosku.
   Wariant `hikari` w benchmarku pracował bez przerw między partiami, więc **narzut walidacji połączeń (`SELECT 1` po
   bezczynności > 500 ms, w produkcji ok. raz na zadanie ETL) nie został zmierzony**; to jedno małe zapytanie HTTP na zadanie.
3. Bezwzględne liczby są ok. 3–4× wolniejsze niż w §8.8 (1 mln wierszy: 65 s vs 17,5 s dla jednego połączenia), bo tu
   zapis idzie przez `JdbcTemplate.batchUpdate` z lambdą wiążącą (bardziej realistycznie, jak w `ClickHouseDwWriter`),
   a nie przez gołe `PreparedStatement`. Różnica względna między wariantami jest tym, co istotne.
4. Dla typowego cyklu ETL (≤100 tys. wierszy, ok. 200 partii) oszczędność to ok. 9 s wall i ok. 1,7 s CPU klienta na
   cykl co 60 s; wartość praktyczna jest umiarkowana (zysk rośnie przy backlogu), ale zmiana jest tania.

**Zmiana (BE-390).** `ClickHouseDataSourceConfig` tworzy `HikariDataSource` o nazwie puli `clickhouse-dw` (inna niż pula
PostgreSQL, więc metryki `hikaricp.*{pool=...}` nie kolidują; bean nie jest `@Primary`, głównym `DataSource` zostaje
PostgreSQL z `PostgresDataSourceConfig`). Pula startuje leniwie, `initializationFailTimeout=-1`, `minimumIdle=0`: aplikacja
startuje przy niedostępnym ClickHouse, a zapis kończy się `DataWarehouseException` po `connection-timeout-ms`. Połączenia są
walidowane przy wypożyczeniu zapytaniem `SELECT 1` (`connectionTestQuery`; `isValid()` sterownika 0.6.5 to tylko `GET /ping`, bez sprawdzenia
poświadczeń i bazy; Hikari waliduje tylko połączenia bezczynne > ok. 500 ms), więc po restarcie ClickHouse martwe połączenie jest wymieniane. Pula jest
zamykana przy zatrzymaniu kontekstu (`destroyMethod=close`). Właściwości (domyślne wartości w `application.yml`):

| Właściwość | ENV | Domyślnie |
|---|---|---|
| `etl.dw.clickhouse.pool.max-size` | `ETL_DW_CLICKHOUSE_POOL_MAX_SIZE` | 3 |
| `etl.dw.clickhouse.pool.connection-timeout-ms` | `ETL_DW_CLICKHOUSE_POOL_CONNECTION_TIMEOUT_MS` | 2000 |
| `etl.dw.clickhouse.pool.idle-timeout-ms` | `ETL_DW_CLICKHOUSE_POOL_IDLE_TIMEOUT_MS` | 600000 |
| `etl.dw.clickhouse.pool.max-lifetime-ms` | `ETL_DW_CLICKHOUSE_POOL_MAX_LIFETIME_MS` | 1800000 |

**Skutki dla monitoringu i zdrowia.** (1) Pula `clickhouse-dw` jest widoczna w metrykach `hikaricp_*{pool="clickhouse-dw"}`; alerty
`HikariConnectionsPending`/`HikariConnectionTimeouts` wykluczają tę pulę, a awarię DW zgłasza osobny alert `DwConnectionTimeouts`
(warning, `deploy/observability/alert-rules.yml`); `AdminMetricsServiceImpl` pomija pulę DW przy odczycie `dbPoolActive/Max`.
(2) `connection-timeout-ms` = 2 s (zamiast 5 s), bo wątek schedulera jest współdzielony przez 5 zadań ETL i liveness, a dawny
`DriverManagerDataSource` przy odmowie połączenia kończył się natychmiast. (3) DataSource DW wchodził do grupy zdrowia `db`
(readiness) już przed BE-390; po zmianie sprawdzenie przy niedostępnym ClickHouse może trwać do `connection-timeout-ms`.
Zachowanie niezmienione (wyłączenie DW z readiness - osobny ticket).

**Ograniczenia pomiaru:** klient i serwer dzielą 4 vCPU laptopa, różnice poniżej ~5% to szum; ClickHouse w sieci Dockera
(opóźnienie połączenia na loopbacku/bridge jest mniejsze niż w sieci produkcyjnej, więc oszczędność tam może być większa);
bez MV z V002/V003.

## 8.10 Więcej informacji

- Pełny opis środowisk produkcyjnych/K8s (jeśli aktualny) – [`DEPLOYMENT.md`](../../DEPLOYMENT.md).
- Komendy referencyjne Dockera – [`DOCKER-COMMANDS.md`](../../DOCKER-COMMANDS.md).
- Jak uruchomić projekt od zera lokalnie – [`09-getting-started.md`](09-getting-started.md).

