#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
# Same debug keystore as the laptop that signed the phone. A different debug key cannot update in place.
KEYSTORE="${ANDROID_KEYSTORE_PATH:-$HOME/.android/lecture-summarizer.keystore}"
if [ -f "$KEYSTORE" ]; then
  export ANDROID_KEYSTORE_PATH="$KEYSTORE"
  export ANDROID_KEYSTORE_PASSWORD="${ANDROID_KEYSTORE_PASSWORD:-android}"
  export ANDROID_KEY_ALIAS="${ANDROID_KEY_ALIAS:-androiddebugkey}"
  export ANDROID_KEY_PASSWORD="${ANDROID_KEY_PASSWORD:-android}"
fi
./gradlew assembleDebug
APK="app/build/outputs/apk/debug/app-debug.apk"
TARGET="${1:-asafs-laptop}"
echo "Sending $APK to $TARGET via Taildrop..."
tailscale file cp "$APK" "${TARGET}:"
echo "Sent to $TARGET (check Downloads)."
