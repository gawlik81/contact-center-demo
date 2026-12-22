# BE-387 – diagnoza: rola bazy bez superusera i bez `BYPASSRLS` (odczyt `app_user` bez kontekstu tenanta)

Status: diagnoza (bez zmian w kodzie produkcyjnym). Data: 2026-12-21. Gałąź: `fix/app-user-rls-auth`.

## 1. Werdykt

**Hipoteza potwierdzona reprodukcją, z trzema doprecyzowaniami:**

1. Logowanie użytkownika tenanta i każde żądanie z jego ważnym tokenem kończy się 401 pod rolą ograniczoną (potwierdzone, pełny kontekst Springa, Testcontainers).
2. Stan GUC `''` (połączenie z puli po lokalnej dla transakcji `set_config`) daje SQLState `22P02` **także dla wierszy SUPER_ADMIN**, nie tylko dla tenantów. SUPER_ADMIN działa wyłącznie na połączeniu ze świeżym GUC (`NULL`). Ticket sugeruje, że SUPER_ADMIN jest bezpieczny; nie jest (na poziomie SQL zweryfikowane, na poziomie HTTP wywnioskowane).
3. **STOMP CONNECT nie jest dotknięty** (nie czyta `app_user`, tylko `JwtParser`), więc kryterium akceptacji o STOMP jest spełnione już dziś. Z kolei zakres problemu jest szerszy niż „uwierzytelnianie": **żaden** odczyt ani zapis `app_user` poza SUPER_ADMIN nie działa pod rolą ograniczoną, także w już uwierzytelnionym żądaniu (`UserServiceImpl` ma `TenantContext`, ale nigdy nie ustawia GUC).

Dodatkowo: `DEPLOYMENT.md` §18.1 (`CREATE USER cc_app ...`) tworzy dokładnie taką rolę (domyślnie `NOSUPERUSER NOBYPASSRLS`), więc dokumentowana instalacja produkcyjna jest konfiguracją niedziałającą.

## 2. Reprodukcja

Test: `backend/app/src/test/java/com/contactcenter/security/AppUserRlsRestrictedRoleReproIT.java` (opisany w komentarzu jako reprodukcja; tylko zapisuje wyniki, niczego nie asertuje; wyniki w `backend/app/target/be387-repro.txt`).

Uruchomienie (z `backend/`, JDK 25):
`mvn test -pl app -Dtest=AppUserRlsRestrictedRoleReproIT -Dsurefire.failIfNoSpecifiedTests=false`
(nazwa `*IT` nie jest w domyślnym `includes` surefire; jawne `-Dtest` ją uruchamia; failsafe nie jest skonfigurowany w POM. Pełny kontekst startuje ok. 3 minuty.)

Układ: pełny `@SpringBootTest` (profil `prod`, Postgres 16 + Redis + RabbitMQ + ClickHouse z Testcontainers). Flyway jako właściciel `cc_test`. DataSource aplikacji jako `cc_be387` (`LOGIN NOSUPERUSER NOBYPASSRLS`, członek roli `app_user` z V012, nie jest właścicielem tabel), `hikari.maximum-pool-size=1`. Nie dotykano kontenerów demo; `ALTER ROLE ... BYPASSRLS` wykonano wyłącznie w jednorazowej bazie Testcontainers, żeby zdobyć prawdziwe tokeny tenanta.

### Wyniki (dokładnie)

