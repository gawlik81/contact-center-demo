---
name: be433-review
description: BE-433 dialer/callback ring-first review (2026-12-31, 3/5) and the race points to re-check
metadata:
  type: project
---

Review of uncommitted BE-433 (2026-12-31): 3/5. Must-fix: web answer returns 200 for a phone-ringing call (web tab goes ACTIVE, its hangup kills the customer); web reject passes once the leg is ENDED but not yet taken over. Should-fix: reassignCallAgent is a non-CAS session write, takeover retry unbounded, ineligible transfer target can strand the customer (queue-less contact), resolver error in DialerAgentLegs.ring drops a WEB call.

**Why:** Redis CallSession is read-modify-write from webhooks and services alike; any new writer widens the lost-update window.

**How to apply:** on later telephony reviews check what the web tab does with every 200/409 the server returns for a MOBILE agent.

Re-review 2026-12-31 (3.5/5, web takeover added): earlier must-fixes closed. New must-fixes: CallEventEnricher unicasts CALL_OUTBOUND ignoring the webOffer=false metadata; webOfferCancelled calls userService on the customer status webhook thread, which has no TenantContext (tests hide it by setting one in setUp).

**Check next time:** any event has two consumers (RabbitToWebSocketRelay and CallEventEnricher); TwilioWebhookController clears TenantContext before handleWebhookStatusUpdate.
