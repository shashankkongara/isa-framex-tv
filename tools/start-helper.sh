#!/bin/bash
# Starts the helper on a device, the way the app does. A helper that is running already is
# replaced, and a zoom it held is taken off.
#
# usage: tools/start-helper.sh [device]
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> runs the helper from that APK (one pushed to
# /data/local/tmp) instead of from the installed app.
set -euo pipefail
source "$(dirname "$0")/common.sh"

only_device_argument "$@"
find_adb
pick_device "${1:-}"
need_helper_apk

if helper_start; then
  port="$(printf '%s\n' "$HELPER_INFO" | sed -n "s/^$FRAMEX_SAYS_RUNNING.* port=\([0-9]*\).*$/\1/p" | head -n 1)"
  say "The helper is running on $DEVICE, port ${port:-unknown}."
else
  fail "The helper did not start on $DEVICE. Look at: adb logcat -s FrameXHelper"
fi
