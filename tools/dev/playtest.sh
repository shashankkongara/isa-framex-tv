#!/bin/bash
# Follows a playing film: every four seconds how much the device receives and, on a Hisense, the
# size and frame rate of the film; then what the app wrote to the log meanwhile. For questions such
# as "how long until this app is at 4K?" and "did the zoom come by itself?".
#
# usage: tools/dev/playtest.sh [-l log] [device] looks [key [lines]]
#
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#   looks    how many times to look, four seconds apart
#   key      a key to press at the start, to start the film: KEYCODE_DPAD_CENTER, say. "-" for none
#   lines    how many lines of the log to show at most (16)
#   -l log   read the log from this file, which "adb logcat -v threadtime" is still writing.
#            Otherwise the script records the log itself, to tools/dev/out/playtest.log.
#
# Size and frame rate need the probe VideoApi on the device: tools/dev/probes/build.sh VideoApi
# It takes no screenshots. The Mbit/s are everything the device received, not only the film.
set -euo pipefail
source "$(dirname "$0")/../common.sh"

case "${1:-}" in
  -h | --help) show_help; exit 0 ;;
esac
log=""
if [ "${1:-}" = -l ]; then
  log="${2:-}"
  [ -f "$log" ] || fail "There is no log file \"$log\". For help: $0 -h"
  shift 2
fi
device=""
case "${1:-}" in
  "") fail "Say how many times to look. For help: $0 -h" ;;
  *[!0-9]*) device="$1"; shift ;;
esac
looks="${1:-}"
key="${2:--}"
lines="${3:-16}"
case "$looks$lines" in
  "$lines" | *[!0-9]*) fail "How many looks, and how many lines, must be whole numbers. For help: $0 -h" ;;
esac
case "$key" in
  *[!A-Za-z0-9_-]*) fail "\"$key\" is not the name of a key. For help: $0 -h" ;;
esac

find_adb
pick_device "$device"

recorder=""
stop_recorder() { [ -z "$recorder" ] || kill "$recorder" 2>/dev/null || true; }
trap stop_recorder EXIT
if [ -z "$log" ]; then
  log="$TOOLS_DIR/dev/out/playtest.log"
  mkdir -p "$(dirname "$log")"
  # Not through adb_do: that would be a subshell, and stopping it would leave adb running.
  "$ADB_BIN" -s "$DEVICE" logcat -v threadtime -T 1 FrameX:I HISMW@video:D HuiVout:E '*:S' </dev/null >"$log" 2>/dev/null &
  recorder=$!
fi

began="$(on_device "date '+%m-%d %T'")"
[ "$key" = "-" ] || on_device "input keyevent $key"

probe=""
if on_device "[ -f /data/local/tmp/videoapi.dex ]"; then
  probe="CLASSPATH=/data/local/tmp/videoapi.dex timeout 10 app_process / VideoApi format 2>&1 | tail -n 1"
else
  say "Without size and frame rate: the probe VideoApi is not on $DEVICE (tools/dev/probes/build.sh VideoApi)."
fi

# The device prints: time of day, seconds, bytes received so far, what the probe says. The sums are
# done here, because the shell of older devices counts only to two thousand million.
look="echo \$(date '+%T %s.%N') \$(awk '{ sub(\":\", \" \") } \$1 ~ /^(wlan|eth)[0-9]/ { n += \$2 } END { printf \"%.0f\", n }' /proc/net/dev)"
adb_do shell "$look; i=0; while [ \$i -lt $looks ]; do sleep 4; $look \$($probe); i=\$((i+1)); done" </dev/null |
  LC_ALL=C awk '{ sub(/\r$/, "") }
    NR > 1 { rest = $0; sub(/^[^ ]+ [^ ]+ [^ ]+ ?/, "", rest); printf "%s %5.1f Mbit/s  %s\n", $1, ($3 - bytes) * 8 / ($2 - at) / 1e6, rest; fflush() }
    { at = $2; bytes = $3 }'

say "--- the log since $began"
LC_ALL=C awk -v began="$began" '($1 " " $2) >= began' "$log" |
  { LC_ALL=C grep -aE 'FrameX +: (zoom Z|measured|front|the )|sigFullType|receive resolution:' || true; } |
  LC_ALL=C awk '{ print $2, substr($0, index($0, $6)) }' | LC_ALL=C cut -c 1-165 | uniq | tail -n "$lines"
