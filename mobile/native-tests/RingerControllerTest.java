package com.twiliovoicereactnative;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tests of the ringer rules added by the SDK patch (MOB-021). Plain Java with a main method, run by
 * scripts/test-native.sh.
 */
public final class RingerControllerTest {
  private static final class FakePhone implements RingerController.Device, RingerController.Timer {
    int mode = RingerController.MODE_NORMAL;
    boolean sound = false;
    boolean ringtone = true;
    boolean vibration = false;
    Runnable silenceTrigger = null;
    Runnable scheduled = null;
    long delay = 0;
    final List<String> log = new ArrayList<>();

    @Override public int ringerMode() { return mode; }
    @Override public boolean hasRingtone() { return ringtone; }
    @Override public void playWaitingTone() { log.add("tone"); }
    @Override public void vibrateOnce() { log.add("once"); }
    @Override public void startSound() { sound = true; log.add("sound"); }
    @Override public void startVibration() { vibration = true; log.add("vibration"); }
    @Override public void startSilenceTriggers(Runnable onSilence) { silenceTrigger = onSilence; }
    @Override public void release() {
      sound = false;
      vibration = false;
      silenceTrigger = null;
      log.add("release");
    }
    @Override public void schedule(Runnable task, long delayMs) { scheduled = task; delay = delayMs; }
    @Override public void cancel(Runnable task) { if (scheduled == task) { scheduled = null; } }

    boolean ringing() { return sound || vibration; }
  }

  private static final UUID FIRST = new UUID(0, 1);
  private static final UUID SECOND = new UUID(0, 2);

  private final FakePhone phone = new FakePhone();
  private final RingerController ringer = new RingerController(phone, phone);

  private static void check(boolean condition, String what) {
    if (!condition) {
      throw new AssertionError(what);
    }
  }

  private void normalModeRingsAndVibrates() {
    ringer.start(FIRST, false);
    check(phone.sound && phone.vibration, "normal mode: sound and vibration");
    check(phone.silenceTrigger != null, "buttons are watched");
  }

  private void vibrateModeOnlyVibrates() {
    phone.mode = RingerController.MODE_VIBRATE;
    ringer.start(FIRST, false);
    check(!phone.sound && phone.vibration, "vibrate mode: vibration only");
  }

  private void silentModeDoesNothing() {
    phone.mode = RingerController.MODE_SILENT;
    ringer.start(FIRST, false);
    check(!phone.ringing() && phone.scheduled == null && phone.silenceTrigger == null,
      "silent mode: nothing");
  }

  private void stopOfTheRingingInviteSilences() {
    ringer.start(FIRST, false);
    ringer.stop(FIRST);
    check(!phone.ringing() && phone.scheduled == null, "stopped, no timer left");
  }

  private void stopOfAnotherInviteKeepsRinging() {
    ringer.start(FIRST, false);
    ringer.stop(SECOND);
    check(phone.ringing(), "the other invite does not stop the ringer");
  }

  private void stopAllSilences() {
    ringer.start(FIRST, false);
    ringer.stopAll();
    check(!phone.ringing() && phone.scheduled == null, "stopAll");
    ringer.stopAll();
    check(!phone.ringing(), "stopAll twice");
  }

  private void stopsAfterTheSafetyTimeout() {
    ringer.start(FIRST, false);
    check(phone.delay == 120_000, "120 s");
    phone.scheduled.run();
    check(!phone.ringing(), "silent after the timeout");
  }

  private void buttonSilences() {
    ringer.start(FIRST, false);
    phone.silenceTrigger.run();
    check(!phone.ringing() && phone.scheduled == null, "silent after a button");
    ringer.stop(FIRST);
    check(!phone.ringing(), "a later stop is harmless");
  }

  private void secondInviteSilencesTheFirstAndRings() {
    ringer.start(FIRST, false);
    phone.log.clear();
    ringer.start(SECOND, false);
    check(phone.log.equals(List.of("release", "sound", "vibration")), "release before new ringer");
    ringer.stop(FIRST);
    check(phone.ringing(), "the first invite no longer owns the ringer");
    ringer.stop(SECOND);
    check(!phone.ringing(), "the second one does");
  }

  private void lateStartOfAnAnsweredInviteIsIgnored() {
    ringer.stop(FIRST);
    ringer.start(FIRST, false);
    check(!phone.ringing(), "settled invite does not ring");
    ringer.start(SECOND, false);
    ringer.stopAll();
    ringer.start(SECOND, false);
    check(!phone.ringing(), "settled by stopAll");
  }

  private void duringACallOnlyOneShortSignal() {
    ringer.start(FIRST, true);
    check(phone.log.equals(List.of("release", "tone")), "normal mode: one tone");
    check(!phone.ringing() && phone.scheduled == null && phone.silenceTrigger == null,
      "no looping ringer during a call");
    phone.mode = RingerController.MODE_VIBRATE;
    phone.log.clear();
    ringer.start(SECOND, true);
    check(phone.log.equals(List.of("release", "once")), "vibrate mode: one vibration");
    phone.mode = RingerController.MODE_SILENT;
    phone.log.clear();
    ringer.start(SECOND, true);
    check(phone.log.equals(List.of("release")), "silent mode: nothing");
  }

  private void ringtoneNoneOnlyVibrates() {
    phone.ringtone = false;
    ringer.start(FIRST, false);
    check(!phone.sound && phone.vibration, "ringtone None: vibration only");
  }

  private static void noRingWithoutTheNotification() {
    check(RingerController.canRing(null, true), "notification shown");
    check(!RingerController.canRing(null, false), "notifications denied");
    final Map<String, String> parameters = new HashMap<>();
    parameters.put("intent", "outbound");
    check(!RingerController.canRing(parameters, true), "outbound stays quiet");
  }

  private static void outboundIntentDoesNotRing() {
    final Map<String, String> parameters = new HashMap<>();
    check(RingerController.shouldRing(null), "no parameters");
    check(RingerController.shouldRing(parameters), "no intent");
    parameters.put("intent", "outbound");
    check(!RingerController.shouldRing(parameters), "outbound");
    parameters.put("intent", "other");
    check(RingerController.shouldRing(parameters), "other intent");
  }

  public static void main(String[] args) {
    new RingerControllerTest().normalModeRingsAndVibrates();
    new RingerControllerTest().vibrateModeOnlyVibrates();
    new RingerControllerTest().silentModeDoesNothing();
    new RingerControllerTest().stopOfTheRingingInviteSilences();
    new RingerControllerTest().stopOfAnotherInviteKeepsRinging();
    new RingerControllerTest().stopAllSilences();
    new RingerControllerTest().stopsAfterTheSafetyTimeout();
    new RingerControllerTest().buttonSilences();
    new RingerControllerTest().secondInviteSilencesTheFirstAndRings();
    new RingerControllerTest().lateStartOfAnAnsweredInviteIsIgnored();
    new RingerControllerTest().duringACallOnlyOneShortSignal();
    new RingerControllerTest().ringtoneNoneOnlyVibrates();
    noRingWithoutTheNotification();
    outboundIntentDoesNotRing();
    System.out.println("RingerControllerTest: 14 tests passed");
  }
}
