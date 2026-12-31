# EPIC-36: Mobilna aplikacja agenta (Android; iOS później) — Plan realizacji

**Branch:** `feature/agent-mobile-app` (propozycja)
**Data planu:** 2026-12-12
**Status epica:** zaplanowany, tickety rozpisane (`TASKS-MOBILE.md` i `TASKS-*.md`); część przygotowawcza ✅ (BE-363, BE-370, BE-371); spike W0 zrobiony na jednym telefonie (Samsung Galaxy S24, Android 17) 2026-12-22 (§19); **bramka MOB-003 zaliczona warunkowo 2026-12-23** (decyzja właściciela; §19.6) — test na drugim telefonie innego producenta przeniesiony do MOB-026; **MOB-026 ✅ 2026-12-24** (Xiaomi Redmi Note 14 Pro+ z HyperOS 3.0: dzwoni we wszystkich stanach poza „Wymuś zatrzymanie”, §19.7), decyzja właściciela **GO dla W3**, bramka MOB-003 zaliczona w pełni  
**Start realizacji:** reszta epica po zakończeniu EPIC-35 (decyzja właściciela 2026-12-12). **2026-12-20:** właściciel zezwolił na start części przygotowawczej: BE-363, BE-370, BE-371 (nie zależą od spike'u; w realizacji na `feature/epic36-mobile-prep`).  
**Zakres v1 (decyzja właściciela 2026-12-20): tylko Android.** iOS odłożony na późniejszą wersję (nie skasowany): lista w §18 „Później: iOS”. React Native bez zmian.  
**Rewizja 2026-12-20:** dokument uzgodniony ze stanem `develop` (f12c0010); co się zmieniło względem 2026-12-12: MFA i kontrola własności połączeń zrobione (§2.1, §3), kontrakt logowania (§2.1), unieważnienie sesji przy zmianie klucza JWT (BE-385, ADR-22), wymagania sekretów staging/prod (§11), nowe ryzyka (§9), graf i następny krok (§7, §15).  
**Rewizja 2026-12-22 (wyniki spike'u W0 na jednym telefonie):** §19 (wyniki, decyzje właściciela, stan bramki), ADR-23 i ADR-24 (§4), uzupełnione ADR-17, ADR-20, ADR-22, ryzyka R36-01, R36-06, R36-09, R36-14 i nowe R36-16…R36-18 (§9), pytania Q-2, Q-16, Q-17 (§14), graf, fale i tabela ticketów (§7, §8, §17): nowe MOB-021…MOB-025, BE-399, BE-400, FE-208.  
**Uzupełnienie 2026-12-22 (ocena SDK 1.9.0, decyzja właściciela):** SDK 1.9.x (dokładna wersja) + łatka zamiast 1.8.x (ADR-16, ADR-24, R36-16), `voice.unregister` sprawdzone (ADR-22), sygnał 480 (ADR-17, BE-400), natywna auto-akceptacja obowiązkowa (MOB-022, BE-360), nowe ryzyko R36-19 (R8 w buildzie release), §19.5.
**Uzupełnienie 2026-12-24 (test na drugim telefonie, MOB-026 ✅):** §19.7 (wyniki Xiaomi Redmi Note 14 Pro+, tabela stan × telefon, tryby dzwonka, obserwacje), R36-01 (status mitygacji), decyzja właściciela GO dla W3; nowy MOB-027 (wskazówka o głośności dzwonka); aplikacja TwiML `cc-mobile-spike` usunięta.  

---

## 1. Podsumowanie

**Cel (v1: Android):** agent obsługuje telefon z aplikacji na Androidzie: logowanie, status, odbieranie rozmów (także w tle i na zablokowanym ekranie), wyszukanie klienta i połączenie, akcje wychodzące, dyspozycja.

**Decyzje właściciela (wiążące):** React Native; audio jako VoIP w aplikacji (Twilio Voice); połączenia przychodzące dzwonią od pierwszego wydania także w tle i przy zablokowanym ekranie (push FCM + powiadomienie połączenia na pełnym ekranie i foreground service na Androidzie); akcje wychodzące = rekord z kampanii (preview/progressive: dzwoń/pomiń), zaplanowany callback, SMS, e-mail.

**Najważniejszy wniosek z analizy:** to nie jest „tylko nowy frontend”. Obecny backend zakłada agenta z otwartą kartą przeglądarki i żywym WebSocketem. Bez zmian w backendzie telefon w tle nie zadzwoni (§3).

### 1.1 Zakres MVP

- Logowanie e-mail + hasło, wybór organizacji, MFA (TOTP; kod przy logowaniu — włączenie MFA odbywa się w web, FE-204), wymuszona zmiana hasła, bezpieczne przechowywanie sesji. Tylko rola `AGENT`.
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

- `POST /api/auth/login|refresh|logout|logout-all`, `GET mfa/setup`, `POST mfa/verify`, `change-password`; `POST /api/public/tenants-by-email` (wybór organizacji). Tokeny w **ciele** odpowiedzi/żądania, `Authorization: Bearer`, brak cookie, CSRF wyłączony. Klient natywny może użyć tego bez zmian.
- Access RS256 15 min (`JWT_ACCESS_TOKEN_TTL`), refresh 7 dni (`JWT_REFRESH_TOKEN_TTL`) z rotacją; każda rotacja wystawia nowy wiersz z pełnym TTL, więc 7 dni to **bezczynność** (przesuwne), nie cotygodniowe logowanie. `refresh_token.session_id` = rodzina sesji urządzenia (claim `sid`); każdy access ma też `jti`.
- CORS nie dotyczy klienta natywnego. WebSocket `/ws-native` ma `setAllowedOrigins` (`websocket.allowed-origins`, domyślnie localhost:4200/3000). Spring odrzuca handshake z obcym `Origin` i przepuszcza żądanie bez tego nagłówka; czy klient STOMP React Native go wysyła — **do sprawdzenia w spike'u** (MOB-002).
- **MFA i wymuszona zmiana hasła są egzekwowane przez serwer (zrobione 2026-12-16: DB-124 V161, BE-347, FE-200; potem BE-373 reset MFA przez administratora, BE-375 szyfrowanie ziarna TOTP, FE-204 włączanie MFA w web).** Wcześniejsze znalezisko („`mfaVerified` nie jest egzekwowane”) jest nieaktualne. Egzekwowanie dotyczy kont z włączonym MFA; wymóg MFA dla każdego agenta mobilnego nie istnieje (Q-15).
- `LoginRateLimiter` liczy próby po IP (5 / 15 min) — w sieciach komórkowych (CGNAT) wielu agentów dzieli IP (BE-354 ✅ 2026-12-24: 5 na (IP, konto), 50 na IP, 100 na konto; prawdziwy adres klienta za nginx).

**Kontrakt logowania, MFA, zmiany hasła i refresh (stan `develop` f12c0010; z niego korzysta MOB-006):**

| Krok | Żądanie → odpowiedź |
|---|---|
| Organizacja | `POST /api/public/tenants-by-email` → lista tenantów (publiczne) |
| Logowanie | `POST /api/auth/login` `{tenantId, email, password}` → `{accessToken, refreshToken, tokenType, expiresIn, mfaRequired?, passwordResetRequired?}`. Pola flag występują tylko gdy `true`. Błędy: 401 (dane), 403 `account-disabled` (konto/tenant nieaktywny lub zawieszony), 429 (limit IP) |
| Token niedokończonego logowania | Gdy `passwordResetRequired` lub `mfaRequired`, access ma claim `pending` (`PASSWORD_CHANGE` albo `MFA`) i wystarcza tylko do kroku kończącego oraz `logout` (POST, dokładna ścieżka). Każde inne wywołanie: **403** `application/problem+json` z `code` = `PASSWORD_CHANGE_REQUIRED` / `MFA_REQUIRED` (nie 401, więc klient nie wchodzi w pętlę refresh). STOMP CONNECT z takim tokenem: ramka ERROR z kodem `AUTH_INCOMPLETE` |
| Zmiana hasła (pierwszy krok, gdy wymuszona) | `POST /api/auth/change-password` `{currentPassword, newPassword}` (Bearer pending) → nowy `LoginResponse`; `mfaRequired=true`, jeśli konto ma MFA. Unieważnia **wszystkie** refresh tokeny użytkownika (inne urządzenia, w tym web, tracą sesję), bieżąca rodzina `sid` zostaje |
| TOTP (drugi krok) | `POST /api/auth/mfa/verify` `{code}` (6 cyfr, Bearer pending) → `{accessToken, tokenType, passwordResetRequired?}`; **bez nowego refresh tokenu** — rodzina `sid` staje się zweryfikowana (`refresh_token.mfa_verified`), więc refresh z logowania pozostaje ważny. 401 zły kod; 429 + `Retry-After` po 5 błędnych kodach / 15 min / użytkownik |
| Odświeżenie | `POST /api/auth/refresh` `{refreshToken}` → `LoginResponse` (nowy refresh; poprzedni natychmiast unieważniony); rodzina dziedziczy `mfa_verified`; rodzina bez TOTP dostaje token `pending` i `mfaRequired=true`. **401** `invalid-token` (nieznany/wygasły/unieważniony, treść jednolita) = sesja skończona; **403** `account-disabled` (użytkownik lub tenant nieaktywny/zawieszony) = sesja skończona; 5xx i błąd sieci **nie** kończą sesji |
| Wylogowanie | `POST /api/auth/logout` `{refreshToken}` wymaga **ważnego** access w `Authorization` → 204 (zamyka WS tego urządzenia, czarna lista access); `logout-all` — wszystkie urządzenia. Bez ważnego access nie da się wylogować przez API (należy najpierw odświeżyć albo tylko wyczyścić stan lokalnie) |
| Włączenie MFA | `GET /api/auth/mfa/setup` + `POST mfa/verify` na pełnym tokenie (web: FE-204). Aplikacja MVP nie zapisuje agenta do MFA. Zresetowanie MFA przez administratora (BE-373) unieważnia wszystkie sesje użytkownika |
| Kod `409` z `mfa/verify` | Także gdy ziarno MFA jest nieczytelne (BE-375); osobny kod błędu dopiero w FE-207 (do tego czasu aplikacja pokazuje ogólny komunikat „skontaktuj się z administratorem”) |

**Zmiana klucza podpisu JWT (BE-385, V166):** przy zmianie odcisku klucza publicznego serwer przy starcie unieważnia **wszystkie** wiersze `refresh_token`. Dla aplikacji oznacza to: pierwszy `refresh` po wdrożeniu ze zmienionym kluczem kończy się 401, a access sprzed zmiany jest odrzucany przez podpis. Wymaganie wobec aplikacji — ADR-22, MOB-006.

### 2.2 Telefonia i Twilio

- `GET /api/telephony/voice-token` (`TwilioVoiceController`): `VoiceGrant` z `outgoingApplicationSid` i `incomingAllow`, identity zawsze `agent-{userId}`, TTL 3600 s. **Brak `platform`, brak `push_credential_sid`, brak rozróżnienia urządzeń.**
- `tenant_twilio_config`: konta Twilio per tenant (`account_sid`, `auth_token`, `api_key_sid/secret`, `twiml_app_sid`, numer) z fallbackiem globalnym. **Brak Push Credential SID.**
- Przychodzące: routing ustawia kontakt `ASSIGNED` i wysyła `CONTACT_ASSIGNED` **tylko WebSocketem** (unicast `/topic/user/{id}/events`; od BE-235 przypisane `CALL_INCOMING` też idzie unicastem, a `CALL_INCOMING` bez `agentId` tylko do supervisorów). Twilio dzwoni do `client:agent-{id}` dopiero **po** `POST /api/telephony/calls/{id}/answer` (`TwilioTelephonyAdapter.answerCall` → `dialAgentIntoConference`), a SDK w przeglądarce auto-akceptuje. Telefon w tle nie dostanie więc żadnego sygnału.
- `dialAgentIntoConference` ustawia kontakt `ACTIVE` w chwili **utworzenia** nogi agenta (nie po odebraniu); noga agenta nie ma status callbacku.
- `ContactAssignmentMonitor`: `ASSIGNED` starsze niż 15 s → 3 ponowienia WS → powrót do `QUEUED`.
- Rozłączenie klienta przed odebraniem anuluje nogę agenta (`agentCallSid`) — nadaje się do anulowania dzwonienia na telefonie.
- Web (`frontend/src/app/features/agent/services/softphone.service.ts`, `handleIncomingCall`) **odrzuca** przychodzącą nogę Twilio, gdy nie ma sesji w UI. Przy wspólnej identity karta web mogłaby odrzucić połączenie przeznaczone dla telefonu.
- `client:agent-{uuid}` jest budowane i parsowane w kilku miejscach `TwilioTelephonyAdapter` (dial, transfer, TwiML `<Client>`, `UUID.fromString` po prefiksie) oraz identity web w `TwilioVoiceController`.
- Statusy `BUSY` po odebraniu i `AFTER_CONTACT` po rozłączeniu ustawia **klient webowy** (`call-lifecycle.service.ts`). Serwer robi to tylko dla części ścieżek dialera (`DialerCallbackHandlerImpl`).
- Outbound ad hoc (`POST /api/telephony/calls/outbound`) dzwoni najpierw do klienta; agent dołącza po webhooku `in-progress`. Kontroler nie przekazuje `customerId` i nie przechodzi przez bramkę `AgentGate` (wyłączność głosową), w przeciwieństwie do dialera.

### 2.3 Obecność i routing

- `AgentPresenceRegistry` + `AgentPresenceSweeper`: obecność = żywa sesja WS (`/app/ping` co 30 s, TTL 90 s). Po 90 s bez sygnału `AVAILABLE/BREAK/AFTER_CONTACT` → `OFFLINE`; `BUSY` bez rozmowy po 10 min. **Uśpiona aplikacja mobilna traci WS w kilka sekund, więc agent zostałby wylogowany z kolejki po ok. 90 s.**
- Routing bierze agentów po statusie `AVAILABLE` i przydziela też kontakty EMAIL/SOCIAL — aplikacja MVP ich nie obsłuży.
- `PATCH /api/users/me/status` dopuszcza `AVAILABLE, BUSY, BREAK, AFTER_CONTACT` (nie `OFFLINE`).
- Sesje są zamykane i unieważniane przy `SessionCloseReason`: `LOGOUT`, `DEACTIVATED`, `ROLE_CHANGED`, `PASSWORD_RESET`, `MFA_RESET`, `PASSWORD_CHANGED` (zostaje bieżące urządzenie), `TENANT_DEACTIVATED` (także zawieszony tenant, BE-256) — te same miejsca muszą unieważnić urządzenie. **Ścieżki bez `SessionCloseReason`:** unieważnienie wszystkich refresh tokenów przy starcie po zmianie klucza JWT (BE-385, czysty SQL), wygaśnięcie TTL i `RefreshTokenCleanupJob`. Dlatego ważność urządzenia nie może opierać się wyłącznie na hakach `SessionCloseReason` — patrz ADR-18/BE-350 (ważność wyprowadzana z żywej rodziny refresh).
- Subskrypcje STOMP agenta (BE-229, BE-235): `/topic/user/{id}/events` i `/topic/tenant/{id}/queue` (snapshot kolejki, MVP go nie potrzebuje); `/topic/tenant/{id}/agents` i `/supervisor` tylko dla supervisora/admina. Zdarzenia z polami czasu mają `Instant` jako ISO-8601 (BE-280).

---

## 3. Luka API i zdarzeń

Legenda: ✅ jest, ⚠️ jest, wymaga zmiany, ❌ brak.

| Funkcja | Istniejące | Stan | Do zrobienia |
|---|---|---|---|
| Organizacja po e-mailu | `POST /api/public/tenants-by-email` | ✅ | — |
| Login, refresh, logout | `/api/auth/*` | ⚠️ | MFA i wymuszona zmiana hasła egzekwowane (BE-347 ✅, §2.1); do zrobienia: logout i każde unieważnienie sesji (także zmiana klucza JWT) unieważnia urządzenie (BE-350) |
| Profil i status | `GET /api/users/me`, `PATCH /api/users/me/status` | ✅ | — |
| Zdarzenia na żywo | `/ws-native`, `/topic/user/{id}/events`: `AGENT_STATUS_CHANGED`, `CONTACT_ASSIGNED`, `CALL_INCOMING/OUTBOUND/HANGUP`; `/app/ping`; CONNECT z tokenem `pending` odrzucany (`AUTH_INCOMPLETE`) | ✅ | tylko dla aplikacji na pierwszym planie; `Origin` do sprawdzenia |
| Rejestracja urządzenia | — | ❌ | `PUT /api/agent/me/mobile-devices/{installationId}`, `DELETE ...` |
| Wybór kanału głosowego | — | ❌ | `GET/PUT /api/agent/me/voice-endpoint` (`WEB`/`MOBILE`), zdarzenie WS `VOICE_ENDPOINT_CHANGED` |
| Token Voice mobilny | `GET /api/telephony/voice-token` | ❌ | `POST /api/telephony/voice-token/mobile` (`installationId`, platforma) z `push_credential_sid`, identity urządzenia, bez grantu outgoing |
| Dzwonienie przy przydziale | `CONTACT_ASSIGNED` (WS) | ❌ | ring-first: noga agenta przy przydziale + status callback (ADR-17) |
| Odbierz / odrzuć | `POST /calls/{id}/answer` | ⚠️ | dla MOBILE sterowane callbackiem nogi agenta; odrzucenie/brak odpowiedzi → zwolnienie kontaktu z wykluczeniem (`ReleaseExclusionStore`) |
| Rozłącz, hold, wycisz | `POST /calls/{id}/hangup\|hold\|mute` | ✅ | — (kontrola własności: `CallAccessGuard`, BE-361 ✅) |
| Stan po restarcie | `GET /api/agent/me/active-contacts`, `assigned-contact` | ✅ | — (obejmuje zaległy ACW) |
| Wyszukiwanie i karta klienta | `GET /api/customers?q=`, `/lookup`, `GET /api/contacts/customer/{customerId}` ✅; `GET /api/customers/{id}` tylko `ADMIN`/`SUPERVISOR` ⚠️ | ⚠️ | `GET /{id}` dla `AGENT` z DTO karty (BE-363, w realizacji) |
| Połączenie do klienta | `POST /api/telephony/calls/outbound` | ⚠️ | bramka `AgentGate`, użycie `customerId`, noga agenta od razu dla MOBILE, nagłówek idempotencji |
| Rekordy MANUAL: lista i dzwoń | `GET /api/dialer/manual/records`, `POST /api/dialer/manual/call` | ✅ | paginacja (lista zwraca wszystko); ścieżka MOBILE jak wyżej |
| Pomiń rekord | — | ❌ | `POST /api/dialer/records/{recordId}/skip` (powód) |
| PROGRESSIVE: dzwoń/pomiń | dialer dzwoni automatycznie | ❌ | oferta preview dla agenta MOBILE (ADR-20; od 2026-12-31 dialer dzwoni automatycznie, BE-433 ✅, oferta do decyzji): `GET /api/agent/me/dial-offer`, `POST .../accept`, `.../skip`, WS `DIAL_OFFER`/`DIAL_OFFER_EXPIRED` |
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

### ADR-16: React Native + Expo (development build) + Twilio Voice React Native SDK 1.9.x

**Decyzja:** Expo z config pluginem (prebuild, bez commitowania katalogów `android/`, `ios/`), TypeScript, `@twilio/voice-react-native-sdk` przypięty do **1.9.x (dokładna wersja, bez zakresu `^`)** + natywna łatka (ADR-24). Bez linii `2.0.0-preview` (porzucona).

**Zmiana decyzji (właściciel, 2026-12-22):** pierwotnie 1.8.x; po ocenie w spike'u (§19.5) migracja na 1.9.x z łatką. Powody: 1.9.0 to utrzymywana linia, a Expo 58 wymaga 1.9.0+; naprawa zimnego startu (usługa FCM czeka na związany `VoiceService`; moduł TurboModule / New Architecture); kod dzwonka bez zmian względem 1.8.2, więc łatka (ADR-24) zostaje, a jej port wymagał tylko drobnych zmian (2 fragmenty w `VoiceApplicationProxy`); łatka sprawdzona na 1.9.0 na S24. Znany problem 1.9.0: build release z R8 wywala aplikację przy pierwszym połączeniu przychodzącym → reguły keep dla SDK albo wyłączona minifikacja SDK i test buildu release przed pilotażem (R36-19, MOB-019, MOB-020). Zmiany zachowania 1.9.0, które aplikacja musi obsłużyć: `notificationTapped` tylko gdy aplikacja staje się widoczna (przy anulowaniu wcześniej: `Cancelled`); na Androidzie `InvalidStateError` zamiast `InvalidArgumentError`; `CallInvite.reject()` kończy się odrzuceniem obietnicy, gdy nie ma natywnego zaproszenia; `AudioDevice.select()` kończy się odrzuceniem, gdy żadne urządzenie nie pasuje; „Odbierz” z powiadomienia idzie przez aktywność pośredniczącą (trampoline); opcje pluginu Expo `launcherWindowFlags` / `launcherPermissionPrompt` (domyślnie `true`; patrz MOB-024). Publiczne API TS bez zmian.

**Zmiana wersji Expo (właściciel, 2026-12-24, MOB-004):** szkielet `mobile/` powstał na **Expo 58.1.5 / React Native 0.88.2 / React 19.3.0** (compileSdk 37, targetSdk 36, minSdk 24) zamiast Expo 57, na którym robiono spike W0. Powód: SDK 1.9.0 ma zweryfikowany build z Expo 52–58 (README paczki), a Expo 58 jest już bieżącą linią; Expo 59 / RN 0.89 psuje build SDK Twilio na Androidzie, więc nie przechodzimy wyżej. Zastrzeżenie: weryfikacja Twilio jest tylko deklaracją z README, a SDK nie jest jeszcze podpięty. **Pierwszy build z SDK w MOB-010 jest bramką** (RN 0.88, compileSdk 37, `libc++_shared`/`pickFirst`, New Architecture) i wymaga powtórzenia podzbioru testów MOB-026 na Expo 58 (§19.8).

**Fakty sprawdzone w paczce i dokumentacji (2026-12-12; wtedy najnowsza wersja 1.8.2, 1.9.0 ukazała się 2026-12-17):** najnowsza wersja 1.8.2; od 1.8.0 config plugin Expo i New Architecture; zweryfikowane Expo SDK 52–57 (RN 0.76.9–0.86.3), bare RN 0.83.6; Expo Go nieobsługiwane; `voice.register(token)`; Android: SDK dostarcza własny `VoiceFirebaseMessagingService` (przy własnym serwisie FCM trzeba go wyłączyć i przekazywać przez `voice.handleFirebaseMessage`); `minSdk` 24; plugin wymaga `android.googleServicesFile`. (Fakty dla iOS: §18.)

**Ważne:** SDK 1.8 i 1.9.0 na Androidzie **nie używa `ConnectionService`/Telecom** (brak odwołań w źródłach); robi powiadomienie pełnoekranowe + foreground service (`microphone`). MVP przyjmuje mechanizm SDK; `ConnectionService` oznaczałby własny moduł natywny (pytanie otwarte Q-2).

### ADR-17: Ring-first dla agenta mobilnego — dzwoni noga Twilio, nie własny push

**Decyzja:** gdy kanał głosowy agenta to `MOBILE`, backend tworzy nogę `client:<identity>` **w chwili przydziału** (ten sam TwiML konferencji co dziś). Push (FCM) wysyła Twilio; powiadomienie połączenia obsługuje SDK. Stan prowadzi **status callback nogi agenta**:

| Zdarzenie | Skutek na serwerze |
|---|---|
| `ringing` | stan `RINGING`; monitor przydziałów pomija kontakt |
| `answered` | `assignAgent`, `ASSIGNED→ACTIVE`, status agenta `BUSY` |
| `no-answer` / `busy` / `failed` / odrzucone | kontakt do `QUEUED` z wykluczeniem agenta, agent → `BREAK` (ochrona przed pętlą) |
| klient rozłączył | istniejące anulowanie `agentCallSid` (telefon przestaje dzwonić) |
| koniec rozmowy | status agenta `AFTER_CONTACT` |

**Dlaczego:** aplikacja po odebraniu z zablokowanego ekranu nie musi mieć ważnego JWT ani działającego JS, żeby rozmowa się zestawiła. **Odrzucone:** własny push → `POST /answer` → dopiero połączenie Twilio.

Ścieżka `WEB` pozostaje bez zmian. Dane do ekranu połączenia idą jako parametry `client:` (`contactId`, etykieta) i `customParameters` zaproszenia.

**Potwierdzone w spike'u W0 (BE-349, S24, 2026-12-20…22; szczegóły §19):**
- `ringing` oznacza, że telefon **dostał zaproszenie**. Po „Wymuś zatrzymanie” Twilio wysyła tylko `initiated` → `no-answer` (po ok. 20 s), bez `ringing`. Reguła dla ring-first (BE-356/BE-400): brak `ringing` w ciągu ok. 5 s od utworzenia nogi = telefon nieosiągalny → nie czekać na limit dzwonienia, skierować kontakt dalej, agent nie jest gotowy, widoczne dla supervisora.
- Mapowanie callbacków nogi agenta: odebrane → `completed` (sip 200); brak odpowiedzi → `no-answer` (487); odrzucone na telefonie → **`busy` (600)**, więc `busy` na nodze agenta = „odrzucone przez agenta”; anulowane przez serwer / rozłączenie klienta → `canceled` (487). Aplikacja nie odróżnia anulowania od braku odpowiedzi (oba to błąd 31008) — rozróżnia tylko backend.
- Zakończenie **odebranej** nogi: REST `Status=canceled` po odebraniu nie ma skutku, trzeba `Status=completed`; wyścig anulowania z odebraniem musi być obsłużony (BE-356).
- Czas od utworzenia nogi do `ringing`: 1,1–2,6 s w stanach: pierwszy plan, tło, zablokowany ekran, ubity proces, wymuszony głęboki Doze, dane komórkowe. Od odebrania do `connected`: 0,6–0,9 s.
- **Brak zarejestrowanego urządzenia dla identity** (np. po `voice.unregister` ze świeżym tokenem): od razu `no-answer` z SIP **480**, w czasie poniżej 1 s, bez `ringing`. **Zarejestrowany, ale nieosiągalny telefon** („Wymuś zatrzymanie”, brak pusha): bez `ringing`, `no-answer` po ok. 20 s z SIP 487. Oba przypadki mają skończyć w tej samej obsłudze (kontakt dalej, agent niegotowy, BE-400); przypadek 480 można obsłużyć natychmiast, bez czekania na okno 5 s.
- Połączenie przychodzące działa z **wygasłym** tokenem dostępowym (liczy się tylko żywa rejestracja); token jest potrzebny do `register()` i połączeń wychodzących z aplikacji.
- Nie działa (do rozwiązania w aplikacji): dzwonek SDK — ADR-24. Poza zasięgiem aplikacji: Nie przeszkadzać (R36-17), „Wymuś zatrzymanie” (R36-01), utrata sieci w trakcie rozmowy (ADR-23).

### ADR-18: Jeden aktywny kanał głosowy i osobna identity per urządzenie

**Decyzja:**
- Kanał `WEB` albo `MOBILE` przechowywany po stronie serwera (`app_user.voice_endpoint`). Ostatnie świadome przejęcie wygrywa (przycisk „Odbieraj na tym urządzeniu”); zmiana w trakcie rozmowy = 409.
- Identity mobilna: `agent_<userId bez myślników>_<8 znaków instalacji>`; web zostaje `agent-{userId}`. Serwer dzwoni wyłącznie do identity aktywnego urządzenia.
- Jedno aktywne urządzenie mobilne na agenta; nowe logowanie unieważnia poprzednie.
- Urządzenie jest **ważne tylko wtedy, gdy jego rodzina refresh tokenów (`auth_session_id` = `sid`) ma co najmniej jeden nieunieważniony i niewygasły wiersz `refresh_token`**; warunek sprawdzany przy odczycie (token Voice, obecność, wybór celu połączenia), a haki `SessionCloseReason` dodatkowo ustawiają `revoked_at` i przełączają `voice_endpoint` na `WEB`. Powód: unieważnienie wszystkich refresh tokenów przy zmianie klucza JWT (BE-385), wygaśnięcie TTL i czyszczenie tokenów nie przechodzą przez `SessionCloseReason`, a bez tego telefon po takim zdarzeniu nadal byłby celem dzwonienia.
- Wszystkie miejsca budujące/parsujące `client:...` przechodzą przez jeden `AgentVoiceAddressResolver`.

**Dlaczego:** Twilio dzwoni na wszystkie rejestracje tej samej identity (limit 10), web odrzuca połączenie bez sesji, a wiązania push żyją do roku i nie ma API do ich usunięcia poza `unregister()` z SDK (telefon po zdalnym wylogowaniu nadal by dzwonił). Dokumentacja Twilio dopuszcza w identity tylko znaki alfanumeryczne i `_` (obecne `agent-{uuid}` z myślnikami działa, ale nie należy tego powielać).

W web przy kanale `MOBILE`: baner „Rozmowy trafiają na telefon”, bez dzwonka i przycisku „Odbierz” dla kontaktów PHONE.

### ADR-19: Obecność mobilna oparta na rejestracji urządzenia; tylko głos

**Decyzja:**
- Dla `MOBILE` sweeper nie wymaga sesji WS: agent jest obecny, gdy ma nieunieważnione urządzenie z ważną sesją i `last_seen_at` młodsze niż `agent.presence.mobile-max-silence` (propozycja 8 h).
- Aplikacja odnawia `last_seen_at` przy każdym przejściu na pierwszy plan.
- Jedno nieodebrane połączenie → `BREAK` (ADR-17) — to właściwy test osiągalności.
- Routing nie przydziela agentowi `MOBILE` kontaktów asynchronicznych (EMAIL/SOCIAL).
- Przejścia `BUSY`/`AFTER_CONTACT` wykonuje serwer; po dyspozycji aplikacja ustawia `AVAILABLE` jak web. **Decyzja właściciela 2026-12-28 (BE-359 ✅):** po rozmowie na telefonie serwer ustawia `AFTER_CONTACT`, a po `tenant.mobile_after_contact_seconds` (per tenant, domyślnie 30 s, 0–600 s, 0 = od razu) sam przywraca `AVAILABLE`; ręczna zmiana statusu wcześniej anuluje powrót, dyspozycja zostaje zaległa w `active-contacts`. Dziś dotyczy ring-first z kolejki i dialera; połączenia ręczne i oddzwonienia po BE-360 / BE-433.

**Odrzucone:** cichy push jako heartbeat (FCM o normalnym priorytecie i Doze nie gwarantują dostarczenia); wydłużenie karencji dla wszystkich (psuje BE-210 w web).

### ADR-20: Na kanale MOBILE każde połączenie wychodzące inicjuje agent

> **2026-12-31 (decyzja właściciela, BE-433 ✅): zastąpione dla dialera progresywnego i oddzwonień.** Obie ścieżki dzwonią na telefon agenta `MOBILE` automatycznie (ring-first): po braku odpowiedzi lub odrzuceniu `BREAK` i przejęcie przez innego wolnego agenta (`WEB` lub `MOBILE`); gdy nikogo nie ma, klient jest rozłączany, próba się nie liczy, oddzwonienie wraca na listę (limit 3, potem `FAILED`); klient, który odebrał pierwszy, słyszy muzykę przez czas dzwonienia agenta. Punkty o `PROGRESSIVE` i `ScheduledCallbackExecutor` poniżej mają wartość historyczną; połączenia ręczne bez zmian. Zakres BE-365 i BE-366 skorygowany w `TASKS-BACKEND.md`.

**Decyzja:**
- Po „Zadzwoń” backend dzwoni do klienta i **równolegle** tworzy nogę agenta (aplikacja na pierwszym planie auto-akceptuje zaproszenie z `intent=outbound`). Agent czeka w konferencji; klient po odebraniu nie słyszy ciszy. Brak odpowiedzi klienta → anulowanie nogi agenta.
- `PROGRESSIVE`: dialer nie dzwoni sam do agenta `MOBILE`. Tworzy **ofertę** (rezerwacja rekordu z TTL, np. 30 s): „Dzwoń” / „Pomiń”. Oferty tylko dla aplikacji na pierwszym planie (żywa sesja WS).
- `ScheduledCallbackExecutor` nie dzwoni automatycznie dla agenta `MOBILE`; callback zostaje `PENDING`, telefon ma lokalne przypomnienie.

**Dlaczego:** automatyczne wybieranie + wybudzanie telefonu pushem po odebraniu przez klienta dałoby ciche połączenia (ryzyko prawne i jakościowe). Dzięki tej regule MVP nie potrzebuje własnego kanału push. **Przegląd po decyzji „tylko Android” (2026-12-20):** uzasadnienie reguły (agent inicjuje każde wychodzące; brak auto-dial z wybudzaniem pushem; oferta preview zamiast progressive; callback bez automatu) jest niezależne od platformy i zostaje. Odpada wyłącznie argument CallKit. Mechanizm „auto-akceptacja nogi agenta na pierwszym planie” zostaje jako domyślny, bo korzysta z tej samej ścieżki co ring-first (BE-356) i nie wymaga nowej trasy TwiML. Do sprawdzenia w MOB-002 na Androidzie: czy zaproszenie auto-akceptowane na pierwszym planie nie pokazuje pełnoekranowego powiadomienia ani nie dubluje dzwonka; alternatywa to `voice.connect()` przez TwiML App (osobna ścieżka w backendzie, dziś nieużywana).

**Wynik MOB-002 (2026-12-21, S24): ADR-20 zostaje.** Auto-akceptacja nogi `intent=outbound` na pierwszym planie: `accept()` w JS 4 ms po zaproszeniu, `connected` po 0,77 s, bez heads-up i bez pełnego ekranu. `voice.connect()` działa (`connected` po 1,07 s), ale omija backend (brak `Idempotency-Key` i rekordu próby przed połączeniem, routing przeniesiony do TwiML App) — niepotrzebne. Luki podejścia „auto-akceptacja w JS”, które musi domknąć produkcja (MOB-022): zaproszenie odebrane w tle nie jest akceptowane po powrocie aplikacji (deduplikacja), przy zimnym starcie `AppState` nie jest jeszcze `active`, możliwe podwójne `accept()` przy synchronizacji; po stronie natywnej SDK nadal uruchamia dzwonek przy `intent=outbound` (jedna wibracja przy każdym wychodzącym) — dlatego auto-akceptacja i pominięcie dzwonka dla `intent=outbound` mają być zrobione natywnie, w tej samej łatce co dzwonek (ADR-24).

### ADR-21: Push Credential per konto Twilio tenanta, zakładane przez platformę

**Problem:** Push Credential należy do konta Twilio, a klucz FCM należy do wydawcy aplikacji (jedna aplikacja dla wszystkich tenantów).

**Decyzja:** platforma przechowuje sekrety wydawcy (secret store / env, nigdy w repo) i przez API (Credentials) zakłada w koncie każdego tenanta poświadczenie FCM v1 (JSON service account projektu Firebase). SID trafia do `tenant_twilio_config`. Przy zmianie klucza poświadczenie jest **aktualizowane, nie usuwane** (usunięcie kasuje rejestracje). Bez poświadczeń aplikacja mobilna jest dla tenanta wyłączona z czytelnym błędem.

**Do potwierdzenia w spike'u:** endpoint i format dla FCM v1 (dokumentacja Notify jest wycofana i opisuje tylko klucz serwera; przewodnik Android wskazuje wklejenie całego JSON), regiony inne niż US1, czy właściciel konta tenanta może odczytać klucz prywatny (Q-7).

**Odrzucone:** jedno konto Twilio platformy dla mobile (łamie rozliczanie i izolację per tenant); osobna aplikacja per tenant.

### ADR-22: Sesja mobilna

Istniejące `/api/auth/*`. Refresh token w Keychain / Android Keystore (`expo-secure-store`), access w pamięci, pojedynczy lot odświeżania (rotacja!). `POST /api/auth/logout` + `voice.unregister` + unieważnienie urządzenia. Unieważnienie sesji na serwerze (`SessionCloseReason`) zawsze unieważnia urządzenie, więc telefon przestaje być celem. TTL refresh dla urządzeń mobilnych: Q-3.

**Odrzucony refresh (BE-385 i inne unieważnienia):** gdy `refresh` kończy się 401 `invalid-token` albo 403 `account-disabled`, aplikacja kończy sesję: czyści Keychain/Keystore i pamięć (access, dane klientów), wraca na ekran logowania z komunikatem „sesja wygasła, zaloguj się ponownie” i na ile to możliwe bez ważnego JWT czyści lokalną rejestrację Voice (`voice.unregister` z ostatnim znanym tokenem Voice, jeśli jeszcze ważny — TTL 3600 s; w przeciwnym razie tylko stan lokalny i wyłączenie obsługi pushy). Zdalnego `DELETE` urządzenia i `/logout` nie da się wykonać bez ważnego access, dlatego **serwer jest źródłem prawdy**: urządzenie z martwą rodziną refresh jest nieważne (ADR-18), więc telefon przestaje być celem dzwonienia nawet wtedy, gdy lokalne wyrejestrowanie się nie powiodło. Błąd sieci lub 5xx przy refresh nie kończy sesji (R36-10). **Wynik spike'u W0 (2026-12-22, `voice.unregister`):** z **wygasłym** tokenem dostępowym SDK zgłasza `unregistered` (sukces), ale powiązanie pusha zostaje — telefon nadal dzwonił; ze **świeżym** tokenem wyrejestrowanie działa (kolejne połączenie: bez `ringing`, natychmiastowe `no-answer`, SIP 480, poniżej 1 s). Skutki: (a) świadome wylogowanie (MOB-010 pkt 7) pobiera świeży token Voice tuż przed `unregister`; (b) po odrzuconym refresh `unregister` nie zadziała, więc polegamy na ADR-18 (identity per urządzenie, serwer dzwoni tylko na aktywne urządzenie), a aplikacja bez sesji odrzuca / ignoruje przychodzące zaproszenia (jak klient web; kryterium w MOB-010); (c) zdarzenia sukcesu z `unregister` nie wolno traktować jako dowodu wyrejestrowania.

### ADR-23: Utrata nogi agenta mobilnego w trakcie rozmowy

**Problem (spike W0, MOB-002 Q2, R36-09):** przy długiej utracie sieci aplikacja poddaje się po ok. 25 s (błąd 31530), a Twilio kończy nogę agenta dopiero po ok. 63–65 s jako zwykłe `completed` (sip 200). Agent ma `endConferenceOnExit=true`, więc konferencja się kończy i klient po ok. 65 s ciszy zostaje rozłączony. Nic w callbackach ani w powodzie końca konferencji nie odróżnia tego od rozłączenia przez agenta. Krótsze zakłócenia są bezpieczne: przełączenie Wi-Fi → dane komórkowe i przerwa 10 s nie przerywają rozmowy.

**Decyzja właściciela (2026-12-21, kierunek na bramkę MOB-003):** dla nóg agenta mobilnego backend sam wykrywa utraconego agenta (heartbeat STOMP na `/ws-native` w czasie aktywnej rozmowy), po N sekundach zdejmuje nogę agenta i zajmuje się klientem (komunikat i powrót do kolejki albo callback) zamiast pozwolić Twilio odciąć klienta. Po odzyskaniu sieci aplikacja zgłasza kod błędu `disconnected`, żeby próbę poprawnie sklasyfikować.

**Skutki:** noga agenta `MOBILE` nie może mieć `endConferenceOnExit=true` (zdjęcie nogi przez backend kończyłoby konferencję, zanim klient dostanie komunikat); zwykłe rozłączenie przez agenta musi kończyć rozmowę jawnie po stronie backendu (propozycja, do potwierdzenia w BE-399). Heartbeat musi działać także, gdy aplikacja jest w tle w trakcie rozmowy (foreground service SDK utrzymuje proces — do zmierzenia).

**Decyzje właściciela 2026-12-22 (ZATWIERDZONE, zamykają Q-16 i Q-17):**
- **N = 30 s** (Q-16): backend uznaje agenta mobilnego za utraconego, gdy przez 30 s nie ma heartbeatu na `/ws-native` (i/lub Twilio zgłasza nogę agenta jako `reconnecting` / utraconą), po czym zdejmuje nogę agenta. Uzasadnienie: aplikacja sama poddaje się po ok. 25 s (31530), a przerwy do 10 s rozmowa przeżywa (spike W0). Wartość jest właściwością konfiguracyjną, domyślnie 30 s.
- **Komunikat dla klienta** (Q-17a): krótki komunikat głosowy „Przepraszamy, połączenie z konsultantem zostało przerwane. Łączymy z kolejnym wolnym konsultantem.” (konfigurowalny per tenant, jeśli istniejący mechanizm komunikatów na to pozwala; inaczej tekst domyślny, gotowy na i18n).
- **Powrót do kolejki z priorytetem** (Q-17b): klient wraca do kolejki na jej początek (priorytet), a gdy długo nikt nie jest dostępny, działa zwykła obsługa przepełnienia kolejki (bez osobnej ścieżki callbacku).
- **Skutek uboczny zaakceptowany:** noga agenta `MOBILE` nie ma `endConferenceOnExit=true` (inaczej zdjęcie utraconej nogi kończyłoby konferencję, zanim klient usłyszy komunikat). Konsekwencja: przy zwykłym rozłączeniu przez agenta mobilnego backend kończy rozmowę jawnie (noga klienta), np. w callbacku statusu `completed` nogi agenta, gdy kontakt nie jest w przepływie „utracony agent” (BE-399). Agenci `WEB` zostają bez zmian.

**Status:** zatwierdzone (2026-12-22); Q-16 i Q-17 zamknięte (historia pytań w §14). Tickety: BE-399 (backend), MOB-025 (aplikacja).

### ADR-24: Dzwonek połączenia przychodzącego — natywna łatka SDK Twilio

**Problem (spike W0, MOB-002; potwierdzone na 1.9.0):** SDK 1.8.2 i 1.9.0 na Androidzie nie dają użytecznego dzwonka (kod dzwonka identyczny; łatka dotyczy teraz 1.9.x, sprawdzona na 1.9.0 na S24, §19.5). Kanał powiadomienia ma dźwięk `silent`; właściwy dzwonek to `SoundPool` z `USAGE_VOICE_COMMUNICATION` odtwarzany po `AudioSwitch.activate()` (słuchawka, tryb rozmowy), a SDK zatrzymuje go, gdy pełnoekranowa intencja otwiera aktywność. Właściciel słyszał „jeden sygnał”, bez wibracji, także w słuchawce.

**Decyzja (sprawdzona na S24, testy R3–R5 na słuch: tło, zablokowany ekran, ubity proces):** natywna łatka SDK przez `patch-package` — klasa dzwonka odtwarza domyślny dzwonek telefonu (`MediaPlayer`, `USAGE_NOTIFICATION_RINGTONE`, w pętli) z powtarzaną wibracją (`VibrationAttributes.USAGE_RINGTONE`), zgodnie z trybem dzwonka (normalny / wibracje / cichy), bez omijania „Nie przeszkadzać”; `AudioSwitch.activate()` przeniesione z `incomingCall` do akceptacji; dzwonek nie jest zatrzymywany przez ścieżkę pełnoekranową/dotknięcia powiadomienia; zatrzymanie przy odebraniu, odrzuceniu, anulowaniu, błędzie połączenia i zniszczeniu serwisu; bezpiecznik 120 s. Dwukierunkowe audio po odebraniu działa. Musi to być kod natywny, bo przy ubitej aplikacji JS nie startuje.

**Wymagania produkcyjne ponad spike:** (1) nie uruchamiać dzwonka dla zaproszeń `intent=outbound` (R6: jedna wibracja przy każdym auto-akceptowanym wychodzącym); (2) przycisk głośności/zasilania wycisza dzwonek (jak w systemowej aplikacji telefonu); (3) Android 15+/17 „AudioHardening” odmawia audio focus aplikacji w tle (zapytanie zwraca 0), ale odtwarzanie działa — nie traktować odmowy focusu jako błędu; (4) przypięta dokładna wersja SDK 1.9.x, ponowna weryfikacja dzwonka po każdej aktualizacji (R36-16), rozważyć zgłoszenie do Twilio / PR; (5) zdarzenie `notificationTapped` bywa emitowane bez dotknięcia (na zablokowanym ekranie przy samej intencji pełnoekranowej) — nie opierać na nim logiki aplikacji. **Auto-akceptacja `intent=outbound` natywnie w tej samej łatce jest obowiązkowa** (test W6 na 1.9.0 + łatka: bez niej cichy błąd, §19.5). Ticket: MOB-021 (dzwonek), MOB-022 (auto-akceptacja wychodzących natywnie).

---

## 5. Model danych

Numery migracji nadać w dniu realizacji (stan `develop` f12c0010, 2026-12-20: ostatnia V166, następna V167; przed nadaniem numeru sprawdzić `origin/develop`, bo inne gałęzie dokładają migracje). Każde powiązanie = nowa, opisowa kolumna.

```
agent_mobile_device                      -- nowa, tenant-scoped
  device_id            uuid PK
  tenant_id            uuid NOT NULL FK tenant
  user_id              uuid NOT NULL FK app_user
  installation_id      uuid NOT NULL
  platform             varchar NOT NULL CHECK (IN 'ANDROID')   -- w v1 jedna wartość; iOS dołoży osobna migracja (§18)
  voice_identity       varchar NOT NULL
  auth_session_id      uuid              -- rodzina refresh tokenów (claim sid); ważność urządzenia wymaga żywej rodziny (ADR-18)
  app_version, os_version, device_model
  registered_at, last_seen_at, revoked_at, revoke_reason
  UNIQUE (tenant_id, installation_id, user_id)
  UNIQUE (tenant_id, user_id) WHERE revoked_at IS NULL
  RLS: ENABLE + FORCE, USING + WITH CHECK na app.current_tenant_id (wzór: V157 `tenant_voicebot_config`; testy RLS rolą bez `BYPASSRLS`, patrz R36-12)

app_user                 + voice_endpoint varchar NOT NULL DEFAULT 'WEB' CHECK (IN 'WEB','MOBILE')
                         + voice_endpoint_changed_at timestamptz
tenant_twilio_config     + push_credential_sid_fcm, push_credentials_provisioned_at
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
  src/
    app/                    # ekrany i nawigacja (expo-router)
    features/{auth,status,calls,customers,outbound,disposition}/
    services/{api,ws,voice,secure-store}/
    shared/{ui,i18n,models}/
  __tests__/  e2e/          # Jest + RNTL, Maestro
```

**Stan po MOB-004 (2026-12-24):** układ zrealizowany w uproszczonej formie (`config/app-variant.js`, `src/{app,features,services/{api,voice},shared/{config,i18n,models,ui}}`, `__tests__/`; `ws`, `secure-store` i pozostałe katalogi `features/` dojdą z kolejnymi ticketami); `app.config.ts` ma na razie warianty bez pluginu Twilio (MOB-010). Opis: `mobile/README.md`.

Logika SDK za interfejsem `VoiceClient` (mockowalna). Modele TS na start kopiowane z `frontend/src/app/core/models`; kontrakt WS pilnowany tymi samymi „golden” JSON-ami, których używają backend (`WebSocketEventGoldenJsonTest`) i web (`ws-golden-fixtures.ts`). `.gitignore`: `google-services.json`, `*.p8`, `*.p12`, `*.mobileprovision`, keystore. Commitlint: scope `mobile`.

### 6.2 Build i środowisko (developer na Linux)

- **Android:** lokalnie (Android Studio/SDK, JDK wymagany przez Gradle — inny niż JDK 25 backendu), fizyczny telefon do push.
- **iOS:** poza v1 (§18).
- Telefon musi widzieć backend i Twilio musi widzieć webhooki: publiczny HTTPS (ngrok/staging).

### 6.3 CI

W `ci.yml` job `mobile` z filtrem ścieżek `mobile/**`: `npm ci`, lint, `tsc --noEmit`, Jest, `expo-doctor` na ubuntu; build Android (APK) na ubuntu dla PR; wydania (AAB podpisany) ręcznie lub tagiem na ubuntu. Keystore i sekrety podpisywania w GitHub Secrets, nigdy w repozytorium.

### 6.4 Testy

- **Backend (najważniejsze):** integracyjne (Testcontainers) dla ring-first i tabeli zdarzeń z ADR-17, presence mobilnej, przełączania kanału, ofert dialera, skip, izolacji tenantów dla nowych tabel; wyścigi: podwójne odebranie, rozłączenie klienta w trakcie dzwonienia, callback executor vs „zadzwoń teraz”. Rozszerzyć `MockTelephonyAdapter` o zdarzenia nogi agenta. Regresja ścieżki WEB.
- **Aplikacja:** Jest + React Native Testing Library (auth/refresh, maszyna stanów połączenia z mockiem `VoiceClient`, dyspozycja).
- **E2E:** Maestro na emulatorze Android (bez prawdziwego push).
- **Ręczna macierz na urządzeniach (bramka wydania):** Android (co najmniej aktualna wersja systemu na Pixelu/Samsungu i telefon producenta z agresywnym oszczędzaniem baterii) × {pierwszy plan, tło, aplikacja zamknięta przesunięciem z listy ostatnich, po „Wymuś zatrzymanie”, zablokowany ekran, ekran wyłączony > 30 min (Doze), po restarcie telefonu} × {Wi-Fi, LTE, zmiana sieci, Bluetooth, trwająca rozmowa GSM, tryb Nie przeszkadzać, oszczędzanie baterii producenta}.

---

## 7. Graf zależności

Zależności wynikają z pól „Zależy od” w ticketach (stan 2026-12-20). Bramką jest MOB-003 (go/no-go po W0; od 2026-12-23 zaliczona warunkowo — W1–W2 mogły ruszać, a start W3 wymagał dodatkowo MOB-026, testu na drugim telefonie; **od 2026-12-24 MOB-026 ✅, bramka zaliczona w pełni, W3 może ruszać**); W5 i W6 są wzajemnie niezależne.

```
Bez zależności od spike'u (start przygotowawczy 2026-12-20): BE-363, BE-370, BE-371
Zrobione: DB-124, BE-347, FE-200 (MFA), BE-361 (własność połączeń), BE-373, BE-375; W0 na jednym telefonie: MOB-001, BE-348, BE-349, MOB-002 (2026-12-22)

W0: MOB-001 + BE-348 ─► BE-349 ─► MOB-002 ─► MOB-003 (bramka go/no-go)
                                                  │
        ┌─────────────────────────────────────────┼───────────────────────────┐
        ▼                                         ▼                           ▼
 W1 DB-125/126 ─► BE-350..354               W3 MOB-004 ─► MOB-005, MOB-006   DB-127 (W5), DB-128 (W6)
        │             (BE-354 ✅ ─► MOB-006)         │
        ▼                                         │   MOB-007 czekał też na BE-358 (✅ 2026-12-28)
 W2 BE-355..362, FE-201/202 ──────────────────────┤   MOB-008 czeka na BE-363
        │                                         ▼
        └────────────────────────────────► W4 MOB-010 (BE-352/353), MOB-011 (BE-356/357),
                                             MOB-012, MOB-013 (BE-360), MOB-014 (BE-362)

Nowe po spike'u W0 (2026-12-22): W2 BE-399 (po BE-356, BE-358) i BE-400 (po BE-356, BE-357) ─► FE-208 (po BE-400);
    W4 MOB-021 dzwonek (po MOB-004) ─► MOB-011 i MOB-022 (auto-akceptacja natywna) ─► MOB-013;
    MOB-024 prywatność ekranu blokady (po MOB-004) ─► MOB-011; MOB-023 gotowość: DND/pełny ekran/bateria (po MOB-007, MOB-010) ─► MOB-027 wskazówka o głośności dzwonka (po MOB-023) ─► MOB-014;
    MOB-025 utrata sieci w rozmowie (po MOB-012, MOB-007, BE-399); MOB-023 i MOB-025 ─► MOB-014

Nowe po BE-359 (2026-12-28): BE-359 ✅ + DB-135 ✅ (V176) ─► BE-360 (zależność spełniona); FE-219 ✅ 2026-12-29 (rozszerzony o czas pracy po rozmowie); MOB-011 obsługuje ekran po rozmowie i zdarzenia statusu;

Nowe po BE-358 (2026-12-28): BE-358 ✅ + DB-134 ✅ (V175) ─► MOB-029 ✅ (heartbeat z aplikacji, W4, 2026-12-28) ─► MOB-011; BE-365 i BE-399 po BE-358 ✅;

Nowe po BE-414 (2026-12-25): BE-414 ✅ (własny limit `tenants-by-email`) ─► MOB-010; pozostałości bez epiku: FE-209 (obsługa 429 w logowaniu web, po BE-414 ✅) i BE-415 (HMAC w kluczach limiterów, po BE-414 ✅ i BE-354 ✅);

Nowe po BE-354 (2026-12-24): twardy limit sesji mobilnej: DB-131 (W2, numer migracji w dniu realizacji, ≥ V177; V173 zajęła BE-406, V175 DB-134, V176 DB-135) ─► BE-405 (W7, po BE-354 ✅) ─► MOB-020; MOB-006 po BE-354 ✅;

W5: BE-364/367 (po DB-127) niezależnie od W4; BE-365/366 po BE-360 (W2) i BE-358;
    MOB-015/016 po MOB-013 (W4)
W6: BE-368/369, FE-203 (po DB-128); MOB-017 po MOB-008 (W3), BE-368, BE-370 ✅, BE-391 — bez zależności od W5
W7: MOB-018 (po MOB-009, MOB-013, BE-371); MOB-019 po MOB-014..018; MOB-020 po MOB-019, BE-372 i BE-405 (BE-405 po DB-131 i BE-354 ✅)
```

## 8. Fale wdrożenia

| Fala | Zawartość | Agenci | Kryterium wyjścia |
|---|---|---|---|
| **W0 — spike** | minimalna aplikacja Expo + SDK; ring-first z REST na `client:` do zamkniętej aplikacji na Androidzie; zakładanie Push Credential FCM przez API; Origin WS; zachowanie auto-akceptacji nogi na pierwszym planie; odrzucenie/no-answer callbacki; pełnoekranowe powiadomienie na aktualnym Androidzie | backend + mobile | telefon dzwoni w tle i przy blokadzie na aktualnym Androidzie i na telefonie producenta z agresywnym oszczędzaniem baterii (także po Doze); potwierdzone ADR-17/19/20. **Stan 2026-12-22:** S24 (Android 17) spełnione, z łatką dzwonka (ADR-24); **drugi telefon: brak — bramka MOB-003 otwarta** |
| **W1 — podstawy** | egzekwowanie MFA; `agent_mobile_device`, `voice_endpoint`, kolumny Twilio; rejestracja urządzeń, provisioning poświadczeń, token mobilny | db-schema-architect, backend | testy izolacji i unieważniania zielone |
| **W2 — telefonia** | resolver adresów; ring-first + callbacki; monitor przydziałów; presence i routing mobilny; serwerowe `BUSY`/`AFTER_CONTACT`; bramka i `customerId` w outbound; baner w web | backend, angular | pełny cykl na mocku; ścieżka WEB bez regresji |
| **W3 — aplikacja: fundament** | szkielet, CI, i18n, logowanie/MFA, status, WS, dyspozycja, wyszukiwarka i karta klienta | mobile, ui | działa na telefonie przeciw lokalnemu demo (od 2026-12-24 zamiast „emulator przeciw staging”: aplikacja nie ma staging, emulator x86_64 w CI, MOB-005); **MOB-004 ✅ 2026-12-24** |
| **W4 — połączenia** | rejestracja push, przychodzące, ekran rozmowy, outbound z karty klienta, odtwarzanie stanu | mobile, backend | macierz urządzeń dla rozmów |
| **W5 — wychodzące** | MANUAL dzwoń/pomiń, oferty PROGRESSIVE, callbacki „zadzwoń teraz”, przypomnienia lokalne | db, backend, mobile | testy wyścigów dialera |
| **W6 — SMS i e-mail** | model i API SMS, RODO/retencja, e-mail powiązany z klientem, ekrany | db, backend, mobile, angular (historia w web) | SMS dostarczony, widoczny w historii |
| **W7 — wydanie** | dostępność, crash reporting bez PII, `min version`, Google Play (closed testing → wydanie), dokumentacja | wszyscy | akceptacja w Google Play |

Pierwsze wydanie = W0–W7 (przychodzące w tle są w nim obowiązkowo). Jeśli trzeba wydać wcześniej, kandydatem do drugiego wydania jest tylko W6 lub część „progressive” z W5 — decyzja właściciela.

---

## 9. Ryzyka

| ID | Ryzyko | Wpływ | Mitygacja |
|---|---|---|---|
| R36-01 | Push nie dochodzi / opóźniony (Doze, tryby oszczędzania baterii producentów, „Wymuś zatrzymanie”) | krytyczny | spike; no-answer → re-kolejkowanie + `BREAK`; instrukcja dla agentów; metryka czasu do `ringing`. **Wynik W0 (S24):** czas do `ringing` 1,1–2,6 s także przy ubitym procesie i wymuszonym głębokim Doze; po „Wymuś zatrzymanie” telefon nie dzwoni i nie ma `ringing` (reguła ~5 s: BE-400, instrukcja: MOB-023, MOB-020). **Nie sprawdzone:** drugi telefon z agresywnym oszczędzaniem baterii, Samsung „uśpione aplikacje”, naturalny głęboki Doze — otwarte; **od 2026-12-23 w MOB-026 (warunek przed W3, bramka MOB-003 zaliczona warunkowo)**. Mitygacja po decyzji: backend (no-answer → re-kolejkowanie + `BREAK`, reguła ~5 s BE-400) nie zależy od telefonu i może powstawać; jeśli drugi telefon zawiedzie, poprawki w aplikacji / łatce / konfiguracji, a w razie braku niezawodnego dzwonienia w tle — decyzja produktowa o liście obsługiwanych urządzeń; ryzyko wciąż otwarte do MOB-026. **Status mitygacji po MOB-026 (2026-12-24, Xiaomi Redmi Note 14 Pro+, HyperOS 3.0, Android 16): sprawdzone** — telefon dzwoni (dzwonek + wibracja, pełny ekran) w pierwszym planie, w tle, na zablokowanym ekranie, po ubiciu procesu, przy wymuszonym głębokim Doze i w trybie ograniczonym HyperOS („Ogranicz aplikacje w tle”, Autostart wyłączony, domyślnie dla aplikacji z ADB; zimny start do ok. 6 s); nie dzwoni po „Wymuś zatrzymanie” (zgodnie z Androidem, BE-400). Decyzja właściciela: GO dla W3. **Ryzyko resztkowe (otwarte):** inni producenci niż Samsung i Xiaomi, naturalny głęboki Doze na odłączonym telefonie > 30 min (w teście tylko wymuszony `dumpsys deviceidle force-idle`), „Wymuś zatrzymanie” (instrukcja MOB-023 / MOB-020, wykrywanie BE-400), okno ~5 s „brak `ringing`” w BE-400 potwierdzone pomiarem na obu telefonach (`ringing` 1,0–2,6 s, §19.7) |
| R36-02 | Zmiana w ścieżce głosowej psuje agentów web (mocno testowany adapter) | krytyczny | gałąź tylko dla `MOBILE`, flaga per tenant, testy regresji |
| R36-03 | Własne konta Twilio tenantów bez poświadczeń lub z innym regionem | wysoki | provisioning automatyczny + status w panelu admina |
| R36-04 | ~~Wygaśnięcie certyfikatu VoIP / klucza APNs~~ — odłożone z iOS (§18); dla Androida klucz FCM (service account) według założenia nie wygasa sam (do potwierdzenia w BE-348), rotacja = aktualizacja poświadczenia (BE-351) | — | — |
| R36-05 | Zgubiony telefon z dostępem do danych klientów | wysoki | krótki access, zdalne unieważnienie (także przy zmianie klucza JWT), brak trwałego cache PII, MFA egzekwowane serwerowo (BE-347 ✅) dla kont z włączonym MFA; wymóg MFA dla wszystkich agentów mobilnych: Q-15 |
| R36-06 | Dane klienta na ekranie blokady i w payloadzie push (Twilio, Google) | średni (RODO) | domyślnie nazwa kolejki + zamaskowany numer (Q-4). **Wynik W0:** `MainActivity` SDK ma na stałe `FLAG_SHOW_WHEN_LOCKED`, więc podczas rozmowy cały interfejs aplikacji jest widoczny nad blokadą (potwierdzone zrzutem) — nad blokadą wolno pokazać wyłącznie ekran rozmowy; MOB-024 przed MOB-011 |
| R36-07 | Odrzucenie przez Google Play (deklaracje uprawnień, brak konta demo) | średni | §10, tenant demonstracyjny, deklaracje od razu |
| R36-08 | Aktualizacje Expo/RN przed SDK Twilio | średni | przypięte wersje, aktualizacja tylko w obrębie macierzy SDK |
| R36-09 | Utrata sieci / przełączenie LTE w rozmowie | wysoki (klient odcięty po ok. 65 s ciszy) | zdarzenia `reconnecting` SDK w UI. **Zmierzone w W0:** przełączenie Wi-Fi → dane i przerwa 10 s nie przerywają rozmowy; długa utrata: aplikacja poddaje się po ok. 25 s (31530), Twilio kończy nogę po ok. 63–65 s jako zwykłe `completed` 200, a `endConferenceOnExit=true` kończy konferencję — klient odcięty, nie do odróżnienia od rozłączenia przez agenta. **Decyzja właściciela 2026-12-21:** ADR-23 (wykrycie po stronie backendu przez heartbeat `/ws-native`, zdjęcie nogi po N s, obsługa klienta; po powrocie sieci aplikacja zgłasza kod `disconnected`); BE-399, MOB-025; **Decyzje 2026-12-22:** N = 30 s (konfigurowalne), komunikat „Przepraszamy, połączenie z konsultantem zostało przerwane. Łączymy z kolejnym wolnym konsultantem.”, powrót do kolejki z priorytetem; noga `MOBILE` bez `endConferenceOnExit=true`, zwykłe rozłączenie kończy rozmowę jawnie po stronie backendu (zob. ADR-23; Q-16, Q-17 zamknięte) |
| R36-10 | Rotacja refresh tokenu przerwana przy słabej sieci → wylogowanie w tle | średni | pojedynczy lot, ponowienia; tylko 401/403 z `refresh` kończy sesję, błąd sieci i 5xx nie; ewentualnie okno łaski po stronie serwera |
| R36-11 | SMS: koszty, rejestracja nadawcy, nadużycia | średni | limity per tenant/agent, zgoda z `GDPR_CONSENT`, audit log |
| R36-12 | Staging/prod na roli bazy bez superusera i bez `BYPASSRLS` (np. `cc_app` z `DEPLOYMENT.md` §18.1): żądania z ważnym tokenem dostają 401, bo odczyt `app_user` w `JwtAuthFilter` nie ma kontekstu tenanta (**BE-387**, ⬜). Dotyczy też logowania i `refresh` aplikacji | krytyczny dla stagingu pod rolą ograniczoną | do czasu BE-387 staging i prod na roli z uprawnieniem do obejścia RLS (jak compose) albo BE-387 przed W3; nowe tabele (DB-125/127/128) testować także rolą bez `BYPASSRLS` |
| R36-14 | Deklaracja `USE_FULL_SCREEN_INTENT` niezatwierdzona (domyślnie przyznawane tylko aplikacjom o podstawowej funkcji połączeń lub alarmu; dotyczy aplikacji celujących w Androida 14+) → brak pełnoekranowego powiadomienia na ekranie blokady | wysoki | zmierzyć w W0 na aktualnym Androidzie (`canUseFullScreenIntent`, zachowanie przy odmowie); deklaracja w W7; plan B: powiadomienie heads-up + instrukcja dla agenta. **Zmierzone w W0 (S24, Android 17):** po odmowie ekran się budzi, ale pojawia się tylko mała plakietka „Połączenie przychodzące” bez przycisków; odebranie wymagało odblokowania (właściciel odebrał po ok. 18 s). Aplikacja sprawdza `NotificationManager.canUseFullScreenIntent()` przy starcie i po wznowieniu i prowadzi agenta do ustawień (MOB-023) |
| R36-15 | Konto organizacji Google Play wymaga numeru D-U-N-S (do ok. 30 dni) i zgodności nazwy i adresu z profilem płatności | średni (blokuje W7) | złożyć wniosek o D-U-N-S od razu (§11), nie czekać na W7 |
| R36-16 | Łatka natywna SDK Twilio (dzwonek, ADR-24) to koszt utrzymania przy każdej aktualizacji SDK; zmiana zachowania `VoiceService` w nowej wersji może po cichu wyłączyć dzwonek (1.9.0 przebudował Androida; port łatki wymagał drobnych zmian, dzwonek sprawdzony na S24) | wysoki | SDK przypięte do dokładnej, sprawdzonej wersji 1.9.x (ADR-16), ponowna próba dzwonka na telefonach z bramki po każdej aktualizacji (część MOB-019), `patch-package` w `postinstall` z kontrolą w CI, rozważyć zgłoszenie do Twilio / PR; ocena SDK 1.9.0 zrobiona (§19.5) |
| R36-17 | „Nie przeszkadzać” (DND): agent nie dostaje dźwięku, wibracji ani włączenia ekranu, a Twilio nadal zgłasza `ringing` (test R7, S24) | wysoki | **decyzja właściciela 2026-12-22:** respektować DND, bez uprawnienia do omijania; aplikacja pokazuje wyraźne ostrzeżenie, gdy agent jest „dostępny” przy włączonym DND (MOB-023); brak odpowiedzi → kontakt wraca do kolejki, agent `BREAK` (BE-357, ADR-17), supervisor widzi przyczynę |
| R36-18 | Telefon nieosiągalny dla pushy: „Wymuś zatrzymanie”, brak sieci, wyłączona aplikacja — bez `ringing` | wysoki | reguła ~5 s bez `ringing` (BE-400): kontakt dalej, agent niegotowy, widoczny dla supervisora (FE-208); instrukcja w onboardingu (MOB-023, MOB-020); po ponownym otwarciu aplikacja dzwoni bez ponownej rejestracji |
| R36-19 | Znany problem SDK 1.9.0: build **release** z R8 (minifikacja) wywala aplikację przy pierwszym połączeniu przychodzącym; debug tego nie pokazuje | wysoki (blokuje pilotaż) | reguły keep dla SDK (albo minifikacja wyłączona dla SDK), test buildu release z połączeniem przychodzącym na telefonie przed pilotażem (MOB-019 kryterium wydania, MOB-020 konfiguracja buildu); sprawdzać przy każdej aktualizacji SDK |
| R36-13 | Zmiana klucza JWT (rotacja, awaria, przywrócenie z backupu bez klucza) wylogowuje wszystkie telefony naraz (BE-385) | średni | procedura wdrożeniowa uprzedza agentów; aplikacja kończy sesję czytelnie (ADR-22); ta sama para kluczy na wszystkich instancjach; kopia pary poza serwerem |

---

## 10. Wymagania Google Play i dystrybucja (Android)

Źródła (dostęp 2026-12-20) w §16. Wymagania Apple: §18.

**Wymagania aplikacji:** deklaracja `USE_FULL_SCREEN_INTENT` w Play Console (App content); domyślnie przyznawane tylko aplikacjom, których podstawową funkcją są połączenia lub alarm (dotyczy aplikacji celujących w Androida 14+), pozostałe muszą poprosić użytkownika o zgodę i zadziałać bez niej; deklaracja foreground service `microphone`; `POST_NOTIFICATIONS`, `RECORD_AUDIO`, `BLUETOOTH_CONNECT`; Data safety; polityka prywatności (URL); aktualny wymagany `targetSdk` (sprawdzić w Play Console w dniu wydania); konto demo i opis, jak recenzent wywoła połączenie. Aplikacja nie zakłada kont, więc nie ma obowiązku usuwania konta w aplikacji; link do polityki i kontakt do administratora organizacji — tak.

**Opcje dystrybucji:**

| Opcja | Wymagania | Ograniczenia | Do czego |
|---|---|---|---|
| A. APK poza sklepem (ADB / pobranie) | bez konta Play; dev build z Linuksa | od 2026-09-30 weryfikacja deweloperów dla certyfikowanych urządzeń, na start w Indonezji, Singapurze i Tajlandii (blog Google wymienia też Brazylię), **globalnie w 2027**: deweloper musi zweryfikować tożsamość i zarejestrować aplikację; konto pełne (opłata 25 USD; organizacja podaje D-U-N-S) albo „limited distribution” (bez opłaty, do 50 urządzeń, bez dokumentu tożsamości); bez rejestracji instalacja tylko „advanced flow”; ADB działa nadal; urządzenia zarządzane przez przedsiębiorstwo nie wymagają weryfikacji. Brak automatycznych aktualizacji | W0–W6: zespół i pilotaż do 50 urządzeń |
| B. Zamknięte testy w Google Play | konto Play Console (jednorazowa opłata; organizacja: D-U-N-S); lista testerów | konta osobiste założone po 2023-11-13 muszą przed produkcją przeprowadzić test z min. 12 testerami przez 14 dni ciągłych (strona pomocy nie podaje tego dla kont organizacji) | pilotaż z pierwszymi klientami, bramka W7 |
| C. Prywatna aplikacja przez Managed Google Play | konto Play Console; **każdy klient** musi używać Managed Google Play i podać Organization ID (do 1000 organizacji na aplikację); publikacja z Play Console albo Custom App Publishing API (szybka weryfikacja, aplikacja nigdy nie stanie się publiczna) | wymóg po stronie klienta (EMM/zarządzane urządzenia); źródła rozbieżne co do formatu AAB/APK — sprawdzić przed budową | klient korporacyjny, który tego żąda |
| D. Publiczna w Google Play z logowaniem B2B | konto organizacji: D-U-N-S (bezpłatny, do ok. 30 dni; nazwa i adres w profilu płatności zgodne z Dun & Bradstreet), pełna recenzja, deklaracje z góry | aplikacja widoczna publicznie, bezużyteczna bez konta tenanta | docelowo |

**Wymagane od W0 vs dopiero do W7:** do W0 wystarczy opcja A (nic poza Firebase i urządzeniami, §11); konto Play, D-U-N-S i materiały sklepu są potrzebne dopiero do W7, ale D-U-N-S ma kilkutygodniowy czas oczekiwania (R36-15).

---

## 11. Co musi dostarczyć właściciel (v1: Android)

**Do startu W0 (spike):**
1. ✅ Nazwa pakietu aplikacji: `com.kmncontactcenter.agent.dev` dla buildów deweloperskich i spike'u (właściciel, 2026-12-20). Nazwa produkcyjna do potwierdzenia przed publikacją (propozycja: `com.kmncontactcenter.agent`; po publikacji nie do zmiany).
2. Projekt Firebase (konto Google): `google-services.json` aplikacji oraz klucz service account FCM v1 do Push Credential Twilio (BE-348). Klucz tylko w secret store / env, nigdy w repozytorium.
3. Urządzenia testowe: co najmniej 2 fizyczne telefony Android — jeden na aktualnej wersji systemu (Pixel lub Samsung), drugi producenta z agresywnym oszczędzaniem baterii (Xiaomi, Oppo, Huawei lub Samsung ze „Zoptymalizowanym użyciem baterii”). Emulator nie zastępuje ich w testach push i oszczędzania baterii.
4. ✅ Testowe konto Twilio: obecne konto i numer właściciela, używane tylko do testów (2026-12-20); subkonto niepotrzebne. SMS dopiero od W6.
5. Publiczny HTTPS dla telefonu i webhooków Twilio (ngrok lub staging) **z własnymi sekretami** — środowisko dostępne z internetu nie może używać klucza JWT z repozytorium (szczegóły niżej).
6. Maszyna deweloperska: Linux, Android Studio/SDK, JDK dla Gradle (inny niż JDK 25 backendu). Bez Maca, bez EAS, bez konta Apple.

**Zacząć wcześniej, potrzebne do W7:**
7. Numer D-U-N-S organizacji i konto organizacji Google Play Console (R36-15; Q-1).
8. Polityka prywatności (URL), kontakt supportu, ikona, teksty i zrzuty, tenant demonstracyjny z kontem dla recenzenta, testerzy zamkniętych testów (konta Google).
9. Decyzje z §14 (Q-1 przed zakładaniem konta Play; Q-2, Q-4 przed MOB-011).

**Środowisko stagingu i prod:** staging i prod mają własne sekrety, osobne od local-demo** (backend odmawia startu na profilu `prod` z wartościami domyślnymi; opis i polecenia: `DEPLOYMENT.md` sekcja 8, `MIGRACJA-PROD-JAVA25.md`):
   - własna para RSA podpisu JWT (PKCS#8): `JWT_PRIVATE_KEY_LOCATION` i `JWT_PUBLIC_KEY_LOCATION` (pliki spoza repozytorium i obrazu) albo `JWT_PRIVATE_KEY_VALUE` / `JWT_PUBLIC_KEY_VALUE`; ta sama para na wszystkich instancjach, kopia poza serwerem (BE-385); flagi `APP_JWT_ALLOW_REPOSITORY_KEY` nie ustawiać (istnieje tylko w `docker-compose.local-demo.yml`); środowisko dostępne z telefonu przez internet nie może używać klucza z repozytorium;
   - `TELEPHONY_WEBHOOK_SECRET` (min. 32 znaki, ta sama wartość u nadawcy zdarzeń; BE-386), `APP_ENCRYPTION_SECRET` (BE-375), `EMAIL_ENCRYPTION_KEY` i `SOCIAL_TOKEN_ENCRYPTION_KEY` (BE-382), `WEBSOCKET_HMAC_SECRET`, własne `S3_ACCESS_KEY` / `S3_SECRET_KEY` (BE-388 ⬜: strażnik startu jeszcze nie istnieje, domyślne `minioadmin` nie zatrzymuje startu);
   - rola bazy zgodna z R36-12 (BE-387).

---

## 12. Kryteria akceptacji epica

- Zamknięta aplikacja i zablokowany ekran (Android: aktualna wersja systemu oraz telefon producenta z agresywnym oszczędzaniem baterii): połączenie z kolejki dzwoni, odebranie daje dwukierunkowe audio, kontakt i status agenta są poprawne. Wyjątek do opisania w instrukcji dla agentów: po ręcznym „Wymuś zatrzymanie” Android nie dostarcza FCM do ponownego otwarcia aplikacji (potwierdzone w W0, backend wykrywa to regułą ~5 s bez `ringing`, BE-400); z włączonym „Nie przeszkadzać” agent nic nie usłyszy (R36-17).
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
| Q-1 | Dystrybucja Androida (§10): A APK poza sklepem, B zamknięte testy, C prywatna przez Managed Google Play, D publiczna z logowaniem B2B. **Rekomendacja:** konto **organizacji** Google Play (D-U-N-S zacząć od razu); pilotaż jako zamknięte testy (B); wydanie publiczne z logowaniem B2B (D); Managed Google Play (C) tylko dla klienta, który tego wymaga; APK (A) wyłącznie dla zespołu i pilotażu do 50 urządzeń (przy globalnej weryfikacji deweloperów w 2027 wymaga rejestracji). Czy firma ma numer D-U-N-S? | B → D, konto organizacji |
| Q-2 | Android: wystarczy mechanizm SDK (powiadomienie pełnoekranowe + foreground service), czy wymagany `ConnectionService` (integracja z systemowym dialerem, moduł natywny)? Rozstrzyga się po W0 (zachowanie na aktualnym Androidzie i u producenta z oszczędzaniem baterii). **Stan po W0 (S24):** powiadomienie pełnoekranowe i foreground service SDK działają, ale dzwonek SDK jest nieużyteczny — potrzebna natywna łatka (ADR-24, R36-16); `ConnectionService` niepotrzebny na S24; ostateczna odpowiedź po drugim telefonie | mechanizm SDK + łatka dzwonka |
| Q-3 | ~~TTL sesji mobilnej (dziś 7 dni **bezczynności**, przesuwne przy każdej rotacji refresh)?~~ **Zamknięte 2026-12-24:** 30 dni przesuwnej bezczynności (BE-354 ✅, `auth.mobile-session.refresh-token-ttl`; web zostaje przy 7 dniach), unieważnialne; dodatkowo twardy limit 180 dni od logowania w osobnych ticketach DB-131 + BE-405 (przed udostępnieniem aplikacji agentom) | — |
| Q-4 | ~~Co widać na ekranie blokady: imię i nazwisko klienta, numer, kolejka?~~ **Zatwierdzone 2026-12-27 (właściciel):** nazwa kolejki + zamaskowany numer, tylko ostatnie 3 cyfry, bez prefiksu kraju, bez imienia i nazwiska (`CallerLabel`, np. „Kolejka · ••• ••• 789”); wdrożone w BE-356 ✅ | kolejka + zamaskowany numer |
| Q-5 | Czy oferty progressive i callbacki mają powiadamiać aplikację w tle (wymaga własnego push i klucza FCM w backendzie)? | nie w MVP |
| Q-6 | Czy dzwoń/pomiń w PROGRESSIVE ma dotyczyć także agentów web? | nie, tylko mobile |
| Q-7 | Czy akceptowalne jest umieszczanie poświadczenia FCM platformy w kontach Twilio należących do tenantów? | tak, po weryfikacji, że klucza nie da się odczytać |
| Q-8 | ~~Dostęp do Maca / EAS~~ — **zamknięte 2026-12-20**: iOS poza v1; build Androida lokalnie i na ubuntu CI (bez EAS i Maca). Wraca przy iOS (§18) | — |
| Q-9 | Pomiń: czy wymagany powód, limit, kiedy rekord wraca (i czy liczy się jako próba)? | powód z listy; wraca po 60 min do innych agentów; nie liczy się |
| Q-10 | SMS: rynki, nadawca (numer czy alfanumeryczny), wymagana zgoda, szablony, odpowiedzi klientów? | numer tenanta, tylko wychodzące, wymagana zgoda |
| Q-11 | ~~Czy naprawa egzekwowania MFA idzie jako pilny ticket poza epikiem?~~ **Zamknięte 2026-12-16:** DB-124, BE-347, FE-200 ✅ (potem BE-373, BE-375, FE-204) | — |
| Q-12 | ~~Czy agent mobilny ma dostawać e-maile/czaty (dziś: nie)?~~ **Zatwierdzone 2026-12-28 (właściciel):** na razie agent z kanałem głosowym na telefonie (`voice_endpoint=MOBILE`) nie dostaje e-maili ani czatów (social), także gdy ma otwarty web; w przyszłości możliwe rozszerzenie „dopuść, gdy web otwarty” — jedno miejsce polityki to `AgentChannelEligibility.canTake`; wdrożone w BE-358 ✅ | nie |
| Q-13 | ~~Po jakim czasie milczenia agent mobilny przechodzi na `OFFLINE`?~~ **Zatwierdzone 2026-12-28 (właściciel):** limit ustawiany per tenant, domyślnie 8 h (480 min), zakres 15 min – 24 h (zakres dobrał wykonawca; właściciel wybrał ustawienie per tenant); zmienia go ADMIN własnego tenanta lub SUPER_ADMIN przez `PATCH /api/tenants/{id}/mobile-presence-max-silence` (body `{"mobilePresenceMaxSilenceMinutes": n}`, 422 poza zakresem, audyt `TENANT_MOBILE_PRESENCE_MAX_SILENCE_UPDATED`), pole `TenantResponse.mobilePresenceMaxSilenceMinutes` (V175 = DB-134 ✅); wdrożone w BE-358 ✅, panel w FE-219, sygnał z aplikacji w MOB-029 | 8 h |
| Q-14 | Minimalna wersja Androida (SDK Twilio wymaga `minSdk` 24) i czy wymagane MDM / blokada zrzutów ekranu? | wg minimum Expo/SDK; bez MDM |
| Q-16 | Utrata sieci agenta w rozmowie (ADR-23, decyzja kierunkowa 2026-12-21): po ilu sekundach N bez heartbeatu `/ws-native` backend zdejmuje nogę agenta? Ograniczenie: Twilio kończy martwą nogę po ok. 63–65 s, a aplikacja poddaje się po ok. 25 s | N poniżej 40 s, ustawialne per tenant (do pomiaru w BE-399) **DECYZJA 2026-12-22: N = 30 s** (wartość konfigurowalna, domyślnie 30 s; aplikacja poddaje się po ok. 25 s, przerwy do 10 s rozmowa przeżywa); brak heartbeatu `/ws-native` i/lub `reconnecting`/utrata nogi w Twilio przez 30 s = agent utracony. Zamknięte, ADR-23. |
| Q-17 | Co dostaje klient po utracie agenta: treść komunikatu (pl/en/de/uk) oraz powrót do kolejki czy callback? | komunikat „Przepraszamy, połączenie z konsultantem zostało przerwane”, powrót na początek kolejki; callback dopiero gdy kolejka zamknięta **DECYZJA 2026-12-22:** komunikat „Przepraszamy, połączenie z konsultantem zostało przerwane. Łączymy z kolejnym wolnym konsultantem.” (per tenant, jeśli mechanizm komunikatów pozwala; inaczej domyślny, i18n); powrót do kolejki **z priorytetem** (początek kolejki), przy długim braku agentów zwykła obsługa przepełnienia kolejki, bez osobnej ścieżki callbacku. Zamknięte, ADR-23. |
| Q-15 | Czy MFA ma być obowiązkowe dla agentów korzystających z aplikacji mobilnej? Dziś MFA jest opcjonalne per użytkownik (włącza je sam użytkownik w web, FE-204; administrator może je tylko zresetować, BE-373); serwer egzekwuje je tylko dla kont, które je mają. Obowiązek wymagałby polityki per tenant/rola i ekranu włączenia MFA w aplikacji | nie w MVP; administrator włącza MFA agentom w web |

## 15. Następny krok

Tickety W0–W7 są rozpisane (§17), zakres v1 = Android. Stan 2026-12-20 (uzupełnione 2026-12-23, pkt 2 i 4):

1. **✅ Część przygotowawcza (2026-12-20):** BE-363, BE-370, BE-371 na `feature/epic36-mobile-prep`; nie zależą od spike'u ani od platformy.
2. **W0 (spike, tylko Android) — zrobione na jednym telefonie 2026-12-22** (MOB-001, BE-348, BE-349, MOB-002; wyniki §19). **Następne: test na drugim telefonie innego producenta z agresywnym oszczędzaniem baterii** (powtórzyć próby dzwonienia wraz z łatką dzwonka na SDK 1.9.x i głębokim Doze; powtórzyć też tryby VIBRATE/SILENT i DND na 1.9.0), potem bramka MOB-003 (doprecyzowuje tickety W2 i W4: ADR-17/20/21/23/24). **Decyzja 2026-12-23:** bramka MOB-003 zaliczona warunkowo; test na drugim telefonie = MOB-026, warunek przed startem W3 (§19.6). **Zrobione 2026-12-24:** MOB-026 ✅ na Xiaomi Redmi Note 14 Pro+ (§19.7), GO dla W3, bramka MOB-003 w pełni zaliczona.
3. Równolegle właściciel odpowiada na Q-1 i składa wniosek o D-U-N-S (pkt 7 z §11), bo to najdłuższy czas oczekiwania w epiku.
4. Reszta epica (W1+) po zakończeniu EPIC-35 i bramce MOB-003 (zaliczona warunkowo 2026-12-23: backend i baza W1–W2 mogą ruszać; aplikacja W3 dopiero po MOB-026; MOB-026 ✅ 2026-12-24, W3 może ruszać).

## 16. Źródła (dostęp 2026-12-12; wpisy Google z 2026-12-20)

- https://github.com/twilio/twilio-voice-react-native (README, CHANGELOG, docs/getting-started-ios.md, getting-started-android-kotlin.md) oraz zawartość paczki npm 1.8.2
- https://www.twilio.com/docs/iam/access-tokens
- https://www.twilio.com/docs/voice/sdks/mobile-best-practices
- https://www.twilio.com/docs/notify/api/credential-resource
- https://github.com/twilio/voice-quickstart-android
- https://support.google.com/googleplay/android-developer/answer/13628312 (konto organizacji, D-U-N-S)
- https://support.google.com/googleplay/android-developer/answer/14151465 (zamknięte testy: 12 testerów, 14 dni, konta osobiste)
- https://support.google.com/android-developer-console/answer/16561738 (weryfikacja deweloperów Android, terminy, konta full / limited)
- https://android-developers.googleblog.com/2026/03/android-developer-verification-rolling-out-to-all-developers.html (harmonogram weryfikacji)
- https://support.google.com/googleplay/work/answer/6145139 i https://developers.google.com/android/work/play/custom-app-api/publish (prywatne aplikacje, Managed Google Play)
- https://support.google.com/googleplay/android-developer/answer/16965181 (`USE_FULL_SCREEN_INTENT`)
- https://support.google.com/googleplay/android-developer/answer/16965181

## 17. Tickety wg fal (dopisane 2026-12-12)

DB/BE/FE w `TASKS-*.md`, aplikacja w `TASKS-MOBILE.md`.

| Fala | Zawartość | Tickety |
|---|---|---|
| P0 | Pilne: egzekwowanie MFA (poza falami) — **zrobione 2026-12-16**; kontynuacja: BE-373, BE-375, FE-204, FE-205 ✅ | DB-124 ✅, BE-347 ✅, FE-200 ✅ |
| W0 | Spike, bramka go/no-go | MOB-001 ✅, BE-348 ✅, BE-349 ✅, MOB-002 ✅ (S24, 2026-12-22), MOB-003 ✅ (zaliczona warunkowo 2026-12-23, w pełni 2026-12-24), MOB-026 ✅ (2026-12-24, test na drugim telefonie) |
| W1 | Baza, urządzenia, sesja, kanał | DB-125 ✅, DB-126 ✅, BE-350 ✅, BE-351 ✅, BE-352 ✅, BE-353 ✅, BE-354 ✅ (fala zakończona 2026-12-24) |
| W2 | Telefonia mobilna (backend + web) | DB-131 (numer migracji w dniu realizacji, ≥ V177; pod BE-405, 2026-12-24), BE-355, BE-356, BE-357, BE-358, BE-359 ✅, BE-360, BE-361 ✅, BE-362, BE-399, BE-400, FE-201, FE-202, FE-208 |
| W3 | Aplikacja: fundament | MOB-004, MOB-005, MOB-006, MOB-007, BE-363, MOB-008, MOB-009 |
| W4 | Połączenia w aplikacji | BE-414 ✅ (limit `tenants-by-email`, przed MOB-010), MOB-010, MOB-029 ✅ (heartbeat, przed MOB-011), MOB-011, MOB-012, MOB-013, MOB-014, MOB-021, MOB-022, MOB-023, MOB-024, MOB-025, MOB-027 |
| W5 | Akcje wychodzące | DB-127, BE-364, BE-365, BE-366, BE-367, MOB-015, MOB-016 |
| W6 | SMS i e-mail | DB-128, BE-368, BE-369, BE-370 ✅, BE-391, FE-203, MOB-017 |
| W7 | Stabilizacja i publikacja | BE-371, BE-372, BE-405 (twardy limit sesji mobilnej 180 dni, po DB-131), MOB-018, MOB-019, MOB-020 |

Korekty względem treści planu (szczegóły w ticketach):
- Egzekwowanie MFA wyjęte z W1 do pilnych ticketów (§14 pyt. 11) i **zrobione** (2026-12-16); pierwotne zdanie z §2.1 o luce zostało zastąpione opisem kontraktu.
- `GET /api/customers/{id}` nie dopuszcza roli `AGENT` (pierwotnie §3 oznaczał jako ✅) — BE-363.
- Flaga per tenant z R36-02 nie występuje w modelu §5 — dodana w DB-125, obsługa w BE-351 i FE-202.
- Stan 2026-12-20: BE-363, BE-370, BE-371 ✅ na `feature/epic36-mobile-prep`; z review nowy BE-391 (idempotencja e-maila, W6, przed MOB-017) i poza epikiem BE-392 (RODO).
- BE-361 ✅ (2026-12-16): kontrola własności połączenia (`CallAccessGuard`).
- **2026-12-22 (po spike'u W0):** MOB-001, BE-348, BE-349, MOB-002 ✅ na jednym telefonie (otwarte: tylko drugi telefon; `voice.unregister` sprawdzone; decyzja właściciela 2026-12-22: SDK 1.9.x z łatką). Nowe tickety: MOB-021 (dzwonek, ADR-24), MOB-022 (auto-akceptacja wychodzących natywnie), MOB-023 (gotowość: DND, pełny ekran, bateria, force stop), MOB-024 (prywatność ekranu blokady), MOB-025 (utrata sieci w rozmowie, aplikacja), BE-399 (utrata nogi agenta, ADR-23), BE-400 (telefon nieosiągalny), FE-208 (supervisor widzi nieosiągalnego agenta). Edytowane: BE-356, BE-357, BE-358 (Origin), MOB-011, MOB-013, MOB-014, MOB-020 i pola „Blokuje” sąsiadów. Liczba ticketów epica: 52 w v1 + BE-391 + 8 = 61 (MOB 25, BE 28, DB 4, FE 4), z czego ✅ 8 (BE-361, BE-363, BE-370, BE-371, MOB-001, BE-348, BE-349, MOB-002).
- **Decyzja 2026-12-20 (v1 = Android):** liczba ticketów epica bez zmian — **52 w v1** (MOB 20, BE 25, DB 4, FE 3; po dodaniu BE-391: 53, BE 26), z czego ✅ 4 (BE-361, BE-363, BE-370, BE-371). Żaden ticket nie został odłożony w całości, bo każdy ma też część niezależną od platformy; **zawężone do Androida:** BE-348 (tylko FCM v1), BE-349, BE-351 (tylko FCM), BE-352 (bez środowiska push), BE-371 (tylko `android`), BE-372 (bez alertu certyfikatu APNs), DB-125 (bez `push_environment`), DB-126 (tylko `push_credential_sid_fcm`), MOB-001, MOB-002 (bez pytania CallKit), MOB-003, MOB-005, MOB-010, MOB-011, MOB-013, MOB-014, MOB-018, MOB-019, MOB-020.

## 18. Później: iOS

iOS jest odłożony na późniejszą wersję, nie skasowany. Nie rozwijamy go na zapas; poniżej to, co odpada z v1, i to, co zostaje w kodzie, żeby droga była otwarta.

**Odłożone (cała praca potrzebna wyłącznie iOS):**
- Konto Apple Developer Program (organizacja, D-U-N-S), App Store Connect, TestFlight, polityka i etykiety prywatności Apple, wyłączenie rynku chińskiego (CallKit), konto demo dla recenzji Apple.
- Certyfikat VoIP Services, Push Credential APN (produkcyjne i sandbox), kolumny `push_credential_sid_apn`, `push_credential_sid_apn_sandbox`, `agent_mobile_device.push_environment`, ustawienie `apsEnvironment` w config pluginie, alert wygaśnięcia certyfikatu APNs (część BE-372, R36-04).
- PushKit i CallKit (`voice.initializePushRegistry()`, każdy push VoIP musi od razu zgłosić połączenie w CallKit — dlatego nie wysyłamy własnych pushy VoIP), zachowanie CallKit przy auto-akceptacji nogi wychodzącej (pytanie 1 z MOB-002), tryby tła `voip` i `audio`.
- Build iOS: wymaga macOS; EAS Build albo runner `macos-latest`, dostęp do Maca z Xcode do debugowania natywnego (dawne Q-8), `eas.json`, koszt minut macOS.
- iPhone w macierzy testów (dawny pkt „Focus/DND”), VoiceOver, symulator iOS nie obsługuje CallKit/PushKit.

**Zostaje teraz, żeby nie zamknąć drogi (bez dodatkowej pracy ponad to):**
- `agent_mobile_device.platform` (w v1 jedyna wartość `ANDROID`; iOS rozszerzy CHECK osobną migracją) i parametr `platform` w BE-352 (inne wartości → 422).
- Interfejs `VoiceClient` z mockiem (MOB-004): logika aplikacji nie zależy od SDK ani platformy.
- Identity Twilio w formacie niezależnym od platformy (ADR-18), ring-first jako ta sama ścieżka backendu (ADR-17), `AgentVoiceAddressResolver`.
- Expo z prebuild, bez commitowania katalogów `android/` i `ios/` (ADR-16); konfiguracja `GET /api/public/mobile/config` kluczowana platformą (w v1 tylko `android`).
- `tenant_twilio_config` rozszerza się o kolumny APN dopiero z iOS.
- Uwaga do migracji iOS (review DB-125, 2026-12-23): `agent_mobile_device.platform` ma CHECK `chk_amd_platform` (`'ANDROID'`) — iOS wymaga `DROP CONSTRAINT` + `ADD CONSTRAINT` z `'IOS'` (CHECK był inline w V171) razem z `push_environment` i kolumnami APN; numer migracji nadać w dniu realizacji (prod ma `out-of-order: false`).

Wejście w iOS = nowy plan: spike CallKit/PushKit i Push Credential APN, konto Apple, build na macOS, uzupełnienie §10, §11, §14 i ticketów.

## 19. Wyniki spike'u W0 (Android, Samsung Galaxy S24, Android 17; 2026-12-20…22)

Spike jednorazowy (kod, wyniki i logi tylko lokalnie, poza repozytorium; w repozytorium zostają wnioski). SDK Twilio Voice RN 1.8.2 (potem oceniony i sprawdzony 1.9.0, §19.5), Expo 57 / RN 0.86, `targetSdk` 36. SDK 1.9.0 (2026-12-17) przebudowuje Androida i dopuszcza Expo 58.

### 19.1 Co potwierdzono

| Obszar | Wynik |
|---|---|
| BE-348: Push Credential FCM v1 | Zakładanie przez istniejące API Credentials (`Type=fcm`, `Secret` = cały JSON service account); aktualizacja zachowuje SID; odczyt nie zwraca sekretu (zachowanie obserwowane, nie gwarantowane); walidacja tylko strukturalna. Odpowiedź na Q-7: właściciel konta nie odczyta klucza przez API, ale może go nadpisać lub usunąć |
| BE-349: dzwonienie (nogę tworzy REST na `client:`) | Dzwoni na pierwszym planie, w tle, przy zablokowanym ekranie, przy ubitym procesie (FCM uruchamia proces; JS gotowy ok. 2 s później), po 45 min bezczynności (lekki Doze) i przy wymuszonym głębokim Doze, także na danych komórkowych. Czas do `ringing` 1,1–2,6 s; do `connected` po odebraniu 0,6–0,9 s. Anulowanie, brak odpowiedzi i odrzucenie działają i usuwają powiadomienie. Parametry w `To` (`?contactId=…`) docierają do JS jako `customParameters` |
| Callbacki, mapowanie | ADR-17 (uzupełnienie): odebrane `completed` 200, brak odpowiedzi `no-answer` 487, odrzucone `busy` 600, anulowane `canceled` 487; `Status=canceled` po odebraniu nie działa — `Status=completed` |
| MOB-002 Q1: auto-akceptacja `intent=outbound` | ADR-20 zostaje; luki podejścia JS: MOB-022 (po teście na 1.9.0 natywna auto-akceptacja jest obowiązkowa, §19.5) |
| MOB-002 Q2: sieć | ADR-23 |
| MOB-002 Q3: `Origin` na `/ws-native` | RN Android (OkHttp) wysyła `Origin` zbudowany z adresu (`wss://host` → `https://host`). Demo z własnym hostem: 101; obcy `Origin`: 403; brak `Origin`: 101. **Bez zmiany kodu**; origin samego API musi być na liście `WEBSOCKET_ALLOWED_ORIGINS` w każdym środowisku (kryterium w BE-358). `Origin` jest tylko zabezpieczeniem przeglądarkowym, uwierzytelnia JWT w STOMP CONNECT |
| MOB-002 Q4: „Wymuś zatrzymanie” | Brak pusha, brak `ringing`, `no-answer` po ok. 20 s; po ponownym otwarciu aplikacja dzwoni bez ponownej rejestracji (R36-18, BE-400) |
| MOB-002 Q4: pełny ekran | R36-14 (zmierzone); MOB-023 |
| Dzwonek | ADR-24 (blokada naprawiona łatką; MOB-021) |
| „Nie przeszkadzać” | R36-17, decyzja właściciela 2026-12-22 |

### 19.2 Decyzje właściciela

- **2026-12-21 (R36-09, utrata sieci):** ADR-23 — backend wykrywa utraconego agenta mobilnego i obsługuje klienta; parametry N, komunikat, kolejka/callback otwarte (Q-16, Q-17).
- **2026-12-22 (R36-09, ADR-23 — zamknięcie Q-16 i Q-17):** N = 30 s (konfigurowalne; aplikacja poddaje się po ok. 25 s, przerwy do 10 s rozmowa przeżywa); komunikat dla klienta „Przepraszamy, połączenie z konsultantem zostało przerwane. Łączymy z kolejnym wolnym konsultantem.”; powrót do kolejki z priorytetem (początek kolejki), przy długim braku agentów zwykłe przepełnienie kolejki (bez osobnego callbacku); skutek uboczny zaakceptowany: noga `MOBILE` bez `endConferenceOnExit=true`, zwykłe rozłączenie kończy rozmowę jawnie po stronie backendu (BE-399); `WEB` bez zmian.
- **2026-12-23 (bramka MOB-003 warunkowo):** patrz §19.6.
- **2026-12-28 (BE-357, brak odbioru i odrzucenie):** (1) czas dzwonienia nogi agenta mobilnego ustawialny per tenant, 10–60 s, domyślnie 30 s (`tenant.mobile_ring_timeout_seconds`, V174 = DB-133 ✅); zmienia go ADMIN swojego tenanta lub SUPER_ADMIN (`PATCH /api/tenants/{id}/mobile-ring-timeout`), flaga `mobileAppEnabled` zostaje tylko dla SUPER_ADMIN; (2) powód `BREAK` (`NO_ANSWER` / `REJECTED` / `UNREACHABLE`) w kolumnie `app_user.status_reason`, czyszczony przy następnej prawdziwej zmianie statusu; (3) BE-416: przerwanie połączenia kampanii bez celu dzwonienia nie zużywa próby kontaktu. Nowe tickety FE-218, FE-219; BE-433 (ring-first dla dialera i oddzwonień) nadal przed włączeniem aplikacji dla tenantów produkcyjnych.
- **2026-12-28 (BE-358, obecność i routing agenta mobilnego):** Q-12 i Q-13 zamknięte w §14 (limit ciszy per tenant, domyślnie 8 h, zakres 15 min – 24 h; agent `MOBILE` bez e-maili i czatów, polityka w `AgentChannelEligibility.canTake`). Nowe: DB-134 ✅ (V175), MOB-029 (heartbeat z aplikacji przed MOB-011); FE-219 rozszerzony o limit ciszy. Luka przekazana dalej: `onDirectAgentAssignment`, lista celów transferu i wybór agenta przez dialer nie stosują jeszcze kwalifikacji agenta (BE-433, BE-360, BE-362).
- **2026-12-28 (BE-359, serwerowe `BUSY` / `AFTER_CONTACT`):** po rozmowie na telefonie agent `MOBILE` dostaje `AFTER_CONTACT` i po czasie per tenant (`tenant.mobile_after_contact_seconds`, domyślnie 30 s, 0–600 s, 0 = od razu `AVAILABLE`; V176 = DB-135 ✅) wraca na `AVAILABLE`; ręczna zmiana statusu anuluje powrót; dyspozycja zostaje zaległa w `active-contacts`; zmienia ADMIN własnego tenanta lub SUPER_ADMIN. FE-219 rozszerzony; MOB-011 obsługuje ekran po rozmowie. Ograniczenie: ręczne połączenia i oddzwonienia na telefonie bez serwerowego `BUSY`/`AFTER_CONTACT` do BE-360 / BE-433.
- **2026-12-31 (BE-433, dialer i oddzwonienia):** telefon dzwoni automatycznie (ADR-20 zastąpione dla tych ścieżek); nieodebrane lub odrzucone połączenie przejmują kolejni wolni agenci (web i mobile), dopóki są; szczegóły przy ADR-20.
- **2026-12-22 („Nie przeszkadzać”):** respektować DND, bez uprawnienia do jego omijania; w aplikacji ostrzeżenie dla „dostępnego” agenta przy włączonym DND; brak odpowiedzi → kontakt do kolejki i agent `BREAK` (już w ADR-17; BE-357 uzupełnione o DND, „Wymuś zatrzymanie” i utratę sieci).

### 19.3 Otwarte (stan 2026-12-23; punkt 1 zamknięty 2026-12-24 w MOB-026, §19.7)

1. ~~**Drugi telefon innego producenta z agresywnym oszczędzaniem baterii** — brak (właściciel nie ma obecnie).~~ **Zamknięte 2026-12-24 (MOB-026, §19.7).** Na nim powtórzyć: dzwonienie w każdym stanie, dzwonek z łatką (ADR-24), naturalny głęboki Doze, pełnoekranowe powiadomienie, „uśpione aplikacje”. ~~Bramka MOB-003 nie może być zamknięta bez tego~~ — **zmienione 2026-12-23 (§19.6):** bramka zaliczona warunkowo, test = MOB-026, obowiązkowy przed W3.
2. ~~`voice.unregister` bez świeżego tokenu~~ — sprawdzone 2026-12-22 (§19.5, ADR-22); zamknięte.
3. ~~Ocena SDK 1.9.0~~ — zrobiona 2026-12-22, decyzja: 1.9.x + łatka (ADR-16, §19.5); zamknięte.

### 19.5 Ocena SDK 1.9.0 i testy na telefonie (2026-12-22)

**Analiza statyczna (paczki npm 1.8.2 / 1.9.0 / 2.0.0-preview, changelog):** kod dzwonka identyczny jak w 1.8.2 (`SoundPool` z `USAGE_VOICE_COMMUNICATION`, kanał powiadomienia `silent`, zatrzymanie dzwonka przez ścieżkę pełnoekranową — teraz odroczone przez aktywność pośredniczącą, ale wtyczka Expo z domyślnym `launcherWindowFlags=true` pokazuje launcher nad blokadą od razu); brak oficjalnej opcji dźwięku dzwonka; brak Telecom/`ConnectionService` w 1.9.0 i 2.0.0-preview; `2.0.0-preview` niepielęgnowana. Port łatki: tylko 2 fragmenty w `VoiceApplicationProxy` (inicjalizacja przez `androidx.startup`).

**Telefon (S24, DND wyłączone, tryb dzwonka normalny):**
- **1.9.0 bez łatki:** jeden sygnał, gdy działa ścieżka pełnoekranowa (zablokowany telefon, <1 s); pętla w trybie rozmowy, bez wibracji, tylko gdy ścieżka pełnoekranowa się nie uruchomiła. Zachowanie jak 1.8.2 → łatka nadal potrzebna.
- **1.9.0 + łatka:** pętla dzwonka z wibracją w tle, na zablokowanym ekranie i przy ubitym procesie; dzwonek trwa mimo ścieżki pełnoekranowej; cichnie po odebraniu i anulowaniu; dwukierunkowe audio działa; zimny start z pusha działa (bez „not bound”); brak dzwonka i wibracji dla `intent=outbound`.
- **Auto-akceptacja `intent=outbound` (W6/W7):** telefon zablokowany, aplikacja w tle → dzwonek poprawnie pominięty, ale auto-akceptacja w JS pominięta (`app=background`), a zaproszenia nie oceniono ponownie po tym, jak ścieżka pełnoekranowa uaktywniła aplikację → `no-answer` po 25 s, agent bez żadnego sygnału (cichy błąd). Aplikacja na ekranie: auto-akceptacja działa, `accept()` po 163 ms, `connected` po 0,7 s, bez dzwonka, sygnału i wibracji. Wniosek: auto-akceptacja musi być **natywna** (w łatce) i działać niezależnie od stanu ekranu i aplikacji (MOB-022, obowiązkowe) + siatka bezpieczeństwa w backendzie (BE-360/BE-400: noga agenta `intent=outbound` nieodebrana w ciągu kilku sekund → błąd do agenta/aplikacji, nie ciche czekanie).
- **`voice.unregister`:** z wygasłym tokenem SDK zgłasza sukces, a powiązanie pusha zostaje (telefon dzwonił); ze świeżym tokenem działa (brak `ringing`, `no-answer` SIP 480 w <1 s). Skutki w ADR-22 i MOB-010.
- Nie powtórzono na 1.9.0: tryby dzwonka VIBRATE/SILENT i DND (R7) — testowane na 1.8.2 na tej samej klasie dzwonka; powtórzyć na drugim telefonie (kryterium MOB-026).

**Decyzja właściciela (2026-12-22): SDK 1.9.x (dokładna wersja) + natywna łatka** (ADR-16, ADR-24, R36-16). Znany problem R8 w buildzie release: R36-19.

### 19.4 Zasoby Twilio po spike'u (nota operacyjna, nie ticket)

- Aplikacja TwiML `cc-mobile-spike` została założona tylko na potrzeby spike'u (alternatywa `voice.connect()`, niepotrzebna wg MOB-002 Q1) — **usunąć po zakończeniu W0** (od 2026-12-23: w MOB-026, razem z testem na drugim telefonie). **Usunięta 2026-12-24** z konta deweloperskiego.
- Push Credential FCM i klucz API na koncie deweloperskim zostają (potrzebne do dalszych prób i do W1–W4).
- Wyniki surowe (logi, tokeny FCM, SID-y połączeń i konta) nie trafiają do repozytorium (jest publiczne).

### 19.6 Decyzja właściciela 2026-12-23: bramka MOB-003 zaliczona warunkowo

- **Decyzja:** bramka go/no-go MOB-003 jest zaliczona **warunkowo** (status ticketu 🔧, nie ✅). Prace backendowe i bazodanowe, które nie zależą od zachowania konkretnego telefonu (fale W1–W2: rejestracja urządzeń, tokeny, zakładanie Push Credential, ring-first dla nogi agenta mobilnego, obecność i routing, obsługa utraconego agenta — DB-125…DB-128, BE-350…BE-362, BE-399, BE-400, FE-201, FE-202, FE-208) mogą ruszać od razu (z zachowaniem pozostałych zależności i reguły „po EPIC-35”).
- **Nowy warunek bramki:** test na drugim telefonie innego producenta z agresywnym oszczędzaniem baterii (SDK 1.9.x + łatka; dzwonienie w każdym stanie, Doze, pełny ekran, „uśpione aplikacje”, ponowne sprawdzenie VIBRATE/SILENT/DND) = **MOB-026**, który musi być ✅ **przed startem W3** (MOB-004 zależy od MOB-026). Razem z nim przesunięte: ponowny przegląd ticketów W2 i W4 po drugim telefonie oraz sprzątanie aplikacji TwiML `cc-mobile-spike`.
- **Uzasadnienie:** backend i baza nie zależą od zachowania konkretnego telefonu; jeśli drugi telefon zawiedzie, poprawki mają dotyczyć aplikacji, łatki SDK lub konfiguracji, nie backendu. Właściciel nie ma obecnie drugiego telefonu, więc czekanie wstrzymałoby całą pracę serwerową bez korzyści.
- **Ryzyko resztkowe:** jeśli drugi telefon nie potrafi niezawodnie dzwonić w tle, może się zmienić decyzja produktowa o obsługiwanych urządzeniach (lista wspieranych modeli / wymagane ustawienia baterii, instrukcja MOB-020); praca backendowa i bazodanowa pozostaje ważna. Ryzyko R36-01 pozostaje otwarte do MOB-026.
- **Liczby:** MOB 25 → 26 (MOB-026), MOB-003 🔧; ✅ w MOB bez zmian (2/26). Następny wolny numer MOB: MOB-027. **Aktualizacja 2026-12-24:** MOB-026 ✅ i MOB-003 ✅ (4/26 ✅), a z obserwacji MOB-026 nowy MOB-027 (4/27 ✅); następny wolny numer MOB: MOB-028.

### 19.7 Test na drugim telefonie (MOB-026, 2026-12-24): Xiaomi Redmi Note 14 Pro+ 5G

**Urządzenie i build:** Xiaomi Redmi Note 14 Pro+ 5G (24115RA8EG), HyperOS 3.0, Android 16 (API 36). Aplikacja: build spike'u `spike/mobile-voice-190`, czyli `@twilio/voice-react-native-sdk` 1.9.0 + łatka dzwonka (`SpikeRinger`, ADR-24), pakiet developerski, zainstalowana przez ADB. Na HyperOS instalacja przez USB wymaga w opcjach programisty „Instaluj przez USB” (konto Mi i karta SIM) oraz „Debugowanie USB (ustawienia zabezpieczeń)”. Połączenia tworzone przez REST Twilio na `client:<identity>`; telefon dostał osobną identity, bo S24 był nadal zarejestrowany na poprzedniej i przy wspólnej identity **dzwoniły oba telefony** (potwierdzenie ADR-18 i wymogu BE-355 / BE-358: dzwonimy wyłącznie na identity aktywnego urządzenia). Ustawienia domyślne po instalacji: Autostart wyłączony, oszczędzanie baterii „Oszczędzanie baterii (zalecane)”, uprawnienie pełnoekranowe przyznane. Test zrobił właściciel razem z agentem 09:30–09:57. Czasy liczone od utworzenia nogi do dzwonka / pełnego ekranu. Brak SID-ów, numerów, tokenów i numerów seryjnych (repozytorium jest publiczne).

**Tabela stan × telefon (dzwonienie przychodzące, SDK 1.9.0 + łatka):**

| Stan telefonu / aplikacji | Samsung Galaxy S24 (Android 17, 2026-12-22) | Xiaomi Redmi Note 14 Pro+ (HyperOS 3.0, Android 16, 2026-12-24) |
|---|---|---|
| Pierwszy plan | ✅ dzwonek + wibracja; `ringing` 1,1–2,6 s | ✅ pętla dzwonka + wibracja, ok. 2 s, audio dwukierunkowe |
| Tło (Home) | ✅ | ✅ powiadomienie heads-up, ok. 1 s |
| Zablokowany ekran | ✅ pełny ekran | ✅ pełny ekran, odebranie bez odblokowania, ok. 2 s |
| Zamknięta przesunięciem z ostatnich (proces ubity, `stopped=false`) | ✅ zimny start z pusha | ✅ zimny start z pusha, pełny ekran, ok. 3 s |
| Głęboki Doze wymuszony (`dumpsys deviceidle force-idle`, symulacja odłączenia baterii) | ✅ | ✅ zimny start, pełny ekran, ok. 3 s |
| Tryb ograniczony HyperOS („Ogranicz aplikacje w tle”) + Autostart wyłączony (domyślnie dla aplikacji z ADB) + proces ubity, standby bucket 40 (rare) | nie dotyczy (inny producent) | ✅ zimny start, pełny ekran, ok. 6 s |
| „Wymuś zatrzymanie” (`am force-stop`, `stopped=true`) | ❌ brak pusha i dzwonka (zgodnie z Androidem) | ❌ brak pusha i dzwonka (zgodnie z Androidem) |
| Czas do Twilio `ringing` (od utworzenia nogi) | 1,1–2,6 s | 1,0–2,5 s (w tym tryb ograniczony z ubitym procesem 2,4 s); po „Wymuś zatrzymanie” brak, `no-answer` po ok. 20,7 s |
| Naturalny głęboki Doze (telefon odłączony > 30 min) | częściowo (45 min lekki Doze) | **nie sprawdzone** (decyzja właściciela) |

Dzwonek (pętla) i wibracja zatrzymywały się przy odebraniu, przy anulowaniu przez dzwoniącego i po limicie braku odpowiedzi, a powiadomienie znikało, za każdym razem. Dotknięcie powiadomienia lub pełnego ekranu nie zatrzymuje dzwonka (zgodnie z projektem ADR-24).

**Tryby dzwonka (SDK 1.9.0 + łatka, Redmi):**

| Tryb | Wynik |
|---|---|
| Normalny | dźwięk + wibracja |
| Wibracje (`RINGER_MODE_VIBRATE`) | tylko wibracja |
| HyperOS „Tryb cichy” z wyłączonymi „Wibracjami w trybie cichym” | system nadal zgłasza aplikacji `RINGER_MODE_VIBRATE`; łatka uruchomiła wibrację, ale HyperOS ją stłumił (właściciel: brak wibracji). **Bez zmian w łatce** |
| „Nie przeszkadzać” (`zen_mode=1`) | aplikacja widzi `SILENT`; brak dźwięku i wibracji; pełny ekran nadal się pokazuje |

**Obserwacje i skutki dla ticketów:**
- (a) HyperOS odmawia przejściowego audio focusu aplikacji w tle i przy ubitym procesie (`requestAudioFocus` zwraca 0; na pierwszym planie 1): dzwonek gra, ale inna aplikacja (np. muzyka) nie jest wyciszana. → MOB-021 (wymóg 3).
- (b) Dzwonek podąża za głośnością dzwonka systemu; telefon ustawiony na 1/15 był cichy. → nowy MOB-027 (wskazówka dla agenta).
- (c) Po „Wymuś zatrzymanie” agent nie dostaje rozmów do ponownego otwarcia aplikacji (jak na S24). Pokrywają to MOB-023 (ostrzeżenie, instrukcja, komunikat po ponownym otwarciu), MOB-020 (instrukcja) i BE-400 (wykrywanie po stronie backendu); bez nowego ticketu.
- (d) Jedna identity na dwóch urządzeniach = dzwonią oba. Potwierdza ADR-18; kryteria w BE-355, BE-356, BE-358 i MOB-014.
- (e) Tryb ograniczony HyperOS dodaje ok. 3 s do czasu do pełnego ekranu na telefonie (zimny start do ok. 6 s), ale nie do `ringing`: Twilio `ringing` na Redmi 1,0–2,5 s we wszystkich osiągalnych stanach (pierwszy plan 1,6 s, tło 1,4, zablokowany 1,0, ubity 2,5, Doze 1,8, tryb ograniczony z żywym procesem 1,7, z ubitym 2,4, VIBRATE 1,1/1,7, cichy 1,7, DND 1,8; pomiar odpytywaniem statusu REST co 0,4 s). Okno „brak `ringing`” ok. 5 s (ADR-17, BE-400) potwierdzone na obu telefonach (S24 1,1–2,6 s), zostaje 5 s. Po „Wymuś zatrzymanie” brak `ringing`, `no-answer` po ok. 20,7 s (SIP 487).
- Domyślne ustawienia aplikacji z ADB na HyperOS (Autostart wyłączony, oszczędzanie baterii zalecane) nie uniemożliwiły dzwonienia → instrukcja dla Xiaomi (MOB-023, MOB-020) opisuje je jako zalecane, nie jako warunek.

**Decyzja właściciela 2026-12-24:** **GO dla W3** (aplikacja mobilna); MOB-026 ✅, bramka MOB-003 zaliczona w pełni. Lista obsługiwanych urządzeń bez zmian. Sprzątanie: aplikacja TwiML `cc-mobile-spike` usunięta z konta deweloperskiego (Push Credential i klucz API dla developmentu zostają).

**Ryzyko resztkowe (R36-01):** inni producenci niż Samsung i Xiaomi (np. Huawei, OnePlus, Oppo — nie testowane), naturalny Doze > 30 min na odłączonym telefonie (nie zrobiono), „Wymuś zatrzymanie” (ograniczenie platformy, łagodzone instrukcją i BE-400). Pełna macierz urządzeń na produkcyjnej aplikacji: MOB-014 i MOB-019.

### 19.8 Szkielet aplikacji (MOB-004, 2026-12-24): stos i bramka SDK

**Zrobione:** szkielet `mobile/` na Expo 58.1.5 / React Native 0.88.2 / React 19.3.0 (Hermes, New Architecture; compileSdk 37, targetSdk 36, minSdk 24), expo-router z natywnym `Stack`, warianty dev/staging/prod, i18n pl/en/de/uk, klient HTTP z ProblemDetail, `VoiceClient` + `MockVoiceClient`, ekran sprawdzenia połączenia z `GET /api/public/mobile/config`. Jest + RNTL 117 testów, lint/tsc/prettier czyste, expo-doctor 20/20; debug APK 57 MB (arm64). Code review APPROVE 4/5, po poprawkach 4,5/5.

**Decyzje właściciela 2026-12-24:** (1) kryterium uruchomienia: build dev na fizycznym telefonie przez USB przeciw lokalnemu demo (`adb reverse tcp:8080 tcp:80`) zamiast emulatora przeciw staging (aplikacja nie ma staging, a buildy są tylko arm64; emulator x86_64 wchodzi do CI w MOB-005 przez `CC_ANDROID_ARCHS`); (2) Expo 58 zamiast 57 (ADR-16); (3) nazwa pod ikoną „KMN Agent” (+ „(dev)”/„(staging)”); (4) czcionka Geist od MOB-006.

**Test na telefonie (Samsung Galaxy S24):** „Serwer odpowiada.”, etykieta launchera „KMN Agent (dev)”, tryb ciemny czytelny, przełączanie języka, skala czcionki 1,3 bez rozjechania układu. Nagłówek w aplikacji („KMN Agent”) poprawiony po teście, pokryty testami, widoczny po następnym buildzie.

**Konsekwencje dla ticketów:**
- **MOB-010 (bramka):** pierwszy build z `@twilio/voice-react-native-sdk` 1.9.x na RN 0.88.2 / compileSdk 37 / New Architecture (`libc++_shared`, `pickFirst`) — Twilio deklaruje 1.9.0 dla Expo 52–58 i RN ≤ 0.88.2 tylko w README; po podpięciu powtórzyć na Expo 58 podzbiór testów MOB-026 (tło, zablokowany ekran, ubity proces, tryby dzwonka) na S24 i Redmi (spike dzwonił na Expo 57).
- **MOB-005:** `CC_ANDROID_ARCHS=arm64-v8a,x86_64` dla emulatora; podpis release z sekretów CI (dziś kluczem debug); `npm audit` — 24 pozycje, wyłącznie dev, monitorować.
- **MOB-006:** Geist + Geist Mono; rozróżnienie 401 przy logowaniu od wygaśnięcia sesji; rozważyć pełny zakaz `no-console`; zapamiętywanie języka; sprawdzić `Intl.PluralRules` w Hermesie.
- `react-native-reanimated`, `react-native-worklets`, `react-native-gesture-handler` są wyłączone z autolinkingu (expo-router 58 ściąga je tranzytywnie przez Drawer); kto doda Drawer, JS Stack lub animacje Reanimated, musi je dodać jawnie i zdjąć regułę ESLint (`mobile/README.md`).
- **Liczby:** MOB 4/27 → 5/27 ✅ (MOB-004); następny wolny numer MOB: MOB-028.
- **Liczby (2026-12-28, BE-358):** MOB 11/28 → 11/29 ✅ (MOB-029 ⬜); następny wolny numer MOB: MOB-030.
- **Liczby (2026-12-28, MOB-029 ✅):** MOB 11/29 → 12/29 ✅ (17 ⬜); następny wolny numer MOB: MOB-030. Heartbeat z aplikacji (`PresenceHeartbeat`, timer 5 min wybrany przez wykonawcę); test ręczny na telefonie przeniesiony do MOB-011.
