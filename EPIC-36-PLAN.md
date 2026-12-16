# EPIC-36: Mobilna aplikacja agenta (Android i iOS) — Plan realizacji

**Branch:** `feature/agent-mobile-app` (propozycja)
**Data planu:** 2026-12-12
**Status epica:** zaplanowany, tickety rozpisane (`TASKS-MOBILE.md` i `TASKS-*.md`), nierozpoczęty  
**Start realizacji:** po zakończeniu EPIC-35 (decyzja właściciela 2026-12-12; dotyczy też ticketów MFA).

---

## 1. Podsumowanie

**Cel:** agent obsługuje telefon z aplikacji na Androidzie i iOS: logowanie, status, odbieranie rozmów (także w tle i na zablokowanym ekranie), wyszukanie klienta i połączenie, akcje wychodzące, dyspozycja.

**Decyzje właściciela (wiążące):** React Native; audio jako VoIP w aplikacji (Twilio Voice); połączenia przychodzące dzwonią od pierwszego wydania także w tle i przy zablokowanym ekranie (push + CallKit / powiadomienie połączenia na Androidzie, APNs + FCM); akcje wychodzące = rekord z kampanii (preview/progressive: dzwoń/pomiń), zaplanowany callback, SMS, e-mail.

**Najważniejszy wniosek z analizy:** to nie jest „tylko nowy frontend”. Obecny backend zakłada agenta z otwartą kartą przeglądarki i żywym WebSocketem. Bez zmian w backendzie telefon w tle nie zadzwoni (§3).

### 1.1 Zakres MVP

- Logowanie e-mail + hasło, wybór organizacji, MFA (TOTP), wymuszona zmiana hasła, bezpieczne przechowywanie sesji. Tylko rola `AGENT`.
- Status agenta: `AVAILABLE`, `BREAK`, `BUSY`, `AFTER_CONTACT`; wylogowanie = `OFFLINE`.
- Połączenia przychodzące (kolejka, transfer do agenta mobilnego): dzwonienie w tle / zablokowany ekran, odbierz, odrzuć, rozłącz, wycisz, hold, głośnik / Bluetooth.
- Wyszukiwanie klienta, karta klienta z historią kontaktów, połączenie wychodzące.
- Rekordy kampanii: dzwoń / pomiń (MANUAL i PROGRESSIVE).
- Callbacki: lista własnych, zadzwoń, przełóż, anuluj, utwórz; lokalne przypomnienie na telefonie.
- SMS i e-mail wychodzący do klienta.
- Dyspozycja po rozmowie (z notatką i opcjonalnym callbackiem), odtworzenie zaległej dyspozycji po restarcie aplikacji.
- Języki jak w web (`pl`, `en`, `de`, `uk`).

### 1.2 Poza zakresem MVP

Role SUPERVISOR/ADMIN; obsługa przychodzących e-maili, czatów i social; transfer/konsultacja inicjowane z telefonu; odsłuch nagrań i transkrypcji; SMS przychodzący i szablony SMS; załączniki e-mail; panele pluginów (iframe) i akcje ręczne; kalendarz przerw (tylko odczyt statusu); tablet-layout; tryb offline; logowanie biometryczne; SSO.

---

## 2. Stan istniejący (zweryfikowany w kodzie)

Ścieżki Java względem `backend/app/src/main/java/com/contactcenter/`; migracje w `backend/src/main/resources/db/migration/`.

### 2.1 Auth

- `POST /api/auth/login|refresh|logout|logout-all`, `mfa/setup|verify`, `change-password`; `POST /api/public/tenants-by-email` (wybór organizacji). Tokeny w **ciele** odpowiedzi/żądania, `Authorization: Bearer`, brak cookie, CSRF wyłączony. Klient natywny może użyć tego bez zmian.
- Access 15 min, refresh 7 dni z rotacją; `refresh_token.session_id` = rodzina sesji urządzenia (claim `sid`).
- CORS nie dotyczy klienta natywnego. WebSocket `/ws-native` ma `setAllowedOrigins`, a React Native potrafi dodać nagłówek `Origin` — **do sprawdzenia w spike'u**.
- **Znalezisko bezpieczeństwa (niezależne od mobile):** claim `mfaVerified` jest wystawiany, ale **żaden filtr ani kontroler go nie czyta**. Przy włączonym MFA `login` zwraca pełny access i refresh token przed podaniem TOTP, więc MFA egzekwuje tylko frontend. Aplikacja mobilna powiększa powierzchnię ataku. Naprawa wymaga jednocześnie przeniesienia flagi MFA na rodzinę refresh tokenów, bo `refresh` zawsze wystawia `mfaVerified=false` (samo dołożenie filtra wylogowywałoby z MFA co 15 min). To samo sprawdzić dla `passwordResetRequired`.
- `LoginRateLimiter` liczy próby po IP (5) — w sieciach komórkowych (CGNAT) wielu agentów dzieli IP.

### 2.2 Telefonia i Twilio

