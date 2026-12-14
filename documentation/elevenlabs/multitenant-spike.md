# Spike BE-318: API ElevenLabs pod konfigurację voicebota per tenant

Data spike'u: 2026-12-09. Epik: EPIC-35. Autor: backend-dev-expert.

Uwaga: ticket BE-318 wskazuje nazwę pliku `tenant-config-spike.md`; na polecenie zlecającego notatka nazywa się `multitenant-spike.md`.

## Metoda i legenda

Źródła:

- **OpenAPI**: publiczna specyfikacja `https://api.elevenlabs.io/openapi.json` (pobrana 2026-12-09).
- **Docs**: oficjalna dokumentacja `elevenlabs.io/docs` (adresy przy poszczególnych faktach).
- **GET na koncie testowym**: wyłącznie odczyty (`GET`) na koncie właściciela, przez pomocnika w katalogu scratchpad (klucz maskowany, nic nie zapisano na koncie). Żadnych `POST`/`PATCH`/`DELETE`, żadnej rejestracji rozmowy, symulacji ani innych wywołań płatnych.

Oznaczenia pewności:

- **[ZWERYFIKOWANE]**: potwierdzone żywym `GET` na koncie testowym.
- **[SPECYFIKACJA]**: wynika z OpenAPI (kształt i opis pól), niepotwierdzone zachowaniem w praktyce.
- **[DOKUMENTACJA]**: tylko tekst dokumentacji.
- **[NIEZNANE]**: nie udało się ustalić ze źródeł dostępnych w spike'u.

Zabezpieczenia: w notatce nie ma kluczy, sekretów, identyfikatorów agenta/webhooka ani numerów telefonów.

## Podsumowanie odpowiedzi

| Pyt. | Odpowiedź w skrócie | Pewność |
|---|---|---|
| (a) „Testuj połączenie" | `GET /v1/convai/agents/{agent_id}` z nagłówkiem `xi-api-key`; 200 = klucz i agent poprawne, 404 = brak agenta, 401 = klucz bez uprawnienia lub zły | 200/404/401 zweryfikowane; 429 i minimalny zestaw uprawnień nieznane |
| (b) Limity i użycie workspace | Bieżące użycie: tak (`GET /v1/convai/analytics/live-count`). Limit workspace: brak potwierdzonego pola w API | użycie zweryfikowane; limit nieznany |
| (c) Webhook post-call | Per agent (wskazanie webhooka z workspace) i domyślnie per workspace; wiele webhooków, każdy z własnym sekretem | agent zweryfikowany na koncie testowym; sekrety: dokumentacja |
| (d) Przekroczenie limitu | Domyślnie natychmiastowe odrzucenie; per agent: kolejka (domyślnie włączona dla nowych agentów) lub burst (2x cena, do 3x limitu, max 300) | dokumentacja; kod błędu nieznany |
| (e) Regiony | `api.eu.residency.elevenlabs.io`, `api.in.residency…`, `api.sg.residency…`; osobne konto i osobny klucz; Enterprise | dokumentacja |

## (a) Endpoint „Testuj połączenie" i uprawnienia klucza

**Rekomendowany endpoint:** `GET {baseUrl}/v1/convai/agents/{agent_id}`, nagłówek `xi-api-key: <klucz tenanta>`, bez ciała.

Fakty:

