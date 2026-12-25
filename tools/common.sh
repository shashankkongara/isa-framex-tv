#!/bin/bash
# Shared by the scripts in this folder, which load it with "source". Running it alone does nothing.
#
# KEEP IN STEP: the first block below repeats text from the app:
#   app/src/main/java/com/isa/framextv/helper/Protocol.kt   names, setup commands, launch command
#   app/src/main/java/com/isa/framextv/helper/Main.kt       the words the helper prints
# When one of them changes there, change it here too. The unit test ToolsInStepTest compares the
# two and fails when they differ.
set -euo pipefail

FRAMEX_PACKAGE="com.isa.framextv"
FRAMEX_MAIN_CLASS="com.isa.framextv.helper.Main"
FRAMEX_SERVICE="com.isa.framextv/com.isa.framextv.service.FrameXService"

# Protocol.SETUP_COMMANDS, in the same order.
FRAMEX_SETUP_COMMANDS=(
  "pm grant com.isa.framextv android.permission.WRITE_SECURE_SETTINGS"
  "pm grant com.isa.framextv android.permission.DUMP"
  "cmd notification allow_listener com.isa.framextv/com.isa.framextv.sense.MediaListenerService"
  "settings put global adb_allowed_connection_time 0"
)

# Protocol.launchCommand(apkPath), with %s where the path of the APK goes.
FRAMEX_LAUNCH_FORMAT="trap '' HUP; CLASSPATH='%s' setsid nohup app_process / com.isa.framextv.helper.Main daemon </dev/null >/dev/null 2>&1 & sleep 1"

# Main.SAYS_RUNNING and Main.SAYS_STOPPED: what "info" prints while a helper runs, and what
# "stop" prints in front of the processes it stopped.
FRAMEX_SAYS_RUNNING="helper=running"
FRAMEX_SAYS_STOPPED="stopped="

# End of the block that repeats the app.

# The folder this file is in, and the project it belongs to.
TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(dirname "$TOOLS_DIR")"

# Set by the functions below.
ADB_BIN=""
DEVICE=""
HELPER_APK=""
HELPER_INFO=""

# Prints one line for the person running the script.
say() { printf '%s\n' "$*"; }

# Says why the script cannot go on, and stops it.
fail() {
  printf '%s\n' "$*" >&2
  exit 1
}

# Prints the comment at the top of the script that was started, which is its help text.
show_help() { awk 'NR > 1 { if ($0 !~ /^#/) exit; sub(/^# ?/, ""); print }' "$0"; }

# For a script whose only argument is the device: shows the help for -h and stops on anything else.
only_device_argument() {
  case "${1:-}" in
    -h|--help) show_help; exit 0 ;;
    -*) fail "Unknown option $1. For help: $0 -h" ;;
  esac
  [ $# -le 1 ] || fail "Too many arguments. For help: $0 -h"
}

# Finds adb: in the SDK that ANDROID_HOME names, then in the usual place on a Mac, then on the PATH.
find_adb() {
  local candidate
  for candidate in "${ANDROID_HOME:+$ANDROID_HOME/platform-tools/adb}" "$HOME/Library/Android/sdk/platform-tools/adb"; do
    if [ -n "$candidate" ] && [ -x "$candidate" ]; then
      ADB_BIN="$candidate"
      return 0
    fi
  done
  ADB_BIN="$(command -v adb || true)"
  [ -n "$ADB_BIN" ] || fail "adb was not found. Install the Android platform tools, or set ANDROID_HOME."
}

# What adb says about $DEVICE: device, offline, unauthorized, or nothing when it does not know it.
device_state() { "$ADB_BIN" devices 2>/dev/null | awk -v serial="$DEVICE" '$1 == serial { print $2 }'; }