- `GET /api/telephony/voice-token` (`TwilioVoiceController`): `VoiceGrant` z `outgoingApplicationSid` i `incomingAllow`, identity zawsze `agent-{userId}`, TTL 3600 s. **Brak `platform`, brak `push_credential_sid`, brak rozróżnienia urządzeń.**
- `tenant_twilio_config`: konta Twilio per tenant (`account_sid`, `auth_token`, `api_key_sid/secret`, `twiml_app_sid`, numer) z fallbackiem globalnym. **Brak Push Credential SID.**
- Przychodzące: routing ustawia kontakt `ASSIGNED` i wysyła `CONTACT_ASSIGNED` **tylko WebSocketem**. Twilio dzwoni do `client:agent-{id}` dopiero **po** `POST /api/telephony/calls/{id}/answer` (`TwilioTelephonyAdapter.answerCall` → `dialAgentIntoConference`), a SDK w przeglądarce auto-akceptuje. Telefon w tle nie dostanie więc żadnego sygnału.
- `dialAgentIntoConference` ustawia kontakt `ACTIVE` w chwili **utworzenia** nogi agenta (nie po odebraniu); noga agenta nie ma status callbacku.
- `ContactAssignmentMonitor`: `ASSIGNED` starsze niż 15 s → 3 ponowienia WS → powrót do `QUEUED`.
- Rozłączenie klienta przed odebraniem anuluje nogę agenta (`agentCallSid`) — nadaje się do anulowania dzwonienia na telefonie.
- Web (`softphone.service.ts`, `handleIncomingCall`) **odrzuca** przychodzącą nogę Twilio, gdy nie ma sesji w UI. Przy wspólnej identity karta web mogłaby odrzucić połączenie przeznaczone dla telefonu.
- `client:agent-{uuid}` jest budowane i parsowane w kilku miejscach adaptera (dial, transfer, TwiML `<Client>`, `UUID.fromString` po prefiksie).
- Statusy `BUSY` po odebraniu i `AFTER_CONTACT` po rozłączeniu ustawia **klient webowy** (`call-lifecycle.service.ts`). Serwer robi to tylko dla części ścieżek dialera (`DialerCallbackHandlerImpl`).
- Outbound ad hoc (`POST /api/telephony/calls/outbound`) dzwoni najpierw do klienta; agent dołącza po webhooku `in-progress`. Kontroler nie przekazuje `customerId` i nie przechodzi przez bramkę `AgentGate` (wyłączność głosową), w przeciwieństwie do dialera.

### 2.3 Obecność i routing

- `AgentPresenceRegistry` + `AgentPresenceSweeper`: obecność = żywa sesja WS (`/app/ping` co 30 s, TTL 90 s). Po 90 s bez sygnału `AVAILABLE/BREAK/AFTER_CONTACT` → `OFFLINE`; `BUSY` bez rozmowy po 10 min. **Uśpiona aplikacja mobilna traci WS w kilka sekund, więc agent zostałby wylogowany z kolejki po ok. 90 s.**
- Routing bierze agentów po statusie `AVAILABLE` i przydziela też kontakty EMAIL/SOCIAL — aplikacja MVP ich nie obsłuży.
- `PATCH /api/users/me/status` dopuszcza `AVAILABLE, BUSY, BREAK, AFTER_CONTACT` (nie `OFFLINE`).
- Sesje są unieważniane przy logout/deaktywacji/zmianie roli/haśle/deaktywacji tenanta (`SessionCloseReason`) — te same miejsca muszą wyrejestrować urządzenie.

---

## 3. Luka API i zdarzeń

Legenda: ✅ jest, ⚠️ jest, wymaga zmiany, ❌ brak.

