---
name: project-be359-mobile-acw
description: BE-359 (EPIC-36) serwerowy AFTER_CONTACT agenta mobilnego i auto-powrot na AVAILABLE - kolejka Redis ZSET, CAS po status_changed_at, znacznik nogi telefonu dla dialera
metadata:
  type: project
---

BE-359: pakiet `domain/aftercontact`. `MobileAfterContactService` slucha `AgentLegEndedEvent` (tylko `COMPLETED`) i robi CAS `BUSY -> AFTER_CONTACT` (`UserService.endMobileCall`); czas ACW z `tenant.mobile_after_contact_seconds` (V176, 0..600, domyslnie 30; 0 = BUSY -> AVAILABLE od razu, bez AFTER_CONTACT, jeden event).

- Auto-powrot: Redis ZSET `cc:acw:due` (member `tenant|agent|sinceMicros`) + `MobileAfterContactReturnJob` (ShedLock, 5 s). CAS `returnFromAfterContact` pinuje status ORAZ `status_changed_at` - reczna zmiana, BREAK, OFFLINE i nowa rozmowa uniewazniaja wpis. Utrata Redis = agent zostaje w AFTER_CONTACT (jak przed BE-359). Nie skanowac `app_user` (nie odroznisz serwerowego ACW od recznego).
- MOBILE wykrywane po nodze, nie po kolumnie `voice_endpoint`: ring-first = sam event nogi; dialer/outbound = znacznik `cc:acw:phone-leg:{t}:{a}` zapisywany w `TwilioTelephonyAdapter.dialAgentIntoConference` (adres z resolvera), konsumowany w `DialerCallbackHandlerImpl.cleanupRedisKeys` po przejsciu AFTER_CONTACT.
- Pulapka testow: `FullApplicationContextStartupTest` ma twarda liczbe `@Scheduled` (31 po BE-359) i liste beanow `@SchedulerLock`; `SchedulerLockCoverageTest` wymaga wiersza w tabeli `documentation/tech/04-backend.md`; `IllegalArgumentException` w serwisach zabronione (uzyj BusinessValidationException).
- Brak zmiany payloadu WS/AMQP (reason null) - bez nowych wierszy w ws-golden.
- Poza zakresem (BE-360/BE-433): reczne/dialerowe polaczenia wychodzace do MOBILE nie ustawiaja BUSY (ring-first dla nich).

## Poprawki po review (4/5)
- Znacznik nogi telefonicznej = callId (consume porównuje callId, TTL 2h tylko GC); CAS (`endMobileCall`) PRZED zaplanowaniem powrotu; dialer planuje po commit (`runAfterCommit`).
- Zapis sesji Redis w `endMobileCall`/`returnFromAfterContact` warunkowy (re-read statusu z DB).
- `retryLater` (przesuwa score, brak głodzenia partii), metryki `dropped` i `not_busy`, Clock zamiast Instant.now().