# Sets DEVICE to the name given, else to FRAMEX_DEVICE, else to the only device that is connected.
pick_device() {
  DEVICE="${1:-${FRAMEX_DEVICE:-}}"
  if [ -z "$DEVICE" ]; then
    local ready
    ready="$("$ADB_BIN" devices 2>/dev/null | awk '$2 == "device" { print $1 }')"
    case "$(printf '%s' "$ready" | grep -c . || true)" in
      0) fail "No device is connected. Name one, for example: $0 192.168.1.50:5555" ;;
      1) DEVICE="$ready" ;;
      *) fail "More than one device is connected. Name one as the first argument, or set FRAMEX_DEVICE." ;;
    esac
    return 0
  fi
  # A network address has to be connected before adb knows it.
  if [ "$(device_state)" != "device" ]; then
    case "$DEVICE" in
      *:*) "$ADB_BIN" connect "$DEVICE" >/dev/null 2>&1 || true ;;
    esac
  fi
  case "$(device_state)" in
    device) ;;
    unauthorized) fail "$DEVICE has not allowed this Mac yet. Accept the question on its screen, then run this again." ;;
    *) fail "Cannot reach $DEVICE. Check that it is switched on and that debugging is allowed on it." ;;
  esac
}

# Runs adb against the chosen device.
adb_do() { "$ADB_BIN" -s "$DEVICE" "$@"; }

# Runs one shell command line on the device and prints what it prints. It never reads the
# script's own input, so it is safe inside a loop that reads lines.
# LC_ALL=C because a log can hold bytes that are not proper text, and in the Mac's usual setting
# "tr" stops at the first of them and drops the rest.
on_device() { adb_do shell "$1" </dev/null | LC_ALL=C tr -d '\r'; }

# Runs a command that changes something on the device, and stops the script when it does not work.
change_device() { on_device "$1" >/dev/null 2>&1 || fail "This did not work on $DEVICE: $1"; }

# Runs a command on the device for a report: what it prints, errors included, and never a failure.
ask_device() { on_device "$1" 2>&1 || true; }

# Says whether classic debugging can be reached on the device: "yes" when something listens on TCP
# port 5555, "no" when nothing does, "unknown" when the device does not tell.
listens_on_5555() {
  local listeners
  listeners="$(ask_device "netstat -ltn")"
  if printf '%s\n' "$listeners" | grep -q -E ':5555[[:space:]]+.*LISTEN'; then
    echo yes
  elif printf '%s\n' "$listeners" | grep -q 'LISTEN'; then
    echo no
  else
    echo unknown
  fi
}

# True when the app says that Android has allowed it to start its helper by itself. Only the app
# knows: Android's own list of keys may still hold one from an earlier install. No answer counts
# as "not allowed", because being told once too often how to allow it does no harm.
app_may_start_helper() {
  local state="/sdcard/Android/data/$FRAMEX_PACKAGE/files/state.txt"
  ask_device "rm -f $state; am broadcast -a $FRAMEX_PACKAGE.DEBUG --es do state" >/dev/null
  sleep 1
  ask_device "cat $state" | grep -a "adb paired=true" >/dev/null
}

# Squeezes what a command printed into one short line, for a message.
one_line() { printf '%s' "$1" | tr '\n' ' ' | sed -e 's/  */ /g' -e 's/^ //' -e 's/ $//' | cut -c 1-160; }

# Picks the line that says why out of what a failed command printed, without the Java wording around it.
why() {
  local line
  line="$(printf '%s\n' "$1" |
    awk 'NF && $0 !~ /^Exception occurred while executing/ { print; exit }' |
    sed -E -e 's/^[[:space:]]+//' -e 's/^(Error: )?([A-Za-z_][A-Za-z0-9_.$]*(Exception|Error): )?//' | cut -c 1-160)"
  printf '%s\n' "${line:-no reason given}"
}

