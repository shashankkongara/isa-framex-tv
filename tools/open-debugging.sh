#!/bin/bash
# For a projector that only offers wireless debugging (some with Android TV 14): opens the classic
# way in, TCP port 5555, until the projector is next restarted.
#
# The app needs that way in once, to be allowed by Android. After that it manages by itself.
# While the port is open, any device on the home network can ask the projector to be let in, but
# Android then shows its question on the screen, and nobody gets in without a yes there.
#
# usage: tools/open-debugging.sh [device]
#   device   as shown by "adb devices". Default: FRAMEX_DEVICE, else the only connected device.
set -euo pipefail
source "$(dirname "$0")/common.sh"

only_device_argument "$@"
find_adb
pick_device "${1:-}"

if [ "$(listens_on_5555)" = yes ]; then
  say "Port 5555 is open already on $DEVICE. Nothing to do."
  exit 0
fi
# This restarts the projector's debugging service, which kills a helper that is running. A killed
# helper cannot take its zoom off, so it is stopped properly first. The app's own start brings it back.
if [ -n "$(installed_apk)" ]; then
  need_helper_apk
  helper_run stop >/dev/null 2>&1 || true
fi
adb_do tcpip 5555 >/dev/null 2>&1 || fail "$DEVICE did not open port 5555."
say "Port 5555 is open on the projector until it is restarted."
say "Now open ISA FrameX TV on the projector, go to Set up and choose \"Start the helper\"."
