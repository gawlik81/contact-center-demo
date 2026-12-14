---
name: e2e-restricted-role-class-order
description: mvn verify - E2E pod rola RLS pada na starcie kontekstu (uuid "") zaleznie od kolejnosci klas testowych
metadata:
  type: feedback
---

Pelne E2E pod rola z RLS (`ElevenLabsPocFlowE2ETest`, `VoicebotMultiTenantIsolationE2ETest`) maja `@MockitoBean SuperAdminBootstrapRunner`.

**Why:** dodanie testow (BE-338) zmienilo kolejnosc klas i start kontekstu padal "invalid input syntax for type uuid: """: wspolna baza ma setki tenantow, kod startowy zostawia pusty GUC na polaczeniu z puli, potem zapytanie o SUPER_ADMIN. Klasa sama przechodzila. Zalezne od kolejnosci jest tez `noSecretInResponsesLogsOrAuditLog` (padl raz na czystym HEAD: leaked TRACE bind logs).

**How to apply:** nowa klasa E2E pod rola ograniczona potrzebuje tego samego mocka; czerwony start kontekstu tylko w pelnym przebiegu to nie musi byc twoja regresja.