| Funkcja | Istniejące | Stan | Do zrobienia |
|---|---|---|---|
| Organizacja po e-mailu | `POST /api/public/tenants-by-email` | ✅ | — |
| Login, refresh, logout | `/api/auth/*` | ⚠️ | egzekwowanie MFA (§2.1); logout wyrejestrowuje urządzenie |
| Profil i status | `GET /api/users/me`, `PATCH /api/users/me/status` | ✅ | — |
| Zdarzenia na żywo | `/ws-native`, `/topic/user/{id}/events`: `AGENT_STATUS_CHANGED`, `CONTACT_ASSIGNED`, `CALL_INCOMING/OUTBOUND/HANGUP`; `/app/ping` | ✅ | tylko dla aplikacji na pierwszym planie; `Origin` do sprawdzenia |
| Rejestracja urządzenia | — | ❌ | `PUT /api/agent/me/mobile-devices/{installationId}`, `DELETE ...` |
| Wybór kanału głosowego | — | ❌ | `GET/PUT /api/agent/me/voice-endpoint` (`WEB`/`MOBILE`), zdarzenie WS `VOICE_ENDPOINT_CHANGED` |
| Token Voice mobilny | `GET /api/telephony/voice-token` | ❌ | `POST /api/telephony/voice-token/mobile` (`installationId`, platforma) z `push_credential_sid`, identity urządzenia, bez grantu outgoing |
| Dzwonienie przy przydziale | `CONTACT_ASSIGNED` (WS) | ❌ | ring-first: noga agenta przy przydziale + status callback (ADR-17) |
| Odbierz / odrzuć | `POST /calls/{id}/answer` | ⚠️ | dla MOBILE sterowane callbackiem nogi agenta; odrzucenie/brak odpowiedzi → zwolnienie kontaktu z wykluczeniem (`ReleaseExclusionStore`) |
| Rozłącz, hold, wycisz | `POST /calls/{id}/hangup\|hold\|mute` | ✅ | sprawdzić kontrolę własności połączenia (kontroler jej nie wykonuje) |
| Stan po restarcie | `GET /api/agent/me/active-contacts`, `assigned-contact` | ✅ | — (obejmuje zaległy ACW) |
| Wyszukiwanie i karta klienta | `GET /api/customers?q=`, `/{id}`, `/lookup`, `GET /api/contacts/customer/{customerId}` | ✅ | — |
| Połączenie do klienta | `POST /api/telephony/calls/outbound` | ⚠️ | bramka `AgentGate`, użycie `customerId`, noga agenta od razu dla MOBILE, nagłówek idempotencji |
| Rekordy MANUAL: lista i dzwoń | `GET /api/dialer/manual/records`, `POST /api/dialer/manual/call` | ✅ | paginacja (lista zwraca wszystko); ścieżka MOBILE jak wyżej |
| Pomiń rekord | — | ❌ | `POST /api/dialer/records/{recordId}/skip` (powód) |
| PROGRESSIVE: dzwoń/pomiń | dialer dzwoni automatycznie | ❌ | oferta preview dla agenta MOBILE (ADR-20): `GET /api/agent/me/dial-offer`, `POST .../accept`, `.../skip`, WS `DIAL_OFFER`/`DIAL_OFFER_EXPIRED` |
| Callbacki: lista, przełóż, anuluj, utwórz | `GET/POST/PUT/PATCH/DELETE /api/dialer/callbacks`, `POST /api/callbacks/manual`, `POST /api/contacts/{id}/callback` | ✅ | — |
| Callback „zadzwoń teraz” | tylko auto `ScheduledCallbackExecutor` | ❌ | `POST /api/dialer/callbacks/{id}/call` (atomowo `PENDING→PROCESSING` + `AgentGate`); executor nie dzwoni sam do agenta MOBILE |
| E-mail do klienta | `POST /api/email/messages/outbound`, `GET /api/email-templates` | ⚠️ | powiązanie z klientem i historią (`customerId` jest dziś ignorowany, kontakt nie powstaje); adres z karty klienta; treść jako tekst z serwerowym escapowaniem |
| SMS do klienta | — | ❌ | całość: `POST /api/customers/{id}/sms`, `GET .../sms`, Twilio Messages API per tenant, status webhook, kanał `SMS` |
| Dyspozycja | `GET /api/contacts/{id}/available-dispositions`, `PATCH /api/contacts/{id}/disposition` | ✅ | — |
| Nagrania (poza MVP) | `GET /api/contacts/{id}/recording` (AGENT tylko własne, URL 15 min) | ✅ | przed użyciem w mobile sprawdzić, czy host presigned URL jest publiczny |
| Wymuszenie aktualizacji | — | ❌ | `GET /api/public/mobile/config` (minimalna wersja aplikacji) |

Uwaga: nowa ścieżka publiczna `/api/public/mobile/**` mieści się w istniejącym prefiksie `/api/public/`; webhooki nogi agenta w `/api/telephony/webhook` (weryfikacja podpisu Twilio).

---

## 4. ADR-y

Numeracja kontynuuje `ARCHITECTURE.md` (ostatni: ADR-14). Status wszystkich: **propozycja**, z wyjątkiem ADR-16 (decyzja właściciela).

### ADR-16: React Native + Expo (development build) + Twilio Voice React Native SDK 1.8.x

**Decyzja:** Expo z config pluginem (prebuild, bez commitowania katalogów `android/`, `ios/`), TypeScript, `@twilio/voice-react-native-sdk` przypięty do 1.8.x. Bez linii `2.0.0-preview` (porzucona).

**Fakty sprawdzone w paczce i dokumentacji (2026-12-12):** najnowsza wersja 1.8.2; od 1.8.0 config plugin Expo i New Architecture; zweryfikowane Expo SDK 52–57 (RN 0.76.9–0.86.3), bare RN 0.83.6; Expo Go nieobsługiwane; CallKit/PushKit nie działają w symulatorze iOS; `voice.register(token)`, iOS dodatkowo `voice.initializePushRegistry()`; Android: SDK dostarcza własny `VoiceFirebaseMessagingService` (przy własnym serwisie FCM trzeba go wyłączyć i przekazywać przez `voice.handleFirebaseMessage`); `minSdk` 24; plugin wymaga `android.googleServicesFile` i ustawienia `apsEnvironment`.

**Ważne:** SDK 1.8 na Androidzie **nie używa `ConnectionService`/Telecom** (brak odwołań w źródłach); robi powiadomienie pełnoekranowe + foreground service (`microphone`). MVP przyjmuje mechanizm SDK; `ConnectionService` oznaczałby własny moduł natywny (pytanie otwarte Q-2).

### ADR-17: Ring-first dla agenta mobilnego — dzwoni noga Twilio, nie własny push

**Decyzja:** gdy kanał głosowy agenta to `MOBILE`, backend tworzy nogę `client:<identity>` **w chwili przydziału** (ten sam TwiML konferencji co dziś). Push wysyła Twilio; CallKit / powiadomienie obsługuje SDK. Stan prowadzi **status callback nogi agenta**:

