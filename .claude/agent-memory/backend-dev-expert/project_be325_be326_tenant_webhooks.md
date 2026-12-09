---
name: be325-be326-tenant-webhooks
description: BE-325/BE-326 (EPIC-35) trasy escalate i post-call per tenant, VoicebotWebhookAuthenticator, budzet porazek, decyzje i pulapki
metadata:
  type: project
---

Trasy `POST /api/webhooks/elevenlabs/tools/{tenantId}/escalate` (ElevenLabsTenantToolController) i `/post-call/{tenantId}` (ElevenLabsTenantPostCallController) w `api.voicebot`, BEZ `@ConditionalOnVoicebotEnabled` (rozmowy w toku koncza sie przy kill switch=false). Stare trasy globalne (`ElevenLabsToolController`, `ElevenLabsPostCallController`) zostaja do BE-333.

- Uwierzytelnianie zyje w `domain.voicebot.VoicebotWebhookAuthenticator` (kontrolery api nie moga widziec `VoicebotRuntimeConfig`, regula S1). `authenticateTool(rawTenantId, header)` -> boolean; `postCallVerifier(rawTenantId)` -> `PostCallVerifier` (secretMissing/headerAcceptable/verify). Dummy digest/HMAC dla nieznanego tenanta; tenant z URL tylko do odczytu konfiguracji (provider.find sam ustawia/przywraca TenantContext).
- Budzet porazek (`voicebot.webhook.auth-failure-budget-per-minute`, 300): po wyczerpaniu tenant niedawno NIEuwierzytelniony nie dostaje `find` (ochrona przed zalewem losowych UUID); `recentlyAuthenticated` dopisywany tylko po sukcesie.
- `ElevenLabsSignatureVerifier` (static, sekret per wywolanie); `ElevenLabsWebhookSignature` (legacy) deleguje.
- `escalate(expectedTenantId, token, ctx)` i `process(expectedTenantId, body)`: sesja innego tenanta = jak nieznana. Handler tool (`ElevenLabsToolRequestHandler`) wspolny, tworzony `new` w kontrolerach (nie bean), bo test legacy importuje tylko kontroler.
- Decyzje/odstepstwa: tool + wylaczona konfiguracja = 401 (literalnie z ticketu) mimo BE-324 "eskalacja do konca sesji" - sprzecznosc w ticketach, zgloszona; post-call przyjmuje wylaczona konfiguracje. 503 dla istniejacej konfiguracji bez sekretu webhooka to (swiadomy, wg ticketu) maly oracle.
- PUBLIC_PREFIXES / SecurityConfig / CrossTenantAspect: `/api/webhooks/` juz je pokrywal, zmieniono tylko komentarze.

**Why:** bramka scalenia EPIC-35 (bot dla tenantow z panelu musi miec dzialajaca eskalacje i post-call). **How to apply:** przy BE-333/BE-331 usuwac legacy trasy; przy zmianie semantyki wylaczonej konfiguracji zmienic `config.enabled()` w `authenticateTool`.
