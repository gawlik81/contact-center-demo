# Aplikacja mobilna agenta (EPIC-36, v1: Android)

React Native + Expo (development build, bez Expo Go i bez `expo-dev-client`), TypeScript, expo-router.
Plan: `EPIC-36-PLAN.md` (§6, §19), zadania: `TASKS-MOBILE.md`. Własny `package.json` i lockfile (bez workspaces).

| Składnik                          | Wersja                                                   | Dlaczego                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| --------------------------------- | -------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Expo / React Native / React       | 58.1.5 / 0.88.2 / 19.3.0                                 | decyzja właściciela 2026-12-24; SDK Twilio 1.9.0 ma zweryfikowany build z Expo 52–58 (README paczki); Expo 59 / RN 0.89 psuje build SDK Twilio na Androidzie                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| compileSdk / targetSdk / minSdk   | 37 / 36 / 24                                             | compileSdk domyślny dla RN 0.88; targetSdk 36 jak w spike'u (zmiany Androida 17 dotyczą dopiero 37); minSdk 24 wymaga SDK Twilio                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |
| `@react-native-community/netinfo` | 12.0.1 (`npx expo install`, wersja dla Expo 58)          | MOB-007: powrót sieci = połączenie na żywo i odczyt statusu od razu; bez sieci aplikacja czeka spokojnie zamiast ponawiać. **Moduł natywny: zmiana wymaga nowego buildu APK** (sam bundle JS nie wystarczy). Używany tylko stan sieci z systemu (`isConnected`): bez sond osiągalności do zewnętrznego adresu (`reachabilityShouldRun: false`) i bez SSID Wi‑Fi. Manifest paczki dodaje `ACCESS_NETWORK_STATE` (zostaje) i `ACCESS_WIFI_STATE`. To drugie usuwa `blockedPermissions` w `app.config.ts`: aplikacja nie czyta szczegółów Wi‑Fi, a biblioteka sprawdza uprawnienie przed każdym użyciem |
| `@twilio/voice-react-native-sdk`  | jeszcze nie ma (MOB-010: 1.9.x, dokładna wersja, ADR-16) | do tego czasu `MockVoiceClient`. Spike W0 testował dzwonienie na Expo 57: po podpięciu SDK w MOB-010 powtórzyć na Expo 58 podzbiór testów MOB-026 (tło, zablokowany ekran, ubity proces, tryby dzwonka) na S24 i Redmi                                                                                                                                                                                                                                                                                                                                                                               |

**Wybór daty i godziny:** `@react-native-community/datetimepicker` 9.2.1 (`npx expo install`, wersja dla Expo 58),
MOB-009: termin oddzwonienia w natywnych oknach daty i godziny Androida (decyzja właściciela 2026-12-25), tylko API
imperatywne `DateTimePickerAndroid`. **Moduł natywny: zmiana wymaga nowego buildu APK.** Bez config pluginu (plugin
paczki ustawia tylko opcjonalne kolory motywu Androida) i bez zależności od Reanimated / Gesture Handler. W Jest moduł
zastępuje mock w `jest.setup.ts`.

**Moduły natywne wyłączone z autolinkingu** (`package.json` → `expo.autolinking.exclude`): `react-native-reanimated`,
`react-native-worklets`, `react-native-gesture-handler`. Instalują się tylko jako peery `react-native-drawer-layout`
(zależność expo-router dla układu Drawer). Aplikacja używa natywnego `Stack` (react-native-screens), który ich nie
importuje. Kto doda Drawer, JS Stack albo animacje Reanimated, musi dodać je jawnie (`npx expo install …`) i usunąć z listy
`exclude`. Pilnuje tego ESLint (`no-restricted-imports` w `eslint.config.js`: te moduły, `expo-router/drawer`,
`expo-router/js-stack`, `JSStack`, `@react-navigation/stack|drawer`); regułę zdejmuje się razem z wyłączeniem.

**Czcionka:** Geist i Geist Mono z design systemu (MOB-006, decyzja właściciela 2026-12-24), wbudowane w APK
config pluginem `expo-font` (rodziny Androida `Geist` i `GeistMono`, pliki z `@expo-google-fonts/*`). Styl `value`
(`src/shared/ui/theme.ts`) jest dla danych o stałej szerokości (liczniki, kody).