| Zdarzenie | Skutek na serwerze |
|---|---|
| `ringing` | stan `RINGING`; monitor przydziałów pomija kontakt |
| `answered` | `assignAgent`, `ASSIGNED→ACTIVE`, status agenta `BUSY` |
| `no-answer` / `busy` / `failed` / odrzucone | kontakt do `QUEUED` z wykluczeniem agenta, agent → `BREAK` (ochrona przed pętlą) |
| klient rozłączył | istniejące anulowanie `agentCallSid` (telefon przestaje dzwonić) |
| koniec rozmowy | status agenta `AFTER_CONTACT` |

**Dlaczego:** aplikacja po odebraniu z zablokowanego ekranu nie musi mieć ważnego JWT ani działającego JS, żeby rozmowa się zestawiła; na iOS każdy push VoIP musi od razu zgłosić połączenie w CallKit, więc drugi, własny push VoIP dałby podwójne dzwonienie. **Odrzucone:** własny push → `POST /answer` → dopiero połączenie Twilio.

Ścieżka `WEB` pozostaje bez zmian. Dane do ekranu połączenia idą jako parametry `client:` (`contactId`, etykieta) i `customParameters` zaproszenia.

### ADR-18: Jeden aktywny kanał głosowy i osobna identity per urządzenie

**Decyzja:**
- Kanał `WEB` albo `MOBILE` przechowywany po stronie serwera (`app_user.voice_endpoint`). Ostatnie świadome przejęcie wygrywa (przycisk „Odbieraj na tym urządzeniu”); zmiana w trakcie rozmowy = 409.
- Identity mobilna: `agent_<userId bez myślników>_<8 znaków instalacji>`; web zostaje `agent-{userId}`. Serwer dzwoni wyłącznie do identity aktywnego urządzenia.
- Jedno aktywne urządzenie mobilne na agenta; nowe logowanie unieważnia poprzednie.
- Wszystkie miejsca budujące/parsujące `client:...` przechodzą przez jeden `AgentVoiceAddressResolver`.

**Dlaczego:** Twilio dzwoni na wszystkie rejestracje tej samej identity (limit 10), web odrzuca połączenie bez sesji, a wiązania push żyją do roku i nie ma API do ich usunięcia poza `unregister()` z SDK (telefon po zdalnym wylogowaniu nadal by dzwonił). Dokumentacja Twilio dopuszcza w identity tylko znaki alfanumeryczne i `_` (obecne `agent-{uuid}` z myślnikami działa, ale nie należy tego powielać).

W web przy kanale `MOBILE`: baner „Rozmowy trafiają na telefon”, bez dzwonka i przycisku „Odbierz” dla kontaktów PHONE.

### ADR-19: Obecność mobilna oparta na rejestracji urządzenia; tylko głos

**Decyzja:**
- Dla `MOBILE` sweeper nie wymaga sesji WS: agent jest obecny, gdy ma nieunieważnione urządzenie z ważną sesją i `last_seen_at` młodsze niż `agent.presence.mobile-max-silence` (propozycja 8 h).
- Aplikacja odnawia `last_seen_at` przy każdym przejściu na pierwszy plan.
- Jedno nieodebrane połączenie → `BREAK` (ADR-17) — to właściwy test osiągalności.
- Routing nie przydziela agentowi `MOBILE` kontaktów asynchronicznych (EMAIL/SOCIAL).
- Przejścia `BUSY`/`AFTER_CONTACT` wykonuje serwer; po dyspozycji aplikacja ustawia `AVAILABLE` jak web.

**Odrzucone:** cichy push jako heartbeat (na iOS niegwarantowany); wydłużenie karencji dla wszystkich (psuje BE-210 w web).

### ADR-20: Na kanale MOBILE każde połączenie wychodzące inicjuje agent

**Decyzja:**
- Po „Zadzwoń” backend dzwoni do klienta i **równolegle** tworzy nogę agenta (aplikacja na pierwszym planie auto-akceptuje zaproszenie z `intent=outbound`). Agent czeka w konferencji; klient po odebraniu nie słyszy ciszy. Brak odpowiedzi klienta → anulowanie nogi agenta.
- `PROGRESSIVE`: dialer nie dzwoni sam do agenta `MOBILE`. Tworzy **ofertę** (rezerwacja rekordu z TTL, np. 30 s): „Dzwoń” / „Pomiń”. Oferty tylko dla aplikacji na pierwszym planie (żywa sesja WS).
- `ScheduledCallbackExecutor` nie dzwoni automatycznie dla agenta `MOBILE`; callback zostaje `PENDING`, telefon ma lokalne przypomnienie.

**Dlaczego:** automatyczne wybieranie + wybudzanie telefonu pushem po odebraniu przez klienta dałoby ciche połączenia (ryzyko prawne i jakościowe). Dzięki tej regule MVP nie potrzebuje własnego kanału push. Na iOS CallKit może pokazać krótko ekran połączenia przychodzącego także dla wychodzącego — sprawdzić w spike'u; alternatywa to `voice.connect()` przez TwiML App (osobna ścieżka w backendzie, dziś nieużywana).

### ADR-21: Push Credential per konto Twilio tenanta, zakładane przez platformę

**Problem:** Push Credential należy do konta Twilio, a certyfikat APNs VoIP i klucz FCM należą do wydawcy aplikacji (jedna aplikacja dla wszystkich tenantów).

