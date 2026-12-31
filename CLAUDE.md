# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

---

## Język komunikacji

Odpowiadaj użytkownikowi **po polsku**. Kod, komentarze w kodzie i nazwy techniczne pozostają w języku angielskim.

---

## Delegowanie pracy i użycie skilli

> **BEZWZGLĘDNY WYMÓG** — nie wykonuj samodzielnie pracy, którą może wykonać agent lub skill.

- Używaj skilli (`/verify`, `/update-progress`, `/simplify`, `/frontend-design` itp.) zawsze gdy pasują do zadania.
- Deleguj do agentów gdy zadanie pasuje do ich opisu — nie wykonuj samodzielnie tego, co wyspecjalizowany agent zrobi lepiej.
- Agentów można uruchamiać **równolegle** gdy zadania są niezależne — zawsze preferuj równoległe uruchomienie.
- Po zakończeniu pracy przez agenta/skill — podsumuj wynik użytkownikowi po polsku.
- Agenci pracujący nad UI (`angular-frontend-expert`, `ui-premium-designer`) **zawsze** korzystają ze skilla `impeccable:impeccable` z poleceniem dopasowanym do zadania (`harden`, `polish`, `typeset`, `clarify`, `shape`, `layout`, `optimize`…). W prompcie dla agenta podawaj konkretne polecenie i ścieżkę; w raporcie agent wskazuje, co skill wykonał.

| Typ zmiany                                                             | Agent                                |
|------------------------------------------------------------------------|--------------------------------------|
| Angular (komponenty, serwisy, szablony)                                | `angular-frontend-expert`            |
| Spring Boot / Java                                                     | `backend-dev-expert`                 |
| Obie warstwy jednocześnie                                              | OBA agenty **równolegle**            |
| Code review po implementacji                                           | `senior-code-reviewer`               |
| Migracja / schemat DB                                                  | `db-schema-architect`                |
| Debugowanie, analiza błędów                                            | `debug-specialist`                   |
| Projektowanie architektury oprogramowania                              | `architecture-designer`              |
| Planowania produktów i tworzenia dokumentów wymagań projektowych (PRD) | `prd-planner`                        |
| Dekonstrukcja wymagań na zadania                                       | `product-requirements-deconstructor` |
| Projektowania UI premium                                               | `ui-premium-designer`                |
| Testy jednostkowe, integracyjne, E2E                                   | `test-suite-expert`                  |

---

## Konwencje Git

- Gałęzie: `feature/<opis>`, `fix/<opis>`, `chore/<opis>`
- Dokumentacja postępu: `PROGRESS.md`. Zadania: `TASKS-DATABASE.md`, `TASKS-BACKEND.md`, `TASKS-FRONTEND.md`.

---

## Komendy

### Infrastruktura

```bash
docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml up -d --remove-orphans   # start
docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml down     # stop (zachowaj dane)
docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml down -v  # stop + wyczyść dane
```

> **WAŻNE:** Zawsze używaj `--env-file .env.local-demo` oraz obu plików `-f`.
> Uruchomienie bez tych flag użyje pustych haseł / `guest:guest` i może odtworzyć
> kontenery z błędną konfiguracją, niszcząc dane wolumenów.

### Backend (uruchamiać z `backend/`)

Stos: Java 25, Spring Boot 4.0.x (Spring 7, Security 7, Hibernate 7, Jackson 3). Build wymaga pełnego JDK 25 z `javac`; sam JRE kończy się mylącym błędem „release version 25 not supported”.

```bash
# -am buduje też plugin-sdk; bez niego build pada, gdy tego modułu nie ma w ~/.m2
mvn package -pl app -am -DskipTests        # build
mvn test -pl app -am                       # wszystkie testy
mvn test -pl app -am -Dtest=JwtServiceTest -Dsurefire.failIfNoSpecifiedTests=false  # jeden test class
mvn verify -pl app -am                     # pełna weryfikacja (testy + pakowanie)
cd app && mvn spring-boot:run -Dspring-boot.run.profiles=dev  # uruchomienie lokalne
```

#### Kiedy pełny `mvn verify`

Pełny `mvn verify -pl app -am` trwa 17–28 min (~560 klas, jeden fork) — najdłuższa operacja w projekcie. CI powtarza go dla każdego PR i pusha na `develop`.

