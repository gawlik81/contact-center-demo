package com.twiliovoicereactnative;

import static com.twiliovoicereactnative.CallScreenRules.Phase.ENDED;
import static com.twiliovoicereactnative.CallScreenRules.Phase.IN_CALL;
import static com.twiliovoicereactnative.CallScreenRules.Phase.RINGING;

import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

/**
 * Tests of the call screen rules added by the SDK patch (MOB-024): which call the screen above the
 * lock screen is about, and what text of the call it may show. Run by scripts/test-native.sh.
 */
public final class CallScreenRulesTest {
  private static final UUID FIRST = new UUID(0, 1);
  private static final UUID SECOND = new UUID(0, 2);

  private static void check(boolean condition, String what) {
    if (!condition) {
      throw new AssertionError(what);
    }
  }

  private static CallScreenRules.Candidate call(UUID uuid, CallScreenRules.Phase phase) {
    return new CallScreenRules.Candidate(uuid, phase);
  }

  private static UUID selected(UUID requested, CallScreenRules.Candidate... candidates) {
    final CallScreenRules.Candidate result =
      CallScreenRules.select(requested, Arrays.asList(candidates));
    return null == result ? null : result.uuid;
  }

  public static void main(String[] args) {
    // no call, no screen: also a restored screen after the process died
    check(null == CallScreenRules.select(FIRST, Collections.emptyList()), "no records closes");
    check(null == selected(FIRST, call(FIRST, ENDED)), "an ended call closes");
    check(null == selected(null), "no request and no records closes");

    check(FIRST.equals(selected(FIRST, call(FIRST, RINGING))), "the requested invite");
    check(SECOND.equals(selected(SECOND, call(FIRST, RINGING), call(SECOND, RINGING))),
      "the requested one of two invites");
    check(SECOND.equals(selected(FIRST, call(FIRST, ENDED), call(SECOND, RINGING))),
      "another invite when the requested one ended");
    check(FIRST.equals(selected(SECOND, call(FIRST, IN_CALL), call(SECOND, RINGING))),
      "a second invite does not take over a call in progress");
    check(FIRST.equals(selected(null, call(FIRST, IN_CALL))), "no request finds the live call");

    final String dot = "\u2022\u2022\u2022";
    for (final String label : new String[] {
      dot, dot + " " + dot + " 789", "Sales \u00b7 " + dot + " " + dot + " 789",
      "Linia 2000 \u00b7 " + dot}) {
      check(label.equals(CallScreenRules.maskedLabel(label)), "masked form shown: " + label);
    }
    // the digits of the refused values are placeholders, not a real number
    for (final String label : new String[] {
      null, "", "Jan Kowalski", "+00000000000", "Jan Kowalski " + dot + " " + dot + " 789",
      dot + " " + dot + " 7890", "Sales \u00b7 " + dot + " " + dot + " 789 Jan",
      "Sales\n\u00b7 " + dot, "x".repeat(41) + " \u00b7 " + dot}) {
      check(null == CallScreenRules.maskedLabel(label), "refused: " + label);
    }
    check(CallScreenRules.blankNearFace(IN_CALL, true), "earpiece call blanks near the face");
    check(!CallScreenRules.blankNearFace(IN_CALL, false), "speaker or headset does not");
    check(!CallScreenRules.blankNearFace(RINGING, true), "ringing does not");
    check(!CallScreenRules.blankNearFace(ENDED, true), "ended does not");
    System.out.println("CallScreenRulesTest: OK");
  }
}
