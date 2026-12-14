# Voicebot (ElevenLabs): dokumentacja

Voicebot to agent głosowy ElevenLabs, który obsługuje połączenie przychodzące w węźle IVR `VOICEBOT` i w razie potrzeby przekazuje je konsultantowi. Konfiguracja jest osobna dla każdego tenanta (EPIC-34 PoC, EPIC-35).

Stan opisu: kod na gałęzi `feature/tenant-voicebot-config` (grudzień 2026).

| Dokument | Dla kogo | Zawartość |
|---|---|---|
| [voicebot-admin.md](voicebot-admin.md) | `ADMIN` tenanta, `SUPER_ADMIN` platformy | włączenie agentów AI, konfiguracja w ElevenLabs i w panelu, limity, sekrety, diagnostyka |
| [voicebot-developer.md](voicebot-developer.md) | programiści | architektura, przebieg rozmowy, model danych, API i webhooki, Redis, bezpieczeństwo, testy, ograniczenia |
| [voicebot-operations.md](voicebot-operations.md) | operacje | zmienne środowiskowe, przełącznik awaryjny, nginx/ngrok, metryki, logi, wdrożenie i wycofanie |

Materiały historyczne (analiza i spike'i, nie opisują bieżącej konfiguracji):
[analiza integracji](elevenlabs-integration-analysis.md), [spike przekierowania BE-301](poc-spike-redirect.md), [spike per tenant BE-318](multitenant-spike.md), [plan testów PoC](poc-test-plan.md).

Procedury wdrożeniowe: [`DEPLOYMENT.md`](../../DEPLOYMENT.md), sekcje 31.1 i 31.2. Część treści 31.1 dotyczy okresu przejściowego PoC; rozbieżności wymienia [voicebot-operations.md](voicebot-operations.md#8-nieaktualne-fragmenty-deploymentmd).

> **Etykiety w panelu ElevenLabs** (nazwy pól, przycisków i zakładek) nie zostały zweryfikowane na żywym koncie, chyba że wyraźnie napisano inaczej. Tam, gdzie to możliwe, podana jest też nazwa pola API.
