#!/bin/bash
# Writes down the facts about a device that matter to ISA FrameX TV, in a text file in the
# current folder. It only reads: nothing on the device is changed. The file does not hold the
# device's address or serial number.
#
# usage: tools/fingerprint.sh [device]
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> asks the helper in that APK (one pushed to
# /data/local/tmp) what it sees of the display, instead of the installed app's.
set -euo pipefail
source "$(dirname "$0")/common.sh"

only_device_argument "$@"
find_adb
pick_device "${1:-}"

prop() { on_device "getprop $1" 2>/dev/null || true; }

# Names that suggest the maker's own picture or TV software.
MIDDLEWARE='hisense|vt|mtk|mediatek|picture|tv_?input'

model="$(prop ro.product.model)"
name="$(printf '%s' "${model:-device}" | tr -c 'A-Za-z0-9._-' '_')"
file="$PWD/framex-fingerprint-$name-$(date +%Y%m%d-%H%M%S).txt"

tcp_port="$(prop service.adb.tcp.port)"
kept_port="$(prop persist.adb.tcp.port)"
case "$DEVICE" in
  emulator-*) link="emulator" ;;
  *:*) link="network, port ${DEVICE##*:}" ;;
  *) link="cable" ;;
esac
# What really listens says more than the two settings, which some devices leave empty.
listens="$(listens_on_5555)"
if [ "$listens" = yes ] || [ "$tcp_port" = 5555 ] || [ "$kept_port" = 5555 ] || [ "$link" = "network, port 5555" ]; then
  over_5555="yes"
else
  over_5555="no"
fi

features="$(ask_device "pm list features")"
if printf '%s\n' "$features" | grep -q -x 'feature:android.software.window_magnification'; then
  magnification="yes"
else
  magnification="no"
fi

display="$(ask_device "dumpsys display")"

# The helper only looks: its "info" changes nothing on the device.
if [ -n "${FRAMEX_APK_ON_DEVICE:-}" ] || [ -n "$(installed_apk)" ]; then
  need_helper_apk
  helper_view="$(helper_run info 2>&1 || true)"
else
  helper_view="(ISA FrameX TV is not installed, so the helper could not be asked)"
fi

{
  echo "ISA FrameX TV: facts about a device, read on $(date '+%Y-%m-%d %H:%M')"
  echo
  echo "== System"
  echo "release=$(prop ro.build.version.release)"
  echo "sdk=$(prop ro.build.version.sdk)"
  echo "model=$model"
  echo "product=$(prop ro.product.name)"
  echo "device=$(prop ro.product.device)"
  echo "hardware=$(prop ro.hardware)"
  echo "board=$(prop ro.product.board)"
  echo "platform=$(prop ro.board.platform)"
  echo
  echo "== Display"
  ask_device "wm size"
  ask_device "wm density"
  echo "Modes:"
  printf '%s\n' "$display" |
    { grep -o -E '\{id=[0-9]+[^}]*width=[0-9]+, height=[0-9]+, fps=[0-9.]+' || true; } |
    sed -E 's/^\{id=([0-9]+).*width=([0-9]+), height=([0-9]+), fps=([0-9.]+)$/  mode \1: \2x\3 at \4 Hz/' |
    sort -u | sort -k 2,2n
  printf '%s\n' "$display" |
    { grep -E '^ *(mActiveModeId|mDefaultModeId|mUserPreferredModeId)=' || true; } | sed -E 's/^ */  /' | sort -u
  echo
  echo "== Display, as the helper sees it"
  printf '%s\n' "$helper_view"
  echo
  echo "== Features"
  echo "android.software.window_magnification: $magnification"
  printf '%s\n' "$features" | sort
  echo
  echo "== ADB"
  echo "adb_wifi_enabled=$(ask_device "settings get global adb_wifi_enabled")"
  echo "ADB over TCP port 5555: $over_5555"
  echo "service.adb.tcp.port=$tcp_port"
  echo "persist.adb.tcp.port=$kept_port"
  echo "something listens on TCP port 5555: $listens"
  echo "this Mac reaches it by: $link"
  echo
  echo "== Services whose names suggest picture or TV software"
  ask_device "service list" | { grep -i -E "$MIDDLEWARE" || echo "(none)"; }
  echo
  echo "== Packages whose names suggest picture or TV software"
  ask_device "pm list packages" | { grep -i -E "$MIDDLEWARE" || echo "(none)"; } | sort
  echo
  echo "== Accessibility"
  echo "enabled_accessibility_services=$(ask_device "settings get secure enabled_accessibility_services")"
  echo "accessibility_enabled=$(ask_device "settings get secure accessibility_enabled")"
} >"$file"

say "Saved $file"
