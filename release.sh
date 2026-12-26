#!/usr/bin/env bash
# Builds the three APKs for a GitHub release into build/release, and checks each one. It uploads nothing.
set -euo pipefail
cd "$(dirname "$0")"
./gradlew :app:assembleRelease -q
from=app/build/outputs/apk/release; to=build/release; tools=$(ls -d "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"/build-tools/* | tail -1)
mkdir -p "$to"; rm -f "$to"/RepVitals-*.apk "$to"/SHA256.txt
cp "$from/app-arm64-v8a-release.apk" "$to/RepVitals-arm64.apk"
cp "$from/app-armeabi-v7a-release.apk" "$to/RepVitals-older-32bit.apk"
cp "$from/app-universal-release.apk" "$to/RepVitals-universal.apk"
aapt=$(ls "$tools"/aapt2* | head -1)
for f in "$to"/*.apk; do
  "$JAVA_HOME/bin/java" -jar "$tools/lib/apksigner.jar" verify "$f"
  if "$aapt" dump permissions "$f" | grep -qE 'permission.(INTERNET|ACCESS_NETWORK_STATE)'; then echo "$f asks for internet access" >&2; exit 1; fi
done
(cd "$to" && sha256sum RepVitals-*.apk | tee SHA256.txt && ls -lh RepVitals-*.apk)
