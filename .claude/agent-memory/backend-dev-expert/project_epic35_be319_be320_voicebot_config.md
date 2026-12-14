---
name: epic35-be319-be320-voicebot-config
description: EPIC-35 BE-319/BE-320 - TenantVoicebotConfig, VoicebotConfigProvider/Availability, tenant.ai_agents_enabled; kontrakty dla BE-321+ i pulapki testow
metadata:
  type: project
---

BE-319 (pakiet `domain.voicebot`): encja `TenantVoicebotConfig` (pola `apiKey`/`webhookSecret` z `EncryptedStringConverter`, walidujace settery odrzucaja blank PRZED szyfrowaniem), `TenantVoicebotConfigRepository` (package-private; kazda metoda sama ustawia GUC z jawnego tenantId; `save`/`deleteByTenantId` publikuja `VoicebotConfigChangedEvent`), `VoicebotConfigProvider` (`find`, `isAiAgentsAllowed`, `invalidate`; Caffeine 60 s, cache negatywny), `VoicebotRuntimeConfig` (rekord bez sekretow w toString), `VoicebotAvailability#isActive` (fail closed), `VoicebotConfigInvalidationPublisher` (AFTER_COMMIT -> lokalnie + `CacheInvalidationChannel.VOICEBOT_CONFIG`).
BE-320: `Tenant.aiAgentsEnabled`, `TenantService#isAiAgentsEnabled`, `UpdateTenantRequest/CreateTenantRequest.aiAgentsEnabled`, `TenantResponse.aiAgentsEnabled`, audyt `TENANT_AI_AGENTS_CHANGED` publikowany programowo (nie @Audited).

**Why:** kolumna zamiast klucza w `tenant.config`, bo `/config` jest dla ADMIN/SUPERVISOR; flaga ma jedna droge zapisu (PATCH /api/tenants/{id}, SUPER_ADMIN + druga warstwa w serwisie).
**How to apply:** BE-321+ uzywaja `VoicebotConfigProvider`/serwisu w `domain.voicebot`; zapis konfiguracji = `repository.save` (zdarzenie invalidacji idzie samo). Pulapki testow: harness `RealHibernateFixture` nie ma tlumaczenia wyjatkow (dodaj `PersistenceExceptionTranslationPostProcessor` + `HibernateJpaDialect` jako translator, wtedy ISE z TenantContext staje sie `InvalidDataAccessApiUsageException`); hbm2ddl=none w harnessie (validate osobnym testem); Spring Data w harnessie przez `@EnableJpaRepositories(basePackageClasses=...)`; `Mockito.reset` przy ponownym stubowaniu mocka rzucajacego.
