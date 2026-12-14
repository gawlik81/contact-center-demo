# Analiza integracji z ElevenLabs (ElevenAgents)

Data analizy: 2026-12-07. Źródła: dokumentacja i cennik ElevenLabs (stan z tego dnia) oraz kod repozytorium. Niczego nie testowano na żywym koncie ElevenLabs.

## 1. Wnioski

| Obszar | Ocena | Rekomendacja |
|---|---|---|
| Voicebot | Wykonalne, duża wartość | **Wdrażać**, ElevenLabs na naszym Twilio (register-call) |
| Chatbot (kanały social) | Wykonalne | Wdrażać jako drugi etap |
| Chatbot WWW (widget) | Wykonalne, ale nie mamy takiego kanału | Osobna decyzja produktowa |
| Mailbot | Ograniczone: natywnie tylko Gmail | **Nie opierać na ElevenLabs**, użyć własnego LLM |
| ElevenLabs zamiast Twilio | **Niewykonalne** | Zostać przy Twilio |

## 2. ElevenLabs jako zamiennik Twilio

ElevenLabs nie jest operatorem ani platformą CPaaS. Numery trzeba przynieść z zewnątrz (Twilio albo SIP trunk: Telnyx, Vonage, Plivo, Infobip i inni). W API numerów jest import, brak zakupu.

W przeczytanej dokumentacji nie ma elementów, których używamy:

- softphone'u w przeglądarce dla konsultanta (u nas `@twilio/voice-sdk`),
- sterowania konferencją: hold, mute, transfer konsultacyjny, bridge,
- kolejek do konsultantów (ich call queueing dotyczy czekania na wolnego bota),
- nagrywania rozmów człowiek-człowiek,
- odsłuchu i wejścia supervisora w rozmowę głosową.

Jeżeli celem jest odejście od Twilio (koszt, uzależnienie), trzeba szukać innego CPaaS lub PBX, a ElevenLabs podłączyć obok przez SIP. To osobna, duża refaktoryzacja. Interfejs `TelephonyAdapter` istnieje, ale jest nieszczelny: TwiML w `IvrEngineServiceImpl`, webhooki zależne od konkretnej klasy adaptera, token głosowy, pobieranie nagrań, konfiguracja per tenant, softphone we froncie, wybór dostawcy globalny zamiast per tenant.

## 3. Voicebot

### Stan obecny

Węzeł IVR `VOICEBOT` działa turowo: `<Record>`, Whisper, reguły słów kluczowych z gotowymi odpowiedziami (`voicebot/app/nlu.py`), `<Say>`. Domyślnie wyłączony. ElevenLabs dałby rozmowę w czasie rzeczywistym z LLM, przerywaniem, bazą wiedzy i narzędziami.

### Sposoby podłączenia

| Wariant | Zalety | Wady |
|---|---|---|
| **Register-call** (zalecany) | Zachowujemy numery, webhooki i kontrolę nad połączeniem; backend zwraca TwiML z ElevenLabs; bez własnego mostu WebSocket | Brak wbudowanych transferów ElevenLabs; audio μ-law 8 kHz |
| Natywna integracja Twilio | Najprostsza, wbudowane transfery | ElevenLabs sam konfiguruje numer, więc omija nasz routing i IVR; dostaje klucze Twilio tenanta |
| SIP trunk | Niezależne od Twilio, G.722 | Więcej konfiguracji; statyczne IP tylko Enterprise |

### Przekazanie do konsultanta (kluczowy punkt)

Proponowany przepływ:

1. Agent ElevenLabs wywołuje narzędzie webhook `escalate` w naszym backendzie.
2. Backend publikuje istniejący `ContactQueuedMessage` i zapisuje kontekst rozmowy w `contact_event.metadata`, a UI konsultanta go wyświetla (pole `ivrVariables` w tej wiadomości nie ma dziś odbiorcy).
3. Backend przez Twilio REST przekierowuje połączenie klienta do konferencji oczekiwania `contact-{contactId}`.

To projekt na podstawie dokumentacji i kodu. **Wymaga potwierdzenia w PoC**, zwłaszcza przekierowanie trwającego połączenia ze strumienia do konferencji.

### Zakres prac

- Konfiguracja ElevenLabs per tenant, szyfrowana (wzorzec: `tenant_ai_config`), z UI.
- Nowy węzeł lub tryb IVR.
- Endpointy narzędzi i webhook post-call z weryfikacją `ElevenLabs-Signature`; zapis do `contact_transcription` i `contact_event`.
- Nagranie części z botem (dziś nagrywana jest tylko konferencja).
- Limit rozmiaru body w nginx (`/api/webhooks/` ma 1 MB; audio w webhooku przekroczy).
- Ścieżki pod `/api/webhooks/**` są już publiczne; potrzebne tylko testy.

Kampanie wychodzące bez konsultanta to osobny temat: nasz dialer wymaga `agentId` przy `initiateCall`.

## 4. Chatbot

Nie mamy czatu WWW; kanały to telefon, e-mail, Facebook, Instagram, WhatsApp.

