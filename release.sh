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
# The key every installed BandVitals knows, and the only network rules it may have: GitHub, nothing else, never unencrypted.
key=ed470307c8ecd9e1699e6470083a8326fa518ad8eaeb3d7d2a17e8e07ef8792f
closed='A:cleartextTrafficPermitted=false'
rules="E:network-security-config|E:base-config|$closed|E:trust-anchors|E:domain-config|$closed|E:domain|A:includeSubdomains=false|T:'api.github.com'|E:domain|A:includeSubdomains=false|T:'github.com'|E:domain|A:includeSubdomains=true|T:'githubusercontent.com'|E:trust-anchors|E:certificates|A:src=\"system\"|"
for f in "$to"/*.apk; do
  signed=$("$java" -jar "$tools/lib/apksigner.jar" verify --print-certs "$f")
  # Fine for a build of your own. GitHub refuses to release it.
  if [[ "$signed" != *"$key"* ]]; then echo "Note: $f is signed with another key, so it can't update an installed BandVitals" >&2; fi
  # Read it all first, so a failing tool stops the release instead of passing the check.
  about=$("$aapt" dump badging "$f")
  # The internet is only for updates: the rule that allows GitHub alone must be in, and the library that reports usage must be out.
  inside=$("$aapt" dump xmltree --file AndroidManifest.xml "$f")
  if ! grep -q networkSecurityConfig <<< "$inside" || grep -qE 'TransportBackendDiscovery|permission.ACCESS_NETWORK_STATE' <<< "$inside"; then echo "$f could reach more than GitHub" >&2; exit 1; fi
  # Read the rules inside the APK itself: the manifest's number leads to the file.
  id=$(sed -n 's/.*networkSecurityConfig([^)]*)=@\(0x[0-9a-f]*\).*/\1/p' <<< "$inside"); all=$("$aapt" dump resources "$f")
  file=$(grep -A1 "resource ${id:-none} " <<< "$all" | sed -n 's/.*(file) \([^ ]*\).*/\1/p') || file=""
  has=$("$aapt" dump xmltree --file "${file:-none}" "$f" | tr -d '\r' | sed 's/ (line=[0-9]*)//; s/ (Raw:.*//; s/ //g' | tr '\n' '|') || has=""
  if [ "$has" != "$rules" ]; then echo "$f doesn't have the GitHub-only network rules" >&2; exit 1; fi
  if ! grep -qF "versionCode='$code' versionName='$version'" <<< "$about"; then echo "$f doesn't have version $version" >&2; exit 1; fi
done
(cd "$to" && sha256sum BandVitals-*.apk | tee SHA256.txt && ls -lh BandVitals-*.apk)