**Logo:** `src/shared/ui/Logo.tsx` rysuje znak i logotyp przez `react-native-svg`. Geometria jest kopią
`frontend/src/app/shared/components/logo/logo-geometry.ts` (`src/shared/ui/logo-geometry.ts`, nie przerysowywać).
Kolory pochodzą z tokenów motywu: paleta marki na ekranach logowania, paleta aplikacji wewnątrz.

## Układ

```
app.config.ts              konfiguracja Expo
config/app-variant.js      warianty dev / staging / prod (APP_VARIANT), adres API (CC_API_BASE_URL), walidacja
plugins/                   config pluginy Expo (bundle JS w APK debug, podpis release z CC_UPLOAD_*)
scripts/build-apk.sh       prebuild + Gradle (JDK 17, limity zasobów)
scripts/ci-emulator-smoke.sh  kontrola startu APK na emulatorze (CI)
src/app/                   ekrany i nawigacja (expo-router): logowanie, sesja, +not-found
src/app/(tabs)/            po zalogowaniu: dolne zakładki Status (index, `/`), Klienci (customers/, własny Stack), Konto (account)
src/features/              logika ekranów (account, auth, connection, customers, disposition, status)
src/services/api/          klient HTTP, ProblemDetail, typowane błędy
src/services/realtime/     STOMP na `/ws-native` (MOB-007): połączenie na żywo, ping obecności, kody błędów
src/services/voice/        interfejs VoiceClient + mock
src/shared/{config,i18n,models,time,ui}/
__tests__/                 Jest + React Native Testing Library
```

**Nawigacja po zalogowaniu (MOB-007, decyzja właściciela 2026-12-25):** dolne zakładki z `expo-router/js-tabs`
(JS, bez nowego modułu natywnego: korzysta tylko z `react-native-screens`, jak natywny `Stack`). Główny `Stack` w
`src/app/_layout.tsx` pilnuje stanów sesji (`Stack.Protected`); po zalogowaniu pokazuje grupę `(tabs)` bez własnego
nagłówka, a każda zakładka ma swój. Status to `(tabs)/index.tsx`, więc `/` (zimny start, „Wróć do ekranu głównego”)
otwiera Status. Zakładka Klienci ma własny `Stack` (`customers/_layout.tsx`), w którym MOB-008 doda kartę klienta
`customers/[id]`. Wygląd nagłówków daje wspólne `headerOptions()` (`src/shared/ui/navigation-options.ts`), ikony
zakładek `NavIcon` (`react-native-svg`). Pasek ma 80 dp (Material 3) i rośnie z etykietą do skali czcionki 1,5.
Wstecz na innej zakładce wraca do Statusu. Link do zakładki przy zimnym starcie nie jest zapamiętywany: strażnik
sesji zastępuje go ekranem sesji, a po zalogowaniu otwiera się Status.

Modele w `src/shared/models` są ręcznie kopiowane z web (`frontend/src/app/...`) i DTO backendu; każdy plik
wskazuje źródło. W ścieżkach API są tylko identyfikatory, nigdy dane osobowe (ścieżka trafia do komunikatów błędów).

## Warianty

| `APP_VARIANT`            | Pakiet                               | API                                                                                |
| ------------------------ | ------------------------------------ | ---------------------------------------------------------------------------------- |
| `development` (domyślny) | `com.kmncontactcenter.agent.dev`     | `http://localhost:8080` (telefon przez USB + `adb reverse`) albo `CC_API_BASE_URL` |
| `staging`                | `com.kmncontactcenter.agent.staging` | `CC_API_BASE_URL`, tylko `https`                                                   |
| `production`             | `com.kmncontactcenter.agent`         | `CC_API_BASE_URL`, tylko `https`                                                   |

Zwykły HTTP działa tylko w buildzie debug (manifest debug szablonu Expo) i tylko dla `localhost`, `127.0.0.1`, `10.0.2.2`.
Adres API to sam origin (bez ścieżki, zapytania i danych logowania) z nazwą hosta albo IPv4: literały IPv6 (`[::1]`)
są odrzucane, bo kontrola origin w kliencie HTTP (`originOf`) ich nie obsługuje.

## Polecenia

