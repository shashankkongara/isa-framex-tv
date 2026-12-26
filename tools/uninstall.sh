#!/bin/bash
# Takes ISA FrameX TV off a device: takes the app's accessibility service out of the list of
# enabled ones (the others stay), takes the zoom off, stops the helper and removes the app.
# It asks before it does anything.
#
# usage: tools/uninstall.sh [-y] [device]
#   -y       do not ask
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> stops the helper with that APK (one pushed to
# /data/local/tmp) instead of with the installed app.
set -euo pipefail
source "$(dirname "$0")/common.sh"

sure=0
device=""
for argument in "$@"; do
  case "$argument" in
    -y | --yes) sure=1 ;;
    -h | --help) show_help; exit 0 ;;
    -*) fail "Unknown option $argument. For help: $0 -h" ;;
    *)
      [ -z "$device" ] || fail "Too many arguments. For help: $0 -h"
      device="$argument"
      ;;
  esac
done

find_adb
pick_device "$device"

if [ "$sure" != 1 ]; then
  printf 'Remove ISA FrameX TV from %s? Type y and press Return to go on: ' "$DEVICE"
  read -r answer || answer=""
  # Typed at a keyboard, the answer ends the line. Fed from a file or a pipe, nothing does.
  [ -t 0 ] || printf '\n'
  case "$answer" in
    y | Y | yes | Yes | YES) ;;
    *)
      say "Nothing was changed."
      exit 1
      ;;
  esac
fi

installed="$(installed_apk)"

# The service goes first: while it is on, the app starts a helper that was stopped again and
# puts the zoom back.
services="$(enabled_services)" ||
  fail "$DEVICE did not say which accessibility services are on. The app was not removed; run this again."
if service_listed "$services"; then
  remaining="$(list_without_service "$services")"
  store_services "$remaining"
  # Android switches accessibility off as a whole when no service is left.
  [ -n "$remaining" ] || change_device "settings put secure accessibility_enabled 0"
  say "The accessibility service is off."
fi

# With no APK there is nothing to run the helper's "stop" from. A helper cannot be running
# then either: it stops by itself, zoom off, as soon as the APK it was started from is gone.
if [ -n "${FRAMEX_APK_ON_DEVICE:-}" ] || [ -n "$installed" ]; then
  need_helper_apk
  if output="$(helper_run stop 2>&1)"; then
    say "The zoom is off and the helper has stopped."
    helper_run kind-back >/dev/null 2>&1 ||
      say "The picture type could not be put back. For every type again: adb shell settings put global are_user_disabled_hdr_formats_allowed 1, then restart the device."
  else
    say "The helper could not be stopped cleanly ($(helper_reason "$output")). It stops by itself once the app is gone."
  fi
fi

if [ -n "$installed" ]; then
  if ! output="$(adb_do uninstall "$FRAMEX_PACKAGE" 2>&1)"; then
    fail "The app could not be removed: $(one_line "$output")"
  fi
  say "ISA FrameX TV is removed from $DEVICE."
else
  say "ISA FrameX TV was not installed on $DEVICE."
fi
say "Left as it was: adb_allowed_connection_time. For the system's own value: adb shell settings delete global adb_allowed_connection_time"
