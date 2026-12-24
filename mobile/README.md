# Aplikacja mobilna agenta (EPIC-36, v1: Android)

React Native + Expo (development build, bez Expo Go i bez `expo-dev-client`), TypeScript, expo-router.
Plan: `EPIC-36-PLAN.md` (§6, §19), zadania: `TASKS-MOBILE.md`. Własny `package.json` i lockfile (bez workspaces).

| Składnik                         | Wersja                                                   | Dlaczego                                                                                                                                                                                                               |
| -------------------------------- | -------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Expo / React Native / React      | 58.1.5 / 0.88.2 / 19.3.0                                 | decyzja właściciela 2026-12-24; SDK Twilio 1.9.0 ma zweryfikowany build z Expo 52–58 (README paczki); Expo 59 / RN 0.89 psuje build SDK Twilio na Androidzie                                                           |
| compileSdk / targetSdk / minSdk  | 37 / 36 / 24                                             | compileSdk domyślny dla RN 0.88; targetSdk 36 jak w spike'u (zmiany Androida 17 dotyczą dopiero 37); minSdk 24 wymaga SDK Twilio                                                                                       |
| `@twilio/voice-react-native-sdk` | jeszcze nie ma (MOB-010: 1.9.x, dokładna wersja, ADR-16) | do tego czasu `MockVoiceClient`. Spike W0 testował dzwonienie na Expo 57: po podpięciu SDK w MOB-010 powtórzyć na Expo 58 podzbiór testów MOB-026 (tło, zablokowany ekran, ubity proces, tryby dzwonka) na S24 i Redmi |

**Moduły natywne wyłączone z autolinkingu** (`package.json` → `expo.autolinking.exclude`): `react-native-reanimated`,
`react-native-worklets`, `react-native-gesture-handler`. Instalują się tylko jako peery `react-native-drawer-layout`
(zależność expo-router dla układu Drawer). Aplikacja używa natywnego `Stack` (react-native-screens), który ich nie
importuje. Kto doda Drawer, JS Stack albo animacje Reanimated, musi dodać je jawnie (`npx expo install …`) i usunąć z listy
`exclude`. Pilnuje tego ESLint (`no-restricted-imports` w `eslint.config.js`: te moduły, `expo-router/drawer`,
`expo-router/js-stack`, `JSStack`, `@react-navigation/stack|drawer`); regułę zdejmuje się razem z wyłączeniem.

**Czcionka:** na razie systemowy Roboto. TODO (MOB-006, decyzja właściciela 2026-12-24): Geist i Geist Mono z design
systemu (`expo-font`), wtedy też styl `value` dla danych o stałej szerokości.

## Układ

```
app.config.ts              konfiguracja Expo
config/app-variant.js      warianty dev / staging / prod (APP_VARIANT), adres API (CC_API_BASE_URL), walidacja
plugins/                   config pluginy Expo (bundle JS w APK debug)
scripts/build-apk.sh       prebuild + Gradle (JDK 17, limity zasobów)
src/app/                   ekrany i nawigacja (expo-router)
src/features/              logika ekranów (connection; dalej auth, status, calls…)
src/services/api/          klient HTTP, ProblemDetail, typowane błędy
src/services/voice/        interfejs VoiceClient + mock
src/shared/{config,i18n,models,ui}/
__tests__/                 Jest + React Native Testing Library
```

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

Na HyperOS instalacja przez USB wymaga w opcjach programisty „Instaluj przez USB” i „Debugowanie USB (ustawienia
zabezpieczeń)”. Praca nad JS bez przebudowy: `npm start` + `adb -s <serial> reverse tcp:8081 tcp:8081`.

**Podpis:** `scripts/build-apk.sh Release` podpisuje APK **kluczem debug** z szablonu Expo (`android/` jest
generowany). Taki APK nadaje się tylko do testów, nie do dystrybucji ani Google Play. Właściwy podpis z sekretów CI:
MOB-005 / MOB-020.

## Znane ryzyka zależności (`npm audit`, 2026-12-24, Expo 58)

24 zgłoszenia (20 umiarkowanych, 4 wysokie), wszystkie pośrednie i tylko w narzędziach buildu i testów, nie w kodzie
aplikacji: `glob` / `minimatch` (Jest, `@expo/fingerprint`) oraz `parse5` / `jsdom` (`jest-environment-jsdom` z
`jest-expo`). `npm audit fix --force` zmieniłby wersje Expo i Jest, więc nie jest stosowany; sprawdzić przy kolejnym SDK.

## Sekrety

Repozytorium jest publiczne. `google-services.json`, klucze (`*.p8`, `*.p12`, `*.jks`, `*.keystore`), `.env*`,
APK/AAB oraz katalogi `android/` i `ios/` (generowane przez `expo prebuild`) są w `.gitignore`. Od MOB-010 ścieżkę
do `google-services.json` poda zmienna środowiskowa; plik nie trafia do repozytorium.