```bash
npm ci
npm run lint && npx tsc --noEmit && npm test && npx expo-doctor
npm run apk                  # APK debug wariantu development (arm64); CC_ANDROID_ARCHS=arm64-v8a,x86_64 dla emulatora
CC_GRADLE_TASKS=":app:assembleRelease :app:bundleRelease" bash scripts/build-apk.sh   # APK + AAB release
```

Wynik: `android/app/build/outputs/apk/debug/app-debug.apk` (ok. kilkadziesiąt MB, bundle JS w środku, działa bez Metro).

## Uruchomienie na telefonie z lokalnym demo

Aplikacja dev łączy się z `http://localhost:8080` telefonu; `adb reverse` przekazuje ten port na komputer. Backend
na porcie 8080 komputera: `tcp:8080 tcp:8080`; lokalne demo przez nginx na porcie 80: `tcp:8080 tcp:80`. Przy kilku
urządzeniach ADB zawsze `-s <serial telefonu>`:

```bash
adb devices -l
adb -s <serial> install -r android/app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> reverse tcp:8080 tcp:80      # lub tcp:8080 tcp:8080 (backend bez nginx)
adb -s <serial> shell am start -n com.kmncontactcenter.agent.dev/.MainActivity
```

**Pułapka: `Origin` WebSocket.** Przez `adb reverse` handshake STOMP (`/ws-native`) niesie `Origin: http://localhost:<port>`,
a `http://localhost:8080` nie jest na `WEBSOCKET_ALLOWED_ORIGINS` lokalnego demo (handshake kończy się 403, status
agenta się nie połączy). Działa zestaw: build z `CC_API_BASE_URL=http://localhost:3000` i
`adb -s <serial> reverse tcp:3000 tcp:80` (origin już dozwolony, handshake 101). Alternatywa: dopisać
`http://localhost:8080` do `WEBSOCKET_ALLOWED_ORIGINS` demo.

Na HyperOS instalacja przez USB wymaga w opcjach programisty „Instaluj przez USB” i „Debugowanie USB (ustawienia
zabezpieczeń)”. Praca nad JS bez przebudowy: `npm start` + `adb -s <serial> reverse tcp:8081 tcp:8081`.

**Podpis:** bez zmiennych `CC_UPLOAD_*` `scripts/build-apk.sh Release` podpisuje APK **kluczem debug** z szablonu
Expo (`android/` jest generowany). Taki APK nadaje się tylko do testów, nie do dystrybucji ani Google Play. Podpis
kluczem uploadu: `plugins/withReleaseSigning.js` czyta przy buildzie `CC_UPLOAD_STORE_FILE`,
`CC_UPLOAD_STORE_PASSWORD`, `CC_UPLOAD_KEY_ALIAS` i `CC_UPLOAD_KEY_PASSWORD` (w CI z GitHub Secrets, sekcja CI);
w `app/build.gradle` nie trafia żadna wartość. Gdy jest `CC_UPLOAD_STORE_FILE`, a brakuje pozostałych, build kończy
się błędem.

## CI (GitHub Actions)

`.github/workflows/ci.yml` (MOB-005). Joby mobilne startują tylko wtedy, gdy push lub PR zmienia `mobile/**`
(poza plikami `*.md`), backendowe goldeny zdarzeń WebSocket
(`backend/app/src/test/resources/golden/websocket/*.json`, czytane przez `__tests__/contract`) albo sam `ci.yml`. Decyduje job `changes`: `git diff` od pierwszego rodzica commitu merge PR
(baza, na którą PR jest scalany) albo od poprzedniego stanu gałęzi przy pushu; gdy bazy nie da się ustalić, startuje
wszystko. Joby Backend i Frontend działają jak wcześniej, bez filtra. Workflow ma uprawnienia tylko `contents: read`,
a przy PR nowszy przebieg anuluje starszy (pushe do `develop`/`main` zawsze kończą się do końca).

**Branch protection:** jako wymagany check ustawić **`Mobile (gate)`** (nie poszczególne joby mobilne). Gate przechodzi,
gdy joby mobilne zakończyły się sukcesem albo zostały pominięte (`mobile=false`), i nie przechodzi, gdy któryś
zakończył się błędem lub został anulowany. Ustawienie zmienia właściciel w GitHub (Settings → Branches).