- **W trakcie pracy** (implementacja, każda runda poprawek po review): uruchamiaj celowane klasy `-Dtest=A,B,…` — testy zmienionego kodu plus strażnicy, których obszaru dotyka zmiana:
  - nowy bean / zależność / konfiguracja → `FullApplicationContextStartupTest`
  - nowa encja lub pakiet domenowy → `EntityScanCompletenessIntegrationTest`
  - nowe zadanie `@Scheduled` → `SchedulerLockCoverageTest`
  - wyjątki walidacji w serwisach/kontrolerach → `IllegalArgumentContractTest`
  - nowy publiczny endpoint → `PublicPathsSecurityConsistencyMvcTest`
- **Pełny verify: raz na gałąź**, po ostatniej rundzie poprawek, przed końcowym commitem i PR. Powtórz go tylko wtedy, gdy później zmienił się kod (rebase z konfliktami w kodzie, nowa poprawka); zmiana samych docs/PROGRESS go nie wymaga.
- **Jeden pełny build naraz** na maszynie (4 CPU) — równoległe buildy spowalniają się wzajemnie; kolejny czeka w kolejce. Maven zawsze na pierwszym planie.

### Frontend (uruchamiać z `frontend/`)

```bash
npm start        # dev server z proxy → localhost:8080
npm run build    # build produkcyjny
npm test         # Vitest
npm run lint     # ESLint
npm run lint:fix # ESLint auto-fix
npm run format   # Prettier (write)
npm run format:check  # Prettier (dry-run)
```

Lokalne usługi po `docker compose up -d`:
- PostgreSQL: `localhost:5432` db=`contact_center_dev` user=`postgres` pass=`postgres`
- Redis: `localhost:6379`
- RabbitMQ: `localhost:5672`, UI: `localhost:15672` (guest/guest)
- Backend: `localhost:8080`, Swagger: `http://localhost:8080/swagger-ui.html`

---

## Krytyczne reguły backendowe

### Multi-tenancy

- Każde repozytorium musi rozszerzać `TenantAwareRepository`.
- Przed każdym zapisem wywołaj `assertSameTenant(entity.getTenantId())`.
- Przy przekraczaniu granic wątków (`@Async`, `CompletableFuture`): `TenantContext.snapshot()` na wątku wywołującym, `TenantContext.restore(snapshot)` +
  `TenantContext.clear()` w `finally` na wątku roboczym.

### Kolejność filtrów (krytyczne)

`JwtAuthFilter` → `TenantFilter` → `UsernamePasswordAuthenticationFilter`

### Nowy publiczny endpoint — dwa miejsca

1. `SecurityConfig` – lista `requestMatchers` (permit, wzorce z `/**`)
2. `PublicPathsConfig.PUBLIC_PREFIXES` – jedno źródło prawdy dla `JwtAuthFilter` i `TenantFilter` (pominięcie weryfikacji JWT)

Zgodność obu list pilnuje `PublicPathsSecurityConsistencyMvcTest`. Zdecyduj też, czy `CrossTenantAspect.EXPECTED_PUBLIC_PREFIXES_WITHOUT_TENANT` ma objąć nowy prefiks.

### Flyway — zasady migracji

- **Nigdy nie edytuj pliku migracji, który już został zastosowany.** Zamiast tego zawsze twórz nowy plik `V0xx__fix_something.sql`.
- Automatyczne czyszczenie DB jest wyłączone (`clean-on-validation-error: false`, `clean-disabled: true`) — błąd walidacji zablokuje start aplikacji, co jest sygnałem, że naruszono powyższą zasadę.
- Poniższe ustawienia **nigdy nie mogą trafić na prod**: `clean-on-validation-error: true`, `clean-disabled: false`.

---

## Krytyczne reguły frontendowe

- Tylko standalone components — bez NgModules.
- Stan: `signal()` / `computed()` gdzie możliwe; `BehaviorSubject` tylko dla streaming/polling.
- Prefix selektora: `app-` (features), `cc-` (shared/shell).
- Prettier: `printWidth: 100`, `singleQuote: true`, `tabWidth: 2`.

---

## Anti-patterns — zakaz stosowania

### Przeciążone kolumny (overloaded columns)

**Zakaz:** Nie używaj istniejącej kolumny do przechowywania semantycznie innej wartości tylko dlatego, że typ się zgadza.

**Przykład błędu:** `scheduled_callback.customer_id` (FK → `customer`) użyty do przechowywania `campaign_contact.record_id` — dwie różne encje, jeden UUID, zero czytelności.

**Reguła:** Każde nowe powiązanie = nowa kolumna z opisową nazwą. Koszt migracji jest jednorazowy; koszt utrzymania przeciążonej kolumny jest wieczny.

---

## Architektura i wymagania

Szczegóły: `ARCHITECTURE.md`, `PRD.md`.
