---
name: fe221-call-action-failures
description: FE-221 softphone action failures - hangup/bridge/cancel wait for the server (ENDED is not optimistic), runAction/pending pattern
metadata:
  type: project
---

FE-221: `SoftphoneService` shows `ENDED` (and so starts ACW) only after the server confirms a hang-up, bridge or consultation cancel; hold/mute stay optimistic with rollback. Failures go out on `actionFailed$`, copy is picked in `call-action-error-message.ts`, `CallLifecycleService` shows the single toast.

**Why:** an optimistic ENDED cannot be rolled back (AFTER_CONTACT + wrapping tab fire immediately) while the customer may still be on the line.

**How to apply:** tests that call `hangupCall()`/`hangupOrReject()` must flush `/hangup` before expecting ENDED. New call actions go through `runAction` (pending flag, 30 s timeout, `SKIP_ERROR_TOAST`). FE-217 will replace the hang-up request behind `rejectCall`.

Fix round (2026-12-30): an attended bridge that succeeds server-side but loses its response leaves the initiator with no WS event, and the original contact's Twilio SID is the customer's leg. So while the bridge is in flight or unconfirmed (`isHangupBlocked()`), nothing may POST hangup on the original contact (tab close is blocked); 409/404 on retry or 403/404 on cancel means "handed over". Workaround until the backend makes bridge idempotent and notifies the initiator.

`CALL_CONSULT_CANCELLED` goes to both sides: the consulted agent (tab has `originalContactId`) drops tab and session; the initiator keeps tab and drafts. A bridge/cancel 404 never means "handed over" (only 409 on bridge retry, non-MFA 403 on cancel).
