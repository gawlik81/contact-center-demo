---
name: fe225-fe223-review
description: Review of FE-225/FE-223 (2027-01-01) - 3.5/5; open findings in the unconfirmed-answer flow of SoftphoneService
metadata:
  type: project
---

FE-225 AC met. FE-223 reviewed on uncommitted worktree fe225: 3.5/5.
Open at review time (verify before re-flagging): adoptAnswer can take another tab's call as own (FE-226 risk);
CALL_ANSWERED_BY_AGENT after the 10 s leg hold is not remembered; `answerUnchecked` claims audio with no leg.

**Why:** `answerUnconfirmed` doubles as "leg held back" and "request open"; those diverge at ANSWER_LEG_HOLD_MS.
Server sends CALL_ANSWERED_BY_AGENT *before* the /answer response, and it carries no originating tab.

**How to apply:** in any answer-flow change, probe events arriving between 10 s and 30 s, and a second tab.
Related: [[be433-review]].

Re-review (2027-01-01): 3/5. Implementer chose "drop the card when no connected leg" (adoptAnswer removed).
Open then: single-tab lost response strands the caller (FE-136 replay restores only a `callNotRestored` card, no hang-up);
the tab's own CALL_ANSWERED_BY_AGENT suppresses the 10 s leg fallback; events during the session check are lost.
Suggested fix: keep ringing while this tab's leg is still pending, drop only on Twilio `cancel`.

Third review (2027-01-01): 4/5, R1-R4 closed. Asked before merge: settleAnswer lacks isLiveCall guard (leg cancel + CALL_HANGUP
before the 200 closes the ACW tab). Follow-ups: stale answer error clears the next call's 10 s fallback; answerNotVerified wording.