| Job                             | Co robi                                                                                                                                                                                             |
| ------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Mobile (lint, types, tests)`   | `npm ci`, ESLint, `tsc --noEmit`, Prettier `--check`, Jest, `npx expo-doctor@1.21.9` (przypięty, podbijać razem z SDK; sieć), `npm audit` tylko jako raport (ostrzeżenie, nigdy błąd)               |
| `Mobile (Android debug APK)`    | `scripts/build-apk.sh Debug` z `CC_ANDROID_ARCHS=arm64-v8a,x86_64`, JDK 17 (Temurin), cache Gradle (zapis tylko z pushy do `develop`/`main`), kontrola ABI, artefakt `mobile-dev-debug-apk` (7 dni) |
| `Mobile (emulator start check)` | pobiera APK, emulator x86_64 (API 35, `google_apis`, KVM), `scripts/ci-emulator-smoke.sh`; artefakt `mobile-emulator-start-check` (logcat, zrzut ekranu, `window.xml`, 7 dni)                       |
| `Mobile (gate)`                 | zbiera wyniki powyższych (`if: always()`); jedyny check mobilny do branch protection                                                                                                                |

Kontrola startu (`scripts/ci-emulator-smoke.sh`): instalacja, `am start` aktywności
`com.kmncontactcenter.agent.dev/.MainActivity`, po 20 s (`CC_SMOKE_WAIT_SECONDS`) błąd, gdy proces nie żyje,
aktywność nie jest na pierwszym planie (jedna ponowna próba), w logcat jest awaria Java/natywna, ANR albo linia
`E ReactNativeJS` (błąd JS w buildzie debug nie zamyka aplikacji, tylko pokazuje czerwony ekran), w zrzucie UI nie ma
węzła aplikacji z tekstem albo jest nakładka błędu React Native. Zrzut `uiautomator dump` ma 3 próby; gdy wszystkie
zawiodą, job kończy się błędem. W CI nie ma backendu, więc aplikacja pokazuje „brak połączenia”: sprawdzamy tylko, że
startuje bez awarii.

Aplikacja nie ma dziś żadnego `console.error` (ESLint `no-console` je dopuszcza), więc każde takie wywołanie, także
ostrzeżenie Reacta, zatrzyma ten job. Znane i nieszkodliwe linie można przepuścić zmienną
`CC_SMOKE_JS_ERROR_ALLOW` (rozszerzone wyrażenie regularne `grep -E`, domyślnie puste; ustawiać w `env` kroku
emulatora w `ci.yml`, z komentarzem dlaczego). Awarii Java/natywnych i ANR ta lista nie obejmuje.

Dlaczego dwie architektury w jednym APK, a nie samo x86_64: artefakt działa i na emulatorze, i na telefonie (arm64),
kosztem dłuższej kompilacji natywnej (CMake dla obu ABI). Gdy czas buildu zacznie przeszkadzać, job emulatora może
dostać osobny build tylko x86_64.

**Artefakt APK debug:** wariant development (API `http://localhost:8080`), klucz debug, bez sekretów. Repozytorium
jest publiczne, więc artefakt może pobrać każdy zalogowany użytkownik GitHub: stąd krótka retencja. **Od MOB-010**
APK zawiera wartości z `google-services.json`; wtedy trzeba ponownie zdecydować o publikacji tego artefaktu.

**Build release:** osobny, ręczny workflow `.github/workflows/mobile-release.yml` (Actions → „Mobile release build” →
Run workflow: wariant `staging`/`production` i `https://` origin API). Buduje APK i AAB release, sprawdza podpis
(`apksigner`, `keytool`) i publikuje artefakt na 7 dni. Nie działa przy PR (drugi build trwałby tyle samo co pierwszy).
APK i AAB release są na razie **tylko arm64-v8a** (bez `CC_ANDROID_ARCHS`, domyślna wartość z `config/app-variant.js`).

