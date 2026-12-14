# Plan migracji: Java 21 → 25 i Spring Boot 3.3.5 → 4.0.x (z wdrożeniem na local demo)

Status: **plan, nic nie zostało zmienione w kodzie.** Data: 2026-12-06.

Plan oparty na odczycie `backend/pom.xml`, `backend/app/pom.xml`, `backend/Dockerfile.backend`, `.github/workflows/ci.yml` oraz `docker-compose*.yml`. Docelowe wersje bibliotek trzeba zweryfikować w Maven Central, a zmiany Boota 4 w oficjalnym migration guide przed startem prac.

---

## 1. Stan obecny

| Element | Teraz | Uwagi |
|---|---|---|
| JDK (build, runtime, CI) | 21 (Temurin) | `java.version=21`, `Dockerfile.backend`, `ci.yml` |
| Spring Boot | 3.3.5 | po końcu wsparcia OSS |
| Lombok | 1.18.34 | za stary dla JDK 25 |
| JaCoCo | 0.8.12 | za stary dla klas z bytecode'em 25 |
| ASM | 9.10.1 | do weryfikacji (`PluginBytecodeScanner`) |
| springdoc | 2.6.0 | Boot 4 wymaga linii 3.x |
| Testcontainers | 1.20.4 | Boot 4: linia 2.x (zmiana nazw artefaktów) |
| Flyway / MapStruct / jjwt / AWS SDK / ShedLock | 10.20.1 / 1.6.2 / 0.12.6 / 2.28.29 / 6.10.0 | usunąć nadpisania, które BOM już pokrywa |
| JVM flags | G1, `MaxRAMPercentage=75` | bez `--add-opens` |
| Wirtualne wątki | nie używane | |

Systemowy `java` w środowisku deweloperskim to 25, ale backend buduje się na JDK 21 (`JAVA_HOME=java-21`), bo Byte Buddy z BOM-u Boota 3.3.5 wywala testy na 25.