# True for a path that is safe to put inside the launch command: absolute, with no spaces or quotes.
plain_path() {
  case "$1" in
    /*) ;;
    *) return 1 ;;
  esac
  case "$1" in
    *[!A-Za-z0-9._/~=+-]*) return 1 ;;
  esac
  return 0
}

# Prints where the installed app's APK is on the device, or nothing when the app is not installed.
installed_apk() { on_device "pm path $FRAMEX_PACKAGE" 2>/dev/null | sed -n 's/^package://p' | head -n 1 || true; }

# Sets HELPER_APK to the APK on the device that the helper is run from: the one FRAMEX_APK_ON_DEVICE
# names, else the installed app's. Call it before helper_run, outside of $( ), so that a failure
# stops the script.
need_helper_apk() {
  [ -z "$HELPER_APK" ] || return 0
  if [ -n "${FRAMEX_APK_ON_DEVICE:-}" ]; then
    HELPER_APK="$FRAMEX_APK_ON_DEVICE"
    plain_path "$HELPER_APK" ||
      fail "FRAMEX_APK_ON_DEVICE must be a plain path on the device, for example /data/local/tmp/framex.apk"
    on_device "[ -f '$HELPER_APK' ]" || fail "There is no file $HELPER_APK on $DEVICE. Push the APK there first."
  else
    HELPER_APK="$(installed_apk)"
    [ -n "$HELPER_APK" ] || fail "ISA FrameX TV is not installed on $DEVICE. Run tools/install.sh first."
    plain_path "$HELPER_APK" || fail "The app's path on $DEVICE is not one these scripts can use: $HELPER_APK"
  fi
}

# Runs one of the helper's one-shot commands (info, crop, reset, stop and so on) on the device
# and prints what it prints. Fails when the helper's last word is ERR.
helper_run() { on_device "CLASSPATH='$HELPER_APK' app_process / $FRAMEX_MAIN_CLASS $*"; }

# Why a one-shot command failed: the helper's last line without "ERR", or a few words when it
# printed nothing.
helper_reason() {
  local reason
  reason="$(printf '%s\n' "$1" | awk 'NF { line = $0 } END { sub(/^ERR /, "", line); print line }')"
  printf '%s\n' "${reason:-the helper said nothing}"
}

# Starts the helper the way the app does and waits until it is up. Sets HELPER_INFO to what the
# helper then says about itself. Returns 1 when it did not come up.
helper_start() {
  local command try
  # The format is the fixed text at the top of this file.
  # shellcheck disable=SC2059
  command="$(printf "$FRAMEX_LAUNCH_FORMAT" "$HELPER_APK")"
  on_device "$command"
  for try in 1 2 3 4 5 6 7 8 9 10; do
    sleep 1
    HELPER_INFO="$(helper_run info 2>/dev/null || true)"
    case "$HELPER_INFO" in
      *"$FRAMEX_SAYS_RUNNING"*) return 0 ;;
    esac
  done
  return 1
}

# Picks "logical=... physical=... rotation=... display=..." out of what the helper printed.
display_facts() {
  printf '%s\n' "$1" |
    sed -n 's/^.*\(logical=[^ ]* physical=[^ ]* rotation=[^ ]* display=[^ ]*\).*$/\1/p' | head -n 1
}

# The app's accessibility service in the short form Android also accepts in its list.
short_service() {
  local class="${FRAMEX_SERVICE#*/}"
  printf '%s\n' "$FRAMEX_PACKAGE/${class#"$FRAMEX_PACKAGE"}"
}

# True when the list of enabled accessibility services given (separated by colons) has the app's service.
service_listed() {
  case ":$1:" in
    *":$FRAMEX_SERVICE:"* | *":$(short_service):"*) return 0 ;;
  esac
  return 1
}

# Prints the list given without the app's service, keeping everything else in it.
list_without_service() {
  printf '%s\n' "$1" | tr ':' '\n' |
    { grep -v -x -F -e "$FRAMEX_SERVICE" -e "$(short_service)" || true; } | paste -s -d ':' -
}

# Prints the device's list of enabled accessibility services; nothing when there are none.
# Fails when the device does not answer. No answer must never be taken for an empty list: the
# services that are on would be lost when the list is stored again.
enabled_services() {
  local list
  list="$(on_device "settings get secure enabled_accessibility_services" 2>/dev/null)" || return 1
  case "$list" in
    null) list="" ;;
  esac
  printf '%s\n' "$list"
}

# True when the app's accessibility service is on. When the device does not say, it is taken to be off.
app_service_on() {
  local list
  list="$(enabled_services)" || return 1
  service_listed "$list"
}

# Stores a new list of enabled accessibility services. The list goes into a shell command, so
# anything in it that is not part of a service name stops the script instead.
store_services() {
  case "$1" in
    *[!A-Za-z0-9_.\$/:]*) fail "The list of accessibility services on $DEVICE has unexpected characters; it was left alone." ;;
  esac
  if [ -z "$1" ]; then
    change_device "settings delete secure enabled_accessibility_services"
  else
    change_device "settings put secure enabled_accessibility_services '$1'"
  fi
}
