---
name: epic-36-mobile-app
description: EPIC-36 agent mobile app (React Native, Twilio Voice) - owner decisions, backend constraints that drove ADR-16..22, MFA enforcement gap
metadata:
  type: project
---

Planned 2026-12-12 in `EPIC-36-PLAN.md` (ADRs there as ADR-16..22, summary in ARCHITECTURE.md §12). Next ADR: ADR-22. No tickets written yet.

**Owner decisions (do not renegotiate):** React Native; in-app VoIP via Twilio Voice; incoming calls ring from the first release even in background / locked screen; outbound actions = campaign record dial/skip (preview AND progressive), scheduled callback, SMS, e-mail.

**Why the backend must change:** ringing is WS-only and Twilio dials the agent only after REST `/answer`; presence = live WS session (auto-OFFLINE after 90 s); BUSY/AFTER_CONTACT are set by the web client; web softphone rejects unexpected Twilio legs.

**Security finding (verify if still open):** `mfaVerified` is issued but read by no server-side code; `refresh` always issues false.

**How to apply:** run the W0 spike (push on killed app, FCM v1 credential via API, CallKit auto-accept) before treating ADR-17/19/20 as settled; open questions Q-1..Q-14 are in the plan §14.