Obszary o największym ryzyku: `PluginBytecodeScanner` i `PlatformApiClassLoader` (ASM, wersje bytecode'u), `TenantAwareRepository`/RLS, `SecurityConfig` (kolejność filtrów), natywne zapytania Hibernate (`createNativeQuery(sql, Entity.class)`), WebSocket/STOMP (BE-274), serializacja Jacksona w Redis `cc:ws:*`.

## 2. Kolejność i podział na PR-y

Najpierw narzędzia, na końcu JDK. Trzy osobne PR-y, każdy do cofnięcia niezależnie.

### Faza 0: punkt odniesienia (0,5 dnia)
- Gałąź `chore/java-25` z `develop`.
- `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 mvn verify -pl app` (z `backend/`): zapisać liczbę testów, failures, skipped, czas i pokrycie.
- Pomiar demo: czas startu kontenera, RSS, `/actuator/health`.

### PR 1: Spring Boot 3.5.x + podniesienie bibliotek (JDK nadal 21)
- Boot 3.3.5 → 3.5.x, usunięcie ostrzeżeń o przestarzałych API.
- Lombok ≥1.18.40, JaCoCo ≥0.8.14, MapStruct (najnowszy 1.6.x), ASM (najnowszy 9.x), Testcontainers.
- `mvn dependency:tree`: wykryć biblioteki ze starym `asm`, `byte-buddy`, `cglib`.
- Kryterium: `mvn verify` zielony, liczba testów jak w Fazie 0.

### PR 2: Spring Boot 4.0.x (JDK nadal 21)
Do przeczytania: oficjalny migration guide 3.5 i 4.0. Czasowo `spring-boot-properties-migrator` do wyłapania zmienionych właściwości w `application*.yml`.

| Obszar | Zmiana | Do sprawdzenia |
|---|---|---|
| Starterы i moduły | Autokonfiguracja rozbita na mniejsze moduły, nowe test-starterы | `app/pom.xml`, pakiety `@WebMvcTest`, `@DataJpaTest`, `@AutoConfigureMockMvc` |
| Jackson 3 | pakiety `tools.jackson.*` | `ObjectMapper`, `@JsonComponent`, serializatory, `jackson-datatype-jsr310`; osobny commit |
| Hibernate 7 / JPA 3.2 | zmiany w HQL, `@Type`, natywnych zapytaniach | `domain.retention`, `TenantAwareRepository`, RLS, `createNativeQuery(sql, Entity.class)` |
| Spring Security 7 | usunięte stare API | `SecurityConfig`, kolejność `JwtAuthFilter` → `TenantFilter` → `UsernamePasswordAuthenticationFilter` |
| Spring Framework 7 | usunięte API `@Deprecated`, JSpecify | kompilacja pokaże braki |
| WebSocket/STOMP | zmiany w brokerze | heartbeat (BE-274) |
| springdoc | linia 3.x | `/swagger-ui.html` |
| Testcontainers | linia 2.x | zmiana nazw artefaktów |

Dodatkowo: sprawdzić, czy `plugin-sdk` wystawia typy Springa lub Jacksona w publicznym API (zgodność istniejących pluginów). Nie zmieniać targetu bytecode SDK.

Kryterium: `mvn verify` zielony na JDK 21, bez usuniętych ani wyłączonych testów. Review: `senior-code-reviewer`.

### PR 3: JDK 25
- `pom.xml`: `java.version` 25 (rozważyć `maven.compiler.release`).
- `Dockerfile.backend`: `maven:3.9.x-eclipse-temurin-25` (builder), `eclipse-temurin:25-jre-alpine` (runtime). Wcześniej sprawdzić, czy tagi istnieją. Fallback: wariant nie-Alpine.
- `ci.yml`: `java-version: '25'`.
- Dokumentacja: `CLAUDE.md`, `TECH-STACK.md`, `DEPLOYMENT.md`, `DOCKER-COMMANDS.md`; po migracji `JAVA_HOME=java-21` nie będzie potrzebne.
- Ryzyka JDK 22–25:
  - `PluginBytecodeScanner`: dodać test na klasie z bytecode'em 69.
  - Dynamiczne ładowanie agentów (Mockito inline, JaCoCo): `-javaagent` w `argLine` surefire albo `-XX:+EnableDynamicAgentLoading` tylko dla testów.
  - JNI i `sun.misc.Unsafe` (JEP 498 i natywny dostęp): ostrzeżenia z Netty, Lettuce, Lombok.
  - G1 zostaje. Generational ZGC i `-XX:+UseCompactObjectHeaders` to opcje po pomiarach.

Po każdym PR: `/verify` (lint, format, testy BE i FE).

## 3. Wdrożenie na local demo

Backend to jedyny kontener budowany z Javy (`cc-backend`, `cc-backend:local`, `Dockerfile.backend`). Postgres 16, Redis 7, RabbitMQ 3.13, MinIO, ClickHouse, frontend i nginx zostają bez zmian. Brak zmian w schemacie DB (Flyway V154, `ddl-auto: validate`).

Wszystkie komendy z `--env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml`. Nigdy `down -v`.

### Etap A: zabezpieczenie (przed pierwszym wdrożeniem)
1. `pg_dump` bazy `contact_center` do pliku z datą.
2. `docker tag cc-backend:local cc-backend:java21-boot33` (obraz do rollbacku).
3. Nie dotykać `.env.local-demo`. Sprawdzić tylko, że `WEBSOCKET_HMAC_SECRET` nie jest pusty (bez niego backend na profilu prod nie wystartuje).
4. Zapisać punkt odniesienia (start, RSS, health, logowanie ADMIN, kampanie, WebSocket).

### Etap C: wdrożenie po każdym PR osobno
1. Checkout gałęzi z PR, `docker compose … build backend` (przebudowa obrazu jest wymagana).
2. `docker compose … up -d --no-deps backend` (tylko jeden kontener).
3. `docker logs -f cc-backend`: walidacja Flyway, brak błędów mapowania Hibernate (`validate`), ostrzeżenia JVM, health `UP` w 120 s.
4. Smoke test w przeglądarce (hard-navigate gubi JWT, nawigować w aplikacji):
   - logowanie ADMIN, odświeżenie tokena, przełączenie tenanta,
   - WebSocket: połączenie, heartbeat, odtwarzanie subskrypcji,
   - kampanie outbound i dialer callback,
   - retention (zapytania natywne),
   - upload i uruchomienie pluginu,
   - Swagger,
   - nagrania i S3, e-mail z załącznikami,
   - odczyt starych rekordów (`jsonb` sprzed migracji).
5. Porównanie z punktem odniesienia, decyzja: zostawić albo rollback.

### Rollback
- Przełączyć `cc-backend` na `cc-backend:java21-boot33` i `up -d --no-deps backend`.
- `pg_restore` tylko jeśli dane zostały zmienione w trakcie. Samo uruchomienie nowego backendu nie zmienia schematu.

## 4. Ryzyka

1. **Rozmiar zmiany w Bootcie 4:** Jackson 3 i Hibernate 7 dotykają całej aplikacji. Stąd osobny PR i pełny review.
2. **Zgodność pluginów:** jeśli `plugin-sdk` wystawia typy Springa lub Jacksona, istniejące pluginy mogą przestać działać.
3. **Redis `cc:ws:*`:** format kopert HMAC i serializacja Jacksona 3 muszą być zgodne ze starymi wiadomościami. W razie problemu krótki restart Redisa.
4. **Dostępność obrazów** `temurin-25` na Alpine (musl).
5. **`jsonb`:** nowy Hibernate może inaczej (de)serializować JSON w kolumnach.
6. **Zależności poza BOM-em** (Testcontainers, AWS SDK, jjwt, ShedLock): sprawdzać osobno.
7. Wersje i zmiany w tabelach powyżej pochodzą z wiedzy, a nie z przeczytanych dokumentów. Pierwszy krok to lektura migration guide i weryfikacja wersji w Maven Central.

## 5. Zadania i agenci

- `backend-dev-expert`: PR 1–3.
- `test-suite-expert`: test skanera na bytecode 69, naprawa testów po Bootcie 4.
- `senior-code-reviewer`: review PR 2 (największe ryzyko).
- Zadania do wpisania w `TASKS-BACKEND.md`: osobne wpisy dla Boot 3.5, Boot 4.0 i JDK 25.
- Wszystkie uruchomienia `mvn` na JDK 21 z `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`, z `backend/`, w foreground.

## 6. Szacunek

Ok. 6–8 dni roboczych (PR 2 jest najcięższy: 3–5 dni). Wdrożenie na local demo to ok. 30–60 minut na każdy PR.