**Decyzja:** platforma przechowuje sekrety wydawcy (secret store / env, nigdy w repo) i przez API (Credentials) zakłada w koncie każdego tenanta poświadczenia: APN produkcyjne, APN sandbox (dev), FCM v1 (JSON service account). SID-y trafiają do `tenant_twilio_config`. Przy odnowieniu certyfikatu poświadczenia są **aktualizowane, nie usuwane** (usunięcie kasuje rejestracje). Bez poświadczeń aplikacja mobilna jest dla tenanta wyłączona z czytelnym błędem.

**Do potwierdzenia w spike'u:** endpoint i format dla FCM v1 (dokumentacja Notify jest wycofana i opisuje tylko klucz serwera; przewodnik Android wskazuje wklejenie całego JSON), regiony inne niż US1, czy właściciel konta tenanta może odczytać klucz prywatny (Q-7).

**Odrzucone:** jedno konto Twilio platformy dla mobile (łamie rozliczanie i izolację per tenant); osobna aplikacja per tenant.

### ADR-22: Sesja mobilna

Istniejące `/api/auth/*`. Refresh token w Keychain / Android Keystore (`expo-secure-store`), access w pamięci, pojedynczy lot odświeżania (rotacja!). `POST /api/auth/logout` + `voice.unregister` + unieważnienie urządzenia. Unieważnienie sesji na serwerze (`SessionCloseReason`) zawsze unieważnia urządzenie, więc telefon przestaje być celem. TTL refresh dla urządzeń mobilnych: Q-3.

---

## 5. Model danych

Numery migracji nadać w dniu realizacji (dziś ostatnia: V157). Każde powiązanie = nowa, opisowa kolumna.

```
agent_mobile_device                      -- nowa, tenant-scoped
  device_id            uuid PK
  tenant_id            uuid NOT NULL FK tenant
  user_id              uuid NOT NULL FK app_user
  installation_id      uuid NOT NULL
  platform             varchar CHECK (IN 'IOS','ANDROID')
  push_environment     varchar CHECK (IN 'SANDBOX','PRODUCTION')
  voice_identity       varchar NOT NULL
  auth_session_id      uuid              -- rodzina refresh tokenów (claim sid)
  app_version, os_version, device_model
  registered_at, last_seen_at, revoked_at, revoke_reason
  UNIQUE (tenant_id, installation_id, user_id)
  UNIQUE (tenant_id, user_id) WHERE revoked_at IS NULL
  RLS: ENABLE + FORCE, USING + WITH CHECK na app.current_tenant_id (wzór V157)

app_user                 + voice_endpoint varchar NOT NULL DEFAULT 'WEB' CHECK (IN 'WEB','MOBILE')
                         + voice_endpoint_changed_at timestamptz
tenant_twilio_config     + push_credential_sid_apn, push_credential_sid_apn_sandbox,
                           push_credential_sid_fcm, push_credentials_provisioned_at
campaign_contact         + preview_reserved_agent_id uuid, preview_reserved_until timestamptz
                           (NIE używać dialing_agent_id; bramka AgentGate i reapery muszą je uwzględnić)
campaign_record_skip     -- nowa, RLS: tenant_id, campaign_id, record_id, agent_id, reason, skipped_at
sms_message              -- nowa, RLS: tenant_id, sms_id, customer_id, contact_id, agent_id, direction,
                           to_number, from_number, body, provider_sid, status, error_code, timestamps
contact.channel          CHECK rozszerzony o 'SMS'
```

**Tokeny push:** backend ich **nie przechowuje** — SDK rejestruje token urządzenia bezpośrednio w Twilio. `agent_mobile_device` to rejestr urządzeń. Kolumny na token dojdą dopiero z ewentualnym własnym kanałem push (Q-5).

Stan dzwonienia nogi agenta: sesja połączenia w Redis (obok `agentCallSid`). Repozytoria rozszerzają `TenantAwareRepository`, zapisy przez `assertSameTenant`; webhooki i schedulery ustawiają i czyszczą `TenantContext`.

**RODO:** `sms_message` musi wejść do anonimizacji, eksportu i retencji (EPIC-29); urządzenie dezaktywowanego użytkownika jest unieważniane i czyszczone retencyjnie.

---

## 6. Aplikacja: repozytorium, build, CI, testy

### 6.1 Układ katalogu

```
mobile/                     # własny package.json i lockfile (jak frontend/, bez workspaces)
  app.config.ts             # config plugin Twilio, warianty dev / staging / prod
  eas.json
  src/
    app/                    # ekrany i nawigacja (expo-router)
    features/{auth,status,calls,customers,outbound,disposition}/
    services/{api,ws,voice,secure-store}/
    shared/{ui,i18n,models}/
  __tests__/  e2e/          # Jest + RNTL, Maestro
```

Logika SDK za interfejsem `VoiceClient` (mockowalna). Modele TS na start kopiowane z `frontend/src/app/core/models`; kontrakt WS pilnowany tymi samymi „golden” JSON-ami, których używają backend (`WebSocketEventGoldenJsonTest`) i web (`ws-golden-fixtures.ts`). `.gitignore`: `google-services.json`, `*.p8`, `*.p12`, `*.mobileprovision`, keystore. Commitlint: scope `mobile`.

### 6.2 Build i środowisko (developer na Linux)

