#!/usr/bin/env bash
# Builds the Android APK of one variant locally (Linux). Usage:
#   scripts/build-apk.sh [Debug|Release]            (APP_VARIANT defaults to development)
#   APP_VARIANT=staging CC_API_BASE_URL=https://... scripts/build-apk.sh Release
#   CC_GRADLE_TASKS=":app:assembleRelease :app:bundleRelease" scripts/build-apk.sh   (APK + AAB)
#
# Gradle needs JDK 17 (not the JDK 25 of the backend); it is set for this process only:
# CC_GRADLE_JAVA_HOME, else JAVA_HOME_17_X64 (GitHub-hosted runners), else the Ubuntu OpenJDK path.
# Resource limits keep a parallel backend build and the local demo responsive on a 4-CPU machine;
# override with CC_GRADLE_WORKERS / CC_GRADLE_XMX. CI also sets CC_GRADLE_PARALLEL=true (modules built
# in parallel) and CC_GRADLE_BUILD_CACHE=true (reuse of task outputs); both are off by default.
set -euo pipefail
cd "$(dirname "$0")/.."

VARIANT="${1:-Debug}"
export JAVA_HOME="${CC_GRADLE_JAVA_HOME:-${JAVA_HOME_17_X64:-/usr/lib/jvm/java-17-openjdk-amd64}}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export EXPO_NO_TELEMETRY=1
WORKERS="${CC_GRADLE_WORKERS:-2}"
XMX="${CC_GRADLE_XMX:-3g}"
PARALLEL="${CC_GRADLE_PARALLEL:-false}"
BUILD_CACHE="${CC_GRADLE_BUILD_CACHE:-false}"

[ -x "$JAVA_HOME/bin/javac" ] || { echo "JDK 17 with javac not found at $JAVA_HOME" >&2; exit 1; }

# Firebase config (Twilio Voice push, MOB-010): never in the repository. The real file comes from
# outside it; CI and build checks use scripts/write-placeholder-google-services.sh (no push).
# plugins/withGoogleServicesFile.js checks the content during prebuild.
if [ -z "${CC_GOOGLE_SERVICES_FILE:-}" ] || [ ! -f "$CC_GOOGLE_SERVICES_FILE" ]; then
  echo "CC_GOOGLE_SERVICES_FILE must name an existing google-services.json (outside the repository)." >&2
  echo "Build check without push: scripts/write-placeholder-google-services.sh /tmp/gs.json" >&2
  exit 1
fi

# The upload-key variables (CC_UPLOAD_*, plugins/withReleaseSigning.js) are for Gradle only:
# npm install scripts and the config plugins of expo prebuild never see them.
without_upload_key() {
  env -u CC_UPLOAD_STORE_FILE -u CC_UPLOAD_STORE_PASSWORD \
    -u CC_UPLOAD_KEY_ALIAS -u CC_UPLOAD_KEY_PASSWORD "$@"
}

[ -d node_modules ] || without_upload_key npm ci

without_upload_key npx expo prebuild --platform android --clean --no-install

cd android
# shellcheck disable=SC2086 # CC_GRADLE_TASKS is a space-separated list of Gradle tasks
nice -n 15 ./gradlew ${CC_GRADLE_TASKS:-":app:assemble${VARIANT}"} \
  --no-daemon --console=plain \
  -Dorg.gradle.workers.max="$WORKERS" \
  -Dorg.gradle.jvmargs="-Xmx$XMX -XX:MaxMetaspaceSize=1g" \
  -Dorg.gradle.parallel="$PARALLEL" \
  -Dorg.gradle.caching="$BUILD_CACHE" \
  -Pkotlin.compiler.execution.strategy=in-process
find app/build/outputs \( -name '*.apk' -o -name '*.aab' \) -exec ls -lh {} +
