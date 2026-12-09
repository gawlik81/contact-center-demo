# BE-301: spike przekierowania rozmowy z bota do konferencji

Data testów: 2026-12-08. Status: **GO (decyzja właściciela, 2026-12-08)**.

## Wynik

Trwające połączenie obsługiwane przez ElevenLabs (register-call) można przenieść do konferencji Twilio przez REST. 5 z 5 prób: obie strony w konferencji, dźwięk w obie strony potwierdzony ręcznie, bez zerwania połączenia klienta.

## Układ testu (różnice względem docelowego)

- Połączenie **wychodzące** (Twilio dzwoni do klienta, TwiML podany w żądaniu), a nie przychodzące. Numer, webhooki i tunel bez zmian.
- Konsultant: tymczasowa strona w przeglądarce (Twilio Voice SDK 2.18.1), **nie panel agenta**. Panel odrzuca połączenia bez sesji z aplikacji (`softphone.service.ts`, `handleIncomingCall`), więc zostanie sprawdzony po BE-306.
- Przekierowanie wyzwalane ręcznie, a nie narzędziem `escalate`.
- Konferencja bez nagrywania, callbacków i `waitUrl` (domyślna muzyka Twilio).

## Pomiary

| Próba | Żądanie przekierowania [s] | Klient w konferencji [s] | Konsultant w konferencji [s] |
|---|---|---|---|
| 1 | 0,30 | 3,75 | 8,55 |
| 2 | 0,18 | 3,48 | 8,26 |
| 3 | 0,43 | 3,61 | 6,67 |
| 4 | 0,41 | 3,68 | 6,01 |
| 5 | 0,20 | 3,47 | 5,58 |

- „Klient w konferencji” obejmuje odtworzenie komunikatu `<Say>` „Łączymy z konsultantem, proszę czekać.”.
- Czas konsultanta obejmuje ręczne kliknięcie „Odbierz”.
- **Czas do usłyszenia komunikatu nie został zmierzony** (żadna próba go nie zapisała). Proponowany próg 3 s z EPIC-34 pozostaje do sprawdzenia w BE-310.

## Odpowiedzi na punkty „do weryfikacji”

- **Endpoint:** `POST https://api.elevenlabs.io/v1/convai/twilio/register-call`, nagłówek `xi-api-key`.
- **TwiML (zamaskowany):**

  ```xml
  <Response><Connect><Stream url="wss://api.elevenlabs.io/v1/convai/conversation"><Parameter name="conversation_id" value="***" /></Stream></Connect></Response>
  ```

  `conversation_id` jest dostępny od razu w TwiML, więc backend może go powiązać z kontaktem.
- **REST `update` na połączeniu ze strumieniem:** działa.
- **Konwersacja ElevenLabs po przekierowaniu:** status `done`, `termination_reason` = „Call ended by remote party”. Przekierowania nie da się więc po tym polu odróżnić od rozłączenia przez klienta; stan eskalacji musi trzymać nasz backend.
- **Zapowiedź przed przekazaniem:** bot zapowiada, jeśli prompt to opisuje (3 z 3 prób po zmianie promptu). Przy wyzwalaniu narzędziem trzeba sprawdzić, czy zdąży dokończyć zdanie.
- **Wariant 2 (`<Redirect>` / czasowniki po `<Connect>`):** nietestowany. Wymaga narzędzia `end_call` w agencie, a wariant 1 wystarcza.

## Jakość po polsku (ocena wstępna)

Właściciel: bot przez telefon czytał poprawnie (kwota 1249,50 zł, data, godzina). To ocena ze słuchu z kilku rozmów, **nie** pomiar z BE-310 (min. 40 próbek). Rozpoznawanie liczb dyktowanych przez klienta nie było sprawdzane.

## Zalecenia dla BE-306 i BE-308

- Wariant 1: REST `update` z TwiML konferencji `contact-{contactId}`.
- Kolejność (propozycja, nietestowana w aplikacji): zapis kontekstu i stanu eskalacji, przekierowanie klienta, potem publikacja `ContactQueuedMessage`, żeby konsultant nie był dzwoniony, zanim klient trafi do konferencji.
- Prompt agenta: zapowiedzieć przekazanie, dopiero potem wywołać `escalate`.

## Nadal otwarte

- Czy i kiedy przychodzi post-call webhook (spike nie miał serwera webhooków) → BE-307.
- Połączenie przychodzące i panel agenta → BE-305, BE-306, BE-310.