- **Android:** lokalnie (Android Studio/SDK, JDK wymagany przez Gradle — inny niż JDK 25 backendu), fizyczny telefon do push.
- **iOS:** build **wymaga macOS**. Rekomendacja: EAS Build (chmurowy macOS) z dev build instalowanym na iPhonie; Metro działa na Linuksie. Alternatywa: runner `macos-latest` w GitHub Actions. Debugowanie natywne (CallKit, PushKit) praktycznie wymaga dostępu do Maca z Xcode — zapewnić przynajmniej na spike i stabilizację (Q-8).
- Telefon musi widzieć backend i Twilio musi widzieć webhooki: publiczny HTTPS (ngrok/staging).

### 6.3 CI

W `ci.yml` job `mobile` z filtrem ścieżek `mobile/**`: `npm ci`, lint, `tsc --noEmit`, Jest, `expo-doctor` na ubuntu; build Android (APK) na ubuntu dla PR; build iOS i wydania przez EAS / macOS uruchamiane ręcznie lub tagiem (koszt). Sekrety podpisywania w EAS / GitHub Secrets.

### 6.4 Testy

- **Backend (najważniejsze):** integracyjne (Testcontainers) dla ring-first i tabeli zdarzeń z ADR-17, presence mobilnej, przełączania kanału, ofert dialera, skip, izolacji tenantów dla nowych tabel; wyścigi: podwójne odebranie, rozłączenie klienta w trakcie dzwonienia, callback executor vs „zadzwoń teraz”. Rozszerzyć `MockTelephonyAdapter` o zdarzenia nogi agenta. Regresja ścieżki WEB.
- **Aplikacja:** Jest + React Native Testing Library (auth/refresh, maszyna stanów połączenia z mockiem `VoiceClient`, dyspozycja).
- **E2E:** Maestro na emulatorze Android (bez prawdziwego push).
- **Ręczna macierz na urządzeniach (bramka wydania):** iOS i Android × {pierwszy plan, tło, ubita aplikacja, zablokowany ekran, po restarcie telefonu} × {Wi-Fi, LTE, zmiana sieci, Bluetooth, trwająca rozmowa GSM, tryb Focus/DND, oszczędzanie baterii (Xiaomi/Samsung)}.

---

## 7. Graf zależności

```
W0 spike (bramka go/no-go)
 └─► W1 baza + urządzenia + sesja
       ├─► W2 telefonia mobilna (backend) ──► W4 połączenia w aplikacji
       ├─► W3 aplikacja: fundament ──────────► W4
       └─► W5 akcje wychodzące (BE + aplikacja, po W3 i W4)
                 └─► W6 SMS i e-mail (BE częściowo równolegle od W1)
                       └─► W7 stabilizacja i publikacja
```

## 8. Fale wdrożenia

| Fala | Zawartość | Agenci | Kryterium wyjścia |
|---|---|---|---|
| **W0 — spike** | minimalna aplikacja Expo + SDK; ring-first z REST na `client:` do ubitej aplikacji na obu platformach; zakładanie Push Credential przez API; Origin WS; zachowanie CallKit przy auto-akceptacji; odrzucenie/no-answer callbacki | backend + mobile | telefon dzwoni w tle i przy blokadzie na iOS i Android; potwierdzone ADR-17/19/20 |
| **W1 — podstawy** | egzekwowanie MFA; `agent_mobile_device`, `voice_endpoint`, kolumny Twilio; rejestracja urządzeń, provisioning poświadczeń, token mobilny | db-schema-architect, backend | testy izolacji i unieważniania zielone |
| **W2 — telefonia** | resolver adresów; ring-first + callbacki; monitor przydziałów; presence i routing mobilny; serwerowe `BUSY`/`AFTER_CONTACT`; bramka i `customerId` w outbound; baner w web | backend, angular | pełny cykl na mocku; ścieżka WEB bez regresji |
| **W3 — aplikacja: fundament** | szkielet, CI, i18n, logowanie/MFA, status, WS, dyspozycja, wyszukiwarka i karta klienta | mobile, ui | działa na emulatorze przeciw staging |
| **W4 — połączenia** | rejestracja push, przychodzące, ekran rozmowy, outbound z karty klienta, odtwarzanie stanu | mobile, backend | macierz urządzeń dla rozmów |
| **W5 — wychodzące** | MANUAL dzwoń/pomiń, oferty PROGRESSIVE, callbacki „zadzwoń teraz”, przypomnienia lokalne | db, backend, mobile | testy wyścigów dialera |
| **W6 — SMS i e-mail** | model i API SMS, RODO/retencja, e-mail powiązany z klientem, ekrany | db, backend, mobile, angular (historia w web) | SMS dostarczony, widoczny w historii |
| **W7 — wydanie** | dostępność, crash reporting bez PII, `min version`, sklepy, TestFlight / closed testing, dokumentacja | wszyscy | akceptacja w obu sklepach |

Pierwsze wydanie = W0–W7 (przychodzące w tle są w nim obowiązkowo). Jeśli trzeba wydać wcześniej, kandydatem do drugiego wydania jest tylko W6 lub część „progressive” z W5 — decyzja właściciela.

---

## 9. Ryzyka

