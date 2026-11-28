#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
./gradlew assembleDebug
APK="app/build/outputs/apk/debug/app-debug.apk"
TARGET="${1:-asafs-laptop}"
echo "Sending $APK to $TARGET via Taildrop..."
tailscale file cp "$APK" "${TARGET}:"
echo "Sent to $TARGET (check Downloads)."
