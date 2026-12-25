#!/bin/bash
# Puts ISA FrameX TV on a device and gets it ready to use:
#   builds the app if it has not been built yet, installs it, gives it the permissions it needs,
#   switches its accessibility service on (keeping the ones that are on already), starts the
#   helper and shows what the helper sees of the display.
#
# usage: tools/install.sh [device]
#   device   for example 192.168.1.50:5555. Default: FRAMEX_DEVICE, else the only connected device.
#
# FRAMEX_APK_ON_DEVICE=<path on the device> starts the helper from that APK (one pushed to
# /data/local/tmp) instead of from the installed app.
set -euo pipefail
source "$(dirname "$0")/common.sh"

only_device_argument "$@"
find_adb
pick_device "${1:-}"

apk="$PROJECT_DIR/app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$apk" ]; then
  say "Building the app. This takes a minute."
  "$PROJECT_DIR/build.sh" >/dev/null 2>&1 || fail "The build failed. Run ./build.sh to see why."
  [ -f "$apk" ] || fail "The build finished, but there is no $apk"
elif [ -n "$(find "$PROJECT_DIR/app/src/main" -type f -newer "$apk" 2>/dev/null)" ]; then
  say "Note: the app's source has changed since it was built. To install the changes, run ./build.sh and then this again."
fi

say "Installing on $DEVICE."
if ! output="$(adb_do install -r "$apk" 2>&1)"; then
  case "$output" in
    *INSTALL_FAILED_UPDATE_INCOMPATIBLE*)
      fail "The install did not work: a build signed with another key is on $DEVICE. Remove it first: tools/uninstall.sh"
      ;;
  esac
  reason="$(printf '%s\n' "$output" | sed -n 's/^.*\(Failure \[[^]]*\]\).*$/\1/p' | head -n 1)"
  fail "The install did not work: ${reason:-$(why "$output")}"
fi

# The same commands the app runs for itself the first time it gets an ADB shell.
failed=0
step=0
for command in "${FRAMEX_SETUP_COMMANDS[@]}"; do
  step=$((step + 1))
  if output="$(on_device "$command" 2>&1)"; then
    say "Setup $step of ${#FRAMEX_SETUP_COMMANDS[@]} done: $command"
  else
    failed=$((failed + 1))
    say "Setup $step of ${#FRAMEX_SETUP_COMMANDS[@]} did not work: $command ($(why "$output"))"
  fi
done

services="$(enabled_services)" ||
  fail "The app is installed, but $DEVICE did not say which accessibility services are on. Run this again."
if service_listed "$services"; then
  say "The accessibility service was on already."
else
  store_services "${services:+$services:}$FRAMEX_SERVICE"
  say "The accessibility service is on."
fi
change_device "settings put secure accessibility_enabled 1"

need_helper_apk
if helper_start; then
  say "The helper is running. It sees: $(display_facts "$HELPER_INFO")"
else
  fail "The app is installed, but the helper did not start. Look at: adb logcat -s FrameXHelper"
fi

if [ "$failed" -gt 0 ]; then
  fail "Installed, but not every setup step worked. See above."
fi
say "ISA FrameX TV is ready on $DEVICE."

# The helper this script started is gone after a restart of the projector. The app can start it
# again by itself, but only once Android has allowed the app's own key, and only a person in front
# of the projector can say yes to that.
if ! app_may_start_helper; then
  say ""
  say "One last step, on the projector, so that the app can start its helper after a restart:"
  if [ "$(listens_on_5555)" = no ]; then
    say "  0. On this Mac, run: tools/open-debugging.sh $DEVICE"
  fi
  say "  1. Open ISA FrameX TV and go to Set up."
  say "  2. Choose \"Let the app start the helper after a restart\" (or \"Start the helper\")."
  say "  3. Android asks whether to allow debugging. Press OK to tick \"Always allow from this computer\"."
  say "  4. Move to Allow (not Cancel, which may be highlighted first) and press OK."
fi