| Sekret GitHub (repozytorium)       | Zawartość                               | Zmienna buildu             |
| ---------------------------------- | --------------------------------------- | -------------------------- |
| `ANDROID_UPLOAD_KEYSTORE_BASE64`   | keystore uploadu (`.jks`), `base64 -w0` | `CC_UPLOAD_STORE_FILE`     |
| `ANDROID_UPLOAD_KEYSTORE_PASSWORD` | hasło keystore                          | `CC_UPLOAD_STORE_PASSWORD` |
| `ANDROID_UPLOAD_KEY_ALIAS`         | alias klucza                            | `CC_UPLOAD_KEY_ALIAS`      |
| `ANDROID_UPLOAD_KEY_PASSWORD`      | hasło klucza                            | `CC_UPLOAD_KEY_PASSWORD`   |

Bez tych sekretów (stan 2026-12-24, decyzja właściciela) build release jest podpisany kluczem debug i oznaczony jako
**testowy**: nazwa artefaktu kończy się na `-TEST-debug-signed`, a podsumowanie joba ma ostrzeżenie. Taki build nie
trafia do Google Play ani do agentów. Klucz uploadu generuje właściciel przed pierwszym wydaniem (MOB-020); keystore
nigdy nie trafia do repozytorium (`.gitignore`: `*.jks`, `*.keystore`). Ustawione tylko niektóre z czterech sekretów
kończą workflow błędem; przy komplecie sekretów błędem kończy się też build podpisany kluczem debug.

`scripts/build-apk.sh` przekazuje `CC_UPLOAD_*` tylko do Gradle: `npm ci` i `expo prebuild` (config pluginy) ich nie
widzą. Przed MOB-020:

- ścieżkę z podpisem trzeba raz przejść na próbnym keystore (`keytool -genkeypair -v -keystore throwaway.jks
-alias upload -keyalg RSA -keysize 2048 -validity 1`, poza repozytorium, potem usunąć): lokalnie z `CC_UPLOAD_*`
  albo w workflow z próbnymi sekretami, które potem trzeba skasować; dziś ta gałąź `app/build.gradle` nie była jeszcze
  uruchomiona przez Gradle;
- w MOB-020 sekrety przechodzą z poziomu repozytorium do GitHub Environment (np. `android-release`) z wymaganymi
  recenzentami i ograniczeniem do gałęzi `main`, a job release dostaje `environment: android-release`.

## Sesja i logowanie (MOB-006)

- Kroki: e-mail → organizacja (gdy kilka) → hasło → wymuszona zmiana hasła i/lub kod TOTP, gdy serwer ich żąda.
  Aplikacja nie włącza MFA (to robi się w web). Tylko rola `AGENT`; inne role są od razu wylogowywane.
- Refresh token leży tylko w `expo-secure-store` (Android Keystore), access token tylko w pamięci. Logowanie
  niedokończone (MFA / zmiana hasła) nie jest zapisywane. Odświeżanie jest pojedyncze (single flight). Nowy
  refresh token jest zapisywany, zanim zostanie użyty nowy access token.
- Odmowa odświeżenia (tylko 401 i 403) kończy sesję: najpierw ekran logowania, potem w tle czyszczenie Keystore,
  pamięci i danych oraz wyrejestrowanie Voice (best effort). Nic nie jest już wysyłane. Każda inna odpowiedź
  (inne 4xx np. z proxy, 5xx, sieć, timeout, nieczytelne 200) sesję zachowuje (ekran „Brak połączenia z serwerem”).
- Znane ograniczenie: gdy odpowiedź na odświeżenie zginie, a serwer zdążył obrócić token, ponowienie dostaje 401 i
  sesja się kończy, choć rodzina tokenów (i wiązanie urządzenia) na serwerze żyje do wygaśnięcia. Backend nie ma
  jeszcze okna tolerancji rotacji; doda je BE-406 (przed MOB-010).
- Komunikat „aplikacja mobilna wyłączona w organizacji” aplikacja już obsługuje (403 `MOBILE_APP_DISABLED`), ale
  przy logowaniu i rejestracji urządzenia backend jeszcze tego kodu nie wysyła. Doda go BE-407 (oraz flagę
  `mobileAppEnabled` w `tenants-by-email`), a kryterium przechodzi do MOB-010. Wylogowanie bez sieci czyści tylko
  telefon (akceptowane w v1); ponawianie `/logout` później to MOB-010.