| ID | Ryzyko | Wpływ | Mitygacja |
|---|---|---|---|
| R36-01 | Push nie dochodzi / opóźniony (Doze, producenci Androida, Focus) | krytyczny | spike; no-answer → re-kolejkowanie + `BREAK`; instrukcja dla agentów; metryka czasu do `ringing` |
| R36-02 | Zmiana w ścieżce głosowej psuje agentów web (mocno testowany adapter) | krytyczny | gałąź tylko dla `MOBILE`, flaga per tenant, testy regresji |
| R36-03 | Własne konta Twilio tenantów bez poświadczeń lub z innym regionem | wysoki | provisioning automatyczny + status w panelu admina |
| R36-04 | Wygaśnięcie certyfikatu VoIP / klucza APNs | wysoki (cisza u wszystkich) | monitoring daty, procedura aktualizacji poświadczeń |
| R36-05 | Zgubiony telefon z dostępem do danych klientów | wysoki | krótki access, zdalne unieważnienie, brak trwałego cache PII, egzekwowane MFA |
| R36-06 | Dane klienta na ekranie blokady i w payloadzie push (Twilio, Apple, Google) | średni (RODO) | domyślnie nazwa kolejki + zamaskowany numer (Q-4) |
| R36-07 | Odrzucenie przez sklepy (uprawnienia, brak konta demo) | średni | §10, tenant demonstracyjny, deklaracje od razu |
| R36-08 | Aktualizacje Expo/RN przed SDK Twilio | średni | przypięte wersje, aktualizacja tylko w obrębie macierzy SDK |
| R36-09 | Utrata sieci / przełączenie LTE w rozmowie | średni | zdarzenia `reconnecting` SDK w UI; konferencja `endConferenceOnExit` — sprawdzić, co dzieje się z klientem po zerwaniu nogi agenta |
| R36-10 | Rotacja refresh tokenu przerwana przy słabej sieci → wylogowanie w tle | średni | pojedynczy lot, ponowienia; ewentualnie okno łaski po stronie serwera |
| R36-11 | SMS: koszty, rejestracja nadawcy, nadużycia | średni | limity per tenant/agent, zgoda z `GDPR_CONSENT`, audit log |

---

## 10. Wymagania sklepów

- **Apple:** tryby tła `voip`, `audio`; Push Notifications; opis użycia mikrofonu; każdy push VoIP zgłasza CallKit (robi SDK — nie wysyłać własnych pushy VoIP); polityka prywatności i etykiety prywatności; konto demo i opis, jak recenzent wywoła połączenie; CallKit niedozwolony w sklepie chińskim (wyłączyć ten rynek).
- **Google Play:** deklaracja `USE_FULL_SCREEN_INTENT` (domyślnie przyznawane tylko aplikacjom, których główną funkcją są połączenia lub alarmy); deklaracja foreground service `microphone`; `POST_NOTIFICATIONS`, `RECORD_AUDIO`, `BLUETOOTH_CONNECT`; Data safety; aktualny wymagany `targetSdk` (sprawdzić w Play Console w dniu wydania).
- Aplikacja nie zakłada kont, więc nie ma obowiązku usuwania konta w aplikacji; link do polityki i kontakt do administratora organizacji — tak.
- Dystrybucja: publiczna, unlisted lub Apple Business Manager / Managed Google Play (Q-1).

---

## 11. Co musi dostarczyć właściciel

1. Apple Developer Program — konto **organizacji** (wymaga numeru D-U-N-S), dostęp do App Store Connect.
2. Bundle ID / package name, nazwa, ikona, teksty i zrzuty do sklepów, polityka prywatności (URL), kontakt supportu.
3. Certyfikat **VoIP Services** (APNs) do Push Credential; dostęp do zarządzania certyfikatami i profilami provisioning.
4. Konto Google Play Console (organizacja) i projekt Firebase (`google-services.json`, klucz service account FCM v1).
5. Konto Expo/EAS (płatny plan wg potrzeb) lub zgoda na minuty macOS w GitHub Actions.
6. Urządzenia testowe: min. 1 fizyczny iPhone (UDID) i 2 telefony Android (w tym jeden producenta z agresywnym oszczędzaniem baterii); najlepiej dostęp do Maca.
7. Testowe konto Twilio (z numerem z Voice i SMS), najlepiej osobne od produkcji; nadawca SMS dla rynków docelowych.
8. Publiczne środowisko staging z HTTPS i tenant demonstracyjny dla recenzentów.
9. Decyzje z §14.

---

## 12. Kryteria akceptacji epica

- Ubita aplikacja i zablokowany ekran (iOS i Android): połączenie z kolejki dzwoni, odebranie daje dwukierunkowe audio, kontakt i status agenta są poprawne.
- Nieodebrane połączenie wraca do kolejki i trafia do innego agenta.
- Uśpiona aplikacja nie przełącza agenta na `OFFLINE` przed limitem z ADR-19; logout i unieważnienie sesji natychmiast wyłączają dzwonienie.
- Web i mobile jednocześnie: dzwoni wyłącznie aktywny kanał.
- Dzwoń/pomiń nie powoduje podwójnego wybrania tego samego rekordu.
- SMS i e-mail widoczne w historii klienta; dyspozycja zapisana jak z web.
- Nowe tabele mają RLS i testy izolacji; brak sekretów push w repo i logach.

## 13. Komendy weryfikacji

```bash
cd backend && mvn verify -pl app
cd frontend && npm run lint && npm test && npm run build
cd mobile && npm run lint && npx tsc --noEmit && npm test && npx expo-doctor   # po utworzeniu katalogu
```

