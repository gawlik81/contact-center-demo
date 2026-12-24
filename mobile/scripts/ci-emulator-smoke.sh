#!/usr/bin/env bash
# Start check of a debug APK on a booted emulator (MOB-005, CI job "Mobile (emulator start)").
# Usage: scripts/ci-emulator-smoke.sh <apk> [out-dir]
#
# Installs the APK, launches the main activity and, after CC_SMOKE_WAIT_SECONDS, fails when the
# process is gone, the activity is not in the foreground, logcat shows a Java/native crash or a JS
# error, or the screen shows the React Native error overlay. There is no backend in CI, so the app
# shows "no connection": the check is "starts without crashing", not a functional test.
# Logcat, the UI hierarchy and a screenshot land in out-dir for the workflow artifact.
#
# Meant for CI: it talks to the only device adb sees. Locally pass ANDROID_SERIAL=<serial>.
#
# CC_SMOKE_JS_ERROR_ALLOW: optional extended regex (grep -E) of known, harmless `E ReactNativeJS`
# lines to ignore, e.g. a deliberate console.error. Empty by default: every JS error fails.
set -uo pipefail

APK="${1:?usage: ci-emulator-smoke.sh <apk> [out-dir]}"
OUT="${2:-smoke-out}"
PKG="${CC_SMOKE_PACKAGE:-com.kmncontactcenter.agent.dev}"
ACTIVITY="${CC_SMOKE_ACTIVITY:-.MainActivity}"
WAIT="${CC_SMOKE_WAIT_SECONDS:-20}"
JS_ERROR_ALLOW="${CC_SMOKE_JS_ERROR_ALLOW:-}"
RETRY_SLEEP="${CC_SMOKE_RETRY_SLEEP_SECONDS:-3}"

mkdir -p "$OUT"
failures=0
fail() {
  echo "::error title=Mobile emulator start check::$1"
  failures=$((failures + 1))
}

adb wait-for-device
adb install -r "$APK" || { fail "adb install failed"; exit 1; }
adb logcat -b all -c || true

adb shell am start -W -n "$PKG/$ACTIVITY" | tee "$OUT/am-start.txt"
if ! grep -q '^Status: ok' "$OUT/am-start.txt" || grep -q '^Error' "$OUT/am-start.txt"; then
  fail "am start did not report Status: ok"
fi

echo "Waiting ${WAIT}s for the app to settle..."
sleep "$WAIT"

adb logcat -d -v threadtime > "$OUT/logcat.txt" || true
adb logcat -d -b crash -v threadtime > "$OUT/logcat-crash.txt" || true
adb exec-out screencap -p > "$OUT/screen.png" || true

pid="$(adb shell pidof "$PKG" | tr -d '\r')"
if [ -z "$pid" ]; then
  fail "process $PKG is not running"
else
  echo "Process $PKG alive (pid $pid)"
fi

# One retry: right after start a system dialog or transition can briefly hold the foreground.
resumed=false
for attempt in 1 2; do
  adb shell dumpsys activity activities | grep -E 'ResumedActivity' > "$OUT/resumed-activity.txt"
  if grep -qF "$PKG/" "$OUT/resumed-activity.txt"; then resumed=true; break; fi
  [ "$attempt" -eq 1 ] && sleep "$RETRY_SLEEP"
done
[ "$resumed" = true ] || fail "$PKG is not the resumed (foreground) activity"

# Java crash (FATAL EXCEPTION block names the process), native crash (tombstone header), ANR.
if grep -hF -e "AndroidRuntime: Process: $PKG" -e "Cmdline: $PKG" -e ">>> $PKG <<<" \
  -e "ANR in $PKG" "$OUT/logcat.txt" "$OUT/logcat-crash.txt"; then
  fail "crash or ANR of $PKG in logcat"
fi
# JS errors are not fatal in a debug build (red error screen instead of a crash), so error-level
# ReactNativeJS lines fail, except those matching CC_SMOKE_JS_ERROR_ALLOW. The app has no
# console.error call today (ESLint still allows one); the crash patterns above are never allowed.
js_errors="$(grep -E ' E ReactNativeJS' "$OUT/logcat.txt" || true)"
if [ -n "$js_errors" ] && [ -n "$JS_ERROR_ALLOW" ]; then
  allowed="$(grep -E -- "$JS_ERROR_ALLOW" <<< "$js_errors" || true)"
  [ -n "$allowed" ] && printf 'Allowed by CC_SMOKE_JS_ERROR_ALLOW:\n%s\n' "$allowed"
  js_errors="$(grep -vE -- "$JS_ERROR_ALLOW" <<< "$js_errors" || true)"
fi
if [ -n "$js_errors" ]; then
  echo "$js_errors"
  fail "JavaScript error in logcat (ReactNativeJS)"
fi

# UI hierarchy: a node of our package with text, and no React Native error overlay (RedBox/LogBox
# buttons). uiautomator can fail to reach an idle state on an animating screen, hence 3 attempts.
dumped=false
for attempt in 1 2 3; do
  if adb shell uiautomator dump /sdcard/window.xml >/dev/null 2>&1 \
    && adb pull /sdcard/window.xml "$OUT/window.xml" >/dev/null 2>&1; then
    dumped=true
    break
  fi
  echo "uiautomator dump failed (attempt $attempt/3)"
  [ "$attempt" -lt 3 ] && sleep "$RETRY_SLEEP"
done
if [ "$dumped" = true ]; then
  # One <node ...> per line, so package and text are matched within the same node.
  app_nodes="$(tr '>' '\n' < "$OUT/window.xml" | grep -F "package=\"$PKG\"" || true)"
  [ -n "$app_nodes" ] || fail "the UI hierarchy has no node of $PKG"
  grep -qE 'text="[^"]+"' <<< "$app_nodes" || fail "no node of $PKG shows text"
  if grep -qF 'text="Dismiss"' <<< "$app_nodes" \
    && grep -qE 'text="(Reload|Minimize)"' <<< "$app_nodes"; then
    fail "the React Native error overlay is on screen"
  fi
else
  fail "uiautomator dump failed 3 times; UI not checked"
fi

if [ "$failures" -gt 0 ]; then
  echo "Start check failed ($failures). Logcat, screenshot and UI dump: workflow artifact."
  exit 1
fi
echo "Start check passed: $PKG runs, no crash or JS error after ${WAIT}s."
