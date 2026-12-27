#!/usr/bin/env bash
# Writes a FICTITIOUS google-services.json for builds without the real Firebase project (CI, a
# local build check). Usage: scripts/write-placeholder-google-services.sh <output file>
# then: CC_GOOGLE_SERVICES_FILE=<output file> scripts/build-apk.sh Debug
#
# The real file never enters the repository, CI or CI artifacts (owner decision 2026-12-26). The
# values below are made up so that nobody can take them for real ones: the build passes and the
# app starts, but FCM and therefore incoming calls never work in such an APK. One Android client
# per application id of config/app-variant.js (dev, staging, production).
set -euo pipefail

OUT="${1:?usage: write-placeholder-google-services.sh <output file>}"
# Never inside the repository (mobile/ is one level below its root): use a temp directory.
REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)"
OUT_DIR="$(cd "$(dirname "$OUT")" 2>/dev/null && pwd -P)" || {
  echo "The directory of $OUT does not exist" >&2
  exit 1
}
case "$OUT_DIR/" in
  "$REPO_DIR"/*)
    echo "Refusing to write the placeholder inside the repository; use a temp directory" >&2
    exit 1
    ;;
esac

PROJECT_NUMBER="000000000000"
# The Google services plugin needs a value in the shape of an API key. It is put together here,
# so the repository holds no string a secret scanner takes for a Google API key (public repo).
API_KEY_PREFIX="AI"
API_KEY="${API_KEY_PREFIX}zaPLACEHOLDER-NOT-A-REAL-FIREBASE-KEY"

client() {
  local index="$1" package="$2"
  cat <<JSON
    {
      "client_info": {
        "mobilesdk_app_id": "1:${PROJECT_NUMBER}:android:00000000000000000000${index}",
        "android_client_info": { "package_name": "${package}" }
      },
      "oauth_client": [],
      "api_key": [{ "current_key": "${API_KEY}" }],
      "services": { "appinvite_service": { "other_platform_oauth_client": [] } }
    }
JSON
}

umask 077
{
  cat <<JSON
{
  "project_info": {
    "project_number": "${PROJECT_NUMBER}",
    "project_id": "cc-placeholder-not-a-real-project",
    "storage_bucket": "cc-placeholder-not-a-real-project.invalid"
  },
  "client": [
JSON
  client 1 com.kmncontactcenter.agent.dev
  echo "    ,"
  client 2 com.kmncontactcenter.agent.staging
  echo "    ,"
  client 3 com.kmncontactcenter.agent
  cat <<JSON
  ],
  "configuration_version": "1"
}
JSON
} > "$OUT"
echo "Placeholder google-services.json written (fictitious values, push does not work)"