- Czas życia sesji: do MOB-010 (rejestracja urządzenia) obowiązuje webowe 7 dni. 30 dni bezczynności (BE-354)
  dotyczy dopiero sesji związanej z aktywnym urządzeniem.
- Wygaśnięcie access tokenu liczone jest od chwili odbioru + czas życia z tokenu (`exp - iat`), więc zły zegar
  telefonu nie psuje sesji.
- Wybrany język też jest w SecureStore (`cc.app.language`), czytany synchronicznie przy starcie.
- Hermes nie ma `Intl.PluralRules`, więc formy liczby mnogiej (pl/uk) daje polyfill `@formatjs/intl-pluralrules`
  (`src/shared/i18n/plural-rules.ts`).
- `console.*` jest zakazane (ESLint `no-console`), bo tokeny, hasła i kody nie mogą trafić do logcat.

## Status i połączenie na żywo (MOB-007)

- Status agenta czyta `GET /api/users/me` przy zalogowaniu, przy każdym (ponownym) połączeniu na żywo, po powrocie
  z tła i co 60 s na pierwszym planie. Zmiana idzie przez `PATCH /api/users/me/status` i pokazuje się dopiero po
  akceptacji serwera (bez stanu optymistycznego, jak w web). Agent wybiera ręcznie tylko Dostępny, Przerwa i Offline
  (decyzja właściciela 2026-12-25). Zajęty i Po kontakcie ustawia system (rozmowa, wynik kontaktu w MOB-009): ekran je
  pokazuje, a trzy wybory zostają aktywne, bo serwer przyjmuje je z każdego statusu. Odmowę serwera (4xx) ekran opisuje
  osobno od błędu sieci.
  Inaczej niż web aplikacja nigdy sama nie ustawia „Dostępny” przy starcie (przed MOB-010 telefon nie odbiera połączeń).
- Zdarzenia `AGENT_STATUS_CHANGED` (także z web lub od supervisora) są stosowane na żywo. Starsze od pokazanego
  (`statusSince`) są pomijane. `OFFLINE` z powodem `PRESENCE_TIMEOUT` pokazuje wyjaśnienie i przycisk „Ustaw status Dostępny”.
- Połączenie: `@stomp/stompjs` (ten sam co w web, czysty JS) na `ws(s)://<API>/ws-native` z pełnym access tokenem
  w `CONNECT` (nigdy z niedokończonym logowaniem). Subskrypcja tylko `/topic/user/{id}/events`. `SEND /app/ping`
  co 30 s, ponowienia z backoffem 1–30 s z jitterem. Bez sieci (NetInfo) nic nie jest ponawiane, a ekran pokazuje
  „Brak sieci”. Po powrocie sieci połączenie startuje od razu (backoff od nowa), a status jest czytany ponownie. W tle, po wylogowaniu i po końcu sesji gniazdo jest zamykane,
  a na pierwszym planie otwierane od nowa. Nowy access token (refresh przez REST) od razu podmienia połączenie.
  `WS_TOKEN_*` daje jeden refresh przez menedżera sesji. Odmowę odświeżenia obsługuje menedżer (wylogowanie MOB-006).
- Obecność działa jak w web tylko na pierwszym planie: po czasie łaski serwera (`grace-period-ms`, dziś 90 s) w tle
  serwer ustawia `OFFLINE` (`PRESENCE_TIMEOUT`), chyba że agent ma otwartą aplikację web. Tekst na ekranie celowo nie
  podaje liczby (wartość jest konfigurowalna po stronie serwera). Obecność telefonu bez WebSocketu
  (`last_seen_at`) dojdzie z BE-358/MOB-010.
- Origin połączenia RN wyprowadza z adresu API, więc ten adres musi być w `WEBSOCKET_ALLOWED_ORIGINS` backendu.
- Hermes może nie mieć `TextDecoder`, którego potrzebuje stompjs. Brakujące `TextEncoder`/`TextDecoder` instaluje
  `src/services/realtime/text-codec.ts` (tylko UTF-8 i nigdy w miejsce natywnych).

## Wynik kontaktu (MOB-009)

