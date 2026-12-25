#!/bin/bash
# Tries a zoom by hand, without the app. The zoom stays on until "reset": nothing watches over it.
#
# usage: tools/try.sh [device] crop [scale [cx cy]]
#        tools/try.sh [device] oversize [scale [cx cy]]
#        tools/try.sh [device] stretch [sx sy [cx cy]]
#        tools/try.sh [device] video [scale [cx cy]]
#        tools/try.sh [device] reset
#
#   crop       zoom by showing only the middle part of the picture, enlarged
#   oversize   the same zoom, done by making the picture larger than the screen
#   stretch    a different zoom across (sx) and down (sy)
#   video      enlarge only the film, through the projector's video chip (while a film plays)
#   reset      take the zoom off
#
#   scale, sx, sy   from 1 to 4. Left out: 1.344, which makes a 2.39:1 film fill a 16:9 screen
#                   (for stretch: 1 across and 1.344 down).
#   cx cy           the point of the picture that goes to the middle, each from 0 to 1 (0.5 0.5).
#   device          for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only
#                   connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> runs the helper from that APK (one pushed to
# /data/local/tmp) instead of from the installed app.
set -euo pipefail
source "$(dirname "$0")/common.sh"

# The zoom that makes a 2.39:1 film fill a 16:9 screen: 2.39 / (16 / 9).
FILM_ZOOM="1.344"

is_mode() {
  case "${1:-}" in
    crop | oversize | stretch | video | reset) return 0 ;;
  esac
  return 1
}

case "${1:-}" in
  -h | --help) show_help; exit 0 ;;
esac
device=""
if ! is_mode "${1:-}"; then
  device="${1:-}"
  [ $# -eq 0 ] || shift
fi
is_mode "${1:-}" || fail "Say what to try: crop, oversize, stretch, video or reset. For help: $0 -h"
mode="$1"
shift

# The numbers go into a shell command on the device, so nothing but numbers may pass.
for number in "$@"; do
  case "$number" in
    "" | *[!0-9.]*) fail "\"$number\" is not a number. For help: $0 -h" ;;
  esac
done

case "$mode" in
  crop | oversize | video)
    case $# in
      0) set -- "$FILM_ZOOM" ;;
      1 | 3) ;;
      *) fail "$mode takes a scale, or a scale and cx cy. For help: $0 -h" ;;
    esac
    ;;
  stretch)
    case $# in
      0) set -- 1 "$FILM_ZOOM" ;;
      2 | 4) ;;
      *) fail "stretch takes sx sy, or sx sy cx cy. For help: $0 -h" ;;
    esac
    ;;
  reset)
    [ $# -eq 0 ] || fail "reset takes no numbers. For help: $0 -h"
    ;;
esac

find_adb
pick_device "$device"
need_helper_apk

if ! output="$(helper_run "$mode" "$@" 2>&1)"; then
  fail "The helper on $DEVICE said no: $(helper_reason "$output")"
fi
if [ "$mode" = reset ]; then
  say "The zoom is off on $DEVICE."
else
  say "Zoom on $DEVICE: $mode $*. To take it off: tools/try.sh reset"
fi