---

## 14. Otwarte pytania (decyzje właściciela)

| ID | Pytanie | Propozycja domyślna |
|---|---|---|
| Q-1 | Dystrybucja: publiczna, unlisted, czy prywatna (ABM / Managed Play)? | unlisted / publiczna z logowaniem B2B |
| Q-2 | Android: wystarczy mechanizm SDK (powiadomienie + foreground service), czy wymagany `ConnectionService` (integracja z systemowym dialerem, moduł natywny)? | mechanizm SDK |
| Q-3 | TTL sesji mobilnej (dziś 7 dni = cotygodniowe logowanie)? | 30 dni z bezczynnością, unieważnialne |
| Q-4 | Co widać na ekranie blokady: imię i nazwisko klienta, numer, kolejka? | kolejka + zamaskowany numer |
| Q-5 | Czy oferty progressive i callbacki mają powiadamiać aplikację w tle (wymaga własnego push i kluczy APNs/FCM w backendzie)? | nie w MVP |
| Q-6 | Czy dzwoń/pomiń w PROGRESSIVE ma dotyczyć także agentów web? | nie, tylko mobile |
| Q-7 | Czy akceptowalne jest umieszczanie poświadczeń push platformy w kontach Twilio należących do tenantów? | tak, po weryfikacji, że klucza nie da się odczytać |
| Q-8 | Jest dostęp do Maca? EAS (płatne) czy GitHub macOS? | EAS + wypożyczony Mac na spike |
| Q-9 | Pomiń: czy wymagany powód, limit, kiedy rekord wraca (i czy liczy się jako próba)? | powód z listy; wraca po 60 min do innych agentów; nie liczy się |
| Q-10 | SMS: rynki, nadawca (numer czy alfanumeryczny), wymagana zgoda, szablony, odpowiedzi klientów? | numer tenanta, tylko wychodzące, wymagana zgoda |
| Q-11 | Czy naprawa egzekwowania MFA idzie jako pilny ticket poza epikiem? | tak, pilnie |
| Q-12 | Czy agent mobilny ma dostawać e-maile/czaty (dziś: nie)? | nie |
| Q-13 | Po jakim czasie milczenia agent mobilny przechodzi na `OFFLINE`? | 8 h |
| Q-14 | Minimalne wersje iOS/Android i czy wymagane MDM / blokada zrzutów ekranu? | wg minimum Expo/SDK; bez MDM |

## 15. Następny krok

W0 (spike) przed rozpisaniem szczegółowych ticketów W2 i W4; równolegle właściciel zakłada konta z §11. Potem tickety w TASKS-*.md i ticket bezpieczeństwa (MFA).

## 16. Źródła (dostęp 2026-12-12)

- https://github.com/twilio/twilio-voice-react-native (README, CHANGELOG, docs/getting-started-ios.md, getting-started-android-kotlin.md) oraz zawartość paczki npm 1.8.2
- https://www.twilio.com/docs/iam/access-tokens
- https://www.twilio.com/docs/voice/sdks/mobile-best-practices
- https://www.twilio.com/docs/notify/api/credential-resource
- https://github.com/twilio/voice-quickstart-android
- https://support.google.com/googleplay/android-developer/answer/16965181

## 17. Tickety wg fal (dopisane 2026-12-12)

DB/BE/FE w `TASKS-*.md`, aplikacja w `TASKS-MOBILE.md`.

| Fala | Zawartość | Tickety |
|---|---|---|
| P0 | Pilne: egzekwowanie MFA (poza falami) | DB-124, BE-347, FE-200 |
| W0 | Spike, bramka go/no-go | MOB-001, BE-348, BE-349, MOB-002, MOB-003 |
| W1 | Baza, urządzenia, sesja, kanał | DB-125, DB-126, BE-350, BE-351, BE-352, BE-353, BE-354 |
| W2 | Telefonia mobilna (backend + web) | BE-355, BE-356, BE-357, BE-358, BE-359, BE-360, BE-361, BE-362, FE-201, FE-202 |
| W3 | Aplikacja: fundament | MOB-004, MOB-005, MOB-006, MOB-007, BE-363, MOB-008, MOB-009 |
| W4 | Połączenia w aplikacji | MOB-010, MOB-011, MOB-012, MOB-013, MOB-014 |
| W5 | Akcje wychodzące | DB-127, BE-364, BE-365, BE-366, BE-367, MOB-015, MOB-016 |
| W6 | SMS i e-mail | DB-128, BE-368, BE-369, BE-370, FE-203, MOB-017 |
| W7 | Stabilizacja i publikacja | BE-371, BE-372, MOB-018, MOB-019, MOB-020 |

Korekty względem treści planu (szczegóły w ticketach):
- Egzekwowanie MFA wyjęte z W1 do pilnych ticketów (§14 pyt. 11). Web dziś pomija krok TOTP (FE-200), więc zdanie z §2.1 „MFA egzekwuje tylko frontend” jest nieaktualne: nie egzekwuje go żadna warstwa.
- `GET /api/customers/{id}` nie dopuszcza roli `AGENT` (§3 oznacza jako ✅) — BE-363.
- Flaga per tenant z R36-02 nie występuje w modelu §5 — dodana w DB-125, obsługa w BE-351 i FE-202.