- **Social:** wstawić bota przed `publishContactQueued` w `SocialMessageServiceImpl`, odpowiadać istniejącymi adapterami. Po stronie ElevenLabs:
  - REST `conversations/{id}/messages` (oznaczone jako alpha),
  - albo Custom Channel (webhook tekstowy z HMAC; tylko tekst, niedostępny w Zero Retention Mode).
- **Natywny WhatsApp ElevenLabs:** niezalecany, bo wymaga przeniesienia numeru do nich i omija naszą integrację z Meta. Messengera i Instagrama nie znaleziono.
- **Widget WWW:** gotowy do osadzenia, ale przekazanie czatu do człowieka udokumentowane jest przez Genesys. Przejęcie rozmowy przez monitoring API jest tylko w Enterprise. Nowy kanał oznacza migrację (CHECK na `contact.channel`), routing i UI.

Potrzebne w każdym wariancie: stan „obsługuje bot / człowiek”, eskalacja, zapis odpowiedzi bota jako wiadomości wychodzących.

## 5. Mailbot

Natywnie: tylko Gmail (trigger „New Email”, tryb szkicu lub automatycznej odpowiedzi). Nie znaleziono IMAP/SMTP ani Microsoft 365. Integracja Gmail działałaby obok naszych reguł routingu i kolejek.

Rekomendacja: bot w naszym łańcuchu (`EmailPollingServiceImpl`, `EmailContactCreator`, `EmailSendServiceImpl`) korzystający z LLM skonfigurowanego już w `tenant_ai_config`. Zacząć od szkiców do akceptacji przez konsultanta, potem automatyczne odpowiedzi dla wybranych kategorii. Konieczne zabezpieczenie przed pętlą autoresponderów.

## 6. Koszty

| Pozycja | Cena |
|---|---|
| Minuta rozmowy głosowej | $0,08 |
| Minuta w trybie burst (ponad limit) | $0,16 |
| Wiadomość tekstowa | $0,010 |
| LLM | osobno, według modelu (stawek nie sprawdzono) |
| Telefonia | nadal płacimy Twilio |

Plany: od $0 do $990 miesięcznie, Enterprise indywidualnie. Równoległe rozmowy: od 4 (Free) do 30-40 (Business; strony podają różne wartości). Na stronie cennika trwa promocja z datą końca 15 grudnia, warto sprawdzić ceny ponownie.

Źródła: [cennik agentów](https://elevenlabs.io/pricing/agents), [cennik API](https://elevenlabs.io/pricing/api).

## 7. Ryzyka i otwarte kwestie

1. **RODO i rezydencja UE.** Rezydencja danych tylko w Enterprise. Sama rezydencja gwarantuje miejsce przechowywania; ograniczenie przetwarzania do UE wymaga Zero Retention Mode i API ([data residency](https://elevenlabs.io/docs/overview/administration/data-residency.md)). ZRM (Enterprise) wyłącza m.in. Custom Channel, Gmail, batch calls i MCP. Warunków DPA nie czytano.
2. **Retencja** rozmów domyślnie 2 lata. Trzeba ją uzgodnić z naszymi zasadami retencji (EPIC-29).
3. **Język polski.** Potwierdzony dla TTS i transkrypcji wsadowej. Dla STT w czasie rzeczywistym i ustawień agenta dokumentacja mówi ogólnie o „90+ językach” lub „31 językach” bez wymienienia polskiego. Do sprawdzenia w PoC razem z opóźnieniem i czytaniem liczb.
4. **Obowiązek informacyjny.** Warunki ElevenLabs wymagają poinformowania o rozmowie z AI i nagrywaniu przed interakcją.
5. **Multi-tenancy.** Limit równoległości jest na workspace. Przy wspólnym koncie jeden tenant może zablokować pozostałych. Zalecane klucze per tenant albo własne limity.

## 8. Proponowane etapy

1. **PoC voicebota** (mały): jeden numer testowy, register-call, polski agent, eskalacja do kolejki. Kryteria: jakość i opóźnienie po polsku, działające przekazanie.
2. **Decyzja formalna:** plan, DPA, rezydencja UE, model kont per tenant. Dotyczy też otwartego pytania OQ-04 z `PRD.md` (build vs buy).
3. **Voicebot produkcyjny** (duży).
4. **Chatbot social** (średni).
5. **Mailbot na własnym LLM** (średni, niezależny od ElevenLabs).

## 9. Znalezisko poboczne w kodzie

`TwilioWebhookController.validateTwilioSignature` weryfikuje podpis wyłącznie globalnym `authToken`, mimo że tenant może mieć własne konto Twilio. Przy włączonej walidacji webhooki takiego tenanta powinny być odrzucane. Według analizy kodu `IvrEngineServiceImpl` tak samo pobiera nagrania voicebota globalnymi poświadczeniami. Nie odtworzono tego w działającym systemie. Warto zweryfikować przed PoC, bo register-call korzysta z tej ścieżki.
