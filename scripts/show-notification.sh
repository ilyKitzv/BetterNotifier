#!/usr/bin/env bash
# Trigger the mock notification on the connected device (debug build only).
#
#   scripts/show-notification.sh                 # default display
#   scripts/show-notification.sh 4               # display id 4 (see `adb shell dumpsys display`)
#   ADB_SERIAL=xxxx scripts/show-notification.sh # pick a device when several are connected
set -euo pipefail

ADB="${ADB:-adb}"
if ! command -v "$ADB" >/dev/null 2>&1; then
  ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
fi

args=()
if [ -n "${ADB_SERIAL:-}" ]; then
  args+=(-s "$ADB_SERIAL")
fi

cmd=(shell am broadcast
  -n com.handheldnotify/.debug.DebugNotificationReceiver
  -a com.handheldnotify.DEBUG_SHOW_NOTIFICATION)
if [ -n "${1:-}" ]; then
  cmd+=(--ei display "$1")
fi

"$ADB" ${args[@]+"${args[@]}"} "${cmd[@]}"