- Rozmowy czekające na wynik (ACW) to wpisy `GET /api/agent/me/active-contacts` w fazie `WRAP_UP` (kanał PHONE),
  jak w web. Lista jest czytana przy zalogowaniu i przywróceniu sesji (także po ubiciu aplikacji), przy każdym
  (ponownym) połączeniu na żywo, po powrocie z tła oraz chwilę po zdarzeniach `CALL_HANGUP` i `AGENT_STATUS_CHANGED`
  (`AFTER_CONTACT`) na istniejącym temacie `/topic/user/{id}/events` (bez nowych subskrypcji).
- Zakładka Status pokazuje każdą taką rozmowę jako pierwszy blok, a sama zakładka ma licznik. Formularz to ekran
  `/acw/[id]` nad zakładkami: dyspozycje kontaktu z `GET /api/contacts/{id}/available-dispositions` (zestaw kampanii,
  potem kolejki, potem systemowy; przy błędzie systemowe kody z komunikatem), notatka do 1000 znaków i opcjonalne
  oddzwonienie. Zapis: najpierw oddzwonienie (gdy włączone), potem `PATCH /api/contacts/{id}/disposition`.
  `POST /api/contacts/{id}/callback` nie jest idempotentny, więc przed każdym POST (także ponowieniem i po ubiciu
  aplikacji) aplikacja czyta `GET /api/contacts/{id}/related`: istniejące oddzwonienie z tej rozmowy (CALLBACK /
  CHILD, nieanulowane) jest uznawane za zaplanowane. Gdy ten odczyt się nie uda, nic nie jest wysyłane (decyzja
  właściciela 2026-12-26). Gdy pierwszy odczyt listy się nie uda, Status i ekran `/acw/[id]` pokazują błąd z
  „Spróbuj ponownie”.
- Oddzwonienie jak w web: numer z rozmowy (`^\+?[\d\s\-()]{7,20}$`), domyślnie za 10 min zaokrąglone w górę do 5 min,
  najwcześniej za 5 min, bez górnej granicy; czas lokalny telefonu wysyłany jako UTC (ISO).
- Wpisany formularz żyje w pamięci (`src/features/disposition/acw-store.ts`), więc wyjście z ekranu, błąd sieci,
  409 `CONTACT_ANONYMIZED` (notatkę trzeba usunąć), inny 409 czy refresh sesji go nie gubią. Rozmowa, która zniknęła
  (np. wynik zapisany w web), zostaje pokazana z wpisaną notatką do odczytu. Koniec sesji (`sessionCleanup`) czyści
  wszystko (R36-05); notatki, numery i nazwiska nie są logowane ani zapisywane na dysku.
- Po zapisie aplikacja ustawia status **Przerwa** (`POST_DISPOSITION_STATUS`, decyzja właściciela 2026-12-25), a nie
  Dostępny jak web, bo przed MOB-010 telefon nie odbiera połączeń, i tylko wtedy, gdy agent nadal ma status „Po
  kontakcie” (`STATUS_BEFORE_POST_DISPOSITION`, decyzja 2026-12-26; Offline, Zajęty i status wybrany ręcznie zostają).
  Zmiana statusu w toku jest najpierw doczekiwana. Formularz i ekran po zapisie mówią, co się stało, i prowadzą do
  Statusu. W MOB-010 zmienić stałą na `AVAILABLE`. Aplikacja nie ustawia sama „Po kontakcie” przy przywróceniu (web
  to robi).

## Znane ryzyka zależności (`npm audit`, 2026-12-24, Expo 58)

24 zgłoszenia (20 umiarkowanych, 4 wysokie), wszystkie pośrednie i tylko w narzędziach buildu i testów, nie w kodzie
aplikacji: `glob` / `minimatch` (Jest, `@expo/fingerprint`) oraz `parse5` / `jsdom` (`jest-environment-jsdom` z
`jest-expo`). `npm audit fix --force` zmieniłby wersje Expo i Jest, więc nie jest stosowany; sprawdzić przy kolejnym SDK.

## Sekrety

Repozytorium jest publiczne. `google-services.json`, klucze (`*.p8`, `*.p12`, `*.jks`, `*.keystore`), `.env*`,
APK/AAB oraz katalogi `android/` i `ios/` (generowane przez `expo prebuild`) są w `.gitignore`. Od MOB-010 ścieżkę
do `google-services.json` poda zmienna środowiskowa; plik nie trafia do repozytorium.
