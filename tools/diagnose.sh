#!/bin/bash
# Records what a device is doing while a film plays, for working out why a zoom looks wrong.
# Start the film, then run this. It makes a new folder, named after the time, in the current
# folder and only reads from the device:
#
#   hwc-layers.txt        the compositor's table of what is on screen and where
#   surfaceflinger.txt    the compositor's whole report
#   media-session.txt     what is playing, as apps report it
#   audio-playback.txt    which apps are playing sound
#   front-activity.txt    the app in front
#   logcat.txt            the latest lines the app and its helper logged
#   logcat-all.txt        everything the device still has in its log, all apps and the system
#                         (the video decoder's lines about the size of the picture are in here)
#   video-decoder.txt     which video decoders are in use, and what the system knows about them
#                         (a possible way to learn the picture's shape in apps that hide it)
#   helper-info.txt       what the helper sees of the display, and whether it runs
#
# The files can name the film and the apps in use. logcat-all.txt holds whatever any app wrote to
# the log, which can be private: look through it before giving it to anybody.
#
# usage: tools/diagnose.sh [device]
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> asks the helper in that APK (one pushed to
# /data/local/tmp) instead of the installed app's.
set -euo pipefail
source "$(dirname "$0")/common.sh"
# Logs and reports can hold bytes that are not proper text. In the Mac's usual setting "sed" and
# "awk" can stop at the first of them, and the rest of the file would be missing.
export LC_ALL=C

only_device_argument "$@"
find_adb
pick_device "${1:-}"

folder="$PWD/framex-diagnose-$(date +%Y%m%d-%H%M%S)"
mkdir "$folder" || fail "Cannot make the folder $folder"

# The picture first, so that it is as close as can be to the moment the script was started.
ask_device "dumpsys SurfaceFlinger" >"$folder/surfaceflinger.txt"
# The table runs from its "HWC layers" heading to the next empty line; there is one for each display.
awk '/HWC layers/ { table = 1 } table && /^[[:space:]]*$/ { table = 0 } table' \
  "$folder/surfaceflinger.txt" >"$folder/hwc-layers.txt"

ask_device "dumpsys media_session" >"$folder/media-session.txt"

# One line for each player. Android 10 and older start the line with "ID:", newer ones with the long word.
ask_device "dumpsys audio" |
  { grep -E 'PlaybackActivityMonitor|players:|AudioPlaybackConfiguration|^ +ID:[0-9]+ -- ' || true; } >"$folder/audio-playback.txt"

{
  ask_device "dumpsys activity activities" | { grep -E 'topResumedActivity|ResumedActivity:' || true; }
  ask_device "dumpsys window" | { grep -E 'mCurrentFocus|mFocusedApp' || true; }
} | sed -E 's/^ +//' >"$folder/front-activity.txt"

# Anything that looks like the helper's key is blanked, in case a build ever logs it.
ask_device "logcat -d -v threadtime -s FrameX:V FrameXHelper:V" | tail -n 400 |
  sed -E 's/[0-9a-f]{32}/(hidden)/g' >"$folder/logcat.txt"
# The whole log, for the decoder's lines. Its own file, because it is long.
ask_device "logcat -d -b all -v threadtime" |
  sed -E 's/[0-9a-f]{32}/(hidden)/g' >"$folder/logcat-all.txt"

{
  echo "== Decoders in use"
  ask_device "dumpsys media.resource_manager" | head -n 120
  echo
  echo "== Decoders that finished lately"
  ask_device "dumpsys media.metrics" | { grep -E 'codec|nuplayer|extractor' || true; } | tail -n 60
  echo
  echo "== System settings and files whose names suggest the video path"
  ask_device "getprop" | { grep -i -E 'video|vdec|codec|hwc|sideband|tunnel' || true; }
  ask_device "ls -d /proc/*vdec* /proc/*video* /sys/class/*video* /sys/class/*vdec* /sys/class/*disp* 2>/dev/null"
} >"$folder/video-decoder.txt"

if [ -n "${FRAMEX_APK_ON_DEVICE:-}" ] || [ -n "$(installed_apk)" ]; then
  need_helper_apk
  { helper_run info 2>&1 || true; } >"$folder/helper-info.txt"
else
  echo "ISA FrameX TV is not installed, so the helper could not be asked." >"$folder/helper-info.txt"
fi

if [ -s "$folder/hwc-layers.txt" ]; then
  say "Saved $folder"
else
  say "Saved $folder (the compositor's report had no HWC layers table)"
fi
