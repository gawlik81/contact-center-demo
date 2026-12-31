#!/usr/bin/env bash
# Unit tests of the plain Java parts of the SDK patch (mobile/patches), on a plain JVM: no Gradle,
# no Android SDK, no JUnit. Needs a JDK (javac) and node_modules with the patch applied (npm ci).
set -euo pipefail
cd "$(dirname "$0")/.."

SDK=node_modules/@twilio/voice-react-native-sdk/android/src/main/java/com/twiliovoicereactnative
[ -f "$SDK/RingerController.java" ] || {
  echo "The SDK patch is not applied (no RingerController.java): run npm ci" >&2
  exit 1
}
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac -encoding UTF-8 -Xlint:all -Werror -d "$OUT" "$SDK/RingerController.java" "$SDK/CallScreenRules.java" \
  native-tests/*.java
java -ea -cp "$OUT" com.twiliovoicereactnative.RingerControllerTest
java -ea -cp "$OUT" com.twiliovoicereactnative.CallScreenRulesTest
