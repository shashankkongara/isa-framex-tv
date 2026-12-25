#!/bin/bash
# Stops the helper on a device and takes the zoom off. While the app's zoom service is on, the app
# may start the helper again by itself; the script says so when that is the case.
#
# usage: tools/stop-helper.sh [device]
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> runs the helper's "stop" from that APK (one pushed to
# /data/local/tmp) instead of from the installed app.
set -euo pipefail
source "$(dirname "$0")/common.sh"

only_device_argument "$@"
find_adb
pick_device "${1:-}"
need_helper_apk

if ! output="$(helper_run stop 2>&1)"; then
  fail "The helper could not be stopped cleanly on $DEVICE: $(helper_reason "$output")"
fi
case "$output" in
  *"${FRAMEX_SAYS_STOPPED}none"*) say "No helper was running on $DEVICE. The zoom is off." ;;
  *"$FRAMEX_SAYS_STOPPED"*) say "The helper on $DEVICE has stopped. The zoom is off." ;;
  *) fail "The helper on $DEVICE gave an answer these scripts do not know: $(one_line "$output")" ;;
esac
if app_service_on; then
  say "The app's zoom service is on, so the app may start the helper again and zoom."
  say "To keep the zoom off, switch Zoom off in the app, or remove the app with tools/uninstall.sh."
fi
