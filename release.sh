#!/usr/bin/env bash
# Builds the three APKs for a GitHub release into build/release, and checks each one. It uploads nothing.
set -euo pipefail
cd "$(dirname "$0")"
./gradlew :app:assembleRelease -q
from=app/build/outputs/apk/release; to=build/release
# The SDK Gradle used: local.properties first (it writes \ before : and \), then the usual places.
sdk=""; if [ -f local.properties ]; then sdk=$(sed -n 's/^[[:space:]]*sdk\.dir[[:space:]]*=[[:space:]]*//p' local.properties | tr -d '\r' | sed 's/\\\(.\)/\1/g' | tail -1); fi
sdk=${sdk:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:+$LOCALAPPDATA/Android/Sdk}}}}
if [ ! -d "$sdk/build-tools" ]; then echo "No Android SDK found: set ANDROID_HOME, or sdk.dir in local.properties" >&2; exit 1; fi
tools=$(ls -d "$sdk"/build-tools/* | sort -V | tail -1); java=java; if [ -n "${JAVA_HOME:-}" ]; then java="$JAVA_HOME/bin/java"; fi
mkdir -p "$to"; rm -f "$to"/BandVitals-*.apk "$to"/SHA256.txt
cp "$from/app-arm64-v8a-release.apk" "$to/BandVitals-arm64.apk"
cp "$from/app-armeabi-v7a-release.apk" "$to/BandVitals-older-32bit.apk"
cp "$from/app-universal-release.apk" "$to/BandVitals-universal.apk"
version=$(tr -d '[:space:]' < version.txt); IFS=. read -r a b c <<< "$version"; code=$((a * 10000 + b * 100 + c)); aapt=$(ls "$tools"/aapt2* | head -1)
for f in "$to"/*.apk; do
  "$java" -jar "$tools/lib/apksigner.jar" verify "$f"
  # Read it all first, so a failing tool stops the release instead of passing the check.
  about=$("$aapt" dump badging "$f")
  # The internet is only for updates: the rule that allows GitHub alone must be in, and the library that reports usage must be out.
  inside=$("$aapt" dump xmltree --file AndroidManifest.xml "$f")
  if ! grep -q networkSecurityConfig <<< "$inside" || grep -qE 'TransportBackendDiscovery|permission.ACCESS_NETWORK_STATE' <<< "$inside"; then echo "$f could reach more than GitHub" >&2; exit 1; fi
  if ! grep -qF "versionCode='$code' versionName='$version'" <<< "$about"; then echo "$f doesn't have version $version" >&2; exit 1; fi
done
(cd "$to" && sha256sum BandVitals-*.apk | tee SHA256.txt && ls -lh BandVitals-*.apk)
