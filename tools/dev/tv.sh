#!/bin/bash
# Small things one needs all the time while testing on a device.
#
# usage: tools/dev/tv.sh [device] front             what is in front, what plays, when the screen goes off
#        tools/dev/tv.sh [device] film              what the Hisense's video chip shows right now
#        tools/dev/tv.sh [device] open <package>    start an app, as from the home screen
#        tools/dev/tv.sh [device] key <key> ...     press keys: KEYCODE_DPAD_CENTER, KEYCODE_BACK, ...
#        tools/dev/tv.sh [device] shot <name> [-f]  a picture of the screen, below tools/dev/out/look/
#
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# "film" needs the probe VideoApi on the device: tools/dev/probes/build.sh VideoApi
#
# "shot" refuses while something plays: on the Hisense tested, each screenshot stopped a 4K film for
# up to 0.9 seconds, and a protected film is black in it anyway. -f takes it all the same.
#
# "key" goes past the app's own key filter (all of "adb shell input" does), so holding Back or the
# button for on and off cannot be tried this way. tools/dev/emu.py has a virtual remote for that.
set -euo pipefail
source "$(dirname "$0")/../common.sh"

is_job() {
  case "${1:-}" in
    front | film | open | key | shot) return 0 ;;
  esac
  return 1
}

# Names go into a shell command on the device or become a file name, so only plain ones may pass.
plain() {
  case "$1" in
    "" | [.-]* | *[!A-Za-z0-9._-]*) fail "\"$1\" is not a name this can use. For help: $0 -h" ;;
  esac
}

case "${1:-}" in
  -h | --help) show_help; exit 0 ;;
esac
device=""
if ! is_job "${1:-}"; then
  device="${1:-}"
  [ $# -eq 0 ] || shift
fi
is_job "${1:-}" || fail "Say what to do: front, film, open, key or shot. For help: $0 -h"
job="$1"
shift
case "$job" in
  open | key | shot) [ $# -ge 1 ] || fail "$job needs a name. For help: $0 -h" ;;
esac

find_adb
pick_device "$device"

case "$job" in
  front)
    ask_device "dumpsys window displays | grep mCurrentFocus
      dumpsys media_session | grep -E 'package=|state=PlaybackState|description=' | head -n 6 | cut -c 1-150
      echo \"screen off after (ms): \$(settings get system screen_off_timeout), standby after (ms): \$(settings get secure sleep_timeout)\""
    ;;
  film)
    on_device "[ -f /data/local/tmp/videoapi.dex ]" ||
      fail "The probe VideoApi is not on $DEVICE. Build and copy it: tools/dev/probes/build.sh VideoApi"
    ask_device "CLASSPATH=/data/local/tmp/videoapi.dex timeout 10 app_process / VideoApi playing -- get -- format"
    ;;
  open)
    plain "$1"
    said="$(ask_device "monkey -p $1 -c android.intent.category.LEANBACK_LAUNCHER 1")"
    case "$said" in
      *"Events injected: 1"*) say "Started $1." ;;
      *) fail "$1 did not start. Is it installed, and is it a TV app?" ;;
    esac
    ;;
  key)
    for key in "$@"; do plain "$key"; done
    for key in "$@"; do
      on_device "input keyevent $key"
      sleep 0.7
    done
    ;;
  shot)
    plain "$1"
    # Android 12 writes state=3 for "playing", later ones state=PLAYING(3).
    if [ "${2:-}" != -f ] && ask_device "dumpsys media_session" | grep -E 'state=PlaybackState \{state=(3,|PLAYING)' >/dev/null; then
      fail "Something is playing on $DEVICE, and a screenshot would make it stall. Pause it, or add -f."
    fi
    out="$TOOLS_DIR/dev/out/look"
    mkdir -p "$out"
    adb_do exec-out screencap -p </dev/null >"$out/$1.png"
    [ -s "$out/$1.png" ] || fail "$DEVICE gave no picture."
    say "$out/$1.png"
    # A smaller one next to it, quicker to look at. Only a Mac has sips.
    if command -v sips >/dev/null && sips -Z 960 "$out/$1.png" --out "$out/$1-small.png" >/dev/null 2>&1; then
      say "$out/$1-small.png"
    fi
    ;;
esac
