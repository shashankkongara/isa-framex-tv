#!/bin/bash
# Builds the app (the release APK, which runs faster than a debug one). Finds a JDK 17+ if JAVA_HOME is not set (Gradle keeps one in ~/.gradle/jdks).
set -euo pipefail
cd "$(dirname "$0")"

if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
  for candidate in "$HOME"/.gradle/jdks/*/*/Contents/Home "$HOME"/.gradle/jdks/*/Contents/Home \
                   "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
                   /Library/Java/JavaVirtualMachines/*/Contents/Home; do
    if [ -x "$candidate/bin/java" ]; then export JAVA_HOME="$candidate"; break; fi
  done
fi
[ -x "${JAVA_HOME:-}/bin/java" ] || { echo "No JDK found. Install JDK 17 or set JAVA_HOME."; exit 1; }

if [ ! -f local.properties ]; then
  echo "sdk.dir=${ANDROID_HOME:-$HOME/Library/Android/sdk}" > local.properties
fi

# Everything the build needs is already in Gradle's cache, so it runs without the network.
# Set ONLINE=1 to let Gradle fetch a dependency that is missing.
OFFLINE="--offline"
[ "${ONLINE:-0}" = "1" ] && OFFLINE=""
./gradlew $OFFLINE "${@:-:app:assembleRelease}"
[ $# -gt 0 ] || echo "APK: $(pwd)/app/build/outputs/apk/release/app-release.apk"
