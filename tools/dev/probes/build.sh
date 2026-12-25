#!/bin/bash
# Compiles a probe, a small Java program that runs on the device with the rights of the ADB shell,
# and prints the commands to copy it there, run it and remove it again. Nothing is sent to a device.
#
# usage: tools/dev/probes/build.sh [VideoApi|Points|PqHist]
#   Without a name it compiles all of them. What each can do stands at the top of its .java file.
#
# The result is tools/dev/out/probes/<name in small letters>.dex. FRAMEX_DEVICE, when set, is the
# device the printed commands name.
#
# Needs a JDK (found the way ./build.sh finds it) and the Android SDK with build tools and a platform.
set -euo pipefail
source "$(dirname "$0")/../../common.sh"

here="$TOOLS_DIR/dev/probes"
out="$TOOLS_DIR/dev/out/probes"

case "${1:-}" in
  -h | --help) show_help; exit 0 ;;
esac
[ $# -le 1 ] || fail "One probe at a time. For help: $0 -h"
names="${1:-VideoApi Points PqHist}"

if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; then
  for candidate in "$HOME"/.gradle/jdks/*/*/Contents/Home "$HOME"/.gradle/jdks/*/Contents/Home \
                   "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
                   /Library/Java/JavaVirtualMachines/*/Contents/Home; do
    if [ -x "$candidate/bin/javac" ]; then export JAVA_HOME="$candidate"; break; fi
  done
fi
[ -x "${JAVA_HOME:-}/bin/javac" ] || fail "No JDK found. Install JDK 17 or set JAVA_HOME."
export PATH="$JAVA_HOME/bin:$PATH"

# The SDK: the one ANDROID_HOME names, else the one the app is built with, else the usual place on a Mac.
sdk="${ANDROID_HOME:-}"
[ -n "$sdk" ] || sdk="$(sed -n 's/^sdk\.dir=//p' "$PROJECT_DIR/local.properties" 2>/dev/null || true)"
[ -n "$sdk" ] || sdk="$HOME/Library/Android/sdk"
newest() { ls -d "$@" 2>/dev/null | sort -V | tail -n 1; }
d8="$(newest "$sdk"/build-tools/*/d8 || true)"
android="$(newest "$sdk"/platforms/*/android.jar || true)"
[ -n "$d8" ] || fail "No d8 below $sdk/build-tools. Install the Android build tools, or set ANDROID_HOME."
[ -n "$android" ] || fail "No android.jar below $sdk/platforms. Install an Android platform, or set ANDROID_HOME."

device="${FRAMEX_DEVICE:-192.168.1.50:5555}"
for name in $names; do
  [ -f "$here/$name.java" ] || fail "There is no probe $name. There are: $(cd "$here" && ls -- *.java | sed 's/\.java$//' | paste -s -d ' ' -)"
  low="$(printf '%s' "$name" | tr '[:upper:]' '[:lower:]')"
  work="$out/$low"
  rm -rf "$work"
  mkdir -p "$work"
  if ! said="$(javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$android" -d "$work" "$here/$name.java" 2>&1)"; then
    fail "$name does not compile:"$'\n'"$said"
  fi
  "$d8" --min-api 26 --lib "$android" --output "$work" "$work"/*.class
  mv "$work/classes.dex" "$out/$low.dex"
  rm -rf "$work"

  case "$name" in
    VideoApi) example="playing -- format -- get" ;;
    Points) example="paced 20 5000,300 5000,1000 5000,5000" ;;
    PqHist) example="once" ;;
    *) example="" ;;
  esac
  say "$name is ready. To copy, run and remove it:"
  say "  adb -s $device push \"$out/$low.dex\" /data/local/tmp/"
  say "  adb -s $device shell \"CLASSPATH=/data/local/tmp/$low.dex app_process / $name $example\""
  say "  adb -s $device shell rm /data/local/tmp/$low.dex"
  say ""
done