- [SPECYFIKACJA] operacja „Get Agent — Retrieve config for an agent"; odpowiedzi opisane w OpenAPI: tylko 200 i 422. Kody 401/404/429 nie są w specyfikacji opisane.
- [ZWERYFIKOWANE] `GET /v1/convai/agents/{agent_id}` z kluczem właściciela: 200, ciało z polami m.in. `agent_id`, `name`, `conversation_config`, `platform_settings`, `phone_numbers`, `workflow`, `access_info`, `version_id`.
- [ZWERYFIKOWANE] `GET /v1/convai/agents/agent_doesnotexist000000000000`: HTTP 404, ciało `{"detail":{"type":"not_found","code":"document_not_found","status":"document_not_found",...}}`.
- [ZWERYFIKOWANE] Klucz bez uprawnienia dostaje 401, nie 403: `GET /v1/user/subscription` zwróciło 401 z `status":"missing_permissions"` i komunikatem „The API key you used is missing the permission user_read". Format błędu jest więc czytelny maszynowo (`detail.status`). Zgodne z mapowaniem `UNAUTHORIZED` w BE-330. Tego endpointu nie sondowano dalej.
- [ZWERYFIKOWANE] Ten sam klucz (bez `user_read`) odczytał agenta, `GET /v1/convai/settings`, `GET /v1/convai/analytics/live-count` i `GET /v1/workspace/webhooks`. Klucz właściciela jest więc ograniczony (nie „all"), a mimo to wystarcza do odczytu agenta.
- [SPECYFIKACJA] Enum uprawnień klucza (`PermissionType`) zawiera m.in. `convai_read`, `convai_write`, `workspace_read`, `webhooks_write`, `user_read`. Najbardziej prawdopodobne minimum do `GET agent` to `convai_read`, ale **[NIEZNANE]**: nie sprawdzono tego na kluczu z samym `convai_read` (nie wolno było zmieniać konta i nie czytano zestawu uprawnień klucza; `GET /v1/user` wymaga `user_read`). Do potwierdzenia przez właściciela jedną ręczną próbą na świeżo utworzonym kluczu z samym `convai_read`.
- [NIEZNANE] 429: brak w dokumentacji i w OpenAPI; limitów żądań dla `GET agent` nie ustalono. Wystarczy zachować założenie BE-330 (limit per tenant 10/min, `RATE_LIMITED` przy 429 z ElevenLabs).
- [NIEZNANE] Zachowanie dla zepsutego (nieistniejącego) klucza: nie sondowano (pomocnik używa wyłącznie klucza właściciela). Dokumentacja ogólnie opisuje 401 dla złego klucza; w UI mapować każde 401 na `UNAUTHORIZED`.

Uwaga bezpieczeństwa dla BE-330: odpowiedź `GET agent` jest duża i zawiera pełną konfigurację agenta (prompt, narzędzia, nagłówki narzędzi jako lokatory sekretów, dane właściciela w `access_info`). Nie logować ciała, nie zwracać go do UI; wyciągać tylko wąskie pola (patrz „Dodatkowe fakty").

Alternatywa bez `agent_id`: `GET /v1/convai/settings` (workspace) potwierdza sam klucz [ZWERYFIKOWANE: 200], ale nie sprawdza agenta. Dla przycisku „Testuj połączenie" wystarczy `GET agent`.

## (b) Limity współbieżności i bieżące użycie

- [ZWERYFIKOWANE] **Użycie**: `GET /v1/convai/analytics/live-count` zwraca `{"count": <int>}` (liczba trwających rozmów); działa dla całego workspace, a z parametrem `agent_id` lub `agent_ids` zawęża do agentów (obie postacie odpytane, wynik 0 przy braku ruchu). [SPECYFIKACJA] opis: „The number of active ongoing conversations".
- [NIEZNANE] **Limit workspace** (liczba dozwolonych równoczesnych rozmów). Wyniki:
  - `GET /v1/convai/settings` nie ma pola z limitem (zweryfikowane klucze odpowiedzi: webhooks, retencje, `user_memory`, itp.).
  - `GET /v1/user/subscription` zwraca 401 `user_read` dla klucza właściciela, a jego schemat (`ExtendedSubscriptionResponseModel`) nie zawiera pola współbieżności. W OpenAPI istnieje model `SubscriptionExtrasResponseModel` z `convai_concurrency` („The Convai concurrency of the user"), ale **żadna operacja ani schemat go nie referencuje**, więc nie wiadomo, gdzie to pole jest zwracane (ani czy w ogóle).
  - Dokumentacja odsyła do strony cennika i estymatora współbieżności po limity planu ([burst pricing](https://elevenlabs.io/docs/eleven-agents/guides/burst-pricing.md), [pomoc](https://elevenlabs.io/docs/help-center/product/eleven-agents/how-many-eleven-agents-requests-can-i-make-and-can-i-increase-it.md): „Current limits for each plan are listed on the ElevenAgents pricing page"). Wartość zależy od planu; Enterprise ma limit niestandardowy.
- [ZWERYFIKOWANE] **Limit per agent** jest odczytywalny: `platform_settings.call_limits` w `GET agent` zawiera `agent_concurrency_limit` (-1 = brak), `daily_limit` (100000 domyślnie) i `bursting_enabled`. Na koncie testowym: -1 / 100000 / true. Jest to limit agenta, nie workspace.
- Wniosek: nie ma pewnego, weryfikowalnego sposobu na odczyt limitu workspace. Limit tenanta w naszej konfiguracji pozostaje wartością wpisywaną ręcznie przez administratora (zgodnie z OD-4). Bieżące użycie po stronie ElevenLabs można odczytać (live-count) jako dane poglądowe, ale nasz licznik slotów (BE-327) pozostaje źródłem prawdy, bo live-count nie zna naszych rozmów w fazie rejestracji i jest pobierany z opóźnieniem sieciowym.

## (c) Post-call webhook: per agent czy per workspace

Zweryfikowane na koncie testowym i w specyfikacji:

- [ZWERYFIKOWANE] `GET /v1/convai/settings` → `webhooks.post_call_webhook_id` = `null` (workspace nie ma domyślnego webhooka), a `GET agent` → `platform_settings.workspace_overrides.webhooks.post_call_webhook_id` jest ustawiony (wartość niewypisana), `events: ["transcript"]`, `transcript_format: json`. Czyli **webhook jest przypisany do agenta** i działa przy braku domyślnego webhooka workspace (potwierdza PoC).
- [SPECYFIKACJA] Ten sam kształt `ConvAIWebhooks` występuje na obu poziomach: ustawienia workspace (`/v1/convai/settings`) i nadpisanie agenta (`AgentWorkspaceOverrides.webhooks`).
- [DOKUMENTACJA] ([post-call webhooks](https://elevenlabs.io/docs/eleven-agents/workflows/post-call-webhooks.md)) Webhooki można włączyć dla wszystkich agentów workspace, a agent może wskazać inny, „that already exists in your workspace". Sekret generowany jest przy tworzeniu webhooka. Nagłówek: `ElevenLabs-Signature`, weryfikacja przez SDK (`construct_event`). Wymóg odpowiedzi 200. Auto-wyłączenie po co najmniej 10 kolejnych błędach, jeśli ostatni sukces był ponad 7 dni temu lub nigdy. Ponowienia przy błędach (harmonogram na osobnej stronie, niezbadany).
- [ZWERYFIKOWANE/SPECYFIKACJA] Webhooki workspace to **osobne zasoby**: `GET /v1/workspace/webhooks` (lista), `POST /v1/workspace/webhooks` (utworzenie), `PATCH/DELETE /v1/workspace/webhooks/{webhook_id}`, `POST …/{webhook_id}/test`. Lista na koncie testowym zawiera 1 webhook (`auth_type: hmac`, nie wyłączony, pola m.in. `webhook_url`, `events`, `retry_enabled`, `pending_retry_count`, `most_recent_failure_*`, `usage`); listing **nie zwraca sekretu**.
- [SPECYFIKACJA] Odpowiedź utworzenia (`WorkspaceCreateWebhookResponseModel`) zawiera `webhook_id` i `webhook_secret` (może być `null`). Sekret jest więc widoczny w odpowiedzi tworzenia; czy da się go podejrzeć później, dokumentacja nie mówi **[NIEZNANE]**. Format i długość sekretu nie są opisane w specyfikacji ani dokumentacji — walidacja w BE-322 („format i długość wg wartości z ElevenLabs") nie ma z czego wynikać; patrz wpływ na BE-322.
- [NIEZNANE] Limit liczby webhooków w workspace: ani OpenAPI, ani przeczytane strony dokumentacji go nie podają.
- [NIEZNANE] Przypisanie webhooka do agenta przez API (`PATCH agent`) nie było wykonywane (zakaz zapisów); zakładamy, że `workspace_overrides.webhooks` jest zapisywalne, bo to ten sam model w żądaniu (`AgentPlatformSettingsRequestModel`). Nasz produkt tego nie wymaga: webhook konfiguruje administrator tenanta w panelu ElevenLabs.

Wniosek dla OD-12: **webhook per agent jest możliwy**, więc webhook per tenant (adres `.../post-call/{tenantId}` + sekret tenanta) działa niezależnie od modelu konta. Przy koncie per tenant (OD-1) jest on i tak naturalny.

## (d) Zachowanie po przekroczeniu limitu współbieżności

- [DOKUMENTACJA] ([call queueing](https://elevenlabs.io/docs/eleven-agents/guides/call-queueing.md)) Gdy agent lub workspace osiągnie limit, „new calls are normally rejected immediately"; kod błędu, status ani komunikat nie są podane. Przekroczenie limitu dziennego (`daily_limit`) też kończy się natychmiastowym odrzuceniem i nie jest kolejkowane.
- [DOKUMENTACJA] **Kolejka (per agent)**: `platform_settings.queueing_config` (`enabled`, `wait_timeout_seconds` 1..1800, domyślnie 180, `hold_audio`). Dla nowo tworzonych agentów kolejka jest **włączona domyślnie**. Dzwoniący słyszy muzykę oczekiwania, łączy się automatycznie, kolejność FIFO, czas w kolejce nie jest rozliczany, a kolejkowany nie zajmuje slotu. Obsługiwane kanały: Twilio inbound, SIP trunk inbound, widget/SDK, WebSocket; **nieobsługiwane: połączenia wychodzące i batch, kanały tekstowe, Genesys, AudioCodes, Exotel, WhatsApp, SMS**. Po stronie rozmowy Twilio: dokumentacja kolejki mówi, że Twilio inbound jest wspierane, ale **nie opisuje, co zwraca `register-call`** podczas kolejkowania.
- [ZWERYFIKOWANE] Agent testowy: `queueing_config = {enabled: true, wait_timeout_seconds: 180}`, `call_limits = {agent_concurrency_limit: -1, daily_limit: 100000, bursting_enabled: true}`.
- [DOKUMENTACJA] **Burst** ([burst pricing](https://elevenlabs.io/docs/eleven-agents/guides/burst-pricing.md)): włączany per agent (`call_limits.bursting_enabled`; w specyfikacji domyślnie `true`). Połączenia ponad limit subskrypcji są przyjmowane do sufitu = min(3x limit, 300) (konta inne niż Enterprise: nie więcej niż 300), rozliczane dwukrotnie (0,08 USD → 0,16 USD za minutę), z niższym priorytetem STT/TTS (możliwe większe opóźnienie). „Calls exceeding the burst limit are rejected with an error" (chyba że włączona kolejka). Co dzieje się przy wyłączonym burście: strona nie mówi; z opisu kolejki wynika odrzucenie.
- [NIEZNANE] **Co zwraca `POST /v1/convai/twilio/register-call` przy odrzuceniu z powodu limitu.** OpenAPI i dokumentacja endpointu opisują tylko 200 (ciało: TwiML jako string) i 422. Brak kodów 429/4xx dla limitu. Sprawdzenie wymagałoby rejestracji rozmowy, więc jest poza zakresem (kryterium: bez wywołań płatnych). Skutki dla projektu: obsługa błędu register-call w `ElevenLabsVoicebot#connect` musi traktować dowolny nie-2xx (i błąd parsowania TwiML) jako awarię bota z fallbackiem do kolejki konsultantów (jak w BE-308), a nie zakładać konkretny kod.
- [NIEZNANE] Przy włączonej kolejce ElevenLabs: czy `register-call` odpowiada od razu TwiML-em z muzyką oczekiwania, czy blokuje odpowiedź do 180 s (to zderzyłoby się z naszym limitem czasu odczytu ≤ 4 s z BE-304 i z limitem webhooka Twilio). Ryzyko do zweryfikowania na koncie testowym ręcznie, przy kontrolowanej wartości limitu (np. `agent_concurrency_limit = 1`, dwie rozmowy testowe).

Wniosek: nasze limity (BE-327/328) muszą działać **przed** wywołaniem `register-call` i być niższe niż pojemność ElevenLabs, tak aby kolejka i burst ElevenLabs nigdy się nie uruchamiały (burst generuje koszt 2x, kolejka może opóźnić odpowiedź).

## (e) Regionalne adresy bazowe (rezydencja danych)

[DOKUMENTACJA] ([data residency](https://elevenlabs.io/docs/overview/administration/data-residency.md)):

- US (domyślny): `https://api.elevenlabs.io`
- UE: `https://api.eu.residency.elevenlabs.io`
- Indie: `https://api.in.residency.elevenlabs.io`
- Singapur: `https://api.sg.residency.elevenlabs.io`
- WebSocket: ten sam host z `wss://`.
- Osobne konto na izolowanym środowisku, osobny klucz API (klucz z `elevenlabs.io` nie zadziała); regionalny workspace startuje pusty (agent, narzędzia i webhooki trzeba utworzyć od nowa).
- Funkcja Enterprise. Ograniczenie przetwarzania do UE wymaga dodatkowo Zero Retention Mode (patrz analiza integracji, pkt 7.1).
- Strona referencyjna `register-call` wymienia serwery US, EU, India i Singapore, czyli regionalny adres bazowy dotyczy też register-call.
- [NIEZNANE]: czy ścieżki API w regionach są identyczne i kompletne (np. `live-count`); nie sondowano, bo nie ma regionalnego konta.

## Dodatkowe fakty istotne dla EPIC-35

1. **Agent odpowiada na pytania konfiguracyjne.** Jedno `GET agent` pozwala w „Testuj połączenie" sprawdzić (pola wąskie, [ZWERYFIKOWANE] na koncie testowym): czy `platform_settings.workspace_overrides.webhooks.post_call_webhook_id` jest ustawiony i czy `events` zawiera `transcript` (inaczej post-call nie zapisze transkryptu), `platform_settings.call_limits` (`agent_concurrency_limit`, `bursting_enabled`) i `platform_settings.queueing_config.enabled`. Pozwala to ostrzec administratora: „burst włączony" (koszt 2x), „kolejka ElevenLabs włączona", „limit agenta niższy niż limit w naszym systemie".
2. **Brak „testu" webhooka bez zapisu**: `POST /v1/workspace/webhooks/{id}/test` jest operacją zapisu/wysyłki, nie użyto jej i nie nadaje się do przycisku „Testuj połączenie".
3. **Uprawnienia klucza** to wąski zestaw: nazwy `convai_read`, `convai_write`, `workspace_read`, `webhooks_write`. Dla naszego produktu (register-call = `POST`) klucz tenanta musi mieć też uprawnienie do zapisu rozmów Twilio; dokładny zestaw dla `register-call` **[NIEZNANE]**: nie sondowano (POST zabroniony). Opis dla tenanta w UI powinien podawać „klucz z uprawnieniami: odczyt i zapis Agents (convai)", do potwierdzenia na koncie testowym.
4. **Stan konta właściciela (poglądowo):** workspace bez domyślnego webhooka post-call, 1 webhook HMAC, agent bez limitu, burst i kolejka włączone, `live-count` = 0.

## Wpływ na decyzje EPIC-35

### OD-1 (model konta)

Rekomendacja „konto (workspace) per tenant" zostaje, a nawet się wzmacnia: limit workspace nie jest odczytywalny z API (pkt b), więc wspólny workspace wymagałby ręcznie utrzymywanego sufitu platformy i nie daje sposobu weryfikacji. Nowe konsekwencje:

- **Region jest atrybutem konta tenanta**: klucz z regionu UE działa tylko na hoście UE (osobne środowisko). Aby wspierać tenantów z rezydencją danych, konfiguracja musi mieć pole `region` (US/EU/IN/SG; lista dozwolonych adresów w platformie, nie dowolny URL). To nie łamie OD-10 (SSRF), jeśli adres wynika z wyliczenia po regionie z listy platformy, ale **zmienia OD-10**: „tenant nie edytuje `base_url`" → „tenant wybiera region z listy, adres wyliczany przez platformę".
- Na kontach bez Enterprise dostępny jest tylko region US; UI powinien domyślnie ukrywać wybór regionu lub zaznaczać, że to funkcja Enterprise.

### OD-12 (webhook per tenant)

Rozstrzygnięte na tak: webhook post-call jest per agent (wskazanie webhooka z workspace), ma własny sekret, więc `.../post-call/{tenantId}` + sekret tenanta działa **nawet przy wspólnym koncie**, o ile każdy tenant ma własnego agenta z przypisanym własnym webhookiem. Wariant „trasa globalna routowana po tokenie sesji" jest potrzebny tylko dla wspólnego webhooka (agent bez własnego), czyli dla okresu przejściowego (BE-333). Otwarte: widoczność sekretu po utworzeniu i jego format (patrz BE-322).

### OD-5 (sufit platformy)

Pozostaje jako zabezpieczenie dla wspólnego konta, ale przy modelu OD-1 (konto per tenant) staje się pomocniczy: nie ma API do odczytu limitu workspace, więc sufit musi być wpisany ręcznie przez operatora i nie da się go automatycznie zweryfikować. Zalecenie: sufit globalny opcjonalny (domyślnie wyłączony) przy kontach per tenant; wymagany tylko, gdy istnieje tenant na wspólnym koncie platformy. Jeśli OD-5 nie zostanie zmienione, tekst „wymagana > 0 przy aktywnych tenantach" jest zbyt sztywny.

### OD-4 / OD-6 / OD-8 (uzupełnienia)

- OD-4: UI powinno ostrzegać, że limit tenanta ma być niższy niż limit planu ElevenLabs (którego API nie ujawnia); można dodatkowo porównać z `agent_concurrency_limit` odczytanym przy „Testuj połączenie".
- OD-6: potwierdza się decyzja o kolejce konsultantów po naszej stronie; kolejka ElevenLabs jest per agent, domyślnie włączona dla nowych agentów, i nie obsługuje wychodzących/batch. Zalecić administratorowi wyłączenie kolejki ElevenLabs i burstu dla agenta (albo ostrzegać o nich w teście połączenia), aby zachowanie było przewidywalne.

### Tickety, których opis trzeba zmienić

| Ticket | Zmiana |
|---|---|
| **BE-330** (Testuj połączenie) | Zafiksować endpoint: `GET /v1/convai/agents/{agent_id}`, 401 → `UNAUTHORIZED` (w tym `missing_permissions`), 404 → `AGENT_NOT_FOUND`. Dodać odczyt wąskich pól (webhook post-call ustawiony, `events` zawiera `transcript`, `call_limits`, `queueing_config`) i ostrzeżenia w odpowiedzi; zakaz logowania ciała. Region z konfiguracji. Minimalne uprawnienia klucza do potwierdzenia ręcznie. |
| **BE-323** (platforma + klient) | Adres bazowy wyliczany z regionu tenanta (lista dozwolonych hostów w `VoicebotPlatformProperties`), nie jeden `base-url`; uwaga: klucz jest związany z regionem. Błąd `register-call` (kod niedokumentowany) = awaria bota z fallbackiem. |
| **BE-321** (API konfiguracji) i **DB-109** (schemat) | Pole `region` (enum US/EU/IN/SG, domyślnie US) w konfiguracji tenanta; walidacja po stronie serwera. Weryfikacja zgodności regionu z kluczem przez „Testuj połączenie". |
| **BE-322** (sekrety) | Sekret post-call webhooka nie ma opisanego formatu ani długości w dokumentacji: usunąć „walidację formatu i długości wg wartości z ElevenLabs" (zostawić niepusty ciąg i rozsądną górną granicę). Sekret generuje ElevenLabs przy tworzeniu webhooka; administrator kopiuje go do naszej konfiguracji. |
| **BE-326** (post-call) | Bez zmiany zasadniczej: webhook per agent potwierdzony. Dopisać wymóg: administrator tworzy w swoim workspace webhook i przypisuje go agentowi (`workspace_overrides.webhooks`) z adresem zawierającym `tenantId`; odpowiedź 200 wymagana (auto-wyłączenie po ≥ 10 błędach). |
| **BE-327** (sloty) i **BE-328** (egzekwowanie) | Założenie „sufit platformy zawsze wymagany" zastąpić: sufit opcjonalny przy koncie per tenant. Slot pobierany przed `register-call` jest jedyną ochroną przed kolejką/burstem ElevenLabs; udokumentować, że nasza granica musi być niższa niż limit planu. |
| **BE-329** (widoczność) | Opcjonalnie: pole „użycie po stronie ElevenLabs" z `GET /v1/convai/analytics/live-count` (poglądowo, cache kilkanaście sekund, nie na każde żądanie); limitu workspace nie da się odczytać, więc nie obiecywać „wykorzystanie X z Y". |
| **BE-331** (import z env) | Import tenanta PoC ustawia `region = US` (PoC używa `api.elevenlabs.io`). |
| **FE-193 / FE-194** (UI) | Pole „Region" (lista), tekst o Enterprise dla regionów innych niż US, podpowiedź o uprawnieniach klucza, wyświetlanie ostrzeżeń z testu (burst, kolejka, brak transkryptu w webhooku). |
| **Tekst epiku** (sekcja „Do potwierdzenia…" i tabela OD-10, OD-12, OD-5) | Zastąpić wynikami z tej notatki; OD-10 doprecyzować o region. |

## Co pozostaje otwarte

1. Minimalny zestaw uprawnień klucza do `GET agent` (zwykle `convai_read`) i do `register-call`: wymaga ręcznej próby właściciela na kluczu z ograniczonymi uprawnieniami.
2. Kod i ciało odpowiedzi `register-call` przy przekroczeniu limitu (bez kolejki i bez burstu) oraz zachowanie przy włączonej kolejce (czas odpowiedzi): wymaga kontrolowanego testu z limitem agenta = 1; poza zakresem spike'u (rejestracja rozmowy jest płatna).
3. Czy limit workspace da się odczytać (pole `convai_concurrency` istnieje w schemacie, ale jest niepodpięte; `/v1/user/subscription` wymaga `user_read`).
4. Czy sekret webhooka można odczytać po utworzeniu, jego format i limit liczby webhooków.
5. Zachowanie 429 i limity żądań dla `GET agent`.
6. Pełna zgodność ścieżek API w regionach (brak konta regionalnego).