| Scenariusz (pula = 1) | Wynik |
|---|---|
| rola | `rolsuper=false, rolbypassrls=false` |
| login AGENT (tenant), GUC `NULL` | **401**, `BadCredentialsException` (UsernameNotFound ukryty) |
| login AGENT #2 (to samo połączenie) | **401** |
| login ADMIN tenanta | **401** |
| login SUPER_ADMIN | 200 |
| SUPER_ADMIN: `GET /api/tenants` (x2), refresh, STOMP CONNECT | 200, 200, 200, CONNECTED |
| login tenanta z tokenami zdobytymi przy tymczasowym BYPASSRLS | 200 (tylko do pozyskania tokenów) |
| ważny token tenanta, `GET /api/agent/me/active-contacts`, GUC `NULL` | **401** (`UsernameNotFoundException` w `JwtAuthFilter` → entry point) |
| ważny refresh token tenanta, GUC `NULL` | **401** (`USER_NOT_FOUND`) |
| STOMP CONNECT ważnym tokenem tenanta, GUC `NULL` | **CONNECTED** (brak odczytu `app_user`) |
| SQL: wiersz tenanta, GUC `NULL` | 0 wierszy; wiersze `tenant_id IS NULL` widoczne |
| po `set_tenant_context` (commit) GUC odczytywany jako | `''` |
| SQL: wiersz tenanta, GUC `''` | **SQLState `22P02`**, `invalid input syntax for type uuid: ""` |
| SQL: wiersze SUPER_ADMIN (`tenant_id IS NULL`), GUC `''` | **SQLState `22P02`** (OR nie chroni; polityka jest liczona także dla wierszy tenantów) |
| ważny token tenanta, GUC `''` | **401** (`JwtAuthFilter`: „Nieoczekiwany błąd ... JDBC exception ... invalid input syntax for type uuid" połknięty) |
| ważny refresh token, GUC `''` | **409** (wyjątek JDBC mapowany na konflikt, mylący kod) |
| izolacja: kontekst tenanta B, użytkownik A | 0 wierszy |
| izolacja: kontekst tenanta A, użytkownik A | 1 wiersz |

Wniosek: mechanizm z ticketu (NULL → ukryty wiersz, `''` → 22P02) jest dokładnie ten; izolacja V123 działa poprawnie i musi pozostać (ostatnie dwa wiersze to baza porównawcza dla testu po poprawce).

Obserwacja uboczna: istniejące `MfaEnforcementE2ETest` ma komentarz, że łączy się jako właściciel właśnie z tego powodu; to samo robią inne testy E2E z logowaniem. `MfaSecretEncryptionBackfill` (BE-375) jest jedynym miejscem, które już poprawnie działa pod rolą ograniczoną (GUC per tenant, NIL UUID dla SUPER_ADMIN, eksmisja połączenia z puli).

Nie sprawdzone: wariant, w którym rola jest też **właścicielem** tabel (Flyway uruchomiony jako `cc_app`, jak w §18.1). `FORCE ROW LEVEL SECURITY` obejmuje właściciela, więc dla `app_user` wynik byłby taki sam; tabele bez FORCE byłyby natomiast omijane przez właściciela (inna charakterystyka). Do sprawdzenia przy poprawce (EPIC-31).

## 3. Inwentarz dostępu do `app_user` bez GUC

Legenda: GUC = `app.current_tenant_id` ustawiony w transakcji tego zapytania. „Weryf." = potwierdzone testem; „Wywn." = wnioskowane z kodu (żadne z tych zapytań nie ustawia GUC, a polityki są identyczne).

Wspólna zasada: pod rolą ograniczoną każde zapytanie o wiersze tenanta bez GUC daje 0 wierszy (`NULL`) albo `22P02` (`''`); INSERT/UPDATE/DELETE wiersza tenanta daje naruszenie `WITH CHECK`/0 zmienionych wierszy (`NULL`) albo `22P02`. Wiersze SUPER_ADMIN działają tylko przy `NULL`.

### 3.1 Ścieżki uwierzytelniania

| Ścieżka | Klasa / metoda | GUC? | Pod rolą ograniczoną |
|---|---|---|---|
| Każde żądanie z tokenem | `JwtAuthFilter` → `UserDetailsServiceImpl.loadUserByUsername` → `UserServiceImpl.findAuthenticatableUser` / `findAuthenticatableGlobalUser` → `AppUserRepository.findByTenantIdAndEmailAndActiveTrue` / `findByEmailAndTenantIdIsNullAndActiveTrue` | nie (filtr działa przed `TenantFilter`; `tenantId` jest znany z tokenu) | **Weryf.:** 401 (NULL), 401 + 22P02 w logu (`''`); SUPER_ADMIN OK tylko przy NULL |
| Login | `AuthServiceImpl.login`: `AuthenticationManager` → ten sam `UserDetailsServiceImpl`; potem `appUserRepository.findById`, `updateLastLoginAt` / `updateLastLoginAtGlobal` | nie (`tenantId` znany z żądania) | **Weryf.:** 401 dla tenanta; SUPER_ADMIN OK przy NULL |
| Refresh | `AuthServiceImpl.refresh`: `refreshTokenRepository.findByToken` (bez RLS), `appUserRepository.findById` | nie (`tenantId` dostępny w `refresh_token.tenant_id`) | **Weryf.:** 401 (NULL), 409 (`''`) |
| STOMP CONNECT | `WebSocketAuthInterceptor` (tylko `JwtParser`) | nie dotyczy | **Weryf.:** CONNECTED, brak dostępu do `app_user` |
| MFA setup / verify, change-password, force reset, reset MFA | `AuthServiceImpl.setupMfa`, `verifyMfaWithResult` (`lockByIdForUpdate`, `findById`, `enableMfa`), `changePassword`, `forcePasswordReset`, `resetMfa` | nie | Wywn.: `Optional.empty` → błąd domeny (NULL) / 22P02 (`''`); `UPDATE` 0 wierszy |
| Rejestracja przy starcie (SUPER_ADMIN) | `SuperAdminBootstrapRunner` → `existsByRole`, `createSuperAdminBootstrap` (`tenant_id IS NULL`) | nie | **Weryf.:** start przeszedł (NULL na świeżej puli); przy `''` Wywn. 22P02 |
| Endpoint publiczny email-first | `PublicController` → `findActiveTenantsByUserEmail`, `existsActiveSuperAdminByEmail` (cross-tenant, `tenantId` nieznany z definicji) | nie | Wywn.: pusta lista (NULL) → użytkownicy nie widzą swoich organizacji |
| Backfill szyfrowania MFA | `MfaSecretEncryptionBackfill` | **tak** (per tenant, NIL UUID dla SUPER_ADMIN) | wzorcowo poprawne |
| Reset hasła mailem, zaproszenia, SSO/social login | brak w kodzie (`grep`) | – | nie dotyczy |

### 3.2 Odczyty/zapisy w już uwierzytelnionym żądaniu (TenantContext jest, GUC nie)

`UserServiceImpl`: `createUser`, `listUsers`, `getUser`, `updateUser`, `deleteUser` (`softDeleteUser`), `listSkills`, `updateStatus`, `setAgentAvailableAfterConsultCancelled`, `markOfflineOnPresenceTimeout`, `findAgentByIdAndTenantId`, `findLastLoginAt`, `countAgentsByTenantId`, `findAgentsByIdsAndTenantId`, `findAgentsByTenantIdWithFilters`, `findTransferCandidates`, `countActiveContactsByAgentIds`, `deactivateAllUsersByTenantId`, `findUsersByIds`/`findUserById` (`DialerController`), `UserPreferencesServiceImpl`, `AdminUserServiceImpl` (część tenantowa), `TenantRepository.countActiveAgentsByTenantId`. Wszystko Wywn.: 0 wierszy / błąd; `save()` → naruszenie polityki INSERT/UPDATE.

Zapytania z JOIN do `app_user` w repozytoriach tenant-aware (`ContactRepository` raport agentów `:2674`, `TransferQueueStatsRepository` `:163/169`): `TenantAwareRepository` ustawia GUC, więc działają (Wywn.).

### 3.3 Zadania bez tenanta (cross-tenant z założenia)

| Gdzie | Zapytanie | Uwagi |
|---|---|---|
| `RoutingServiceImpl:619`, `ProgressiveDialerServiceImpl:214` | `findAllByStatusAndRoleAndDeletedFalse` | polling AVAILABLE agentów, 0 wierszy pod rolą |
| `AgentPresenceSweeper:146` | `findAgentsByStatusIn` | j.w. |
| `EtlSyncServiceImpl:245` | `SELECT ... FROM app_user WHERE role='AGENT'` (JdbcTemplate) | snapshot wymiaru agentów; log ostrzega już o niższej roli, ale nie o RLS |
| `AdminUserServiceImpl`, `AdminMetricsServiceImpl` | `findAllByDeletedFalse`, `countNewUsersByWeekSince` | SUPER_ADMIN, widok globalny |
| `DialerCallbackHandlerImpl:635` | CTE `UPDATE app_user ... FOR UPDATE` | zapis bez GUC |
| `ProgressiveDialerServiceImpl:67` | `EXISTS (SELECT ... FROM app_user ...)` | część w ścieżce z `set_tenant_context` (`:915`), Wywn. OK |

## 4. Inne tabele FORCE RLS czytane przed `TenantFilter`

- `tenant` (czytana przez `TenantStatusGate`) i `refresh_token`: **bez RLS** (`RlsValidationService` wyłącza je świadomie, `tenant` jest klasą GLOBAL); logowanie/odświeżanie nie ma więc drugiego punktu awarii. `plugin`, `plugin_version`: katalogi globalne.
- Tokeny/blacklista: Redis, bez DB.
- Brak tabel MFA/sesji/zaproszeń poza `app_user` i `refresh_token`.
- **`audit_log`** (FORCE RLS, V122, ta sama konstrukcja `tenant_id IS NULL OR tenant_id = GUC::uuid`): `AuditLogRepository` jest `JpaRepository` bez GUC, a zdarzenia zapisuje konsument RabbitMQ (`TenantAwareConsumer` ustawia tylko `TenantContext`, nie GUC). Ta sama klasa błędu, tylko poza ścieżką uwierzytelniania (Wywn., nie zreprodukowane). Do ticketu EPIC-31.
- `PluginInvocationLogRepository` i inne repozytoria nie-`TenantAware`: poza zakresem tej diagnozy, do przejrzenia razem z EPIC-31.

## 5. Ocena kierunków rozwiązania

| Kierunek | Co pokrywa | Wpływ na izolację | Wysiłek | Migracja |
|---|---|---|---|---|
| **A. GUC ze zweryfikowanego `tenantId` w tej samej transakcji** (np. `UserServiceImpl.findAuthenticatable*` i login ustawiają kontekst; refresh bierze `tenantId` z `refresh_token`) | filtr JWT, login, refresh, MFA/zmiana hasła (jeśli ustawiane też tam); SUPER_ADMIN przez NIL UUID | brak osłabienia (RLS nadal egzekwuje; kontekst z tokenu/żądania, które jest już zweryfikowane) | M (ustawiacz + wywołania + test) | nie |
| **A+. Ogólny mechanizm: GUC przy starcie każdej transakcji** (`JpaTransactionManager.doBegin`/synchronizacja, wartość z `TenantContext`, NIL UUID gdy brak) | A plus wszystkie ścieżki w 3.2 i `audit_log` w żądaniu; nie obejmuje 3.3 | j.w., a przy okazji eliminuje klasę „zapomniano ustawić" | M–L (dotyka każdej transakcji, ryzyko wydajności i regresji, trzeba przetestować `REQUIRES_NEW`, asynchroniczne wątki) | nie |
| **B. Funkcje `SECURITY DEFINER`** do odczytów uwierzytelniających | login/JWT/refresh bez zmian po stronie kontekstu; można objąć też lookup email-first i `existsByRole` | **uwaga:** właściciel funkcji pod `FORCE RLS` też podlega RLS, więc musi mieć `BYPASSRLS` albo funkcja sama ustawia GUC z parametru. Na zarządzanym PostgreSQL (EPIC-31) rola z `BYPASSRLS` może być niedostępna, a funkcja z bypassem to wąska furtka zwracająca `password_hash` | M | tak (nowe funkcje + `GRANT EXECUTE`) |
| **C. Migracja polityk z `NULLIF(current_setting(..., TRUE), '')::uuid`** | usuwa `22P02` (w tym dla SUPER_ADMIN na „zatrutym" połączeniu); sama nie przywraca widoczności wierszy tenantów | brak osłabienia | S (V1xx: DROP+CREATE 4 polityk `app_user`, najlepiej też `audit_log`; V123 nietknięta) | tak |
| **D. Osobna rola/DataSource dla uwierzytelniania** (rola `cc_auth` + polityka `FOR SELECT TO cc_auth USING (true)`, bez `BYPASSRLS`) | całe uwierzytelnianie niezależnie od GUC, w tym lookup email-first | polityka ograniczona do jednej roli, ale rola ma odczyt wszystkich użytkowników wszystkich tenantów; wymaga ścisłych `GRANT` kolumn | L (drugi pool, drugi `EntityManager`/transaction manager albo ręczny JDBC; transakcje obejmujące `app_user` i `refresh_token`; zarządzanie drugim sekretem) | tak |

Uwaga do B/D: żaden z nich sam nie naprawia ścieżek z 3.2; one i tak wymagają A+ (albo osobnego ticketu).

## 6. Rekomendacja

Warstwowo, od najtańszego:

1. **Natychmiast (XS, dokumentacja):** w `DEPLOYMENT.md` §18.1 napisać wprost, że rola aplikacyjna **musi mieć `BYPASSRLS` (lub być superuserem), dopóki BE-387 i EPIC-31 nie zostaną dokończone**; obecny przykład `CREATE USER cc_app` jest konfiguracją niedziałającą. To spełnia kryterium akceptacji „§18.1 opisuje, czy rola jest obsługiwana".
2. **BE-387 (M):** C + A dla ścieżek uwierzytelniania:
   - migracja `V1xx` z `NULLIF(...,'')` w czterech politykach `app_user` (usuwa `22P02`, także dla SUPER_ADMIN);
   - mały komponent (np. `TenantGuc.apply(tenantId)` wołający `set_config(..., TRUE)`; NIL UUID dla SUPER_ADMIN, wzorzec z `MfaSecretEncryptionBackfill`), wywoływany w `UserServiceImpl.findAuthenticatable*`, `AuthServiceImpl.login/refresh/MFA/change-password` w tej samej transakcji co odczyt;
   - test z `AppUserRlsRestrictedRoleReproIT` przerobiony na asercje (login, REST, refresh, STOMP, tenant i SUPER_ADMIN, pula 1, w tym stan `''`), plus asercja izolacji (tenant A niewidoczny w kontekście B).
3. **Osobne tickety EPIC-31:** A+ (GUC w każdej transakcji) dla 3.2 i `audit_log`; strategia dla zadań cross-tenant 3.3 i publicznego lookupu email-first (pętla po tenantach z tabeli `tenant`, która nie ma RLS, albo wąska funkcja `SECURITY DEFINER` przy dostępnej roli z `BYPASSRLS`); wariant „rola jest właścicielem tabel".

Odradzane: policy z flagą GUC typu „auth lookup" (dowolny kod ustawiłby ją sam, osłabia obronę w głąb), oraz D jako pierwszy krok (największy koszt, nie rozwiązuje 3.2).

**Szacunek BE-387 (pkt 2): M, ok. 2-3 dni z testami i review. Migracja: tak (jedna, zmiana polityk z V123 nowym plikiem, wymaga wpisu w `CR-DATABASE.md`).** Kryterium „ścieżki poza zakresem przypisane do ticketów EPIC-31" realizuje pkt 3; kryterium STOMP jest spełnione bez zmian w kodzie.

---

## 7. Notatka wykonania (2026-12-21, zakres zawężony przez właściciela: dokumenty + uwierzytelnianie)

### Co zrobiono

1. **`DEPLOYMENT.md` §18.1:** przykład `CREATE USER cc_app` ma teraz `BYPASSRLS` i komentarz; dodany blok „Wymaganie (BE-387)": do czasu następstw BE-387 i EPIC-31 rola aplikacyjna musi być superuserem albo mieć `BYPASSRLS`, z uzasadnieniem (CRUD użytkowników, `audit_log`, zadania ponad tenantami, wyszukiwanie email-first). Sformułowane jako wymaganie, nie jako decyzja o roli produkcyjnej (ta nie zapadła; zarządzany PostgreSQL może nie dawać `BYPASSRLS`).
2. **Migracja `V167__rls_policies_nullif_empty_tenant_guc.sql`:** `DROP POLICY IF EXISTS` + `CREATE POLICY` dla czterech polityk `app_user` (V012/V123) **oraz czterech polityk `audit_log`** (V012 select, V122 insert/update/delete; ta sama zmiana jednej linii, żadna późniejsza migracja ich nie zmieniała) z `NULLIF(current_setting('app.current_tenant_id', TRUE), '')::uuid`. Semantyka poza tym identyczna; V012/V122/V123 nietknięte; blok weryfikacyjny sprawdza 8 polityk i FORCE RLS. Skutek: stan `''` zostawiany na połączeniu z puli przez zatwierdzoną transakcję nie rzuca już `22P02` (wiersze SUPER_ADMIN widoczne, wiersze tenantów ukryte).
3. **`TenantGuc`** (`infrastructure/persistence/TenantGuc.java`): `apply(UUID tenantId)` woła istniejącą funkcję `set_tenant_context(uuid)` (V023, `set_config(..., is_local => true)`) przez `EntityManager` w transakcji bieżącego żądania; `null` = SUPER_ADMIN = NIL UUID (wzorzec `MfaSecretEncryptionBackfill`). Wymaga aktywnej transakcji (`IllegalStateException` zamiast cichego „0 wierszy"). Wartość jest lokalna dla transakcji, więc nie wycieka na kolejne żądania na tym samym połączeniu. To nie obejście: wybiera dokładnie wiersze jednego tenanta; w polityce nie dodano żadnej flagi.
4. **Ścieżki, które teraz ustawiają kontekst:**

| Ścieżka | Gdzie | Źródło tenanta |
|---|---|---|
| `JwtAuthFilter` → ładowanie użytkownika | `UserDetailsServiceImpl.loadUserByUsername` (`@Transactional(readOnly)`, własna transakcja) | tenant ze zweryfikowanego tokenu; `GLOBAL:` = NIL |
| Login | ten sam `UserDetailsServiceImpl` w transakcji `login`, potem `findById`/`updateLastLoginAt` w tej samej transakcji | tenant z żądania |
| Refresh | `AuthServiceImpl.refresh` przed `findById` | `refresh_token.tenant_id` |
| MFA setup / verify | `setupMfa`, `verifyMfaWithResult` | `TenantContext` (ustawiony przez `TenantFilter`); brak = NIL (fail-closed) |
| Zmiana hasła | `changePassword` | `tenantId` z principala |
| Wymuszenie resetu hasła, reset MFA | `forcePasswordReset`, `resetMfa` | `callerTenantId` (ADMIN w swoim tenancie) |
| `SuperAdminBootstrapRunner` | bez zmian w kodzie: wiersze `tenant_id IS NULL` są widoczne bez kontekstu dzięki V167 (usuwa `22P02` na zatrutym połączeniu) | n/d |
| STOMP CONNECT | bez zmian (nie czyta `app_user`) | n/d |

### Obserwacja uboczna: `invalid input syntax for type uuid: ""` w `AuditLogConsumer` w zwykłych testach

Nie jest to ta sama polityka: superuser omija RLS (także FORCE), więc polityka nie jest tam w ogóle wyliczana. `insertAuditLog` rzutuje jawnie `CAST(:entityId AS uuid)` itd. z `String`, a `AuditLogConsumer` przekazuje `uuid.toString()` lub `null`, więc `""` może pochodzić tylko z testu/producenta zdarzenia, który wstawia pusty napis w `tenantId`/`userId`/`entityId`, albo z testu pod rolą ograniczoną (gdzie V167 to już naprawia). Nie zreprodukowane w tej turze; do osobnego sprawdzenia (zob. follow-up F9). V167 tego nie zmienia i niczego tam nie poprawiono.

### Poza zakresem (propozycje ticketów następczych, EPIC-31)

- **F1** CRUD użytkowników pod RLS: `UserServiceImpl` (create/list/get/update/delete, status, skills, agent queries z 3.2), `AdminUserServiceImpl` (część tenantowa), `UserPreferencesServiceImpl`; ogólny mechanizm „GUC przy starcie każdej transakcji z `TenantContext`" (opcja A+).
- **F2** Zapis `audit_log` pod RLS: `AuditLogRepository`/`AuditLogConsumer` ustawiają GUC (tenant ze zdarzenia, NIL dla globalnych); odczyt endpointu audytu.
- **F3** Zadania ponad tenantami: dialer/routing polling (`ProgressiveDialerServiceImpl`, `RoutingServiceImpl`), `AgentPresenceSweeper`, `DialerCallbackHandlerImpl` (CTE `UPDATE app_user`): pętla po tenantach z tabeli `tenant` (bez RLS) z GUC na iterację.
- **F4** ETL (`EtlSyncServiceImpl`, snapshot wymiaru agentów przez JdbcTemplate) i metryki administratora (`AdminMetricsServiceImpl`, `findAllByDeletedFalse`, `countNewUsersByWeekSince`): pętla per tenant.
- **F5** Wyszukiwanie email-first (`findActiveTenantsByUserEmail`, `existsActiveSuperAdminByEmail`, `PublicController`): tenant nieznany z definicji; pętla po tenantach albo wąska funkcja `SECURITY DEFINER` (wymaga roli z `BYPASSRLS` jako właściciela).
- **F6** SUPER_ADMIN działający na użytkownikach tenantów (`forcePasswordReset`, `resetMfa`, `logout` -> `updateStatus`): tenant celu nieznany przed odczytem; wymaga rozwiązania tenanta celu (np. z żądania) przed ustawieniem GUC.
- **F7** Wariant „rola jest też właścicielem tabel" (Flyway jako `cc_app`) oraz decyzja o roli produkcyjnej i przełączenie local-demo/compose.
- **F8** RLS pozostałych tabel z odczytem przed `TenantFilter` / repozytoria nie-`TenantAware` (`PluginInvocationLogRepository` i inne): przegląd.
- **F9** Źródło `invalid input syntax for type uuid: ""` w logu `AuditLogConsumer` w testach na superuserze (jawny `CAST` z pustego `String`): ustalić producenta pustego napisu i znormalizować do `null`.
- **F10** Pozostałe tabele z RLS (V012 i dalsze: `customer`, `contact`, `campaign`, `queue`, ...) mają nadal `current_setting(...)::uuid` bez `NULLIF`: pod rolą ograniczoną na zatrutym połączeniu z puli (`''`) zapytanie kończy się `22P02`. Potrzebna generyczna migracja (EPIC-31).

### Test

`AppUserRlsRestrictedRoleIntegrationTest` (zamiast `AppUserRlsRestrictedRoleReproIT`): rola `NOSUPERUSER NOBYPASSRLS`, pula 1; login, żądanie z tokenem (dwukrotnie), refresh, żądanie z nowym tokenem i STOMP CONNECT dla AGENT, ADMIN i SUPER_ADMIN, także na „zatrutym" połączeniu (`''`); izolacja (tenant A niewidoczny w kontekście B i w kontekście NIL, widoczny w A; SUPER_ADMIN i `audit_log` czytelne przy `''`). Nazwa kończy się na `Test`, więc `mvn test`/`verify` ją uruchamia. Czas: ok. 80 s (pomiar recenzenta; start pełnego kontekstu z kontenerami dominuje, asercje są tanie; przy zimnych obrazach Dockera dłużej, u mnie ok. 160 s). Dodatkowo: change-password i MFA setup na zatrutym połączeniu.
