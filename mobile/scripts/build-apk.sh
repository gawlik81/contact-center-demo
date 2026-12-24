#!/usr/bin/env bash
# Builds the Android APK of one variant locally (Linux). Usage:
#   scripts/build-apk.sh [Debug|Release]            (APP_VARIANT defaults to development)
#   APP_VARIANT=staging CC_API_BASE_URL=https://... scripts/build-apk.sh Release
#
# Gradle needs JDK 17 (not the JDK 25 of the backend); it is set for this process only.
# Resource limits keep a parallel backend build and the local demo responsive on a 4-CPU machine;
# override with CC_GRADLE_WORKERS / CC_GRADLE_XMX.
set -euo pipefail
cd "$(dirname "$0")/.."

VARIANT="${1:-Debug}"
export JAVA_HOME="${CC_GRADLE_JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export EXPO_NO_TELEMETRY=1
WORKERS="${CC_GRADLE_WORKERS:-2}"
XMX="${CC_GRADLE_XMX:-3g}"

[ -x "$JAVA_HOME/bin/javac" ] || { echo "JDK 17 with javac not found at $JAVA_HOME" >&2; exit 1; }
[ -d node_modules ] || npm ci

npx expo prebuild --platform android --clean --no-install

cd android
nice -n 15 ./gradlew ":app:assemble${VARIANT}" \
  --no-daemon --console=plain \
  -Dorg.gradle.workers.max="$WORKERS" \
  -Dorg.gradle.jvmargs="-Xmx$XMX -XX:MaxMetaspaceSize=1g" \
  -Dorg.gradle.parallel=false \
  -Pkotlin.compiler.execution.strategy=in-process
ls -lh app/build/outputs/apk/*/*.apk
