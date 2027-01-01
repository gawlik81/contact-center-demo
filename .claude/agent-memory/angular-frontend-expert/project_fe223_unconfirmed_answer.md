---
name: fe223-unconfirmed-answer
description: FE-223/FE-225 - an answer with no usable response is checked against /session, never adopted without connected audio; outbound call 409 codes come in error or code
metadata:
  type: project
---

FE-223: on network error / timeout / 5xx from `/answer`, `SoftphoneService` asks `GET /telephony/calls/{contactId}/session`. An `open` Twilio leg in this tab proves the answer was its own; only a cancelled leg proves it was not (`answerLost$`). In between the card rings again (no `/hangup` possible) and "Answer" retries; 404/403 drops it.

**Why:** re-review (3/5): dropping on `answeredByAgent` alone stranded single-tab callers. Before that, CR reproduced a tab taking over a call answered in another tab; its hang-up would drop that customer (FE-226). The server records answers per agent, not per tab, so never auto-accept on `answeredByAgent` / `CALL_ANSWERED_BY_AGENT` alone.

**How to apply:** adopting a lost-response answer needs a backend per-tab answer request id. `answerRequestOpen` (request not returned) differs from `answerUnconfirmed` (leg held back, ends at 10 s). Telephony handlers put the code in `code`, domain 409s in `error`. Related: [[fe221-call-action-failures]], [[be433-offer-withdrawn]].
