#!/bin/bash
# Runs scenarios of emu.py on several emulators at the same time, a list for each, and prints the
# results one after the other. The usual check before a release: one old and one new Android.
#
# usage: tools/dev/round.sh [-i] device "scenarios" [device "scenarios"] ...
#
#   device      for example emulator-5554
#   scenarios   names from "tools/dev/emu.py list", separated by spaces, or "all"
#   -i          first install the app that ./build.sh built last, and start its helper
#
# Example: tools/dev/round.sh -i emulator-5554 "pixels keys" emulator-5556 "all"
#
# The first time on an emulator use tools/install.sh, which also gives the app its permissions.
# The results are kept as tools/dev/out/round-<device>.log. Ends with 1 when a check failed.
set -euo pipefail
source "$(dirname "$0")/../common.sh"

case "${1:-}" in
  -h | --help) show_help; exit 0 ;;
esac
install=""
if [ "${1:-}" = -i ]; then
  install=yes
  shift
fi
if [ $# -lt 2 ] || [ $(($# % 2)) -ne 0 ]; then
  fail "Name each device together with its scenarios. For help: $0 -h"
fi

find_adb
emu="$TOOLS_DIR/dev/emu.py"
apk="$PROJECT_DIR/app/build/outputs/apk/release/app-release.apk"
[ -z "$install" ] || [ -f "$apk" ] || fail "The app has not been built yet. Run ./build.sh first."
out="$TOOLS_DIR/dev/out"
mkdir -p "$out"

one() { # device, scenarios
  local names="$2"
  if [ "$names" = all ]; then names="$(python3 "$emu" list | awk '$1 != "info" { print $1 }' | tr '\n' ' ')"; fi
  if [ -n "$install" ]; then
    "$ADB_BIN" -s "$1" install -r "$apk" 2>&1 | tail -n 1
    "$TOOLS_DIR/start-helper.sh" "$1"
  fi
  # The names are separate words on purpose.
  # shellcheck disable=SC2086
  python3 "$emu" "$1" $names
}

logs=()
runs=()
while [ $# -gt 0 ]; do
  log="$out/round-$(printf '%s' "$1" | tr -c 'A-Za-z0-9._-' '-').log"
  one "$1" "$2" >"$log" 2>&1 </dev/null &
  runs+=("$!")
  logs+=("$log")
  shift 2
done

bad=0
for i in "${!runs[@]}"; do
  wait "${runs[$i]}" || bad=1
  cat "${logs[$i]}"
  say ""
done
exit "$bad"
