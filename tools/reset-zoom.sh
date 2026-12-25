#!/bin/bash
# Takes the zoom off: puts the display back the way the system shows it. Works whether or not a
# helper is running.
#
# usage: tools/reset-zoom.sh [device]
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> runs the helper's "reset" from that APK (one pushed to
# /data/local/tmp) instead of from the installed app.
set -euo pipefail
source "$(dirname "$0")/common.sh"

only_device_argument "$@"
find_adb
pick_device "${1:-}"
need_helper_apk

if ! output="$(helper_run reset 2>&1)"; then
  fail "The zoom could not be taken off on $DEVICE: $(helper_reason "$output")"
fi
say "The zoom is off on $DEVICE."

# A running helper still believes in its own zoom and sends it again when the app next asks.
status="$(helper_run info 2>/dev/null || true)"
case "$status" in
  *"$FRAMEX_SAYS_RUNNING"*) say "A helper is running. If the app is zooming, the zoom comes back; to stop that, switch Zoom off in the app." ;;
esac
