---
name: be375-mfa-secret-encryption
description: BE-375 szyfrowanie app_user.mfa_secret; pulapki set_config na puli, wspolny klucz szyfrowania w testach, konwerter na AppUser
metadata:
  type: project
---

Po review: atrybut encji = wartosc z kolumny, deszyfrowanie tylko w `MfaService.verifyCode`; klucz sprawdzany kanarkiem (V165 `app_encryption_key_canary`). V164 tylko poszerza kolumne; dane szyfruje `MfaSecretEncryptionBackfill` przy kazdym starcie (klucz nie trafia do bazy). Dlugosc <= 32 = jawne ziarno (`MfaSecretConverter.reveal`), dluzsze = szyfrogram.

**Pulapki (wyszly w testach):**
- `set_config('app.current_tenant_id', ..)` (takze lokalny) zostawia `''` na polaczeniu z puli; pod rola bez BYPASSRLS kolejne zapytanie bez tenanta pada na `''::uuid`. Backfill usuwa swoje polaczenie z puli.
- Testy dziela baze: jeden klucz (`JpaTestContext.TEST_ENCRYPTION_SECRET` = `src/test/resources/config/application.yml`), rozny od domyslnego. Profil prod odmawia domyslnego klucza (`EncryptionSecretGuard`); local-demo (profil prod) ma `APP_ENCRYPTION_ALLOW_DEFAULT_KEY=true` w compose.
- Konwerter z argumentem w konstruktorze na `AppUser`: surowy bootstrap Hibernate w tescie wymaga `hibernate.resource.beans.container`.
