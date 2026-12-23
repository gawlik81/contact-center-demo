---
name: project_be350_mobile_devices
description: BE-350 (EPIC-36 W1) rejestr urzadzen mobilnych agenta - dekorator terminatora sesji, wazność z rodziny refresh, sciezki bez TenantContext
metadata:
  type: project
---

BE-350: pakiet `domain/mobiledevice` (MobileDeviceService/Revoker/Retention w jednej klasie `MobileDeviceServiceImpl`), kontroler `api/mobiledevice`.

- Haki `SessionCloseReason` = dekorator `MobileDeviceRevokingSessionTerminator` (@Primary, owija bean `webSocketSessionTerminatorImpl`), afterCommit + REQUIRES_NEW; zamiast edycji 11 miejsc wywolan.
- Wazność urzadzenia liczona w SQL (EXISTS po refresh_token: user_id + (session_id OR token_id)), nie z `revoked_at`; leniwe sprzatanie w `findActiveDevice` i przy odrzuconym refresh (`AuthServiceImpl.mobileDeviceRevoker`, field injection `required=false` zeby nie ruszac 8 testow konstruujacych serwis).
- Repo przyjmuje tenantId jawnie i woła `set_tenant_context` (sciezki bez TenantContext: refresh, joby, hooki).
- EXPLAIN: bez migracji (idx_refresh_token_user_id + idx_amd_auth_session wystarczaja).
- FullApplicationContextStartupTest: lista jobow @SchedulerLock + licznik @Scheduled (30) trzeba aktualizowac przy nowym jobie.

**Why:** ADR-18, review DB-125 M1 (FORCE RLS cicho zwraca 0 wierszy bez GUC).
**How to apply:** BE-352/353/354/355/358 korzystaja z `MobileDeviceService` (findActiveDevice, findLiveDevices, touchLastSeen, isSessionBoundToActiveDevice).
